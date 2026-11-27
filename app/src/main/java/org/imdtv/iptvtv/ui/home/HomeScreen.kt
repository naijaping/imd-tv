package org.imdtv.iptvtv.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.settings.HomeRow
import org.imdtv.iptvtv.recording.RecordingEntity
import org.imdtv.iptvtv.ui.ChannelLogo
import org.imdtv.iptvtv.ui.ContextMenu
import org.imdtv.iptvtv.ui.FocusBox
import org.imdtv.iptvtv.ui.ListLogo
import org.imdtv.iptvtv.ui.clockTime
import org.imdtv.iptvtv.ui.live.LiveViewModel
import org.imdtv.iptvtv.ui.onLongOk
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.theme.themeBackground
import org.imdtv.iptvtv.ui.vod.VodItem
import org.imdtv.iptvtv.ui.vod.VodViewModel

/** The playlist's name clean-up, for channel names on Home. */
private val LocalStrip = androidx.compose.runtime.staticCompositionLocalOf { emptyList<String>() }
@Composable private fun ChannelEntity.shownName() = displayName(LocalStrip.current)

/** The guide's programme blue: Home's progress bars (thin, rounded ends, inside the card's corners). */
val guideProgressBlue = Color(0xFF1EA7E8)

/** The hero settles on a card only once the highlight rests this long (fast scrolling changes nothing). */
const val HERO_SETTLE_MS = 275L

/** Where Home's rows start: the hero takes the ~45% above. */
private val ROWS_TOP = 268.dp
private val SIDE = 48.dp
/** Landscape cards: about 4½ across the 864dp between the margins, so a row plainly goes on. */
private val CARD_W = 176.dp
private val CARD_H = CARD_W * 9 / 16
private val POSTER_H = 150.dp
private val POSTER_W = POSTER_H * 2 / 3
private val CARD_GAP = 14.dp
/** A row's title line (17sp + 8dp below) and the row's 6dp focus padding above the cards. */
private val ROW_TITLE_SPACE = 42.dp

