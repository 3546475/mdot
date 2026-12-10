package com.mdot.app.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mdot.app.core.datastore.SettingsDataSource
import com.mdot.app.core.holiday.HolidayRepository
import com.mdot.app.core.repository.RecordRepository
import com.mdot.app.core.sync.SyncEngine
import com.mdot.app.core.repository.SiteRepository
import com.mdot.app.domain.SitePayCalculator
import com.mdot.app.domain.toCalcLite
import com.mdot.app.domain.CycleCalculator
import com.mdot.app.domain.InsuranceFill
import com.mdot.app.domain.PayrollCalculator
import com.mdot.app.domain.livePreviewSheet
import com.mdot.app.domain.periodOr
import com.mdot.app.domain.taxContextFor
import com.mdot.app.domain.taxMonthFor
import com.mdot.app.domain.model.BottomBarConfig
import com.mdot.app.domain.model.HomeCardContents
import com.mdot.app.domain.model.HomeCardsConfig
import com.mdot.app.domain.model.PayMonthSheet
import com.mdot.app.domain.model.SalaryConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class HomeUiState(
    val loading: Boolean = true,
    val backupConfigured: Boolean = false,
    val backupConflict: Boolean = false,
    val lastBackupAt: Long = 0,
    val period: CycleCalculator.Period? = null,
    val cycleOtMinutes: Int = 0,
    val todayOtMinutes: Int = 0,
    val cycleOtPayCents: Long? = null,
    val monthOtPayCents: Long? = null,
    val monthIncomeCents: Long? = null,
    val compBalanceMinutes: Int = 0,
    /** 首页卡片显示序列（v0.6.0 首页卡片可编辑；未配置时经旧逻辑推导） */
    val cards: List<String> = HomeCardsConfig().enabledCards,
    /** 数据区 hero 显示的内容项 id（卡片内容自定义，[HomeCardContents]） */
    val dataContent: String = HomeCardContents.DATA_OT_HOURS,
    /** 快捷入口卡显示的入口项（多选，顺序即显示顺序；[HomeCardContents]） */
    val entries: List<String> = HomeCardContents.defaultsOf(HomeCardsConfig.ENTRIES),
    /** 本月实发（分，**实时预览**：引擎行走当前考勤/薪资实时值、手改行保留，见 domain/PayMonthSync.kt 的 livePreviewSheet）；
     *  null = 无可显示金额（单据与引擎皆空）→ 数据区选「实发工资」时显示 "-" */
    val netPayCents: Long? = null,
    // ---- 工地记工（12 文档 F-S6）----
    val siteLoading: Boolean = false,
    val siteProjectName: String = "",
    /** 本月工数合计 ×1000 */
    val siteTotalWorksMilli: Long = 0,
    val siteOtMinutes: Int = 0,
    val siteWorkPayCents: Long = 0,
    val siteAdvanceCents: Long = 0,
    val sitePendingCents: Long = 0,
    val salary: SalaryConfig = SalaryConfig(),
    // ---- 综合工时副行（10 文档 F-Z5）：超时 X h · 标准 Y h ----
    val overtimeMinutes: Int = 0,
    val periodStandardMinutes: Int = 0,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    recordRepo: RecordRepository,
    private val settings: SettingsDataSource,
    private val holidayRepo: HolidayRepository,
    engine: com.mdot.app.core.sync.SyncEngine,
    dataRevision: com.mdot.app.core.repository.DataRevision,
    private val siteRepo: SiteRepository,
    val recordSheet: com.mdot.app.feature.record.RecordSheetController,
) : ViewModel() {

    private val today: LocalDate = LocalDate.now()

    /**
     * 本月记月上下文（spec 003）：展示的月份 + 单据自带区间 + 单据。
     *
     * 展示月份在周期口径下取「含今天那一期的起始月」（[CycleCalculator.cycleStartMonth]），
     * 与日历页 `clampDisplayMonth` 同一口径；自然月就是今天所在月。
     */
    private data class MonthCtx(
        val month: YearMonth,
        val range: CycleCalculator.Period,
        val sheet: PayMonthSheet?,
    )

    private val monthCtx: Flow<MonthCtx> =
        settings.cycleAnchorDayFlow.flatMapLatest { anchor ->
            settings.payMonthCycleViewFlow.flatMapLatest { byCycle ->
                val displayMonth = displayMonthOf(today, anchor, byCycle)
                val derived = CycleCalculator.calendarRange(displayMonth, anchor, byCycle)
                settings.payMonthFlow(displayMonth.toString()).map { sheet ->
                    val range = sheet?.periodOr(derived) ?: derived
                    MonthCtx(displayMonth, range, sheet)
                }
            }
        }

    val uiState: StateFlow<HomeUiState> = combine(
        settings.cycleAnchorDayFlow.flatMapLatest { anchor ->
            val period = CycleCalculator.periodContaining(today, anchor)
            recordRepo.observeRange(period.from, period.to).map { period to it }
        },
        monthCtx.flatMapLatest { ctx ->
            recordRepo.observeRange(ctx.range.from, ctx.range.to).map { ctx to it }
        },
        settings.salaryFlow,
        settings.workdaysFlow,
        combine(
            engine.status,
            combine(
                settings.bottomBarFlow,
                recordRepo.observeCompBalance(),
                settings.homeCardsFlow,
                // 记月单据（数据区可选「实发工资」时用；硬规则 12：只取 domain getter，UI 不另算）
                // 当年已存盘记月（个税累计口径用；按税月归集，见 domain/PayMonthSync.kt 的 taxContextFor）
                settings.allPayMonthsFlow,
            ) { bar, bal, homeCards, yearMonths ->
                HomeSettingsExtra(bar, bal, homeCards, yearMonths)
            },
            // 云端恢复导入等大规模替换后 bump → 强制本页全量重算
            dataRevision.version,
        ) { sync: com.mdot.app.core.sync.SyncStatus,
            extra2: HomeSettingsExtra,
            _: Int ->
            sync to extra2
        },
    ) { cycle, monthPair, salary, workdays, extra ->
        val (sync, extra0) = extra
        val (bar, compBalance, homeCards, yearMonths) = extra0
        val (period, cycleRecords) = cycle
        val (monthCtxNow, monthRecords) = monthPair
        val tierOf: (LocalDate) -> com.mdot.app.domain.model.RateTier =
            { date -> holidayRepo.tierFor(date, workdays) }
        val isComprehensive = salary.workSystem == com.mdot.app.domain.model.WorkSystem.COMPREHENSIVE
        // 综合工时：按「应出勤天数 × 8h」注入周期标准（手动覆盖在引擎内优先，10 文档 §4）
        fun autoStandard(from: LocalDate, to: LocalDate): Int? {
            if (!isComprehensive) return null
            val (holidays, makeups) = holidayRepo.holidaySetsInRange(from, to)
            return CycleCalculator.standardMinutesFor(from, to, workdays, holidays, makeups)
        }
        val cycleOut = PayrollCalculator.summarize(
            PayrollCalculator.Input(
                salary, cycleRecords.map { it.toCalcLite() }, tierOf = tierOf,
                standardMinutes = autoStandard(period.from, period.to),
            )
        )
        val todayOtMinutes = cycleRecords
            .filter { it.date == today && it.type == com.mdot.app.domain.model.RecordType.OT }
            .sumOf { it.durationMinutes }
        val monthOut = PayrollCalculator.summarize(
            PayrollCalculator.Input(
                salary, monthRecords.map { it.toCalcLite() }, tierOf = tierOf,
                standardMinutes = autoStandard(monthCtxNow.range.from, monthCtxNow.range.to),
            )
        )
        val showMoney = when (salary.mode) {
            com.mdot.app.domain.model.SalaryMode.BASE -> salary.hasBaseSalary
            com.mdot.app.domain.model.SalaryMode.MANUAL ->
                salary.hasBaseSalary || salary.manualRatesCents.values.any { it > 0 }
        }
        // 卡片序列 = 配置里的「完整顺序」去掉已隐藏项（v0.6.21 起单列表模型：
        // 开关只影响显隐、不影响顺序；旧配置由 HomeCardsConfig.migrated() 自动迁移）。
        // 不再有「底栏放了日历/统计就隐藏入口卡」的旧联动——默认顺序已由用户定死。
        // 数据区「实发工资」= 记月单的**实时预览**（硬规则 12，domain/PayMonthSync.kt 的 livePreviewSheet）：
        // 引擎算得出的行走**当前**考勤/薪资实时值（与记月页「同步本月考勤」同一套推导、只算不写盘），
        // 手改行保留手改值——首页随记随更新，不再等记月页手动同步（2026-09-28 用户要求）。
        // 工地制度无 PayrollCalculator 引擎值（记月页同样隐藏同步按钮），保持存盘单据原值。
        val isSite = salary.workSystem == com.mdot.app.domain.model.WorkSystem.SITE
        val sheetBase = monthCtxNow.sheet ?: PayMonthSheet.default()
        // 记账区间（spec 003）：单据自带区间优先，否则按当前口径推导——与记月页同一个函数
        val monthPeriod = monthCtxNow.range
        // 天数计数与记月页**同一处推导**（domain/PayMonthDaily.counts）：各写一套必然漂移，
        // 首页 hero 的实发就会与记月页汇总卡对不上账
        val monthDayCounts = run {
            val (holidays, makeups) = holidayRepo.holidaySetsInRange(monthPeriod.from, monthPeriod.to)
            com.mdot.app.domain.PayMonthDaily.counts(
                from = monthPeriod.from,
                to = monthPeriod.to,
                workdays = workdays,
                holidays = holidays,
                makeupDays = makeups,
                recordDates = monthRecords
                    .filter { it.type == com.mdot.app.domain.model.RecordType.OT }
                    .map { it.date },
                leaveMinutes = monthOut.leaveMinutes,
                nightRecordDates = com.mdot.app.domain.PayMonthDaily.nightDates(monthRecords),
            )
        }
        val liveSheet = if (isSite) sheetBase else livePreviewSheet(
            sheetBase,
            monthOut,
            fillBase = salary.includeBase,
            syncedAt = today.toString(),
            compCashCents = PayrollCalculator.compCashCents(salary, monthOut),
            compMinutes = PayrollCalculator.compFromOtMinutes(monthOut),
            insurance = InsuranceFill.of(salary),
            dayCounts = monthDayCounts,
            tax = com.mdot.app.domain.taxContextFor(
                taxMonthFor(monthCtxNow.month, monthCtxNow.sheet, monthCtxNow.range),
                yearMonths,
                salary,
            ),
        )
        val cards = homeCards.enabledCards
        HomeUiState(
            loading = false,
            period = period,
            // 综合工时大数字 = 本期总工时（普通 + 法定节假日）；其余制度 = 加班时长
            cycleOtMinutes = if (isComprehensive) cycleOut.otMinutes + cycleOut.holidayWorkMinutes
            else cycleOut.otMinutes,
            todayOtMinutes = todayOtMinutes,
            cycleOtPayCents = if (showMoney) cycleOut.otPayCents else null,
            monthOtPayCents = if (showMoney) monthOut.otPayCents else null,
            monthIncomeCents = if (showMoney) monthOut.incomeCents else null,
            compBalanceMinutes = compBalance,
            cards = cards,
            dataContent = homeCards.contentOf(HomeCardsConfig.DATA),
            entries = homeCards.contentList(HomeCardsConfig.ENTRIES),
            // 与记月页同口径：全 0 = 未填（不当 ¥0.00 显示，会误导）——实时预览后仍守这条
            netPayCents = liveSheet.takeIf { it.netCents != 0L || it.incomeCents != 0L }?.netCents,
            backupConfigured = sync.configured,
            backupConflict = sync.conflict,
            lastBackupAt = sync.lastBackupAt,
            salary = salary,
            overtimeMinutes = cycleOut.overtimeMinutes,
            periodStandardMinutes = cycleOut.periodStandardMinutes,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    /** 每日统计首页数据（本月自然月；工地制度=工地台账，其他制度=当前制度每日加班时长，随制度切换） */
    val siteState: StateFlow<SiteHomeUi> = settings.salaryFlow
        .flatMapLatest { salary ->
            if (salary.workSystem != com.mdot.app.domain.model.WorkSystem.SITE) {
                // 非工地制度：每日时长卡显示当前制度每日加班时长（daily_record）
                val month = CycleCalculator.naturalMonth(today.toYearMonth())
                // 热点图固定六个月窗口（本月月初向前推五个月的月初 → 今天），与统计页同窗口
                val heatFrom = today.withDayOfMonth(1).minusMonths(5)
                combine(
                    recordRepo.observeRange(month.from, month.to),
                    recordRepo.observeRange(heatFrom, today),
                ) { records, heatRecs ->
                    val daily = records.filter { it.type == com.mdot.app.domain.model.RecordType.OT }
                        .groupBy { it.date }
                        .map { (d, list) ->
                            HomeDayPoint(
                                date = d,
                                worksMilli = 0L,
                                otMinutes = list.sumOf { it.durationMinutes },
                                payCents = 0L,
                            )
                        }.sortedBy { it.date }
                    val heat = heatRecs.filter { it.type == com.mdot.app.domain.model.RecordType.OT }
                        .groupBy { it.date }
                        .mapValues { (_, list) -> list.sumOf { it.durationMinutes }.toFloat() }
                    SiteHomeUi(
                        otMinutes = daily.sumOf { it.otMinutes },
                        daily = daily,
                        heatValues = heat,
                    )
                }
            } else {
                kotlinx.coroutines.flow.flow {
                    val pid = siteRepo.currentProjectId()
                    val name = siteRepo.getProject(pid)?.name.orEmpty()
                    val project = siteRepo.getProject(pid)
                    // 口径 =「本期待结」（21 文档 B1/Q3 拍板）：上次结算次日 → 今天，与结算页摘要同源。
                    // 热点图窗口 = 固定六个月（21 文档 B3 修订：恢复月窗，工地/非工地同款）。结算/撤销结算 → 区间滚动
                    siteRepo.observeSettlements(pid).flatMapLatest {
                        val (rFrom, rTo) = siteRepo.unsettledRange(pid)
                        val heatFrom = today.withDayOfMonth(1).minusMonths(5)
                        val heatTo = today
                        // 待结余额扣减未结清的部分结算（本次结算金额）
                        val partial = siteRepo.partialSettledTotal(pid)
                        combine(
                            siteRepo.observeAttendance(pid, rFrom, rTo),
                            siteRepo.observePieceWorks(pid, rFrom, rTo),
                            siteRepo.observeAdvances(pid, rFrom, rTo),
                            siteRepo.observeAttendance(pid, heatFrom, heatTo),
                        ) { atts, pieces, advs, heatAtts ->
                            val out = SitePayCalculator.summarize(
                                SitePayCalculator.Input(
                                    attendance = atts,
                                    pieceWorks = pieces,
                                    advances = advs,
                                )
                            )
                            val todayRows = atts.filter { LocalDate.parse(it.date) == LocalDate.now() }
                            SiteHomeUi(
                                projectId = pid,
                                projectName = name,
                                rangeFrom = rFrom,
                                rangeTo = rTo,
                                totalWorksMilli = out.totalWorksMilli,
                                otMinutes = out.otMinutes,
                                workPayCents = out.receivableCents,
                                advanceCents = out.advanceTotalCents,
                                pendingCents = out.pendingCents - partial,
                                siteBaseMinutes = project?.baseMinutes ?: 480,
                                todayWorksMilli = todayRows.sumOf { it.workMinutes * 1000L / it.baseMinutes.coerceAtLeast(1) },
                                todayOtMinutes = todayRows.sumOf { it.otMinutes },
                                daily = atts.map { a ->
                                    HomeDayPoint(
                                        date = LocalDate.parse(a.date),
                                        worksMilli = a.workMinutes * 1000L / a.baseMinutes.coerceAtLeast(1),
                                        otMinutes = a.otMinutes,
                                        payCents = a.workPayCents + a.otPayCents,
                                    )
                                }.sortedBy { it.date },
                                heatValues = heatAtts.filter { it.workMinutes > 0 }
                                    .groupBy { LocalDate.parse(it.date) }
                                    .mapValues { (_, list) ->
                                        list.sumOf { it.workMinutes * 1000L / it.baseMinutes.coerceAtLeast(1) } / 1000f
                                    },
                            )
                        }
                    }.collect { emit(it) }
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SiteHomeUi())
}

/** 首页记月展示的月份（spec 003）：自然月口径 = 今天所在月；周期口径 = 含今天那一期的**起始月** */
internal fun displayMonthOf(today: LocalDate, anchorDay: Int, byCycle: Boolean): YearMonth =
    if (byCycle) CycleCalculator.cycleStartMonth(today, anchorDay) else YearMonth.from(today)

/** 首页设置态合集（bottomBar / 调休余额 / 首页卡片配置 / 全部记月单据）；单独成类以免 combine 层级越嵌越深 */
private data class HomeSettingsExtra(
    val bar: BottomBarConfig,
    val compBalance: Int,
    val homeCards: HomeCardsConfig,
    /** 全部存盘记月单据（键 `yyyy-MM`；个税按税月归集用，见 domain/PayMonthSync.kt 的 taxContextFor） */
    val yearMonths: Map<String, com.mdot.app.domain.model.PayMonthSheet> = emptyMap(),
)

/** 工地记工首页数据（12 文档 F-S6；独立通道，SiteHomeUi 空实例=非 SITE 制度） */
data class SiteHomeUi(
    val projectId: Long = 0,
    val projectName: String = "",
    /** 本期待结区间（21 文档 B1）：上次结算次日 → 今天；待结卡/数据区显示口径用 */
    val rangeFrom: LocalDate? = null,
    val rangeTo: LocalDate? = null,
    val totalWorksMilli: Long = 0,
    val otMinutes: Int = 0,
    val workPayCents: Long = 0,
    val advanceCents: Long = 0,
    val pendingCents: Long = 0,
    /** 当前项目上班基准分钟（HOUR 显示折算用） */
    val siteBaseMinutes: Int = 480,
    /** 每日工数点（每日时长卡/周柱状/月柱状卡用；工地=本期待结区间内，其他=本月） */
    val daily: List<HomeDayPoint> = emptyList(),
    /** 热点图强度（固定六个月窗口：本月月初向前六个月 → 今天；工地=工数，其他=加班分钟） */
    val heatValues: Map<java.time.LocalDate, Float> = emptyMap(),
    /** 今日（数据区今日胶囊用） */
    val todayWorksMilli: Long = 0,
    val todayOtMinutes: Int = 0,
)

/** 首页每日工数点（date → 工数milli/加班分/工钱分） */
data class HomeDayPoint(
    val date: LocalDate,
    val worksMilli: Long,
    val otMinutes: Int,
    val payCents: Long,
)

private fun LocalDate.toYearMonth(): java.time.YearMonth = java.time.YearMonth.from(this)
