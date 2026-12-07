package com.adskip.pro.core.rules

import com.adskip.pro.core.model.ActionKind
import com.adskip.pro.core.model.MatchDecision
import com.adskip.pro.core.model.NodeSignature
import com.adskip.pro.core.model.SnapshotNode
import com.adskip.pro.core.model.UiSnapshot

/**
 * M5: 字节系短剧 / 漫剧专属模块（融合 ad-auto + hongguo-ad-skipper + hongguo-adblock）。
 * 不再硬编码限制 com.phoenix.read：凡路由挂载本模块的 App（如红果短剧 com.phoenix.read、
 * 红果漫剧 com.kylin.read 及同类字节短剧 App）均可平等享受完整能力。
 */
class M5BytedanceDramaModule : RuleModule {
    override val moduleId = ModuleIds.BYTEDANCE_DRAMA
    override val displayName = "字节短剧 / 漫剧专属引擎"
    override val description = "专为红果免费短剧、红果免费漫剧设计：倒计时优先跳、上滑划走、直播/试玩/商城卡片与稀疏树兜底"
    override val costTier = CostTier.CONTEXT_HEURISTIC
    override val subRules = listOf(
        RuleMeta(RULE_COUNTDOWN_SKIP_CLICK, "倒计时中优先点跳过", "倒计时期间若存在可点跳过/关闭按钮直接点掉"),
        RuleMeta(RULE_SWIPE_HINT, "显式上滑提示划走", "识别「上滑继续观看/上滑继续看短剧/漫剧」自动上滑"),
        RuleMeta(RULE_LIVE_RENDER_VIEW, "直播样式广告渲染视图", "识别 ttlive_player_render_view 立即上滑"),
        RuleMeta(RULE_TEXTURE_SURFACE, "竖屏自绘 TextureView 广告", "识别竖屏 0 字 TextureView 游戏试玩广告"),
        RuleMeta(RULE_AD_ITEM_CONTAINER, "广告 Feed Item 容器", "识别 ay0 + i0t 双广告容器 ID"),
        RuleMeta(RULE_CLAIM_CTA, "穿山甲「立即领取」视频广告", "无正剧控件且出现可点「立即领取」按钮时上滑"),
        RuleMeta(RULE_SHOP_CARD, "穿山甲商城卡片广告", "识别「好物省心选」等极简商城卡片并上滑"),
        RuleMeta(RULE_AD_BADGE, "全屏「广告」角标", "识别屏幕边缘「广告」角标并上滑划走"),
        RuleMeta(RULE_LIVE_SHOPPING, "直播带货广告文案", "识别「直播中/讲解中 + 已售」特征并上滑"),
        RuleMeta(RULE_COUNTDOWN_CONTINUE, "倒计时继续观看按钮", "倒计时上下文中点击「继续观看/继续播放」"),
        RuleMeta(RULE_SPARSE_TREE, "竖屏稀疏树兜底(800ms确认)", "竖屏 0 字 + 视频层 + 无滚动 + 无正剧控件"),
    )

