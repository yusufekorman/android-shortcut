/**
 * android-shortcut — write Android automations in TypeScript.
 *
 * The functions exported here are *declarations*: the code you write is not run
 * by Node. `android-shortcut build` compiles it into a shortcut file that the
 * Android app executes natively. Calling these functions in Node throws.
 *
 * @example
 * import { shortcut, on, notify, device } from "android-shortcut";
 *
 * export default shortcut({
 *   name: "Pil uyarısı",
 *   triggers: [on.battery({ below: 20 })],
 *   run() {
 *     if (!device.isCharging()) notify("Pil düşük", `%${device.batteryLevel()}`);
 *   },
 * });
 */

import type { ShareType, TriggerSpec, Weekday } from "./ir.js";

export type { ShortcutFile, TriggerSpec, Weekday, ShareType, Stmt, Expr } from "./ir.js";

// ---------------------------------------------------------------------------
// Shortcut definition
// ---------------------------------------------------------------------------

export type TriggerType = TriggerSpec["type"];

/** Data passed to `run` describing what started the shortcut. */
export interface ShortcutEvent {
  type: TriggerType;
  /** battery: current level */
  level?: number;
  /** wifi: network name (needs location permission) */
  ssid?: string | null;
  /** bluetooth: device name */
  device?: string;
  /** notification: source package, title and text */
  app?: string;
  title?: string;
  text?: string;
  /** time: scheduled time "HH:mm" */
  at?: string;
  /** webhook: name, request body, parsed JSON body (or null), and where it came from */
  hook?: string;
  body?: string;
  json?: any;
  method?: string;
  query?: Record<string, string>;
  headers?: Record<string, string>;
  source?: "local" | "relay";
  /** manual: where it was started from */
  via?: "app" | "tile" | "widget" | "link" | "homescreen";
  /** runShortcut(): the value passed as input, and the caller's name */
  input?: any;
  caller?: string;
  /** share: shared text / first URL in it / subject, MIME type and copied files */
  url?: string | null;
  subject?: string | null;
  mimeType?: string;
  files?: { name: string; path: string; size: number; mimeType: string }[];
  /** location: "enter" | "exit", the area's name and center */
  event?: string;
  name?: string;
  lat?: number;
  lng?: number;
}

/**
 * Return this from `run()` to control the HTTP response of a local webhook call.
 * Returning a string or any other value also works: strings are sent as text, other values as JSON.
 */
export interface WebhookResponse {
  status?: number;
  body?: unknown;
  headers?: Record<string, string>;
}

export type IconName =
  | "bolt" | "battery" | "wifi" | "bluetooth" | "headphones" | "alarm" | "sun" | "moon"
  | "home" | "work" | "car" | "music" | "bell" | "message" | "globe" | "star" | "heart"
  | "flash" | "timer" | "phone" | "volume" | "code";

export interface ShortcutConfig {
  /** Name shown in the app and on the home-screen shortcut. */
  name: string;
  description?: string;
  icon?: IconName;
  /** Hex color, e.g. "#FF9500". */
  color?: string;
  /** When the shortcut runs automatically. Defaults to `[on.manual()]`. */
  triggers?: TriggerSpec[];
  /** The automation. Supports variables, if/else, loops, try/catch and the APIs below. */
  run(event: ShortcutEvent): unknown;
}

export interface ShortcutDefinition extends ShortcutConfig {
  readonly __androidShortcut: true;
}

/** Declares a shortcut. Use it as the file's default export. */
export function shortcut(config: ShortcutConfig): ShortcutDefinition {
  return { ...config, __androidShortcut: true };
}

// ---------------------------------------------------------------------------
// Triggers (listeners)
// ---------------------------------------------------------------------------

