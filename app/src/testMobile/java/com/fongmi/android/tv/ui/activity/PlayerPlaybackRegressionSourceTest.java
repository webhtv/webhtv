package com.fongmi.android.tv.ui.activity;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlayerPlaybackRegressionSourceTest {

    @Test
    public void autoLineFallbackRebuildsRememberedPlayerBeforeFetchingNextLine() throws Exception {
        String mobile = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String leanback = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");

        assertAutoLineFallbackRebuildsPlayer("mobile", mobile);
        assertAutoLineFallbackRebuildsPlayer("leanback", leanback);
    }

    private static void assertAutoLineFallbackRebuildsPlayer(String label, String source) {
        String signature = "protected void onError(String msg)";
        int method = source.indexOf(signature);
        int next = source.indexOf("\n    @Override", method);
        assertTrue(label + " onError must exist", method >= 0 && next > method);
        String body = source.substring(method, next);
        int stop = body.indexOf("player().stop();");
        int prepare = body.indexOf("applyHistoryPlayerKernel(true);");
        int flow = body.indexOf("startFlow();");
        assertTrue(label + " onError must stop the failed engine before rebuilding it", stop >= 0);
        assertTrue(label + " onError must recreate the remembered player before automatic line fallback", prepare > stop && prepare < flow);
        assertTrue(label + " automatic line fallback must still start after cleanup", flow > prepare);
        assertFalse(label + " onError must not prepare the remembered kernel twice",
                body.contains("player().preparePlayer(applyHistoryPlayerKernel(), true);"));
        // 音质档解不开（酷我无损给的是加密封装 .mflac）只能换档位，不是换内核/换源：
        // 这一步必须在错误页与自动换源之前接管，否则用户先看到错误页、随后换到一个同样解不开的档。
        int downgrade = body.indexOf("if (tryQualityDowngrade(failedUrl, msg)) return;");
        int showError = body.indexOf("showError(msg);");
        assertTrue(label + " audio quality downgrade must run after the engine cleanup", downgrade > prepare);
        assertTrue(label + " audio quality downgrade must run before the error page and line fallback",
                showError > downgrade);
    }

    @Test
    public void automaticLineFallbackForcePreparesEvenForTheRememberedKernel() throws Exception {
        String source = readMainJava("com", "fongmi", "android", "tv", "player", "PlayerManager.java");
        int method = source.indexOf("public void preparePlayer(int type, boolean force)");
        int methodEnd = source.indexOf("public void switchPlayer(int type, PlaySpec", method);
        assertTrue("PlayerManager preparePlayer force overload must exist", method >= 0 && methodEnd > method);

        String body = source.substring(method, methodEnd);
        assertTrue("automatic fallback must force rebuilding even when the remembered kernel is active",
                body.contains("if (engine == null || player == null || (next == playerType && !force)) return;"));
        assertTrue("forced automatic fallback must reset the failed video surface",
                body.contains("callback.onPlayerRebuild(player, force);"));
        int rebuild = body.indexOf("callback.onPlayerRebuild(player, force);");
        int clearSpec = body.indexOf("spec = null;");
        assertTrue("forced automatic fallback must keep ownership while rebuilding the video surface",
                rebuild >= 0 && clearSpec > rebuild);
    }

    @Test
    public void episodeNavigationUsesTheFullFlagListAcrossRangePages() throws Exception {
        String mobile = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        int adjacent = mobile.indexOf("private Episode getAdjacentEpisode(int offset)");
        int adjacentEnd = mobile.indexOf("\n    private ", adjacent + 1);
        String adjacentBlock = mobile.substring(adjacent, adjacentEnd);

        assertTrue("range-paged episode navigation must resolve adjacent episodes from the full selected flag",
                adjacentBlock.contains("getFlag().getEpisodes()"));
        assertFalse("range-paged episode navigation must not stop at the currently displayed page",
                adjacentBlock.contains("mEpisodeAdapter.getItems()"));
    }

    @Test
    public void customPlayerButtonOrderPreservesSpacerAndRefreshesVisibleFocusChain() throws Exception {
        String source = readMainJava("com", "fongmi", "android", "tv", "setting", "PlayerButtonSetting.java");
        int applyOrder = source.indexOf("public static void applyOrder(ViewGroup container, Map<String, View> views)");
        int applyVisibility = source.indexOf("public static void applyVisibility(Map<String, View> views)");
        int reorder = source.indexOf("private static void reorderViewsPreservingUnmanagedChildren");
        int focus = source.indexOf("private static void updateFocusNavigation(Map<String, View> views)");

        assertTrue("custom order must preserve the spacer and other unmanaged controls in their original child slots",
                applyOrder >= 0
                        && source.indexOf("reorderViewsPreservingUnmanagedChildren(container, ordered);", applyOrder) > applyOrder
                        && reorder > applyOrder
                        && source.indexOf("container.removeAllViews();", reorder) > reorder
                        && source.indexOf("if (managed.contains(child))", reorder) > reorder);
        assertTrue("visibility refreshes must rebuild a circular focus chain from the container's currently visible children",
                applyVisibility >= 0
                        && source.indexOf("updateFocusNavigation(views);", applyVisibility) > applyVisibility
                        && focus >= 0
                        && source.indexOf("view.getVisibility() == View.VISIBLE && view.isFocusable()", focus) > focus
                        && source.indexOf("View prev = i > 0 ? focusable.get(i - 1) : focusable.get(focusable.size() - 1);", focus) > focus
                        && source.indexOf("View next = i < focusable.size() - 1 ? focusable.get(i + 1) : focusable.get(0);", focus) > focus
                        && source.indexOf("current.setNextFocusLeftId(prev.getId());", focus) > focus
                        && source.indexOf("current.setNextFocusRightId(next.getId());", focus) > focus);
    }

    @Test
    public void runtimePlayerActionsRefreshFocusAfterVisibilityChanges() throws Exception {
        String leanback = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String mobile = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");

        assertFocusRefreshAfter(leanback,
                "private void setEpisodeAdapter(List<Episode> items, boolean scrollToCurrent)",
                "PlayerButtonSetting.apply(mBinding.control.action.episodes, PlayerButtonSetting.EPISODES,");
        assertFocusRefreshAfter(leanback,
                "private void setQualityVisible(boolean visible)",
                "PlayerButtonSetting.apply(mBinding.control.action.actionQuality, PlayerButtonSetting.QUALITY,");
        assertFocusRefreshAfter(leanback,
                "private void setAdFeedbackVisible()",
                "mBinding.control.action.adFeedback.setVisibility");
        assertFocusRefreshAfter(mobile,
                "private void setQualityVisible(boolean visible)",
                "PlayerButtonSetting.apply(mBinding.control.action.actionQuality, PlayerButtonSetting.QUALITY,");
        assertFocusRefreshAfter(mobile,
                "private void setAdFeedbackVisible()",
                "mBinding.control.action.adFeedback.setVisibility");

        int refresh = leanback.indexOf("private void applyActionButtonVisibility()");
        int refreshEnd = leanback.indexOf("\n    private ", refresh + 1);
        int immersive = leanback.indexOf("updateImmersiveAudioAction();", refresh);
        int diagnostic = leanback.indexOf("updatePanDiagnosticAction();", refresh);
        int rebuild = leanback.indexOf("PlayerButtonSetting.applyVisibility(mActionButtons);", refresh);
        assertTrue("leanback must update runtime-only action visibility before rebuilding the full focus chain",
                refresh >= 0 && refreshEnd > refresh
                        && immersive > refresh && immersive < rebuild
                        && diagnostic > refresh && diagnostic < rebuild
                        && rebuild < refreshEnd);
    }

    @Test
    public void panDiagnosticRespectsTheConfiguredPlayerButtonOrder() throws Exception {
        String leanback = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        int setup = leanback.indexOf("private void setupActionButtons()");
        int applyOrder = leanback.indexOf("PlayerButtonSetting.applyOrder(mBinding.control.action.container, mActionButtons);", setup);

        assertTrue("pan diagnostic must remain in the configurable action catalog",
                setup >= 0
                        && applyOrder > setup
                        && leanback.indexOf("addActionButton(PlayerButtonSetting.PAN_DIAGNOSTIC, mBinding.control.action.panDiagnostic);", setup) < applyOrder);
        assertFalse("manual pan diagnostic placement is dead once the action is managed by PlayerButtonSetting",
                leanback.contains("private void placePanDiagnosticAction()"));
        assertFalse("configured order must not be overwritten by a second manual pan diagnostic placement",
                leanback.contains("placePanDiagnosticAction();"));
    }

    @Test
    public void allPlayerActionButtonsUseTheSharedSettingsCatalog() throws Exception {
        String settings = readMainJava("com", "fongmi", "android", "tv", "setting", "PlayerButtonSetting.java");
        String leanback = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String mobile = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String tmdb = readMainJava("com", "fongmi", "android", "tv", "ui", "activity", "TmdbDetailActivity.java");

        String[] catalog = {
                "new Item(QUALITY, R.string.detail_quality)",
                "new Item(PAN_DIAGNOSTIC, R.string.pan_diagnostic_entry)",
                "new Item(KARAOKE, R.string.player_karaoke_mode)",
                "new Item(IMMERSIVE_AUDIO, R.string.player_immersive_audio_mode)",
                "new Item(SEARCH, R.string.play_search)",
                "new Item(PARSE, R.string.parse)",
                "new Item(DISPLAY, R.string.control_display)",
                "new Item(AD_FEEDBACK, R.string.play_ad_feedback)",
                "new Item(CAST, R.string.play_cast)",
                "new Item(TIMER, R.string.play_timer)"
        };
        for (String item : catalog) assertTrue("player button settings catalog is missing " + item, settings.contains(item));

        String[] leanbackMappings = {
                "addActionButton(PlayerButtonSetting.SEARCH, mBinding.control.action.search);",
                "addActionButton(PlayerButtonSetting.PAN_DIAGNOSTIC, mBinding.control.action.panDiagnostic);",
                "addActionButton(PlayerButtonSetting.QUALITY, mBinding.control.action.actionQuality);",
                "addActionButton(PlayerButtonSetting.KARAOKE, mBinding.control.action.karaoke);",
                "addActionButton(PlayerButtonSetting.IMMERSIVE_AUDIO, mBinding.control.action.immersiveAudio);",
                "addActionButton(PlayerButtonSetting.AD_FEEDBACK, mBinding.control.action.adFeedback);",
                "addActionButton(PlayerButtonSetting.CAST, mBinding.control.action.cast);",
                "addActionButton(PlayerButtonSetting.TIMER, mBinding.control.action.timer);"
        };
        for (String mapping : leanbackMappings) assertTrue("leanback VideoActivity is missing " + mapping, leanback.contains(mapping));

        String[] mobileMappings = {
                "addActionButton(PlayerButtonSetting.QUALITY, mBinding.control.action.actionQuality);",
                "addActionButton(PlayerButtonSetting.KARAOKE, mBinding.control.action.karaoke);",
                "addActionButton(PlayerButtonSetting.AD_FEEDBACK, mBinding.control.action.adFeedback);"
        };
        for (String mapping : mobileMappings) assertTrue("mobile VideoActivity is missing " + mapping, mobile.contains(mapping));

        String[] tmdbMappings = {
                "buttons.put(PlayerButtonSetting.QUALITY, binding.playerQuality);",
                "buttons.put(PlayerButtonSetting.PARSE, binding.playerParse);",
                "buttons.put(PlayerButtonSetting.AD_FEEDBACK, binding.playerAdFeedback);",
                "buttons.put(PlayerButtonSetting.DISPLAY, binding.playerDisplay);",
                "buttons.put(PlayerButtonSetting.QUALITY, detailActionView(R.id.actionQuality, View.class));",
                "buttons.put(PlayerButtonSetting.AD_FEEDBACK, detailActionView(R.id.adFeedback, View.class));"
        };
        for (String mapping : tmdbMappings) assertTrue("TmdbDetailActivity is missing " + mapping, tmdb.contains(mapping));

        assertTrue("mobile parser controls must obey the shared parse visibility setting",
                mobile.contains("PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE)")
                        && !mobile.contains("mBinding.control.parse.setVisibility(isFullscreen() && isUseParse() ? View.VISIBLE : View.GONE);"));
        assertTrue("TmdbDetailActivity configurable inline controls must obey shared visibility settings",
                tmdb.contains("PlayerButtonSetting.isVisible(PlayerButtonSetting.CAST)")
                        && tmdb.contains("PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE)"));
        assertTrue("leanback parser controls must obey the shared parse visibility setting",
                leanback.contains("PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE)"));
    }

    @Test
    public void mediaSessionStopStopsPlaybackWithoutExitingThePlaybackScreen() throws Exception {
        String source = readMainJava("com", "fongmi", "android", "tv", "service", "PlaybackService.java");
        int wrap = source.indexOf("private ForwardingPlayer wrap(Player base)");
        int stop = source.indexOf("public void stop()", wrap);
        int nextOverride = source.indexOf("@NonNull", stop);

        assertTrue("PlaybackService must keep the MediaSession stop override available for regression checking",
                wrap >= 0 && stop > wrap && nextOverride > stop);
        String stopOverride = source.substring(stop, nextOverride);
        assertTrue("MediaSession STOP must stop and clear playback without invoking the navigation callback",
                stopOverride.contains("stopAndClear();"));
        assertFalse("MediaSession STOP must not be treated as an explicit request to exit the playback Activity",
                stopOverride.contains("dispatchStop();"));
    }

    @Test
    public void mobileRotateButtonRequestsOrientationFromTheToggledState() throws Exception {
        String source = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        int rotate = source.indexOf("private void onRotate()");
        int rotateEnd = source.indexOf("\n    private ", rotate + 1);
        int toggle = source.indexOf("setRotate(!isRotate());", rotate);
        int request = source.indexOf("PlaybackOrientation.getRotateOrientation(isRotate())", rotate);

        assertTrue("mobile rotate button must choose the requested orientation after toggling its state",
                rotate >= 0
                        && rotateEnd > rotate
                        && toggle > rotate
                        && request > toggle
                        && request < rotateEnd);
        assertFalse("mobile rotate button must not re-request the current portrait layout orientation",
                source.substring(rotate, rotateEnd).contains("PlaybackOrientation.getRotateOrientation(isPort())"));
    }

    @Test
    public void mobileManualRotateSurvivesEpisodeSwitchInsteadOfBeingAutoCorrected() throws Exception {
        String source = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        int rotate = source.indexOf("private void onRotate()");
        int rotateEnd = source.indexOf("\n    private ", rotate + 1);
        int check = source.indexOf("private void checkOrientation()");
        int checkEnd = source.indexOf("\n    private ", check + 1);
        int enter = source.indexOf("private void enterFullscreen()");
        int enterEnd = source.indexOf("\n    private ", enter + 1);
        int exit = source.indexOf("private void exitFullscreen()");
        int exitEnd = source.indexOf("\n    private ", exit + 1);

        assertTrue("the rotate button must mark the user's explicit choice before requesting it",
                rotate >= 0 && rotateEnd > rotate
                        && source.indexOf("manualRotate = true;", rotate) > rotate
                        && source.indexOf("manualRotate = true;", rotate) < source.indexOf("PlaybackOrientation.getRotateOrientation(isRotate())", rotate)
                        && source.indexOf("PlaybackOrientation.getRotateOrientation(isRotate())", rotate) < rotateEnd);
        assertTrue("video-size auto correction must stand down while the user's rotation is in force",
                check >= 0 && checkEnd > check
                        && source.indexOf("if (manualRotate) return;", check) > check
                        && source.indexOf("if (manualRotate) return;", check) < source.indexOf("setRotate(true);", check)
                        && source.indexOf("setRotate(true);", check) < checkEnd);
        assertTrue("entering fullscreen must rebuild the automatic baseline from the current video shape",
                enter >= 0 && enterEnd > enter
                        && source.indexOf("setRotate(current.isPortrait());", enter) > enter
                        && source.indexOf("manualRotate = false;", enter) > source.indexOf("setRotate(current.isPortrait());", enter)
                        && source.indexOf("manualRotate = false;", enter) < enterEnd);
        assertTrue("leaving fullscreen must end the manual override",
                exit >= 0 && exitEnd > exit
                        && source.indexOf("manualRotate = false;", exit) > exit
                        && source.indexOf("manualRotate = false;", exit) < exitEnd);
    }

    @Test
    public void mobileFullscreenExitRebindsEpisodesAfterOrientationSettles() throws Exception {
        String source = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        int restore = source.indexOf("private void restoreEmbeddedVideoLayoutAfterFullscreen()");
        int refresh = source.indexOf("private void refreshEpisodeLayoutAfterFullscreen()");
        int configuration = source.indexOf("public void onConfigurationChanged(@NonNull Configuration newConfig)");

        assertTrue("fullscreen exit must schedule an episode rebind after the embedded layout is restored",
                restore >= 0
                        && source.indexOf("mBinding.episode.post(this::refreshEpisodeLayoutAfterFullscreen);", restore) > restore
                        && source.indexOf("mBinding.episode.postDelayed(this::refreshEpisodeLayoutAfterFullscreen, 180);", restore) > restore);
        assertTrue("episode refresh must rebuild orientation-dependent spans and rebind stale first-screen holders",
                refresh > restore
                        && source.indexOf("updateEpisodeLayout(mEpisodeAdapter.getItems());", refresh) > refresh
                        && source.indexOf("mEpisodeAdapter.notifyItemRangeChanged(0, mEpisodeAdapter.getItemCount());", refresh) > refresh
                        && source.indexOf("mBinding.episode.requestLayout();", refresh) > refresh);
        assertTrue("configuration completion must run the same refresh in case rotation settles after the delayed callback",
                configuration > refresh
                        && source.indexOf("if (!isFullscreen()) refreshEpisodeLayoutAfterFullscreen();", configuration) > configuration);
    }

    @Test
    public void playbackNavigationCallbackCleanupCannotClearNewOwnerOrLeakStaleOwner() throws Exception {
        String service = readMainJava("com", "fongmi", "android", "tv", "service", "PlaybackService.java");
        String activity = readMainJava("com", "fongmi", "android", "tv", "ui", "activity", "PlaybackActivity.java");

        int clear = service.indexOf("public void clearNavigationCallback(NavigationCallback expected)");
        int clearEnd = service.indexOf("\n    private ", clear + 1);
        int guard = service.indexOf("if (navigationCallback != expected) return;", clear);
        int reset = service.indexOf("setNavigationCallback(null, null);", clear);
        assertTrue("callback cleanup must reject stale owners before clearing the active callback",
                clear >= 0 && clearEnd > clear && guard > clear && guard < reset && reset < clearEnd);

        int dispatch = service.indexOf("private void dispatch(Consumer<NavigationCallback> action)");
        int dispatchEnd = service.indexOf("\n    private ", dispatch + 1);
        String dispatchBlock = service.substring(dispatch, dispatchEnd);
        assertTrue("queued navigation actions must recheck callback ownership before invoking an old owner",
                dispatchBlock.contains("if (navigationCallback == callback) action.accept(callback);"));

        int release = activity.indexOf("private void releaseService(boolean owner)");
        int releaseEnd = activity.indexOf("\n    private ", release + 1);
        String releaseBlock = activity.substring(release, releaseEnd);
        assertTrue("activity teardown must always attempt identity-safe callback cleanup",
                releaseBlock.contains("mService.clearNavigationCallback(getNavigationCallback());"));
        assertFalse("callback cleanup must not depend on a playback-key ownership check",
                releaseBlock.contains("if (owner) mService.clearNavigationCallback(getNavigationCallback());"));
    }

    @Test
    public void mobileExoStartupPassesResumePositionAndSkipsTheSecondRestoreSeek() throws Exception {
        String mobile = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String playback = readMainJava("com", "fongmi", "android", "tv", "ui", "activity", "PlaybackActivity.java");
        int setPlayer = mobile.indexOf("private void setPlayer(Result result)");
        int setPlayerEnd = mobile.indexOf("\n    private ", setPlayer + 1);
        int setPosition = mobile.indexOf("private void setPosition()");
        int setPositionEnd = mobile.indexOf("\n    private ", setPosition + 1);
        int onPrepare = mobile.indexOf("protected void onPrepare()");
        int startPlayerOverload = playback.indexOf("protected void startPlayer(String key, Result result, boolean useParse, long timeout,");

        assertTrue("mobile startup must calculate the history position before dispatching the first player start",
                setPlayer >= 0 && setPlayerEnd > setPlayer
                        && mobile.indexOf("mInitialPlaybackPosition = resolveInitialPlaybackPosition();", setPlayer) > setPlayer
                        && mobile.indexOf("startPlayer(getHistoryKey(), result, isUseParse(), getSite().getTimeout(), buildMetadata(), mInitialPlaybackPosition);", setPlayer) > setPlayer);
        assertTrue("onPrepare must keep the existing position setup hook",
                onPrepare >= 0 && mobile.indexOf("setPosition();", onPrepare) > onPrepare);
        assertTrue("mobile position restoration must consume the initial position instead of seeking to it again",
                setPosition >= 0 && setPositionEnd > setPosition
                        && mobile.indexOf("long position = resolveInitialPlaybackPosition();", setPosition) > setPosition
                        && mobile.indexOf("if (mInitialPlaybackPosition == position)", setPosition) > setPosition
                        && mobile.indexOf("mInitialPlaybackPosition = C.TIME_UNSET;", setPosition) > setPosition
                        && mobile.indexOf("player().seekTo(position);", setPosition) > mobile.indexOf("mInitialPlaybackPosition = C.TIME_UNSET;", setPosition)
                        && mobile.indexOf("player().seekTo(position);", setPosition) < setPositionEnd);
        assertTrue("the base activity must expose the position-aware start overload used by mobile",
                startPlayerOverload >= 0 && playback.indexOf("player().start(PlaySpec.from(result, key, metadata), timeout, shouldAutoPlay(), startPositionMs);", startPlayerOverload) > startPlayerOverload);
    }

    @Test
    public void livePlaybackAlwaysAutoplaysWhileVodUsesTheConfiguredPolicy() throws Exception {
        String playback = readMainJava("com", "fongmi", "android", "tv", "ui", "activity", "PlaybackActivity.java");
        String mobileLive = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "LiveActivity.java");
        String leanbackLive = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "activity", "LiveActivity.java");

        assertTrue("VOD playback must keep the user-configured autoplay policy",
                playback.contains("protected boolean shouldAutoPlay() {\n        return PlayerSetting.isAutoPlay();\n    }")
                        && playback.contains("player().parse(key, result, useParse, metadata, shouldAutoPlay(), startPositionMs);")
                        && playback.contains("player().start(PlaySpec.from(result, key, metadata), timeout, shouldAutoPlay(), startPositionMs);"));
        assertAlwaysAutoplay(mobileLive, "mobile live playback");
        assertAlwaysAutoplay(leanbackLive, "leanback live playback");
    }

    @Test
    public void episodeSwitchOverwritesPreviousHistoryPositionBeforeStartingTheNewEpisode() throws Exception {
        String mobile = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String leanback = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");

        assertEpisodeSwitchRestoresOnlyTargetEpisodePosition(mobile, "mobile");
        assertEpisodeSwitchRestoresOnlyTargetEpisodePosition(leanback, "leanback");
    }

    private static void assertEpisodeSwitchRestoresOnlyTargetEpisodePosition(String source, String owner) {
        int method = source.indexOf("private void updateHistory(Episode item)");
        int methodEnd = source.indexOf("\n    private ", method + 1);
        int savePrevious = source.indexOf("updatePlaybackHistoryPosition();", method);
        int readTarget = source.indexOf("EpisodePositionCache.EpisodePosition cached", savePrevious);
        int restoreTarget = source.indexOf("mHistory.setPosition(cached.position);", readTarget);
        int clearMissingTarget = source.indexOf("mHistory.setPosition(C.TIME_UNSET);", restoreTarget);
        int bindTarget = source.indexOf("mHistory.setEpisodeUrl(item.getUrl());", clearMissingTarget);

        assertTrue(owner + " episode switch must replace the previous episode position with the target cache or TIME_UNSET before binding the target episode",
                method >= 0 && methodEnd > method
                        && savePrevious > method && savePrevious < readTarget
                        && readTarget < restoreTarget
                        && restoreTarget < clearMissingTarget
                        && clearMissingTarget < bindTarget
                        && bindTarget < methodEnd);
    }

    private static void assertAlwaysAutoplay(String source, String owner) {
        assertTrue(owner + " must override the VOD autoplay preference",
                source.contains("@Override\n    protected boolean shouldAutoPlay() {\n        return true;\n    }"));
    }

    private static void assertFocusRefreshAfter(String source, String methodSignature, String visibilityMutation) {
        int method = source.indexOf(methodSignature);
        int methodEnd = source.indexOf("\n    private ", method + 1);
        int mutation = source.indexOf(visibilityMutation, method);
        int refresh = source.indexOf("applyActionButtonVisibility();", mutation);
        assertTrue(methodSignature + " must rebuild focus after changing a runtime action's visibility",
                method >= 0 && methodEnd > method
                        && mutation > method && mutation < methodEnd
                        && refresh > mutation && refresh < methodEnd);
    }

    @Test
    public void playerButtonHiddenSwitchOwnsEveryCatalogManagedView() throws Exception {
        String setting = readMainJava("com", "fongmi", "android", "tv", "setting", "PlayerButtonSetting.java");
        String mobile = readMobileJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String leanback = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "activity", "VideoActivity.java");
        String tmdb = readMainJava("com", "fongmi", "android", "tv", "ui", "activity", "TmdbDetailActivity.java");
        String mobileSheet = readMobileJava("com", "fongmi", "android", "tv", "ui", "dialog", "ControlDialog.java");
        String leanbackSheet = readLeanbackJava("com", "fongmi", "android", "tv", "ui", "dialog", "ControlDialog.java");

        assertTrue("PlayerButtonSetting must expose the single visibility judge",
                setting.contains("public static void apply(View view, String id, boolean available) {"));
        assertTrue("the judge must AND the feature state with the user's hidden preference",
                setting.contains("view.setVisibility(available && isVisible(id) ? View.VISIBLE : View.GONE);"));

        assertUsesSharedSwitch("mobile", mobile, new String[]{
                "PlayerButtonSetting.apply(mBinding.control.action.episodes, PlayerButtonSetting.EPISODES, size >= 2);",
                "PlayerButtonSetting.apply(mBinding.control.action.next, PlayerButtonSetting.NEXT, size >= 2);",
                "PlayerButtonSetting.apply(mBinding.control.action.prev, PlayerButtonSetting.PREV, size >= 2);",
                "PlayerButtonSetting.apply(mBinding.control.action.actionQuality, PlayerButtonSetting.QUALITY, visible);",
                "PlayerButtonSetting.apply(mBinding.control.action.text, PlayerButtonSetting.TEXT,",
                "PlayerButtonSetting.apply(mBinding.control.action.audio, PlayerButtonSetting.AUDIO,",
                "PlayerButtonSetting.apply(mBinding.control.action.video, PlayerButtonSetting.VIDEO,",
                "PlayerButtonSetting.apply(mBinding.control.action.title, PlayerButtonSetting.TITLE,"
        }, new String[]{
                "mBinding.control.action.title.setVisibility(",
                "mBinding.control.action.actionQuality.setVisibility("
        });

        assertUsesSharedSwitch("leanback", leanback, new String[]{
                "PlayerButtonSetting.apply(mBinding.control.action.episodes, PlayerButtonSetting.EPISODES, items.size() >= 2);",
                "PlayerButtonSetting.apply(mBinding.control.action.actionQuality, PlayerButtonSetting.QUALITY, visible);",
                "PlayerButtonSetting.apply(mBinding.control.action.text, PlayerButtonSetting.TEXT,",
                "PlayerButtonSetting.apply(mBinding.control.action.audio, PlayerButtonSetting.AUDIO,",
                "PlayerButtonSetting.apply(mBinding.control.action.video, PlayerButtonSetting.VIDEO,",
                "PlayerButtonSetting.apply(mBinding.control.action.title, PlayerButtonSetting.TITLE,",
                "PlayerButtonSetting.apply(mBinding.control.action.cast, PlayerButtonSetting.CAST,",
                "PlayerButtonSetting.apply(mBinding.control.action.panDiagnostic, PlayerButtonSetting.PAN_DIAGNOSTIC,",
                "PlayerButtonSetting.apply(mBinding.control.action.immersiveAudio, PlayerButtonSetting.IMMERSIVE_AUDIO,",
                "PlayerButtonSetting.apply(mBinding.control.action.fullscreen, PlayerButtonSetting.FULLSCREEN,"
        }, new String[]{
                "mBinding.control.action.title.setVisibility(",
                "mBinding.control.action.cast.setVisibility(",
                "mBinding.control.action.panDiagnostic.setVisibility(",
                "mBinding.control.action.immersiveAudio.setVisibility(",
                "mBinding.control.action.fullscreen.setVisibility("
        });

        assertUsesSharedSwitch("fusion inline", tmdb, new String[]{
                "PlayerButtonSetting.apply(binding.playerParse, PlayerButtonSetting.PARSE,",
                "PlayerButtonSetting.apply(binding.playerAdFeedback, PlayerButtonSetting.AD_FEEDBACK, inlineAdFeedback);",
                "PlayerButtonSetting.apply(binding.playerQuality, PlayerButtonSetting.QUALITY, inlineQuality);",
                // 融合模式悬浮图标按钮（上/下集、投屏、弹幕）按既有契约不随「播放器按钮」变，TmdbDetailActivityLayoutTest 已单独钉住。
                "detailControlView(R.id.prev, View.class).setVisibility(!locked && hasPlayer && episodeCount >= 2 ? View.VISIBLE : View.GONE);",
                "detailControlView(R.id.cast, View.class).setVisibility(!locked && hasInlineCast() ? View.VISIBLE : View.GONE);"
        }, new String[]{});

        assertTrue("mobile control sheet parser row must obey the hidden switch",
                mobileSheet.contains("PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE)"));
        assertTrue("mobile control sheet immersive-audio row must obey the hidden switch",
                mobileSheet.contains("PlayerButtonSetting.isVisible(PlayerButtonSetting.IMMERSIVE_AUDIO)"));
        assertTrue("mobile control sheet timer row must obey the hidden switch",
                mobileSheet.contains("binding.timer.setVisibility(PlayerButtonSetting.isVisible(PlayerButtonSetting.TIMER)"));
        assertTrue("leanback control sheet parser row must obey the hidden switch",
                leanbackSheet.contains("PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE)"));
        assertFalse("leanback control sheet must gate immersive audio by the hidden switch, not by its own feature state alone",
                leanbackSheet.contains("boolean visible = activity instanceof Listener listener && listener.isControlAudioContent();\n        binding.immersiveAudio.setVisibility("));
        assertTrue("the sheet fullscreen row may only be removed by the user's own choice",
                leanbackSheet.contains("PlayerButtonSetting.apply(binding.fullscreen, PlayerButtonSetting.FULLSCREEN, true);"));
        assertFalse("the sheet must not copy the control bar's fullscreen display rule into its own row",
                leanbackSheet.contains("binding.fullscreen.setVisibility(parent.control.action.fullscreen.getVisibility());"));
    }

    private static void assertUsesSharedSwitch(String label, String source, String[] required, String[] forbidden) {
        for (String snippet : required) {
            assertTrue(label + " must route catalog-managed visibility through the shared judge: " + snippet,
                    source.contains(snippet));
        }
        for (String snippet : forbidden) {
            assertFalse(label + " must not write visibility directly, bypassing the hidden switch: " + snippet,
                    source.contains(snippet));
        }
    }

    private static String readLeanbackJava(String... parts) throws Exception {
        return read(Path.of("src", "leanback", "java"), Path.of("app", "src", "leanback", "java"), parts);
    }

    private static String readMainJava(String... parts) throws Exception {
        return read(Path.of("src", "main", "java"), Path.of("app", "src", "main", "java"), parts);
    }

    private static String readMobileJava(String... parts) throws Exception {
        return read(Path.of("src", "mobile", "java"), Path.of("app", "src", "mobile", "java"), parts);
    }

    /**
     * 读取源文件并把行尾统一成 LF。
     *
     * <p>仓库开了 {@code core.autocrlf}，Windows 工作区里这些文件是 CRLF，而 Java 字符串字面量里的
     * {@code "\n"} 是单个 LF。不归一化的话，任何跨行的 {@code contains()} 断言都永远为假——
     * 要么让整个用例恒失败，要么（当它被 {@code &&} 串在别的真断言后面时）让本该生效的回归锁恒假。
     * 同包的 {@code SiteDialogLayoutTest} / {@code TmdbDetailActivityLayoutTest} 用的是同一套写法。
     */
    private static String read(Path moduleRoot, Path workspaceRoot, String... parts) throws Exception {
        Path path = moduleRoot;
        for (String part : parts) path = path.resolve(part);
        if (!Files.exists(path)) {
            path = workspaceRoot;
            for (String part : parts) path = path.resolve(part);
        }
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
