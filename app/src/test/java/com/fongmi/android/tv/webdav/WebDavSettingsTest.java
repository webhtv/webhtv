package com.fongmi.android.tv.webdav;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.EnumSet;
import java.util.Set;
import static org.junit.Assert.*;
public class WebDavSettingsTest {
    @Test public void independentlyCreatedOptionsHaveValueEqualityWithoutExposingCredentials() {
        WebDavSettings.Options a=new WebDavSettings.Options("https://example.test/dav/","user","private","",false,true,false,EnumSet.of(WebDavModule.HISTORY),true,true,true,true);
        WebDavSettings.Options b=new WebDavSettings.Options(a.url,a.username,a.password,a.passphrase,a.anonymous,a.automatic,a.encrypted,EnumSet.copyOf(a.modules),a.pcSharing,a.pcHistory,a.pcSubscriptions,a.pcFavorites);
        assertTrue("separate objects with unchanged fields must compare equal",a.equals(b));
        assertEquals(a.hashCode(),b.hashCode());
        assertFalse(a.equals(null));
        assertFalse(a.equals("not options"));
        for (int changed=0;changed<12;changed++) {
            WebDavSettings.Options other=new WebDavSettings.Options(changed==0?a.url+"other":a.url,changed==1?"other":a.username,
                    changed==2?"different":a.password,changed==3?"different":a.passphrase,
                    changed==4?!a.anonymous:a.anonymous,changed==5?!a.automatic:a.automatic,changed==6?!a.encrypted:a.encrypted,
                    changed==7?EnumSet.of(WebDavModule.KEEP):a.modules,changed==8?!a.pcSharing:a.pcSharing,
                    changed==9?!a.pcHistory:a.pcHistory,changed==10?!a.pcSubscriptions:a.pcSubscriptions,changed==11?!a.pcFavorites:a.pcFavorites);
            assertFalse("field "+changed+" cannot be ignored",a.equals(other));
        }
    }

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();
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
        String[] names={"cached","device","selectionEpoch","pcSelectionEpoch","historyAllowed","incognito","success"};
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
    @Test public void pcOffWritesFormatAcceptedByPreBridgeReaderEvenAfterPcWasEnabled() throws Exception {
        try (SettingsFields state=new SettingsFields()) {
            restoreCredential(legacyRecord());
            WebDavSettings.Options neverEnabled=WebDavSettings.get();
            assertOldReaderCanOpen(encode(neverEnabled,321L),neverEnabled,"legacy-device","legacy-epoch",321L);

            restoreCredential(pcCredential("old-pc-epoch",true,false));
            WebDavSettings.Options closed=pcOptions(EnumSet.of(WebDavModule.KEEP),false,false,true,false,true);
            Method persist=WebDavSettings.class.getDeclaredMethod("persist",WebDavSettings.Options.class,long.class,boolean.class,
                    File.class,WebDavSettings.CredentialWriter.class);
            persist.setAccessible(true);
            byte[][] committed=new byte[1][];
            WebDavSettings.CredentialWriter writer=(bytes,verify)->{
                assertTrue("Confirm downgrade write before reporting success",verify);
                committed[0]=bytes.clone();
            };
            persist.invoke(null,closed,654L,true,temporary.newFolder(),writer);
            assertOldReaderCanOpen(committed[0],closed,"fixture-device","fixture-epoch",654L);
        }
    }
    @Test public void failedEnteringAndExitingPrivacyCannotReviveOldPcEpochAfterRestart() throws Exception {
        verifyFailedPrivacyWrites(false);
    }
    @Test public void failedHistoryChangesCannotReviveOldPcEpochAfterRestart() throws Exception {
        verifyFailedPrivacyWrites(true);
    }
    private void verifyFailedPrivacyWrites(boolean history) throws Exception {
        try (SettingsFields state=new SettingsFields()) {
            File witness=temporary.newFile();
            String oldEpoch="old-pc-epoch";
            try (DataOutputStream out=new DataOutputStream(new FileOutputStream(witness))) { out.writeUTF(oldEpoch); }
            byte[] old=pcCredential(oldEpoch,true,false);
            restoreAuthorized(old,witness);
            assertEquals(oldEpoch,WebDavSettings.pcSelectionEpoch());

            IOException disk=new IOException("fixture credential write failed");
            assertSame(disk,assertThrows(IOException.class,()->WebDavSettings.updatePrivacyBaseline(!history,!history,true,witness,(bytes,verify)->{assertTrue(verify);throw disk;})));
            assertDeniedPcEpoch();
            assertSame(disk,assertThrows(IOException.class,()->WebDavSettings.updatePrivacyBaseline(true,false,true,witness,(bytes,verify)->{assertTrue(verify);throw disk;})));
            assertDeniedPcEpoch();
            state.clearCache();
            restoreAuthorized(old,witness);
            assertDeniedPcEpoch();
            assertEquals("fixture-epoch",WebDavSettings.selectionEpoch());
            assertEquals(456L,WebDavSettings.lastSuccess());

            byte[][] committed=new byte[1][];
            WebDavSettings.updatePrivacyBaseline(true,false,false,witness,(bytes,verify)->{assertTrue(verify);committed[0]=bytes.clone();});
            String recovered=WebDavSettings.pcSelectionEpoch();
            assertNotEquals(oldEpoch,recovered);
            state.clearCache();
            restoreAuthorized(committed[0],witness);
            assertEquals(recovered,WebDavSettings.pcSelectionEpoch());
            assertEquals("fixture-epoch",WebDavSettings.selectionEpoch());
        }
    }
    private static void assertDeniedPcEpoch() {
        assertNull(WebDavSettings.cachedPcFavoriteEpoch());
        assertThrows(IllegalStateException.class,WebDavSettings::pcSelectionEpoch);
    }
    private static void assertOldReaderCanOpen(byte[] bytes,WebDavSettings.Options value,
                                               String device,String epoch,long time) throws Exception {
        try (DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes))) {
            assertEquals("pre-bridge credential reader accepts only versions 1/2",2,in.readInt());
            assertEquals(device,in.readUTF()); assertEquals(epoch,in.readUTF());
            assertTrue(in.readBoolean()); assertFalse(in.readBoolean()); assertEquals(time,in.readLong());
            assertEquals(value.url,in.readUTF()); assertEquals(value.username,in.readUTF());
            assertEquals(value.password,in.readUTF()); assertEquals(value.passphrase,in.readUTF());
            assertEquals(value.anonymous,in.readBoolean()); assertEquals(value.automatic,in.readBoolean());
            assertEquals(value.encrypted,in.readBoolean()); assertEquals(value.modules.size(),in.readInt());
            for (WebDavModule module : value.modules) assertEquals(module.name(),in.readUTF());
            assertEquals("v2 reader rejects trailing bytes",-1,in.read());
        }
    }
    private static byte[] pcCredential(String epoch,boolean allowed,boolean privateMode) throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (DataOutputStream out=new DataOutputStream(bytes)) {
            out.writeInt(3); out.writeUTF("fixture-device"); out.writeUTF("fixture-epoch");
            out.writeBoolean(allowed); out.writeBoolean(privateMode); out.writeLong(456L);
            out.writeUTF("https://example.test/dav/"); out.writeUTF("alice"); out.writeUTF("credential"); out.writeUTF("shared secret");
            out.writeBoolean(false); out.writeBoolean(true); out.writeBoolean(false);
            out.writeInt(1); out.writeUTF(WebDavModule.KEEP.name());
            out.writeBoolean(true); out.writeBoolean(false); out.writeBoolean(false); out.writeBoolean(true); out.writeUTF(epoch);
        }
        return bytes.toByteArray();
    }
    private static void restoreCredential(byte[] bytes) throws Exception {
        Method restore=WebDavSettings.class.getDeclaredMethod("restore",DataInputStream.class);
        restore.setAccessible(true);
        restore.invoke(null,new DataInputStream(new ByteArrayInputStream(bytes)));
    }
    private static void restoreAuthorized(byte[] bytes,File witness) throws Exception {
        WebDavSettings.restoreAuthorized(new DataInputStream(new ByteArrayInputStream(bytes)),witness);
    }
    private static byte[] encode(WebDavSettings.Options options,long time) throws Exception {
        Method encode=WebDavSettings.class.getDeclaredMethod("encodeSettings",WebDavSettings.Options.class,long.class,String.class);
        encode.setAccessible(true);
        return (byte[])encode.invoke(null,options,time,options.pcSharing ? WebDavSettings.pcSelectionEpoch() : null);
    }
    private static final class SettingsFields implements AutoCloseable {
        private final String[] names={"cached","device","selectionEpoch","pcSelectionEpoch","historyAllowed","incognito","success"};
        private final Field[] fields=new Field[names.length];
        private final Object[] previous=new Object[names.length];
        SettingsFields() throws Exception {
            for (int i=0;i<names.length;i++) {
                fields[i]=WebDavSettings.class.getDeclaredField(names[i]); fields[i].setAccessible(true);
                previous[i]=fields[i].get(null);
            }
        }
        void clearCache() throws Exception { fields[0].set(null,null); fields[3].set(null,null); }
        @Override public void close() throws Exception {
            for (int i=0;i<fields.length;i++) fields[i].set(null,previous[i]);
        }
    }
    @Test public void versionThreeRestoresPcOnlySelectionAndCredentialMetadata() throws Exception {
        WebDavSettings.Options stored=restoredPcFixture(3);
        assertEquals("https://example.test/dav/",stored.url);
        assertEquals("alice",stored.username);
        assertEquals("credential",stored.password);
        assertTrue(stored.modules.isEmpty());
        assertArrayEquals(new boolean[]{true,true,false,true},pcFlags(WebDavSettings.validate(stored)));
    }
    @Test public void olderRecordsAndConstructorsNeverGrantPcConsent() throws Exception {
        for (int version : new int[]{1,2}) {
            WebDavSettings.Options stored=restoredPcFixture(version);
            assertArrayEquals(new boolean[4],pcFlags(stored));
            assertEquals(version==1,stored.encrypted);
            assertEquals(EnumSet.of(WebDavModule.KEEP),stored.modules);
        }
        assertArrayEquals(new boolean[4],pcFlags(WebDavSettings.defaults()));
        assertArrayEquals(new boolean[4],pcFlags(options("https://example.test/","alice",false)));
    }
    @Test public void pcOnlyRequiresEnabledUnencryptedSharingWithACategory() throws Exception {
        Set<WebDavModule> none=EnumSet.noneOf(WebDavModule.class);
        assertThrows(IllegalArgumentException.class,()->WebDavSettings.validate(pcOptions(none,true,true,true,false,false)));
        assertThrows(IllegalArgumentException.class,()->WebDavSettings.validate(pcOptions(none,false,false,true,false,false)));
        assertThrows(IllegalArgumentException.class,()->WebDavSettings.validate(pcOptions(none,false,true,false,false,false)));
    }
    @Test public void pcSelectionResetsOnlyPcBaseline() throws Exception {
        Set<WebDavModule> modules=EnumSet.of(WebDavModule.KEEP);
        WebDavSettings.Options plain=pcOptions(modules,false,false,false,false,false);
        WebDavSettings.Options both=WebDavSettings.validate(pcOptions(modules,false,true,true,false,true));
        assertFalse(WebDavSettings.resetsBaseline(plain,both));
        assertTrue(WebDavSettings.resetsPcBaseline(plain,both));
        assertTrue(WebDavSettings.resetsPcBaseline(both,plain));
        assertArrayEquals(new boolean[]{true,true,false,true},pcFlags(both));
        assertFalse(WebDavSettings.resetsPcBaseline(both,pcOptions(EnumSet.of(WebDavModule.CONFIG),false,true,true,false,true)));

        WebDavSettings.Options encrypted=WebDavSettings.validate(pcOptions(modules,true,true,true,false,true));
        assertTrue(encrypted.encrypted);
        assertEquals("shared secret",encrypted.passphrase);
        assertArrayEquals(new boolean[]{true,true,false,true},pcFlags(encrypted));
        assertTrue(WebDavSettings.resetsPcBaseline(both,encrypted));
    }
    @Test public void unloadedPcFavoriteEligibilityDoesNotOpenCredentialStorage() throws Exception {
        java.lang.reflect.Field cache=WebDavSettings.class.getDeclaredField("cached"); cache.setAccessible(true);
        Object previous=cache.get(null);
        try {
            cache.set(null,null);
            assertNull(WebDavSettings.cachedPcFavoriteEpoch());
            assertNull(cache.get(null));
        } finally { cache.set(null,previous); }
    }
    @Test public void cachedPcFavoriteEligibilityRejectsDisabledScopeAndPrivateMode() throws Exception {
        java.lang.reflect.Field cache=WebDavSettings.class.getDeclaredField("cached"); cache.setAccessible(true);
        java.lang.reflect.Field epoch=WebDavSettings.class.getDeclaredField("pcSelectionEpoch"); epoch.setAccessible(true);
        java.lang.reflect.Field privateMode=WebDavSettings.class.getDeclaredField("incognito"); privateMode.setAccessible(true);
        Object previous=cache.get(null), previousEpoch=epoch.get(null), previousPrivacy=privateMode.get(null);
        Set<WebDavModule> modules=EnumSet.of(WebDavModule.KEEP);
        try {
            epoch.set(null,"fixture-epoch"); privateMode.setBoolean(null,false);
            for (WebDavSettings.Options ineligible : new WebDavSettings.Options[]{
                    pcOptions(modules,false,false,false,false,true), pcOptions(modules,false,true,true,true,false),
                    pcOptions(modules,true,true,false,false,true),
                    new WebDavSettings.Options("","alice","","",false,false,false,modules,true,false,false,true)}) {
                cache.set(null,ineligible);
                assertNull(WebDavSettings.cachedPcFavoriteEpoch());
            }
            cache.set(null,pcOptions(modules,false,true,false,false,true));
            privateMode.setBoolean(null,true);
            assertNull(WebDavSettings.cachedPcFavoriteEpoch());
            privateMode.setBoolean(null,false); epoch.set(null,null);
            assertNull(WebDavSettings.cachedPcFavoriteEpoch());
        } finally { cache.set(null,previous); epoch.set(null,previousEpoch); privateMode.set(null,previousPrivacy); }
    }
    private static WebDavSettings.Options pcOptions(Set<WebDavModule> modules,boolean encrypted,boolean sharing,
                                                     boolean history,boolean subscriptions,boolean favorites) {
        return new WebDavSettings.Options("https://example.test/","alice","credential","shared secret",false,false,encrypted,
                modules,sharing,history,subscriptions,favorites);
    }
    private static boolean[] pcFlags(WebDavSettings.Options options) {
        return new boolean[]{options.pcSharing,options.pcHistory,options.pcSubscriptions,options.pcFavorites};
    }
    private static WebDavSettings.Options restoredPcFixture(int version) throws Exception {
        String[] names={"cached","device","selectionEpoch","pcSelectionEpoch","historyAllowed","incognito","success"};
        java.lang.reflect.Field[] fields=new java.lang.reflect.Field[names.length];
        Object[] previous=new Object[names.length];
        for (int i=0;i<names.length;i++) {
            fields[i]=WebDavSettings.class.getDeclaredField(names[i]); fields[i].setAccessible(true);
            previous[i]=fields[i].get(null);
        }
        try {
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            java.io.DataOutputStream output=new java.io.DataOutputStream(bytes);
            output.writeInt(version); output.writeUTF("fixture-device"); output.writeUTF("fixture-epoch");
            output.writeBoolean(true); output.writeBoolean(false); output.writeLong(456L);
            output.writeUTF("https://example.test/dav/"); output.writeUTF("alice"); output.writeUTF("credential"); output.writeUTF("shared secret");
            output.writeBoolean(false); output.writeBoolean(true);
            if (version!=1) output.writeBoolean(false);
            output.writeInt(version==3 ? 0 : 1);
            if (version!=3) output.writeUTF(WebDavModule.KEEP.name());
            else {
                output.writeBoolean(true); output.writeBoolean(true); output.writeBoolean(false); output.writeBoolean(true);
                output.writeUTF("fixture-pc-epoch");
            }
            java.lang.reflect.Method restore=WebDavSettings.class.getDeclaredMethod("restore",java.io.DataInputStream.class); restore.setAccessible(true);
            restore.invoke(null,new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())));
            assertEquals("fixture-device",WebDavSettings.deviceId()); assertEquals("fixture-epoch",WebDavSettings.selectionEpoch());
            assertEquals(456L,WebDavSettings.lastSuccess());
            WebDavSettings.Options value=WebDavSettings.get();
            if (version==3) {
                assertEquals("fixture-pc-epoch",WebDavSettings.pcSelectionEpoch());
                assertArrayEquals(bytes.toByteArray(),encode(value,456L));
            } else assertThrows(IllegalStateException.class,WebDavSettings::pcSelectionEpoch);
            return value;
        } finally { for (int i=0;i<fields.length;i++) fields[i].set(null,previous[i]); }
    }
    @Test public void encryptionModeResetsBaselineAndLegacyConstructorRemainsEncrypted() {
        WebDavSettings.Options plain=new WebDavSettings.Options("https://example.test/","u","p","",false,false,false,EnumSet.allOf(WebDavModule.class));
        WebDavSettings.Options encrypted=new WebDavSettings.Options("https://example.test/","u","p","shared secret",false,false,true,EnumSet.allOf(WebDavModule.class));
        assertTrue(WebDavSettings.resetsBaseline(plain,encrypted));
        assertTrue(WebDavSettings.resetsBaseline(encrypted,plain));
        assertTrue(options("https://example.test/","u",false).encrypted);
    }
}
