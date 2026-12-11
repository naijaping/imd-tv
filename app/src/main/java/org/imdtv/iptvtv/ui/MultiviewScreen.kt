package org.imdtv.iptvtv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.data.repo.RailEntry
import org.imdtv.iptvtv.ui.home.guideProgressBlue
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** "Add a channel"'s fill. */
private val ADD_NAVY = Color(0xFF1A2347)

/**
 * Multiview (from the live OSD): up to four live channels on black, each in its own player; only the focused tile has
 * sound. OK = that channel full screen (the others stop); hold OK = Make main tile, Change channel, Remove, Full screen;
 * "Add a channel" or Change channel opens the picker on the right. Back = full screen on the focused channel.
 * Streams start one after another, and every tile's player is released when it leaves the screen.
 */
@Composable
fun MultiviewScreen(channels: List<ChannelEntity>, live: LiveViewModel, onSet: (List<ChannelEntity>) -> Unit,
                    onFull: (ChannelEntity) -> Unit, onRemove: (ChannelEntity) -> Unit, onMain: (ChannelEntity) -> Unit) {
    val strip by live.strip.collectAsState()
    val now by live.now.collectAsState() // the progress bars move with it (every 30 s), only while the screen is up
    val lifecycle by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val onScreen = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val limit by produceState<MultiviewLimit?>(null) { value = live.multiviewLimit() }
    val max = limit?.max ?: MULTI_MAX
    var focusedId by remember { mutableStateOf(channels.firstOrNull()?.id) }
    var menuFor by remember { mutableStateOf<ChannelEntity?>(null) }
    // The picker: open (null = closed); [replace] = Change channel on that tile.
    var picker by remember { mutableStateOf<Picker?>(null) }
    val programmes by produceState(emptyMap<Long, GuideProgramme>(), channels.map { it.id }, now) { value = live.onNowFor(channels, now) }
    val focus = remember { HashMap<Long, FocusRequester>() }
    fun req(id: Long) = focus.getOrPut(id) { FocusRequester() }
    val addFocus = remember { FocusRequester() }
    val showAdd = channels.size < max
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { (channels.firstOrNull()?.let { req(it.id) } ?: addFocus).requestFocus() } }
    // Back: full screen on the focused channel (the picker and menus have their own Back).
    BackHandler(enabled = picker == null && menuFor == null) { (channels.find { it.id == focusedId } ?: channels.firstOrNull())?.let(onFull) }

    Box(Modifier.fillMaxSize().background(Color.Black).testTag("multiview")) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val count = channels.size + if (showAdd) 1 else 0
            channels.forEachIndexed { i, ch ->
                key(ch.id) {
                    val r = multiviewRect(i, count, maxWidth.value, maxHeight.value)
                    VideoTile(ch, ch.displayName(strip), programmes[ch.id], now, live, onScreen, startDelayMs = i * TILE_STAGGER_MS, sound = focusedId == ch.id,
                        focused = focusedId == ch.id,
                        modifier = Modifier.offset(r.x.dp, r.y.dp).size(r.w.dp, r.h.dp).focusRequester(req(ch.id)).onLongOk { menuFor = ch },
                        onFocused = { focusedId = ch.id }, onClick = { onFull(ch) })
                }
            }
            if (showAdd) {
                val r = multiviewRect(channels.size, count, maxWidth.value, maxHeight.value)
                FocusBox(onClick = { picker = Picker(null) }, modifier = Modifier.offset(r.x.dp, r.y.dp).size(r.w.dp, r.h.dp).focusRequester(addFocus).testTag("multiviewAdd"),
                    onFocused = { focusedId = null }) { f ->
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(cardCornerRadius)).background(ADD_NAVY)
                        .then(if (f) Modifier.border(3.dp, guideProgressBlue, RoundedCornerShape(cardCornerRadius)) else Modifier), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("+", fontSize = 48.sp, fontWeight = FontWeight.Light, color = Color(0xFFCFD8F2))
                            Text(stringResource(R.string.mv_add_channel), fontSize = 16.sp, color = Color(0xFFCFD8F2))
                        }
                    }
                }
            }
        }
        // The picker over the tiles (dimmed); they keep playing.
        if (picker != null) Box(Modifier.fillMaxSize().background(Color(0x99000000)))
        AnimatedVisibility(picker != null, modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally { it }, exit = slideOutHorizontally { it }) {
            val p = picker ?: return@AnimatedVisibility
            MultiviewPicker(live, channels, max, limit, replace = p.replace, onClose = { picker = null }, onApply = { list -> picker = null; onSet(list) })
        }
    }
    menuFor?.let { ch ->
        ContextMenu(ch.displayName(strip), listOfNotNull(
            if (channels.firstOrNull()?.id != ch.id) stringResource(R.string.mv_make_main) to { menuFor = null; onMain(ch) } else null,
            stringResource(R.string.mv_change_channel) to { menuFor = null; picker = Picker(ch) },
            stringResource(R.string.mv_remove) to { menuFor = null; onRemove(ch) },
            stringResource(R.string.sports_watch_full) to { menuFor = null; onFull(ch) },
        )) { menuFor = null }
    }
}

