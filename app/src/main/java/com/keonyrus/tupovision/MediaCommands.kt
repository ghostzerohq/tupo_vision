package com.keonyrus.tupovision

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import java.util.Locale

/** Explicit media commands; notification access is used only to query active sessions. */
internal object MediaCommands {
  private val supported = MediaActionService.allowed + "com.google.android.apps.youtube.music"
  private fun sessions(context: Context): List<MediaController> = runCatching {
    context.getSystemService(MediaSessionManager::class.java)
        ?.getActiveSessions(ComponentName(context,MediaWatchService::class.java))
        .orEmpty().filter { it.packageName in supported }
  }.getOrDefault(emptyList())
  fun isPackagePlaying(context: Context, pkg: String): Boolean =
      sessions(context).any { it.packageName == pkg && it.playbackState?.state == PlaybackState.STATE_PLAYING }

  // Check the media session as well as Android's music stream, since either can be unavailable.
  fun musicActive(context: Context): Boolean =
      sessions(context).any { it.playbackState?.state == PlaybackState.STATE_PLAYING } ||
          runCatching { context.getSystemService(AudioManager::class.java)?.isMusicActive == true }.getOrDefault(false)

  private val volumeUp = setOf("volume up", "turn up the volume", "increase volume", "turn the volume up")
  private val volumeDown = setOf("volume down", "turn down the volume", "decrease volume", "turn the volume down")
  private fun actionFor(phrase: String): String? = when (phrase) {
    "pause", "pause music", "pause playback", "pause the music", "pause video", "pause song", "pause the song", "stop music", "stop the music", "stop song", "stop the song", "turn off the music", "turn off music", "pause spotify", "stop spotify" -> "pause"
    "resume", "resume music", "resume the music", "resume playback", "play music", "resume video", "resume spotify", "play spotify", "continue spotify", "continue music", "continue the music", "play the music" -> "play"
    "next track", "next song", "skip track", "skip song", "skip this song", "skip the song", "change the song", "change song", "play the next song", "next song on spotify", "skip song on spotify" -> "next"
    "previous track", "previous song", "go back a song", "play the previous song", "previous song on spotify" -> "previous"
    else -> null
  }

  fun recognizes(command: String): Boolean {
    val phrase = command.lowercase(Locale.ROOT).trim().replace(Regex("""\s+"""), " ")
    return phrase in volumeUp || phrase in volumeDown || actionFor(phrase) != null
  }

  fun isPlaying(context: Context, pkg: String, query: String): Boolean {
    val words = query.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotBlank() }
    return words.isNotEmpty() && sessions(context).any { c ->
      if (c.packageName != pkg || c.playbackState?.state != PlaybackState.STATE_PLAYING) false
      else {
        val m = c.metadata
        val text = listOf(MediaMetadata.METADATA_KEY_TITLE,MediaMetadata.METADATA_KEY_ARTIST,
            MediaMetadata.METADATA_KEY_ALBUM,MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            .joinToString(" ") { m?.getString(it).orEmpty() }.lowercase(Locale.ROOT)
        val normalized = " " + text.replace(Regex("""[^\p{L}\p{N}]+""")," ").trim() + " "
        words.all { normalized.contains(" " + it + " ") }
      }
    }
  }
  fun handle(context: Context, command: String): String? {
    val phrase = command.lowercase(Locale.ROOT).trim().replace(Regex("""\s+"""), " ")
    if (phrase in volumeUp || phrase in volumeDown) {
      val audio = context.getSystemService(AudioManager::class.java) ?: return "Volume control is unavailable."
      val up = phrase in volumeUp
      return runCatching {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        if (up) "Music volume increased." else "Music volume decreased."
      }.getOrDefault("Could not adjust music volume.")
    }
    val action = actionFor(phrase) ?: return null
    if (!MediaWatch.hasAccess(context)) return "Enable Tupo Vision notification access for media controls."
    val sessions = sessions(context).filter { !phrase.endsWith("spotify") || it.packageName == "com.spotify.music" }
    val playing = sessions.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
    val c = when {
      playing.size == 1 -> playing.first()
      sessions.size == 1 -> sessions.first()
      sessions.isEmpty() -> return "No supported media session is active."
      else -> return "Multiple media apps are active. Close the unused one and try again."
    }
    val required = when(action) {
      "pause" -> PlaybackState.ACTION_PAUSE
      "play" -> PlaybackState.ACTION_PLAY
      "next" -> PlaybackState.ACTION_SKIP_TO_NEXT
      else -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
    }
    val available = c.playbackState?.actions ?: 0L
    if (available and required == 0L) return "This media session does not support that control."
    return runCatching {
      when(action) {
        "pause" -> c.transportControls.pause()
        "play" -> c.transportControls.play()
        "next" -> c.transportControls.skipToNext()
        else -> c.transportControls.skipToPrevious()
      }
      "Media $action requested."
    }.getOrDefault("The media command failed.")
  }
}
