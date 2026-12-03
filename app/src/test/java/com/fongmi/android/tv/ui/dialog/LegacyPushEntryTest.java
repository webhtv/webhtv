package com.fongmi.android.tv.ui.dialog;

import org.junit.Test;
import java.nio.file.*;
import javax.xml.parsers.DocumentBuilderFactory;
import static org.junit.Assert.*;

public class LegacyPushEntryTest {
    private Path root() {
        Path p=Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while(p!=null&&!Files.isDirectory(p.resolve("app/src/main")))p=p.getParent();
        if(p==null)throw new IllegalStateException("Missing repository root");return p;
    }
    @Test public void fullWidthLegacyActionIsOutsideUnchangedThreeButtonRow() throws Exception {
        var doc=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(root().resolve("app/src/main/res/layout/dialog_one_key_sync.xml").toFile());
        var nodes=doc.getElementsByTagName("com.google.android.material.button.MaterialButton");org.w3c.dom.Element legacy=null,start=null;
        for(int i=0;i<nodes.getLength();i++){var e=(org.w3c.dom.Element)nodes.item(i);if(e.getAttribute("android:id").equals("@+id/legacyConfig"))legacy=e;if(e.getAttribute("android:id").equals("@+id/start"))start=e;}
        assertNotNull(legacy);assertNotNull(start);assertEquals("match_parent",legacy.getAttribute("android:layout_width"));assertEquals("wrap_content",legacy.getAttribute("android:layout_height"));
        assertNotSame(legacy.getParentNode(),start.getParentNode());assertEquals("false",legacy.getAttribute("android:enabled"));
    }
    @Test public void secureBranchesRemainExplicitAndLegacyDoesNotUseBackupExporter() throws Exception {
        String apk=Files.readString(root().resolve("app/src/mobile/java/com/fongmi/android/tv/ui/dialog/ApkPushDialog.java"));
        assertTrue(apk.indexOf("LegacyPushConfirmDialog.chooseApk") >= 0);
        assertTrue(apk.indexOf("LegacyPushConfirmDialog.chooseApk") < apk.indexOf("private void prepare("));
        assertTrue(apk.contains("LanRemotePairDialog.withPairing"));assertTrue(apk.contains("LanClient.newCall(client"));
        assertTrue(apk.contains("if (legacyOperation != null) legacyOperation.cancel()"));
        String config=Files.readString(root().resolve("app/src/main/java/com/fongmi/android/tv/ui/dialog/OneKeySyncDialog.java"));
        String branch=config.substring(config.indexOf("private void sendLegacyConfig()"),config.indexOf("private void startSync()"));
        assertTrue(branch.indexOf("LegacyPushConfirmDialog.confirmConfig") >= 0);
        assertTrue(branch.indexOf("LegacyPushConfirmDialog.confirmConfig") < branch.indexOf("AppDatabase.get().getConfigDao().findAll()"));
        int post=branch.indexOf("App.post(() -> {");
        int guard=branch.indexOf("if (!legacyCurrent(generation, snapshot) || !legacySending)");
        int publish=branch.indexOf("legacyOperation.publish(generation, legacyGeneration, operation)");
        assertTrue(post >= 0 && guard > post && publish > guard);
        assertFalse(branch.contains("Backup.create"));assertFalse(branch.contains("options()"));assertTrue(branch.contains("generation == legacyGeneration"));
    }
    @Test public void lateFirstProjectionCannotReplaceSecondOperationOrEscapeCloseCancellation() throws Exception {
        try (okhttp3.mockwebserver.MockWebServer old=new okhttp3.mockwebserver.MockWebServer();
             okhttp3.mockwebserver.MockWebServer second=new okhttp3.mockwebserver.MockWebServer()) {
            old.start(); second.start();
            var releaseProbe=new java.util.concurrent.CountDownLatch(1);
            second.setDispatcher(new okhttp3.mockwebserver.Dispatcher(){
                @Override public okhttp3.mockwebserver.MockResponse dispatch(okhttp3.mockwebserver.RecordedRequest request) throws InterruptedException {
                    if (request.getPath().equals("/device")) { releaseProbe.await();
                        com.google.gson.JsonObject device=new com.google.gson.JsonObject();device.addProperty("uuid","old-tv");device.addProperty("type",0);
                        return new okhttp3.mockwebserver.MockResponse().setBody(device.toString());
                    }
                    return new okhttp3.mockwebserver.MockResponse().setBody("OK");
                }
            });
            com.fongmi.android.tv.bean.Config row=new com.fongmi.android.tv.bean.Config();
            row.setId(4);row.setType(0);row.setName("address");row.setUrl("https://fixture.invalid/config");
            var seam=com.fongmi.android.tv.server.LegacyLanPush.class.getDeclaredMethod("forTesting",String.class,String.class,int.class,String.class,int.class);seam.setAccessible(true);
            var firstTarget=(com.fongmi.android.tv.server.LegacyLanPush.Target)seam.invoke(null,"old","127.0.0.1",old.getPort(),"old-tv",0);
            var nextTarget=(com.fongmi.android.tv.server.LegacyLanPush.Target)seam.invoke(null,"second","127.0.0.1",second.getPort(),"old-tv",0);
            var rows=com.fongmi.android.tv.server.LegacyLanPush.configRows(java.util.List.of(row));
            var first=com.fongmi.android.tv.server.LegacyLanPush.config(firstTarget,rows);
            var next=com.fongmi.android.tv.server.LegacyLanPush.config(nextTarget,rows);
            var slot=new OneKeySyncDialog.LegacyOperationSlot();
            var releaseFirst=new java.util.concurrent.CountDownLatch(1);
            var posted=new java.util.concurrent.LinkedBlockingQueue<Runnable>();
            var pool=java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                var projection=pool.submit(()->{try{releaseFirst.await();posted.add(()->assertFalse(slot.publish(1,2,first)));}catch(InterruptedException e){throw new AssertionError(e);}});
                slot.cancel();assertTrue(slot.publish(2,2,next));
                var transfer=pool.submit(()->{try{next.execute();}catch(java.io.IOException e){throw new AssertionError(e);}});
                assertNotNull(second.takeRequest(2,java.util.concurrent.TimeUnit.SECONDS));
                releaseFirst.countDown();projection.get(2,java.util.concurrent.TimeUnit.SECONDS);
                Runnable stale=posted.poll(2,java.util.concurrent.TimeUnit.SECONDS);assertNotNull(stale);stale.run();
                assertFalse("stale publication must not cancel the current send",transfer.isDone());
                releaseProbe.countDown();transfer.get(2,java.util.concurrent.TimeUnit.SECONDS);
                var postedConfig=second.takeRequest(2,java.util.concurrent.TimeUnit.SECONDS);
                assertNotNull(postedConfig);assertEquals("/action?do=sync&mode=1&type=backup",postedConfig.getPath());
                assertTrue(postedConfig.getBody().readUtf8().contains("backup="));
                assertThrows(java.io.IOException.class,first::execute);
                assertEquals("no old payload or probe",0,old.getRequestCount());
                assertEquals("second generation delivered",2,second.getRequestCount());
                var current=com.fongmi.android.tv.server.LegacyLanPush.config(nextTarget,rows);
                assertTrue(slot.publish(3,3,current));slot.cancel();
                assertThrows(java.io.IOException.class,current::execute);assertEquals(2,second.getRequestCount());
            } finally {first.cancel();next.cancel();releaseProbe.countDown();releaseFirst.countDown();pool.shutdownNow();}
        }
    }

}
