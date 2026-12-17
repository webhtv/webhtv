package com.fongmi.android.tv.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PushParserTest {

    @Test
    public void fromTextExtractsTitleAfterPipe() {
        PushParser.Parsed parsed = PushParser.fromText("https://cdn.test/movie.mp4|莫离");

        assertEquals("https://cdn.test/movie.mp4", parsed.getUrl());
        assertEquals("莫离", parsed.getTitle());
        assertEquals("莫离", parsed.getName());
        assertEquals("https://cdn.test/movie.mp4|莫离", parsed.getId());
    }

    @Test
    public void fromTextExtractsTitleFromQuarkShare() {
        PushParser.Parsed parsed = PushParser.fromText("https://pan.quark.cn/s/da1777a548ea|丢");

        assertEquals("https://pan.quark.cn/s/da1777a548ea", parsed.getUrl());
        assertEquals("丢", parsed.getTitle());
        assertEquals("丢", parsed.getName());
    }

    @Test
    public void fromTextExtractsTitleFromBaiduShareWithPassword() {
        PushParser.Parsed parsed = PushParser.fromText("https://pan.baidu.com/s/1yfjq53RDyugPJIGjJh3_HA?pwd=v659|F 凡人#修仙传 动漫");

        assertEquals("https://pan.baidu.com/s/1yfjq53RDyugPJIGjJh3_HA?pwd=v659", parsed.getUrl());
        assertEquals("F 凡人#修仙传 动漫", parsed.getTitle());
        assertEquals("F 凡人#修仙传 动漫", parsed.getName());
    }

    @Test
    public void fromTextSniffsUrlBeforePipeTitle() {
        PushParser.Parsed parsed = PushParser.fromText("推送 https://cdn.test/movie.mp4?token=1 | 莫离 (2026)");

        assertEquals("https://cdn.test/movie.mp4?token=1", parsed.getUrl());
        assertEquals("莫离 (2026)", parsed.getTitle());
    }

    @Test
    public void fromTextKeepsHeaderSuffixInUrl() {
        PushParser.Parsed parsed = PushParser.fromText("https://cdn.test/movie.mp4|User-Agent=WebHTV");

        assertEquals("https://cdn.test/movie.mp4|User-Agent=WebHTV", parsed.getUrl());
        assertEquals("", parsed.getTitle());
    }

    @Test
    public void fromIdSplitsEncodedPushTitle() {
        PushParser.Parsed parsed = PushParser.fromId("https://cdn.test/movie.m3u8|莫离");

        assertEquals("https://cdn.test/movie.m3u8", parsed.getUrl());
        assertEquals("莫离", parsed.getTitle());
    }

    @Test
    public void fromTextKeepsEd2kPipesWithoutTitle() {
        PushParser.Parsed parsed = PushParser.fromText("ed2k://|file|movie.mkv|123|abcdef|/");

        assertEquals("ed2k://|file|movie.mkv|123|abcdef|/", parsed.getUrl());
        assertEquals("", parsed.getTitle());
    }

    @Test
    public void fromTextKeepsEd2kWithSpacesInFileName() {
        String url = "ed2k://|file|彼女×彼女×彼女～三姉妹とのドキドキ共同生活～ 02 都会はトイレ、保健室、メイドパラダイス 4K+120FPS.mkv|2792587122|D9637A2C5CEE0302C7BC0C84FC358E25|/";

        PushParser.Parsed parsed = PushParser.fromText(url);

        assertEquals(url, parsed.getUrl());
        assertEquals("", parsed.getTitle());
    }

    @Test
    public void fromTextSniffsEd2kWithSpacesFromFreeText() {
        String url = "ed2k://|file|彼女×彼女×彼女～三姉妹とのドキドキ共同生活～ 02 都会はトイレ、保健室、メイドパラダイス 4K+120FPS.mkv|2792587122|D9637A2C5CEE0302C7BC0C84FC358E25|/";

        PushParser.Parsed parsed = PushParser.fromText("分享 " + url + " 你看看");

        assertEquals(url, parsed.getUrl());
        assertEquals("", parsed.getTitle());
    }

    @Test
    public void fromTextStillStripsPipesAfterEd2kLink() {
        String url = "ed2k://|file|movie with spaces.mkv|123|D9637A2C5CEE0302C7BC0C84FC358E25|/";

        PushParser.Parsed parsed = PushParser.fromText("推送 " + url + " | 电影标题");

        assertEquals(url, parsed.getUrl());
        assertEquals("电影标题", parsed.getTitle());
    }

    @Test
    public void fromTextKeepsExtendedEd2kFieldsAndTitle() {
        String hash = "D9637A2C5CEE0302C7BC0C84FC358E25";
        for (String name : new String[]{"movie.mkv", "movie with spaces.mkv"}) {
            for (String suffix : new String[]{"h=ABCDEFGHIJKLMNOPQRSTUVWXYZ234567|/", "/|sources,192.168.1.2:4662|/", "h=ABCDEFGHIJKLMNOPQRSTUVWXYZ234567|/|sources,192.168.1.2:4662|/"}) {
                String link = "ed2k://|file|" + name + "|123|" + hash + "|" + suffix;
                PushParser.Parsed plain = PushParser.fromText(link);
                assertEquals(link, plain.getUrl());
                assertEquals("", plain.getTitle());
                java.util.regex.Matcher sniffed = Sniffer.AI_PUSH.matcher("推送 " + link + " | 电影标题");
                assertTrue(sniffed.find());
                assertEquals(link, sniffed.group());
                PushParser.Parsed titled = PushParser.fromText("推送 " + link + " | 电影标题");
                assertEquals(link, titled.getUrl());
                assertEquals("电影标题", titled.getTitle());
            }
        }
    }

    @Test
    public void fromTextStripsPushScheme() {
        PushParser.Parsed parsed = PushParser.fromText("push://https://cdn.test/movie.mp4|莫离");

        assertEquals("https://cdn.test/movie.mp4", parsed.getUrl());
        assertEquals("莫离", parsed.getTitle());
    }

    @Test
    public void skipsAutoTmdbForObviousNetworkLocationsWithoutTitle() {
        assertTrue(PushParser.fromId("https://cdn.test/movie.mp4").shouldSkipAutoTmdbMatch());
        assertTrue(PushParser.fromId("http://cdn.test/live.m3u8").shouldSkipAutoTmdbMatch());
        assertTrue(PushParser.fromId("file:///storage/emulated/0/Movies/movie.mkv").shouldSkipAutoTmdbMatch());
        assertTrue(PushParser.fromId("content://media/external/video/media/12").shouldSkipAutoTmdbMatch());
        assertTrue(PushParser.fromId("smb://server/share/movie.mkv").shouldSkipAutoTmdbMatch());
    }

    @Test
    public void skipsAutoTmdbForObviousLocalPathsWithoutTitle() {
        assertTrue(PushParser.fromId("/storage/emulated/0/Movies/movie.mkv").shouldSkipAutoTmdbMatch());
        assertTrue(PushParser.fromId("C:\\Movies\\movie.mkv").shouldSkipAutoTmdbMatch());
        assertTrue(PushParser.fromId("\\\\server\\share\\movie.mkv").shouldSkipAutoTmdbMatch());
    }

    @Test
    public void explicitPipeTitleAlwaysKeepsTmdbMatching() {
        PushParser.Parsed network = PushParser.fromId("https://cdn.test/movie.mp4|流浪地球");
        PushParser.Parsed local = PushParser.fromId("/storage/emulated/0/movie.mkv|流浪地球");
        PushParser.Parsed unusual = PushParser.fromId("https://cdn.test/movie.mp4|http爱情故事");

        assertTrue(network.hasExplicitTitle());
        assertFalse(network.shouldSkipAutoTmdbMatch());
        assertTrue(local.hasExplicitTitle());
        assertFalse(local.shouldSkipAutoTmdbMatch());
        assertTrue(unusual.hasExplicitTitle());
        assertFalse(unusual.shouldSkipAutoTmdbMatch());
    }

    @Test
    public void normalTitlesAndWeakPathHintsKeepTmdbMatching() {
        assertFalse(PushParser.fromId("流浪地球").shouldSkipAutoTmdbMatch());
        assertFalse(PushParser.fromId("Fate/stay night").shouldSkipAutoTmdbMatch());
        assertFalse(PushParser.fromId("movie.mkv").shouldSkipAutoTmdbMatch());
    }
}
