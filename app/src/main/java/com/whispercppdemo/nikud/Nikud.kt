package com.whispercppdemo.nikud

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.LongBuffer

/**
 * Adds nikud to Hebrew text, on the phone, with the Phonikud 1.0 model (CC BY 4.0,
 * based on DictaBERT char menaked). Mirrors phonikud_onnx/model.py.
 */
object Nikud {
    private const val BASE = "https://github.com/yosi014h-jpg/whatsapp-transcribe/releases/download/nikud-model/"
    private const val MAX_CHUNK = 2046

    private val NIKUD_CLASSES = arrayOf(
        "", MAT_LECT, "ּ", "ְ", "ֱ", "ֲ", "ֳ", "ִ", "ֵ", "ֶ",
        "ַ", "ָ", "ֹ", "ֺ", "ֻ", "ְּ", "ֱּ", "ֲּ",
        "ֳּ", "ִּ", "ֵּ", "ֶּ", "ַּ", "ָּ",
        "ֹּ", "ֺּ", "ֻּ", "ׇ", "ׇּ",
    )
    private const val MAT_LECT = "<MAT_LECT>"
    private val SHIN_CLASSES = arrayOf("ׁ", "ׂ")
    /** nikud and cantillation marks only (not maqaf, paseq or sof pasuq) */
    private val NIKUD_RE = Regex("[\u0591-\u05BD\u05BF\u05C1\u05C2\u05C4\u05C5\u05C7]")

    private var session: OrtSession? = null
    private var vocab: Map<String, Long> = emptyMap()

    private fun dir(ctx: Context) = ctx.getExternalFilesDir("models")!!.apply { mkdirs() }
    private fun modelFile(ctx: Context) = File(dir(ctx), "phonikud.onnx")
    private fun vocabFile(ctx: Context) = File(dir(ctx), "nikud-vocab.json")

    fun isInstalled(ctx: Context) = modelFile(ctx).length() > 100_000_000 && vocabFile(ctx).length() > 0

    /** One-time download (~300MB). [progress] gets 0..1. */
    fun download(ctx: Context, progress: (Float) -> Unit) {
        fetch(BASE + "nikud-vocab.json", vocabFile(ctx)) {}
        fetch(BASE + "phonikud.onnx", modelFile(ctx), progress)
    }

    private fun fetch(url: String, dest: File, progress: (Float) -> Unit) {
        val part = File(dest.path + ".part")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 30_000
        conn.readTimeout = 60_000
        try {
            if (conn.responseCode != 200) throw IllegalStateException("ההורדה נכשלה (${conn.responseCode})")
            val total = conn.contentLengthLong
            var done = 0L
            var last = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0 && done - last > 2_000_000) {
                            last = done
                            progress(done.toFloat() / total)
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IllegalStateException("ההורדה נקטעה")
            dest.delete()
            if (!part.renameTo(dest)) throw IllegalStateException("שמירת הקובץ נכשלה")
        } finally {
            conn.disconnect()
            part.delete()
        }
    }

    private fun load(ctx: Context): OrtSession {
        session?.let { return it }
        val json = JSONObject(vocabFile(ctx).readText())
        vocab = json.keys().asSequence().associateWith { json.getLong(it) }
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
        }
        return OrtEnvironment.getEnvironment().createSession(modelFile(ctx).path, opts).also { session = it }
    }

    fun strip(text: String) = NIKUD_RE.replace(text, "")

    /**
     * Adds nikud. Words the user already pointed by hand are kept as they are.
     * The result uses standard nikud only (no Phonikud-specific marks).
     */
    fun addNikud(ctx: Context, text: String): String {
        val plain = strip(text)
        val pointed = chunks(plain).joinToString("") { predict(ctx, it) }
        return keepHandPointed(text, pointed)
    }

    private fun chunks(text: String): List<String> {
        if (text.length <= MAX_CHUNK) return listOf(text)
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        for (part in Regex("(?<=[.\n])").split(text)) {
            if (buf.length + part.length > MAX_CHUNK && buf.isNotEmpty()) {
                out += buf.toString()
                buf.clear()
            }
            buf.append(part)
        }
        if (buf.isNotEmpty()) out += buf.toString()
        return out.flatMap { c -> if (c.length <= MAX_CHUNK) listOf(c) else c.chunked(MAX_CHUNK) }
    }

    private fun predict(ctx: Context, sentence: String): String {
        val s = load(ctx)
        val unk = vocab["[UNK]"] ?: 0L
        // one token per character (the tokenizer lowercases; spaces are tokens too), between [CLS] and [SEP]
        val ids = LongArray(sentence.length + 2)
        ids[0] = vocab["[CLS]"] ?: 1L
        for (i in sentence.indices) ids[i + 1] = vocab[sentence[i].lowercaseChar().toString()] ?: unk
        ids[ids.size - 1] = vocab["[SEP]"] ?: 2L

        val env = OrtEnvironment.getEnvironment()
        val shape = longArrayOf(1, ids.size.toLong())
        val inputIds = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape)
        val mask = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1 }), shape)
        val types = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size)), shape)
        val out = StringBuilder()
        try {
            s.run(mapOf("input_ids" to inputIds, "attention_mask" to mask, "token_type_ids" to types)).use { r ->
                @Suppress("UNCHECKED_CAST")
                val nikud = (r.get("nikud_logits").get().value as Array<Array<FloatArray>>)[0]
                @Suppress("UNCHECKED_CAST")
                val shin = (r.get("shin_logits").get().value as Array<Array<FloatArray>>)[0]
                for (i in sentence.indices) {
                    val c = sentence[i]
                    val t = i + 1
                    if (c !in 'א'..'ת') {
                        out.append(c)
                        continue
                    }
                    var mark = NIKUD_CLASSES[argmax(nikud[t])]
                    if (mark == MAT_LECT) mark = "" // a vowel letter (אוי) stays a plain letter
                    val shinDot = if (c == 'ש') SHIN_CLASSES[argmax(shin[t])] else ""
                    out.append(c).append(shinDot).append(mark)
                }
            }
        } finally {
            inputIds.close()
            mask.close()
            types.close()
        }
        return out.toString()
    }

    private fun argmax(a: FloatArray): Int {
        var b = 0
        for (i in 1 until a.size) if (a[i] > a[b]) b = i
        return b
    }

    /** Word by word: a word that already had nikud in the original keeps the user's version. */
    private fun keepHandPointed(original: String, pointed: String): String {
        val o = original.split(" ")
        val p = pointed.split(" ")
        if (o.size != p.size) return pointed
        return o.indices.joinToString(" ") { i -> if (NIKUD_RE.containsMatchIn(o[i])) o[i] else p[i] }
    }
}
