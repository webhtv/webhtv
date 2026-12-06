package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.provider.BangumiMetadataProvider;
import com.fongmi.android.tv.metadata.provider.DoubanMetadataProvider;
import com.fongmi.android.tv.metadata.provider.TmdbMetadataProvider;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MetadataAccess {
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])(18[0-9]{2}|19[0-9]{2}|20[0-9]{2}|21[0-9]{2}|2200)(?![0-9])");
    private static final MetadataRepository REPOSITORY = new MetadataRepository(
            List.of(new TmdbMetadataProvider(), new DoubanMetadataProvider(), new BangumiMetadataProvider()),
            new MetadataPreferences(),
            source -> MetadataPreferences.isEnabled() && MetadataPreferences.isSourceEnabled(source),
            Clock.systemUTC(), MetadataPreferences::fieldRules, MetadataPreferences::policyRevision).withImdbRatings(MetadataImdbRating::resolve);

    private MetadataAccess() {}

    public static MetadataRepository repository() { return REPOSITORY; }

    public static Resource currentResource(String siteKey, String vodId) {
        Config config = VodConfig.get().getConfig();
        return new Resource(config == null ? "" : config.getInterfaceKey(), siteKey, vodId);
    }

    public static DetailMetadata fromVod(Vod vod) {
        if (vod == null) return DetailMetadata.EMPTY;
        return new DetailMetadata(vod.getName(), vod.getContent(), vod.getPic(), "", year(vod.getYear()),
                vod.getTypeName(), vod.getArea(), vod.getActor(), vod.getDirector(), null);
    }

    public static Query query(Vod vod) {
        return new Query(vod.getName(), year(vod.getYear()), mediaType(vod.getTypeName()), Locale.getDefault().toLanguageTag());
    }

    public static int year(String value) {
        Matcher match = YEAR.matcher(DetailMetadata.text(value));
        return match.find() ? Integer.parseInt(match.group()) : 0;
    }

    private static MediaType mediaType(String label) {
        String value = label.toLowerCase(Locale.ROOT);
        if (value.contains("电影") || value.contains("電影") || value.equals("movie")) return MediaType.MOVIE;
        if (value.contains("电视剧") || value.contains("電視劇") || value.contains("剧集") || value.contains("劇集")
                || value.contains("国产剧") || value.contains("欧美剧") || value.contains("日剧") || value.contains("韩剧")
                || value.contains("台剧") || value.contains("港剧") || value.equals("tv")) return MediaType.TV;
        return MediaType.UNKNOWN;
    }
}
