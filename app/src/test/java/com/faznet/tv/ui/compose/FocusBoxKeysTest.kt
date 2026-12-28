package com.faznet.tv.ui.compose

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** The remote's OK on a focused box, as the system sends it: one press, repeats while it is held, one release. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FocusBoxKeysTest {
    private val events = ArrayList<String>()
    private lateinit var activity: ComponentActivity
    private var focused = false

    @Before fun show() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            val me = remember { FocusRequester() }
            CompositionLocalProvider(LocalTvMode provides true) {
                FocusBox({ events += "click" }, Modifier.size(80.dp).focusRequester(me), onLongClick = { events += "long" },
                    onFocus = { focused = it }) { Text("x") }
            }
            LaunchedEffect(Unit) { me.requestFocus() }
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertTrue("the box has the focus", focused)
    }

    private fun ok(action: Int, repeat: Int = 0) {
        activity.dispatchKeyEvent(KeyEvent(0, 0, action, KeyEvent.KEYCODE_DPAD_CENTER, repeat))
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun aPressIsAClick() {
        ok(KeyEvent.ACTION_DOWN); ok(KeyEvent.ACTION_UP)
        assertEquals(listOf("click"), events)
    }

    @Test fun aHeldPressIsOneLongClick() {
        ok(KeyEvent.ACTION_DOWN); for (i in 1..5) ok(KeyEvent.ACTION_DOWN, i); ok(KeyEvent.ACTION_UP)
        assertEquals(listOf("long"), events)
    }

    @Test fun lettingGoOfAnOkPressedElsewhereDoesNothing() {
        for (i in 7..9) ok(KeyEvent.ACTION_DOWN, i)
        ok(KeyEvent.ACTION_UP)
        assertEquals(emptyList<String>(), events)
        ok(KeyEvent.ACTION_DOWN); ok(KeyEvent.ACTION_UP)
        assertEquals(listOf("click"), events)
    }
}
