# Audit & Roadmap Technique : MapLibre sur Android Auto (Gaston)

Ce document analyse la situation de **MapLibre sur Android Auto** dans Gaston et la roadmap vers un rendu vectoriel fluide (OpenFreeMap PBF).

**Mise à jour GAS-28 (état code actuel)** — l’Option 1 (`WindowManager` + `TextureView.bitmap`) a été **retirée**. En production AA aujourd’hui :

| Chemin | Mode(s) | Implémentation |
|--------|---------|----------------|
| **Option 3** (snapshot) | `MapLibreMapSnapshotter` | `CarMapLibreRenderer` + `MapSnapshotter` → Canvas |
| **GL via VirtualDisplay** (proche Option 2 / draw-maps officiel) | `MapLibreVirtualDisplay` | `MapLibreAaGlHost` : `VirtualDisplay` + `Presentation` + `MapView` + couches GeoJSON (`MapLibreSharedHelper`), corridors `RadarCorridorStore`, padding focal, labels patchés |
| **EGL helper** | Utilisé par `CarMapLibreEglRenderer` (fallback / futur NativeMap) | `CarEglSurfaceRenderer` |
| **Custom** | `Custom` | Raster Canvas — **ne pas modifier** |

Référence officielle VirtualDisplay + MapView : [Draw maps](https://developer.android.com/training/cars/apps/library/draw-maps).  
Voir aussi [`aa-map-modes-summary.md`](aa-map-modes-summary.md).

**Défaut produit inchangé** : Mapsforge + `AA_MAP_MAPLIBRE_VIRTUAL_DISPLAY=false` jusqu’à validation voiture.

---

## 1. État historique : Option 1 (retirée)

L’Option 1 (**Vue Hors-Écran via `WindowManager`**) n’est plus dans le code. Diagnostic d’époque :
1. **Crash `BadTokenException`** : `CarContext` est un service et n'a pas de token de fenêtre pour `carWindowManager.addView()`.
2. **Pression Mémoire Accablante** : L'extraction de `TextureView.bitmap` à 60 FPS génère entre **100 et 200 Mo/s d'allocations de mémoire poubelle**, saturant le Garbage Collector.
3. **Moteur GL Non Mesuré** : La vue n'étant pas rattachée à un écran réel, l'EGLContext d'origine ne s'initialise pas.

---

## 2. Comparatif des chemins MapLibre AA (actuel)

| Critère | **VirtualDisplay + MapView** (GAS-28) | **MapSnapshotter → Canvas** | **EGL NativeMap pur** (futur) |
| :--- | :--- | :--- | :--- |
| **Principe** | `VirtualDisplay` + `Presentation` + `MapView` sur `SurfaceContainer.surface` (pattern officiel draw-maps) | Snapshots vectoriels blités Canvas | `NativeMapView` + `eglSwapBuffers` sans `MapView` |
| **Compatibilité AA** | Conforme Surface / `ACCESS_SURFACE` ; POI + `MapWithContentTemplate` | Conforme Canvas | Objectif long terme |
| **Texte en rotation** | Styles patchés (viewport / keep-upright) | Bitmap : texte peut tourner avec le snapshot | À définir |
| **Corridors radar** | `syncRadarRoadCorridorLayer` + `RadarCorridorStore` | Dessin Canvas corridors | — |
| **Mémoire** | Pas de copie bitmap/frame | Snapshot bitmap périodique | Zero-copy GPU |
| **Risque** | Fragilité host / attach-detach | Moins fluide | Complexité JNI |

---

## 3. Correctifs GAS-28 (VirtualDisplay)

Hypothèses vérifiées dans le code avant correctifs :

| Hypothèse | Verdict |
|-----------|---------|
| `moveCamera` / easings qui se cancelent | **Confirmé** → un `easeCamera` coordonné position+bearing+zoom, durée = intervalle GPS borné |
| `attachSurface` détruit VD/Presentation/MapView à chaque fois | **Confirmé** → reuse / resize / **rebind** `setSurface` / pause keep-alive ; recreate si le host refuse |
| `onDidFailLoadingMap` → persist Raster | **Confirmé** → retry backoff + fallback session only (ne persiste plus) |
| `release()` sans appelant (leak listener) | **Confirmé** → `release()` sur destroy lifecycle, idempotent |
| Padding focal non appliqué alors que le hit-test l’assume | **Confirmé** → `CameraPosition.padding` = `AutoMapFollowFocalPoint` |
| Host ne dessine pas les corridors | **Confirmé** → sync + request store |
| Zoom entier seulement | **Confirmé** (interface AA Int) — acceptable pour boutons +/- ; MapLibre reçoit `zoom.toDouble()` |

Surface AA (qualité voiture) :

- Contenu surface = carte uniquement (+ badge VMA zone de danger, annotation conduite).
- Contrôles = ActionStrip / mapActionStrip.
- Métriques debug = logcat `BuildConfig.DEBUG` uniquement.
- Thème clair/sombre host = `CarContext.isDarkMode` si `mapThemeMode=System` (MR-1).

---

## 4. Roadmap restante (Option 2 EGL pur)

Pour un rendu sans `Presentation` :

```
[ Style JSON OpenFreeMap (PBF) ]
               │
               ▼
   [ NativeMapView C++ MapLibre ]
               │
      (Commandes OpenGL ES)
               │
               ▼
    [ EGLDisplay / EGLSurface ]  <-- eglCreateWindowSurface(surface)
               │
               ▼
   [ SurfaceContainer.surface ]
```

Phases (inchangées conceptuellement) : `CarEglSurfaceRenderer` → NativeMapView → swap buffers → GeoJSON / hit-test → DHU.

---

## 5. Validation

- Unit tests : labels, camera short-way, attach policy, focal↔hit-test, style dark mode, AA `MapWithContentTemplate` / ActionStrip.
- Build debug `:androidApp:assembleFullDebug`.
- **Rendu on-screen** : à valider sur DHU / voiture (parked) — pas toujours disponible en CI.
