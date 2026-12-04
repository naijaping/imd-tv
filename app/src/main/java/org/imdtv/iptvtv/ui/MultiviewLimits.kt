package org.imdtv.iptvtv.ui

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import android.os.Build

/**
 * How many Multiview tiles can play at once, and why fewer than [MULTI_MAX]:
 * - the provider: every tile is a stream, and a login allows [providerMax] at once (Xtream's max_connections);
 * - the box: how many video decoders it can run together ([decoderMax]); a low-RAM box gets two.
 */
data class MultiviewLimit(val max: Int, val providerMax: Int?, val decoderMax: Int)

object MultiviewLimits {
    @Volatile private var decoders: Int? = null

    /** The most tiles for a playlist whose login allows [providerMax] streams (null = not known: no limit from it). */
    fun of(context: Context, providerMax: Int?): MultiviewLimit {
        val d = decoderMax(context)
        return MultiviewLimit(minOf(MULTI_MAX, d, providerMax?.coerceAtLeast(1) ?: MULTI_MAX), providerMax, d)
    }

    /**
     * Video decoders that can run at the same time, from MediaCodec: the most instances an H.264 hardware decoder says
     * it supports (API 23+), at most [MULTI_MAX]; 2 on a low-RAM box or when it can't be told. Read once.
     */
    fun decoderMax(context: Context): Int = decoders ?: run {
        val lowRam = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        val instances = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals("video/avc", true) } && hardware(info)
            }.maxOfOrNull { it.getCapabilitiesForType("video/avc").maxSupportedInstances }
        }.getOrNull()
        val n = when {
            instances == null || instances <= 0 -> 2
            lowRam -> minOf(2, instances)
            else -> minOf(MULTI_MAX, instances)
        }.coerceAtLeast(1)
        decoders = n
        n
    }

    private fun hardware(info: android.media.MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        else info.name.let { !it.startsWith("OMX.google.", true) && !it.startsWith("c2.android.", true) }
}

internal class MultiRect(val x: Float, val y: Float, val w: Float, val h: Float)

/**
 * Where Multiview's tile [i] of [count] goes (count includes "Add a channel"): one or two side by side, centred; three
 * or four in two rows of two. Tiles are 16:9 with [gap] between them and at least [margin] around.
 */
internal fun multiviewRect(i: Int, count: Int, w: Float, h: Float, margin: Float = 24f, gap: Float = 20f): MultiRect {
    val cols = if (count <= 1) 1 else 2
    val rows = if (count <= 2) 1 else 2
    var tw = (w - 2 * margin - gap * (cols - 1)) / cols
    var th = tw * 9 / 16
    val maxH = (h - 2 * margin - gap * (rows - 1)) / rows
    if (th > maxH) { th = maxH; tw = th * 16 / 9 }
    val left = (w - (tw * cols + gap * (cols - 1))) / 2
    val top = (h - (th * rows + gap * (rows - 1))) / 2
    return MultiRect(left + i % cols * (tw + gap), top + i / cols * (th + gap), tw, th)
}
