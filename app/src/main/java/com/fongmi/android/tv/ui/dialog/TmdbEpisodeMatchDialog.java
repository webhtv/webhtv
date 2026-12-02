package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.TmdbEpisode;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbEpisodeMatchCache.Scope;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.Anchor;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch.Target;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeMatchStore;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;

/** Native episode matching; all callbacks retain the source/media identity that opened them. */
public final class TmdbEpisodeMatchDialog {
    public interface Loader { List<TmdbEpisode> load(int season) throws Exception; }
    public static boolean validRow(TmdbEpisode row, int season) {
        return row != null && row.getNumber() > 0 && row.getSeasonNumber() == season;
    }
    public static List<Episode> canonicalSource(List<Episode> displayed,boolean reversed) {
        List<Episode> source=new ArrayList<>(displayed);if(reversed)java.util.Collections.reverse(source);return List.copyOf(source);
    }
    public static boolean sameSessionMedia(boolean current, TmdbItem saved, TmdbItem item) {
        return current && item!=null && saved.getTmdbId()==item.getTmdbId() && saved.getMediaType().equals(item.getMediaType());
    }
    public static int realEpisodeCount(List<TmdbEpisode> rows,int season) {
        java.util.Set<Integer> numbers=new java.util.HashSet<>();
        for(TmdbEpisode row:rows)if(validRow(row,season))numbers.add(row.getNumber());
        for(int i=1;i<=numbers.size();i++)if(!numbers.contains(i))return 0;
        return numbers.size();
    }
    public static final class Session {
        private final Activity activity;
        private final Scope scope;
        private final Flag flag;
        private final TmdbItem media;
        private final List<Episode> source;
        private final boolean sourceReversed;
        private final Map<Integer,Integer> counts;
        private final Loader loader;
        private final BooleanSupplier current;
        private final Runnable changed;
        private final boolean variety;
        private final Map<Integer,List<TmdbEpisode>> rows = new HashMap<>();
        private List<Anchor> anchors = List.of();
        private Map<Integer,Target> targets = Map.of();
        private boolean loading;
        private int revision;
        private int pickerRevision;
        private AlertDialog picker;
        public Session(Activity activity, Scope scope, Flag flag, TmdbItem media, Map<Integer,Integer> counts,
                       boolean variety, Loader loader, BooleanSupplier current, Runnable changed) {
            this(activity,scope,flag,media,counts,variety,loader,current,changed,false);
        }
        public Session(Activity activity, Scope scope, Flag flag, TmdbItem media, Map<Integer,Integer> counts,
                       boolean variety, Loader loader, BooleanSupplier current, Runnable changed,boolean reversed) {
            this.activity=activity; this.scope=scope; this.flag=flag; this.media=media;
            this.sourceReversed=reversed;this.source=canonicalSource(flag.getEpisodes(),reversed); this.counts=new TreeMap<>(counts);
            this.variety=variety; this.loader=loader; this.current=current; this.changed=changed;
        }
        public boolean matches(Scope scope, Flag flag, TmdbItem item) {
            return sameSessionMedia(current.getAsBoolean(),media,item) && this.scope.equals(scope) && this.flag==flag
                && source.size()==flag.getEpisodes().size() && sameSource();
        }
        private boolean sameSource() {
            if(source.size()!=flag.getEpisodes().size()) return false;
            for(int i=0;i<source.size();i++) if(source.get(i)!=flag.getEpisodes().get(sourceReversed?source.size()-1-i:i)) return false;
            return true;
        }
        private boolean alive() { return !activity.isFinishing() && !activity.isDestroyed() && current.getAsBoolean() && sameSource(); }
        private List<TmdbEpisodeManualMatch.Group> groups() {
            List<String> names=new ArrayList<>(); for(Episode e:source) names.add(e.getName());
            return TmdbEpisodeManualMatch.groups(names);
        }
        private void readAnchors() {
            List<Anchor> saved=TmdbEpisodeMatchStore.load(scope,media.getTmdbId(),media.getMediaType());
            var relocation=TmdbEpisodeManualMatch.relocate(groups(),saved);
            anchors=relocation.anchors();
            if(!relocation.droppedIndexes().isEmpty()) {
                TmdbEpisodeMatchStore.save(scope,media.getTmdbId(),media.getMediaType(),anchors);
                Notify.show(activity.getString(R.string.tmdb_episode_match_lost,relocation.droppedIndexes().size()));
            }
            targets=TmdbEpisodeManualMatch.resolve(groups(),anchors,counts);
        }
        public void discard() { revision++; pickerRevision++; if(picker!=null)picker.dismiss();
            com.fongmi.android.tv.ui.helper.TmdbEpisodeMatcher.clearManualMetadata(source); }
        public void refresh() {
            if(!alive()) return;
            readAnchors();
            boolean applied=applyLoaded();
            if(applied) changed.run();
            if(loading || targets.isEmpty()) return;
            Set<Integer> needed=new java.util.LinkedHashSet<>();
            for(Target target:targets.values()) if(!rows.containsKey(target.seasonNumber())) needed.add(target.seasonNumber());
            if(needed.isEmpty()) return;
            loading=true; int token=revision;
            Map<Integer,List<TmdbEpisode>> cached=new HashMap<>(rows);
            Map<Integer,Integer> knownCounts=new TreeMap<>(counts);
            List<Anchor> savedAnchors=List.copyOf(anchors);
            var sourceGroups=groups();
            Task.largeExecutor().execute(()->{
                Map<Integer,List<TmdbEpisode>> fetched=new HashMap<>();
                Set<Integer> attempted=new java.util.HashSet<>();
                Map<Integer,Target> pending=TmdbEpisodeManualMatch.resolve(sourceGroups,savedAnchors,knownCounts);
                for(int pass=0;pass<=knownCounts.size();pass++) {
                    Set<Integer> seasons=new java.util.LinkedHashSet<>();
                    for(Target target:pending.values())if(!cached.containsKey(target.seasonNumber()) && !attempted.contains(target.seasonNumber()))seasons.add(target.seasonNumber());
                    if(seasons.isEmpty())break;
                    for(Integer season:seasons) {
                        attempted.add(season);
                        try {
                            List<TmdbEpisode> loaded=loader.load(season);
                            if(loaded==null || loaded.isEmpty())continue;
                            fetched.put(season,List.copyOf(loaded));cached.put(season,List.copyOf(loaded));
                            if(knownCounts.getOrDefault(season,0)<=0) {int known=realEpisodeCount(loaded,season);if(known>0)knownCounts.put(season,known);}
                        } catch(Exception ignored) { }
                    }
                    pending=TmdbEpisodeManualMatch.resolve(sourceGroups,savedAnchors,knownCounts);
                }
                activity.runOnUiThread(()->{
                    if(!alive() || token!=revision) {loading=false;return;}
                    counts.putAll(knownCounts);rows.putAll(fetched);readAnchors();
                    if(applyLoaded())changed.run();
                    loading=false;
                });
            });
        }
        private boolean applyLoaded() {
            Set<Integer> duplicate=TmdbEpisodeManualMatch.duplicateIndexes(targets);
            boolean updated=false;
            for(int i=0;i<source.size();i++) {
                Episode e=source.get(i); Target target=targets.get(i); TmdbEpisode row=null;
                if(target!=null) for(TmdbEpisode candidate:rows.getOrDefault(target.seasonNumber(),List.of()))
                    if(validRow(candidate,target.seasonNumber()) && candidate.getNumber()==target.episodeNumber()) {row=candidate; break;}
                if(e.isManualTmdbEpisode()!= (row!=null) || (row!=null && e.getTmdbEpisode()!=row) || e.isManualTmdbDuplicate()!=(row!=null && duplicate.contains(i))) updated=true;
                e.setManualTmdbEpisode(row,duplicate.contains(i));
                if(row!=null) e.setManualTmdbDisplayName(activity.getString(variety?R.string.tmdb_episode_match_issue:R.string.tmdb_episode_match_target,
                    row.getSeasonNumber(),row.getNumber())+" · "+row.getTitle()
                    +(duplicate.contains(i)?" · "+activity.getString(R.string.tmdb_episode_match_duplicate):""));
            }
            return updated;
        }
        public boolean showMenu(Episode episode, Runnable play, Runnable details) {
            if(!alive()) return false;
            int index=source.indexOf(episode); if(index<0) { Notify.show(R.string.tmdb_episode_match_unavailable); return true; }
            readAnchors();
            List<String> options=new ArrayList<>(); List<Runnable> actions=new ArrayList<>();
            options.add(activity.getString(R.string.tmdb_episode_match_play)); actions.add(play);
            options.add(activity.getString(R.string.tmdb_episode_match_details)); actions.add(details);
            options.add(activity.getString(R.string.tmdb_episode_match_manual)); actions.add(()->pickSeason(index));
            if(targets.containsKey(index) || anchors.stream().anyMatch(a->a.sourceIndex()==index)) {
                options.add(activity.getString(R.string.tmdb_episode_match_restore)); actions.add(()->restore(index));
            }
            if(!anchors.isEmpty()) {
                options.add(activity.getString(R.string.tmdb_episode_match_clear,anchors.size(),targets.size()));
                actions.add(()->save(List.of()));
            }
            String title=episode.getName();
            Target manual=targets.get(index);
            if(manual!=null) title += " · "+activity.getString(variety?R.string.tmdb_episode_match_issue:R.string.tmdb_episode_match_target,manual.seasonNumber(),manual.episodeNumber());
            if(TmdbEpisodeManualMatch.duplicateIndexes(targets).contains(index)) title += " · "+activity.getString(R.string.tmdb_episode_match_duplicate);
            show(new WebHtvAlertDialogBuilder(activity,R.style.Theme_WebHTV_Dialog).setTitle(title)
                .setItems(options.toArray(new String[0]),(d,which)->{if(alive())actions.get(which).run();})
                .setNegativeButton(R.string.dialog_cancel,null).create());
            return true;
        }
        private void restore(int index) {
            Anchor owner=null;
            for(Anchor a:anchors) if(a.sourceIndex()<=index && (a.spread() || a.sourceIndex()==index)
                    && (owner==null || a.sourceIndex()>owner.sourceIndex())) owner=a;
            List<Anchor> next=new ArrayList<>(anchors); next.remove(owner); save(next);
        }
        private void save(List<Anchor> next) {
            if(!alive()) return; revision++;
            TmdbEpisodeMatchStore.save(scope,media.getTmdbId(),media.getMediaType(),next);
            refresh(); changed.run();
        }
        private void pickSeason(int index) {
            if(counts.isEmpty()) { Notify.show(R.string.tmdb_episode_match_unavailable); return; }
            List<Integer> seasons=new ArrayList<>(counts.keySet());
            String[] labels=new String[seasons.size()];
            for(int i=0;i<labels.length;i++) labels[i]=activity.getString(R.string.tmdb_episode_match_season,seasons.get(i));
            show(new WebHtvAlertDialogBuilder(activity,R.style.Theme_WebHTV_Dialog).setTitle(R.string.tmdb_episode_match_manual)
                .setItems(labels,(d,which)->loadPicker(index,seasons.get(which)))
                .setNegativeButton(R.string.dialog_cancel,null).create());
        }
        private void loadPicker(int index,int season) {
            if(!alive())return;
            int token=++pickerRevision;
            AlertDialog progress=new WebHtvAlertDialogBuilder(activity,R.style.Theme_WebHTV_Dialog)
                .setTitle(R.string.tmdb_episode_match_manual).setMessage(R.string.tmdb_episode_match_loading)
                .setNegativeButton(R.string.dialog_cancel,(d,w)->pickerRevision++).create();
            picker=progress; progress.setOnCancelListener(d->pickerRevision++); show(progress);
            Task.largeExecutor().execute(()->{
                List<TmdbEpisode> result=List.of(); boolean failed=false;
                try { result=rows.containsKey(season)?rows.get(season):loader.load(season); } catch(Exception e) {failed=true;}
                List<TmdbEpisode> loaded=result==null?List.of():List.copyOf(result); boolean error=failed;
                activity.runOnUiThread(()->{
                    if(!alive() || token!=pickerRevision || !progress.isShowing()) return;
                    progress.dismiss();
                    List<TmdbEpisode> actual=new ArrayList<>(); for(TmdbEpisode row:loaded)if(validRow(row,season))actual.add(row);
                    if(actual.isEmpty()) {
                        show(new WebHtvAlertDialogBuilder(activity,R.style.Theme_WebHTV_Dialog).setTitle(R.string.tmdb_episode_match_manual)
                            .setMessage(error?R.string.tmdb_episode_match_error:R.string.tmdb_episode_match_empty)
                            .setPositiveButton(R.string.tmdb_episode_match_retry,(d,w)->loadPicker(index,season))
                            .setNegativeButton(R.string.dialog_cancel,null).create()); return;
                    }
                    rows.put(season,List.copyOf(actual));
                    if(counts.getOrDefault(season,0)<=0) { int known=realEpisodeCount(actual,season); if(known>0)counts.put(season,known); }
                    pickRow(index,season,actual);
                });
            });
        }
        private void pickRow(int index,int season,List<TmdbEpisode> actual) {
            String[] labels=new String[actual.size()]; Target currentTarget=targets.get(index); int selected=-1;
            TmdbEpisode automatic=source.get(index).getAutomaticTmdbEpisode();
            if(currentTarget==null && automatic!=null) currentTarget=new Target(automatic.getSeasonNumber(),automatic.getNumber());
            for(int i=0;i<labels.length;i++) {
                TmdbEpisode row=actual.get(i);
                labels[i]=activity.getString(variety?R.string.tmdb_episode_match_issue:R.string.tmdb_episode_match_target,season,row.getNumber())+" · "+row.getTitle();
                if(currentTarget!=null && currentTarget.seasonNumber()==season && currentTarget.episodeNumber()==row.getNumber()) {
                    selected=i; labels[i]+=" · "+activity.getString(R.string.tmdb_episode_match_current);
                }
            }
            show(new WebHtvAlertDialogBuilder(activity,R.style.Theme_WebHTV_Dialog).setTitle(R.string.tmdb_episode_match_manual)
                .setSingleChoiceItems(labels,selected,(d,which)->{d.dismiss(); pickSpread(index,actual.get(which));})
                .setNegativeButton(R.string.dialog_cancel,null).create());
        }
        private void pickSpread(int index,TmdbEpisode row) {
            final boolean[] spread={true};
            show(new WebHtvAlertDialogBuilder(activity,R.style.Theme_WebHTV_Dialog).setTitle(R.string.tmdb_episode_match_manual)
                .setSingleChoiceItems(new String[]{activity.getString(R.string.tmdb_episode_match_spread),activity.getString(R.string.tmdb_episode_match_only)},0,(d,w)->spread[0]=w==0)
                .setPositiveButton(R.string.tmdb_episode_match_apply,(d,w)->{
                    if(!alive())return; readAnchors(); List<Anchor> next=new ArrayList<>(anchors);
                    next.removeIf(a->a.sourceIndex()==index);
                    next.add(new Anchor(index,source.get(index).getName(),row.getSeasonNumber(),row.getNumber(),spread[0])); save(next);
                }).setNegativeButton(R.string.dialog_cancel,null).create());
        }
        private void show(AlertDialog dialog) {
            if(!alive())return; dialog.show(); LightDialog.apply(dialog);
            if(dialog.getListView()!=null) {
                dialog.getListView().setMinimumHeight(ResUtil.dp2px(48));
                dialog.getListView().setFocusable(true); dialog.getListView().requestFocus();
            }
        }
    }
}
