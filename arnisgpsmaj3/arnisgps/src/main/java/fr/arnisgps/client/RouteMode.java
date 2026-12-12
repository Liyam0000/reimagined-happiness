package fr.arnisgps.client;

/** Modes d'itinéraire (service de routage OSRM public de FOSSGIS, basé sur OpenStreetMap). */
public enum RouteMode {
    FOOT("A pied", "https://routing.openstreetmap.de/routed-foot/route/v1/driving/{lon1},{lat1};{lon2},{lat2}?overview=full&geometries=geojson&steps=true"),
    BIKE("Velo", "https://routing.openstreetmap.de/routed-bike/route/v1/driving/{lon1},{lat1};{lon2},{lat2}?overview=full&geometries=geojson&steps=true"),
    CAR("Voiture", "https://routing.openstreetmap.de/routed-car/route/v1/driving/{lon1},{lat1};{lon2},{lat2}?overview=full&geometries=geojson&steps=true");

    public final String label;
    public final String url;

    RouteMode(String label, String url) { this.label = label; this.url = url; }
}
