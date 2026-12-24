package com.dik.videoedit.videoeditor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.dik.videoedit.models.AudioTrack
import com.dik.videoedit.models.Clip
import com.dik.videoedit.models.OverlayClip
import com.dik.videoedit.videoprocessing.ChromaKeyEffect
import com.dik.videoedit.models.Project
import com.dik.videoedit.videoprocessing.EffectsFactory
import kotlin.math.abs

/**
 * Preview memakai ExoPlayer: satu playlist berisi klip video yang sudah di-trim (dengan efek visual yang
 * sama seperti export), ditambah satu pemutar audio untuk SETIAP klip audio. Pemutar audio dijalankan/dijeda
 * oleh [syncAudio] mengikuti posisi playhead, sehingga posisi, trim, volume, dan fade sama dengan hasil export.
 * Video tidak pernah dimuat penuh ke RAM.
 */
class PreviewController(private val context: Context) {
    val player: ExoPlayer = ExoPlayer.Builder(context).build()

    private class AudioHolder(val player: ExoPlayer, var track: AudioTrack, var signature: String) {
        var lastVolume = -1f
    }

    private val audioPlayers = LinkedHashMap<String, AudioHolder>()

    /** Satu pemutar per video overlay; gambarnya ditampilkan lewat TextureView milik UI. */
    private class OverlayHolder(val player: ExoPlayer, var item: OverlayClip, var signature: String) {
        var lastVolume = -1f
        var lastSeekAt = 0L
    }

    private val overlayPlayers = LinkedHashMap<String, OverlayHolder>()
    private val overlaySurfaces = HashMap<String, TextureView>()
    private val boundSurfaces = HashMap<String, TextureView>()

    private fun newOverlayPlayer(): ExoPlayer = ExoPlayer.Builder(context).build().apply {
        setSeekParameters(SeekParameters.CLOSEST_SYNC)
    }

    /** Pemutar khusus suara: trek gambar dimatikan, jadi aman dipakai untuk audio dari file video. */
    private fun newAudioPlayer(): ExoPlayer = ExoPlayer.Builder(context).build().apply {
        trackSelectionParameters = trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .build()
    }

    private var clips: List<Clip> = emptyList()
    private var clipSignature = ""
    private var effectSignature: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private var latest: Project? = null
    private val applyEffectsRunnable = Runnable { latest?.let { applyEffects(it) } }

    private fun effectKey(p: Project) =
        "${p.rotation}|${p.aspect}|${p.filter}|${p.look}|${p.lookStrength}|${p.adjust}|${p.effect}|${p.animation}|${p.outputRatio}|" +
            "${p.clips.firstOrNull()?.width}x${p.clips.firstOrNull()?.height}"

