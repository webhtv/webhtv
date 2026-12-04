package com.fongmi.android.tv.following;

import com.fongmi.android.tv.following.FollowingCalendarPolicy.DiscoveryEntry;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.Provider;

import org.junit.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import okhttp3.HttpUrl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BangumiCalendarClientTest {

    private final LocalDate wednesday = LocalDate.of(2026, 11, 18);

    @Test
    public void parsesWeeklyScheduleFiltersAdultAndFuturePremiereAndUpgradesCovers() {
        String body = """
                [
                  {"weekday":{"id":1},"items":[
                    {"id":101,"type":2,"name":"Original","name_cn":"中文名","air_date":"2026-10-01","summary":"番剧简介","rating":{"score":7.5},"images":{"large":"http://lain.bgm.tv/pic/cover/a.jpg"}},
                    {"id":102,"type":2,"name":"NSFW","nsfw":true},
                    {"id":103,"type":1,"name":"Book"},
                    {"id":104,"type":2,"name":"Future","air_date":"2026-12-01"}
                  ]},
                  {"weekday":{"id":3},"items":[
                    {"id":105,"type":2,"name":"FallbackName","images":{"common":"https://lain.bangumi.tv/b.jpg"}}
                  ]}
                ]
                """;
        List<DiscoveryEntry> entries = BangumiCalendarClient.parseWeek(body, wednesday);
        assertEquals(2, entries.size());
        DiscoveryEntry first = entries.get(0);
        assertEquals("bangumi:subject:101", first.identityKey);
        assertEquals("中文名", first.title);
        assertEquals(LocalDate.of(2026, 11, 16), first.date);
        assertEquals("https://lain.bgm.tv/pic/cover/a.jpg", first.poster);
        assertEquals(Provider.BANGUMI, first.provider);
        assertTrue(first.weekly);
        assertEquals("★ 7.5", first.name);
        assertEquals("Original", first.originalTitle);
        assertEquals("番剧简介", first.overview);
        assertEquals("2026", first.year);

        DiscoveryEntry second = entries.get(1);
        assertEquals("FallbackName", second.title);
        assertEquals(LocalDate.of(2026, 11, 18), second.date);
    }

    @Test
    public void fallsBackFromMirrorToOfficialRouteOnFailure() throws Exception {
        List<String> attempted = new ArrayList<>();
        String response = """
                [{"weekday":{"id":3},"items":[{"id":9,"type":2,"name":"Show"}]}]
                """;
        List<DiscoveryEntry> result = BangumiCalendarClient.fetchWeek(wednesday, (HttpUrl url, java.util.Map<String, String> headers) -> {
            attempted.add(url.toString());
            if (url.host().equals("api.kazumi.fyi")) throw new IOException("mirror down");
            return response;
        });
        assertEquals(2, attempted.size());
        assertEquals("https://api.kazumi.fyi/p1/calendar", attempted.get(0));
        assertEquals("https://next.bgm.tv/p1/calendar", attempted.get(1));
        assertEquals(1, result.size());
        assertEquals("Show", result.get(0).title);
    }
}