/**
 * Home (Settings › Home): a hero for the focused card over a large picture, then rows of cards. Each row loads on its
 * own while on screen (HomeViewModel); the hero follows the highlight once it rests ([HERO_SETTLE_MS]).
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    home: HomeViewModel, vod: VodViewModel, live: LiveViewModel, nav: @Composable () -> Unit, pingMs: Int?,
    /** The movie's or series' page. */ onOpen: (VodItem) -> Unit,
    /** Plays [url] of [item] full screen from [startMs] ([episode]: the episode's remoteId, "" for a movie). */
    onPlay: (url: String, item: VodItem, episode: String, startMs: Long, title: String) -> Unit,
    onChannel: (ChannelEntity) -> Unit, onRecording: (RecordingEntity) -> Unit,
) {
    val settings by live.settings.collectAsState()
    val specs by home.rows.collectAsState()
    val colors = LocalTheme.current.colors
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState(home.columnPos.first, home.columnPos.second)
    // Each row's scroll position, kept in the view model so it survives full screen and back.
    val rowStates = remember { HashMap<String, LazyListState>() }
    fun rowState(key: String) = rowStates.getOrPut(key) { home.rowPos[key].let { LazyListState(it?.first ?: 0, it?.second ?: 0) } }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            home.columnPos = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
            rowStates.forEach { (k, s) -> home.rowPos[k] = s.firstVisibleItemIndex to s.firstVisibleItemScrollOffset }
        }
    }

    // The hero: the card focused, once the highlight rests; before that, the first card of the top row.
    var focusedCard by remember { mutableStateOf<HomeCard?>(null) }
    var heroCard by remember { mutableStateOf<HomeCard?>(null) }
    LaunchedEffect(focusedCard) { val f = focusedCard ?: return@LaunchedEffect; delay(HERO_SETTLE_MS); heroCard = f }
    // What each shown row holds (index in [specs]): null loading, else its first card or EMPTY. Decides which row takes focus first.
    val firstCards = remember { mutableStateMapOf<String, HomeCard?>() }
    val loaded = remember { mutableStateMapOf<String, Boolean>() } // key -> has cards
    val target = specs.firstOrNull { loaded[it.key] != false }?.takeIf { loaded[it.key] == true }
    val shownHero = heroCard ?: target?.let { firstCards[it.key] }
    var focusedRow by remember { mutableStateOf(-1) }
    var rowsHaveFocus by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<VodCard?>(null) }

    // Back: first back to the top row (then Back does what it always does: the top menu, the exit prompt).
    BackHandler(enabled = rowsHaveFocus && focusedRow > specs.indexOf(target)) {
        scope.launch {
            list.scrollToItem(0); home.lastFocusKey = null
            home.backToTop.value++
        }
    }

    val strip by live.strip.collectAsState()
    // Each screen entry puts focus back on the card left (or the first of the top row) once its row has loaded.
    LaunchedEffect(Unit) { home.claimFocus = true }
    CompositionLocalProvider(LocalStrip provides strip) {
    Box(Modifier.fillMaxSize().themeBackground(colors.vodBg)) {
        // Hero picture: right side, one at a time at screen size, fading into the theme colour left and below.
        val image = shownHero?.takeIf { settings.homeHeroImage }?.let { heroImage(it, vod) }
        if (image != null) HeroPicture(image, colors.vodBg)
        org.imdtv.iptvtv.ui.live.TopBar(settings.brandLogoPath, settings.brandLogoScale, nav, {
            org.imdtv.iptvtv.ui.TopClock(settings.showDateTime, settings.showDate && settings.datePlace == org.imdtv.iptvtv.data.settings.DatePlace.UNDER_TIME, pingMs)
        }, Modifier.padding(start = 24.dp, top = 22.dp, end = 24.dp))
        shownHero?.let { HomeHero(it, vod, live, settings.heroTitleScale, settings.heroLogoScale, Modifier.padding(start = SIDE, top = 84.dp).width(470.dp)) }

        val defaultSpec = LocalBringIntoViewSpec.current
        // The focused row sits at the same place under the hero: its title at the top of the rows' area.
        // The card's top sits under its row's title (title, gap and the row's focus padding), at the top of the rows' area.
        val titlePx = with(LocalDensity.current) { ROW_TITLE_SPACE.toPx() }
        val rowToTop = remember(titlePx) { object : BringIntoViewSpec { override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = offset - titlePx } }
        CompositionLocalProvider(LocalBringIntoViewSpec provides rowToTop) {
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 200.dp),
                modifier = Modifier.padding(top = ROWS_TOP).fillMaxSize().onFocusChanged { rowsHaveFocus = it.hasFocus }.testTag("homeRows")) {
                itemsIndexed(specs, key = { _, s -> s.key }) { i, spec ->
                    val cards by home.cards(spec).collectAsState()
                    LaunchedEffect(cards) {
                        cards?.let { loaded[spec.key] = it.isNotEmpty(); firstCards[spec.key] = it.firstOrNull() }
                    }
                    val claim = spec == target && !rowsHaveFocus && home.claimFocus
                    CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) {
                        HomeRowView(spec, cards, rowState(spec.key), settings.logoOrder,
                            focusKey = if (claim) home.lastFocusKey?.takeIf { k -> cards?.any { it.key == k } == true } ?: cards?.firstOrNull()?.key else null,
                            backToTop = home.backToTop.collectAsState().value.takeIf { spec == target },
                            onFocused = { card -> focusedCard = card; focusedRow = i; home.lastFocusKey = card.key; home.claimFocus = false },
                            onClick = { card ->
                                when (card) {
                                    is VodCard -> if (!card.continueRow) onOpen(card.item) else if (card.item.kind == Kind.MOVIE) {
                                        card.item.streamUrl?.let { onPlay(it, card.item, "", card.resumeMs, card.item.name) } ?: onOpen(card.item)
                                    } else scope.launch {
                                        val ep = home.episodeFor(card, vod)
                                        if (ep == null) onOpen(card.item)
                                        else onPlay(ep.first.streamUrl, card.item, ep.first.remoteId, ep.second, "${card.item.name} · S${ep.first.season}:E${ep.first.number}")
                                    }
                                    is ChannelCard -> onChannel(card.ch)
                                    is ProgrammeCard -> if (card.p.start <= System.currentTimeMillis()) onChannel(card.ch) else home.toggleReminder(card)
                                    is RecordingCard -> onRecording(card.r)
                                }
                            },
                            onLong = { card -> if (card is VodCard && card.continueRow) menuFor = card })
                    }
                }
            }
        }
    }
    }
    menuFor?.let { card ->
        ContextMenu(card.item.name, listOf(stringResource(R.string.home_remove_continue) to { home.removeContinue(card); menuFor = null })) { menuFor = null }
    }
}

