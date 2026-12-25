# Mesures prises dans le code source — tour 3

Toutes les valeurs viennent du code, pas de captures. Licences permissives seulement. Chaque nombre a son fichier et sa ligne.

| Projet | Licence | Commit lu | Préfixe des chemins |
|---|---|---|---|
| Buzz by Block, appli mobile (Flutter) | Apache-2.0 | 44b3c48 | `block/buzz` |
| Material Components Android | Apache-2.0 | 66b0eeb | `material-components-android/lib/java/com/google/android/material/` |
| Jetpack Compose Material 3 (androidx) | Apache-2.0 | b2de13e15 (androidx-main) | `androidx/compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/` |
| OpenClaw, appli Android (Kotlin/Compose) | MIT | 5aa6d59 | `openclaw/apps/android/app/src/main/java/ai/openclaw/app/ui/` |
| OpenMausBot (client web, hors `enterprise/`) | Apache-2.0 | 542f8e5 | `OpenMausBot/src/components/` |

Unités : Flutter et Compose comptent en dp ; MausBot est en px CSS (1 px CSS = 1 dp sur téléphone).

Rien n'a été trouvé pour Clawboo, OpenBot, Rerun : pas de client mobile en source ouverte qu'on puisse lire. Open WebUI n'est pas pris : sa licence actuelle ajoute une clause de marque à la BSD-3.

## 1. Buzz : grille et rayons (la base)

| Jeton | Valeur | Source |
|---|---|---|
| Grille | 2 · 4 · 8 · 12 · 16 · 20 · 24 dp | `mobile/lib/shared/theme/grid.dart:9-27` |
| Marge de page (« gutter ») | 20 dp | `grid.dart:24` |
| Rayon conteneur / bulle / carte | 22 dp | `mobile/lib/shared/theme/app_theme.dart:24` |
| Rayon dialogue | 24 dp | `app_theme.dart:27` |
| Rayon petit (zone de toucher, ink) | 8 dp | `app_theme.dart:20` |

## 2. Buzz : en-tête du salon / du chat

