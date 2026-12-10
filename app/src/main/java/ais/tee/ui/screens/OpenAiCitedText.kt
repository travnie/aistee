package ais.tee.ui.screens

import ais.tee.data.model.openAiCitationLinks
import ais.tee.data.model.OpenAiCitation
import ais.tee.data.model.validatedImportedSourceUrls
import ais.tee.data.model.openAiCitationAuthority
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
internal fun importedOpenAiCitedText(text: String, sourceUrls: List<String>, linkColor: Color): AnnotatedString? {
    val sources = validatedImportedSourceUrls(sourceUrls)
    if (sources.isEmpty()) return null
    val style = TextLinkStyles(style = SpanStyle(
        color = linkColor,
        fontWeight = FontWeight.Bold,
        textDecoration = TextDecoration.Underline,
    ))
    return buildAnnotatedString {
        append("Imported sources:")
        sources.forEachIndexed { index, url ->
            val authority = openAiCitationAuthority(url) ?: return@forEachIndexed
            append("\n")
            withLink(LinkAnnotation.Url(url, style)) { append("[${index + 1}] $authority") }
        }
        append("\n\n")
        append(text)
    }
}
