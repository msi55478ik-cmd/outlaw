#!/usr/bin/env python3
"""F7 « Cerveau » : builds app/src/main/assets/brain/packs.json from the 11 Outlaw expert packs.

v1 (4.0–4.2): build_brain_assets.py <packs_dir> <out_dir>
  Only text we wrote ships: each pack's modes + method (SKILL.md), its checkable bans (FORBIDDEN.md) and, per borrowed
  real case, our own summary fields (title, symptom, root cause, fix, rule, tags) plus the source link as attribution.
  Third-party quotes (`quote`) and the per-case licence notes are NOT shipped.

v2 (4.3): build_brain_assets.py --v2 <src_dir | merged.json> <out_dir> [--v1 <packs.json>] [--seed N]
  The shipped source is the merged, quality-checked files/outlaw_agents_refs/packs_v2/packs_v2.json (each pack with its
  extension inline). A <src_dir> instead holds one <slug>.json per pack (schema: SCHEMA.md there) and, when it
  has landed, its <slug>.extra.json (EXTRA_SCHEMA.md: prompts négatifs, habitudes, outils). A pack ships with or
  without its extra; an extra that is unreadable, for another slug or empty is skipped with a warning on stderr, never
  fatal. Each pack's best N cases (default 18) are flagged "seed": the ones an agent's Vécu opens with. With --v1 (the
  asset as 4.2 shipped it, or a v2 asset), the cases already seeded there keep their place first, so an upgraded agent
  keeps what it has. Licences and verification logs stay in the sources and in NOTICE.txt, not in the asset.
"""
import json, os, re, sys

FIELDS = ("title", "symptom", "root_cause", "fix", "lesson_rule")
SLUG = re.compile(r"^[a-z0-9-]{1,48}$")
SEED_N = 18
MIN_OK = 3          # at least this many « reussite » among the seeds (what worked, not only what broke)
MAX_OK = 6          # failures and errors weigh most
MAX_PER_TAG = 3     # no more than this many seeds share a first tag (spread over the trade)


def section(md, head):
    m = re.search(r"^## " + re.escape(head) + r"\s*\n(.*?)(?=^## |\Z)", md, re.S | re.M)
    return m.group(1).strip() if m else ""


def core(slug, d):
    skill = open(os.path.join(d, "SKILL.md"), encoding="utf-8").read()
    first = skill.splitlines()[0].lstrip("# ").strip()
    persona, _, role = first.partition(" — ")
    modes = next((l.strip() for l in skill.splitlines() if l.startswith("Modes :")), "")
    method = section(skill, "Méthode")
    issue = next((l.strip() for l in skill.splitlines() if l.startswith("Issue obligatoire")), "")
    bans = []
    fpath = os.path.join(d, "FORBIDDEN.md")
    if os.path.exists(fpath):
        for l in open(fpath, encoding="utf-8"):
            l = l.strip()
            if l.startswith("- [ ]"):
                bans.append(l[5:].strip())
    text = "\n".join(x for x in [modes, method, "" if issue in method else issue] if x)
    if bans:
        text += "\nInterdits :\n" + "\n".join("- " + b for b in bans[:4])
    return persona.strip(), role.strip(), text


def main_v1(src, out):
    packs = []
    for slug in sorted(os.listdir(src)):
        d = os.path.join(src, slug)
        if not os.path.isdir(d) or not os.path.exists(os.path.join(d, "SKILL.md")):
            continue
        persona, role, text = core(slug, d)
        cases = []
        jl = os.path.join(d, "experience.jsonl")
        if os.path.exists(jl):
            for line in open(jl, encoding="utf-8"):
                if not line.strip():
                    continue
                c = json.loads(line)
                item = {"id": c["id"], "tags": c.get("tags", [])}
                for f in FIELDS:
                    item[f] = (c.get(f) or "").strip()
                item["source"] = c.get("source_url", "")
                cases.append(item)
        packs.append({"slug": slug, "persona": persona, "role": role, "core": text, "cases": cases})
    write(out, {"version": 1, "packs": packs})
    print(len(packs), "packs,", sum(len(p["cases"]) for p in packs), "cases")


# ---------------------------------------------------------------- v2

def warn(msg):
    print("warning: " + msg, file=sys.stderr)


def s(o, k):
    v = o.get(k)
    return v.strip() if isinstance(v, str) else ""


def items(arr, keys, required, label):
    """The objects of [arr] reduced to [keys]; one missing a required key is dropped with a warning."""
    out = []
    for o in arr if isinstance(arr, list) else []:
        if not isinstance(o, dict):
            continue
        item = {}
        for k in keys:
            v = o.get(k)
            if isinstance(v, list):
                item[k] = [x.strip() for x in v if isinstance(x, str) and x.strip()]
            elif isinstance(v, str):
                item[k] = v.strip()
            elif isinstance(v, (int, bool)) and not isinstance(v, bool) or v is None:
                if v is not None:
                    item[k] = v
        if all(item.get(r) for r in required):
            out.append(item)
        else:
            warn("%s: dropped %s (missing %s)" % (label, o.get("id", "?"), ", ".join(r for r in required if not item.get(r))))
    return out


