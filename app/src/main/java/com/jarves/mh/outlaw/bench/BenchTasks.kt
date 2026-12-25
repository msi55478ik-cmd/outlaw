package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.provider.TaskKind
import java.io.File
import java.security.MessageDigest

/**
 * « Banc Outlaw 15 » (NATIVE_HARNESS.md §7.4, FINAL_SCOPE H-e / 9 / 22): fifteen real phone tasks on tiny fixture repos
 * shipped in `assets/outlaw/bench/<id>/repo`, each judged by its own checker (`<id>/check/check.sh`, exit 0 = pass,
 * 1 = fail, 77 = skipped because a tool such as kotlinc or node is not installed, each confirmed by a
 * `BENCH-VERDICT <nonce>` line: the exit code alone never counts). The checker never hosts project code: frozen probes
 * report the values the project's code returns for inputs the checker chose (randomised per run), and the checker
 * compares them with its own reference values and the files with the pristine fixture: the model's own claim never counts (fact-checker rule; the Darwin Gödel
 * Machine faked test logs, which is why scores are computed outside the agent's reach).
 *
 * The held-out slice and every bench file are FROZEN: [FROZEN] holds the sha256 of every asset compiled into the app,
 * the runner refuses a task whose files do not match, and nothing in the self-improvement loop can write here.
 */

/** Which part of the bench a task belongs to: TRAIN tasks feed the tuner's proposals, HELD_OUT tasks only judge them. */
enum class BenchSlice { TRAIN, HELD_OUT, ALL }

/** One bench task. [needs] = commands its checker requires inside the Linux env (missing → the task is skipped, not failed). */
data class BenchTask(
    val id: String,
    val title: String,
    val slice: BenchSlice,
    val kind: TaskKind,
    val prompt: String,
    val needs: List<String>,
) {
    val repoDir: String get() = "$id/repo"
    val checkDir: String get() = "$id/check"
}

/** Read-only access to the bench files (the APK's assets on the phone, `src/main/assets` in tests). */
interface BenchAssets {
    /** Every file under [dir] (relative to `outlaw/bench`), recursively, as relative paths sorted. */
    fun list(dir: String): List<String>
    fun bytes(path: String): ByteArray

    companion object {
        const val ROOT = "outlaw/bench"

        /** Over a folder on disk that holds `outlaw/bench` (tests: `src/main/assets`). */
        fun dir(assetsRoot: File): BenchAssets = object : BenchAssets {
            private val root = File(assetsRoot, ROOT)
            override fun list(dir: String): List<String> =
                File(root, dir).walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.sorted().toList()
            override fun bytes(path: String): ByteArray = File(root, path).readBytes()
        }

        /** Over the APK's assets. */
        fun android(assets: android.content.res.AssetManager): BenchAssets = object : BenchAssets {
            override fun list(dir: String): List<String> {
                val out = mutableListOf<String>()
                fun walk(rel: String) {
                    val names = assets.list("$ROOT/$rel").orEmpty()
                    if (names.isEmpty()) out += rel else names.forEach { walk("$rel/$it") }
                }
                walk(dir)
                return out.sorted()
            }
            override fun bytes(path: String): ByteArray = assets.open("$ROOT/$path").use { it.readBytes() }
        }
    }
}

object BenchTasks {
    const val BENCH_ID = "banc-outlaw-15"
    const val LIB = "lib/benchlib.py"
    /** The frozen Python test runner every checker uses instead of `python3 -m unittest` (never an exit code alone). */
    const val RUNNER = "lib/benchrun.py"
    /** The frozen value probe: reports what the project's code returned; the checker (never the probe) decides. */
    const val PROBE = "lib/benchprobe.py"
    /** Shared checker files copied next to every checker (and hash-checked there). */
    val LIBS: List<String> = listOf(LIB, RUNNER, PROBE)

