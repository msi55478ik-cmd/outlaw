# Outlaw — audit du démarrage et du premier lancement (base f85f8e7c, 2.2.0-beta2)

Guest, 2026-10-26 11:27Z : « Fait un bon écran de démarrage outlaw, il est confus ».
Regardé sur les goldens committés (720×1612, fr sombre / fr clair / ar sombre RTL) et dans le code.

## Ce que voit une nouvelle personne aujourd’hui, dans l’ordre

| # | Écran | Code | Ce qu’on lui demande |
|---|---|---|---|
| 0 | Splash système (icône A sur plaque sombre, fond page) | values-v31/themes.xml | rien |
| 1 | « Lancement » : tuile verre + 6 mascottes + « Configuration de ton espace de travail » + points | StartupScreens.kt StartupLoadingScreen (stage CHECKING, et INITIALIZING à CHAQUE lancement) | rien — mais 2e splash, texte faux (rien ne se configure) |
| 2 | Bienvenue + langue : logo, 6 mascottes, « Ton atelier de code, dans ta poche. », 4 lignes avec tuiles colorées (moteurs, Ubuntu 24.04 sans root, 8 outils MCP, clés), pastille langue, « Continuer » | FirstRunScreens.kt FirstRunLanguageStep | la langue |
| 3 | « Ton moteur » : 9 moteurs (Outlaw, Antigravity, Claude Code, DeepSeek, OpenCode, Cursor, Copilot, Hermes, OpenClaw) avec version / taille / « pas installé » | FirstRunEngineStep | un moteur parmi 9 |
| 4 | « Linux sur ton téléphone » : taille, estimation 4G, « Télécharger » | FirstRunRuntimeStep | un tap |
| 4b | Téléchargement / installation (barre, vitesse, réseau faible, interrompu) | idem | attendre (rien d’autre à faire) |
| 5 | « Connecter <moteur> » : TOUTE la page Moteurs embarquée (AgentRoute) | FirstRunSignInStep | se connecter ou coller une clé, dans une page pleine de réglages |
| 6 | Feuille « Nouveau projet » : nom, source (Nouveau / Dossier / Git / Zip), modèle Android, Moteur (2e fois !), Validations (Demander / Auto / Plan), dossier | ProjectSheet (inFirstRun) | 5 décisions |
| 7–9 | « Tâches en arrière-plan » en 3 sous-étapes : notifications, batterie, protection | OnboardingScreens.kt BackgroundTaskSetupScreen (READY && !backgroundSetupComplete) | 3 autorisations système |
| → | Poste (accueil) avec 3 suggestions | PosteScreen EmptyFirst | — |

Total : jusqu’à 9 écrans et ~12 décisions avant de pouvoir écrire un premier message. Les points disent « 5 étapes » mais il y en a 8.

## Ce qui est confus

1. **Double splash.** Splash système (icône sur plaque) puis un 2e écran différent (tuile verre + parade de mascottes) qui annonce « Configuration de ton espace de travail » à chaque ouverture, même quand tout est déjà installé. On croit que l’app réinstalle quelque chose.
2. **Trop d’étapes, ordre technique.** L’ordre suit l’architecture (langue → moteur → Linux → connexion → projet → permissions), pas ce que la personne veut (écrire à son agent).
3. **Jargon dès la bienvenue.** « Ubuntu 24.04 sans root », « 8 outils MCP », « moteurs », « PRoot/ACP » dans les sous-titres, versions de CLI, tailles en Mo de chaque moteur.
4. **Choix trop large et non expliqué.** 9 moteurs alors qu’une personne veut juste « que l’IA marche ». Rien ne dit qu’il faut un compte OU une clé, ni ce qu’est une clé.
5. **Choix posé deux fois.** Le moteur revient dans la feuille projet.
6. **Connexion = page de réglages entière.** L’étape 5 embarque la page Moteurs complète : listes, modèles, sections repliées.
7. **Projet obligatoire avant le premier message.** Nom, source, modèle Android, mode de validation, dossier — alors que Poste sait déjà démarrer une mission sans projet.
8. **3 écrans de permissions système au démarrage**, avant toute raison de les accorder (rien ne tourne encore en arrière-plan).
9. **Attente sans issue.** Pendant le téléchargement (≈212 Mo, plusieurs minutes en 4G) on ne peut que regarder la barre ; « tu peux quitter » est une phrase, pas un bouton. Pas d’espace libre affiché.
10. **Style hors système.** Tuiles colorées (glace / émeraude / améthyste / or) sur la bienvenue, alors que le look validé interdit les tuiles colorées ; parade de 6 mascottes + une mascotte différente à chaque étape = bruit.
11. **Indicateur d’étape faux.** 5 points pour 8+ écrans.
12. **Thème du splash.** Le splash suit le thème système, l’app suit le réglage Outlaw : si Guest a choisi « sombre » sur un téléphone en clair, flash clair → sombre à chaque lancement.

## À garder

- Reprise du téléchargement (Range), réseau faible, interrompu → « Reprendre » : solide et testé (FirstRunFlowTest).
- Étape dérivée des préférences (survit au kill) — principe gardé.
- Poste EmptyFirst + suggestions comme point d’arrivée.

## À supprimer ou repousser

| Élément | Décision | Moment contextuel |
|---|---|---|
| Écran « Lancement » CHECKING/INITIALIZING | remplacé par le splash système tenu jusqu’à la fin du contrôle, puis même visuel calme (icône seule) | — |
| Langue comme étape | langue de l’appareil par défaut ; lien discret « Français » en bas de la bienvenue | Réglages › Langue |
| Liste de 9 moteurs | 1 choix en mots simples : clé / compte / plus tard | Réglages › Moteurs |
| Page Moteurs embarquée | seulement sur le chemin « compte », et seulement le bouton de connexion | — |
| Feuille projet | retirée du premier lancement | « Nouveau projet » sur Poste |
| Mode de validation | défaut (décision Guest, voie approbations) | carte d’approbation, Réglages |
| Notifications | demandées au moment « Continuer en arrière-plan » (on en a besoin pour suivre le téléchargement) | — |
| Batterie / protection | retirées du démarrage | Réglages › Arrière-plan, et 1re longue mission |
| Parade de mascottes, tuiles colorées, 5 points | retirés | — |
