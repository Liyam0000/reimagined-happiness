package fr.arnisgps.client;

/**
 * Styles de fond de carte. {r} = suffixe retina ("@2x" ou vide), {s} = sous-domaine.
 * CARTO (dark/light/voyager) : données © OpenStreetMap contributors, style © CARTO.
 */
public enum MapStyle {
    DARK("Dark", "https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png",
            0xFF1B1D22, true, "\u00A9 OSM \u00B7 CARTO"),
    VOYAGER("Voyager", "https://{s}.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}{r}.png",
            0xFFEAE6DF, false, "\u00A9 OSM \u00B7 CARTO"),
    LIGHT("Light", "https://{s}.basemaps.cartocdn.com/light_all/{z}/{x}/{y}{r}.png",
            0xFFE9E9E9, false, "\u00A9 OSM \u00B7 CARTO"),
    OSM("OpenStreetMap", "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
            0xFFF2EFE9, false, "\u00A9 OpenStreetMap");

    public final String label;
    public final String url;
    public final int bg;
    public final boolean dark;
    public final String attribution;

    MapStyle(String label, String url, int bg, boolean dark, String attribution) {
        this.label = label;
        this.url = url;
        this.bg = bg;
        this.dark = dark;
        this.attribution = attribution;
    }

    public MapStyle next() {
        MapStyle[] v = values();
        return v[(ordinal() + 1) % v.length];
    }
}
