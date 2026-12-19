package com.fongmi.android.tv.webdav;
import org.junit.Test;
import java.io.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

public class WebDavFileAdapterTest {
    static final class Access implements WebDavFileAdapter.Access {
        final File app, shared, stage;
        List<String> learned=new ArrayList<>(), custom=new ArrayList<>();
        Map<String,String> tokens=new TreeMap<>();
        Map<String,Map<String,?>> prefs=new HashMap<>();
        Set<String> explicit=new LinkedHashSet<>();
        boolean failRead, failWrite, canceled, failShared, unstableShared;
        int sharedGenerations;
        Access() throws Exception { File base=Files.createTempDirectory("dav-adapter-").toFile(); app=new File(base,"app");shared=new File(base,"shared");stage=new File(app,"no_backup/webdav-file-stage");new File(app,"files").mkdirs();new File(app,"shared_prefs").mkdirs();shared.mkdirs(); }
        public File app(){return app;} public File shared(){return shared;} public File staging(){return stage;} public String packageName(){return "com.fongmi.android.tv";}
        public List<String> sharedPaths(boolean spider,boolean csp){Set<String> r=new LinkedHashSet<>();if(spider){r.addAll(Arrays.asList("TV","TVBox","TVData"));r.addAll(custom);}if(csp)r.add("TV/CustomCsp");return new ArrayList<>(r);}
        public Set<String> explicitSharedPaths(){Set<String> r=new LinkedHashSet<>(explicit);r.addAll(custom);return r;}
        public boolean sharedSourcePresent(File root,File path)throws Exception{if(failShared)throw new IOException("Shared storage unavailable");return WebDavFileAdapter.Access.super.sharedSourcePresent(root,path);}
        public List<String> learned(){return learned;}
        public boolean excludedShared(String p){return p.equals("TV/lib")||p.startsWith("TV/lib/");}
        public boolean excludedLogin(String p){return p.endsWith(".log");}
        public String generation(File f)throws Exception{return f.getCanonicalPath()+Files.readAttributes(f.toPath(),java.nio.file.attribute.BasicFileAttributes.class).fileKey()+(unstableShared&&f.equals(shared)?":"+(++sharedGenerations):"");}
        public Map<String,String> tokens()throws Exception{if(failRead)throw new IOException("Token export failed for 1 entry");return new TreeMap<>(tokens);}
        public boolean token(String k,String old,String value)throws Exception{if(failWrite)throw new IOException("Token commit failed for 1 entry");if(!Objects.equals(old,tokens.get(k)))return false;if(value==null)tokens.remove(k);else tokens.put(k,value);return true;}
        public Map<String,?> preferences(String n){return prefs.getOrDefault(n,Collections.emptyMap());}
        public boolean preferences(String n,Map<String,?> old,Map<String,?> value){if(!preferences(n).equals(old))return false;prefs.put(n,new TreeMap<>(value));return true;}
        public boolean canceled(){return canceled;}
        void put(boolean priv,String p)throws Exception{put(priv,p,p.getBytes(StandardCharsets.UTF_8));}
        void put(boolean priv,String p,byte[] b)throws Exception{File f=new File(priv?app:shared,p);f.getParentFile().mkdirs();Files.write(f.toPath(),b);}
    }
    @Test public void healthyImplicitAbsentBuiltInsHaveMetadataWithoutBindingsOrMkdir()throws Exception{
        Access a=new Access();
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){
            WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.SPIDER));
            Map<String,WebDavModule> expected=new LinkedHashMap<>();
            expected.put("file/shared/TV",WebDavModule.SPIDER);expected.put("file/shared/TVBox",WebDavModule.SPIDER);expected.put("file/shared/TVData",WebDavModule.SPIDER);
            assertEquals(expected,s.absentImplicitRoots);assertTrue(s.items.isEmpty());assertTrue(s.activeBindings.isEmpty());assertTrue(s.warnings.isEmpty());
            assertEquals(EnumSet.of(WebDavModule.SPIDER),s.completeModules);
            assertEquals(0,Objects.requireNonNull(a.shared.list()).length);assertFalse(a.stage.exists());
        }
    }
    @Test public void absentMpvConfigIsImplicitRootWithoutWarningOrMkdir()throws Exception{
        Access a=new Access();
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){
            WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.MPV_CONFIG));
            assertEquals(Collections.singletonMap("file/mpv",WebDavModule.MPV_CONFIG),s.absentImplicitRoots);
            assertTrue(s.warnings.toString(),s.warnings.isEmpty());
            assertTrue(s.items.isEmpty());
            assertTrue(s.activeBindings.isEmpty());
            assertEquals(EnumSet.of(WebDavModule.MPV_CONFIG),s.completeModules);
            assertFalse(new File(a.app,"files/mpv").exists());
        }
    }
    @Test public void explicitDefaultIdenticalSelectionKeepsAbsentWarnings()throws Exception{
        Access a=new Access();a.explicit.addAll(Arrays.asList("TV","TVBox","TVData"));
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){
            WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.SPIDER));
            assertTrue(s.absentImplicitRoots.isEmpty());assertEquals(3,s.warnings.size());assertTrue(s.activeBindings.isEmpty());assertTrue(s.items.isEmpty());
            assertEquals(0,Objects.requireNonNull(a.shared.list()).length);
        }
    }
    @Test public void explicitCustomAbsenceWarnsWithoutChangingImplicitBuiltIns()throws Exception{
        Access a=new Access();a.custom.add("Other");
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){
            WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.SPIDER));
            assertEquals(new HashSet<>(Arrays.asList("file/shared/TV","file/shared/TVBox","file/shared/TVData")),s.absentImplicitRoots.keySet());
            assertEquals(1,s.warnings.size());assertFalse(s.absentImplicitRoots.containsKey("file/shared/Other"));assertTrue(s.activeBindings.isEmpty());
            assertEquals(0,Objects.requireNonNull(a.shared.list()).length);
        }
    }
    @Test public void sharedAccessFailureCannotBecomeSilentAbsence()throws Exception{
        Access a=new Access();a.failShared=true;
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){assertThrows(IOException.class,()->d.capture(EnumSet.of(WebDavModule.SPIDER)));assertEquals(0,Objects.requireNonNull(a.shared.list()).length);assertFalse(a.stage.exists());}
    }
    @Test public void unstableSharedRootCannotBecomeSilentAbsence()throws Exception{
        Access a=new Access();a.unstableShared=true;
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){assertThrows(IOException.class,()->d.capture(EnumSet.of(WebDavModule.SPIDER)));assertEquals(0,Objects.requireNonNull(a.shared.list()).length);assertFalse(a.stage.exists());}
    }
    @Test public void allFileGroupsHaveUniqueOwnerAndExcludedFilesStayOut()throws Exception{
        Access a=new Access();a.custom.add("Other");a.learned.addAll(Arrays.asList("sdcard/TV/cookie","app/files/mpv","app/files/wallpaper_main","app/files/login.bin","app/shared_prefs/session.xml","app/no_backup","app/shared_prefs/com.fongmi.android.tv_preferences.xml","app/shared_prefs/git_cloud_tokens.xml"));
        for(String p:Arrays.asList("TV/data","TV/cookie","TVBox/data","TVData/data","Other/data","TV/CustomCsp/a.js","TV/lib/excluded"))a.put(false,p);
        for(String p:Arrays.asList("files/mpv/mpv.conf","files/mpv/subfont.ttf","files/wallpaper_main/a.png","files/wallpaper_cache/a.png","files/login.bin","shared_prefs/session.xml","shared_prefs/com.fongmi.android.tv_preferences.xml","shared_prefs/git_cloud_tokens.xml","no_backup/webdav/settings"))a.put(true,p);
        a.prefs.put("session",Collections.singletonMap("long",Long.MAX_VALUE));a.tokens.put("account","secret");
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot s=d.capture(EnumSet.allOf(WebDavModule.class));
            for(String key:Arrays.asList("file/shared/TV/data","file/shared/TVBox/data","file/shared/TVData/data","file/shared/Other/data","file/shared/TV/CustomCsp/a.js","file/login/sdcard/TV/cookie","file/mpv/mpv.conf","file/wallpaper/wallpaper_main/a.png","file/login/app/files/login.bin","file/login/app/shared_prefs/session.xml"))assertTrue(key,s.items.containsKey(key));
            assertEquals(11,s.items.size());assertFalse(s.activeBindings.isEmpty());assertEquals(WebDavModule.CONFIG,s.items.get("file/shared/TV/CustomCsp/a.js").module);
        }
    }
    @Test public void customCspAliasesDoNotLeakOtherModules()throws Exception{
        Access a=new Access();a.put(false,"TV/CustomCsp/a.js");a.put(false,"TV/other");a.put(true,"files/mpv/mpv.conf");a.learned.add("app/files/mpv");
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){for(WebDavModule m:Arrays.asList(WebDavModule.CONFIG,WebDavModule.WEB_HOME)){WebDavSnapshot s=d.capture(EnumSet.of(m));assertEquals(1,s.items.size());assertEquals(WebDavModule.CONFIG,s.items.values().iterator().next().module);}assertTrue(d.capture(EnumSet.of(WebDavModule.LOGIN_STATE)).items.isEmpty());assertTrue(d.capture(EnumSet.of(WebDavModule.HISTORY)).items.isEmpty());}
    }
    @Test public void unchangedFileReusesVerifiedStageButEqualStatsCannotHideEdit() throws Exception {
        Access a = new Access();
        String key = "file/shared/TV/blob";
        Set<WebDavModule> scope = EnumSet.of(WebDavModule.SPIDER);
        a.put(false, "TV/blob", new byte[]{1,2,3});
        File source = new File(a.shared, "TV/blob");
        long before = source.lastModified();
        try (WebDavFileAdapter adapter = new WebDavFileAdapter(a)) {
            WebDavItem first = adapter.capture(scope).items.get(key);
            WebDavItem second = adapter.capture(scope).items.get(key);
            assertEquals(first.file, second.file);
            a.put(false, "TV/blob", new byte[]{4,5,6});
            assertTrue(source.setLastModified(before));
            WebDavItem third = adapter.capture(scope).items.get(key);
            assertNotEquals(first.file, third.file);
            assertArrayEquals(new byte[]{4,5,6}, Files.readAllBytes(third.file.toPath()));
            assertArrayEquals(new byte[]{1,2,3}, Files.readAllBytes(first.file.toPath()));
            Files.write(third.file.toPath(), new byte[]{9,9,9});
            assertArrayEquals(new byte[]{4,5,6}, Files.readAllBytes(adapter.capture(scope).items.get(key).file.toPath()));
        }
        assertEquals(0, Objects.requireNonNull(a.stage.list()).length);
    }

    @Test public void immutableSnapshotRejectsConcurrentLocalBytes()throws Exception{
        Access a=new Access();a.put(false,"TV/blob",new byte[]{0,-1,13});
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.SPIDER));String key="file/shared/TV/blob";a.put(false,"TV/blob",new byte[]{5,6});assertArrayEquals(new byte[]{0,-1,13},Files.readAllBytes(s.items.get(key).file.toPath()));WebDavApplyResult r=d.apply(Collections.singletonMap(key,new WebDavItem(key,WebDavModule.SPIDER,new byte[]{7},0,"")),Collections.emptySet(),s);assertTrue(r.applied.isEmpty());assertFalse(r.warnings.isEmpty());assertArrayEquals(new byte[]{5,6},Files.readAllBytes(new File(a.shared,"TV/blob").toPath()));}
    }
    @Test public void bytesAndDeletionRetainStableActiveBinding()throws Exception{
        Access a=new Access();a.put(false,"TV/blob");
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.SPIDER));String key="file/shared/TV/blob";WebDavItem n=new WebDavItem(key,WebDavModule.SPIDER,new byte[]{0,-1,7},1234000,"");assertTrue(d.apply(Collections.singletonMap(key,n),Collections.emptySet(),s).applied.contains(key));WebDavSnapshot after=d.capture(EnumSet.of(WebDavModule.SPIDER));assertEquals(s.items.get(key).binding,after.items.get(key).binding);assertTrue(d.apply(Collections.emptyMap(),Collections.singleton(key),after).applied.contains(key));WebDavSnapshot gone=d.capture(EnumSet.of(WebDavModule.SPIDER));assertTrue(gone.activeBindings.contains(s.items.get(key).binding));assertFalse(gone.items.containsKey(key));}
    }
    @Test public void liveTypedPreferencesRejectConcurrentMapAndPreserveTypes()throws Exception{
        Access a=new Access();a.learned.add("app/shared_prefs/session.xml");a.put(true,"shared_prefs/session.xml");a.prefs.put("session",Collections.singletonMap("live",42L));
        try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.LOGIN_STATE));String key="file/login/app/shared_prefs/session.xml";assertEquals(a.prefs.get("session"),WebDavFilePreferences.decode(s.items.get(key).data));Map<String,Object> target=new TreeMap<>();target.put("boolean",true);target.put("float",1.25f);target.put("int",1);target.put("set",new HashSet<>(Arrays.asList("b","a")));WebDavItem n=new WebDavItem(key,WebDavModule.LOGIN_STATE,WebDavFilePreferences.encode(target),0,"");a.prefs.put("session",Collections.singletonMap("new","local"));assertTrue(d.apply(Collections.singletonMap(key,n),Collections.emptySet(),s).applied.isEmpty());a.prefs.put("session",Collections.singletonMap("live",42L));assertTrue(d.apply(Collections.singletonMap(key,n),Collections.emptySet(),s).applied.contains(key));assertEquals(target,a.prefs.get("session"));}
    }
    @Test public void tokenFailuresCannotBecomeEmptySuccess()throws Exception{
        Access a=new Access();a.tokens.put("account","old");try(WebDavFileAdapter d=new WebDavFileAdapter(a)){a.failRead=true;assertThrows(IOException.class,()->d.capture(EnumSet.of(WebDavModule.LOGIN_STATE)));a.failRead=false;WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.LOGIN_STATE));String key=s.items.keySet().iterator().next();WebDavItem n=new WebDavItem(key,WebDavModule.LOGIN_STATE,"new".getBytes(StandardCharsets.UTF_8),0,"");a.failWrite=true;WebDavApplyResult r=d.apply(Collections.singletonMap(key,n),Collections.emptySet(),s);assertTrue(r.applied.isEmpty());assertTrue(r.warnings.get(0).contains("1 entry"));assertEquals("old",a.tokens.get("account"));a.failWrite=false;assertTrue(d.apply(Collections.singletonMap(key,n),Collections.emptySet(),s).applied.contains(key));}
    }
    @Test public void traversalOwnStateSymlinksAndOwnershipChangesAreBlocked()throws Exception{
        Access a=new Access();a.put(false,"TV/blob");try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.SPIDER,WebDavModule.LOGIN_STATE));for(String key:Arrays.asList("file/shared/TV/../../escape","file/login/app/no_backup/webdav/settings","file/login/app/shared_prefs/git_cloud_tokens.xml")){WebDavItem n=new WebDavItem(key,key.startsWith("file/shared")?WebDavModule.SPIDER:WebDavModule.LOGIN_STATE,new byte[]{1},0,"");assertTrue(d.apply(Collections.singletonMap(key,n),Collections.emptySet(),s).applied.isEmpty());}a.learned.add("sdcard/TV/blob");String key="file/shared/TV/blob";assertTrue(d.apply(Collections.singletonMap(key,new WebDavItem(key,WebDavModule.SPIDER,new byte[]{1},0,"")),Collections.emptySet(),s).applied.isEmpty());Files.createSymbolicLink(new File(a.shared,"TV/link").toPath(),a.app.toPath());assertThrows(IOException.class,()->d.capture(EnumSet.of(WebDavModule.SPIDER)));}
    }
    @Test public void cancellationPreventsCapture()throws Exception{Access a=new Access();a.canceled=true;try(WebDavFileAdapter d=new WebDavFileAdapter(a)){assertThrows(InterruptedIOException.class,()->d.capture(EnumSet.of(WebDavModule.SPIDER)));}}
    @Test public void lateCancellationKeepsOriginalAndRecoveryCopy()throws Exception{
        Access a=new Access();a.put(false,"TV/blob");try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot snapshot=d.capture(EnumSet.of(WebDavModule.SPIDER));String key="file/shared/TV/blob";java.util.concurrent.atomic.AtomicInteger checks=new java.util.concurrent.atomic.AtomicInteger();d.setApplyAllowed(()->checks.incrementAndGet()<3);assertThrows(InterruptedIOException.class,()->d.apply(Collections.singletonMap(key,new WebDavItem(key,WebDavModule.SPIDER,new byte[]{9},0,"")),Collections.emptySet(),snapshot));assertArrayEquals("TV/blob".getBytes(StandardCharsets.UTF_8),Files.readAllBytes(new File(a.shared,"TV/blob").toPath()));File recovery=new File(a.stage.getParentFile(),"webdav-file-recovery");assertEquals(2,Objects.requireNonNull(recovery.listFiles()).length);}
    }
    @Test public void strictUnionRejectsAbsoluteTraversalAndKeepsDefaults()throws Exception{
        List<String> paths=com.fongmi.android.tv.utils.SyncFiles.getUnionPathsStrict("Other",true,true);assertTrue(paths.containsAll(Arrays.asList("TV","TVBox","TVData","Other","TV/CustomCsp")));
        for(String path:Arrays.asList("/etc","TV/../secret","TV//a","TV/./a"))assertThrows(IOException.class,()->com.fongmi.android.tv.utils.SyncFiles.getUnionPathsStrict(path,true,false));
    }
    @Test public void strictSyncRetainsLocalPrivateTreeAndCacheExclusions() {
        for (String path : Arrays.asList("WebHTV/RemoteTrust", "WebHTV/RemoteTrust/keys",
                "TV/lib", "TV/lib/plugin.jar", "TV/log/run", "TV/LogVar/run", "TV/cache_media/data",
                "TV/.subtitle_proxy_cache/item", "TV/.ai_subtitle_cache/item", "TV/.online_subtitle_cache/item",
                "TV/.webdav-123.stage"))
            assertTrue(path, com.fongmi.android.tv.utils.SyncFiles.isExcludedFromStrictSync(path));
        for (String path : Arrays.asList("WebHTV/RemoteTrustOther/keys", "TV/CustomCsp/config.js", "TV/cookie"))
            assertFalse(path, com.fongmi.android.tv.utils.SyncFiles.isExcludedFromStrictSync(path));
    }
    @Test public void oversizedFileFailsExplicitly()throws Exception{
        Access a=new Access();a.put(false,"TV/blob");try(RandomAccessFile file=new RandomAccessFile(new File(a.shared,"TV/blob"),"rw")){file.setLength(WebDavFileIO.MAX_FILE+1);}try(WebDavFileAdapter d=new WebDavFileAdapter(a)){assertThrows(IOException.class,()->d.capture(EnumSet.of(WebDavModule.SPIDER)));}
    }
    @Test public void learnedPreferenceDeletionIsLogicalAndRecreationKeepsBinding()throws Exception{
        Access a=new Access();a.learned.add("app/shared_prefs/session.xml");a.prefs.put("session",Collections.singletonMap("live","not flushed"));try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.LOGIN_STATE));String key="file/login/app/shared_prefs/session.xml";assertTrue(s.items.containsKey(key));assertTrue(d.apply(Collections.emptyMap(),Collections.singleton(key),s).applied.contains(key));WebDavSnapshot gone=d.capture(EnumSet.of(WebDavModule.LOGIN_STATE));assertFalse(gone.items.containsKey(key));assertTrue(gone.activeBindings.contains(s.items.get(key).binding));}
    }
    @Test public void wallpaperDeletionKeepsEmptyRootActiveAndAdapterReopens()throws Exception{
        Access a=new Access();a.put(true,"files/wallpaper_custom.jpg");WebDavFileAdapter d=new WebDavFileAdapter(a);WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.WALLPAPER));String key="file/wallpaper/wallpaper_custom.jpg";assertTrue(d.apply(Collections.emptyMap(),Collections.singleton(key),s).applied.contains(key));WebDavSnapshot after=d.capture(EnumSet.of(WebDavModule.WALLPAPER));assertTrue(after.activeBindings.contains(s.items.get(key).binding));d.close();assertTrue(d.capture(EnumSet.of(WebDavModule.WALLPAPER)).items.isEmpty());d.close();
    }
    @Test public void recreatedSourceAndChangedSelectionInvalidateBindings()throws Exception{
        Access a=new Access();a.put(false,"TV/blob");try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot s=d.capture(EnumSet.of(WebDavModule.SPIDER));String key="file/shared/TV/blob",binding=s.items.get(key).binding;File root=new File(a.shared,"TV");assertTrue(root.renameTo(new File(a.shared,"TV-old")));a.put(false,"TV/blob");WebDavSnapshot recreated=d.capture(EnumSet.of(WebDavModule.SPIDER));assertNotEquals(binding,recreated.items.get(key).binding);assertTrue(d.apply(Collections.singletonMap(key,new WebDavItem(key,WebDavModule.SPIDER,new byte[]{1},0,"")),Collections.emptySet(),s).applied.isEmpty());a.custom.add("Other");assertNotEquals(recreated.items.get(key).binding,d.capture(EnumSet.of(WebDavModule.SPIDER)).items.get(key).binding);}
    }
    @Test public void successfulWholeRunCleansOnlyItsSuccessfulRecoveries()throws Exception{
        Access a=new Access();a.put(false,"TV/blob");File recovery=new File(a.stage.getParentFile(),"webdav-file-recovery");
        for(boolean complete:new boolean[]{false,true})try(WebDavFileAdapter d=new WebDavFileAdapter(a)){WebDavSnapshot snapshot=d.capture(EnumSet.of(WebDavModule.SPIDER));String key="file/shared/TV/blob";assertTrue(d.apply(Collections.singletonMap(key,new WebDavItem(key,WebDavModule.SPIDER,new byte[]{(byte)(complete?2:1)},0,"")),Collections.emptySet(),snapshot).applied.contains(key));d.finish(complete);assertEquals(2,Objects.requireNonNull(recovery.listFiles()).length);}
        assertEquals(2,Objects.requireNonNull(recovery.listFiles()).length);
    }
}
