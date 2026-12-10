package com.mdot.app.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mdot.app.core.designsystem.Radius
import com.mdot.app.core.designsystem.Spacing
import com.mdot.app.core.designsystem.secondaryCardInk
import com.mdot.app.core.designsystem.secondaryCardSurface

/**
 * 小徽章（药丸底 + 小字）：许可证名、版本标签这类**标识**用。
 *
 * 底色走 [secondaryCardSurface]（低一档灰阶）+ [secondaryCardInk] 文字色：
 * 强调色只做「点」不做「面」（收色口径），徽章不抢主按钮的实底。
 */
@Composable
fun JiabanBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(Radius.pill),
        color = secondaryCardSurface(),
        contentColor = secondaryCardInk(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xs),
        )
    }
}
