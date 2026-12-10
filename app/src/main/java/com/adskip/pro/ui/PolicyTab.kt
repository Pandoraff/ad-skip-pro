package com.adskip.pro.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adskip.pro.core.model.AppPolicy
import com.adskip.pro.core.model.AppPolicyMode
import com.adskip.pro.core.policy.RulePresets
import com.adskip.pro.core.policy.SystemProtection
import com.adskip.pro.data.AppRepository
import com.adskip.pro.data.InstalledAppInfo

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PolicyTab(repo: AppRepository) {
    val policies by repo.policies.collectAsState()
    val installedApps by repo.installedApps.collectAsState()

    var subTab by remember { mutableIntStateOf(0) }
    var editingPolicy by remember { mutableStateOf<AppPolicy?>(null) }
    var pickingForMode by remember { mutableStateOf<AppPolicyMode?>(null) }

    val dedicatedPolicies = policies.filter { it.mode == AppPolicyMode.DEDICATED }
    val bypassPolicies = policies.filter { it.mode == AppPolicyMode.BYPASS }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = subTab,
            containerColor = AdSkipColors.Canvas,
            contentColor = AdSkipColors.Emerald,
        ) {
            Tab(selected = subTab == 0, onClick = { subTab = 0 }, text = { Text("专项引擎(${dedicatedPolicies.size})", fontWeight = FontWeight.Medium) })
            Tab(selected = subTab == 1, onClick = { subTab = 1 }, text = { Text("白名单(${bypassPolicies.size})", fontWeight = FontWeight.Medium) })
            Tab(selected = subTab == 2, onClick = { subTab = 2 }, text = { Text("通用规则", fontWeight = FontWeight.Medium) })
        }

        when (subTab) {
            0 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "仅对这些 App 运行指定模块组合，隔离通用扫描",
                            style = MaterialTheme.typography.bodySmall,
                            color = AdSkipColors.SlateMuted,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Button(
                            onClick = { pickingForMode = AppPolicyMode.DEDICATED },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("+ 添加 App")
                        }
                    }

                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(dedicatedPolicies, key = { it.packageName }) { policy ->
                            val (appName, _) = remember(policy.packageName) { repo.resolveAppMeta(policy.packageName) }
                            CleanCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { editingPolicy = policy },
                            ) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(appName, fontWeight = FontWeight.Bold, color = AdSkipColors.SlateTitle)
                                            Text(policy.packageName, style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateMuted)
                                        }
                                        StatusBadge(
                                            text = "专属引擎",
                                            bgColor = AdSkipColors.MintWash,
                                            textColor = AdSkipColors.Emerald,
                                        )
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        policy.enabledModuleIds.forEach { mid ->
                                            val modName = repo.allModules.firstOrNull { it.moduleId == mid }?.displayName ?: mid
                                            AssistChip(onClick = { editingPolicy = policy }, label = { Text(modName, style = MaterialTheme.typography.labelSmall) })
                                        }
                                    }
                                    if (policy.disabledRuleIds.isNotEmpty()) {
                                        Text(
                                            "已单独禁用子规则: ${policy.disabledRuleIds.joinToString(", ")}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = AdSkipColors.RoseText,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "白名单内的 App 在入口 0ms 直接放行，完全不扫描",
                            style = MaterialTheme.typography.bodySmall,
                            color = AdSkipColors.SlateMuted,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Button(
                            onClick = { pickingForMode = AppPolicyMode.BYPASS },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("+ 加白名单")
                        }
                    }

                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(bypassPolicies, key = { it.packageName }) { policy ->
                            val (appName, _) = remember(policy.packageName) { repo.resolveAppMeta(policy.packageName) }
                            CleanCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(appName, fontWeight = FontWeight.Bold, color = AdSkipColors.SlateTitle)
                                            StatusBadge("免检白名单", AdSkipColors.SlateChipBg, AdSkipColors.SlateBody)
                                        }
                                        Text(policy.packageName, style = MaterialTheme.typography.bodySmall, color = AdSkipColors.SlateMuted)
                                    }
                                    OutlinedButton(
                                        onClick = { repo.removePolicy(policy.packageName) },
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text("移出")
                                    }
                                }
                            }
                        }
                        item {
                            CleanCard(
                                modifier = Modifier.fillMaxWidth(),
                                containerColor = AdSkipColors.MintWash,
                                borderColor = AdSkipColors.MintSoft,
                            ) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "系统内置不可误删保护 (${SystemProtection.BUILTIN_BYPASS_PACKAGES.size} 项)",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = AdSkipColors.Emerald,
                                    )
                                    Text(
                                        "桌面、最近任务、OriginOS 上滑、系统设置、权限弹窗及主流输入法均自动免检，杜绝误触。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = AdSkipColors.SlateBody,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                GenericRuleConfigSection(repo)
            }
        }
    }

    // 选择 App 弹窗
    pickingForMode?.let { targetMode ->
        AppPickerDialog(
            installedApps = installedApps,
            title = if (targetMode == AppPolicyMode.BYPASS) "添加到免检白名单" else "选择要专项配置的 App",
            onDismiss = { pickingForMode = null },
            onPick = { pkg ->
                pickingForMode = null
                if (targetMode == AppPolicyMode.BYPASS) {
                    repo.savePolicy(AppPolicy(packageName = pkg, mode = AppPolicyMode.BYPASS))
                } else {
                    val existing = policies.firstOrNull { it.packageName == pkg }
                    editingPolicy = existing?.copy(mode = AppPolicyMode.DEDICATED) ?: AppPolicy(
                        packageName = pkg,
                        mode = AppPolicyMode.DEDICATED,
                        enabledModuleIds = RulePresets.DEFAULT_GENERIC_MODULE_IDS,
                    )
                }
            },
        )
    }

    // 编辑专项 App 模块组合弹窗
    editingPolicy?.let { pol ->
        DedicatedPolicyEditorDialog(
            repo = repo,
            initial = pol,
            onDismiss = { editingPolicy = null },
            onSave = { updated ->
                repo.savePolicy(updated)
                editingPolicy = null
            },
            onDelete = {
                repo.removePolicy(pol.packageName)
                editingPolicy = null
            },
        )
    }
}

