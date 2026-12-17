# v0.1.30 experimental verification

- Install over v0.1.29, keep app ID/signing, memory, login.
- Disable legacy media controls and Media Control accessibility. Leave Hands-free Launch if wanted.
- With glasses disconnected and voice stopped, type a question, then follow-up; ensure no mic/camera activity. Reopen and test remembered context with persistent memory enabled.
- Type Open Settings; check app opens. Type or speak Play Fallout 76 on YouTube with no API key: opens search only and reports reason. No account action.
- Paste an actual HTTPS YouTube watch/short/live or youtu.be link into text chat; expected direct video open. Verify playback manually. Reject unrelated URLs as local playback actions.
- Optional: enable YouTube Data API v3 in your own Google Cloud project, create API-restricted key, enter only in app settings. Repeat topic command; check direct video opens in Morphe or YouTube. Result chosen by YouTube relevance, actual playback not guaranteed. Invalid key/quota/network failure falls back to search. Key not logged or committed.
- Cancel a pending lookup and verify no app launch; test text cancellation, voice start guard, sign out, memory clear, camera and audio regressions. Existing active voice audio issue deferred.
- Check legacy Spotify opt-in behavior separately. No root changes.
