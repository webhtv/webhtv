package com.fongmi.android.tv.metadata;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.metadata.DetailMetadata.Identity;
import com.fongmi.android.tv.metadata.DetailMetadata.Rating;
import com.fongmi.android.tv.metadata.DetailMetadata.RatingSource;
import com.fongmi.android.tv.service.OmdbService;
import com.fongmi.android.tv.service.WikidataService;
import java.util.concurrent.CancellationException;

public final class MetadataImdbRating {
    private MetadataImdbRating() {}
    private static boolean validId(String id) { return id != null && id.matches("tt[0-9]{7,10}"); }
    private static boolean validKey(String key) { return key != null && key.matches("[A-Za-z0-9]{1,64}"); }
    interface Bridge { String resolve(Identity identity, String language) throws Exception; }
    interface Fetch { Double rating(String id, String key) throws Exception; }
    public static Rating resolve(Identity identity, String language, String trustedImdbId) {
        return resolve(identity, language, trustedImdbId, TmdbConfig.effectiveCurrent().getOmdbApiKey(),
                (id, lang) -> { var entity = WikidataService.resolve(id, lang); return entity == null ? "" : entity.imdbId(); },
                (id, key) -> OmdbService.rating(OmdbService.fetch(id, key)));
    }
    static Rating resolve(Identity identity, String language, String trustedImdbId, String key, Bridge bridge, Fetch fetch) {
        if (!MetadataPreferences.isImdbEnabled()) return null;
        if (!validKey(key)) return null;
        long revision = MetadataPreferences.policyRevision();
        try {
            String id = trustedImdbId;
            if (!validId(id)) {
                if (identity == null || !MetadataPreferences.isWikidataEnabled()) return null;
                id = bridge.resolve(identity, language);
            }
            if (revision != MetadataPreferences.policyRevision() || !MetadataPreferences.isImdbEnabled()) return null;
            if (!validId(id)) return null;
            Double score = fetch.rating(id, key);
            if (Thread.currentThread().isInterrupted() || revision != MetadataPreferences.policyRevision()) return null;
            return score == null ? null : new Rating(RatingSource.IMDB, score, 10);
        } catch (CancellationException e) { throw e; }
        catch (Exception e) { return null; }
    }
}
