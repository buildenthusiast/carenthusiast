package bg.car.enthusiast.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import bg.car.enthusiast.core.AutoFill
import bg.car.enthusiast.core.Found
import bg.car.enthusiast.core.Kind
import bg.car.enthusiast.core.Texts
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import org.json.JSONTokener
import java.time.LocalDate
import kotlin.coroutines.resume

/** Официалните страници за проверка по регистрационен номер. */
enum class OnlineCheck(
    val kind: Kind,
    val label: String,
    val url: String,
    /** CSS селектор на полето за номер. */
    val field: String,
    /** Текст на бутона, който да се натисне сам (само където няма код за сигурност). */
    val autoClick: String?,
    val hint: String,
) {
    VIGNETTE(
        Kind.VIGNETTE,
        "Винетка (BG TOLL)",
        "https://check.bgtoll.bg/#/",
        "input.form-control",
        "Проверка",
        "Проверката е на официалния сайт на BG TOLL.",
    ),
    CIVIL(
        Kind.CIVIL,
        "Гражданска (Гаранционен фонд)",
        "https://www.guaranteefund.org/bg/%D0%B8%D0%BD%D1%84%D0%BE%D1%80%D0%BC%D0%B0%D1%86%D0%B8%D0%BE%D0%BD%D0%B5%D0%BD-%D1%86%D0%B5%D0%BD%D1%82%D1%8A%D1%80-%D0%B8-%D1%81%D0%BF%D1%80%D0%B0%D0%B2%D0%BA%D0%B8/%D1%83%D1%81%D0%BB%D1%83%D0%B3%D0%B8/%D0%BF%D1%80%D0%BE%D0%B2%D0%B5%D1%80%D0%BA%D0%B0-%D0%B7%D0%B0-%D0%B2%D0%B0%D0%BB%D0%B8%D0%B4%D0%BD%D0%B0-%D0%B7%D0%B0%D1%81%D1%82%D1%80%D0%B0%D1%85%D0%BE%D0%B2%D0%BA%D0%B0-%D0%B3%D1%80a%D0%B6%D0%B4a%D0%BD%D1%81%D0%BAa-%D0%BE%D1%82%D0%B3%D0%BE%D0%B2%D0%BE%D1%80%D0%BD%D0%BE%D1%81%D1%82-%D0%BD%D0%B0-%D0%B0%D0%B2%D1%82%D0%BE%D0%BC%D0%BE%D0%B1%D0%B8%D0%BB%D0%B8%D1%81%D1%82%D0%B8%D1%82%D0%B5",
        "#dkn",
        null,
        "Номерът е попълнен. Сложи отметка на „Натисни за проверка“ и натисни „търси“. Датата се прочита сама.",
    ),
    INSPECTION(
        Kind.INSPECTION,
        "Технически преглед (ИААА)",
        "https://rta.government.bg/services/check-inspection/index.html",
        "input[placeholder='Рег. номер']",
        null,
        "Номерът е попълнен. Въведи кода за сигурност и натисни „Провери“. Датата се прочита сама.",
    ),
}

private const val CYR = "АВСЕНКМОРТХУ"
private const val LAT = "ABCEHKMOPTXY"

/**
 * Номерът винаги на латиница, главни букви, без интервали и тирета.
 * И трите сайта (BG TOLL, Гаранционен фонд, ИААА) приемат само латиница.
 */
fun plateLatin(p: String) = p.uppercase().filter { !it.isWhitespace() && it != '-' }.map { c ->
    val i = CYR.indexOf(c)
    if (i >= 0) LAT[i] else c
}.joinToString("")

/** Чете срока от видимия текст на страницата. */
private fun OnlineCheck.read(text: String, before: Set<LocalDate>): Found? = when (this) {
    OnlineCheck.VIGNETTE -> AutoFill.period(Kind.VIGNETTE, text, emptySet())
    OnlineCheck.CIVIL -> AutoFill.period(Kind.CIVIL, text, before)
    OnlineCheck.INSPECTION -> AutoFill.inspection(text)
}

