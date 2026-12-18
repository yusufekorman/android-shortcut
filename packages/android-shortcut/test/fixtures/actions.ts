// Calls host actions; the Kotlin test checks they reach the host with the right arguments.
import { shortcut, on, notify, device, http, toast, vibrate } from "android-shortcut";

export default shortcut({
  name: "Actions",
  triggers: [on.battery({ below: 20 }), on.manual()],
  async run(e) {
    const level = device.batteryLevel();
    if (level < 20 && !device.isCharging()) {
      notify("Pil düşük", `%${level}`, { silent: true });
      vibrate(200);
    } else {
      toast("ok");
    }
    const res = await http.get("https://example.com/api");
    if (res.ok) notify("API", res.json.message);
    if (e.type === "battery") toast(`battery event ${e.level}`);
  },
});
