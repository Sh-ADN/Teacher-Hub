package com.abutorab.teacher.hub.data

object CalculationUtils {
    fun isFiftyMarkSubject(id: String, title: String): Boolean {
        return id == "154" ||
            title.contains("ICT", true) ||
            title.contains("Information", true) ||
            id == "102" ||
            (title.contains("Bangla", true) && title.contains("2nd", true)) ||
            (title.contains("বাংলা", true) && title.contains("২য়", true)) ||
            id == "108" ||
            (title.contains("English", true) && title.contains("2nd", true))
    }

    fun getActiveTotal(mark: MarkEntity?, subject: SubjectEntity): Int {
        if (mark == null) return 0
        val m = if (subject.hasMcq) mark.mcq ?: 0 else 0
        val w = if (subject.hasWritten) mark.written ?: 0 else 0
        val p = if (subject.hasPractical) mark.practical ?: 0 else 0
        return m + w + p
    }

    fun getSomonnitoExactTotal(
        ardho: MarkEntity?,
        barshik: MarkEntity?,
        ardhoPercent: Int,
        subject: SubjectEntity? = null
    ): Double? {
        fun activeMcq(mark: MarkEntity?): Int? =
            if (subject == null || subject.hasMcq) mark?.mcq else null

        fun activeWritten(mark: MarkEntity?): Int? =
            if (subject == null || subject.hasWritten) mark?.written else null

        fun activePractical(mark: MarkEntity?): Int? =
            if (subject == null || subject.hasPractical) mark?.practical else null

        val hasArdho = ardho != null && (activeMcq(ardho) != null || activeWritten(ardho) != null || activePractical(ardho) != null)
        val hasBarshik = barshik != null && (activeMcq(barshik) != null || activeWritten(barshik) != null || activePractical(barshik) != null)

        if (!hasArdho && !hasBarshik) return null

        val ardhoTotal = (activeMcq(ardho) ?: 0) + (activeWritten(ardho) ?: 0) + (activePractical(ardho) ?: 0)
        val barshikTotal = (activeMcq(barshik) ?: 0) + (activeWritten(barshik) ?: 0) + (activePractical(barshik) ?: 0)

        return (ardhoTotal * ardhoPercent / 100.0) + (barshikTotal * (100 - ardhoPercent) / 100.0)
    }

    fun formatMark(value: Double): String {
        return if (value % 1.0 == 0.0) {
            value.toInt().toString()
        } else {
            value.toString()
        }
    }
}
