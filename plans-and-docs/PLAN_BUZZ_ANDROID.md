# Plan — Buzz natif pour Android (« Ruche »)

9 novembre 2026. Étude seulement : aucun code d'appli, aucune compilation.
Sources lues : dépôt `block/buzz` au commit `402bd189` (9 nov. 23:23 UTC), clone partiel dans `/tmp/fam` (effacé à la fin) : `ARCHITECTURE.md`, `VISION_MOBILE.md`, `NOSTR.md`, `mobile/README.md`, `mobile/pubspec.yaml`, la liste de `mobile/lib/`, `crates/buzz-acp/` (README, `base_prompt.md`, liste des sources), `crates/buzz-relay/src/config.rs`, `docker-compose.yml`, `Cargo.toml`. Et `inspi/BIBLE_REF/BIBLE_REF.md` (section Buzz, 158 écrans), le code d'Outlaw `work/v027` (lecture seule).

## Verdict en une phrase
**Faisable, mais pas en portant leur serveur.** Leur relais exige Postgres + Redis + un stockage S3 : quatre services, trop lourds pour un téléphone de 4 Go. On écrit une **petite ruche locale en Kotlin** qui garde leur format (événements Nostr signés, mêmes « kinds »), et on fait tourner les agents avec le moteur partagé d'Outlaw. Le plus gros risque : rester compatible avec un vrai relais Buzz quand on voudra s'y brancher, car leur protocole bouge chaque jour.

---

## 1. Ce qu'est Buzz, vu du code

| Morceau | Où | Ce qu'il fait |
|---|---|---|
| Relais | `crates/buzz-relay` (Rust, Axum) | **seule source de vérité** : tout passe par lui en WebSocket (NIP-01), vérifie les signatures, stocke, diffuse, indexe, lance les workflows |
| Stockage | `buzz-db` (Postgres, `sqlx` postgres seulement), `buzz-pubsub` (Redis : présence, « écrit… », diffusion), `buzz-search` (recherche plein texte Postgres), médias sur S3 (MinIO en local) | `docker-compose.yml` : `postgres:17-alpine`, `redis:7-alpine`, stockage compatible MinIO |
| Protocole | `NOSTR.md`, `buzz-core/src/kind.rs` (127 kinds) | chaque action = un événement signé (secp256k1) : message `9` / `40002`, édition `40003`, réaction `7`, suppression `5`, canal NIP-29 `39000`–`39003`, membres `13534` / `44100`, présence `20001` / `20003`, jobs d'agent `43001`, forum `45001`, workflows `46001`… |
| Harnais d'agents | `crates/buzz-acp` (≈ 58 600 lignes Rust) | écoute les @mentions sur le relais, réveille l'agent par **ACP** sur stdio (Goose, Codex via `codex-acp`, Claude Code via `claude-agent-acp`), l'agent répond avec la CLI `buzz` |
| CLI | `crates/buzz-cli` | commandes de l'agent : envoyer, réagir, lire un fil… (HTTP : `/query`, `/events`, `/count`, `/api/*`, `/media/*`) |
| Bureau | `desktop/` (Tauri) | va être remplacé par `block/buzz-app` |
| Mobile | `mobile/` (**Flutter**, 674 fichiers Dart ; Android `xyz.block.buzz.mobile`) | client complet, hors-ligne d'abord |

### Pourquoi leur appli Android n'est qu'une télécommande
`VISION_MOBILE.md` veut un client « complet, hors-ligne d'abord », mais il reste un **client d'un relais distant** : sans relais, rien ne marche. Et surtout, **aucun agent ne tourne dans le téléphone** :
- les agents « locaux » tournent sur l'ordinateur, dans `buzz-acp` (README : « A running Buzz relay […] `just relay` starts Docker services ») ;
- les agents « distants » tournent chez Builderlab, leur service hébergé (`mobile/lib/shared/agents/remote_agents.dart` : « Remote agents run on Builderlab, so they exist only in builds with » la connexion Builderlab).
Le téléphone ne fait donc que lire et écrire dans le relais d'un autre.

