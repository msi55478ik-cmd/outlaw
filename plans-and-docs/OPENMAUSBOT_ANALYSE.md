# OpenMausBot — analyse complète du code (6 nov. 2026)

Dépôt : [milind-soni/OpenMausBot](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/README.md) · commit lu `d602f986` (poussé le 6 nov. 19:12 UTC) · paquet npm `openmausbot` 0.1.144 (sorti le 6 nov.). Lu dans le code : `server/` (1 242 fichiers TS hors tests, ≈ 230 000 lignes), les 50 docs `docs/*.md`, `README.md`, `LICENSING.md`, `AGENTS.md`, `companion/`, la liste de `src/` (UI) ; comparé à notre moteur `work/v024/app/src/main/java/com/jarves/mh/runtime/mausbot/` (lecture seule).

## Résumé pour Guest (10 lignes)
1. **Licence : Apache-2.0, copiable**, sauf le dossier `enterprise/` (licence propriétaire : on n’y touche pas).
2. **Ce que c’est** : une « équipe de bots » dans une app de messagerie (desktop Electron + serveur Node local + app web/téléphone), alternative open source à Grok Bot / Muse / Dots / Cue.
3. **Sa boucle** : la plupart des bots tournent sur des moteurs externes (Claude Code, Codex, Grok, Antigravity, Cursor, OpenCode, Pi, Muse Code…) ; MausBot est le **harnais** autour. Sa propre boucle (moteurs « chat » / modèles locaux) fait 64 rounds avec très bonnes récupérations d’erreurs.
4. **Le vrai trésor, c’est le « runtime de jobs »** : une seule fiche par travail (qui a demandé, qui fait, état, budgets), sauvée en SQLite avant chaque action, reprise propre après redémarrage **sans jamais refaire un paiement/envoi déjà fait**.
5. **Sécurité très poussée** : chaque tour tourne dans une « box » (bubblewrap + seccomp + réseau coupé sauf 2 portes), les clés restent au serveur (la box n’a qu’un jeton jetable), secrets caviardés partout.
6. **Saisie de secrets dans le chat** : `request_credential` met une **carte sécurisée** dans la conversation ; la valeur ne passe jamais par le modèle (référence à usage unique ou fichier privé) et un téléphone appairé peut la **sceller** pour l’ordinateur.
7. **Équipes** : départements, Chief of Staff par personne, boîte de réception unique (questions, validations, échecs), délégation entre bots avec statut, salons de groupe avec choix automatique du bot qui répond.
8. **Mémoire** : notes Markdown datées (`MEMORY.md` + sujets), rappel automatique, « rêve » qui relit plusieurs chats, journal des changements avec Annuler, « oublie X ».
9. **Notre MausBot dans Outlaw** = leur serveur 0.1.115 lancé dans PRoot et affiché en WebView : il a 29 versions de retard, pas de box, pas de VM, pas de moteurs installés, et rien n’est natif (agents, validations, notifications séparés des nôtres).
10. **Verdict** : sa boucle ne bat pas Buzz comme base ; on lui prend le runtime de jobs, les gardes de boucle, la carte secrète, le courtier de clés et le modèle d’équipe/boîte de réception.

---

## 1. Architecture

