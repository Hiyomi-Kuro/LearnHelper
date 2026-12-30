package com.kaori.learnhelper

import com.kaori.learnhelper.domain.FsrsCardState
import com.kaori.learnhelper.domain.FsrsRating
import com.kaori.learnhelper.domain.FsrsScheduler
import com.kaori.learnhelper.domain.FsrsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FsrsSchedulerTest {
    private val now = 1_800_000_000_000L

    @Test
    fun newCardAgainGoesToLearningAndSchedulesSoon() {
        val result = FsrsScheduler.review(FsrsCardState(), FsrsRating.AGAIN, now)
        assertEquals(FsrsState.LEARNING, result.state.state)
        assertEquals(1, result.state.reps)
        assertEquals(0f, result.intervalDays, 0.001f)
        assertTrue(result.state.dueAt > now)
        assertTrue(result.state.dueAt <= now + 10 * 60_000L)
        assertEquals(FsrsScheduler.defaultWeights[0], result.state.stability, 0.0001f)
    }

    @Test
    fun newCardGoodSchedulesLongerThanHard() {
        val hard = FsrsScheduler.review(FsrsCardState(), FsrsRating.HARD, now)
        val good = FsrsScheduler.review(FsrsCardState(), FsrsRating.GOOD, now)
        val easy = FsrsScheduler.review(FsrsCardState(), FsrsRating.EASY, now)
        assertEquals(FsrsState.REVIEW, good.state.state)
        assertEquals(FsrsState.REVIEW, easy.state.state)
        assertTrue(good.state.stability > hard.state.stability)
        assertTrue(easy.state.stability > good.state.stability)
        assertTrue(easy.state.dueAt >= good.state.dueAt)
        assertTrue(good.state.difficulty in 1f..10f)
        assertTrue(easy.intervalDays > good.intervalDays)
    }

    @Test
    fun reviewGoodIncreasesStabilityAndInterval() {
        val first = FsrsScheduler.review(FsrsCardState(), FsrsRating.GOOD, now)
        val second = FsrsScheduler.review(first.state, FsrsRating.GOOD, now + 5 * 86_400_000L)
        assertTrue(second.state.stability > first.state.stability)
        assertTrue(second.intervalDays > first.intervalDays)
        assertEquals(2, second.state.reps)
        assertEquals(FsrsState.REVIEW, second.state.state)
    }

    @Test
    fun AgainOnReviewIncrementsLapsesAndRelearning() {
        val first = FsrsScheduler.review(FsrsCardState(), FsrsRating.GOOD, now)
        val lapse = FsrsScheduler.review(first.state, FsrsRating.AGAIN, now + 10 * 86_400_000L)
        assertEquals(1, lapse.state.lapses)
        assertEquals(FsrsState.RELEARNING, lapse.state.state)
        assertTrue(lapse.state.dueAt - (now + 10 * 86_400_000L) <= 10 * 60_000L)
    }

    @Test
    fun schedulerIsDeterministic() {
        val a = FsrsScheduler.review(FsrsCardState(), FsrsRating.EASY, now)
        val b = FsrsScheduler.review(FsrsCardState(), FsrsRating.EASY, now)
        assertEquals(a, b)
    }

    @Test
    fun forgettingCurveBoundariesAndMonotonicity() {
        assertEquals(1f, FsrsScheduler.forgettingCurve(0f, 5f), 0.0001f)
        val r1 = FsrsScheduler.forgettingCurve(2f, 10f)
        val r2 = FsrsScheduler.forgettingCurve(5f, 10f)
        val r3 = FsrsScheduler.forgettingCurve(20f, 10f)
        assertTrue(r1 > r2 && r2 > r3)
        assertTrue(r3 in 0f..1f)
        assertEquals(0f, FsrsScheduler.forgettingCurve(5f, 0f), 0.0001f)
    }

    @Test
    fun maximumIntervalIsRespected() {
        var state = FsrsCardState()
        var t = now
        repeat(30) {
            val r = FsrsScheduler.review(state, FsrsRating.EASY, t, maximumInterval = 30)
            state = r.state
            t = maxOf(t + 86_400_000L, state.dueAt)
            assertTrue(r.intervalDays <= 30.01f)
        }
    }

    @Test
    fun forecastUsesTimezoneCalendarDates() {
        val utc = ZoneId.of("UTC")
        val shanghai = ZoneId.of("Asia/Shanghai")
        // 2026-12-30 18:00 UTC = 2026-12-31 02:00 in Shanghai
        val due = java.time.LocalDate.of(2026, 12, 30).atTime(18, 0).atZone(utc).toInstant().toEpochMilli()
        val card = FsrsCardState(dueAt = due, reps = 1, state = FsrsState.REVIEW)
        val utcForecast = FsrsScheduler.forecast(listOf(card), due - 1000, 3, utc)
        val cnForecast = FsrsScheduler.forecast(listOf(card), due - 1000, 3, shanghai)
        assertTrue(utcForecast.any { it.first == LocalDate.of(2026, 12, 30) && it.second == 1 })
        assertTrue(cnForecast.any { it.first == LocalDate.of(2026, 12, 31) && it.second == 1 })
    }

    @Test
    fun forecastBucketsOverdueIntoToday() {
        val zone = ZoneId.of("UTC")
        val overdue = now - 5 * 86_400_000L
        val card = FsrsCardState(dueAt = overdue, reps = 2, state = FsrsState.REVIEW)
        val forecast = FsrsScheduler.forecast(listOf(card), now, 2, zone)
        assertEquals(1, forecast[0].second)
    }

    @Test
    fun masteryStatusTransitions() {
        assertEquals("new", FsrsScheduler.masteryStatus(null))
        assertEquals("learning", FsrsScheduler.masteryStatus(FsrsCardState(reps = 1, state = FsrsState.LEARNING)))
        assertEquals("relearning", FsrsScheduler.masteryStatus(FsrsCardState(reps = 2, state = FsrsState.RELEARNING)))
        assertEquals("review", FsrsScheduler.masteryStatus(FsrsCardState(reps = 2, state = FsrsState.REVIEW, stability = 5f)))
        assertEquals("mastered", FsrsScheduler.masteryStatus(FsrsCardState(reps = 4, state = FsrsState.REVIEW, stability = 30f)))
    }

    @Test
    fun intervalPreviewContainsAllRatingsAndEasyIsLargest() {
        val card = FsrsCardState()
        val preview = FsrsScheduler.intervalPreview(card, now)
        assertEquals(4, preview.size)
        assertTrue((preview[FsrsRating.EASY] ?: 0) >= (preview[FsrsRating.GOOD] ?: 0))
        assertTrue((preview[FsrsRating.GOOD] ?: 0) >= (preview[FsrsRating.HARD] ?: 0))
    }
}
