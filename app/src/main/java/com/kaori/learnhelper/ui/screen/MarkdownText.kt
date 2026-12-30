package com.kaori.learnhelper.ui.screen

import android.graphics.Paint
import android.graphics.Typeface
import android.text.method.LinkMovementMethod
import android.widget.TextView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.linkify.LinkifyPlugin

private data class MermaidNode(val id: String, val label: String)
private data class MermaidEdge(val from: String, val to: String, val label: String)

@Composable
private fun rememberMarkwon(context: android.content.Context): Markwon = remember(context) {
    Markwon.builder(context)
        .usePlugin(StrikethroughPlugin.create())
        .usePlugin(TablePlugin.create(context))
        .usePlugin(LinkifyPlugin.create())
        .build()
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium
) {
    val context = LocalContext.current
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    val markwon = rememberMarkwon(context)
    val blocks = remember(text) { splitMermaidBlocks(preprocessLatex(text)) }
    if (blocks.none { it.second != null }) {
        val prepared = blocks.joinToString("") { it.first }
        val spanned = remember(prepared) { markwon.toMarkdown(prepared) }
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                TextView(ctx).apply {
                    movementMethod = LinkMovementMethod.getInstance()
                    setTextIsSelectable(true)
                    textSize = style.fontSize.value
                    setTextColor(textColor)
                    setLinkTextColor(linkColor)
                    typeface = Typeface.DEFAULT
                }
            },
            update = { tv ->
                tv.setTextColor(textColor)
                tv.setLinkTextColor(linkColor)
                tv.textSize = style.fontSize.value
                markwon.setParsedMarkdown(tv, spanned)
            }
        )
    } else {
        Column(modifier = modifier) {
            blocks.forEach { (md, mermaid) ->
                if (md.isNotBlank()) {
                    val spanned = remember(md) { markwon.toMarkdown(md) }
                    AndroidView(
                        modifier = Modifier.fillMaxWidth(),
                        factory = { ctx ->
                            TextView(ctx).apply {
                                movementMethod = LinkMovementMethod.getInstance()
                                setTextIsSelectable(true)
                                textSize = style.fontSize.value
                                setTextColor(textColor)
                                setLinkTextColor(linkColor)
                            }
                        },
                        update = { tv ->
                            tv.setTextColor(textColor)
                            tv.setLinkTextColor(linkColor)
                            markwon.setParsedMarkdown(tv, spanned)
                        }
                    )
                }
                if (mermaid != null) {
                    MermaidDiagram(mermaid, style)
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
fun StreamingMarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyMedium
) {
    val context = LocalContext.current
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    val markwon = rememberMarkwon(context)
    val (stableText, tailText) = remember(text) { splitForStreaming(text) }
    val preparedStable = remember(stableText) { preprocessLatex(stableText) }
    val spanned = remember(preparedStable) { markwon.toMarkdown(preparedStable) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextView(ctx).apply {
                movementMethod = LinkMovementMethod.getInstance()
                setTextIsSelectable(false)
                textSize = style.fontSize.value
                setTextColor(textColor)
                setLinkTextColor(linkColor)
                typeface = Typeface.DEFAULT
            }
        },
        update = { tv ->
            tv.setTextColor(textColor)
            tv.setLinkTextColor(linkColor)
            if (tailText.isEmpty()) {
                markwon.setParsedMarkdown(tv, spanned)
            } else {
                val combined = android.text.SpannableStringBuilder(spanned)
                combined.append(preprocessLatex(tailText))
                tv.text = combined
            }
        }
    )
}

@Composable
private fun MermaidDiagram(source: String, style: TextStyle) {
    val lines = source.lines().map { it.trim() }.filter { it.isNotBlank() }
    val nodes = LinkedHashMap<String, MermaidNode>()
    val edges = mutableListOf<MermaidEdge>()
    val edgeRegex = Regex("""([A-Za-z0-9_]+)\s*(?:\[(.*?)\])?\s*(?:-->|---|==>)\s*(?:\|(.*?)\|\s*)?([A-Za-z0-9_]+)\s*(?:\[(.*?)\])?""")
    lines.forEach { line ->
        val m = edgeRegex.find(line)
        if (m != null) {
            val fromId = m.groupValues[1]
            val fromLabel = m.groupValues[2].ifBlank { fromId }
            val edgeLabel = m.groupValues[3]
            val toId = m.groupValues[4]
            val toLabel = m.groupValues[5].ifBlank { toId }
            nodes.putIfAbsent(fromId, MermaidNode(fromId, fromLabel.trim('"', ' ')))
            nodes.putIfAbsent(toId, MermaidNode(toId, toLabel.trim('"', ' ')))
            edges += MermaidEdge(fromId, toId, edgeLabel)
        }
    }
    if (nodes.isEmpty()) {
        Text(
            source,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(10.dp),
            style = style.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = (style.fontSize.value * 0.9f).sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    val primary = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surfaceVariant
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)).padding(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            val nodeList = nodes.values.toList()
            nodeList.forEachIndexed { index, node ->
                Column(
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                ) {
                    Text(node.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                if (index < nodeList.size - 1) {
                    val edge = edges.firstOrNull { it.from == node.id }
                    Text(
                        " ${edge?.label?.let { "[$it] " } ?: ""}→ ",
                        color = primary,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
        val paint = remember(textColor) {
            Paint().apply {
                color = textColor.toArgb()
                textSize = 24f
                isAntiAlias = true
            }
        }
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            if (nodes.size <= 12) {
                val cx = size.width / 2
                val cy = size.height / 2
                val radius = size.minDimension * 0.35f
                val positions = nodes.keys.toList().mapIndexed { i, id ->
                    val angle = (2 * Math.PI * i / nodes.size).toFloat()
                    id to Offset(cx + radius * 1.8f * kotlin.math.cos(angle), cy + radius * kotlin.math.sin(angle))
                }.toMap()
                edges.forEach { edge ->
                    val a = positions[edge.from]
                    val b = positions[edge.to]
                    if (a != null && b != null) drawLine(primary.copy(alpha = 0.5f), a, b, strokeWidth = 3f)
                }
                positions.forEach { (_, pos) ->
                    drawCircle(primary, 12f, pos)
                }
            }
        }
    }
}

private fun splitMermaidBlocks(text: String): List<Pair<String, String?>> {
    val regex = Regex("```mermaid\\s*\\n?(.*?)```", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    val result = mutableListOf<Pair<String, String?>>()
    var last = 0
    regex.findAll(text).forEach { match ->
        if (match.range.first > last) result += text.substring(last, match.range.first) to null
        result += "" to match.groupValues[1].trim()
        last = match.range.last + 1
    }
    if (last < text.length) result += text.substring(last) to null
    if (result.isEmpty()) result += text to null
    return result
}

/** Lightweight safe LaTeX-to-readable-text conversion for local rendering without extra native libs. */
private fun preprocessLatex(input: String): String {
    var s = input
    val greek = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε",
        "theta" to "θ", "lambda" to "λ", "mu" to "μ", "pi" to "π", "rho" to "ρ",
        "sigma" to "σ", "tau" to "τ", "phi" to "φ", "omega" to "ω", "Delta" to "Δ",
        "Sigma" to "Σ", "Omega" to "Ω", "times" to "×", "div" to "÷", "pm" to "±",
        "le" to "≤", "ge" to "≥", "neq" to "≠", "approx" to "≈", "infty" to "∞",
        "rightarrow" to "→", "leftarrow" to "←", "Rightarrow" to "⇒", "sum" to "∑",
        "int" to "∫", "partial" to "∂", "degree" to "°", "circ" to "°"
    )
    s = Regex("""\\frac\{([^{}]+)\}\{([^{}]+)\}""").replace(s) { "(${it.groupValues[1]})/(${it.groupValues[2]})" }
    s = Regex("""\\sqrt\{([^{}]+)\}""").replace(s) { "√(${it.groupValues[1]})" }
    s = Regex("""\\text\{([^{}]+)\}""").replace(s) { it.groupValues[1] }
    s = Regex("""\\([A-Za-z]+)""").replace(s) { m -> greek[m.groupValues[1]] ?: m.groupValues[1] }
    val sup = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵',
        '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹', '+' to '⁺', '-' to '⁻',
        'n' to 'ⁿ', 'i' to 'ⁱ', 'x' to 'ˣ', 'y' to 'ʸ'
    )
    val sub = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅',
        '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉', '+' to '₊', '-' to '₋',
        'a' to 'ₐ', 'e' to 'ₑ', 'o' to 'ₒ', 'x' to 'ₓ', 'n' to 'ₙ', 'i' to 'ᵢ'
    )
    s = Regex("""\^\{([^{}]+)\}""").replace(s) { m -> m.groupValues[1].map { sup[it] ?: it }.joinToString("") }
    s = Regex("""_\{([^{}]+)\}""").replace(s) { m -> m.groupValues[1].map { sub[it] ?: it }.joinToString("") }
    s = Regex("""\$([^$\n]+)\$""").replace(s) { m -> "`${m.groupValues[1]}`" }
    return s
}

private fun splitForStreaming(text: String): Pair<String, String> {
    if (text.length < 80) return "" to text
    val fenceCount = text.indices.count {
        it + 2 < text.length && text[it] == '`' && text[it + 1] == '`' && text[it + 2] == '`' &&
            (it == 0 || text[it - 1] == '\n')
    }
    if (fenceCount % 2 != 0) {
        val lastFence = text.lastIndexOf("\n```")
        if (lastFence > 0) {
            val boundary = text.lastIndexOf("\n\n", lastFence)
            if (boundary > 0) return text.substring(0, boundary) to text.substring(boundary)
        }
        return "" to text
    }
    val lastDoubleNewline = text.lastIndexOf("\n\n")
    if (lastDoubleNewline > text.length / 3) {
        return text.substring(0, lastDoubleNewline) to text.substring(lastDoubleNewline)
    }
    val lastNewline = text.lastIndexOf('\n')
    if (lastNewline > text.length / 3) return text.substring(0, lastNewline) to text.substring(lastNewline)
    return "" to text
}
