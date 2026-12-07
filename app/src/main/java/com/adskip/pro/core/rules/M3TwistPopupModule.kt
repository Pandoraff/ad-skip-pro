package com.adskip.pro.core.rules

import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.SnapshotNode

/**
 * M3: 摇一摇 / 扭一扭弹窗广告处理模块（移植自本地 D:\project\ad_skip）。
 * 当识别到大面积摇一摇容器且没有独立关闭节点时，自动点击容器右上角关闭热区。
 */
class M3TwistPopupModule : RuleModule {
    override val moduleId = ModuleIds.TWIST_POPUP
    override val displayName = "摇一摇 / 扭一扭广告"
    override val description = "识别摇一摇/扭一扭弹窗容器，自动点击右上角关闭区域"
    override val costTier = CostTier.CONTEXT_HEURISTIC
    override val subRules = listOf(
        RuleMeta(RULE_TWIST_TOP_RIGHT, "摇一摇容器右上角盲点", "定位摇一摇/扭一扭容器并点击其右上角内缩关闭位"),
    )

    override fun evaluate(ctx: DetectionContext): MatchDecision? {
        if (!ctx.isRuleEnabled(RULE_TWIST_TOP_RIGHT)) return null
        val snap = ctx.snapshot
        val containers = mutableListOf<SnapshotNode>()

        for (node in snap.nodes) {
            if (!node.isVisibleToUser) continue
            val hit = TWIST_IDS.containsMatchIn(node.viewId) ||
                TWIST_WORDS.containsMatchIn(node.text) ||
                TWIST_WORDS.containsMatchIn(node.contentDesc)
            if (hit && node.bounds.area > 40_000L && node.bounds.width >= 200 && node.bounds.height >= 200) {
                containers.add(node)
            }
        }

        val container = containers.maxByOrNull { it.bounds.area } ?: return null
        val inset = (18f * snap.density).toInt().coerceIn(36, 72)
        val x = (container.bounds.right - inset).coerceAtLeast(container.bounds.left + 24).toFloat()
        val y = (container.bounds.top + inset).coerceAtMost(container.bounds.bottom - 24).toFloat()

        return MatchDecision(
            moduleId = moduleId,
            ruleId = RULE_TWIST_TOP_RIGHT,
            reason = "摇一摇/扭一扭容器右上角关闭",
            actionKind = ActionKind.TAP_COORDS,
            targetNodeIndex = container.index,
            tapX = x,
            tapY = y,
            signature = NodeSignature.fromNode(snap, moduleId, RULE_TWIST_TOP_RIGHT, container),
        )
    }

    companion object {
        const val RULE_TWIST_TOP_RIGHT = "m3_twist_top_right"
        private val TWIST_WORDS = Regex("扭一扭|搖一搖|摇一摇|扭动|摇动")
        private val TWIST_IDS = Regex(
            "(?i)(beizi_twist|ksad_shake_|ksad_rotate_|sig_shake|ll_shake|rl_shake|oset_shake|tv_shake|iv_shake)"
        )
    }
}
