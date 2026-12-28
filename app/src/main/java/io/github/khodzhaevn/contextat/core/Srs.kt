package io.github.khodzhaevn.contextat.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Прогресс слова в повторении. Время — секунды, интервал — дни: как в программе для ПК (srs.py). */
data class Progress(
    val state: String = "new", val step: Int = 0, val interval: Double = 0.0, val ease: Double = 2.5,
    val reps: Int = 0, val lapses: Int = 0, val due: Double = 0.0, val srs: Double = 0.0
)

/** Интервальные повторения с четырьмя кнопками. Те же правила, что на ПК: карточка общая. */
object Srs {
    const val AGAIN = 1; const val HARD = 2; const val GOOD = 3; const val EASY = 4
    val LABELS = mapOf(AGAIN to "Снова", HARD to "Трудно", GOOD to "Хорошо", EASY to "Легко")
    private const val DAY = 86400.0
    private val LEARN = doubleArrayOf(60.0, 600.0)
    private val RELEARN = doubleArrayOf(600.0)
    private const val MAX_INTERVAL = 365.0 * 3

    fun schedule(c: Progress, rating: Int, now: Double): Progress {
        val reps = c.reps + 1
        val state = c.state.ifEmpty { "new" }
        if (state != "review") {
            val again = state == "relearning"
            val steps = if (again) RELEARN else LEARN
            val stage = if (again) "relearning" else "learning"
            return when (rating) {
                AGAIN -> c.copy(state = stage, step = 0, due = now + steps[0], reps = reps)
                HARD -> c.copy(state = stage, reps = reps,
                    due = now + if (c.step == 0 && steps.size > 1) (steps[0] + steps[1]) / 2 else steps[min(c.step, steps.size - 1)])
                GOOD -> if (c.step + 1 < steps.size) c.copy(state = stage, step = c.step + 1, due = now + steps[c.step + 1], reps = reps)
                    else { val i = if (again) max(1.0, c.interval.orOne()) else 1.0
                        c.copy(state = "review", step = 0, interval = i, due = now + i * DAY, reps = reps) }
                else -> { val i = if (again) max(2.0, c.interval.orOne() * 1.5) else 4.0
                    c.copy(state = "review", step = 0, interval = i, due = now + i * DAY, reps = reps) }
            }
        }
        val i = max(c.interval.orOne(), 1.0)
        var ease = if (c.ease == 0.0) 2.5 else c.ease
        if (rating == AGAIN) return c.copy(state = "relearning", step = 0, ease = max(1.3, ease - 0.2), interval = max(1.0, i * 0.3),
            due = now + RELEARN[0], reps = reps, lapses = c.lapses + 1)
        val next = when (rating) {
            HARD -> { ease = max(1.3, ease - 0.15); max(i + 1, i * 1.2) }
            GOOD -> max(i + 1, i * ease)
            else -> { ease += 0.15; max(i + 2, i * ease * 1.3) }
        }.coerceAtMost(MAX_INTERVAL)
        return c.copy(state = "review", ease = ease, interval = next, due = now + next * DAY, reps = reps)
    }

    private fun Double.orOne() = if (this == 0.0) 1.0 else this

    fun human(seconds: Double): String = when {
        seconds < 60 -> "<1 мин"
        seconds < 3600 -> "${(seconds / 60).roundToInt()} мин"
        seconds < DAY -> "${(seconds / 3600).roundToInt()} ч"
        seconds < 30 * DAY -> "${(seconds / DAY).roundToInt()} д"
        seconds < 365 * DAY -> "${(seconds / DAY / 30).roundToInt()} мес"
        else -> String.format(java.util.Locale("ru"), "%.1f г", seconds / DAY / 365)
    }
}
