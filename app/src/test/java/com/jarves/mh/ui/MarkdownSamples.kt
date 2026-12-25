package com.jarves.mh.ui

/** A realistic streamed answer: French prose, lists and three code blocks (Kotlin, TypeScript, Bash). */
internal object MarkdownSamples {
    val KOTLIN = """
        |package ci.outlaw.panier
        |
        |import kotlinx.coroutines.flow.MutableStateFlow
        |import kotlinx.coroutines.flow.StateFlow
        |
        |/* Panier en mémoire, une ligne par article. */
        |data class Ligne(val id: String, val nom: String, val prix: Long, val quantite: Int)
        |
        |class PanierViewModel(private val repo: PanierRepository) : ViewModel() {
        |    private val _lignes = MutableStateFlow<List<Ligne>>(emptyList())
        |    val lignes: StateFlow<List<Ligne>> = _lignes
        |
        |    fun ajouter(article: Article, quantite: Int = 1) {
        |        val actuelles = _lignes.value.toMutableList()
        |        val index = actuelles.indexOfFirst { it.id == article.id }
        |        if (index >= 0) {
        |            val ligne = actuelles[index]
        |            actuelles[index] = ligne.copy(quantite = ligne.quantite + quantite)
        |        } else {
        |            actuelles += Ligne(article.id, article.nom, article.prix, quantite)
        |        }
        |        _lignes.value = actuelles
        |    }
        |
        |    fun total(): Long = _lignes.value.sumOf { it.prix * it.quantite } // en FCFA
        |
        |    suspend fun payer(numero: String): Result<String> = runCatching {
        |        require(numero.length == 10) { "Numéro Wave invalide : ${'$'}numero" }
        |        repo.creerPaiement(numero, total()).lien
        |    }
        |}
    """.trimMargin()

    val TYPESCRIPT = """
        |// app/panier/page.tsx
        |import { useMemo, useState } from 'react';
        |import { fcfa } from '@/lib/format';
        |
        |export interface Ligne { id: string; nom: string; prix: number; quantite: number }
        |
        |export default function PagePanier({ lignes }: { lignes: Ligne[] }) {
        |  const [code, setCode] = useState('');
        |  const total = useMemo(() => lignes.reduce((s, l) => s + l.prix * l.quantite, 0), [lignes]);
        |  async function payer() {
        |    const res = await fetch('/api/wave', { method: 'POST', body: JSON.stringify({ total, code }) });
        |    if (!res.ok) throw new Error(`Paiement refusé (${'$'}{res.status})`);
        |    window.location.href = (await res.json()).lien;
        |  }
        |  return (
        |    <main className="p-4">
        |      {lignes.map((l) => <p key={l.id}>{l.nom} × {l.quantite} : {fcfa(l.prix * l.quantite)}</p>)}
        |      <input value={code} onChange={(e) => setCode(e.target.value)} placeholder="Code promo" />
        |      <button onClick={payer}>Payer {fcfa(total)} avec Wave</button>
        |    </main>
        |  );
        |}
    """.trimMargin()

    val BASH = """
        |# Installer, tester et construire
        |cd ~/projets/boutique
        |npm ci --no-audit --prefer-offline
        |npm test -- --runInBand 2>&1 | tail -n 20
        |if [ ${'$'}? -ne 0 ]; then echo "Tests en échec" && exit 1; fi
        |npm run build && ls -lh .next/standalone
        |git add -A && git commit -m "feat(panier): paiement Wave" && git push origin main
    """.trimMargin()

    private val PROSE = listOf(
        "J'ai repris la page panier de bout en bout. Le total est maintenant calculé côté serveur, le bouton **Payer avec Wave** ouvre le lien de paiement et les erreurs réseau s'affichent sans casser la page. Voici le détail, fichier par fichier, avec ce que tu dois vérifier sur ton téléphone.",
        "Le modèle de données reste simple : une `Ligne` par article, avec le prix en *FCFA* entiers (pas de virgule flottante, donc pas d'arrondi surprise). La quantité ne peut pas descendre sous 1 ; pour retirer un article, on supprime la ligne.",
        "Côté interface, j'ai gardé ta mise en page mais j'ai remplacé les trois composants maison par des éléments natifs : c'est plus léger sur un téléphone d'entrée de gamme et ça règle le bug du clavier qui masquait le champ du code promo. Voir [la doc Wave](https://docs.wave.com/business) pour les codes d'erreur.",
        "Pour finir, les commandes à lancer. Elles installent les dépendances sans réseau inutile, lancent les tests en série (plus stable sur 4 Go de RAM), construisent et poussent. Si un test échoue, rien n'est poussé.",
    )

