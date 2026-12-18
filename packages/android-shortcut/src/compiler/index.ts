/**
 * TypeScript → shortcut IR compiler.
 *
 * Pure JavaScript (no Node APIs) so the same bundle runs in the CLI and inside
 * the Android app's embedded JS engine.
 */
import { parse } from "@babel/parser";
import type * as t from "@babel/types";
import {
  IR_FORMAT,
  IR_VERSION,
  type AssignOp,
  type BinaryOp,
  type Expr,
  type FunctionDef,
  type LValue,
  type ShortcutFile,
  type Stmt,
  type TriggerSpec,
} from "../ir.js";
import { AI_TOOLS, FUNCTIONS, METHODS, NAMESPACES, TRIGGER_NAMES, aiToolSchema, type Permission } from "../registry.js";
import { CronError, normalizeCron, parseCron } from "../cron.js";

export interface Diagnostic {
  message: string;
  line: number;
  column: number;
}

export type CompileResult =
  | { ok: true; shortcut: ShortcutFile; warnings: Diagnostic[] }
  | { ok: false; errors: Diagnostic[]; warnings: Diagnostic[] };

export interface CompileOptions {
  /** Embed the TypeScript source in the output (default true). */
  includeSource?: boolean;
}

export const PACKAGE_NAME = "android-shortcut";

/** Names the DSL exports at the top level. Used when a file has no imports (e.g. typed in the app). */
const DSL_EXPORTS = new Set<string>([
  "shortcut", "on",
  ...Object.keys(FUNCTIONS).filter((n) => !n.includes(".")),
  ...NAMESPACES,
]);

/** JS globals that may be used without importing. */
const JS_GLOBALS = new Set(["Math", "JSON", "Number", "String", "Boolean", "parseInt", "parseFloat", "isNaN", "Object", "Array", "Date", "console"]);

const ALIASES: Record<string, string> = {
  "console.log": "log",
  "console.info": "log",
  "console.warn": "log",
  "console.error": "log",
};

const NAMESPACE_IMPORT = "\u0000ns";

class CompileFailure extends Error {
  constructor(message: string, readonly node: t.Node | null | undefined) {
    super(message);
  }
}

type VarKind = "const" | "let" | "param";

export function compile(source: string, options: CompileOptions = {}): CompileResult {
  const c = new Compiler(source);
  return c.run(options);
}

class Compiler {
  private errors: Diagnostic[] = [];
  private warnings: Diagnostic[] = [];
  private imports = new Map<string, string>();
  private scopes: Map<string, VarKind>[] = [];
  private functions = new Map<string, t.FunctionDeclaration>();
  private compiledFunctions: Record<string, FunctionDef> = {};
  private staticConsts = new Map<string, unknown>();
  private permissions = new Set<Permission>();
  private envNames = new Set<string>();
  private aiTools = new Set<string>();
  private tmpCounter = 0;
  private loopDepth = 0;
  private hasImports = false;

  constructor(private readonly source: string) {}

  run(options: CompileOptions): CompileResult {
    let ast: t.File;
    try {
      ast = parse(this.source, {
        sourceType: "module",
        plugins: ["typescript"],
        errorRecovery: false,
      }) as unknown as t.File;
    } catch (e: any) {
      const loc = e?.loc ?? { line: 1, column: 0 };
      return {
        ok: false,
        errors: [{ message: `Sözdizimi hatası: ${String(e?.message ?? e).replace(/\s*\(\d+:\d+\)$/, "")}`, line: loc.line, column: loc.column + 1 }],
        warnings: [],
      };
    }

    let shortcut: ShortcutFile | null = null;
    try {
      shortcut = this.program(ast.program);
    } catch (e) {
      if (e instanceof CompileFailure) this.error(e.message, e.node);
      else throw e;
    }

    if (this.errors.length > 0 || !shortcut) {
      if (this.errors.length === 0) this.error("Kısayol bulunamadı. Dosya `export default shortcut({ ... })` içermeli.", null);
      return { ok: false, errors: this.errors, warnings: this.warnings };
    }
    if (options.includeSource !== false) shortcut.source = this.source;
    return { ok: true, shortcut, warnings: this.warnings };
  }

  // -------------------------------------------------------------------------
  // diagnostics
  // -------------------------------------------------------------------------

  private error(message: string, node: t.Node | null | undefined) {
    const loc = node?.loc?.start;
    this.errors.push({ message, line: loc?.line ?? 1, column: (loc?.column ?? 0) + 1 });
  }

  private warn(message: string, node: t.Node | null | undefined) {
    const loc = node?.loc?.start;
    this.warnings.push({ message, line: loc?.line ?? 1, column: (loc?.column ?? 0) + 1 });
  }

  /** Runs `fn`, turning a CompileFailure into a recorded error so compilation can continue. */
  private attempt<T>(fn: () => T, fallback: T): T {
    try {
      return fn();
    } catch (e) {
      if (e instanceof CompileFailure) {
        this.error(e.message, e.node);
        return fallback;
      }
      throw e;
    }
  }

  // -------------------------------------------------------------------------
  // program / top level
  // -------------------------------------------------------------------------

