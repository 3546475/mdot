package com.mdot.app.domain

import com.mdot.app.domain.model.LeaveType
import com.mdot.app.domain.model.PayMonthItem
import com.mdot.app.domain.model.PayMonthSheet
import com.mdot.app.domain.model.PayMonthSource
import com.mdot.app.domain.model.SalaryConfig
import java.time.YearMonth

/**
 * 记月（月度工资单）的**引擎推导**（纯函数，供单测）：
 * 存盘回填（[applyRecordSync]）与实时预览（[livePreviewSheet]）。
 * 两处共用同一套推导，避免两套算法漂移（硬规则 12：推导必须复用 domain 引擎函数）。
 * 原在 `feature/stats/PayMonthViewModel.kt`，2026-09-28 首页实时预览需要复用时迁入 domain。
 *
 * 实时预览的使用者：首页数据区「实发工资」与**记月页本身**（2026-09-28 起记月页整页实时出数，
 * 「同步本月考勤」按钮移除）——[applyRecordSync] 仍作为两者的共同推导内核。
 */

/**
 * 记月「实时预览单据」的**唯一组装处**：存盘单据 + 引擎输出 → 一份"页上看到的就是这份"的单据（只算不写盘）。
 *
 * 三处共用：记月页 `PayMonthViewModel.previewFlow`、首页数据区、**导出「工资单 CSV」**（v0.7.9.0）。
 * 各写一套必然漂移——尤其导出，正是 docs/20 P0-1 定下的「发出去的和 App 里看到的是同一份」。
 *
 * @param stored 已按行模板铺底的存盘单据（模板铺底只在"本月无存盘单据"时做一次，见 `PayMonthViewModel.storedFlow`）
 * @param out 区间引擎输出；null（工地无引擎值）时原样返回 [stored]
 * @param syncedAt 来源戳日期（VM 传当天，便于单测固定）
 */
fun previewSheet(
    stored: PayMonthSheet,
    out: PayrollCalculator.Output?,
    salary: SalaryConfig,
    dayCounts: PayMonthDayCounts,
    syncedAt: String,
    /** 个税累计口径的跨月输入；null（开关关闭 / 工地无引擎）时不动个税行 */
    tax: TaxYearContext? = null,
): PayMonthSheet {
    if (out == null) return stored
    return livePreviewSheet(
        stored,
        out,
        fillBase = salary.includeBase,
        syncedAt = syncedAt,
        compCashCents = PayrollCalculator.compCashCents(salary, out),
        compMinutes = PayrollCalculator.compFromOtMinutes(out),
        insurance = InsuranceFill.of(salary),
        // 请假分钟取**引擎**的数（单一出处），不在这里重数一遍
        dayCounts = dayCounts.copy(leaveMinutes = out.leaveMinutes),
        tax = if (salary.taxAutoEnabled) tax else null,
    )
}

/** 记月同步（纯函数，供单测）：仅回填存在的行——加班工资/事假/病假；基本工资仅在薪资含底薪时回填；其余行与分组不动。 *
 * 回填时打**来源戳**（[PayMonthSource.SYNCED] + engineCents 引擎原值 + syncedAt 日期），
 * 让「哪个数是引擎算的、哪个是手写的」可追溯（docs/20 P0-3）；[syncedAt] 由调用方传（VM 用当天日期，便于单测固定值）。
 */
