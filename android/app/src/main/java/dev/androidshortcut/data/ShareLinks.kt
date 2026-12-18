package dev.androidshortcut.data

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater

/** `ashortcut://import?z=1&d=<base64url(deflateRaw(json))>` — same format as `android-shortcut link`. */
object ShareLinks {
    private const val PREFIX = "ashortcut://import?z=1&d="

    fun encode(json: String): String {
        val deflater = Deflater(9, true)
        deflater.setInput(json.toByteArray(Charsets.UTF_8))
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    /** Decodes the `d` (and `z`) query parameters of an import link into JSON text. */
    fun decode(data: String, compressed: Boolean): String {
        val bytes = Base64.getUrlDecoder().decode(data.trim())
        if (!compressed) return String(bytes, Charsets.UTF_8)
        val inflater = Inflater(true)
        inflater.setInput(bytes)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buf, 0, n)
                if (out.size() > 2_000_000) throw IllegalArgumentException("Bağlantı çok büyük")
            }
        } finally {
            inflater.end()
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
