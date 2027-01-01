package com.nuvio.tv.core.player

import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamAutoPlaySource
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlainSourcesTest {
    private val names = setOf("Torrentio", "Debridio", "Comet")
    private var n = 0

    @Before fun start() { SourceHealth.clear(); PlainSources.set(true, "Debridio") }
    @After fun end() { SourceHealth.clear(); PlainSources.set(false, "") }

    private fun link(addon: String, title: String, name: String = "[RD+] $addon") = Stream(
        name = name, title = title, description = null, url = "https://$addon.example/${n++}", ytId = null,
        infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null, addonName = addon, addonLogo = null
    )

    private fun pick(vararg streams: Stream, mode: StreamAutoPlayMode = StreamAutoPlayMode.QUALITY_RANK, binge: String? = null) =
        StreamAutoPlaySelector.selectAutoPlayStream(
            streams = streams.toList(), mode = mode, regexPattern = "", source = StreamAutoPlaySource.ALL_SOURCES,
            installedAddonNames = names, selectedAddons = emptySet(), selectedPlugins = emptySet(),
            preferredBingeGroup = binge, preferBingeGroupInSelection = binge != null
        )

    @Test
    fun onlyWhatSaysItIsPlain() {
        for (good in listOf(
            "Film.2024.1080p.WEB-DL.DDP5.1.H.264-FLUX.mkv", "Film 720p HDTV x264", "Film.1080P.BluRay.x265.10bit.mkv",
            "Film.1080p.HDRip.mkv", "Film.1080p.SDR.WEB.mkv", "Film DVDRip remaster 720p", "1080p"
        )) assertTrue(good, PlainSources.isPlain(good))
        for (bad in listOf(
            "Film.2024.2160p.WEB-DL.mkv", "Film 4K 1080p", "Film.1080p.UHD.BluRay.mkv", "Film.1080p.HDR.mkv", "Film.1080p.HDR10+.mkv",
            "Film.1080p.HDR10Plus.mkv", "Film.1080p.DV.HEVC.mkv", "Film.1080p.DoVi.mkv", "Film 1080p Dolby Vision", "Film.1080p.HLG.mkv",
            "Film.480p.mkv", "Film.WEB-DL.mkv", "Film HD", "Film.1440p.mkv", "Show.1080p.Hi10P.x264.mkv", "Film.1080p.HSBS.mkv", ""
        )) assertFalse(bad, PlainSources.isPlain(bad))
    }

    @Test
    fun theFileNameCountsToo() {
        val hidden = link("Debridio", "1080p").copy(behaviorHints = StreamBehaviorHints(
            notWebReady = null, bingeGroup = null, countryWhitelist = null, proxyHeaders = null, filename = "Film.1080p.DV.HDR10.mkv"))
        assertFalse(PlainSources.plays(hidden))
    }

    @Test
    fun theFirstAddonWinsWithItsBestPlainSource() {
        val other = link("Torrentio", "Film.1080p.BluRay.REMUX.mkv")
        val sharp = link("Debridio", "Film.2160p.DV.HDR.mkv")
        val low = link("Debridio", "Film.720p.WEB-DL.x264-NTb.mkv")
        val good = link("Debridio", "Film.1080p.WEB-DL.x264-NTb.mkv")
        for (mode in listOf(StreamAutoPlayMode.QUALITY_RANK, StreamAutoPlayMode.FIRST_STREAM))
            assertEquals(good, pick(other, sharp, low, good, mode = mode))
        assertNull(pick(good, mode = StreamAutoPlayMode.MANUAL))
    }

    @Test
    fun theOthersFollowWithPlainSourcesOnly() {
        val sharp = link("Debridio", "Film.2160p.HDR.mkv")
        val other = link("Comet", "Film.720p.WEB-DL.mkv")
        assertEquals(other, pick(sharp, link("Torrentio", "Film.2160p.mkv"), other))
        assertNull("the list shows", pick(sharp, link("Torrentio", "Film.1080p.HDR.mkv")))
    }

    @Test
    fun aDeadOrMissingOneOfTheFirstAddonMakesWay() {
        val dead = link("Debridio", "Film.1080p.WEB-DL.mkv")
        val waiting = link("Debridio", "Film.1080p.WEB-DL.mkv", name = "[RD download] Debridio")
        val other = link("Comet", "Film.1080p.WEB-DL.mkv")
        SourceHealth.rest(dead)
        assertEquals(other, pick(dead, waiting, other))
    }

    @Test
    fun backupsGoInTheSameOrder() {
        val sharp = link("Torrentio", "Film.2160p.WEB-DL.mkv")
        val other = link("Comet", "Film.1080p.BluRay.mkv")
        val one = link("Debridio", "Film.1080p.WEB-DL.mkv")
        val two = link("Debridio", "Film.720p.WEB-DL.mkv")
        for (mode in listOf(StreamAutoPlayMode.QUALITY_RANK, StreamAutoPlayMode.FIRST_STREAM))
            assertEquals(listOf(one, two, other), LinkSweep.pickOrder(listOf(sharp, other, two, one), PlayerSettings(streamAutoPlayMode = mode), names))
    }

    @Test
    fun theNextEpisodeKeepsItsReleaseUnlessThatIsTooMuch() {
        fun of(addon: String, title: String) = link(addon, title).copy(behaviorHints = StreamBehaviorHints(
            notWebReady = null, bingeGroup = "same", countryWhitelist = null, proxyHeaders = null))
        val first = link("Debridio", "Show.S01E02.1080p.WEB-DL.mkv")
        val same = of("Comet", "Show.S01E02.1080p.WEB-DL.mkv")
        val sharp = of("Comet", "Show.S01E02.2160p.HDR.mkv")
        assertEquals(same, pick(first, same, binge = "same"))
        assertEquals(first, pick(sharp, first, binge = "same"))
        assertNull(StreamAutoPlaySelector.selectEarlyBingeGroupMatch(listOf(sharp), "same"))
    }

    @Test
    fun theLinkOfLastTimeIsLeftOutOnlyWhenItIsTooMuch() {
        assertTrue(PlainSources.playsAgain("Debridio", null, "Film.mkv"))
        assertFalse(PlainSources.playsAgain("Debridio 4K", null, null))
        PlainSources.set(false, "Debridio")
        assertTrue(PlainSources.playsAgain("Debridio 4K"))
        assertTrue(PlainSources.plays(link("Comet", "Film.2160p.mkv")))
    }

    @Test
    fun theFirstAddonIsWaitedForButNotForever() = runTest {
        val settings = PlayerSettings(streamAutoPlayMode = StreamAutoPlayMode.QUALITY_RANK)
        val other = listOf(AddonStreams("Comet", null, listOf(link("Comet", "Film.1080p.WEB-DL.mkv"))))
        val both = other + AddonStreams("Debridio", null, listOf(link("Debridio", "Film.1080p.WEB-DL.mkv")))
        suspend fun waited(order: List<String>, found: () -> List<AddonStreams>): Long {
            val from = currentTime
            EarlyAutoPlay.awaitGoodSource(3_000, settings, { order }, found)
            return currentTime - from
        }
        assertEquals(8_000, waited(names.toList()) { other })
        val from = currentTime
        assertTrue(waited(names.toList()) { if (currentTime - from < 4_000) other else both } in 4_000..4_400)
        assertTrue("without it nobody waits longer", waited(listOf("Comet")) { other } <= 3_000)
    }
}
