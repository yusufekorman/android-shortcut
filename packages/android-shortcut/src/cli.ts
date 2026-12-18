#!/usr/bin/env node
/**
 * android-shortcut CLI
 *
 *   android-shortcut init [dir]                 create a shortcut project
 *   android-shortcut new <name> [-t template]   create a shortcut from a template
 *   android-shortcut templates                  list templates
 *   android-shortcut build [paths...]           compile to *.shortcut.json
 *   android-shortcut check [paths...]           compile without writing
 *   android-shortcut link <file> [--qr]         print an import link for the phone
 *   android-shortcut api                        list available actions
 */
import { deflateRawSync } from "node:zlib";
import { existsSync, mkdirSync, readFileSync, readdirSync, statSync, writeFileSync } from "node:fs";
import { basename, dirname, extname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { compile, type Diagnostic } from "./compiler/index.js";
import { FUNCTIONS } from "./registry.js";
import { createRelayServer } from "./relay.js";
import type { ShortcutFile } from "./ir.js";

const PKG_ROOT = join(dirname(fileURLToPath(import.meta.url)), "..");
const TEMPLATES_DIR = join(PKG_ROOT, "templates");
const VERSION: string = JSON.parse(readFileSync(join(PKG_ROOT, "package.json"), "utf8")).version;
const LINK_PREFIX = "ashortcut://import?z=1&d=";

const color = process.stdout.isTTY && !process.env.NO_COLOR;
const c = (code: number) => (s: string) => (color ? `\x1b[${code}m${s}\x1b[0m` : s);
const red = c(31), yellow = c(33), green = c(32), dim = c(2), bold = c(1), cyan = c(36);

// ---------------------------------------------------------------------------
// argument parsing
// ---------------------------------------------------------------------------

interface Args {
  _: string[];
  flags: Record<string, string | boolean>;
}

function parseArgs(argv: string[]): Args {
  const out: Args = { _: [], flags: {} };
  const short: Record<string, string> = { t: "template", o: "out", h: "help", v: "version", d: "dir", p: "port" };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]!;
    if (a.startsWith("--")) {
      const [k, v] = a.slice(2).split("=", 2) as [string, string | undefined];
      if (k.startsWith("no-")) out.flags[k.slice(3)] = false;
      else if (v !== undefined) out.flags[k] = v;
      else if (["template", "out", "dir", "name", "port", "host", "token"].includes(k) && argv[i + 1] && !argv[i + 1]!.startsWith("-")) out.flags[k] = argv[++i]!;
      else out.flags[k] = true;
    } else if (a.startsWith("-") && a.length === 2) {
      const k = short[a[1]!] ?? a[1]!;
      if (["template", "out", "dir", "port"].includes(k) && argv[i + 1]) out.flags[k] = argv[++i]!;
      else out.flags[k] = true;
    } else out._.push(a);
  }
  return out;
}

// ---------------------------------------------------------------------------
// templates
// ---------------------------------------------------------------------------

interface Template {
  id: string;
  description: string;
  content: string;
}

function loadTemplates(): Template[] {
  return readdirSync(TEMPLATES_DIR)
    .filter((f) => f.endsWith(".ts"))
    .sort()
    .map((f) => {
      const content = readFileSync(join(TEMPLATES_DIR, f), "utf8");
      const m = /^\/\/ @template\s+(\S+)\s+[—-]\s+(.+)$/m.exec(content);
      return {
        id: m?.[1] ?? basename(f, ".ts"),
        description: m?.[2]?.trim() ?? "",
        content: content.replace(/^\/\/ @template.*\n/m, ""),
      };
    });
}

function slugify(name: string): string {
  const map: Record<string, string> = { ç: "c", ğ: "g", ı: "i", ö: "o", ş: "s", ü: "u", Ç: "c", Ğ: "g", İ: "i", Ö: "o", Ş: "s", Ü: "u" };
  return (
    name
      .replace(/[çğıöşüÇĞİÖŞÜ]/g, (ch) => map[ch] ?? ch)
      .toLowerCase()
      .replace(/[^a-z0-9]+/g, "-")
      .replace(/^-+|-+$/g, "") || "shortcut"
  );
}

