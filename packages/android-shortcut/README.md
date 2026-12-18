# android-shortcut

**Android otomasyonlarını TypeScript ile yaz.** iOS Kısayollar'daki gibi tetikleyiciler, koşullar ve eylemler — ama kod olarak, tip desteğiyle.

Bu paket üç şey sağlar:

- **Tipli DSL** — `shortcut`, `on.*` tetikleyicileri ve `notify`, `http`, `device`, `volume`... eylemleri (editörde otomatik tamamlama).
- **Derleyici** — TypeScript kodunu Android Kısayollar uygulamasının çalıştırdığı JSON eylem ağacına (`*.shortcut.json`) çevirir.
- **CLI** — şablondan proje/kısayol oluşturur, derler, hataları satır:sütun ile gösterir ve telefona aktarma bağlantısı/QR kodu üretir.

```ts
import { shortcut, on, notify, vibrate, device, storage } from "android-shortcut";

export default shortcut({
  name: "Pil uyarısı",
  icon: "battery",
  color: "#FF3B30",
  triggers: [on.battery({ below: 20 }), on.charging("connected")],

  run(event) {
    if (event.type === "charging") {
      storage.set("uyarildi", false);
      return;
    }
    if (device.isCharging() || storage.get("uyarildi", false)) return;

    notify("Pil azalıyor", `Pil %${device.batteryLevel()}`);
    vibrate(500);
    storage.set("uyarildi", true);
  },
});
```

## Başlangıç

```bash
npx android-shortcut init kisayollarim
cd kisayollarim && npm install
npx android-shortcut new "Pil uyarısı" --template battery-alert
npm run build                     # shortcuts/*.ts → dist/*.shortcut.json
npx android-shortcut link shortcuts/pil-uyarisi.ts --qr
```

QR kodu telefonun kamerasıyla okut (veya bağlantıyı aç): Kısayollar uygulaması içe aktarma ekranını açar.
`.shortcut.json` dosyasını telefona gönderip "Birlikte aç → Kısayollar" da diyebilirsin.

## CLI

| Komut | Açıklama |
|---|---|
| `init [klasör]` | `package.json`, `tsconfig.json` ve örnek kısayolla proje oluşturur |
| `new <isim> [-t şablon] [--dir klasör]` | Şablondan kısayol dosyası oluşturur |
| `templates` | Şablonları listeler |
| `build [yollar…] [-o klasör] [--link] [--no-source]` | Derler; varsayılan `shortcuts/` |
| `check [yollar…]` | Yalnızca hata kontrolü (CI için) |
| `link <dosya> [--qr] [--no-source]` | `ashortcut://import?...` bağlantısı / terminalde QR |
| `api` | Tüm eylemleri ve gerektirdikleri izinleri listeler |
| `relay [-p 8080] [--host 0.0.0.0] [--token X]` | Webhook aktarıcısı başlatır (ntfy uyumlu, aşağıya bak) |

Şablonlar: `blank`, `battery-alert`, `morning-routine`, `wifi-home`, `headphones-music`, `night-mode`, `notification-forward`, `daily-counter`, `webhook`, `quick-menu`, `arrive-home`, `share-link`.

## Tetikleyiciler (listener'lar)

| Tetikleyici | Ne zaman | `event` |
|---|---|---|
| `on.manual()` | Uygulamadan, ana ekran kısayolundan, bağlantıdan | `{ type }` |
| `on.time("07:30", { days: ["mon", …] })` | Her gün / seçili günlerde | `{ type, at }` |
| `on.interval(30)` | N dakikada bir (en az 15) | `{ type, minutes }` |
| `on.cron("30 8 * * mon-fri")` | Cron zamanlaması (yerel saat) | `{ type, expr }` |
| `on.battery({ below: 20 })` / `({ above: 80 })` | Pil eşiği geçilince | `{ type, level }` |
| `on.charging("connected" \| "disconnected")` | Şarj takılınca / çıkınca | `{ type, event }` |
| `on.wifi("connected", { ssid? })` | Wi-Fi bağlanınca / kopunca | `{ type, event, ssid }` |
| `on.bluetooth("connected", { device? })` | Bluetooth cihazı | `{ type, event, device }` |
| `on.headphones("plugged" \| "unplugged")` | Kablolu/BT/USB kulaklık | `{ type, event }` |
| `on.screen("on" \| "off" \| "unlocked")` | Ekran olayları | `{ type, event }` |
| `on.boot()` | Telefon açılınca | `{ type }` |
| `on.notification({ app?, contains? })` | Bildirim gelince | `{ type, app, title, text }` |
| `on.webhook("isim")` | Dışarıdan HTTP isteği gelince | `{ type, hook, body, json, method, query, headers, source }` |
| `on.location({ lat, lng, radius?, name? }, "enter" \| "exit")` | Bölgeye girince / çıkınca (radius 100-10000 m, varsayılan 150) | `{ type, event, name, lat, lng }` |
| `on.share({ types?: ["text", "url", "image", "file"] })` | Başka uygulamadan Paylaş → **Kısayolla çalıştır** | `{ type, text, url, subject, mimeType, files }` |