  private program(program: t.Program): ShortcutFile | null {
    // Pass 1: imports and function names (functions are hoisted).
    for (const node of program.body) {
      if (node.type === "ImportDeclaration") this.importDecl(node);
      const decl = unwrapExport(node);
      if (decl?.type === "FunctionDeclaration" && decl.id) {
        if (this.functions.has(decl.id.name)) this.error(`'${decl.id.name}' iki kez tanımlanmış`, decl);
        this.functions.set(decl.id.name, decl);
      }
    }

    this.scopes.push(new Map()); // global scope
    const globals: Stmt[] = [];
    let config: t.ObjectExpression | null = null;
    let configNode: t.Node | null = null;
    const namedShortcuts = new Map<string, t.ObjectExpression>();

    for (const node of program.body) {
      switch (node.type) {
        case "ImportDeclaration":
        case "TSInterfaceDeclaration":
        case "TSTypeAliasDeclaration":
        case "TSDeclareFunction":
        case "EmptyStatement":
        case "FunctionDeclaration":
          break;
        case "ExportDefaultDeclaration": {
          const d = node.declaration;
          if (d.type === "FunctionDeclaration") break;
          if (d.type === "Identifier" && namedShortcuts.has(d.name)) {
            config = namedShortcuts.get(d.name)!;
          } else {
            config = this.shortcutConfig(d as t.Expression);
          }
          configNode = node;
          break;
        }
        case "ExportNamedDeclaration":
        case "VariableDeclaration": {
          const decl = node.type === "ExportNamedDeclaration" ? node.declaration : node;
          if (!decl || decl.type === "TSInterfaceDeclaration" || decl.type === "TSTypeAliasDeclaration" || decl.type === "FunctionDeclaration") break;
          if (decl.type !== "VariableDeclaration") {
            this.error("Bu dışa aktarma türü desteklenmiyor", decl);
            break;
          }
          for (const d of decl.declarations) {
            if (d.init && isShortcutCall(unwrapTs(d.init), this) && d.id.type === "Identifier") {
              namedShortcuts.set(d.id.name, this.shortcutConfig(d.init));
              continue;
            }
            if (d.id.type === "Identifier" && decl.kind === "const" && d.init) {
              const value = tryStatic(d.init, this.staticConsts);
              if (value !== NOT_STATIC) this.staticConsts.set(d.id.name, value);
            }
          }
          const rest = { ...decl, declarations: decl.declarations.filter((d) => !(d.id.type === "Identifier" && namedShortcuts.has(d.id.name))) };
          if (rest.declarations.length) globals.push(...this.attempt(() => this.varDecl(rest as t.VariableDeclaration), []));
          break;
        }
        case "ExpressionStatement":
          if (isShortcutCall(unwrapTs(node.expression), this)) {
            config = this.shortcutConfig(node.expression);
            configNode = node;
            break;
          }
          this.error("Üst düzeyde yalnızca import, const/let, function ve `export default shortcut(...)` kullanılabilir", node);
          break;
        default:
          this.error(`Üst düzeyde '${node.type}' kullanılamaz; kodu run() içine taşıyın`, node);
      }
    }

    if (!config) {
      if (namedShortcuts.size === 1) config = [...namedShortcuts.values()][0]!;
      else return null;
    }

    // Compile helper functions (after globals so they can reference them).
    for (const [name, fn] of this.functions) {
      this.compiledFunctions[name] = this.attempt(() => this.functionDef(fn), { params: [], body: [] });
    }

    const result = this.attempt(() => this.configObject(config!, globals), null);
    if (result && configNode && Object.keys(this.compiledFunctions).length) {
      result.functions = this.compiledFunctions;
    }
    if (result) {
      result.permissions = [...this.permissions].sort();
      if (this.envNames.size) result.env = [...this.envNames].sort();
      if (this.aiTools.size) result.aiTools = [...this.aiTools].sort();
    }
    return result;
  }

  private importDecl(node: t.ImportDeclaration) {
    if (node.importKind === "type") return;
    if (node.source.value !== PACKAGE_NAME) {
      this.error(`Yalnızca '${PACKAGE_NAME}' paketinden import yapılabilir`, node.source);
      return;
    }
    this.hasImports = true;
    for (const s of node.specifiers) {
      if (s.type === "ImportNamespaceSpecifier") this.imports.set(s.local.name, NAMESPACE_IMPORT);
      else if (s.type === "ImportSpecifier") {
        if (s.importKind === "type") continue;
        const imported = s.imported.type === "Identifier" ? s.imported.name : s.imported.value;
        this.imports.set(s.local.name, imported);
      } else this.imports.set(s.local.name, "default");
    }
  }

  /** `shortcut({...})` or a bare object literal → the object literal. */
  private shortcutConfig(node: t.Expression | t.Node): t.ObjectExpression {
    const n = unwrapTs(node as t.Expression);
    if (n.type === "ObjectExpression") return n;
    if (n.type === "CallExpression" && isShortcutCall(n, this)) {
      const arg = n.arguments[0];
      if (arg && unwrapTs(arg as t.Expression).type === "ObjectExpression") return unwrapTs(arg as t.Expression) as t.ObjectExpression;
      throw new CompileFailure("shortcut() bir nesne almalı: shortcut({ name, triggers, run })", n);
    }
    throw new CompileFailure("Varsayılan dışa aktarım `shortcut({ ... })` olmalı", n);
  }

  private configObject(obj: t.ObjectExpression, globals: Stmt[]): ShortcutFile {
    const out: ShortcutFile = {
      format: IR_FORMAT,
      version: IR_VERSION,
      name: "",
      triggers: [],
      actions: [],
      permissions: [],
    };
    let runNode: t.Node | null = null;
    let triggersNode: t.Node | null = null;

    for (const p of obj.properties) {
      if (p.type === "SpreadElement") throw new CompileFailure("shortcut() içinde ... kullanılamaz", p);
      const key = propKey(p);
      if (key === null) throw new CompileFailure("Hesaplanan anahtar kullanılamaz", p);
      if (key === "run") {
        runNode = p;
        continue;
      }
      if (p.type === "ObjectMethod") throw new CompileFailure(`'${key}' bir metot olamaz`, p);
      const valueNode = p.value as t.Expression;
      if (key === "triggers") {
        triggersNode = valueNode;
        continue;
      }
      const value = tryStatic(valueNode, this.staticConsts);
      if (value === NOT_STATIC) throw new CompileFailure(`'${key}' sabit bir değer olmalı`, valueNode);
      switch (key) {
        case "name":
        case "description":
        case "icon":
        case "color":
          if (typeof value !== "string") throw new CompileFailure(`'${key}' metin olmalı`, valueNode);
          if (key === "color" && !/^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$/.test(value)) throw new CompileFailure("color '#RRGGBB' biçiminde olmalı", valueNode);
          out[key] = value;
          break;
        default:
          this.warn(`Bilinmeyen alan '${key}' yok sayıldı`, p);
      }
    }

    if (!out.name.trim()) throw new CompileFailure("Kısayolun bir 'name' alanı olmalı", obj);
    out.triggers = triggersNode ? this.triggers(triggersNode) : [{ type: "manual" }];
    if (!out.triggers.length) out.triggers = [{ type: "manual" }];
    for (const tr of out.triggers) {
      if (tr.type !== "manual") this.permissions.add("notifications"); // background service notification
      if (tr.type === "bluetooth") this.permissions.add("bluetooth");
      if (tr.type === "wifi" && tr.ssid) this.permissions.add("location");
      if (tr.type === "notification") this.permissions.add("notificationListener");
      if (tr.type === "time" || tr.type === "cron") this.permissions.add("exactAlarm");
      if (tr.type === "webhook") this.permissions.add("batteryOptimization");
      if (tr.type === "location") {
        this.permissions.add("location");
        this.permissions.add("backgroundLocation");
      }
    }

    if (!runNode) throw new CompileFailure("Kısayolun bir 'run' fonksiyonu olmalı", obj);
    const fn = runNode.type === "ObjectMethod" ? runNode : unwrapTs((runNode as t.ObjectProperty).value as t.Expression);
    if (fn.type !== "ObjectMethod" && fn.type !== "ArrowFunctionExpression" && fn.type !== "FunctionExpression") {
      throw new CompileFailure("'run' bir fonksiyon olmalı", runNode);
    }
    if (fn.params.length > 1) throw new CompileFailure("run() en fazla bir parametre (olay) alır", fn);

    this.scopes.push(new Map());
    const param = fn.params[0];
    if (param) {
      const p = param.type === "AssignmentPattern" ? param.left : param;
      if (p.type !== "Identifier") throw new CompileFailure("run() parametresi basit bir isim olmalı: run(event)", param);
      out.eventVar = p.name;
      this.declare(p.name, "param", p);
    }
    let body: Stmt[];
    if (fn.body.type === "BlockStatement") body = this.statements(fn.body.body);
    else body = [{ k: "expr", expr: this.expr(fn.body), line: line(fn.body) }];
    this.scopes.pop();

    out.actions = [...globals, { k: "block", body }];
    return out;
  }