private class Picker(val replace: ChannelEntity?)

/** Tiles start this far apart, so the box doesn't open every stream at the same instant. */
private const val TILE_STAGGER_MS = 800L

@Composable
private fun VideoTile(ch: ChannelEntity, name: String, now: GuideProgramme?, t: Long, live: LiveViewModel, onScreen: Boolean, startDelayMs: Long,
                      sound: Boolean, focused: Boolean, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    // One player per tile, released as soon as the tile goes (leaving Multiview, Remove, Change channel).
    val pm = remember { live.tilePlayer("${ch.id} $name") }
    DisposableEffect(pm) { onDispose { pm.release() } }
    var problem by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(onScreen) {
        if (!onScreen) return@LaunchedEffect pm.stop()
        problem = null
        delay(startDelayMs)
        if (!live.playInTile(pm, ch)) problem = context.getString(R.string.multi_locked)
    }
    // A stream that fails (or a box that can't decode one more) says so in its tile; the others play on.
    LaunchedEffect(pm) { pm.errors.collect { problem = context.getString(R.string.mv_cant_play) } }
    // Sound follows focus by volume alone: the stream is never stopped or loaded again for it.
    LaunchedEffect(sound) { pm.setVolume(if (sound) 1f else 0f) }
    val buffering by pm.buffering.collectAsState()
    val shape = RoundedCornerShape(cardCornerRadius)
    FocusBox(onClick, modifier.testTag("multiviewTile_${ch.id}"), onFocused) { _ ->
        Box(Modifier.fillMaxSize().clip(shape).background(Color(0xFF0B0B0B))) {
            AndroidView(factory = { ctx -> PlayerView(ctx).also {
                it.useController = false
                it.isFocusable = false
                it.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                pm.attach(it)
            } }, onRelease = { pm.detach(it) }, modifier = Modifier.fillMaxSize())
            if (buffering && problem == null) Spinner(Modifier.align(Alignment.Center), 28.dp, Color.White)
            problem?.let { Text(it, fontSize = 14.sp, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(16.dp)) }
            // Bottom: a soft gradient, the info line, the hint (focused tile), the programme's progress.
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB3000000))))
                .padding(start = 12.dp, end = 12.dp, top = 28.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val number = (ch.customNumber ?: ch.number)?.let { "$it  " }.orEmpty()
                    Text(number + name + (now?.let { "  ·  ${it.title}" } ?: ""), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    // The tile you hear.
                    if (sound) Text("🔊", fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp).testTag("multiviewSound"))
                }
                if (focused) Text(stringResource(R.string.mv_tile_hint), fontSize = 11.sp, color = Color(0xB3FFFFFF), maxLines = 1)
                now?.let { p ->
                    val f = ((t - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f)
                    Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(2.dp).clip(RoundedCornerShape(1.dp)).background(Color(0x33FFFFFF))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(guideProgressBlue))
                    }
                }
            }
            if (focused) Box(Modifier.fillMaxSize().border(3.dp, guideProgressBlue, shape))
        }
    }
}

