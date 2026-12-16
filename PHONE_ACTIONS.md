# Phone actions experimental build

First stage, based on Memory v0.1.12. ChatGPT mode only; commands are handled locally before any camera acquisition or AI request. Use the existing wake phrase, wait for readiness, then speak.

- Open YouTube, YouTube Music, Spotify, Google Maps, Netflix, Chrome, Gmail, Google Calendar, Settings or Twitch.
- Search YouTube for Fallout 76 updates (or another query).
- Find a video on YouTube about smart glasses.

Search opens results, not automatic playback. If Android prevents background activity starts, the app posts a notification; tap it and unlock if required. Allow notifications for this path. No root, OpenClaw or additional subscription required. Commands in AI responses are never executed. Unknown commands go through the existing conversation. The conversation remains active, so Bluetooth audio routing may affect media playback until you end the conversation.

Test with the app visible, in the background and locked; verify YouTube search results, missing apps, notifications disabled, normal conversation, end call and persistent memory. Call/SMS, alarms, media playback controls and OpenClaw are not implemented in this first stage.
