package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.databinding.DialogDanmakuBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.PlaybackTrace;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.ui.adapter.DanmakuAdapter;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.Util;

public final class DanmakuDialog extends BaseBottomSheetDialog implements DanmakuAdapter.OnClickListener {

    private static final String STATE_PENDING_URI = "pending_danmaku_uri";
    private static final String STATE_PENDING_NAME = "pending_danmaku_name";
    private static final String STATE_PENDING_TRACE = "pending_danmaku_trace";
    private static final String STATE_PENDING_KEY = "pending_danmaku_key";
    private static final String STATE_PENDING_URL = "pending_danmaku_url";
    private static final String STATE_PICKER_TRACE = "danmaku_picker_trace";
    private static final String STATE_PICKER_KEY = "danmaku_picker_key";
    private static final String STATE_PICKER_URL = "danmaku_picker_url";
    private static final String STATE_PICKER_MANAGER = "danmaku_picker_manager";
    private static final String STATE_PICKER_ENGINE = "danmaku_picker_engine";

    private final DanmakuAdapter adapter;
    private DialogDanmakuBinding binding;
    private PlayerManager player;
    private String siteKey;
    private String vodId;
    private String rawTitle;
    private String episodeName;
    private int tmdbId;
    private int tmdbSeasonNumber;
    private Runnable onManualSelection;
    @Nullable private String pendingUri;
    @Nullable private String pendingName;
    @Nullable private String pendingTrace;
    @Nullable private String pendingKey;
    @Nullable private String pendingUrl;
    @Nullable private String pickerTrace;
    @Nullable private String pickerKey;
    @Nullable private String pickerUrl;
    @Nullable private PlayerManager pickerManager;
    @Nullable private androidx.media3.common.Player pickerEngine;
    private int pickerManagerId;
    private int pickerEngineId;

    public interface Host {

        boolean isDanmakuFullscreen();

        @Nullable
        default PlayerManager currentDanmakuPlayer() {
            return null;
        }

        default void invalidateAutoDanmaku() {
        }
    }

    public static DanmakuDialog create() {
        return new DanmakuDialog();
    }

    public DanmakuDialog() {
        this.adapter = new DanmakuAdapter(this);
    }

    public DanmakuDialog player(PlayerManager player) {
        this.player = player;
        applyPendingDanmaku();
        return this;
    }

    public DanmakuDialog onManualSelection(Runnable callback) {
        this.onManualSelection = callback;
        return this;
    }

    public DanmakuDialog identity(String siteKey, String vodId, String rawTitle, String episodeName) {
        this.siteKey = clean(siteKey);
        this.vodId = clean(vodId);
        this.rawTitle = clean(rawTitle);
        this.episodeName = clean(episodeName);
        return this;
    }

    public DanmakuDialog tmdb(int tmdbId, int tmdbSeasonNumber) {
        this.tmdbId = tmdbId;
        this.tmdbSeasonNumber = tmdbSeasonNumber;
        return this;
    }

    public void show(FragmentActivity activity) {
        for (Fragment f : activity.getSupportFragmentManager().getFragments()) if (f instanceof DanmakuDialog) return;
        show(activity.getSupportFragmentManager(), null);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            pendingUri = savedInstanceState.getString(STATE_PENDING_URI);
            pendingName = savedInstanceState.getString(STATE_PENDING_NAME);
            pendingTrace = savedInstanceState.getString(STATE_PENDING_TRACE);
            pendingKey = savedInstanceState.getString(STATE_PENDING_KEY);
            pendingUrl = savedInstanceState.getString(STATE_PENDING_URL);
            pickerTrace = savedInstanceState.getString(STATE_PICKER_TRACE);
            pickerKey = savedInstanceState.getString(STATE_PICKER_KEY);
            pickerUrl = savedInstanceState.getString(STATE_PICKER_URL);
            pickerManagerId = savedInstanceState.getInt(STATE_PICKER_MANAGER);
            pickerEngineId = savedInstanceState.getInt(STATE_PICKER_ENGINE);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (!TextUtils.isEmpty(pendingUri)) outState.putString(STATE_PENDING_URI, pendingUri);
        if (!TextUtils.isEmpty(pendingName)) outState.putString(STATE_PENDING_NAME, pendingName);
        if (!TextUtils.isEmpty(pendingTrace)) outState.putString(STATE_PENDING_TRACE, pendingTrace);
        if (!TextUtils.isEmpty(pendingKey)) outState.putString(STATE_PENDING_KEY, pendingKey);
        if (!TextUtils.isEmpty(pendingUrl)) outState.putString(STATE_PENDING_URL, pendingUrl);
        if (!TextUtils.isEmpty(pickerTrace)) {
            outState.putString(STATE_PICKER_TRACE, pickerTrace);
            outState.putString(STATE_PICKER_KEY, pickerKey);
            outState.putString(STATE_PICKER_URL, pickerUrl);
            outState.putInt(STATE_PICKER_MANAGER, pickerManagerId);
            outState.putInt(STATE_PICKER_ENGINE, pickerEngineId);
        }
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogDanmakuBinding.inflate(inflater, container, false);
    }