internal fun applyRecordSync(
    sheet: PayMonthSheet,
    out: PayrollCalculator.Output,
    fillBase: Boolean,
    syncedAt: String,
    /** 「调休折现」金额（分），由 [PayrollCalculator.compCashCents] 算好传入 */
    compCashCents: Long = 0,
    /** 推导依据：本月转调休分钟，UI 渲染成「本月转调休 1.5 小时」 */
    compMinutes: Int = 0,
    /** 社保/公积金自动回填载荷（比例 0 = 不算，行保持原值） */
    insurance: InsuranceFill = InsuranceFill(),
    /**
     * 本月的四个天数计数，供「按日计算」的行做推导（v0.7.8.4）。
     * 默认全 0 ⇒ 这些行算出 0 元（而不是崩或沿用旧值），保持旧调用点行为不变。
     */
    dayCounts: PayMonthDayCounts = PayMonthDayCounts(),
    /** 个税累计口径的跨月输入；null = 不自动算个税（开关关闭 / 未接入） */
    tax: TaxYearContext? = null,
): PayMonthSheet {
    fun set(
        list: List<PayMonthItem>,
        id: Long,
        cents: Long,
        derivationMinutes: Int? = null,
        derivationBaseCents: Long? = null,
        derivationRateBp: Int? = null,
    ) = list.map {
        if (it.id == id) {
            it.copy(
                amountCents = cents,
                source = PayMonthSource.SYNCED,
                engineCents = cents,
                syncedAt = syncedAt,
                derivationMinutes = derivationMinutes,
                derivationBaseCents = derivationBaseCents,
                derivationRateBp = derivationRateBp,
            )
        } else {
            it
        }
    }

    val basic = if (fillBase) set(sheet.basic, PayMonthSheet.BASE_ROW_ID, out.baseIncludedCents) else sheet.basic
    val engineFilled = sheet.copy(
        // 加班工资 ← 引擎；「调休折现」← 转调休分钟按同一套口径折算（自动，不用手填）
        basic = set(
            set(basic, 2L, out.otPayCents),
            PayMonthSheet.COMP_ROW_ID,
            compCashCents,
            derivationMinutes = compMinutes.takeIf { it > 0 },
        ),
        deduction = set(
            set(sheet.deduction, 6L, out.leaveDeductByType[LeaveType.PERSONAL] ?: 0L),
            7L, out.leaveDeductByType[LeaveType.SICK] ?: 0L,
        ),
        // 社保/公积金 ← 薪资设定里的「基数 × 比例」（设一次、之后每月自动）。
        // ⚠️ 比例 0 = 用户没启用该项，**不动该行**——否则会把用户手填的金额清零。
        other = sheet.other
            .let {
                if (insurance.socialRateBp <= 0) it
                else set(
                    it,
                    PayMonthSheet.SOCIAL_ROW_ID,
                    insurance.socialCents,
                    derivationBaseCents = insurance.socialBaseCents,
                    derivationRateBp = insurance.socialRateBp,
                )
            }
            .let {
                if (insurance.fundRateBp <= 0) it
                else set(
                    it,
                    PayMonthSheet.FUND_ROW_ID,
                    insurance.fundCents,
                    derivationBaseCents = insurance.fundBaseCents,
                    derivationRateBp = insurance.fundRateBp,
                )
            },
    )
    // ---- 按日计算的行（v0.7.8.4）：**四组都要过**，（全勤奖已于同轮撤回自动化、降为手填。）
    // 且必须在上面那批引擎行回填之后（否则会覆盖掉它们的来源戳）----
    val autoFilled = engineFilled.copy(
        basic = applyAutoRows(engineFilled.basic, dayCounts, syncedAt),
        subsidy = applyAutoRows(engineFilled.subsidy, dayCounts, syncedAt),
        deduction = applyAutoRows(engineFilled.deduction, dayCounts, syncedAt),
        other = applyAutoRows(engineFilled.other, dayCounts, syncedAt),
    )
    // ---- 个税（v0.7.10）：与社保/公积金同为引擎行，口径为**累计预扣法**。
    // 必须最后算：本月收入/专项扣除要等上面各行填完才知道，且用「手改优先」后的有效值
    // （用户把社保改高了，累计专项扣除就该按改后的算）。----
    if (tax == null || tax.months <= 0) return autoFilled
    val effective = autoFilled.copy(
        basic = liveMerged(sheet.basic, autoFilled.basic),
        subsidy = liveMerged(sheet.subsidy, autoFilled.subsidy),
        deduction = liveMerged(sheet.deduction, autoFilled.deduction),
        other = liveMerged(sheet.other, autoFilled.other),
    )
    val taxOut = TaxCalculator.estimate(
        TaxCalculator.Input(
            cumulativeIncomeCents = tax.priorIncomeCents + effective.incomeCents,
            cumulativeDeductionCents = tax.priorDeductionCents + effective.deductionCents,
            cumulativeSpecialCents = tax.priorSpecialCents + effective.specialDeductionCents,
            cumulativeAdditionalCents = tax.additionalMonthlyCents * tax.months,
            cumulativePaidCents = tax.priorPaidCents,
            months = tax.months,
        ),
    )
    return autoFilled.copy(other = set(autoFilled.other, PayMonthSheet.TAX_ROW_ID, taxOut.currentTaxCents))
}

