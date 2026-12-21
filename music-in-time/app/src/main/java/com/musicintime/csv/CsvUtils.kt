package com.musicintime.csv

/** Minimal RFC-4180-ish CSV encode/parse (comma sep, double-quote quoting). */
object CsvUtils {

    fun encodeField(value: String?): String {
        val v = value ?: ""
        val needsQuote = v.contains(',') || v.contains('"') || v.contains('\n') || v.contains('\r')
        val escaped = v.replace("\"", "\"\"")
        return if (needsQuote) "\"$escaped\"" else escaped
    }

    fun encodeRow(fields: List<String?>): String =
        fields.joinToString(",") { encodeField(it) }

    /** Parses a single logical CSV line into fields. */
    fun parseLine(line: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes -> when {
                    c == '"' && i + 1 < line.length && line[i + 1] == '"' -> {
                        sb.append('"'); i++
                    }
                    c == '"' -> inQuotes = false
                    else -> sb.append(c)
                }
                c == '"' -> inQuotes = true
                c == ',' -> {
                    out.add(sb.toString()); sb.setLength(0)
                }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