  private triggers(node: t.Node): TriggerSpec[] {
    const n = unwrapTs(node as t.Expression);
    if (n.type !== "ArrayExpression") throw new CompileFailure("triggers bir dizi olmalı: [on.manual(), on.time('08:00')]", n);
    const result: TriggerSpec[] = [];
    for (const el of n.elements) {
      if (!el || el.type === "SpreadElement") throw new CompileFailure("Geçersiz tetikleyici", el ?? n);
      const tr = this.attempt(() => this.trigger(el), null);
      if (tr) result.push(tr);
    }
    return result;
  }

  private trigger(node: t.Expression): TriggerSpec {
    const n = unwrapTs(node);
    if (n.type !== "CallExpression") throw new CompileFailure("Tetikleyici on.xxx(...) çağrısı olmalı", n);
    const path = this.apiPath(n.callee as t.Expression);
    const name = path?.startsWith("on.") ? path.slice(3) : null;
    if (!name || !(TRIGGER_NAMES as readonly string[]).includes(name)) {
      throw new CompileFailure(`Bilinmeyen tetikleyici. Kullanılabilenler: ${TRIGGER_NAMES.map((x) => "on." + x).join(", ")}`, n);
    }
    const args = n.arguments.map((a) => {
      const v = tryStatic(a as t.Expression, this.staticConsts);
      if (v === NOT_STATIC) throw new CompileFailure("Tetikleyici argümanları sabit değer olmalı", a);
      return v as any;
    });
    const opt = (i: number) => (args[i] ?? {}) as Record<string, any>;
    const oneOf = (v: unknown, allowed: string[], what: string) => {
      if (typeof v !== "string" || !allowed.includes(v)) throw new CompileFailure(`${what} şunlardan biri olmalı: ${allowed.join(", ")}`, n);
      return v;
    };
    switch (name) {
      case "manual":
        return { type: "manual" };
      case "boot":
        return { type: "boot" };
      case "time": {
        const at = args[0];
        if (typeof at !== "string" || !/^([01]?\d|2[0-3]):[0-5]\d$/.test(at)) throw new CompileFailure("on.time('HH:mm') biçiminde saat bekler, ör. on.time('07:30')", n);
        const days = opt(1).days as unknown;
        const [h, m] = at.split(":");
        const spec: TriggerSpec = { type: "time", at: `${h!.padStart(2, "0")}:${m}` };
        if (days !== undefined) {
          const valid = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"];
          if (!Array.isArray(days) || days.length === 0 || days.some((d) => !valid.includes(d))) {
            throw new CompileFailure(`days şu değerlerden oluşan bir dizi olmalı: ${valid.join(", ")}`, n);
          }
          spec.days = days;
        }
        return spec;
      }
      case "interval": {
        let minutes = args[0];
        if (typeof minutes !== "number" || !(minutes > 0)) throw new CompileFailure("on.interval(dakika) pozitif bir sayı bekler", n);
        if (minutes < 15) {
          this.warn("Android arka plan işleri en az 15 dakikada bir çalışabilir; 15'e yükseltildi", n);
          minutes = 15;
        }
        return { type: "interval", minutes: Math.round(minutes) };
      }
      case "battery": {
        const { below, above } = opt(0);
        if (below === undefined && above === undefined) throw new CompileFailure("on.battery({ below }) veya ({ above }) gerekli", n);
        for (const v of [below, above]) {
          if (v !== undefined && (typeof v !== "number" || v < 1 || v > 100)) throw new CompileFailure("Pil eşiği 1-100 arasında olmalı", n);
        }
        return { type: "battery", ...(below !== undefined && { below }), ...(above !== undefined && { above }) };
      }
      case "charging":
        return { type: "charging", event: oneOf(args[0], ["connected", "disconnected"], "on.charging olayı") as any };
      case "wifi": {
        const event = oneOf(args[0], ["connected", "disconnected"], "on.wifi olayı") as "connected" | "disconnected";
        const { ssid } = opt(1);
        return { type: "wifi", event, ...(typeof ssid === "string" && { ssid }) };
      }
      case "bluetooth": {
        const event = oneOf(args[0], ["connected", "disconnected"], "on.bluetooth olayı") as "connected" | "disconnected";
        const { device } = opt(1);
        return { type: "bluetooth", event, ...(typeof device === "string" && { device }) };
      }
      case "headphones":
        return { type: "headphones", event: oneOf(args[0], ["plugged", "unplugged"], "on.headphones olayı") as any };
      case "screen":
        return { type: "screen", event: oneOf(args[0], ["on", "off", "unlocked"], "on.screen olayı") as any };
      case "notification": {
        const { app, contains } = opt(0);
        return { type: "notification", ...(typeof app === "string" && { app }), ...(typeof contains === "string" && { contains }) };
      }
      case "location": {
        const area = opt(0);
        const { lat, lng, name: areaName } = area;
        const radius = area.radius ?? 150;
        if (typeof lat !== "number" || lat < -90 || lat > 90 || typeof lng !== "number" || lng < -180 || lng > 180) {
          throw new CompileFailure("on.location({ lat, lng, radius? }, 'enter' | 'exit') bekler, ör. on.location({ lat: 41.0082, lng: 28.9784 })", n);
        }
        if (typeof radius !== "number" || radius < 100 || radius > 10000) throw new CompileFailure("radius 100-10000 metre arasında olmalı", n);
        const event = args[1] === undefined ? "enter" : (oneOf(args[1], ["enter", "exit"], "on.location olayı") as "enter" | "exit");
        return { type: "location", lat, lng, radius: Math.round(radius), event, ...(typeof areaName === "string" && { name: areaName }) };
      }
      case "share": {
        const { types } = opt(0);
        if (types === undefined) return { type: "share" };
        const valid = ["text", "url", "image", "file"];
        if (!Array.isArray(types) || types.length === 0 || types.some((x) => !valid.includes(x))) {
          throw new CompileFailure(`types şu değerlerden oluşan bir dizi olmalı: ${valid.join(", ")}`, n);
        }
        return { type: "share", types };
      }
      case "cron": {
        const expr = args[0];
        if (typeof expr !== "string") throw new CompileFailure("on.cron('dakika saat gün ay haftanın-günü') bekler, ör. on.cron('*/15 9-18 * * mon-fri')", n);
        try {
          parseCron(expr);
        } catch (e) {
          if (e instanceof CronError) throw new CompileFailure(e.message, n);
          throw e;
        }
        return { type: "cron", expr: normalizeCron(expr) };
      }
      case "webhook": {
        const hook = args[0];
        if (typeof hook !== "string" || !/^[a-z0-9][a-z0-9_-]{0,39}$/.test(hook)) {
          throw new CompileFailure("on.webhook('isim') bekler: küçük harf, rakam, - ve _ (en fazla 40 karakter), ör. on.webhook('kapi-zili')", n);
        }
        return { type: "webhook", hook };
      }
    }
    throw new CompileFailure("Bilinmeyen tetikleyici", n);
  }

