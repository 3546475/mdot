package com.mdot.app.core.licenses

/**
 * 第三方许可 id —— 与 `values/strings_licenses.xml` 的 `licenses_components` 第四段一一对应。
 *
 * 约定：清单数据放在字符串数组里（与「致谢名单」同一套路），这里只负责**严格解析**：
 * 字段缺失/多余一律抛错，不做兜底（兜底会让清单静默缺项，正是这套清单当初漏列的原因）。
 */
object LicenseId {
    const val APACHE_2_0 = "APACHE_2_0"
    const val MIT = "MIT"
    const val SQLCIPHER_CE = "SQLCIPHER_CE"

    /** 清单里出现过的许可 id 顺序（展示顺序） */
    val ordered: List<String> = listOf(APACHE_2_0, MIT, SQLCIPHER_CE)
}

/** 一个第三方组件（库 / 素材） */
data class ThirdPartyComponent(
    val name: String,
    val version: String,
    val coordinate: String,
    val licenseId: String,
    val holder: String,
)

/** 按许可分组的第三方组件 */
data class ThirdPartyLicenseGroup(
    val licenseId: String,
    val components: List<ThirdPartyComponent>,
)

object ThirdPartyLicenses {

    /** 条目字段数：名称|版本|坐标|许可ID|版权方 */
    private const val FIELD_COUNT = 5

    private const val SEPARATOR = '|'

    /** 解析清单条目；任何字段缺失/多余都直接抛错（缺字段就报错，不许兜底） */
    fun parse(items: List<String>): List<ThirdPartyComponent> = items.map { parseItem(it) }

    private fun parseItem(raw: String): ThirdPartyComponent {
        val parts = raw.split(SEPARATOR)
        require(parts.size == FIELD_COUNT) {
            "第三方许可条目字段数应为 $FIELD_COUNT，实际 ${parts.size}：$raw"
        }
        val (name, version, coordinate, licenseId, holder) = parts
        require(name.isNotBlank()) { "第三方许可条目缺少名称：$raw" }
        require(coordinate.isNotBlank()) { "第三方许可条目缺少坐标：$raw" }
        require(licenseId in LicenseId.ordered) { "未知许可 id「$licenseId」：$raw" }
        require(holder.isNotBlank()) { "第三方许可条目缺少版权方：$raw" }
        return ThirdPartyComponent(
            name = name,
            version = version,
            coordinate = coordinate,
            licenseId = licenseId,
            holder = holder,
        )
    }

    /** 按许可分组（组内保持清单原顺序，组间按 [LicenseId.ordered] 排） */
    fun group(components: List<ThirdPartyComponent>): List<ThirdPartyLicenseGroup> =
        LicenseId.ordered.mapNotNull { id ->
            val items = components.filter { it.licenseId == id }
            if (items.isEmpty()) null else ThirdPartyLicenseGroup(id, items)
        }
}
