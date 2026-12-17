// Starts, updates and ends the incident the app shows its users (GET /v1/status; README.md, "Incidents"):
//
//   npm run incident -- show
//   npm run incident -- start "Title" "Message"
//   npm run incident -- update "Title" "Message"
//   npm run incident -- end
//
// It writes to the live database through wrangler (set CLOUDFLARE_API_TOKEN and CLOUDFLARE_ACCOUNT_ID first); add
// --local for wrangler dev's. One incident at a time.

import { spawnSync } from "node:child_process";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const MAX_TITLE = 80;
const MAX_MESSAGE = 300;
const FIELDS = "id, title, message, started_at, updated_at, ended_at";

const quote = (s) => `'${s.replace(/'/g, "''")}'`;

function text(name, value, max) {
  const v = (value ?? "").trim();
  if (!v) throw new Error(`The ${name} is missing.`);
  if (v.length > max) throw new Error(`The ${name} is ${v.length} characters; the most is ${max}.`);
  // Control characters (a newline, say) have no place in a banner.
  if (/\p{Cc}/u.test(v)) throw new Error(`The ${name} must be one line of plain text.`);
  return v;
}

/** The SQL for a command, and what it means when that changed nothing. Exported for the tests. */
export function statement([command, title, message, ...rest], now) {
  if (rest.length) throw new Error("Too many arguments. Put the title and the message in quotes.");
  const copy = () => ({ t: quote(text("title", title, MAX_TITLE)), m: quote(text("message", message, MAX_MESSAGE)) });
  switch (command) {
    case "show":
      return { sql: `SELECT ${FIELDS} FROM incidents WHERE ended_at IS NULL`, none: "No incident is going on." };
    case "start": {
      const { t, m } = copy();
      return {
        sql: `INSERT INTO incidents (title, message, started_at, updated_at) SELECT ${t}, ${m}, ${now}, ${now} WHERE NOT EXISTS (SELECT 1 FROM incidents WHERE ended_at IS NULL) RETURNING ${FIELDS}`,
        none: "An incident is already going on. Use update, or end it first.",
        mustChange: true,
      };
    }
    case "update": {
      const { t, m } = copy();
      return {
        sql: `UPDATE incidents SET title = ${t}, message = ${m}, updated_at = ${now} WHERE ended_at IS NULL RETURNING ${FIELDS}`,
        none: "No incident is going on, so there's nothing to update.",
        mustChange: true,
      };
    }
    case "end":
      if (title !== undefined) throw new Error("end takes no text.");
      return {
        sql: `UPDATE incidents SET ended_at = ${now} WHERE ended_at IS NULL RETURNING ${FIELDS}`,
        none: "No incident is going on, so there's nothing to end.",
        mustChange: true,
      };
    default:
      throw new Error('Use: show | start "Title" "Message" | update "Title" "Message" | end   (--local for the local database)');
  }
}

function main(args) {
  const local = args.includes("--local");
  const { sql, none, mustChange } = statement(args.filter((a) => a !== "--local"), Date.now());
  const root = join(dirname(fileURLToPath(import.meta.url)), "..");
  const run = spawnSync("npx", ["wrangler", "d1", "execute", "transmit", local ? "--local" : "--remote", "--json", "--command", sql], {
    cwd: root,
    encoding: "utf8",
  });
  if (run.status !== 0) throw new Error(`wrangler failed:\n${run.stdout}${run.stderr}`);
  const rows = JSON.parse(run.stdout)[0].results;
  if (!rows.length) {
    if (mustChange) throw new Error(none);
    console.log(none);
    return;
  }
  for (const r of rows) {
    const at = (ms) => new Date(ms).toISOString();
    console.log(`#${r.id} ${r.title}\n   ${r.message}\n   started ${at(r.started_at)}, updated ${at(r.updated_at)}, ${r.ended_at ? `ended ${at(r.ended_at)}` : "going on now"}`);
  }
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href) {
  try {
    main(process.argv.slice(2));
  } catch (err) {
    console.error(err.message);
    process.exit(1);
  }
}
