package com.koodoreader.reader.shell

/**
 * 高亮间隔复习（借鉴 Vayana 的 spaced review）的纯调度逻辑。
 *
 * 每张卡片（一条笔记/高亮）有一个 [ReviewState]：所处阶段、下次到期时间、
 * 复习次数。三个评价：
 *  - [ReviewRating.SOON]（稍后再看）：阶段回退一级，10 分钟后再来；
 *  - [ReviewRating.GOT_IT]（记住了）：阶段 +1，按间隔表推迟；
 *  - [ReviewRating.KNOW_WELL]（很熟）：阶段 +2，按更长的间隔推迟。
 *
 * 从未复习过的卡片视为立即到期（新高亮自动进入复习队列）。
 */
enum class ReviewRating { SOON, GOT_IT, KNOW_WELL }

data class ReviewState(
    /** 0 起，越大越熟。 */
    val stage: Int = 0,
    /** 下次到期时间（epoch millis）。 */
    val dueMillis: Long = 0L,
    val reviews: Int = 0,
)

object ReviewScheduler {

    /** 阶段 n 的基础间隔（天）：1, 3, 7, 14, 30, 90, 180。 */
    val INTERVALS_DAYS = listOf(1L, 3L, 7L, 14L, 30L, 90L, 180L)

    private const val MINUTE_MS = 60_000L
    private const val DAY_MS = 24 * 60 * MINUTE_MS
    private const val SOON_DELAY_MS = 10 * MINUTE_MS

    /** 阶段 [stage] 对应的间隔毫秒（越界钳到两端）。 */
    fun intervalMillis(stage: Int): Long =
        INTERVALS_DAYS[stage.coerceIn(0, INTERVALS_DAYS.lastIndex)] * DAY_MS

    fun next(state: ReviewState, rating: ReviewRating, now: Long): ReviewState = when (rating) {
        ReviewRating.SOON -> state.copy(
            stage = (state.stage - 1).coerceAtLeast(0),
            dueMillis = now + SOON_DELAY_MS,
            reviews = state.reviews + 1,
        )
        ReviewRating.GOT_IT -> state.copy(
            stage = (state.stage + 1).coerceAtMost(INTERVALS_DAYS.size),
            dueMillis = now + intervalMillis(state.stage),
            reviews = state.reviews + 1,
        )
        ReviewRating.KNOW_WELL -> state.copy(
            stage = (state.stage + 2).coerceAtMost(INTERVALS_DAYS.size),
            dueMillis = now + intervalMillis(state.stage + 1),
            reviews = state.reviews + 1,
        )
    }

    /** 未复习过或已到期即视为“该复习了”。 */
    fun isDue(state: ReviewState?, now: Long): Boolean =
        state == null || state.dueMillis <= now

    /** 按输入顺序筛出到期的 key。 */
    fun dueKeys(keys: List<String>, states: Map<String, ReviewState>, now: Long): List<String> =
        keys.filter { isDue(states[it], now) }
}

/** 复习状态的存储编码：`stage|dueMillis|reviews`。 */
object ReviewCodec {
    fun encode(state: ReviewState): String =
        "${state.stage}|${state.dueMillis}|${state.reviews}"

    fun decode(raw: String?): ReviewState? {
        val parts = raw?.split('|') ?: return null
        if (parts.size != 3) return null
        val stage = parts[0].toIntOrNull() ?: return null
        val due = parts[1].toLongOrNull() ?: return null
        val reviews = parts[2].toIntOrNull() ?: return null
        return ReviewState(stage, due, reviews)
    }
}
