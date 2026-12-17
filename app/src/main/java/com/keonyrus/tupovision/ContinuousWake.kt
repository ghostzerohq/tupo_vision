package com.keonyrus.tupovision

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import java.util.zip.ZipInputStream

/**
 * Continuous local speech decoding for the wake phrase. No network or focus request.
 * The caller may establish a Bluetooth communication route before starting. Audio is
 * discarded after decoding; the actual microphone route is verified by AudioRecord.
 */
internal class ContinuousWake(
    private val context: Context,
    private val glasses: Boolean,
    private val onReady: (String) -> Unit,
    private val onWake: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
  companion object {
    private const val RATE = 16000
    private const val MODEL_NAME = "vosk-model-small-en-us-0.15"
    private val extractionLock = Any()
  }
  private val main = Handler(Looper.getMainLooper())
  @Volatile private var stopped = false
  @Volatile private var recorder: AudioRecord? = null
  private val recorderGate = Any()
  private val released = CompletableDeferred<Unit>()

  fun start() {
    Thread({ run() }, "FreyaContinuousWake").start()
  }

  fun stop() {
    synchronized(recorderGate) {
      stopped = true
      val active = recorder
      if (active == null) released.complete(Unit)
      else runCatching { active.stop() }
    }
  }

  suspend fun awaitRelease() { released.await() }

  private fun post(action: () -> Unit) {
    main.post { if (!stopped) action() }
  }

  private fun modelDir(): File = synchronized(extractionLock) {
    val root = File(context.noBackupFilesDir, "freya-offline-wake")
    val model = File(root, MODEL_NAME)
    val marker = File(model, ".complete")
    if (!marker.exists()) {
      model.deleteRecursively()
      root.mkdirs()
      ZipInputStream(context.assets.open("$MODEL_NAME.zip")).use { zip ->
        while (true) {
          val entry = zip.nextEntry ?: break
          val destination = File(root, entry.name)
          require(destination.canonicalPath.startsWith(model.canonicalPath + File.separator) ||
              destination.canonicalPath == model.canonicalPath) { "Unexpected speech model path" }
          if (entry.isDirectory) destination.mkdirs()
          else {
            destination.parentFile?.mkdirs()
            destination.outputStream().use { zip.copyTo(it) }
          }
          zip.closeEntry()
        }
      }
      check(File(model, "am/final.mdl").isFile) { "Incomplete offline model" }
      marker.writeText("ready")
    }
    model
  }

  private fun preferredInput(): AudioDeviceInfo {
    val manager = context.getSystemService(AudioManager::class.java)
        ?: error("Audio manager unavailable")
    val inputs = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
    if (!glasses) return inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        ?: error("Built-in microphone unavailable")
    val bluetooth = inputs.filter {
      it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }
    val named = bluetooth.filter {
      val name = it.productName.toString().lowercase(java.util.Locale.ROOT)
      "ray-ban" in name || "ray ban" in name || "meta" in name || "oakley" in name
    }
    return named.singleOrNull() ?: bluetooth.singleOrNull()
        ?: error("No unambiguous Bluetooth microphone; connect only the glasses")
  }

  @SuppressLint("MissingPermission")
  private fun run() {
    var model: Model? = null
    var recognizer: Recognizer? = null
    var audio: AudioRecord? = null
    var heard: String? = null
    var failure: String? = null
    try {
      val directory = modelDir()
      if (stopped) return
      val m = Model(directory.absolutePath)
      model = m
      if (stopped) return
      val decoder = Recognizer(m, RATE.toFloat())
      recognizer = decoder
      val input = preferredInput()
      val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
      check(min > 0) { "Unsupported recording format" }
      val r = AudioRecord.Builder()
          .setAudioSource(if (glasses) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION)
          .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
              .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
              .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
          .setBufferSizeInBytes(maxOf(min * 2, RATE / 2))
          .build()
      audio = r
      synchronized(recorderGate) {
        if (stopped) return
        recorder = r
        check(r.state == AudioRecord.STATE_INITIALIZED) { "Recorder initialization failed" }
        check(r.setPreferredDevice(input)) { "Requested microphone could not be selected" }
        r.startRecording()
      }
      val buffer = ShortArray(1600)
      var lastRoute = -1
      var attempts = 0
      while (!stopped) {
        val count = r.read(buffer, 0, buffer.size)
        if (stopped) break
        check(count > 0) { "Microphone read failed: $count" }
        val actual = r.routedDevice
        if (actual == null || actual.id != input.id) {
          if (++attempts >= 10) error("Requested microphone route unavailable (actual type: "+actual?.type+")")
          continue
        }
        attempts = 0
        if (actual.id != lastRoute) {
          lastRoute = actual.id
          post { onReady("Offline wake input: "+actual.productName+" (type "+actual.type+")") }
        }
        if (decoder.acceptWaveForm(buffer, count)) {
          val text = JSONObject(decoder.result).optString("text")
          if (WakePhrase.command(text) != null) {
            heard = text
            break
          }
        }
      }
    } catch (e: Throwable) {
      if (!stopped) failure = e.message ?: e.javaClass.simpleName
    } finally {
      synchronized(recorderGate) {
        runCatching { audio?.stop() }
        runCatching { audio?.release() }
        recorder = null
        released.complete(Unit)
      }
      runCatching { recognizer?.close() }
      runCatching { model?.close() }
    }
    if (!stopped) {
      val error = failure
      val phrase = heard
      if (error != null) post { onError(error) }
      else if (phrase != null) post { onWake(phrase) }
    }
  }
}
