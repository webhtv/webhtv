package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.net.Uri;

import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheSpan;
import androidx.media3.datasource.cache.ContentMetadata;
import androidx.media3.datasource.cache.ContentMetadataMutations;
import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;

import com.github.catvod.utils.Auth;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
public class LiveAuthPlaybackTest {

    private static final String URL = "http://test.invalid/master.m3u8";
    private static final String KEY = "http://test.invalid/key?auth=test-fixture";

    @Rule public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void preparedFactoriesKeepTheirOwnAuthAcrossSourceSwitches() throws Exception {
        SimpleCache cache = cache();
        try {
            Auth.Context first = Auth.Context.forPlayback(HttpUrl.get(URL), "Bearer first-fixture", null);
            Auth.Context second = Auth.Context.forPlayback(HttpUrl.get(URL), "Bearer second-fixture", null);
            var seen = new ArrayList<Request>();
            var client = new OkHttpClient.Builder().addInterceptor(chain -> {
                Request request = chain.request();
                Auth.Context tag = request.tag(Auth.Context.class);
                assertNull(request.header("Authorization"));
                request = tag.prepare(request);
                seen.add(request);
                return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(206)
                        .message("Partial Content").body(ResponseBody.create(new byte[4], null)).build();
            }).build();
            var headers = Map.of("aUtHoRiZaTiOn", "unused-default", "User-Agent", "live-fixture");
            var oldPreload = new MediaSourceFactory.LiveSession(first, cache).http(client, headers);
            var playback = new MediaSourceFactory.LiveSession(second, cache).http(client, headers);
            read(playback, "http://test.invalid/segment.ts");
            read(oldPreload, "http://test.invalid/segment.ts");
            read(playback, "http://test.invalid:81/key");
            assertSame(second, seen.get(0).tag(Auth.Context.class));
            assertEquals("Bearer second-fixture", seen.get(0).header("Authorization"));
            assertSame(first, seen.get(1).tag(Auth.Context.class));
            assertEquals("Bearer first-fixture", seen.get(1).header("Authorization"));
            assertNull(seen.get(2).header("Authorization"));
            for (Request request : seen) {
                assertEquals("bytes=2-5", request.header("Range"));
                assertEquals("live-fixture", request.header("User-Agent"));
            }
        } finally {
            cache.release();
        }
    }

    @Test
    public void protectedPrecacheBytesAndRedirectsAreVisibleOnlyToTheirSession() throws Exception {
        SimpleCache shared = cache();
        try {
            Auth.Context auth = Auth.Context.forPlayback(HttpUrl.get(KEY), null, null);
            var old = new MediaSourceFactory.LiveSession(auth, shared);
            var next = new MediaSourceFactory.LiveSession(auth, shared);
            assertSame(shared, new MediaSourceFactory.LiveSession(Auth.Context.NONE, shared).cache);
            byte[] data = {1, 2, 3, 4};
            CacheSpan hole = old.cache.startReadWrite(KEY, 0, data.length);
            try {
                var file = old.cache.startFile(KEY, 0, data.length);
                Files.write(file.toPath(), data);
                old.cache.commitFile(file, data.length);
            } finally {
                old.cache.releaseHoleSpan(hole);
            }
            Uri redirected = Uri.parse("http://test.invalid/redirected/key?auth=test-fixture");
            var mutations = new ContentMetadataMutations();
            ContentMetadataMutations.setRedirectedUri(mutations, redirected);
            old.cache.applyContentMetadataMutations(KEY, mutations);
            assertTrue(old.cache.isCached(KEY, 0, data.length));
            assertFalse(next.cache.isCached(KEY, 0, data.length));
            assertEquals(redirected, ContentMetadata.getRedirectedUri(old.cache.getContentMetadata(KEY)));
            assertNull(ContentMetadata.getRedirectedUri(next.cache.getContentMetadata(KEY)));
            assertEquals(1, shared.getKeys().size());
            String cacheKey = shared.getKeys().iterator().next();
            assertTrue(cacheKey.startsWith("live:"));
            assertFalse(cacheKey.contains("test-fixture"));
            assertNull(ContentMetadata.getRedirectedUri(shared.getContentMetadata(cacheKey)));
            old.cache.release();
            assertEquals(data.length, shared.getCachedBytes(cacheKey, 0, data.length));
        } finally {
            shared.release();
        }
    }

