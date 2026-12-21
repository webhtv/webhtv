package com.fongmi.android.tv.metadata;

import com.fongmi.android.tv.metadata.DetailMetadata.Availability;
import com.fongmi.android.tv.metadata.DetailMetadata.Candidate;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;

import java.util.List;

public interface MetadataProvider {
    Source source();

    default Availability availability(Resource resource) { return Availability.AVAILABLE; }

    List<Candidate> search(Resource resource, Query query) throws Exception;

    default List<Candidate> searchComments(Resource resource, Query query) throws Exception {
        return search(resource, query);
    }

    default List<Candidate> searchPeople(Resource resource, Query query) throws Exception {
        return search(resource, query);
    }

    default List<MetadataPeople.Credit> people(Resource resource, Identity identity, String language) throws Exception {
        throw new UnsupportedOperationException("People are not supported");
    }

    default MetadataPeople.Person person(Resource resource, MetadataPeople.Ref ref, String language) throws Exception {
        throw new UnsupportedOperationException("People are not supported");
    }

    default MetadataPeople.Photos personPhotos(Resource resource, MetadataPeople.Ref ref, String language) throws Exception {
        throw new UnsupportedOperationException("People are not supported");
    }

    default MetadataPeople.Works personWorks(Resource resource, MetadataPeople.Ref ref, String language) throws Exception {
        throw new UnsupportedOperationException("People are not supported");
    }

    // Returns null if no trustworthy display data could be resolved for this identity.
    DetailMetadata detail(Resource resource, Identity identity, String language) throws Exception;

    default MetadataComments.Page comments(Resource resource, Identity identity, MetadataComments.Kind kind,
                                           int offset, String language) throws Exception {
        throw new UnsupportedOperationException("Comments are not supported");
    }

    default List<String> photos(Resource resource, Identity identity, String language) throws Exception {
        return List.of();
    }
}