/** The hero's large picture for [card]: a programme's image, a title's backdrop (loaded once the hero settles) or poster. */
@Composable
private fun heroImage(card: HomeCard, vod: VodViewModel): String? = when (card) {
    is VodCard -> {
        LaunchedEffect(card.item.id) { vod.loadDetail(card.item) }
        val d = vod.details.collectAsState().value[card.item.id]
        d?.backdrop ?: card.item.poster
    }
    is ChannelCard -> card.now?.icon
    is ProgrammeCard -> card.p.icon
    is RecordingCard -> null
}

@Composable
private fun HeroPicture(url: String, bg: Color) {
    val context = LocalContext.current
    // One picture at a time, at the size it's drawn (no full-resolution bitmaps); Coil fades the new one in.
    val (w, h) = with(LocalDensity.current) { 640.dp.roundToPx() to 360.dp.roundToPx() }
    val request = remember(url) { ImageRequest.Builder(context).data(url).size(w, h).crossfade(300).build() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
        Box(Modifier.size(640.dp, 360.dp)) {
            AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg, .25f to bg.copy(alpha = .8f), .6f to bg.copy(alpha = .15f), 1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, .8f to bg.copy(alpha = .7f), 1f to bg)))
        }
    }
}

/** Logo → title → description (2 lines) → meta line with outlined badges, as the guide's header. */
@Composable
private fun HomeHero(card: HomeCard, vod: VodViewModel, live: LiveViewModel, titleScale: Float, logoScale: Float, modifier: Modifier) {
    val muted = LocalTheme.current.colors.muted
    val now = System.currentTimeMillis()
    val details = vod.details.collectAsState().value
    val (title, desc, meta) = heroText(card, details, now)
    val badges = when (card) {
        is VodCard -> listOfNotNull(details[card.item.id]?.height?.let { h -> if (h >= 2000) "UHD" else if (h >= 700) "HD" else "SD" })
        is ChannelCard, is ProgrammeCard -> listOf("LIVE").takeIf { card is ChannelCard || (card as ProgrammeCard).p.start <= now }.orEmpty()
        is RecordingCard -> emptyList()
    }
    Column(modifier) {
        val ch = when (card) { is ChannelCard -> card.ch; is ProgrammeCard -> card.ch; else -> null }
        if (ch != null) Box(Modifier.size(64.dp * logoScale, 40.dp * logoScale).padding(bottom = 6.dp)) {
            ChannelLogo(ch, live.logoSource.collectAsState().value, Modifier.fillMaxSize(), fallback = {})
        }
        Text(title, fontSize = 28.sp * titleScale, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!desc.isNullOrBlank()) Text(desc, fontSize = 14.sp, lineHeight = 18.sp, color = Color.White.copy(alpha = .92f), maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (meta.isNotEmpty()) Text(meta, fontSize = 13.sp, color = muted)
            badges.forEach { b ->
                Text(b, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                    modifier = Modifier.border(1.dp, Color(0xB3FFFFFF), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
            }
        }
    }
}

@Composable
private fun heroText(card: HomeCard, details: Map<Long, org.imdtv.iptvtv.ui.vod.VodDetail>, now: Long): Triple<String, String?, String> = when (card) {
    is VodCard -> {
        val d = details[card.item.id]
        Triple(card.item.name, d?.plot, listOfNotNull(cardInfo(card), card.item.year?.toString()?.takeIf { !card.continueRow }, d?.genre).joinToString("  ·  "))
    }
    is ChannelCard -> Triple(card.now?.title ?: card.ch.shownName(), card.now?.desc,
        listOfNotNull(card.ch.shownName(), card.now?.let { stringResource(R.string.home_until, clockTime(it.stop)) }).joinToString("  ·  "))
    is ProgrammeCard -> Triple(card.p.title, card.p.desc, listOfNotNull(card.ch.shownName(),
        if (card.p.start <= now) stringResource(R.string.home_until, clockTime(card.p.stop)) else stringResource(R.string.home_starts, clockTime(card.p.start)),
        stringResource(R.string.home_reminder_set).takeIf { card.reminder }).joinToString("  ·  "))
    is RecordingCard -> Triple(card.r.title, card.r.description, listOfNotNull(card.r.channelName, org.imdtv.iptvtv.ui.dayDate(card.r.actualStart ?: card.r.scheduledStart),
        hm((card.r.actualEnd ?: card.r.scheduledEnd) - (card.r.actualStart ?: card.r.scheduledStart))).joinToString("  ·  "))
}

/** "1h 15m", "27m". */
fun hm(ms: Long): String {
    val m = (ms / 60_000).coerceAtLeast(0)
    return if (m >= 60) "${m / 60}h ${m % 60}m".removeSuffix(" 0m") else "${m}m"
}

/** A card's one line of info: "27m left  S9:E8", "Next episode", "until 9.30pm", "9.30pm". */
@Composable
private fun cardInfo(card: HomeCard): String? = when (card) {
    is VodCard -> when {
        card.nextEpisode -> stringResource(R.string.home_next_episode)
        card.leftMs != null -> listOfNotNull(stringResource(R.string.home_left, hm(card.leftMs)), card.label).joinToString("  ")
        else -> card.item.year?.toString()
    }
    is ChannelCard -> if (card.logoOnly) null else card.now?.let { stringResource(R.string.home_until, clockTime(it.stop)) } ?: card.ch.shownName()
    is ProgrammeCard -> listOfNotNull(
        if (card.p.start <= System.currentTimeMillis()) stringResource(R.string.home_until, clockTime(card.p.stop)) else clockTime(card.p.start),
        card.ch.shownName(), "🔔".takeIf { card.reminder }).joinToString("  ")
    is RecordingCard -> listOfNotNull(card.r.channelName, org.imdtv.iptvtv.ui.dayDate(card.r.actualStart ?: card.r.scheduledStart)).joinToString("  ")
}

/** A row's title. */
@Composable
private fun rowTitle(spec: RowSpec): String = spec.addon?.title ?: stringResource(spec.row.labelRes)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HomeRowView(
    spec: RowSpec, cards: List<HomeCard>?, state: LazyListState, logoOrder: List<org.imdtv.iptvtv.data.settings.LogoKind>,
    focusKey: String?, backToTop: Int?, onFocused: (HomeCard) -> Unit, onClick: (HomeCard) -> Unit, onLong: (HomeCard) -> Unit,
) {
    if (cards != null && cards.isEmpty()) { Spacer(Modifier.height(0.dp)); return } // an empty row hides (still watched for content)
    val poster = spec.row == HomeRow.NEW_MOVIES || spec.row == HomeRow.NEW_SERIES || spec.row == HomeRow.ADDON_CATALOGS
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusKey, cards?.size) {
        val k = focusKey ?: return@LaunchedEffect
        val i = cards?.indexOfFirst { it.key == k }?.takeIf { it >= 0 } ?: return@LaunchedEffect
        if (i !in state.layoutInfo.visibleItemsInfo.map { it.index }) state.scrollToItem(i)
        requestWhenPlaced(focus)
    }
    // Back on Home: the top row goes back to its start.
    LaunchedEffect(backToTop) { if (backToTop != null && backToTop > 0) { state.scrollToItem(0); requestWhenPlaced(focus) } }
    Column(Modifier.padding(bottom = 18.dp)) {
        Text(rowTitle(spec), fontSize = 17.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.padding(start = SIDE, bottom = 8.dp))
        if (cards == null) {
            // Placeholders while the row loads (not focusable: nothing to open yet).
            Row(Modifier.padding(start = SIDE), horizontalArrangement = Arrangement.spacedBy(CARD_GAP)) {
                repeat(5) { Box(Modifier.size(if (poster) POSTER_W else CARD_W, if (poster) POSTER_H else CARD_H).clip(RoundedCornerShape(8.dp)).background(Color(0x14FFFFFF))) }
            }
            Spacer(Modifier.height(40.dp))
            return@Column
        }
        LazyRow(state = state, contentPadding = PaddingValues(horizontal = SIDE, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(CARD_GAP),
            modifier = Modifier.focusRestorer().testTag("row_${spec.key}")) {
            items(cards, key = { it.key }) { card ->
                val wanted = card.key == (focusKey ?: cards.first().key)
                CardView(card, poster, logoOrder, Modifier.then(if (wanted) Modifier.focusRequester(focus) else Modifier),
                    onFocused = { onFocused(card) }, onClick = { onClick(card) }, onLong = { onLong(card) })
            }
        }
    }
}

/** Focuses [focus] once its card is laid out (a row just loaded places its cards a frame or two later). */
private suspend fun requestWhenPlaced(focus: FocusRequester) {
    repeat(20) {
        withFrameNanos { }
        if (runCatching { focus.requestFocus() }.isSuccess) return
    }
}

@Composable
private fun CardView(card: HomeCard, poster: Boolean, logoOrder: List<org.imdtv.iptvtv.data.settings.LogoKind>, modifier: Modifier,
                     onFocused: () -> Unit, onClick: () -> Unit, onLong: () -> Unit) {
    val colors = LocalTheme.current.colors
    val w = if (poster) POSTER_W else CARD_W
    val h = if (poster) POSTER_H else CARD_H
    FocusBox(onClick = onClick, onFocused = onFocused, modifier = modifier.onLongOk(onLong).testTag("card_${card.key}")) { f ->
        Column(Modifier.width(w)) {
            Box(
                Modifier.graphicsLayer { val s = if (f) 1.05f else 1f; scaleX = s; scaleY = s }
                    .border(2.dp, if (f) colors.focus else Color.Transparent, RoundedCornerShape(10.dp)).padding(2.dp)
                    .size(w, h).clip(RoundedCornerShape(8.dp)).background(colors.vodCard),
                contentAlignment = Alignment.Center,
            ) {
                CardPicture(card, poster, logoOrder, w, h)
                cardProgress(card)?.let { ProgressBar(it, Modifier.align(Alignment.BottomCenter)) }
            }
            if (!poster) {
                Text(cardTitle(card), fontSize = 14.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, top = 7.dp))
                cardInfo(card)?.let { Text(it, fontSize = 12.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, top = 1.dp)) }
            } else Text(cardTitle(card), fontSize = 12.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 3.dp, top = 6.dp))
        }
    }
}

