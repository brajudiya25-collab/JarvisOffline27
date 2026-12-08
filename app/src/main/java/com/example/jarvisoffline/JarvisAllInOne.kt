package com.example.jarvisoffline

import android.Manifest
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.text.InputType
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// ============================================================================
// 1. ARC REACTOR HUD VIEW
// ============================================================================

class ArcReactorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class State {
        IDLE,
        LISTENING,
        THINKING,
        SPEAKING
    }

    private var currentState: State = State.IDLE
    private var pulsePhase: Float = 0f

    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#00E5FF")
    }

    private val innerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#7BE8FF")
    }

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#18FFFF")
    }

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1400L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulsePhase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        animator.start()
    }

    fun setState(state: State) {
        currentState = state
        when (state) {
            State.IDLE -> {
                outerRingPaint.color = Color.parseColor("#00E5FF")
                corePaint.color = Color.parseColor("#00B8D4")
            }
            State.LISTENING -> {
                outerRingPaint.color = Color.parseColor("#69F0AE")
                corePaint.color = Color.parseColor("#00E676")
            }
            State.THINKING -> {
                outerRingPaint.color = Color.parseColor("#FFD740")
                corePaint.color = Color.parseColor("#FFC400")
            }
            State.SPEAKING -> {
                outerRingPaint.color = Color.parseColor("#40C4FF")
                corePaint.color = Color.parseColor("#80D8FF")
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = min(cx, cy) - 12f
        if (maxRadius <= 10f) return

        val pulseScale = when (currentState) {
            State.IDLE -> 0.96f + 0.04f * sin(pulsePhase * Math.PI.toFloat() * 2f)
            State.LISTENING, State.SPEAKING -> 0.92f + 0.08f * sin(pulsePhase * Math.PI.toFloat() * 4f)
            State.THINKING -> 0.95f + 0.05f * cos(pulsePhase * Math.PI.toFloat() * 6f)
        }

        canvas.drawCircle(cx, cy, maxRadius * pulseScale, outerRingPaint)
        canvas.drawCircle(cx, cy, maxRadius * 0.72f, innerRingPaint)
        canvas.drawCircle(cx, cy, maxRadius * 0.34f * pulseScale, corePaint)
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }
}

// ============================================================================
// 2. SETTINGS MANAGER
// ============================================================================

class JarvisSettingsManager(context: Context) {

    private val prefs = context.getSharedPreferences("jarvis_core_settings", Context.MODE_PRIVATE)

    fun getWakeName(): String =
        prefs.getString("wake_name", "Jarvis").orEmpty().ifBlank { "Jarvis" }

    fun setWakeName(name: String) {
        prefs.edit().putString("wake_name", name.trim().ifBlank { "Jarvis" }).apply()
    }

    fun getUserTitle(): String =
        prefs.getString("user_title", "Boss").orEmpty().ifBlank { "Boss" }

    fun setUserTitle(title: String) {
        prefs.edit().putString("user_title", title.trim().ifBlank { "Boss" }).apply()
    }

    fun getLanguageTag(): String =
        prefs.getString("language_tag", "hi-IN").orEmpty().ifBlank { "hi-IN" }

    fun setLanguageTag(tag: String) {
        prefs.edit().putString("language_tag", tag.trim().ifBlank { "hi-IN" }).apply()
    }

    fun getVoiceMode(): String =
        prefs.getString("voice_mode", "AUTO").orEmpty().ifBlank { "AUTO" }

    fun setVoiceSelection(mode: String, specificVoiceName: String?) {
        prefs.edit()
            .putString("voice_mode", mode.trim().ifBlank { "AUTO" })
            .putString("voice_specific_name", specificVoiceName)
            .apply()
    }

    fun isBackgroundGuardEnabled(): Boolean =
        prefs.getBoolean("background_guard_enabled", true)

    fun setBackgroundGuardEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("background_guard_enabled", enabled).apply()
    }

    fun getAiEndpointUrl(): String =
        prefs.getString("ai_worker_endpoint", "").orEmpty()

    fun setAiEndpointUrl(url: String) {
        prefs.edit().putString("ai_worker_endpoint", url.trim()).apply()
    }

    fun getAiApiKey(): String =
        prefs.getString("ai_worker_api_key", "").orEmpty()

    fun setAiApiKey(apiKey: String) {
        prefs.edit().putString("ai_worker_api_key", apiKey.trim()).apply()
    }

    fun getAiModelName(): String =
        prefs.getString("ai_worker_model", "gpt-4o-mini").orEmpty().ifBlank { "gpt-4o-mini" }

    fun setAiModelName(model: String) {
        val clean = model.trim().ifBlank { "gpt-4o-mini" }
        prefs.edit().putString("ai_worker_model", clean).apply()
    }

    fun applyVoiceToTts(tts: TextToSpeech?, mode: String, specificVoiceName: String?) {
        val engine = tts ?: return
        val locale = Locale.forLanguageTag(getLanguageTag())
        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale("en", "IN"))
        }

        val voices = engine.voices ?: return
        if (!specificVoiceName.isNullOrBlank()) {
            voices.firstOrNull { it.name == specificVoiceName }?.let {
                engine.voice = it
                return
            }
        }

        val selected: Voice? = when (mode.uppercase(Locale.ROOT)) {
            "MALE" -> voices.firstOrNull {
                !it.isNetworkConnectionRequired &&
                    (it.name.contains("male", ignoreCase = true) || it.name.contains("en-in-x-enc", ignoreCase = true))
            }
            "FEMALE" -> voices.firstOrNull {
                !it.isNetworkConnectionRequired &&
                    (it.name.contains("female", ignoreCase = true) || it.name.contains("en-in-x-end", ignoreCase = true))
            }
            else -> null
        }
        if (selected != null) {
            engine.voice = selected
        }
    }
}

// ============================================================================
// 3. PIN SECURITY VAULT & VOICE/DIALOG PIN GATE
// ============================================================================

class PinSecurityManager(context: Context) {

    private val prefs = context.getSharedPreferences("jarvis_pin_vault", Context.MODE_PRIVATE)
    private val maxFailedAttempts = 3
    private val lockoutDurationMs = 30_000L

    init {
        if (!prefs.contains("pin_hash")) {
            setNewPin("1234")
        }
    }

    fun setNewPin(pin: String): Boolean {
        val clean = pin.trim()
        if (clean.length < 4 || !clean.all { it.isDigit() }) return false

        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = hashPin(clean, salt)
        prefs.edit()
            .putString("pin_salt", salt.joinToString(",") { (it.toInt() and 0xFF).toString() })
            .putString("pin_hash", hash.joinToString(",") { (it.toInt() and 0xFF).toString() })
            .putInt("failed_attempts", 0)
            .putLong("lockout_until_ms", 0L)
            .apply()
        return true
    }

    fun verifyPin(candidatePin: String): Boolean {
        if (isLockedOut()) return false
        val clean = candidatePin.trim()
        if (clean.isEmpty()) {
            registerFailure()
            return false
        }

        val saltStr = prefs.getString("pin_salt", null) ?: return false
        val hashStr = prefs.getString("pin_hash", null) ?: return false
        val salt = saltStr.split(",").mapNotNull { it.toIntOrNull()?.toByte() }.toByteArray()
        val expected = hashStr.split(",").mapNotNull { it.toIntOrNull()?.toByte() }.toByteArray()
        if (salt.isEmpty() || expected.isEmpty()) return false

        val actual = hashPin(clean, salt)
        val matches = constantTimeEquals(actual, expected)
        if (matches) {
            prefs.edit().putInt("failed_attempts", 0).putLong("lockout_until_ms", 0L).apply()
            return true
        } else {
            registerFailure()
            return false
        }
    }

    fun isLockedOut(): Boolean = remainingLockSeconds() > 0L

    fun remainingLockSeconds(): Long {
        val until = prefs.getLong("lockout_until_ms", 0L)
        val remainingMs = until - System.currentTimeMillis()
        return if (remainingMs > 0L) (remainingMs + 999L) / 1000L else 0L
    }

    private fun registerFailure() {
        val nextFailures = prefs.getInt("failed_attempts", 0) + 1
        val editor = prefs.edit().putInt("failed_attempts", nextFailures)
        if (nextFailures >= maxFailedAttempts) {
            editor.putLong("lockout_until_ms", System.currentTimeMillis() + lockoutDurationMs)
            editor.putInt("failed_attempts", 0)
        }
        editor.apply()
    }

