package com.fongmi.android.tv.metadata.provider;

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
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataComments.Page;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class DoubanMetadataProvider implements MetadataProvider {
    private static final int MAX_CANDIDATE_SNAPSHOTS = 64;
    private static final int MAX_PERSON_MIGRATIONS = 512;

    private final PersonalRecommendationService service;
    private final Map<String, PersonalRecommendationService.People.Migration> personMigrations = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, PersonalRecommendationService.People.Migration> eldest) {
            return size() > MAX_PERSON_MIGRATIONS;
        }
    };
    private final Map<String, Candidate> candidateSnapshots = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Candidate> eldest) {
            return size() > MAX_CANDIDATE_SNAPSHOTS;
        }
    };

    public DoubanMetadataProvider() {
        this(new PersonalRecommendationService());
    }

    DoubanMetadataProvider(PersonalRecommendationService service) {
        this.service = service;
    }

    private static String personMigrationKey(Resource resource, String legacyId) {
        return resource.configKey() + "\u0000" + resource.siteKey() + "\u0000" + resource.vodId() + "\u0000" + legacyId;
    }

    private void rememberPersonMigrations(Resource resource, Map<String, PersonalRecommendationService.People.Migration> migrations) {
        synchronized (personMigrations) {
            for (Map.Entry<String, PersonalRecommendationService.People.Migration> entry : migrations.entrySet())
                personMigrations.put(personMigrationKey(resource, entry.getKey()), entry.getValue());
        }
    }

    private PersonalRecommendationService.People.Migration personMigration(Resource resource, String legacyId) {
        synchronized (personMigrations) { return personMigrations.get(personMigrationKey(resource, legacyId)); }
    }

    @Override public Source source() { return Source.DOUBAN; }

    @Override public Availability availability(Resource resource) {
        return resource != null && resource.valid() ? Availability.AVAILABLE : Availability.DISABLED;
    }

    @Override public List<Candidate> search(Resource resource, Query query) {
        if (query == null || query.title().isEmpty()) return List.of();
        List<Candidate> candidates = parseCandidates(service.loadDoubanMetadataSuggestions(query.title()));
        rememberCandidates(candidates);
        return candidates;
    }

    @Override public List<Candidate> searchComments(Resource resource, Query query) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Comments search cancelled");
        if (availability(resource) != Availability.AVAILABLE || query == null || query.title().isEmpty())
            throw new IllegalArgumentException("Missing comments search query");
        String body = service.loadDoubanCommentsSuggestions(query.title());
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Comments search cancelled");
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonArray()) throw new IllegalArgumentException("Missing comments suggestions array");
            List<Candidate> candidates = parseCandidates(body);
            if (!root.getAsJsonArray().isEmpty() && candidates.isEmpty()) throw new IllegalArgumentException("Unreadable comments suggestions");
            return candidates;
        } catch (RuntimeException e) { throw new java.io.IOException("Invalid Douban comments suggestions", e); }
    }

    @Override public List<Candidate> searchPeople(Resource resource, Query query) throws Exception {
        checkPeopleInterrupted();
        if (availability(resource) != Availability.AVAILABLE || query == null || query.title().isEmpty())
            throw new IllegalArgumentException("Missing people subject query");
        String body = service.loadDoubanCommentsSuggestions(query.title());
        checkPeopleInterrupted();
        JsonElement root = JsonParser.parseString(body);
        if (!root.isJsonArray()) throw new IllegalArgumentException("Missing people suggestions array");
        List<Candidate> candidates = new ArrayList<>();
        for (JsonElement item : root.getAsJsonArray()) {
            if (!item.isJsonObject()) throw new IllegalArgumentException("Invalid people suggestion");
            JsonObject object = item.getAsJsonObject();
            String type = text(object, "type");
            if ("celebrity".equals(type)) continue;
            if (!validId(text(object, "id")) || text(object, "title", "name").isEmpty() || mediaType(object) == MediaType.UNKNOWN
                    || isRejected(object) || object.has("error") || object.has("error_code") || object.has("challenge"))
                throw new IllegalArgumentException("Invalid people subject suggestion");
            candidates.add(new Candidate(new Identity(Source.DOUBAN, mediaType(object), text(object, "id")),
                    text(object, "title", "name"), year(text(object, "year", "release_year", "sub_title", "card_subtitle")), poster(object)));
        }
        return List.copyOf(candidates);
    }

    @Override public List<Credit> people(Resource resource, Identity identity, String language) throws Exception {
        checkPeopleInterrupted();
        if (availability(resource) != Availability.AVAILABLE || identity == null || identity.source() != Source.DOUBAN
                || identity.type() != MediaType.MOVIE && identity.type() != MediaType.TV || !validId(identity.id()))
            throw new IllegalArgumentException("People require a confirmed Douban subject");
        JsonObject root = PersonalRecommendationService.People.validate(service.loadDoubanPeopleCredits(identity.id(), identity.type() == MediaType.TV),
                identity.id(), identity.type() == MediaType.TV ? "tv" : "movie", "items");
        checkPeopleInterrupted();
        List<Credit> result = new ArrayList<>();
        Map<String, PersonalRecommendationService.People.Migration> migrations = new LinkedHashMap<>();
        for (JsonElement item : root.getAsJsonArray("items")) {
            JsonObject row = item.getAsJsonObject();
            if (!validId(text(row, "id")) || text(row, "name").isEmpty()
                    || row.has("type") && !"celebrity".equals(text(row, "type")))
                throw new IllegalArgumentException("Invalid celebrity credit");
            if (migrations.size() < 128 && row.has("uri")) {
                try {
                    PersonalRecommendationService.People.Migration migration = PersonalRecommendationService.People.migration(
                            text(row, "id"), text(row, "uri"), text(row, "name"), peoplePortrait(row));
                    if (migration != null) migrations.put(migration.legacyId(), migration);
                } catch (IllegalArgumentException ignored) { }
            }
            String category = text(row, "category");
            String character = text(row, "character");
            List<CreditKind> kinds = creditKinds(category);
            String role = character.isEmpty() ? category : character;
            if (kinds.get(0) == CreditKind.UNKNOWN) {
                String roles = peopleText(row.get("roles"));
                kinds = creditKinds(roles);
                role = roles.isEmpty() ? character : character.isEmpty() ? roles : roles + " / " + character;
            }
            for (CreditKind kind : kinds) {
                result.add(new Credit(new Ref(Source.DOUBAN, text(row, "id"), EntityKind.PERSON), text(row, "name"),
                        role, peoplePortrait(row), kind));
            }
        }
        rememberPersonMigrations(resource, migrations);
        return List.copyOf(result);
    }

    @Override public Person person(Resource resource, Ref ref, String language) throws Exception {
        requirePerson(resource, ref);
        PersonalRecommendationService.People.Migration migration = personMigration(resource, ref.id());
        JsonObject root; String biography;
        if (migration == null) {
            root = PersonalRecommendationService.People.validate(service.loadDoubanCelebrity(ref.id()), ref.id(), "celebrity", "");
            biography = text(root, "intro", "summary", "biography");
        } else {
            PersonalRecommendationService.People.PersonProfile profile = service.loadDoubanPersonProfile(ref.id(), migration);
            root = profile.payload(); biography = profile.biography();
        }
        checkPeopleInterrupted();
        List<Attribute> attributes = new ArrayList<>();
        JsonObject extra = peopleObject(root, "extra");
        JsonArray info = extra == null ? null : array(extra, "info");
        if (extra != null && extra.has("info") && info == null) throw new IllegalArgumentException("Malformed celebrity info");
        if (info != null) for (JsonElement row : info) {
            if (!row.isJsonArray() || row.getAsJsonArray().size() != 2) throw new IllegalArgumentException("Malformed celebrity attribute");
            JsonArray pair = row.getAsJsonArray();
            attributes.add(new Attribute(peopleText(pair.get(0)), peopleText(pair.get(1))));
        }
        boolean migrated = PersonalRecommendationService.People.isMigratedProfile(root);
        return new Person(ref, migrated ? migration.expectedName() : text(root, "name", "title"), biography,
                attributes, migrated ? migration.portrait() : peoplePortrait(root));
    }

    @Override public Photos personPhotos(Resource resource, Ref ref, String language) throws Exception {
        requirePerson(resource, ref);
        JsonObject root = PersonalRecommendationService.People.validate(service.loadDoubanCelebrityPhotos(ref.id()), ref.id(), "celebrity", "photos");
        checkPeopleInterrupted();
        JsonArray rows = root.getAsJsonArray("photos");
        List<String> result = new ArrayList<>();
        for (int i = 0; i < Math.min(24, rows.size()); i++) {
            JsonObject image = peopleObject(rows.get(i).getAsJsonObject(), "image");
            if (image == null) throw new IllegalArgumentException("Missing celebrity photo image");
            String url = "";
            for (String size : List.of("large", "normal")) {
                JsonObject variant = peopleObject(image, size);
                List<String> normalized = variant == null ? List.of() : DetailMetadata.normalizePhotos(List.of(text(variant, "url")));
                if (!normalized.isEmpty()) { url = normalized.get(0); break; }
            }
            if (url.isEmpty()) throw new IllegalArgumentException("Missing celebrity photo URL");
            result.add(url);
        }
        return new Photos(result, peopleComplete(root, rows.size(), 24));
    }

    @Override public Works personWorks(Resource resource, Ref ref, String language) throws Exception {
        requirePerson(resource, ref);
        JsonObject root = PersonalRecommendationService.People.validate(service.loadDoubanCelebrityWorks(ref.id()), ref.id(), "celebrity", "works");
        checkPeopleInterrupted();
        JsonArray rows = root.getAsJsonArray("works");
        List<Work> result = new ArrayList<>();
        for (int i = 0; i < Math.min(50, rows.size()); i++) {
            JsonObject row = rows.get(i).getAsJsonObject();
            JsonObject work = peopleObject(row, "work");
            if (work == null || !validId(text(work, "id")) || text(work, "title").isEmpty() || text(work, "type").isEmpty()
                    || "celebrity".equals(text(work, "type"))) throw new IllegalArgumentException("Invalid celebrity work");
            result.add(new Work(Source.DOUBAN, text(work, "id"), text(work, "type"), text(work, "title"),
                    text(work, "original_title"), year(text(work, "year")), poster(work), peopleText(row.get("roles"))));
        }
        return new Works(result, peopleComplete(root, rows.size(), 50));
    }

    private void requirePerson(Resource resource, Ref ref) throws InterruptedException {
        checkPeopleInterrupted();
        if (availability(resource) != Availability.AVAILABLE || ref == null || ref.source() != Source.DOUBAN || ref.kind() != EntityKind.PERSON)
            throw new IllegalArgumentException("Expected Douban celebrity reference");
    }

    private static void checkPeopleInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("People request cancelled");
    }

    private static JsonObject peopleObject(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonObject()) throw new IllegalArgumentException("Invalid people object: " + key);
        return value.getAsJsonObject();
    }

    private static String peopleText(JsonElement value) {
        if (value == null || value.isJsonNull()) return "";
        if (value.isJsonPrimitive()) return value.getAsString();
        if (!value.isJsonArray()) throw new IllegalArgumentException("Invalid people text");
        List<String> parts = new ArrayList<>();
        for (JsonElement part : value.getAsJsonArray()) {
            if (!part.isJsonPrimitive()) throw new IllegalArgumentException("Invalid people text array");
            if (!part.getAsString().isBlank()) parts.add(part.getAsString());
        }
        return String.join(" / ", parts);
    }

    private static List<CreditKind> creditKinds(String roles) {
        boolean cast = false, crew = false;
        String professions = MetadataPeople.plainText(roles).replaceAll("\\([^)]*\\)|（[^）]*）", "");
        for (String role : professions.split("/")) {
            switch (role.trim().toLowerCase(Locale.ROOT)) {
                case "演员", "配音", "actor", "actress", "voice actor" -> cast = true;
                case "", "未知", "不详", "unknown" -> { }
                default -> crew = true;
            }
        }
        if (cast && crew) return List.of(CreditKind.CAST, CreditKind.CREW);
        return List.of(cast ? CreditKind.CAST : crew ? CreditKind.CREW : CreditKind.UNKNOWN);
    }

    private static String peoplePortrait(JsonObject root) {
        JsonObject avatar = peopleObject(root, "avatar");
        return avatar == null ? "" : text(avatar, "large", "normal");
    }

    private static boolean peopleComplete(JsonObject root, int count, int cap) {
        if (count >= cap) return false;
        for (String key : List.of("has_more", "hasMore", "more", "next", "next_start")) {
            JsonElement value = root.get(key);
            if (value != null && !value.isJsonNull() && !"false".equalsIgnoreCase(peopleText(value))
                    && !"0".equals(peopleText(value)) && !peopleText(value).isEmpty()) return false;
        }
        if (root.has("start") && !"0".equals(text(root, "start"))) return false;
        String total = text(root, "total");
        return total.matches("[0-9]+") && Long.parseLong(total) == count;
    }

    @Override public DetailMetadata detail(Resource resource, Identity identity, String language) {
        if (identity == null || identity.source() != Source.DOUBAN) return null;
        Candidate fallback = findCandidate(identity.id());
        return parseDetail(service.loadDoubanMetadataAbstract(identity.id()), identity.id(), fallback);
    }

    public String backdrop(Resource resource, Identity identity, String language) {
        if (availability(resource) != Availability.AVAILABLE || identity == null || identity.source() != Source.DOUBAN
                || !validId(identity.id()) || identity.type() != MediaType.MOVIE && identity.type() != MediaType.TV) return "";
        try {
            return PersonalRecommendationService.Photos.backdrop(
                    service.loadDoubanMetadataPhotos(identity.id(), identity.type() == MediaType.TV), identity.id());
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    @Override public List<String> photos(Resource resource, Identity identity, String language) {
        if (availability(resource) != Availability.AVAILABLE || identity == null || identity.source() != Source.DOUBAN
                || identity.type() == MediaType.UNKNOWN || !validId(identity.id())) return List.of();
        return PersonalRecommendationService.Photos.parse(
                service.loadDoubanMetadataPhotos(identity.id(), identity.type() == MediaType.TV), identity.id());
    }

    @Override public Page comments(Resource resource, Identity identity, Kind kind, int offset, String language) throws Exception {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Comments cancelled");
        if (availability(resource) != Availability.AVAILABLE || identity == null || identity.source() != Source.DOUBAN
                || identity.type() != MediaType.MOVIE && identity.type() != MediaType.TV || !validId(identity.id()))
            throw new IllegalArgumentException("Comments require a confirmed Douban subject");
        String body = service.loadDoubanMetadataComments(identity.id(), identity.type() == MediaType.TV, kind, offset);
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Comments cancelled");
        try { return parseComments(body, identity.id(), kind, offset); }
        catch (RuntimeException e) { throw new java.io.IOException("Invalid Douban comments response", e); }
    }

    public static Page parseComments(String body, String expectedId, Kind kind, int offset) {
        return PersonalRecommendationService.Comments.parse(body, expectedId, kind, offset);
    }

    public static List<Candidate> parseCandidates(String body) {
        List<Candidate> candidates = new ArrayList<>();
        if (body == null || body.isBlank()) return candidates;
        try {
            JsonElement root = JsonParser.parseString(body);
            JsonArray items = candidateItems(root);
            if (items == null) return candidates;
            for (JsonElement item : items) {
                JsonObject object = candidateObject(item);
                if (object == null) continue;
                String id = text(object, "id");
                String title = text(object, "title", "name");
                if (!validId(id) || title.isEmpty()) continue;
                double value = rating(object);
                Rating rating = Double.isFinite(value) && value > 0 && value <= 10 ? new Rating(Source.DOUBAN, value, 10) : null;
                candidates.add(new Candidate(new Identity(Source.DOUBAN, mediaType(object), id), title,
                        year(text(object, "year", "release_year", "sub_title", "card_subtitle")), poster(object),
                        text(object, "sub_title", "card_subtitle"), text(object, "summary", "intro", "description"), rating));
            }
        } catch (RuntimeException ignored) {
            return new ArrayList<>();
        }
        return candidates;
    }

    public static DetailMetadata parseDetail(String body, Candidate fallback) {
        return parseDetail(body, fallback == null ? null : fallback.identity().id(), fallback);
    }

    public static DetailMetadata parseDetail(String body, String expectedId, Candidate fallback) {
        if (body == null || body.isBlank()) return fallback == null ? null : candidateMetadata(fallback);
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) return fallback == null ? null : candidateMetadata(fallback);
            JsonObject object = root.getAsJsonObject();
            if (isRejected(object)) return fallback == null ? null : candidateMetadata(fallback);
            JsonObject subject = object.has("subject") && object.get("subject").isJsonObject()
                    ? object.getAsJsonObject("subject") : object;
            String id = text(subject, "id");
            if (expectedId != null && !expectedId.isEmpty() && !id.isEmpty() && !expectedId.equals(id)) return null;
            if (id.isEmpty() && fallback == null) return null;
            String title = text(subject, "title", "name");
            String image = poster(subject);
            int year = year(text(subject, "year", "release_year", "sub_title", "card_subtitle"));
            double value = rating(subject);
            String summary = text(subject, "summary", "intro", "description");
            String candidateTitle = fallback == null ? "" : fallback.title();
            String candidatePoster = fallback == null ? "" : fallback.poster();
            int candidateYear = fallback == null ? 0 : fallback.year();
            Rating rating = value > 0 ? new Rating(Source.DOUBAN, value, 10) : null;
            DetailMetadata metadata = new DetailMetadata(first(title, candidateTitle), summary,
                    first(image, candidatePoster), "", year == 0 ? candidateYear : year, "", "", "", "", rating);
            return usable(metadata) ? metadata : (fallback == null ? null : candidateMetadata(fallback));
        } catch (RuntimeException ignored) {
            return fallback == null ? null : candidateMetadata(fallback);
        }
    }

    private void rememberCandidates(List<Candidate> candidates) {
        if (candidates == null || candidates.isEmpty()) return;
        for (Candidate candidate : candidates) {
            if (candidate == null || candidate.identity().source() != Source.DOUBAN) continue;
            synchronized (candidateSnapshots) {
                candidateSnapshots.put(candidate.identity().id(), candidate);
            }
            service.saveDoubanMetadataCandidateSnapshot(candidate.identity().id(), encodeCandidate(candidate));
        }
    }

    private Candidate findCandidate(String id) {
        if (id == null || !validId(id)) return null;
        synchronized (candidateSnapshots) {
            Candidate cached = candidateSnapshots.get(id);
            if (cached != null) return cached;
        }
        Candidate persisted = decodeCandidate(service.loadDoubanMetadataCandidateSnapshot(id), id);
        if (persisted != null) {
            synchronized (candidateSnapshots) {
                candidateSnapshots.put(id, persisted);
            }
        }
        return persisted;
    }

    private static String encodeCandidate(Candidate candidate) {
        JsonObject object = new JsonObject();
        object.addProperty("id", candidate.identity().id());
        object.addProperty("type", candidate.identity().type().name());
        object.addProperty("title", candidate.title());
        object.addProperty("year", candidate.year());
        object.addProperty("poster", candidate.poster());
        return object.toString();
    }

    private static Candidate decodeCandidate(String json, String expectedId) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) return null;
            JsonObject object = root.getAsJsonObject();
            String id = text(object, "id");
            String title = text(object, "title");
            if (!validId(id) || !expectedId.equals(id) || title.isEmpty()) return null;
            MediaType type = MediaType.UNKNOWN;
            String rawType = text(object, "type");
            if (!rawType.isEmpty()) {
                try { type = MediaType.valueOf(rawType); } catch (IllegalArgumentException ignored) {}
            }
            int year = (int) number(object, "year");
            String poster = text(object, "poster");
            return new Candidate(new Identity(Source.DOUBAN, type, id), title, year, poster);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static DetailMetadata candidateMetadata(Candidate candidate) {
        return new DetailMetadata(candidate.title(), "", candidate.poster(), "", candidate.year(), "", "", "", "", null);
    }

    private static JsonArray candidateItems(JsonElement root) {
        if (root == null || root.isJsonNull()) return null;
        if (root.isJsonArray()) return root.getAsJsonArray();
        if (!root.isJsonObject()) return null;
        JsonObject object = root.getAsJsonObject();
        if (array(object, "smart_box") != null) return array(object, "smart_box");
        JsonElement subjects = object.get("subjects");
        if (subjects != null && subjects.isJsonArray()) return subjects.getAsJsonArray();
        if (subjects != null && subjects.isJsonObject() && array(subjects.getAsJsonObject(), "items") != null) return array(subjects.getAsJsonObject(), "items");
        return array(object, "items");
    }

    private static JsonObject candidateObject(JsonElement item) {
        if (item == null || !item.isJsonObject()) return null;
        JsonObject object = item.getAsJsonObject();
        if ("subject".equals(text(object, "layout"))) {
            JsonElement target = object.get("target");
            if (target != null && target.isJsonObject()) return target.getAsJsonObject();
        } else if (!text(object, "layout").isEmpty()) return null;
        return object;
    }

    private static MediaType mediaType(JsonObject object) {
        try {
            if (Integer.parseInt(text(object, "episode")) > 0) return MediaType.TV;
        } catch (NumberFormatException ignored) {
        }
        String type = text(object, "type", "subtype").toLowerCase(Locale.ROOT);
        if (type.equals("tv") || type.contains("series") || type.contains("电视剧") || type.contains("剧集") || type.equals("tv_show")) return MediaType.TV;
        if (type.equals("movie") || type.contains("电影") || type.equals("film")) return MediaType.MOVIE;
        return MediaType.UNKNOWN;
    }

    private static String poster(JsonObject object) {
        String value = text(object, "img", "cover_url", "cover");
        if (!value.isEmpty()) return value;
        JsonElement pic = object.get("pic");
        if (pic != null && pic.isJsonObject()) return text(pic.getAsJsonObject(), "large", "normal", "url");
        return "";
    }

    private static double rating(JsonObject object) {
        JsonElement raw = object.get("rating");
        if (raw != null && raw.isJsonObject()) return number(raw.getAsJsonObject(), "value", "average", "rating");
        return number(object, "rate", "rating");
    }

    private static boolean isRejected(JsonObject object) {
        if (isNonZeroStatus(object.get("r"))) return true;
        if (isNonZeroStatus(object.get("code"))) return true;
        String message = text(object, "msg").toLowerCase(Locale.ROOT);
        return message.contains("forbidden") || message.contains("login") || message.contains("访问太频繁") || message.contains("请求太频繁");
    }

    private static boolean isNonZeroStatus(JsonElement status) {
        if (status == null || status.isJsonNull()) return false;
        try {
            return status.getAsInt() != 0;
        } catch (RuntimeException ignored) {
            try {
                String value = status.getAsString().trim();
                return !value.isEmpty() && !"0".equals(value);
            } catch (RuntimeException ignoredAgain) {
                return true;
            }
        }
    }

    private static boolean validId(String id) { return id.matches("[1-9][0-9]{0,17}"); }
    private static boolean usable(DetailMetadata value) { return !value.title().isEmpty() || !value.overview().isEmpty() || !value.poster().isEmpty() || value.year() > 0 || value.rating() != null; }
    private static String first(String value, String fallback) { return value.isEmpty() ? fallback : value; }
    private static String text(JsonObject object, String... keys) {
        for (String key : keys) {
            JsonElement value = object.get(key);
            if (value == null || value.isJsonNull() || !value.isJsonPrimitive()) continue;
            String text = value.getAsString().trim();
            if (!text.isEmpty()) return text;
        }
        return "";
    }
    private static double number(JsonObject object, String... keys) {
        try { return Double.parseDouble(text(object, keys)); } catch (RuntimeException ignored) { return 0; }
    }
    private static int year(String value) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(18[0-9]{2}|19[0-9]{2}|20[0-9]{2}|21[0-9]{2}|2200)").matcher(value);
        if (!matcher.find()) return 0;
        try { return Integer.parseInt(matcher.group(1)); } catch (RuntimeException ignored) { return 0; }
    }
    private static JsonArray array(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonArray() ? value.getAsJsonArray() : null;
    }
}
