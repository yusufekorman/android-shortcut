// @template morning-routine — Hafta içi sabah: hava durumu, ses ayarı ve sesli özet
import { shortcut, on, notify, speak, volume, http, date, log } from "android-shortcut";

// İstanbul (open-meteo, API anahtarı gerekmez)
const ENLEM = 41.01;
const BOYLAM = 28.97;

export default shortcut({
  name: "__NAME__",
  icon: "sun",
  color: "#FF9500",
  triggers: [on.time("07:30", { days: ["mon", "tue", "wed", "thu", "fri"] }), on.manual()],

  async run() {
    volume.set("media", 40);

    let ozet = `Günaydın! Saat ${date.format("HH:mm")}.`;
    try {
      const res = await http.get(
        `https://api.open-meteo.com/v1/forecast?latitude=${ENLEM}&longitude=${BOYLAM}&current=temperature_2m,precipitation`,
      );
      if (res.ok) {
        const sicaklik = Math.round(res.json.current.temperature_2m);
        const yagis = res.json.current.precipitation;
        ozet += ` Hava ${sicaklik} derece.`;
        if (yagis > 0) ozet += " Şemsiyeni almayı unutma.";
      }
    } catch (e) {
      log("Hava durumu alınamadı", e);
    }

    notify("Günaydın ☀️", ozet);
    speak(ozet, { lang: "tr-TR" });
  },
});
