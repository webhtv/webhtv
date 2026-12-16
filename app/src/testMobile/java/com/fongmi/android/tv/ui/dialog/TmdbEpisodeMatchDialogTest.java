package com.fongmi.android.tv.ui.dialog;
import com.fongmi.android.tv.bean.TmdbEpisode;
import org.junit.Test;
import static org.junit.Assert.*;
public class TmdbEpisodeMatchDialogTest {
 @Test public void onlyRealRowsAreSelectable() { assertFalse(TmdbEpisodeMatchDialog.validRow(null,1)); assertFalse(TmdbEpisodeMatchDialog.validRow(new TmdbEpisode(0,"","","","",0,0,0,1),1)); assertTrue(TmdbEpisodeMatchDialog.validRow(new TmdbEpisode(3,"title","","","",0,0,0,2),2)); }
 @Test public void staleSameMediaCannotReuseSession() {
  com.fongmi.android.tv.bean.TmdbItem old=new com.fongmi.android.tv.bean.TmdbItem(1,"tv","","","","","");
  com.fongmi.android.tv.bean.TmdbItem fresh=new com.fongmi.android.tv.bean.TmdbItem(1,"tv","","","","","");
  assertFalse(TmdbEpisodeMatchDialog.sameSessionMedia(false,old,fresh));
  assertTrue(TmdbEpisodeMatchDialog.sameSessionMedia(true,old,fresh));
 }
 @Test public void unknownCountsBecomeKnownOnlyFromContiguousRealRows() {
  assertEquals(2,TmdbEpisodeMatchDialog.realEpisodeCount(java.util.List.of(
    new TmdbEpisode(1,"","","","",0,0,0,1),new TmdbEpisode(2,"","","","",0,0,0,1)),1));
  assertEquals(0,TmdbEpisodeMatchDialog.realEpisodeCount(java.util.List.of(new TmdbEpisode(3,"","","","",0,0,0,1)),1));
 }
 @Test public void canonicalSourceOrderIgnoresPlayerReverse() {
  var a=com.fongmi.android.tv.bean.Episode.create("A","a");var b=com.fongmi.android.tv.bean.Episode.create("B","b");var c=com.fongmi.android.tv.bean.Episode.create("C","c");
  var reversed=new java.util.ArrayList<>(java.util.List.of(a,b,c));java.util.Collections.reverse(reversed);
  var source=TmdbEpisodeMatchDialog.canonicalSource(reversed,true);
  assertEquals(java.util.List.of(a,b,c),source);
  var targets=com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.resolve(
   com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.groups(source.stream().map(com.fongmi.android.tv.bean.Episode::getName).toList()),
   java.util.List.of(new com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.Anchor(1,"B",1,5,true)),java.util.Map.of(1,9));
  assertFalse(targets.containsKey(0));assertEquals(6,targets.get(2).episodeNumber());
 }
 @Test public void wrongSeasonCannotBeApplied() { assertFalse(TmdbEpisodeMatchDialog.validRow(new TmdbEpisode(3,"title","","","",0,0,0,2),1)); }
 private TmdbEpisode row(int number,String title) { return new TmdbEpisode(number,title,"","","",0,0,0,1); }
 @Test public void numericSearchIsExactAcrossThousandRowsAndPreservesIdentity() {
  var rows=new java.util.ArrayList<TmdbEpisode>();
  for(int n=1;n<=1000;n++)rows.add(row(n,"Episode "+n));
  var picker=new TmdbEpisodeMatchDialog.PickerRows(rows,1,812);
  assertEquals(8,picker.range()); assertEquals(100,picker.visible("").size());
  assertSame(rows.get(811),picker.visible(" 00812 ").get(0));
  assertEquals(1,picker.visible("812").size());
  assertEquals(1,picker.visible("12").size());
  assertEquals(12,picker.visible("12").get(0).getNumber());
 }
 @Test public void titleSearchTrimsAndIgnoresCaseOutsideRange() {
  var a=row(1,"Opening");var b=row(812,"The MiXeD Finale");
  var picker=new TmdbEpisodeMatchDialog.PickerRows(java.util.List.of(a,b),1,0);
  assertEquals(java.util.List.of(b),picker.visible(" mixed "));
  assertEquals(java.util.List.of(a,b),picker.visible("   "));
  assertTrue(picker.visible("not present").isEmpty());
 }
 @Test public void rangesUseActualNumbersAndClearRestoresRetainedRange() {
  var rows=new java.util.ArrayList<TmdbEpisode>();
  for(int n=1;n<=101;n++)rows.add(row(n,"Title"));
  var high=row(10812,"High actual number");rows.add(high);
  rows.add(row(0,"Invalid"));rows.add(new TmdbEpisode(812,"Wrong season","","","",0,0,0,2));
  var picker=new TmdbEpisodeMatchDialog.PickerRows(rows,1,10812);
  assertEquals(java.util.List.of(0,1,108),picker.ranges());
  assertSame(high,picker.current());assertEquals(java.util.List.of(high),picker.visible(""));
  picker.setRange(1);assertEquals(101,picker.visible("").get(0).getNumber());
  assertSame(high,picker.visible("10812").get(0));assertEquals(1,picker.range());
  assertEquals(101,picker.visible("  ").get(0).getNumber());
  picker.jumpCurrent();assertEquals(108,picker.range());
 }
 @Test public void missingCurrentAndInvalidNumericQueriesNeverSelectNearest() {
  var picker=new TmdbEpisodeMatchDialog.PickerRows(java.util.List.of(row(1,"One"),row(120,"Twelve zero")),1,12);
  assertNull(picker.current());
  assertTrue(picker.visible("12").isEmpty());assertTrue(picker.visible("0").isEmpty());
  assertTrue(picker.visible("999999999999999999999999999999").isEmpty());
  assertTrue(picker.visible("0000000000000000000000").isEmpty());
  assertEquals(2,picker.visible("").size());
 }
 @Test public void pickerHeightNeverExceedsRealVisibleBudget() {
  assertEquals(96,TmdbEpisodeMatchDialog.pickerContentHeight(160,64,420));
  assertEquals(20,TmdbEpisodeMatchDialog.pickerContentHeight(84,64,420));
  assertEquals(420,TmdbEpisodeMatchDialog.pickerContentHeight(800,120,420));
 }
}
