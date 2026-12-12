package fr.arnisgps.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import fr.arnisgps.ArnisGpsMod;
import fr.arnisgps.geo.GeoMapper;
import fr.arnisgps.geo.Mercator;
import fr.arnisgps.geo.PreloadPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;

/**
 * Tuiles de carte, pensées pour s'afficher vite :
 * - 6 threads : lecture disque / téléchargement HTTP/2 / décodage PNG, jamais sur le thread de rendu ;
 * - file prioritaire : les tuiles les plus proches du centre de la vue passent en premier ;
 * - les demandes qui ne sont plus visibles (le joueur a bougé) sont abandonnées ;
 * - cache disque 14 jours (2e lancement quasi instantané) ;
 * - le thread de rendu ne fait que l'envoi GPU, avec un budget de temps par image.
 */
public final class TileManager {
    public static final TileManager INSTANCE = new TileManager();
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final long DISK_TTL_MS = 14L * 24 * 3600 * 1000;
    private static final long RETRY_MS = 20_000;
    private static final long STALE_MS = 2_000;
    private static final int WORKERS = 6;
    private static final int MAX_PENDING = 96;
    private static final int MAX_UPLOADS = 8;
    private static final long UPLOAD_BUDGET_NS = 3_000_000L;
    private static final long PRELOAD_MIN_INTERVAL_MS = 10_000;

    public record Key(int style, int z, int x, int y) {}
    public record Tile(ResourceLocation id, int size, long loadedAt) {}
    private record Job(Key key, double prio, String template) implements Comparable<Job> {
        @Override public int compareTo(Job o) { return Double.compare(prio, o.prio); }
    }
    private record Decoded(Key key, NativeImage image) {}

    // thread de rendu uniquement
    private final LinkedHashMap<Key, Tile> textures = new LinkedHashMap<>(256, 0.75f, true);
    private volatile int styleId;
    private volatile String template = "";
    private MapStyle lastStyle;
    private String lastCustom;
    private boolean lastRetina;
    private double focusX, focusY;

    // partagé avec les threads de travail
    private final PriorityBlockingQueue<Job> queue = new PriorityBlockingQueue<>();
    private final ConcurrentLinkedQueue<Decoded> ready = new ConcurrentLinkedQueue<>();
    private final Set<Key> pending = ConcurrentHashMap.newKeySet();
    private final Map<Key, Long> lastWanted = new ConcurrentHashMap<>();
    private final Map<Key, Long> failed = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private TileManager() {
        for (int i = 0; i < WORKERS; i++) {
            Thread t = new Thread(this::workerLoop, "arnisgps-tiles-" + i);
            t.setDaemon(true);
            t.start();
        }
    }

    // ------------------------------------------------------------------ thread de rendu

    /** Centre de la vue en coordonnées de tuiles (au zoom courant) : sert à ordonner les demandes. */
    public void setFocus(double tileX, double tileY) { focusX = tileX; focusY = tileY; }

    /** Tuile prête (et la marque utilisée), sinon déclenche son chargement et retourne null. */
    public Tile get(int z, int x, int y) {
        Key k = new Key(styleId, z, x, y);
        Tile t = textures.get(k);
        if (t != null) return t;
        request(k, 0.0);
        return null;
    }

    /** Précharge une tuile hors écran (priorité basse). */
    public void prefetch(int z, int x, int y) {
        Key k = new Key(styleId, z, x, y);
        if (textures.containsKey(k)) return;
        request(k, 6.0);
    }

    /** Tuile déjà en mémoire, sans rien demander (sert au repli sur un zoom inférieur). */
    public Tile peek(int z, int x, int y) {
        return textures.get(new Key(styleId, z, x, y));
    }

    private void request(Key k, double extra) {
        long now = System.currentTimeMillis();
        if (pending.contains(k)) { lastWanted.put(k, now); return; }
        if (pending.size() >= MAX_PENDING) return;
        Long f = failed.get(k);
        if (f != null) {
            if (now - f < RETRY_MS) return;
            failed.remove(k);
        }
        if (!pending.add(k)) return;
        lastWanted.put(k, now);
        double dx = k.x() + 0.5 - focusX, dy = k.y() + 0.5 - focusY;
        queue.add(new Job(k, dx * dx + dy * dy + extra, template));
    }

