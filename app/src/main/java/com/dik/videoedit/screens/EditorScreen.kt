package com.dik.videoedit.screens

import com.dik.videoedit.i18n.tr
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import com.dik.videoedit.components.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import kotlin.math.roundToInt
import androidx.compose.foundation.border
import android.net.Uri
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.dik.videoedit.LocalAppContainer
import com.dik.videoedit.components.PremiumDialog
import com.dik.videoedit.components.Timeline
import com.dik.videoedit.components.TrimPreview
import com.dik.videoedit.components.rememberPremiumStatus
import com.dik.videoedit.models.AspectOption
import com.dik.videoedit.models.Focus
import com.dik.videoedit.models.OverlayClip
import com.dik.videoedit.models.Project
import com.dik.videoedit.videoeditor.PreviewController
import com.dik.videoedit.videoeditor.formatTime
import com.dik.videoedit.videoprocessing.TextFit
import com.dik.videoedit.viewmodels.EditorViewModel
import kotlinx.coroutines.delay

enum class Tool { OVERLAY, CUT, CROP, SPEED, CLIP_VOLUME, AUDIO_VOLUME, AUDIO_FADE, TEXT, CAPTION, STICKER, ANIMATION, FILTER, EFFECT }

private class ToolItem(val label: String, val icon: ImageVector, val enabled: Boolean = true, val onClick: () -> Unit)

@Composable
fun EditorScreen(projectId: String, onBack: () -> Unit, onExport: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: EditorViewModel = viewModel(
        key = "editor-$projectId",
        factory = viewModelFactory { initializer { EditorViewModel(container, projectId) } },
    )
    val ui by vm.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val project = ui.project
    when {
        ui.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        project == null -> Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(tr("Proyek tidak dapat dibuka. Video sumbernya mungkin sudah dihapus atau dipindahkan."))
            Spacer(Modifier.height(16.dp))
            Button(onClick = onBack) { Text(tr("Kembali")) }
        }
        else -> EditorContent(vm, ui, project, snackbar, onBack, onExport)
    }
}

