#!/usr/bin/env python3
"""v25 « vrais cerveaux »: builds app/src/main/assets/brain/souvenirs.json from the packs' invented lives (schema
outlaw.vecu/1, one <slug>.json per pack). Checks: fictif true, ids unique, lie_a ids (when given) exist in the pack's parcours/cases
(when packs.json is given), lengths (récit ≤ 480, leçon ≤ 190, sauf ≤ 140), no URL with a query, no long digit run.
Usage: build_brain_souvenirs.py <folder of <slug>.json> <packs.json> <out.json>. Standard library only."""
import json, os, re, sys

KEEP = ("id", "type", "quand", "ou", "titre", "recit", "lecon", "sauf", "importance")
TEXT = ("quand", "ou", "titre", "recit", "lecon", "sauf")

def nbsp(s):
    """French typography: a no-break space before ; : ? ! » and after « (an ordinary or a missing one; 14:00 stays)."""
    s = re.sub(r"(?<=[^\s;?!])[ \u202f]*([;?!]+)(?=\s|$|[»”)])", lambda m: "\u00a0" + m.group(1), s)
    s = re.sub(r"[ \u202f]*»", "\u00a0»", s)
    s = re.sub(r"(?<=\S) +:|(?<=[^\d\s]):(?=\s)", "\u00a0:", s)
    s = re.sub(r"«[ \u202f]*", "«\u00a0", s)
    return s.replace("\u00a0\u00a0", "\u00a0")

def check(slug, data, pack):
    assert data.get("fictif") is True, slug + ": not marked as an invented life"
    ids = [s["id"] for s in data["souvenirs"]]
    assert len(ids) == len(set(ids)), slug + ": duplicate ids"
    known = set()
    if pack:
        known = {p["id"] for p in pack.get("parcours", [])} | {c["id"] for c in pack.get("cases", [])}
    for s in data["souvenirs"]:
        sid = slug + "/" + s["id"]
        assert s.get("titre", "").strip() and s.get("recit", "").strip() and s.get("lecon", "").strip(), sid + ": empty"
        assert len(s["recit"]) <= 480 and len(s["lecon"]) <= 190 and len(s.get("sauf", "")) <= 140, sid + ": too long"
        assert s.get("type") in ("souvenir", "erreur", "reussite", "personne"), sid + ": type"
        text = " ".join(str(s.get(k, "")) for k in ("titre", "recit", "lecon", "sauf", "ou"))
        assert not re.search(r"https?://\S+\?\S+", text), sid + ": URL with a query"
        assert not re.search(r"\d{9,}", text), sid + ": long digit run"
        assert s.get("lie_a"), sid + ": lie_a is empty (each souvenir hangs on ≥ 1 parcours)"
        if known:
            assert all(x in known for x in s.get("lie_a", [])), sid + ": lie_a " + str(s.get("lie_a"))

def build(folder, packs_path):
    packs = {p["slug"]: p for p in json.load(open(packs_path, encoding="utf-8"))["packs"]} if packs_path else {}
    out = []
    for name in sorted(os.listdir(folder)):
        if not name.endswith(".json"):
            continue
        data = json.load(open(os.path.join(folder, name), encoding="utf-8"))
        slug = data["slug"]
        assert name == slug + ".json", name
        check(slug, data, packs.get(slug))
        out.append({"slug": slug, "persona": data.get("persona", ""), "fictif": True,
                    "souvenirs": [{k: (nbsp(s[k]) if k in TEXT else s[k]) for k in KEEP if k in s} for s in data["souvenirs"]]})
    return {"v": 1, "packs": out}

if __name__ == "__main__":
    data = build(sys.argv[1], sys.argv[2])
    with open(sys.argv[3], "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
        f.write("\n")
    print({p["slug"]: len(p["souvenirs"]) for p in data["packs"]})
