// @template quick-menu — Menüden seç, girdi iste, başka kısayolu çalıştır (Hızlı Ayarlar / widget için ideal)
import { shortcut, chooseFromMenu, askForInput, confirm, alert, runShortcut, notify, storage, date } from "android-shortcut";

type Note = { text: string; at: string };

export default shortcut({
  name: "__NAME__",
  icon: "star",
  color: "#5856D6",

  async run() {
    const notes = storage.get<Note[]>("notlar", []);
    const choice = await chooseFromMenu("Ne yapalım?", ["Not ekle", "Notları göster", "Notları temizle"]);
    if (choice === null) return; // vazgeçildi

    if (choice === "Not ekle") {
      const text = await askForInput("Not", { type: "multiline", placeholder: "Aklındakini yaz…" });
      if (!text) return;
      notes.push({ text, at: date.format("dd.MM.yyyy HH:mm") });
      storage.set("notlar", notes);
      notify("Not eklendi", text);
    } else if (choice === "Notları göster") {
      const lines = notes.map((n, i) => `${i + 1}. ${n.text}`);
      await alert(lines.length > 0 ? lines.join("\n") : "Henüz not yok", `${notes.length} not`);
    } else if (await confirm(`${notes.length} not silinsin mi?`, "Temizle")) {
      storage.set("notlar", []);
    }

    // Başka bir kısayolu çağırmak için (adıyla):
    // const sonuc = await runShortcut("Pil uyarısı", { kaynak: "menü" });
  },
});
