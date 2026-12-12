# Arnis GPS — Forge 1.20.1 (client-side)

Mini-carte GPS + grande carte OpenStreetMap avec votre position en temps réel, calée sur une map générée par Arnis.

## Compiler (une seule commande, tout est téléchargé automatiquement)
Prérequis : **JDK 17** (Forge 1.20.1 / Gradle 8.1.1 ne tournent pas sous Java 21).

    Windows :  gradlew.bat build
    Linux/Mac: ./gradlew build

Le jar est dans `build/libs/arnisgps-forge-1.20.1-1.2.1.jar` → à copier dans `.minecraft/mods/` (Forge 1.20.1, 47.x).

Sans rien installer : poussez ce dossier sur un dépôt GitHub, l'onglet *Actions* → "Build mod" produit le jar en artefact.

## Utilisation
- `M` : grande carte (glisser = déplacer, molette = zoom, clic droit = copier lat/lon, **Maj + clic droit = définir une destination**, `C`/Espace = recentrer)
- `N` : afficher/masquer la mini-carte (bas à droite)
- `B` : changer le style de carte (Dark / Voyager / Light / OSM)
- `V` : mini-carte qui tourne avec vous (comme un GPS) ou nord toujours en haut
- Pavé numérique `+` / `-` : zoom de la mini-carte
- metadata.json : lu dans le dossier du monde solo, sinon `config/arnisgps/metadata.json`, sinon la version embarquée (celle fournie).
- Config : `config/arnisgps-client.toml` (style, taille, zoom, rotation, retina, URL de tuiles perso, décalage X/Z, cache).

## Mini-carte GPS
- Cadre arrondi sombre avec ombre, point bleu + cône de direction, halo pulsant, "N" posé sur le cadre.
- Pastille de coordonnées ; avec une destination : pointillés + épingle (ou flèche sur le bord si hors champ) et distance. La destination s'efface toute seule à moins de 6 m.
- Chargement rapide : 6 threads, file prioritaire (centre d'abord), tuiles hors champ préchargées, décodage hors du thread de rendu, cache disque 14 jours, tuile parente agrandie en attendant la vraie, puis fondu.

## Itinéraire sur les rues
Maj + clic droit sur la grande carte : l'itinéraire est calculé (service OSRM public de FOSSGIS, basé sur OpenStreetMap, **connexion internet requise**) et tracé en bleu sur la mini-carte et la grande carte. La pastille affiche la distance restante le long de la route ; si vous vous écartez de plus de 45 m, il est recalculé. En cas d'échec du service : repli sur la ligne droite. Mode (`FOOT`/`BIKE`/`CAR`) ou URL OSRM perso dans la config (`routeMode`, `customRouteUrl`). Le serveur public est gratuit mais sans garantie : usage raisonnable.

## GPS complet
- **Recherche** : champ en haut de la grande carte (`M`) : tapez un lieu/une adresse + Entrée (Nominatim/OSM, limité à la zone de la carte) → destination + itinéraire.
- **Guidage** : carte « prochaine manoeuvre » (flèche, distance, consigne, nom de rue) au-dessus de la mini-carte, distance restante + durée estimée, tracé qui se « consomme » au fil du trajet.
- `G` : mode d'itinéraire à pied / vélo / voiture (recalcul immédiat).

## Préchargement autour du joueur
Le mod télécharge en arrière-plan (2 threads discrets) les tuiles autour de vous, zoom 16 à `preloadMaxZoom` (18 par défaut), dans la limite de `preloadMaxTiles` (3000). La fenêtre vous suit quand vous vous déplacez ; les tuiles restent 14 jours dans `arnisgps_cache/`. La carte entière (plusieurs centaines de milliers de tuiles) n'est pas téléchargée d'un bloc. Désactivé avec le style OSM ; réglable via `preloadEnabled`.

## Fonds de carte
Par défaut CARTO Dark Matter (données © OpenStreetMap contributors, style © CARTO). `OSM` utilise tile.openstreetmap.org. L'attribution est affichée sur la mini-carte et la grande carte : à conserver. Les serveurs de tuiles publics ont des politiques d'usage : pour une diffusion large, prenez un fournisseur dédié et renseignez `customTileUrl`.

## Conversion
`projection = web_mercator` (metadata centré sur 0) : les bornes GPS sont les bords extérieurs des blocs.

    Y(lat) = ln(tan(45° + lat/2))
    lon = minGeoLon + (x - minMcX) / (maxMcX + 1 - minMcX) * (maxGeoLon - minGeoLon)
    Y   = Y(maxGeoLat) - (z - minMcZ) / (maxMcZ + 1 - minMcZ) * (Y(maxGeoLat) - Y(minGeoLat))

`projection = local` (metadata commençant à 0) : interpolation linéaire sur `[minMc, maxMc]`. Dans les deux cas z croît vers le sud.

Après une nouvelle génération, inutile de recompiler : copiez le nouveau `metadata.json` dans `config/arnisgps/`.

Test autonome (sans Minecraft) :

    javac -d out src/main/java/fr/arnisgps/geo/*.java tools/GeoSelfTest.java && java -cp out GeoSelfTest
