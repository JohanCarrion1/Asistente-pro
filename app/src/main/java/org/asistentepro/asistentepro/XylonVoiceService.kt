package org.asistentepro.asistentepro

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*

class XylonVoiceService : VoiceInteractionService() {
    override fun onReady() { super.onReady(); isReady = true }
    override fun onShutdown() { isReady = false; super.onShutdown() }
    companion object {
        @Volatile internal var isReady = false
            private set
    }
}

class XylonSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = XylonSession(this)
}

/** System assistant gesture opens this card without taking over the foreground app. */
class XylonSession(context: android.content.Context) : VoiceInteractionSession(context) {
    private val runtime = XylonRuntime.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var speech: SpeechRecognizer? = null
    private var card: OverlayContent? = null
    private var listeningGeneration = 0
    override fun onCreate() { setTheme(R.style.Theme_XylonSession); super.onCreate() }
    override fun onCreateContentView(): View {
        val density = context.resources.displayMetrics.density
        val container = FrameLayout(context).apply { setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (16 * density).toInt()) }
        card = OverlayContent(context, CapsuleCallbacks(
            listen = { runtime.engine.stop(); runtime.stopSpeaking(); listen() },
            stop = { stopListening(); HandsFreeService.active?.cancelTurn(); runtime.engine.stop(); runtime.stopSpeaking() },
            openApp = { startAssistantActivity(Intent(context, MainActivity::class.java)); hide() },
            close = { stopListening(); HandsFreeService.active?.cancelTurn(); runtime.engine.stop(); runtime.stopSpeaking(); hide() },
        ))
        container.addView(card, FrameLayout.LayoutParams((420 * density).toInt().coerceAtMost(context.resources.displayMetrics.widthPixels - (24 * density).toInt()), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        scope.launch { runtime.engine.state.collect { card?.update(it) } }
        window?.window?.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        window?.window?.setGravity(Gravity.BOTTOM)
        return container
    }
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        runtime.sessionLauncher = { intent -> startAssistantActivity(intent) }
        card?.resumeAnimation()
        HandsFreeService.active?.dismissOverlay()
        if (HandsFreeService.active != null) HandsFreeService.active?.listenNow() else listen()
    }
    private fun listen() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            runtime.engine.error("Abre Xylon y concede permiso de micrófono para hablar."); return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { runtime.engine.error("Activa Manos libres en Xylon para usar el reconocimiento local sin un servicio de voz del sistema."); return }
        if (HandsFreeService.active != null) { HandsFreeService.active?.listenNow(); return }
        speech?.destroy(); runtime.stopSpeaking()
        val generation = ++listeningGeneration
        speech = SpeechRecognizer.createSpeechRecognizer(context, android.content.ComponentName(context, XylonRecognitionService::class.java)).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { if (generation == listeningGeneration) runtime.engine.phase(VoicePhase.Listening) }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) { if (generation == listeningGeneration) runtime.engine.error("No alcancé a escucharte. Toca el micrófono para intentarlo otra vez.") }
                override fun onResults(results: Bundle?) {
                    if (generation != listeningGeneration) return
                    runtime.engine.phase(VoicePhase.Idle)
                    results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { runtime.engine.send(WakePhrase.stripOptionalName(it), spoken = true) }
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES"))
        }
    }
    override fun onHide() {
        stopListening(); card?.pauseAnimation(); runtime.sessionLauncher = null
        if (runtime.engine.state.value.phase == VoicePhase.Listening && HandsFreeService.active == null) runtime.engine.phase(VoicePhase.Idle)
        super.onHide()
    }
    private fun stopListening() { listeningGeneration++; speech?.destroy(); speech = null }
    override fun onDestroy() { stopListening(); card?.pauseAnimation(); scope.cancel(); super.onDestroy() }
}
