package com.dik.videoedit.models

import java.util.UUID

/** Satu klip video dalam timeline. Semua durasi dalam milidetik. */
data class Clip(
    val id: String = UUID.randomUUID().toString(),
    val uri: String,
    val name: String,
    val sourceDurationMs: Long,
    /** Dimensi tampilan (sudah memperhitungkan rotasi metadata). */
    val width: Int,
    val height: Int,
    val frameRate: Int,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    /** Foto: ditampilkan selama [trimmedMs], tanpa suara, kecepatan tidak berlaku. */
    val isImage: Boolean = false,
) {
    val trimmedMs: Long get() = trimEndMs - trimStartMs

    /** Durasi di timeline setelah kecepatan diterapkan. */
    val effectiveMs: Long get() = if (isImage) trimmedMs else (trimmedMs / speed).toLong()

    /** Kecepatan yang benar-benar dipakai (foto selalu 1x). */
    val playSpeed: Float get() = if (isImage) 1f else speed
}

enum class AspectOption(val label: String, val ratio: Float?) {
    ORIGINAL("Asli", null),
    PORTRAIT("9:16", 9f / 16f),
    SQUARE("1:1", 1f),
    LANDSCAPE("16:9", 16f / 9f),
}

/** anchorY memakai koordinat NDC OpenGL (+1 = atas, -1 = bawah). */
enum class TextPosition(val label: String, val anchorY: Float) {
    TOP("Atas", 0.80f),
    CENTER("Tengah", 0f),
    BOTTOM("Bawah", -0.80f),
}

/** fraction = tinggi huruf relatif terhadap sisi terpendek frame. */
enum class TextSize(val label: String, val fraction: Float) {
    SMALL("Kecil", 0.055f),
    MEDIUM("Sedang", 0.08f),
    LARGE("Besar", 0.115f),
}

object TextColors {
    val all: List<Int> = listOf(
        0xFFFFFFFF.toInt(), 0xFFFFD54F.toInt(), 0xFF63B3FF.toInt(),
        0xFFFF6B6B.toInt(), 0xFF000000.toInt(),
    )
}

data class TextItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val position: TextPosition = TextPosition.BOTTOM,
    val color: Int = 0xFFFFFFFF.toInt(),
    val size: TextSize = TextSize.MEDIUM,
    /** Posisi horizontal dalam koordinat NDC: -0.75 kiri, 0 tengah, 0.75 kanan. */
    val anchorX: Float = 0f,
    /** True untuk stiker emoji: tanpa latar dan ukurannya lebih besar dari teks biasa. */
    val plain: Boolean = false,
    /** Path file gambar (overlay foto) di penyimpanan aplikasi; null untuk teks/stiker emoji. */
    val imagePath: String? = null,
    /** Keterangan (subtitle) tampil hanya pada [startMs]..[endMs] di timeline. */
    val caption: Boolean = false,
    val startMs: Long = 0L,
    val endMs: Long = Long.MAX_VALUE,
    val bold: Boolean = false,
    /** Warna latar khusus (ARGB); null = ikuti aturan bawaan. */
    val bg: Int? = null,
    /** Posisi bebas hasil geser langsung di video (pusat item, koordinat NDC -1..1, Y ke atas); null = pakai [anchorX]/[position]. */
    val posX: Float? = null,
    val posY: Float? = null,
    /** Pengali ukuran hasil cubit dua jari di video (1 = ukuran dari pilihan Kecil/Sedang/Besar). */
    val scale: Float = 1f,
) {
    val ax: Float get() = posX ?: anchorX
    val ay: Float get() = posY ?: position.anchorY

    /** Latar semi-transparan agar teks tetap terbaca di video terang/gelap. */
    val backgroundColor: Int
        get() = when {
            bg != null -> bg
            plain -> 0x00000000
            color == 0xFF000000.toInt() -> 0x66FFFFFF
            else -> 0x66000000
        }

    /** Tinggi huruf relatif terhadap sisi terpendek frame. */
    val heightFraction: Float get() = size.fraction * (if (plain) 2.2f else 1f) * scale

    /** Lebar overlay foto relatif terhadap lebar frame. */
    val imageWidthFraction: Float
        get() = when (size) {
            TextSize.SMALL -> 0.2f
            TextSize.MEDIUM -> 0.35f
            TextSize.LARGE -> 0.55f
        } * scale
}

