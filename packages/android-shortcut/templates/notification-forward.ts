// @template notification-forward — Belirli bildirimleri bir webhook'a (Discord, Slack, Telegram...) iletir
import { shortcut, on, http, log, device } from "android-shortcut";

const WEBHOOK_URL = "https://example.com/webhook";

export default shortcut({
  name: "__NAME__",
  icon: "message",
  color: "#007AFF",
  triggers: [on.notification({ contains: "kod" })],

  async run(event) {
    const res = await http.post(WEBHOOK_URL, {
      content: `📱 ${device.model()} — ${event.title ?? ""}: ${event.text ?? ""}`,
      app: event.app,
    });
    if (!res.ok) log("Webhook başarısız", res.status, res.body);
  },
});
