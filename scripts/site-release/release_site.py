
import hashlib, json, os, re, subprocess, sys, zipfile, glob
T = "/home/user/tab/tasks/836e98bb-d049-4b05-aa94-b12c3a0b140f"
MH = T + "/work/mh"; SITE = T + "/site"; PART = 901120

def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""): h.update(b)
    return h.hexdigest()

def source_zip(out):
    files = subprocess.run(["git", "ls-files", "--recurse-submodules"], cwd=MH, capture_output=True, text=True, check=True).stdout.split("\n")
    bad = re.compile(r"(^|/)(secrets?|.*\.jks|.*\.keystore|keystore\.properties|local\.properties)$")
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for f in files:
            if not f or bad.search(f) or not os.path.isfile(os.path.join(MH, f)): continue
            z.write(os.path.join(MH, f), "outlaw/" + f)

def split(src, name):
    parts = []; i = 0
    with open(src, "rb") as f:
        while True:
            b = f.read(PART)
            if not b: break
            p = f"/files/{name}.part{i:02d}"
            open(SITE + p, "wb").write(b); parts.append({"path": p, "size": len(b)}); i += 1
    return parts

def release(version, code, apk, notes_short, notes_html):
    # Keep the previous release's parts: CDN edges can run the old worker (old manifest) for a
    # while after a publish, and a cached page may still link the old name. Older ones go.
    prev = json.load(open(SITE + "/update.json")).get("versionName")
    for old in glob.glob(SITE + "/files/*.part*"):
        if "outlaw-core-" in old: continue  # Linux bundles are versioned separately; never prune them here
        if f"outlaw-{prev}" not in old and f"outlaw-{version}" not in old: os.remove(old)
    srczip = f"/dev/shm/outlaw-{version}-source.zip"; source_zip(srczip)
    man = {}
    for path, name, typ in [(apk, f"outlaw-{version}.apk", "application/vnd.android.package-archive"), (srczip, f"outlaw-{version}-source.zip", "application/zip")]:
        man["/files/" + name] = {"name": name, "type": typ, "size": os.path.getsize(path), "sha256": sha(path), "parts": split(path, name)}
    w = open(SITE + "/_worker.js").read()
    a = w.index("const MANIFEST = "); b = w.index("};\n", a) + 2
    w = w[:a] + "const MANIFEST = " + json.dumps(man, indent=1) + ";" + w[b:]
    open(SITE + "/_worker.js", "w").write(w)
    ak = man[f"/files/outlaw-{version}.apk"]; zk = man[f"/files/outlaw-{version}-source.zip"]
    json.dump({"versionCode": code, "versionName": version, "notes": notes_short,
               "artifacts": {"online": {"url": f"https://outlaw.sites.tab.bot/files/outlaw-{version}.apk", "sha256": ak["sha256"], "sizeBytes": ak["size"]}}},
              open(SITE + "/update.json", "w"), indent=2, ensure_ascii=False)
    h = open(SITE + "/index.html").read()
    h = re.sub(r"\d+\.\d+\.\d+(?=[ ·<\-.]| Mo|\.apk|-source)", version, h)
    assert 'href="/files/outlaw-latest.apk"' in h
    mb = round(ak["size"] / 1e6); h = re.sub(r"APK \d+ Mo", f"APK {mb} Mo", h); h = re.sub(r"l’APK · \d+ Mo", f"l’APK · {mb} Mo", h)
    h = re.sub(r"(<code>outlaw-[^<]*\.apk</code> :<br><code>)[0-9a-f]{64}", lambda m: m.group(1) + ak["sha256"], h)
    zmb = f"{zk['size']/1e6:.1f}".replace(".", ","); h = re.sub(r"code source · [\d,]+ Mo", f"code source · {zmb} Mo", h)
    h = re.sub(r"<h2>Nouveautés de la [^<]*</h2>\s*<ul>.*?</ul>", f"<h2>Nouveautés de la {version}</h2>\n<ul>\n{notes_html}\n</ul>", h, flags=re.S)
    open(SITE + "/index.html", "w").write(h)
    os.remove(srczip)
    return ak, zk


UA = "Mozilla/5.0 (Linux; Android 13; itel P55+) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0 Mobile Safari/537.36"
NAV = ["-H", "Sec-Fetch-Mode: navigate", "-H", "Sec-Fetch-Dest: document", "-H", "Sec-Fetch-User: ?1", "-A", UA]

def _curl(url, extra=(), out="/dev/null"):
    r = subprocess.run(["curl", "-sL", "-m", "300", "-o", out, "-w", "%{http_code} %{size_download}", *extra, url], capture_output=True, text=True)
    code, size = r.stdout.split(); return int(code), int(size)