/** Animasi otomatis sepanjang video (versi sederhana dari keyframe). */
enum class AnimationType(val label: String, val premium: Boolean) {
    NONE("Tanpa Animasi", false),
    ZOOM_PULSE("Zoom Denyut", true),
    SLOW_ZOOM("Zoom Perlahan", true),
    DRIFT("Geser Pelan", true),
    SHAKE("Getar", true),
}

/** Speed ramp: klip dibagi beberapa bagian dengan kecepatan berbeda. Pasangan (porsi durasi, kecepatan). */
enum class SpeedRamp(val label: String, val parts: List<Pair<Float, Float>>) {
    SLOW_THEN_FAST("Lambat lalu Cepat", listOf(0.4f to 0.5f, 0.6f to 2f)),
    FAST_SLOW_FAST("Cepat - Lambat - Cepat", listOf(0.3f to 2f, 0.4f to 0.4f, 0.3f to 2f)),
    HERO("Hero", listOf(0.3f to 1f, 0.35f to 0.5f, 0.35f to 1.5f)),
}

enum class FilterType(val label: String, val premium: Boolean) {
    NONE("Asli", false),
    BRIGHT("Cerah", false),
    GRAYSCALE("Hitam Putih", true),
    SEPIA("Sepia", true),
    WARM("Hangat", true),
    COOL("Dingin", true),
    VIVID("Vivid", true),
}

enum class EffectType(val label: String, val premium: Boolean) {
    NONE("Tanpa Efek", false),
    ZOOM("Zoom", true),
    MIRROR("Cermin", true),
    BLUR("Blur", true),
    INVERT("Negatif", true),
}

enum class TransitionType(val label: String, val premium: Boolean) {
    CUT("Potong", false),
    FADE_BLACK("Fade Hitam", true),
    FADE_WHITE("Fade Putih", true),
}

/** Fokus seleksi di timeline: tidak ada, sebuah klip video, atau sebuah klip audio. */
enum class Focus { NONE, CLIP, AUDIO, OVERLAY }

/**
 * Satu klip audio di track audio (musik dari penyimpanan, atau audio hasil ekstrak dari video).
 * Semua waktu dalam milidetik. File sumber tidak pernah diubah; hanya titik potong yang disimpan.
 */
data class AudioTrack(
    val id: String = UUID.randomUUID().toString(),
    val uri: String,
    val name: String,
    /** Durasi file sumber (file audio, atau file video bila hasil ekstrak). */
    val sourceDurationMs: Long,
    /** Posisi awal klip audio di timeline. */
    val startMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = sourceDurationMs,
    val volume: Float = 1f,
    val fadeInMs: Long = 0L,
    val fadeOutMs: Long = 0L,
    /** Kecepatan putar; selain 1 hanya terjadi pada audio yang diekstrak dari klip yang dipercepat/diperlambat. */
    val speed: Float = 1f,
    val extracted: Boolean = false,
) {
    val trimmedMs: Long get() = trimEndMs - trimStartMs

    /** Durasi di timeline setelah kecepatan diterapkan. */
    val durationMs: Long get() = (trimmedMs / speed).toLong()

    val endMs: Long get() = startMs + durationMs

    /** Penguatan (volume x fade) pada posisi [relMs] milidetik sejak awal klip audio di timeline. */
    fun gainAt(relMs: Long): Float {
        val dur = durationMs
        var g = 1f
        if (fadeInMs > 0 && relMs < fadeInMs) g = minOf(g, relMs.toFloat() / fadeInMs)
        if (fadeOutMs > 0 && relMs > dur - fadeOutMs) g = minOf(g, (dur - relMs).toFloat() / fadeOutMs)
        return volume * g.coerceIn(0f, 1f)
    }
}

/**
 * Overlay (picture-in-picture): video atau foto yang tampil di atas video utama pada [startMs]..[endMs]
 * di timeline. Posisi = pusat overlay (koordinat NDC -1..1, Y ke atas), [scale] = lebar overlay relatif
 * terhadap lebar frame hasil. Video overlay diputar dari awal sumbernya selama [durationMs].
 */
