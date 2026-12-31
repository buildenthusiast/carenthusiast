package bg.car.enthusiast

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import bg.car.enthusiast.core.Car
import bg.car.enthusiast.core.Data
import bg.car.enthusiast.ui.CarScreen
import bg.car.enthusiast.ui.CarTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CivilFlowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun web(v: View): WebView? = when (v) {
        is WebView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { web(v.getChildAt(it)) }
        else -> null
    }

    @Test fun chipOpensCivilPageWithPlate() {
        val car = Car(1, "Test", "CA0000AA")
        rule.setContent { CarTheme { CarScreen(car, Data(cars = listOf(car)), {}, false, {}, {}) } }
        rule.onNode(hasText("Гражданска отговорност") and hasClickAction()).performScrollTo().performClick()
        rule.onNodeWithText("Гражданска (Гаранционен фонд)").assertIsDisplayed()
        var value = ""
        val end = System.currentTimeMillis() + 60_000
        while (value != "\"CA0000AA\"" && System.currentTimeMillis() < end) {
            Thread.sleep(1000)
            rule.runOnUiThread {
                web(rule.activity.window.decorView)?.evaluateJavascript("(document.querySelector('#dkn')||{}).value||''") { value = it }
            }
        }
        assertEquals("\"CA0000AA\"", value)
        rule.onNodeWithText("Въведи на ръка").performClick()
        rule.onNodeWithText("Вземи датата по номера").assertIsDisplayed()
    }
}
