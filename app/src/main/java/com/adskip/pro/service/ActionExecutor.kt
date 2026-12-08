package com.adskip.pro.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.MatchDecision
import kotlin.random.Random

data class ActionExecutionResult(
    val success: Boolean,
    val actualActionType: String,
    val coordsDesc: String,
    val failureDetail: String = "",
)

/**
 * 动作执行器：
 * - CLICK_NODE：优先向上溯源最多 5 层尝试 ACTION_CLICK；失败自动降级为坐标手势 dispatchTap（吸收自 ad_skip）
 * - TAP_COORDS：精准坐标点击（用于摇一摇右上角等无独立关闭节点的广告）
 * - SWIPE_UP：自然随机偏移上滑手势（横竖屏自适应，用于红果短剧/漫剧插播广告）
 *
 * 所有失败分支都返回结构化 [failureDetail]，写入 7 天历史以便排查与上报。
 */
object ActionExecutor {

    fun execute(
        service: AccessibilityService,
        decision: MatchDecision,
        capturedTree: CapturedTree,
        preferGestureTap: Boolean = false,
        onGestureResult: ((completed: Boolean) -> Unit)? = null,
    ): ActionExecutionResult {
        val snap = capturedTree.snapshot
        return when (decision.actionKind) {
            ActionKind.CLICK_NODE -> {
                val raw = capturedTree.rawNodeAt(decision.targetNodeIndex)
                if (!preferGestureTap && raw != null && tryClickAncestors(raw)) {
                    val r = Rect()
                    raw.getBoundsInScreen(r)
                    ActionExecutionResult(
                        success = true,
                        actualActionType = "ACTION_CLICK",
                        coordsDesc = "(${r.centerX()}, ${r.centerY()})",
                    )
                } else {
                    val node = snap.findNode(decision.targetNodeIndex)
                    val x = decision.tapX ?: node?.bounds?.centerX
                    val y = decision.tapY ?: node?.bounds?.centerY
                    val safeSize = node == null || (node.bounds.width in 1..480 && node.bounds.height in 1..480)
                    when {
                        x == null || y == null -> ActionExecutionResult(
                            success = false,
                            actualActionType = "CLICK_FAILED",
                            coordsDesc = "",
                            failureDetail = "action_click_failed_and_missing_coords",
                        )
                        !safeSize -> ActionExecutionResult(
                            success = false,
                            actualActionType = "CLICK_FAILED",
                            coordsDesc = "(${x.toInt()}, ${y.toInt()})",
                            failureDetail = "action_click_failed_and_bounds_too_large(${node.bounds})",
                        )
                        dispatchTap(service, x, y, onGestureResult) -> ActionExecutionResult(
                            success = true,
                            actualActionType = if (preferGestureTap) "GESTURE_TAP_ESCALATED" else "GESTURE_TAP",
                            coordsDesc = "(${x.toInt()}, ${y.toInt()})",
                        )
                        else -> ActionExecutionResult(
                            success = false,
                            actualActionType = "CLICK_FAILED",
                            coordsDesc = "(${x.toInt()}, ${y.toInt()})",
                            failureDetail = "action_click_failed_and_gesture_tap_rejected",
                        )
                    }
                }
            }

            ActionKind.TAP_COORDS -> {
                val x = decision.tapX
                val y = decision.tapY
                if (x == null || y == null) {
                    ActionExecutionResult(
                        success = false,
                        actualActionType = "TAP_FAILED",
                        coordsDesc = "",
                        failureDetail = "missing_tap_coordinates",
                    )
                } else if (dispatchTap(service, x, y)) {
                    ActionExecutionResult(
                        success = true,
                        actualActionType = "GESTURE_TAP",
                        coordsDesc = "(${x.toInt()}, ${y.toInt()})",
                    )
                } else {
                    ActionExecutionResult(
                        success = false,
                        actualActionType = "TAP_FAILED",
                        coordsDesc = "(${x.toInt()}, ${y.toInt()})",
                        failureDetail = "gesture_tap_rejected_by_system",
                    )
                }
            }

            ActionKind.SWIPE_UP -> {
                val w = snap.screenWidth.coerceAtLeast(720)
                val h = snap.screenHeight.coerceAtLeast(720)
                val jitterX = Random.nextInt(-24, 25)
                val startX = (w * 0.52f + jitterX).coerceIn(w * 0.2f, w * 0.8f)
                val endX = (startX + Random.nextInt(-18, 19)).coerceIn(w * 0.2f, w * 0.8f)
                val startY = h * 0.78f
                val endY = h * 0.20f
                val coords = "swipe(${startX.toInt()},${startY.toInt()}->${endX.toInt()},${endY.toInt()})"
                val ok = dispatchSwipe(service, startX, startY, endX, endY, durationMs = 240L)
                ActionExecutionResult(
                    success = ok,
                    actualActionType = if (ok) "GESTURE_SWIPE_UP" else "SWIPE_FAILED",
                    coordsDesc = coords,
                    failureDetail = if (ok) "" else "gesture_swipe_up_rejected_by_system",
                )
            }
        }
    }

    private fun tryClickAncestors(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        var created: AccessibilityNodeInfo? = null
        while (current != null && depth < 5) {
            if (current.isClickable && current.isVisibleToUser &&
                current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            ) {
                if (created != null && created !== node) runCatching { created.recycle() }
                return true
            }
            val parent = current.parent
            if (created != null && created !== node) runCatching { created.recycle() }
            created = parent
            current = parent
            depth++
        }
        if (created != null && created !== node) runCatching { created.recycle() }
        return false
    }

    fun dispatchTap(
        service: AccessibilityService,
        x: Float,
        y: Float,
        onResult: ((completed: Boolean) -> Unit)? = null,
    ): Boolean {
        // 拟人微偏移点击（85ms + 1.5px 微位移），避免广告 SDK 过滤 0 位移极短合成点击
        val jx = Random.nextInt(-3, 4)
        val jy = Random.nextInt(-3, 4)
        val sx = (x + jx).coerceAtLeast(1f)
        val sy = (y + jy).coerceAtLeast(1f)
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(sx + 1.5f, sy + 1.5f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 85L)
        val callback = if (onResult != null) {
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onResult(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onResult(false)
                }
            }
        } else {
            null
        }
        return service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), callback, null)
    }

    fun dispatchSwipe(
        service: AccessibilityService,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 240L,
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }
}
