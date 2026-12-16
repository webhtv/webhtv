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
        assertFalse(value.automatic); assertFalse(value.anonymous);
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
    @Test public void requiresPassphraseAndExplicitSelection() {
        assertThrows(Exception.class,()->WebDavSettings.validate(new WebDavSettings.Options("https://example.test/","u","p","",false,false,EnumSet.allOf(WebDavModule.class))));
        assertThrows(Exception.class,()->WebDavSettings.validate(new WebDavSettings.Options("https://example.test/","u","p","secret",false,false,EnumSet.noneOf(WebDavModule.class))));
    }
}
