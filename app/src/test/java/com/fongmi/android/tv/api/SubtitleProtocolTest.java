package com.fongmi.android.tv.api;

import com.fongmi.android.tv.bean.SubtitleSearchPage;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.util.List;

import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.MediaType;
import okhttp3.ResponseBody;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = SubtitleProtocolTest.TestApp.class)
public class SubtitleProtocolTest {

    public static class TestApp extends com.fongmi.android.tv.App {
        @Override public void onCreate() { }
    }

    private static final String LOCAL_TOKEN = "local-test-token";
    private static final Option subdl = new Option(Service.SUBDL, true, LOCAL_TOKEN);
    private static final Option opensubtitles = new Option(Service.OPENSUBTITLES, true, LOCAL_TOKEN);
    private static final Option subsource = new Option(Service.SUBSOURCE, true, LOCAL_TOKEN);

    @Test
    public void parsesEpisodeQueryAndFormatsProviderParameters() {
        SubtitleQuery query = SubtitleQuery.from("示例剧 S2E3");

        assertEquals("示例剧", query.title());
        assertEquals("2", query.season());
        assertEquals("3", query.episode());
        assertEquals("示例剧 S02E03", SubtitleServiceSource.xunleiSearch(query).request().url().queryParameter("name"));
        assertEquals("2", SubtitleServiceSource.subdlSearch(subdl, query).request().url().queryParameter("season_number"));
        assertEquals("3", SubtitleServiceSource.openSubtitlesSearch(opensubtitles, query).request().url().queryParameter("episode_number"));
        assertTrue(SubtitleServiceSource.subtitleDbSearch(query, 30, "zh,zt").request().url().encodedPath().endsWith("/season/2/episode/3"));
    }

