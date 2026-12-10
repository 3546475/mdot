package com.mdot.app.feature.settings

import androidx.annotation.StringRes
import com.mdot.app.R
import com.mdot.app.domain.model.ThemeEngine
import com.mdot.app.domain.model.ThemeMode

/**
 * 主题模式 / 主题引擎的**显示名资源**。
 *
 * 枚举在 domain（纯 Kotlin，不能碰 res），文案在 res（要能改、要能统一）⇒ 用扩展函数把两者接起来。
 * 外观页的三个选项、外观摘要（我的页 / 设置页那行的右值）共用这一份：
 * 早先摘要里另写了一份中文字面量，改一处漏一处（见 docs/11 123）。
 */
@StringRes
fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.LIGHT -> R.string.appearance_theme_light
    ThemeMode.DARK -> R.string.appearance_theme_dark
    ThemeMode.SYSTEM -> R.string.appearance_theme_system
}

@StringRes
fun ThemeEngine.labelRes(): Int = when (this) {
    ThemeEngine.MD3 -> R.string.appearance_engine_md3
    ThemeEngine.MIUIX -> R.string.appearance_engine_miuix
}