### Ce qui doit tourner sur le téléphone — trois voies étudiées
| Voie | Ce que ça demande | Verdict |
|---|---|---|
| A. Leur relais Rust dans le Linux PRoot | compiler `buzz-relay` pour aarch64 (gros espace de travail Rust, `sqlx` épinglé sur git) + Postgres 17 + Redis 7 + un stockage S3 + `buzz-acp` ; 4 à 5 processus permanents | **non** : trop de mémoire en continu (≈ 300–500 Mo avant le premier agent, **estimation non mesurée**), quatre services à garder vivants, Android les tue en arrière-plan |
| B. Leur appli Flutter + un relais | Flutter n'est pas Compose ; il faut quand même un relais et Builderlab pour les agents | **non** : pas natif au sens Outlaw, et ne règle pas le problème des agents |
| C. **Ruche locale en Kotlin** | une base SQLite (Room) qui stocke **les mêmes événements signés**, un petit bus en mémoire pour la présence et « écrit… », et un harnais d'agents en Kotlin qui réutilise les ponts ACP / Claude d'Outlaw | **oui** : rien de permanent à part l'appli ; les agents ne coûtent que quand ils travaillent |

**Choix : C.** Garder le format Nostr de Buzz a deux intérêts : on reprend leur modèle sans rien inventer, et plus tard (M5) le téléphone peut **se brancher sur une vraie communauté Buzz** et y servir de « bureau » pour les agents, ce que leur appli mobile ne sait pas faire.

## 2. Coût réel sur un téléphone de 4 Go (itel P55+)

| Poste | Disque | Mémoire | Source |
|---|---|---|---|
| Appli Ruche (Compose + Room + ruche locale) | ≈ 15–25 Mo d'APK, base qui grandit avec les messages | ≈ 120–180 Mo | estimation, non vérifiée |
| Linux de base (Ubuntu 24.04) | 74 Mo à télécharger, 398 Mo installés (partagé avec Outlaw si possible) | — | `RuntimeInstaller.kt` |
| Claude Code | 75 Mo / 215 Mo | ≈ 250–450 Mo chaud | `RuntimeInstaller.kt` ; mesure MausBot citée dans `OPENMAUSBOT_ANALYSE.md` |
| Codex, Gemini, Goose… (par ACP) | 30–180 Mo chacun | OpenCode mesuré 361 Mo seul, 623 Mo avec 6 MCP (`OpenMausBot/docs/cloud-pro.md`) | lu |
| Pont ACP (`claude-agent-acp`, `codex-acp`) | quelques Mo (paquets npm) | ≈ 30–60 Mo (estimation) | non vérifié |

**Total réaliste** : ≈ 0,7 à 0,9 Go de disque avec un moteur ; en mémoire, ≈ 150 Mo au repos et ≈ 0,5 à 0,8 Go quand un agent travaille. C'est **moins que MausBot** (pas de serveur Node permanent). Plusieurs agents dans un salon = **un seul moteur à la fois**, les autres attendent leur tour.

## 3. Décisions

### 3a. Ce qu'on reprend tel quel / ce qu'on réécrit
| Pièce | Décision | Raison |
|---|---|---|
| Format des événements (NIP-01, kinds Buzz, tags `h`, `e`, `p`) | **repris tel quel** | compatibilité future avec un vrai relais |
| Règles du client mobile (`VISION_MOBILE.md`) : hors-ligne d'abord, envoi « en attente / envoyé / échoué », réessai sans doublon, brouillons qui survivent, non-lus | **reprises telles quelles** comme règles de test | elles sont bonnes et écrites |
| Relais Rust, Postgres, Redis, S3 | **non** | trop lourd (voie A) |
| Logique de `buzz-acp` : réveil sur @mention, file par fil, fusion d'un message arrivé pendant le travail, contexte du fil, modèles de session canal / fil / tâche | **réécrite en Kotlin**, d'après leurs textes (`base_prompt.md` 19 Ko, `session_model_*.md`) | le Rust lit un relais ; nous lisons la base locale |
| Consigne système de l'agent (`base_prompt.md`) | **adaptée** : on garde le contrat d'entrée (`<buzz-event>`, `<thread-context>`…), on remplace la CLI `buzz` par des outils MCP de l'appli (envoyer, réagir, lire le fil) | pas de CLI Rust à compiler |
| Interface Flutter (`mobile/lib/`) | **réécrite en Compose**, mêmes écrans, nos couleurs et nos mots | Dart non réutilisable ; règle « natif » |
| Mascottes abeilles, jaune miel, « ruche » hexagonale | **non** | règles Outlaw : pas de mascotte, palette NASA |
| Builderlab, push gateway, huddles audio, workflows YAML, forum, git sur relais | **non en M1–M4** | services hébergés ou fonctions de bureau |
| Signatures secp256k1 | bibliothèque `secp256k1-kmp` d'ACINQ, **Apache-2.0** (lu sur api.github.com le 9 nov.) | leurs paquets sont en Dart / C pour Flutter |

