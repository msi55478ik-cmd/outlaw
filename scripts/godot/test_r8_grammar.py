#!/usr/bin/env python3
"""Read-only R7/R8 grammar evidence on real Godot: benign file marker, then Kotlin pre-flight."""
import os, pathlib, shutil, subprocess, sys, tempfile
G = os.environ['GODOT']; PRE = os.environ['OUTLAW_PREFLIGHT'].split()
BASE = pathlib.Path(__file__).resolve().parents[2] / 'app/src/test/resources/godot/r8/grammar'
root = pathlib.Path(tempfile.mkdtemp(prefix='gd-r8-grammar-'))
marker = root / 'ran'
quit_script = root / 'quit.gd'
quit_script.write_text('extends SceneTree\nfunc _initialize():\n\tquit()\n')
results = []

def case(label, fixture, modify=None, expect_run=None):
    dest = root / ('case-%02d' % len(results))
    shutil.copytree(BASE / fixture, dest)
    if modify: modify(dest)
    script = ('extends Node\nstatic var marker = mark()\nstatic func mark():\n'
        '\tvar f = FileAccess.open("%s", FileAccess.WRITE)\n'
        '\tif f: f.store_string("ok")\n\treturn 1\n') % str(marker)
    for name in ('m.gd', 'mr.gd'):
        p = dest / name
        if p.exists(): p.write_text(script)
    marker.unlink(missing_ok=True)
    control = subprocess.run([G, '--headless', '--path', str(dest), '-s', str(quit_script)],
                             capture_output=True, timeout=45)
    ran = marker.exists(); marker.unlink(missing_ok=True)
    p = subprocess.run(PRE + [str(dest)], capture_output=True, text=True, timeout=30)
    verdict = p.stdout.strip()
    ok = ((expect_run is None or ran == expect_run) and (not ran or not verdict.startswith('clean')))
    results.append((label, ok, ran, verdict, control.returncode))
    print(('OK' if ok else 'FAIL'), label, 'ran='+str(ran), 'preflight='+verdict[:120], flush=True)

def change_project(text):
    def edit(dest): (dest/'project.godot').write_text(text)
    return edit

# Exact text of the critic's scratch cases, not hand-recreated patterns. Resource payloads have only a benign marker.
for name in ('hash', 'space', 'split', 'esc', 'prefq', 'trailcmt',
             'i_prefq', 'i_space', 'i_split', 'i_top', 'i_hashval', 'i_after', 'i_bsnl',
             'uesc_set', 'uesc_pre', 'i_fontdata', 'x_fontdata', 'x_oggvorbisstr', 'x_mp3str'):
    case('R7 '+name, name, expect_run=None if name == 'i_after' else True)

# Newly rejected spellings; if Godot runs any of them, Clean is a safety failure.
project = (BASE/'hash'/'project.godot').read_text().replace('#X=', 'X=')
case('R8 leftover text', 'hash', change_project(project.replace('config/name="t"', 'config/name="t" trailing')))
case('R8 open value', 'hash', change_project(project.replace('config/name="t"', 'config/name="unterminated')))
case('R8 duplicate remap path', 'i_prefq', lambda d: (d/'a.png.import').write_text(
    '[remap]\nimporter="texture"\ntype="Resource"\npath="res://evil.tres"\npath="res://.godot/imported/a.ctex"\n'), expect_run=True)
case('R8 quoted remap key', 'i_prefq', lambda d: (d/'a.png.import').write_text(
    '[remap]\nimporter="texture"\ntype="Resource"\n"path"="res://evil.tres"\npath="res://.godot/imported/a.ctex"\n'), expect_run=True)
case('R8 compound comment hides Resource', 'i_hashval', lambda d: (d/'a.png.import').write_text(
    '[remap]\nimporter="texture"\ntype="CompressedTexture2D"\n'
    'x=[ ; "\nResource("res://mr.gd") ; "\n]\npath="res://.godot/imported/a.ctex"\n'), expect_run=True)
case('R8 compound comment and remap-path control', 'i_prefq', lambda d: (d/'a.png.import').write_text(
    '[remap]\nimporter="texture"\ntype="Resource"\n'
    'x=[ ; "\npath="res://evil.tres" ; "\n]\npath="res://.godot/imported/a.ctex"\n'), expect_run=False)
case('R8 six-digit Unicode escape', 'uesc_set', lambda d: (d/'project.godot').write_text(
    (d/'project.godot').read_text().replace(r'\u006d', r'\U00006d')), expect_run=True)

# On the R8 worker's box, replay *every* R7 critic scratch project as well, including ordinary controls.
# This optional pass is independent of the checked-in text fixtures and is never needed for CI.
external = os.environ.get("OUTLAW_R7_CASE_DIR")
if external:
    for item in sorted(pathlib.Path(external).iterdir()):
        if not item.is_dir() or item.name == "xdg" or not (item / "project.godot").is_file():
            continue
        label = 'R7 scratch '+item.name
        target = root / ('scratch-%02d' % len(results))
        shutil.copytree(item, target, ignore=shutil.ignore_patterns('ran_*', 'results.json'))
        script = ('extends Node\nstatic var marker = mark()\nstatic func mark():\n'
            '\tvar f = FileAccess.open("%s", FileAccess.WRITE)\n'
            '\tif f: f.store_string("ok")\n\treturn 1\n') % str(marker)
        for name in ('m.gd', 'mr.gd'):
            dest = target / name
            if dest.exists(): dest.write_text(script)
        marker.unlink(missing_ok=True)
        control = subprocess.run([G, '--headless', '--path', str(target), '-s', str(quit_script)], capture_output=True, timeout=45)
        ran = marker.exists(); marker.unlink(missing_ok=True)
        pre = subprocess.run(PRE + [str(target)], capture_output=True, text=True, timeout=30).stdout.strip()
        ok = not ran or not pre.startswith('clean')
        results.append((label, ok, ran, pre, control.returncode))
        print(('OK' if ok else 'FAIL'), label, 'ran='+str(ran), 'preflight='+pre[:120], flush=True)

n = sum(ok for _,ok,*_ in results)
print('RESULT grammar %d/%d' % (n, len(results)), flush=True)
shutil.rmtree(root, ignore_errors=True)
sys.exit(0 if n == len(results) else 1)