@Composable
private fun cardTitle(card: HomeCard): String = when (card) {
    is VodCard -> card.item.name
    is ChannelCard -> if (card.logoOnly) card.ch.shownName() else card.now?.title ?: card.ch.shownName()
    is ProgrammeCard -> card.p.title
    is RecordingCard -> card.r.title
}

/** The card's picture at its own size (Coil decodes to the card's size and drops it when the card scrolls away). */
@Composable
private fun CardPicture(card: HomeCard, poster: Boolean, logoOrder: List<org.imdtv.iptvtv.data.settings.LogoKind>, w: Dp, h: Dp) {
    val muted = LocalTheme.current.colors.muted
    when (card) {
        is VodCard -> {
            Text(card.item.name, fontSize = 12.sp, color = muted, maxLines = 3, modifier = Modifier.padding(8.dp))
            card.item.poster?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        is ChannelCard -> channelPicture(card.ch, if (card.logoOnly) null else card.now?.icon, logoOrder, w, h)
        is ProgrammeCard -> channelPicture(card.ch, card.p.icon, logoOrder, w, h)
        is RecordingCard -> {
            val ch = remember(card.r.id) { card.r.channelLogo }
            if (ch != null) AsyncImage(ch, null, contentScale = ContentScale.Fit, modifier = Modifier.size(w * .5f, h * .5f))
            else Text(card.r.channelName, fontSize = 13.sp, color = muted)
        }
    }
}

/** A programme's image if it has one, else the channel's logo centred on a soft gradient (logo sizing as the guide's Logo only). */
@Composable
private fun channelPicture(ch: ChannelEntity, image: String?, logoOrder: List<org.imdtv.iptvtv.data.settings.LogoKind>, w: Dp, h: Dp) {
    if (image != null) { AsyncImage(image, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()); return }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x33FFFFFF), Color(0x0AFFFFFF)))), contentAlignment = Alignment.Center) {
        ListLogo(ch, logoOrder, w * .62f, h * .5f, Modifier.size(w * .62f, h * .5f), alignment = Alignment.Center) {
            Text(ch.shownName(), fontSize = 14.sp, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun cardProgress(card: HomeCard): Float? {
    val now = System.currentTimeMillis()
    return when (card) {
        is VodCard -> card.progress
        is ChannelCard -> card.now?.let { p -> ((now - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f) }
        is ProgrammeCard -> card.p.takeIf { it.start <= now }?.let { p -> ((now - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f) }
        is RecordingCard -> card.r.positionMs.takeIf { it > 0 }?.let { pos ->
            val len = (card.r.actualEnd ?: card.r.scheduledEnd) - (card.r.actualStart ?: card.r.scheduledStart)
            if (len > 0) (pos.toFloat() / len).coerceIn(0f, 1f) else null
        }
    }
}

/** guideProgressBlue over a faint track, 3.5dp with rounded ends, inset from the card's rounded corners. */
@Composable
private fun ProgressBar(fraction: Float, modifier: Modifier) {
    Box(modifier.fillMaxWidth().height(3.5.dp + 16.dp).padding(horizontal = 10.dp, vertical = 8.dp).drawBehind {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(guideProgressBlue.copy(alpha = .28f), Offset.Zero, size, r)
        if (fraction > 0f) drawRoundRect(guideProgressBlue, Offset.Zero, Size(maxOf(size.width * fraction, size.height), size.height), r)
    }.testTag("progress"))
}