@Composable
private fun EditorContent(
    vm: EditorViewModel,
    ui: EditorViewModel.State,
    project: Project,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onExport: () -> Unit,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val controller = remember { PreviewController(context) }
    DisposableEffect(controller) { onDispose { controller.release() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.pause() }
    val posState = remember { mutableLongStateOf(0L) }
    var scrubbing by remember { mutableStateOf(false) }
    var trimPreview by remember { mutableStateOf<TrimPreview?>(null) }

    // Sinkronkan preview dengan proyek, lalu lompat ke posisi yang diminta (mis. setelah trim/pisah).
    LaunchedEffect(project, ui.pendingSeekMs) {
        controller.update(project)
        val seek = ui.pendingSeekMs
        if (seek != null) {
            controller.seekToGlobal(seek)
            posState.longValue = seek
            vm.consumeSeek()
        }
    }

    // Posisi putar (diperbarui berkala; ringan).
    var playingIndex by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    LaunchedEffect(controller) {
        while (true) {
            controller.syncClipParams()
            isPlaying = controller.player.isPlaying
            if (!scrubbing) posState.longValue = controller.globalMs()
            controller.syncAudio(posState.longValue, isPlaying)
            controller.syncOverlays(
                posState.longValue,
                controller.player.playWhenReady && controller.player.playbackState != androidx.media3.common.Player.STATE_ENDED,
            )
            val idx = controller.player.currentMediaItemIndex
            if (isPlaying && idx != playingIndex) vm.select(idx)
            playingIndex = idx
            delay(40)
        }
    }

    // Premium
    val premiumUntil by container.premium.until.collectAsState(initial = 0L)
    val (premiumActive, premiumMinutes) = rememberPremiumStatus(premiumUntil)
    var showPremium by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val requirePremium: (() -> Unit) -> Unit = { action ->
        if (premiumActive) action() else { pendingAction = action; showPremium = true }
    }

    var tool by remember { mutableStateOf<Tool?>(null) }

    val addVideo = com.dik.videoedit.components.rememberMediaPicker { uris ->
        if (uris.isNotEmpty()) vm.addClips(uris)
    }
    val addOverlay = com.dik.videoedit.components.rememberMediaPicker { uris ->
        if (uris.isNotEmpty()) vm.addOverlays(uris, posState.longValue)
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addAudio(uri, posState.longValue)
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addImageOverlay(uri)
    }
    val pickCaptions = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCaptions(uri, com.dik.videoedit.models.CaptionStyles.all.first())
    }
    val launchAddVideo = { addVideo() }
    val launchPickAudio = { pickAudio.launch(arrayOf("audio/*")) }
    // Ambil suara dari video lain di penyimpanan (seperti "Ekstrak audio" di CapCut).
    val launchPickVideoAudio = { pickAudio.launch(arrayOf("video/*")) }
    // Tombol "Tambah audio" di timeline menerima file audio maupun video.
    val launchPickAnyAudio = { pickAudio.launch(arrayOf("audio/*", "video/*")) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // Top bar
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { controller.pause(); onExport() },
                    enabled = project.clips.isNotEmpty(),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.height(40.dp),
                ) { Text(tr("Export"), fontWeight = FontWeight.SemiBold) }
            }

            // Preview
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                val ratio = project.outputRatio
                val parentRatio = maxWidth / maxHeight
                val sizeMod = if (ratio > parentRatio) Modifier.fillMaxWidth().aspectRatioCompat(ratio)
                else Modifier.fillMaxHeight().aspectRatioCompat(ratio, matchHeightFirst = true)
                Box(
                    Modifier.align(Alignment.Center).then(sizeMod).clip(RoundedCornerShape(14.dp)).background(Color.Black)
                        .clickable { controller.togglePlay() },
                ) {
                    // Posisi/ukuran video utama: geser = pindah, cubit = besar/kecil, titik putih = tarik sisi/sudut.
                    var mainLive by remember { mutableStateOf<MainXf?>(null) }
                    LaunchedEffect(project.mainX, project.mainY, project.mainScale, project.mainStretch) { mainLive = null }
                    val curMain = rememberUpdatedState(MainXf(project.mainX, project.mainY, project.mainScale, project.mainStretch))
                    val showMainHandles = !isPlaying && ui.selectedOverlay == null
                    val showHandlesState = rememberUpdatedState(showMainHandles)
                    AndroidView(
                        factory = { ctx ->
                            (android.view.LayoutInflater.from(ctx).inflate(com.dik.videoedit.R.layout.player_texture, null) as PlayerView).apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                setShutterBackgroundColor(android.graphics.Color.BLACK)
                                player = controller.player
                            }
                        },
                        modifier = Modifier.matchParentSize().graphicsLayer {
                            val m = mainLive ?: curMain.value
                            scaleX = m.s
                            scaleY = m.s * m.st
                            translationX = m.x * size.width / 2f
                            translationY = -m.y * size.height / 2f
                        },
                    )
                    Box(
                        Modifier.matchParentSize()
                            .drawBehind {
                                if (!showMainHandles) return@drawBehind
                                val m = mainLive ?: curMain.value
                                val ins = HANDLE_INSET.toPx()
                                val bw = size.width * m.s
                                val bh = size.height * m.s * m.st
                                val cx = (m.x + 1f) / 2f * size.width
                                val cy = (1f - m.y) / 2f * size.height
                                drawRect(
                                    Color.White, Offset(cx - bw / 2f, cy - bh / 2f),
                                    androidx.compose.ui.geometry.Size(bw, bh), style = Stroke(1.5.dp.toPx()),
                                )
                                mainGripPoints(cx, cy, bw, bh, ins, size.width, size.height).forEach { (_, p) ->
                                    drawCircle(Color.White, 10.dp.toPx(), p)
                                    drawCircle(Color(0xFF00B4A0), 10.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                                }
                            }
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = true)
                                    val w = size.width.toFloat()
                                    val h = size.height.toFloat()
                                    val start = mainLive ?: curMain.value
                                    var cur = start
                                    val bw0 = w * start.s
                                    val bh0 = h * start.s * start.st
                                    val cx0 = (start.x + 1f) / 2f * w
                                    val cy0 = (1f - start.y) / 2f * h
                                    val minSide = 36.dp.toPx()
                                    val grab = if (!showHandlesState.value) null else
                                        mainGripPoints(cx0, cy0, bw0, bh0, 14.dp.toPx(), w, h)
                                            .minByOrNull { (it.second - down.position).getDistance() }
                                            ?.takeIf { (it.second - down.position).getDistance() <= 30.dp.toPx() }
                                    var moved = false
                                    if (grab != null) {
                                        down.consume()
                                        val center0 = Offset(cx0, cy0)
                                        val startDist = (down.position - center0).getDistance().coerceAtLeast(1f)
                                        do {
                                            val ev = awaitPointerEvent()
                                            val pos = ev.changes.firstOrNull { it.pressed }?.position
                                            if (pos != null) {
                                                val dx = pos.x - down.position.x
                                                val dy = pos.y - down.position.y
                                                var nw = bw0
                                                var nh = bh0
                                                var ncx = cx0
                                                var ncy = cy0
                                                when (grab.first) {
                                                    Grip.CORNER -> {
                                                        val k = (pos - center0).getDistance() / startDist
                                                        nw = bw0 * k
                                                        nh = bh0 * k
                                                    }
                                                    Grip.RIGHT -> { nw = bw0 + dx; ncx = cx0 - bw0 / 2f + nw.coerceAtLeast(minSide) / 2f }
                                                    Grip.LEFT -> { nw = bw0 - dx; ncx = cx0 + bw0 / 2f - nw.coerceAtLeast(minSide) / 2f }
                                                    Grip.BOTTOM -> { nh = bh0 + dy; ncy = cy0 - bh0 / 2f + nh.coerceAtLeast(minSide) / 2f }
                                                    Grip.TOP -> { nh = bh0 - dy; ncy = cy0 + bh0 / 2f - nh.coerceAtLeast(minSide) / 2f }
                                                }
                                                nw = nw.coerceIn(minSide, w * 5f)
                                                nh = nh.coerceIn(minSide, h * 5f)
                                                val ns = nw / w
                                                cur = MainXf(
                                                    (ncx / w * 2f - 1f).coerceIn(-3f, 3f),
                                                    (1f - ncy / h * 2f).coerceIn(-3f, 3f),
                                                    ns, (nh / (h * ns)).coerceIn(0.1f, 6f),
                                                )
                                                moved = true
                                                mainLive = cur
                                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                            }
                                        } while (ev.changes.any { it.pressed })
                                    } else {
                                        var pastSlop = false
                                        var travel = 0f
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            if (ev.changes.any { it.isConsumed } || ev.changes.none { it.pressed }) break
                                            val pan = ev.calculatePan()
                                            val zoom = ev.calculateZoom()
                                            if (!pastSlop) {
                                                travel += pan.getDistance() + kotlin.math.abs(zoom - 1f) * 200f
                                                if (ev.changes.size > 1 || travel > viewConfiguration.touchSlop) pastSlop = true else continue
                                            }
                                            cur = MainXf(
                                                (cur.x + pan.x / w * 2f).coerceIn(-3f, 3f),
                                                (cur.y - pan.y / h * 2f).coerceIn(-3f, 3f),
                                                (cur.s * zoom).coerceIn(0.2f, 5f), cur.st,
                                            )
                                            moved = true
                                            mainLive = cur
                                            ev.changes.forEach { it.consume() }
                                        }
                                    }
                                    if (moved) {
                                        if (cur == curMain.value) mainLive = null
                                        else vm.setMainTransform(cur.x, cur.y, cur.s, cur.st)
                                    }
                                }
                            },
                    )
                    if (project.mainMoved) {
                        Box(
                            Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(50))
                                .background(Color(0xAA000000)).clickable { vm.resetMainTransform() }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) { Text(tr("Reset video"), color = Color.White, fontSize = 11.sp) }
                    }
                    OverlayLayer(
                        project, controller, isPlaying, ui.selectedOverlay,
                        onSelect = { id -> vm.focusOverlay(id) },
                        onTransform = { id, x, y, sc, st -> vm.transformOverlay(id, x, y, sc, st) },
                        onDelete = { id -> vm.removeOverlay(id) },
                    ) { posState.longValue }
                    TextOverlays(
                        project, isPlaying,
                        onMove = { id, x, y, sc -> vm.moveText(id, x, y, sc) },
                        onDelete = { id -> vm.removeText(id) },
                    ) { posState.longValue }
                    trimPreview?.let { TrimFrameOverlay(it, project.aspect != AspectOption.ORIGINAL) }
                    if (!isPlaying && trimPreview == null) {
                        Box(
                            Modifier.align(Alignment.Center).size(64.dp).clip(CircleShape).background(Color(0x99000000)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.PlayArrow, "Putar", tint = Color.White, modifier = Modifier.size(38.dp)) }
                    }
                }
            }

            // Waktu + kontrol
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TimeLabel({ posState.longValue }, project.totalDurationMs, Modifier.weight(1f))
                IconButton(onClick = { controller.togglePlay() }) {
                    Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (isPlaying) "Jeda" else "Putar", modifier = Modifier.size(30.dp))
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = vm::undo, enabled = ui.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Urungkan") }
                    IconButton(onClick = vm::redo, enabled = ui.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Ulangi") }
                }
            }

            // Timeline
            Timeline(
                project = project,
                focus = ui.focus,
                selectedClip = ui.selected,
                selectedAudio = ui.selectedAudio,
                selectedOverlay = ui.selectedOverlay,
                positionMs = { posState.longValue },
                onScrubStart = {
                    scrubbing = true
                    controller.pause()
                    controller.setScrubbing(true)
                },
                onSeek = { ms ->
                    posState.longValue = ms
                    controller.seekToGlobal(ms)
                },
                onScrubEnd = {
                    scrubbing = false
                    controller.setScrubbing(false)
                    controller.seekToGlobal(posState.longValue)
                },
                onSelectClip = { i -> if (ui.focus == Focus.CLIP && ui.selected == i) vm.clearFocus() else vm.focusClip(i) },
                onSelectAudio = { vm.focusAudio(it) },
                onClearFocus = { vm.clearFocus() },
                onTrimClip = { index, startMs, endMs, rightEdge -> vm.trimClip(index, startMs, endMs, rightEdge) },
                onTrimPreview = { trimPreview = it },
                onMoveAudio = { id, startMs -> vm.moveAudio(id, startMs) },
                onTrimAudio = { id, startMs, ts, te -> vm.trimAudio(id, startMs, ts, te) },
                onSelectOverlay = { id ->
                    vm.focusOverlay(id)
                    val ov = project.overlays.firstOrNull { it.id == id }
                    val pos = posState.longValue
                    if (ov != null && (pos < ov.startMs || pos >= ov.endMs)) {
                        controller.seekToGlobal(ov.startMs)
                        posState.longValue = ov.startMs
                    }
                },
                onMoveOverlay = { id, startMs -> vm.moveOverlay(id, startMs) },
                onResizeOverlay = { id, dur -> vm.setOverlayDuration(id, dur) },
                onAddClip = { launchAddVideo() },
                onAddAudio = { launchPickAnyAudio() },
            )
            Text(
                when (ui.focus) {
                    Focus.NONE -> "Ketuk klip atau audio untuk memilih. Geser untuk menggulung, cubit untuk zoom."
                    Focus.CLIP -> "Tarik handle putih di ujung klip untuk memotong."
                    Focus.AUDIO -> "Geser audio untuk memindah. Tarik handle putih untuk memotong."
                    Focus.OVERLAY -> "Geser overlay di video untuk memindah, tarik titik putih di sudut (ukuran proporsional) atau di sisi (lebar/tinggi saja). Geser di timeline untuk waktunya."
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )

            // Toolbar yang berubah sesuai pilihan (klip video / klip audio / tidak ada)
            val selectedAudioTrack = project.audio.firstOrNull { it.id == ui.selectedAudio }
            val splitNow: () -> Unit = {
                if (ui.focus == Focus.AUDIO && selectedAudioTrack != null) {
                    vm.splitAudio(selectedAudioTrack.id, posState.longValue)
                } else {
                    val idx = controller.player.currentMediaItemIndex
                    val clip = project.clips.getOrNull(idx)
                    if (clip != null) vm.split(idx, clip.trimStartMs + controller.player.currentPosition)
                }
            }
            val backTool = ToolItem(tr("Kembali"), Icons.AutoMirrored.Filled.ArrowBack) { vm.clearFocus() }
            val selectedOverlayClip = project.overlays.firstOrNull { it.id == ui.selectedOverlay }
            val generalTools = listOf(
                ToolItem(tr("Overlay"), Icons.Filled.Layers) { addOverlay() },
                ToolItem(tr("Musik"), Icons.Filled.MusicNote) { launchPickAudio() },
                ToolItem(tr("Dari Video"), Icons.Filled.GraphicEq) { launchPickVideoAudio() },
                ToolItem(tr("Crop"), Icons.Filled.Crop) { tool = Tool.CROP },
                ToolItem(tr("Teks"), Icons.Filled.TextFields) { tool = Tool.TEXT },
                ToolItem(tr("Keterangan"), Icons.Filled.Subtitles) { tool = Tool.CAPTION },
                ToolItem(tr("Stiker"), Icons.Filled.EmojiEmotions) { tool = Tool.STICKER },
                ToolItem(tr("Animasi"), Icons.Filled.Animation) { tool = Tool.ANIMATION },
                ToolItem(tr("Filter"), Icons.Filled.FilterVintage) { tool = Tool.FILTER },
                ToolItem(tr("Efek"), Icons.Filled.AutoAwesome) { tool = Tool.EFFECT },
            )
            val items: List<ToolItem> = if (project.clips.isEmpty()) listOf(
                // Proyek kosong (seperti CapCut setelah klip dihapus): pengguna sendiri menekan tambah.
                ToolItem(tr("Tambah Video"), Icons.Filled.Add) { launchAddVideo() },
            ) else when (ui.focus) {
                Focus.CLIP -> listOf(
                    backTool,
                    ToolItem(tr("Pisah"), Icons.Filled.VerticalSplit, onClick = splitNow),
                    ToolItem(tr("Buang Tengah"), Icons.Filled.ContentCut, enabled = !project.clips.getOrNull(ui.selected).let { it?.isImage == true && it.trimmedMs < 1000L }) { tool = Tool.CUT },
                    ToolItem(tr("Kecepatan"), Icons.Filled.Speed) { tool = Tool.SPEED },
                    ToolItem(tr("Volume"), Icons.AutoMirrored.Filled.VolumeUp) { tool = Tool.CLIP_VOLUME },
                    ToolItem(tr("Ekstrak Audio"), Icons.Filled.GraphicEq) { vm.extractAudio(ui.selected) },
                    ToolItem(tr("Mundur"), Icons.AutoMirrored.Filled.ArrowBack, enabled = ui.selected > 0) { vm.moveSelected(-1) },
                    ToolItem(tr("Maju"), Icons.AutoMirrored.Filled.ArrowForward, enabled = ui.selected < project.clips.lastIndex) { vm.moveSelected(1) },
                    ToolItem(tr("Hapus"), Icons.Filled.Delete) { vm.deleteSelected() },
                ) + generalTools
                Focus.AUDIO -> listOf(
                    backTool,
                    ToolItem(tr("Pisah"), Icons.Filled.VerticalSplit, onClick = splitNow),
                    ToolItem(tr("Volume"), Icons.AutoMirrored.Filled.VolumeUp) { tool = Tool.AUDIO_VOLUME },
                    ToolItem(tr("Fade"), Icons.Filled.Tune) { tool = Tool.AUDIO_FADE },
                    ToolItem(tr("Duplikat"), Icons.Filled.ContentCopy) { selectedAudioTrack?.let { vm.duplicateAudio(it.id) } },
                    ToolItem(tr("Hapus"), Icons.Filled.Delete) { selectedAudioTrack?.let { vm.removeAudio(it.id) } },
                ) + generalTools
                Focus.OVERLAY -> listOf(
                    backTool,
                    ToolItem(tr("Atur"), Icons.Filled.Tune) { tool = Tool.OVERLAY },
                    ToolItem(tr("Hapus"), Icons.Filled.Delete) { selectedOverlayClip?.let { vm.removeOverlay(it.id) } },
                ) + generalTools
                Focus.NONE -> listOf(
                    ToolItem(tr("Potong"), Icons.Filled.ContentCut) { vm.focusClip(playingIndex) },
                    ToolItem(tr("Pisah"), Icons.Filled.VerticalSplit, onClick = splitNow),
                    ToolItem(tr("Kecepatan"), Icons.Filled.Speed) { tool = Tool.SPEED },
                ) + generalTools
            }
            androidx.activity.compose.BackHandler(enabled = ui.focus != Focus.NONE && tool == null) { vm.clearFocus() }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items.forEach { item ->
                    ToolTile(item.label, item.icon, Modifier.width(76.dp), item.enabled, item.onClick)
                }
            }
        }
    }

    // Panel alat (bottom sheet)
    tool?.let { t ->
        ModalBottomSheet(
            onDismissRequest = { tool = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
                when (t) {
                    Tool.OVERLAY -> project.overlays.firstOrNull { it.id == ui.selectedOverlay }?.let { OverlayPanel(vm, project, it, ui.bgStatus) }
                    Tool.CUT -> CutPanel(vm, project, ui.selected, onDone = { tool = null })
                    Tool.CROP -> CropPanel(vm, project)
                    Tool.SPEED -> SpeedPanel(vm, project, ui.selected)
                    Tool.CLIP_VOLUME -> ClipVolumePanel(vm, project, ui.selected)
                    Tool.AUDIO_VOLUME -> project.audio.firstOrNull { it.id == ui.selectedAudio }?.let { AudioVolumePanel(vm, project, it) }
                    Tool.AUDIO_FADE -> project.audio.firstOrNull { it.id == ui.selectedAudio }?.let { AudioFadePanel(vm, it) }
                    Tool.TEXT -> TextPanel(vm, project)
                    Tool.STICKER -> StickerPanel(vm, project, onPickImage = { pickImage.launch(arrayOf("image/*")) })
                    Tool.ANIMATION -> AnimationPanel(vm, project, premiumActive, premiumMinutes, requirePremium)
                    Tool.CAPTION -> CaptionPanel(vm, project, positionMs = { posState.longValue }, onImport = { pickCaptions.launch(arrayOf("*/*")) })
                    Tool.FILTER -> FilterPanel(vm, project)
                    Tool.EFFECT -> EffectPanel(vm, project, premiumActive, premiumMinutes, requirePremium)
                }
            }
        }
    }

    if (ui.busy) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }

    if (showPremium) {
        PremiumDialog(
            onDismiss = { showPremium = false; pendingAction = null },
            onGranted = {
                showPremium = false
                pendingAction?.invoke()
                pendingAction = null
            },
        )
    }
}

