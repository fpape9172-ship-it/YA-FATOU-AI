# YA FATOU AI — Guide Final Wave Business (`FALL BUSINESS`) & APK Release

## 1. Configuration Premium (Wave Business uniquement)

- **Bénéficiaire** : `FALL BUSINESS`
- **Identifiant marchand Wave** : `M_sn_1EflkmOAk_LN`
- **Moyen de paiement actif** : **Wave Business Checkout API uniquement** (Orange Money retiré temporairement)
- **Tarifs autoritatifs côté serveur** :
  - **Mensuel** : `2 500 FCFA` (30 jours)
  - **Annuel** : `24 000 FCFA` (365 jours, −20 %)
- **Zéro code PIN** : aucun code PIN Wave n'est demandé, lu ni stocké par l'application ou le backend.
- **Accès invité gratuit préservé** : utilisable sans inscription obligatoire (Chat 25 msg/j, Docs/Photos 5/j, Images IA 2/j ; Études, Code, Web, Voix et Traduction inclus).
- **Isolation multi-utilisateurs** : chaque compte Google lit uniquement ses propres conversations, favoris, recherches, abonnement et transactions (`firestore.rules` + vérification ownership dans le backend).

> **Note importante sur le lien Wave fixe (`?amount=3000`)** : `https://pay.wave.com/m/M_sn_1EflkmOAk_LN/c/sn/?amount=3000` est un lien statique sans `client_reference` ni webhook signé. Il ne permet pas de vérifier automatiquement des paiements de **2 500 FCFA** ou **24 000 FCFA**. L'activation automatique utilise exclusivement l'API officielle **Wave Business Checkout** (`POST /v1/checkout/sessions` + webhook HMAC-SHA256 `Wave-Signature` + double contrôle `GET /v1/checkout/sessions/:id`).

---

## 2. Déployer le backend sécurisé (`/backend`) en HTTPS

Depuis un poste équipé de `gcloud` connecté au projet GCP `gen-lang-client-0373461867` :

```bash
gcloud run deploy ya-fatou-payments \
  --source ./backend \
  --region europe-west1 \
  --allow-unauthenticated \
  --set-env-vars "BENEFICIARY_NAME=FALL BUSINESS,WAVE_MERCHANT_ID=M_sn_1EflkmOAk_LN,FIREBASE_PROJECT_ID=gen-lang-client-0373461867,FIRESTORE_DATABASE_ID=ai-studio-android-yafatoua-2ba93bfb-d59c-4720-95c2-f7e628385941"
```

### Secrets serveur à configurer (Secret Manager — jamais dans l'APK ni Git)
| Variable | Rôle |
| --- | --- |
| `PUBLIC_BASE_URL` | URL HTTPS publique retournée par Cloud Run |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | Compte de service Firebase Admin (ou `GOOGLE_APPLICATION_CREDENTIALS`) |
| `WAVE_API_KEY` | Clé API secrète Wave Business (`FALL BUSINESS`) |
| `WAVE_WEBHOOK_SECRET` | Secret HMAC-SHA256 pour vérifier l'en-tête `Wave-Signature` |

### Webhook Wave Business à déclarer
- **URL** : `POST https://<VOTRE_BACKEND>/api/webhooks/wave`
- **Événements** : `checkout.session.completed`, `checkout.session.payment_failed`

### Vérification santé
```bash
curl https://<VOTRE_BACKEND>/health
```
`storeConfigured` et `providers.WAVE` doivent être à `true`.

---

## 3. Secrets GitHub Actions (APK Release signée)

Dans **GitHub → `fpape9172-ship-it/YA-FATOU-AI` → Settings → Secrets and variables → Actions** :
- `GOOGLE_SERVICES_JSON` *(recommandé)* : contenu JSON brut complet du vrai `app/google-services.json` (5 832 octets, 5 clients dont `com.aistudio.yafatouai.x9k4mv` et le SHA-1 officiel)
- `GOOGLE_SERVICES_JSON_BASE64` *(optionnel, secours)* : même fichier encodé en Base64 sur une seule ligne (7 776 caractères)
- `PAYMENT_BACKEND_URL` : URL HTTPS publique Cloud Run (injectée dans `BuildConfig.PAYMENT_BACKEND_URL`)
- `KEYSTORE_BASE64` : `my-upload-key.jks` encodé en Base64 (alias `upload`)
- `STORE_PASSWORD` / `KEY_PASSWORD` : mots de passe du keystore Release
- `DEBUG_KEYSTORE_BASE64` *(optionnel)* : keystore Debug officiel encodé en Base64

---

## 4. État réel vérifié dans ce bac à sable

- **Déployé réellement** : `firestore.rules` sur le projet Firebase `gen-lang-client-0373461867` (droits Premium et transactions en lecture seule client).
- **Vérifié par tests réels** :
  - Backend Wave Business uniquement (`node --test backend/test/backend.test.js`) : HMAC, rejet `ORANGE_MONEY` (400), rejet PIN (400), 503 sans clés, montant exact XOF, idempotence anti-double activation, isolation multi-utilisateurs.
  - Règles Firestore en émulateur (`firestore.test.js`).
  - Suite Android unitaire & Robolectric (`testDebugUnitTest`), compilation Release (`compileReleaseKotlin`), Android Lint (`lintDebug`, `lintVitalAnalyzeRelease`) et APK Debug signé v2.
- **Restant à exécuter hors bac à sable (accès externes absents)** :
  1. Déploiement Cloud Run (`gcloud`/`docker` non présents ici).
  2. Clés marchandes réelles **Wave Business** (`WAVE_API_KEY`, `WAVE_WEBHOOK_SECRET`) et `FIREBASE_SERVICE_ACCOUNT_JSON`.
  3. Signature **Release** (`my-upload-key.jks`, `STORE_PASSWORD`, `KEY_PASSWORD`).
  4. Tests sur téléphones physiques Android 13, 14 et 15 (paiement Wave réel + App Check + Gemini en réseau 3G/4G/Wi-Fi).
