package fr.arnisgps.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import fr.arnisgps.ArnisGpsMod;
import fr.arnisgps.geo.GeoMapper;
import org.slf4j.Logger;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Recherche d'adresse / de lieu (Nominatim), limitée à la zone de la carte Arnis. Déclenchée par l'utilisateur uniquement. */
public final class GeoSearch {
    public static final GeoSearch INSTANCE = new GeoSearch();
    private static final Logger LOGGER = LogUtils.getLogger();

    public record Result(String name, double lat, double lon) {}

    private volatile Result result;
    private volatile boolean failed;
    private volatile boolean busy;
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "arnisgps-search");
        t.setDaemon(true);
        return t;
    });
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private GeoSearch() {}

    public boolean busy() { return busy; }

    /** Résultat prêt (consommé une seule fois), ou null. */
    public Result takeResult() { Result r = result; result = null; return r; }

    /** True une fois si la dernière recherche n'a rien donné. */
    public boolean takeFailed() { boolean f = failed; failed = false; return f; }

    public void search(String query, GeoMapper m) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty() || busy) return;
        busy = true;
        failed = false;
        exec.execute(() -> {
            try {
                String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&bounded=1"
                        + "&viewbox=" + String.format(Locale.ROOT, "%.6f,%.6f,%.6f,%.6f", m.minLon, m.maxLat, m.maxLon, m.minLat)
                        + "&q=" + URLEncoder.encode(q, StandardCharsets.UTF_8);
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .header("User-Agent", "ArnisGPS-ForgeMod/1.2 (client-side Minecraft mod)")
                        .timeout(Duration.ofSeconds(10)).GET().build();
                HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) throw new IllegalStateException("HTTP " + resp.statusCode());
                JsonArray a = JsonParser.parseString(resp.body()).getAsJsonArray();
                if (a.size() == 0) {
                    failed = true;
                } else {
                    JsonObject o = a.get(0).getAsJsonObject();
                    String name = o.has("display_name") ? o.get("display_name").getAsString() : q;
                    int comma = name.indexOf(',');
                    if (comma > 0 && name.length() > 60) name = name.substring(0, comma);
                    result = new Result(name, Double.parseDouble(o.get("lat").getAsString()),
                            Double.parseDouble(o.get("lon").getAsString()));
                }
            } catch (Exception e) {
                LOGGER.warn("[{}] recherche impossible: {}", ArnisGpsMod.MODID, e.toString());
                failed = true;
            } finally {
                busy = false;
            }
        });
    }
}
