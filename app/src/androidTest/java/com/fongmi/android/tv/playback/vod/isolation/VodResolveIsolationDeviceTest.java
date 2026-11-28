package com.fongmi.android.tv.playback.vod.isolation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;

import androidx.test.platform.app.InstrumentationRegistry;

import com.github.catvod.Proxy;

import org.json.JSONObject;
import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class VodResolveIsolationDeviceTest {
    @Test public void pythonBridgeDoesNotUseForegroundCacheOrProxy() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        long deadline = android.os.SystemClock.elapsedRealtime() + 6_000;
        while (Proxy.getPort() <= 0 && android.os.SystemClock.elapsedRealtime() < deadline) {
            android.os.SystemClock.sleep(25);
        }
        int foregroundPort = Proxy.getPort();
        assertTrue("normal process starts its own proxy", foregroundPort > 0);
        String key = "vod-worker-" + java.util.UUID.randomUUID();
        String foregroundKey = "cache_" + key;
        com.github.catvod.utils.Prefers.put(foregroundKey, "foreground-sentinel");
        var bound = new CountDownLatch(1);
        var done = new CountDownLatch(1);
        var remote = new AtomicReference<Messenger>();
        var dead = new CountDownLatch(1);
        var reply = new AtomicReference<Bundle>();
        ServiceConnection connection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder service) {
                try { service.linkToDeath(dead::countDown, 0); }
                catch (android.os.RemoteException alreadyGone) { dead.countDown(); }
                remote.set(new Messenger(service));
                bound.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) { }
        };
        assertTrue(context.bindService(new Intent(context, VodResolveService.class), connection, Context.BIND_AUTO_CREATE));
        try {
            assertTrue("private process must bind", bound.await(10, TimeUnit.SECONDS));
            Message task = Message.obtain(null, VodResolveService.RESOLVE);
            task.replyTo = new Messenger(new Handler(Looper.getMainLooper(), message -> {
                reply.set(message.getData());
                done.countDown();
                return true;
            }));
            String lease = java.util.UUID.randomUUID().toString();
            task.getData().putString("lease", lease);
            task.getData().putString("extend", "{}");
            task.getData().putString("site", "fixture-site");
            task.getData().putStringArrayList("vip", new java.util.ArrayList<>());
            task.getData().putByteArray("script", String.format(java.util.Locale.ROOT, """
                    from base.spider import Spider as Base
                    class Spider:
                        getProxyUrl = Base.getProxyUrl
                        getCache = Base.getCache
                        setCache = Base.setCache
                        fetch = Base.fetch
                        post = Base.post
                        def getDependence(self): return []
                        def init(self, ext): pass
                        def playerContent(self, flag, episode, vip):
                            before = self.getCache('%s')
                            self.setCache('%s', 'only-worker')
                            reply = self.fetch(self.getProxyUrl(False) + '&marker=yes')
                            denied = self.fetch(self.getProxyUrl(False).split('&lease=')[0] + '&marker=no')
                            return {'inside': self.getCache('%s'), 'wasEmpty': before is None,
                                    'proxy': reply.text, 'status': reply.status_code, 'denied': denied.status_code, 'site': self.siteKey}
                        def localProxy(self, params):
                            return [200, 'text/plain', 'served-by-worker-' + params['marker']]
                    """, key, key, key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            task.getData().putString("flag", "fixture");
            task.getData().putString("episode", "fixture");
            remote.get().send(task);
            assertTrue("Python worker replies", done.await(38, TimeUnit.SECONDS));
            Bundle result = reply.get();
            assertNotNull(result);
            assertEquals(result.getString("error"), "", result.getString("error", ""));
            assertNotEquals("Python must run in a different process", Process.myPid(), result.getInt("pid"));
            assertNotEquals(foregroundPort, result.getInt("port"));
            var body = new JSONObject(result.getString("raw"));
            assertEquals("only-worker", body.getString("inside"));
            assertTrue(body.getBoolean("wasEmpty"));
            assertEquals("served-by-worker-yes", body.getString("proxy"));
            assertEquals(200, body.getInt("status"));
            assertEquals(403, body.getInt("denied"));
            assertEquals("fixture-site", body.getString("site"));
            assertEquals(lease, result.getString("lease"));
            assertEquals("foreground bridge setting unchanged", foregroundPort, Proxy.getPort());
            assertEquals("same key in foreground remains intact", "foreground-sentinel",
                    com.github.catvod.utils.Prefers.getString(foregroundKey));
        } finally {
            context.unbindService(connection);
            com.github.catvod.utils.Prefers.remove(foregroundKey);
        }
        assertTrue("unbinding must end the worker process", dead.await(10, TimeUnit.SECONDS));
    }

    @Test public void closingClientDoesNotWaitForTheRunningPythonTask() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var started = new CountDownLatch(1);
        var server = new fi.iki.elonen.NanoHTTPD("127.0.0.1", 0) {
            @Override public Response serve(IHTTPSession request) {
                started.countDown();
                return newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "started");
            }
        };
        var worker = java.util.concurrent.Executors.newSingleThreadExecutor();
        try (var client = new VodResolveClient(context)) {
            server.start();
            String script = String.format(java.util.Locale.ROOT, """
                    import time
                    import urllib.request
                    class Spider:
                        def getDependence(self): return []
                        def init(self, ext): pass
                        def playerContent(self, flag, episode, vip):
                            urllib.request.urlopen('http://127.0.0.1:%d/started').close()
                            time.sleep(30)
                            return {'url': 'https://example.test/should-not-return.mp4'}
                    """, server.getListeningPort());
            var future = worker.submit(() -> client.resolve(new VodResolveClient.Request(
                    script.getBytes(java.nio.charset.StandardCharsets.UTF_8), "fixture-site", "{}", "line", "2", java.util.List.of())));
            assertTrue("Python must already be executing", started.await(17, TimeUnit.SECONDS));
            client.close();
            assertNull("closing wakes the caller without taking a late result", future.get(3, TimeUnit.SECONDS));
        } finally {
            server.stop();
            worker.shutdownNow();
        }
    }
}
