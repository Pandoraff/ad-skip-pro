package com.adskip.pro.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.adskip.pro.core.model.BoundsRect
import com.adskip.pro.core.model.SnapshotNode
import com.adskip.pro.core.model.UiSnapshot
import com.adskip.pro.core.rules.SafetyGuards
import java.util.ArrayDeque

/**
 * 持有一次 BFS 遍历的结果与原始 AccessibilityNodeInfo 句柄。
 * 调用方必须在动作执行完成后在 finally 中调用 [recycleAll]，杜绝无障碍节点内存泄漏。
 */
class CapturedTree(
    val snapshot: UiSnapshot,
    private val rawNodes: List<AccessibilityNodeInfo>,
    private val ownedExtra: List<AccessibilityNodeInfo>,
) {
    fun rawNodeAt(index: Int?): AccessibilityNodeInfo? =
        if (index != null && index in rawNodes.indices) rawNodes[index] else null

    fun recycleAll() {
        for (n in rawNodes) {
            runCatching { n.recycle() }
        }
        for (n in ownedExtra) {
            runCatching { n.recycle() }
        }
    }
}

/**
 * 单次受控 BFS 快照构造器（Single-Pass Snapshot）：
 * 一次 Binder 遍历同时提取节点列表、文本总量、视频层/滚动容器/WebView 信号与广告上下文，
 * 所有规则模块共享同一份内存快照，彻底避免多模块重复遍历拖慢速度。
 */
object SinglePassSnapshotBuilder {
    private const val MAX_VISITED_NODES = 800

    fun capture(
        roots: List<AccessibilityNodeInfo>,
        packageName: String,
        activityName: String,
        screenWidth: Int,
        screenHeight: Int,
        density: Float,
        nowMs: Long,
        collectHistogram: Boolean = false,
    ): CapturedTree {
        val snapshotNodes = ArrayList<SnapshotNode>(128)
        val rawNodes = ArrayList<AccessibilityNodeInfo>(128)
        val extraToRecycle = ArrayList<AccessibilityNodeInfo>()
        val pageTextBuilder = StringBuilder(256)
        val classCounts = if (collectHistogram) HashMap<String, Int>() else null

        var totalVisited = 0
        var hasVideoSurface = false
        var hasTextureView = false
        var hasScrollableContent = false
        var hasWebView = false
        val rect = Rect()

        for (root in roots) {
            val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            queue.add(root to -1)

            while (queue.isNotEmpty() && totalVisited < MAX_VISITED_NODES) {
                val (current, parentIdx) = queue.removeFirst()
                totalVisited++

                val cls = current.className?.toString().orEmpty()
                val shortCls = cls.substringAfterLast('.')
                if (classCounts != null && shortCls.isNotEmpty()) {
                    classCounts[shortCls] = (classCounts[shortCls] ?: 0) + 1
                }

                if (cls.contains("SurfaceView") || cls.contains("VideoView")) {
                    hasVideoSurface = true
                }
                if (cls.contains("TextureView")) {
                    hasVideoSurface = true
                    hasTextureView = true
                }
                if (cls.contains("WebView")) {
                    hasWebView = true
                }
                if (current.isScrollable || cls.contains("RecyclerView") || cls.contains("ViewPager") || cls.contains("ListView")) {
                    hasScrollableContent = true
                }

                val text = current.text?.toString()?.trim().orEmpty()
                val desc = current.contentDescription?.toString()?.trim().orEmpty()
                val fullId = current.viewIdResourceName.orEmpty()
                val shortId = if (fullId.contains(":id/")) fullId.substringAfter(":id/") else fullId
                val visible = current.isVisibleToUser
                val clickable = current.isClickable
                val editable = current.isEditable || cls.contains("EditText")

                current.getBoundsInScreen(rect)
                val bounds = BoundsRect(rect.left, rect.top, rect.right, rect.bottom)

                if (visible) {
                    if (text.isNotEmpty()) pageTextBuilder.append(text).append(' ')
                    if (desc.isNotEmpty()) pageTextBuilder.append(desc).append(' ')
                }

                val myIndex = snapshotNodes.size
                rawNodes.add(current)
                snapshotNodes.add(
                    SnapshotNode(
                        index = myIndex,
                        parentIndex = parentIdx,
                        packageName = current.packageName?.toString().orEmpty(),
                        className = cls,
                        fullViewId = fullId,
                        viewId = shortId,
                        text = text,
                        contentDesc = desc,
                        bounds = bounds,
                        isClickable = clickable,
                        isVisibleToUser = visible,
                        isScrollable = current.isScrollable,
                        isEditable = editable,
                    ),
                )

                val childCount = current.childCount
                for (i in 0 until childCount) {
                    val child = current.getChild(i) ?: continue
                    if (totalVisited + queue.size < MAX_VISITED_NODES) {
                        queue.add(child to myIndex)
                    } else {
                        extraToRecycle.add(child)
                    }
                }
            }

            while (queue.isNotEmpty()) {
                extraToRecycle.add(queue.removeFirst().first)
            }
        }

        val pageText = pageTextBuilder.toString().trim()
        val compactText = pageText.replace(Regex("\\s+"), "")
        val hasCountdown = SafetyGuards.hasCountdown(pageText, compactText)
        val remainingSec = if (hasCountdown) SafetyGuards.remainingCountdownSeconds(pageText, compactText) else null
        val hasSwipeLock = SafetyGuards.hasSwipeLock(pageText, compactText)
        val hasUpcomingAd = SafetyGuards.hasUpcomingAd(pageText, compactText)
        val hasPlayback = SafetyGuards.hasPlaybackControls(pageText, compactText)
        val adContext = SafetyGuards.hasAdContext(pageText, compactText, snapshotNodes)

        val histogram = classCounts?.entries
            ?.sortedByDescending { it.value }
            ?.take(6)
            ?.joinToString(",") { "${it.key}×${it.value}" }
            .orEmpty()

        val snapshot = UiSnapshot(
            packageName = packageName,
            activityName = activityName,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            density = density,
            timestampMs = nowMs,
            nodes = snapshotNodes,
            totalVisitedNodes = totalVisited,
            hasVideoSurface = hasVideoSurface,
            hasTextureView = hasTextureView,
            hasScrollableContent = hasScrollableContent,
            hasWebView = hasWebView,
            pageText = pageText,
            compactPageText = compactText,
            adContext = adContext,
            hasCountdown = hasCountdown,
            remainingCountdownSec = remainingSec,
            hasSwipeLock = hasSwipeLock,
            hasUpcomingAd = hasUpcomingAd,
            hasPlaybackControls = hasPlayback,
            classHistogram = histogram,
        )
        return CapturedTree(snapshot, rawNodes, extraToRecycle)
    }
}