function titleCase(slug: string): string {
  return slug.split(/[-_ ]+/).filter(Boolean).map((w) => w[0]!.toUpperCase() + w.slice(1)).join(" ");
}

// ---------------------------------------------------------------------------
// commands
// ---------------------------------------------------------------------------

function cmdTemplates() {
  console.log(bold("Şablonlar:\n"));
  for (const t of loadTemplates()) console.log(`  ${cyan(t.id.padEnd(22))} ${t.description}`);
  console.log(dim(`\nKullanım: android-shortcut new "Kısayol adı" --template <şablon>`));
}

function cmdNew(args: Args) {
  const rawName = args._[0];
  if (!rawName) fail('Bir isim verin: android-shortcut new "Pil uyarısı" [--template battery-alert]');
  const templateId = String(args.flags.template ?? "blank");
  const template = loadTemplates().find((t) => t.id === templateId);
  if (!template) fail(`Şablon bulunamadı: ${templateId}. Liste için: android-shortcut templates`);
  const dir = resolve(String(args.flags.dir ?? (existsSync("shortcuts") ? "shortcuts" : ".")));
  const file = join(dir, `${slugify(rawName)}.ts`);
  if (existsSync(file) && !args.flags.force) fail(`${relative(process.cwd(), file)} zaten var (üzerine yazmak için --force)`);
  const displayName = /[A-ZÇĞİÖŞÜ\s]/.test(rawName) ? rawName : titleCase(rawName);
  mkdirSync(dir, { recursive: true });
  writeFileSync(file, template.content.replaceAll("__NAME__", displayName.replaceAll('"', '\\"')));
  console.log(`${green("✓")} ${relative(process.cwd(), file)} oluşturuldu (${template.id})`);
  console.log(dim(`  Derlemek için: npx android-shortcut build ${relative(process.cwd(), file)}`));
}

function cmdInit(args: Args) {
  const dir = resolve(args._[0] ?? ".");
  const name = slugify(basename(dir));
  mkdirSync(join(dir, "shortcuts"), { recursive: true });
  const write = (rel: string, content: string) => {
    const p = join(dir, rel);
    if (existsSync(p)) {
      console.log(dim(`  • ${rel} zaten var, atlandı`));
      return;
    }
    writeFileSync(p, content);
    console.log(`  ${green("+")} ${rel}`);
  };
  console.log(bold(`Kısayol projesi oluşturuluyor: ${relative(process.cwd(), dir) || "."}\n`));
  write(
    "package.json",
    JSON.stringify(
      {
        name,
        private: true,
        type: "module",
        scripts: {
          build: "android-shortcut build shortcuts --out dist",
          check: "android-shortcut check shortcuts && tsc --noEmit",
          new: "android-shortcut new",
        },
        devDependencies: { "android-shortcut": `^${VERSION}`, typescript: "^5.9.0" },
      },
      null,
      2,
    ) + "\n",
  );
  write(
    "tsconfig.json",
    JSON.stringify(
      {
        compilerOptions: {
          target: "ES2022",
          module: "ESNext",
          moduleResolution: "Bundler",
          lib: ["ES2022"],
          types: [],
          strict: true,
          noEmit: true,
          skipLibCheck: true,
        },
        include: ["shortcuts"],
      },
      null,
      2,
    ) + "\n",
  );
  write(".gitignore", "node_modules\ndist\n");
  const hello = loadTemplates().find((t) => t.id === "blank")!;
  write("shortcuts/merhaba.ts", hello.content.replaceAll("__NAME__", "Merhaba"));
  console.log(`\n${green("Hazır!")} Sonraki adımlar:\n`);
  if (dir !== process.cwd()) console.log(`  cd ${relative(process.cwd(), dir)}`);
  console.log("  npm install");
  console.log('  npx android-shortcut new "Pil uyarısı" --template battery-alert');
  console.log("  npm run build");
}

