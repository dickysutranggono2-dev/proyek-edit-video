package com.dik.videoedit.videoprocessing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.graphics.Typeface
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.ForegroundColorSpan
import android.util.Log
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.Size
import androidx.media3.effect.VideoCompositorSettings
import com.dik.videoedit.models.OverlayClip
import com.dik.videoedit.videoeditor.ProjectOps
import java.io.File
import androidx.media3.effect.FrameDropEffect
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.dik.videoedit.models.AudioTrack
import com.dik.videoedit.models.Clip
import com.dik.videoedit.models.Project
import com.dik.videoedit.models.TextItem
import com.dik.videoedit.models.TransitionType
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Export memakai Media3 Transformer. Video di-stream frame demi frame (tidak dimuat ke RAM).
 * Harus dipanggil dari main thread.
 */
class ExportEngine(private val context: Context) {

    interface Callback {
        fun onDone(sizeBytes: Long)
        fun onError(message: String)
    }

    private var transformer: Transformer? = null
    private val progressHolder = ProgressHolder()

    fun start(project: Project, options: ExportOptions, outputPath: String, callback: Callback) {
        val (w, h) = ExportPlan.outputSize(project.outputRatio, options.shortSide)
        val fps = ExportPlan.effectiveFps(project, options)
        val composition = buildComposition(project, options, w, h, fps)

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(ExportPlan.videoBitrate(w, h, fps)).build()
            )
            .build()

