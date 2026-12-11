package uk.co.novacane.novaclub

import android.Manifest
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Tap to Pay, end to end on a real phone, in Stripe TEST mode (no real money):
// Nova Bot's connection token, Stripe Terminal, the simulated Tap to Pay reader, a £1.00 payment
// with Stripe's Visa test card, Stripe confirming it, then a declined test card being refused.
// Needs the phone online and Nova Bot with a Stripe test key (STRIPE_TEST_SECRET_KEY).
//   ./gradlew connectedDebugAndroidTest
@RunWith(AndroidJUnit4::class)
class TapToPayFullTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Before
    fun allowLocation() {
        // Stripe needs location for every payment; grant it as the person would
        val app = instrumentation.targetContext.packageName
        instrumentation.uiAutomation.grantRuntimePermission(app, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) instrumentation.uiAutomation.grantRuntimePermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
    }

    // Presses the middle of the screen, but only while Stripe's simulated tap screen is the one in front
    private suspend fun pressStripesTestScreen() {
        val metrics = instrumentation.targetContext.resources.displayMetrics
        while (true) {
            val top = shell("dumpsys activity activities").lineSequence().firstOrNull { "topResumedActivity" in it }.orEmpty()
            if ("SimulatedContactlessPaymentActivity" in top) shell("input tap ${metrics.widthPixels / 2} ${metrics.heightPixels / 2}")
            delay(1_500)
        }
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).let { fd ->
            ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText() }
        }

    @Test
    fun theTapToPayScreenOpens() {
        ActivityScenario.launch(TapToPayActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
        }
    }

    @Test
    fun aWholeTestPaymentGoesThrough() = runBlocking {
        assertEquals("Debug builds take test money only", PayMode.TEST, TapToPay.desk.mode)
        var last = emptyList<TestStep>()
        // Stripe's simulated reader shows "Press to simulate success": press it whenever it's showing, as a person would
        val presser = launch(Dispatchers.IO) { pressStripesTestScreen() }
        val passed = withTimeout(180_000) {
            // Stripe Terminal is started on the main thread, as the screen does
            withContext(Dispatchers.Main) { runFullTapToPayTest(instrumentation.targetContext) { steps ->
                // Each change goes to the log too, so a stuck step shows which one it is
                steps.firstOrNull { it.state == StepState.RUNNING || it.state == StepState.FAILED }?.let { println("Tap to Pay step: ${it.state} ${it.title} ${it.detail}") }
                last = steps
            } }
        }
        presser.cancel()
        val report = last.joinToString("\n") { "${it.state} ${it.title}: ${it.detail}" }
        assertTrue("The full test didn't pass:\n$report", passed)
        assertTrue(report, last.all { it.state == StepState.PASSED })
        println("Tap to Pay full test:\n$report")
    }
}
