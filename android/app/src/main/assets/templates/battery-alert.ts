// @template battery-alert — Pil belirli seviyenin altına inince uyarır (tekrar etmeden)
import { shortcut, on, notify, vibrate, speak, device, storage } from "android-shortcut";

const ESIK = 20;

export default shortcut({
  name: "__NAME__",
  icon: "battery",
  color: "#FF3B30",
  triggers: [on.battery({ below: ESIK }), on.charging("connected")],

  run(event) {
    // Şarja takılınca uyarı durumunu sıfırla
    if (event.type === "charging") {
      storage.set("pil-uyarildi", false);
      return;
    }

    const seviye = device.batteryLevel();
    if (device.isCharging() || storage.get("pil-uyarildi", false)) return;

    notify("Pil azalıyor", `Pil %${seviye}. Şarja takmayı unutma!`);
    vibrate(500);
    if (seviye <= 10) speak(`Pil yüzde ${seviye}`);
    storage.set("pil-uyarildi", true);
  },
});
