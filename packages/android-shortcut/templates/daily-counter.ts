// @template daily-counter — Ana ekrandan dokundukça sayar (su içme, sigara bırakma...), gün değişince sıfırlar
import { shortcut, on, notify, storage, date, vibrate } from "android-shortcut";

const HEDEF = 8;

function mesaj(sayi: number): string {
  if (sayi >= HEDEF) return "Hedefe ulaştın! 🎉";
  return `${HEDEF - sayi} bardak kaldı`;
}

export default shortcut({
  name: "__NAME__",
  icon: "star",
  color: "#00C7BE",

  run() {
    const bugun = date.format("yyyy-MM-dd");
    let sayi = 0;
    if (storage.get("sayac-gun") === bugun) sayi = storage.get("sayac", 0);
    sayi++;
    storage.set("sayac", sayi);
    storage.set("sayac-gun", bugun);

    switch (date.weekday()) {
      case "sat":
      case "sun":
        notify(`Hafta sonu: ${sayi}. bardak`, mesaj(sayi));
        break;
      default:
        notify(`${sayi}. bardak`, mesaj(sayi));
    }
    vibrate(80);
  },
});
