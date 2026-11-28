package org.imdtv.iptvtv.ui.live

import android.os.Build
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.logos.shownLogos
import org.imdtv.iptvtv.ui.ChannelLogo
import org.imdtv.iptvtv.ui.HeroArt
import org.imdtv.iptvtv.ui.HeroArtView

/** How long focus must rest on a channel before its picture loads: a fast scroll starts no downloads. */
internal const val ART_DEBOUNCE_MS = 275L

/** What the guide's picture shows for the highlighted channel: its programme's picture, else its logo, else names. */
@Composable
internal fun guideArt(vm: LiveViewModel): HeroArt? {
    val focused by vm.focused.collectAsState()
    val channels by vm.channels.collectAsState()
    val programmes by vm.programmes.collectAsState()
    val now by vm.now.collectAsState()
    val cursor by vm.cursor.collectAsState()
    val inPast by vm.inPast.collectAsState()
    val strip by vm.strip.collectAsState()
    val ch = channels.find { it.id == focused?.id } ?: focused ?: return null // the list has the renamed copy
    val at = Timeline.cursorAt(cursor, now, inPast)
    val prog = programmes[ch.id]?.firstOrNull { it.start <= at && at < it.stop }
    return HeroArt("${ch.id}/${prog?.start}/${prog?.icon}", prog?.icon, ch, ch.displayName(strip), prog?.title)
}

/**
 * The empty preview of the Plus, Xcube and Gamestation guides (nothing playing): the highlighted channel's art (the
 * hero window's own, HeroArtView) after [ART_DEBOUNCE_MS] of rest, dimmed towards their header text and guide.
 * Coil cancels a request whose image leaves the screen and caches the rest (memory and disk).
 */
@Composable
internal fun PreviewArt(vm: LiveViewModel, modifier: Modifier = Modifier) {
    val target = guideArt(vm)
    val logoSource by vm.logoSource.collectAsState()
    var shown by remember { mutableStateOf(target) }
    // A new target restarts the wait (the old one is cancelled): only where focus rests gets loaded.
    LaunchedEffect(target?.key) { if (target?.key != shown?.key) { delay(ART_DEBOUNCE_MS); shown = target } }
    Crossfade(shown, modifier, animationSpec = tween(350), label = "previewArt") { a ->
        if (a != null) Box(Modifier.fillMaxSize()) {
            HeroArtView(a, logoSource)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0x99000000), .5f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.55f to Color.Transparent, 1f to Color(0x99000000))))
        }
    }
}