| Couche | Où | Rôle |
|---|---|---|
| Serveur harnais | `server/index.ts` (15 651 lignes) + `server/routes/` (100 routes) + `server/host/` (110 modules) | un serveur Node local sur `127.0.0.1` possède tous les processus d’agents ; HTTP + SSE ; données dans `~/.openmausbot` |
| Drivers | `server/drivers/` (153 fichiers) | un par moteur : `claude.ts` (stream-json, un process CLI gardé par fil), `codex.ts` (JSON-RPC app-server), `acp/`, `antigravity*`, `pi.ts`, `muse-code.ts` (protocole MSP de Meta), `openai-chat.ts` (boucle maison pour API OpenAI-compatibles / locales), `grok.ts`, `meta.ts`, `mistral`, `groq`, `cerebras`, `minimax`, `ollama`… |
| Harness | `server/harness/` | registre d’instances de moteurs + **bus d’événements** fan-in (port de t3code), `live-steps` (ligne d’état par outil), `progress-gate` (limite les frames) |
| Runtime de jobs | `server/runtime/` + [docs/runtime-contract.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/runtime-contract.md) | une fiche `Assignment` par travail, cycle de vie unique, budgets, horloges, reprise |
| Box | `server/bot-box/` + [docs/bot-box.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/bot-box.md) | bac à sable de chaque tour |
| Ordinateurs | `boat*.ts` (VM cloud Boat), `container-*.ts` + `local-vm-*.ts` (VM locale Docker + Cua Driver), `lent-*.ts` (ordinateurs prêtés), `computer-*.ts` (contrôle, prévisualisation, file d’attente) | « chaque bot a un ordinateur » |
| Navigateur | `server/browser/` (68 fichiers) | Chrome géré, CDP, passerelle d’egress SOCKS, onglets, spectateurs |
| Connecteurs | `composio*.ts`, `connector-*.ts`, `mcp-*.ts`, `server/email/`, `server/highlevel/`, `server/postiz/`, `server/phones/` | 500+ apps via Composio, MCP perso, mail IMAP/SMTP, téléphones appairés |
| Données / graphiques | `server/data/` | DuckDB + Vega-Lite : l’agent fait des requêtes SQL et des graphiques rendus |
| Pages | `server/pages/` | pages HTML publiées sur un lien ou montrées dans le chat |
| Décideur / extracteur | `server/decider/`, `server/extractor/` | petit modèle rapide (Jev / OpenRouter / Workers AI) : quel bot répond, tri de la boîte mail, extraction typée |
| Sentinel | `server/sentinel/` + [docs/sentinel.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/sentinel.md) | scanner de santé hors process, sans IA (coûts, boucles de retry, outils en erreur, files bloquées) |
| Voix | `server/tts/` | ElevenLabs, Fish Audio, Grok, voix Mac, Chatterbox local |
| Headless / MCP | `server/headless/`, [docs/mcp-server.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/mcp-server.md) | CLI pour scripts/CI ; serveur MCP pour piloter l’équipe depuis un autre client |
| UI | `src/` (594 composants React, 316 libs, 18 langues) | app de chat : barre latérale de bots, salons, cartes, panneau ordinateur, boîte de réception, carte d’équipe |
| Desktop / compagnon | `electron/`, `companion/` | coques macOS/Windows/Ubuntu ; compagnon réseau local (mDNS) pour téléphones |
| Cloud | `cloudflare/control-plane`, `cloudflare/composio-broker`, `relay/` | plan de contrôle « MausBot Cloud », courtier Composio, relais |

---

## 2. La boucle d’agent

### 2a. Moteurs externes (cas principal)
La boucle est celle du moteur ; MausBot l’entoure : un **process CLI gardé chaud par fil** (`claude.ts` : « prompt sur stdin, un process retenu par fil, chaque tour réglé par la trame `result` du CLI »), rendu à la mémoire après inactivité (`session-idle.ts` : un moteur chaud + ses MCP = 250–450 Mo) puis repris par id de session ; `limit-failover.ts` : un moteur à court de quota ou déconnecté **continue sur le moteur de secours** puis revient ; `steer-queue.ts` : les messages tapés pendant le tour attendent hors transcript et **survivent à Stop** (« stop-puis-réorienter est la fonction ») ; `host/loop-guard.ts` : une même commande shell qui échoue de la même façon en boucle → une note de réorientation, puis arrêt si configuré.

