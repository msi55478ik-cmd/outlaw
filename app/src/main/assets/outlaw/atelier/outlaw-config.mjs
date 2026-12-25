// outlaw-config — Outlaw Studio (Atelier), installed by the Outlaw app in the guest Linux.
// Two ways in, same requests:
//   node outlaw-config.mjs --mcp                 an MCP server (stdio, JSON-RPC 2.0) exposing the tool `outlaw_config`
//   node outlaw-config.mjs <op> [path] [file|-]  a command line (op = list | get | diff | history | set | delete | undo | revert)
// It never writes Outlaw's settings itself: it drops a request file the APP reads, and the app answers reads at once
// and shows every change to the person (« Demander » card) before applying it. No answer within the wait = nothing changed.
import fs from 'node:fs';
import path from 'node:path';

const BASE = process.env.OUTLAW_ATELIER_DIR || '/root/.outlaw/atelier';
const WAIT_S = Number(process.env.OUTLAW_APPROVAL_WAIT || 600);
const TOOL = {
  name: 'outlaw_config',
  description: "Outlaw Studio : lit et modifie Outlaw lui-même depuis le chat. Fichiers : theme.json (couleurs, polices, tailles, coins, espacement, mise en page ; appliqué tout de suite), loop.json (réglages de la boucle d’agent ; tools.deny / tools.ask ne font que restreindre), prompts/<profil>.md (prompt système d’un profil), rules/<nom>.md (règles lues par chaque agent), skills/<nom>/SKILL.md, scripts/<nom>.sh (scripts d’aide, copiés exécutables dans ~/.outlaw-studio/scripts). Lecture libre sans cette commande : ~/.outlaw-studio contient une copie à jour de tous ces fichiers et HISTORY.md. op = list | get | diff | history (lecture) ou set | delete | undo | revert (modification, montrée avant d’être appliquée — diff compris — à la personne qui accepte ou refuse ; rechargée à chaud ensuite, chaque changement a un bouton Annuler). Valeur invalide = rien n’est changé et la raison est renvoyée. Le mode d’approbation, le hook d’approbation, la liste « Toujours autorisé », les moteurs, les clés et les serveurs MCP ne sont pas modifiables. Tâche longue : lance-la avec ~/.outlaw-studio/bin/outlaw-run <nom> <commande> (la personne voit le journal en direct) et attends la fin avec ~/.outlaw-studio/bin/outlaw-wait <nom> au lieu de relire le journal toutes les 10 s.",
  inputSchema: {
    type: 'object',
    properties: {
      op: { type: 'string', enum: ['list', 'get', 'diff', 'history', 'set', 'delete', 'undo', 'revert'] },
      path: { type: 'string', description: 'theme.json, loop.json, prompts/<profil>.md, rules/<nom>.md, skills/<nom>/SKILL.md ou scripts/<nom>.sh' },
      content: { type: 'string', description: 'set / diff : le nouveau contenu complet du fichier' },
      change: { type: 'integer', description: 'undo : le numéro du changement ; revert : la version à restaurer' },
      summary: { type: 'string', description: 'une phrase pour la personne : ce que change la modification' },
    },
    required: ['op'],
  },
};

function slug() {
  let s = process.env.OUTLAW_PROJECT || path.basename(process.cwd()) || 'project';
  s = s.replace(/[^A-Za-z0-9._-]/g, '_').slice(0, 80);
  return !s || s.startsWith('.') ? 'project' : s;
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function ask(args) {
  const req = path.join(BASE, 'requests');
  const rep = path.join(BASE, 'replies');
  fs.mkdirSync(req, { recursive: true });
  fs.mkdirSync(rep, { recursive: true });
  const id = `${slug()}__c${Date.now()}-${process.pid}-${Math.floor(Math.random() * 1e6)}`;
  const file = path.join(req, `${id}.json`);
  fs.writeFileSync(`${file}.tmp`, JSON.stringify(args));
  fs.renameSync(`${file}.tmp`, file);
  const reply = path.join(rep, `${id}.json`);
  const until = Date.now() + WAIT_S * 1000;
  try {
    while (Date.now() < until) {
      if (fs.existsSync(reply)) {
        try {
          const text = JSON.parse(fs.readFileSync(reply, 'utf8')).text;
          fs.rmSync(reply, { force: true });
          return String(text ?? '');
        } catch { /* half-written: retry */ }
      }
      await sleep(400);
    }
  } finally {
    fs.rmSync(file, { force: true });
  }
  return "pas de réponse de l'app (Outlaw fermé ou personne n'a répondu) : rien n'a changé";
}

function send(msg) { process.stdout.write(JSON.stringify(msg) + '\n'); }

async function mcp() {
  let buf = '';
  process.stdin.setEncoding('utf8');
  process.stdin.on('data', async (chunk) => {
    buf += chunk;
    let i;
    while ((i = buf.indexOf('\n')) >= 0) {
      const line = buf.slice(0, i).trim();
      buf = buf.slice(i + 1);
      if (!line) continue;
      let m;
      try { m = JSON.parse(line); } catch { continue; }
      if (m.id === undefined || m.id === null) continue; // notifications
      if (m.method === 'initialize') {
        send({ jsonrpc: '2.0', id: m.id, result: { protocolVersion: m.params?.protocolVersion || '2025-06-18', capabilities: { tools: {} }, serverInfo: { name: 'outlaw-atelier', version: '1' } } });
      } else if (m.method === 'tools/list') {
        send({ jsonrpc: '2.0', id: m.id, result: { tools: [TOOL] } });
      } else if (m.method === 'tools/call') {
        if (m.params?.name !== TOOL.name) {
          send({ jsonrpc: '2.0', id: m.id, error: { code: -32602, message: `unknown tool ${m.params?.name}` } });
          continue;
        }
        const text = await ask(m.params?.arguments || {});
        const isError = /^(refusé|refused|arguments invalides|pas de réponse)/.test(text);
        send({ jsonrpc: '2.0', id: m.id, result: { content: [{ type: 'text', text }], isError } });
      } else if (m.method === 'ping') {
        send({ jsonrpc: '2.0', id: m.id, result: {} });
      } else {
        send({ jsonrpc: '2.0', id: m.id, error: { code: -32601, message: `method not found: ${m.method}` } });
      }
    }
  });
}

async function cli(argv) {
  const [op, p, src] = argv;
  if (!op) { console.error('usage: outlaw-config <list|get|diff|history|set|delete|undo|revert> [path] [file|-]'); process.exit(2); }
  const args = { op };
  if (op === 'undo' || op === 'revert') args.change = Number(p);
  else if (p) args.path = p;
  if (op === 'set' || op === 'diff') args.content = src && src !== '-' ? fs.readFileSync(src, 'utf8') : fs.readFileSync(0, 'utf8');
  console.log(await ask(args));
}

if (process.argv[2] === '--mcp') mcp(); else cli(process.argv.slice(2));
