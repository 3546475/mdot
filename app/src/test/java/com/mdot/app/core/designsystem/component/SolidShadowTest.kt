package com.mdot.app.core.designsystem.component

import com.mdot.app.core.designsystem.SolidShadowSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * ══ 实底底栏阴影配方（[SolidShadowSpec]）的守门测试 ═════════════════════
 * 纯 JVM，不依赖设备、不依赖 UI（与 `CapsuleLiftShadowTest` 同族）。
 *
 * 钉两件事：**两段式**（贴边段更窄更实更平、环境段更宽更淡更陡）与**量化后的贴边深度**
 * ——用户看到的是合成深度，不是名义峰值；2026-10 的两次翻车都是量化把峰值悄悄放大
 * （见 `CapsuleLiftShadowTest` 的头注释）。
 */
class SolidShadowTest {

    /** 参考量：按 3x 屏把 dp 换成 px（几何计算与密度无关，取整值即可） */
    private val density = 3f

    /** 距离 d 处的累计不透明度（被所有 `growPx >= d` 的圈叠加） */
    private fun cumulativeAt(bands: List<ShadowBand>, d: Float): Float {
        var a = 0f
        bands.forEach { if (it.growPx >= d) a = 1f - (1f - a) * (1f - it.alpha) }
        return a
    }

    private fun bandsOf(layer: SolidShadowSpec.Layer) = computeShadowBands(
        spreadPx = layer.spread.value * density,
        layers = layer.samples,
        peakAlpha = layer.peakAlpha,
        curve = layer.falloffCurve,
    )

    @Test
    fun `配方是贴边加环境两段_近实远散`() {
        val light = SolidShadowSpec.light
        assertEquals(2, light.size)
        val contact = light.minBy { it.spread.value }
        val ambient = light.maxBy { it.spread.value }
        assertTrue("贴边段扩散必须更小", contact.spread < ambient.spread)
        assertTrue("贴边段峰值必须更高", contact.peakAlpha > ambient.peakAlpha)
        assertTrue("贴边段衰减必须更平", contact.falloffCurve < ambient.falloffCurve)
        assertTrue("贴边段下移必须更小", contact.offsetY < ambient.offsetY)
    }

    @Test
    fun `贴边处合成深度落在 6% 到 12%`() {
        val edge = 1f - SolidShadowSpec.light.fold(1f) { acc, layer ->
            acc * (1f - cumulativeAt(bandsOf(layer), 0f))
        }
        assertTrue("贴边合计 $edge 太淡", edge >= 0.06f)
        assertTrue("贴边合计 $edge 太深", edge <= 0.12f)
    }

    @Test
    fun `出厂两段都外淡且贴边到名义峰值`() {
        SolidShadowSpec.light.forEach { layer ->
            val bands = bandsOf(layer)
            assertTrue("${layer.spread} 段至少画出 3 圈", bands.size >= 3)
            val edge = cumulativeAt(bands, 0f)
            assertTrue(
                "贴边累计 $edge 偏离峰值 ${layer.peakAlpha} 超过 3/255",
                abs(edge - layer.peakAlpha) <= 3f / 255f,
            )
            val spreadPx = layer.spread.value * density
            var prev = edge
            var d = 0f
            while (d <= spreadPx) {
                val cur = cumulativeAt(bands, d)
                assertTrue("d=$d 处不再外淡（$cur > $prev）", cur <= prev + 1e-4f)
                prev = cur
                d += spreadPx / 14f
            }
        }
    }

    @Test
    fun `每层 α 都在量化格上`() {
        SolidShadowSpec.light.forEach { layer ->
            bandsOf(layer).forEach { b ->
                val units = b.alpha * 255f
                assertTrue("α 必须是 1/255 的整数倍：${b.alpha}", abs(units - Math.round(units)) < 0.001f)
                assertTrue("α 必须 > 0：${b.alpha}", b.alpha > 0f)
            }
        }
    }

    @Test
    fun `夜间不投影`() {
        assertTrue(SolidShadowSpec.dark.isEmpty())
    }

    @Test
    fun `绘制余量覆盖最大扩散加下移`() {
        val maxReach = SolidShadowSpec.light.maxOf { it.spread + it.offsetY }
        assertTrue("bleed 必须覆盖最远一圈", SolidShadowSpec.bleed >= maxReach)
    }
}
