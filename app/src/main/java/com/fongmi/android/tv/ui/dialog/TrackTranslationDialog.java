package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDialogFragment;
import androidx.core.view.WindowCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.media3.common.C;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogTrackTranslationBinding;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.subtitle.SubtitleExport;
import com.fongmi.android.tv.player.subtitle.SubtitleSelection;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.player.subtitle.SubtitleTranslation;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SubtitleArchive;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class TrackTranslationDialog {

    private static final int SURFACE_PANEL = 0xFF171A20;
    private static final int SURFACE_ROW = 0xFF222831;
    private static final int SURFACE_SELECTED = 0xFF26538F;
    private static final int TEXT_PRIMARY = 0xFFF4F6FA;
    private static final int TEXT_SECONDARY = 0xFFB4BEC9;
    private static final int FOCUS_STROKE = 0xFF4C8DFF;
    private static final ExecutorService EXPORT_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "subtitle-export");
        thread.setDaemon(true);
        return thread;
    });

    private PlayerManager player;
    private boolean restoreParent;

    public static TrackTranslationDialog create() {
        return new TrackTranslationDialog();
    }

    public TrackTranslationDialog player(@Nullable PlayerManager player) {
        this.player = player;
        return this;
    }

    public TrackTranslationDialog restoreParent(boolean restoreParent) {
        this.restoreParent = restoreParent;
        return this;
    }

    public void show(FragmentActivity activity) {
        FragmentManager manager = activity.getSupportFragmentManager();
        if (manager.isStateSaved()) return;
        for (Fragment fragment : manager.getFragments()) if (fragment instanceof BottomSheet || fragment instanceof SideSheet) return;
        if (ResUtil.isLand(activity) || Util.isLeanback()) new SideSheet(player, restoreParent).show(manager, null);
        else new BottomSheet(player, restoreParent).show(manager, null);
    }

    private static DialogTrackTranslationBinding inflate(LayoutInflater inflater, ViewGroup container) {
        return DialogTrackTranslationBinding.inflate(inflater, container, false);
    }

    private static Bundle ownerArguments(@Nullable PlayerManager player, boolean restoreParent) {
        Bundle arguments = new Bundle();
        arguments.putBoolean("restore_parent", restoreParent);
        if (player != null && !player.isReleased()) {
            arguments.putString("playback_id", player.getSubtitlePlaybackId());
            arguments.putString("trace", player.getPlaybackTraceId());
            arguments.putString("key", player.getKey());
            arguments.putString("url", player.getUrl());
        }
        return arguments;
    }

    @Nullable
    private static PlayerManager currentOwner(Fragment fragment, @Nullable PlayerManager existing) {
        PlayerManager candidate = fragment.getActivity() instanceof DanmakuDialog.Host host ? host.currentDanmakuPlayer() : existing;
        Bundle arguments = fragment.getArguments();
        if (candidate == null || candidate.isReleased() || arguments == null) return null;
        if (!arguments.containsKey("trace")) return candidate;
        return Objects.equals(arguments.getString("playback_id"), candidate.getSubtitlePlaybackId())
                && Objects.equals(arguments.getString("trace"), candidate.getPlaybackTraceId())
                && Objects.equals(arguments.getString("key"), candidate.getKey())
                && Objects.equals(arguments.getString("url"), candidate.getUrl()) ? candidate : null;
    }

    private static void restoreParent(Fragment fragment, @Nullable PlayerManager player, boolean restoreParent) {
        FragmentActivity activity = fragment.getActivity();
        PlayerManager owner = currentOwner(fragment, player);
        if (!restoreParent || activity == null || activity.isFinishing() || owner == null) return;
        TrackDialog.create().player(owner).type(C.TRACK_TYPE_TEXT).show(activity);
    }

    static final class Controller {

        private final Fragment fragment;
        private final DialogTrackTranslationBinding binding;
        private final PlayerManager player;
        private final Runnable listener = this::render;
        private boolean registered;
        private String renderedLanguage;
        private SubtitleSource renderedPrimary;
        private SubtitleSource renderedSecondary;
        private Boolean renderedLivePrimary;
        private Boolean renderedLiveSecondary;

        Controller(Fragment fragment, DialogTrackTranslationBinding binding, @Nullable PlayerManager player) {
            this.fragment = fragment;
            this.binding = binding;
            this.player = player;
        }

        void bind() {
            binding.panelRoot.setBackgroundColor(SURFACE_PANEL);
            binding.statusBanner.setBackground(createBox(SURFACE_ROW, false));
            binding.exportButton.setBackground(createFocusableBox(SURFACE_ROW));
            binding.stopButton.setBackground(createFocusableBox(0xFF3A2328));
            binding.settingsButton.setBackground(createFocusableBox(SURFACE_ROW));
            binding.exportButton.setOnClickListener(view -> onExport());
            binding.stopButton.setOnClickListener(view -> onStop());
            binding.settingsButton.setOnClickListener(view -> TranslationServicesDialog.show(fragment.getChildFragmentManager()));
            fragment.getChildFragmentManager().setFragmentResultListener(TranslationServicesDialog.RESULT, fragment.getViewLifecycleOwner(), (k, r) -> render());
            render();
        }

        void start() {
            if (player != null && !player.isReleased() && !registered) {
                player.addSubtitleTranslationListener(listener);
                registered = true;
            }
            render();
        }

        void stop() {
            if (player != null && registered) {
                player.removeSubtitleTranslationListener(listener);
                registered = false;
            }
        }

        void render() {
            if (!fragment.isAdded()) return;
            Context context = fragment.requireContext();
            String targetLang = SubtitleTranslationSetting.getTargetLanguage();
            renderStatus(context);
            if (!Objects.equals(renderedLanguage, targetLang) || binding.languages.getChildCount() == 0) {
                renderedLanguage = targetLang;
                renderLanguages(context, targetLang);
            }
            renderWholeActions(context);
            renderLiveActions(context);
            boolean hasExport = player != null && player.getLastTranslatedSubtitle() != null;
            boolean active = player != null && player.hasActiveSubtitleTranslation();
            binding.exportButton.setVisibility(hasExport ? View.VISIBLE : View.GONE);
            binding.stopButton.setVisibility(active ? View.VISIBLE : View.GONE);
        }

        private void renderStatus(Context context) {
            if (player == null || !player.hasActiveSubtitleTranslation()) {
                binding.statusBanner.setVisibility(View.GONE);
                return;
            }
            SubtitleTranslationSetting.Service service = player.getActiveSubtitleTranslationService();
            String serviceName = service != null ? context.getString(service.label) : "";
            if (player.isWholeSubtitleTranslationRunning()) {
                SubtitleTranslation.Progress progress = player.getSubtitleTranslationProgress();
                String status = progress != null && progress.total() > 0
                        ? context.getString(R.string.translation_player_status_whole, progress.completed(), progress.total())
                        : context.getString(R.string.translation_player_status_whole_pending);
                binding.statusBanner.setText(serviceName.isEmpty() ? status
                        : context.getString(R.string.translation_player_status_service, status, serviceName));
            } else if (player.isLiveSubtitleTranslationRunning()) {
                String lang = player.getLiveSubtitleTranslationLanguage();
                String display = SubtitleTranslationSetting.getLanguageDisplayName(lang == null ? SubtitleTranslationSetting.getTargetLanguage() : lang);
                if (!serviceName.isEmpty()) {
                    binding.statusBanner.setText(context.getString(R.string.translation_player_status_live, display, serviceName));
                } else {
                    binding.statusBanner.setText(context.getString(R.string.translation_player_status_live_pending, display));
                }
            }
            binding.statusBanner.setVisibility(View.VISIBLE);
        }

        private void renderLanguages(Context context, String selected) {
            if (binding.languages.getChildCount() != SubtitleTranslationSetting.TARGET_LANGUAGES.size()) {
                binding.languages.removeAllViews();
                for (String code : SubtitleTranslationSetting.TARGET_LANGUAGES) {
                    MaterialTextView chip = new MaterialTextView(context);
                    chip.setText(SubtitleTranslationSetting.getLanguageDisplayName(code));
                    chip.setTextSize(13f);
                    chip.setPadding(ResUtil.dp2px(12), ResUtil.dp2px(8), ResUtil.dp2px(12), ResUtil.dp2px(8));
                    chip.setClickable(true);
                    chip.setFocusable(true);
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    params.setMarginEnd(ResUtil.dp2px(8));
                    chip.setLayoutParams(params);
                    chip.setOnClickListener(view -> onSelectLanguage(code));
                    binding.languages.addView(chip);
                }
            }
            for (int i = 0; i < SubtitleTranslationSetting.TARGET_LANGUAGES.size(); i++) {
                String code = SubtitleTranslationSetting.TARGET_LANGUAGES.get(i);
                boolean isSelected = code.equals(selected);
                MaterialTextView chip = (MaterialTextView) binding.languages.getChildAt(i);
                chip.setTextColor(isSelected ? TEXT_PRIMARY : TEXT_SECONDARY);
                chip.setSelected(isSelected);
                chip.setBackground(createFocusableBox(isSelected ? SURFACE_SELECTED : SURFACE_ROW));
            }
        }

        private void renderWholeActions(Context context) {
            SubtitleSelection selection = player == null ? null : player.getSubtitleSelection();
            SubtitleSource primary = selection != null && SubtitleTranslation.supports(selection.primary()) ? selection.primary() : null;
            SubtitleSource secondary = selection != null && SubtitleTranslation.supports(selection.secondary()) ? selection.secondary() : null;
            if (binding.wholeActions.getChildCount() > 0 && Objects.equals(renderedPrimary, primary) && Objects.equals(renderedSecondary, secondary)) return;
            renderedPrimary = primary;
            renderedSecondary = secondary;
            binding.wholeActions.removeAllViews();
            int added = 0;
            if (primary != null) {
                addActionRow(binding.wholeActions, context, context.getString(R.string.translation_player_whole_primary, primary.label()), () -> startWhole(primary));
                added++;
            }
            if (secondary != null) {
                addActionRow(binding.wholeActions, context, context.getString(R.string.translation_player_whole_secondary, secondary.label()), () -> startWhole(secondary));
                added++;
            }
            if (added == 0) {
                addHintRow(binding.wholeActions, context, context.getString(R.string.translation_player_whole_empty));
            }
        }

        private void renderLiveActions(Context context) {
            boolean livePrimary = player != null && player.canLiveTranslateSubtitle(false);
            boolean liveSecondary = player != null && player.canLiveTranslateSubtitle(true);
            if (binding.liveActions.getChildCount() > 0 && Objects.equals(renderedLivePrimary, livePrimary) && Objects.equals(renderedLiveSecondary, liveSecondary)) return;
            renderedLivePrimary = livePrimary;
            renderedLiveSecondary = liveSecondary;
            binding.liveActions.removeAllViews();
            int added = 0;
            if (livePrimary) {
                addActionRow(binding.liveActions, context, context.getString(R.string.translation_player_live_primary), () -> startLive(false));
                added++;
            }
            if (liveSecondary) {
                addActionRow(binding.liveActions, context, context.getString(R.string.translation_player_live_secondary), () -> startLive(true));
                added++;
            }
            if (added == 0) {
                addHintRow(binding.liveActions, context, context.getString(R.string.translation_player_live_unavailable));
            }
        }

        private void addActionRow(ViewGroup parent, Context context, String label, Runnable onClick) {
            MaterialTextView row = new MaterialTextView(context);
            row.setText(label);
            row.setTextSize(14f);
            row.setTextColor(TEXT_PRIMARY);
            row.setMinHeight(ResUtil.dp2px(44));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(ResUtil.dp2px(14), ResUtil.dp2px(10), ResUtil.dp2px(14), ResUtil.dp2px(10));
            row.setClickable(true);
            row.setFocusable(true);
            row.setBackground(createFocusableBox(SURFACE_ROW));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = ResUtil.dp2px(8);
            row.setLayoutParams(params);
            row.setOnClickListener(view -> onClick.run());
            parent.addView(row);
        }

        private void addHintRow(ViewGroup parent, Context context, String text) {
            MaterialTextView row = new MaterialTextView(context);
            row.setText(text);
            row.setTextSize(13f);
            row.setTextColor(TEXT_SECONDARY);
            row.setPadding(ResUtil.dp2px(4), ResUtil.dp2px(4), ResUtil.dp2px(4), ResUtil.dp2px(4));
            parent.addView(row);
        }

        private void onSelectLanguage(String code) {
            SubtitleTranslationSetting.putTargetLanguage(code);
            if (player != null && player.isLiveSubtitleTranslationRunning()) {
                player.setLiveSubtitleTranslationLanguage(code);
            }
            render();
        }

        private void startWhole(SubtitleSource source) {
            if (player == null) return;
            if (SubtitleTranslationSetting.getReadyConfigs().isEmpty()) {
                Notify.show(R.string.translation_player_no_service);
                return;
            }
            player.startWholeSubtitleTranslation(source, SubtitleTranslationSetting.getTargetLanguage());
            render();
        }

        private void startLive(boolean secondary) {
            if (player == null) return;
            if (SubtitleTranslationSetting.getReadyConfigs().isEmpty()) {
                Notify.show(R.string.translation_player_no_service);
                return;
            }
            player.startLiveSubtitleTranslation(secondary, SubtitleTranslationSetting.getTargetLanguage());
            render();
        }

        private void onStop() {
            if (player == null) return;
            player.stopSubtitleTranslation();
            render();
        }

        private void onExport() {
            if (player == null || !fragment.isAdded()) return;
            SubtitleTranslation.TranslatedTrack track = player.getLastTranslatedSubtitle();
            if (track == null || track.file() == null) return;
            Context appContext = fragment.requireContext().getApplicationContext();
            exportTrack(appContext, track, EXPORT_EXECUTOR);
        }

        static void exportTrack(Context appContext, SubtitleTranslation.TranslatedTrack track, Executor executor) {
            File source = track.file();
            if (source == null) return;
            String filename = SubtitleExport.suggestedFileName(track.label(), track.mimeType());
            SubtitleArchive.retain(source);
            try {
                executor.execute(() -> {
                    try {
                        SubtitleExport.toDownloads(appContext.getContentResolver(), source, filename);
                        App.post(() -> Notify.show(appContext.getString(R.string.translation_player_export_success, filename)));
                    } catch (java.io.IOException | RuntimeException ignored) {
                        App.post(() -> Notify.show(R.string.translation_player_export_failed));
                    } finally {
                        SubtitleArchive.release(source);
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                SubtitleArchive.release(source);
                App.post(() -> Notify.show(R.string.translation_player_export_failed));
            }
        }

        private static GradientDrawable createBox(int fill, boolean focused) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(fill);
            d.setCornerRadius(ResUtil.dp2px(8));
            if (focused) d.setStroke(ResUtil.dp2px(2), FOCUS_STROKE);
            return d;
        }

        private static StateListDrawable createFocusableBox(int fill) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_focused}, createBox(fill, true));
            states.addState(new int[]{android.R.attr.state_pressed}, createBox(0xFF2F3848, true));
            states.addState(new int[]{}, createBox(fill, false));
            return states;
        }

    }

    public static final class BottomSheet extends BaseBottomSheetDialog {

        private DialogTrackTranslationBinding binding;
        private Controller controller;
        private PlayerManager player;
        private boolean restoreParent;

        public BottomSheet() {}

        BottomSheet(@Nullable PlayerManager player, boolean restoreParent) {
            this.player = player;
            this.restoreParent = restoreParent;
            setArguments(ownerArguments(player, restoreParent));
        }

        @Override
        public void onAttach(@NonNull Context context) {
            super.onAttach(context);
            restoreParent = getArguments() != null && getArguments().getBoolean("restore_parent");
            player = currentOwner(this, player);
        }

        @NonNull
        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            Dialog dialog = super.onCreateDialog(savedInstanceState);
            configureWindow(dialog);
            return dialog;
        }

        @Override
        protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
            return binding = TrackTranslationDialog.inflate(inflater, container);
        }

        @Override
        protected void initView() {
            player = currentOwner(this, player);
            bindController();
        }

        @Override
        public void onStart() {
            super.onStart();
            configureWindow(getDialog());
            rebindController();
            if (controller != null) controller.start();
        }

        @Override
        public void onResume() {
            super.onResume();
            rebindController();
            if (controller != null) controller.start();
        }

        @Override
        public void onStop() {
            if (controller != null) controller.stop();
            super.onStop();
        }

        @Override
        public void onDismiss(@NonNull DialogInterface dialog) {
            releaseController();
            super.onDismiss(dialog);
            TrackTranslationDialog.restoreParent(this, player, restoreParent);
        }

        @Override
        public void onDestroyView() {
            releaseController();
            binding = null;
            super.onDestroyView();
        }

        private void bindController() {
            controller = new Controller(this, binding, player);
            controller.bind();
        }

        private void rebindController() {
            PlayerManager current = currentOwner(this, player);
            if (binding == null || current == player) return;
            releaseController();
            player = current;
            bindController();
        }

        private void releaseController() {
            if (controller != null) {
                controller.stop();
                controller = null;
            }
        }

        @Override
        protected boolean transparent() {
            return true;
        }

        @Override
        protected boolean stableOverlay() {
            return true;
        }

        @Override
        protected void setBehavior(BottomSheetDialog dialog) {
            FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet == null) return;
            sheet.setBackgroundColor(ResUtil.getColor(R.color.transparent));
            if (sheet.getParent() instanceof View) ((View) sheet.getParent()).setBackgroundColor(ResUtil.getColor(R.color.transparent));
            int screen = ResUtil.getScreenHeight(requireContext());
            int height = Math.max(ResUtil.dp2px(380), Math.min(ResUtil.dp2px(560), Math.round(screen * 0.65f)));
            ViewGroup.LayoutParams params = sheet.getLayoutParams();
            params.height = height;
            sheet.setLayoutParams(params);
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(sheet);
            behavior.setPeekHeight(height);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            behavior.setSkipCollapsed(true);
            behavior.setDraggable(false);
        }

        private void configureWindow(Dialog dialog) {
            if (dialog == null || dialog.getWindow() == null) return;
            Window window = dialog.getWindow();
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.setDimAmount(0f);
            window.setBackgroundDrawableResource(android.R.color.transparent);
            WindowCompat.setDecorFitsSystemWindows(window, true);
        }
    }

    public static final class SideSheet extends AppCompatDialogFragment {

        private DialogTrackTranslationBinding binding;
        private Controller controller;
        private PlayerManager player;
        private boolean restoreParent;

        public SideSheet() {}

        SideSheet(@Nullable PlayerManager player, boolean restoreParent) {
            this.player = player;
            this.restoreParent = restoreParent;
            setArguments(ownerArguments(player, restoreParent));
        }

        @Override
        public void onAttach(@NonNull Context context) {
            super.onAttach(context);
            restoreParent = getArguments() != null && getArguments().getBoolean("restore_parent");
            player = currentOwner(this, player);
        }

        @NonNull
        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            Dialog dialog = super.onCreateDialog(savedInstanceState);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            configureSideWindow(dialog);
            return dialog;
        }

        @Nullable
        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
            binding = TrackTranslationDialog.inflate(inflater, container);
            FrameLayout overlay = new FrameLayout(requireContext());
            overlay.setBackgroundColor(Color.TRANSPARENT);
            overlay.setOnClickListener(view -> dismiss());
            binding.getRoot().setClickable(true);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(getSideWidth(), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
            overlay.addView(binding.getRoot(), params);
            return overlay;
        }

        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            player = currentOwner(this, player);
            bindController();
        }

        @Override
        public void onStart() {
            super.onStart();
            configureSideWindow(getDialog());
            rebindController();
            if (controller != null) controller.start();
        }

        @Override
        public void onResume() {
            super.onResume();
            rebindController();
            if (controller != null) controller.start();
        }

        @Override
        public void onStop() {
            if (controller != null) controller.stop();
            super.onStop();
        }

        @Override
        public void onDismiss(@NonNull DialogInterface dialog) {
            releaseController();
            super.onDismiss(dialog);
            TrackTranslationDialog.restoreParent(this, player, restoreParent);
        }

        @Override
        public void onDestroyView() {
            releaseController();
            binding = null;
            super.onDestroyView();
        }

        private void bindController() {
            controller = new Controller(this, binding, player);
            controller.bind();
        }

        private void rebindController() {
            PlayerManager current = currentOwner(this, player);
            if (binding == null || current == player) return;
            releaseController();
            player = current;
            bindController();
        }

        private void releaseController() {
            if (controller != null) {
                controller.stop();
                controller = null;
            }
        }

        private int getSideWidth() {
            return Math.max(ResUtil.dp2px(320), Math.min(ResUtil.dp2px(420), ResUtil.getScreenWidth(requireContext()) / 2));
        }

        private void configureSideWindow(@Nullable Dialog dialog) {
            if (dialog == null || dialog.getWindow() == null) return;
            Window window = dialog.getWindow();
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.setDimAmount(0f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
            WindowCompat.setDecorFitsSystemWindows(window, false);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            Util.hideSystemUI(window);
        }
    }
}
