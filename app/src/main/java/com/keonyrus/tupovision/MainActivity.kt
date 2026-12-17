package com.keonyrus.tupovision

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Accent = Color(0xFF19C37D)
private val Warning = Color(0xFFFFB454)

class MainActivity : ComponentActivity() {

  private val androidPermissions =
      registerForActivityResult(RequestMultiplePermissions()) { Engine.refreshEnvironment() }

  // Camera access on the glasses is granted in the Meta AI app, which this launcher opens.
  private val permissionMutex = Mutex()
  private var permissionContinuation: CancellableContinuation<PermissionStatus>? = null
  private var permissionInFlight = false
  private val wearablesPermission =
      registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        val status = result.getOrDefault(PermissionStatus.Denied)
        val pending = permissionContinuation
        permissionContinuation = null
        permissionInFlight = false
        if (pending?.isActive == true) pending.resume(status)
      }

  private suspend fun requestWearablesPermission(permission: Permission): PermissionStatus =
      permissionMutex.withLock {
        if (permissionInFlight) return@withLock PermissionStatus.Denied
        suspendCancellableCoroutine<PermissionStatus> { continuation ->
          permissionInFlight = true
          permissionContinuation = continuation
          continuation.invokeOnCancellation { if (permissionContinuation === continuation) permissionContinuation = null }
          try {
            wearablesPermission.launch(permission)
          } catch (error: Exception) {
            permissionContinuation = null
            permissionInFlight = false
            if (continuation.isActive) continuation.resume(PermissionStatus.Denied)
          }
        }
      }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      val state by Engine.state.collectAsStateWithLifecycle()
      MaterialTheme(colorScheme = darkColorScheme(primary = Accent, onPrimary = Color.Black)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          Screen(
              state = state,
              onGrantPermissions = ::requestAndroidPermissions,
              onInstallMetaAi = ::openMetaAiInStore,
              onRegister = { Engine.register(this) },
              onUnregister = { Engine.unregister(this) },
              onSignIn = { Engine.signIn(this) },
              onStart = { Engine.start() },
              onCameraAccess = { Engine.requestCameraAccess(::requestWearablesPermission) },
              onCopyLog = ::copyLog,
              onNotificationAccess = ::openNotificationAccess,
          )
        }
      }
    }
  }

  override fun onResume() {
    super.onResume()
    PhoneActions.activityVisible = true
    Engine.onActivityResumed()
  }

  override fun onPause() {
    PhoneActions.activityVisible = false
    Engine.onActivityPaused()
    super.onPause()
  }

  private fun requestAndroidPermissions() {
    val wanted = ArrayList<String>()
    wanted.addAll(Engine.REQUIRED_PERMISSIONS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      wanted.add(Manifest.permission.POST_NOTIFICATIONS)
    }
    androidPermissions.launch(wanted.toTypedArray())
  }

  private fun openMetaAiInStore() {
    val page = "details?id=com.facebook.stella"
    try {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://$page")))
    } catch (e: Exception) {
      startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/$page")))
    }
  }

  private fun openNotificationAccess() {
    runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
  }

  private fun copyLog() {
    val clipboard = getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("Tupo Vision log", Engine.logText()))
  }
}

@Composable
private fun Screen(
    state: UiState,
    onGrantPermissions: () -> Unit,
    onInstallMetaAi: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onSignIn: () -> Unit,
    onStart: () -> Unit,
    onCameraAccess: () -> Unit,
    onCopyLog: () -> Unit,
    onNotificationAccess: () -> Unit,
) {
  Column(
      modifier =
          Modifier.fillMaxSize()
              .safeDrawingPadding()
              .imePadding()
              .verticalScroll(rememberScrollState())
              .padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text("Tupo Vision", style = MaterialTheme.typography.headlineSmall)

    val error = state.error
    if (error != null) {
      Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(error, color = Warning)
          TextButton(onClick = { Engine.clearError() }) { Text("Dismiss") }
        }
      }
    }

    ConversationSection(state, onStart)
    TextChatSection(state)
    GlassesSection(state, onGrantPermissions, onInstallMetaAi, onRegister, onUnregister, onCameraAccess)
    AssistantSection(state)
    if (!state.liveMode) ChatGptSection(state, onSignIn)
    SettingsSection(state, onNotificationAccess)
    LogSection(state, onCopyLog)
  }
}

