package com.keonyrus.tupovision

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/** Optional local UI automation, only for an explicit, bounded media request. */
class MediaActionService : AccessibilityService() {
  companion object {
    private var connected: MediaActionService? = null
    internal val allowed = setOf("app.morphe.android.youtube", "com.google.android.youtube", "com.spotify.music")
    internal fun request(pkg: String, query: String, play: Boolean): Boolean {
      val s = connected ?: return false
      // YouTube now uses direct video links, never Accessibility clicks.
      if (pkg != "com.spotify.music" || !s.unlocked()) return false
      val youtube = pkg != "com.spotify.music"
      // Only strip generic wrappers when a video search was explicitly requested.
      val term = if (youtube && play) query.trim()
          .replace(Regex("""^(?:a|an|some)\s+(.+?)\s+videos?$""", RegexOption.IGNORE_CASE), "$1")
          .trim() else query
      if (term.isBlank()) return false
      // Use the already-supported search link rather than typing into a keyboard.
      val direct = if (youtube && play) Intent(Intent.ACTION_VIEW,
          Uri.parse("https://www.youtube.com/results").buildUpon()
              .appendQueryParameter("search_query", term).build()).setPackage(pkg)
          .takeIf { it.resolveActivity(s.packageManager) != null } else null
      // No speculative UI search for video playback: use the known link or
      // let PhoneActions open search without automated result clicks.
      if (youtube && play && direct == null) return false
      val intent = direct ?: s.packageManager.getLaunchIntentForPackage(pkg) ?: return false
      s.cancel()
      return try {
        s.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val now = SystemClock.elapsedRealtime()
        s.pending = Request(pkg, term, play, now + 22000,
            directSearch = direct != null, typed = direct != null, submitted = direct != null,
            nextAt = if (direct != null) now + 1800 else 0L)
        Engine.reportMediaAction(if (direct != null) "YouTube search link opened. Waiting for matching results."
            else "Media search requested. Waiting for the app.")
        s.handler.postDelayed(s.tick, 650)
        true
      } catch (_: Exception) { false }
    }
    internal fun cancelPending() { connected?.cancel() }
  }

  private data class Request(val pkg: String, val query: String, val play: Boolean, val deadline: Long,
      var enteredApp: Boolean = false, var openedSearch: Boolean = false, var typed: Boolean = false,
      var submitted: Boolean = false, var selected: Boolean = false, var playPressed: Boolean = false,
      val directSearch: Boolean = false, var nextAt: Long = 0, var selectedAt: Long = 0,
      var keyboardSince: Long = 0, var resultsReported: Boolean = false)

  private val handler = Handler(Looper.getMainLooper())
  private var pending: Request? = null
  private val tick = object : Runnable {
    override fun run() {
      val job = pending ?: return
      try {
        step(job)
      } catch (_: Exception) {
        finish("Media automation stopped: app controls were unavailable.")
      }
      if (pending === job) handler.postDelayed(this, 350)
    }
  }

  override fun onServiceConnected() {
    super.onServiceConnected()
    connected = this
  }
  override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
  override fun onInterrupt() { cancel() }
  override fun onUnbind(intent: Intent?): Boolean {
    cancel()
    if (connected === this) connected = null
    return super.onUnbind(intent)
  }
  override fun onDestroy() {
    cancel()
    if (connected === this) connected = null
    super.onDestroy()
  }

  private fun cancel() {
    pending = null
    handler.removeCallbacks(tick)
  }
  private fun finish(message: String) {
    cancel()
    Engine.reportMediaAction(message)
  }
  private fun unlocked(): Boolean {
    val power = getSystemService(PowerManager::class.java) ?: return false
    val keyguard = getSystemService(KeyguardManager::class.java) ?: return false
    return power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked
  }

