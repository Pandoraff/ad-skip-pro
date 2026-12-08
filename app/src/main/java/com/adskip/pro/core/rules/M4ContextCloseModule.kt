package com.adskip.pro.core.rules

import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.SnapshotNode

/**
 * M4: 上下文门控角落关闭模块（融合 ad_skip 与 hongguo-adblock 几何启发式）。
 * 严格要求页面命中 adContext（存在广告上下文），大幅降低非广告页面误触概率。
 */
class M4ContextCloseModule : RuleModule {
    override val moduleId = ModuleIds.CONTEXT_CLOSE
    override val displayName = "广告上下文角落关闭"
    override val description = "仅在确认处于广告页时，点击角落「× / 关闭」及右上角无文字关闭图标"
    override val costTier = CostTier.CONTEXT_HEURISTIC
    override val subRules = listOf(
        RuleMeta(RULE_ICON_CLOSE, "无文字关闭图标(描述/ID)", "广告页内匹配 close_button 等小图标"),
        RuleMeta(RULE_CORNER_CLOSE, "角落关闭文字/符号", "广告页顶部或右侧小尺寸「关闭 / × / ✕」"),
        RuleMeta(RULE_TOP_RIGHT_GEOM, "右上角自绘无字关闭图标", "广告页右上 28%×30% 区域内 20~120dp 可点击无字控件"),
    )

    override fun evaluate(ctx: DetectionContext): MatchDecision? {
        val snap = ctx.snapshot
        if (!snap.adContext || snap.hasPlaybackControls) return null

        val iconHits = mutableListOf<SnapshotNode>()
        val cornerHits = mutableListOf<SnapshotNode>()
        val geomHits = mutableListOf<SnapshotNode>()
        val density = snap.density.coerceAtLeast(1f)
        val minDpPx = (20f * density).toInt()
        val maxDpPx = (120f * density).toInt()

        for (node in snap.nodes) {
            if (!node.isVisibleToUser || node.isEditable) continue
            if (SafetyGuards.isHandsOff(node) || SafetyGuards.isDangerous(node)) continue
            val label = node.combinedLabel
            if (SafetyGuards.isGuideHint(label)) continue

            // 1) 无文字关闭图标（按 contentDescription 或 viewId）
            if (ctx.isRuleEnabled(RULE_ICON_CLOSE) && node.text.isEmpty() &&
                (ICON_CLOSE_DESC.containsMatchIn(node.contentDesc) || ICON_CLOSE_DESC.containsMatchIn(node.viewId)) &&
                node.bounds.width in 1..240 && node.bounds.height in 1..240
            ) {
                iconHits.add(node)
                continue
            }

            // 2) 角落关闭词（关闭 / × / ✕ / ✖）
            if (ctx.isRuleEnabled(RULE_CORNER_CLOSE) &&
                label.isNotEmpty() &&
                SafetyGuards.CLOSE_WORDS.matches(label) &&
                node.bounds.width in 1..240 && node.bounds.height in 1..240
            ) {
                val inCorner = snap.screenWidth <= 0 ||
                    node.bounds.right > snap.screenWidth * 0.62f ||
                    node.bounds.top < snap.screenHeight * 0.28f
                if (inCorner) {
                    cornerHits.add(node)
                    continue
                }
            }

            // 3) 右上角自绘无文字关闭按钮（仅限非滚动、稀疏节点的全屏广告遮罩，严防小红书/商店等正常信息流页工具栏误触）
            val isSparseAdOverlay = !snap.hasScrollableContent &&
                snap.totalVisitedNodes <= 45 &&
                (snap.hasCountdown || snap.textLen <= 80)
            if (ctx.isRuleEnabled(RULE_TOP_RIGHT_GEOM) &&
                isSparseAdOverlay &&
                node.isClickable &&
                node.text.isEmpty() && node.contentDesc.isEmpty() &&
                node.bounds.width in minDpPx..maxDpPx &&
                node.bounds.height in minDpPx..maxDpPx &&
                snap.screenWidth > 0 && snap.screenHeight > 0 &&
                node.bounds.left >= snap.screenWidth * 0.72f &&
                node.bounds.bottom <= snap.screenHeight * 0.22f &&
                node.bounds.top >= 0
            ) {
                geomHits.add(node)
            }
        }

        SafetyGuards.pickSmallest(iconHits)?.let { target ->
            return buildDecision(snap, RULE_ICON_CLOSE, "广告关闭图标: ${target.viewId.ifEmpty { target.contentDesc }}", target)
        }
        SafetyGuards.pickSmallest(cornerHits)?.let { target ->
            return buildDecision(snap, RULE_CORNER_CLOSE, "广告角落关闭: ${target.combinedLabel}", target)
        }
        SafetyGuards.pickSmallest(geomHits)?.let { target ->
            return buildDecision(snap, RULE_TOP_RIGHT_GEOM, "右上角无字关闭图标 ${target.bounds}", target)
        }
        return null
    }

    private fun buildDecision(
        snap: com.adskip.pro.core.model.UiSnapshot,
        ruleId: String,
        reason: String,
        node: SnapshotNode,
    ): MatchDecision = MatchDecision(
        moduleId = moduleId,
        ruleId = ruleId,
        reason = reason,
        actionKind = ActionKind.CLICK_NODE,
        targetNodeIndex = node.index,
        tapX = node.bounds.centerX,
        tapY = node.bounds.centerY,
        signature = NodeSignature.fromNode(snap, moduleId, ruleId, node),
    )

    companion object {
        const val RULE_ICON_CLOSE = "m4_icon_close"
        const val RULE_CORNER_CLOSE = "m4_corner_close"
        const val RULE_TOP_RIGHT_GEOM = "m4_top_right_unlabeled_icon"
        private val ICON_CLOSE_DESC = Regex("(?i)(close_button|btn_close|ad_close|iv_close|close_iv)")
    }
}