        val t = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    callback.onDone(exportResult.fileSizeBytes)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    Log.e(TAG, "Export gagal", exportException)
                    transformer = null
                    callback.onError(friendlyMessage(exportException))
                }
            })
            .build()
        transformer = t
        t.start(composition, outputPath)
    }

    /** Persentase 0..100, atau -1 bila belum tersedia. */
    fun progress(): Int {
        val t = transformer ?: return -1
        return if (t.getProgress(progressHolder) == Transformer.PROGRESS_STATE_AVAILABLE) progressHolder.progress else -1
    }

    fun cancel() {
        transformer?.cancel()
        transformer = null
    }

    // ---------------------------------------------------------------------------------------

    private fun buildComposition(p: Project, o: ExportOptions, w: Int, h: Int, fps: Int): Composition {
        val last = p.clips.lastIndex
        val totalMs = p.totalDurationMs
        val lanes = overlayLanes(p, totalMs)
        val overlayMode = lanes.isNotEmpty()
        val items = p.clips.mapIndexed { i, clip -> editedItem(p, clip, i, last, if (overlayMode) w to h else null) }
        val mainSequence = EditedMediaItemSequence.Builder(items).build()

        // Mode overlay: Media3 menggambar sequence pertama (utama) PALING ATAS, jadi lapisan overlay ditaruh
        // lebih dulu dan video utama paling belakang. Lapisan overlay selalu sepanjang video penuh
        // (jeda diisi gambar hitam kecil yang disembunyikan lewat transparansi 0).
        val sequences = mutableListOf<EditedMediaItemSequence>()
        lanes.forEach { sequences += laneSequence(it, w, h, totalMs) }
        sequences += mainSequence

        // Setiap klip audio = satu sequence audio sendiri. Posisi awal di timeline dibuat dengan gap
        // (jeda senyap) di depan klip, lalu Transformer mencampur semua sequence jadi satu audio.
        p.audio.sortedBy { it.startMs }.forEach { a ->
            audioSequence(a, totalMs, p.noiseReduction)?.let { sequences += it }
        }
        // Suara video overlay: sequence audio sendiri (video di lapisannya dibisukan).
        lanes.flatten().filter { !it.isImage && it.hasAudio && it.volume > 0.01f }.forEach { ov ->
            val track = AudioTrack(
                uri = ov.uri, name = ov.name, sourceDurationMs = ov.sourceDurationMs,
                startMs = ov.startMs, trimStartMs = 0L,
                trimEndMs = min(ov.durationMs, ov.sourceDurationMs), volume = ov.volume,
            )
            audioSequence(track, totalMs, p.noiseReduction)?.let { sequences += it }
        }

        val videoEffects = mutableListOf<Effect>()
        if (!overlayMode) videoEffects += EffectsFactory.styleEffects(p)
        videoEffects += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        if (!overlayMode) videoEffects += EffectsFactory.mainTransform(p)
        videoEffects += EffectsFactory.postEffects(p, min(w, h))

        val overlays = mutableListOf<TextureOverlay>()
        p.texts.filter { !it.caption }.forEach { item -> itemOverlay(item, w, h)?.let { overlays += it } }
        overlays += captionOverlays(p.texts.filter { it.caption }, w, h)
        if (!o.removeWatermark) overlays += watermarkOverlay(w, h)
        if (overlays.isNotEmpty()) videoEffects += OverlayEffect(overlays)

        if (fps < ExportPlan.sourceFps(p)) videoEffects += FrameDropEffect.createDefaultFrameDropEffect(fps.toFloat())

        val builder = Composition.Builder(sequences)
        if (overlayMode) builder.setVideoCompositorSettings(OverlayCompositorSettings(lanes, w, h))
        return builder
            .setEffects(Effects(emptyList(), videoEffects))
            // Video tanpa trek audio tetap diberi audio senyap agar sambungan klip & musik konsisten.
            .experimentalSetForceAudioTrack(true)
            .build()
    }

    private fun transitionEffect(p: Project, clip: Clip, index: Int, last: Int): Effect? {
        if (p.transition == TransitionType.CUT || p.clips.size <= 1) return null
        val durationUs = clip.effectiveMs * 1000
        return FadeMatrix(
            durationUs = durationUs,
            fadeUs = min(500_000L, durationUs / 3),
            color = if (p.transition == TransitionType.FADE_WHITE) 1f else 0f,
            fadeIn = index > 0,
            fadeOut = index < last,
        )
    }

    /** Gaya + ukuran akhir untuk klip utama saat ada overlay (digambar sebelum ditumpuk dengan overlay). */
    private fun fitEffects(p: Project, fit: Pair<Int, Int>?): List<Effect> =
        if (fit == null) emptyList() else EffectsFactory.styleEffects(p) +
            Presentation.createForWidthAndHeight(fit.first, fit.second, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP) +
            EffectsFactory.mainTransform(p)

    private fun editedItem(p: Project, clip: Clip, index: Int, last: Int, fit: Pair<Int, Int>? = null): EditedMediaItem {
        if (clip.isImage) {
            // Foto: durasi diberikan langsung, tanpa audio dan tanpa pengaturan kecepatan.
            val video = mutableListOf<Effect>()
            transitionEffect(p, clip, index, last)?.let { video += it }
            video += fitEffects(p, fit)
            return EditedMediaItem.Builder(MediaItem.fromUri(clip.uri))
                .setDurationUs(clip.trimmedMs * 1000)
                .setFrameRate(30)
                .setEffects(Effects(emptyList(), video))
                .build()
        }
        val clipping = MediaItem.ClippingConfiguration.Builder().apply {
            if (clip.trimStartMs > 0) setStartPositionMs(clip.trimStartMs)
            if (clip.trimEndMs < clip.sourceDurationMs - 50) setEndPositionMs(clip.trimEndMs)
        }.build()
        val media = MediaItem.Builder().setUri(clip.uri).setClippingConfiguration(clipping).build()

        val audio = mutableListOf<AudioProcessor>()
        val video = mutableListOf<Effect>()
        if (clip.speed != 1f) {
            video += SpeedChangeEffect(clip.speed)
            audio += SonicAudioProcessor().apply {
                setSpeed(clip.speed)
                setPitch(1f)
            }
        }
        if (p.noiseReduction) audio += NoiseReductionAudioProcessor()
        volumeProcessor(clip.volume)?.let { audio += it }

        transitionEffect(p, clip, index, last)?.let { video += it }
        video += fitEffects(p, fit)
        return EditedMediaItem.Builder(media).setEffects(Effects(audio, video)).build()
    }

    // ---- overlay -----------------------------------------------------------------------------------

    /** Overlay yang dipotong sampai akhir video, dibagi ke lapisan (yang tidak tumpang tindih berbagi satu lapisan). */
    private fun overlayLanes(p: Project, totalMs: Long): List<List<OverlayClip>> {
        val clamped = p.overlays
            .filter { it.startMs < totalMs - 50L }
            .map { if (it.endMs > totalMs) it.copy(durationMs = totalMs - it.startMs) else it }
            .filter { it.durationMs >= 100L }
        if (clamped.isEmpty()) return emptyList()
        val (laneOf, count) = ProjectOps.assignOverlayLanes(clamped)
        return (0 until minOf(count, ProjectOps.MAX_OVERLAY_LANES)).map { lane ->
            clamped.filter { laneOf[it.id] == lane }.sortedBy { it.startMs }
        }.filter { it.isNotEmpty() }
    }

    private fun laneSequence(items: List<OverlayClip>, w: Int, h: Int, totalMs: Long): EditedMediaItemSequence {
        val seq = ArrayList<EditedMediaItem>()
        var cursor = 0L
        for (ov in items) {
            if (ov.startMs - cursor > 20L) seq += gapItem(ov.startMs - cursor)
            seq += overlayItem(ov, w, h)
            cursor = ov.endMs
        }
        if (totalMs - cursor > 20L) seq += gapItem(totalMs - cursor)
        return EditedMediaItemSequence.Builder(seq).build()
    }

    /** Gambar hitam kecil sebagai pengisi waktu kosong di lapisan overlay (tidak terlihat: transparansi 0). */
    private fun gapItem(durationMs: Long): EditedMediaItem {
        val file = File(context.cacheDir, "overlay_gap.png")
        if (!file.exists() || file.length() == 0L) {
            val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt()) }
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return EditedMediaItem.Builder(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            .setDurationUs(durationMs * 1000)
            .setFrameRate(30)
            .build()
    }

    private fun overlayItem(ov: OverlayClip, w: Int, h: Int): EditedMediaItem {
        // Ukuran piksel overlay di hasil akhir: lebar = scale x lebar frame, tinggi mengikuti rasio sumber.
        val ow = ((w * ov.scale).roundToInt().coerceAtLeast(16)) and 1.inv()
        val oh = ((ow / ov.displayAspect).roundToInt().coerceAtLeast(16)) and 1.inv()
        val fxList = mutableListOf<Effect>(Presentation.createForWidthAndHeight(ow, oh, Presentation.LAYOUT_STRETCH_TO_FIT))
        // Chroma key: warna layar hijau/biru dibuat transparan, jadi video utama terlihat tembus di belakangnya.
        if (!ov.isImage && ov.chroma) {
            fxList += ChromaKeyEffect(ov.chromaColor, ov.chromaSimilarity, ov.chromaSmoothness, premultiply = false)
        }
        val fx = Effects(emptyList(), fxList)
        if (ov.isImage) {
            return EditedMediaItem.Builder(MediaItem.fromUri(ov.uri))
                .setDurationUs(ov.durationMs * 1000)
                .setFrameRate(30)
                .setEffects(fx)
                .build()
        }
        val clipping = MediaItem.ClippingConfiguration.Builder().apply {
            if (ov.durationMs < ov.sourceDurationMs - 50) setEndPositionMs(ov.durationMs)
        }.build()
        val media = MediaItem.Builder().setUri(ov.uri).setClippingConfiguration(clipping).build()
        return EditedMediaItem.Builder(media)
            .setRemoveAudio(true)
            .setEffects(fx)
            .build()
    }

    /**
     * Mengatur cara lapisan overlay ditumpuk: ukuran hasil tetap (w x h), posisi pusat dan transparansi tiap
     * overlay menurut waktunya. Di luar waktu tampil, lapisan dibuat transparan penuh.
     */
    private class OverlayCompositorSettings(
        private val lanes: List<List<OverlayClip>>,
        private val w: Int,
        private val h: Int,
    ) : VideoCompositorSettings {
        override fun getOutputSize(inputSizes: List<Size>): Size = Size(w, h)

        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings {
            val lane = lanes.getOrNull(inputId) ?: return OverlaySettings.Builder().build()
            val ms = presentationTimeUs / 1000L
            val ov = lane.firstOrNull { ms >= it.startMs - 25L && ms < it.endMs - 5L }
            val b = OverlaySettings.Builder().setOverlayFrameAnchor(0f, 0f)
            return if (ov == null) {
                b.setAlphaScale(0f).build()
            } else {
                b.setBackgroundFrameAnchor(ov.posX, ov.posY).setAlphaScale(ov.opacity).build()
            }
        }
    }

    /**
     * Membuat sequence untuk satu klip audio, atau null bila klip berada di luar durasi video.
     * Bagian audio yang melewati akhir video dipotong agar durasi hasil export tidak bertambah.
     */
    private fun audioSequence(a: AudioTrack, totalMs: Long, noiseReduction: Boolean): EditedMediaItemSequence? {
        if (a.startMs >= totalMs - 50) return null
        val room = totalMs - a.startMs
        var durMs = a.durationMs
        var trimEnd = a.trimEndMs
        var fadeOutMs = a.fadeOutMs
        if (durMs > room) {
            durMs = room
            trimEnd = a.trimStartMs + (room * a.speed).toLong()
            fadeOutMs = 0L // audio terpotong oleh akhir video; fade-out milik ujung aslinya
        }
        if (trimEnd - a.trimStartMs < 50 || durMs < 50) return null

        val clipping = MediaItem.ClippingConfiguration.Builder().apply {
            if (a.trimStartMs > 0) setStartPositionMs(a.trimStartMs)
            if (trimEnd < a.sourceDurationMs - 50) setEndPositionMs(trimEnd)
        }.build()

        val processors = mutableListOf<AudioProcessor>()
        if (a.speed != 1f) {
            processors += SonicAudioProcessor().apply {
                setSpeed(a.speed)
                setPitch(1f)
            }
        }
        if (noiseReduction) processors += NoiseReductionAudioProcessor()
        processors += GainFadeAudioProcessor(
            volume = a.volume,
            fadeInUs = a.fadeInMs * 1000,
            fadeOutUs = fadeOutMs * 1000,
            totalUs = durMs * 1000,
        )

        val item = EditedMediaItem.Builder(
            MediaItem.Builder().setUri(a.uri).setClippingConfiguration(clipping).build()
        )
            .setRemoveVideo(true)
            .setEffects(Effects(processors, emptyList()))
            .build()

        val builder = EditedMediaItemSequence.Builder()
        if (a.startMs > 0) builder.addGap(a.startMs * 1000)
        builder.addItem(item)
        return builder.build()
    }

    /** Pengatur volume (0..1). Null bila volume 100% (tidak perlu diproses). */
    private fun volumeProcessor(volume: Float): AudioProcessor? {
        if (abs(volume - 1f) < 0.01f) return null
        return ChannelMixingAudioProcessor().apply {
            putChannelMixingMatrix(ChannelMixingMatrix.create(1, 1).scaleBy(volume))
            putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2).scaleBy(volume))
        }
    }

    private fun textOverlay(t: TextItem, w: Int, h: Int): TextureOverlay {
        val shortSide = min(w, h).toFloat()
        val px = TextFit.fitPx(t.text, shortSide * t.heightFraction, w * 0.92f)
        val s = SpannableString(t.text)
        val flag = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        s.setSpan(ForegroundColorSpan(t.color), 0, s.length, flag)
        s.setSpan(BackgroundColorSpan(t.backgroundColor), 0, s.length, flag)
        s.setSpan(AbsoluteSizeSpan(px.roundToInt(), false), 0, s.length, flag)
        val settings = OverlaySettings.Builder()
            .setOverlayFrameAnchor(0f, 0f)
            .setBackgroundFrameAnchor(t.ax, t.ay)
            .build()
        return TextOverlay.createStaticTextOverlay(s, settings)
    }

    /**
     * Keterangan dikelompokkan menurut gaya (posisi, warna, ukuran): satu overlay per kelompok yang
     * mengganti teksnya sesuai waktu, dan transparan saat tidak ada keterangan aktif.
     */
    private fun captionOverlays(captions: List<TextItem>, w: Int, h: Int): List<TextureOverlay> =
        captions.groupBy { listOf(it.position, it.anchorX, it.color, it.size, it.bold, it.bg) }
            .values.map { group -> TimedCaptionOverlay(group, w, h) }

    private class TimedCaptionOverlay(private val items: List<TextItem>, w: Int, h: Int) : TextOverlay() {
        private val spans: Map<String, SpannableString>
        private val blank = SpannableString(" ")
        private val shown: OverlaySettings
        private val hidden: OverlaySettings

        init {
            val shortSide = min(w, h).toFloat()
            spans = items.associate { t ->
                val px = TextFit.fitPx(t.text, shortSide * t.heightFraction, w * 0.92f)
                val s = SpannableString(t.text)
                val flag = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                s.setSpan(ForegroundColorSpan(t.color), 0, s.length, flag)
                s.setSpan(BackgroundColorSpan(t.backgroundColor), 0, s.length, flag)
                s.setSpan(AbsoluteSizeSpan(px.roundToInt(), false), 0, s.length, flag)
                if (t.bold) s.setSpan(StyleSpan(Typeface.BOLD), 0, s.length, flag)
                t.id to s
            }
            val first = items.first()
            val base = OverlaySettings.Builder()
                .setOverlayFrameAnchor(0f, 0f)
                .setBackgroundFrameAnchor(first.ax, first.ay)
            shown = base.build()
            hidden = base.setAlphaScale(0f).build()
        }

        private fun active(us: Long): TextItem? {
            val ms = us / 1000L
            return items.firstOrNull { ms >= it.startMs && ms < it.endMs }
        }

        override fun getText(presentationTimeUs: Long): SpannableString =
            active(presentationTimeUs)?.let { spans[it.id] } ?: blank

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
            if (active(presentationTimeUs) == null) hidden else shown
    }

    /** Teks, stiker emoji, atau overlay foto. Null bila file gambar tidak bisa dibaca. */
    private fun itemOverlay(t: TextItem, w: Int, h: Int): TextureOverlay? {
        val path = t.imagePath ?: return textOverlay(t, w, h)
        val bmp = loadOverlayBitmap(path, (w * t.imageWidthFraction).toInt().coerceAtLeast(16)) ?: return null
        val settings = OverlaySettings.Builder()
            .setOverlayFrameAnchor(0f, 0f)
            .setBackgroundFrameAnchor(t.ax, t.ay)
            .build()
        return BitmapOverlay.createStaticBitmapOverlay(bmp, settings)
    }

    private fun loadOverlayBitmap(path: String, targetWidth: Int): Bitmap? = try {
        val src = BitmapFactory.decodeFile(path)
        if (src == null) {
            null
        } else if (src.width == targetWidth) {
            src
        } else {
            val th = (src.height.toFloat() * targetWidth / src.width).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(src, targetWidth, th, true)
        }
    } catch (e: Exception) {
        null
    }

    private fun watermarkOverlay(w: Int, h: Int): TextureOverlay {
        val px = min(w, h) * 0.045f
        val s = SpannableString("Mini Editor")
        val flag = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        s.setSpan(ForegroundColorSpan(0xCCFFFFFF.toInt()), 0, s.length, flag)
        s.setSpan(AbsoluteSizeSpan(px.roundToInt(), false), 0, s.length, flag)
        val settings = OverlaySettings.Builder()
            .setOverlayFrameAnchor(1f, -1f)
            .setBackgroundFrameAnchor(0.95f, -0.95f)
            .build()
        return TextOverlay.createStaticTextOverlay(s, settings)
    }

    private fun friendlyMessage(e: ExportException): String = when (e.errorCode) {
        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND,
        ExportException.ERROR_CODE_IO_NO_PERMISSION ->
            "Video sumber tidak dapat dibaca. Pastikan file masih ada di galeri."

        ExportException.ERROR_CODE_DECODER_INIT_FAILED,
        ExportException.ERROR_CODE_DECODING_FAILED,
        ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ->
            "Format video ini tidak didukung oleh perangkat Anda."

        ExportException.ERROR_CODE_ENCODER_INIT_FAILED,
        ExportException.ERROR_CODE_ENCODING_FAILED,
        ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ->
            "Perangkat gagal meng-encode video. Coba resolusi atau FPS yang lebih rendah."

        ExportException.ERROR_CODE_AUDIO_PROCESSING_FAILED ->
            "Gagal memproses audio (klip audio, volume, atau fade). Coba hapus klip audio terakhir yang ditambahkan lalu export lagi."

        else -> "Export gagal (${e.errorCodeName}). Coba lagi dengan resolusi lebih rendah."
    }

    private companion object {
        const val TAG = "ExportEngine"
    }
}