### 2b. Boucle maison `openai-chat.ts` ([L621](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/server/drivers/openai-chat.ts#L621))
1. Jusqu’à `MAX_CHAT_ROUNDS = 64` rounds ; annulation vérifiée à chaque pas.
2. Entre deux rounds (jamais au milieu d’un lot d’outils) : messages tapés entre-temps injectés.
3. Appel en streaming avec **caviardage des secrets** (même coupés entre deux morceaux), surveillance de vie du serveur de modèle.
4. Erreurs : retry 1/3/8 s sur 429/5xx/reset ; 413 → redimensionnement ; raisonnement non rejouable → retry sans.
5. Sans appel d’outil : réponse vide = erreur ; fin anormale = erreur ; outil en échec non suivi d’effet → **rounds correctifs** (jamais après un « non » humain) ; **« action annoncée sans outil »** → relance, puis arrêt `incomplete_action` honnête.
6. Avec appels : ids réutilisés refusés, plafond d’appels par tour, JSON exigé, `ask_user` ; porte d’approbation par appel (`chat-tool-approval.ts`) avec « toujours pour cette session » optionnel.
7. Modèles locaux : appels écrits en texte récupérés (`chat-text-tool-calls.ts`), garde de répétition (`chat-repeat-guard.ts`), pont d’outils `find_tool`/`use_tool` (liste 65–74 % plus courte, [agents-tool-bridge.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/agents-tool-bridge.md)).

### 2c. Runtime de jobs (le meilleur morceau)
[runtime-contract.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/runtime-contract.md) : une seule fiche `Assignment` (arbre `rootId/parentId/depth`, `origin` person/routine/outside, `requester`, `assignee`, `mode` work/consult/notify, `reply` resume/poll/none, `level`, `result`, `evidence`), stockée en SQLite (`runtime.db` : `assignments`, `assignment_events` en ajout seul, `inbox`). **Chaque changement d’état = une transaction écrite avant d’agir.**
- Cycle : `queued → running → completed | failed | cancelled` ; `running → waiting` (travail délégué) `→ resume` ; `running → needs_input` (question à la personne) `→ running`.
- **Reprise au démarrage** : un tour coupé est relancé une fois avec la note « vérifie ce que tu as déjà fait » — **sauf s’il a déjà agi vers l’extérieur (envoyé, posté, poussé, payé)** : alors `failed(interrupted)` « pas repris, pour ne rien faire deux fois ».
- **Budgets** par racine (requêtes, exécutions, réveils), renouvelés seulement par un vrai progrès ; **trois horloges** (file, blocage sans progrès, activité du tour sur horloge monotone : la veille d’un portable n’est pas un blocage) ; le temps passé à attendre la personne n’est compté nulle part ; une question attend la personne aussi longtemps qu’il faut.
- Remplace « deux systèmes de délégation, six voies de réveil, une douzaine d’horloges » : c’est exactement ce qui manque à nos salons et délégations.

---

## 3. Outils
- Catalogue `agents` envoyé à chaque tour (27–39 outils, `drivers/agents-catalog.ts`) : coordination (`coordinate_bots`, délégation, consultation), `message_person` (« Dis à Ben que… »), attente (`agents-wait-tools.ts`), widgets dans le chat, pages HTML (montrées dans le chat ou publiées), images, recherche, ordinateur (`computer` via Cua Driver : 56–57 outils écran + navigateur), données (DuckDB + Vega-Lite), mémoire, skills, routines, connecteurs, téléphones, e-mail, `request_credential`, `fill_login`.
- Liste stable par conversation (`agents-turn.ts`) pour ne pas casser le cache de préfixe.
- Sélection d’outils par bot (allow/exclude, [tool-selection.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/tool-selection.md)).

