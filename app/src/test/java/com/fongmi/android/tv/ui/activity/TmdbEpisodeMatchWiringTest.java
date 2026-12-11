package com.fongmi.android.tv.ui.activity;
import org.junit.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.Assert.*;
public class TmdbEpisodeMatchWiringTest {
 private String source(String path) throws Exception { Path p=Path.of("src",path); if(!Files.exists(p))p=Path.of("app/src",path); return Files.readString(p); }
 @Test public void detailAllEpisodeSurfacesReachMatchingMenu() throws Exception {
  String s=source("main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java");
  assertTrue(s.contains("showEpisodeMatchMenu")); assertTrue(s.contains("refreshManualEpisodeMatches"));
 }
 @Test public void playerProgressCacheKeysUseUnderlyingAutomaticEpisode() throws Exception {
  for(String flavor:new String[]{"mobile","leanback"}) {
   String s=source(flavor+"/java/com/fongmi/android/tv/ui/activity/VideoActivity.java");
   int start=s.indexOf("private String episodePositionCacheName(");assertTrue(start>=0);
   int end=s.indexOf("private boolean refreshCurrentHistoryEpisodeTitle(",start);assertTrue(end>start);
   String method=s.substring(start,end);
   assertTrue(method.contains("episode.getAutomaticTmdbEpisode()"));
   assertFalse(method.contains("episode.getTmdbEpisode()"));
  }
 }
 @Test public void mobileMatchingUnavailablePreservesEpisodeDetailsLongPress() throws Exception {
  String s=source("mobile/java/com/fongmi/android/tv/ui/activity/VideoActivity.java");
  int start=s.indexOf("private boolean onEpisodeLongClick(Episode item)");assertTrue(start>=0);
  int end=s.indexOf("@Override",start);String method=s.substring(start,end);
  assertTrue(method.contains("showEpisodeDetailDialog(item)"));
  assertTrue(method.contains("EpisodeDetailDialog.show(this, item, getSite(), photos, guests)"));
  assertFalse(method.contains("Notify.show(R.string.tmdb_episode_match_unavailable); return true"));
 }
 @Test public void manualCrossSeasonDetailsRequireCurrentTargetAndFlag() throws Exception {
  String s=source("main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java");
  assertTrue(s.contains("selectedFlag != requestFlag || !isTmdbEpisodeDetailTargetCurrent(episode, boundTmdbEpisode, displaySeasonNumber, requestManual)"));
  int start=s.indexOf("private boolean isTmdbEpisodeDetailTargetCurrent(");
  int end=s.indexOf("private boolean isTmdbEpisodeDetailSeasonCurrent(",start);
  assertTrue(start>=0 && end>start);String method=s.substring(start,end);
  assertTrue(s.contains("episode.getTmdbEpisode() == target"));
  assertTrue(s.contains("target.getSeasonNumber() == seasonNumber"));
  assertTrue(s.contains("episode.isManualTmdbEpisode() && episodes.contains(episode)"));
  assertTrue(method.contains("if (requestManual)"));
  assertTrue(s.contains("boolean requestManual = episode != null && episode.isManualTmdbEpisode();"));
  assertTrue(method.contains("return isTmdbEpisodeDetailSeasonCurrent(seasonNumber)"));
 }
 @Test public void initiallyManualSuccessAndErrorCallbacksCannotFallBackAfterRestore() throws Exception {
  String s=source("main/java/com/fongmi/android/tv/ui/activity/TmdbDetailActivity.java");
  String request="isTmdbEpisodeDetailTargetCurrent(episode, boundTmdbEpisode, displaySeasonNumber, requestManual)";
  int first=s.indexOf(request);assertTrue(first>=0);int second=s.indexOf(request,first+request.length());assertTrue(second>first);
  int start=s.indexOf("private boolean isTmdbEpisodeDetailTargetCurrent(");
  int end=s.indexOf("private static boolean isManualEpisodeDetailTargetCurrent(",start);
  String method=s.substring(start,end);
  assertTrue(method.contains("if (requestManual)"));
  assertFalse(method.contains("if (episode != null && episode.isManualTmdbEpisode())"));
  assertTrue(s.substring(end,s.indexOf("private boolean isTmdbEpisodeDetailSeasonCurrent(",end)).contains("episode != null && episode.isManualTmdbEpisode()"));
 }
 @Test public void bothPlayersReachMatchingMenuAndMobileRecreatedAdapterKeepsHandler() throws Exception {
  for(String flavor:new String[]{"mobile","leanback"}) assertTrue(source(flavor+"/java/com/fongmi/android/tv/ui/activity/VideoActivity.java").contains("showEpisodeMatchMenu"));
  assertTrue(source("mobile/java/com/fongmi/android/tv/ui/adapter/EpisodeAdapter.java").contains("setOnEpisodeLongClickListener"));
 }
}
