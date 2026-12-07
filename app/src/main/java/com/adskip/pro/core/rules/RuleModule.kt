package com.adskip.pro.core.rules

import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.SnapshotNode
import com.adskip.pro.core.model.UiSnapshot

object ModuleIds {
    const val GENERIC_SKIP = "M1_GENERIC_SKIP"
    const val SDK_ALLIANCE = "M2_SDK_ALLIANCE"
    const val TWIST_POPUP = "M3_TWIST_POPUP"
    const val CONTEXT_CLOSE = "M4_CONTEXT_CLOSE"
    const val BYTEDANCE_DRAMA = "M5_BYTEDANCE_DRAMA"
    const val VISION_FALLBACK = "M6_VISION_FALLBACK"
}

enum class CostTier(val order: Int, val label: String) {
    FAST_NODE(10, "极速节点 (<2ms)"),
    CONTEXT_HEURISTIC(20, "上下文启发 (<5ms)"),
    VISION_SCREENSHOT(30, "视觉截图兜底 (限流)"),
}

data class RuleMeta(
    val ruleId: String,
    val name: String,
    val description: String,
)

data class DetectionContext(
    val snapshot: UiSnapshot,
    val disabledRuleIds: Set<String>,
    val customKeywords: List<String>,
) {
    fun isRuleEnabled(ruleId: String): Boolean = ruleId !in disabledRuleIds
}

interface RuleModule {
    val moduleId: String
    val displayName: String
    val description: String
    val costTier: CostTier
    val subRules: List<RuleMeta>

    fun evaluate(ctx: DetectionContext): MatchDecision?
}

/**
 * 集中式防误触安全护栏 & 公共文本/节点分析器（吸收自本地 ad_skip + ad-auto）。
 */
object SafetyGuards {
    val SKIP_WORDS = Regex("跳过|跳過|(?i)(?<![a-z])skip(?![a-z])")
    val CLOSE_WORDS = Regex("关闭|關閉|×|✕|✖")
    val NOT_AD_SKIP = Regex("片头|片尾|教程|剧情|引导|步骤")
    val EXPLICIT_AD_CLOSE = Regex("跳过广告|跳过此广告|跳過廣告|关闭广告|关闭此条广告|關閉廣告|(?i)skip\\s*ad")
    val GUIDE_HINT_EXCLUDE = Regex("点击按钮关闭|点击右上角关闭|点击关闭按钮|滑动关闭")

    val AD_MARKER = Regex("广告|廣告|摇一摇|搖一搖|扭一扭|点击跳转|點擊跳轉|(?i)(advertisement|beizi|ksad_|xadsdk|sigmob|ttlive_player)")
    val HANDS_OFF = Regex("扫一扫|掃描|扫描|拍照|相机|相機|相册|搜索|不喜欢|不喜歡|不感兴趣|不感興趣|(?i)(scan|camera|photo|search|qrcode|qr_code)")
    val DANGEROUS_TEXT = Regex("下载|安裝|安装|支付|付款|同意|授权|允许|確認|确认|领取|红包|登录|登陆|更新|打开|详情|立即购买|去看看|查看详情")
    val DANGEROUS_ID = Regex("(?i)(download|install|confirm|pay|login|agree|action_btn)")

    val SWIPE_UP_KEYWORDS = listOf(
        "上滑继续观看", "上滑继续看短剧", "上滑继续看漫剧", "上滑继续看",
        "上滑继续", "上滑看短剧", "上滑看漫剧", "向上滑动继续观看",
        "上滑解锁", "上滑看下一集", "继续上滑观看",
    )

    val PLAYBACK_CONTROL_KEYWORDS = listOf(
        "倍速", "选集", "热评", "分享", "评论", "展开", "暂停", "下一集",
        "全集", "已完结", "作者声明", "跟播", "点赞", "收藏", "弹幕",
    )
    val EPISODE_REGEX = Regex("第\\d+[集话章]")

