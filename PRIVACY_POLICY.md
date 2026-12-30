# Politique de confidentialité — YA FATOU AI

Dernière mise à jour : 30 décembre 2026  
Application Android : `com.aistudio.yafatouai.x9k4mv`

## 1. Principe général et accès invité
YA FATOU AI fonctionne **sans compte obligatoire** et ne demande aucune clé API Gemini personnelle. L’application ne vend ni ne loue aucune donnée personnelle. L’accès gratuit est soutenu par une bannière publicitaire Google AdMob sur l’écran principal dans le respect du consentement UMP et de la classification tout public (G).

## 2. Données traitées selon les fonctionnalités utilisées
- **Intelligence artificielle (Gemini via Firebase AI Logic)** : lorsque vous envoyez une question ou demandez une génération de texte/image, le contenu de la requête, l’historique récent de la conversation active et l’éventuelle pièce jointe choisie sont transmis en **HTTPS chiffré** vers les serveurs sécurisés de Google / Firebase (`firebasevertexai.googleapis.com`) uniquement pour produire votre réponse.
- **Caméra (`CAMERA`)** : utilisée uniquement lorsque vous touchez l’option photo pour capturer une image à analyser. Les clichés temporaires sont stockés dans le cache privé de l’application (`cache/camera_photos/`), partagés via un `FileProvider` non exporté et jamais lus en arrière-plan.
- **Galerie, sélecteur de documents et partage d’images** : l’application utilise les sélecteurs système Android (`PickVisualMedia` / `OpenDocument` / `CreateDocument`) sans demander de permission d’accès global au stockage ni à toute votre galerie. Seuls les fichiers explicitement sélectionnés (limite de 18–20 Mo) sont lus. Lors du partage d’une image générée, un fichier temporaire PNG est écrit dans `cache/shared_images/` et partagé uniquement avec l’application cible choisie via `FileProvider`.
- **Microphone et synthèse vocale (`RECORD_AUDIO`)** : le microphone est activé uniquement pendant votre dictée vocale. La lecture à voix haute (TTS) utilise le moteur vocal de l’appareil.
- **Recherche Web optionnelle** : lorsqu’elle est activée par l’utilisateur, la requête texte est envoyée en HTTPS à DuckDuckGo HTML (`html.duckduckgo.com`) et/ou Wikipédia (`wikipedia.org`) pour enrichir la réponse avec des sources citées.
- **Stockage local** : vos conversations, favoris, historiques de recherche et préférences (langue, niveau, thème, mode de raisonnement) sont enregistrés localement sur votre téléphone via Android Room et DataStore.
- **Publicité et consentement (Google AdMob / UMP)** : une bannière adaptative Google AdMob peut être affichée sous l’en-tête de l’écran principal hors chargement critique et hors erreur. Le SDK Google UMP gère votre consentement lorsque la réglementation l’exige. Les annonces sont filtrées en classification tout public (`G`) et le profil scolaire Collège active le traitement adapté aux mineurs afin de limiter la personnalisation publicitaire.

## 3. Sécurité, Firebase App Check et données techniques
Pour protéger le service contre les abus automatisés et les accès non autorisés, YA FATOU AI utilise **Firebase App Check avec reCAPTCHA Enterprise (Fraud Defense)** (`firebaseappcheck.googleapis.com`). Des données techniques limitées (identifiant d’installation Firebase, nom du package, empreinte de signature de l’application, signaux d’intégrité et jetons d’attestation éphémères) sont échangées en HTTPS avec Google.  
Toutes les communications réseau de l’application sont **strictement chiffrées (HTTPS uniquement)**. Les clés et jetons techniques sont masqués dans les journaux de diagnostic.

## 4. Sauvegarde Android
Les règles de sauvegarde Android incluent uniquement la base locale des conversations (`database/`) et les préférences (`file/datastore/`). Les fichiers temporaires (`cache/camera_photos/`, `cache/shared_images/`) et les préférences techniques App Check / Firebase (`sharedpref/`) sont **exclus de la sauvegarde**.

## 5. Conservation, suppression et droits des utilisateurs
- Vous pouvez supprimer vos conversations, favoris et historiques directement depuis l’application.
- La désinstallation de l’application ou l’effacement des données dans les paramètres Android supprime définitivement toutes les données locales.
- Concernant les données traitées par Google / Firebase pour fournir le service IA et la protection anti-abus, consultez la politique de confidentialité de Google : https://policies.google.com/privacy.

## 6. Protection des mineurs
YA FATOU AI est un outil éducatif et d’assistance générale. L’utilisation par les mineurs doit s’effectuer sous la responsabilité d’un parent ou représentant légal.

## 7. Contact
Avant toute publication publique sur Google Play, l’éditeur doit héberger ce document à une adresse HTTPS publique et renseigner une adresse e-mail de support dédiée dans la fiche Google Play Console ainsi que dans le formulaire *Data Safety*.