    @Override public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        if (getActivity() instanceof Host host) {
            onManualSelection = host::invalidateAutoDanmaku;
            if (player == null) player = host.currentDanmakuPlayer();
        }
        applyPendingDanmaku();
    }

    @Override public void onStart() {
        super.onStart();
        if (player == null && getActivity() instanceof Host host) {
            onManualSelection = host::invalidateAutoDanmaku;
            player = host.currentDanmakuPlayer();
            applyPendingDanmaku();
            if (binding != null) {
                binding.recycler.setAdapter(player == null ? adapter : adapter.addAll(player.getDanmakus()));
                binding.recycler.setVisibility(adapter.getItemCount() == 0 ? View.GONE : View.VISIBLE);
                binding.search.setVisibility(player == null || player.getMetadata() == null || TextUtils.isEmpty(DanmakuSetting.getValidApiUrl()) ? View.GONE : View.VISIBLE);
                binding.content.setVisibility(player == null ? View.GONE : View.VISIBLE);
            }
        }
    }

    @Override
    protected void initView() {
        binding.recycler.setItemAnimator(null);
        binding.recycler.setHasFixedSize(true);
        if (player != null) {
            binding.recycler.setAdapter(adapter.addAll(player.getDanmakus()));
            binding.recycler.post(() -> binding.recycler.scrollToPosition(adapter.getSelected()));
        } else {
            binding.recycler.setAdapter(adapter);
        }
        binding.recycler.addItemDecoration(new SpaceItemDecoration(1, 16));
        binding.recycler.setVisibility(adapter.getItemCount() == 0 ? View.GONE : View.VISIBLE);
        binding.search.setVisibility(player == null || player.getMetadata() == null || TextUtils.isEmpty(DanmakuSetting.getValidApiUrl()) ? View.GONE : View.VISIBLE);
        binding.content.setVisibility(player == null ? View.GONE : View.VISIBLE);
        binding.load.setChecked(DanmakuSetting.isLoad());
        updateLoadUi(DanmakuSetting.isLoad());
        applyPendingDanmaku();
    }

    @Override
    protected void initEvent() {
        binding.search.setOnClickListener(this::onSearch);
        binding.content.setOnClickListener(this::onContent);
        binding.load.setOnCheckedChangeListener((button, checked) -> onLoadChanged(checked));
        // 焦点由 loadHost 承载（开关自身不聚焦，否则宿主的焦点环不会出现），
        // 所以点击/遥控确定的切换必须由宿主转给开关。
        // loadHost 只在 leanback 布局中存在：main 里声明 @id/loadHost 后按 id 查找，
        // mobile 布局查不到会返回 null，整段跳过，mobile 行为与改动前完全一致。
        View loadHost = binding.getRoot().findViewById(R.id.loadHost);
        if (loadHost != null && loadHost != binding.load) loadHost.setOnClickListener(view -> binding.load.toggle());
        binding.choose.setOnClickListener(this::onChoose);
        binding.setting.setOnClickListener(this::onSetting);
    }

    private void onLoadChanged(boolean enabled) {
        DanmakuSetting.putLoad(enabled);
        DanmakuSetting.putShow(enabled);
        if (player != null) player.setDanmakuEnabled(enabled);
        updateLoadUi(enabled);
    }

    private void updateLoadUi(boolean enabled) {
        binding.recycler.setAlpha(enabled ? 1f : 0.45f);
    }

    private void onSearch(View view) {
        FragmentActivity activity = getActivity();
        if (activity == null || player == null) return;
        dismissAllowingStateLoss();
        if (shouldUseInputDialog(activity))
            DanmakuSearchInputDialog.create().player(player).onManualSelection(onManualSelection).identity(siteKey, vodId, rawTitle, episodeName).tmdb(tmdbId, tmdbSeasonNumber).restoreParent(true).show(activity);
        else
            DanmakuSearchDialog.create().player(player).onManualSelection(onManualSelection).identity(siteKey, vodId, rawTitle, episodeName).tmdb(tmdbId, tmdbSeasonNumber).restoreParent(true).show(activity);
    }

    private void onContent(View view) {
        FragmentActivity activity = getActivity();
        if (activity == null || player == null) return;
        dismissAllowingStateLoss();
        DanmakuContentDialog.create().player(player).onManualSelection(onManualSelection).restoreParent(true).show(activity);
    }

    private boolean shouldUseInputDialog(FragmentActivity activity) {
        return Util.isMobile() && (!(activity instanceof Host) || !((Host) activity).isDanmakuFullscreen());
    }

    public void refresh() {
        if (binding == null || player == null) return;
        adapter.clear();
        adapter.addAll(player.getDanmakus());
        binding.recycler.setVisibility(adapter.getItemCount() == 0 ? View.GONE : View.VISIBLE);
        if (adapter.getItemCount() > 0) binding.recycler.post(() -> binding.recycler.scrollToPosition(adapter.getSelected()));
    }

    private void onChoose(View view) {
        if (!capturePickerOwner()) return;
        FileChooser.from(launcher).show(new String[]{"text/*"});
        if (player != null) player.pause();
    }

    private void onSetting(View view) {
        FragmentActivity activity = getActivity();
        if (activity == null) return;
        dismissAllowingStateLoss();
        DanmakuSettingDialog.create().player(player).onManualSelection(onManualSelection).restoreParent(true).show(activity);
    }

    @Override
    public void onItemClick(Danmaku item) {
        if (onManualSelection != null) onManualSelection.run();
        if (player != null) player.setDanmaku(item.isSelected() ? Danmaku.empty() : item);
        dismiss();
    }

    @Override
    protected boolean transparent() {
        return true;
    }

    @Override
    protected boolean stableOverlay() {
        return true;
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private final ActivityResultLauncher<Intent> launcher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
        onDanmakuUriSelected(result.getData().getData(), result.getData().getFlags());
    });

    private void onDanmakuUriSelected(@NonNull Uri uri, int intentFlags) {
        if (TextUtils.isEmpty(pickerTrace) || player != null && !isCurrentPickerOwner()) {
            pendingUri = null;
            pendingName = null;
            pendingTrace = null; pendingKey = null; pendingUrl = null;
            return;
        }
        Context context = getContext();
        if (context != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            try {
                int flags = intentFlags & Intent.FLAG_GRANT_READ_URI_PERMISSION;
                if (flags != 0) context.getContentResolver().takePersistableUriPermission(uri, flags);
            } catch (SecurityException ignored) {
            }
        }
        String url = uri.toString();
        String name = resolveDisplayName(context, uri, url);
        if (player == null) {
            pendingUri = url;
            pendingName = name;
            pendingTrace = pickerTrace;
            pendingKey = pickerKey;
            pendingUrl = pickerUrl;
            return;
        }
        applySelectedDanmaku(name, url);
    }

    private void applyPendingDanmaku() {
        if (player == null || TextUtils.isEmpty(pendingUri)) return;
        String uri = pendingUri;
        String name = TextUtils.isEmpty(pendingName) ? uri : pendingName;
        boolean sameOrigin = TextUtils.equals(pendingTrace, player.getPlaybackTraceId())
                && TextUtils.equals(pendingKey, player.getKey()) && TextUtils.equals(pendingUrl, player.getUrl());
        pendingUri = null;
        pendingName = null;
        pendingTrace = null;
        pendingKey = null;
        pendingUrl = null;
        if (sameOrigin) applySelectedDanmaku(name, uri);
    }

    private void applySelectedDanmaku(String name, String url) {
        if (!isCurrentPickerOwner()) return;
        if (onManualSelection != null) onManualSelection.run();
        if (!isCurrentPickerOwner()) return;
        Danmaku item = Danmaku.from(url);
        item.setName(name);
        player.setDanmaku(item);
        if (isAdded()) dismissAllowingStateLoss();
    }

    private boolean capturePickerOwner() {
        pendingUri = null;
        pendingName = null;
        pendingTrace = null; pendingKey = null; pendingUrl = null;
        pickerTrace = null;
        if (player == null || player.isReleased()) return false;
        String trace = player.getPlaybackTraceId();
        if (TextUtils.isEmpty(trace) || PlaybackTrace.NONE.equals(trace)) return false;
        pickerTrace = trace;
        pickerKey = player.getKey();
        pickerUrl = player.getUrl();
        pickerManager = player;
        pickerEngine = player.getPlayer();
        pickerManagerId = System.identityHashCode(player);
        pickerEngineId = System.identityHashCode(pickerEngine);
        return true;
    }

    private boolean isCurrentPickerOwner() {
        return player != null && !player.isReleased() && !TextUtils.isEmpty(pickerTrace)
                && TextUtils.equals(pickerTrace, player.getPlaybackTraceId())
                && TextUtils.equals(pickerKey, player.getKey()) && TextUtils.equals(pickerUrl, player.getUrl())
                && (pickerManager == null || pickerManager == player)
                && (pickerEngine == null || pickerEngine == player.getPlayer())
                && pickerManagerId == System.identityHashCode(player)
                && pickerEngineId == System.identityHashCode(player.getPlayer());
    }

    static String resolveDisplayName(@Nullable Context context, @NonNull Uri uri, String fallback) {
        if (context != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (col >= 0) {
                        String display = cursor.getString(col);
                        if (!TextUtils.isEmpty(display)) return display;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        String segment = uri.getLastPathSegment();
        return TextUtils.isEmpty(segment) ? fallback : segment;
    }
}
