package com.mdot.app.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/**
 * 首页记月展示月份（spec 003）：口径切换只影响「看哪一期」，不写盘。
 *
 * 起点是「周期口径 + 起始日 26」这个最容易出错的情况：12/10 属于 11/26–12/25 那一期，
 * 展示月份必须是 **11 月**（该期的起始月），否则首页实发会与记月页 11 月单对不上。
 */
class HomeMonthCtxTest {

    @Test
    fun `自然月口径 取今天所在月`() {
        assertEquals(
            YearMonth.of(2026, 12),
            displayMonthOf(LocalDate.of(2026, 12, 10), anchorDay = 26, byCycle = false),
        )
    }

    @Test
    fun `周期口径 起始日26 且今天12月10日 落在11月那一期`() {
        assertEquals(
            YearMonth.of(2026, 11),
            displayMonthOf(LocalDate.of(2026, 12, 10), anchorDay = 26, byCycle = true),
        )
    }

    @Test
    fun `周期口径 起始日26 且今天12月26日 已进入12月那一期`() {
        assertEquals(
            YearMonth.of(2026, 12),
            displayMonthOf(LocalDate.of(2026, 12, 26), anchorDay = 26, byCycle = true),
        )
    }

    @Test
    fun `起始日1时两口径同值`() {
        val today = LocalDate.of(2026, 12, 10)
        assertEquals(
            displayMonthOf(today, anchorDay = 1, byCycle = false),
            displayMonthOf(today, anchorDay = 1, byCycle = true),
        )
    }

    @Test
    fun `短月回退 起始日31 且今天是2月`() {
        // 2 月没有 31 日：起始日回退到月末（2/28），2/28 属于 2 月那一期
        assertEquals(
            YearMonth.of(2026, 2),
            displayMonthOf(LocalDate.of(2026, 2, 28), anchorDay = 31, byCycle = true),
        )
    }
}