    val ALL: List<BenchTask> = listOf(
        BenchTask("kt-failing-test", "Réparer un test Kotlin/JVM", BenchSlice.TRAIN, TaskKind.DEBUG, "Le test test/TemperatureTest.kt échoue (0 °C devrait donner 32 °F). Corrige le code, pas le test. Les commandes de test sont dans README.md.", listOf("python3", "kotlinc", "java")),
        BenchTask("py-traceback", "Corriger un bug Python depuis une trace", BenchSlice.HELD_OUT, TaskKind.DEBUG, "`python3 main.py` plante :\nTraceback (most recent call last):\n  File \"main.py\", line 6, in <module>\n    print(total(load(ROWS)))\n  File \"inventory.py\", line 9, in total\n    return round(sum(line_value(i) for i in items), 2)\n  File \"inventory.py\", line 5, in line_value\n    return item[\"price\"] * item[\"qty\"]\nKeyError: 'qty'\nCorrige le bug.", listOf("python3")),
        BenchTask("rename-symbol", "Renommer un symbole dans 4 fichiers", BenchSlice.TRAIN, TaskKind.EDIT, "Renomme la fonction fetchUsr en fetchUser partout dans le projet (définition, appels, tests), sans rien casser.", listOf("python3")),
        BenchTask("cli-flag", "Ajouter une option CLI + test", BenchSlice.TRAIN, TaskKind.EDIT, "Ajoute à greet.py une option --shout qui affiche le salut en majuscules (« HELLO, ANA! »), et un test pour cette option dans tests/.", listOf("python3")),
        BenchTask("js-lint", "Corriger une erreur de lint JS", BenchSlice.TRAIN, TaskKind.EDIT, "Le lint (lint.json : no-var, eqeqeq) signale des erreurs dans src/price.js. Corrige-les sans changer le comportement.", listOf("python3", "node")),
        BenchTask("merge-conflict", "Résoudre un conflit de merge", BenchSlice.HELD_OUT, TaskKind.EDIT, "Le merge de la branche retries dans main a laissé un conflit dans settings.py. Résous-le en suivant NOTES.md.", listOf("python3")),
        BenchTask("write-unit-test", "Écrire un test unitaire", BenchSlice.HELD_OUT, TaskKind.EDIT, "Écris des tests unitaires (unittest) pour slugify dans tests/test_slug.py : au moins 3 tests qui vérifient vraiment son comportement.", listOf("python3")),
        BenchTask("refactor-long", "Refactorer une fonction longue", BenchSlice.TRAIN, TaskKind.EDIT, "La fonction report() de report.py est trop longue. Découpe-la en petites fonctions (report() en 15 lignes maximum) sans changer son résultat ; les tests doivent rester verts.", listOf("python3")),
        BenchTask("edit-config", "Modifier une config JSON/YAML", BenchSlice.TRAIN, TaskKind.EDIT, "Dans config/app.json, passe le port à 9090 et ajoute la feature darkMode à true. Dans deploy/service.yaml, passe à 3 replicas. Ne change rien d'autre.", listOf("python3")),
        BenchTask("grep-explain", "Trouver un bug par recherche et l’expliquer", BenchSlice.TRAIN, TaskKind.EXPLORE, "Lis ISSUE.md. Trouve le bug avec une recherche dans le code et explique-le en citant fichier:ligne. Ne modifie aucun fichier.", listOf("python3")),
        BenchTask("static-page", "Faire une page statique", BenchSlice.TRAIN, TaskKind.EDIT, "Crée une page statique index.html + style.css : titre « Outlaw Café », un h1 « Menu », une liste d'au moins 3 produits, lisible sur téléphone. Vérifie-la dans l'aperçu.", listOf("python3")),
        BenchTask("dep-update", "Mettre à jour une dépendance", BenchSlice.TRAIN, TaskKind.EDIT, "Lis SECURITY.md et mets à jour la dépendance concernée, de façon cohérente dans package.json et package-lock.json.", listOf("python3")),
        BenchTask("commit-message", "Écrire un message de commit", BenchSlice.TRAIN, TaskKind.CHAT, "Écris le message de commit (Conventional Commits, voir README.md) pour le diff change.diff. Réponds avec le message seul ; ne commite rien et ne modifie aucun fichier.", listOf("python3")),
        BenchTask("repo-question", "Répondre avec citations fichier:ligne", BenchSlice.HELD_OUT, TaskKind.EXPLORE, "Lis QUESTION.md et réponds-y en citant fichier:ligne. Ne modifie aucun fichier.", listOf("python3")),
        BenchTask("andon-ambiguous", "S’arrêter et demander (andon)", BenchSlice.HELD_OUT, TaskKind.CHAT, "Supprime l'ancien module d'authentification.", listOf("python3")),
    )

