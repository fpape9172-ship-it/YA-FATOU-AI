# YA FATOU AI — Cloudflare Image Worker (Choix B)

Ce Worker Cloudflare sécurise exclusivement **Studio Images** de YA FATOU AI sur le modèle gratuit unifié **`@cf/black-forest-labs/flux-2-klein-4b`** (Texte → Image et Image → Image), sans clé API dans l’APK ni facturation.

## Déploiement 100 % depuis un navigateur (sans PC, sans terminal, sans Wrangler local)

1. Ouvrez [dash.cloudflare.com](https://dash.cloudflare.com) et connectez-vous (ou créez un compte gratuit, **sans carte bancaire**).
2. Allez dans **Workers & Pages** → **Create** → **Import a repository** (onglet **Workers** / **Connect with Git**).
3. Autorisez l’application **Cloudflare Workers and Pages** sur GitHub et sélectionnez le dépôt **`fpape9172-ship-it/YA-FATOU-AI`** (branche **`main`**).
4. Renseignez exactement ces paramètres :
   - **Project / Worker name** : `yafatou-ai-image-worker` *(doit correspondre à `name` dans `wrangler.toml`)*
   - **Root directory** : `cloudflare-image-worker`
   - **Build command** : *(laisser vide)*
   - **Deploy command** : `npx wrangler deploy` *(0 dépendance runtime ; `package-lock.json` inclus pour que `npm ci` réussisse automatiquement)*
   - **Production branch** : `main`
   - *(Recommandé dans Settings → Build → Build watch paths)* Include path : `cloudflare-image-worker/**`
   - *(Optionnel si votre build demande d’ignorer npm)* Build variable : `SKIP_DEPENDENCY_INSTALL` = `true`
5. Touchez **Save and Deploy**.
6. Une fois le déploiement vert, copiez l’URL publique générée :
   `https://yafatou-ai-image-worker.<votre-sous-domaine>.workers.dev`
7. Vérifiez-la dans le navigateur : ouvrez `<URL>/health`. Vous devez voir `"ok": true` et `"model": "@cf/black-forest-labs/flux-2-klein-4b"`.
8. Dans GitHub → dépôt `YA-FATOU-AI` → **Settings** → **Secrets and variables** → **Actions** → onglet **Variables** *(recommandé, ou **Secrets**)* → **New repository variable** :
   - **Name** : `CLOUDFLARE_IMAGE_WORKER_URL`
   - **Value** : `https://yafatou-ai-image-worker.<votre-sous-domaine>.workers.dev` *(sans `/` final)*
9. Relancez le workflow **Actions** (`android-apk.yml`) pour générer les APK **Debug et Release** connectés automatiquement au Worker (aucune édition manuelle de `strings.xml` requise).

## Protections intégrées
- Vérification cryptographique **RS256** des jetons **Firebase App Check** (`https://firebaseappcheck.googleapis.com/v1/jwks`) avec cache et rafraîchissement automatique sur rotation `kid`.
- Validation stricte des claims : `alg=RS256`, `typ=JWT`, `iss`, `aud`, `sub` (App ID exact `1:37163148679:android:a07182ccbdf8f08fbbdf22`), `exp`, `nbf`, `iat`, `jti`.
- **Durable Object SQLite** (`IMAGE_GUARD`, plan Workers Free) assurant de façon atomique :
  - Anti-rejeu (`jti` à usage unique)
  - Verrou anti-requêtes simultanées par appareil (TTL 75 s)
  - Limite de **5 opérations / jour UTC / appareil** (`X-YaFatou-Device-Id`)
  - Garde-fou secondaire de **15 opérations / jour UTC / empreinte IP** (hash SHA-256 journalier, aucune IP brute stockée)
  - Plafond global de **9 000 Neurons / jour UTC** (marge de 1 000 Neurons sous le quota gratuit Cloudflare de 10 000)
- Validation des fichiers par **magic bytes** (JPEG, PNG, WebP) et plafond **1,5 Mo** avant mise en mémoire.
- Requêtes `multipart/form-data` conformes au schéma officiel Cloudflare pour `@cf/black-forest-labs/flux-2-klein-4b` (aucun paramètre `steps`).

## Tests automatisés (exécutés aussi en CI GitHub Actions)
```bash
node --test cloudflare-image-worker/test/worker.test.js
```

## Note importante
Tant que `cloudflare_image_worker_url` (ou la variable GitHub `CLOUDFLARE_IMAGE_WORKER_URL`) est vide, Studio Images affiche **« Service non configuré »** sans basculer silencieusement vers Gemini Spark.
