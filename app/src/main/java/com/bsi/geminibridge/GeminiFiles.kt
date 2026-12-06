package com.bsi.geminibridge

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

enum class FileStatus { PREPARING, READY, FAILED }

/** A file that came with (or was made from) one answer. [path] is set once it is READY. */
data class GeminiFile(
    val id: Long,
    val name: String,
    val mime: String,
    val status: FileStatus = FileStatus.PREPARING,
    val path: String? = null,
    val sizeBytes: Long = 0,
    val error: String? = null,
)

object FileNames {
    private val BAD = Regex("""[\\/:*?"<>|\u0000-\u001f]+""")

    /** Safe for every file system, short enough for a card, extension kept. */
    fun safe(base: String, ext: String): String {
        val cleaned = BAD.replace(base, " ").replace(Regex("""\s+"""), " ").trim().trim('.')
        val stem = cleaned.take(60).ifBlank { "file" }
        return if (ext.isBlank()) stem else "$stem.$ext"
    }

    fun stamp(now: LocalDateTime = LocalDateTime.now()): String = now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"))

    fun sizeLabel(bytes: Long): String = when {
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024 -> "${bytes / 1024} KB"
        else -> "$bytes bytes"
    }
}

/** Picks a file type for a code block from Gemini's label, or from the text itself. */
object CodeFiles {
    private val BY_LABEL = mapOf(
        "csv" to ("csv" to "text/csv"), "tsv" to ("tsv" to "text/tab-separated-values"),
        "json" to ("json" to "application/json"), "python" to ("py" to "text/x-python"),
        "javascript" to ("js" to "text/javascript"), "js" to ("js" to "text/javascript"),
        "typescript" to ("ts" to "text/plain"), "html" to ("html" to "text/html"),
        "xml" to ("xml" to "text/xml"), "sql" to ("sql" to "text/plain"),
        "markdown" to ("md" to "text/markdown"), "md" to ("md" to "text/markdown"),
        "yaml" to ("yaml" to "text/plain"), "yml" to ("yaml" to "text/plain"),
        "kotlin" to ("kt" to "text/plain"), "java" to ("java" to "text/plain"),
        "bash" to ("sh" to "text/plain"), "shell" to ("sh" to "text/plain"), "sh" to ("sh" to "text/plain"),
        "css" to ("css" to "text/css"), "text" to ("txt" to "text/plain"), "plaintext" to ("txt" to "text/plain"),
    )

    /** Returns (extension, mime type). */
    fun typeOf(label: String, text: String): Pair<String, String> {
        BY_LABEL[label.trim().lowercase()]?.let { return it }
        val t = text.trim()
        if ((t.startsWith("{") || t.startsWith("[")) && runCatching { if (t.startsWith("{")) JSONObject(t) else JSONArray(t) }.isSuccess) {
            return "json" to "application/json"
        }
        if (t.startsWith("<!doctype html", ignoreCase = true) || t.startsWith("<html", ignoreCase = true)) return "html" to "text/html"
        if (t.startsWith("<?xml")) return "xml" to "text/xml"
        val lines = t.lines().filter { it.isNotBlank() }
        if (lines.size >= 2) {
            // A header with commas, and every row with at least as many (an unquoted comma in
            // the last column, like "No call, no show", only adds more).
            val commas = lines.map { separators(it, ',') }
            if (commas.first() >= 1 && commas.all { it >= commas.first() }) return "csv" to "text/csv"
            val tabs = lines.map { separators(it, '\t') }
            if (tabs.first() >= 1 && tabs.all { it >= tabs.first() }) return "tsv" to "text/tab-separated-values"
        }
        return "txt" to "text/plain"
    }

    /** Separators outside double quotes. */
    private fun separators(line: String, sep: Char): Int {
        var quoted = false
        var n = 0
        for (ch in line) {
            if (ch == '"') quoted = !quoted else if (ch == sep && !quoted) n++
        }
        return n
    }

    /** A readable name: "data" for tables, "code" for the rest, numbered when there are several. */
    fun nameFor(ext: String, number: Int, total: Int): String {
        val base = when (ext) {
            "csv", "tsv", "json" -> "Gemini data"
            "md", "txt", "html" -> "Gemini text"
            else -> "Gemini code"
        }
        return FileNames.safe(if (total > 1) "$base $number" else base, ext)
    }
}

/**
 * Writes an answer as an A4 PDF: title, date and model, the question, then the answer text,
 * paginated on whole lines with "Page x of y" footers.
 */
object AnswerPdf {
    private const val PAGE_W = 595 // A4 in PostScript points
    private const val PAGE_H = 842
    private const val MARGIN = 48f
    private const val FOOTER = 28f

    fun write(target: File, question: String, answer: String, model: String?, now: LocalDateTime = LocalDateTime.now()) {
        val width = (PAGE_W - 2 * MARGIN).toInt()
        val title = paint(18f, bold = true, color = Color.rgb(14, 124, 123))
        val meta = paint(9f, color = Color.rgb(90, 100, 110))
        val label = paint(10f, bold = true, color = Color.rgb(20, 32, 43))
        val body = paint(11f, color = Color.rgb(20, 32, 43))

        val metaText = buildString {
            append("Prepared ").append(now.format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")))
            if (!model.isNullOrBlank()) append("  ·  Gemini ").append(model)
        }
        val header = listOf(
            layout("Gemini answer", title, width),
            layout(metaText, meta, width),
            layout("Question", label, width),
            layout(question, body, width),
            layout("Answer", label, width),
        )
        val gaps = listOf(4f, 18f, 4f, 16f, 6f)
        val headerHeight = header.sumOf { it.height.toDouble() }.toFloat() + gaps.sum()
        val text = layout(answer.ifBlank { "(empty answer)" }, body, width)

        // Page breaks fall between lines, never through one.
        val contentH = PAGE_H - 2 * MARGIN - FOOTER
        val starts = mutableListOf(0)
        var pageTop = 0f
        var avail = contentH - headerHeight
        for (line in 0 until text.lineCount) {
            val bottom = text.getLineBottom(line).toFloat()
            if (bottom - pageTop > avail && line > starts.last()) {
                starts.add(line)
                pageTop = text.getLineTop(line).toFloat()
                avail = contentH
            }
        }

        val doc = PdfDocument()
        try {
            starts.forEachIndexed { pageIndex, firstLine ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageIndex + 1).create())
                val c = page.canvas
                var y = MARGIN
                if (pageIndex == 0) {
                    header.forEachIndexed { i, l ->
                        c.save(); c.translate(MARGIN, y); l.draw(c); c.restore()
                        y += l.height + gaps[i]
                    }
                }
                val lastLine = if (pageIndex + 1 < starts.size) starts[pageIndex + 1] - 1 else text.lineCount - 1
                val top = text.getLineTop(firstLine).toFloat()
                val bottom = text.getLineBottom(lastLine).toFloat()
                c.save()
                c.clipRect(MARGIN, y, PAGE_W - MARGIN, y + (bottom - top))
                c.translate(MARGIN, y - top)
                text.draw(c)
                c.restore()
                val footer = "Page ${pageIndex + 1} of ${starts.size}"
                c.drawText(footer, PAGE_W - MARGIN - meta.measureText(footer), PAGE_H - MARGIN + 10f, meta)
                doc.finishPage(page)
            }
            target.parentFile?.mkdirs()
            target.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun paint(size: Float, bold: Boolean = false, color: Int) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun layout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1f)
            .build()
}
