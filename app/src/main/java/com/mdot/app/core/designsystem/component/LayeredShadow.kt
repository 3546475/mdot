package com.mdot.app.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import com.mdot.app.core.designsystem.SolidShadowSpec

/**
 * ══ 多层阴影（实底底栏的「浮起」）════════════════════════════════════════
 * 把 [SolidShadowSpec] 的配方按当前明暗档展开成像素环带，画在节点**之外**（不参与布局）。
 *
 * 为什么不用 `Modifier.shadow`：
 * ① 它只表达一个 elevation 数字，支持不了「贴边段 + 环境段」两种形状；
 * ② 本项目真机上它有「比内容晚一拍」的前科（`ChartTapHint` 的阴影浮窗因此改自绘，docs/11 086）。
 * 这里的环带由 [computeShadowBands]（与玻璃档同一套引擎、同一份量化）一次算完，
 * 和组件在同一次绘制里落笔，出入场动画不会错帧。
 *
 * 硬约束：① 必须挂在 `.clip()` **之前**（阴影画在裁切之外）；② 父布局要给
 * [SolidShadowSpec.bleed] 留出绘制余量（出入场 alpha 图层会裁到节点边界）。
 */

/** 一段配方展开后的绘制数据：整体下移 + 由外到内已量化的环带 */
@Immutable
internal class ShadowGroup(val offsetYPx: Float, val bands: List<ShadowBand>)

/** 预建好的阴影样式（按日/夜档记一次，绘制时只查表） */
@Immutable
class SolidShadowStyle internal constructor(
    /** 底色是否亮（判日/夜） */
    val isLight: Boolean,
    internal val groups: List<ShadowGroup>,
)

/**
 * 取当次绘制用的阴影样式。
 *
 * 日/夜判定按配方卡口径取 **`colorScheme.surface` 的亮度 > 0.5**（与玻璃档一致）：
 * 判据是「这块浮面浮在什么底色上」，认底色比认主题开关更准。
 */
@Composable
fun rememberSolidShadowStyle(): SolidShadowStyle {
    val isLight = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val density = LocalDensity.current
    return remember(isLight, density) {
        val recipe = if (isLight) SolidShadowSpec.light else SolidShadowSpec.dark
        SolidShadowStyle(
            isLight = isLight,
            groups = recipe.map { layer ->
                ShadowGroup(
                    offsetYPx = with(density) { layer.offsetY.toPx() },
                    bands = computeShadowBands(
                        spreadPx = with(density) { layer.spread.toPx() },
                        layers = layer.samples,
                        peakAlpha = layer.peakAlpha,
                        curve = layer.falloffCurve,
                    ),
                )
            },
        )
    }
}

/**
 * 在节点外侧画多层阴影（见 [SolidShadowSpec]）。
 *
 * 阴影只沿节点**自己的轮廓**画：底栏「按钮右置」时圆钮不并入这块形状（`extraWidth` 已不可能）——
 * 阴影一旦跨过两者之间那 8dp 间隙，上下边会拉成直条横穿间隙、圆钮外还会露出约 3dp 底色环
 * （胶囊端帽 = 栏高/2 = 32dp > 圆钮半径 29dp），观感就像间隙里多了一层（docs/11 134）。
 * 圆钮保留自己的 M3 投影，两者各画各的，见 docs/11 098。
 */
fun Modifier.solidShadow(
    style: SolidShadowStyle,
): Modifier = this.drawBehind {
    if (style.groups.isEmpty()) return@drawBehind
    style.groups.forEach { group ->
        drawCapsuleShadow(
            bands = group.bands,
            offsetY = group.offsetYPx,
            color = SolidShadowSpec.tint,
            outlineOnly = true,
        )
    }
}
