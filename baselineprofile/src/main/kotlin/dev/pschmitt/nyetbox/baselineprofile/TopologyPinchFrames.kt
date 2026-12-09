package dev.pschmitt.nyetbox.baselineprofile

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Assume.assumeTrue
import org.junit.Test

private const val TARGET = "dev.pschmitt.nyetbox"
private const val TIMEOUT_MS = 10_000L
private const val TAG = "TopologyPinchFrames"

/**
 * Measures topology pinch-zoom frame times on a real device (NBC-501).
 *
 * Unlike [BaselineProfileGenerator] this never clears or reinstalls the target app: it drives the
 * already installed, already synced app (any build type) through real two-finger pinch gestures and
 * reads the frame statistics from `dumpsys gfxinfo`, which works for non-debuggable release builds
 * too. Run it explicitly on a device that has a cached topology graph, e.g. `am instrument -w -e
 * nyetbox.pinch 1 -e class dev.pschmitt.nyetbox.baselineprofile.TopologyPinchFrames
 * dev.pschmitt.nyetbox.baselineprofile/androidx.test.runner.AndroidJUnitRunner`; it skips itself
 * when the app or a cached graph is missing, so it never fails CI on an unseeded emulator.
 */
class TopologyPinchFrames {

    private val device: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Test
    fun pinchZoomFrames() {
        // Opt-in only (`-e nyetbox.pinch 1`), so baseline-profile generation never runs it.
        assumeTrue(InstrumentationRegistry.getArguments().getString("nyetbox.pinch") == "1")
        assumeTrue(device.executeShellCommand("pm path $TARGET").contains("package:"))
        device.executeShellCommand("am force-stop $TARGET")
        device.executeShellCommand("am start -W -n $TARGET/.MainActivity")
        assumeTrue(device.wait(Until.hasObject(By.desc("Open navigation")), TIMEOUT_MS))
        device.findObject(By.desc("Open navigation")).click()

        // The sidebar search filters the drawer down to the Topology entry.
        assumeTrue(device.wait(Until.hasObject(By.clazz("android.widget.EditText")), TIMEOUT_MS))
        device.findObject(By.clazz("android.widget.EditText")).text = "topo"
        assumeTrue(device.wait(Until.hasObject(By.text("Topology")), TIMEOUT_MS))
        device.findObject(By.text("Topology")).click()

        val canvasSelector = By.desc(Pattern.compile("Topology graph with .* nodes.*"))
        assumeTrue(device.wait(Until.hasObject(canvasSelector), TIMEOUT_MS))
        val canvas = device.findObject(canvasSelector)
        device.waitForIdle()

        device.executeShellCommand("dumpsys gfxinfo $TARGET reset")
        repeat(PINCH_ROUNDS) {
            canvas.pinchOpen(0.6f, PINCH_SPEED)
            canvas.pinchClose(0.6f, PINCH_SPEED)
        }
        device.waitForIdle()
        val stats = device.executeShellCommand("dumpsys gfxinfo $TARGET")
        val summary =
            stats.lines().filter { line ->
                SUMMARY_KEYS.any { line.trimStart().startsWith(it) }
            }
        summary.take(SUMMARY_KEYS.size).forEach { Log.i(TAG, it.trim()) }
        InstrumentationRegistry.getInstrumentation()
            .sendStatus(
                0,
                android.os.Bundle().apply {
                    putString("stream", summary.take(SUMMARY_KEYS.size).joinToString("\n") + "\n")
                },
            )
    }

    private companion object {
        const val PINCH_ROUNDS = 12
        const val PINCH_SPEED = 1500
        val SUMMARY_KEYS =
            listOf(
                "Total frames rendered",
                "Janky frames:",
                "50th percentile",
                "90th percentile",
                "95th percentile",
                "99th percentile",
            )
    }
}
