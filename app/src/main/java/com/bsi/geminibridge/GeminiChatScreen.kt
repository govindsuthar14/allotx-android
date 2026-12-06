package com.bsi.geminibridge

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import java.io.File

private const val GEMINI_APP_PACKAGE = "com.google.android.apps.bard"

private val Green = Color(0xFF1B8A4B)
private val Amber = Color(0xFFB7791F)
private val Rose = Color(0xFFC0392B)

/**
 * A ready-made chat screen for a [GeminiSession]: your own question box and answer bubbles,
 * with files, sign-in, model choice and Gemini's page kept hidden.
 *
 * @param attachment called when a question is sent; returns the data to send with it (or null).
 *   Pass null to hide the "attach" switch altogether.
 * @param attachmentLabel text next to the switch while it is on, e.g. "Attach 6 records".
 * @param composerExtras optional extra controls of your own, shown beside the model chip
 *   (e.g. a format or date-range chooser that changes what [attachment] returns).
 *
 * The screen is the app's own chat view. Gemini's page stays loaded underneath (it has to,
 * to do the work) but hidden; it comes forward only to sign in, when a Gemini dialog needs a
 * person, or when you ask to see it from the menu.
 */
@Composable
fun GeminiChatScreen(
    session: GeminiSession,
    onSaveFile: (GeminiFile) -> Unit,
    attachment: (() -> GeminiAttachment?)? = null,
    attachmentLabel: String = "Attach data",
    title: String = "Ask Gemini",
    placeholder: String = "Ask Gemini",
    emptyTitle: String = "Ask Gemini",
    emptySubtitle: String? = null,
    suggestions: List<String> = emptyList(),
    composerExtras: @Composable RowScope.() -> Unit = {},
) {
    val holder = session
    val context = LocalContext.current
    val page by holder.state.collectAsState()
    val askState by holder.ask.collectAsState()
    val modes by holder.modes.collectAsState()
    val turns by holder.turns.collectAsState()
    val pageRequested by holder.pageRequested.collectAsState()
    val prompt by holder.draft.collectAsState()

    var attach by rememberSaveable { mutableStateOf(true) }
    var skipSignIn by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var modeMenuOpen by remember { mutableStateOf(false) }

    // Keep the status line current while this tab is open.
    LaunchedEffect(Unit) {
        while (true) {
            holder.refreshStatus()
            delay(2_000)
        }
    }

    val status = page.status
    val running = askState.running
    val signedIn = status?.signedIn == true
    val onSignInPage = status?.host?.startsWith("accounts.") == true
    val needsPerson = onSignInPage || status?.dialog == true
    val showPage = pageRequested || needsPerson
    val willAttach = attach && attachment != null

    fun send() {
        if (running || prompt.isBlank()) return
        val file = if (willAttach) attachment?.invoke() else null
        holder.ask(prompt.trim(), file, file?.name)
    }

    // navigationBarsPadding: in an edge-to-edge app without its own bottom bar, the question box
    // would otherwise sit under the phone's navigation bar. Hosts that already consumed the
    // insets (e.g. a Scaffold) get no extra space from it.
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        // Header
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                SessionBadge(page, onSignInPage)
            }
            IconButton(onClick = { holder.newChat() }, enabled = !running && !showPage) {
                Icon(Icons.Outlined.AddComment, contentDescription = "New chat")
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!signedIn && !running) {
                        DropdownMenuItem(text = { Text("Sign in to Gemini") }, onClick = { menuOpen = false; holder.startSignIn() })
                    }
                    DropdownMenuItem(
                        text = { Text(if (showPage) "Hide Gemini's page" else "Show Gemini's page") },
                        enabled = !needsPerson,
                        onClick = { menuOpen = false; holder.showPage(!showPage) },
                    )
                    DropdownMenuItem(
                        text = { Text("Reload page") },
                        enabled = !running,
                        onClick = { menuOpen = false; holder.reload() },
                    )
                    DropdownMenuItem(
                        text = { Text("Send to Gemini app instead") },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            val file = if (willAttach) attachment?.invoke() else null
                            shareToGeminiApp(context, prompt.trim(), file)
                        },
                    )
                    if (signedIn) {
                        DropdownMenuItem(text = { Text("Sign out of Gemini") }, onClick = { menuOpen = false; holder.signOut() })
                    }
                }
            }
        }

        if (page.loadingProgress in 1..99) {
            LinearProgressIndicator(progress = { page.loadingProgress / 100f }, modifier = Modifier.fillMaxWidth())
        } else {
            HorizontalDivider()
        }

        if (showPage) {
            PageBanner(
                text = when {
                    onSignInPage -> "Sign in with your Google account. This page hides again once you're signed in."
                    status?.dialog == true -> "Gemini is asking something on its page. Answer it and the app carries on."
                    else -> "This is Gemini's own page. The app normally keeps it hidden."
                },
                action = if (onSignInPage) "Cancel" else "Hide",
                actionEnabled = status?.dialog != true,
                onAction = { holder.hidePage() },
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            // Always attached and laid out (a detached or hidden WebView stops running the page).
            AndroidView(
                factory = { holder.takeView() },
                onRelease = { (it.parent as? android.view.ViewGroup)?.removeView(it) },
                modifier = Modifier.fillMaxSize().clipToBounds(),
            )
            if (!showPage) {
                ChatView(
                    turns = turns,
                    // Offered before the conversation starts; afterwards the menu still has "Sign in".
                    showSignIn = status != null && !signedIn && !skipSignIn && turns.isEmpty(),
                    emptyTitle = emptyTitle,
                    emptySubtitle = emptySubtitle,
                    suggestions = suggestions,
                    step = askState.step,
                    onSignIn = { holder.startSignIn() },
                    onSkipSignIn = { skipSignIn = true },
                    onSuggestion = { holder.draft.value = it },
                    onStop = { holder.cancelAsk() },
                    onShowPage = { holder.showPage(true) },
                    running = running,
                    onSaveFile = onSaveFile,
                    onAnswerPdf = { holder.saveAnswerAsPdf(it) },
                    onRetryFiles = { holder.retryFiles(it) },
                    // Opaque and touch-absorbing, so the page underneath is neither seen nor tapped.
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                )
            }
        }

        if (!showPage) {
            Composer(
                prompt = prompt,
                onPrompt = { holder.draft.value = it },
                running = running,
                askError = askState.error,
                modes = modes,
                modeMenuOpen = modeMenuOpen,
                onModeMenu = { open -> modeMenuOpen = open; if (open) holder.loadModes() },
                onPickMode = { modeMenuOpen = false; holder.chooseMode(it) },
                onRetryModes = { holder.loadModes() },
                shownMode = status?.mode?.takeIf { it.isNotBlank() } ?: modes.preferred,
                attach = attach,
                onAttach = { attach = it },
                canAttach = attachment != null,
                attachmentLabel = attachmentLabel,
                placeholder = placeholder,
                extras = composerExtras,
                onSend = { send() },
            )
        }
    }
}

