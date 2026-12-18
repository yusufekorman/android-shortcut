import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { compile } from "../src/compiler/index.js";
import type { ShortcutFile } from "../src/ir.js";

function ok(src: string): ShortcutFile {
  const r = compile(src, { includeSource: false });
  if (!r.ok) throw new Error(r.errors.map((e) => `${e.line}:${e.column} ${e.message}`).join("\n"));
  return r.shortcut;
}

function errors(src: string) {
  const r = compile(src);
  if (r.ok) throw new Error("expected compile errors");
  return r.errors;
}

const header = `import { shortcut, on, notify, toast, device, storage, http, log, date } from "android-shortcut";\n`;
const body = (code: string, extra = "") =>
  `${header}${extra}\nexport default shortcut({ name: "T", async run(e) {\n${code}\n} });`;

describe("templates", () => {
  const dir = join(__dirname, "../templates");
  for (const f of readdirSync(dir).filter((f) => f.endsWith(".ts"))) {
    it(`compiles ${f}`, () => {
      const sc = ok(readFileSync(join(dir, f), "utf8").replaceAll("__NAME__", "Test"));
      expect(sc.format).toBe("android-shortcut");
      expect(sc.name).toBe("Test");
      expect(sc.actions.length).toBeGreaterThan(0);
    });
  }
});

describe("config", () => {
  it("reads name, icon, color and defaults to manual trigger", () => {
    const sc = ok(`${header}export default shortcut({ name: "Merhaba", icon: "bolt", color: "#FF9500", run() { notify("x"); } });`);
    expect(sc).toMatchObject({ name: "Merhaba", icon: "bolt", color: "#FF9500", triggers: [{ type: "manual" }] });
    expect(sc.permissions).toEqual(["notifications"]);
  });

  it("parses triggers with static constants", () => {
    const sc = ok(`${header}
      const ESIK = 15;
      const AG = "Ev";
      export default shortcut({
        name: "T",
        triggers: [on.battery({ below: ESIK }), on.time("7:05", { days: ["mon", "fri"] }), on.wifi("connected", { ssid: AG }), on.interval(5), on.notification({ app: "com.whatsapp" })],
        run() {},
      });`);
    expect(sc.triggers).toEqual([
      { type: "battery", below: 15 },
      { type: "time", at: "07:05", days: ["mon", "fri"] },
      { type: "wifi", event: "connected", ssid: "Ev" },
      { type: "interval", minutes: 15 },
      { type: "notification", app: "com.whatsapp" },
    ]);
    expect(sc.permissions).toEqual(["exactAlarm", "location", "notificationListener", "notifications"]);
  });

  it("rejects bad triggers", () => {
    expect(errors(`${header}export default shortcut({ name: "T", triggers: [on.time("25:00")], run() {} });`)[0]!.message).toMatch(/HH:mm/);
    expect(errors(`${header}export default shortcut({ name: "T", triggers: [on.charging("maybe")], run() {} });`)[0]!.message).toMatch(/connected/);
    expect(errors(`${header}export default shortcut({ name: "T", triggers: [on.sms()], run() {} });`)[0]!.message).toMatch(/Bilinmeyen tetikleyici/);
  });

  it("requires a name and run", () => {
    expect(errors(`${header}export default shortcut({ run() {} });`)[0]!.message).toMatch(/name/);
    expect(errors(`${header}export default shortcut({ name: "x" });`)[0]!.message).toMatch(/run/);
  });

  it("supports a named shortcut exported later and arrow run", () => {
    const sc = ok(`${header}const s = shortcut({ name: "A", run: () => toast("hi") });\nexport default s;`);
    expect(sc.actions).toEqual([{ k: "block", body: [{ k: "expr", expr: { k: "call", fn: "toast", args: [{ k: "lit", v: "hi" }] }, line: 2 }] }]);
  });

  it("works without imports (code typed in the app)", () => {
    const sc = ok(`export default shortcut({ name: "A", triggers: [on.boot()], run() { notify("x", device.model()); } });`);
    expect(sc.triggers).toEqual([{ type: "boot" }]);
  });

  it("supports aliased and namespace imports", () => {
    const sc = ok(`import * as S from "android-shortcut";
      import { notify as n } from "android-shortcut";
      export default S.shortcut({ name: "A", triggers: [S.on.manual()], run() { n(String(S.device.batteryLevel())); } });`);
    const call = (sc.actions[0] as any).body[0].expr;
    expect(call.fn).toBe("notify");
    expect(call.args[0].args[0]).toEqual({ k: "call", fn: "device.batteryLevel", args: [] });
  });

  it("rejects imports from other modules", () => {
    expect(errors(`import fs from "fs";\nexport default shortcut({ name: "A", run() {} });`)[0]!.message).toMatch(/android-shortcut/);
  });
});

