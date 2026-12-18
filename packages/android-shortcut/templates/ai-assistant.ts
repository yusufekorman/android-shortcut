// @template ai-assistant — Telefonu kullanabilen yapay zekâ asistanı (OpenRouter vb., araç kullanımı)
import { shortcut, ai, askForInput, alert, storage } from "android-shortcut";

// Kodla yazılmış özel bir araç: model gerektiğinde kendisi çağırır.
const notDefteri = ai.tool<{ metin: string }>({
  name: "not_ekle",
  description: "Kullanıcının not defterine bir not ekler",
  parameters: { metin: "string" },
  run: (a) => {
    const notlar = storage.get<string[]>("ai-notlar", []);
    notlar.push(a.metin);
    storage.set("ai-notlar", notlar);
    return { kaydedildi: true, toplam: notlar.length };
  },
});

export default shortcut({
  name: "__NAME__",
  icon: "bolt",
  color: "#8E44AD",

  async run(event) {
    // Paylaşımdan veya başka kısayoldan gelen metin varsa onu kullan
    const istek = (event.input as string | undefined) ?? (await askForInput("Ne yapayım?", { type: "multiline" }));
    if (!istek) return;

    // Ayarlar → Yapay zekâ: adres (OpenRouter varsayılan), anahtar ve model.
    // Modelin kullanabileceği eylemleri buraya yaz; kısayolun ayrıntılarından tek tek kapatabilirsin.
    const cevap = await ai.run({
      system: "Sen kullanıcının Android telefonundaki asistansın. Türkçe ve kısa yanıt ver.",
      prompt: istek,
      tools: ["device.batteryLevel", "device.isCharging", "location.current", "date.format", "notify", "flashlight", "volume.set", "openUrl", notDefteri],
      maxSteps: 6,
    });

    await alert(cevap, "Asistan");
    return cevap;
  },
});
