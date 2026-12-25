#!/usr/bin/env python3
"""R8b (critic R8b SHOULD 2b): a real Godot 4.7.2 start of the bridge leaves the pre-flight's pin unchanged, so ordinary
projects with autoloads keep zero asks; an edit made while Godot runs is seen. Harmless fixtures only."""
import os, pathlib, shutil, socket, subprocess, sys, tempfile, time, json
G = os.environ['GODOT']; BRIDGE = os.environ['BRIDGE']
PRE = os.environ['OUTLAW_PREFLIGHT'].split()
CLI = PRE[:-1] + ['com.jarves.mh.outlaw.godot.PinHoldCli']
BASE = pathlib.Path(__file__).resolve().parents[2] / 'app/src/test/resources/godot/r8'
PORT = 9907; TOKEN = 'b8' * 16
results = []
def check(name, ok, info=''):
    results.append(ok); print(('PASS ' if ok else 'FAIL ') + name + ('' if ok else '  :: ' + str(info)[:400]), flush=True)

def built(root):
    d = root / 'built'; d.mkdir()
    (d / 'project.godot').write_text((BASE / 'generated/quoted_input_project.godot').read_text()
        + '\n[internationalization]\nlocale/translations=PackedStringArray("res://en.translation", "res://fr.translation")\n'
        + '[autoload]\nMark="*res://mark.gd"\n')
    (d / 'mark.gd').write_text('extends Helper\nvar score := 0\n')
    (d / 'helper.gd').write_text('class_name Helper\nextends Node\n')
    shutil.copyfile(BASE / 'valid.translation', d / 'en.translation')
    shutil.copyfile(BASE / 'valid_plain.translation', d / 'fr.translation')
    return d

def run(proj, edit=None):
    go = proj.parent / (proj.name + '.go')
    if go.exists(): go.unlink()
    cli = subprocess.Popen(CLI + [str(proj), str(go)], stdout=subprocess.PIPE, text=True)
    first = cli.stdout.readline().strip()
    env = dict(os.environ, OUTLAW_GODOT_TOKEN=TOKEN, OUTLAW_GODOT_APPROVAL_KEY='5e' * 32)
    log = open(proj.parent / 'bridge.log', 'a')
    g = subprocess.Popen([G, '--headless', '--path', str(proj), '-s', BRIDGE, '--', '--port=%d' % PORT], env=env,
                         stdout=log, stderr=subprocess.STDOUT, start_new_session=True)
    up = False; end = time.time() + 30
    while time.time() < end and not up:
        try:
            s = socket.create_connection(('127.0.0.1', PORT), timeout=1)
            s.sendall((json.dumps({'id': 1, 'cmd': 'ping', 'params': {}, 'token': TOKEN}) + '\n').encode())
            up = b'"ok":true' in s.makefile('rb').readline().replace(b' ', b''); s.close()
        except OSError: time.sleep(0.2)
    time.sleep(1.0)
    if edit: edit(proj)
    go.write_text('go')
    second = cli.stdout.readline().strip(); cli.wait(30)
    try:
        s = socket.create_connection(('127.0.0.1', PORT), timeout=2)
        s.sendall((json.dumps({'id': 2, 'cmd': 'shutdown', 'params': {}, 'token': TOKEN}) + '\n').encode()); s.close()
    except OSError: pass
    try: g.wait(15)
    except subprocess.TimeoutExpired: g.kill(); g.wait(5)
    return first, up, second

root = pathlib.Path(tempfile.mkdtemp(prefix='gd-r8b-pin-'))
try:
    projects = {'fr_en_autoload_class_name': built(root)}
    case_dir = os.environ.get('OUTLAW_R7_CASE_DIR')
    if case_dir and (pathlib.Path(case_dir) / 'ord2d/project.godot').is_file():
        shutil.copytree(pathlib.Path(case_dir) / 'ord2d', root / 'ord2d', symlinks=True)
        projects['godot_made_2d_fr_en_csv'] = root / 'ord2d'
    for name, proj in projects.items():
        first, up, second = run(proj)
        check('R8b pin %s: pre-flight clean' % name, first == 'pinned clean', first)
        check('R8b pin %s: real bridge up' % name, up)
        check('R8b pin %s: a real Godot start leaves the pin unchanged (zero asks)' % name, second == 'unchanged', second)
    proj = projects['fr_en_autoload_class_name']
    first, up, second = run(proj, edit=lambda p: (p / 'helper.gd').write_text('class_name Helper\nextends Node\nvar lives := 3\n'))
    check('R8b pin: an edit made while Godot runs is seen', up and second == 'changed res://helper.gd', (up, second))
    print('RESULT r8b pin %d/%d' % (sum(results), len(results)))
    sys.exit(0 if all(results) else 1)
finally:
    shutil.rmtree(root, ignore_errors=True)
