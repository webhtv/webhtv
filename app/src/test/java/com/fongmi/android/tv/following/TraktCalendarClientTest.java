package com.fongmi.android.tv.following;

import com.fongmi.android.tv.following.FollowingCalendarPolicy.DiscoveryEntry;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.Provider;

import org.junit.Test;

import java.time.LocalDate;
import java.util.List;

import okhttp3.Request;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class TraktCalendarClientTest {

    @Test
    public void buildsUtcWindowRequestWithClientIdHeaders() {
        Request req = TraktCalendarClient.buildWeekRequest(LocalDate.of(2026, 11, 18), " my-client ");
        assertEquals("https", req.url().scheme());
        assertEquals("api.trakt.tv", req.url().host());
        assertEquals("/calendars/all/shows/2026-11-15/8", req.url().encodedPath());
        assertEquals("full", req.url().queryParameter("extended"));
        assertEquals("my-client", req.header("trakt-api-key"));
        assertEquals("2", req.header("trakt-api-version"));
    }

    @Test
    public void convertsUtcTimestampsToShanghaiDateAndFiltersWindow() {
        String body = """
                [
                  {"first_aired":"2026-11-15T16:00:00Z","episode":{"season":2,"number":5,"title":"Ep5"},"show":{"title":"ShowA","year":2024,"overview":"Show overview","ids":{"tmdb":42,"trakt":99},"images":{"poster":["media.trakt.tv/a.jpg"]}}},
                  {"first_aired":"2026-11-15T15:59:59Z","episode":{"season":2,"number":4,"title":"TooEarly"},"show":{"title":"ShowA","ids":{"tmdb":42,"trakt":99}}},
                  {"first_aired":"2026-11-17T08:00:00+08:00","episode":{"season":1,"number":1,"title":"Ep1"},"show":{"title":"ShowB","ids":{"trakt":200}}}
                ]
                """;
        List<DiscoveryEntry> entries = TraktCalendarClient.parseWindow(body,
                LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 22));
        assertEquals(2, entries.size());
        DiscoveryEntry first = entries.get(0);
        assertEquals("tmdb:tv:42", first.identityKey);
        assertEquals(LocalDate.of(2026, 11, 16), first.date);
        assertEquals(2, first.seasonNumber);
        assertEquals(5, first.episodeNumber);
        assertEquals("https://media.trakt.tv/a.jpg", first.poster);
        assertEquals(Provider.TRAKT, first.provider);
        assertFalse(first.weekly);
        assertEquals("Show overview", first.overview);
        assertEquals("2024", first.year);

        DiscoveryEntry second = entries.get(1);
        assertEquals("trakt:show:200", second.identityKey);
        assertEquals(LocalDate.of(2026, 11, 17), second.date);
    }
}