describe("statements", () => {
  const actions = (code: string, extra = "") => (ok(body(code, extra)).actions.at(-1) as any).body;

  it("compiles variables, if/else and template strings", () => {
    const [decl, iff] = actions(`
      const level = device.batteryLevel();
      if (level < 20 && !device.isCharging()) { notify("Düşük", \`%\${level}\`); } else toast("iyi");
    `);
    expect(decl).toMatchObject({ k: "let", name: "level", value: { k: "call", fn: "device.batteryLevel" } });
    expect(iff.k).toBe("if");
    expect(iff.cond).toMatchObject({ k: "logic", op: "&&", l: { k: "bin", op: "<" }, r: { k: "un", op: "!" } });
    expect(iff.then[0].expr.args[1]).toEqual({ k: "tpl", parts: ["%", { k: "var", name: "level" }] });
    expect(iff.else[0].expr.fn).toBe("toast");
  });

  it("maps === to == and strips await / TS syntax", () => {
    const [s] = actions(`const r = (await http.get("https://x") as any)!; `);
    expect(s.value).toEqual({ k: "call", fn: "http.get", args: [{ k: "lit", v: "https://x" }] });
    const [c] = actions(`if (e.type === "boot") log("b");`);
    expect(c.cond.op).toBe("==");
  });

  it("compiles loops, update expressions and compound assignment", () => {
    const [, loop, forOf] = actions(`
      let total = 0;
      for (let i = 0; i < 3; i++) { total += i; if (i == 1) continue; }
      for (const x of [1, 2]) { if (x > 1) break; }
    `);
    expect(loop.k).toBe("for");
    expect(loop.init[0]).toMatchObject({ k: "let", name: "i" });
    expect(loop.update[0]).toMatchObject({ k: "set", op: "+=", target: { k: "var", name: "i" } });
    expect(loop.body[0]).toMatchObject({ k: "set", op: "+=", target: { k: "var", name: "total" } });
    expect(forOf).toMatchObject({ k: "forOf", name: "x", iter: { k: "arr" } });
  });

  it("compiles while, do-while, try/catch/finally and throw", () => {
    const [, w, d, tr] = actions(`
      let n = 0;
      while (n < 3) n++;
      do { n--; } while (n > 0);
      try { throw "x"; } catch (err) { log(err); } finally { toast("bitti"); }
    `);
    expect(w.k).toBe("while");
    expect(d).toMatchObject({ k: "while", doWhile: true });
    expect(tr).toMatchObject({ k: "try", catchVar: "err", body: [{ k: "throw" }], finally: [{ k: "expr" }] });
  });

  it("desugars switch into an if chain with default last", () => {
    const [tmp, blk] = actions(`
      switch (date.weekday()) {
        default: toast("hafta içi"); break;
        case "sat":
        case "sun": toast("hafta sonu"); break;
      }
    `);
    expect(tmp.k).toBe("let");
    const iff = blk.body[0];
    expect(iff.cond).toMatchObject({ k: "logic", op: "||" });
    expect(iff.then[0].expr.args[0].v).toBe("hafta sonu");
    expect(iff.else[0].expr.args[0].v).toBe("hafta içi");
  });

  it("rejects switch fallthrough", () => {
    expect(errors(body(`switch (1) { case 1: toast("a"); case 2: toast("b"); }`))[0]!.message).toMatch(/fallthrough/);
  });

  it("supports object and array destructuring", () => {
    const stmts = actions(`const { status, json: data } = await http.get("u"); const [a, b = 2] = [1];`);
    expect(stmts.map((s: any) => s.name)).toEqual(["$t0", "status", "data", "$t1", "a", "b"]);
    expect(stmts[5].value).toMatchObject({ k: "logic", op: "??" });
  });

  it("supports methods and member access", () => {
    const [s, l] = actions(`const s = "Merhaba".toUpperCase().slice(0, 3); const l = s.length;`);
    expect(s.value).toMatchObject({ k: "method", name: "slice", obj: { k: "method", name: "toUpperCase" } });
    expect(l.value).toEqual({ k: "get", obj: { k: "var", name: "s" }, prop: { k: "lit", v: "length" } });
  });

  it("maps console.log to log and supports Math", () => {
    const [a, b] = actions(`console.log("x"); const r = Math.round(Math.PI);`);
    expect(a.expr.fn).toBe("log");
    expect(b.value).toEqual({ k: "call", fn: "Math.round", args: [{ k: "lit", v: Math.PI }] });
  });

  it("compiles top-level helper functions and globals", () => {
    const sc = ok(`${header}
      const PREFIX = "Pil";
      function label(n: number): string { return \`\${PREFIX} %\${n}\`; }
      export default shortcut({ name: "T", run() { notify(label(device.batteryLevel())); } });`);
    expect(sc.actions[0]).toMatchObject({ k: "let", name: "PREFIX" });
    expect(sc.functions!.label).toMatchObject({ params: ["n"], body: [{ k: "return", value: { k: "tpl" } }] });
    expect((sc.actions[1] as any).body[0].expr.args[0]).toMatchObject({ k: "invoke", name: "label" });
  });

  it("records statement lines", () => {
    const [s] = actions(`toast("x");`);
    expect(s.line).toBe(4);
  });
});

