import { DurableObject } from "cloudflare:workers";

const ID = /^absent\.[a-z0-9]{2,40}$/;
const KEY = /^[A-Za-z][A-Za-z0-9_]{0,31}$/;
const VALUE = /^(#[0-9a-f]{6}([0-9a-f]{2})?|-?\d{1,6}(\.\d{1,6})?(,-?\d{1,6}(\.\d{1,6})?){0,3})$/i;
const LINK = /https?:|www\.|\.(com|net|org|gg|io|ru|xyz|me|tv|co)\b|@/i;
const PAGE = 24;
const MOST = 20_000;

export const plain = (text, most) => String(text ?? "").normalize("NFKC").replace(/[\p{C}<>{}[\]\\]/gu, "").replace(/\s+/g, " ").trim().slice(0, most);

export function readGrade(body) {
  if (!body || typeof body !== "object" || !Array.isArray(body.effects)) return null;
  const name = plain(body.name, 40);
  const author = plain(body.author, 24) || "Guest";
  if (name.length < 2 || LINK.test(name) || LINK.test(author)) return null;
  const effects = [];
  for (const e of body.effects.slice(0, 14)) {
    if (!e || !ID.test(e.id)) return null;
    const values = {};
    for (const [k, v] of Object.entries(e.values && typeof e.values === "object" ? e.values : {}).slice(0, 40)) {
      if (!KEY.test(k)) continue;
      if (typeof v === "number" && Number.isFinite(v) && Math.abs(v) <= 1e6) values[k] = Math.round(v * 1e5) / 1e5;
      else if (typeof v === "boolean") values[k] = v;
      else if (typeof v === "string" && VALUE.test(v)) values[k] = v.toLowerCase();
    }
    effects.push({ id: e.id, values });
  }
  if (!effects.length || JSON.stringify(effects).length > 8000) return null;
  const tags = (Array.isArray(body.tags) ? body.tags : []).map((t) => plain(t, 16).toLowerCase()).filter((t) => /^[\p{L}\p{N} -]{2,16}$/u.test(t)).slice(0, 5);
  return { name, author, effects, tags };
}

export class Shelf extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec("CREATE TABLE IF NOT EXISTS cc (id TEXT PRIMARY KEY, name TEXT, author TEXT, body TEXT, tags TEXT, hash TEXT UNIQUE, born INTEGER, likes INTEGER DEFAULT 0, uses INTEGER DEFAULT 0, reports INTEGER DEFAULT 0, secret TEXT, owner TEXT)");
    this.sql.exec("CREATE TABLE IF NOT EXISTS mark (id TEXT, who TEXT, kind TEXT, PRIMARY KEY (id, who, kind)) WITHOUT ROWID");
  }

  list({ q, sort, page }) {
    const order = sort === "new" ? "born DESC" : sort === "top" ? "likes DESC, uses DESC, born DESC" : "(likes * 3 + uses) * 1.0 / (((? - born) / 3600000.0) + 12) DESC, born DESC";
    const words = plain(q, 40).toLowerCase().split(" ").filter(Boolean).slice(0, 4);
    const where = ["reports < 3", ...words.map(() => "(lower(name) LIKE ? ESCAPE '!' OR lower(author) LIKE ? ESCAPE '!' OR tags LIKE ? ESCAPE '!')")].join(" AND ");
    const args = words.flatMap((w) => { const like = `%${w.replace(/[!%_]/g, "!$&")}%`; return [like, like, like]; });
    if (order.includes("?")) args.push(Date.now());
    const rows = this.sql.exec(`SELECT id, name, author, body, tags, born, likes, uses FROM cc WHERE ${where} ORDER BY ${order} LIMIT ${PAGE + 1} OFFSET ${page * PAGE}`, ...args).toArray();
    return { items: rows.slice(0, PAGE).map((r) => ({ id: r.id, name: r.name, author: r.author, effects: JSON.parse(r.body), tags: r.tags ? r.tags.split(",") : [], born: r.born, likes: r.likes, uses: r.uses })), more: rows.length > PAGE };
  }

  publish(grade, hash, secret, who) {
    if (this.sql.exec("SELECT count(*) AS n FROM cc").one().n >= MOST) return { error: "full" };
    const day = Date.now() - 86_400_000;
    if (this.sql.exec("SELECT count(*) AS n FROM cc WHERE owner = ? AND born > ?", who, day).one().n >= 10) return { error: "slow" };
    const old = this.sql.exec("SELECT id FROM cc WHERE hash = ?", hash).toArray()[0];
    if (old) return { error: "same", id: old.id };
    const id = crypto.randomUUID().replaceAll("-", "").slice(0, 16);
    this.sql.exec("INSERT INTO cc (id, name, author, body, tags, hash, born, secret, owner) VALUES (?,?,?,?,?,?,?,?,?)", id, grade.name, grade.author, JSON.stringify(grade.effects), grade.tags.join(","), hash, Date.now(), secret, who);
    return { id };
  }

  mark(id, who, kind) {
    if (!this.sql.exec("SELECT id FROM cc WHERE id = ?", id).toArray().length) return { error: "none" };
    const column = { like: "likes", use: "uses", report: "reports" }[kind];
    if (kind === "unlike") {
      if (this.sql.exec("DELETE FROM mark WHERE id = ? AND who = ? AND kind = 'like' RETURNING id", id, who).toArray().length) this.sql.exec("UPDATE cc SET likes = max(0, likes - 1) WHERE id = ?", id);
    } else if (this.sql.exec("INSERT OR IGNORE INTO mark VALUES (?,?,?) RETURNING id", id, who, kind).toArray().length) this.sql.exec(`UPDATE cc SET ${column} = ${column} + 1 WHERE id = ?`, id);
    return { ok: true };
  }

  drop(id, secret) {
    const gone = this.sql.exec("DELETE FROM cc WHERE id = ? AND secret = ? RETURNING id", id, secret).toArray().length;
    if (gone) this.sql.exec("DELETE FROM mark WHERE id = ?", id);
    return gone ? { ok: true } : { error: "none" };
  }
}
