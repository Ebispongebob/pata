package com.pata.android.feature.tasks

import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle

enum class RenderedLinkKind {
    NOTE_REF,
    FILE_LINK
}

data class RenderedLink(
    val start: Int,
    val end: Int,
    val kind: RenderedLinkKind,
    val target: String
)

private data class RawRenderMatch(
    val start: Int,
    val end: Int,
    val kind: RenderedLinkKind,
    val display: String,
    val target: String
)

private val renderWikiRegex = Regex("""(\\?)\[\[([^\[\]\n]+)\]\]""")

private data class RenderedLinkedText(
    val annotated: AnnotatedString,
    val links: List<RenderedLink>
)

internal fun resolveInteractiveLinkedTextStyle(style: TextStyle, contentColor: Color): TextStyle {
    return if (style.color == Color.Unspecified) style.copy(color = contentColor) else style
}

@Composable
private fun rememberRenderedLinkedText(text: String): RenderedLinkedText {
    val linkColor = MaterialTheme.colorScheme.primary
    return remember(text, linkColor) {
        val rawMatches = mutableListOf<RawRenderMatch>()
        renderWikiRegex.findAll(text).forEach { match ->
            if (match.groups[1]?.value != "\\") {
                val name = match.groups[2]?.value.orEmpty()
                rawMatches.add(
                    RawRenderMatch(
                        start = match.range.first,
                        end = match.range.last + 1,
                        kind = RenderedLinkKind.NOTE_REF,
                        display = "[[$name]]",
                        target = name
                    )
                )
            }
        }
        extractMarkdownFileLinks(text).forEach { fileLink ->
            rawMatches.add(
                RawRenderMatch(
                    start = fileLink.start,
                    end = fileLink.end,
                    kind = RenderedLinkKind.FILE_LINK,
                    display = fileLink.displayText,
                    target = fileLink.decodedTarget
                )
            )
        }

        val nonOverlapping = mutableListOf<RawRenderMatch>()
        var lastEnd = -1
        rawMatches.sortedBy { it.start }.forEach { match ->
            if (match.start >= lastEnd) {
                nonOverlapping.add(match)
                lastEnd = match.end
            }
        }

        val renderedLinks = mutableListOf<RenderedLink>()
        val annotated = buildAnnotatedString {
            var cursor = 0
            nonOverlapping.forEach { match ->
                append(text.substring(cursor, match.start))
                val linkStart = length
                withStyle(
                    SpanStyle(
                        color = linkColor,
                        fontWeight = FontWeight.Medium,
                        textDecoration = TextDecoration.Underline
                    )
                ) {
                    append(match.display)
                }
                val linkEnd = length
                renderedLinks.add(
                    RenderedLink(
                        start = linkStart,
                        end = linkEnd,
                        kind = match.kind,
                        target = match.target
                    )
                )
                cursor = match.end
            }
            append(text.substring(cursor))
        }
        RenderedLinkedText(annotated = annotated, links = renderedLinks)
    }
}

@Suppress("DEPRECATION")
@Composable
fun InteractiveLinkedText(
    text: String,
    onOpenWikiRef: (String) -> Unit,
    onOpenFileLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge
) {
    if (text.isEmpty()) return
    val rendered = rememberRenderedLinkedText(text)
    val resolvedStyle = resolveInteractiveLinkedTextStyle(style, LocalContentColor.current)
    ClickableText(
        text = rendered.annotated,
        modifier = modifier,
        style = resolvedStyle,
        onClick = { offset ->
            rendered.links.firstOrNull { offset >= it.start && offset < it.end }?.let { link ->
                when (link.kind) {
                    RenderedLinkKind.NOTE_REF -> onOpenWikiRef(link.target)
                    RenderedLinkKind.FILE_LINK -> onOpenFileLink(link.target)
                }
            }
        }
    )
}
