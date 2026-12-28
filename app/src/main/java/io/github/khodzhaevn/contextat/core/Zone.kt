package io.github.khodzhaevn.contextat.core

/** Область субтитров и место панели — в долях экрана: переживают смену телефона и разрешения. */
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

        /** Где стоять панели: (верх, доступная высота). [edge] — край панели у области, который выбрал человек, или -1. */
        fun place(screen: Int, zoneTop: Int, zoneBottom: Int, height: Int, gap: Int, pad: Int, above: Boolean?, edge: Int = -1): Place {
            val up = zoneTop - gap - pad; val down = screen - pad - zoneBottom - gap
            // субтитры обычно внизу, тогда панель над ними; тесно — на другой стороне
            val wish = above ?: ((zoneTop + zoneBottom) / 2 > screen / 2)
            val need = minOf(height, maxOf(up, down))
            val a = if (wish) up >= need || up >= down else !(down >= need || down >= up)
            val room = if (a) up else down
            if (a) {
                val bottom = (if (edge >= 0 && above == true) edge else zoneTop - gap).coerceIn(minOf(pad + minOf(height, room), zoneTop - gap), zoneTop - gap)
                val h = minOf(height, bottom - pad).coerceAtLeast(1)
                return Place(true, bottom - h, h)
            }
            val first = zoneBottom + gap
            val h = minOf(height, room).coerceAtLeast(1)
            val top = (if (edge >= 0 && above == false) edge else first).coerceIn(first, maxOf(first, screen - pad - h))
            return Place(false, top, h)
        }
    }
    data class Place(val above: Boolean, val top: Int, val height: Int)
}
