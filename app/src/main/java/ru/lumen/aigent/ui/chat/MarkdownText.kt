package ru.lumen.aigent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Лёгкий Markdown-рендер для чата: заголовки, **жирный**, *курсив*, `код`,
 * блоки кода, списки, ссылки. Без внешних библиотек.
 */
data class MdBlock(val text: AnnotatedString, val isCodeBlock: Boolean = false)

private data class InlineRules(val codeColor: Color, val linkColor: Color)

@Composable
fun MarkdownText(markdown: String, modifier: Modifier = Modifier) {
    val blocks = remember(markdown) { parseBlocks(markdown) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    SelectionContainer {
        Column(modifier) {
            blocks.forEach { b ->
                if (b.isCodeBlock) {
                    Text(
                        b.text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .background(codeBg, RoundedCornerShape(6.dp))
                            .padding(8.dp),
                    )
                } else {
                    Text(b.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

private fun parseBlocks(md: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = md.lines()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        when {
            line.trimStart().startsWith("```") -> {
                val lang = line.trim().removePrefix("```")
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    code.appendLine(lines[i]); i++
                }
                i++ // закрывающая ```
                out += MdBlock(AnnotatedString(code.toString().trimEnd()), isCodeBlock = true)
            }
            line.startsWith("#") -> {
                val level = line.takeWhile { it == '#' }.length
                val text = line.dropWhile { it == '#' }.trim()
                val size = when (level) {
                    1 -> 22f; 2 -> 19f; else -> 16f
                }
                out += MdBlock(
                    buildAnnotatedString {
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = size.sp))
                        append(inline(text))
                        pop()
                    }
                )
                i++
            }
            line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> {
                val sb = StringBuilder()
                while (i < lines.size && (lines[i].trimStart().startsWith("- ") || lines[i].trimStart().startsWith("* "))) {
                    sb.append("• ").appendLine(lines[i].trimStart().drop(2))
                    i++
                }
                out += MdBlock(inline(sb.toString().trimEnd()))
            }
            line.trimStart().matches(Regex("\\d+\\. .*")) -> {
                val sb = StringBuilder()
                while (i < lines.size && lines[i].trimStart().matches(Regex("\\d+\\. .*"))) {
                    val num = lines[i].trimStart().takeWhile { it.isDigit() }
                    sb.append("$num. ").appendLine(lines[i].trimStart().dropWhile { !it.isWhitespace() }.trim())
                    i++
                }
                out += MdBlock(inline(sb.toString().trimEnd()))
            }
            else -> {
                val sb = StringBuilder()
                while (i < lines.size && lines[i].isNotBlank() &&
                    !lines[i].trimStart().startsWith("```") &&
                    !lines[i].startsWith("#") &&
                    !lines[i].trimStart().startsWith("- ")
                ) { sb.appendLine(lines[i]); i++ }
                if (sb.isNotEmpty()) out += MdBlock(inline(sb.toString().trimEnd()))
                else i++
            }
        }
    }
    return out
}

/** Инлайн-разметка: **bold**, *italic*, `code`, [текст](url). */
private fun inline(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) -> {
                val end = s.indexOf("**", i + 2)
                if (end > 0) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(s.substring(i + 2, end)); pop(); i = end + 2
                } else { append(s[i]); i++ }
            }
            s.startsWith("`", i) -> {
                val end = s.indexOf("`", i + 1)
                if (end > 0) {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace))
                    append(s.substring(i + 1, end)); pop(); i = end + 1
                } else { append(s[i]); i++ }
            }
            s.startsWith("[", i) -> {
                val close = s.indexOf("]", i)
                if (close > 0 && close + 1 < s.length && s[close + 1] == '(') {
                    val urlEnd = s.indexOf(')', close + 2)
                    if (urlEnd > 0) {
                        pushStyle(SpanStyle(color = Color(0xFF38BDF8), textDecoration = TextDecoration.Underline))
                        append(s.substring(i + 1, close)); pop()
                        i = urlEnd + 1
                    } else { append(s[i]); i++ }
                } else { append(s[i]); i++ }
            }
            else -> {
                // *italic* — одиночная звёздочка
                if (s[i] == '*' && i + 1 < s.length && s[i + 1] != '*' && s[i + 1] != ' ') {
                    val end = s.indexOf('*', i + 1)
                    if (end > 0) {
                        pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                        append(s.substring(i + 1, end)); pop(); i = end + 1
                    } else { append(s[i]); i++ }
                } else { append(s[i]); i++ }
            }
        }
    }
}
