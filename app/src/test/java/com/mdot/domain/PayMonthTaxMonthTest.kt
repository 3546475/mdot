package com.mdot.domain

import com.mdot.app.domain.TaxYearContext
import com.mdot.app.domain.model.PayMonthItem
import com.mdot.app.domain.model.PayGroup
import com.mdot.app.domain.model.PayMonthSheet
import com.mdot.app.domain.model.SalaryConfig
import com.mdot.app.domain.taxContextFor
import com.mdot.app.domain.taxContextOf
import com.mdot.app.domain.taxYearTotalsUpTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.YearMonth

/** 个税按税月归集（spec 003 §4：税月 = 单据区间结束月） */
class PayMonthTaxMonthTest {

    private val salary = SalaryConfig(taxAutoEnabled = true)

    private fun sheet(
        from: String?,
        to: String?,
        income: Long,
        tax: Long = 0,
        deduction: Long = 0,
        social: Long = 0,
        fund: Long = 0,
        extra: Long = 0,
    ) = PayMonthSheet(
        basic = listOf(PayMonthItem(id = PayMonthSheet.BASE_ROW_ID, name = "基本工资", amountCents = income)),
        deduction = if (deduction == 0L) emptyList()
        else listOf(PayMonthItem(id = 1, name = "事假", amountCents = deduction)),
        other = listOfNotNull(
            PayMonthItem(PayMonthSheet.TAX_ROW_ID, "个人所得税", tax).takeIf { tax != 0L },
            PayMonthItem(PayMonthSheet.SOCIAL_ROW_ID, "社保", social).takeIf { social != 0L },
            PayMonthItem(PayMonthSheet.FUND_ROW_ID, "公积金", fund).takeIf { fund != 0L },
            PayMonthItem(990, "工会费", extra).takeIf { extra != 0L },
        ),
        periodFrom = from,
        periodTo = to,
    )

    @Test
    fun `跨年周期单据与次年自然月单据累加到同一个税月`() {
        val sheets = mapOf(
            // 上一年 12 月的周期单据：区间结束在次年 1 月 ⇒ 税月 1 月
            "paymonth_2025-12" to sheet("2025-12-26", "2026-01-25", income = 1_000_000, tax = 30_000),
            // 本年 1 月的自然月单据：税月也是 1 月
            "paymonth_2026-01" to sheet("2026-01-01", "2026-01-31", income = 500_000, tax = 10_000),
            // 本年 2 月：属于需要累计的「上月」
            "paymonth_2026-02" to sheet("2026-02-01", "2026-02-28", income = 600_000, tax = 20_000),
        )
        val ctx = taxContextFor(YearMonth.of(2026, 3), sheets, salary)!!
        // 3 月税月累计 = 1 月税月（两张相加）+ 2 月税月
        assertEquals(1_000_000 + 500_000 + 600_000, ctx.priorIncomeCents)
        assertEquals(30_000 + 10_000 + 20_000, ctx.priorPaidCents)
        assertEquals(3, ctx.months)
    }

    @Test
    fun `同一税月的多张单据金额累加`() {
        val sheets = mapOf(
            "paymonth_2026-01" to sheet("2026-01-01", "2026-01-31", income = 300_000),
            // 同一税月 1 月，但来自上一年 12 月的周期单据
            "paymonth_2025-12" to sheet("2025-12-26", "2026-01-25", income = 200_000),
        )
        val ctx = taxContextFor(YearMonth.of(2026, 2), sheets, salary)!!
        assertEquals(500_000, ctx.priorIncomeCents)
    }

    @Test
    fun `无区间旧单据不受口径影响仍按自然月归税月`() {
        val sheets = mapOf(
            "paymonth_2026-01" to sheet(null, null, income = 300_000),
        )
        // 1 月的旧单据属于 1 月税月，不该被算进 2 月的累计之外；查 2 月应含它
        assertEquals(300_000, taxContextFor(YearMonth.of(2026, 2), sheets, salary)!!.priorIncomeCents)
        // 若按键平移（税月 = key + 1）就会错算成 2 月税月 ⇒ 查 2 月时应当**不**含自己
        assertEquals(0, taxContextFor(YearMonth.of(2026, 1), sheets, salary)!!.priorIncomeCents)
    }

    @Test
    fun `税年之外的税月不计入`() {
        val sheets = mapOf(
            "paymonth_2025-01" to sheet("2025-01-01", "2025-01-31", income = 900_000),
        )
        assertEquals(0, taxContextFor(YearMonth.of(2026, 6), sheets, salary)!!.priorIncomeCents)
    }