    /** Relit le style courant ; s'il a changé, vide les textures de l'ancien style. */
    private void refreshStyle() {
        String custom = GpsConfig.CUSTOM_TILE_URL.get();
        MapStyle style = ArnisGpsClient.style();
        boolean retina = GpsConfig.RETINA.get();
        if (style == lastStyle && retina == lastRetina && Objects.equals(custom, lastCustom)) return;
        lastStyle = style;
        lastRetina = retina;
        lastCustom = custom;
        String tpl = (custom != null && !custom.isBlank()) ? custom.trim() : style.url;
        tpl = tpl.replace("{r}", retina ? "@2x" : "").replace("{s}", "a");
        int sid = tpl.hashCode();
        if (sid != styleId) {
            styleId = sid;
            template = tpl;
            trim(0);
        }
    }

    /** Thread de rendu : envoi GPU des tuiles déjà décodées, dans un budget de temps. */
    public void processReady() {
        refreshStyle();
        TextureManager tm = Minecraft.getInstance().getTextureManager();
        long start = System.nanoTime();
        int n = 0;
        Decoded d;
        while (n < MAX_UPLOADS && (n == 0 || System.nanoTime() - start < UPLOAD_BUDGET_NS)
                && (d = ready.poll()) != null) {
            Key k = d.key();
            if (k.style() != styleId) { d.image().close(); continue; } // style changé entre-temps
            try {
                int size = d.image().getWidth();
                DynamicTexture tex = new DynamicTexture(d.image()); // la texture possède l'image
                tex.setFilter(true, false);                          // lissage (rotation de la carte)
                GlStateManager._texParameter(3553, 10242, 33071);    // GL_TEXTURE_WRAP_S = CLAMP_TO_EDGE
                GlStateManager._texParameter(3553, 10243, 33071);    // GL_TEXTURE_WRAP_T = CLAMP_TO_EDGE
                ResourceLocation id = new ResourceLocation(ArnisGpsMod.MODID,
                        "tile/" + Integer.toHexString(k.style()) + "/" + k.z() + "/" + k.x() + "/" + k.y());
                tm.register(id, tex);
                textures.put(k, new Tile(id, size, System.currentTimeMillis()));
                n++;
            } catch (Exception e) {
                failed.put(k, System.currentTimeMillis());
            }
        }
        trim(GpsConfig.MAX_TILES.get());
    }

    /** Libère les plus anciennes tuiles au-delà de max. */
    public void trim(int max) {
        if (textures.size() <= max) return;
        TextureManager tm = Minecraft.getInstance().getTextureManager();
        Iterator<Map.Entry<Key, Tile>> it = textures.entrySet().iterator();
        while (textures.size() > max && it.hasNext()) {
            Map.Entry<Key, Tile> e = it.next();
            tm.release(e.getValue().id());
            it.remove();
        }
    }

    public void clear() {
        preloadGen++;
        preloadQueue.clear();
        preloadStyle = 0;
        preloadAnchor = null;
        lastPreload = 0;
        preloadTotal = 0;
        preloadDone = 0;
        trim(0);
        queue.clear();
        pending.clear();
        lastWanted.clear();
        Decoded d;
        while ((d = ready.poll()) != null) d.image().close();
    }

    // ------------------------------------------------------------------ threads de travail

    private void workerLoop() {
        while (true) {
            Job j;
            try {
                j = queue.take();
            } catch (InterruptedException e) {
                return;
            }
            Key k = j.key();
            try {
                Long w = lastWanted.get(k);
                if (w == null || System.currentTimeMillis() - w > STALE_MS) continue; // plus visible : on abandonne
                process(j);
            } catch (Throwable t) {
                failed.put(k, System.currentTimeMillis());
            } finally {
                pending.remove(k);
                lastWanted.remove(k);
            }
        }
    }