describe("errors", () => {
  it("reports unknown functions with suggestions and position", () => {
    const [err] = errors(body(`notfy("x");`));
    expect(err!.message).toMatch(/'notfy' tanımlı değil/);
    expect(err!.line).toBe(4);
    const [err2] = errors(body(`device.batteryLvl();`));
    expect(err2!.message).toMatch(/device.batteryLevel/);
  });

  it("reports wrong argument counts", () => {
    expect(errors(body(`notify();`))[0]!.message).toMatch(/1-3 argüman/);
  });

  it("reports undefined variables and const reassignment", () => {
    expect(errors(body(`log(yok);`))[0]!.message).toMatch(/'yok' tanımlı değil/);
    expect(errors(body(`const a = 1; a = 2;`))[0]!.message).toMatch(/const/);
  });

  it("reports syntax errors with location", () => {
    const [err] = errors(body(`if (`));
    expect(err!.message).toMatch(/Sözdizimi/);
    expect(err!.line).toBeGreaterThan(1);
  });

  it("collects several errors at once", () => {
    expect(errors(body(`foo(); bar(); new Date();`)).length).toBe(3);
  });

  it("rejects break outside loops and inside callbacks", () => {
    expect(errors(body(`if (true) { break; }`))[0]!.message).toMatch(/break/);
    expect(errors(body(`for (const x of [1]) { [1].forEach(() => { break; }); }`)).length).toBeGreaterThan(0);
  });
});

describe("webhook trigger", () => {
  it("parses on.webhook and requests battery optimisation exemption", () => {
    const sc = ok(`${header}export default shortcut({ name: "W", triggers: [on.webhook("kapi-zili")], run(e) { log(e.body, e.json?.kim); } });`);
    expect(sc.triggers).toEqual([{ type: "webhook", hook: "kapi-zili" }]);
    expect(sc.permissions).toContain("batteryOptimization");
  });

  it("validates the hook name", () => {
    expect(errors(`${header}export default shortcut({ name: "W", triggers: [on.webhook("Kapı Zili")], run() {} });`)[0]!.message).toMatch(/on.webhook/);
  });
});

