package com.keonyrus.tupovision

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent

/** Opt-in, local voice-command launching. No screen inspection or automated input. */
class HandsFreeLaunchService : AccessibilityService() {
  companion object {
    private var connected: HandsFreeLaunchService? = null

    internal fun tryLaunch(intent: Intent): Boolean {
      val service = connected ?: return false
      val power = service.getSystemService(PowerManager::class.java) ?: return false
      val keyguard = service.getSystemService(KeyguardManager::class.java) ?: return false
      if (!power.isInteractive || keyguard.isKeyguardLocked || keyguard.isDeviceLocked) return false
      return try {
        service.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Engine.log("Hands-free app launch requested")
        true
      } catch (e: Exception) {
        Engine.log("Hands-free app launch unavailable: " + e.javaClass.simpleName)
        false
      }
    }
  }

  override fun onServiceConnected() {
    super.onServiceConnected()
    connected = this
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
  override fun onInterrupt() = Unit

  override fun onUnbind(intent: Intent?): Boolean {
    if (connected === this) connected = null
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    if (connected === this) connected = null
    super.onDestroy()
  }
}
