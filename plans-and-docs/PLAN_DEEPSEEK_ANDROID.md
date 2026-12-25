# Plan — DeepSeek Harness natif pour Android (« Harness »)

9 novembre 2026. Étude seulement : aucun code d'appli, aucune compilation Gradle.
Sources lues : dépôt `deepseek-ai/deepseek-harness` au commit `fcc0ad4` (4 nov. 2026, version **0.2.2-rc.1**), clone partiel dans `/tmp/fam3` (effacé à la fin) : `README.md`, `LICENSE`, `THIRD_PARTY_NOTICES.md`, `docs/subsystems/` (core, extensions, subagent, agent-team, approval, credentials, workflow), les README de `packages/llm/*` et `packages/credentials/*`, `native/system/README.md`, `apps/plugin-market-generator/README.md`. Paquet npm `@deepseek-ai/dsh@0.2.2-rc.1` installé à part sur ce serveur (x64) pour **mesurer** sa taille et sa mémoire, puis effacé. Et `inspi/BIBLE_REF/BIBLE_REF.md` (section DeepSeek, 92 écrans), `PLAN_MAUS_ANDROID.md`, `PLAN_BUZZ_ANDROID.md`, le code d'Outlaw `work/v027` (lecture seule : `ApiKeyVault.kt`, le mot « CONFIRMER »).

## Verdict en une phrase
**Faisable, et c'est la plus légère des trois.** On ne fait pas tourner leur cœur Node dans le téléphone : on **réécrit en Kotlin** la boucle d'agent, la couche des fournisseurs et une poignée de plugins utiles sur téléphone, et l'appli appelle directement les API (DeepSeek d'abord) avec les clés que la personne colle une fois. Pas de Linux, pas de moteur CLI. Le plus gros risque : **leur projet est en « developer preview » et annonce des changements cassants** ; on copie donc leurs idées et leur format, pas leur code ligne à ligne, et on ne dépend d'aucune de leurs versions.

---

## 1. Ce qu'est DeepSeek Harness, vu du code