@Composable
private fun PageBanner(text: String, action: String, actionEnabled: Boolean, onAction: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAction, enabled = actionEnabled) { Text(action) }
        }
    }
}

@Composable
private fun ChatView(
    turns: List<GeminiTurn>,
    showSignIn: Boolean,
    emptyTitle: String,
    emptySubtitle: String?,
    suggestions: List<String>,
    step: String,
    onSignIn: () -> Unit,
    onSkipSignIn: () -> Unit,
    onSuggestion: (String) -> Unit,
    onStop: () -> Unit,
    onShowPage: () -> Unit,
    running: Boolean,
    onSaveFile: (GeminiFile) -> Unit,
    onAnswerPdf: (Long) -> Unit,
    onRetryFiles: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val last = turns.lastOrNull()
    // Follow the conversation: scroll to the newest turn as it is added and answered.
    LaunchedEffect(turns.size, last?.answer, last?.error, last?.pending, last?.files?.size) {
        val count = listState.layoutInfo.totalItemsCount
        if (turns.isNotEmpty() && count > 0) listState.animateScrollToItem(count - 1)
    }
    // The sign-in card arrives once the page reports "not signed in"; keep it in view.
    LaunchedEffect(showSignIn) {
        if (showSignIn && turns.isEmpty()) listState.scrollToItem(0)
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showSignIn) {
            item(key = "signin") { SignInCard(onSignIn = onSignIn, onSkip = onSkipSignIn) }
        }
        if (turns.isEmpty()) {
            item(key = "empty") { EmptyChat(emptyTitle, emptySubtitle, suggestions, onSuggestion) }
        }
        items(turns, key = { it.id }) { turn ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QuestionBubble(turn)
                AnswerBubble(
                    turn = turn,
                    step = step,
                    running = running,
                    onStop = onStop,
                    onCopy = { turn.answer?.let { copy(context, it) } },
                    onShare = { turn.answer?.let { shareText(context, it) } },
                    onShowPage = onShowPage,
                    onOpenFile = { openFile(context, it) },
                    onSaveFile = onSaveFile,
                    onShareFile = { shareFile(context, it) },
                    onAnswerPdf = { onAnswerPdf(turn.id) },
                    onRetryFiles = { onRetryFiles(turn.id) },
                )
            }
        }
    }
}