  private fun norm(s: CharSequence?): String = s.toString().lowercase(Locale.ROOT)
      .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
  private fun text(n: AccessibilityNodeInfo): String = norm(n.text)
  private fun desc(n: AccessibilityNodeInfo): String = norm(n.contentDescription)
  private fun id(n: AccessibilityNodeInfo): String = n.viewIdResourceName.orEmpty().lowercase(Locale.ROOT)
  private fun matching(label: String, query: String): Boolean {
    val words = norm(query).removePrefix("some ").split(" ").filter { it.isNotBlank() }
    val hay = " " + norm(label) + " "
    return words.isNotEmpty() && words.all { hay.contains(" " + it + " ") }
  }
  private fun safe(n: AccessibilityNodeInfo, pkg: String): Boolean =
      n.packageName?.toString() == pkg && n.isVisibleToUser && n.isEnabled && !n.isPassword

  // Limit traversal and never retain or transmit screen content.
  private fun nodes(root: AccessibilityNodeInfo, pkg: String): List<AccessibilityNodeInfo> {
    val out = ArrayList<AccessibilityNodeInfo>()
    val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty() && out.size < 400) {
      val n = queue.removeFirst()
      if (n.packageName?.toString() != pkg || n.isPassword) continue
      out.add(n)
      for (i in 0 until minOf(n.childCount, 80)) n.getChild(i)?.let { queue.add(it) }
    }
    return out
  }
  private fun searchField(n: AccessibilityNodeInfo, pkg: String): Boolean {
    if (!safe(n,pkg) || !n.isEditable) return false
    val label = listOf(text(n), desc(n), norm(n.hintText), id(n)).joinToString(" ")
    return label.contains("search") || label.contains("what do you want to listen to") ||
        (pkg == "com.spotify.music" && label.contains("find"))
  }
  private fun click(n: AccessibilityNodeInfo, pkg: String): Boolean {
    var current: AccessibilityNodeInfo? = n
    repeat(4) {
      val candidate = current ?: return false
      if (!safe(candidate,pkg) || candidate.isEditable) return false
      val bounds = android.graphics.Rect()
      candidate.getBoundsInScreen(bounds)
      if (candidate.isClickable && bounds.height() in 1..(resources.displayMetrics.heightPixels / 2) &&
          candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
      current = candidate.parent
    }
    return false
  }
  private fun searchButton(n: AccessibilityNodeInfo, pkg: String): Boolean {
    if (!safe(n,pkg) || n.isEditable) return false
    val labels = setOf(text(n), desc(n))
    return labels.any { it in setOf("search", "search youtube", "search spotify", "what do you want to listen to", "search music") }
  }
  private fun result(n: AccessibilityNodeInfo, pkg: String, query: String): Boolean {
    if (!safe(n,pkg) || n.isEditable) return false
    val a = text(n)
    val b = desc(n)
    val identity = id(n)
    if (pkg != "com.spotify.music" && (identity.contains("channel") ||
        identity.contains("topic") || a.endsWith(" topic") || b.contains("subscribers") && !b.contains("views"))) return false
    if (identity.contains("suggest") || identity.contains("history") || identity.contains("query") ||
        identity.contains("search_bar") || identity.contains("search_text") ||
        identity.contains("search_edit") || identity.contains("search_query")) return false
    if (a.startsWith("search for ") || b.startsWith("search for ") ||
        a.startsWith("recent search") || b.startsWith("recent search") ||
        a.startsWith("remove ") || b.startsWith("remove ") ||
        b.contains("more options") || b.contains("add to") || b.contains("playlist options")) return false
    // Only click a result when all requested terms are actually present in a visible label.
    return matching(a,query) || matching(b,query)
  }
  // A matching label alone is not a video: a Subscribe button can contain a
  // channel name. For YouTube use only a self-clickable, identifiable video
  // card. Never climb to a parent or tap an unlabeled/generic control.
  private val blockedVideoControl = Regex(
      """\b(subscribe|subscribed|unsubscribe|subscribers|membership|join|notification|notifications|channel|topic|playlist|save|share|download|like|dislike|report|options|settings|search|sponsored|advertisement|ad)\b""",
      RegexOption.IGNORE_CASE)
  private val videoDuration = Regex(
      """(?:\b\d{1,2}:\d{2}(?::\d{2})?\b|\b\d+\s+(?:hours?|minutes?|seconds?)\b)""",
      RegexOption.IGNORE_CASE)
  private val videoViews = Regex("""\b(?:views?|watching)\b""", RegexOption.IGNORE_CASE)
  private fun videoCard(n: AccessibilityNodeInfo, pkg: String, query: String): Boolean {
    if (!safe(n,pkg) || n.isEditable || !n.isClickable || n.isCheckable) return false
    val cls = n.className?.toString().orEmpty().lowercase(Locale.ROOT)
    if (cls.contains("button") || cls.contains("switch") || cls.contains("checkbox")) return false
    val identity = id(n).substringAfterLast('/')
    val raw = listOf(n.text?.toString().orEmpty(), n.contentDescription?.toString().orEmpty()).joinToString(" ")
    if (blockedVideoControl.containsMatchIn(raw) ||
        blockedVideoControl.containsMatchIn(identity.replace('_', ' '))) return false
    if (!matching(raw,query) || !videoDuration.containsMatchIn(raw) ||
        !videoViews.containsMatchIn(raw)) return false
    // Reject cards containing account-action controls even if the parent is
    // labeled like a video. A partial tree is not sufficient evidence.
    val queue = java.util.ArrayDeque<AccessibilityNodeInfo>()
    queue.add(n)
    var seen = 0
    while (queue.isNotEmpty()) {
      if (++seen > 100) return false
      val child = queue.removeFirst()
      if (!safe(child,pkg)) continue
      val label = listOf(text(child), desc(child), id(child).replace('_',' ')).joinToString(" ")
      if (Regex("""\b(subscribe|subscribed|unsubscribe|join|membership|notification|notifications)\b""").containsMatchIn(label)) return false
      if (child.childCount > 50) return false
      for (i in 0 until child.childCount) child.getChild(i)?.let { queue.add(it) }
    }
    val bounds = android.graphics.Rect()
    n.getBoundsInScreen(bounds)
    return bounds.height() in 1..(resources.displayMetrics.heightPixels / 2)
  }

  private fun playButton(n: AccessibilityNodeInfo, pkg: String): Boolean =
      safe(n,pkg) && !n.isEditable && (text(n) in setOf("play","play music","play video","play all") ||
          desc(n) in setOf("play","play music","play video","play all"))

  private fun step(j: Request) {
    val now = SystemClock.elapsedRealtime()
    if (!unlocked()) return finish("Media automation stopped because the phone is locked.")
    if (now > j.deadline) return finish(if (j.selected) "A matching result was selected, but playback could not be verified."
        else if (j.directSearch && !j.resultsReported) "Search link sent; the results screen could not be verified."
        else if (j.directSearch) "No safely identifiable matching video. No result was clicked."
        else if (j.typed) "Search text entered. No verified matching result or submission was available."
        else "Could not find the app's search field.")
    if (now < j.nextAt) return
    val root = rootInActiveWindow ?: return
    val activePackage = root.packageName?.toString().orEmpty()
    if (activePackage != j.pkg) {
      if (j.enteredApp) {
        val keyboard = runCatching {
          Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
              .orEmpty().substringBefore('/')
        }.getOrDefault("")
        // The IME can temporarily be the active window while search is submitted.
        // Never inspect or click that window; wait briefly for the requested app only.
        if (j.pkg != "com.spotify.music" && !j.selected && keyboard.isNotBlank() && activePackage == keyboard) {
          if (j.keyboardSince == 0L) {
            j.keyboardSince = now
            Engine.reportMediaAction("Waiting for the keyboard to close.")
          }
          if (now - j.keyboardSince > 4000L) finish("Media automation stopped: keyboard remained active.")
        } else {
          finish("Media automation stopped because the active app changed (" +
              (if (activePackage == packageName) "Freya" else if (activePackage == "com.android.systemui") "Android system UI" else "other app") +
              ").")
        }
      }
      return
    }
    j.keyboardSince = 0
    j.enteredApp = true
    val all = nodes(root,j.pkg)
    val query = if (j.play) j.query.replace(Regex("""^some\s+""", RegexOption.IGNORE_CASE), "").trim() else j.query
    if (query.isBlank()) return finish("No search term was provided.")

    if (!j.typed) {
      val field = all.firstOrNull { searchField(it,j.pkg) }
      if (field != null) {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,query) }
        if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args)) {
          j.typed = true
          j.nextAt = now + 900
        }
        return
      }
      val button = all.firstOrNull { searchButton(it,j.pkg) }
      if (button != null && (!j.openedSearch || now > j.nextAt)) {
        if (click(button,j.pkg)) { j.openedSearch = true; j.nextAt = now + 1000 }
      }
      return
    }
    if (!j.submitted) {
      val field = all.firstOrNull { searchField(it,j.pkg) }
      if (j.pkg == "com.spotify.music") {
        // Spotify normally updates results while typing.
        j.submitted = true
        j.nextAt = now + 1400
        if (!j.play) return finish("Spotify search text entered. Check the displayed results.")
        return
      }
      if (field != null && matching(text(field),query) &&
          field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
        j.submitted = true
        j.nextAt = now + 1500
        if (!j.play) return finish("YouTube search submitted. Check the displayed results.")
        return
      }
      // Only submit an explicitly labeled search suggestion; never tap an arbitrary result here.
      val suggestion = all.firstOrNull {
        safe(it,j.pkg) && !it.isEditable &&
            (desc(it) == "search for " + norm(query) || text(it) == "search for " + norm(query))
      }
      if (suggestion != null && click(suggestion,j.pkg)) {
        j.submitted = true
        j.nextAt = now + 1500
        if (!j.play) return finish("YouTube search submitted. Check the displayed results.")
        return
      }
      return
    }
    if (!j.play) return finish("Search submitted.")
    if (!j.selected) {
      // Avoid clicking suggestions while YouTube still has the editable search box open.
      if (j.pkg != "com.spotify.music" && all.any { searchField(it,j.pkg) && it.isFocused }) return
      // A direct link can briefly leave the old screen visible. Require a visible
      // search-query label before considering any result on the new screen.
      if (j.directSearch && all.none {
        safe(it,j.pkg) && (id(it).contains("search") || searchField(it,j.pkg)) &&
            (text(it) == norm(query) || desc(it) == norm(query))
      }) return
      if (!j.resultsReported) {
        j.resultsReported = true
        Engine.reportMediaAction("Search ready. Looking for a matching result.")
      }
      val clicked = if (j.pkg != "com.spotify.music") {
        // Do not retry a different control after a click. No ancestor fallback.
        val video = all.firstOrNull { videoCard(it,j.pkg,query) }
        if (video != null) {
          val currentRoot = rootInActiveWindow
          if (currentRoot?.packageName?.toString() != j.pkg || !unlocked()) return
          if (!video.refresh() || !videoCard(video,j.pkg,query)) return
          video.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } else false
      } else {
        val candidates = all.filter { result(it,j.pkg,query) }
            .sortedByDescending { if (text(it) == norm(query) || desc(it) == norm(query)) 2 else 1 }
        candidates.any { click(it,j.pkg) }
      }
      if (clicked) {
        j.selected = true
        j.selectedAt = now
        j.nextAt = now + 1800
        Engine.reportMediaAction("Matching media result selected. Checking playback.")
      }
      return
    }
    if (MediaCommands.isPlaying(this,j.pkg,query)) return finish("Playback verified in the requested app.")
    // Do not tap another Play control if the selected result already started playback.
    // Metadata can lag behind the transport state, so do not treat that as permission to toggle.
    if (MediaCommands.isPackagePlaying(this, j.pkg)) {
      if (now - j.selectedAt > 6500) finish("Playback started; the matching title could not be verified.")
      return
    }
    // Artist/album pages sometimes need a separate Play button. Require a matching visible label.
    if (j.pkg == "com.spotify.music" && !j.playPressed && now - j.selectedAt > 1800 &&
        all.any { safe(it,j.pkg) && !it.isEditable && (matching(text(it),query) || matching(desc(it),query)) }) {
      val button = all.firstOrNull { playButton(it,j.pkg) }
      if (button != null && click(button,j.pkg)) {
        j.playPressed = true
        j.nextAt = now + 1800
      }
    }
    if (now - j.selectedAt > 6500) finish("Media result selected. Playback could not be verified.")
  }
}
