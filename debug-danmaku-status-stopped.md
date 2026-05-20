# Debug Session: danmaku-status-stopped

Status: [OPEN]

## Symptom

游戏内无法获取弹幕，`/danmaku status` 始终显示 stopped。

## Hypotheses

1. `/danmaku start` 命令没有调用到同一个 `BiliDanmakuClient` 实例，导致实际客户端未启动。
2. `start()` 被调用了，但由于 `roomId <= 0` 提前返回，`running` 保持 false。
3. `start()` 设置 `running = true` 后，连接 B 站弹幕服务器失败，`connect()` 捕获异常后把 `running` 改回 false。
4. 命令注册在错误环境或状态读取逻辑错误，`status` 读取到的不是弹幕客户端真实状态。
5. B 站 API 或 WebSocket 鉴权/压缩协议不兼容，导致连接建立后很快关闭或异常。

## Evidence Collected

Runtime log:

```text
[22:11:42] [Server thread/INFO] (mcdanmaku) Room ID set to 24603377.
[22:11:49] [Render thread/INFO] (Minecraft) [System] [CHAT] Danmaku client started for room 24603377.
[22:11:49] [ForkJoinPool.commonPool-worker-1/ERROR] (mcdanmaku) Failed to get danmu info: {"code":-352,"message":"-352","ttl":1}
[22:11:53] [Render thread/INFO] (Minecraft) [System] [CHAT] Status: Stopped | Room: 24603377
```

Conclusion: `/danmaku start` is executed and the shared client instance is used. The client returns to `Stopped` because `getDanmuInfo` fails with `-352`, and `connect()` sets `running = false`.

## Post-Fix Attempt 1 Evidence

Runtime log after adding WBI signing:

```text
[22:17:38] [Render thread/INFO] (Minecraft) [System] [CHAT] Danmaku client started for room 24603377.
[22:17:38] [ForkJoinPool.commonPool-worker-1/ERROR] (mcdanmaku) Failed to connect to danmaku server
java.io.IOException: Failed to get WBI keys: {"code":-101,"message":"账号未登录","ttl":1,"data":{"isLogin":false,"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"},"ip_region":"CN"}}
[22:17:42] [Render thread/INFO] (Minecraft) [System] [CHAT] Status: Stopped | Room: 24603377
```

## Final Fix Evidence

Switched from `xlive/web-room/v1/index/getDanmuInfo` to `room/v1/Danmu/getConf`, which returned `code:0` in independent verification and provides `token` plus `host_server_list` for WebSocket auth.

Runtime log after the fix:

```text
[22:24:43] [Server thread/INFO] (mcdanmaku) Room ID set to 24603377.
[22:24:46] [Render thread/INFO] (Minecraft) [System] [CHAT] Danmaku client started for room 24603377.
[22:24:47] [ForkJoinPool.commonPool-worker-1/INFO] (mcdanmaku) Connected to Bilibili live room 24603377.
[22:24:47] [HttpClient-1-Worker-0/INFO] (mcdanmaku) Auth response received.
[22:24:56] [Render thread/INFO] (Minecraft) [System] [CHAT] Status: Running | Room: 24603377
```

Conclusion: The stopped status was caused by the Bilibili config API rejecting the previous request with `-352`. The replacement endpoint successfully provides WebSocket auth info and keeps the client running.
