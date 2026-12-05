package com.fongmi.android.tv.metadata;

import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;

public class MetadataMatchDialogTest {
    private String dialog() throws Exception {
        Path root = Files.isDirectory(Path.of("app/src")) ? Path.of("app/src") : Path.of("src");
        return Files.readString(root.resolve("main/java/com/fongmi/android/tv/ui/dialog/MetadataMatchDialog.java"));
    }

    private String section(String code, String from, String to) {
        return code.substring(code.indexOf(from), code.indexOf(to, code.indexOf(from)));
    }

    @Test public void switchingRestoresStateWithoutSearchingOrCancelling() throws Exception {
        String select = section(dialog(), "private void select(", "private void search()");
        assertTrue(select.contains("state.get(source)"));
        assertTrue(select.contains("binding.query.setText"));
        assertFalse(select.contains("cancelSearch()"));
        assertFalse(select.contains("search();"));
        assertTrue(select.contains("current()"));
        assertTrue(select.contains("repository.availability(resource, source)"));
    }

    @Test public void cardsRestoreImagesAndOptionalDetailsInExistingLayout() throws Exception {
        String code = dialog();
        String bind = code.substring(code.indexOf("void bind(Candidate candidate)"));
        assertTrue(bind.contains("ImgUtil.load(candidate.title(), candidate.poster(), item.poster)"));
        assertTrue(bind.contains("candidate.subtitle()"));
        assertTrue(bind.contains("candidate.overview()"));
        assertTrue(bind.contains("candidate.rating() != null"));
        assertTrue(bind.contains("candidate.rating().value() > 0"));
        assertTrue(bind.contains("sourceName(candidate.identity().source())"));
        assertFalse(bind.contains("item.poster.setVisibility(View.GONE)"));
        assertTrue(code.contains("AdapterTmdbItemBinding.inflate"));
    }

    @Test public void summaryOwnsOverviewAndNativeSubtitleAvoidsDuplicateRating() throws Exception {
        String code = dialog();
        String bind = code.substring(code.indexOf("void bind(Candidate candidate)"));
        assertTrue(bind.contains("String metadata = candidate.subtitle();"));
        assertTrue(bind.contains("if (metadata.isEmpty())"));
        assertTrue(bind.contains("!metadata.contains(year)"));
        assertTrue(bind.contains("!metadata.contains(type)"));
        assertTrue(bind.contains("!metadata.contains(sourceLabel)"));
        assertTrue(bind.contains("!metadata.contains(rating)"));
        assertTrue(bind.contains("!metadata.contains(localRating)"));
        assertTrue(bind.contains("String overview = candidate.overview();"));
        assertTrue(bind.contains("item.subtitle.setText(metadata);"));
        assertTrue(bind.contains("item.overview.setText(overview);"));
        assertFalse(bind.contains("String overview = candidate.subtitle();"));
        assertFalse(bind.contains("overview +="));
    }

    @Test public void pinAndNativeRoutingRemainGuardedAndOrdered() throws Exception {
        String code = dialog();
        String choose = section(code, "private void choose(", "private void reset()");
        assertTrue(choose.contains("if (!current())"));
        assertTrue(choose.contains("repository.pin(resource, candidate.identity())"));
        assertTrue(choose.indexOf("repository.pin(") < choose.indexOf("applyNativeMatch.test(candidate)"));
        assertTrue(choose.contains("dismiss(); changed.run();"));
        assertTrue(code.contains("requestedSource == Source.TMDB && applyNativeMatch != null ? MediaType.UNKNOWN"));
        assertTrue(code.contains("resource.equals(MetadataAccess.currentResource(resource.siteKey(), resource.vodId()))"));
    }

    @Test public void completionCachesOnlyItsTokenAndRendersOnlySelectedSource() throws Exception {
        String search = section(dialog(), "private void search()", "private void choose(");
        assertTrue(search.contains("state.complete(requestedSource, token, finalResults, searchFailed)"));
        assertTrue(search.contains("source != requestedSource"));
        assertTrue(search.contains("repository.availability(resource, requestedSource)"));
        assertTrue(search.contains("!current()"));
        assertTrue(search.contains("!dialog.isShowing()"));
    }
}
