# Outlaw — manifeste de la branche `obsidian`

Ce que la branche `obsidian` réunit et d’où vient chaque pièce. Mis à jour par lane ; une ligne par fait.

## Branches fusionnées
- `agycut2` (1.4.2) — coupure « Demander » à « Autoriser » pour agy, liste d’auto-autorisation sûre (Mode strict),
  `outlaw-apk-build`, journal par tour ; `REL142` versionCode 21 / 1.4.2.
- `atelier` @2a61933e — Outlaw Studio niveau 1 : design tokens en direct, boucle et prompts versionnés,
  `outlaw_config` (natif + MCP agy), dossier Studio dans le workspace, historique / annuler, port RRSI (Apache-2.0),
  `LEVEL2.md` (niveau 2 : modifier le code Kotlin depuis le chat).

## Obsidian & Liquid Glass (v3)
- Maquettes cibles : `files/outlaw_obsidian/v3/`, règles `GUEST_AUDIT_v3.md`, jetons `GUEST_SPEC_v2.json`.
- Médias agent→personne (image, svg, vidéo, audio, mermaid, html, APK) en ligne avec visionneuse ; médias
  personne→agent depuis le « + » du composeur (photo, capture annotée, vidéo d’écran en 6 images, fichiers, @fichiers).
- Mermaid 11.4.1 (MIT) embarqué dans `assets/mermaid/`, notice dans les deux `THIRD_PARTY_NOTICES`.

## Studio — modèle de la boucle d’auto-amélioration : Harness²
- Référence : google-research/harness2 (« Recursive Agent Harnessing for an Open World », Apache-2.0, commit
  1cfe254 lu le 2026-10-24). **Aucun code copié** à ce jour : seul le modèle est repris. Tout port futur ajoute
  sa notice Apache-2.0 aux deux `THIRD_PARTY_NOTICES` (ils ne font que grandir).
- Ce qu’on reprend :
  - **Propose–Probe–Compose** au niveau d’une tâche : proposer des modifications du harnais, les **sonder** sur la
    même tâche (exécutions candidates), puis **composer** un harnais affiné à partir des contrastes de comportement
    entre exécutions — sans vérité terrain.
  - **Huit composants éditables** autour du modèle : prompt système, garde-fous, mémoire, guide des outils,
    sous-agents, skills, scripts, plugins. Dans Outlaw : `prompts/`, `ApprovalGuard`/vaccins, mémoire projet,
    guide d’outils, agents, skills, scripts (`outlaw-apk-build`…), MCP.
  - **Registre de leçons** (niveau harnessing) : chaque tâche laisse des leçons appuyées par des preuves et les
    harnais adoptés ; il guide la proposition suivante.
- Côté app aujourd’hui : la feuille « Auto-amélioration » du Studio (`ObsidianStudio.kt`) montre les propositions
  (résumé, preuve, cause, gain prévu, risque), Garder / Jeter, Annuler la dernière, versions. Un worker dédié pourra
  étendre le backend (`outlaw/selfimprove/`) vers la boucle complète.
