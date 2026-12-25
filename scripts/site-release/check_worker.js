
const fs=require('fs'),crypto=require('crypto');
const S=process.argv[2];
let w=fs.readFileSync(S+'/_worker.js','utf8');
const a=w.indexOf('const MANIFEST = '),b=w.indexOf('};\n',a)+2;
const MANIFEST=JSON.parse(w.slice(a+17,b-1));
const fnSrc=w.slice(w.indexOf('function resolveEntry'),w.indexOf('function parseRange'));
const resolveEntry=new Function('MANIFEST',fnSrc+'; return resolveEntry;')(MANIFEST);
const out={};
for(const p of ['/files/outlaw-latest.apk','/files/outlaw-0.4.0.apk','/files/outlaw-0.3.0.apk','/files/outlaw-0.1.0.apk','/files/outlaw-0.1.1.apk','/files/outlaw-0.1.2.apk','/files/outlaw-0.4.0-full.apk','/files/outlaw-0.3.0-full.apk','/files/outlaw-latest-full.apk','/files/outlaw-latest-source.zip','/files/outlaw-0.4.0-source.zip','/files/outlaw-0.3.0-source.zip','/files/outlaw-0.1.2-source.zip','/files/outlaw-core-arm64-2026.10.1.tar.zst','/files/nope.apk','/files/outlaw-core-arm64-2026.10.1.tar.zst.sha256']){
  const e=resolveEntry(p); if(!e){out[p]=null;continue;}
  const h=crypto.createHash('sha256'); let n=0;
  for(const part of e.parts){const buf=fs.readFileSync(S+part.path); if(buf.length!==part.size) throw p; h.update(buf); n+=buf.length;}
  const d=h.digest('hex'); out[p]=[e.name, n===e.size && d===e.sha256 ? 'parts OK':'MISMATCH'];
}
console.log(JSON.stringify(out,null,1));
