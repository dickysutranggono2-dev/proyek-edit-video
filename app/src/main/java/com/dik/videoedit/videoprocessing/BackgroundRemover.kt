package com.dik.videoedit.videoprocessing

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Hapus background foto di HP: model U2-Net kecil (u2netp, ±4,6 MB, ONNX) diunduh sekali, lalu foto diproses
 * tanpa internet. Hasilnya PNG transparan yang dipotong rapat mengikuti objek.
 */
object BackgroundRemover {
    private const val URL_MODEL = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx"
    private const val MIN_BYTES = 4_000_000L
    private const val APPROX_BYTES = 4_574_861L
    private const val SIZE = 320
    private const val MAX_SIDE = 1600

    const val MODEL_MB = 5

    class RemoveException(message: String) : Exception(message)

    class Result(val uri: String, val width: Int, val height: Int)

    private fun modelFile(context: Context) = File(File(context.filesDir, "bgmodel"), "u2netp.onnx")

    fun isReady(context: Context): Boolean = modelFile(context).let { it.exists() && it.length() >= MIN_BYTES }

    suspend fun download(context: Context, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val target = modelFile(context)
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        part.delete()
        var conn: HttpURLConnection? = null
        try {
            conn = URL(URL_MODEL).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "VideoEdit")
            val code = conn.responseCode
            if (code !in 200..299) throw RemoveException("Gagal mengunduh model (kode $code).")
            var read = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        onProgress((read.toFloat() / APPROX_BYTES).coerceAtMost(0.99f))
                    }
                }
            }
            if (read < MIN_BYTES) {
                part.delete()
                throw RemoveException("Unduhan model tidak lengkap. Coba lagi.")
            }
            target.delete()
            if (!part.renameTo(target)) throw RemoveException("Gagal menyimpan model.")
            onProgress(1f)
        } catch (e: IOException) {
            part.delete()
            throw RemoveException("Gagal mengunduh model. Periksa koneksi internet.")
        } finally {
            conn?.disconnect()
        }
    }

    /** Membaca foto (dengan rotasi EXIF), dikecilkan agar sisi terpanjang <= [MAX_SIDE]. */
    private fun loadBitmap(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw RemoveException("Foto tidak bisa dibaca.")
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw RemoveException("Foto tidak bisa dibaca.")
        val orientation = runCatching {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        if (!m.isIdentity) {
            val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (rotated !== bmp) bmp.recycle()
            bmp = rotated
        }
        return bmp
    }

    /** Menghapus background foto [uri]; hasil disimpan sebagai PNG di penyimpanan aplikasi. */
    suspend fun remove(context: Context, uri: Uri): Result = withContext(Dispatchers.Default) {
        val model = modelFile(context)
        if (!isReady(context)) throw RemoveException("Unduh model dulu.")
        val src = loadBitmap(context, uri)
        try {
            val w = src.width
            val h = src.height

            // 1) Masukan model: 320x320, dibagi nilai maksimum, lalu dinormalisasi mean/std ImageNet.
            val small = Bitmap.createScaledBitmap(src, SIZE, SIZE, true)
            val px = IntArray(SIZE * SIZE)
            small.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
            if (small !== src) small.recycle()
            var maxV = 1e-6f
            for (p in px) {
                maxV = max(maxV, max(((p shr 16) and 0xFF).toFloat(), max(((p shr 8) and 0xFF).toFloat(), (p and 0xFF).toFloat())))
            }
            val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
            val std = floatArrayOf(0.229f, 0.224f, 0.225f)
            val input = FloatArray(3 * SIZE * SIZE)
            for (i in px.indices) {
                val p = px[i]
                input[i] = (((p shr 16) and 0xFF) / maxV - mean[0]) / std[0]
                input[SIZE * SIZE + i] = (((p shr 8) and 0xFF) / maxV - mean[1]) / std[1]
                input[2 * SIZE * SIZE + i] = ((p and 0xFF) / maxV - mean[2]) / std[2]
            }

            // 2) Jalankan model.
            val env = OrtEnvironment.getEnvironment()
            val mask = FloatArray(SIZE * SIZE)
            env.createSession(model.absolutePath, OrtSession.SessionOptions()).use { session ->
                val name = session.inputNames.first()
                OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { tensor ->
                    session.run(mapOf(name to tensor)).use { out ->
                        @Suppress("UNCHECKED_CAST")
                        val arr = out[0].value as Array<Array<Array<FloatArray>>>
                        for (y in 0 until SIZE) System.arraycopy(arr[0][0][y], 0, mask, y * SIZE, SIZE)
                    }
                }
            }
            // Normalisasi min-max, lalu sedikit pertegas agar haze di sekitar objek hilang.
            var lo = Float.MAX_VALUE
            var hi = -Float.MAX_VALUE
            for (v in mask) { lo = min(lo, v); hi = max(hi, v) }
            val range = max(hi - lo, 1e-6f)
            for (i in mask.indices) {
                val v = (mask[i] - lo) / range
                mask[i] = ((v - 0.12f) / 0.76f).coerceIn(0f, 1f)
            }

            // 3) Perbesar mask ke ukuran foto (bilinear) dan jadikan alpha.
            val pixels = IntArray(w * h)
            src.getPixels(pixels, 0, w, 0, 0, w, h)
            var minX = w; var minY = h; var maxX = -1; var maxY = -1
            for (y in 0 until h) {
                val fy = ((y + 0.5f) * SIZE / h - 0.5f).coerceIn(0f, SIZE - 1f)
                val y0 = fy.toInt()
                val y1 = min(y0 + 1, SIZE - 1)
                val ty = fy - y0
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) * SIZE / w - 0.5f).coerceIn(0f, SIZE - 1f)
                    val x0 = fx.toInt()
                    val x1 = min(x0 + 1, SIZE - 1)
                    val tx = fx - x0
                    val top = mask[y0 * SIZE + x0] * (1 - tx) + mask[y0 * SIZE + x1] * tx
                    val bot = mask[y1 * SIZE + x0] * (1 - tx) + mask[y1 * SIZE + x1] * tx
                    val a = ((top * (1 - ty) + bot * ty) * 255f + 0.5f).toInt().coerceIn(0, 255)
                    val i = y * w + x
                    pixels[i] = (a shl 24) or (pixels[i] and 0x00FFFFFF)
                    if (a > 24) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX < 0) throw RemoveException("Objek tidak ditemukan di foto ini.")

            // 4) Potong rapat mengikuti objek (dengan sedikit ruang) dan simpan sebagai PNG.
            val padX = ((maxX - minX) * 0.02f).toInt() + 2
            val padY = ((maxY - minY) * 0.02f).toInt() + 2
            val left = max(0, minX - padX)
            val top = max(0, minY - padY)
            val right = min(w - 1, maxX + padX)
            val bottom = min(h - 1, maxY + padY)
            val cw = right - left + 1
            val ch = bottom - top + 1
            val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, top * w + left, w, 0, 0, cw, ch)

            val dir = File(context.filesDir, "cutouts").apply { mkdirs() }
            val file = File(dir, "${UUID.randomUUID()}.png")
            try {
                file.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } catch (e: IOException) {
                file.delete()
                throw RemoveException("Gagal menyimpan hasil. Ruang penyimpanan penuh?")
            }
            out.recycle()
            Result(Uri.fromFile(file).toString(), cw, ch)
        } finally {
            src.recycle()
        }
    }
}
