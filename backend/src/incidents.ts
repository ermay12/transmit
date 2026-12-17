// GET /v1/status: the incident going on now, which the app shows its users in a banner.
// The developer starts, updates and ends incidents by hand with scripts/incident.mjs (README.md, "Incidents").

import { json } from "./http";

interface IncidentRow {
  id: number;
  title: string;
  message: string;
  started_at: number;
  updated_at: number;
}

export async function handleStatus(db: D1Database): Promise<Response> {
  const row = await db
    .prepare("SELECT id, title, message, started_at, updated_at FROM incidents WHERE ended_at IS NULL ORDER BY id DESC LIMIT 1")
    .first<IncidentRow>();
  return json({
    incident: row && {
      id: String(row.id),
      title: row.title,
      message: row.message,
      startedAt: new Date(row.started_at).toISOString(),
      updatedAt: new Date(row.updated_at).toISOString(),
    },
  });
}
