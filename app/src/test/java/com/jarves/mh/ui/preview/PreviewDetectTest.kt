package com.jarves.mh.ui.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Outlaw 0.2 item 1 (« l'aperçu s'ouvre tout seul »): RED on fee097c7 + stub (nothing was read from the agent's runs). */
class PreviewDetectTest {
    @Test fun aServerCommandNamesItsAddress() {
        assertEquals("http://127.0.0.1:8080/", PreviewDetect.fromCommand("python3 -m http.server 8080"))
        assertEquals("http://127.0.0.1:8000/", PreviewDetect.fromCommand("cd app && python -m http.server"))
        assertEquals("http://127.0.0.1:4000/", PreviewDetect.fromCommand("npx serve -l 4000 ."))
        assertEquals("http://127.0.0.1:3000/", PreviewDetect.fromCommand("npx serve ."))
        assertEquals("http://127.0.0.1:9090/", PreviewDetect.fromCommand("npx http-server -p 9090"))
        assertEquals("http://127.0.0.1:8080/", PreviewDetect.fromCommand("npx http-server"))
        assertEquals("http://127.0.0.1:8001/", PreviewDetect.fromCommand("php -S 0.0.0.0:8001"))
        assertEquals("http://127.0.0.1:5000/", PreviewDetect.fromCommand("PORT=5000 node server.js"))
        assertEquals("http://127.0.0.1:5173/", PreviewDetect.fromCommand("npx vite"))
        assertEquals("http://127.0.0.1:4173/", PreviewDetect.fromCommand("node /opt/outlaw/serve.mjs --port 4173"))
        assertNull(PreviewDetect.fromCommand("npm test"))
        assertNull(PreviewDetect.fromCommand("ls -la"))
        assertNull("a port out of range", PreviewDetect.fromCommand("python3 -m http.server 99999"))
    }

    @Test fun printedLoopbackAddressesAreRead_neverTheInternet() {
        assertEquals("http://127.0.0.1:5173/", PreviewDetect.fromText("  VITE ready\n  ➜  Local:   http://localhost:5173/\n  ➜  Network: use --host"))
        assertEquals("http://127.0.0.1:3000/", PreviewDetect.fromText("Serving on http://0.0.0.0:3000"))
        assertEquals("http://127.0.0.1:8080/", PreviewDetect.fromText("listening at http://127.0.0.1:8080/index.html"))
        assertNull(PreviewDetect.fromText("see https://docs.wave.com:443/api"))
        assertNull(PreviewDetect.fromText("nothing here"))
    }
}