Elle çalıştırmada `event.via` nereden başlatıldığını söyler: `"app"`, `"widget"`, `"tile"`, `"homescreen"`,
`"link"` veya `"shortcut"` (`runShortcut` ile; o zaman `event.input` ve `event.caller` de dolu).

`triggers` verilmezse kısayol yalnızca elle çalışır.

### Cron

`on.cron("dakika saat ayın-günü ay haftanın-günü")`, Unix cron ile aynı şekilde çalışır: `*`, `1-5`, `1,15`,
`*/15`, `9-18/2`, ay/gün adları (`jan`, `mon`; haftanın günü için 0 ve 7 pazar) ve `@hourly`, `@daily`,
`@weekly`, `@monthly`, `@yearly`. İki gün alanı da kısıtlıysa biri tutması yeter (klasik cron kuralı).
Derleyici ifadeyi doğrular; telefon her seferinde bir sonraki zamanı hesaplayıp tam zamanlı alarm kurar.

```ts
on.cron("*/15 9-18 * * mon-fri")  // hafta içi 09:00-18:45 arası 15 dakikada bir
on.cron("0 9 1 * *")              // her ayın 1'i 09:00
```

### Webhook

`on.webhook("kapi-zili")` iki yoldan tetiklenir; ikisi de uygulamada **Ayarlar → Webhook**'tan açılıp kapatılır,
kısayolun ayrıntı ekranında hazır adresler (ve kopyalanabilir `curl` komutu) görünür.

| Yol | Adres | Ne zaman |
|---|---|---|
| Yerel sunucu | `POST http://<telefon-ip>:8787/hook/kapi-zili?token=<anahtar>` | Aynı Wi-Fi'den (Home Assistant, bilgisayar). Port ve anahtar değiştirilebilir. |
| Aktarıcı | `POST <sunucu>/<gizli-önek>-kapi-zili` | İnternetin her yerinden. Sunucu: `https://ntfy.sh`, kendi ntfy'ın ya da `npx android-shortcut relay`. |

```ts
export default shortcut({
  name: "Kapı zili",
  triggers: [on.webhook("kapi-zili")],
  run(event) {
    notify("🔔", `${event.json?.kim ?? "Biri"} kapıda`); // event.body ham metin, event.json ayrıştırılmış JSON
    return { kapi: "açıldı" }; // yerel istekte HTTP yanıtı olur
  },
});
```

```bash
curl -d '{"kim":"Ali"}' 'http://192.168.1.20:8787/hook/kapi-zili?token=...'
curl -d '{"kim":"Ali"}' https://ntfy.sh/<gizli-önek>-kapi-zili
```

**Yanıt:** yerel sunucuya gelen istek, dinleyen tek bir kısayol varsa onun bitmesini (en çok 25 sn) bekler ve
`run()`'ın döndürdüğü değeri yanıt olarak gönderir: metin → `text/plain`, diğer değerler → JSON, hiçbir şey →
`{"ok":true}`, `{ status?, body?, headers? }` → tam kontrol. Hata olursa 500 ve hata mesajı döner. Beklemeden
yanıt için `?async=1` ekle (202). Aktarıcı (ntfy) tek yönlü olduğu için orada yanıt yoktur.

