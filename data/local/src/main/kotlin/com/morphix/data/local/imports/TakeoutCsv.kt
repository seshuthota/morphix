package com.morphix.data.local.imports

import com.morphix.data.local.util.ChannelUrls

/**
 * RFC 4180 tolerant CSV reader plus the YouTube Takeout subscription mapping.
 *
 * Handles quoted fields with embedded commas/newlines/escaped quotes, CRLF, a UTF-8 BOM,
 * blank lines and any column order.
 */
object TakeoutCsv {
    private val CHANNEL_ID_PATTERN = Regex("^UC[A-Za-z0-9_-]{10,}$")

    fun looksLikeCsv(content: String): Boolean {
        val firstLine = content.removePrefix("\uFEFF")
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            ?: return false
        val header = normalizeHeader(firstLine)
        return "channelid" in header && "channelurl" in header
    }

    fun parse(content: String): ParseOutcome {
        val rows = parseRows(content.removePrefix("\uFEFF"))
        val headerIndex = rows.indexOfFirst { row -> row.any { it.isNotBlank() } }
        if (headerIndex < 0) return ParseOutcome(fatalError = "The file is empty")

        val header = rows[headerIndex].map(::normalizeHeaderCell)
        val idIndex = header.indexOf("channelid")
        val urlIndex = header.indexOf("channelurl")
        val titleIndex = header.indexOf("channeltitle")
        if (idIndex < 0 || urlIndex < 0) {
            return ParseOutcome(
                fatalError = "Unrecognized CSV header: expected Channel Id and Channel Url columns",
            )
        }

        val errors = ErrorLog()
        val channels = ArrayList<ImportedChannel>()
        var skipped = 0
        var failed = 0
        for (rowIndex in headerIndex + 1 until rows.size) {
            val row = rows[rowIndex]
            if (row.all { it.isBlank() }) continue

            val rawId = row.getOrNull(idIndex)?.trim().orEmpty()
            val rawUrl = row.getOrNull(urlIndex)?.trim().orEmpty()
            val title = titleIndex.takeIf { it >= 0 }
                ?.let { row.getOrNull(it) }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            if (rawId.isEmpty() && rawUrl.isEmpty()) {
                skipped++
                errors.add("Row ${rowIndex + 1}: no channel id or URL")
                continue
            }
            val channelId = rawId.takeIf { CHANNEL_ID_PATTERN.matches(it) }
            val url = rawUrl.ifEmpty {
                channelId?.let { ChannelUrls.urlForChannelId(it) }.orEmpty()
            }
            if (url.isEmpty()) {
                failed++
                errors.add("Row ${rowIndex + 1}: missing channel URL")
                continue
            }
            channels += ImportedChannel(channelId = channelId, url = url, name = title)
        }
        return ParseOutcome(channels, skipped, failed, errors.toList())
    }

    /** Splits RFC 4180 CSV text into rows of raw fields. Never throws. */
    fun parseRows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var index = 0

        fun endField() {
            row += field.toString()
            field.setLength(0)
        }

        fun endRow() {
            endField()
            rows += row
            row = mutableListOf()
        }

        while (index < text.length) {
            val char = text[index]
            if (inQuotes) {
                when {
                    char == '"' && index + 1 < text.length && text[index + 1] == '"' -> {
                        field.append('"')
                        index++
                    }
                    char == '"' -> inQuotes = false
                    else -> field.append(char)
                }
            } else {
                when (char) {
                    '"' -> inQuotes = true
                    ',' -> endField()
                    '\n' -> endRow()
                    '\r' -> if (index + 1 >= text.length || text[index + 1] != '\n') endRow()
                    else -> field.append(char)
                }
            }
            index++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            endField()
            rows += row
        }
        return rows
    }

    private fun normalizeHeader(line: String): List<String> =
        parseRows(line).firstOrNull().orEmpty().map(::normalizeHeaderCell)

    private fun normalizeHeaderCell(cell: String): String =
        cell.removePrefix("\uFEFF")
            .filter { it.isLetterOrDigit() }
            .lowercase()
}
