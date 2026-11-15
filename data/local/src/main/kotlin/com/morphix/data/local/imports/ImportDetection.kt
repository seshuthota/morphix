package com.morphix.data.local.imports

enum class ImportFormat { NewPipeJson, TakeoutCsv }

/** Decides the import format from the document's bytes, not from its file name. */
object ImportDetection {
    fun detect(content: String): ImportFormat? {
        val text = content.removePrefix("\uFEFF").trimStart()
        if (text.isEmpty()) return null
        if (text.startsWith("{") || text.startsWith("[")) return ImportFormat.NewPipeJson
        if (TakeoutCsv.looksLikeCsv(content)) return ImportFormat.TakeoutCsv
        return null
    }
}
