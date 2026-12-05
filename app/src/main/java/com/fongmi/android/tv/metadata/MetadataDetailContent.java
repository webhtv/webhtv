package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.bean.TmdbPerson;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

public record MetadataDetailContent(List<String> photos, List<MetadataPeople.Credit> credits,
                                    List<MetadataComments.Entry> comments, boolean commentsAvailable) {
    public static final MetadataDetailContent EMPTY = new MetadataDetailContent(List.of(), List.of(), List.of(), false);

    public MetadataDetailContent {
        photos = photos == null ? List.of() : List.copyOf(photos);
        credits = credits == null ? List.of() : List.copyOf(credits);
        comments = comments == null ? List.of() : List.copyOf(comments);
    }

    public List<String> mergePhotos(List<String> nativePhotos) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (nativePhotos != null) result.addAll(nativePhotos);
        result.addAll(photos);
        return List.copyOf(result);
    }

    public List<TmdbPerson> mergeCast(List<TmdbPerson> nativePeople) { return mergePeople(nativePeople, false); }
    public List<TmdbPerson> mergeCrew(List<TmdbPerson> nativePeople) { return mergePeople(nativePeople, true); }

    private List<TmdbPerson> mergePeople(List<TmdbPerson> nativePeople, boolean crew) {
        LinkedHashMap<MetadataPeople.Ref, TmdbPerson> result = new LinkedHashMap<>();
        List<TmdbPerson> unidentified = new ArrayList<>();
        if (nativePeople != null) for (TmdbPerson person : nativePeople) {
            MetadataPeople.Ref ref = person.getMetadataRef();
            if (ref == null && person.getPersonId() > 0)
                ref = new MetadataPeople.Ref(Source.TMDB, String.valueOf(person.getPersonId()), MetadataPeople.EntityKind.PERSON);
            if (ref == null) unidentified.add(person);
            else result.putIfAbsent(ref, person);
        }
        for (MetadataPeople.Credit credit : credits) {
            if (credit.creditKind() != (crew ? MetadataPeople.CreditKind.CREW : MetadataPeople.CreditKind.CAST)) continue;
            result.putIfAbsent(credit.ref(), new TmdbPerson(credit));
        }
        List<TmdbPerson> merged = new ArrayList<>(result.values());
        merged.addAll(unidentified);
        return List.copyOf(merged);
    }

    public static MetadataDetailContent load(MetadataRepository repository, DetailMetadata.Resource resource,
                                             DetailMetadata.Query query, DetailMetadata tmdb) {
        List<String> photos = repository.resolvePhotos(resource, query, tmdb);
        List<MetadataPeople.Credit> credits = new ArrayList<>();
        for (Source source : repository.peopleSources(resource)) {
            if (Thread.currentThread().isInterrupted()) return EMPTY;
            MetadataPeople.Scope scope = null;
            try {
                scope = repository.resolvePeopleScope(resource, source, query);
                if (scope != null) {
                    List<MetadataPeople.Credit> part = repository.people(scope, query.language());
                    if (part != null && repository.peopleCurrent(scope)) credits.addAll(part);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return EMPTY;
            } catch (Exception unavailable) {
                // A missing source must not hide native rows or another source.
            } finally {
                if (scope != null) repository.invalidatePeople(scope);
            }
        }
        if (Thread.currentThread().isInterrupted()) return EMPTY;
        boolean available = repository.commentsAvailable(resource);
        List<MetadataComments.Entry> comments = List.of();
        if (available) try {
            var identity = repository.resolveCommentsIdentity(resource, query);
            if (identity != null) {
                var page = repository.comments(resource, identity, MetadataComments.Kind.SHORT, 0, query.language());
                if (page != null) comments = page.entries();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return EMPTY;
        } catch (Exception unavailable) {
            // The inline link still offers the existing retry/pagination UI.
        }
        return new MetadataDetailContent(photos, credits, comments, available);
    }
}