function collectFiles(paths: string[]): string[] {
  const inputs = paths.length ? paths : [existsSync("shortcuts") ? "shortcuts" : "."];
  const files: string[] = [];
  for (const p of inputs) {
    if (!existsSync(p)) fail(`Bulunamadı: ${p}`);
    if (statSync(p).isDirectory()) {
      for (const f of readdirSync(p)) {
        if (f.endsWith(".ts") && !f.endsWith(".d.ts") && !f.endsWith(".test.ts")) files.push(join(p, f));
      }
    } else files.push(p);
  }
  if (!files.length) fail("Derlenecek .ts dosyası bulunamadı");
  return files;
}

function printDiagnostics(file: string, source: string, list: Diagnostic[], kind: "error" | "warning") {
  const lines = source.split(/\r?\n/);
  for (const d of list) {
    const label = kind === "error" ? red("hata") : yellow("uyarı");
    console.log(`${cyan(relative(process.cwd(), file))}:${yellow(String(d.line))}:${yellow(String(d.column))} - ${label}: ${d.message}`);
    const src = lines[d.line - 1];
    if (src !== undefined) {
      const num = String(d.line);
      console.log(dim(`  ${num} | `) + src);
      console.log(dim(`  ${" ".repeat(num.length)} | `) + " ".repeat(Math.max(0, d.column - 1)) + (kind === "error" ? red("^") : yellow("^")));
    }
  }
}

function compileFile(file: string, includeSource: boolean): ShortcutFile | null {
  const source = readFileSync(file, "utf8");
  const result = compile(source, { includeSource });
  printDiagnostics(file, source, result.warnings, "warning");
  if (!result.ok) {
    printDiagnostics(file, source, result.errors, "error");
    return null;
  }
  return result.shortcut;
}

function cmdBuild(args: Args, write: boolean) {
  const files = collectFiles(args._);
  const out = args.flags.out ? resolve(String(args.flags.out)) : null;
  const includeSource = args.flags.source !== false;
  let failed = 0;
  for (const file of files) {
    const sc = compileFile(file, includeSource);
    if (!sc) {
      failed++;
      continue;
    }
    const summary = `${sc.name} ${dim(`(${sc.triggers.map((t) => t.type).join(", ")} · ${countActions(sc)} adım${sc.permissions.length ? ` · izinler: ${sc.permissions.join(", ")}` : ""})`)}`;
    if (!write) {
      console.log(`${green("✓")} ${relative(process.cwd(), file)} → ${summary}`);
      continue;
    }
    const target = join(out ?? dirname(file), `${basename(file, extname(file))}.shortcut.json`);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, JSON.stringify(sc, null, 2) + "\n");
    console.log(`${green("✓")} ${relative(process.cwd(), target)} ← ${summary}`);
    if (args.flags.link) console.log(`  ${dim("link:")} ${makeLink(sc)}`);
  }
  if (failed) {
    console.log(red(`\n${failed} dosya derlenemedi`));
    process.exit(1);
  }
}

function makeLink(sc: ShortcutFile): string {
  const data = deflateRawSync(Buffer.from(JSON.stringify(sc), "utf8"), { level: 9 });
  return LINK_PREFIX + data.toString("base64url");
}

async function cmdLink(args: Args) {
  const file = args._[0];
  if (!file) fail("Kullanım: android-shortcut link <dosya.ts | dosya.shortcut.json> [--qr] [--no-source]");
  let sc: ShortcutFile | null;
  if (file.endsWith(".json")) {
    sc = JSON.parse(readFileSync(file, "utf8"));
    if (args.flags.source === false && sc) delete sc.source;
  } else sc = compileFile(file, args.flags.source !== false);
  if (!sc) process.exit(1);
  const link = makeLink(sc);
  console.log(link);
  if (args.flags.qr) {
    if (link.length > 2900) {
      console.log(yellow("\nBağlantı QR kod için çok uzun. --no-source ile kaynak kodu çıkarmayı deneyin."));
      return;
    }
    const { default: qrcode } = await import("qrcode-terminal");
    qrcode.generate(link, { small: true }, (q: string) => console.log("\n" + q));
    console.log(dim("Telefon kamerasıyla okutun; Android Shortcut uygulaması içe aktarmayı açar."));
  }
}

