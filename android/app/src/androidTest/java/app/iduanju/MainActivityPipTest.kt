package app.iduanju

import android.content.Intent
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityPipTest {
    @Test
    fun newWindowDiscardsPictureInPictureStateLeftByClosedWindow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val launch = Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("route", "plugins")
        // Closing a PiP window can destroy it without a final mode change callback.
        instrumentation.runOnMainSync { PipHost.isInPip.value = true }
        try {
            ActivityScenario.launch<MainActivity>(launch).use { scenario ->
                scenario.onActivity { activity ->
                    val actual = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInPictureInPictureMode
                    assertEquals(actual, PipHost.isInPip.value)
                }
            }
        } finally {
            instrumentation.runOnMainSync { PipHost.isInPip.value = false }
        }
    }
}
