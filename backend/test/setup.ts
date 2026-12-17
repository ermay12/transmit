import { applyD1Migrations } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { beforeEach } from "vitest";

await applyD1Migrations(env.DB, env.TEST_MIGRATIONS);

beforeEach(async () => {
  await env.DB.batch(
    ["trials", "free_plans", "trial_days", "subscriptions", "locks", "job_state", "trial_calls", "alert_events", "alerts_sent", "incidents"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)),
  );
});
