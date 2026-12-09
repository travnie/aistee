package ais.tee.ui.screens

import ais.tee.data.model.openAiCitationLinks
import ais.tee.data.model.OpenAiCitation
import ais.tee.data.model.readExportedCitationSources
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
    val valid = openAiCitationLinks(text, citations)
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

/** Keep imported body literal, but recover the export's explicitly framed source links. */
internal fun importedOpenAiCitedText(text: String, linkColor: Color): AnnotatedString? {
    val sources = readExportedCitationSources(text) ?: return null
    val style = TextLinkStyles(style = SpanStyle(
        color = linkColor,
        fontWeight = FontWeight.Bold,
        textDecoration = TextDecoration.Underline,
    ))
    return buildAnnotatedString {
        append("Sources:")
        sources.urls.forEachIndexed { index, url ->
            withLink(LinkAnnotation.Url(url, style)) { append(" [${index + 1}]") }
        }
        append("\n\n")
        append(text.substring(sources.bodyStart))
    }
}