/** 某月单据里「个人所得税」行的金额（累计已缴口径） */
internal fun taxRowOf(sheet: PayMonthSheet): Long =
    sheet.other.firstOrNull { it.id == PayMonthSheet.TAX_ROW_ID }?.amountCents ?: 0L

/**
 * 从**已存盘**单据汇总出目标月的个税累计口径（三处消费者共用，避免各写一套）。
 *
 * ⚠️ 只读 [storedMonths]（存盘值），**不许**传实时预览结果：预览会再调本函数反推，成环。
 * 从未打开过的历史月份不在 [storedMonths] 里，按 0 计入（已知限制，见 specs/002 plan §7）。
 *
 * @param month 目标月（`months` = 它的 monthValue，累计区间 = 1 月到上月）
 * @param storedMonths 目标月所在年度的存盘单据（键 = 月份 1–12，来自 `payMonthsFlow(year)`）
 * @return 开关关闭时 null（= 不自动算个税）
 */
fun taxContextOf(
    month: java.time.YearMonth,
    storedMonths: Map<Int, PayMonthSheet>,
    salary: SalaryConfig,
): TaxYearContext? = taxContextFor(
    taxMonth = month,
    sheets = storedMonths.mapKeys { (m, _) ->
        "${PAY_MONTH_KEY_PREFIX}${month.year}-${m.toString().padStart(2, '0')}"
    },
    salary = salary,
)

/**
 * 按**税月**归集个税累计口径（spec 003）：税月 = 每张单据自己区间的结束月。
 *
 * 输入是**全部**存盘单据（可跨年）——周期单据的税月是次月，`payMonthsFlow(year)` 只盖一年会漏掉
 * 上一年 12 月那张。
 *
 * 归集规则：同一税月的多张单据**金额累加**（切口径期可能同时存在自然月单与周期单），不择一。
 * 只计入税月 `1..taxMonth-1` 的部分；本月自己的收入由 [applyRecordSync] 现算。
 */
fun taxContextFor(
    taxMonth: YearMonth,
    sheets: Map<String, PayMonthSheet>,
    salary: SalaryConfig,
): TaxYearContext? {
    if (!salary.taxAutoEnabled) return null
    val prior = sheets.entries.mapNotNull { (prefKey, sheet) ->
        val key = payMonthKeyOf(prefKey) ?: return@mapNotNull null
        val t = taxMonthOf(key, sheet)
        if (t.year == taxMonth.year && t.monthValue < taxMonth.monthValue) sheet else null
    }
    return TaxYearContext(
        priorIncomeCents = prior.sumOf { it.incomeCents },
        priorDeductionCents = prior.sumOf { it.deductionCents },
        priorSpecialCents = prior.sumOf { it.specialDeductionCents },
        priorPaidCents = prior.sumOf { taxRowOf(it) },
        additionalMonthlyCents = salary.taxAdditionalDeductionCents,
        months = taxMonth.monthValue,
    )
}

/**
 * 个税页的累计基数（税月 ≤ [taxMonth]，**含本月已存盘单据**）。
 *
 * 与 [taxContextFor] 逐单同口径：按 `payMonthKeyOf` 解出**每张单据自己的 key** 再算税月。
 * ⚠️ 不能拿目标月当所有单据的 key——无区间的旧单据会全部塌到目标月，
 * 结果是跨年收入被重复累计、累计已缴恒为 0（docs/11 129）。
 */
data class TaxYearTotals(
    /** 税月 1..本月 收入合计（页面「累计收入（1–本月）」；应发口径，未减扣款） */
    val incomeThroughCents: Long = 0,
    /** 税月 1..本月 扣款项目合计（事假/病假等，冲减应税收入） */
    val deductionThroughCents: Long = 0,
    /** 税月 1..本月 专项扣除合计（社保 + 公积金） */
    val specialThroughCents: Long = 0,
    /** 税月 1..上月 个税行合计（累计已预缴） */
    val paidBeforeCents: Long = 0,
)

/** 按税月归集个税页的累计基数；口径见 [TaxYearTotals] */
fun taxYearTotalsUpTo(
    taxMonth: YearMonth,
    sheets: Map<String, PayMonthSheet>,
): TaxYearTotals {
    var income = 0L
    var deduction = 0L
    var special = 0L
    var paid = 0L
    for ((prefKey, sheet) in sheets) {
        val key = payMonthKeyOf(prefKey) ?: continue
        val taxMonthOfSheet = taxMonthOf(key, sheet)
        if (taxMonthOfSheet.year != taxMonth.year || taxMonthOfSheet > taxMonth) continue
        income += sheet.incomeCents
        deduction += sheet.deductionCents
        special += sheet.specialDeductionCents
        if (taxMonthOfSheet < taxMonth) paid += taxRowOf(sheet)
    }
    return TaxYearTotals(income, deduction, special, paid)
}

