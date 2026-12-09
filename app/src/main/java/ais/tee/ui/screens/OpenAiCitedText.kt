package ais.tee.ui.screens

import ais.tee.data.engine.safeOpenAiCitationUrl
import ais.tee.data.model.OpenAiCitation
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink

/** Preserve the visible response; insert clickable source markers at validated offsets. */
internal fun openAiCitedText(
    text: String,
    citations: List<OpenAiCitation>,
    linkColor: Color,
): AnnotatedString? {
    val valid = citations.asSequence().take(64).mapNotNull { citation ->
        val end = citation.absoluteEndIndex
        if (end !in 1..text.length || (end < text.length && text[end].isLowSurrogate())) {
            return@mapNotNull null
        }
        val url = safeOpenAiCitationUrl(citation.url) ?: return@mapNotNull null
        end to url
    }.distinct().sortedBy { it.first }.toList()
    if (valid.isEmpty()) return null
    val style = TextLinkStyles(style = SpanStyle(
        color = linkColor,
        fontWeight = FontWeight.Bold,
        textDecoration = TextDecoration.Underline,
    ))
    return buildAnnotatedString {
        var offset = 0
        valid.forEachIndexed { index, (end, url) ->
            append(text.substring(offset, end))
            withLink(LinkAnnotation.Url(url, style)) { append(" [${index + 1}]") }
            offset = end
        }
        append(text.substring(offset))
    }
}
