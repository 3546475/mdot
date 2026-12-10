package com.mdot.app.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.mdot.app.domain.model.AppearanceConfig
import com.mdot.app.domain.model.BottomBarConfig
import com.mdot.app.domain.model.HomeCardsConfig
import com.mdot.app.domain.model.PayMonthCustomPresets
import com.mdot.app.domain.model.PayMonthSheet
import com.mdot.app.domain.model.PayMonthTemplates
import com.mdot.app.domain.model.SalaryConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Preferences DataStore 封装（08 文档 §4 键清单）。
 * 结构化对象用 kotlinx.serialization 存 JSON 字符串。
 */
@Singleton
class SettingsDataSource @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private inline fun <reified T> decode(text: String?, default: T): T =
        if (text == null) default else runCatching { json.decodeFromString<T>(text) }.getOrDefault(default)

    // ---- 工资 ----
    val salaryFlow: Flow<SalaryConfig> = dataStore.data.map { decode(it[SALARY], SalaryConfig()) }

    suspend fun setSalary(config: SalaryConfig) = dataStore.edit { it[SALARY] = json.encodeToString(config) }

    // ---- 记月（月度工资单，按月键存 JSON；键形如 paymonth_2026-09）。
    //      解码显式用非空 T——此处若走 decode(text, null) 的可空推断，设备端会解出非 Sheet 对象回落默认。
    //      读取侧统一 `withBuiltinRows()`：补上老单子缺的出厂固定行（如「全勤奖」），
    //      记月页 / 导出 / 个税页三个读取点自动一致 ----
    fun payMonthFlow(monthKey: String): Flow<PayMonthSheet?> =
        dataStore.data.map { prefs -> decodeSheet(prefs[stringPreferencesKey("paymonth_$monthKey")]) }

    /** 统一解码入口：缺省 / 解密失败 / 解析失败 ⇒ null，再由调用方决定底稿 */
    private fun decodeSheet(text: String?): PayMonthSheet? =
        text?.let { runCatching { json.decodeFromString<PayMonthSheet>(it) }.getOrNull() }?.withBuiltinRows()

    /**
     * 记月记账口径（spec 003-记月记账口径）：**false = 自然月（出厂默认）**，true = 按考勤周期。
     *
     * 与日历页的 [calendarCycleViewFlow] **分开**：月历怎么展示、记月怎么记账是两件事。
     * 键名不带 `paymonth_` 前缀：`replaceAllPayMonths` 会扫掉所有 `paymonth_*` 键（备份语义），
     * 口径开关不属于单据数据，不该被恢复流程抹掉。
     */
    val payMonthCycleViewFlow: Flow<Boolean> = dataStore.data.map { it[PAY_MONTH_CYCLE_VIEW] ?: false }

    suspend fun setPayMonthCycleView(value: Boolean) =
        dataStore.edit { it[PAY_MONTH_CYCLE_VIEW] = value }

    private val PAY_MONTH_CYCLE_VIEW = booleanPreferencesKey("pay_month_cycle_view")
    private val PAY_MONTH_COLLAPSED = stringSetPreferencesKey("paymonth_collapsed")

    /** 行模板键（v0.7.8.4） */
    private val PAY_MONTH_TEMPLATES = stringPreferencesKey("paymonth_templates")
    private val PAY_MONTH_CUSTOM_PRESETS = stringPreferencesKey("paymonth_custom_presets")

    suspend fun setPayMonth(monthKey: String, sheet: PayMonthSheet) =
        dataStore.edit { it[stringPreferencesKey("paymonth_$monthKey")] = json.encodeToString(sheet) }

    /**
     * 记月分组折叠状态（跨会话记住；元素 = PayGroup.name）。开关只影响显隐，与数据无关。
     * **null = 从未设置过**（区别于「用户把四个都展开了」= 空集）——调用方据此给默认值
     * （v0.7.4 起：四个分组**默认全折叠**，用户反馈展开四张卡太占屏）。
     */
    val payMonthCollapsedFlow: Flow<Set<String>?> =
        dataStore.data.map { prefs ->
            if (prefs.contains(PAY_MONTH_COLLAPSED)) prefs[PAY_MONTH_COLLAPSED].orEmpty() else null
        }

    suspend fun setPayMonthCollapsed(groups: Set<String>) =
        dataStore.edit { it[PAY_MONTH_COLLAPSED] = groups }

    /**
     * **行模板**（v0.7.8.4）：用户新增的补贴/扣款行及其**按日计算配置**（日单价、天数口径、是否扣请假）。
     *
     * 为什么需要：工资单按月存，新月份底稿只有出厂行，用户自己加的行**下个月就没了**
     * （2026-10-08 用户问"这个月添加的非默认项目下个月还会有吗"）。
     * 模板**只记行与配置、不记金额** —— 单价跨月继承，金额每月按当月数据重算。
     *
     * 用途见 [com.mdot.app.domain.model.withTemplateRows]：只在某月**尚无存盘单据**时套一次，
     * 不放读取侧（否则删掉的行会被复活）。
     */
    val payMonthTemplatesFlow: Flow<PayMonthTemplates> =
        dataStore.data.map { prefs ->
            prefs[PAY_MONTH_TEMPLATES]?.let { text ->
                runCatching { json.decodeFromString<PayMonthTemplates>(text) }.getOrNull()
            } ?: PayMonthTemplates()
        }

    suspend fun setPayMonthTemplates(templates: PayMonthTemplates) =
        dataStore.edit { it[PAY_MONTH_TEMPLATES] = json.encodeToString(templates) }

    /** 用户自建的**添加预设**（按分组；与单据/模板无关，只管弹窗里的候选清单） */
    val payMonthCustomPresetsFlow: Flow<PayMonthCustomPresets> =
        dataStore.data.map { prefs ->
            prefs[PAY_MONTH_CUSTOM_PRESETS]?.let { text ->
                runCatching { json.decodeFromString<PayMonthCustomPresets>(text) }.getOrNull()
            } ?: PayMonthCustomPresets()
        }

    suspend fun setPayMonthCustomPresets(presets: PayMonthCustomPresets) =
        dataStore.edit { it[PAY_MONTH_CUSTOM_PRESETS] = json.encodeToString(presets) }

    /** 某年 12 个月的记月单据（只回已写入的月份；键 = 月份 1–12）。个税页按年累计用 */
    fun payMonthsFlow(year: Int): Flow<Map<Int, PayMonthSheet>> = dataStore.data.map { prefs ->
        buildMap {
            for (m in 1..12) {
                decodeSheet(prefs[stringPreferencesKey("paymonth_$year-${m.toString().padStart(2, '0')}")])
                    ?.let { put(m, it) }
            }
        }
    }

    /**
     * 全部月份的记月单据（键 = `yyyy-MM`），备份导出用。
     *
     * 记月工资单是用户**手工维护**的数据（记月页逐行填的），2026-10-08 补进备份前
     * 换手机/恢复后会整份丢失。键名与 [payMonthFlow] 的写入侧一致，故可直接回灌。
     */
    suspend fun allPayMonths(): Map<String, PayMonthSheet> {
        val prefs = dataStore.data.first()
        return buildMap {
            for ((k, v) in prefs.asMap()) {
                if (k.name.startsWith("paymonth_") && k.name != PAY_MONTH_COLLAPSED.name &&
                    k.name != PAY_MONTH_TEMPLATES.name && v is String
                ) {
                    decodeSheet(v)?.let { put(k.name, it) }
                }
            }
        }
    }

    /** [allPayMonths] 的流版本：个税按税月归集要**跨年**取单（spec 003 §5），年度流不够用 */
    val allPayMonthsFlow: Flow<Map<String, PayMonthSheet>> = dataStore.data.map { prefs ->
        buildMap {
            for ((k, v) in prefs.asMap()) {
                if (k.name.startsWith("paymonth_") && k.name != PAY_MONTH_COLLAPSED.name &&
                    k.name != PAY_MONTH_TEMPLATES.name && k.name != PAY_MONTH_CUSTOM_PRESETS.name && v is String
                ) {
                    decodeSheet(v)?.let { put(k.name, it) }
                }
            }
        }
    }

    /**
     * 用 [sheets] **整体覆盖**本机记月单据（键 = `yyyy-MM`）。
     *
     * 整体覆盖而非合并：备份恢复的语义本来就是"回到备份那一刻的状态"，
     * 合并会让本机多出来的月份残留、恢复后数据新旧混杂（records 那边也是整库覆盖）。
     */
    suspend fun replaceAllPayMonths(sheets: Map<String, PayMonthSheet>) {
        dataStore.edit { prefs ->
            val stale = prefs.asMap().keys
                .map { it.name }
                .filter { it.startsWith("paymonth_") && it != PAY_MONTH_COLLAPSED.name && it != PAY_MONTH_TEMPLATES.name }
            stale.forEach { prefs.remove(stringPreferencesKey(it)) }
            sheets.forEach { (monthKey, sheet) ->
                prefs[stringPreferencesKey(monthKey)] = json.encodeToString(sheet)
            }
        }
    }

    // ---- 考勤周期 ----
    // 起始日仅 1–29（30/31 已从 UI 移除）；存量值 30/31 读取时收敛到 29
    val cycleAnchorDayFlow: Flow<Int> =
        dataStore.data.map { (it[CYCLE_ANCHOR_DAY] ?: 1).coerceIn(1, 29) }

    suspend fun setCycleAnchorDay(day: Int) {
        require(day in 1..29)
        dataStore.edit { it[CYCLE_ANCHOR_DAY] = day }
    }

    /**
     * 日历页月历展示方式：**false = 自然月（出厂默认）**，true = 按考勤周期
     * （起始日 26 时即「本月 26 日 → 下月 25 日」一期）。开关在「制度设定-周期」页，
     * 与 [cycleAnchorDayFlow] 同处一张卡下方 —— 读侧只有日历页（`CalendarViewModel`）。
     */
    val calendarCycleViewFlow: Flow<Boolean> =
        dataStore.data.map { it[CALENDAR_CYCLE_VIEW] ?: false }

    suspend fun setCalendarCycleView(value: Boolean) =
        dataStore.edit { it[CALENDAR_CYCLE_VIEW] = value }

    // ---- 工作日设定 ----
    val workdaysFlow: Flow<Set<DayOfWeek>> = dataStore.data.map { prefs ->
        val names = prefs[WORKDAYS]?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
            ?: DEFAULT_WORKDAYS
        names.mapNotNull { runCatching { DayOfWeek.valueOf(it) }.getOrNull() }.toSet()
    }

    suspend fun setWorkdays(days: Set<DayOfWeek>) =
        dataStore.edit { it[WORKDAYS] = json.encodeToString(days.map { it.name }.sorted()) }

    // ---- 外观 ----
    val appearanceFlow: Flow<AppearanceConfig> =
        dataStore.data.map { decode(it[APPEARANCE], AppearanceConfig()) }

    suspend fun setAppearance(config: AppearanceConfig) =
        dataStore.edit { it[APPEARANCE] = json.encodeToString(config) }

    // ---- 底栏 ----
    val bottomBarFlow: Flow<BottomBarConfig> =
        // migrated()：旧格式（只有 slots/cards 的配置）自动补齐成新格式（order + disabled）
        dataStore.data.map { decode(it[BOTTOM_BAR], BottomBarConfig()).migrated() }

    suspend fun setBottomBar(config: BottomBarConfig) =
        dataStore.edit { it[BOTTOM_BAR] = json.encodeToString(config) }

    // ---- 首页卡片（v0.6.0 首页卡片可编辑；cards=null=未配置走默认） ----
    val homeCardsFlow: Flow<HomeCardsConfig> =
        dataStore.data.map { decode(it[HOME_CARDS], HomeCardsConfig()).migrated() }

    suspend fun setHomeCards(config: HomeCardsConfig) =
        dataStore.edit { it[HOME_CARDS] = json.encodeToString(config) }

    // ---- 引导 ----
    val firstLaunchDoneFlow: Flow<Boolean> = dataStore.data.map { it[FIRST_LAUNCH_DONE] ?: false }

    suspend fun setFirstLaunchDone() = dataStore.edit { it[FIRST_LAUNCH_DONE] = true }

    // ---- 数据源 URL ----
    val updateUrlFlow: Flow<String> = dataStore.data.map { it[UPDATE_URL] ?: DEFAULT_UPDATE_URL }
    val holidayUrlFlow: Flow<String> = dataStore.data.map { it[HOLIDAY_URL] ?: DEFAULT_HOLIDAY_URL }

    suspend fun setUpdateUrl(url: String) = dataStore.edit { it[UPDATE_URL] = url }
    suspend fun setHolidayUrl(url: String) = dataStore.edit { it[HOLIDAY_URL] = url }

    // ---- 更新与数据源：URL 多选一列表（JSON 数组存储；空 = 未配置，UI 以单值兜底） ----
    val updateUrlsFlow: Flow<List<String>> = dataStore.data.map { decode(it[UPDATE_URLS], emptyList()) }
    val holidayUrlsFlow: Flow<List<String>> = dataStore.data.map { decode(it[HOLIDAY_URLS], emptyList()) }
    suspend fun setUpdateUrls(urls: List<String>) =
        dataStore.edit { it[UPDATE_URLS] = json.encodeToString(urls.filter { u -> u.isNotBlank() }) }
    suspend fun setHolidayUrls(urls: List<String>) =
        dataStore.edit { it[HOLIDAY_URLS] = json.encodeToString(urls.filter { u -> u.isNotBlank() }) }

    /** 节假日库最近一次成功拉取时间（毫秒；自动刷新节流用，失败按 1 天短节流回退） */
    val holidayLastFetchAtFlow: Flow<Long> = dataStore.data.map { it[HOLIDAY_LAST_FETCH_AT] ?: 0L }

    suspend fun setHolidayLastFetchAt(ts: Long) = dataStore.edit { it[HOLIDAY_LAST_FETCH_AT] = ts }

    val lastUpdateCheckAtFlow: Flow<Long> = dataStore.data.map { it[LAST_UPDATE_CHECK_AT] ?: 0 }
    suspend fun setLastUpdateCheckAt(at: Long) = dataStore.edit { it[LAST_UPDATE_CHECK_AT] = at }

    // ---- 冷启动自动检查更新（v0.7.6）：已知「有新版本未更新」——
    // 关于页版本号红星与底部悬浮提示的数据源；检查到已是最新即清，更新后 code 赶上自动失效 ----
    val updateKnownCodeFlow: Flow<Int> = dataStore.data.map { it[UPDATE_KNOWN_CODE] ?: 0 }
    val updateKnownNameFlow: Flow<String> = dataStore.data.map { it[UPDATE_KNOWN_NAME] ?: "" }

    suspend fun setUpdateKnown(code: Int, name: String) = dataStore.edit {
        it[UPDATE_KNOWN_CODE] = code
        it[UPDATE_KNOWN_NAME] = name
    }

    suspend fun clearUpdateKnown() = dataStore.edit {
        it.remove(UPDATE_KNOWN_CODE)
        it.remove(UPDATE_KNOWN_NAME)
    }

    // ---- 更新日志（CHANGELOG.md，只从线上拉）----
    /** 上次拉到的更新日志**原文**（Markdown）；网络失败时的兜底 */
    val changelogCacheFlow: Flow<String> = dataStore.data.map { it[CHANGELOG_CACHE] ?: "" }

    /** 更新日志缓存的拉取时间（毫秒）；用于「缓存够新就别再打网络」 */
    val changelogCacheAtFlow: Flow<Long> = dataStore.data.map { it[CHANGELOG_CACHE_AT] ?: 0L }

    suspend fun setChangelogCache(markdown: String, at: Long) = dataStore.edit {
        it[CHANGELOG_CACHE] = markdown
        it[CHANGELOG_CACHE_AT] = at
    }

    /** 已展示过「本次更新」引导的版本号；版本号变大 ⇒ 又升过级 ⇒ 再展示一次 */
    val lastShownChangelogVersionCodeFlow: Flow<Int> =
        dataStore.data.map { it[LAST_SHOWN_CHANGELOG_CODE] ?: 0 }

    suspend fun setLastShownChangelogVersionCode(code: Int) = dataStore.edit {
        it[LAST_SHOWN_CHANGELOG_CODE] = code
    }

    // ---- 同步 ----
    val lastBackupAtFlow: Flow<Long> = dataStore.data.map { it[LAST_BACKUP_AT] ?: 0 }
    suspend fun setLastBackupAt(at: Long) = dataStore.edit { it[LAST_BACKUP_AT] = at }

    val autoBackupEnabledFlow: Flow<Boolean> = dataStore.data.map { it[AUTO_BACKUP_ENABLED] ?: true }
    suspend fun setAutoBackupEnabled(enabled: Boolean) =
        dataStore.edit { it[AUTO_BACKUP_ENABLED] = enabled }

    val lastLocalChangeAtFlow: Flow<Long> = dataStore.data.map { it[LAST_LOCAL_CHANGE_AT] ?: 0 }

    /** 任何业务写入后调用：本地脏标记 */
    suspend fun touch() = dataStore.edit { it[LAST_LOCAL_CHANGE_AT] = System.currentTimeMillis() }

    val lastSyncedRemoteCreatedAtFlow: Flow<String?> =
        dataStore.data.map { it[LAST_SYNCED_REMOTE_CREATED_AT] }

    suspend fun setLastSyncedRemoteCreatedAt(value: String?) =
        dataStore.edit { prefs ->
            if (value == null) prefs.remove(LAST_SYNCED_REMOTE_CREATED_AT)
            else prefs[LAST_SYNCED_REMOTE_CREATED_AT] = value
        }

    // ---- 同步小状态（ETag 等） ----
    val lastEtagFlow: Flow<String?> = dataStore.data.map { it[LAST_ETAG] }
    suspend fun setLastEtag(value: String?) = dataStore.edit { prefs ->
        if (value == null) prefs.remove(LAST_ETAG) else prefs[LAST_ETAG] = value
    }

    // ---- 我的页资料（昵称 / 自定义头像路径） ----
    val nicknameFlow: Flow<String> = dataStore.data.map { it[NICKNAME] ?: DEFAULT_NICKNAME }

    /**
     * 「我的」页个性签名（座右铭）。空 = 用出厂那句。
     * ⚠️ [DEFAULT_MOTTO] 必须与 `R.string.profile_motto` 一致（dataStore 层拿不到资源，故两边各写一份）。
     */
    val mottoFlow: Flow<String> = dataStore.data.map { it[MOTTO] ?: DEFAULT_MOTTO }

    suspend fun setMotto(v: String) =
        dataStore.edit { prefs -> prefs[MOTTO] = v.trim().take(MOTTO_MAX) }
    suspend fun setNickname(value: String) = dataStore.edit { prefs ->
        val v = value.trim()
        prefs[NICKNAME] = v.ifEmpty { DEFAULT_NICKNAME }
    }

    val avatarPathFlow: Flow<String?> = dataStore.data.map { it[AVATAR_PATH] }
    suspend fun setAvatarPath(value: String?) = dataStore.edit { prefs ->
        if (value == null) prefs.remove(AVATAR_PATH) else prefs[AVATAR_PATH] = value
    }

    // ---- 底栏仅图标模式（v0.6.21 起**出厂默认关闭**：与「More」其余三项一致，四个开关默认全关）----
    val bottomBarIconOnlyFlow: Flow<Boolean> = dataStore.data.map { it[BOTTOM_BAR_ICON_ONLY] ?: false }
    suspend fun setBottomBarIconOnly(value: Boolean) =
        dataStore.edit { it[BOTTOM_BAR_ICON_ONLY] = value }

    // ---- 底栏布局：记加班按钮置右（独立圆钮，始终无文字；默认居中） ----
    val bottomBarSideActionFlow: Flow<Boolean> = dataStore.data.map { it[BOTTOM_BAR_SIDE_ACTION] ?: false }
    suspend fun setBottomBarSideAction(value: Boolean) =
        dataStore.edit { it[BOTTOM_BAR_SIDE_ACTION] = value }

    // ---- 底栏固定长度（默认关闭 = 随槽位数自适应；开启后固定为 4 个槽位宽） ----
    val bottomBarFixedWidthFlow: Flow<Boolean> = dataStore.data.map { it[BOTTOM_BAR_FIXED_WIDTH] ?: false }
    suspend fun setBottomBarFixedWidth(value: Boolean) =
        dataStore.edit { it[BOTTOM_BAR_FIXED_WIDTH] = value }

    // ---- 底栏玻璃质感（v0.6.21 起**默认关闭**；2026-10-30 起两个开关**互相独立**）----
    // 毛玻璃 = **材质**（半透明 + 模糊身后内容；API<31 回退仅半透明）
    // 液态玻璃 = **交互**（按压时放大该处底栏的液滴透镜；不动静止材质，RuntimeShader 需 API 33+）
    // 四象限：毛玻璃开+液态开=磨砂底栏+液滴；只开毛玻璃=磨砂底栏；只开液态=实色底栏+液滴；都关=实色底栏。
    // ⚠️ 两者不是同级选项，别再做成互斥（否则「实色底栏 + 液滴交互」这个组合永远选不到）
    val bottomBarFrostedFlow: Flow<Boolean> = dataStore.data.map { it[BOTTOM_BAR_FROSTED] ?: false }
    suspend fun setBottomBarFrosted(value: Boolean) = dataStore.edit { it[BOTTOM_BAR_FROSTED] = value }

    val bottomBarLiquidGlassFlow: Flow<Boolean> = dataStore.data.map { it[BOTTOM_BAR_LIQUID_GLASS] ?: false }
    suspend fun setBottomBarLiquidGlass(value: Boolean) = dataStore.edit { it[BOTTOM_BAR_LIQUID_GLASS] = value }

    // ---- SQLCipher raw key 迁移标记（旧库完成一次 byte[]→raw key 的 rekey 后置 true；
    //       新装/空库直接置 true）。未置 true 时按 byte[]（PBKDF2）打开，可正常打开旧库。 ----
    val dbFastKdfFlow: Flow<Boolean> = dataStore.data.map { it[DB_FAST_KDF] ?: false }
    suspend fun setDbFastKdf(value: Boolean) = dataStore.edit { it[DB_FAST_KDF] = value }

    // ---- 内部 ----
    companion object {
        val DEFAULT_WORKDAYS = listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY")
        /** App 默认更新源 = CNB raw（国内可达性优先；GitHub Pages 作备用候选） */
        const val DEFAULT_UPDATE_URL =
            "https://cnb.cool/nulxiel/mdot/-/git/raw/main/update.json"
        /** 节假日库默认同走 CNB raw，GitHub Pages 作备用候选 */
        const val DEFAULT_HOLIDAY_URL =
            "https://cnb.cool/nulxiel/mdot/-/git/raw/main/holidays.json"

        /** 出厂内置候选源（更新 JSON / 节假日 JSON 各两条：CNB raw 默认 + GitHub Pages 备用，多选一切换用；
         *  两条必须不同——UrlPicker 按 url==selected 点亮，重复条目会同时高亮） */
        val DEFAULT_UPDATE_URLS = listOf(
            DEFAULT_UPDATE_URL,
            "https://3546475.github.io/mdot/update.json",
        )
        val DEFAULT_HOLIDAY_URLS = listOf(
            DEFAULT_HOLIDAY_URL,
            "https://3546475.github.io/mdot/holidays.json",
        )

        /**
         * 更新日志（CHANGELOG.md）默认源：**与更新 JSON 同目录**（CNB raw 优先，GitHub Pages 备用）。
         * 两处线上内容一致（同一份文件发布到两个地方），第一个能解析出内容就用它。
         */
        val DEFAULT_CHANGELOG_URLS = listOf(
            "https://cnb.cool/nulxiel/mdot/-/git/raw/main/CHANGELOG.md",
            "https://3546475.github.io/mdot/CHANGELOG.md",
        )

        private val SALARY = stringPreferencesKey("salary_config")
        private val CYCLE_ANCHOR_DAY = intPreferencesKey("cycle_anchor_day")
        private val CALENDAR_CYCLE_VIEW = booleanPreferencesKey("calendar_cycle_view")
        private val WORKDAYS = stringPreferencesKey("workdays")
        private val APPEARANCE = stringPreferencesKey("appearance")
        private val BOTTOM_BAR = stringPreferencesKey("bottom_bar_slots")
        private val HOME_CARDS = stringPreferencesKey("home_cards")
        private val FIRST_LAUNCH_DONE = booleanPreferencesKey("first_launch_done")
        private val UPDATE_URL = stringPreferencesKey("update_url")
        private val HOLIDAY_URL = stringPreferencesKey("holiday_url")
        private val UPDATE_URLS = stringPreferencesKey("update_urls")
        private val HOLIDAY_URLS = stringPreferencesKey("holiday_urls")
        private val HOLIDAY_LAST_FETCH_AT = longPreferencesKey("holiday_last_fetch_at")
        private val LAST_UPDATE_CHECK_AT = longPreferencesKey("last_update_check_at")
        private val UPDATE_KNOWN_CODE = intPreferencesKey("update_known_version_code")
        private val UPDATE_KNOWN_NAME = stringPreferencesKey("update_known_version_name")
        private val CHANGELOG_CACHE = stringPreferencesKey("changelog_cache")
        private val CHANGELOG_CACHE_AT = longPreferencesKey("changelog_cache_at")
        private val LAST_SHOWN_CHANGELOG_CODE = intPreferencesKey("last_shown_changelog_version_code")
        private val AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
        private val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        private val LAST_LOCAL_CHANGE_AT = longPreferencesKey("last_local_change_at")
        private val LAST_SYNCED_REMOTE_CREATED_AT = stringPreferencesKey("last_synced_remote_created_at")
        private val LAST_ETAG = stringPreferencesKey("last_etag")
        private val DB_FAST_KDF = booleanPreferencesKey("db_fast_kdf")
        private val NICKNAME = stringPreferencesKey("nickname")
        private val MOTTO = stringPreferencesKey("profile_motto")
        private val AVATAR_PATH = stringPreferencesKey("avatar_path")
        private val BOTTOM_BAR_ICON_ONLY = booleanPreferencesKey("bottom_bar_icon_only")
        private val BOTTOM_BAR_SIDE_ACTION = booleanPreferencesKey("bottom_bar_side_action")
        private val BOTTOM_BAR_FIXED_WIDTH = booleanPreferencesKey("bottom_bar_fixed_width")
        private val BOTTOM_BAR_FROSTED = booleanPreferencesKey("bottom_bar_frosted")
        private val BOTTOM_BAR_LIQUID_GLASS = booleanPreferencesKey("bottom_bar_liquid_glass")

        const val DEFAULT_NICKNAME = "即兴生长"

        /** 出厂个性签名（与 `R.string.profile_motto` 同文案）；字数上限 24，与昵称一致 */
        const val DEFAULT_MOTTO = "记录每一次努力，看见每一份成长"
        const val MOTTO_MAX = 24
    }
}
