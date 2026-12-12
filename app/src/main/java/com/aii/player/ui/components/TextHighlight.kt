package com.aii.player.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.aii.player.ui.theme.HighlightRed
import com.aii.player.ui.theme.VideoRed

/**
 * Highlights every case-insensitive occurrence of [query] inside [text] in vivid red.
 * Used across both the main Search overlay and the compact Link search picker.
 */
fun buildHighlightedText(
    text: String,
    query: String,
    baseColor: Color,
    highlightColor: Color = HighlightRed
): AnnotatedString {
    val needle = query.trim()
    if (needle.isEmpty() || text.isEmpty()) {
        return AnnotatedString(text)
    }

    val isAlreadyRed = baseColor == VideoRed || baseColor == HighlightRed
    val matchStyle = SpanStyle(
        color = highlightColor,
        fontWeight = FontWeight.ExtraBold,
        background = if (isAlreadyRed) highlightColor.copy(alpha = 0.22f) else Color.Transparent
    )

    return buildAnnotatedString {
        var cursor = 0
        while (cursor < text.length) {
            val idx = text.indexOf(needle, startIndex = cursor, ignoreCase = true)
            if (idx < 0) {
                append(text.substring(cursor))
                break
            }
            if (idx > cursor) {
                append(text.substring(cursor, idx))
            }
            val end = idx + needle.length
            pushStyle(matchStyle)
            append(text.substring(idx, end))
            pop()
            cursor = end
        }
    }
}
