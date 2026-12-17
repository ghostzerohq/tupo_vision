# Experimental audio handoff

Reported on v0.1.19: Spotify repeatedly pauses/resumes during a conversation, then plays normally after Stop. Code review found a persistent Bluetooth communication route and a missing navigation phrase. The route is a candidate cause, not verified on hardware.

Changes: release conversation audio before explicit playback, transport, volume or navigation commands; dispatch only after shutdown; preserve an already enabled wake standby; prefer phone microphone recognition during media handoff or detected playback; avoid extra Play taps when a media session already reports playing; accept navigate me home and related phrases. Media handoff uses visual status instead of spoken confirmation to avoid disrupting playback. No automatic resume is injected. Google Maps must resolve saved-place aliases itself.

Device checks (not yet run):
- Start Spotify manually, then enable wake standby and speak Hey Freya. Observe playback for 60 seconds before and after a command.
- Play a specific song on Spotify; verify exactly one result selection, correct track and uninterrupted playback after standby.
- Repeat pause, resume the music, next song, previous song, volume up/down, each as an explicit command after wake.
- Test YouTube Morphe playback and result verification; test with notification access on and off.
- Test navigate me home and navigate me to a known destination; verify actual destination before driving.
- Test wake recognition with phone in pocket during music; handset mic may be less reliable than glasses mic. If Android recognition still interrupts music, capture logs and test alternative input routing before marking fixed.
- Regression: camera, memory, authentication, wake standby when music is off, voice interruption, End Call and manual Stop. Confirm normal conversation remains multi-turn outside local handoff.
- Verify APK is signed by the existing memory key, install in place, and confirm memory survives.
