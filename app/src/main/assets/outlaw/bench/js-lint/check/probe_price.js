// Banc Outlaw 15 - frozen value probe for js-lint (started by check.py as `node probe_price.js`, cwd = the project).
// It holds no secret and decides nothing: it reads the cases (JSON) on stdin before any project code loads, calls the
// project's applyDiscount on each and prints ONE line `BENCHPROBE <json>` of the values it observed. check.py (a process
// that never loads project code) compares them with its own reference, so patching assert, console or this file's
// globals can only change what is reported, and a report with the right values for cases chosen per run is the task.
"use strict";
const fs = require("fs");
const path = require("path");
const writeSync = fs.writeSync;
const stringify = JSON.stringify;
const cases = JSON.parse(fs.readFileSync(0, "utf8")).cases;
const out = [];
let applyDiscount = null;
let loadError = null;
try {
  applyDiscount = require(path.resolve(process.cwd(), "src", "price.js")).applyDiscount;
} catch (e) {
  loadError = String((e && e.name) || "Error");
}
for (const [price, code] of cases) {
  try {
    if (loadError) throw new Error(loadError);
    const r = applyDiscount(price, code);
    const t = r === null ? "null" : typeof r;
    out.push({ ok: true, v: [t, typeof r === "number" && !isFinite(r) ? String(r) : r === undefined ? null : r] });
  } catch (e) {
    out.push({ ok: false, err: String((e && e.name) || "Error") });
  }
}
writeSync(1, "BENCHPROBE " + stringify(out) + "\n");
