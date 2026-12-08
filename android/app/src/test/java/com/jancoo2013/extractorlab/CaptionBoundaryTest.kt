package com.jancoo2013.extractorlab

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaptionBoundaryTest {
    private fun cues(head: String = "", prefix: String = "") = CaptionLoader.parse(
        (prefix + """<tt xmlns="http://www.w3.org/ns/ttml"><head>$head</head>
            <body><div><p begin="00:00:01.000" end="00:00:02.000">Hello</p></div></body></tt>""").toByteArray())

    @Test fun acceptsTimedText() { assertTrue(cues().any { it.cues.any { cue -> cue.text.toString() == "Hello" } }) }
    @Test fun rejectsDocumentTypesAndImageMetadata() {
        assertTrue(cues(prefix = "<!DOCTYPE tt>").isEmpty())
        assertTrue(cues("<metadata><image>fixture</image></metadata>").isEmpty())
    }
}
