package com.fongmi.android.tv.metadata.provider;

import com.fongmi.android.tv.BuildConfig;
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
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class BangumiMetadataProvider implements MetadataProvider {

    private static final HttpUrl DEFAULT_BASE_URL = Objects.requireNonNull(HttpUrl.parse("https://api.bgm.tv/"));
    private static final okhttp3.MediaType JSON = okhttp3.MediaType.get("application/json; charset=utf-8");
    private static final String USER_AGENT = "Silent1566/WebHomeTV/" + BuildConfig.VERSION_NAME
            + " (Android) (https://github.com/Silent1566/webhtv)";
    private static final int SEARCH_LIMIT = 10;
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int CALL_TIMEOUT_SECONDS = 15;
    private static final int IO_TIMEOUT_SECONDS = 8;
    private static final long MIN_INTERVAL_MS = 1000L;
    private static final long WAIT_TIMEOUT_MS = TimeUnit.SECONDS.toMillis(CALL_TIMEOUT_SECONDS) + MIN_INTERVAL_MS;
    private static final long DEFAULT_COOLDOWN_MS = 60_000L;
    private static final Pattern POSITIVE_INT = Pattern.compile("[1-9][0-9]{0,17}");
    private static final Pattern YEAR = Pattern.compile("(?<![0-9])(18[0-9]{2}|19[0-9]{2}|20[0-9]{2}|21[0-9]{2}|2200)(?![0-9])");

    private static final class ClientHolder {
        private static final OkHttpClient INSTANCE = new OkHttpClient.Builder()
                .connectTimeout(IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(IO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build();
    }

    private static final class SchedulerHolder {
        private static final ScheduledExecutorService INSTANCE = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "bangumi-rate-gate");
            thread.setDaemon(true);
            return thread;
        });
    }

    @FunctionalInterface
    interface Delay {
        CompletableFuture<Void> schedule(long millis);
    }

    private static final Delay SHARED_DELAY = millis -> {
        CompletableFuture<Void> future = new CompletableFuture<>();
        ScheduledFuture<?> task = SchedulerHolder.INSTANCE.schedule(() -> future.complete(null), millis, TimeUnit.MILLISECONDS);
        future.whenComplete((ignored, error) -> {
            if (future.isCancelled()) task.cancel(false);
        });
        return future;
    };

    private final Call.Factory calls;
    private final HttpUrl baseUrl;
    private final Clock clock;
    private final Delay delay;
    private final long waitTimeoutMs;
    private static final class Gate {
        boolean active;
        boolean waiting;
        long nextAllowedAt;
        long blockedUntil;
    }
    private static final Gate PRODUCTION_GATE = new Gate();
    private Gate gate = new Gate();

    public BangumiMetadataProvider() {
        this(ClientHolder.INSTANCE, DEFAULT_BASE_URL, Clock.systemUTC(), SHARED_DELAY, WAIT_TIMEOUT_MS);
        gate = PRODUCTION_GATE;
    }

    BangumiMetadataProvider(Call.Factory calls, HttpUrl baseUrl, Clock clock, Delay delay) {
        this(calls, baseUrl, clock, delay, WAIT_TIMEOUT_MS);
    }

    BangumiMetadataProvider(Call.Factory calls, HttpUrl baseUrl, Clock clock, Delay delay, long waitTimeoutMs) {
        this.calls = Objects.requireNonNull(calls);
        this.baseUrl = Objects.requireNonNull(baseUrl);
        this.clock = Objects.requireNonNull(clock);
        this.delay = Objects.requireNonNull(delay);
        if (waitTimeoutMs <= 0) throw new IllegalArgumentException("waitTimeoutMs must be positive");
        this.waitTimeoutMs = waitTimeoutMs;
    }

    @Override
    public Source source() {
        return Source.BANGUMI;
    }

    @Override
    public Availability availability(Resource resource) {
        return resource != null && resource.valid() ? Availability.AVAILABLE : Availability.DISABLED;
    }

    @Override
    public List<Candidate> search(Resource resource, Query query) throws Exception {
        return search(resource, query, false);
    }

    @Override
    public List<Candidate> searchPeople(Resource resource, Query query) throws Exception {
        return search(resource, query, true);
    }

    private List<Candidate> search(Resource resource, Query query, boolean strictPeople) throws Exception {
        if (availability(resource) != Availability.AVAILABLE || query == null || query.title().isEmpty()) return List.of();
        HttpUrl url = baseUrl.newBuilder()
                .addPathSegments("v0/search/subjects")
                .addQueryParameter("limit", Integer.toString(SEARCH_LIMIT))
                .build();
        JsonObject payload = new JsonObject();
        payload.addProperty("keyword", query.title());
        JsonObject filter = new JsonObject();
        JsonArray types = new JsonArray();
        types.add(2);
        types.add(6);
        filter.add("type", types);
        payload.add("filter", filter);
        Request request = requestBuilder(url)
                .post(RequestBody.create(payload.toString(), JSON))
                .build();
        JsonElement root = executeJson(request, false);
        if (strictPeople) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Bangumi request cancelled");
            peopleObject(root);
        }
        if (root == null || !root.isJsonObject()) throw new IOException("Bangumi search response is not a JSON object");
        JsonElement data = root.getAsJsonObject().get("data");
        if (data == null || !data.isJsonArray()) throw new IOException("Bangumi search response missing data array");
        List<Candidate> candidates = new ArrayList<>();
        for (JsonElement element : data.getAsJsonArray()) {
            if (!element.isJsonObject()) throw new IOException("Bangumi search item is not a JSON object");
            Candidate candidate = strictPeople ? toPeopleCandidate(element.getAsJsonObject()) : toCandidate(element.getAsJsonObject());
            if (candidate != null && candidates.size() < SEARCH_LIMIT) candidates.add(candidate);
            if (!strictPeople && candidates.size() >= SEARCH_LIMIT) break;
        }
        return List.copyOf(candidates);
    }

    @Override
    public DetailMetadata detail(Resource resource, Identity identity, String language) throws Exception {
        if (availability(resource) != Availability.AVAILABLE || identity == null || identity.source() != Source.BANGUMI) {
            return null;
        }
        if (!POSITIVE_INT.matcher(identity.id()).matches()) return null;
        HttpUrl url = baseUrl.newBuilder()
                .addPathSegments("v0/subjects")
                .addPathSegment(identity.id())
                .build();
        Request request = requestBuilder(url).get().build();
        JsonElement root = executeJson(request, true);
        if (root == null) return null;
        if (!root.isJsonObject()) throw new IOException("Bangumi detail response is not a JSON object");
        JsonObject subject = root.getAsJsonObject();
        String responseId = positiveId(subject.get("id"));
        if (responseId != null && !responseId.equals(identity.id())) {
            throw new IOException("Bangumi detail id mismatch");
        }
        if (responseId == null) throw new IOException("Bangumi detail missing valid subject id");
        if (!supportedSubjectType(subject.get("type"))) return null;
        return toDetailMetadata(subject);
    }

    @Override
    public List<MetadataPeople.Credit> people(Resource resource, Identity identity, String language) throws Exception {
        if (availability(resource) != Availability.AVAILABLE) return null;
        if (identity == null || identity.source() != Source.BANGUMI || !POSITIVE_INT.matcher(identity.id()).matches()) {
            throw new IllegalArgumentException("Invalid Bangumi subject reference");
        }
        List<MetadataPeople.Credit> result = new ArrayList<>();
        for (JsonElement element : peopleArray(peopleJson("subjects", identity.id(), "persons"))) {
            JsonObject person = peopleObject(element);
            MetadataPeople.Ref ref = personRef(person);
            String relation = peopleString(person, "relation");
            result.add(new MetadataPeople.Credit(ref, peopleName(person),
                    peopleRole(relation, careers(person), peopleString(person, "eps")),
                    peoplePortrait(person), creditKind(ref, relation)));
        }
        return List.copyOf(result);
    }

    @Override
    public MetadataPeople.Person person(Resource resource, MetadataPeople.Ref ref, String language) throws Exception {
        if (availability(resource) != Availability.AVAILABLE) return null;
        requirePersonRef(ref);
        JsonObject person = peopleObject(peopleJson("persons", ref.id(), ""));
        if (!ref.equals(personRef(person))) throw new IOException("Bangumi person identity mismatch");
        List<MetadataPeople.Attribute> attributes = new ArrayList<>();
        String career = careers(person);
        if (!career.isEmpty()) attributes.add(new MetadataPeople.Attribute("职业", career));
        JsonElement box = person.get("infobox");
        if (box != null && !box.isJsonNull()) {
            for (JsonElement element : peopleArray(box)) {
                JsonObject entry = peopleObject(element);
                String label = peopleString(entry, "key");
                JsonElement value = entry.get("value");
                if (value != null && !value.isJsonNull() && !value.isJsonPrimitive() && !value.isJsonArray()) {
                    throw new IOException("Invalid Bangumi infobox value");
                }
                if (value != null && value.isJsonArray()) {
                    for (JsonElement item : value.getAsJsonArray()) {
                        JsonObject alias = peopleObject(item);
                        peopleString(alias, "v");
                        peopleString(alias, "name");
                    }
                }
                String content = infoboxValue(value);
                if (!label.isEmpty() && !content.isEmpty()) attributes.add(new MetadataPeople.Attribute(label, content));
            }
        }
        return new MetadataPeople.Person(ref, peopleName(person), peopleString(person, "summary"), attributes, peoplePortrait(person));
    }

    @Override
    public MetadataPeople.Photos personPhotos(Resource resource, MetadataPeople.Ref ref, String language) throws Exception {
        MetadataPeople.Person person = person(resource, ref, language);
        if (person == null) return null;
        return new MetadataPeople.Photos(person.portrait().isEmpty() ? List.of() : List.of(person.portrait()), true);
    }

    @Override
    public MetadataPeople.Works personWorks(Resource resource, MetadataPeople.Ref ref, String language) throws Exception {
        if (availability(resource) != Availability.AVAILABLE) return null;
        requirePersonRef(ref);
        List<MetadataPeople.Work> result = new ArrayList<>();
        for (JsonElement element : peopleArray(peopleJson("persons", ref.id(), "subjects"))) {
            JsonObject work = peopleObject(element);
            String id = positiveId(work.get("id"));
            String type = positiveId(work.get("type"));
            if (id == null || type == null) throw new IOException("Invalid Bangumi work identity");
            String original = peopleString(work, "name");
            String title = firstNonEmpty(peopleString(work, "name_cn"), original);
            if (MetadataPeople.plainText(title).isEmpty()) throw new IOException("Bangumi work missing name");
            String staff = peopleString(work, "staff");
            result.add(new MetadataPeople.Work(Source.BANGUMI, id, type, title, original, 0,
                    peopleString(work, "image"), peopleRole(staff, peopleString(work, "eps")), staff));
        }
        return new MetadataPeople.Works(result, true);
    }

    private JsonElement peopleJson(String collection, String id, String relation) throws Exception {
        HttpUrl.Builder url = baseUrl.newBuilder().addPathSegment("v0").addPathSegment(collection).addPathSegment(id);
        if (!relation.isEmpty()) url.addPathSegment(relation);
        JsonElement result = executeJson(requestBuilder(url.build()).get().build(), false);
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Bangumi request cancelled");
        return result;
    }

    private static void requirePersonRef(MetadataPeople.Ref ref) {
        if (ref == null || ref.source() != Source.BANGUMI || !POSITIVE_INT.matcher(ref.id()).matches()
                || ref.kind() == MetadataPeople.EntityKind.UNKNOWN) {
            throw new IllegalArgumentException("Invalid Bangumi person reference");
        }
    }

    private static JsonObject peopleObject(JsonElement value) throws IOException {
        if (value == null || !value.isJsonObject()) throw new IOException("Bangumi people response is not an object");
        JsonObject object = value.getAsJsonObject();
        if (object.has("error")) throw new IOException("Bangumi people error response");
        return object;
    }

    private static JsonArray peopleArray(JsonElement value) throws IOException {
        if (value == null || !value.isJsonArray()) throw new IOException("Bangumi people response is not an array");
        return value.getAsJsonArray();
    }

    private static MetadataPeople.Ref personRef(JsonObject person) throws IOException {
        String id = positiveId(person.get("id"));
        String type = positiveId(person.get("type"));
        if (id == null || type == null) throw new IOException("Invalid Bangumi person identity");
        MetadataPeople.EntityKind kind = switch (type) {
            case "1" -> MetadataPeople.EntityKind.PERSON;
            case "2" -> MetadataPeople.EntityKind.COMPANY;
            case "3" -> MetadataPeople.EntityKind.GROUP;
            default -> throw new IOException("Invalid Bangumi person kind");
        };
        return new MetadataPeople.Ref(Source.BANGUMI, id, kind);
    }

    private static String peopleString(JsonObject object, String key) throws IOException {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull()) return "";
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IOException("Invalid Bangumi people field: " + key);
        }
        return value.getAsString().trim();
    }

    private static String peopleName(JsonObject person) throws IOException {
        String name = peopleString(person, "name");
        if (MetadataPeople.plainText(name).isEmpty()) throw new IOException("Bangumi person missing name");
        return name;
    }

    private static String careers(JsonObject person) throws IOException {
        JsonElement raw = person.get("career");
        if (raw == null || raw.isJsonNull()) return "";
        List<String> result = new ArrayList<>();
        for (JsonElement career : peopleArray(raw)) {
            if (!career.isJsonPrimitive() || !career.getAsJsonPrimitive().isString()) throw new IOException("Invalid Bangumi career");
            if (!career.getAsString().trim().isEmpty()) result.add(career.getAsString().trim());
        }
        return String.join(" / ", result);
    }

    private static MetadataPeople.CreditKind creditKind(MetadataPeople.Ref ref, String relation) {
        if (ref.kind() == MetadataPeople.EntityKind.COMPANY || ref.kind() == MetadataPeople.EntityKind.GROUP) {
            return MetadataPeople.CreditKind.CREW;
        }
        return switch (MetadataPeople.plainText(relation).toLowerCase(Locale.ROOT)) {
            case "演员", "演員", "出演", "主演", "声优", "聲優", "配音", "声の出演", "actor", "voice actor" -> MetadataPeople.CreditKind.CAST;
            case "", "未知", "不详", "unknown" -> MetadataPeople.CreditKind.UNKNOWN;
            default -> MetadataPeople.CreditKind.CREW;
        };
    }

    private static String peopleRole(String... values) {
        List<String> result = new ArrayList<>();
        for (String value : values) if (!value.isEmpty()) result.add(value);
        return String.join(" / ", result);
    }

    private static String peoplePortrait(JsonObject person) throws IOException {
        JsonElement raw = person.get("images");
        if (raw == null || raw.isJsonNull()) return "";
        JsonObject images = peopleObject(raw);
        List<String> sizes = new ArrayList<>();
        for (String size : List.of("large", "medium", "small", "grid")) sizes.add(peopleString(images, size));
        List<String> safe = DetailMetadata.normalizePhotos(sizes);
        return safe.isEmpty() ? "" : safe.get(0);
    }

    private Request.Builder requestBuilder(HttpUrl url) {
        return new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json");
    }

    private JsonElement executeJson(Request request, boolean allowNotFound) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Bangumi request interrupted");
        acquirePermit();
        try {
            long waitMs;
            synchronized (gate) {
                if (clock.millis() < gate.blockedUntil) throw new IOException("Bangumi rate limit cooldown active");
                waitMs = Math.min(MIN_INTERVAL_MS, Math.max(0L, gate.nextAllowedAt - clock.millis()));
            }
            if (waitMs > 0L) {
                CompletableFuture<Void> scheduled = delay.schedule(waitMs);
                try {
                    scheduled.get(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    scheduled.cancel(true);
                    throw e;
                } catch (java.util.concurrent.TimeoutException e) {
                    scheduled.cancel(true);
                    throw new IOException("Bangumi rate gate timed out", e);
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Exception ex) throw ex;
                    throw new IOException("Bangumi rate gate failed", cause);
                }
            }
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Bangumi request interrupted");
            synchronized (gate) {
                if (clock.millis() < gate.blockedUntil) throw new IOException("Bangumi rate limit cooldown active");
            }

            Call call = calls.newCall(request);
            call.timeout().timeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            try (Response response = call.execute()) {
                int code = response.code();
                if (allowNotFound && code == 404) return null;
                if (code == 429 || code == 403) {
                    long retryAfterMs = parseRetryAfterMs(response.header("Retry-After"), clock.millis());
                    synchronized (gate) {
                        gate.blockedUntil = Math.max(gate.blockedUntil, retryAfterMs);
                    }
                    throw new IOException("Bangumi rejected request: HTTP " + code);
                }
                if (!response.isSuccessful()) throw new IOException("Bangumi request failed: HTTP " + code);
                ResponseBody body = response.body();
                if (body == null) throw new IOException("Bangumi response body is empty");
                if (body.contentLength() > MAX_BODY_BYTES) throw new IOException("Bangumi response exceeds size limit");
                String text = readBounded(body);
                try {
                    return JsonParser.parseString(text);
                } catch (JsonSyntaxException e) {
                    throw new IOException("Bangumi returned malformed JSON", e);
                }
            }
        } finally {
            synchronized (gate) {
                gate.nextAllowedAt = clock.millis() + MIN_INTERVAL_MS;
                gate.active = false;
                gate.notifyAll();
            }
        }
    }

    private void acquirePermit() throws Exception {
        synchronized (gate) {
            if (clock.millis() < gate.blockedUntil) throw new IOException("Bangumi rate limit cooldown active");
            if (!gate.active) {
                gate.active = true;
                return;
            }
            if (gate.waiting) throw new IOException("Bangumi request already queued");
            gate.waiting = true;
            long deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitTimeoutMs);
            try {
                while (gate.active) {
                    if (clock.millis() < gate.blockedUntil) throw new IOException("Bangumi rate limit cooldown active");
                    long remainingNs = deadlineNs - System.nanoTime();
                    if (remainingNs <= 0L) throw new IOException("Bangumi request wait timed out");
                    long millis = remainingNs / 1_000_000L;
                    int nanos = (int) (remainingNs % 1_000_000L);
                    gate.wait(millis, nanos);
                }
                if (clock.millis() < gate.blockedUntil) throw new IOException("Bangumi rate limit cooldown active");
                gate.active = true;
            } finally {
                gate.waiting = false;
                gate.notifyAll();
            }
        }
    }

    private static String readBounded(ResponseBody body) throws IOException {
        byte[] buffer = new byte[8192];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = body.byteStream()) {
            int read;
            int total = 0;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BODY_BYTES) throw new IOException("Bangumi response exceeds size limit");
                out.write(buffer, 0, read);
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static long parseRetryAfterMs(String header, long nowMs) {
        long fallback = nowMs > Long.MAX_VALUE - DEFAULT_COOLDOWN_MS ? Long.MAX_VALUE : nowMs + DEFAULT_COOLDOWN_MS;
        if (header == null) return fallback;
        String value = header.trim();
        if (value.matches("[0-9]+")) {
            BigInteger deadline = new BigInteger(value).multiply(BigInteger.valueOf(1000)).add(BigInteger.valueOf(nowMs));
            return deadline.min(BigInteger.valueOf(Long.MAX_VALUE)).max(BigInteger.valueOf(nowMs + MIN_INTERVAL_MS)).longValue();
        }
        try {
            long deadline = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
            return Math.max(nowMs + MIN_INTERVAL_MS, deadline);
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static Candidate toPeopleCandidate(JsonObject subject) throws IOException {
        peopleObject(subject);
        if (positiveId(subject.get("type")) == null) throw new IOException("Bangumi search item missing valid subject type");
        if (!supportedSubjectType(subject.get("type"))) return null;
        if (positiveId(subject.get("id")) == null) throw new IOException("Bangumi search item missing valid subject id");
        String title = firstNonEmpty(peopleString(subject, "name_cn"), peopleString(subject, "name"));
        if (MetadataPeople.plainText(title).isEmpty()) throw new IOException("Bangumi search item missing title");
        return toCandidate(subject);
    }

    private static Candidate toCandidate(JsonObject subject) {
        String id = positiveId(subject.get("id"));
        if (id == null || !supportedSubjectType(subject.get("type"))) return null;
        String title = preferredTitle(subject);
        if (title.isEmpty()) return null;
        return new Candidate(new Identity(Source.BANGUMI, deriveMediaType(subject), id),
                title, year(text(subject.get("date"))), safePoster(subject),
                text(subject.get("date")), text(subject.get("summary")), rating(subject.get("rating")));
    }

    private static DetailMetadata toDetailMetadata(JsonObject subject) {
        String title = preferredTitle(subject);
        if (title.isEmpty()) return null;
        Map<String, String> infobox = infobox(subject.get("infobox"));
        String region = firstNonEmpty(infobox.get("国家/地区"), infobox.get("国家"), infobox.get("制片国家/地区"));
        String genre = textValue(infobox.get("类型"));
        String actors = textValue(infobox.get("主演"));
        String directors = textValue(infobox.get("导演"));
        int year = year(text(subject.get("date")));
        if (year == 0) year = year(firstNonEmpty(infobox.get("开始"), infobox.get("放送开始")));
        Rating rating = rating(subject.get("rating"));
        return new DetailMetadata(title, text(subject.get("summary")), safePoster(subject), "",
                year, genre, region, actors, directors, rating);
    }

    private static String preferredTitle(JsonObject subject) {
        return firstNonEmpty(text(subject.get("name_cn")), text(subject.get("name")));
    }

    private static boolean supportedSubjectType(JsonElement element) {
        String value = positiveId(element);
        return "2".equals(value) || "6".equals(value);
    }

    private static MediaType deriveMediaType(JsonObject subject) {
        String platform = text(subject.get("platform")).toLowerCase(Locale.ROOT);
        if (platform.contains("剧场版") || platform.contains("电影") || "movie".equals(platform)) return MediaType.MOVIE;
        if ("tv".equals(platform) || List.of("欧美剧", "日剧", "韩剧", "电视剧", "国产剧", "台剧", "港剧").contains(platform)) return MediaType.TV;
        return MediaType.UNKNOWN;
    }

    private static String safePoster(JsonObject subject) {
        JsonElement images = subject.get("images");
        if (images == null || !images.isJsonObject()) return "";
        JsonObject map = images.getAsJsonObject();
        for (String key : List.of("large", "common", "medium", "grid")) {
            String value = text(map.get(key));
            if (isSafeHttpUrl(value)) return value;
        }
        return "";
    }

    private static boolean isSafeHttpUrl(String value) {
        if (value.isEmpty()) return false;
        HttpUrl parsed = HttpUrl.parse(value);
        return parsed != null && ("https".equalsIgnoreCase(parsed.scheme()) || "http".equalsIgnoreCase(parsed.scheme()));
    }

    private static Rating rating(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonElement scoreElement = element.getAsJsonObject().get("score");
        if (scoreElement == null || !scoreElement.isJsonPrimitive()) return null;
        try {
            double score = scoreElement.getAsDouble();
            if (!Double.isFinite(score) || score <= 0 || score > 10) return null;
            return new Rating(Source.BANGUMI, score, 10);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Map<String, String> infobox(JsonElement raw) {
        Map<String, String> result = new LinkedHashMap<>();
        if (raw == null || !raw.isJsonArray()) return result;
        for (JsonElement element : raw.getAsJsonArray()) {
            if (!element.isJsonObject()) continue;
            JsonObject entry = element.getAsJsonObject();
            String key = text(entry.get("key"));
            if (key.isEmpty()) continue;
            String value = infoboxValue(entry.get("value"));
            if (!value.isEmpty()) result.put(key, value);
        }
        return result;
    }

    private static String infoboxValue(JsonElement value) {
        if (value == null || value.isJsonNull()) return "";
        if (value.isJsonPrimitive()) return value.getAsString().trim();
        if (!value.isJsonArray()) return "";
        Set<String> parts = new LinkedHashSet<>();
        for (JsonElement item : value.getAsJsonArray()) {
            if (!item.isJsonObject()) continue;
            JsonObject object = item.getAsJsonObject();
            String text = firstNonEmpty(text(object.get("v")), text(object.get("name")));
            if (!text.isEmpty()) parts.add(text);
        }
        return String.join(" / ", parts);
    }

    private static String positiveId(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return null;
        String raw = element.getAsJsonPrimitive().getAsString().trim();
        return POSITIVE_INT.matcher(raw).matches() ? raw : null;
    }

    private static int year(String value) {
        Matcher matcher = YEAR.matcher(textValue(value));
        return matcher.find() ? Integer.parseInt(matcher.group()) : 0;
    }

    private static String text(JsonElement element) {
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) return "";
        return element.getAsString().trim();
    }

    private static String textValue(String value) {
        return value == null ? "" : value.trim();
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            String trimmed = textValue(value);
            if (!trimmed.isEmpty()) return trimmed;
        }
        return "";
    }
}