describe("closures", () => {
  it("compiles arrow functions, callbacks and value calls", () => {
    const sc = ok(`${header}
function twice(n: number) { return n * 2; }
export default shortcut({ name: "C", run() {
  const add = (a: number, b = 1) => a + b;
  const xs = [1, 2, 3].map((x) => add(x)).filter(function (x) { return x > 2; });
  log(xs.map(twice), inner(2), ((y: number) => y)(1));
  function inner(k: number) { return k + 1; }
} });`);
    const body = (sc.actions.at(-1) as any).body;
    expect(body[0]).toMatchObject({ k: "let", name: "inner", value: { k: "fn", params: ["k"], name: "inner" } });
    expect(body[1]).toMatchObject({ k: "let", name: "add", value: { k: "fn", params: ["a", "b"] } });
    expect(body[1].value.body[0]).toMatchObject({ k: "set", op: "??=", target: { k: "var", name: "b" } });
    const json = JSON.stringify(sc);
    expect(json).toContain('"k":"apply","fn":{"k":"var","name":"add"}');
    expect(json).toContain('"k":"method","obj":{"k":"arr"');
    expect(json).toContain('"name":"map","args":[{"k":"var","name":"twice"}]');
  });

  it("supports destructured parameters", () => {
    const sc = ok(`${header}export default shortcut({ name: "C", run() { const f = ({ a }: any, [b]: number[]) => a + b; log(f({ a: 1 }, [2])); } });`);
    expect(JSON.stringify(sc)).toContain('"params":["$t0","$t1"]');
  });

  it("rejects rest parameters and unknown methods", () => {
    expect(errors(`${header}export default shortcut({ name: "C", run() { const f = (...a: any[]) => a; } });`)[0]!.message).toMatch(/rest/);
    expect(errors(`${header}export default shortcut({ name: "C", run() { [1].mapp((x) => x); } });`)[0]!.message).toMatch(/'map' mi/);
  });
});

describe("interaction, location and share", () => {
  it("compiles prompts and runShortcut", () => {
    // no imports: the DSL names are available as globals (as in the app's editor)
    const sc = ok(`export default shortcut({ name: "I", triggers: [on.time("08:00")], async run() {
      const c = await chooseFromMenu("Ne?", ["a", "b"]);
      const n = await askForInput("Kaç?", { type: "number" });
      if (await confirm("Emin?")) await alert("Tamam");
      const r = await runShortcut("Diğer", { c, n });
      const here = await location.current();
      log(r, here?.lat);
    } });`);
    expect(sc.permissions).toEqual(expect.arrayContaining(["overlay", "location"]));
    expect(JSON.stringify(sc)).toContain('"fn":"runShortcut"');
  });

  it("validates location and share triggers", () => {
    const sc = ok(`${header}export default shortcut({ name: "L", triggers: [on.location({ lat: 41.01, lng: 28.97, radius: 200, name: "Ev" }, "exit"), on.share({ types: ["url", "image"] })], run() {} });`);
    expect(sc.triggers).toEqual([
      { type: "location", lat: 41.01, lng: 28.97, radius: 200, event: "exit", name: "Ev" },
      { type: "share", types: ["url", "image"] },
    ]);
    expect(sc.permissions).toEqual(expect.arrayContaining(["location", "backgroundLocation"]));
    expect(ok(`${header}export default shortcut({ name: "L", triggers: [on.location({ lat: 1, lng: 2 })], run() {} });`).triggers[0]).toMatchObject({ radius: 150, event: "enter" });
    expect(errors(`${header}export default shortcut({ name: "L", triggers: [on.location({ lat: 100, lng: 2 })], run() {} });`)[0]!.message).toMatch(/on.location/);
    expect(errors(`${header}export default shortcut({ name: "L", triggers: [on.location({ lat: 1, lng: 2, radius: 20 })], run() {} });`)[0]!.message).toMatch(/radius/);
    expect(errors(`${header}export default shortcut({ name: "S", triggers: [on.share({ types: ["pdf"] })], run() {} });`)[0]!.message).toMatch(/types/);
  });
});

