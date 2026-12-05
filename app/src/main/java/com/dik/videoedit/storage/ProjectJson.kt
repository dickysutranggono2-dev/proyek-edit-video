package com.dik.videoedit.storage

import com.dik.videoedit.models.AnimationType
import com.dik.videoedit.models.AspectOption
import com.dik.videoedit.models.Clip
import com.dik.videoedit.models.EffectType
import com.dik.videoedit.models.Adjust
import com.dik.videoedit.models.AdjustKey
import com.dik.videoedit.models.FilterType
import com.dik.videoedit.models.AudioTrack
import com.dik.videoedit.models.OverlayClip
import com.dik.videoedit.models.Project
import com.dik.videoedit.models.TextItem
import com.dik.videoedit.models.TextPosition
import com.dik.videoedit.models.TextSize
import com.dik.videoedit.models.TransitionType
import org.json.JSONArray
import org.json.JSONObject

/** Serialisasi proyek ke JSON memakai org.json bawaan Android (tanpa library tambahan). */
object ProjectJson {

    private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
        enumValues<T>().firstOrNull { it.name == this } ?: default

    fun toJson(p: Project): String = JSONObject().apply {
        put("version", 2)
        put("id", p.id)
        put("name", p.name)
        put("createdAt", p.createdAt)
        put("updatedAt", p.updatedAt)
        put("aspect", p.aspect.name)
        put("rotation", p.rotation)
        put("filter", p.filter.name)
        put("look", p.look)
        put("lookStrength", p.lookStrength.toDouble())
        put("adjust", JSONObject().apply {
            AdjustKey.entries.forEach { put(it.name, it.get(p.adjust).toDouble()) }
        })
        put("effect", p.effect.name)
        put("transition", p.transition.name)
        put("animation", p.animation.name)
        put("noiseReduction", p.noiseReduction)
        put("mainScale", p.mainScale.toDouble())
        put("mainX", p.mainX.toDouble())
        put("mainY", p.mainY.toDouble())
        put("mainStretch", p.mainStretch.toDouble())
        put("clips", JSONArray().apply {
            p.clips.forEach { c ->
                put(JSONObject().apply {
                    put("id", c.id)
                    put("uri", c.uri)
                    put("name", c.name)
                    put("sourceDurationMs", c.sourceDurationMs)
                    put("width", c.width)
                    put("height", c.height)
                    put("frameRate", c.frameRate)
                    put("trimStartMs", c.trimStartMs)
                    put("trimEndMs", c.trimEndMs)
                    put("speed", c.speed.toDouble())
                    put("volume", c.volume.toDouble())
                    if (c.isImage) put("image", true)
                })
            }
        })
        put("audio", JSONArray().apply {
            p.audio.forEach { a ->
                put(JSONObject().apply {
                    put("id", a.id)
                    put("uri", a.uri)
                    put("name", a.name)
                    put("sourceDurationMs", a.sourceDurationMs)
                    put("startMs", a.startMs)
                    put("trimStartMs", a.trimStartMs)
                    put("trimEndMs", a.trimEndMs)
                    put("volume", a.volume.toDouble())
                    put("fadeInMs", a.fadeInMs)
                    put("fadeOutMs", a.fadeOutMs)
                    put("speed", a.speed.toDouble())
                    put("extracted", a.extracted)
                })
            }
        })
        put("overlays", JSONArray().apply {
            p.overlays.forEach { o ->
                put(JSONObject().apply {
                    put("id", o.id)
                    put("uri", o.uri)
                    put("name", o.name)
                    put("image", o.isImage)
                    put("sourceDurationMs", o.sourceDurationMs)
                    put("width", o.width)
                    put("height", o.height)
                    put("startMs", o.startMs)
                    put("durationMs", o.durationMs)
                    put("posX", o.posX.toDouble())
                    put("posY", o.posY.toDouble())
                    put("scale", o.scale.toDouble())
                    put("stretch", o.stretch.toDouble())
                    put("opacity", o.opacity.toDouble())
                    put("volume", o.volume.toDouble())
                    put("hasAudio", o.hasAudio)
                    if (o.originalUri != null) {
                        put("originalUri", o.originalUri)
                        put("originalWidth", o.originalWidth)
                        put("originalHeight", o.originalHeight)
                    }
                    put("chroma", o.chroma)
                    put("chromaColor", o.chromaColor)
                    put("chromaSimilarity", o.chromaSimilarity.toDouble())
                    put("chromaSmoothness", o.chromaSmoothness.toDouble())
                })
            }
        })
        put("texts", JSONArray().apply {
            p.texts.forEach { t ->
                put(JSONObject().apply {
                    put("id", t.id)
                    put("text", t.text)
                    put("position", t.position.name)
                    put("color", t.color)
                    put("size", t.size.name)
                    put("anchorX", t.anchorX.toDouble())
                    put("plain", t.plain)
                    t.posX?.let { put("posX", it.toDouble()) }
                    t.posY?.let { put("posY", it.toDouble()) }
                    if (t.scale != 1f) put("scale", t.scale.toDouble())
                    t.imagePath?.let { put("imagePath", it) }
                    if (t.caption) {
                        put("caption", true)
                        put("startMs", t.startMs)
                        put("endMs", t.endMs)
                        put("bold", t.bold)
                        t.bg?.let { put("bg", it) }
                    }
                })
            }
        })
    }.toString()

