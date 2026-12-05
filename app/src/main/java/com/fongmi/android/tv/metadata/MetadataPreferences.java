package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.MediaType;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.github.catvod.utils.Prefers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.atomic.AtomicLong;

public final class MetadataPreferences implements MetadataRepository.Bindings {
    private static final String ENABLED = "detail_external_metadata";
    private static final String BINDING_PREFIX = "detail_metadata_binding_v1_";
    private static final AtomicLong POLICY_REVISION = new AtomicLong();

    public static boolean isEnabled() { return Prefers.getBoolean(ENABLED, true); }
    public static void setEnabled(boolean enabled) { setPolicy(ENABLED, enabled); }
    public static boolean isSourceEnabled(Source source) { return Prefers.getBoolean(sourceKey(source), true); }
    public static void setSourceEnabled(Source source, boolean enabled) { setPolicy(sourceKey(source), enabled); }
    public static boolean isImdbEnabled() { return isEnabled() && Prefers.getBoolean("detail_metadata_imdb", true); }
    public static void setImdbEnabled(boolean enabled) { setPolicy("detail_metadata_imdb", enabled); }
    public static boolean isWikidataEnabled() { return isEnabled() && Prefers.getBoolean("detail_metadata_wikidata", true); }
    public static void setWikidataEnabled(boolean enabled) { setPolicy("detail_metadata_wikidata", enabled); }
    public static long policyRevision() { return POLICY_REVISION.get(); }

    public static MetadataFieldRules fieldRules() {
        return MetadataFieldRules.fromJson(Prefers.getString("detail_metadata_fields_v1"));
    }

    public static synchronized void setFieldRules(MetadataFieldRules rules) {
        if (rules == null || rules.equals(fieldRules())) return;
        Prefers.put("detail_metadata_fields_v1", rules.toJson());
        POLICY_REVISION.incrementAndGet();
    }

    public static void resetFieldRules() { setFieldRules(MetadataFieldRules.defaults()); }

    private static synchronized void setPolicy(String key, boolean enabled) {
        if (Prefers.getBoolean(key, true) == enabled) return;
        Prefers.put(key, enabled);
        POLICY_REVISION.incrementAndGet();
    }

    @Override public Identity get(Resource resource) {
        if (resource == null || !resource.valid()) return null;
        String[] fields = Prefers.getString(bindingKey(resource)).split(":", -1);
        if (fields.length != 3) return null;
        try {
            return new Identity(Source.valueOf(fields[0]), MediaType.valueOf(fields[1]), fields[2]);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @Override public void put(Resource resource, Identity identity) {
        if (resource == null || !resource.valid() || identity == null) return;
        Prefers.put(bindingKey(resource), identity.source().name() + ":" + identity.type().name() + ":" + identity.id());
    }

    @Override public void clear(Resource resource) {
        if (resource != null && resource.valid()) Prefers.remove(bindingKey(resource));
    }

    private static String sourceKey(Source source) { return ENABLED + "_" + source.name(); }

    private static String bindingKey(Resource resource) {
        String value = segment(resource.configKey()) + segment(resource.siteKey()) + segment(resource.vodId());
        try {
            return BINDING_PREFIX + hex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) text.append(Character.forDigit((value & 0xff) >>> 4, 16)).append(Character.forDigit(value & 0xf, 16));
        return text.toString();
    }

    private static String segment(String value) { return value.length() + ":" + value; }
}
