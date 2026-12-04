package com.sakib.mymoviehouse.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class AddonImportParserTest {
    @Test fun parsesNameDashUrlEmDashAndPlain() {
        val text = """
            Cinemeta - https://v3-cinemeta.strem.io/manifest.json
            OpenSubtitles — https://opensubtitles-v3.strem.io/manifest.json
            https://youtubio.elfhosted.com/%7B%7D/manifest.json

            # comment
        """.trimIndent()
        val r = parseImportLines(text)
        assertEquals(3, r.size)
        assertEquals("Cinemeta" to "https://v3-cinemeta.strem.io/manifest.json", r[0])
        assertEquals("OpenSubtitles" to "https://opensubtitles-v3.strem.io/manifest.json", r[1])
        assertEquals("" to "https://youtubio.elfhosted.com/%7B%7D/manifest.json", r[2])
    }
}
