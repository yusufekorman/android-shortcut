// @template night-mode — Gece 23:00'te Rahatsız Etmeyin + düşük parlaklık, sabah geri al
import { shortcut, on, dnd, brightness, notify, date } from "android-shortcut";

export default shortcut({
  name: "__NAME__",
  icon: "moon",
  color: "#1C1C1E",
  triggers: [on.time("23:00"), on.time("07:00")],

  run() {
    const gece = date.hour() >= 22 || date.hour() < 6;
    dnd.set(gece);
    brightness.set(gece ? 10 : 60);
    notify(gece ? "İyi geceler 🌙" : "Günaydın ☀️", gece ? "Rahatsız Etmeyin açıldı" : "Rahatsız Etmeyin kapandı", { silent: true });
  },
});
