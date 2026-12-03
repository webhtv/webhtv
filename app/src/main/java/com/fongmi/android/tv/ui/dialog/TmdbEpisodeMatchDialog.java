package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.AppCompatEditText;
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
import java.util.Locale;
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
    static int pickerContentHeight(int visible,int chrome,int preferred) { return Math.max(0,Math.min(preferred,visible-chrome)); }
    static final class PickerRows {
        private final List<TmdbEpisode> actual=new ArrayList<>();
        private final List<Integer> ranges=new ArrayList<>();
        private TmdbEpisode current;
        private int range;
        PickerRows(List<TmdbEpisode> rows,int season,int currentNumber) {
            java.util.Set<Integer> buckets=new java.util.TreeSet<>();
            for(TmdbEpisode row:rows)if(validRow(row,season)) {
                actual.add(row); buckets.add((row.getNumber()-1)/100);
                if(row.getNumber()==currentNumber && current==null)current=row;
            }
            actual.sort(java.util.Comparator.comparingInt(TmdbEpisode::getNumber));
            if(actual.size()>100)ranges.addAll(buckets);
            range=ranges.isEmpty()?0:ranges.get(0); jumpCurrent();
        }
        List<Integer> ranges() { return List.copyOf(ranges); }
        int range() { return range; }
        void setRange(int range) { if(ranges.contains(range))this.range=range; }
        TmdbEpisode current() { return current; }
        void jumpCurrent() { if(current!=null && !ranges.isEmpty())range=(current.getNumber()-1)/100; }
        List<TmdbEpisode> visible(String query) {
            String text=query==null?"":query.trim();
            boolean numeric=!text.isEmpty() && text.matches("[0-9]+");
            int number=0;
            if(numeric) {
                try { number=Integer.parseInt(text.replaceFirst("^0+(?!$)","")); }
                catch(NumberFormatException ignored) { return List.of(); }
                if(number<=0)return List.of();
            }
            String title=text.toLowerCase(Locale.ROOT);
            List<TmdbEpisode> result=new ArrayList<>();
            for(TmdbEpisode row:actual) {
                if(text.isEmpty() ? ranges.isEmpty() || (row.getNumber()-1)/100==range
                    : numeric ? row.getNumber()==number : row.getTitle()!=null && row.getTitle().toLowerCase(Locale.ROOT).contains(title))result.add(row);
            }
            return result;
        }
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
            if(seasons.size()==1) { loadPicker(index,seasons.get(0)); return; }
            String[] labels=new String[seasons.size()];
            for(int i=0;i<labels.length;i++) {
                int season=seasons.get(i), count=counts.getOrDefault(season,0);
                labels[i]=activity.getString(R.string.tmdb_episode_match_season,season)
                    +(count>0?" · "+activity.getString(R.string.tmdb_episode_picker_count,count):"");
            }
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
            Target target=targets.get(index);
            TmdbEpisode automatic=source.get(index).getAutomaticTmdbEpisode();
            if(target==null && automatic!=null)target=new Target(automatic.getSeasonNumber(),automatic.getNumber());
            PickerRows model=new PickerRows(actual,season,target!=null && target.seasonNumber()==season?target.episodeNumber():0);
            int token=++pickerRevision;
            WebHtvAlertDialogBuilder builder=new WebHtvAlertDialogBuilder(activity,R.style.Theme_WebHTV_Dialog);
            Context context=builder.getContext();
            LinearLayout content=new LinearLayout(context);content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(ResUtil.dp2px(24),0,ResUtil.dp2px(24),0);
            TextView status=new TextView(context);
            status.setText(activity.getString(R.string.tmdb_episode_match_season,season)+" · "+activity.getString(R.string.tmdb_episode_picker_count,actual.size()));
            content.addView(status);
            TextView label=new TextView(context);label.setText(R.string.tmdb_episode_picker_search);
            content.addView(label);
            LinearLayout searchBar=new LinearLayout(context);
            AppCompatEditText search=new AppCompatEditText(context);search.setId(View.generateViewId());
            label.setLabelFor(search.getId());search.setSingleLine(true);search.setMinHeight(ResUtil.dp2px(48));
            search.setContentDescription(activity.getString(R.string.tmdb_episode_picker_search));
            search.setHint(R.string.tmdb_episode_picker_hint);search.setImeOptions(EditorInfo.IME_ACTION_DONE);
            search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
            searchBar.addView(search,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            AppCompatButton clear=new AppCompatButton(context);clear.setId(View.generateViewId());
            clear.setText(R.string.tmdb_episode_picker_clear);clear.setMinHeight(ResUtil.dp2px(48));
            searchBar.addView(clear);content.addView(searchBar);
            LinearLayout navigation=new LinearLayout(context);
            Spinner range=new Spinner(context);range.setId(View.generateViewId());range.setMinimumHeight(ResUtil.dp2px(48));
            List<String> ranges=new ArrayList<>();
            for(int bucket:model.ranges())ranges.add(((long)bucket*100+1)+"–"+((long)bucket*100+100));
            ArrayAdapter<String> rangeAdapter=new ArrayAdapter<>(context,android.R.layout.simple_spinner_item,ranges);
            rangeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);range.setAdapter(rangeAdapter);
            range.setVisibility(ranges.isEmpty()?View.GONE:View.VISIBLE);
            navigation.addView(range,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1));
            AppCompatButton currentButton=new AppCompatButton(context);currentButton.setId(View.generateViewId());
            currentButton.setText(R.string.tmdb_episode_picker_current);currentButton.setMinHeight(ResUtil.dp2px(48));
            currentButton.setEnabled(model.current()!=null);currentButton.setVisibility(model.current()==null?View.GONE:View.VISIBLE);navigation.addView(currentButton);content.addView(navigation);
            TextView resultCount=new TextView(context);content.addView(resultCount);
            ListView list=new ListView(context);list.setId(View.generateViewId());list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
            list.setFocusable(true);list.setItemsCanFocus(false);
            content.addView(list,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1));
            ArrayAdapter<TmdbEpisode> adapter=new ArrayAdapter<TmdbEpisode>(context,android.R.layout.simple_list_item_single_choice) {
                @Override public View getView(int position,View recycled,ViewGroup parent) {
                    CheckedTextView view=(CheckedTextView)super.getView(position,recycled,parent);
                    TmdbEpisode row=getItem(position);
                    view.setText(activity.getString(variety?R.string.tmdb_episode_match_issue:R.string.tmdb_episode_match_target,season,row.getNumber())
                        +" · "+row.getTitle()+(row==model.current()?" · "+activity.getString(R.string.tmdb_episode_match_current):""));
                    view.setMinHeight(ResUtil.dp2px(48));view.setMaxLines(2);view.setEllipsize(TextUtils.TruncateAt.END);
                    return view;
                }
            };
            adapter.setNotifyOnChange(false);list.setAdapter(adapter);
            Runnable update=()->{
                List<TmdbEpisode> visible=model.visible(search.getText().toString());
                adapter.clear();adapter.addAll(visible);adapter.notifyDataSetChanged();list.clearChoices();
                int selected=visible.indexOf(model.current());if(selected>=0)list.setItemChecked(selected,true);
                resultCount.setText(visible.isEmpty()?activity.getString(R.string.tmdb_episode_picker_no_results)
                    :activity.getString(R.string.tmdb_episode_picker_results,visible.size(),actual.size()));
                boolean browsing=search.getText().toString().trim().isEmpty();
                range.setEnabled(browsing);
                int next=browsing && !ranges.isEmpty()?range.getId():model.current()!=null?currentButton.getId():list.getId();
                search.setNextFocusDownId(next);clear.setNextFocusDownId(next);
                if(browsing)list.setSelection(selected>=0?selected:0);
            };
            AlertDialog dialog=builder.setTitle(R.string.tmdb_episode_picker_title).setView(content)
                .setNegativeButton(R.string.dialog_cancel,null).create();
            picker=dialog;
            dialog.setOnDismissListener(d->{if(token==pickerRevision)pickerRevision++;});
            list.setOnItemClickListener((parent,view,position,id)->{
                if(!alive() || token!=pickerRevision || !dialog.isShowing())return;
                TmdbEpisode row=adapter.getItem(position);dialog.dismiss();pickSpread(index,row);
            });
            search.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) { }
                @Override public void onTextChanged(CharSequence s,int start,int before,int count) { update.run(); }
                @Override public void afterTextChanged(Editable s) { }
            });
            clear.setOnClickListener(v->search.setText(""));
            search.setOnClickListener(v->{
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                search.requestFocus();
                com.fongmi.android.tv.utils.Util.showKeyboard(search);
            });
            search.setOnKeyListener((view,keyCode,event)->{
                if(keyCode!=android.view.KeyEvent.KEYCODE_DPAD_DOWN)return false;
                if(event.getAction()==android.view.KeyEvent.ACTION_DOWN) {
                    View next=view.getRootView().findViewById(search.getNextFocusDownId());
                    if(next!=null && next.isShown() && next.isEnabled())next.requestFocus();
                }
                return true;
            });
            range.setSelection(model.ranges().indexOf(model.range()));
            range.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id) {
                    int bucket=model.ranges().get(position);
                    if(bucket!=model.range()) { model.setRange(bucket);update.run(); }
                }
                @Override public void onNothingSelected(AdapterView<?> parent) { }
            });
            Runnable locate=()->{
                model.jumpCurrent();search.setText("");
                if(!model.ranges().isEmpty())range.setSelection(model.ranges().indexOf(model.range()));
                update.run();int selected=adapter.getPosition(model.current());
                if(selected>=0)list.setSelection(selected);
            };
            currentButton.setOnClickListener(v->{locate.run();list.requestFocus();});
            search.setOnEditorActionListener((view,action,event)->{
                if(action!=EditorInfo.IME_ACTION_DONE)return false;
                ((InputMethodManager)context.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);
                list.requestFocus();return true;
            });
            show(dialog);
            if(!dialog.isShowing())return;
            dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            int preferred=Math.min(ResUtil.dp2px(420),Math.round(ResUtil.getScreenHeight(context)*0.62f));
            content.getLayoutParams().height=preferred;
            content.requestLayout();
            View decor=dialog.getWindow().getDecorView();
            final int[] fullChrome={0};
            final int[] fullControls={0};
            decor.getViewTreeObserver().addOnGlobalLayoutListener(()->{
                Rect visible=new Rect();decor.getWindowVisibleDisplayFrame(visible);
                View titlePanel=decor.findViewById(androidx.appcompat.R.id.topPanel);
                int chrome=Math.max(0,decor.getHeight()-content.getHeight());
                fullChrome[0]=Math.max(fullChrome[0],chrome);
                int height=pickerContentHeight(visible.height(),chrome,preferred);
                int line=ResUtil.dp2px(48);
                if(status.getVisibility()==View.VISIBLE && label.getVisibility()==View.VISIBLE) {
                    int measured=content.getPaddingTop()+content.getPaddingBottom()+status.getMeasuredHeight()
                        +label.getMeasuredHeight()+searchBar.getMeasuredHeight()+resultCount.getMeasuredHeight()
                        +(navigation.getVisibility()==View.VISIBLE?navigation.getMeasuredHeight():0);
                    fullControls[0]=Math.max(fullControls[0],measured);
                }
                boolean tight=pickerContentHeight(visible.height(),fullChrome[0],preferred)<fullControls[0]+line;
                status.setVisibility(tight?View.GONE:View.VISIBLE);label.setVisibility(tight?View.GONE:View.VISIBLE);
                resultCount.setVisibility(tight?View.GONE:View.VISIBLE);
                navigation.setVisibility(tight || ranges.isEmpty() && model.current()==null?View.GONE:View.VISIBLE);
                if(titlePanel!=null)titlePanel.setVisibility(tight?View.GONE:View.VISIBLE);
                int next=tight?list.getId():range.isEnabled() && !ranges.isEmpty()?range.getId():model.current()!=null?currentButton.getId():list.getId();
                search.setNextFocusDownId(next);clear.setNextFocusDownId(next);
                list.setNextFocusUpId(tight?search.getId():model.current()!=null?currentButton.getId():!ranges.isEmpty()?range.getId():search.getId());
                if(height<searchBar.getMeasuredHeight()+line && search.hasFocus())
                    ((InputMethodManager)context.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);
                if(content.getLayoutParams().height!=height) { content.getLayoutParams().height=height;content.requestLayout(); }
            });
            search.setNextFocusDownId(!ranges.isEmpty()?range.getId():model.current()!=null?currentButton.getId():list.getId());
            clear.setNextFocusDownId(search.getNextFocusDownId());
            range.setNextFocusDownId(model.current()!=null?currentButton.getId():list.getId());
            range.setNextFocusUpId(search.getId());
            currentButton.setNextFocusUpId(!ranges.isEmpty()?range.getId():search.getId());
            currentButton.setNextFocusDownId(list.getId());
            list.setNextFocusUpId(model.current()!=null?currentButton.getId():!ranges.isEmpty()?range.getId():search.getId());
            list.setNextFocusDownId(dialog.getButton(AlertDialog.BUTTON_NEGATIVE).getId());
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setNextFocusUpId(list.getId());
            update.run();list.post(()->{if(dialog.isShowing() && token==pickerRevision) {
                int selected=adapter.getPosition(model.current());if(selected>=0)list.setSelection(selected);list.requestFocus();
            }});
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