export const on = {
  /** Run from the app, a home-screen shortcut or a link. Always available. */
  manual: (): TriggerSpec => ({ type: "manual" }),
  /** Every day (or on given days) at "HH:mm". */
  time: (at: `${number}:${number}`, options: { days?: Weekday[] } = {}): TriggerSpec => ({ type: "time", at, ...options }),
  /**
   * On a cron schedule (local time): "minute hour day-of-month month day-of-week".
   * Supports *, a-b, a,b, steps (*\/15), names (mon, jan) and @hourly/@daily/@weekly/@monthly/@yearly.
   * Example: on.cron("30 8 * * mon-fri") — weekdays at 08:30.
   */
  cron: (expr: string): TriggerSpec => ({ type: "cron", expr }),
  /** Every N minutes (Android minimum: 15). */
  interval: (minutes: number): TriggerSpec => ({ type: "interval", minutes }),
  /** When the battery level crosses a threshold. */
  battery: (options: { below?: number; above?: number }): TriggerSpec => ({ type: "battery", ...options }),
  /** When the charger is connected/disconnected. */
  charging: (event: "connected" | "disconnected"): TriggerSpec => ({ type: "charging", event }),
  /** When Wi-Fi connects/disconnects, optionally only for one network. */
  wifi: (event: "connected" | "disconnected", options: { ssid?: string } = {}): TriggerSpec => ({ type: "wifi", event, ...options }),
  /** When a Bluetooth device connects/disconnects. */
  bluetooth: (event: "connected" | "disconnected", options: { device?: string } = {}): TriggerSpec => ({ type: "bluetooth", event, ...options }),
  /** When wired or Bluetooth headphones are plugged/unplugged. */
  headphones: (event: "plugged" | "unplugged"): TriggerSpec => ({ type: "headphones", event }),
  /** When the screen turns on/off or the phone is unlocked. */
  screen: (event: "on" | "off" | "unlocked"): TriggerSpec => ({ type: "screen", event }),
  /** After the phone boots. */
  boot: (): TriggerSpec => ({ type: "boot" }),
  /** When a notification is posted (needs notification access). */
  notification: (options: { app?: string; contains?: string } = {}): TriggerSpec => ({ type: "notification", ...options }),
  /**
   * When a webhook named `hook` is called. The phone listens on its local HTTP server
   * (same Wi-Fi) and/or a relay (ntfy.sh, self-hosted ntfy or `android-shortcut relay`)
   * — configured in the app, not in code.
   *
   *   local: POST http://<phone-ip>:8787/hook/<hook>?token=<token>
   *   relay: POST https://ntfy.sh/<secret>-<hook>
   */
  webhook: (hook: string): TriggerSpec => ({ type: "webhook", hook }),
  /**
   * When entering or leaving a circular area. Needs location "Allow all the time".
   * `radius` is in metres (100-10000, default 150).
   */
  location: (area: { lat: number; lng: number; radius?: number; name?: string }, event: "enter" | "exit" = "enter"): TriggerSpec =>
    ({ type: "location", lat: area.lat, lng: area.lng, radius: area.radius ?? 150, event, ...(area.name && { name: area.name }) }),
  /** When something is shared to "Kısayollar" from another app. Optionally only some content types. */
  share: (options: { types?: ShareType[] } = {}): TriggerSpec => ({ type: "share", ...options }),
};

// ---------------------------------------------------------------------------
// Actions — implemented natively on Android
// ---------------------------------------------------------------------------

function native(name: string): never {
  throw new Error(
    `android-shortcut: "${name}" only runs on Android. Compile this file with \`npx android-shortcut build\`.`,
  );
}

export interface HttpResponse {
  status: number;
  ok: boolean;
  body: string;
  /** Parsed JSON body, or null if the body is not JSON. */
  json: any;
  headers: Record<string, string>;
}

export interface HttpOptions {
  headers?: Record<string, string>;
  /** Timeout in milliseconds (default 15000). */
  timeout?: number;
}

export type VolumeStream = "media" | "ring" | "alarm" | "notification";