    private fun hashPin(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 10_000, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return factory.generateSecret(spec).encoded
    }

    private fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }
}

class VoicePinSessionBridge {
    private var activeConsumer: ((spokenText: String) -> Unit)? = null

    fun attach(consumer: (spokenText: String) -> Unit) {
        activeConsumer = consumer
    }

    fun detach() {
        activeConsumer = null
    }

    fun deliverSpokenPin(spokenText: String): Boolean {
        val listener = activeConsumer ?: return false
        listener(spokenText)
        return true
    }
}

class PinGateHelper(
    private val context: Context,
    private val pinManager: PinSecurityManager,
    private val voicePinBridge: VoicePinSessionBridge? = null,
    private val onStartVoicePinCapture: (() -> Unit)? = null
) {

    fun requestPinThenRun(
        promptTitle: String = "SECURITY PIN REQUIRED",
        promptSubtitle: String = "Enter or speak your security PIN to continue.",
        onDenied: (message: String) -> Unit = {},
        onVerified: () -> Unit
    ) {
        if (pinManager.isLockedOut()) {
            val secs = pinManager.remainingLockSeconds()
            val msg = "Too many wrong PIN attempts. Locked for $secs seconds."
            onDenied(msg)
            showStatusNotice("LOCKOUT ACTIVE", msg)
            return
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 36, 44, 32)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0A1322"))
                cornerRadius = 26f
                setStroke(3, Color.parseColor("#00E5FF"))
            }
        }

        val titleView = TextView(context).apply {
            text = promptTitle
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 17f
            setPadding(0, 0, 0, 10)
        }

        val subtitleView = TextView(context).apply {
            text = promptSubtitle
            setTextColor(Color.parseColor("#B0BEC5"))
            textSize = 13f
            setPadding(0, 0, 0, 18)
        }

        val pinInput = EditText(context).apply {
            hint = "Enter or speak 4+ digit PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#607D8B"))
            textSize = 16f
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#102038"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#26547C"))
            }
        }

        val errorView = TextView(context).apply {
            text = ""
            setTextColor(Color.parseColor("#FF5252"))
            textSize = 12f
            setPadding(0, 12, 0, 0)
        }

        val speakPinBtn = Button(context).apply {
            text = "SPEAK PIN"
            setTextColor(Color.parseColor("#00E5FF"))
            setBackgroundColor(Color.parseColor("#102A43"))
            visibility = if (onStartVoicePinCapture != null) View.VISIBLE else View.GONE
        }

        val buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 22, 0, 0)
        }

        val cancelBtn = Button(context).apply {
            text = "CANCEL"
            setTextColor(Color.parseColor("#90CAF9"))
            setBackgroundColor(Color.parseColor("#132033"))
        }

        val unlockBtn = Button(context).apply {
            text = "VERIFY PIN"
            setTextColor(Color.parseColor("#04101A"))
            setBackgroundColor(Color.parseColor("#00E5FF"))
        }

        val btnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(12, 0, 0, 0)
        }

        buttonRow.addView(speakPinBtn, btnParams)
        buttonRow.addView(cancelBtn, btnParams)
        buttonRow.addView(unlockBtn, btnParams)

        container.addView(titleView)
        container.addView(subtitleView)
        container.addView(pinInput)
        container.addView(errorView)
        container.addView(buttonRow)

        val dialog = AlertDialog.Builder(context)
            .setView(container)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        fun attemptVerify(candidatePin: String) {
            if (pinManager.isLockedOut()) {
                val secs = pinManager.remainingLockSeconds()
                errorView.text = "Locked out. Try again in $secs seconds."
                return
            }

            if (pinManager.verifyPin(candidatePin.trim())) {
                voicePinBridge?.detach()
                dialog.dismiss()
                onVerified()
            } else {
                if (pinManager.isLockedOut()) {
                    val secs = pinManager.remainingLockSeconds()
                    errorView.text = "Too many wrong attempts. Locked for $secs seconds."
                } else {
                    errorView.text = "Incorrect PIN. Try typing or tapping SPEAK PIN."
                    pinInput.text.clear()
                }
            }
        }

        voicePinBridge?.attach { spokenText ->
            val digits = extractDigits(spokenText)
            if (digits.isEmpty()) {
                errorView.text = "No digits heard in \"$spokenText\". Say your PIN digits clearly."
            } else {
                pinInput.setText(digits)
                errorView.text = ""
                attemptVerify(digits)
            }
        }

        dialog.setOnDismissListener {
            voicePinBridge?.detach()
        }

        speakPinBtn.setOnClickListener {
            if (pinManager.isLockedOut()) {
                val secs = pinManager.remainingLockSeconds()
                errorView.text = "Locked out. Try again in $secs seconds."
                return@setOnClickListener
            }
            errorView.text = "Listening for PIN..."
            onStartVoicePinCapture?.invoke()
        }

        cancelBtn.setOnClickListener {
            voicePinBridge?.detach()
            dialog.dismiss()
            onDenied("PIN verification cancelled.")
        }

        unlockBtn.setOnClickListener {
            attemptVerify(pinInput.text.toString())
        }

        dialog.show()
    }

    private fun extractDigits(text: String): String {
        val wordMap = mapOf(
            "zero" to "0", "oh" to "0", "one" to "1", "two" to "2", "three" to "3",
            "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8",
            "nine" to "9", "shunya" to "0", "ek" to "1", "do" to "2", "teen" to "3",
            "char" to "4", "paanch" to "5", "panch" to "5", "chhe" to "6", "chha" to "6",
            "saat" to "7", "aath" to "8", "nau" to "9"
        )
        val out = StringBuilder()
        text.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .forEach { token ->
                val onlyDigits = token.filter { it.isDigit() }
                if (onlyDigits.isNotEmpty()) out.append(onlyDigits)
                else wordMap[token]?.let { out.append(it) }
            }
        return out.toString()
    }

    private fun showStatusNotice(heading: String, body: String) {
        AlertDialog.Builder(context)
            .setTitle(heading)
            .setMessage(body)
            .setPositiveButton("OK", null)
            .show()
    }
}

// ============================================================================
// 4. SETTINGS CONTROL BOX DIALOG
// ============================================================================