def load_pack(path):
    return pack_of(json.load(open(path, encoding="utf-8")), os.path.basename(path))


def pack_of(p, label):
    slug = s(p, "slug") if isinstance(p, dict) else ""
    if not SLUG.match(slug) or not s(p, "role") or not s(p, "core") or not isinstance(p.get("cases"), list):
        raise ValueError("not a pack: " + label)
    cases = []
    for c in p["cases"]:
        if not isinstance(c, dict) or not s(c, "id"):
            continue
        src = s(c, "source")
        if not (src.startswith("https://") or src.startswith("http://")):
            warn("%s: case %s dropped (no source)" % (slug, c.get("id")))
            continue
        item = {"id": s(c, "id"), "type": s(c, "type"), "title": s(c, "title"), "context": s(c, "context")}
        for f in FIELDS:
            item[f] = s(c, f)
        item["tags"] = [t for t in c.get("tags", []) if isinstance(t, str)]
        item["source"] = src
        if isinstance(c.get("year"), int):
            item["year"] = c["year"]
        cases.append(item)
    return {
        "slug": slug, "persona": s(p, "persona"), "role": s(p, "role"), "core": p["core"].strip(), "methode": s(p, "methode"),
        "parcours": items(p.get("parcours"), ("id", "periode", "titre", "texte"), ("id", "texte"), slug + " parcours"),
        "cases": cases,
        "memoire": items(p.get("memoire"), ("id", "texte", "tags"), ("id", "texte"), slug + " memoire"),
        "muscle": items(p.get("muscle"), ("id", "declencheur", "geste"), ("id", "declencheur", "geste"), slug + " muscle"),
        "heuristiques": items(p.get("heuristiques"), ("id", "regle", "sauf"), ("id", "regle", "sauf"), slug + " heuristiques"),
        "anti_patterns": items(p.get("anti_patterns"), ("id", "piege", "signe"), ("id", "piege", "signe"), slug + " anti_patterns"),
    }


def load_extra(path, slug):
    """The pack's extension, or None (with a warning) when it is unreadable, for another slug or empty."""
    name = os.path.basename(path)
    try:
        e = json.load(open(path, encoding="utf-8"))
    except Exception as ex:  # half written, not JSON…
        warn("%s skipped (unreadable: %s)" % (name, ex))
        return None
    return extra_of(e, slug, name)


def extra_of(e, slug, name):
    if not isinstance(e, dict) or e.get("slug") != slug:
        warn("%s skipped (slug %r is not %r)" % (name, e.get("slug") if isinstance(e, dict) else None, slug))
        return None
    # The merged file (packs_v2.json) puts the tools as a list under "outils" and repos/skills/mcp beside it.
    raw = e.get("outils")
    o = dict(raw) if isinstance(raw, dict) else {"paquets": raw if isinstance(raw, list) else []}
    for k in ("repos", "skills", "mcp"):
        if k not in o and isinstance(e.get(k), list):
            o[k] = e[k]
    out = {
        "prompts_negatifs": items(e.get("prompts_negatifs"), ("id", "texte"), ("id", "texte"), name),
        "habitudes": items(e.get("habitudes"), ("id", "habitude", "pourquoi"), ("id", "habitude"), name),
        "outils": {
            "paquets": items(o.get("paquets"), ("id", "nom", "role", "quand", "gestionnaire", "install", "url", "licence"), ("id", "nom", "gestionnaire", "install"), name),
            "repos": [r for r in items(o.get("repos"), ("id", "nom", "url", "licence", "pourquoi", "lire_dabord"), ("id", "nom", "url"), name)
                      if r["url"].startswith("https://github.com/")],
            "skills": items(o.get("skills"), ("id", "nom", "quand", "etapes", "commande", "verification"), ("id", "nom", "etapes"), name),
            "mcp": items(o.get("mcp"), ("id", "nom", "url", "licence", "expose", "install"), ("id", "nom", "url"), name),
        },
    }
    if not out["prompts_negatifs"] and not out["habitudes"] and not any(out["outils"].values()):
        warn("%s skipped (empty)" % name)
        return None
    return out


