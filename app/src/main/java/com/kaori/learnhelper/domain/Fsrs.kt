package com.kaori.learnhelper.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class FsrsRating(val value: Int, val label: String) {
    AGAIN(1, "忘记"),
    HARD(2, "困难"),
    GOOD(3, "良好"),
    EASY(4, "简单");

    companion object {
        fun fromValue(value: Int): FsrsRating = entries.firstOrNull { it.value == value } ?: GOOD
    }
}

data class FsrsCardState(
    val dueAt: Long = 0L,
    val stability: Float = 0f,
    val difficulty: Float = 0f,
    val elapsedDays: Float = 0f,
    val scheduledDays: Float = 0f,
    val reps: Int = 0,
    val lapses: Int = 0,
    val state: Int = FsrsState.NEW,
    val lastReviewAt: Long? = null,
    val lastRating: Int? = null
)

object FsrsState {
    const val NEW = 0
    const val LEARNING = 1
    const val REVIEW = 2
    const val RELEARNING = 3
}

data class FsrsReviewResult(
    val state: FsrsCardState,
    val intervalDays: Float,
    val retrievability: Float
)

/**
 * Deterministic local FSRS implementation (FSRS-5 formula set) without fuzz/randomness.
 *
 * Reference: https://github.com/open-spaced-repetition/free-spaced-repetition-scheduler
 * Default weights are the published FSRS-5 default parameters.
 */
object FsrsScheduler {
    private const val DAY_MS = 86_400_000L
    private const val MINUTE_MS = 60_000L
    private const val DECAY = -0.5f
    private const val FACTOR = 19f / 81f

    val defaultWeights = floatArrayOf(
        0.40255f, 1.18385f, 3.173f, 15.69105f, 7.1949f,
        0.5345f, 1.4604f, 0.0046f, 1.54575f, 0.1192f,
        1.01925f, 1.9395f, 0.11f, 0.29605f, 2.2698f,
        0.2315f, 2.9898f, 0.51655f, 0.6621f
    )

    fun forgettingCurve(elapsedDays: Float, stability: Float): Float {
        if (stability <= 0f) return 0f
        val t = max(0f, elapsedDays)
        return (1f + FACTOR * t / stability).pow(DECAY)
    }

    fun initialStability(rating: FsrsRating, weights: FloatArray = defaultWeights): Float =
        weights[rating.value - 1].coerceAtLeast(0.1f)

    fun initialDifficulty(rating: FsrsRating, weights: FloatArray = defaultWeights): Float {
        val raw = weights[4] - exp(weights[5] * (rating.value - 1)) + 1f
        return raw.coerceIn(1f, 10f)
    }

    private fun meanReversion(init: Float, current: Float, weights: FloatArray): Float =
        weights[7] * init + (1f - weights[7]) * current

    fun nextDifficulty(difficulty: Float, rating: FsrsRating, weights: FloatArray = defaultWeights): Float {
        val delta = -weights[6] * (rating.value - 3)
        val damped = difficulty + delta * ((10f - difficulty) / 9f)
        return meanReversion(weights[4], damped, weights).coerceIn(1f, 10f)
    }

    fun nextStability(
        difficulty: Float,
        stability: Float,
        retrievability: Float,
        rating: FsrsRating,
        weights: FloatArray = defaultWeights
    ): Float {
        if (rating == FsrsRating.AGAIN) {
            return (weights[11] *
                difficulty.pow(-weights[12]) *
                ((stability + 1f).pow(weights[13]) - 1f) *
                exp((1f - retrievability) * weights[14])).coerceAtLeast(0.1f)
        }
        val hardPenalty = if (rating == FsrsRating.HARD) weights[15] else 1f
        val easyBonus = if (rating == FsrsRating.EASY) weights[16] else 1f
        val s = max(stability, 0.1f)
        val growth = 1f + exp(weights[8]) *
            (11f - difficulty) *
            s.pow(-weights[9]) *
            (exp((1f - retrievability) * weights[10]) - 1f) *
            hardPenalty * easyBonus
        return max(0.1f, s * growth)
    }

    fun shortTermStability(stability: Float, rating: FsrsRating, weights: FloatArray = defaultWeights): Float =
        max(0.1f, stability * exp(weights[17] * (rating.value - 3 + weights[18])))

    fun nextIntervalDays(
        stability: Float,
        desiredRetention: Float = 0.9f,
        maximumInterval: Int = 36_500,
        weights: FloatArray = defaultWeights
    ): Float {
        if (stability <= 0f) return 0f
        val retention = desiredRetention.coerceIn(0.5f, 0.99f)
        val raw = (stability / FACTOR) * (retention.pow(1f / DECAY) - 1f)
        return raw.coerceIn(0f, maximumInterval.toFloat())
    }

