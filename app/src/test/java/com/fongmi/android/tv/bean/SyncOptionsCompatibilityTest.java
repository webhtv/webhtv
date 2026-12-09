package com.fongmi.android.tv.bean;
import com.fongmi.android.tv.server.LanSyncProtocol;
import org.junit.Test;
import static org.junit.Assert.*;
public class SyncOptionsCompatibilityTest {
 @Test public void absentOptionsNeverEnableSensitiveDefaults() {
  SyncOptions o = SyncOptions.fromSync(LanSyncProtocol.options("{\"history\":true}", false));
  assertTrue(o.isHistory()); assertFalse(o.isConfig()); assertFalse(o.isSpider()); assertFalse(o.isLoginState()); assertFalse(o.isWebHome()); assertEquals("", o.getPaths());
 }
 @Test public void legacyIntersectionExplicitlyDisablesEveryOtherFeature() {
  var requested = LanSyncProtocol.options("{\"config\":true,\"history\":true,\"loginState\":true,\"paths\":\"/secret\"}", false);
  var selected = LanSyncProtocol.legacy().select(requested);
  assertTrue(selected.get("history").getAsBoolean()); assertFalse(selected.get("loginState").getAsBoolean()); assertEquals("", selected.get("paths").getAsString());
  assertEquals(java.util.List.of("loginState", "paths"), LanSyncProtocol.excluded(requested, selected));
 }
 @Test public void basicConfigNeverCreatesImplicitCustomCspArchive() {
  SyncOptions o=SyncOptions.fromSync(LanSyncProtocol.options("{\"config\":true}",true)).basicSync(true);
  assertFalse(o.hasSyncFiles());
  assertFalse(o.syncJson().has("basicSync"));
 }
 @Test public void malformedOrSensitiveLegacyOptionsFail() {
  for(String json : new String[]{"null", "{\"history\":null}", "{\"history\":\"true\"}", "{\"loginState\":true}", "{\"future\":true}"}) {
   assertThrows(LanSyncProtocol.ProtocolException.class, () -> LanSyncProtocol.options(json, true));
  }
 }
 @Test public void legacyDatabaseSyncRequiresPortableConfigMapping() {
  assertThrows(LanSyncProtocol.ProtocolException.class,()->LanSyncProtocol.requireLegacyConfig(LanSyncProtocol.options("{\"history\":true}",false)));
  LanSyncProtocol.requireLegacyConfig(LanSyncProtocol.options("{\"config\":true,\"history\":true}",false));
 }
 @Test public void oldInertPathsDoNotEnableFilesButSelectedSpiderStillFails() {
  var options=LanSyncProtocol.options("{\"config\":true,\"history\":true,\"spider\":false,\"paths\":\"TV/CustomCsp\"}",true);
  assertEquals("",options.get("paths").getAsString());
  assertFalse(options.get("spider").getAsBoolean());
  assertThrows(LanSyncProtocol.ProtocolException.class,()->LanSyncProtocol.options("{\"config\":true,\"spider\":true,\"paths\":\"TV\"}",true));
 }
}