/** Видимият текст на страницата, без да се дава достъп на сайта до приложението. */
private suspend fun WebView.text(): String = suspendCancellableCoroutine { k ->
    evaluateJavascript("document.body ? document.body.innerText : ''") { r ->
        if (k.isActive) k.resume(runCatching { JSONTokener(r).nextValue() as? String }.getOrNull().orEmpty())
    }
}

/** Отваря официалната страница вътре в приложението, попълва номера и прочита срока от резултата. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OnlineCheckScreen(
    check: OnlineCheck,
    plate: String,
    hasNext: Boolean,
    onSkip: () -> Unit,
    onClose: () -> Unit,
    /** Въвеждане на датите на ръка, ако сайтът не ги покаже. */
    onManual: () -> Unit,
    onFound: (Found) -> Unit,
) {
    BackHandler(onBack = onClose)
    var web by remember { mutableStateOf<WebView?>(null) }
    var found by remember { mutableStateOf<Found?>(null) }
    var failed by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    LaunchedEffect(web) {
        val w = web ?: return@LaunchedEffect
        // Датите, които са на страницата още преди проверката, не са срокът на колата.
        var before: Set<LocalDate>? = null
        while (true) {
            val text = w.text()
            if (text.isNotBlank()) {
                val ignore = before ?: AutoFill.dates(text).toSet().also { before = it }
                found = check.read(text, ignore)
            }
            delay(700)
        }
    }
    val value = plateLatin(plate)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            Column(Modifier.weight(1f)) {
                Text(check.label, style = MaterialTheme.typography.titleMedium)
                Text("$value · ${check.hint}", style = MaterialTheme.typography.bodySmall)
            }
            if (hasNext) TextButton(onClick = onSkip) { Text("Пропусни") }
        }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(check.url))) }
            }) { Text("Отвори в браузъра") }
            TextButton(onClick = onManual) { Text("Въведи на ръка") }
        }
        if (failed) {
            Text(
                "Страницата не се отвори тук. Провери интернета или натисни „Отвори в браузъра“ (номерът е копиран) и после въведи датата на ръка.",
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = Red,
            )
        }
        found?.let { f ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("${f.kind.label}: до ${Texts.date(f.to)}", style = MaterialTheme.typography.titleMedium)
                    f.from?.let { Text("от ${Texts.date(it)}", style = MaterialTheme.typography.bodySmall) }
                }
                Button(onClick = { onFound(f) }) { Text("Запиши") }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { ctx ->
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Номер", value))
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) failed = true
                        }

                        /** Несигурна връзка не се приема, само се показва защо страницата е празна. */
                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                            handler.cancel()
                            if (view.url == null || error.url == view.url || error.url == check.url) failed = true
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            view.evaluateJavascript(fillScript(check, value), null)
                            view.evaluateJavascript("!!document.querySelector(${JSONObject.quote(check.field)})") {
                                if (it == "true") failed = false
                            }
                        }
                    }
                    loadUrl(check.url)
                    web = this
                }
            },
            onRelease = { it.destroy() },
        )
    }
}

/** Изчаква полето да се появи, попълва номера и, ако може, натиска бутона за проверка. */
private fun fillScript(check: OnlineCheck, plate: String): String {
    val p = JSONObject.quote(plate)
    val sel = JSONObject.quote(check.field)
    val click = check.autoClick?.let { JSONObject.quote(it) } ?: "null"
    return """
        (function() {
          var n = 0;
          var t = setInterval(function() {
            n++;
            var el = document.querySelector($sel);
            if (el) {
              clearInterval(t);
              try {
                Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(el, $p);
              } catch (e) {
                el.value = $p;
              }
              el.dispatchEvent(new Event('input', { bubbles: true }));
              el.dispatchEvent(new Event('change', { bubbles: true }));
              var label = $click;
              if (label) {
                setTimeout(function() {
                  var b = Array.prototype.find.call(document.querySelectorAll('button'), function(x) { return x.textContent.trim() === label; });
                  if (b) b.click();
                }, 400);
              }
            }
            if (n > 60) clearInterval(t);
          }, 250);
        })();
    """.trimIndent()
}
