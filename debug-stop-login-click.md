# Debug Session: stop-login-click

Status: [OPEN]

## Symptoms

1. After `/danmaku start`, `/danmaku stop` does not fully stop receiving danmaku.
2. After `/danmaku login`, an error is reported and the login page cannot be clicked/opened.
3. UI display adjustment requested separately: do not display UID; only color the danmaku username blue.

## Hypotheses

1. Stop race: the WebSocket close callback schedules reconnect because `running` is still observed as true or a pending delayed reconnect continues after stop.
2. Stop lifecycle leak: the old WebSocket listener remains active and continues dispatching messages even after `stop()` sets `running=false`.
3. Login click event issue: the chat component for `/danmaku login` is being sent with an invalid click event style or an unsupported open URL/file action for this Minecraft version.
4. Login file/path issue: the generated login page path or URI is malformed, causing click/open failure.
5. Login exception issue: `/danmaku login` command throws while generating/sending the clickable component due to API mismatch or file IO error.

## Evidence Collected

From `run/logs/latest.log`:

```text
[14:21:19] [Server thread/INFO] (mcdanmaku) Danmaku client stopped.
[14:21:19] [Render thread/INFO] (Minecraft) [System] [CHAT] Danmaku client stopped.
[14:21:20] [Render thread/INFO] (Minecraft) [System] [CHAT] [Rub1a]: 拆人手柄能不能来一个
...
[14:22:23] [Netty Local IO #2/ERROR] (Minecraft) Error sending packet clientbound/minecraft:system_chat
Caused by: io.netty.handler.codec.EncoderException: Failed to encode: Click event type not allowed: OPEN_FILE literal{Click here to open the Bilibili QR login page}[style={color=aqua,underlined,clickEvent=OpenFile[path=/home/shulker/Dev/MCDanmaku/run/config/mcdanmaku/bilibili-login.html]}]
```

## Conclusions

- Hypothesis 2 confirmed: old WebSocket listener can still dispatch messages after stop because incoming binary frames are not guarded by a per-session token.
- Hypothesis 3 confirmed: `ClickEvent.OpenFile` is not allowed in system chat packets for this Minecraft version. `ClickEvent.OpenUrl(URI)` is available and encodable.
- Hypotheses 4 and 5 are not the primary root causes based on the logged encoder error.

## Fix Applied

- Added `sessionCounter` and `activeSessionId` to `BiliDanmakuClient`.
- `start()` now creates a new session id and `connect(sessionId)`.
- `stop()` invalidates the active session, closes the current socket, interrupts heartbeat, and resets binary fragments.
- `WsListener` now carries its session id and drops `onOpen`, `onBinary`, reconnect scheduling, and error handling when the session is stale.
- `/danmaku login` clickable message now uses `ClickEvent.OpenUrl(loginPage.toUri())` instead of `ClickEvent.OpenFile(loginPage)`.
- Chat display already shows only the username in blue and does not display UID.

## Verification

Build result:

```text
./gradlew build
BUILD SUCCESSFUL
```

## Pending Runtime Verification

Ask user to test:

1. `/danmaku set 13308358`
2. `/danmaku start`
3. Confirm danmaku appears.
4. `/danmaku stop`
5. Confirm no more danmaku appears after the command.
6. `/danmaku login`
7. Confirm the clickable login page message no longer triggers packet encode error and opens the page.