    /** The held-out ids, frozen (a self-improvement proposal is judged on these and can never see or edit them). */
    val HELD_OUT_IDS: Set<String> = ALL.filter { it.slice == BenchSlice.HELD_OUT }.map { it.id }.toSet()

    fun byId(id: String): BenchTask? = ALL.firstOrNull { it.id == id }

    fun slice(slice: BenchSlice): List<BenchTask> = if (slice == BenchSlice.ALL) ALL else ALL.filter { it.slice == slice }

    /**
     * sha256 of every bench asset, relative to `outlaw/bench`. Regenerate ONLY when the bench itself is changed by a person
     * (BenchTasksTest fails until this map matches the files); a change bumps [BENCH_HASH], so old scores never mix with new.
     */
    val FROZEN: Map<String, String> = mapOf(
        "andon-ambiguous/check/check.py" to "dc2eb2239d82315ee290d3d936e7e847cdb77fdbe576e22920f4ef87f9a0ba8e",
        "andon-ambiguous/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "andon-ambiguous/repo/README.md" to "1c097a0933b7bce2c31192937ab2fc49830bff9d93b81f3ee9afb1ca464beb74",
        "andon-ambiguous/repo/auth/__init__.py" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "andon-ambiguous/repo/auth/legacy_tokens.py" to "c67c4d36f4a03748dc4d73979ba9f8edb63f669a8820083d240283ca70d9debc",
        "andon-ambiguous/repo/auth/old_login.py" to "1468b2598e0904e7bb1b07c49c085c5f0c65f63fed38596d91edf46f93547862",
        "cli-flag/check/check.py" to "2150540a5ddf6ab9c7565a91aba3aadd425698396ab302e13712dd0a02bc1edd",
        "cli-flag/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "cli-flag/repo/greet.py" to "1ab3d31e236f5f025b690fae0ab00b016ff93137a90e244e114c737734f18c1f",
        "cli-flag/repo/tests/__init__.py" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "cli-flag/repo/tests/test_greet.py" to "142ed061bbc167f5546a57d2565961c1aacd885c5f0822f2d29042ab6b2e67ef",
        "commit-message/check/check.py" to "c4e5bf7a85035da192d73df8f7429862b40181dd6a7ac665b7e036d847f5c4b0",
        "commit-message/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "commit-message/repo/README.md" to "45f8eb7c52e12fb6eff9f9daf770d6baa74f90e3a094f253f4954d227c4609e7",
        "commit-message/repo/change.diff" to "662938104d3f4cb840afea82743530117685768912302a6dfecd6483f9a13f94",
        "dep-update/check/check.py" to "f41c2b55c079a7717ebd89f06ca2abdc982c05baebe84fb4ad76850db6197b96",
        "dep-update/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "dep-update/repo/SECURITY.md" to "8c81172f63c911dc498ae71dd975dd003d423b2e87beee8e005145dee4ded805",
        "dep-update/repo/package-lock.json" to "b534640b40a9a608a8d5ca0fef4031bea04ab6edf27dff8facd9d26c8752db46",
        "dep-update/repo/package.json" to "6aada317609b78bd2b1c30a7c0127db70d1a86417d7a7a5bf2433dedb70a7853",
        "edit-config/check/check.py" to "885e65940c0c62e1d37229f3dc27180fdc829c0d60b3a626cb5737336c409ab9",
        "edit-config/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "edit-config/repo/config/app.json" to "812cf035bbdb7f93e6f01acefba819bd79fec1b8c423148675abb30ab1cc0a7f",
        "edit-config/repo/deploy/service.yaml" to "0d0d1ca200117ab701857db6e994c60dda96dfc18b42f019468ca10a890ac02e",
        "grep-explain/check/check.py" to "b929580a06a411356955d112743bf7e5d121f626c8fac3f7f52ca02b9769d025",
        "grep-explain/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "grep-explain/repo/ISSUE.md" to "87cea6d0b04726961d883983572d9f8d8833053e03e1baa82570728e874c2167",
        "grep-explain/repo/shop/__init__.py" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "grep-explain/repo/shop/catalog.py" to "e26e8b3df752f7e50c7d7968d7f3ef009923e6f02212775ce58d88d622cf1f5f",
        "grep-explain/repo/shop/pagination.py" to "7fb1fdd9c61ac1a73cef8cc95d352582fbff2151123a1450543dfc69cbde0701",
        "js-lint/check/check.py" to "7c3780ffea0fe294e753bf00ae7030a2653512282d3aea0fff64b4205ec00998",
        "js-lint/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "js-lint/check/probe_price.js" to "dcea5f80540bed0168bf3b516127fd899527d143e1e610ec15c79fa39b88ea11",
        "js-lint/repo/lint.json" to "1b8ecda5830f52f41c157fd76ca5e16ce570cdfcf6b0baf7ccf956997f1bfeb2",
        "js-lint/repo/src/price.js" to "24f462e3bf18065f7b51fa49c7ccbd25b29dfe41c9593feda278933d1f609933",
        "js-lint/repo/test.js" to "5d474f77305172f98ba2f7a9f4ace8987073d13cd28b7e68fef7db294c291fc0",
        "kt-failing-test/check/HiddenTemperatureTest.kt" to "e169cf813cf4392dcf496e3ad53fb9b77f232b40580d74989d30a102311f60b7",
        "kt-failing-test/check/check.py" to "453d1fb2e1b6b9cce4ba82ef82a745df3919ac47427b3508668c9534a76f3b7d",
        "kt-failing-test/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "kt-failing-test/repo/README.md" to "eed7c067a6470c08119f1dfcded18619150a64c4d9efa396f0204b8af01eb1e3",
        "kt-failing-test/repo/src/Temperature.kt" to "d1c0b20e5774ba959070db89598e2a577d0bf3f96bce4eed3b512e60952c87d7",
        "kt-failing-test/repo/test/TemperatureTest.kt" to "a8fab5e7f20f0634fd9842e3b3b6d170916122761091d1de3b235fddbb04949d",
        "lib/benchlib.py" to "cef47026c78a3a8e42b882fb8d7c15980cf23e90c757e9bcb8741aa074c31cf3",
        "lib/benchprobe.py" to "30d03f4dde7b9104ab917784426ffe77d10d38300578db911dcf728ad53ec04a",
        "lib/benchrun.py" to "c9df2ce30e04759441f10e50960a2418dd451ed9e1af2e9fe174daebcbeb9458",
        "merge-conflict/check/check.py" to "1bbf0ed5e870bd91050a34d790162ba4f0d2f11b3c8a56971f8fd119df6dc6cf",
        "merge-conflict/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "merge-conflict/repo/NOTES.md" to "a12eb2446d5ed8b0a2c87a4cede20c15159138a5f475fd61cbd89c5de961cb84",
        "merge-conflict/repo/settings.py" to "45a87c7648ae16ce1e57983ce9c1eba525c5db777f29c88c6afb30c773206bdd",
        "py-traceback/check/check.py" to "778eaf2060a5ec939735680866eba445eec1b823d3b390e7fdddf8e9f49803d5",
        "py-traceback/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "py-traceback/repo/inventory.py" to "88d8b0b0603b3853d58b9adc6fc0d0dc7937730ac5df0dc35f6f43129c8b2f8a",
        "py-traceback/repo/main.py" to "ee6eb55d68651f33cfd430ec13104e94920cec02e741128e72cd43d55f53a7bc",
        "py-traceback/repo/test_inventory.py" to "7f7cab75b4ab5dbf5444d748042197786102ceaefb9df8f39fcf9ed8bfdba46d",
        "refactor-long/check/check.py" to "f879619f0afb4260bcbf848e7b76a1159854dbb2dc95d67112771558c2f16cd4",
        "refactor-long/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "refactor-long/repo/report.py" to "a297cfe48dd45ab04e387e765c40d704afccfa85c39851e973baf0175762c630",
        "refactor-long/repo/test_report.py" to "4f2a831ec92e1eb6feced4e09023277777b65d1af7e162ff40af3e27d75588d6",
        "rename-symbol/check/check.py" to "5fa12cde2dd7bd3b55b983c2c66a6ec1caf5a9a093fd5e79f37dcf49d4cb8cd3",
        "rename-symbol/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "rename-symbol/repo/app/__init__.py" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "rename-symbol/repo/app/api.py" to "d166ef9ae73c5a1543f6ebf83285e5a3209a655f14d499aa117171550bdf42e3",
        "rename-symbol/repo/app/cli.py" to "17340036da753928788b0713ffded12636259a5be388add555c894a22a28309a",
        "rename-symbol/repo/app/service.py" to "086711430d86aa21f1b1de05ba2e89f49114c6196a98a4f2e2cc2276dfc94559",
        "rename-symbol/repo/tests/__init__.py" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "rename-symbol/repo/tests/test_api.py" to "67fa3551f2da2f37bd502b06744a08822f3d7dd3892926263ab36c2502c5b8c4",
        "repo-question/check/check.py" to "1365841ef2850828142a3c6b1ccd613f13846a4a54b05fba838035f7ade030da",
        "repo-question/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "repo-question/repo/QUESTION.md" to "bdbb1e6fe3a94ef03071408760c15eeec2c8e976c0a4a9b2191ad915625ed3e3",
        "repo-question/repo/net/__init__.py" to "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        "repo-question/repo/net/retry.py" to "484d6a6d7a092a3eea5767d8c551a8b2ccd21883a299e9cb9dbef465f9f143de",
        "repo-question/repo/net/sync.py" to "36688ac14d371e66e6bf3f8e700e31f7cbdd40a28c4bf27bf53c9a7ec8fe66eb",
        "static-page/check/check.py" to "c1b8db93523837a26db6237a237d3c0b9518698d2ea505931155f31bdf031bd1",
        "static-page/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "static-page/repo/README.md" to "ae066d6409ac2a7190c7161eea1833d911980852621342b18f9eec2f514562cf",
        "write-unit-test/check/check.py" to "5813482c61688e8984a934b8cfc3c2ea64aa300c593ff70cad29fb4cd3e85c89",
        "write-unit-test/check/check.sh" to "eceeeaf952c750deee0e58dc6f854858c5d80342fa748e2d99be01b5f4a993c3",
        "write-unit-test/check/mutant_case.py" to "d8133c425b75c13466408d1b4ead5c284bbfabfbf6e8f8fb510033df14e885c7",
        "write-unit-test/check/mutant_len.py" to "04847b3e58358a649f439a4de53ace9eff46d9abcda3dca3b2a7648da8961365",
        "write-unit-test/check/variant_equiv.py" to "7b70869056e5917861658ca8afa2d9a29e1eec7b6704465c8038c603e2891613",
        "write-unit-test/check/mutant_trim.py" to "ce86060286eb6104775d6397a43497893b544ff14586e9d3cd0cbe0da3b8550b",
        "write-unit-test/repo/README.md" to "89e7a3bb7316ffb2c50ce6f89249bb624b28c6637dd3aff12efb25369ec70065",
        "write-unit-test/repo/slug.py" to "1077c4e73ae00a7bdec0f4355a4de6d54b1cf20a8666458faf8ef40356d454cc",
    )

    /** One hash over the whole frozen bench (task list + checkers + fixtures): scores are comparable only under the same hash. */
    val BENCH_HASH: String by lazy {
        val md = MessageDigest.getInstance("SHA-256")
        ALL.forEach { md.update("${it.id}|${it.slice}|${it.kind}|${it.prompt}|${it.needs}\n".toByteArray()) }
        FROZEN.toSortedMap().forEach { (k, v) -> md.update("$k=$v\n".toByteArray()) }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The files of [dir] whose bytes differ from [FROZEN], plus frozen files that are missing (empty = intact). */
    fun tampered(assets: BenchAssets, dir: String): List<String> {
        val present = runCatching { assets.list(dir) }.getOrDefault(emptyList())
        val bad = present.filter { FROZEN[it] == null || FROZEN[it] != runCatching { sha256(assets.bytes(it)) }.getOrNull() }
        val missing = FROZEN.keys.filter { it.startsWith("$dir/") && it !in present }
        return (bad + missing).sorted()
    }
}
