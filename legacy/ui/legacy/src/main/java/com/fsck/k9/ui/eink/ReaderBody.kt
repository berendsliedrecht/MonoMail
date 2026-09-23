package com.fsck.k9.ui.eink

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BulletSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.URLSpan
import android.text.style.UnderlineSpan
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat

/** A run of body text at one quote level; depth 0 is the message itself. */
internal data class BodyBlock(val text: AnnotatedString, val quoteDepth: Int)

/** [plainText] keeps full URLs and is what a reply quotes; [blocks] is what the reader shows. */
internal data class ReaderBody(val plainText: String, val blocks: List<BodyBlock>)

private const val BODY_FONT_SIZE_SP = 16f
private const val MAX_URL_LABEL = 40
private val RAW_URL = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
private val LINK_SCHEMES = setOf("http", "https", "mailto", "tel")
private val LINK_STYLES = TextLinkStyles(
    SpanStyle(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Medium),
)

// Zero-width and soft-hyphen padding that marketing mail uses to fill the preview line.
private const val INVISIBLE_FILLER = "​‌‍͏­﻿"

/**
 * Parse email HTML into styled text. Style/script/head blocks are dropped
 * (fromHtml would print raw CSS), object-replacement chars from images are
 * removed ("OBJ" boxes), list items get a bullet and long raw URLs are
 * shortened. Bold/italic/underline, relative sizes and links survive as
 * AnnotatedString styles, and quoted text is split off into its own blocks.
 */
internal fun parseReaderBody(html: String): ReaderBody {
    val cleaned = html
        .replace(Regex("(?is)<head\\b[^>]*>.*?</head>"), "")
        .replace(Regex("(?is)<style\\b[^>]*>.*?</style>"), "")
        .replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), "")
    val builder = SpannableStringBuilder(HtmlCompat.fromHtml(cleaned, HtmlCompat.FROM_HTML_MODE_LEGACY))

    // fromHtml marks list items with a span only; the text view needs a real bullet.
    builder.getSpans(0, builder.length, BulletSpan::class.java).forEach { span ->
        builder.insert(builder.getSpanStart(span), "• ")
    }
    cleanWhitespace(builder)
    val plainText = builder.toString().trim()
    shortenUrlLabels(builder)
    return ReaderBody(plainText, splitByQuoteDepth(builder))
}

private fun cleanWhitespace(builder: SpannableStringBuilder) {
    var i = builder.length - 1
    while (i >= 0) {
        when (builder[i]) {
            '￼' -> builder.delete(i, i + 1)
            ' ' -> builder.replace(i, i + 1, " ")
        }
        i--
    }
    // Empty the lines that hold nothing visible, so they collapse below.
    var lineEnd = builder.length
    while (lineEnd >= 0) {
        val lineStart = builder.lastIndexOf('\n', lineEnd - 1) + 1
        val blank = (lineStart until lineEnd).all { builder[it].isWhitespace() || builder[it] in INVISIBLE_FILLER }
        if (blank) builder.delete(lineStart, lineEnd)
        lineEnd = lineStart - 1
    }
    // Collapse 3+ consecutive newlines while spans are still attached.
    var j = builder.length - 1
    var newlines = 0
    while (j >= 0) {
        if (builder[j] == '\n') {
            newlines++
            if (newlines > 2) builder.delete(j, j + 1)
        } else {
            newlines = 0
        }
        j--
    }
}

/** A link whose text is its own long URL fills the narrow screen; show only the start of it. */
private fun shortenUrlLabels(builder: SpannableStringBuilder) {
    builder.getSpans(0, builder.length, URLSpan::class.java).forEach { span ->
        val start = builder.getSpanStart(span)
        val end = builder.getSpanEnd(span)
        val label = builder.substring(start, end)
        if (label.length <= MAX_URL_LABEL || !RAW_URL.matches(label)) return@forEach
        val short = label.substringAfter("://").take(MAX_URL_LABEL) + "…"
        // Re-attach the span by hand: what replace() does to a span it fully covers is not obvious.
        builder.removeSpan(span)
        builder.replace(start, end, short)
        builder.setSpan(span, start, start + short.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

private fun splitByQuoteDepth(text: Spanned): List<BodyBlock> {
    val depth = IntArray(text.length + 1)
    text.getSpans(0, text.length, QuoteSpan::class.java).forEach { span ->
        depth[text.getSpanStart(span)]++
        depth[text.getSpanEnd(span)]--
    }
    for (i in 1..text.length) depth[i] += depth[i - 1]

    val blocks = mutableListOf<BodyBlock>()
    fun addBlock(from: Int, to: Int, quoteDepth: Int) {
        var start = from
        var end = to
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        if (start < end) blocks += BodyBlock(text.toAnnotatedString(start, end), quoteDepth)
    }

    var blockStart = 0
    var blockDepth = -1
    var lineStart = 0
    while (lineStart < text.length) {
        val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
        // Empty lines never start a block; they stay with the text before them.
        if (lineEnd > lineStart && depth[lineEnd - 1] != blockDepth) {
            if (blockDepth >= 0) addBlock(blockStart, lineStart, blockDepth)
            blockStart = lineStart
            blockDepth = depth[lineEnd - 1]
        }
        lineStart = lineEnd + 1
    }
    if (blockDepth >= 0) addBlock(blockStart, text.length, blockDepth)
    return blocks
}

private fun Spanned.toAnnotatedString(from: Int, to: Int): AnnotatedString = buildAnnotatedString {
    append(substring(from, to))
    getSpans(from, to, Any::class.java).forEach { span ->
        val start = maxOf(getSpanStart(span), from) - from
        val end = minOf(getSpanEnd(span), to) - from
        if (end <= start) return@forEach
        when (span) {
            is StyleSpan -> when (span.style) {
                Typeface.BOLD ->
                    addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)

                Typeface.ITALIC ->
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)

                Typeface.BOLD_ITALIC -> addStyle(
                    SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic),
                    start,
                    end,
                )
            }

            is UnderlineSpan ->
                addStyle(SpanStyle(textDecoration = TextDecoration.Underline), start, end)

            // Anything else (cid:, javascript:, in-page anchors) stays plain text.
            is URLSpan -> span.url
                ?.takeIf { it.substringBefore(':').lowercase() in LINK_SCHEMES }
                ?.let { addLink(LinkAnnotation.Url(it, LINK_STYLES), start, end) }

            is RelativeSizeSpan -> addStyle(
                SpanStyle(fontSize = (BODY_FONT_SIZE_SP * span.sizeChange).sp),
                start,
                end,
            )
        }
    }
}
