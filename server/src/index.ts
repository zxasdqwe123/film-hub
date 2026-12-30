import Fastify from "fastify";
import db from "./db.js";

const app = Fastify({ logger: true });
const BASE = process.env.PUBLIC_BASE_URL ?? "http://localhost:8080";

const CLASSES = [
  { type_id: 1, type_name: "电影" },
  { type_id: 2, type_name: "剧集" },
  { type_id: 3, type_name: "动漫" },
];

// TVBox 配置订阅
app.get("/tvbox/config.json", async () => ({
  wallpaper: "",
  sites: [
    {
      key: "film-hub",
      name: "FilmHub",
      type: 1,
      api: `${BASE}/api.php/provide/vod`,
      searchable: 1,
      quickSearch: 1,
      filterable: 1,
    },
  ],
  parses: [],
  lives: [],
}));

// MacCMS 风格接口 (type 1 / JSON)
app.get("/api.php/provide/vod", async (req) => {
  const q = req.query as Record<string, string>;
  const page = Math.max(1, Number(q.pg ?? 1));
  const size = 20;
  const where: string[] = [];
  const args: (string | number)[] = [];
  if (q.t) { where.push("type_id = ?"); args.push(Number(q.t)); }
  if (q.wd) { where.push("name LIKE ?"); args.push(`%${q.wd}%`); }
  const w = where.length ? `WHERE ${where.join(" AND ")}` : "";

  if (q.ac === "detail" && q.ids) {
    const ids = q.ids.split(",").map(Number).filter(Boolean);
    const rows = db
      .prepare(`SELECT * FROM vod WHERE id IN (${ids.map(() => "?").join(",") || "NULL"})`)
      .all(...ids);
    return result(rows, 1, rows.length);
  }
  const total = (db.prepare(`SELECT COUNT(*) c FROM vod ${w}`).get(...args) as { c: number }).c;
  const rows = db
    .prepare(`SELECT * FROM vod ${w} ORDER BY updated_at DESC LIMIT ? OFFSET ?`)
    .all(...args, size, (page - 1) * size);
  return result(rows, page, total, size);
});

function result(rows: any[], page: number, total: number, size = 20) {
  return {
    code: 1, msg: "ok", page, pagecount: Math.max(1, Math.ceil(total / size)), limit: size, total,
    class: CLASSES,
    list: rows.map((r) => ({
      vod_id: r.id, vod_name: r.name, type_id: r.type_id, vod_pic: r.pic,
      vod_year: r.year, vod_area: r.area, vod_remarks: r.remarks, vod_content: r.content,
      vod_play_from: r.play_from, vod_play_url: r.play_url,
    })),
  };
}

app.get("/health", async () => ({ ok: true }));

app.listen({ port: Number(process.env.PORT ?? 8080), host: "0.0.0.0" });