## 4. Sécurité, box, VM
- **Box** par tour ([bot-box.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/bot-box.md)) : bubblewrap non privilégié ; le moteur, ses commandes, ses MCP et les proxys de MausBot vivent dedans ; `/usr`, `/etc` en lecture seule ; dossier de données **vide** (ni base, ni config, ni autres bots) ; seulement le dossier de travail du tour et celui du bot ; PID namespace privé ; **réseau coupé** sauf deux portes : **egress** (proxy HTTP qui refuse localhost, réseau local, link-local, métadonnées cloud — résolution DNS faite par la porte) et **harness** (seules les routes `/api/internal/` avec un jeton par tour) ; environnement en liste blanche ; **seccomp** (34 appels système refusés) ; `hidepid=invisible`.
- **Courtier de clés** : les clés fournisseur restent au serveur ; la box reçoit un jeton `omb_t0_…` lié au bot et à la conversation (24 h max, révoqué à la fin du process) et une URL de base locale ; le courtier remplace le jeton par la vraie clé et choisit lui-même l’amont. Les clés sans URL de base configurable sont listées comme « non courtées ».
- **Niveaux d’approbation** ([approval-levels.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/approval-levels.md)) : Ask / Auto-accept edits / Approve for me / Full access / Custom ; chaque niveau = le mode natif du moteur, passé tel quel ; MausBot n’accorde que sur une permission explicite (commande exacte sauvegardée, outil MCP en lecture, un bot qui lit **ses propres** fichiers en commande simple). Par défaut : Full access en perso, Ask sur un espace d’entreprise.
- `host/outside-fence.ts` : un tour qui agit sur des mots écrits par quelqu’un d’autre (webhook, invité) n’atteint qu’une liste fermée de routes.
- `peer-provenance.ts` : le texte relayé d’un bot n’est **jamais** l’approbation de la personne.
- `message-redaction.ts`, `thread-title.ts` : secrets retirés de tout ce qui est stocké ou sort.
- Notre patch Outlaw (`MausBotPatch.kt`) a dû fermer `SERVICE_ALLOW` sur Android (toute app locale pouvait lire les bots) : risque réel sur téléphone, bien traité chez nous.

## 5. Secrets et cartes
- `request_credential` → **carte sécurisée** dans le chat (`host/secret-cards.ts`, `SecretRequestCard.tsx`) : livraison `ref` (référence à usage unique, gardée en mémoire, liée au bot et à la conversation, acceptée seulement par les outils de MausBot ; ex. `Bearer <ref>` dans un header MCP) ou `file` (fichier 0600 dans un dossier privé jamais synchronisé/publié, à lire seulement dans une commande). Rien n’est journalisé ; le caviardage masque la valeur tant qu’elle vit.
- **Le téléphone appairé scelle la valeur pour l’ordinateur** (clé publique P-256 du téléphone, ECDH, `companion/src/phone-secret-key.ts`) : on peut taper le secret sur son téléphone, il arrive chiffré.
- `fill_login` : le serveur remplit un mot de passe en une action navigateur et ne répond qu’un statut en mots.
- Pas de carte bancaire / paiement dans le dépôt : le modèle « carte sécurisée + référence à usage unique » est celui à étendre pour nos cartes (cf. LOOP_STUDY_025 §8).

## 6. Mémoire ([memory.md](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/docs/memory.md))
- Fichiers Markdown du bot : `MEMORY.md` (entrées `- AAAA-MM-JJ · from <source> · texte[ · until AAAA-MM-JJ]`, barrées quand remplacées) + `memory/<sujet>.md` (frontmatter titre/description/alias).
- **Capture** après les chats (y compris salons si « Apprendre des groupes », règles plus strictes pour les autres personnes — repris de Hermes, MIT), **rêve** (un appel qui relit plusieurs chats ensemble), **entretien** (tri), **rappel** devant le message du tour (jamais dans le prompt système ; balises neutralisées), **oubli** (« oublie X » atteint toutes les notes), **journal** hors de l’espace du bot (un bot ne peut pas réécrire son audit) avec Annuler.
- Mémoire d’équipe : faits proposés par les bots, **revus par un admin**, secrets masqués.
- Jauge de ce qui est vraiment chargé ; interrupteur « laisser ce bot utiliser la mémoire ».