    private void process(Job j) throws Exception {
        Key k = j.key();
        String tpl = j.template();
        Path file = cacheDir(k.style()).resolve(k.z() + "/" + k.x() + "/" + k.y() + ".png");
        byte[] data = null;
        boolean fromDisk = false;
        boolean fresh = Files.isRegularFile(file)
                && System.currentTimeMillis() - Files.getLastModifiedTime(file).toMillis() < DISK_TTL_MS;
        if (fresh) {
            data = Files.readAllBytes(file);
            fromDisk = true;
        } else {
            data = download(tpl, k);
            if (data == null && Files.isRegularFile(file)) { // cache périmé > rien
                data = Files.readAllBytes(file);
                fromDisk = true;
            }
        }
        if (data == null) {
            failed.put(k, System.currentTimeMillis());
            return;
        }
        NativeImage img;
        try {
            img = NativeImage.read(new ByteArrayInputStream(data)); // décodage hors thread de rendu
        } catch (Exception e) {
            if (fromDisk) Files.deleteIfExists(file);              // fichier corrompu
            failed.put(k, System.currentTimeMillis());
            return;
        }
        if (img.getWidth() != img.getHeight() || img.getWidth() > 1024) {
            img.close();
            failed.put(k, System.currentTimeMillis());
            return;
        }
        if (!fromDisk) writeCache(file, data); // seulement une fois le PNG validé
        ready.add(new Decoded(k, img));
    }

