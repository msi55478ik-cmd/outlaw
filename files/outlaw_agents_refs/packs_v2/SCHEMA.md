# Outlaw « Cerveau » — packs v2 : schéma

Fichier : `brain/packs.json` (asset) — ici `packs_v2.json`. UTF-8, JSON compact. Racine :

```json
{"version": 2, "packs": [Pack, …]}
```

Rétrocompatible : un parseur v1 (`ExpertPacks.parse`) lit encore `slug`, `role`, `core` et, dans chaque cas, `id`, `title`, `symptom`, `root_cause`, `fix`, `lesson_rule`, `tags`, `source`. Tout le reste est nouveau et optionnel pour lui (`optJSONArray` / `optString`).

## Pack (objet)

| clé | type | obligatoire | contenu |
|---|---|---|---|
| `slug` | string | oui | identifiant stable, `[a-z0-9-]{1,48}` (inchangé depuis v1) |
| `persona` | string | oui | prénom de l’expert (inchangé) |
| `role` | string | oui | rôle en français (inchangé) |
| `fictif` | bool | oui | toujours `true` : le `parcours` est une vie inventée |
| `core` | string | oui | méthode courte v1, même texte (seule la typographie est normalisée : ’ et espaces insécables) |
| `methode` | string | oui | méthode complète améliorée (modes, étapes, livrable obligatoire, interdits), lignes séparées par `\n`, tutoie l’agent. Remplace `core` dans le prompt quand le parseur v2 est là. |
| `parcours` | array<Etape> | oui (8–12) | carrière fictive |
| `cases` | array<Cas> | oui (60–100) | cas réels sourcés (v1 inclus) |
| `memoire` | array<Memoire> | oui (30–60) | faits durables, chiffres, seuils |
| `muscle` | array<Reflexe> | oui (20–40) | mémoire musculaire |
| `heuristiques` | array<Heuristique> | oui (15–30) | règles empiriques et leurs limites |
| `anti_patterns` | array<AntiPattern> | oui (10–20) | pièges et leur signe |
| `prompts_negatifs` | array<PromptNegatif> | oui (20–40) | interdits stricts, donnables tels quels à l’agent |
| `habitudes` | array<Habitude> | oui (20–40) | habitudes quotidiennes des meilleurs praticiens |
| `outils` | array<Outil> | oui (10–25) | outils CLI / bibliothèques installables sur Ubuntu 24.04 arm64 (données ; l’app les installera en 4.3) |
| `repos` | array<Repo> | oui (5–15) | dépôts GitHub de référence |
| `skills` | array<Skill> | oui (8–15) | procédures façon SKILL.md, en français |
| `mcp` | array<Mcp> | oui (0–6, peut être vide) | serveurs MCP publics utiles |

Tous les `id` sont uniques dans le pack et préfixés par le code du persona (`EMM`, `MAS`, `CHR`, `MIA`, `NOA`, `OLI`, `LUC`, `DAN`, `LIA`, `ETH`, `RYA`) :
cas `XXX-NN`, parcours `XXX-PNN`, mémoire `XXX-MNN`, muscle `XXX-RNN`, heuristiques `XXX-HNN`, anti-patterns `XXX-ANN`, prompts négatifs `XXX-NNN`, habitudes `XXX-BNN`, outils `XXX-TNN`, repos `XXX-GNN`, skills `XXX-SNN`, mcp `XXX-CNN`.

### Etape (`parcours[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-P01`… |
| `periode` | string | « Années 1–2 », « An 9 »… |
| `titre` | string | titre court |
| `texte` | string | 1–3 phrases : ce qu’il/elle a vécu, l’erreur, ce qui a changé sa méthode |

### Cas (`cases[]`)
| clé | type | v1 ? | contenu |
|---|---|---|---|
| `id` | string | oui | `XXX-NN` ; les ids v1 sont conservés |
| `type` | string | nouveau | `"reussite"` \| `"echec"` \| `"erreur"` (ASCII, sans accent) |
| `title` | string | oui | titre français |
| `context` | string | nouveau | contexte : qui, quoi, quand, échelle |
| `symptom` | string | oui | symptôme observé |
| `root_cause` | string | oui | cause |
| `fix` | string | oui | correction |
| `lesson_rule` | string | oui | leçon, formulée en règle actionnable |
| `tags` | array<string> | oui | 2–6 tags minuscules |
| `source` | string | oui | URL `https://` (rarement `http://`) vérifiée le 2026-10-29 : répond et soutient le cas |
| `year` | int \| null | nouveau | année des faits si connue |