  /**
   * Compiles the options of ai.run/ai.ask. Built-in tools named by string
   * (`tools: ["notify"]`) are checked and replaced by their description and
   * JSON schema, so the app can offer them to the model.
   */
  private aiOptions(node: t.Expression): Expr {
    const n = unwrapTs(node);
    if (n.type !== "ObjectExpression") return this.expr(n);
    const props: [string, Expr][] = [];
    for (const p of n.properties) {
      const key = propKey(p);
      if (key !== "tools" || p.type !== "ObjectProperty") {
        props.push(...(this.expr({ ...n, properties: [p] } as t.ObjectExpression) as { props: [string, Expr][] }).props);
        continue;
      }
      const list = unwrapTs(p.value as t.Expression);
      if (list.type !== "ArrayExpression") {
        throw new CompileFailure("tools doğrudan bir dizi olmalı: tools: ['notify', 'device.batteryLevel', özelAraç]", list);
      }
      const items: Expr[] = [];
      for (const el of list.elements) {
        if (!el || el.type === "SpreadElement") throw new CompileFailure("tools içinde ... desteklenmiyor", el ?? list);
        const v = unwrapTs(el as t.Expression);
        if (v.type === "StringLiteral") {
          const spec = AI_TOOLS[v.value];
          if (!spec) {
            throw new CompileFailure(`'${v.value}' yapay zekâ aracı olarak kullanılamaz${suggest(v.value, Object.keys(AI_TOOLS))}. Kullanılabilenler: ${Object.keys(AI_TOOLS).join(", ")}`, v);
          }
          FUNCTIONS[v.value]?.permissions?.forEach((x) => this.permissions.add(x));
          this.aiTools.add(v.value);
          items.push({
            k: "obj",
            props: [
              ["builtin", { k: "lit", v: v.value }],
              ["description", { k: "lit", v: spec.description }],
              ["parameters", { k: "lit", v: JSON.stringify(aiToolSchema(v.value)) }],
              ["order", { k: "arr", items: spec.params.map((x) => ({ k: "lit", v: x.name }) as Expr) }],
            ],
          });
        } else {
          items.push(this.expr(v));
        }
      }
      props.push(["tools", { k: "arr", items }]);
    }
    return { k: "obj", props };
  }

  private functionDef(fn: t.FunctionDeclaration): FunctionDef {
    return this.closure(fn);
  }

  /**
   * Compiles a function (declaration, expression or arrow) to params + body. Default values
   * become `p ??= default`, destructured parameters a temporary plus `let`s.
   */
  private closure(fn: t.FunctionDeclaration | t.FunctionExpression | t.ArrowFunctionExpression): FunctionDef {
    if (fn.generator) throw new CompileFailure("Generator fonksiyonlar desteklenmiyor", fn);
    const params: string[] = [];
    const prologue: Stmt[] = [];
    this.scopes.push(new Map());
    const savedLoop = this.loopDepth;
    this.loopDepth = 0;
    try {
      for (const p of fn.params) {
        if (p.type === "RestElement") throw new CompileFailure("...rest parametreleri desteklenmiyor", p);
        const target = p.type === "AssignmentPattern" ? p.left : p;
        let name: string;
        if (target.type === "Identifier") {
          name = target.name;
          this.declare(name, "param", target);
        } else {
          name = this.tmp();
          this.declare(name, "param", target);
        }
        params.push(name);
        if (p.type === "AssignmentPattern") {
          prologue.push({ k: "set", target: { k: "var", name }, op: "??=", value: this.expr(p.right), line: line(p) });
        }
        if (target.type !== "Identifier") prologue.push(...this.destructure(target, { k: "var", name }, "let"));
      }
      const body: Stmt[] =
        fn.body.type === "BlockStatement"
          ? this.statements(fn.body.body)
          : [{ k: "return", value: this.expr(fn.body), line: line(fn.body) }];
      return { params, body: [...prologue, ...body] };
    } finally {
      this.loopDepth = savedLoop;
      this.scopes.pop();
    }
  }

  // -------------------------------------------------------------------------
  // scopes
  // -------------------------------------------------------------------------

  private declare(name: string, kind: VarKind, node: t.Node) {
    const scope = this.scopes[this.scopes.length - 1]!;
    if (scope.has(name)) throw new CompileFailure(`'${name}' bu blokta zaten tanımlı`, node);
    scope.set(name, kind);
  }

  private lookup(name: string): VarKind | undefined {
    for (let i = this.scopes.length - 1; i >= 0; i--) {
      const k = this.scopes[i]!.get(name);
      if (k) return k;
    }
    return undefined;
  }

  private withScope<T>(fn: () => T): T {
    this.scopes.push(new Map());
    try {
      return fn();
    } finally {
      this.scopes.pop();
    }
  }

  private tmp(): string {
    return `$t${this.tmpCounter++}`;
  }

  // -------------------------------------------------------------------------
  // statements
  // -------------------------------------------------------------------------

  private statements(nodes: t.Statement[]): Stmt[] {
    const out: Stmt[] = [];
    // Nested function declarations are hoisted: declared first, so they can call each other.
    const hoisted = nodes.filter((n): n is t.FunctionDeclaration => n.type === "FunctionDeclaration" && !!n.id);
    for (const fn of hoisted) this.attempt(() => this.declare(fn.id!.name, "const", fn.id!), undefined);
    for (const fn of hoisted) {
      out.push(...this.attempt((): Stmt[] => {
        const { params, body } = this.closure(fn);
        return [{ k: "let", name: fn.id!.name, value: { k: "fn", params, body, name: fn.id!.name }, line: line(fn) }];
      }, []));
    }
    for (const n of nodes) {
      if (n.type === "FunctionDeclaration" && n.id) continue;
      out.push(...this.attempt(() => this.statement(n), []));
    }
    return out;
  }

  private block(node: t.Statement): Stmt[] {
    return this.withScope(() => (node.type === "BlockStatement" ? this.statements(node.body) : this.statement(node)));
  }