### 3b. Moteur partagé (avec Outlaw)
- Même module **`:engine`** que pour Maus (voir `PLAN_MAUS_ANDROID.md` §3b), dans le dépôt Outlaw, à côté de `:app`, `:maus`, `:buzz`.
- Buzz parle aux moteurs **par ACP**, et Outlaw a déjà tout : `runtime/acp/` (12 fichiers : `AcpClient`, `AcpConnection`, `AcpTurnRunner`, `AcpPermissionGate`, Codex, Gemini…) et le pont Claude (`ClaudeRuntimeBridge`). C'est exactement ce que fait `buzz-acp`, sans le relais.
- Le même **écran natif « Moteurs »** sert aux trois applis.
- Chaque agent a sa clé Nostr, rangée dans le Keystore Android ; la clé n'est jamais affichée (Buzz la floute déjà, `buzz/009`).

### 3c. Identifiant et signature
- `applicationId` : **`ci.outlaw.buzz`** ; namespace du nouveau code `ci.outlaw.buzz`.
- Nom affiché : **pas « Buzz »** (marque de Block ; la licence Apache, article 6, ne donne aucun droit sur le nom). Proposition : « Ruche » ou « Outlaw Salons », à valider avec Guest. « Basé sur Buzz de Block » est permis dans À propos.
- **Même clé de signature qu'Outlaw** (`hciRelease` / `upload`, via `keystore.properties`), pour le Linux partagé (permission `signature`) et les mises à jour.
- `minSdk 28`, `arm64-v8a` seulement.

## 4. Écrans à faire (Compose, 360 × 806 dp)

Règles Outlaw partout : bleu NASA **#0B3D91** en clair (texte d'accent #105BD8), **#8BA6CA** en sombre ; surfaces blanches / grises, filets fins ; casse de phrase ; icônes Lucide ; cibles **48 dp** ; contraste AA ; **7 langues + arabe en miroir** ; **aucune machinerie** (pas de durée, de nom d'outil, de moteur ou de modèle dans le fil, pas d'erreur brute, pas de monospace, pas de « (not installed) ») ; pas de mascotte ; pas de « Bientôt ».

Particularité Buzz : dans les **salons**, messages **sans bulles** façon Slack (avatar, nom en gras, heure grise) ; dans le **tête-à-tête** avec un agent, nos bulles (BIBLE_REF, Buzz « Pour Outlaw » : ADAPT).

