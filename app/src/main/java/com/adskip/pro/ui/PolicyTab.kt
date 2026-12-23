package com.adskip.pro.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PillSegmentedControl(
            options = listOf(
                "专项 (${dedicatedPolicies.size})",
                "白名单 (${bypassPolicies.size})",
                "通用",
            ),
            selectedIndex = subTab,
            onSelect = { subTab = it },
        )

        when (subTab) {
            0 -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "为指定 App 单独配置规则组合",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = { pickingForMode = AppPolicyMode.DEDICATED },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" 添加", style = MaterialTheme.typography.labelLarge)
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 104.dp),
                ) {
                    items(dedicatedPolicies, key = { it.packageName }) { policy ->
                        val (appName, _) = remember(policy.packageName) { repo.resolveAppMeta(policy.packageName) }
                        TonalCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 22.dp,
                            onClick = { editingPolicy = policy },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AppBadgeIcon(packageName = policy.packageName, appName = appName, size = 40.dp)
                                Text(
                                    text = appName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                StatusPill(
                                    text = "${policy.enabledModuleIds.size} 项规则",
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            1 -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "白名单内 App 入口直接放行不扫描",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = { pickingForMode = AppPolicyMode.BYPASS },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" 添加", style = MaterialTheme.typography.labelLarge)
                    }
                }

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 104.dp),
                ) {
                    items(bypassPolicies, key = { it.packageName }) { policy ->
                        val (appName, _) = remember(policy.packageName) { repo.resolveAppMeta(policy.packageName) }
                        TonalCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = 22.dp,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AppBadgeIcon(packageName = policy.packageName, appName = appName, size = 40.dp)
                                Text(
                                    text = appName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { repo.removePolicy(policy.packageName) }) {
                                    Text("移出")
                                }
                            }
                        }
                    }
                    item {
                        TonalCard(
                            modifier = Modifier.fillMaxWidth(),
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            elevation = 0.dp,
                            cornerRadius = 20.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                SoftSquareIcon(
                                    icon = Icons.Rounded.Shield,
                                    backgroundColor = RiceColors.Mint.copy(alpha = 0.16f),
                                    iconTint = MaterialTheme.colorScheme.primary,
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "系统内置保护（${SystemProtection.BUILTIN_BYPASS_PACKAGES.size} 项）",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        "桌面、最近任务、系统设置与主流输入法自动免检",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            2 -> GenericRuleConfigSection(repo)
        }
    }

    pickingForMode?.let { targetMode ->
        AppPickerDialog(
            installedApps = installedApps,
            title = if (targetMode == AppPolicyMode.BYPASS) "添加到免检白名单" else "选择专项配置的 App",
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
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Column(modifier = Modifier.padding(18.dp)) {
                SwitchRow(
                    title = "其余 App 通用规则",
                    subtitle = "覆盖未加入白名单与专项列表的所有应用",
                    checked = genericEnabled,
                    onCheckedChange = { on ->
                        genericEnabled = on
                        repo.prefs.genericModeEnabled = on
                        repo.refreshRouterFromPrefs()
                    },
                )
            }
        }

        SectionLabel("默认启用模块")
        TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 12.dp)) {
                repo.allModules.forEachIndexed { idx, mod ->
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
                            Text(mod.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(mod.costTier.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (idx != repo.allModules.lastIndex) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
        }

        SectionLabel("自定义跳过词")
        TonalCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
            Column(modifier = Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = customKw,
                    onValueChange = {
                        customKw = it
                        repo.prefs.globalCustomKeywords = it
                        repo.refreshRouterFromPrefs()
                    },
                    placeholder = { Text("例如：暂不更新, 残忍拒绝, 以后再说") },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Spacer(Modifier.height(104.dp))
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
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = showSystem, onCheckedChange = { showSystem = it })
                    Text("显示系统应用", style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                    items(filtered.take(80), key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(app.packageName) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AppBadgeIcon(packageName = app.packageName, appName = app.appName, size = 34.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.appName, fontWeight = FontWeight.Medium)
                                Text(
                                    "${app.packageName} (${app.versionName})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
                OutlinedTextField(
                    value = manualPkg,
                    onValueChange = { manualPkg = it },
                    label = { Text("或直接输入包名") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = manualPkg.trim().contains("."),
                onClick = { onPick(manualPkg.trim()) },
            ) { Text("使用输入包名") }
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
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppBadgeIcon(packageName = initial.packageName, appName = appName, size = 34.dp)
                Column {
                    Text(appName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(initial.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                Text("启用模块", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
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
                    Text("已禁用子规则（点击恢复）", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        disabledRules.toList().forEach { rid ->
                            AssistChip(onClick = { disabledRules.remove(rid) }, label = { Text("× $rid") })
                        }
                    }
                }

                OutlinedTextField(
                    value = customKw,
                    onValueChange = { customKw = it },
                    label = { Text("专属关键词（逗号分隔）") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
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
