package com.mdot.app.feature.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.mdot.app.R
import com.mdot.app.domain.model.AppearanceConfig
import com.mdot.app.domain.model.ThemeEngine
import com.mdot.app.domain.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 外观摘要（我的页 / 设置页那行的右值）的文案来源守门。
 *
 * 早先摘要里直接写了中文字面量（浅色/深色/跟随系统/自定义），改文案时和外观页各改各的 ⇒
 * 现在一律走 strings，并用 [labelRes] 把 domain 枚举接到 res 上（见 AppearanceLabels.kt）。
 */
@RunWith(RobolectricTestRunner::class)
class AppearanceSummaryTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `主题模式显示名与外观页同一份资源`() {
        assertEquals(R.string.appearance_theme_light, ThemeMode.LIGHT.labelRes())
        assertEquals(R.string.appearance_theme_dark, ThemeMode.DARK.labelRes())
        assertEquals(R.string.appearance_theme_system, ThemeMode.SYSTEM.labelRes())
        assertEquals(R.string.appearance_engine_md3, ThemeEngine.MD3.labelRes())
        assertEquals(R.string.appearance_engine_miuix, ThemeEngine.MIUIX.labelRes())
    }

    @Test
    fun `浅色加配色方案`() {
        val config = AppearanceConfig(
            themeMode = ThemeMode.LIGHT,
            paletteId = AppearanceConfig.PALETTE_CLASSIC_BLUE,
            dynamicColor = false,
        )
        val palette = context.getString(R.string.ds_palette_classic_blue)
        assertEquals("浅色 · $palette", appearanceSummary(context, config))
    }

    @Test
    fun `未知配色回落自定义`() {
        val config = AppearanceConfig(
            themeMode = ThemeMode.DARK,
            paletteId = "not_a_palette",
            dynamicColor = false,
        )
        assertEquals("深色 · ${context.getString(R.string.appearance_palette_custom)}", appearanceSummary(context, config))
    }

    @Test
    fun `MIUIX 引擎加前缀且 MD3 不加`() {
        val base = AppearanceConfig(
            themeMode = ThemeMode.SYSTEM,
            paletteId = AppearanceConfig.PALETTE_CLASSIC_BLUE,
            dynamicColor = false,
        )
        val palette = context.getString(R.string.ds_palette_classic_blue)
        assertEquals("跟随系统 · $palette", appearanceSummary(context, base))
        assertEquals(
            "${context.getString(R.string.appearance_engine_miuix)} · 跟随系统 · $palette",
            appearanceSummary(context, base.copy(themeEngine = ThemeEngine.MIUIX)),
        )
    }
}
