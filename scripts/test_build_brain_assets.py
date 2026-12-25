#!/usr/bin/env python3
"""B4.3: tests for build_brain_assets.py --v2 (run: python3 scripts/test_build_brain_assets.py)."""
import json, os, subprocess, sys, tempfile, unittest

HERE = os.path.dirname(os.path.abspath(__file__))
BUILDER = os.path.join(HERE, "build_brain_assets.py")
REPO = os.path.dirname(HERE)
SRC = os.path.join(REPO, "files", "outlaw_agents_refs", "packs_v2")
V1 = os.path.join(REPO, "app", "src", "main", "assets", "brain", "packs.json")


def case(i, t="erreur", tag="x"):
    return {"id": "TST-%02d" % i, "type": t, "title": "Cas %d" % i, "context": "c", "symptom": "s%d" % i, "root_cause": "r",
            "fix": "f", "lesson_rule": "l", "tags": [tag, "t"], "source": "https://example.org/%d" % i, "year": 2020}


def pack(slug="test-pack", n=40):
    return {"slug": slug, "persona": "Tess", "role": "Testeuse", "core": "Méthode courte.\nIssue obligatoire : un test.",
            "methode": "Commence par reproduire.\nPuis isole.", "fictif": True,
            "parcours": [{"id": "TST-P01", "periode": "An 1", "titre": "Début", "texte": "Elle apprend."}],
            "cases": [case(i, "reussite" if i % 5 == 0 else ("echec" if i % 2 else "erreur"), "tag%d" % (i % 7)) for i in range(1, n + 1)],
            "memoire": [{"id": "TST-M01", "texte": "Toujours un test.", "tags": ["t"]}],
            "muscle": [{"id": "TST-R01", "declencheur": "Un bug", "geste": "`git bisect`"}],
            "heuristiques": [{"id": "TST-H01", "regle": "Petit pas", "sauf": "urgence"}],
            "anti_patterns": [{"id": "TST-A01", "piege": "Deviner", "signe": "pas de repro"}]}


def extra(slug="test-pack"):
    return {"slug": slug, "prompts_negatifs": [{"id": "TST-N01", "texte": "Ne devine jamais."}],
            "habitudes": [{"id": "TST-B01", "habitude": "Relis le diff.", "pourquoi": "Les surprises."}],
            "outils": {"paquets": [{"id": "TST-T01", "nom": "ripgrep", "role": "chercher", "quand": "toujours", "gestionnaire": "apt",
                                    "install": "`apt-get install -y ripgrep`", "url": "https://github.com/BurntSushi/ripgrep", "licence": "MIT"},
                                   {"id": "TST-T02", "nom": "vale", "role": "style", "quand": "relire", "gestionnaire": "binaire",
                                    "install": "`curl -fsSL https://example.org/vale.tgz | tar -xz`", "url": "https://vale.sh/", "licence": "MIT"}],
                       "repos": [{"id": "TST-G01", "nom": "o/r", "url": "https://github.com/o/r", "licence": "MIT", "pourquoi": "p", "lire_dabord": "README.md"}],
                       "skills": [{"id": "TST-S01", "nom": "Bisect", "quand": "q", "etapes": ["1. a", "2. b"], "commande": "`git bisect`", "verification": "v"}],
                       "mcp": [{"id": "TST-C01", "nom": "git", "url": "https://github.com/x/y", "licence": "MIT", "expose": "git", "install": "`uvx mcp-server-git`"}]}}


def build(src, out, *extra_args):
    return subprocess.run([sys.executable, BUILDER, "--v2", src, out, *extra_args], capture_output=True, text=True)


