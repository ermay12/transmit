// POST /v1/free: the free plan. Every device gets one OpenRouter key with a weekly limit
// (FREE_WEEKLY_USD) that OpenRouter itself resets each Monday at 00:00 UTC, and no end date.
// Whoever had a free week before, or a subscription that ended, gets it too.
//
// The app asks once and keeps the key. It asks again when it has none (a reinstall, cleared data, a
// subscription that ended) or when the key is gone (90 days without use, cron.ts). A device has one
// key at a time: a new one takes what's left of the week, so a reinstall doesn't refill it, and the
// job raises its limit to the full week's on Monday.

import type { Ctx } from "./context";
import { type DeviceCall, deviceCall } from "./device";
import { type FreeRow, nextUtcMonday } from "./db";
import { json, log } from "./http";
import { isoSeconds, type KeyInfo, money } from "./openrouter";

/** A free key unused for this long is deleted with its row (privacy policy, section 6). */
export const FREE_IDLE_MS = 90 * 86_400_000;

/** `network` is the client's networkKey() (a keyed hash), or null without a client address. */
export function handleFree(ctx: Ctx, request: Request, network: string | null): Promise<Response> {
  return deviceCall(ctx, request, network, "/v1/free", (device) => grantFree(ctx, device));
}

/** What's left of this week on the device's old key. */
function leftThisWeek(old: KeyInfo, row: FreeRow, allowance: number, now: number): number {
  // A limit that was due back up on Monday, but that the job hasn't raised yet, counts as raised.
  const limit = row.limit_usd < row.allowance_usd && now >= row.check_at ? allowance : (old.limit ?? 0);
  return money(Math.min(allowance, Math.max(0, limit - old.usageWeekly)));
}

async function grantFree(ctx: Ctx, { lease, deviceHash, trial, free, now }: DeviceCall): Promise<Response> {
  const allowance = money(ctx.config.freeWeeklyUsd);
  const resetsAt = nextUtcMonday(now);
  let remaining = allowance;
  if (free?.key_hash) {
    // Disable the old key first: that stops it at once and tells us what's left on it.
    const old = await ctx.openrouter.updateKey(free.key_hash, { disabled: true });
    if (old) remaining = leftThisWeek(old, free, allowance, now);
  }
  // With nothing left, the limit is 0 until Monday: the app has its key, and shows the week as used.
  const created = await ctx.openrouter.createKey({
    name: `${ctx.config.keyNamePrefix}-free-${deviceHash.slice(0, 12)}`,
    limit: remaining,
    limitReset: "weekly",
  });

  const writes = [
    ctx.db
      .prepare(
        `INSERT INTO free_plans (device_hash, created_at, key_hash, issued_at, allowance_usd, limit_usd, check_at)
         VALUES (?1, ?2, ?3, ?2, ?4, ?5, ?6)
         ON CONFLICT(device_hash) DO UPDATE SET key_hash = excluded.key_hash, issued_at = excluded.issued_at,
           allowance_usd = excluded.allowance_usd, limit_usd = excluded.limit_usd, check_at = excluded.check_at, converted_at = NULL`,
      )
      .bind(deviceHash, now, created.hash, allowance, remaining, remaining < allowance ? resetsAt : now + FREE_IDLE_MS),
  ];
  // A free week still running (from before 1.2.0) ends here; the free plan takes over.
  if (trial?.key_hash && (await ctx.openrouter.deleteQuietly(trial.key_hash))) {
    writes.push(
      ctx.db
        .prepare("UPDATE trials SET key_hash = NULL, ended_at = COALESCE(ended_at, ?3) WHERE device_hash = ?1 AND key_hash = ?2")
        .bind(deviceHash, trial.key_hash, now),
    );
  }
  await lease.finish(writes);
  if (free?.key_hash) await ctx.openrouter.deleteQuietly(free.key_hash);
  log(free ? "free_reissued" : "free_started", { key: created.hash.slice(0, 12) });
  return json({
    kind: "free",
    key: created.key,
    keyHash: created.hash,
    allowanceUsd: allowance,
    remainingUsd: remaining,
    resetsAt: isoSeconds(resetsAt),
    // Not this device's first time: it had the free plan, or a free week on an older version.
    restored: Boolean(free || trial),
  });
}
