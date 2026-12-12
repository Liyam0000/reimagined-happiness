package fr.arnisgps.geo;

/**
 * Choisit les tuiles à précharger : une fenêtre autour du joueur, limitée à la zone de la carte.
 * La zone entière peut représenter des centaines de milliers de tuiles : on ne la télécharge pas d'un bloc,
 * la fenêtre suit le joueur. Pur Java, testable sans Minecraft.
 */
public final class PreloadPlan {
    private PreloadPlan() {}

    /** Rectangle de tuiles [x0,x1] x [y0,y1] au zoom z (bornes incluses). */
    public record Window(int z, int x0, int y0, int x1, int y1) {
        public long count() { return (long) (x1 - x0 + 1) * (y1 - y0 + 1); }
    }

    /**
     * Fenêtre d'au plus {@code budget} tuiles, centrée sur le joueur autant que possible et incluse dans la zone.
     * Renvoie null si le budget est nul.
     */
    public static Window around(GeoMapper m, double lat, double lon, int z, long budget) {
        if (budget < 1) return null;
        int zx0 = tileX(m.minLon, z), zx1 = tileX(m.maxLon, z);
        int zy0 = tileY(m.maxLat, z), zy1 = tileY(m.minLat, z);
        long side = (long) Math.floor(Math.sqrt((double) budget));
        long w = Math.min(side, zx1 - zx0 + 1);
        long h = Math.min(budget / w, zy1 - zy0 + 1);
        w = Math.min(budget / h, zx1 - zx0 + 1);
        int x0 = (int) Math.max(zx0, Math.min(zx1 - w + 1, tileX(lon, z) - w / 2));
        int y0 = (int) Math.max(zy0, Math.min(zy1 - h + 1, tileY(lat, z) - h / 2));
        return new Window(z, x0, y0, (int) (x0 + w - 1), (int) (y0 + h - 1));
    }

    public static int tileX(double lon, int z) { return (int) Math.floor(Mercator.lonToPx(lon, z) / Mercator.TILE); }

    public static int tileY(double lat, int z) { return (int) Math.floor(Mercator.latToPx(lat, z) / Mercator.TILE); }
}