class JarvisSettingsBoxDialog(
    private val context: Context,
    private val settings: JarvisSettingsManager,
    private val pinManager: PinSecurityManager,
    private val ttsProvider: () -> TextToSpeech?,
    private val onStopAllCommands: (() -> Unit)? = null,
    private val onSaved: (summaryMessage: String) -> Unit
) {

    fun show() {
        val scroll = ScrollView(context)

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 40, 44, 36)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0A1322"))
                cornerRadius = 28f
                setStroke(3, Color.parseColor("#00E5FF"))
            }
        }

        val titleView = TextView(context).apply {
            text = "J.A.R.V.I.S // CONTROL BOX"
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 18f
            setPadding(0, 0, 0, 24)
        }
        box.addView(titleView)

        box.addView(makeLabel("WAKE NAME"))
        val wakeInput = makeInputBox(settings.getWakeName())
        box.addView(wakeInput)

        box.addView(makeLabel("ADDRESS USER AS (BOSS / SIR / BHAI / NAME)"))
        val addressInput = makeInputBox(settings.getUserTitle())
        box.addView(addressInput)

        box.addView(makeLabel("LANGUAGE"))
        val langCodes = listOf("en-IN", "hi-IN", "gu-IN")
        val langLabels = listOf("English (en-IN)", "Hindi (hi-IN)", "Gujarati (gu-IN)")
        val langSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, langLabels)
            val idx = langCodes.indexOfFirst { it.equals(settings.getLanguageTag(), ignoreCase = true) }
            if (idx >= 0) setSelection(idx)
            setBackgroundColor(Color.parseColor("#11223A"))
        }
        box.addView(langSpinner)

        box.addView(makeLabel("VOICE PERSONA"))
        val voiceModes = listOf("AUTO", "MALE", "FEMALE", "PERSONAL")
        val voiceSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, voiceModes)
            val vIdx = voiceModes.indexOfFirst { it.equals(settings.getVoiceMode(), ignoreCase = true) }
            if (vIdx >= 0) setSelection(vIdx)
            setBackgroundColor(Color.parseColor("#11223A"))
        }
        box.addView(voiceSpinner)

        box.addView(makeLabel("BACKGROUND STANDBY MODE"))
        @Suppress("UseSwitchCompatOrMaterialCode")
        val backgroundSwitch = Switch(context).apply {
            text = "Run call & standby guard in background"
            isChecked = settings.isBackgroundGuardEnabled()
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(20, 16, 20, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#102038"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#26547C"))
            }
        }
        box.addView(backgroundSwitch)

        box.addView(makeLabel("AI WORKER URL"))
        val aiUrlInput = makeInputBox(settings.getAiEndpointUrl()).apply {
            hint = "https://.../v1/chat/completions"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        box.addView(aiUrlInput)

        box.addView(makeLabel("AI WORKER API KEY"))
        val aiKeyInput = makeInputBox(settings.getAiApiKey()).apply {
            hint = "Optional Bearer API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(aiKeyInput)

        box.addView(makeLabel("AI WORKER MODEL"))
        val aiModelInput = makeInputBox(settings.getAiModelName()).apply {
            hint = "e.g. gpt-4o-mini"
        }
        box.addView(aiModelInput)

        box.addView(makeLabel("NEW SECURITY PIN (OPTIONAL, 4+ DIGITS)"))
        val newPinInput = makeInputBox("").apply {
            hint = "Leave blank to keep current PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        box.addView(newPinInput)

        val stopAllBtn = Button(context).apply {
            text = "STOP ALL COMMANDS"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#C62828"))
            visibility = if (onStopAllCommands != null) View.VISIBLE else View.GONE
        }
        val stopParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(0, 24, 0, 4)
        }
        box.addView(stopAllBtn, stopParams)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 20, 0, 0)
        }

        val cancelBtn = Button(context).apply {
            text = "CANCEL"
            setTextColor(Color.parseColor("#90CAF9"))
            setBackgroundColor(Color.parseColor("#132033"))
        }

        val saveBtn = Button(context).apply {
            text = "SAVE CHANGES"
            setTextColor(Color.parseColor("#04101A"))
            setBackgroundColor(Color.parseColor("#00E5FF"))
        }

        val btnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(16, 0, 0, 0)
        }

        btnRow.addView(cancelBtn, btnParams)
        btnRow.addView(saveBtn, btnParams)
        box.addView(btnRow)

        scroll.addView(box)

        val dialog = AlertDialog.Builder(context)
            .setView(scroll)
            .create()

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        stopAllBtn.setOnClickListener {
            dialog.dismiss()
            onStopAllCommands?.invoke()
        }

        cancelBtn.setOnClickListener {
            dialog.dismiss()
        }

        saveBtn.setOnClickListener {
            val chosenWake = wakeInput.text.toString().trim()
            val chosenAddress = addressInput.text.toString().trim()
            val chosenLang = langCodes[langSpinner.selectedItemPosition]
            val chosenVoiceMode = voiceModes[voiceSpinner.selectedItemPosition]
            val chosenBackgroundEnabled = backgroundSwitch.isChecked
            val chosenAiUrl = aiUrlInput.text.toString().trim()
            val chosenAiKey = aiKeyInput.text.toString().trim()
            val chosenAiModel = aiModelInput.text.toString().trim()
            val chosenNewPin = newPinInput.text.toString().trim()

            if (chosenNewPin.isNotEmpty()) {
                val pinUpdated = pinManager.setNewPin(chosenNewPin)
                if (!pinUpdated) {
                    Toast.makeText(context, "PIN kam se kam 4 digits ka hona chahiye", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
            }

            settings.setWakeName(chosenWake)
            settings.setUserTitle(chosenAddress)
            settings.setLanguageTag(chosenLang)
            settings.setBackgroundGuardEnabled(chosenBackgroundEnabled)
            settings.setAiEndpointUrl(chosenAiUrl)
            settings.setAiApiKey(chosenAiKey)
            settings.setAiModelName(chosenAiModel)
            settings.setVoiceSelection(chosenVoiceMode, null)
            settings.applyVoiceToTts(ttsProvider(), mode = chosenVoiceMode, specificVoiceName = null)

            dialog.dismiss()
            onSaved(
                "Settings updated: Wake '${settings.getWakeName()}', Title '${settings.getUserTitle()}', " +
                    "Background ${if (chosenBackgroundEnabled) "ON" else "OFF"}, " +
                    "Lang '${settings.getLanguageTag()}', Voice '$chosenVoiceMode', Model '${settings.getAiModelName()}'."
            )
        }

        dialog.show()
    }

    private fun makeLabel(text: String): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor("#7BE8FF"))
            textSize = 12f
            setPadding(0, 14, 0, 6)
        }
    }

    private fun makeInputBox(initialValue: String): EditText {
        return EditText(context).apply {
            setText(initialValue)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#607D8B"))
            textSize = 14f
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#102038"))
                cornerRadius = 14f
                setStroke(2, Color.parseColor("#26547C"))
            }
        }
    }
}

// ============================================================================
// 5. SPEECH RECOGNIZER ERROR CLASSIFIER
// ============================================================================

enum class HandsFreeErrorAction {
    END_WINDOW_SILENTLY,
    RETRY_ONCE_IF_BUSY,
    STOP_AND_NOTIFY
}

object HandsFreeSpeechErrorHandler {

    fun classify(errorCode: Int, isInFollowUpWindow: Boolean, retryCount: Int): HandsFreeErrorAction {
        return when (errorCode) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_CLIENT -> HandsFreeErrorAction.END_WINDOW_SILENTLY

            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                if (isInFollowUpWindow && retryCount < 1) {
                    HandsFreeErrorAction.RETRY_ONCE_IF_BUSY
                } else {
                    HandsFreeErrorAction.END_WINDOW_SILENTLY
                }
            }

            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> HandsFreeErrorAction.STOP_AND_NOTIFY

            else -> HandsFreeErrorAction.END_WINDOW_SILENTLY
        }
    }

    fun readableMessage(errorCode: Int): String {
        return when (errorCode) {
            SpeechRecognizer.ERROR_NO_MATCH -> "No speech matched. Hands-free listening paused."
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out. Tap core to speak."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer was busy. Returning to standby."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission missing."
            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error occurred."
            else -> "Voice input stopped (code $errorCode)."
        }
    }
}

// ============================================================================
// 6. UPI PAYEE STORE, CONFIRMATION & PAYMENT ROUTER
// ============================================================================

data class PayeeUpsertRequest(val name: String, val upiId: String)
data class ParsedPaymentRequest(val payeeName: String?, val amount: String?, val appHint: String?)
data class ConfirmedPaymentRequest(val request: ParsedPaymentRequest, val resolvedUpiId: String?)

class UpiPayeeStore(context: Context) {
    private val prefs = context.getSharedPreferences("jarvis_upi_payees", Context.MODE_PRIVATE)

    fun getAllPayees(): Map<String, String> {
        val raw = prefs.getString("payees_json", "{}") ?: "{}"
        val obj = JSONObject(raw)
        val map = LinkedHashMap<String, String>()
        obj.keys().forEach { key ->
            map[key] = obj.optString(key)
        }
        return map
    }

    fun savePayee(name: String, upiId: String) {
        val map = getAllPayees().toMutableMap()
        map[name.lowercase(Locale.ROOT).trim()] = upiId.trim()
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString("payees_json", obj.toString()).apply()
    }

    fun deletePayee(name: String): Boolean {
        val map = getAllPayees().toMutableMap()
        val removed = map.remove(name.lowercase(Locale.ROOT).trim()) != null
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString("payees_json", obj.toString()).apply()
        return removed
    }

    fun findUpiId(name: String): String? =
        getAllPayees()[name.lowercase(Locale.ROOT).trim()]
}

object PendingPaymentCancelHelper {
    private val cancelWords = setOf(
        "cancel", "cancel payment", "stop", "stop payment", "radd", "radd karo", "band karo"
    )

    fun isImmediateCancel(rawSpoken: String): Boolean {
        val clean = rawSpoken.lowercase(Locale.ROOT).trim()
        return clean in cancelWords || cancelWords.any { clean.startsWith("$it ") }
    }
}