@Composable
private fun SignInCard(onSignIn: () -> Unit, onSkip: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Sign in to use your Gemini plan",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                "Sign in once with your Google account. Your plan's models (Pro included, if you have it) " +
                    "then appear in the model list, and data can go as a file. Google's page is shown " +
                    "only while you sign in.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onSignIn) { Text("Sign in") }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onSkip) { Text("Use without signing in") }
            }
        }
    }
}

@Composable
private fun EmptyChat(title: String, subtitle: String?, suggestions: List<String>, onSuggestion: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Icon(
                Icons.Outlined.AutoAwesome, contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(18.dp).size(36.dp),
            )
        }
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        subtitle?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.size(4.dp))
        suggestions.forEach { s ->
            SuggestionChip(onClick = { onSuggestion(s) }, label = { Text(s) })
        }
    }
}

@Composable
private fun QuestionBubble(turn: GeminiTurn) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp),
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(turn.question, color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium)
                turn.attached?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Icon(
                            Icons.Outlined.AttachFile, contentDescription = null, modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
        }
    }
}

@Composable
private fun AnswerBubble(
    turn: GeminiTurn,
    step: String,
    running: Boolean,
    onStop: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onShowPage: () -> Unit,
    onOpenFile: (GeminiFile) -> Unit,
    onSaveFile: (GeminiFile) -> Unit,
    onShareFile: (GeminiFile) -> Unit,
    onAnswerPdf: () -> Unit,
    onRetryFiles: () -> Unit,
) {
    // Plain background and border, no Card: a clipped Card of uneven corners stops receiving
    // taps deep inside very tall answers (seen with a ~900-word reply).
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, shape)
            .border(1.dp, MaterialTheme.colorScheme.surfaceVariant, shape)
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Gemini", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            if (turn.answer != null && !turn.pending) {
                // Actions sit at the top so long reports don't need scrolling to reach them.
                IconButton(onClick = onAnswerPdf) { Icon(Icons.Outlined.PictureAsPdf, contentDescription = "Save answer as PDF") }
                IconButton(onClick = onCopy) { Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy answer") }
                IconButton(onClick = onShare) { Icon(Icons.Outlined.Share, contentDescription = "Share answer") }
            }
        }
        if (turn.files.isNotEmpty()) {
            Column(Modifier.padding(top = 2.dp, bottom = 8.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                turn.files.forEach { f ->
                    FileCard(f, onOpen = { onOpenFile(f) }, onSave = { onSaveFile(f) }, onShare = { onShareFile(f) })
                }
                if (turn.files.any { it.status == FileStatus.FAILED }) {
                    TextButton(onClick = onRetryFiles, enabled = !running) { Text("Retry files") }
                }
            }
        }
        when {
            turn.pending -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    step.ifBlank { "Working" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onStop) { Text("Stop") }
            }
            turn.answer != null -> SelectionContainer {
                Text(
                    turn.answer,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(end = 8.dp, top = 2.dp),
                )
            }
            else -> Column(Modifier.padding(end = 8.dp)) {
                Text(turn.error ?: "No answer.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onShowPage) { Text("Show Gemini's page") }
            }
        }
        turn.notice?.let {
            Text(it, color = Amber, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, end = 8.dp))
        }
    }
}

