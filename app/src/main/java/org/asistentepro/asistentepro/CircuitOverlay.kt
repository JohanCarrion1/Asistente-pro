package org.asistentepro.asistentepro

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.view.animation.LinearInterpolator
import android.widget.*
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

data class CapsuleCallbacks(val listen: () -> Unit = {}, val stop: () -> Unit = {}, val openApp: () -> Unit = {}, val close: () -> Unit = {})

/** A bounded native window: touches outside the capsule reach the underlying app. */
class AssistantOverlay(private val context: Context, private val runtime: XylonRuntime, private val listen: () -> Unit) {
    private val visualContext by lazy {
        if (Build.VERSION.SDK_INT >= 30) {
            val display = checkNotNull(context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
            context.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else context
    }
    private val manager by lazy { visualContext.getSystemService(WindowManager::class.java) }
    private val position = context.getSharedPreferences("xylon_capsule_position", Context.MODE_PRIVATE)
    private var content: OverlayContent? = null
    private var parameters: WindowManager.LayoutParams? = null
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    private fun screen(): Rect {
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = manager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Rect(metrics.bounds.left + insets.left, metrics.bounds.top + insets.top, metrics.bounds.right - insets.right, metrics.bounds.bottom - insets.bottom)
        }
        @Suppress("DEPRECATION") val display = manager.defaultDisplay
        return Rect().also { @Suppress("DEPRECATION") display.getRectSize(it) }
    }
    fun show() {
        if (!Settings.canDrawOverlays(context)) { runtime.engine.error("Activa «Mostrar sobre otras apps» en Ajustes de Xylon."); return }
        if (content != null) return
        val available = runCatching { screen() }.getOrElse { runtime.engine.error("Android no pudo preparar la pantalla para la cápsula. Vuelve a activar Manos libres."); return }
        val card = OverlayContent(visualContext, CapsuleCallbacks(
            listen = { runtime.engine.stop(); runtime.stopSpeaking(); listen() },
            stop = { HandsFreeService.active?.cancelTurn(); runtime.engine.stop(); runtime.stopSpeaking() },
            openApp = { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); hide() },
            close = { HandsFreeService.active?.cancelTurn(); runtime.engine.stop(); runtime.stopSpeaking(); hide() },
        ))
        val width = min(dp(420), available.width() - dp(24)).coerceAtLeast(1)
        val params = WindowManager.LayoutParams(width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            android.graphics.PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = position.getInt("x", 0); y = position.getInt("y", dp(12))
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        }
        card.onDrag = { dx, dy -> params.x += dx.roundToInt(); params.y -= dy.roundToInt(); clampAndUpdate() }
        card.onDragEnd = { position.edit().putInt("x", params.x).putInt("y", params.y).apply() }
        card.onConfigurationUpdate = ::refreshBounds
        card.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> clampAndUpdate() }
        try {
            content = card; parameters = params; card.update(runtime.engine.state.value)
            manager.addView(card, params); card.post { clampAndUpdate() }
        } catch (_: Exception) { content = null; parameters = null; runtime.engine.error("Android no permitió mostrar la cápsula. Revisa el permiso de superposición.") }
    }
    private fun clampAndUpdate() {
        val card = content ?: return; val params = parameters ?: return
        if (!card.isAttachedToWindow) return
        val area = screen()
        val target = CapsulePlacement.clamp(params.x, params.y, area.width(), area.height(), params.width, card.height, dp(12))
        params.x = target.x; params.y = target.y
        runCatching { manager.updateViewLayout(card, params) }
    }
    private fun refreshBounds() {
        parameters?.width = min(dp(420), screen().width() - dp(24)).coerceAtLeast(1)
        content?.post { clampAndUpdate() }
    }
    fun update(state: AssistantState) { content?.update(state) }
    fun hide() { content?.let { runCatching { manager.removeViewImmediate(it) } }; content = null; parameters = null }
}

