# Debug Session: login-websocket-close

Status: [OPEN]

## Symptom

Bilibili QR login succeeds, but after `/danmaku set` and `/danmaku start`, logs show WebSocket disconnects and no danmaku is received.

## Hypotheses

1. The persisted login cookie is appended together with generated `buvid3`, causing duplicate `buvid3` or conflicting cookie values, and Bilibili closes the WebSocket.
2. The QR login cookie lacks or changes `buvid3`, while the auth packet sends a different generated `buvid`, causing HTTP token, WebSocket handshake, and auth packet identity mismatch.
3. The WebSocket handshake rejects sensitive logged-in cookies or requires a different subset of cookies than `getDanmuInfo`.
4. The selected host or port is unstable only under logged-in credential context, causing close code 1006 or auth failure.
5. The auth response after login is non-zero or contains an error body, but current logs only show a generic close.

## Evidence Collected

From `run/logs/latest.log`:

```text
[00:09:16] Danmaku WebSocket target: wss://broadcastlv.chat.bilibili.com:2245/sub cookieNames=SESSDATA,bili_jct,DedeUserID,DedeUserID__ckMd5,sid,buvid3,b_nut
[00:09:17] Connected to Bilibili live room 331537.
[00:09:17] WebSocket closed: 1006 -
...
[00:09:44] Danmaku WebSocket target: wss://broadcastlv.chat.bilibili.com:2245/sub cookieNames=buvid3,b_nut
[00:09:44] Connected to Bilibili live room 331537.
[00:09:44] Auth response received: {"code":0}
```

## Conclusion

Logged-in cookies work for HTTP login and `getDanmuInfo`, but sending the full logged-in cookie set in the WebSocket handshake makes Bilibili close the socket before auth response. Anonymous WebSocket handshake with only `buvid3,b_nut` works.

## Fix

Keep logged-in cookie for HTTP APIs, but use only generated anonymous `buvid3,b_nut` for WebSocket handshake.
