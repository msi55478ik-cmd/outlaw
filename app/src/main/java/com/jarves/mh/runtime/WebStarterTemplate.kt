package com.jarves.mh.runtime

import java.io.File

/**
 * Outlaw 0.2 « Lovable dans ta poche », item 2: the ready web-app starter a new app begins from — plain HTML, CSS and
 * JavaScript, nothing to install, nothing fetched from the internet (so no network approval), served by a tiny
 * dependency-free Node server on this phone's loopback.
 */
object WebStarterTemplate {
    /** The port the starter's server listens on (the Aperçu opens it: PreviewDetect reads « --port »). */
    const val PORT = 8080
    /** The command that serves the app (the agent runs it in the background once the first version works). */
    const val SERVE_COMMAND = "node serve.mjs --port $PORT"

    /** Writes the starter into [dir] (which may already exist and be empty); [title] is the app's display name. */
    fun generate(dir: File, title: String) {
        dir.mkdirs()
        val safe = escapeHtml(title.replace(Regex("\\s+"), " ").trim().ifEmpty { "App" })
        File(dir, "index.html").writeText(HTML.replace("__TITLE__", safe))
        File(dir, "style.css").writeText(CSS)
        File(dir, "app.js").writeText(APP_JS)
        File(dir, "serve.mjs").writeText(SERVE_JS)
        File(dir, "AGENTS.md").writeText(AGENTS.replace("__SERVE__", SERVE_COMMAND).replace("__PORT__", PORT.toString()))
    }

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private val HTML = """<!doctype html>
<html lang="fr">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
  <meta name="theme-color" content="#0A0A0C">
  <title>__TITLE__</title>
  <link rel="stylesheet" href="style.css">
</head>
<body>
  <main id="app">
    <h1>__TITLE__</h1>
  </main>
  <script src="app.js"></script>
</body>
</html>
"""

    private val CSS = """/* Starter styles: phone first, light and dark, no web fonts (works offline). */
:root {
  color-scheme: light dark;
  --bg: #FAFAF7;
  --text: #111113;
  --muted: #6B6B70;
  --surface: #FFFFFF;
  --border: #E6E6E1;
  --accent: #047857;
  font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
}
@media (prefers-color-scheme: dark) {
  :root { --bg: #0A0A0C; --text: #F2F2F3; --muted: #9A9AA0; --surface: #16161A; --border: #26262B; --accent: #10B981; }
}
* { box-sizing: border-box; }
html, body { margin: 0; background: var(--bg); color: var(--text); }
body { min-height: 100vh; padding: env(safe-area-inset-top) 16px env(safe-area-inset-bottom); }
main { max-width: 640px; margin: 0 auto; padding: 24px 0; }
h1 { font-size: 28px; line-height: 1.2; margin: 8px 0 16px; }
button { font: inherit; min-height: 48px; padding: 0 16px; border-radius: 12px; border: 0; background: var(--accent); color: #fff; }
input, textarea { font: inherit; min-height: 48px; padding: 0 12px; border-radius: 12px; border: 1px solid var(--border); background: var(--surface); color: var(--text); }
"""

    private val APP_JS = """// Starter script: the app's behaviour goes here. Keep data on the phone with localStorage.
document.documentElement.dataset.ready = 'true';
"""

    private val SERVE_JS = """// Outlaw's starter server: serves this folder on this phone only (no package to install).
import { createServer } from 'node:http';
import { readFile, stat } from 'node:fs/promises';
import { extname, join, normalize, resolve } from 'node:path';

const args = process.argv.slice(2);
const at = args.indexOf('--port');
const port = Number(at >= 0 ? args[at + 1] : process.env.PORT) || 8080;
const root = resolve('.');
const types = {
  '.html': 'text/html; charset=utf-8', '.css': 'text/css; charset=utf-8', '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8', '.json': 'application/json; charset=utf-8', '.svg': 'image/svg+xml',
  '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.gif': 'image/gif', '.webp': 'image/webp',
  '.ico': 'image/x-icon', '.txt': 'text/plain; charset=utf-8', '.woff2': 'font/woff2',
};

createServer(async (req, res) => {
  try {
    const path = decodeURIComponent(new URL(req.url, 'http://x').pathname);
    let file = normalize(join(root, path));
    if (file !== root && !file.startsWith(root + '/')) { res.writeHead(403).end(); return; }
    if ((await stat(file).catch(() => null))?.isDirectory()) file = join(file, 'index.html');
    const body = await readFile(file);
    res.writeHead(200, { 'Content-Type': types[extname(file).toLowerCase()] || 'application/octet-stream', 'Cache-Control': 'no-store' });
    res.end(body);
  } catch {
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Not found');
  }
}).listen(port, '127.0.0.1', () => console.log(`Local: http://127.0.0.1:${'$'}{port}/`));
"""

    private val AGENTS = """# This app

A small web app that runs on this phone: plain HTML, CSS and JavaScript.

- Build it in these files (index.html, style.css, app.js); add files next to them if needed.
- Keep it dependency-free: no `npm install`, no CDN, no web fonts — everything must work offline.
- Save the app's data in the browser (localStorage).
- Phone first: one column, readable text, buttons at least 48 px high, light and dark mode.
- Preview: once the first version works, start the server in the background, once: `__SERVE__`
  (it serves this folder at http://127.0.0.1:__PORT__/ and the preview opens by itself). Do not start it twice.
"""

}
