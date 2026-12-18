# Android Shortcut

TypeScript ile yazılan otomasyonları — **tetikleyiciler (listener'lar), koşullar ve eylemler** — iOS Kısayollar
benzeri, yerel olarak çalışan Android kısayollarına çeviren uygulama ve npm paketi. Yalnızca Android içindir.

```ts
import { shortcut, on, notify, ringer, volume } from "android-shortcut";

export default shortcut({
  name: "Eve gelince",
  icon: "home",
  color: "#34C759",
  triggers: [on.wifi("connected", { ssid: "EvWifi" }), on.wifi("disconnected")],

  run(event) {
    if (event.type !== "wifi") return;
    if (event.ssid === "EvWifi") {
      ringer.set("normal");
      volume.set("ring", 70);
      notify("Evdesin 🏠", "Zil sesi açıldı");
    } else {
      ringer.set("vibrate");
    }
  },
});
```

## Parçalar

| Klasör | Ne |
|---|---|
| [`packages/android-shortcut`](packages/android-shortcut) | npm paketi: tipli DSL, TS → JSON derleyici, CLI (`init`, `new`, `build`, `check`, `link --qr`), şablonlar |
| [`android`](android) | Android uygulaması (Kotlin + Jetpack Compose): editör, derleyici, yorumlayıcı, tetikleyiciler |
| [`specs`](specs) | Ürün spesifikasyonu (akışlar, ekran durumları, kapsam) |

## Nasıl çalışır

```
 shortcuts/pil.ts ──► derleyici (@babel/parser) ──► pil.shortcut.json ──► Android yorumlayıcısı
  (TypeScript)          aynı paket: CLI + uygulama     (eylem ağacı / IR)      (Kotlin, yerel API'ler)
                                                             ▲
                       ashortcut://import?z=1&d=…  ──────────┘  (bağlantı / QR / dosya ile aktarım)
```

1. **Derleyici** TypeScript'i çalıştırmaz; sözdizimi ağacını iOS Kısayollar'daki gibi bir **eylem ağacına**
   (değişkenler, `if`, döngüler, `try/catch`, fonksiyonlar, eylem çağrıları) çevirir. Bilinmeyen fonksiyonlar,
   yanlış argüman sayıları, tanımsız değişkenler, `const`'a atama gibi hatalar derleme anında satır:sütun ile bildirilir.
   Gereken Android izinlerini de hesaplar.
2. **Android uygulaması** aynı derleyiciyi (`assets/compiler.js`) ekran dışı bir WebView'de çalıştırır; böylece
   kodu telefonda da yazıp derleyebilirsin. Ortaya çıkan JSON, Kotlin'deki bir yorumlayıcıda çalışır. Yorumlayıcının
   davranışı, aynı test programının gerçek JavaScript çıktısıyla birebir karşılaştırılarak test edilir.
3. **Tetikleyiciler**: saat → tam zamanlı alarm; aralık → WorkManager; pil/şarj/Wi-Fi/Bluetooth/kulaklık/ekran →
   ön plan dinleyici servisi; bildirim → NotificationListenerService; açılış → BOOT_COMPLETED.
   Elle çalışan kısayollar ana ekrana sabitlenebilir ve uygulama simgesine uzun basınca görünür.

## Uygulama

- **Kısayollar** ızgarası (dokun → çalıştır) ve **Otomasyonlar** (aç/kapat), çalışma günlüğü.
- **Editör**: sözdizimi renklendirme, satır numaraları, hata satırına atlama, otomatik girinti, sembol çubuğu, 14 şablon.
- **Hızlı erişim**: ana ekran widget'ı (seçilen kısayollar), 3 Hızlı Ayarlar kutucuğu, Paylaş menüsünde
  "Kısayolla çalıştır" (`on.share`), kısayolların birbirini çağırması (`runShortcut`).
- **Etkileşim**: `chooseFromMenu`, `askForInput`, `confirm`, `alert` iletişim kutuları.
- **Webhook**: yerel HTTP sunucusu (kısayolun dönüş değeri HTTP yanıtı olur) ve ntfy uyumlu aktarıcı.
- **Konum**: `on.location` (Google Play Hizmetleri geofence) ve `location.current()`.
- **Cron**: `on.cron("30 8 * * mon-fri")`, tam zamanlı alarmlarla.
- **Ortam değişkenleri**: Ayarlar'da bir kez tanımla, `env.get("AD")` ile oku; gizliler Keystore ile şifreli.
- **Yapay zekâ**: `ai.ask` / `ai.run`, OpenRouter veya OpenAI uyumlu herhangi bir API; model, seçtiğin
  telefon eylemlerini ve kodda yazdığın araçları kendisi çağırabilir (tool use). Her eylem kısayol başına kapatılabilir.
- **Detay**: tetikleyiciler, eksik izinler için tek dokunuşla "İzin ver", eylemlerin blok görünümü, son çalışmalar.
- **İçe aktarma**: `ashortcut://import?...` bağlantısı, QR kodu veya `.shortcut.json` dosyası; önizleme + onay.
- Arka planda başarısız olan kısayollar satır numarasıyla bildirim gönderir.

Derleme (Android SDK ve JDK 17+ gerekir):

```bash
cd android
./gradlew assembleStandardRelease   # app/build/outputs/apk/standard/release/app-standard-release.apk
./gradlew testStandardDebugUnitTest # yorumlayıcı, paylaşım bağlantısı ve zamanlama testleri
```

İki sürüm var:

| Sürüm | Paket | Fark |
|---|---|---|
| `standard` | `dev.androidshortcut` | Dosya yöneticisinden kurulabilir. `on.notification` tetikleyicisi **yok**. |
| `full` | `dev.androidshortcut.full` | Her şey dahil. Bildirim dinleyicisi içerdiği için Google Play Protect, dosyadan kurulumu "dolandırıcılık riski" diyerek engeller; `adb install` ile kurulur. |

minSdk 26 (Android 8.0), targetSdk 35.

## npm paketi

```bash
npx android-shortcut init kisayollarim && cd kisayollarim && npm install
npx android-shortcut new "Pil uyarısı" --template battery-alert
npm run build
npx android-shortcut link shortcuts/pil-uyarisi.ts --qr   # telefon kamerasıyla okut
```

Ayrıntılar: [packages/android-shortcut/README.md](packages/android-shortcut/README.md).

### Geliştirme

```bash
cd packages/android-shortcut
npm install
npm test               # derleyici testleri (vitest)
npm run typecheck      # paket + şablonlar
npm run fixtures       # paketi derler, compiler.js + şablonları Android assets'e,
                       # test fikstürlerini Android testlerine kopyalar
```

Derleyici veya şablonlar değiştiğinde `npm run fixtures` çalıştırıp `android/app/src/main/assets` değişikliklerini
de commit et (CI bunu kontrol eder).

### Yayımlama

1. `packages/android-shortcut/package.json` içindeki `version` alanını artır.
2. GitHub deposuna `NPM_TOKEN` gizli anahtarını ekle (npm → Access Tokens → Automation).
3. `git tag v0.1.0 && git push origin v0.1.0` → `publish.yml` testleri çalıştırıp paketi yayımlar.

Elle yayımlamak için: `cd packages/android-shortcut && npm login && npm publish`.

## Sınırlamalar

- Android 10+ arka plandan uygulama açmayı kısıtlar. "Diğer uygulamaların üzerinde göster" izni bir kez verilirse
  (Ayarlar → Arka planda açma) tetikleyiciyle çalışan kısayollar uygulama, bağlantı ve soruları sormadan açar;
  izin yoksa Android buna izin vermediği için dokunulabilir bir bildirim gösterilir.
- Wi-Fi adı (SSID) için konum izni gerekir. Bazı üreticiler (Xiaomi, Huawei vb.) arka plan servislerini kapatabilir;
  pil optimizasyonundan muaf tutmak gerekebilir.
- Sınıflar, `...spread` ve RegExp desteklenmez (derleyici alternatifini söyler).
- Konum tetikleyicisi Google Play Hizmetleri ister ve "Konuma her zaman erişim" izni gerekir. Android bölge
  geçişlerini pil tasarrufu için birkaç dakika gecikmeyle bildirebilir; 100 m'den küçük yarıçap desteklenmez.
- Webhook (`on.webhook`) için yerel sunucu yalnızca aynı ağdan erişilebilir; internetten erişim aktarıcı (ntfy / `npx android-shortcut relay`) ile olur. FCM push yok.
- SMS ve NFC tetikleyicileri henüz yok.

## Lisans

MIT