Aktarıcıyı kendin barındırmak için: `npx android-shortcut relay --port 8080 --token gizli` (ya da
`import { createRelayServer } from "android-shortcut/relay"`). ntfy'ın JSON akışı protokolünü konuşur; telefon
`GET /<konular>/json?since=<son-id>` ile bağlanır, kopukluktan sonra kaçırdığı mesajları (12 saate kadar) alır.

Güvenlik: yerel sunucu anahtar ister; ntfy.sh herkese açıktır, konuyu bilen mesaj gönderebilir, bu yüzden gizli
öneki paylaşma. Hassas işler için kendi aktarıcını `--token` ile çalıştır. Dinleyicinin arka planda kapanmaması
için uygulama pil optimizasyonundan muafiyet ister.

## Eylemler

```
notify(başlık, metin?, { id?, silent? })   toast(metin)        vibrate(ms?)       speak(metin, { lang? })
openUrl(url)   openApp("com.spotify.music")   share(metin)   flashlight(true | false | "toggle")
http.get(url, { headers? })   http.post(url, gövde)   http.request({ method, url, headers, body })
device.batteryLevel() .isCharging() .isOnline() .isWifiConnected() .wifiSsid() .isScreenOn()
       .isHeadphonesConnected() .model() .androidVersion()
volume.get("media") / volume.set("media", 40)   ringer.set("vibrate")   dnd.set(true)   brightness.set(30)
clipboard.get() / clipboard.set(metin)   storage.get(k, varsayılan) / storage.set(k, v) / storage.remove(k)
date.now() .format("HH:mm") .hour() .minute() .weekday()   wait(ms)   log(...)
await location.current()  → { lat, lng, accuracy } | null
intent.start({ action, data?, package?, extras? })   intent.broadcast({...})   settings.open("wifi")
```

Tam liste: `npx android-shortcut api`.

### Kullanıcıyla etkileşim

```ts
const secim = await chooseFromMenu("Ne yapalım?", ["Işıkları aç", "Kapıyı kilitle"]); // seçilen veya null
const not = await askForInput("Not", { type: "multiline", default: "" });              // metin veya null
const adet = await askForInput("Kaç tane?", { type: "number" });                       // sayı veya null
if (await confirm("Emin misin?")) await alert("Tamam!", "Bitti");
const sonuc = await runShortcut("Başka kısayol", { veri: 1 }); // onun event.input'u; dönüş değerini verir
```

Uygulama açıksa (ya da widget, kutucuk, ana ekran kısayolundan başlatıldıysa) iletişim kutusu hemen açılır.
Arka planda (tetikleyiciyle) çalışırken de, "Diğer uygulamaların üzerinde göster" izni bir kez verildiyse
(Ayarlar → Arka planda açma) sormadan açılır; bu izin yoksa Android buna izin vermediği için bir bildirim çıkar,
dokununca soru açılır. 5 dakika içinde yanıtlanmazsa vazgeçilmiş sayılır (`null`, `confirm` için `false`).

## Ortam değişkenleri

Uygulamada **Ayarlar → Ortam değişkenleri**'nden bir kez tanımlanır, bütün kısayollar okuyabilir.
"Gizli" işaretlenenler Android Keystore ile şifreli saklanır ve listede görünmez.

```ts
const url = env.get("EV_ASISTANI_URL") ?? "http://192.168.1.5:8123"; // tanımlı değilse null
```

Ad sabit bir metin olmalı; derleyici okunan adları kısayola yazar. Kısayolun ayrıntılarındaki **Erişim**
bölümünde her değişken görünür ve tek tek kapatılabilir (kapalıysa `null` döner).

## Yapay zekâ

`ai.run` ve `ai.ask`, OpenAI uyumlu her API ile çalışır: varsayılan **OpenRouter** (tek anahtarla
yüzlerce model), ayrıca OpenAI, Ollama, LM Studio vb. Adres, anahtar ve varsayılan model uygulamada
**Ayarlar → Yapay zekâ**'dan girilir; anahtar şifreli saklanır.

