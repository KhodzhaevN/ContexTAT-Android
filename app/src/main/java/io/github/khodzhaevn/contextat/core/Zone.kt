package io.github.khodzhaevn.contextat.core

/** Область, откуда читаются субтитры, — в долях экрана: переживает смену телефона и разрешения. */
data class Zone(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun encode() = "$left,$top,$right,$bottom"
    fun px(w: Int, h: Int) = intArrayOf((left * w).toInt().coerceIn(0, w - 1), (top * h).toInt().coerceIn(0, h - 1), (right * w).toInt().coerceIn(1, w), (bottom * h).toInt().coerceIn(1, h))

    companion object {
        /** Выше этого область не растягивается: иначе перевод некуда поставить. */
        const val MAX_HEIGHT = 0.62f

        fun decode(s: String): Zone? = s.split(',').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 4 }?.let { Zone(it[0], it[1], it[2], it[3]) }
            ?.takeIf { it.right - it.left > 0.02f && it.bottom - it.top > 0.01f && it.left >= 0f && it.top >= 0f && it.right <= 1f && it.bottom <= 1f }

        /** Прямоугольник между двумя точками касания, в пределах экрана и не выше [MAX_HEIGHT]. */
        fun of(x0: Float, y0: Float, x1: Float, y1: Float): Zone {
            val l = minOf(x0, x1).coerceIn(0f, 1f); val r = maxOf(x0, x1).coerceIn(0f, 1f)
            var t = minOf(y0, y1).coerceIn(0f, 1f); var b = maxOf(y0, y1).coerceIn(0f, 1f)
            if (b - t > MAX_HEIGHT) if (y1 >= y0) b = t + MAX_HEIGHT else t = b - MAX_HEIGHT
            return Zone(l, t, r, b)
        }
    }
}

/**
 * Где стоит панель перевода. [edge] — край, который не двигается, когда меняется высота: у панели над областью это низ
 * ([up] — растёт вверх), у панели под областью — верх. Так длинная фраза никогда не наезжает на субтитры.
 */
data class Spot(val up: Boolean, val edge: Int) {
    /** Верх и высота панели. [beside] — панель сбоку от области и наехать на неё не может. */
    fun fit(screen: Int, zoneTop: Int, zoneBottom: Int, beside: Boolean, height: Int, gap: Int, pad: Int): Pair<Int, Int> {
        if (!beside) {
            // длинной фразе здесь не хватает места, а по другую сторону области — хватает
            val above = zoneTop - gap - pad; val below = screen - pad - zoneBottom - gap
            val here = if (up) above else below; val there = if (up) below else above
            if (here < height && there > here) return (if (up) Spot(false, zoneBottom + gap) else Spot(true, zoneTop - gap)).side(screen, zoneTop, zoneBottom, false, height, gap, pad)
        }
        return side(screen, zoneTop, zoneBottom, beside, height, gap, pad)
    }

    private fun side(screen: Int, zoneTop: Int, zoneBottom: Int, beside: Boolean, height: Int, gap: Int, pad: Int): Pair<Int, Int> {
        if (up) {
            val bottom = maxOf(edge, pad + height).coerceAtMost(if (beside) screen - pad else zoneTop - gap)
            val h = minOf(height, bottom - pad).coerceAtLeast(1)
            return bottom - h to h
        }
        val top = minOf(edge, screen - pad - height).coerceAtLeast(if (beside) pad else zoneBottom + gap)
        return top to minOf(height, screen - pad - top).coerceAtLeast(1)
    }

    companion object {
        /** Панель отпустили на высоте [top]. Накрыла область — отъезжает к ближнему свободному краю, иначе остаётся где есть. */
        fun drop(screen: Int, zoneTop: Int, zoneBottom: Int, beside: Boolean, top: Int, height: Int, gap: Int, pad: Int): Spot {
            val t = top.coerceIn(pad, maxOf(pad, screen - pad - height)); val b = t + height
            val up = t + b < zoneTop + zoneBottom
            if (beside || b <= zoneTop - gap || t >= zoneBottom + gap) return Spot(up, if (up) b else t)
            val above = zoneTop - gap - pad; val below = screen - pad - zoneBottom - gap
            val goUp = if (above >= height && below >= height) b - (zoneTop - gap) <= zoneBottom + gap - t else if (above >= height) true else if (below >= height) false else above >= below
            return if (goUp) Spot(true, zoneTop - gap) else Spot(false, zoneBottom + gap)
        }

        /** Первое место: вплотную к области, со стороны, где просторнее; субтитры внизу — панель над ними. */
        fun near(screen: Int, zoneTop: Int, zoneBottom: Int, height: Int, gap: Int, pad: Int): Spot {
            val above = zoneTop - gap - pad; val below = screen - pad - zoneBottom - gap
            val up = if (minOf(above, below) >= height) zoneTop + zoneBottom > screen else above >= below
            return if (up) Spot(true, zoneTop - gap) else Spot(false, zoneBottom + gap)
        }
    }
}
