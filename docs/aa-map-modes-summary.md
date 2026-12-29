# Android Auto map modes — requirements, implementation, trade-offs

Summary of Android Auto (AA) map modes.  
For AA template constraints (5-step quota, terminal templates), see [`android-auto.md`](android-auto.md).  
For MapLibre EGL / GL migration background, see [`maplibre_android_auto_audit.md`](maplibre_android_auto_audit.md).

**Custom is frozen** — do not modify `CustomMapPoiScreen` / `AutoSurfaceRenderer`. It remains the parity baseline (rotation + POIs).

Official docs used for GAS-28 compliance (read current, not from memory):

| Topic | URL |
|-------|-----|
| Template restrictions | https://developer.android.com/training/cars/apps/library/template-restrictions |
| Draw maps (Surface / VirtualDisplay) | https://developer.android.com/training/cars/apps/library/draw-maps |
| Build a POI app | https://developer.android.com/training/cars/apps/poi |
| Map + Content template (design) | https://developer.android.com/design/ui/cars/guides/templates/map-content-template |
| Car app quality (MR-1, AC-1, SA-1, …) | https://developer.android.com/docs/quality-guidelines/car-app-quality |

---

## 1. Goals

| Requirement | Detail |
|-------------|--------|
| **AA-compatible map** | Zoom, POIs on map, rotatable map, readable street labels despite rotation |
| **Keep all modes until final tests** | No mode removal while A/B continues |
| **Custom frozen** | Reference shell — rotation + POIs |
| **Feature parity** | Other modes aim to match Custom: zoom +/-, stations list, map settings, cheapest filter |
| **User-initiated offline packs** | AA can suggest + download the GPS region (Mapsforge) via `MapDownloadService` (resume); no silent auto-download. Full catalog + search live on phone Settings |
| **OpenFreeMap vector** | Preferred fluid look via OpenFreeMap style → PBF |

Phone (`MapEngine`) and AA (`CarMapMode`) settings remain separate.

---

## 2. Mode matrix (`CarMapMode`)

| `CarMapMode` | AA screen | Renderer / backend | Network | Notes |
|-------------|-----------|-------------------|---------|-------|
| **Native** (Google) | `NativeMapPoiScreen` | Host `PlaceListMapTemplate` | Online | Host zoom only |
| **Custom** | `CustomMapPoiScreen` | Raster XYZ → Canvas | Online | **Frozen** reference; also the automatic fallback |
| **MapLibreMapSnapshotter** | `MapLibrePoiScreen` | `CarMapLibreRenderer`: `MapSnapshotter` → Canvas (never EGL) | Online OpenFreeMap | Safest MapLibre path |
| **MapLibreVirtualDisplay** | `MapLibrePoiScreen` | `CarMapLibreVirtualDisplayRenderer` → `MapLibreAaGlHost` (VirtualDisplay + `MapView` + GeoJSON POIs) | Online OpenFreeMap | Fluid GL; upright labels; corridors; **not default** until car validation |
| **MapLibreEglDirect** | — | Not implemented | — | Hidden from picker/cycle (`isSelectable=false`); maps to VirtualDisplay |
| **Mapbox** | `MapLibrePoiScreen` | `CarMapboxRenderer` | — | Experimental stub, hidden |
| **Mapsforge** | `mapsforge.MapsforgePoiScreen` | `CarMapsforgeRenderer` | Offline `.map` | Vector, offline — **production default** |

MapTiler, Protomaps, Presentation and EGL modes were removed/merged; stored preferences are migrated by `CarMapMode.fromStored`.
Central dispatch: [`AutoMapScreenFactory.kt`](../androidApp/src/main/kotlin/fr/geoking/gaston/auto/map/AutoMapScreenFactory.kt).

### Surface ownership and mode swap

A `Surface` accepts one producer (Canvas **or** EGL). `AaSurfaceSession` caches the last Surface/visible area; `swapMapMode` makes the current `MapSurfaceOwner` release it before the next screen re-attaches from the cache, so no zoom is needed to force the first frame. `MapLibrePoiScreen` releases on `onDestroy`. If MapLibre VirtualDisplay style load fails after bounded retries, the screen falls back to **Custom for this session only** (does **not** persist `CarMapMode.Raster`).

### MapLibre VirtualDisplay (GAS-28)