```ts
const cevap = await ai.ask("Bugün ne giysem? Hava 12°C, yağmurlu.");

// Araç kullanımı: model listelediğin eylemleri gerektiği kadar çağırır, sonra yanıt verir.
const not = ai.tool<{ metin: string }>({
  name: "not_ekle",
  description: "Not defterine not ekler",
  parameters: { metin: "string" },        // kısa biçim ya da tam JSON Schema
  run: (a) => { storage.set("son-not", a.metin); return { tamam: true }; },
});

const sonuc = await ai.run({
  system: "Telefon asistanısın, kısa yanıt ver.",
  prompt: "Pilim kaç? %20'nin altındaysa ekranı kıs ve bana bildirim gönder.",
  tools: ["device.batteryLevel", "brightness.set", "notify", not],
  model: "sağlayıcı/model-adı",           // isteğe bağlı; yoksa ayarlardaki model
  maxSteps: 6,                             // en fazla model turu (varsayılan 8)
});

const veri = await ai.run({ prompt: "3 film öner", json: true }); // JSON nesnesi döner
```

Diğer seçenekler: `messages` (sohbet geçmişi), `temperature`, `maxTokens`, ve tek çağrı için
`baseUrl` / `apiKey` (ör. `apiKey: env.get("OPENAI_KEY")`).

Model'e verilebilecek yerleşik eylemler: `notify`, `toast`, `vibrate`, `speak`, `openUrl`, `openApp`,
`flashlight`, `clipboard.get`, `clipboard.set`, `http.get`, `http.post`, `device.batteryLevel`,
`device.isCharging`, `device.isOnline`, `device.wifiSsid`, `device.model`, `location.current`,
`volume.get`, `volume.set`, `ringer.set`, `dnd.set`, `brightness.set`, `storage.get`, `storage.set`,
`date.format`, `runShortcut`, `chooseFromMenu`, `askForInput`, `confirm`.

Hangi eylemleri vereceğini sen seçersin: `tools` dizisinde olmayan bir eylemi model kullanamaz.
Kısayolu eklemek onay sayılır, ayrıca sorulmaz. Kısayolun ayrıntılarındaki **Erişim** bölümünden her
eylemi tek tek kapatabilirsin; kapalı eylem modele hiç gösterilmez. Modelin her araç çağrısı çalışma
günlüğüne yazılır.

## Desteklenen TypeScript

`const`/`let`, `if/else`, `switch`, `for`, `for…of`, `while`, `do…while`, `break/continue`, `return`,
`try/catch/finally`, `throw`, şablon metinler, nesne/dizi parçalama, `?.` ve `??`, `async/await`,
`function` tanımları (üst düzeyde ve iç içe, özyineleme dahil), arrow function'lar ve closure'lar
(varsayılan ve parçalanmış parametreler dahil), fonksiyonları değer olarak geçirme, `map`/`filter`/`forEach`/
`find`/`findIndex`/`some`/`every`/`reduce`/`flatMap`/`sort((a, b) => …)`, üst düzey sabitler, `Math.*`,
`JSON.*`, metin ve dizi metotları (`split`, `includes`, `push`, `join`, `slice`, `toFixed`…).

Bilinçli olarak **desteklenmeyenler** (derleyici açık bir hata verir): `...rest`/spread, sınıflar, `this`,
`new`, RegExp, generator'lar, başka paketlerden import.

## Programatik kullanım

```ts
import { compile } from "android-shortcut/compiler";

const result = compile(source);
if (result.ok) console.log(result.shortcut);          // ShortcutFile (JSON)
else for (const e of result.errors) console.log(`${e.line}:${e.column} ${e.message}`);
```

`dist/compiler.global.js` tarayıcıda/WebView'de çalışan bağımsız pakettir (`AndroidShortcutCompiler.compile`).
Android uygulaması tam olarak bu dosyayı kullanır, yani CLI ile telefon aynı derleyiciyi çalıştırır.

## Dosya biçimi

`*.shortcut.json` (format `android-shortcut`, `version: 1`): `name`, `icon`, `color`, `triggers`,
`actions` (deyim ağacı), `functions`, `permissions` (derleyicinin hesapladığı Android yetenekleri) ve
isteğe bağlı `source` (telefonda tekrar düzenleyebilmek için). Tipler: `import type { ShortcutFile } from "android-shortcut/ir"`.

## Lisans

MIT