/** One file from an answer: what it is, and Open / Download / Share once it is ready. */
@Composable
private fun FileCard(file: GeminiFile, onOpen: () -> Unit, onSave: () -> Unit, onShare: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when {
                    file.mime == "application/pdf" -> Icons.Outlined.PictureAsPdf
                    file.mime.startsWith("image/") -> Icons.Outlined.Image
                    file.mime.startsWith("text/") || file.mime.contains("json") -> Icons.Outlined.Description
                    else -> Icons.Outlined.InsertDriveFile
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    when (file.status) {
                        FileStatus.PREPARING -> "Preparing"
                        FileStatus.READY -> FileNames.sizeLabel(file.sizeBytes)
                        FileStatus.FAILED -> file.error ?: "Failed"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (file.status == FileStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (file.status) {
                FileStatus.PREPARING -> CircularProgressIndicator(Modifier.padding(12.dp).size(18.dp), strokeWidth = 2.dp)
                FileStatus.READY -> {
                    IconButton(onClick = onOpen) { Icon(Icons.Outlined.OpenInNew, contentDescription = "Open ${file.name}") }
                    IconButton(onClick = onSave) { Icon(Icons.Outlined.Download, contentDescription = "Download ${file.name}") }
                    IconButton(onClick = onShare) { Icon(Icons.Outlined.Share, contentDescription = "Share ${file.name}") }
                }
                FileStatus.FAILED -> Unit
            }
        }
    }
}

@Composable
private fun Composer(
    prompt: String,
    onPrompt: (String) -> Unit,
    running: Boolean,
    askError: String?,
    modes: ModeState,
    modeMenuOpen: Boolean,
    onModeMenu: (Boolean) -> Unit,
    onPickMode: (GeminiMode) -> Unit,
    onRetryModes: () -> Unit,
    shownMode: String?,
    attach: Boolean,
    onAttach: (Boolean) -> Unit,
    canAttach: Boolean,
    attachmentLabel: String,
    placeholder: String,
    extras: @Composable RowScope.() -> Unit,
    onSend: () -> Unit,
) {
    Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
            listOfNotNull(askError, modes.error?.takeIf { !modeMenuOpen }).forEach {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ModelChip(
                        shown = shownMode,
                        switching = modes.loading && !modeMenuOpen,
                        enabled = !running,
                        onClick = { onModeMenu(true) },
                    )
                    ModelMenu(
                        expanded = modeMenuOpen,
                        state = modes,
                        onDismiss = { onModeMenu(false) },
                        onRetry = onRetryModes,
                        onPick = onPickMode,
                    )
                }
                extras()
            }
            if (canAttach) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = attach, onCheckedChange = onAttach, enabled = !running)
                    Spacer(Modifier.width(8.dp))
                    Text(if (attach) attachmentLabel else "Don't attach data", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = onPrompt,
                    placeholder = { Text(placeholder) },
                    maxLines = 4,
                    enabled = !running,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = onSend,
                    enabled = !running && !modes.loading && prompt.isNotBlank(),
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send to Gemini")
                }
            }
        }
    }
}

@Composable
private fun ModelChip(shown: String?, switching: Boolean, enabled: Boolean, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        enabled = enabled && !switching,
        label = {
            Text(
                if (switching) "Switching model" else "Model: ${shown ?: "Gemini"}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            if (switching) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            else Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
        },
        trailingIcon = { Icon(Icons.Outlined.ArrowDropDown, contentDescription = "Choose model") },
    )
}

