package com.mdot.app.feature.tax

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 专项附加扣除预置项的守门：显示名走 `labelRes`（strings），不能退回硬编码中文。
 *
 * 这里不把「子女教育」这类文案抄进断言（抄一遍就多一份会漂移的副本），
 * 只验「资源 id 存在、解析得出非空文案、key 不重复、金额为正」。
 */
@RunWith(RobolectricTestRunner::class)
class TaxDeductionItemsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `八项的显示名资源都能解析出文案`() {
        assertEquals(8, TaxDeductionItems.ALL.size)
        TaxDeductionItems.ALL.forEach { item ->
            assertTrue(
                "key=${item.key} 的 labelRes 无对应文案",
                context.getString(item.labelRes).isNotBlank(),
            )
        }
    }

    @Test
    fun `key 不重复且分组是全集的子集`() {
        val keys = TaxDeductionItems.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(4, TaxDeductionItems.COMMON.size)
        assertEquals(4, TaxDeductionItems.OTHER.size)
        assertEquals(
            TaxDeductionItems.ALL.size,
            (TaxDeductionItems.COMMON + TaxDeductionItems.OTHER).map { it.key }.toSet().size,
        )
    }

    @Test
    fun `每月扣除额为正`() {
        TaxDeductionItems.ALL.forEach { assertTrue(it.monthlyCents > 0) }
    }
}