    @Test
    fun `键名格式不符的单据被跳过而不是崩`() {
        val sheets = mapOf("paymonth_broken" to sheet("2026-01-01", "2026-01-31", income = 300_000))
        assertEquals(0, taxContextFor(YearMonth.of(2026, 2), sheets, salary)!!.priorIncomeCents)
    }

    @Test
    fun `关闭自动计算时返回 null`() {
        assertNull(taxContextFor(YearMonth.of(2026, 2), emptyMap(), SalaryConfig(taxAutoEnabled = false)))
    }

    @Test
    fun `旧适配器在无区间单据上与旧实现等价`() {
        val months = mapOf(1 to sheet(null, null, income = 300_000, tax = 10_000))
        val ctx = taxContextOf(YearMonth.of(2026, 2), months, salary)
        assertNotNull(ctx)
        assertEquals(300_000, ctx!!.priorIncomeCents)
        assertEquals(10_000, ctx.priorPaidCents)
        assertEquals(2, ctx.months)
    }

    @Test
    fun `专项扣除只算社保公积金_扣款冲减收入_其他项目不计税`() {
        val months = mapOf(
            1 to sheet(
                null,
                null,
                income = 300_000,
                tax = 10_000,
                deduction = 5_000,
                social = 800,
                fund = 300,
                extra = 1_200,
            ),
        )
        val ctx: TaxYearContext = taxContextOf(YearMonth.of(2026, 2), months, salary)!!
        assertEquals(800 + 300, ctx.priorSpecialCents)
        assertEquals(5_000, ctx.priorDeductionCents)
        assertEquals(10_000, ctx.priorPaidCents)
    }

    // --- 个税页累计基数（docs/11 129：不能拿目标月当每张单据的 key）---

    @Test
    fun `累计已缴只算税月更早的单据`() {
        val sheets = mapOf(
            "paymonth_2026-01" to sheet("2026-01-01", "2026-01-31", income = 300_000, tax = 10_000),
            "paymonth_2026-02" to sheet("2026-02-01", "2026-02-28", income = 200_000, tax = 5_000),
        )
        val totals = taxYearTotalsUpTo(YearMonth.of(2026, 2), sheets)
        assertEquals(500_000, totals.incomeThroughCents)
        assertEquals(10_000, totals.paidBeforeCents)
    }

    @Test
    fun `累计基数里专项只算社保公积金_扣款单独计数`() {
        val sheets = mapOf(
            "paymonth_2026-01" to sheet(
                null,
                null,
                income = 300_000,
                tax = 10_000,
                deduction = 5_000,
                social = 800,
                fund = 300,
                extra = 1_200,
            ),
        )
        val totals = taxYearTotalsUpTo(YearMonth.of(2026, 2), sheets)
        assertEquals(800 + 300, totals.specialThroughCents)
        assertEquals(5_000, totals.deductionThroughCents)
    }

    @Test
    fun `无区间旧单据不会塌到目标月`() {
        // 2026 年三张未盖章单据；查 2027-01 时一张都不该进来（旧实现因拿目标月当 key 全量重复累计）
        val sheets = mapOf(
            "paymonth_2026-10" to sheet(null, null, income = 450_000),
            "paymonth_2026-11" to sheet(null, null, income = 105_000),
            "paymonth_2026-12" to sheet(null, null, income = 0, deduction = 1_100),
        )
        val totals = taxYearTotalsUpTo(YearMonth.of(2027, 1), sheets)
        assertEquals(0, totals.incomeThroughCents)
        assertEquals(0, totals.specialThroughCents)
        assertEquals(0, totals.paidBeforeCents)
    }

    @Test
    fun `跨年周期单据只归到自己的税月`() {
        val sheets = mapOf(
            "paymonth_2026-12" to sheet("2026-12-26", "2027-01-25", income = 450_000, tax = 0),
        )
        // 税月 2027-01 ⇒ 查 2026-12 不得含它（它属于次年）
        assertEquals(0, taxYearTotalsUpTo(YearMonth.of(2026, 12), sheets).incomeThroughCents)
        // 查 2027-01 才含
        assertEquals(450_000, taxYearTotalsUpTo(YearMonth.of(2027, 1), sheets).incomeThroughCents)
    }

    @Test
    fun `同税月多张单据金额相加`() {
        val sheets = mapOf(
            "paymonth_2026-12" to sheet("2026-12-26", "2027-01-25", income = 1_000_000),
            "paymonth_2027-01" to sheet("2027-01-01", "2027-01-31", income = 500_000),
        )
        assertEquals(1_500_000, taxYearTotalsUpTo(YearMonth.of(2027, 1), sheets).incomeThroughCents)
    }
}