| # | Écran | Ce qu'il montre | Captures BIBLE_REF à copier |
|---|---|---|---|
| 1 | Accueil | barre du bas Accueil / Activité / Recherche, bouton rond « + » ; canaux groupés, messages directs | `buzz/901`, `buzz/303`, `buzz/145` |
| 2 | Canal | messages plats, réactions en pastilles, « 3 réponses » + mini-avatars | `buzz/902`, `buzz/053`, `buzz/147`, `buzz/023`, `buzz/301` |
| 3 | Fil (réponses) | plein écran sur téléphone (pas de panneau latéral), séparateur « Nouveau » | `buzz/146`, `buzz/024`, `buzz/025`, `buzz/302` |
| 4 | Champ de saisie | @mention en pastille, liste d'agents qui s'ouvre au « @ », champ qui grandit | `buzz/098`, `buzz/099`, `buzz/047` |
| 5 | « Je l'ai pris » | 👀 posé par l'agent sur ton message, puis ✅ ; appui long : « Honey et Fizz ont réagi avec 👀 » | `buzz/050`, `buzz/053` |
| 6 | Agents au travail | pastille repliée au-dessus du champ ; ouverte, une ligne par agent et « Voir l'activité » (phrases simples) | `buzz/054`, `buzz/055`, `mausbot/104` |
| 7 | Activité | « Il te faut » en tête, puis mentions ; une phrase par ligne | `buzz/148`, `buzz/904`, `rerun/101` |
| 8 | Recherche | onglets Tout / Messages / Canaux / Personnes | `buzz/149`, `buzz/905` |
| 9 | Agents | grille 2 colonnes : rond + nom + point « en ligne », carte « + » ; sans nom de modèle | `buzz/075`, `buzz/101` (sans mascottes), `grokbot/201` |
| 10 | Créer / modifier un agent | rond, nom, instructions, moteur (nom humain) replié en « Avancé » | `buzz/082`, `buzz/079`, `buzz/084` |
| 11 | Fiche de l'agent | rond, nom, 4 boutons ronds (message, modifier, arrêter, relancer), onglets Infos / Canaux / Mémoire | `buzz/086`, `hermes/001` |
| 12 | Tête-à-tête (« Solo ») | vide : icône + « Un endroit pour travailler avec tes agents » + « Nouvelle discussion » | `buzz/304`, `buzz/130`, `deepseek/027` |
| 13 | Canal vide | une phrase + 3 actions (Parcourir, Créer un canal, Créer un agent), sans mascottes | `buzz/019` |
| 14 | Premier lancement | ton nom + photo ; « Ta clé est créée » (clé floutée) ; choix du moteur | `buzz/017`, `buzz/009`, `buzz/010` |
| 15 | Moteurs (partagé) | une ligne par CLI, Installer / Se connecter | `buzz/119`, `buzz/120`, `buzz/123` |
| 16 | Réglages | Profil, Notifications, Apparence, Agents, Expériences (phrase + interrupteur), À propos & licences | `buzz/136`, `buzz/125`, `hermes/063` |
| 17 | Rejoindre une communauté (M5) | QR + code à 6 chiffres en très grand | `buzz/139`, `buzz/143` |
| 18 | Visionneuse | image plein écran, partager | `hermes/104` |

## 5. Jalons (chaque ligne se teste)

### M0 — socle commun
Le même que dans `PLAN_MAUS_ANDROID.md` : module `:engine` extrait d'Outlaw, module `:design`, squelettes. Fait une seule fois.

### M1 — l'appli s'ouvre et on parle à un agent
1. APK `ci.outlaw.buzz` signé avec la clé d'Outlaw. *Test* : même empreinte de certificat qu'Outlaw.
2. Ruche locale : table d'événements signés, index des tags, vérification de signature à la réception, « en attente / envoyé / échoué ». *Test* unitaire : un événement modifié d'un octet est refusé ; réessayer un envoi ne crée pas de doublon.
3. Premier lancement : nom, clé créée (floutée), canal « général » et un agent « Assistant » créés tout seuls. *Test* : capture clair / sombre / arabe.
4. Tête-à-tête avec l'agent : 👀 sur ton message en moins d'1 s, réponse dans le fil, puis ✅ ; aucune durée, aucun nom de moteur. *Test* : Roborazzi + test de contrat (réaction kind 7 puis message kind 9 avec tag `e` vers ton message).
5. Moteur en M1 : le moteur natif d'Outlaw avec la clé API de l'utilisateur (déjà dans `:engine`), pour ne pas attendre M2. *Test* : une question simple reçoit une réponse, mode avion → message « Je n'ai pas pu répondre, je réessaie quand le réseau revient ».
6. Hors-ligne : l'historique s'ouvre sans réseau ; un brouillon survit à un redémarrage. *Test* : tuer l'appli au milieu d'une saisie.

### M2 — installer les CLI
1. Écran Moteurs partagé : Claude Code, Codex, Gemini, Goose. *Test* : installer Codex et le choisir pour un agent.
2. Agents par ACP via `:engine` (pont Claude pour Claude Code). *Test* : un agent Codex et un agent Claude répondent chacun dans leur fil.
3. Outils de l'agent (à la place de la CLI `buzz`) : envoyer dans un canal, réagir, lire le fil, lister les canaux, en MCP local. *Test* : « poste un résumé dans #général » → un message apparaît dans #général.
4. Garde mémoire : un seul moteur chaud ; les autres agents attendent leur tour avec « Fizz attend son tour ». *Test* : 3 agents mentionnés à la fois, aucune fermeture forcée par Android.

