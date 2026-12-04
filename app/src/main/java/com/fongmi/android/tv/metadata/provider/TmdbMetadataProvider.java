package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbPerson;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.DetailMetadata.Availability;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataProvider;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.setting.TmdbSitePolicy;
import com.fongmi.android.tv.ui.helper.TmdbBundle;
import com.fongmi.android.tv.utils.TmdbImageSelector;
import com.fongmi.android.tv.utils.TmdbProxy;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TMDB search/detail adapter for display metadata only. */
public final class TmdbMetadataProvider implements MetadataProvider {

    private static final String DEFAULT_IMAGE_BASE = "https://images.tmdb.org/t/p/w342";
    private static final String DEFAULT_BACKDROP_BASE = "https://images.tmdb.org/t/p/w780";
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])(18[0-9]{2}|19[0-9]{2}|20[0-9]{2}|21[0-9]{2}|2200)(?![0-9])");

    private final TmdbService service;
    private final Supplier<TmdbConfig> configSupplier;
    private final SiteEnabledPolicy sitePolicy;

    public TmdbMetadataProvider() {
        this(new TmdbService(), TmdbConfig::effectiveCurrent, TmdbSitePolicy::isEnabled);
    }

    TmdbMetadataProvider(TmdbService service, Supplier<TmdbConfig> configSupplier, SiteEnabledPolicy sitePolicy) {
        this.service = service;
        this.configSupplier = configSupplier;
        this.sitePolicy = sitePolicy;
    }

    @Override
    public Source source() {
        return Source.TMDB;
    }

    @Override
    public Availability availability(Resource resource) {
        if (resource == null || text(resource.siteKey()).isEmpty() || text(resource.vodId()).isEmpty()) return Availability.DISABLED;
        TmdbConfig config = currentConfig();
        if (config == null || !config.isReady()) return Availability.NOT_CONFIGURED;
        return sitePolicy.isEnabled(config, resource.siteKey(), resource.vodId()) ? Availability.AVAILABLE : Availability.SITE_DISABLED;
    }

    @Override
    public List<Candidate> search(Resource resource, Query query) throws Exception {
        TmdbConfig config = currentConfig();
        if (!available(config, resource) || query == null || query.title().isEmpty()) return List.of();

        List<TmdbItem> items = service.search(query.title(), config);
        if (items == null || items.isEmpty()) return List.of();
        List<Candidate> candidates = new ArrayList<>();
        for (TmdbItem item : items) {
            if (item == null || item.getTmdbId() <= 0) continue;
            MediaType type = mediaType(item.getMediaType());
            if (type == MediaType.UNKNOWN || query.type() != MediaType.UNKNOWN && query.type() != type) continue;
            String title = text(item.getTitle());
            if (title.isEmpty()) continue;
            candidates.add(new Candidate(
                    new Identity(Source.TMDB, type, Integer.toString(item.getTmdbId())),
                    title,
                    year(item.getSubtitle()),
                    item.getPosterUrl()
            ));
        }
        return List.copyOf(candidates);
    }

    @Override
    public DetailMetadata detail(Resource resource, Identity identity, String language) throws Exception {
        TmdbConfig config = currentConfig();
        if (!available(config, resource) || identity == null || identity.source() != Source.TMDB
                || identity.type() == MediaType.UNKNOWN) return null;

        final int tmdbId;
        try {
            tmdbId = Integer.parseInt(identity.id());
        } catch (NumberFormatException e) {
            return null;
        }
        if (tmdbId <= 0) return null;

        String mediaType = identity.type() == MediaType.TV ? "tv" : "movie";
        TmdbItem item = new TmdbItem(tmdbId, mediaType, "", "", "", "", "");
        JsonObject payload = service.detail(item, config, false);
        if (payload == null || !matchesId(payload, tmdbId)) return null;
        TmdbItem mappedItem = withConfigImages(item, payload, config);
        return fromTmdb(mappedItem, payload, service.cast(payload, config), service.creators(payload, config));
    }

    /** Maps an already assembled TMDB bundle without performing network or storage operations. */
    public static DetailMetadata fromBundle(TmdbBundle bundle) {
        return bundle == null ? DetailMetadata.EMPTY : fromTmdb(bundle.item(), bundle.detail(), bundle.cast(), bundle.creators());
    }

    /** Maps supplied TMDB item/detail/credits to display-only metadata. */
    public static DetailMetadata fromTmdb(TmdbItem item, JsonObject detail, List<TmdbPerson> cast, List<TmdbPerson> creators) {
        String title = first(item == null ? "" : item.getTitle(), detailString(detail, "title", "name"));
        String overview = first(item == null ? "" : item.getOverview(), detailString(detail, "overview"));
        String poster = first(item == null ? "" : item.getPosterUrl(), detail == null ? "" : TmdbImageSelector.poster(detail, DEFAULT_IMAGE_BASE, ""));
        String backdrop = first(item == null ? "" : item.getBackdropUrl(), detail == null ? "" : image(detailString(detail, "backdrop_path"), DEFAULT_BACKDROP_BASE, ""));
        int year = year(item == null ? "" : item.getSubtitle());
        if (year == 0) year = year(detail == null ? "" : detailString(detail, "first_air_date", "release_date"));
        String genre = joinJsonNames(detailArray(detail, "genres"), "name");
        String region = item == null ? "" : text(item.getOriginCountry());
        if (region.isEmpty()) region = joinJsonNames(detailArray(detail, "production_countries"), "name");
        if (region.isEmpty()) region = joinPrimitives(detailArray(detail, "origin_country"));
        String actors = personNames(cast, 8);
        String directors = directorNames(creators);
        double itemRating = item == null ? 0 : item.getTmdbRating() > 0 ? item.getTmdbRating() : item.getRating();
        double detailRating = detailNumber(detail, "vote_average");
        double ratingValue = validRating(itemRating) ? itemRating : detailRating;
        Rating rating = validRating(ratingValue) ? new Rating(Source.TMDB, ratingValue, 10) : null;
        return new DetailMetadata(title, overview, poster, backdrop, year, genre, region, actors, directors, rating);
    }

    private boolean available(TmdbConfig config, Resource resource) {
        return config != null && config.isReady() && resource != null
                && !text(resource.siteKey()).isEmpty() && !text(resource.vodId()).isEmpty()
                && sitePolicy.isEnabled(config, resource.siteKey(), resource.vodId());
    }

    private TmdbConfig currentConfig() {
        return configSupplier == null ? null : configSupplier.get();
    }

    private static TmdbItem withConfigImages(TmdbItem item, JsonObject detail, TmdbConfig config) {
        String poster = image(detailString(detail, "poster_path"), config.getImageBase(), item.getPosterUrl());
        String backdrop = image(detailString(detail, "backdrop_path"), config.getBackdropBase(), item.getBackdropUrl());
        return new TmdbItem(item.getTmdbId(), item.getMediaType(), item.getTitle(), item.getSubtitle(), item.getOverview(),
                poster, backdrop, item.getCredit(), item.getRating(), item.getOriginalLanguage(), item.getOriginCountry(),
                item.getGenreIds(), item.getDepartment(), item.getTmdbRating(), item.getDoubanRating(), item.getRecommendationReason());
    }

    private static String image(String path, String base, String fallback) {
        if (text(path).isEmpty()) return text(fallback);
        if (path.startsWith("http://") || path.startsWith("https://")) return path;
        String prefix = text(base);
        if (prefix.isEmpty()) return text(fallback);
        return TmdbProxy.imageUrl(prefix, path);
    }

    private static String detailString(JsonObject object, String... keys) {
        if (object == null) return "";
        for (String key : keys) {
            JsonElement element = object.get(key);
            if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) continue;
            String value = element.getAsString().trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static JsonArray detailArray(JsonObject object, String key) {
        if (object == null) return new JsonArray();
        JsonElement element = object.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : new JsonArray();
    }

    private static String joinJsonNames(JsonArray array, String key) {
        Set<String> values = new LinkedHashSet<>();
        for (JsonElement element : array) {
            if (element != null && element.isJsonObject()) {
                String value = detailString(element.getAsJsonObject(), key);
                if (!value.isEmpty()) values.add(value);
            }
        }
        return String.join(" / ", values);
    }

    private static String joinPrimitives(JsonArray array) {
        Set<String> values = new LinkedHashSet<>();
        for (JsonElement element : array) {
            if (element != null && element.isJsonPrimitive()) {
                String value = element.getAsString().trim();
                if (!value.isEmpty()) values.add(value);
            }
        }
        return String.join(" / ", values);
    }

    private static String personNames(List<TmdbPerson> people, int limit) {
        Set<String> names = new LinkedHashSet<>();
        if (people != null) for (TmdbPerson person : people) {
            if (person == null) continue;
            String name = text(person.getName());
            if (!name.isEmpty()) names.add(name);
            if (names.size() >= limit) break;
        }
        return String.join(" / ", names);
    }

    private static String directorNames(List<TmdbPerson> people) {
        Set<String> names = new LinkedHashSet<>();
        if (people != null) for (TmdbPerson person : people) {
            if (person == null) continue;
            String role = text(person.getSubtitle()).toLowerCase(Locale.ROOT);
            if (!role.contains("导演") && !role.contains("director") && !text(person.getKnownForDepartment()).equalsIgnoreCase("directing")) continue;
            String name = text(person.getName());
            if (!name.isEmpty()) names.add(name);
        }
        return String.join(" / ", names);
    }

    private static MediaType mediaType(String value) {
        if ("movie".equalsIgnoreCase(value)) return MediaType.MOVIE;
        if ("tv".equalsIgnoreCase(value)) return MediaType.TV;
        return MediaType.UNKNOWN;
    }

    private static int year(String value) {
        Matcher matcher = YEAR.matcher(text(value));
        return matcher.find() ? Integer.parseInt(matcher.group()) : 0;
    }

    private static boolean matchesId(JsonObject payload, int expectedId) {
        JsonElement element = payload.get("id");
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return false;
        try {
            return element.getAsBigDecimal().intValueExact() == expectedId;
        } catch (NumberFormatException | ArithmeticException e) {
            return false;
        }
    }

    private static double detailNumber(JsonObject object, String key) {
        if (object == null) return 0;
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) return 0;
        try {
            return element.getAsDouble();
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static boolean validRating(double value) {
        return Double.isFinite(value) && value > 0 && value <= 10;
    }

    private static String first(String value, String fallback) {
        return text(value).isEmpty() ? text(fallback) : text(value);
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
    }

    @FunctionalInterface
    interface SiteEnabledPolicy {
        boolean isEnabled(TmdbConfig config, String siteKey, String vodId);
    }
}
