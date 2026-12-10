package com.mdot.app.feature.tax

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mdot.app.R
import com.mdot.app.core.datastore.SettingsDataSource
import com.mdot.app.domain.TaxCalculator
import com.mdot.app.domain.taxYearTotalsUpTo
import com.mdot.app.domain.model.PayMonthSheet
import com.mdot.app.domain.model.SalaryConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

/**
 * 个税估算（累计预扣法，docs/20 P3-5）。
 *
 * **数据尽量自己算**（硬规则 12）：累计收入 / 累计专项扣除（社保+公积金）/ 累计已预缴个税
 * 全部从**本年的记月单据**汇总；用户只需勾一次「专项附加扣除」。
 * 结果只是**估算**——页面必须写明仅供参考，以单位实际代扣为准。
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class TaxEstimateViewModel @Inject constructor(
    private val settings: SettingsDataSource,
) : ViewModel() {

    /** 目标月份（默认为当月；用户也可在页面里切） */
    private val month = MutableStateFlow(YearMonth.now())

    /** 用户在手输的「本期税额」文本；null = 仍显示估算值 */
    private val manualText = MutableStateFlow<String?>(null)

    /** 目标月 + 全部存盘单据（税月可跨年，只取当年会漏掉上一年 12 月的周期单据） */
    private val yearSheets = month.flatMapLatest { m ->
        settings.allPayMonthsFlow.map { m to it }
    }

    val state: StateFlow<TaxUiState> = combine(
        yearSheets,
        settings.salaryFlow,
        manualText,
    ) { (m, sheets), salary, manual ->
        TaxUiState(
            month = m,
            estimateInput = buildInput(m, salary, sheets),
            additionalMonthlyCents = salary.taxAdditionalDeductionCents,
            deductionKeys = salary.taxDeductionItemKeys,
            manualText = manual,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TaxUiState())

    /** 累计口径：按**税月**归集（单据自带区间优先），收入/专项扣除都算到目标月。
     *  税月必须按**每张单据自己的 key** 算（旧 `taxMonthOf(m, sheet)` 会把无区间单据全塔到目标月） */
    private fun buildInput(
        m: YearMonth,
        salary: SalaryConfig,
        sheets: Map<String, PayMonthSheet>,
    ): TaxCalculator.Input {
        val totals = taxYearTotalsUpTo(m, sheets)
        return TaxCalculator.Input(
            cumulativeIncomeCents = totals.incomeThroughCents,
            cumulativeDeductionCents = totals.deductionThroughCents,
            cumulativeSpecialCents = totals.specialThroughCents,
            cumulativeAdditionalCents = salary.taxAdditionalDeductionCents * m.monthValue,
            cumulativePaidCents = totals.paidBeforeCents,
            months = m.monthValue,
        )
    }
    fun onMonth(target: YearMonth) {
        month.value = target
        manualText.value = null
    }

    fun onManualTax(text: String) = manualText.update { text.filter { c -> c.isDigit() || c == '.' } }

    /** 勾选/取消专项附加扣除项（多选）；金额 = 各项之和 */
    fun toggleDeduction(key: String, cents: Long) {
        viewModelScope.launch {
            val cur = settings.salaryFlow.first()
            val keys = if (key in cur.taxDeductionItemKeys) cur.taxDeductionItemKeys - key
            else cur.taxDeductionItemKeys + key
            val total = TaxDeductionItems.ALL.filter { it.key in keys }.sumOf { it.monthlyCents }
            settings.setSalary(
                cur.copy(taxDeductionItemKeys = keys, taxAdditionalDeductionCents = total),
            )
            manualText.value = null
        }
    }
}
/** 个税页状态（估算结果全部由 [estimateInput] 现算，不缓存） */
data class TaxUiState(
    val month: YearMonth = YearMonth.now(),
    val estimateInput: TaxCalculator.Input = TaxCalculator.Input(
        cumulativeIncomeCents = 0,
        cumulativeSpecialCents = 0,
        cumulativeAdditionalCents = 0,
        cumulativePaidCents = 0,
        months = 1,
    ),
    val additionalMonthlyCents: Long = 0,
    val deductionKeys: Set<String> = emptySet(),
    val manualText: String? = null,
) {
    val estimate: TaxCalculator.Output get() = TaxCalculator.estimate(estimateInput)
}

/** 专项附加扣除预置项（2023 年起标准；选项优先，不让人去查税率表） */
/**
 * 专项附加扣除预置项（2023 年起标准；选项优先，不让人去查税率表）。
 *
 * [common] = 「常用」：弹层里置顶成一组，先把最可能用到的摆到眼前（用户 2026-09-23 提：8 项一眼排开太多）。
 * 判定依据：这四项**全国统一、覆盖面最广**——子女教育 / 婴幼儿照护 / 赡养老人 / 住房贷款利息；
 * 住房租金分一线/二线/其他三个城市档位（属于「按城市挑一个」的子选择）与继续教育归「其他」。
 *
 * ⚠️ 显示名走 [labelRes] 而不是中文字面量：与 `ChoicePillOption` / `HomeCardContentUi` 同一惯例
 * （硬规则 10——用户可见文案进 strings），改文案不用改代码。
 */
data class TaxDeductionItem(
    val key: String,
    @StringRes val labelRes: Int,
    val monthlyCents: Long,
    val common: Boolean = false,
)

object TaxDeductionItems {
    val ALL = listOf(
        TaxDeductionItem("child_edu", R.string.tax_deduction_item_child_edu, 200_000L, common = true),
        TaxDeductionItem("infant", R.string.tax_deduction_item_infant, 200_000L, common = true),
        TaxDeductionItem("elderly", R.string.tax_deduction_item_elderly, 300_000L, common = true),
        TaxDeductionItem("continuing_edu", R.string.tax_deduction_item_continuing_edu, 40_000L),
        TaxDeductionItem("mortgage", R.string.tax_deduction_item_mortgage, 100_000L, common = true),
        TaxDeductionItem("rent_1500", R.string.tax_deduction_item_rent_1500, 150_000L),
        TaxDeductionItem("rent_1100", R.string.tax_deduction_item_rent_1100, 110_000L),
        TaxDeductionItem("rent_800", R.string.tax_deduction_item_rent_800, 80_000L),
    )

    /** 「常用」组（弹层里置顶）；其余项走 [other] */
    val COMMON = ALL.filter { it.common }
    val OTHER = ALL.filterNot { it.common }
}
