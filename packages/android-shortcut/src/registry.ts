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
  "bluetooth", "headphones", "screen", "boot", "notification", "webhook", "location", "share",
] as const;