    fun fromJson(json: String): Project? = runCatching {
        val o = JSONObject(json)
        val clipsJson = o.getJSONArray("clips")
        val clips = (0 until clipsJson.length()).map { i ->
            val c = clipsJson.getJSONObject(i)
            Clip(
                id = c.getString("id"),
                uri = c.getString("uri"),
                name = c.optString("name", "video"),
                sourceDurationMs = c.getLong("sourceDurationMs"),
                width = c.getInt("width"),
                height = c.getInt("height"),
                frameRate = c.optInt("frameRate", 30),
                trimStartMs = c.getLong("trimStartMs"),
                trimEndMs = c.getLong("trimEndMs"),
                speed = c.optDouble("speed", 1.0).toFloat(),
                volume = c.optDouble("volume", 1.0).toFloat(),
                isImage = c.optBoolean("image", false),
            )
        }
        val textsJson = o.optJSONArray("texts") ?: JSONArray()
        val texts = (0 until textsJson.length()).map { i ->
            val t = textsJson.getJSONObject(i)
            TextItem(
                id = t.getString("id"),
                text = t.getString("text"),
                position = t.optString("position").toEnum(TextPosition.BOTTOM),
                color = t.optInt("color", 0xFFFFFFFF.toInt()),
                size = t.optString("size").toEnum(TextSize.MEDIUM),
                anchorX = t.optDouble("anchorX", 0.0).toFloat(),
                plain = t.optBoolean("plain", false),
                posX = if (t.has("posX")) t.getDouble("posX").toFloat() else null,
                posY = if (t.has("posY")) t.getDouble("posY").toFloat() else null,
                scale = t.optDouble("scale", 1.0).toFloat().coerceIn(0.2f, 5f),
                imagePath = if (t.has("imagePath")) t.getString("imagePath") else null,
                caption = t.optBoolean("caption", false),
                startMs = t.optLong("startMs", 0L),
                endMs = t.optLong("endMs", Long.MAX_VALUE),
                bold = t.optBoolean("bold", false),
                bg = if (t.has("bg")) t.getInt("bg") else null,
            )
        }
        val overlaysJson = o.optJSONArray("overlays") ?: JSONArray()
        val overlays = (0 until overlaysJson.length()).map { i ->
            val v = overlaysJson.getJSONObject(i)
            OverlayClip(
                id = v.getString("id"),
                uri = v.getString("uri"),
                name = v.optString("name", "overlay"),
                isImage = v.optBoolean("image", false),
                sourceDurationMs = v.getLong("sourceDurationMs"),
                width = v.optInt("width", 1),
                height = v.optInt("height", 1),
                startMs = v.optLong("startMs", 0L).coerceAtLeast(0L),
                durationMs = v.getLong("durationMs").coerceAtLeast(100L),
                posX = v.optDouble("posX", 0.45).toFloat().coerceIn(-1f, 1f),
                posY = v.optDouble("posY", 0.55).toFloat().coerceIn(-1f, 1f),
                scale = v.optDouble("scale", 0.42).toFloat().coerceIn(0.1f, 1.5f),
                stretch = v.optDouble("stretch", 1.0).toFloat().coerceIn(0.1f, 4f),
                opacity = v.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
                volume = v.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f),
                hasAudio = v.optBoolean("hasAudio", false),
                originalUri = if (v.has("originalUri")) v.getString("originalUri") else null,
                originalWidth = v.optInt("originalWidth", 0),
                originalHeight = v.optInt("originalHeight", 0),
                chroma = v.optBoolean("chroma", false),
                chromaColor = v.optInt("chromaColor", OverlayClip.CHROMA_GREEN),
                chromaSimilarity = v.optDouble("chromaSimilarity", 0.28).toFloat().coerceIn(0.02f, 0.7f),
                chromaSmoothness = v.optDouble("chromaSmoothness", 0.10).toFloat().coerceIn(0f, 0.35f),
            )
        }
        val audioJson = o.optJSONArray("audio") ?: JSONArray()
        val audio = (0 until audioJson.length()).map { i ->
            val a = audioJson.getJSONObject(i)
            val src = a.getLong("sourceDurationMs")
            val ts = a.optLong("trimStartMs", 0L).coerceIn(0L, src)
            AudioTrack(
                id = a.getString("id"),
                uri = a.getString("uri"),
                name = a.optString("name", "Audio"),
                sourceDurationMs = src,
                startMs = a.optLong("startMs", 0L).coerceAtLeast(0L),
                trimStartMs = ts,
                trimEndMs = a.optLong("trimEndMs", src).coerceIn(ts, src),
                volume = a.optDouble("volume", 1.0).toFloat().coerceIn(0f, 1f),
                fadeInMs = a.optLong("fadeInMs", 0L).coerceAtLeast(0L),
                fadeOutMs = a.optLong("fadeOutMs", 0L).coerceAtLeast(0L),
                speed = a.optDouble("speed", 1.0).toFloat().coerceAtLeast(0.1f),
                extracted = a.optBoolean("extracted", false),
            )
        }.toMutableList()
        // Migrasi proyek versi lama: satu musik latar menjadi satu klip audio yang mulai dari detik 0.
        o.optJSONObject("music")?.let { m ->
            if (audio.isEmpty()) {
                val d = m.getLong("durationMs")
                audio += AudioTrack(
                    uri = m.getString("uri"),
                    name = m.optString("name", "Musik"),
                    sourceDurationMs = d,
                    volume = m.optDouble("volume", 0.8).toFloat().coerceIn(0f, 1f),
                )
            }
        }
        Project(
            id = o.getString("id"),
            name = o.optString("name", "Proyek"),
            createdAt = o.optLong("createdAt", 0L),
            updatedAt = o.optLong("updatedAt", 0L),
            clips = clips,
            aspect = o.optString("aspect").toEnum(AspectOption.ORIGINAL),
            rotation = o.optInt("rotation", 0),
            audio = audio,
            texts = texts,
            filter = o.optString("filter").toEnum(FilterType.NONE),
            look = o.optString("look", ""),
            lookStrength = o.optDouble("lookStrength", 1.0).toFloat().coerceIn(0f, 1f),
            adjust = o.optJSONObject("adjust")?.let { j ->
                AdjustKey.entries.fold(Adjust()) { acc, k -> k.set(acc, j.optDouble(k.name, 0.0).toFloat().coerceIn(-1f, 1f)) }
            } ?: Adjust(),
            effect = o.optString("effect").toEnum(EffectType.NONE),
            transition = o.optString("transition").toEnum(TransitionType.CUT),
            animation = o.optString("animation").toEnum(AnimationType.NONE),
            noiseReduction = o.optBoolean("noiseReduction", false),
            overlays = overlays,
            mainScale = o.optDouble("mainScale", 1.0).toFloat().coerceIn(0.2f, 5f),
            mainX = o.optDouble("mainX", 0.0).toFloat().coerceIn(-3f, 3f),
            mainY = o.optDouble("mainY", 0.0).toFloat().coerceIn(-3f, 3f),
            mainStretch = o.optDouble("mainStretch", 1.0).toFloat().coerceIn(0.1f, 6f),
        )
    }.getOrNull()
}
