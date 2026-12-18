# Android Shortcut — TypeScript → Android otomasyonları

Kullanıcı (veya geliştirici) TypeScript ile bir otomasyon yazar: **tetikleyiciler (listener)**,
**koşullar** (if/else, döngüler, değişkenler) ve **eylemler** (bildirim, el feneri, HTTP, ...).
Kod, iOS Kısayollar'daki gibi bir **eylem ağacına (JSON IR)** derlenir ve Android'de yerel olarak çalıştırılır.

Bileşenler:

1. `android-shortcut` npm paketi — tipli DSL, derleyici (TS → JSON), CLI (`init`, `new`, `build`, `check`, `link`).
2. Android uygulaması (Kotlin + Jetpack Compose) — aynı derleyiciyi gömülü çalıştırır, kısayolları saklar,
   tetikleyicileri dinler ve eylem ağacını yorumlar.

## User Flow

1. Giriş noktası: Uygulama açılır → "Kısayollarım" listesi.
2. Akış A (uygulamada yazma): `+` → editör şablonla dolu açılır → kullanıcı TS kodunu düzenler →
   "Derle ve Kaydet" → derleme hataları satır/sütun ile gösterilir → başarılıysa listeye eklenir.
3. Akış B (bilgisayarda yazma): `npx android-shortcut new pil-uyarisi` → VS Code'da tip desteğiyle yazılır →
   `npx android-shortcut build` → `.shortcut.json` dosyası veya `ashortcut://import?d=...` linki →
   telefonda link/dosya açılır → içe aktarma onayı → listeye eklenir.
4. Akış C (çalıştırma): Listeden ▶ ile elle çalıştır, ana ekrana sabitle (pinned shortcut) veya
   tetikleyici (saat, pil, şarj, Wi-Fi, Bluetooth, kulaklık, ekran, açılış, aralık) olduğunda otomatik çalışır.
5. Başarı durumu: Kısayol çalışır, son çalışma zamanı ve çıktısı "Günlük" bölümünde görünür.

## Screen States

### Liste ekranı
- Loading: Depodan okunurken ortada `CircularProgressIndicator`.
- Empty: "Henüz kısayol yok" + "Şablondan oluştur" butonu.
- Error: Depo okunamazsa hata metni + "Tekrar dene".
- Success: Kartlar (ikon/renk, ad, tetikleyici özeti, aktif/pasif anahtarı, ▶ çalıştır).

### Editör ekranı
- Loading: Derleyici (gömülü JS motoru) hazırlanırken "Derleyici yükleniyor…" + buton pasif.
- Empty: Boş editör yerine her zaman şablon kodu açılır; kod tamamen silinirse "Kod boş" uyarısı.
- Error: Derleme hataları listesi (satır:sütun + mesaj); kaydetme engellenir.
- Success: "Kaydedildi" snackbar → listeye dönüş.

### Detay ekranı
- Loading: Kısayol yüklenirken progress.
- Empty: Hiç çalışma kaydı yoksa "Henüz çalıştırılmadı".
- Error: Kısayol bulunamazsa "Kısayol silinmiş" + geri.
- Success: Eylem ağacı (iOS Kısayollar benzeri blok görünümü), tetikleyiciler, eksik izinler, son çalışma günlüğü.

### İçe aktarma ekranı (deep link)
- Loading: Link çözülürken progress.
- Empty: Linkte veri yoksa "Geçersiz bağlantı".
- Error: JSON şeması/sürümü uyumsuzsa hata metni.
- Success: Önizleme + "İçe aktar" butonu.

## Entry Points
- Navigation: Liste → Editör (yeni/düzenle), Liste → Detay, Detay → Editör.
- Deep link: var — `ashortcut://import?d=<base64url(JSON)>` (içe aktarma), `ashortcut://run/<id>` (çalıştırma; pinned shortcut da bunu kullanır).
- Dosya: `.shortcut.json` için "Birlikte aç" (ACTION_VIEW, `application/json`).

## Data Needs
| Bilgi | Kaynak | Zorunlu mu |
|---|---|---|
| Kısayol tanımları (kaynak TS + derlenmiş JSON) | Cihaz — uygulama içi dosya deposu | Evet |
| Etkin/pasif durumu | Cihaz — depo | Evet |
| Çalışma günlüğü (son 50) | Cihaz — depo | Hayır |
| Pil / şarj / ağ / Bluetooth / kulaklık durumu | Cihaz — sistem yayınları | Tetikleyiciye göre |
| İzinler (bildirim, Bluetooth, konum yok) | Cihaz — runtime izinleri | Eyleme göre |

## Out of Scope (v0.1)
- Konum (geofence), SMS, arama, NFC tetikleyicileri.
- Başka bir kısayolu çağırma (`runShortcut`), closure / arrow function'lar (v0.2). Üst düzey `function` tanımları desteklenir.
- Root / erişilebilirlik servisi gerektiren eylemler (başka uygulamada tıklama vb.).
- Görsel (sürükle-bırak) editör; yalnızca blok önizleme var.
- Play Store yayını, bulut senkronizasyonu.
