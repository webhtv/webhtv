package com.fongmi.android.tv.server;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.room.Room;
import androidx.test.platform.app.InstrumentationRegistry;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.db.AppDatabase;
import com.google.gson.*;
import fi.iki.elonen.NanoHTTPD;
import org.junit.Before;
import org.junit.Test;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import static org.junit.Assert.*;

/** Mirrors 5c750e5d8fa7c4821a33053acf8b729ef58e3cb5's unpaired HTTP Action/Nano contract, not its later paired TLS profile. */
public class LegacyPushCompatibilityTest {
    private Context app;
    @Before public void isolatedOnly() {
        app=InstrumentationRegistry.getInstrumentation().getTargetContext();
        org.junit.Assume.assumeTrue("Requires task-isolated APK and explicit opt in",app.getPackageName().endsWith(".legacypush03test")
                && "true".equals(InstrumentationRegistry.getArguments().getString("isolatedLegacyPushFixture")));
    }
    private static Config row(int id,int type,String url,String name) {
        Config row=new Config();row.setId(id);row.setType(type);row.setUrl(url);row.setName(name);return row;
    }
    @Test public void originalHttpReceiverValidatesActualApkWithoutOpeningInstaller() throws Exception {
        try(OldReceiver old=new OldReceiver(app)) {
            File apk=new File(app.getApplicationInfo().sourceDir);
            old.mark("sender_start", apk.length());
            long[] lastProgress = {0};
            try {
                LegacyLanPush.apk(old.target(),apk,"fixture.apk",(written,total)->{
                    if (lastProgress[0] == 0) old.mark("sender_first_body_bytes", written);
                    if (written == total || written - lastProgress[0] >= 32L * 1024 * 1024) {
                        old.mark(written == total ? "sender_body_complete" : "sender_body_progress", written);
                        lastProgress[0] = written;
                    } else if (lastProgress[0] == 0) lastProgress[0] = written;
                }).execute();
                old.mark("sender_response_received", apk.length());
                assertEquals(1,old.apks);assertEquals(apk.length(),old.apkSize);
                old.mark("sender_expected_hash_start", apk.length());
                assertArrayEquals(hash(apk),old.apkHash);
                old.mark("sender_expected_hash_verified", apk.length());
                assertEquals(1,old.probes);assertNotNull(old.packageName);assertEquals(app.getPackageName(),old.packageName);
            } catch (Exception e) {
                old.mark("sender_failed_" + e.getClass().getSimpleName(), lastProgress[0]);
                throw e;
            } finally { old.saveTiming(app); }
        }
    }
    @Test public void originalUrlTypeRestoreAddsAndUpdatesWithoutClearingOtherDomains() throws Exception {
        try(OldReceiver old=new OldReceiver(app)) {
            old.database.getConfigDao().insert(row(4,0,"https://fixture.invalid/config","old"));
            old.database.getConfigDao().insert(row(5,0,"https://fixture.invalid/unrelated","retained"));
            var history=new Gson().fromJson("{\"key\":\"site@@@video@@@4\",\"cid\":4,\"vodName\":\"retained history\"}",com.fongmi.android.tv.bean.History.class);
            old.database.getHistoryDao().insert(history);
            var keep=new com.fongmi.android.tv.bean.Keep();keep.setKey("keep");keep.setCid(4);old.database.getKeepDao().insert(keep);
            var live=new com.fongmi.android.tv.bean.Live();live.setName("retained live");old.database.getLiveDao().insert(live);
            LegacyLanPush.config(old.target(),LegacyLanPush.configRows(List.of(row(99,0,"https://fixture.invalid/config","updated"),
                    row(100,1,"https://fixture.invalid/live?token=visible","new live"),row(101,2,"https://fixture.invalid/wall","new wall")))).execute();
            assertEquals(1,old.configs);assertEquals(4,old.database.getConfigDao().findAll().size());
            assertEquals(4,old.database.getConfigDao().find("https://fixture.invalid/config",0).getId());
            assertEquals("updated",old.database.getConfigDao().find("https://fixture.invalid/config",0).getName());
            assertEquals("retained",old.database.getConfigDao().findById(5).getName());
            assertEquals(1,old.database.getHistoryDao().findAll().size());assertEquals(1,old.database.getKeepDao().findAll().size());assertEquals(1,old.database.getLiveDao().findAll().size());
        }
    }
    @Test public void renderActualAdditiveLayoutAtNarrowLargeFontAndTvFocus() throws Exception {
        java.util.concurrent.atomic.AtomicReference<Throwable> error=new java.util.concurrent.atomic.AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            try {for(int widthDp:new int[]{360,720}) {
                android.content.res.Configuration config=new android.content.res.Configuration(app.getResources().getConfiguration());
                config.fontScale=1.3f;config.setLocale(java.util.Locale.SIMPLIFIED_CHINESE);
                Context base=app.createConfigurationContext(config);
                Context theme=new androidx.appcompat.view.ContextThemeWrapper(base,R.style.Theme_WebHTV_Dialog);
                View root=LayoutInflater.from(theme).inflate(R.layout.dialog_one_key_sync,null,false);
                root.findViewById(R.id.options).setVisibility(View.VISIBLE);root.findViewById(R.id.actionBar).setVisibility(View.VISIBLE);
                TextView target=root.findViewById(R.id.remoteName);target.setText("Old unpaired TV");
                ((TextView)root.findViewById(R.id.remoteHost)).setText("192.168.1.20:9978");
                View legacy=root.findViewById(R.id.legacyConfig);legacy.setEnabled(true);legacy.setFocusableInTouchMode(true);legacy.requestFocus();
                fonts(root);
                float density=theme.getResources().getDisplayMetrics().density;
                int width=(int)(widthDp*density),height=(int)(780*density);
                root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));root.layout(0,0,width,height);
                assertTrue(legacy.getHeight()>=48*density);assertTrue(legacy.getWidth()>root.findViewById(R.id.start).getWidth());assertTrue(legacy.isFocused());
                Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);root.draw(new Canvas(bitmap));
                File dir=new File(app.getExternalFilesDir(null),"legacy-push-evidence");assertTrue(dir.isDirectory()||dir.mkdirs());
                try(FileOutputStream out=new FileOutputStream(new File(dir,"legacy-config-after-"+widthDp+".png"))){assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out));}bitmap.recycle();
            }} catch(Throwable t){error.set(t);}
        });
        if(error.get()!=null)throw new AssertionError(error.get());
    }
    private static void fonts(View view) {
        if(view instanceof TextView)((TextView)view).setTypeface(Typeface.SANS_SERIF);
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)fonts(group.getChildAt(i));}
    }
    private static byte[] hash(File file)throws Exception {
        MessageDigest sha=MessageDigest.getInstance("SHA-256");try(InputStream input=new FileInputStream(file)){byte[] b=new byte[65536];int n;while((n=input.read(b))!=-1)sha.update(b,0,n);}return sha.digest();
    }
    private static String hex(byte[] bytes){StringBuilder s=new StringBuilder();for(byte b:bytes)s.append(String.format(Locale.ROOT,"%02x",b));return s.toString();}

    private static final class OldReceiver implements AutoCloseable {
        final AppDatabase database;
        final NanoHTTPD http;
        volatile int probes,apks,configs;
        volatile long apkSize;
        volatile byte[] apkHash;
        volatile String packageName;
        private final long started = android.os.SystemClock.elapsedRealtime();
        private final StringBuilder timing = new StringBuilder();
        OldReceiver(Context app)throws Exception {
            database=Room.inMemoryDatabaseBuilder(app,AppDatabase.class).allowMainThreadQueries().build();
            http=new NanoHTTPD("127.0.0.1",0){
                @Override public Response serve(IHTTPSession request) {
                    try {
                        for(String header:new String[]{"authorization","cookie","x-webhtv-device","x-webhtv-credential"})assertNull(request.getHeaders().get(header));
                        if("/device".equals(request.getUri())){probes++;return newFixedLengthResponse(Response.Status.OK,"application/json","{\"uuid\":\"old-tv\",\"type\":0}");}
                        assertEquals("/action",request.getUri());assertEquals(Method.POST,request.getMethod());
                        mark("receiver_parse_start", 0);
                        Map<String,String> files=new HashMap<>();request.parseBody(files);Map<String,String> params=request.getParms();
                        mark("receiver_parse_complete", files.containsKey("apk") ? new File(files.get("apk")).length() : 0);
                        assertNull(params.get("device"));
                        if("apk".equals(params.get("do"))) {
                            File source=new File(files.get("apk"));assertTrue(params.get("name").endsWith(".apk"));assertTrue(source.length()>0);
                            assertEquals(Long.parseLong(params.get("size")),source.length());
                            mark("receiver_metadata_hash_start", source.length());
                            assertEquals(params.get("sha256"),hex(hash(source)));
                            mark("receiver_metadata_hash_complete", source.length());
                            android.content.pm.PackageInfo info=app.getPackageManager().getPackageArchiveInfo(source.getAbsolutePath(),0);assertNotNull(info);
                            mark("receiver_package_validation_complete", source.length());
                            apkSize=source.length();apkHash=hash(source);packageName=info.packageName;apks++;
                            mark("receiver_capture_hash_complete_response_ready", source.length());
                            return newFixedLengthResponse(Response.Status.OK,MIME_PLAINTEXT,"APK received");
                        }
                        assertEquals("sync",params.get("do"));assertEquals("1",params.get("mode"));assertEquals("backup",params.get("type"));assertEquals("false",params.get("force"));
                        JsonObject options=JsonParser.parseString(params.get("options")).getAsJsonObject();
                        for(var entry:options.entrySet()){if("paths".equals(entry.getKey()))assertEquals("",entry.getValue().getAsString());else assertEquals("config".equals(entry.getKey()),entry.getValue().getAsBoolean());}
                        JsonObject backup=JsonParser.parseString(params.get("backup")).getAsJsonObject();assertEquals(Collections.singleton("config"),backup.keySet());
                        for(var entry:backup.getAsJsonArray("config")) {
                            JsonObject json=entry.getAsJsonObject();assertEquals(new HashSet<>(Arrays.asList("id","type","name","url")),json.keySet());
                            Config item=new Gson().fromJson(json,Config.class);Config current=database.getConfigDao().find(item.getUrl(),item.getType());
                            if(current!=null)item.setInterfaceKey(current.getInterfaceKey());
                            item.setId(current==null?0:current.getId());long id=database.getConfigDao().insert(item);if(id==-1)database.getConfigDao().update(item);
                        }
                        configs++;return newFixedLengthResponse(Response.Status.OK,MIME_PLAINTEXT,"OK");
                    } catch(Throwable e){mark("receiver_failed_" + e.getClass().getSimpleName(), 0);return newFixedLengthResponse(Response.Status.BAD_REQUEST,MIME_PLAINTEXT,e.toString());}
                }
            };http.start(5000);
        }
        synchronized void mark(String stage, long bytes) {
            String line = "LegacyAPK " + stage + " elapsedMs=" + (android.os.SystemClock.elapsedRealtime() - started) + " bytes=" + bytes + "\n";
            timing.append(line);
            android.os.Bundle status = new android.os.Bundle(); status.putString("stream", line);
            InstrumentationRegistry.getInstrumentation().sendStatus(0, status);
        }
        synchronized void saveTiming(Context app) throws IOException {
            File dir = new File(app.getExternalFilesDir(null), "legacy-push-evidence");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create fixture evidence directory");
            try (Writer writer = new OutputStreamWriter(new FileOutputStream(new File(dir,"legacy-apk-timing.txt")),java.nio.charset.StandardCharsets.UTF_8)) { writer.write(timing.toString()); }
        }
        LegacyLanPush.Target target()throws IOException{return LegacyLanPush.forTesting("Old TV","127.0.0.1",http.getListeningPort(),"old-tv",0);}
        @Override public void close(){http.stop();database.close();}
    }
}