def pick_seeds(cases, preferred, n=SEED_N):
    """The ids of the [n] best cases: those already seeded first, then failures and errors spread over first tags."""
    if len(cases) <= n:
        return [c["id"] for c in cases]
    order = sorted(range(len(cases)), key=lambda i: (cases[i]["id"] not in preferred, cases[i]["type"] == "reussite", i))
    chosen, per_tag, ok = [], {}, 0

    def tag(c):
        return (c["tags"] or [""])[0]

    def take(i):
        nonlocal ok
        c = cases[i]
        chosen.append(i)
        per_tag[tag(c)] = per_tag.get(tag(c), 0) + 1
        ok += c["type"] == "reussite"

    # What worked: MIN_OK réussites first (already seeded ones before the rest).
    for i in order:
        if ok >= MIN_OK:
            break
        if cases[i]["type"] == "reussite":
            take(i)
    for relax in (False, True):
        for i in order:
            if len(chosen) >= n:
                break
            c = cases[i]
            if i in chosen or (c["type"] == "reussite" and ok >= MAX_OK):
                continue
            if not relax and c["id"] not in preferred and per_tag.get(tag(c), 0) >= MAX_PER_TAG:
                continue
            take(i)
    return [cases[i]["id"] for i in sorted(chosen)]


def preferred_ids(v1_path):
    """slug → ids of the cases the given asset seeds (a v2 asset: its "seed" cases; a v1 asset: all its cases)."""
    if not v1_path:
        return {}
    data = json.load(open(v1_path, encoding="utf-8"))
    out = {}
    for p in data.get("packs", []):
        cs = p.get("cases", [])
        seeded = [c["id"] for c in cs if c.get("seed")]
        out[p.get("slug")] = set(seeded if data.get("version") == 2 else [c.get("id") for c in cs])
    return out


def main_v2(src, out, v1_path=None, n=SEED_N):
    prefer = preferred_ids(v1_path)
    packs = []
    if os.path.isfile(src):
        # One merged file {"version":2,"packs":[…]}: each pack carries its extension inline (or not yet).
        for i, raw in enumerate(json.load(open(src, encoding="utf-8")).get("packs", [])):
            try:
                p = pack_of(raw, "pack %d" % i)
            except Exception as ex:
                warn("%s skipped (%s)" % (os.path.basename(src), ex))
                continue
            seeds = set(pick_seeds(p["cases"], prefer.get(p["slug"], set()), n))
            for c in p["cases"]:
                if c["id"] in seeds:
                    c["seed"] = True
            if any(k in raw for k in ("prompts_negatifs", "habitudes", "outils")):
                e = extra_of(raw, p["slug"], p["slug"] + " (inline)")
                if e:
                    p.update(e)
            packs.append(p)
        packs.sort(key=lambda p: p["slug"])
        write(out, {"version": 2, "packs": packs})
        print(len(packs), "packs,", sum(len(p["cases"]) for p in packs), "cases,", sum(1 for p in packs if "outils" in p), "with their extra")
        return
    for name in sorted(os.listdir(src)):
        if not name.endswith(".json") or name.endswith(".extra.json"):
            continue
        try:
            p = load_pack(os.path.join(src, name))
        except Exception as ex:
            warn("%s skipped (%s)" % (name, ex))
            continue
        seeds = set(pick_seeds(p["cases"], prefer.get(p["slug"], set()), n))
        for c in p["cases"]:
            if c["id"] in seeds:
                c["seed"] = True
        ep = os.path.join(src, p["slug"] + ".extra.json")
        if os.path.exists(ep):
            e = load_extra(ep, p["slug"])
            if e:
                p.update(e)
        packs.append(p)
    write(out, {"version": 2, "packs": packs})
    print(len(packs), "packs,", sum(len(p["cases"]) for p in packs), "cases,",
          sum(1 for p in packs if "outils" in p), "with their extra")


def write(out, data):
    os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, "packs.json"), "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    with open(os.path.join(out, "NOTICE.txt"), "w", encoding="utf-8") as f:
        f.write("Outlaw « Cerveau » packs. Text written by the Outlaw authors (MIT, see LICENSE).\n"
                "Each borrowed real case is our own summary of a public source; the source link is kept with the case\n"
                "as attribution. No third-party text or quotation is included. Each persona's career is invented.\n"
                "Tools, repositories and MCP servers are listed by name and link only (nothing of theirs is shipped);\n"
                "they are installed or cloned only on the person's request, under their own licences.\n"
                "Status: not validated.\n\nSources:\n")
        for p in data["packs"]:
            for c in p["cases"]:
                f.write(f"{c['id']}  {c['source']}\n")
        for p in data["packs"]:
            o = p.get("outils") or {}
            for kind in ("paquets", "repos", "mcp"):
                for t in o.get(kind, []):
                    if t.get("url"):
                        f.write(f"{t['id']}  {t['url']}  {t.get('licence', '')}".rstrip() + "\n")


def main(argv):
    if argv and argv[0] == "--v2":
        args = argv[1:]
        v1 = None
        n = SEED_N
        if "--v1" in args:
            i = args.index("--v1"); v1 = args[i + 1]; del args[i:i + 2]
        if "--seed" in args:
            i = args.index("--seed"); n = int(args[i + 1]); del args[i:i + 2]
        main_v2(args[0], args[1], v1, n)
    else:
        main_v1(argv[0], argv[1])


if __name__ == "__main__":
    main(sys.argv[1:])
