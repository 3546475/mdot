package com.mdot.app.domain

import com.mdot.app.domain.model.LeaveType
import com.mdot.app.domain.model.PayMonthItem
import com.mdot.app.domain.model.PayMonthSheet
import com.mdot.app.domain.model.PayMonthSource
import com.mdot.app.domain.model.RateTier
import com.mdot.app.domain.model.SalaryConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 个税行纳入引擎回填（v0.7.10，specs/002）：
 * 累计预扣法的累计口径由调用方经 [TaxYearContext] 注入，[applyRecordSync] 自己现算本月部分。
 */
class PayMonthTaxSyncTest {

    private val DAY = "2026-11-20"

    /** 只关心应发：底薪全额 + 无加班/请假 */
    private fun out(base: Long = 1_500_000) = PayrollCalculator.Output(
        breakdowns = emptyList(),
        otMinutes = 0,
        paidOtMinutes = 0,
        otPayCents = 0,
        leaveMinutes = 0,
        leaveDeductCents = 0,
        compBalanceMinutes = 0,
        baseIncludedCents = base,
        incomeCents = base,
        otPayByTier = emptyMap(),
        leaveDeductByType = emptyMap(),
    )

    private fun sheet() = PayMonthSheet.default()

    private fun taxOf(s: PayMonthSheet): Long =
        s.other.first { it.id == PayMonthSheet.TAX_ROW_ID }.amountCents

    private fun taxItem(s: PayMonthSheet): PayMonthItem =
        s.other.first { it.id == PayMonthSheet.TAX_ROW_ID }

    private fun sync(
        salary: SalaryConfig = SalaryConfig(baseSalaryCents = 1_500_000),
        tax: TaxYearContext? = TaxYearContext(months = 1),
        stored: PayMonthSheet = sheet(),
        out: PayrollCalculator.Output = out(),
    ) = applyRecordSync(stored, out, fillBase = true, syncedAt = DAY, tax = tax)

    // ── 1. 超 5000 自动出税：15000 − 5000 = 10000 × 3% = 300 元 ──
    @Test
    fun `底薪一万五的一月自动算出三百元`() {
        assertEquals(30_000, taxOf(sync()))
    }

    // ── 2. 不到起征点 → 0 ──
    @Test
    fun `应发四千五时为0`() {
        val s = sync(out = out(base = 450_000))
        assertEquals(0, taxOf(s))
    }

    // ── 3. 累计口径：1/2 月各 15000 → 2 月 = 累计 600 − 已缴 300 = 300 ──
    @Test
    fun `第二个月按累计已缴扣减`() {
        val s = sync(tax = TaxYearContext(priorIncomeCents = 1_500_000, priorPaidCents = 30_000, months = 2))
        assertEquals(30_000, taxOf(s))
    }

    // ── 4. 跨 36000 进 10% 档：累计应纳税所得额 40000 → 40000×10% − 2520 = 1480 元 ──
    @Test
    fun `跨档减速算扣除数`() {
        // 1..11 月累计 100000 元，无已缴 ⇒ 12 月累计应纳税所得额 = 100000 + 15000 − 5000×12 = 55000
        // 55000×10% − 2520 = 2980
        val s = sync(tax = TaxYearContext(priorIncomeCents = 10_000_000, months = 12))
        assertEquals(298_000, taxOf(s))
    }

    // ── 5. 专项附加扣除按月额 × 月数 ──
    @Test
    fun `专项附加扣除按月数累计`() {
        // 15000 − 5000 − 2000（月额 2000×1）= 8000 × 3% = 240
        val s = sync(tax = TaxYearContext(additionalMonthlyCents = 200_000, months = 1))
        assertEquals(24_000, taxOf(s))
    }

    // ── 6. 社保 + 公积金自动值计入本月专项扣除 ──
    @Test
    fun `社保公积金自动值计入专项扣除`() {
        val salary = SalaryConfig(
            baseSalaryCents = 1_500_000,
            socialInsuranceRateBp = 1050, // 10.5% ⇒ 157500 分
            housingFundRateBp = 700,      // 7%    ⇒ 105000 分
        )
        val s = applyRecordSync(
            sheet(), out(), fillBase = true, syncedAt = DAY,
            insurance = InsuranceFill.of(salary),
            tax = TaxYearContext(months = 1),
        )
        // 15000 − 5000 − 1575 − 1050 = 7375 ⇒ ×3% = 221.25 元
        assertEquals(22_125, taxOf(s))
    }