### M3 — salons à plusieurs agents
Canaux, @mentions, « 3 réponses » + mini-avatars, fil plein écran, pastille « Agents au travail », réactions. Règle de Buzz : un agent ne répond que s'il est mentionné ou dans un tête-à-tête ; message arrivé pendant le travail = fusionné au tour en cours. *Test* : « @Fizz @Honey comparez ces deux idées » → deux réponses dans le même fil, dans l'ordre, sans doublon.

### M4 — Activité, recherche, notifications
« Il te faut » (questions et validations des agents), recherche locale (FTS SQLite), notifications Android avec avatar de l'agent et extrait. *Test* : une question d'agent arrive en notification écran éteint et s'ouvre au bon fil.

### M5 — se brancher sur une vraie communauté Buzz (optionnel)
Client NIP-01 + NIP-42 vers un relais Buzz réel ; les agents du téléphone y répondent comme le ferait `buzz-acp` sur un ordinateur. Appairage par QR + code à 6 chiffres. *Test* : contre un relais lancé avec leur `docker-compose.yml` sur une machine de test, un message posté depuis le bureau reçoit la réponse d'un agent qui tourne sur le téléphone.

### M6 — finition et sortie
Boucle design avec le juge (≥ 9 deux fois de suite), écran Licences, F-Droid / Play interne.

## 6. Risques
1. **Compatibilité du protocole (le plus gros)** : 127 kinds, des NIP maison, des changements tous les jours (le commit lu date de 23:23 UTC le jour même). Notre ruche locale n'a pas besoin de tout, mais M5 si. Parade : épingler un commit, n'utiliser que les kinds documentés dans `NOSTR.md`, tests de contrat contre leur relais en M5.
2. **Mémoire** : un moteur chaud ≈ 0,3–0,7 Go ; plusieurs agents d'un salon ne peuvent pas travailler en même temps. Parade : un seul moteur chaud, tours en file, phrase calme « attend son tour ».
3. **Arrière-plan** : Android tue les processus ; un agent qui travaille écran éteint doit tourner dans un service au premier plan avec une notification discrète.
4. **Signatures** : chaque message est signé ; sur un téléphone lent, vérifier des milliers d'événements peut figer l'écran. Parade (règle de leur `VISION_MOBILE.md`) : vérifier hors du fil principal, une seule fois par événement.
5. **Nom et marque** : « Buzz » est une marque de Block ; nom à nous obligatoire.
6. **Linux partagé** : même risque que Maus (PRoot / SELinux entre deux applis).

## 7. Licence et NOTICE
- Buzz : **Apache-2.0**, « Copyright 2026 Block, Inc. » (fichier `LICENSE` lu). **Pas de fichier NOTICE** dans le dépôt au commit lu : rien à reproduire en plus de la licence.
- À ajouter dans `THIRD_PARTY_NOTICES` et dans l'écran Licences :

```
Buzz (Block, Inc.) — protocole, consignes d'agent et règles du client mobile
  Source:  https://github.com/block/buzz (commit 402bd189, lu le 2026-11-09)
  Repris:  format des événements et kinds (NOSTR.md, crates/buzz-core) ; consigne d'agent adaptée
           (crates/buzz-acp/src/base_prompt.md, session_model_*.md) ; logique de réveil et de file du harnais
           (crates/buzz-acp, réécrite en Kotlin) ; règles du client (VISION_MOBILE.md)
  Dans l'appli: buzz/hive/*, buzz/agents/*, buzz/prompts/* (porté en Kotlin)
  Licence: Apache License 2.0 — Copyright 2026 Block, Inc. Full text: assets/licenses/Apache-2.0.txt
  NOTICE:  le dépôt n'a pas de fichier NOTICE au commit lu.
  Marque:  « Buzz » et ses logos ne sont pas utilisés (Apache-2.0, article 6).
```
- `secp256k1-kmp` (ACINQ) : Apache-2.0, à lister aussi.
- Chaque fichier porté garde en tête : « Adapted from Buzz by Block, Inc. (Apache-2.0), <fichier source> » et dit ce qui a changé (article 4b de la licence).
