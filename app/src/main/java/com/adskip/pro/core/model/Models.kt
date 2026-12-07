package com.adskip.pro.core.model

import kotlin.math.roundToInt

/**
 * 零 Android 依赖的矩形坐标，供纯 Kotlin 核心层与 JVM 单测使用。
 */
data class BoundsRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val area: Long get() = width.toLong() * height.toLong()
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    override fun toString(): String = "[$left,$top][$right,$bottom]"
}

/**
 * 单次 BFS 快照中提取的不可变节点视图。
 */
data class SnapshotNode(
    val index: Int,
    val parentIndex: Int,
    val packageName: String,
    val className: String,
    val fullViewId: String,
    val viewId: String,
    val text: String,
    val contentDesc: String,
    val bounds: BoundsRect,
    val isClickable: Boolean,
    val isVisibleToUser: Boolean,
    val isScrollable: Boolean,
    val isEditable: Boolean,
) {
    val combinedLabel: String
        get() = when {
            text.isEmpty() -> contentDesc
            contentDesc.isEmpty() -> text
            else -> "$text $contentDesc"
        }
}

/**
 * 单次树遍历构造出的不可变 UI 快照（Single-Pass Snapshot）。
 * 所有无障碍规则模块共享同一份内存快照，彻底消除重复 Binder IPC 开销。
 */
data class UiSnapshot(
    val packageName: String,
    val activityName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val density: Float,
    val timestampMs: Long,
    val nodes: List<SnapshotNode>,
    val totalVisitedNodes: Int,
    val hasVideoSurface: Boolean,
    val hasTextureView: Boolean,
    val hasScrollableContent: Boolean,
    val hasWebView: Boolean,
    val pageText: String,
    val compactPageText: String,
    val adContext: Boolean,
    val hasCountdown: Boolean,
    val remainingCountdownSec: Int?,
    val hasSwipeLock: Boolean,
    val hasUpcomingAd: Boolean,
    val hasPlaybackControls: Boolean,
    val classHistogram: String = "",
) {
    val isPortrait: Boolean get() = screenWidth in 1 until screenHeight
    val isLandscape: Boolean get() = screenHeight in 1 until screenWidth
    val textLen: Int get() = pageText.length

    fun findNode(index: Int?): SnapshotNode? =
        if (index != null && index in nodes.indices) nodes[index] else null
}

enum class ActionKind {
    CLICK_NODE,
    TAP_COORDS,
    SWIPE_UP,
}

/**
 * 结构化节点指纹：用于 7 天历史记录存档，以及「误识别一键标记放行」的精准匹配。
 */
data class NodeSignature(
    val packageName: String,
    val activityName: String,
    val moduleId: String,
    val ruleId: String,
    val viewId: String,
    val className: String,
    val normalizedText: String,
    val quantizedBounds: String,
) {
    companion object {
        private val DIGITS_REGEX = Regex("\\d+")
        private val WHITESPACE_REGEX = Regex("\\s+")

        /** 将倒计时等动态数字归一化（如 "跳过 5s" -> "跳过 #s"），避免秒数变化导致豁免失效 */
        fun normalizeText(raw: String): String {
            if (raw.isBlank()) return ""
            return raw.trim()
                .replace(WHITESPACE_REGEX, " ")
                .replace(DIGITS_REGEX, "#")
                .take(40)
        }

        /** 将屏幕坐标量化到 5% 网格，容忍微小排版偏移 */
        fun quantizeBounds(bounds: BoundsRect?, screenW: Int, screenH: Int): String {
            if (bounds == null || bounds.isEmpty || screenW <= 0 || screenH <= 0) return ""
            fun q(v: Int, total: Int): Int =
                ((v.toFloat() / total) * 20f).roundToInt().coerceIn(0, 20) * 5
            return "${q(bounds.left, screenW)},${q(bounds.top, screenH)},${q(bounds.right, screenW)},${q(bounds.bottom, screenH)}"
        }

        fun fromNode(
            snapshot: UiSnapshot,
            moduleId: String,
            ruleId: String,
            node: SnapshotNode?,
            fallbackBounds: BoundsRect? = null,
        ): NodeSignature {
            val b = node?.bounds ?: fallbackBounds
            return NodeSignature(
                packageName = snapshot.packageName,
                activityName = snapshot.activityName,
                moduleId = moduleId,
                ruleId = ruleId,
                viewId = node?.viewId.orEmpty(),
                className = node?.className?.substringAfterLast('.').orEmpty(),
                normalizedText = normalizeText(node?.combinedLabel.orEmpty()),
                quantizedBounds = quantizeBounds(b, snapshot.screenWidth, snapshot.screenHeight),
            )
        }
    }
}

