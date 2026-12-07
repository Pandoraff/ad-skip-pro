package com.adskip.pro.core.detect

import com.adskip.pro.core.rules.M6VisionFallbackModule

data class ScreenshotCriterion(
    val ruleId: String,
    val reason: String,
    val tracePrefix: String,
    val hitsRequired: Int,
    private val gateOf: (Ambiguity) -> Boolean,
    private val observedOf: (ProbeFrame) -> Boolean,
    private val infoOf: (ProbeFrame) -> String,
    val skipWhenResolved: Boolean = true,
    val resetWhenSkipped: Boolean = true,
) {
    fun gate(ambiguity: Ambiguity): Boolean = gateOf(ambiguity)
    fun observed(probe: ProbeFrame): Boolean = observedOf(probe)
    fun info(probe: ProbeFrame): String = infoOf(probe)
}

class CriterionTally {
    var count = 0
    var lastCountedSeq = 0L
}

data class VisionEvaluation(
    val fired: ScreenshotCriterion?,
    val needConfirm: Boolean,
    val summary: String,
)

/**
 * 视觉判据裁决器：按优先级 信箱（结构） -> 橙色按钮（颜色） -> 底部提示栏，
 * 均要求连续两张不同截图命中才触发，严防正剧误划。
 */
class ScreenshotArbiter(
    private val criteria: List<ScreenshotCriterion> = defaultCriteria(),
) {
    private val tallies = Array(criteria.size) { CriterionTally() }

    fun resetCounts() {
        for (t in tallies) t.count = 0
    }

    fun evaluate(
        probe: ProbeFrame,
        ambiguity: Ambiguity,
        disabledRuleIds: Set<String>,
    ): VisionEvaluation {
        var resolved = false
        var fired: ScreenshotCriterion? = null
        val notes = mutableListOf<String>()

        for (i in criteria.indices) {
            val c = criteria[i]
            val t = tallies[i]
            if (c.ruleId in disabledRuleIds || !c.gate(ambiguity)) {
                t.count = 0
                continue
            }
            if (resolved && c.skipWhenResolved) {
                if (c.resetWhenSkipped) t.count = 0
                continue
            }
            val observed = c.observed(probe)
            if (observed && probe.seq != t.lastCountedSeq) {
                t.lastCountedSeq = probe.seq
                t.count++
            } else if (!observed) {
                t.count = 0
            }
            notes.add("${c.tracePrefix}:${c.info(probe)}(${t.count}/${c.hitsRequired})")
            if (t.count >= c.hitsRequired) {
                t.count = 0
                fired = c
                resolved = true
            }
        }
        val needConfirm = !resolved && criteria.indices.any {
            criteria[it].ruleId !in disabledRuleIds &&
                criteria[it].gate(ambiguity) &&
                criteria[it].observed(probe)
        }
        return VisionEvaluation(fired, needConfirm, notes.joinToString(" | "))
    }

    companion object {
        private const val HITS_REQUIRED = 2

        fun defaultCriteria(): List<ScreenshotCriterion> = listOf(
            ScreenshotCriterion(
                ruleId = M6VisionFallbackModule.RULE_PILLARBOX,
                reason = "视觉: 横屏竖屏素材",
                tracePrefix = "柱",
                hitsRequired = HITS_REQUIRED,
                gateOf = { it.landscape },
                observedOf = { it.pillar.hit },
                infoOf = { it.pillar.describe() },
            ),
            ScreenshotCriterion(
                ruleId = M6VisionFallbackModule.RULE_ORANGE_BUTTON,
                reason = "视觉: 横屏橙色按钮",
                tracePrefix = "橙",
                hitsRequired = HITS_REQUIRED,
                gateOf = { it.landscape },
                observedOf = { it.orange.hit },
                infoOf = { it.orange.describe() },
            ),
            ScreenshotCriterion(
                ruleId = M6VisionFallbackModule.RULE_BOTTOM_HINT_BAR,
                reason = "视觉: 底部上滑提示栏",
                tracePrefix = "栏",
                hitsRequired = HITS_REQUIRED,
                gateOf = { it.contentless },
                observedOf = { it.hint.hit },
                infoOf = { it.hint.describe() },
                resetWhenSkipped = false,
            ),
        )
    }
}
