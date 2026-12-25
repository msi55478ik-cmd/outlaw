# Plan — OpenMausBot natif pour Android (« Maus »)

9 novembre 2026. Étude seulement : aucun code d'appli, aucune compilation.
Sources lues : dépôt `milind-soni/OpenMausBot` au commit `542f8e55` (10 nov. 04:24 +0530, `package.json` en **0.1.151**), clone partiel dans `/tmp/fam` (effacé à la fin) ; `inspi/OPENMAUSBOT_ANALYSE.md` (commit `d602f986`, 0.1.144) ; `inspi/BIBLE_REF/BIBLE_REF.md` ; le code d'Outlaw `work/v027` (lecture seule).

## Verdict en une phrase
**Faisable.** On garde le serveur MausBot tel quel (Node dans le Linux du téléphone, déjà fait dans Outlaw), on jette la WebView et on écrit une vraie appli Compose qui parle au serveur par les mêmes routes que leur appli iPhone. Le plus gros risque : la mémoire d'un téléphone de 4 Go quand un moteur (Claude Code, Codex…) tourne à côté du serveur.

---

## 1. Ce qu'est OpenMausBot, vu du code

| Morceau | Où | Ce qu'il fait |
|---|---|---|
| Serveur « harnais » | `server/` (≈ 230 000 lignes TypeScript, Node ≥ 24) | possède tous les bots, fils, salons, validations, routines, mémoire ; écoute **seulement** `127.0.0.1:8799` ; HTTP + flux d'événements (SSE) ; données en SQLite dans `~/.openmausbot` |
| Moteurs | `server/drivers/` | un pilote par CLI : Claude Code (stream-json), Codex (app-server JSON-RPC), ACP (Gemini, OpenCode, Cursor…), Antigravity, Pi, Grok, et une boucle maison pour les API compatibles OpenAI |
| Interface web | `src/` (React, 594 composants, 18 langues) | l'appli de bureau et le navigateur |
| Bureau | `electron/` | coque macOS / Windows / Ubuntu |
| Compagnon | `companion/` | petit serveur à côté du harnais : le téléphone appairé passe par lui, avec une **liste blanche de 100 routes** (`companion/src/routes.ts`) |
| Appli iPhone / APK Android | **pas dans le dépôt** | clients natifs fermés, décrits dans `docs/ios-companion.md` |
| `enterprise/` | licence propriétaire | **on n'y touche pas**, ni en lecture pour copier |

### Pourquoi leur appli téléphone n'est qu'une télécommande
`docs/ios-companion.md` le dit en toutes lettres : « The iOS app is a thin, native client for the OpenMausBot instance running on your Mac. The Mac remains the only machine that persists agent processes, credentials, SQLite data, transcripts, and computers. » Le téléphone scanne un QR, parle au compagnon par le Wi-Fi, Tailscale ou leur relais payant, et s'arrête dès que le Mac dort. L'appli web « installée » (`docs/phone-web-app.md`) n'est que l'interface web, sans hors-ligne ni notifications.

**Notre différence** : chez nous, le téléphone **est** le Mac. Le serveur tourne dans le Linux d'Outlaw sur le téléphone, et l'appli native lui parle en local. Plus besoin de compagnon, de QR ni de Wi-Fi.

### Ce qui doit tourner sur le téléphone
| Pièce | Choix | Pourquoi |
|---|---|---|
| Serveur MausBot | **Node 24 + paquet npm `openmausbot` dans le PRoot Ubuntu 24.04 arm64, tel quel** | 230 000 lignes : on ne réécrit pas ça. Outlaw le fait déjà (`runtime/mausbot/` : 0.1.144, téléchargements épinglés sha256, port 8799 verrouillé, patch `SERVICE_ALLOW`) |
| Moteurs CLI | **installeur d'Outlaw** (Claude Code, Codex, Gemini, OpenCode, Cursor, Copilot…) dans le même PRoot | MausBot n'utilise que les moteurs présents dans son Linux (`OPENMAUSBOT_ANALYSE.md` §11.4) |
| Interface | **Compose natif** (réécrit) | la WebView actuelle n'est ni native, ni adaptée au 360 dp, ni reliée aux notifications |
| Compagnon | **non** | il sert à sortir du loopback ; nous restons en loopback |

