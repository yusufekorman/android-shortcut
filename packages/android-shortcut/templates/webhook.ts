// @template webhook — Dışarıdan çağrılan webhook ile çalışır (Home Assistant, GitHub, IFTTT, curl...)
import { shortcut, on, notify, vibrate, log, device } from "android-shortcut";

// Uygulamada bu kısayolun ayrıntılarında çağırma adresleri görünür:
//   aynı Wi-Fi: POST http://<telefon-ip>:8787/hook/kapi-zili?token=...
//   her yerden: POST https://ntfy.sh/<gizli>-kapi-zili
export default shortcut({
  name: "__NAME__",
  icon: "bell",
  color: "#FF9500",
  triggers: [on.webhook("kapi-zili")],

  run(event) {
    // event.body: gelen metin, event.json: JSON ise ayrıştırılmış hali
    const kim = event.json?.kim ?? "Biri";
    notify("🔔 Kapı", `${kim} kapıda`);
    vibrate(600);
    log("webhook", event.source, event.body);

    // Yerel sunucudan gelen isteğe yanıt olarak döner (aktarıcıda yanıt yok):
    // bir metin, bir nesne (JSON) ya da { status, body, headers }.
    return { status: 200, body: { tamam: true, pil: device.batteryLevel() } };
  },
});
