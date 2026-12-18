import { shortcut, on, ai, env, notify, log } from "android-shortcut";

const hava = {
  name: "hava_durumu",
  description: "Bir şehrin hava durumunu verir",
  parameters: { sehir: "string" },
  run: (a: { sehir: string }) => ({ sehir: a.sehir, derece: 21 }),
};

export default shortcut({
  name: "AI",
  triggers: [on.cron("*/30 8-20 * * mon-fri")],
  async run() {
    const base = env.get("AI_URL");
    const cevap = await ai.run({
      prompt: "Pil ve hava?",
      system: "Kısa yaz",
      model: "test/model",
      baseUrl: base,
      tools: ["device.batteryLevel", "notify", hava],
      maxSteps: 4,
    });
    log(cevap);
    const j = await ai.ask("json?", { json: true });
    log(j.puan);
    return cevap;
  },
});