  private statement(node: t.Statement): Stmt[] {
    const ln = line(node);
    switch (node.type) {
      case "EmptyStatement":
      case "TSInterfaceDeclaration":
      case "TSTypeAliasDeclaration":
        return [];
      case "VariableDeclaration":
        return this.varDecl(node);
      case "ExpressionStatement":
        return this.exprStatement(node.expression, ln);
      case "BlockStatement":
        return [{ k: "block", body: this.block(node), line: ln }];
      case "IfStatement": {
        const s: Stmt = { k: "if", cond: this.expr(node.test), then: this.block(node.consequent), line: ln };
        if (node.alternate) s.else = this.block(node.alternate);
        return [s];
      }
      case "WhileStatement":
        return [{ k: "while", cond: this.expr(node.test), body: this.loopBody(node.body), line: ln }];
      case "DoWhileStatement":
        return [{ k: "while", cond: this.expr(node.test), body: this.loopBody(node.body), doWhile: true, line: ln }];
      case "ForStatement":
        return [this.withScope((): Stmt => {
          const init: Stmt[] = !node.init ? [] : node.init.type === "VariableDeclaration" ? this.varDecl(node.init) : this.exprStatement(node.init, ln);
          const cond = node.test ? this.expr(node.test) : null;
          const update = node.update ? this.exprStatement(node.update, ln) : [];
          return { k: "for", init, cond, update, body: this.loopBody(node.body), line: ln };
        })];
      case "ForOfStatement": {
        if (node.await) throw new CompileFailure("for await desteklenmiyor", node);
        const iter = this.expr(node.right);
        return [this.withScope((): Stmt => {
          const left = node.left;
          if (left.type !== "VariableDeclaration" || left.declarations.length !== 1) {
            throw new CompileFailure("for (const x of liste) biçimini kullanın", left);
          }
          const id = left.declarations[0]!.id;
          if (id.type === "Identifier") {
            this.declare(id.name, left.kind === "const" ? "const" : "let", id);
            return { k: "forOf", name: id.name, iter, body: this.loopBody(node.body), line: ln };
          }
          const tmp = this.tmp();
          const destructure = this.destructure(id, { k: "var", name: tmp }, left.kind === "const" ? "const" : "let");
          const body = this.loopBody(node.body);
          return { k: "forOf", name: tmp, iter, body: [...destructure, ...body], line: ln };
        })];
      }
      case "ForInStatement":
        throw new CompileFailure("for...in yerine for (const k of Object.keys(nesne)) kullanın", node);
      case "BreakStatement":
        if (node.label) throw new CompileFailure("Etiketli break desteklenmiyor", node);
        if (this.loopDepth === 0) throw new CompileFailure("break yalnızca döngü içinde kullanılabilir", node);
        return [{ k: "break", line: ln }];
      case "ContinueStatement":
        if (node.label) throw new CompileFailure("Etiketli continue desteklenmiyor", node);
        if (this.loopDepth === 0) throw new CompileFailure("continue yalnızca döngü içinde kullanılabilir", node);
        return [{ k: "continue", line: ln }];
      case "ReturnStatement":
        return [node.argument ? { k: "return", value: this.expr(node.argument), line: ln } : { k: "return", line: ln }];
      case "ThrowStatement":
        return [{ k: "throw", value: this.expr(node.argument), line: ln }];
      case "TryStatement": {
        const s: Stmt = { k: "try", body: this.block(node.block), handler: [], line: ln };
        if (node.handler) {
          s.handler = this.withScope(() => {
            const p = node.handler!.param;
            if (p) {
              if (p.type !== "Identifier") throw new CompileFailure("catch (e) biçimini kullanın", p);
              s.catchVar = p.name;
              this.declare(p.name, "let", p);
            }
            return this.statements(node.handler!.body.body);
          });
        }
        if (node.finalizer) s.finally = this.block(node.finalizer);
        return [s];
      }
      case "SwitchStatement":
        return this.switchStatement(node);
      case "FunctionDeclaration":
        throw new CompileFailure("Fonksiyon tanımı burada kullanılamaz; bir blok { } içine alın", node);
      case "LabeledStatement":
        throw new CompileFailure("Etiketler desteklenmiyor", node);
      default:
        throw new CompileFailure(`'${node.type}' desteklenmiyor`, node);
    }
  }

  private loopBody(node: t.Statement): Stmt[] {
    this.loopDepth++;
    try {
      return this.block(node);
    } finally {
      this.loopDepth--;
    }
  }

  private switchStatement(node: t.SwitchStatement): Stmt[] {
    const ln = line(node);
    const tmp = this.tmp();
    const out: Stmt[] = [{ k: "let", name: tmp, value: this.expr(node.discriminant), line: ln }];
    // Group consecutive empty cases: case 1: case 2: body
    type Group = { tests: (Expr | null)[]; body: t.Statement[]; node: t.Node };
    const groups: Group[] = [];
    let pending: (Expr | null)[] = [];
    node.cases.forEach((c, i) => {
      pending.push(c.test ? this.expr(c.test) : null);
      if (c.consequent.length === 0 && i < node.cases.length - 1) return;
      groups.push({ tests: pending, body: c.consequent, node: c });
      pending = [];
    });

    const compiled = groups.map((g, i) => {
      let body = g.body.length === 1 && g.body[0]!.type === "BlockStatement" ? (g.body[0] as t.BlockStatement).body : g.body;
      const last = body[body.length - 1];
      if (last?.type === "BreakStatement" && !last.label) body = body.slice(0, -1);
      else if (i < groups.length - 1 && !(last && ["ReturnStatement", "ThrowStatement", "ContinueStatement"].includes(last.type))) {
        throw new CompileFailure("switch durumları break, return veya throw ile bitmeli (fallthrough desteklenmiyor)", g.node);
      }
      if (containsSwitchBreak(body)) throw new CompileFailure("switch içinde yalnızca durumun sonunda break kullanılabilir", g.node);
      const stmts = this.withScope(() => this.statements(body));
      return { tests: g.tests, stmts };
    });

    // `default` (wherever it appears) becomes the final else branch.
    let chain: Stmt[] | undefined = compiled.find((g) => g.tests.includes(null))?.stmts;
    const cases = compiled.filter((g) => !g.tests.includes(null));
    for (let i = cases.length - 1; i >= 0; i--) {
      const g = cases[i]!;
      const cond = g.tests
        .map((tst): Expr => ({ k: "bin", op: "==", l: { k: "var", name: tmp }, r: tst! }))
        .reduce((a, b): Expr => ({ k: "logic", op: "||", l: a, r: b }));
      const s: Stmt = { k: "if", cond, then: g.stmts, line: ln };
      if (chain) s.else = chain;
      chain = [s];
    }
    if (chain) out.push({ k: "block", body: chain, line: ln });
    return out;
  }

