package neko.shulker.mcdanmaku.bilibili;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import neko.shulker.mcdanmaku.Mcdanmaku;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class BiliUserNameResolver {

    private static final String CARD_URL = "https://api.bilibili.com/x/web-interface/card?mid=%d";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private final BiliAuthManager authManager;
    private final HttpClient httpClient = HttpClient.newHttpClient();
    private final Map<Long, String> cache = new ConcurrentHashMap<>();

    public BiliUserNameResolver(BiliAuthManager authManager) {
        this.authManager = authManager;
    }

    public CompletableFuture<String> resolve(long uid, String fallbackName) {
        if (uid <= 0) {
            Mcdanmaku.LOGGER.info("Username resolve fallback: invalid uid={}, fallback={}", uid, fallbackName);
            return CompletableFuture.completedFuture(fallbackName);
        }
        if (authManager == null || !authManager.isLoggedIn()) {
            Mcdanmaku.LOGGER.info("Username resolve fallback: not logged in, uid={}, fallback={}", uid, fallbackName);
            return CompletableFuture.completedFuture(fallbackName);
        }
        String cachedName = cache.get(uid);
        if (cachedName != null) {
            Mcdanmaku.LOGGER.info("Username resolve cache hit: uid={}, name={}", uid, cachedName);
            return CompletableFuture.completedFuture(cachedName);
        }
        Optional<String> cookie = authManager.getCookie();
        if (cookie.isEmpty()) {
            Mcdanmaku.LOGGER.info("Username resolve fallback: no cookie, uid={}, fallback={}", uid, fallbackName);
            return CompletableFuture.completedFuture(fallbackName);
        }
        Mcdanmaku.LOGGER.info("Username resolve HTTP lookup: uid={}, fallback={}", uid, fallbackName);
        return CompletableFuture.supplyAsync(() -> fetchName(uid, fallbackName, cookie.get()));
    }

    private String fetchName(long uid, String fallbackName, String cookie) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(String.format(CARD_URL, uid)))
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://space.bilibili.com/" + uid)
                    .header("Cookie", cookie)
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
            if (json.get("code").getAsInt() == 0) {
                JsonObject card = json.getAsJsonObject("data").getAsJsonObject("card");
                String name = card.get("name").getAsString();
                if (!name.isBlank()) {
                    cache.put(uid, name);
                    Mcdanmaku.LOGGER.info("Username resolve success: uid={}, name={}, fallback={}", uid, name, fallbackName);
                    return name;
                }
            }
            Mcdanmaku.LOGGER.warn("Failed to resolve Bilibili username for uid {}: {}", uid, response.body());
        } catch (Exception e) {
            Mcdanmaku.LOGGER.warn("Failed to resolve Bilibili username for uid {}", uid, e);
        }
        return fallbackName;
    }
}