| Morceau | Où | Ce qu'il fait |
|---|---|---|
| Cadre « tout est un plugin » | `vendor/cordis` (Cordis, MIT) | chaque fonction est un plugin qui s'ajoute ou se retire à chaud ; une « composition » = une liste ordonnée de plugins dans un profil YAML |
| Cœur | `packages/core` : `session` (journal d'événements en ajout seul, seule source de vérité), `system-prompt`, `tools` (registre d'outils + garde), `agent`, `agent-loop` | une boucle : prendre la demande → ouvrir un tour → assembler la consigne → envoyer au modèle en flux → exécuter les outils → tout réécrire dans le journal → tour suivant |
| Fournisseurs (LLM) | `packages/llm` : `llm-deepseek` (transport « Messages » de DeepSeek, `https://api.deepseek.com/anthropic`), `llm-deepseek-api-key` (clé dans l'en-tête `x-api-key`, liste des modèles via `https://api.deepseek.com/models`), `llm-deepseek-account` (compte DeepSeek), `llm-pi-ai` (tous les autres fournisseurs, par la bibliothèque `@earendil-works/pi-ai`, MIT), `llm-retry`, `token-meter` | trois protocoles suffisent pour tout : `openai-completions`, `openai-responses`, `anthropic-messages` (+ Google) |
| Clés | `packages/credentials` : `credentials` (la « couture » : la config ne contient qu'un **nom** de variable, jamais la valeur), `credentials-local` (un fichier `.credentials.yaml` lisible par l'utilisateur), `authorization` (connexion OAuth ou clé tapée) | la clé est relue **à chaque requête** (changer de clé marche tout de suite) ; l'écran de réglages ne voit que « configurée / pas configurée », jamais la valeur |
| Sous-agents | `packages/subagent` (`spawn-in-process`, `fork-in-process`, `acp`, `claude-code`, `codex`) | un agent lance des enfants nommés (`agent-1`…, max 32 caractères), en neuf ou en « fourche » qui hérite du fil ; résultats remis au parent |
| Équipe (« chef d'équipe ») | `packages/team/agent-team` | un **Lead** + un tableau de tâches partagé (graphe de tâches `task-<n>`, révision par compare-and-set) ; le Lead répartit et réassigne, les équipiers travaillent en parallèle |
| Workflows | `packages/workflow` | le modèle écrit un **script** d'orchestration exécuté dans une VM Node (`ptc-runtime-node`) qui lance des sous-agents |
| Validation | `packages/interaction/user-approval` | réponses fermées : `allowed-once` / `rejected` / `cancelled` / `unavailable` ; **tout ce qui n'est pas « autorisé une fois » est refusé** (fail-closed) |
| Bac à sable | `packages/sandbox`, `native/system` (Landlock Linux, binaires précompilés) | confine bash ; exige un noyau Linux qui applique Landlock |
| Clients | `apps/web` (Vite), `apps/desktop` (coquille bureau), `apps/cli` (`dsh web`, `dsh tui`, `dsh headless`) | **aucun client mobile** dans le dépôt |
| Boutique | `apps/plugin-market-generator`, page « Discover » | un `index.json` de paquets npm / dépôts Git ; installer = `pnpm add` dans le profil |

### Mesures sur ce serveur (x64, Node 24.22.2 ; ordre de grandeur pour arm64)
- `npm install @deepseek-ai/dsh@0.2.2-rc.1` (dépendances de prod seulement, scripts coupés) : **907 Mo** de `node_modules`, 202 paquets à la racine, **331 paquets** `@deepseek-ai/*` (dont 146 Mo pour LibreOffice en WebAssembly, 46 Mo d'images, 32 Mo de reconnaissance vocale).
- Exige **Node ≥ 24.9**.
- Profil `web` démarré, à vide, sans clé : **419 Mo de mémoire (RSS)**, stable sur 40 s. Il charge **200 plugins**.
- `dsh headless "bonjour"` sans clé : pointe à **183 Mo**, puis s'arrête sur `MISSING_CREDENTIAL` (comportement attendu : la clé manque).
- Fournisseurs que la bibliothèque `pi-ai` sait lire (variables de clé trouvées dans son code) : DeepSeek, OpenAI, Anthropic, Gemini, Google Cloud, Azure OpenAI, OpenRouter, Groq, Mistral, xAI, Moonshot / Kimi, Qwen, Z.ai, MiniMax, Together, Fireworks, Cerebras, NVIDIA, Cloudflare, Baseten, Xiaomi, Meta, et quelques autres (35 variables au total).

## 2. Ce qui doit tourner dans le téléphone — deux voies étudiées

| Voie | Ce que ça demande | Verdict |
|---|---|---|
| A. Leur cœur Node dans le Linux du téléphone (`:engine`) | Ubuntu PRoot (398 Mo) + Node 24 (≈ 120 Mo, déjà dans Outlaw) + ≈ 0,9 Go de paquets ; une WebView ou un pont vers une UI Compose ; Landlock indisponible dans PRoot | **non** : ≈ 1,4 Go de disque et ≈ 0,4 Go de mémoire **avant le premier message** ; API interne instable ; et ce serait encore une télécommande (d'un serveur local) |
| B. **Réécriture Kotlin** des morceaux utiles | boucle d'agent (coroutines), trois clients HTTP en flux (SSE), coffre de clés Keystore, ~12 plugins « téléphone », journal de session dans Room | **oui** : rien de permanent, seulement des requêtes HTTP ; l'appli reste petite |

**Choix : B.** Le gros du travail de Harness se fait **chez le fournisseur** (le modèle) : sur le téléphone, il ne reste qu'une boucle, des requêtes HTTP et quelques outils. C'est exactement ce qu'un téléphone de 4 Go sait bien faire.
**Option plus tard (M6)** : si Outlaw est installé, un plugin « Commandes Linux » peut emprunter son Linux partagé (`:engine`, permission `signature`) pour l'outil bash. Désactivé par défaut.

## 3. Coût réel sur l'itel P55+ (4 Go)

| Poste | Disque | Mémoire | Source |
|---|---|---|---|
| Appli Harness (Compose + Room + clients HTTP) | ≈ 12–20 Mo d'APK ; journal qui grandit avec les sessions | ≈ 100–160 Mo en marche ; 0 au repos (appli fermée) | **estimation, non mesurée** |
| Trois sous-agents en parallèle | — | + ≈ 5–15 Mo (trois flux HTTP et leur texte) | estimation |
| Pour comparer : voie A | ≈ 1,4 Go (Linux 398 Mo + Node + 907 Mo de paquets) | ≈ 420 Mo à vide (mesuré, profil web, x64) | mesuré ici |

**Total réaliste voie B** : moins de 50 Mo de disque après un mois d'usage normal ; mémoire comme une appli de chat. Le vrai coût est **l'argent des clés** de la personne, pas le téléphone (voir risques).

## 4. Décisions

### 4a. Repris / réécrit
| Pièce | Décision | Raison |
|---|---|---|
| Idée « tout est un plugin » | **reprise** : chaque fonction est un `HarnessPlugin` Kotlin (id, nom, une phrase, outils, interrupteur) | c'est l'écran boutique que Guest veut |
| Journal d'événements en ajout seul (`SessionEvent`) | **repris** comme modèle de données (Room) : tour ouvert, message, appel d'outil, résultat, validation demandée / décidée, sous-agent lancé / fini | rejouer, reprendre après un kill d'Android, tester |
| Boucle `agent-loop` | **réécrite en Kotlin** d'après `docs/subsystems/core.md` | le code TS dépend de Cordis |
| Transport DeepSeek (`llm-deepseek`) | **réécrit** : `POST https://api.deepseek.com/anthropic/v1/messages` en flux, en-tête `x-api-key`, liste `GET https://api.deepseek.com/models` ; niveaux de réflexion `off / low / high / max` | lu dans leur README et leur paquet |
| Autres fournisseurs (`pi-ai`) | **réécrits** en 3 clients : OpenAI-compatible (OpenAI, OpenRouter, Groq, Mistral, xAI, Kimi, Qwen, Z.ai, Together…), Anthropic Messages, Gemini ; un catalogue JSON embarqué (id, nom humain, URL, protocole) | la bibliothèque est en JS ; une table suffit |
| Codes d'erreur (`MISSING_CREDENTIAL`, `INVALID_CREDENTIAL`, `QUOTA`, `RATE_LIMIT`, `UNKNOWN_MODEL`) | **repris** en interne, **jamais affichés** : traduits en phrases (« Cette clé ne marche plus. Remplace-la dans Clés. ») | règle « pas d'erreur brute » |
| Validation fail-closed | **reprise telle quelle** : seul « Autoriser » laisse passer une action ; pour les actions risquées, il faut **taper « CONFIRMER »** (déjà fait dans Outlaw : `DangerNoLockPanel`, test `V025DangerNoLockTest`) | pas de verrou d'écran sur le téléphone de Guest |
| Coffre de clés | **repris d'Outlaw** : `ApiKeyVault.kt` (Android Keystore, AES-GCM, plusieurs clés par fournisseur, une active), déplacé dans `:engine` en M0 | déjà écrit et testé |
| Sous-agents + Lead + tableau de tâches | **réécrits** en coroutines : un Lead invisible, au plus **3 équipiers en parallèle**, chacun avec son contexte ; les résultats reviennent au Lead qui écrit la réponse | l'idée du « chef d'équipe » de la vidéo |
| Workflows (script dans une VM Node) | **non** | pas de Node ; les sous-agents suffisent |
| Bash / PowerShell / terminal / Landlock / LSP / SSH | **non** en M1–M5 ; option M6 avec le Linux d'Outlaw | pas de shell sur Android |
| Plugins JS de la boutique npm | **non** : on ne peut pas exécuter leur JavaScript | notre boutique ne liste que nos plugins Kotlin, plus des **serveurs MCP distants** (URL https) |
| UI web (`apps/web`) | **réécrite en Compose**, nos couleurs, nos mots | règle « natif » |

### 4b. La couche fournisseurs et clés (détail)
- Un **fournisseur** = id, nom humain, protocole, URL de base, liste de modèles (lue en ligne avec la clé, sinon catalogue embarqué).
- Une **clé** est rangée dans le coffre (Keystore). Le reste de l'appli ne connaît qu'une **référence** (`deepseek/active`), comme leur couture `credentials` ; la valeur n'est déchiffrée qu'au moment de la requête, puis oubliée.
- **Jamais réaffichée** : après « Enregistrer », la ligne montre « Clé enregistrée · se termine par 7f3a » (4 derniers caractères au plus) et deux actions : **Remplacer**, **Retirer**. Pas de bouton « Voir ». Champ de saisie : `inputType=textPassword`, pas de suggestions clavier, `FLAG_SECURE` sur l'écran Clés (pas de capture, pas d'aperçu dans les applis récentes).
- **Vérification** à l'enregistrement : un `GET /models` ; si ça répond, « Clé valide » ; sinon une phrase simple. La clé n'est jamais écrite dans les journaux, les rapports d'erreur ou le journal de session (test automatique qui cherche la clé dans tous les fichiers de l'appli).
- **Pas de verrou d'écran** : on n'exige ni empreinte ni code. À la place : retirer une clé, envoyer, acheter, supprimer, ou dépasser la limite de dépense du jour → **taper « CONFIRMER »** (le mot est traduit dans chaque langue, comme dans Outlaw).
- **Limite de dépense** : réglage « Ne pas dépasser X par jour » (désactivable). L'appli compte les jetons renvoyés par l'API et leur prix catalogue. Le montant ne s'affiche **que** dans Réglages > Utilisation, jamais dans le fil.

### 4c. Le module partagé et l'identité
- Réutilise le **M0 commun** des plans Maus et Buzz : modules `:engine` (dont le coffre de clés) et `:design` (thème NASA, 7 langues, RTL, Lucide). Harness n'utilise **pas** le Linux de `:engine` avant M6.
- Nouveau petit module **`:llm`** dans le même dépôt : les 3 clients HTTP + le catalogue + la boucle d'agent. Outlaw, Maus et Ruche pourront l'utiliser plus tard pour leurs propres appels API.
- `applicationId` : **`ci.outlaw.deepseek`** ; namespace `ci.outlaw.deepseek`.
- **Même clé de signature qu'Outlaw** (`hciRelease` / `upload`, lus dans `keystore.properties`) : mises à jour, et accès au Linux partagé en M6.
- **Nom** : la licence MIT donne le droit d'utiliser le code, **pas la marque « DeepSeek »**. Nom proposé en attendant Guest : « Outlaw Harness » (ou « Harness »), avec « basé sur DeepSeek Harness (MIT) » dans À propos. L'`applicationId` peut garder `deepseek` (invisible pour l'utilisateur), mais l'icône et le nom affiché ne doivent pas reprendre la baleine ni le nom DeepSeek seul.

## 5. Les plugins : lesquels ont du sens sur un téléphone

| Plugin Harness | Sur le téléphone | Nom humain chez nous | Par défaut |
|---|---|---|---|
| `dsh-tool-web` + `dsh-web-search-deepseek` + `dsh-web-fetch-http` | **oui** (recherche via l'API DeepSeek, lecture de pages en HTTP) | Recherche sur le web | activé |
| `dsh-subagent` + `dsh-tool-subagent` | **oui** | Aides en parallèle | activé |
| `agent-team` (Lead + tâches) | **oui** (expérimental chez eux) | Travail en équipe | désactivé en M3, activé en M4 si stable |
| `dsh-tool-todo`, `dsh-plan-mode`, `dsh-goal` | **oui** | Plan avant d'agir · Objectif à atteindre | plan désactivé |
| `dsh-tool-ask-user`, `dsh-user-questions` | **oui** (cartes question) | (toujours là, pas d'interrupteur) | — |
| `dsh-user-approval`, `permission-presets` | **oui**, fail-closed | (toujours là) | — |
| `dsh-compaction-basic`, `tool-result-pruner` | **oui** (longues sessions) | (toujours là, invisible) | — |
| `dsh-schedule`, `dsh-tool-schedule` | **oui**, par WorkManager | Routines | désactivé |
| `dsh-attachment-local` | **oui** (photos, PDF, fichiers du téléphone) | Pièces jointes | activé |
| `dsh-mcp-client` | **oui, distant seulement** (MCP en https) | Connexions | désactivé |
| `dsh-skill` | **oui**, compétences en texte (Markdown) | Compétences | désactivé |
| `voice-input` (expérimental) | **oui**, avec la reconnaissance d'Android | Dicter | activé (micro dans le champ) |
| `dsh-session-title` | **oui**, invisible | — | — |
| `deliverables` (fichiers produits) | **oui** : cartes « Présentation · PDF » | (toujours là) | — |
| Aperçu d'appli / site (`Preview`) | **plus tard (M5)** : HTML produit ouvert dans une WebView locale isolée | Aperçu | — |
| `tool-bash`, `tool-pwsh`, `terminal`, `sandbox-*`, `node-addon-system` | **non** (option M6 avec le Linux d'Outlaw) | Commandes Linux | — |
| `dsh-tool-fs` (fichiers) | **limité** : seulement le dossier de l'appli et ce que la personne choisit (Storage Access Framework) | Mes fichiers | désactivé |
| `lsp`, `ssh`, `computer-use`, `browser-use`, `liveshare`, `office-to-pdf` (LibreOffice 146 Mo), `inspector`, `trajectory`, `otel`, `product-telemetry`, `workflow-ptc` | **non** | — | — |
| Boutique npm (`plugin-market`) | **non** (JavaScript) | — | — |

## 6. La boucle d'agent et le « chef d'équipe »
1. La demande arrive → un tour s'ouvre dans le journal (Room).
2. Consigne = base + plugins actifs (chaque plugin ajoute sa phrase et ses outils, comme `system-prompt`).
3. Envoi au modèle **en flux** ; le texte s'affiche au fil de l'eau.
4. Appel d'outil → le registre vérifie le plugin, demande une validation si l'action sort du téléphone ou coûte de l'argent, exécute, écrit le résultat.
5. Si « Aides en parallèle » est actif et que le modèle demande des aides : le **Lead** crée jusqu'à **3 enfants** (coroutines, chacun son contexte, nommés « aide-1 »…), qui travaillent en même temps ; les autres attendent. Chaque enfant rend un résumé ; le Lead écrit la réponse.
6. Reprise : si Android tue l'appli, le tour reprend depuis le dernier événement écrit (un service au premier plan court pendant un tour, avec une notification calme « Je travaille sur ta demande »).

**Ce que voit la personne** : une seule ligne calme qui scintille sous sa question (« Je cherche », « Je compare », « J'écris la réponse ») ; s'il y a des aides, « 3 aides travaillent » repliée ; au toucher, une phrase par aide. À la fin : « Ce que j'ai fait », replié, en phrases, **sans durée, sans nom d'outil, sans nombre de jetons**. Jamais « Thought for 52 seconds », jamais de frise « Trajectory ».

## 7. Écrans à faire en natif

Règles Outlaw partout : bleu NASA **#0B3D91** en clair (texte d'accent #105BD8), **#8BA6CA** en sombre ; surfaces blanches / grises, filets fins ; casse de phrase ; icônes Lucide ; cibles **48 dp** ; contraste AA ; **7 langues (fr, en, es, ar, hi, ru, zh) + arabe en miroir** ; **aucune mascotte**, pas de baleine ; **aucune machinerie visible** (pas de durée, pas de nom d'outil, de plugin technique ou de modèle dans le fil, pas d'erreur brute, pas de monospace hors blocs de code de la réponse, pas de puce de mode, pas de « Workspace Write »).

| # | Écran | Ce qu'il montre | Captures BIBLE_REF à copier |
|---|---|---|---|
| 1 | **Accueil vide** | « Que veux-tu faire ? » au centre, le champ juste dessous, rien d'autre ; ☰ et ✎ en haut. Pas de cartes de suggestions. | `deepseek/008`, `deepseek/027`, `deepseek/031` (COPY), `claude/109` |
| 2 | Premier lancement | une phrase « Colle ta clé DeepSeek pour commencer », un champ, « Enregistrer » ; lien « J'ai une clé d'un autre service » | `deepseek/053`, `deepseek/054` (le « montrée une seule fois »), `muse/217`, `grokbot/207` |
| 3 | **Clés** | une ligne par fournisseur : nom, « Clé enregistrée · …7f3a » ou « Pas de clé », Remplacer / Retirer ; « Ajouter un service » ouvre une feuille avec la liste des services | `deepseek/057`, `deepseek/066`, `deepseek/067`, `deepseek/072`, `deepseek/084` (ADAPT : pas de tableau, pas d'URL visible) |
| 4 | Feuille « Ajouter une clé » | service choisi, champ masqué, « Vérifier et enregistrer », une phrase : « Elle reste dans ce téléphone et ne sera plus affichée » | `deepseek/067`, `deepseek/054`, `muse/217` |
| 5 | **Choix du modèle** (feuille du bas) | petite pilule dans le champ avec le nom humain (« Rapide », « Réfléchi », « Autre service… ») ; la feuille : modèles des services qui ont une clé, réglette de réflexion (Aucune · Un peu · Beaucoup · Maximum), recherche si plus de 8 | `deepseek/042`, `deepseek/043`, `deepseek/059`, `deepseek/074`, `hermes/005`, `hermes/007`, `hermes/010` |
| 6 | **Plugins** (boutique) | « Installés » en tête ; une ligne par plugin : icône Lucide, nom, une phrase grise, **un interrupteur** ; section « À essayer » pour les expérimentaux, sans badge rouge | `deepseek/033`, `deepseek/034`, `deepseek/038`, `deepseek/039`, `deepseek/086`, `hermes/035`, `hermes/036`, `grokbot/104` |
| 7 | Fiche d'un plugin | ce qu'il fait en 2 phrases, ce qu'il peut faire (« lire des pages web »), interrupteur ; pas de « Components / Source / version » visibles (dans « Détails » replié) | `deepseek/040`, `deepseek/041` (ADAPT) |
| 8 | Ajouter une connexion (MCP distant) | un champ « Adresse du service », une phrase d'avertissement, un bouton | `deepseek/036`, `deepseek/037` (ADAPT : https seulement), `hermes/037` (état vide) |
| 9 | Chat — en cours | ta bulle douce à droite, ligne calme qui scintille ; réponse en texte pleine largeur au fil de l'eau | `deepseek/010`, `deepseek/044`, `claude/207`, `chatgpt/209`, `deepseek/903` (étapes en phrases ; COPY sans la durée) |
| 10 | Chat — fini | réponse riche (titres, puces, code), « Ce que j'ai fait » replié, fichiers en cartes nommées | `deepseek/011`, `deepseek/023`, `deepseek/046`, `deepseek/905` |
| 11 | Chat — aides en parallèle | « 3 aides travaillent » repliée juste au-dessus du champ ; une phrase par aide au toucher | `openbot_x/full_2` (« En attente de réponses »), `rerun/101`, `buzz/054` |
| 12 | Chat — validation | carte : l'objet (message, achat, suppression), Refuser / Autoriser ; actions risquées : champ « Tape CONFIRMER » | `muse/201`, `rerun/105`, (Outlaw `DangerNoLockPanel`) |
| 13 | Chat — erreur | une phrase simple + une action (« Remplacer la clé », « Réessayer », « Choisir un autre modèle ») | (règle « Ne jamais faire » de la bible : pas d'erreur brute) |
| 14 | Sessions (☰) | liste des conversations par jour, recherche, nouvelle session | `deepseek/022`, `deepseek/029` (ADAPT pour téléphone : tiroir) |
| 15 | Réglages | cartes groupées : Clés, Plugins, Modèle par défaut, Utilisation, Langue, Apparence, À propos & licences | `deepseek/056`, `hermes/063`, `hermes/098`, `chatgpt/207` |
| 16 | Utilisation | dépense du jour et du mois **en phrases** (« Aujourd'hui : 0,12 $ sur 1 $ ») et une barre ; limite du jour | `deepseek/049`, `deepseek/050` (ADAPT : pas d'anneaux, pas de tableau de jetons) |
| 17 | Visionneuse | images produites, « 1 sur 2 », copier, partager | `hermes/104` |

**Machinerie propre à Harness à cacher** : « Thought for … », la frise Trajectory, les tableaux de jetons, « Workspace Write », le dossier sous le champ, les noms `dsh-*`, les badges « Experimental » rouges, les codes `MISSING_CREDENTIAL` & co, les noms de routes (`deepseek-official`).

## 8. Jalons (chaque ligne se teste)

### M0 — socle commun (déjà au plan Maus / Buzz)
`:engine` (avec `ApiKeyVault`) et `:design` sortis d'Outlaw. *Test* : Outlaw compile, tests verts, captures Roborazzi inchangées. Harness ajoute seulement : squelette `:deepseek` signé avec la même clé. *Test* : APK debug installable à côté d'Outlaw, `applicationId` = `ci.outlaw.deepseek`.

### M1 — une clé DeepSeek, un chat qui répond
1. Écran premier lancement + coffre : coller une clé, « Vérifier et enregistrer » (`GET /models`). *Test* : clé valide → « Clé valide » ; clé fausse → une phrase, rien d'enregistré (test avec un faux serveur `MockWebServer`).
2. Clé jamais réaffichée : *Test* : après enregistrement, aucun nœud de l'écran ne contient la clé ; seule la fin « …7f3a » ; `FLAG_SECURE` actif ; recherche de la clé dans tous les fichiers de l'appli (prefs, Room, journaux) → **0 trouvé**.
3. Accueil vide « Que veux-tu faire ? ». *Test* : capture clair / sombre / arabe ; aucun autre texte que la question, le champ et l'en-tête.
4. Chat en flux avec DeepSeek (protocole Messages, `https://api.deepseek.com/anthropic`). *Test* : faux serveur qui envoie 50 morceaux SSE → texte complet affiché, une seule bulle ; coupure réseau au milieu → phrase « La réponse a été coupée » + Réessayer.
5. Journal de session (Room) et reprise. *Test* : tuer l'appli pendant une réponse, relancer → la session est là, le tour reprend ou propose Réessayer.
6. Ligne calme pendant le travail, « Ce que j'ai fait » replié, sans durée. *Test* : capture + test qui échoue si le fil contient un chiffre suivi de « s », « sec », « min » ou un nom d'outil.
7. Erreurs traduites : clé refusée, quota, limite de débit, modèle inconnu. *Test* : 4 réponses simulées → 4 phrases, aucun code visible.
8. 7 langues + RTL sur tous les écrans de M1. *Test* : captures dans les 7 langues, pas de texte coupé à 360 dp.

### M2 — plusieurs services, choix du modèle, clés
1. Clients OpenAI-compatible, Anthropic, Gemini + catalogue embarqué (≥ 10 services). *Test* : une conversation simulée par protocole.
2. Écran Clés (Remplacer, Retirer avec « CONFIRMER »). *Test* : Retirer sans le mot → bouton inactif ; avec → la clé disparaît du Keystore.
3. Feuille du modèle : seuls les modèles des services avec clé ; réglette de réflexion. *Test* : sans clé OpenAI, aucun modèle OpenAI listé ; le niveau choisi part bien dans la requête.
4. Modèle par défaut et changement en cours de session. *Test* : changer de modèle au milieu, le tour suivant part chez le nouveau service.

### M3 — plugins
1. Interface `HarnessPlugin` + registre d'outils + écran Plugins (un interrupteur par plugin). *Test* : couper « Recherche sur le web » → l'outil n'est plus envoyé au modèle (requête inspectée).
2. Recherche web + lecture de page, Pièces jointes, Dicter, Plan avant d'agir, Questions. *Test* : un test de bout en bout simulé par plugin.
3. Validations fail-closed : toute action qui sort du téléphone demande Autoriser ; « CONFIRMER » pour envoi, achat, suppression. *Test* : réponse `unavailable` ou annulation → action refusée.
4. Utilisation + limite du jour. *Test* : limite 0,10 $ simulée, dépassement → carte « CONFIRMER pour continuer », rien n'est envoyé avant.

### M4 — aides en parallèle (« chef d'équipe »)
1. Lead + jusqu'à 3 aides en coroutines, contextes séparés. *Test* : 3 aides simulées de durées différentes → les 3 démarrent ensemble ; la 4ᵉ attend.
2. Ligne « 3 aides travaillent », une phrase par aide au toucher. *Test* : capture ; aucun nom technique (`agent-1`) visible.
3. Annulation : « Arrêter » coupe le Lead et les aides. *Test* : plus aucune requête réseau 1 s après.
4. Mémoire. *Test* : sur l'itel P55+, 3 aides + réponse longue < 250 Mo (mesure `dumpsys meminfo`).

### M5 — compléments
Connexions (MCP distant en https), Compétences, Routines (WorkManager), fichiers produits en cartes, Aperçu HTML isolé, visionneuse. *Test* par élément : un scénario simulé et une capture.

### M6 — option « Commandes Linux »
Si Outlaw est installé : outil bash via le Linux partagé de `:engine`, désactivé par défaut, chaque commande validée. *Test* : sans Outlaw, le plugin n'apparaît pas ; avec, « ls » simulé passe par la validation.

## 9. Risques
1. **Projet instable** (le plus gros) : « developer preview », « THERE WILL BE COMPATIBILITY-BREAKING CHANGES » (README). Parade : on ne dépend d'aucun paquet Harness ; on porte les idées et le format, avec nos propres tests de contrat contre les API publiques (DeepSeek, OpenAI, Anthropic, Gemini), plus stables que leur code.
2. **Argent de la personne** : des aides en parallèle multiplient la dépense ; une boucle qui tourne mal peut coûter. Parade : limite du jour, 3 aides au plus, arrêt après N tours d'outils sans réponse, « CONFIRMER » au-delà de la limite.
3. **Sécurité de la clé sans verrou d'écran** : quiconque tient le téléphone déverrouillé peut utiliser la clé (pas la lire). Parade : clé jamais affichée, `FLAG_SECURE`, retrait et dépassement sous « CONFIRMER » ; Keystore sans exigence d'authentification (sinon l'appli ne marche pas sans verrou). Sur un téléphone rooté, aucun coffre n'est parfait : à dire dans À propos.
4. **API DeepSeek « Messages »** (compatible Anthropic) : récente ; si elle change, on bascule sur l'API OpenAI-compatible de DeepSeek (`https://api.deepseek.com`, déjà vue dans leur code). Les deux clients existent dès M2.
5. **Android tue l'appli pendant un long tour** : service au premier plan pendant un tour, journal qui permet de reprendre.
6. **Plugins JS impossibles** : la boutique de Harness (npm) ne marche pas chez nous. On ne montre que nos plugins ; pas d'écran « indisponible ».
7. **Nom et marque** : la MIT ne couvre pas la marque DeepSeek ; nom affiché et icône à nous (à valider avec Guest).
8. **Prix des modèles** : le catalogue embarqué vieillit ; la dépense affichée est une estimation, à écrire comme telle (« environ »).
9. **Réseau en Côte d'Ivoire** : coupures et lenteurs ; flux qui reprend, « Réessayer » qui ne double pas la question.

## 10. Licence et NOTICE
- DeepSeek Harness : **MIT** (fichier `LICENSE` lu : « Copyright (c) 2026 DeepSeek »). Nous ne copions pas leurs fichiers ; si un fichier est porté presque tel quel, il garde en tête : « Adapted from DeepSeek Harness (MIT), <fichier source> ».
- Rien de leurs dépendances copyleft n'est repris : `@deepseek-ai/libreoffice-kit` et `lightningcss` (MPL-2.0), `eslint-plugin-sonarjs` (LGPL, outil de dev) restent hors de l'appli.
- À ajouter dans `THIRD_PARTY_NOTICES` et dans l'écran Licences de l'appli :

```
DeepSeek Harness — architecture (boucle d'agent, plugins, couture des clés, validations, sous-agents) reprise et réécrite en Kotlin
  Source:  https://github.com/deepseek-ai/deepseek-harness (commit fcc0ad4, version 0.2.2-rc.1)
  Licence: MIT License — Full text: assets/licenses/MIT-deepseek-harness.txt
    Copyright (c) 2026 DeepSeek
    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction ... (texte MIT complet dans le fichier)
pi-ai — catalogue des fournisseurs (noms, protocoles, adresses) consulté pour notre table
  Source:  https://github.com/earendil-works/pi (paquet @earendil-works/pi-ai 1.5.1)
  Licence: MIT License
Cordis — idée du « tout est un plugin » (aucun code repris)
  Source:  https://github.com/cordiverse/cordis — MIT License
```
- Pas de NOTICE Apache à reproduire (licences MIT seulement) ; le texte MIT complet doit être livré avec l'appli.
- Nom affiché : jamais « DeepSeek » seul ; « basé sur DeepSeek Harness (MIT) » permis dans À propos.
