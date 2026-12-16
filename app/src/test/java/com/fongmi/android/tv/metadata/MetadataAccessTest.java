package com.fongmi.android.tv.metadata;

import android.app.Application;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.List;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = 28, application = Application.class)
public class MetadataAccessTest {
    @Test public void unambiguousLocalSeriesLabelsProduceTvQueries() {
        for (String label : List.of("电视剧", "電視劇", "剧集", "劇集", "国产剧", "欧美剧", "日剧", "韩剧", "日韩剧", "台剧", "港剧", "TV"))
            assertEquals(label, MediaType.TV, queryType(label));
    }

    @Test public void moviesAndAmbiguousCategoriesKeepTheirTypes() {
        for (String label : List.of("电影", "電影", "动作电影", "Movie"))
            assertEquals(label, MediaType.MOVIE, queryType(label));
        for (String label : List.of("", "动漫", "動畫", "综艺", "纪录片", "unknown"))
            assertEquals(label, MediaType.UNKNOWN, queryType(label));
    }

    private static MediaType queryType(String label) {
        Vod vod = new Vod();
        vod.setName("两京十五日");
        vod.setYear("2026");
        vod.setTypeName(label);
        var query = MetadataAccess.query(vod);
        assertEquals("两京十五日", query.title());
        assertEquals(2026, query.year());
        return query.type();
    }
}
