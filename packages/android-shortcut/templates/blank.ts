// @template blank — Boş kısayol: elle çalıştırılır, bildirim gösterir
import { shortcut, on, notify, toast, date } from "android-shortcut";

export default shortcut({
  name: "__NAME__",
  icon: "bolt",
  color: "#5856D6",
  triggers: [on.manual()],

  run() {
    const saat = date.format("HH:mm");
    notify("__NAME__", `Kısayol ${saat} itibarıyla çalıştı`);
    toast("Merhaba 👋");
  },
});
