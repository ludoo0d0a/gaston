# Radar approaches — géométrie amont des radars

Source provider-agnostique des polylignes de route **en amont** de chaque radar fixe, servie par le Worker Gaston (`/v1/radar-roads`) à la place d’Overpass public (trop restrictif).

**Serving path (2026-12):** precomputed **R2 geohash tiles** + Cache API — see [`radar-tiles.md`](radar-tiles.md). D1 remains for overrides / fallback only; map and `/v1/radar-roads` prefer tiles (0 D1 reads when the manifest is published).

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
| [`radar-approaches-osm.yml`](../.github/workflows/radar-approaches-osm.yml) | Geofabrik PBF régional + osmium | Lorraine (défaut), aussi `luxembourg` (`europe/luxembourg`), hebdo dimanche 04:00 UTC |
| [`radar-approaches-overture.yml`](../.github/workflows/radar-approaches-overture.yml) | Overture GeoParquet (DuckDB + bbox S3) | Lorraine (défaut), aussi bbox Luxembourg, hebdo 05:00 UTC |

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

## Zone de danger = corridor route (pas un disque)

La zone d’alerte suit la **géométrie d’approche** (polyligne amont vers le radar), tampon ±35 m (±40 m pour le matching GPS) :

| Cas | Comportement |
|-----|----------------|
| Sur l’approche, cap vers le radar | Alerte |
| Route parallèle / croisement / dessus-dessous | Pas d’alerte (distance à la polyligne) |
| Sens opposé (radar uni, ex. 51515) | Pas d’alerte |
| Double sens (ex. 51514) | Les deux approches alertent |
| Virage / bruit GPS / cap ±12° | Toujours alerte si dans le corridor |
| Tourne avant le radar (cap ~90° hors axe) | Pas d’alerte |

Implémentation app : `DangerZone.approachPaths` + `DangerZoneEvaluator.matchesAnyApproachPath` ; enrichissement via tuiles R2 `/v1/tiles/…` (fallback `/v1/radar-roads`, `direction=toward_radar`). Carte web et **Carte téléphone / AA** (amenity Zone de danger) : corridors amont (`RadarCorridorStore` / `danger_corridors`) — **pas** de secteur / wedge AFFTAC. Sans approche connue : pin radar seul (pas de polygone inventé).

**Caveat :** si le sens d’enforcement est inconnu (`monitoredBearingDegrees` null) et qu’une seule approche existe, le matching route suffit ; sans approches, l’alerte garde un fallback secteur / cercle AFFTAC historique (affichage carte reste sans wedge).

## Carte web (MapLibre)

Front-end : [`website/radar-map/`](../website/radar-map/) — radars, VMA/type, **corridor** amont (pas un disque), approches (longueur + cap). **Ne pas** y mettre `APP_API_KEY`.

### Production

