import { DurableObject } from "cloudflare:workers";

export const PART = 1_500_000;
export const MAX_PARCEL = 200 * 1024 * 1024;
const MAX_ALL = 4 * 1024 * 1024 * 1024;
const MAX_DAY = 600 * 1024 * 1024;
const DAY = 86_400_000;

export class Parcel extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    ctx.storage.sql.exec("CREATE TABLE IF NOT EXISTS part (n INTEGER PRIMARY KEY, body BLOB)");
  }

  async open(info) {
    if (await this.ctx.storage.get("info")) return false;
    await this.ctx.storage.put("info", { ...info, ready: false });
    await this.ctx.storage.setAlarm(Date.now() + 2 * 3_600_000);
    return true;
  }

  async put(token, n, body) {
    const info = await this.ctx.storage.get("info");
    if (!info || info.ready || info.token !== token) return "none";
    if (!Number.isInteger(n) || n < 0 || n >= info.parts || body.byteLength < 1 || body.byteLength > PART + 64) return "bad";
    this.ctx.storage.sql.exec("INSERT OR REPLACE INTO part (n, body) VALUES (?, ?)", n, body);
    return "ok";
  }

  async finish(token) {
    const info = await this.ctx.storage.get("info");
    if (!info || info.token !== token) return false;
    const { n, size } = this.ctx.storage.sql.exec("SELECT count(*) AS n, coalesce(sum(length(body)), 0) AS size FROM part").one();
    if (n !== info.parts || size > info.size) return false;
    await this.ctx.storage.put("info", { ...info, ready: true });
    await this.ctx.storage.setAlarm(info.until);
    return true;
  }

  async about() {
    const info = await this.ctx.storage.get("info");
    return info?.ready && info.until > Date.now() ? { parts: info.parts, size: info.size, until: info.until } : null;
  }

  async get(n) {
    const info = await this.ctx.storage.get("info");
    if (!info?.ready || info.until < Date.now()) return null;
    return this.ctx.storage.sql.exec("SELECT body FROM part WHERE n = ?", n).toArray()[0]?.body ?? null;
  }

  async drop(token) {
    const info = await this.ctx.storage.get("info");
    if (!info || (token !== null && info.token !== token)) return false;
    await this.env.DEPOT.get(this.env.DEPOT.idFromName("all")).give(info.id);
    await this.ctx.storage.deleteAlarm();
    await this.ctx.storage.deleteAll();
    return true;
  }

  async alarm() { await this.drop(null); }
}

export class Depot extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec("CREATE TABLE IF NOT EXISTS held (id TEXT PRIMARY KEY, who TEXT, size INTEGER, born INTEGER, until INTEGER)");
    this.sql.exec("CREATE TABLE IF NOT EXISTS day (who TEXT, at INTEGER, size INTEGER)");
  }

  take(id, who, size, until) {
    const now = Date.now();
    this.sql.exec("DELETE FROM held WHERE until < ?", now - 3_600_000);
    this.sql.exec("DELETE FROM day WHERE at < ?", now - DAY);
    const mine = this.sql.exec("SELECT coalesce(sum(size), 0) AS size, count(*) AS n FROM day WHERE who = ?", who).one();
    if (mine.size + size > MAX_DAY || mine.n >= 20) return "slow";
    if (this.sql.exec("SELECT coalesce(sum(size), 0) AS size FROM held").one().size + size > MAX_ALL) return "full";
    this.sql.exec("INSERT OR REPLACE INTO held VALUES (?,?,?,?,?)", id, who, size, now, until);
    this.sql.exec("INSERT INTO day VALUES (?,?,?)", who, now, size);
    return "ok";
  }

  give(id) { this.sql.exec("DELETE FROM held WHERE id = ?", id); }
}

