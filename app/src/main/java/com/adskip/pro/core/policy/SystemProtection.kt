package com.adskip.pro.core.policy

/**
 * 内置系统保护白名单（不可误删）：
 * 防止桌面、多任务切换、系统设置、权限授权、输入法及 vivo/OriginOS 系统界面被误触发。
 */
object SystemProtection {

    val BUILTIN_BYPASS_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.launcher",
        "com.android.launcher3",
        // vivo / iQOO OriginOS
        "com.bbk.launcher2",
        "com.vivo.launcher",
        "com.vivo.recents",
        "com.vivo.upslide",
        "com.vivo.privacylauncher",
        "com.vivo.launchercopilot",
        "com.vivo.systemuiplugin",
        "com.vivo.permissionmanager",
        "com.baidu.input_vivo",
        // Xiaomi / HyperOS / OPPO / Huawei 常见桌面与权限组件
        "com.miui.home",
        "com.miui.securitycenter",
        "com.oppo.launcher",
        "com.huawei.android.launcher",
        "com.hihonor.android.launcher",
        // 常见输入法
        "com.sohu.inputmethod.sogou",
        "com.iflytek.inputmethod",
        "com.tencent.wetype",
        "com.google.android.inputmethod.latin",
    )

    val RECENTS_CLASS_REGEX = Regex("(?i)(Recents|RecentTask|Overview|UpSlide)")

    fun isSystemProtected(packageName: String, selfPackageName: String = ""): Boolean {
        if (packageName.isBlank()) return true
        if (selfPackageName.isNotEmpty() && packageName == selfPackageName) return true
        return packageName in BUILTIN_BYPASS_PACKAGES
    }

    fun isRecentsClass(className: String): Boolean =
        className.isNotEmpty() && RECENTS_CLASS_REGEX.containsMatchIn(className)
}