private fun Modifier.aspectRatioCompat(ratio: Float, matchHeightFirst: Boolean = false): Modifier =
    this.then(Modifier.aspectRatio(ratio, matchHeightFirst))

@Composable
private fun ToolTile(label: String, icon: ImageVector, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier.height(64.dp), shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp,
    ) {
        Column(
            Modifier.fillMaxSize().alpha(if (enabled) 1f else 0.35f),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** Label waktu; membaca posisi di dalam composable ini sendiri agar hanya bagian ini yang digambar ulang. */
@Composable
private fun TimeLabel(position: () -> Long, totalMs: Long, modifier: Modifier) {
    Row(modifier) {
        Text(formatTime(position()), fontWeight = FontWeight.Bold)
        Text(" / ${formatTime(totalMs)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Frame video pada posisi handle trim, ditampilkan di atas preview selama handle ditarik. */
@Composable
private fun TrimFrameOverlay(preview: TrimPreview, crop: Boolean) {
    val context = LocalContext.current
    AsyncImage(
        model = ImageRequest.Builder(context)
            .data(Uri.parse(preview.uri))
            .videoFrameMillis(preview.sourceMs)
            .size(720)
            .memoryCacheKey("${preview.uri}@${preview.sourceMs / 40L}@trim")
            .build(),
        contentDescription = null,
        contentScale = if (crop) ContentScale.Crop else ContentScale.Fit,
        modifier = Modifier.fillMaxSize().background(Color.Black),
    )
}

/**
 * Teks, stiker emoji, dan overlay foto di preview digambar dengan Compose; ukuran & posisinya mengikuti
 * rumus yang sama dengan export.
 */
@Composable
private fun TextOverlays(
    project: Project,
    playing: Boolean,
    onMove: (String, Float, Float, Float) -> Unit,
    onDelete: (String) -> Unit,
    positionMs: () -> Long,
) {
    if (project.texts.isEmpty()) return
    val now = positionMs()
    var selectedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(playing) { if (playing) selectedId = null }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val shortSide = minOf(wPx, hPx)
        project.texts.filter { !it.caption || (now >= it.startMs && now < it.endMs) }.forEach { t ->
            key(t.id) {
                var cx by remember(t.ax) { mutableFloatStateOf(t.ax) }
                var cy by remember(t.ay) { mutableFloatStateOf(t.ay) }
                var sc by remember(t.scale) { mutableFloatStateOf(t.scale) }
                val selected = !t.caption && selectedId == t.id
                // Pusat item diletakkan di koordinat NDC yang sama dengan export.
                val place = Modifier.layout { m, c ->
                    val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
                    layout(c.maxWidth, c.maxHeight) {
                        p.place(
                            ((cx + 1f) / 2f * wPx - p.width / 2f).roundToInt(),
                            ((1f - cy) / 2f * hPx - p.height / 2f).roundToInt(),
                        )
                    }
                }
                val gestures = if (t.caption) Modifier else Modifier
                    .pointerInput(t.id) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false).consume()
                            selectedId = t.id
                            var moved = false
                            do {
                                val ev = awaitPointerEvent()
                                val pan = ev.calculatePan()
                                val zoom = ev.calculateZoom()
                                if (pan != Offset.Zero || zoom != 1f) {
                                    moved = true
                                    cx = (cx + pan.x / (wPx / 2f)).coerceIn(-1f, 1f)
                                    cy = (cy - pan.y / (hPx / 2f)).coerceIn(-1f, 1f)
                                    sc = (sc * zoom).coerceIn(0.3f, 4f)
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                            if (moved) onMove(t.id, cx, cy, sc)
                        }
                    }
                val live = t.copy(scale = sc)
                val path = t.imagePath
                Box(
                    place.then(gestures)
                        .then(if (selected) Modifier.border(1.dp, Color.White) else Modifier),
                ) {
                    Box(Modifier.padding(top = if (selected) 14.dp else 0.dp, end = if (selected) 14.dp else 0.dp)) {
                        if (path != null) {
                            OverlayImage(path, wPx * live.imageWidthFraction, Modifier)
                        } else {
                            val px = TextFit.fitPx(t.text, shortSide * live.heightFraction, wPx * 0.92f)
                            Text(
                                t.text,
                                color = Color(t.color),
                                fontSize = with(density) { px.toSp() },
                                maxLines = 1, softWrap = false,
                                modifier = Modifier
                                    .background(Color(t.backgroundColor))
                                    .padding(horizontal = 4.dp),
                            )
                        }
                    }
                    if (selected) {
                        Box(
                            Modifier.align(Alignment.TopEnd).size(28.dp).clip(CircleShape)
                                .background(Color(0xCC000000))
                                .clickable { selectedId = null; onDelete(t.id) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Close, "Hapus", tint = Color.White, modifier = Modifier.size(16.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OverlayImage(path: String, widthPx: Float, modifier: Modifier) {
    val bmp by produceState<android.graphics.Bitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(path) }.getOrNull() }
    }
    val b = bmp ?: return
    val density = LocalDensity.current
    val w = with(density) { widthPx.toDp() }
    val h = with(density) { (widthPx * b.height / b.width).toDp() }
    Image(bitmap = b.asImageBitmap(), contentDescription = null, modifier = modifier.size(w, h))
}

/** Jarak titik tengah pegangan dari tepi overlay. */
private val HANDLE_INSET = 14.dp

/** Posisi/ukuran sementara selama overlay diubah (belum disimpan ke proyek). */
private class LiveXf(val id: String, val x: Float, val y: Float, val s: Float, val st: Float)

/** Pegangan ukuran: sudut = proporsional (pusat tetap), sisi = ubah lebar/tinggi saja (sisi seberang tetap). */
private enum class Grip { CORNER, LEFT, RIGHT, TOP, BOTTOM }

/**
 * Overlay (video/foto di atas video utama) di preview. Posisi dan ukuran memakai rumus yang sama dengan export:
 * pusat di koordinat NDC, lebar = [OverlayClip.scale] x lebar frame, tinggi = lebar / [OverlayClip.displayAspect].
 * Video overlay diputar oleh pemutar sendiri di PreviewController dan digambar lewat TextureView.
 *
 * Gestur ditangani satu kali di lapisan penuh: sentuhan pertama harus mengenai overlay (atau pegangannya),
 * jari kedua boleh di mana saja. Perubahan sementara hanya memicu ulang layout (bukan komposisi) supaya
 * geseran mulus; nilai disimpan ke proyek saat jari diangkat.
 */
@Composable
private fun OverlayLayer(
    project: Project,
    controller: PreviewController,
    playing: Boolean,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onTransform: (String, Float, Float, Float, Float) -> Unit,
    onDelete: (String) -> Unit,
    positionMs: () -> Long,
) {
    if (project.overlays.isEmpty()) return
    val now = positionMs()
    val active = project.overlays.filter { now >= it.startMs && now < it.endMs }
    var live by remember { mutableStateOf<LiveXf?>(null) }
    val latestActive by androidx.compose.runtime.rememberUpdatedState(active)
    val latestOnSelect by androidx.compose.runtime.rememberUpdatedState(onSelect)
    val latestOnTransform by androidx.compose.runtime.rememberUpdatedState(onTransform)
    val latestSelected by androidx.compose.runtime.rememberUpdatedState(if (playing) null else selectedId)
    val context = LocalContext.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val slopPx = with(density) { 14.dp.toPx() }
        val handleInsetPx = with(density) { HANDLE_INSET.toPx() }
        val handleHitPx = with(density) { 30.dp.toPx() }
        val minSidePx = with(density) { 36.dp.toPx() }
        val dims by androidx.compose.runtime.rememberUpdatedState(wPx to hPx)

        fun xfOf(o: OverlayClip): LiveXf =
            live?.takeIf { it.id == o.id } ?: LiveXf(o.id, o.posX, o.posY, o.scale, o.stretch)

        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.isConsumed) return@awaitEachGesture // ditangani tombol X
                    val (w, h) = dims

                    // 1) Pegangan ukuran overlay terpilih.
                    val sel = latestActive.firstOrNull { it.id == latestSelected }
                    if (sel != null) {
                        val f0 = xfOf(sel)
                        val bw0 = w * f0.s
                        val bh0 = bw0 / (sel.aspect / f0.st)
                        val cxp = (f0.x + 1f) / 2f * w
                        val cyp = (1f - f0.y) / 2f * h
                        val grips = listOf(
                            Grip.CORNER to Offset(cxp - bw0 / 2f + handleInsetPx, cyp - bh0 / 2f + handleInsetPx),
                            Grip.CORNER to Offset(cxp - bw0 / 2f + handleInsetPx, cyp + bh0 / 2f - handleInsetPx),
                            Grip.CORNER to Offset(cxp + bw0 / 2f - handleInsetPx, cyp + bh0 / 2f - handleInsetPx),
                            Grip.LEFT to Offset(cxp - bw0 / 2f + handleInsetPx, cyp),
                            Grip.RIGHT to Offset(cxp + bw0 / 2f - handleInsetPx, cyp),
                            Grip.TOP to Offset(cxp, cyp - bh0 / 2f + handleInsetPx),
                            Grip.BOTTOM to Offset(cxp, cyp + bh0 / 2f - handleInsetPx),
                        )
                        val grab = grips.minByOrNull { (it.second - down.position).getDistance() }
                            ?.takeIf { (it.second - down.position).getDistance() <= handleHitPx }
                        if (grab != null) {
                            down.consume()
                            latestOnSelect(sel.id)
                            val kind = grab.first
                            val center0 = Offset(cxp, cyp)
                            val startDist = (down.position - center0).getDistance().coerceAtLeast(1f)
                            var cur = f0
                            var moved = false
                            do {
                                val ev = awaitPointerEvent()
                                val pos = ev.changes.firstOrNull { it.pressed }?.position
                                if (pos != null) {
                                    val dx = pos.x - down.position.x
                                    val dy = pos.y - down.position.y
                                    var newW = bw0
                                    var newH = bh0
                                    var ncx = cxp
                                    var ncy = cyp
                                    when (kind) {
                                        Grip.CORNER -> {
                                            val k = (pos - center0).getDistance() / startDist
                                            newW = bw0 * k
                                            newH = bh0 * k
                                        }
                                        Grip.RIGHT -> {
                                            newW = (bw0 + dx).coerceIn(minSidePx, w * 1.5f)
                                            ncx = cxp - bw0 / 2f + newW / 2f
                                        }
                                        Grip.LEFT -> {
                                            newW = (bw0 - dx).coerceIn(minSidePx, w * 1.5f)
                                            ncx = cxp + bw0 / 2f - newW / 2f
                                        }
                                        Grip.BOTTOM -> {
                                            newH = (bh0 + dy).coerceAtLeast(minSidePx)
                                            ncy = cyp - bh0 / 2f + newH / 2f
                                        }
                                        Grip.TOP -> {
                                            newH = (bh0 - dy).coerceAtLeast(minSidePx)
                                            ncy = cyp + bh0 / 2f - newH / 2f
                                        }
                                    }
                                    newW = newW.coerceIn(minSidePx, w * 1.5f)
                                    val ns = newW / w
                                    val nst = (newH * sel.aspect / newW).coerceIn(0.1f, 4f)
                                    cur = LiveXf(
                                        sel.id,
                                        (ncx / w * 2f - 1f).coerceIn(-1f, 1f),
                                        (1f - ncy / h * 2f).coerceIn(-1f, 1f),
                                        ns, nst,
                                    )
                                    moved = true
                                    live = cur
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                            if (moved) latestOnTransform(sel.id, cur.x, cur.y, cur.s, cur.st)
                            return@awaitEachGesture
                        }
                    }

                    // 2) Badan overlay: geser (satu jari) atau cubit (dua jari).
                    val hit = latestActive.lastOrNull { o ->
                        val f = xfOf(o)
                        val bw = w * f.s
                        val bh = bw / (o.aspect / f.st)
                        val cxp = (f.x + 1f) / 2f * w
                        val cyp = (1f - f.y) / 2f * h
                        kotlin.math.abs(down.position.x - cxp) <= bw / 2f + slopPx &&
                            kotlin.math.abs(down.position.y - cyp) <= bh / 2f + slopPx
                    } ?: return@awaitEachGesture
                    down.consume()
                    latestOnSelect(hit.id)
                    val f1 = xfOf(hit)
                    var cx = f1.x
                    var cy = f1.y
                    var sc = f1.s
                    var moved = false
                    do {
                        val ev = awaitPointerEvent()
                        val pan = ev.calculatePan()
                        val zoom = ev.calculateZoom()
                        if (pan != Offset.Zero || zoom != 1f) {
                            moved = true
                            cx = (cx + pan.x / (w / 2f)).coerceIn(-1f, 1f)
                            cy = (cy - pan.y / (h / 2f)).coerceIn(-1f, 1f)
                            sc = (sc * zoom).coerceIn(0.1f, 1.5f)
                            live = LiveXf(hit.id, cx, cy, sc, f1.st)
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                    if (moved) latestOnTransform(hit.id, cx, cy, sc, f1.st)
                }
            },
        ) {
            active.forEach { o ->
                key(o.id) {
                    // Setelah nilai tersimpan ke proyek (atau berubah karena undo), lepas nilai sementara.
                    LaunchedEffect(o.posX, o.posY, o.scale, o.stretch) { if (live?.id == o.id) live = null }
                    val selected = selectedId == o.id && !playing
                    Box(
                        Modifier.layout { m, c ->
                            val f = xfOf(o)
                            val bw = (wPx * f.s).roundToInt().coerceAtLeast(8)
                            val bh = (bw / (o.aspect / f.st)).roundToInt().coerceAtLeast(8)
                            val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(bw, bh))
                            layout(c.maxWidth, c.maxHeight) {
                                p.place(
                                    ((f.x + 1f) / 2f * wPx - bw / 2f).roundToInt(),
                                    ((1f - f.y) / 2f * hPx - bh / 2f).roundToInt(),
                                )
                            }
                        },
                    ) {
                        Box(Modifier.fillMaxSize().alpha(o.opacity)) {
                            if (o.isImage) {
                                AsyncImage(
                                    model = remember(o.uri) {
                                        ImageRequest.Builder(context).data(Uri.parse(o.uri)).size(720).build()
                                    },
                                    contentDescription = null,
                                    contentScale = ContentScale.FillBounds,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                AndroidView(
                                    factory = { ctx -> android.view.TextureView(ctx) },
                                    update = { controller.attachOverlaySurface(o.id, it) },
                                    onRelease = { controller.detachOverlaySurface(o.id, it) },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        if (selected) {
                            Box(Modifier.fillMaxSize().border(1.5.dp, Color.White))
                            // Pegangan: sudut (proporsional) dan tengah tiap sisi (lebar/tinggi saja).
                            // Gestur-nya ditangani oleh lapisan di atas; ini hanya gambarnya.
                            listOf(
                                Alignment.TopStart, Alignment.BottomStart, Alignment.BottomEnd,
                                Alignment.CenterStart, Alignment.CenterEnd, Alignment.TopCenter, Alignment.BottomCenter,
                            ).forEach { pos ->
                                Box(
                                    Modifier.align(pos).padding(HANDLE_INSET - 10.dp).size(20.dp)
                                        .clip(CircleShape).background(Color.White)
                                        .border(2.dp, Color(0xFF00B4A0), CircleShape),
                                )
                            }
                            Box(
                                Modifier.align(Alignment.TopEnd).size(28.dp).clip(CircleShape)
                                    .background(Color(0xCC000000))
                                    .clickable { onDelete(o.id) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Close, "Hapus", tint = Color.White, modifier = Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/** Posisi/ukuran sementara video utama saat diubah. */
private data class MainXf(val x: Float, val y: Float, val s: Float, val st: Float)

/** Titik pegangan video utama (sudut + tengah sisi), ditahan agar tetap terlihat di dalam frame. */
private fun mainGripPoints(cx: Float, cy: Float, bw: Float, bh: Float, ins: Float, w: Float, h: Float): List<Pair<Grip, Offset>> {
    fun px(v: Float) = v.coerceIn(ins, w - ins)
    fun py(v: Float) = v.coerceIn(ins, h - ins)
    val l = px(cx - bw / 2f + ins)
    val r = px(cx + bw / 2f - ins)
    val t = py(cy - bh / 2f + ins)
    val b = py(cy + bh / 2f - ins)
    val mx = px(cx)
    val my = py(cy)
    return listOf(
        Grip.CORNER to Offset(l, t), Grip.CORNER to Offset(r, t),
        Grip.CORNER to Offset(l, b), Grip.CORNER to Offset(r, b),
        Grip.LEFT to Offset(l, my), Grip.RIGHT to Offset(r, my),
        Grip.TOP to Offset(mx, t), Grip.BOTTOM to Offset(mx, b),
    )
}
