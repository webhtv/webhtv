package com.fongmi.android.tv.ui.dialog;

import static android.view.View.GONE;
import static android.view.View.VISIBLE;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.OneShotPreDrawListener;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.media3.common.MediaMetadata;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SubtitleApi;
import com.fongmi.android.tv.api.SubtitleApi.SearchResult;
import com.fongmi.android.tv.api.SubtitleQuery;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.SubtitleSearchItem;
import com.fongmi.android.tv.databinding.DialogSubtitleSearchBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.setting.SubtitleServiceSetting;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Option;
import com.fongmi.android.tv.setting.SubtitleServiceSetting.Service;
import com.fongmi.android.tv.ui.adapter.SubtitleAdapter;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class SubtitleSearchDialog extends BaseBottomSheetDialog implements SubtitleAdapter.OnClickListener {

    private final SubtitleApi api = new SubtitleApi();
    private final ArrayDeque<State> states = new ArrayDeque<>();
    private final SubtitleAdapter adapter;
    private final Set<Service> failedSources = EnumSet.noneOf(Service.class);
    private final RecyclerView.OnScrollListener scrollListener = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE && !recyclerView.canScrollVertically(1)) loadMoreFromResults();
        }

        @Override
        public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
            if (dy > 0 && !recyclerView.canScrollVertically(1)) loadMoreFromResults();
        }
    };

    private final Runnable playbackTraceListener = this::checkSearchPlayback;
    private DialogSubtitleSearchBinding binding;
    private PlayerManager player;
    private boolean closing;
    private boolean restoreInputs;
    private boolean keywordInitialized;
    private boolean loadingMore;
    private boolean moreAvailable;
    private String keyword;
    private String episode;
    private SubtitleQuery query;
    private String playbackTraceId;
    private Map<Service, Integer> offsets = Map.of();
    private Service selectedSource;
    private List<Option> sources = List.of();

    public SubtitleSearchDialog() {
        this.adapter = new SubtitleAdapter(this);
    }

    public static SubtitleSearchDialog create() {
        return new SubtitleSearchDialog();
    }

    public SubtitleSearchDialog player(PlayerManager player) {
        if (closing) return this;
        if (this.player == player) {
            if (binding != null) checkSearchPlayback();
            return this;
        }
        if (binding != null) {
            if (this.player != null) this.player.removePlaybackTraceListener(playbackTraceListener);
            clearSearch();
            keywordInitialized = false;
        }
        this.player = player;
        if (binding != null) bindPlayer();
        return this;
    }

    public void show(FragmentActivity activity) {
        FragmentManager manager = activity.getSupportFragmentManager();
        if (manager.isStateSaved()) return;
        for (Fragment fragment : manager.getFragments()) if (fragment instanceof SubtitleSearchDialog) return;
        show(manager, null);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        keywordInitialized = savedInstanceState != null && savedInstanceState.getBoolean("keywordInitialized");
        if (savedInstanceState != null) {
            playbackTraceId = savedInstanceState.getString("playbackTraceId");
            selectedSource = SubtitleSourcesDialog.getSource(savedInstanceState);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("keywordInitialized", keywordInitialized);
        outState.putString("playbackTraceId", playbackTraceId);
        SubtitleSourcesDialog.putSource(outState, selectedSource);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = super.onCreateDialog(savedInstanceState);
        Window window = dialog.getWindow();
        if (window != null) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        return dialog;
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogSubtitleSearchBinding.inflate(inflater, container, false);
    }

    @Override
    protected boolean transparent() {
        return !Util.isLeanback();
    }

    @Override
    protected void initView() {
        binding.recycler.setAdapter(adapter);
        binding.recycler.setItemAnimator(null);
        binding.recycler.setHasFixedSize(false);
        binding.recycler.addItemDecoration(new SpaceItemDecoration(1, 16));
        binding.recycler.addOnScrollListener(scrollListener);
        resolveSearchSources();
        if (player == null && getActivity() instanceof DanmakuDialog.Host host) {
            player = host.currentDanmakuPlayer();
        }
        bindPlayer();
    }

    private void bindPlayer() {
        if (player == null || !player.isSubtitlePlaybackActive()) {
            player = null;
            dismissAllowingStateLoss();
            return;
        }
        player.addPlaybackTraceListener(playbackTraceListener);
        if (!keywordInitialized || !isCurrentPlayback()) {
            restoreInputs = true;
            bindSearchInputs();
            keywordInitialized = true;
        }
    }

    @Override
    public void onViewStateRestored(@Nullable Bundle savedInstanceState) {
        super.onViewStateRestored(savedInstanceState);
        if (restoreInputs && savedInstanceState != null && hasSearchPlayback()) bindSearchInputs();
        restoreInputs = false;
    }

    @Override
    protected void initEvent() {
        binding.searchButton.setOnClickListener(view -> search());
        binding.searchSource.setOnClickListener(this::onSource);
        getChildFragmentManager().setFragmentResultListener(SubtitleServicesDialog.RESULT, getViewLifecycleOwner(), (key, result) -> onServicesChanged());
        getChildFragmentManager().setFragmentResultListener(SubtitleSourcesDialog.RESULT, getViewLifecycleOwner(), (key, result) -> onSourceSelected(result));
        getChildFragmentManager().setFragmentResultListener(SubtitleSourcesDialog.RESULT_MANAGE, getViewLifecycleOwner(), (key, result) -> openServices());
        if (getDialog() != null) getDialog().setOnKeyListener((dialog, keyCode, event) -> KeyUtil.isActionDown(event) && KeyUtil.isBackKey(event) && restoreState());
        binding.keyword.setOnEditorActionListener((textView, actionId, event) -> onSearchAction(actionId));
        binding.episode.setOnEditorActionListener((textView, actionId, event) -> onSearchAction(actionId));
    }

    @Override
    public void onItemClick(SubtitleSearchItem item) {
        if (!checkSearchPlayback() || !adapter.getItems().contains(item)) return;
        if (!item.hasUrl() && item.getService() == Service.ASSRT) detail(item);
        else if (!item.hasUrl() || item.isRemote()) downloadSub(item);
        else applySub(item.toSub());
    }

    private boolean onSearchAction(int actionId) {
        if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
        search();
        return true;
    }

    private void bindSearchInputs() {
        playbackTraceId = player.getSubtitlePlaybackId();
        MediaMetadata metadata = player.getMetadata();
        setKeyword(metadata == null ? null : metadata.title);
        setEpisode(SubtitleQuery.episodeInput(extractEpisodeLabel(metadata)));
    }

    private static String extractEpisodeLabel(@Nullable MediaMetadata metadata) {
        if (metadata == null) return "";
        if (!TextUtils.isEmpty(metadata.subtitle)) return metadata.subtitle.toString();
        if (!TextUtils.isEmpty(metadata.artist)) return metadata.artist.toString();
        return "";
    }

    private String getKeyword() {
        var text = binding.keyword.getText();
        return text == null ? "" : text.toString().trim();
    }

    private void setKeyword(@Nullable CharSequence text) {
        if (text == null) text = "";
        binding.keyword.setText(text);
        binding.keyword.setSelection(binding.keyword.length());
    }

    private void setEpisode(@Nullable String text) {
        if (text == null) text = "";
        binding.episode.setText(text);
        binding.episode.setSelection(binding.episode.length());
    }

    private void openServices() {
        Util.hideKeyboard(binding.keyword);
        SubtitleServicesDialog.show(getChildFragmentManager());
    }

    private void onSource(View view) {
        Util.hideKeyboard(binding.keyword);
        SubtitleSourcesDialog.show(getChildFragmentManager(), selectedSource);
    }

    private void onSourceSelected(Bundle result) {
        Service source = SubtitleSourcesDialog.getSource(result);
        if (selectedSource == source) return;
        selectedSource = source;
        if (getKeyword().isEmpty()) {
            resolveSearchSources();
            clearSearch();
        } else {
            search();
        }
    }

    private void bindSearchSource() {
        adapter.setShowSource(selectedSource == null);
        bindEpisodeField(selectedSource == null || selectedSource.supportsEpisodes());
    }

    private void bindEpisodeField(boolean show) {
        int visibility = show ? VISIBLE : GONE;
        if (!show && binding.episode.hasFocus()) binding.searchButton.requestFocus();
        binding.episode.setVisibility(visibility);
        binding.keyword.setNextFocusRightId(show ? R.id.episode : R.id.searchButton);
        binding.searchButton.setNextFocusLeftId(show ? R.id.episode : R.id.keyword);
    }

    private void onServicesChanged() {
        if (!checkSearchPlayback()) return;
        List<Option> ready = resolveSearchSources();
        if (ready.equals(sources)) return;
        if (ready.isEmpty() || getKeyword().isEmpty()) clearSearch();
        else search(ready);
    }

    private void showProgress() {
        binding.recycler.setVisibility(GONE);
        binding.progress.setVisibility(VISIBLE);
    }

    private void showResults(boolean empty) {
        binding.progress.setVisibility(GONE);
        binding.recycler.setVisibility(empty ? GONE : VISIBLE);
        if (!empty) binding.recycler.requestFocus();
    }

    private void search() {
        List<Option> ready = resolveSearchSources();
        if (!checkSearchPlayback() || getKeyword().isEmpty()) return;
        if (ready.isEmpty()) openServices();
        else search(ready);
    }

    private List<Option> resolveSearchSources() {
        List<Option> ready = SubtitleServiceSetting.getReadyOptions();
        Option selected = ready.stream().filter(option -> option.service() == selectedSource).findFirst().orElse(null);
        if (selected == null) selectedSource = null;
        bindSearchSource();
        return selected == null ? ready : List.of(selected);
    }

    private void search(List<Option> ready) {
        String keyword = getKeyword();
        var epText = binding.episode.getText();
        String episode = epText == null ? "" : epText.toString().trim();
        boolean supportsEpisode = ready.stream().anyMatch(option -> option.service().supportsEpisodes());
        SubtitleQuery query;
        try {
            query = SubtitleQuery.from(keyword, supportsEpisode ? episode : "");
        } catch (IllegalArgumentException e) {
            if (!sources.equals(ready)) clearSearch();
            binding.episode.requestFocus();
            binding.episode.setError(getString(R.string.subtitle_search_episode_invalid));
            return;
        }
        binding.episode.setError(null);
        sources = ready;
        Util.hideKeyboard(binding.keyword);
        resetResults();
        showProgress();
        this.keyword = keyword;
        this.episode = episode;
        this.query = query;
        requestSearch();
    }

    private void detail(SubtitleSearchItem item) {
        Option source = sources.stream().filter(option -> option.service() == Service.ASSRT).findFirst().orElse(null);
        if (source == null) return;
        showFileProgress();
        api.detail(source, item.getId(), this::showItems, this::onError);
    }

    private void applySub(Sub sub) {
        player.setSub(sub);
        dismiss();
    }

    private void downloadSub(SubtitleSearchItem item) {
        showFileProgress();
        Option source = sources.stream().filter(option -> option.service() == item.getService()).findFirst().orElse(null);
        api.loadSubtitle(source, item, this::showDownloaded, this::onError);
    }

    private void showFileProgress() {
        showProgress();
        loadingMore = false;
    }

    private boolean loadMoreFromResults() {
        if (binding == null || binding.recycler.getVisibility() != VISIBLE || !moreAvailable || loadingMore) return false;
        if (!binding.recycler.hasWindowFocus()) return false;
        if (!hasSearchPlayback() || !isCurrentPlayback()) return false;
        requestSearch();
        return true;
    }

    private void requestSearch() {
        loadingMore = true;
        api.search(sources, query, offsets, this::onSearch);
    }

    private void onSearch(SearchResult result) {
        loadingMore = false;
        if (!checkSearchPlayback()) return;
        int previousCount = adapter.getItemCount();
        appendSearchPage(result.items());
        offsets = result.offsets();
        failedSources.addAll(result.failedSources());
        bindSearchStatus();
        int itemCount = adapter.getItemCount();
        moreAvailable = !offsets.isEmpty();
        if (itemCount == previousCount && moreAvailable) {
            requestSearch();
            return;
        }
        if (itemCount > 0) showSearchResults();
        else if (failedSources.isEmpty()) onEmpty();
        else showResults(true);
    }

    private void bindSearchStatus() {
        List<String> labels = failedSources.stream().map(service -> getString(service.label)).toList();
        binding.searchStatus.setVisibility(labels.isEmpty() ? GONE : VISIBLE);
        if (!labels.isEmpty()) binding.searchStatus.setText(getString(R.string.subtitle_search_failed_sources, String.join(", ", labels)));
    }

    private void appendSearchPage(List<SubtitleSearchItem> items) {
        if (items.isEmpty()) return;
        if (offsets.isEmpty()) {
            adapter.addAll(items);
            return;
        }
        Map<Service, Set<String>> urls = new EnumMap<>(Service.class);
        for (SubtitleSearchItem item : adapter.getItems()) if (item.hasUrl()) addSearchUrl(urls, item);
        List<SubtitleSearchItem> page = new ArrayList<>();
        for (SubtitleSearchItem item : items) if (!item.hasUrl() || addSearchUrl(urls, item)) page.add(item);
        adapter.addAll(page);
    }

    private boolean addSearchUrl(Map<Service, Set<String>> urls, SubtitleSearchItem item) {
        return urls.computeIfAbsent(item.getService(), service -> new HashSet<>()).add(item.getUrl());
    }

    private void showSearchResults() {
        if (binding.recycler.getVisibility() != VISIBLE) showResults(false);
        if (!moreAvailable) return;
        RecyclerView recycler = binding.recycler;
        OneShotPreDrawListener.add(recycler, () -> checkMore(recycler));
    }

    private void checkMore(RecyclerView recycler) {
        if (binding != null && binding.recycler == recycler && !recycler.canScrollVertically(1)) loadMoreFromResults();
    }

    private void showDownloaded(List<SubtitleSearchItem> items) {
        if (!checkSearchPlayback()) return;
        if (items.isEmpty()) onEmpty();
        else if (items.size() == 1) applySub(items.get(0).toSub());
        else replaceItems(items);
    }

    private void showItems(List<SubtitleSearchItem> items) {
        if (!checkSearchPlayback()) return;
        replaceItems(items);
    }

    private void replaceItems(List<SubtitleSearchItem> items) {
        saveState();
        binding.searchStatus.setVisibility(GONE);
        adapter.setItems(items);
        moreAvailable = false;
        loadingMore = false;
        showResults(false);
    }

    private void onEmpty() {
        showResults(adapter.getItemCount() == 0);
        Notify.show(R.string.error_empty);
    }

    private void onError(Exception e) {
        if (!checkSearchPlayback()) return;
        showResults(adapter.getItemCount() == 0);
        Notify.show(TextUtils.isEmpty(e.getMessage()) ? ResUtil.getString(R.string.error_empty) : e.getMessage());
    }

    private void saveState() {
        states.push(new State(adapter.getItems(), moreAvailable));
    }

    private boolean restoreState() {
        if (binding == null) return false;
        if ((!states.isEmpty() || canCancelRequest()) && !checkSearchPlayback()) return true;
        if (canCancelRequest()) {
            api.cancel();
            loadingMore = false;
            showResults(false);
            return true;
        }
        if (states.isEmpty()) return false;
        restore(states.pop());
        return true;
    }

    private void restore(State state) {
        api.cancel();
        loadingMore = false;
        adapter.setItems(state.items());
        moreAvailable = state.hasMore();
        setKeyword(keyword);
        setEpisode(episode);
        if (states.isEmpty()) bindSearchStatus();
        showResults(adapter.getItemCount() == 0);
    }

    private boolean canCancelRequest() {
        return binding.progress.getVisibility() == VISIBLE && adapter.getItemCount() > 0;
    }

    private boolean checkSearchPlayback() {
        if (!hasSearchPlayback()) {
            if (!closing && binding != null && isAdded()) dismissAllowingStateLoss();
            return false;
        }
        if (isCurrentPlayback()) return true;
        clearSearch();
        bindSearchInputs();
        bindSearchSource();
        return false;
    }

    private boolean hasSearchPlayback() {
        return !closing && isAdded() && binding != null && player != null && player.isSubtitlePlaybackActive();
    }

    private boolean isCurrentPlayback() {
        return Objects.equals(playbackTraceId, player.getSubtitlePlaybackId());
    }

    private void clearSearch() {
        resetSearch();
        showResults(true);
    }

    private void resetSearch() {
        api.cancel();
        resetResults();
        sources = List.of();
        keyword = null;
        episode = null;
        query = null;
    }

    private void resetResults() {
        states.clear();
        adapter.clear();
        loadingMore = false;
        moreAvailable = false;
        offsets = Map.of();
        failedSources.clear();
        if (binding != null) bindSearchStatus();
    }

    private void closeSearch() {
        if (closing) return;
        closing = true;
        if (player != null) player.removePlaybackTraceListener(playbackTraceListener);
        player = null;
        resetSearch();
    }

    @Override
    public void dismiss() {
        closeSearch();
        super.dismiss();
    }

    @Override
    public void dismissAllowingStateLoss() {
        closeSearch();
        super.dismissAllowingStateLoss();
    }

    @Override
    public void onCancel(@NonNull DialogInterface dialog) {
        closeSearch();
        super.onCancel(dialog);
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        closeSearch();
        super.onDismiss(dialog);
    }

    @Override
    public void onDestroyView() {
        binding.recycler.removeOnScrollListener(scrollListener);
        binding.recycler.setAdapter(null);
        closeSearch();
        binding = null;
        super.onDestroyView();
    }

    private record State(List<SubtitleSearchItem> items, boolean hasMore) {
    }
}