### Comment l'appli native parle au serveur
Documenté dans `docs/self-hosting.md` (lu) : « Native clients (CLI, scripts) send the token as `Authorization: Bearer …` and take a 5-minute ticket from `POST /api/auth/stream-ticket` for the event stream […] `GET /api/events?ticket=…` ». Et `GET /.well-known/openmausbot/environment` donne la version et les capacités.
- Jeton : obtenu une fois par le lien d'appairage à usage unique qu'Outlaw sait déjà faire (`MausBotServeSpec.pairUrl`), portée **admin** (pas `--phone` : le téléphone est le propriétaire). Rangé dans le Keystore Android, jamais affiché.
- Routes : on prend **exactement** la liste blanche du compagnon (100 routes, celles dont leur appli iPhone a besoin) : `GET /api/bots`, `POST /api/bots/{id}/messages`, `/respond`, `/interrupt`, `/queue/{id}/steer`, `/read`, `GET /api/threads/{id}/messages` (paginé), `/api/groups/*`, `/api/bots/{id}/tasks`, `/api/routines`, `/api/connectors/*`, `/api/bots/{id}/secret-cards/*`, `/api/attachments`, `/api/search`, `/api/team-map`, `/api/instances`, `/api/config`, `/api/events`… C'est notre contrat d'API ; tout le reste du serveur reste caché.

## 2. Coût réel sur un téléphone de 4 Go (itel P55+)