    @Test
    public void foregroundReadsPrecacheDataThroughMedia3WithoutCrossSessionReuse() throws Exception {
        SimpleCache shared = cache();
        try {
            Auth.Context auth = Auth.Context.forPlayback(HttpUrl.get(KEY), null, null);
            var session = new MediaSourceFactory.LiveSession(auth, shared);
            var next = new MediaSourceFactory.LiveSession(auth, shared);
            var headers = Map.of("User-Agent", "live-fixture");
            var spec = new DataSpec.Builder().setUri(KEY).setLength(4).build();
            var preload = new androidx.media3.datasource.cache.CacheDataSource.Factory()
                    .setCache(session.cacheFor(headers))
                    .setUpstreamDataSourceFactory(() -> new androidx.media3.datasource.ByteArrayDataSource(new byte[]{1, 2, 3, 4}))
                    .createDataSource();
            try {
                assertEquals(4, preload.open(spec));
                assertEquals(4, preload.read(new byte[4], 0, 4));
            } finally { preload.close(); }
            var foreground = new androidx.media3.datasource.cache.CacheDataSource.Factory()
                    .setCache(session.cacheFor(Map.of("User-Agent", "live-fixture", "authorization", "unused-default")))
                    .setCacheWriteDataSinkFactory(null).createDataSource();
            byte[] actual = new byte[4];
            try {
                assertEquals(4, foreground.open(spec));
                assertEquals(4, foreground.read(actual, 0, 4));
            } finally { foreground.close(); }
            org.junit.Assert.assertArrayEquals(new byte[]{1, 2, 3, 4}, actual);
            assertFalse(next.cacheFor(headers).isCached(KEY, 0, 4));
            assertFalse(session.cacheFor(Map.of("User-Agent", "different")).isCached(KEY, 0, 4));
            assertFalse(shared.getKeys().contains(KEY));
        } finally { shared.release(); }
    }

    @Test
    public void favoritesRetainSourceAuthAndReplacementClearsItWithoutSerialization() {
        Auth.Context auth = Auth.Context.forPlayback(HttpUrl.get(KEY), null, null);
        var channel = com.fongmi.android.tv.bean.Channel.create("fixture");
        channel.setAuth(auth);
        channel.getUrls().add(URL);
        var favorites = new com.fongmi.android.tv.bean.Group("favorites");
        favorites.add(channel);
        var favorite = favorites.getChannel().get(0);
        assertSame(auth, favorite.getAuth());
        var result = favorite.result();
        result.setAuth(Auth.Context.forPlayback(HttpUrl.get(result.getRealUrl()), null, favorite.getAuth()));
        var spec = com.fongmi.android.tv.player.engine.PlaySpec.from(result, "fixture", androidx.media3.common.MediaMetadata.EMPTY);
        assertSame(auth, spec.getAuth());
        assertSame(auth, spec.copyWithFormat("application/x-mpegURL").getAuth());
        var gson = new com.google.gson.Gson();
        assertFalse(gson.toJson(favorite).contains("test-fixture"));
        assertFalse(gson.toJson(result).contains("test-fixture"));
        assertNull(gson.fromJson(gson.toJson(favorite), com.fongmi.android.tv.bean.Channel.class).getAuth());
        var parcel = android.os.Parcel.obtain();
        try {
            result.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            assertNull(com.fongmi.android.tv.bean.Result.CREATOR.createFromParcel(parcel).getAuth());
        } finally { parcel.recycle(); }
        favorite.copy(com.fongmi.android.tv.bean.Channel.create("replacement"));
        assertNull(favorite.getAuth());
    }

    private SimpleCache cache() throws Exception {
        return new SimpleCache(temp.newFolder(), new NoOpCacheEvictor(), new StandaloneDatabaseProvider(RuntimeEnvironment.getApplication()));
    }

    private static void read(DataSource.Factory factory, String url) throws Exception {
        var source = factory.createDataSource();
        try {
            assertEquals(4, source.open(new DataSpec.Builder().setUri(url).setPosition(2).setLength(4).build()));
            assertEquals(4, source.read(new byte[4], 0, 4));
        } finally {
            source.close();
        }
    }
}