/** Shows a notification. */
export function notify(title: string, text?: string, options?: { id?: number; silent?: boolean }): void { native("notify"); }
/** Shows a short message at the bottom of the screen. */
export function toast(text: string, duration?: "short" | "long"): void { native("toast"); }
/** Vibrates for the given milliseconds (default 300). */
export function vibrate(ms?: number): void { native("vibrate"); }
/** Reads the text aloud. */
export function speak(text: string, options?: { lang?: string; rate?: number }): void { native("speak"); }
/** Writes to the shortcut's run log. */
export function log(...values: unknown[]): void { native("log"); }
/** Waits for the given milliseconds. */
export function wait(ms: number): Promise<void> { native("wait"); }
/** Lets the user pick one of the options. Resolves to the picked option, or null if cancelled. */
export function chooseFromMenu<T extends string>(title: string, options: T[]): Promise<T | null> { native("chooseFromMenu"); }
/** Asks for text (or a number with `type: "number"`). Resolves to null if cancelled. */
export function askForInput(prompt: string, options?: { default?: string | number; type?: "text" | "multiline"; placeholder?: string }): Promise<string | null>;
export function askForInput(prompt: string, options: { default?: string | number; type: "number"; placeholder?: string }): Promise<number | null>;
export function askForInput(prompt: string, options?: unknown): Promise<any> { native("askForInput"); }
/** Asks a yes/no question. */
export function confirm(message: string, title?: string): Promise<boolean> { native("confirm"); }
/** Shows a message and waits until it is dismissed. */
export function alert(message: string, title?: string): Promise<void> { native("alert"); }
/** Runs another shortcut (by name or id) with `event.input = input` and resolves to its return value. */
export function runShortcut(nameOrId: string, input?: unknown): Promise<any> { native("runShortcut"); }

/** Opens a URL (web page, tel:, mailto:, geo:, app links...). */
export function openUrl(url: string): void { native("openUrl"); }
/** Opens an installed app by package name. */
export function openApp(packageName: string): void { native("openApp"); }
/** Opens the share sheet with the text. */
export function share(text: string, title?: string): void { native("share"); }
/** Turns the flashlight on/off or toggles it. */
export function flashlight(state: boolean | "toggle"): void { native("flashlight"); }

export const intent = {
  /** Starts an activity. */
  start(spec: { action: string; data?: string; package?: string; type?: string; extras?: Record<string, string | number | boolean> }): void { native("intent.start"); },
  /** Sends a broadcast (e.g. to Tasker). */
  broadcast(spec: { action: string; package?: string; extras?: Record<string, string | number | boolean> }): void { native("intent.broadcast"); },
};

export const settings = {
  open(page: "wifi" | "bluetooth" | "display" | "sound" | "battery" | "location" | "app" | "notifications"): void { native("settings.open"); },
};

export const clipboard = {
  get(): string | null { native("clipboard.get"); },
  set(text: string): void { native("clipboard.set"); },
};

export const http = {
  get(url: string, options?: HttpOptions): Promise<HttpResponse> { native("http.get"); },
  post(url: string, body: unknown, options?: HttpOptions): Promise<HttpResponse> { native("http.post"); },
  request(spec: HttpOptions & { method: string; url: string; body?: unknown }): Promise<HttpResponse> { native("http.request"); },
};

export const device = {
  batteryLevel(): number { native("device.batteryLevel"); },
  isCharging(): boolean { native("device.isCharging"); },
  isOnline(): boolean { native("device.isOnline"); },
  isWifiConnected(): boolean { native("device.isWifiConnected"); },
  /** Needs the location permission on Android. */
  wifiSsid(): string | null { native("device.wifiSsid"); },
  isScreenOn(): boolean { native("device.isScreenOn"); },
  isHeadphonesConnected(): boolean { native("device.isHeadphonesConnected"); },
  model(): string { native("device.model"); },
  androidVersion(): number { native("device.androidVersion"); },
};

export const location = {
  /** Current location (needs location permission). Resolves to null if unavailable. */
  current(): Promise<{ lat: number; lng: number; accuracy: number } | null> { native("location.current"); },
};

export const volume = {
  /** Returns volume as a percentage. */
  get(stream: VolumeStream): number { native("volume.get"); },
  /** Sets volume as a percentage (0-100). */
  set(stream: VolumeStream, percent: number): void { native("volume.set"); },
};

export const ringer = {
  set(mode: "normal" | "vibrate" | "silent"): void { native("ringer.set"); },
};

