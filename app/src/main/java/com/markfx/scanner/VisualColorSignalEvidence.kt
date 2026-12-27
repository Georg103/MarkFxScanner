package com.markfx.scanner

/** Adds screen-color observation as soft evidence; never creates or changes BUY/SELL. */
object VisualColorSignalEvidence {
    fun apply(
        report: SignalExplanation.Report,
        recentTrend: String,
        strength: String,
        candidateCount: Int,
        recentCount: Int,
        stableFrames: Int
    ): SignalExplanation.Report {
        if (!report.isActionable || candidateCount < 10 || recentCount < 4 || stableFrames < 3) return report
        val direction = when {
            report.headline.startsWith("BUY:") -> "вверх"
            report.headline.startsWith("SELL:") -> "вниз"
            else -> return report
        }
        val observed = when {
            recentTrend.contains("вверх") -> "вверх"
            recentTrend.contains("вниз") -> "вниз"
            else -> return report
        }
        if (strength != "сильная визуальная согласованность" &&
            strength != "умеренная визуальная согласованность") return report

        val level = if (strength.startsWith("сильная")) "сильное" else "умеренное"
        return if (observed == direction) {
            val directionText = if (observed == "вверх") "за рост" else "за снижение"
            val factor = "Цветовое наблюдение: $level согласованность последних $recentCount визуальных объектов $directionText"
            if (report.supportingFactors.any { it.startsWith("Цветовое наблюдение:") }) report
            else report.copy(supportingFactors = report.supportingFactors + factor)
        } else {
            val directionText = if (observed == "вверх") "вверх" else "вниз"
            val warning = "Цветовое наблюдение противоречит сигналу: $level уклон $directionText"
            if (report.opposingFactors.any { it.startsWith("Цветовое наблюдение противоречит") }) report
            else report.copy(opposingFactors = report.opposingFactors + warning)
        }
    }
}
