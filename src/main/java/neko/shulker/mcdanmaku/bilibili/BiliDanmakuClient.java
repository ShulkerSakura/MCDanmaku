package neko.shulker.mcdanmaku.bilibili;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neko.shulker.mcdanmaku.Mcdanmaku;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.zip.InflaterInputStream;

public class BiliDanmakuClient {

    private static final boolean DEBUG = Boolean.getBoolean("mcdanmaku.debug");

    private static void debugLog(String msg, Object... args) {
        if (DEBUG) {
            Mcdanmaku.LOGGER.info("[DEBUG] " + msg, args);
        }
    }

    private static final String DANMU_INFO_URL = "https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo";
    private static final String NAV_URL = "https://api.bilibili.com/x/web-interface/nav";
    private static final String WS_URL_TEMPLATE = "wss://%s:%d/sub";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int[] WBI_MIXIN_KEY_ENC_TAB = {
            46, 47, 18, 2, 53, 8, 23, 32,
            15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19,
            29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61,
            26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63,
            57, 62, 11, 36, 20, 34, 44, 52
    };

    private final HttpClient httpClient;
    private final BiliAuthManager authManager;
    private final String buvid3;
    private final long bNut;
    private final String userCookie;
    private final AtomicLong sessionCounter = new AtomicLong();
    private volatile long activeSessionId;
    private java.net.http.WebSocket webSocket;
    private volatile boolean running = false;
    private volatile long roomId = -1;
    private volatile long nextRoomId = -1;
    private Thread heartbeatThread;
    private final ByteArrayOutputStream binaryFragmentBuffer = new ByteArrayOutputStream();
    private long danmakuCount;
    private long otherCommandCount;
    private long heartbeatResponseCount;
    private long unsupportedPacketCount;
    private long lastStatsLogTime;
    private Consumer<DanmakuMessage> onDanmakuCallback;

    public BiliDanmakuClient(BiliAuthManager authManager) {
        this.httpClient = HttpClient.newHttpClient();
        this.authManager = authManager;
        this.buvid3 = UUID.randomUUID().toString().toUpperCase() + "infoc";
        this.bNut = System.currentTimeMillis() / 1000;
        String cookie = System.getenv("BILIBILI_COOKIE");
        this.userCookie = cookie == null || cookie.isBlank() ? null : cookie;
    }

    public void setOnDanmakuCallback(Consumer<DanmakuMessage> callback) {
        this.onDanmakuCallback = callback;
    }

    public void setRoomId(long roomId) {
        if (running) {
            this.nextRoomId = roomId;
            Mcdanmaku.LOGGER.info("Room ID set to {}. Will take effect after stop and start.", roomId);
        } else {
            this.roomId = roomId;
            this.nextRoomId = -1;
            Mcdanmaku.LOGGER.info("Room ID set to {}.", roomId);
        }
    }

    public long getRoomId() {
        return roomId;
    }

    public boolean isRunning() {
        return running;
    }

    public void start() {
        if (running) {
            Mcdanmaku.LOGGER.warn("Danmaku client is already running.");
            return;
        }
        if (roomId <= 0) {
            Mcdanmaku.LOGGER.error("No room ID set. Use /danmaku set <roomId> first.");
            return;
        }
        running = true;
        activeSessionId = sessionCounter.incrementAndGet();
        danmakuCount = 0;
        otherCommandCount = 0;
        heartbeatResponseCount = 0;
        unsupportedPacketCount = 0;
        lastStatsLogTime = System.currentTimeMillis();
        debugLog("start() scheduled connect for room {} session {}", roomId, activeSessionId);
        long sessionId = activeSessionId;
        CompletableFuture.runAsync(() -> connect(sessionId));
    }

    public void stop() {
        if (!running) {
            return;
        }
        running = false;
        activeSessionId = sessionCounter.incrementAndGet();
        if (webSocket != null) {
            closeWebSocket(webSocket);
            webSocket = null;
        }
        if (heartbeatThread != null) {
            heartbeatThread.interrupt();
            heartbeatThread = null;
        }
        synchronized (binaryFragmentBuffer) {
            binaryFragmentBuffer.reset();
        }
        if (nextRoomId > 0) {
            roomId = nextRoomId;
            nextRoomId = -1;
            Mcdanmaku.LOGGER.info("Room ID updated to {} for next start.", roomId);
        }
        Mcdanmaku.LOGGER.info("Danmaku client stopped.");
    }

