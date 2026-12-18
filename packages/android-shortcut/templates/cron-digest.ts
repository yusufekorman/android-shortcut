// @template cron-digest — Cron ile hafta içi özet: web'den veri al, yapay zekâya özetlet, bildir
import { shortcut, on, ai, http, env, notify } from "android-shortcut";

export default shortcut({
  name: "__NAME__",
  icon: "alarm",
  color: "#FF9500",
  // dakika saat gün ay haftanın-günü → hafta içi her gün 08:30
  triggers: [on.cron("30 8 * * mon-fri"), on.manual()],

  async run() {
    // Ayarlar → Ortam değişkenleri'nde HABER_URL tanımla (yoksa varsayılan kullanılır)
    const url = env.get("HABER_URL") ?? "https://hnrss.org/frontpage.jsonfeed";
    const res = await http.get(url);
    if (!res.ok) {
      notify("Özet alınamadı", `HTTP ${res.status}`);
      return;
    }

    const ozet = await ai.ask(`Şu içerikteki en önemli 3 başlığı Türkçe, madde madde ve kısa özetle:\n\n${res.body.slice(0, 12000)}`, {
      system: "Kısa ve net yaz.",
    });
    notify("Günün özeti", ozet);
  },
});