    override fun evaluate(ctx: DetectionContext): MatchDecision? {
        val snap = ctx.snapshot

        // 0) 倒计时中优先尝试点击可点「跳过 / 关闭」按钮（不等倒计时傻等）
        if (ctx.isRuleEnabled(RULE_COUNTDOWN_SKIP_CLICK) &&
            snap.hasCountdown && !snap.hasUpcomingAd && !snap.hasPlaybackControls
        ) {
            findClickableByKeywords(snap, COUNTDOWN_PRIORITY_CLICK_WORDS)?.let { target ->
                return MatchDecision(
                    moduleId = moduleId,
                    ruleId = RULE_COUNTDOWN_SKIP_CLICK,
                    reason = "倒计时优先点击: ${target.combinedLabel.take(14)}",
                    actionKind = ActionKind.CLICK_NODE,
                    targetNodeIndex = target.index,
                    tapX = target.bounds.centerX,
                    tapY = target.bounds.centerY,
                    signature = NodeSignature.fromNode(snap, moduleId, RULE_COUNTDOWN_SKIP_CLICK, target),
                )
            }
        }

        // 1) 显式「上滑继续观看短剧/漫剧」提示（处于锁滑倒计时如「5s后可继续上滑」时先不白划）
        if (ctx.isRuleEnabled(RULE_SWIPE_HINT) && !snap.hasSwipeLock) {
            val matchedKw = SafetyGuards.SWIPE_UP_KEYWORDS.firstOrNull {
                snap.pageText.contains(it) || snap.compactPageText.contains(it)
            }
            if (matchedKw != null) {
                val matchedNode = snap.nodes.firstOrNull { n ->
                    n.text.contains(matchedKw) || n.contentDesc.contains(matchedKw)
                }
                return swipeDecision(snap, RULE_SWIPE_HINT, "上滑提示: $matchedKw", matchedNode, immediate = false, longCooldown = false)
            }
        }

        // 2) 正剧播放保护闸门：出现倍速/选集/第X集/弹幕等原生播放控件，绝不误伤正剧
        if (snap.hasPlaybackControls) return null

        // 3) 直播样式广告具名渲染视图 ttlive_player_render_view
        if (ctx.isRuleEnabled(RULE_LIVE_RENDER_VIEW)) {
            val liveView = snap.nodes.firstOrNull { it.viewId == AD_RENDER_VIEW_ID }
            if (liveView != null) {
                return swipeDecision(snap, RULE_LIVE_RENDER_VIEW, "直播广告(渲染视图)", liveView, immediate = true, longCooldown = true)
            }
        }

        // 4) 竖屏无 ID TextureView 自绘创意广告
        if (ctx.isRuleEnabled(RULE_TEXTURE_SURFACE) &&
            snap.isPortrait &&
            snap.textLen <= SPARSE_MAX_TEXT_LEN &&
            !(snap.hasScrollableContent && snap.pageText.isNotEmpty()) &&
            snap.hasTextureView
        ) {
            val tex = snap.nodes.firstOrNull { it.className.contains("TextureView") }
            return swipeDecision(snap, RULE_TEXTURE_SURFACE, "广告(TextureView自绘)", tex, immediate = true, longCooldown = true)
        }

        // 5) 广告 Feed Item 容器（ay0 + i0t 双容器同时存在）
        if (ctx.isRuleEnabled(RULE_AD_ITEM_CONTAINER)) {
            val hasAll = AD_ITEM_CONTAINER_IDS.all { id -> snap.nodes.any { it.viewId == id } }
            if (hasAll) {
                return swipeDecision(snap, RULE_AD_ITEM_CONTAINER, "广告(Feed容器)", null, immediate = true, longCooldown = true)
            }
        }

        // 6) 穿山甲视频广告「立即领取」按钮（兼容短剧与漫剧，不限死包名）
        if (ctx.isRuleEnabled(RULE_CLAIM_CTA)) {
            val claim = snap.nodes.firstOrNull { n ->
                n.isVisibleToUser &&
                    (n.text.contains("立即领取") || n.contentDesc.contains("立即领取")) &&
                    (n.isClickable || SafetyGuards.findClickableAncestor(snap, n) != null)
            }
            if (claim != null) {
                return swipeDecision(snap, RULE_CLAIM_CTA, "穿山甲广告(立即领取)", claim, immediate = false, longCooldown = true)
            }
        }

        // 7) 穿山甲商城卡片广告（好物省心选 + 极少文字节点）
        if (ctx.isRuleEnabled(RULE_SHOP_CARD) && isShopCardAd(snap)) {
            val banner = snap.nodes.firstOrNull { it.contentDesc.contains(SHOP_CARD_BANNER) || it.text.contains(SHOP_CARD_BANNER) }
            return swipeDecision(snap, RULE_SHOP_CARD, "穿山甲广告(商城卡片)", banner, immediate = true, longCooldown = true)
        }

        // 8) 全屏广告「广告」角标（无倒计时、非即将进入广告）
        if (ctx.isRuleEnabled(RULE_AD_BADGE) && !snap.hasCountdown && !snap.hasUpcomingAd) {
            findAdBadgeNode(snap)?.let { badge ->
                return swipeDecision(snap, RULE_AD_BADGE, "穿山甲广告(角标)", badge, immediate = false, longCooldown = true)
            }
        }

        // 9) 直播带货样式广告（直播中 / 讲解中 + 已售，无角标无倒计时）
        if (ctx.isRuleEnabled(RULE_LIVE_SHOPPING) && !snap.hasCountdown && !snap.hasUpcomingAd) {
            val compact = snap.compactPageText
            val hasLiveShop = (compact.contains("直播中") || compact.contains("讲解中")) &&
                (compact.contains("已售") || compact.contains("去购买") || compact.contains("抢购"))
            if (hasLiveShop) {
                return swipeDecision(snap, RULE_LIVE_SHOPPING, "直播购物广告", null, immediate = false, longCooldown = true)
            }
        }

        // 10) 倒计时结束后出现的「继续观看 / 继续播放」
        if (ctx.isRuleEnabled(RULE_COUNTDOWN_CONTINUE) && snap.hasCountdown) {
            findClickableByKeywords(snap, CONTINUE_WATCH_WORDS)?.let { target ->
                return MatchDecision(
                    moduleId = moduleId,
                    ruleId = RULE_COUNTDOWN_CONTINUE,
                    reason = "继续观看按钮: ${target.combinedLabel.take(14)}",
                    actionKind = ActionKind.CLICK_NODE,
                    targetNodeIndex = target.index,
                    tapX = target.bounds.centerX,
                    tapY = target.bounds.centerY,
                    signature = NodeSignature.fromNode(snap, moduleId, RULE_COUNTDOWN_CONTINUE, target),
                )
            }
        }

        // 11) 竖屏稀疏树兜底（强制 800ms 持续确认，防止过渡帧误判）
        if (ctx.isRuleEnabled(RULE_SPARSE_TREE) &&
            snap.isPortrait &&
            snap.textLen <= SPARSE_MAX_TEXT_LEN &&
            snap.hasVideoSurface &&
            !snap.hasScrollableContent
        ) {
            return swipeDecision(
                snap,
                RULE_SPARSE_TREE,
                "广告(竖屏稀疏树)",
                null,
                immediate = true,
                longCooldown = true,
                requirePersistence = true,
            )
        }

        return null
    }