  private varDecl(node: t.VariableDeclaration): Stmt[] {
    if (node.kind === "using" || node.kind === "await using") throw new CompileFailure("using desteklenmiyor", node);
    const kind: VarKind = node.kind === "const" ? "const" : "let";
    const out: Stmt[] = [];
    for (const d of node.declarations) {
      const value = d.init ? this.expr(d.init) : null;
      if (d.id.type === "Identifier") {
        if (kind === "const" && !d.init) throw new CompileFailure("const bir başlangıç değeri almalı", d);
        this.declare(d.id.name, kind, d.id);
        out.push({ k: "let", name: d.id.name, value, line: line(d) });
      } else {
        if (!value) throw new CompileFailure("Parçalama (destructuring) bir değer gerektirir", d);
        const tmp = this.tmp();
        out.push({ k: "let", name: tmp, value, line: line(d) });
        out.push(...this.destructure(d.id, { k: "var", name: tmp }, kind));
      }
    }
    return out;
  }

  private destructure(pattern: t.LVal | t.Node, source: Expr, kind: VarKind): Stmt[] {
    const out: Stmt[] = [];
    const bind = (target: t.Node, value: Expr) => {
      if (target.type === "Identifier") {
        this.declare(target.name, kind, target);
        out.push({ k: "let", name: target.name, value, line: line(target) });
      } else if (target.type === "AssignmentPattern") {
        bind(target.left, { k: "logic", op: "??", l: value, r: this.expr(target.right) });
      } else if (target.type === "ObjectPattern" || target.type === "ArrayPattern") {
        const tmp = this.tmp();
        out.push({ k: "let", name: tmp, value, line: line(target) });
        out.push(...this.destructure(target, { k: "var", name: tmp }, kind));
      } else throw new CompileFailure("Bu parçalama biçimi desteklenmiyor", target);
    };
    if (pattern.type === "ObjectPattern") {
      for (const p of pattern.properties) {
        if (p.type === "RestElement") throw new CompileFailure("...rest desteklenmiyor", p);
        const key = propKey(p);
        if (key === null) throw new CompileFailure("Hesaplanan anahtar desteklenmiyor", p);
        bind(p.value, { k: "get", obj: source, prop: { k: "lit", v: key } });
      }
    } else if (pattern.type === "ArrayPattern") {
      pattern.elements.forEach((el, i) => {
        if (!el) return;
        if (el.type === "RestElement") throw new CompileFailure("...rest desteklenmiyor", el);
        bind(el, { k: "get", obj: source, prop: { k: "lit", v: i } });
      });
    } else throw new CompileFailure("Bu parçalama biçimi desteklenmiyor", pattern);
    return out;
  }

  private exprStatement(e: t.Expression, ln: number): Stmt[] {
    const n = unwrapTs(e);
    if (n.type === "AssignmentExpression") {
      const op = n.operator as AssignOp;
      if (!["=", "+=", "-=", "*=", "/=", "%=", "??="].includes(op)) throw new CompileFailure(`'${n.operator}' operatörü desteklenmiyor`, n);
      if (n.left.type === "ObjectPattern" || n.left.type === "ArrayPattern") throw new CompileFailure("Atamada parçalama desteklenmiyor", n.left);
      return [{ k: "set", target: this.lvalue(n.left), op, value: this.expr(n.right), line: ln }];
    }
    if (n.type === "UpdateExpression") {
      return [{ k: "set", target: this.lvalue(n.argument), op: n.operator === "++" ? "+=" : "-=", value: { k: "lit", v: 1 }, line: ln }];
    }
    if (n.type === "SequenceExpression") return n.expressions.flatMap((x) => this.exprStatement(x, ln));
    return [{ k: "expr", expr: this.expr(n), line: ln }];
  }

  private lvalue(node: t.Node): LValue {
    const n = unwrapTs(node as t.Expression);
    if (n.type === "Identifier") {
      const kind = this.lookup(n.name);
      if (!kind) throw new CompileFailure(`'${n.name}' tanımlı değil`, n);
      if (kind === "const") throw new CompileFailure(`'${n.name}' const olarak tanımlandı, değiştirilemez`, n);
      return { k: "var", name: n.name };
    }
    if (n.type === "MemberExpression") {
      return { k: "get", obj: this.expr(n.object as t.Expression), prop: this.memberProp(n) };
    }
    throw new CompileFailure("Geçersiz atama hedefi", n);
  }

  // -------------------------------------------------------------------------
  // expressions
  // -------------------------------------------------------------------------

  /**
   * Resolves an identifier or member chain to a DSL API path such as
   * "notify", "device.batteryLevel", "on.time" or "Math.round".
   * Returns null if it refers to a user variable (or nothing known).
   */
  apiPath(node: t.Expression | t.Node): string | null {
    const n = unwrapTs(node as t.Expression);
    if (n.type === "Identifier") {
      if (this.lookup(n.name) || this.functions.has(n.name)) return null;
      const imported = this.imports.get(n.name);
      if (imported !== undefined) return imported;
      if (JS_GLOBALS.has(n.name)) return n.name;
      if (!this.hasImports && DSL_EXPORTS.has(n.name)) return n.name;
      return null;
    }
    if ((n.type === "MemberExpression" || n.type === "OptionalMemberExpression") && !n.computed && n.property.type === "Identifier") {
      const base = this.apiPath(n.object);
      if (base === null) return null;
      if (base === NAMESPACE_IMPORT) return n.property.name;
      return `${base}.${n.property.name}`;
    }
    return null;
  }

  private memberProp(n: t.MemberExpression | t.OptionalMemberExpression): Expr {
    if (!n.computed) {
      if (n.property.type !== "Identifier") throw new CompileFailure("#private alanlar desteklenmiyor", n.property);
      return { k: "lit", v: n.property.name };
    }
    return this.expr(n.property as t.Expression);
  }