    private fun mediaItems(p: Project): List<MediaItem> = p.clips.map { c ->
        val b = MediaItem.Builder().setUri(c.uri)
        if (c.isImage) {
            b.setImageDurationMs(c.trimmedMs)
        } else {
            b.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(c.trimStartMs)
                    .setEndPositionMs(c.trimEndMs)
                    .build()
            )
        }
        b.build()
    }

    /** Memuat ulang playlist dengan mempertahankan klip dan posisi saat ini. */
    private fun reloadItems(p: Project, atIndex: Int? = null, atPos: Long? = null) {
        val items = mediaItems(p)
        if (items.isEmpty()) {
            player.clearMediaItems()
            return
        }
        val index = (atIndex ?: player.currentMediaItemIndex).coerceIn(0, items.size - 1)
        val maxPos = ((p.clips.getOrNull(index)?.trimmedMs ?: 1L) - 1).coerceAtLeast(0L)
        val pos = (atPos ?: player.currentPosition).coerceIn(0L, maxPos)
        player.setMediaItems(items, index, pos)
        player.prepare()
    }

    /**
     * Ganti daftar efek dengan bersih: hentikan pemutar dan kosongkan playlist dulu, baru pasang efek dan
     * muat ulang. Mengganti efek saat pemutar masih punya klip membuat jalur efeknya kadang rusak (layar hitam, macet).
     */
    private fun swapEffects(p: Project, effects: List<Effect>) {
        val index = player.currentMediaItemIndex
        val pos = player.currentPosition
        player.stop()
        player.clearMediaItems()
        player.setVideoEffects(effects)
        renderedFrame = false
        if (p.clips.isNotEmpty()) reloadItems(p, index, pos)
    }

    /**
     * Mengganti efek visual. Mengubah efek di tengah playlist yang sudah siap bisa membuat pemutar macet,
     * jadi playlist dimuat ulang dari posisi yang sama supaya jalur efeknya dibangun bersih. Ini juga
     * menggambar ulang bingkai saat video dijeda.
     */
    private fun applyEffects(p: Project) {
        effectSignature = effectKey(p)
        effectsBroken = false
        swapEffects(p, EffectsFactory.previewEffects(p))
        if (p.clips.isNotEmpty()) scheduleWatchdog()
    }

    /** Sudah ada bingkai video yang tergambar sejak efek terakhir dipasang. */
    private var renderedFrame = true

    /** Efek terakhir gagal diproses: preview jalan tanpa efek sampai efeknya diubah lagi. */
    private var effectsBroken = false

    private val watchdogRunnable = Runnable {
        // Setelah ganti efek pemutar kadang macet (tidak pernah siap). Jangan biarkan macet:
        // putar tanpa efek di preview (hasil export tetap memakai efek).
        if (player.mediaItemCount > 0 && !renderedFrame && !effectsBroken) fallbackWithoutEffects()
    }

    private fun scheduleWatchdog() {
        handler.removeCallbacks(watchdogRunnable)
        handler.postDelayed(watchdogRunnable, 3500L)
    }

    private fun fallbackWithoutEffects() {
        val p = latest ?: return
        effectsBroken = true
        effectSignature = effectKey(p)
        swapEffects(p, emptyList())
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                renderedFrame = true
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Bila efek tidak bisa diproses, tetap putar videonya tanpa efek daripada macet.
                // Hanya sekali per perubahan efek, supaya tidak berputar terus (pemutar jadi macet).
                if (!effectsBroken) fallbackWithoutEffects()
            }
        })
    }

    /** Sinkronkan pemutar dengan proyek. Aman dipanggil berulang; hanya bekerja bila ada perubahan. */
    fun update(p: Project) {
        clips = p.clips
        latest = p

        val fx = effectKey(p)
        if (effectSignature == null) {
            // Wajib dipanggil sebelum prepare() pertama.
            player.setVideoEffects(if (effectsBroken) emptyList() else EffectsFactory.previewEffects(p))
            effectSignature = fx
        } else if (fx != effectSignature) {
            // Tunda sebentar: slider penyesuaian mengubah efek berkali-kali saat digeser.
            handler.removeCallbacks(applyEffectsRunnable)
            handler.postDelayed(applyEffectsRunnable, 250L)
        }

        val sig = p.clips.joinToString("|") { "${it.id}:${it.uri}:${it.trimStartMs}:${it.trimEndMs}" }
        if (sig != clipSignature) {
            reloadItems(p)
            clipSignature = sig
        }

        updateAudio(p)
        updateOverlays(p)
    }

    private fun updateOverlays(p: Project) {
        val wanted = p.overlays.filter { !it.isImage }.take(MAX_OVERLAY_PLAYERS)
        val ids = wanted.map { it.id }.toSet()
        overlayPlayers.keys.filter { it !in ids }.forEach {
            overlayPlayers.remove(it)?.player?.release()
            boundSurfaces.remove(it)
        }

        for (o in wanted) {
            val sig = "${o.uri}|${o.durationMs}|${o.chroma}|${o.chromaColor}|${o.chromaSimilarity}|${o.chromaSmoothness}"
            val holder = overlayPlayers.getOrPut(o.id) { OverlayHolder(newOverlayPlayer(), o, "") }
            if (holder.signature != sig) {
                // Chroma key di preview: efek yang sama dengan export, alpha di-premultiply untuk TextureView.
                holder.player.setVideoEffects(
                    if (o.chroma) listOf(ChromaKeyEffect(o.chromaColor, o.chromaSimilarity, o.chromaSmoothness, premultiply = true))
                    else emptyList()
                )
                holder.player.setMediaItem(
                    MediaItem.Builder()
                        .setUri(o.uri)
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(0L)
                                .setEndPositionMs(o.durationMs.coerceAtMost(o.sourceDurationMs))
                                .build()
                        )
                        .build()
                )
                holder.player.prepare()
                holder.signature = sig
            }
            holder.item = o
            bindSurface(o.id)
        }
    }

    private fun bindSurface(id: String) {
        val view = overlaySurfaces[id] ?: return
        val holder = overlayPlayers[id] ?: return
        if (boundSurfaces[id] === view) return
        holder.player.setVideoTextureView(view)
        boundSurfaces[id] = view
    }

    /** UI memberi TextureView untuk overlay [id]; dipasang segera, atau begitu pemutarnya dibuat. */
    fun attachOverlaySurface(id: String, view: TextureView) {
        overlaySurfaces[id] = view
        bindSurface(id)
    }

    fun detachOverlaySurface(id: String, view: TextureView) {
        if (overlaySurfaces[id] === view) overlaySurfaces.remove(id)
        if (boundSurfaces[id] === view) boundSurfaces.remove(id)
        overlayPlayers[id]?.player?.clearVideoTextureView(view)
    }

    /** Menjalankan/menjeda pemutar overlay sesuai posisi playhead [globalMs]. */
    fun syncOverlays(globalMs: Long, videoPlaying: Boolean) {
        for (h in overlayPlayers.values) {
            val o = h.item
            val rel = globalMs - o.startMs
            val inRange = rel >= 0 && rel < o.durationMs
            val volume = if (inRange) o.volume else 0f
            if (abs(volume - h.lastVolume) > 0.005f) {
                h.player.volume = volume
                h.lastVolume = volume
            }
            if (!inRange) {
                if (h.player.playWhenReady) h.player.pause()
            } else if (videoPlaying) {
                val nowMs = android.os.SystemClock.elapsedRealtime()
                if (!h.player.playWhenReady) {
                    // Mulai putar: seek tepat (bukan ke keyframe terdekat) bila posisinya jauh, lalu jalan.
                    if (abs(h.player.currentPosition - rel) > 150L) {
                        h.player.setSeekParameters(SeekParameters.EXACT)
                        h.player.seekTo(rel)
                        h.lastSeekAt = nowMs
                    }
                    h.player.play()
                } else if (h.player.playbackState == Player.STATE_READY &&
                    nowMs - h.lastSeekAt > 1500L && abs(h.player.currentPosition - rel) > DRIFT_MS
                ) {
                    // Koreksi jarang-jarang: seek terus-menerus justru membuat video tersendat.
                    h.player.setSeekParameters(SeekParameters.EXACT)
                    h.player.seekTo(rel)
                    h.lastSeekAt = nowMs
                }
            } else {
                if (h.player.playWhenReady) h.player.pause()
                if (abs(h.player.currentPosition - rel) > 80L) {
                    h.player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    h.player.seekTo(rel)
                }
            }
        }
    }

    private fun updateAudio(p: Project) {
        val wanted = p.audio.take(MAX_AUDIO_PLAYERS)
        val ids = wanted.map { it.id }.toSet()
        audioPlayers.keys.filter { it !in ids }.forEach { audioPlayers.remove(it)?.player?.release() }

        for (t in wanted) {
            val sig = "${t.uri}|${t.trimStartMs}|${t.trimEndMs}|${t.speed}"
            val holder = audioPlayers.getOrPut(t.id) { AudioHolder(newAudioPlayer(), t, "") }
            if (holder.signature != sig) {
                holder.player.setMediaItem(
                    MediaItem.Builder()
                        .setUri(t.uri)
                        .setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(t.trimStartMs)
                                .setEndPositionMs(t.trimEndMs)
                                .build()
                        )
                        .build()
                )
                holder.player.setPlaybackSpeed(t.speed)
                holder.player.prepare()
                holder.signature = sig
            }
            holder.track = t
        }
    }

    /**
     * Menjalankan/menjeda tiap pemutar audio sesuai posisi playhead [globalMs]. Dipanggil berkala dari UI.
     * Pemutar audio hanya berbunyi saat video diputar dan playhead berada di dalam klip audio tersebut.
     */
    fun syncAudio(globalMs: Long, videoPlaying: Boolean) {
        for (h in audioPlayers.values) {
            val t = h.track
            val rel = globalMs - t.startMs
            val inRange = rel >= 0 && rel < t.durationMs

            val volume = if (inRange) t.gainAt(rel).coerceIn(0f, 1f) else t.volume
            if (abs(volume - h.lastVolume) > 0.005f) {
                h.player.volume = volume
                h.lastVolume = volume
            }

            if (videoPlaying && inRange) {
                val srcPos = (rel * t.speed).toLong()
                if (!h.player.playWhenReady) {
                    h.player.seekTo(srcPos)
                    h.player.play()
                } else if (h.player.playbackState == Player.STATE_READY &&
                    abs(h.player.currentPosition - srcPos) > DRIFT_MS
                ) {
                    h.player.seekTo(srcPos)
                }
            } else if (h.player.playWhenReady) {
                h.player.pause()
            }
        }
    }

    /** Kecepatan & volume bisa berbeda tiap klip; terapkan sesuai klip yang sedang diputar. */
    fun syncClipParams() {
        val c = clips.getOrNull(player.currentMediaItemIndex) ?: return
        if (player.playbackParameters.speed != c.playSpeed) player.setPlaybackSpeed(c.playSpeed)
        val vol = if (c.isImage) 0f else c.volume
        if (player.volume != vol) player.volume = vol
    }

    /** Saat scrub, lompat ke keyframe terdekat agar cepat; setelah selesai kembali ke seek presisi. */
    fun setScrubbing(on: Boolean) {
        player.setSeekParameters(if (on) SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT)
    }

    fun globalMs(): Long {
        val index = player.currentMediaItemIndex
        var t = 0L
        for (i in 0 until index.coerceAtMost(clips.size)) t += clips[i].effectiveMs
        val c = clips.getOrNull(index) ?: return t
        return t + (player.currentPosition.coerceAtLeast(0L) / c.playSpeed).toLong()
    }

    fun seekToGlobal(ms: Long) {
        var remaining = ms.coerceAtLeast(0L)
        for ((i, c) in clips.withIndex()) {
            if (remaining < c.effectiveMs || i == clips.lastIndex) {
                player.seekTo(i, (remaining.coerceAtMost(c.effectiveMs) * c.playSpeed).toLong())
                break
            }
            remaining -= c.effectiveMs
        }
    }

    fun seekToClip(index: Int) {
        if (index in clips.indices) player.seekTo(index, 0L)
    }

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
        } else {
            when (player.playbackState) {
                Player.STATE_ENDED -> player.seekTo(0, 0L)
                // Pemutar berhenti karena error / belum disiapkan: siapkan ulang supaya play bekerja.
                Player.STATE_IDLE -> {
                    if (player.mediaItemCount == 0) latest?.let { reloadItems(it) } else player.prepare()
                }
                else -> {}
            }
            player.play()
        }
    }

    fun pause() {
        player.pause()
        audioPlayers.values.forEach { it.player.pause() }
        overlayPlayers.values.forEach { it.player.pause() }
    }

    fun release() {
        handler.removeCallbacks(applyEffectsRunnable)
        handler.removeCallbacks(watchdogRunnable)
        player.release()
        audioPlayers.values.forEach { it.player.release() }
        audioPlayers.clear()
        overlayPlayers.values.forEach { it.player.release() }
        overlayPlayers.clear()
        overlaySurfaces.clear()
        boundSurfaces.clear()
    }

    private companion object {
        /** Batas pemutar audio bersamaan di preview (export tetap memakai semua klip audio). */
        const val MAX_AUDIO_PLAYERS = 8

        /** Batas pemutar video overlay bersamaan di preview. */
        const val MAX_OVERLAY_PLAYERS = 4
        const val DRIFT_MS = 250L
    }
}
