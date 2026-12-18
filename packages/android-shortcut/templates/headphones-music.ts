// @template headphones-music — Kulaklık takılınca müzik uygulamasını açar, ses seviyesini ayarlar
import { shortcut, on, openApp, volume, toast, date } from "android-shortcut";

const MUZIK_UYGULAMASI = "com.spotify.music";

export default shortcut({
  name: "__NAME__",
  icon: "headphones",
  color: "#1DB954",
  triggers: [on.headphones("plugged")],

  run() {
    // Gece saatlerinde daha kısık başla
    const saat = date.hour();
    const seviye = saat >= 22 || saat < 7 ? 20 : 45;
    volume.set("media", seviye);
    openApp(MUZIK_UYGULAMASI);
    toast(`Ses %${seviye}`);
  },
});
