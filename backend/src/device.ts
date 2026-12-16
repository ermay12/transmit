// What /v1/free and /v1/trial share: one call per device at a time, the network's daily limit, and
// the Play Integrity check that a real Play install on this device is asking.

import type { Ctx } from "./context";
import { keyedHash, trialRequestHash } from "./crypto";
import { firstRow, type FreeRow, freeStmt, Lease, secondsToNextUtcMidnight, trialStmt, type TrialRow, utcDay } from "./db";
import type { IntegrityPayload } from "./google";
import { ApiError, log, readJson, requiredString } from "./http";
import { rateLimited } from "./ratelimit";
import { adoptSharedToken, readSharedToken, shareTokenWrites } from "./shared-token";

const ANDROID_ID = /^[A-Za-z0-9]+$/;
const INTEGRITY_TOKEN = /^[A-Za-z0-9._\-+/=]+$/;
/** Clock skew we tolerate for a token timestamp in the future. */
const FUTURE_SKEW_MS = 5 * 60_000;

/** A device whose Integrity check passed, with what the database knows about it. */
export interface DeviceCall {
  /** Held until `grant` returns; put its last writes in `lease.finish`. */
  lease: Lease;
  deviceHash: string;
  trial: TrialRow | null;
  free: FreeRow | null;
  now: number;
}

/** `network` is the client's networkKey() (a keyed hash), or null without a client address. */
export async function deviceCall(
  ctx: Ctx,
  request: Request,
  network: string | null,
  path: string,
  grant: (device: DeviceCall) => Promise<Response>,
): Promise<Response> {
  const body = await readJson(request);
  const androidId = requiredString(body, "androidId", ANDROID_ID, 64);
  const integrityToken = requiredString(body, "integrityToken", INTEGRITY_TOKEN, 20_000);
  const now = ctx.now();

  // One D1 round trip: take the device's lease, read its rows and the shared Google token,
  // and count this call against the network's daily limit.
  const deviceHash = await keyedHash(ctx.keys, "device", androidId);
  const lease = new Lease(ctx.db, `trial:${deviceHash}`, now, () => shareTokenWrites(ctx));
  const first = [lease.acquire(), trialStmt(ctx.db, deviceHash), freeStmt(ctx.db, deviceHash), readSharedToken(ctx.db)];
  if (network) {
    first.push(
      ctx.db
        .prepare(
          `INSERT INTO trial_calls (day, ip_hash, calls) VALUES (?1, ?2, 1)
           ON CONFLICT(day, ip_hash) DO UPDATE SET calls = calls + 1 RETURNING calls`,
        )
        .bind(utcDay(now), network),
    );
  }
  const [locked, trial, free, token, calls] = await ctx.db.batch(first);
  const held = lease.took(locked);
  try {
    if ((firstRow<{ calls: number }>(calls)?.calls ?? 0) > ctx.config.trialCallsPerIpPerDay) {
      log("rate_limited", { path, window: "day" });
      throw rateLimited(secondsToNextUtcMidnight(now));
    }
    // Checked before the Integrity call, so a concurrent duplicate doesn't spend one.
    if (!held) throw new ApiError("busy", "A request for this device is already in progress.");
    await adoptSharedToken(ctx, firstRow<{ value: string }>(token)?.value);
    await verifyIntegrity(ctx, integrityToken, await trialRequestHash(androidId), now);
    return await grant({ lease, deviceHash, trial: firstRow<TrialRow>(trial), free: firstRow<FreeRow>(free), now });
  } finally {
    await lease.end();
  }
}

function integrityFailed(reason: string, message: string): ApiError {
  return new ApiError("integrity_failed", message, { reason });
}

async function verifyIntegrity(ctx: Ctx, token: string, expectedHash: string, now: number): Promise<void> {
  const payload: IntegrityPayload | null = await ctx.google.decodeIntegrityToken(token);
  if (!payload) throw integrityFailed("token_invalid", "Google could not decode the integrity token.");
  const req = payload.requestDetails ?? {};
  if (req.requestPackageName !== ctx.config.packageName) {
    throw integrityFailed("wrong_package", "The integrity token was requested by another package.");
  }
  if (req.requestHash !== expectedHash) {
    throw integrityFailed("request_hash_mismatch", "The integrity token's requestHash does not match this androidId.");
  }
  const ts = Number(req.timestampMillis);
  if (!Number.isFinite(ts) || now - ts > ctx.config.integrityMaxAgeMs || ts - now > FUTURE_SKEW_MS) {
    throw integrityFailed("token_expired", "The integrity token is too old; request a new one.");
  }
  const app = payload.appIntegrity ?? {};
  if (app.appRecognitionVerdict !== "PLAY_RECOGNIZED" || (app.packageName && app.packageName !== ctx.config.packageName)) {
    throw integrityFailed("app_not_recognized", "This copy of the app was not installed from Google Play.");
  }
  if (payload.accountDetails?.appLicensingVerdict !== "LICENSED") {
    throw integrityFailed("unlicensed", "The app is not licensed to this Google Play account.");
  }
  if (!(payload.deviceIntegrity?.deviceRecognitionVerdict ?? []).includes("MEETS_DEVICE_INTEGRITY")) {
    throw integrityFailed("device_integrity", "This device does not meet Play device integrity.");
  }
}
