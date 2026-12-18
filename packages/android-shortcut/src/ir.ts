/**
 * Intermediate representation (IR) produced by the compiler and executed by the
 * Android runtime. This is the "shortcut file" format (`*.shortcut.json`).
 *
 * Keep this file in sync with `android/app/src/main/java/.../engine/Interpreter.kt`.
 */

export const IR_FORMAT = "android-shortcut" as const;
export const IR_VERSION = 1 as const;

export interface ShortcutFile {
  format: typeof IR_FORMAT;
  version: typeof IR_VERSION;
  name: string;
  description?: string;
  icon?: string;
  color?: string;
  triggers: TriggerSpec[];
  /** Name of the variable that receives the trigger event inside `run`. */
  eventVar?: string;
  actions: Stmt[];
  /** Top-level helper functions declared in the file. */
  functions?: Record<string, FunctionDef>;
  /** Android capabilities the shortcut needs (computed by the compiler). */
  permissions: string[];
  /** App-wide environment variables the shortcut reads with env.get (approved per shortcut in the app). */
  env?: string[];
  /** Built-in actions the shortcut offers to an AI model as tools (approved per shortcut in the app). */
  aiTools?: string[];
  /** Original TypeScript source, so the shortcut can be edited again on the phone. */
  source?: string;
}

export interface FunctionDef {
  params: string[];
  body: Stmt[];
}

export type Weekday = "mon" | "tue" | "wed" | "thu" | "fri" | "sat" | "sun";

export type TriggerSpec =
  | { type: "manual" }
  | { type: "time"; at: string; days?: Weekday[] }
  | { type: "interval"; minutes: number }
  /** 5-field cron expression (local time), macros expanded, e.g. "*\/15 9-18 * * 1-5". */
  | { type: "cron"; expr: string }
  | { type: "battery"; below?: number; above?: number }
  | { type: "charging"; event: "connected" | "disconnected" }
  | { type: "wifi"; event: "connected" | "disconnected"; ssid?: string }
  | { type: "bluetooth"; event: "connected" | "disconnected"; device?: string }
  | { type: "headphones"; event: "plugged" | "unplugged" }
  | { type: "screen"; event: "on" | "off" | "unlocked" }
  | { type: "boot" }
  | { type: "notification"; app?: string; contains?: string }
  /** Incoming HTTP request on the phone's local server or via a relay (ntfy-compatible). */
  | { type: "webhook"; hook: string }
  /** Entering/leaving a circular area (geofence). */
  | { type: "location"; lat: number; lng: number; radius: number; event: "enter" | "exit"; name?: string }
  /** Something shared to the app from another app's share sheet. */
  | { type: "share"; types?: ShareType[] };

export type ShareType = "text" | "url" | "image" | "file";

// ---------------------------------------------------------------------------
// Statements
// ---------------------------------------------------------------------------

export type Stmt =
  | { k: "let"; name: string; value: Expr | null; line?: number }
  | { k: "set"; target: LValue; op: AssignOp; value: Expr; line?: number }
  | { k: "expr"; expr: Expr; line?: number }
  | { k: "if"; cond: Expr; then: Stmt[]; else?: Stmt[]; line?: number }
  | { k: "while"; cond: Expr; body: Stmt[]; doWhile?: boolean; line?: number }
  | { k: "for"; init: Stmt[]; cond: Expr | null; update: Stmt[]; body: Stmt[]; line?: number }
  | { k: "forOf"; name: string; iter: Expr; body: Stmt[]; line?: number }
  | { k: "break"; line?: number }
  | { k: "continue"; line?: number }
  | { k: "return"; value?: Expr; line?: number }
  | { k: "throw"; value: Expr; line?: number }
  | { k: "try"; body: Stmt[]; catchVar?: string; handler: Stmt[]; finally?: Stmt[]; line?: number }
  | { k: "block"; body: Stmt[]; line?: number };

export type AssignOp = "=" | "+=" | "-=" | "*=" | "/=" | "%=" | "??=";

export type LValue = { k: "var"; name: string } | { k: "get"; obj: Expr; prop: Expr };

// ---------------------------------------------------------------------------
// Expressions
// ---------------------------------------------------------------------------

export type BinaryOp =
  | "+" | "-" | "*" | "/" | "%" | "**"
  | "==" | "!=" | "<" | "<=" | ">" | ">=";

export type Expr =
  | { k: "lit"; v: string | number | boolean | null }
  | { k: "var"; name: string }
  | { k: "arr"; items: Expr[] }
  | { k: "obj"; props: [string, Expr][] }
  | { k: "tpl"; parts: (string | Expr)[] }
  | { k: "bin"; op: BinaryOp; l: Expr; r: Expr }
  | { k: "logic"; op: "&&" | "||" | "??"; l: Expr; r: Expr }
  | { k: "un"; op: "!" | "-" | "+" | "typeof"; e: Expr }
  | { k: "cond"; c: Expr; t: Expr; f: Expr }
  | { k: "get"; obj: Expr; prop: Expr; optional?: boolean }
  /** Call of a built-in action/query, e.g. `notify`, `device.batteryLevel`, `Math.round`. */
  | { k: "call"; fn: string; args: Expr[] }
  /** Method call on a value, e.g. `text.toUpperCase()`, `list.push(x)`. */
  | { k: "method"; obj: Expr; name: string; args: Expr[]; optional?: boolean }
  /** Call of a helper function declared in the file. */
  | { k: "invoke"; name: string; args: Expr[] }
  /** Function value (arrow function, function expression, nested function). Captures its scope. */
  | { k: "fn"; params: string[]; body: Stmt[]; name?: string }
  /** Calls a function value. */
  | { k: "apply"; fn: Expr; args: Expr[] };