    private void connect(long sessionId) {
        if (!isSessionActive(sessionId)) {
            return;
        }
        try {
            String danmuInfoUrl = buildSignedDanmuInfoUrl();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(danmuInfoUrl))
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://live.bilibili.com/" + roomId)
                    .header("Origin", "https://live.bilibili.com")
                    .header("Cookie", buildConnectionCookieHeader())
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (!isSessionActive(sessionId)) {
                return;
            }
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            if (json.get("code").getAsInt() != 0) {
                Mcdanmaku.LOGGER.error("Failed to get danmu info: {}", response.body());
                if (isSessionActive(sessionId)) {
                    running = false;
                }
                return;
            }
            JsonObject data = json.getAsJsonObject("data");
            String token = data.get("token").getAsString();
            JsonArray hostList = data.getAsJsonArray("host_list");
            if (hostList == null || hostList.isEmpty()) {
                Mcdanmaku.LOGGER.error("No host list in danmu info.");
                if (isSessionActive(sessionId)) {
                    running = false;
                }
                return;
            }
            JsonObject host = chooseHost(hostList);
            String hostAddr = host.get("host").getAsString();
            int wssPort = host.has("wss_port") ? host.get("wss_port").getAsInt() : 443;
            String wsUrl = String.format(WS_URL_TEMPLATE, hostAddr, wssPort);
            debugLog("Danmaku WebSocket target: {} cookieNames={} authUid={} session={}", wsUrl, getCookieNamesForLog(buildConnectionCookieHeader()), getAuthUid(), sessionId);

            java.net.http.WebSocket.Builder wsBuilder = httpClient.newWebSocketBuilder();
            wsBuilder.header("User-Agent", USER_AGENT);
            wsBuilder.header("Origin", "https://live.bilibili.com");
            wsBuilder.header("Referer", "https://live.bilibili.com/" + roomId);
            wsBuilder.header("Cookie", buildConnectionCookieHeader());
            java.net.http.WebSocket socket = wsBuilder.buildAsync(URI.create(wsUrl), new WsListener(sessionId)).join();
            if (!isSessionActive(sessionId)) {
                closeWebSocket(socket);
                return;
            }
            webSocket = socket;
            sendAuthPacket(token);
            startHeartbeat(sessionId);
            Mcdanmaku.LOGGER.info("Connected to Bilibili live room {}.", roomId);
        } catch (Exception e) {
            Mcdanmaku.LOGGER.error("Failed to connect to danmaku server", e);
            if (isSessionActive(sessionId)) {
                running = false;
            }
        }
    }

    private boolean isSessionActive(long sessionId) {
        return running && activeSessionId == sessionId;
    }

    private void closeWebSocket(java.net.http.WebSocket socket) {
        if (socket != null) {
            try {
                socket.sendClose(java.net.http.WebSocket.NORMAL_CLOSURE, "Client stopping");
            } catch (Exception e) {
                debugLog("Failed to close websocket cleanly: {}", e.toString());
            }
        }
    }

    private JsonObject chooseHost(JsonArray hostList) {
        for (JsonElement element : hostList) {
            JsonObject host = element.getAsJsonObject();
            if ("broadcastlv.chat.bilibili.com".equals(host.get("host").getAsString())) {
                return host;
            }
        }
        return hostList.get(0).getAsJsonObject();
    }

    private String buildSignedDanmuInfoUrl() throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("id", String.valueOf(roomId));
        params.put("type", "0");
        params.put("wts", String.valueOf(System.currentTimeMillis() / 1000));

        String mixinKey = getWbiMixinKey();
        String query = buildQuery(params, true);
        params.put("w_rid", md5Hex(query + mixinKey));
        return DANMU_INFO_URL + "?" + buildQuery(params, false);
    }

    private String getWbiMixinKey() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(NAV_URL))
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://www.bilibili.com/")
                .header("Cookie", buildConnectionCookieHeader())
                .GET()
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
        JsonObject data = json.getAsJsonObject("data");
        if (data == null || !data.has("wbi_img")) {
            throw new IOException("Failed to get WBI keys: " + response.body());
        }
        JsonObject wbiImg = data.getAsJsonObject("wbi_img");
        String imgKey = extractKeyFromUrl(wbiImg.get("img_url").getAsString());
        String subKey = extractKeyFromUrl(wbiImg.get("sub_url").getAsString());
        String rawKey = imgKey + subKey;
        StringBuilder mixinKey = new StringBuilder();
        for (int index : WBI_MIXIN_KEY_ENC_TAB) {
            if (index < rawKey.length()) {
                mixinKey.append(rawKey.charAt(index));
            }
        }
        return mixinKey.substring(0, Math.min(32, mixinKey.length()));
    }

    private String extractKeyFromUrl(String url) {
        int slash = url.lastIndexOf('/');
        int dot = url.lastIndexOf('.');
        return url.substring(slash + 1, dot);
    }

    private String buildQuery(Map<String, String> params, boolean filterValueChars) {
        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!query.isEmpty()) {
                query.append('&');
            }
            String value = filterValueChars ? entry.getValue().replaceAll("[!'()*]", "") : entry.getValue();
            query.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            query.append('=');
            query.append(URLEncoder.encode(value, StandardCharsets.UTF_8));
        }
        return query.toString();
    }

    private String md5Hex(String input) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("MD5");
        byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    private String buildCookieHeader() {
        String generatedCookie = buildAnonymousCookieHeader();
        String configuredCookie = getConfiguredCookie();
        return configuredCookie == null ? generatedCookie : configuredCookie + "; " + generatedCookie;
    }

    private String buildConnectionCookieHeader() {
        String configuredCookie = getConfiguredCookie();
        return configuredCookie == null ? buildAnonymousCookieHeader() : configuredCookie;
    }

    private String getConfiguredCookie() {
        String configuredCookie = authManager != null && authManager.getCookie().isPresent() ? authManager.getCookie().get() : userCookie;
        return configuredCookie == null || configuredCookie.isBlank() ? null : configuredCookie;
    }

    private long getAuthUid() {
        String configuredCookie = getConfiguredCookie();
        String uid = findCookieValue(configuredCookie, "DedeUserID");
        if (uid == null || uid.isBlank()) {
            return 0;
        }
        try {
            return Long.parseLong(uid);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String findCookieValue(String cookieHeader, String name) {
        if (cookieHeader == null) {
            return null;
        }
        for (String cookiePart : cookieHeader.split(";")) {
            String trimmed = cookiePart.trim();
            int equalsIndex = trimmed.indexOf('=');
            if (equalsIndex > 0 && name.equals(trimmed.substring(0, equalsIndex))) {
                return trimmed.substring(equalsIndex + 1);
            }
        }
        return null;
    }

    private String buildAnonymousCookieHeader() {
        return "buvid3=" + buvid3 + "; b_nut=" + bNut;
    }

    private String getCookieNamesForLog(String cookieHeader) {
        StringBuilder names = new StringBuilder();
        for (String cookiePart : cookieHeader.split(";")) {
            String trimmed = cookiePart.trim();
            int equalsIndex = trimmed.indexOf('=');
            if (equalsIndex > 0) {
                if (!names.isEmpty()) {
                    names.append(',');
                }
                names.append(trimmed, 0, equalsIndex);
            }
        }
        return names.toString();
    }

    private void sendAuthPacket(String token) {
        JsonObject auth = new JsonObject();
        auth.addProperty("uid", getAuthUid());
        auth.addProperty("roomid", roomId);
        auth.addProperty("protover", 2);
        auth.addProperty("platform", "web");
        auth.addProperty("clientver", "1.14.3");
        auth.addProperty("type", 2);
        auth.addProperty("key", token);
        auth.addProperty("buvid", buvid3);
        byte[] payload = auth.toString().getBytes(StandardCharsets.UTF_8);
        byte[] packet = buildPacket(payload, 16, 1, 7, 1);
        webSocket.sendBinary(ByteBuffer.wrap(packet), true);
    }

    private void startHeartbeat(long sessionId) {
        heartbeatThread = new Thread(() -> {
            byte[] heartbeatPacket = buildPacket(new byte[0], 16, 1, 2, 1);
            while (isSessionActive(sessionId) && webSocket != null) {
                try {
                    Thread.sleep(30000);
                    if (isSessionActive(sessionId) && webSocket != null) {
                        webSocket.sendBinary(ByteBuffer.wrap(heartbeatPacket), true);
                    }
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        heartbeatThread.setDaemon(true);
        heartbeatThread.start();
    }

    private byte[] buildPacket(byte[] payload, int headerLen, int ver, int op, int seq) {
        int totalLen = headerLen + payload.length;
        ByteBuffer buffer = ByteBuffer.allocate(totalLen);
        buffer.order(ByteOrder.BIG_ENDIAN);
        buffer.putInt(totalLen);
        buffer.putShort((short) headerLen);
        buffer.putShort((short) ver);
        buffer.putInt(op);
        buffer.putInt(seq);
        buffer.put(payload);
        return buffer.array();
    }

    private void handleBinaryMessage(ByteBuffer buffer) {
        byte[] data = new byte[buffer.remaining()];
        buffer.get(data);
        parsePackets(data);
    }

    private void parsePackets(byte[] data) {
        int offset = 0;
        while (offset < data.length) {
            if (offset + 16 > data.length) break;
            ByteBuffer header = ByteBuffer.wrap(data, offset, 16);
            header.order(ByteOrder.BIG_ENDIAN);
            int packetLen = header.getInt();
            int headerLen = header.getShort() & 0xFFFF;
            int ver = header.getShort() & 0xFFFF;
            int op = header.getInt();
            int seq = header.getInt();

            if (offset + packetLen > data.length) break;
            byte[] body = new byte[packetLen - headerLen];
            System.arraycopy(data, offset + headerLen, body, 0, body.length);
            offset += packetLen;

            if (op == 5) {
                if (ver == 2) {
                    try {
                        byte[] decompressed = decompressZlib(body);
                        parsePackets(decompressed);
                    } catch (IOException e) {
                        Mcdanmaku.LOGGER.error("Failed to decompress packet", e);
                    }
                } else if (ver == 0 || ver == 1) {
                    processMessage(body);
                } else {
                    unsupportedPacketCount++;
                    Mcdanmaku.LOGGER.warn("Unsupported message packet version: ver={}, bodyBytes={}", ver, body.length);
                }
            } else if (op == 8) {
                debugLog("Auth response received: {}", new String(body, StandardCharsets.UTF_8));
            } else if (op == 3) {
                heartbeatResponseCount++;
            }
            logStatsIfNeeded();
        }
    }

    private byte[] decompressZlib(byte[] data) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(data))) {
            byte[] buf = new byte[4096];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
        }
        return out.toByteArray();
    }

    private void processMessage(byte[] body) {
        if (body == null || body.length == 0) {
            return;
        }
        try {
            String text = new String(body, StandardCharsets.UTF_8);
            JsonObject msg = JsonParser.parseString(text).getAsJsonObject();
            String cmd = msg.get("cmd").getAsString();
            if (cmd.startsWith("DANMU_MSG")) {
                danmakuCount++;
                JsonArray info = msg.getAsJsonArray("info");
                if (info != null && info.size() > 2) {
                    String danmakuText = info.get(1).getAsString();
                    JsonArray userInfo = info.get(2).getAsJsonArray();
                    long uid = userInfo.size() > 0 ? userInfo.get(0).getAsLong() : 0;
                    String username = userInfo.size() > 1 ? userInfo.get(1).getAsString() : "Unknown";
                    debugLog("Danmaku parsed: uid={}, rawUsername={}, text={}", uid, username, danmakuText);
                    if (uid == 0) {
                        debugLog("Danmaku uid=0 raw info: {}", info);
                    }
                    DanmakuMessage dm = new DanmakuMessage(uid, username, danmakuText);
                    if (onDanmakuCallback != null) {
                        onDanmakuCallback.accept(dm);
                    }
                }
            } else {
                otherCommandCount++;
            }
        } catch (Exception e) {
            Mcdanmaku.LOGGER.error("Failed to process message", e);
        }
    }

    private void logStatsIfNeeded() {
        long now = System.currentTimeMillis();
        if (now - lastStatsLogTime >= 30000) {
            debugLog("Danmaku stats: danmaku={}, otherCommands={}, heartbeatResponses={}, unsupportedPackets={}", danmakuCount, otherCommandCount, heartbeatResponseCount, unsupportedPacketCount);
            lastStatsLogTime = now;
        }
    }

    private class WsListener implements java.net.http.WebSocket.Listener {
        private final long sessionId;

        private WsListener(long sessionId) {
            this.sessionId = sessionId;
        }

        @Override
        public void onOpen(java.net.http.WebSocket webSocket) {
            if (isSessionActive(sessionId)) {
                webSocket.request(1);
            } else {
                closeWebSocket(webSocket);
            }
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onBinary(java.net.http.WebSocket webSocket, ByteBuffer data, boolean last) {
            if (!isSessionActive(sessionId)) {
                return null;
            }
            byte[] fragment = new byte[data.remaining()];
            data.get(fragment);
            synchronized (binaryFragmentBuffer) {
                binaryFragmentBuffer.writeBytes(fragment);
                if (last) {
                    if (isSessionActive(sessionId)) {
                        handleBinaryMessage(ByteBuffer.wrap(binaryFragmentBuffer.toByteArray()));
                    }
                    binaryFragmentBuffer.reset();
                }
            }
            if (isSessionActive(sessionId)) {
                webSocket.request(1);
            }
            return null;
        }

        @Override
        public java.util.concurrent.CompletionStage<?> onClose(java.net.http.WebSocket webSocket, int statusCode, String reason) {
            Mcdanmaku.LOGGER.info("WebSocket closed: {} - {}", statusCode, reason);
            if (isSessionActive(sessionId)) {
                CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS).execute(() -> connect(sessionId));
            }
            return null;
        }

        @Override
        public void onError(java.net.http.WebSocket webSocket, Throwable error) {
            Mcdanmaku.LOGGER.error("WebSocket error", error);
            if (isSessionActive(sessionId)) {
                CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS).execute(() -> connect(sessionId));
            }
        }
    }

    public record DanmakuMessage(long uid, String username, String text) {
    }
}
