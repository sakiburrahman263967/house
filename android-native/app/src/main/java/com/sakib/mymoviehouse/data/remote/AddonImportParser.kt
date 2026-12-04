package com.sakib.mymoviehouse.data.remote

/**
 * Parse pasted addon lines. Accepts "Name - URL", "Name \u2014 URL", "Name \u2013 URL", or plain URL lines.
 * Returns list of (name, manifestUrl). Blank lines ignored. name defaults to "".
 */
fun parseImportLines(text: String): List<Pair<String, String>> {
    if (text.isBlank()) return emptyList()
    val out = ArrayList<Pair<String, String>>()
    for (rawLine in text.split('\n')) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        if (line.startsWith("#")) continue
        val urlStart = findUrlStart(line)
        if (urlStart < 0) continue
        val url = line.substring(urlStart).trim().trimEnd(',', ';')
        // strip trailing punctuation that isn't part of URL
        val cleanUrl = url.trimEnd('.', ',', ';', ')', ']', '"', '\'')
        var name = line.substring(0, urlStart).trim()
        // remove trailing separator tokens
        name = name.trimEnd('-', '\u2014', '\u2013', ':', '|', ' ').trim()
        // split on dash em-dash en-dash separators if name contains URL-less remainder
        out.add(name to cleanUrl)
    }
    return out
}

private fun findUrlStart(line: String): Int {
    val httpIdx = line.indexOf("http://", ignoreCase = true)
    val httpsIdx = line.indexOf("https://", ignoreCase = true)
    val ftpIdx = line.indexOf("ftp://", ignoreCase = true)
    val candidates = listOf(httpIdx, httpsIdx, ftpIdx).filter { it >= 0 }
    return candidates.minOrNull() ?: -1
}
