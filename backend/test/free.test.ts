// POST /v1/free and the scheduled job's part of the free plan (src/free.ts, src/cron.ts).

import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { nextUtcMonday } from "../src/db";
import { call, cron, DAY, FakeWorld } from "./fakes";

const ANDROID_ID = "9774d56d682e549c";
/** The fake world starts on Wednesday 2026-11-18, 12:00 UTC. */
const MONDAY = Date.UTC(2026, 10, 23);
const IDLE = 90 * DAY;

let seq = 0;
async function free(world: FakeWorld, androidId = ANDROID_ID, envOverrides = {}) {
  const token = `itok-${++seq}`;
  await world.addIntegrity(token, androidId);
  return call(world, "/v1/free", { androidId, integrityToken: token }, { env: envOverrides });
}

const row = () => env.DB.prepare("SELECT * FROM free_plans").first<Record<string, unknown>>();
const rows = () => env.DB.prepare("SELECT COUNT(*) AS n FROM free_plans").first<number>("n");

describe("POST /v1/free", () => {
  it("issues a $0.50-a-week key with no end date", async () => {
    const world = new FakeWorld();
    const r = await free(world);
    expect(r.status).toBe(200);
    expect(r.body).toMatchObject({ kind: "free", allowanceUsd: 0.5, remainingUsd: 0.5, resetsAt: "2026-11-23T00:00:00Z", restored: false });
    const key = world.keys.get(r.body.keyHash as string)!;
    expect(r.body.key).toBe(key.key);
    expect(key).toMatchObject({ limit: 0.5, limit_reset: "weekly", expires_at: null, workspace_id: "ab9a85f5-3ee7-4578-a4a9-2600970bf7a6" });
    expect(key.name).toMatch(/^transmit-free-[0-9a-f]{12}$/);

    const stored = await row();
    expect(stored).toMatchObject({ key_hash: key.hash, created_at: world.now, allowance_usd: 0.5, limit_usd: 0.5, check_at: world.now + IDLE, converted_at: null });
    expect(JSON.stringify(stored)).not.toContain(ANDROID_ID);
    expect(JSON.stringify(stored)).not.toContain(key.key);
  });

  it("doesn't refill the week after a reinstall, and the job raises the limit again on Monday", async () => {
    const world = new FakeWorld();
    const first = await free(world);
    world.spend(first.body.keyHash as string, 0.2);
    world.now += DAY;

    const again = await free(world);
    expect(again.body).toMatchObject({ restored: true, allowanceUsd: 0.5, remainingUsd: 0.3 });
    expect(world.keys.has(first.body.keyHash as string)).toBe(false);
    const hash = again.body.keyHash as string;
    expect(world.keys.get(hash)).toMatchObject({ limit: 0.3, limit_reset: "weekly" });
    world.spend(hash, 0.1);
    expect((await free(world)).body).toMatchObject({ remainingUsd: 0.2 }); // and again, from the lower limit

    world.now = MONDAY - 60_000;
    expect((await cron(world)).freeKeysChecked).toBe(0);
    world.now = MONDAY + 60_000;
    expect((await cron(world)).freeKeysChecked).toBe(1);
    expect(world.liveKeys()).toMatchObject([{ limit: 0.5, limit_reset: "weekly" }]);
    expect(await row()).toMatchObject({ limit_usd: 0.5 });
    expect((await cron(world)).freeKeysChecked).toBe(0);
  });

  it("gives a used-up device its key with nothing on it until Monday", async () => {
    const world = new FakeWorld();
    const first = await free(world);
    world.spend(first.body.keyHash as string, 0.52); // the last request can go over
    const again = await free(world);
    expect(again.status).toBe(200);
    expect(again.body).toMatchObject({ remainingUsd: 0, allowanceUsd: 0.5, resetsAt: "2026-11-23T00:00:00Z" });
    expect(world.keys.get(again.body.keyHash as string)!.limit).toBe(0);
    world.now = MONDAY + 60_000;
    await cron(world);
    expect(world.keys.get(again.body.keyHash as string)!.limit).toBe(0.5);
  });

  it("gives a full week to a reinstall in a new week, even before the job has run", async () => {
    const world = new FakeWorld();
    const first = await free(world);
    world.spend(first.body.keyHash as string, 0.4);
    expect((await free(world)).body.remainingUsd).toBe(0.1);
    world.now = MONDAY + 1000;
    expect((await free(world)).body.remainingUsd).toBe(0.5);
    expect(await row()).toMatchObject({ limit_usd: 0.5, check_at: world.now + IDLE });
  });

  it("takes over from a free week that is running, used up or long over", async () => {
    const world = new FakeWorld();
    await world.addIntegrity("t", ANDROID_ID);
    const trial = await call(world, "/v1/trial", { androidId: ANDROID_ID, integrityToken: "t" });
    world.spend(trial.body.keyHash as string, 0.5);
    const r = await free(world);
    expect(r.body).toMatchObject({ kind: "free", remainingUsd: 0.5, restored: true });
    expect(world.liveKeys().map((k) => k.hash)).toEqual([r.body.keyHash]);
    expect(await env.DB.prepare("SELECT key_hash, ended_at FROM trials").first()).toEqual({ key_hash: null, ended_at: world.now });

    const other = "aaaa1111bbbb2222";
    await world.addIntegrity("t2", other);
    await call(world, "/v1/trial", { androidId: other, integrityToken: "t2" });
    world.now += 60 * DAY;
    await cron(world);
    expect((await free(world, other)).body).toMatchObject({ kind: "free", remainingUsd: 0.5 });
  });

  it("stops while the device has a subscription, and comes back when that ends", async () => {
    const world = new FakeWorld();
    const first = await free(world);
    world.addPurchase("tok");
    expect((await call(world, "/v1/subscription", { purchaseToken: "tok", androidId: ANDROID_ID })).status).toBe(200);
    expect(world.keys.has(first.body.keyHash as string)).toBe(false);
    expect(await row()).toMatchObject({ key_hash: null, converted_at: world.now, check_at: world.now + IDLE });

    world.now += 31 * DAY;
    const back = await free(world);
    expect(back.body).toMatchObject({ kind: "free", remainingUsd: 0.5 });
    expect(await row()).toMatchObject({ key_hash: back.body.keyHash, converted_at: null });
  });

  it("makes the same checks as the trial: Integrity, one call at a time, calls per network", async () => {
    const world = new FakeWorld();
    const bad = await call(world, "/v1/free", { androidId: ANDROID_ID, integrityToken: "junk" });
    expect(bad).toMatchObject({ status: 403, body: { error: "integrity_failed", reason: "token_invalid" } });
    expect((await call(world, "/v1/free", { androidId: ANDROID_ID })).body.error).toBe("bad_request");
    const limited = await free(world, ANDROID_ID, { TRIAL_CALLS_PER_IP_PER_DAY: "1" });
    expect(limited).toMatchObject({ status: 429, body: { error: "rate_limited" } });
    expect(world.keys.size).toBe(0);
    expect(await rows()).toBe(0);
  });

  it("can be retried when OpenRouter fails halfway through a reinstall", async () => {
    const world = new FakeWorld();
    const first = await free(world);
    world.spend(first.body.keyHash as string, 0.2);
    world.failCreates = 1;
    expect((await free(world)).body).toMatchObject({ error: "upstream_error", service: "openrouter" });
    expect((await free(world)).body).toMatchObject({ remainingUsd: 0.3 });
    expect(world.liveKeys()).toHaveLength(1);
  });
});

