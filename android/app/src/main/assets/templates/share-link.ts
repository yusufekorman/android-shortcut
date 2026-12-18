// @template share-link — Paylaşılan bağlantıyı "Sonra oku" listesine kaydeder (Paylaş → Kısayolla çalıştır)
import { shortcut, on, notify, storage, toast } from "android-shortcut";

export default shortcut({
  name: "__NAME__",
  icon: "globe",
  color: "#007AFF",
  triggers: [on.share({ types: ["url", "text"] })],

  run(event) {
    const link = event.url ?? event.text;
    if (!link) return;
    const list = storage.get<string[]>("sonra-oku", []);
    if (list.includes(link)) {
      toast("Zaten listede");
      return;
    }
    list.push(link);
    storage.set("sonra-oku", list);
    notify("Sonra oku", `${list.length}. bağlantı kaydedildi`, { silent: true });
  },
});
