package com.bumki.frontal

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * 백업과 내보내기.
 * - 백업: 다운로드/BumkiDaily 폴더에 JSON 파일로 저장 (앱을 지워도 남음). 최근 8개만 남김.
 * - 공유: 파일을 만들어 공유 창(구글 드라이브·카톡 나에게 보내기 등)으로 보냄.
 */
object Backup {
    private const val DIR = "BumkiDaily"

    fun save(ctx: Context, name: String, content: String): String = runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val cr = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DIR)
            }
            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return "fail:insert"
            cr.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) } ?: return "fail:open"
            prune(ctx)
            "ok:다운로드/$DIR/$name"
        } else {
            val dir = File(ctx.getExternalFilesDir(null), DIR).apply { mkdirs() }
            File(dir, name).writeText(content, Charsets.UTF_8)
            dir.listFiles()?.filter { it.name.startsWith("bumki-backup-") }
                ?.sortedByDescending { it.name }?.drop(8)?.forEach { it.delete() }
            "ok:" + File(dir, name).absolutePath
        }
    }.getOrElse { "fail:" + (it.message ?: "error") }

    /** 이 앱이 만든 백업 중 오래된 것 정리 (최근 8개) */
    private fun prune(ctx: Context) {
        if (Build.VERSION.SDK_INT < 29) return
        runCatching {
            val cr = ctx.contentResolver
            val list = mutableListOf<Pair<Long, String>>()
            cr.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME),
                MediaStore.Downloads.RELATIVE_PATH + " LIKE ? AND " + MediaStore.Downloads.DISPLAY_NAME + " LIKE ?",
                arrayOf("%$DIR%", "bumki-backup-%"), null
            )?.use { c -> while (c.moveToNext()) list.add(c.getLong(0) to c.getString(1)) }
            list.sortedByDescending { it.second }.drop(8).forEach { (id, _) ->
                runCatching {
                    cr.delete(Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id.toString()), null, null)
                }
            }
        }
    }

    fun share(ctx: Context, name: String, mime: String, content: String): Boolean = runCatching {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        f.writeText(content, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /** 사진 + 질문을 Claude 앱으로 (없으면 공유 창). 사진은 base64 JPEG, 없으면 글만 */
    fun askClaude(ctx: Context, jpeg64: String, text: String): Boolean = runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, text)
            if (jpeg64.isNotEmpty()) {
                val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val f = File(dir, "inbody.jpg")
                f.writeBytes(android.util.Base64.decode(jpeg64, android.util.Base64.DEFAULT))
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri("inbody", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else type = "text/plain"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val claude = Intent(send).setPackage("com.anthropic.claude")
        if (claude.resolveActivity(ctx.packageManager) != null) ctx.startActivity(claude)
        else ctx.startActivity(Intent.createChooser(send, "Claude에게 보내기").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    fun read(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrNull()
}
