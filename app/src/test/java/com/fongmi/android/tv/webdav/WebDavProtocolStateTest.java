package com.fongmi.android.tv.webdav;

import org.junit.Test;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import static org.junit.Assert.*;
import static com.fongmi.android.tv.webdav.WebDavProtocolState.*;

public class WebDavProtocolStateTest {
    @Test public void readsWritesBoundedInlineAndPreservesClockCopy() throws Exception {
        byte[] data=new byte[MAX_INLINE]; Version version=version("pref/value",false,data,true);
        WebDavProtocolState state=new WebDavProtocolState();state.generation=1;
        state.entries.put("pref/value",new Entry(WebDavModule.SETTINGS,Collections.singletonList(version)));
        ByteArrayOutputStream out=new ByteArrayOutputStream();state.write(out,()->{});
        assertEquals(0x44415602,new DataInputStream(new ByteArrayInputStream(out.toByteArray())).readInt());
        WebDavProtocolState read=read(out.toByteArray());assertArrayEquals(data,read.entries.get("pref/value").versions.get(0).inline);
        assertArrayEquals(data,version.withClock(new TreeMap<>(version.clock)).inline);
        assertNull(new WebDavJournal.Baseline(WebDavModule.SETTINGS,version,"binding").version.inline);
        ByteArrayOutputStream journal=new ByteArrayOutputStream();writeVersion(new DataOutputStream(journal),version);
        assertFalse(Arrays.equals(out.toByteArray(),journal.toByteArray()));
    }

    @Test public void writerRejectsOversizedInlinePayload() throws Exception {
        byte[] data=new byte[8193];Version v=version("pref/too-large",false,data,true);WebDavProtocolState state=new WebDavProtocolState();state.entries.put("pref/too-large",new Entry(WebDavModule.SETTINGS,Collections.singletonList(v)));
        assertThrows(IOException.class,()->state.write(new ByteArrayOutputStream(),()->{}));
    }

    @Test public void rejectsMalformedStorageFileTombstoneHashSizeAndTruncation() throws Exception {
        assertBad(row("pref/x",false,new byte[]{1},3,1));
        assertBad(row("pref/x",true,new byte[]{1},1,1));
        assertBad(tombstoneInline());
        assertBad(row("pref/x",false,new byte[]{1},1,2));
        assertBad(row("pref/x",false,new byte[8193],1,8193));
        assertBad(row("pref/x",false,new byte[]{1},1,1,true));
        byte[] valid=row("pref/x",false,new byte[]{1},1,1);
        assertThrows(IOException.class,()->read(Arrays.copyOf(valid,valid.length-1)));
        byte[] trailing=Arrays.copyOf(valid,valid.length+1);assertThrows(IOException.class,()->read(trailing));
    }

