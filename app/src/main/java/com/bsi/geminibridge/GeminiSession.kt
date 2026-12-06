package com.bsi.geminibridge

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PageState(
    val loadingProgress: Int = 0,
    val status: PageStatus? = null,
    /** Set when the page could not load (no internet) or its renderer was restarted. */
    val loadError: String? = null,
)

/** Gemini's model options as last read from the page, and the one the user picked. */
data class ModeState(
    val loading: Boolean = false,
    val options: List<GeminiMode> = emptyList(),
    val preferred: String? = null,
    val error: String? = null,
)

/** The question in flight. Kept here so switching tabs does not cancel it. */
data class AskState(
    val running: Boolean = false,
    val step: String = "",
    /** Problems before anything was sent (page not ready, model list busy, ...). */
    val error: String? = null,
)

/** One question asked from the app and what came back, shown in the app's own chat view. */
data class GeminiTurn(
    val id: Long,
    val question: String,
    /** e.g. "6 records (JSON)"; null when no data went with the question. */
    val attached: String?,
    val answer: String? = null,
    val error: String? = null,
    /** Non-blocking note, e.g. the saved model was not available so another one answered. */
    val notice: String? = null,
    val pending: Boolean = true,
    /** Files that came with the answer (PDF documents, images, code) or were made from it. */
    val files: List<GeminiFile> = emptyList(),
)

/**
 * Owns the WebView that shows gemini.google.com. It lives as long as the activity, so
 * switching tabs keeps the session, the chat and any question in flight.
 *
 * It is a standard WebView: it does not hide that it is embedded in an app. Whether
 * Google lets you sign in inside it is Google's decision.
 */
