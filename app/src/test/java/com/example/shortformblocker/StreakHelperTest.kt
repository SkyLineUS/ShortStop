package com.example.shortformblocker

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class StreakHelperTest {
    private val today = LocalDate.of(2026, 12, 8)
    private val yesterday = today.minusDays(1)
    private val previous = StreakHelper.CompletedDays(2, 3, today.minusDays(2))

    @Test
    fun zeroUsageExtendsTheStreakButAnUnverifiedDayDoesNot() {
        assertEquals(previous, StreakHelper.countCompletedDays(previous, today, { null }, { 60L }))
        assertEquals(
            StreakHelper.CompletedDays(3, 3, yesterday),
            StreakHelper.countCompletedDays(previous, today, { 0L }, { 60L })
        )
    }

    @Test
    fun reachingTheLimitEndsTheStreakWithoutChangingTheLongest() {
        assertEquals(
            StreakHelper.CompletedDays(0, 3, yesterday),
            StreakHelper.countCompletedDays(previous, today, { 60L }, { 60L })
        )
    }
}
