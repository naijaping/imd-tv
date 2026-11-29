package org.imdtv.iptvtv.recording

import org.imdtv.iptvtv.data.db.SeriesRuleEntity
import org.imdtv.iptvtv.data.epg.EpisodeFlags
import org.imdtv.iptvtv.data.repo.GuideProgramme

/**
 * Series recording's rules, kept apart from Android so they can be tested.
 *
 * Which programmes are one series (always on one channel):
 *  1. the feed's series id when it has one (XMLTV dd_progid: "EP01234567.0005" → show 01234567), else
 *  2. the title, compared loosely (case, spaces and a "New:" prefix ignored) — but only for a programme the guide marks
 *     as an episode (a season/episode or any episode-num), so a one-off film or a news bulletin can't start a series.
 * A programme with neither isn't offered Record series.
 */
object Series {
    private val NEW_PREFIX = Regex("""^\s*new\s*:\s*""", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("""\s+""")

    /** The title without "New:", lowercased, single-spaced. */
    fun normTitle(title: String): String = title.replace(NEW_PREFIX, "").replace(SPACES, " ").trim().lowercase()

    /** The title as shown, without "New:". */
    fun shownTitle(title: String): String = title.replace(NEW_PREFIX, "").trim().ifEmpty { title }

    /** [p]'s series on its channel, or null when it can't be told to be part of one. */
    fun keyOf(p: GuideProgramme): String? = when {
        !p.seriesId.isNullOrBlank() -> "id:${p.seriesId}"
        p.season != null || p.episode != null || !p.episodeNum.isNullOrBlank() -> normTitle(p.title).takeIf { it.isNotEmpty() }?.let { "t:$it" }
        else -> null
    }

    /** Whether [p] belongs to the series [key] (title rules match by title alone, as some showings carry no episode info). */
    fun matches(key: String, p: GuideProgramme): Boolean =
        if (key.startsWith("id:")) "id:${p.seriesId}" == key else key == "t:${normTitle(p.title)}" || keyOf(p) == key

    /** New: marked `<new/>`, titled "New: …", or not marked as previously shown. */
    fun isNew(p: GuideProgramme): Boolean =
        p.flags and EpisodeFlags.NEW != 0 || NEW_PREFIX.containsMatchIn(p.title) || p.flags and EpisodeFlags.REPEAT == 0

    /** Which episode [p] is: season/episode when known, else title + description; null = can't tell (never skipped as a repeat). */
    fun episodeKey(p: GuideProgramme): String? = when {
        p.season != null && p.episode != null -> "s${p.season}e${p.episode}"
        p.episode != null && p.season == null && p.seriesId != null -> "e${p.episode}"
        !p.desc.isNullOrBlank() -> "td:${normTitle(p.title)}|${p.desc.replace(SPACES, " ").trim().lowercase().hashCode()}"
        else -> null
    }

    /** Statuses whose episode counts as recorded (or about to be) for New episodes only. */
    val HAVE = setOf(RecStatus.SCHEDULED, RecStatus.RECORDING, RecStatus.DONE, RecStatus.STOPPED)

    /**
     * What [rule] should schedule from the channel's [upcoming] programmes (offset-corrected): its showings not started
     * by [now], not already scheduled ([taken]: programme starts with a recording row on this channel, any status, so a
     * cancelled-by-conflict or skipped one isn't asked again), and for New episodes only, new ones not already
     * recorded ([recordedEpisodes]) — each episode once, its first showing.
     */
    fun plan(rule: SeriesRuleEntity, upcoming: List<GuideProgramme>, taken: Set<Long>, recordedEpisodes: Set<String>, now: Long): List<GuideProgramme> {
        val seen = HashSet(recordedEpisodes)
        return upcoming.sortedBy { it.start }.filter { p ->
            if (p.start <= now || p.start in taken || !matches(rule.seriesKey, p)) return@filter false
            if (!rule.newOnly) return@filter true
            if (!isNew(p)) return@filter false
            val k = episodeKey(p) ?: return@filter true
            seen.add(k)
        }
    }
}

/** A planned recording's clash with others on the same playlist (connection limit). */
data class Clash(val title: String, val start: Long, val with: List<String>)

/**
 * Would recording [start, end) on [channelId] need more connections than [limit] (unknown: 1) alongside [others]
 * (scheduled or recording on the same playlist)? Back-to-back on one channel shares a connection, so it never counts.
 * Returns the titles it overlaps, or empty when it fits.
 */
fun clashesWith(start: Long, end: Long, channelId: Long, others: List<RecordingEntity>, limit: Int?): List<String> {
    val overlapping = others.filter { it.channelId != channelId && it.scheduledStart < end && start < it.scheduledEnd }
    if (overlapping.isEmpty()) return emptyList()
    val max = (limit ?: 1).coerceAtLeast(1)
    // The busiest moment within [start, end): at each start (this one's and the overlapping ones'), count what is on.
    val points = (overlapping.map { maxOf(it.scheduledStart, start) } + start).distinct()
    val peak = points.maxOf { t -> overlapping.count { it.scheduledStart <= t && t < it.scheduledEnd } } + 1
    return if (peak > max) overlapping.map { it.title }.distinct() else emptyList()
}
