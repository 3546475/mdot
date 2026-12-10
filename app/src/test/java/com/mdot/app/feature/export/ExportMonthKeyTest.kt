package com.mdot.app.feature.export

import com.mdot.app.domain.CycleCalculator
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/**
 * 导出定位哪张记月单（spec 003）：**起始月**而不是结束月。
 *
 * 周期口径下 9/26–10/25 这一期属于 9 月单（记月页展示的也是 9 月），
 * 取结束月会让导出的工资单挂到 10 月单上，金额与页面看到的对不上。
 */
class ExportMonthKeyTest {

    private val today = LocalDate.of(2026, 12, 10)

    @Test
    fun `周期区间 取起始月`() {
        val period = CycleCalculator.Period(
            LocalDate.of(2026, 9, 26),
            LocalDate.of(2026, 10, 25),
        )
        assertEquals(YearMonth.of(2026, 9), sheetMonthOf(period, today))
    }

    @Test
    fun `跨年周期区间 取起始月`() {
        val period = CycleCalculator.Period(
            LocalDate.of(2026, 12, 26),
            LocalDate.of(2027, 1, 25),
        )
        assertEquals(YearMonth.of(2026, 12), sheetMonthOf(period, today))
    }

    @Test
    fun `自然月区间 起始月与结束月同值`() {
        val period = CycleCalculator.naturalMonth(YearMonth.of(2026, 3))
        assertEquals(YearMonth.of(2026, 3), sheetMonthOf(period, today))
    }

    @Test
    fun `区间为空时回退今天所在月`() {
        assertEquals(YearMonth.of(2026, 12), sheetMonthOf(null, today))
    }
}
