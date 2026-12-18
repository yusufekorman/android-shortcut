/**
 * Every function a shortcut may call. The compiler rejects anything that is not
 * listed here, and the Android runtime implements exactly this list
 * (see `android/.../engine/Builtins.kt`).
 */

export type Permission =
  | "notifications"
  | "bluetooth"
  | "location"
  | "notificationListener"
  | "dndAccess"
  | "writeSettings"
  | "exactAlarm"
  /** Exemption from battery optimisation — keeps webhook connections alive. */
  | "batteryOptimization"
  /** Location "all the time" — needed by location (geofence) triggers. */
  | "backgroundLocation"
  /** "Display over other apps" — lets triggered shortcuts open apps/pages from the background. */
  | "overlay";

export interface FnSpec {
  /** Minimum and maximum number of arguments. */
  args: [number, number];
  /** Android capabilities this call needs. */
  permissions?: Permission[];
  doc: string;
}

export const FUNCTIONS: Record<string, FnSpec> = {
  // ---- UI / feedback -------------------------------------------------------
  notify: { args: [1, 3], permissions: ["notifications"], doc: "Bildirim gösterir: notify(başlık, metin?, { id?, silent? })" },
  toast: { args: [1, 2], doc: "Kısa ekran mesajı: toast(metin, 'short' | 'long')" },
  vibrate: { args: [0, 1], doc: "Titreşim: vibrate(ms = 300)" },
  speak: { args: [1, 2], doc: "Metni sesli okur: speak(metin, { lang?, rate? })" },
  log: { args: [0, 20], doc: "Çalışma günlüğüne yazar" },
  wait: { args: [1, 1], doc: "Bekler: wait(ms)" },

  // ---- interaction (shows a dialog; from the background via a notification) --
  chooseFromMenu: { args: [2, 2], permissions: ["overlay"], doc: "Listeden seçtirir: await chooseFromMenu(başlık, ['A', 'B']) → seçilen veya null" },
  askForInput: { args: [1, 2], permissions: ["overlay"], doc: "Metin/sayı sorar: await askForInput(soru, { default?, type?: 'text' | 'number' | 'multiline' }) → değer veya null" },
  confirm: { args: [1, 2], permissions: ["overlay"], doc: "Evet/Hayır sorar: await confirm(mesaj, başlık?) → true/false" },
  alert: { args: [1, 2], permissions: ["overlay"], doc: "Mesaj kutusu gösterir ve kapatılmasını bekler: await alert(mesaj, başlık?)" },
  runShortcut: { args: [1, 2], doc: "Başka bir kısayolu çalıştırır ve dönüş değerini verir: await runShortcut('Ad', girdi?)" },

  // ---- apps / system -------------------------------------------------------
  openUrl: { args: [1, 1], permissions: ["overlay"], doc: "Bağlantıyı açar" },
  openApp: { args: [1, 1], permissions: ["overlay"], doc: "Uygulamayı paket adıyla açar: openApp('com.spotify.music')" },
  share: { args: [1, 2], permissions: ["overlay"], doc: "Paylaşım sayfasını açar: share(metin, başlık?)" },
  flashlight: { args: [1, 1], doc: "El feneri: flashlight(true | false | 'toggle')" },
  "intent.start": { args: [1, 1], permissions: ["overlay"], doc: "Android Intent başlatır: intent.start({ action, data?, package?, extras? })" },
  "intent.broadcast": { args: [1, 1], doc: "Broadcast gönderir (Tasker vb. ile entegrasyon)" },
  "settings.open": { args: [1, 1], permissions: ["overlay"], doc: "Ayarlar sayfası açar: 'wifi' | 'bluetooth' | 'display' | 'sound' | 'battery' | 'app'" },

  // ---- clipboard -----------------------------------------------------------
  "clipboard.get": { args: [0, 0], doc: "Panodaki metni döndürür (uygulama ön plandayken)" },
  "clipboard.set": { args: [1, 1], doc: "Panoya metin kopyalar" },

  // ---- network -------------------------------------------------------------
  "http.get": { args: [1, 2], doc: "GET isteği: http.get(url, { headers? }) → { status, ok, body, json }" },
  "http.post": { args: [2, 3], doc: "POST isteği: http.post(url, body, { headers? })" },
  "http.request": { args: [1, 1], doc: "http.request({ method, url, headers?, body? })" },

  // ---- device state (queries) ----------------------------------------------
  "device.batteryLevel": { args: [0, 0], doc: "Pil yüzdesi (0-100)" },
  "device.isCharging": { args: [0, 0], doc: "Şarj oluyor mu" },
  "device.isOnline": { args: [0, 0], doc: "İnternet bağlantısı var mı" },
  "device.isWifiConnected": { args: [0, 0], doc: "Wi-Fi'ye bağlı mı" },
  "device.wifiSsid": { args: [0, 0], permissions: ["location"], doc: "Bağlı Wi-Fi adı (konum izni gerekir) veya null" },
  "device.isScreenOn": { args: [0, 0], doc: "Ekran açık mı" },
  "device.isHeadphonesConnected": { args: [0, 0], doc: "Kulaklık bağlı mı" },
  "device.model": { args: [0, 0], doc: "Cihaz modeli" },
  "device.androidVersion": { args: [0, 0], doc: "Android sürümü (SDK int)" },
  "location.current": { args: [0, 0], permissions: ["location"], doc: "Konum: await location.current() → { lat, lng, accuracy } veya null" },

  // ---- audio / display -----------------------------------------------------
  "volume.get": { args: [1, 1], doc: "Ses seviyesi yüzdesi: volume.get('media' | 'ring' | 'alarm' | 'notification')" },
  "volume.set": { args: [2, 2], doc: "Ses seviyesi: volume.set('media', 40)" },
  "ringer.set": { args: [1, 1], permissions: ["dndAccess"], doc: "Zil modu: 'normal' | 'vibrate' | 'silent'" },
  "dnd.set": { args: [1, 1], permissions: ["dndAccess"], doc: "Rahatsız Etmeyin: dnd.set(true)" },
  "brightness.set": { args: [1, 1], permissions: ["writeSettings"], doc: "Ekran parlaklığı yüzdesi" },

  // ---- persistent storage --------------------------------------------------
  "storage.get": { args: [1, 2], doc: "Kalıcı değer okur: storage.get(anahtar, varsayılan?)" },
  "storage.set": { args: [2, 2], doc: "Kalıcı değer yazar (kısayollar arası paylaşılır)" },
  "storage.remove": { args: [1, 1], doc: "Kalıcı değeri siler" },

  // ---- environment variables (defined in the app's settings) ---------------
  "env.get": { args: [1, 1], doc: "Uygulama ayarlarındaki ortam değişkenini okur: env.get('AD') → metin veya null. Ad sabit bir metin olmalı." },

  // ---- AI (any OpenAI-compatible API: OpenRouter, OpenAI, Ollama, LM Studio…) --
  "ai.run": { args: [1, 1], doc: "Modele görev verir, araç kullanabilir: await ai.run({ prompt, system?, model?, tools?: ['notify', …, özelAraç], maxSteps?, json? }) → yanıt metni (json: true ise nesne)" },
  "ai.tool": { args: [1, 1], doc: "Özel aracı tip denetimiyle tanımlar (yalnızca derleme zamanında): ai.tool({ name, description, parameters, run })" },
  "ai.ask": { args: [1, 2], doc: "Modele tek soru sorar: await ai.ask(soru, { system?, model?, json? }) → yanıt metni" },

  // ---- date / time ---------------------------------------------------------
  "date.now": { args: [0, 0], doc: "Epoch milisaniye" },
  "date.format": { args: [1, 2], doc: "date.format('HH:mm', ms?) — java DateTimeFormatter kalıbı" },
  "date.hour": { args: [0, 0], doc: "Saat (0-23)" },
  "date.minute": { args: [0, 0], doc: "Dakika (0-59)" },
  "date.weekday": { args: [0, 0], doc: "Haftanın günü: 'mon' ... 'sun'" },

  // ---- JS built-ins --------------------------------------------------------
  "Math.round": { args: [1, 1], doc: "" },
  "Math.floor": { args: [1, 1], doc: "" },
  "Math.ceil": { args: [1, 1], doc: "" },
  "Math.abs": { args: [1, 1], doc: "" },
  "Math.min": { args: [1, 20], doc: "" },
  "Math.max": { args: [1, 20], doc: "" },
  "Math.random": { args: [0, 0], doc: "" },
  "Math.sqrt": { args: [1, 1], doc: "" },
  "Math.pow": { args: [2, 2], doc: "" },
  "JSON.stringify": { args: [1, 3], doc: "" },
  "JSON.parse": { args: [1, 1], doc: "" },
  Number: { args: [1, 1], doc: "" },
  String: { args: [1, 1], doc: "" },
  Boolean: { args: [1, 1], doc: "" },
  parseInt: { args: [1, 2], doc: "" },
  parseFloat: { args: [1, 1], doc: "" },
  isNaN: { args: [1, 1], doc: "" },
  "Object.keys": { args: [1, 1], doc: "" },
  "Object.values": { args: [1, 1], doc: "" },
  "Array.isArray": { args: [1, 1], doc: "" },
  "Date.now": { args: [0, 0], doc: "" },
};

