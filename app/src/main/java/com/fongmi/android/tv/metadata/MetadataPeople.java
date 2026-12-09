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

    public enum CreditKind { CAST, CREW, UNKNOWN }

    public record Credit(Ref ref, String name, String role, String portrait, CreditKind creditKind) {
        public Credit(Ref ref, String name, String role, String portrait) {
            this(ref, name, role, portrait, CreditKind.UNKNOWN);
        }

        public Credit {
            Objects.requireNonNull(ref);
            creditKind = creditKind == null ? CreditKind.UNKNOWN : creditKind;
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

    public record BiographyAttribution(String source, String language, String url, String licenseUrl, boolean modified) {
        private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}(?:-[A-Z][a-z]{3})?(?:-[A-Z]{2}|-[0-9]{3})?");
        private static final String LICENSE = "https://creativecommons.org/licenses/by-sa/4.0/";

        public BiographyAttribution {
            source = "Wikipedia".equals(source) ? source : "";
            language = language == null ? "" : language;
            url = safeArticleUrl(url, language) ? url : "";
            licenseUrl = LICENSE.equals(licenseUrl) ? licenseUrl : "";
            if (source.isEmpty() || language.isEmpty() || url.isEmpty() || licenseUrl.isEmpty()) {
                source = ""; language = ""; url = ""; licenseUrl = ""; modified = false;
            }
        }

        private static boolean safeArticleUrl(String value, String language) {
            if (value == null || language == null || !LANGUAGE.matcher(language).matches()) return false;
            try {
                URI uri = URI.create(value);
                String hostLanguage = language.split("-", 2)[0].toLowerCase(java.util.Locale.ROOT);
                return "https".equals(uri.getScheme()) && (hostLanguage + ".wikipedia.org").equals(uri.getHost())
                        && uri.getUserInfo() == null && uri.getPort() == -1 && uri.getQuery() == null && uri.getFragment() == null
                        && uri.getPath() != null && uri.getPath().startsWith("/wiki/") && uri.getPath().length() > 6;
            } catch (IllegalArgumentException invalid) { return false; }
        }
    }

    public record Person(Ref ref, String name, String biography, List<Attribute> attributes, String portrait, BiographyAttribution biographyAttribution) {
        public Person(Ref ref, String name, String biography, List<Attribute> attributes, String portrait) {
            this(ref, name, biography, attributes, portrait, null);
        }
        public Person {
            Objects.requireNonNull(ref);
            name = plainText(name);
            biography = plainText(biography);
            attributes = attributes == null ? List.of() : List.copyOf(attributes);
            portrait = image(portrait);
            if (biographyAttribution != null && (biography.isEmpty() || biographyAttribution.url().isEmpty())) biographyAttribution = null;
        }
    }

    public record Work(Source source, String id, String nativeType, String title, String originalTitle,
                       int year, String poster, String role, String participation) {
        public Work(Source source, String id, String nativeType, String title, String originalTitle,
                    int year, String poster, String role) {
            this(source, id, nativeType, title, originalTitle, year, poster, role, source == Source.DOUBAN ? role : "");
        }

        public Work {
            Objects.requireNonNull(source);
            id = validId(id);
            nativeType = plainText(nativeType);
            title = plainText(title);
            originalTitle = plainText(originalTitle);
            year = year >= 1800 && year <= 2200 ? year : 0;
            poster = image(poster);
            role = plainText(role);
            participation = plainText(participation);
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
