package com.bsi.geminibridge

import org.json.JSONArray
import org.json.JSONObject

/**
 * The data that goes with a question. [text] is the file Gemini receives when signed in;
 * [inline] is the same data on one line, pasted into the message when a file can't be used
 * (not signed in, or the upload failed). Build it with [json] or [text].
 */
data class GeminiAttachment(val name: String, val mime: String, val text: String, val inline: String) {
    val bytes: ByteArray get() = text.toByteArray(Charsets.UTF_8)

    companion object {
        /** Any JSON your app produces (object or array). The file gets it indented, the paste compact. */
        fun json(name: String, json: String): GeminiAttachment {
            val t = json.trim()
            val pretty = runCatching { if (t.startsWith("[")) JSONArray(t).toString(2) else JSONObject(t).toString(2) }.getOrDefault(t)
            val compact = runCatching { if (t.startsWith("[")) JSONArray(t).toString() else JSONObject(t).toString() }
                .getOrDefault(t.replace(Regex("""\s*\n\s*"""), " "))
            return GeminiAttachment(withExtension(name, "json"), "application/json", pretty, compact)
        }

        /** Plain text, CSV, Markdown... The paste form joins lines with " | ". */
        fun text(name: String, text: String, mime: String = "text/plain"): GeminiAttachment =
            GeminiAttachment(name, mime, text, text.trim().replace(Regex("""\s*\n\s*"""), " | "))

        private fun withExtension(name: String, ext: String) = if (name.endsWith(".$ext", ignoreCase = true)) name else "$name.$ext"
    }
}
