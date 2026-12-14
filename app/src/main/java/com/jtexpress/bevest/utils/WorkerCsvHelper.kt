package com.jtexpress.bevest.utils

import com.jtexpress.bevest.domain.model.calculateAgeFromBirthdate

data class BulkWorkerRow(
    val rowNumber: Int,
    val firstName: String,
    val middleName: String,
    val lastName: String,
    val phone: String,
    val birthday: String?,
    val age: Int?,
    val floorNumber: String?,
    val jobPosition: String?,
) {
    val displayName: String
        get() = listOf(firstName, middleName, lastName)
            .filter { it.isNotBlank() }
            .joinToString(" ")
}

data class CsvParseResult(
    val validRows: List<BulkWorkerRow> = emptyList(),
    val rowErrors: List<String> = emptyList(),
    val headerError: String? = null,
)

/**
 * Generates the downloadable CSV template and parses uploaded CSV files
 * for SSO bulk worker registration.
 */
object WorkerCsvHelper {

    const val TEMPLATE_FILE_NAME = "bevest_workers_template.csv"

    val CSV_TEMPLATE_CONTENT: String = listOf(
        "firstName,middleName,lastName,phone,birthday,floorNumber,jobPosition",
        "Juan,Santos,Dela Cruz,9171234567,1995-05-15,3,Electrician",
        "Maria,,Reyes,9187654321,1992-08-22,2,Safety Aide",
    ).joinToString("\r\n", postfix = "\r\n")

    private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private val SLASH_DATE_REGEX = Regex("^(\\d{1,2})/(\\d{1,2})/(\\d{4})$")

    fun parseCsv(rawContent: String): CsvParseResult {
        val cleaned = rawContent.removePrefix("\uFEFF")
        val records = parseCsvRecords(cleaned)
            .filter { row -> row.any { it.isNotBlank() } }

        if (records.isEmpty()) {
            return CsvParseResult(headerError = "The selected CSV file is empty.")
        }

        val headerRow = records.first()
        val colIndex = mutableMapOf<String, Int>()
        headerRow.forEachIndexed { idx, rawHeader ->
            val key = normalizeHeader(rawHeader)
            if (key.isNotEmpty() && !colIndex.containsKey(key)) {
                colIndex[key] = idx
            }
        }

        val firstIdx = findColumn(colIndex, "firstname", "first", "givenname")
        val middleIdx = findColumn(colIndex, "middlename", "middle", "middleinitial")
        val lastIdx = findColumn(colIndex, "lastname", "last", "surname", "familyname")
        val phoneIdx = findColumn(colIndex, "phone", "phonenumber", "contact", "contactnumber", "mobile", "mobilenumber")
        val birthdayIdx = findColumn(colIndex, "birthday", "birthdate", "dob", "dateofbirth")
        val floorIdx = findColumn(colIndex, "floornumber", "floor", "level")
        val positionIdx = findColumn(colIndex, "jobposition", "position", "jobtitle", "role", "trade")

        if (firstIdx == null || lastIdx == null) {
            return CsvParseResult(
                headerError = "Missing required columns (firstName, lastName). Please download and use the BeVest CSV template.",
            )
        }

        if (records.size == 1) {
            return CsvParseResult(
                headerError = "The CSV file only contains headers. Add at least one worker row and try again.",
            )
        }

        val validRows = mutableListOf<BulkWorkerRow>()
        val rowErrors = mutableListOf<String>()

        for (i in 1 until records.size) {
            val cols = records[i]
            val rowNum = i + 1 // 1-based line number including header

            val firstName = cols.cellAt(firstIdx)
            val middleName = middleIdx?.let { cols.cellAt(it) }.orEmpty()
            val lastName = cols.cellAt(lastIdx)
            val rawPhone = phoneIdx?.let { cols.cellAt(it) }.orEmpty()
            val rawBirthday = birthdayIdx?.let { cols.cellAt(it) }.orEmpty()
            val floorNumber = floorIdx?.let { cols.cellAt(it) }?.takeIf { it.isNotBlank() }
            val jobPosition = positionIdx?.let { cols.cellAt(it) }?.takeIf { it.isNotBlank() }

            val issues = mutableListOf<String>()
            if (firstName.isBlank()) issues += "First name is required"
            if (lastName.isBlank()) issues += "Last name is required"

            val formattedPhone = if (rawPhone.isNotBlank()) {
                val formatted = Validators.formatPhoneWithCountryCode(rawPhone)
                val phoneErr = Validators.phone(formatted, required = false)
                if (phoneErr != null) {
                    issues += phoneErr
                    ""
                } else {
                    formatted
                }
            } else {
                ""
            }

            val normalizedBirthday = if (rawBirthday.isNotBlank()) {
                normalizeDate(rawBirthday).also { parsed ->
                    if (parsed == null) {
                        issues += "Invalid birthday \"$rawBirthday\" (use YYYY-MM-DD)"
                    }
                }
            } else {
                null
            }

            val computedAge = normalizedBirthday?.let { calculateAgeFromBirthdate(it) }
            if (normalizedBirthday != null && computedAge == null) {
                issues += "Invalid birthday \"$rawBirthday\" (use YYYY-MM-DD)"
            }

            if (issues.isNotEmpty()) {
                rowErrors += "Row $rowNum: ${issues.joinToString("; ")}"
            } else {
                validRows += BulkWorkerRow(
                    rowNumber = rowNum,
                    firstName = firstName,
                    middleName = middleName,
                    lastName = lastName,
                    phone = formattedPhone,
                    birthday = normalizedBirthday,
                    age = computedAge,
                    floorNumber = floorNumber,
                    jobPosition = jobPosition,
                )
            }
        }

        return CsvParseResult(validRows = validRows, rowErrors = rowErrors)
    }

    private fun List<String>.cellAt(index: Int): String =
        getOrNull(index)?.trim().orEmpty()

    private fun normalizeHeader(raw: String): String =
        raw.trim().lowercase().replace(Regex("[^a-z0-9]"), "")

    private fun findColumn(map: Map<String, Int>, vararg aliases: String): Int? =
        aliases.firstNotNullOfOrNull { map[it] }

    private fun normalizeDate(raw: String): String? {
        val trimmed = raw.trim()
        if (ISO_DATE_REGEX.matches(trimmed)) return trimmed
        val slash = SLASH_DATE_REGEX.matchEntire(trimmed) ?: return null
        val month = slash.groupValues[1].toIntOrNull() ?: return null
        val day = slash.groupValues[2].toIntOrNull() ?: return null
        val year = slash.groupValues[3].toIntOrNull() ?: return null
        if (month !in 1..12 || day !in 1..31 || year !in 1900..2100) return null
        return "%04d-%02d-%02d".format(year, month, day)
    }

    /** RFC-4180 compliant CSV parser handling quoted fields, escaped quotes, and CRLF/LF. */
    private fun parseCsvRecords(input: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val len = input.length

        while (i < len) {
            val ch = input[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && input[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < len && input[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow)
                        currentRow = mutableListOf()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow)
                        currentRow = mutableListOf()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }

        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow)
        }
        return rows
    }
}
