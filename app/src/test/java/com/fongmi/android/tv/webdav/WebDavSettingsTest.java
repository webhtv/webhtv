package com.fongmi.android.tv.webdav;
import org.junit.Test;
import java.util.EnumSet;
import java.util.Set;
import static org.junit.Assert.*;
public class WebDavSettingsTest {
    private WebDavSettings.Options options(String url, String user, boolean anonymous) {
        return new WebDavSettings.Options(url,user,"server-secret","shared secret",anonymous,false,EnumSet.allOf(WebDavModule.class));
    }
    @Test public void defaultsPreserveParityWithoutEnablingAutomatic() {
        WebDavSettings.Options value=WebDavSettings.defaults();
        assertFalse(value.automatic); assertFalse(value.anonymous); assertFalse(value.encrypted);
        assertEquals(7,value.modules.size());
        assertTrue(value.modules.contains(WebDavModule.LOGIN_STATE));
        assertFalse(value.modules.contains(WebDavModule.TRACKS));
        assertFalse(value.modules.contains(WebDavModule.DEVICES));
        assertFalse(value.modules.contains(WebDavModule.WALLPAPER));
        assertEquals(13,WebDavModule.values().length);
    }
    @Test public void onlyScopeChangesResetBaseline() {
        WebDavSettings.Options original=options("https://example.test/","alice",false);
        assertFalse(WebDavSettings.resetsBaseline(original,options("https://example.test/","alice",false)));
        assertTrue(WebDavSettings.resetsBaseline(original,options("https://example.test/","bob",false)));
        WebDavSettings.Options reduced=new WebDavSettings.Options(original.url,original.username,original.password,original.passphrase,false,false,EnumSet.of(WebDavModule.CONFIG));
        assertTrue(WebDavSettings.resetsBaseline(original,reduced));
        assertTrue(WebDavSettings.resetsBaseline(reduced,original));
        WebDavSettings.Options differentVault=new WebDavSettings.Options(original.url,original.username,original.password,"new secret",false,false,original.modules);
        assertTrue(WebDavSettings.resetsBaseline(original,differentVault));
    }
    @Test public void modulesCannotChangeOutsideOptions() {
        Set<WebDavModule> original=EnumSet.of(WebDavModule.CONFIG);
        WebDavSettings.Options value=new WebDavSettings.Options("","","","",false,false,original);
        original.clear(); assertTrue(value.modules.contains(WebDavModule.CONFIG));
        assertThrows(UnsupportedOperationException.class,()->value.modules.clear());
    }
    @Test public void acceptsExplicitHttpCollectionAndResetsBindingOnSchemeChange() throws Exception {
        WebDavSettings.Options plain=WebDavSettings.validate(options(" http://nas.local:5005/dav ","alice",false));
        assertEquals("http://nas.local:5005/dav/",plain.url);
        WebDavSettings.Options secure=WebDavSettings.validate(options("https://nas.local:5005/dav/","alice",false));
        assertTrue(WebDavSettings.resetsBaseline(secure,plain));
    }
    @Test public void rejectsUnsafeEndpointForms() {
        for(String url:new String[]{"nas.local:5005/dav","ftp://example.test/dav","https://u:p@example.test/dav","https://example.test/dav?q=secret","https://example.test/dav#secret","file:///tmp/a","https://example.test:0/","https://example.test:70000/"})
            assertThrows(url,Exception.class,()->WebDavSettings.validate(options(url,"alice",false)));
    }
    @Test public void explicitAnonymousClearsUnusedCredentials() throws Exception {
        WebDavSettings.Options value=WebDavSettings.validate(options(" https://example.test/dav ","alice",true));
        assertEquals("https://example.test/dav/",value.url); assertEquals("",value.username); assertEquals("",value.password);
        assertThrows(Exception.class,()->WebDavSettings.validate(options("https://example.test/dav","",false)));
    }
    @Test public void requiresPassphraseOnlyWhenEncryptionIsEnabled() throws Exception {
        WebDavSettings.Options plain=WebDavSettings.validate(new WebDavSettings.Options("https://example.test/","u","p","",false,false,false,EnumSet.allOf(WebDavModule.class)));
        assertFalse(plain.encrypted); assertEquals("",plain.passphrase);
        assertThrows(Exception.class,()->WebDavSettings.validate(new WebDavSettings.Options("https://example.test/","u","p","",false,false,true,EnumSet.allOf(WebDavModule.class))));
    }
    @Test public void rejectsEmptyModuleSelectionInEitherMode() {
        for (boolean encrypted : new boolean[]{false, true})
            assertThrows(Exception.class, () -> WebDavSettings.validate(new WebDavSettings.Options("https://example.test/", "u", "p", "shared secret", false, false, encrypted, EnumSet.noneOf(WebDavModule.class))));
    }
    @Test public void damagedStoredRecordNeverCachesOptions() throws Exception {
        java.lang.reflect.Field cache=WebDavSettings.class.getDeclaredField("cached"); cache.setAccessible(true);
        Object previous=cache.get(null);
        java.lang.reflect.Method restore=WebDavSettings.class.getDeclaredMethod("restore",java.io.DataInputStream.class); restore.setAccessible(true);
        try {
            for (int damage=0; damage<3; damage++) {
                java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                java.io.DataOutputStream output=new java.io.DataOutputStream(bytes);
                output.writeInt(damage==2 ? 3 : 2); output.writeUTF("device"); output.writeUTF("epoch");
                output.writeBoolean(false); output.writeBoolean(false); output.writeLong(123L);
                WebDavSettings.writeOptions(output,WebDavSettings.defaults()); output.flush();
                byte[] encoded=bytes.toByteArray();
                encoded=java.util.Arrays.copyOf(encoded,encoded.length+(damage==1 ? -1 : 1));
                cache.set(null,null);
                for (int attempt=0; attempt<2; attempt++) {
                    java.io.DataInputStream input=new java.io.DataInputStream(new java.io.ByteArrayInputStream(encoded));
                    assertThrows(java.lang.reflect.InvocationTargetException.class,()->restore.invoke(null,input));
                    assertNull(cache.get(null));
                }
            }
        } finally { cache.set(null,previous); }
    }
    @Test public void legacyStoredRecordRetainsCredentialsAndEncryptedMode() throws Exception {
        String[] names={"cached","device","selectionEpoch","historyAllowed","incognito","success"};
        java.lang.reflect.Field[] fields=new java.lang.reflect.Field[names.length];
        Object[] previous=new Object[names.length];
        for (int i=0;i<names.length;i++) {
            fields[i]=WebDavSettings.class.getDeclaredField(names[i]); fields[i].setAccessible(true);
            previous[i]=fields[i].get(null);
        }
        java.lang.reflect.Method restore=WebDavSettings.class.getDeclaredMethod("restore",java.io.DataInputStream.class); restore.setAccessible(true);
        try {
            restore.invoke(null,new java.io.DataInputStream(new java.io.ByteArrayInputStream(legacyRecord())));
            WebDavSettings.Options value=WebDavSettings.get();
            assertEquals("https://example.test/dav/",value.url); assertEquals("alice",value.username);
            assertEquals("credential",value.password); assertEquals("shared secret",value.passphrase);
            assertFalse(value.anonymous); assertTrue(value.automatic); assertTrue(value.encrypted);
            assertEquals(EnumSet.of(WebDavModule.CONFIG),value.modules);
            assertEquals("legacy-device",WebDavSettings.deviceId()); assertEquals("legacy-epoch",WebDavSettings.selectionEpoch());
            assertEquals(123L,WebDavSettings.lastSuccess());
            WebDavSettings.Options plain=WebDavSettings.validate(new WebDavSettings.Options(value.url,value.username,value.password,"",false,false,false,value.modules));
            assertFalse(plain.encrypted); assertTrue(WebDavSettings.resetsBaseline(value,plain));
        } finally { for (int i=0;i<fields.length;i++) fields[i].set(null,previous[i]); }
    }
    @Test public void damagedLegacyRecordDoesNotCachePartialSettings() throws Exception {
        java.lang.reflect.Field cache=WebDavSettings.class.getDeclaredField("cached"); cache.setAccessible(true);
        Object previous=cache.get(null);
        java.lang.reflect.Method restore=WebDavSettings.class.getDeclaredMethod("restore",java.io.DataInputStream.class); restore.setAccessible(true);
        try {
            for (int delta : new int[]{-1,1}) {
                byte[] encoded=legacyRecord(); encoded=java.util.Arrays.copyOf(encoded,encoded.length+delta);
                cache.set(null,null);
                java.io.DataInputStream input=new java.io.DataInputStream(new java.io.ByteArrayInputStream(encoded));
                assertThrows(java.lang.reflect.InvocationTargetException.class,()->restore.invoke(null,input));
                assertNull(cache.get(null));
            }
        } finally { cache.set(null,previous); }
    }
    private static byte[] legacyRecord() throws Exception {
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream output=new java.io.DataOutputStream(bytes);
        output.writeInt(1); output.writeUTF("legacy-device"); output.writeUTF("legacy-epoch");
        output.writeBoolean(true); output.writeBoolean(false); output.writeLong(123L);
        output.writeUTF("https://example.test/dav/"); output.writeUTF("alice"); output.writeUTF("credential"); output.writeUTF("shared secret");
        output.writeBoolean(false); output.writeBoolean(true); output.writeInt(1); output.writeUTF(WebDavModule.CONFIG.name()); output.flush();
        return bytes.toByteArray();
    }
    @Test public void encodedOptionsRoundTripEncryptionMode() throws Exception {
        WebDavSettings.Options original=new WebDavSettings.Options("https://example.test/","alice","credential","",false,true,false,EnumSet.allOf(WebDavModule.class));
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream output=new java.io.DataOutputStream(bytes);
        WebDavSettings.writeOptions(output,original); output.flush();
        WebDavSettings.Options decoded=WebDavSettings.readOptions(new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(original.url,decoded.url); assertEquals(original.username,decoded.username);
        assertEquals(original.password,decoded.password); assertEquals(original.modules,decoded.modules);
        assertEquals(original.automatic,decoded.automatic); assertEquals(original.encrypted,decoded.encrypted);
    }
    @Test public void encryptionModeResetsBaselineAndLegacyConstructorRemainsEncrypted() {
        WebDavSettings.Options plain=new WebDavSettings.Options("https://example.test/","u","p","",false,false,false,EnumSet.allOf(WebDavModule.class));
        WebDavSettings.Options encrypted=new WebDavSettings.Options("https://example.test/","u","p","shared secret",false,false,true,EnumSet.allOf(WebDavModule.class));
        assertTrue(WebDavSettings.resetsBaseline(plain,encrypted));
        assertTrue(WebDavSettings.resetsBaseline(encrypted,plain));
        assertTrue(options("https://example.test/","u",false).encrypted);
    }
}
