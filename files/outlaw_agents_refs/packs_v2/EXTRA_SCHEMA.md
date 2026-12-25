# Extension v2.1 — prompts négatifs, habitudes, boîte à outils (fichier séparé par pack)  — VERSION 2 (remplace la précédente)

Écris /home/user/tab/tasks/35a07c36-a9b8-420f-bffa-4fc0365fa0ce/MY/packs/<slug>.extra.json :
{
 "slug": "<slug>",
 "prompts_negatifs": [ {"id":"XXX-N01","texte":"Ne … jamais …"} ],
     // 20–40 : ce que l’expert ne fait ou ne dit JAMAIS, formulé comme interdit strict donnable tel quel à l’agent (tutoiement), concret, vérifiable, propre au métier (pas « ne mens pas »)
 "habitudes": [ {"id":"XXX-B01","habitude":"…","pourquoi":"…"} ],
     // 20–40 : habitudes quotidiennes des meilleurs praticiens (rituels de début/fin de tâche, hygiène, routines), avec la raison
 "outils": {
   "paquets": [ {"id":"XXX-T01","nom":"ripgrep","role":"à quoi il sert","quand":"quand l’expert le sort","gestionnaire":"apt|pip|npm|cargo|go","install":"`apt-get install -y ripgrep`","url":"https://… (page officielle ou dépôt)","licence":"MIT"} ],
       // 10–25 outils réels (CLI, bibliothèques, linters, analyseurs) installables sur Ubuntu 24.04 arm64 (PRoot sur Android, sans root réel, sans systemd, sans GUI). Rien de propriétaire seul ni d’inassemblable sur arm64.
   "repos":   [ {"id":"XXX-G01","nom":"owner/repo","url":"https://github.com/owner/repo","licence":"MIT","pourquoi":"…","lire_dabord":"README.md ou dossier/fichier précis"} ],
       // 5–15 dépôts GitHub réels (code de référence, checklists, awesome-lists, guides de style, jeux de données) sous licence permissive ou clairement réutilisable (MIT, Apache-2.0, BSD, CC-BY, CC0, MPL… ; pas « no license », pas NC/ND sauf mention « lecture seule » explicite à éviter)
   "skills":  [ {"id":"XXX-S01","nom":"…","quand":"…","etapes":["1. …","2. …"],"commande":"`…`","verification":"comment vérifier que ça a marché"} ],
       // 8–15 procédures écrites par toi façon SKILL.md, en français, exécutables par l’agent (4–10 étapes)
   "mcp":     [ {"id":"XXX-C01","nom":"…","url":"https://…","licence":"…","expose":"outils/ressources exposés","install":"`npx -y …` ou `uvx …`"} ]
       // 0–6, optionnel : serveurs MCP publics réels utiles à ce métier ; vérifiés seulement
 }
}
Vérification obligatoire (rien d’inventé) :
- Chaque `url` passe check_url.py (OK).
- Dépôts GitHub : `https://api.github.com/repos/owner/repo` (existe, champ `license.spdx_id`, champ `archived`) ; recopie la licence SPDX lue. Un dépôt sans licence ou à licence non réutilisable est retiré. Vérifie que le fichier « lire_dabord » existe (`https://api.github.com/repos/owner/repo/contents/<chemin>` répond 200).
- Paquets, existence ET arm64 : apt → `https://packages.ubuntu.com/noble/arm64/<nom>` (ou `/noble/<nom>` et l’architecture arm64 listée) ; pip → `https://pypi.org/pypi/<nom>/json` (200 ; roue pure Python `py3-none-any` ou roue `aarch64`/`manylinux…aarch64`, sinon note qu’il compile depuis les sources) ; npm → `https://registry.npmjs.org/<nom>` (200 ; pas de binaire x86 seul) ; cargo → `https://crates.io/api/v1/crates/<nom>` ; go → module public. Licence lue dans les métadonnées du registre.
- Serveurs MCP : dépôt ou paquet npm/pypi existant (mêmes règles), licence lue.
- Journal : ajoute ces vérifications à MY/packs/<slug>.urls.tsv (même format ; mets « extra » dans la colonne via).
- Si l’API GitHub te limite (60 req/h sans jeton), espace les requêtes ; un dépôt non vérifiable est retiré.
Langue : français, tutoiement, ’, U+00A0 avant ? : ! ; % et dans « ». Sécurité / rétro : défensif uniquement (analyse, détection, durcissement ; aucun framework d’exploit, aucun outil de cassage ou de contournement).
Taille : vise ≤ 120 Ko par fichier extra.
