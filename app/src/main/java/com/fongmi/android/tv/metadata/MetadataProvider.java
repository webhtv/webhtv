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
