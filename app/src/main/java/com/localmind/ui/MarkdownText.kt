package com.localmind.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localmind.ui.theme.CodeTextStyle

private sealed interface MdBlock {
    data class Prose(val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
}

/** Lightweight Markdown: fenced code, headings, bullets, **bold**, *italic*, `inline code`. */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseBlocks(text) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Prose -> Text(
                    text = remember(block.text, codeBg) { inlineMarkdown(block.text, codeBg) },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                is MdBlock.Code -> CodeBlock(block.language, block.code)
            }
        }
    }
}

@Composable
private fun CodeBlock(language: String, code: String) {
    val clipboard = LocalClipboardManager.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp),
            ) {
                Text(
                    text = language.ifBlank { "code" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { clipboard.setText(AnnotatedString(code)) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code", modifier = Modifier.size(16.dp))
                }
            }
            Text(
                text = code,
                fontFamily = FontFamily.Monospace,
                style = CodeTextStyle,
                color = MaterialTheme.colorScheme.onSurface,
                softWrap = false,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
            )
        }
    }
}

private fun parseBlocks(text: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val prose = StringBuilder()
    var code: StringBuilder? = null
    var lang = ""
    fun flushProse() {
        val t = prose.toString().trim('\n')
        if (t.isNotBlank()) blocks += MdBlock.Prose(t)
        prose.clear()
    }
    text.lines().forEach { line ->
        val fence = line.trimStart().startsWith("```")
        when {
            fence && code == null -> {
                flushProse()
                lang = line.trimStart().removePrefix("```").trim()
                code = StringBuilder()
            }
            fence && code != null -> {
                blocks += MdBlock.Code(lang, code.toString().trimEnd('\n'))
                code = null
            }
            code != null -> code!!.append(line).append('\n')
            else -> prose.append(line).append('\n')
        }
    }
    code?.let { blocks += MdBlock.Code(lang, it.toString().trimEnd('\n')) } // unterminated while streaming
    flushProse()
    return blocks
}

private val headingRegex = Regex("^(#{1,6})\\s+(.*)$")
private val bulletRegex = Regex("^(\\s*)[-*+]\\s+(.*)$")

private fun inlineMarkdown(src: String, codeBg: Color): AnnotatedString = buildAnnotatedString {
    src.lines().forEachIndexed { index, raw ->
        if (index > 0) append('\n')
        val heading = headingRegex.find(raw)
        if (heading != null) {
            val level = heading.groupValues[1].length
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontSize = if (level <= 2) 19.sp else 17.sp)) {
                appendInline(heading.groupValues[2], codeBg)
            }
            return@forEachIndexed
        }
        val bullet = bulletRegex.find(raw)
        if (bullet != null) {
            append(bullet.groupValues[1])
            append("•  ")
            appendInline(bullet.groupValues[2], codeBg)
        } else {
            appendInline(raw, codeBg)
        }
    }
}

private fun AnnotatedString.Builder.appendInline(s: String, codeBg: Color) {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) -> {
                val end = s.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(s.substring(i + 2, end)) }
                    i = end + 2
                } else {
                    append("**"); i += 2
                }
            }
            s[i] == '`' -> {
                val end = s.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 14.sp)) {
                        append(s.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append('`'); i++
                }
            }
            s[i] == '*' && i + 1 < s.length && s[i + 1] != ' ' -> {
                val end = s.indexOf('*', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.substring(i + 1, end)) }
                    i = end + 1
                } else {
                    append('*'); i++
                }
            }
            else -> {
                append(s[i]); i++
            }
        }
    }
}