function cmdApi() {
  const groups = new Map<string, string[]>();
  for (const [name, spec] of Object.entries(FUNCTIONS)) {
    if (!spec.doc) continue;
    const group = name.includes(".") ? name.split(".")[0]! : "genel";
    const perms = spec.permissions?.length ? dim(` [${spec.permissions.join(", ")}]`) : "";
    groups.set(group, [...(groups.get(group) ?? []), `  ${cyan(name.padEnd(28))} ${spec.doc}${perms}`]);
  }
  for (const [g, lines] of groups) console.log(`${bold(g)}\n${lines.join("\n")}\n`);
  console.log(bold("tetikleyiciler (on.*)"));
  console.log("  on.manual() on.time('07:30', { days }) on.interval(15) on.battery({ below }) on.charging('connected')");
  console.log("  on.wifi('connected', { ssid }) on.bluetooth('connected', { device }) on.headphones('plugged')");
  console.log("  on.screen('unlocked') on.boot() on.notification({ app, contains }) on.webhook('isim')");
  console.log("  on.location({ lat, lng, radius? }, 'enter' | 'exit') on.share({ types? }) on.cron('30 8 * * mon-fri')");
}

function cmdRelay(args: Args) {
  const port = Number(args.flags.port ?? process.env.PORT ?? 8080);
  const host = String(args.flags.host ?? "0.0.0.0");
  const token = typeof args.flags.token === "string" ? args.flags.token : process.env.RELAY_TOKEN;
  const server = createRelayServer({ token, log: (l) => console.log(dim(new Date().toISOString().slice(11, 19)) + " " + l) });
  server.listen(port, host, () => {
    console.log(`${green("✓")} Webhook aktarıcısı çalışıyor: http://${host === "0.0.0.0" ? "localhost" : host}:${port}`);
    console.log(dim("  Uygulamada: Ayarlar → Webhook → Aktarıcı sunucusu = bu adres (dışarıdan erişilebilir olmalı)"));
    console.log(dim("  Yayınla:    curl -d '{\"x\":1}' http://SUNUCU:" + port + "/<gizli>-<hook>"));
    if (token) console.log(dim("  Kimlik:     Authorization: Bearer <token> veya ?token=<token> zorunlu"));
  });
}

function countActions(sc: ShortcutFile): number {
  let n = 0;
  const walk = (v: unknown) => {
    if (Array.isArray(v)) v.forEach(walk);
    else if (v && typeof v === "object") {
      if ("k" in v && typeof (v as { k: unknown }).k === "string" && "line" in v) n++;
      Object.values(v).forEach(walk);
    }
  };
  walk(sc.actions);
  if (sc.functions) walk(sc.functions);
  return n;
}

function help() {
  console.log(`${bold("android-shortcut")} ${dim("v" + VERSION)} — TypeScript ile Android kısayolları

${bold("Komutlar")}
  init [klasör]                     Yeni kısayol projesi oluşturur
  new <isim> [-t şablon]            Şablondan kısayol dosyası oluşturur
  templates                         Şablonları listeler
  build [yollar...] [-o klasör]     .ts → .shortcut.json derler (--link, --no-source)
  check [yollar...]                 Yalnızca hataları kontrol eder
  link <dosya> [--qr]               Telefona aktarma bağlantısı / QR kodu üretir
  api                               Kullanılabilir eylemleri listeler
  relay [-p 8080] [--token X]       Webhook aktarıcısı (ntfy uyumlu) başlatır
`);
}

function fail(msg: string): never {
  console.error(red("✗ ") + msg);
  process.exit(1);
}

async function main() {
  const [cmd, ...rest] = process.argv.slice(2);
  const args = parseArgs(rest);
  switch (cmd) {
    case "init":
      return cmdInit(args);
    case "new":
    case "create":
      return cmdNew(args);
    case "templates":
      return cmdTemplates();
    case "build":
      return cmdBuild(args, true);
    case "check":
      return cmdBuild(args, false);
    case "link":
      return cmdLink(args);
    case "api":
      return cmdApi();
    case "relay":
      return cmdRelay(args);
    case "-v":
    case "--version":
      return console.log(VERSION);
    case undefined:
    case "-h":
    case "--help":
    case "help":
      return help();
    default:
      help();
      fail(`Bilinmeyen komut: ${cmd}`);
  }
}

main().catch((e) => fail(e instanceof Error ? e.message : String(e)));