| Poste | Disque | Mémoire | Source |
|---|---|---|---|
| Linux de base (Ubuntu 24.04, « Core ») | 74 Mo à télécharger, 398 Mo installés | — | `RuntimeInstaller.kt` (CORE_BUNDLE_NOBLE) |
| Node 24 + MausBot | 76 Mo à télécharger, ≈ 195 Mo installés | serveur : **non mesuré sur téléphone** ; un exemple de leur doc montre 300 Mo (`rssBytes: 314572800`, exemple d'API, pas une mesure) | `MausBotSpec.kt` ; `docs/cloud-pro.md` |
| Claude Code | 75 Mo à télécharger, 215 Mo installés | ≈ 250–450 Mo par moteur chaud avec ses MCP | `RuntimeInstaller.kt` ; `session-idle.ts` cité dans l'analyse |
| Autre moteur (OpenCode, Codex…) | 30–180 Mo selon le moteur | OpenCode mesuré **361 Mo seul, 623 Mo avec 6 MCP** ; leur estimation par défaut : **700 Mo** par moteur | `docs/cloud-pro.md` (lu) |
| Appli Compose | ≈ 15–25 Mo d'APK | ≈ 100–150 Mo (estimation, comme Outlaw) | non vérifié |

**Total réaliste** : ≈ 0,9 à 1,1 Go de disque pour Linux + MausBot + un moteur ; en mémoire, ≈ 0,7 à 1 Go pendant qu'un moteur travaille. Sur un 4 Go où Android garde déjà ≈ 2 Go, **un seul moteur chaud à la fois**. Si Outlaw est installé, le Linux et les moteurs doivent être **partagés** (voir §4), sinon on paie le disque deux fois.

## 3. Décisions

### 3a. Ce qu'on reprend tel quel / ce qu'on réécrit
| Pièce | Décision | Raison |
|---|---|---|
| Serveur Node `openmausbot` (npm) | **tel quel**, version épinglée (monter de 0.1.144 à 0.1.151 en M1, refaire les sha256 et le patch) | c'est le cœur, Apache-2.0 ; un fork serait ingérable |
| Patch de sécurité Outlaw (`MausBotPatch.kt`, `OMB_LOOPBACK_TRUST=service`, nonce) | **tel quel**, déplacé dans le module partagé | déjà vérifié par sha256 |
| Interface React `src/` | **réécrite en Compose** | WebView = pas natif, pas 360 dp, pas RTL propre |
| Cartes du chat (`ApprovalCard`, `AskCard`, `QuestionCard`, `SecretRequestCard`, `ConnectorCard`…) | **réécrites en Compose**, même sens, nos mots | ce sont les écrans qui comptent le plus |
| Textes d'interface | **réécrits** dans nos 7 langues (fr, en, es, ar, hi, ru, zh) | leurs 18 langues sont pour le web ; ton différent |
| Mascottes, avatars-flèches générés | **non** | règle Outlaw : pas de mascotte. Avatar = initiale dans un rond bleu |
| Compagnon, relais cloud, `cloudflare/`, Electron | **non** | inutiles quand le téléphone est l'hôte |
| `enterprise/` | **interdit** | licence propriétaire |

### 3b. Moteur partagé (avec Outlaw)
Aujourd'hui tout est dans un seul module `:app` (namespace `com.jarves.mh`). Le dossier `runtime/` fait 93 fichiers et 21 162 lignes, mais il importe `ui` (15 imports) et `hooks` (14) : on ne peut pas le copier tel quel.
- **Décision** : dans le même dépôt Outlaw, créer un module bibliothèque **`:engine`** (Linux PRoot, installeur de moteurs, ponts Claude / ACP / Codex, coffre de clés, MausBot) et deux applis **`:maus`** et **`:buzz`** à côté de `:app`. Même Gradle, même verrou `/tmp/outlaw-gradle.lock`, mêmes versions.
- Le découpage se fait **après** la boucle design de la 0.2.7, sur une branche à part, sans toucher l'historique de `v027`.
- **Un seul Linux pour la famille** : `:engine` installe le Linux dans le dossier d'**une** appli « hôte » et les autres y accèdent par un `ContentProvider` signé (permission `signature`, donc seulement nos applis signées avec la même clé). Si Outlaw n'est pas installé, Maus installe son propre Linux. **À prouver en M2** : PRoot doit pouvoir exécuter des fichiers d'une autre appli (voir risques) ; sinon chaque appli a son Linux et on l'affiche clairement à l'installation.
- **Écran natif « Moteurs »** (nouveau, dans `:engine`, utilisé par les 3 applis) : une ligne par moteur (nom humain, une phrase, taille), bouton « Installer » / « Mettre à jour » / « Retirer », barre de progression calme, « Se connecter » qui ouvre la connexion du moteur. Aucune commande, aucun chemin, aucun nom de paquet.

### 3c. Identifiant et signature
- `applicationId` : **`ci.outlaw.maus`** (Outlaw est `ci.outlaw.harness`, lu dans `brand.properties`). Namespace du code : `ci.outlaw.maus` (nouveau code), `:engine` garde `com.jarves.mh.engine` pour limiter le diff.
- Nom affiché : « Maus » provisoire (à confirmer avec Guest ; « MausBot » est leur marque, voir risque 7).
- **Même clé de signature qu'Outlaw** (`hciRelease` et `upload` dans `app/build.gradle.kts`, lus depuis `keystore.properties`) : obligatoire pour la permission `signature` du Linux partagé et pour les mises à jour.
- `minSdk 28`, `arm64-v8a` seulement, comme Outlaw.

## 4. Écrans à faire (Compose, 360 × 806 dp)

Règles Outlaw partout : bleu NASA **#0B3D91** en clair (texte d'accent #105BD8), **#8BA6CA** en sombre ; surfaces blanches / grises, filets fins ; casse de phrase ; icônes Lucide ; cibles **48 dp** ; contraste AA ; **7 langues + arabe en miroir** ; **aucune machinerie visible** (pas de durée, pas de nom d'outil ou de modèle dans le fil, pas d'erreur brute, pas de monospace, pas de puce de mode) ; pas de mascotte ; pas de « Bientôt » ni de bouton mort.

| # | Écran | Ce qu'il montre | Captures BIBLE_REF à copier |
|---|---|---|---|
| 1 | Premier lancement | « Je prépare ton espace » (une phrase, une barre), puis « Choisis un moteur » | `buzz/010` (tuiles de moteurs, ADAPT), `grokbot/222` |
| 2 | Moteurs (installeur) | une ligne par CLI : nom, phrase, taille, Installer / Se connecter | `buzz/119`, `buzz/120` (sans badges techniques), `hermes/036` |
| 3 | Bots (accueil) | liste : initiale ronde, nom, rôle en gris (« Chercheur »), une ligne d'aperçu, « Il te faut » en tête | `mausbot/102`, `rerun/101`, `hermes/002`, `hermes/099` |
| 4 | Chat avec un bot | bulles douces pour toi, texte pleine largeur pour le bot, champ avec choix du modèle en petit, une ligne calme repliée pendant le travail | `mausbot/103`, `hermes/100`, `claude/207`, `chatgpt/209` |
| 5 | Carte de validation | l'objet (e-mail, achat, commande) + Refuser / Autoriser ; jamais « Toujours autoriser cet outil » | `mausbot/103`, `mausbot/106`, `muse/201`, `muse/207`, `rerun/105` |
| 6 | Carte de question | question + 2–4 choix en pilules | `claude/203`, `grokbot/213` |
| 7 | Carte secrète | « Colle ta clé ici, le bot ne la voit jamais » | `muse/217`, `grokbot/207` |
| 8 | Feuille « En cours » | « Il te faut » puis « Au travail », une phrase par bot ; pilule globale en bas « Scout a besoin de toi · 1 autre » | `mausbot/101`, `mausbot/104`, `buzz/054`, `rerun/101` |
| 9 | Boîte « À traiter » | questions, validations, échecs, résultats de routines | `buzz/148`, `buzz/904`, `muse/202` |
| 10 | Salons (groupes) | liste de salons, fil à plusieurs bots, @mention en pastille | `buzz/145`, `buzz/147`, `buzz/041`, `mausbot/102` |
| 11 | Fiche du bot | rond + nom + rôle, instructions, moteur (nom humain), mémoire, routines, connexions | `hermes/001`, `hermes/024`, `buzz/086` |
| 12 | Créer un bot | nom, rôle, instructions, moteur | `buzz/082`, `hermes/096` |
| 13 | Feuille du modèle | réglette de réflexion, 3 pilules | `hermes/005`, `hermes/010`, `hermes/101` |
| 14 | Routines | liste « Chaque matin à 8 h · Brief du jour », interrupteur | `muse/209`, `muse/224` |
| 15 | Connexions | une ligne par appli, « Connecter » | `grokbot/215`, `hermes/030` |
| 16 | Réglages | cartes groupées : Moteurs, Sécurité, Apparence, Notifications, Stockage, À propos & licences | `hermes/063`, `hermes/098`, `chatgpt/207` |
| 17 | Visionneuse | images / pages produites, « 1 sur 2 », partager | `hermes/104` |

**Machinerie à cacher, propre à MausBot** : leurs « live-steps » (une ligne par outil), le nom du moteur dans les fils, les niveaux « Full access / Ask » en pastille, `resumeCursors`, la jauge d'usage dans le fil. Tout ça va dans la fiche du bot ou dans Réglages > Avancé.

## 5. Jalons (chaque ligne se teste)

### M0 — socle commun (une fois pour Maus et Buzz)
1. Module `:engine` extrait d'Outlaw (Linux PRoot, installeur, ponts moteurs, coffre, MausBot), sur une branche à part, après la boucle design 0.2.7. *Test* : Outlaw compile, sa suite de tests est verte, ses captures Roborazzi ne bougent pas.
2. Squelette `:maus` et `:buzz` : thème NASA, 7 langues, RTL, police, icônes Lucide partagés dans un petit module `:design`. *Test* : capture d'un écran vide en clair, sombre et arabe.

### M1 — l'appli s'ouvre et on parle à un bot
1. L'APK `ci.outlaw.maus` s'installe à côté d'Outlaw, signé avec la même clé ; icône et nom propres. *Test* : `apksigner verify --print-certs` donne la même empreinte qu'Outlaw.
2. Premier lancement : installe le Linux (si absent) puis Node + MausBot **0.1.151** épinglés, avec reprise sur coupure. *Test* : couper le réseau à 50 %, relancer, l'installation reprend sans tout re-télécharger.
3. Le serveur démarre en service au premier plan, loopback seulement. *Test* : `curl` depuis une autre appli sans jeton est refusé ; `/.well-known/openmausbot/environment` répond avec la bonne version.
4. Appairage automatique : jeton Bearer en Keystore, ticket de flux, `GET /api/events` ouvert. *Test* : tuer l'appli, relancer, reconnexion sans nouvel appairage.
5. Écran Bots : liste réelle depuis `GET /api/bots`. *Test* : un bot créé côté serveur apparaît en moins de 2 s.
6. Chat : envoyer (`POST /api/bots/{id}/messages`), recevoir la réponse en flux, arrêter (`/interrupt`), réorienter pendant le travail (`/queue/{id}/steer`). Une seule ligne calme pendant le travail, aucune durée. *Test* : capture Roborazzi clair / sombre / arabe ; aucune chaîne d'outil visible.
7. Moteur utilisé en M1 : une API compatible OpenAI avec la clé de l'utilisateur (boucle maison de MausBot), pour ne pas dépendre de M2. *Test* : une question simple reçoit une réponse.

### M2 — installer les CLI
1. Écran Moteurs : installer / mettre à jour / retirer Claude Code, Codex, Gemini, OpenCode. *Test* : installer Claude Code puis le voir proposé dans « Créer un bot ».
2. Connexion du moteur (compte ou clé) depuis l'appli, sans terminal. *Test* : un bot Claude Code répond.
3. Linux partagé avec Outlaw quand il est présent. *Test* : avec Outlaw installé, Maus n'ajoute que ≈ 200 Mo ; sans Outlaw, Maus installe le sien.
4. Garde mémoire : un seul moteur chaud, arrêt du moteur inactif après 2 min, refus poli d'en lancer un deuxième si la mémoire libre < 700 Mo. *Test* : lancer deux bots lourds à la fois ; le second attend avec « J'attends qu'il y ait de la place » et part tout seul.

### M3 — validations, questions et secrets en natif
Cartes Validation / Question / Secret / Connexion ; notifications Android avec Refuser / Autoriser ; empreinte pour les validations sensibles ; secrets reliés au coffre d'Outlaw. *Test* : une validation arrive en notification écran éteint et s'accepte sans ouvrir l'appli.

### M4 — salons, boîte « À traiter », feuille « En cours »
Groupes, @mentions, pilule globale « Scout a besoin de toi », boîte unique. *Test* : 3 bots dans un salon, une question de l'un remonte en tête de la boîte.

### M5 — arrière-plan : routines et reprise
Service tenu par WorkManager + service au premier plan pendant une routine ; brief du matin ; reprise après redémarrage du téléphone sans refaire une action déjà faite (le runtime de jobs de MausBot le gère). *Test* : routine 8 h qui tourne écran éteint ; reboot pendant un tour → pas de double envoi.

### M6 — finition et sortie
Boucle design avec le juge (même brief qu'Outlaw, ≥ 9 deux fois de suite), écran Licences, F-Droid / Play interne.

## 6. Risques
1. **Mémoire (le plus gros)** : serveur Node + un moteur ≈ 0,7–1 Go ; le système Android peut tuer le Linux. Parade : service au premier plan, garde « un seul moteur chaud », mesure réelle sur l'itel en M1 avant d'aller plus loin. Leur garde mémoire n'est active que sur un « Cloud home » ; il faudra peut-être un petit patch épinglé pour l'activer chez nous.
2. **Mises à jour de MausBot** : une version npm presque par jour (0.1.115 → 0.1.151 en trois semaines). Le patch `SERVICE_ALLOW` est vérifié par sha256 et casse à chaque version. Parade : on épingle une version, on ne monte qu'après un test complet.
3. **Contrat d'API non stable** : les routes du compagnon peuvent changer. Parade : on lit `routes.ts` à chaque montée de version et on garde des tests de contrat.
4. **Linux partagé entre applis** : PRoot et SELinux peuvent refuser d'exécuter des fichiers d'une autre appli. Si c'est le cas, chaque appli a son Linux (≈ +400 Mo).
5. **Pas de bac à sable** : bubblewrap n'existe pas dans PRoot ; les moteurs tournent sans la « box » de MausBot. Parade : approbations en mode « Demander » par défaut pour l'envoi, le paiement et la suppression.
6. **Fonctions de bureau absentes** : VM locale (Docker), contrôle de l'ordinateur, Chrome géré. On les cache ; on ne montre pas d'écran vide « indisponible ».
7. **Nom et marque** : la licence Apache (article 6) ne donne aucun droit sur le nom « MausBot ». Le nom de l'appli doit rester à nous (« Maus » est proche : à valider avec Guest, ou choisir un nom Outlaw, par ex. « Outlaw Équipe »). Le texte « basé sur OpenMausBot » est permis dans À propos.
8. **Licence** : ne jamais copier un fichier de `enterprise/` ; vérifier que l'édition « oss » démarre sans lui (le serveur répond `{"edition":"oss"}`).

## 7. Licence et NOTICE
- OpenMausBot : **Apache-2.0** (fichier `LICENSE` ; `LICENSING.md` lu), sauf `enterprise/` (licence OpenMausBot Enterprise, **exclu**).
- À ajouter dans `THIRD_PARTY_NOTICES` et dans l'écran Licences de l'appli :

```
OpenMausBot — serveur harnais (paquet npm openmausbot, téléchargé et lancé sans modification sauf le patch de sécurité listé)
  Source:  https://github.com/milind-soni/OpenMausBot (commit 542f8e55, paquet 0.1.151)
  Dans Maus: téléchargé au premier lancement ; patch dans engine/mausbot/MausBotPatch.kt ; cartes et écrans réécrits en Kotlin
  Licence: Apache License 2.0 — Full text: assets/licenses/Apache-2.0.txt
  NOTICE (reproduit tel quel) :
    | OpenMausBot
    | Copyright 2026 Milind Soni and OpenMausBot contributors
    |
    | OpenMausBot was relicensed from the MIT License to the Apache License,
    | Version 2.0, with the consent of all contributors whose copyright was
    | incorporated before the transition.
    |
    | The Google Antigravity ACP integration adapts release, installation, profile,
    | authentication, and runtime temporary-folder behavior from T3 Code, Copyright
    | 2026 T3 Tools Inc., used under the MIT License (third_party/t3-code/LICENSE).
  Exclu: enterprise/ (OpenMausBot Enterprise License) — rien n'en est copié ni lancé.
```
- Node.js : licence MIT (déjà dans Outlaw, `node-v24.22.0-linux-arm64/LICENSE` gardé).
- Les fichiers portés en Kotlin gardent en tête : « Adapted from OpenMausBot (Apache-2.0), <fichier source> ».
