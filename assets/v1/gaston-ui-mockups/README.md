# Gaston — prototype UX navigable

```bash
open "/Users/ludovic/.cursor/projects/Users-ludovic-dev-android-auto-gaston/assets/gaston-ui-mockups/index.html"
```

Ou mode prototype direct :

```bash
open "/Users/ludovic/.cursor/projects/Users-ludovic-dev-android-auto-gaston/assets/gaston-ui-mockups/index.html?mode=proto&screen=01"
```

## Modes

1. **Storyboard** — miniatures reliées par courbes de Bézier (bleu = phone, orange = AA). Clic nœud → prototype.
2. **Prototype cliquable** — écran plein + zones hotspots (surbrillance). Clic zone → écran cible. Historique ← Retour.

## Chrome navigable (règles)

| Contexte | Chrome |
|----------|--------|
| Hubs (Dashboard, Carte, Garage) | TopAppBar + **bottom nav** Accueil / Carte / Garage / Plus |
| Formulaires | TopAppBar + **←** + sticky **Enregistrer** |
| Listes (carnet) | TopAppBar + **←** + **FAB +** |
| AA | Header host BACK · parked = Mémoriser seul (pas Naviguer) |

## Fichiers

PNG `00`–`20` + `index.html` (prototype). Aucun code app.
