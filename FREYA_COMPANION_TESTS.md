# Freya companion-mode regression checklist

Baseline: v0.1.24 (fd8c82c). Scope: default companion mode, not a replacement for Meta AI.

- Install over v0.1.24 with the existing signing key. Verify ChatGPT sign-in, stored memory, and camera permission are preserved.
- On first launch, even if old voice standby was enabled, verify voice wake and legacy media controls are off. No standby microphone should be armed.
- Play Spotify while Freya is idle; test native Meta wake, next track, pause and resume. Freya should not pause playback or start a session from media events.
- Start a conversation manually and ask what is visible; check camera and voice. End the conversation and verify music and native controls recover. Active conversation may still affect audio: this change does not replace Android speech recognition or Bluetooth routing.
- Test a saved memory and a non-media phone action, e.g. Open Settings or Search Chrome for a topic.
- With legacy media off, ask Freya to pause music, change the song, play on Spotify, or open Spotify; expect delegation, no media action. YouTube search remains available via app links rather than accessibility media automation. Test music-trigger standby cannot arm.
- Optional: explicitly enable legacy controls, test old paths, then disable again; ensure music-trigger standby stops.
- Optional: opt in to experimental voice standby, test actual microphone route and turn it off again.
- No SDK upgrade or new speech/voice invocation integration is included. Verify exact glasses model, firmware, companion app and approval/region requirements before implementing native invocation.
- CI compilation is not device validation.
