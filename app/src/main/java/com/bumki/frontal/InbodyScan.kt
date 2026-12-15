package com.bumki.frontal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** 인바디 결과지 사진 → 폰 안에서 글자 인식(인터넷 없이) → 줄마다 글자와 위치를 화면으로 넘김 */
object InbodyScan {
    fun load(ctx: Context, uri: Uri, maxSide: Int): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 28) {
            val src = ImageDecoder.createSource(ctx.contentResolver, uri)
            ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                val w = info.size.width; val h = info.size.height
                val s = maxOf(w, h).toFloat() / maxSide
                if (s > 1f) dec.setTargetSize((w / s).toInt(), (h / s).toInt())
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / sample > maxSide) sample *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
        }
    }.getOrNull()

    fun jpeg64(bmp: Bitmap, maxSide: Int): String {
        val s = maxOf(bmp.width, bmp.height).toFloat() / maxSide
        val b = if (s > 1f) Bitmap.createScaledBitmap(bmp, (bmp.width / s).toInt(), (bmp.height / s).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** 음식 사진: 글자 인식 없이 줄인 사진만 */
    fun photo(ctx: Context, uri: Uri?): String {
        if (uri == null) return JSONObject().put("error", "cancel").toString()
        val bmp = load(ctx, uri, 1600) ?: return JSONObject().put("error", "decode").toString()
        return JSONObject().put("img", runCatching { jpeg64(bmp, 1280) }.getOrDefault("")).toString()
    }

    fun run(ctx: Context, uri: Uri?, done: (String) -> Unit) {
        if (uri == null) { done(JSONObject().put("error", "cancel").toString()); return }
        val bmp = load(ctx, uri, 2200)
        if (bmp == null) { done(JSONObject().put("error", "decode").toString()); return }
        val rec = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        rec.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                val lines = JSONArray()
                for (block in text.textBlocks) for (line in block.lines) {
                    val r = line.boundingBox ?: continue
                    lines.put(JSONObject().put("t", line.text).put("x", r.left).put("y", r.top).put("w", r.width()).put("h", r.height()))
                }
                val img = runCatching { jpeg64(bmp, 1400) }.getOrDefault("")
                done(JSONObject().put("lines", lines).put("img", img).toString())
                rec.close()
            }
            .addOnFailureListener { e ->
                done(JSONObject().put("error", e.message ?: "ocr").toString())
                rec.close()
            }
    }
}
