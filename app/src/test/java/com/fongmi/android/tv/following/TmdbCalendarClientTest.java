package com.fongmi.android.tv.following;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.DiscoveryEntry;
import com.fongmi.android.tv.following.FollowingCalendarPolicy.Provider;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TmdbCalendarClientTest {
    private static final LocalDate MONDAY = LocalDate.of(2026, 11, 16);
    private static TmdbConfig config() {
        return TmdbConfig.objectFrom("{\"apiKey\":\"test-key\",\"language\":\"zh-CN\",\"languageConfigured\":true}");
    }

    private static JsonObject dayBody(String title, int id) {
        return JsonParser.parseString("{\"results\":[{\"id\":" + id + ",\"name\":\"" + title
                + "\",\"original_name\":\"Original\",\"overview\":\"Overview text\",\"first_air_date\":\"2020-01-01\",\"poster_path\":\"/poster.jpg\",\"vote_average\":8.2,\"adult\":false}]}").getAsJsonObject();
    }

    @Test public void loadsEachDayInTheWeekAndAssociatesTheRequestedAiringDate() throws Exception {
        List<LocalDate> requested = new ArrayList<>();
        List<DiscoveryEntry> entries = TmdbCalendarClient.fetchWeek(MONDAY, config(), (date, cfg) -> {
            requested.add(date);
            return dayBody("Show" + date.getDayOfMonth(), 100 + date.getDayOfMonth());
        });
        assertEquals(7, requested.size());
        assertEquals(MONDAY, requested.get(0));
        assertEquals(MONDAY.plusDays(6), requested.get(6));
        assertEquals(7, entries.size());
        assertEquals(LocalDate.of(2026, 11, 16), entries.get(0).date);
        assertEquals("tmdb:tv:116", entries.get(0).identityKey);
        assertEquals(Provider.TMDB, entries.get(0).provider);
        assertTrue(entries.get(0).poster.contains("poster.jpg"));
        assertEquals("Original", entries.get(0).originalTitle);
        assertEquals("Overview text", entries.get(0).overview);
        assertEquals("2020", entries.get(0).year);
    }

    @Test public void skipsAdultAndInvalidRowsAndLimitsResultsPerDay() {
        StringBuilder json = new StringBuilder("{\"results\":[");
        json.append("{\"id\":1,\"name\":\"Adult\",\"adult\":true},");
        json.append("{\"id\":-2,\"name\":\"Invalid\"},");
        for (int i = 0; i < 25; i++) {
            if (i > 0) json.append(',');
            json.append("{\"id\":").append(1000 + i).append(",\"name\":\"Show").append(i).append("\"}");
        }
        json.append("]}");
        List<DiscoveryEntry> entries = TmdbCalendarClient.parseDay(JsonParser.parseString(json.toString()).getAsJsonObject(), MONDAY, "https://image.tmdb.org/t/p/w342");
        assertEquals(20, entries.size());
        assertEquals("Show0", entries.get(0).title);
    }
}