  expr(node: t.Expression | t.Node): Expr {
    const n = unwrapTs(node as t.Expression);
    switch (n.type) {
      case "StringLiteral":
        return { k: "lit", v: n.value };
      case "NumericLiteral":
        return { k: "lit", v: n.value };
      case "BooleanLiteral":
        return { k: "lit", v: n.value };
      case "NullLiteral":
        return { k: "lit", v: null };
      case "BigIntLiteral":
        throw new CompileFailure("BigInt desteklenmiyor", n);
      case "RegExpLiteral":
        throw new CompileFailure("Düzenli ifadeler (RegExp) desteklenmiyor; includes/startsWith/split kullanın", n);
      case "Identifier": {
        if (n.name === "undefined") return { k: "lit", v: null };
        if (n.name === "NaN" || n.name === "Infinity") return { k: "call", fn: "Number", args: [{ k: "lit", v: n.name }] };
        if (this.lookup(n.name)) return { k: "var", name: n.name };
        if (this.functions.has(n.name)) return { k: "var", name: n.name };
        const api = this.apiPath(n);
        if (api) throw new CompileFailure(`'${n.name}' bir değer değil; çağırın: ${n.name}(...)`, n);
        throw new CompileFailure(`'${n.name}' tanımlı değil`, n);
      }
      case "TemplateLiteral": {
        const parts: (string | Expr)[] = [];
        n.quasis.forEach((q, i) => {
          const s = q.value.cooked ?? q.value.raw;
          if (s) parts.push(s);
          const e = n.expressions[i];
          if (e) parts.push(this.expr(e));
        });
        return { k: "tpl", parts };
      }
      case "TaggedTemplateExpression":
        throw new CompileFailure("Etiketli şablon metinleri desteklenmiyor", n);
      case "ArrayExpression":
        return {
          k: "arr",
          items: n.elements.map((el) => {
            if (!el) return { k: "lit", v: null };
            if (el.type === "SpreadElement") throw new CompileFailure("Dizi içinde ... desteklenmiyor; concat kullanın", el);
            return this.expr(el);
          }),
        };
      case "ObjectExpression":
        return {
          k: "obj",
          props: n.properties.map((p): [string, Expr] => {
            if (p.type === "SpreadElement") throw new CompileFailure("Nesne içinde ... desteklenmiyor", p);
            if (p.type === "ObjectMethod") throw new CompileFailure("Nesne metotları desteklenmiyor", p);
            const key = propKey(p);
            if (key === null) throw new CompileFailure("Hesaplanan anahtar desteklenmiyor", p);
            return [key, this.expr(p.value as t.Expression)];
          }),
        };
      case "BinaryExpression": {
        if (n.left.type === "PrivateName") throw new CompileFailure("Desteklenmiyor", n);
        const map: Record<string, BinaryOp> = {
          "+": "+", "-": "-", "*": "*", "/": "/", "%": "%", "**": "**",
          "==": "==", "===": "==", "!=": "!=", "!==": "!=",
          "<": "<", "<=": "<=", ">": ">", ">=": ">=",
        };
        const op = map[n.operator];
        if (!op) throw new CompileFailure(`'${n.operator}' operatörü desteklenmiyor`, n);
        if (n.operator === "==" || n.operator === "!=") this.warn(`'${n.operator}' katı karşılaştırma (${n.operator}=) olarak değerlendirilir`, n);
        return { k: "bin", op, l: this.expr(n.left), r: this.expr(n.right) };
      }
      case "LogicalExpression":
        return { k: "logic", op: n.operator, l: this.expr(n.left), r: this.expr(n.right) };
      case "UnaryExpression": {
        if (!["!", "-", "+", "typeof"].includes(n.operator)) throw new CompileFailure(`'${n.operator}' operatörü desteklenmiyor`, n);
        return { k: "un", op: n.operator as "!" | "-" | "+" | "typeof", e: this.expr(n.argument) };
      }
      case "ConditionalExpression":
        return { k: "cond", c: this.expr(n.test), t: this.expr(n.consequent), f: this.expr(n.alternate) };
      case "AwaitExpression":
        return this.expr(n.argument);
      case "MemberExpression":
      case "OptionalMemberExpression": {
        const api = this.apiPath(n);
        if (api) {
          if (api === "Math.PI") return { k: "lit", v: Math.PI };
          if (api === "Math.E") return { k: "lit", v: Math.E };
          throw new CompileFailure(`'${api}' bir değer değil; çağırın: ${api}(...)`, n);
        }
        const e: Expr = { k: "get", obj: this.expr(n.object), prop: this.memberProp(n) };
        if (n.optional) e.optional = true;
        return e;
      }
      case "CallExpression":
      case "OptionalCallExpression":
        return this.call(n);
      case "NewExpression":
        throw new CompileFailure("new desteklenmiyor (tarih için date.now() / date.format() kullanın)", n);
      case "ArrowFunctionExpression":
      case "FunctionExpression": {
        const { params, body } = this.closure(n);
        const e: Expr = { k: "fn", params, body };
        if (n.type === "FunctionExpression" && n.id) e.name = n.id.name;
        return e;
      }
      case "AssignmentExpression":
      case "UpdateExpression":
        throw new CompileFailure("Atama yalnızca ayrı bir satırda yapılabilir", n);
      case "SequenceExpression":
        throw new CompileFailure("Virgül operatörü desteklenmiyor", n);
      case "ThisExpression":
        throw new CompileFailure("this desteklenmiyor", n);
      default:
        throw new CompileFailure(`'${n.type}' ifadesi desteklenmiyor`, n);
    }
  }

  private call(n: t.CallExpression | t.OptionalCallExpression): Expr {
    const callee = unwrapTs(n.callee as t.Expression);
    let argsCache: Expr[] | null = null;
    const argList = (): Expr[] =>
      (argsCache ??= n.arguments.map((a) => {
        if (a.type === "SpreadElement") throw new CompileFailure("Argümanlarda ... desteklenmiyor", a);
        if (a.type === "ArgumentPlaceholder") throw new CompileFailure("Desteklenmiyor", a);
        return this.expr(a);
      }));

    // user helper function
    if (callee.type === "Identifier" && !this.lookup(callee.name) && this.functions.has(callee.name)) {
      const fn = this.functions.get(callee.name)!;
      if (argList().length > fn.params.length) throw new CompileFailure(`'${callee.name}' en fazla ${fn.params.length} argüman alır`, n);
      return { k: "invoke", name: callee.name, args: argList() };
    }

    // a function value: local variable/parameter, IIFE, f()(), obj[key]()
    if (callee.type === "Identifier" && this.lookup(callee.name)) {
      return { k: "apply", fn: { k: "var", name: callee.name }, args: argList() };
    }
    if (
      callee.type === "ArrowFunctionExpression" || callee.type === "FunctionExpression" ||
      callee.type === "CallExpression" || callee.type === "OptionalCallExpression" ||
      ((callee.type === "MemberExpression" || callee.type === "OptionalMemberExpression") && callee.computed)
    ) {
      return { k: "apply", fn: this.expr(callee), args: argList() };
    }

    // built-in API
    let api = this.apiPath(callee);
    if (api) {
      api = ALIASES[api] ?? api;
      if (api === "shortcut") throw new CompileFailure("shortcut() yalnızca dosyanın varsayılan dışa aktarımı olabilir", n);
      if (api.startsWith("on.")) throw new CompileFailure("Tetikleyiciler yalnızca 'triggers' dizisinde kullanılabilir", n);
      const spec = FUNCTIONS[api];
      if (!spec) throw new CompileFailure(`'${api}' desteklenmiyor${suggest(api)}`, callee);
      const [min, max] = spec.args;
      if (argList().length < min || argList().length > max) {
        throw new CompileFailure(`'${api}' ${min === max ? min : `${min}-${max}`} argüman alır, ${argList().length} verildi`, n);
      }
      spec.permissions?.forEach((p) => this.permissions.add(p));
      if (api === "env.get") {
        const name = tryStatic(n.arguments[0] as t.Expression, this.staticConsts);
        if (typeof name !== "string" || !/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) {
          throw new CompileFailure("env.get sabit bir değişken adı bekler (harf, rakam, _), ör. env.get('API_URL')", n.arguments[0] ?? n);
        }
        this.envNames.add(name);
        return { k: "call", fn: api, args: [{ k: "lit", v: name }] };
      }
      if (api === "ai.tool") return argList()[0]!;
      if (api === "ai.run" || api === "ai.ask") {
        const optIndex = api === "ai.run" ? 0 : 1;
        const args = n.arguments.map((a, i) => (i === optIndex ? this.aiOptions(a as t.Expression) : this.expr(a as t.Expression)));
        return { k: "call", fn: api, args };
      }
      return { k: "call", fn: api, args: argList() };
    }

    // method on a value
    if (callee.type === "MemberExpression" || callee.type === "OptionalMemberExpression") {
      if (callee.computed || callee.property.type !== "Identifier") throw new CompileFailure("Hesaplanan metot çağrıları desteklenmiyor", callee);
      const name = callee.property.name;
      if (!METHODS.has(name)) {
        throw new CompileFailure(`'.${name}()' metodu desteklenmiyor${suggest(name, [...METHODS])}`, callee.property);
      }
      const e: Expr = { k: "method", obj: this.expr(callee.object), name, args: argList() };
      if (callee.optional || n.optional) e.optional = true;
      return e;
    }

    if (callee.type === "Identifier") throw new CompileFailure(`'${callee.name}' tanımlı değil`, callee);
    throw new CompileFailure("Bu çağrı biçimi desteklenmiyor", n);
  }
}

