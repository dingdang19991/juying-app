package app.iduanju.ui.tv.detail

import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.ui.detail.EpisodeGroups
import org.junit.Assert.assertEquals
import org.junit.Test

class TvEpisodePickerTest {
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