const SCRIPT = `
const el=(i)=>document.getElementById(i),id=location.pathname.split("/")[2],say=(t)=>{el("say").textContent=t};
let files=null,whole=null;
const b64=(t)=>Uint8Array.from(atob(t.replace(/-/g,"+").replace(/_/g,"/")),(c)=>c.charCodeAt(0));
async function load(){
  if(whole)return whole;
  const raw=b64(location.hash.slice(1));if(raw.length!==32)throw Error("This link is missing its key. Ask for the whole link or QR code.");
  const key=await crypto.subtle.importKey("raw",raw,"AES-GCM",false,["decrypt"]);
  const info=await fetch("/p/"+id+"/info").then((r)=>{if(!r.ok)throw Error("This project is no longer available.");return r.json()});
  const parts=[];
  for(let n=0;n<info.parts;n++){
    const body=new Uint8Array(await fetch("/p/"+id+"/"+n).then((r)=>{if(!r.ok)throw Error("The download stopped. Try again.");return r.arrayBuffer()}));
    parts.push(await crypto.subtle.decrypt({name:"AES-GCM",iv:body.slice(0,12),additionalData:new TextEncoder().encode(n+"/"+info.parts)},key,body.slice(12)));
    say("Getting the project… "+Math.round((n+1)/info.parts*100)+"%");
  }
  whole=new Blob(parts,{type:"application/zip"});say("Ready.");return whole;
}
async function unzip(blob){
  if(files)return files;
  const d=new Uint8Array(await blob.arrayBuffer()),v=new DataView(d.buffer);let e=d.length-22;
  while(e>=0&&v.getUint32(e,true)!==0x06054b50)e--;
  if(e<0)throw Error("The package is damaged.");
  let at=v.getUint32(e+16,true);const out=[];
  for(let i=0;i<v.getUint16(e+10,true);i++){
    const how=v.getUint16(at+10,true),size=v.getUint32(at+20,true),nl=v.getUint16(at+28,true),xl=v.getUint16(at+30,true),cl=v.getUint16(at+32,true),from=v.getUint32(at+42,true);
    const name=new TextDecoder().decode(d.subarray(at+46,at+46+nl));
    const start=from+30+v.getUint16(from+26,true)+v.getUint16(from+28,true);
    if(!name.endsWith("/"))out.push({name,how,data:d.subarray(start,start+size)});
    at+=46+nl+xl+cl;
  }
  return files=out;
}
const read=async(f)=>f.how===0?new Blob([f.data]):new Response(new Blob([f.data]).stream().pipeThrough(new DecompressionStream("deflate-raw"))).blob();
function save(blob,name){const a=document.createElement("a");a.href=URL.createObjectURL(blob);a.download=name;document.body.append(a);a.click();a.remove();setTimeout(()=>URL.revokeObjectURL(a.href),60000)}
const clean=(n)=>n.split("/").pop().replace(/[^\\p{L}\\p{N} ._-]/gu,"_").slice(-100);
const run=(f)=>async()=>{document.querySelectorAll("button").forEach((b)=>b.disabled=true);try{await f()}catch(e){say(e.message||"That did not work.")}document.querySelectorAll("button").forEach((b)=>b.disabled=false)};
el("zip").onclick=run(async()=>{save(await load(),"project.zip")});
el("copy").onclick=run(async()=>{await navigator.clipboard.writeText(location.href);say("Link copied. In Absent Motion: Import, From a link.")});
el("xml").onclick=run(async()=>{
  const f=(await unzip(await load())).find((x)=>x.name.endsWith(".xml"));if(!f)throw Error("No project file inside.");
  const file=new File([await read(f)],"project.xml",{type:"text/xml"});
  if(navigator.canShare&&navigator.canShare({files:[file]})){try{await navigator.share({files:[file]});return}catch(e){if(e.name==="AbortError")return}}
  save(file,"project.xml");say("Saved project.xml. Share it to Alight Motion.");
});
el("media").onclick=run(async()=>{
  const all=(await unzip(await load())).filter((x)=>x.name.includes("media/")||x.name.includes("fonts/"));
  if(!all.length){say("This project has no media files.");return}
  for(const f of all){save(await read(f),clean(f.name).replace(/^\\d+_/,""));await new Promise((r)=>setTimeout(r,400))}
  say("Saved "+all.length+" files.");
});
fetch("/p/"+id+"/info").then((r)=>r.ok?r.json():null).then((i)=>say(i?(i.size/1048576).toFixed(1)+" MB, available until "+new Date(i.until).toLocaleString():"This project is no longer available."));
`;

export function parcelPage() {
  const nonce = crypto.randomUUID().replaceAll("-", "");
  const html = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex"><title>Absent Motion project</title><style nonce="${nonce}">body{margin:0;background:#17181f;color:#f2f2f5;font:16px/1.5 system-ui,sans-serif;display:grid;min-height:100vh;place-items:center}main{max-width:420px;padding:28px 22px}h1{font-size:22px;margin:0 0 4px}h2{font-size:16px;margin:26px 0 6px}p{color:#b6b7c4;margin:0 0 12px;font-size:14px}button{display:block;width:100%;margin:8px 0;padding:13px;border:0;border-radius:12px;background:#2b2d38;color:#fff;font-size:15px}button.main{background:#ff8f66;color:#201008;font-weight:700}button:disabled{opacity:.5}#say{min-height:22px;color:#ffb394}</style></head><body><main><h1>Absent Motion project</h1><p id="say">…</p><h2>Absent Motion</h2><p>Paste this link, or scan the code, under Import in the app. Everything comes with it.</p><button class="main" id="copy">Copy the link</button><button id="zip">Download the package</button><h2>Alight Motion</h2><p>Share the project file to Alight Motion, save the media, and pick each missing file once. Effects that only exist in Absent Motion do not appear there.</p><button id="xml">Send the project file</button><button id="media">Save the media files</button><p>The project is encrypted. Only people with the whole link can open it.</p></main><script nonce="${nonce}">${SCRIPT}</script></body></html>`;
  return new Response(html, { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "x-content-type-options": "nosniff", "referrer-policy": "no-referrer", "strict-transport-security": "max-age=31536000", "content-security-policy": `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'nonce-${nonce}'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'` } });
}
