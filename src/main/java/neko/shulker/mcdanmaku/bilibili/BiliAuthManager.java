package neko.shulker.mcdanmaku.bilibili;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import neko.shulker.mcdanmaku.Mcdanmaku;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public class BiliAuthManager {

    private static final String QR_GENERATE_URL = "https://passport.bilibili.com/x/passport-login/web/qrcode/generate";
    private static final String QR_POLL_URL = "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=%s";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final Path authFile;
    private volatile String cookie;
    private volatile HttpServer loginServer;

    public BiliAuthManager() {
        Path configDir = FabricLoader.getInstance().getConfigDir().resolve(Mcdanmaku.MOD_ID);
        this.authFile = configDir.resolve("bilibili-auth.properties");
        load();
    }

    public Optional<String> getCookie() {
        return Optional.ofNullable(cookie);
    }

    public boolean isLoggedIn() {
        return cookie != null && !cookie.isBlank();
    }

    public void logout() {
        cookie = null;
        try {
            Files.deleteIfExists(authFile);
        } catch (IOException e) {
            Mcdanmaku.LOGGER.warn("Failed to delete Bilibili auth file", e);
        }
    }

    public CompletableFuture<Void> login(Consumer<Component> messageConsumer) {
        return CompletableFuture.runAsync(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder()
                        .uri(URI.create(QR_GENERATE_URL))
                        .header("User-Agent", USER_AGENT)
                        .GET()
                        .build();
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
                if (json.get("code").getAsInt() != 0) {
                    messageConsumer.accept(Component.literal("Bilibili login QR generation failed: " + response.body()));
                    return;
                }
                JsonObject data = json.getAsJsonObject("data");
                String url = data.get("url").getAsString();
                String qrcodeKey = data.get("qrcode_key").getAsString();
                URI localLoginUri = startLoginServer(url);
                messageConsumer.accept(Component.literal("Click here to open the local Bilibili QR login page")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE)
                        .withStyle(style -> style.withClickEvent(new ClickEvent.OpenUrl(localLoginUri))));
                messageConsumer.accept(Component.literal("If clicking fails, open this URL manually: " + localLoginUri));

                long deadline = System.currentTimeMillis() + 180_000;
                while (System.currentTimeMillis() < deadline) {
                    Thread.sleep(3000);
                    HttpRequest pollRequest = HttpRequest.newBuilder()
                            .uri(URI.create(String.format(QR_POLL_URL, qrcodeKey)))
                            .header("User-Agent", USER_AGENT)
                            .GET()
                            .build();
                    HttpResponse<String> pollResponse = httpClient.send(pollRequest, HttpResponse.BodyHandlers.ofString());
                    JsonObject pollJson = JsonParser.parseString(pollResponse.body()).getAsJsonObject();
                    JsonObject pollData = pollJson.getAsJsonObject("data");
                    int code = pollData.get("code").getAsInt();
                    if (code == 0) {
                        String collectedCookie = collectCookies(pollResponse.headers().allValues("set-cookie"));
                        if (collectedCookie.isBlank()) {
                            messageConsumer.accept(Component.literal("Bilibili login succeeded but no cookie was returned."));
                            stopLoginServer();
                            return;
                        }
                        cookie = collectedCookie;
                        save();
                        messageConsumer.accept(Component.literal("Bilibili login succeeded."));
                        stopLoginServer();
                        return;
                    }
                    if (code == 86038) {
                        messageConsumer.accept(Component.literal("Bilibili login QR expired. Run /danmaku login again."));
                        stopLoginServer();
                        return;
                    }
                    if (code == 86090) {
                        messageConsumer.accept(Component.literal("QR scanned. Please confirm login on your phone."));
                    }
                }
                messageConsumer.accept(Component.literal("Bilibili login timed out. Run /danmaku login again."));
                stopLoginServer();
            } catch (Exception e) {
                stopLoginServer();
                Mcdanmaku.LOGGER.error("Bilibili login failed", e);
                messageConsumer.accept(Component.literal("Bilibili login failed: " + e.getMessage()));
            }
        });
    }

    private URI startLoginServer(String qrUrl) throws IOException {
        stopLoginServer();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String html = buildLoginHtml(qrUrl);
        server.createContext("/", exchange -> {
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        server.setExecutor(null);
        server.start();
        loginServer = server;
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    private String buildLoginHtml(String qrUrl) {
        String encodedQrUrl = URLEncoder.encode(qrUrl, StandardCharsets.UTF_8);
        return """
                <!DOCTYPE html>
                <html lang=\"en\">
                <head>
                    <meta charset=\"UTF-8\">
                    <title>Bilibili Login</title>
                    <style>
                        body { font-family: sans-serif; text-align: center; padding-top: 40px; background: #f6f7f8; }
                        .card { display: inline-block; background: white; padding: 24px 32px; border-radius: 12px; box-shadow: 0 4px 16px rgba(0,0,0,0.12); }
                        img { width: 280px; height: 280px; image-rendering: pixelated; }
                        p { color: #555; }
                    </style>
                </head>
                <body>
                    <div class=\"card\">
                        <h2>Bilibili Login</h2>
                        <p>Scan this QR code with the Bilibili mobile app.</p>
                        <img src=\"https://api.qrserver.com/v1/create-qr-code/?size=280x280&data=%s\" alt=\"Bilibili login QR code\">
                        <p>Keep Minecraft running while confirming login on your phone.</p>
                    </div>
                </body>
                </html>
                """.formatted(encodedQrUrl);
    }

    private void stopLoginServer() {
        HttpServer server = loginServer;
        if (server != null) {
            server.stop(0);
            loginServer = null;
        }
    }

    private String collectCookies(List<String> setCookies) {
        StringBuilder builder = new StringBuilder();
        for (String setCookie : setCookies) {
            String cookiePart = setCookie.split(";", 2)[0];
            if (!cookiePart.isBlank()) {
                if (!builder.isEmpty()) {
                    builder.append("; ");
                }
                builder.append(cookiePart);
            }
        }
        return builder.toString();
    }

    private void load() {
        if (!Files.exists(authFile)) {
            return;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(authFile)) {
            properties.load(reader);
            String value = properties.getProperty("cookie");
            cookie = value == null || value.isBlank() ? null : value;
        } catch (IOException e) {
            Mcdanmaku.LOGGER.warn("Failed to load Bilibili auth file", e);
        }
    }

    private void save() throws IOException {
        Files.createDirectories(authFile.getParent());
        Properties properties = new Properties();
        properties.setProperty("cookie", cookie);
        try (Writer writer = Files.newBufferedWriter(authFile)) {
            properties.store(writer, "MCDanmaku Bilibili auth");
        }
    }
}
