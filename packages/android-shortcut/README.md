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

Şablonlar: `blank`, `battery-alert`, `morning-routine`, `wifi-home`, `headphones-music`, `night-mode`, `notification-forward`, `daily-counter`, `webhook`.

## Tetikleyiciler (listener'lar)

| Tetikleyici | Ne zaman | `event` |
|---|---|---|
| `on.manual()` | Uygulamadan, ana ekran kısayolundan, bağlantıdan | `{ type }` |
| `on.time("07:30", { days: ["mon", …] })` | Her gün / seçili günlerde | `{ type, at }` |
| `on.interval(30)` | N dakikada bir (en az 15) | `{ type, minutes }` |
| `on.battery({ below: 20 })` / `({ above: 80 })` | Pil eşiği geçilince | `{ type, level }` |
| `on.charging("connected" \| "disconnected")` | Şarj takılınca / çıkınca | `{ type, event }` |
| `on.wifi("connected", { ssid? })` | Wi-Fi bağlanınca / kopunca | `{ type, event, ssid }` |
| `on.bluetooth("connected", { device? })` | Bluetooth cihazı | `{ type, event, device }` |
| `on.headphones("plugged" \| "unplugged")` | Kablolu/BT/USB kulaklık | `{ type, event }` |
| `on.screen("on" \| "off" \| "unlocked")` | Ekran olayları | `{ type, event }` |
| `on.boot()` | Telefon açılınca | `{ type }` |
| `on.notification({ app?, contains? })` | Bildirim gelince | `{ type, app, title, text }` |
| `on.webhook("isim")` | Dışarıdan HTTP isteği gelince | `{ type, hook, body, json, method, query, headers, source }` |

`triggers` verilmezse kısayol yalnızca elle çalışır.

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
  },
});
```

```bash
curl -d '{"kim":"Ali"}' 'http://192.168.1.20:8787/hook/kapi-zili?token=...'
curl -d '{"kim":"Ali"}' https://ntfy.sh/<gizli-önek>-kapi-zili
```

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
intent.start({ action, data?, package?, extras? })   intent.broadcast({...})   settings.open("wifi")
```

Tam liste: `npx android-shortcut api`.

## Desteklenen TypeScript

`const`/`let`, `if/else`, `switch`, `for`, `for…of`, `while`, `do…while`, `break/continue`, `return`,
`try/catch/finally`, `throw`, şablon metinler, nesne/dizi parçalama, `?.` ve `??`, `async/await`,
üst düzey `function` tanımları (özyineleme dahil), üst düzey sabitler, `Math.*`, `JSON.*`, metin ve dizi
metotları (`split`, `includes`, `push`, `join`, `slice`, `toFixed`…).

Bilinçli olarak **desteklenmeyenler** (derleyici açık bir hata verir): iç içe/arrow fonksiyonlar ve
callback alan metotlar (`map`, `filter` → `for…of` kullan), sınıflar, `new`, RegExp, başka paketlerden import.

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
