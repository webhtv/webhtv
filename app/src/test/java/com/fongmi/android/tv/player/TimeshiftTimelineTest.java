package com.fongmi.android.tv.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import androidx.media3.common.C;
import com.fongmi.android.tv.bean.Timeshift;
import com.google.gson.Gson;
import java.lang.reflect.Constructor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.junit.Test;

public class TimeshiftTimelineTest {
    @Test
    public void windowMovesAndSeekClampsToCurrentEpoch() throws Exception {
        AtomicLong now = new AtomicLong(100_000);
        Timeshift config = new Gson().fromJson("{\"url\":\"https://provider.test/resolve?time={time}\",\"start\":10000,\"window\":60000}", Timeshift.class);
        Class<?> type;
        try {
            type = Class.forName("com.fongmi.android.tv.player.TimeshiftTimeline");
        } catch (ClassNotFoundException missing) {
            fail("Missing shared sliding TimeshiftTimeline");
            return;
        }
        Constructor<?> constructor = type.getDeclaredConstructor(Timeshift.class, LongSupplier.class);
        constructor.setAccessible(true);
        Object timeline = constructor.newInstance(config, (LongSupplier) now::get);
        assertEquals(40_000L, call(type, timeline, "getStart"));
        assertEquals(60_000L, call(type, timeline, "getDuration"));
        assertEquals(40_000L, call(type, timeline, "getSeekEpoch", -1L));
        assertEquals(70_000L, call(type, timeline, "getSeekEpoch", 30_000L));
        assertEquals(0L, call(type, timeline, "getSeekEpoch", C.TIME_UNSET));
        assertEquals(0L, call(type, timeline, "getSeekEpoch", 60_000L));
        now.addAndGet(5_000);
        assertEquals(45_000L, call(type, timeline, "getStart"));
        assertEquals(75_000L, call(type, timeline, "getSeekEpoch", 30_000L));
    }

    private long call(Class<?> type, Object timeline, String name, long... value) throws Exception {
        java.lang.reflect.Method method = value.length == 0 ? type.getDeclaredMethod(name) : type.getDeclaredMethod(name, long.class);
        method.setAccessible(true);
        return (Long) (value.length == 0 ? method.invoke(timeline) : method.invoke(timeline, value[0]));
    }
}