/**
 * 个税累计口径的**跨月输入**（本年 1 月到**上月**的已存盘汇总）。
 *
 * 只含「上月为止」：本月收入/专项扣除要等 [applyRecordSync] 把各行填完才知道，
 * 故由它自己现算（见该函数末尾）。
 *
 * @param priorIncomeCents 1..上月 记月收入合计（`incomeCents`，应发口径）
 * @param priorDeductionCents 1..上月 扣款项目合计（`deductionCents`，冲减应税收入）
 * @param priorSpecialCents 1..上月 专项扣除合计（`specialDeductionCents` = 社保 + 公积金）
 * @param priorPaidCents 1..上月 个税行金额合计（累计已预缴）
 * @param additionalMonthlyCents 专项附加扣除**月额**（内部按月份数相乘）
 * @param months 计税月份数（= 目标月的 monthValue）；<= 0 = 不计算
 */
data class TaxYearContext(
    val priorIncomeCents: Long = 0,
    val priorDeductionCents: Long = 0,
    val priorSpecialCents: Long = 0,
    val priorPaidCents: Long = 0,
    val additionalMonthlyCents: Long = 0,
    val months: Int = 0,
)

/**
 * 按「引擎管钱的行」重算金额（纯函数）：
 * - **按日行**：`日单价 × 天数`（天数按该行自己的口径与"是否扣请假"），并把天数/单价记进推导依据
 */
private fun applyAutoRows(
    rows: List<PayMonthItem>,
    counts: PayMonthDayCounts,
    syncedAt: String,
): List<PayMonthItem> = rows.map { item ->
    when {
        item.isDailyComputed -> {
            // 夜班联动行只数夜班记录日；天数口径/请假开关不参与，避免“按应出勤发夜班补贴”
            val days = if (item.nightShiftLinked == true) {
                counts.nightRecordDayCount.toDouble()
            } else {
                counts.days(item.dayBasis, item.dayDeductLeave)
            }
            val cents = PayMonthDaily.dailyCents(item.dayRateCents, days)
            item.copy(
                amountCents = cents,
                source = PayMonthSource.SYNCED,
                engineCents = cents,
                syncedAt = syncedAt,
                derivationDays = days,
                derivationUnitCents = item.dayRateCents,
            )
        }

        // ⚠️ 全勤奖**故意不在这里自动推导**（2026-10-08 用户定：从自动降为手动填）。
        // 曾做过"满勤发、缺勤归零"，但全勤的真实判定条件远超 App 能拿到的数据
        // （迟到/早退/漏打卡都要上下班时刻，App 只记时长；且年假/调休该不该算缺勤各公司不一），
        // 硬判只会给出用户不认可的结论。故它现在就是一行普通手填项。
        else -> item
    }
}

/**
 * 社保/公积金自动回填载荷（由薪资设定算出，docs/20「自动 > 选项 > 手动」）。
 * 比例 0 = 用户没启用该项，对应行保持手填不动。
 */
internal data class InsuranceFill(
    val socialCents: Long = 0,
    val socialBaseCents: Long = 0,
    val socialRateBp: Int = 0,
    val fundCents: Long = 0,
    val fundBaseCents: Long = 0,
    val fundRateBp: Int = 0,
) {
    companion object {
        /** 从薪资设定算出两个载荷（比例 0 时金额也是 0） */
        fun of(salary: SalaryConfig) = InsuranceFill(
            socialCents = PayrollCalculator.socialInsuranceCents(salary),
            socialBaseCents = PayrollCalculator.socialInsuranceBaseCents(salary),
            socialRateBp = salary.socialInsuranceRateBp,
            fundCents = PayrollCalculator.housingFundCents(salary),
            fundBaseCents = PayrollCalculator.housingFundBaseCents(salary),
            fundRateBp = salary.housingFundRateBp,
        )
    }
}