def verify(version, old_versions=("0.1.0", "0.1.1")):
    """Post-publish check AS A PHONE BROWSER (navigate headers) + as the in-app updater. Raises on any failure."""
    base = "https://outlaw.sites.tab.bot"; bust = "?_v=" + os.urandom(4).hex()
    u = json.loads(subprocess.run(["curl", "-s", "-m", "30", base + "/update.json" + bust], capture_output=True, text=True).stdout)
    assert u["versionName"] == version, u
    want = u["artifacts"]["online"]
    fails = []
    for path in ["/", "/confidentialite.html", "/confidentialite"]:
        c, s = _curl(base + path, NAV)
        if c != 200 or s < 500: fails.append((path, c, s))
    names = ["outlaw-latest.apk", f"outlaw-{version}.apk"] + [f"outlaw-{v}.apk" for v in old_versions]
    for n in names:
        tmp = "/tmp/_verify.apk"; c, s = _curl(base + "/files/" + n, NAV, tmp)
        ok = c == 200 and s == want["sizeBytes"] and sha(tmp) == want["sha256"]
        os.remove(tmp)
        if not ok: fails.append((n, c, s))
    # updater path (no navigate headers, exact url from update.json)
    tmp = "/tmp/_verify.apk"; c, s = _curl(want["url"], (), tmp); ok = c == 200 and sha(tmp) == want["sha256"]; os.remove(tmp)
    if not ok: fails.append(("updater-url", c, s))
    # resume on slow 4G
    c, s = _curl(base + "/files/outlaw-latest.apk", NAV + ["-r", "1000-1999"])
    if c != 206 or s != 1000: fails.append(("range", c, s))
    for n in [f"outlaw-{version}-source.zip", "outlaw-latest-source.zip"] + [f"outlaw-{v}-source.zip" for v in old_versions]:
        c, s = _curl(base + "/files/" + n, NAV)
        if c != 200 or s < 1_000_000: fails.append((n, c, s))
    c, s = _curl(base + "/does-not-exist", NAV)
    if c != 404: fails.append(("404", c, s))
    if fails: raise AssertionError(f"verify failed: {fails}")
    return "verify OK: pages, %d APK names (sha256 match, navigate), updater url, range 206, source zips, 404" % len(names)


def verify04(version, full_sha, full_size, old_versions=("0.1.0", "0.1.1", "0.1.2", "0.3.0"),
             bundle="outlaw-core-arm64-2026.10.1.tar.zst",
             bundle_sha="3703e2ea428e634974a121123efbc40e98f9322e756ba2a35bfeb85dff6facb6", bundle_size=73519889):
    """verify() + the -full APK (own name and old -full names), the Linux bundle the app downloads (+ .sha256), range on the bundle."""
    res = [verify(version, old_versions)]
    base = "https://outlaw.sites.tab.bot"; fails = []
    for n in [f"outlaw-{version}-full.apk", "outlaw-0.3.0-full.apk"]:
        tmp = "/dev/shm/_verify_full.apk"; c, s = _curl(base + "/files/" + n, NAV, tmp)
        ok = c == 200 and s == full_size and sha(tmp) == full_sha; os.remove(tmp)
        if not ok: fails.append((n, c, s))
    # the app's own request: plain GET, no navigate headers, exact URL from BuildConfig.CORE_RELEASE_BASE_URL
    tmp = "/dev/shm/_verify_core.tzst"; c, s = _curl(base + "/files/" + bundle, (), tmp)
    ok = c == 200 and s == bundle_size and sha(tmp) == bundle_sha; os.remove(tmp)
    if not ok: fails.append((bundle, c, s))
    c, s = _curl(base + "/files/" + bundle, NAV, "/dev/shm/_v_nav"); os.remove("/dev/shm/_v_nav") if os.path.exists("/dev/shm/_v_nav") else None
    if c != 200 or s != bundle_size: fails.append((bundle + " (navigate)", c, s))
    # resume in the middle and at the tail (the app resumes with Range: bytes=N-)
    c, s = _curl(base + "/files/" + bundle, ["-r", "40000000-40999999"])
    if c != 206 or s != 1000000: fails.append(("bundle range mid", c, s))
    c, s = _curl(base + "/files/" + bundle, ["-r", f"{bundle_size-5000}-"])
    if c != 206 or s != 5000: fails.append(("bundle range tail", c, s))
    r = subprocess.run(["curl", "-s", "-m", "30", base + "/files/" + bundle + ".sha256"], capture_output=True, text=True).stdout
    if bundle_sha not in r: fails.append((bundle + ".sha256", r[:80]))
    if fails: raise AssertionError(f"verify04 failed: {fails}")
    res.append("verify04 OK: -full APK (2 names, sha256), Linux bundle as the app requests it (200, size, sha256), navigate 200, ranges 206 mid/tail, .sha256")
    return res
