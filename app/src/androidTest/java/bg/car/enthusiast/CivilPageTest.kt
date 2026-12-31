package bg.car.enthusiast

import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bg.car.enthusiast.ui.OnlineCheck
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class CivilPageTest {
    @Test fun civilPageLoads() {
        val i = InstrumentationRegistry.getInstrumentation()
        val done = CountDownLatch(1)
        var result = "timeout"
        i.runOnMainSync {
            val w = WebView(i.targetContext)
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.webViewClient = object : WebViewClient() {
                override fun onReceivedSslError(v: WebView, h: SslErrorHandler, e: SslError) {
                    result = "ssl ${e.primaryError}"; h.cancel(); done.countDown()
                }
                override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                    if (r.isForMainFrame && result == "timeout") { result = "net ${e.errorCode} ${e.description}"; done.countDown() }
                }
                override fun onPageFinished(v: WebView, url: String?) {
                    v.evaluateJavascript("document.querySelectorAll('#dkn').length + ' ' + document.querySelectorAll('altcha-widget').length") {
                        if (result == "timeout") result = it
                        done.countDown()
                    }
                }
            }
            w.loadUrl(OnlineCheck.CIVIL.url)
        }
        done.await(90, TimeUnit.SECONDS)
        assertEquals("\"1 1\"", result)
    }
}