## 7. Multi-agents et équipes ([chat-and-teams](https://github.com/milind-soni/OpenMausBot/blob/d602f986086d772dde34c8da82015d09199605b0/apps/docs/content/docs/features/chat-and-teams.mdx))
- **Départements** (dossiers, pas des murs : tout bot peut parler à tout bot), **Chief of Staff** par personne (suit les bots de son département, relance leurs échecs, peut **créer un spécialiste** avec un modèle choisi, avec Annuler).
- **Boîte de réception** unique : messages des bots, @mentions, questions et validations (mêmes boutons qu’au chat ; répondre ici répond là-bas), travail en attente, échecs, résultats de routines ; compteur sur l’icône ; « répondre = parler à son Chief ».
- **Délégation** avec statut (« Envoyé à Bolt », réponse au retour), reçus bot-à-bot (`peer-delivery.ts` : en file, injecté, échoué — jamais un faux « livré »).
- **Salons** : chaque membre garde son moteur ; choix du répondant automatique par le décideur (quelques centaines de ms) sinon le lead ; @mention ; contexte du salon rafraîchi à 90 % (`room-context-settings.ts`) ; « (pass) » = pas de réponse (repris de Hermes) ; budget de posts ; délai par tour ; **objectifs de groupe** bornés où le dernier tour revient au coordinateur.
- **Routines** (`routines.ts`, 1 567 l.) : horaires, intervalles, webhooks, événements d’apps ; « Garder un œil sur ma journée » (tri de boîte mail, brief du matin) ; reprise une fois après échec sauf si cela referait une action.
- **Packages d’équipe** depuis un fichier Markdown (BotMRR), bibliothèque d’organisation, partage d’un département, sauvegardes.

## 8. Connecteurs
- **Composio** (500+ apps, OAuth une fois, sessions par bot ; courtier Cloudflare) ; **MCP perso** (stdio/URL, headers via le courtier, test « vos bots ne peuvent pas joindre ce serveur ») ; **e-mail** natif IMAP/SMTP (mot de passe scellé, jamais dans la box) ; HighLevel, Postiz ; **téléphones** appairés (applications autorisées par téléphone, lecture/écriture par bot) ; MCP sur un ordinateur prêté.
- Connexions d’équipe : portée `team` ou par personne.

## 9. UI
React + Vite + Tailwind, 594 composants : barre latérale de bots comme des contacts (épingler, non lu, dupliquer, cacher), sélecteur de modèle avec rail de fournisseurs, **cartes dans le chat** (`ApprovalCard`, `AskCard`, `QuestionCard`, `OptionCard`, `SecretRequestCard`, `ConnectorCard`, `EmailRequestCard`, `GoalRunCard`, `RoutineRunCard`, `PublishedPageCard`, widgets), panneau Ordinateur avec aperçu en direct et « prendre la main », boîte de réception, carte d’équipe (« qui rend compte à qui »), traces d’usage, appels vocaux, 18 langues.

## 10. Serveur — points forts à retenir
Événements via un bus unique ; tout état durable en SQLite écrit avant l’action ; budgets et horloges explicites ; fichiers et chemins toujours contenus (`message-file.ts`, `thread-events.ts`) ; redaction systématique ; Sentinel hors process ; idempotence des événements externes 7 jours (`routine-event-receipts.ts`) ; `procs.ts` gère le kill de l’arbre de processus (et Windows).

---

## 11. Ce qui manque à notre MausBot in-app (work/v024 `runtime/mausbot/`)
Ce qu’on a : installation à la demande de Node 24 + `openmausbot` **0.1.115** dans le PRoot Ubuntu (téléchargements épinglés sha256, reprise sur 4G), serveur sur `127.0.0.1:8799` verrouillé (`OMB_LOOPBACK_TRUST=service`, `SERVICE_ALLOW` réduit par patch vérifié par sha256, nonce par démarrage, sondes sans session qui doivent échouer, arrêt garanti), connexion WebView par lien `/pair` à usage unique. C’est **solide côté sécurité**, mais :

