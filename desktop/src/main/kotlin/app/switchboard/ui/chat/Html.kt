package app.switchboard.ui.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Turns a message (HTML or plain text) into styled, clickable text. Linux version,
 * using jsoup; the Android app uses Android's HTML parser with the same result.
 */
object RichText {
    private val matrixTo = Regex("https://matrix\\.to/#/([@!#][^/?\"'\\s]+)")

    fun render(plain: String, html: String?, colors: TextColors, ownUserId: String?, onLink: (String) -> Unit): AnnotatedString {
        if (html.isNullOrBlank()) return linkify(stripReplyFallback(plain), colors, onLink)
        val body = Jsoup.parseBodyFragment(html).body()
        body.select("mx-reply").remove()
        val out = buildAnnotatedString {
            Walker(this, colors, ownUserId, onLink).walk(body)
        }
        return trimEnd(out)
    }

    private fun trimEnd(s: AnnotatedString): AnnotatedString {
        var end = s.length
        while (end > 0 && s[end - 1].isWhitespace()) end--
        var start = 0
        while (start < end && s[start] == '\n') start++
        return s.subSequence(start, end)
    }

    private fun stripReplyFallback(body: String): String {
        if (!body.startsWith("> ")) return body
        val lines = body.lines()
        val idx = lines.indexOfFirst { !it.startsWith(">") }
        return if (idx < 0) body else lines.drop(idx).dropWhile { it.isBlank() }.joinToString("\n")
    }

    private class Walker(
        val b: AnnotatedString.Builder,
        val colors: TextColors,
        val ownUserId: String?,
        val onLink: (String) -> Unit,
    ) {
        private var inPre = 0

        private fun newline() {
            if (b.length > 0 && b.toAnnotatedString().text.last() != '\n') b.append('\n')
        }

        fun walk(n: Node) {
            for (child in n.childNodes()) node(child)
        }

        private fun node(n: Node) {
            when (n) {
                is TextNode -> {
                    val t = if (inPre > 0) n.wholeText else n.wholeText
                    b.append(t)
                }
                is Element -> element(n)
            }
        }

        private fun styled(style: SpanStyle, e: Element) {
            val start = b.length
            walk(e)
            if (b.length > start) b.addStyle(style, start, b.length)
        }

        private fun element(e: Element) {
            when (e.tagName().lowercase()) {
                "br" -> b.append('\n')
                "p", "div" -> { newline(); walk(e); newline() }
                "b", "strong" -> styled(SpanStyle(fontWeight = FontWeight.Bold), e)
                "i", "em" -> styled(SpanStyle(fontStyle = FontStyle.Italic), e)
                "u" -> styled(SpanStyle(textDecoration = TextDecoration.Underline), e)
                "s", "del", "strike" -> styled(SpanStyle(textDecoration = TextDecoration.LineThrough), e)
                "sup" -> styled(SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.8.em), e)
                "sub" -> styled(SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = 0.8.em), e)
                "code" -> styled(SpanStyle(fontFamily = FontFamily.Monospace, background = colors.codeBg, fontSize = 0.92.em), e)
                "pre" -> {
                    newline()
                    inPre++
                    val start = b.length
                    walk(e)
                    inPre--
                    if (b.length > start) b.addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = colors.codeBg, fontSize = 0.92.em), start, b.length)
                    newline()
                }
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    newline()
                    val size = when (e.tagName()) { "h1" -> 1.5f; "h2" -> 1.35f; "h3" -> 1.2f; else -> 1.05f }
                    styled(SpanStyle(fontWeight = FontWeight.Bold, fontSize = size.em), e)
                    newline()
                }
                "blockquote" -> {
                    newline()
                    styled(SpanStyle(color = colors.quote, fontStyle = FontStyle.Italic), e)
                    newline()
                }
                "ul", "ol" -> {
                    newline()
                    var i = 1
                    for (li in e.children()) {
                        if (li.tagName() != "li") continue
                        b.append(if (e.tagName() == "ol") "${i++}. " else "• ")
                        walk(li)
                        newline()
                    }
                }
                "li" -> { b.append("• "); walk(e); newline() }
                "hr" -> { newline(); b.append("———"); b.append('\n') }
                "img" -> b.append(e.attr("alt").ifBlank { e.attr("title") })
                "font", "span" -> {
                    val color = e.attr("data-mx-color").ifBlank { e.attr("color") }
                    val parsed = parseColor(color)
                    if (parsed != null) styled(SpanStyle(color = parsed), e) else walk(e)
                }
                "a" -> link(e)
                "mx-reply", "script", "style" -> {}
                else -> walk(e)
            }
        }

        private fun link(e: Element) {
            val url = e.attr("href")
            val start = b.length
            walk(e)
            val end = b.length
            if (url.isBlank() || end <= start) return
            val mention = matrixTo.find(url)?.groupValues?.get(1)
            if (mention != null && mention.startsWith("@")) {
                val me = mention.substringBefore('?') == ownUserId
                b.addStyle(SpanStyle(color = if (me) colors.mentionMe else colors.mention, fontWeight = FontWeight.Bold), start, end)
                b.addLink(LinkAnnotation.Clickable(url) { onLink(url) }, start, end)
            } else {
                b.addLink(
                    LinkAnnotation.Clickable(url, TextLinkStyles(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline))) { onLink(url) },
                    start, end,
                )
            }
        }

        private fun parseColor(s: String): Color? {
            val hex = s.trim().removePrefix("#")
            if (hex.length != 6 || !hex.all { it.isLetterOrDigit() }) return null
            return hex.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
        }
    }

    private val tlds = "com|org|net|io|gg|me|co|app|dev|tv|ly|be|to|xyz|us|uk|de|ca|ai|vip|info|edu|gov|mil|fm|so|sh|link|news|blog|online|site|store|tech|page|social|chat|im|nl|fr|es|it|jp|au|in|br|ru|eu|ch|se|no|fi|pl|cz|at|nz|mx|kr|cn|tw|hk|sg|il"
    private val webUrl = Regex(
        "(?i)\\b(?:https?://[^\\s<>\"]+|www\\.[^\\s<>\"]+|(?:[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\\.)+(?:$tlds)(?:/[^\\s<>\"]*)?)",
    )

    fun linkify(text: String, colors: TextColors, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
        append(text)
        for (m in webUrl.findAll(text)) {
            var raw = m.value
            // Trailing punctuation is part of the sentence, not the link.
            while (raw.isNotEmpty() && raw.last() in ".,!?;:)]}'\"") {
                if (raw.last() == ')' && raw.count { it == '(' } >= raw.count { it == ')' }) break
                raw = raw.dropLast(1)
            }
            if (!raw.contains('.') || raw.startsWith("@")) continue
            val start = m.range.first
            if (start > 0 && text[start - 1] == '@') continue
            val url = if (raw.startsWith("http", true)) raw else "https://$raw"
            addLink(
                LinkAnnotation.Clickable(url, TextLinkStyles(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline))) { onLink(url) },
                start, start + raw.length,
            )
        }
    }
}