| Topic | Behaviour |
|-------|-----------|
| Template | `MapWithContentTemplate` + nested `ListTemplate`; POI category only (`MAP_TEMPLATES` + `ACCESS_SURFACE`, `minCarApiLevel` 7) |
| Surface content | Map tiles, POIs, radar **road corridors** (shared `RadarCorridorStore`), user arrow, OSM/OpenFreeMap attribution. Danger-zone **speed-limit badge** only (driving-relevant annotation). No buttons/lists/debug HUD on the surface |
| Controls | ActionStrip + mapActionStrip (`MapController`) only; mobile MapLibre UI chrome disabled |
| Labels | Style patched at load (`MapLibreAaStylePatcher`): place names viewport-aligned; street names map-aligned + `text-keep-upright`; place text-size floor 12 when constant |
| Camera | One coordinated **linear** ease per GPS fix (`easeCamera(..., false)`); duration = measured fix interval (250–1200 ms); visible-area/orientation must not restart the ease; shortest-path bearing; standstill holds heading |
| Attach | Reuse / resize same Surface; **rebind** via `VirtualDisplay.setSurface` after surface loss; pause MapView without destroying it; full release on screen/session destroy. If setSurface/resize fails on a host, recreate |
| Style failure | Keep cached style when already loaded; bounded backoff retry; session-only Custom fallback — never persists Raster |
| Theme | MR-1: `CarContext.isDarkMode` when `mapThemeMode=System`; user light/dark override otherwise |
| Cache | MapLibre ambient tile cache (~100 MiB) + prefetch zoom delta 2; no offline pack file |
| Debug metrics | `BuildConfig.DEBUG` logcat only (`MapLibreAaMetrics`) — never drawn on the car screen |
| Default | Unchanged: Mapsforge default; `AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY=false` |

**Conflict note:** Car quality `SA-1` forbids decorative animated graphics. Vehicle-follow camera easing is treated as driving-relevant map content (same class as host map updates), not a decorative animation. Map camera updates must not by themselves `invalidate()` the template.

---

## 3. Product posture

| Use | Mode |
|-----|------|
| Production default | **Mapsforge** |
| Safe MapLibre | **MapLibreMapSnapshotter** |
| Fluid vector experiment | **MapLibreVirtualDisplay** (flag + picker; validate in car before making default) |
| Offline vector | **Mapsforge** |
| Fallback | **Custom** |
| Host | **Native** |

---

## 4. Known limitations

- Snapshotter: pan/zoom less fluid than GL; labels rotate with the bitmap unless bearing is passed to the snapshotter (planned).
- VirtualDisplay: `MapView` owns EGL, so no Canvas HUD on that Surface; may still be fragile on some hosts — validate in a parked car.
- EglDirect: not implemented (`CarEglSurfaceRenderer` is scaffolding only).
- Offline MapLibre (local PMTiles) is not wired; `offlinePmtilesPath` is reserved for it.
- Areas never loaded may stay blank offline (ambient cache only).

---

## 5. DHU / manual parity checklist (vs Custom)

For each mode × north-up / heading-up:

- [ ] Map appears (not black / crash)
- [ ] Zoom +/-
- [ ] POI markers visible
- [ ] POI tap → station detail (stack ≤ 5)
- [ ] Recenter / compass if exposed
- [ ] Settings → mode picker → back
- [ ] Offline banner when Mapsforge file missing
- [ ] **VirtualDisplay:** labels readable at ~0° / 90° / 180° / 270°; corridors when Zone de danger is on; host light/dark

---

## 6. Key files

| File | Role |
|------|------|
| `SettingsManager.kt` | `CarMapMode` enum |
| `AutoMapScreenFactory.kt` | Mode → screen |
| `CanvasMapModeConfig.kt` | Renderer factories |
| `MapLibrePoiScreen.kt` | Shared list + surface shell |
| `CarMapLibreRenderer.kt` | Snapshot → Canvas |
| `CarMapLibreVirtualDisplayRenderer.kt` | GL host wrapper |
| `MapLibreAaGlHost.kt` | VirtualDisplay + MapView + layers |
| `MapLibreLabelReadability.kt` / `MapLibreAaStylePatcher.kt` | Upright label rules |
| `MapLibreAaAttachPolicy.kt` / `MapLibreAaCameraPolicy.kt` | Attach + camera policies |
| `CarEglSurfaceRenderer.kt` | EGL helper (fallback / future NativeMap) |
| `CustomMapPoiScreen.kt` | **Frozen** |
| `mapsforge/MapsforgePoiScreen.kt` | Offline Mapsforge |

---

## 7. Design choices retained

| Choice | Why |
|--------|-----|
| Custom untouched | Only stable rotation+POI reference |
| Separate VirtualDisplay mode vs replacing snapshot | Keep A/B until final tests |
| OpenFreeMap style URL | Same PBF/style as phone MapLibre |
| No DIY Canvas Bezier roads | OpenFreeMap styling stays in MapLibre |
| Default + feature flag unchanged | Owner validates in car before promoting VD |
