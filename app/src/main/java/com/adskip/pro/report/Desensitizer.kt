package com.adskip.pro.report

import com.adskip.pro.core.model.SkipHistoryRecord
import com.adskip.pro.core.model.UiSnapshot

/**
 * 端侧隐私脱敏过滤器（纯 Kotlin，可单测）：
 * 上报给 GitHub Issues 前强制清洗隐私数据——
 * 1. 跳过所有 EditText / 输入框内容；
 * 2. 替换手机号、身份证号、邮箱、银行卡等敏感模式；
 * 3. 裁剪长文本（超过 28 字视为正文或聊天内容，仅保留长度标记）；
 */
object Desensitizer {
    private val PHONE_REGEX = Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)")
    private val ID_CARD_REGEX = Regex("(?<!\\d)\\d{17}[\\dXx](?!\\d)")
    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val LONG_DIGITS_REGEX = Regex("\\d{10,}")

    fun sanitizeShortText(raw: String, maxLen: Int = 28): String {
        if (raw.isBlank()) return ""
        val trimmed = raw.trim().replace(Regex("\\s+"), " ")
        if (trimmed.length > maxLen) {
            return "<text len=${trimmed.length}>"
        }
        return trimmed
            .replace(ID_CARD_REGEX, "<id>")
            .replace(PHONE_REGEX, "<phone>")
            .replace(EMAIL_REGEX, "<email>")
            .replace(LONG_DIGITS_REGEX, "<num>")
    }

    /** 将整棵 UiSnapshot 压成高信息密度、零隐私风险的脱敏结构摘要（用于漏判上报） */
    fun buildDesensitizedTreeSummary(snapshot: UiSnapshot, maxNodes: Int = 60): String {
        val sb = StringBuilder()
        sb.appendLine("pkg=${snapshot.packageName} act=${snapshot.activityName}")
        sb.appendLine("screen=${snapshot.screenWidth}x${snapshot.screenHeight} density=${snapshot.density} portrait=${snapshot.isPortrait}")
        sb.appendLine(
            "stats: visited=${snapshot.totalVisitedNodes} kept=${snapshot.nodes.size} textLen=${snapshot.textLen} " +
                "surface=${snapshot.hasVideoSurface} tex=${snapshot.hasTextureView} scroll=${snapshot.hasScrollableContent} " +
                "webView=${snapshot.hasWebView} adCtx=${snapshot.adContext} cd=${snapshot.hasCountdown}(${snapshot.remainingCountdownSec ?: "-"}) " +
                "lock=${snapshot.hasSwipeLock} playback=${snapshot.hasPlaybackControls}",
        )
        if (snapshot.classHistogram.isNotEmpty()) {
            sb.appendLine("cls=${snapshot.classHistogram}")
        }
        sb.appendLine("--- key nodes (desensitized) ---")
        var count = 0
        for (n in snapshot.nodes) {
            if (count >= maxNodes) {
                sb.appendLine("... (${snapshot.nodes.size - count} more nodes omitted)")
                break
            }
            if (!n.isVisibleToUser) continue
            val shortCls = n.className.substringAfterLast('.')
            val safeText = if (n.isEditable) "<editable>" else sanitizeShortText(n.text)
            val safeDesc = if (n.isEditable) "<editable>" else sanitizeShortText(n.contentDesc)
            if (safeText.isEmpty() && safeDesc.isEmpty() && n.viewId.isEmpty() && !n.isClickable && !shortCls.contains("Surface") && !shortCls.contains("Texture")) {
                continue
            }
            sb.append("#${n.index} $shortCls")
            if (n.viewId.isNotEmpty()) sb.append(" id=${n.viewId}")
            if (n.isClickable) sb.append(" [C]")
            if (safeText.isNotEmpty()) sb.append(" t=\"$safeText\"")
            if (safeDesc.isNotEmpty()) sb.append(" d=\"$safeDesc\"")
            sb.appendLine(" ${n.bounds}")
            count++
        }
        return sb.toString().trimEnd()
    }

    /** 构造误识别上报的结构化正文 */
    fun buildFalsePositiveMarkdown(
        record: SkipHistoryRecord,
        userCategory: String,
        userNote: String,
        appVersion: String,
        deviceInfo: String,
    ): String = buildString {
        appendLine("## 误识别反馈 (False Positive)")
        appendLine("- **问题类型**: $userCategory")
        if (userNote.isNotBlank()) appendLine("- **用户补充**: ${sanitizeShortText(userNote, 160)}")
        appendLine("- **目标 App**: `${record.appName}` (`${record.packageName}`) ver=`${record.targetAppVersion}`")
        appendLine("- **界面 Activity**: `${record.activityName}`")
        appendLine("- **命中模块 / 子规则**: `${record.moduleId}` / `${record.ruleId}`")
        appendLine("- **命中原因**: `${record.matchReason}`")
        appendLine("- **执行动作**: `${record.actionType}` `${record.actionCoords}`")
        appendLine("- **客户端环境**: AdSkip Pro `$appVersion` | $deviceInfo")
        appendLine()
        appendLine("### 脱敏节点指纹")
        appendLine("```text")
        appendLine("viewId=${record.signature.viewId}")
        appendLine("class=${record.signature.className}")
        appendLine("normalizedText=${sanitizeShortText(record.signature.normalizedText, 40)}")
        appendLine("quantizedBounds=${record.signature.quantizedBounds}")
        appendLine("```")
        appendLine()
        appendLine("### 上下文摘要")
        appendLine("```text")
        appendLine(record.contextSummary)
        appendLine("```")
    }

    /** 构造「识别命中但操作失败 / 未生效」的结构化正文 */
    fun buildActionFailedMarkdown(
        record: SkipHistoryRecord,
        userCategory: String,
        userNote: String,
        appVersion: String,
        deviceInfo: String,
        autoReported: Boolean = false,
    ): String = buildString {
        appendLine("## 识别命中但操作未成功 (Action Failed / Ineffective)")
        appendLine("- **上报来源**: ${if (autoReported) "系统自动无感诊断" else "用户历史页一键上报"}")
        appendLine("- **问题现象**: $userCategory")
        if (userNote.isNotBlank()) appendLine("- **用户补充**: ${sanitizeShortText(userNote, 160)}")
        appendLine("- **目标 App**: `${record.appName}` (`${record.packageName}`) ver=`${record.targetAppVersion}`")
        appendLine("- **界面 Activity**: `${record.activityName}`")
        appendLine("- **命中模块 / 子规则**: `${record.moduleId}` / `${record.ruleId}`")
        appendLine("- **识别依据**: `${record.matchReason}`")
        appendLine("- **执行结果**: `${record.execOutcome.name}` (${record.execOutcome.label})")
        appendLine("- **尝试动作**: `${record.actionType}` `${record.actionCoords}`")
        if (record.failureDetail.isNotBlank()) {
            appendLine("- **失败 / 未生效详情**: `${record.failureDetail}`")
        }
        appendLine("- **客户端环境**: AdSkip Pro `$appVersion` | $deviceInfo")
        appendLine()
        appendLine("### 脱敏目标控件指纹")
        appendLine("```text")
        appendLine("viewId=${record.signature.viewId}")
        appendLine("class=${record.signature.className}")
        appendLine("normalizedText=${sanitizeShortText(record.signature.normalizedText, 40)}")
        appendLine("quantizedBounds=${record.signature.quantizedBounds}")
        appendLine("```")
        appendLine()
        appendLine("### 上下文摘要")
        appendLine("```text")
        appendLine(record.contextSummary)
        appendLine("```")
    }

    /** 构造漏识别上报的结构化正文 */
    fun buildMissedAdMarkdown(
        snapshot: UiSnapshot,
        appName: String,
        targetAppVersion: String,
        routeSummary: String,
        userCategory: String,
        userNote: String,
        appVersion: String,
        deviceInfo: String,
        diagnosticExtra: String = "",
    ): String = buildString {
        appendLine("## 漏识别广告反馈 (Missed Ad)")
        appendLine("- **广告形态**: $userCategory")
        if (userNote.isNotBlank()) appendLine("- **用户补充**: ${sanitizeShortText(userNote, 160)}")
        appendLine("- **目标 App**: `$appName` (`${snapshot.packageName}`) ver=`$targetAppVersion`")
        appendLine("- **当前策略与诊断**: `$routeSummary`")
        appendLine("- **客户端环境**: AdSkip Pro `$appVersion` | $deviceInfo")
        if (diagnosticExtra.isNotBlank()) {
            appendLine()
            appendLine("### 窗口与视觉诊断")
            appendLine("```text")
            appendLine(diagnosticExtra.trimEnd())
            appendLine("```")
        }
        appendLine()
        appendLine("### 脱敏界面结构快照")
        appendLine("```text")
        appendLine(buildDesensitizedTreeSummary(snapshot))
        appendLine("```")
    }
}
