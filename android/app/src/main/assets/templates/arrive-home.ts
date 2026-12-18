// @template arrive-home — Eve yaklaşınca (konum) Wi-Fi'yi kontrol et ve hoş geldin bildirimi göster
import { shortcut, on, notify, device, volume } from "android-shortcut";

// Koordinatları haritadan kopyala (Google Haritalar'da bir noktaya uzun bas).
const HOME = { lat: 41.0082, lng: 28.9784, radius: 200, name: "Ev" };

export default shortcut({
  name: "__NAME__",
  icon: "home",
  color: "#34C759",
  triggers: [on.location(HOME, "enter")],

  run(event) {
    volume.set("ring", 80);
    const wifi = device.isWifiConnected() ? "Wi-Fi bağlı" : "Wi-Fi henüz bağlanmadı";
    notify(`${event.name ?? "Ev"}: hoş geldin 🏠`, wifi);
  },
});