object PaymentConfirmationHelper {
    private val yesPhrases = setOf(
        "yes", "yeah", "yep", "confirm", "confirmed", "proceed",
        "haan", "han", "ha", "bilkul", "thik hai", "theek hai", "bhejo", "karo"
    )

    private val noPhrases = setOf(
        "no", "nope", "cancel", "stop", "abort",
        "nahi", "nahin", "mat karo", "ruko", "radd"
    )

    fun buildConfirmationPrompt(
        request: ParsedPaymentRequest,
        resolvedUpiId: String?,
        langTag: String = "hi-IN"
    ): String {
        val amtPart = request.amount?.let { "₹$it" } ?: "specified amount"
        val payeePart = when {
            !request.payeeName.isNullOrBlank() && !resolvedUpiId.isNullOrBlank() ->
                "${request.payeeName} ($resolvedUpiId)"
            !request.payeeName.isNullOrBlank() -> request.payeeName
            !resolvedUpiId.isNullOrBlank() -> resolvedUpiId
            else -> "selected recipient"
        }

        val isHindi = langTag.startsWith("hi", ignoreCase = true) ||
            langTag.startsWith("gu", ignoreCase = true)

        return if (isHindi) {
            "PIN verify ho gaya. Kya main $payeePart ko $amtPart bhejne ke liye payment app kholoon? Haan ya nahi bolein."
        } else {
            "PIN verified. Should I open the UPI app to send $amtPart to $payeePart? Say yes or no."
        }
    }

    fun isAffirmative(rawSpoken: String): Boolean {
        val clean = rawSpoken.lowercase(Locale.ROOT).trim()
        if (clean.isEmpty()) return false
        if (clean in yesPhrases) return true
        return clean.split(Regex("\\s+")).take(2).any { it in yesPhrases }
    }

    fun isNegative(rawSpoken: String): Boolean {
        val clean = rawSpoken.lowercase(Locale.ROOT).trim()
        if (clean.isEmpty()) return false
        if (clean in noPhrases) return true
        return clean.split(Regex("\\s+")).take(2).any { it in noPhrases }
    }
}

class UpiPaymentRouter(
    private val context: Context,
    private val payeeStore: UpiPayeeStore
) {

    fun isListPayeesCommand(rawSpoken: String): Boolean {
        val cmd = rawSpoken.lowercase(Locale.ROOT).trim()
        val hasPayeeWord = "payee" in cmd || "payees" in cmd || "upi list" in cmd || "saved upi" in cmd
        val hasListWord = "list" in cmd || "show" in cmd || "check" in cmd || "batao" in cmd ||
            "dikhao" in cmd || "kaun" in cmd || "kon" in cmd || "who" in cmd
        return hasPayeeWord && hasListWord
    }

    fun buildSavedPayeesSummary(): String {
        val payees = payeeStore.getAllPayees()
        if (payees.isEmpty()) {
            return "Koi saved UPI payee nahi mila. Aap add payee bolkar naya payee save kar sakte hain."
        }
        val entries = payees.entries.mapIndexed { idx, (name, upiId) ->
            val titleName = name.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.getDefault()) else ch.toString()
            }
            "${idx + 1}. $titleName ($upiId)"
        }
        return "Saved UPI payees (${entries.size}): ${entries.joinToString(", ")}."
    }

    fun parseAddPayeeCommand(rawSpoken: String): PayeeUpsertRequest? {
        val regex = Regex("(?:add|save)\\s+payee\\s+([a-z0-9_ ]+?)\\s+(?:upi\\s+)?([a-z0-9._-]+@[a-z0-9._-]+)", RegexOption.IGNORE_CASE)
        val match = regex.find(rawSpoken) ?: return null
        return PayeeUpsertRequest(match.groupValues[1].trim(), match.groupValues[2].trim())
    }

    fun parseDeletePayeeCommand(rawSpoken: String): String? {
        val regex = Regex("(?:delete|remove)\\s+payee\\s+([a-z0-9_ ]+)", RegexOption.IGNORE_CASE)
        return regex.find(rawSpoken)?.groupValues?.get(1)?.trim()
    }

    fun saveVerifiedPayee(req: PayeeUpsertRequest): String {
        payeeStore.savePayee(req.name, req.upiId)
        return "Payee '${req.name}' (${req.upiId}) save ho gaya hai."
    }

    fun deleteVerifiedPayee(name: String): String {
        val deleted = payeeStore.deletePayee(name)
        return if (deleted) "Payee '$name' delete ho gaya hai." else "Payee '$name' nahi mila."
    }

    fun isQrScannerCommand(rawSpoken: String): Boolean {
        val cmd = rawSpoken.lowercase(Locale.ROOT)
        return "qr" in cmd && ("scan" in cmd || "scanner" in cmd || "open" in cmd || "kholo" in cmd)
    }

    fun openQrScanner(rawSpoken: String): String {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "UPI / QR scanner screen open kar diya hai."
        } catch (_: Exception) {
            "UPI scanner app open nahi ho saka."
        }
    }

    fun parsePaymentCommand(rawSpoken: String): ParsedPaymentRequest? {
        val lower = rawSpoken.lowercase(Locale.ROOT).trim()
        if (!("pay" in lower || "send" in lower || "bhejo" in lower || "upi" in lower)) return null
        val amount = Regex("\\b(\\d+(?:\\.\\d{1,2})?)\\b").find(lower)?.value
        val payee = Regex("(?:to|ko)\\s+([a-z0-9_@-]+)").find(lower)?.groupValues?.get(1)
        return ParsedPaymentRequest(payeeName = payee, amount = amount, appHint = null)
    }

    fun openUpiPaymentScreen(req: ParsedPaymentRequest): String {
        val resolvedId = req.payeeName?.let { payeeStore.findUpiId(it) } ?: req.payeeName
        val builder = Uri.parse("upi://pay").buildUpon()
        if (!resolvedId.isNullOrBlank()) {
            builder.appendQueryParameter("pa", resolvedId)
            builder.appendQueryParameter("pn", req.payeeName ?: resolvedId)
        }
        if (!req.amount.isNullOrBlank()) {
            builder.appendQueryParameter("am", req.amount)
        }
        builder.appendQueryParameter("cu", "INR")

        val intent = Intent(Intent.ACTION_VIEW, builder.build()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "UPI payment app open kar diya hai."
        } catch (_: Exception) {
            "Koi UPI app nahi mila jo upi://pay handle kare."
        }
    }
}

// ============================================================================
// 7. REPEAT CALL ASSISTANT, RECEIVER, FOREGROUND SERVICE & BOOT RECEIVER
// ============================================================================

data class RecordedCallNote(
    val id: String,
    val phoneNumber: String,
    val timestampMs: Long,
    val audioFilePath: String?,
    val transcriptOrNote: String,
    val isHeardByOwner: Boolean = false
)

class RepeatCallerGuard(context: Context) {

    private val prefs = context.getSharedPreferences("jarvis_repeat_calls", Context.MODE_PRIVATE)
    private val oneMinuteMs = 60_000L

    fun recordIncomingCallAndCheckRepeat(phoneNumber: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val cleanNumber = normalizePhone(phoneNumber)
        if (cleanNumber.isEmpty()) return false
        val lastCallMs = prefs.getLong("last_$cleanNumber", 0L)
        prefs.edit().putLong("last_$cleanNumber", nowMs).apply()
        return lastCallMs > 0L && (nowMs - lastCallMs) <= oneMinuteMs
    }

