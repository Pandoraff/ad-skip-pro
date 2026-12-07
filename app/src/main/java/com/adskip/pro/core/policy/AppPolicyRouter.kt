package com.adskip.pro.core.policy

import com.adskip.pro.core.model.AppPolicy
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.SuppressionRule
import com.adskip.pro.core.rules.ModuleIds
import com.adskip.pro.core.rules.RuleModule
import java.util.concurrent.ConcurrentHashMap

/**
 * 预设专项方案模板：方便用户一键把某个 App 设为专属模式，避免重复勾选模块。
 */
data class RulePreset(
    val id: String,
    val name: String,
    val description: String,
    val moduleIds: List<String>,
)

object RulePresets {
    const val PRESET_BYTEDANCE_DRAMA = "preset_bytedance_drama"
    const val PRESET_SPLASH_STRICT = "preset_splash_strict"
    const val PRESET_ALL_LIGHTWEIGHT = "preset_all_lightweight"

    val ALL_PRESETS: List<RulePreset> = listOf(
        RulePreset(
            id = PRESET_BYTEDANCE_DRAMA,
            name = "字节短剧 / 漫剧全套（红果系）",
            description = "专为红果免费短剧、红果免费漫剧优化：短剧上滑/倒计时预测 + 上下文关闭 + 穿山甲 SDK + 视觉像素兜底",
            moduleIds = listOf(
                ModuleIds.BYTEDANCE_DRAMA,
                ModuleIds.SDK_ALLIANCE,
                ModuleIds.CONTEXT_CLOSE,
                ModuleIds.VISION_FALLBACK,
            ),
        ),
        RulePreset(
            id = PRESET_SPLASH_STRICT,
            name = "极速开屏（低误触）",
            description = "仅启用通用跳过词与主流 SDK ID，不触发摇一摇盲点与视觉兜底",
            moduleIds = listOf(
                ModuleIds.GENERIC_SKIP,
                ModuleIds.SDK_ALLIANCE,
            ),
        ),
        RulePreset(
            id = PRESET_ALL_LIGHTWEIGHT,
            name = "全能通用（开屏 + 弹窗 + 摇一摇）",
            description = "包含开屏跳过、主流联盟 SDK、摇一摇弹窗与上下文角落关闭",
            moduleIds = listOf(
                ModuleIds.GENERIC_SKIP,
                ModuleIds.SDK_ALLIANCE,
                ModuleIds.TWIST_POPUP,
                ModuleIds.CONTEXT_CLOSE,
            ),
        ),
    )

    /** 除专属配置和免检白名单之外，其余普通 App 默认挂载的轻量通用模块 */
    val DEFAULT_GENERIC_MODULE_IDS: List<String> = listOf(
        ModuleIds.GENERIC_SKIP,
        ModuleIds.SDK_ALLIANCE,
        ModuleIds.TWIST_POPUP,
        ModuleIds.CONTEXT_CLOSE,
    )

    /** 开箱内置的专属 App 策略（红果免费短剧 + 红果免费漫剧平等获得全套支持） */
    fun defaultSeedPolicies(now: Long): List<AppPolicy> = listOf(
        AppPolicy(
            packageName = "com.phoenix.read",
            mode = AppPolicyMode.DEDICATED,
            presetId = PRESET_BYTEDANCE_DRAMA,
            enabledModuleIds = ALL_PRESETS.first { it.id == PRESET_BYTEDANCE_DRAMA }.moduleIds,
            updatedAt = now,
        ),
        AppPolicy(
            packageName = "com.kylin.read",
            mode = AppPolicyMode.DEDICATED,
            presetId = PRESET_BYTEDANCE_DRAMA,
            enabledModuleIds = ALL_PRESETS.first { it.id == PRESET_BYTEDANCE_DRAMA }.moduleIds,
            updatedAt = now,
        ),
        // 常见高隐私通讯/支付默认放入免检白名单，用户随时可在白名单页调整
        AppPolicy(packageName = "com.tencent.mm", mode = AppPolicyMode.BYPASS, updatedAt = now),
        AppPolicy(packageName = "com.eg.android.AlipayGphone", mode = AppPolicyMode.BYPASS, updatedAt = now),
    )
}

/**
 * 预编译后的单 App 执行路由，避免每次无障碍事件重复计算模块列表。
 */
data class ResolvedRoute(
    val packageName: String,
    val mode: AppPolicyMode,
    val modules: List<RuleModule>,
    val visionEnabled: Boolean,
    val disabledRuleIds: Set<String>,
    val customKeywords: List<String>,
    val cooldownMs: Long?,
)

/**
 * O(1) App 策略路由器：
 * 1. 先检查内置系统保护 -> BYPASS
 * 2. 查内存路由缓存 -> BYPASS / DEDICATED / DEFAULT_GENERIC
 * 3. 模块按 CostTier 自动升序排列，保证轻量节点规则优先短路执行
 */
