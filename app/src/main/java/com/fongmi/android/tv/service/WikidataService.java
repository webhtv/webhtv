package com.fongmi.android.tv.service;

import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.MetadataPeople;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public final class WikidataService {
    private static final String LICENSE = "https://creativecommons.org/licenses/by-sa/4.0/";
    private static final int MAX_BODY = 2 * 1024 * 1024;
    private static final long NEGATIVE_TTL = 5 * 60_000L;
    private static final long POSITIVE_TTL = 24 * 60 * 60_000L;
    private static final Set<String> MOVIES = Set.of("Q11424", "Q24869", "Q202866", "Q24862", "Q506240");
    private static final Set<String> TELEVISION = Set.of("Q5398426", "Q15416", "Q1259759", "Q581714");
    private static final WikidataService INSTANCE = new WikidataService(new OkHttpClient(), System::currentTimeMillis);

    public record Entity(String qid, String imdbId, String description, String descriptionLanguage, Article article) {}
    public record Article(String text, String title, String language, String url, String licenseUrl, boolean modified) {}

    private record Cached(Entity entity, long expires) {}
    private final OkHttpClient client;
    private final LongSupplier clock;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Cached> cache = new LinkedHashMap<>(32, 0.75f, true);
    private volatile long retryAfter;
    private boolean articleRequestFailed;

    WikidataService(OkHttpClient client, LongSupplier clock) {
        this.client = client.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).build();
        this.clock = clock;
    }

    public static Entity resolve(DetailMetadata.Identity identity, String language) throws IOException {
        return INSTANCE.lookup(identity, language);
    }

    public static Entity resolve(MetadataPeople.Ref ref, String language) throws IOException {
        return INSTANCE.lookup(ref, language);
    }

    Entity lookup(DetailMetadata.Identity identity, String language) throws IOException {
        interrupted();
        if (identity == null || identity.type() == DetailMetadata.MediaType.UNKNOWN) return null;
        String property = switch (identity.source()) {
            case TMDB -> identity.type() == DetailMetadata.MediaType.MOVIE ? "P4947" : "P4983";
            case DOUBAN -> "P4529";
            case BANGUMI -> "P5732";
        };
        return lookup(property, identity.id(), identity.type().name(), primary(language));
    }

    Entity lookup(MetadataPeople.Ref ref, String language) throws IOException {
        interrupted();
        if (ref == null || ref.kind() != MetadataPeople.EntityKind.PERSON) return null;
        String property = switch (ref.source()) {
            case TMDB -> "P4985";
            case DOUBAN -> "P5284";
            case BANGUMI -> "P6298";
        };
        return lookup(property, ref.id(), "PERSON", primary(language));
    }

    private Entity lookup(String property, String id, String kind, String language) throws IOException {
        try { lock.lockInterruptibly(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new CancellationException(); }
        try {
            interrupted();
            String key = property + ":" + id + ":" + kind + ":" + language;
            Cached saved = cache.get(key);
            if (saved != null && clock.getAsLong() < saved.expires()) return saved.entity();
            articleRequestFailed = false;
            Entity result = fetch(property, id, kind, language);
            interrupted();
            if (!articleRequestFailed) cache.put(key, new Cached(result, clock.getAsLong() + (result == null ? NEGATIVE_TTL : POSITIVE_TTL)));
            while (cache.size() > 128) cache.remove(cache.keySet().iterator().next());
            return result;
        } finally { lock.unlock(); }
    }

    private Entity fetch(String property, String id, String kind, String language) throws IOException {
        String query = "SELECT DISTINCT ?item WHERE { ?item wdt:" + property + " \"" + id + "\" . } LIMIT 2";
        JsonObject search = get(HttpUrl.get("https://query.wikidata.org/sparql").newBuilder()
                .addQueryParameter("query", query).addQueryParameter("format", "json").build());
        JsonArray rows = array(object(search, "results"), "bindings");
        if (rows == null) throw new IOException("Missing Wikidata query results");
        if (rows.size() != 1) return null;
        JsonObject item = object(asObject(rows.get(0)), "item");
        String uri = text(item, "value");
        if (!text(item, "type").equals("uri") || !uri.matches("https?://www[.]wikidata[.]org/entity/Q[1-9][0-9]*")) return null;
        String qid = uri.substring(uri.lastIndexOf('/') + 1);
        JsonObject data = get(HttpUrl.get("https://www.wikidata.org/w/api.php").newBuilder()
                .addQueryParameter("action", "wbgetentities").addQueryParameter("ids", qid)
                .addQueryParameter("props", "claims|descriptions|sitelinks/urls")
                .addQueryParameter("format", "json").addQueryParameter("maxlag", "5").build());
        JsonObject entity = object(object(data, "entities"), qid);
        if (entity == null || entity.has("missing") || !qid.equals(text(entity, "id"))) return null;
        JsonObject claims = object(entity, "claims");
        if (!id.equals(singleClaim(claims, property, false)) || !kindMatches(claims, kind)) return null;
        boolean person = kind.equals("PERSON");
        String imdb = "";
        if (claims.has("P345")) {
            imdb = singleClaim(claims, "P345", false);
            if (imdb == null || !imdb.matches(person ? "nm[0-9]+" : "tt[0-9]+")) return null;
        }
        String description = "", descriptionLanguage = "";
        for (String lang : languages(language)) {
            JsonObject value = object(object(entity, "descriptions"), lang);
            if (lang.equals(text(value, "language")) && !text(value, "value").isEmpty()) {
                description = text(value, "value"); descriptionLanguage = lang; break;
            }
        }
        Article article = null;
        if (person) {
            try { article = article(object(entity, "sitelinks"), language); }
            catch (IOException ignored) { articleRequestFailed = true; }
        }
        return new Entity(qid, imdb, description, descriptionLanguage, article);
    }

    private static boolean kindMatches(JsonObject claims, String kind) {
        JsonArray instances = array(claims, "P31");
        if (instances == null || instances.isEmpty()) return false;
        Set<String> allowed = kind.equals("PERSON") ? Set.of("Q5") : kind.equals("MOVIE") ? MOVIES : TELEVISION;
        for (JsonElement instance : instances) {
            String value = claimValue(asObject(instance), true);
            if (value == null || !allowed.contains(value)) return false;
        }
        return true;
    }

    private static String singleClaim(JsonObject claims, String property, boolean item) {
        JsonArray values = array(claims, property);
        return values == null || values.size() != 1 ? null : claimValue(asObject(values.get(0)), item);
    }

    private static String claimValue(JsonObject claim, boolean item) {
        String rank = text(claim, "rank");
        if (!(rank.equals("normal") || rank.equals("preferred"))) return null;
        JsonObject snak = object(claim, "mainsnak");
        if (!text(snak, "snaktype").equals("value")) return null;
        JsonObject data = object(snak, "datavalue");
        if (item) {
            String qid = text(object(data, "value"), "id");
            return qid.matches("Q[1-9][0-9]*") ? qid : null;
        }
        String value = text(data, "value");
        return value.isEmpty() ? null : value;
    }

    private Article article(JsonObject sitelinks, String preferred) throws IOException {
        for (String language : languages(preferred)) {
            JsonObject link = object(sitelinks, language + "wiki");
            if (link == null) continue;
            String title = text(link, "title");
            if (title.isEmpty() || !text(link, "site").equals(language + "wiki")) continue;
            String host = language + ".wikipedia.org";
            HttpUrl source = HttpUrl.parse(text(link, "url"));
            if (!safeArticle(source, host, title)) continue;
            JsonObject data = get(new HttpUrl.Builder().scheme("https").host(host).addPathSegments("w/api.php")
                    .addQueryParameter("action", "query").addQueryParameter("format", "json")
                    .addQueryParameter("formatversion", "2").addQueryParameter("prop", "extracts")
                    .addQueryParameter("exintro", "1").addQueryParameter("explaintext", "1")
                    .addQueryParameter("titles", title).addQueryParameter("maxlag", "5").build());
            JsonArray pages = array(object(data, "query"), "pages");
            if (pages == null || pages.size() != 1) continue;
            JsonObject page = asObject(pages.get(0));
            if (page == null || page.has("missing") || page.has("invalid") || !text(page, "ns").equals("0")
                    || !title.equals(text(page, "title"))) continue;
            String extract = text(page, "extract");
            if (extract.trim().isEmpty()) continue;
            return new Article(extract, title, language, source.toString(), LICENSE, true);
        }
        return null;
    }

    private static boolean safeArticle(HttpUrl url, String host, String title) {
        if (url == null || !url.isHttps() || !url.host().equals(host) || url.port() != 443
                || !url.username().isEmpty() || !url.password().isEmpty() || url.query() != null || url.fragment() != null) return false;
        String path = String.join("/", url.pathSegments());
        return path.equals("wiki/" + title.replace(' ', '_'));
    }

    private JsonObject get(HttpUrl url) throws IOException {
        interrupted();
        if (clock.getAsLong() < retryAfter) throw new IOException("Wikimedia request cooldown");
        Request request = new Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", "WebHTV/1.0 (Android metadata enrichment; https://github.com/FongMi/TV)").build();
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        Call call = client.newCall(request);
        call.enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException e) { future.completeExceptionally(e); }
            @Override public void onResponse(Call call, Response response) {
                try (response) {
                    if (response.code() == 429 || response.code() == 503) {
                        retryAfter = clock.getAsLong() + cooldown(response.header("Retry-After"));
                    }
                    if (!response.isSuccessful() || response.body() == null) throw new IOException("Wikimedia HTTP " + response.code());
                    if (response.body().contentLength() > MAX_BODY || response.body().source().request(MAX_BODY + 1L))
                        throw new IOException("Wikimedia response too large");
                    JsonObject json = asObject(JsonParser.parseString(response.body().string()));
                    if (json == null) throw new IOException("Invalid Wikimedia response");
                    if (json.has("error")) {
                        String code = text(object(json, "error"), "code");
                        if (code.equals("maxlag") || code.equals("ratelimited")) retryAfter = clock.getAsLong() + 60_000;
                        throw new IOException("Wikimedia API error");
                    }
                    future.complete(json);
                } catch (IOException | RuntimeException e) { future.completeExceptionally(new IOException("Wikimedia request failed", e)); }
            }
        });
        try { return future.get(); }
        catch (InterruptedException e) { call.cancel(); Thread.currentThread().interrupt(); throw new CancellationException(); }
        catch (ExecutionException e) { throw new IOException("Wikimedia request failed", e.getCause()); }
    }

    private long cooldown(String value) {
        long millis = 60_000;
        try { millis = Math.multiplyExact(Long.parseLong(value), 1000); }
        catch (RuntimeException ignored) {
            try { millis = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - clock.getAsLong(); }
            catch (RuntimeException ignoredDate) { }
        }
        return Math.max(60_000, Math.min(24 * 60 * 60_000L, millis));
    }

    private static String primary(String language) {
        String value = language == null ? "" : language.trim().toLowerCase(Locale.ROOT).split("[-_]", 2)[0];
        return value.matches("[a-z]{2,3}") ? value : "en";
    }

    private static String[] languages(String language) { return language.equals("en") ? new String[]{"en"} : new String[]{language, "en"}; }
    private static void interrupted() { if (Thread.currentThread().isInterrupted()) throw new CancellationException(); }
    private static JsonObject asObject(JsonElement value) { return value != null && value.isJsonObject() ? value.getAsJsonObject() : null; }
    private static JsonObject object(JsonObject parent, String key) { return parent == null ? null : asObject(parent.get(key)); }
    private static JsonArray array(JsonObject parent, String key) {
        JsonElement value = parent == null ? null : parent.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
    }
    private static String text(JsonObject parent, String key) {
        JsonElement value = parent == null ? null : parent.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }
}