/**
 * "Create your own Multiview": the channels of a category (the guide's to start with; Left/Right on the category line
 * changes it), what's on, time left and the logo. OK ticks or unticks, up to [max]; Watch in Multiview applies.
 * [replace]: Change channel on that tile: OK on a channel puts it there and closes.
 */
@Composable
private fun MultiviewPicker(live: LiveViewModel, current: List<ChannelEntity>, max: Int, limit: MultiviewLimit?, replace: ChannelEntity?,
                            onClose: () -> Unit, onApply: (List<ChannelEntity>) -> Unit) {
    BackHandler(onBack = onClose)
    val colors = LocalTheme.current.colors
    val strip by live.strip.collectAsState()
    val logoSource by live.logoSource.collectAsState()
    val rail by live.rail.collectAsState()
    val entries = remember(rail) { rail.orEmpty().map { it.entry } }
    val start = live.entry.collectAsState().value
    var at by remember(entries) { mutableStateOf(entries.indexOfFirst { it.key == start?.key }.coerceAtLeast(0)) }
    val entry: RailEntry? = entries.getOrNull(at)
    // The selection: channels (by id), the playing ones first, apart from the category being browsed. Browsing only changes
    // the list below it: never the selection, the tiles, the guide's category or the playlist in use.
    val chosen = remember { mutableStateListOf<ChannelEntity>().also { it.addAll(current) } }
    val t = System.currentTimeMillis()
    val list by produceState<List<ChannelEntity>?>(null, entry?.key) { value = entry?.let { live.multiviewChannels(it) } }
    val all = remember(list, chosen.toList()) { (chosen + list.orEmpty()).distinctBy { it.id } }
    val now by produceState(emptyMap<Long, GuideProgramme>(), all.map { it.id }) { value = live.onNowFor(all, t) }
    // Each card shows its channel's own category.
    val categoryNames by produceState(emptyMap<Long, String>(), all.mapNotNull { it.categoryId }.toSet()) {
        value = live.categoryNames(all.mapNotNull { it.categoryId }.toSet())
    }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(2_500); notice = null } }
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { firstFocus.requestFocus() } }
    val tooMany = stringResource(R.string.mv_max, max)
    fun toggle(ch: ChannelEntity) {
        val picked = chosen.any { it.id == ch.id }
        when {
            replace != null -> onApply(current.map { if (it.id == replace.id) ch else it }.distinctBy { it.id })
            picked -> chosen.removeAll { it.id == ch.id }
            chosen.size >= max -> notice = tooMany
            else -> chosen.add(ch)
        }
    }
    @Composable fun Card(ch: ChannelEntity, key: String) {
        val picked = chosen.any { it.id == ch.id }
        PickerCard(ch, ch.categoryId?.let { categoryNames[it] }.orEmpty(), now[ch.id], t, strip, logoSource, picked = picked,
            full = !picked && chosen.size >= max, mark = replace == null, testTag = key) { toggle(ch) }
    }

    // One scrolling column: the selection, then the category and its channels (the Selected cards stay put while browsing).
    LazyColumn(Modifier.fillMaxHeight().width(320.dp).padding(vertical = 20.dp).padding(end = 20.dp).clip(RoundedCornerShape(18.dp))
        .background(Brush.linearGradient(colors.bg)).padding(18.dp).testTag("multiviewPicker"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "head") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // One line at the panel's width (a longer translation ends in "…"); the subtitle a step smaller, close under it.
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.mv_title), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("multiviewTitle"))
                Text(stringResource(R.string.mv_subtitle, max), fontSize = 12.sp, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // Why fewer than four: the provider's streams, or this box.
            limit?.let { l ->
                val why = when {
                    l.providerMax != null && l.providerMax < MULTI_MAX && l.providerMax <= l.decoderMax -> stringResource(R.string.mv_provider_limit, l.providerMax)
                    l.decoderMax < MULTI_MAX -> stringResource(R.string.mv_device_limit, l.decoderMax)
                    else -> null
                }
                why?.let { Text(it, fontSize = 11.sp, color = Color(0xB3FFFFFF)) }
            }
            if (replace == null) {
                // Counts the whole selection, from every category.
                val n = chosen.size
                FocusBox(onClick = { if (n >= 2) onApply(chosen.toList()) }, modifier = Modifier.fillMaxWidth().focusRequester(firstFocus).testTag("multiviewWatch")) { f ->
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (f && n >= 2) Color.White else Color(0x33FFFFFF)).padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.mv_watch, n), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            color = if (n < 2) Color(0x80FFFFFF) else if (f) Color.Black else Color.White)
                    }
                }
            }
        } }
        // Selected: every channel picked, the playing one first, each with its own category; OK unticks.
        if (replace == null && chosen.isNotEmpty()) {
            item(key = "selectedTitle") { Text(stringResource(R.string.mv_selected), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(0xB3FFFFFF), modifier = Modifier.padding(top = 4.dp)) }
            items(chosen.toList(), key = { "s${it.id}" }) { ch -> Card(ch, "multiviewSelected_${ch.id}") }
        }
        // Category: Left / Right (only this list changes).
        item(key = "category") {
            FocusBox(onClick = {}, modifier = Modifier.fillMaxWidth().then(if (replace != null) Modifier.focusRequester(firstFocus) else Modifier)
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown || entries.isEmpty()) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionLeft -> { at = (at - 1 + entries.size) % entries.size; true }
                        Key.DirectionRight -> { at = (at + 1) % entries.size; true }
                        else -> false
                    }
                }.testTag("multiviewCategory")) { f ->
                Text("◀  " + (entry?.let { e -> if (e.titleRes != 0) stringResource(e.titleRes) else e.title }.orEmpty()) + "  ▶", fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).background(if (f) Color.White else Color.Transparent).padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
        notice?.let { n -> item(key = "notice") { Text(n, fontSize = 12.sp, color = Color(0xFFFFD27A), modifier = Modifier.testTag("multiviewNotice")) } }
        // The category's own channels (a selected one shows ✓ here too; the playing one isn't added to other categories).
        items(list.orEmpty(), key = { "c${it.id}" }) { ch -> Card(ch, "multiviewCard_${ch.id}") }
    }
}