class AppPolicyRouter(
    allModules: List<RuleModule>,
    private val selfPackageName: String = "",
) {
    private val moduleMap: Map<String, RuleModule> = allModules.associateBy { it.moduleId }

    @Volatile
    private var defaultGenericModuleIds: List<String> = RulePresets.DEFAULT_GENERIC_MODULE_IDS

    @Volatile
    private var globalCustomKeywords: List<String> = emptyList()

    @Volatile
    private var globalGenericEnabled: Boolean = true

    private val policyMap = ConcurrentHashMap<String, AppPolicy>()
    private val compiledCache = ConcurrentHashMap<String, ResolvedRoute>()

    fun registeredModules(): List<RuleModule> =
        moduleMap.values.sortedBy { it.costTier.order }

    fun updatePolicies(
        policies: List<AppPolicy>,
        genericEnabled: Boolean = globalGenericEnabled,
        genericModuleIds: List<String> = defaultGenericModuleIds,
        customKeywords: List<String> = globalCustomKeywords,
    ) {
        globalGenericEnabled = genericEnabled
        defaultGenericModuleIds = genericModuleIds
        globalCustomKeywords = customKeywords
        policyMap.clear()
        for (p in policies) {
            policyMap[p.packageName] = p
        }
        compiledCache.clear()
    }

    fun resolve(packageName: String): ResolvedRoute {
        if (SystemProtection.isSystemProtected(packageName, selfPackageName)) {
            return ResolvedRoute(
                packageName = packageName,
                mode = AppPolicyMode.BYPASS,
                modules = emptyList(),
                visionEnabled = false,
                disabledRuleIds = emptySet(),
                customKeywords = emptyList(),
                cooldownMs = null,
            )
        }
        return compiledCache.computeIfAbsent(packageName) { pkg ->
            val policy = policyMap[pkg]
            when (policy?.mode) {
                AppPolicyMode.BYPASS -> ResolvedRoute(
                    packageName = pkg,
                    mode = AppPolicyMode.BYPASS,
                    modules = emptyList(),
                    visionEnabled = false,
                    disabledRuleIds = emptySet(),
                    customKeywords = emptyList(),
                    cooldownMs = null,
                )

                AppPolicyMode.DEDICATED -> {
                    val orderedIds = policy.enabledModuleIds.distinct()
                    val vision = ModuleIds.VISION_FALLBACK in orderedIds
                    val nodeModules = orderedIds
                        .mapNotNull { moduleMap[it] }
                        .sortedBy { it.costTier.order }
                    ResolvedRoute(
                        packageName = pkg,
                        mode = AppPolicyMode.DEDICATED,
                        modules = nodeModules,
                        visionEnabled = vision,
                        disabledRuleIds = policy.disabledRuleIds,
                        customKeywords = (policy.customKeywords + globalCustomKeywords).distinct(),
                        cooldownMs = policy.cooldownMs,
                    )
                }

                AppPolicyMode.DEFAULT_GENERIC, null -> {
                    if (!globalGenericEnabled) {
                        ResolvedRoute(
                            packageName = pkg,
                            mode = AppPolicyMode.BYPASS,
                            modules = emptyList(),
                            visionEnabled = false,
                            disabledRuleIds = emptySet(),
                            customKeywords = emptyList(),
                            cooldownMs = null,
                        )
                    } else {
                        val disabled = policy?.disabledRuleIds ?: emptySet()
                        val vision = ModuleIds.VISION_FALLBACK in defaultGenericModuleIds
                        val nodeModules = defaultGenericModuleIds
                            .distinct()
                            .mapNotNull { moduleMap[it] }
                            .sortedBy { it.costTier.order }
                        ResolvedRoute(
                            packageName = pkg,
                            mode = AppPolicyMode.DEFAULT_GENERIC,
                            modules = nodeModules,
                            visionEnabled = vision,
                            disabledRuleIds = disabled,
                            customKeywords = ((policy?.customKeywords ?: emptyList()) + globalCustomKeywords).distinct(),
                            cooldownMs = policy?.cooldownMs,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 误识别豁免匹配器：按 packageName 分桶常驻内存，执行动作前 O(1) 拦截已标记的误识别。
 */
class SuppressionMatcher {
    private val byPackage = ConcurrentHashMap<String, List<SuppressionRule>>()

    fun updateRules(rules: List<SuppressionRule>) {
        val grouped = rules.groupBy { it.packageName }
        byPackage.clear()
        byPackage.putAll(grouped)
    }

    fun findMatchingSuppression(signature: NodeSignature): SuppressionRule? {
        val list = byPackage[signature.packageName] ?: return null
        return list.firstOrNull { it.matches(signature) }
    }

    fun isSuppressed(decision: MatchDecision): Boolean =
        findMatchingSuppression(decision.signature) != null
}