    fun review(
        card: FsrsCardState,
        rating: FsrsRating,
        nowMs: Long,
        desiredRetention: Float = 0.9f,
        maximumInterval: Int = 36_500,
        weights: FloatArray = defaultWeights
    ): FsrsReviewResult {
        val last = card.lastReviewAt
        val elapsedDays = if (last == null) 0f else max(0f, (nowMs - last).toFloat() / DAY_MS)
        val sameDay = last != null && elapsedDays < 1f

        if (card.state == FsrsState.NEW || card.reps == 0) {
            val stability = initialStability(rating, weights)
            val difficulty = initialDifficulty(rating, weights)
            val interval = if (rating == FsrsRating.AGAIN || rating == FsrsRating.HARD) 0f
            else nextIntervalDays(stability, desiredRetention, maximumInterval, weights)
            val state = if (rating == FsrsRating.AGAIN || rating == FsrsRating.HARD) FsrsState.LEARNING
            else FsrsState.REVIEW
            val due = when {
                state == FsrsState.LEARNING -> nowMs + (if (rating == FsrsRating.AGAIN) 1 else 5) * MINUTE_MS
                interval < 1f -> nowMs + max(1, (interval * 1440).roundToInt()).toLong() * MINUTE_MS
                else -> nowMs + (interval * DAY_MS).toLong()
            }
            val next = card.copy(
                dueAt = due,
                stability = stability,
                difficulty = difficulty,
                elapsedDays = elapsedDays,
                scheduledDays = max(interval, if (state == FsrsState.LEARNING) 10f / 1440f else 1f),
                reps = card.reps + 1,
                state = state,
                lastReviewAt = nowMs,
                lastRating = rating.value
            )
            return FsrsReviewResult(next, interval, 1f)
        }

        val retrievability = forgettingCurve(elapsedDays, card.stability)
        val newDifficulty = nextDifficulty(card.difficulty, rating, weights)

        if (card.state == FsrsState.LEARNING || card.state == FsrsState.RELEARNING) {
            val stability = if (rating == FsrsRating.AGAIN) {
                max(0.1f, card.stability * 0.5f)
            } else {
                shortTermStability(card.stability, rating, weights)
            }
            val graduated = rating != FsrsRating.AGAIN && (card.reps % 2 == 0 || rating == FsrsRating.EASY)
            val interval = if (graduated) {
                nextIntervalDays(stability, desiredRetention, maximumInterval, weights)
            } else 0f
            val nextState = when {
                rating == FsrsRating.AGAIN -> FsrsState.RELEARNING
                graduated -> FsrsState.REVIEW
                else -> card.state
            }
            val due = when {
                nextState == FsrsState.LEARNING || nextState == FsrsState.RELEARNING ->
                    nowMs + (if (rating == FsrsRating.AGAIN) 1 else 10) * MINUTE_MS
                interval < 1f -> nowMs + (interval * DAY_MS).toLong()
                else -> nowMs + (interval * DAY_MS).toLong()
            }
            val next = card.copy(
                dueAt = due,
                stability = stability,
                difficulty = newDifficulty,
                elapsedDays = elapsedDays,
                scheduledDays = if (interval > 0f) interval else 10f / 1440f,
                reps = card.reps + 1,
                lapses = if (rating == FsrsRating.AGAIN) card.lapses + 1 else card.lapses,
                state = nextState,
                lastReviewAt = nowMs,
                lastRating = rating.value
            )
            return FsrsReviewResult(next, interval, retrievability)
        }

        val stability = if (sameDay) {
            if (rating == FsrsRating.AGAIN) {
                nextStability(newDifficulty, card.stability, 1f, rating, weights)
            } else {
                shortTermStability(card.stability, rating, weights)
            }
        } else {
            nextStability(newDifficulty, max(card.stability, 0.1f), retrievability, rating, weights)
        }
        val interval = when (rating) {
            FsrsRating.AGAIN -> 0f
            else -> nextIntervalDays(stability, desiredRetention, maximumInterval, weights)
        }
        val nextState = if (rating == FsrsRating.AGAIN) FsrsState.RELEARNING else FsrsState.REVIEW
        val due = when {
            nextState == FsrsState.RELEARNING -> nowMs + 5 * MINUTE_MS
            interval < 1f -> nowMs + DAY_MS
            else -> nowMs + (interval * DAY_MS).toLong()
        }
        val next = card.copy(
            dueAt = due,
            stability = stability,
            difficulty = newDifficulty,
            elapsedDays = elapsedDays,
            scheduledDays = if (interval > 0f) interval else 5f / 1440f,
            reps = card.reps + 1,
            lapses = if (rating == FsrsRating.AGAIN) card.lapses + 1 else card.lapses,
            state = nextState,
            lastReviewAt = nowMs,
            lastRating = rating.value
        )
        return FsrsReviewResult(next, interval, retrievability)
    }

    /** Forecast due counts for the next [days] days in the given timezone. */
    fun forecast(
        schedules: List<FsrsCardState>,
        nowMs: Long,
        days: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<Pair<LocalDate, Int>> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val buckets = HashMap<LocalDate, Int>()
        schedules.forEach { card ->
            if (card.reps <= 0) return@forEach
            val dueDate = Instant.ofEpochMilli(card.dueAt).atZone(zone).toLocalDate()
            val target = if (dueDate < today) today else dueDate
            val index = java.time.temporal.ChronoUnit.DAYS.between(today, target).toInt()
            if (index in 0 until days) buckets[target] = (buckets[target] ?: 0) + 1
        }
        return (0 until days).map { offset ->
            val date = today.plusDays(offset.toLong())
            date to (buckets[date] ?: 0)
        }
    }

    fun masteryStatus(card: FsrsCardState?): String {
        if (card == null || card.reps == 0) return "new"
        return when (card.state) {
            FsrsState.LEARNING -> "learning"
            FsrsState.RELEARNING -> "relearning"
            FsrsState.REVIEW -> if (card.stability >= 21f) "mastered" else "review"
            else -> "new"
        }
    }

    fun intervalPreview(card: FsrsCardState, nowMs: Long, desiredRetention: Float = 0.9f): Map<FsrsRating, Int> {
        return FsrsRating.entries.associateWith { rating ->
            val res = review(card, rating, nowMs, desiredRetention)
            max(0, floor(res.intervalDays + 0.5f).toInt())
        }
    }
}
