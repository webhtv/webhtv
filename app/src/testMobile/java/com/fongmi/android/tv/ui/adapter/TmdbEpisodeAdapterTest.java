package com.fongmi.android.tv.ui.adapter;

import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.TmdbEpisode;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeGridPolicy;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeMatcher;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class TmdbEpisodeAdapterTest {

    @Test
    public void unmatchedEpisodeKeepsOriginalFilenameDespiteCompressedDisplayName() {
        String sourceName = "第1期下 旅行综艺.1080p.mkv";
        Episode episode = Episode.create(sourceName, "https://example.test/1");
        episode.setDisplayName("1");

        assertEquals(1, episode.getNumber());
        assertEquals(sourceName, TmdbEpisodeAdapter.getCleanTitle(episode, 1, ""));
        assertEquals(sourceName, TmdbEpisodeAdapter.formatTitle("1", sourceName, ""));
        assertEquals(sourceName, TmdbEpisodeAdapter.getCleanTitle(episode, 1, null));
    }

    @Test
    public void mappedEpisodeUsesActualBoundTitleAndStillInsteadOfSourceNumber() {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode upper = tmdbEpisode(1, "第1期上：启程", 1);
        TmdbEpisode lower = tmdbEpisode(2, "第1期下：启程", 1);
        episode.setMappedTmdbEpisode(lower);

        TmdbEpisode resolved = TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(1, upper, 2, lower), 1);

        assertSame(lower, resolved);
        assertEquals("第1期下：启程", TmdbEpisodeAdapter.getCleanTitle(episode, resolved.getNumber(), resolved.getTitle()));
        assertEquals("https://image.test/s1e2.jpg", resolved.getStillUrl());
        assertEquals(1, episode.getNumber());
        assertEquals("第1期下", episode.getName());
        assertEquals("https://example.test/1", episode.getUrl());
    }

    @Test
    public void varietyDetailTitleUsesIssueLabelWithoutSyntheticEpisodePrefix() {
        TmdbEpisode episode = tmdbEpisode(2, "第1期下：神秘的热带雨林", 4);
        assertEquals("第1期下：神秘的热带雨林", episode.getDisplayTitle());
        assertEquals(2, episode.getNumber());
        assertEquals(4, episode.getSeasonNumber());
        assertEquals("20261011：旅行日记", tmdbEpisode(8, "20261011：旅行日记", 4).getDisplayTitle());
    }

    @Test
    public void detailTitleDoesNotInventEpisodeZeroOrMinusOne() {
        assertEquals("特别节目", tmdbEpisode(0, "特别节目", 4).getDisplayTitle());
        assertEquals("特别节目", tmdbEpisode(-1, "特别节目", 4).getDisplayTitle());
        assertEquals("", tmdbEpisode(0, "", 4).getDisplayTitle());
        assertEquals("第3集 - 相遇", tmdbEpisode(3, "相遇", 1).getDisplayTitle());
    }

    @Test
    public void manualOverrideTakesPriorityOverCurrentAutomaticBinding() {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode automatic = tmdbEpisode(2, "第1期下：启程", 1);
        TmdbEpisode manual = tmdbEpisode(8, "自选标题", 2);
        episode.setMappedTmdbEpisode(automatic);
        episode.setManualTmdbEpisode(manual, false);
        episode.setManualTmdbDisplayName("手动展示标题");

        assertSame(manual, TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(2, automatic), 1));
        assertEquals("手动展示标题", TmdbEpisodeAdapter.getCleanTitle(episode, 8, manual.getTitle()));
    }

    @Test
    public void staleSeasonBindingIsNotReusedEvenWhenEpisodeNumbersMatch() {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode oldTarget = tmdbEpisode(2, "第1期下：旧季", 1);
        TmdbEpisode newTarget = tmdbEpisode(2, "第1期下：新季", 2);
        episode.setMappedTmdbEpisode(oldTarget);

        assertNull(TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(2, newTarget), 1));
        assertNull(TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(), 1));
    }

    @Test
    public void equivalentCurrentSeasonCandidateKeepsValidBoundObject() {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode bound = tmdbEpisode(2, "第1期下：启程", 1);
        episode.setMappedTmdbEpisode(bound);

        assertSame(bound, TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(2, tmdbEpisode(2, "第1期下：启程", 1)), 1));
    }

    @Test
    public void replacedCandidateWithDifferentMetadataDoesNotReuseOldBinding() {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        episode.setMappedTmdbEpisode(tmdbEpisode(2, "第1期下：旧标题", 1));

        assertNull(TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(2, tmdbEpisode(2, "第1期下：新标题", 1)), 1));
    }

    @Test
    public void rejectedBindingDoesNotBypassMatcher() {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode wrongPart = tmdbEpisode(2, "第1期上：启程", 1);
        episode.setMappedTmdbEpisode(wrongPart);

        assertNull(TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(2, wrongPart), 1));
    }

    @Test
    public void ambiguousSemanticCandidatesCannotReturnThroughNumberFallback() throws Exception {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode sameNumber = tmdbEpisode(1, "第1期下：启程", 1);
        TmdbEpisode otherLower = tmdbEpisode(2, "第1期下：旅途", 1);
        Map<Integer, TmdbEpisode> candidates = Map.of(1, sameNumber, 2, otherLower);

        assertTrue(TmdbEpisodeMatcher.usesSemanticMatching(episode));
        assertNull(TmdbEpisodeMatcher.resolveAutomatic(episode, candidates.values(), 1, 1));
        assertNull(episode.getTmdbEpisode());
        assertTrue(TmdbEpisodeMatcher.shouldApply(episode, sameNumber, 1));
        assertNull(TmdbEpisodeAdapter.resolveTmdbEpisode(episode, candidates, 1));

        TmdbEpisodeAdapter adapter = new TmdbEpisodeAdapter(null);
        adapter.setItems(List.of(episode), candidates, Map.of(episode, 1), null);
        assertFalse(pageHasTmdbData(adapter));
        assertEquals(episode.getName(), TmdbEpisodeAdapter.getCleanTitle(episode, 1, ""));
    }

    @Test
    public void ordinaryEpisodeStillUsesValidatedNumberFallback() {
        Episode episode = Episode.create("第3集", "https://example.test/3");
        TmdbEpisode target = tmdbEpisode(3, "相遇", 1);

        assertSame(target, TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(3, target), 3));
        assertEquals("3. 相遇", TmdbEpisodeAdapter.getCleanTitle(episode, 3, target.getTitle()));
    }

    @Test
    public void currentSameNumberTargetReplacesStaleBinding() {
        Episode episode = Episode.create("第3集", "https://example.test/3");
        episode.setTmdbEpisode(tmdbEpisode(3, "旧季", 1));
        TmdbEpisode current = tmdbEpisode(3, "新季", 2);

        assertSame(current, TmdbEpisodeAdapter.resolveTmdbEpisode(episode, Map.of(3, current), 3));
    }

    @Test
    public void mappedPageDataIsClearedWhenCandidatesChangeSeason() throws Exception {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode lower = tmdbEpisode(2, "第1期下：启程", 1);
        episode.setMappedTmdbEpisode(lower);
        TmdbEpisodeAdapter adapter = new TmdbEpisodeAdapter(null);
        adapter.setItems(List.of(episode), Map.of(2, lower), Map.of(episode, 1), null);
        assertTrue(pageHasTmdbData(adapter));

        adapter.setItems(List.of(episode), Map.of(2, tmdbEpisode(2, "第1期下：新季", 2)), Map.of(episode, 1), null);
        assertFalse(pageHasTmdbData(adapter));
    }

    @Test
    public void changedAutomaticBindingRefreshesOtherwiseUnchangedPage() throws Exception {
        Episode episode = Episode.create("第1期下", "https://example.test/1");
        TmdbEpisode lower = tmdbEpisode(2, "第1期下：启程", 1);
        TmdbEpisodeAdapter adapter = new TmdbEpisodeAdapter(null);
        List<Episode> episodes = List.of(episode);
        Map<Integer, TmdbEpisode> candidates = Map.of(2, lower);
        Map<Episode, Integer> numbers = Map.of(episode, 1);
        adapter.setItems(episodes, candidates, numbers, null);
        assertFalse(pageHasTmdbData(adapter));

        episode.setMappedTmdbEpisode(lower);
        assertTrue(adapter.setItems(episodes, candidates, numbers, null));
        assertTrue(pageHasTmdbData(adapter));
        assertFalse(adapter.setItems(episodes, candidates, numbers, null));
        episode.setTmdbEpisode(null);
        assertTrue(adapter.setItems(episodes, candidates, numbers, null));
        assertFalse(pageHasTmdbData(adapter));
    }

    @Test
    public void filenameFallbackWithFileSizeDoesNotNeedASecondBadge() {
        String sourceName = "[5.37G] 第1期下 旅行综艺.mkv";
        Episode episode = Episode.create(sourceName, "https://example.test/1");
        episode.setDisplayName("1");
        String cleanTitle = TmdbEpisodeAdapter.getCleanTitle(episode, 1, "");

        assertEquals(sourceName, cleanTitle);
        assertEquals("", TmdbEpisodeAdapter.nativeEnhancedFileSizeBadge("[5.37G]", cleanTitle));
        assertEquals(sourceName, TmdbEpisodeAdapter.nativeEnhancedIndexTitle(sourceName, cleanTitle, "[5.37G]", true, TmdbEpisodeAdapter.Mode.GRID));
    }

    private static TmdbEpisode tmdbEpisode(int number, String title, int season) {
        return new TmdbEpisode(number, title, "2026-12-01", "简介", "https://image.test/s" + season + "e" + number + ".jpg", 8, 90, 123, season);
    }

    private static boolean pageHasTmdbData(TmdbEpisodeAdapter adapter) throws Exception {
        Field field = TmdbEpisodeAdapter.class.getDeclaredField("pageHasTmdbEpisodeData");
        field.setAccessible(true);
        return field.getBoolean(adapter);
    }

    @Test
    public void nativeEnhancedNonCardGridUsesStandardEpisodeHeight() {
        assertEquals(TmdbEpisodeGridPolicy.GRID_CARD_HEIGHT_DP,
                TmdbEpisodeAdapter.nativeEnhancedGridCardHeightDp(false, false));
        assertEquals(TmdbEpisodeGridPolicy.GRID_CARD_HEIGHT_DP,
                TmdbEpisodeAdapter.nativeEnhancedGridCardHeightDp(true, false));
        assertEquals(TmdbEpisodeGridPolicy.NATIVE_MOBILE_GRID_CARD_HEIGHT_DP,
                TmdbEpisodeAdapter.nativeEnhancedGridCardHeightDp(true, true));
        assertEquals(TmdbEpisodeGridPolicy.NATIVE_GRID_CARD_HEIGHT_DP,
                TmdbEpisodeAdapter.nativeEnhancedGridCardHeightDp(false, true));
    }

    @Test
    public void nativeEnhancedGridUsesOneHeightForEveryItemOnThePage() throws Exception {
        String source = tmdbEpisodeAdapterSource();

        assertTrue("native-enhanced grid sizing must use one page-wide TMDB data decision",
                source.contains("private boolean pageHasTmdbEpisodeData;")
                        && source.contains("pageHasTmdbEpisodeData = hasPageTmdbEpisodeData();")
                        && source.contains("applyCardSize(holder, position, compact, pageHasTmdbEpisodeData);")
                        && source.contains("private boolean hasPageTmdbEpisodeData()")
                        && !source.contains("applyCardSize(holder, compact, tmdbEpisode != null);"));
    }

    @Test
    public void nativeEnhancedPhoneGridUsesReadableCleanTitle() {
        assertEquals("2. 觉醒", TmdbEpisodeAdapter.nativeEnhancedIndexTitle("完美世界_02 2. 觉醒", "2. 觉醒", true, TmdbEpisodeAdapter.Mode.GRID));
        assertEquals(14f, TmdbEpisodeAdapter.nativeEnhancedIndexTextSize(true, TmdbEpisodeAdapter.Mode.GRID), 0f);
    }

    @Test
    public void nativeEnhancedFileSizeUsesBadgeWithoutDuplicatingTitle() {
        assertEquals("2. 觉醒", TmdbEpisodeAdapter.nativeEnhancedIndexTitle("[5.37G] 2. 觉醒", "2. 觉醒", "[5.37G]", false, TmdbEpisodeAdapter.Mode.LIST));
        assertEquals("[5.37G]", TmdbEpisodeAdapter.nativeEnhancedFileSizeBadge("[5.37G]", "2. 觉醒"));
        assertEquals("", TmdbEpisodeAdapter.nativeEnhancedFileSizeBadge("[5.37G]", "[5.37G] 2. 觉醒"));
    }

    @Test
    public void nativeEnhancedLargePagesKeepSharedFallbackArtwork() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int method = source.indexOf("private boolean shouldSuppressSharedFallbackVisuals()");

        assertTrue("native-enhanced TMDB episode cards must keep fallback artwork visible",
                method >= 0
                        && source.indexOf("return false;", method) > method
                        && source.contains("allowFallback && !suppressSharedFallback ? fallbackStillUrl : \"\""));
    }

    @Test
    public void nativeEnhancedEpisodeCardsBindFileSizeBadge() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int nativeBranch = source.indexOf("if (isNativeEnhanced())");
        int nextBranch = source.indexOf("} else if (mode == Mode.GRID)", nativeBranch);
        String nativeBody = nativeBranch >= 0 && nextBranch > nativeBranch ? source.substring(nativeBranch, nextBranch) : "";

        assertTrue("native-enhanced TMDB episode cards should bind the file-size badge instead of always hiding it",
                nativeBody.contains("boolean showMeta = !TextUtils.isEmpty(holder.binding.date.getText());")
                        && nativeBody.contains("bindFileSize(holder, nativeEnhancedFileSizeBadge(fileSize, cleanTitle), showMeta);")
                        && source.contains("extractFileSize(episode.getRawDisplayName())")
                        && source.contains("withSourceFileSize(episode.getRawDisplayName(), title")
                        && !nativeBody.contains("holder.binding.fileSize.setVisibility(View.GONE);"));
    }

    @Test
    public void nativeEnhancedListShowsDateRuntimeRatingAndFileSize() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int nativeBranch = source.indexOf("if (isNativeEnhanced())");
        int nextBranch = source.indexOf("} else if (mode == Mode.GRID)", nativeBranch);
        String nativeBody = nativeBranch >= 0 && nextBranch > nativeBranch ? source.substring(nativeBranch, nextBranch) : "";

        assertTrue("native-enhanced list cards should expose all available episode metadata",
                nativeBody.contains("boolean showMeta = !TextUtils.isEmpty(holder.binding.date.getText());")
                        && nativeBody.contains("holder.binding.date.setVisibility(showMeta ? View.VISIBLE : View.GONE);")
                        && nativeBody.contains("bindFileSize(holder, nativeEnhancedFileSizeBadge(fileSize, cleanTitle), showMeta);")
                        && nativeBody.contains("holder.binding.badge.setText(nativeEnhancedScore(tmdbEpisode));")
                        && nativeBody.contains("holder.binding.badge.setVisibility(TextUtils.isEmpty(holder.binding.badge.getText()) ? View.GONE : View.VISIBLE);")
                        && nativeBody.contains("holder.binding.overview.setVisibility(TextUtils.isEmpty(overview) ? View.GONE : View.VISIBLE);")
                        && !nativeBody.contains("boolean showMeta = !TextUtils.isEmpty(holder.binding.date.getText()) && mode == Mode.GRID;")
                        && !nativeBody.contains("mode == Mode.GRID && !TextUtils.isEmpty(overview)"));
    }

    @Test
    public void episodeCardStyleChangesRebindWithoutRepeatedLayoutRequests() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int setMode = source.indexOf("public void setMode(Mode mode)");
        int setGridSpan = source.indexOf("public void setGridSpanCount(int gridSpanCount)");
        int applyCardSize = source.indexOf("private void applyCardSize(ViewHolder holder, int position, boolean compact, boolean hasTmdbEpisodeData)");

        assertTrue("TMDB episode adapter must rebind visible cards when grid/list style changes",
                setMode >= 0
                        && source.indexOf("if (this.mode == value) return;", setMode) > setMode
                        && source.indexOf("if (!items.isEmpty()) notifyDataSetChanged();", setMode) > setMode
                        && setGridSpan > setMode
                        && source.indexOf("if (!items.isEmpty() && mode == Mode.GRID) notifyDataSetChanged();", setGridSpan) > setGridSpan);
        assertTrue("TMDB episode card binding must avoid setLayoutParams when size and margins are unchanged",
                applyCardSize >= 0
                        && source.indexOf("boolean layoutChanged", applyCardSize) > applyCardSize
                        && source.indexOf("if (layoutChanged) root.setLayoutParams(params);", applyCardSize) > applyCardSize
                        && source.indexOf("if (scrimParams.height != scrimHeight)", applyCardSize) > applyCardSize);
    }

    @Test
    public void gridEpisodeCardsMatchPlaybackGridOuterAndInnerEdges() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int method = source.indexOf("private void applyCardSize(ViewHolder holder, int position, boolean compact, boolean hasTmdbEpisodeData)");
        int methodEnd = source.indexOf("private boolean nativeEnhancedMobileGrid", method);
        String body = method >= 0 && methodEnd > method ? source.substring(method, methodEnd) : "";

        assertTrue("detail grid margins must match the playback grid's column distribution so both outer edges align and cards stay equal width",
                source.contains("applyCardSize(holder, position, compact, pageHasTmdbEpisodeData);")
                        && body.contains("int gridSpacing = dp(holder.itemView, standardGridItem ? 8 : isNativeEnhanced() ? 12 : 8);")
                        && body.contains("int gridColumn = position >= 0 ? position % gridSpanCount : 0;")
                        && body.contains("int marginStart = mode == Mode.GRID ? gridSpacing * gridColumn / gridSpanCount : 0;")
                        && body.contains("int marginEnd = mode == Mode.GRID")
                        && body.contains("? gridSpacing - gridSpacing * (gridColumn + 1) / gridSpanCount")
                        && body.contains("marginParams.setMarginStart(marginStart);")
                        && body.contains("marginParams.getMarginStart() != marginStart"));
        assertTrue("grid column margins must come from the bind position instead of holder state read mid-bind",
                method >= 0 && !body.contains("getBindingAdapterPosition()"));
    }

    @Test
    public void unchangedEpisodeViewportDoesNotNotifyWholePageAgain() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int method = source.indexOf("public void setItems(List<Episode> episodes, Map<Integer, TmdbEpisode> tmdbEpisodes, Map<Episode, Integer> numbers, Episode selected)");
        int clear = source.indexOf("items.clear();", method);
        int notify = source.indexOf("notifyDataSetChanged();", clear);

        assertTrue("TMDB episode adapter must skip full rebinds when the page data is unchanged",
                source.indexOf("if (!forceRefresh && !displaySettingsChanged && sameItems(episodes, tmdbEpisodes, numbers))", method) > method
                        && source.indexOf("setSelected(selected);", method) > method
                        && source.indexOf("private boolean sameItems(", notify) > notify);
    }

    @Test
    public void episodeDisplaySettingChangesRebindUnchangedViewport() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int method = source.indexOf("public boolean setItems(List<Episode> episodes, Map<Integer, TmdbEpisode> tmdbEpisodes, Map<Episode, Integer> numbers, Episode selected, boolean forceRefresh)");
        int update = source.indexOf("boolean displaySettingsChanged = updateDisplaySettings();", method);
        int skip = source.indexOf("sameItems(episodes, tmdbEpisodes, numbers)", method);
        int displayMethod = source.indexOf("private boolean updateDisplaySettings()");
        int displayMethodEnd = source.indexOf("private boolean sameEpisodes", displayMethod);
        String displayBody = displayMethod >= 0 && displayMethodEnd > displayMethod ? source.substring(displayMethod, displayMethodEnd) : "";

        assertTrue("TMDB episode adapter must not skip rebinds when filename/file-size display settings changed",
                method >= 0
                        && update > method
                        && update < skip
                        && source.indexOf("if (!forceRefresh && !displaySettingsChanged && sameItems(episodes, tmdbEpisodes, numbers))", method) > method
                        && displayBody.contains("Setting.getTmdbEpisodeShowScrapedName()")
                        && displayBody.contains("Setting.isTmdbEpisodeFileSize()")
                        && displayBody.contains("showScrapedName = currentShowScrapedName;")
                        && displayBody.contains("showFileSize = currentShowFileSize;"));
    }

    @Test
    public void episodeDisplaySettingRefreshRebindsVisibleItems() throws Exception {
        String source = tmdbEpisodeAdapterSource();
        int method = source.indexOf("public void refreshDisplaySettings(RecyclerView recyclerView)");
        int methodEnd = source.indexOf("public int getPosition", method);
        String body = method >= 0 && methodEnd > method ? source.substring(method, methodEnd) : "";

        assertTrue("TMDB episode adapter must expose an immediate display refresh for visible holders after dialogs",
                body.contains("updateDisplaySettings();")
                        && body.contains("recyclerView.getChildViewHolder(recyclerView.getChildAt(index))")
                        && body.contains("onBindViewHolder((ViewHolder) holder, position);"));
    }

    @Test
    public void episodeFileNameToggleAfterEpisodeDialogPostsVisibleItemRefresh() throws Exception {
        Path activityPath = findMainJavaPath().resolve(Path.of("com", "fongmi", "android", "tv", "ui", "activity", "TmdbDetailActivity.java"));
        String source = new String(Files.readAllBytes(activityPath), StandardCharsets.UTF_8);
        int method = source.indexOf("private void toggleEpisodeFileName()");
        int methodEnd = source.indexOf("private void updateEpisodeViewModeButton", method);
        String body = method >= 0 && methodEnd > method ? source.substring(method, methodEnd) : "";
        int persistSetting = body.indexOf("Setting.putTmdbEpisodeShowScrapedName(showScraped);");
        int updateButton = body.indexOf("updateEpisodeFileNameButton();");
        int updatePlayLabel = body.indexOf("updatePlayLabel();");
        int postedRefresh = body.indexOf("binding.episodeContainer.post(() -> episodeAdapter.refreshDisplaySettings(binding.episodeContainer));");

        assertTrue("TMDB detail filename toggle must update labels, then post one visible-card refresh after a dialog closes",
                persistSetting >= 0
                        && persistSetting < updateButton
                        && updateButton < updatePlayLabel
                        && updatePlayLabel < postedRefresh
                        && !body.contains("rerenderEpisodeViewportOnly(false, false, true);"));
    }

    @Test
    public void themeRefreshUpdatesLightAndAccentWithSingleRebind() throws Exception {
        String adapter = tmdbEpisodeAdapterSource();
        Path activityPath = findMainJavaPath().resolve(Path.of("com", "fongmi", "android", "tv", "ui", "activity", "TmdbDetailActivity.java"));
        String activity = new String(Files.readAllBytes(activityPath), StandardCharsets.UTF_8);
        int method = adapter.indexOf("public void setTheme(boolean light, int activeStrokeColor)");
        int methodEnd = adapter.indexOf("public void setFallbackStillUrl", method);
        String body = methodEnd > method ? adapter.substring(method, methodEnd) : adapter.substring(method);

        assertTrue("theme changes should update light and active stroke together",
                method >= 0
                        && body.contains("boolean changed = this.light != light || this.activeStrokeColor != activeStrokeColor;")
                        && body.contains("this.light = light;")
                        && body.contains("this.activeStrokeColor = activeStrokeColor;")
                        && body.contains("if (changed) notifyDataSetChanged();"));
        assertTrue("detail theme refresh should avoid separate full rebinds for light and active stroke",
                activity.contains("episodeAdapter.setTheme(lightTheme, colors.accent);")
                        && !activity.contains("episodeAdapter.setLight(lightTheme);\n            episodeAdapter.setActiveStrokeColor(colors.accent);"));
    }

    @Test
    public void nativeEnhancedEpisodeCardsDoNotShowSelectedGrayOverlay() throws Exception {
        String adapter = tmdbEpisodeAdapterSource();
        Path layoutPath = findMainResPath().resolve(Path.of("layout", "adapter_tmdb_episode.xml"));
        String layout = new String(Files.readAllBytes(layoutPath), StandardCharsets.UTF_8);
        int nativeFocus = adapter.indexOf("private void applyNativeEnhancedCardFocus");
        int nativeFocusEnd = adapter.indexOf("private boolean isNativeEnhanced()", nativeFocus);
        String nativeFocusBody = nativeFocus >= 0 && nativeFocusEnd > nativeFocus ? adapter.substring(nativeFocus, nativeFocusEnd) : "";

        assertTrue("episode cards should not stack platform ripple/focus overlays over the still image",
                layout.contains("android:defaultFocusHighlightEnabled=\"false\"")
                        && layout.contains("android:stateListAnimator=\"@null\"")
                        && layout.contains("app:rippleColor=\"@android:color/transparent\"")
                        && !layout.contains("?attr/selectableItemBackground"));
        assertTrue("native-enhanced selected episodes should use stroke only, not Material selected/checked state overlays",
                nativeFocusBody.contains("setSelected(false);")
                        && nativeFocusBody.contains("setActivated(false);")
                        && nativeFocusBody.contains("setChecked(false);")
                        && nativeFocusBody.contains("activated ? activeStrokeColor : 0x00000000")
                        && !nativeFocusBody.contains("setSelected(activated)"));
    }

    private static String tmdbEpisodeAdapterSource() throws Exception {
        Path sourcePath = findMainJavaPath().resolve(Path.of("com", "fongmi", "android", "tv", "ui", "adapter", "TmdbEpisodeAdapter.java"));
        return new String(Files.readAllBytes(sourcePath), StandardCharsets.UTF_8);
    }

    private static Path findMainJavaPath() {
        Path moduleRelative = Path.of("src", "main", "java");
        if (Files.exists(moduleRelative)) return moduleRelative;
        return Path.of("app", "src", "main", "java");
    }

    private static Path findMainResPath() {
        Path moduleRelative = Path.of("src", "main", "res");
        if (Files.exists(moduleRelative)) return moduleRelative;
        return Path.of("app", "src", "main", "res");
    }
}