    private fun isShopCardAd(snap: UiSnapshot): Boolean {
        val textNodes = snap.nodes.count { it.text.isNotEmpty() || it.contentDesc.isNotEmpty() }
        if (textNodes == 0 || textNodes > MAX_SHOP_CARD_TEXT_NODES) return false
        return snap.compactPageText.contains(SHOP_CARD_BANNER)
    }

    private fun findAdBadgeNode(snap: UiSnapshot): SnapshotNode? {
        return snap.nodes.firstOrNull { n ->
            if (!n.isVisibleToUser) return@firstOrNull false
            val t = n.text.trim()
            val d = n.contentDesc.trim()
            val isBadgeText = t == "广告" || d == "广告" || t.startsWith("广告 ") || d.startsWith("广告 ")
            if (!isBadgeText) return@firstOrNull false
            if (snap.screenWidth <= 0 || snap.screenHeight <= 0) return@firstOrNull true
            // 位于顶部 35% 或底部 30% 的边缘角标，排除屏幕中部普通文案
            val b = n.bounds
            b.width in 1..(snap.screenWidth / 3) &&
                (b.top < snap.screenHeight * 0.35f || b.bottom > snap.screenHeight * 0.70f)
        }
    }

    private fun findClickableByKeywords(snap: UiSnapshot, keywords: List<String>): SnapshotNode? {
        val hits = mutableListOf<SnapshotNode>()
        for (node in snap.nodes) {
            if (!node.isVisibleToUser || node.isEditable) continue
            if (SafetyGuards.isHandsOff(node) || SafetyGuards.isDangerous(node)) continue
            val label = node.combinedLabel
            if (label.isEmpty() || SafetyGuards.isGuideHint(label)) continue
            if (keywords.any { kw ->
                    node.text.contains(kw, ignoreCase = true) || node.contentDesc.contains(kw, ignoreCase = true)
                }
            ) {
                val clickable = SafetyGuards.findClickableAncestor(snap, node) ?: node
                hits.add(clickable)
            }
        }
        return SafetyGuards.pickSmallest(hits)
    }

    private fun swipeDecision(
        snap: UiSnapshot,
        ruleId: String,
        reason: String,
        node: SnapshotNode?,
        immediate: Boolean,
        longCooldown: Boolean,
        requirePersistence: Boolean = false,
    ): MatchDecision = MatchDecision(
        moduleId = moduleId,
        ruleId = ruleId,
        reason = reason,
        actionKind = ActionKind.SWIPE_UP,
        targetNodeIndex = node?.index,
        immediate = immediate,
        longCooldown = longCooldown,
        requirePersistence = requirePersistence,
        signature = NodeSignature.fromNode(snap, moduleId, ruleId, node),
    )

    companion object {
        const val RULE_COUNTDOWN_SKIP_CLICK = "m5_countdown_skip_click"
        const val RULE_SWIPE_HINT = "m5_swipe_hint"
        const val RULE_LIVE_RENDER_VIEW = "m5_live_render_view"
        const val RULE_TEXTURE_SURFACE = "m5_texture_surface"
        const val RULE_AD_ITEM_CONTAINER = "m5_ad_item_container"
        const val RULE_CLAIM_CTA = "m5_pangle_claim_cta"
        const val RULE_SHOP_CARD = "m5_shop_card_banner"
        const val RULE_AD_BADGE = "m5_ad_badge"
        const val RULE_LIVE_SHOPPING = "m5_live_shopping"
        const val RULE_COUNTDOWN_CONTINUE = "m5_countdown_continue"
        const val RULE_SPARSE_TREE = "m5_sparse_tree"

        const val AD_RENDER_VIEW_ID = "ttlive_player_render_view"
        private val AD_ITEM_CONTAINER_IDS = listOf("ay0", "i0t")
        private const val SHOP_CARD_BANNER = "好物省心选"
        private const val MAX_SHOP_CARD_TEXT_NODES = 6
        const val SPARSE_MAX_TEXT_LEN = 30

        private val COUNTDOWN_PRIORITY_CLICK_WORDS = listOf(
            "跳过广告", "跳过此广告", "跳過廣告", "Skip Ad", "跳过", "关闭广告", "关闭此条广告",
        )
        private val CONTINUE_WATCH_WORDS = listOf("继续观看", "继续播放", "立即观看", "立即播放")
    }
}
