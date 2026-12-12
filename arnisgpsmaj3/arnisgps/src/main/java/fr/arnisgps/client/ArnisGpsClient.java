package fr.arnisgps.client;

import com.mojang.blaze3d.platform.InputConstants;
import fr.arnisgps.geo.GeoMapper;
import fr.arnisgps.geo.GeoMath;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import org.lwjgl.glfw.GLFW;

public final class ArnisGpsClient {
    private static final String CAT = "key.categories.arnisgps";
    public static final KeyMapping OPEN_MAP = new KeyMapping("key.arnisgps.open_map",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, CAT);
    public static final KeyMapping TOGGLE_HUD = new KeyMapping("key.arnisgps.toggle_hud",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, CAT);
    public static final KeyMapping CYCLE_STYLE = new KeyMapping("key.arnisgps.cycle_style",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, CAT);
    public static final KeyMapping CYCLE_ROUTE = new KeyMapping("key.arnisgps.cycle_route",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CAT);
    public static final KeyMapping TOGGLE_ROTATE = new KeyMapping("key.arnisgps.toggle_rotate",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, CAT);
    public static final KeyMapping ZOOM_IN = new KeyMapping("key.arnisgps.zoom_in",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_KP_ADD, CAT);
    public static final KeyMapping ZOOM_OUT = new KeyMapping("key.arnisgps.zoom_out",
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_KP_SUBTRACT, CAT);

    public static volatile boolean hudVisible = true;
    public static volatile boolean rotateMap = true;
    public static volatile int hudZoom = 17;

    /** Destination choisie sur la grande carte (NaN = aucune). */
    private static volatile double destLat = Double.NaN, destLon = Double.NaN;
    /** Style choisi en jeu (touche B) ; null = valeur du fichier de config. */
    private static volatile MapStyle styleOverride;
    /** Mode d'itinéraire choisi en jeu (touche G) ; null = config. */
    private static volatile RouteMode routeOverride;

    private static GeoMapper mapper;
    private static boolean loadFailed;
    private static int tickCount;
    private static boolean hudInit;

    private ArnisGpsClient() {}

    public static void init(IEventBus modBus) {
        modBus.addListener(ArnisGpsClient::onKeys);
        modBus.addListener(ArnisGpsClient::onOverlays);
        MinecraftForge.EVENT_BUS.addListener(ArnisGpsClient::onTick);
        MinecraftForge.EVENT_BUS.addListener(ArnisGpsClient::onLogin);
        MinecraftForge.EVENT_BUS.addListener(ArnisGpsClient::onLogout);
    }

    /** Chargement paresseux (le config/monde sont prêts à ce stade). */
    public static GeoMapper mapper() {
        if (mapper == null && !loadFailed) {
            mapper = MetadataLoader.load(Minecraft.getInstance());
            loadFailed = mapper == null;
        }
        if (!hudInit) {
            hudInit = true;
            hudVisible = GpsConfig.HUD_ENABLED.get();
            rotateMap = GpsConfig.HUD_ROTATE.get();
            hudZoom = GpsConfig.HUD_ZOOM.get();
        }
        return mapper;
    }

    public static MapStyle style() {
        MapStyle s = styleOverride;
        return s != null ? s : GpsConfig.MAP_STYLE.get();
    }

    public static RouteMode routeMode() {
        RouteMode r = routeOverride;
        return r != null ? r : GpsConfig.ROUTE_MODE.get();
    }

    // ---- destination

    public static boolean hasDestination() { return !Double.isNaN(destLat); }
    public static double destLat() { return destLat; }
    public static double destLon() { return destLon; }
    public static void setDestination(double lat, double lon) {
        destLat = lat;
        destLon = lon;
        Minecraft mc = Minecraft.getInstance();
        GeoMapper m = mapper();
        if (mc.player != null && m != null) {
            RouteManager.INSTANCE.request(m.lat(mc.player.getZ()), m.lon(mc.player.getX()), lat, lon);
        }
    }

    public static void clearDestination() {
        destLat = Double.NaN;
        destLon = Double.NaN;
        RouteManager.INSTANCE.clear();
    }

    // ---- évènements

    private static void onKeys(RegisterKeyMappingsEvent e) {
        e.register(OPEN_MAP);
        e.register(TOGGLE_HUD);
        e.register(CYCLE_STYLE);
        e.register(CYCLE_ROUTE);
        e.register(TOGGLE_ROTATE);
        e.register(ZOOM_IN);
        e.register(ZOOM_OUT);
    }

    private static void onOverlays(RegisterGuiOverlaysEvent e) {
        e.registerAboveAll("minimap", GpsHud::render);
    }

    private static void onTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        while (OPEN_MAP.consumeClick()) {
            if (mc.player != null && mc.screen == null) mc.setScreen(new GpsScreen());
        }
        while (TOGGLE_HUD.consumeClick()) hudVisible = !hudVisible;
        while (TOGGLE_ROTATE.consumeClick()) rotateMap = !rotateMap;
        while (ZOOM_IN.consumeClick()) hudZoom = Mth.clamp(hudZoom + 1, 12, 19);
        while (ZOOM_OUT.consumeClick()) hudZoom = Mth.clamp(hudZoom - 1, 12, 19);
        while (CYCLE_STYLE.consumeClick()) cycleStyle(mc);
        while (CYCLE_ROUTE.consumeClick()) cycleRoute(mc);

        // itinéraire : progression / recalcul, puis arrivée à destination
        if (hasDestination() && mc.player != null) {
            GeoMapper m = mapper();
            if (m != null) {
                if (++tickCount % 5 == 0) {
                    RouteManager.INSTANCE.update(m.lat(mc.player.getZ()), m.lon(mc.player.getX()));
                }
                double d = GeoMath.haversine(m.lat(mc.player.getZ()), m.lon(mc.player.getX()), destLat, destLon);
                if (d < 6.0) {
                    clearDestination();
                    mc.player.displayClientMessage(Component.translatable("gui.arnisgps.arrived"), true);
                }
            }
        }
    }

    private static void cycleStyle(Minecraft mc) {
        MapStyle next = style().next();
        styleOverride = next;
        try {
            GpsConfig.MAP_STYLE.set(next); // mémorisé pour le prochain lancement
            GpsConfig.MAP_STYLE.save();
        } catch (Exception ignored) {
            // pas grave : le style reste actif pour cette session
        }
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.translatable("gui.arnisgps.style", next.label), true);
        }
    }

    private static void cycleRoute(Minecraft mc) {
        RouteMode cur = routeMode();
        RouteMode[] v = RouteMode.values();
        RouteMode next = v[(cur.ordinal() + 1) % v.length];
        routeOverride = next;
        try {
            GpsConfig.ROUTE_MODE.set(next);
            GpsConfig.ROUTE_MODE.save();
        } catch (Exception ignored) {
            // pas grave : actif pour cette session
        }
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.translatable("gui.arnisgps.route_mode", next.label), true);
            if (hasDestination()) setDestination(destLat, destLon); // recalcul avec le nouveau mode
        }
    }

    private static void onLogin(ClientPlayerNetworkEvent.LoggingIn e) {
        mapper = null;
        loadFailed = false;
    }

    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        mapper = null;
        clearDestination();
        TileManager.INSTANCE.clear();
    }
}
