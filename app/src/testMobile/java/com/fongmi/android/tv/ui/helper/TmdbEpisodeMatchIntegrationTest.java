package com.fongmi.android.tv.ui.helper;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.TmdbEpisode;
import org.junit.Test;
import static org.junit.Assert.*;
public class TmdbEpisodeMatchIntegrationTest {
 @Test public void manualMetadataAcceptsNonNumericSourceAndRetainsAutomatic() {
  Episode e = Episode.create("Finale", "source-url");
  TmdbEpisode automatic = new TmdbEpisode(1,"Auto","","","",0,0,0,1);
  TmdbEpisode manual = new TmdbEpisode(3,"Manual","","","",0,0,0,2);
  e.setMappedTmdbEpisode(automatic);
  e.setManualTmdbEpisode(manual, true);
  assertSame(manual,e.getTmdbEpisode());
  e.setManualTmdbDisplayName("S2 E3 · Duplicate target");
  assertEquals("S2 E3 · Duplicate target",e.getDisplayName());
  assertTrue(TmdbEpisodeMatcher.shouldApply(e,manual));
  assertFalse(TmdbEpisodeMatcher.shouldApply(e,automatic));
  assertEquals("Finale",e.getName()); assertEquals("source-url",e.getUrl());
  e.setManualTmdbEpisode(null,false);
  assertSame(automatic,e.getTmdbEpisode()); assertTrue(e.isTmdbEpisodeMapped());
 }
 @Test public void manualPermissionNeverLeaksIntoAutomaticPositionFallback() {
  Episode e=Episode.create("Finale", "url");
  TmdbEpisode row=new TmdbEpisode(1,"Row","","","",0,0,0,1);
  e.setManualTmdbEpisode(row,false);
  assertTrue(TmdbEpisodeMatcher.shouldApply(e,row,1));
  assertFalse(TmdbEpisodeMatcher.shouldApplyAutomatic(e,row,1));
 }
 @Test public void manualDisplayDoesNotChangePlaybackIdentityOrSourceIndex() {
  Episode e=Episode.create("episode 8","url"); e.setIndex(12);
  Episode other=Episode.create("episode 8","other-url");
  boolean before=e.matchesPlayback(other);
  e.setManualTmdbEpisode(new TmdbEpisode(1,"Manual","","","",0,0,0,2),false);
  assertEquals(before,e.matchesPlayback(other)); assertEquals(12,e.getIndex()); assertEquals(8,e.getNumber());
 }
 @Test public void parsedTmdbGenresRecognizeVarietyAmongMultipleGenres() {
  assertTrue(TmdbEpisodeMatcher.isVariety(com.google.gson.JsonParser.parseString("{\"genres\":[{\"name\":\"Drama\"},{\"name\":\"Reality\"}]}").getAsJsonObject()));
  assertFalse(TmdbEpisodeMatcher.isVariety(com.google.gson.JsonParser.parseString("{\"genres\":[{\"name\":\"Drama\"}]}").getAsJsonObject()));
 }
 @Test public void invalidMediaClearsManualOverlayButKeepsAutomatic() {
  Episode e=Episode.create("file","url");
  TmdbEpisode auto=new TmdbEpisode(1,"Auto","","","",0,0,0,1);
  e.setTmdbEpisode(auto); e.setManualTmdbEpisode(new TmdbEpisode(2,"Manual","","","",0,0,0,1),false);
  TmdbEpisodeMatcher.clearManualMetadata(java.util.List.of(e));
  assertFalse(e.isManualTmdbEpisode()); assertSame(auto,e.getTmdbEpisode());
 }
 @Test public void historyWriterReceivesOnlyAutomaticIdentity() {
  Episode e=Episode.create("episode 1","url");
  TmdbEpisode auto=new TmdbEpisode(1,"Auto","","","",0,0,0,1);
  e.setMappedTmdbEpisode(auto);e.setManualTmdbEpisode(new TmdbEpisode(8,"Manual","","","",0,0,0,1),false);
  Episode identity=e.playbackIdentity();
  assertFalse(identity.isManualTmdbEpisode());assertSame(auto,identity.getTmdbEpisode());
  assertEquals(e.getUrl(),identity.getUrl());assertEquals(e.getNumber(),identity.getNumber());
 }
 @Test public void unchangedAttachedListStillRefreshesManualMetadata() {
  Episode e=Episode.create("episode 1","url");
  var adapter=new com.fongmi.android.tv.ui.adapter.TmdbEpisodeAdapter(null);
  java.util.List<Episode> list=java.util.List.of(e);
  adapter.setItems(list,java.util.Map.of(),java.util.Map.of(),e);
  e.setManualTmdbEpisode(new TmdbEpisode(8,"Manual","","","",0,0,0,1),false);
  assertTrue(adapter.setItems(list,java.util.Map.of(),java.util.Map.of(),e));
  e.setManualTmdbEpisode(null,false);
  assertTrue(adapter.setItems(list,java.util.Map.of(),java.util.Map.of(),e));
 }
 @Test public void manualOverlayDoesNotChangeResumeProgressCacheSeason() {
  Episode e=Episode.create("episode 1","url");
  e.setTmdbEpisode(new TmdbEpisode(1,"Automatic","","","",0,0,0,1));
  String before=com.fongmi.android.tv.ui.helper.EpisodeSeasonPolicy.episodePositionCacheKey(
      e.getAutomaticTmdbEpisode().getSeasonNumber(),e.getName());
  e.setManualTmdbEpisode(new TmdbEpisode(8,"Manual","","","",0,0,0,2),false);
  String after=com.fongmi.android.tv.ui.helper.EpisodeSeasonPolicy.episodePositionCacheKey(
      e.getAutomaticTmdbEpisode()==null?-1:e.getAutomaticTmdbEpisode().getSeasonNumber(),e.getName());
  assertEquals(before,after);assertEquals("S1|episode 1",after);
 }
 @Test public void manualDetailsTargetSurvivesCrossSeasonButNotRestoreBeforeCallback() throws Exception {
  var check=com.fongmi.android.tv.ui.activity.TmdbDetailActivity.class.getDeclaredMethod(
      "isManualEpisodeDetailTargetCurrent",Episode.class,TmdbEpisode.class,int.class,java.util.List.class);
  check.setAccessible(true);
  Episode e=Episode.create("episode 1","url");
  TmdbEpisode automatic=new TmdbEpisode(1,"Automatic","","","",0,0,0,1);
  e.setTmdbEpisode(automatic);
  TmdbEpisode sameSeason=new TmdbEpisode(8,"Manual eight","","","",0,0,0,1);
  e.setManualTmdbEpisode(sameSeason,false);
  assertEquals(Boolean.TRUE,check.invoke(null,e,sameSeason,1,java.util.List.of(e)));
  e.setManualTmdbEpisode(null,false);
  assertEquals(Boolean.FALSE,check.invoke(null,e,sameSeason,1,java.util.List.of(e)));
  TmdbEpisode crossSeason=new TmdbEpisode(3,"Manual S2","","","",0,0,0,2);
  e.setManualTmdbEpisode(crossSeason,false);
  assertEquals(Boolean.TRUE,check.invoke(null,e,crossSeason,2,java.util.List.of(e)));
  assertEquals(Boolean.FALSE,check.invoke(null,e,crossSeason,2,java.util.List.of()));
 }
 @Test public void automaticRefreshCannotEraseManualAndClearUsesFreshAutomatic() {
  Episode e = Episode.create("file", "url");
  TmdbEpisode manual = new TmdbEpisode(2,"Manual","","","",0,0,0,1);
  TmdbEpisode fresh = new TmdbEpisode(1,"Fresh","","","",0,0,0,1);
  e.setManualTmdbEpisode(manual,false); e.setTmdbEpisode(fresh);
  assertSame(manual,e.getTmdbEpisode()); e.setManualTmdbEpisode(null,false);
  assertSame(fresh,e.getTmdbEpisode()); assertFalse(e.isManualTmdbEpisode());
 }
}
