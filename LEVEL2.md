# Outlaw Studio, niveau 2 : modifier le code source depuis le chat

Niveau 1 (livré sur la branche `atelier`) : l’agent modifie ce qui se recharge sans reconstruire l’app — thème (design
tokens), boucle d’agent, prompts (Atelier), et règles / vaccins / skills / outils du harnais d’auto-amélioration, chaque
changement montré à la personne puis annulable. Niveau 2 : l’agent modifie le **code Kotlin** d’Outlaw lui-même ;
une nouvelle version de l’app est construite, signée, puis installée par la mise à jour intégrée.

## Le circuit

1. **Proposition** (dans le chat) — l’agent travaille sur une copie du dépôt (`/workspace/outlaw-src`, clone
   GitHub en lecture, ou le `source/` de Outlaw Studio). Il produit une branche `studio/<id>` : un patch, son
   résumé, les tests ajoutés. Rien n’est poussé sans la personne.
2. **Validation 1 (Demander)** — la carte montre le diff complet, les fichiers touchés et la liste des invariants
   vérifiés automatiquement (voir « Garde-fous »). « Autoriser » pousse la branche (jeton GitHub de la personne,
   portée `contents:write` sur ce dépôt seulement, gardé dans le coffre de l’app) et ouvre une pull request.
3. **Build CI** — GitHub Actions sur la PR : compilation (0 avertissement Kotlin), tests unitaires, goldens
   Roborazzi, lint, `presec`. Si tout est vert, un job `release-studio` (déclenché seulement sur un tag signé
   `studio-v*` posé par la personne, jamais par l’agent) construit l’APK release et le **signe avec la clé de
   publication gardée en secret CI** (`OUTLAW_UPLOAD_KEYSTORE` + mots de passe, environnement GitHub protégé
   « release » avec relecteur obligatoire = la personne).
4. **Validation 2 (mise à jour)** — l’APK signé est publié en pré-version GitHub ; le canal de mise à jour de
   l’app (`studio`, opt-in, distinct de `stable`) le propose. La carte de mise à jour montre la version, le lien
   vers la PR, le résumé, l’empreinte SHA-256. Android vérifie que la signature est la même que l’app installée.
5. **Retour arrière** — la version précédente reste téléchargeable ; « Revenir à la version précédente »
   réinstalle l’APK N-1 (même clé, `versionCode` supérieur : chaque retour arrière est re-signé comme N+1 avec le
   code de N-1, construit par le même job). Les données de l’app (Atelier, harnais, historique) ne bougent pas.

## Risques et réponses

### Garde de la clé de signature
- La clé de publication ne quitte jamais GitHub : secret d’environnement `release`, accessible seulement au job
  `release-studio`, lui-même protégé par une **revue obligatoire** de la personne et limité aux tags `studio-v*`.
- Le jeton que l’agent utilise (push de branche) n’a **aucun** droit sur les environnements, les secrets, les
  workflows (`.github/workflows/**` est refusé par la règle de protection de branche + CODEOWNERS = la personne)
  ni les tags. Une PR qui touche `.github/`, `gradle/wrapper`, `app/build.gradle*` (signature) ou
  `THIRD_PARTY_NOTICES` est marquée « sensible » et ne peut pas déclencher la release.
- Les PR venant de branches `studio/*` tournent avec `pull_request` (pas `pull_request_target`) : aucun secret
  n’est exposé au code proposé. La release ne construit que le commit déjà fusionné sur `main`.
- Rotation : clé d’upload Play App Signing (révocable) plutôt que la clé d’app elle-même quand l’app passe sur
  le Play Store ; pour le canal direct, procédure de rotation APK Signature Scheme v3 documentée.

### Approbation
- Deux validations humaines distinctes et explicites : la PR (« pousser ce patch ») puis la release (revue de
  l’environnement + tag). Aucune n’est automatique, aucune n’a de « Toujours autoriser ».
- Invariants vérifiés par la CI et refusés s’ils changent : `NeverAutoApproveInvariantTest` (« Demander » ne
  s’approuve jamais seul), moteurs opt-in, aucun secret dans le code (`presec`), la liste
  `AtelierInvariants` / `HarnessSurface`, le hook d’approbation et son mode strict (propriété de la voie
  approbations, CODEOWNERS). Un patch qui modifie ou supprime un de ces tests est refusé par la CI.
- Le critique RRSI (pré-contrôle déterministe porté au niveau 1) tourne aussi sur le diff : fuite du banc,
  branchement sur une tâche précise, contournement d’approbation = refus avant la carte.

### Retour arrière
- Niveau 1 : « Annuler » / « Revenir à cette version » dans le chat et dans Réglages › Outlaw Studio (instantané).
- Niveau 2 : APK N-1 re-signé ; la base de données et les fichiers de l’app sont compatibles en arrière (toute
  migration doit avoir sa migration inverse testée en CI, sinon la PR est refusée).
- Un build qui ne démarre pas : l’updater garde l’APK précédent en cache jusqu’au premier lancement réussi de la
  nouvelle version (marqueur écrit après 30 s sans crash) ; sinon l’app propose le retour au lancement suivant.

## Ce qu’il faut avant de l’activer
- Dépôt GitHub d’Outlaw avec protection de `main`, CODEOWNERS, environnement `release` protégé.
- Workflow `studio-ci.yml` (PR) et `studio-release.yml` (tag) ; canal `studio` dans l’updater intégré.
- Connexion GitHub de la personne dans l’app (jeton à portée minimale, dans le coffre).
- Tests : signature identique, refus des PR sensibles, retour arrière N-1, migration inverse.