/** One channel in the picker: its own category, what's on, time left, logo; ✓ or + on the right ([mark]). */
@Composable
private fun PickerCard(ch: ChannelEntity, category: String, p: GuideProgramme?, t: Long, strip: List<String>, logoSource: List<org.imdtv.iptvtv.data.settings.LogoKind>,
                       picked: Boolean, full: Boolean, mark: Boolean, testTag: String, onClick: () -> Unit) {
    FocusBox(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(testTag)) { f ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (f) Color(0x40FFFFFF) else Color(0x1AFFFFFF))
            .then(if (f) Modifier.border(1.dp, Color(0x99FFFFFF), RoundedCornerShape(10.dp)) else Modifier).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (category.isNotEmpty()) Text(category, fontSize = 11.sp, color = Color(0xB3FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p?.title ?: ch.displayName(strip), fontSize = 14.sp, fontWeight = if (f) FontWeight.Bold else FontWeight.Normal, color = Color.White,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    p?.let { Text(stringResource(R.string.mv_min_left, ((it.stop - t) / 60_000).coerceAtLeast(0)), fontSize = 12.sp, color = Color(0xCCFFFFFF)) }
                    Spacer(Modifier.width(8.dp))
                    ListLogo(ch, logoSource, 54.dp, 18.dp, Modifier.size(54.dp, 18.dp)) {
                        Text(ch.displayName(strip), fontSize = 11.sp, color = Color(0xCCFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (mark) Box(Modifier.padding(start = 8.dp).size(22.dp).clip(CircleShape)
                .then(if (picked) Modifier.background(Color.White) else Modifier.border(1.5.dp, if (full) Color(0x55FFFFFF) else Color.White, CircleShape)),
                contentAlignment = Alignment.Center) {
                Text(if (picked) "✓" else "+", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (picked) Color.Black else if (full) Color(0x55FFFFFF) else Color.White)
            }
        }
    }
}
