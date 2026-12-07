package com.abutorab.teacher.hub.data

import kotlin.math.roundToInt

object CalculationUtils {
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

    fun getSomonnitoMarks(
        year: Int,
        rollNumber: Int,
        subjectId: String,
        ardhoPercent: Int,
        ardhoMarks: List<MarkEntity>,
        barshikMarks: List<MarkEntity>,
        subject: SubjectEntity? = null
    ): MarkEntity? {
        val ardho = ardhoMarks.find { it.rollNumber == rollNumber && it.subjectId == subjectId && it.year == year && it.term == "ARDHOBARSHIK" }
        val barshik = barshikMarks.find { it.rollNumber == rollNumber && it.subjectId == subjectId && it.year == year && it.term == "BARSHIK" }

        val exact = getSomonnitoExactTotal(ardho, barshik, ardhoPercent, subject) ?: return null
        val roundedTotal = exact.roundToInt()

        return MarkEntity(
            rollNumber = rollNumber,
            subjectId = subjectId,
            year = year,
            term = "SOMONNITO",
            mcq = null,
            written = roundedTotal,
            practical = null
        )
    }
}
