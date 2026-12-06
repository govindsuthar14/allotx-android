package com.bsi.geminibridge

import android.net.Uri
import android.util.Base64
import android.webkit.WebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

data class PageStatus(
    val url: String = "",
    val signedIn: Boolean = false,
    val signInVisible: Boolean = false,
    val hasEditor: Boolean = false,
    val generating: Boolean = false,
    val responses: Int = 0,
    /** What Gemini's model picker currently shows, e.g. "Auto" or "Pro". */
    val mode: String = "",
    /** Gemini is showing a dialog that needs a person (e.g. first-time terms). */
    val dialog: Boolean = false,
    /** Host of the page now showing, e.g. "gemini.google.com" or "accounts.google.com". */
    val host: String = "",
)

/** Files an answer offers: Canvas documents, generated images, code/text blocks. */
data class FileOffers(
    val canvases: List<Pair<Int, String>>,
    val images: List<Pair<Int, String>>,
    val code: List<CodeOffer>,
) {
    val isEmpty: Boolean get() = canvases.isEmpty() && images.isEmpty() && code.isEmpty()
}

data class CodeOffer(val index: Int, val label: String, val text: String)

/** One option in Gemini's model picker, read from the page (so it matches the account's plan). */
data class GeminiMode(
    val id: String,
    val label: String,
    val model: String,
    val selected: Boolean,
    val locked: Boolean,
)

/**
 * Drives the Gemini page in the WebView: attach the data file, type the question,
 * press send, then read the reply back once Gemini stops writing.
 *
 * Every step is a short synchronous call into gemini_bridge.js followed by polling,
 * because evaluateJavascript cannot wait for the page's own async work.
 */
class NoReplyException(message: String) : IllegalStateException(message)

/** Gemini's generic failure replies: short, and nothing else in them. */
internal fun isGeminiFailureReply(text: String): Boolean {
    val t = text.trim().lowercase()
    if (t.isEmpty() || t.length > 200) return false
    return listOf(
        "something went wrong", "i encountered an error", "please try your request again",
        "having a hard time fulfilling your request",
    ).any { it in t }
}

const val PICKER_MISSING = "Gemini's model picker is not on the page. Sign in, or wait for the page to load."

class GeminiAutomation(private val webProvider: () -> WebView, private val bridgeScript: String) {

    private companion object {
        const val NO_REPLY_MS = 75_000L
        const val NO_REPLY_WITH_FILE_MS = 60_000L
        const val EVAL_TIMEOUT_MS = 10_000L
        const val MAX_PASTE_CHARS = 30_000
        const val CHUNK_CHARS = 400_000
    }

