# Approbations : Prudent / Auto / Libre (2.2, v22-appr)

Décision de Guest, 2026-10-26 10:18Z : « Les autorisations des agents n'ont aucun sens… les meilleurs harnais ne demandent
pas pour des recherches ou des trucs simples. » Elle remplace le défaut « Demander » du 2026-10-15 pour les cartes.

Statut : tests JVM verts ; **non vérifié sur téléphone**.

## Niveaux

| Niveau | Moteur | Ce qui passe sans carte | Carte | Toujours refusé |
|---|---|---|---|---|
| Prudent | « Demander » (hook ON) | rien de neuf (liste sûre AGYCUT2 si le mode strict est OFF, comme avant) | tout le reste | liste interdite |
| **Auto** (défaut) | « Demander » (hook ON) | recherche web, lecture/ls/grep/find/cat (un `.env` du projet ne fait pas demander quand la recherche ne peut pas en afficher une ligne), git status/diff/log/add/commit, modifications et suppressions dans /workspace/<slug>, tests/builds du projet lancés depuis le projet (le code qu’ils lancent n’est pas lu), installations DANS le projet (npm install, pip du venv du projet, cargo add…), `python -c`/`node -e` qui ne nomment rien hors du projet, `curl` vers localhost, MCP en lecture seule, lecture mémoire, rendu Blender | Internet (curl/wget, WebFetch, git fetch/pull/clone/submodule, gh, npx/npm exec/dlx, `python -m http.server`), ssh vers un hôte, installations hors projet (pip sans venv ou --user, npm -g, apt, cargo/go install, make install), un programme ou un script pris hors du projet et des dossiers système (/sdcard, /tmp, un autre projet), un build lancé hors du projet ou avec un script de build hors du projet, `npm config set`, suppressions hors projet ou `rm -rf` hors dossiers temporaires, push, envoyer/mail/publier, paiements, ssh sensible, lecture du Coffre, uploads, paquets système hôte, écriture hors projet, commande inconnue | liste interdite (et les options ssh qui lancent une commande locale — ProxyCommand, LocalCommand… — jugées comme cette commande) |
| Libre | « Demander » (hook ON) | tout, après un avertissement unique | fichiers d’instructions protégés (HARNESS_STUDY #6) | liste interdite |
| Plan | Plan | — | — | (inchangé) |

Liste interdite (tous niveaux, y compris Libre et « Toujours ») : afficher ou exfiltrer un secret (SecretPaths + noms de
variables secrètes, printenv/env, gh auth token, symlinks et globs vers une clé), écrire hors du bac à sable de l’app
(/sdcard, /storage, /data, /system…), tuer d’autres apps ou les processus de notre uid (am force-stop, kill -1, pkill
d’un paquet étranger).

Ce que la liste interdite lit (revues code B1 R1 et R2) : ce qui est **écrit en clair dans la commande**. Concrètement :
variables posées dans la même commande, y compris en chaîne (`X=/sdcard Y=$X`), avec leurs opérateurs (`${D:-/sdcard}`,
`${D%/}`, `${D/x/s}`, `${!K}` quand K est posé), `set -- …` et `$1`/`$@`, `read X <<< …`, `for X in …` ; `$'…'`,
accolades et globs ; `~root`, `~+` ; les mots de contrôle (`if/then/while/do/!`), `eval`, `sh -c` (avec les variables
qu’on lui passe), `busybox`/`toybox`, un programme par son chemin (`/usr/bin/env`) ; `env -C`, `pushd` ; pagers et éditeurs
dans l’environnement (`GIT_PAGER=…`), `git -c clé=valeur`, `GIT_CONFIG_*`, `alias`, `trap` (la valeur est jugée comme la
commande qu’elle deviendra) ; `git --work-tree/--git-dir`, `git worktree add`, `npm --prefix`, `pip --target`, `make -C`,
`gradle -p` ; les programmes de lecture qui écrivent (`tar -cf`, `sort -o`, `uniq IN OUT`, `find -fprint`, `awk 'print >
"F"'`, `sed 'w F'`, `sed 'e cmd'`) ; `ln -s` vers le stockage partagé, un lien du projet qui mène dehors (chemin réel), un
here-doc donné à un shell ; `xargs -a FICHIER`. Pour les secrets : `$CLÉ` et `${CLÉ…}` dans n’importe quel mot,
`declare -p CLÉ`, `jq env`, `awk ENVIRON`, `ps e`, `os.environ`/`process.env` dans `python -c`/`node -e`.

Limite honnête (ce que la liste interdite ne voit PAS) : ce que fait ensuite un programme lancé — un script, un build ou un
test du projet (`./gradlew test`, `npm test`, `make` : Auto les lance sans demander, c’est le choix « tests/builds sans
demander », et le code qu’ils exécutent n’est pas lu par la liste interdite), un fichier de programme (`awk -f`, `jq -f`,
`sed -f`), le code d’un interpréteur (`python -c` au-delà des clés), une variable exportée par un appel PRÉCÉDENT, ce que
`xargs` reçoit par le tube, `sed s///e`. Dans ces cas Auto demande (sauf tests/builds du projet), Libre laisse passer ;
il n’y a pas de bac à sable système dans le PRoot. L’avertissement de Libre le dit en une phrase : « bloquées quand elles
sont écrites en clair dans la commande ; ce que fait ensuite un script, un build ou une variable posée avant n’est pas
vérifié ».

Fichiers protégés (HARNESS_STUDY #6, aligné) : OUTLAW.md, AGENTS.md, CLAUDE.md, GEMINI.md, SOUL.md, .mcp.json,
`.outlaw/**`, `.outlaw-harness/**`, `.agents/**`, `.claude/**`, `.gemini/**`, `.codex/**`, `.cursor/**`, `.git/hooks`,
`.git/config` : carte dans tous les niveaux, sans « Toujours ». Quand personne ne répond, le broker refuse comme avant.

« Toujours pour ce projet » (Guest 2026-10-26 10:30, comme les meilleurs harness) couvre la FAMILLE de la commande dans
ce projet pour le travail qui reste dans le projet : `npm test` retenu laisse aussi passer `npm install lodash` ou
`npm run build`, jamais `npm publish` (ce qui sort du projet garde la règle exacte). Même programme, une seule
commande (pas de `;`, `|`, `&&`, redirection, guillemets ou jokers), jamais via un lanceur (`sh -c`, `env`, `sudo`,
`xargs`, `eval`…), jamais un chemin hors du projet pour un outil de build, jamais la liste interdite ni un fichier
protégé ; un fichier de build modifié ramène la carte (`ApprovalProtocol.matchesFamily`).

En Auto, le travail confiné au projet ne demande rien (lecture, écriture, builds, tests, installations dans le projet,
git local) ; seul ce qui peut sortir du projet demande : réseau, chemins hors du projet, /sdcard, secrets, `git push`,
code dont la cible ne se résout pas, Internet et ce qui s’installe hors du projet. `AutoQuietSessionTest` : une session
réaliste de 30 commandes (plus 9 formes courantes, dont `rg TODO` avec un `.env` à la racine) demande 0 fois ; les
commandes qui sortent du projet (les 6 premières et les cas mesurés par la revue code B1 R3) demandent toutes ou sont
refusées.

`python -c` / `node -e` / `ruby -e` / `perl -e` en Auto (revues code B1 R5–R6) : c’est une lecture des mots, une heuristique
de la même force que « écrire un script dans le projet et le lancer », qu’Auto laisse déjà passer. Elle fait demander pour
un chemin hors du projet, une URL, le réseau, un processus, du code dynamique, un dossier courant qu’on découpe ou remonte
(`dirname`, tranche, `with_name`…) et un débogueur ouvert sur le réseau (`--inspect=0.0.0.0`, `debugpy --listen 0.0.0.0`).
Limites connues : un nom construit morceau par morceau (`'.e'+'nv'`) n’est pas vu, et `uv run --with paquet` télécharge
dans un cache hors du projet sans demander, comme les installations DANS le projet.

## Où c’est décidé

- `hooks/ApprovalPolicy.kt` : classifieur pur (outil + arguments → ActionKind → ALLOW/ASK/DENY selon le niveau).
- `hooks/ApprovalBroker.kt` : le seul endroit qui applique la décision (refus dur avant la liste « Toujours »,
  `AllowSource.MODE_POLICY` pour un passage automatique, `autoRan` pour « Fait automatiquement » — la ligne n’est PAS
  encore affichée sur la carte d’outil en 2.2, revue B1 R1 S4).
- Pas encore branché (revue B1 R1 S3/S5) : le niveau propre à un agent (`ApprovalLevelOverrides`, aucun appelant) et la
  porte native du moteur Outlaw (elle ne lit pas les niveaux ; seul le broker les applique).
- `hooks/ApprovalLevel.kt` : niveaux, choix (avec Plan), résolution agent > projet > global > Auto, migration.
- Point de restauration : `ChatSession` prend déjà un instantané avant chaque tour (tous niveaux) ; « Annuler » sur la
  carte de diff restaure (`TurnCheckpoints`).
