package com.allotx.ipo

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CandlestickChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import com.bsi.geminibridge.GeminiChatScreen
import com.bsi.geminibridge.GeminiFileSaver
import com.bsi.geminibridge.GeminiSession

private val SlateProDarkScheme = darkColorScheme(
    primary = Color(0xFF6366F1),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E293B),
    onPrimaryContainer = Color(0xFFE2E8F0),
    secondary = Color(0xFF10B981),
    secondaryContainer = Color(0xFF162036),
    onSecondaryContainer = Color(0xFFF1F5F9),
    background = Color(0xFF060A14),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0B1120),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
)

class MainActivity : ComponentActivity() {

    private val files = GeminiFileSaver(this, downloadsFolder = "AllotX")
    private val notifPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) IpoAlertWorker.schedule(this)
    }
    private lateinit var gemini: GeminiSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        gemini = GeminiSession(this, files::chooseFiles)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            IpoAlertWorker.schedule(this)
        }

        setContent {
            MaterialTheme(colorScheme = SlateProDarkScheme) {
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val tabState = rememberSaveableStateHolder()

                BackHandler(enabled = tab == 1) {
                    if (!gemini.goBackInPage()) tab = 0
                }

                Scaffold(
                    containerColor = Color(0xFF060A14),
                    bottomBar = {
                        NavigationBar(containerColor = Color(0xFF0B1120)) {
                            NavigationBarItem(
                                selected = tab == 0,
                                onClick = { tab = 0 },
                                icon = { Icon(Icons.Outlined.CandlestickChart, contentDescription = null) },
                                label = { Text("AllotX IPOs") },
                            )
                            NavigationBarItem(
                                selected = tab == 1,
                                onClick = { tab = 1 },
                                icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                                label = { Text("Gemini Pro") },
                            )
                        }
                    },
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                        tabState.SaveableStateProvider(tab) {
                            when (tab) {
                                0 -> AllotxDashboardWebView()
                                else -> GeminiChatScreen(
                                    session = gemini,
                                    onSaveFile = files::save,
                                    attachment = { AllotxData.buildAttachment() },
                                    attachmentLabel = "Attach 12 live IPOs (JSON)",
                                    title = "AllotX · Gemini Pro",
                                    placeholder = "Ask Gemini Pro about any IPO...",
                                    emptyTitle = "Ask Gemini Pro about IPOs",
                                    emptySubtitle = "Sign in once with your Google account to use Gemini Pro inside AllotX—no API key required.",
                                    suggestions = listOf(
                                        "Rank all ongoing IPOs — which is best for listing gains vs long term?",
                                        "Compare Encube Ethicals vs TMC Transformers fundamentals",
                                        "Prepare a PDF report comparing all December 2026 IPOs",
                                        "Give me all Mainboard & SME IPOs with GMP as CSV",
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        files.release()
        gemini.destroy()
        super.onDestroy()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AllotxDashboardWebView() {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.parseColor("#060A14"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                addJavascriptInterface(RegistrarBridge(ctx), "AllotxNative")
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        if (url.startsWith("http://") || url.startsWith("https://")) {
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (_: Exception) {}
                            return true
                        }
                        return false
                    }
                }
                loadUrl("file:///android_asset/allotx.html")
            }
        },
    )
}
