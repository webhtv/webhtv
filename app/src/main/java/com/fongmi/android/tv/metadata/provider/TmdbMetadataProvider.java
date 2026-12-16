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
import com.fongmi.android.tv.metadata.MetadataPeople;
import com.fongmi.android.tv.metadata.MetadataPeople.*;
import java.util.concurrent.CancellationException;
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
    private final java.util.Map<PhotoKey, List<String>> photoSnapshots = new java.util.LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<PhotoKey, List<String>> eldest) {
            return size() > 64;
        }
    };

    private record PhotoKey(Identity identity, String configKey, String apiBase, String imageBase, String credentials) {}

    private static PhotoKey photoKey(Resource resource, Identity identity, TmdbConfig config) {
        return new PhotoKey(identity, resource.configKey(), config.getApiBase(), config.getBackdropBase(),
                text(config.getApiKey()) + "|" + text(config.getAccessToken()));
    }

    @Override public List<String> photos(Resource resource, Identity identity, String language) {
        TmdbConfig config = currentConfig();
        if (!available(config, resource) || identity == null || identity.source() != Source.TMDB
                || identity.type() == MediaType.UNKNOWN) return List.of();
        synchronized (photoSnapshots) {
            return photoSnapshots.getOrDefault(photoKey(resource, identity, config), List.of());
        }
    }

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
                    item.getPosterUrl(),
                    item.getSubtitle(),
                    item.getOverview(),
                    validRating(item.getTmdbRating()) ? new Rating(Source.TMDB, item.getTmdbRating(), 10) : null
            ));
        }
        return List.copyOf(candidates);
    }

    @Override
    public List<Candidate> searchPeople(Resource resource, Query query) throws Exception {
        if (query == null || text(query.title()).isEmpty()) throw new IllegalArgumentException("Missing TMDB query");
        return requestPeople(resource, config -> {
            JsonObject object = peopleObject(service.peopleSearch(query.title(), config));
            List<Candidate> candidates = new ArrayList<>();
            Set<Identity> seen = new LinkedHashSet<>();
            for (JsonElement element : peopleArray(object, "results")) {
                JsonObject row = peopleObject(element);
                String type = requiredPeopleText(row, "media_type");
                if ("person".equals(type)) continue;
                MediaType mediaType = peopleMediaType(type);
                Identity ref = new Identity(Source.TMDB, mediaType, peopleId(row));
                String title = requiredPeopleText(row, mediaType == MediaType.TV ? "name" : "title");
                if (seen.add(ref)) candidates.add(new Candidate(ref, title,
                        year(detailString(row, mediaType == MediaType.TV ? "first_air_date" : "release_date")),
                        peopleImage(detailString(row, "poster_path"), config.getImageBase())));
            }
            return List.copyOf(candidates);
        });
    }

    @Override
    public List<Credit> people(Resource resource, Identity subject, String language) throws Exception {
        if (subject == null || subject.source() != Source.TMDB || subject.type() == MediaType.UNKNOWN)
            throw new IllegalArgumentException("Invalid TMDB subject");
        String type = subject.type() == MediaType.TV ? "tv" : "movie";
        return requestPeople(resource, config -> {
            JsonObject object = peopleResponse(service.peopleCredits(subject.id(), type, config, language), subject.id());
            List<Credit> result = new ArrayList<>();
            for (String section : new String[]{"cast", "crew"}) for (JsonElement element : peopleArray(object, section)) {
                JsonObject row = peopleObject(element);
                Ref ref = new Ref(Source.TMDB, peopleId(row), EntityKind.PERSON);
                result.add(new Credit(ref, requiredPeopleText(row, "name"), peopleRole(row, "cast".equals(section)),
                        peopleImage(detailString(row, "profile_path"), config.getImageBase()),
                        "cast".equals(section) ? CreditKind.CAST : CreditKind.CREW));
            }
            return List.copyOf(result);
        });
    }

    @Override
    public Person person(Resource resource, Ref ref, String language) throws Exception {
        requirePersonRef(ref);
        return requestPeople(resource, config -> {
            JsonObject object = peopleResponse(service.peoplePerson(ref.id(), config, language), ref.id());
            List<Attribute> attributes = new ArrayList<>();
            addPeopleAttribute(attributes, object, "birthday", "出生日期");
            addPeopleAttribute(attributes, object, "deathday", "逝世日期");
            addPeopleAttribute(attributes, object, "place_of_birth", "出生地");
            addPeopleAttribute(attributes, object, "known_for_department", "部门");
            if (object.has("also_known_as")) {
                JsonElement aliases = object.get("also_known_as");
                if (!aliases.isJsonArray()) throw new IllegalStateException("Invalid TMDB person aliases");
                Set<String> names = new LinkedHashSet<>();
                for (JsonElement alias : aliases.getAsJsonArray()) {
                    if (!alias.isJsonPrimitive() || !alias.getAsJsonPrimitive().isString()) throw new IllegalStateException("Invalid TMDB person alias");
                    String name = MetadataPeople.plainText(alias.getAsString());
                    if (!name.isEmpty()) names.add(name);
                }
                if (!names.isEmpty()) attributes.add(new Attribute("别名", String.join(" / ", names)));
            }
            return new Person(new Ref(Source.TMDB, ref.id(), EntityKind.PERSON), requiredPeopleText(object, "name"),
                    detailString(object, "biography"), attributes, peopleImage(detailString(object, "profile_path"), config.getImageBase()));
        });
    }

    @Override
    public Photos personPhotos(Resource resource, Ref ref, String language) throws Exception {
        requirePersonRef(ref);
        return requestPeople(resource, config -> {
            JsonObject object = peopleResponse(service.peoplePersonPhotos(ref.id(), config, language), ref.id());
            List<String> images = new ArrayList<>();
            for (JsonElement element : peopleArray(object, "profiles")) {
                String image = peopleImage(detailString(peopleObject(element), "file_path"), config.getBackdropBase());
                if (!image.isEmpty()) images.add(image);
            }
            return new Photos(images, true);
        });
    }

    @Override
    public Works personWorks(Resource resource, Ref ref, String language) throws Exception {
        requirePersonRef(ref);
        return requestPeople(resource, config -> {
            JsonObject credits = peopleResponse(service.peoplePersonWorks(ref.id(), config, language), ref.id());
            Set<Work> works = new LinkedHashSet<>();
            for (String section : new String[]{"cast", "crew"}) for (JsonElement element : peopleArray(credits, section)) {
                JsonObject row = peopleObject(element);
                String type = requiredPeopleText(row, "media_type");
                boolean tv = peopleMediaType(type) == MediaType.TV;
                works.add(new Work(Source.TMDB, peopleId(row), type, requiredPeopleText(row, tv ? "name" : "title"),
                        detailString(row, tv ? "original_name" : "original_title"),
                        year(detailString(row, tv ? "first_air_date" : "release_date")),
                        peopleImage(detailString(row, "poster_path"), config.getImageBase()), peopleRole(row, "cast".equals(section))));
            }
            return new Works(List.copyOf(works), true);
        });
    }

    private <T> T requestPeople(Resource resource, PeopleRequest<T> request) throws Exception {
        TmdbConfig config = currentConfig();
        if (Thread.currentThread().isInterrupted() || !available(config, resource)) return null;
        String scope = peopleScope(config);
        try {
            T result = request.load(config);
            TmdbConfig current = currentConfig();
            return Thread.currentThread().isInterrupted() || !available(current, resource) || !scope.equals(peopleScope(current)) ? null : result;
        } catch (CancellationException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) return null;
            throw e;
        }
    }

    private static String peopleScope(TmdbConfig config) {
        return String.join("|", config.getApiBase(), config.getApiKey(), config.getAccessToken(), config.getCredentialOrigin(),
                config.getCredentialSubscriptionKey(), String.valueOf(config.getCredentialScopeEpoch()), config.getImageBase(), config.getBackdropBase());
    }

    private interface PeopleRequest<T> { T load(TmdbConfig config) throws Exception; }

    private static void requirePersonRef(Ref ref) {
        if (ref == null || ref.source() != Source.TMDB || (ref.kind() != EntityKind.PERSON && ref.kind() != EntityKind.UNKNOWN))
            throw new IllegalArgumentException("Invalid TMDB person reference");
    }

    private static JsonObject peopleObject(JsonElement value) {
        if (value == null || !value.isJsonObject()) throw new IllegalStateException("Invalid TMDB people object");
        JsonObject object = value.getAsJsonObject();
        for (String key : new String[]{"success", "status_code", "status_message", "error", "errors", "challenge"})
            if (object.has(key)) throw new IllegalStateException("Rejected TMDB people payload");
        return object;
    }

    private static JsonObject peopleResponse(JsonObject object, String id) {
        object = peopleObject(object);
        if (!id.equals(peopleId(object))) throw new IllegalStateException("Mismatched TMDB people identity");
        return object;
    }

    private static String peopleId(JsonObject object) {
        String id = detailString(object, "id");
        if (!id.matches("[1-9][0-9]{0,17}")) throw new IllegalStateException("Invalid TMDB people ID");
        return id;
    }

    private static JsonArray peopleArray(JsonObject object, String key) {
        JsonElement array = object.get(key);
        if (array == null || !array.isJsonArray()) throw new IllegalStateException("Invalid TMDB people array: " + key);
        return array.getAsJsonArray();
    }

    private static String requiredPeopleText(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || MetadataPeople.plainText(value.getAsString()).isEmpty()) throw new IllegalStateException("Missing TMDB people " + key);
        return MetadataPeople.plainText(value.getAsString());
    }

    private static MediaType peopleMediaType(String type) {
        if ("movie".equals(type)) return MediaType.MOVIE;
        if ("tv".equals(type)) return MediaType.TV;
        throw new IllegalStateException("Invalid TMDB work type");
    }

    private static String peopleRole(JsonObject row, boolean cast) {
        String key = cast ? "character" : "job";
        String aggregate = cast ? "roles" : "jobs";
        Set<String> roles = new LinkedHashSet<>();
        String role = MetadataPeople.plainText(detailString(row, key));
        if (!role.isEmpty()) roles.add(role);
        if (row.has(aggregate)) for (JsonElement item : peopleArray(row, aggregate)) {
            role = MetadataPeople.plainText(detailString(peopleObject(item), key));
            if (!role.isEmpty()) roles.add(role);
        }
        return String.join(" / ", roles);
    }

    private static String peopleImage(String path, String base) {
        if (!validPhotoPath(path) || (path.startsWith("/") && !path.matches("/[A-Za-z0-9_./-]+"))) return "";
        String result = image(path, base, "");
        return validPhotoPath(result) ? result : "";
    }

    private static void addPeopleAttribute(List<Attribute> attributes, JsonObject object, String key, String label) {
        String value = MetadataPeople.plainText(detailString(object, key));
        if (!value.isEmpty()) attributes.add(new Attribute(label, value));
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
        DetailMetadata result = fromTmdb(mappedItem, payload, service.cast(payload, config), service.creators(payload, config), config.getBackdropBase());
        synchronized (photoSnapshots) {
            PhotoKey key = photoKey(resource, identity, config);
            if (result.photos().isEmpty()) photoSnapshots.remove(key);
            else photoSnapshots.put(key, result.photos());
        }
        return result;
    }

    /** Maps an already assembled TMDB bundle without performing network or storage operations. */
    public static DetailMetadata fromBundle(TmdbBundle bundle) {
        if (bundle == null) return DetailMetadata.EMPTY;
        DetailMetadata mapped = fromTmdb(bundle.item(), bundle.detail(), bundle.cast(), bundle.creators());
        if (bundle.photos() == null || bundle.photos().isEmpty()) return mapped;
        List<String> supplied = bundle.photos().stream().filter(url -> url != null && !url.startsWith("/") && validPhotoPath(url))
                .map(TmdbImageSelector::photoTier).toList();
        return new DetailMetadata(mapped.title(), mapped.overview(), mapped.poster(), mapped.backdrop(), mapped.year(),
                mapped.genre(), mapped.region(), mapped.actors(), mapped.directors(), mapped.rating(), mapped.ratings(), supplied);
    }

    /** Maps supplied TMDB item/detail/credits to display-only metadata. */
    public static DetailMetadata fromTmdb(TmdbItem item, JsonObject detail, List<TmdbPerson> cast, List<TmdbPerson> creators) {
        return fromTmdb(item, detail, cast, creators, DEFAULT_BACKDROP_BASE);
    }

    private static DetailMetadata fromTmdb(TmdbItem item, JsonObject detail, List<TmdbPerson> cast, List<TmdbPerson> creators, String backdropBase) {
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
        JsonObject photoDetail = validPhotoDetail(detail);
        List<String> absolutePhotos = new ArrayList<>();
        JsonArray relativePhotos = new JsonArray();
        for (JsonElement element : photoDetail.getAsJsonObject("images").getAsJsonArray("backdrops")) {
            String path = detailString(element.getAsJsonObject(), "file_path");
            if (path.startsWith("/")) relativePhotos.add(element);
            else absolutePhotos.add(path);
        }
        photoDetail.getAsJsonObject("images").add("backdrops", relativePhotos);
        String rootPhoto = detailString(photoDetail, "backdrop_path");
        if (!rootPhoto.isEmpty() && !rootPhoto.startsWith("/")) {
            absolutePhotos.add(rootPhoto);
            photoDetail.remove("backdrop_path");
        }
        List<String> photos = new ArrayList<>(TmdbImageSelector.backdrops(photoDetail, backdropBase, 24));
        photos.addAll(absolutePhotos);
        photos = photos.stream().map(TmdbImageSelector::photoTier).toList();
        return new DetailMetadata(title, overview, poster, backdrop, year, genre, region, actors, directors, rating, rating == null ? List.of() : List.of(rating), photos);
    }

    private static JsonObject validPhotoDetail(JsonObject detail) {
        JsonObject result = new JsonObject();
        if (detail == null) detail = new JsonObject();
        String rootPath = detailString(detail, "backdrop_path");
        if (validPhotoPath(rootPath)) result.addProperty("backdrop_path", rootPath);
        JsonObject images = new JsonObject();
        JsonArray backdrops = new JsonArray();
        JsonElement supplied = detail.get("images");
        if (supplied != null && supplied.isJsonObject()) {
            for (JsonElement item : detailArray(supplied.getAsJsonObject(), "backdrops")) {
                if (item.isJsonObject() && validPhotoPath(detailString(item.getAsJsonObject(), "file_path"))) backdrops.add(item);
            }
        }
        images.add("backdrops", backdrops);
        result.add("images", images);
        return result;
    }

    private static boolean validPhotoPath(String path) {
        if (path.isEmpty()) return false;
        try {
            java.net.URI uri = java.net.URI.create(path);
            boolean relative = path.startsWith("/") && !path.startsWith("//") && !path.contains("..");
            boolean absolute = ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null;
            return (relative || absolute) && text(uri.getPath()).toLowerCase(Locale.ROOT).matches(".*\\.(jpg|jpeg|png|webp|gif|avif)$");
        } catch (IllegalArgumentException ignored) { return false; }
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
