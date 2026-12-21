package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.MetadataPeople.BiographyAttribution;
import com.fongmi.android.tv.metadata.MetadataPeople.EntityKind;
import com.fongmi.android.tv.metadata.MetadataPeople.Person;
import com.fongmi.android.tv.service.WikidataService;
import java.io.IOException;
import java.io.InterruptedIOException;

public final class MetadataPeopleEnrichment {
    private static final String LICENSE = "https://creativecommons.org/licenses/by-sa/4.0/";
    @FunctionalInterface interface Resolver {
        WikidataService.Entity resolve(MetadataPeople.Ref ref, String language) throws IOException;
    }
    private MetadataPeopleEnrichment() {}

    public static Person fill(Person person, String language) {
        return fill(person, language, MetadataPreferences.isEnabled(), MetadataPreferences.isWikidataEnabled(), WikidataService::resolve);
    }

    static Person fill(Person person, String language, boolean totalEnabled, boolean wikidataEnabled, Resolver resolver) {
        if (person == null || !person.biography().isEmpty() || person.ref().kind() != EntityKind.PERSON
                || !totalEnabled || !wikidataEnabled || Thread.currentThread().isInterrupted()) return person;
        WikidataService.Entity entity;
        try { entity = resolver.resolve(person.ref(), language); }
        catch (InterruptedIOException cancelled) { Thread.currentThread().interrupt(); return person; }
        catch (IOException | RuntimeException failure) { return person; }
        if (Thread.currentThread().isInterrupted() || entity == null || entity.article() == null) return person;
        WikidataService.Article article = entity.article();
        String biography = MetadataPeople.plainText(article.text());
        if (biography.isEmpty() || !LICENSE.equals(article.licenseUrl())) return person;
        BiographyAttribution attribution = new BiographyAttribution("Wikipedia", article.language(), article.url(), article.licenseUrl(), article.modified());
        if (attribution.url().isEmpty() || Thread.currentThread().isInterrupted()) return person;
        String name = person.name().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        return new Person(person.ref(), name, article.text(), person.attributes(), person.portrait(), attribution);
    }
}
