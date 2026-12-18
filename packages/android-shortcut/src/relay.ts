/**
 * A tiny webhook relay that speaks the subset of the ntfy protocol the Android app uses,
 * so phones behind NAT / mobile networks can receive webhooks:
 *
 *   publish:    POST|PUT /<topic>          body = payload (any text/JSON, max 64 KB)
 *   subscribe:  GET /<topic>[,<topic>…]/json[?since=<id>]
 *               → newline-delimited JSON: {"event":"open"} … {"event":"message","id","time","topic","message"} …
 *               keepalive events every 30 s
 *
 * The app subscribes to `<secret>-<hook>` topics, one per `on.webhook("<hook>")` trigger.
 * ntfy.sh or a self-hosted ntfy server work the same way.
 */
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import { randomBytes, timingSafeEqual } from "node:crypto";

export interface RelayOptions {
  /** If set, publishers and subscribers must send `Authorization: Bearer <token>` or `?token=<token>`. */
  token?: string;
  /** Messages kept per topic for reconnecting subscribers (default 100). */
  cacheSize?: number;
  /** How long cached messages are kept, ms (default 12 h). */
  cacheMs?: number;
  /** Keepalive interval, ms (default 30 s). */
  keepaliveMs?: number;
  log?: (line: string) => void;
}

interface Message {
  id: string;
  time: number;
  event: "message";
  topic: string;
  message: string;
  title?: string;
}

const TOPIC = /^[A-Za-z0-9_-]{1,64}$/;
const MAX_BODY = 64 * 1024;

export function createRelayServer(options: RelayOptions = {}): Server {
  const cacheSize = options.cacheSize ?? 100;
  const cacheMs = options.cacheMs ?? 12 * 60 * 60 * 1000;
  const keepaliveMs = options.keepaliveMs ?? 30_000;
  const log = options.log ?? (() => {});
  const cache = new Map<string, Message[]>();
  const subscribers = new Map<string, Set<ServerResponse>>();

  const authorized = (req: IncomingMessage, url: URL) => {
    if (!options.token) return true;
    const header = req.headers.authorization ?? "";
    const given = header.startsWith("Bearer ") ? header.slice(7) : url.searchParams.get("token") ?? "";
    const a = Buffer.from(given);
    const b = Buffer.from(options.token);
    return a.length === b.length && timingSafeEqual(a, b);
  };

  const send = (res: ServerResponse, status: number, body: unknown) => {
    res.writeHead(status, { "Content-Type": "application/json", "Access-Control-Allow-Origin": "*" });
    res.end(JSON.stringify(body) + "\n");
  };

  const prune = (topic: string) => {
    const list = cache.get(topic);
    if (!list) return [];
    const cutoff = Date.now() - cacheMs;
    const kept = list.filter((m) => m.time * 1000 >= cutoff).slice(-cacheSize);
    if (kept.length) cache.set(topic, kept);
    else cache.delete(topic);
    return kept;
  };

  const publish = (topic: string, body: string, title: string | undefined): Message => {
    const msg: Message = {
      id: randomBytes(6).toString("base64url"),
      time: Math.floor(Date.now() / 1000),
      event: "message",
      topic,
      message: body,
      ...(title && { title }),
    };
    cache.set(topic, [...prune(topic), msg]);
    const line = JSON.stringify(msg) + "\n";
    for (const res of subscribers.get(topic) ?? []) res.write(line);
    log(`→ ${topic} (${body.length} B, ${subscribers.get(topic)?.size ?? 0} abone)`);
    return msg;
  };

  const subscribe = (req: IncomingMessage, res: ServerResponse, topics: string[], since: string | null) => {
    res.writeHead(200, {
      "Content-Type": "application/x-ndjson; charset=utf-8",
      "Cache-Control": "no-cache",
      "X-Accel-Buffering": "no",
    });
    res.write(JSON.stringify({ event: "open", topic: topics.join(","), time: Math.floor(Date.now() / 1000) }) + "\n");

    // Replay what the subscriber missed while reconnecting.
    if (since) {
      const backlog = topics.flatMap((t) => prune(t)).sort((a, b) => a.time - b.time);
      const idx = since === "all" ? -1 : backlog.findIndex((m) => m.id === since);
      const sinceTime = /^\d+$/.test(since) ? Number(since) : null;
      const missed = sinceTime !== null ? backlog.filter((m) => m.time >= sinceTime) : idx >= 0 || since === "all" ? backlog.slice(idx + 1) : [];
      for (const m of missed) res.write(JSON.stringify(m) + "\n");
    }

    for (const t of topics) {
      if (!subscribers.has(t)) subscribers.set(t, new Set());
      subscribers.get(t)!.add(res);
    }
    const keepalive = setInterval(() => res.write(JSON.stringify({ event: "keepalive", time: Math.floor(Date.now() / 1000) }) + "\n"), keepaliveMs);
    log(`+ abone: ${topics.join(",")}`);
    req.on("close", () => {
      clearInterval(keepalive);
      for (const t of topics) {
        subscribers.get(t)?.delete(res);
        if (subscribers.get(t)?.size === 0) subscribers.delete(t);
      }
      log(`- abone: ${topics.join(",")}`);
    });
  };

  return createServer((req, res) => {
    const url = new URL(req.url ?? "/", "http://relay");
    const parts = url.pathname.split("/").filter(Boolean);

    if (req.method === "OPTIONS") {
      res.writeHead(204, {
        "Access-Control-Allow-Origin": "*",
        "Access-Control-Allow-Methods": "GET, POST, PUT",
        "Access-Control-Allow-Headers": "Authorization, Content-Type, X-Title",
      });
      return res.end();
    }
    if (parts.length === 0) {
      res.writeHead(200, { "Content-Type": "text/plain; charset=utf-8" });
      return res.end("android-shortcut relay — POST /<topic> ile yayınla, GET /<topic>/json ile dinle\n");
    }
    if (!authorized(req, url)) return send(res, 401, { error: "unauthorized" });

    // GET /<topics>/json
    if (req.method === "GET" && parts.length === 2 && parts[1] === "json") {
      const topics = parts[0]!.split(",");
      if (topics.length > 50 || !topics.every((t) => TOPIC.test(t))) return send(res, 400, { error: "invalid topic" });
      return subscribe(req, res, topics, url.searchParams.get("since"));
    }

    // POST|PUT /<topic>
    if ((req.method === "POST" || req.method === "PUT") && parts.length === 1) {
      const topic = parts[0]!;
      if (!TOPIC.test(topic)) return send(res, 400, { error: "invalid topic" });
      const chunks: Buffer[] = [];
      let size = 0;
      let tooLarge = false;
      req.on("data", (c: Buffer) => {
        size += c.length;
        if (size > MAX_BODY) tooLarge = true;
        else chunks.push(c);
      });
      req.on("end", () => {
        if (tooLarge) return send(res, 413, { error: "body too large (max 64 KB)" });
        const title = req.headers["x-title"];
        send(res, 200, publish(topic, Buffer.concat(chunks).toString("utf8"), typeof title === "string" ? title : undefined));
      });
      return;
    }

    send(res, 404, { error: "not found" });
  });
}
