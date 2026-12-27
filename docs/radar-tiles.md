# Radar tiles (D1 + R2 + Cache hybrid)

Heavy radar geometry is **precomputed in GitHub Actions** and stored as JSON tiles on **R2**. The Worker serves tiles via the **Cache API** with ETag/304. **D1** keeps only small mutable data (manual overrides, import status). Map/app reads should do **0 D1 row-reads** on the tile path.

## Tile scheme

| Item | Value |
|------|--------|
| Scheme | Geohash |
| Primary precision | **5** (~4.9 km × 4.9 km) |
| Split | If a cell would hold **>200** radars → children at precision **6** listed in `manifest.split` |
| Response cap | Still ≤**200** radars closest to viewport center after merge |
| R2 prefix | `radar-tiles/v2/` |

### Objects

- `radar-tiles/v2/manifest.json` — current version, `previous_version`, `cell_key_scheme` (`stable-v1`), counts, **per-country** + **per-region** stats, tile hashes, optional `github_run_url`
- `radar-tiles/v2/cells/{cell}.json` — **stable** cell payload (preferred; hash-diff safe across version bumps)
- `radar-tiles/v2/{version}/cells/{cell}.json` — legacy versioned cells (Worker read fallback during migration)

> **Incident (2026-12-27):** a hash-diff republish bumped `manifest.version` while uploading only ~8 changed cells under the new `{version}/` prefix. Unchanged cells (Metz / Thionville / Luxembourg…) stayed under the previous prefix → web map assembled 0 radars. Fix: stable cell keys + Worker fallback to `previous_version` / last full publish.

### Region stats (admin)

France: 22 old métropole Geofabrik régions + Guadeloupe, Martinique, Guyane, Réunion.  
Luxembourg: one region (no canton split).

Per region: radars, with approaches (danger zone), coverage %, single/double sens, overrides, missing addresses, last computed, status (`ok` / `failed` / `pending` / `stale`), dataset version, GitHub run link.

## Data flow

```
GitHub Actions (OSM / dumps)
        │
        ▼
 scripts/tiles/run.mjs  →  local .cache/radar-tiles/
        │  hash-diff upload
        ▼
 R2 gaston-dumps (DUMPS)
        │
        ▼
 Worker Cache API (tile + version)  ← ETag / 304
        │
        ├── Web map (IndexedDB by version + ETag)
        └── App (/v1/radar-roads) — Room should key by tile+version
```

Manual override → edit survives in D1 `radar_overrides` → rebuild affected tile(s) (or full region) → bump manifest version.

## Quotas (Free)

| Resource | Cap | Tile strategy |
|----------|-----|----------------|
| D1 reads | 5M / day | **0** on tile serve; no country scans in admin when manifest exists |
| D1 writes | 100k / day | Overrides only |
| R2 storage | 10 GB | ~few MB for FR+LU tiles |
| R2 Class A (writes) | 1M / month | Upload **only hash-changed** cells + manifest |
| R2 Class B (reads) | 10M / month | Edge Cache absorbs repeats |

### Full FR recompute (order of magnitude)

- ~3.3k radars → roughly **hundreds** of geohash-5 cells (dense Île-de-France may split to geohash-6)
- Class A writes ≈ **#changed tiles + 2** (manifest + versioned copy), not full rewrite every time

## Ops

```bash
# Local fixture build (no D1, no R2)
cd backend && node scripts/tiles/run.mjs --fixture --dry-run

# From dumps after OSM NDJSON exists
node scripts/tiles/run.mjs --from-dumps --upload

# From remote D1 (after Free reset) — GraphQL quota preflight, then R2 upload
node scripts/tiles/run.mjs --from-d1 --upload

# One-shot: copy versioned R2 cells → stable keys (empty-map recovery)
node scripts/tiles/run.mjs --migrate-stable --also=my58rlrd-tiles,my5byrvr-tiles
```

Workflow: **Radar tiles (R2)** (`.github/workflows/radar-tiles.yml`) — modes `from-d1` / `from-dumps` / `fixture` / `migrate-stable`.  
**Radar approaches (OSM)** ends with a `publish-tiles` job (`--from-d1 --upload`) after the region matrix.  
Admin **Recalculer** on a region dispatches OSM approaches + tiles (`from-d1`).  
First publish after this change re-uploads **all** cells to stable keys once (`cell_key_scheme` migration); later runs stay hash-diff.

## Migration

1. Generate tiles from dumps/fixtures; upload to R2.
2. Worker already prefers `/v1/tiles` assembly when manifest exists; D1 path remains fallback.
3. After 00:00 UTC: finish remaining regions via OSM approaches matrix + `--from-d1 --upload` (quota preflight).
4. Keep `radar_overrides` in D1; stop D1-heavy ingest behind explicit flags.

## App (Room)

Key radar-road cache entries by **`tile cell + dataset_version`** (header `x-gaston-dataset-version` / `meta.dataset_version`). Invalidate when version changes. Survives process death like other Gaston Room caches.

Mobile fetches **`/v1/tiles/manifest`** + **`/v1/tiles/{cell}`** with **`APP_API_KEY`** (Bearer), ETag/304, offline-first Room fallback, ≤200 radars closest to the user. `/v1/radar-roads` remains a secondary fallback (also APP_API_KEY). Feature flag **`RADAR_DEBUG`** opens the Material 3 radar debug control screen.

## Tests

- `backend/scripts/tiles/buildTiles.test.mjs` — scheme, split, region stats, hash diff plan
- Existing public map budget / EXPlain tests remain for D1 fallback
