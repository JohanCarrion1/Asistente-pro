package org.asistentepro.asistentepro

import android.content.ContentValues
import android.content.Intent
import android.provider.MediaStore
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CircuitOverlayTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val engine get() = XylonRuntime.get(compose.activity).engine
    private val capsule = By.res("app.asistentepro.android:id/xylon_capsule")
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun capture(device: UiDevice, name: String) {
        val file = File(compose.activity.cacheDir, "$name.png")
        assertTrue(device.takeScreenshot(file))
        val resolver = compose.activity.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png"); put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AsistenteProVerification")
        }
        resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!.let { uri ->
            resolver.openOutputStream(uri)!!.use { output -> file.inputStream().use { it.copyTo(output) } }
        }
    }
    @Test fun circuitAnimatesDragsRemembersPositionAndExpandsOutsideTheApp() {
        val device = UiDevice.getInstance(instrumentation)
        val oldScale = device.executeShellCommand("settings get global animator_duration_scale").trim()
        val density = compose.activity.resources.displayMetrics.density
        val preferences = compose.activity.getSharedPreferences("xylon_capsule_position", 0)
        preferences.edit().clear().commit()
        try {
            device.executeShellCommand("settings put global animator_duration_scale 1")
            device.executeShellCommand("pm grant app.asistentepro.android android.permission.RECORD_AUDIO")
            device.executeShellCommand("appops set app.asistentepro.android SYSTEM_ALERT_WINDOW allow")
            main {
                engine.stop(); engine.toggleReading(false); engine.newConversation(); engine.clearHistory()
                AiProvider.entries.forEach { engine.provider(it); engine.removeKey() }; engine.provider(AiProvider.Groq)
                ContextCompat.startForegroundService(compose.activity, Intent(compose.activity, HandsFreeService::class.java).setAction(HandsFreeService.SHOW))
            }
            compose.waitUntil(30000) { engine.state.value.handsFreeStatus.contains("escucha local activa") }
            compose.waitUntil(5000) { android.animation.ValueAnimator.areAnimatorsEnabled() }
            device.pressHome()
            assertTrue(device.wait(Until.hasObject(capsule), 10000))
            val initial = device.findObject(capsule).visibleBounds
            assertTrue("Collapsed capsule covers too much screen", initial.height() < 125 * density)
            capture(device, "12-circuito-escuchando")
            main { engine.phase(VoicePhase.Thinking) }
            android.os.SystemClock.sleep(300)
            fun pixels(): IntArray {
                val bitmap = instrumentation.uiAutomation.takeScreenshot()!!
                val pixels = IntArray(initial.width() * initial.height())
                bitmap.getPixels(pixels, 0, initial.width(), initial.left, initial.top, initial.width(), initial.height()); bitmap.recycle()
                return pixels
            }
            val first = pixels(); android.os.SystemClock.sleep(650); val second = pixels()
            assertFalse("The circuit stayed static while animations were enabled", first.contentEquals(second))
            capture(device, "13-circuito-pensando")
            val handle = device.findObject(By.res("app.asistentepro.android:id/xylon_capsule_handle")).visibleBounds
            assertTrue(device.swipe(handle.centerX(), handle.centerY(), handle.centerX(), handle.centerY() - (165 * density).toInt(), 28))
            val moved = device.findObject(capsule).visibleBounds
            assertTrue("Dragging did not move the capsule", moved.centerY() < initial.centerY() - 90 * density)
            capture(device, "14-circuito-movido")
            main { engine.phase(VoicePhase.Idle); engine.send("cuánta batería tengo") }
            assertTrue(device.wait(Until.hasObject(By.desc("Expandir respuesta")), 5000))
            device.findObject(By.desc("Expandir respuesta")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Abrir app")), 5000))
            assertTrue(device.findObject(capsule).visibleBounds.height() > moved.height() + 80 * density)
            capture(device, "15-circuito-respuesta-expandida")
            device.findObject(By.desc("Contraer respuesta")).click()
            device.findObject(By.desc("Cerrar superposición")).click()
            assertTrue(device.wait(Until.gone(capsule), 5000))
            main { HandsFreeService.active!!.listenNow() }
            assertTrue(device.wait(Until.hasObject(capsule), 5000))
            assertTrue("The dragged position was lost", kotlin.math.abs(device.findObject(capsule).visibleBounds.bottom - moved.bottom) < 12 * density)
            device.executeShellCommand("cmd role add-role-holder android.app.role.ASSISTANT app.asistentepro.android")
            compose.waitUntil(20000) { XylonVoiceService.isReady }
            device.pressKeyCode(android.view.KeyEvent.KEYCODE_ASSIST)
            compose.waitUntil(10000) { XylonRuntime.get(compose.activity).sessionLauncher != null }
            assertTrue(device.wait(Until.hasObject(capsule), 10000))
            assertEquals("The assistant gesture duplicated the floating capsule", 1, device.findObjects(capsule).size)
            capture(device, "16-circuito-asistente-del-sistema")
            device.findObject(By.desc("Cerrar superposición")).click()
            assertTrue(device.wait(Until.gone(capsule), 5000))
        } finally {
            main { compose.activity.stopService(Intent(compose.activity, HandsFreeService::class.java)); engine.stop() }
            device.executeShellCommand("cmd role remove-role-holder android.app.role.ASSISTANT app.asistentepro.android")
            preferences.edit().clear().commit()
            if (oldScale == "null" || oldScale.isBlank()) device.executeShellCommand("settings delete global animator_duration_scale")
            else device.executeShellCommand("settings put global animator_duration_scale $oldScale")
        }
    }
}