data class OverlayClip(
    val id: String = UUID.randomUUID().toString(),
    val uri: String,
    val name: String,
    val isImage: Boolean,
    val sourceDurationMs: Long,
    val width: Int,
    val height: Int,
    val startMs: Long = 0L,
    val durationMs: Long,
    val posX: Float = 0.45f,
    val posY: Float = 0.55f,
    val scale: Float = 0.42f,
    /** Pengali tinggi terhadap rasio asli (1 = proporsional); diubah dengan menarik sisi atas/bawah. */
    val stretch: Float = 1f,
    val opacity: Float = 1f,
    val volume: Float = 1f,
    /** Video overlay punya trek suara. */
    val hasAudio: Boolean = false,
    /** Foto asli sebelum background dihapus (null = belum pernah dihapus). */
    val originalUri: String? = null,
    val originalWidth: Int = 0,
    val originalHeight: Int = 0,
    /** Chroma key (layar hijau/biru) untuk video overlay. */
    val chroma: Boolean = false,
    val chromaColor: Int = CHROMA_GREEN,
    val chromaSimilarity: Float = 0.28f,
    val chromaSmoothness: Float = 0.10f,
) {
    val endMs: Long get() = startMs + durationMs

    /** Lebar / tinggi tampilan. */
    val aspect: Float get() = if (height > 0 && width > 0) width.toFloat() / height else 1f

    /** Lebar / tinggi yang tampil, memperhitungkan [stretch]. */
    val displayAspect: Float get() = aspect / stretch

    /** Foto bisa dibuat selama apa pun; video paling lama sepanjang sumbernya. */
    val maxDurationMs: Long get() = if (isImage) 600_000L else sourceDurationMs

    val isCutout: Boolean get() = originalUri != null

    companion object {
        const val CHROMA_GREEN = 0xFF00B140.toInt()
        const val CHROMA_BLUE = 0xFF0047BB.toInt()
    }
}

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val clips: List<Clip>,
    val aspect: AspectOption = AspectOption.ORIGINAL,
    /** Rotasi searah jarum jam: 0, 90, 180, 270. */
    val rotation: Int = 0,
    val audio: List<AudioTrack> = emptyList(),
    val texts: List<TextItem> = emptyList(),
    val filter: FilterType = FilterType.NONE,
    val effect: EffectType = EffectType.NONE,
    val transition: TransitionType = TransitionType.CUT,
    val animation: AnimationType = AnimationType.NONE,
    /** Filter pengurang bising untuk semua audio (diterapkan saat export). */
    val noiseReduction: Boolean = false,
    /** Id filter preset (lihat [Looks]); kosong = tanpa preset. */
    val look: String = "",
    val lookStrength: Float = 1f,
    val adjust: Adjust = Adjust(),
    val overlays: List<OverlayClip> = emptyList(),
    /** Posisi/ukuran video utama di dalam frame: skala, geser x/y (satuan NDC, 2 = lebar penuh). */
    val mainScale: Float = 1f,
    val mainX: Float = 0f,
    val mainY: Float = 0f,
    /** Tinggi relatif terhadap lebar (peregangan): 1 = proporsional. */
    val mainStretch: Float = 1f,
) {
    val mainMoved: Boolean get() = mainScale != 1f || mainX != 0f || mainY != 0f || mainStretch != 1f
    val totalDurationMs: Long get() = clips.sumOf { it.effectiveMs }

    /** Ujung timeline, termasuk audio yang melewati akhir video. */
    val timelineEndMs: Long get() = maxOf(totalDurationMs, audio.maxOfOrNull { it.endMs } ?: 0L)

    val usesPremium: Boolean get() = filter.premium || effect.premium || transition.premium || animation.premium

    /** Rasio (lebar/tinggi) frame hasil akhir. */
    val outputRatio: Float
        get() {
            aspect.ratio?.let { return it }
            val c = clips.firstOrNull() ?: return 9f / 16f
            val r = c.width.toFloat() / c.height.coerceAtLeast(1)
            return if (rotation % 180 != 0) 1f / r else r
        }
}

/** Preset awal untuk layar Template. */
data class TemplatePreset(
    val id: String,
    val title: String,
    val description: String,
    val aspect: AspectOption = AspectOption.ORIGINAL,
    val speed: Float = 1f,
    val filter: FilterType = FilterType.NONE,
    /** Bila diisi, tiap video yang dipilih dipotong menjadi slot sepanjang ini (ms), dari awal video. */
    val slotMs: Long? = null,
    /** Template foto: menerima foto + video, lalu langsung jadi (animasi, transisi, filter sudah terpasang). */
    val photos: Boolean = false,
    val animation: AnimationType = AnimationType.NONE,
    val transition: TransitionType = TransitionType.CUT,
    val look: String = "",
)

