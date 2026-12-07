package com.adskip.pro.core.rules

import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.SnapshotNode

/**
 * M1: 通用开屏 / 跳过词模块（吸收自 ad_skip + ad-auto）。
 * 带三层安全护栏（handsOff / dangerous / notAdSkip）与最小面积优先策略。
 */
class M1GenericSkipModule : RuleModule {
    override val moduleId = ModuleIds.GENERIC_SKIP
    override val displayName = "通用开屏跳过"
    override val description = "识别各类 App 开屏/弹窗的「跳过」「跳过广告」「关闭广告」及自定义关键词"
    override val costTier = CostTier.FAST_NODE
    override val subRules = listOf(
        RuleMeta(RULE_EXPLICIT_CLOSE, "显式跳过/关闭广告词", "直接匹配「跳过广告」「关闭广告」「Skip Ad」"),
        RuleMeta(RULE_SHORT_SKIP, "短文本跳过按钮", "匹配 ≤10 字的「跳过 / Skip」并排除片头/片尾/教程"),
        RuleMeta(RULE_CUSTOM_KW, "自定义关键词", "在广告上下文中匹配用户自定义的跳过词"),
    )

    override fun evaluate(ctx: DetectionContext): MatchDecision? {
        val snap = ctx.snapshot
        val explicitHits = mutableListOf<SnapshotNode>()
        val shortSkipHits = mutableListOf<SnapshotNode>()
        val customHits = mutableListOf<SnapshotNode>()

        for (node in snap.nodes) {
            if (!node.isVisibleToUser || node.isEditable) continue
            if (SafetyGuards.isHandsOff(node) || SafetyGuards.isDangerous(node)) continue
            val label = node.combinedLabel
            if (label.isEmpty() || SafetyGuards.isGuideHint(label)) continue

            if (ctx.isRuleEnabled(RULE_EXPLICIT_CLOSE) &&
                (SafetyGuards.EXPLICIT_AD_CLOSE.containsMatchIn(node.text) ||
                    SafetyGuards.EXPLICIT_AD_CLOSE.containsMatchIn(node.contentDesc))
            ) {
                explicitHits.add(node)
                continue
            }

            if (ctx.isRuleEnabled(RULE_SHORT_SKIP)) {
                val shortText = node.text.length in 1..10 &&
                    SafetyGuards.SKIP_WORDS.containsMatchIn(node.text) &&
                    !SafetyGuards.NOT_AD_SKIP.containsMatchIn(node.text)
                val shortDesc = node.contentDesc.length in 1..10 &&
                    SafetyGuards.SKIP_WORDS.containsMatchIn(node.contentDesc) &&
                    !SafetyGuards.NOT_AD_SKIP.containsMatchIn(node.contentDesc)
                if (shortText || shortDesc) {
                    shortSkipHits.add(node)
                    continue
                }
            }

            if (ctx.isRuleEnabled(RULE_CUSTOM_KW) && snap.adContext && ctx.customKeywords.isNotEmpty()) {
                if (ctx.customKeywords.any { kw ->
                        node.text.contains(kw, ignoreCase = true) ||
                            node.contentDesc.contains(kw, ignoreCase = true)
                    }
                ) {
                    customHits.add(node)
                }
            }
        }

        SafetyGuards.pickSmallest(explicitHits)?.let { target ->
            return buildClickDecision(snap, RULE_EXPLICIT_CLOSE, "显式跳过词: ${target.combinedLabel.take(16)}", target)
        }
        SafetyGuards.pickSmallest(shortSkipHits)?.let { target ->
            return buildClickDecision(snap, RULE_SHORT_SKIP, "跳过按钮: ${target.combinedLabel.take(16)}", target)
        }
        SafetyGuards.pickSmallest(customHits)?.let { target ->
            return buildClickDecision(snap, RULE_CUSTOM_KW, "自定义词: ${target.combinedLabel.take(16)}", target)
        }
        return null
    }

    private fun buildClickDecision(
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
        const val RULE_EXPLICIT_CLOSE = "m1_explicit_ad_close"
        const val RULE_SHORT_SKIP = "m1_short_skip_word"
        const val RULE_CUSTOM_KW = "m1_custom_keyword"
    }
}
