package com.fongmi.android.tv.webdav;

import org.junit.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

public class WebDavJsonMasterCodecTest {
    private static final String ACTOR = "11111111-1111-1111-1111-111111111111";
    private static final String VERSION = "22222222-2222-2222-2222-222222222222";
    private static final String OBJECT = "33333333-3333-3333-3333-333333333333";
    private static byte[] sha(byte[] b) throws Exception { return MessageDigest.getInstance("SHA-256").digest(b); }
    private static WebDavJsonMaster sample() throws Exception {
        WebDavProtocolState s = new WebDavProtocolState(); s.generation = 7;
        SortedMap<String, Long> clock = new TreeMap<>(); clock.put(ACTOR, 1L);
        byte[] in = "inline-data".getBytes(StandardCharsets.UTF_8);
        s.entries.put("db/config/example", new WebDavProtocolState.Entry(WebDavModule.CONFIG,
                Collections.singletonList(new WebDavProtocolState.Version(VERSION, clock, OBJECT, sha(in), in.length, 9, false, in))));
        SortedMap<String, WebDavJsonMaster.PackageInfo> packages = new TreeMap<>();
        packages.put(OBJECT, new WebDavJsonMaster.PackageInfo(OBJECT, WebDavModule.CONFIG, sha(new byte[]{1}), 1, Collections.singleton(VERSION)));
        SortedMap<String, Long> retired = new TreeMap<>(); retired.put("44444444-4444-4444-4444-444444444444", 12L);
        SortedMap<String, WebDavJsonMaster.HistoryDeletion> deletes = new TreeMap<>();
        String eventId = "55555555-5555-5555-5555-555555555555";
        deletes.put(eventId, new WebDavJsonMaster.HistoryDeletion(eventId, ACTOR, 3, "item", "h", "site", "vod", 15));
        return new WebDavJsonMaster(s, packages, retired, deletes);
    }
    private static byte[] encode(WebDavJsonMaster m) throws Exception { return WebDavJsonMasterCodec.encode(m, () -> {}); }
    private static WebDavJsonMaster decode(byte[] b) throws Exception { return WebDavJsonMasterCodec.decode(b, () -> {}); }
    @Test public void inlineVersionDoesNotRequirePackageDescriptor() throws Exception {
        WebDavJsonMaster base=sample(); WebDavProtocolState original=base.state; WebDavProtocolState state=new WebDavProtocolState();state.generation=original.generation;
        WebDavProtocolState.Entry entry=original.entries.get("db/config/example");WebDavProtocolState.Version v=entry.versions.get(0);
        state.entries.put("db/config/example",new WebDavProtocolState.Entry(entry.module,Collections.singletonList(new WebDavProtocolState.Version(v.id,v.clock,v.object,v.hash,v.size,v.modifiedAt,false,v.inline))));
        WebDavJsonMaster inlineOnly=new WebDavJsonMaster(state,new TreeMap<>(),new TreeMap<>(),new TreeMap<>());
        assertEquals(0,decode(encode(inlineOnly)).packages.size());
    }
    @Test public void jsonRoundTripsAllMasterDataAndStableOrder() throws Exception {
        byte[] first = encode(sample()); WebDavJsonMaster round = decode(first);
        assertEquals(7, round.state.generation);
        assertEquals(sample().state.entries.keySet(), round.state.entries.keySet());
        assertEquals(sample().packages.keySet(), round.packages.keySet());
        assertEquals(sample().retired, round.retired);
        assertEquals(sample().historyDeletes.keySet(), round.historyDeletes.keySet());
        assertEquals("item", round.historyDeletes.get("55555555-5555-5555-5555-555555555555").scope);
        assertArrayEquals(first, encode(round));
    }
    @Test public void rejectsTamperingDuplicatePropertiesUnknownVersionAndBadHash() throws Exception {
        String json = new String(encode(sample()), StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> decode(json.replace("aW5saW5lLWRhdGE=", "dGFtcGVyZWQ=").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> decode(json.replace("\"version\":1", "\"version\":2").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> decode(json.replace("\"generation\":7", "\"generation\":7,\"generation\":8").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> decode(json.replaceFirst("[0-9a-f]{64}", "BAD").getBytes(StandardCharsets.UTF_8)));
    }
    @Test public void rejectsInlineAndManifestLimitAndTrailingBytes() throws Exception {
        WebDavJsonMaster m = sample(); WebDavProtocolState.Version v = m.state.entries.get("db/config/example").versions.get(0);
        byte[] huge = new byte[WebDavProtocolState.MAX_INLINE + 1];
        WebDavProtocolState.Entry e = new WebDavProtocolState.Entry(WebDavModule.CONFIG, Collections.singletonList(
                new WebDavProtocolState.Version(v.id, v.clock, v.object, sha(huge), huge.length, v.modifiedAt, false, huge)));
        m.state.entries.put("db/config/example", e);
        assertThrows(IOException.class, () -> encode(m));
        byte[] valid = encode(sample()); byte[] trailing = Arrays.copyOf(valid, valid.length + 1);
        assertThrows(IOException.class, () -> decode(trailing));
        assertThrows(IOException.class, () -> decode(new byte[WebDavTransport.MAX_MANIFEST + 1]));
    }
    @Test public void rejectsDeepJsonAtTheWebDavNestingLimit() {
        String nested = "[".repeat(65) + "0" + "]".repeat(65);
        IOException failure = assertThrows(IOException.class, () -> decode(nested.getBytes(StandardCharsets.UTF_8)));
        assertTrue(failure.getMessage(), failure.getMessage().contains("JSON nesting limit exceeded"));
    }
    @Test public void checksCancellationWhileParsingNestedJsonNodes() {
        String nested = "[".repeat(32) + "0" + "]".repeat(32);
        String json = "{\"extension\":[" + (nested + ",").repeat(12) + nested + "]}";
        int[] checks = {0};
        assertThrows(java.io.InterruptedIOException.class, () -> WebDavJsonMasterCodec.decode(
                json.getBytes(StandardCharsets.UTF_8), () -> { if (++checks[0] > 1) throw new java.io.InterruptedIOException("cancel"); }));
    }
    @Test public void rejectsJsonAboveTheNodeLimit() {
        String json = "[" + "null,".repeat(1_000_000) + "null]";
        IOException failure = assertThrows(IOException.class, () -> decode(json.getBytes(StandardCharsets.UTF_8)));
        assertTrue(failure.getMessage(), failure.getMessage().contains("JSON node limit exceeded"));
    }
    private static File tempDir() throws IOException { File f = File.createTempFile("dav", "dir"); if (!f.delete() || !f.mkdir()) throw new IOException(); return f; }
    private static void zip(File zip, String... paths) throws Exception {
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            for (String path : paths) { out.putNextEntry(new ZipEntry(path)); out.write(new byte[]{1,2,3}); out.closeEntry(); }
        }
    }
    @Test public void zipRoundTripsSortedMembersStreamingFiles() throws Exception {
        File dir = tempDir(), a = new File(dir,"a"), b = new File(dir,"b"), zip = new File(dir,"bundle.zip"), output = new File(dir,"out"); output.mkdir();
        try (FileOutputStream o = new FileOutputStream(a)) { o.write(new byte[]{1,2}); }
        try (FileOutputStream o = new FileOutputStream(b)) { o.write(new byte[]{3,4,5}); }
        SortedMap<String,File> members = new TreeMap<>(); members.put(VERSION,b); members.put(OBJECT,a);
        WebDavBundleCodec.pack(members, zip, () -> {});
        SortedMap<String,File> result = WebDavBundleCodec.unpack(zip, new HashSet<>(members.keySet()), output, 10, 20, () -> {});
        assertArrayEquals(new byte[]{1,2}, read(result.get(OBJECT))); assertArrayEquals(new byte[]{3,4,5}, read(result.get(VERSION)));
    }
    @Test public void zipRejectsDuplicateTraversalExtraMissingAndLimits() throws Exception {
        File dir = tempDir(), zip = new File(dir,"bad.zip"), out = new File(dir,"out"); out.mkdir(); Set<String> expected = Collections.singleton(VERSION);
        zip(zip, VERSION+".bin", OBJECT+".bin"); byte[] bytes=read(zip); byte[] from=OBJECT.getBytes(StandardCharsets.US_ASCII), to=VERSION.getBytes(StandardCharsets.US_ASCII); for(int i=0;i<=bytes.length-from.length;i++){boolean match=true;for(int j=0;j<from.length;j++)if(bytes[i+j]!=from[j]){match=false;break;}if(match){System.arraycopy(to,0,bytes,i,to.length);i+=from.length-1;}} try(FileOutputStream o=new FileOutputStream(zip)){o.write(bytes);} assertThrows(IOException.class, () -> WebDavBundleCodec.unpack(zip, expected, out, 10, 20, () -> {}));
        zip(zip, "../"+VERSION+".bin"); assertThrows(IOException.class, () -> WebDavBundleCodec.unpack(zip, expected, out, 10, 20, () -> {}));
        zip(zip, OBJECT+".bin"); assertThrows(IOException.class, () -> WebDavBundleCodec.unpack(zip, expected, out, 10, 20, () -> {}));
        File payload = new File(dir,"large"); try (FileOutputStream o = new FileOutputStream(payload)) { o.write(new byte[100]); }
        SortedMap<String,File> members = new TreeMap<>(); members.put(VERSION,payload); WebDavBundleCodec.pack(members,zip,()->{});
        assertThrows(IOException.class, () -> WebDavBundleCodec.unpack(zip, expected, out, 10, 20, () -> {}));
    }
    private static byte[] read(File f) throws IOException { ByteArrayOutputStream b=new ByteArrayOutputStream(); try(InputStream i=new FileInputStream(f)){byte[] x=new byte[32]; int n; while((n=i.read(x))>=0)b.write(x,0,n);} return b.toByteArray(); }
}