/**
 * 首页数据区「实发工资」的**实时预览单据**（只算不写盘）：
 * 引擎算得出的行（基本工资/加班工资/调休折现/事假/病假/社保/公积金）用**当前**考勤与薪资设定
 * 实时推导——与「同步本月考勤」（[applyRecordSync]）完全同一套算法；用户自有的行保留手改值
 * （[PayMonthItem.isUserOwned]），其余手填行（全勤奖/其它补贴/个税…）照存盘单据计入。
 *
 * 因此首页 hero 与记月页汇总卡的实发 = 本预览的 `netCents`，**不需要任何「同步」动作**（2026-09-28 用户要求）。
 * [syncedAt] 仅供 [applyRecordSync] 的来源戳格式完整；预览不落盘，该日期无展示用途。
 */
internal fun livePreviewSheet(
    sheet: PayMonthSheet,
    out: PayrollCalculator.Output,
    fillBase: Boolean,
    syncedAt: String,
    compCashCents: Long = 0,
    compMinutes: Int = 0,
    insurance: InsuranceFill = InsuranceFill(),
    dayCounts: PayMonthDayCounts = PayMonthDayCounts(),
    /** 个税累计口径的跨月输入；null = 不自动算个税 */
    tax: TaxYearContext? = null,
): PayMonthSheet {
    val synced = applyRecordSync(sheet, out, fillBase, syncedAt, compCashCents, compMinutes, insurance, dayCounts, tax)
    return synced.copy(
        basic = liveMerged(sheet.basic, synced.basic),
        subsidy = liveMerged(sheet.subsidy, synced.subsidy),
        deduction = liveMerged(sheet.deduction, synced.deduction),
        other = liveMerged(sheet.other, synced.other),
    )
}

/**
 * 逐行合并预览：**用户自有的行保留存盘值**（手改优先，docs/20 P0-3/P2-2），
 * 其余行用引擎实时值；行序以同步结果为准（同步不改行序）。
 *
 * 曾引擎回填过的手改行（engineCents 非空）顺带把**引擎元数据**（engineCents/syncedAt/推导依据）
 * 刷新到实时引擎值——金额仍是用户的，但「已手改（引擎 X）」的 X 与对账差额跟**当前**引擎走，
 * 不冻结在手改当时（2026-09-28 记月页实时化）；纯手填行（engineCents 为空）原样保留、不进对账。
 * ⚠️ 归属判定只看**存盘行**（[isUserOwned] 读 old），刷新只发生在预览结果里、不落盘。
 */
private fun liveMerged(old: List<PayMonthItem>, new: List<PayMonthItem>): List<PayMonthItem> =
    new.map { n ->
        val o = old.firstOrNull { it.id == n.id } ?: return@map n
        when {
            !o.isUserOwned() -> n
            // 纯手填行（从未被引擎戳过）：整行保留，连 engineCents 也不补——保持「不进对账」的口径
            o.engineCents == null -> o
            else -> o.copy(
                engineCents = n.engineCents,
                syncedAt = n.syncedAt,
                derivationMinutes = n.derivationMinutes,
                derivationBaseCents = n.derivationBaseCents,
                derivationRateBp = n.derivationRateBp,
            )
        }
    }

/**
 * 该行金额是不是**用户自己的**：`EDITED`（同步后手改）或「无引擎戳且金额非 0」（纯手填）。
 * 实时预览对这种行保留用户值、不被引擎当前值覆盖；金额为 0 且从未同步的行视为「待引擎填」，
 * 正是实时预览要补上的部分。
 *
 * ⚠️ **引擎管钱的行（[PayMonthItem.isAutoManaged]，目前只有按日行）一律不算"用户自己的"**。
 * 存盘里它们首次同步前 amountCents 非 0 且无引擎戳，若被判成用户所有，
 * 实时预览就会永远保留旧值 —— 按日补贴不自动算，自动推导形同虚设。
 * （全勤奖曾也在此列，2026-10-08 撤回自动化后降为手填、**改为受本函数保护**，见 docs/11 077。）
 */
internal fun PayMonthItem.isUserOwned(): Boolean =
    !isAutoManaged && (
        source == PayMonthSource.EDITED ||
            (engineCents == null && amountCents != 0L) ||
            // 升级前的个税行（旧「填入记月」写入）：页面值 ≠ 当时估算值 ⇒ 用户改过，保留。
            // 只有个税行会产生 ESTIMATED，故不影响其它行。
            (source == PayMonthSource.ESTIMATED && engineCents != null && amountCents != engineCents)
        )