describe("the scheduled job and free plans", () => {
  it("deletes a key unused for 90 days with its row, and the device can come back", async () => {
    const world = new FakeWorld();
    const first = await free(world);
    world.now += 10 * DAY;
    world.spend(first.body.keyHash as string, 0.01);

    world.now += 80 * DAY; // 90 days after it was issued, 80 after it was used
    expect(await cron(world)).toMatchObject({ freeKeysChecked: 1, freePlansDeleted: 0 });
    world.now += 10 * DAY;
    expect(await cron(world)).toMatchObject({ freeKeysChecked: 0, freePlansDeleted: 1 });
    expect(world.keys.size).toBe(0);
    expect(await rows()).toBe(0);
    expect((await free(world)).body).toMatchObject({ remainingUsd: 0.5, restored: false });
  });

  it("deletes a subscriber's free-plan row after 90 days", async () => {
    const world = new FakeWorld();
    await free(world);
    world.addPurchase("tok", { expiry: world.now + 400 * DAY });
    await call(world, "/v1/subscription", { purchaseToken: "tok", androidId: ANDROID_ID });
    world.now += IDLE;
    expect((await cron(world)).freePlansDeleted).toBe(1);
    expect(await rows()).toBe(0);
  });

  it("moves existing keys to a changed weekly amount, a few per run", async () => {
    const world = new FakeWorld();
    for (let i = 0; i < 12; i++) expect((await free(world, `dev${i}`)).status).toBe(200);
    const more = { FREE_WEEKLY_USD: "0.80" };
    let runs = 0;
    while (world.liveKeys().some((k) => k.limit !== 0.8)) {
      const before = world.calls.length;
      const report = await cron(world, more);
      expect(report.subrequests).toBeLessThanOrEqual(10);
      expect(world.calls.length - before).toBeLessThanOrEqual(8);
      world.now += 600_000;
      if (++runs > 5) throw new Error("too many runs");
    }
    expect((await cron(world, more)).freeKeysChecked).toBe(0);
  });

  it("goes on to the other keys when one fails", async () => {
    const world = new FakeWorld();
    const a = await free(world, "dev1");
    await free(world, "dev2");
    const real = world.fetch;
    world.fetch = async (input, init) =>
      String(input).includes(a.body.keyHash as string) ? new Response("{}", { status: 500 }) : real(input, init);
    const report = await cron(world, { FREE_WEEKLY_USD: "0.80" });
    expect(report).toMatchObject({ errors: 1, freeKeysChecked: 1 });
  });
});

describe("nextUtcMonday", () => {
  it.each([
    ["2026-11-18T12:00:00Z", "2026-11-23T00:00:00Z"], // Wednesday
    ["2026-11-22T23:59:59Z", "2026-11-23T00:00:00Z"], // Sunday
    ["2026-11-23T00:00:00Z", "2026-11-30T00:00:00Z"], // Monday, just reset
    ["2026-12-30T08:00:00Z", "2027-01-04T00:00:00Z"], // across the year
  ])("%s -> %s", (from, to) => {
    expect(nextUtcMonday(Date.parse(from))).toBe(Date.parse(to));
  });
});
