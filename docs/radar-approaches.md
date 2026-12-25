# Radar approaches — géométrie amont des radars

Source provider-agnostique des polylignes de route **en amont** de chaque radar fixe, servie par le Worker Gaston (`/v1/radar-roads`) à la place d’Overpass public (trop restrictif).

## Schéma interne (`radar_approaches`)

| Champ | Description |
|-------|-------------|
| `id` | `{provider}:{radar_id}:{feature_id}:{direction}` |
| `radar_id` | id zone radar (`fr_radar_…`) |
| `provider` | `osm` \| `overture` \| (futur `ign`) |
| `provider_feature_id` | id natif (`way/123`, id Overture…) |
| `road_class` | classe normalisée (motorway, primary, …) |
| `name` / `ref` | libellé / numéro de route |
| `maxspeed` | km/h si connu |
| `oneway` | `1` / `0` / `-1` / null |
| `direction` | `toward_radar` (géométrie ordonnée vers le radar) |
| `distance_m` | longueur amont conservée |
| `geom_json` | LineString `[lon,lat]` vers le radar |
| `cell` | geohash précision 5 (~5 km) pour index Free |
| `radar_lat` / `radar_lon` | position radar |
| `dataset_version` | date Geofabrik / release Overture |
| `attribution` | © OSM / Overture (obligatoire) |
| `updated_at` | ISO-8601 |

Mappers : `backend/scripts/ingest/lib/radarApproachSchema.mjs` (+ extracteurs OSM / Overture).

## Jobs GitHub Actions

| Workflow | Source | Défaut |
|----------|--------|--------|
| [`radar-approaches-osm.yml`](../.github/workflows/radar-approaches-osm.yml) | Geofabrik PBF régional + osmium | Lorraine, hebdo dimanche 04:00 UTC |
| [`radar-approaches-overture.yml`](../.github/workflows/radar-approaches-overture.yml) | Overture GeoParquet (DuckDB + bbox S3) | Lorraine, hebdo 05:00 UTC |

Dispatch manuel : `region`, `target` (remote/local), `fixture` (sans téléchargement), `limit`.

CLI local :

```bash
cd backend
OSM_FIXTURE=1 npm run ingest -- --source=radar-approaches-osm --local
OVERTURE_FIXTURE=1 npm run ingest -- --source=radar-approaches-overture --local

# Région réelle (osmium + PBF ~165 MB) :
RADAR_REGION=lorraine npm run ingest -- --source=radar-approaches-osm --local
```

France entière (~5 Go) : hors scope runner GitHub standard — préférer régions ou runner self-hosted + streaming pyosmium.

## Carte web (MapLibre)

Front-end statique : [`website/radar-map/`](../website/radar-map/) — radars, VMA/type, zone de danger, approches amont (longueur + cap). **Ne pas** y mettre `APP_API_KEY`.

Auth carte :

| Secret | Rôle |
|--------|------|
| `APP_API_KEY` | App mobile / outils — **jamais** dans le front public |
| `WEB_MAP_API_KEY` | Optionnel. Si défini, `GET /v1/public/radar-map` exige `Authorization: Bearer …` ou `?key=` ; si absent, accès lecture ouvert (dev local) |

```bash
# Terminal 1 — API
cd backend && npm run db:local && node scripts/ingest/seed-audun-demo.mjs --local
npx wrangler dev --local --port 8787

# Terminal 2 — site
cd website && python3 -m http.server 8080
# → http://localhost:8080/radar-map/?lat=49.45&lon=5.955&radius_km=8
```

## API

### App (Bearer `APP_API_KEY`)

```bash
AUTH="Authorization: Bearer $APP_API_KEY"
curl -s -H "$AUTH" \
  "https://gaston-api.ludovic-valente.workers.dev/v1/radar-roads?lat=48.69&lon=6.18&radius_km=15&provider=osm"
```

Réponse JSON :

```json
{
  "radars": [{ "id": "fr_radar_…", "lat": 48.69, "lon": 6.18, "distance_km": 0.4 }],
  "approaches": [{
    "id": "osm:fr_radar_…:way/123:toward_radar",
    "provider": "osm",
    "road_class": "primary",
    "coordinates": [[6.18, 48.69], [6.19, 48.70]],
    "attribution": "© OpenStreetMap contributors"
  }],
  "meta": { "count_radars": 1, "count_approaches": 1, "attribution": ["© OpenStreetMap contributors"] }
}
```

Query : `lat`, `lon`, `radius_km` (≤100), `provider` optionnel (`osm`/`overture`), `limit`.

Index : filtre `cell IN (…)` (geohash) — pas de full scan.

### Carte publique (pas d’`APP_API_KEY`)

```bash
curl -s "http://127.0.0.1:8787/v1/public/radar-map?lat=49.45&lon=5.955&radius_km=8"
# Si WEB_MAP_API_KEY est défini :
curl -s -H "Authorization: Bearer $WEB_MAP_API_KEY" \
  "http://127.0.0.1:8787/v1/public/radar-map?lat=49.45&lon=5.955&radius_km=8"
```

Réponse : radars enrichis (`vma`, `type`, `danger_radius_m`, `bidirectional`) + approches (`distance_m`, `approach_bearing_deg`).

`/v1/zones` et l’ingest radars existants sont **inchangés**.

## Fixtures Audun-le-Tiche (tests)

CSV data.gouv + extract OSM (sans gros PBF en CI) :

| Id | Coords | Rôle |
|----|--------|------|
| `fr_radar_51515` | 49.457781, 5.961199 | Entrée Audun-le-Tiche, VMA 70, D16 |
| `fr_radar_51514` | 49.44235, 5.949428 | Entre Audun et A30, D16 en courbe, **double sens** |

Fichiers : `backend/scripts/ingest/fixtures/audun-le-tiche/`. Tests : `audunApproaches.test.mjs` (géométrie vers le radar, longueur, courbe ≠ droite, 2 approches opposées pour 51514).

## Auth — provision / rotation

1. Générer une clé : `openssl rand -hex 32`
2. Prod : `echo -n '…' | npx wrangler secret put APP_API_KEY` (dans `backend/`)
3. Local : `backend/.dev.vars` (`APP_API_KEY=…`) — jamais committer
4. App : `GASTON_API_KEY` + `GASTON_API_BASE_URL` dans `local.properties` → `BuildConfig`
5. Rotation : nouveau secret Wrangler + mise à jour `local.properties` / secrets CI ; l’ancienne clé cesse immédiatement

## Dimensionnement Free Cloudflare

| Ressource | Cap Free | Usage estimé approaches |
|-----------|----------|-------------------------|
| D1 taille | 500 MB / DB | ~7–15k lignes, **≪ 50 MB** |
| D1 writes/jour | 100k | Région Lorraine ≈ quelques k writes/semaine (replace provider) |
| D1 reads/jour | 5M | Requêtes indexées par geohash |
| R2 | 10 GB | NDJSON dumps bruts négligeables |

Vérifier après ingest : `ingest_meta` + taille artifact NDJSON.

## App Android

- `GastonRadarRoadsApiClient` → `BackendRoadGeometrySource` → `CompositeRoadGeometrySource` (backend puis Overpass) → `RoomRoadGeometryRepository` (cache 7 j)
- `RoadPolyline` étendu : `maxspeed`, `oneway`, `direction`, `provider`, `ref`
- Clés déjà utilisées pour le péage backend : `GASTON_API_*`

## Attribution

Les réponses et dumps portent `© OpenStreetMap contributors` et/ou `© Overture Maps Foundation / © OpenStreetMap contributors`. À afficher dans les crédits app si les couches sont visibles.