/** The options are read from Gemini's own picker, so they match the signed-in plan. */
@Composable
private fun ModelMenu(
    expanded: Boolean,
    state: ModeState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onPick: (GeminiMode) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        when {
            state.loading && state.options.isEmpty() -> DropdownMenuItem(
                text = { Text("Reading Gemini's models") },
                leadingIcon = { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) },
                enabled = false,
                onClick = {},
            )
            state.options.isEmpty() -> DropdownMenuItem(
                text = { Text(state.error ?: "No models found. Tap to try again.") },
                onClick = onRetry,
            )
            else -> {
                state.options.forEach { m ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(m.label, fontWeight = FontWeight.SemiBold)
                                val sub = listOf(m.model, if (m.locked) "not in this account's plan" else "")
                                    .filter { it.isNotBlank() }.joinToString(" · ")
                                if (sub.isNotBlank()) {
                                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        leadingIcon = {
                            when {
                                m.selected -> Icon(Icons.Outlined.Check, contentDescription = "Current")
                                m.locked -> Icon(Icons.Outlined.Lock, contentDescription = "Locked")
                                else -> Spacer(Modifier.size(24.dp))
                            }
                        },
                        enabled = !m.locked,
                        onClick = { onPick(m) },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = {
                        Text(
                            "Locked options need a Gemini plan that includes them. Sign in to use your plan's models.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    enabled = false,
                    onClick = {},
                )
            }
        }
    }
}

@Composable
private fun SessionBadge(page: PageState, onSignInPage: Boolean) {
    val s = page.status
    val (label, color) = when {
        page.loadError != null && page.loadError.startsWith("Can't reach") -> "Can't reach Gemini. Reload from the menu" to Rose
        page.loadError != null -> "Page restarted, loading again" to Amber
        onSignInPage -> "Signing in" to MaterialTheme.colorScheme.primary
        page.loadingProgress in 1..99 && s == null -> "Loading Gemini" to MaterialTheme.colorScheme.onSurfaceVariant
        s == null -> "Gemini page not ready" to MaterialTheme.colorScheme.onSurfaceVariant
        s.generating -> "Gemini is answering" to MaterialTheme.colorScheme.primary
        s.signedIn && s.hasEditor -> "Signed in, ready" to Green
        s.hasEditor -> "Not signed in, limited Gemini" to Amber
        else -> "Not signed in" to Rose
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = color, modifier = Modifier.size(8.dp)) {}
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun fileUri(context: Context, file: GeminiFile) =
    FileProvider.getUriForFile(context, "${context.packageName}.geminifiles", File(file.path!!))

private fun openFile(context: Context, file: GeminiFile) {
    if (file.path == null || !File(file.path).exists()) {
        Toast.makeText(context, "That file is no longer available", Toast.LENGTH_SHORT).show()
        return
    }
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(fileUri(context, file), file.mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(view, "Open ${file.name}"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "No app on this phone can open ${file.name}", Toast.LENGTH_SHORT).show()
    }
}

private fun shareFile(context: Context, file: GeminiFile) {
    if (file.path == null || !File(file.path).exists()) {
        Toast.makeText(context, "That file is no longer available", Toast.LENGTH_SHORT).show()
        return
    }
    val uri = fileUri(context, file)
    val send = Intent(Intent.ACTION_SEND).setType(file.mime).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(file.name, uri)
    context.startActivity(Intent.createChooser(send, "Share ${file.name}"))
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Gemini answer", text))
    Toast.makeText(context, "Answer copied", Toast.LENGTH_SHORT).show()
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share answer"))
}

/**
 * Hands the question and the data file to the Gemini app through Android's share sheet.
 * The answer then appears in the Gemini app, under your own signed-in account.
 */
private fun shareToGeminiApp(context: Context, prompt: String, file: GeminiAttachment?) {
    if (prompt.isBlank() && file == null) {
        Toast.makeText(context, "Type a question or add employee data first", Toast.LENGTH_SHORT).show()
        return
    }
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
    if (prompt.isNotBlank()) send.putExtra(Intent.EXTRA_TEXT, prompt)
    if (file != null) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, file.name).apply { writeText(file.text) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.geminifiles", out)
        send.putExtra(Intent.EXTRA_STREAM, uri)
        send.clipData = ClipData.newRawUri(file.name, uri)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent(send).setPackage(GEMINI_APP_PACKAGE))
    } catch (e: ActivityNotFoundException) {
        context.startActivity(Intent.createChooser(send, "Send to"))
    }
}
