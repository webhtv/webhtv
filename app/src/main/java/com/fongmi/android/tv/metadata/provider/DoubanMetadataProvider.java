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

    private final PersonalRecommendationService service;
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

    @Override public DetailMetadata detail(Resource resource, Identity identity, String language) {
        if (identity == null || identity.source() != Source.DOUBAN) return null;
        Candidate fallback = findCandidate(identity.id());
        return parseDetail(service.loadDoubanMetadataAbstract(identity.id()), identity.id(), fallback);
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
                candidates.add(new Candidate(new Identity(Source.DOUBAN, mediaType(object), id), title,
                        year(text(object, "year", "release_year", "sub_title", "card_subtitle")), poster(object)));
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
