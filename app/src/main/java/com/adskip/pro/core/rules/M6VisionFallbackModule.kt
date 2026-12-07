package com.adskip.pro.core.rules

import com.adskip.pro.core.model.MatchDecision

/**
 * M6: 视觉像素兜底模块（元数据声明与配置锚点）。
 * 实际像素分析由 DetectionEngine + ScreenshotArbiter 异步节流触发，仅在 L1/L2 未命中且
 * 当前 App 路由明确挂载了 M6 时启用，彻底避免普通 App 产生截图开销。
 */
class M6VisionFallbackModule : RuleModule {
    override val moduleId = ModuleIds.VISION_FALLBACK
    override val displayName = "无文字自绘广告视觉兜底"
    override val description = "通过内存像素统计（不做 OCR、不存图）识别横屏竖屏素材、橙色按钮与底部上滑提示栏"
    override val costTier = CostTier.VISION_SCREENSHOT
    override val subRules = listOf(
        RuleMeta(RULE_PILLARBOX, "横屏竖屏素材 (Pillarbox)", "识别横屏容器内带模糊填充的竖屏广告"),
        RuleMeta(RULE_ORANGE_BUTTON, "横屏实心橙色 CTA 按钮", "识别横屏广告底部宽条或右下角实心橙色按钮"),
        RuleMeta(RULE_BOTTOM_HINT_BAR, "底部纯黑「上滑继续」提示栏", "识别无视频层页面底部纯黑居中白字提示栏"),
    )

    override fun evaluate(ctx: DetectionContext): MatchDecision? = null

    companion object {
        const val RULE_PILLARBOX = "m6_vision_pillarbox"
        const val RULE_ORANGE_BUTTON = "m6_vision_orange_button"
        const val RULE_BOTTOM_HINT_BAR = "m6_vision_bottom_hint_bar"
    }
}

object RuleRegistry {
    fun createAllModules(): List<RuleModule> = listOf(
        M1GenericSkipModule(),
        M2SdkAllianceModule(),
        M3TwistPopupModule(),
        M4ContextCloseModule(),
        M5BytedanceDramaModule(),
        M6VisionFallbackModule(),
    )
}
