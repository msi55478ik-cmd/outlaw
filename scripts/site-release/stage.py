
import importlib.util, json, os, re, shutil, datetime
MY = "/home/user/tab/tasks/57ee2140-03ba-4860-bbaa-152830bffeda"
LIVE = "/home/user/tab/tasks/836e98bb-d049-4b05-aa94-b12c3a0b140f/site"
spec = importlib.util.spec_from_file_location("rs04", MY + "/release_site.py")
rs = importlib.util.module_from_spec(spec); spec.loader.exec_module(rs)
BUNDLE = "outlaw-core-arm64-2026.10.1.tar.zst"
BUNDLE_SHA = "3703e2ea428e634974a121123efbc40e98f9322e756ba2a35bfeb85dff6facb6"
FULL_ALIAS = '  if (/^\\/files\\/outlaw-(latest|\\d+\\.\\d+\\.\\d+)-full\\.apk$/.test(pathname)) return MANIFEST[keys.find((k) => k.endsWith("-full.apk"))];\n'

def _read_manifest(w):
    a = w.index("const MANIFEST = "); b = w.index("};\n", a) + 2
    return a, b, json.loads(w[a + len("const MANIFEST = "):b - 1])

def stage(version, code, apk, full_apk, bundle_src, notes_short, notes_html, test_items, ntests, page_tpl, staging=MY + "/site-staging"):
    """Staging copy of the LIVE site: top-level files copied, files/* HARDLINKED (never rewritten in place),
    release() for the minified APK + source zip, then -full APK, Linux bundle parts and the -full alias. Never publishes."""
    if os.path.exists(staging): shutil.rmtree(staging)
    os.makedirs(staging + "/files")
    for n in os.listdir(LIVE):
        p = os.path.join(LIVE, n)
        if os.path.isfile(p): shutil.copy2(p, staging)
    for n in os.listdir(LIVE + "/files"):
        if n == BUNDLE: continue  # 73.5 MB single file: served from parts instead (publish-cli >900 KB slices fail)
        os.link(os.path.join(LIVE, "files", n), os.path.join(staging, "files", n))
    rs.SITE = staging
    ak, zk = rs.release(version, code, apk, notes_short, notes_html)
    w = open(staging + "/_worker.js").read()
    a, b, man = _read_manifest(w)
    keys = list(man.keys()); assert keys[0] == f"/files/outlaw-{version}.apk", keys
    fname = f"outlaw-{version}-full.apk"
    fk = {"name": fname, "type": "application/vnd.android.package-archive", "size": os.path.getsize(full_apk),
          "sha256": rs.sha(full_apk), "parts": rs.split(full_apk, fname)}
    man["/files/" + fname] = fk
    assert rs.sha(bundle_src) == BUNDLE_SHA
    bk = {"name": BUNDLE, "type": "application/zstd", "size": os.path.getsize(bundle_src), "sha256": BUNDLE_SHA,
          "parts": rs.split(bundle_src, BUNDLE)}
    man["/files/" + BUNDLE] = bk
    w = w[:a] + "const MANIFEST = " + json.dumps(man, indent=1) + ";" + w[b:]
    if FULL_ALIAS not in w:
        anchor = '  if (/^\\/files\\/outlaw-(latest|\\d+\\.\\d+\\.\\d+)-source\\.zip$/'
        assert anchor in w, "resolveEntry anchor"
        w = w.replace(anchor, FULL_ALIAS + anchor, 1)
    open(staging + "/_worker.js", "w").write(w)
    mb = round(ak["size"] / 1e6); fmb = round(fk["size"] / 1e6)
    zmb = f"{zk['size']/1e6:.1f}".replace(".", ",")
    page = (page_tpl.replace("{NOTES}", notes_html).replace("{TEST}", "\n".join(f"  <li>{t}</li>" for t in test_items))
            .replace("{V}", version).replace("{MB}", str(mb)).replace("{FMB}", str(fmb)).replace("{ZMB}", zmb)
            .replace("{SHA}", ak["sha256"]).replace("{FSHA}", fk["sha256"]).replace("{NTESTS}", str(ntests))
            .replace("{DATE}", datetime.date.today().isoformat()))
    assert "{" not in re.sub(r"<style>.*?</style>", "", page, flags=re.S), "unfilled placeholder"
    open(staging + "/index.html", "w").write(page)
    return ak, zk, fk, bk
