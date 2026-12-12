package fr.arnisgps.client;

import net.minecraftforge.common.ForgeConfigSpec;

public final class GpsConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.EnumValue<MapStyle> MAP_STYLE;
    public static final ForgeConfigSpec.ConfigValue<String> CUSTOM_TILE_URL;
    public static final ForgeConfigSpec.EnumValue<RouteMode> ROUTE_MODE;
    public static final ForgeConfigSpec.ConfigValue<String> CUSTOM_ROUTE_URL;
    public static final ForgeConfigSpec.BooleanValue RETINA;
    public static final ForgeConfigSpec.BooleanValue HUD_ENABLED;
    public static final ForgeConfigSpec.BooleanValue HUD_ROTATE;
    public static final ForgeConfigSpec.IntValue HUD_SIZE;
    public static final ForgeConfigSpec.IntValue HUD_ZOOM;
    public static final ForgeConfigSpec.IntValue MAX_TILES;
    public static final ForgeConfigSpec.BooleanValue PRELOAD_ENABLED;
    public static final ForgeConfigSpec.IntValue PRELOAD_MAX_ZOOM;
    public static final ForgeConfigSpec.IntValue PRELOAD_MAX_TILES;
    public static final ForgeConfigSpec.DoubleValue OFFSET_X;
    public static final ForgeConfigSpec.DoubleValue OFFSET_Z;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        MAP_STYLE = b.comment("Style de la carte : DARK (GPS nuit), VOYAGER, LIGHT, OSM. Touche B pour changer en jeu.")
                .defineEnum("mapStyle", MapStyle.DARK);
        CUSTOM_TILE_URL = b.comment("URL de tuiles personnalisée ({z}/{x}/{y}, optionnel {r} et {s}). Vide = utiliser mapStyle. Respectez la politique d'usage du serveur choisi.")
                .define("customTileUrl", "");
        ROUTE_MODE = b.comment("Type d'itinéraire : FOOT (à pied), BIKE (vélo), CAR (voiture). Service OSRM public de FOSSGIS : connexion internet requise.")
                .defineEnum("routeMode", RouteMode.FOOT);
        CUSTOM_ROUTE_URL = b.comment("URL OSRM personnalisée avec {lon1},{lat1};{lon2},{lat2} et ?overview=full&geometries=geojson. Vide = utiliser routeMode.")
                .define("customRouteUrl", "");
        RETINA = b.comment("Tuiles haute définition (@2x) quand le style les supporte : plus net, mais 4x plus de mémoire GPU et de téléchargement.")
                .define("retinaTiles", false);
        HUD_ENABLED = b.comment("Afficher la mini-carte au démarrage (touche N pour basculer)")
                .define("hudEnabled", true);
        HUD_ROTATE = b.comment("Mini-carte qui tourne avec le joueur (le haut = là où vous regardez), comme un GPS. Touche V pour basculer.")
                .define("hudRotate", true);
        HUD_SIZE = b.comment("Taille de la mini-carte (pixels GUI)").defineInRange("hudSize", 140, 80, 256);
        HUD_ZOOM = b.comment("Zoom de la mini-carte (17 ~ quartier, 19 ~ rue). Pavé num. +/- en jeu.")
                .defineInRange("hudZoom", 17, 12, 19);
        MAX_TILES = b.comment("Nombre max de tuiles gardées en mémoire GPU (256x256x4 octets chacune, x4 en retina)")
                .defineInRange("maxTiles", 128, 48, 1024);
        PRELOAD_ENABLED = b.comment("Précharger sur le disque les tuiles autour du joueur en arrière-plan")
                .define("preloadEnabled", true);
        PRELOAD_MAX_ZOOM = b.comment("Zoom max du préchargement (16 à ce zoom). 18 = bon compromis ; 19 = très détaillé mais beaucoup de tuiles")
                .defineInRange("preloadMaxZoom", 18, 16, 19);
        PRELOAD_MAX_TILES = b.comment("Plafond de tuiles préchargées (réparti entre les zooms, fenêtre autour du joueur)")
                .defineInRange("preloadMaxTiles", 3000, 100, 20000);
        OFFSET_X = b.comment("Décalage X (blocs) si votre map Arnis a été déplacée").defineInRange("offsetX", 0.0, -1.0e7, 1.0e7);
        OFFSET_Z = b.comment("Décalage Z (blocs) si votre map Arnis a été déplacée").defineInRange("offsetZ", 0.0, -1.0e7, 1.0e7);
        SPEC = b.build();
    }

    private GpsConfig() {}
}
