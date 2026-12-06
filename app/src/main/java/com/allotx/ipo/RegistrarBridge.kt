package com.allotx.ipo

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Hidden-WebView Native Registrar Engine (zero browser redirects, like Narada!).
 * Loads the real registrar allotment page (MUFG Intime / Bigshare / KFinTech) inside an
 * invisible background WebView so cookies, ASP.NET session tokens, and JS challenges pass
 * natively, selects the IPO, enters the PAN, clicks Submit, and parses the exact DOM result.
 */
class RegistrarBridge(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun checkAllotment(ipoName: String, registrar: String, pan: String): String {
        val cleanPan = pan.trim().uppercase()
        val reg = registrar.lowercase()
        val targetUrl = when {
            "mufg" in reg || "intime" in reg || "link" in reg -> "https://in.mpms.mufg.com/Initial_Offer/public-issues.html"
            "bigshare" in reg -> "https://ipo.bigshareonline.com/IPO_Status.html"
            "kfin" in reg -> "https://ipostatus.kfintech.com/"
            else -> return jsonResult("verify-official", 0, "", "Auto-check not configured for $registrar")
        }
        return runHiddenWebViewCheck(targetUrl, reg, ipoName, cleanPan)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun runHiddenWebViewCheck(url: String, reg: String, ipoName: String, pan: String): String {
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference(jsonResult("verify-official", 0, "", "Timed out waiting for registrar"))
        var hiddenWebView: WebView? = null

        val finish: (String) -> Unit = { res ->
            if (latch.count > 0) {
                resultRef.set(res)
                latch.countDown()
            }
            mainHandler.post {
                try {
                    hiddenWebView?.stopLoading()
                    hiddenWebView?.destroy()
                    hiddenWebView = null
                } catch (_: Exception) {}
            }
        }

        mainHandler.post {
            try {
                val wv = WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                }
                hiddenWebView = wv

                val jsIpo = JSONObject.quote(ipoName)
                val jsPan = JSONObject.quote(pan)
                val isBigshare = "bigshare" in reg
                val isMufg = "mufg" in reg || "intime" in reg || "link" in reg

                var submitted = false

                fun pollResult(attempt: Int) {
                    if (latch.count == 0L) return
                    if (attempt > 22) {
                        finish(jsonResult("verify-official", 0, "", "Registrar took too long or requested CAPTCHA"))
                        return
                    }

                    val script = if (!submitted) {
                        if (isMufg) mufgFillAndSubmitJs(jsIpo, jsPan)
                        else if (isBigshare) bigshareFillAndSubmitJs(jsIpo, jsPan)
                        else kfinFillAndSubmitJs(jsIpo, jsPan)
                    } else {
                        readRegistrarResultJs()
                    }

                    wv.evaluateJavascript(script) { raw ->
                        val text = decodeJs(raw)
                        when {
                            text == "SUBMITTED" -> {
                                submitted = true
                                mainHandler.postDelayed({ pollResult(attempt + 1) }, 1200)
                            }
                            text == "WAITING" -> {
                                mainHandler.postDelayed({ pollResult(attempt + 1) }, 800)
                            }
                            text == "NOT_LISTED" -> {
                                finish(jsonResult("pending", 0, "", "IPO not yet listed on registrar dropdown"))
                            }
                            text == "CAPTCHA" -> {
                                finish(jsonResult("verify-official", 0, "", "Registrar requested CAPTCHA"))
                            }
                            text.startsWith("{") -> {
                                finish(text)
                            }
                            else -> {
                                mainHandler.postDelayed({ pollResult(attempt + 1) }, 900)
                            }
                        }
                    }
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        mainHandler.postDelayed({ pollResult(0) }, 1200)
                    }
                }
                wv.loadUrl(url)
            } catch (e: Exception) {
                finish(jsonResult("verify-official", 0, "", "WebView error: ${e.message?.take(40)}"))
            }
        }

        latch.await(24, TimeUnit.SECONDS)
        if (latch.count > 0) {
            mainHandler.post {
                try { hiddenWebView?.destroy() } catch (_: Exception) {}
            }
        }
        return resultRef.get()
    }

    private fun mufgFillAndSubmitJs(jsIpo: String, jsPan: String) = """
        (function() {
          var sel = document.querySelector('#ddlCompany') || document.querySelector('select');
          if (!sel || sel.options.length < 2) return 'WAITING';
          var words = ($jsIpo).toLowerCase().split(/\s+/).filter(function(w){ return w.length > 2; });
          var w1 = words[0] || '', w2 = words[1] || '';
          var matched = null;
          for (var i = 0; i < sel.options.length; i++) {
            var t = (sel.options[i].text || '').toLowerCase();
            if (w1 && t.indexOf(w1) >= 0 && (!w2 || t.indexOf(w2) >= 0)) { matched = sel.options[i]; break; }
          }
          if (!matched) {
            for (var j = 0; j < sel.options.length; j++) {
              if (w1 && (sel.options[j].text || '').toLowerCase().indexOf(w1) >= 0) { matched = sel.options[j]; break; }
            }
          }
          if (!matched) return 'NOT_LISTED';
          sel.value = matched.value;
          sel.dispatchEvent(new Event('change', { bubbles: true }));
          var panRadio = document.querySelector('input[type="radio"][value*="PAN" i], #349, input[name*="rbl" i]');
          if (panRadio) { panRadio.checked = true; panRadio.click(); }
          var inp = document.querySelector('#txtStat') || document.querySelector('input[type="text"]');
          if (!inp) return 'WAITING';
          inp.value = $jsPan;
          inp.dispatchEvent(new Event('input', { bubbles: true }));
          inp.dispatchEvent(new Event('change', { bubbles: true }));
          var btn = document.querySelector('#btnsearc') || document.querySelector('input[type="submit"], button[type="submit"], button');
          if (!btn) return 'WAITING';
          btn.click();
          return 'SUBMITTED';
        })();
    """.trimIndent()

    private fun bigshareFillAndSubmitJs(jsIpo: String, jsPan: String) = """
        (function() {
          var sel = document.querySelector('#ddlCompany') || document.querySelector('select');
          if (!sel || sel.options.length < 2) return 'WAITING';
          var w1 = ($jsIpo).toLowerCase().split(/\s+/)[0] || '';
          var matched = null;
          for (var i = 0; i < sel.options.length; i++) {
            if (w1 && (sel.options[i].text || '').toLowerCase().indexOf(w1) >= 0) { matched = sel.options[i]; break; }
          }
          if (!matched) return 'NOT_LISTED';
          sel.value = matched.value;
          sel.dispatchEvent(new Event('change', { bubbles: true }));
          var typeSel = document.querySelector('#ddlSelectionType');
          if (typeSel) { typeSel.value = 'PN'; typeSel.dispatchEvent(new Event('change', { bubbles: true })); }
          var cap = document.querySelector('#captcha, input[id*="captcha" i]');
          if (cap && cap.offsetParent !== null) return 'CAPTCHA';
          var inp = document.querySelector('#txtpan') || document.querySelector('input[placeholder*="PAN" i]');
          if (!inp) return 'WAITING';
          inp.value = $jsPan;
          inp.dispatchEvent(new Event('input', { bubbles: true }));
          var btn = document.querySelector('#btnSearch') || document.querySelector('button, input[type="button"]');
          if (!btn) return 'WAITING';
          btn.click();
          return 'SUBMITTED';
        })();
    """.trimIndent()

    private fun kfinFillAndSubmitJs(jsIpo: String, jsPan: String) = """
        (function() {
          var cap = document.querySelector('input[placeholder*="captcha" i], img[src*="captcha" i]');
          if (cap) return 'CAPTCHA';
          return 'WAITING';
        })();
    """.trimIndent()

    private fun readRegistrarResultJs() = """
        (function() {
          var txt = (document.body.innerText || '').replace(/\s+/g, ' ');
          if (/no record|not allotted|record not found|invalid pan|no data found|non allotment/i.test(txt)) {
            return JSON.stringify({ status: 'not-allotted', shares: 0, holder: '', note: 'Verified live on registrar (0 shares allotted)' });
          }
          var m = /allot(?:ted|ed)?\s*(?:shares|qty|securities)?\s*[:\-]?\s*(\d+)/i.exec(txt) ||
                  /securities\s*allotted\s*[:\-]?\s*(\d+)/i.exec(txt);
          if (m) {
            var sh = parseInt(m[1], 10) || 0;
            if (sh > 0) {
              return JSON.stringify({ status: 'allotted', shares: sh, holder: '', note: 'Verified live on registrar (' + sh + ' shares)' });
            }
            return JSON.stringify({ status: 'not-allotted', shares: 0, holder: '', note: 'Verified live on registrar (0 shares allotted)' });
          }
          return 'WAITING';
        })();
    """.trimIndent()

    private fun decodeJs(raw: String?): String {
        if (raw == null || raw == "null" || raw == "undefined") return ""
        return try { JSONTokener(raw).nextValue()?.toString() ?: "" } catch (_: Exception) { raw.trim('"') }
    }

    private fun jsonResult(status: String, shares: Int, holder: String, note: String): String =
        JSONObject()
            .put("status", status)
            .put("shares", shares)
            .put("holder", holder)
            .put("note", note)
            .toString()
}
