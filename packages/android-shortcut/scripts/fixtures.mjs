// Compiles test/fixtures/*.ts into android/app/src/test/resources/fixtures/*.json
// so the Kotlin interpreter tests run exactly what the compiler produces.
import { readdirSync, readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { basename, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { compile } from "../dist/compiler/index.js";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const src = join(root, "test/fixtures");
const out = join(root, "../../android/app/src/test/resources/fixtures");
mkdirSync(out, { recursive: true });
for (const f of readdirSync(src).filter((f) => f.endsWith(".ts"))) {
  const r = compile(readFileSync(join(src, f), "utf8"), { includeSource: false });
  if (!r.ok) throw new Error(`${f}: ${JSON.stringify(r.errors)}`);
  writeFileSync(join(out, basename(f, ".ts") + ".json"), JSON.stringify(r.shortcut, null, 2) + "\n");
  console.log("fixture", f);
}

// Reference output: run semantics.ts in real JavaScript with a tiny shim,
// so the Kotlin interpreter is checked against actual JS behaviour.
import * as esbuild from "esbuild";
{
  const code = (await esbuild.transform(readFileSync(join(src, "semantics.ts"), "utf8"), { loader: "ts", format: "cjs" })).code;
  const lines = [];
  const store = new Map();
  const fmt = (v) => (typeof v === "string" ? v : v !== null && typeof v === "object" ? JSON.stringify(v) : String(v));
  const shim = {
    shortcut: (c) => c,
    log: (...a) => lines.push(a.map(fmt).join(" ")),
    storage: {
      get: (k, d) => (store.has(k) ? JSON.parse(store.get(k)) : d),
      set: (k, v) => store.set(k, JSON.stringify(v)),
      remove: (k) => store.delete(k),
    },
  };
  const module = { exports: {} };
  new Function("require", "module", "exports", code)(() => shim, module, module.exports);
  const ret = module.exports.default.run({ type: "manual" });
  lines.push(`return ${fmt(ret)}`);
  writeFileSync(join(out, "semantics.expected.txt"), lines.join("\n") + "\n");
  console.log("expected output", lines.length, "lines");
}

// Share link as produced by `android-shortcut link` (decoded by ShareLinksTest.kt).
import { deflateRawSync } from "node:zlib";
{
  const src = readFileSync(join(root, "templates/battery-alert.ts"), "utf8").replace(/^\/\/ @template.*\n/m, "").replaceAll("__NAME__", "Pil uyarısı");
  const r = compile(src);
  if (!r.ok) throw new Error("battery-alert failed");
  const link = "ashortcut://import?z=1&d=" + deflateRawSync(Buffer.from(JSON.stringify(r.shortcut), "utf8"), { level: 9 }).toString("base64url");
  writeFileSync(join(out, "cli-link.txt"), link + "\n");
  console.log("share link fixture", link.length, "chars");
}
