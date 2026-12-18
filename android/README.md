# SportData — application Android (Kotlin/Compose + Chaquopy)

Application Android **autonome** de SportData :

- **UI native** Kotlin/Compose (7 onglets : Import, Tableau de bord, Triathlon,
  CAP, Vélo, Natation, Zones FC)
- **Cœur Python embarqué** dans l'APK via [Chaquopy](https://chaquopy.com) :
  l'interpréteur CPython 3.11 + numpy/pandas tournent **sur le téléphone**
- **Données 100 % locales** : la base SQLite et les fichiers bruts Garmin
  restent dans le dossier privé de l'application
  (`/data/data/fr.statsport.app/files/sportdata/`)
- Le code Python est **le même que sur PC** : le package `sportdata` (API
  Garmin, parsing FIT/TCX, stats précalculées) est réutilisé tel quel, avec un
  fin pont JSON (`app/src/main/python/core.py`) appelé depuis Kotlin

> L'app Streamlit (`app.py` à la racine du dépôt) n'est **pas** embarquée :
> le front est réécrit en Compose, seules les lectures des tables `stats_*`
> sont partagées via le pont.

## Arborescence

```
android/
├── build.gradle.kts            # AGP 8.5.2, Kotlin 1.9.24, Chaquopy 13.3.3
├── settings.gradle.kts
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties   (Gradle 8.7)
├── sync_python.ps1             # copie ../sportdata dans le projet
└── app/
    ├── build.gradle.kts        # plugin dev.chaquopy, Compose, DataStore
    └── src/main/
        ├── AndroidManifest.xml
        ├── python/
        │   ├── core.py         # pont JSON (configure, download, import_raw,
        │   │                    #  calculate_stats, dashboard, cap, velo, …)
        │   └── sportdata/      # ← copié depuis le package racine (sync_python)
        ├── java/fr/statsport/app/
        │   ├── MainActivity.kt
        │   ├── core/           # PythonCore (Chaquopy), Repository, Models
        │   └── ui/             # 7 écrans + composants + graphiques Canvas
        └── res/                # icône adaptive, thème, strings
```

## Prérequis de build

- **JDK 17** et le **SDK Android** (ANDROID_HOME)
- **Environnement de build Linux** (Chaquopy ne se build pas sous Windows
  natif) : machine Linux, WSL2, Docker, ou GitHub Actions
- **Chaquopy** : vérifiez la licence en vigueur sur chaquopy.com ; si une clé
  est requise, ajoutez-la dans le bloc `chaquopy {}` de
  `app/build.gradle.kts` : `license = "XXXX-XXXX-XXXX-XXXX"`
- À chaque modification du package `sportdata` racine, resynchroniser :
  - Windows : `.\sync_python.ps1`
  - Linux : `cp -r ../sportdata app/src/main/python/ && find app/src/main/python -name __pycache__ -exec rm -rf {} +`

## Build

```bash
cd android
# 1) synchroniser le cœur Python
./sync_python.ps1   # ou la commande Linux ci-dessus
# 2) générer le wrapper si absent (Gradle 8.7 installé) :
gradle wrapper
# 3) build debug
./gradlew :app:assembleDebug
```

APK produit : `app/build/outputs/apk/debug/app-debug.apk`.
Installation sur le téléphone : copier l'APK et l'installer
(« installer les applications inconnues »), ou `adb install app-debug.apk`.

> Le build n'a pas été compilé dans l'environnel de génération de ce projet :
> prévoyez un aller-retour de versions (Chaquopy, Compose) si un conflit de
> dépendances apparaît. Les versions sont volontairement conservatrices.

## Utilisation (sur le téléphone)

1. Onglet **⚙️ Import** : coller sa clé API Garmin (`GCDC…`), choisir les dates
   (défaut : 5 dernières années).
2. **⬇️ Télécharger + importer** : téléchargement Garmin (100 req/min max,
   l'écran reste allumé automatiquement) puis import en base automatique.
3. **🧮 Calculer les stats** : recalcule les tables précalculées (les plus
   longues —.segments GPS, meilleurs efforts de puissance, min/max FC—).
4. Explorer les 6 pages de stats. Après chaque import, recliquer « Calculer
   les stats ».

## Limites connues (v1)

- Téléchargement très long (toute l'historique) : garder l'app au premier
  plan ; Android peut tuer l'appli si elle passe en arrière-plan.
- Pas d'authentification de l'app (usage personnel, données locales).
- Interface pensée pour portrait ; les tableaux larges défilent horizontalement.
- `stats_meta.nb_activites` et le bandeau « stats périmées » : présent sur
  l'écran Import (comparaison base vs dernier calcul).
