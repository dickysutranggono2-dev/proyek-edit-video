package com.dik.videoedit.viewmodels

import com.dik.videoedit.i18n.tr
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dik.videoedit.AppContainer
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.dik.videoedit.models.AnimationType
import com.dik.videoedit.models.AspectOption
import com.dik.videoedit.models.AudioTrack
import com.dik.videoedit.models.Clip
import com.dik.videoedit.models.EffectType
import com.dik.videoedit.models.Adjust
import com.dik.videoedit.models.AdjustKey
import com.dik.videoedit.models.CaptionStyle
import com.dik.videoedit.models.FilterType
import com.dik.videoedit.storage.Srt
import com.dik.videoedit.videoprocessing.AutoCaption
import com.dik.videoedit.videoprocessing.WhisperModel
import com.dik.videoedit.models.Focus
import com.dik.videoedit.models.OverlayClip
import com.dik.videoedit.models.Project
import com.dik.videoedit.models.SpeedRamp
import com.dik.videoedit.models.TextItem
import com.dik.videoedit.models.TransitionType
import com.dik.videoedit.videoeditor.Importer
import com.dik.videoedit.videoeditor.ProjectOps
import com.dik.videoedit.videoprocessing.BackgroundRemover
import com.dik.videoedit.videoprocessing.VideoProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class EditorViewModel(private val c: AppContainer, private val projectId: String) : ViewModel() {

    data class State(
        val project: Project? = null,
        /** Klip video yang aktif (mengikuti playhead bila tidak ada klip yang dipilih manual). */
        val selected: Int = 0,
        val focus: Focus = Focus.NONE,
        val selectedAudio: String? = null,
        val selectedOverlay: String? = null,
        /** Posisi (ms di timeline) yang harus dilompati preview setelah proyek diperbarui; null = tidak ada. */
        val pendingSeekMs: Long? = null,
        val canUndo: Boolean = false,
        val canRedo: Boolean = false,
        val loading: Boolean = true,
        val busy: Boolean = false,
        /** Pesan proses keterangan otomatis; null = tidak sedang berjalan. */
        val captionStatus: String? = null,
        /** Pesan proses hapus background (null = tidak berjalan). */
        val bgStatus: String? = null,
        /** Model Whisper tiny sudah diunduh ke HP. */
        val modelReady: Boolean = false,
        /** Kemajuan unduhan model 0..1; null = tidak sedang mengunduh. */
        val modelProgress: Float? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Memecah teks panjang menjadi beberapa keterangan pendek dengan waktu sebanding panjang teks. */
    private fun splitCue(text: String, startMs: Long, endMs: Long, style: CaptionStyle): List<TextItem> {
        val maxChars = 34
        val chunks = ArrayList<String>()
        var cur = StringBuilder()
        for (w in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            if (cur.isNotEmpty() && cur.length + 1 + w.length > maxChars) {
                chunks += cur.toString()
                cur = StringBuilder()
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(w)
        }
        if (cur.isNotEmpty()) chunks += cur.toString()
        if (chunks.isEmpty()) return emptyList()
        val total = chunks.sumOf { it.length }.coerceAtLeast(1)
        var t = startMs
        return chunks.mapIndexed { i, chunk ->
            val end = if (i == chunks.lastIndex) endMs else t + ((endMs - startMs) * chunk.length / total)
            captionItem(chunk, t, end.coerceAtLeast(t + 200L), style).also { t = end }
        }
    }

    /** Mengunduh model Whisper tiny sekali (sekitar 43 MB). */
    fun downloadModel() {
        if (_state.value.modelProgress != null) return
        viewModelScope.launch {
            _state.update { it.copy(modelProgress = 0f) }
            try {
                WhisperModel.download(c.context) { prog -> _state.update { st -> st.copy(modelProgress = prog) } }
                _state.update { it.copy(modelReady = true) }
                messages.tryEmit(tr("Model siap dipakai."))
            } catch (e: AutoCaption.CaptionException) {
                messages.tryEmit(tr(e.message ?: "Gagal mengunduh model."))
            } catch (e: Exception) {
                messages.tryEmit(tr("Gagal mengunduh model.") + " " + e.message.orEmpty())
            } finally {
                _state.update { it.copy(modelProgress = null) }
            }
        }
    }

    fun deleteModel() {
        if (_state.value.captionStatus != null || _state.value.modelProgress != null) return
        WhisperModel.delete(c.context)
        _state.update { it.copy(modelReady = false) }
    }

    /** Keterangan otomatis dari suara semua klip video, dikenali langsung di HP dengan Whisper tiny. */
    fun autoCaptions(language: String?, style: CaptionStyle) {
        val cur = _state.value.project ?: return
        if (_state.value.captionStatus != null) return
        if (!_state.value.modelReady) {
            messages.tryEmit(tr("Unduh model dulu."))
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(captionStatus = tr("Memuat model…")) }
            try {
                val items = ArrayList<TextItem>()
                val starts = ProjectOps.clipStarts(cur.clips)
                withContext(Dispatchers.Default) { AutoCaption.Recognizer(c.context) }.use { rec ->
                    cur.clips.forEachIndexed { i, clip ->
                        if (clip.isImage) return@forEachIndexed
                        val segs = rec.transcribe(clip, language) { frac ->
                            val pct = (frac * 100).toInt()
                            _state.update { it.copy(captionStatus = "${tr("Mengenali suara")} ${i + 1}/${cur.clips.size} · $pct%") }
                        }
                        val clipEnd = starts[i] + clip.effectiveMs
                        for (sg in segs) {
                            val a = starts[i] + (sg.startMs / clip.speed).toLong()
                            val b = (starts[i] + (sg.endMs / clip.speed).toLong()).coerceAtMost(clipEnd)
                            if (b - a >= 100L) items += splitCue(sg.text, a, b, style)
                        }
                    }
                }
                if (items.isEmpty()) {
                    messages.tryEmit(tr("Tidak ada ucapan yang terdeteksi."))
                } else {
                    val limited = items.take(MAX_CAPTIONS)
                    commit { p -> p.copy(texts = p.texts.filterNot { it.caption } + limited) }
                    messages.tryEmit("${limited.size} ${tr("keterangan dibuat.")}")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AutoCaption.CaptionException) {
                messages.tryEmit(e.message ?: tr("Gagal membuat keterangan."))
            } catch (e: Throwable) {
                messages.tryEmit("${tr("Gagal membuat keterangan.")} ${e.message.orEmpty()}")
            } finally {
                _state.update { it.copy(captionStatus = null) }
            }
        }
    }

    private val undoStack = ArrayDeque<Project>()
    private val redoStack = ArrayDeque<Project>()

    init {
        viewModelScope.launch {
            val ready = withContext(Dispatchers.IO) { WhisperModel.isReady(c.context) }
            _state.update { it.copy(modelReady = ready) }
        }
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val p = c.projects.get(projectId)
        if (p == null) {
            _state.update { it.copy(loading = false) }
            return
        }
        val readable = withContext(Dispatchers.IO) { p.clips.filter { Importer.canRead(c.context, it.uri) } }
        val readableAudio = withContext(Dispatchers.IO) { p.audio.filter { Importer.canRead(c.context, it.uri) } }
        val readableOverlays = withContext(Dispatchers.IO) { p.overlays.filter { Importer.canRead(c.context, it.uri) } }
        var fixed = p
        if (readable.size != p.clips.size || readableAudio.size != p.audio.size || readableOverlays.size != p.overlays.size) {
            fixed = p.copy(clips = readable, audio = readableAudio, overlays = readableOverlays)
            val lost = (p.clips.size - readable.size) + (p.audio.size - readableAudio.size) + (p.overlays.size - readableOverlays.size)
            messages.tryEmit("$lost file sumber (video/audio) tidak dapat dibaca dan dilepas dari proyek.")
        }
        // Proyek yang punya klip tapi semuanya tak terbaca dianggap gagal dibuka; proyek kosong (semua klip
        // sengaja dihapus) boleh dibuka seperti biasa.
        if (p.clips.isNotEmpty() && fixed.clips.isEmpty()) {
            _state.update { it.copy(project = null, loading = false) }
        } else {
            _state.update { it.copy(project = fixed, loading = false) }
        }
    }

    // ---- infrastruktur ---------------------------------------------------------------------

    private fun save(p: Project) {
        c.appScope.launch { c.projects.save(p) }
    }

    private fun commit(selected: Int? = null, seek: ((Project) -> Long)? = null, change: (Project) -> Project) {
        val cur = _state.value.project ?: return
        val next = change(cur)
        if (next == cur) return
        undoStack.addLast(cur)
        if (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
        apply(next.copy(updatedAt = System.currentTimeMillis()), selected, seek?.invoke(next))
    }

    private fun apply(p: Project, selected: Int? = null, seekMs: Long? = null) {
        _state.update {
            val audioOk = it.selectedAudio != null && p.audio.any { a -> a.id == it.selectedAudio }
            val overlayOk = it.selectedOverlay != null && p.overlays.any { o -> o.id == it.selectedOverlay }
            it.copy(
                project = p,
                selected = (selected ?: it.selected).coerceIn(0, (p.clips.size - 1).coerceAtLeast(0)),
                focus = if ((it.focus == Focus.AUDIO && !audioOk) || (it.focus == Focus.OVERLAY && !overlayOk) || (it.focus == Focus.CLIP && p.clips.isEmpty())) Focus.NONE else it.focus,
                selectedAudio = if (audioOk) it.selectedAudio else null,
                selectedOverlay = if (overlayOk) it.selectedOverlay else null,
                pendingSeekMs = seekMs ?: it.pendingSeekMs,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        save(p)
    }

    fun undo() {
        val cur = _state.value.project ?: return
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(cur)
        apply(prev)
    }

    fun redo() {
        val cur = _state.value.project ?: return
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(cur)
        apply(next)
    }

    /** Mengikuti klip yang sedang diputar; tidak mengubah fokus (handle trim tidak berpindah sendiri). */
    fun select(index: Int) {
        _state.update {
            val last = (it.project?.clips?.lastIndex ?: 0).coerceAtLeast(0)
            it.copy(selected = index.coerceIn(0, last))
        }
    }

    fun focusClip(index: Int) {
        _state.update {
            val last = (it.project?.clips?.lastIndex ?: 0).coerceAtLeast(0)
            it.copy(selected = index.coerceIn(0, last), focus = Focus.CLIP, selectedAudio = null, selectedOverlay = null)
        }
    }

    fun focusAudio(id: String) {
        _state.update { it.copy(focus = Focus.AUDIO, selectedAudio = id, selectedOverlay = null) }
    }

    fun focusOverlay(id: String) {
        _state.update { it.copy(focus = Focus.OVERLAY, selectedOverlay = id, selectedAudio = null) }
    }

    fun clearFocus() {
        _state.update { it.copy(focus = Focus.NONE, selectedAudio = null, selectedOverlay = null) }
    }

    fun consumeSeek() {
        _state.update { it.copy(pendingSeekMs = null) }
    }

    private fun commitClip(change: (Clip) -> Clip) {
        val i = _state.value.selected
        commit { p -> ProjectOps.updateClip(p, i, change) }
    }

    // ---- editing ---------------------------------------------------------------------------

    fun trim(startMs: Long, endMs: Long) {
        val i = _state.value.selected
        commit { ProjectOps.trim(it, i, startMs, endMs) }
    }

    /**
     * Trim hasil tarik handle di timeline. [rightEdge] menentukan ke mana playhead dipindah setelahnya:
     * ke awal klip (handle kiri) atau ke ujung klip (handle kanan), sehingga preview langsung menampilkan hasilnya.
     */
    fun trimClip(index: Int, startMs: Long, endMs: Long, rightEdge: Boolean) {
        commit(
            selected = index,
            seek = { p ->
                val s = ProjectOps.clipStartMs(p, index)
                if (rightEdge) (s + (p.clips[index].effectiveMs - 40L)).coerceAtLeast(s) else s
            },
        ) { ProjectOps.trim(it, index, startMs, endMs) }
    }

    /** [atSourceMs] = posisi pada video sumber (trimStart + posisi di dalam klip). */
    fun split(index: Int, atSourceMs: Long) {
        val cur = _state.value.project ?: return
        if (ProjectOps.split(cur, index, atSourceMs) == null) {
            messages.tryEmit(tr("Geser posisi putar ke tengah klip dulu, lalu tekan Pisah."))
            return
        }
        commit(selected = index) { ProjectOps.split(it, index, atSourceMs) ?: it }
    }

    /** Membuang bagian tengah klip [index] antara dua posisi sumber (ms). */
    fun cut(index: Int, fromSrc: Long, toSrc: Long) {
        val cur = _state.value.project ?: return
        if (ProjectOps.cut(cur, index, fromSrc, toSrc) == null) {
            messages.tryEmit(tr("Bagian yang dibuang terlalu pendek atau menghabiskan seluruh klip."))
            return
        }
        commit(selected = index) { ProjectOps.cut(it, index, fromSrc, toSrc) ?: it }
    }

    fun deleteSelected() {
        val cur = _state.value.project ?: return
        val i = _state.value.selected
        commit(selected = (i - 1).coerceAtLeast(0)) { ProjectOps.delete(it, i) }
    }

    fun moveSelected(delta: Int) {
        val i = _state.value.selected
        commit(selected = i + delta) { ProjectOps.move(it, i, delta) }
    }

    fun setSpeed(speed: Float, applyToAll: Boolean) {
        if (applyToAll) {
            commit { p -> p.copy(clips = p.clips.map { if (it.isImage) it else it.copy(speed = speed) }) }
        } else {
            commitClip { if (it.isImage) it else it.copy(speed = speed) }
        }
    }

    fun setClipVolume(v: Float) = commitClip { it.copy(volume = v.coerceIn(0f, 1f)) }

    fun addClips(uris: List<Uri>) {
        val before = _state.value.project?.clips?.size ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = Importer.importVideos(c.context, uris)
            _state.update { it.copy(busy = false) }
            if (result.failed > 0) messages.tryEmit(Importer.failedMessage(result.failed))
            if (result.clips.isNotEmpty()) {
                commit(selected = before) { it.copy(clips = it.clips + result.clips) }
            }
        }
    }

    /** Mengganti klip [index] dengan video/foto baru (dipakai saat satu-satunya klip dihapus). */
    fun replaceClip(index: Int, uris: List<Uri>) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = Importer.importVideos(c.context, uris)
            _state.update { it.copy(busy = false) }
            if (result.failed > 0) messages.tryEmit(Importer.failedMessage(result.failed))
            if (result.clips.isNotEmpty()) {
                commit(selected = index) { p ->
                    val l = p.clips.toMutableList()
                    if (index in l.indices) {
                        l.removeAt(index)
                        l.addAll(index, result.clips)
                    } else l.addAll(result.clips)
                    p.copy(clips = l)
                }
            }
        }
    }

    fun setAspect(a: AspectOption) = commit { it.copy(aspect = a) }

    fun rotate() = commit { it.copy(rotation = (it.rotation + 90) % 360) }

    // ---- audio -----------------------------------------------------------------------------

    /** Menambah musik/audio dari penyimpanan; ditaruh di posisi playhead [atMs]. */
    fun addAudio(uri: Uri, atMs: Long) {
        val cur = _state.value.project ?: return
        if (cur.audio.size >= ProjectOps.MAX_AUDIO_TRACKS) {
            messages.tryEmit("${tr("Maksimal")} ${ProjectOps.MAX_AUDIO_TRACKS} ${tr("klip audio")}.")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val imported = Importer.importAudio(c.context, uri)
            val isVideo = withContext(Dispatchers.IO) {
                c.context.contentResolver.getType(uri)?.startsWith("video/") == true
            }
            val hasSound = imported != null && withContext(Dispatchers.IO) { VideoProbe.hasAudio(c.context, uri) }
            _state.update { it.copy(busy = false) }
            if (imported == null) {
                messages.tryEmit(tr("File tidak dapat dibuka."))
            } else if (!hasSound) {
                messages.tryEmit(tr("File ini tidak memiliki suara."))
            } else {
                val track = imported.copy(
                    extracted = isVideo,
                    name = if (isVideo) "Audio - ${imported.name}" else imported.name,
                )
                commit { p -> p.copy(audio = p.audio + track.copy(startMs = atMs.coerceIn(0L, p.totalDurationMs))) }
                focusAudio(track.id)
                if (isVideo) messages.tryEmit(tr("Suara dari video ditambahkan sebagai track audio."))
            }
        }
    }

    /**
     * Mengekstrak audio dari klip video ke track audio tersendiri (posisi & potongan sama dengan klip),
     * lalu membisukan suara asli klip agar tidak terdengar ganda.
     */
    fun extractAudio(clipIndex: Int) {
        val cur = _state.value.project ?: return
        val clip = cur.clips.getOrNull(clipIndex) ?: return
        if (cur.audio.size >= ProjectOps.MAX_AUDIO_TRACKS) {
            messages.tryEmit("${tr("Maksimal")} ${ProjectOps.MAX_AUDIO_TRACKS} ${tr("klip audio")}.")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val hasAudio = withContext(Dispatchers.IO) { VideoProbe.hasAudio(c.context, Uri.parse(clip.uri)) }
            _state.update { it.copy(busy = false) }
            if (!hasAudio) {
                messages.tryEmit(tr("Klip ini tidak memiliki suara untuk diekstrak."))
                return@launch
            }
            val track = AudioTrack(
                uri = clip.uri,
                name = "Audio - ${clip.name}",
                sourceDurationMs = clip.sourceDurationMs,
                startMs = ProjectOps.clipStartMs(cur, clipIndex),
                trimStartMs = clip.trimStartMs,
                trimEndMs = clip.trimEndMs,
                volume = if (clip.volume < 0.05f) 1f else clip.volume,
                speed = clip.speed,
                extracted = true,
            )
            commit { p ->
                ProjectOps.updateClip(p, clipIndex) { it.copy(volume = 0f) }.copy(audio = p.audio + track)
            }
            focusAudio(track.id)
            messages.tryEmit(tr("Audio diekstrak ke track audio. Suara asli klip dibisukan."))
        }
    }

    fun setAudioVolume(id: String, v: Float) =
        commit { p -> ProjectOps.updateAudio(p, id) { it.copy(volume = v.coerceIn(0f, 1f)) } }

    fun setAudioFade(id: String, fadeInMs: Long, fadeOutMs: Long) =
        commit { p -> ProjectOps.updateAudio(p, id) { it.copy(fadeInMs = fadeInMs, fadeOutMs = fadeOutMs) } }

    /** Geser klip audio di timeline. */
    fun moveAudio(id: String, startMs: Long) = commit { ProjectOps.moveAudio(it, id, startMs) }

    /** Trim klip audio lewat handle (sekaligus posisi awalnya bila handle kiri digeser). */
    fun trimAudio(id: String, startMs: Long, trimStartMs: Long, trimEndMs: Long) =
        commit { ProjectOps.trimAudio(it, id, startMs, trimStartMs, trimEndMs) }

    fun splitAudio(id: String, atMs: Long) {
        val cur = _state.value.project ?: return
        if (ProjectOps.splitAudio(cur, id, atMs) == null) {
            messages.tryEmit(tr("Geser playhead ke bagian tengah klip audio dulu, lalu tekan Pisah."))
            return
        }
        commit { ProjectOps.splitAudio(it, id, atMs) ?: it }
    }

    fun removeAudio(id: String) {
        commit { ProjectOps.removeAudio(it, id) }
    }

    fun duplicateAudio(id: String) {
        val cur = _state.value.project ?: return
        if (cur.audio.size >= ProjectOps.MAX_AUDIO_TRACKS) {
            messages.tryEmit("${tr("Maksimal")} ${ProjectOps.MAX_AUDIO_TRACKS} ${tr("klip audio")}.")
            return
        }
        val copy = ProjectOps.duplicateAudio(cur, id)?.second ?: return
        commit { p -> p.copy(audio = p.audio + copy) }
        focusAudio(copy.id)
    }

    // ---- overlay (video/foto di atas video utama) --------------------------------------------------

    /** Menambah overlay dari galeri, dimulai di posisi playhead [atMs]. */
    fun addOverlays(uris: List<Uri>, atMs: Long) {
        val first = _state.value.project ?: return
        if (first.clips.isEmpty()) {
            messages.tryEmit(tr("Tambahkan video utama dulu sebelum overlay."))
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = Importer.importVideos(c.context, uris)
            _state.update { it.copy(busy = false) }
            if (result.failed > 0) messages.tryEmit(Importer.failedMessage(result.failed))
            val cur = _state.value.project ?: return@launch
            val total = cur.totalDurationMs
            val added = ArrayList<OverlayClip>()
            for (clip in result.clips) {
                if (cur.overlays.size + added.size >= ProjectOps.MAX_OVERLAYS) {
                    messages.tryEmit("${tr("Maksimal")} ${ProjectOps.MAX_OVERLAYS} overlay.")
                    break
                }
                val start = atMs.coerceIn(0L, (total - ProjectOps.MIN_OVERLAY_MS).coerceAtLeast(0L))
                val want = if (clip.isImage) 3000L else clip.sourceDurationMs
                val dur = want.coerceAtMost((total - start).coerceAtLeast(ProjectOps.MIN_OVERLAY_MS))
                val hasAudio = !clip.isImage &&
                    withContext(Dispatchers.IO) { VideoProbe.hasAudio(c.context, Uri.parse(clip.uri)) }
                val ov = OverlayClip(
                    hasAudio = hasAudio,
                    uri = clip.uri, name = clip.name, isImage = clip.isImage,
                    sourceDurationMs = if (clip.isImage) 600_000L else clip.sourceDurationMs,
                    width = clip.width, height = clip.height, startMs = start, durationMs = dur,
                )
                if (ProjectOps.assignOverlayLanes(cur.overlays + added + ov).second > ProjectOps.MAX_OVERLAY_LANES) {
                    messages.tryEmit(tr("Maksimal 3 overlay tampil bersamaan."))
                    continue
                }
                added += ov
            }
            if (added.isNotEmpty()) {
                commit { p -> p.copy(overlays = p.overlays + added) }
                focusOverlay(added.last().id)
            }
        }
    }

    private fun changeOverlay(id: String, timing: Boolean = false, change: (OverlayClip) -> OverlayClip) {
        val cur = _state.value.project ?: return
        val old = cur.overlays.firstOrNull { it.id == id } ?: return
        val new = change(old)
        if (new == old) return
        val list = cur.overlays.map { if (it.id == id) new else it }
        if (timing && ProjectOps.assignOverlayLanes(list).second > ProjectOps.MAX_OVERLAY_LANES) {
            messages.tryEmit(tr("Maksimal 3 overlay tampil bersamaan."))
            return
        }
        commit { p -> p.copy(overlays = list) }
    }

    /** Geser overlay di timeline: waktu mulai baru. */
    fun moveOverlay(id: String, startMs: Long) = changeOverlay(id, timing = true) { o ->
        val total = _state.value.project?.totalDurationMs ?: 0L
        o.copy(startMs = startMs.coerceIn(0L, (total - o.durationMs).coerceAtLeast(0L)))
    }

    /** Ubah lama tampil overlay (dibatasi sumber video dan akhir timeline). */
    fun setOverlayDuration(id: String, durationMs: Long) = changeOverlay(id, timing = true) { o ->
        val total = _state.value.project?.totalDurationMs ?: 0L
        val room = (total - o.startMs).coerceAtLeast(ProjectOps.MIN_OVERLAY_MS)
        o.copy(durationMs = durationMs.coerceIn(ProjectOps.MIN_OVERLAY_MS, minOf(o.maxDurationMs, room).coerceAtLeast(ProjectOps.MIN_OVERLAY_MS)))
    }

    /** Posisi bebas hasil geser dan ukuran hasil cubit di video. */
    fun transformOverlay(id: String, x: Float, y: Float, scale: Float, stretch: Float = 1f) = changeOverlay(id) {
        it.copy(
            posX = x.coerceIn(-1f, 1f), posY = y.coerceIn(-1f, 1f),
            scale = scale.coerceIn(0.1f, 1.5f), stretch = stretch.coerceIn(0.1f, 4f),
        )
    }

    fun setOverlayOpacity(id: String, v: Float) = changeOverlay(id) { it.copy(opacity = v.coerceIn(0.05f, 1f)) }

    fun setOverlayVolume(id: String, v: Float) = changeOverlay(id) { it.copy(volume = v.coerceIn(0f, 1f)) }

    fun setOverlayChroma(
        id: String,
        enabled: Boolean? = null,
        color: Int? = null,
        similarity: Float? = null,
        smoothness: Float? = null,
    ) = changeOverlay(id) {
        it.copy(
            chroma = enabled ?: it.chroma,
            chromaColor = color ?: it.chromaColor,
            chromaSimilarity = (similarity ?: it.chromaSimilarity).coerceIn(0.02f, 0.7f),
            chromaSmoothness = (smoothness ?: it.chromaSmoothness).coerceIn(0f, 0.35f),
        )
    }

    /** Hapus background foto overlay: model diunduh sekali (±5 MB), lalu diproses di HP. */
    fun removeOverlayBackground(id: String) {
        val ov = _state.value.project?.overlays?.firstOrNull { it.id == id && it.isImage } ?: return
        if (_state.value.bgStatus != null) return
        viewModelScope.launch {
            try {
                if (!BackgroundRemover.isReady(c.context)) {
                    _state.update { it.copy(bgStatus = tr("Mengunduh model…")) }
                    BackgroundRemover.download(c.context) { p ->
                        _state.update { it.copy(bgStatus = "${tr("Mengunduh model…")} ${(p * 100).toInt()}%") }
                    }
                }
                _state.update { it.copy(bgStatus = tr("Menghapus background…")) }
                val res = BackgroundRemover.remove(c.context, Uri.parse(ov.uri))
                commit { p ->
                    p.copy(overlays = p.overlays.map {
                        if (it.id != id) it else it.copy(
                            uri = res.uri, width = res.width, height = res.height,
                            originalUri = it.originalUri ?: it.uri,
                            originalWidth = if (it.originalUri == null) it.width else it.originalWidth,
                            originalHeight = if (it.originalUri == null) it.height else it.originalHeight,
                        )
                    })
                }
                messages.tryEmit(tr("Background dihapus."))
            } catch (e: BackgroundRemover.RemoveException) {
                messages.tryEmit(tr(e.message ?: "Gagal menghapus background."))
            } catch (e: Exception) {
                messages.tryEmit(tr("Gagal menghapus background."))
            } catch (e: OutOfMemoryError) {
                messages.tryEmit(tr("Foto terlalu besar untuk diproses."))
            } finally {
                _state.update { it.copy(bgStatus = null) }
            }
        }
    }

    /** Kembalikan foto asli (background muncul lagi). */
    fun restoreOverlayBackground(id: String) = changeOverlay(id) {
        val orig = it.originalUri ?: return@changeOverlay it
        it.copy(
            uri = orig,
            width = it.originalWidth.takeIf { w -> w > 0 } ?: it.width,
            height = it.originalHeight.takeIf { h -> h > 0 } ?: it.height,
            originalUri = null, originalWidth = 0, originalHeight = 0,
        )
    }

    fun removeOverlay(id: String) = commit { p -> p.copy(overlays = p.overlays.filterNot { it.id == id }) }

    fun addText(item: TextItem) = commit { it.copy(texts = it.texts + item) }

    /** Speed ramp pada klip terpilih: klip dibagi beberapa bagian dengan kecepatan berbeda. */
    fun speedRamp(ramp: SpeedRamp) {
        val cur = _state.value.project ?: return
        val i = _state.value.selected
        if (cur.clips.getOrNull(i)?.isImage == true) {
            messages.tryEmit(tr("Speed ramp hanya untuk video, bukan foto."))
            return
        }
        if (ProjectOps.speedRamp(cur, i, ramp) == null) {
            messages.tryEmit("Klip terlalu pendek untuk speed ramp (minimal ${ProjectOps.MIN_RAMP_MS / 1000} detik).")
            return
        }
        commit(selected = i, seek = { p -> ProjectOps.clipStartMs(p, i) }) { ProjectOps.speedRamp(it, i, ramp) ?: it }
    }

    fun setAnimation(a: AnimationType) = commit { it.copy(animation = a) }

    fun setNoiseReduction(on: Boolean) = commit { it.copy(noiseReduction = on) }

    /** Overlay foto: gambar diperkecil lalu disalin ke penyimpanan aplikasi agar tetap ada setelah aplikasi ditutup. */
    fun addImageOverlay(uri: Uri) {
        val cur = _state.value.project ?: return
        if (cur.texts.count { !it.caption } >= MAX_ITEMS) {
            messages.tryEmit("${tr("Maksimal")} $MAX_ITEMS ${tr("teks, stiker, atau overlay")}.")
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val path = withContext(Dispatchers.IO) { saveOverlayImage(uri) }
            _state.update { it.copy(busy = false) }
            if (path == null) {
                messages.tryEmit(tr("Gambar tidak dapat dibuka."))
            } else {
                commit { p -> p.copy(texts = p.texts + TextItem(text = "", plain = true, imagePath = path, position = com.dik.videoedit.models.TextPosition.CENTER)) }
            }
        }
    }

    private fun saveOverlayImage(uri: Uri): String? = try {
        val resolver = c.context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (bmp == null) {
            null
        } else {
            val dir = File(c.context.filesDir, "overlays").apply { mkdirs() }
            val file = File(dir, UUID.randomUUID().toString() + ".png")
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            file.absolutePath
        }
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val MAX_ITEMS = 12
        const val MAX_CAPTIONS = 80
    }

    /** Memindahkan teks/stiker/overlay ke posisi bebas (pusat, koordinat NDC) hasil geser di video. */
    fun setMainTransform(x: Float, y: Float, scale: Float, stretch: Float = 1f) = commit {
        it.copy(
            mainX = x.coerceIn(-3f, 3f), mainY = y.coerceIn(-3f, 3f),
            mainScale = scale.coerceIn(0.2f, 5f), mainStretch = stretch.coerceIn(0.1f, 6f),
        )
    }

    fun resetMainTransform() = setMainTransform(0f, 0f, 1f, 1f)

    fun moveText(id: String, x: Float, y: Float, scale: Float) = commit { p ->
        p.copy(texts = p.texts.map {
            if (it.id == id) it.copy(posX = x.coerceIn(-1f, 1f), posY = y.coerceIn(-1f, 1f), scale = scale.coerceIn(0.3f, 4f)) else it
        })
    }

    fun removeText(id: String) = commit { p -> p.copy(texts = p.texts.filterNot { it.id == id }) }

    fun setFilter(f: FilterType) = commit { it.copy(filter = f) }

    // ---- filter preset & penyesuaian warna ----------------------------------------------------

    fun setLook(id: String) = commit { it.copy(look = id, filter = FilterType.NONE, lookStrength = if (id.isEmpty()) 1f else it.lookStrength) }

    fun setLookStrength(v: Float) = commit { it.copy(lookStrength = v.coerceIn(0f, 1f)) }

    fun setAdjust(key: AdjustKey, v: Float) = commit { it.copy(adjust = key.set(it.adjust, v.coerceIn(-1f, 1f))) }

    fun resetAdjust() = commit { it.copy(adjust = Adjust()) }

    // ---- keterangan (subtitle) -------------------------------------------------------------------

    private fun captionItem(text: String, startMs: Long, endMs: Long, style: CaptionStyle) = TextItem(
        text = text.take(60), position = style.position, color = style.color, size = style.size,
        caption = true, startMs = startMs, endMs = endMs, bold = style.bold, bg = style.bg,
    )

    fun addCaption(text: String, startMs: Long, durationMs: Long, style: CaptionStyle) {
        val cur = _state.value.project ?: return
        if (cur.texts.count { it.caption } >= MAX_CAPTIONS) {
            messages.tryEmit("${tr("Maksimal")} $MAX_CAPTIONS ${tr("keterangan")}.")
            return
        }
        val total = cur.totalDurationMs
        val s = startMs.coerceIn(0L, (total - 300L).coerceAtLeast(0L))
        val e = (s + durationMs).coerceAtMost(total).coerceAtLeast(s + 300L)
        commit { it.copy(texts = it.texts + captionItem(text, s, e, style)) }
    }

    fun setCaptionStyle(style: CaptionStyle) = commit { p ->
        p.copy(texts = p.texts.map {
            if (it.caption) it.copy(position = style.position, color = style.color, size = style.size, bold = style.bold, bg = style.bg) else it
        })
    }

    /** Impor file .srt/.vtt: semua baris keterangan ditambahkan (menggantikan keterangan lama). */
    fun importCaptions(uri: Uri, style: CaptionStyle) {
        val cur = _state.value.project ?: return
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching { c.context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            }
            val cues = content?.let { Srt.parse(it) }.orEmpty()
            if (cues.isEmpty()) {
                messages.tryEmit(tr("File keterangan tidak terbaca. Gunakan file .srt atau .vtt."))
                return@launch
            }
            val total = cur.totalDurationMs
            val items = cues.filter { it.startMs < total }.take(MAX_CAPTIONS)
                .map { captionItem(it.text, it.startMs, it.endMs.coerceAtMost(total), style) }
            commit { p -> p.copy(texts = p.texts.filterNot { it.caption } + items) }
            messages.tryEmit("${items.size} ${tr("keterangan diimpor.")}")
        }
    }

    fun setEffect(e: EffectType) = commit { it.copy(effect = e) }

    fun setTransition(t: TransitionType) = commit { it.copy(transition = t) }
}