object Templates {
    val all: List<TemplatePreset> = listOf(
        TemplatePreset("reels", "Reels & Shorts", "Format vertikal 9:16 untuk Instagram, TikTok, dan YouTube Shorts", aspect = AspectOption.PORTRAIT),
        TemplatePreset("square", "Feed Persegi", "Rasio 1:1 yang pas untuk feed dan postingan", aspect = AspectOption.SQUARE),
        TemplatePreset("wide", "Layar Lebar", "Rasio 16:9 untuk YouTube dan layar TV", aspect = AspectOption.LANDSCAPE),
        TemplatePreset("slowmo", "Gerak Lambat", "Kecepatan 0,5x untuk momen yang dramatis", speed = 0.5f),
        TemplatePreset("timelapse", "Timelapse", "Kecepatan 3x untuk perjalanan atau proses panjang", speed = 3f),
        TemplatePreset("bright", "Cerah & Segar", "Filter Cerah agar video lebih hidup", filter = FilterType.BRIGHT),
        TemplatePreset("montage", "Montase Cepat", "Pilih beberapa video, tiap video otomatis jadi potongan 1,5 detik. Tinggal ganti video.", aspect = AspectOption.PORTRAIT, filter = FilterType.BRIGHT, slotMs = 1500L),
        TemplatePreset("jedag", "Jedag Jedug", "Pilih foto atau video, otomatis jadi video cepat tiap 0,5 detik dengan denyut zoom dan kilatan putih. Tambahkan musik 120 BPM.", aspect = AspectOption.PORTRAIT, slotMs = 500L, photos = true, animation = AnimationType.ZOOM_PULSE, transition = TransitionType.FADE_WHITE, look = "jelas"),
        TemplatePreset("jedug_getar", "Jedug Getar", "Foto berganti tiap 0,6 detik dengan efek getar dan kilatan. Cocok untuk musik beat keras.", aspect = AspectOption.PORTRAIT, slotMs = 600L, photos = true, animation = AnimationType.SHAKE, transition = TransitionType.FADE_WHITE, look = "aksi"),
        TemplatePreset("slideshow", "Slideshow Santai", "Foto tampil 2,5 detik dengan zoom pelan dan transisi lembut. Tinggal pilih foto.", aspect = AspectOption.PORTRAIT, slotMs = 2500L, photos = true, animation = AnimationType.SLOW_ZOOM, transition = TransitionType.FADE_BLACK, look = "segar"),
        TemplatePreset("kenangan", "Kenangan Hangat", "Gaya retro hangat, foto 2 detik dengan gerak melayang dan transisi putih.", aspect = AspectOption.SQUARE, slotMs = 2000L, photos = true, animation = AnimationType.DRIFT, transition = TransitionType.FADE_WHITE, look = "retro70"),
        TemplatePreset("sinematik", "Sinematik", "Rasio lebar 16:9 dengan nuansa film dingin, foto 3 detik, zoom pelan.", aspect = AspectOption.LANDSCAPE, slotMs = 3000L, photos = true, animation = AnimationType.SLOW_ZOOM, transition = TransitionType.FADE_BLACK, look = "film_dingin"),
        TemplatePreset("estetik_mono", "Estetik Mono", "Hitam putih lembut, foto 1,5 detik dengan denyut halus.", aspect = AspectOption.PORTRAIT, slotMs = 1500L, photos = true, animation = AnimationType.ZOOM_PULSE, transition = TransitionType.FADE_BLACK, look = "hp_lembut"),
        TemplatePreset("senja_romantis", "Senja Romantis", "Warna senja hangat, foto 2,5 detik, gerak melayang.", aspect = AspectOption.PORTRAIT, slotMs = 2500L, photos = true, animation = AnimationType.DRIFT, transition = TransitionType.FADE_WHITE, look = "senja"),
        TemplatePreset("vlog", "Vlog Singkat", "Tiap video otomatis jadi potongan 3 detik dalam format vertikal.", aspect = AspectOption.PORTRAIT, slotMs = 3000L),
    )
}