    private val CHECKS = listOf(
        "Ajout d'un article déjà présent : la quantité augmente, pas de doublon",
        "Panier vide : message clair et bouton **Payer** désactivé",
        "Code promo invalide : erreur sous le champ, le total ne change pas",
        "Réseau coupé pendant le paiement : message *Pas de connexion*, rien n'est débité",
        "Retour depuis Wave : la commande passe en `payée` en moins de 3 s",
        "Rotation de l'écran : le panier et le code promo sont conservés",
        "Mode sombre : contrastes vérifiés sur les prix et les boutons",
        "Texte agrandi à 150 % : rien n'est coupé, le total reste visible",
        "Arabe (droite à gauche) : les montants et le code restent lisibles",
        "Tests unitaires : `PanierViewModelTest` couvre ajout, retrait, total et paiement",
    )

    private val EXTRA = listOf(
        "Un point sur les performances : la page se charge en une seule requête et les images des articles sont servies en WebP redimensionné côté serveur. Sur ton itel en 4G, la première ouverture prend environ une seconde, les suivantes sont instantanées grâce au cache. J'ai aussi retiré deux bibliothèques qui ne servaient qu'à une animation, ce qui allège le bundle de 140 Ko.",
        "Pour la sécurité, le montant n'est jamais pris côté client : la route `/api/wave` recalcule le total à partir des identifiants d'articles et des prix en base. Un utilisateur qui modifierait la requête ne paierait donc jamais moins que le vrai prix. Les clés Wave restent dans les variables d'environnement du serveur et ne sont jamais envoyées au navigateur.",
        "Enfin, si tu veux tester sans payer pour de vrai, mets `WAVE_MODE=test` dans ton fichier `.env.local` : les paiements passent par le bac à sable de Wave, avec les numéros de test listés dans leur documentation. Pense à remettre `live` avant de déployer, sinon aucun client ne pourra payer.",
        "Si quelque chose ne marche pas chez toi, envoie-moi une capture et la sortie de `npm test` : je regarde tout de suite. Et si tu préfères, je peux aussi préparer la version hors ligne du panier, qui garde les articles sur le téléphone et envoie la commande dès que le réseau revient.",
    )

    /** About 9-10 k characters. */
    fun longAnswer(): String = buildString {
        append("## Page panier : ce qui a changé\n\n")
        append(PROSE[0]).append("\n\n")
        append("**Fichiers modifiés :**\n")
        listOf("app/panier/page.tsx", "lib/format.ts", "app/api/wave/route.ts", "android/PanierViewModel.kt").forEach {
            append("- `").append(it).append("` : mis à jour et testé\n")
        }
        append("\n").append(PROSE[1]).append("\n\n")
        append("```kotlin\n").append(KOTLIN).append("\n```\n\n")
        append(PROSE[2]).append("\n\n")
        append("1. Ouvre la page panier\n2. Ajoute deux articles\n3. Saisis un code promo\n   - le total doit baisser\n   - le bouton reste actif\n4. Appuie sur **Payer**\n\n")
        append("```ts\n").append(TYPESCRIPT).append("\n```\n\n")
        append("> Astuce : sur un réseau lent, le premier paiement peut prendre 10 s.\n\n---\n\n")
        append(PROSE[1]).append(" ").append(PROSE[0]).append("\n\n")
        append("### Performances\n\n").append(EXTRA[0]).append("\n\n").append(PROSE[2]).append("\n\n")
        append("### Commandes\n\n").append(PROSE[3]).append("\n\n")
        append("```bash\n").append(BASH).append("\n```\n\n")
        repeat(3) { append(PROSE[it]).append("\n\n") }
        append("- Tests : 42 réussis, 0 échec\n- Taille du build : 1,8 Mo\n- Temps de chargement : ~1,2 s en 4G\n\n")
        append("### Ce que j'ai vérifié\n\n")
        CHECKS.forEach { append("- ").append(it).append("\n") }
        append("\n")
        EXTRA.forEach { append(it).append("\n\n") }
        append(PROSE[3]).append(" Dis-moi si tu veux que je branche aussi Orange Money.")
    }

    /** The answer cut into ~4-character streaming tokens. */
    fun tokens(text: String = longAnswer(), size: Int = 4): List<String> =
        (0 until text.length step size).map { text.substring(0, minOf(text.length, it + size)) }
}