1. **Version figée à 0.1.115** (17 oct.) : le paquet est en **0.1.144** (6 nov.) ; 29 versions de retard (runtime de jobs « chaque tour une racine », reprise après redémarrage, etc. probablement absents ; les patchs sont épinglés par sha256 donc une mise à jour demande de refaire les mesures).
2. **Pas de box** : chez eux la box n’est active par défaut que sur un « Cloud home » (`detect.ts` ; ailleurs seulement avec `OMB_BOT_BOX=1` et un bubblewrap non privilégié). Dans notre PRoot Android il n’y a ni bubblewrap ni namespaces utilisateur → les moteurs tournent sans bac à sable ni courtier de clés (la box se déclare `off`).
3. **Pas de VM locale** (Docker indisponible) ni de contrôle de l’ordinateur (Cua Driver) ; seuls les ordinateurs cloud Boat (clé requise) restent possibles.
4. **Moteurs** : l’installeur MausBot n’installe que Node + le paquet (« pas de npm ») ; MausBot ne peut utiliser Claude Code / Codex / Grok que s’ils sont déjà présents dans le même PRoot (installés pour les moteurs d’Outlaw) et connectés là ; sinon il n’a que les moteurs API (OpenAI-compatibles). Non vérifié sur téléphone.
5. **Rien de natif** : bots, salons, validations, boîte de réception, notifications et mémoire de MausBot vivent dans la WebView, **séparés** des agents, des salons et du coffre d’Outlaw ; une validation MausBot n’arrive pas dans nos notifications ni à l’empreinte.
6. **Pas d’arrière-plan** : le serveur ne vit que tant que l’écran MausBot est ouvert (`MausBotServerService` au premier plan, lancé et arrêté avec l’écran) → routines, « garder un œil sur ma journée », réveils et reprise ne tournent pas.
7. **Pas de compagnon téléphone** (scellage des secrets, mDNS) : inutile puisque le téléphone *est* l’hôte, mais `request_credential` en mode `file`/`ref` n’est pas relié à notre coffre.
8. **Pas de voix, pas d’e-mail natif configuré, pas de Composio** sans clés que l’utilisateur doit coller dans la WebView.
9. **Mémoire** : leurs notes restent dans `OMB_DATA_DIR` du PRoot, invisibles de notre mémoire d’agent.

## 12. Ce qu’on prend (Apache-2.0, avec NOTICE)
| Pièce | Fichier source | Pour Outlaw |
|---|---|---|
| Runtime de jobs (fiche unique, transactions, reprise sans double action, budgets/horloges) | `server/runtime/*`, `docs/runtime-contract.md` | `agent/DurableRun.kt` + délégations + salons |
| Gardes de boucle (action annoncée, rounds correctifs, ids réutilisés, appels texte, répétition) | `drivers/openai-chat.ts`, `chat-*.ts` | `agent/StopGuards.kt`, `TextToolCalls.kt` |
| Steer qui survit à Stop | `steer-queue.ts` | file de messages du chat |
| Bascule de moteur à court de quota | `limit-failover.ts` | moteurs CLI |
| Carte de secret `ref`/`file` | `host/secret-cards.ts` | `request_payment_card` + clés |
| Courtier de clés | `bot-box/broker.ts` | moteurs CLI dans PRoot (la clé ne sort pas d’Outlaw) |
| Garde de boucle shell | `host/loop-guard.ts` | outil shell |
| Provenance (texte de bot ≠ approbation) | `peer-provenance.ts` | salons |
| Boîte de réception + Chief | `host/person-inbox.ts`, `chief-*.ts` | écran « À traiter » |
| Mémoire datée + journal hors bot + rêve | `memory-*.ts` | `Memory020` |
| Sentinel (santé sans IA) | `server/sentinel/` | écran Santé |

**À ne pas prendre** : `enterprise/` (licence propriétaire).

## 13. Sa boucle bat-elle Buzz / Hermes comme base ?
**Non.** OpenMausBot est d’abord un **harnais** ; sa boucle maison est excellente en récupérations mais couplée à son serveur Node (bus, SQLite, box) et n’a ni relais de contexte structuré, ni résultats synthétiques à l’annulation, ni permission par appel côté client. **Buzz reste la base** ; OpenMausBot fournit l’étage au-dessus (runtime de jobs, équipes, boîte de réception, secrets) mieux que Hermes pour notre cas, parce qu’il pilote des moteurs externes exactement comme Outlaw.
