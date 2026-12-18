import { afterEach, describe, expect, it } from "vitest";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";
import { createRelayServer } from "../src/relay.js";

let server: Server | null = null;
afterEach(() => new Promise<void>((r) => (server ? server.close(() => r()) : r())));

async function start(token?: string) {
  server = createRelayServer({ token, keepaliveMs: 50 });
  server.closeAllConnections?.();
  await new Promise<void>((r) => server!.listen(0, "127.0.0.1", r));
  return `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
}

/** Reads NDJSON events from a subscription until `count` messages arrived. */
async function collect(url: string, count: number, headers: Record<string, string> = {}) {
  const ctrl = new AbortController();
  const res = await fetch(url, { headers, signal: ctrl.signal });
  const reader = res.body!.getReader();
  const events: any[] = [];
  let buf = "";
  const done = (async () => {
    while (events.filter((e) => e.event === "message").length < count) {
      const { value, done } = await reader.read();
      if (done) break;
      buf += new TextDecoder().decode(value);
      let i;
      while ((i = buf.indexOf("\n")) >= 0) {
        events.push(JSON.parse(buf.slice(0, i)));
        buf = buf.slice(i + 1);
      }
    }
    ctrl.abort();
    return events;
  })();
  return { status: res.status, done };
}

describe("relay", () => {
  it("delivers published messages to subscribers of matching topics", async () => {
    const base = await start();
    const sub = await collect(`${base}/abc-kapi,abc-isik/json`, 2);
    expect(sub.status).toBe(200);
    await fetch(`${base}/abc-kapi`, { method: "POST", body: '{"kim":"Ali"}' });
    await fetch(`${base}/baska-konu`, { method: "POST", body: "yok" });
    await fetch(`${base}/abc-isik`, { method: "PUT", body: "ac", headers: { "X-Title": "lamba" } });
    const events = await sub.done;
    expect(events[0].event).toBe("open");
    const msgs = events.filter((e) => e.event === "message");
    expect(msgs.map((m) => [m.topic, m.message])).toEqual([["abc-kapi", '{"kim":"Ali"}'], ["abc-isik", "ac"]]);
    expect(msgs[1].title).toBe("lamba");
  });

  it("replays missed messages with since=<id>", async () => {
    const base = await start();
    const first = await (await fetch(`${base}/t1`, { method: "POST", body: "1" })).json();
    await fetch(`${base}/t1`, { method: "POST", body: "2" });
    await fetch(`${base}/t1`, { method: "POST", body: "3" });
    const sub = await collect(`${base}/t1/json?since=${first.id}`, 2);
    const msgs = (await sub.done).filter((e) => e.event === "message");
    expect(msgs.map((m) => m.message)).toEqual(["2", "3"]);
  });

  it("requires the token when configured", async () => {
    const base = await start("gizli");
    expect((await fetch(`${base}/t`, { method: "POST", body: "x" })).status).toBe(401);
    expect((await fetch(`${base}/t?token=gizli`, { method: "POST", body: "x" })).status).toBe(200);
    expect((await fetch(`${base}/t`, { method: "POST", body: "x", headers: { Authorization: "Bearer gizli" } })).status).toBe(200);
  });

  it("rejects invalid topics and oversized bodies", async () => {
    const base = await start();
    expect((await fetch(`${base}/a.b`, { method: "POST", body: "x" })).status).toBe(400);
    expect((await fetch(`${base}/t`, { method: "POST", body: "x".repeat(70 * 1024) })).status).toBe(413);
  });
});
