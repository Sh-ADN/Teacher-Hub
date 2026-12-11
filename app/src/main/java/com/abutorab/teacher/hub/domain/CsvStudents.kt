package com.abutorab.teacher.hub.domain

data class ParsedStudentRow(
    val roll: Int,
    val name: String
)

data class SkippedCsvRow(
    val lineNumber: Int,
    val reason: String
)

data class CsvStudentsResult(
    val rows: List<ParsedStudentRow>,
    val skipped: List<SkippedCsvRow>,
    val duplicateCount: Int
)

fun parseStudentCsv(text: String): CsvStudentsResult {
    val cleanText = text.removePrefix("\uFEFF")
    if (cleanText.isBlank()) {
        return CsvStudentsResult(emptyList(), emptyList(), 0)
    }

    val physicalLines = splitPhysicalLines(cleanText)
    val firstNonBlank = physicalLines.firstOrNull { it.isNotBlank() }
        ?: return CsvStudentsResult(emptyList(), emptyList(), 0)

    val delimiter = detectDelimiter(firstNonBlank)

    val validByRoll = LinkedHashMap<Int, ParsedStudentRow>()
    val skipped = mutableListOf<SkippedCsvRow>()
    var duplicateCount = 0
    var seenFirstNonBlank = false

    physicalLines.forEachIndexed { index, rawLine ->
        val lineNumber = index + 1
        if (rawLine.isBlank()) return@forEachIndexed

        val fields = splitCsvLine(rawLine, delimiter)
        val rawRoll = fields.getOrElse(0) { "" }.trim()
        val rawName = fields.getOrElse(1) { "" }.trim()
        val normalizedRoll = normalizeCsvDigits(rawRoll)
        val roll = normalizedRoll.toIntOrNull()

        if (!seenFirstNonBlank) {
            seenFirstNonBlank = true
            if (roll == null) {
                // Header row whose roll is not a number
                return@forEachIndexed
            }
        }

        when {
            roll == null -> {
                skipped.add(SkippedCsvRow(lineNumber, "roll is not a number"))
            }
            roll <= 0 -> {
                skipped.add(SkippedCsvRow(lineNumber, "roll must be positive"))
            }
            rawName.isEmpty() -> {
                skipped.add(SkippedCsvRow(lineNumber, "name is empty"))
            }
            else -> {
                if (validByRoll.containsKey(roll)) {
                    duplicateCount++
                }
                validByRoll[roll] = ParsedStudentRow(roll = roll, name = rawName)
            }
        }
    }

    return CsvStudentsResult(
        rows = validByRoll.values.toList(),
        skipped = skipped,
        duplicateCount = duplicateCount
    )
}

fun formatCsvImportMessage(result: CsvStudentsResult): String {
    val base = "Imported ${result.rows.size} student${if (result.rows.size == 1) "" else "s"}."
    val dupPart = if (result.duplicateCount > 0) {
        " ${result.duplicateCount} duplicate roll${if (result.duplicateCount == 1) "" else "s"} updated."
    } else {
        ""
    }
    val skippedPart = if (result.skipped.isNotEmpty()) {
        val shown = result.skipped.take(10).joinToString(", ") { "line ${it.lineNumber} (${it.reason})" }
        val more = result.skipped.size - 10
        if (more > 0) {
            " Skipped ${result.skipped.size}: $shown, and $more more."
        } else {
            " Skipped ${result.skipped.size}: $shown."
        }
    } else {
        ""
    }
    return base + dupPart + skippedPart
}

private fun splitPhysicalLines(text: String): List<String> {
    val lines = mutableListOf<String>()
    val sb = StringBuilder()
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c == '\r') {
            lines.add(sb.toString())
            sb.clear()
            if (i + 1 < text.length && text[i + 1] == '\n') {
                i++
            }
        } else if (c == '\n') {
            lines.add(sb.toString())
            sb.clear()
        } else {
            sb.append(c)
        }
        i++
    }
    if (sb.isNotEmpty()) {
        lines.add(sb.toString())
    }
    return lines
}

private fun detectDelimiter(firstLine: String): Char {
    var commaCount = 0
    var semicolonCount = 0
    var tabCount = 0
    var inQuotes = false
    var i = 0
    while (i < firstLine.length) {
        val c = firstLine[i]
        if (inQuotes) {
            if (c == '"') {
                if (i + 1 < firstLine.length && firstLine[i + 1] == '"') {
                    i++
                } else {
                    inQuotes = false
                }
            }
        } else {
            when (c) {
                '"' -> inQuotes = true
                ',' -> commaCount++
                ';' -> semicolonCount++
                '\t' -> tabCount++
            }
        }
        i++
    }
    return when {
        semicolonCount > commaCount && semicolonCount >= tabCount && semicolonCount > 0 -> ';'
        tabCount > commaCount && tabCount > semicolonCount && tabCount > 0 -> '\t'
        else -> ','
    }
}

private fun splitCsvLine(line: String, delimiter: Char): List<String> {
    val fields = mutableListOf<String>()
    val sb = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
        val c = line[i]
        if (inQuotes) {
            if (c == '"') {
                if (i + 1 < line.length && line[i + 1] == '"') {
                    sb.append('"')
                    i++
                } else {
                    inQuotes = false
                }
            } else {
                sb.append(c)
            }
        } else {
            if (c == '"' && sb.isBlank()) {
                sb.clear()
                inQuotes = true
            } else if (c == delimiter) {
                fields.add(sb.toString())
                sb.clear()
            } else {
                sb.append(c)
            }
        }
        i++
    }
    fields.add(sb.toString())
    return fields
}

private fun normalizeCsvDigits(input: String): String {
    return input.map { ch ->
        when (ch) {
            '০' -> '0'
            '১' -> '1'
            '২' -> '2'
            '৩' -> '3'
            '৪' -> '4'
            '৫' -> '5'
            '৬' -> '6'
            '৭' -> '7'
            '৮' -> '8'
            '৯' -> '9'
            else -> ch
        }
    }.joinToString("")
}