    fun saveCallNote(note: RecordedCallNote) {
        val list = getAllCallNotes().toMutableList().apply { add(0, note) }
        val arr = JSONArray()
        list.take(50).forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("phoneNumber", item.phoneNumber)
                    put("timestampMs", item.timestampMs)
                    put("audioFilePath", item.audioFilePath ?: "")
                    put("transcriptOrNote", item.transcriptOrNote)
                    put("isHeardByOwner", item.isHeardByOwner)
                }
            )
        }
        prefs.edit().putString("call_notes_json", arr.toString()).apply()
    }

    fun getUnheardCallNotes(): List<RecordedCallNote> =
        getAllCallNotes().filter { !it.isHeardByOwner }

    fun markAllNotesHeard() {
        val updated = getAllCallNotes().map { it.copy(isHeardByOwner = true) }
        val arr = JSONArray()
        updated.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("phoneNumber", item.phoneNumber)
                    put("timestampMs", item.timestampMs)
                    put("audioFilePath", item.audioFilePath ?: "")
                    put("transcriptOrNote", item.transcriptOrNote)
                    put("isHeardByOwner", item.isHeardByOwner)
                }
            )
        }
        prefs.edit().putString("call_notes_json", arr.toString()).apply()
    }

    fun getAllCallNotes(): List<RecordedCallNote> {
        val raw = prefs.getString("call_notes_json", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val result = mutableListOf<RecordedCallNote>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            result.add(
                RecordedCallNote(
                    id = obj.optString("id"),
                    phoneNumber = obj.optString("phoneNumber"),
                    timestampMs = obj.optLong("timestampMs"),
                    audioFilePath = obj.optString("audioFilePath").ifBlank { null },
                    transcriptOrNote = obj.optString("transcriptOrNote"),
                    isHeardByOwner = obj.optBoolean("isHeardByOwner", false)
                )
            )
        }
        return result
    }

    private fun normalizePhone(raw: String): String = raw.filter { it.isDigit() }.takeLast(10)
}

class JarvisCallAssistantController(
    private val context: Context,
    private val settings: JarvisSettingsManager,
    private val repeatCallerGuard: RepeatCallerGuard,
    private val speakLine: (text: String) -> Unit
) {
    private var mediaRecorder: MediaRecorder? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeRecordFile: File? = null
    private var activeCallerNumber: String = ""
    private var isRecording = false

    fun onIncomingCallRinging(phoneNumber: String) {
        if (!repeatCallerGuard.recordIncomingCallAndCheckRepeat(phoneNumber)) return
        activeCallerNumber = phoneNumber
        tryAnswerCallIfPermitted()
        startCallRecording(phoneNumber)
        val ownerTitle = settings.getUserTitle()
        speakLine("$ownerTitle abhi busy hain, aap mujhe boliye main unhe bata doonga.")
    }

    fun onCallEndedOrMessageCaptured(spokenMessageSummary: String = "Voice message recorded during repeat call.") {
        val savedPath = stopCallRecording()
        if (activeCallerNumber.isNotBlank()) {
            repeatCallerGuard.saveCallNote(
                RecordedCallNote(
                    id = UUID.randomUUID().toString(),
                    phoneNumber = activeCallerNumber,
                    timestampMs = System.currentTimeMillis(),
                    audioFilePath = savedPath,
                    transcriptOrNote = spokenMessageSummary,
                    isHeardByOwner = false
                )
            )
            activeCallerNumber = ""
        }
    }

    fun playLatestRecording(): String {
        val latest = repeatCallerGuard.getUnheardCallNotes().firstOrNull()
            ?: repeatCallerGuard.getAllCallNotes().firstOrNull()
            ?: return "Koi call recording available nahi hai."

        val path = latest.audioFilePath
        if (path.isNullOrBlank() || !File(path).exists()) {
            repeatCallerGuard.markAllNotesHeard()
            return "Audio file nahi mili, par ${latest.phoneNumber} ka note save hai: ${latest.transcriptOrNote}"
        }

        stopPlayback()
        mediaPlayer = MediaPlayer().apply {
            setDataSource(path)
            setOnCompletionListener {
                repeatCallerGuard.markAllNotesHeard()
                stopPlayback()
            }
            prepare()
            start()
        }
        return "${latest.phoneNumber} ki call recording chala raha hoon."
    }

    fun stopPlayback() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {
        } finally {
            mediaPlayer = null
        }
    }

    private fun tryAnswerCallIfPermitted() {
        val hasAnswerPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED
        if (hasAnswerPerm) {
            try {
                val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                telecom?.acceptRingingCall()
            } catch (_: Exception) {
            }
        }
    }

    private fun startCallRecording(phoneNumber: String) {
        if (isRecording) return
        val hasAudioPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudioPerm) return

        val dir = File(context.filesDir, "call_recordings").apply { mkdirs() }
        val cleanNum = phoneNumber.filter { it.isDigit() }.ifEmpty { "unknown" }
        val outFile = File(dir, "call_${cleanNum}_${System.currentTimeMillis()}.m4a")
        activeRecordFile = outFile

        try {
            val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            mediaRecorder = recorder
            isRecording = true
        } catch (_: Exception) {
            isRecording = false
            activeRecordFile = null
        }
    }

    private fun stopCallRecording(): String? {
        if (!isRecording) return activeRecordFile?.absolutePath
        val path = activeRecordFile?.absolutePath
        try {
            mediaRecorder?.stop()
            mediaRecorder?.release()
        } catch (_: Exception) {
        } finally {
            mediaRecorder = null
            isRecording = false
            activeRecordFile = null
        }
        return path
    }
}

class IncomingCallReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_CALL_STATE = "extra_call_state"
        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        private var lastRingingNumber: String? = null
        private var lastRingingTimestampMs: Long = 0L
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()

        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            val normalized = incomingNumber.filter { it.isDigit() }.takeLast(10)
            val now = System.currentTimeMillis()
            if (normalized.isNotEmpty() &&
                normalized == lastRingingNumber &&
                (now - lastRingingTimestampMs) < 1500L
            ) {
                return
            }
            lastRingingNumber = normalized
            lastRingingTimestampMs = now
        }

        val serviceIntent = Intent(context, CallMonitorService::class.java).apply {
            putExtra(EXTRA_CALL_STATE, state)
            putExtra(EXTRA_PHONE_NUMBER, incomingNumber)
        }

        if (state == TelephonyManager.EXTRA_STATE_RINGING && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }
}