/**
 * 规则模块命中后的标准裁决结果。
 */
data class MatchDecision(
    val moduleId: String,
    val ruleId: String,
    val reason: String,
    val actionKind: ActionKind,
    val targetNodeIndex: Int? = null,
    val tapX: Float? = null,
    val tapY: Float? = null,
    val immediate: Boolean = false,
    val longCooldown: Boolean = false,
    val requirePersistence: Boolean = false,
    val signature: NodeSignature,
)

/**
 * 三态 App 策略模式：
 * 1. BYPASS          — 免检白名单：完全跳过检测，零遍历开销
 * 2. DEDICATED       — 专属/黑名单：仅运行该 App 绑定的有序规则模块组合，隔离无关规则
 * 3. DEFAULT_GENERIC — 默认通用：适配除上述两类之外的所有 App
 */
enum class AppPolicyMode {
    BYPASS,
    DEDICATED,
    DEFAULT_GENERIC,
}

data class AppPolicy(
    val packageName: String,
    val mode: AppPolicyMode,
    val presetId: String? = null,
    val enabledModuleIds: List<String> = emptyList(),
    val disabledRuleIds: Set<String> = emptySet(),
    val customKeywords: List<String> = emptyList(),
    val cooldownMs: Long? = null,
    val updatedAt: Long = 0L,
)

/**
 * 误识别本地放行规则（由用户在 7 天历史中一键标记生成）。
 */
data class SuppressionRule(
    val id: Long = 0L,
    val packageName: String,
    val moduleId: String,
    val ruleId: String,
    val viewId: String = "",
    val normalizedText: String = "",
    val quantizedBounds: String = "",
    val note: String = "",
    val createdAt: Long = 0L,
) {
    /**
     * 精确指纹匹配：
     * - 包名和子规则 ID 必须一致；
     * - 至少在一个强特征维度上匹配（viewId / 归一化文本 / 量化坐标）；
     * - 若该豁免规则三个特征均为空，则视为该 App 下整个 ruleId 放行。
     */
    fun matches(sig: NodeSignature): Boolean {
        if (packageName != sig.packageName) return false
        if (ruleId.isNotEmpty() && ruleId != sig.ruleId) return false
        if (moduleId.isNotEmpty() && moduleId != sig.moduleId) return false

        val hasAnyConstraint = viewId.isNotEmpty() || normalizedText.isNotEmpty() || quantizedBounds.isNotEmpty()
        if (!hasAnyConstraint) return true

        if (viewId.isNotEmpty() && viewId != sig.viewId) return false
        if (normalizedText.isNotEmpty() && normalizedText != sig.normalizedText) return false
        if (quantizedBounds.isNotEmpty() && quantizedBounds != sig.quantizedBounds) return false
        return true
    }
}

enum class ExecutionOutcome(val code: Int, val label: String) {
    SUCCESS(0, "已执行"),
    ACTION_FAILED(1, "操作失败"),
    INEFFECTIVE(2, "未生效(仍在广告页)"),
    ;

    companion object {
        fun fromCode(code: Int): ExecutionOutcome =
            entries.firstOrNull { it.code == code } ?: SUCCESS
    }
}

enum class FeedbackStatus(val code: Int) {
    NORMAL(0),
    MARKED_FALSE_POSITIVE(1),
    REPORTED(2),
    ;

    companion object {
        fun fromCode(code: Int): FeedbackStatus =
            entries.firstOrNull { it.code == code } ?: NORMAL
    }
}

data class SkipHistoryRecord(
    val id: Long = 0L,
    val timestamp: Long,
    val packageName: String,
    val appName: String,
    val targetAppVersion: String,
    val activityName: String,
    val moduleId: String,
    val ruleId: String,
    val matchReason: String,
    val actionType: String,
    val actionCoords: String,
    val signature: NodeSignature,
    val contextSummary: String,
    val execOutcome: ExecutionOutcome = ExecutionOutcome.SUCCESS,
    val failureDetail: String = "",
    val feedbackStatus: FeedbackStatus = FeedbackStatus.NORMAL,
)

data class PendingReportRecord(
    val id: Long = 0L,
    val kind: String,
    val title: String,
    val packageName: String,
    val moduleId: String,
    val ruleId: String,
    val bodyMarkdown: String,
    val labelsCsv: String,
    val linkedHistoryId: Long = 0L,
    val retryCount: Int = 0,
    val createdAt: Long = 0L,
)
