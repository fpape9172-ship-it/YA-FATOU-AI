# YA FATOU AI — Cloudflare Image Worker (Choix B)

Ce Worker Cloudflare sécurise exclusivement **Studio Images** de YA FATOU AI sur le modèle gratuit unifié **`@cf/black-forest-labs/flux-2-klein-4b`** (Texte → Image et Image → Image), sans clé API dans l’APK ni facturation.

## Protections intégrées
- Vérification cryptographique **RS256** des jetons **Firebase App Check** (`https://firebaseappcheck.googleapis.com/v1/jwks`) avec cache et rafraîchissement automatique sur rotation `kid`.
- Validation stricte des claims : `alg=RS256`, `typ=JWT`, `iss`, `aud`, `sub` (App ID exact `1:37163148679:android:a07182ccbdf8f08fbbdf22`), `exp`, `nbf`, `iat`, `jti`.
- **Durable Object SQLite** (plan Workers Free) assurant de façon atomique :
  - Anti-rejeu (`jti` à usage unique)
  - Verrou anti-requêtes simultanées par appareil (TTL 75 s)
  - Limite de **5 opérations / jour UTC / appareil** (`X-YaFatou-Device-Id`)
  - Garde-fou secondaire de **15 opérations / jour UTC / empreinte IP** (hash SHA-256 journalier, aucune IP brute stockée)
  - Plafond global de **9 000 Neurons / jour UTC** (marge de 1 000 Neurons sous le quota gratuit Cloudflare de 10 000)
- Validation des fichiers par **magic bytes** (JPEG, PNG, WebP) et plafond **1,5 Mo** avant mise en mémoire.
- Requêtes `multipart/form-data` conformes au schéma officiel Cloudflare pour `@cf/black-forest-labs/flux-2-klein-4b` (aucun paramètre `steps`).

## Tests locaux (sans compte Cloudflare)
```bash
cd cloudflare-image-worker
npm test
```

## Étapes manuelles avant le déploiement (non exécutées automatiquement)
1. Créer un compte **Cloudflare** gratuit (plan **Free**, **sans carte bancaire** ni abonnement Workers Paid).
2. Vérifier que **Workers AI** et **Durable Objects (SQLite)** sont accessibles sur le plan gratuit.
3. Sur votre poste local, installer Wrangler (`npm install -g wrangler`) puis exécuter :
   ```bash
   wrangler login
   cd cloudflare-image-worker
   wrangler deploy
   ```
4. Copier l’URL HTTPS générée (`https://yafatou-ai-image-worker.<sous-domaine>.workers.dev`).
5. Renseigner cette URL (sans `/` final) dans `app/src/main/res/values/strings.xml` :
   ```xml
   <string name="cloudflare_image_worker_url" translatable="false">https://yafatou-ai-image-worker.VOTRE_SOUS_DOMAINE.workers.dev</string>
   ```
6. Recompiler l’APK **Release signé** (avec reCAPTCHA Enterprise actif) puis effectuer un test réel `HTTP 200` :
   - `GET <url>/health` → `200 OK`
   - Texte → Image depuis Studio Images
   - Image → Image via Galerie et Caméra
   - 6e tentative du jour → `429 DEVICE_DAILY_LIMIT`
   - Vérification de la consommation dans le tableau de bord Cloudflare Workers AI.

## Note importante
Tant que `cloudflare_image_worker_url` est vide, Studio Images affiche un message français clair indiquant que le service Cloudflare n’est pas encore configuré, sans basculer silencieusement vers Gemini Spark.