export const dnd = {
  set(enabled: boolean): void { native("dnd.set"); },
};

export const brightness = {
  set(percent: number): void { native("brightness.set"); },
};

/** Values that survive between runs (shared by all shortcuts). */
export const storage = {
  get<T = any>(key: string, fallback?: T): T { native("storage.get"); },
  set(key: string, value: unknown): void { native("storage.set"); },
  remove(key: string): void { native("storage.remove"); },
};

/**
 * App-wide environment variables, defined in the app (Settings → Ortam değişkenleri).
 * The name must be a fixed string. The user approves each variable per shortcut;
 * an unapproved or missing variable reads as null.
 */
export const env = {
  get(name: string): string | null { native("env.get"); },
};

/** A built-in action the model may call (see the list in the README). */
export type AiBuiltinTool =
  | "notify" | "toast" | "vibrate" | "speak" | "openUrl" | "openApp" | "flashlight"
  | "clipboard.get" | "clipboard.set" | "http.get" | "http.post"
  | "device.batteryLevel" | "device.isCharging" | "device.isOnline" | "device.wifiSsid" | "device.model"
  | "location.current" | "volume.get" | "volume.set" | "ringer.set" | "dnd.set" | "brightness.set"
  | "storage.get" | "storage.set" | "date.format" | "runShortcut" | "chooseFromMenu" | "askForInput" | "confirm";

/** A tool written in the script itself. */
export interface AiCustomTool<A = any> {
  /** Letters, digits, _ and - (what the model sees). */
  name: string;
  description: string;
  /** Either simple `{ city: "string", days: "number" }` or a full JSON Schema object. */
  parameters?: Record<string, "string" | "number" | "boolean" | "object" | "array"> | { type: "object"; [key: string]: unknown };
  run: (args: A) => unknown;
}

export interface AiMessage {
  role: "system" | "user" | "assistant";
  content: string;
}

export interface AiOptions {
  /** The task or question. Use `messages` instead for a whole conversation. */
  prompt?: string;
  messages?: AiMessage[];
  system?: string;
  /** Model id as the provider names it, e.g. "anthropic/claude-opus-5-5" on OpenRouter. Default: the app setting. */
  model?: string;
  /** Tools the model may use. The user can switch built-in ones off per shortcut. */
  tools?: (AiBuiltinTool | AiCustomTool)[];
  /** Maximum model turns when using tools (default 8, max 25). */
  maxSteps?: number;
  /** Ask for a JSON object and return it parsed. */
  json?: boolean;
  temperature?: number;
  maxTokens?: number;
  /** Override the app settings, e.g. to use another provider for this call. */
  baseUrl?: string;
  apiKey?: string | null;
}

/**
 * Language models through any OpenAI-compatible API — OpenRouter by default,
 * or OpenAI, Ollama, LM Studio… (Settings → Yapay zekâ).
 */
export interface Ai {
  /** Gives the model a task; it may call the tools you list, several times, then answers. */
  run(options: AiOptions & { json: true }): Promise<any>;
  run(options: AiOptions): Promise<string>;
  /** One question, one answer. */
  ask(prompt: string, options?: Omit<AiOptions, "prompt" | "messages" | "tools"> & { json: true }): Promise<any>;
  ask(prompt: string, options?: Omit<AiOptions, "prompt" | "messages" | "tools">): Promise<string>;
  /** Declares a tool written in the script, with typed arguments. */
  tool<A = any>(tool: AiCustomTool<A>): AiCustomTool<A>;
}

export const ai: Ai = {
  run(): Promise<any> { native("ai.run"); },
  ask(): Promise<any> { native("ai.ask"); },
  tool: (t) => t,
};

export const date = {
  now(): number { native("date.now"); },
  /** Formats with a java.time pattern, e.g. "dd.MM.yyyy HH:mm". */
  format(pattern: string, epochMs?: number): string { native("date.format"); },
  hour(): number { native("date.hour"); },
  minute(): number { native("date.minute"); },
  weekday(): Weekday { native("date.weekday"); },
};
