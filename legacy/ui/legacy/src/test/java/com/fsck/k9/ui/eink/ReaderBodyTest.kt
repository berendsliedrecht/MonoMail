package com.fsck.k9.ui.eink

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontWeight
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import kotlin.test.Test
import net.thunderbird.core.android.testing.RobolectricTest

class ReaderBodyTest : RobolectricTest() {

    private fun BodyBlock.links() = text.getLinkAnnotations(0, text.length).map { range ->
        text.substring(range.start, range.end) to (range.item as LinkAnnotation.Url).url
    }

    @Test
    fun `links keep their text and target`() {
        val body = parseReaderBody("""<p>Read <a href="https://example.com/a">the docs</a> first.</p>""")

        assertThat(body.blocks.map { it.text.text }).containsExactly("Read the docs first.")
        assertThat(body.blocks.single().links()).containsExactly("the docs" to "https://example.com/a")
    }

    @Test
    fun `mailto links are kept and unsupported schemes are plain text`() {
        val body = parseReaderBody(
            """<a href="mailto:a@example.com">mail</a> <a href="javascript:alert(1)">script</a> <a href="#top">top</a>""",
        )

        assertThat(body.blocks.single().text.text).isEqualTo("mail script top")
        assertThat(body.blocks.single().links()).containsExactly("mail" to "mailto:a@example.com")
    }

    @Test
    fun `a long raw url is shortened on screen but not in the plain text`() {
        val url = "https://tracking.example.com/open?token=" + "a".repeat(200)
        val body = parseReaderBody("""<p>Track it: <a href="$url">$url</a></p>""")

        val label = "tracking.example.com/open?token=aaaaaaaa…"
        assertThat(body.blocks.single().text.text).isEqualTo("Track it: $label")
        assertThat(body.blocks.single().links()).containsExactly(label to url)
        assertThat(body.plainText).isEqualTo("Track it: $url")
    }

    @Test
    fun `a short raw url is left alone`() {
        val body = parseReaderBody("""<a href="https://example.com">https://example.com</a>""")

        assertThat(body.blocks.single().links()).containsExactly("https://example.com" to "https://example.com")
    }

    @Test
    fun `list items get bullets`() {
        val body = parseReaderBody("<ul><li>One</li><li>Two</li></ul>")

        assertThat(body.blocks.single().text.text.lines().filter { it.isNotEmpty() })
            .containsExactly("• One", "• Two")
    }

    @Test
    fun `quoted text is split into blocks by depth`() {
        val body = parseReaderBody(
            "<p>Sounds good.</p>" +
                "<blockquote><p>Shall we meet?</p><blockquote><p>Are you free?</p></blockquote><p>Let me know.</p>" +
                "</blockquote><p>Bye</p>",
        )

        assertThat(body.blocks.map { it.text.text to it.quoteDepth }).containsExactly(
            "Sounds good." to 0,
            "Shall we meet?" to 1,
            "Are you free?" to 2,
            "Let me know." to 1,
            "Bye" to 0,
        )
    }

    @Test
    fun `styles are offset into their block`() {
        val body = parseReaderBody("<p>Intro</p><blockquote>some <b>bold</b> text</blockquote>")

        val quote = body.blocks[1].text
        val bold = quote.spanStyles.single { it.item.fontWeight == FontWeight.Bold }
        assertThat(quote.text.substring(bold.start, bold.end)).isEqualTo("bold")
    }

    @Test
    fun `styles images and invisible filler leave no trace`() {
        val body = parseReaderBody(
            "<head><style>p { color: red }</style></head>" +
                "<p>&zwnj;&nbsp;&zwnj;&nbsp;&#847;&nbsp;</p><p><img src=\"cid:logo\"></p>" +
                "<p>Hello</p><br><br><br><br><p>World</p>",
        )

        assertThat(body.blocks.map { it.text.text }).containsExactly("Hello\n\nWorld")
        assertThat(body.plainText).isEqualTo("Hello\n\nWorld")
    }

    @Test
    fun `a message without text has no blocks`() {
        val body = parseReaderBody("""<p><img src="cid:banner"></p>""")

        assertThat(body.blocks).isEmpty()
        assertThat(body.plainText).isEqualTo("")
    }
}
