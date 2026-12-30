import { DatabaseSync } from "node:sqlite";

const db = new DatabaseSync(process.env.DB_PATH ?? "data.db");
db.exec("PRAGMA journal_mode = WAL");
db.exec(`
CREATE TABLE IF NOT EXISTS vod (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  type_id INTEGER NOT NULL DEFAULT 1,
  pic TEXT DEFAULT '',
  year TEXT DEFAULT '',
  area TEXT DEFAULT '',
  remarks TEXT DEFAULT '',
  content TEXT DEFAULT '',
  -- 播放源: "来源名$$$来源名" ; 每个来源 "集名$地址#集名$地址"
  play_from TEXT NOT NULL DEFAULT 'quark',
  play_url TEXT NOT NULL DEFAULT '',
  updated_at INTEGER NOT NULL DEFAULT (unixepoch())
);
`);
export default db;
