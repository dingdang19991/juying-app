package app.iduanju.ui.tv.detail

import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.ui.detail.EpisodeGroups
import org.junit.Assert.assertEquals
import org.junit.Test

class TvEpisodePickerTest {
    @Test
    fun rangesCoverEveryEpisodeAndLabelsFollowCurrentLine() {
        for (total in listOf(0, 1, 30, 31, 50, 51, 300, 301, 600, 601)) {
            for (size in listOf(null, TV_PLAYER_EPISODE_PAGE_SIZE)) {
                val ranges = episodePickerRanges(total, size)
                assertEquals((0 until total).toList(), ranges.flatMap { it.toList() })
            }
        }
        val last = episodePickerRanges(52, TV_PLAYER_EPISODE_PAGE_SIZE).last()
        val firstLine = List(52) { HGEpisode(it + 1, "a$it") }
        val secondLine = List(52) { HGEpisode(it + 101, "b$it") }
        assertEquals("51-52", EpisodeGroups.label(last, firstLine))
        assertEquals("151-152", EpisodeGroups.label(last, secondLine))
    }

    @Test
    fun playerPagesUseExactlyFiftyEpisodes() {
        assertEquals(
            listOf(0..49, 50..99, 100..149, 150..199, 200..209),
            episodePickerRanges(210, TV_PLAYER_EPISODE_PAGE_SIZE),
        )
    }

    @Test
    fun defaultTvDetailGroupingKeepsExistingEpisodeGroupsPolicy() {
        assertEquals(EpisodeGroups.ranges(210), episodePickerRanges(210))
        assertEquals(EpisodeGroups.ranges(700), episodePickerRanges(700))
    }

    @Test
    fun currentEpisodeSelectsItsFiftyEpisodePlayerPage() {
        val detail = HGSeriesDetail(episodes = (1..210).map { HGEpisode(it, "episode-$it") })

        val playerState = defaultPickerState(detail, currentEpisode = 124, episodePageSize = TV_PLAYER_EPISODE_PAGE_SIZE)
        val detailState = defaultPickerState(detail, currentEpisode = 124)

        assertEquals(2, playerState.rangeIndex)
        assertEquals(4, detailState.rangeIndex)
    }
}
