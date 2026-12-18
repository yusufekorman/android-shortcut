// @template wifi-home — Ev Wi-Fi'sine bağlanınca/ayrılınca telefonu ayarlar
import { shortcut, on, notify, ringer, volume } from "android-shortcut";

const EV_AGI = "EvWifi";

export default shortcut({
  name: "__NAME__",
  icon: "home",
  color: "#34C759",
  triggers: [on.wifi("connected", { ssid: EV_AGI }), on.wifi("disconnected")],

  run(event) {
    if (event.type !== "wifi") return;

    if (event.ssid === EV_AGI) {
      ringer.set("normal");
      volume.set("ring", 70);
      notify("Evdesin 🏠", "Zil sesi açıldı");
    } else {
      ringer.set("vibrate");
      notify("Evden çıktın", "Telefon titreşime alındı");
    }
  },
});
