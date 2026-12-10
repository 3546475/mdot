package com.mdot.app.feature.settings

import androidx.annotation.RawRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mdot.app.R
import com.mdot.app.core.designsystem.IconSpec
import com.mdot.app.core.designsystem.Spacing
import com.mdot.app.core.designsystem.component.JiabanCircularProgress
import com.mdot.app.core.designsystem.component.JiabanTopBar
import com.mdot.app.core.designsystem.component.SectionCard
import com.mdot.app.core.designsystem.component.pressScale
import com.mdot.app.core.licenses.LicenseId
import com.mdot.app.core.licenses.ThirdPartyComponent
import com.mdot.app.core.licenses.ThirdPartyLicenseGroup
import com.mdot.app.core.licenses.ThirdPartyLicenses
import com.mdot.app.core.navigation.contentPaddingValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 第三方许可清单页（关于页「开源许可」入口）。
 *
 * 清单数据在 `values/strings_licenses.xml` 的 `licenses_components`（名称|版本|坐标|许可ID|版权方），
 * 解析见 [ThirdPartyLicenses]；许可全文在 `res/raw/license_*.txt`。
 *
 * ⚠️ SQLCipher 社区版的许可要求「在应用界面中显示版权声明与许可条款」——本页与 [LicenseDetailScreen]
 * 就是那个位置，别把 SQLCipher 那条从清单里去掉。
 */
@Composable
fun LicensesScreen(
    onBack: () -> Unit,
    onOpenLicense: (String) -> Unit,
) {
    val context = LocalContext.current
    val groups = ThirdPartyLicenses.group(
        ThirdPartyLicenses.parse(context.resources.getStringArray(R.array.licenses_components).toList()),
    )
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        JiabanTopBar(title = stringResource(R.string.licenses_page_title), onBack = onBack)
        // 底部避让放在 contentPadding 里 ⇒ 内容可滚到导航栏底下，末项仍可达
        val bottomInset = contentPaddingValues(showBottomBar = false).calculateBottomPadding()
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f),
            contentPadding = PaddingValues(
                start = Spacing.page,
                end = Spacing.page,
                top = Spacing.s,
                bottom = Spacing.xl + bottomInset,
            ),
        ) {
            groups.forEach { group ->
                item(key = "group-${group.licenseId}") {
                    LicenseGroupCard(group = group, onOpenLicense = onOpenLicense)
                    Spacer(Modifier.height(Spacing.m))
                }
            }
        }
    }
}

/** 一个许可的卡片：许可名 + 组件数 + 「查看完整许可文本」入口 + 组件清单 */
@Composable
private fun LicenseGroupCard(
    group: ThirdPartyLicenseGroup,
    onOpenLicense: (String) -> Unit,
) {
    SectionCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    licenseTitle(group.licenseId),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.licenses_components_count, group.components.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (group.licenseId == LicenseId.SQLCIPHER_CE) {
                Spacer(Modifier.height(Spacing.s))
                Text(
                    stringResource(R.string.licenses_sqlcipher_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(Spacing.s))
            LicenseTextEntryRow(onClick = { onOpenLicense(group.licenseId) })
            Spacer(Modifier.height(Spacing.s))
            group.components.forEach { component ->
                ComponentRow(component)
            }
        }
    }
}

/** 「查看完整许可文本」入口行（自绘，不套 SettingRow：SectionCard 内会双缩进） */
@Composable
private fun LicenseTextEntryRow(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .pressScale(interaction, pressedScale = 0.98f)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.licenses_view_text),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = painterResource(R.drawable.ic_ms_keyboard_arrow_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(IconSpec.dense),
        )
    }
}

/** 单个组件：名称 + 版本；下一行是坐标（溯源用） */
@Composable
private fun ComponentRow(component: ThirdPartyComponent) {
    Column(Modifier.padding(vertical = Spacing.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                component.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (component.version.isNotBlank()) {
                Spacer(Modifier.width(Spacing.s))
                Text(
                    component.version,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            component.coordinate,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 许可全文页（路由 `settings/licenses/detail?license=xxx`）。
 *
 * 全文从 `res/raw/license_*.txt` 读，**逐字不改**（许可文本不能改写）。
 */
@Composable
fun LicenseDetailScreen(
    licenseId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val text by produceState<String?>(initialValue = null, licenseId) {
        value = withContext(Dispatchers.IO) {
            context.resources.openRawResource(licenseRawRes(licenseId)).bufferedReader().use { it.readText() }
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        JiabanTopBar(title = licenseTitle(licenseId), onBack = onBack)
        val content = text
        if (content == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                JiabanCircularProgress()
            }
            return@Column
        }
        // 底部避让放在滚动内容内部（不是容器 padding）⇒ 全文可滚到导航栏底下，末行仍可达
        val bottomInset = contentPaddingValues(showBottomBar = false).calculateBottomPadding()
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.page, vertical = Spacing.s),
        ) {
            Text(
                stringResource(R.string.licenses_holder, licenseHolder(licenseId)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.s))
            Text(
                content,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(bottomInset))
        }
    }
}

@Composable
private fun licenseTitle(licenseId: String): String = stringResource(
    when (licenseId) {
        LicenseId.APACHE_2_0 -> R.string.licenses_license_apache
        LicenseId.MIT -> R.string.licenses_license_mit
        LicenseId.SQLCIPHER_CE -> R.string.licenses_license_sqlcipher
        else -> error("未知许可 id：$licenseId")
    },
)

@RawRes
private fun licenseRawRes(licenseId: String): Int = when (licenseId) {
    LicenseId.APACHE_2_0 -> R.raw.license_apache_2_0
    LicenseId.MIT -> R.raw.license_mit
    LicenseId.SQLCIPHER_CE -> R.raw.license_sqlcipher_ce
    else -> error("未知许可 id：$licenseId")
}

@Composable
private fun licenseHolder(licenseId: String): String = stringResource(
    when (licenseId) {
        LicenseId.APACHE_2_0 -> R.string.licenses_holder_apache
        LicenseId.MIT -> R.string.licenses_holder_mit
        LicenseId.SQLCIPHER_CE -> R.string.licenses_holder_sqlcipher
        else -> error("未知许可 id：$licenseId")
    },
)
