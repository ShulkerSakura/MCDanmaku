# Debug Session: bilibili-login-websocket-uid

Status: [OPEN]

## Goal

Research and verify whether a logged-in Bilibili live WebSocket flow can receive danmaku with real user UID instead of `uid=0`, so the mod can always display user ID.

## Current Evidence

- Anonymous stable WebSocket flow receives some real UIDs, but many masked messages have `info[2][0] = 0` and nested `user.uid = 0`.
- HTTP username resolution works when a real UID is present.
- Previous Java attempts to use logged-in `getDanmuInfo` token and/or full login cookies caused WebSocket close `1006`.

## Hypotheses

1. Browser logged-in WebSocket uses a different auth packet shape than the current Java auth packet, and missing fields cause `1006`.
2. Browser logged-in WebSocket requires a consistent `buvid3` from login cookie plus specific browser headers/cookies, not the generated anonymous buvid.
3. The logged-in WebSocket still returns `uid=0` for privacy-masked messages, meaning login cannot recover these UIDs.
4. The stable `broadcastlv` node behaves differently from normal `host_list` nodes under logged-in auth.
5. The current Python/Java client misses some browser-side parameters from `getDanmuInfo` or auth that influence UID visibility.

## Evidence Plan

- Build a Python experiment that supports anonymous vs logged-in token, full vs anonymous WebSocket Cookie, and generated vs cookie buvid.
- Log auth response, close behavior, and first several DANMU_MSG UID/name fields.
- Compare whether logged-in flow both stays connected and provides non-zero UIDs for messages that anonymous flow masks.