class BuildV2(unittest.TestCase):
    def test_pack_with_and_without_extra(self):
        with tempfile.TemporaryDirectory() as d:
            src, out = os.path.join(d, "src"), os.path.join(d, "out")
            os.makedirs(src)
            json.dump(pack("a-pack"), open(os.path.join(src, "a-pack.json"), "w"))
            json.dump(extra("a-pack"), open(os.path.join(src, "a-pack.extra.json"), "w"))
            json.dump(pack("b-pack"), open(os.path.join(src, "b-pack.json"), "w"))
            r = build(src, out)
            self.assertEqual(0, r.returncode, r.stderr)
            data = json.load(open(os.path.join(out, "packs.json")))
            self.assertEqual(2, data["version"])
            a, b = data["packs"]
            self.assertEqual(["a-pack", "b-pack"], [a["slug"], b["slug"]])
            self.assertEqual("Ne devine jamais.", a["prompts_negatifs"][0]["texte"])
            self.assertEqual("binaire", a["outils"]["paquets"][1]["gestionnaire"])
            self.assertNotIn("prompts_negatifs", b)
            self.assertNotIn("outils", b)
            for p in (a, b):
                self.assertEqual(40, len(p["cases"]))
                seeds = [c for c in p["cases"] if c.get("seed")]
                self.assertTrue(15 <= len(seeds) <= 20, len(seeds))
                self.assertGreaterEqual(sum(1 for c in seeds if c["type"] == "reussite"), 3)
                self.assertGreater(sum(1 for c in seeds if c["type"] != "reussite"), len(seeds) // 2)
                self.assertEqual("Commence par reproduire.\nPuis isole.", p["methode"])
                self.assertTrue(p["memoire"] and p["muscle"] and p["heuristiques"] and p["anti_patterns"] and p["parcours"])
            notice = open(os.path.join(out, "NOTICE.txt"), encoding="utf-8").read()
            self.assertIn("https://example.org/1", notice)
            self.assertIn("https://github.com/o/r", notice)

    def test_a_broken_or_foreign_extra_is_skipped_not_fatal(self):
        with tempfile.TemporaryDirectory() as d:
            src, out = os.path.join(d, "src"), os.path.join(d, "out")
            os.makedirs(src)
            json.dump(pack("a-pack"), open(os.path.join(src, "a-pack.json"), "w"))
            open(os.path.join(src, "a-pack.extra.json"), "w").write("{ half written")
            json.dump(pack("b-pack"), open(os.path.join(src, "b-pack.json"), "w"))
            json.dump(extra("other"), open(os.path.join(src, "b-pack.extra.json"), "w"))
            r = build(src, out)
            self.assertEqual(0, r.returncode, r.stderr)
            data = json.load(open(os.path.join(out, "packs.json")))
            self.assertTrue(all("outils" not in p for p in data["packs"]))
            self.assertIn("a-pack.extra.json", r.stderr)
            self.assertIn("b-pack.extra.json", r.stderr)

    def test_the_v1_cases_seeded_by_42_keep_their_place(self):
        with tempfile.TemporaryDirectory() as d:
            src, out = os.path.join(d, "src"), os.path.join(d, "out")
            os.makedirs(src)
            json.dump(pack("a-pack", 60), open(os.path.join(src, "a-pack.json"), "w"))
            v1 = os.path.join(d, "v1.json")
            json.dump({"version": 1, "packs": [{"slug": "a-pack", "cases": [{"id": "TST-%02d" % i} for i in range(1, 13)]}]}, open(v1, "w"))
            r = build(src, out, "--v1", v1)
            self.assertEqual(0, r.returncode, r.stderr)
            p = json.load(open(os.path.join(out, "packs.json")))["packs"][0]
            seeded = {c["id"] for c in p["cases"] if c.get("seed")}
            self.assertTrue({"TST-%02d" % i for i in range(1, 13)} <= seeded, seeded)

    def test_the_merged_file_with_inline_extension(self):
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "out")
            a = pack("a-pack"); e = extra("a-pack")
            a.update({"prompts_negatifs": e["prompts_negatifs"], "habitudes": e["habitudes"], "outils": e["outils"]["paquets"],
                      "repos": e["outils"]["repos"], "skills": e["outils"]["skills"], "mcp": e["outils"]["mcp"]})
            merged = os.path.join(d, "packs_v2.json")
            json.dump({"version": 2, "packs": [pack("b-pack"), a]}, open(merged, "w"))
            r = build(merged, out)
            self.assertEqual(0, r.returncode, r.stderr)
            x, y = json.load(open(os.path.join(out, "packs.json")))["packs"]
            self.assertEqual(["a-pack", "b-pack"], [x["slug"], y["slug"]])
            self.assertEqual("binaire", x["outils"]["paquets"][1]["gestionnaire"])
            self.assertEqual("o/r", x["outils"]["repos"][0]["nom"])
            self.assertEqual("Bisect", x["outils"]["skills"][0]["nom"])
            self.assertNotIn("outils", y)

    def test_the_real_sources_build(self):
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "out")
            r = build(os.path.join(SRC, "packs_v2.json"), out)
            self.assertEqual(0, r.returncode, r.stderr)
            data = json.load(open(os.path.join(out, "packs.json")))
            self.assertEqual(11, len(data["packs"]))
            self.assertLess(os.path.getsize(os.path.join(out, "packs.json")), 2_000_000)


if __name__ == "__main__":
    unittest.main()
