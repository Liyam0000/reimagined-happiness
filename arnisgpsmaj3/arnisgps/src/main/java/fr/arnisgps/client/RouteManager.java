package fr.arnisgps.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import fr.arnisgps.ArnisGpsMod;
import fr.arnisgps.geo.RouteData;
import net.minecraft.client.gui.GuiGraphics;
import org.slf4j.Logger;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Itinéraire sur les rues : calcul asynchrone via un service OSRM (jamais sur le thread de rendu),
 * suivi de progression (distance restante), recalcul si on s'écarte, et tracé sur la carte.
 */
public final class RouteManager {
    public static final RouteManager INSTANCE = new RouteManager();
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long REROUTE_MIN_MS = 8_000;
    private static final double REROUTE_DIST_M = 45.0;

    public enum Status { IDLE, LOADING, READY, FAILED }

    private volatile Status status = Status.IDLE;
    private volatile RouteData route;
    private volatile double remaining, offRoute, along;
    private volatile int passedIdx;
    private volatile int reqId;
    private volatile long lastRequestMs;
    private volatile double toLat, toLon;

    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "arnisgps-route");
        t.setDaemon(true);
        return t;
    });
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private RouteManager() {}

    public Status status() { return status; }
    public boolean ready() { return status == Status.READY && route != null; }
    public double remainingMeters() { return remaining; }

    /** Temps restant estimé (s), proportionnel à la distance restante. */
    public double remainingSeconds() {
        RouteData r = route;
        return (r == null || r.total <= 0) ? 0 : r.duration * remaining / r.total;
    }

    /** Prochaine manoeuvre, ou null. */
    public RouteData.Step nextStep() {
        RouteData r = route;
        return (r == null || status != Status.READY) ? null : r.nextStep(along);
    }

    public double distanceTo(RouteData.Step s) { return Math.max(0, s.along() - along); }

    public void clear() {
        reqId++;
        route = null;
        status = Status.IDLE;
    }

    /** Lance (ou relance) le calcul de l'itinéraire. Appelable depuis le thread client. */
    public void request(double fromLat, double fromLon, double toLat, double toLon) {
        this.toLat = toLat;
        this.toLon = toLon;
        final int id = ++reqId;
        lastRequestMs = System.currentTimeMillis();
        if (route == null) status = Status.LOADING; // en recalcul, on garde l'ancien tracé affiché
        exec.execute(() -> {
            try {
                RouteData r = fetch(fromLat, fromLon, toLat, toLon);
                if (id != reqId) return;
                route = r;
                remaining = r.total;
                along = 0;
                passedIdx = 0;
                offRoute = 0;
                status = Status.READY;
            } catch (Exception e) {
                LOGGER.warn("[{}] itinéraire indisponible: {}", ArnisGpsMod.MODID, e.toString());
                if (id == reqId) status = route != null ? Status.READY : Status.FAILED;
            }
        });
    }

    private RouteData fetch(double fLat, double fLon, double tLat, double tLon) throws Exception {
        String custom = GpsConfig.CUSTOM_ROUTE_URL.get();
        String tpl = (custom != null && !custom.isBlank()) ? custom.trim() : ArnisGpsClient.routeMode().url;
        String url = tpl
                .replace("{lon1}", String.format(Locale.ROOT, "%.6f", fLon))
                .replace("{lat1}", String.format(Locale.ROOT, "%.6f", fLat))
                .replace("{lon2}", String.format(Locale.ROOT, "%.6f", tLon))
                .replace("{lat2}", String.format(Locale.ROOT, "%.6f", tLat));
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "ArnisGPS-ForgeMod/1.2 (client-side Minecraft mod)")
                .timeout(Duration.ofSeconds(12))
                .GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) throw new IllegalStateException("HTTP " + resp.statusCode());
        JsonObject o = JsonParser.parseString(resp.body()).getAsJsonObject();
        if (!"Ok".equals(o.get("code").getAsString())) throw new IllegalStateException("code " + o.get("code"));
        JsonObject route0 = o.getAsJsonArray("routes").get(0).getAsJsonObject();
        double duration = route0.has("duration") ? route0.get("duration").getAsDouble() : 0;
        JsonArray c = route0.getAsJsonObject("geometry").getAsJsonArray("coordinates");
        int n = c.size();
        if (n < 2) throw new IllegalStateException("itinéraire vide");
        double[] lat = new double[n], lon = new double[n];
        for (int i = 0; i < n; i++) {
            JsonArray p = c.get(i).getAsJsonArray();
            lon[i] = p.get(0).getAsDouble();
            lat[i] = p.get(1).getAsDouble();
        }
        RouteData data = new RouteData(lat, lon, duration);
        try {
            if (route0.has("legs")) {
                for (var legEl : route0.getAsJsonArray("legs")) {
                    JsonObject leg = legEl.getAsJsonObject();
                    if (!leg.has("steps")) continue;
                    for (var stEl : leg.getAsJsonArray("steps")) {
                        JsonObject st = stEl.getAsJsonObject();
                        JsonObject mv = st.getAsJsonObject("maneuver");
                        JsonArray loc = mv.getAsJsonArray("location");
                        data.addStep(mv.get("type").getAsString(),
                                mv.has("modifier") ? mv.get("modifier").getAsString() : null,
                                st.has("name") ? st.get("name").getAsString() : "",
                                loc.get(1).getAsDouble(), loc.get(0).getAsDouble());
                    }
                }
            }
        } catch (Exception e) {
            data.steps.clear(); // pas de manoeuvres : le tracé et la distance restent utilisables
        }
        return data;
    }

    /** Thread client (toutes les quelques ticks) : distance restante, et recalcul si on s'est écarté. */
    public void update(double pLat, double pLon) {
        RouteData r = route;
        if (r == null || status != Status.READY) return;
        double[] pr = r.progress(pLat, pLon);
        offRoute = pr[0];
        along = pr[1];
        passedIdx = (int) pr[2];
        remaining = Math.max(0, r.total - pr[1]);
        if (offRoute > REROUTE_DIST_M && System.currentTimeMillis() - lastRequestMs > REROUTE_MIN_MS) {
            request(pLat, pLon, toLat, toLon);
        }
    }

    // ------------------------------------------------------------------ rendu

    /**
     * Trace l'itinéraire. À appeler DANS la pose "pixels physiques centrés sur la vue" de MapView
     * (donc tourne avec la carte). halfExtent = rayon visible en pixels physiques.
     */
    public void draw(GuiGraphics gg, int zoom, double cx, double cy, double halfExtent, double g) {
        RouteData r = route;
        if (r == null || status != Status.READY || r.size() < 2) return;
        r.ensureProjected(zoom);
        float k = (float) g;
        double lim = halfExtent + 10 * k;
        GpsDraw.Batch b = GpsDraw.begin(gg);
        pass(b, r, cx, cy, lim, 3.9f * k, 0xFF0B1B3A, k);
        pass(b, r, cx, cy, lim, 2.5f * k, 0xFF4F9BFF, k);
        b.end();
    }

    private void pass(GpsDraw.Batch b, RouteData r, double cx, double cy, double lim,
                             float halfW, int color, float k) {
        int n = r.size();
        int i0 = Math.min(Math.max(0, passedIdx), n - 2);
        double px = r.wx[i0] - cx, py = r.wy[i0] - cy;
        for (int i = i0 + 1; i < n; i++) {
            double x = r.wx[i] - cx, y = r.wy[i] - cy;
            if (i < n - 1 && (x - px) * (x - px) + (y - py) * (y - py) < 9.0 * k * k) continue; // points trop proches : inutiles
            boolean out = Math.max(px, x) < -lim || Math.min(px, x) > lim
                    || Math.max(py, y) < -lim || Math.min(py, y) > lim;
            if (!out) {
                b.line((float) px, (float) py, (float) x, (float) y, halfW, color);
                b.disc((float) x, (float) y, halfW, color); // jointure arrondie
            }
            px = x;
            py = y;
        }
    }
}
