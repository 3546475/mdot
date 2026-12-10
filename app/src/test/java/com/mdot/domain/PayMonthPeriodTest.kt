package com.mdot.domain

import com.mdot.app.domain.CycleCalculator
import com.mdot.app.domain.model.PayMonthSheet
import com.mdot.app.domain.periodOr
import com.mdot.app.domain.taxMonthOf
import com.mdot.app.domain.withPeriod
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** 记月单据区间与税月派生（spec 003 §4/§6） */
class PayMonthPeriodTest {

    private val naturalDecember =
        CycleCalculator.Period(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))
    private val cycleDecember =
        CycleCalculator.Period(LocalDate.of(2026, 12, 26), LocalDate.of(2027, 1, 25))

    @Test
    fun `无区间时回退 fallback`() {
        assertEquals(naturalDecember, PayMonthSheet().periodOr(naturalDecember))
    }

    @Test
    fun `只有一端有值按损坏回退`() {
        val sheet = PayMonthSheet(periodFrom = "2026-12-26")
        assertEquals(naturalDecember, sheet.periodOr(naturalDecember))
    }

    @Test
    fun `起点晚于终点按损坏回退`() {
        val sheet = PayMonthSheet(periodFrom = "2027-01-25", periodTo = "2026-12-26")
        assertEquals(naturalDecember, sheet.periodOr(naturalDecember))
    }

    @Test
    fun `解析失败回退而不抛异常`() {
        val sheet = PayMonthSheet(periodFrom = "2026/12/26", periodTo = "2027-01-25")
        assertEquals(naturalDecember, sheet.periodOr(naturalDecember))
    }

    @Test
    fun `单据区间优先于 fallback`() {
        val sheet = PayMonthSheet(periodFrom = "2026-12-26", periodTo = "2027-01-25")
        assertEquals(cycleDecember, sheet.periodOr(naturalDecember))
    }

    @Test
    fun `withPeriod 往返保持区间`() {
        val round = PayMonthSheet().withPeriod(cycleDecember)
        assertEquals(cycleDecember, round.periodOr(naturalDecember))
        assertEquals("2026-12-26", round.periodFrom)
        assertEquals("2027-01-25", round.periodTo)
    }

    @Test
    fun `周期单据税月是区间结束月`() {
        val sheet = PayMonthSheet(periodFrom = "2026-12-26", periodTo = "2027-01-25")
        assertEquals(YearMonth.of(2027, 1), taxMonthOf(YearMonth.of(2026, 12), sheet))
    }

    @Test
    fun `无区间单据税月就是自己的 key`() {
        assertEquals(YearMonth.of(2026, 12), taxMonthOf(YearMonth.of(2026, 12), PayMonthSheet()))
    }

    @Test
    fun `区间损坏时税月退回自己的 key 而不是按 to 猜`() {
        val sheet = PayMonthSheet(periodFrom = "bad", periodTo = "2027-01-25")
        assertEquals(YearMonth.of(2026, 12), taxMonthOf(YearMonth.of(2026, 12), sheet))
    }
}
