package com.markfx.scanner

/**
 * Диагностика повторяемости OCR ценовой шкалы.
 * Сравнивает набор распознанных цен, а не координаты: вертикальное смещение
 * шкалы при автопрокрутке графика не считается ошибкой. Диагностика никогда
 * не блокирует калибровку или сигналы.
 */
internal class PriceScaleStabilityTracker(private val windowSize: Int = 5) {
    private val history = ArrayDeque<List<Double>>()

    init { require(windowSize >= 2) }

    @Synchronized
    fun add(levels: List<PriceScaleReader.PriceLevel>) {
        val signature = PriceScaleReader.validatedLevels(levels)
            .map { it.price }.distinct().sortedDescending()
        if (signature.size < 2) return
        history.addLast(signature)
        while (history.size > windowSize) history.removeFirst()
    }

    @Synchronized
    fun reset() { history.clear() }

    @Synchronized
    fun diagnostic(): String {
        if (history.isEmpty()) return "ожидание повторных чтений"
        if (history.size < 2) return "есть 1 чтение; нужно ещё"
        val latest = history.last()
        val previous = history.elementAt(history.size - 2)
        val common = latest.count { it in previous }
        val denominator = minOf(latest.size, previous.size).coerceAtLeast(1)
        val overlap = common.toFloat() / denominator
        return if (overlap >= 0.75f) {
            "набор цен повторяется (${(overlap * 100).toInt()}% совпадения)"
        } else {
            "набор цен меняется между чтениями (${(overlap * 100).toInt()}% совпадения); возможна прокрутка шкалы или ошибка OCR"
        }
    }
}
