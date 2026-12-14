package com.fongmi.android.tv.server.process;

import com.fongmi.android.tv.event.RefreshEvent;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Method;
import java.util.Map;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class SubtitleUploadTest {

    @Test
    public void uploadedVttFilePostsSubtitleRefreshEvent() throws Exception {
        EventBus bus = EventBus.getDefault();
        RefreshRecorder recorder = new RefreshRecorder();
        bus.register(recorder);
        try {
            Method onFile = Action.class.getDeclaredMethod("onFile", Map.class);
            onFile.setAccessible(true);
            String path = "/tmp/uploaded-caption.vtt";
            onFile.invoke(new Action(), Map.of("path", path));
            assertEquals(RefreshEvent.Type.SUBTITLE, recorder.event.getType());
            assertEquals(path, recorder.event.getPath());
        } finally {
            bus.unregister(recorder);
        }
    }

    public static class RefreshRecorder {
        private RefreshEvent event;

        @Subscribe(threadMode = ThreadMode.POSTING)
        public void onRefresh(RefreshEvent event) {
            this.event = event;
        }
    }
}