    // ── 7. 手改优先：社保被改高，个税按改后的算 ──
    @Test
    fun `本月社保手改后个税按改后口径算`() {
        val stored = sheet().copy(
            other = sheet().other.map {
                if (it.id == PayMonthSheet.SOCIAL_ROW_ID) {
                    it.copy(amountCents = 500_000, source = PayMonthSource.EDITED, engineCents = 157_500)
                } else {
                    it
                }
            },
        )
        val salary = SalaryConfig(baseSalaryCents = 1_500_000, socialInsuranceRateBp = 1050)
        val s = applyRecordSync(
            stored, out(), fillBase = true, syncedAt = DAY,
            insurance = InsuranceFill.of(salary),
            tax = TaxYearContext(months = 1),
        )
        // 15000 − 5000 − 5000（手改社保）= 5000 ⇒ ×3% = 150 元
        assertEquals(15_000, taxOf(s))
    }

    // ── 8. 升级前的 ESTIMATED 行：页面值 ≠ 估算值 ⇒ 视为手改，保留 ──
    @Test
    fun `升级前的估算行被手改过则保留`() {
        val stored = sheet().copy(
            other = sheet().other.map {
                if (it.id == PayMonthSheet.TAX_ROW_ID) {
                    it.copy(amountCents = 35_000, source = PayMonthSource.ESTIMATED, engineCents = 32_000)
                } else {
                    it
                }
            },
        )
        val s = livePreviewSheet(stored, out(), fillBase = true, syncedAt = DAY, tax = TaxYearContext(months = 1))
        assertEquals(35_000, taxOf(s))
        // 引擎元数据仍随当前引擎刷新
        assertEquals(30_000L, taxItem(s).engineCents)
    }

    // ── 8b. 页面值 = 估算值 ⇒ 未被手改，由引擎接管 ──
    @Test
    fun `升级前的估算行未被手改则被引擎接管`() {
        val stored = sheet().copy(
            other = sheet().other.map {
                if (it.id == PayMonthSheet.TAX_ROW_ID) {
                    it.copy(amountCents = 32_000, source = PayMonthSource.ESTIMATED, engineCents = 32_000)
                } else {
                    it
                }
            },
        )
        val s = livePreviewSheet(stored, out(), fillBase = true, syncedAt = DAY, tax = TaxYearContext(months = 1))
        assertEquals(30_000, taxOf(s))
    }

    // ── 9. tax = null（开关关闭）⇒ 个税行原样不动 ──
    @Test
    fun `未启用自动时不动个税行`() {
        val stored = sheet().copy(
            other = sheet().other.map {
                if (it.id == PayMonthSheet.TAX_ROW_ID) it.copy(amountCents = 12_345) else it
            },
        )
        val s = sync(stored = stored, tax = null)
        assertEquals(12_345, taxOf(s))
    }

    // ── 9b. salary.taxAutoEnabled = false ⇒ previewSheet 自动降级为 null ──
    @Test
    fun `关闭开关后预览不动个税行`() {
        val stored = sheet().copy(
            other = sheet().other.map {
                if (it.id == PayMonthSheet.TAX_ROW_ID) it.copy(amountCents = 12_345) else it
            },
        )
        val s = previewSheet(
            stored, out(), SalaryConfig(baseSalaryCents = 1_500_000, taxAutoEnabled = false),
            PayMonthDayCounts(), DAY, TaxYearContext(months = 1),
        )
        assertEquals(12_345, taxOf(s))
    }

    // ── 10. months = 0（未接入）⇒ 不崩、不动 ──
    @Test
    fun `月份数为零时不计算`() {
        val s = sync(tax = TaxYearContext())
        assertEquals(0, taxOf(s))
    }

    // ── 11. 应发 ≤ 0 ⇒ 0 ──
    @Test
    fun `应发为零时个税为零`() {
        val s = sync(out = out(base = 0))
        assertEquals(0, taxOf(s))
    }
}