| | |
|---|---|
| **URL** | [https://gaston-radars.geoking.fr](https://gaston-radars.geoking.fr) |
| **Pages project** | `gaston-radars` (Direct Upload) |
| **Access** | Cloudflare Zero Trust — même org / allowlist que [analytics.scorawatch.com](https://analytics.scorawatch.com) (`ludovic.valente@gmail.com`) |
| **API** | Same-origin proxy `GET /api/radar-map` → Worker `/v1/public/radar-map` |
| **Deploy** | [Radar map Pages](../.github/workflows/radar-map-pages.yml) (`workflow_dispatch`, pas besoin de merge) |

```bash
# Access (réutilise la policy/groupe analytics si lisible via API)
# Token GHA doit avoir Account → Zero Trust → Edit (sinon auth.forbidden).
./scripts/radar-map/cloudflare_access.sh --check
./scripts/radar-map/cloudflare_access.sh --yes

# Domaine Pages (déjà attaché si le workflow a tourné)
./scripts/radar-map/attach_custom_domain.sh
```

Push sur la branche PR déclenche le workflow **Radar map Pages** (Pages production + Worker). Une fois le workflow sur `main` : `gh workflow run "Deploy website" -f target=radar-map …`.

| Lien | |
|------|--|
| **Access apps** | [Zero Trust → Applications](https://one.dash.cloudflare.com/04efa4000e37d6c1df300af5da041485/access/applications) |
| **Pages** | [gaston-radars](https://dash.cloudflare.com/04efa4000e37d6c1df300af5da041485/pages/view/gaston-radars) |
| **Team** | `scora.cloudflareaccess.com` (même org que analytics) |

#### Secret GHA dédié

Les workflows radar (Pages / Access / DNS / approches OSM-Overture) et **Radars seed France / Luxembourg** utilisent **`CLOUDFLARE_RADAR_API_TOKEN`** (distinct de `CLOUDFLARE_API_TOKEN` marketing). Permissions attendues : Access Apps/Policies Edit, Zone `geoking.fr` DNS Edit, Pages/Workers/D1/R2 Edit.

| Workflow | Fichier | Rôle |
|----------|---------|------|
| **Radars seed France** | `.github/workflows/radars-seed-france.yml` | Seul endroit pour `france-radars` (data.gouv → zones D1). |
| **Radars seed Luxembourg** | `.github/workflows/radars-seed-luxembourg.yml` | Seul endroit pour `luxembourg-radars` (PCH / data.public.lu CC0 + OSM complément). |
| **Radar map Pages** | `radar-map-pages.yml` | Pages + Access + Worker. Approches OSM (`fixture=false`). Ne réingère plus les zones data.gouv / PCH. |
| **Backend ingest** | `backend-ingest.yml` | Autres dumps (fuel, IRVE, …). Plus de `france-radars` / `luxembourg-radars`. |

Dispatch :
```bash
gh workflow run "Radars seed France" -f target=remote --ref cursor/radar-road-geometry-api-7005
gh workflow run "Radars seed Luxembourg" -f target=remote --ref cursor/radar-road-geometry-api-7005
gh workflow run "Radar approaches (OSM)" -f region=luxembourg -f target=remote -f fixture=false --ref cursor/radar-road-geometry-api-7005
```
Overture : `workflow_dispatch` `ingest_overture=true` / `region=luxembourg` sur les workflows approches.

Vérifier en navigation privée : redirect → `scora.cloudflareaccess.com` → login Google → carte (hosts `gaston-radars.geoking.fr` **et** `*.gaston-radars.pages.dev`).

Le site marketing `gaston.geoking.fr` **n’inclut pas** `website/radar-map/` (exclu du workflow Deploy website) et continue d’utiliser `CLOUDFLARE_API_TOKEN`.

Auth carte :

| Secret / gate | Rôle |
|--------|------|
| Cloudflare Access | Gate du site `gaston-radars.*` (team `scora.cloudflareaccess.com`). Pages proxy `/api/radar-map` → Worker via service binding `GASTON_API` + JWT Access (`CF_ACCESS_AUD`). Admin (`/admin.html`, overrides, quota D1) : JWT + email admin. |
| `APP_API_KEY` | App mobile / outils (`/v1/radar-roads`, `/v1/tiles/*`, …) — **jamais** dans le front public ni pour l’admin |
| `WEB_MAP_API_KEY` | Optionnel (Pages secret / local). Bearer ou `?key=` pour `/v1/public/radar-map` et tiles web. **Sans Access JWT ni cette clé → 401** (plus d’accès ouvert sur workers.dev). |

**workers.dev** reste pour l’app (`APP_API_KEY`) ; les endpoints données (`/v1/public/radar-map`, `/v1/tiles/*`, `/v1/radar-roads`, admin) refusent toute requête non authentifiée (401/403). La carte web ne doit **pas** appeler workers.dev depuis le navigateur — uniquement le proxy Pages Access.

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

### Carte web (pas d’`APP_API_KEY` — Access JWT ou `WEB_MAP_API_KEY`)

```bash
# Local / tooling — WEB_MAP_API_KEY requis si pas de JWT Access :
curl -s -H "Authorization: Bearer $WEB_MAP_API_KEY" \
  "http://127.0.0.1:8787/v1/public/radar-map?lat=49.45&lon=5.955&radius_km=8"
# Prod navigateur : https://gaston-radars.geoking.fr/api/radar-map?... (Access)
# Unauth workers.dev → 401
curl -s -o /dev/null -w "%{http_code}\n" \
  "https://gaston-api.ludovic-valente.workers.dev/v1/public/radar-map?lat=49.45&lon=5.955"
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