/** Methods allowed on values (strings, arrays, numbers). */
export const METHODS = new Set<string>([
  // string
  "toUpperCase", "toLowerCase", "trim", "includes", "startsWith", "endsWith", "split",
  "replace", "replaceAll", "slice", "substring", "indexOf", "padStart", "padEnd", "repeat",
  "charAt", "at", "concat",
  // array
  "push", "pop", "shift", "unshift", "join", "reverse", "sort",
  // array, with a callback
  "map", "filter", "forEach", "find", "findIndex", "some", "every", "reduce", "flatMap",
  // number
  "toFixed",
  // any
  "toString",
]);

/** Global names usable as plain values. */
export const GLOBAL_VALUES: Record<string, unknown> = {
  undefined: null,
  NaN: NaN,
  Infinity: Infinity,
};

export const NAMESPACES = new Set(
  Object.keys(FUNCTIONS)
    .filter((n) => n.includes("."))
    .map((n) => n.split(".")[0]!),
);

export const TRIGGER_NAMES = [
  "manual", "time", "interval", "battery", "charging", "wifi",
  "bluetooth", "headphones", "screen", "boot", "notification", "webhook", "location", "share", "cron",
] as const;

// ---------------------------------------------------------------------------
// AI tools: built-in actions a script may hand to the model with
// `ai.run({ tools: ["notify", "device.batteryLevel"] })`. The user can switch each
// one off per shortcut in the app. Descriptions are written for the model.
// ---------------------------------------------------------------------------

