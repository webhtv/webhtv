package com.fongmi.android.tv.bean;
import com.fongmi.android.tv.server.LanSyncProtocol;
import com.google.gson.JsonObject;
import org.junit.Test;
import static org.junit.Assert.*;
public class BackupSyncCompatibilityTest {
 private JsonObject json(String s) { return LanSyncProtocol.object(s); }
 @Test public void absentAndNullRowFieldsPreserveNewLocalFields() {
  var local=json("{\"key\":\"s@@v\",\"createTime\":10,\"kernelByFlag\":\"local\",\"position\":12}");
  var remote=json("{\"key\":\"s@@v\",\"createTime\":20,\"kernelByFlag\":null,\"position\":18,\"unknown\":7}");
  var merged=LanSyncProtocol.mergeRow(local,remote,"createTime",0);
  assertEquals("local",merged.get("kernelByFlag").getAsString()); assertEquals(18,merged.get("position").getAsInt());
 }
 @Test public void oldHistoryAndKeepSnapshotsCannotOverwriteNewerRows() {
  var local=json("{\"key\":\"s@@v\",\"createTime\":20,\"vodName\":\"new\"}");
  var remote=json("{\"key\":\"s@@v\",\"createTime\":10,\"vodName\":\"old\"}");
  assertEquals(local,LanSyncProtocol.mergeRow(local,remote,"createTime",0));
  assertNull(LanSyncProtocol.mergeRow(null,remote,"createTime",11));
 }
 @Test public void malformedBackupIsNotAnEmptySuccess() {
  var o=SyncOptions.fromSync(LanSyncProtocol.options("{\"history\":true}",false));
  for(String input : new String[]{"null","{broken","{\"history\":null}","{\"history\":[{\"key\":4}]}","{\"history\":[{\"key\":\"s@@v\",\"cid\":3}]}"})
   assertThrows(LanSyncProtocol.ProtocolException.class,()->Backup.fromSync(input,o));
 }
 @Test public void absentDomainsAndLegacyExtraContentAreNotDefaults() {
  var history=SyncOptions.fromSync(LanSyncProtocol.options("{\"history\":true}",false));
  assertNotNull(Backup.fromSync("{}",history));
  for (String malformed : new String[]{"{\"site\":[{}]}","{\"tmdbSeasonProgress\":[{\"updatedAt\":1}]}","{\"prefers\":{\"setting\":null}}", "{\"history\":[],\"config\":null}"})
    assertThrows(LanSyncProtocol.ProtocolException.class,()->Backup.fromSync(malformed,history));
  var basic=SyncOptions.fromSync(LanSyncProtocol.options("{\"history\":true}",true)).basicSync(true);
  assertThrows(LanSyncProtocol.ProtocolException.class,()->Backup.fromSync("{\"prefers\":{\"login_state_token\":\"secret\"}}",basic));
 }
 @Test public void portableKeySuffixMapsOnlyPeerCidAndPreservesEmbeddedSeparators() throws Exception {
  var map=Backup.class.getDeclaredMethod("mappedKey",String.class,int.class,int.class); map.setAccessible(true);
  assertEquals("s@@@v@@@4",map.invoke(null,"s@@@v@@@99",99,4));
  assertEquals("s@@@url@@@part@@@4",map.invoke(null,"s@@@url@@@part@@@99",99,4));
  assertEquals("s@@@99",map.invoke(null,"s@@@99",99,4));
 }
 @Test public void readerSuffixKeepsReaderDiscriminatorAndRemapsOnlyCidSlot() throws Exception {
  var map=Backup.class.getDeclaredMethod("mappedKey",String.class,int.class,int.class); map.setAccessible(true);
  assertEquals("s@@@v@@@4@@@reader",map.invoke(null,"s@@@v@@@99@@@reader",99,4));
  assertEquals("s@@@https://example.invalid/a@@@99@@@part@@@4@@@reader",map.invoke(null,"s@@@https://example.invalid/a@@@99@@@part@@@99@@@reader",99,4));
  assertEquals("s@@@v@@@other@@@reader",map.invoke(null,"s@@@v@@@other@@@reader",99,4));
  assertEquals("s@@@v@@@4@@@reader",map.invoke(null,"s@@@v@@@4@@@reader",99,4));
 }
 @Test public void migratedHistoryUsesLegacySiteVodDeletionIdentity() {
  var history=new com.google.gson.Gson().fromJson("{\"key\":\"B@@@v2@@@4\",\"legacyKey\":\"A@@@v1@@@99\",\"cid\":4,\"createTime\":20}",History.class);
  var deletion=new PlaybackDeleteTombstone();deletion.id="delete-A";deletion.configKey="fixture";deletion.scope="item";deletion.siteKey="a";deletion.vodId="v1";deletion.deletedAt=25;
  long cutoff=Backup.latestSyncDeletion(java.util.List.of(deletion),"fixture",4,history,99);
  assertEquals(25,cutoff);
  assertNull(LanSyncProtocol.mergeRow(null,new com.google.gson.Gson().toJsonTree(history).getAsJsonObject(),"createTime",cutoff));
 }
}
