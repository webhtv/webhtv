package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Availability;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.MetadataFieldRules.*;
import java.util.ArrayList;
import java.util.function.Supplier;

import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public final class MetadataRepository {
    private static final long SEARCH_TTL = Duration.ofHours(1).toMillis();
    private static final long DETAIL_TTL = Duration.ofDays(1).toMillis();
    private static final int CACHE_CAP = 128;
    private static final int MAX_RESULTS = 30;
    private static final Pattern SPACING = Pattern.compile("[\\p{Z}\\s]+");
    private final Supplier<MetadataFieldRules> fieldRules;

    public interface Bindings {
        Identity get(Resource resource);
        void put(Resource resource, Identity identity);
        void clear(Resource resource);
    }

    private final Map<Source, MetadataProvider> providers = new EnumMap<>(Source.class);
    private final Bindings bindings;
    private final Predicate<Source> enabled;
    private final Clock clock;
    private final Map<SearchKey, Cached<List<Candidate>>> searches = new LinkedHashMap<>(16, .75f, true);
    private final Map<DetailKey, Cached<DetailMetadata>> details = new LinkedHashMap<>(16, .75f, true);
    private final Map<DetailKey, Cached<List<String>>> photoCache = new LinkedHashMap<>(16, .75f, true);
    private final Map<PinnedKey, Cached<DetailMetadata>> selectedSnapshots = new LinkedHashMap<>(16, .75f, true);

    public MetadataRepository(List<MetadataProvider> providers, Bindings bindings, Predicate<Source> enabled, Clock clock) {
        this(providers, bindings, enabled, clock, MetadataFieldRules::defaults);
    }

    public MetadataRepository(List<MetadataProvider> providers, Bindings bindings, Predicate<Source> enabled,
                              Clock clock, Supplier<MetadataFieldRules> rules) {
        for (MetadataProvider provider : providers) this.providers.put(provider.source(), provider);
        this.bindings = bindings;
        this.enabled = enabled;
        this.clock = clock;
        this.fieldRules = rules;
    }

    public Availability availability(Resource resource, Source source) {
        MetadataProvider provider = providers.get(source);
        if (!valid(resource) || provider == null || !enabled.test(source)) return Availability.DISABLED;
        return provider.availability(resource);
    }

    public List<Candidate> search(Resource resource, Source source, Query query) throws Exception {
        if (query.title().isEmpty() || stopped() || availability(resource, source) != Availability.AVAILABLE) return List.of();
        SearchKey key = new SearchKey(source, query);
        boolean cacheable = source != Source.TMDB;
        List<Candidate> cached = cacheable ? getFresh(searches, key, SEARCH_TTL) : null;
        if (cached != null) return cached;
        List<Candidate> loaded = providers.get(source).search(resource, query);
        if (stopped() || availability(resource, source) != Availability.AVAILABLE || loaded == null) return List.of();
        Map<Identity, Candidate> distinct = new LinkedHashMap<>();
        for (Candidate candidate : loaded) {
            if (candidate == null || candidate.identity().source() != source || candidate.title().isEmpty()) continue;
            distinct.putIfAbsent(candidate.identity(), candidate);
            if (distinct.size() >= MAX_RESULTS) break;
        }
        List<Candidate> result = List.copyOf(distinct.values());
        if (cacheable && !result.isEmpty()) remember(searches, key, result);
        return result;
    }

    public Identity pinned(Resource resource) {
        return valid(resource) ? bindings.get(resource) : null;
    }

    public boolean pin(Resource resource, Identity identity) {
        if (identity == null || availability(resource, identity.source()) != Availability.AVAILABLE) return false;
        bindings.put(resource, identity);
        return true;
    }

    public void clear(Resource resource) {
        if (valid(resource)) bindings.clear(resource);
    }

    public DetailMetadata resolve(Resource resource, Query query, DetailMetadata raw, DetailMetadata tmdb) {
        MetadataFieldRules rules = fieldRules.get();
        if (rules == null) rules = MetadataFieldRules.defaults();
        final DetailMetadata baseline = raw == null ? DetailMetadata.EMPTY : raw;
        Identity pin = pinned(resource);
        if (pin != null) {
            synchronized (this) { selectedSnapshots.remove(new PinnedKey(resource, pin)); }
        }
        Map<Origin, DetailMetadata> loaded = new EnumMap<>(Origin.class);
        loaded.put(Origin.SOURCE, baseline);
        java.util.function.Function<Origin, DetailMetadata> snapshot = origin -> {
            if (loaded.containsKey(origin)) return loaded.get(origin);
            Source source = Source.valueOf(origin.name());
            DetailMetadata value = null;
            if (pin != null && pin.source() == source) {
                value = load(resource, pin, query.language());
                if (value != null && !stopped()) remember(selectedSnapshots, new PinnedKey(resource, pin), value);
            } else if (source != Source.TMDB && !stopped()) {
                Identity match = autoMatch(resource, source, query);
                if (match != null) value = load(resource, match, query.language());
            }
            if (source == Source.TMDB && (pin == null || pin.source() != Source.TMDB)) value = tmdb;
            loaded.put(origin, value);
            return value;
        };
        Map<Field, String> values = new EnumMap<>(Field.class);
        for (Field field : Field.values()) {
            if (field == Field.RATING || field == Field.PHOTOS) continue;
            String value = "";
            for (Origin origin : effectiveOrder(rules.rule(field), pin)) {
                if (stopped()) break;
                value = fieldValue(snapshot.apply(origin), field);
                if (!value.isEmpty()) break;
            }
            values.put(field, value.isEmpty() ? fieldValue(baseline, field) : value);
        }
        Map<Source, Rating> ratings = new LinkedHashMap<>();
        Rule ratingRule = rules.rule(Field.RATING);
        for (Origin origin : effectiveOrder(ratingRule, pin)) {
            if (stopped()) break;
            DetailMetadata value = snapshot.apply(origin);
            if (value == null) continue;
            for (Rating rating : value.ratings()) if (rating.source().name().equals(origin.name()))
                ratings.putIfAbsent(rating.source(), rating);
            if (ratingRule.mode() == Mode.PRIORITY && !ratings.isEmpty()) break;
        }
        String year = values.get(Field.YEAR);
        return new DetailMetadata(values.get(Field.TITLE), values.get(Field.OVERVIEW), values.get(Field.POSTER),
                values.get(Field.BACKDROP), year.isEmpty() ? 0 : Integer.parseInt(year), values.get(Field.GENRE),
                values.get(Field.REGION), values.get(Field.ACTORS), values.get(Field.DIRECTORS), null,
                List.copyOf(ratings.values()));
    }

    private static List<Origin> effectiveOrder(Rule rule, Identity pin) {
        if (pin == null || rule.order().isEmpty()) return rule.order();
        Origin first = Origin.valueOf(pin.source().name());
        List<Origin> order = new ArrayList<>();
        order.add(first);
        for (Origin origin : rule.order()) if (origin != first) order.add(origin);
        return order;
    }

    private static String fieldValue(DetailMetadata value, Field field) {
        if (value == null) return "";
        return switch (field) {
            case TITLE -> value.title();
            case OVERVIEW -> value.overview();
            case POSTER -> value.poster();
            case BACKDROP -> value.backdrop();
            case YEAR -> value.year() == 0 ? "" : String.valueOf(value.year());
            case GENRE -> value.genre();
            case REGION -> value.region();
            case ACTORS -> value.actors();
            case DIRECTORS -> value.directors();
            case RATING, PHOTOS -> "";
        };
    }

    public List<String> resolvePhotos(Resource resource, Query query, DetailMetadata tmdb) {
        if (stopped() || resource == null || !resource.valid() || query == null) return List.of();
        MetadataFieldRules rules = fieldRules.get();
        if (rules == null) rules = MetadataFieldRules.defaults();
        Rule rule = rules.rule(Field.PHOTOS);
        if (rule.order().isEmpty()) return List.of();
        Identity pin = pinned(resource);
        Query photoQuery = query;
        if (pin != null) {
            DetailMetadata selected = getFresh(selectedSnapshots, new PinnedKey(resource, pin), DETAIL_TTL);
            photoQuery = selected != null && !selected.title().isEmpty() && selected.year() > 0
                    ? new Query(selected.title(), selected.year(), pin.type(), query.language()) : null;
        }
        java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
        for (Origin origin : effectiveOrder(rule, pin)) {
            if (stopped()) break;
            if (origin == Origin.SOURCE || origin == Origin.BANGUMI) continue;
            List<String> part = List.of();
            if (origin == Origin.TMDB) {
                if (!enabled.test(Source.TMDB)) continue;
                if (pin != null && pin.source() == Source.TMDB) part = loadPhotos(resource, pin, query.language());
                else if (pin == null && tmdb != null) part = tmdb.photos();
            } else {
                Source source = Source.valueOf(origin.name());
                Identity id = pin != null && pin.source() == source ? pin
                        : photoQuery == null ? null : autoMatch(resource, source, photoQuery);
                if (id != null) part = loadPhotos(resource, id, query.language());
            }
            for (String url : part) {
                merged.add(url);
                if (merged.size() >= 24) return List.copyOf(merged);
            }
            if (rule.mode() == Mode.PRIORITY && !merged.isEmpty()) break;
        }
        return List.copyOf(merged);
    }

    private List<String> loadPhotos(Resource resource, Identity identity, String language) {
        Source source = identity.source();
        if (stopped() || availability(resource, source) != Availability.AVAILABLE) return List.of();
        DetailKey key = new DetailKey(identity, DetailMetadata.text(language));
        boolean cacheable = source != Source.TMDB;
        List<String> cached = cacheable ? getFresh(photoCache, key, DETAIL_TTL) : null;
        if (cached != null) return cached;
        MetadataProvider provider = providers.get(source);
        if (provider == null) return List.of();
        try {
            List<String> loaded = DetailMetadata.normalizePhotos(provider.photos(resource, identity, language));
            if (stopped() || availability(resource, source) != Availability.AVAILABLE) return List.of();
            if (cacheable && !loaded.isEmpty()) remember(photoCache, key, loaded);
            return loaded;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private Identity autoMatch(Resource resource, Source source, Query query) {
        if (query.year() == 0) return null;
        String title = normalizedTitle(query.title());
        if (title.isEmpty()) return null;
        try {
            Identity match = null;
            for (Candidate candidate : search(resource, source, query)) {
                Identity identity = candidate.identity();
                if (candidate.year() != query.year() || !normalizedTitle(candidate.title()).equals(title)) continue;
                if (query.type() != MediaType.UNKNOWN && identity.type() != query.type()) continue;
                if (match != null) return null;
                match = identity;
            }
            return match;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private DetailMetadata load(Resource resource, Identity identity, String language) {
        Source source = identity.source();
        if (stopped() || availability(resource, source) != Availability.AVAILABLE) return null;
        DetailKey key = new DetailKey(identity, language);
        boolean cacheable = source != Source.TMDB;
        DetailMetadata cached = cacheable ? getFresh(details, key, DETAIL_TTL) : null;
        if (cached != null) return cached;
        try {
            DetailMetadata value = providers.get(source).detail(resource, identity, language);
            if (stopped() || availability(resource, source) != Availability.AVAILABLE || DetailMetadata.EMPTY.equals(value)) return null;
            if (cacheable && value != null) remember(details, key, value);
            return value;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    public synchronized void clearCache() {
        searches.clear();
        details.clear();
        photoCache.clear();
        selectedSnapshots.clear();
    }

    private synchronized <K, V> V getFresh(Map<K, Cached<V>> cache, K key, long ttl) {
        Cached<V> entry = cache.get(key);
        if (entry == null) return null;
        if (clock.millis() - entry.time() < ttl) return entry.value();
        cache.remove(key);
        return null;
    }

    private synchronized <K, V> void remember(Map<K, Cached<V>> cache, K key, V value) {
        cache.put(key, new Cached<>(value, clock.millis()));
        if (cache.size() > CACHE_CAP) cache.remove(cache.keySet().iterator().next());
    }

    private static boolean valid(Resource resource) { return resource != null && resource.valid(); }
    private static boolean stopped() { return Thread.currentThread().isInterrupted(); }

    private static String normalizedTitle(String title) {
        return SPACING.matcher(Normalizer.normalize(title, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)).replaceAll("");
    }

    private record SearchKey(Source source, Query query) {}
    private record DetailKey(Identity identity, String language) {}
    private record PinnedKey(Resource resource, Identity identity) {}
    private record Cached<V>(V value, long time) {}
}