class CallMonitorService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val CHANNEL_ID = "jarvis_call_monitor_channel"
        const val NOTIFICATION_ID = 4081
        const val EXTRA_BACKGROUND_STANDBY = "extra_background_standby"
    }

    private lateinit var settingsManager: JarvisSettingsManager
    private lateinit var repeatCallerGuard: RepeatCallerGuard
    private lateinit var callAssistantController: JarvisCallAssistantController
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private val pendingSpeechQueue = ArrayDeque<String>()
    private var isCallActiveOrRinging = false

    override fun onCreate() {
        super.onCreate()
        settingsManager = JarvisSettingsManager(this)
        repeatCallerGuard = RepeatCallerGuard(this)
        callAssistantController = JarvisCallAssistantController(
            context = this,
            settings = settingsManager,
            repeatCallerGuard = repeatCallerGuard,
            speakLine = { line -> speakCallLine(line) }
        )
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            settingsManager.applyVoiceToTts(tts, settingsManager.getVoiceMode(), null)
            while (pendingSpeechQueue.isNotEmpty()) {
                tts?.speak(pendingSpeechQueue.removeFirst(), TextToSpeech.QUEUE_ADD, null, "jarvis_call_line")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra(EXTRA_BACKGROUND_STANDBY, false) == true) {
            promoteToForeground()
            return START_STICKY
        }

        val state = intent?.getStringExtra(IncomingCallReceiver.EXTRA_CALL_STATE) ?: return START_NOT_STICKY
        val phoneNumber = intent.getStringExtra(IncomingCallReceiver.EXTRA_PHONE_NUMBER).orEmpty()

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                promoteToForeground()
                isCallActiveOrRinging = true
                callAssistantController.onIncomingCallRinging(phoneNumber)
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK -> isCallActiveOrRinging = true
            TelephonyManager.EXTRA_STATE_IDLE -> {
                if (isCallActiveOrRinging) {
                    isCallActiveOrRinging = false
                    callAssistantController.onCallEndedOrMessageCaptured()
                }
                stopForegroundCompat()
                stopSelfResult(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun speakCallLine(line: String) {
        if (line.isBlank()) return
        if (isTtsReady && tts != null) {
            tts?.speak(line, TextToSpeech.QUEUE_ADD, null, "jarvis_call_line")
        } else {
            pendingSpeechQueue.addLast(line)
        }
    }

    private fun promoteToForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "JARVIS Call Assistant",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("J.A.R.V.I.S Call Guard Active")
            .setContentText("Monitoring incoming call & repeat-call response")
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        callAssistantController.stopPlayback()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val settings = JarvisSettingsManager(context)
        if (!settings.isBackgroundGuardEnabled()) return

        val serviceIntent = Intent(context, CallMonitorService::class.java).apply {
            putExtra(CallMonitorService.EXTRA_BACKGROUND_STANDBY, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }
}

// ============================================================================
// 8. EMERGENCY STOP CONTROLLER & AI WORKER DISPATCHER
// ============================================================================

class EmergencyStopController(
    private val speechRecognizerProvider: () -> SpeechRecognizer?,
    private val ttsProvider: () -> TextToSpeech?,
    private val callAssistantControllerProvider: () -> JarvisCallAssistantController?,
    private val onResetAllPendingStates: () -> Unit,
    private val onUiStopped: (statusLabel: String, message: String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun stopEverythingNow(reasonMessage: String = "All JARVIS commands and active actions stopped.") {
        mainHandler.removeCallbacksAndMessages(null)
        try {
            speechRecognizerProvider()?.apply {
                stopListening()
                cancel()
            }
        } catch (_: Exception) {
        }
        try {
            ttsProvider()?.stop()
        } catch (_: Exception) {
        }
        try {
            callAssistantControllerProvider()?.stopPlayback()
        } catch (_: Exception) {
        }
        onResetAllPendingStates()
        onUiStopped("[ ALL COMMANDS STOPPED ]", reasonMessage)
    }
}

data class AiWorkResult(
    val success: Boolean,
    val workerName: String,
    val replyText: String
)

interface AiTaskProvider {
    val providerId: String
    suspend fun executeTask(prompt: String, userTitle: String, langTag: String): AiWorkResult
}

class OpenAiCompatibleWorker(
    private val endpointUrl: String,
    private val apiKey: String,
    private val modelName: String = "gpt-4o-mini"
) : AiTaskProvider {
    override val providerId: String = "OpenAI-Compatible ($modelName)"

    override suspend fun executeTask(
        prompt: String,
        userTitle: String,
        langTag: String
    ): AiWorkResult = withContext(Dispatchers.IO) {
        if (endpointUrl.isBlank()) {
            return@withContext AiWorkResult(
                success = false,
                workerName = providerId,
                replyText = "$userTitle, AI worker endpoint configure nahi hai."
            )
        }

        var connection: HttpURLConnection? = null
        try {
            val url = URL(endpointUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }

            val systemInstruction =
                "You are J.A.R.V.I.S assisting $userTitle. Reply concisely and clearly in language tag $langTag. " +
                    "State clearly when the requested work is done."

            val body = JSONObject().apply {
                put("model", modelName)
                put(
                    "messages",
                    JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", systemInstruction))
                        put(JSONObject().put("role", "user").put("content", prompt))
                    }
                )
            }

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body.toString())
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val rawResponse = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }

            if (code !in 200..299) {
                return@withContext AiWorkResult(
                    success = false,
                    workerName = providerId,
                    replyText = "$userTitle, AI worker ne error diya (HTTP $code)."
                )
            }

            val json = JSONObject(rawResponse)
            val content = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                .orEmpty()

            if (content.isBlank()) {
                AiWorkResult(
                    success = false,
                    workerName = providerId,
                    replyText = "$userTitle, work complete hua par AI worker se koi text reply nahi aaya."
                )
            } else {
                AiWorkResult(success = true, workerName = providerId, replyText = content)
            }
        } catch (e: Exception) {
            AiWorkResult(
                success = false,
                workerName = providerId,
                replyText = "$userTitle, AI worker ko task bhejte waqt problem aayi: ${e.message ?: "network error"}."
            )
        } finally {
            connection?.disconnect()
        }
    }
}

class GeminiAiWorker(
    private val endpointUrl: String,
    private val apiKey: String,
    private val modelName: String = "gemini-2.5-flash"
) : AiTaskProvider {

    override val providerId: String = "Gemini ($modelName)"

    override suspend fun executeTask(
        prompt: String,
        userTitle: String,
        langTag: String
    ): AiWorkResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext AiWorkResult(
                success = false,
                workerName = providerId,
                replyText = "$userTitle, Gemini API key configure nahi hai."
            )
        }

        val cleanModel = modelName.removePrefix("models/").trim().ifBlank { "gemini-2.5-flash" }
        val resolvedUrl = buildGenerateContentUrl(endpointUrl, cleanModel)

        var connection: HttpURLConnection? = null
        try {
            val url = URL(resolvedUrl)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
            }

            val systemText =
                "You are J.A.R.V.I.S assisting $userTitle. Reply concisely and clearly in language tag $langTag. " +
                    "State clearly when the requested work is done."

            val body = JSONObject().apply {
                put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemText))
                    )
                )
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", prompt))
                            )
                    )
                )
            }

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body.toString())
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val rawResponse = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }

            if (code !in 200..299) {
                return@withContext AiWorkResult(
                    success = false,
                    workerName = providerId,
                    replyText = "$userTitle, Gemini worker ne error diya (HTTP $code)."
                )
            }

            val json = JSONObject(rawResponse)
            val parts = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")

            val replyBuilder = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val partText = parts.optJSONObject(i)?.optString("text").orEmpty()
                    if (partText.isNotBlank()) {
                        if (replyBuilder.isNotEmpty()) replyBuilder.append(" ")
                        replyBuilder.append(partText.trim())
                    }
                }
            }

            val finalText = replyBuilder.toString().trim()
            if (finalText.isBlank()) {
                AiWorkResult(
                    success = false,
                    workerName = providerId,
                    replyText = "$userTitle, work complete hua par Gemini se koi text reply nahi aaya."
                )
            } else {
                AiWorkResult(success = true, workerName = providerId, replyText = finalText)
            }
        } catch (e: Exception) {
            AiWorkResult(
                success = false,
                workerName = providerId,
                replyText = "$userTitle, Gemini worker ko task bhejte waqt problem aayi: ${e.message ?: "network error"}."
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun buildGenerateContentUrl(rawEndpoint: String, model: String): String {
        val trimmed = rawEndpoint.trim().trimEnd('/')
        if (trimmed.isBlank()) {
            return "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        }
        if (trimmed.contains(":generateContent")) {
            return trimmed
        }
        if (trimmed.contains("/v1beta/models") || trimmed.contains("/v1/models")) {
            return "$trimmed/$model:generateContent"
        }
        return "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
    }
}

// ============================================================================
// 9. MAIN ACTIVITY
// ============================================================================

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private sealed class PendingPaymentAuth {
        data class AddPayee(val req: PayeeUpsertRequest) : PendingPaymentAuth()
        data class DeletePayee(val name: String) : PendingPaymentAuth()
        data class StartPayment(val req: ParsedPaymentRequest) : PendingPaymentAuth()
        data class AwaitingSpokenConfirm(val confirmed: ConfirmedPaymentRequest) : PendingPaymentAuth()
    }

    private lateinit var hudHeaderText: TextView
    private lateinit var statusText: TextView
    private lateinit var outputText: TextView
    private lateinit var arcReactor: ArcReactorView

    private lateinit var settingsManager: JarvisSettingsManager
    private lateinit var pinSecurityManager: PinSecurityManager
    private lateinit var payeeStore: UpiPayeeStore
    private lateinit var upiRouter: UpiPaymentRouter
    private lateinit var repeatCallerGuard: RepeatCallerGuard
    private lateinit var callAssistantController: JarvisCallAssistantController
    private lateinit var emergencyStopController: EmergencyStopController
    private lateinit var pinGateHelper: PinGateHelper

    private val voicePinSessionBridge = VoicePinSessionBridge()
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var aiWorkJob: Job? = null
    private var aiTaskProvider: AiTaskProvider = OpenAiCompatibleWorker("", "", "gpt-4o-mini")

    private var pendingPaymentAuth: PendingPaymentAuth? = null
    private var awaitingRecordingPlaybackConfirm = false
    private var hasPromptedForRecordingThisVisit = false
    private var shouldAutoListenAfterSpeech = false
    private var recognizerBusyRetries = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        hudHeaderText = findViewById(R.id.hudHeaderText)
        statusText = findViewById(R.id.statusText)
        outputText = findViewById(R.id.outputText)
        arcReactor = findViewById(R.id.arcReactorView)

        settingsManager = JarvisSettingsManager(this)
        pinSecurityManager = PinSecurityManager(this)
        payeeStore = UpiPayeeStore(this)
        upiRouter = UpiPaymentRouter(this, payeeStore)
        repeatCallerGuard = RepeatCallerGuard(this)

        callAssistantController = JarvisCallAssistantController(
            context = this,
            settings = settingsManager,
            repeatCallerGuard = repeatCallerGuard,
            speakLine = { line -> speakNaturally(line) }
        )

        tts = TextToSpeech(this, this)
        rebuildAiWorkerFromSettings()
        initEmergencyStop()
        initPinGate()
        updateHudHeader()
        requestNeededPermissions()
        syncBackgroundGuardService()

        findViewById<Button>(R.id.btnListen).setOnClickListener {
            startOfflineListening()
        }

        findViewById<Button>(R.id.btnControlBox).setOnClickListener {
            openJarvisSettingsBoxWithPin()
        }

        arcReactor.setOnClickListener {
            startOfflineListening()
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            settingsManager.applyVoiceToTts(tts, settingsManager.getVoiceMode(), null)
        }
    }

    override fun onResume() {
        super.onResume()
        updateHudHeader()
        checkUnheardRepeatCallOnResume()
    }

    override fun onPause() {
        super.onPause()
        hasPromptedForRecordingThisVisit = false
    }

    override fun onDestroy() {
        emergencyStopController.stopEverythingNow("J.A.R.V.I.S activity closed.")
        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun updateHudHeader() {
        hudHeaderText.text =
            "${settingsManager.getWakeName().uppercase(Locale.ROOT)} // ${settingsManager.getLanguageTag()} // ${settingsManager.getUserTitle()}"
    }

    private fun rebuildAiWorkerFromSettings() {
        val endpoint = settingsManager.getAiEndpointUrl()
        val apiKey = settingsManager.getAiApiKey()
        val model = settingsManager.getAiModelName()

        aiTaskProvider = if (
            endpoint.contains("generativelanguage.googleapis.com", ignoreCase = true) ||
            endpoint.contains("gemini", ignoreCase = true) ||
            model.startsWith("gemini", ignoreCase = true)
        ) {
            GeminiAiWorker(
                endpointUrl = endpoint,
                apiKey = apiKey,
                modelName = model
            )
        } else {
            OpenAiCompatibleWorker(
                endpointUrl = endpoint,
                apiKey = apiKey,
                modelName = model
            )
        }
    }

    private fun syncBackgroundGuardService() {
        val intent = Intent(this, CallMonitorService::class.java)
        if (settingsManager.isBackgroundGuardEnabled()) {
            intent.putExtra(CallMonitorService.EXTRA_BACKGROUND_STANDBY, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(this, intent)
            } else {
                startService(intent)
            }
        } else {
            stopService(intent)
        }
    }

    private fun requestNeededPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 901)
        }
    }

    private fun initEmergencyStop() {
        emergencyStopController = EmergencyStopController(
            speechRecognizerProvider = { speechRecognizer },
            ttsProvider = { tts },
            callAssistantControllerProvider = { callAssistantController },
            onResetAllPendingStates = {
                pendingPaymentAuth = null
                awaitingRecordingPlaybackConfirm = false
                shouldAutoListenAfterSpeech = false
                recognizerBusyRetries = 0
                aiWorkJob?.cancel()
                aiWorkJob = null
            },
            onUiStopped = { statusLabel, message ->
                statusText.text = statusLabel
                outputText.text = message
                arcReactor.setState(ArcReactorView.State.IDLE)
            }
        )

        findViewById<Button>(R.id.btnStopAllCommands).setOnClickListener {
            emergencyStopController.stopEverythingNow("Sabhi commands turant stop kar diye gaye hain.")
        }
    }

    private fun initPinGate() {
        pinGateHelper = PinGateHelper(
            context = this,
            pinManager = pinSecurityManager,
            voicePinBridge = voicePinSessionBridge,
            onStartVoicePinCapture = { startOfflineListening() }
        )
    }

    private fun openJarvisSettingsBoxWithPin() {
        pinGateHelper.requestPinThenRun(
            promptTitle = "CONTROL BOX AUTHENTICATION",
            promptSubtitle = "Verify your PIN to change wake name, voice, language, AI worker, or title.",
            onDenied = { reason ->
                outputText.text = reason
                statusText.text = "[ ACCESS DENIED / CANCELLED ]"
            },
            onVerified = {
                JarvisSettingsBoxDialog(
                    context = this,
                    settings = settingsManager,
                    pinManager = pinSecurityManager,
                    ttsProvider = { tts },
                    onStopAllCommands = {
                        emergencyStopController.stopEverythingNow(
                            "Control box se sabhi JARVIS commands stop kar diye gaye hain."
                        )
                    }
                ) { summaryMessage ->
                    rebuildAiWorkerFromSettings()
                    syncBackgroundGuardService()
                    outputText.text = summaryMessage
                    updateHudHeader()
                    speakNaturally("Changes save ho gaye hain.")
                }.show()
            }
        )
    }

    private fun checkUnheardRepeatCallOnResume() {
        if (hasPromptedForRecordingThisVisit) return
        val unheard = repeatCallerGuard.getUnheardCallNotes()
        if (unheard.isEmpty()) return

        hasPromptedForRecordingThisVisit = true
        awaitingRecordingPlaybackConfirm = true
        val latest = unheard.first()
        val ownerTitle = settingsManager.getUserTitle()
        val prompt = "$ownerTitle, jab aap busy the tab ${latest.phoneNumber} se 1 minute ke andar dobara call aayi thi " +
            "aur maine call record kar li hai. Kya aap recording sunna chahenge? Haan ya nahi bolein."
        outputText.text = prompt
        statusText.text = "[ UNHEARD CALL RECORDING FOUND ]"
        shouldAutoListenAfterSpeech = true
        speakNaturally(prompt)
    }

    private fun speakNaturally(text: String) {
        if (text.isBlank()) return
        arcReactor.setState(ArcReactorView.State.SPEAKING)
        statusText.text = "[ SPEAKING ]"
        if (isTtsReady && tts != null) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
        }
        mainHandler.postDelayed({
            if (shouldAutoListenAfterSpeech) {
                shouldAutoListenAfterSpeech = false
                startOfflineListening()
            } else {
                arcReactor.setState(ArcReactorView.State.IDLE)
                statusText.text = "[ STANDBY READY ]"
            }
        }, 1200L)
    }

    fun startOfflineListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            outputText.text = "Speech recognizer unavailable on this device."
            return
        }

        try {
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }

        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                arcReactor.setState(ArcReactorView.State.LISTENING)
                statusText.text = "[ LISTENING ]"
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                arcReactor.setState(ArcReactorView.State.THINKING)
                statusText.text = "[ PROCESSING ]"
            }
            override fun onError(error: Int) {
                handleSpeechRecognizerError(error)
            }
            override fun onResults(results: Bundle?) {
                recognizerBusyRetries = 0
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                handleSpokenInput(spoken)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, settingsManager.getLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        speechRecognizer = recognizer
        recognizer.startListening(intent)
    }

    private fun handleSpeechRecognizerError(error: Int) {
        val action = HandsFreeSpeechErrorHandler.classify(
            errorCode = error,
            isInFollowUpWindow = false,
            retryCount = recognizerBusyRetries
        )
        when (action) {
            HandsFreeErrorAction.END_WINDOW_SILENTLY -> {
                recognizerBusyRetries = 0
                try {
                    speechRecognizer?.cancel()
                } catch (_: Exception) {
                }
                arcReactor.setState(ArcReactorView.State.IDLE)
                statusText.text = "[ STANDBY READY ]"
            }
            HandsFreeErrorAction.RETRY_ONCE_IF_BUSY -> {
                recognizerBusyRetries++
                mainHandler.postDelayed({ startOfflineListening() }, 300L)
            }
            HandsFreeErrorAction.STOP_AND_NOTIFY -> {
                recognizerBusyRetries = 0
                val msg = HandsFreeSpeechErrorHandler.readableMessage(error)
                outputText.text = msg
                statusText.text = "[ VOICE INPUT ERROR ]"
                arcReactor.setState(ArcReactorView.State.IDLE)
            }
        }
    }

    private fun handleSpokenInput(rawSpoken: String) {
        if (rawSpoken.isBlank()) {
            arcReactor.setState(ArcReactorView.State.IDLE)
            return
        }

        if (voicePinSessionBridge.deliverSpokenPin(rawSpoken)) {
            return
        }

        val lower = rawSpoken.lowercase(Locale.ROOT).trim()
        val stopAllPhrases = listOf("stop all", "stop everything", "sab band karo", "sab stop karo", "emergency stop")
        if (stopAllPhrases.any { lower == it || lower.startsWith("$it ") }) {
            emergencyStopController.stopEverythingNow("Sabhi commands stop kar diye gaye hain.")
            return
        }

        if (awaitingRecordingPlaybackConfirm) {
            val isYes = listOf("haan", "han", "ha", "yes", "yeah", "sunao", "play").any {
                lower == it || lower.startsWith("$it ")
            }
            val isNo = listOf("nahi", "nahin", "no", "nope", "mat sunao", "baad mein").any {
                lower == it || lower.startsWith("$it ")
            }
            if (isYes) {
                awaitingRecordingPlaybackConfirm = false
                val playMsg = callAssistantController.playLatestRecording()
                outputText.text = playMsg
                speakNaturally(playMsg)
                return
            }
            if (isNo) {
                awaitingRecordingPlaybackConfirm = false
                repeatCallerGuard.markAllNotesHeard()
                val reply = "Theek hai ${settingsManager.getUserTitle()}, recording baad ke liye save rakhi hai."
                outputText.text = reply
                speakNaturally(reply)
                return
            }
        }

        if (handlePaymentOrPayeeInput(rawSpoken)) return

        if ("open settings" in lower || "settings box kholo" in lower || "control box" in lower) {
            openJarvisSettingsBoxWithPin()
            return
        }

        val triggers = listOf("ask ai ", "ai ko bolo ", "ai se pucho ", "ai ko kaam do ", "delegate to ai ")
        val matched = triggers.firstOrNull { lower.startsWith(it) }
        if (matched != null) {
            val taskPrompt = rawSpoken.trim().substring(matched.length).trim()
            dispatchCommandToAi(taskPrompt)
            return
        }

        val reply = "${settingsManager.getUserTitle()}, maine suna: \"$rawSpoken\"."
        outputText.text = reply
        speakNaturally(reply)
    }

    private fun handlePaymentOrPayeeInput(rawSpoken: String): Boolean {
        val spoken = rawSpoken.lowercase(Locale.ROOT).trim()
        val pending = pendingPaymentAuth

        if (pending is PendingPaymentAuth.AwaitingSpokenConfirm) {
            if (PaymentConfirmationHelper.isAffirmative(spoken)) {
                pendingPaymentAuth = null
                val res = upiRouter.openUpiPaymentScreen(pending.confirmed.request)
                outputText.text = res
                speakNaturally(res)
                return true
            }
            if (PaymentConfirmationHelper.isNegative(spoken)) {
                pendingPaymentAuth = null
                val msg = "Payment cancelled before opening UPI app."
                outputText.text = msg
                speakNaturally(msg)
                return true
            }
            val askAgain = "Kripya haan ya nahi bolein—kya main payment app kholoon?"
            outputText.text = askAgain
            shouldAutoListenAfterSpeech = true
            speakNaturally(askAgain)
            return true
        }

        if (pending != null) {
            if (PendingPaymentCancelHelper.isImmediateCancel(spoken)) {
                pendingPaymentAuth = null
                val msg = "Pending payment request cancelled immediately."
                outputText.text = msg
                speakNaturally(msg)
                return true
            }
            if (pinSecurityManager.isLockedOut()) {
                val msg = "Too many wrong PIN attempts. Wait ${pinSecurityManager.remainingLockSeconds()} seconds."
                outputText.text = msg
                speakNaturally(msg)
                return true
            }
            val digits = spoken.filter { it.isDigit() }
            if (pinSecurityManager.verifyPin(digits)) {
                when (pending) {
                    is PendingPaymentAuth.AddPayee -> {
                        pendingPaymentAuth = null
                        val res = upiRouter.saveVerifiedPayee(pending.req)
                        outputText.text = res
                        speakNaturally(res)
                    }
                    is PendingPaymentAuth.DeletePayee -> {
                        pendingPaymentAuth = null
                        val res = upiRouter.deleteVerifiedPayee(pending.name)
                        outputText.text = res
                        speakNaturally(res)
                    }
                    is PendingPaymentAuth.StartPayment -> {
                        val upiId = pending.req.payeeName?.let { payeeStore.findUpiId(it) }
                        pendingPaymentAuth = PendingPaymentAuth.AwaitingSpokenConfirm(
                            ConfirmedPaymentRequest(pending.req, upiId)
                        )
                        val prompt = PaymentConfirmationHelper.buildConfirmationPrompt(
                            pending.req,
                            upiId,
                            settingsManager.getLanguageTag()
                        )
                        outputText.text = prompt
                        shouldAutoListenAfterSpeech = true
                        speakNaturally(prompt)
                    }
                    is PendingPaymentAuth.AwaitingSpokenConfirm -> Unit
                }
            } else {
                val err = "Galat PIN. Kripya sahi PIN bolein ya cancel kahein."
                outputText.text = err
                shouldAutoListenAfterSpeech = true
                speakNaturally(err)
            }
            return true
        }

        if (upiRouter.isListPayeesCommand(spoken)) {
            val summary = upiRouter.buildSavedPayeesSummary()
            outputText.text = summary
            speakNaturally(summary)
            return true
        }

        upiRouter.parseAddPayeeCommand(spoken)?.let { req ->
            pendingPaymentAuth = PendingPaymentAuth.AddPayee(req)
            val msg = "Payee '${req.name}' save karne ke liye PIN bolein."
            outputText.text = msg
            shouldAutoListenAfterSpeech = true
            speakNaturally(msg)
            return true
        }

        upiRouter.parseDeletePayeeCommand(spoken)?.let { name ->
            pendingPaymentAuth = PendingPaymentAuth.DeletePayee(name)
            val msg = "Payee '$name' delete karne ke liye PIN bolein."
            outputText.text = msg
            shouldAutoListenAfterSpeech = true
            speakNaturally(msg)
            return true
        }

        if (upiRouter.isQrScannerCommand(spoken)) {
            val msg = upiRouter.openQrScanner(spoken)
            outputText.text = msg
            speakNaturally(msg)
            return true
        }

        upiRouter.parsePaymentCommand(spoken)?.let { paymentReq ->
            pendingPaymentAuth = PendingPaymentAuth.StartPayment(paymentReq)
            val amtText = paymentReq.amount?.let { "₹$it " } ?: ""
            val whoText = paymentReq.payeeName?.let { "to $it " } ?: ""
            val msg = "Payment ${amtText}${whoText}ke liye security PIN bolein."
            outputText.text = msg
            shouldAutoListenAfterSpeech = true
            speakNaturally(msg)
            return true
        }

        return false
    }

    private fun dispatchCommandToAi(taskPrompt: String) {
        val ownerTitle = settingsManager.getUserTitle()
        if (taskPrompt.isBlank()) {
            val msg = "$ownerTitle, AI worker ko kaunsa kaam dena hai? Command ke saath task boliye."
            outputText.text = msg
            speakNaturally(msg)
            return
        }

        rebuildAiWorkerFromSettings()
        aiWorkJob?.cancel()
        statusText.text = "[ DELEGATING TO AI WORKER... ]"
        outputText.text = "Task bheja gaya: \"$taskPrompt\""
        arcReactor.setState(ArcReactorView.State.THINKING)
        speakNaturally("$ownerTitle, kaam AI ko de diya hai. Complete hote hi batata hoon.")

        aiWorkJob = lifecycleScope.launch {
            val result = aiTaskProvider.executeTask(
                prompt = taskPrompt,
                userTitle = ownerTitle,
                langTag = settingsManager.getLanguageTag()
            )
            if (!isActive) return@launch

            arcReactor.setState(ArcReactorView.State.IDLE)
            val finalReply = if (result.success) {
                "$ownerTitle, kaam complete ho gaya (${result.workerName}): ${result.replyText}"
            } else {
                result.replyText
            }
            statusText.text = if (result.success) "[ AI WORK COMPLETED ]" else "[ AI WORK FAILED ]"
            outputText.text = finalReply
            speakNaturally(finalReply)
        }
    }
}