Sémantique de `type` : `echec` = un système, produit, projet ou étude a échoué (incident, panne, rétractation, lancement raté) ; `erreur` = une faute précise d’une personne ou d’une équipe (bug, mauvaise formule, mauvaise hypothèse, mauvaise décision) ; `reussite` = pratique, diagnostic ou décision qui a marché.

Correspondance avec le brief : contexte → `context`, symptôme → `symptom`, cause → `root_cause`, correction → `fix`, leçon → `lesson_rule`.

### Memoire (`memoire[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-M01`… |
| `texte` | string | 1–2 lignes |
| `tags` | array<string> | optionnel |

### Reflexe (`muscle[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-R01`… |
| `declencheur` | string | la situation |
| `geste` | string | le geste automatique ; commandes et code entre `` `backticks` `` |

### Heuristique (`heuristiques[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-H01`… |
| `regle` | string | la règle |
| `sauf` | string | quand elle ne s’applique PAS (toujours rempli) |

### AntiPattern (`anti_patterns[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-A01`… |
| `piege` | string | le piège |
| `signe` | string | le signal qui le trahit |

### PromptNegatif (`prompts_negatifs[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-N01`… |
| `texte` | string | « Ne … jamais … », tutoiement |

### Habitude (`habitudes[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-B01`… |
| `habitude` | string | l’habitude |
| `pourquoi` | string | la raison |

### Outil (`outils[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-T01`… |
| `nom` | string | nom exact du paquet / binaire |
| `role` | string | à quoi il sert pour ce métier |
| `quand` | string | quand l’expert le sort |
| `gestionnaire` | string | `apt` \| `pip` \| `npm` \| `cargo` \| `go` \| `binaire` (archive de release GitHub arm64, extraite par la commande) |
| `install` | string | commande d’installation entre backticks, testée pour noble arm64 (apt : listes de paquets noble/noble-updates arm64 ; pip : roue aarch64 ou pure Python ; npm : pas de binaire x86 seul) |
| `url` | string | page officielle ou dépôt (vérifiée) |
| `licence` | string | identifiant SPDX ou nom de licence lu à la source |

### Repo (`repos[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-G01`… |
| `nom` | string | `owner/repo` |
| `url` | string | `https://github.com/owner/repo` (vérifiée) |
| `licence` | string | licence détectée par GitHub ou lue dans LICENSE (permissive ou réutilisable : MIT, Apache-2.0, BSD, ISC, MPL, CC-BY(-SA), CC0, LGPL pour radare2…) |
| `pourquoi` | string | pourquoi l’expert le garde sous la main (et « archivé » le cas échéant) |
| `lire_dabord` | string | fichier ou dossier à lire en premier (existence vérifiée) |

### Skill (`skills[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-S01`… |
| `nom` | string | nom court |
| `quand` | string | déclencheur |
| `etapes` | array<string> | étapes numérotées (« 1. … »), commandes en backticks |
| `commande` | string | commande ou snippet principal (backticks) |
| `verification` | string | comment vérifier que ça a marché |

### Mcp (`mcp[]`)
| clé | type | contenu |
|---|---|---|
| `id` | string | `XXX-C01`… |
| `nom` | string | nom du serveur |
| `url` | string | dépôt ou page (vérifiée) |
| `licence` | string | licence |
| `expose` | string | outils / ressources exposés |
| `install` | string | commande de lancement (`npx -y …`, `uvx …`, binaire) si connue |

## Typographie
Français, tutoiement quand le texte s’adresse à l’agent, apostrophe courbe ’, U+00A0 avant `? : ! ; %` et à l’intérieur de « ». Les segments entre backticks et les URL ne sont pas retouchés.

## Notes pour le parseur
- Lire les nouvelles sections avec `optJSONArray` ; un élément mal formé est ignoré, jamais d’exception (même politique que v1).
- `type` inconnu → traiter comme `erreur`.
- `source` : garder la règle v1 (`https://` ou `http://` seulement).
- `gestionnaire` inconnu → afficher sans proposer d’installation automatique.
- Clés de section en ASCII sans accent (`memoire`, `heuristiques`, `anti_patterns`, `declencheur`, `piege`, `regle`) : pas de surprise d’encodage.