// ---------------------------------------------------------------------------
// helpers
// ---------------------------------------------------------------------------

function line(n: t.Node | null | undefined): number {
  return n?.loc?.start.line ?? 0;
}

function unwrapTs(n: t.Expression): t.Expression {
  let cur: t.Expression = n;
  for (;;) {
    switch (cur.type) {
      case "TSAsExpression":
      case "TSSatisfiesExpression":
      case "TSNonNullExpression":
      case "TSTypeAssertion":
      case "TSInstantiationExpression":
      case "ParenthesizedExpression":
        cur = cur.expression;
        break;
      default:
        return cur;
    }
  }
}

function unwrapExport(n: t.Statement): t.Node | null {
  if (n.type === "ExportNamedDeclaration") return n.declaration ?? null;
  if (n.type === "ExportDefaultDeclaration") return n.declaration;
  return n;
}

function isShortcutCall(n: t.Node, c: Compiler): n is t.CallExpression {
  return n.type === "CallExpression" && c.apiPath(n.callee as t.Expression) === "shortcut";
}

function propKey(p: t.ObjectProperty | t.ObjectMethod | t.Node): string | null {
  if (p.type !== "ObjectProperty" && p.type !== "ObjectMethod") return null;
  if (p.computed) return p.key.type === "StringLiteral" ? p.key.value : null;
  const k = p.key;
  if (k.type === "Identifier") return k.name;
  if (k.type === "StringLiteral") return k.value;
  if (k.type === "NumericLiteral") return String(k.value);
  return null;
}

function containsSwitchBreak(stmts: t.Statement[]): boolean {
  const visit = (n: t.Node | null | undefined): boolean => {
    if (!n) return false;
    switch (n.type) {
      case "BreakStatement":
        return !n.label;
      case "WhileStatement":
      case "DoWhileStatement":
      case "ForStatement":
      case "ForOfStatement":
      case "ForInStatement":
      case "SwitchStatement":
      case "FunctionDeclaration":
        return false;
      case "BlockStatement":
        return n.body.some(visit);
      case "IfStatement":
        return visit(n.consequent) || visit(n.alternate);
      case "TryStatement":
        return visit(n.block) || visit(n.handler?.body) || visit(n.finalizer);
      case "LabeledStatement":
        return visit(n.body);
      default:
        return false;
    }
  };
  return stmts.some(visit);
}

const NOT_STATIC = Symbol("not-static");

/** Evaluates literal-only expressions (used for config and trigger arguments). */
function tryStatic(node: t.Expression | t.Node, consts: Map<string, unknown>): unknown {
  const n = unwrapTs(node as t.Expression);
  switch (n.type) {
    case "StringLiteral":
    case "NumericLiteral":
    case "BooleanLiteral":
      return n.value;
    case "NullLiteral":
      return null;
    case "Identifier":
      if (n.name === "undefined") return undefined;
      return consts.has(n.name) ? consts.get(n.name) : NOT_STATIC;
    case "TemplateLiteral": {
      let s = "";
      for (let i = 0; i < n.quasis.length; i++) {
        s += n.quasis[i]!.value.cooked ?? "";
        const e = n.expressions[i];
        if (e) {
          const v = tryStatic(e, consts);
          if (v === NOT_STATIC) return NOT_STATIC;
          s += String(v);
        }
      }
      return s;
    }
    case "UnaryExpression": {
      const v = tryStatic(n.argument, consts);
      if (typeof v !== "number") return NOT_STATIC;
      if (n.operator === "-") return -v;
      if (n.operator === "+") return v;
      return NOT_STATIC;
    }
    case "ArrayExpression": {
      const out: unknown[] = [];
      for (const el of n.elements) {
        if (!el || el.type === "SpreadElement") return NOT_STATIC;
        const v = tryStatic(el, consts);
        if (v === NOT_STATIC) return NOT_STATIC;
        out.push(v);
      }
      return out;
    }
    case "ObjectExpression": {
      const out: Record<string, unknown> = {};
      for (const p of n.properties) {
        if (p.type !== "ObjectProperty") return NOT_STATIC;
        const key = propKey(p);
        if (key === null) return NOT_STATIC;
        const v = tryStatic(p.value as t.Expression, consts);
        if (v === NOT_STATIC) return NOT_STATIC;
        out[key] = v;
      }
      return out;
    }
    default:
      return NOT_STATIC;
  }
}

function suggest(name: string, names: string[] = Object.keys(FUNCTIONS)): string {
  let best: string | null = null;
  let bestScore = Infinity;
  for (const cand of names) {
    const d = levenshtein(name.toLowerCase(), cand.toLowerCase());
    if (d < bestScore) {
      bestScore = d;
      best = cand;
    }
  }
  return best && bestScore <= 3 ? ` — '${best}' mi demek istediniz?` : "";
}

function levenshtein(a: string, b: string): number {
  const dp = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    let prev = dp[0]!;
    dp[0] = i;
    for (let j = 1; j <= b.length; j++) {
      const tmp = dp[j]!;
      dp[j] = Math.min(dp[j]! + 1, dp[j - 1]! + 1, prev + (a[i - 1] === b[j - 1] ? 0 : 1));
      prev = tmp;
    }
  }
  return dp[b.length]!;
}

export { FUNCTIONS, METHODS } from "../registry.js";
export type { ShortcutFile } from "../ir.js";
