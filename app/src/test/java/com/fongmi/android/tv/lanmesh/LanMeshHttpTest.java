package com.fongmi.android.tv.lanmesh;

import com.fongmi.android.tv.server.Nano;
import org.junit.Test;

import java.lang.reflect.Method;

import static org.junit.Assert.*;

public class LanMeshHttpTest {
    @Test public void meshNeverFallsThroughToLegacyFormParserOrParameterLog() throws Exception {
        Nano server = new Nano(0);
        for (String hook : new String[]{"shouldParseBody", "shouldLogRequest"}) {
            Method gate = Nano.class.getDeclaredMethod(hook, String.class);
            gate.setAccessible(true);
            for (String route : new String[]{"/p2p", "/p2p/v1/hello", "/p2p/v1/index", "/p2p/v2/unknown"})
                assertEquals(hook + " " + route, false, gate.invoke(server, route));
            assertEquals(true, gate.invoke(server, "/action"));
        }
    }
}
