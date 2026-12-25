# Catalogue OpenUI d’Outlaw

Les composants d’un bloc ```openui (OpenUI Lang, thesysdev/openui, MIT), dessinés par Outlaw ; structure, états et règles d’après Astryx (meta/astryx, MIT).
Une instruction par ligne, `root = Card([...])` d’abord, les noms définis après. Données mises à jour : réécris le bloc.

## Card
Props : children[], variant: card|sunk|clear
Règle : la racine ; « sunk » pour un chiffre clé, « clear » sans fond
Ex : `Card([TextContent("Commandes", "small"), TextContent("42", "large-heavy")], "sunk")`

## CardHeader
Props : title, subtitle
Règle : un titre court qui dit ce qui est mesuré, le sous-titre dit la période
Ex : `CardHeader("Ventes", "cette semaine")`

## Stack
Props : children[], direction: row|column
Règle : « row » pour 2 ou 3 chiffres côte à côte
Ex : `Stack([TextContent("Lun"), TextContent("Mar")], "row")`

## TextContent
Props : text, size: small|default|large|small-heavy|large-heavy
Règle : « large-heavy » pour le chiffre, « small » pour son libellé
Ex : `TextContent("Total : 42", "large-heavy")`

## Tag
Props : text, icon, size, variant: neutral|info|success|warning|danger
Règle : 1 ou 2 mots ; success/warning/danger seulement pour un état à remarquer
Ex : `Tag("En retard", null, "sm", "warning")`

## Callout
Props : variant: info|success|warning|error, title, description
Règle : titre court ; warning/error restent jusqu’à ce que ce soit réglé
Ex : `Callout("warning", "Stock bas", "Deux articles sous le seuil.")`

## Separator
Props : aucune
Règle : seulement entre deux parties distinctes
Ex : `Separator()`

## BarChart
Props : labels[], series[], variant: grouped|stacked, xLabel, yLabel
Règle : comparer des catégories ; chaque série a un nom (la couleur seule ne suffit pas)
Ex : `BarChart(["Lun", "Mar"], [Series("Ventes", [12, 18]), Series("Retours", [1, 2])])`

## LineChart
Props : labels[], series[], variant: linear|natural|step
Règle : une évolution dans le temps
Ex : `LineChart(["S1", "S2", "S3"], [Series("Visites", [120, 150, 90])])`

## AreaChart
Props : labels[], series[], variant
Règle : un volume qui évolue dans le temps
Ex : `AreaChart(["S1", "S2", "S3"], [Series("Heures", [6, 9, 7])])`

## PieChart
Props : labels[], values[], variant: pie|donut
Règle : les parts d’un tout, 2 à 6 parts
Ex : `PieChart(["Web", "App"], [60, 40], "donut")`

## Series
Props : category, values[]
Règle : un nom et autant de valeurs que de labels
Ex : `BarChart(["Lun"], [Series("Ventes", [12])])`

## Table
Props : columns: Col[]
Règle : 10 lignes visibles ; un état dans une cellule = un Tag
Ex : `Table([Col("Jour", ["Lun"]), Col("État", [Tag("Payé", null, "sm", "success")])])`

## Col
Props : label, data (liste ou vus.champ), type: string|number
Règle : type « number » pour les nombres (alignés à droite)
Ex : `Table([Col("Jour", ["Lun", "Mar"]), Col("Ventes", [12, 18], "number")])`

## Select
Props : name, items: SelectItem[], placeholder, rules, value: $état
Règle : un libellé visible ; lié à un $état il filtre ; plus de 5 choix = un menu
Ex : `Select("semaine", [SelectItem("s1", "Semaine 1"), SelectItem("s2", "Semaine 2")], "Semaine")`

## SelectItem
Props : value, label
Règle : un libellé lisible, pas le code
Ex : `Select("mois", [SelectItem("m1", "Janvier")], "Mois")`

## Button
Props : label, action, variant: primary|secondary|tertiary
Règle : un seul « primary » par tableau ; un verbe : « Analyser la semaine »
Ex : `Button("Analyser", Action([@ToAssistant("Analyse les ventes")]), "primary")`

## Buttons
Props : buttons: Button[], direction: row|column
Règle : 2 ou 3 actions, la principale en premier
Ex : `Buttons([Button("Oui", Action([@ToAssistant("Oui")])), Button("Non", Action([@ToAssistant("Non")]), "secondary")])`
