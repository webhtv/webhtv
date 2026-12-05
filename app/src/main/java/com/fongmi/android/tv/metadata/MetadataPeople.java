package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;

import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

public final class MetadataPeople {
    public enum EntityKind { PERSON, COMPANY, GROUP, UNKNOWN }

    private static final Pattern ACTIVE_HTML = Pattern.compile("(?is)<(script|style|iframe|object)\\b[^>]*>.*?(?:</\\1\\s*>|$)");
    private static final Pattern BREAKS = Pattern.compile("(?i)<(?:br\\b[^>]*|/?(?:p|div|li|h[1-6]|tr|blockquote)\\b[^>]*)>");

    private MetadataPeople() {}

    public record Ref(Source source, String id, EntityKind kind) {
        public Ref {
            Objects.requireNonNull(source);
            Objects.requireNonNull(kind);
            id = validId(id);
        }

        public URI safeExternalUri() {
            return URI.create(switch (source) {
                case TMDB -> "https://www.themoviedb.org/person/";
                case DOUBAN -> "https://movie.douban.com/celebrity/";
                case BANGUMI -> "https://bgm.tv/person/";
            } + id);
        }
    }

    public record Credit(Ref ref, String name, String role, String portrait) {
        public Credit {
            Objects.requireNonNull(ref);
            name = plainText(name);
            role = plainText(role);
            portrait = image(portrait);
        }
    }

    public record Attribute(String label, String value) {
        public Attribute {
            label = plainText(label);
            value = plainText(value);
        }
    }

    public record Person(Ref ref, String name, String biography, List<Attribute> attributes, String portrait) {
        public Person {
            Objects.requireNonNull(ref);
            name = plainText(name);
            biography = plainText(biography);
            attributes = attributes == null ? List.of() : List.copyOf(attributes);
            portrait = image(portrait);
        }
    }

    public record Work(Source source, String id, String nativeType, String title, String originalTitle,
                       int year, String poster, String role) {
        public Work {
            Objects.requireNonNull(source);
            id = validId(id);
            nativeType = plainText(nativeType);
            title = plainText(title);
            originalTitle = plainText(originalTitle);
            year = year >= 1800 && year <= 2200 ? year : 0;
            poster = image(poster);
            role = plainText(role);
        }
    }

    public record Photos(List<String> items, boolean complete) {
        public Photos {
            java.util.Set<String> normalized = new java.util.LinkedHashSet<>();
            if (items != null) for (String item : items) {
                String url = image(item);
                if (!url.isEmpty()) normalized.add(url);
            }
            items = List.copyOf(normalized);
        }
    }

    public record Works(List<Work> items, boolean complete) {
        public Works { items = items == null ? List.of() : List.copyOf(items); }
    }

    public record Scope(Resource resource, Identity subject, long token) {}

    public static String plainText(String value) {
        if (value == null || value.isEmpty()) return "";
        String text = ACTIVE_HTML.matcher(value).replaceAll(" ").replace("\r\n", "\n").replace('\r', '\n');
        text = BREAKS.matcher(text).replaceAll("\n");
        StringBuilder result = new StringBuilder();
        for (String line : text.split("\n")) {
            String clean = MetadataComments.plainText(line);
            if (clean.isEmpty()) continue;
            if (result.length() > 0) result.append('\n');
            result.append(clean);
        }
        return result.toString();
    }

    private static String validId(String value) {
        String id = DetailMetadata.text(value);
        if (!id.matches("[1-9][0-9]{0,17}")) throw new IllegalArgumentException("Invalid people ID");
        return id;
    }

    private static String image(String value) {
        List<String> photos = DetailMetadata.normalizePhotos(value == null ? List.of() : List.of(value));
        return photos.isEmpty() ? "" : photos.get(0);
    }
}