    val SWIPE_LOCK_KEYWORDS = listOf("后可继续上滑", "后可上滑", "秒后可上滑", "s后可上滑")
    val COUNTDOWN_KEYWORDS = listOf(
        "秒后可继续", "s后可继续", "S后可继续",
        "秒后继续", "s后继续", "后可继续", "后继续观看",
        "后继续播放", "后可观看", "倒计时", "countdown",
    ) + SWIPE_LOCK_KEYWORDS
    val COUNTDOWN_REGEX = Regex("\\d+\\s*(?:秒|s|S)\\s*(?:后|后可继续|后继续|后可观看|后观看|后播放)?")
    private val COUNTDOWN_NUMBER_REGEX = Regex(
        "(?:广告|倒计时)\\s*(\\d+)(?:\\s*(?:秒|s|S))?|(\\d+)\\s*(?:秒|s|S)"
    )

    val UPCOMING_AD_KEYWORDS = listOf(
        "进入广告", "播放广告", "广告即将", "即将播放广告", "即将进入广告",
        "后进入广告", "后播放广告", "开始播放广告", "即将开始播放", "即将开始广告",
    )

    fun isHandsOff(node: SnapshotNode): Boolean =
        HANDS_OFF.containsMatchIn("${node.text} ${node.contentDesc} ${node.viewId}")

    fun isDangerous(node: SnapshotNode): Boolean =
        DANGEROUS_TEXT.containsMatchIn(node.combinedLabel) || DANGEROUS_ID.containsMatchIn(node.viewId)

    fun isGuideHint(label: String): Boolean =
        GUIDE_HINT_EXCLUDE.containsMatchIn(label)

    fun hasSwipeLock(pageText: String, compactText: String): Boolean =
        SWIPE_LOCK_KEYWORDS.any { pageText.contains(it, true) || compactText.contains(it, true) }

    fun hasCountdown(pageText: String, compactText: String): Boolean =
        COUNTDOWN_KEYWORDS.any { pageText.contains(it, true) || compactText.contains(it, true) } ||
            COUNTDOWN_REGEX.containsMatchIn(pageText) ||
            COUNTDOWN_REGEX.containsMatchIn(compactText)

    fun remainingCountdownSeconds(pageText: String, compactText: String): Int? {
        var min: Int? = null
        for (src in arrayOf(pageText, compactText)) {
            for (m in COUNTDOWN_NUMBER_REGEX.findAll(src)) {
                val v = m.groupValues[1].ifEmpty { m.groupValues[2] }.toIntOrNull() ?: continue
                if (v in 1..120 && (min == null || v < min)) min = v
            }
        }
        return min
    }

    fun hasUpcomingAd(pageText: String, compactText: String): Boolean =
        UPCOMING_AD_KEYWORDS.any { pageText.contains(it) || compactText.contains(it) }

    fun hasPlaybackControls(pageText: String, compactText: String): Boolean =
        PLAYBACK_CONTROL_KEYWORDS.any { pageText.contains(it) || compactText.contains(it) } ||
            EPISODE_REGEX.containsMatchIn(compactText)

    fun hasAdContext(pageText: String, compactText: String, nodes: List<SnapshotNode>): Boolean {
        if (AD_MARKER.containsMatchIn(pageText) || hasCountdown(pageText, compactText)) return true
        return nodes.any { AD_MARKER.containsMatchIn(it.viewId) }
    }

    /** 向上查找最近的点击目标节点索引（最多 5 层） */
    fun findClickableAncestor(snapshot: UiSnapshot, node: SnapshotNode): SnapshotNode? {
        var cur: SnapshotNode? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable && cur.isVisibleToUser && !cur.bounds.isEmpty) return cur
            cur = if (cur.parentIndex in snapshot.nodes.indices) snapshot.nodes[cur.parentIndex] else null
            depth++
        }
        return null
    }

    /** 选择面积最小的候选节点，避免误点整张广告卡片导致外部跳转 */
    fun pickSmallest(candidates: List<SnapshotNode>): SnapshotNode? =
        candidates
            .filter { !it.bounds.isEmpty && it.isVisibleToUser }
            .minByOrNull { it.bounds.area }
}
