package com.adskip.pro.core.rules

import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.SnapshotNode

/**
 * M2: 主流广告联盟 SDK 控件 ID 识别模块（移植自本地 D:\project\ad_skip）。
 * 覆盖穿山甲 (tt_*)、快手联盟 (ksad_*)、倍孜 (beizi_*)、Sigmob、优量汇/广点通等。
 */
class M2SdkAllianceModule : RuleModule {
    override val moduleId = ModuleIds.SDK_ALLIANCE
    override val displayName = "广告联盟 SDK 精准匹配"
    override val description = "按控件资源 ID 精准跳过穿山甲、快手、倍孜、Sigmob 等广告 SDK 跳过/关闭按钮"
    override val costTier = CostTier.FAST_NODE
    override val subRules = listOf(
        RuleMeta(RULE_SDK_SKIP_CLOSE_ID, "SDK 跳过/关闭控件 ID", "匹配 tt_*/ksad_*/beizi_*/xadsdk_*/splash_skip 等具名 ID"),
    )

    override fun evaluate(ctx: DetectionContext): MatchDecision? {
        if (!ctx.isRuleEnabled(RULE_SDK_SKIP_CLOSE_ID)) return null
        val snap = ctx.snapshot
        val hits = mutableListOf<SnapshotNode>()

        for (node in snap.nodes) {
            if (!node.isVisibleToUser || node.viewId.isEmpty()) continue
            if (SafetyGuards.isHandsOff(node) || SafetyGuards.isDangerous(node)) continue
            if (CLOSE_IDS.containsMatchIn(node.viewId)) {
                // 限制尺寸避免误匹配整屏容器
                if (node.bounds.width in 1..480 && node.bounds.height in 1..480) {
                    hits.add(node)
                }
            }
        }

        val target = SafetyGuards.pickSmallest(hits) ?: return null
        return MatchDecision(
            moduleId = moduleId,
            ruleId = RULE_SDK_SKIP_CLOSE_ID,
            reason = "SDK 控件 ID: ${target.viewId}",
            actionKind = ActionKind.CLICK_NODE,
            targetNodeIndex = target.index,
            tapX = target.bounds.centerX,
            tapY = target.bounds.centerY,
            signature = NodeSignature.fromNode(snap, moduleId, RULE_SDK_SKIP_CLOSE_ID, target),
        )
    }

    companion object {
        const val RULE_SDK_SKIP_CLOSE_ID = "m2_sdk_close_id"
        private val CLOSE_IDS = Regex(
            "(?i)(ad_close|banner_close|beizi_.*close|ksad_.*close|ksad_.*skip|tt_.*close|tt_.*skip|tt_.*dislike|xadsdk_.*close|sig_.*close|force_close|splash_skip|btn_skip|tv_skip)"
        )
    }
}
