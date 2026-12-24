# YA FATOU AI (Android — Kotlin / Jetpack Compose)

Application mobile Android **YA FATOU AI**, propulsée par **Firebase AI Logic** (`com.google.firebase:firebase-ai`) avec attestation **Firebase App Check**, mode invité local (Room) et compilation automatisée via GitHub Actions.

## Identité du projet
- **Package Android (`applicationId`)** : `com.aistudio.yafatouai.x9k4mv`
- **Namespace** : `com.example`
- **Projet Firebase** : `gen-lang-client-0373461867`
- **Empreinte debug officielle (SHA-1)** : `89:5E:FE:57:CB:F7:15:13:1B:D6:7B:CD:B8:75:48:DE:11:F1:6D:9A`
- **Empreinte debug officielle (SHA-256)** : `7C:BC:E1:6F:1E:9F:C7:1C:0B:14:A5:87:0D:22:A5:E1:40:0F:02:E1:E1:DE:28:3F:1A:1C:39:CB:5D:B2:84:42`

## Configuration requise
- **Aucune clé `GEMINI_API_KEY` personnelle n'est requise** : les appels Gemini passent par **Firebase AI Logic** protégé par **Firebase App Check**.
- **`app/google-services.json`** doit rester uniquement en local dans `app/` (**exclu de Git** via `.gitignore`). Sur **GitHub Actions**, le workflow le restaure automatiquement depuis `secrets.GOOGLE_SERVICES_JSON` (JSON brut prioritaire) ou `secrets.GOOGLE_SERVICES_JSON_BASE64` (secours optionnel), puis le supprime en fin de job.
- **`app/src/main/res/values/firebase_applet_config.xml`** fournit `recaptcha_site_key` (App Check release) et `firestore_database_id`.
- **Ne modifiez pas** `signingConfigs` ni les assignations `signingConfig` dans `app/build.gradle.kts`.
- **Ne commitez jamais** `debug.keystore` en binaire (exclu par `.gitignore`). Le workflow GitHub Actions restaure et vérifie automatiquement `debug.keystore` à partir de `debug.keystore.base64` (ou du secret `DEBUG_KEYSTORE_BASE64`).

## Fichiers obsolètes à supprimer sur GitHub s'ils existent encore
- `app/src/main/java/com/example/core/GeminiKeyStore.kt`
- `app/src/test/java/com/example/GeminiLiveConnectionTest.kt`

## Compilation et tests
```bash
node --test backend/test/proxy.test.js
./gradlew :app:testDebugUnitTest --no-daemon --stacktrace
./gradlew :app:compileReleaseKotlin :app:lintVitalAnalyzeRelease --no-daemon
./gradlew :app:assembleDebug --no-daemon
```

## GitHub Actions (`.github/workflows/android-apk.yml`)
Le workflow restaure `app/google-services.json` depuis les secrets GitHub (`GOOGLE_SERVICES_JSON` JSON brut prioritaire, secours optionnel `GOOGLE_SERVICES_JSON_BASE64`), vérifie la clé officielle, la parité des fichiers Firebase AI Logic / tests, exécute les tests proxy Node.js (11) et les tests unitaires/Robolectric (54), compile et vérifie la signature/le package de l'APK Debug (`ya-fatou-ai-debug-apk`), et génère un APK Release signé (`ya-fatou-ai-release-apk`) lorsque les secrets `KEYSTORE_BASE64`, `STORE_PASSWORD` et `KEY_PASSWORD` sont configurés. Puis il supprime `app/google-services.json` restauré en fin de job.