describe("cron trigger", () => {
  const tr = (expr: string) => `import { shortcut, on, notify } from "android-shortcut";
export default shortcut({ name: "C", triggers: [on.cron(${JSON.stringify(expr)})], run() { notify("x"); } });`;

  it("validates and normalises expressions", () => {
    expect(ok(tr("*/15 9-18 * * MON-FRI")).triggers).toEqual([{ type: "cron", expr: "*/15 9-18 * * mon-fri" }]);
    expect(ok(tr("@daily")).triggers).toEqual([{ type: "cron", expr: "0 0 * * *" }]);
    expect(ok(tr("@daily")).permissions).toContain("exactAlarm");
    expect(errors(tr("* * *"))[0]!.message).toMatch(/5 alan/);
    expect(errors(tr("61 * * * *"))[0]!.message).toMatch(/dakika 0-59/);
    expect(errors(tr("0 0 * * funday"))[0]!.message).toMatch(/bilinmeyen/);
  });
});

describe("cron schedule", async () => {
  const { nextCron } = await import("../src/cron.js");
  const at = (s: string) => new Date(s);
  const fmt = (d: Date | null) =>
    d && `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")} ${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;

  it("finds the next run", () => {
    expect(fmt(nextCron("*/15 * * * *", at("2026-03-02T10:07:30")))).toBe("2026-03-02 10:15");
    expect(fmt(nextCron("30 8 * * mon-fri", at("2026-03-06T09:00:00")))).toBe("2026-03-09 08:30"); // Fri → Mon
    expect(fmt(nextCron("0 0 1 * *", at("2026-01-31T12:00:00")))).toBe("2026-02-01 00:00");
    expect(fmt(nextCron("0 12 29 2 *", at("2026-03-01T00:00:00")))).toBe("2028-02-29 12:00");
    // both day fields restricted → either matches (the 13th or any Friday)
    expect(fmt(nextCron("0 9 13 * 5", at("2026-03-01T00:00:00")))).toBe("2026-03-06 09:00");
    expect(fmt(nextCron("0 9 * * 7", at("2026-03-02T00:00:00")))).toBe("2026-03-08 09:00"); // 7 = Sunday
  });
});

describe("env and ai", () => {
  const src = (code: string) => `import { shortcut, env, ai, notify } from "android-shortcut";
const tavsiye = { name: "tavsiye", description: "d", parameters: { konu: "string" }, run: (a: any) => "ok" };
export default shortcut({ name: "A", async run() {\n${code}\n} });`;

  it("records env names and requires a fixed name", () => {
    const sc = ok(src(`notify(env.get("API_URL") ?? ""); env.get("B");`));
    expect(sc.env).toEqual(["API_URL", "B"]);
    expect(errors(src(`const n = String(1); env.get(n);`))[0]!.message).toMatch(/sabit/);
    expect(errors(src(`env.get("bad-name");`))[0]!.message).toMatch(/sabit/);
  });

  it("expands built-in tools and collects their permissions", () => {
    const sc = ok(src(`const r = await ai.run({ prompt: "hi", model: "x/y", tools: ["notify", "location.current", tavsiye], maxSteps: 3 }); notify(r);`));
    expect(sc.aiTools).toEqual(["location.current", "notify"]);
    expect(sc.permissions).toEqual(expect.arrayContaining(["location", "notifications"]));
    const call = JSON.stringify(sc.actions);
    expect(call).toContain('"builtin"');
    expect(call).toContain('\\"required\\":[\\"title\\"]');
    expect(call).toContain('"name":"tavsiye"');
  });

  it("rejects unknown tools and non-literal tool lists", () => {
    expect(errors(src(`await ai.run({ prompt: "x", tools: ["notfy"] });`))[0]!.message).toMatch(/'notify' mi/);
    expect(errors(src(`await ai.run({ prompt: "x", tools: ["openApp", "wait"] });`))[0]!.message).toMatch(/'wait' yapay zekâ/);
    expect(errors(src(`const t = ["notify"]; await ai.run({ prompt: "x", tools: t });`))[0]!.message).toMatch(/doğrudan bir dizi/);
  });

  it("compiles ai.ask", () => {
    const sc = ok(src(`const a = await ai.ask("2+2?", { json: true }); notify(String(a.x));`));
    expect(sc.aiTools).toBeUndefined();
  });
});