| Élément | Valeur | Source |
|---|---|---|
| Hauteur de la barre (sous la barre d'état) | 56 dp minimum | `mobile/lib/shared/widgets/buzz_navigation_metrics.dart:2`, `shared/widgets/frosted_app_bar.dart:16` |
| Marge haute et basse du titre | 8 + 8 dp | `frosted_app_bar.dart:38` |
| Titre centré | oui (`centerTitle: true`) | `mobile/lib/features/channels/channel_detail_page.dart:853` |
| Titre | 16 sp, poids 600, interligne 22 | `channel_detail_page/app_bar.dart:73-74` + `shared/theme/text_theme.dart:72-76` |
| Sous-titre (« 4 membres » / « en ligne ») | 14 sp, 400, interligne 1,25, couleur texte à 65 % | `app_bar.dart:116-119` + `text_theme.dart:114-118` |
| Zone de toucher du titre | 48 dp minimum, ouvre les réglages du salon | `app_bar.dart:46-48` |
| Pastille de présence | 6 × 6 dp | `app_bar.dart:91-92` |

Remarque : Buzz a aussi un style « titre de salon » 20 sp gras (`message_typography.dart:67-74`), mais l'en-tête affiche en fait 16 sp / 600.

## 3. Buzz : messages

| Élément | Valeur | Source |
|---|---|---|
| Avatar d'un message | 36 dp, rond | `mobile/lib/shared/theme/message_typography.dart:8`, `channel_detail_page/message_bubble.dart:526-533` |
| Écart avatar → texte | 12 dp | `message_typography.dart:17` |
| Largeur max d'une bulle | 2/3 de l'écran | `message_typography.dart:20` |
| Texte du message | 15 sp, 400, interligne 20 | `message_typography.dart:22-28` |
| Nom de l'auteur | 15 sp, 600, interligne 17 | `message_typography.dart:31-37` |
| Heure | 13,1 sp, 400 | `message_typography.dart:49-55` |
| Écart nom → heure | 4 dp | `message_bubble.dart:273` |
| Bulle : rayon | 22 dp, les 4 coins | `features/channels/message_content/bubble_shape.dart:7` |
| Bulle : marge intérieure | 16 dp à gauche et à droite, 8 dp en haut et en bas (16 dp en bas s'il y a des réactions) | `features/channels/message_content.dart:512-518` |
| Écart entre deux auteurs | 16 dp au-dessus du nouveau groupe | `message_bubble.dart:145` |
| Écart entre deux messages du même auteur | 2 dp (dernier du groupe), 1 dp sinon | `message_bubble.dart:176-180` |
| Agent qui tape | bulle 16/8 dp, rayon 22, 3 points sur 24 dp de haut | `features/channels/agent_typing_bubble.dart:13-21` |

## 4. Buzz : réactions

| Élément | Valeur | Source |
|---|---|---|
| Puce de réaction | hauteur 28 dp, largeur min 48 dp, rayon 14 (moitié de la hauteur) | `features/channels/reaction_row.dart:37-38`, `:286` |
| Marge intérieure de la puce | 8 dp à gauche et à droite | `reaction_row.dart:281` |
| Emoji dans la puce | 16 dp | `reaction_row.dart:47` |
| Écart emoji → nombre | 6 dp | `reaction_row.dart:39` |
| Nombre | 13,1 sp, 500 | `message_typography.dart:58-64` |
| Écart entre puces | 4 dp (en ligne et entre lignes) | `reaction_row.dart:235-236` |
| Bouton « + » | 40 dp de large | `reaction_row.dart:42` |
| Puce non choisie | fond « surfaceContainerHighest », filet « outlineVariant » 1 dp | `reaction_row.dart:283-292` |
| Puce choisie | fond accent à 10 %, filet accent à 40 % | `reaction_row.dart:283-292` |
| Réactions groupées (mode compact) | pastille rayon 22, bord blanc 2 dp, qui chevauche la bulle de 16 dp | `reaction_row.dart:196-202`, `message_bubble.dart:183` |

## 5. Buzz : ligne « 2 réponses » d'un fil

| Élément | Valeur | Source |
|---|---|---|
| Hauteur min de la ligne | 44 dp, rayon 22 | `features/channels/reply_summary_link.dart:99-101` |
| Mini-avatars | 20 dp, au plus 3, décalés de 12 dp (chevauchement) | `features/channels/small_avatar.dart:22`, `reply_summary_link.dart:47`, `:205-213` |
| Texte « 2 replies » | 14 sp, 500, couleur secondaire | `reply_summary_link.dart:55`, `:179` + `text_theme.dart:86-90` |
| Trait courbe qui relie la bulle au fil | rayon 11 dp | `reply_summary_link.dart:237` |
| Agents au travail dans le fil | pastille 6/4/8/4 dp, rayon 12, 2 avatars max puis « +N », 3 points de 5 dp | `reply_summary_link.dart:124-133`, `:48`, `:165` |

## 6. Buzz : barre de saisie

| Élément | Valeur | Source |
|---|---|---|
| Rayon (replié) | 26 dp (24 + 2) | `features/channels/compose_bar/layout.dart:285` |
| Marge intérieure | 8 dp | `layout.dart:310` |
| Texte saisi | 16 sp, interligne 20, 1 à 5 lignes | `layout.dart:351-353` + `text_theme.dart:100-104` |
| Bouton Envoyer | 36 × 36 dp, icône 18 dp | `compose_bar/send_button.dart:16-18`, `:33` |
| Hauteur totale sur une ligne | ≈ 52 dp (8 + 36 + 8, calculé) | — |

## 7. Buzz : réglages et feuilles

| Élément | Valeur | Source |
|---|---|---|
| Ligne de réglage | 16 dp en haut et en bas, donc ≈ 52 dp sur une ligne | `mobile/lib/shared/widgets/app_list.dart:12` |
| Icône à gauche | 22 dp, puis 16 dp d'écart | `app_list.dart:65-68` |
| Titre | 16 sp (bodyLarge) | `app_list.dart:77` |
| Valeur à droite | 14 sp, couleur secondaire, alignée à droite, 180 dp max, coupée par « … » | `app_list.dart:8`, `:104-112` |
| Poignée de feuille | 32 × 4 dp, rond, couleur à 40 %, 8 dp sous le haut | `shared/widgets/buzz_sheet_header.dart:36`, `:137-141` |

## 8. Buzz : visionneuse d'image

| Élément | Valeur | Source |
|---|---|---|
| Boutons ronds | 48 dp, fond blanc à 16 %, icône blanche 24 dp | `features/channels/media_viewer_page/image_controls.dart:95-105` |
| Barre du bas | Répondre à gauche, points de page au centre (48 dp de haut), « … » à droite ; marges 24/8/24 | `image_controls.dart:21-53` |
| Fermer | en haut à droite, à 24 dp du bord | `features/channels/media_viewer_page.dart:656-660` |
| Zone de l'image | 48 + 8 dp sous le haut, 56 + 16 dp au-dessus du bas | `image_controls.dart:140-145` |

Buzz n'affiche pas « 3 / 12 » : il met des points. Pour un compteur en texte, voir OpenClaw (§ 11).

## 9. Buzz : carte d'approbation (bureau seulement)

L'appli mobile Buzz n'a pas de carte d'approbation dans le fil : la demande passe par l'onglet Activité (« Approval requested », `features/activity/feed_item.dart:58`). La carte du bureau : rayon 8 px, marge 12 px, titre 14 px 500, texte 12 px (`desktop/src/features/workflows/ui/WorkflowApprovalCard.tsx:16-26`). Le meilleur modèle à copier est celui de MausBot (§ 12).

## 10. Material 3 (code officiel)

| Élément | Valeur | Source |
|---|---|---|
| Poignée de feuille | 32 × 4 dp, rayon 2, couleur onSurfaceVariant | MDC `bottomsheet/res/values/tokens.xml:31-33`, `bottomsheet/res/drawable/m3_bottom_sheet_drag_handle.xml:20-21` |
| Marge autour de la poignée | 22 dp en haut et en bas (Compose) | androidx `SheetDefaults.kt:808-809` |
| Zone de toucher de la poignée | 48 × 48 dp, 20 dp en bas | MDC `bottomsheet/res/values/styles.xml:89-91`, `dimens.xml:28` |
| Feuille : coins | « extra large » en haut (28 dp), largeur max 640 dp | androidx `tokens/SheetBottomTokens.kt:27-28`, `SheetDefaults.kt:556` |
| Ligne de liste : 1 / 2 / 3 lignes | 56 / 72 / 88 dp | androidx `tokens/ListTokens.kt:180-181`, `:347-348`, `:323-324` |
| Ligne de liste : marges | 16 dp à gauche et à droite, 10 dp en haut et en bas, 12 dp entre éléments | `ListTokens.kt:171-172`, `:338-339`, `:326-327`, `:45-46`, `:42-43` |
| Ligne de liste : avatar / icône | 40 dp / 24 dp | `ListTokens.kt:147-148`, `:156-157` |
| Ligne de liste : textes | titre bodyLarge (16 sp), sous-texte bodyMedium (14 sp), valeur à droite labelSmall (11 sp) | `ListTokens.kt:126-127`, `:320-321`, `:344-345` |
| Tiroir : élément | 56 dp de haut, rond complet, 336 dp de large | androidx `tokens/NavigationDrawerTokens.kt:42-49` |
| Tiroir : largeur, coins, icône, texte | 360 dp max, grands coins côté fin, icône 24 dp, labelLarge | `NavigationDrawerTokens.kt:64-68`, `:79-80`, `:106-107` |
| Tiroir : marges de l'élément | 12 dp de chaque côté de la forme, icône → texte 12 dp, 28 dp de marge texte | MDC `navigation/res/values/dimens.xml:36-42` |
| Voile derrière le tiroir ou la feuille | noir (scrim) à 32 % | androidx `tokens/ScrimTokens.kt:22-25` |
| Bouton icône | cible 48 × 48 dp, forme 40 dp, icône 24 dp | androidx `InteractiveComponentSize.kt:47-53`, `tokens/SmallIconButtonTokens.kt:24-25`, `:39-40` |
| Barre du haut (petite) | 64 dp, titre titleLarge (22 sp) | androidx `tokens/AppBarSmallTokens.kt:25-32` |
| Dialogue | coins « extra large » (28 dp), titre headlineSmall, texte bodyMedium, boutons labelLarge | androidx `tokens/DialogTokens.kt:33-34`, `:45-58` |

## 11. OpenClaw (Android natif, MIT)

| Élément | Valeur | Source |
|---|---|---|
| Échelle de texte | titre 17 sp 600 / 22 ; corps 14 / 19 ; légende 12 / 16 ; libellé 14 600 / 18 | `design/ClawTheme.kt:330-336` |
| Espacements | 4 · 8 · 12 · 16 · 24 dp ; cible 48 dp ; contrôle peint 36 dp ; icône 18 dp | `design/ClawTheme.kt:66-80` |
| Rayons | ligne 6, bouton 10, panneau 12, feuille 16, pilule 18 dp | `design/ClawTheme.kt:83-91` |
| Bulle de l'utilisateur | rayon 24 dp, marge 12 dp de côté et 8 dp en haut et en bas, 78 % de la largeur max | `chat/ChatMessageViews.kt:132-139`, `:146-150` |
| Réponse de l'agent | pas de bulle (fond transparent, coins 0), pleine largeur, marge 12/4 dp | `ChatMessageViews.kt:132-139`, `:146` |
| Écart entre éléments d'un message | 4 dp ; entre messages 8 dp | `ChatMessageViews.kt:140`, `:111` |
| Ligne « au travail » | petite icône 18 × 20 dp, 10 dp d'écart, texte 14 sp en gris | `ChatMessageViews.kt:338-350`, `chat/ChatWorkingIndicator.kt:256-261` |
| Visionneuse : fermer | rond 48 dp en haut à droite, 12 dp du bord, fond blanc à 16 %, icône 18 dp | `chat/ChatImageViewer.kt:139-147` |
| Visionneuse : zone de l'image | 12 dp de côté, 68 dp en haut, 64 dp en bas | `ChatImageViewer.kt:120` |
| Visionneuse : pastilles du bas | 48 dp de haut (64 dp si le texte est long), 4 dp d'écart, légende 12 sp | `ChatImageViewer.kt:150-151`, `:173-178` |

À ne pas copier : OpenClaw affiche la durée à côté de « au travail » (`ChatMessageViews.kt:345`). Notre règle l'interdit.

## 12. OpenMausBot (Apache-2.0, hors `enterprise/`)

| Élément | Valeur | Source |
|---|---|---|
| Carte « il te faut » (approbation) | rayon 18 dp, marge 16 dp de côté, 12 en haut, 14 en bas, largeur max 560 | `AskCard.tsx:68` |
| En-tête de carte | 13 sp / 18, icône bouclier 15 dp, 6 dp d'écart, couleur secondaire | `AskCard.tsx:17`, `PendingApproval.tsx:195-196` |
| Ce qui sera envoyé (résumé) | 15 sp, 500, interligne 22, couleur du texte | `AskCard.tsx:73`, `PendingApproval.tsx:219` |
| Explication | 14 sp / 20, couleur secondaire | `AskCard.tsx:92` |
| Détail exact (replié par défaut) | boîte rayon 12, marge 12/8, fond texte à 4,5 %, 13 sp (12 sp en mono), 160 dp de haut max avec défilement | `AskCard.tsx:108-109`, `PendingApproval.tsx:234-237` |
| Boutons | pilules, 36 dp de haut (44 dp au doigt), marge 16, 14 sp 500 ; alignés à droite, 8 dp d'écart, 12 dp sous le texte | `AskCard.tsx:278-279`, `PendingApproval.tsx:233` |
| Ordre des boutons | Refuser (calme) puis Autoriser (plein) | `PendingApproval.tsx:300-304` |
| Bulle simple | rayon 18, marge 12/7, largeur min 36 | `chat-bubble.ts:14` |
| Bulles groupées | coin côté auteur réduit à 6 dp quand un message suit ou précède | `chat-bubble.ts:43-44` |
| Bulle longue | rayon 16, marge 16/10, 15 sp | `chat-bubble.ts:29` |
| Après décision | une seule ligne 13 sp / 20 avec une icône 14 dp (✓, ✕ ou horloge) | `ApprovalCard.tsx:389-399` |

## À appliquer à Outlaw

1. Grille : 2 · 4 · 8 · 12 · 16 · 20 · 24 dp, et rien d'autre. Marge de page 20 dp, comme Buzz (`grid.dart:9-27`).
2. En-tête du salon et du chat d'agent : 56 dp de haut, titre centré 16 sp 600 (le nom de l'agent ou du salon), sous-titre 14 sp à 65 % (« 3 agents » / « en ligne »). Le tout fait un bouton de 48 dp qui ouvre les réglages (Buzz `app_bar.dart:46-119`, `buzz_navigation_metrics.dart:2`).
3. Messages du salon : avatar 36 dp, 12 dp d'écart, nom 15 sp 600, heure 13 sp, texte 15/20 sp (Buzz `message_typography.dart:8-55`).
4. Rythme : 16 dp avant un nouvel auteur, 2 dp entre deux messages du même auteur, sans répéter l'avatar (Buzz `message_bubble.dart:145`, `:176-180`).
5. Bulle de l'utilisateur : rayon 22 dp, marge 16/8 dp, largeur max 2/3 (Buzz `bubble_shape.dart:7`, `message_content.dart:512-518`). Réponse de l'agent sans bulle, en pleine largeur (OpenClaw `ChatMessageViews.kt:132-146`).
6. Puce de réaction : 28 dp de haut, 48 dp de large au minimum, ronde, emoji 16 dp, nombre 13 sp 500, 4 dp entre puces. Filet 1 dp quand elle n'est pas choisie ; quand elle l'est, fond #0B3D91 à 10 % et filet à 40 % (Buzz `reaction_row.dart:37-47`, `:281-292`).
7. Ligne de fil « 2 réponses » : 44 dp de haut, rayon 22, jusqu'à 3 mini-avatars de 20 dp décalés de 12 dp, texte 14 sp 500 en gris, trait courbe de rayon 11 vers la bulle (Buzz `reply_summary_link.dart:47-237`).
8. Carte d'approbation, la même dans le chat et dans le salon : rayon 18, marge 16/12/14, en-tête 13 sp avec un bouclier de 15 dp, puis ce qui sera envoyé en 15 sp 500. Le détail exact est replié, dans une boîte de rayon 12. Deux pilules de 44 dp alignées à droite, Refuser puis Autoriser (MausBot `AskCard.tsx:68-109`, `:278-279`, `PendingApproval.tsx:233-304`). Une fois décidée, la carte devient une ligne 13 sp avec ✓ (`ApprovalCard.tsx:389-399`).
9. Barre de saisie : rayon 26 dp, marge 8 dp, texte 16/20 sp sur 1 à 5 lignes, bouton Envoyer de 36 dp avec une icône de 18 dp, environ 52 dp de haut en tout (Buzz `compose_bar/layout.dart:285-353`, `send_button.dart:16-33`).
10. Feuille du modèle : poignée 32 × 4 dp à 22 dp du haut, coins 28 dp, voile à 32 %. Lignes de 56 dp (72 dp avec une description), marges 16 dp, titre 16 sp, sous-texte 14 sp (M3 `SheetDefaults.kt:808`, `SheetBottomTokens.kt:27-37`, `ListTokens.kt:171-348`, `ScrimTokens.kt:25`).
11. Réglages : lignes de 52 à 56 dp, icône 22 dp puis 16 dp d'écart, titre 16 sp, valeur actuelle à droite en 14 sp gris, 180 dp max, coupée par « … » (Buzz `app_list.dart:8-112`, M3 `ListTokens.kt:180`).
12. Tiroir : éléments de 56 dp en pilule, 12 dp de marge de chaque côté, icône 24 dp, 12 dp avant le texte, voile à 32 % (M3 `NavigationDrawerTokens.kt:42-49`, MDC `navigation/res/values/dimens.xml:36-42`).
13. Visionneuse : fond noir, Fermer dans un rond de 48 dp à fond blanc 16 %, icône 24 dp, à 12 à 24 dp du bord. Image entre 68 dp du haut et 64 dp du bas. Compteur « 3 / 12 » ou points dans une bande de 48 dp en bas (Buzz `image_controls.dart:21-145`, OpenClaw `ChatImageViewer.kt:120-151`).
14. Partout : cible 48 dp pour chaque icône, avec une icône de 24 dp dans une forme de 40 dp (M3 `InteractiveComponentSize.kt:47`, `SmallIconButtonTokens.kt:24-40`). Ça règle aussi « Réessayer », trop petit.
15. « Au travail » : une seule ligne 14 sp grise avec une petite icône de 18 dp et 10 dp d'écart, sans durée, contrairement à OpenClaw (`ChatMessageViews.kt:338-350`). Agent qui tape : bulle 16/8, rayon 22, trois points (Buzz `agent_typing_bubble.dart:13-21`).