@Composable
private fun GenericRuleConfigSection(repo: AppRepository) {
    var genericEnabled by remember { mutableStateOf(repo.prefs.genericModeEnabled) }
    val selectedModules = remember { mutableStateListOf<String>().apply { addAll(repo.prefs.genericModuleIds) } }
    var customKw by remember { mutableStateOf(repo.prefs.globalCustomKeywords) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CleanCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SwitchRow(
                    title = "启用其余 App 通用规则",
                    subtitle = "适配除「白名单」和「专项引擎」外的所有 App",
                    checked = genericEnabled,
                    onCheckedChange = { on ->
                        genericEnabled = on
                        repo.prefs.genericModeEnabled = on
                        repo.refreshRouterFromPrefs()
                    },
                )
            }
        }

        CleanCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionTitle("通用默认启用的规则模块", "建议只保留轻量级节点模块（M1~M4），保持零拖慢")
                HorizontalDivider(color = AdSkipColors.Divider, modifier = Modifier.padding(vertical = 4.dp))
                repo.allModules.forEach { mod ->
                    val checked = mod.moduleId in selectedModules
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (checked) selectedModules.remove(mod.moduleId) else selectedModules.add(mod.moduleId)
                                repo.prefs.genericModuleIds = selectedModules.toList()
                                repo.refreshRouterFromPrefs()
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                if (isChecked && mod.moduleId !in selectedModules) selectedModules.add(mod.moduleId)
                                else if (!isChecked) selectedModules.remove(mod.moduleId)
                                repo.prefs.genericModuleIds = selectedModules.toList()
                                repo.refreshRouterFromPrefs()
                            },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${mod.displayName}  [${mod.costTier.label}]", style = MaterialTheme.typography.bodyMedium)
                            Text(mod.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        CleanCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("全局自定义跳过关键词", "多个关键词请用逗号分隔")
                OutlinedTextField(
                    value = customKw,
                    onValueChange = {
                        customKw = it
                        repo.prefs.globalCustomKeywords = it
                        repo.refreshRouterFromPrefs()
                    },
                    placeholder = { Text("例如：暂不更新, 残忍拒绝, 以后再说") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun AppPickerDialog(
    installedApps: List<InstalledAppInfo>,
    title: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var manualPkg by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }

    val filtered = remember(installedApps, query, showSystem) {
        installedApps.filter { app ->
            (showSystem || !app.isSystemApp) &&
                (query.isBlank() ||
                    app.appName.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("搜索 App 名称或包名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = showSystem, onCheckedChange = { showSystem = it })
                    Text("显示系统应用", style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                    items(filtered.take(80), key = { it.packageName }) { app ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(app.packageName) }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(app.appName, fontWeight = FontWeight.Medium)
                            Text(
                                "${app.packageName} (${app.versionName})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                }
                OutlinedTextField(
                    value = manualPkg,
                    onValueChange = { manualPkg = it },
                    label = { Text("或直接输入包名（如 com.kylin.read）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = manualPkg.trim().contains("."),
                onClick = { onPick(manualPkg.trim()) },
            ) {
                Text("使用输入包名")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DedicatedPolicyEditorDialog(
    repo: AppRepository,
    initial: AppPolicy,
    onDismiss: () -> Unit,
    onSave: (AppPolicy) -> Unit,
    onDelete: () -> Unit,
) {
    val selectedMods = remember { mutableStateListOf<String>().apply { addAll(initial.enabledModuleIds) } }
    val disabledRules = remember { mutableStateListOf<String>().apply { addAll(initial.disabledRuleIds) } }
    var customKw by remember { mutableStateOf(initial.customKeywords.joinToString(", ")) }
    var presetId by remember { mutableStateOf(initial.presetId) }
    val (appName, _) = remember(initial.packageName) { repo.resolveAppMeta(initial.packageName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("专项规则：$appName") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(initial.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Text("一键套用预设模板", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RulePresets.ALL_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = presetId == preset.id,
                            onClick = {
                                presetId = preset.id
                                selectedMods.clear()
                                selectedMods.addAll(preset.moduleIds)
                            },
                            label = { Text(preset.name) },
                        )
                    }
                }

                HorizontalDivider()
                Text("手动组合启用模块", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                repo.allModules.forEach { mod ->
                    val checked = mod.moduleId in selectedMods
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                presetId = null
                                if (checked) selectedMods.remove(mod.moduleId) else selectedMods.add(mod.moduleId)
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { c ->
                                presetId = null
                                if (c && mod.moduleId !in selectedMods) selectedMods.add(mod.moduleId)
                                else if (!c) selectedMods.remove(mod.moduleId)
                            },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mod.displayName, style = MaterialTheme.typography.bodyMedium)
                            Text(mod.costTier.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                if (disabledRules.isNotEmpty()) {
                    HorizontalDivider()
                    Text("该 App 已禁用的子规则（点芯片恢复）", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        disabledRules.toList().forEach { rid ->
                            AssistChip(onClick = { disabledRules.remove(rid) }, label = { Text("× $rid") })
                        }
                    }
                }

                OutlinedTextField(
                    value = customKw,
                    onValueChange = { customKw = it },
                    label = { Text("此 App 专属关键词（可选，逗号分隔）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val kwList = customKw.split(',', '，', ';', '；').map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(
                        initial.copy(
                            mode = AppPolicyMode.DEDICATED,
                            presetId = presetId,
                            enabledModuleIds = selectedMods.distinct(),
                            disabledRuleIds = disabledRules.toSet(),
                            customKeywords = kwList,
                        ),
                    )
                },
            ) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text("恢复通用") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
