import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { statement } from "../scripts/incident.mjs";
import { call, FakeWorld } from "./fakes";

const T0 = Date.UTC(2026, 11, 17, 1, 0, 0);

/** Runs an `npm run incident` command against the test database; the rows it changed (or, for show, found). */
async function incident(args: string[], now = T0): Promise<Record<string, unknown>[]> {
  return (await env.DB.prepare(statement(args, now).sql).all()).results;
}

async function status(): Promise<Record<string, unknown> | null> {
  const r = await call(new FakeWorld(), "/v1/status");
  expect(r.status).toBe(200);
  expect(r.headers.get("cache-control")).toBe("no-store");
  return r.body.incident as Record<string, unknown> | null;
}

describe("GET /v1/status", () => {
  it("says null when nothing is going on", async () => {
    expect(await status()).toBeNull();
  });

  it("reports an incident from its start, through an update, to its end", async () => {
    await incident(["start", "Translations are slow", "It's being fixed; texts still arrive."]);
    const started = { id: expect.any(String), title: "Translations are slow", message: "It's being fixed; texts still arrive.", startedAt: "2026-12-17T01:00:00.000Z" };
    expect(await status()).toEqual({ ...started, updatedAt: "2026-12-17T01:00:00.000Z" });
    const id = (await status())?.id;

    await incident(["update", "Translations are slow", "A fix is on its way."], T0 + 60_000);
    expect(await status()).toEqual({ ...started, id, message: "A fix is on its way.", updatedAt: "2026-12-17T01:01:00.000Z" });

    await incident(["end"], T0 + 120_000);
    expect(await status()).toBeNull();
  });

  it("gives a later incident its own id", async () => {
    await incident(["start", "One", "First."]);
    const first = await status();
    await incident(["end"]);
    await incident(["start", "One", "First."]);
    expect((await status())?.id).not.toBe(first?.id);
  });

  it("only answers GET", async () => {
    expect(await call(new FakeWorld(), "/v1/status", {})).toMatchObject({ status: 405, body: { error: "method_not_allowed" } });
  });
});

describe("npm run incident", () => {
  it("keeps one incident at a time, and changes nothing when there's none", async () => {
    expect(await incident(["show"])).toEqual([]);
    expect(await incident(["update", "A", "B"])).toEqual([]);
    expect(await incident(["end"])).toEqual([]);
    expect(await incident(["start", "A", "B"])).toHaveLength(1);
    expect(await incident(["start", "C", "D"])).toEqual([]);
    expect(await incident(["show"])).toMatchObject([{ title: "A", message: "B", ended_at: null }]);
  });

  it("stores quotes as text, never as SQL", async () => {
    const message = "Don't worry'); DROP TABLE incidents; --";
    await incident(["start", "It's \"slow\"", message]);
    expect(await status()).toMatchObject({ title: "It's \"slow\"", message });
  });

  it("refuses text the banner can't show, and commands it doesn't know", () => {
    for (const args of [["start"], ["start", "Title"], ["start", " ", "m"], ["start", "x".repeat(81), "m"], ["start", "t", "x".repeat(301)], ["start", "t", "a\nb"], ["update", "t", "m", "extra"], ["end", "now"], ["stop"], []]) {
      expect(() => statement(args, T0), JSON.stringify(args)).toThrow();
    }
  });
});
