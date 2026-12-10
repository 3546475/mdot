package com.mdot.app.core.licenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 第三方许可清单的守门测试。
 *
 * 为什么要守门：这份清单上次核查时**漏了一大批**（AndroidX 全家桶 / MIUIX / Kotlin / Okio …），
 * 且把 Apache-2.0 的库笼统写成 "(BSD)"。清单写在字符串数组里，靠人肉维护必然漂移——
 * 所以加依赖时若不补清单，这里会红。
 *
 * 覆盖：
 * ① 解析严格性（字段缺失/未知许可 id 一律抛错，不兜底）；
 * ② 真实清单文件（`app/src/main/res/values/strings_licenses.xml`）每条可解析、坐标不重复、
 *    SQLCipher（社区版）/ MIT / 素材条目都在；
 * ③ **直接依赖全覆盖**：`app/build.gradle.kts` 的 implementation 依赖必须出现在清单里。
 */
class ThirdPartyLicensesTest {

    private val moduleDir: File = File("").absoluteFile

    private fun readText(relative: String): String {
        val file = File(moduleDir, relative)
        assertTrue("找不到文件：${file.absolutePath}", file.exists())
        return file.readText()
    }

    // ---------- 解析严格性 ----------

    @Test
    fun `条目字段完整时解析正确`() {
        val item = ThirdPartyLicenses.parse(
            listOf("OkHttp|4.12.0|com.squareup.okhttp3:okhttp|APACHE_2_0|Square, Inc."),
        ).single()
        assertEquals("OkHttp", item.name)
        assertEquals("4.12.0", item.version)
        assertEquals("com.squareup.okhttp3:okhttp", item.coordinate)
        assertEquals(LicenseId.APACHE_2_0, item.licenseId)
        assertEquals("Square, Inc.", item.holder)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `字段缺失时直接报错`() {
        ThirdPartyLicenses.parse(listOf("OkHttp|4.12.0|com.squareup.okhttp3:okhttp|APACHE_2_0"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `未知许可 id 直接报错`() {
        ThirdPartyLicenses.parse(listOf("X|1|g:a|WTF|Who"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `坐标为空直接报错`() {
        ThirdPartyLicenses.parse(listOf("X|1||APACHE_2_0|Who"))
    }

    @Test
    fun `分组按许可顺序且组内保序`() {
        val items = ThirdPartyLicenses.parse(
            listOf(
                "A|1|g:a|APACHE_2_0|H",
                "B|1|g:b|MIT|H",
                "C|1|g:c|APACHE_2_0|H",
                "D|1|g:d|SQLCIPHER_CE|H",
            ),
        )
        val groups = ThirdPartyLicenses.group(items)
        assertEquals(
            listOf(LicenseId.APACHE_2_0, LicenseId.MIT, LicenseId.SQLCIPHER_CE),
            groups.map { it.licenseId },
        )
        assertEquals(listOf("A", "C"), groups.first().components.map { it.name })
    }

    // ---------- 真实清单文件 ----------

    private fun realCatalog(): List<ThirdPartyComponent> {
        val xml = readText("src/main/res/values/strings_licenses.xml")
        val items = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { it.groupValues[1].trim() }
            .toList()
        assertTrue("清单里一条组件都没有，检查 strings_licenses.xml", items.isNotEmpty())
        return ThirdPartyLicenses.parse(items)
    }

    @Test
    fun `真实清单每条都能解析且坐标不重复`() {
        val catalog = realCatalog()
        val coordinates = catalog.map { it.coordinate }
        assertEquals(
            "清单里有重复坐标",
            coordinates.size,
            coordinates.distinct().size,
        )
    }

    @Test
    fun `SQLCipher 社区版条目必须在清单里（许可要求界面显示署名与条款）`() {
        val catalog = realCatalog()
        val sqlcipher = catalog.filter { it.licenseId == LicenseId.SQLCIPHER_CE }
        assertEquals("SQLCipher 条目数应为 1", 1, sqlcipher.size)
        assertEquals("net.zetetic:sqlcipher-android", sqlcipher.single().coordinate)
        assertTrue("版权方必须是 ZETETIC, LLC", sqlcipher.single().holder.contains("ZETETIC"))
    }

    @Test
    fun `MIT 与图标素材条目必须在清单里`() {
        val catalog = realCatalog()
        assertTrue(
            "缺 MIT 组件（material-color-utilities）",
            catalog.any { it.licenseId == LicenseId.MIT },
        )
        assertTrue(
            "缺图标素材条目（Material Icons Rounded）",
            catalog.any { it.coordinate.startsWith("res/drawable/") },
        )
    }

    // ---------- 直接依赖全覆盖 ----------

    /** 归一化坐标：去掉 KMP 的 -android / JVM 的 -jvm 后缀，让「声明的模块」与「解析出的产物」可比 */
    private fun normalize(coordinate: String): String {
        val parts = coordinate.split(':')
        if (parts.size < 2) return coordinate
        var artifact = parts[1]
        for (suffix in listOf("-jvm-android", "-android", "-jvm")) {
            if (artifact.endsWith(suffix)) {
                artifact = artifact.removeSuffix(suffix)
                break
            }
        }
        return "${parts[0]}:$artifact"
    }

    private fun tomlLibraryModules(): Map<String, String> {
        val toml = readText("../gradle/libs.versions.toml")
        val result = mutableMapOf<String, String>()
        var inLibraries = false
        toml.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("[")) {
                inLibraries = line.startsWith("[libraries]")
                return@forEach
            }
            if (!inLibraries || line.isEmpty() || line.startsWith("#")) return@forEach
            val alias = line.substringBefore("=").trim().removeSurrounding("\"")
            val module = Regex("module\\s*=\\s*\"([^\"]+)\"").find(line)?.groupValues?.get(1)
            // TOML 里别名用 `-`，Kotlin 里引用用 `.`（libs.androidx.core.ktx）
            if (alias.isNotEmpty() && module != null) result[alias.replace('-', '.')] = module
        }
        return result
    }

    private fun directRuntimeDependencies(): Set<String> {
        val buildFile = readText("build.gradle.kts")
        val aliases = tomlLibraryModules()
        val deps = mutableSetOf<String>()
        var inDependencies = false
        buildFile.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("dependencies {")) {
                inDependencies = true
                return@forEach
            }
            if (!inDependencies) return@forEach
            if (line == "}") {
                inDependencies = false
                return@forEach
            }
            // 只看会进包的 implementation（ksp / debug / test 不随包分发）
            if (!line.startsWith("implementation(")) return@forEach
            val alias = Regex("implementation\\(libs\\.([A-Za-z0-9.]+)\\)").find(line)?.groupValues?.get(1)
            if (alias != null) {
                val module = aliases[alias]
                assertTrue("libs.versions.toml 里没有别名 $alias", module != null)
                deps.add(module!!)
                return@forEach
            }
            val literal = Regex("implementation\\(\"([^\"]+):([^\":]+):[^\"]+\"\\)").find(line)
            if (literal != null) {
                deps.add("${literal.groupValues[1]}:${literal.groupValues[2]}")
            }
        }
        return deps
    }

    @Test
    fun `直接依赖必须全部出现在许可清单里`() {
        val catalog = realCatalog().map { normalize(it.coordinate) }.toSet()
        val missing = directRuntimeDependencies().filterNot { catalog.contains(normalize(it)) }
        assertTrue(
            "这些直接依赖没进许可清单（请补 strings_licenses.xml 的 licenses_components）：$missing",
            missing.isEmpty(),
        )
    }
}
