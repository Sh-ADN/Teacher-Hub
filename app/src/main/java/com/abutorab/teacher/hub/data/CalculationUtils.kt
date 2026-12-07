package com.abutorab.teacher.hub.data

import kotlin.math.roundToInt

object CalculationUtils {
    fun getSomonnitoExactTotal(
        ardho: MarkEntity?,
        barshik: MarkEntity?,
        ardhoPercent: Int
    ): Double? {
        val hasArdho = ardho != null && (ardho.mcq != null || ardho.written != null || ardho.practical != null)
        val hasBarshik = barshik != null && (barshik.mcq != null || barshik.written != null || barshik.practical != null)

        if (!hasArdho && !hasBarshik) return null

        val ardhoTotal = (ardho?.mcq ?: 0) + (ardho?.written ?: 0) + (ardho?.practical ?: 0)
        val barshikTotal = (barshik?.mcq ?: 0) + (barshik?.written ?: 0) + (barshik?.practical ?: 0)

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
        barshikMarks: List<MarkEntity>
    ): MarkEntity? {
        val ardho = ardhoMarks.find { it.rollNumber == rollNumber && it.subjectId == subjectId && it.year == year && it.term == "ARDHOBARSHIK" }
        val barshik = barshikMarks.find { it.rollNumber == rollNumber && it.subjectId == subjectId && it.year == year && it.term == "BARSHIK" }

        val exact = getSomonnitoExactTotal(ardho, barshik, ardhoPercent) ?: return null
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