@SuppressLint("SetJavaScriptEnabled")
class GeminiSession(
    private val context: Context,
    private val onFileChooser: (ValueCallback<Array<Uri>>) -> Unit,
) {
    /** Replaced if Android kills the page's renderer process (see onRenderProcessGone). */
    var webView: WebView = createWebView()
        private set

    // The WebView sits in its own frame so it can never paint outside its area
    // (older WebViews drew over the app's header while loading), and so it can be
    // swapped for a new one without the Compose host noticing.
    private val frame = FrameLayout(context).apply {
        clipChildren = true
        clipToPadding = true
        addView(webView, matchParent())
    }
    private var askJob: Job? = null
    private val _state = MutableStateFlow(PageState())
    val state: StateFlow<PageState> = _state
    private val _ask = MutableStateFlow(AskState())
    val ask: StateFlow<AskState> = _ask

    /** The question being typed. Kept here so it survives tab switches and clears after sending. */
    val draft = MutableStateFlow("")

    private val _turns = MutableStateFlow<List<GeminiTurn>>(emptyList())
    val turns: StateFlow<List<GeminiTurn>> = _turns

    /**
     * Gemini's page normally stays hidden behind the app's chat view (it must stay loaded to
     * work). It comes forward when you ask to see it or start signing in; the screen also
     * shows it whenever Google's sign-in page or a Gemini dialog needs a person.
     */
    private val _pageRequested = MutableStateFlow(false)
    val pageRequested: StateFlow<Boolean> = _pageRequested
    private val scope = MainScope()
    val automation = GeminiAutomation(
        webProvider = { webView },
        bridgeScript = context.assets.open("gemini_bridge.js").bufferedReader().use { it.readText() },
    )

    // The chosen model is remembered between launches and re-applied before each question,
    // because a new chat or a reload can put Gemini back on its default.
    private val prefs = context.getSharedPreferences("gemini", Context.MODE_PRIVATE)
    private val _modes = MutableStateFlow(ModeState(preferred = prefs.getString(KEY_LABEL, null)))
    val modes: StateFlow<ModeState> = _modes

    init {
        // Debug builds only: lets chrome://inspect attach to the page when a step breaks.
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        webView.loadUrl(HOME)
    }

    private fun matchParent() =
        FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

    private fun createWebView(): WebView {
        val view = WebView(context)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, true)
        }
        view.webViewClient = PageClient()
        view.webChromeClient = ChromeClient()
        view.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            onPageDownload(url, contentDisposition, mimeType)
        }
        return view
    }

    private inner class PageClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false // frames inside Gemini's own page
            val uri = request.url
            val scheme = uri.scheme ?: return true
            if (scheme != "http" && scheme != "https") {
                openOutside(context, uri)
                return true
            }
            // Google pages (Gemini, sign-in) stay inside; links in answers open in the browser.
            if (!isGoogleHost(uri.host)) {
                openOutside(context, uri)
                return true
            }
            return false
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            if (view !== webView) return
            _state.value = _state.value.copy(loadingProgress = 1, loadError = null)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (view !== webView) return
            CookieManager.getInstance().flush()
            _state.value = _state.value.copy(loadingProgress = 100)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (view !== webView || !request.isForMainFrame) return
            _state.value = _state.value.copy(
                loadingProgress = 100,
                loadError = "Can't reach Gemini (${error.description}). Check the internet connection, then tap reload.",
            )
        }

        // Android may kill the page's renderer to free memory. Without this the whole app
        // would be closed with it; instead a fresh WebView takes its place.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view !== webView) return true
            replaceWebView()
            return true
        }
    }

    private inner class ChromeClient : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (view !== webView) return
            _state.value = _state.value.copy(loadingProgress = newProgress)
        }

        // Only reached when you tap Gemini's own upload button; the app's attach
        // step hands the file to the page directly and never opens a picker.
        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            onFileChooser(filePathCallback)
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            request.deny() // no microphone or camera for the page
        }
    }

    private fun replaceWebView() {
        val old = webView
        askJob?.cancel()
        askJob = null
        if (_ask.value.running) {
            finishPendingTurn("The Gemini page was restarted. Ask again.")
            _ask.value = _ask.value.copy(running = false, step = "")
        }
        frame.removeView(old)
        old.destroy()
        webView = createWebView()
        frame.addView(webView, matchParent())
        _state.value = PageState(loadError = "The Gemini page was restarted to free memory.")
        webView.loadUrl(HOME)
    }

    /** Hands the WebView's frame to a new Compose host, taking it off the old one first. */
    fun takeView(): FrameLayout {
        (frame.parent as? ViewGroup)?.removeView(frame)
        return frame
    }

    suspend fun refreshStatus() {
        val before = _state.value.status
        val status = automation.status()
        _state.value = _state.value.copy(status = status)
        // Just finished signing in: hide the page again and go back to the chat view.
        if (status?.signedIn == true && before?.signedIn != true && _pageRequested.value) {
            _pageRequested.value = false
        }
        // The picker is back (page finished loading, or signed in): drop the "not on the page" note.
        if (status?.mode?.isNotBlank() == true && _modes.value.error == PICKER_MISSING) {
            _modes.value = _modes.value.copy(error = null)
        }
    }

    /** Reads the model options Gemini offers this account. */
    fun loadModes() {
        if (_modes.value.loading) return
        // Old options are dropped so nothing stale can be tapped while the list reloads.
        _modes.value = _modes.value.copy(loading = true, error = null, options = emptyList())
        scope.launch {
            automation.listModes()
                .onSuccess { _modes.value = _modes.value.copy(loading = false, options = it) }
                .onFailure { _modes.value = _modes.value.copy(loading = false, error = it.message) }
        }
    }

    /** Switches Gemini to [mode] now and remembers it for later questions. */
    fun chooseMode(mode: GeminiMode) {
        if (_ask.value.running || _modes.value.loading) return
        _modes.value = _modes.value.copy(loading = true, error = null)
        scope.launch {
            automation.selectMode(mode)
                .onSuccess { shown ->
                    prefs.edit().putString(KEY_ID, mode.id).putString(KEY_LABEL, mode.label)
                        .putString(KEY_SHOWN, shown).apply()
                    _modes.value = _modes.value.copy(loading = false, preferred = mode.label, options = emptyList())
                    refreshStatus()
                }
                .onFailure { _modes.value = _modes.value.copy(loading = false, error = it.message) }
        }
    }

    /**
     * Puts Gemini back on the remembered model if the page has drifted off it. If that model
     * is not available (e.g. signed out), the question still goes ahead on the current model
     * and a note says so, rather than every question failing.
     */
    private suspend fun applyPreferredMode(): String? {
        val id = prefs.getString(KEY_ID, null) ?: return null
        val label = prefs.getString(KEY_LABEL, null) ?: return null
        val shownNow = automation.status()?.mode ?: return null
        if (shownNow.isBlank() || shownNow == prefs.getString(KEY_SHOWN, null)) return null
        _ask.value = _ask.value.copy(step = "Switching Gemini to $label")
        return automation.selectMode(GeminiMode(id, label, "", selected = false, locked = false)).fold(
            onSuccess = { shown -> prefs.edit().putString(KEY_SHOWN, shown).apply(); null },
            onFailure = { "$label was not available (${it.message?.trimEnd('.')}), so this answer is from $shownNow." },
        )
    }

    /** Attach the file (if any), send the question, and publish the answer to [ask]. */
    fun showPage(show: Boolean) {
        _pageRequested.value = show
    }

    /** Hides the page again; if it was on Google's sign-in, that is cancelled and Gemini reloads. */
    fun hidePage() {
        _pageRequested.value = false
        val host = webView.url?.let { Uri.parse(it).host }
        if (host != GEMINI_HOST) webView.loadUrl(HOME)
    }

    /** Opens Google's sign-in for Gemini in the (now visible) page. */
    fun startSignIn() {
        if (_ask.value.running) return
        _pageRequested.value = true
        webView.loadUrl(SIGN_IN)
    }

    private fun updateTurn(id: Long, change: (GeminiTurn) -> GeminiTurn) {
        _turns.value = _turns.value.map { if (it.id == id) change(it) else it }
    }

    private fun finishPendingTurn(error: String) {
        _turns.value = _turns.value.map { if (it.pending) it.copy(pending = false, error = error) else it }
    }

    fun ask(question: String, file: GeminiAttachment?, attachedLabel: String?) {
        if (_ask.value.running) return
        if (_modes.value.loading) {
            _ask.value = _ask.value.copy(error = "Wait for the model list to finish, then send again.")
            return
        }
        _state.value.loadError?.let {
            _ask.value = _ask.value.copy(error = it)
            return
        }
        val id = System.nanoTime()
        _turns.value = _turns.value + GeminiTurn(id = id, question = question, attached = if (file != null) attachedLabel else null)
        if (draft.value.trim() == question) draft.value = ""
        _ask.value = _ask.value.copy(running = true, error = null, step = "")
        askJob = scope.launch {
            val notice = applyPreferredMode()
            ensureActive()
            val result = automation.ask(question, file) { step -> _ask.value = _ask.value.copy(step = step) }
            ensureActive() // stopped by the user: cancelAsk already set the state
            result
                .onSuccess { answer -> updateTurn(id) { it.copy(answer = answer, notice = notice, pending = false) } }
                .onFailure { e -> updateTurn(id) { it.copy(error = e.message ?: "Something went wrong.", notice = notice, pending = false) } }
            // Files that came with the answer. Still "running", so nothing else touches the page meanwhile.
            if (result.isSuccess) {
                _ask.value = _ask.value.copy(step = "Collecting files from the answer")
                runCatching { collectFiles(id, question) }
                ensureActive()
            }
            _ask.value = _ask.value.copy(running = false, step = "")
        }
    }

    /** Stops waiting (e.g. the page is stuck). Whatever Gemini already received stays in the chat. */
    fun cancelAsk() {
        askJob?.cancel()
        askJob = null
        finishPendingTurn("Stopped. You can ask again.")
        failPreparingFiles("Stopped.")
        _ask.value = _ask.value.copy(running = false, step = "")
    }

    /** Clears the app's chat view and starts a new chat in Gemini. */
    fun newChat() {
        if (_ask.value.running) return
        _turns.value = emptyList()
        clearFiles()
        _ask.value = AskState()
        scope.launch { automation.newChat() }
    }

    fun reload() {
        if (_ask.value.running) return
        if (webView.url.isNullOrBlank() || _state.value.loadError != null) webView.loadUrl(HOME) else webView.reload()
    }

    /** Back inside the page (e.g. out of sign-in). Never while a question is running. */
    fun goBackInPage(): Boolean {
        if (_ask.value.running || !webView.canGoBack()) return false
        webView.goBack()
        return true
    }

    fun signOut() {
        if (_ask.value.running) cancelAsk()
        _turns.value = emptyList()
        clearFiles()
        prefs.edit().remove(KEY_SHOWN).apply() // re-apply the saved model after the next sign-in
        WebStorage.getInstance().deleteAllData()
        webView.clearCache(true)
        // Reload only once the cookies are really gone, or the page may come back signed in.
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            webView.loadUrl(HOME)
        }
    }

    // ---- Files ----------------------------------------------------------------------------

    private val filesRoot = File(context.filesDir, "answers")

    private fun clearFiles() {
        scope.launch(Dispatchers.IO) { filesRoot.deleteRecursively() }
    }

    private fun updateFile(turnId: Long, fileId: Long, change: (GeminiFile) -> GeminiFile) {
        updateTurn(turnId) { t -> t.copy(files = t.files.map { if (it.id == fileId) change(it) else it }) }
    }

    private fun failPreparingFiles(reason: String) {
        _turns.value = _turns.value.map { t ->
            t.copy(files = t.files.map { if (it.status == FileStatus.PREPARING) it.copy(status = FileStatus.FAILED, error = reason) else it })
        }
    }

    /** Adds a card that says "Preparing", produces the bytes, writes them, marks it ready (or failed). */
    private suspend fun addFile(turnId: Long, name: String, mime: String, produce: suspend () -> ByteArray) {
        val fileId = System.nanoTime()
        updateTurn(turnId) { it.copy(files = it.files + GeminiFile(id = fileId, name = name, mime = mime)) }
        try {
            val bytes = produce()
            val target = uniqueFile(File(filesRoot, turnId.toString()), name)
            withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }
            updateFile(turnId, fileId) {
                it.copy(status = FileStatus.READY, path = target.absolutePath, sizeBytes = bytes.size.toLong(), name = target.name)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            updateFile(turnId, fileId) { it.copy(status = FileStatus.FAILED, error = "Stopped.") }
            throw e
        } catch (e: Exception) {
            updateFile(turnId, fileId) { it.copy(status = FileStatus.FAILED, error = e.message ?: "Could not get this file.") }
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        var n = 2
        val dot = name.lastIndexOf('.')
        while (f.exists()) {
            f = File(dir, if (dot > 0) "${name.substring(0, dot)} ($n)${name.substring(dot)}" else "$name ($n)")
            n++
        }
        return f
    }

    /** Text and code blocks first (instant), then images, then Canvas documents as PDF. */
    private suspend fun collectFiles(turnId: Long, question: String) {
        val offers = automation.offers(question) ?: return
        if (offers.isEmpty) return
        offers.code.forEachIndexed { n, block ->
            val (ext, mime) = CodeFiles.typeOf(block.label, block.text)
            addFile(turnId, CodeFiles.nameFor(ext, n + 1, offers.code.size), mime) { block.text.toByteArray(Charsets.UTF_8) }
        }
        offers.images.forEachIndexed { n, (index, alt) ->
            _ask.value = _ask.value.copy(step = "Copying image ${n + 1} of ${offers.images.size}")
            val base = alt.ifBlank { if (offers.images.size > 1) "Gemini image ${n + 1}" else "Gemini image" }
            addFile(turnId, FileNames.safe(base, "png"), "image/png") { automation.grabImage(question, index) }
        }
        offers.canvases.forEach { (index, title) ->
            _ask.value = _ask.value.copy(step = "Getting \"$title\" as PDF from Gemini")
            addFile(turnId, FileNames.safe(title, "pdf"), "application/pdf") { automation.exportCanvasPdf(question, index) }
        }
    }

    /** Makes a PDF of an answer (for replies that are plain text, like most reports). */
    fun saveAnswerAsPdf(turnId: Long) {
        val turn = _turns.value.firstOrNull { it.id == turnId } ?: return
        val answer = turn.answer ?: return
        val model = _state.value.status?.mode
        scope.launch {
            addFile(turnId, FileNames.safe("Gemini answer ${FileNames.stamp()}", "pdf"), "application/pdf") {
                withContext(Dispatchers.Default) {
                    val tmp = File.createTempFile("answer", ".pdf", context.cacheDir)
                    try {
                        AnswerPdf.write(tmp, turn.question, answer, model)
                        tmp.readBytes()
                    } finally {
                        tmp.delete()
                    }
                }
            }
        }
    }

    /** Tries a failed file again (Canvas PDF exports can time out). */
    fun retryFiles(turnId: Long) {
        if (_ask.value.running) return
        val turn = _turns.value.firstOrNull { it.id == turnId } ?: return
        updateTurn(turnId) { t -> t.copy(files = t.files.filter { it.status != FileStatus.FAILED }) }
        _ask.value = _ask.value.copy(running = true, step = "Collecting files from the answer", error = null)
        askJob = scope.launch {
            val have = _turns.value.firstOrNull { it.id == turnId }?.files?.map { it.name }?.toSet().orEmpty()
            val offers = automation.offers(turn.question)
            if (offers != null) {
                offers.canvases.forEach { (index, title) ->
                    val name = FileNames.safe(title, "pdf")
                    if (name !in have) addFile(turnId, name, "application/pdf") { automation.exportCanvasPdf(turn.question, index) }
                }
                offers.images.forEachIndexed { n, (index, alt) ->
                    val name = FileNames.safe(alt.ifBlank { if (offers.images.size > 1) "Gemini image ${n + 1}" else "Gemini image" }, "png")
                    if (name !in have) addFile(turnId, name, "image/png") { automation.grabImage(turn.question, index) }
                }
            }
            _ask.value = _ask.value.copy(running = false, step = "")
        }
    }

    /**
     * A download Gemini's page started itself (only possible while the page is shown).
     * blob:/data: files are copied into the latest answer; web links open in the browser.
     */
    private fun onPageDownload(url: String, contentDisposition: String?, mimeType: String?) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            openOutside(context, Uri.parse(url))
            return
        }
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val turnId = _turns.value.lastOrNull()?.id ?: System.nanoTime().also { id ->
            _turns.value = _turns.value + GeminiTurn(id = id, question = "File from Gemini's page", attached = null, answer = "", pending = false)
        }
        scope.launch {
            addFile(turnId, FileNames.safe(name.substringBeforeLast('.'), name.substringAfterLast('.', "")), mimeType ?: "application/octet-stream") {
                automation.grabUrl(url).second
            }
        }
    }

    fun destroy() {
        scope.cancel()
        takeView()
        frame.removeView(webView)
        webView.destroy()
    }

    companion object {
        // hl=en pins Gemini's interface (not its answers) to English, which the page script relies on.
        const val HOME = "https://gemini.google.com/app?hl=en"
        private const val SIGN_IN =
            "https://accounts.google.com/ServiceLogin?hl=en&continue=https%3A%2F%2Fgemini.google.com%2Fapp%3Fhl%3Den"
        const val GEMINI_HOST = "gemini.google.com"
        private const val KEY_ID = "mode_id"
        private const val KEY_LABEL = "mode_label"
        private const val KEY_SHOWN = "mode_shown"

        // Exact Google domains only: "google.evil.com" must not count as Google.
        private val GOOGLE_HOST = Regex(
            """(^|\.)(google\.(com|[a-z]{2}|co\.[a-z]{2}|com\.[a-z]{2})|gstatic\.com|googleusercontent\.com|googleapis\.com|youtube\.com|gemini\.google)$"""
        )

        fun isGoogleHost(host: String?): Boolean = host != null && GOOGLE_HOST.containsMatchIn(host.lowercase())

        private fun openOutside(context: Context, uri: Uri) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: ActivityNotFoundException) {
                // nothing on the phone can open it
            }
        }
    }
}
