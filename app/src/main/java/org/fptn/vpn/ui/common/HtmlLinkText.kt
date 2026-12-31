package org.fptn.vpn.ui.common

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fptn.vpn.utils.openUrlSafely

/**
 * Renders an HTML string (as produced by `Html.fromHtml(..., FROM_HTML_MODE_LEGACY)`) with
 * clickable links. Compose's own HTML parser keeps the text inside the Compose focus system,
 * so the yellow focus highlight, font scale and single line spacing work exactly like the rest
 * of the UI, and D-pad navigation is not trapped inside a native TextView.
 */
@Composable
fun HtmlLinkText(
    html: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    padding: PaddingValues = PaddingValues(0.dp),
    bold: Boolean = false,
) {
    val annotated = remember(html) { AnnotatedString.fromHtml(html) }
    val firstUrl = remember(annotated) {
        annotated.getLinkAnnotations(0, annotated.length)
            .firstNotNullOfOrNull { range -> (range.item as? LinkAnnotation.Url)?.url }
    }
    val context = LocalContext.current
    val effectiveFontSize = if (fontSize != TextUnit.Unspecified) fontSize else 14.sp
    val effectiveLineHeight = if (effectiveFontSize.value >= 16f) 22.sp else 17.sp
    Text(
        text = annotated,
        modifier = modifier
            .padding(padding)
            .tvFocusHighlight(cornerRadius = 8.dp)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown
                    && (event.key == Key.Enter
                            || event.key == Key.NumPadEnter
                            || event.key == Key.DirectionCenter)
                    && firstUrl != null
                ) {
                    context.openUrlSafely(firstUrl)
                    true
                } else {
                    false
                }
            }
            .focusable(),
        style = TextStyle(
            color = color,
            fontSize = effectiveFontSize,
            lineHeight = effectiveLineHeight,
            fontWeight = if (bold) FontWeight.Bold else null,
        ),
    )
}
