package com.mdot.app.domain

import com.mdot.app.domain.model.PayMonthSheet
import java.time.LocalDate
import java.time.YearMonth

/**
 * 记月单据的记账区间（spec 003-记月记账口径）。
 *
 * 单据自带的 `periodFrom` / `periodTo` 是**事实来源**：区间在首次写入时盖一次章，
 * 之后再改考勤周期起始日、切记账口径、编辑单据都不动它——历史单据的口径必须跟当时一致。
 */

/** 解析单据区间；缺字段 / 解析失败 / 起点晚于终点 ⇒ null（视为损坏） */
private fun PayMonthSheet.rangeOrNull(): CycleCalculator.Period? {
    val from = periodFrom?.let(::parseDateOrNull) ?: return null
    val to = periodTo?.let(::parseDateOrNull) ?: return null
    return if (from.isAfter(to)) null else CycleCalculator.Period(from, to)
}

private fun parseDateOrNull(text: String): LocalDate? =
    runCatching { LocalDate.parse(text) }.getOrNull()

/**
 * 单据区间；没有可用区间时回退 [fallback]（未存盘的月份按当前口径推导，或旧数据按自然月）。
 *
 * ⚠️ **不抛异常**：这三个字段会被用户手改、旧备份、云端同步写坏，坏数据只该让口径回退，
 * 不该让整页崩掉（spec §6）。
 */
fun PayMonthSheet.periodOr(fallback: CycleCalculator.Period): CycleCalculator.Period =
    rangeOrNull() ?: fallback

/** 写盘盖章：把区间快照钉进单据（是否覆盖由调用方判断，见 `PayMonthViewModel.mutate`） */
fun PayMonthSheet.withPeriod(period: CycleCalculator.Period): PayMonthSheet = copy(
    periodFrom = period.from.toString(),
    periodTo = period.to.toString(),
)

/**
 * 税月 = 单据区间的**结束月**（工资按实际发放月计税，与记月单据标签差一个月是刻意的）。
 *
 * 旧单据无区间 ⇒ 税月就是它自己的 key（自然月）。
 * ⚠️ 别写成「税月 = key + 1 个月」：那对无区间的旧单据是错的（spec §4）。
 */
fun taxMonthOf(key: YearMonth, sheet: PayMonthSheet): YearMonth =
    taxMonthFor(key, sheet, CycleCalculator.naturalMonth(key))

/**
 * 税月（带推导回退）：单据未存盘时 [sheet] 为 null，就按当前口径推出来的区间 [fallback] 取结束月。
 *
 * 与 [taxMonthOf] 的区别：后者面向已存盘单据（无区间 ⇒ key）；本函数用于「本月还没落盘」的实时预览。
 */
fun taxMonthFor(
    key: YearMonth,
    sheet: PayMonthSheet?,
    fallback: CycleCalculator.Period,
): YearMonth = YearMonth.from(sheet?.periodOr(fallback)?.to ?: fallback.to)

/** 偏好键名前缀（与 `SettingsDataSource` 的 `paymonth_` 存储契约一致） */
const val PAY_MONTH_KEY_PREFIX = "paymonth_"

/** 从键名解析月份：`paymonth_2026-12` ⇒ `2026-12`；格式不符 ⇒ null（调用方跳过，不猜） */
fun payMonthKeyOf(prefName: String): YearMonth? =
    runCatching { YearMonth.parse(prefName.removePrefix(PAY_MONTH_KEY_PREFIX)) }.getOrNull()
