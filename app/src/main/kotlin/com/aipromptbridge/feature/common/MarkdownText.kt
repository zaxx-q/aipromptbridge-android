package com.aipromptbridge.feature.common

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.aipromptbridge.core.markdown.MarkdownLite
import com.aipromptbridge.core.markdown.MdBlock
import com.aipromptbridge.core.markdown.MdSpan
import com.aipromptbridge.designsystem.AipbMono

/**
 * Shows a model answer with its Markdown (see [MarkdownLite] for what is understood and what is not).
 * Used where an answer is only READ (Snip results and chat): Copy and Share always hand over the original text.
 * Not used for text that will be pasted back into another app, where what is shown must be what is inserted.
 *
 * Wrap it in a `SelectionContainer` to make the text selectable. Links open in the browser when tapped; only http(s)
 * and mailto links exist (the parser drops every other kind).
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val blocks = remember(markdown) { MarkdownLite.parse(markdown) }
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    val quoteColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (block in blocks) {
            when (block) {
                is MdBlock.Paragraph ->
                    Text(block.spans.toAnnotated(linkColor, codeBackground), style = style, color = color)

                is MdBlock.Heading -> Text(
                    block.spans.toAnnotated(linkColor, codeBackground),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    },
                    color = color,
                )

                is MdBlock.Item -> Row(
                    modifier = Modifier.padding(start = (block.depth * 16).dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(block.marker, style = style, color = color, modifier = Modifier.widthIn(min = 20.dp))
                    Text(block.spans.toAnnotated(linkColor, codeBackground), style = style, color = color, modifier = Modifier.weight(1f))
                }

                is MdBlock.Quote -> Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                    Text(
                        block.spans.toAnnotated(linkColor, codeBackground),
                        style = style,
                        color = quoteColor,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Monospace and scrolls sideways instead of wrapping; no extra card, the panel around the answer is enough.
                is MdBlock.Code -> Text(
                    block.text,
                    style = AipbMono,
                    color = color,
                    softWrap = false,
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                )

                MdBlock.Rule -> HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

private fun List<MdSpan>.toAnnotated(linkColor: Color, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    for (span in this@toAnnotated) {
        val spanStyle = SpanStyle(
            fontWeight = if (span.bold) FontWeight.Bold else null,
            fontStyle = if (span.italic) FontStyle.Italic else null,
            fontFamily = if (span.code) FontFamily.Monospace else null,
            background = if (span.code) codeBackground else Color.Unspecified,
        )
        val link = span.link
        if (link != null) {
            val linkStyles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
            withLink(LinkAnnotation.Url(link, linkStyles)) { withStyle(spanStyle) { append(span.text) } }
        } else {
            withStyle(spanStyle) { append(span.text) }
        }
    }
}