    @Test public void enforcesAggregateInlineBudgetAcrossVersions() throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(bytes);
        out.writeInt(0x44415602);out.writeLong(1);out.writeInt(513);
        for(int i=0;i<513;i++){
            String key=String.format(Locale.ROOT,"pref/%04d",i);byte[] payload=new byte[8192];
            out.writeUTF(key);out.writeUTF("settings");out.writeInt(1);
            out.writeUTF(newId());out.writeInt(1);out.writeUTF(newId());out.writeLong(1);out.writeLong(0);out.writeByte(1);
            out.writeUTF(newId());out.writeLong(payload.length);out.write(MessageDigest.getInstance("SHA-256").digest(payload));
            out.writeByte(1);out.writeInt(payload.length);out.write(payload);
        }
        assertThrows(IOException.class,()->read(bytes.toByteArray()));
    }

    @Test public void rejectsUnknownFormatsModulesDuplicateKeysAndOversizedPayloads() throws Exception {
        assertThrows(IOException.class,()->read(new byte[]{1,2,3,4}));
        assertThrows(IOException.class,()->read(manifest("notAModule","key",0,1)));
        assertThrows(IOException.class,()->read(manifest("settings","key",MAX_DATA+1,1)));
        assertThrows(IOException.class,()->read(manifest("settings","key",0,2)));
        assertThrows(IOException.class,()->read(manifest("settings","file/shared/TV/CustomCsp/a",0,1)));
        byte[] valid=manifest("settings","key",0,1);assertEquals(1,read(valid).entries.size());
        assertThrows(IOException.class,()->read(Arrays.copyOf(valid,valid.length+1)));
        assertThrows(IOException.class,()->read(Arrays.copyOf(valid,valid.length-1)));
    }

    @Test public void canonicalAliasPolicyRejectsSpoofedOwnersAndNonHashKeys() {
        Set<WebDavModule> all=EnumSet.allOf(WebDavModule.class);
        assertFalse(WebDavModule.enables("pref/cache/not-a-hash",WebDavModule.WEB_HOME,all));
        assertFalse(WebDavModule.enables("pref/accounts",WebDavModule.LOGIN_STATE,all));
        assertFalse(WebDavModule.enables("file/shared/TV/CustomCsp/a",WebDavModule.SPIDER,all));
        assertFalse(WebDavModule.enables("file/shared/TV/CustomCsp-lookalike/a",WebDavModule.CONFIG,Collections.singleton(WebDavModule.SPIDER)));
        assertTrue(WebDavModule.enables("file/shared/TV/CustomCsp",WebDavModule.CONFIG,Collections.singleton(WebDavModule.SPIDER)));
    }

    @Test public void vectorJoinPreservesConcurrentActorsAndRejectsActorOverflow() throws Exception {
        SortedMap<String,Long>a=new TreeMap<>(),b=new TreeMap<>();a.put(newId(),2L);b.put(newId(),1L);
        Version first=new Version(newId(),a,null,null,0,0,false),second=new Version(newId(),b,null,null,0,0,false);
        SortedMap<String,Long>both=join(Arrays.asList(first,second));assertTrue(dominates(both,a));assertTrue(dominates(both,b));
        for(int i=0;i<MAX_ACTORS;i++)b.put(newId(),1L);assertThrows(IOException.class,()->join(Arrays.asList(first,second)));
    }

    private static Version version(String key,boolean file,byte[] data,boolean goodHash)throws Exception{
        SortedMap<String,Long> clock=new TreeMap<>();clock.put(newId(),1L);byte[] hash=MessageDigest.getInstance("SHA-256").digest(goodHash?data:new byte[]{2});
        return new Version(newId(),clock,newId(),hash,data.length,1,file,data);
    }
    private static byte[] row(String key,boolean file,byte[] data,int storage,int declared)throws Exception{return row(key,file,data,storage,declared,false);}
    private static byte[] row(String key,boolean file,byte[] data,int storage,int declared,boolean badHash)throws Exception{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(bytes);out.writeInt(0x44415602);out.writeLong(1);out.writeInt(1);
        out.writeUTF(key);out.writeUTF("settings");out.writeInt(1);out.writeUTF(newId());out.writeInt(1);out.writeUTF(newId());out.writeLong(1);out.writeLong(1);out.writeByte(file?2:1);
        out.writeUTF(newId());out.writeLong(declared);byte[] hash=MessageDigest.getInstance("SHA-256").digest(data);if(badHash)hash[0]^=1;out.write(hash);out.writeByte(storage);
        if(storage==1){out.writeInt(data.length);out.write(data);}return bytes.toByteArray();
    }
    private static byte[] tombstoneInline()throws Exception{ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream o=new DataOutputStream(b);o.writeInt(0x44415602);o.writeLong(1);o.writeInt(1);o.writeUTF("pref/x");o.writeUTF("settings");o.writeInt(1);o.writeUTF(newId());o.writeInt(1);o.writeUTF(newId());o.writeLong(1);o.writeLong(1);o.writeByte(0);o.writeByte(1);o.writeInt(1);o.writeByte(1);return b.toByteArray();}
    private static void assertBad(byte[] bytes){assertThrows(IOException.class,()->read(bytes));}
    private static WebDavProtocolState read(byte[] data)throws IOException{return WebDavProtocolState.read(new ByteArrayInputStream(data),()->{});}
    private static byte[] manifest(String module,String key,long size,int rows)throws IOException{
        ByteArrayOutputStream body=new ByteArrayOutputStream();DataOutputStream out=new DataOutputStream(body);out.writeInt(0x44415602);out.writeLong(1);out.writeInt(rows);
        for(int i=0;i<rows;i++){out.writeUTF(key);out.writeUTF(module);out.writeInt(1);out.writeUTF(newId());out.writeInt(1);out.writeUTF(newId());out.writeLong(1);out.writeLong(0);out.writeByte(1);out.writeUTF(newId());out.writeLong(size);out.write(new byte[32]);out.writeByte(0);}
        return body.toByteArray();
    }
}