export type AiParamType = "string" | "number" | "boolean" | "object" | "array";

export interface AiParam {
  name: string;
  type: AiParamType;
  description: string;
  optional?: boolean;
  enum?: string[];
}

export interface AiToolSpec {
  description: string;
  params: AiParam[];
}

const p = (name: string, type: AiParamType, description: string, extra: Partial<AiParam> = {}): AiParam => ({ name, type, description, ...extra });

export const AI_TOOLS: Record<string, AiToolSpec> = {
  notify: { description: "Show a notification on the user's phone.", params: [p("title", "string", "Notification title"), p("text", "string", "Body text", { optional: true })] },
  toast: { description: "Show a short message on the screen.", params: [p("text", "string", "Message")] },
  vibrate: { description: "Vibrate the phone.", params: [p("ms", "number", "Duration in milliseconds (default 300)", { optional: true })] },
  speak: { description: "Read text aloud with text-to-speech.", params: [p("text", "string", "Text to speak")] },
  openUrl: { description: "Open a web page or deep link on the phone.", params: [p("url", "string", "URL to open")] },
  openApp: { description: "Open an installed app by its Android package name.", params: [p("packageName", "string", "e.g. com.spotify.music")] },
  flashlight: { description: "Turn the flashlight on or off.", params: [p("on", "boolean", "true = on, false = off")] },
  "clipboard.get": { description: "Read the text currently on the clipboard.", params: [] },
  "clipboard.set": { description: "Copy text to the clipboard.", params: [p("text", "string", "Text to copy")] },
  "http.get": { description: "HTTP GET a URL. Returns { status, ok, body, json }.", params: [p("url", "string", "URL")] },
  "http.post": { description: "HTTP POST a JSON body to a URL. Returns { status, ok, body, json }.", params: [p("url", "string", "URL"), p("body", "object", "JSON body")] },
  "device.batteryLevel": { description: "Battery level in percent.", params: [] },
  "device.isCharging": { description: "Whether the phone is charging.", params: [] },
  "device.isOnline": { description: "Whether the phone has internet access.", params: [] },
  "device.wifiSsid": { description: "Name of the connected Wi-Fi network, or null.", params: [] },
  "device.model": { description: "Phone model.", params: [] },
  "location.current": { description: "Current location { lat, lng, accuracy } or null.", params: [] },
  "volume.get": { description: "Volume of a stream in percent.", params: [p("stream", "string", "Stream", { enum: ["media", "ring", "alarm", "notification"] })] },
  "volume.set": { description: "Set the volume of a stream in percent.", params: [p("stream", "string", "Stream", { enum: ["media", "ring", "alarm", "notification"] }), p("percent", "number", "0-100")] },
  "ringer.set": { description: "Set the ringer mode.", params: [p("mode", "string", "Mode", { enum: ["normal", "vibrate", "silent"] })] },
  "dnd.set": { description: "Turn Do Not Disturb on or off.", params: [p("enabled", "boolean", "true = on")] },
  "brightness.set": { description: "Set screen brightness in percent.", params: [p("percent", "number", "0-100")] },
  "storage.get": { description: "Read a value saved by the user's shortcuts.", params: [p("key", "string", "Key")] },
  "storage.set": { description: "Save a value that later runs and other shortcuts can read.", params: [p("key", "string", "Key"), p("value", "string", "Value")] },
  "date.format": { description: "Current date/time formatted with a java.time pattern, e.g. 'yyyy-MM-dd HH:mm EEEE'.", params: [p("pattern", "string", "Pattern")] },
  runShortcut: { description: "Run another of the user's shortcuts by name and get its return value.", params: [p("name", "string", "Shortcut name"), p("input", "string", "Input passed to it", { optional: true })] },
  chooseFromMenu: { description: "Ask the user to pick one option. Returns the option or null.", params: [p("title", "string", "Question"), p("options", "array", "Options (strings)")] },
  askForInput: { description: "Ask the user to type an answer. Returns the text or null.", params: [p("prompt", "string", "Question")] },
  confirm: { description: "Ask the user a yes/no question. Returns true or false.", params: [p("message", "string", "Question")] },
};

/** JSON Schema for a built-in AI tool's arguments. */
export function aiToolSchema(name: string): Record<string, unknown> {
  const spec = AI_TOOLS[name]!;
  const properties: Record<string, unknown> = {};
  for (const prm of spec.params) {
    const s: Record<string, unknown> = { type: prm.type, description: prm.description };
    if (prm.enum) s.enum = prm.enum;
    if (prm.type === "array") s.items = { type: "string" };
    properties[prm.name] = s;
  }
  return { type: "object", properties, required: spec.params.filter((x) => !x.optional).map((x) => x.name) };
}