    @Test
    public void buildsNineSourceRequestsAndParsesPrimaryAndSecondaryResults() throws Exception {
        SubtitleRequest<SubtitleSearchPage> shooter = SubtitleServiceSource.shooterSearch("Example");
        assertEquals("POST", shooter.request().method());
        assertEquals(1, shooter.parser().parse(response(shooter.request(), "[{\"Desc\":\"Example\",\"Files\":[{\"Link\":\"https://files.example/sub.srt\",\"Ext\":\"srt\"}]}]")).getItems().size());

        SubtitleRequest<SubtitleSearchPage> xunlei = SubtitleServiceSource.xunleiSearch(SubtitleQuery.from("Example S01E02"));
        assertEquals("Example S01E02", xunlei.request().url().queryParameter("name"));
        assertEquals(1, xunlei.parser().parse(response(xunlei.request(), "{\"code\":\"0\",\"data\":[{\"name\":\"episode.srt\",\"url\":\"/srt/1\",\"languages\":[\"Chinese\"]}]}")).getItems().size());

        SubtitleRequest<SubtitleSearchPage> subdlRequest = SubtitleServiceSource.subdlSearch(subdl, new SubtitleQuery("Example", "", ""));
        assertEquals(LOCAL_TOKEN, subdlRequest.request().url().queryParameter("api_key"));
        assertEquals(1, subdlRequest.parser().parse(response(subdlRequest.request(), "{\"status\":true,\"subtitles\":[{\"url\":\"/subtitle/1.zip\",\"name\":\"Example\",\"language\":\"en\"}]}")).getItems().size());

        SubtitleRequest<SubtitleSearchPage> subtitleDb = SubtitleServiceSource.subtitleDbSearch(new SubtitleQuery("Example", "", ""), 30, "");
        SubtitleSearchPage page = subtitleDb.parser().parse(response(subtitleDb.request(), "{\"subtitles\":{\"total\":61,\"items\":[{\"release_name\":\"Example.srt\",\"format\":\"srt\",\"download_url\":\"/get/1\",\"language\":\"zh\"}]}}"));
        assertEquals(1, page.getItems().size());
        assertEquals(31, page.getNextOffset());

        SubtitleRequest<SubtitleRequest<SubtitleSearchPage>> gestdown = SubtitleServiceSource.gestdownLookup(SubtitleQuery.from("Example S01E02"));
        SubtitleRequest<SubtitleSearchPage> gestdownResults = gestdown.parser().parse(response(gestdown.request(), "{\"shows\":[{\"name\":\"Example\",\"id\":\"show-1\"}]}"));
        assertNotNull(gestdownResults);
        assertTrue(gestdownResults.request().url().encodedPath().contains("/subtitles/get/show-1/1/2/en"));
        assertEquals(1, gestdownResults.parser().parse(response(gestdownResults.request(), "{\"matchingSubtitles\":[{\"completed\":true,\"version\":\"WEB\",\"downloadUri\":\"/subtitles/download/1\"}]}")).getItems().size());

        SubtitleRequest<SubtitleRequest<SubtitleSearchPage>> subtis = SubtitleServiceSource.subtisLookup("Example");
        SubtitleRequest<SubtitleSearchPage> subtisResults = subtis.parser().parse(response(subtis.request(), "{\"results\":[{\"slug\":\"example-movie\",\"type\":\"movie\"}]}"));
        assertNotNull(subtisResults);
        assertEquals(1, subtisResults.parser().parse(response(subtisResults.request(), "{\"results\":[{\"subtitle\":{\"subtitle_file_name\":\"example.srt\",\"subtitle_link\":\"/v1/subtitle/link/1\"}}]}")).getItems().size());

        SubtitleRequest<SubtitleSearchPage> openSubtitles = SubtitleServiceSource.openSubtitlesSearch(opensubtitles, new SubtitleQuery("Example", "", ""));
        assertEquals(LOCAL_TOKEN, openSubtitles.request().header("Api-Key"));
        assertEquals(1, openSubtitles.parser().parse(response(openSubtitles.request(), "{\"data\":[{\"attributes\":{\"release\":\"Example\",\"language\":\"en\",\"files\":[{\"file_id\":7,\"file_name\":\"Example.srt\"}]}}]}")).getItems().size());

        SubtitleRequest<SubtitleRequest<SubtitleSearchPage>> subSource = SubtitleServiceSource.subSourceLookup(subsource, SubtitleQuery.from("Example S01E02"));
        assertEquals("1", subSource.request().url().queryParameter("season"));
        SubtitleRequest<SubtitleSearchPage> subSourceResults = subSource.parser().parse(response(subSource.request(), "{\"success\":true,\"data\":[{\"movieId\":\"movie-1\",\"type\":\"tvseries\"}]}"));
        assertNotNull(subSourceResults);
        SubtitleSearchPage subPage = subSourceResults.parser().parse(response(subSourceResults.request(), "{\"success\":true,\"data\":[{\"subtitleId\":\"sub-1\",\"releaseInfo\":[\"Example S01E02 1080p\"],\"language\":\"en\"},{\"subtitleId\":\"sub-2\",\"releaseInfo\":[\"Example S01E03 1080p\"]}]}"));
        assertEquals(1, subPage.getItems().size());
        assertEquals("SUBSOURCE", subPage.getItems().get(0).getService().name());

        SubtitleRequest<SubtitleSearchPage> assrt = AssrtSource.search(new Option(Service.ASSRT, true, LOCAL_TOKEN), "Example", 0).get(0);
        assertEquals(1, assrt.parser().parse(response(assrt.request(), "{\"status\":0,\"sub\":{\"subs\":[{\"id\":1,\"native_name\":\"Example.srt\",\"filelist\":[{\"f\":\"Example.srt\"}]}]}}")).getItems().size());
        assertEquals(2, AssrtSource.search(new Option(Service.ASSRT, true, LOCAL_TOKEN), "Example", 0).size());
        assertEquals(3, AssrtMirrorSource.search("Example", 0).size());
    }

    @Test
    public void assrtTemporaryFailuresAllowMirrorButAuthenticationAndRateLimitsDoNot() throws Exception {
        SubtitleRequest<?> request = AssrtSource.search(new Option(Service.ASSRT, true, LOCAL_TOKEN), "Example", 0).get(0);
        for (int code : new int[]{401, 429}) {
            Response response = response(request.request(), "", code);
            IOException error = null;
            try { AssrtSource.checkResponse(request.request().url(), response); } catch (IOException e) { error = e; }
            assertNotNull(error);
            assertFalse(AssrtSource.allowsMirror(error));
        }
        IOException unavailable = new AssrtSource.UnavailableException(new IOException("HTTP 503"));
        assertTrue(AssrtSource.allowsMirror(unavailable));
        assertNull(SubtitleServiceSource.gestdownLookup(new SubtitleQuery("ab", "1", "2")));
    }

    private static Response response(Request request, String body) {
        return response(request, body, 200);
    }

    private static Response response(Request request, String body, int code) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message(code == 200 ? "OK" : "Rejected")
                .body(ResponseBody.create(body, MediaType.get("application/json"))).build();
    }
}