/** Shared by the hands-free overlay and Android's assistant gesture. */
class OverlayContent(context: Context, private val callbacks: CapsuleCallbacks = CapsuleCallbacks(), private val animate: Boolean = true) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val accent = Color.rgb(155, 203, 255)
    private val surface = CircuitSurface(density)
    private val core = CircuitCore(context)
    private val label = text("XYLON", 10f, accent)
    private val summary = text("Pregunta a Xylon", 15f)
    private val detail = text("", 15f)
    private val details = LinearLayout(context)
    private val toggle = LinearLayout(context)
    private val microphone: ImageButton
    private var phase = VoicePhase.Idle
    private var expanded = false
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var dragged = false
    var onDrag: ((Float, Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null
    var onConfigurationUpdate: (() -> Unit)? = null
    private var animationAllowed = true
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 4800; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { frame ->
            val progress = frame.animatedValue as Float
            surface.progress = progress; surface.invalidateSelf(); core.progress = progress; core.invalidate()
        }
    }
    private fun dp(value: Int) = (value * density).roundToInt()
    private fun text(value: String, size: Float, tint: Int = Color.rgb(239, 245, 255)) = TextView(context).apply {
        text = value; textSize = size; setTextColor(tint); includeFontPadding = false
    }
    private fun button(icon: String, description: String, click: () -> Unit) = ImageButton(context).apply {
        contentDescription = description; setImageDrawable(CapsuleIcon(icon, accent)); scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = RippleDrawable(ColorStateList.valueOf(Color.argb(55, 120, 182, 255)), GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(90, 38, 49, 74)) }, null)
        setOnClickListener { click() }
    }
    init {
        id = R.id.xylon_capsule
        orientation = VERTICAL; setPadding(dp(3), dp(3), dp(3), dp(3))
        layoutParams = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        details.orientation = VERTICAL; details.visibility = GONE; details.setPadding(dp(19), dp(17), dp(19), dp(6))
        details.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.rgb(20, 26, 42), Color.rgb(9, 14, 25))).apply { cornerRadius = dp(24).toFloat(); setStroke(dp(1), Color.rgb(55, 76, 110)) }
        details.addView(text("LA RESPUESTA, A TU RITMO", 10f, accent).apply { letterSpacing = .12f }, LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))
        detail.setLineSpacing(dp(4).toFloat(), 1f)
        val scrollHeight = min(dp(188), (resources.displayMetrics.heightPixels * .3f).roundToInt()).coerceAtLeast(dp(64))
        details.addView(ScrollView(context).apply { addView(detail) }, LayoutParams(LayoutParams.MATCH_PARENT, scrollHeight))
        val actions = LinearLayout(context).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        fun action(value: String, click: () -> Unit) = Button(context).apply {
            text = value; textSize = 12f; isAllCaps = false; setTextColor(accent); background = null
            minimumWidth = 0; minWidth = 0; setOnClickListener { click() }
        }
        actions.addView(action("Abrir app", callbacks.openApp), LayoutParams(0, dp(48), 1f))
        actions.addView(action("Detener", callbacks.stop), LayoutParams(0, dp(48), 1f)); details.addView(actions)
        addView(details, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(10), dp(8), dp(10)); background = surface }
        core.id = R.id.xylon_capsule_handle; core.contentDescription = "Circuito de Xylon"; core.setOnClickListener { toggleExpanded() }
        core.setOnTouchListener { view, event ->
            if (onDrag == null) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastRawX = event.rawX; lastRawY = event.rawY; dragged = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - lastRawX; val dy = event.rawY - lastRawY
                    if (dragged || abs(dx) + abs(dy) > ViewConfiguration.get(context).scaledTouchSlop) {
                        dragged = true; onDrag?.invoke(dx, dy); lastRawX = event.rawX; lastRawY = event.rawY
                    }; true
                }
                MotionEvent.ACTION_UP -> { if (dragged) onDragEnd?.invoke() else view.performClick(); true }
                MotionEvent.ACTION_CANCEL -> { if (dragged) onDragEnd?.invoke(); true }
                else -> false
            }
        }
        bar.addView(core, LayoutParams(dp(48), dp(48)))
        toggle.orientation = VERTICAL; toggle.gravity = Gravity.CENTER_VERTICAL; toggle.setPadding(dp(10), 0, dp(6), 0); toggle.minimumHeight = dp(58)
        label.letterSpacing = .10f; label.maxLines = 1; label.ellipsize = TextUtils.TruncateAt.END
        updateChevron()
        summary.maxLines = 2; summary.ellipsize = TextUtils.TruncateAt.END; summary.setLineSpacing(dp(2).toFloat(), 1f)
        toggle.addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        toggle.addView(summary, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
        toggle.contentDescription = "Expandir respuesta"; toggle.setOnClickListener { toggleExpanded() }
        bar.addView(toggle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        microphone = button("mic", "Hablar") { if (phase == VoicePhase.Listening) callbacks.stop() else callbacks.listen() }
        bar.addView(microphone, LayoutParams(dp(48), dp(48)))
        bar.addView(button("close", "Cerrar superposición", callbacks.close), LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(3) })
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private fun toggleExpanded() {
        expanded = !expanded; details.visibility = if (expanded) VISIBLE else GONE
        toggle.contentDescription = if (expanded) "Contraer respuesta" else "Expandir respuesta"
        updateChevron()
    }
    private fun updateChevron() { label.setCompoundDrawablesRelative(null, null, CapsuleIcon(if (expanded) "collapse" else "expand", accent).apply { setBounds(0, 0, dp(14), dp(14)) }, null) }
    fun update(state: AssistantState) {
        if (phase != state.phase && state.phase == VoicePhase.Listening && expanded) toggleExpanded()
        phase = state.phase; surface.phase = phase; surface.error = state.error != null; core.phase = phase
        label.text = if (state.error != null) "XYLON · ATENCIÓN" else "XYLON · " + when (phase) { VoicePhase.Listening -> "ESCUCHANDO"; VoicePhase.Thinking -> "PENSANDO"; VoicePhase.Speaking -> "RESPONDIENDO"; VoicePhase.Idle -> "A TU LADO" }
        val response = state.error ?: state.messages.lastOrNull { !it.user }?.text ?: state.notice ?: "Dime qué necesitas, con tus propias palabras."
        detail.text = if (phase == VoicePhase.Thinking) "Estoy preparando una respuesta a tu petición." else response
        summary.text = state.error ?: when (phase) {
            VoicePhase.Listening -> "Te escucho. Habla con naturalidad."
            VoicePhase.Thinking -> "Conectando tus ideas…"
            VoicePhase.Speaking -> response.replace(Regex("\\s+"), " ").trim()
            VoicePhase.Idle -> if (state.messages.isEmpty() && state.notice == null) "Pregunta a Xylon" else response.replace(Regex("\\s+"), " ").trim()
        }
        microphone.contentDescription = if (phase == VoicePhase.Listening) "Detener escucha" else "Hablar"
        microphone.setImageDrawable(CapsuleIcon(if (phase == VoicePhase.Listening) "stop" else "mic", accent))
        surface.invalidateSelf(); core.invalidate()
        updateAnimation()
    }
    fun pauseAnimation() { animationAllowed = false; animator.cancel() }
    fun resumeAnimation() { animationAllowed = true; updateAnimation() }
    private fun updateAnimation() {
        if (animate && animationAllowed && isAttachedToWindow && windowVisibility == VISIBLE && isShown && ValueAnimator.areAnimatorsEnabled()) {
            if (!animator.isStarted) animator.start()
        } else animator.cancel()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); updateAnimation() }
    override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); updateAnimation() }
    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); updateAnimation() }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); onConfigurationUpdate?.invoke() }
}
