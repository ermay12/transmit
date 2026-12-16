// POST /v1/trial: the 7-day free trial, for app versions before 1.2.0 (later ones use /v1/free).
// One per device, gated by Play Integrity.

import type { Ctx } from "./context";
import { deviceCall } from "./device";
import { type Lease, secondsToNextUtcMidnight, type TrialRow, utcDay } from "./db";
import { ApiError, json, log } from "./http";
import { isoSeconds, money } from "./openrouter";

/** A restored trial needs at least this much time and money left to be worth a key. */
const MIN_REMAINING_MS = 60_000;
const MIN_REMAINING_USD = 0.001;

/** `network` is the client's networkKey() (a keyed hash), or null without a client address. */
export function handleTrial(ctx: Ctx, request: Request, network: string | null): Promise<Response> {
  return deviceCall(ctx, request, network, "/v1/trial", ({ lease, deviceHash, trial, now }) =>
    trial ? restoreTrial(ctx, lease, deviceHash, trial, now) : startTrial(ctx, lease, deviceHash, now),
  );
}

async function startTrial(ctx: Ctx, lease: Lease, deviceHash: string, now: number): Promise<Response> {
  const { trialAllowanceUsd: allowance, trialDailyBudgetUsd: budget } = ctx.config;
  const day = utcDay(now);

  // Reserve this trial's allowance in today's budget, atomically.
  const reserved = await ctx.db
    .prepare(
      `INSERT INTO trial_days (day, granted_usd, trials) SELECT ?1, ?2, 1 WHERE ?2 <= ?3 + 0.000001
       ON CONFLICT(day) DO UPDATE SET granted_usd = granted_usd + excluded.granted_usd, trials = trials + 1
       WHERE trial_days.granted_usd + excluded.granted_usd <= ?3 + 0.000001`,
    )
    .bind(day, allowance, budget)
    .run();
  if (!reserved.meta.changes) {
    const retryAfter = secondsToNextUtcMidnight(now);
    log("trial_capacity_reached", { day });
    throw new ApiError(
      "trial_capacity_reached",
      "Today's free trials are used up. Try again after midnight UTC.",
      { retryAfterSeconds: retryAfter },
      { "retry-after": String(retryAfter) },
    );
  }

  const expiresAt = Math.floor((now + ctx.config.trialDurationMs) / 1000) * 1000;
  let created;
  try {
    created = await ctx.openrouter.createKey({
      name: `${ctx.config.keyNamePrefix}-trial-${deviceHash.slice(0, 12)}`,
      limit: allowance,
      expiresAt,
    });
  } catch (err) {
    await ctx.db
      .prepare("UPDATE trial_days SET granted_usd = MAX(0, granted_usd - ?2), trials = MAX(0, trials - 1) WHERE day = ?1")
      .bind(day, allowance)
      .run();
    throw err;
  }
  await lease.finish([
    ctx.db
      .prepare("INSERT INTO trials (device_hash, created_at, expires_at, allowance_usd, key_hash) VALUES (?1, ?2, ?3, ?4, ?5)")
      .bind(deviceHash, now, expiresAt, allowance, created.hash),
  ]);
  log("trial_started", { key: created.hash.slice(0, 12) });
  return json({
    kind: "trial",
    key: created.key,
    keyHash: created.hash,
    allowanceUsd: allowance,
    remainingUsd: money(allowance),
    expiresAt: isoSeconds(expiresAt),
    restored: false,
  });
}

/** The device already had a trial. If it's still running, re-issue its key (reinstall); otherwise refuse. */
async function restoreTrial(ctx: Ctx, lease: Lease, deviceHash: string, trial: TrialRow, now: number): Promise<Response> {
  const used = () => new ApiError("trial_already_used", "This device has already used its free trial.");
  if (!trial.key_hash || trial.converted_at || trial.expires_at - now < MIN_REMAINING_MS) throw used();
  // Disable the old key first: that stops it at once and tells us what's left on it.
  const old = await ctx.openrouter.updateKey(trial.key_hash, { disabled: true });
  const remaining = old ? money(Math.min(trial.allowance_usd, (old.limit ?? 0) - old.usage)) : 0;
  if (remaining < MIN_REMAINING_USD) throw used();

  const created = await ctx.openrouter.createKey({
    name: `${ctx.config.keyNamePrefix}-trial-${deviceHash.slice(0, 12)}`,
    limit: remaining,
    expiresAt: trial.expires_at,
  });
  await lease.finish([ctx.db.prepare("UPDATE trials SET key_hash = ?2 WHERE device_hash = ?1").bind(deviceHash, created.hash)]);
  await ctx.openrouter.deleteQuietly(trial.key_hash);
  log("trial_restored", { key: created.hash.slice(0, 12) });
  return json({
    kind: "trial",
    key: created.key,
    keyHash: created.hash,
    allowanceUsd: trial.allowance_usd,
    remainingUsd: remaining,
    expiresAt: isoSeconds(trial.expires_at),
    restored: true,
  });
}