@Composable
private fun ConversationSection(state: UiState, onStart: () -> Unit) {
  val assistantReady = if (state.liveMode) state.geminiKeySet else state.signedIn
  val ready = assistantReady && state.registered && state.permissionsGranted
  Section("Conversation") {
    Button(
        onClick = { if (state.running) Engine.stop() else onStart() },
        enabled = !state.textBusy && !state.cameraPermissionPending && (state.running || ready),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
      Text(if (state.running) "Stop" else "Start conversation")
    }
    if (!ready && !state.running) {
      Text(
          "Finish the steps below first: permissions, linking the glasses, and " +
              if (state.liveMode) "a Gemini API key." else "ChatGPT sign-in.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
    Text(if (state.textBusy) "Working on text or video request…" else state.phase.label, style = MaterialTheme.typography.titleMedium, color = Accent)
    if (state.partial.isNotEmpty()) Text("… ${state.partial}")
    if (state.question.isNotEmpty()) Text("You: ${state.question}")
    if (state.answer.isNotEmpty()) {
      Text((if (state.liveMode) "Gemini: " else "GPT: ") + state.answer)
    }
    if (state.textBusy) OutlinedButton(onClick = { Engine.cancelText() }) { Text("Cancel request") }
    val latency = state.latencyMs
    if (latency != null) {
      Text(
          "Time to first sound: %.1f s".format(latency / 1000.0),
          style = MaterialTheme.typography.bodySmall,
      )
    }
    val frame = state.frame
    if (frame != null) {
      Text(
          if (state.liveMode) "What the model sees now:" else "Frame sent with the question:",
          style = MaterialTheme.typography.bodySmall,
      )
      Image(
          bitmap = frame.asImageBitmap(),
          contentDescription = "Frame from the glasses camera",
          modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
          contentScale = ContentScale.Fit,
      )
    }
    if (state.running) {
      Text(
          "Session: ${state.sessionState} · stream: ${state.streamState} · " +
              "frame: ${state.frameInfo}",
          style = MaterialTheme.typography.bodySmall,
      )
      Text(
          "One tap on the temple of the glasses pauses, a second tap resumes.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}

@Composable
private fun TextChatSection(state: UiState) {
  var draft by remember { mutableStateOf("") }
  val ready = state.signedIn && !state.liveMode && !state.running && !state.textBusy &&
      !state.wakeStandby && !state.standby && !state.cameraPermissionPending
  Section("Text chat") {
    Text("Type without using the glasses or microphone. Uses ChatGPT mode and the same conversation memory. Stop voice or standby first.", style = MaterialTheme.typography.bodySmall)
    if (state.textTranscript.isNotEmpty()) {
      Text("Recent typed exchanges", style = MaterialTheme.typography.titleSmall)
      state.textTranscript.takeLast(6).forEach { turn ->
        Text("You: " + turn.question)
        Text("Freya: " + turn.answer)
      }
    }
    OutlinedTextField(value = draft, onValueChange = { draft = it.take(4000) },
        label = { Text("Message Freya") }, modifier = Modifier.fillMaxWidth(),
        minLines = 2, maxLines = 5, enabled = ready)
    Button(onClick = { if (Engine.submitText(draft)) draft = "" },
        enabled = ready && draft.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Send") }
    if (!ready && !state.textBusy) Text("Sign in to ChatGPT and stop voice or standby to type.", style = MaterialTheme.typography.bodySmall)
    if (state.textBusy) {
      Text(state.answer.ifBlank { "Working…" })
      TextButton(onClick = { Engine.cancelText() }) { Text("Cancel") }
    }
  }
}

@Composable
private fun GlassesSection(
    state: UiState,
    onGrantPermissions: () -> Unit,
    onInstallMetaAi: () -> Unit,
    onRegister: () -> Unit,
    onUnregister: () -> Unit,
    onCameraAccess: () -> Unit,
) {
  Section("1. Glasses") {
    StatusLine(state.permissionsGranted, "Permissions: Bluetooth and microphone")
    if (!state.permissionsGranted) {
      OutlinedButton(onClick = onGrantPermissions) { Text("Grant permissions") }
    }
    StatusLine(state.metaInstalled, "Meta AI app installed")
    if (!state.metaInstalled) {
      OutlinedButton(onClick = onInstallMetaAi) { Text("Open Meta AI in Google Play") }
    }
    Text(
        "Turn on Developer Mode in Meta AI first, with the glasses on and connected: " +
            "Settings → App info, tap App version five times, switch Developer Mode on, " +
            "Enable. On the same screen tap Install next to Device Access Toolkit if it is " +
            "not installed. If Meta AI says “Error while opening link”, Developer Mode is " +
            "off: switch it off and on again, restart Meta AI and link once more.",
        style = MaterialTheme.typography.bodySmall,
    )
    StatusLine(state.registered, "App linked to the glasses (${state.registration})")
    if (state.registered) {
      StatusLine(state.hasActiveDevice, "Glasses connected (devices: ${state.deviceCount})")
      Text("Camera permission: " + state.cameraPermissionLabel)
      OutlinedButton(onClick = onCameraAccess, enabled = !state.running && !state.cameraPermissionPending && state.permissionsGranted) {
        Text(if (state.cameraPermissionPending) "Checking camera access…" else "Grant/check camera access")
      }
      Text("Voice conversations never open the permission screen automatically.", style = MaterialTheme.typography.bodySmall)
      TextButton(onClick = onUnregister, enabled = !state.running && !state.cameraPermissionPending) { Text("Unlink") }
    } else {
      OutlinedButton(onClick = onRegister, enabled = state.permissionsGranted) {
        Text("Link glasses through Meta AI")
      }
    }
  }
}

@Composable
private fun AssistantSection(state: UiState) {
  Section("2. Assistant") {
    SettingSwitch(
        title = "Live voice (Gemini Live)",
        subtitle =
            "The model hears and speaks by itself, you can interrupt it, and it sees the " +
                "camera all the time. Needs a Gemini API key. Off: GPT on your ChatGPT plan.",
        checked = state.liveMode,
        enabled = !state.running,
        onChange = { Engine.setLiveMode(it) },
    )
    if (state.liveMode) {
      StatusLine(state.geminiKeySet, "Gemini API key saved on this phone")
      if (state.geminiKeySet) {
        TextButton(onClick = { Engine.clearGeminiKey() }) { Text("Delete key") }
      } else {
        var draft by remember { mutableStateOf("") }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            label = { Text("Key from aistudio.google.com") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            // A password field keeps the key out of keyboard suggestions and learning.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
              Engine.setGeminiKey(draft)
              draft = ""
            },
            enabled = draft.isNotBlank(),
        ) {
          Text("Save key")
        }
        Text(
            "The key is stored encrypted on this phone only and is sent only to Google.",
            style = MaterialTheme.typography.bodySmall,
        )
      }
    }
  }
}

@Composable
private fun ChatGptSection(state: UiState, onSignIn: () -> Unit) {
  Section("ChatGPT") {
    StatusLine(state.signedIn, "ChatGPT plan connected")
    if (state.signedIn) {
      var expanded by remember { mutableStateOf(false) }
      Box {
        OutlinedButton(onClick = { expanded = true }) { Text("Model: ${state.model}") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
          state.models.forEach { id ->
            DropdownMenuItem(
                text = { Text(id) },
                onClick = {
                  Engine.setModel(id)
                  expanded = false
                },
            )
          }
        }
      }
      Text(
          "Requests count against your plan limits. Usage per app: chatgpt.com/settings/usage",
          style = MaterialTheme.typography.bodySmall,
      )
      TextButton(onClick = { Engine.signOut() }) { Text("Sign out") }
    } else {
      Button(onClick = onSignIn) { Text("Continue with ChatGPT") }
      if (state.loginInProgress) {
        Text(
            "Waiting for the sign-in in the browser. If the tab was closed, tap the button again.",
            style = MaterialTheme.typography.bodySmall,
        )
      }
      Text(
          "Needs a Go, Plus or Pro plan. On the sign-in screen, allow the app to use your plan.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}

@Composable
private fun SettingsSection(state: UiState, onNotificationAccess: () -> Unit) {
  val context = LocalContext.current
  Section("Settings") {
    Text("Freya companion mode", style = MaterialTheme.typography.titleMedium)
    Text("Start conversation on demand. Meta handles music and everyday glasses controls. Freya keeps camera, memory and custom phone tasks. Experimental wake listening and legacy media controls are optional.", style = MaterialTheme.typography.bodySmall)
    Text("YouTube direct playback", style = MaterialTheme.typography.titleMedium)
    Text("Paste a YouTube watch link into text chat, or say Play [topic] on YouTube. Topic lookup uses the optional YouTube Data API key; without it, Freya opens results without clicking. The search query goes to Google, and the key is encrypted on this phone. No Accessibility media control is needed.", style = MaterialTheme.typography.bodySmall)
    if (state.youtubeKeySet) {
      Text("YouTube search key saved")
      TextButton(onClick = { Engine.clearYoutubeKey() }, enabled = !state.running && !state.textBusy) { Text("Delete YouTube key") }
    } else {
      var youtubeKey by remember { mutableStateOf("") }
      OutlinedTextField(value = youtubeKey, onValueChange = { youtubeKey = it.take(256) },
          label = { Text("YouTube Data API key (optional)") }, singleLine = true,
          visualTransformation = PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
          modifier = Modifier.fillMaxWidth(), enabled = !state.running && !state.textBusy)
      OutlinedButton(onClick = { Engine.setYoutubeKey(youtubeKey); youtubeKey = "" },
          enabled = youtubeKey.isNotBlank() && !state.running && !state.textBusy) { Text("Save YouTube key") }
    }
    Text("Phone voice and text commands", style = MaterialTheme.typography.titleMedium)
    Text(
        "Open YouTube and search for PS5 jailbreak. Open Settings. " +
            "Open Google Maps and navigate to a destination. " +
            "Search YouTube for a topic. Search Netflix for a show. " +
            "Search Twitch for a game. Search Google Maps for coffee. Navigate to a destination. " +
            "Search Chrome for a topic. Search Gmail or Calendar if the installed app supports it. " +
            "Playback and some searches depend on the target app; a search or browser may open instead.",
        style = MaterialTheme.typography.bodySmall,
    )
    SettingSwitch(
        title = "Legacy media controls (optional)",
        subtitle = "Off by default. Enable only if you want Freya to control playback instead of Meta. Music-based gesture standby also requires this option.",
        checked = state.legacyMediaControls,
        enabled = !state.running && !state.wakeStandby,
        onChange = { Engine.setLegacyMediaControls(it) },
    )
    if (state.legacyMediaControls) {
    Text("Media automation (experimental, optional)", style = MaterialTheme.typography.titleMedium)
    Text(
        "Enable Tupo Vision Media Control separately in Accessibility to let explicit Spotify " +
            "commands inspect visible search controls, enter a query, and try to select a matching " +
            "result while the phone is awake and unlocked. Screen content stays on-device; no gestures, " +
            "password fields, or other apps. Turn the service off at any time. Optional notification access " +
            "enables media-session verification and pause, resume, next and previous commands. " +
            "Say Volume up or Volume down for music volume.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (state.mediaActionStatus.isNotBlank()) Text("Media status: " + state.mediaActionStatus)
    }
    Text("Hands-free app launching (optional)", style = MaterialTheme.typography.titleMedium)
    Text(
        "Enable the Tupo Vision Hands-free Launch accessibility service to try opening supported apps " +
            "by explicit voice command while Tupo Vision is in the background. It does not read other " +
            "apps' screens, perform gestures, or unlock the phone. If the phone is locked or the service " +
            "is unavailable, tap the usual notification instead. Disable in Android Accessibility at any time.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedButton(onClick = {
      runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }) { Text("Open accessibility settings") }
    Text(
        "Change these while the conversation is stopped; they apply from the next start.",
        style = MaterialTheme.typography.bodySmall,
    )
    SettingSwitch(
        title = "Music-trigger standby (legacy experimental)",
        subtitle =
            "Start and stop from the glasses. In Meta AI, assign Tap and hold to Music. " +
                "When the music app starts while the phone is locked or its screen is off, " +
                "this app pauses it and toggles the conversation. Music you start with the " +
                "phone in your hand, or that plays through a car or other headphones, is " +
                "left alone. Switch on with the glasses on." +
                if (state.standbyAudio.isNotEmpty()) "\nFollowing: ${state.standbyAudio}" else "",
        checked = state.standby,
        enabled = state.legacyMediaControls,
        onChange = { Engine.setStandby(it) },
    )
    if (state.legacyMediaControls && !state.mediaAccess) {
      OutlinedButton(onClick = onNotificationAccess) { Text("Grant notification access") }
      Text(
          "Android only lets an app see which music app is playing with this access. Tupo " +
              "Vision reads no notifications. If the switch there is greyed out, open " +
              "Android Settings → Apps → Tupo Vision → ⋮ → Allow restricted settings first.",
          style = MaterialTheme.typography.bodySmall,
      )
    }
    OutlinedTextField(
        value = state.triggerPackage,
        onValueChange = { Engine.setTriggerPackage(it.trim()) },
        label = { Text("Standby music app (package)") },
        supportingText = { Text("Spotify is com.spotify.music. Change with standby off.") },
        singleLine = true,
        enabled = state.legacyMediaControls && !state.standby,
        modifier = Modifier.fillMaxWidth(),
    )
    SettingSwitch(
        title = "Voice wake standby (experimental)",
        subtitle = "Off by default, including after upgrading from v0.1.24. Enable only if you want experimental continuous listening. Your new choice is saved and automatically restored when you reopen the app with the glasses connected. Say Hey Freya alone and wait for the conversation to connect before asking questions. Say Go to sleep or End call to return to standby. Stop or turn this switch off to disable auto-restore. Continuous offline wake is English-only; select the input below before enabling standby. The glasses route is experimental and may fall back to the phone. Check the log for the actual input." +
            when {
              state.wakeStandby && state.wakeReady -> "\nArmed — " + state.wakeInput
              state.wakeStandby -> "\nPreparing microphone / listening session"
              state.wakeStandbyPreferred -> "\nSaved — not listening; reopen with glasses connected or toggle off and on to retry."
              else -> ""
            },
        checked = state.wakeStandbyPreferred,
        enabled = !state.cameraPermissionPending && (state.wakeStandbyPreferred || (!state.running && !state.liveMode && !state.standby)),
        onChange = { Engine.setWakeStandby(it) },
    )
    SettingSwitch(
        title = "Continuous offline wake (experimental)",
        subtitle = "Local streaming speech recognition in English without repeated Android listening sessions. Turn off to use the previous listener.",
        checked = state.offlineWake,
        enabled = !state.running && !state.wakeStandby,
        onChange = { Engine.setOfflineWake(it) },
    )
    SettingSwitch(
        title = "Glasses wake microphone (experimental)",
        subtitle = "Prioritize the glasses microphone using Bluetooth call audio during standby. This may affect music quality and battery life. If Android cannot route it, the phone microphone is used. Check logs for the actual route.",
        checked = state.glassesWake,
        enabled = state.offlineWake && !state.running && !state.wakeStandby,
        onChange = { Engine.setGlassesWake(it) },
    )
    SettingSwitch(
        title = "Glasses microphone",
        subtitle = "Conversation microphone only. Choose the separate glasses wake microphone setting for standby.",
        checked = state.glassesMic,
        enabled = !state.running,
        onChange = { Engine.setGlassesMic(it) },
    )
    SettingSwitch(
        title = "Interrupt by voice (Gemini Live)",
        subtitle =
            "Live voice only. Turn off if the model cuts itself off: " +
                "it then stops listening while it speaks.",
        checked = state.bargeIn,
        enabled = !state.running,
        onChange = { Engine.setBargeIn(it) },
    )
    SettingSwitch(
        title = "Interrupt ChatGPT by voice (experimental)",
        subtitle = "Listen during answers and stop when new speech is detected. Try 'wait a second'. " +
            "May mishear speaker echo or noise; turn off if it interrupts itself. Uses speech recognition during playback.",
        checked = state.chatBargeIn,
        enabled = !state.running && !state.liveMode,
        onChange = { Engine.setChatBargeIn(it) },
    )
    SettingSwitch(
        title = "Remember conversations",
        subtitle = "ChatGPT mode only. Keep 12 recent text exchanges and summarize older exchanges using ChatGPT. Saved memory is encrypted on this phone and included in future requests. Summaries use plan requests and may omit details. No audio or photos are saved by this feature.",
        checked = state.persistentMemory,
        enabled = !state.running,
        onChange = { Engine.setPersistentMemory(it) },
    )
    SettingSwitch(
        title = "Search older conversations",
        subtitle = "Opt in to retaining up to 40 older text exchanges (up to 1,000 characters each " +
            "per question and answer), encrypted on this phone. Related excerpts may be included " +
            "in ChatGPT requests. Turning off deletes the extra archive. Starts collecting future exchanges.",
        checked = state.searchableMemory,
        enabled = !state.running && state.persistentMemory && !state.liveMode,
        onChange = { Engine.setSearchableMemory(it) },
    )
    ImportedMemorySettings(state)
    OutlinedButton(onClick = { Engine.clearMemory() }, enabled = !state.running) {
      Text("Clear all saved memory")
    }
    Text("Clears recent exchanges, searchable archive, conversation summaries and the imported profile.",
        style = MaterialTheme.typography.bodySmall)
    SettingSwitch(
        title = "Photo instead of video frame",
        subtitle = "ChatGPT mode only. Sharper for small text, but slower.",
        checked = state.photoMode,
        enabled = !state.running,
        onChange = { Engine.setPhotoMode(it) },
    )
    OutlinedTextField(
        value = state.language,
        onValueChange = { Engine.setLanguage(it.trim()) },
        label = { Text("Speech language") },
        supportingText = {
          Text("ChatGPT mode only: language tag for recognition and voice, e.g. en-US, ru-RU.")
        },
        singleLine = true,
        enabled = !state.running,
        modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun ImportedMemorySettings(state: UiState) {
  Text("Import ChatGPT memory", style = MaterialTheme.typography.titleMedium)
  Text(
      "Paste a memory summary you have reviewed from ChatGPT. This is a manual copy, not live " +
          "sync. Your profile is encrypted on this phone, kept separately from conversation " +
          "summaries, and included in future ChatGPT requests. Do not include passwords or tokens.",
      style = MaterialTheme.typography.bodySmall,
  )
  if (!state.persistentMemory || !state.signedIn || state.liveMode) {
    Text("Sign in to ChatGPT, turn off Gemini Live and enable Remember conversations first.",
        style = MaterialTheme.typography.bodySmall)
    return
  }
  StatusLine(state.importedMemoryChars > 0,
      if (state.importedMemoryChars > 0) "Imported profile saved (${state.importedMemoryChars} characters)"
      else "No imported profile saved")
  var draft by remember(state.importedMemoryChars) { mutableStateOf("") }
  OutlinedTextField(
      value = draft,
      onValueChange = { draft = it },
      label = { Text("Paste memory summary") },
      supportingText = { Text("${draft.length} / ${Engine.IMPORTED_MEMORY_LIMIT} characters. Saving replaces the previous imported profile.") },
      isError = draft.length > Engine.IMPORTED_MEMORY_LIMIT,
      minLines = 3,
      maxLines = 8,
      enabled = !state.running,
      modifier = Modifier.fillMaxWidth(),
  )
  OutlinedButton(
      onClick = { if (Engine.importMemory(draft)) draft = "" },
      enabled = !state.running && draft.isNotBlank() && draft.length <= Engine.IMPORTED_MEMORY_LIMIT,
  ) { Text(if (state.importedMemoryChars > 0) "Replace imported memory" else "Save imported memory") }
  if (state.importedMemoryChars > 0) {
    TextButton(onClick = { Engine.clearImportedMemory(); draft = "" }, enabled = !state.running) {
      Text("Remove imported memory")
    }
  }
}

@Composable
private fun LogSection(state: UiState, onCopyLog: () -> Unit) {
  Section("Log") {
    TextButton(onClick = onCopyLog) { Text("Copy log") }
    Text(
        state.log.takeLast(60).joinToString("\n"),
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    )
  }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      content()
    }
  }
}

@Composable
private fun StatusLine(ok: Boolean, text: String) {
  Text(
      (if (ok) "✓ " else "○ ") + text,
      color = if (ok) Accent else MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
      Text(title)
      Text(subtitle, style = MaterialTheme.typography.bodySmall)
    }
    Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
  }
}
