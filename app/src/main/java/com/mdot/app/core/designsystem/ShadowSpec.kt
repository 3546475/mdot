package com.mdot.app.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 底栏「浮起胶囊」的多层阴影配方（实底档）。
 *
 * 为什么是**两段**：Fluent 2 把海拔写成 key + ambient 两层——key 窄、定义边界，ambient 宽、
 * 暗示距离；Material 的 elevation 也是同一个思路（umbra 最实、penumbra 次之、ambient 最散）。
 * 只用一段时，「短而硬」和「长而软」只能二选一：要么贴边像一圈脏边，要么远看浮但边界糊。
 *
 * 本项目的取法（两段同色、同引擎、叠着画 ⇒ 近实远散，不会在半路断成硬边）：
 * - [contact] 贴边段：3dp、无下移、峰值 5%、衰减 1.2（平缓）⇒ 回答「边界在哪」；
 * - [ambient] 环境段：26dp、下移 2dp、峰值 4%、衰减 2.0（快衰减）⇒ 回答「离页面多远」。
 *
 * 颜色不用纯黑（会把页面底色去饱和，Josh Comeau 的结论），取略偏冷的近黑 [tint]。
 * 深色档不投影（[dark] 为空）：深色底上的黑影没有对比度，只会显得脏。
 */
object SolidShadowSpec {

    /** 阴影色：略偏冷的近黑（不用纯黑，避免把底色去饱和） */
    val tint = Color(0xFF10151C)

    /**
     * 一段阴影的配方。
     *
     * @param spread 向外扩散半径（dp）
     * @param offsetY 整体下移（dp）：模拟一个略高于台面的光源
     * @param peakAlpha 紧贴形状处的目标不透明度（合成前的名义值）
     * @param falloffCurve 衰减曲率：越大越贴边（`(1-d/spread)^curve`）
     * @param samples 名义层数：环带引擎会按 1/255 量化后再决定实际画几圈
     */
    data class Layer(
        val spread: Dp,
        val offsetY: Dp,
        val peakAlpha: Float,
        val falloffCurve: Float,
        val samples: Int,
    )

    /** 贴边段 */
    val contact = Layer(spread = 3.dp, offsetY = 0.dp, peakAlpha = 0.05f, falloffCurve = 1.2f, samples = 6)

    /** 环境段 */
    val ambient = Layer(spread = 26.dp, offsetY = 2.dp, peakAlpha = 0.04f, falloffCurve = 2.0f, samples = 18)

    /** 日间：贴边 + 环境（合成后贴边约 8.8%、尾巴 26dp） */
    val light: List<Layer> = listOf(contact, ambient)

    /** 夜间：不投影 */
    val dark: List<Layer> = emptyList()

    /** 布局需要预留的绘制余量：最远一圈（扩散 + 下移） */
    val bleed: Dp = light.maxOf { it.spread + it.offsetY }
}
