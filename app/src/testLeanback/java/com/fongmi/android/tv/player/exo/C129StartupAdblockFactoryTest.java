package com.fongmi.android.tv.player.exo;

import android.app.Application;
import android.net.Uri;
import android.os.Bundle;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.exoplayer.hls.HlsDataSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import com.fongmi.android.tv.api.SiteApi;
import com.github.catvod.Init;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;
import java.lang.reflect.Field;
import java.util.Map;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = C129StartupAdblockFactoryTest.TestApp.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class C129StartupAdblockFactoryTest {
    public static class TestApp extends com.fongmi.android.tv.App { @Override public void onCreate() { Init.set(this); } }
    @Before public void init() { Init.set(RuntimeEnvironment.getApplication()); }

    @Test public void preparedAndStartupFactoriesWrapValidatedTransportInLocalAdblock() throws Exception {
        MediaSourceFactory factory = new MediaSourceFactory();
        Uri uri = Uri.parse("https://example.test/index.m3u8");
        Bundle extras = new Bundle();
        extras.putBoolean(SiteApi.PREPARED_TRANSPORT, true);
        MediaItem prepared = new MediaItem.Builder().setUri(uri).setMediaId("c129-fixture")
                .setMimeType(MimeTypes.APPLICATION_M3U8).setRequestMetadata(new MediaItem.RequestMetadata.Builder()
                        .setMediaUri(uri).setExtras(extras).build()).build();
        DataSource preparedChain = assertAdblock(factory.createMediaSource(prepared));
        try {
            assertThrows(SiteApi.PreparedTransportRefused.class, () -> preparedChain.open(
                    new DataSpec.Builder().setUri("file:///tmp/unsafe.m3u8").build()));
        } finally { preparedChain.close(); }
        MediaItem startup = prepared.buildUpon().setRequestMetadata(new MediaItem.RequestMetadata.Builder().setMediaUri(uri).build()).build();
        java.lang.reflect.Method method = MediaSourceFactory.class.getDeclaredMethod("createPlaybackSourceWithStartupCache",
                MediaItem.class, Map.class, com.fongmi.android.tv.player.exo.ass.AssFontSet.class, boolean.class);
        method.setAccessible(true);
        assertAdblock((MediaSource) method.invoke(factory, startup, Map.of(), null, false));
    }

    private DataSource assertAdblock(MediaSource source) throws Exception {
        HlsDataSourceFactory hls = null;
        for (Field field : source.getClass().getDeclaredFields()) {
            if (!HlsDataSourceFactory.class.isAssignableFrom(field.getType())) continue;
            field.setAccessible(true);
            hls = (HlsDataSourceFactory) field.get(source);
        }
        assertNotNull("real HlsMediaSource must expose its datasource factory", hls);
        DataSource priority = hls.createDataSource(C.DATA_TYPE_MANIFEST);
        Object tracked = ReflectionHelpers.getField(priority, "upstream");
        Object adblock = ReflectionHelpers.getField(tracked, "upstream");
        assertEquals("prepared/startup HLS must retain local filtering", ExoHlsAdblockDataSource.class, adblock.getClass());
        return priority;
    }
}
