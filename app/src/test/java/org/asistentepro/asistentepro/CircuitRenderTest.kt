package org.asistentepro.asistentepro

import android.graphics.Color
import android.view.Gravity
import android.widget.FrameLayout
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*

class CircuitRenderTest {
    @get:Rule val paparazzi = Paparazzi(deviceConfig = DeviceConfig(screenWidth = 430, screenHeight = 380, xdpi = 160, ydpi = 160, density = com.android.resources.Density.MEDIUM), theme = "android:style/Theme.Material.NoActionBar", showSystemUi = false)
    private fun render(phase: VoicePhase, expanded: Boolean = false) {
        val capsule = OverlayContent(paparazzi.context, animate = false)
        capsule.update(AssistantState(phase = phase, messages = if (phase == VoicePhase.Speaking || expanded) listOf(Message("1", "Tu voz, tu espacio.\n\nEl circuito acompaña la conversación sin cubrir tu pantalla. Puedes mover la cápsula y volver a desplegar esta respuesta cuando quieras.", false)) else emptyList()))
        if (expanded) capsule.findViewById<android.view.View>(R.id.xylon_capsule_handle).performClick()
        val frame = FrameLayout(paparazzi.context).apply {
            setBackgroundColor(Color.rgb(5, 8, 16))
            addView(capsule, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { leftMargin = 12; rightMargin = 12; bottomMargin = 16 })
        }
        paparazzi.snapshot(frame)
    }
    @Test fun listeningCircuit() = render(VoicePhase.Listening)
    @Test fun thinkingCircuit() = render(VoicePhase.Thinking)
    @Test fun speakingCircuit() = render(VoicePhase.Speaking)
    @Test fun expandedResponse() = render(VoicePhase.Idle, expanded = true)
    @Test fun draggingCannotLoseTheCapsuleAfterExpansionOrRotation() {
        assertEquals(CapsuleOffset(0, 12), CapsulePlacement.clamp(900, -700, 360, 720, 336, 84, 12))
        assertEquals(CapsuleOffset(-128, 124), CapsulePlacement.clamp(-900, 900, 700, 400, 420, 264, 12))
    }
}