    /** Runs JS in the page. Gives up after 10 s: a page that is navigating may never answer. */
    private suspend fun eval(code: String): Any? = withContext(Dispatchers.Main) {
        withTimeoutOrNull(EVAL_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                try {
                    webProvider().evaluateJavascript(code) { raw -> if (cont.isActive) cont.resume(decode(raw)) }
                } catch (e: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    /** Host of the page now showing, read on the main thread. */
    private suspend fun currentHost(): String? = withContext(Dispatchers.Main) {
        webProvider().url?.let { Uri.parse(it).host?.lowercase() }
    }

    private fun decode(raw: String?): Any? {
        if (raw == null || raw == "null" || raw == "undefined") return null
        return try { JSONTokener(raw).nextValue() } catch (e: Exception) { raw }
    }

    /**
     * Installs the bridge if the page lost it (navigation, reload), then runs one call.
     * Only ever on gemini.google.com itself: the bridge can hand the employee data to the
     * page, so it must never run on any other site that ends up in the WebView.
     */
    private suspend fun call(expr: String): String {
        if (currentHost() != GeminiSession.GEMINI_HOST) return "not-gemini"
        eval(bridgeScript)
        return eval("window.__gb ? ($expr) : 'no-bridge'")?.toString() ?: "null"
    }

    private fun js(s: String) = JSONObject.quote(s)

    private suspend fun waitFor(timeoutMs: Long, stepMs: Long = 500, check: suspend () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return true
            delay(stepMs)
        }
        return check()
    }

    suspend fun status(): PageStatus? {
        val host = currentHost()
        if (host != null && host != GeminiSession.GEMINI_HOST) {
            // Google's sign-in pages (or anything else): nothing to read, and no script runs there.
            return PageStatus(url = host, host = host, signInVisible = host.startsWith("accounts."))
        }
        return try {
            val o = JSONObject(call("__gb.status()"))
            PageStatus(
                url = o.optString("url"),
                signedIn = o.optBoolean("signedIn"),
                signInVisible = o.optBoolean("signInVisible"),
                hasEditor = o.optBoolean("hasEditor"),
                generating = o.optBoolean("generating"),
                responses = o.optInt("responses"),
                mode = o.optString("mode"),
                dialog = o.optBoolean("dialog"),
                host = host ?: "",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Opens Gemini's model picker, reads every option, closes it again. */
    suspend fun listModes(): Result<List<GeminiMode>> = runCatching {
        openModes()
        val o = JSONObject(call("__gb.listModes()"))
        call("__gb.closeModes()")
        val arr = o.optJSONArray("items") ?: error("Gemini's model list was empty.")
        (0 until arr.length()).map { i ->
            val m = arr.getJSONObject(i)
            GeminiMode(
                id = m.optString("id"),
                label = m.optString("label"),
                model = m.optString("model"),
                selected = m.optBoolean("selected"),
                locked = m.optBoolean("locked"),
            )
        }
    }

    /** Switches Gemini to [mode]; returns what the picker shows afterwards. */
    suspend fun selectMode(mode: GeminiMode): Result<String> = runCatching {
        openModes()
        when (call("__gb.pickMode(${js(mode.id)}, ${js(mode.label)})")) {
            "locked" -> error("${mode.label} is not included in this Google account's plan.")
            "not-found" -> error("Gemini no longer offers ${mode.label}. Open the model list again.")
        }
        delay(900)
        call("__gb.closeModes()")
        call("__gb.currentMode()")
    }

    private suspend fun openModes() {
        val r = call("__gb.openModes()")
        if (r == "no-picker") error(PICKER_MISSING)
        // The options render a moment after the picker opens.
        if (!waitFor(5_000, 250) { call("__gb.listModes()").contains("\"id\"") }) {
            call("__gb.closeModes()")
            error("Gemini's model list did not open.")
        }
    }

    /** What the reply to [question] offers as files. */
    suspend fun offers(question: String): FileOffers? = try {
        val o = JSONObject(call("__gb.offers(${js(question.take(60))})"))
        val canv = o.optJSONArray("canvases")
        val imgs = o.optJSONArray("images")
        val code = o.optJSONArray("code")
        FileOffers(
            canvases = (0 until (canv?.length() ?: 0)).map { canv!!.getJSONObject(it).let { c -> c.getInt("index") to c.optString("title") } },
            images = (0 until (imgs?.length() ?: 0)).map { imgs!!.getJSONObject(it).let { c -> c.getInt("index") to c.optString("alt") } },
            code = (0 until (code?.length() ?: 0)).map {
                code!!.getJSONObject(it).let { c -> CodeOffer(c.getInt("index"), c.optString("label"), c.optString("text")) }
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Presses Export, then PDF, on a Canvas document and returns the PDF Gemini sends back. */
    suspend fun exportCanvasPdf(question: String, index: Int): ByteArray {
        val head = js(question.take(60))
        when (call("__gb.openExport($head, $index)")) {
            "ok" -> Unit
            "no-export" -> error("This document has no Export button.")
            else -> error("The document is no longer on Gemini's page.")
        }
        delay(1_000)
        if (!waitFor(6_000, 400) { call("__gb.chooseExportPdf()") == "ok" }) {
            call("__gb.closeModes()")
            error("Gemini offered no PDF export for this document.")
        }
        var info: JSONObject? = null
        waitFor(40_000, 700) {
            val r = call("__gb.takeCapture(${js("application/pdf")})")
            if (r.startsWith("{")) info = JSONObject(r)
            info != null
        }
        val found = info ?: error("Gemini did not send the PDF. Try again.")
        return pull(found.getString("id"), found.getInt("size"))
    }

    /** Copies a generated image from the page as PNG. */
    suspend fun grabImage(question: String, index: Int): ByteArray {
        val r = call("__gb.grabImage(${js(question.take(60))}, $index)")
        if (!r.startsWith("{")) error("Could not copy the image from Gemini's page.")
        val o = JSONObject(r)
        return pull(o.getString("id"), o.getInt("size"))
    }

    /** A download the page itself started (blob: or data: URL). Returns its type and bytes. */
    suspend fun grabUrl(url: String): Pair<String, ByteArray> {
        val token = call("__gb.grabUrl(${js(url)})")
        var state = ""
        waitFor(30_000, 500) {
            state = call("__gb.grabState(${js(token)})")
            state != "pending"
        }
        if (!state.startsWith("{")) error("Could not copy the file from Gemini's page.")
        val o = JSONObject(state)
        return o.optString("mime", "application/octet-stream") to pull(o.getString("id"), o.getInt("size"))
    }

    /** Reads a stored file out of the page in chunks, then frees it there. */
    private suspend fun pull(id: String, size: Int): ByteArray {
        val sb = StringBuilder(size)
        while (sb.length < size) {
            val part = call("__gb.chunk(${js(id)}, ${sb.length}, $CHUNK_CHARS)")
            if (part.isEmpty() || part == "null" || part == "not-gemini" || part == "no-bridge") {
                error("The file was lost while copying it from Gemini's page.")
            }
            sb.append(part)
        }
        call("__gb.release(${js(id)})")
        return Base64.decode(sb.toString(), Base64.DEFAULT)
    }

    /** New chat, then waits until the page really shows an empty one (not the old chat's box). */
    private suspend fun openFreshChat(): Boolean {
        newChat()
        delay(800)
        return waitFor(20_000, 700) { status()?.let { it.hasEditor && it.responses == 0 } == true }
    }

    suspend fun newChat() {
        call("__gb.newChat()")
        // Logged out, Gemini asks to confirm clearing the chat; answer that one known question.
        waitFor(3_000, 400) { call("__gb.confirmNewChat()") == "confirmed" }
    }

    suspend fun ask(prompt: String, attachment: GeminiAttachment?, onStep: (String) -> Unit): Result<String> = runCatching {
        val st = status() ?: error("The Gemini page has not loaded yet. Wait a moment and try again.")
        if (!st.hasEditor) {
            error(
                if (st.signInVisible || !st.signedIn) "Sign in to Gemini in the page above first."
                else "The Gemini page is still loading."
            )
        }
        if (st.generating) error("Gemini is still answering the previous question.")

        val first = attempt(prompt, attachment, st.signedIn, onStep)
        if (!isGeminiFailureReply(first)) return@runCatching first

        // Gemini's own "something went wrong" reply: one more try in a fresh chat.
        onStep("Gemini reported an error, trying once more in a new chat")
        val second = if (openFreshChat()) attempt(prompt, attachment, status()?.signedIn == true, onStep) else first
        if (!isGeminiFailureReply(second)) return@runCatching second

        // Still Gemini's generic refusal: report it as a failure, not as an answer.
        error(
            "Gemini could not answer this (it replied: \"${second.trim().take(120)}\"). " +
                if (st.signedIn) "Ask again in a moment."
                else "Without sign-in Gemini often fails when data is sent. Sign in and ask again."
        )
    }

    private suspend fun attempt(prompt: String, attachment: GeminiAttachment?, signedIn: Boolean, onStep: (String) -> Unit): String {
        if (attachment == null) return send(prompt, onStep, NO_REPLY_MS)

        // Logged-out Gemini shows the file but never answers a message that carries one,
        // so without sign-in the data goes into the message itself.
        if (!signedIn) {
            onStep("Not signed in, so the data goes into the message (files need sign-in)")
            return send(pasted(prompt, attachment), onStep, NO_REPLY_MS)
        }

        onStep("Attaching ${attachment.name}")
        if (!attachFile(attachment)) {
            onStep("Could not attach the file, adding the data to the message instead")
            return send(pasted(prompt, attachment), onStep, NO_REPLY_MS)
        }
        return try {
            send(prompt, onStep, NO_REPLY_WITH_FILE_MS)
        } catch (e: NoReplyException) {
            // One retry in a fresh chat, with the data pasted instead of attached.
            onStep("Gemini did not reply to the file, trying again with the data in the message")
            if (!openFreshChat()) throw e
            send(pasted(prompt, attachment), onStep, NO_REPLY_MS)
        }
    }

    private fun pasted(prompt: String, a: GeminiAttachment): String {
        if (a.inline.length > MAX_PASTE_CHARS) {
            error(
                "Too much data to paste into the message (${a.inline.length / 1000}k characters). " +
                    "Sign in so the app can attach it as a file, or ask about fewer records."
            )
        }
        return withData(prompt, a)
    }

    // One line, and says plainly that the data is here: a question that mentions an
    // "attached" file otherwise makes Gemini look for one and fail.
    private fun withData(prompt: String, a: GeminiAttachment) =
        "$prompt (Note: the data is included right here in this message as JSON, not as a separate file.) " +
            "Data from ${a.name}: ${a.inline}"

    /** Type, press send, and wait for the reply. */
    private suspend fun send(message: String, onStep: (String) -> Unit, noReplyMs: Long): String {
        call("__gb.markSeen()")

        onStep("Typing your question")
        val typed = call("__gb.setPrompt(${js(message)})")
        if (typed != "ok") error("Could not find Gemini's message box ($typed).")

        onStep("Waiting for Gemini to accept the message")
        // Gemini registers new text a moment after it is set; pressing Send at once can do nothing.
        delay(800)
        if (!waitFor(90_000) { call("__gb.canSend()") == "yes" }) error("Gemini's send button stayed disabled.")
        val head = js(message.take(60))
        var sent = false
        for (attempt in 1..3) {
            if (call("__gb.send()") != "ok") error("Could not press Gemini's send button.")
            if (waitFor(6_000) { call("__gb.wasSent($head)") == "yes" }) { sent = true; break }
            delay(1_000)
        }
        if (!sent) error("Gemini did not take the message. Check the page, then ask again.")

        onStep("Gemini is writing the answer")
        return readAnswer(message, noReplyMs)
    }

    private suspend fun attachFile(a: GeminiAttachment): Boolean {
        val opened = call("__gb.openUploadMenu()")
        if (opened == "no-button") return false
        if (opened != "ready" && !waitFor(6_000) { call("__gb.hasFileInput()") == "yes" }) return false

        val b64 = Base64.encodeToString(a.bytes, Base64.NO_WRAP)
        if (call("__gb.setFile(${js(a.name)}, ${js(a.mime)}, ${js(b64)})") != "ok") return false

        val name = js(a.name)
        if (!waitFor(12_000) { call("__gb.attachmentState($name)") != "none" }) return false
        if (waitFor(30_000) { call("__gb.attachmentState($name)") == "ready" }) return true
        // Upload never finished (seen when not signed in): take the file out again so the
        // message is not sent with a stuck attachment, and let the caller paste the data instead.
        call("__gb.removeAttachments()")
        delay(800)
        return false
    }

    /**
     * Done when the reply to [message] exists, the Stop button is gone, and the text has
     * held still for 3 polls.
     */
    private suspend fun readAnswer(message: String, noReplyMs: Long): String {
        val head = js(message.take(60))
        var previous = ""
        var stable = 0
        val start = System.currentTimeMillis()
        val end = start + 5 * 60_000
        while (System.currentTimeMillis() < end) {
            delay(1_000)
            val o = try { JSONObject(call("__gb.read($head)")) } catch (e: Exception) { continue }
            val fresh = o.optInt("fresh")
            val generating = o.optBoolean("generating")
            val text = o.optString("text")
            val done = fresh > 0 && !generating && text.isNotBlank()
            stable = if (done && text == previous) stable + 1 else 0
            if (stable >= 3) return text
            previous = text
            if (fresh == 0 && !generating && System.currentTimeMillis() - start > noReplyMs) {
                throw NoReplyException("Gemini did not start replying. The message may not have gone through; check the page, then ask again.")
            }
        }
        if (previous.isNotBlank()) return previous
        error("Gemini did not finish answering within 5 minutes.")
    }
}
