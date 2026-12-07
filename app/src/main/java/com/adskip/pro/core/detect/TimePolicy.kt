package com.adskip.pro.core.detect

import com.adskip.pro.core.vision.HintBarEvidence
import com.adskip.pro.core.vision.OrangeEvidence
import com.adskip.pro.core.vision.PillarboxEvidence

/**
 * 广告上滑补扫链（吸收自 ad-auto，支持离线时钟注入单测）。
 */
class AdSwipeChain(
    private val minRetryGapMs: Long = 700L,
    private val fastAttempts: Int = 7,
    private val watchdogGapMs: Long = 1_500L,
    private val totalBudgetMs: Long = 40_000L,
    private val maxAttempts: Int = 30,
    private val streakResetMs: Long = 10_000L,
) {
    var streak = 0
        private set
    var chainStartedAt = 0L
        private set
    var lastSwipeAt = 0L
        private set
    private var active = false

    fun reset() {
        streak = 0
        chainStartedAt = 0L
        active = false
    }

    fun resetIfStale(now: Long) {
        if (active && now - lastSwipeAt > streakResetMs) reset()
    }

    fun chainElapsed(now: Long): Long = if (!active) 0L else now - chainStartedAt
    private fun currentGap(): Long = if (streak < fastAttempts) minRetryGapMs else watchdogGapMs

    fun allowsRetry(now: Long): Boolean =
        streak in 1 until maxAttempts &&
            chainElapsed(now) <= totalBudgetMs &&
            now - lastSwipeAt >= currentGap()

    fun onSwipe(now: Long): Long? {
        if (!active) {
            chainStartedAt = now
            active = true
        }
        streak += 1
        lastSwipeAt = now
        val inBudget = streak < maxAttempts && now - chainStartedAt <= totalBudgetMs
        return when {
            !inBudget -> null
            streak < fastAttempts -> minRetryGapMs
            else -> watchdogGapMs
        }
    }
}

/**
 * 动作冷却控制。
 */
class ActionCooldown(
    private val defaultIntervalMs: Long = 1_200L,
    private val longCooldownMs: Long = 5_000L,
) {
    var nextAllowedAt = 0L
        private set
    var lastActionAt = 0L
        private set

    fun allows(now: Long): Boolean = now >= nextAllowedAt
    fun remaining(now: Long): Long = (nextAllowedAt - now).coerceAtLeast(50L)
    fun clear() {
        nextAllowedAt = 0L
    }

    fun arm(now: Long, longCooldown: Boolean, customIntervalMs: Long? = null) {
        val gap = when {
            customIntervalMs != null && customIntervalMs > 0L -> customIntervalMs
            longCooldown -> longCooldownMs
            else -> defaultIntervalMs
        }
        nextAllowedAt = now + gap
        lastActionAt = now
    }
}

/**
 * 持久性确认闸门（稀疏树等缺失型判据需连续观测满 confirmMs 才允许动作）。
 */
class PersistenceGate(private val confirmMs: Long = 800L) {
    private var sinceAt = 0L

    fun observe(now: Long, active: Boolean): Long? {
        if (!active) {
            sinceAt = 0L
            return null
        }
        if (sinceAt == 0L) sinceAt = now
        val held = now - sinceAt
        return if (held >= confirmMs) null else confirmMs - held
    }

    fun clear() {
        sinceAt = 0L
    }
}

/**
 * 倒计时精准预测器（借鉴 hongguo-ad-skipper）：
 * 记录倒计时归零的预期时间并随屏幕刷新的秒数不断校正，归零瞬间触发复扫上滑。
 */
class CountdownPredictor {
    var deadlineMs: Long = 0L
        private set

    fun observe(now: Long, remainingSec: Int?): Long? {
        if (remainingSec == null || remainingSec <= 0) {
            deadlineMs = 0L
            return null
        }
        val estimated = now + remainingSec * 1_000L + 250L
        deadlineMs = if (deadlineMs == 0L || estimated < deadlineMs) estimated else deadlineMs
        return (deadlineMs - now).coerceAtLeast(300L)
    }

    fun clear() {
        deadlineMs = 0L
    }
}

class ProbeFrame(
    val seq: Long,
    val orange: OrangeEvidence,
    val hint: HintBarEvidence,
    val pillar: PillarboxEvidence,
)

class Ambiguity(val landscape: Boolean, val contentless: Boolean) {
    val any: Boolean get() = landscape || contentless
}

class ScreenshotBudget(
    val maxPolls: Int = 40,
    val pollMs: Long = 1_500L,
    val idleMs: Long = 8_000L,
    private val freshMs: Long = 2_500L,
) {
    var pollsLeft = maxPolls
        private set
    var nextPollAt = 0L
        private set

    fun reset() {
        pollsLeft = maxPolls
        nextPollAt = 0L
    }

    fun freshWindowMs(): Long = if (pollsLeft > 0) freshMs else idleMs

    fun takePoll(now: Long, cooldownUntil: Long): Long? {
        if (now < nextPollAt) return null
        if (pollsLeft > 0) pollsLeft--
        val wait = when {
            now < cooldownUntil -> (cooldownUntil - now).coerceAtLeast(200L)
            pollsLeft > 0 -> pollMs
            else -> idleMs
        }
        nextPollAt = now + wait
        return wait
    }
}

class ScreenshotProbe(
    private val budget: ScreenshotBudget = ScreenshotBudget(),
    private val intervalMs: Long = 1_200L,
    val retryDelayMs: Long = 1_300L,
) {
    @Volatile var seq = 0L; private set
    @Volatile var last: ProbeFrame? = null; private set
    @Volatile var resultAt = 0L; private set
    @Volatile var inFlight = false; private set
    private var lastRequestAt = 0L

    fun allowsRequest(now: Long): Boolean = !inFlight && now - lastRequestAt >= intervalMs

    fun markRequested(now: Long) {
        inFlight = true
        lastRequestAt = now
    }

    fun markFailed() {
        inFlight = false
    }

    fun publish(orange: OrangeEvidence, hint: HintBarEvidence, pillar: PillarboxEvidence, now: Long) {
        seq++
        last = ProbeFrame(seq, orange, hint, pillar)
        resultAt = now
        inFlight = false
    }

    fun isFresh(now: Long): Boolean = resultAt != 0L && now - resultAt <= budget.freshWindowMs()

    fun consume() {
        resultAt = 0L
    }

    fun resetAll() {
        resultAt = 0L
        budget.reset()
    }

    fun takePoll(now: Long, cooldownUntil: Long): Long? = budget.takePoll(now, cooldownUntil)
}
