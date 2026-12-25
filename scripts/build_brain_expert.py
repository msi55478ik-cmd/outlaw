#!/usr/bin/env python3
"""v25 « cerveaux d'experts »: builds app/src/main/assets/brain/expert.json — for each trade whose per-expert exam kept the
expert layout (bench « v8 », held-out exam v2, strict protocol: ≥ +3 over the classic brief and over no brain), its worked
examples (exemplaires) and its same-trade reviewer's checklist. Usage: build_brain_expert.py <exam folder> <out.json>
(<exam folder> holds exemplaires/<slug>.md and checklists/<slug>.md). Standard library only."""
import json, re, sys, os

# Held-out exam v2 (claude-sonnet-4-5, N = 2): android-kotlin 76.4 → 90.3, designer-ui 81.0 → 87.2, relecteur-code 76.6 → 94.3.
LAYOUT = {"android-kotlin": "v8", "designer-ui": "v8", "relecteur-code": "v8"}
KEYS = ('Tâche', 'Entrée', 'Démarche', 'Solution', 'Vérification', 'Pièges évités', 'Livrable', 'Résultat')

def exemplaires(path):
    out = []
    for s in re.split(r'\n(?=## )', open(path, encoding='utf-8').read()):
        if not s.startswith('## '):
            continue
        title = re.sub(r'^Exemplaire \d+ — ', '', s.split('\n', 1)[0][3:].strip())
        body = s.split('\n', 1)[1] if '\n' in s else ''
        parts, cur = {}, '_'
        for line in body.split('\n'):
            m = re.match(r'\*\*([^*]+?)\.?\*\*\s*(.*)', line)
            if m and m.group(1).strip().rstrip('.') in KEYS:
                cur = m.group(1).strip().rstrip('.'); parts[cur] = m.group(2) + '\n'; continue
            parts[cur] = parts.get(cur, '') + line + '\n'
        out.append({"titre": title, "tache": parts.get('Tâche', '').strip(), "demarche": parts.get('Démarche', '').strip(),
                    "solution": parts.get('Solution', '').strip(), "pieges": parts.get('Pièges évités', '').strip()})
    return out

def checklist(path):
    items = []
    for line in open(path, encoding='utf-8'):
        m = re.match(r'\s*-\s*\[ \]\s*\*\*(.+?)\*\*\s*[—-]\s*(.*)', line)
        if m:
            txt = re.sub(r'\s*Réf\..*$', '', m.group(2)).strip()
            txt = re.split(r' ; |\. ', txt)[0].rstrip('.')
            items.append({"titre": m.group(1).strip(), "texte": txt})
    return items

def build(src):
    packs = {}
    for slug in sorted(LAYOUT):
        ex = exemplaires(os.path.join(src, 'exemplaires', slug + '.md'))
        ck = checklist(os.path.join(src, 'checklists', slug + '.md'))
        assert ex and ck, slug
        packs[slug] = {"layout": LAYOUT[slug], "exemplaires": ex, "checklist": ck}
    return {"v": 1, "packs": packs}

if __name__ == '__main__':
    data = build(sys.argv[1])
    with open(sys.argv[2], 'w', encoding='utf-8') as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
        f.write('\n')
    print({k: (len(v['exemplaires']), len(v['checklist'])) for k, v in data['packs'].items()})