    /** Télécharge une tuile (HTTP 200 uniquement) ; null si indisponible. */
    private byte[] download(String tpl, Key k) {
        if (!(tpl.startsWith("http://") || tpl.startsWith("https://"))) return null;
        try {
            String u = tpl.replace("{z}", Integer.toString(k.z()))
                    .replace("{x}", Integer.toString(k.x()))
                    .replace("{y}", Integer.toString(k.y()));
            HttpRequest req = HttpRequest.newBuilder(URI.create(u))
                    .header("User-Agent", "ArnisGPS-ForgeMod/1.2 (client-side Minecraft mod)")
                    .timeout(Duration.ofSeconds(10))
                    .GET().build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() == 200 && resp.body().length > 0) return resp.body();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOGGER.debug("[{}] tuile {} indisponible: {}", ArnisGpsMod.MODID, k, e.toString());
        }
        return null;
    }

    // ------------------------------------------------------------------ préchargement de toute la zone

    private final ConcurrentLinkedQueue<Key> preloadQueue = new ConcurrentLinkedQueue<>();
    private volatile int preloadGen;
    private volatile int preloadStyle;
    private PreloadPlan.Window preloadAnchor; // thread de rendu uniquement
    private long lastPreload;
    private volatile int preloadTotal, preloadDone;

    /** Progression 0..1 du préchargement, ou -1 s'il n'y en a pas en cours. */
    public float preloadProgress() {
        int t = preloadTotal;
        if (t <= 0 || preloadDone >= t) return -1f;
        return preloadDone / (float) t;
    }

    /**
     * Télécharge sur le disque (sans toucher au GPU) les tuiles autour du joueur, zoom 17 d'abord puis 16, 18, 19
     * (jusqu'à preloadMaxZoom), dans la limite de preloadMaxTiles. 2 threads discrets. La fenêtre est recalculée
     * quand le joueur s'en approche du bord ou change de style ; les tuiles déjà en cache ne sont pas retéléchargées.
     */
    public void ensurePreload(GeoMapper m, double playerLat, double playerLon) {
        int sid = styleId;
        if (sid == 0 || !GpsConfig.PRELOAD_ENABLED.get()) return;
        PreloadPlan.Window a = preloadAnchor;
        if (preloadStyle == sid && a != null && stillCovered(a, m, playerLat, playerLon)) return;
        long now = System.currentTimeMillis();
        if (preloadStyle == sid && now - lastPreload < PRELOAD_MIN_INTERVAL_MS) return;
        preloadStyle = sid;
        lastPreload = now;
        final String tpl = template;
        final int gen = ++preloadGen;
        preloadQueue.clear();
        preloadDone = 0;
        preloadTotal = 0;
        preloadAnchor = null;
        if (tpl.contains("tile.openstreetmap.org")) return; // les serveurs OSM interdisent le téléchargement en masse

        int maxZ = GpsConfig.PRELOAD_MAX_ZOOM.get();
        long left = GpsConfig.PRELOAD_MAX_TILES.get();
        int[] order = {17, 16, 18, 19};
        int levels = 0;
        for (int z : order) if (z <= maxZ) levels++;
        java.util.List<Key> all = new java.util.ArrayList<>();
        for (int z : order) {
            if (z > maxZ) continue;
            PreloadPlan.Window w = PreloadPlan.around(m, playerLat, playerLon, z, left / levels--);
            if (w == null) continue;
            left -= w.count();
            if (preloadAnchor == null) preloadAnchor = w; // niveau principal (17, ou 16)
            double px = Mercator.lonToPx(playerLon, z) / 256.0;
            double py = Mercator.latToPx(playerLat, z) / 256.0;
            java.util.List<Key> level = new java.util.ArrayList<>();
            for (int y = w.y0(); y <= w.y1(); y++) for (int x = w.x0(); x <= w.x1(); x++) level.add(new Key(sid, z, x, y));
            level.sort(java.util.Comparator.comparingDouble(k -> {
                double dx = k.x() + 0.5 - px, dy = k.y() + 0.5 - py;
                return dx * dx + dy * dy;
            }));
            all.addAll(level);
        }
        if (all.isEmpty()) return;
        preloadQueue.addAll(all);
        preloadTotal = all.size();
        LOGGER.info("[{}] préchargement de {} tuiles autour du joueur", ArnisGpsMod.MODID, all.size());

        for (int i = 0; i < 2; i++) {
            Thread t = new Thread(() -> preloadLoop(gen, tpl), "arnisgps-preload-" + i);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
        }
    }

    /** Vrai tant que le joueur reste dans la moitié centrale de la fenêtre (les bords de la carte ne comptent pas). */
    private static boolean stillCovered(PreloadPlan.Window a, GeoMapper m, double lat, double lon) {
        double lo = Math.max(m.minLon, Math.min(m.maxLon, lon)), la = Math.max(m.minLat, Math.min(m.maxLat, lat));
        int x = PreloadPlan.tileX(lo, a.z()), y = PreloadPlan.tileY(la, a.z());
        int mx = (a.x1() - a.x0() + 1) / 4, my = (a.y1() - a.y0() + 1) / 4;
        boolean west = a.x0() <= PreloadPlan.tileX(m.minLon, a.z()), east = a.x1() >= PreloadPlan.tileX(m.maxLon, a.z());
        boolean north = a.y0() <= PreloadPlan.tileY(m.maxLat, a.z()), south = a.y1() >= PreloadPlan.tileY(m.minLat, a.z());
        return (west || x >= a.x0() + mx) && (east || x <= a.x1() - mx)
                && (north || y >= a.y0() + my) && (south || y <= a.y1() - my);
    }

    private void preloadLoop(int gen, String tpl) {
        Key k;
        int errors = 0;
        while (gen == preloadGen && (k = preloadQueue.poll()) != null) {
            try {
                Path file = cacheDir(k.style()).resolve(k.z() + "/" + k.x() + "/" + k.y() + ".png");
                boolean fresh = Files.isRegularFile(file)
                        && System.currentTimeMillis() - Files.getLastModifiedTime(file).toMillis() < DISK_TTL_MS;
                if (!fresh) {
                    byte[] data = download(tpl, k);
                    if (data != null && data.length > 8 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
                        writeCache(file, data);
                        errors = 0;
                    } else if (++errors >= 25) { // réseau/service HS : on arrête, pas la peine d'insister
                        LOGGER.warn("[{}] préchargement interrompu (trop d'erreurs)", ArnisGpsMod.MODID);
                        preloadQueue.clear();
                        preloadDone = preloadTotal;
                        return;
                    }
                    Thread.sleep(35); // poli avec le serveur
                }
            } catch (InterruptedException ie) {
                return;
            } catch (Exception ignored) {
                // tuile suivante
            }
            if (gen == preloadGen) preloadDone++;
        }
    }

    private static void writeCache(Path file, byte[] data) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + "." + Thread.currentThread().getId() + ".tmp");
            Files.write(tmp, data);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) {
            // cache disque best-effort
        }
    }

    private static Path cacheDir(int style) {
        return FMLPaths.GAMEDIR.get().resolve("arnisgps_cache").resolve(Integer.toHexString(style));
    }
}
