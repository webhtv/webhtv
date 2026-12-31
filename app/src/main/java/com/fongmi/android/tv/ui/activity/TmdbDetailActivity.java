package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.FocusFinder;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.widget.NestedScrollView;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.AdBlockStatsStore;
import com.fongmi.android.tv.api.config.UserAdRuleStore;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.SubscriptionTmdbCredentialStore;
import com.fongmi.android.tv.bean.AdDetectionRequest;
import com.fongmi.android.tv.bean.AdDetectionResult;
import com.fongmi.android.tv.bean.AiConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.EpisodePositionCache;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.FlagPreferenceCache;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbEpisode;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbVideo;
import com.fongmi.android.tv.bean.TmdbMatchCache;
import com.fongmi.android.tv.bean.TmdbSeasonMatchCache;
import com.fongmi.android.tv.bean.TmdbSeasonProgress;
import com.fongmi.android.tv.bean.TmdbSeasonScope;
import com.fongmi.android.tv.bean.TmdbSeasonSegment;
import com.fongmi.android.tv.bean.TmdbPerson;
import com.fongmi.android.tv.bean.TmdbSourcePayload;
import com.fongmi.android.tv.bean.UserAdRule;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityTmdbDetailBinding;
import com.fongmi.android.tv.databinding.DialogTmdbEpisodeBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.following.Following;
import com.fongmi.android.tv.following.FollowingIdentity;
import com.fongmi.android.tv.following.FollowingMetadataSnapshot;
import com.fongmi.android.tv.following.FollowingPlaybackBridge;
import com.fongmi.android.tv.following.FollowingScheduler;
import com.fongmi.android.tv.following.FollowingSettings;
import com.fongmi.android.tv.following.FollowingSource;
import com.fongmi.android.tv.following.FollowingStore;
import com.fongmi.android.tv.following.FollowingUpdatePolicy;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.setting.DetailRuntimeModePolicy;
import com.fongmi.android.tv.setting.TmdbSourceState;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.detail.DetailModeHost;
import com.fongmi.android.tv.ui.detail.EnhancedDetailController;
import com.fongmi.android.tv.ui.detail.FusionDetailController;
import com.fongmi.android.tv.ui.detail.PlayerDetailController;
import com.fongmi.android.tv.ui.detail.TmdbDetailModeController;
import com.fongmi.android.tv.ui.host.TmdbDetailHost;
import com.fongmi.android.tv.playback.PlaybackEventCollector;
import com.fongmi.android.tv.playback.HistoryResumePayload;
import com.fongmi.android.tv.playback.HistoryWriteQueue;
import com.fongmi.android.tv.playback.origin.OriginHistoryPlayback;
import com.fongmi.android.tv.playback.PlaybackOrientation;
import com.fongmi.android.tv.playback.SubtitleRestoreCoordinator;
import com.fongmi.android.tv.player.IntroSkipKinds;
import com.fongmi.android.tv.player.IntroSkipPlayback;
import com.fongmi.android.tv.player.PlaybackResourceClassifier;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.PlayerHelper;
import com.fongmi.android.tv.player.mpv.MpvConfigStore;
import com.fongmi.android.tv.service.AiAdDetectionService;
import com.fongmi.android.tv.service.AiEpisodeSeasonService;
import com.fongmi.android.tv.service.AiRecommendationService;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import com.fongmi.android.tv.service.IntroSkipService;
import com.fongmi.android.tv.service.OmdbService;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataFieldRules;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.setting.BackgroundPlaybackPolicy;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerButtonSetting;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.setting.MultiThreadProxySetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.TmdbSitePolicy;
import com.fongmi.android.tv.theme.ThemeController;
import com.fongmi.android.tv.title.MediaTitleLearningExample;
import com.fongmi.android.tv.title.MediaTitleLearningStore;
import com.fongmi.android.tv.title.MediaTitleParser;
import com.fongmi.android.tv.utils.PushParser;
import com.fongmi.android.tv.title.MediaTitleRequest;
import com.fongmi.android.tv.title.MediaTitleResolution;
import com.fongmi.android.tv.title.MediaTitleResolver;
import com.fongmi.android.tv.subtitle.SubtitlePlaybackSession;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.InlineEpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.TmdbEpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.TmdbPersonAdapter;
import com.fongmi.android.tv.ui.adapter.TmdbPhotoAdapter;
import com.fongmi.android.tv.ui.adapter.TmdbRailAdapter;
import com.fongmi.android.tv.ui.adapter.TmdbVideoAdapter;
import com.fongmi.android.tv.ui.controller.VodPlayerControlController;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.MetadataCommentsState;
import com.fongmi.android.tv.metadata.MetadataDetailContent;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.provider.TmdbMetadataProvider;
import com.fongmi.android.tv.ui.helper.DetailMetadataSession;
import com.fongmi.android.tv.ui.helper.TmdbDetailPrefetch;
import com.fongmi.android.tv.ui.helper.TmdbVideoPlayback;
import com.fongmi.android.tv.ui.custom.EpisodeTitlePopup;
import com.fongmi.android.tv.ui.custom.PlayerGesture;
import com.fongmi.android.tv.ui.custom.PlayerOsdController;
import com.fongmi.android.tv.ui.dialog.AdRulePreviewDialog;
import com.fongmi.android.tv.ui.dialog.InfoDialog;
import com.fongmi.android.tv.ui.dialog.PlaybackSpeedDialog;
import com.fongmi.android.tv.ui.dialog.CodecCapabilityDialog;
import com.fongmi.android.tv.ui.dialog.DanmakuDialog;
import com.fongmi.android.tv.ui.dialog.DisplayDialog;
import com.fongmi.android.tv.ui.dialog.MultiThreadProxyDialog;
import com.fongmi.android.tv.ui.dialog.PlayerKernelDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleSearchDialog;
import com.fongmi.android.tv.ui.dialog.TitleDialog;
import com.fongmi.android.tv.ui.dialog.ChoiceDialog;
import com.fongmi.android.tv.ui.dialog.TmdbSearchDialog;
import com.fongmi.android.tv.ui.dialog.TrackDialog;
import com.fongmi.android.tv.ui.novel.NovelRouter;
import com.fongmi.android.tv.ui.web.CatWebActivity;
import com.fongmi.android.tv.ui.helper.DetailThemeVisibility;
import com.fongmi.android.tv.ui.helper.EpisodeRangePolicy;
import com.fongmi.android.tv.ui.helper.EpisodeCardImagePolicy;
import com.fongmi.android.tv.ui.helper.EpisodeSeasonPolicy;
import com.fongmi.android.tv.ui.helper.EpisodeSeasonSnapshot;
import com.fongmi.android.tv.ui.helper.PipExitDecision;
import com.fongmi.android.tv.ui.helper.PlayerControlFocusHelper;
import com.fongmi.android.tv.ui.helper.TmdbCinemaTheme;
import com.fongmi.android.tv.ui.helper.TmdbBundle;
import com.fongmi.android.tv.ui.helper.TmdbDetailLabels;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeGridPolicy;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeInfo;
import com.fongmi.android.tv.ui.helper.TmdbSeasonResolver;
import com.fongmi.android.tv.history.TmdbSeasonSourceAggregator;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeMatcher;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeManualMatch;
import com.fongmi.android.tv.ui.helper.TmdbMatchPolicy;
import com.fongmi.android.tv.ui.helper.TmdbMatcher;
import com.fongmi.android.tv.ui.helper.TmdbRecommendationRows;
import com.fongmi.android.tv.ui.helper.TmdbSourceAdapter;
import com.fongmi.android.tv.ui.helper.TmdbSourceAvailability;
import com.fongmi.android.tv.ui.helper.TmdbSourceCapabilityPlanner;
import com.fongmi.android.tv.ui.helper.TmdbSourceMerger;
import com.fongmi.android.tv.ui.helper.TmdbSourcePayloadParser;
import com.fongmi.android.tv.ui.helper.TmdbUIAdapter;
import com.fongmi.android.tv.ui.player.VodPlayerChrome;
import com.fongmi.android.tv.ui.player.VodPlayerUiController;
import com.fongmi.android.tv.ui.player.VodPlayerUiHost;
import com.fongmi.android.tv.utils.ActivityLaunch;
import com.fongmi.android.tv.utils.BatteryUtil;
import com.fongmi.android.tv.utils.Formatters;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.AudioUtil;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PiP;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.ui.utils.TmdbDetailLayoutUtils;
import com.fongmi.android.tv.utils.TmdbDetailCache;
import com.fongmi.android.tv.utils.TmdbLanguagePolicy;
import com.fongmi.android.tv.utils.TmdbEpisodeSorter;
import com.fongmi.android.tv.utils.TmdbImageSelector;
import com.fongmi.android.tv.utils.TmdbImageSaver;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.WebViewUtil;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.player.lut.LutPreset;
import com.fongmi.android.tv.player.lut.LutStore;
import com.fongmi.android.tv.plugin.PluginController;
import com.fongmi.android.tv.plugin.PluginHostEvents;
import com.fongmi.android.tv.plugin.PluginSurface;
import com.fongmi.android.tv.web.WebHomeInlineVodStore;
import com.google.android.flexbox.FlexboxLayout;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.target.Target;
import com.bumptech.glide.request.transition.Transition;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Trans;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TmdbDetailActivity extends PlaybackActivity implements TrackDialog.Listener, Clock.Callback, PlayerGesture.Listener, SubtitlePlaybackSession.Host, TmdbDetailHost, PluginSurface.ImmersiveAware {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.getDefault());
    private static final int CHIP_STROKE_DP = 1;
    private static final int CHIP_MAX_WIDTH_DP = 240;
    /**
     * 芯片内边距，必须按 dp 换算后写入。
     *
     * 这里曾经直接写 {@code setPadding(24, 12, 24, 12)}——那是像素而不是 dp，于是同一份
     * 代码在不同密度上得到不同内边距：320dpi（2x）上 24px=12dp 正常，280dpi（1.75x）上
     * 24px≈13.7dp 偏大，480dpi（3x）上 24px 只有 8dp，文字就贴到描边上——这正是用户反馈的
     * 「按钮边框包不住文本」，且只在部分密度设备上复现。
     * 取值与同类芯片（{@code shape_video_item} 为画面按钮声明的 12dp/8dp 内边距）一致，
     * 各密度下表现相同。本芯片背景来自 materialButtonOutlinedStyle 的 MaterialShapeDrawable，
     * 与 {@code selector_video_item} 无关，12dp/8dp 只是取值对齐。
     */
    private static final int CHIP_PADDING_H_DP = 12;
    private static final int CHIP_PADDING_V_DP = 8;
    private static final int PHOTO_PRELOAD_RADIUS = 2;
    /** 自动匹配消歧时同时最多在途的候选详情请求数。 */
    private static final int DISAMBIGUATION_CONCURRENCY = 3;
    private static final long BACKDROP_SLIDE_DELAY_MS = 10_000L;
    private static final long BACKDROP_SLIDE_RETRY_MS = 2_500L;
    private static final int SHORT_DRAMA_SCALE = 0;
    private static final int SHORT_DRAMA_FRAME_WIDTH = 9;
    private static final int SHORT_DRAMA_FRAME_HEIGHT = 16;
    /** 卡片行获得焦点时，分区标题上方保留的留白（标题需完整可见）。 */
    private static final int CARD_ROW_TOP_MARGIN_DP = 12;
    /** 卡片行获得焦点时，行底与可视区底部之间保留的留白。 */
    private static final int CARD_ROW_BOTTOM_MARGIN_DP = 16;
    private static final int INLINE_SIDE_CONTROL_MARGIN_DP = 4;
    private static final int INLINE_SIDE_CONTROL_FULLSCREEN_MARGIN_DP = 48;
    private static final long INLINE_CONTROLS_HIDE_DELAY_MS = TimeUnit.SECONDS.toMillis(10);
    private static final int STANDALONE_MOBILE_EPISODE_CARD_PAGE_MAX_SIZE = 36;
    private static final long LEANBACK_FUSION_EXIT_DISPLAY_SUPPRESS_MS = 800;
    private static final Pattern SOURCE_SEASON = Pattern.compile("(?i)(?:第\\s*([零〇一二三四五六七八九十两0-9]+)\\s*[季部]|season\\s*([0-9]{1,2})|s([0-9]{1,2})(?:[-._\\s]*e[0-9]{1,3})?)");

    private ActivityResultLauncher<Intent> inlineLutDir;
    private ActivityResultLauncher<Intent> inlineLutFile;

    private final TmdbService tmdbService = new TmdbService();
    private final Task.Scope detailTasks = new Task.Scope(Task.executor());
    /** identity 已知时与站点详情并行取回 TMDB 详情；单槽、按 tmdbId+mediaType 匹配。 */
    private final TmdbDetailPrefetch detailPrefetch = new TmdbDetailPrefetch(Task.largeExecutor());
    private final IntroSkipPlayback introSkipPlayback = new IntroSkipPlayback();
    private androidx.appcompat.app.AlertDialog introSkipConfirmDialog;
    private boolean introSkipListenersReady;
    private final SubtitlePlaybackSession subtitlePlaybackSession = new SubtitlePlaybackSession(this);
    private final List<TmdbPerson> detailCastItems = new ArrayList<>();
    private final List<TmdbPerson> castItems = new ArrayList<>();
    private final List<TmdbPerson> creatorItems = new ArrayList<>();
    private final List<TmdbItem> relatedItems = new ArrayList<>();
    private final List<TmdbVideo> relatedVideoItems = new ArrayList<>();
    private final List<TmdbItem> personalTmdbItems = new ArrayList<>();
    private final List<TmdbItem> personalDoubanItems = new ArrayList<>();
    private final List<TmdbItem> personalAiItems = new ArrayList<>();
    private final Map<Integer, TmdbEpisode> tmdbEpisodes = new HashMap<>();
    private final List<Integer> seasonNumbers = new ArrayList<>();
    private final Map<Integer, Integer> seasonEpisodeCounts = new HashMap<>();
    private final Map<Integer, List<TmdbEpisode>> tmdbSeasonEpisodes = new HashMap<>();
    private final Map<Integer, List<TmdbPerson>> tmdbSeasonCast = new HashMap<>();
    private final Map<Integer, List<String>> tmdbSeasonPhotos = new HashMap<>();
    private final Set<Integer> loadingSeasons = new HashSet<>();
    private final Set<Integer> refreshedSingleSeasonProbes = new HashSet<>();
    private final Set<String> brokenSources = new HashSet<>();
    private final List<String> detailTmdbPhotos = new ArrayList<>();
    private final List<String> detailTmdbPosters = new ArrayList<>();
    private final List<String> detailBackdropSlides = new ArrayList<>();
    private final List<String> tmdbEpisodePhotos = new ArrayList<>();
    private Map<Episode, Integer> episodeIndexCache = new IdentityHashMap<>();
    private List<Episode> episodeIndexSource;
    private List<Episode> explicitSeasonSource;
    private boolean explicitSeasonCache;
    private final Map<Episode, SourceEpisodeSeason> sourceEpisodeSeasonCache = new IdentityHashMap<>();
    private List<Episode> sourceSeasonCacheSource;
    private List<Integer> sourceSeasonCache = List.of();
    private List<Episode> availableSeasonCacheSource;
    private Flag availableSeasonCacheFlag;
    private List<Integer> availableSeasonCache = List.of();
    private List<Episode> visibleEpisodeSource;
    private List<Episode> visibleEpisodeCache = List.of();
    private int visibleEpisodeSeason = Integer.MIN_VALUE;
    private final List<String> backdropSlideItems = new ArrayList<>();
    private final Set<String> backdropSlideFailures = new HashSet<>();
    private final Runnable backdropSlideNext = this::loadNextBackdropSlide;

    private ActivityTmdbDetailBinding binding;
    @androidx.annotation.Keep
    private ActivityTmdbDetailBinding mBinding;
    private ViewTreeObserver.OnGlobalFocusChangeListener cardRowFocusMarginListener;
    private final List<View> cardRowOrder = new ArrayList<>();
    private final List<View> cardRowTitleOrder = new ArrayList<>();
    private TmdbDetailModeController modeController;
    private com.fongmi.android.tv.ui.dialog.TmdbEpisodeMatchDialog.Session manualEpisodeSession;
    private Vod vod;
    private com.fongmi.android.tv.ui.adapter.RelateAdapter relateAdapter;
    private String sourceVodName;
    private History history;
    private OriginHistoryPlayback mOrigin;
    private TmdbBundle originBundle;
    private List<TmdbItem> originSearchItems = new ArrayList<>();
    private boolean originFallbackPending;
    private boolean originPlaybackHandoff;
    @androidx.annotation.Keep
    private History mHistory;
    private TmdbConfig tmdbConfig;
    private TmdbBundle activeTmdbBundle;
    private TmdbSourcePayload activeSourcePayload;
    private TmdbItem activeSourceItem;
    private DetailRuntimeModePolicy.Decision activeRuntimeDecision;
    private DetailMetadataSession metadataSession;
    private MetadataDetailContent metadataContent = MetadataDetailContent.EMPTY;
    private MetadataCommentsState metadataCommentsState = MetadataCommentsState.INACTIVE;
    private boolean tmdbSectionHasMedia;
    private List<String> displayedMetadataPhotos = List.of();
    private DetailMetadata metadataOverlay;
    private DetailMetadata rawSourceMetadata;
    private DetailMetadata.Query rawMetadataQuery;
    private TmdbItem initialTmdbItem;
    private TmdbItem matchedTmdbItem;
    private JsonObject matchedTmdbDetail;
    private TmdbEpisodeInfo cachedEpisodeInfo;
    private TmdbItem cachedEpisodeInfoItem;
    private JsonObject cachedEpisodeInfoDetail;
    private int cachedEpisodeInfoSeason = Integer.MIN_VALUE;
    private Flag selectedFlag;
    private Episode selectedEpisode;
    /** 最近一次交给 playerContent 的播放页地址；取流还没回来时信息弹窗只能报它。 */
    private String inlineRequestUrl = "";
    private boolean playbackSelectionTouched;
    private Episode inlinePlaybackEpisode;
    private String inlinePlaybackKey = "";
    private String inlinePlaybackFlag = "";
    private String inlinePlaybackFlagKey = "";
    private TmdbEpisodeAdapter episodeAdapter;
    private TmdbPersonAdapter castAdapter;
    private TmdbPersonAdapter creatorAdapter;
    private TmdbPhotoAdapter episodePhotoAdapter;
    private TmdbPhotoAdapter posterAdapter;
    private TmdbRailAdapter relatedAdapter;
    private TmdbVideoAdapter relatedVideoAdapter;
    private TmdbRailAdapter personalTmdbAdapter;
    private TmdbRailAdapter personalDoubanAdapter;
    private TmdbRailAdapter personalAiAdapter;
    private boolean relatedVideoLoading;
    private String relatedVideoContextKey = "";
    private int relatedVideoGeneration;
    private boolean overviewExpanded;
    private boolean useParse;
    private boolean inlineStarted;
    private boolean inlinePlaybackPending;
    /** 置位 {@link #inlinePlaybackPending} 的请求代际；0 表示当前没有待定请求。 */
    private int inlinePlaybackPendingGeneration;
    private final Runnable inlineLoadingSpeedRefresh = new Runnable() {
        @Override
        public void run() {
            if (binding == null || binding.playerLoading.getVisibility() != View.VISIBLE) return;
            updateInlineLoadingSpeed();
            binding.playerLoading.postDelayed(this, 1000L);
        }
    };
    private boolean inlineHttpRefreshAttempted;
    private boolean detailPlayerActive;
    private boolean detailPlayerFullscreenPending;
    private boolean autoPlayed;
    private boolean defaultPlaybackLaunchPending;
    private boolean inlineFullscreen;
    /**
     * 本页当前的画中画状态。
     *
     * <p>两个写点，各有分工：{@code onPictureInPictureModeChanged} 用形参写（回调是唯一能保证
     * 事件顺序的地方），{@code initView} 用 {@code isInPictureInPictureMode()} 写初值——进程在
     * 画中画中被回收后恢复不会再走一次回调，字段停在 {@code false} 会把恢复中的小窗当全屏。
     *
     * <p><b>为什么消费侧读字段而不是现场问平台。</b>不是为了绕开回调时序（平台在派发前已写好
     * 该状态，回调里问也是新值），而是为了让"这一次形态变更"只有一个快照：本页 PiP 回调里
     * 还要先翻转内嵌布局再重算入口，中途现场再问一次就会与已算过的值分叉。
     */
    private boolean inPip;
    private boolean inlineShortDramaMode;
    /**
     * 用户在内嵌全屏里显式选过的方向（旋转按钮）。非 {@code UNSPECIFIED} 表示用户已表态：
     * 视频形态变化触发的自动方向重设不得再覆盖它，否则一次点击会被紧随其后的
     * VideoSize/STATE_READY 回调改回原方向，表现成「按两次才生效」。
     * 与 {@code VideoActivity.manualRotate} 同一语义。进/出内嵌全屏时清空，重建自动基线。
     */
    private int inlineManualOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private boolean inlinePauseInfo;
    private boolean inlinePlaybackReconnectPending;
    private boolean savingTmdbPhoto;
    private boolean pendingInlineLutImport;
    private PlayerGesture inlineGestureDetector;
    private VodPlayerUiController inlinePlayerUi;
    private Clock inlineClock;
    private VodPlayerControlController inlineControlController;
    private PlayerOsdController inlineOsd;
    private InlineParseAdapter inlineParseAdapter;
    private PiP inlinePiP;
    private final Runnable inlineHideControls = this::hideInlineControlsIfIdle;
    private final Runnable inlineKeySeekEnd = this::onInlineKeySeekEnd;
    private Result pendingInlineResult;
    private Result currentInlineResult;
    // 小说/图集线路接管小窗时，小窗不显示播放器（播放器已被清空，只剩一个转圈），改显示作品封面；
    // 点小窗按同一条路由再进阅读器，所以这里要留住当初那个 Result 与它的选集上下文。
    private boolean inlineCoverMode;
    private Result inlineCoverResult;
    private Episode inlineCoverEpisode;
    private String inlineCoverFlagKey = "";
    // playerPanel 已提升到 root 层，全屏切换只调整 LayoutParams，不再 reparent
    private View detailControlRoot;
    private View detailActionRoot;
    private ViewGroup detailActionParent;
    private ViewGroup.LayoutParams detailActionLayoutParams;
    private int detailActionIndex;
    private View inlineControlFocus;
    private long lastInlineControlInteraction;
    private long inlineDisplaySuppressUntil;
    private long inlineKeySeekTime;
    private boolean inlineKeySpeedChanging;
    private float inlineGestureSpeed = 1.0f;
    private boolean inlineStartPositionApplied;
    /** 切集异步解析窗口期内为 false：此时播放器仍在旧集上，进度禁止写入已指向新集的 history。 */
    private boolean inlinePlaybackSettled = true;
    /** 播放器当前媒体是否已就绪（STATE_READY）。stop 后到新集 READY 前，Exo getPosition()
     * 仍返回旧集残留位置，这段加载期禁止把播放器读数写回 history。 */
    private boolean inlinePlayerMediaReady = true;
    private boolean inlineFirstReady;
    private boolean inlinePlayHealthRecorded;
    private String inlinePlayHealthKey = "";
    private boolean inlineButtonsReordered;
    private View mNightModeOverlay;
    private int mNightModeLevel = PlayerSetting.NIGHT_MODE_OFF;
    private boolean inlinePiPLayout;
    private boolean inlinePiPSourceFrozen;
    private long inlineStartPosition = C.TIME_UNSET;
    private int selectedSeasonNumber = -1;
    private int followingUiGeneration;
    private boolean followingActionPending;
    private TmdbSeasonMatchCache.Entry tmdbSeasonBinding;
    private TmdbItem pendingTmdbSeasonChoice;
    private int lastEpisodeMediaSeason = Integer.MIN_VALUE;
    private int requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private float inlinePiPTranslationZ;
    private int headerBarBasePaddingTop = -1;
    private int statusBarInsetTop;
    private int detailThemeMode;
    private int loadGeneration;
    private int personalRecommendationGeneration;
    private int personalRecommendationLoadGeneration = -1;
    private SubscriptionTmdbCredentialStore.Scope tmdbCredentialScope;
    /** 本次取详情的起始时刻，用来认出「猫源开内嵌页」是不是自己这次导航触发的。volatile：加载在后台线程发起，事件在主线程读。 */
    private volatile long detailLoadStart;
    private int inlinePlaybackGeneration;
    /** 详情页结果应用的分帧队列：把一次主线程长任务切成每帧一片，避免加载圈停帧。 */
    private final ArrayDeque<Runnable> renderChunks = new ArrayDeque<>();
    private boolean renderChunkScheduled;
    private int mAdFeedbackGeneration;
    private int tmdbDialogGeneration;
    private AiEpisodeSeasonService aiSeasonService;
    private final List<View> inlineCustomActionViews = new ArrayList<>();
    private boolean inlineCustomButtonsInitialized;
    private AlertDialog aiSeasonLoadingDialog;
    private int tmdbApplyGeneration;
    private int tmdbEpisodeDetailGeneration;
    private int pendingManualTmdbEpisodeRebindGeneration = -1;
    private TmdbItem pendingManualTmdbEpisodeRebindItem;
    private int sourceSearchGeneration;
    private SiteViewModel inlineSearchViewModel;
    private Object inlineQuickSearchDialog;
    private String inlineSearchKeyword = "";
    private boolean inlineSearchObserved;
    private boolean inlineSearchClosed;
    private int seasonSourceRouteGeneration;
    private int backdropSlideGeneration;
    private int backdropSlideIndex;
    private boolean episodeGridMode = Setting.getTmdbEpisodeGridMode();
    private boolean inlineEpisodeGridMode = true;
    private boolean episodeReverse;
    private boolean manualEpisodeRange;
    private boolean scrollEpisodeStartOnce;
    private int episodeRangeIndex;
    private int renderedEpisodeRangeIndex = -1;
    private int pendingEpisodeRangeFocus = -1;
    private int lastDetailEpisodeFocusRowStart = RecyclerView.NO_POSITION;
    // 长按连续选集：最近一次请求的目标卡片。焦点落地前按住方向的重复按键以它为基准继续推进，
    // 同时充当待定对焦回调的失效令牌（换目标即作废旧回调）。
    private int pendingDetailEpisodeTarget = RecyclerView.NO_POSITION;
    private static final int DETAIL_EPISODE_FOCUS_MAX_ATTEMPTS = 6;
    private boolean tmdbMediaLoading;
    private boolean lightTheme;
    private boolean backdropSlideLoading;
    private String backdropSlideTitle = "";
    private String backdropSlidePrimary = "";
    private ImageView backdropSlideVisibleView;
    private ImageView backdropSlideLoadingView;

    private static final String EXTRA_RESUME_FROM_HISTORY = "resume_from_history";
    private static final String EXTRA_RESUME_HISTORY_CID = "resume_history_cid";
    private static final String EXTRA_RESUME_HISTORY_KEY = "resume_history_key";
    private static final String EXTRA_PLAY_FLAG = "tmdb_play_flag";
    private static final String EXTRA_PLAY_FLAG_KEY = "tmdb_play_flag_key";
    private static final String EXTRA_PLAY_EPISODE_NAME = "tmdb_play_episode_name";
    private static final String EXTRA_PLAY_EPISODE_URL = "tmdb_play_episode_url";
    private static final String EXTRA_PLAY_SEASON_NUMBER = "tmdb_play_season_number";
    private static final String SOURCE_SEARCH_KEYWORD = "SEARCH_KEYWORD";

    @Override
    public TmdbItem getMatchedTmdbItem() {
        return matchedTmdbItem;
    }

    @Override
    public JsonObject getMatchedTmdbDetail() {
        return matchedTmdbDetail;
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark) {
        start(activity, key, id, name, pic, mark, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, @Nullable TmdbItem tmdbItem) {
        start(activity, key, id, name, pic, mark, tmdbItem, Setting.getDetailOpenMode(), false);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, @Nullable TmdbItem tmdbItem, int detailMode) {
        start(activity, key, id, name, pic, mark, tmdbItem, detailMode, false);
    }

    /** 搜索结果进入独立 TMDB 详情：带上用户输入的搜索关键词，供自动匹配与 AI 兜底使用。 */
    public static void start(Activity activity, String key, String id, String name, String pic, String mark, @Nullable TmdbItem tmdbItem, int detailMode, String searchKeyword) {
        start(activity, key, id, name, pic, mark, tmdbItem, detailMode, false, null, null, "", null, null, searchKeyword);
    }

    public static void startFusion(Activity activity, String key, String id, String name, String pic, String mark) {
        start(activity, key, id, name, pic, mark, null, Setting.DETAIL_OPEN_FUSION, false);
    }

    public static void startFusion(Activity activity, String key, String id, String name, String pic, String mark, @Nullable TmdbItem tmdbItem) {
        start(activity, key, id, name, pic, mark, tmdbItem, Setting.DETAIL_OPEN_FUSION, false);
    }

    public static void startCinema(Activity activity, String key, String id, String name, String pic, String mark) {
        start(activity, key, id, name, pic, mark, null, Setting.DETAIL_OPEN_CINEMA, false);
    }

    public static void startCinema(Activity activity, String key, String id, String name, String pic, String mark, @Nullable TmdbItem tmdbItem) {
        start(activity, key, id, name, pic, mark, tmdbItem, Setting.DETAIL_OPEN_CINEMA, false);
    }

    public static void startPlayback(Activity activity, String key, String id, String name, String pic, String mark, boolean fusion) {
        startPlayback(activity, key, id, name, pic, mark, fusion ? Setting.DETAIL_OPEN_FUSION : Setting.DETAIL_OPEN_ENHANCED);
    }

    public static void startPlayback(Activity activity, String key, String id, String name, String pic, String mark, int detailMode) {
        start(activity, key, id, name, pic, mark, null, detailMode, true);
    }

    public static void startFromHistory(Activity activity, History item) {
        if (item == null) return;
        start(activity, item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic(), item.getVodRemarks(), null, Setting.getDetailOpenMode(), false, item, item.getVodFlag(), item.getVodRemarks(), item.getEpisodeUrl());
    }

    /** 跨源历史的原源模式：详情/线路/集数来自原配置 worker，TMDB 元数据用该历史的身份。 */
    public static void startFromOriginHistory(Activity activity, History item) {
        if (activity == null || item == null) return;
        activity.startActivity(originHistoryIntent(activity, item));
    }

    public static Intent originHistoryIntent(Context context, History item) {
        Intent intent = new Intent(context, TmdbDetailActivity.class);
        int detailMode = Setting.getDetailOpenMode();
        boolean cinemaStyle = detailMode == Setting.DETAIL_OPEN_CINEMA;
        intent.putExtra("detail_mode", cinemaStyle ? Setting.DETAIL_OPEN_CINEMA : normalizeDetailMode(detailMode));
        intent.putExtra("fusion", detailMode == Setting.DETAIL_OPEN_FUSION);
        intent.putExtra("auto_play", false);
        intent.putExtra("key", item.getSiteKey());
        intent.putExtra("id", item.getVodId());
        intent.putExtra("name", item.getVodName());
        intent.putExtra("pic", item.getVodPic());
        intent.putExtra("mark", item.getVodRemarks());
        // 不预置 TMDB 身份：标准历史也不预置，匹配由本页按原源 Vod 名称/站点照常完成。
        intent.putExtra(EXTRA_RESUME_FROM_HISTORY, true);
        intent.putExtra(EXTRA_RESUME_HISTORY_CID, item.getCid());
        intent.putExtra(EXTRA_RESUME_HISTORY_KEY, HistoryResumePayload.encode(item));
        putIntentPlaybackSelection(intent, item.getVodFlag(), item.getSourceBindingKey(), item.getVodRemarks(), item.getEpisodeUrl());
        OriginHistoryPlayback.putExtras(intent, item);
        return intent;
    }
    public static void startFromResolvedHistory(Activity activity, History source, Vod target, Flag flag, Episode episode) {
        if (source == null || target == null || flag == null || episode == null) return;
        int flagIndex = TmdbUIAdapter.flagIndex(target.getFlags(), flag);
        String flagKey = flagIndex < 0 ? "" : TmdbUIAdapter.flagKey(flag, flagIndex);
        start(activity, target.getSiteKey(), target.getId(), target.getName(), target.getPic(), episode.getName(), null,
                Setting.getDetailOpenMode(), false, source, flag.getFlag(), flagKey, episode.getName(), episode.getUrl());
    }

    private static void start(Activity activity, String key, String id, String name, String pic, String mark, @Nullable TmdbItem tmdbItem, int detailMode, boolean autoPlay) {
        start(activity, key, id, name, pic, mark, tmdbItem, detailMode, autoPlay, null, null, null, null);
    }

    private static void start(Activity activity, String key, String id, String name, String pic, String mark, @Nullable TmdbItem tmdbItem, int detailMode, boolean autoPlay, @Nullable History resumeHistory, String playFlag, String playEpisodeName, String playEpisodeUrl) {
        start(activity, key, id, name, pic, mark, tmdbItem, detailMode, autoPlay, resumeHistory,
                playFlag, resumeHistory == null ? "" : resumeHistory.getSourceBindingKey(),
                playEpisodeName, playEpisodeUrl);
    }

    private static void start(Activity activity, String key, String id, String name, String pic, String mark,
                              @Nullable TmdbItem tmdbItem, int detailMode, boolean autoPlay,
                              @Nullable History resumeHistory, String playFlag, String playFlagKey,
                              String playEpisodeName, String playEpisodeUrl) {
        start(activity, key, id, name, pic, mark, tmdbItem, detailMode, autoPlay, resumeHistory,
                playFlag, playFlagKey, playEpisodeName, playEpisodeUrl, "");
    }

    private static void start(Activity activity, String key, String id, String name, String pic, String mark,
                              @Nullable TmdbItem tmdbItem, int detailMode, boolean autoPlay,
                              @Nullable History resumeHistory, String playFlag, String playFlagKey,
                              String playEpisodeName, String playEpisodeUrl, String searchKeyword) {
        if (SiteApi.PUSH.equals(key) && PushParser.fromId(id).shouldSkipAutoTmdbMatch()) {
            startDirectFromHistory(activity, key, id, name, pic, mark, playFlag, playFlagKey, playEpisodeName, playEpisodeUrl, resumeHistory);
            return;
        }
        if (!TextUtils.isEmpty(key) && !SiteApi.PUSH.equals(key) && AudioUtil.isAudioSiteEnabled(key)) {
            startDirectFromHistory(activity, key, id, name, pic, mark, playFlag, playFlagKey, playEpisodeName, playEpisodeUrl, resumeHistory);
            return;
        }
        // 短剧源曾经在这里直接走直放页（跳详情）。直放页没有详情可返回，点开就全屏、返回直接退出，
        // 而且竖屏形态会把横屏素材也转成竖屏。现在短剧源和普通站源一样先进详情。
        if (!TextUtils.isEmpty(key) && !SiteApi.PUSH.equals(key) && !TmdbSitePolicy.isEnabled(key, id)) {
            startDirectFromHistory(activity, key, id, name, pic, mark, playFlag, playFlagKey, playEpisodeName, playEpisodeUrl, resumeHistory);
            return;
        }
        Intent intent = new Intent(activity, TmdbDetailActivity.class);
        boolean cinemaStyle = detailMode == Setting.DETAIL_OPEN_CINEMA;
        detailMode = normalizeDetailMode(detailMode);
        intent.putExtra("detail_mode", cinemaStyle ? Setting.DETAIL_OPEN_CINEMA : detailMode);
        intent.putExtra("fusion", detailMode == Setting.DETAIL_OPEN_FUSION);
        intent.putExtra("auto_play", autoPlay);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
        intent.putExtra("mark", mark);
        if (!TextUtils.isEmpty(searchKeyword)) intent.putExtra("search_keyword", searchKeyword);
        putTmdbItem(intent, tmdbItem);
        if (resumeHistory != null) {
            intent.putExtra(EXTRA_RESUME_FROM_HISTORY, true);
            intent.putExtra(EXTRA_RESUME_HISTORY_CID, resumeHistory.getCid());
            intent.putExtra(EXTRA_RESUME_HISTORY_KEY, HistoryResumePayload.encode(resumeHistory));
        }
        putIntentPlaybackSelection(intent, playFlag, playFlagKey, playEpisodeName, playEpisodeUrl);
        activity.startActivity(intent);
    }

    private static void startDirectFromHistory(Activity activity, String key, String id, String name, String pic,
                                               String mark, String playFlag, String playFlagKey,
                                               String playEpisodeName, String playEpisodeUrl,
                                               @Nullable History resumeHistory) {
        if (resumeHistory == null) {
            VideoActivity.startDirect(activity, key, id, name, pic, mark);
            return;
        }
        VideoActivity.startDirect(activity, key, id, name, pic, mark, playFlag, playFlagKey,
                playEpisodeName, playEpisodeUrl, resumeHistory);
    }

    private static void putIntentPlaybackSelection(Intent intent, String playFlag, String playEpisodeName, String playEpisodeUrl) {
        putIntentPlaybackSelection(intent, playFlag, "", playEpisodeName, playEpisodeUrl);
    }

    private static void putIntentPlaybackSelection(Intent intent, String playFlag, String playFlagKey,
                                                   String playEpisodeName, String playEpisodeUrl) {
        if (!TextUtils.isEmpty(playFlag)) intent.putExtra(EXTRA_PLAY_FLAG, playFlag);
        if (!TextUtils.isEmpty(playFlagKey)) intent.putExtra(EXTRA_PLAY_FLAG_KEY, playFlagKey);
        if (!TextUtils.isEmpty(playEpisodeName)) intent.putExtra(EXTRA_PLAY_EPISODE_NAME, playEpisodeName);
        if (!TextUtils.isEmpty(playEpisodeUrl)) intent.putExtra(EXTRA_PLAY_EPISODE_URL, playEpisodeUrl);
    }

    private static int normalizeDetailMode(int detailMode) {
        return Setting.isTmdbMode(detailMode) ? detailMode : Setting.DETAIL_OPEN_ENHANCED;
    }

    private static void putTmdbItem(Intent intent, @Nullable TmdbItem item) {
        if (item == null || item.getTmdbId() <= 0 || TextUtils.isEmpty(item.getMediaType())) return;
        intent.putExtra("tmdb_id", item.getTmdbId());
        intent.putExtra("tmdb_media_type", item.getMediaType());
        intent.putExtra("tmdb_title", item.getTitle());
        intent.putExtra("tmdb_subtitle", item.getSubtitle());
        intent.putExtra("tmdb_overview", item.getOverview());
        intent.putExtra("tmdb_poster", item.getPosterUrl());
        intent.putExtra("tmdb_backdrop", item.getBackdropUrl());
        intent.putExtra("tmdb_credit", item.getCredit());
    }

    @Override
    protected androidx.viewbinding.ViewBinding getBinding() {
        return mBinding = binding = ActivityTmdbDetailBinding.inflate(getLayoutInflater());
    }

    @Override
    protected boolean customWall() {
        return true;
    }

    @Override
    protected boolean customWallMotion() {
        return false;
    }

    @Override
    protected PlaybackService.NavigationCallback getNavigationCallback() {
        return mNavigationCallback;
    }

    @Override
    protected CustomSeekView getSeekView() {
        return inlineSeek();
    }

    @Override
    protected PlayerView getExoView() {
        return binding.exo;
    }

    @Override
    protected String getPlaybackKey() {
        return isOriginSession() ? mOrigin.playbackKey() : getHistoryKey();
    }

    @Override
    protected boolean shouldBindPlaybackService() {
        return isOriginSession() || modeController.shouldBindPlaybackService();
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        inflateMobileInlineControl();
        initModeController();
        super.initView(savedInstanceState);
        // 初始值必须来自平台真实状态：进程在画中画里被回收后重建时不会再走一次回调，
        // 字段留在默认 false 就会把恢复中的 PiP 短暂当成全屏。
        inPip = isInPictureInPictureMode();
        tmdbConfig = TmdbConfig.effectiveCurrent();
        tmdbCredentialScope = SubscriptionTmdbCredentialStore.currentScope();
        initialTmdbItem = getIntentTmdbItem();
        detailThemeMode = Setting.getTmdbDetailTheme();
        applyDetailEdgeToEdge();
        applySystemBarInsets();
        initPage();
        bindModeController();
        setLoadingOnlyBeforeDefaultPlayback(shouldUseLoadingOnlyBeforeDefaultPlayback());
        loadContent(null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        resetPlaybackOwnership();
        brokenSources.clear();
        resetDetailState();
        loadContent(null);
    }

    private void resetDetailState() {
        cancelAiSeasonAnalysis(false);
        closeInlineSearch();
        tmdbConfig = TmdbConfig.effectiveCurrent();
        tmdbCredentialScope = SubscriptionTmdbCredentialStore.currentScope();
        initialTmdbItem = getIntentTmdbItem();
        vod = null;
        if(manualEpisodeSession!=null)manualEpisodeSession.discard(); manualEpisodeSession=null;
        matchedTmdbItem = null;
        matchedTmdbDetail = null;
        // 换源/换片会在同一个 Activity 里清空身份：不跟着撤回，插件在这段空窗里点开会读到上一部剧。
        try {
            com.fongmi.android.tv.plugin.PluginEpisodeContext.clear(getClass().getSimpleName());
        } catch (Throwable ignored) {
        }
        cachedEpisodeInfo = null;
        cachedEpisodeInfoItem = null;
        cachedEpisodeInfoDetail = null;
        cachedEpisodeInfoSeason = Integer.MIN_VALUE;
        history = null;
        mHistory = null;
        selectedFlag = null;
        selectedEpisode = null;
        playbackSelectionTouched = false;
        clearSourceEpisodeSeasonCache();
        clearEpisodeRenderCaches();
        resetEpisodeRange();
        inlineStarted = false;
        inlinePlaybackPending = false;
        detailPlayerFullscreenPending = false;
        detailPlayerActive = false;
        autoPlayed = false;
        inlinePlaybackGeneration++;
        tmdbDialogGeneration++;
        tmdbApplyGeneration++;
        tmdbEpisodeDetailGeneration++;
        sourceSearchGeneration++;
        inlineStartPosition = C.TIME_UNSET;
        pendingInlineResult = null;
        currentInlineResult = null;
        activeTmdbBundle = null;
        activeSourcePayload = null;
        clearRenderChunks();
        activeSourceItem = null;
        activeRuntimeDecision = null;
        if (metadataSession != null) metadataSession.reset();
        metadataOverlay = null;
        rawSourceMetadata = null;
        rawMetadataQuery = null;
        useParse = false;
        detailTmdbPhotos.clear();
        detailTmdbPosters.clear();
        detailBackdropSlides.clear();
        tmdbEpisodePhotos.clear();
        castItems.clear();
        creatorItems.clear();
        applyMetadataContent(MetadataDetailContent.EMPTY);
        relatedVideoItems.clear();
        relatedVideoLoading = false;
        relatedVideoContextKey = "";
        relatedVideoGeneration++;
        personalTmdbItems.clear();
        personalDoubanItems.clear();
        personalAiItems.clear();
        if (service() != null) {
            subtitlePlaybackSession.stop(this);
            player().stop();
            player().clear();
        }
        updateNavigationKey();
        binding.loading.setVisibility(View.VISIBLE);
        setLoadingOnlyBeforeDefaultPlayback(shouldUseLoadingOnlyBeforeDefaultPlayback());
        binding.playerError.setVisibility(View.GONE);
        binding.playerControls.setVisibility(View.GONE);
        binding.detailControlHost.setVisibility(View.GONE);
        hideMobileFusionPlayerActionDock();
        binding.flagContainer.removeAllViews();
        binding.seasonContainer.removeAllViews();
        clearEpisodeRanges();
        if (episodeAdapter != null) episodeAdapter.setFallbackStillUrl(episodeFallbackStillUrl());
        episodeAdapter.setItems(List.of(), Map.of(), null);
        if (episodePhotoAdapter != null) episodePhotoAdapter.setItems(List.of());
        castAdapter.setItems(new ArrayList<>());
        creatorAdapter.setItems(new ArrayList<>());
        relatedAdapter.setItems(new ArrayList<>());
        relatedVideoAdapter.setItems(new ArrayList<>());
        personalTmdbAdapter.setItems(new ArrayList<>());
        personalDoubanAdapter.setItems(new ArrayList<>());
        personalAiAdapter.setItems(new ArrayList<>());
        showAiRecommendationReason(null, false);
        clearExternalLinks();
        bindInitialArtwork();
    }

    private void initPage() {
        binding.play.setOnClickListener(view -> {
            playbackSelectionTouched = true;
            onPlay();
        });
        binding.keep.setOnClickListener(view -> onKeep());
        binding.keepTop.setOnClickListener(view -> onKeep());
        binding.keepFusion.setOnClickListener(view -> onKeep());
        binding.following.setOnClickListener(view -> onFollowing());
        binding.followingTop.setOnClickListener(view -> onFollowing());
        binding.followingFusion.setOnClickListener(view -> onFollowing());
        binding.rematch.setText(R.string.metadata_match_action);
        binding.rematchTop.setText(R.string.metadata_match_action);
        binding.rematchFusion.setText(R.string.metadata_match_action);
        binding.rematch.setOnClickListener(view -> onRematchActionClicked());
        binding.rematchTop.setOnClickListener(view -> onRematchActionClicked());
        binding.rematchFusion.setOnClickListener(view -> onRematchActionClicked());
        binding.episodeTitle.setOnClickListener(view -> showManualTmdbSeasonDialog());
        binding.rematch.setOnLongClickListener(view -> { showManualTmdbSeasonDialog(); return true; });
        binding.rematchTop.setOnLongClickListener(view -> { showManualTmdbSeasonDialog(); return true; });
        binding.rematchFusion.setOnLongClickListener(view -> { showManualTmdbSeasonDialog(); return true; });
        binding.changeSource.setOnClickListener(view -> changeSource());
        binding.changeSourceDetail.setOnClickListener(view -> changeSource());
        binding.changeSource.setOnLongClickListener(view -> openGlobalSourceSearch());
        binding.changeSourceDetail.setOnLongClickListener(view -> openGlobalSourceSearch());
        binding.themeModeTop.setOnClickListener(view -> cycleThemeMode());
        binding.themeMode.setOnClickListener(view -> cycleThemeMode());
        binding.themeModeDetail.setOnClickListener(view -> cycleThemeMode());
        binding.detailMore.setOnClickListener(this::showDetailMore);
        if (Util.isMobile()) {
            binding.metadataCommentsSection.setPaddingRelative(0, binding.metadataCommentsSection.getPaddingTop(),
                    0, binding.metadataCommentsSection.getPaddingBottom());
        }
        binding.episodeReverse.setOnClickListener(view -> toggleEpisodeReverse());
        binding.episodeViewMode.setOnClickListener(view -> toggleEpisodeViewMode());
        binding.episodeFileName.setOnClickListener(view -> toggleEpisodeFileName());
        binding.episodeTitle.setOnKeyListener((view, keyCode, event) -> onDetailEpisodeToolKey(view, keyCode, event));
        binding.episodeReverse.setOnKeyListener((view, keyCode, event) -> onDetailEpisodeToolKey(view, keyCode, event));
        binding.episodeViewMode.setOnKeyListener((view, keyCode, event) -> onDetailEpisodeToolKey(view, keyCode, event));
        binding.episodeFileName.setOnKeyListener((view, keyCode, event) -> onDetailEpisodeToolKey(view, keyCode, event));
        binding.episodeTitle.setNextFocusRightId(R.id.episodeReverse);
        binding.episodeReverse.setNextFocusLeftId(R.id.episodeTitle);
        binding.episodeReverse.setNextFocusRightId(R.id.episodeFileName);
        binding.episodeFileName.setNextFocusLeftId(R.id.episodeReverse);
        binding.episodeFileName.setNextFocusRightId(R.id.episodeViewMode);
        binding.episodeViewMode.setNextFocusLeftId(R.id.episodeFileName);
        setupOverviewInteraction();
        if (Util.isMobile()) binding.headerTitle.setText("");
        else binding.headerTitle.setText(detailModeTitle());
        binding.headerTitle.setVisibility(Util.isMobile() || !modeController.isCinemaStyle() ? View.VISIBLE : View.INVISIBLE);
        binding.title.setText(getNameText());
        binding.subtitle.setText("");
        binding.sourceValue.setText(getString(R.string.detail_source_current, getKeyText()));
        binding.overviewToggle.setVisibility(View.GONE);
        binding.play.setText(R.string.detail_play_now);
        binding.keep.setText(R.string.keep);
        binding.following.setText(R.string.following);
        lightTheme = resolveLightTheme();
        updateThemeModeButtonLabels();
        binding.keepTop.setVisibility(View.GONE);
        binding.followingTop.setVisibility(View.GONE);
        binding.rematchTop.setVisibility(View.GONE);
        binding.headerBar.setVisibility(Util.isMobile() ? View.VISIBLE : View.GONE);
        updateDetailThemeButtonVisibility();
        applyDetailTemplate();
        installCardRowFocusMargin();
        initFusionPlayer();
        binding.episodeEmpty.setText(R.string.detail_source_episode_empty);
        bindInitialArtwork();
        episodeAdapter = new TmdbEpisodeAdapter(new TmdbEpisodeAdapter.Listener() {
            @Override
            public void onItemClick(Episode episode) {
                selectInlineEpisode(episode);
            }

            @Override
            public void onItemLongClick(View anchor, Episode episode, int episodeNumber, TmdbEpisode tmdbEpisode) {
                anchor.setPressed(false);
                showEpisodeMatchMenu(episode, episodeNumber, tmdbEpisode, binding.episodeContainer);
            }
        });
        episodeAdapter.setNativeEnhanced(true);
        episodeAdapter.setOnFocusChangeListener(this::onDetailEpisodeFocusChange);
        episodeAdapter.setOnKeyListener(this::onDetailEpisodeKey);
        castAdapter = new TmdbPersonAdapter(this::loadPersonDetail);
        creatorAdapter = new TmdbPersonAdapter(this::loadPersonDetail);
        episodePhotoAdapter = new TmdbPhotoAdapter(this::showPhotoDialog);
        posterAdapter = new TmdbPhotoAdapter((position, url) -> showPhotoDialog(position, url, detailTmdbPosters), true);
        relatedAdapter = new TmdbRailAdapter(this::openRelatedItem);
        relatedVideoAdapter = new TmdbVideoAdapter();
        relatedVideoAdapter.setOnItemClickListener(item -> TmdbVideoPlayback.play(this, item));
        personalTmdbAdapter = new TmdbRailAdapter(this::openRelatedItem);
        personalDoubanAdapter = new TmdbRailAdapter(this::openRelatedItem);
        personalAiAdapter = new TmdbRailAdapter(this::openRelatedItem);
        relatedAdapter.setOnItemLongClickListener(item -> onRecommendationLongClick(item, "related"));
        personalTmdbAdapter.setOnItemLongClickListener(item -> onRecommendationLongClick(item, "tmdb"));
        personalDoubanAdapter.setOnItemLongClickListener(item -> onRecommendationLongClick(item, "douban"));
        personalAiAdapter.setOnItemLongClickListener(item -> onRecommendationLongClick(item, "ai"));
        personalAiAdapter.setOnItemFocusListener(this::showAiRecommendationReason);
        castAdapter.setCinema(modeController.isCinemaStyle());
        creatorAdapter.setCinema(modeController.isCinemaStyle());
        relatedAdapter.setCinema(modeController.isCinemaStyle());
        personalTmdbAdapter.setCinema(modeController.isCinemaStyle());
        personalDoubanAdapter.setCinema(modeController.isCinemaStyle());
        personalAiAdapter.setCinema(modeController.isCinemaStyle());
        setDetailAdaptersLight(resolveLightTheme());
        updateEpisodeLayoutManager();
        binding.episodeContainer.setItemAnimator(null);
        binding.episodeContainer.setHasFixedSize(false);
        binding.episodeContainer.setNestedScrollingEnabled(false);
        binding.episodeContainer.setAdapter(episodeAdapter);
        binding.episodePhotoList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.episodePhotoList.setNestedScrollingEnabled(false);
        binding.episodePhotoList.setAdapter(episodePhotoAdapter);
        binding.posterList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.posterList.setNestedScrollingEnabled(false);
        binding.posterList.setAdapter(posterAdapter);
        binding.castList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.castList.setNestedScrollingEnabled(false);
        binding.castList.setAdapter(castAdapter);
        binding.creatorList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.creatorList.setNestedScrollingEnabled(false);
        binding.creatorList.setAdapter(creatorAdapter);
        binding.relatedList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.relatedList.setNestedScrollingEnabled(false);
        binding.relatedList.setAdapter(relatedAdapter);
        binding.relatedVideoList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.relatedVideoList.setNestedScrollingEnabled(false);
        // 相关视频卡片本体 276x156dp，焦点放大 1.04 倍后每侧横向多出约 5.5dp、纵向约 3.1dp。
        // 与 posterList 相同的既有做法：关闭自身裁剪并按四周预留内边距，保证放大后描边完整。
        binding.relatedVideoList.setClipToOutline(false);
        binding.relatedVideoList.setClipChildren(false);
        binding.relatedVideoList.setPaddingRelative(ResUtil.dp2px(8), ResUtil.dp2px(6), ResUtil.dp2px(8), ResUtil.dp2px(6));
        binding.relatedVideoList.setAdapter(relatedVideoAdapter);
        binding.personalTmdbList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.personalTmdbList.setNestedScrollingEnabled(false);
        binding.personalTmdbList.setAdapter(personalTmdbAdapter);
        binding.personalDoubanList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.personalDoubanList.setNestedScrollingEnabled(false);
        binding.personalDoubanList.setAdapter(personalDoubanAdapter);
        binding.personalAiList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        binding.personalAiList.setNestedScrollingEnabled(false);
        binding.personalAiList.setAdapter(personalAiAdapter);
        applyDetailTheme();
        // BaseActivity applies the global Material theme after initView/initEvent. Profile
        // detail owns translucent cards and backdrop surfaces, so reapply that contract
        // after the global pass instead of letting tokens.surface() force opaque cards.
        binding.root.post(this::applyDetailTheme);
    }

    /** 原源会话内核：普通（当前源）历史永远没有 payload，因此永远走原逻辑。 */
    private OriginHistoryPlayback origin() {
        if (mOrigin == null && OriginHistoryPlayback.hasPayload(getIntent())) {
            mOrigin = OriginHistoryPlayback.open(this, getIntent(), new OriginHistoryPlayback.Listener() {
                @Override public void onOriginDetail(Vod vod) { applyLoaded(vod, originBundle, originSearchItems, "", false); }
                @Override public void onOriginResult(Result result) {
                    com.github.catvod.crawler.SpiderDebug.log("origin-play", "onOriginResult hasUrl=%s parse=%s", !android.text.TextUtils.isEmpty(result.getRealUrl()), result.needParse());
                    startInlinePlayer(result);
                }
                @Override public void onOriginFallback(History item, String reason) {
                    originFallbackPending = Setting.isGlobalHistoryEnabled();
                    showOriginError("原源播放失败：" + reason + (originFallbackPending
                            ? "，将按全局历史续播设置匹配当前源" : "，全局历史续播已关闭"));
                    App.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        HistoryResumeCoordinator.fallbackToCurrent(TmdbDetailActivity.this, item, () -> {
                            originFallbackPending = false;
                            finish();
                        });
                    }, 2000);
                }
                @Override public void onOriginError(String message) { showOriginError(message); }
            });
        }
        return mOrigin;
    }

    private boolean isOriginSession() {
        return origin() != null;
    }

    /** 原源模式只搭一条原源通道：不用当前配置的 SiteApi 取详情，只补该历史的 TMDB 元数据。 */
    private void loadOriginContent() {
        int generation = ++loadGeneration;
        tmdbConfig = TmdbConfig.effectiveCurrent();
        detailTasks.submit(() -> {
            // TMDB 匹配与标准历史完全同一套解析（按原源 Vod 名称/站点等既有规则），
            // 不看历史里是否存过 tmdbId；原源只决定详情/线路/集数/取流/进度的来源。
            TmdbLoadResult result = null;
            if (isTmdbAllowedForCurrentSite()) {
                try {
                    result = loadTmdbResult();
                } catch (Throwable ignored) {
                }
            }
            TmdbLoadResult loaded = result;
            runOnAliveUi(() -> {
                if (generation != loadGeneration) return;
                originBundle = loaded == null ? null : loaded.bundle();
                originSearchItems = loaded == null ? new ArrayList<>() : loaded.searchItems();
                Vod vod = mOrigin == null ? null : mOrigin.vod();
                if (vod != null) applyLoaded(vod, originBundle, originSearchItems, "", false);
                else mOrigin.requestDetail();
            });
        });
    }

    private void showOriginError(String message) {
        if (isInlinePlayerMode()) showInlineError(message);
        else Notify.show(message);
    }

    /** 原源进度按原 cid/key 写回，绝不落成当前配置记录。 */
    private void persistOriginProgress(boolean exit) {
        if (mOrigin == null || !mOrigin.isActive()) return;
        if (history != null && !Setting.isIncognito() && service() != null && isOwner() && player() != null && !player().isEmpty()) {
            mOrigin.writeProgress(history, player().getPosition(), player().getDuration());
        }
        if (exit && isFinishing() && !isChangingConfigurations()) mOrigin.release();
    }
    private void initModeController() {
        // Phase 3: 三种模式全部接入 Controller（准备删除旧逻辑）
        DetailModeHost host = new DetailModeHost() {
            @Override
            public Context context() {
                return TmdbDetailActivity.this;
            }

            @Override
            public ViewBinding binding() {
                return binding;
            }

            @Override
            public boolean isCinemaStyle() {
                return rawCinemaMode();
            }

            @Override
            public void closeDetailFullscreenPlayer() {
                TmdbDetailActivity.this.closeDetailFullscreenPlayer();
            }

            @Override
            public void playInline() {
                TmdbDetailActivity.this.playInline();
            }

            @Override
            public void playDetailFullscreen() {
                TmdbDetailActivity.this.playDetailFullscreen();
            }

            @Override
            public void playDefaultPlayback() {
                TmdbDetailActivity.this.playDefaultPlayback();
            }
        };

        if (rawFusionMode()) {
            modeController = new FusionDetailController(host);
        } else if (rawPlayerMode()) {
            modeController = new PlayerDetailController(host);
        } else {
            modeController = new EnhancedDetailController(host);
        }

    }

    private void bindModeController() {
        modeController.bind();
        modeController.applyInitialLayout();
    }

    private void setupOverviewInteraction() {
        if (Util.isMobile()) {
            binding.overview.setOnClickListener(view -> toggleOverview());
            binding.overviewToggle.setOnClickListener(view -> toggleOverview());
            return;
        }
        binding.overview.setOnClickListener(null);
        binding.overview.setClickable(false);
        binding.overview.setFocusable(false);
        binding.overview.setFocusableInTouchMode(false);
        binding.overviewToggle.setOnClickListener(null);
        binding.overviewToggle.setClickable(false);
        binding.overviewToggle.setFocusable(false);
        binding.overviewToggle.setFocusableInTouchMode(false);
    }

    private void applySystemBarInsets() {
        if (headerBarBasePaddingTop < 0) headerBarBasePaddingTop = binding.headerBar.getPaddingTop();
        ViewCompat.setOnApplyWindowInsetsListener(binding.root, (view, insets) -> {
            int top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
            statusBarInsetTop = top;
            binding.headerBar.setPadding(
                    binding.headerBar.getPaddingLeft(),
                    headerBarBasePaddingTop + top,
                    binding.headerBar.getPaddingRight(),
                    binding.headerBar.getPaddingBottom()
            );
            if (!modeController.isCinemaStyle()) TmdbDetailLayoutUtils.setHeightDp(binding.heroSpacer, defaultHeroSpacerHeightDp());
            return insets;
        });
        ViewCompat.requestApplyInsets(binding.root);
    }

    private void applyDetailEdgeToEdge() {
        Window window = getWindow();
        if (window == null) return;
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat insets = WindowCompat.getInsetsController(window, window.getDecorView());
        boolean lightBars = lightTheme && !modeController.shouldShowInlinePlayer();
        insets.setAppearanceLightStatusBars(lightBars);
        insets.setAppearanceLightNavigationBars(lightBars);
    }

    private void initInlineLutLaunchers() {
        inlineLutDir = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
            LutStore.setUserDir(result.getData().getData(), result.getData().getFlags());
            Notify.show(R.string.lut_directory_selected);
            binding.lutQuick.refreshList();
            if (pendingInlineLutImport) {
                pendingInlineLutImport = false;
                chooseInlineLutFile();
            }
        });

        inlineLutFile = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
            String path = FileChooser.getPathFromUri(result.getData().getData());
            if (TextUtils.isEmpty(path)) {
                Notify.show(R.string.lut_import_failed);
                return;
            }
            detailTasks.submit(() -> {
                try {
                    LutPreset preset = LutStore.importFile(path);
                    App.post(() -> {
                        Notify.show(R.string.lut_imported);
                        binding.lutQuick.selectImported(preset, player(), binding.exo, this::onInlineLutChanged);
                    });
                } catch (Exception e) {
                    if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "import failed path=%s error=%s", path, e.getMessage());
                    App.post(() -> Notify.show(Notify.getError(R.string.lut_import_failed, e)));
                }
            });
        });
    }

    private void initFusionPlayer() {
        initInlineLutLaunchers();
        inlinePlayerUi = new VodPlayerUiController(new VodPlayerUiHost() {
            @Override
            public PlayerManager player() {
                return service() == null ? null : TmdbDetailActivity.this.player();
            }

            @Override
            public String osdTitle() {
                return getInlineOsdTitle();
            }

            @Override
            public boolean suppressPersistentOsd() {
                // 统一使用 OSD 系统，不再使用独立的 playerDisplay* 面板
                return false;
            }

            @Override
            public boolean isFullscreen() {
                // 详情页内嵌小窗只有在用户点了小窗全屏之后才算全屏；媒体信息徽标只在全屏出现
                return inlineFullscreen;
            }

            @Override
            public void showDanmakuDialog() {
                showInlineDanmaku();
            }

            @Override
            public void showPlayerInfoDialog() {
                showInlinePlayerInfo();
            }

            @Override
            public void onDanmakuStateChanged(boolean show) {
                setInlineDanmakuIcon(show);
            }

            @Override
            public void playPrevious() {
                TmdbDetailActivity.this.checkInlinePrev();
            }

            @Override
            public void playNext() {
                TmdbDetailActivity.this.checkInlineNext();
            }

            @Override
            public void showQuality() {
                TmdbDetailActivity.this.showInlineQuality();
            }

            @Override
            public void cycleParse() {
                TmdbDetailActivity.this.cycleInlineParse();
            }

            @Override
            public void changeSpeed() {
                TmdbDetailActivity.this.changeInlineSpeed();
            }

            @Override
            public boolean resetSpeed() {
                return TmdbDetailActivity.this.resetInlineSpeed();
            }

            @Override
            public void cycleScale() {
                TmdbDetailActivity.this.cycleInlineScale();
            }

            @Override
            public void showLut() {
                TmdbDetailActivity.this.onInlineLut();
            }

            @Override
            public void refreshPlayback() {
                TmdbDetailActivity.this.refreshInlinePlayback();
            }

            @Override
            public void changeSource() {
                TmdbDetailActivity.this.changeSource();
            }

            @Override
            public boolean openSourceSearch() {
                return TmdbDetailActivity.this.openGlobalSourceSearch();
            }

            @Override
            public void toggleRepeat() {
                TmdbDetailActivity.this.toggleInlineRepeat();
            }

            @Override
            public void showDisplay() {
                TmdbDetailActivity.this.showInlineDisplay();
            }

            @Override
            public void toggleDecode() {
                TmdbDetailActivity.this.toggleInlineDecode();
            }

            @Override
            public void togglePlayParams() {
                TmdbDetailActivity.this.toggleInlinePlayParams();
            }

            @Override
            public void showCodecCapability() {
                TmdbDetailActivity.this.showInlineCodecCapability();
            }

            @Override
            public void showTrack(View view) {
                TmdbDetailActivity.this.showInlineTrack(view);
            }

            @Override
            public boolean showSubtitle() {
                return TmdbDetailActivity.this.showInlineSubtitle();
            }

            @Override
            public void setOpeningFromPosition() {
                TmdbDetailActivity.this.setInlineOpeningFromPosition();
            }

            @Override
            public boolean resetOpening() {
                return TmdbDetailActivity.this.resetInlineOpening();
            }

            @Override
            public void setEndingFromPosition() {
                TmdbDetailActivity.this.setInlineEndingFromPosition();
            }

            @Override
            public boolean resetEnding() {
                return TmdbDetailActivity.this.resetInlineEnding();
            }

            @Override
            public void toggleDanmaku() {
                TmdbDetailActivity.this.toggleInlineDanmaku();
            }

            @Override
            public boolean onDanmakuLongClick() {
                return TmdbDetailActivity.this.onPlayerDanmakuLongClick();
            }

            @Override
            public void showChapter() {
                TmdbDetailActivity.this.showInlineTitle();
            }

            @Override
            public boolean showPlayerChoice() {
                return TmdbDetailActivity.this.showInlinePlayerChoice();
            }

            @Override
            public void showEpisodes() {
                TmdbDetailActivity.this.showInlineEpisodes();
            }

            @Override
            public void toggleFullscreen() {
                TmdbDetailActivity.this.toggleInlineFullscreen();
            }

            @Override
            public void cast() {
                TmdbDetailActivity.this.onInlineCast();
            }

            @Override
            public void showMediaInfo() {
                TmdbDetailActivity.this.onInlineInfo();
            }

            @Override
            public boolean onControlsTouch(View view, MotionEvent event) {
                return TmdbDetailActivity.this.onInlineControlTouch(view, event);
            }
        }, VodPlayerChrome.fromTmdbDetail(binding), this);
        inlineControlController = inlinePlayerUi.controlController();
        inlinePiP = inlinePlayerUi.pip();
        inlineClock = inlinePlayerUi.clock();
        inlineOsd = inlinePlayerUi.osd();
        inlineGestureDetector = PlayerGesture.create(this, binding.playerPanel, this);
        setupPlayerPanelFocusLayer();
        binding.playerPanel.setOnTouchListener(this::onInlineTouch);
        binding.playerPanel.setOnKeyListener(this::onInlinePanelKey);
        binding.playerPanel.setOnFocusChangeListener((view, focused) -> updatePlayerPanelFocus());
        binding.playerPanel.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (!inlinePiPSourceFrozen) updateInlinePiPSource(view);
            syncInlinePlayerToSpacer();
        });
        setupInlinePlayerSpacerSync();
        setupInlineControlFocus();
        setupInlineFocusNavigation();
        binding.playerAdFeedback.setOnClickListener(guarded(this::onInlineAdFeedback));
        binding.playerMultiThreadProxy.setOnClickListener(guarded(this::showInlineMultiThreadProxy));
        binding.playerSearch.setOnClickListener(view -> openInlineSourceSearch());
        binding.playerSearch.setOnLongClickListener(view -> openGlobalSourceSearch());
        inlinePlayerUi.bindInlineActions();
        setupMobileInlineControl();
        setupInlineCustomButtons();
        hideInlineControls();
        updateInlineButtons(false);
        focusInlinePlayerPanel();
    }

    private void setupMobileInlineControl() {
        if (!Util.isMobile()) {
            binding.detailControlHost.setVisibility(View.GONE);
            return;
        }
        inflateMobileInlineControl();
        binding.playerControls.setVisibility(View.GONE);
        detailControlView(R.id.back, View.class).setOnClickListener(view -> onInlineBack());
        detailControlView(R.id.play, View.class).setOnClickListener(guarded(this::toggleInlinePlayback));
        detailControlView(R.id.prev, View.class).setOnClickListener(view -> checkInlinePrev());
        detailControlView(R.id.next, View.class).setOnClickListener(view -> checkInlineNext());
        detailControlView(R.id.fullscreen, View.class).setOnClickListener(guarded(this::toggleInlineFullscreen));
        detailControlView(R.id.cast, View.class).setOnClickListener(guarded(this::onInlineCast));
        detailControlView(R.id.info, View.class).setOnClickListener(guarded(this::onInlineInfo));
        detailControlView(R.id.keep, View.class).setOnClickListener(view -> onKeep());
        detailControlView(R.id.nightMode, View.class).setOnClickListener(guarded(this::toggleNightMode));
        detailControlView(R.id.setting, View.class).setOnClickListener(guarded(this::showInlineControlDialog));
        detailControlView(R.id.danmaku, View.class).setOnClickListener(guarded(this::toggleInlineDanmaku));
        detailControlView(R.id.lock, View.class).setOnClickListener(guarded(this::toggleInlineLock));
        detailControlView(R.id.rotate, View.class).setOnClickListener(guarded(this::rotateInlineFullscreen));
        detailControlView(R.id.pip, View.class).setOnClickListener(guarded(() -> enterInlinePiP(true)));
        detailActionView(R.id.change2, View.class).setOnClickListener(view -> changeSource());
        detailActionView(R.id.search, View.class).setOnClickListener(view -> openInlineSourceSearch());
        detailActionView(R.id.search, View.class).setOnLongClickListener(view -> openGlobalSourceSearch());
        detailActionView(R.id.actionFullscreen, View.class).setOnClickListener(guarded(this::toggleInlineFullscreen));
        detailActionView(R.id.player, View.class).setOnClickListener(guarded(this::showInlinePlayerChoice));
        detailActionView(R.id.player, View.class).setOnLongClickListener(view -> showInlinePlayerChoice());
        detailActionView(R.id.decode, View.class).setOnClickListener(guarded(this::toggleInlineDecode));
        detailActionView(R.id.playParams, View.class).setOnClickListener(guarded(this::toggleInlinePlayParams));
        detailActionView(R.id.multiThreadProxy, View.class).setOnClickListener(guarded(this::showInlineMultiThreadProxy));
        detailActionView(R.id.codecCapability, View.class).setOnClickListener(guarded(this::showInlineCodecCapability));
        detailActionView(R.id.lut, View.class).setOnClickListener(guarded(this::onInlineLut));
        detailActionView(R.id.speed, View.class).setOnClickListener(guarded(this::changeInlineSpeed));
        detailActionView(R.id.speed, View.class).setOnLongClickListener(view -> resetInlineSpeed());
        detailActionView(R.id.scale, View.class).setOnClickListener(guarded(this::cycleInlineScale));
        detailActionView(R.id.actionQuality, View.class).setOnClickListener(guarded(this::showInlineQuality));
        detailActionView(R.id.reset, View.class).setOnClickListener(guarded(this::refreshInlinePlayback));
        detailActionView(R.id.repeat, View.class).setOnClickListener(guarded(this::toggleInlineRepeat));
        detailActionView(R.id.text, View.class).setOnClickListener(guardedView(this::showInlineTrack));
        detailActionView(R.id.text, View.class).setOnLongClickListener(view -> showInlineSubtitle());
        detailActionView(R.id.audio, View.class).setOnClickListener(guardedView(this::showInlineTrack));
        detailActionView(R.id.video, View.class).setOnClickListener(guardedView(this::showInlineTrack));
        detailActionView(R.id.opening, View.class).setOnClickListener(guarded(this::setInlineOpeningFromPosition));
        detailActionView(R.id.opening, View.class).setOnLongClickListener(view -> resetInlineOpening());
        detailActionView(R.id.ending, View.class).setOnClickListener(guarded(this::setInlineEndingFromPosition));
        detailActionView(R.id.ending, View.class).setOnLongClickListener(view -> resetInlineEnding());
        detailActionView(R.id.danmaku, View.class).setOnClickListener(guarded(this::showInlineDanmaku));
        detailActionView(R.id.adFeedback, View.class).setOnClickListener(guarded(this::onInlineAdFeedback));
        detailActionView(R.id.chapter, View.class).setOnClickListener(guarded(this::showInlineTitle));
        detailActionView(R.id.episodes, View.class).setOnClickListener(guarded(this::showInlineEpisodes));
        setupMobileInlineParse();
        detailControlRoot.setOnTouchListener(this::onInlineControlTouch);
        mNightModeLevel = PlayerSetting.getNightModeLevel();
        setNightMode();
    }

    private void setupMobileInlineParse() {
        RecyclerView parse = detailControlView(R.id.parse, RecyclerView.class);
        parse.setHasFixedSize(true);
        parse.setItemAnimator(null);
        parse.setAdapter(inlineParseAdapter = new InlineParseAdapter());
    }

    /**
     * 影视原生模式和详情页使用不同的控制条。原生模式会在 VideoActivity
     * 中创建 scripts 按钮，详情页此前只绑定了内置按钮，因此沉浸融合模式
     * 虽然 MPV 已加载脚本桥接文件，却没有任何入口发送 script-message。
     */
    private void setupInlineCustomButtons() {
        if (inlineCustomButtonsInitialized) return;
        inlineCustomButtonsInitialized = true;
        List<MpvConfigStore.CustomButton> buttons = MpvConfigStore.customButtons();
        if (buttons.isEmpty()) return;

        ViewGroup playerActions = (ViewGroup) binding.playerActionRow.getChildAt(0);
        ViewGroup mobileActions = Util.isMobile() && detailActionRoot != null
                ? detailActionRoot.findViewById(R.id.container) : null;
        for (MpvConfigStore.CustomButton button : buttons) {
            if (button == null || !button.enabled) continue;
            addInlineCustomButton(playerActions, button);
            if (mobileActions != null) addInlineCustomButton(mobileActions, button);
        }
        setupInlineCustomButtonFocus();
        updateInlineCustomButtonVisibility();
    }

    private void addInlineCustomButton(ViewGroup container, MpvConfigStore.CustomButton button) {
        TextView view = new TextView(this);
        view.setId(View.generateViewId());
        view.setTextSize(13);
        view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(ResUtil.dp2px(40));
        view.setMinWidth(ResUtil.dp2px(56));
        view.setPadding(ResUtil.dp2px(8), ResUtil.dp2px(4), ResUtil.dp2px(8), ResUtil.dp2px(4));
        view.setBackgroundResource(R.drawable.selector_control_sheet_button);
        view.setText(button.title);
        view.setSingleLine(true);
        view.setMaxWidth(ResUtil.dp2px(144));
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setContentDescription(button.title);
        view.setOnClickListener(item -> dispatchInlineCustomButton(item, button.id, false));
        view.setOnLongClickListener(item -> {
            dispatchInlineCustomButton(item, button.id, true);
            return true;
        });
        view.setFocusable(true);
        if (Util.isLeanback()) view.setFocusableInTouchMode(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(40));
        params.setMargins(ResUtil.dp2px(4), ResUtil.dp2px(2), ResUtil.dp2px(4), ResUtil.dp2px(2));
        container.addView(view, params);
        inlineCustomActionViews.add(view);
    }

    private void dispatchInlineCustomButton(View view, String id, boolean longPress) {
        if (service() == null || player() == null || !player().isMpv()) return;
        if (player().sendMpvCustomButton(id, longPress)) view.setSelected(!view.isSelected());
        setInlineHideCallback();
    }

    private void updateInlineCustomButtonVisibility() {
        boolean visible = service() != null && player() != null
                && !player().isEmpty() && player().isMpv();
        for (View view : inlineCustomActionViews) view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /**
     * 自定义按钮不属于 PlayerButtonSetting 的固定按钮集合，不能依赖固定按钮的焦点链。
     * 否则 TV 端最后一个内置按钮的右焦点仍然是 NO_ID，动态追加的按钮无法用方向键到达。
     */
    private void setupInlineCustomButtonFocus() {
        if (Util.isMobile()) return;
        ViewGroup container = (ViewGroup) binding.playerActionRow.getChildAt(0);
        List<View> focusable = new ArrayList<>();
        for (int i = 0; i < container.getChildCount(); i++) {
            View view = container.getChildAt(i);
            if (view.getVisibility() == View.VISIBLE && view.isEnabled() && view.isFocusable()) focusable.add(view);
        }
        for (int i = 0; i < focusable.size(); i++) {
            View current = focusable.get(i);
            View previous = focusable.get(i == 0 ? focusable.size() - 1 : i - 1);
            View next = focusable.get(i == focusable.size() - 1 ? 0 : i + 1);
            current.setNextFocusLeftId(previous.getId());
            current.setNextFocusRightId(next.getId());
            current.setNextFocusUpId(current.getId());
        }
    }

    private void inflateMobileInlineControl() {
        if (!Util.isMobile() || detailControlRoot != null) return;
        detailControlRoot = getLayoutInflater().inflate(R.layout.view_control_vod_tmdb, binding.detailControlHost, false);
        binding.detailControlHost.removeAllViews();
        binding.detailControlHost.addView(detailControlRoot);
        detailActionRoot = detailControlRoot.findViewById(R.id.action);
        detailActionParent = (ViewGroup) detailActionRoot.getParent();
        detailActionLayoutParams = detailActionRoot.getLayoutParams();
        detailActionIndex = detailActionParent.indexOfChild(detailActionRoot);
    }

    private <T extends View> T detailControlView(int id, Class<T> type) {
        return type.cast(detailControlRoot.findViewById(id));
    }

    private <T extends View> T detailActionView(int id, Class<T> type) {
        return type.cast(detailActionRoot.findViewById(id));
    }

    private View inlineControlsView() {
        return Util.isMobile() ? binding.detailControlHost : binding.playerControls;
    }

    private CustomSeekView inlineSeek() {
        return Util.isMobile() && detailControlRoot != null ? detailControlView(R.id.seek, CustomSeekView.class) : binding.seek;
    }

    private void setupInlineFocusNavigation() {
        if (Util.isMobile()) return;
        binding.playerPanelSpacer.setFocusable(true);
        binding.playerPanelSpacer.setFocusableInTouchMode(false);
        View timeBar = inlineSeek().findViewById(R.id.timeBar);
        if (timeBar != null) {
            timeBar.setNextFocusUpId(R.id.playerNext);
            timeBar.setNextFocusRightId(R.id.timeBar);
        }
        binding.playerNext.setNextFocusDownId(R.id.timeBar);
        binding.playerFullscreenAction.setNextFocusDownId(R.id.timeBar);
        // 手动构建横向焦点链（按照布局顺序）
        setupHorizontalFocusChain();
        // 为所有控制栏按钮设置 nextFocusUp 指向自己，防止向上键导致焦点丢失
        binding.playerFullscreenAction.setNextFocusUpId(R.id.playerFullscreenAction);
        binding.playerNext.setNextFocusUpId(R.id.playerNext);
        binding.playerPrev.setNextFocusUpId(R.id.playerPrev);
        binding.playerEpisodes.setNextFocusUpId(R.id.playerEpisodes);
        binding.playerRefresh.setNextFocusUpId(R.id.playerRefresh);
        binding.playerChangeSource.setNextFocusUpId(R.id.playerChangeSource);
        binding.playerSearch.setNextFocusUpId(R.id.playerSearch);
        binding.playerExternal.setNextFocusUpId(R.id.playerExternal);
        binding.playerDecode.setNextFocusUpId(R.id.playerDecode);
        binding.playerPlayParams.setNextFocusUpId(R.id.playerPlayParams);
        binding.playerMultiThreadProxy.setNextFocusUpId(R.id.playerMultiThreadProxy);
        binding.playerCodecCapability.setNextFocusUpId(R.id.playerCodecCapability);
        binding.playerSpeed.setNextFocusUpId(R.id.playerSpeed);
        binding.playerScale.setNextFocusUpId(R.id.playerScale);
        binding.playerLut.setNextFocusUpId(R.id.playerLut);
        binding.playerQuality.setNextFocusUpId(R.id.playerQuality);
        binding.playerParse.setNextFocusUpId(R.id.playerParse);
        binding.playerTextTrack.setNextFocusUpId(R.id.playerTextTrack);
        binding.playerAudioTrack.setNextFocusUpId(R.id.playerAudioTrack);
        binding.playerVideoTrack.setNextFocusUpId(R.id.playerVideoTrack);
        binding.playerOpening.setNextFocusUpId(R.id.playerOpening);
        binding.playerEnding.setNextFocusUpId(R.id.playerEnding);
        binding.playerDanmaku.setNextFocusUpId(R.id.playerDanmaku);
        binding.playerChapter.setNextFocusUpId(R.id.playerChapter);
        binding.playerDisplay.setNextFocusUpId(R.id.playerDisplay);
        binding.playerRepeat.setNextFocusUpId(R.id.playerRepeat);

        // playerPanelSpacer 作为焦点桥梁：获得焦点时立即转给 playerPanel
        binding.playerPanelSpacer.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && !inlineFullscreen) binding.playerPanel.requestFocus();
        });
    }

    private void setupHorizontalFocusChain() {
        // 按钮顺序：Next → Prev → Episodes → Refresh → ChangeSource → Fullscreen →
        // External → Decode → PlayParams → Speed → Scale → Quality → Lut → Parse →
        // TextTrack → AudioTrack → VideoTrack → Opening → Ending → Danmaku → AdFeedback →
        // Chapter → Display → Repeat

        View[] buttons = {
            binding.playerNext, binding.playerPrev, binding.playerEpisodes,
            binding.playerRefresh, binding.playerChangeSource, binding.playerSearch, binding.playerFullscreenAction,
            binding.playerExternal, binding.playerDecode, binding.playerPlayParams,
            binding.playerMultiThreadProxy, binding.playerCodecCapability,
            binding.playerSpeed, binding.playerScale, binding.playerQuality,
            binding.playerLut, binding.playerParse, binding.playerTextTrack,
            binding.playerAudioTrack, binding.playerVideoTrack, binding.playerOpening,
            binding.playerEnding, binding.playerDanmaku, binding.playerAdFeedback,
            binding.playerChapter,
            binding.playerDisplay, binding.playerRepeat
        };

        for (int i = 0; i < buttons.length; i++) {
            if (buttons[i] == null) continue;

            // 设置左焦点（指向前一个按钮）
            if (i > 0) {
                int leftId = buttons[i - 1].getId();
                buttons[i].setNextFocusLeftId(leftId);
            } else {
                // 第一个按钮左边没有按钮，设置为NO_ID
                buttons[i].setNextFocusLeftId(View.NO_ID);
            }

            // 设置右焦点（指向下一个按钮）
            if (i < buttons.length - 1) {
                int rightId = buttons[i + 1].getId();
                buttons[i].setNextFocusRightId(rightId);
            } else {
                // 最后一个按钮右边没有按钮，设置为NO_ID
                buttons[i].setNextFocusRightId(View.NO_ID);
            }
        }
    }

    private void setupInlineControlFocus() {
        setupInlineControl(binding.playerCast);
        setupInlineControl(binding.playerInfo);
        setupInlineControl(binding.playerFullscreenAction);
        setupInlineControl(binding.playerPrev);
        setupInlineControl(binding.playerNext);
        setupInlineControl(binding.playerExternal);
        setupInlineControl(binding.playerDecode);
        setupInlineControl(binding.playerPlayParams);
        setupInlineControl(binding.playerMultiThreadProxy);
        setupInlineControl(binding.playerCodecCapability);
        setupInlineControl(binding.playerSpeed);
        setupInlineControl(binding.playerScale);
        setupInlineControl(binding.playerLut);
        setupInlineControl(binding.playerRefresh);
        setupInlineControl(binding.playerChangeSource);
        setupInlineControl(binding.playerSearch);
        setupInlineControl(binding.playerRepeat);
        setupInlineControl(binding.playerDisplay);
        setupInlineControl(binding.playerQuality);
        setupInlineControl(binding.playerParse);
        setupInlineControl(binding.playerTextTrack);
        setupInlineControl(binding.playerAudioTrack);
        setupInlineControl(binding.playerVideoTrack);
        setupInlineControl(binding.playerOpening);
        setupInlineControl(binding.playerEnding);
        setupInlineControl(binding.playerDanmakuToggle);
        setupInlineControl(binding.playerDanmaku);
        setupInlineControl(binding.playerChapter);
        setupInlineControl(binding.playerEpisodes);
        setupInlineControlColors();
    }

    private void setupInlineControlColors() {
        // 设置所有控制按钮的默认文字颜色为白色
        int white = 0xFFFFFFFF;
        binding.playerNext.setTextColor(white);
        binding.playerPrev.setTextColor(white);
        binding.playerEpisodes.setTextColor(white);
        binding.playerRefresh.setTextColor(white);
        binding.playerChangeSource.setTextColor(white);
        binding.playerSearch.setTextColor(white);
        binding.playerFullscreenAction.setTextColor(white);
        binding.playerExternal.setTextColor(white);
        binding.playerDecode.setTextColor(white);
        binding.playerPlayParams.setTextColor(white);
        binding.playerMultiThreadProxy.setTextColor(white);
        binding.playerCodecCapability.setTextColor(white);
        binding.playerSpeed.setTextColor(white);
        binding.playerScale.setTextColor(white);
        binding.playerLut.setTextColor(white);
        binding.playerRepeat.setTextColor(white);
        binding.playerDisplay.setTextColor(white);
        binding.playerQuality.setTextColor(white);
        binding.playerParse.setTextColor(white);
        binding.playerTextTrack.setTextColor(white);
        binding.playerAudioTrack.setTextColor(white);
        binding.playerVideoTrack.setTextColor(white);
        binding.playerOpening.setTextColor(white);
        binding.playerEnding.setTextColor(white);
        // playerDanmakuToggle和playerDanmaku是ImageView，不设置textColor
    }

    private void setupInlineControl(View view) {
        view.setClickable(true);
        view.setFocusable(true);
        view.setOnFocusChangeListener((control, focused) -> {
            if (focused) inlineControlFocus = control;
            updatePlayerPanelFocus();
        });
        // 遥控以外的输入（鼠标/触摸点击）不会移动焦点：只靠上面的焦点监听时，
        // 用户点过的按钮不会被记住，再唤出控制栏就只能落到默认候选按钮上。
        // 返回 false 保证不吞事件，原有点击链路不受影响。
        if (!Util.isMobile()) {
            view.setOnTouchListener((control, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) inlineControlFocus = control;
                return false;
            });
        }
    }

    private boolean hasFocusedChild(View view) {
        if (view == null) return false;
        if (view.hasFocus()) return true;
        if (!(view instanceof ViewGroup group)) return false;
        for (int i = 0; i < group.getChildCount(); i++) if (hasFocusedChild(group.getChildAt(i))) return true;
        return false;
    }

    private boolean onInlineTouch(View view, MotionEvent event) {
        // 封面模式：播放器不在跑，手势表没有意义；抬手当一次「点开小窗」。
        if (inlineCoverMode) {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) openReaderFromCover();
            return true;
        }
        if (!isInlinePlayerMode() || inlineGestureDetector == null) return false;
        inlineGestureDetector.onTouchEvent(event);
        return true;
    }

    @Override
    public void onSeeking(long time) {
        if (!isInlinePlayerMode() || service() == null || player() == null || player().isEmpty()) return;
        inlinePauseInfo = false;
        binding.gestureAction.setImageResource(time > 0 ? R.drawable.ic_widget_forward : R.drawable.ic_widget_rewind);
        binding.gestureTime.setText(player().getPositionTime(time));
        binding.gestureDuration.setText(player().getDurationTime());
        binding.gestureSeek.setVisibility(View.VISIBLE);
        hideInlineControls();
        updateInlineDisplayPanel();
    }

    private void showInlinePauseInfo() {
        inlinePauseInfo = true;
        binding.gestureAction.setImageResource(R.drawable.ic_widget_play);
        binding.gestureTime.setText(player().getPositionTime(0));
        binding.gestureDuration.setText(player().getDurationTime());
        binding.gestureSeek.setVisibility(View.VISIBLE);
        binding.gestureSeek.bringToFront();
        updateInlineDisplayPanel();
    }

    private void syncInlinePauseInfo(boolean playing) {
        if (binding == null) return;
        if (shouldShowInlinePauseInfo(playing)) showInlinePauseInfo();
        else hideInlinePauseInfo();
    }

    private boolean shouldShowInlinePauseInfo(boolean playing) {
        return Util.isLeanback()
                && inlineFullscreen
                && inlineStarted
                && isInlinePlayerMode()
                && service() != null
                && player() != null
                && !player().isEmpty()
                && !playing
                && isPaused();
    }

    private void hideInlinePauseInfo() {
        inlinePauseInfo = false;
        binding.gestureSeek.setVisibility(View.GONE);
        updateInlineDisplayPanel();
    }

    @Override
    public void onSeekEnd(long time) {
        if (!isInlinePlayerMode() || controller() == null || service() == null || player() == null || player().isEmpty()) return;
        seekTo(time);
    }

    @Override
    public void onSpeedUp() {
        if (!isInlinePlayerMode() || service() == null || player() == null || player().isEmpty() || !player().isPlaying()) return;
        inlineGestureSpeed = player().getSpeed();
        binding.gestureSpeed.setVisibility(View.VISIBLE);
        binding.gestureSpeed.startAnimation(ResUtil.getAnim(R.anim.forward));
        setInlineSpeed(PlayerSetting.getSpeed());
        hideInlineControls();
    }

    @Override
    public void onSpeedEnd() {
        binding.gestureSpeed.clearAnimation();
        if (!isInlinePlayerMode() || service() == null || player() == null || player().isEmpty()) return;
        float speed = history == null ? inlineGestureSpeed : getInlinePlaybackSpeed();
        setInlineSpeed(speed);
    }

    @Override
    public void onBright(int progress) {
        binding.gestureBright.setVisibility(View.VISIBLE);
        binding.gestureBrightProgress.setProgress(progress);
        if (progress < 35) binding.gestureBrightIcon.setImageResource(R.drawable.ic_widget_bright_low);
        else if (progress < 70) binding.gestureBrightIcon.setImageResource(R.drawable.ic_widget_bright_medium);
        else binding.gestureBrightIcon.setImageResource(R.drawable.ic_widget_bright_high);
    }

    private void toggleNightMode() {
        mNightModeLevel = (mNightModeLevel + 1) % 4;
        PlayerSetting.putNightModeLevel(mNightModeLevel);
        setNightMode();
    }

    private void setNightMode() {
        if (binding == null || binding.playerPanel == null) return;
        if (detailControlRoot != null) {
            ImageView nightIcon = detailControlView(R.id.nightMode, ImageView.class);
            if (nightIcon != null) {
                switch (mNightModeLevel) {
                    case PlayerSetting.NIGHT_MODE_OFF:
                        nightIcon.setImageResource(R.drawable.ic_control_night_mode_off);
                        break;
                    case PlayerSetting.NIGHT_MODE_LOW:
                        nightIcon.setImageResource(R.drawable.ic_control_night_mode_low);
                        break;
                    case PlayerSetting.NIGHT_MODE_MEDIUM:
                        nightIcon.setImageResource(R.drawable.ic_control_night_mode_medium);
                        break;
                    case PlayerSetting.NIGHT_MODE_HIGH:
                        nightIcon.setImageResource(R.drawable.ic_control_night_mode_high);
                        break;
                }
            }
        }
        if (mNightModeLevel == PlayerSetting.NIGHT_MODE_OFF) {
            if (mNightModeOverlay != null) {
                binding.playerPanel.removeView(mNightModeOverlay);
                mNightModeOverlay = null;
            }
            return;
        }
        if (mNightModeOverlay == null) {
            mNightModeOverlay = new View(this);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            );
            mNightModeOverlay.setLayoutParams(params);
            mNightModeOverlay.setClickable(false);
            mNightModeOverlay.setFocusable(false);
            binding.playerPanel.addView(mNightModeOverlay);
        }
        int alpha = switch (mNightModeLevel) {
            case PlayerSetting.NIGHT_MODE_LOW -> (int) (255 * 0.3f);
            case PlayerSetting.NIGHT_MODE_MEDIUM -> (int) (255 * 0.5f);
            case PlayerSetting.NIGHT_MODE_HIGH -> (int) (255 * 0.7f);
            default -> 0;
        };
        mNightModeOverlay.setBackgroundColor(Color.argb(alpha, 0, 0, 0));
    }

    @Override
    public void onVolume(int progress) {
        binding.gestureVolume.setVisibility(View.VISIBLE);
        binding.gestureVolumeProgress.setProgress(progress);
        if (progress < 35) binding.gestureVolumeIcon.setImageResource(R.drawable.ic_widget_volume_low);
        else if (progress < 70) binding.gestureVolumeIcon.setImageResource(R.drawable.ic_widget_volume_medium);
        else binding.gestureVolumeIcon.setImageResource(R.drawable.ic_widget_volume_high);
    }

    @Override
    public void onFlingUp() {
        if (!inlineStarted || !isInlinePlayerMode() || service() == null || player() == null || player().isEmpty() || selectedFlag == null || selectedFlag.getEpisodes() == null) return;
        if (selectedFlag.getEpisodes().size() == 1) refreshInlinePlayback();
        else checkInlineNext();
    }

    @Override
    public void onFlingDown() {
        if (!inlineStarted || !isInlinePlayerMode() || service() == null || player() == null || player().isEmpty() || selectedFlag == null || selectedFlag.getEpisodes() == null) return;
        if (selectedFlag.getEpisodes().size() == 1) refreshInlinePlayback();
        else checkInlinePrev();
    }

    @Override
    public void onSingleTap() {
        toggleInlineControls();
    }

    @Override
    public void onDoubleTap() {
        if (isLock()) {
            showInlineControls(true, false);
        } else if (!inlineFullscreen) {
            enterInlineFullscreen();
        } else if (inlineStarted) {
            toggleInlinePlayback();
        } else {
            toggleInlineControls();
        }
    }

    @Override
    public void onTouchEnd() {
        if (inlinePauseInfo) {
            hideInlineTransientGestureViews();
            binding.gestureSeek.setVisibility(View.VISIBLE);
            binding.gestureSeek.bringToFront();
            return;
        }
        hideInlineGestureOverlays();
    }

    private void hideInlineGestureOverlays() {
        if (binding == null) return;
        inlinePauseInfo = false;
        hideInlineGestureViews();
        updateInlineDisplayPanel();
    }

    private void hideInlineGestureViews() {
        binding.gestureSeek.setVisibility(View.GONE);
        hideInlineTransientGestureViews();
    }

    private void hideInlineTransientGestureViews() {
        binding.gestureSpeed.setVisibility(View.GONE);
        binding.gestureBright.setVisibility(View.GONE);
        binding.gestureVolume.setVisibility(View.GONE);
    }

    private boolean onInlineControlTouch(View view, MotionEvent event) {
        if (isInlineControlsVisible()) touchInlineControls();
        // 控制层显示时空白区域不会稳定冒泡到 playerPanel，直接继续播放器手势序列。
        return onInlineTouch(view, event);
    }

    private boolean onInlinePanelKey(View view, int keyCode, KeyEvent event) {
        if (!KeyUtil.isEnterKey(event)) return false;
        if (KeyUtil.isActionUp(event)) onInlinePanelConfirm();
        return true;
    }

    private void onInlinePanelConfirm() {
        if (openReaderFromCover()) return;
        if (!isInlinePlayerMode()) return;
        if (isLock() && inlineFullscreen) {
            showInlineControls(true, false);
        } else if (isInlineControlsVisible()) {
            hideInlineControls();
        } else if (!inlineFullscreen) {
            enterInlineFullscreenOrShowControlsOnConfirm();
        } else {
            showInlineControls(true);
        }
    }

    private void enterInlineFullscreenOrShowControlsOnConfirm() {
        if (Util.isLeanback() && canEnterInlineFullscreenOnConfirm()) {
            enterInlineFullscreen();
            return;
        }
        showInlineControls(true);
    }

    private boolean canEnterInlineFullscreenOnConfirm() {
        return !inlineFullscreen && !inlinePiPLayout && !isInPictureInPictureMode();
    }

    private void cycleThemeMode() {
        detailThemeMode = Setting.nextTmdbDetailTheme(detailThemeMode);
        Setting.putTmdbDetailTheme(detailThemeMode);
        applyDetailTheme();
        refreshDetailThemeDynamicViews();
    }

    private void applyDetailTheme() {
        lightTheme = resolveLightTheme();
        applyDetailEdgeToEdge();
        ThemeColors colors = currentThemeColors();
        applyBackdropSurface(colors);
        binding.backdropFill.setAlpha(backdropSlideAlpha());
        binding.backdrop.setAlpha(backdropSlideAlpha());
        binding.backdropShade.setBackground(modeController.isCinemaStyle() ? cinemaBackdropShade() : TmdbDetailLayoutUtils.colorDrawable(colors.backdropShade));
        setCard(binding.contentPanel, colors.panel, colors.line);
        setPlayerCard(colors);
        setCard(binding.tmdbPanel, colors.panel, colors.line);
        applyTemplateCardChrome(colors);
        tintTextTree(binding.getRoot(), colors);
        styleDetailRatingChips();
        setDetailActionButton(binding.keep, colors);
        setDetailActionButton(binding.keepTop, colors);
        setDetailActionButton(binding.keepFusion, colors);
        setDetailActionButton(binding.following, colors);
        setDetailActionButton(binding.followingTop, colors);
        setDetailActionButton(binding.followingFusion, colors);
        setDetailActionButton(binding.rematch, colors);
        setDetailActionButton(binding.rematchTop, colors);
        setDetailActionButton(binding.rematchFusion, colors);
        binding.metadataCommentsSection.setTextColors(colors.primary, colors.secondary);
        setDetailActionButton(binding.changeSource, colors);
        setDetailActionButton(binding.changeSourceDetail, colors);
        setDetailActionButton(binding.themeModeTop, colors);
        setDetailActionButton(binding.themeMode, colors);
        setDetailActionButton(binding.themeModeDetail, colors);
        setDetailActionButton(binding.detailMore, colors);
        setEpisodeTitleButton(binding.episodeTitle, colors);
        setEpisodeToolButton(binding.episodeReverse, colors);
        setEpisodeToolButton(binding.episodeViewMode, colors);
        setEpisodeToolButton(binding.episodeFileName, colors);
        setButton(binding.play, colors.play, colors.play, 0xFFFFFFFF);
        binding.headerTitle.setTextColor(colors.primary);
        binding.title.setTextColor(colors.primary);
        binding.subtitle.setTextColor(colors.secondary);
        binding.overview.setTextColor(colors.body);
        binding.overviewToggle.setTextColor(colors.accent);
        binding.episodeEmpty.setTextColor(colors.secondary);
        boolean lightCinemaText = modeController.isCinemaStyle() && !lightTheme;
        binding.personalAiReason.setTextColor(lightCinemaText ? 0xE6FFFFFF : colors.secondary);
        if (lightCinemaText) binding.personalAiReason.setShadowLayer(3f, 0f, 1.5f, 0xCC000000);
        else binding.personalAiReason.setShadowLayer(0f, 0f, 0f, 0x00000000);
        tintTmdbSectionTitles(colors);
        styleSourceValue();
        updateThemeModeButtonLabels();
        updateDetailThemeButtonVisibility();
        tintInlineGestureOverlay();
        if (isInlinePlayerMode()) {
            binding.playerError.setTextColor(0xFFFFFFFF);
            tintInlineControl(inlineControlsView());
            tintInlineDisplay();
        }
        if (episodeAdapter != null) {
            episodeAdapter.setTheme(lightTheme, colors.accent);
        }
        if (episodePhotoAdapter != null) episodePhotoAdapter.setLight(lightTheme);
        if (posterAdapter != null) posterAdapter.setLight(lightTheme);
        setDetailAdaptersLight(lightTheme);
        if (modeController.isCinemaStyle()) scheduleBackdropSlide(BACKDROP_SLIDE_DELAY_MS);
    }

    private void styleSourceValue() {
        int titleColor = binding.flagTitle.getCurrentTextColor();
        binding.sourceValue.setAlpha(1f);
        binding.sourceValue.setTextColor(titleColor);
        binding.sourceValue.setLinkTextColor(titleColor);
        binding.sourceValue.setTextSize(TypedValue.COMPLEX_UNIT_PX, binding.flagTitle.getTextSize());
        binding.sourceValue.setTypeface(binding.flagTitle.getTypeface());
    }

    private void setDetailAdaptersLight(boolean light) {
        if (castAdapter != null) castAdapter.setLight(light);
        if (creatorAdapter != null) creatorAdapter.setLight(light);
        if (relatedAdapter != null) relatedAdapter.setLight(light);
        if (personalTmdbAdapter != null) personalTmdbAdapter.setLight(light);
        if (personalDoubanAdapter != null) personalDoubanAdapter.setLight(light);
        if (personalAiAdapter != null) personalAiAdapter.setLight(light);
    }

    private void tintTmdbSectionTitles(ThemeColors colors) {
        TextView[] titles = {
                binding.flagTitle,
                binding.episodeLabel,
                binding.episodePhotoTitle,
                binding.posterTitle,
                binding.castTitle,
                binding.creatorTitle,
                binding.relatedTitle,
                binding.relatedVideoTitle,
                binding.personalTmdbTitle,
                binding.personalDoubanTitle,
                binding.personalAiTitle,
                binding.externalLinksTitle
        };
        // 光影剧幕的文字色跟随其调色板：深色剧幕是浅字（靠暗投影压住背景图），浅色剧幕是深字。
        // 此前不分深浅一律强制白字，浅色剧幕恢复白色中间层后白字压白层会直接看不清。
        boolean lightText = modeController.isCinemaStyle() && !lightTheme;
        for (TextView title : titles) {
            title.setTextColor(colors.primary);
            if (lightText) title.setShadowLayer(3f, 0f, 1.5f, 0xCC000000);
            else title.setShadowLayer(0f, 0f, 0f, 0x00000000);
        }
        updateTmdbSeasonActionVisibility();
    }

    private void updateDetailThemeButtonVisibility() {
        if (binding == null) return;
        boolean mobile = Util.isMobile();
        boolean pictureInPicture = isInPictureInPictureMode();
        boolean showMobileButton = DetailThemeVisibility.showMobileThemeButton(mobile, inlineFullscreen, inlinePiPLayout, pictureInPicture);
        boolean showLargeScreenButton = DetailThemeVisibility.showLargeScreenThemeButton(mobile, inlineFullscreen, inlinePiPLayout, pictureInPicture);
        boolean fusionMode = modeController.isFusionMode();
        boolean playbackPage = isAutoPlayMode() || detailPlayerActive;
        // 手机版也使用底部一排的主题按钮（themeModeDetail），不再使用右上角浮动按钮（themeModeTop）
        binding.themeModeTop.setVisibility(View.GONE);
        // 融合模式：主题按钮在 fusionActions 排；其他模式：在 detail 排
        binding.themeMode.setVisibility(playbackPage ? View.GONE : (fusionMode ? (showMobileButton || showLargeScreenButton ? View.VISIBLE : View.GONE) : (showLargeScreenButton ? View.VISIBLE : View.GONE)));
        binding.themeModeDetail.setVisibility(fusionMode || playbackPage ? View.GONE : (showMobileButton || showLargeScreenButton ? View.VISIBLE : View.GONE));
        boolean compactActions = showMobileButton && isCompactWidth() && !fusionMode && !playbackPage;
        binding.detailMore.setVisibility(compactActions ? View.VISIBLE : View.GONE);
        binding.rematch.setVisibility(compactActions ? View.GONE : View.VISIBLE);
        if (compactActions) binding.themeModeDetail.setVisibility(View.GONE);
        if (mobile) {
            binding.following.setText(binding.following.isSelected() ? R.string.following_added
                    : compactActions ? R.string.following : R.string.following_add);
            int minHeight = ResUtil.dp2px(compactActions ? 48 : 42);
            for (TextView action : new TextView[]{binding.changeSourceDetail, binding.keep, binding.following, binding.detailMore}) {
                action.setMinHeight(minHeight);
            }
        }
    }

    private void showDetailMore(View anchor) {
        ContextThemeWrapper context = new ContextThemeWrapper(this, lightTheme
                ? com.google.android.material.R.style.ThemeOverlay_Material3_Light
                : com.google.android.material.R.style.ThemeOverlay_Material3_Dark);
        PopupMenu menu = new PopupMenu(context, anchor, Gravity.END);
        menu.getMenu().add(0, 1, 0, R.string.metadata_match_action);
        if (isTmdbNetworkAllowed() && matchedTmdbItem != null && matchedTmdbItem.isTv() && !seasonNumbers.isEmpty()) {
            menu.getMenu().add(0, 2, 1, R.string.metadata_manual_season_action);
        }
        menu.getMenu().add(0, 3, 2, lightTheme ? R.string.metadata_switch_dark : R.string.metadata_switch_light);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1 -> onRematchActionClicked();
                case 2 -> showManualTmdbSeasonDialog();
                case 3 -> cycleThemeMode();
                default -> { return false; }
            }
            return true;
        });
        menu.show();
    }

    private void applyTemplateCardChrome(ThemeColors colors) {
        if (modeController.isCinemaStyle()) {
            binding.contentPanel.setCardBackgroundColor(0x00000000);
            binding.contentPanel.setStrokeWidth(0);
            binding.tmdbPanel.setCardBackgroundColor(0x00000000);
            binding.tmdbPanel.setStrokeWidth(0);
        } else {
            binding.contentPanel.setCardBackgroundColor(colors.panel);
            binding.contentPanel.setStrokeColor(colors.line);
            binding.contentPanel.setStrokeWidth(ResUtil.dp2px(1));
            binding.tmdbPanel.setCardBackgroundColor(colors.panel);
            binding.tmdbPanel.setStrokeColor(colors.line);
            binding.tmdbPanel.setStrokeWidth(ResUtil.dp2px(1));
        }
    }

    private void applyDetailTemplate() {
        if (modeController.isCinemaStyle()) applyCinemaDetailTemplate();
        else applyDefaultDetailTemplate();
    }

    private void applyDefaultDetailTemplate() {
        TmdbDetailLayoutUtils.setPaddingDp(binding.pageContent, 0, 0, 0, 28);
        TmdbDetailLayoutUtils.setHeightDp(binding.heroSpacer, defaultHeroSpacerHeightDp());
        TmdbDetailLayoutUtils.setWidthMatch(binding.contentPanel);
        TmdbDetailLayoutUtils.setWidthMatch(binding.tmdbSection);
        TmdbDetailLayoutUtils.setMarginsDp(binding.contentPanel, 16, 0, 16, 0);
        TmdbDetailLayoutUtils.setMarginsDp(binding.playerPanel, 16, modeController.isFusionMode() ? 22 : 14, 16, modeController.isFusionMode() ? 20 : 16);
        TmdbDetailLayoutUtils.setMarginsDp(binding.tmdbSection, 16, 16, 16, 0);
        binding.contentPanel.setRadius(ResUtil.dp2px(20));
        binding.tmdbPanel.setRadius(ResUtil.dp2px(20));
        TmdbDetailLayoutUtils.setPaddingDp(binding.contentInner, 16, 16, 16, 16);
        setTmdbPanelInnerPaddingDp(16, 16, 16, 16);
        binding.heroRow.setOrientation(LinearLayout.HORIZONTAL);
        binding.heroRow.setGravity(0);
        binding.posterCard.setVisibility(View.VISIBLE);
        LinearLayout.LayoutParams posterParams = new LinearLayout.LayoutParams(ResUtil.dp2px(112), ResUtil.dp2px(160));
        binding.posterCard.setLayoutParams(posterParams);
        binding.posterCard.setRadius(ResUtil.dp2px(16));
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoParams.setMarginStart(ResUtil.dp2px(14));
        binding.detailInfo.setLayoutParams(infoParams);
        TmdbDetailLayoutUtils.setWidthMatch(binding.detailActions);
        TmdbDetailLayoutUtils.setWidthMatch(binding.flagHeader);
        TmdbDetailLayoutUtils.setWidthMatch(binding.flagScroll);
        binding.title.setTextSize(28f);
        binding.overview.setTextSize(13f);
        TmdbDetailLayoutUtils.setHeightDp(binding.episodePhotoList, 124);
        TmdbDetailLayoutUtils.setHeightDp(binding.posterList, 238);
        binding.posterList.setClipToOutline(false);
        binding.posterList.setClipChildren(false);
        TmdbDetailLayoutUtils.setHeightDp(binding.castList, 180);
        TmdbDetailLayoutUtils.setHeightDp(binding.creatorList, 180);
        TmdbDetailLayoutUtils.setHeightDp(binding.relatedList, 262);
        TmdbDetailLayoutUtils.setHeightDp(binding.relatedVideoList, 180);
        TmdbDetailLayoutUtils.setHeightDp(binding.personalTmdbList, 262);
        TmdbDetailLayoutUtils.setHeightDp(binding.personalDoubanList, 262);
        TmdbDetailLayoutUtils.setHeightDp(binding.personalAiList, 262);
    }

    private int defaultHeroSpacerHeightDp() {
        if (modeController.isFusionMode()) return 0;
        if (!Util.isMobile()) return 102;
        int insetDp = Math.round(statusBarInsetTop / getResources().getDisplayMetrics().density);
        return Math.max(72, 102 - Math.min(insetDp, 30));
    }

    private void applyCinemaDetailTemplate() {
        boolean compact = isCompactWidth();
        int side = ResUtil.dp2px(compact ? 18 : 56);
        int topWidth = compact ? ViewGroup.LayoutParams.MATCH_PARENT : Math.min(ResUtil.dp2px(760), (int) (getResources().getDisplayMetrics().widthPixels * 0.54f));
        TmdbDetailLayoutUtils.setPaddingDp(binding.pageContent, 0, 0, 0, 44);
        TmdbDetailLayoutUtils.setHeightDp(binding.heroSpacer, compact ? 50 : 28);
        TmdbDetailLayoutUtils.setWidthMatch(binding.contentPanel);
        TmdbDetailLayoutUtils.setWidthMatch(binding.tmdbSection);
        TmdbDetailLayoutUtils.setMarginsPx(binding.contentPanel, side, compact ? 6 : 18, side, 0);
        TmdbDetailLayoutUtils.setMarginsPx(binding.tmdbSection, side, compact ? 22 : 24, side, 0);
        binding.contentPanel.setRadius(0);
        binding.tmdbPanel.setRadius(0);
        TmdbDetailLayoutUtils.setPaddingDp(binding.contentInner, 0, 0, 0, 0);
        setTmdbPanelInnerPaddingDp(0, 0, 0, 0);
        binding.heroRow.setOrientation(LinearLayout.HORIZONTAL);
        binding.heroRow.setGravity(compact ? 0 : android.view.Gravity.CENTER_VERTICAL);
        binding.posterCard.setVisibility(compact ? View.VISIBLE : View.GONE);
        if (compact) {
            LinearLayout.LayoutParams posterParams = new LinearLayout.LayoutParams(ResUtil.dp2px(92), ResUtil.dp2px(138));
            binding.posterCard.setLayoutParams(posterParams);
            binding.posterCard.setRadius(ResUtil.dp2px(14));
        }
        LinearLayout.LayoutParams infoParams = compact
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                : new LinearLayout.LayoutParams(topWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoParams.setMarginStart(compact ? ResUtil.dp2px(14) : 0);
        binding.detailInfo.setLayoutParams(infoParams);
        if (compact) TmdbDetailLayoutUtils.setWidthMatch(binding.detailActions);
        else TmdbDetailLayoutUtils.setWidthPx(binding.detailActions, topWidth);
        TmdbDetailLayoutUtils.setWidthMatch(binding.flagHeader);
        TmdbDetailLayoutUtils.setWidthMatch(binding.flagScroll);
        binding.title.setTextSize(compact ? 32f : 44f);
        binding.subtitle.setTextSize(compact ? 13f : 14f);
        binding.overview.setTextSize(compact ? 14.5f : 16f);
        binding.overview.setLineSpacing(ResUtil.dp2px(compact ? 4 : 3), 1f);
        // 剧照卡片固定为 124dp 高；容器保持同高，避免大屏剧幕主题在剧照与下一栏之间留下额外空白。
        TmdbDetailLayoutUtils.setHeightDp(binding.episodePhotoList, 124);
        // 海报卡片本体为 148x222dp，列表额外保留焦点放大空间，确保完整显示四角圆角。
        TmdbDetailLayoutUtils.setHeightDp(binding.posterList, 238);
        binding.posterList.setClipToOutline(false);
        binding.posterList.setClipChildren(false);
        TmdbDetailLayoutUtils.setHeightDp(binding.castList, compact ? 90 : 90);
        TmdbDetailLayoutUtils.setHeightDp(binding.creatorList, compact ? 90 : 90);
        TmdbDetailLayoutUtils.setHeightDp(binding.relatedList, compact ? 160 : 160);
        TmdbDetailLayoutUtils.setHeightDp(binding.relatedVideoList, compact ? 128 : 168);
        TmdbDetailLayoutUtils.setHeightDp(binding.personalTmdbList, compact ? 160 : 160);
        TmdbDetailLayoutUtils.setHeightDp(binding.personalDoubanList, compact ? 160 : 160);
        TmdbDetailLayoutUtils.setHeightDp(binding.personalAiList, compact ? 160 : 160);
        if (castAdapter != null) castAdapter.setCinema(true);
        if (creatorAdapter != null) creatorAdapter.setCinema(true);
        if (relatedAdapter != null) relatedAdapter.setCinema(true);
        if (personalTmdbAdapter != null) personalTmdbAdapter.setCinema(true);
        if (personalDoubanAdapter != null) personalDoubanAdapter.setCinema(true);
        if (personalAiAdapter != null) personalAiAdapter.setCinema(true);
    }

    private boolean isCompactWidth() {
        return getResources().getConfiguration().smallestScreenWidthDp < 600;
    }

    private void setTmdbPanelInnerPaddingDp(int left, int top, int right, int bottom) {
        if (binding.tmdbPanel.getChildCount() > 0) {
            View inner = binding.tmdbPanel.getChildAt(0);
            TmdbDetailLayoutUtils.setPaddingDp(inner, left, top, right, bottom);
        }
    }

    private Drawable cinemaBackdropShade() {
        if (lightTheme) return cinemaLightBackdropShade();
        boolean compact = isCompactWidth();
        GradientDrawable horizontal = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, compact ? new int[]{
                0xEC090B0F, 0xD6090B0F, 0x78090B0F, 0x42090B0F, 0x96090B0F
        } : new int[]{
                0xF2090B0F, 0xDC090B0F, 0x82090B0F, 0x48090B0F, 0xA6090B0F
        });
        GradientDrawable vertical = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, compact ? new int[]{
                0x10090B0F, 0x26090B0F, 0xA6090B0F, 0xE6090B0F
        } : new int[]{
                0x12090B0F, 0x2D090B0F, 0xB8090B0F, 0xF0090B0F
        });
        return new LayerDrawable(new Drawable[]{horizontal, vertical});
    }

    /**
     * 浅色光影剧幕的白色中间层。
     *
     * <p>它与深色模式的黑幕同构：都是压在背景图之上、内容之下的全屏渐变层。
     * 深色剧幕一直是「暗幕 + 浅字」，浅色剧幕此前该层被改成全透明，内容直接浮在
     * 剧照原图上，文字与 chip 都没有稳定底板，所以既看不清也不像深色模式。
     */
    private Drawable cinemaLightBackdropShade() {
        boolean compact = isCompactWidth();
        GradientDrawable horizontal = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, compact ? new int[]{
                0xB8F4F7FA, 0x99F4F7FA, 0x55F4F7FA, 0x24F4F7FA, 0x70F4F7FA
        } : new int[]{
                0x99F4F7FA, 0x80F4F7FA, 0x40F4F7FA, 0x1AF4F7FA, 0x55F4F7FA
        });
        GradientDrawable vertical = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, compact ? new int[]{
                0x0AF4F7FA, 0x18F4F7FA, 0x55F4F7FA, 0x99F4F7FA
        } : new int[]{
                0x04F4F7FA, 0x0FF4F7FA, 0x3DF4F7FA, 0x70F4F7FA
        });
        return new LayerDrawable(new Drawable[]{horizontal, vertical});
    }

    private void tintInlineControl(View view) {
        if (view instanceof TextView textView) textView.setTextColor(0xFFFFFFFF);
        if (!(view instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) tintInlineControl(group.getChildAt(i));
    }

    private void tintInlineDisplay() {
        binding.playerDisplayTitle.setTextColor(0xFFFFFFFF);
        binding.playerDisplaySize.setTextColor(0xFFFFFFFF);
        binding.playerDisplayClock.setTextColor(0xFFFFFFFF);
        binding.playerDisplayPosition.setTextColor(0xFFFFFFFF);
        binding.playerDisplayTraffic.setTextColor(0xFFFFFFFF);
    }

    private void tintInlineGestureOverlay() {
        tintInlineControl(binding.gestureSeek);
        tintInlineControl(binding.gestureBright);
        tintInlineControl(binding.gestureVolume);
        binding.gestureBrightProgress.setProgressTintList(ColorStateList.valueOf(0xFFFFFFFF));
        binding.gestureBrightProgress.setProgressBackgroundTintList(ColorStateList.valueOf(0x66FFFFFF));
        binding.gestureVolumeProgress.setProgressTintList(ColorStateList.valueOf(0xFFFFFFFF));
        binding.gestureVolumeProgress.setProgressBackgroundTintList(ColorStateList.valueOf(0x66FFFFFF));
    }

    private boolean resolveLightTheme() {
        return Setting.resolveTmdbDetailLightTheme(detailThemeMode, isSystemNight());
    }

    private boolean isSystemNight() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private int themeModeLabel() {
        return lightTheme ? R.string.detail_theme_light : R.string.detail_theme_dark;
    }

    private void updateThemeModeButtonLabels() {
        binding.themeModeTop.setText(themeModeLabel());
        binding.themeMode.setText(themeModeLabel());
        binding.themeModeDetail.setText(themeModeLabel());
    }

    private void setCard(MaterialCardView card, int background, int stroke) {
        card.setCardBackgroundColor(background);
        card.setStrokeColor(stroke);
    }

    private void setPlayerCard(ThemeColors colors) {
        if (!isInlinePlayerMode()) return;
        binding.playerPanel.setCardBackgroundColor(0xFF000000);
        binding.playerPanel.setRadius(inlineFullscreen || inlinePiPLayout ? 0 : ResUtil.dp2px(20));
        updatePlayerPanelFocus(colors);
    }

    private void updatePlayerPanelFocus() {
        updatePlayerPanelFocus(lightTheme ? ThemeColors.light() : ThemeColors.dark());
    }

    private void updatePlayerPanelFocus(ThemeColors colors) {
        if (!isInlinePlayerMode()) return;
        if (inlineFullscreen || inlinePiPLayout) {
            binding.playerPanel.setStrokeColor(0x00000000);
            binding.playerPanel.setStrokeWidth(0);
            return;
        }
        boolean focused = binding.playerPanel.hasFocus() && !hasFocusedChild(inlineControlsView());
        binding.playerPanel.setStrokeColor(focused ? focusStroke() : colors.line);
        binding.playerPanel.setStrokeWidth(focused ? focusRingWidthPx() : ResUtil.dp2px(CHIP_STROKE_DP));
    }

    private boolean isLeanbackInlinePlayerPanel() {
        return Util.isLeanback() && (modeController.isFusionMode() || modeController.isPlayerMode());
    }

    private void setupPlayerPanelFocusLayer() {
        if (!isLeanbackInlinePlayerPanel()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) binding.playerPanel.setDefaultFocusHighlightEnabled(false);
        binding.playerPanel.setRippleColor(ColorStateList.valueOf(0x00000000));
    }

    private void focusInlinePlayerPanel() {
        if (!isInlinePlayerMode()) return;
        binding.playerPanel.post(() -> {
            if (!isFinishing() && binding.playerPanel.getVisibility() == View.VISIBLE && !inlineFullscreen) binding.playerPanel.requestFocus();
        });
    }

    private void setDetailActionButton(MaterialButton button, ThemeColors colors) {
        if (lightTheme) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_selected},
                    new int[]{}
            };
            button.setAlpha(1f);
            button.setBackgroundTintList(new ColorStateList(states, new int[]{colors.chipActive, 0xFFFFFFFF}));
            button.setTextColor(new ColorStateList(states, new int[]{colors.primary, colors.primary}));
            button.setIconTint(new ColorStateList(states, new int[]{colors.primary, colors.primary}));
            button.setOnFocusChangeListener(null);
            applyButtonFocus(button, colors.lineStrong, button.hasFocus());
            button.setOnFocusChangeListener((view, focused) -> applyButtonFocus(button, colors.lineStrong, focused));
            return;
        }
        setButton(button, colors.control, colors.line, colors.primary);
    }

    private void setButton(MaterialButton button, int background, int stroke, int text) {
        button.setBackgroundTintList(ColorStateList.valueOf(background));
        button.setTextColor(text);
        button.setIconTint(ColorStateList.valueOf(text));
        button.setOnFocusChangeListener(null);
        applyButtonFocus(button, stroke, button.hasFocus());
        button.setOnFocusChangeListener((view, focused) -> applyButtonFocus(button, stroke, focused));
    }

    private void applyButtonFocus(MaterialButton button, int stroke, boolean focused) {
        button.setStrokeWidth(focused ? focusRingWidthPx() : ResUtil.dp2px(CHIP_STROKE_DP));
        button.setStrokeColor(ColorStateList.valueOf(focused ? focusStroke() : stroke));
    }

    /**
     * 焦点环宽度（px）：唯一来源 {@code @dimen/webhtv_focus_ring_width}。
     *
     * <p>详情页有一批控件是代码挂环（{@code setStrokeWidth}/{@code GradientDrawable.setStroke}），
     * 不走 drawable 层。此前它们写死 {@code FOCUS_STROKE_DP = 3}，于是前几轮统一 drawable
     * 宽度时漏掉了这批控件（用户报告「个性推荐等卡片的边框粗细没有改小没有统一」）。
     */
    private int focusRingWidthPx() {
        return getResources().getDimensionPixelSize(R.dimen.webhtv_focus_ring_width);
    }

    /** TV 焦点环的唯一代码来源：与 {@code ?attr/tvFocusRing} 同一取值，跟随主题 FOCUS 槽。 */
    private int focusStroke() {
        return ThemeController.focusRingColor(this);
    }

    private void setEpisodeToolButton(MaterialButton button, ThemeColors colors) {
        button.setSelected(false);
        button.setActivated(false);
        button.setRippleColor(ColorStateList.valueOf(0x00000000));
        button.setBackgroundTintList(ColorStateList.valueOf(colors.control));
        button.setTextColor(colors.primary);
        button.setIconTint(ColorStateList.valueOf(colors.primary));
        button.setOnFocusChangeListener(null);
        applyEpisodeToolButtonsFocus();
        button.setOnFocusChangeListener((view, focused) -> applyEpisodeToolButtonsFocus());
    }

    private void setEpisodeTitleButton(MaterialButton button, ThemeColors colors) {
        button.setSelected(false);
        button.setActivated(false);
        button.setRippleColor(ColorStateList.valueOf(Color.TRANSPARENT));
        button.setOnFocusChangeListener(null);
        applyEpisodeTitleButtonFocus(button, colors);
        button.setOnFocusChangeListener((view, focused) -> applyEpisodeToolButtonsFocus());
    }

    private void applyEpisodeToolButtonsFocus() {
        if (binding == null) return;
        ThemeColors colors = currentThemeColors();
        applyEpisodeTitleButtonFocus(binding.episodeTitle, colors);
        applyEpisodeToolButtonFocus(binding.episodeReverse, colors);
        applyEpisodeToolButtonFocus(binding.episodeViewMode, colors);
        applyEpisodeToolButtonFocus(binding.episodeFileName, colors);
    }

    private void applyEpisodeTitleButtonFocus(MaterialButton button, ThemeColors colors) {
        boolean actionable = button.isFocusable() && button.isEnabled();
        boolean focused = actionable && button.hasFocus();
        boolean lightCinemaPlate = lightTheme && isCinemaStyle();
        button.setCornerRadius(ResUtil.dp2px(18));
        button.setBackgroundTintList(ColorStateList.valueOf(focused ? colors.control : episodeTitleRestingColor(lightCinemaPlate, colors)));
        button.setTextColor(colors.primary);
        button.setIconTint(ColorStateList.valueOf(colors.primary));
        button.setStrokeWidth(focused ? focusRingWidthPx() : (lightCinemaPlate ? ResUtil.dp2px(CHIP_STROKE_DP) : 0));
        button.setStrokeColor(ColorStateList.valueOf(focused ? focusStroke() : (lightCinemaPlate ? colors.line : Color.TRANSPARENT)));
    }

    private int episodeTitleRestingColor(boolean lightCinemaPlate, ThemeColors colors) {
        return lightCinemaPlate ? colors.chip : Color.TRANSPARENT;
    }

    private void applyEpisodeToolButtonFocus(MaterialButton button, ThemeColors colors) {
        boolean focused = button.hasFocus();
        button.setSelected(false);
        button.setActivated(false);
        button.setBackgroundTintList(ColorStateList.valueOf(colors.control));
        button.setTextColor(colors.primary);
        button.setIconTint(ColorStateList.valueOf(colors.primary));
        button.setStrokeWidth(focused ? focusRingWidthPx() : ResUtil.dp2px(CHIP_STROKE_DP));
        button.setStrokeColor(ColorStateList.valueOf(focused ? focusStroke() : colors.lineStrong));
    }

    private void tintTextTree(View view, ThemeColors colors) {
        if (view instanceof RecyclerView) return;
        if (view.getId() == R.id.loading) return;
        // 加载中的网速文字固定压在黑色播放面板上，必须与同屏 spinner 一样是白色；
        // 跟随主题色在浅色主题下会变成深色（0xFF12202D），在黑底上几乎不可见。
        if (view.getId() == R.id.playerLoading) return;
        if (view instanceof TextView textView && !(view instanceof MaterialButton)) {
            textView.setTextColor(colors.primary);
        }
        if (!(view instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) tintTextTree(group.getChildAt(i), colors);
    }

    private void loadContent(@Nullable TmdbBundle reusableBundle) {
        metadataOverlay = null;
        rawSourceMetadata = null;
        rawMetadataQuery = null;
        if (metadataSession != null) metadataSession.reset();
        applyMetadataContent(MetadataDetailContent.EMPTY);
        if (isOriginSession()) { loadOriginContent(); return; }
        int generation = ++loadGeneration;
        tmdbConfig = TmdbConfig.effectiveCurrent();
        tmdbCredentialScope = SubscriptionTmdbCredentialStore.currentScope();
        detailTasks.cancelAll();
        detailPrefetch.cancel();
        startTmdbDetailPrefetch(initialTmdbItem, reusableBundle);
        int mode = getDetailMode();
        String key = getKeyText();
        String id = getIdText();
        String title = getNameText();
        long loadStart = System.currentTimeMillis();
        detailLoadStart = loadStart;
        SpiderDebug.log("tmdb-detail-flow", "load start mode=%d key=%s id=%s title=%s reusable=%s", mode, key, id, title, reusableBundle != null);
        detailTasks.submit(() -> {
            if (generation != loadGeneration || Thread.currentThread().isInterrupted()) return;
            boolean tmdbAllowed = isTmdbAllowedForCurrentSite();
            Vod loadedVod = null;
            String error = null;
            long sourceStart = System.currentTimeMillis();
            try {
                Result result = SiteApi.detailContent(key, id);
                // 猫源设置项：点击的本意是开网页，detail 只是副产物。留在这儿会让内嵌页背后压着空白详情页，
                // 用户从内嵌页返回时先落回这里。兜底路径——正常由 CatWebEvent 更早地退场。
                if (com.fongmi.android.tv.api.CatAction.shouldYieldDetail(key, loadStart, result)) {
                    SpiderDebug.log("tmdb-detail-flow", "yield to cat webview key=%s id=%s", key, id);
                    runOnAliveUi(this::finish);
                    return;
                }
                if (result != null && !result.getList().isEmpty()) {
                    loadedVod = result.getVod();
                    if (loadedVod != null && loadedVod.getSite() == null) {
                        loadedVod.setSite(VodConfig.get().getSite(key));
                    }
                }
            } catch (Throwable e) {
                error = e.getMessage();
            }
            SpiderDebug.log("tmdb-detail-flow", "source detail cost=%dms mode=%d key=%s id=%s hit=%s error=%s", System.currentTimeMillis() - sourceStart, mode, key, id, loadedVod != null, TextUtils.isEmpty(error) ? "" : error);

            if (generation != loadGeneration || Thread.currentThread().isInterrupted()
                    || !SubscriptionTmdbCredentialStore.isCurrent(tmdbCredentialScope)) {
                return;
            }
            tmdbConfig = TmdbConfig.effectiveCurrent();
            tmdbCredentialScope = SubscriptionTmdbCredentialStore.currentScope();
            Vod finalVod = loadedVod;
            String finalError = error;

            TmdbSourcePayload sourcePayload = finalVod == null ? null : TmdbSourcePayloadParser.parse(finalVod.getTmdb());
            TmdbBundle sourceBundle = sourcePayload == null ? null : TmdbSourceAdapter.toBundle(sourcePayload, finalVod, tmdbConfig);
            TmdbSourceState sourceState = TmdbSourceAvailability.classify(finalVod, sourcePayload, sourceBundle);
            boolean tmdbReady = tmdbConfig != null && tmdbConfig.isReady();
            DetailRuntimeModePolicy.Decision decision = DetailRuntimeModePolicy.resolve(new DetailRuntimeModePolicy.Input(
                    mode,
                    tmdbReady,
                    tmdbAllowed,
                    sourceState
            ));
            SpiderDebug.log("tmdb-detail-flow", "runtime policy mode=%d runtime=%d source=%s tmdbReady=%s siteAllowed=%s sourceOnly=%s network=%s",
                    mode, decision.runtimeMode(), sourceState, tmdbReady, tmdbAllowed, decision.sourceOnly(), decision.networkAllowed());
            if (decision.runtimeMode() == Setting.DETAIL_OPEN_DIRECT) {
                detailPrefetch.cancel();
                String reason = !tmdbAllowed ? "site_tmdb_disabled"
                        : sourceState == TmdbSourceState.IDENTITY_ONLY ? "source_identity_only_without_key"
                        : "source_absent_or_invalid";
                runOnAliveUi(() -> {
                    if (generation != loadGeneration) return;
                    if (finalVod == null) applyLoaded(null, null, new ArrayList<>(), finalError, false);
                    else fallbackToOriginalDetail(finalVod, reason);
                });
                return;
            }
            if (sourceBundle != null) {
                // 源内嵌 payload 路径不消费预取的完整详情：结果丢弃，同时释放单槽与在途线程。
                detailPrefetch.cancel();
                if (reusableBundle != null) sourceBundle = TmdbSourceMerger.merge(sourceBundle, sourcePayload, reusableBundle, null, TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage())).bundle();
                TmdbBundle initialBundle = sourceBundle;
                runOnAliveUi(() -> {
                    if (generation != loadGeneration) return;
                    activeRuntimeDecision = decision;
                    activeSourcePayload = sourcePayload;
                    activeSourceItem = initialBundle.item();
                    applyLoaded(finalVod, initialBundle, new ArrayList<>(), finalError, false);
                });
                if (!decision.networkAllowed()) return;
                TmdbSourceCapabilityPlanner.Plan plan = TmdbSourceCapabilityPlanner.plan(initialBundle, sourcePayload, TmdbSourceCapabilityPlanner.UiState.initialScreen(), TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()));
                SpiderDebug.log("tmdb-detail-flow", "source payload plan required=%s missing=%s total=%dms", plan.required(), plan.missing(), System.currentTimeMillis() - loadStart);
                if (!plan.hasInitialNetworkGaps()) return;
                try {
                    long sourceFillStart = System.currentTimeMillis();
                    JsonObject detail = tmdbService.detailForSource(initialBundle.item(), sourcePayload.getSeasonNumber(), tmdbConfig, plan.missing());
                    TmdbBundle networkBundle = TmdbSourceAdapter.fromNetwork(initialBundle.item(), detail, tmdbConfig);
                    TmdbBundle mergedBundle = TmdbSourceMerger.fillOnly(initialBundle, sourcePayload, networkBundle, TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()));
                    SpiderDebug.log("tmdb-detail-flow", "source payload network fill cost=%dms groups=%s total=%dms", System.currentTimeMillis() - sourceFillStart, plan.missing(), System.currentTimeMillis() - loadStart);
                    if (generation != loadGeneration || Thread.currentThread().isInterrupted()) return;
                    runOnAliveUi(() -> {
                        if (generation != loadGeneration || vod == null || !isSameTmdbItem(mergedBundle.item(), matchedTmdbItem)) return;
                        applyTmdbResultNow(new TmdbLoadResult(mergedBundle, List.of()));
                    });
                } catch (Throwable ignored) {
                    SpiderDebug.log("tmdb-detail-flow", "source payload network fill failed mode=%d total=%dms", mode, System.currentTimeMillis() - loadStart);
                }
                return;
            }

            if (reusableBundle != null) {
                detailPrefetch.cancel();
                runOnAliveUi(() -> {
                    if (generation != loadGeneration) return;
                    activeRuntimeDecision = decision;
                    applyLoaded(finalVod, reusableBundle, new ArrayList<>(), finalError, false);
                });
                return;
            }

            Future<TmdbLoadResult> tmdbFuture = decision.networkAllowed()
                    ? detailTasks.submitCallable(Task.largeExecutor(), this::loadTmdbResult)
                    : null;
            boolean singlePassStandaloneTmdb = shouldLoadInitialStandaloneTmdbDetailInSinglePass(reusableBundle, tmdbFuture);
            SpiderDebug.log("tmdb-detail-flow", "load tasks mode=%d tmdbAllowed=%s singlePass=%s reusable=%s", mode, tmdbAllowed, singlePassStandaloneTmdb, reusableBundle != null);
            if (!singlePassStandaloneTmdb || finalVod == null) {
                runOnAliveUi(() -> {
                    if (generation != loadGeneration) return;
                    activeRuntimeDecision = decision;
                    applyLoaded(finalVod, null, new ArrayList<>(), finalError, false);
                });
            }
            if (finalVod == null || tmdbFuture == null) {
                if (tmdbFuture != null) tmdbFuture.cancel(true);
                detailPrefetch.cancel();
                return;
            }
            // 收尾阶段要阻塞等待 TMDB 结果，转投大线程池执行，释放共享 5 线程池的线程。
            detailTasks.submit(Task.largeExecutor(),
                    () -> completeTmdbLoad(generation, mode, finalVod, finalError, singlePassStandaloneTmdb, tmdbFuture, decision, loadStart));
        });
    }

    private void completeTmdbLoad(int generation, int mode, Vod loadedVod, String error,
                                  boolean singlePassStandaloneTmdb, Future<TmdbLoadResult> tmdbFuture,
                                  DetailRuntimeModePolicy.Decision decision, long loadStart) {
        final Vod finalVod = loadedVod;
        final String finalError = error;
        try {
            long tmdbWaitStart = System.currentTimeMillis();
            TmdbLoadResult result = tmdbFuture.get();
            if (generation != loadGeneration || Thread.currentThread().isInterrupted()) return;
            SpiderDebug.log("tmdb-detail-flow", "tmdb wait cost=%dms mode=%d bundle=%s search=%d total=%dms", System.currentTimeMillis() - tmdbWaitStart, mode, result != null && result.bundle() != null, result == null ? 0 : result.searchItems().size(), System.currentTimeMillis() - loadStart);
            if (result != null && result.bundle() != null && finalVod != null && initialTmdbItem == null && !isManualTmdbMatch()
                    && TmdbMatchPolicy.isAutoMatchIncompatible(finalVod.getName(), finalVod, result.bundle().item(), result.bundle().detail())) {
                logTmdbMatch("自动/缓存匹配与站源不兼容，转入站源消歧：站源=%s，原匹配=%s(%d)",
                        finalVod.getName(), result.bundle().item().getTitle(), result.bundle().item().getTmdbId());
                List<TmdbItem> retryItems = result.searchItems();
                if (retryItems == null || retryItems.isEmpty()) {
                    String query = cleanTmdbSearchQuery(finalVod.getName());
                    try { retryItems = searchTmdbItems(query, finalVod.getName()); } catch (Throwable ignored) { retryItems = new ArrayList<>(); }
                }
                result = new TmdbLoadResult(null, retryItems);
            }
            if (result != null && result.bundle() == null && finalVod != null) {
                String detailTitle = finalVod.getName();
                String initialTitle = getTmdbRawTitle();
                if (!TextUtils.isEmpty(detailTitle) && !normalize(detailTitle).equals(normalize(initialTitle))) {
                    logTmdbMatch("基础匹配未命中，使用站源标题重试：初始标题=%s，站源标题=%s", initialTitle, detailTitle);
                    AutoTmdbMatch detailRetry = searchResolvedTmdbMatch(detailTitle, finalVod);
                    if (detailRetry.item() != null) {
                        result = new TmdbLoadResult(loadTmdbBundle(detailRetry.item()), detailRetry.items());
                    } else if (!detailRetry.items().isEmpty()) {
                        result = new TmdbLoadResult(null, detailRetry.items());
                    }
                }
            }
            if (generation != loadGeneration || Thread.currentThread().isInterrupted()) return;
            if (result != null && result.bundle() == null && finalVod != null) {
                String query = cleanTmdbSearchQuery(finalVod.getName());
                logTmdbMatch("基础匹配未命中，使用站源详情继续消歧：片名=%s，清洗后=%s，年份=%s，演员=%s，导演=%s，简介长度=%d",
                        finalVod.getName(), query, finalVod.getYear(), finalVod.getActor(), finalVod.getDirector(), finalVod.getContent().length());
                TmdbBundle bundle = chooseTmdbBundle(result.searchItems(), query, finalVod);
                List<TmdbItem> matchedSearchItems = result.searchItems();
                if (bundle == null) {
                    SplitYearSearch split = searchSplitYearTmdbItems(query, finalVod);
                    if (split != null) {
                        bundle = chooseTmdbBundle(split.items(), split.query(), finalVod);
                        matchedSearchItems = split.items();
                    }
                }
                result = new TmdbLoadResult(bundle, matchedSearchItems);
            }
            if (generation != loadGeneration || Thread.currentThread().isInterrupted()) return;
            TmdbLoadResult loadedResult = result;
            if (singlePassStandaloneTmdb) loadedResult = preloadInitialStandaloneSeason(loadedResult, finalVod);
            if (generation != loadGeneration || Thread.currentThread().isInterrupted()) return;
            TmdbLoadResult finalResult = loadedResult;
            runOnAliveUi(() -> {
                if (generation != loadGeneration || (!singlePassStandaloneTmdb && vod == null)) return;
                activeRuntimeDecision = decision;
                if (singlePassStandaloneTmdb) {
                    applyLoaded(finalVod, finalResult == null ? null : finalResult.bundle(), finalResult == null ? new ArrayList<>() : finalResult.searchItems(), finalError, true);
                } else {
                    applyTmdbResult(finalResult);
                }
            });
        } catch (Throwable ignored) {
            if (generation != loadGeneration || Thread.currentThread().isInterrupted()) return;
            SpiderDebug.log("tmdb-detail-flow", "tmdb wait failed mode=%d total=%dms", mode, System.currentTimeMillis() - loadStart);
            if (singlePassStandaloneTmdb) {
                runOnAliveUi(() -> {
                    if (generation != loadGeneration) return;
                    activeRuntimeDecision = decision;
                    applyLoaded(finalVod, null, new ArrayList<>(), finalError, false);
                });
            }
        }
    }

    private boolean shouldLoadInitialStandaloneTmdbDetailInSinglePass(@Nullable TmdbBundle reusableBundle, @Nullable Future<TmdbLoadResult> tmdbFuture) {
        return reusableBundle == null && tmdbFuture != null && activeTmdbBundle == null && Setting.isStandaloneTmdbDetailMode(getDetailMode());
    }

    private TmdbLoadResult preloadInitialStandaloneSeason(TmdbLoadResult result, Vod loadedVod) {
        TmdbBundle bundle = result == null ? null : result.bundle();
        if (bundle == null || loadedVod == null || bundle.item() == null || !"tv".equalsIgnoreCase(bundle.item().getMediaType()) || !canMatchTmdb()) return result;
        int seasonNumber = initialStandaloneSeasonNumber(loadedVod, bundle);
        if (seasonNumber < 0 || bundle.seasonEpisodes().containsKey(seasonNumber)) return result;
        try {
            JsonObject season = tmdbService.season(bundle.item(), seasonNumber, tmdbConfig, bundle.detail(), false);
            Map<Integer, Integer> seasonCounts = new HashMap<>(bundle.seasonCounts());
            Map<Integer, List<TmdbEpisode>> seasonEpisodes = new HashMap<>(bundle.seasonEpisodes());
            Map<Integer, List<TmdbPerson>> seasonCast = new HashMap<>(bundle.seasonCast());
            Map<Integer, List<String>> seasonPhotos = new HashMap<>(bundle.seasonPhotos());
            List<TmdbEpisode> episodes = tmdbService.episodes(season, tmdbConfig, bundle.item().getTmdbId(), seasonNumber);
            seasonCounts.put(seasonNumber, episodes.size());
            seasonEpisodes.put(seasonNumber, episodes);
            seasonCast.put(seasonNumber, tmdbService.seasonCast(season, tmdbConfig));
            seasonPhotos.put(seasonNumber, tmdbService.seasonPhotos(season, tmdbConfig));
            TmdbBundle withSeason = new TmdbBundle(bundle.item(), bundle.detail(), bundle.cast(), bundle.creators(), bundle.photos(), bundle.related(), bundle.seasons(), seasonCounts, seasonEpisodes, seasonCast, seasonPhotos);
            return new TmdbLoadResult(withSeason, result.searchItems());
        } catch (Throwable ignored) {
            return result;
        }
    }

    private int initialStandaloneSeasonNumber(Vod loadedVod, TmdbBundle bundle) {
        Flag initialFlag = initialStandaloneFlag(loadedVod);
        List<Episode> episodes = initialFlag == null ? List.of() : initialFlag.getEpisodes();
        if (episodes == null || episodes.isEmpty() || bundle == null) return -1;
        List<Integer> sourceSeasonNumbers = new ArrayList<>(episodes.size());
        for (Episode episode : episodes) sourceSeasonNumbers.add(sourceSeasonNumber(episode));
        int titleSeason = EpisodeSeasonPolicy.resolveExplicitSourceSeason(initialFlag.getShow());
        if (titleSeason < 0) titleSeason = sourceSeasonNumber(loadedVod.getName());
        int firstSeason = firstSeasonNumber(bundle.detail());
        List<Integer> availableSeasons = EpisodeSeasonPolicy.resolveAvailableSeasons(
                sourceSeasonNumbers,
                titleSeason,
                firstSeason,
                bundle.seasons(),
                bundle.seasonCounts(),
                sourceEpisodeNumbers(episodes));
        if (availableSeasons.isEmpty()) return -1;
        Episode selected = initialStandaloneEpisode(loadedVod, episodes);
        int sourceSeason = sourceSeasonNumber(selected);
        if (availableSeasons.contains(sourceSeason)) return sourceSeason;
        if (availableSeasons.size() == 1) return availableSeasons.get(0);
        EpisodeSeasonPolicy.SeasonEpisode mapped = EpisodeSeasonPolicy.mapFlatEpisodeNumber(
                selected == null ? -1 : selected.getNumber(), bundle.seasons(), bundle.seasonCounts());
        if (mapped != null && availableSeasons.contains(mapped.seasonNumber())) return mapped.seasonNumber();
        int index = selected == null ? -1 : episodes.indexOf(selected);
        if (index < 0 || !EpisodeSeasonPolicy.canSliceBySeasonCounts(episodes.size(), bundle.seasons(), bundle.seasonCounts())) return availableSeasons.get(0);
        int start = 0;
        for (Integer season : bundle.seasons()) {
            int count = Math.max(0, bundle.seasonCounts().getOrDefault(season, 0));
            int end = Math.min(episodes.size(), start + count);
            if (index >= start && index < end && availableSeasons.contains(season)) return season;
            start = end;
        }
        return availableSeasons.get(0);
    }

    private Flag initialStandaloneFlag(Vod loadedVod) {
        if (loadedVod == null) return null;
        List<Flag> flags = loadedVod.getFlags();
        if (flags == null || flags.isEmpty()) return null;
        String requestedEpisodeUrl = getIntentPlaybackEpisodeUrl();
        String requestedFlagKey = getIntentPlaybackFlagKey();
        String requestedFlag = getIntentPlaybackFlag();
        Flag requested = TmdbUIAdapter.selectPlaybackFlag(
                flags, requestedFlagKey, requestedEpisodeUrl, requestedFlag);
        if (requested != null) return requested;
        // 与 findInitialFlag 保持同一优先级，否则季度预取会按另一条线路取季，
        // 详情绑定完成后又要重新加载。
        Flag preferred = findPreferredFlag(flags);
        if (preferred != null) return preferred;
        History saved = null;
        try {
            saved = isResumeFromHistory() ? getIntentResumeHistory() : null;
            if (saved == null && !isResumeFromHistory()) saved = History.findPlayback(getHistoryKey(), List.of(loadedVod.getName(), getNameText()), flags, null, sourceTitleSeasonNumber());
        } catch (Throwable ignored) {
        }
        Flag selected = saved == null ? null : TmdbUIAdapter.selectPlaybackFlag(
                flags, saved.getSourceBindingKey(), saved.getEpisodeUrl(), saved.getVodFlag());
        return selected == null ? flags.get(0) : selected;
    }

    private Episode initialStandaloneEpisode(Vod loadedVod, List<Episode> episodes) {
        if (episodes == null || episodes.isEmpty()) return null;
        Episode requested = findEpisodeByUrl(getIntentPlaybackEpisodeUrl(), episodes);
        if (requested != null) return requested;
        String requestedName = getIntentPlaybackEpisodeName();
        for (Episode item : episodes) if (!TextUtils.isEmpty(requestedName) && (TextUtils.equals(requestedName, item.getName()) || TextUtils.equals(requestedName, item.getDisplayName()))) return item;
        Episode folderEpisode = findFolderPlaybackEpisode(episodes);
        if (folderEpisode != null) return folderEpisode;
        try {
            History saved = isResumeFromHistory() ? getIntentResumeHistory() : null;
            if (saved == null && !isResumeFromHistory()) saved = History.findPlayback(getHistoryKey(), List.of(loadedVod.getName(), getNameText()), loadedVod.getFlags(), null, sourceTitleSeasonNumber());
            Episode episode = findEpisodeByUrl(saved == null ? "" : saved.getEpisodeUrl(), episodes);
            if (episode != null) return episode;
            if (saved != null) {
                String remarks = saved.getVodRemarks();
                for (Episode item : episodes) if (item.getName().equalsIgnoreCase(remarks) || item.getDisplayName().equals(remarks)) return item;
            }
        } catch (Throwable ignored) {
        }
        return episodes.get(0);
    }

    private boolean canTouchUi() {
        return !isFinishing() && !isDestroyed();
    }

    private void runOnAliveUi(Runnable runnable) {
        runOnUiThread(() -> {
            if (!canTouchUi()) return;
            runnable.run();
        });
    }

    private void enqueueRenderChunk(Runnable chunk) {
        if (chunk == null) return;
        renderChunks.addLast(chunk);
        scheduleRenderChunk();
    }

    private void scheduleRenderChunk() {
        if (renderChunkScheduled || renderChunks.isEmpty()) return;
        renderChunkScheduled = true;
        View root = binding == null ? null : binding.getRoot();
        if (root != null && root.isAttachedToWindow()) root.postOnAnimation(this::runNextRenderChunk);
        else App.post(this::runNextRenderChunk);
    }

    private void runNextRenderChunk() {
        renderChunkScheduled = false;
        if (!canTouchUi()) {
            renderChunks.clear();
            return;
        }
        Runnable chunk = renderChunks.pollFirst();
        if (chunk != null) {
            try {
                chunk.run();
            } catch (Throwable ignored) {
            }
        }
        if (!renderChunks.isEmpty()) scheduleRenderChunk();
        else binding.loading.setVisibility(View.GONE);
    }

    private void clearRenderChunks() {
        renderChunks.clear();
        renderChunkScheduled = false;
    }

    private boolean isTmdbRequestCurrent(int generation, @Nullable TmdbItem item) {
        return generation == loadGeneration && isSameTmdbItem(item, matchedTmdbItem);
    }

    private boolean isSameTmdbItem(@Nullable TmdbItem first, @Nullable TmdbItem second) {
        if (first == second) return true;
        if (first == null || second == null) return false;
        return first.getTmdbId() == second.getTmdbId() && TextUtils.equals(first.getMediaType(), second.getMediaType());
    }

    private boolean hasCompleteSourceSeason(int seasonNumber) {
        return activeSourcePayload != null && activeSourcePayload.hasCapability(TmdbSourceCapabilityPlanner.season(seasonNumber));
    }

    private boolean hasCompleteSourceEpisode(int seasonNumber, int episodeNumber) {
        return activeSourcePayload != null && activeSourcePayload.hasCapability(TmdbSourceCapabilityPlanner.episode(seasonNumber, episodeNumber));
    }

    private boolean hasCompleteSourceVideos(@Nullable TmdbItem item, int seasonNumber, int episodeNumber) {
        if (activeSourcePayload == null || item == null) return false;
        if (item.isMovie()) return activeSourcePayload.hasCapability(TmdbSourceCapabilityPlanner.VIDEOS);
        if (!item.isTv() || !activeSourcePayload.hasCapability(TmdbSourceCapabilityPlanner.VIDEOS)) return false;
        if (seasonNumber < 0) return true;
        if (!activeSourcePayload.hasCapability(TmdbSourceCapabilityPlanner.seasonVideos(seasonNumber))) return false;
        return episodeNumber <= 0 || activeSourcePayload.hasCapability(TmdbSourceCapabilityPlanner.episodeVideos(seasonNumber, episodeNumber));
    }

    private boolean isInlinePlaybackRequestCurrent(int generation, String key, String flag, String episodeUrl) {
        return generation == inlinePlaybackGeneration
                && TextUtils.equals(key, getKeyText())
                && selectedFlag != null
                && TextUtils.equals(flag, selectedFlag.getFlag())
                && selectedEpisode != null
                && TextUtils.equals(episodeUrl, selectedEpisode.getUrl());
    }

    private void cancelPendingInlinePlayback() {
        inlinePlaybackGeneration++;
        inlinePlaybackPending = false;
        updateInlineDisplayPanel();
    }

    private void applyLoaded(Vod loadedVod, TmdbBundle bundle, List<TmdbItem> searchItems, String error) {
        applyLoaded(loadedVod, bundle, searchItems, error, true);
    }

    private void applyLoaded(Vod loadedVod, TmdbBundle bundle, List<TmdbItem> searchItems, String error, boolean allowMatchDialog) {
        long start = System.currentTimeMillis();
        clearRenderChunks();
        if (loadedVod == null) {
            binding.loading.setVisibility(View.GONE);
            SpiderDebug.log("tmdb-detail-flow", "apply loaded empty cost=%dms mode=%d error=%s", System.currentTimeMillis() - start, getDetailMode(), TextUtils.isEmpty(error) ? "" : error);
            if (!TextUtils.isEmpty(error)) Notify.show(error);
            tryAutoChangeSource();
            return;
        }
        vod = loadedVod;
        rawSourceMetadata = MetadataAccess.fromVod(loadedVod);
        rawMetadataQuery = MetadataAccess.query(loadedVod);
        if (isOriginSession()) {
            StringBuilder originFlags = new StringBuilder();
            for (com.fongmi.android.tv.bean.Flag originFlag : loadedVod.getFlags()) originFlags.append("[").append(originFlag.getFlag()).append(":").append(originFlag.getEpisodes() == null ? -1 : originFlag.getEpisodes().size()).append("]");
            com.github.catvod.crawler.SpiderDebug.log("origin-detail", "applyLoaded flags=%d %s", loadedVod.getFlags().size(), originFlags);
        }
        brokenSources.clear();
        sourceVodName = loadedVod.getName();
        personalDoubanItems.clear();
        personalAiItems.clear();
        TmdbEpisodeSorter.sort(vod);
        clearEpisodeRenderCaches();
        applyTmdbBundle(bundle);
        if (bundle != null && isTmdbNetworkAllowed()) saveTmdbMatch(bundle.item());
        enrichVod();
        clearEpisodeRenderCaches();
        initHistory();
        if (history == null) {
            binding.loading.setVisibility(View.GONE);
            return;
        }
        final int generation = loadGeneration;
        final boolean allowDialog = allowMatchDialog;
        enqueueRenderChunk(() -> {
            if (generation != loadGeneration) return;
            bindPage();
            applySourceOnlyActionVisibility();
            bindMetadataSession(bundle);
        });
        enqueueRenderChunk(() -> {
            if (generation != loadGeneration) return;
            focusInlinePlayerPanel();
            maybeAutoPlayInline();
        });
        enqueueRenderChunk(() -> {
            if (generation != loadGeneration) return;
            if (bundle != null) {
                if (isTmdbNetworkAllowed()) loadTmdbMediaBlocks(bundle);
                else bindTmdbSection();
            }
        });
        enqueueRenderChunk(() -> {
            if (generation != loadGeneration) return;
            if (allowDialog && shouldShowAutoTmdbMatchDialog(bundle)) showTmdbMatchDialog(searchItems);
            SpiderDebug.log("tmdb-detail-flow", "apply loaded cost=%dms mode=%d bundle=%s name=%s flags=%d", System.currentTimeMillis() - start, getDetailMode(), bundle != null, loadedVod.getName(), loadedVod.getFlags().size());
        });
    }

    private void fallbackToOriginalDetail(Vod loadedVod, String reason) {
        if (isFinishing() || isDestroyed()) return;
        SpiderDebug.log("tmdb-detail-flow", "fallback native detail reason=%s key=%s id=%s", reason, getKeyText(), getIdText());
        // 站源没有 TMDB 数据时不能交给「直放」页：直放只播不展示详情，用户点开后直接全屏，
        // 返回还会因为没有详情可退回而直接退出。这里回落到原生详情页，详情先上屏，播放从详情里发起。
        VideoActivity.start(this, getKeyText(), getIdText(), loadedVod.getName(), loadedVod.getPic(),
                loadedVod.getRemarks(), null, loadedVod.getContent());
        finish();
    }

    private boolean isTmdbNetworkAllowed() {
        return activeRuntimeDecision == null || activeRuntimeDecision.networkAllowed();
    }

    private boolean isTmdbSourceOnly() {
        return activeRuntimeDecision != null && activeRuntimeDecision.sourceOnly();
    }

    private void applySourceOnlyActionVisibility() {
        if (!isTmdbSourceOnly()) return;
        binding.rematchTop.setVisibility(View.GONE);
        binding.episodeTitle.setVisibility(View.GONE);
        binding.episodeTitle.setClickable(false);
        binding.episodeTitle.setFocusable(false);
    }

    private TmdbLoadResult loadTmdbResult() {
        TmdbBundle tmdbBundle = null;
        List<TmdbItem> searchItems = new ArrayList<>();
        try {
            if (initialTmdbItem != null) {
                tmdbBundle = loadPrefetchedTmdbBundle(initialTmdbItem);
            } else {
                boolean manual = isManualTmdbMatch();
                TmdbItem match = getCachedTmdbMatch();
                if (match != null) {
                    try {
                        tmdbBundle = loadTmdbBundle(match);
                        // 手动选择由用户拍板，分季变体检查只用于过滤自动匹配的误命中。
                        if (!manual && TmdbMatchPolicy.isUnwantedSplitSeasonVariant(getNameText(), tmdbBundle.detail())) {
                            logTmdbMatch("缓存匹配跳过：当前标题=%s，缓存标题=%s，TMDB=%d 是分季变体", getNameText(), match.getTitle(), match.getTmdbId());
                            match = null;
                            tmdbBundle = null;
                        }
                    } catch (Throwable ignored) {
                        match = null;
                        tmdbBundle = null;
                    }
                }
                if (match == null) {
                    AutoTmdbMatch autoMatch = searchResolvedTmdbMatch();
                    searchItems = autoMatch.items();
                    match = autoMatch.item();
                }
                if (match != null && tmdbBundle == null) {
                    tmdbBundle = loadTmdbBundle(match);
                    if (TmdbMatchPolicy.isUnwantedSplitSeasonVariant(getNameText(), tmdbBundle.detail())) {
                        logTmdbMatch("自动匹配跳过：当前标题=%s，候选标题=%s，TMDB=%d 是分季变体", getNameText(), match.getTitle(), match.getTmdbId());
                        tmdbBundle = null;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return new TmdbLoadResult(tmdbBundle, searchItems);
    }

    private void applyTmdbResult(TmdbLoadResult result) {
        applyTmdbResultNow(result);
    }

    private void applyTmdbResultNow(TmdbLoadResult result) {
        long start = System.currentTimeMillis();
        TmdbItem previousItem = matchedTmdbItem;
        String previousTitle = vod == null ? "" : vod.getName();
        clearRenderChunks();
        TmdbBundle bundle = result == null ? null : result.bundle();
        applyTmdbBundle(bundle);
        reloadHistoryAfterTmdbMatch();
        applyReloadedHistorySelection();
        if (bundle != null) saveTmdbMatch(bundle.item());
        enrichVod();
        reloadPersonalRecommendationsAfterMatch(previousItem, previousTitle);
        updateMetadataSessionTmdb(bundle);
        final int generation = loadGeneration;
        enqueueRenderChunk(() -> {
            if (generation != loadGeneration) return;
            bindBackdrop();
            bindHeader();
            bindMeta();
            bindRatings();
            bindOverview();
            renderSeasonSelection();
        });
        enqueueRenderChunk(() -> {
            if (generation != loadGeneration) return;
            lastEpisodeMediaSeason = Integer.MIN_VALUE;
            renderEpisodes();
            if (selectedFlag == null || selectedFlag.getEpisodes() == null || selectedFlag.getEpisodes().isEmpty()) bindTmdbSection();
        });
        enqueueRenderChunk(() -> {
            if (generation != loadGeneration) return;
            focusInlinePlayerPanel();
            if (bundle != null) binding.getRoot().post(() -> loadTmdbMediaBlocks(bundle));
            updateFollowingState();
            if (shouldShowAutoTmdbMatchDialog(bundle)) showTmdbMatchDialog(result == null ? List.of() : result.searchItems());
            SpiderDebug.log("tmdb-detail-flow", "apply tmdb result cost=%dms mode=%d bundle=%s search=%d", System.currentTimeMillis() - start, getDetailMode(), bundle != null, result == null ? 0 : result.searchItems().size());
        });
    }

    /**
     * identity 已知时在站点详情请求发出前启动 TMDB 详情预取。
     * <p>
     * 站点详情与 TMDB 详情互不依赖，并行可省掉一个网络往返。代价（用户已确认）：
     * 源内嵌完整 TMDB payload（T3/T4）的页面也会多发 1 次请求，但结果只被
     * {@link #loadPrefetchedTmdbBundle} 消费，源数据路径会直接丢弃，不改变渲染。
     * 预取只在 TMDB 可用且站点允许时启动；已复用 bundle 或自动匹配（identity 未知）不预取。
     */
    private void startTmdbDetailPrefetch(@Nullable TmdbItem item, @Nullable TmdbBundle reusableBundle) {
        if (item == null || reusableBundle != null || !Setting.isTmdbMode(getDetailMode())) return;
        TmdbConfig config = TmdbConfig.effectiveCurrent();
        if (config == null || !config.isReady()) return;
        if (!isTmdbAllowedForCurrentSite()) return;
        detailPrefetch.start(item, () -> {
            long start = System.currentTimeMillis();
            JsonObject detail = tmdbService.detail(item, config);
            SpiderDebug.log("tmdb-detail-flow", "tmdb prefetch cost=%dms id=%d media=%s", System.currentTimeMillis() - start, item.getTmdbId(), item.getMediaType());
            return new TmdbDetailPrefetch.Result(item, detail, List.of());
        });
    }

    /**
     * 消费站点详情期间并行取回的 TMDB 详情，避免第二次网络请求；预取缺失、被取消或失败时
     * 回落到常规 {@link #loadTmdbBundle}（此时文件缓存可能已被预取写入，通常只剩解析成本）。
     */
    private TmdbBundle loadPrefetchedTmdbBundle(TmdbItem item) throws Exception {
        ListenableFuture<TmdbDetailPrefetch.Result> future = detailPrefetch.take(item);
        if (future == null) return loadTmdbBundle(item);
        try {
            TmdbDetailPrefetch.Result prefetched = future.get();
            if (prefetched == null || prefetched.getDetail() == null) return loadTmdbBundle(item);
            SpiderDebug.log("tmdb-detail-flow", "tmdb prefetch hit id=%d media=%s", item.getTmdbId(), item.getMediaType());
            return toTmdbBundle(prefetched.getItem() == null ? item : prefetched.getItem(), prefetched.getDetail());
        } catch (Throwable e) {
            SpiderDebug.log("tmdb-detail-flow", "tmdb prefetch unusable id=%d media=%s error=%s", item.getTmdbId(), item.getMediaType(), e.getMessage());
            return loadTmdbBundle(item);
        }
    }

    private TmdbBundle loadTmdbBundle(TmdbItem item) throws Exception {
        return toTmdbBundle(item, tmdbService.detail(item, tmdbConfig));
    }

    private TmdbBundle toTmdbBundle(TmdbItem item, JsonObject detail) {
        long start = System.currentTimeMillis();
        item = normalizeTmdbItemTitle(item, detail);
        List<Integer> seasons = new ArrayList<>();
        Map<Integer, Integer> seasonCounts = new HashMap<>();
        Map<Integer, List<TmdbEpisode>> seasonEpisodes = new HashMap<>();
        Map<Integer, List<TmdbPerson>> seasonCast = new HashMap<>();
        Map<Integer, List<String>> seasonPhotos = new HashMap<>();
        if ("tv".equalsIgnoreCase(item.getMediaType())) {
            seasonCounts = seasonEpisodeCounts(detail);
            seasons.addAll(seasonCounts.keySet());
        }
        SpiderDebug.log("tmdb-detail-flow", "tmdb bundle cost=%dms title=%s media=%s id=%d seasons=%d", System.currentTimeMillis() - start, item.getTitle(), item.getMediaType(), item.getTmdbId(), seasons.size());
        return new TmdbBundle(item, detail, List.of(), List.of(), List.of(), List.of(), seasons, seasonCounts, seasonEpisodes, seasonCast, seasonPhotos);
    }

    private TmdbItem normalizeTmdbItemTitle(TmdbItem item, JsonObject detail) {
        if (item == null) return null;
        String title = tmdbDetailTitle(item, detail);
        if (TextUtils.isEmpty(title) || title.equals(item.getTitle())) return item;
        logTmdbMatch("详情标题归一化：缓存标题=%s，TMDB标题=%s", item.getTitle(), title);
        return new TmdbItem(
                item.getTmdbId(),
                item.getMediaType(),
                title,
                item.getSubtitle(),
                item.getOverview(),
                item.getPosterUrl(),
                item.getBackdropUrl(),
                item.getCredit(),
                item.getRating(),
                item.getOriginalLanguage(),
                item.getOriginCountry(),
                item.getGenreIds(),
                item.getDepartment(),
                item.getTmdbRating(),
                item.getDoubanRating(),
                item.getRecommendationReason());
    }

    private String tmdbDetailTitle(TmdbItem item, JsonObject detail) {
        return tmdbService.preferredTitle(item, detail, tmdbConfig);
    }

    private void loadTmdbMediaBlocks(TmdbBundle bundle) {
        if (bundle == null || bundle.item() == null || bundle.detail() == null) return;
        if (!isTmdbNetworkAllowed()) {
            bindTmdbSection();
            return;
        }
        int generation = loadGeneration;
        Vod currentVod = vod;
        tmdbMediaLoading = true;
        bindTmdbSection();
        detailTasks.submit(Task.recommendationExecutor(), () -> {
            List<TmdbPerson> cast = new ArrayList<>();
            List<TmdbPerson> creators = new ArrayList<>();
            List<String> backdrops = new ArrayList<>();
            List<String> posters = new ArrayList<>();
            List<String> backgroundSlides = new ArrayList<>();
            List<TmdbItem> related = new ArrayList<>();
            List<TmdbItem> personalTmdb = new ArrayList<>();
            PersonalRecommendationService recommendationService = new PersonalRecommendationService(tmdbService, tmdbConfig);
            if (bundle.cast().isEmpty()) {
                try {
                    cast = tmdbService.cast(bundle.detail(), tmdbConfig);
                } catch (Throwable ignored) {
                }
            } else {
                cast = new ArrayList<>(bundle.cast());
            }
            if (bundle.creators().isEmpty()) {
                try {
                    creators = tmdbService.creators(bundle.detail(), tmdbConfig);
                } catch (Throwable ignored) {
                }
            } else {
                creators = new ArrayList<>(bundle.creators());
            }
            try {
                backdrops = tmdbService.backdrops(bundle.detail(), tmdbConfig);
                posters = tmdbService.posters(bundle.detail(), tmdbConfig);
                backgroundSlides = bundle.photos().isEmpty()
                        ? tmdbService.photos(bundle.detail(), tmdbConfig, preferLandscapeBackground())
                        : new ArrayList<>(bundle.photos());
            } catch (Throwable ignored) {
            }
            try {
                if (bundle.related().isEmpty()) {
                    List<TmdbItem> recommendations = tmdbService.recommendations(bundle.detail(), tmdbConfig);
                    List<TmdbItem> similar = tmdbService.similar(bundle.detail(), tmdbConfig);
                    related = TmdbRecommendationRows.rankedRelated(bundle.detail(), recommendations, similar);
                } else {
                    related = new ArrayList<>(bundle.related());
                }
            } catch (Throwable ignored) {
            }
            try {
                if (Setting.isPersonalRecommendation()) {
                    PersonalRecommendationService.RecommendationPage page = recommendationService.loadTmdbPage(currentVod, bundle.item(), bundle.detail(), 0, PersonalRecommendationService.DEFAULT_PAGE_SIZE);
                    personalTmdb = TmdbRecommendationRows.personalTmdb(page.getItems(), related);
                }
            } catch (Throwable ignored) {
            }
            List<TmdbPerson> finalCast = cast;
            List<TmdbPerson> finalCreators = creators;
            List<String> finalBackdrops = backdrops;
            List<String> finalPosters = posters;
            List<String> finalBackgroundSlides = backgroundSlides;
            List<TmdbItem> finalRelated = related;
            List<TmdbItem> finalPersonalTmdb = personalTmdb;
            runOnAliveUi(() -> {
                if (generation != loadGeneration || bundle.item() != matchedTmdbItem) return;
                tmdbMediaLoading = false;
                detailCastItems.clear();
                detailCastItems.addAll(finalCast);
                creatorItems.clear();
                creatorItems.addAll(finalCreators);
                relatedItems.clear();
                relatedItems.addAll(finalRelated);
                personalTmdbItems.clear();
                personalTmdbItems.addAll(finalPersonalTmdb);
                setRailPhotos(finalBackdrops);
                setRailPosters(finalPosters);
                detailBackdropSlides.clear();
                detailBackdropSlides.addAll(finalBackgroundSlides);
                refreshBackdropSlideshow();
                bindSeasonTmdbMedia(tmdbEpisodeDataSeason(selectedFlag == null ? null : selectedFlag.getEpisodes()));
                bindTmdbSection();
                updateMetadataSessionTmdb(bundle);
            });
            recommendationService.enrichTmdbRatingsAsync(finalRelated,
                    enriched -> applyTmdbRatingEnrichment(bundle, relatedItems, enriched, generation));
            recommendationService.enrichTmdbRatingsAsync(finalPersonalTmdb,
                    enriched -> applyTmdbRatingEnrichment(bundle, personalTmdbItems, enriched, generation));
        });
    }

    private PersonalRecommendationService personalRecommendationService() {
        return new PersonalRecommendationService(tmdbService, canMatchTmdb() ? tmdbConfig : new TmdbConfig());
    }

    private void reloadPersonalRecommendationsAfterMatch(TmdbItem previousItem, String previousTitle) {
        if (personalRecommendationLoadGeneration == loadGeneration && isSameTmdbItem(previousItem, matchedTmdbItem)
                && TextUtils.equals(previousTitle, vod == null ? "" : vod.getName())) return;
        personalDoubanItems.clear();
        personalAiItems.clear();
        loadPersonalRecommendations();
    }

    private void loadPersonalRecommendations() {
        personalRecommendationLoadGeneration = loadGeneration;
        int request = ++personalRecommendationGeneration;
        Vod currentVod = vod;
        if (!Setting.isPersonalRecommendation() || currentVod == null) return;
        int generation = loadGeneration;
        boolean allowTmdb = canMatchTmdb();
        TmdbItem currentItem = allowTmdb ? matchedTmdbItem : null;
        PersonalRecommendationService service = personalRecommendationService();
        detailTasks.submit(Task.recommendationExecutor(), () -> {
            try {
                List<TmdbItem> items = service.loadDoubanPage(currentVod, 0, PersonalRecommendationService.DEFAULT_PAGE_SIZE).getItems();
                applyPersonalRecommendations(currentVod, generation, request, personalDoubanItems, items);
            } catch (Exception ignored) {
            }
        });
        if (!Setting.isAiConfigReady()) return;
        detailTasks.submit(Task.recommendationExecutor(), () -> {
            try {
                int pageSize = PersonalRecommendationService.DEFAULT_PAGE_SIZE;
                AiRecommendationService.CachedPage cached = service.loadCachedAiPage(currentVod, currentItem, pageSize);
                boolean exact = cached.isExact() && cached.hasItems();
                PersonalRecommendationService.RecommendationPage page = cached.getPage();
                if (cached.hasItems()) applyPersonalRecommendations(currentVod, generation, request, personalAiItems, page.getItems());
                if (!exact || !cached.isResolved()) {
                    if (Thread.currentThread().isInterrupted()) return;
                    page = exact ? service.resolveCachedAiPage(currentVod, currentItem, pageSize)
                            : service.refreshAiPage(currentVod, currentItem, pageSize);
                    if (page.getItems().isEmpty()) return;
                    applyPersonalRecommendations(currentVod, generation, request, personalAiItems, page.getItems());
                }
                if (allowTmdb) service.enrichTmdbPageRatingsAsync(page, enriched -> runOnAliveUi(() -> {
                    if (isCurrentPersonalRecommendation(currentVod, generation, request)
                            && mergeRecommendationRatings(personalAiItems, enriched.getItems())) bindTmdbSection();
                }));
            } catch (Exception ignored) {
            }
        });
    }

    private boolean isCurrentPersonalRecommendation(Vod currentVod, int generation, int request) {
        return currentVod == vod && generation == loadGeneration && request == personalRecommendationGeneration
                && Setting.isPersonalRecommendation();
    }

    private void applyPersonalRecommendations(Vod currentVod, int generation, int request, List<TmdbItem> target, List<TmdbItem> items) {
        runOnAliveUi(() -> {
            if (!isCurrentPersonalRecommendation(currentVod, generation, request)) return;
            List<TmdbItem> display = target == personalAiItems
                    ? TmdbRecommendationRows.personalAi(items, List.of(), List.of(), List.of())
                    : TmdbRecommendationRows.personalDouban(items, List.of(), List.of());
            if (TmdbRecommendationRows.sameDisplayList(target, display)) return;
            target.clear();
            target.addAll(display);
            bindTmdbSection();
        });
    }

    private void applyTmdbRatingEnrichment(TmdbBundle bundle, List<TmdbItem> target, List<TmdbItem> enriched, int generation) {
        runOnAliveUi(() -> {
            if (generation != loadGeneration || bundle == null || bundle.item() != matchedTmdbItem) return;
            if (mergeRecommendationRatings(target, enriched)) bindTmdbSection();
        });
    }

    private void applyTmdbBundle(TmdbBundle bundle) {
        if (bundle == null || !isSameTmdbItem(bundle.item(), activeSourceItem)) {
            activeSourcePayload = null;
            activeSourceItem = null;
        }
        activeTmdbBundle = bundle;
        matchedTmdbItem = bundle == null ? null : bundle.item();
        matchedTmdbDetail = bundle == null ? null : bundle.detail();
        detailCastItems.clear();
        if (bundle != null) detailCastItems.addAll(bundle.cast());
        castItems.clear();
        castItems.addAll(detailCastItems);
        creatorItems.clear();
        if (bundle != null) creatorItems.addAll(bundle.creators());
        detailTmdbPhotos.clear();
        detailTmdbPosters.clear();
        detailBackdropSlides.clear();
        if (bundle != null && bundle.detail() != null) {
            setRailPhotos(tmdbService.backdrops(bundle.detail(), tmdbConfig));
            setRailPosters(tmdbService.posters(bundle.detail(), tmdbConfig));
            detailBackdropSlides.addAll(bundle.photos());
            if (detailBackdropSlides.isEmpty()) {
                detailBackdropSlides.addAll(tmdbService.photos(bundle.detail(), tmdbConfig, preferLandscapeBackground()));
            }
        }
        tmdbEpisodePhotos.clear();
        tmdbEpisodePhotos.addAll(detailTmdbPhotos);
        relatedItems.clear();
        if (bundle != null) relatedItems.addAll(bundle.related());
        personalTmdbItems.clear();
        tmdbEpisodes.clear();
        seasonNumbers.clear();
        if (bundle != null) seasonNumbers.addAll(bundle.seasons());
        seasonEpisodeCounts.clear();
        if (bundle != null) seasonEpisodeCounts.putAll(bundle.seasonCounts());
        tmdbSeasonEpisodes.clear();
        if (bundle != null) tmdbSeasonEpisodes.putAll(bundle.seasonEpisodes());
        tmdbSeasonCast.clear();
        if (bundle != null) tmdbSeasonCast.putAll(bundle.seasonCast());
        tmdbSeasonPhotos.clear();
        if (bundle != null) tmdbSeasonPhotos.putAll(bundle.seasonPhotos());
        loadingSeasons.clear();
        refreshedSingleSeasonProbes.clear();
        tmdbMediaLoading = false;
        clearSeasonResolutionCache();
        if (selectedFlag != null) loadTmdbSeasonBinding();
        updateTmdbSeasonActionVisibility();
        publishPluginEpisodeContext();
    }

    /**
     * 把当前详情页的剧集身份交给插件通道。
     *
     * <p>详情页没有"当前集"概念，{@code episode} 恒为 {@code null}；{@code bundle} 为空时
     * 载荷随之清空——插件读不到数据，好过让它读到上一部剧的数据。
     */
    private void publishPluginEpisodeContext() {
        try {
            com.fongmi.android.tv.plugin.PluginEpisodeContext.publish(
                    getClass().getSimpleName(),
                    com.fongmi.android.tv.plugin.PluginEpisodePayload.of(matchedTmdbItem, vod, null));
        } catch (Throwable ignored) {
            // 插件上下文是可选增强：任何异常都不许影响详情页。
        }
    }

    /**
     * 回到本页时重新认领剧集上下文。
     *
     * <p>{@code PluginEpisodeContext} 是全局单槽：播放页发布后本页的快照就被覆盖了，而
     * 返回本页不会触发任何重新装载。不在这里补发，用户走过一次「详情页 → 播放页 → 返回」
     * 之后，本页的插件 chip 读到的永远是 {@code null}（名字不匹配即 null）。
     *
     * <p>身份已被 {@code resetDetailState()} 清空时直接返回，不发布：{@code publish(name, null)}
     * 的语义是「清除」，一次没有数据的回归发布会把原本正确的快照擦掉，比不发布更糟。
     */
    private void republishPluginEpisodeContext() {
        try {
            if (matchedTmdbItem == null && vod == null) return;
            publishPluginEpisodeContext();
        } catch (Throwable ignored) {
            // 插件上下文是可选增强：任何异常都不许影响详情页回归。
        }
    }

    private void showTmdbMatchDialog(List<TmdbItem> items) {
        showTmdbMatchDialog(items, true);
    }

    private boolean shouldShowAutoTmdbMatchDialog(TmdbBundle bundle) {
        return Setting.isTmdbMatchDialog() && canMatchTmdb() && bundle == null && initialTmdbItem == null;
    }

    private void showTmdbMatchDialog(List<TmdbItem> items, boolean skippable) {
        if (!canTouchUi() || !canMatchTmdb()) return;
        TmdbSearchDialog.create(this)
                .title(getString(R.string.detail_tmdb_match_title))
                .query(getTmdbSearchQuery())
                .items(items)
                .selectedItem(matchedTmdbItem)
                .listener(this::applyManualTmdb)
                .searchListener(this::searchTmdb)
                .skipListener(skippable ? this::onPlay : null)
                .show();
    }

    private void maybeShowPendingTmdbSeasonDialog() {
        if (pendingTmdbSeasonChoice == null || matchedTmdbItem == null) return;
        if (!isSameTmdbItem(pendingTmdbSeasonChoice, matchedTmdbItem)) {
            pendingTmdbSeasonChoice = null;
            return;
        }
        pendingTmdbSeasonChoice = null;
        if (!matchedTmdbItem.isTv() || seasonNumbers.size() <= 1) return;
        binding.getRoot().post(this::showManualTmdbSeasonDialog);
    }

    private void showManualTmdbSeasonDialog() {
        if (!isTmdbNetworkAllowed()) return;
        if (matchedTmdbItem == null || !matchedTmdbItem.isTv() || seasonNumbers.isEmpty()) {
            Notify.show(R.string.detail_tmdb_empty);
            return;
        }
        ChoiceDialog.showTmdbSeason(this, seasonNumbers, seasonEpisodeCounts, tmdbSeasonChoiceResolution(), new ChoiceDialog.OnTmdbSeasonChoice() {
            @Override
            public void onAuto() {
                clearTmdbSeasonBinding();
                Notify.show(R.string.tmdb_season_match_saved);
            }

            @Override
            public void onTmdbCounts() {
                List<Episode> episodes = selectedFlag == null ? List.of() : selectedFlag.getEpisodes();
                if (!canApplyValidatedFlatSeasonMapping(episodes)) {
                    Notify.show(R.string.tmdb_season_auto_by_counts_failed);
                    return;
                }
                saveTmdbSeasonBinding(null, TmdbSeasonMatchCache.Mode.MANUAL_MULTI_SLICE);
                selectedSeasonNumber = -1;
                refreshEpisodesAfterSeasonBinding();
                Notify.show(R.string.tmdb_season_match_saved);
            }

            @Override
            public void onFlat() {
                saveTmdbSeasonBinding(null, TmdbSeasonMatchCache.Mode.MANUAL_FLAT);
                selectedSeasonNumber = -1;
                refreshEpisodesAfterSeasonBinding();
                Notify.show(R.string.tmdb_season_match_saved);
            }

            @Override
            public void onAi() {
                analyzeTmdbSeasonWithAi();
            }

            @Override
            public void onSeason(int seasonNumber) {
                saveTmdbSeasonBinding(seasonNumber, TmdbSeasonMatchCache.Mode.MANUAL_SEASON);
                selectedSeasonNumber = seasonNumber;
                refreshEpisodesAfterSeasonBinding();
                Notify.show(R.string.tmdb_season_match_saved);
            }
        });
    }

    private void analyzeTmdbSeasonWithAi() {
        List<Episode> episodes = selectedFlag == null ? List.of() : selectedFlag.getEpisodes();
        if (!Setting.isAiConfigReady()) {
            Notify.show(R.string.tmdb_season_ai_config_required);
            return;
        }
        if (episodes == null || episodes.isEmpty() || seasonEpisodeCounts.isEmpty()) {
            Notify.show(R.string.tmdb_season_ai_failed);
            return;
        }
        cancelAiSeasonAnalysis(false);
        AiConfig config = AiConfig.objectFrom(Setting.getAiConfig());
        String title = !TextUtils.isEmpty(sourceVodName) ? sourceVodName : vod == null ? getNameText() : vod.getName();
        String flagName = selectedFlag == null ? "" : selectedFlag.getShow();
        int generation = ++tmdbDialogGeneration;
        int requestLoadGeneration = loadGeneration;
        Flag requestFlag = selectedFlag;
        List<Episode> requestEpisodes = new ArrayList<>(episodes);
        Map<Integer, Integer> requestCounts = new HashMap<>(seasonEpisodeCounts);
        String requestSnapshot = EpisodeSeasonSnapshot.fingerprint(requestEpisodes, requestCounts);
        AiEpisodeSeasonService service = new AiEpisodeSeasonService(config);
        aiSeasonService = service;
        aiSeasonLoadingDialog = com.fongmi.android.tv.ui.dialog.AiAnalysisDialog.show(
                this, () -> cancelAiSeasonAnalysis(true));
        detailTasks.submit(Task.largeExecutor(), () -> {
            AiEpisodeSeasonService.AnalysisResult result = service.analyze(title, flagName, requestEpisodes, requestCounts);
            runOnAliveUi(() -> {
                if (aiSeasonService != service) return;
                finishAiSeasonAnalysis(service);
                if (generation != tmdbDialogGeneration || requestLoadGeneration != loadGeneration
                        || !isAiSeasonSnapshotCurrent(requestFlag, requestSnapshot)) return;
                showAiSeasonAnalysisResult(result, requestFlag, requestSnapshot);
            });
        });
    }

    private void finishAiSeasonAnalysis(AiEpisodeSeasonService service) {
        if (aiSeasonService != service) return;
        aiSeasonService = null;
        AlertDialog dialog = aiSeasonLoadingDialog;
        aiSeasonLoadingDialog = null;
        if (dialog != null) dialog.dismiss();
    }

    private void cancelAiSeasonAnalysis(boolean notify) {
        AiEpisodeSeasonService service = aiSeasonService;
        aiSeasonService = null;
        if (service != null) service.cancel();
        AlertDialog dialog = aiSeasonLoadingDialog;
        aiSeasonLoadingDialog = null;
        if (dialog != null) dialog.dismiss();
        if (notify && service != null) {
            tmdbDialogGeneration++;
            Notify.show(R.string.tmdb_season_ai_cancelled);
        }
    }

    private boolean isAiSeasonSnapshotCurrent(Flag requestFlag, String requestSnapshot) {
        if (requestFlag != selectedFlag) return false;
        List<Episode> currentEpisodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        return requestSnapshot.equals(EpisodeSeasonSnapshot.fingerprint(currentEpisodes, seasonEpisodeCounts));
    }

    private void showAiSeasonAnalysisResult(
            AiEpisodeSeasonService.AnalysisResult result,
            Flag requestFlag,
            String requestSnapshot) {
        if (result == null || !result.isSuccess()) {
            Notify.show(R.string.tmdb_season_ai_failed);
            return;
        }
        String message = aiSeasonAnalysisMessage(result);
        if (result.getMode() == AiEpisodeSeasonService.Mode.EXPLICIT_MAPPING) {
            Notify.show(R.string.tmdb_season_ai_explicit_preview_only);
            ChoiceDialog.showConfirm(this, R.string.tmdb_season_ai_preview_title, message, () -> {
            });
            return;
        }
        ChoiceDialog.showConfirm(this, R.string.tmdb_season_ai_preview_title, message, R.string.tmdb_season_ai_apply,
                () -> {
                    if (!isAiSeasonSnapshotCurrent(requestFlag, requestSnapshot)) {
                        Notify.show(R.string.tmdb_season_ai_failed);
                        return;
                    }
                    applyAiSeasonAnalysis(result);
                });
    }

    private String aiSeasonAnalysisMessage(AiEpisodeSeasonService.AnalysisResult result) {
        StringBuilder builder = new StringBuilder();
        builder.append(result.getMode()).append(" · ").append(Math.round(result.getConfidence() * 100)).append('%');
        if (result.getSeasonNumber() >= 0) builder.append("\nSeason ").append(result.getSeasonNumber());
        if (!TextUtils.isEmpty(result.getSummary())) builder.append("\n\n").append(result.getSummary());
        for (String warning : result.getWarnings()) builder.append("\n• ").append(warning);
        if (result.getMode() == AiEpisodeSeasonService.Mode.EXPLICIT_MAPPING) {
            builder.append("\n\n").append(getString(R.string.tmdb_season_ai_explicit_preview_only));
        }
        return builder.toString();
    }

    private void applyAiSeasonAnalysis(AiEpisodeSeasonService.AnalysisResult result) {
        if (result.getMode() == AiEpisodeSeasonService.Mode.EXPLICIT_MAPPING) {
            Notify.show(R.string.tmdb_season_ai_explicit_preview_only);
            return;
        }
        switch (result.getMode()) {
            case SINGLE_SEASON -> {
                saveTmdbSeasonBinding(result.getSeasonNumber(), TmdbSeasonMatchCache.Mode.MANUAL_SEASON);
                selectedSeasonNumber = result.getSeasonNumber();
                refreshEpisodesAfterSeasonBinding();
            }
            case KEEP_ORIGINAL -> {
                saveTmdbSeasonBinding(null, TmdbSeasonMatchCache.Mode.MANUAL_FLAT);
                selectedSeasonNumber = -1;
                refreshEpisodesAfterSeasonBinding();
            }
            case FLAT_BY_COUNTS -> {
                List<Episode> episodes = selectedFlag == null ? List.of() : selectedFlag.getEpisodes();
                if (!canApplyValidatedFlatSeasonMapping(episodes)) {
                    Notify.show(R.string.tmdb_season_ai_failed);
                    return;
                }
                saveTmdbSeasonBinding(null, TmdbSeasonMatchCache.Mode.MANUAL_MULTI_SLICE);
                selectedSeasonNumber = -1;
                refreshEpisodesAfterSeasonBinding();
            }
            case EXPLICIT_MAPPING -> {
            }
        }
        Notify.show(R.string.tmdb_season_match_saved);
    }

    private TmdbSeasonResolver.Resolution tmdbSeasonChoiceResolution() {
        return TmdbSeasonResolver.resolve(
                -1,
                tmdbSeasonBinding,
                List.of(),
                -1,
                seasonNumbers,
                seasonEpisodeCounts,
                selectedFlag == null || selectedFlag.getEpisodes() == null ? 0 : selectedFlag.getEpisodes().size(),
                sourceEpisodeNumbers(selectedFlag == null ? null : selectedFlag.getEpisodes()));
    }

    private void loadTmdbSeasonBinding() {
        if (!isTmdbNetworkAllowed()) {
            tmdbSeasonBinding = null;
            return;
        }
        synchronized (Setting.class) {
        tmdbSeasonBinding = null;
        if (matchedTmdbItem == null || vod == null) return;
        String sourceTitle = !TextUtils.isEmpty(sourceVodName) ? sourceVodName : vod.getName();
        TmdbSeasonMatchCache cache = Setting.getTmdbSeasonMatchCache();
        boolean allowLegacyFallback = vod.getFlags() != null && vod.getFlags().size() <= 1;
        if (cache.removeIfMediaChanged(getKeyText(), getIdText(), sourceTitle, selectedSeasonFlagKey(),
                matchedTmdbItem.getTmdbId(), matchedTmdbItem.getMediaType(), allowLegacyFallback)) {
            Setting.putTmdbSeasonMatchCache(cache);
            SpiderDebug.log("tmdb-season", "discard changed media source=%s tmdb=%d type=%s",
                    sourceTitle, matchedTmdbItem.getTmdbId(), matchedTmdbItem.getMediaType());
        }
        if (!matchedTmdbItem.isTv() || seasonNumbers.isEmpty()) return;
        TmdbSeasonMatchCache.Entry binding = cache.find(getKeyText(), getIdText(), sourceTitle,
                selectedSeasonFlagKey(), matchedTmdbItem.getTmdbId(), allowLegacyFallback);
        int bindingTmdbEpisodeCount = binding == null || binding.getSeasonNumber() == null
                ? 0 : seasonEpisodeCounts.getOrDefault(binding.getSeasonNumber(), 0);
        String fingerprint = TmdbUIAdapter.manualBindingFingerprint(
                sourceTitle, selectedFlag, selectedSeasonFlagKey());
        if (binding != null && !binding.isFresh(fingerprint,
                selectedFlag == null || selectedFlag.getEpisodes() == null ? 0 : selectedFlag.getEpisodes().size(),
                bindingTmdbEpisodeCount)) {
            cache.remove(getKeyText(), getIdText(), sourceTitle, selectedSeasonFlagKey());
            Setting.putTmdbSeasonMatchCache(cache);
            binding = null;
        }
        if (binding != null && binding.getMode() == TmdbSeasonMatchCache.Mode.MANUAL_SEASON
                && (binding.getSeasonNumber() == null || !seasonNumbers.contains(binding.getSeasonNumber()))) {
            cache.remove(getKeyText(), getIdText(), sourceTitle, selectedSeasonFlagKey());
            Setting.putTmdbSeasonMatchCache(cache);
            SpiderDebug.log("tmdb-season", "discard removed season source=%s tmdb=%d", sourceTitle, matchedTmdbItem.getTmdbId());
            return;
        }
        boolean validMultiBinding = binding == null || binding.getMode() != TmdbSeasonMatchCache.Mode.MANUAL_MULTI_SLICE
                || binding.getSegments().isEmpty()
                ? canApplyValidatedFlatSeasonMapping(selectedFlag == null ? null : selectedFlag.getEpisodes())
                : TmdbSeasonResolver.hasValidPersistedSegments(binding, seasonNumbers, seasonEpisodeCounts,
                selectedFlag == null || selectedFlag.getEpisodes() == null ? 0 : selectedFlag.getEpisodes().size());
        if (binding != null && binding.getMode() == TmdbSeasonMatchCache.Mode.MANUAL_MULTI_SLICE
                && !validMultiBinding) {
            cache.remove(getKeyText(), getIdText(), sourceTitle, selectedSeasonFlagKey());
            Setting.putTmdbSeasonMatchCache(cache);
            SpiderDebug.log("tmdb-season", "discard unsafe multi-slice source=%s tmdb=%d", sourceTitle, matchedTmdbItem.getTmdbId());
            binding = null;
        }

        tmdbSeasonBinding = binding;
        clearSeasonResolutionCache();
        Map<String, String> routeFingerprints = new LinkedHashMap<>();
        if (vod.getFlags() != null) {
            for (int i = 0; i < vod.getFlags().size(); i++) {
                Flag flag = vod.getFlags().get(i);
                String key = TmdbUIAdapter.flagKey(flag, i);
                routeFingerprints.put(key, TmdbUIAdapter.sourceFingerprint(flag, key, seasonEpisodeCounts));
            }
        }
        boolean cacheChanged = cache.pruneRouteBindings(getKeyText(), getIdText(), routeFingerprints);
        List<Integer> available = availableSeasonNumbers(selectedFlag == null ? null : selectedFlag.getEpisodes());
        TmdbSeasonScope scope = available.size() == 1
                ? TmdbSeasonScope.known(available.get(0))
                : TmdbSeasonScope.multi(available);
        cacheChanged |= cache.recordRouteBinding(getKeyText(), getIdText(), selectedSeasonFlagKey(),
                selectedFlag == null ? "" : selectedFlag.getFlag(),
                TmdbUIAdapter.sourceFingerprint(selectedFlag, selectedSeasonFlagKey(), seasonEpisodeCounts),
                matchedTmdbItem.getTmdbId(),
                matchedTmdbItem.getMediaType(), scope);
        if (cacheChanged) Setting.putTmdbSeasonMatchCache(cache);
        }
    }

    private void updateTmdbSeasonActionVisibility() {
        boolean visible = matchedTmdbItem != null && matchedTmdbItem.isTv() && !seasonNumbers.isEmpty() && canMatchTmdb();
        binding.episodeTitle.setVisibility(visible ? View.VISIBLE : View.GONE);
        binding.episodeTitle.setClickable(visible);
        binding.episodeTitle.setFocusable(visible);
        binding.episodeTitle.setFocusableInTouchMode(false);
        if (visible) binding.episodeTitle.setText(detailSeasonButtonLabel());
        binding.episodeTitle.setContentDescription(visible
                ? getString(R.string.tmdb_season_match_current, binding.episodeTitle.getText())
                : binding.episodeTitle.getText());
        setEpisodeTitleButton(binding.episodeTitle, currentThemeColors());
        Drawable icon = visible ? getDrawable(R.drawable.ic_expand_more) : null;
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(binding.episodeTitle.getCurrentTextColor());
        }
        binding.episodeTitle.setCompoundDrawablePadding(visible ? ResUtil.dp2px(4) : 0);
        binding.episodeTitle.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, icon, null);
    }

    private boolean canApplyValidatedFlatSeasonMapping(List<Episode> episodes) {
        if (episodes == null || episodes.isEmpty() || seasonNumbers.size() <= 1) return false;
        return EpisodeSeasonPolicy.mappedSeasonsByEpisodeNumbers(
                sourceEpisodeNumbers(episodes), seasonNumbers, seasonEpisodeCounts).size() > 1;
    }

    private static List<Integer> sourceEpisodeNumbers(List<Episode> episodes) {
        if (episodes == null || episodes.isEmpty()) return List.of();
        List<Integer> numbers = new ArrayList<>(episodes.size());
        for (Episode episode : episodes) numbers.add(episode == null ? -1 : episode.getNumber());
        return numbers;
    }

    private void saveTmdbSeasonBinding(Integer seasonNumber, TmdbSeasonMatchCache.Mode mode) {
        if (!isTmdbNetworkAllowed()) return;
        if (matchedTmdbItem == null || vod == null) return;
        String sourceTitle = !TextUtils.isEmpty(sourceVodName) ? sourceVodName : vod.getName();
        int sourceEpisodeCount = selectedFlag == null || selectedFlag.getEpisodes() == null ? 0 : selectedFlag.getEpisodes().size();
        int tmdbEpisodeCount = seasonNumber == null ? 0 : seasonEpisodeCounts.getOrDefault(seasonNumber, 0);
        synchronized (Setting.class) {
            TmdbSeasonMatchCache cache = Setting.getTmdbSeasonMatchCache();
            cache.put(getKeyText(), getIdText(), sourceTitle, selectedSeasonFlagKey(), matchedTmdbItem.getTmdbId(),
                    matchedTmdbItem.getMediaType(), seasonNumber, mode,
                    TmdbUIAdapter.manualBindingFingerprint(sourceTitle, selectedFlag, selectedSeasonFlagKey()),
                    sourceEpisodeCount, tmdbEpisodeCount,
                    mode == TmdbSeasonMatchCache.Mode.MANUAL_MULTI_SLICE ? selectedFlagSegments() : List.of());
            Setting.putTmdbSeasonMatchCache(cache);
            tmdbSeasonBinding = cache.find(getKeyText(), getIdText(), sourceTitle, selectedSeasonFlagKey(), matchedTmdbItem.getTmdbId());
        }
        clearSeasonResolutionCache();
    }

    private void clearTmdbSeasonBinding() {
        if (!isTmdbNetworkAllowed()) return;
        if (matchedTmdbItem == null || vod == null) return;
        String sourceTitle = !TextUtils.isEmpty(sourceVodName) ? sourceVodName : vod.getName();
        synchronized (Setting.class) {
            TmdbSeasonMatchCache cache = Setting.getTmdbSeasonMatchCache();
            cache.remove(getKeyText(), getIdText(), sourceTitle, selectedSeasonFlagKey());
            Setting.putTmdbSeasonMatchCache(cache);
        }
        tmdbSeasonBinding = null;
        selectedSeasonNumber = -1;
        refreshEpisodesAfterSeasonBinding();
    }

    private String selectedSeasonFlagKey() {
        if (selectedFlag == null) return "";
        int index = TmdbUIAdapter.flagIndex(vod == null ? null : vod.getFlags(), selectedFlag);
        return TmdbUIAdapter.flagKey(selectedFlag, index);
    }

    private List<TmdbSeasonSegment> selectedFlagSegments() {
        return TmdbSeasonResolver.flatSeasonSegments(
                sourceEpisodeNumbers(selectedFlag == null ? null : selectedFlag.getEpisodes()),
                seasonNumbers, seasonEpisodeCounts);
    }

    private void refreshEpisodesAfterSeasonBinding() {
        clearBoundTmdbEpisodeMetadata();
        clearSeasonResolutionCache();
        lastEpisodeMediaSeason = Integer.MIN_VALUE;
        renderSeasonSelection();
        renderEpisodes();
        binding.episodeContainer.post(() -> rerenderEpisodeViewportOnly(false, true, true));
    }

    private void clearBoundTmdbEpisodeMetadata() {
        if (selectedFlag == null || selectedFlag.getEpisodes() == null) return;
        for (Episode episode : selectedFlag.getEpisodes()) {
            if (episode == null) continue;
            episode.setTmdbEpisode(null);
            episode.setDisplayName("");
        }
        tmdbEpisodes.clear();
    }

    private void onRematchActionClicked() {
        if (shouldSkipGenericMetadata() || metadataSession == null || !metadataSession.isBound()) {
            showManualTmdbMatchDialog();
            return;
        }
        metadataSession.showMatchDialog(canMatchTmdb() ? this::applyMetadataTmdbMatch : null);
    }

    private boolean applyMetadataTmdbMatch(TmdbItem item) {
        if (!canMatchTmdb()) return false;
        applyManualTmdb(item);
        return true;
    }

    private boolean shouldSkipGenericMetadata() {
        String key = getKeyText();
        if (TextUtils.isEmpty(key) || SiteApi.PUSH.equals(key)) return true;
        if (AudioUtil.isAudioSiteEnabled(key) || isShortDramaSource()) return true;
        return shouldUseLoadingOnlyBeforeDefaultPlayback();
    }

    private void applyMetadataContent(MetadataDetailContent content) {
        metadataContent = content == null ? MetadataDetailContent.EMPTY : content;
        bindTmdbSection();
    }

    private void applyMetadataComments(MetadataCommentsState state) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        metadataCommentsState = state;
        bindMetadataComments();
        updateTmdbSectionVisibility();
    }

    private void bindMetadataComments() {
        if (metadataSession == null) return;
        MetadataCommentsState state = metadataSession.isBound() && !shouldSkipGenericMetadata()
                ? metadataCommentsState : MetadataCommentsState.INACTIVE;
        binding.metadataCommentsSection.bind(state, !Util.isMobile(), metadataSession::selectComments,
                metadataSession::requestComments, metadataSession::showCommentsDialog, this::onRematchActionClicked);
    }

    private void bindMetadataSession(@Nullable TmdbBundle bundle) {
        if (vod == null || shouldSkipGenericMetadata()) {
            if (metadataSession != null) metadataSession.reset();
            applyMetadataContent(MetadataDetailContent.EMPTY);
            return;
        }
        DetailMetadata.Resource resource = MetadataAccess.currentResource(getKeyText(), getIdText());
        if (!resource.valid()) {
            if (metadataSession != null) metadataSession.reset();
            applyMetadataContent(MetadataDetailContent.EMPTY);
            return;
        }
        if (metadataSession == null) {
            metadataSession = new DetailMetadataSession(this, this::applyMetadataOverlay);
            metadataSession.setContentRenderer(this::applyMetadataContent);
            metadataSession.setCommentsRenderer(this::applyMetadataComments);
        }
        DetailMetadata raw = rawSourceMetadata != null ? rawSourceMetadata : MetadataAccess.fromVod(vod);
        DetailMetadata.Query query = rawMetadataQuery != null ? rawMetadataQuery : MetadataAccess.query(vod);
        DetailMetadata tmdb = bundle != null ? TmdbMetadataProvider.fromBundle(bundle) : null;
        metadataSession.bind(resource, query, raw, tmdb);
        if (bundle != null) updateMetadataSessionTmdb(bundle);
    }

    private void updateMetadataSessionTmdb(@Nullable TmdbBundle bundle) {
        if (metadataSession == null || !metadataSession.isBound()) return;
        DetailMetadata tmdb = bundle != null
                ? TmdbMetadataProvider.fromTmdb(bundle.item(), bundle.detail(), new ArrayList<>(detailCastItems), new ArrayList<>(creatorItems))
                : null;
        metadataSession.updateTmdb(tmdb, bundle == null ? null : bundle.item(), bundle == null ? null : bundle.detail());
    }

    private void applyMetadataOverlay(DetailMetadata overlay) {
        if (isFinishing() || isDestroyed() || binding == null || vod == null) return;
        metadataOverlay = overlay;
        bindDisplayArtwork();
        boolean expanded = overviewExpanded;
        bindHeader();
        overviewExpanded = expanded;
        bindMeta();
        bindOverview();
    }

    private void applyOverlayRating(DetailMetadata overlay) {
        if (binding == null || binding.ratingsContainer == null) return;
        removeOverlayRatingChips();
        String key = ratingDisplayKey();
        binding.ratingsContainer.setTag(key);
        if (overlay != null) {
            for (DetailMetadata.Rating rating : overlay.ratings()) {
                String platform = "metadata:" + rating.source().name();
                String value = java.math.BigDecimal.valueOf(rating.value()).toPlainString() + "/" + rating.scale();
                addRatingChip(key, platform, value, ratingSourceColor(rating.source()));
                TextView chip = findRatingChip(platform);
                if (chip != null) chip.setText(ratingSourceLabel(rating.source()) + "  " + value);
            }
        }
        syncLegacyRatingVisibility();
        binding.ratingsContainer.setVisibility(binding.ratingsContainer.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void syncLegacyRatingVisibility() {
        List<String> overridden = new ArrayList<>();
        if (metadataOverlay != null) {
            for (DetailMetadata.Rating rating : metadataOverlay.ratings()) {
                if (rating.source() == DetailMetadata.RatingSource.TMDB) overridden.add("TMDB");
                else if (rating.source() == DetailMetadata.RatingSource.DOUBAN) overridden.add("豆瓣");
                else if (rating.source() == DetailMetadata.RatingSource.BANGUMI) overridden.add("Bangumi");
                else if (rating.source() == DetailMetadata.RatingSource.IMDB) overridden.add("IMDB");
            }
        }
        for (int i = 0; i < binding.ratingsContainer.getChildCount(); i++) {
            View chip = binding.ratingsContainer.getChildAt(i);
            if (!(chip.getTag() instanceof RatingChipTag tag) || tag.platform().startsWith("metadata:")) continue;
            chip.setVisibility((overridden.contains(tag.platform()) || ("IMDB".equals(tag.platform()) && !showImdbRating())) ? View.GONE : View.VISIBLE);
        }
    }

    private String ratingSourceLabel(DetailMetadata.RatingSource source) {
        if (source == DetailMetadata.RatingSource.TMDB) return "TMDB";
        if (source == DetailMetadata.RatingSource.DOUBAN) return getString(R.string.metadata_match_source_douban);
        if (source == DetailMetadata.RatingSource.BANGUMI) return getString(R.string.metadata_match_source_bangumi);
        if (source == DetailMetadata.RatingSource.IMDB) return "IMDb";
        return "";
    }

    private int ratingSourceColor(DetailMetadata.RatingSource source) {
        if (source == DetailMetadata.RatingSource.TMDB) return 0xFF21D07A;
        if (source == DetailMetadata.RatingSource.DOUBAN) return 0xFF00B51D;
        if (source == DetailMetadata.RatingSource.IMDB) return 0xFFF5C518;
        return 0xFFFB7299;
    }

    private void removeOverlayRatingChips() {
        for (int i = binding.ratingsContainer.getChildCount() - 1; i >= 0; i--) {
            View chip = binding.ratingsContainer.getChildAt(i);
            if (chip.getTag() instanceof RatingChipTag tag && tag.platform().startsWith("metadata:")) {
                binding.ratingsContainer.removeView(chip);
            }
        }
    }

    private String displayTitle() {
        if (metadataOverlay != null && !TextUtils.isEmpty(metadataOverlay.title())) return metadataOverlay.title();
        return vod == null ? getNameText() : vod.getName();
    }

    private String displayPosterUrl() {
        if (metadataOverlay != null && !TextUtils.isEmpty(metadataOverlay.poster())) {
            return TmdbImageSelector.heroPosterTier(metadataOverlay.poster());
        }
        return tmdbPosterUrl();
    }

    private String displayBackdropUrl() {
        String tmdb = tmdbBackdropUrl();
        if (metadataOverlay != null && !TextUtils.isEmpty(metadataOverlay.backdrop())) {
            return TmdbImageSelector.originalUrl(metadataOverlay.backdrop());
        }
        return tmdb;
    }

    private String displayHeaderSubtitle() {
        if (metadataOverlay != null && metadataOverlay.year() > 0) {
            return TmdbDetailLabels.headerSubtitle(String.valueOf(metadataOverlay.year()));
        }
        return buildSubtitle();
    }

    private String displayYear() {
        if (metadataOverlay != null && metadataOverlay.year() > 0) return String.valueOf(metadataOverlay.year());
        return yearLabel();
    }

    private String displayGenre() {
        if (metadataOverlay != null && !TextUtils.isEmpty(metadataOverlay.genre())) return metadataOverlay.genre();
        return firstGenre();
    }

    private String displayRegion() {
        if (metadataOverlay != null && !TextUtils.isEmpty(metadataOverlay.region())) return metadataOverlay.region();
        return firstCountry();
    }

    private String displayOverlayOverview() {
        if (metadataOverlay != null && !TextUtils.isEmpty(metadataOverlay.overview())) return metadataOverlay.overview();
        return displayOverview();
    }

    private void showManualTmdbMatchDialog() {
        if (!isTmdbNetworkAllowed()) return;
        if (!tmdbConfig.isReady()) {
            Notify.show(getString(R.string.detail_tmdb_need_key));
            return;
        }
        if (!isTmdbAllowedForCurrentSite()) {
            Notify.show(R.string.detail_tmdb_site_disabled);
            return;
        }
        binding.loading.setVisibility(View.VISIBLE);
        int generation = loadGeneration;
        int dialogGeneration = ++tmdbDialogGeneration;
        String query = getTmdbSearchQuery();
        String fallback = getNameText();
        detailTasks.submit(Task.largeExecutor(), () -> {
            try {
                List<TmdbItem> items = searchTmdbItems(query, fallback);
                runOnAliveUi(() -> {
                    if (generation != loadGeneration || dialogGeneration != tmdbDialogGeneration) {
                        binding.loading.setVisibility(View.GONE);
                        return;
                    }
                    binding.loading.setVisibility(View.GONE);
                    showTmdbMatchDialog(items, false);
                });
            } catch (Throwable e) {
                runOnAliveUi(() -> {
                    if (generation != loadGeneration || dialogGeneration != tmdbDialogGeneration) {
                        binding.loading.setVisibility(View.GONE);
                        return;
                    }
                    binding.loading.setVisibility(View.GONE);
                    Notify.show(TextUtils.isEmpty(e.getMessage()) ? getString(R.string.detail_tmdb_empty) : e.getMessage());
                });
            }
        });
    }

    private TmdbItem getCachedTmdbMatch() {
        if (!isTmdbAllowedForCurrentSite()) return null;
        TmdbMatchCache cache = Setting.getTmdbMatchCache();
        // 手动选择优先，且不做标题兼容性校验：用户之所以手动选，正是因为标题解析结果不对。
        TmdbItem manual = cache.findManual(getKeyText(), getIdText(), getTmdbRawTitle(), TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()));
        if (manual != null) return manual;
        TmdbItem item = cache.find(getKeyText(), getIdText(), getTmdbRawTitle(), TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()));
        if (!isCachedTmdbMatchCompatible(item)) return null;
        return item;
    }

    private boolean isCachedTmdbMatchCompatible(TmdbItem item) {
        if (item == null || TextUtils.isEmpty(item.getTitle())) return false;
        String parsedTitle = new MediaTitleParser().cleanTitle(getTmdbRawTitle());
        if (TextUtils.isEmpty(parsedTitle)) return true;
        boolean compatible = normalize(item.getTitle()).equals(normalize(parsedTitle));
        if (!compatible) logTmdbMatch("缓存匹配跳过：缓存标题=%s，当前解析标题=%s，原始标题=%s", item.getTitle(), parsedTitle, getTmdbRawTitle());
        return compatible;
    }

    private boolean canMatchTmdb() {
        return isTmdbNetworkAllowed() && tmdbConfig != null && tmdbConfig.isReady() && isTmdbAllowedForCurrentSite();
    }

    private boolean isTmdbAllowedForCurrentSite() {
        if (tmdbConfig == null) return false;
        if (WebHomeInlineVodStore.KEY.equals(getKeyText())) return TmdbSitePolicy.isEnabled(tmdbConfig, getKeyText(), getIdText());
        Site site = getCurrentSite();
        if (site != null && !site.isEmpty()) return tmdbConfig.isSiteEnabled(site.getKey(), site.getName());
        return TmdbSitePolicy.isEnabled(tmdbConfig, getKeyText(), getIdText());
    }

    private boolean isManualTmdbMatch() {
        return isTmdbAllowedForCurrentSite()
                && Setting.getTmdbMatchCache().isManual(getKeyText(), getIdText(), getTmdbRawTitle());
    }

    private void saveTmdbMatch(TmdbItem item) {
        if (item == null || item.getTmdbId() <= 0) return;
        // 读-改-写要整体互斥：自动匹配在后台线程写，手动选择在主线程写，
        // 不加锁会让后到的自动结果基于旧快照覆盖掉刚落盘的手动选择。
        synchronized (Setting.class) {
            TmdbMatchCache cache = Setting.getTmdbMatchCache();
            cache.put(getKeyText(), getIdText(), getTmdbRawTitle(), item, TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()));
            Setting.putTmdbMatchCache(cache);
        }
    }

    /** 记录用户手动选定的 TMDB 条目，覆盖此前的自动匹配并锁定后续自动写入。 */
    private void saveManualTmdbMatch(TmdbItem item) {
        if (item == null || item.getTmdbId() <= 0) return;
        List<String> aliases = tmdbSourceTitleAliases();
        synchronized (Setting.class) {
            TmdbMatchCache cache = Setting.getTmdbMatchCache();
            cache.putManual(getKeyText(), getIdText(), aliases, item, TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()));
            Setting.putTmdbMatchCache(cache);
        }
    }

    /**
     * 站源标题在富集后会被改写，手动绑定要覆盖所有可能作为读取键的别名。
     * 别名只取站源侧信号，且与 getTmdbRawTitle() 的优先级一一对应：
     * vod.getName() 在富集后已是"上一次"的 TMDB 标题，把它当别名写进去会留下一条
     * 指向旧条目的精确键（A→B→C 连续切换后 key(标题A) 仍指向 B），历史记录里存的
     * 正是那个旧标题，History.resolveTmdbIdentity 反查就会读回旧选择。
     * 因此只在 sourceVodName 为空、即它确实是读取键时才纳入。
     */
    private List<String> tmdbSourceTitleAliases() {
        List<String> aliases = new ArrayList<>();
        addTmdbSourceTitleAlias(aliases, sourceVodName);
        if (aliases.isEmpty()) addTmdbSourceTitleAlias(aliases, vod == null ? "" : vod.getName());
        addTmdbSourceTitleAlias(aliases, getNameText());
        return aliases;
    }

    private void addTmdbSourceTitleAlias(List<String> aliases, String title) {
        if (TextUtils.isEmpty(title) || aliases.contains(title)) return;
        aliases.add(title);
    }

    private void saveManualTmdbLearning(TmdbItem item) {
        if (item == null || item.getTitle().isEmpty()) return;
        String rawTitle = !TextUtils.isEmpty(sourceVodName) ? sourceVodName : vod != null ? vod.getName() : getNameText();
        MediaTitleParser parser = new MediaTitleParser();
        MediaTitleLearningStore.load().putManual(
                getKeyText(),
                getIdText(),
                rawTitle,
                parser.cleanTitle(rawTitle),
                item.getTitle(),
                item.getMediaType(),
                parser.firstYear(vod == null ? "" : vod.getYear()),
                parser.seasonNumber(rawTitle),
                MediaTitleLearningExample.SOURCE_TMDB_MANUAL);
    }

    private String getTmdbSearchQuery() {
        String tmdbTitle = matchedTmdbTitle();
        if (!TextUtils.isEmpty(tmdbTitle)) return tmdbTitle;
        if (vod != null && !TextUtils.isEmpty(vod.getName())) return cleanTmdbSearchQuery(vod.getName());
        return cleanTmdbSearchQuery(getNameText());
    }

    private AutoTmdbMatch searchResolvedTmdbMatch() throws Exception {
        return searchResolvedTmdbMatch(getTmdbRawTitle(), vod);
    }

    private AutoTmdbMatch searchResolvedTmdbMatch(String rawTitle, @Nullable Vod sourceVod) throws Exception {
        String searchKeyword = getTmdbSearchKeyword();
        MediaTitleRequest request = buildTmdbTitleRequest(rawTitle, sourceVod, searchKeyword, false);
        MediaTitleResolver resolver = new MediaTitleResolver();
        List<String> attempted = new ArrayList<>();
        MediaTitleResolution resolution = resolver.resolve(request);
        AutoTmdbMatch match = searchResolvedTmdbMatch(rawTitle, resolution, attempted);
        if (match.item() != null) return match;
        AutoTmdbMatch keywordMatch = searchResolvedTmdbMatch(rawTitle, searchKeyword, attempted);
        if (keywordMatch.item() != null) return keywordMatch;
        List<String> cleanedTitles = resolver.queryCleanedTitles(request, 4);
        logTmdbMatch("清洗标题兜底：原始标题=%s，候选=%s", rawTitle, cleanedTitles);
        AutoTmdbMatch cleanedMatch = searchResolvedTmdbMatch(rawTitle, cleanedTitles, MediaTitleResolution.SOURCE_CLEANED, attempted);
        if (cleanedMatch.item() != null) return cleanedMatch;
        MediaTitleRequest aiRequest = buildTmdbTitleRequest(rawTitle, sourceVod, searchKeyword, true);
        MediaTitleResolution fallback = resolver.resolveWithAiFallback(aiRequest);
        logTmdbMatch("AI 标题兜底：source=%s，原始标题=%s，候选=%s", fallback.getSource(), rawTitle, fallback.queryTitles());
        AutoTmdbMatch fallbackMatch = searchResolvedTmdbMatch(rawTitle, fallback, attempted);
        if (!fallbackMatch.items().isEmpty()) return fallbackMatch;
        if (!cleanedMatch.items().isEmpty()) return cleanedMatch;
        if (!keywordMatch.items().isEmpty()) return keywordMatch;
        return !match.items().isEmpty() ? match : fallbackMatch;
    }

    /** 搜索关键词兜底：卡片名称匹配失败后，用用户当时输入的搜索词再匹配一次。 */
    private AutoTmdbMatch searchResolvedTmdbMatch(String rawTitle, String searchKeyword, List<String> attempted) throws Exception {
        if (TextUtils.isEmpty(searchKeyword)) return new AutoTmdbMatch(null, List.of());
        logTmdbMatch("搜索词兜底：原始标题=%s，搜索关键词=%s", rawTitle, searchKeyword);
        return searchResolvedTmdbMatch(rawTitle, List.of(searchKeyword), SOURCE_SEARCH_KEYWORD, attempted);
    }

    private AutoTmdbMatch searchResolvedTmdbMatch(String rawTitle, MediaTitleResolution resolution, List<String> attempted) throws Exception {
        return searchResolvedTmdbMatch(rawTitle, automaticTmdbQueries(resolution, rawTitle), resolution.getSource(), attempted);
    }

    private AutoTmdbMatch searchResolvedTmdbMatch(String rawTitle, List<String> titles, String source, List<String> attempted) throws Exception {
        List<TmdbItem> lastItems = new ArrayList<>();
        for (String title : titles) {
            String query = cleanTmdbSearchQuery(title);
            if (TextUtils.isEmpty(query) || containsQuery(attempted, query)) continue;
            attempted.add(query);
            List<TmdbItem> items = searchTmdbItems(query, title);
            lastItems = items;
            logTmdbMatch("搜索完成：原始标题=%s，解析来源=%s，候选标题=%s，实际搜索词=%s，返回数量=%d", rawTitle, source, title, query, items.size());
            TmdbItem item = chooseTmdbMatch(items, query, null);
            if (item == null) {
                SplitYearSearch split = searchSplitYearTmdbItems(query, null);
                if (split != null) {
                    lastItems = split.items();
                    item = chooseTmdbMatch(lastItems, split.query(), null);
                }
            }
            if (item != null) return new AutoTmdbMatch(item, lastItems);
        }
        return new AutoTmdbMatch(null, lastItems);
    }

    private MediaTitleRequest buildTmdbTitleRequest(String rawTitle, @Nullable Vod sourceVod, String searchKeyword, boolean allowAi) {
        Vod detailVod = sourceVod != null ? sourceVod : vod;
        return MediaTitleRequest.builder()
                .siteKey(getKeyText())
                .vodId(getIdText())
                .rawTitle(rawTitle)
                .rawRemarks(detailVod == null ? getMarkText() : coalesce(detailVod.getRemarks(), getMarkText()))
                .searchKeyword(searchKeyword)
                .vodYear(detailVod == null ? "" : detailVod.getYear())
                .source(MediaTitleLearningExample.SOURCE_TMDB_AUTO)
                .allowAi(allowAi)
                .build();
    }

    private String getTmdbRawTitle() {
        return !TextUtils.isEmpty(sourceVodName) ? sourceVodName : vod != null && !TextUtils.isEmpty(vod.getName()) ? vod.getName() : getNameText();
    }

    private String getTmdbSearchKeyword() {
        return Objects.toString(getIntent().getStringExtra("search_keyword"), "");
    }

    private List<String> automaticTmdbQueries(MediaTitleResolution resolution, String rawTitle) {
        List<String> result = new ArrayList<>();
        for (String title : resolution.queryTitles()) {
            if (TextUtils.isEmpty(title)) continue;
            if (title.equals(rawTitle) && shouldSkipRawTmdbQuery(rawTitle, resolution)) continue;
            addQuery(result, title);
        }
        if (result.isEmpty()) addQuery(result, rawTitle);
        return result;
    }

    private boolean shouldSkipRawTmdbQuery(String rawTitle, MediaTitleResolution resolution) {
        String canonical = resolution.getCanonicalTitle();
        return !TextUtils.isEmpty(rawTitle)
                && !TextUtils.isEmpty(canonical)
                && !normalize(rawTitle).equals(normalize(canonical));
    }

    private void addQuery(List<String> queries, String query) {
        String value = Objects.toString(query, "").trim();
        if (TextUtils.isEmpty(value) || containsQuery(queries, value)) return;
        queries.add(value);
    }

    private boolean containsQuery(List<String> queries, String query) {
        for (String item : queries) if (item.equalsIgnoreCase(query)) return true;
        return false;
    }

    private void searchTmdb(String keyword, TmdbSearchDialog dialog) {
        dialog.loading();
        int generation = loadGeneration;
        int dialogGeneration = ++tmdbDialogGeneration;
        detailTasks.submit(Task.largeExecutor(), () -> {
            try {
                String query = cleanTmdbSearchQuery(keyword);
                List<TmdbItem> items = searchTmdbItems(query, keyword);
                runOnAliveUi(() -> {
                    if (generation != loadGeneration || dialogGeneration != tmdbDialogGeneration) return;
                    dialog.updateItems(items);
                });
            } catch (Throwable e) {
                runOnAliveUi(() -> {
                    if (generation != loadGeneration || dialogGeneration != tmdbDialogGeneration) return;
                    dialog.updateItems(new ArrayList<>());
                    Notify.show(TextUtils.isEmpty(e.getMessage()) ? getString(R.string.detail_tmdb_empty) : e.getMessage());
                });
            }
        });
    }

    private void scheduleManualTmdbEpisodeRebind(int generation, TmdbItem item) {
        pendingManualTmdbEpisodeRebindGeneration = generation;
        pendingManualTmdbEpisodeRebindItem = item;
        if (hasWindowFocus()) flushPendingManualTmdbEpisodeRebind();
    }

    private void flushPendingManualTmdbEpisodeRebind() {
        int generation = pendingManualTmdbEpisodeRebindGeneration;
        TmdbItem item = pendingManualTmdbEpisodeRebindItem;
        if (generation < 0 || item == null) return;
        pendingManualTmdbEpisodeRebindGeneration = -1;
        pendingManualTmdbEpisodeRebindItem = null;
        if (isFinishing() || isDestroyed()) return;
        binding.episodeContainer.postOnAnimation(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (generation != tmdbApplyGeneration || !isSameTmdbItem(item, matchedTmdbItem)) return;
            rerenderEpisodeViewportOnly(false, true, true);
        });
    }

    private void applyManualTmdb(TmdbItem item) {
        binding.loading.setVisibility(View.VISIBLE);
        int generation = loadGeneration;
        int applyGeneration = ++tmdbApplyGeneration;
        tmdbDialogGeneration++;
        sourceSearchGeneration++;
        pendingTmdbSeasonChoice = item != null && item.isTv() ? item : null;
        detailTasks.submit(Task.largeExecutor(), () -> {
            try {
                TmdbBundle bundle = loadTmdbBundle(item);
                runOnAliveUi(() -> {
                    if (generation != loadGeneration || applyGeneration != tmdbApplyGeneration || vod == null) {
                        // guard 失败时也要隐藏 loading，否则覆盖层会阻挡所有界面交互
                        binding.loading.setVisibility(View.GONE);
                        return;
                    }
                    resetManualTmdbPresentation();
                    // 必须先落盘：applyTmdbResultNow 里的 enrichVod 会把 vod.getName()
                    // 改写成 TMDB 标题，之后再取别名就会把 TMDB 标题当成站源标题记进去。
                    saveManualTmdbMatch(bundle.item());
                    applyTmdbResultNow(new TmdbLoadResult(bundle, List.of()));
                    scheduleManualTmdbEpisodeRebind(applyGeneration, bundle.item());
                    saveManualTmdbLearning(bundle.item());
                    maybeShowPendingTmdbSeasonDialog();
                    binding.loading.setVisibility(View.GONE);
                    Notify.show(R.string.detail_tmdb_match_saved);
                });
            } catch (Throwable e) {
                runOnAliveUi(() -> {
                    if (generation != loadGeneration || applyGeneration != tmdbApplyGeneration) {
                        binding.loading.setVisibility(View.GONE);
                        return;
                    }
                    binding.loading.setVisibility(View.GONE);
                    Notify.show(TextUtils.isEmpty(e.getMessage()) ? getString(R.string.detail_tmdb_empty) : e.getMessage());
                });
            }
        });
    }

    private void resetManualTmdbPresentation() {
        tmdbEpisodeDetailGeneration++;
        selectedEpisode = null;
        selectedSeasonNumber = -1;
        lastEpisodeMediaSeason = Integer.MIN_VALUE;
        clearEpisodeRenderCaches();
        resetEpisodeRange();
        tmdbSeasonEpisodes.clear();
        tmdbSeasonCast.clear();
        tmdbSeasonPhotos.clear();
        loadingSeasons.clear();
        if (episodeAdapter != null) {
            episodeAdapter.setFallbackStillUrl("");
            episodeAdapter.setItems(List.of(), Map.of(), null);
        }
        if (episodePhotoAdapter != null) episodePhotoAdapter.setItems(List.of());
        if (castAdapter != null) castAdapter.setItems(List.of());
        if (creatorAdapter != null) creatorAdapter.setItems(List.of());
        if (relatedAdapter != null) relatedAdapter.setItems(List.of());
        if (relatedVideoAdapter != null) relatedVideoAdapter.setItems(List.of());
        relatedVideoItems.clear();
        relatedVideoLoading = false;
        relatedVideoContextKey = "";
        relatedVideoGeneration++;
        if (personalTmdbAdapter != null) personalTmdbAdapter.setItems(List.of());
        if (personalDoubanAdapter != null) personalDoubanAdapter.setItems(List.of());
        if (personalAiAdapter != null) personalAiAdapter.setItems(List.of());
    }

    private void enrichVod() {
        if (matchedTmdbItem != null) {
            String title = matchedTmdbTitle();
            if (!TextUtils.isEmpty(title)) vod.setName(title);
            if (!TextUtils.isEmpty(matchedTmdbItem.getPosterUrl())) vod.setPic(matchedTmdbItem.getPosterUrl());
        }
        String overview = tmdbOverview();
        if (!TextUtils.isEmpty(overview)) vod.setContent(overview);
        if (matchedTmdbDetail == null) return;
        String poster = tmdbService.image(tmdbConfig.getImageBase(), string(matchedTmdbDetail, "poster_path"));
        if (!TextUtils.isEmpty(poster)) {
            vod.setPic(poster);
        } else if ((TextUtils.isEmpty(vod.getPic()) || vod.getPic().startsWith("data:")) && matchedTmdbItem != null) {
            vod.setPic(matchedTmdbItem.getPosterUrl());
        }
        if (TextUtils.isEmpty(vod.getDirector())) {
            String director = firstCrew("Director");
            if (!TextUtils.isEmpty(director)) vod.setDirector(director);
        }
    }

    private void bindPage() {
        binding.contentPanel.setVisibility(View.VISIBLE);
        bindBackdrop();
        bindHeader();
        bindMeta();
        bindRatings();
        bindOverview();
        bindSource();
        bindRelates();
        bindFlags();
        loadRelatedVideosForCurrentContext();
        bindTmdbSection();
        loadPersonalRecommendations();
        updateKeepState();
        updateFollowingState();
        requestDetailPlayFocus();
    }

    private void requestDetailPlayFocus() {
        if (Util.isMobile() || isInlinePlayerMode() || binding.play.getVisibility() != View.VISIBLE) return;
        binding.play.post(() -> {
            if (!isFinishing() && binding != null && binding.play.getVisibility() == View.VISIBLE && !isInlinePlayerMode()) binding.play.requestFocus();
        });
    }

    private void bindInitialArtwork() {
        String initialTmdbPoster = getTmdbPosterText();
        ImgUtil.load(getNameText(), TextUtils.isEmpty(initialTmdbPoster) ? getPicText() : TmdbImageSelector.heroPosterTier(initialTmdbPoster), binding.poster);
        bindBackdropImage(getNameText(), getBackdropText(), getPicText());
    }

    /**
     * 图集/剧照 rail 统一降到官方 backdrop 档位 {@code w780}。
     * <p>
     * rail 只显示缩略图，原图会白下 8 倍以上字节（实测 backdrop original 982,744B / w780 48,585B）。
     * 全屏查看与保存图片走 {@link #highResTmdbImage} 升级回 original，观感不变。
     */
    private void setRailPhotos(@Nullable List<String> photos) {
        detailTmdbPhotos.clear();
        if (photos == null) return;
        for (String url : photos) detailTmdbPhotos.add(TmdbImageSelector.photoTier(url));
    }

    /**
     * 海报 rail 统一降到官方 poster 档位 {@code w500}（实测 original 1,187,694B / w500 85,680B），
     * 全屏查看与保存仍升级回 original。
     */
    private void setRailPosters(@Nullable List<String> posters) {
        detailTmdbPosters.clear();
        if (posters == null) return;
        for (String url : posters) detailTmdbPosters.add(TmdbImageSelector.posterTier(url));
    }

    private void bindBackdrop() {
        bindDisplayArtwork();
        episodeAdapter.setFallbackStillUrl(episodeFallbackStillUrl());
    }

    private void bindDisplayArtwork() {
        boolean wallpaperBackdrop = useAppWallpaperBackdrop();
        String title = displayTitle();
        bindBackdropImage(title, wallpaperBackdrop ? "" : displayBackdropUrl(), wallpaperBackdrop ? "" : vod.getPic());
        ImgUtil.load(title, displayPosterUrl(), binding.poster);
    }

    private String tmdbPosterUrl() {
        String fallback = coalesce(
                matchedTmdbItem == null ? "" : matchedTmdbItem.getPosterUrl(),
                getTmdbPosterText(),
                vod == null ? "" : vod.getPic(),
                getPicText());
        return TmdbImageSelector.heroPosterTier(TmdbImageSelector.poster(matchedTmdbDetail, tmdbConfig == null ? "" : tmdbConfig.getImageBase(), fallback));
    }

    private void bindBackdropImage(String title, String backdrop, String fallback) {
        boolean hasBackdrop = !TextUtils.isEmpty(backdrop) && !TextUtils.equals(backdrop, fallback);
        String image = hasBackdrop ? backdrop : fallback;
        refreshBackdropSurface();
        binding.hero.setVisibility(TextUtils.isEmpty(image) && !useAppWallpaperBackdrop() ? View.GONE : View.VISIBLE);
        cancelBackdropSlideRequest();
        if (TextUtils.isEmpty(image)) {
            ImgUtil.clear(binding.backdropFill);
            ImgUtil.clear(binding.backdrop);
            binding.backdrop.setVisibility(View.INVISIBLE);
            backdropSlideVisibleView = binding.backdropFill;
            bindBackdropSlideSource(title, "");
            return;
        }
        showStaticBackdropImage(title, image);
        bindBackdropSlideSource(title, image);
    }

    private void showStaticBackdropImage(String title, String image) {
        String highResImage = highResTmdbImage(image);
        backdropSlideVisibleView = binding.backdropFill;
        binding.backdropFill.setVisibility(View.VISIBLE);
        binding.backdropFill.setAlpha(backdropSlideAlpha());
        binding.backdropFill.setScaleType(backdropScaleType());
        binding.backdropFill.setTag(R.id.image, highResImage);
        binding.backdrop.setVisibility(View.INVISIBLE);
        ImgUtil.clear(binding.backdrop);
        loadBackdropImage(title, highResImage, binding.backdropFill);
    }

    private void loadBackdropImage(String title, String image, ImageView target) {
        try {
            String highResImage = highResTmdbImage(image);
            Object model = ImgUtil.getUrl(highResImage);
            if (model == null) {
                ImgUtil.clear(target);
                return;
            }
            target.setTag(R.id.image, highResImage);
            com.bumptech.glide.RequestBuilder<Drawable> request = Glide.with(target)
                    .load(model)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .dontAnimate();
            request = shouldCropBackdrop() ? request.centerCrop() : request.fitCenter();
            request.into(target);
        } catch (Throwable e) {
            ImgUtil.load(title, highResTmdbImage(image), target, shouldCropBackdrop());
        }
    }

    private void bindBackdropSlideSource(String title, String image) {
        backdropSlideTitle = TextUtils.isEmpty(title) ? "" : title;
        backdropSlidePrimary = highResTmdbImage(image);
        refreshBackdropSlideshow();
    }

    private void refreshBackdropSlideshow() {
        String current = currentBackdropSlideImage();
        cancelBackdropSlideRequest();
        backdropSlideItems.clear();
        backdropSlideFailures.clear();
        for (String photo : detailBackdropSlides) addBackdropSlideItem(photo);
        if (backdropSlideItems.isEmpty()) addBackdropSlideItem(backdropSlidePrimary);
        if (!backdropSlideItems.isEmpty() && !backdropSlideItems.contains(current)) {
            current = backdropSlideItems.get(0);
            backdropSlidePrimary = current;
            binding.hero.setVisibility(View.VISIBLE);
            showStaticBackdropImage(backdropSlideTitle, current);
        }
        backdropSlideIndex = Math.max(0, backdropSlideItems.indexOf(current));
        scheduleBackdropSlide(BACKDROP_SLIDE_DELAY_MS);
    }

    private void addBackdropSlideItem(String url) {
        String highResUrl = highResTmdbImage(url);
        if (TextUtils.isEmpty(highResUrl) || backdropSlideItems.contains(highResUrl)) return;
        backdropSlideItems.add(highResUrl);
    }

    private String currentBackdropSlideImage() {
        Object tag = visibleBackdropSlideView().getTag(R.id.image);
        return tag instanceof String ? (String) tag : backdropSlidePrimary;
    }

    private void scheduleBackdropSlide(long delayMillis) {
        App.removeCallbacks(backdropSlideNext);
        if (!canRunBackdropSlideshow()) return;
        App.post(backdropSlideNext, delayMillis);
    }

    private boolean canRunBackdropSlideshow() {
        return binding != null && canTouchUi() && Setting.isTmdbDetailBackdropSlide() && backdropSlideItems.size() > 1 && binding.hero.getVisibility() == View.VISIBLE;
    }

    private void loadNextBackdropSlide() {
        if (!canRunBackdropSlideshow() || backdropSlideLoading) return;
        int next = nextBackdropSlideIndex();
        if (next < 0 || next >= backdropSlideItems.size()) return;
        String url = highResTmdbImage(backdropSlideItems.get(next));
        Object model = ImgUtil.getUrl(url);
        if (model == null) {
            onBackdropSlideFailed(++backdropSlideGeneration, next, url);
            return;
        }
        int generation = ++backdropSlideGeneration;
        ImageView targetView = hiddenBackdropSlideView();
        prepareBackdropSlideTarget(targetView);
        backdropSlideLoading = true;
        backdropSlideLoadingView = targetView;
        try {
            com.bumptech.glide.RequestBuilder<Drawable> request = Glide.with(this)
                    .load(model)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .dontAnimate();
            request = shouldCropBackdrop() ? request.centerCrop() : request.fitCenter();
            request.listener(new RequestListener<Drawable>() {
                        @Override
                        public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                            targetView.post(() -> onBackdropSlideFailed(generation, next, url));
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                            targetView.post(() -> onBackdropSlideReady(generation, next, url, targetView));
                            return false;
                        }
                    })
                    .into(targetView);
        } catch (Throwable ignored) {
            onBackdropSlideFailed(generation, next, url);
        }
    }

    private void prepareBackdropSlideTarget(ImageView targetView) {
        targetView.setVisibility(View.INVISIBLE);
        targetView.setAlpha(backdropSlideAlpha());
        targetView.setScaleType(backdropScaleType());
        ImgUtil.clear(targetView);
    }

    private ImageView.ScaleType backdropScaleType() {
        return shouldCropBackdrop() ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER;
    }

    private void onBackdropSlideReady(int generation, int index, String url, ImageView targetView) {
        if (!isBackdropSlideRequestCurrent(generation, index, url) || targetView != backdropSlideLoadingView) return;
        ImageView oldView = visibleBackdropSlideView();
        backdropSlideLoadingView = null;
        backdropSlideLoading = false;
        backdropSlideFailures.remove(url);
        backdropSlideIndex = index;
        backdropSlideVisibleView = targetView;
        targetView.setTag(R.id.image, url);
        targetView.setAlpha(backdropSlideAlpha());
        targetView.setVisibility(View.VISIBLE);
        if (oldView != targetView) {
            oldView.setVisibility(View.INVISIBLE);
            ImgUtil.clear(oldView);
        }
        scheduleBackdropSlide(BACKDROP_SLIDE_DELAY_MS);
    }

    private ImageView visibleBackdropSlideView() {
        return backdropSlideVisibleView == binding.backdrop ? binding.backdrop : binding.backdropFill;
    }

    private ImageView hiddenBackdropSlideView() {
        return visibleBackdropSlideView() == binding.backdrop ? binding.backdropFill : binding.backdrop;
    }

    private float backdropSlideAlpha() {
        if (modeController.isCinemaStyle()) return lightTheme ? 1f : 0.9f;
        return lightTheme ? 1f : 0.5f;
    }

    private int nextBackdropSlideIndex() {
        int count = backdropSlideItems.size();
        if (count <= 1) return -1;
        for (int offset = 1; offset < count; offset++) {
            int index = (backdropSlideIndex + offset) % count;
            String url = backdropSlideItems.get(index);
            if (!backdropSlideFailures.contains(url)) return index;
        }
        backdropSlideFailures.clear();
        return (backdropSlideIndex + 1) % count;
    }

    private boolean isBackdropSlideRequestCurrent(int generation, int index, String url) {
        return generation == backdropSlideGeneration && canRunBackdropSlideshow() && index >= 0 && index < backdropSlideItems.size() && TextUtils.equals(url, backdropSlideItems.get(index));
    }

    private void onBackdropSlideFailed(int generation, int index, String url) {
        if (!isBackdropSlideRequestCurrent(generation, index, url)) return;
        backdropSlideLoading = false;
        clearBackdropSlideLoadingView();
        backdropSlideFailures.add(url);
        backdropSlideIndex = index;
        scheduleBackdropSlide(BACKDROP_SLIDE_RETRY_MS);
    }

    private void cancelBackdropSlideRequest() {
        App.removeCallbacks(backdropSlideNext);
        backdropSlideGeneration++;
        backdropSlideLoading = false;
        clearBackdropSlideLoadingView();
    }

    private void clearBackdropSlideLoadingView() {
        ImageView targetView = backdropSlideLoadingView;
        backdropSlideLoadingView = null;
        if (targetView == null || targetView == visibleBackdropSlideView()) return;
        targetView.setVisibility(View.INVISIBLE);
        ImgUtil.clear(targetView);
    }

    private String tmdbBackdropUrl() {
        if (matchedTmdbDetail != null) {
            List<String> backgrounds = TmdbImageSelector.backgrounds(matchedTmdbDetail, tmdbConfig.getImageBase(), tmdbConfig.getBackdropBase(), preferLandscapeBackground(), 1);
            if (!backgrounds.isEmpty()) return backgrounds.get(0);
        }
        String backdrop = matchedTmdbItem != null ? matchedTmdbItem.getBackdropUrl() : "";
        if (TextUtils.isEmpty(backdrop) && matchedTmdbDetail != null) {
            backdrop = tmdbService.image(tmdbConfig.getBackdropBase(), string(matchedTmdbDetail, "backdrop_path"));
        }
        return TmdbImageSelector.originalUrl(backdrop);
    }

    private boolean preferLandscapeBackground() {
        return ResUtil.getScreenWidth(this) >= ResUtil.getScreenHeight(this);
    }

    private boolean shouldCropBackdrop() {
        return true;
    }

    private boolean isCinemaStyle() {
        return modeController != null ? modeController.isCinemaStyle() : rawCinemaMode();
    }

    private boolean rawCinemaMode() {
        return getIntent().getIntExtra("detail_mode", Setting.getDetailOpenMode()) == Setting.DETAIL_OPEN_CINEMA || Setting.isTmdbCinemaStyle();
    }

    private ThemeColors currentThemeColors() {
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        return isCinemaStyle() ? ThemeColors.cinema(lightTheme) : colors;
    }

    private void refreshBackdropSurface() {
        applyBackdropSurface(currentThemeColors());
    }

    private void applyBackdropSurface(ThemeColors colors) {
        int backdropBackground = useAppWallpaperBackdrop() ? Color.TRANSPARENT : backdropFallbackBackground(colors);
        binding.root.setBackgroundColor(backdropBackground);
        binding.hero.setBackgroundColor(backdropBackground);
        binding.backdropFill.setBackgroundColor(backdropBackground);
        binding.backdrop.setBackgroundColor(backdropBackground);
    }

    private boolean useAppWallpaperBackdrop() {
        boolean hasExternalBackdrop = metadataOverlay != null && !TextUtils.isEmpty(metadataOverlay.backdrop());
        return vod != null && matchedTmdbDetail == null && !hasExternalBackdrop;
    }

    private int backdropFallbackBackground(ThemeColors colors) {
        return modeController.isPlayerMode() ? 0xFF0F141A : colors.background;
    }

    private String episodeFallbackStillUrl() {
        // 分集无专属剧照时按设备比例选兜底：宽屏优先横向剧照，窄屏优先纵向海报，
        // 首选比例缺图时退到另一种，避免宽卡片塞竖海报（只能看到人脸中段）。
        return EpisodeCardImagePolicy.fallbackFor(
                episodeFallbackLandscapeUrl(), episodeFallbackPortraitUrl(), preferLandscapeBackground());
    }

    private String episodeFallbackPortraitUrl() {
        String poster = tmdbPosterUrl();
        if (!TextUtils.isEmpty(poster)) return poster;
        if (vod != null && !TextUtils.isEmpty(vod.getPic())) return vod.getPic();
        return getPicText();
    }

    /**
     * 只认横向图：tmdbBackdropUrl() 内部已按设备比例在 backdrop/poster 间选过一次，
     * 窄屏时它会回竖海报，直接复用会让「窄屏缺海报退剧照」永远拿不到横图。
     */
    private String episodeFallbackLandscapeUrl() {
        if (matchedTmdbDetail != null && tmdbConfig != null) {
            List<String> backdrops = TmdbImageSelector.backdrops(matchedTmdbDetail, tmdbConfig.getBackdropBase(), 1);
            if (!backdrops.isEmpty()) return backdrops.get(0);
        }
        if (matchedTmdbItem != null) return TmdbImageSelector.originalUrl(matchedTmdbItem.getBackdropUrl());
        // 已有匹配条目时到此为止：applyManualTmdb() 换条目不重建 intent，退 tmdb_backdrop 会让
        // 上一条匹配的横图挡在当前条目的海报前面。完全没有匹配（原生源）才退它，此时它仍是进场
        // 条目自己的横图，且换条目走 setIntent 会刷新，宽卡片靠它免吃竖海报。
        return TmdbImageSelector.originalUrl(getBackdropText());
    }

    private void bindHeader() {
        overviewExpanded = false;
        binding.title.setText(displayTitle());
        binding.subtitle.setText(displayHeaderSubtitle());
        binding.subtitle.setVisibility(matchedTmdbItem == null ? View.GONE : View.VISIBLE);
        binding.sourceValue.setText(getString(R.string.detail_source_current, getSiteName()));
    }

    private void bindMeta() {
        binding.metaContainer.removeAllViews();
        if (matchedTmdbItem == null) addMetaChip(displayYear());
        addMetaChip(getMediaTypeLabel());
        TmdbEpisodeInfo episodeInfo = tmdbEpisodeInfo();
        addMetaChip(episodeInfo.detailText(this));
        if (!episodeInfo.isSeasonScoped()) {
            addMetaChip(currentSeasonContextLabel());
        }
        addMetaChip(displayGenre());
        addMetaChip(displayRegion());
        addMetaChip(certificationLabel());
        applyOverlayRating(metadataOverlay);
    }

    private int currentSeasonContextNumber() {
        List<Episode> episodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        List<Integer> availableSeasons = availableSeasonNumbers(episodes);
        if (availableSeasons.isEmpty()) return -1;
        if (availableSeasons.contains(selectedSeasonNumber)) return selectedSeasonNumber;
        return availableSeasons.size() == 1 ? availableSeasons.get(0) : -1;
    }

    private String currentSeasonContextLabel() {
        int season = currentSeasonContextNumber();
        return season < 0 ? "" : getString(R.string.detail_season_format, season);
    }

    private String detailSeasonButtonLabel() {
        int season = currentSeasonContextNumber();
        if (season < 0) {
            Integer resolved = tmdbSeasonChoiceResolution().getSelectedSeason();
            if (resolved != null) season = resolved;
        }
        return season < 0 ? getString(R.string.tmdb_season_button) : getString(R.string.detail_season_format, season);
    }

    private void refreshSeasonContext() {
        updateTmdbSeasonActionVisibility();
        bindMeta();
    }

    private void bindRatings() {
        String key = ratingDisplayKey();
        binding.ratingsContainer.setTag(key);
        binding.ratingsContainer.removeAllViews();
        binding.ratingsContainer.setVisibility(View.GONE);
        String tmdb = tmdbRatingValue();
        if (!TextUtils.isEmpty(tmdb)) addRatingChip(key, "TMDB", tmdb + "/10", 0xFF21D07A);
        addBoxOfficeChip(key);
        if (!isTmdbSourceOnly()) {
            fetchDoubanRating(key);
            fetchOmdbRating(key);
        }
        bindExternalLinks();
        applyOverlayRating(metadataOverlay);
    }

    private void bindExternalLinks() {
        clearExternalLinks();
        int count = 0;
        String mediaType = matchedTmdbItem != null && "tv".equalsIgnoreCase(matchedTmdbItem.getMediaType()) ? "tv" : "movie";
        int tmdbId = matchedTmdbItem == null ? 0 : matchedTmdbItem.getTmdbId();
        if (tmdbId > 0) count += addExternalLink("TMDB", "https://www.themoviedb.org/" + mediaType + "/" + tmdbId);
        String imdb = string(object(matchedTmdbDetail, "external_ids"), "imdb_id");
        if (!TextUtils.isEmpty(imdb)) count += addExternalLink("IMDB", "https://www.imdb.com/title/" + imdb);
        String title = ratingTitle();
        if (!TextUtils.isEmpty(title)) count += addExternalLink("豆瓣", "https://search.douban.com/movie/subject_search?search_text=" + android.net.Uri.encode(title));
        String query = externalSearchQuery(title);
        if (!TextUtils.isEmpty(query)) {
            count += addExternalLink("烂番茄", "https://www.rottentomatoes.com/search?search=" + android.net.Uri.encode(query));
            count += addExternalLink("Metacritic", "https://www.metacritic.com/search/" + android.net.Uri.encode(query) + "/");
        }
        binding.externalLinksTitle.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        binding.externalLinksContainer.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
    }

    private void refreshDetailThemeDynamicViews() {
        styleMetaChips();
        styleExternalLinks();
        if (vod == null) return;
        renderFlagSelection();
        updateSeasonButtonStates();
        updateEpisodeRangeButtonStates();
    }

    private void clearExternalLinks() {
        binding.externalLinksContainer.removeAllViews();
        binding.externalLinksTitle.setVisibility(View.GONE);
        binding.externalLinksContainer.setVisibility(View.GONE);
    }

    private String externalSearchQuery(String title) {
        if (TextUtils.isEmpty(title)) return "";
        int year = ratingYear();
        return year <= 0 || title.contains(String.valueOf(year)) ? title : title + " " + year;
    }

    private int addExternalLink(String name, String url) {
        if (TextUtils.isEmpty(name) || TextUtils.isEmpty(url)) return 0;
        ThemeColors colors = currentThemeColors();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(ResUtil.dp2px(12), ResUtil.dp2px(10), ResUtil.dp2px(12), ResUtil.dp2px(10));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnFocusChangeListener((view, focused) -> styleExternalLinkRow(view, currentThemeColors()));
        row.setOnKeyListener((view, keyCode, event) -> onDetailExternalLinksKey(view, event));
        row.setOnClickListener(view -> openExternalLink(url));

        TextView label = new TextView(this);
        label.setText(name);
        label.setTextSize(14f);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_open);
        row.addView(icon, new LinearLayout.LayoutParams(ResUtil.dp2px(20), ResUtil.dp2px(20)));
        styleExternalLinkRow(row, colors);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (binding.externalLinksContainer.getChildCount() > 0) params.topMargin = ResUtil.dp2px(8);
        binding.externalLinksContainer.addView(row, params);
        return 1;
    }

    private void styleExternalLinks() {
        if (binding == null || binding.externalLinksContainer == null) return;
        ThemeColors colors = currentThemeColors();
        for (int i = 0; i < binding.externalLinksContainer.getChildCount(); i++) {
            styleExternalLinkRow(binding.externalLinksContainer.getChildAt(i), colors);
        }
    }

    private void styleExternalLinkRow(View view, ThemeColors colors) {
        if (!(view instanceof LinearLayout row)) return;
        boolean focused = row.hasFocus();
        GradientDrawable background = new GradientDrawable();
        background.setColor(modeController.isCinemaStyle() ? TmdbCinemaTheme.palette(lightTheme).ratingChip() : colors.chip);
        background.setCornerRadius(ResUtil.dp2px(10));
        background.setStroke(focused ? focusRingWidthPx() : ResUtil.dp2px(CHIP_STROKE_DP), focused ? focusStroke() : colors.line);
        row.setBackground(background);
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child instanceof TextView label) label.setTextColor(colors.primary);
            if (child instanceof ImageView icon) icon.setColorFilter(colors.secondary);
        }
    }

    private void openExternalLink(String url) {
        if (TextUtils.isEmpty(url)) return;
        if (Util.isLeanback()) {
            ChoiceDialog.showSingle(this, R.string.detail_external_open_title,
                    new CharSequence[]{getString(R.string.detail_external_open_builtin), getString(R.string.detail_external_open_external)},
                    -1, which -> {
                        if (which == 0) openExternalLinkBuiltIn(url);
                        else openExternalLinkExternal(url);
                    });
            return;
        }
        openExternalLinkExternal(url);
    }

    private void openExternalLinkBuiltIn(String url) {
        if (!WebViewUtil.support()) {
            openExternalLinkExternal(url);
            return;
        }
        try {
            startActivity(CatWebActivity.browserIntent(this, url,
                    getString(R.string.tmdb_external_links_label),
                    getString(R.string.detail_external_opening)));
        } catch (Throwable ignored) {
            // WebView 容器临时起不来时仍回退到系统浏览器，避免链接完全不可达。
            openExternalLinkExternal(url);
        }
    }

    private void openExternalLinkExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable e) {
            Notify.show(R.string.detail_external_open_failed);
        }
    }

    private void addRatingChip(String key, String platform, String value, int color) {
        if (TextUtils.isEmpty(platform) || TextUtils.isEmpty(value)) return;
        if (!(binding.ratingsContainer.getTag() instanceof String) || !key.equals(binding.ratingsContainer.getTag())) return;
        TextView existing = findRatingChip(platform);
        if (existing != null) {
            existing.setTag(new RatingChipTag(platform, color));
            existing.setText(platform + "  " + value);
            styleDetailRatingChip(existing, color);
            syncLegacyRatingVisibility();
            return;
        }
        TextView chip = new TextView(this);
        chip.setTag(new RatingChipTag(platform, color));
        chip.setText(platform + "  " + value);
        chip.setTextSize(12f);
        chip.setTypeface(null, android.graphics.Typeface.BOLD);
        chip.setIncludeFontPadding(false);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(ResUtil.dp2px(10), ResUtil.dp2px(7), ResUtil.dp2px(10), ResUtil.dp2px(7));
        styleDetailRatingChip(chip, color);
        FlexboxLayout.LayoutParams params = new FlexboxLayout.LayoutParams(FlexboxLayout.LayoutParams.WRAP_CONTENT, FlexboxLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, ResUtil.dp2px(8), ResUtil.dp2px(8));
        chip.setLayoutParams(params);
        binding.ratingsContainer.addView(chip);
        binding.ratingsContainer.setVisibility(View.VISIBLE);
        syncLegacyRatingVisibility();
    }

    private void styleDetailRatingChips() {
        if (binding == null || binding.ratingsContainer == null) return;
        for (int i = 0; i < binding.ratingsContainer.getChildCount(); i++) {
            View child = binding.ratingsContainer.getChildAt(i);
            if (child instanceof TextView text && child.getTag() instanceof RatingChipTag tag) styleDetailRatingChip(text, tag.color());
        }
    }

    private void styleDetailRatingChip(TextView chip, int color) {
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        GradientDrawable background = new GradientDrawable();
        background.setColor(lightTheme ? ratingChipBackground(colors) : 0x6610141A);
        background.setCornerRadius(ResUtil.dp2px(8));
        background.setStroke(ResUtil.dp2px(1), lightTheme ? colors.line : 0x33FFFFFF);
        chip.setBackground(background);
        chip.setTextColor(readableDetailRatingColor(color));
    }

    private int ratingChipBackground(ThemeColors colors) {
        return modeController.isCinemaStyle() ? TmdbCinemaTheme.palette(true).ratingChip() : colors.chip;
    }

    private int readableDetailRatingColor(int color) {
        if (!lightTheme) return color;
        if (color == 0xFF21D07A || color == 0xFF00B51D) return 0xFF0F7A4A;
        if (color == 0xFFF5C518 || color == 0xFFFFCC33) return 0xFF8A5A00;
        if (color == 0xFFFA320A) return 0xFFB42318;
        return color;
    }

    private TextView findRatingChip(String platform) {
        for (int i = 0; i < binding.ratingsContainer.getChildCount(); i++) {
            View child = binding.ratingsContainer.getChildAt(i);
            if (!(child instanceof TextView text)) continue;
            Object tag = child.getTag();
            if (tag instanceof RatingChipTag chip && platform.equals(chip.platform())) return text;
            if (platform.equals(tag)) return text;
        }
        return null;
    }

    private void fetchDoubanRating(String key) {
        if (isTmdbSourceOnly()) return;
        String title = ratingTitle();
        if (TextUtils.isEmpty(title)) return;
        String mediaType = matchedTmdbItem == null ? "" : matchedTmdbItem.getMediaType();
        int year = ratingYear();
        detailTasks.submit(Task.recommendationExecutor(), () -> {
            try {
                PersonalRecommendationService.DoubanRating rating = new PersonalRecommendationService().loadDoubanRating(title, mediaType, year);
                if (rating == null || rating.isEmpty()) return;
                String value = String.format(Locale.US, "%.1f/10", rating.getRating());
                runOnAliveUi(() -> addRatingChip(key, "豆瓣", value, 0xFF00B51D));
            } catch (Throwable ignored) {
            }
        });
    }

    private boolean showImdbRating() {
        return (metadataSession == null || !metadataSession.isBound())
                && MetadataPreferences.isImdbEnabled() && MetadataPreferences.isSourceEnabled(DetailMetadata.Source.TMDB)
                && MetadataPreferences.fieldRules().rule(MetadataFieldRules.Field.RATING).order().contains(MetadataFieldRules.Origin.IMDB);
    }

    private void fetchOmdbRating(String key) {
        long policyRevision = MetadataPreferences.policyRevision();
        if (isTmdbSourceOnly()) return;
        String imdb = string(object(matchedTmdbDetail, "external_ids"), "imdb_id");
        String omdbApiKey = tmdbConfig == null ? "" : tmdbConfig.getOmdbApiKey();
        if (TextUtils.isEmpty(imdb) || TextUtils.isEmpty(omdbApiKey)) return;
        detailTasks.submit(Task.recommendationExecutor(), () -> {
            try {
                JsonObject body = OmdbService.fetch(imdb, omdbApiKey);
                if (body == null || "False".equalsIgnoreCase(string(body, "Response"))) return;
                runOnAliveUi(() -> {
                    if (policyRevision != MetadataPreferences.policyRevision()) return;
                    addOmdbRatingChips(key, body);
                });
            } catch (Throwable ignored) {
            }
        });
    }

    private void addOmdbRatingChips(String key, JsonObject body) {
        String imdbRating = string(body, "imdbRating");
        if (OmdbService.rating(body) != null && showImdbRating()) addRatingChip(key, "IMDB", imdbRating + "/10", 0xFFF5C518);
        for (JsonElement element : array(body, "Ratings")) {
            if (!element.isJsonObject()) continue;
            JsonObject rating = element.getAsJsonObject();
            String source = string(rating, "Source");
            String value = string(rating, "Value");
            if (TextUtils.isEmpty(value) || "N/A".equalsIgnoreCase(value)) continue;
            if ("Rotten Tomatoes".equals(source)) addRatingChip(key, "烂番茄", value, 0xFFFA320A);
            else if ("Metacritic".equals(source)) addRatingChip(key, "Metacritic", value, 0xFFFFCC33);
        }
    }

    private void addBoxOfficeChip(String key) {
        if (matchedTmdbDetail == null || matchedTmdbItem == null) return;
        if (!"movie".equalsIgnoreCase(matchedTmdbItem.getMediaType())) return;

        long revenue = 0;
        try {
            if (matchedTmdbDetail.has("revenue") && !matchedTmdbDetail.get("revenue").isJsonNull()) {
                revenue = matchedTmdbDetail.get("revenue").getAsLong();
            }
        } catch (Exception ignored) {
        }

        if (revenue <= 0) return;

        String formatted = formatBoxOffice(revenue);
        addRatingChip(key, "票房", formatted, 0xFF9C27B0);
    }

    private String formatBoxOffice(long revenue) {
        if (revenue >= 1_000_000_000) {
            return String.format(Locale.US, "$%.2fB", revenue / 1_000_000_000.0);
        } else if (revenue >= 1_000_000) {
            return String.format(Locale.US, "$%.2fM", revenue / 1_000_000.0);
        } else {
            return String.format(Locale.US, "$%,d", revenue);
        }
    }

    private String ratingDisplayKey() {
        int tmdbId = matchedTmdbItem == null ? 0 : matchedTmdbItem.getTmdbId();
        return tmdbId + "|" + ratingTitle() + "|" + ratingYear();
    }

    private String tmdbRatingValue() {
        if (matchedTmdbDetail == null || !matchedTmdbDetail.has("vote_average") || matchedTmdbDetail.get("vote_average").isJsonNull()) return "";
        double value = matchedTmdbDetail.get("vote_average").getAsDouble();
        return value <= 0 ? "" : String.format(Locale.US, "%.1f", value);
    }

    private String ratingTitle() {
        return coalesce(matchedTmdbItem == null ? "" : matchedTmdbItem.getTitle(), vod == null ? "" : vod.getName(), getNameText());
    }

    private int ratingYear() {
        String year = yearLabel();
        if (TextUtils.isEmpty(year) || year.length() < 4) return 0;
        try {
            return Integer.parseInt(year.substring(0, 4));
        } catch (Throwable e) {
            return 0;
        }
    }

    private void bindOverview() {
        String overview = displayOverlayOverview();
        binding.overview.setText(overview);
        binding.overview.setVisibility(TextUtils.isEmpty(overview) ? View.GONE : View.VISIBLE);
        if (TextUtils.isEmpty(overview)) {
            binding.overviewToggle.setVisibility(View.GONE);
            return;
        }
        if (shouldShowFullOverview()) {
            overviewExpanded = true;
            binding.overviewToggle.setVisibility(View.GONE);
            binding.overview.setMaxLines(Integer.MAX_VALUE);
            binding.overview.setEllipsize(null);
            return;
        }
        applyOverviewState();
        binding.overview.post(() -> {
            if (isOverviewOverflowing()) {
                binding.overviewToggle.setVisibility(View.VISIBLE);
                applyOverviewState();
            } else {
                binding.overviewToggle.setVisibility(View.GONE);
                binding.overview.setMaxLines(Integer.MAX_VALUE);
                binding.overview.setEllipsize(null);
            }
        });
    }

    private List<TmdbItem> searchTmdbItems(String query, String fallback) throws Exception {
        List<TmdbItem> items = tmdbService.search(query, tmdbConfig);
        logTmdbMatch("TMDB 搜索：搜索词=%s，结果数=%d", query, items.size());
        String fallbackQuery = Objects.toString(fallback, "").trim();
        if (!items.isEmpty() || TextUtils.isEmpty(fallbackQuery) || query.equals(fallbackQuery)) {
            new TmdbMatcher(tmdbService, tmdbConfig).sortSearchResults(items, query);
            return items;
        }
        List<TmdbItem> fallbackItems = tmdbService.search(fallbackQuery, tmdbConfig);
        logTmdbMatch("TMDB 搜索回退：清洗后无结果，原始词=%s，结果数=%d", fallbackQuery, fallbackItems.size());
        new TmdbMatcher(tmdbService, tmdbConfig).sortSearchResults(fallbackItems, fallbackQuery);
        return fallbackItems;
    }

    @Nullable
    private SplitYearSearch searchSplitYearTmdbItems(String keyword, @Nullable Vod sourceVod) throws Exception {
        SplitYearQuery split = splitYearQuery(keyword, sourceVod);
        if (split == null) return null;
        List<TmdbItem> items = tmdbService.search(split.query(), tmdbConfig);
        logTmdbMatch("TMDB 拆年搜索：原始词=%s，拆分标题=%s，年份=%d，结果数=%d", keyword, split.query(), split.year(), items.size());
        return items.isEmpty() ? null : new SplitYearSearch(split.query(), split.year(), items);
    }

    private void toggleOverview() {
        if (binding.overviewToggle.getVisibility() != View.VISIBLE) return;
        overviewExpanded = !overviewExpanded;
        applyOverviewState();
    }

    private void applyOverviewState() {
        binding.overview.setMaxLines(overviewExpanded ? Integer.MAX_VALUE : 5);
        binding.overview.setEllipsize(overviewExpanded ? null : TextUtils.TruncateAt.END);
        binding.overviewToggle.setText(overviewExpanded ? R.string.detail_collapse : R.string.detail_expand);
    }

    private boolean shouldShowFullOverview() {
        return !Util.isMobile();
    }

    private boolean isOverviewOverflowing() {
        if (binding.overview.getLineCount() > 5) return true;
        android.text.Layout layout = binding.overview.getLayout();
        return layout != null && layout.getLineCount() >= 5 && layout.getEllipsisCount(layout.getLineCount() - 1) > 0;
    }

    /**
     * 相关作品：源在详情里给了 vod_relates（与 vod_play_from 同级）就画在线路上方。
     *
     * <p>TMDB 模式下这排同样要显示——数据是源给的，跟 TMDB 有没有匹配无关；源不给就整行 GONE，
     * 页面跟没有这个功能时一模一样。每格用小图标 + 自己的名字，点了开新的一层详情页。
     */
    private void bindRelates() {
        List<Vod> relates = vod == null ? java.util.Collections.<Vod>emptyList() : vod.getRelates();
        boolean has = relates != null && !relates.isEmpty();
        binding.relateBar.setVisibility(has ? View.VISIBLE : View.GONE);
        if (!has) {
            binding.relateMore.setVisibility(View.GONE);
            if (relateAdapter != null) relateAdapter.clear();
            return;
        }
        if (relateAdapter == null) {
            relateAdapter = new com.fongmi.android.tv.ui.adapter.RelateAdapter(this::onRelateClick);
            binding.relateList.setLayoutManager(new LinearLayoutManager(this, RecyclerView.HORIZONTAL, false));
            binding.relateList.setAdapter(relateAdapter);
            // 共用布局里的「更多」图标带着 focusableInTouchMode：触屏端要摘掉，否则第一次点击只挪焦点。
            binding.relateMore.setFocusable(Util.isLeanback());
            binding.relateMore.setFocusableInTouchMode(false);
            binding.relateMore.setOnClickListener(v -> com.fongmi.android.tv.ui.dialog.RelateGridDialog.show(this, relateAdapter.getItems(), vod == null ? "" : vod.getId(), this::onRelateClick));
        }
        relateAdapter.addAll(relates, vod == null ? "" : vod.getId());
        binding.relateList.post(() -> {
            if (binding == null) return;
            binding.relateMore.setVisibility(binding.relateList.canScrollHorizontally(1) ? View.VISIBLE : View.GONE);
        });
    }

    private void onRelateClick(Vod item) {
        if (item == null || TextUtils.isEmpty(item.getId())) return;
        // 开新层之前先把本页停住：后台播放默认开启时被盖住的实例会继续出声，上层已经是另一条详情，
        // 会形成两层同时在放。只暂停，不自动恢复——返回后由用户自己点播放。
        pauseForOverlayPlayback();
        if (item.isFolder()) {
            openRelateFolder(item);
            return;
        }
        // 开新的一层详情页，保持当前详情模式；返回键天然一层层退。
        SpiderDebug.log("tmdb-detail-flow", "relate open key=%s from=%s to=%s name=%s", getKey(), vod == null ? "" : vod.getId(), item.getId(), item.getName());
        TmdbDetailActivity.start(this, getKey(), item.getId(), item.getName(), item.getPic(), item.getRemarks(), null, getDetailMode());
    }

    /**
     * folder 类关联条目是二级目录，要走原生列表页；这两个页面在 leanback / mobile 两个 source set 里，
     * main 只能按类名反射调用（与其它 main 内跨端调用同样的做法）。
     */
    private void openRelateFolder(Vod item) {
        com.fongmi.android.tv.bean.Class type = new com.fongmi.android.tv.bean.Class();
        type.setTypeId(item.getId());
        type.setTypeName(item.getName());
        type.setTypeFlag("1");
        Result result = Result.type(App.gson().toJson(type));
        String clazz = Util.isLeanback() ? "com.fongmi.android.tv.ui.activity.VodActivity" : "com.fongmi.android.tv.ui.activity.FolderActivity";
        try {
            Class.forName(clazz).getMethod("start", android.app.Activity.class, String.class, Result.class).invoke(null, this, getKey(), result);
        } catch (Throwable e) {
            SpiderDebug.log("tmdb-detail-flow", "relate folder open failed clazz=%s error=%s", clazz, e);
            Notify.show("目录打开失败");
        }
    }

    private void bindSource() {
        boolean hasFlags = vod != null && vod.getFlags() != null && !vod.getFlags().isEmpty();
        binding.flagHeader.setVisibility(hasFlags ? View.VISIBLE : View.GONE);
        binding.flagScroll.setVisibility(hasFlags ? View.VISIBLE : View.GONE);
    }

    private void bindFlags() {
        binding.flagContainer.removeAllViews();
        int routeGeneration = ++seasonSourceRouteGeneration;
        List<Flag> flags = vod.getFlags();
        boolean hasFlags = flags != null && !flags.isEmpty();
        if (!hasFlags) {
            binding.episodeTitle.setVisibility(View.GONE);
            binding.episodeContainer.setVisibility(View.GONE);
            binding.seasonScroll.setVisibility(View.GONE);
            clearEpisodeRanges();
            binding.episodeEmpty.setVisibility(View.VISIBLE);
            updatePlayLabel();
            return;
        }
        Flag currentFlag = findInitialFlag(flags);
        // 原源历史里的稳定线路键来自上一次播放，可能对不上本次 worker 返回的线路顺序；
        // 对不上时退回首条线路，绝不因此让整页变成"暂无可用选集"。
        if (currentFlag == null && isOriginSession()) currentFlag = flags.get(0);
        selectedFlag = currentFlag;
        loadTmdbSeasonBinding();
        selectedEpisode = null;
        selectedSeasonNumber = getIntentPlaybackSeasonNumber();
        resetEpisodeRange();
        for (Flag flag : flags) {
            MaterialButton button = createChipButton(flag.getShow());
            setChipState(button, flag == currentFlag);
            button.setNextFocusDownId(R.id.episodeReverse);
            button.setOnKeyListener((view, keyCode, event) -> onDetailFlagKey(keyCode, event));
            button.setOnClickListener(view -> {
                cancelPendingInlinePlayback();
                playbackSelectionTouched = true;
                selectedFlag = flag;
                savePreferredFlag(flag);
                loadTmdbSeasonBinding();
                selectedEpisode = null;
                selectedSeasonNumber = -1;
                resetEpisodeRange();
                renderFlagSelection();
                renderEpisodes();
                // 这条线路只有名字、剧集留空（海阔长篇的章节分段）：切到它时才去取这一段。
                resolveLazyFlag(flag);
                refreshSeasonSourceRoutes();
                if (modeController.isFusionMode()) onPlay();
            });
            binding.flagContainer.addView(button);
        }
        bindSeasonSourceRoutes(routeGeneration);
        renderFlagSelection();
        renderEpisodes();
    }

    /**
     * 懒加载线路：详情里这条线路只有名字（剧集为空），用户切到它时才向源取一次。
     *
     * <p>海阔的长篇把章节切成「1-50 / 51-100…」若干段，每段是详情页上那排 chip 的一段，
     * 取一段就要替用户点一次 chip 重跑一次页面。十几段在详情里一次枚举完就是十几秒白屏，
     * 所以详情只给线路名，取哪段由用户决定。
     */
    private void resolveLazyFlag(Flag flag) {
        if (flag == null || flag.getEpisodes() == null || !flag.getEpisodes().isEmpty()) return;
        String key = getKeyText();
        String vodId = getIdText();
        String name = flag.getFlag();
        if (TextUtils.isEmpty(key) || TextUtils.isEmpty(vodId) || TextUtils.isEmpty(name)) return;
        int generation = loadGeneration;
        detailTasks.submit(() -> {
            Result line;
            try {
                line = SiteApi.lineContent(key, vodId, name);
            } catch (Throwable e) {
                com.github.catvod.crawler.SpiderDebug.log("tmdb-detail-flag", "懒加载线路失败 name=%s err=%s", name, e.toString());
                return;
            }
            Vod loaded = line == null || line.getList().isEmpty() ? null : line.getVod();
            Flag fresh = loaded == null || loaded.getFlags().isEmpty() ? null : loaded.getFlags().get(0);
            if (fresh == null || fresh.getEpisodes() == null || fresh.getEpisodes().isEmpty()) {
                com.github.catvod.crawler.SpiderDebug.log("tmdb-detail-flag", "懒加载线路取不到剧集 name=%s", name);
                return;
            }
            List<Episode> episodes = new ArrayList<>(fresh.getEpisodes());
            com.github.catvod.crawler.SpiderDebug.log("tmdb-detail-flag", "懒加载线路已取回 name=%s episodes=%d", name, episodes.size());
            runOnAliveUi(() -> {
                if (generation != loadGeneration) return;
                if (flag.getEpisodes() != null && !flag.getEpisodes().isEmpty()) return;
                flag.getEpisodes().addAll(episodes);
                if (selectedFlag == flag) renderEpisodes();
            });
        });
    }

    private void bindSeasonSourceRoutes(int routeGeneration) {
        // 原源模式只显示原源线路：混入当前配置的站源 chip 会误导用户更换来源。
        if (isOriginSession()) return;
        TmdbItem item = matchedTmdbItem != null ? matchedTmdbItem : initialTmdbItem;
        int seasonNumber = currentSeasonSourceScope();
        if (item == null || !item.isTv() || item.getTmdbId() <= 0 || seasonNumber < 0) return;
        int generation = loadGeneration;
        // 把当前站源和这次提交绑定，避免和后续换源写入的 intent 混用。
        String currentKey = getKeyText();
        detailTasks.submit(() -> {
            List<SourceMatch> sources = findSeasonHistorySources(item, seasonNumber);
            runOnAliveUi(() -> {
                if (generation != loadGeneration || routeGeneration != seasonSourceRouteGeneration || sources.isEmpty()) return;
                Set<String> usedLabels = new HashSet<>();
                for (SourceMatch source : sources) {
                    MaterialButton button = createChipButton(distinctChipLabel(seasonSourceRouteLabel(source, currentKey), usedLabels));
                    setChipState(button, false);
                    button.setNextFocusDownId(R.id.episodeReverse);
                    button.setOnKeyListener((view, keyCode, event) -> onDetailFlagKey(keyCode, event));
                    button.setOnClickListener(view -> switchSourceDetail(source, item));
                    binding.flagContainer.addView(button);
                }
            });
        });
    }

    /**
     * 这些 chip 混在线路行里，但点下去是换源而不是切线路，所以文字必须自带来源语义。
     * 同一站源的另一个入口（常见于按季拆条目）用条目名区分，避免和右侧“站源：X”重名。
     */
    private String seasonSourceRouteLabel(SourceMatch source, String currentKey) {
        String siteName = source.site().getDisplayName();
        if (!TextUtils.equals(source.site().getKey(), currentKey)) {
            return getString(R.string.detail_source_route_chip, siteName);
        }
        String entryName = source.vod() == null ? "" : source.vod().getName();
        if (TextUtils.isEmpty(entryName)) entryName = source.vod() == null ? "" : source.vod().getId();
        return getString(R.string.detail_source_route_chip_entry, TextUtils.isEmpty(entryName) ? siteName : entryName);
    }

    /**
     * 同站可能存在同名条目，重名的 chip 用户无法区分，只能盲点，所以追加序号。
     */
    private String distinctChipLabel(String label, Set<String> used) {
        if (used.add(label)) return label;
        for (int index = 2; ; index++) {
            String candidate = label + " (" + index + ")";
            if (used.add(candidate)) return candidate;
        }
    }

    private void refreshSeasonSourceRoutes() {
        int nativeFlagCount = vod == null || vod.getFlags() == null ? 0 : vod.getFlags().size();
        while (binding.flagContainer.getChildCount() > nativeFlagCount) {
            binding.flagContainer.removeViewAt(binding.flagContainer.getChildCount() - 1);
        }
        bindSeasonSourceRoutes(++seasonSourceRouteGeneration);
    }

    private void renderFlagSelection() {
        List<Flag> flags = vod.getFlags();
        for (int i = 0; i < binding.flagContainer.getChildCount() && i < flags.size(); i++) {
            View child = binding.flagContainer.getChildAt(i);
            if (child instanceof MaterialButton button) {
                setChipState(button, flags.get(i) == selectedFlag);
            }
        }
    }

    private com.fongmi.android.tv.bean.TmdbEpisodeMatchCache.Scope manualEpisodeScope() {
        return new com.fongmi.android.tv.bean.TmdbEpisodeMatchCache.Scope(VodConfig.getCid(),getKeyText(),getIdText(),
            sourceVodName == null ? "" : sourceVodName,selectedSeasonFlagKey());
    }

    private boolean prepareManualEpisodeSession() {
        if(matchedTmdbItem==null || !matchedTmdbItem.isTv() || selectedFlag==null
                || selectedFlag.getEpisodes()==null || selectedFlag.getEpisodes().isEmpty() || seasonNumbers.isEmpty()) {
            if(manualEpisodeSession!=null)manualEpisodeSession.discard(); manualEpisodeSession=null; return false;
        }
        var scope=manualEpisodeScope();
        if(manualEpisodeSession==null || !manualEpisodeSession.matches(scope,selectedFlag,matchedTmdbItem)) {
            if(manualEpisodeSession!=null)manualEpisodeSession.discard();
            Flag flag=selectedFlag; TmdbItem media=matchedTmdbItem; int generation=loadGeneration;
            manualEpisodeSession=new com.fongmi.android.tv.ui.dialog.TmdbEpisodeMatchDialog.Session(this,scope,flag,media,
                new HashMap<>(seasonEpisodeCounts),TmdbEpisodeMatcher.isVariety(matchedTmdbDetail),
                season->{
                    List<TmdbEpisode> cached=tmdbSeasonEpisodes.get(season);
                    if(cached!=null && !cached.isEmpty())return List.copyOf(cached);
                    if(!isTmdbNetworkAllowed())return List.of();
                    return tmdbService.episodes(tmdbService.season(media,season,tmdbConfig),tmdbConfig,media.getTmdbId(),season);
                },()->loadGeneration==generation && selectedFlag==flag && matchedTmdbItem==media,
                ()->{clearSeasonResolutionCache(); visibleEpisodeSource=null; renderEpisodes();});
        }
        return true;
    }

    private void refreshManualEpisodeMatches() {
        if(prepareManualEpisodeSession())manualEpisodeSession.refresh();
    }

    private void showEpisodeMatchMenu(Episode episode,int number,TmdbEpisode metadata,RecyclerView recycler) {
        if(prepareManualEpisodeSession() && manualEpisodeSession.showMenu(episode,()->selectInlineEpisode(episode),
                ()->showTmdbEpisodeDetail(episode,number,episode.getTmdbEpisode()!=null?episode.getTmdbEpisode():metadata,recycler)))return;
        showTmdbEpisodeDetail(episode,number,metadata,recycler);
    }

    private void renderEpisodes() {
        List<Episode> episodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        boolean hasEpisodes = episodes != null && !episodes.isEmpty();
        binding.episodeHeader.setVisibility(hasEpisodes ? View.VISIBLE : View.GONE);
        binding.episodeContainer.setVisibility(hasEpisodes ? View.VISIBLE : View.GONE);
        binding.episodeEmpty.setVisibility(hasEpisodes ? View.GONE : View.VISIBLE);
        if (!hasEpisodes) {
            refreshSeasonContext();
            binding.seasonScroll.setVisibility(View.GONE);
            clearEpisodeRanges();
            renderedEpisodeRangeIndex = -1;
            binding.episodeSkeleton.setVisibility(View.GONE);
            episodeAdapter.setItems(List.of(), Map.of(), null);
            updatePlayLabel();
            loadRelatedVideosForCurrentContext();
            return;
        }
        if (selectedEpisode == null) {
            selectedEpisode = findIntentPlaybackEpisode(selectedFlag);
            String remarks = history != null ? history.getVodRemarks() : "";
            if (selectedEpisode == null) selectedEpisode = findEpisodeByUrl(history == null ? "" : history.getEpisodeUrl(), selectedFlag.getEpisodes());
            if (selectedEpisode == null) selectedEpisode = selectedFlag.find(remarks, getMarkText().isEmpty());
            // 三条身份通道（intent URL / 历史 URL / 历史备注）全失败时才退到第一集，这是最后兜底。
            if (selectedEpisode == null) selectedEpisode = episodes.get(0);
        }
        List<Integer> availableSeasons = availableSeasonNumbers(episodes);
        // seasonForEpisode 在可选季非空时必返回其中之一（其唯一返回 -1 的路径是可选季为空），
        // 因此这里不需要再判断季号是否落在可选季内，也不存在"选不到集"的分支：
        // selectedEpisode 已由上一段四通道兜到首集，恒非空。
        selectedSeasonNumber = availableSeasons.isEmpty() ? -1 : seasonForEpisode(selectedEpisode, episodes);
        refreshSeasonContext();
        List<Episode> visibleEpisodes = visibleEpisodes(episodes);
        renderSeasonSelection();
        bindSeasonEpisodes(episodes);
        refreshCurrentHistoryEpisodeTitle();
        boolean shouldRefreshTmdbSection = shouldRefreshEpisodeMediaSection(episodes);
        List<Episode> displayEpisodes = new ArrayList<>(visibleEpisodes);
        if (episodeReverse) Collections.reverse(displayEpisodes);
        List<EpisodeRangePolicy.Range> episodeRanges = buildCardEpisodeRanges(displayEpisodes, selectedEpisode);
        episodeRangeIndex = resolveEpisodeRangeIndex(episodeRanges);
        renderEpisodeRanges(episodeRanges);
        List<Episode> pagedDisplayEpisodes = episodeRanges.size() > 1 ? EpisodeRangePolicy.slice(displayEpisodes, episodeRanges.get(episodeRangeIndex)) : displayEpisodes;
        Map<Episode, Integer> episodeNumbers = episodeNumbers(pagedDisplayEpisodes, episodes);
        updateEpisodeToolButtons();
        applyEpisodeViewport(pagedDisplayEpisodes, episodeNumbers, true);
        renderedEpisodeRangeIndex = episodeRanges.size() > 1 ? episodeRangeIndex : -1;
        if (shouldRefreshTmdbSection) bindTmdbSection();
        loadRelatedVideosForCurrentContext();
    }

    private List<EpisodeRangePolicy.Range> buildCardEpisodeRanges(List<Episode> episodes, Episode selected) {
        List<EpisodeRangePolicy.Range> ranges = EpisodeRangePolicy.build(episodes.size(), episodes.indexOf(selected), episodeReverse, episodeCardPageMaxSize());
        // 修正分组范围标签：用实际集号而非列表索引
        List<Episode> allEpisodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        if (allEpisodes != null && !allEpisodes.isEmpty()) {
            Map<Episode, Integer> numbers = episodeNumbers(episodes, allEpisodes);
            List<EpisodeRangePolicy.Range> correctedRanges = new ArrayList<>();
            for (EpisodeRangePolicy.Range range : ranges) {
                List<Episode> rangeEpisodes = EpisodeRangePolicy.slice(episodes, range);
                if (rangeEpisodes.isEmpty()) {
                    correctedRanges.add(range);
                    continue;
                }
                Episode first = rangeEpisodes.get(0);
                Episode last = rangeEpisodes.get(rangeEpisodes.size() - 1);
                int firstNumber = numbers.getOrDefault(first, range.start() + 1);
                int lastNumber = numbers.getOrDefault(last, range.end());
                String correctedLabel = firstNumber == lastNumber ? String.valueOf(firstNumber) : firstNumber + "-" + lastNumber;
                correctedRanges.add(new EpisodeRangePolicy.Range(correctedLabel, range.start(), range.end(), range.selected()));
            }
            return correctedRanges;
        }
        return ranges;
    }

    private int episodeCardPageMaxSize() {
        return Util.isMobile() && Setting.isStandaloneTmdbDetailMode(getDetailMode()) ? STANDALONE_MOBILE_EPISODE_CARD_PAGE_MAX_SIZE : EpisodeRangePolicy.CARD_PAGE_MAX_SIZE;
    }

    private boolean shouldRefreshEpisodeMediaSection(List<Episode> episodes) {
        int currentSeason = tmdbEpisodeDataSeason(episodes);
        if (currentSeason != lastEpisodeMediaSeason) {
            lastEpisodeMediaSeason = currentSeason;
            return true;
        }
        return false;
    }

    private void applyEpisodeViewport(List<Episode> items, Map<Episode, Integer> episodeNumbers, boolean scrollToSelection) {
        applyEpisodeViewport(items, episodeNumbers, scrollToSelection, false);
    }

    private void applyEpisodeViewport(List<Episode> items, Map<Episode, Integer> episodeNumbers, boolean scrollToSelection, boolean forceRefresh) {
        updateEpisodeViewModeButton();
        updateEpisodeFileNameButton();
        int spanCount = episodeSpanCount();
        episodeAdapter.setDisplayMode(episodeGridMode ? TmdbEpisodeAdapter.Mode.GRID : TmdbEpisodeAdapter.Mode.LIST, spanCount);
        updateEpisodeLayoutManager(spanCount);
        updateEpisodeViewport(items.size(), spanCount);
        lastDetailEpisodeFocusRowStart = RecyclerView.NO_POSITION;
        episodeAdapter.setFallbackStillUrl(episodeFallbackStillUrl());
        boolean changed = episodeAdapter.setItems(items, tmdbEpisodes, episodeNumbers, selectedEpisode, forceRefresh);

        // 根因（日志实测锁定）：TMDB 多阶段异步 apply 会在匹配过程中先把适配器清空、再填入数据。
        // 若某帧布局遍历正好定格在“适配器为空”的瞬间，RecyclerView 会以 childCount=0 完成布局，
        // 顶层视图（DecorView 等）清除 FORCE_LAYOUT 认为布局已结束，但 RecyclerView 子树残留了
        // 未被消费的 FORCE_LAYOUT 脏标志。此后新数据到达时 requestLayout 沿父链上传，会因“父节点
        // 已是 layoutRequested”而在中途短路、到不了 ViewRootImpl，布局遍历再不被调度；同时相同数据
        // 被 setItems 去重（changed=false），恢复逻辑失效——形成“适配器有数据、屏上 0 卡片”的死锁。
        // 修复：
        // 1) changed 时对已附着的可见 ViewHolder 直接重绑，覆盖“卡片还在、仅数据变化”；
        // 2) 不论 changed，下一帧检测错位态（有数据却 0 子 View），命中则给整条祖先链逐级补上
        //    FORCE_LAYOUT 脏标志、再从顶层发起 requestLayout，绕过短路强制一次自顶向下的重新布局。
        if (changed) {
            episodeAdapter.rebindAttached(binding.episodeContainer);
            binding.episodeContainer.requestLayout();
        }
        binding.episodeContainer.post(this::recoverEpisodeViewportIfDetached);
        updateEpisodeSkeleton();
        if (scrollToSelection) scrollEpisodeToSelected();
        updatePlayLabel();
    }

    private void recoverEpisodeViewportIfDetached() {
        recoverRecyclerViewIfDetached(binding == null ? null : binding.episodeContainer);
    }

    // 恢复错位态：适配器有数据、但 RecyclerView 屏上 0 个子 View（childCount=0）。
    // 成因见 applyEpisodeViewport 注释——某帧布局定格在“空适配器”瞬间后，RecyclerView 子树残留
    // 未消费的 FORCE_LAYOUT 脏标志，导致后续 requestLayout 沿父链上传时因“父已 layoutRequested”
    // 而中途短路、到不了 ViewRootImpl，布局遍历再不被调度。
    // 破法：给整条祖先链逐级 forceLayout() 补上脏标志，再从最顶层 View 发起 requestLayout()——
    // 顶层的父是 ViewRootImpl，必定触发 scheduleTraversals，绕过中途短路强制一次自顶向下重新布局。
    private void recoverRecyclerViewIfDetached(RecyclerView rv) {
        if (rv == null) return;
        if (rv.getVisibility() != View.VISIBLE) return;
        RecyclerView.Adapter<?> adapter = rv.getAdapter();
        if (adapter == null || adapter.getItemCount() == 0) return;
        // 主选集卡片仍可见时，未消费的刷新也会使其 adapter position 持续为 NO_POSITION。
        // 其它 TMDB 列表保持原有的无子 View 恢复条件。
        boolean pendingEpisodeLayout = binding != null && rv == binding.episodeContainer && rv.hasPendingAdapterUpdates();
        if (rv.getChildCount() > 0 && !pendingEpisodeLayout) return;
        if (rv.isComputingLayout()) {
            rv.post(() -> recoverRecyclerViewIfDetached(rv));
            return;
        }
        android.view.View root = rv;
        rv.forceLayout();
        android.view.ViewParent p = rv.getParent();
        while (p instanceof android.view.View v) {
            v.forceLayout();
            root = v;
            p = v.getParent();
        }
        root.requestLayout();
    }

    // 防御性加固：TMDB 额外信息的 7 个固定高度列表也可能在慢查询下碰到同一 requestLayout 短路，
    // 逐一检测并恢复错位态（有数据却 0 子 View）。
    private void recoverTmdbSectionListsIfDetached() {
        if (binding == null) return;
        recoverRecyclerViewIfDetached(binding.episodePhotoList);
        recoverRecyclerViewIfDetached(binding.posterList);
        recoverRecyclerViewIfDetached(binding.castList);
        recoverRecyclerViewIfDetached(binding.creatorList);
        recoverRecyclerViewIfDetached(binding.relatedList);
        recoverRecyclerViewIfDetached(binding.relatedVideoList);
        recoverRecyclerViewIfDetached(binding.personalTmdbList);
        recoverRecyclerViewIfDetached(binding.personalDoubanList);
        recoverRecyclerViewIfDetached(binding.personalAiList);
    }

    private void rerenderEpisodeViewportOnly(boolean scrollToSelection) {
        rerenderEpisodeViewportOnly(scrollToSelection, false, false);
    }

    private void rerenderEpisodeViewportOnly(boolean scrollToSelection, boolean rebuildRanges) {
        rerenderEpisodeViewportOnly(scrollToSelection, rebuildRanges, false);
    }

    private void rerenderEpisodeViewportOnly(boolean scrollToSelection, boolean rebuildRanges, boolean forceRefresh) {
        List<Episode> episodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        if (episodes == null || episodes.isEmpty()) return;
        List<Episode> visibleEpisodes = visibleEpisodes(episodes);
        List<Episode> displayEpisodes = new ArrayList<>(visibleEpisodes);
        if (episodeReverse) Collections.reverse(displayEpisodes);
        List<EpisodeRangePolicy.Range> ranges = buildCardEpisodeRanges(displayEpisodes, selectedEpisode);
        if (ranges.isEmpty()) {
            renderedEpisodeRangeIndex = -1;
            if (rebuildRanges) clearEpisodeRanges();
            applyEpisodeViewport(List.of(), Map.of(), false, forceRefresh);
            return;
        }
        episodeRangeIndex = resolveEpisodeRangeIndex(ranges);
        if (rebuildRanges) renderEpisodeRanges(ranges);
        else updateEpisodeRangeButtonStates();
        List<Episode> pageItems = ranges.size() > 1 ? EpisodeRangePolicy.slice(displayEpisodes, ranges.get(episodeRangeIndex)) : displayEpisodes;
        Map<Episode, Integer> numbers = episodeNumbers(pageItems, episodes);
        updateEpisodeReverseButton();
        applyEpisodeViewport(pageItems, numbers, scrollToSelection, forceRefresh);
        renderedEpisodeRangeIndex = ranges.size() > 1 ? episodeRangeIndex : -1;
    }

    private void updateEpisodeRangeButtonStates() {
        if (binding == null) return;
        for (int i = 0; i < binding.episodeRangeContainer.getChildCount(); i++) {
            View child = binding.episodeRangeContainer.getChildAt(i);
            if (child instanceof MaterialButton button) {
                setChipState(button, i == episodeRangeIndex);
                setEpisodeRangeFocusChange(button, i);
            }
        }
    }

    private void selectEpisodeRange(int index, boolean scrollToSelection) {
        if (binding != null && binding.episodeContainer.isComputingLayout()) {
            binding.episodeContainer.post(() -> selectEpisodeRange(index, scrollToSelection));
            return;
        }
        cancelPendingInlinePlayback();
        manualEpisodeRange = true;
        episodeRangeIndex = index;
        rerenderEpisodeViewportOnly(scrollToSelection);
    }

    private int resolveEpisodeRangeIndex(List<EpisodeRangePolicy.Range> ranges) {
        if (ranges == null || ranges.isEmpty()) {
            episodeRangeIndex = 0;
            manualEpisodeRange = false;
            return episodeRangeIndex;
        }
        if (manualEpisodeRange) episodeRangeIndex = Math.max(0, Math.min(episodeRangeIndex, ranges.size() - 1));
        else episodeRangeIndex = EpisodeRangePolicy.selectedPosition(ranges);
        return episodeRangeIndex;
    }

    private void renderEpisodeRanges(List<EpisodeRangePolicy.Range> ranges) {
        binding.episodeRangeContainer.removeAllViews();
        boolean hasRanges = ranges != null && ranges.size() > 1;
        binding.episodeRangeScroll.setVisibility(hasRanges ? View.VISIBLE : View.GONE);
        if (!hasRanges) return;
        for (int i = 0; i < ranges.size(); i++) {
            EpisodeRangePolicy.Range range = ranges.get(i);
            MaterialButton button = createChipButton(range.label());
            setChipState(button, i == episodeRangeIndex);
            button.setNextFocusUpId(R.id.episodeReverse);
            int index = i;
            button.setOnClickListener(view -> selectEpisodeRange(index, false));
            setEpisodeRangeFocusChange(button, index);
            button.setOnKeyListener((view, keyCode, event) -> onDetailEpisodeRangeKey(view, keyCode, event));
            binding.episodeRangeContainer.addView(button);
        }
        View selected = binding.episodeRangeContainer.getChildAt(episodeRangeIndex);
        if (selected != null) binding.episodeRangeScroll.post(() -> binding.episodeRangeScroll.smoothScrollTo(Math.max(0, selected.getLeft() - ResUtil.dp2px(12)), 0));
        restoreEpisodeRangeFocus();
    }

    private void setEpisodeRangeFocusChange(MaterialButton button, int index) {
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        button.setOnFocusChangeListener((view, focused) -> {
            applyChipFocus(button, index == episodeRangeIndex, focused, colors);
            if (!focused) return;
            activateFocusedEpisodeRange(index);
        });
    }

    private void activateFocusedEpisodeRange(int index) {
        if (index == episodeRangeIndex && index == renderedEpisodeRangeIndex) return;
        pendingEpisodeRangeFocus = index;
        binding.episodeRangeContainer.post(() -> {
            if (binding == null || pendingEpisodeRangeFocus != index) return;
            selectEpisodeRange(index, false);
        });
    }

    private void restoreEpisodeRangeFocus() {
        if (pendingEpisodeRangeFocus < 0) return;
        int target = pendingEpisodeRangeFocus;
        pendingEpisodeRangeFocus = -1;
        binding.episodeRangeContainer.post(() -> {
            if (binding == null || target >= binding.episodeRangeContainer.getChildCount()) return;
            View child = binding.episodeRangeContainer.getChildAt(target);
            if (child != null) child.requestFocus();
        });
    }

    private void clearEpisodeRanges() {
        binding.episodeRangeScroll.setVisibility(View.GONE);
        binding.episodeRangeContainer.removeAllViews();
        renderedEpisodeRangeIndex = -1;
        pendingEpisodeRangeFocus = -1;
    }

    private void resetEpisodeRange() {
        episodeRangeIndex = 0;
        renderedEpisodeRangeIndex = -1;
        manualEpisodeRange = false;
        pendingEpisodeRangeFocus = -1;
    }

    private void scrollEpisodeToSelected() {
        if (selectedEpisode == null || episodeAdapter == null) return;
        binding.episodeContainer.post(() -> {
            if (scrollEpisodeStartOnce) {
                scrollEpisodeStartOnce = false;
                scrollEpisodeToPosition(0, ResUtil.dp2px(8));
                return;
            }
            if (selectedEpisode == null) return;
            int position = episodeAdapter.getPosition(selectedEpisode);
            if (position < 0) {
                scrollEpisodeToPosition(0, ResUtil.dp2px(8));
                return;
            }
            scrollEpisodeToPosition(position, ResUtil.dp2px(12));
        });
    }

    private void scrollEpisodeToPosition(int position, int offset) {
        RecyclerView.LayoutManager layoutManager = binding.episodeContainer.getLayoutManager();
        if (layoutManager instanceof GridLayoutManager gridLayoutManager) {
            gridLayoutManager.scrollToPositionWithOffset(position, offset);
        } else if (layoutManager instanceof LinearLayoutManager linearLayoutManager) {
            linearLayoutManager.scrollToPositionWithOffset(position, offset);
        } else {
            binding.episodeContainer.scrollToPosition(position);
        }
    }

    private void onDetailEpisodeFocusChange(View view, boolean focused) {
        if (binding == null) return;
        if (!focused) {
            clearDetailEpisodeFocusRowIfNeeded(view);
            return;
        }
        int position = binding.episodeContainer.getChildAdapterPosition(view);
        if (position == RecyclerView.NO_POSITION) return;
        if (!episodeGridMode) {
            alignDetailEpisodeFocusedRow(view, position);
            return;
        }
        int rowStart = detailEpisodeRowStart(position);
        boolean sameFocusedRow = rowStart == lastDetailEpisodeFocusRowStart;
        lastDetailEpisodeFocusRowStart = rowStart;
        if (binding.episodeContainer.isNestedScrollingEnabled()) return;
        if (sameFocusedRow) return;
        binding.scroll.post(() -> alignDetailEpisodeFocusedRow(view, position));
    }

    private void clearDetailEpisodeFocusRowIfNeeded(View view) {
        view.post(() -> {
            if (binding == null) return;
            View focus = getCurrentFocus();
            if (focus == null || !isFocusInside(focus, binding.episodeContainer)) lastDetailEpisodeFocusRowStart = RecyclerView.NO_POSITION;
        });
    }

    private boolean onDetailFlagKey(int keyCode, KeyEvent event) {
        View focus = getCurrentFocus();
        if (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event)) return onDetailHorizontalButtonGroupKey(binding.flagContainer, binding.flagScroll, focus, event);
        if (!KeyUtil.isDownKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        if (focusDetailEpisodeToolButton(View.FOCUS_DOWN)) return true;
        if (focusDetailEpisodeRangeButton()) return true;
        return focusDetailEpisode();
    }

    private boolean onDetailEpisodeRangeKey(View view, int keyCode, KeyEvent event) {
        if (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event)) return onDetailHorizontalButtonGroupKey(binding.episodeRangeContainer, binding.episodeRangeScroll, view, event);
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        if (KeyUtil.isUpKey(event)) return focusDetailSeasonButton() || focusDetailEpisodeToolButton(View.FOCUS_UP) || focusDetailFlagButton();
        return focusDetailEpisodeBelow(view);
    }

    private boolean onDetailEpisodeToolKey(View view, int keyCode, KeyEvent event) {
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event) && !KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        if (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event)) return onDetailHorizontalButtonGroupKey(binding.episodeHeader, null, view, event);
        if (KeyUtil.isUpKey(event)) return focusDetailFlagButton();
        return focusDetailSeasonButton() || focusDetailEpisodeRangeButton() || focusDetailEpisode();
    }

    private boolean onDetailEpisodeKey(View view, int keyCode, KeyEvent event) {
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event) && !KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        int position = binding.episodeContainer.getChildAdapterPosition(view);
        if (position == RecyclerView.NO_POSITION) return true;
        return moveDetailEpisodeFocus(position, event);
    }

    private boolean moveDetailEpisodeFocus(int position, KeyEvent event) {
        if (!episodeGridMode) return moveDetailEpisodeListFocus(position, event);
        int span = detailEpisodeSpanCount();
        if (KeyUtil.isLeftKey(event)) {
            if (position % span == 0) return true;
            return focusDetailEpisode(position - 1);
        }
        if (KeyUtil.isRightKey(event)) {
            if (episodeAdapter == null || position >= episodeAdapter.getItemCount() - 1 || position % span == span - 1) return true;
            return focusDetailEpisode(position + 1);
        }
        boolean down = KeyUtil.isDownKey(event);
        int target = TmdbEpisodeGridPolicy.verticalFocusTarget(position, span, episodeAdapter.getItemCount(), down);
        if (target == TmdbEpisodeGridPolicy.NO_FOCUS_TARGET) {
            // 长按撞到首行/末行时停在原地。把焦点甩出网格会让"按住方向浏览选集"在边界处
            // 突然跳到 TMDB 行并继续横向跑；松手后再按一次才按原规则离开网格。
            if (event.getRepeatCount() > 0) return true;
            if (!down) {
                if (focusDetailEpisodeRangeButton()) return true;
                if (focusDetailEpisodeToolButton(View.FOCUS_UP)) return true;
                return focusDetailFlagButton();
            }
            return focusFirstVisibleTmdbRow();
        }
        // 首次按键继续交给 RecyclerView 原生焦点搜索；只有长按重复事件才显式接管，
        // 因为此时焦点尚未落到新卡片，FocusFinder 会按旧焦点再算一次，表现为按住上下只走一格。
        if (event.getRepeatCount() > 0) return focusDetailEpisode(target);
        return false;
    }

    private boolean moveDetailEpisodeListFocus(int position, KeyEvent event) {
        if (KeyUtil.isLeftKey(event)) {
            if (position <= 0) return true;
            return focusDetailEpisode(position - 1);
        }
        if (KeyUtil.isRightKey(event)) {
            if (episodeAdapter == null || position >= episodeAdapter.getItemCount() - 1) return true;
            return focusDetailEpisode(position + 1);
        }
        if (KeyUtil.isUpKey(event)) {
            if (focusDetailEpisodeRangeButton()) return true;
            if (focusDetailEpisodeToolButton(View.FOCUS_UP)) return true;
            return focusDetailFlagButton();
        }
        return focusFirstVisibleTmdbRow();
    }

    private boolean focusLastVisibleTmdbRow() {
        return focusTmdbRecycler(binding.personalAiList)
                || focusTmdbRecycler(binding.personalDoubanList)
                || focusTmdbRecycler(binding.personalTmdbList)
                || focusTmdbRecycler(binding.relatedList)
                || focusMetadataComments()
                || focusTmdbRecycler(binding.creatorList)
                || focusTmdbRecycler(binding.castList)
                || focusTmdbRecycler(binding.relatedVideoList)
                || focusTmdbRecycler(binding.episodePhotoList);
    }

    private boolean focusFirstVisibleTmdbRow() {
        return focusTmdbRecycler(binding.episodePhotoList)
                || focusTmdbRecycler(binding.relatedVideoList)
                || focusTmdbRecycler(binding.castList)
                || focusTmdbRecycler(binding.creatorList)
                || focusMetadataComments()
                || focusTmdbRecycler(binding.relatedList)
                || focusTmdbRecycler(binding.personalTmdbList)
                || focusTmdbRecycler(binding.personalDoubanList)
                || focusTmdbRecycler(binding.personalAiList);
    }

    private boolean focusMetadataComments() {
        if (!binding.metadataCommentsSection.isShown()) return false;
        View tab = binding.metadataCommentsSection.findViewById(binding.metadataCommentsSection.getEntryFocusId());
        scrollDetailChildIntoViewNow(tab, 12);
        return tab.requestFocus();
    }

    private boolean focusTmdbRecycler(RecyclerView recycler) {
        if (binding == null || recycler == null || recycler.getVisibility() != View.VISIBLE) return false;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        if (adapter == null || adapter.getItemCount() == 0) return false;
        binding.scroll.post(() -> {
            recycler.stopScroll();
            scrollDetailChildIntoViewNow(recycler, 12);
            recycler.scrollToPosition(0);
            RecyclerView.ViewHolder visibleHolder = recycler.findViewHolderForAdapterPosition(0);
            if (visibleHolder != null) {
                visibleHolder.itemView.requestFocus();
                scrollDetailChildIntoViewNow(recycler, 12);
                return;
            }
            recycler.post(() -> {
                RecyclerView.ViewHolder holder = recycler.findViewHolderForAdapterPosition(0);
                if (holder != null) holder.itemView.requestFocus();
                else recycler.requestFocus();
                scrollDetailChildIntoViewNow(recycler, 12);
            });
        });
        return true;
    }

    /**
     * 安装焦点滚动校正。
     *
     * 系统默认的焦点滚动会把内容贴到可视区边缘：卡片行会把行上方的分区标题切掉一半、
     * 让下一个分区标题在底部露出一小条；按钮则整块贴住屏幕顶端，缺少呼吸空间。
     * 这里在每次焦点变化后统一校正一次。
     */
    private void installCardRowFocusMargin() {
        if (binding == null) return;
        buildCardRowIndex();
        cardRowFocusMarginListener = (previousFocus, newFocus) -> {
            if (binding == null || newFocus == null) return;
            // 系统默认的焦点滚动可能在下一帧完成；使用动画帧而非固定延时，避免视觉闪烁。
            binding.scroll.postOnAnimation(() -> ensureFocusVisibleWithMargin(newFocus));
            binding.scroll.postOnAnimationDelayed(() -> ensureFocusVisibleWithMargin(newFocus), 260);
        };
        binding.scroll.getViewTreeObserver().addOnGlobalFocusChangeListener(cardRowFocusMarginListener);
    }

    private void removeCardRowFocusMargin() {
        if (binding == null || cardRowFocusMarginListener == null) return;
        ViewTreeObserver observer = binding.scroll.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnGlobalFocusChangeListener(cardRowFocusMarginListener);
        cardRowFocusMarginListener = null;
    }

    /** 按页面自上而下的顺序登记卡片行及其分区标题。 */
    private void buildCardRowIndex() {
        cardRowOrder.clear();
        cardRowTitleOrder.clear();
        addCardRow(binding.episodePhotoList, binding.episodePhotoTitle);
        addCardRow(binding.posterList, binding.posterTitle);
        addCardRow(binding.relatedVideoList, binding.relatedVideoTitle);
        addCardRow(binding.castList, binding.castTitle);
        addCardRow(binding.creatorList, binding.creatorTitle);
        addCardRow(binding.relatedList, binding.relatedTitle);
        addCardRow(binding.personalTmdbList, binding.personalTmdbTitle);
        addCardRow(binding.personalDoubanList, binding.personalDoubanTitle);
        addCardRow(binding.personalAiList, binding.personalAiTitle);
    }

    private void addCardRow(View row, View title) {
        if (row == null) return;
        cardRowOrder.add(row);
        cardRowTitleOrder.add(title);
    }

    private boolean isLaidOutVisible(View view) {
        return view != null && view.getVisibility() == View.VISIBLE && view.getHeight() > 0 && view.isShown();
    }

    /** 返回焦点所在卡片行在 {@link #cardRowOrder} 中的下标，找不到返回 -1。 */
    private int focusedCardRowIndex(View focused) {
        for (View current = focused; current != null; ) {
            int index = cardRowOrder.indexOf(current);
            if (index >= 0) return index;
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return -1;
    }

    /** 该行之后第一个可见的分区标题（用于避免其只露出一部分）。 */
    private View nextVisibleSectionTitle(int rowIndex) {
        for (int i = rowIndex + 1; i < cardRowTitleOrder.size(); i++) {
            View title = cardRowTitleOrder.get(i);
            if (isLaidOutVisible(title)) return title;
        }
        return isLaidOutVisible(binding.externalLinksTitle) ? binding.externalLinksTitle : null;
    }

    /** 焦点变化后的统一校正入口：卡片行走专用逻辑，其余按钮/控件走通用留白。 */
    private void ensureFocusVisibleWithMargin(View focused) {
        if (binding == null || focused == null || !focused.isFocused() || !focused.isShown()) return;
        if (binding.metadataCommentsSection.handlesContextualFocus(focused)) return;
        if (focusedCardRowIndex(focused) >= 0) {
            ensureCardRowVisibleWithMargin(focused);
            return;
        }
        ensureButtonVisibleWithMargin(focused);
    }

    /** 该 View 是否位于 binding.scroll 之内。 */
    private boolean isInsideDetailScroll(View view) {
        for (View current = view; current != null; ) {
            if (current == binding.scroll) return true;
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    /**
     * 该 View 是否是横向列表（RecyclerView）里的条目。
     * 这类条目有各自的滚动/对齐逻辑，这里不再叠加通用留白，避免相互打架。
     */
    private boolean isInsideRecyclerRow(View view) {
        for (View current = view; current != null; ) {
            if (current == binding.scroll) return false;
            if (current instanceof RecyclerView) return true;
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    /**
     * 按钮/控件获得焦点时保留上下间距。
     *
     * 与卡片行同理：系统默认的焦点滚动会把按钮贴到屏幕顶端（实测「继续播放」的 y=0），
     * 视觉上过于拥挤。这里保证按钮至少离可视区上下边缘各留一段间距。
     */
    private void ensureButtonVisibleWithMargin(View focused) {
        if (binding == null || focused == null || !focused.isShown()) return;
        if (focused == binding.scroll) return;
        if (!isInsideDetailScroll(focused) || isInsideRecyclerRow(focused)) return;
        if (focused.getHeight() == 0 || binding.scroll.getHeight() == 0) return;
        int[] loc = new int[2];
        binding.scroll.getLocationOnScreen(loc);
        int viewTop = loc[1];
        int viewBottom = viewTop + binding.scroll.getHeight();
        focused.getLocationOnScreen(loc);
        int top = loc[1];
        int bottom = top + focused.getHeight();
        int topMargin = ResUtil.dp2px(CARD_ROW_TOP_MARGIN_DP);
        int bottomMargin = ResUtil.dp2px(CARD_ROW_BOTTOM_MARGIN_DP);
        if (top < viewTop + topMargin) binding.scroll.scrollBy(0, top - (viewTop + topMargin));
        else if (bottom > viewBottom - bottomMargin) binding.scroll.scrollBy(0, bottom - (viewBottom - bottomMargin));
    }

    /**
     * 让获得焦点的卡片行连同它的分区标题一起舒服地落在可视区内。
     *
     * 1) 顶部：锚定到分区标题（而不是行本身），标题完整显示，不再被切掉一半；
     *    同时兼容卡片焦点放大 1.04 倍后描边外溢的情况。
     * 2) 底部：行底留出间距，并且不让下一个分区标题只露出一小条——
     *    要么完整显示，要么完全移出可视区。
     */
    private void ensureCardRowVisibleWithMargin(View focused) {
        if (binding == null || focused == null || !focused.isShown()) return;
        if (cardRowOrder.isEmpty()) buildCardRowIndex();
        int index = focusedCardRowIndex(focused);
        if (index < 0) return;
        View row = cardRowOrder.get(index);
        if (row.getHeight() == 0 || binding.scroll.getHeight() == 0) return;

        int[] loc = new int[2];
        binding.scroll.getLocationOnScreen(loc);
        int viewTop = loc[1];
        int viewBottom = viewTop + binding.scroll.getHeight();

        row.getLocationOnScreen(loc);
        int rowTop = loc[1];
        int rowBottom = rowTop + row.getHeight();

        int topMargin = ResUtil.dp2px(CARD_ROW_TOP_MARGIN_DP);
        int bottomMargin = ResUtil.dp2px(CARD_ROW_BOTTOM_MARGIN_DP);

        int anchorTop = rowTop;
        View title = index < cardRowTitleOrder.size() ? cardRowTitleOrder.get(index) : null;
        if (isLaidOutVisible(title)) {
            title.getLocationOnScreen(loc);
            anchorTop = Math.min(anchorTop, loc[1]);
        }

        if (anchorTop < viewTop + topMargin) {
            binding.scroll.scrollBy(0, anchorTop - (viewTop + topMargin));
        } else if (rowBottom > viewBottom - bottomMargin) {
            binding.scroll.scrollBy(0, rowBottom - (viewBottom - bottomMargin));
        }

        View next = nextVisibleSectionTitle(index);
        if (!isLaidOutVisible(next)) return;
        next.getLocationOnScreen(loc);
        int nextTop = loc[1];
        if (nextTop >= viewBottom || nextTop + next.getHeight() <= viewBottom) return;
        // 下一个标题正卡在底边：把内容整体下移，让它完全移出可视区；
        // 但保证本行标题不会被顶出屏幕顶部。
        int delta = Math.min(nextTop - viewBottom, anchorTop - (viewTop + topMargin));
        binding.scroll.scrollBy(0, delta);
    }

    private void scrollDetailChildIntoViewNow(View child, int topPaddingDp) {
        if (binding == null || child == null) return;
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        binding.scroll.offsetDescendantRectToMyCoords(child, rect);
        binding.scroll.scrollTo(0, Math.max(0, rect.top - ResUtil.dp2px(topPaddingDp)));
    }

    private boolean focusDetailEpisodeToolButton(int direction) {
        if (binding == null || binding.episodeHeader.getVisibility() != View.VISIBLE) return false;
        return focusDetailButton(binding.episodeTitle, direction)
                || focusDetailButton(binding.episodeReverse, direction)
                || focusDetailButton(binding.episodeFileName, direction)
                || focusDetailButton(binding.episodeViewMode, direction);
    }

    private boolean focusDetailButton(View button, int direction) {
        if (binding == null || button == null || button.getVisibility() != View.VISIBLE || !button.isShown() || !button.isEnabled() || !button.isFocusable()) return false;
        View previousFocus = getCurrentFocus();
        scrollDetailChildIntoViewNow(button, 12);
        button.requestFocus(direction);
        binding.scroll.requestChildFocus(button, button);
        button.postDelayed(() -> retryDetailButtonFocus(button, previousFocus), 120);
        button.postDelayed(() -> retryDetailButtonFocus(button, previousFocus), 240);
        return true;
    }

    private void retryDetailButtonFocus(View button, View previousFocus) {
        if (binding == null || isEpisodeToolFocusedOtherThan(button)) return;
        View focus = getCurrentFocus();
        if (focus == button) return;
        if (focus != null && previousFocus != null && focus != previousFocus) return;
        scrollDetailChildIntoViewNow(button, 12);
        button.requestFocus();
    }

    private boolean isEpisodeToolFocusedOtherThan(View button) {
        View focus = getCurrentFocus();
        return focus != null && focus != button && isEpisodeToolButton(focus);
    }

    private boolean isEpisodeToolButton(View view) {
        return binding != null && (view == binding.episodeTitle || view == binding.episodeReverse || view == binding.episodeFileName || view == binding.episodeViewMode);
    }

    private boolean focusDetailSeasonButton() {
        if (binding == null || binding.seasonScroll.getVisibility() != View.VISIBLE || binding.seasonContainer.getChildCount() == 0) return false;
        List<Integer> availableSeasons = availableSeasonNumbers(selectedFlag == null ? null : selectedFlag.getEpisodes());
        int target = Math.max(0, availableSeasons.indexOf(selectedSeasonNumber));
        target = Math.min(target, binding.seasonContainer.getChildCount() - 1);
        View child = binding.seasonContainer.getChildAt(target);
        if (child == null) return false;
        child.post(() -> {
            scrollDetailChildIntoViewNow(child, 12);
            child.requestFocus();
        });
        return true;
    }

    private boolean onDetailSeasonKey(View focus, KeyEvent event) {
        if (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event)) return onDetailHorizontalButtonGroupKey(binding.seasonContainer, null, focus, event);
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        if (KeyUtil.isUpKey(event)) return focusDetailSeasonSibling(focus, true) || focusDetailEpisodeToolButton(View.FOCUS_UP) || focusDetailFlagButton();
        return focusDetailSeasonSibling(focus, false) || focusDetailEpisodeRangeButton() || focusDetailEpisode();
    }

    private boolean focusDetailSeasonSibling(View focus, boolean up) {
        if (binding == null || focus == null) return false;
        int direction = up ? View.FOCUS_UP : View.FOCUS_DOWN;
        View target = FocusFinder.getInstance().findNextFocus(binding.seasonContainer, focus, direction);
        if (target == null) return false;
        scrollDetailChildIntoViewNow(target, 12);
        return target.requestFocus(direction);
    }
    private boolean focusDetailFlagButton() {
        if (binding == null || binding.flagContainer.getChildCount() == 0) return false;
        int target = 0;
        List<Flag> flags = vod == null ? List.of() : vod.getFlags();
        for (int i = 0; i < flags.size() && i < binding.flagContainer.getChildCount(); i++) {
            if (flags.get(i) == selectedFlag) {
                target = i;
                break;
            }
        }
        View child = binding.flagContainer.getChildAt(target);
        if (child == null) return false;
        binding.flagScroll.post(() -> {
            child.requestFocus();
            binding.flagScroll.smoothScrollTo(Math.max(0, child.getLeft() - ResUtil.dp2px(12)), 0);
        });
        return true;
    }

    private boolean focusDetailEpisodeRangeButton() {
        if (binding == null || binding.episodeRangeScroll.getVisibility() != View.VISIBLE || binding.episodeRangeContainer.getChildCount() == 0) return false;
        int target = Math.max(0, Math.min(episodeRangeIndex, binding.episodeRangeContainer.getChildCount() - 1));
        View child = binding.episodeRangeContainer.getChildAt(target);
        if (child == null) return false;
        binding.episodeRangeScroll.post(() -> {
            child.requestFocus();
            binding.episodeRangeScroll.smoothScrollTo(Math.max(0, child.getLeft() - ResUtil.dp2px(12)), 0);
        });
        return true;
    }

    private boolean focusDetailEpisodeBelow(View source) {
        if (episodeAdapter == null || episodeAdapter.getItemCount() == 0) return false;
        int target = nearestVisibleDetailEpisodePositionBelow(source);
        if (target == RecyclerView.NO_POSITION) target = firstVisibleDetailEpisodePosition();
        if (target == RecyclerView.NO_POSITION) target = 0;
        return focusDetailEpisode(target);
    }

    private int nearestVisibleDetailEpisodePositionBelow(View source) {
        if (binding == null || source == null) return RecyclerView.NO_POSITION;
        Rect sourceRect = new Rect();
        source.getDrawingRect(sourceRect);
        binding.scroll.offsetDescendantRectToMyCoords(source, sourceRect);
        int bestPosition = RecyclerView.NO_POSITION;
        int bestDy = Integer.MAX_VALUE;
        int bestDx = Integer.MAX_VALUE;
        for (int i = 0; i < binding.episodeContainer.getChildCount(); i++) {
            View child = binding.episodeContainer.getChildAt(i);
            int position = binding.episodeContainer.getChildAdapterPosition(child);
            if (position == RecyclerView.NO_POSITION) continue;
            Rect rect = new Rect();
            child.getDrawingRect(rect);
            binding.scroll.offsetDescendantRectToMyCoords(child, rect);
            if (rect.centerY() < sourceRect.centerY()) continue;
            int dy = Math.max(0, rect.top - sourceRect.bottom);
            int dx = Math.abs(rect.centerX() - sourceRect.centerX());
            if (dy > bestDy || dy == bestDy && dx >= bestDx) continue;
            bestPosition = position;
            bestDy = dy;
            bestDx = dx;
        }
        return bestPosition;
    }

    private int firstVisibleDetailEpisodePosition() {
        if (binding == null) return RecyclerView.NO_POSITION;
        RecyclerView.LayoutManager layoutManager = binding.episodeContainer.getLayoutManager();
        if (layoutManager instanceof LinearLayoutManager linearLayoutManager) {
            int position = linearLayoutManager.findFirstVisibleItemPosition();
            if (position != RecyclerView.NO_POSITION) return position;
        }
        int first = Integer.MAX_VALUE;
        for (int i = 0; i < binding.episodeContainer.getChildCount(); i++) {
            int position = binding.episodeContainer.getChildAdapterPosition(binding.episodeContainer.getChildAt(i));
            if (position != RecyclerView.NO_POSITION) first = Math.min(first, position);
        }
        return first == Integer.MAX_VALUE ? RecyclerView.NO_POSITION : first;
    }

    private boolean focusDetailEpisode() {
        if (episodeAdapter == null || episodeAdapter.getItemCount() == 0) return false;
        int position = Math.max(0, episodeAdapter.getPosition(selectedEpisode));
        return focusDetailEpisode(position);
    }

    private boolean focusDetailEpisode(int position) {
        return focusDetailEpisode(position, 0);
    }

    /**
     * 把焦点送到选集网格的某一集，直到真正落地为止。
     *
     * <p>原来未命中可见卡片时排一次 {@code post} + {@code postDelayed(80ms)}：按住方向键时每个重复
     * 事件都会再排一条，焦点还没落到上一集就又被下一个 80ms 回调按过期坐标 {@code scrollToPosition}
     * 拽回去，表现为长按只走一格、松手后选集列表闪回原处（用户报告）。
     * 这里改成「按帧重试 + 目标即令牌」：目标换了作废旧回调，成功落地即停。
     */
    private boolean focusDetailEpisode(int position, int attempt) {
        if (binding == null || episodeAdapter == null || episodeAdapter.getItemCount() == 0) return false;
        int target = Math.max(0, Math.min(position, episodeAdapter.getItemCount() - 1));
        int span = detailEpisodeSpanCount();
        int rowStart = Math.max(0, target - target % span);
        pendingDetailEpisodeTarget = target;
        RecyclerView.ViewHolder visibleHolder = binding.episodeContainer.findViewHolderForAdapterPosition(target);
        if (visibleHolder != null) {
            binding.episodeContainer.stopScroll();
            if (visibleHolder.itemView.requestFocus()) {
                if (episodeGridMode) alignDetailEpisodeFocusedRow(visibleHolder.itemView, target);
                return true;
            }
        } else if (attempt == 0) {
            binding.episodeContainer.stopScroll();
            scrollEpisodeToPosition(rowStart, ResUtil.dp2px(8));
        }
        if (attempt >= DETAIL_EPISODE_FOCUS_MAX_ATTEMPTS) return true;
        binding.episodeContainer.postOnAnimation(() -> {
            if (binding == null || pendingDetailEpisodeTarget != target) return;
            focusDetailEpisode(target, attempt + 1);
        });
        return true;
    }

    private int detailEpisodeSpanCount() {
        if (binding == null) return Math.max(1, episodeSpanCount());
        RecyclerView.LayoutManager layoutManager = binding.episodeContainer.getLayoutManager();
        if (layoutManager instanceof GridLayoutManager gridLayoutManager) return Math.max(1, gridLayoutManager.getSpanCount());
        return Math.max(1, episodeSpanCount());
    }

    private int detailEpisodeRowStart(int position) {
        int span = detailEpisodeSpanCount();
        return Math.max(0, position - position % span);
    }

    private void alignDetailEpisodeFocusedRow(View focusedView, int position) {
        if (binding == null || focusedView == null) return;
        RecyclerView.LayoutManager layoutManager = binding.episodeContainer.getLayoutManager();
        if (layoutManager instanceof LinearLayoutManager linearLayoutManager
                && linearLayoutManager.getOrientation() == LinearLayoutManager.HORIZONTAL) {
            focusedView.post(() -> {
                if (binding == null || episodeGridMode || getCurrentFocus() != focusedView) return;
                if (binding.episodeContainer.getChildAdapterPosition(focusedView) != position) return;
                alignDetailEpisodeFocusedCardHorizontallyNow(focusedView);
            });
            return;
        }
        if (!(layoutManager instanceof GridLayoutManager)) return;
        focusedView.post(() -> {
            if (binding == null || getCurrentFocus() != focusedView) return;
            if (binding.episodeContainer.getChildAdapterPosition(focusedView) != position) return;
            alignDetailEpisodeFocusedCardNow(focusedView);
        });
    }

    private void alignDetailEpisodeFocusedCardHorizontallyNow(View focusedView) {
        if (binding == null || binding.episodeContainer.getWidth() <= 0) return;
        int contentLeft = binding.episodeContainer.getPaddingLeft();
        int contentRight = binding.episodeContainer.getWidth() - binding.episodeContainer.getPaddingRight();
        int viewportCenter = contentLeft + (contentRight - contentLeft) / 2;
        int cardCenter = focusedView.getLeft() + focusedView.getWidth() / 2;
        int delta = cardCenter - viewportCenter;
        if (Math.abs(delta) <= ResUtil.dp2px(2)) return;
        binding.episodeContainer.smoothScrollBy(delta, 0);
    }

    private void alignDetailEpisodeFocusedCardNow(View focusedView) {
        if (binding == null || binding.scroll.getHeight() <= 0) return;
        Rect rect = new Rect();
        focusedView.getDrawingRect(rect);
        binding.scroll.offsetDescendantRectToMyCoords(focusedView, rect);
        int padding = ResUtil.dp2px(8);
        int currentY = binding.scroll.getScrollY();
        int top = currentY + padding;
        int bottom = currentY + binding.scroll.getHeight() - padding;
        int targetY = currentY;
        if (rect.bottom > bottom) targetY += rect.bottom - bottom;
        else if (rect.top < top) targetY += rect.top - top;
        targetY = Math.max(0, targetY);
        if (Math.abs(currentY - targetY) <= ResUtil.dp2px(2)) return;
        binding.scroll.scrollTo(0, targetY);
    }

    private void toggleEpisodeReverse() {
        episodeReverse = !episodeReverse;
        resetEpisodeRange();
        scrollEpisodeStartOnce = episodeReverse;
        rerenderEpisodeViewportOnly(true, true);
    }

    private void toggleEpisodeViewMode() {
        episodeGridMode = !episodeGridMode;
        Setting.putTmdbEpisodeGridMode(episodeGridMode);
        rerenderEpisodeViewportOnly(false);
    }

    private void toggleEpisodeFileName() {
        boolean showScraped = !Setting.getTmdbEpisodeShowScrapedName();
        Setting.putTmdbEpisodeShowScrapedName(showScraped);
        updateEpisodeFileNameButton();
        updatePlayLabel();
        // AlertDialog 返回时 RecyclerView 可能仍在恢复布局，下一帧再补刷可见卡片。
        binding.episodeContainer.post(() -> episodeAdapter.refreshDisplaySettings(binding.episodeContainer));
    }

    private void updateEpisodeToolButtons() {
        binding.episodeReverse.setVisibility(View.VISIBLE);
        binding.episodeFileName.setVisibility(View.VISIBLE);
        binding.episodeViewMode.setVisibility(View.VISIBLE);
        updateEpisodeReverseButton();
        updateEpisodeFileNameButton();
        updateEpisodeViewModeButton();
    }

    private void updateEpisodeReverseButton() {
        // 图标表达当前排序状态，描述表达点击后的动作。
        binding.episodeReverse.setIconResource(episodeReverse ? R.drawable.ic_action_sort_desc : R.drawable.ic_action_sort_asc);
        binding.episodeReverse.setContentDescription(getString(episodeReverse ? R.string.detail_episode_forward : R.string.detail_episode_reverse));
    }

    private void updateEpisodeViewModeButton() {
        // 图标表达当前视图状态，描述表达点击后的动作。
        binding.episodeViewMode.setIconResource(episodeGridMode ? R.drawable.ic_site_grid : R.drawable.ic_site_list);
        binding.episodeViewMode.setContentDescription(getString(episodeGridMode ? R.string.detail_episode_view_list_action : R.string.detail_episode_view_grid_action));
    }

    private void updateEpisodeFileNameButton() {
        // 图标表达当前标题状态，描述表达点击后的动作。
        boolean showScraped = Setting.getTmdbEpisodeShowScrapedName();
        binding.episodeFileName.setIconResource(showScraped ? R.drawable.ic_action_name_short : R.drawable.ic_action_name_full);
        binding.episodeFileName.setContentDescription(getString(showScraped ? R.string.detail_episode_file_name_original_action : R.string.detail_episode_file_name_scraped_action));
    }

    private void updateEpisodeLayoutManager() {
        updateEpisodeLayoutManager(episodeSpanCount());
    }

    private void updateEpisodeLayoutManager(int spanCount) {
        RecyclerView.LayoutManager current = binding.episodeContainer.getLayoutManager();
        if (episodeGridMode) {
            if (current instanceof GridLayoutManager grid && grid.getSpanCount() == spanCount) return;
            binding.episodeContainer.setPadding(0, 0, 0, 0);
            binding.episodeContainer.setLayoutManager(new GridLayoutManager(this, spanCount));
        } else {
            if (current instanceof LinearLayoutManager linear && linear.getOrientation() == LinearLayoutManager.HORIZONTAL) return;
            binding.episodeContainer.setPadding(0, 0, ResUtil.dp2px(8), 0);
            binding.episodeContainer.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        }
    }

    private void updateEpisodeViewport(int itemCount, int spanCount) {
        ViewGroup.LayoutParams params = binding.episodeContainer.getLayoutParams();
        if (params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            binding.episodeContainer.setLayoutParams(params);
        }
        binding.episodeContainer.setNestedScrollingEnabled(false);
    }

    private void updateEpisodeLayoutForCurrentItems() {
        if (episodeAdapter == null || binding == null) return;
        int spanCount = episodeSpanCount();
        episodeAdapter.setGridSpanCount(spanCount);
        updateEpisodeLayoutManager(spanCount);
        updateEpisodeViewport(episodeAdapter.getItemCount(), spanCount);
    }

    private int episodeSpanCount() {
        return nativeEnhancedInlineEpisodeSpanCount();
    }

    private Map<Episode, Integer> episodeNumbers(List<Episode> visibleEpisodes, List<Episode> allEpisodes) {
        Map<Episode, Integer> numbers = new HashMap<>();
        Map<Episode, Integer> indices = episodeIndices(allEpisodes);
        for (int i = 0; i < visibleEpisodes.size(); i++) {
            Episode episode = visibleEpisodes.get(i);
            int index = indices.getOrDefault(episode, -1);
            if (index < 0 && allEpisodes != null) index = allEpisodes.indexOf(episode);
            EpisodePosition position = episodePosition(episode, allEpisodes, index);
            // 修正：fallback 时使用 allEpisodes 的索引而不是 visibleEpisodes 的索引
            int finalNumber = position.number() > 0 ? position.number() : (index >= 0 ? index + 1 : i + 1);
            numbers.put(episode, finalNumber);
        }
        return numbers;
    }

    private Map<Episode, Integer> episodeIndices(List<Episode> episodes) {
        if (episodes == episodeIndexSource) return episodeIndexCache;
        episodeIndexSource = episodes;
        Map<Episode, Integer> indices = new IdentityHashMap<>();
        if (episodes != null) {
            for (int i = 0; i < episodes.size(); i++) indices.put(episodes.get(i), i);
        }
        episodeIndexCache = indices;
        return episodeIndexCache;
    }

    private void clearSourceEpisodeSeasonCache() {
        synchronized (sourceEpisodeSeasonCache) {
            sourceEpisodeSeasonCache.clear();
        }
    }

    private void clearEpisodeRenderCaches() {
        episodeIndexSource = null;
        episodeIndexCache = new IdentityHashMap<>();
        explicitSeasonSource = null;
        explicitSeasonCache = false;
        clearSeasonResolutionCache();
    }

    private void clearSeasonResolutionCache() {
        sourceSeasonCacheSource = null;
        sourceSeasonCache = List.of();
        availableSeasonCacheSource = null;
        availableSeasonCacheFlag = null;
        availableSeasonCache = List.of();
        clearVisibleEpisodeCache();
    }

    private void clearVisibleEpisodeCache() {
        visibleEpisodeSource = null;
        visibleEpisodeCache = List.of();
        visibleEpisodeSeason = Integer.MIN_VALUE;
    }

    private List<Integer> sourceSeasonNumbers(List<Episode> episodes) {
        if (episodes == null || episodes.isEmpty()) return List.of();
        if (episodes == sourceSeasonCacheSource) return sourceSeasonCache;
        sourceSeasonCacheSource = episodes;
        List<Integer> sourceSeasonNumbers = new ArrayList<>(episodes.size());
        for (Episode episode : episodes) sourceSeasonNumbers.add(explicitSourceSeasonNumber(episode));
        sourceSeasonCache = List.copyOf(sourceSeasonNumbers);
        return sourceSeasonCache;
    }

    private List<Integer> availableSeasonNumbers(List<Episode> episodes) {
        if (episodes == availableSeasonCacheSource && selectedFlag == availableSeasonCacheFlag) return availableSeasonCache;
        availableSeasonCacheSource = episodes;
        availableSeasonCacheFlag = selectedFlag;
        if (tmdbSeasonBinding != null && tmdbSeasonBinding.getMode() == TmdbSeasonMatchCache.Mode.MANUAL_FLAT) {
            availableSeasonCache = List.of();
            return availableSeasonCache;
        }
        if (tmdbSeasonBinding != null && tmdbSeasonBinding.getMode() == TmdbSeasonMatchCache.Mode.MANUAL_MULTI_SLICE) {
            if (!tmdbSeasonBinding.getSegments().isEmpty()) {
                availableSeasonCache = tmdbSeasonBinding.getSegments().stream()
                        .map(TmdbSeasonSegment::getSeasonNumber)
                        .distinct()
                        .filter(seasonNumbers::contains)
                        .toList();
                return availableSeasonCache;
            }
            if (canApplyValidatedFlatSeasonMapping(episodes)) {
                availableSeasonCache = EpisodeSeasonPolicy.mappedSeasonsByEpisodeNumbers(
                        sourceEpisodeNumbers(episodes), seasonNumbers, seasonEpisodeCounts);
                return availableSeasonCache;
            }
            availableSeasonCache = List.of();
            return availableSeasonCache;
        }
        if (tmdbSeasonBinding != null
                && tmdbSeasonBinding.getMode() == TmdbSeasonMatchCache.Mode.MANUAL_SEASON
                && tmdbSeasonBinding.getSeasonNumber() != null
                && seasonNumbers.contains(tmdbSeasonBinding.getSeasonNumber())) {
            availableSeasonCache = List.of(tmdbSeasonBinding.getSeasonNumber());
            return availableSeasonCache;
        }
        availableSeasonCache = EpisodeSeasonPolicy.resolveAvailableSeasons(
                sourceSeasonNumbers(episodes),
                sourceTitleSeasonNumber(),
                firstSeasonNumber(matchedTmdbDetail),
                seasonNumbers,
                seasonEpisodeCounts,
                sourceEpisodeNumbers(episodes));
        return availableSeasonCache;
    }

    private void renderSeasonSelection() {
        List<Episode> episodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        List<Integer> availableSeasons = availableSeasonNumbers(episodes);
        boolean hasSeasons = availableSeasons.size() > 1;
        binding.seasonScroll.setVisibility(hasSeasons ? View.VISIBLE : View.GONE);
        binding.seasonContainer.removeAllViews();
        if (!hasSeasons) return;
        for (Integer season : availableSeasons) {
            MaterialButton button = createChipButton(getString(R.string.detail_season_format, season));
            setChipState(button, season == selectedSeasonNumber);
            button.setOnClickListener(view -> {
                cancelPendingInlinePlayback();
                playbackSelectionTouched = true;
                selectedSeasonNumber = season;
                List<Episode> visibleEpisodes = visibleEpisodes(episodes);
                selectedEpisode = visibleEpisodes.isEmpty() ? null : visibleEpisodes.get(0);
                resetEpisodeRange();
                renderSeasonSelection();
                fetchSeasonIfNeeded(tmdbEpisodeDataSeason(episodes));
                renderEpisodes();
                refreshSeasonSourceRoutes();
            });
            binding.seasonContainer.addView(button);
        }
    }

    private void updateSeasonButtonStates() {
        List<Episode> episodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        List<Integer> availableSeasons = availableSeasonNumbers(episodes);
        if (availableSeasons.size() <= 1) return;
        for (int i = 0; i < binding.seasonContainer.getChildCount() && i < availableSeasons.size(); i++) {
            View child = binding.seasonContainer.getChildAt(i);
            if (child instanceof MaterialButton button) setChipState(button, availableSeasons.get(i) == selectedSeasonNumber);
        }
    }

    private void bindSeasonEpisodes(List<Episode> sourceEpisodes) {
        tmdbEpisodes.clear();
        int tmdbSeason = tmdbEpisodeDataSeason(sourceEpisodes);
        List<TmdbEpisode> episodes = tmdbSeasonEpisodes.get(tmdbSeason);
        if (episodes != null) {
            for (TmdbEpisode episode : episodes) tmdbEpisodes.put(episode.getNumber(), episode);
        }
        bindTmdbEpisodes(sourceEpisodes, tmdbSeason);
        refreshManualEpisodeMatches();
        clearSeasonResolutionCache();
        bindSeasonTmdbMedia(tmdbSeason);
        fetchSeasonIfNeeded(tmdbSeason);
        refreshFirstSeasonIfStaleSplit(sourceEpisodes);
    }

    private void bindTmdbEpisodes(List<Episode> sourceEpisodes, int tmdbSeason) {
        if (sourceEpisodes == null || sourceEpisodes.isEmpty()) return;
        Map<Episode, Integer> indices = episodeIndices(sourceEpisodes);
        for (Episode episode : sourceEpisodes) {
            int index = indices.getOrDefault(episode, -1);
            if (index < 0) index = sourceEpisodes.indexOf(episode);
            EpisodePosition position = episodePosition(episode, sourceEpisodes, index);
            if (position.season() == tmdbSeason) {
                boolean semantic = TmdbEpisodeMatcher.usesSemanticMatching(episode);
                TmdbEpisode tmdbEpisode = semantic
                        ? TmdbEpisodeMatcher.resolveAutomatic(episode, tmdbEpisodes.values(), tmdbSeason, position.number())
                        : tmdbEpisodes.get(position.number());
                boolean mapped = tmdbEpisode != null && episode.getNumber() != tmdbEpisode.getNumber();
                boolean valid = semantic ? tmdbEpisode != null : mapped
                        ? TmdbEpisodeMatcher.shouldApplyMapped(episode, tmdbEpisode, position.season(), position.number())
                        : TmdbEpisodeMatcher.shouldApplyAutomatic(episode, tmdbEpisode, position.number());
                if (valid && mapped) episode.setMappedTmdbEpisode(tmdbEpisode);
                else episode.setTmdbEpisode(valid ? tmdbEpisode : null);
            }
        }
    }

    private int tmdbEpisodeDataSeason(List<Episode> sourceEpisodes) {
        List<Integer> availableSeasons = availableSeasonNumbers(sourceEpisodes);
        if (availableSeasons.size() == 1) return availableSeasons.get(0);
        if (availableSeasons.contains(selectedSeasonNumber)) return selectedSeasonNumber;
        Integer fallbackSeason = tmdbSeasonChoiceResolution().getSelectedSeason();
        return fallbackSeason == null || !seasonNumbers.contains(fallbackSeason) ? -1 : fallbackSeason;
    }

    private void fetchSeasonIfNeeded(int seasonNumber) {
        fetchSeasonIfNeeded(seasonNumber, false);
    }

    private void fetchSeasonIfNeeded(int seasonNumber, boolean refresh) {
        if (seasonNumber < 0 || (!refresh && tmdbSeasonEpisodes.containsKey(seasonNumber)) || loadingSeasons.contains(seasonNumber) || matchedTmdbItem == null || !"tv".equalsIgnoreCase(matchedTmdbItem.getMediaType()) || !canMatchTmdb()) return;
        if (!refresh && hasCompleteSourceSeason(seasonNumber)) return;
        int generation = loadGeneration;
        TmdbItem item = matchedTmdbItem;
        JsonObject detail = matchedTmdbDetail;
        TmdbConfig config = tmdbConfig;
        loadingSeasons.add(seasonNumber);
        updateEpisodeSkeleton();
        detailTasks.submit(Task.largeExecutor(), () -> {
            try {
                JsonObject season = tmdbService.season(item, seasonNumber, config, detail, refresh);
                List<TmdbEpisode> episodes = tmdbService.episodes(season, config, item.getTmdbId(), seasonNumber);
                List<TmdbPerson> cast = tmdbService.seasonCast(season, config);
                List<String> photos = tmdbService.seasonPhotos(season, config);
                runOnAliveUi(() -> {
                    if (!isTmdbRequestCurrent(generation, item)) return;
                    loadingSeasons.remove(seasonNumber);
                    tmdbSeasonEpisodes.put(seasonNumber, episodes);
                    seasonEpisodeCounts.put(seasonNumber, episodes.size());
                    tmdbSeasonCast.put(seasonNumber, cast);
                    tmdbSeasonPhotos.put(seasonNumber, photos);
                    clearSeasonResolutionCache();
                    lastEpisodeMediaSeason = Integer.MIN_VALUE;
                    if (seasonNumber == tmdbEpisodeDataSeason(selectedFlag == null ? null : selectedFlag.getEpisodes())) {
                        renderEpisodes();
                        binding.episodeContainer.post(() -> {
                            if (!isTmdbRequestCurrent(generation, item)) return;
                            rerenderEpisodeViewportOnly(false, true, true);
                        });
                    }
                });
            } catch (Throwable ignored) {
                runOnAliveUi(() -> {
                    if (!isTmdbRequestCurrent(generation, item)) return;
                    loadingSeasons.remove(seasonNumber);
                    updateEpisodeSkeleton();
                });
            }
        });
    }

    private void refreshFirstSeasonIfStaleSplit(List<Episode> sourceEpisodes) {
        if (sourceEpisodes == null || sourceEpisodes.isEmpty() || hasExplicitSeasonNumbers(sourceEpisodes)) return;
        int firstSeason = firstSeasonNumber(matchedTmdbDetail);
        if (firstSeason < 0 || refreshedSingleSeasonProbes.contains(firstSeason) || loadingSeasons.contains(firstSeason) || hasCompleteSourceSeason(firstSeason)) return;
        int expectedCount = Math.max(0, seasonEpisodeCounts.getOrDefault(firstSeason, 0));
        List<TmdbEpisode> cachedEpisodes = tmdbSeasonEpisodes.get(firstSeason);
        int cachedCount = cachedEpisodes == null ? 0 : cachedEpisodes.size();
        int neededCount = expectedCount > 0 ? Math.min(expectedCount, sourceEpisodes.size()) : sourceEpisodes.size();
        if (cachedCount >= neededCount) return;
        refreshedSingleSeasonProbes.add(firstSeason);
        fetchSeasonIfNeeded(firstSeason, true);
    }

    private void updateEpisodeSkeleton() {
        int tmdbSeason = tmdbEpisodeDataSeason(selectedFlag == null ? null : selectedFlag.getEpisodes());
        boolean loading = tmdbSeason >= 0 && loadingSeasons.contains(tmdbSeason);
        binding.episodeSkeleton.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private void bindSeasonTmdbMedia(int seasonNumber) {
        castItems.clear();
        List<TmdbPerson> seasonCast = tmdbSeasonCast.get(seasonNumber);
        castItems.addAll(seasonCast == null || seasonCast.isEmpty() ? detailCastItems : seasonCast);

        tmdbEpisodePhotos.clear();
        List<String> seasonPhotos = tmdbSeasonPhotos.get(seasonNumber);
        if (seasonPhotos == null || seasonPhotos.isEmpty()) {
            tmdbEpisodePhotos.addAll(detailTmdbPhotos);
        } else {
            for (String url : seasonPhotos) tmdbEpisodePhotos.add(TmdbImageSelector.photoTier(url));
        }
    }

    private boolean hasExplicitSeasonNumbers(List<Episode> episodes) {
        if (episodes == explicitSeasonSource) return explicitSeasonCache;
        explicitSeasonSource = episodes;
        explicitSeasonCache = false;
        if (episodes == null) return false;
        for (Episode episode : episodes) {
            if (sourceSeasonNumber(episode) <= 0) continue;
            explicitSeasonCache = true;
            break;
        }
        return explicitSeasonCache;
    }


    private boolean hasCompleteExplicitSeasonMapping(List<Episode> episodes) {
        return EpisodeSeasonPolicy.hasCompleteExplicitSeasonMapping(sourceSeasonNumbers(episodes), seasonNumbers);
    }

    private int sourceEpisodeNumber(Episode episode) {
        return episode == null ? -1 : episode.getNumber();
    }

    private int explicitSourceSeasonNumber(Episode episode) {
        if (episode == null) return -1;
        String name = episode.getName();
        int sourceSeason;
        synchronized (sourceEpisodeSeasonCache) {
            SourceEpisodeSeason cached = sourceEpisodeSeasonCache.get(episode);
            if (cached != null && TextUtils.equals(cached.name(), name)) {
                sourceSeason = cached.season();
            } else {
                sourceSeason = EpisodeSeasonPolicy.resolveExplicitSourceSeason(episode.getName());
                sourceEpisodeSeasonCache.put(episode, new SourceEpisodeSeason(name, sourceSeason));
            }
        }
        return sourceSeason;
    }

    private int sourceSeasonNumber(Episode episode) {
        if (episode == null) return -1;
        int sourceSeason = explicitSourceSeasonNumber(episode);
        if (sourceSeason >= 0) return sourceSeason;
        TmdbEpisode tmdbEpisode = episode.getAutomaticTmdbEpisode();
        return tmdbEpisode != null && tmdbEpisode.getNumber() > 0 && tmdbEpisode.getSeasonNumber() >= 0
                ? tmdbEpisode.getSeasonNumber()
                : -1;
    }

    private int sourceSeasonNumberAt(List<Episode> episodes, int index, Episode episode) {
        if (episodes != null && index >= 0 && index < episodes.size()) {
            List<Integer> sourceSeasons = sourceSeasonNumbers(episodes);
            if (index < sourceSeasons.size()) return sourceSeasons.get(index);
        }
        return sourceSeasonNumber(episode);
    }

    private int sourceTitleSeasonNumber() {
        int number = selectedFlag == null ? -1 : EpisodeSeasonPolicy.resolveExplicitSourceSeason(selectedFlag.getShow());
        if (number >= 0) return number;
        number = sourceSeasonNumber(sourceVodName);
        if (number >= 0) return number;
        number = sourceSeasonNumber(getNameText());
        if (number >= 0) return number;
        number = vod == null ? -1 : sourceSeasonNumber(vod.getName());
        if (number >= 0) return number;
        return sourceEpisodeSeasonNumber();
    }


    private int sourceEpisodeSeasonNumber() {
        List<Flag> flags = selectedFlag != null ? List.of(selectedFlag) : vod == null ? List.of() : vod.getFlags();
        Integer season = null;
        for (Flag flag : flags) {
            if (flag == null || flag.getEpisodes() == null) continue;
            List<Integer> sourceSeasons = sourceSeasonNumbers(flag.getEpisodes());
            for (int candidate : sourceSeasons) {
                if (candidate < 0) continue;
                if (season != null && season != candidate) return -1;
                season = candidate;
            }
        }
        return season == null ? -1 : season;
    }

    private int sourceSeasonNumber(String text) {
        if (TextUtils.isEmpty(text)) return -1;
        int resolved = EpisodeSeasonPolicy.resolveSourceSeason(text);
        if (resolved >= 0) return resolved;
        Matcher matcher = SOURCE_SEASON.matcher(text);
        while (matcher.find()) {
            int number = normalizeSourceNumber(firstNonEmptyGroup(matcher, 1, 2, 3));
            if (number >= 0) return number;
        }
        return -1;
    }

    private String firstNonEmptyGroup(Matcher matcher, int... groups) {
        if (matcher == null || groups == null) return "";
        for (int group : groups) {
            String value = matcher.group(group);
            if (!TextUtils.isEmpty(value)) return value;
        }
        return "";
    }

    private int normalizeSourceNumber(String value) {
        if (TextUtils.isEmpty(value)) return -1;
        value = value.trim();
        try {
            if (value.matches("\\d+")) return Integer.parseInt(value.replaceFirst("^0+(?!$)", ""));
        } catch (Exception ignored) {
            return -1;
        }
        int number = parseSmallChineseNumber(value);
        return number > 0 ? number : -1;
    }

    private int parseSmallChineseNumber(String value) {
        if (TextUtils.isEmpty(value)) return 0;
        value = value.replace("两", "二").replace("零", "").replace("〇", "");
        if (value.matches("[一二三四五六七八九]")) return chineseDigit(value.charAt(0));
        int tenIndex = value.indexOf("十");
        if (tenIndex >= 0) {
            int tens = tenIndex == 0 ? 1 : chineseDigit(value.charAt(tenIndex - 1));
            int ones = tenIndex == value.length() - 1 ? 0 : chineseDigit(value.charAt(tenIndex + 1));
            return tens * 10 + ones;
        }
        return 0;
    }

    private int chineseDigit(char value) {
        return switch (value) {
            case '一' -> 1;
            case '二' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> 0;
        };
    }

    private List<Episode> visibleEpisodes(List<Episode> episodes) {
        if (episodes == visibleEpisodeSource && selectedSeasonNumber == visibleEpisodeSeason) return visibleEpisodeCache;
        visibleEpisodeCache = computeVisibleEpisodes(episodes);
        visibleEpisodeSource = episodes;
        visibleEpisodeSeason = selectedSeasonNumber;
        return visibleEpisodeCache;
    }

    private List<Episode> computeVisibleEpisodes(List<Episode> episodes) {
        if (episodes == null || episodes.isEmpty()) return List.of();
        List<Integer> availableSeasons = availableSeasonNumbers(episodes);
        if (availableSeasons.size() <= 1 || selectedSeasonNumber < 0) return episodes;
        if (!availableSeasons.contains(selectedSeasonNumber)) return episodes;
        if (tmdbSeasonBinding != null && !tmdbSeasonBinding.getSegments().isEmpty()) {
            TmdbSeasonSegment segment = null;
            for (TmdbSeasonSegment candidate : tmdbSeasonBinding.getSegments()) {
                if (candidate.getSeasonNumber() == selectedSeasonNumber) {
                    segment = candidate;
                    break;
                }
            }
            if (segment != null) {
                int start = Math.max(0, segment.getSourceEpisodeStartIndex());
                int end = Math.min(episodes.size() - 1, segment.getSourceEpisodeEndIndex());
                if (start <= end) return new ArrayList<>(episodes.subList(start, end + 1));
            }
        }
        if (hasCompleteExplicitSeasonMapping(episodes)) {
            List<Episode> visible = new ArrayList<>();
            List<Integer> sourceSeasons = sourceSeasonNumbers(episodes);
            for (int i = 0; i < episodes.size(); i++) if (sourceSeasons.get(i) == selectedSeasonNumber) visible.add(episodes.get(i));
            return visible.isEmpty() ? episodes : visible;
        }
        if (EpisodeSeasonPolicy.canMapFlatEpisodeKeys(sourceEpisodeNumbers(episodes), seasonNumbers, seasonEpisodeCounts)) {
            List<Episode> visible = new ArrayList<>();
            for (Episode episode : episodes) {
                EpisodeSeasonPolicy.SeasonEpisode mapped = EpisodeSeasonPolicy.mapFlatEpisodeNumber(
                        episode == null ? -1 : episode.getNumber(), seasonNumbers, seasonEpisodeCounts);
                if (mapped != null && mapped.seasonNumber() == selectedSeasonNumber) visible.add(episode);
            }
            return visible.isEmpty() ? episodes : visible;
        }
        return episodes;
    }

    private int seasonForEpisode(Episode episode, List<Episode> episodes) {
        List<Integer> availableSeasons = availableSeasonNumbers(episodes);
        if (availableSeasons.isEmpty()) return -1;
        if (availableSeasons.size() == 1) return availableSeasons.get(0);
        int index = episode == null || episodes == null ? -1 : episodes.indexOf(episode);
        int sourceSeason = sourceSeasonNumberAt(episodes, index, episode);
        if (availableSeasons.contains(sourceSeason)) return sourceSeason;
        if (index >= 0 && tmdbSeasonBinding != null) {
            for (TmdbSeasonSegment segment : tmdbSeasonBinding.getSegments()) {
                if (index >= segment.getSourceEpisodeStartIndex()
                        && index <= segment.getSourceEpisodeEndIndex()
                        && availableSeasons.contains(segment.getSeasonNumber())) return segment.getSeasonNumber();
            }
        }
        EpisodeSeasonPolicy.SeasonEpisode mapped = EpisodeSeasonPolicy.mapFlatEpisodeNumber(
                episode == null ? -1 : episode.getNumber(), seasonNumbers, seasonEpisodeCounts);
        if (mapped != null && availableSeasons.contains(mapped.seasonNumber())) return mapped.seasonNumber();
        if (selectedSeasonNumber > 0 && availableSeasons.contains(selectedSeasonNumber) && sourceEpisodeNumber(episode) > 0) return selectedSeasonNumber;
        return availableSeasons.get(0);
    }

    private boolean onRecommendationLongClick(TmdbItem item, String source) {
        com.fongmi.android.tv.ui.dialog.AiRecommendationInfoDialog.show(this, item, source, this::onRecommendationNotInterested);
        return true;
    }

    private void onRecommendationNotInterested(TmdbItem item) {
        relatedItems.removeIf(candidate -> sameRecommendationItem(candidate, item));
        personalTmdbItems.removeIf(candidate -> sameRecommendationItem(candidate, item));
        personalDoubanItems.removeIf(candidate -> sameRecommendationItem(candidate, item));
        personalAiItems.removeIf(candidate -> sameRecommendationItem(candidate, item));
        relatedAdapter.removeItem(item);
        personalTmdbAdapter.removeItem(item);
        personalDoubanAdapter.removeItem(item);
        personalAiAdapter.removeItem(item);
        showAiRecommendationReason(item, false);
        bindTmdbSection();
    }

    private boolean sameRecommendationItem(TmdbItem first, TmdbItem second) {
        return TmdbRecommendationRows.sameIdentity(first, second);
    }

    private boolean mergeRecommendationRatings(List<TmdbItem> current, List<TmdbItem> enriched) {
        if (current == null || enriched == null || current.isEmpty() || enriched.isEmpty()) return false;
        boolean changed = false;
        for (TmdbItem candidate : enriched) {
            if (candidate == null || candidate.getDoubanRating() <= 0) continue;
            for (int index = 0; index < current.size(); index++) {
                TmdbItem existing = current.get(index);
                if (!sameRecommendationItem(existing, candidate)) continue;
                if (Double.compare(existing.getDoubanRating(), candidate.getDoubanRating()) != 0) {
                    current.set(index, candidate);
                    changed = true;
                }
                break;
            }
        }
        return changed;
    }

    private void loadRelatedVideosForCurrentContext() {
        if (matchedTmdbItem == null || tmdbConfig == null || !isTmdbAllowedForCurrentSite()) return;
        int seasonNumber = -1;
        int episodeNumber = -1;
        if (matchedTmdbItem.isTv()) {
            TmdbEpisode tmdbEpisode = selectedEpisode == null ? null : selectedEpisode.getTmdbEpisode();
            seasonNumber = tmdbEpisode != null && tmdbEpisode.getSeasonNumber() >= 0 ? tmdbEpisode.getSeasonNumber() : selectedSeasonNumber;
            episodeNumber = tmdbEpisode != null && tmdbEpisode.getNumber() > 0 ? tmdbEpisode.getNumber() : sourceEpisodeNumber(selectedEpisode);
        }
        String contextKey = matchedTmdbItem.getMediaType() + ":" + matchedTmdbItem.getTmdbId() + ":" + seasonNumber + ":" + episodeNumber + ":" + tmdbConfig.getLanguage();
        if (isTmdbSourceOnly()) {
            relatedVideoGeneration++;
            relatedVideoLoading = false;
            relatedVideoContextKey = contextKey;
            relatedVideoItems.clear();
            relatedVideoItems.addAll(TmdbSourceAdapter.videos(
                    matchedTmdbDetail,
                    matchedTmdbItem.getMediaType(),
                    seasonNumber,
                    episodeNumber,
                    tmdbConfig.getLanguage()));
            bindTmdbSection();
            return;
        }
        if (!isTmdbNetworkAllowed() || !tmdbConfig.isReady()) return;
        if (contextKey.equals(relatedVideoContextKey)) return;
        int generation = loadGeneration;
        int videoGeneration = ++relatedVideoGeneration;
        TmdbItem item = matchedTmdbItem;
        JsonObject sourceDetail = matchedTmdbDetail;
        final int requestSeasonNumber = seasonNumber;
        final int requestEpisodeNumber = episodeNumber;
        relatedVideoContextKey = contextKey;
        relatedVideoLoading = true;
        relatedVideoItems.clear();
        bindTmdbSection();
        boolean sourceComplete = hasCompleteSourceVideos(item, requestSeasonNumber, requestEpisodeNumber);
        detailTasks.submit(() -> {
            List<TmdbVideo> loaded = new ArrayList<>();
            try {
                loaded = sourceComplete
                        ? TmdbSourceAdapter.videos(sourceDetail, item.getMediaType(), requestSeasonNumber, requestEpisodeNumber, tmdbConfig.getLanguage())
                        : tmdbService.relatedVideos(item, requestSeasonNumber, requestEpisodeNumber, tmdbConfig);
            } catch (Throwable e) {
                SpiderDebug.log("tmdb-video", "standalone related failed media=%s id=%d season=%d episode=%d error=%s", item.getMediaType(), item.getTmdbId(), requestSeasonNumber, requestEpisodeNumber, e.getMessage());
            }
            List<TmdbVideo> result = loaded;
            runOnUiThread(() -> {
                if (generation != loadGeneration || videoGeneration != relatedVideoGeneration || !contextKey.equals(relatedVideoContextKey) || !isSameTmdbItem(item, matchedTmdbItem)) return;
                relatedVideoLoading = false;
                relatedVideoItems.clear();
                relatedVideoItems.addAll(result);
                bindTmdbSection();
            });
        });
    }

    private void bindTmdbSection() {
        displayedMetadataPhotos = metadataContent.mergePhotos(tmdbEpisodePhotos);
        List<TmdbPerson> displayedCast = metadataContent.mergeCast(castItems);
        List<TmdbPerson> displayedCreators = metadataContent.mergeCrew(creatorItems);
        boolean hasCast = !displayedCast.isEmpty();
        boolean hasCreators = !displayedCreators.isEmpty();
        boolean hasPhotos = !displayedMetadataPhotos.isEmpty();
        boolean hasPosters = !detailTmdbPosters.isEmpty();
        boolean hasRelated = !relatedItems.isEmpty();
        boolean hasRelatedVideos = !relatedVideoItems.isEmpty();
        boolean hasPersonalTmdb = !personalTmdbItems.isEmpty();
        boolean hasPersonalDouban = !personalDoubanItems.isEmpty();
        boolean hasPersonalAi = !personalAiItems.isEmpty();
        boolean hasExternalLinks = binding.externalLinksContainer.getChildCount() > 0;
        tmdbSectionHasMedia = hasPhotos || hasPosters || hasCast || hasCreators || hasRelated || hasRelatedVideos
                || hasPersonalTmdb || hasPersonalDouban || hasPersonalAi || hasExternalLinks;
        bindMetadataComments();
        updateTmdbSectionVisibility();

        binding.episodePhotoTitle.setVisibility(hasPhotos ? View.VISIBLE : View.GONE);
        binding.episodePhotoList.setVisibility(hasPhotos ? View.VISIBLE : View.GONE);
        episodePhotoAdapter.setItems(displayedMetadataPhotos);
        episodePhotoAdapter.rebindAttached(binding.episodePhotoList);

        int sectionGapDp = modeController.isPlayerMode() && !modeController.isCinemaStyle() ? 12 : 20;
        setTopMargin(binding.posterTitle, hasPhotos ? sectionGapDp : 0);
        binding.posterTitle.setVisibility(hasPosters ? View.VISIBLE : View.GONE);
        binding.posterList.setVisibility(hasPosters ? View.VISIBLE : View.GONE);
        posterAdapter.setItems(detailTmdbPosters);
        posterAdapter.rebindAttached(binding.posterList);

        setTopMargin(binding.relatedVideoTitle, hasPhotos || hasPosters ? sectionGapDp : 0);
        binding.relatedVideoTitle.setVisibility(hasRelatedVideos ? View.VISIBLE : View.GONE);
        binding.relatedVideoList.setVisibility(hasRelatedVideos ? View.VISIBLE : View.GONE);
        relatedVideoAdapter.setItems(relatedVideoItems);
        relatedVideoAdapter.rebindAttached(binding.relatedVideoList);

        setTopMargin(binding.castTitle, hasPhotos || hasPosters || hasRelatedVideos ? sectionGapDp : 0);
        binding.castTitle.setVisibility(hasCast ? View.VISIBLE : View.GONE);
        binding.castList.setVisibility(hasCast ? View.VISIBLE : View.GONE);
        castAdapter.setItems(displayedCast);
        castAdapter.rebindAttached(binding.castList);

        setTopMargin(binding.creatorTitle, hasPhotos || hasPosters || hasRelatedVideos || hasCast ? sectionGapDp : 0);
        binding.creatorTitle.setVisibility(hasCreators ? View.VISIBLE : View.GONE);
        binding.creatorList.setVisibility(hasCreators ? View.VISIBLE : View.GONE);
        creatorAdapter.setItems(displayedCreators);
        creatorAdapter.rebindAttached(binding.creatorList);

        setTopMargin(binding.relatedTitle, hasPhotos || hasPosters || hasRelatedVideos || hasCast || hasCreators ? sectionGapDp : 0);
        binding.relatedTitle.setVisibility(hasRelated ? View.VISIBLE : View.GONE);
        binding.relatedList.setVisibility(hasRelated ? View.VISIBLE : View.GONE);
        relatedAdapter.setItems(relatedItems);
        relatedAdapter.rebindAttached(binding.relatedList);

        setTopMargin(binding.personalTmdbTitle, hasPhotos || hasPosters || hasCast || hasCreators || hasRelated || hasRelatedVideos ? sectionGapDp : 0);
        binding.personalTmdbTitle.setVisibility(hasPersonalTmdb ? View.VISIBLE : View.GONE);
        binding.personalTmdbList.setVisibility(hasPersonalTmdb ? View.VISIBLE : View.GONE);
        personalTmdbAdapter.setItems(personalTmdbItems);
        personalTmdbAdapter.rebindAttached(binding.personalTmdbList);

        setTopMargin(binding.personalDoubanTitle, hasPhotos || hasPosters || hasCast || hasCreators || hasRelated || hasRelatedVideos || hasPersonalTmdb ? sectionGapDp : 0);
        binding.personalDoubanTitle.setVisibility(hasPersonalDouban ? View.VISIBLE : View.GONE);
        binding.personalDoubanList.setVisibility(hasPersonalDouban ? View.VISIBLE : View.GONE);
        personalDoubanAdapter.setItems(personalDoubanItems);
        personalDoubanAdapter.rebindAttached(binding.personalDoubanList);

        setTopMargin(binding.personalAiTitle, hasPhotos || hasPosters || hasCast || hasCreators || hasRelated || hasRelatedVideos || hasPersonalTmdb || hasPersonalDouban ? sectionGapDp : 0);
        binding.personalAiTitle.setVisibility(hasPersonalAi ? View.VISIBLE : View.GONE);
        binding.personalAiList.setVisibility(hasPersonalAi ? View.VISIBLE : View.GONE);
        personalAiAdapter.setItems(personalAiItems);
        personalAiAdapter.rebindAttached(binding.personalAiList);
        if (!hasPersonalAi) showAiRecommendationReason(null, false);

        // 防御性加固：这些列表与选集同为嵌套 RecyclerView，慢查询多阶段 apply 下理论上也可能
        // 卡成“适配器有数据、屏上 0 卡片”的错位态（实测未复现，因它们是固定高度不会塌陷，触发
        // 条件苛刻得多）。下一帧统一检测并恢复，成因与破法见 recoverRecyclerViewIfDetached。
        binding.episodePhotoList.post(this::recoverTmdbSectionListsIfDetached);

        setTopMargin(binding.externalLinksTitle, hasPhotos || hasPosters || hasCast || hasCreators || hasRelated || hasRelatedVideos || hasPersonalTmdb || hasPersonalDouban || hasPersonalAi ? 20 : 0);
        binding.externalLinksTitle.setVisibility(hasExternalLinks ? View.VISIBLE : View.GONE);
        binding.externalLinksContainer.setVisibility(hasExternalLinks ? View.VISIBLE : View.GONE);

    }

    private void updateTmdbSectionVisibility() {
        boolean hasMetadataComments = binding.metadataCommentsSection.getVisibility() == View.VISIBLE;
        binding.tmdbSection.setVisibility(hasMetadataComments || tmdbSectionHasMedia ? View.VISIBLE : View.GONE);
    }


    private void showAiRecommendationReason(TmdbItem item, boolean focused) {
        if (binding == null) return;
        String reason = item == null ? "" : item.getRecommendationReason();
        if (TextUtils.isEmpty(reason) && item != null) reason = item.getOverview();
        if (!focused || TextUtils.isEmpty(reason)) {
            binding.personalAiReason.setText("");
            binding.personalAiReason.setVisibility(View.GONE);
            return;
        }
        binding.personalAiReason.setText(getString(R.string.ai_recommendation_reason_preview, reason));
        binding.personalAiReason.setVisibility(View.VISIBLE);
        scrollAiRecommendationReasonIntoView();
    }

    private void scrollAiRecommendationReasonIntoView() {
        binding.personalAiReason.post(() -> {
            if (binding == null || binding.personalAiReason.getVisibility() != View.VISIBLE) return;
            Rect rect = new Rect(0, 0, binding.personalAiReason.getWidth(), binding.personalAiReason.getHeight());
            binding.scroll.offsetDescendantRectToMyCoords(binding.personalAiReason, rect);
            int viewportTop = binding.scroll.getScrollY();
            int viewportBottom = viewportTop + binding.scroll.getHeight() - binding.scroll.getPaddingBottom();
            int padding = ResUtil.dp2px(12);
            int bottomGap = rect.bottom - viewportBottom + padding;
            if (bottomGap > 0) {
                binding.scroll.smoothScrollBy(0, bottomGap);
            } else if (rect.top < viewportTop) {
                binding.scroll.smoothScrollBy(0, rect.top - viewportTop - padding);
            }
        });
    }

    private void initHistory() {
        // 原源模式的历史由会话内核持有（原 cid/key 已核对过），不再走 intent payload 复原：
        // 复原链在季进度快照缺失时会返回 null，那会让整页静默变空。
        if (isOriginSession()) {
            history = mOrigin.history();
            syncDanmakuCompatHistory();
            updatePlayLabel();
            return;
        }
        History resumeHistory = getIntentResumeHistory();
        if (isResumeFromHistory() && resumeHistory == null) {
            Notify.show(R.string.history_record_missing);
            finish();
            return;
        }
        history = resumeHistory == null
                ? History.findPlayback(getHistoryKey(), List.of(vod.getName(), getNameText()), vod.getFlags(), matchedTmdbItem, sourceTitleSeasonNumber())
                : resumeHistory.forPlaybackKey(getHistoryKey(), VodConfig.getCid());
        if (history == null) {
            history = new History();
            history.setKey(getHistoryKey());
            history.setCid(isOriginSession() ? mOrigin.history().getCid() : VodConfig.getCid());
            history.setVodName(vod.getName());
            history.findEpisode(vod.getFlags());
        }
        if (!TextUtils.isEmpty(getMarkText())) history.setVodRemarks(getMarkText());
        syncDanmakuCompatHistory();
        updatePlayLabel();
    }

    private void reloadHistoryAfterTmdbMatch() {
        if (vod == null || matchedTmdbItem == null || isResumeFromHistory()) return;
        initHistory();
    }

    private void applyReloadedHistorySelection() {
        if (playbackSelectionTouched || detailPlayerActive || inlineStarted || vod == null || vod.getFlags() == null || vod.getFlags().isEmpty()) return;
        selectedFlag = findInitialFlag(vod.getFlags());
        selectedEpisode = null;
        selectedSeasonNumber = getIntentPlaybackSeasonNumber();
        resetEpisodeRange();
        renderFlagSelection();
        renderEpisodes();
    }

    private float getInlinePlaybackSpeed() {
        return history == null ? PlayerSetting.getDefaultSpeed() : history.getPlaybackSpeed(PlayerSetting.getDefaultSpeed());
    }

    private void updatePlayLabel() {
        if (selectedEpisode != null) {
            boolean canResume = history != null && isHistoryEpisode(selectedEpisode, history) && history.getPosition() > 0;
            binding.play.setText(canResume ? getString(R.string.detail_play_resume, historyEpisodeTitle(selectedEpisode)) : getString(R.string.detail_play_now));
            return;
        }
        boolean hasResume = history != null && history.getPosition() > 0 && !TextUtils.isEmpty(history.getVodRemarks());
        binding.play.setText(hasResume ? getString(R.string.detail_play_resume, history.getVodRemarks()) : getString(R.string.detail_play_now));
    }

    private void onPlay() {
        if (vod == null) return;
        if (enterInlineFullscreenIfCurrentInlinePlayback(selectedEpisode)) return;
        saveInlineHistory();
        updateInlineHistory(selectedEpisode);

        modeController.play();
    }

    private void playDefaultPlayback() {
        if (defaultPlaybackLaunchPending) return;
        defaultPlaybackLaunchPending = true;
        ActivityLaunch.postOnAnimation(this, () -> {
            defaultPlaybackLaunchPending = false;
            if (isFinishing() || isDestroyed()) return;
            if (isOriginSession()) {
                Episode episode = playbackEpisode();
                if (history == null || selectedFlag == null || episode == null) return;
                // 先保存已选集的现有历史快照，再关闭本页租约；payload 仍按原 cid/key 恢复。
                if (!Setting.isIncognito()) mOrigin.writeProgress(history, Math.max(0, history.getPosition()), history.getDuration());
                Intent intent = VideoActivity.originHistoryIntent(this, history, selectedFlag, episode);
                originPlaybackHandoff = true;
                loadGeneration++;
                mOrigin.release();
                // 保留已释放对象直到真正返回，避免后台查询 origin() 时重新抢租约。
                startActivity(intent);
                return;
            }
            long start = System.currentTimeMillis();
            logTmdbMatch("原生增强播放标题：raw=%s，缓存标题=%s，详情标题=%s，播放标题=%s", getTmdbRawTitle(), matchedTmdbItem == null ? "" : matchedTmdbItem.getTitle(), tmdbDetailTitle(matchedTmdbItem, matchedTmdbDetail), playbackHistoryName());
            TmdbItem item = playbackTmdbItem();
            EpisodePosition position = historyEpisodePosition(playbackEpisode());
            String tmdbDetailCacheKey = TmdbDetailCache.put(item, matchedTmdbDetail, detailCastItems, TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()), tmdbSeasonEpisodes);
            SpiderDebug.log("tmdb-tv", "play launch prep cost=%dms title=%s", System.currentTimeMillis() - start, playbackHistoryName());
            VideoActivity.startDirectTmdb(this, getKeyText(), getIdText(), playbackHistoryName(), playbackHistoryPic(), playbackMark(), fastPlaybackEpisodeTitles(), item, playbackTmdbVod(), vod, tmdbDetailCacheKey, playbackFlag(), selectedSeasonFlagKey(), playbackEpisodeName(), playbackEpisodeUrl(), position.season(), position.number(), isResumeFromHistory() ? getIntentResumeHistory() : null);
        });
    }

    private Episode playbackEpisode() {
        if (selectedEpisode != null) return selectedEpisode;
        List<Episode> episodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        Episode requested = findEpisodeByUrl(getIntentPlaybackEpisodeUrl(), episodes);
        if (requested != null) return requested;
        Episode saved = history == null ? null : history.getEpisode();
        if (saved == null || episodes == null || episodes.isEmpty()) return null;
        return selectedFlag.find(saved, true);
    }

    private String playbackMark() {
        Episode episode = playbackEpisode();
        if (episode != null && !TextUtils.isEmpty(episode.getName())) return episode.getName();
        return getMarkText();
    }

    private String playbackFlag() {
        return selectedFlag == null ? "" : selectedFlag.getFlag();
    }

    private String playbackEpisodeName() {
        Episode episode = playbackEpisode();
        return episode == null ? "" : Objects.toString(episode.getName(), "");
    }

    private String playbackEpisodeUrl() {
        Episode episode = playbackEpisode();
        return episode == null ? "" : Objects.toString(episode.getUrl(), "");
    }

    private ArrayList<String> fastPlaybackEpisodeTitles() {
        ArrayList<String> result = new ArrayList<>(1);
        Episode episode = playbackEpisode();
        if (episode == null) return result;
        int number = episodeNumberForHistory(episode);
        String title = tmdbEpisodeTitle(number);
        if (number > 0 && !TextUtils.isEmpty(title)) result.add(number + "\t" + title);
        return result;
    }

    private void setTopMargin(View view, int dp) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams marginParams)) return;
        marginParams.topMargin = ResUtil.dp2px(dp);
        view.setLayoutParams(marginParams);
    }

    private void showTmdbEpisodeDetail(Episode episode, int episodeNumber, TmdbEpisode boundTmdbEpisode, RecyclerView returnRecycler) {
        android.content.DialogInterface.OnDismissListener dismissListener = d -> {
            if (binding == null || returnRecycler == null) return;
            returnRecycler.post(() -> {
                if (binding == null || isFinishing() || isDestroyed() || !returnRecycler.isAttachedToWindow()) return;
                rerenderEpisodeViewportOnly(false, true, true);
                if (returnRecycler != binding.episodeContainer) {
                    // 独立选集面板保留原有恢复路径。
                    returnRecycler.post(() -> restoreEpisodeDetailFocus(returnRecycler, episode));
                    return;
                }
                // post/postOnAnimation 不保证刷新已布局；在真实布局后的 pre-draw 恢复精确卡片。
                OneShotPreDrawListener.add(returnRecycler, () -> {
                    if (binding == null || isFinishing() || isDestroyed() || !returnRecycler.isShown()) return;
                    restoreEpisodeDetailFocus(returnRecycler, episode);
                });
                recoverEpisodeViewportIfDetached();
            });
        };

        // 电影场景：直接展示影片详情
        if (matchedTmdbItem != null && matchedTmdbItem.isMovie()) {
            // 电影场景复用 EpisodeDetailDialog（leanback/mobile 都有实现）
            com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, episode, null, null, null, dismissListener);
            return;
        }
        // 剧集场景：详情请求优先使用长按卡片绑定且已通过匹配校验的 TMDB 集。
        // 手动选择季度时，同一线路可能是扁平集列表，卡片绑定对象才是可靠的请求上下文。
        List<Episode> detailEpisodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        int detailSeasonNumber = tmdbEpisodeDataSeason(detailEpisodes);
        int detailEpisodeNumber = episodeNumber;
        if (boundTmdbEpisode != null) {
            if (boundTmdbEpisode.getSeasonNumber() >= 0) detailSeasonNumber = boundTmdbEpisode.getSeasonNumber();
            if (boundTmdbEpisode.getNumber() > 0) detailEpisodeNumber = boundTmdbEpisode.getNumber();
        }
        // 卡片没有有效 TMDB 映射时也必须有反馈；EpisodeDetailDialog 会展示源集名称，
        // 不能只弹 Notify 后结束，否则手动选季下超范围/不匹配的卡片看起来像长按失效。
        if (boundTmdbEpisode == null) {
            com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, episode, getSite(), null, null, dismissListener);
            return;
        }
        if (matchedTmdbItem == null || !"tv".equalsIgnoreCase(matchedTmdbItem.getMediaType()) || detailSeasonNumber < 0 || detailEpisodeNumber <= 0 || !canMatchTmdb()) {
            com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, episode, boundTmdbEpisode, getSite(), Collections.emptyList(), Collections.emptyList(), dismissListener);
            return;
        }
        if (hasCompleteSourceEpisode(detailSeasonNumber, detailEpisodeNumber)) {
            List<String> offlinePhotos = isTmdbNetworkAllowed() ? null : Collections.emptyList();
            List<TmdbPerson> offlineGuests = isTmdbNetworkAllowed() ? null : Collections.emptyList();
            com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, episode, boundTmdbEpisode, getSite(), offlinePhotos, offlineGuests, dismissListener);
            return;
        }
        binding.loading.setVisibility(View.VISIBLE);
        int generation = loadGeneration;
        int detailGeneration = ++tmdbEpisodeDetailGeneration;
        int displaySeasonNumber = detailSeasonNumber;
        int seasonNumber = detailSeasonNumber;
        int requestEpisodeNumber = detailEpisodeNumber;
        TmdbItem item = matchedTmdbItem;
        Flag requestFlag = selectedFlag;
        boolean requestManual = episode != null && episode.isManualTmdbEpisode();
        JsonObject baseDetail = matchedTmdbDetail;
        TmdbConfig config = tmdbConfig;
        detailTasks.submit(Task.largeExecutor(), () -> {
            try {
                JsonObject detail = tmdbService.episode(item, seasonNumber, requestEpisodeNumber, config, baseDetail);
                List<String> photos = tmdbService.episodePhotos(detail, config);
                List<TmdbPerson> guests = tmdbService.episodeGuests(detail, config);
                runOnAliveUi(() -> {
                    if (!isTmdbRequestCurrent(generation, item) || detailGeneration != tmdbEpisodeDetailGeneration) {
                        // guard 失败时也要隐藏 loading，否则覆盖层会阻挡所有界面交互
                        binding.loading.setVisibility(View.GONE);
                        return;
                    }
                    binding.loading.setVisibility(View.GONE);
                    if (selectedFlag != requestFlag || !isTmdbEpisodeDetailTargetCurrent(episode, boundTmdbEpisode, displaySeasonNumber, requestManual)) return;
                    // 复用 EpisodeDetailDialog，传入已拉取的 photos/guests 避免重复 API 请求
                    com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, episode, boundTmdbEpisode, getSite(), photos, guests, dismissListener);
                });
            } catch (Throwable e) {
                runOnAliveUi(() -> {
                    if (!isTmdbRequestCurrent(generation, item) || detailGeneration != tmdbEpisodeDetailGeneration) {
                        // guard 失败时也要隐藏 loading
                        binding.loading.setVisibility(View.GONE);
                        return;
                    }
                    binding.loading.setVisibility(View.GONE);
                    if (selectedFlag != requestFlag || !isTmdbEpisodeDetailTargetCurrent(episode, boundTmdbEpisode, displaySeasonNumber, requestManual)) return;
                    // API 失败也保留详情弹窗，至少让用户看到源集名称，而不是把长按吞掉。
                    com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, episode, boundTmdbEpisode, getSite(), null, null, dismissListener);
                });
            }
        });
    }

    private boolean isTmdbEpisodeDetailTargetCurrent(Episode episode, TmdbEpisode target, int seasonNumber, boolean requestManual) {
        if (requestManual) {
            return isManualEpisodeDetailTargetCurrent(episode, target, seasonNumber,
                    selectedFlag == null ? List.of() : selectedFlag.getEpisodes());
        }
        return isTmdbEpisodeDetailSeasonCurrent(seasonNumber);
    }

    private static boolean isManualEpisodeDetailTargetCurrent(Episode episode, TmdbEpisode target, int seasonNumber, List<Episode> episodes) {
        return episode != null && episode.isManualTmdbEpisode() && episodes.contains(episode)
                && episode.getTmdbEpisode() == target && target != null
                && target.getSeasonNumber() == seasonNumber;
    }

    private boolean isTmdbEpisodeDetailSeasonCurrent(int seasonNumber) {
        if (seasonNumber < 0) return false;
        if (seasonNumber == selectedSeasonNumber) return true;
        List<Episode> episodes = selectedFlag == null ? null : selectedFlag.getEpisodes();
        return seasonNumber == tmdbEpisodeDataSeason(episodes);
    }

    private void restoreEpisodeDetailFocus(RecyclerView recycler, Episode episode) {
        if (recycler == null || episode == null) return;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        if (!(adapter instanceof TmdbEpisodeAdapter episodeAdapter)) return;
        int position = episodeAdapter.getPosition(episode);
        if (position < 0) return;
        focusTmdbRecyclerItem(recycler, position);
    }

    /**
     * 电影场景：炫彩详情长按线路展示影片 TMDB 详情
     */
    private void showMovieDialog(Episode episode) {
        DialogTmdbEpisodeBinding dialogBinding = DialogTmdbEpisodeBinding.inflate(getLayoutInflater());
        AlertDialog dialog = new WebHtvAlertDialogBuilder(this).setView(dialogBinding.getRoot()).create();
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        dialogBinding.panel.setCardBackgroundColor(colors.panel);
        dialogBinding.panel.setStrokeColor(colors.line);
        tintTextTree(dialogBinding.getRoot(), colors);

        // 标题：影片名
        String movieTitle = matchedTmdbItem.getTitle();
        dialogBinding.title.setText(TextUtils.isEmpty(movieTitle) ? episode.getName() : movieTitle);

        // 原始名称：源站文件名，完整多行展示
        String sourceName = episode == null ? "" : episode.getName();
        if (!TextUtils.isEmpty(sourceName) && !sourceName.equals(movieTitle)) {
            dialogBinding.originalName.setText(getString(R.string.detail_episode_original_name, sourceName));
            dialogBinding.originalName.setVisibility(View.VISIBLE);
        } else {
            dialogBinding.originalName.setVisibility(View.GONE);
        }

        // meta：评分 / 上映日期 / 时长
        dialogBinding.meta.setText(movieMeta(matchedTmdbItem, matchedTmdbDetail));
        dialogBinding.meta.setVisibility(TextUtils.isEmpty(dialogBinding.meta.getText()) ? View.GONE : View.VISIBLE);

        // 简介
        String movieOverview = matchedTmdbItem.getOverview();
        if (TextUtils.isEmpty(movieOverview) && matchedTmdbDetail != null) movieOverview = string(matchedTmdbDetail, "overview");
        dialogBinding.overview.setText(TextUtils.isEmpty(movieOverview) ? getString(R.string.detail_tmdb_empty) : movieOverview);

        // crew 区域：电影无分集制作人员信息，隐藏
        dialogBinding.crewTitle.setVisibility(View.GONE);
        dialogBinding.crew.setVisibility(View.GONE);

        // 剧照区域：隐藏（或改用第一张背景图）
        dialogBinding.still.setVisibility(View.GONE);

        // 剧照列表与演员：异步加载
        TmdbPhotoAdapter photoAdapter = new TmdbPhotoAdapter((position, url) -> showPhotoDialog(position, url, new ArrayList<>()));
        photoAdapter.setLight(lightTheme);
        dialogBinding.photoList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        dialogBinding.photoList.setNestedScrollingEnabled(false);
        dialogBinding.photoList.setAdapter(photoAdapter);
        dialogBinding.photoTitle.setVisibility(View.GONE);
        dialogBinding.photoList.setVisibility(View.GONE);

        TmdbPersonAdapter guestAdapter = new TmdbPersonAdapter(this::loadPersonDetail);
        guestAdapter.setItems(new ArrayList<>());
        dialogBinding.guestList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        dialogBinding.guestList.setNestedScrollingEnabled(false);
        dialogBinding.guestList.setAdapter(guestAdapter);
        dialogBinding.guestTitle.setText(R.string.detail_tmdb_cast); // 改成"演员"而非"客串演员"
        dialogBinding.guestTitle.setVisibility(View.GONE);
        dialogBinding.guestList.setVisibility(View.GONE);

        dialogBinding.close.setOnClickListener(view -> dialog.dismiss());
        setButton(dialogBinding.close, colors.control, colors.line, colors.primary);

        dialog.show();
        dialogBinding.close.post(dialogBinding.close::requestFocus);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.56f);
            int width = getResources().getDisplayMetrics().widthPixels;
            window.setLayout((int) (width * (width >= 1200 ? 0.78f : 0.94f)), WindowManager.LayoutParams.WRAP_CONTENT);
        }

        // 异步加载影片剧照与演员
        if (matchedTmdbDetail != null) {
            detailTasks.submit(Task.largeExecutor(), () -> {
                try {
                    List<String> photos = tmdbService.photos(matchedTmdbDetail, tmdbConfig);
                    List<TmdbPerson> cast = tmdbService.cast(matchedTmdbDetail, tmdbConfig);
                    runOnAliveUi(() -> {
                        if (!photos.isEmpty()) {
                            photoAdapter.setItems(photos);
                            dialogBinding.photoTitle.setVisibility(View.VISIBLE);
                            dialogBinding.photoList.setVisibility(View.VISIBLE);
                        }
                        if (!cast.isEmpty()) {
                            guestAdapter.setItems(cast);
                            dialogBinding.guestTitle.setVisibility(View.VISIBLE);
                            dialogBinding.guestList.setVisibility(View.VISIBLE);
                        }
                    });
                } catch (Exception e) {
                    android.util.Log.w("TmdbDetailActivity", "load movie media failed", e);
                }
            });
        }
    }

    private String movieMeta(TmdbItem movieItem, JsonObject detail) {
        List<String> metas = new ArrayList<>();
        double rating = movieItem.getRating();
        if (rating <= 0 && detail != null) rating = doubleValue(detail, "vote_average");
        if (rating > 0) metas.add(String.format(Locale.US, "%.1f", rating));
        if (detail != null) {
            String date = string(detail, "release_date");
            if (!TextUtils.isEmpty(date)) metas.add(date);
            int runtime = (int) doubleValue(detail, "runtime");
            if (runtime > 0) metas.add(getString(R.string.detail_runtime_format, runtime));
        }
        return TextUtils.join(" · ", metas);
    }

    private double doubleValue(JsonObject obj, String key) {
        try {
            if (obj != null && obj.has(key) && !obj.get(key).isJsonNull()) return obj.get(key).getAsDouble();
        } catch (Exception ignored) {
        }
        return 0;
    }

    private void showTmdbEpisodeDialog(Episode episode, int episodeNumber, JsonObject detail, List<String> photos, List<TmdbPerson> guests) {
        DialogTmdbEpisodeBinding dialogBinding = DialogTmdbEpisodeBinding.inflate(getLayoutInflater());
        AlertDialog dialog = new WebHtvAlertDialogBuilder(this).setView(dialogBinding.getRoot()).create();
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        dialogBinding.panel.setCardBackgroundColor(colors.panel);
        dialogBinding.panel.setStrokeColor(colors.line);
        tintTextTree(dialogBinding.getRoot(), colors);
        dialogBinding.title.setText(episodeDetailTitle(episode, episodeNumber, detail));
        String sourceName = episode == null ? "" : episode.getName();
        CharSequence titleText = dialogBinding.title.getText();
        boolean titleHasSource = !TextUtils.isEmpty(titleText) && titleText.toString().contains(sourceName);
        if (!TextUtils.isEmpty(sourceName) && !titleHasSource) {
            dialogBinding.originalName.setText(getString(R.string.detail_episode_original_name, sourceName));
            dialogBinding.originalName.setVisibility(View.VISIBLE);
        } else {
            dialogBinding.originalName.setVisibility(View.GONE);
        }
        dialogBinding.meta.setText(episodeMeta(detail));
        dialogBinding.meta.setVisibility(TextUtils.isEmpty(dialogBinding.meta.getText()) ? View.GONE : View.VISIBLE);
        String overview = tmdbService.translatedOverview(detail, tmdbConfig);
        if (TextUtils.isEmpty(overview)) overview = episode == null ? "" : episode.getDesc();
        dialogBinding.overview.setText(TextUtils.isEmpty(overview) ? getString(R.string.detail_tmdb_empty) : overview);
        String crew = episodeCrew(detail);
        dialogBinding.crewTitle.setVisibility(TextUtils.isEmpty(crew) ? View.GONE : View.VISIBLE);
        dialogBinding.crew.setText(crew);
        dialogBinding.crew.setVisibility(TextUtils.isEmpty(crew) ? View.GONE : View.VISIBLE);
        String still = photos.isEmpty() ? "" : photos.get(0);
        dialogBinding.still.setVisibility(TextUtils.isEmpty(still) ? View.GONE : View.VISIBLE);
        if (!TextUtils.isEmpty(still)) ImgUtil.load(episodeDetailTitle(episode, episodeNumber, detail), still, dialogBinding.still);

        TmdbPhotoAdapter photoAdapter = new TmdbPhotoAdapter((position, url) -> showPhotoDialog(position, url, photos));
        photoAdapter.setLight(lightTheme);
        photoAdapter.setItems(photos);
        dialogBinding.photoList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        dialogBinding.photoList.setNestedScrollingEnabled(false);
        dialogBinding.photoList.setAdapter(photoAdapter);
        dialogBinding.photoTitle.setVisibility(photos.isEmpty() ? View.GONE : View.VISIBLE);
        dialogBinding.photoList.setVisibility(photos.isEmpty() ? View.GONE : View.VISIBLE);

        TmdbPersonAdapter guestAdapter = new TmdbPersonAdapter(this::loadPersonDetail);
        guestAdapter.setItems(guests);
        dialogBinding.guestList.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        dialogBinding.guestList.setNestedScrollingEnabled(false);
        dialogBinding.guestList.setAdapter(guestAdapter);
        dialogBinding.guestTitle.setVisibility(guests.isEmpty() ? View.GONE : View.VISIBLE);
        dialogBinding.guestList.setVisibility(guests.isEmpty() ? View.GONE : View.VISIBLE);
        dialogBinding.close.setOnClickListener(view -> dialog.dismiss());
        setButton(dialogBinding.close, colors.control, colors.line, colors.primary);

        // 对话框关闭后刷新界面，防止按钮失效
        dialog.setOnDismissListener(d -> {
            if (binding == null || binding.episodeContainer == null) return;
            // DEBUG: 添加 Toast 确认修复代码已执行
            Notify.show("详情对话框已关闭，正在刷新界面");
            // RecyclerView 可能仍在恢复布局，下一帧再刷新
            binding.episodeContainer.post(() -> {
                if (episodeAdapter != null) {
                    episodeAdapter.refreshDisplaySettings(binding.episodeContainer);
                }
                // 刷新分组按钮和其他控件状态
                updateEpisodeViewModeButton();
                updateEpisodeFileNameButton();
            });
        });

        dialog.show();
        dialogBinding.close.post(dialogBinding.close::requestFocus);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(0.56f);
            int width = getResources().getDisplayMetrics().widthPixels;
            window.setLayout((int) (width * (width >= 1200 ? 0.78f : 0.94f)), WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void showPhotoDialog(int position, String url) {
        if (TextUtils.isEmpty(url)) return;
        showPhotoDialog(position, url, new ArrayList<>(displayedMetadataPhotos));
    }

    private void showPhotoDialog(int position, String url, List<String> sourcePhotos) {
        if (TextUtils.isEmpty(url)) return;
        List<String> photos = new ArrayList<>(sourcePhotos);
        if (photos.isEmpty()) photos.add(url);
        int start = position >= 0 && position < photos.size() ? position : Math.max(0, photos.indexOf(url));
        int[] current = new int[]{Math.max(0, start)};

        ImageView image = new ImageView(this);
        image.setFocusable(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(0xFF000000);
        image.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(ResUtil.dp2px(38), ResUtil.dp2px(38), android.view.Gravity.CENTER);
        progress.setLayoutParams(progressParams);

        Dialog dialog = new Dialog(this);
        int[] request = new int[]{0};
        FrameLayout content = new FrameLayout(this);
        content.setBackgroundColor(0xFF000000);
        content.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(image);
        content.addView(progress);
        View photoActions = createPhotoActions(dialog, image, progress, photos, current, request);
        content.addView(photoActions);
        int originalOrientation = getRequestedOrientation();
        boolean wasFullscreen = Util.isFullscreen(this);

        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setOnDismissListener(instance -> {
            setRequestedOrientation(originalOrientation);
            if (!wasFullscreen) Util.toggleFullscreen(this, false);
        });
        GestureDetector photoGesture = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent event) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent event) {
                if (photos.size() <= 1) {
                    dialog.dismiss();
                    return true;
                }
                float x = event.getX();
                int width = image.getWidth();
                if (x < width * 0.33f) {
                    showPhotoAt(image, progress, photos, current, request, -1);
                } else if (x > width * 0.67f) {
                    showPhotoAt(image, progress, photos, current, request, 1);
                } else {
                    dialog.dismiss();
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent down, MotionEvent up, float velocityX, float velocityY) {
                if (photos.size() <= 1 || down == null || up == null) return false;
                float distanceX = up.getX() - down.getX();
                if (Math.abs(distanceX) < ResUtil.dp2px(48) || Math.abs(velocityX) < 120f) return false;
                showPhotoAt(image, progress, photos, current, request, distanceX < 0 ? 1 : -1);
                return true;
            }

            @Override
            public void onLongPress(MotionEvent event) {
                if (Util.isMobile()) showPhotoActionDialog(photos.get(current[0]));
            }
        });
        image.setOnTouchListener((view, event) -> photoGesture.onTouchEvent(event));
        dialog.setOnKeyListener((instance, keyCode, event) -> {
            if (!KeyUtil.isActionUp(event)) return false;
            if (photoActions.hasFocus()) return keyCode == KeyEvent.KEYCODE_BACK && dialogCancel(dialog);
            if (keyCode == KeyEvent.KEYCODE_MENU) {
                savePhoto(photos.get(current[0]), null);
                return true;
            }
            if (KeyUtil.isLeftKey(event)) {
                showPhotoAt(image, progress, photos, current, request, -1);
                return true;
            }
            if (KeyUtil.isRightKey(event)) {
                showPhotoAt(image, progress, photos, current, request, 1);
                return true;
            }
            if (KeyUtil.isEnterKey(event)) {
                dialog.dismiss();
                return true;
            }
            return false;
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.black);
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            Util.hideSystemUI(window);
        }
        image.requestFocus();
        loadPhotoImage(image, progress, photos.get(current[0]), request);
        preloadPhotoNeighbors(photos, current[0]);
    }

    private View createPhotoActions(Dialog dialog, ImageView image, ProgressBar progress, List<String> photos, int[] current, int[] request) {
        if (Util.isLeanback()) return createPhotoRemoteActions(dialog, image, progress, photos, current, request);
        return createPhotoMobileActions(photos, current);
    }

    private View createPhotoMobileActions(List<String> photos, int[] current) {
        FrameLayout actions = new FrameLayout(this);
        actions.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        MaterialButton rotate = createPhotoButton(R.string.detail_image_rotate, R.drawable.ic_control_rotate);
        FrameLayout.LayoutParams rotateParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(44), Gravity.TOP | Gravity.START);
        rotateParams.setMargins(ResUtil.dp2px(24), ResUtil.dp2px(28), 0, 0);
        rotate.setLayoutParams(rotateParams);
        rotate.setOnClickListener(view -> togglePhotoOrientation());
        actions.addView(rotate);

        MaterialButton save = createPhotoButton(R.string.detail_image_save, R.drawable.ic_tmdb_download);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(44), Gravity.TOP | Gravity.END);
        params.setMargins(0, ResUtil.dp2px(28), ResUtil.dp2px(24), 0);
        save.setLayoutParams(params);
        save.setOnClickListener(view -> savePhoto(photos.get(current[0]), save));
        actions.addView(save);

        return actions;
    }

    private View createPhotoRemoteActions(Dialog dialog, ImageView image, ProgressBar progress, List<String> photos, int[] current, int[] request) {
        if (image.getId() == View.NO_ID) image.setId(View.generateViewId());
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setPadding(ResUtil.dp2px(10), ResUtil.dp2px(8), ResUtil.dp2px(10), ResUtil.dp2px(8));
        bar.setBackground(createPhotoPanelBackground());
        bar.setElevation(ResUtil.dp2px(8));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(64), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.setMargins(0, 0, 0, ResUtil.dp2px(32));
        bar.setLayoutParams(params);

        MaterialButton previous = createPhotoButton(R.string.detail_image_previous, 0);
        MaterialButton save = createPhotoButton(R.string.detail_image_save, R.drawable.ic_tmdb_download);
        MaterialButton next = createPhotoButton(R.string.detail_image_next, 0);
        MaterialButton close = createPhotoButton(R.string.detail_image_close, 0);
        previous.setOnClickListener(view -> showPhotoAt(image, progress, photos, current, request, -1));
        save.setOnClickListener(view -> savePhoto(photos.get(current[0]), save));
        next.setOnClickListener(view -> showPhotoAt(image, progress, photos, current, request, 1));
        close.setOnClickListener(view -> dialog.dismiss());
        addPhotoBarButton(bar, previous, image);
        addPhotoBarButton(bar, save, image);
        addPhotoBarButton(bar, next, image);
        addPhotoBarButton(bar, close, image);
        image.setNextFocusDownId(save.getId());
        return bar;
    }

    private void addPhotoBarButton(LinearLayout bar, MaterialButton button, ImageView image) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(46));
        params.setMargins(ResUtil.dp2px(5), 0, ResUtil.dp2px(5), 0);
        button.setLayoutParams(params);
        button.setNextFocusUpId(image.getId());
        bar.addView(button);
    }

    private MaterialButton createPhotoButton(int text, int icon) {
        MaterialButton button = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        if (button.getId() == View.NO_ID) button.setId(View.generateViewId());
        button.setText(text);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(ResUtil.dp2px(14), 0, ResUtil.dp2px(14), 0);
        button.setCornerRadius(ResUtil.dp2px(23));
        button.setTextColor(0xFFFFFFFF);
        button.setIconTint(ColorStateList.valueOf(0xFFFFFFFF));
        if (icon != 0) {
            button.setIconResource(icon);
            button.setIconPadding(ResUtil.dp2px(6));
        }
        button.setBackgroundTintList(ColorStateList.valueOf(0x22FFFFFF));
        button.setRippleColor(ColorStateList.valueOf(0x33FFFFFF));
        applyPhotoButtonFocus(button, false);
        button.setOnFocusChangeListener((view, focused) -> applyPhotoButtonFocus(button, focused));
        return button;
    }

    private GradientDrawable createPhotoPanelBackground() {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(0xB3000000);
        drawable.setCornerRadius(ResUtil.dp2px(28));
        drawable.setStroke(ResUtil.dp2px(1), 0x26FFFFFF);
        return drawable;
    }

    private void applyPhotoButtonFocus(MaterialButton button, boolean focused) {
        button.setBackgroundTintList(ColorStateList.valueOf(focused ? 0x33FFFFFF : 0x18FFFFFF));
        button.setStrokeWidth(focused ? focusRingWidthPx() : ResUtil.dp2px(CHIP_STROKE_DP));
        button.setStrokeColor(ColorStateList.valueOf(focused ? focusStroke() : 0x4DFFFFFF));
    }

    private void showPhotoActionDialog(String url) {
        new WebHtvAlertDialogBuilder(this)
                .setItems(new CharSequence[]{getString(R.string.detail_image_save)}, (dialog, which) -> savePhoto(url, null))
                .show();
    }

    private void savePhoto(String url, @Nullable MaterialButton button) {
        if (TextUtils.isEmpty(url) || savingTmdbPhoto) return;
        savingTmdbPhoto = true;
        if (button != null) button.setEnabled(false);
        Notify.show(R.string.detail_image_saving);
        TmdbImageSaver.save(this, highResTmdbImage(url), new TmdbImageSaver.Callback() {
            @Override
            public void success(String name) {
                finishPhotoSave(button);
                Notify.show(getString(R.string.detail_image_save_success, name));
            }

            @Override
            public void error(String message) {
                finishPhotoSave(button);
                String prefix = getString(R.string.detail_image_save_failed);
                Notify.show(TextUtils.isEmpty(message) || prefix.equals(message) ? prefix : prefix + "\n" + message);
            }
        });
    }

    private void finishPhotoSave(@Nullable MaterialButton button) {
        savingTmdbPhoto = false;
        if (button != null) button.setEnabled(true);
    }

    private boolean dialogCancel(Dialog dialog) {
        dialog.dismiss();
        return true;
    }

    private void showPhotoAt(ImageView image, ProgressBar progress, List<String> photos, int[] current, int[] request, int direction) {
        if (photos.isEmpty()) return;
        int next = (current[0] + direction + photos.size()) % photos.size();
        if (next == current[0]) return;
        current[0] = next;
        loadPhotoImage(image, progress, photos.get(current[0]), request);
        preloadPhotoNeighbors(photos, current[0]);
    }

    private void loadPhotoImage(ImageView image, ProgressBar progress, String url, int[] request) {
        int token = ++request[0];
        progress.setVisibility(View.VISIBLE);
        try {
            Glide.with(image)
                    .load(ImgUtil.getUrl(highResTmdbImage(url)))
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .fitCenter()
                    .into(new CustomTarget<Drawable>() {
                        @Override
                        public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                            if (token != request[0]) return;
                            image.setImageDrawable(resource);
                            progress.setVisibility(View.GONE);
                        }

                        @Override
                        public void onLoadFailed(@Nullable Drawable errorDrawable) {
                            if (token != request[0]) return;
                            if (image.getDrawable() == null && errorDrawable != null) image.setImageDrawable(errorDrawable);
                            progress.setVisibility(View.GONE);
                        }

                        @Override
                        public void onLoadCleared(@Nullable Drawable placeholder) {
                        }
                    });
        } catch (Throwable e) {
            progress.setVisibility(View.GONE);
            Notify.show(R.string.detail_tmdb_empty);
        }
    }

    private void preloadPhotoNeighbors(List<String> photos, int current) {
        if (photos.size() <= 1) return;
        List<Integer> positions = new ArrayList<>();
        for (int offset = 1; offset <= PHOTO_PRELOAD_RADIUS && offset < photos.size(); offset++) {
            int next = (current + offset) % photos.size();
            int previous = (current - offset + photos.size()) % photos.size();
            if (!positions.contains(next)) positions.add(next);
            if (!positions.contains(previous)) positions.add(previous);
        }
        for (Integer position : positions) {
            String url = photos.get(position);
            if (TextUtils.isEmpty(url)) continue;
            Glide.with(this).load(ImgUtil.getUrl(highResTmdbImage(url))).diskCacheStrategy(DiskCacheStrategy.ALL).preload();
        }
    }

    private void togglePhotoOrientation() {
        if (!Util.isMobile()) return;
        int actual = getResources().getConfiguration().orientation;
        int target = actual == Configuration.ORIENTATION_LANDSCAPE
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        setRequestedOrientation(target);
    }

    private String highResTmdbImage(String url) {
        return TmdbImageSelector.originalUrl(url);
    }

    private String episodeDetailTitle(Episode episode, int episodeNumber, JsonObject detail) {
        String name = TmdbLanguagePolicy.bestDisplayValue(string(detail, "name"), array(detail, "translations", "translations"), "name", TmdbLanguagePolicy.requestLanguage(tmdbConfig, Setting.getLanguage()));
        if (TextUtils.isEmpty(name)) {
            TmdbEpisode tmdbEpisode = tmdbEpisodes.get(episodeNumber);
            name = tmdbEpisode == null ? "" : tmdbEpisode.getTitle();
        }
        if (TextUtils.isEmpty(name) && episode != null) name = episode.getName();
        return getString(R.string.detail_episode_detail_title, episodeNumber, name);
    }

    private String episodeMeta(JsonObject detail) {
        List<String> parts = new ArrayList<>();
        try {
            String date = string(detail, "air_date");
            if (!TextUtils.isEmpty(date)) parts.add(date);
            if (detail != null && detail.has("runtime") && !detail.get("runtime").isJsonNull()) {
                try {
                    int runtime = detail.get("runtime").getAsInt();
                    if (runtime > 0) parts.add(getString(R.string.detail_runtime_format, runtime));
                } catch (ClassCastException e) {
                    android.util.Log.e("TmdbDetailActivity", "ClassCastException getting runtime: " + e.getMessage());
                }
            }
            if (detail != null && detail.has("vote_average") && !detail.get("vote_average").isJsonNull()) {
                try {
                    double vote = detail.get("vote_average").getAsDouble();
                    if (vote > 0) parts.add(getString(R.string.detail_score, String.format(Locale.US, "%.1f", vote)));
                } catch (ClassCastException e) {
                    android.util.Log.e("TmdbDetailActivity", "ClassCastException getting vote_average: " + e.getMessage());
                }
            }
        } catch (Throwable e) {
            android.util.Log.e("TmdbDetailActivity", "Error in episodeMeta: " + e.getMessage(), e);
        }
        return TextUtils.join(" · ", parts);
    }

    private String episodeCrew(JsonObject detail) {
        Map<String, List<String>> jobs = new LinkedHashMap<>();
        try {
            for (JsonElement element : array(detail, "crew")) {
                try {
                    if (!element.isJsonObject()) continue;
                    JsonObject person = element.getAsJsonObject();
                    String job = string(person, "job", "department");
                    String name = string(person, "name");
                    if (TextUtils.isEmpty(job) || TextUtils.isEmpty(name)) continue;
                    List<String> names = jobs.computeIfAbsent(job, key -> new ArrayList<>());
                    if (!names.contains(name) && names.size() < 4) names.add(name);
                    if (jobs.size() >= 6) break;
                } catch (ClassCastException e) {
                    android.util.Log.e("TmdbDetailActivity", "ClassCastException in episodeCrew element: " + e.getMessage());
                } catch (Throwable e) {
                    android.util.Log.e("TmdbDetailActivity", "Error parsing crew element: " + e.getMessage());
                }
            }
        } catch (Throwable e) {
            android.util.Log.e("TmdbDetailActivity", "Error in episodeCrew: " + e.getMessage(), e);
        }
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : jobs.entrySet()) {
            if (!entry.getValue().isEmpty()) lines.add(entry.getKey() + ": " + TextUtils.join(" / ", entry.getValue()));
        }
        return TextUtils.join("\n", lines);
    }

    private ArrayList<String> selectedTmdbEpisodeTitles() {
        Map<Integer, String> titles = new LinkedHashMap<>();
        for (Map.Entry<Integer, TmdbEpisode> entry : tmdbEpisodes.entrySet()) {
            if (!TextUtils.isEmpty(entry.getValue().getTitle())) titles.put(entry.getKey(), entry.getValue().getTitle());
        }
        List<TmdbEpisode> episodes = tmdbSeasonEpisodes.get(tmdbEpisodeDataSeason(selectedFlag == null ? null : selectedFlag.getEpisodes()));
        if (episodes != null) {
            for (TmdbEpisode episode : episodes) {
                if (!TextUtils.isEmpty(episode.getTitle())) titles.put(episode.getNumber(), episode.getTitle());
            }
        }
        ArrayList<String> result = new ArrayList<>();
        for (Map.Entry<Integer, String> entry : titles.entrySet()) result.add(entry.getKey() + "\t" + entry.getValue());
        return result;
    }

    private Episode findEpisodeByUrl(String url, List<Episode> episodes) {
        if (TextUtils.isEmpty(url) || episodes == null) return null;
        for (Episode episode : episodes) if (url.equals(episode.getUrl())) return episode;
        return null;
    }

    private boolean isHistoryEpisode(Episode episode, History item) {
        if (episode == null || item == null) return false;
        Episode saved = item.getEpisode();
        // 历史集 URL 仍能定位到当前线路条目（同集多版本并存）时启用版本消歧，
        // 避免“点第二版本却被当作第一版本”；换线路/换源/源站刷新后 URL 必然失配，
        // 保留集号容错，保住跨线路续播与刷新后的“继续播放”。
        boolean versionAware = selectedFlag != null && selectedFlag.containsEpisodeUrl(saved);
        if (item.getTmdbEpisodeNumber() > 0 && episode.getTmdbEpisode() != null && episode.getTmdbEpisode().getNumber() > 0) {
            return episode.matchesPlayback(saved, versionAware);
        }
        if (!TextUtils.isEmpty(item.getEpisodeUrl()) && item.getEpisodeUrl().equals(episode.getUrl())) return true;
        return episode.matchesName(saved) || episode.getDisplayName().equals(item.getVodRemarks()) || historyEpisodeTitle(episode).equals(item.getVodRemarks());
    }

    private String historyEpisodeTitle(Episode episode) {
        if(episode!=null)episode=episode.playbackIdentity();
        int number = episodeNumberForHistory(episode);
        String label = number > 0 ? String.valueOf(number) : episode.getDisplayName();
        String title = tmdbEpisodeTitle(number);
        return TmdbEpisodeAdapter.formatTitle(label, episode.getName(), title);
    }

    private String tmdbEpisodeTitle(int number) {
        return tmdbEpisodeTitle(tmdbEpisodeDataSeason(selectedFlag == null ? null : selectedFlag.getEpisodes()), number);
    }

    private String tmdbEpisodeTitle(int seasonNumber, int number) {
        if (number <= 0) return "";
        TmdbEpisode tmdbEpisode = seasonNumber == selectedSeasonNumber || seasonNumber < 0 ? tmdbEpisodes.get(number) : null;
        if (tmdbEpisode != null && !TextUtils.isEmpty(tmdbEpisode.getTitle())) return tmdbEpisode.getTitle();
        List<TmdbEpisode> episodes = tmdbSeasonEpisodes.get(seasonNumber < 0 ? selectedSeasonNumber : seasonNumber);
        if (episodes == null) return "";
        for (TmdbEpisode episode : episodes) {
            if (episode.getNumber() == number && !TextUtils.isEmpty(episode.getTitle())) return episode.getTitle();
        }
        return "";
    }

    private void refreshCurrentHistoryEpisodeTitle() {
        if (selectedEpisode == null || selectedEpisode.isManualTmdbEpisode() || history == null || Setting.isIncognito()) return;
        History saved = History.find(getHistoryKey());
        if (saved == null || !isHistoryEpisode(selectedEpisode, saved)) return;
        String title = historyEpisodeTitle(selectedEpisode);
        boolean changed = setHistoryTmdbEpisodePosition(saved, selectedEpisode);
        if (!TextUtils.isEmpty(title) && !title.equals(saved.getVodRemarks())) {
            saved.setVodRemarks(title);
            changed = true;
        }
        if (!TextUtils.equals(selectedEpisode.getUrl(), saved.getEpisodeUrl())) {
            saved.setEpisodeUrl(selectedEpisode.getUrl());
            changed = true;
        }
        if (!changed) return;
        saved.setVodName(playbackHistoryName());
        saved.setVodPic(playbackHistoryPic());
        saved.markSynced();
        history = saved;
        syncDanmakuCompatHistory();
        History snapshot = saved.copy();
        HistoryWriteQueue.execute(() -> {
            if (snapshot.saveSnapshot(false)) RefreshEvent.history();
        });
    }

    private EpisodePosition historyEpisodePosition(Episode episode) {
        if (episode == null || selectedFlag == null || selectedFlag.getEpisodes() == null) return new EpisodePosition(-1, -1);
        return episodePosition(episode, selectedFlag.getEpisodes());
    }

    /**
     * 播放位置缓存统一使用源站集名，与 mobile 链路的约定一致。
     * 不能用 historyEpisodeTitle()：它依赖异步加载的 TMDB 元数据，元数据未到位时退化成纯集号、
     * 到位后变成正式剧集名，同一集在不同时刻会算出不同 key —— 既读不回自己的进度，
     * 退化后的裸集号还可能命中另一季已看完的槽位，把没看过的集直接送到结尾。
     */
    private String inlineEpisodeCacheKey(Episode episode) {
        if (episode == null) return "";
        EpisodePosition position = historyEpisodePosition(episode);
        int season = position.season() >= 0 ? position.season() : sourceTitleSeasonNumber();
        return EpisodeSeasonPolicy.episodePositionCacheKey(season, episode.getName());
    }

    /**
     * 季号不可靠且当前线路混排多季时，放弃集数播放位置缓存。
     * 这种线路里两季都有"第01集"，裸集名会让没看过的一集读到另一季已看完的进度、直接跳到结尾。
     * 从头开始播比跳到错误位置好。写入侧一并跳过，避免继续污染这些有歧义的槽位。
     */
    private boolean skipEpisodePositionCache() {
        if (selectedFlag == null || selectedFlag.getEpisodes() == null) return false;
        if (sourceTitleSeasonNumber() >= 0) return false;
        Set<Integer> distinct = new HashSet<>();
        for (Integer season : sourceSeasonNumbers(selectedFlag.getEpisodes())) {
            if (season != null && season >= 0) distinct.add(season);
        }
        return distinct.size() > 1;
    }


    private String currentInlineHistoryCacheKey() {
        if (history == null || selectedFlag == null) return "";
        // season 必须取自 history 自身的持久化身份，而不是当前选中状态：切季时 selectedFlag/
        // selectedSeasonNumber 已指向新季，用它们会把上一集的进度写进新季的槽位。
        int season = history.getTmdbEpisodeNumber() > 0 ? history.getTmdbSeasonNumber() : sourceTitleSeasonNumber();
        // 集名沿用源站名（与 inlineEpisodeCacheKey 一致），不用 getVodRemarks()——后者存的是
        // 刮削标题，会随 TMDB 元数据加载状态变化，导致读写 key 对不上。
        Episode episode = selectedFlag.find(history.getEpisode(), true);
        // find() 在 strict 模式下可能返回 null（换线路后集名/编号对不上），按 URL 兜底，避免静默丢进度。
        if (episode == null && !TextUtils.isEmpty(history.getEpisodeUrl())) {
            for (Episode item : selectedFlag.getEpisodes()) {
                if (TextUtils.equals(item.getUrl(), history.getEpisodeUrl())) {
                    episode = item;
                    break;
                }
            }
        }
        return episode == null ? "" : EpisodeSeasonPolicy.episodePositionCacheKey(season, episode.getName());
    }
    private int episodeNumberForHistory(Episode episode) {
        return historyEpisodePosition(episode).number();
    }

    private boolean setHistoryTmdbEpisodePosition(History item, Episode episode) {
        if (item == null || episode == null) return false;
        episode=episode.playbackIdentity();
        if (episode.getTmdbEpisode() != null) return item.setTmdbEpisodePosition(episode);
        // 历史身份可使用当前 TMDB 列表映射；展示层仍保留 TmdbEpisodeMatcher 的保守绑定规则。
        EpisodePosition position = historyEpisodePosition(episode);
        return position.number() > 0 && item.setTmdbEpisodePosition(position.season(), position.number());
    }

    private String playbackHistoryName() {
        return coalesce(matchedTmdbTitle(),
                TmdbUIAdapter.sourceAwareTitle(sourceVodName, matchedTmdbItem, matchedTmdbTitle()),
                vod == null ? "" : vod.getName(), getNameText());
    }

    private String matchedTmdbTitle() {
        return coalesce(tmdbDetailTitle(matchedTmdbItem, matchedTmdbDetail), matchedTmdbItem == null ? "" : matchedTmdbItem.getTitle());
    }

    private String playbackHistoryPic() {
        return coalesce(matchedTmdbItem == null ? "" : matchedTmdbItem.getPosterUrl(), matchedTmdbItem == null ? "" : matchedTmdbItem.getBackdropUrl(), vod == null ? "" : vod.getPic(), getPicText());
    }

    private boolean rawFusionMode() {
        return getDetailMode() == Setting.DETAIL_OPEN_FUSION || getIntent().getBooleanExtra("fusion", false);
    }

    private boolean rawPlayerMode() {
        return getDetailMode() == Setting.DETAIL_OPEN_PLAYER;
    }

    private int getDetailMode() {
        // 返回原始模式，不做 normalize，否则 modeController.isPlayerMode() 永远返回 false
        if (getIntent().hasExtra("detail_mode")) return getIntent().getIntExtra("detail_mode", Setting.DETAIL_OPEN_ENHANCED);
        // 详情直放没有内嵌播放界面；若既无 detail_mode 也无 fusion 标记，只能按当前设置还原，
        // 不能把无标记默认成炫彩详情，否则点击播放会误走融合内嵌播放。
        return Setting.getDetailOpenMode();
    }

    private int detailModeTitle() {
        if (modeController.isFusionMode()) return R.string.setting_detail_open_fusion;
        if (modeController.isPlayerMode()) return R.string.setting_detail_open_player;
        return R.string.setting_detail_open_enhanced;
    }

    private boolean isAutoPlayMode() {
        return getIntent().getBooleanExtra("auto_play", false);
    }

    private boolean shouldUseLoadingOnlyBeforeDefaultPlayback() {
        return isAutoPlayMode() && !modeController.isFusionMode() && !modeController.isPlayerMode();
    }

    private void setLoadingOnlyBeforeDefaultPlayback(boolean loadingOnly) {
        binding.hero.setVisibility(loadingOnly ? View.GONE : View.VISIBLE);
        binding.scroll.setVisibility(loadingOnly ? View.GONE : View.VISIBLE);
    }

    private void revealDefaultPlaybackLoadingPage() {
        if (shouldUseLoadingOnlyBeforeDefaultPlayback()) setLoadingOnlyBeforeDefaultPlayback(false);
    }

    private boolean isInlinePlayerMode() {
        return modeController.isFusionMode() || detailPlayerActive;
    }

    private boolean isCurrentInlinePlayback(Episode episode) {
        return inlineStarted
                && currentInlineResult != null
                && selectedFlag != null
                && episode != null
                && episode.equals(inlinePlaybackEpisode)
                && TextUtils.equals(getKeyText(), inlinePlaybackKey)
                && TextUtils.equals(selectedFlag.getFlag(), inlinePlaybackFlag)
                && TextUtils.equals(selectedSeasonFlagKey(), inlinePlaybackFlagKey);
    }

    private boolean enterInlineFullscreenIfCurrentInlinePlayback(Episode episode) {
        if (!isCurrentInlinePlayback(episode)) return false;
        if (!inlineFullscreen) enterInlineFullscreen();
        return true;
    }

    private void maybeAutoPlayInline() {
        if (!modeController.shouldAutoPlay() || autoPlayed) return;
        autoPlayed = true;
        binding.playerPanel.post(this::onPlay);
    }

    private void playDetailFullscreen() {
        if (selectedFlag == null || selectedEpisode == null) return;
        boolean current = isCurrentInlinePlayback(selectedEpisode);
        detailPlayerActive = true;
        binding.playerError.setTextColor(0xFFFFFFFF);
        tintInlineControl(inlineControlsView());
        setPlayerCard(lightTheme ? ThemeColors.light() : ThemeColors.dark());
        ensureInlineDanmakuController();
        binding.playerPanel.setVisibility(View.VISIBLE);
        binding.playerPanelSpacer.setVisibility(View.VISIBLE); // spacer 作为焦点桥梁需要可见
        detailPlayerFullscreenPending = false;
        enterInlineFullscreen();
        if (!current) playInline();
    }

    private void revealDetailPlayerFullscreen() {
        detailPlayerFullscreenPending = false;
        if (!inlineFullscreen) enterInlineFullscreen();
    }

    private void playInline() {
        inlineHttpRefreshAttempted = false;
        playInline(C.TIME_UNSET, "", "");
    }

    /**
     * 覆盖层（相关作品开新详情页）返回后恢复本页内联会话。
     *
     * <p>上层详情页起播顶掉本页会话、上层退出又把它清空（{@code SUSPEND_AND_RESET}），回到本页
     * 只剩空引擎：内联播放区黑、点播放没有可用的会话。这里按当前选中集重新取流，起播由
     * {@code startPlayer} 的快照分支收口——不自动播、停在让出时那一集的原位置。
     */
    @Override
    protected void onOverlayRestoreRequired() {
        if (selectedFlag == null || selectedEpisode == null) return;
        if (TextUtils.isEmpty(selectedEpisode.getUrl())) return;
        playInline(overlayRestorePositionMs(), "", "");
    }

    @Override
    protected Vod getReaderVod() {
        // TV 内联播放路径把当前 Vod（含章节列表）交给阅读器路由
        return vod;
    }

    private void playInline(long resumePosition, String failedUrl, String failureMessage) {
        if (selectedFlag == null || selectedEpisode == null) return;
        inlinePlaybackPending = true;
        updateInlineLoading();
        int generation = ++inlinePlaybackGeneration;
        inlinePlaybackPendingGeneration = generation;
        String key = getKeyText();
        String flag = selectedFlag.getFlag();
        String episodeUrl = selectedEpisode.getUrl();
        inlineRequestUrl = episodeUrl;
        int playerKernel = inlineHistoryPlayerKernel();
        if (isOriginSession()) {
            // 原源模式：取流由原配置 worker 完成，结果经 relay 回环交给同一个内联播放器。
            // 会话已被释放（原源失败/页面回收）时没有回调可等：必须明确拒绝并清掉本次等待态，
            // 否则内联播放器永远转圈，既不取流也不给出可见失败。
            if (mOrigin == null || !mOrigin.requestPlay(selectedFlag, selectedEpisode)) {
                releaseInlinePlaybackPending(generation);
                updateInlineLoading();
                showInlineError("原源会话已结束，无法取流");
            }
            return;
        }
        updateInlineDisplayPanel();
        detailTasks.submit(() -> {
            try {
                Result result = SiteApi.playerContent(key, flag, episodeUrl, playerKernel);
                runOnAliveUi(() -> {
                    if (!isInlinePlaybackRequestCurrent(generation, key, flag, episodeUrl)) {
                        // 请求已被作废（换集/换源/详情重载/外部播放等）：不会再有结果来收圈，
                        // 由置位它的这个代际负责释放。
                        releaseInlinePlaybackPending(generation);
                        return;
                    }
                    inlinePlaybackPending = false;
                    String resolvedUrl = result.getUrl() == null ? "" : result.getUrl().v();
                    if (!TextUtils.isEmpty(failedUrl) && TextUtils.equals(failedUrl, resolvedUrl)) {
                        SpiderDebug.log("webhome-inline", "http refresh rejected unchanged url key=%s id=%s", key, episodeUrl);
                        showInlineError(failureMessage);
                        return;
                    }
                    startInlinePlayer(result, resumePosition);
                });
            } catch (Throwable e) {
                String message = e.getMessage();
                runOnAliveUi(() -> {
                    if (!isInlinePlaybackRequestCurrent(generation, key, flag, episodeUrl)) {
                        releaseInlinePlaybackPending(generation);
                        return;
                    }
                    inlinePlaybackPending = false;
                    String fallback = TextUtils.isEmpty(failureMessage) ? getString(R.string.error_play_url) : failureMessage;
                    showInlineError(TextUtils.isEmpty(message) ? fallback : message);
                });
            }
        });
    }

    private void stopInlinePlayerForReload() {
        // 播放器被清空（小说/图集接管、或切集重载）后没有可显示的画面，关掉系统自动画中画，
        // 否则切后台会弹一个空白的悬浮窗
        if (inlinePiP != null) inlinePiP.setAutoEnterEnabled(this, false);
        mAdFeedbackGeneration++;
        subtitlePlaybackSession.stop(this);
        inlineStartPosition = C.TIME_UNSET;
        inlineStartPositionApplied = false;
        // 播放器已清空：窗口态回安全默认，避免残留的 false 永久禁用后续同集进度更新。
        inlinePlaybackSettled = true;
        inlinePlayerMediaReady = true;
        pendingInlineResult = null;
        currentInlineResult = null;
        inlinePlaybackEpisode = null;
        inlinePlaybackKey = "";
        inlinePlaybackFlag = "";
        inlinePlaybackFlagKey = "";
        introSkipPlayback.reset();
        if (service() == null || player() == null || player().isEmpty()) {
            updateInlineButtons(false);
            return;
        }
        player().stop();
        player().clear();
        updateInlineButtons(false);
    }

    /**
     * 小说/图集线路接管小窗：把「加载中」换成作品封面。
     *
     * <p>拦截命中后播放器已被 {@link #stopInlinePlayerForReload()} 清空，但视图态没有任何人切换，
     * 小窗就停在转圈（连网速层一起）。这里做三件事：关掉加载层、把小窗切到封面、把本次 Result
     * 与选集上下文留住，供点开小窗时再进阅读器。
     */
    private void showInlineCover(Result result) {
        inlineCoverMode = true;
        inlineCoverResult = result;
        inlineCoverEpisode = selectedEpisode;
        inlineCoverFlagKey = selectedFlag == null ? "" : selectedSeasonFlagKey();
        if (binding == null) return;
        detailPlayerActive = true;
        binding.playerLoading.removeCallbacks(inlineLoadingSpeedRefresh);
        binding.playerLoading.setVisibility(View.GONE);
        binding.playerLoadingTraffic.setText("");
        binding.playerError.setVisibility(View.GONE);
        hideInlineControls();
        binding.playerPanel.setVisibility(View.VISIBLE);
        binding.playerPanelSpacer.setVisibility(View.VISIBLE);
        // 焦点还留在小窗卡片上（遥控器进门的位置不变），封面自己不抢焦点，
        // 否则电视端按确认键时事件会落到封面这一层。
        binding.inlineCover.setFocusable(false);
        binding.inlineCover.setClickable(false);
        binding.inlineCover.setVisibility(View.VISIBLE);
        binding.inlineCover.bindCover(vod == null ? "" : vod.getPic(), null, vod == null ? "" : vod.getName());
        updateInlineLoading();
    }

    /** 收掉封面模式（起播、退出播放、或路由不再接手时都要走这里，否则封面会盖住播放器）。 */
    private void hideInlineCover() {
        if (!inlineCoverMode) return;
        inlineCoverMode = false;
        inlineCoverResult = null;
        inlineCoverEpisode = null;
        inlineCoverFlagKey = "";
        if (binding == null) return;
        binding.inlineCover.setVisibility(View.GONE);
    }

    /**
     * 封面模式下点小窗 / 按确认键：回到阅读器。
     *
     * <p>选集没变就直接用留住的那个 Result 重新拉起阅读器（不过解析，不再重取详情）；
     * 选集变了说明用户点了别的集，交给正常起播那条路走。
     */
    private boolean openReaderFromCover() {
        if (!inlineCoverMode) return false;
        String flagKey = selectedFlag == null ? "" : selectedSeasonFlagKey();
        boolean sameSelection = inlineCoverResult != null
                && TextUtils.equals(inlineCoverFlagKey, flagKey)
                && (selectedEpisode == null || selectedEpisode.equals(inlineCoverEpisode));
        if (!sameSelection) {
            hideInlineCover();
            if (isInlinePlayerMode()) playInline();
            return true;
        }
        boolean opened = NovelRouter.openReaderAgain(this, inlineCoverResult,
                getKeyText(),
                selectedFlag == null ? "" : selectedFlag.getFlag(),
                vod == null ? "" : vod.getId(),
                vod == null ? "" : vod.getName(),
                vod == null ? "" : vod.getPic(),
                selectedEpisode,
                selectedFlag == null ? null : selectedFlag.getEpisodes());
        if (!opened) {
            // 路由没接手（规则缓存已失效等）：把播放器交回去，按正常起播继续，不让小窗停在封面。
            hideInlineCover();
            if (isInlinePlayerMode()) playInline();
        }
        return true;
    }

    private void startInlinePlayer(Result result) {
        startInlinePlayer(result, C.TIME_UNSET);
    }

    private void startInlinePlayer(Result result, long resumePosition) {
        inlinePlaybackPending = false;
        // 切集窗口在此关闭：本次解析结果就属于当前选中集，此后实时进度重新允许写回 history。
        // 放在 NovelRouter 拦截之前——阅读器接管后播放器会被清空，进度写入自然早退；
        // 若放在拦截之后，窗口态会泄漏到阅读器返回后的同集播放，永远禁用进度更新。
        inlinePlaybackSettled = true;
        // 决定性拦截：play_url 协议为 novel:// / pics:// / manga:// → 直启阅读器，不再喂给内联 player
        // （选集 / quality 切换 / 重连 / resume 全走此汇聚点。）
        if (NovelRouter.guardInlinePlay(this, result,
                getKeyText(),
                selectedFlag == null ? "" : selectedFlag.getFlag(),
                vod == null ? "" : vod.getId(),
                vod == null ? "" : vod.getName(),
                vod == null ? "" : vod.getPic(),
                selectedEpisode,
                selectedFlag == null ? null : selectedFlag.getEpisodes())) {
            stopInlinePlayerForReload();
            showInlineCover(result);
            return;
        }
        hideInlineCover();
        currentInlineResult = result;
        useParse = result.shouldUseParse();
        if (result.hasPosition() && history != null) history.setPosition(result.getPosition());
        if (result.hasDesc() && !hasTmdbOverview()) {
            vod.setContent(result.getDesc());
            bindOverview();
        }
        if (service() == null || controller() == null) {
            pendingInlineResult = result;
            return;
        }
        inlineStarted = true;
        if (inlinePiP != null) inlinePiP.setAutoEnterEnabled(this, canEnterInlinePiP());
        inlinePlayHealthKey = getKeyText();
        SiteHealthStore.recordPlayAttempt(inlinePlayHealthKey);
        inlinePlayHealthRecorded = false;
        inlineFirstReady = false;  // 重置标志,允许新播放首次 READY 时显示控制栏
        inlineButtonsReordered = false;  // 重置标志,允许新播放重新排序按钮
        inlinePlaybackEpisode = selectedEpisode;
        inlinePlaybackKey = getKeyText();
        inlinePlaybackFlag = selectedFlag == null ? "" : selectedFlag.getFlag();
        inlinePlaybackFlagKey = selectedFlag == null ? "" : selectedSeasonFlagKey();
        pendingInlineResult = null;
        hideInlineControls();
        resetInlineShortDramaMode();
        updateInlineButtons(false);
        // 媒体就绪态在此失效：stop 之后、新集 READY 之前，getPosition() 仍返回旧集的残留
        // 位置（Exo stop 不归零，直到新 media prepare 完成）。这段加载期里每秒 tick 若把
        // 播放器读数写回 history，旧集的末尾位置就会记到新集名下——新集 READY 后
        // applyInlineStartPosition 会顺着它 seekTo 到上一集看过的位置，表现为「下一集从
        // 上一集的进度开始」。短剧快切尤其必现（解析快，tick 大概率落在加载窗口内）。
        inlinePlayerMediaReady = false;
        player().stop();
        player().clear();
        if (resumePosition == C.TIME_UNSET) resetInlineHistoryIfNearEnding();
        inlineStartPosition = resumePosition == C.TIME_UNSET ? getInlineResumePosition() : Math.max(0, resumePosition);
        inlineStartPositionApplied = false;
        player().preparePlayer(inlineHistoryPlayerKernel());
        // 内核不一致时 preparePlayer() 会在 PlaySpec 建立之前就重建引擎，那一刻 getKey() 还是
        // null、归属判定必为假，PlaybackActivity.onPlayerRebuild() 会整段跳过——其中就包含
        // setProgressPlayer()。进度视图于是继续读已被 release 的旧引擎，读到时长 0、位置 0，
        // 进度条恒为 00:00。这里在重建刚发生后显式跟上新引擎，对齐 leanback VideoActivity 的同一处理。
        getSeekView().setProgressPlayer(player().getPlayer());
        setInlineSpeed(getInlinePlaybackSpeed());
        updateInlineButtons(false);
        Site site = getCurrentSite();
        ensureInlineDanmakuController();
        if (SubtitleRestoreCoordinator.restore(history, player(), result)) persistHistorySubtitleSource();
        // 播放键必须与原源租约的 playbackKey 一致：PlaybackService 的巡检用它与 player.getKey() 比对，
        // 不一致会在 5s 内把刚起的原源租约释放掉，relay 端口随之注销，回环 URL 变成"外部地址"而连接失败。
        startPlayer(getPlaybackKey(), result, useParse, site == null ? 0 : site.getTimeout(), buildMetadata());
        updateNavigationKey();
        subtitlePlaybackSession.onPlaybackStarted(this, result);
        modeController.onPlaybackStarted();
        searchInlineDanmaku(result);
        binding.playerPanel.requestFocus();
    }

    private void searchInlineDanmaku(Result result) {
        if (!DanmakuApi.canSearch() || history == null || selectedEpisode == null) return;
        DanmakuApi.search(MediaTitleRequest.builder()
                .siteKey(getKeyText())
                .vodId(getIdText())
                .rawTitle(playbackHistoryName())
                .rawRemarks(history.getVodRemarks())
                .episodeName(historyEpisodeTitle(selectedEpisode))
                .tmdbId(danmakuTmdbId())
                .tmdbSeasonNumber(danmakuTmdbSeasonNumber())
                .source(MediaTitleLearningExample.SOURCE_DANMAKU_AUTO)
                .allowAi(true)
                .build(), danmaku -> applyInlineDanmaku(result, danmaku));
    }

    private void applyInlineDanmaku(Result result, Danmaku danmaku) {
        if (isFinishing() || isDestroyed() || service() == null || player() == null || !inlineStarted || result != currentInlineResult || !isOwner()) return;
        if (DanmakuSetting.isSpiderFirst() && !result.getDanmaku().isEmpty()) player().addDanmaku(danmaku);
        else player().setDanmaku(danmaku);
        refreshInlineDanmakuButtons();
    }

    private int danmakuTmdbId() {
        TmdbItem item = matchedTmdbItem;
        return item == null ? 0 : item.getTmdbId();
    }

    private int danmakuTmdbSeasonNumber() {
        TmdbItem item = matchedTmdbItem;
        if (item == null || !item.isTv()) return 0;
        TmdbEpisode tmdbEpisode = selectedEpisode == null ? null : selectedEpisode.getTmdbEpisode();
        return tmdbEpisode == null ? 0 : tmdbEpisode.getSeasonNumber();
    }

    private void refreshInlineDanmakuButtons() {
        if (!isInlinePlayerMode() || service() == null || player() == null || player().isEmpty()) return;
        updateInlineButtons(player().isPlaying());
    }

    private void showInlineError(String text) {
        binding.playerError.setText(text);
        binding.playerError.setVisibility(View.VISIBLE);
        updateInlineDisplayPanel();
    }

    private void toggleInlinePlayback() {
        if (!isInlinePlayerMode()) return;
        if (inlinePlaybackReconnectPending) return;
        if (isSamePendingInlinePlayback(selectedEpisode)) return;
        if (controller() == null || service() == null || player().isEmpty()) {
            onPlay();
            return;
        }
        if (player().isPlaying()) controller().pause();
        else controller().play();
        if (Util.isLeanback() && inlineFullscreen) hideInlineControls();
        else setInlineHideCallback();
    }

    private void toggleInlineControls() {
        if (!isInlinePlayerMode()) return;
        if (inlineControlsView().getVisibility() == View.VISIBLE) hideInlineControls();
        else showInlineControls(true, false);
    }

    private void showInlineControls(boolean show) {
        showInlineControls(show, true);
    }

    private void showInlineControls(boolean show, boolean focus) {
        if (!isInlinePlayerMode()) return;
        if (!show) {
            hideInlineControls();
            return;
        }
        updateInlineButtons(service() != null && player() != null && !player().isEmpty() && player().isPlaying());
        inlineControlsView().setVisibility(View.VISIBLE);
        if (inlineOsd != null) {
            inlineOsd.setSuppressed(Util.isMobile());
            inlineOsd.setControlsVisible(true);
        }
        focusInlineDefaultControl();
        touchInlineControls();
        updateInlineDisplayPanel();
    }

    private void hideInlineControls() {
        if (binding == null) return;
        boolean hadControlFocus = hasFocusedChild(inlineControlsView());
        inlineControlsView().setVisibility(View.GONE);
        if (inlineOsd != null) {
            inlineOsd.setControlsVisible(false);
            inlineOsd.setSuppressed(false);
        }
        hideMobileFusionPlayerActionDock();
        App.removeCallbacks(inlineHideControls);
        if (hadControlFocus) binding.playerPanel.requestFocus();
        updateInlineDisplayPanel();
    }

    private void prepareInlinePlayerTransition() {
        if (binding == null) return;
        inlinePauseInfo = false;
        App.removeCallbacks(inlineHideControls);
        inlineControlsView().setVisibility(View.GONE);
        hideMobileFusionPlayerActionDock();
        hideInlineGestureViews();
        hideInlineDisplayPanel();
        View focus = getCurrentFocus();
        if (focus != null && isDescendant(binding.playerPanel, focus)) focus.clearFocus();
        binding.playerPanel.requestFocus();
    }

    private void hideInlineDisplayPanel() {
        // 已废弃：统一使用 PlayerOsdController（OSD）系统
    }

    private boolean suppressInlineDisplayForLeanbackFusionExit() {
        if (!Util.isLeanback() || !modeController.isFusionMode()) return false;
        inlineDisplaySuppressUntil = Math.max(inlineDisplaySuppressUntil, SystemClock.uptimeMillis() + LEANBACK_FUSION_EXIT_DISPLAY_SUPPRESS_MS);
        hideInlineDisplayPanel();
        return true;
    }

    private boolean isInlineDisplaySuppressed() {
        return SystemClock.uptimeMillis() < inlineDisplaySuppressUntil;
    }

    private long inlineControlsHideDelayMs() {
        return Util.isMobile() ? Constant.INTERVAL_HIDE : INLINE_CONTROLS_HIDE_DELAY_MS;
    }

    private void hideInlineControlsIfIdle() {
        long idle = SystemClock.uptimeMillis() - lastInlineControlInteraction;
        long delay = inlineControlsHideDelayMs();
        if (idle < delay) {
            App.post(inlineHideControls, delay - idle);
            return;
        }
        hideInlineControls();
    }

    private void setInlineHideCallback() {
        touchInlineControls();
    }

    private void touchInlineControls() {
        lastInlineControlInteraction = SystemClock.uptimeMillis();
        App.removeCallbacks(inlineHideControls);
        App.post(inlineHideControls, inlineControlsHideDelayMs());
    }

    private void focusInlineDefaultControl() {
        inlineControlsView().post(() -> {
            if (isInlineControlsVisible()) PlayerControlFocusHelper.ensureFocus(inlineControlsView(), getInlineControlFocus());
        });
    }

    /**
     * 遥控端唤出控制栏时，只有「用户真实选中过的普通控件」才算有效记忆焦点。
     * 片头/片尾是区间快捷入口，一旦被记成「上次焦点」，每次唤出控制栏都会被还原
     * 到片头/片尾，覆盖用户真正选中的那个按钮。与影视原生模式 hasRememberedFocus()
     * 保持同一判定。
     */
    private boolean hasRememberedInlineControlFocus() {
        return inlineControlFocus != null
                && isVisibleInHierarchy(inlineControlFocus)
                && inlineControlFocus.isEnabled()
                && inlineControlFocus != binding.playerOpening
                && inlineControlFocus != binding.playerEnding;
    }

    private View getInlineControlFocus() {
        if (Util.isMobile()) {
            // 手机端以触控导航为主，保持原有「记住上次控件」语义，不套用遥控端的片头/片尾排除。
            if (inlineControlFocus != null && isVisibleInHierarchy(inlineControlFocus) && inlineControlFocus.isEnabled()) return inlineControlFocus;
            return detailControlView(R.id.play, View.class);
        }
        // TV模式：按顺序查找第一个可见且启用的按钮
        if (hasRememberedInlineControlFocus()) return inlineControlFocus;
        View[] candidates = {
            binding.playerNext, binding.playerPrev, binding.playerEpisodes,
            binding.playerRefresh, binding.playerChangeSource, binding.playerFullscreenAction
        };
        for (View candidate : candidates) {
            if (candidate != null && isVisibleInHierarchy(candidate) && candidate.isEnabled()) {
                return candidate;
            }
        }
        return binding.playerNext;
    }

    private void rememberInlineControlFocus() {
        View focus = getCurrentFocus();
        if (focus != null && isDescendant((ViewGroup) inlineControlsView(), focus)) inlineControlFocus = focus;
    }

    private boolean isVisibleInHierarchy(View view) {
        for (View current = view; current != null; current = current.getParent() instanceof View parent ? parent : null) {
            if (current.getVisibility() != View.VISIBLE) return false;
        }
        return true;
    }

    private boolean isDescendant(ViewGroup parent, View child) {
        if (parent == null || child == null) return false;
        if (parent == child) return true;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View view = parent.getChildAt(i);
            if (view == child) return true;
            if (view instanceof ViewGroup group && isDescendant(group, child)) return true;
        }
        return false;
    }

    private boolean isInlineControlsVisible() {
        return binding != null && inlineControlsView().getVisibility() == View.VISIBLE;
    }

    private void updateInlineButtons(boolean playing) {
        if (!isInlinePlayerMode() || inlineControlController == null) {
            setInlineDecodeText(getString(R.string.play_decode_idle));
            updateInlineCustomButtonVisibility();
            return;
        }
        boolean hasPlayer = service() != null && !player().isEmpty();
        updateInlineCustomButtonVisibility();
        setInlineSpeedText(service() == null || player().isEmpty() ? getString(R.string.play_speed) : player().getSpeedText());
        setInlineDecodeText(inlineDecodeText(hasPlayer));
        binding.playerExternal.setText(service() == null ? getString(R.string.play_exo) : player().getPlayerText());
        binding.playerScale.setText(scaleLabel());
        binding.playerQuality.setText(qualityLabel());
        binding.playerParse.setText(parseLabel());
        binding.playerOpening.setText(inlineOpeningLabel());
        binding.playerEnding.setText(inlineEndingLabel());
        int episodeCount = selectedFlag == null || selectedFlag.getEpisodes() == null ? 0 : selectedFlag.getEpisodes().size();
        boolean hasTitle = hasPlayer && player().haveTitle();
        boolean inlineAdFeedback = hasPlayer && isInlineAdFeedbackEnabled();
        // 上集/下集按钮始终可用，点击时如果没有相邻集数会显示提示（与影视原生模式保持一致）
        setButtonEnabled(binding.playerPrev, hasPlayer && episodeCount > 0);
        setButtonEnabled(binding.playerNext, hasPlayer && episodeCount > 0);
        boolean inlineQuality = canChangeInlineQuality();
        setButtonEnabled(binding.playerQuality, inlineQuality);
        setButtonEnabled(binding.playerParse, useParse && !VodConfig.get().getParses().isEmpty());
        setButtonEnabled(binding.playerSpeed, hasPlayer);
        setButtonEnabled(binding.playerScale, hasPlayer);
        setButtonEnabled(binding.playerRefresh, hasPlayer);
        setButtonEnabled(binding.playerChangeSource, vod != null);
        setButtonEnabled(binding.playerSearch, vod != null);
        setButtonEnabled(binding.playerRepeat, hasPlayer);
        setButtonEnabled(binding.playerDisplay, hasPlayer);
        setButtonEnabled(binding.playerDecode, hasPlayer);
        setButtonEnabled(binding.playerPlayParams, hasPlayer);
        setButtonEnabled(binding.playerLut, hasPlayer);
        setButtonEnabled(binding.playerTextTrack, hasPlayer);
        setButtonEnabled(binding.playerAudioTrack, hasPlayer);
        setButtonEnabled(binding.playerVideoTrack, hasPlayer);
        setButtonEnabled(binding.playerOpening, hasPlayer);
        setButtonEnabled(binding.playerEnding, hasPlayer);
        setButtonEnabled(binding.playerDanmaku, hasPlayer && inlineControlController.hasDanmakuControl());
        setButtonEnabled(binding.playerAdFeedback, inlineAdFeedback);
        setButtonEnabled(binding.playerDanmakuToggle, hasPlayer && inlineControlController.hasDanmakuControl());
        setButtonEnabled(binding.playerExternal, hasPlayer);
        setButtonEnabled(binding.playerChapter, hasTitle);
        setButtonEnabled(binding.playerEpisodes, episodeCount > 0);
        setButtonEnabled(binding.playerCast, hasPlayer && hasInlineCast() && PlayerButtonSetting.isVisible(PlayerButtonSetting.CAST));
        setButtonEnabled(binding.playerInfo, false); // 始终禁用信息按钮
        setButtonEnabled(binding.playerFullscreenAction, true);
        binding.playerCast.setVisibility(hasInlineCast() && PlayerButtonSetting.isVisible(PlayerButtonSetting.CAST) ? View.VISIBLE : View.GONE);
        binding.playerInfo.setVisibility(View.GONE); // 始终隐藏信息按钮
        binding.playerActionRow.setVisibility(View.VISIBLE);
        binding.playerDanmakuToggle.setVisibility(View.GONE);
        PlayerButtonSetting.apply(binding.playerEpisodes, PlayerButtonSetting.EPISODES, episodeCount >= 2);
        PlayerButtonSetting.apply(binding.playerQuality, PlayerButtonSetting.QUALITY, inlineQuality);
        PlayerButtonSetting.apply(binding.playerVideoTrack, PlayerButtonSetting.VIDEO, hasPlayer && player().haveTrack(C.TRACK_TYPE_VIDEO));
        PlayerButtonSetting.apply(binding.playerParse, PlayerButtonSetting.PARSE, useParse && !VodConfig.get().getParses().isEmpty());
        PlayerButtonSetting.apply(binding.playerDanmaku, PlayerButtonSetting.DANMAKU, hasPlayer && inlineControlController.hasDanmakuControl());
        PlayerButtonSetting.apply(binding.playerAdFeedback, PlayerButtonSetting.AD_FEEDBACK, inlineAdFeedback);
        binding.playerChapter.setVisibility(View.GONE); // 始终隐藏信息按钮
        binding.playerRepeat.setSelected(hasPlayer && player().isRepeatOne());
        binding.playerPlayParams.setSelected(hasPlayer && inlineOsd != null && inlineOsd.isDiagnosticsVisible());
        binding.playerMultiThreadProxy.setSelected(MultiThreadProxySetting.get().enabled());
        setInlineFullscreenIcon();
        updateMobileInlineButtons(playing, hasPlayer, episodeCount, hasTitle);
        applyInlinePlayerButtonSettings();
        setupInlineCustomButtonFocus();
        updateInlineDisplayPanel();
        // 更新按钮颜色
        updateInlineButtonColors();
    }

    private void updateInlineButtonColors() {
        // 确保所有按钮的文字颜色正确
        int white = 0xFFFFFFFF;
        int yellow = 0xFFFFD700;

        // 播放参数按钮：选中时黄色，否则白色
        boolean playParamsSelected = binding.playerPlayParams.isSelected();
        binding.playerPlayParams.setTextColor(playParamsSelected ? yellow : white);
        binding.playerMultiThreadProxy.setTextColor(binding.playerMultiThreadProxy.isSelected() ? yellow : white);

        // 弹幕按钮：根据弹幕启用状态设置颜色
        boolean danmakuShow = DanmakuSetting.isShow();
        binding.playerDanmaku.setTextColor(danmakuShow ? yellow : white);

        // 其他所有按钮：白色
        binding.playerNext.setTextColor(white);
        binding.playerPrev.setTextColor(white);
        binding.playerEpisodes.setTextColor(white);
        binding.playerRefresh.setTextColor(white);
        binding.playerChangeSource.setTextColor(white);
        binding.playerSearch.setTextColor(white);
        binding.playerFullscreenAction.setTextColor(white);
        binding.playerExternal.setTextColor(white);
        binding.playerDecode.setTextColor(white);
        binding.playerCodecCapability.setTextColor(white);
        binding.playerSpeed.setTextColor(white);
        binding.playerScale.setTextColor(white);
        binding.playerLut.setTextColor(white);
        binding.playerRepeat.setTextColor(white);
        binding.playerDisplay.setTextColor(white);
        binding.playerQuality.setTextColor(white);
        binding.playerParse.setTextColor(white);
        binding.playerTextTrack.setTextColor(white);
        binding.playerAudioTrack.setTextColor(white);
        binding.playerVideoTrack.setTextColor(white);
        binding.playerOpening.setTextColor(white);
        binding.playerEnding.setTextColor(white);
        binding.playerAdFeedback.setTextColor(white);
        // playerDanmakuToggle 是 ImageView，不设置 textColor
    }

    private void applyInlinePlayerButtonSettings() {
        // 排序(removeView/addView)只在首次执行,避免播放中反复重排打乱焦点导航导致左右跳按钮;
        // 隐藏偏好(applyVisibility)每次都应用,防止后续 updateMobileInlineButtons 按播放状态把用户隐藏的按钮重新显示。
        // 与原生增强模式 applyActionButtonSettings(只排一次) / applyActionButtonVisibility(每帧) 的分离逻辑一致。
        Map<String, View> inlineButtons = inlinePlayerButtonMap();
        Map<String, View> mobileButtons = Util.isMobile() && detailActionRoot != null ? mobileInlinePlayerButtonMap() : null;
        if (inlineButtonsReordered) {
            PlayerButtonSetting.applyVisibility(inlineButtons);
            if (mobileButtons != null) PlayerButtonSetting.applyVisibility(mobileButtons);
            return;
        }
        PlayerButtonSetting.applyOrder((ViewGroup) binding.playerActionRow.getChildAt(0), inlineButtons);
        if (mobileButtons != null) PlayerButtonSetting.applyOrder(detailActionRoot.findViewById(R.id.container), mobileButtons);
        inlineButtonsReordered = true;
    }

    private Map<String, View> inlinePlayerButtonMap() {
        Map<String, View> buttons = new LinkedHashMap<>();
        buttons.put(PlayerButtonSetting.NEXT, binding.playerNext);
        buttons.put(PlayerButtonSetting.PREV, binding.playerPrev);
        buttons.put(PlayerButtonSetting.EPISODES, binding.playerEpisodes);
        buttons.put(PlayerButtonSetting.RESET, binding.playerRefresh);
        buttons.put(PlayerButtonSetting.CHANGE, binding.playerChangeSource);
        buttons.put(PlayerButtonSetting.SEARCH, binding.playerSearch);
        buttons.put(PlayerButtonSetting.FULLSCREEN, binding.playerFullscreenAction);
        buttons.put(PlayerButtonSetting.PLAYER, binding.playerExternal);
        buttons.put(PlayerButtonSetting.DECODE, binding.playerDecode);
        buttons.put(PlayerButtonSetting.PLAY_PARAMS, binding.playerPlayParams);
        buttons.put(PlayerButtonSetting.MULTI_THREAD_PROXY, binding.playerMultiThreadProxy);
        buttons.put(PlayerButtonSetting.CODEC_CAPABILITY, binding.playerCodecCapability);
        buttons.put(PlayerButtonSetting.SPEED, binding.playerSpeed);
        buttons.put(PlayerButtonSetting.SCALE, binding.playerScale);
        buttons.put(PlayerButtonSetting.QUALITY, binding.playerQuality);
        buttons.put(PlayerButtonSetting.LUT, binding.playerLut);
        buttons.put(PlayerButtonSetting.PARSE, binding.playerParse);
        buttons.put(PlayerButtonSetting.TEXT, binding.playerTextTrack);
        buttons.put(PlayerButtonSetting.AUDIO, binding.playerAudioTrack);
        buttons.put(PlayerButtonSetting.VIDEO, binding.playerVideoTrack);
        buttons.put(PlayerButtonSetting.OPENING, binding.playerOpening);
        buttons.put(PlayerButtonSetting.ENDING, binding.playerEnding);
        buttons.put(PlayerButtonSetting.DANMAKU, binding.playerDanmaku);
        buttons.put(PlayerButtonSetting.AD_FEEDBACK, binding.playerAdFeedback);
        buttons.put(PlayerButtonSetting.TITLE, binding.playerChapter);
        buttons.put(PlayerButtonSetting.DISPLAY, binding.playerDisplay);
        buttons.put(PlayerButtonSetting.REPEAT, binding.playerRepeat);
        return buttons;
    }

    private Map<String, View> mobileInlinePlayerButtonMap() {
        Map<String, View> buttons = new LinkedHashMap<>();
        buttons.put(PlayerButtonSetting.CHANGE, detailActionView(R.id.change2, View.class));
        buttons.put(PlayerButtonSetting.SEARCH, detailActionView(R.id.search, View.class));
        buttons.put(PlayerButtonSetting.FULLSCREEN, detailActionView(R.id.actionFullscreen, View.class));
        buttons.put(PlayerButtonSetting.PLAYER, detailActionView(R.id.player, View.class));
        buttons.put(PlayerButtonSetting.DECODE, detailActionView(R.id.decode, View.class));
        buttons.put(PlayerButtonSetting.PLAY_PARAMS, detailActionView(R.id.playParams, View.class));
        buttons.put(PlayerButtonSetting.MULTI_THREAD_PROXY, detailActionView(R.id.multiThreadProxy, View.class));
        buttons.put(PlayerButtonSetting.CODEC_CAPABILITY, detailActionView(R.id.codecCapability, View.class));
        buttons.put(PlayerButtonSetting.LUT, detailActionView(R.id.lut, View.class));
        buttons.put(PlayerButtonSetting.SPEED, detailActionView(R.id.speed, View.class));
        buttons.put(PlayerButtonSetting.SCALE, detailActionView(R.id.scale, View.class));
        buttons.put(PlayerButtonSetting.QUALITY, detailActionView(R.id.actionQuality, View.class));
        buttons.put(PlayerButtonSetting.RESET, detailActionView(R.id.reset, View.class));
        buttons.put(PlayerButtonSetting.REPEAT, detailActionView(R.id.repeat, View.class));
        buttons.put(PlayerButtonSetting.TEXT, detailActionView(R.id.text, View.class));
        buttons.put(PlayerButtonSetting.AUDIO, detailActionView(R.id.audio, View.class));
        buttons.put(PlayerButtonSetting.VIDEO, detailActionView(R.id.video, View.class));
        buttons.put(PlayerButtonSetting.OPENING, detailActionView(R.id.opening, View.class));
        buttons.put(PlayerButtonSetting.ENDING, detailActionView(R.id.ending, View.class));
        buttons.put(PlayerButtonSetting.DANMAKU, detailActionView(R.id.danmaku, View.class));
        buttons.put(PlayerButtonSetting.AD_FEEDBACK, detailActionView(R.id.adFeedback, View.class));
        buttons.put(PlayerButtonSetting.TITLE, detailActionView(R.id.chapter, View.class));
        buttons.put(PlayerButtonSetting.EPISODES, detailActionView(R.id.episodes, View.class));
        return buttons;
    }

    private void updateMobileInlineButtons(boolean playing, boolean hasPlayer, int episodeCount, boolean hasTitle) {
        if (!Util.isMobile()) return;
        updateMobileInlineSideControlMargins();
        boolean locked = isLock();
        TextView title = detailControlView(R.id.title, TextView.class);
        TextView size = detailControlView(R.id.size, TextView.class);
        View action = detailActionRoot;
        CharSequence titleText = inlineTitleText();
        title.setText(titleText);
        title.setVisibility(!locked && hasPlayer && !TextUtils.isEmpty(titleText) ? View.VISIBLE : View.INVISIBLE);
        // 控制栏显示时显示分辨率
        String sizeText = hasPlayer && player() != null ? player().getSizeText() : "";
        size.setText(sizeText);
        size.setVisibility(!locked && hasPlayer && !TextUtils.isEmpty(sizeText) ? View.VISIBLE : View.GONE);
        updateMobileInlineControlStatus(hasPlayer);
        detailControlView(R.id.play, ImageView.class).setImageResource(playing ? androidx.media3.ui.R.drawable.exo_icon_pause : androidx.media3.ui.R.drawable.exo_icon_play);
        detailControlView(R.id.lock, ImageView.class).setImageResource(locked ? R.drawable.ic_control_lock_on : R.drawable.ic_control_lock_off);
        detailActionView(R.id.speed, TextView.class).setText(binding.playerSpeed.getText());
        detailActionView(R.id.player, TextView.class).setText(binding.playerExternal.getText());
        detailActionView(R.id.decode, TextView.class).setText(binding.playerDecode.getText());
        detailActionView(R.id.scale, TextView.class).setText(binding.playerScale.getText());
        detailActionView(R.id.actionQuality, TextView.class).setText(binding.playerQuality.getText());
        detailActionView(R.id.opening, TextView.class).setText(binding.playerOpening.getText());
        detailActionView(R.id.ending, TextView.class).setText(binding.playerEnding.getText());
        // 上集/下集按钮始终可用，点击时如果没有相邻集数会显示提示（与影视原生模式保持一致）
        setButtonEnabled(detailControlView(R.id.prev, View.class), hasPlayer && episodeCount > 0);
        setButtonEnabled(detailControlView(R.id.next, View.class), hasPlayer && episodeCount > 0);
        setButtonEnabled(detailControlView(R.id.fullscreen, View.class), true);
        setButtonEnabled(detailControlView(R.id.danmaku, View.class), hasPlayer && inlineControlController.hasDanmakuControl());
        setButtonEnabled(detailControlView(R.id.lock, View.class), hasPlayer);
        setButtonEnabled(detailControlView(R.id.rotate, View.class), hasPlayer);
        setButtonEnabled(detailControlView(R.id.pip, View.class), canShowInlinePiP(hasPlayer, locked));
        setButtonEnabled(detailActionView(R.id.player, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.decode, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.speed, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.scale, View.class), hasPlayer);
        boolean inlineQuality = canChangeInlineQuality();
        boolean inlineAdFeedback = hasPlayer && isInlineAdFeedbackEnabled();
        setButtonEnabled(detailActionView(R.id.actionQuality, View.class), inlineQuality);
        setButtonEnabled(detailActionView(R.id.adFeedback, View.class), inlineAdFeedback);
        setButtonEnabled(detailActionView(R.id.reset, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.repeat, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.text, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.audio, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.video, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.opening, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.ending, View.class), hasPlayer);
        setButtonEnabled(detailActionView(R.id.danmaku, View.class), hasPlayer && inlineControlController.hasDanmakuControl());
        setButtonEnabled(detailActionView(R.id.chapter, View.class), hasTitle);
        setButtonEnabled(detailActionView(R.id.episodes, View.class), selectedFlag != null && selectedFlag.getEpisodes() != null && !selectedFlag.getEpisodes().isEmpty());
        detailControlView(R.id.top, View.class).setVisibility(locked ? View.GONE : View.VISIBLE);
        detailControlView(R.id.center, View.class).setVisibility(locked ? View.GONE : View.VISIBLE);
        detailControlView(R.id.bottom, View.class).setVisibility(locked ? View.GONE : View.VISIBLE);
        detailControlView(R.id.back, View.class).setVisibility(locked ? View.GONE : View.VISIBLE);
        // 进度条旁的全屏按钮只根据锁定状态显示，不受 PlayerButtonSetting 影响。
        detailControlView(R.id.fullscreen, View.class).setVisibility(locked ? View.GONE : View.VISIBLE);
        detailControlView(R.id.lock, View.class).setVisibility(inlineFullscreen ? View.VISIBLE : View.GONE);
        detailControlView(R.id.rotate, View.class).setVisibility(inlineFullscreen && !locked && !inlineShortDramaMode ? View.VISIBLE : View.GONE);
        detailControlView(R.id.pip, View.class).setVisibility(canShowInlinePiP(hasPlayer, locked) ? View.VISIBLE : View.GONE);
        // 中间悬浮的上集/下集按钮只根据集数显示（需至少 2 集），不受 PlayerButtonSetting 影响。
        detailControlView(R.id.prev, View.class).setVisibility(!locked && hasPlayer && episodeCount >= 2 ? View.VISIBLE : View.GONE);
        detailControlView(R.id.next, View.class).setVisibility(!locked && hasPlayer && episodeCount >= 2 ? View.VISIBLE : View.GONE);
        // 顶部投屏按钮只根据功能可用性显示，不受 PlayerButtonSetting 影响。
        detailControlView(R.id.cast, View.class).setVisibility(!locked && hasInlineCast() ? View.VISIBLE : View.GONE);
        // 信息按钮常显（仅在锁定时隐藏）：当前阶段的链接信息随时可查。
        detailControlView(R.id.info, View.class).setVisibility(!locked ? View.VISIBLE : View.GONE);
        detailControlView(R.id.setting, View.class).setVisibility(!locked && hasPlayer ? View.VISIBLE : View.GONE);
        // 顶部弹幕按钮只根据功能可用性显示，不受 PlayerButtonSetting 影响。
        detailControlView(R.id.danmaku, View.class).setVisibility(!locked && hasPlayer && inlineControlController.hasDanmakuControl() ? View.VISIBLE : View.GONE);
        detailControlView(R.id.parse, RecyclerView.class).setVisibility(!locked && inlineFullscreen && useParse && !VodConfig.get().getParses().isEmpty() && PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE) ? View.VISIBLE : View.GONE);
        if (inlineParseAdapter != null) inlineParseAdapter.notifyDataSetChanged();
        detailActionView(R.id.player, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.decode, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.speed, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.scale, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.reset, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.repeat, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.episodes, View.class).setVisibility(selectedFlag != null && selectedFlag.getEpisodes() != null && !selectedFlag.getEpisodes().isEmpty() ? View.VISIBLE : View.GONE);
        detailActionView(R.id.text, View.class).setVisibility(hasPlayer && (player().haveTrack(C.TRACK_TYPE_TEXT) || player().isVod()) ? View.VISIBLE : View.GONE);
        detailActionView(R.id.audio, View.class).setVisibility(hasPlayer && player().haveTrack(C.TRACK_TYPE_AUDIO) ? View.VISIBLE : View.GONE);
        detailActionView(R.id.video, View.class).setVisibility(hasPlayer && player().haveTrack(C.TRACK_TYPE_VIDEO) ? View.VISIBLE : View.GONE);
        detailActionView(R.id.opening, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.ending, View.class).setVisibility(hasPlayer ? View.VISIBLE : View.GONE);
        detailActionView(R.id.danmaku, View.class).setVisibility(hasPlayer && inlineControlController.hasDanmakuControl() ? View.VISIBLE : View.GONE);
        detailActionView(R.id.adFeedback, View.class).setVisibility(inlineAdFeedback ? View.VISIBLE : View.GONE);
        detailActionView(R.id.chapter, View.class).setVisibility(hasTitle ? View.VISIBLE : View.GONE);
        detailActionView(R.id.actionQuality, View.class).setVisibility(inlineQuality ? View.VISIBLE : View.GONE);
        detailActionView(R.id.repeat, View.class).setSelected(hasPlayer && player().isRepeatOne());
        detailActionView(R.id.multiThreadProxy, View.class).setSelected(MultiThreadProxySetting.get().enabled());
        hideMobileFusionPlayerActionDock();
        action.setVisibility(inlineFullscreen && !locked ? View.VISIBLE : View.GONE);
        inlineControlController.updateDanmakuState();
    }

    private void hideMobileFusionPlayerActionDock() {
        if (!Util.isMobile() || detailActionRoot == null || binding.mobileFusionPlayerActionDock == null) return;
        restoreMobileInlinePlayerAction();
        binding.mobileFusionPlayerActionDock.setVisibility(View.GONE);
    }

    private void restoreMobileInlinePlayerAction() {
        if (detailActionRoot == null || detailActionParent == null || detailActionRoot.getParent() == detailActionParent) return;
        if (detailActionRoot.getParent() instanceof ViewGroup parent) parent.removeView(detailActionRoot);
        int index = Math.min(Math.max(detailActionIndex, 0), detailActionParent.getChildCount());
        detailActionParent.addView(detailActionRoot, index, detailActionLayoutParams);
    }

    private CharSequence inlineDecodeText(boolean hasPlayer) {
        return hasPlayer ? player().getDecodeText() : getString(R.string.play_decode_idle);
    }

    private void setInlineDecodeText(CharSequence text) {
        binding.playerDecode.setText(text);
        if (Util.isMobile() && detailActionRoot != null) detailActionView(R.id.decode, TextView.class).setText(text);
    }

    private void updateMobileInlineControlStatus(boolean hasPlayer) {
        if (!Util.isMobile()) return;
        View batteryInfo = detailControlView(R.id.batteryInfo, View.class);
        boolean showBattery = hasPlayer && inlineFullscreen && !isLock();
        batteryInfo.setVisibility(showBattery ? View.VISIBLE : View.GONE);
        if (!showBattery) return;
        updateMobileInlineControlTime();
        updateMobileInlineBatteryIcon();
    }

    private void updateMobileInlineControlTime() {
        if (!Util.isMobile() || detailControlRoot == null) return;
        detailControlView(R.id.time, TextView.class).setText(LocalDateTime.now().format(Formatters.TIME));
    }

    private void updateMobileInlineBatteryIcon() {
        int level = BatteryUtil.getLevel(this);
        ImageView battery = detailControlView(R.id.battery, ImageView.class);
        if (level < 0) {
            battery.setVisibility(View.GONE);
            return;
        }
        battery.setVisibility(View.VISIBLE);
        battery.setImageResource(BatteryUtil.getIcon(level));
    }

    private void showInlineControlDialog() {
        try {
            Class<?> dialogClass = Class.forName("com.fongmi.android.tv.ui.dialog.ControlDialog");
            Object dialog = dialogClass.getMethod("create").invoke(null);
            dialog = dialogClass.getMethod("inline", TmdbDetailActivity.class).invoke(dialog, this);
            dialogClass.getMethod("show", androidx.fragment.app.FragmentActivity.class).invoke(dialog, this);
        } catch (Throwable ignored) {
            showInlineDisplay();
        }
    }

    public TextView inlineControlDialogAction(int id) {
        return detailActionRoot == null ? null : detailActionRoot.findViewById(id);
    }

    public View inlineControlDialogControl(int id) {
        return detailControlRoot == null ? null : detailControlRoot.findViewById(id);
    }

    public TextView inlineControlDialogLutView() {
        return binding.playerLut;
    }

    public PlayerManager inlineControlDialogPlayer() {
        return player();
    }

    public History inlineControlDialogHistory() {
        return history;
    }

    public boolean inlineControlDialogUseParse() {
        return useParse;
    }

    public void inlineControlDialogScale(int scale) {
        setInlineScale(scale);
    }

    public void inlineControlDialogParse(Parse item) {
        changeInlineParse(item);
    }

    public void inlineControlDialogLut() {
        onInlineLut();
    }

    public void inlineControlDialogTrack(int type) {
        View view = type == C.TRACK_TYPE_TEXT ? binding.playerTextTrack : type == C.TRACK_TYPE_AUDIO ? binding.playerAudioTrack : binding.playerVideoTrack;
        showInlineTrack(view);
    }

    public void inlineControlDialogTitle() {
        showInlineTitle();
    }

    public void inlineControlDialogDanmaku() {
        showInlineDanmaku();
    }

    public void inlineControlDialogDisplayChanged() {
        if (inlineOsd != null) {
            inlineOsd.setDiagnosticsVisible(PlayerSetting.isOsdDiagnostics());
            inlineOsd.start();
        }
        updateInlineButtons(service() != null && player() != null && !player().isEmpty() && player().isPlaying());
    }

    private void showInlineDisplay() {
        DisplayDialog.showPlayerOsd(this, () -> {
            inlineControlDialogDisplayChanged();
        });
    }

    private void updateInlineDisplayPanel() {
        // 已废弃：统一使用 PlayerOsdController（OSD）系统
        // 原逻辑已迁移到 PlayerOsdController.render()
        // 保留此方法避免删除所有调用点时遗漏
        updateInlineLoading();
    }

    private void updateInlineLoading() {
        // 封面模式下播放器已被清空，任何残留的「加载中」判断都不该再把转圈挂出来。
        boolean loading = !inlineCoverMode && (inlinePlaybackPending || (player() != null && !isPaused() && !player().isPlaying() && player().isLoading()));
        binding.playerLoading.removeCallbacks(inlineLoadingSpeedRefresh);
        binding.playerLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (loading && inlinePauseInfo) hideInlinePauseInfo();
        // 加载中只留转圈和网速，中心播放/暂停按钮会压在转圈上——影视原生模式同屏也只有一个加载圈。
        updateMobileInlinePlayVisibility(!loading);
        if (!loading) {
            binding.playerLoadingTraffic.setText("");
            binding.playerLoadingTraffic.setVisibility(View.GONE);
            return;
        }
        updateInlineLoadingSpeed();
        binding.playerLoading.postDelayed(inlineLoadingSpeedRefresh, 1000L);
    }

    private void updateInlineLoadingSpeed() {
        String traffic = inlineOsd == null ? "" : inlineOsd.sampleSpeedTextNow();
        binding.playerLoadingTraffic.setText(traffic);
        binding.playerLoadingTraffic.setVisibility(TextUtils.isEmpty(traffic) ? View.GONE : View.VISIBLE);
    }

    private void updateMobileInlinePlayVisibility(boolean visible) {
        if (!Util.isMobile() || detailControlRoot == null) return;
        detailControlView(R.id.play, View.class).setVisibility(visible ? View.VISIBLE : View.INVISIBLE);
    }

    private void setButtonEnabled(View button, boolean enabled) {
        button.setEnabled(enabled);
        button.setFocusable(enabled);
        button.setAlpha(enabled ? 1f : 0.36f);
    }

    private boolean canShowInlinePiP(boolean hasPlayer, boolean locked) {
        return hasPlayer && !locked && !inlineFullscreen && player().haveTrack(C.TRACK_TYPE_VIDEO) && !PiP.noPiP();
    }

    private void setInlineFullscreenIcon() {
        binding.playerFullscreenAction.setText(inlineFullscreen ? R.string.play_exit_fullscreen : R.string.play_fullscreen);
        if (Util.isMobile()) detailControlView(R.id.fullscreen, ImageView.class).setImageResource(inlineFullscreen ? R.drawable.ic_control_fullscreen_exit : R.drawable.ic_control_fullscreen);
    }

    private void setInlineDanmakuIcon(boolean show) {
        binding.playerDanmakuToggle.setImageResource(show ? R.drawable.ic_control_danmaku_on : R.drawable.ic_control_danmaku_off);
        if (Util.isMobile()) detailControlView(R.id.danmaku, ImageView.class).setImageResource(show ? R.drawable.ic_control_danmaku_on : R.drawable.ic_control_danmaku_off);
    }

    private CharSequence inlineTitleText() {
        return getInlineOsdTitle();
    }

    protected boolean hasInlineCast() {
        // TV 设备不需要投屏功能（投屏是手机投给 TV 的，TV 本身就是播放设备）
        return !Util.isLeanback() && hasInlineMedia() && hasClass("com.fongmi.android.tv.ui.dialog.CastDialog") && hasClass("com.fongmi.android.tv.bean.CastVideo");
    }

    protected void onInlineCast() {
        if (!hasInlineCast()) return;
        try {
            Class<?> videoClass = Class.forName("com.fongmi.android.tv.bean.CastVideo");
            Object video = videoClass.getConstructor(String.class, String.class, long.class, Map.class).newInstance(inlineTitleText().toString(), player().getUrl(), player().getPosition(), player().getHeaders());
            Class<?> dialogClass = Class.forName("com.fongmi.android.tv.ui.dialog.CastDialog");
            Object dialog = dialogClass.getMethod("create").invoke(null);
            if (history != null) dialogClass.getMethod("history", History.class).invoke(dialog, history);
            dialog = dialogClass.getMethod("video", videoClass).invoke(dialog, video);
            dialog = dialogClass.getMethod("fm", boolean.class).invoke(dialog, true);
            dialogClass.getMethod("show", androidx.fragment.app.FragmentActivity.class).invoke(dialog, this);
        } catch (Throwable e) {
            Notify.show(TextUtils.isEmpty(e.getMessage()) ? getString(R.string.error_play_url) : e.getMessage());
        }
    }

    protected void onInlineInfo() {
        PlayerManager current = player();
        // 解析 / 嗅探阶段 player().getUrl() 还是空的：这时报正在处理的地址，
        // 连取流请求都还没回来时退回交给 playerContent 的那个播放页。
        String url = current == null ? null : current.getStageUrl();
        if (TextUtils.isEmpty(url)) url = inlineRequestUrl;
        // 与手机播放页共用同一个信息弹窗：标题 / 请求头 / 链接分块显示，壳与主题一致。
        InfoDialog.create()
                .title(inlineTitleText())
                .headers(current == null ? null : current.getStageHeaders())
                .url(url)
                .show(this);
    }

    private boolean hasInlineMedia() {
        return service() != null && player() != null && !player().isEmpty() && !TextUtils.isEmpty(player().getUrl());
    }

    private boolean hasClass(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    protected boolean showInlinePlayerInfo() {
        return false;
    }

    protected CharSequence getInlinePlayerTitle() {
        return getInlineOsdTitle();
    }

    protected History getInlineHistory() {
        return history;
    }

    private boolean hasAdjacentEpisode(int direction) {
        if (selectedFlag == null || selectedEpisode == null || selectedFlag.getEpisodes() == null) return false;
        int index = selectedFlag.getEpisodes().indexOf(selectedEpisode);
        int next = index + direction;
        return index >= 0 && next >= 0 && next < selectedFlag.getEpisodes().size();
    }

    private String qualityLabel() {
        if (currentInlineResult == null || !currentInlineResult.getUrl().isMulti()) return getString(R.string.detail_quality);
        int position = currentInlineResult.getUrl().getPosition();
        String name = inlineQualityName(position);
        return TextUtils.isEmpty(name) ? getString(R.string.detail_quality) : getString(R.string.detail_quality) + " " + name;
    }

    private boolean canChangeInlineQuality() {
        return hasInlineUrlQuality();
    }

    private boolean hasInlineUrlQuality() {
        return currentInlineResult != null && currentInlineResult.getUrl().isMulti();
    }

    private String inlineQualityName(int position) {
        if (currentInlineResult == null) return getString(R.string.detail_quality);
        String name = currentInlineResult.getUrl().n(position);
        return TextUtils.isEmpty(name) ? String.valueOf(position + 1) : name;
    }

    private String parseLabel() {
        String name = VodConfig.get().getParse().getName();
        return TextUtils.isEmpty(name) ? getString(R.string.parse) : name;
    }

    private int getInlineScale() {
        return history != null && history.getScale() != -1 ? history.getScale() : PlayerSetting.getScale();
    }

    private String scaleLabel() {
        return scaleLabel(getInlineScale());
    }

    private String scaleLabel(int scale) {
        String[] array = ResUtil.getStringArray(R.array.select_scale);
        int index = Math.max(0, Math.min(scale, array.length - 1));
        return array.length == 0 ? getString(R.string.play_scale) : array[index];
    }

    private void setInlineScaleText(CharSequence text) {
        binding.playerScale.setText(text);
        if (Util.isMobile() && detailActionRoot != null) detailActionView(R.id.scale, TextView.class).setText(text);
    }

    private void setInlineScale(int scale) {
        if (history != null) history.setScale(scale);
        applyResizeMode(scale);
        setInlineScaleText(scaleLabel(scale));
    }

    private void setInlinePreviewScale(int scale) {
        String[] array = ResUtil.getStringArray(R.array.select_scale);
        if (scale < 0 || scale >= array.length) return;
        applyResizeMode(scale);
        setInlineScaleText(array[scale]);
    }

    private void showInlineQuality() {
        if (!canChangeInlineQuality()) return;
        int count = currentInlineResult.getUrl().getValues().size();
        String[] labels = new String[count];
        for (int i = 0; i < count; i++) labels[i] = inlineQualityName(i);
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.detail_quality)
                .setSingleChoiceItems(labels, currentInlineResult.getUrl().getPosition(), (dialog, which) -> {
                    dialog.dismiss();
                    changeInlineQuality(which);
                })
                .show();
    }

    private void changeInlineQuality(int position) {
        if (!canChangeInlineQuality()) return;
        if (currentInlineResult.getUrl().getPosition() == position) {
            binding.playerQuality.setText(qualityLabel());
            if (Util.isMobile() && detailActionRoot != null) detailActionView(R.id.actionQuality, TextView.class).setText(binding.playerQuality.getText());
            return;
        }
        saveInlineHistory();
        currentInlineResult.getUrl().set(position);
        updateInlineButtons(service() != null && player() != null && !player().isEmpty() && player().isPlaying());
        startInlinePlayer(currentInlineResult);
    }

    private void cycleInlineParse() {
        List<Parse> parses = VodConfig.get().getParses();
        if (!useParse || parses.isEmpty()) return;
        Parse current = VodConfig.get().getParse();
        int index = parses.indexOf(current);
        Parse next = parses.get(index < 0 || index == parses.size() - 1 ? 0 : index + 1);
        changeInlineParse(next);
    }

    private void changeInlineParse(Parse next) {
        if (!useParse || next == null || next.isSelected()) return;
        VodConfig.get().setParse(next);
        if (inlineParseAdapter != null) inlineParseAdapter.notifyDataSetChanged();
        Notify.show(getString(R.string.play_switch_parse, next.getName()));
        playInline();
    }

    private final class InlineParseAdapter extends RecyclerView.Adapter<InlineParseAdapter.ViewHolder> {

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            TextView text = new TextView(parent.getContext(), null, 0, R.style.Control);
            text.setGravity(Gravity.CENTER);
            return new ViewHolder(text);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            Parse item = VodConfig.get().getParses().get(position);
            holder.text.setText(item.getName());
            holder.text.setSelected(item.isSelected());
            holder.text.setOnClickListener(view -> changeInlineParse(item));
        }

        @Override
        public int getItemCount() {
            return VodConfig.get().getParses().size();
        }

        private final class ViewHolder extends RecyclerView.ViewHolder {

            private final TextView text;

            private ViewHolder(@NonNull TextView text) {
                super(text);
                this.text = text;
            }
        }
    }

    private void changeInlineSpeed() {
        if (service() == null || player().isEmpty()) return;
        PlaybackSpeedDialog.show(this, player().getSpeed(), speed -> {
            if (!isServiceReady() || !isOwner() || player().isEmpty()) return;
            setInlineSpeed(speed);
            if (history != null) history.setUserSpeed(player().getSpeed());
        });
    }

    private void setInlineSpeed(float speed) {
        if (service() == null || player() == null || player().isReleased()) return;
        setInlineSpeedText(player().setSpeed(normalizeInlineSpeed(speed)));
    }

    private float normalizeInlineSpeed(float speed) {
        return speed >= 0.25f && speed <= 5.0f ? speed : PlayerSetting.getDefaultSpeed();
    }

    private void setInlineSpeedText(CharSequence text) {
        binding.playerSpeed.setText(text);
        if (Util.isMobile() && detailActionRoot != null) detailActionView(R.id.speed, TextView.class).setText(text);
    }

    private boolean resetInlineSpeed() {
        if (service() == null || player().isEmpty()) return false;
        setInlineSpeedText(player().toggleSpeed(getInlinePlaybackSpeed()));
        if (history != null) history.setUserSpeed(player().getSpeed());
        return true;
    }

    private void refreshInlinePlayback() {
        if (selectedFlag == null || selectedEpisode == null) return;
        if (history != null) history.setPosition(C.TIME_UNSET);
        // 与 onReplay 同理：清位后若不开窗，重播前的实时进度会立刻回填，重播失效。
        inlinePlaybackSettled = false;
        playInline();
    }

    private void cycleInlineScale() {
        if (service() == null || player().isEmpty()) return;
        showResizeModeDialog(getInlineScale(), this::setInlineScale);
    }

    private void toggleInlineDecode() {
        if (service() == null || player().isEmpty()) return;
        player().toggleDecode();
        setInlineDecodeText(inlineDecodeText(true));
    }

    private void toggleInlinePlayParams() {
        if (inlineOsd == null) {
            Notify.show("OSD未初始化");
            return;
        }
        boolean visible = !inlineOsd.isDiagnosticsVisible();
        PlayerSetting.putOsdDiagnostics(visible);
        inlineOsd.setDiagnosticsVisible(visible);
        binding.playerPlayParams.setSelected(visible);
        // 设置文字颜色：选中时黄色，否则白色
        binding.playerPlayParams.setTextColor(visible ? 0xFFFFD700 : 0xFFFFFFFF);
        hideInlineControls();
    }

    private void showInlineMultiThreadProxy() {
        if (service() == null || player() == null || player().isEmpty()) return;
        MultiThreadProxyDialog.show(this, player().getUrl(), this::onInlineMultiThreadProxySaved);
    }

    private void onInlineMultiThreadProxySaved(boolean applyNow) {
        if (service() == null || player() == null || player().isEmpty()) return;
        boolean playing = player().isPlaying();
        if (applyNow) player().reloadCurrentMediaItem();
        updateInlineButtons(playing);
        hideInlineControls();
    }

    private void showInlineCodecCapability() {
        if (service() == null || player().isEmpty()) return;
        CodecCapabilityDialog.show(this, player());
        hideInlineControls();
    }

    private String getInlineOsdTitle() {
        if (selectedEpisode == null) return "";
        String name = playbackHistoryName();
        String episodeTitle = historyEpisodeTitle(selectedEpisode);
        return TextUtils.isEmpty(episodeTitle) || TextUtils.equals(name, episodeTitle)
                ? name : getString(R.string.detail_title, name, episodeTitle);
    }

    private void onInlineLut() {
        if (service() == null || player().isEmpty()) {
            Notify.show("播放器未就绪");
            return;
        }
        binding.lutQuick.toggle(player(), binding.exo, this::onInlineLutChanged, new com.fongmi.android.tv.ui.custom.LutQuickPanel.ImportCallback() {
            @Override
            public void onImportLut() {
                onInlineLutImport();
            }

            @Override
            public void onSelectLutDir() {
                onInlineLutDir();
            }
        });
        focusInlineLutQuickIfVisible();
    }

    private void onInlineLutChanged() {
        // LUT变更后无需特殊处理，LutQuickPanel会自动应用
    }

    private void focusInlineLutQuickIfVisible() {
        binding.lutQuick.post(this::focusInlineLutQuickContent);
        binding.lutQuick.postDelayed(this::focusInlineLutQuickContent, 220);
        binding.lutQuick.postDelayed(this::focusInlineLutQuickContent, 420);
    }

    private boolean focusInlineLutQuickContent() {
        if (!isVisible(binding.lutQuick)) return false;
        View focus = getCurrentFocus();
        RecyclerView recycler = findRecyclerView(binding.lutQuick);
        if (focus != null && isChildOf(binding.lutQuick, focus) && focus != recycler) return true;
        if (binding.lutQuick.focusSelectedEntry()) return true;
        if (focusRecyclerItem(recycler)) return true;
        return focusFirstChild(binding.lutQuick);
    }

    private RecyclerView findRecyclerView(View view) {
        if (view instanceof RecyclerView recycler) return recycler;
        if (!(view instanceof ViewGroup group)) return null;
        for (int i = 0; i < group.getChildCount(); i++) {
            RecyclerView recycler = findRecyclerView(group.getChildAt(i));
            if (recycler != null) return recycler;
        }
        return null;
    }

    private boolean dispatchInlineLutQuickKey(KeyEvent event) {
        if (KeyUtil.isEnterKey(event)) return dispatchInlineLutQuickEnter(event);
        if (isInlineLutQuickDirectionKey(event)) return dispatchInlineLutQuickDirection(event);
        if (KeyUtil.isActionDown(event)) focusInlineLutQuickContent();
        super.dispatchKeyEvent(event);
        if (KeyUtil.isActionDown(event)) {
            View focus = getCurrentFocus();
            if (focus == null || !isChildOf(binding.lutQuick, focus)) focusInlineLutQuickContent();
        }
        return true;
    }

    private boolean isInlineLutQuickDirectionKey(KeyEvent event) {
        return KeyUtil.isUpKey(event) || KeyUtil.isDownKey(event) || KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event);
    }

    private boolean dispatchInlineLutQuickDirection(KeyEvent event) {
        if (!KeyUtil.isActionDown(event)) return true;
        RecyclerView recycler = findRecyclerView(binding.lutQuick);
        View focus = getCurrentFocus();
        if (recycler != null && (focus == recycler || isChildOf(recycler, focus)) && moveInlineLutQuickRecycler(recycler, event)) return true;
        if (focus == null || !isChildOf(binding.lutQuick, focus) || focus == recycler) {
            focusInlineLutQuickContent();
            focus = getCurrentFocus();
        }
        if (focus != null && isChildOf(binding.lutQuick, focus) && moveInlineLutQuickFocus(focus, event)) return true;
        if (recycler != null && KeyUtil.isDownKey(event) && focusRecyclerItem(recycler)) return true;
        focusInlineLutQuickContent();
        return true;
    }

    private boolean moveInlineLutQuickRecycler(RecyclerView recycler, KeyEvent event) {
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event)) return false;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        if (adapter == null || adapter.getItemCount() <= 0) return false;
        int current = getRecyclerFocusPosition(recycler);
        if (current == RecyclerView.NO_POSITION) return binding.lutQuick.focusSelectedEntry();
        int next = current + (KeyUtil.isDownKey(event) ? 1 : -1);
        if (next < 0 || next >= adapter.getItemCount()) return false;
        return focusRecyclerPosition(recycler, next);
    }

    private int getRecyclerFocusPosition(RecyclerView recycler) {
        View child = getRecyclerDirectChild(recycler, getCurrentFocus());
        return child == null ? RecyclerView.NO_POSITION : recycler.getChildAdapterPosition(child);
    }

    private View getRecyclerDirectChild(RecyclerView recycler, View focus) {
        for (View view = focus; view != null && view != recycler; ) {
            if (view.getParent() == recycler) return view;
            if (!(view.getParent() instanceof View next)) return null;
            view = next;
        }
        return null;
    }

    private boolean moveInlineLutQuickFocus(View focus, KeyEvent event) {
        List<View> focusables = new ArrayList<>();
        collectInlineLutQuickFocusables(binding.lutQuick, focusables);
        View target = findInlineLutQuickFocusTarget(focus, focusables, event);
        return target != null && target.requestFocus();
    }

    private void collectInlineLutQuickFocusables(View view, List<View> focusables) {
        if (view == null || view.getVisibility() != View.VISIBLE || !view.isEnabled()) return;
        if (view instanceof RecyclerView recycler) {
            for (int i = 0; i < recycler.getChildCount(); i++) collectInlineLutQuickFocusables(recycler.getChildAt(i), focusables);
            return;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collectInlineLutQuickFocusables(group.getChildAt(i), focusables);
            return;
        }
        if (view.isFocusable()) focusables.add(view);
    }

    private View findInlineLutQuickFocusTarget(View focus, List<View> focusables, KeyEvent event) {
        Rect current = new Rect();
        if (focus == null || !focus.getGlobalVisibleRect(current)) return null;
        View target = null;
        long bestScore = Long.MAX_VALUE;
        for (View item : focusables) {
            if (item == focus) continue;
            Rect candidate = new Rect();
            if (!item.getGlobalVisibleRect(candidate) || !isInlineLutQuickFocusCandidate(current, candidate, event)) continue;
            long score = scoreInlineLutQuickFocusCandidate(current, candidate, event);
            if (score < bestScore) {
                bestScore = score;
                target = item;
            }
        }
        return target;
    }

    private boolean isInlineLutQuickFocusCandidate(Rect current, Rect candidate, KeyEvent event) {
        int dx = candidate.centerX() - current.centerX();
        int dy = candidate.centerY() - current.centerY();
        if (KeyUtil.isLeftKey(event)) return dx < 0 && isSameInlineLutQuickFocusRow(current, candidate);
        if (KeyUtil.isRightKey(event)) return dx > 0 && isSameInlineLutQuickFocusRow(current, candidate);
        if (KeyUtil.isUpKey(event)) return dy < 0;
        if (KeyUtil.isDownKey(event)) return dy > 0;
        return false;
    }

    private boolean isSameInlineLutQuickFocusRow(Rect current, Rect candidate) {
        return Math.abs(candidate.centerY() - current.centerY()) <= Math.max(current.height(), candidate.height());
    }

    private long scoreInlineLutQuickFocusCandidate(Rect current, Rect candidate, KeyEvent event) {
        long dx = Math.abs(candidate.centerX() - current.centerX());
        long dy = Math.abs(candidate.centerY() - current.centerY());
        long primary = KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event) ? dx : dy;
        long secondary = KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event) ? dy : dx;
        return primary * 1000 + secondary;
    }

    private boolean dispatchInlineLutQuickEnter(KeyEvent event) {
        if (KeyUtil.isActionDown(event)) {
            focusInlineLutQuickContent();
            return true;
        }
        if (!KeyUtil.isActionUp(event)) return true;
        View focus = getCurrentFocus();
        if (focus == null || !isChildOf(binding.lutQuick, focus) || focus instanceof RecyclerView) {
            if (!focusInlineLutQuickContent()) return true;
            focus = getCurrentFocus();
        }
        if (focus != null && isChildOf(binding.lutQuick, focus) && focus.isEnabled()) focus.performClick();
        return true;
    }

    private boolean focusRecyclerItem(RecyclerView recycler) {
        return focusRecyclerPosition(recycler, 0);
    }

    private boolean focusRecyclerPosition(RecyclerView recycler, int position) {
        if (recycler == null || recycler.getVisibility() != View.VISIBLE || !recycler.isEnabled()) return false;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        if (adapter == null || adapter.getItemCount() <= 0) return false;
        if (position < 0 || position >= adapter.getItemCount()) return false;
        recycler.scrollToPosition(position);
        RecyclerView.ViewHolder holder = recycler.findViewHolderForAdapterPosition(position);
        if (holder != null && focusFirstChild(holder.itemView)) return true;
        for (int i = 0; i < recycler.getChildCount(); i++) {
            View child = recycler.getChildAt(i);
            if (recycler.getChildAdapterPosition(child) == position && focusFirstChild(child)) return true;
        }
        recycler.post(() -> {
            RecyclerView.ViewHolder next = recycler.findViewHolderForAdapterPosition(position);
            if (next != null) {
                focusFirstChild(next.itemView);
                return;
            }
            for (int i = 0; i < recycler.getChildCount(); i++) {
                View child = recycler.getChildAt(i);
                if (recycler.getChildAdapterPosition(child) == position) {
                    focusFirstChild(child);
                    return;
                }
            }
        });
        return true;
    }

    private boolean focusFirstChild(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE || !view.isEnabled()) return false;
        if (view instanceof RecyclerView recycler) return focusRecyclerItem(recycler);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (focusFirstChild(group.getChildAt(i))) return true;
            }
        }
        return view.isFocusable() && view.requestFocus();
    }

    private boolean isChildOf(ViewGroup parent, View child) {
        for (View view = child; view != null; ) {
            if (view == parent) return true;
            if (!(view.getParent() instanceof View next)) return false;
            view = next;
        }
        return false;
    }

    private void onInlineLutImport() {
        if (!LutStore.hasUserDir()) {
            pendingInlineLutImport = true;
            chooseInlineLutDir();
            return;
        }
        chooseInlineLutFile();
    }

    private void onInlineLutDir() {
        pendingInlineLutImport = false;
        chooseInlineLutDir();
    }

    private void chooseInlineLutFile() {
        FileChooser.from(inlineLutFile).show("*/*", new String[]{"application/octet-stream", "text/*", "image/*", "*/*"});
    }

    private void chooseInlineLutDir() {
        FileChooser.from(inlineLutDir).showDirectory();
    }


    private boolean showInlinePlayerChoice() {
        if (service() == null || player().isEmpty()) return false;
        String[] kernels = PlayerKernelDialog.kernels(getResources());
        String[] items = Arrays.copyOf(kernels, kernels.length + 1);
        items[kernels.length] = getString(R.string.player_kernel_external);
        new WebHtvAlertDialogBuilder(this).setItems(items, (dialog, which) -> onInlinePlayerChoice(kernels, which)).show();
        return true;
    }

    private void onInlinePlayerChoice(String[] kernels, int which) {
        if (which < kernels.length) switchInlinePlayer(PlayerSetting.kernelAt(which));
        else openInlineExternal();
    }

    private void switchInlinePlayer(int playerType) {
        if (service() == null || player().isEmpty()) return;
        if (!refreshAndSwitchInlinePlayer(playerType)) Notify.show(R.string.error_play_url);
    }

    private boolean refreshAndSwitchInlinePlayer(int playerType) {
        if (playerType == player().getPlayerType()) {
            cancelPendingInlinePlayerSwitch();
            return true;
        }
        if (selectedFlag == null || selectedEpisode == null) return false;
        String key = getKeyText();
        String flag = selectedFlag.getFlag();
        String episodeUrl = selectedEpisode.getUrl();
        inlineRequestUrl = episodeUrl;
        if (TextUtils.isEmpty(flag) || TextUtils.isEmpty(episodeUrl)) return false;
        int generation = ++inlinePlaybackGeneration;
        // 只自增代际、不接替请求：在途的取址回调会因“不再是最新请求”直接返回，
        // 它留下的加载标记必须在这里释放，否则圈永久留在屏上，且同一集会因
        // isSamePendingInlinePlayback 恒真而无法再次起播。切内核自身的缓冲显示由
        // updateInlineLoading 的引擎条件兜住，不依赖这个标记。
        releaseInlinePlaybackPending();
        long position = player().getPosition();
        float speed = player().getSpeed();
        boolean repeat = player().isRepeatOne();
        MediaMetadata metadata = buildMetadata();
        SpiderDebug.log("webhome-inline", "switch player refresh start type=%d key=%s flag=%s episode=%s", playerType, key, flag, episodeUrl);
        detailTasks.submit(() -> {
            try {
                Result result = SiteApi.playerContent(key, flag, episodeUrl, playerType);
                runOnAliveUi(() -> {
                    if (!isInlinePlayerSwitchRequestCurrent(generation, key, flag, episodeUrl)) return;
                    if (result == null || result.hasMsg() || result.getRealUrl().isEmpty()) {
                        updateInlineDisplayPanel();
                        Notify.show(result != null && result.hasMsg() ? result.getMsg() : getString(R.string.error_play_url));
                    } else {
                        currentInlineResult = result;
                        inlineHttpRefreshAttempted = false;
                        useParse = result.shouldUseParse();
                                        player().switchPlayer(playerType, result, activePlaybackKey(), metadata, useParse, position, speed, repeat);
                        rememberInlinePlayerKernel(playerType);
                    }
                    finishInlinePlayerSwitch();
                });
            } catch (Throwable e) {
                runOnAliveUi(() -> {
                    if (!isInlinePlayerSwitchRequestCurrent(generation, key, flag, episodeUrl)) return;
                    updateInlineDisplayPanel();
                    finishInlinePlayerSwitch();
                    Notify.show(TextUtils.isEmpty(e.getMessage()) ? getString(R.string.error_play_url) : e.getMessage());
                });
            }
        });
        return true;
    }

    private void cancelPendingInlinePlayerSwitch() {
        inlinePlaybackGeneration++;
        // 同 refreshAndSwitchInlinePlayer：作废在途取址请求时必须一并释放它留下的加载标记。
        releaseInlinePlaybackPending();
    }

    private boolean isInlinePlayerSwitchRequestCurrent(int generation, String key, String flag, String episodeUrl) {
        return inlineStarted
                && isInlinePlayerMode()
                && isOwner()
                && service() != null
                && player() != null
                && !player().isEmpty()
                && isInlinePlaybackRequestCurrent(generation, key, flag, episodeUrl);
    }

    private void finishInlinePlayerSwitch() {
        syncInlineHistory();
        binding.playerExternal.setText(player().getPlayerText());
        setInlineDecodeText(inlineDecodeText(true));
        updateInlineButtons(false);
    }

    private void showInlineTrack(View view) {
        if (service() == null || player().isEmpty()) return;
        TrackDialog.create().type(Integer.parseInt(view.getTag().toString())).player(player()).search(this::showSubtitleSearch).show(this);
    }

    private boolean showInlineSubtitle() {
        if (service() == null || player().isEmpty() || !player().haveTrack(C.TRACK_TYPE_TEXT)) return false;
        onSubtitleClick();
        return true;
    }

    private void onInlineAdFeedback() {
        if (player() == null || TextUtils.isEmpty(player().getUrl())) {
            Notify.show(R.string.ad_feedback_no_url);
            return;
        }
        if (!isInlineAdFeedbackEnabled()) {
            Notify.show(R.string.ad_feedback_ai_disabled);
            return;
        }
        hideInlineControls();
        submitInlineAdFeedback();
    }

    private boolean isInlineAdFeedbackEnabled() {
        return Setting.isAiConfigReady() && Setting.isAdblock() && Setting.isAiAdDetection()
                && isInlineAdFeedbackSupportedFormat();
    }

    private boolean isInlineAdFeedbackSupportedFormat() {
        return player() != null && !TextUtils.isEmpty(player().getUrl())
                && PlaybackResourceClassifier.isHlsUrl(player().getUrl());
    }

    private void submitInlineAdFeedback() {
        AdDetectionRequest request = buildInlineAdDetectionRequest();
        if (request == null) {
            Notify.show(R.string.ad_feedback_no_url);
            return;
        }
        AdBlockStatsStore.recordFeedback(request.getSiteKey());
        Notify.show(R.string.ad_feedback_analyzing);
        int generation = ++mAdFeedbackGeneration;
        AiConfig config = AiConfig.objectFrom(Setting.getAiConfig());
        detailTasks.submit(Task.recommendationExecutor(), () -> {
            enrichInlineAdDetectionRequest(request);
            AdDetectionResult result = new AiAdDetectionService(config).analyze(request);
            runOnAliveUi(() -> {
                if (generation != mAdFeedbackGeneration) return;
                onInlineAdDetectionResult(request, result);
            });
        });
    }

    private AdDetectionRequest buildInlineAdDetectionRequest() {
        if (player() == null || TextUtils.isEmpty(player().getUrl())) return null;
        Uri uri = Uri.parse(player().getUrl());
        AdDetectionRequest request = new AdDetectionRequest();
        Site site = getCurrentSite();
        History currentHistory = getHistory();
        request.setSiteKey(site == null ? getKeyText() : site.getKey());
        request.setSiteName(site == null ? "" : site.getName());
        request.setVodName(currentHistory == null ? getNameText() : currentHistory.getVodName());
        request.setFlagName(selectedFlag == null ? "" : selectedFlag.getFlag());
        request.setEpisodeName(selectedEpisode == null ? "" : selectedEpisode.getName());
        request.setUrlHost(uri.getHost());
        request.setUrlPath(uri.getPath());
        return request;
    }

    private void enrichInlineAdDetectionRequest(AdDetectionRequest request) {
        if (player() == null || TextUtils.isEmpty(player().getUrl())) return;
        String url = player().getUrl();
        if (!url.contains(".m3u8")) return;
        try {
            request.setEvidence(com.fongmi.android.tv.utils.M3u8Parser.parse(url, player().getHeaders()));
        } catch (Exception ignored) {
            // Ignore parsing failures.
        }
    }

    private void onInlineAdDetectionResult(AdDetectionRequest request, AdDetectionResult result) {
        AdBlockStatsStore.recordAiAnalysis(result != null && !result.isError());
        if (result == null || result.isError()) {
            Notify.show(result == null ? getString(R.string.ad_feedback_failed) : result.getErrorMessage());
            return;
        }
        if (result.isEmpty()) {
            Notify.show(R.string.ad_feedback_no_ad);
            return;
        }
        AdRulePreviewDialog.create(result).show(this, confirmedResult -> {
            UserAdRule rule = UserAdRule.fromAiResult(confirmedResult, request.getSiteKey());
            UserAdRuleStore.add(rule);
            Notify.show(R.string.ad_feedback_saved);
        });
    }

    private void showInlineDanmaku() {
        if (service() == null || player().isEmpty()) return;
        DanmakuDialog.create().player(player()).identity(getKeyText(), getIdText(), playbackHistoryName(), selectedEpisode == null ? "" : historyEpisodeTitle(selectedEpisode)).tmdb(danmakuTmdbId(), danmakuTmdbSeasonNumber()).show(this);
    }

    private void showInlineTitle() {
        if (service() == null || player().isEmpty() || !player().haveTitle()) return;
        TitleDialog.create().player(player()).show(this);
    }

    private void toggleInlineDanmaku() {
        if (inlineControlController == null) return;
        inlineControlController.onDanmakuButton();
    }

    private boolean onPlayerDanmakuLongClick() {
        if (service() == null || player().isEmpty() || !inlineControlController.hasDanmakuControl()) return false;
        DanmakuSetting.putShow(!DanmakuSetting.isShow());
        inlineControlController.applyDanmakuSetting();
        updateInlineButtonColors();
        Notify.show(DanmakuSetting.isShow() ? R.string.danmaku_show_on : R.string.danmaku_show_off);
        return true;
    }

    private void toggleInlineRepeat() {
        if (service() == null || player().isEmpty()) return;
        player().setRepeatOne(!player().isRepeatOne());
        updateInlineButtons(player().isPlaying());
    }

    private void setInlineOpeningFromPosition() {
        if (history == null || service() == null || player().isEmpty()) return;
        long position = player().getPosition();
        long duration = player().getDuration();
        if (player().canSetOpening(position, duration)) setInlineOpening(position);
        setInlineHideCallback();
    }

    private boolean resetInlineOpening() {
        // 长按清空是「这里不要有值」，别紧接着又把探测值渲染上去，看起来像没清掉
        introSkipPlayback.suppressDetected(true);
        setInlineOpening(0);
        setInlineHideCallback();
        return true;
    }

    private void setInlineOpening(long opening) {
        if (history == null) return;
        history.setOpening(opening);
        updateInlineOpeningEndingText();
        syncInlineHistory();
    }

    private void setInlineEndingFromPosition() {
        if (history == null || service() == null || player().isEmpty()) return;
        long position = player().getPosition();
        long duration = player().getDuration();
        if (player().canSetEnding(position, duration)) setInlineEnding(duration - position);
        setInlineHideCallback();
    }

    private boolean resetInlineEnding() {
        introSkipPlayback.suppressDetected(false);
        setInlineEnding(0);
        setInlineHideCallback();
        return true;
    }

    private void setInlineEnding(long ending) {
        if (history == null) return;
        history.setEnding(ending);
        updateInlineOpeningEndingText();
        syncInlineHistory();
    }

    private void updateInlineOpeningEndingText() {
        if (binding == null) return;
        // 屏显左下角的总时长跟着扣掉手设的片尾；没设/不匹配时传 0，照真实片长显示。
        if (inlineOsd != null && history != null) inlineOsd.setEnding(history.getEnding());
        binding.playerOpening.setText(inlineOpeningLabel());
        binding.playerEnding.setText(inlineEndingLabel());
        if (!Util.isMobile() || detailActionRoot == null) return;
        detailActionView(R.id.opening, TextView.class).setText(binding.playerOpening.getText());
        detailActionView(R.id.ending, TextView.class).setText(binding.playerEnding.getText());
    }

    private String inlineOpeningLabel() {
        if (history != null && history.getOpening() > 0) return Util.timeMs(history.getOpening());
        long detected = detectedIntroSkipValue(true);
        return detected > 0 ? getString(R.string.intro_skip_detected_value, Util.timeMs(detected)) : getString(R.string.play_op);
    }

    private String inlineEndingLabel() {
        if (history != null && history.getEnding() > 0) return Util.timeMs(history.getEnding());
        long detected = detectedIntroSkipValue(false);
        return detected > 0 ? getString(R.string.intro_skip_detected_value, Util.timeMs(detected)) : getString(R.string.play_ed);
    }

    /** 关掉自动跳过时不显示探测值——那种情况下这个数字不会导致任何动作，显示出来是误导。 */
    private long detectedIntroSkipValue(boolean opening) {
        // isReleased 必查：服务已 release 但 Activity 还握着 mService 的窗口里，
        // PlayerManager.getDuration() 会直接对空的 player 取值抛 NPE
        if (!Setting.isIntroSkipEnabled() || player() == null || player().isReleased()) return -1;
        return opening ? introSkipPlayback.getDetectedOpeningMs() : introSkipPlayback.getDetectedEndingMs(player().getDuration());
    }

    private void onInlineBack() {
        if (inlineFullscreen) backFromInlineFullscreen();
        else {
            prepareInlinePlayerTransition();
            saveInlineHistory();
            stopInlinePlaybackSync();
            if (inlineStarted && isOwner()) stopPlayback();
            inlineStarted = false;
            finish();
        }
    }

    private void backFromInlineFullscreen() {
        exitInlineFullscreen();
        modeController.onExitFullscreen();
        return;
    }

    private void finishPlaybackToHome() {
        if (isPlaybackExiting()) return;
        prepareInlinePlayerTransition();
        saveInlineHistory();
        stopInlinePlaybackSync();
        inlineStarted = false;
        if (isTaskRoot()) startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finishPlayback();
    }

    private void openInlineExternal() {
        if (service() == null || player().isEmpty()) return;
        cancelPendingInlinePlayerSwitch();
        PlayerHelper.choose(this, player().getUrl(), player().getHeaders(), player().isVod(), player().getPosition(), inlineTitleText());
        setRedirect(true);
    }

    private void showInlineEpisodes() {
        if (selectedFlag == null || selectedFlag.getEpisodes() == null || selectedFlag.getEpisodes().isEmpty()) return;
        if (!Util.isMobile() || Setting.isStandaloneTmdbDetailMode(getDetailMode())) {
            showNativeEnhancedInlineEpisodes();
            return;
        }
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(colors.panel);
        background.setCornerRadius(ResUtil.dp2px(22));
        background.setStroke(ResUtil.dp2px(1), colors.line);
        content.setBackground(background);
        content.setPadding(ResUtil.dp2px(12), ResUtil.dp2px(8), ResUtil.dp2px(12), ResUtil.dp2px(8));
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = new TextView(this);
        title.setText(R.string.detail_episode);
        title.setTextColor(colors.primary);
        title.setTextSize(18f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        MaterialButton mode = createInlineEpisodeModeButton();
        header.addView(mode, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(36)));
        content.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        HorizontalScrollView pageScroll = new HorizontalScrollView(this);
        pageScroll.setHorizontalScrollBarEnabled(false);
        pageScroll.setVisibility(View.GONE);
        LinearLayout pageRow = new LinearLayout(this);
        pageRow.setOrientation(LinearLayout.HORIZONTAL);
        pageScroll.addView(pageRow, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams pageParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(48));
        pageParams.topMargin = ResUtil.dp2px(6);
        content.addView(pageScroll, pageParams);
        RecyclerView recycler = new RecyclerView(this);
        recycler.setClipToPadding(false);
        updateInlineEpisodeLayoutManager(recycler);
        int height = Math.min(ResUtil.dp2px(620), (int) (ResUtil.getScreenHeight(this) * 0.78f));
        LinearLayout.LayoutParams recyclerParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
        recyclerParams.topMargin = ResUtil.dp2px(8);
        content.addView(recycler, recyclerParams);

        AlertDialog[] holder = new AlertDialog[1];
        InlineEpisodeAdapter adapter = new InlineEpisodeAdapter(new InlineEpisodeAdapter.Listener() {
            @Override
            public void onItemClick(Episode episode) {
                if (holder[0] != null) holder[0].dismiss();
                selectInlineEpisode(episode);
            }

            @Override
            public boolean onItemLongClick(MaterialButton button, Episode episode) {
                showEpisodeMatchMenu(episode, episode.getNumber(), episode.getTmdbEpisode(), recycler);
                return true;
            }
        });
        adapter.setLight(lightTheme);
        recycler.setAdapter(adapter);
        final int[] pageIndex = {0};
        final boolean[] manualPage = {false};
        final List<TextView> pageButtons = new ArrayList<>();
        final Runnable[] render = new Runnable[1];
        final java.util.function.BiConsumer<Integer, Boolean> showPage = (index, focusEpisode) -> {
            List<Episode> ordered = orderedInlineEpisodes();
            List<EpisodeRangePolicy.Range> ranges = buildCardEpisodeRanges(ordered, selectedEpisode);
            if (ranges.isEmpty()) {
                adapter.setItems(List.of(), selectedEpisode, inlineEpisodeTitles(selectedFlag.getEpisodes()));
                return;
            }
            pageIndex[0] = Math.max(0, Math.min(index, ranges.size() - 1));
            List<Episode> pageItems = ranges.size() > 1 ? EpisodeRangePolicy.slice(ordered, ranges.get(pageIndex[0])) : ordered;
            adapter.setItems(pageItems, selectedEpisode, inlineEpisodeTitles(selectedFlag.getEpisodes()));
            for (int i = 0; i < pageButtons.size(); i++) applyEpisodeDialogPageState(pageButtons.get(i), i == pageIndex[0], pageButtons.get(i).hasFocus());
            if (!focusEpisode) return;
            int selected = pageItems.indexOf(selectedEpisode);
            if (selected < 0) selected = 0;
            int focus = selected;
            recycler.post(() -> {
                recycler.scrollToPosition(focus);
                recycler.post(() -> {
                    RecyclerView.ViewHolder viewHolder = recycler.findViewHolderForAdapterPosition(focus);
                    if (viewHolder != null) viewHolder.itemView.requestFocus();
                });
            });
        };
        render[0] = () -> {
            List<Episode> ordered = orderedInlineEpisodes();
            pageRow.removeAllViews();
            pageButtons.clear();
            List<EpisodeRangePolicy.Range> ranges = buildCardEpisodeRanges(ordered, selectedEpisode);
            pageScroll.setVisibility(ranges.size() > 1 ? View.VISIBLE : View.GONE);
            if (ranges.isEmpty()) return;
            if (!manualPage[0]) pageIndex[0] = EpisodeRangePolicy.selectedPosition(ranges);
            pageIndex[0] = Math.max(0, Math.min(pageIndex[0], ranges.size() - 1));
            for (int i = 0; i < ranges.size(); i++) {
                TextView button = createEpisodeDialogPageButton(ranges.get(i).label(), i == pageIndex[0]);
                int page = i;
                button.setOnClickListener(view -> {
                    manualPage[0] = true;
                    showPage.accept(page, true);
                });
                button.setOnFocusChangeListener((view, focused) -> {
                    applyEpisodeDialogPageState(button, page == pageIndex[0], focused);
                    if (focused && page != pageIndex[0]) {
                        manualPage[0] = true;
                        showPage.accept(page, false);
                    }
                });
                button.setOnKeyListener((view, keyCode, event) -> moveEpisodeDialogPageFocus(pageButtons, pageScroll, page, keyCode, event, target -> {
                    manualPage[0] = true;
                    showPage.accept(target, false);
                }));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ResUtil.dp2px(136), ResUtil.dp2px(34));
                params.setMargins(0, ResUtil.dp2px(5), ResUtil.dp2px(12), ResUtil.dp2px(5));
                pageRow.addView(button, params);
                pageButtons.add(button);
            }
            showPage.accept(pageIndex[0], true);
        };
        mode.setOnClickListener(view -> {
            inlineEpisodeGridMode = !inlineEpisodeGridMode;
            updateInlineEpisodeLayoutManager(recycler);
            updateInlineEpisodeModeButton(mode);
            showPage.accept(pageIndex[0], true);
        });

        AlertDialog dialog = new WebHtvAlertDialogBuilder(this)
                .setView(content)
                .create();
        holder[0] = dialog;
        dialog.setOnShowListener(value -> render[0].run());
        if (!canTouchUi()) return;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            int width = ResUtil.getScreenWidth(this);
            window.setLayout(Math.min(ResUtil.dp2px(720), (int) (width * 0.92f)), WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private void showNativeEnhancedInlineEpisodes() {
        NativeEnhancedInlineEpisodeLayout layout = nativeEnhancedInlineEpisodeLayout();
        NestedScrollView scroll = new NestedScrollView(this);
        scroll.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.setPadding(layout.paddingHorizontal(), layout.paddingTop(), layout.paddingHorizontal(), layout.paddingBottom());
        GradientDrawable background = new GradientDrawable();
        background.setColor(0x66111820);
        background.setCornerRadius(0);
        scroll.setBackground(background);
        scroll.addView(panel, new NestedScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView flagTitle = createNativeEnhancedInlineSectionTitle(R.string.detail_flag);
        panel.addView(flagTitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView flagScroll = new HorizontalScrollView(this);
        flagScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout flagRow = new LinearLayout(this);
        flagRow.setOrientation(LinearLayout.HORIZONTAL);
        flagScroll.addView(flagRow, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams flagParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flagParams.topMargin = ResUtil.dp2px(12);
        panel.addView(flagScroll, flagParams);

        TextView episodeTitle = createNativeEnhancedInlineSectionTitle(R.string.detail_episode);
        LinearLayout.LayoutParams episodeTitleParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        episodeTitleParams.topMargin = ResUtil.dp2px(22);
        panel.addView(episodeTitle, episodeTitleParams);

        HorizontalScrollView pageScroll = new HorizontalScrollView(this);
        pageScroll.setHorizontalScrollBarEnabled(false);
        pageScroll.setVisibility(View.GONE);
        LinearLayout pageRow = new LinearLayout(this);
        pageRow.setOrientation(LinearLayout.HORIZONTAL);
        pageScroll.addView(pageRow, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams pageParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pageParams.topMargin = ResUtil.dp2px(12);
        panel.addView(pageScroll, pageParams);

        RecyclerView recycler = new RecyclerView(this);
        recycler.setClipToPadding(false);
        recycler.setNestedScrollingEnabled(false);
        updateNativeEnhancedInlineEpisodeLayoutManager(recycler, layout.spanCount());
        TmdbEpisodeAdapter adapter = new TmdbEpisodeAdapter(new TmdbEpisodeAdapter.Listener() {
            @Override
            public void onItemClick(Episode episode) {
                Dialog dialog = (Dialog) panel.getTag();
                if (dialog != null) dialog.dismiss();
                selectInlineEpisode(episode);
            }

            @Override
            public void onItemLongClick(View anchor, Episode episode, int episodeNumber, TmdbEpisode tmdbEpisode) {
                anchor.setPressed(false);
                showEpisodeMatchMenu(episode, episodeNumber, tmdbEpisode, recycler);
            }
        });
        adapter.setLight(lightTheme);
        adapter.setActiveStrokeColor(0xFF2CC56F);
        adapter.setNativeEnhanced(true);
        recycler.setAdapter(adapter);
        LinearLayout.LayoutParams recyclerParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        recyclerParams.topMargin = ResUtil.dp2px(10);
        panel.addView(recycler, recyclerParams);

        final int[] pageIndex = {0};
        final List<TextView> flagButtons = new ArrayList<>();
        final List<TextView> pageButtons = new ArrayList<>();
        final Runnable[] render = new Runnable[1];
        View.OnKeyListener flagKeyListener = (view, keyCode, event) -> {
            if (!KeyUtil.isDownKey(event)) return false;
            if (!KeyUtil.isActionDown(event)) return true;
            if (focusNativeEnhancedInlinePageButton(pageButtons, pageScroll, pageIndex[0])) return true;
            return focusNativeEnhancedInlineEpisode(scroll, recycler, adapter, layout.spanCount());
        };
        adapter.setOnKeyListener((view, keyCode, event) -> {
            if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event)) return false;
            if (!KeyUtil.isActionDown(event)) return true;
            int position = recycler.getChildAdapterPosition(view);
            if (position == RecyclerView.NO_POSITION) return true;
            if (KeyUtil.isUpKey(event)) {
                if (position < layout.spanCount()) {
                    if (focusNativeEnhancedInlinePageButton(pageButtons, pageScroll, pageIndex[0])) return true;
                    return focusNativeEnhancedInlineFlagButton(flagButtons, flagScroll, selectedFlag);
                }
                return focusNativeEnhancedInlineEpisode(scroll, recycler, adapter, position - layout.spanCount(), layout.spanCount());
            }
            int target = position + layout.spanCount();
            if (target >= adapter.getItemCount()) return true;
            return focusNativeEnhancedInlineEpisode(scroll, recycler, adapter, target, layout.spanCount());
        });
        final java.util.function.BiConsumer<Integer, Boolean> showPage = (index, focusEpisode) -> {
            List<Episode> ordered = orderedInlineEpisodes();
            List<EpisodeRangePolicy.Range> ranges = buildCardEpisodeRanges(ordered, selectedEpisode);
            if (ranges.isEmpty()) {
                adapter.setItems(List.of(), tmdbEpisodes, Map.of(), selectedEpisode);
                return;
            }
            pageIndex[0] = Math.max(0, Math.min(index, ranges.size() - 1));
            List<Episode> pageItems = EpisodeRangePolicy.slice(ordered, ranges.get(pageIndex[0]));
            adapter.setDisplayMode(TmdbEpisodeAdapter.Mode.GRID, layout.spanCount());
            adapter.setFallbackStillUrl(episodeFallbackStillUrl());
            adapter.setItems(pageItems, tmdbEpisodes, episodeNumbers(pageItems, selectedFlag.getEpisodes()), selectedEpisode);
            for (int i = 0; i < pageButtons.size(); i++) {
                applyNativeEnhancedInlineChipState(pageButtons.get(i), i == pageIndex[0], pageButtons.get(i).hasFocus());
            }
            if (!focusEpisode) return;
            int selected = pageItems.indexOf(selectedEpisode);
            if (selected < 0) selected = 0;
            focusNativeEnhancedInlineEpisode(scroll, recycler, adapter, selected, layout.spanCount());
        };
        Runnable renderFlags = () -> {
            flagRow.removeAllViews();
            flagButtons.clear();
            List<Flag> flags = vod == null ? List.of() : vod.getFlags();
            for (Flag flag : flags) {
                TextView button = createNativeEnhancedInlineChipButton(flag.getShow());
                applyNativeEnhancedInlineChipState(button, flag == selectedFlag, false);
                button.setOnClickListener(view -> switchNativeEnhancedInlineFlag(flag, render));
                button.setOnFocusChangeListener((view, focused) -> applyNativeEnhancedInlineChipState(button, flag == selectedFlag, focused));
                button.setOnKeyListener(flagKeyListener);
                flagRow.addView(button);
                flagButtons.add(button);
            }
        };
        render[0] = () -> {
            renderFlags.run();
            List<Episode> ordered = orderedInlineEpisodes();
            pageRow.removeAllViews();
            pageButtons.clear();
            List<EpisodeRangePolicy.Range> ranges = buildCardEpisodeRanges(ordered, selectedEpisode);
            pageScroll.setVisibility(ranges.size() > 1 ? View.VISIBLE : View.GONE);
            if (ranges.isEmpty()) return;
            int selectedPage = EpisodeRangePolicy.selectedPosition(ranges);
            for (int i = 0; i < ranges.size(); i++) {
                TextView button = createNativeEnhancedInlineChipButton(ranges.get(i).label());
                applyNativeEnhancedInlineChipState(button, i == selectedPage, false);
                int page = i;
                button.setOnClickListener(view -> {
                    showPage.accept(page, false);
                    focusNativeEnhancedInlinePageButton(pageButtons, pageScroll, page);
                });
                button.setOnFocusChangeListener((view, focused) -> {
                    applyNativeEnhancedInlineChipState(button, page == pageIndex[0], focused);
                    if (focused && page != pageIndex[0]) showPage.accept(page, false);
                });
                button.setOnKeyListener((view, keyCode, event) -> {
                    if (KeyUtil.isDownKey(event)) {
                        if (!KeyUtil.isActionDown(event)) return true;
                        return focusNativeEnhancedInlineEpisode(scroll, recycler, adapter, layout.spanCount());
                    }
                    if (KeyUtil.isUpKey(event)) {
                        if (!KeyUtil.isActionDown(event)) return true;
                        return focusNativeEnhancedInlineFlagButton(flagButtons, flagScroll, selectedFlag);
                    }
                    return moveEpisodeDialogPageFocus(pageButtons, pageScroll, page, keyCode, event, target -> showPage.accept(target, false));
                });
                pageRow.addView(button);
                pageButtons.add(button);
            }
            showPage.accept(selectedPage, true);
        };

        AlertDialog dialog = new WebHtvAlertDialogBuilder(this).setView(scroll).create();
        panel.setTag(dialog);
        dialog.setOnShowListener(value -> render[0].run());
        if (!canTouchUi()) return;
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.getDecorView().setPadding(0, 0, 0, 0);
            window.setDimAmount(0.08f);
            window.setGravity(layout.gravity());
            window.setLayout(layout.windowWidth(), WindowManager.LayoutParams.MATCH_PARENT);
        }
    }

    private TextView createNativeEnhancedInlineSectionTitle(int resId) {
        TextView title = new TextView(this);
        title.setText(resId);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(16f);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setIncludeFontPadding(false);
        return title;
    }

    private TextView createNativeEnhancedInlineChipButton(String text) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setTextSize(14f);
        button.setFocusable(true);
        button.setFocusableInTouchMode(false);
        button.setClickable(true);
        button.setMinWidth(ResUtil.dp2px(64));
        button.setPadding(ResUtil.dp2px(12), ResUtil.dp2px(8), ResUtil.dp2px(12), ResUtil.dp2px(8));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(34));
        params.setMargins(0, 0, ResUtil.dp2px(8), 0);
        button.setLayoutParams(params);
        applyNativeEnhancedInlineChipState(button, false, false);
        return button;
    }

    private void applyNativeEnhancedInlineChipState(TextView button, boolean selected, boolean focused) {
        ThemeColors colors = currentThemeColors();
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(ResUtil.dp2px(4));
        background.setColor(focused ? colors.control : selected ? colors.chipActive : colors.chip);
        background.setStroke(focused ? focusRingWidthPx() : ResUtil.dp2px(selected ? 2 : CHIP_STROKE_DP), focused ? focusStroke() : selected ? colors.accent : colors.line);
        button.setSelected(selected);
        button.setActivated(selected);
        button.setTextColor(colors.primary);
        button.setBackground(background);
        button.refreshDrawableState();
    }

    private void switchNativeEnhancedInlineFlag(Flag flag, Runnable[] render) {
        if (flag == null || flag == selectedFlag) return;
        cancelPendingInlinePlayback();
        playbackSelectionTouched = true;
        selectedFlag = flag;
        savePreferredFlag(flag);
        loadTmdbSeasonBinding();
        selectedEpisode = null;
        selectedSeasonNumber = -1;
        resetEpisodeRange();
        if (selectedFlag.getEpisodes() != null && !selectedFlag.getEpisodes().isEmpty()) selectedEpisode = selectedFlag.find(history == null ? "" : history.getVodRemarks(), getMarkText().isEmpty());
        if (selectedEpisode == null && selectedFlag.getEpisodes() != null && !selectedFlag.getEpisodes().isEmpty()) selectedEpisode = selectedFlag.getEpisodes().get(0);
        if (selectedEpisode != null) selectedSeasonNumber = seasonForEpisode(selectedEpisode, selectedFlag.getEpisodes());
        if (render != null && render[0] != null) render[0].run();
    }

    private boolean focusNativeEnhancedInlineFlagButton(List<TextView> buttons, HorizontalScrollView scroll, Flag flag) {
        if (buttons.isEmpty()) return false;
        int target = 0;
        List<Flag> flags = vod == null ? List.of() : vod.getFlags();
        for (int i = 0; i < flags.size() && i < buttons.size(); i++) {
            if (flags.get(i) == flag) {
                target = i;
                break;
            }
        }
        TextView button = buttons.get(target);
        scroll.post(() -> {
            if (button.getParent() == null) return;
            button.requestFocus();
            scroll.smoothScrollTo(Math.max(0, button.getLeft() - ResUtil.dp2px(12)), 0);
        });
        return true;
    }

    private boolean focusNativeEnhancedInlinePageButton(List<TextView> buttons, HorizontalScrollView scroll, int position) {
        if (buttons.isEmpty() || scroll.getVisibility() != View.VISIBLE) return false;
        int target = Math.max(0, Math.min(position, buttons.size() - 1));
        TextView button = buttons.get(target);
        scroll.post(() -> {
            if (button.getParent() == null) return;
            button.requestFocus();
            scroll.smoothScrollTo(Math.max(0, button.getLeft() - ResUtil.dp2px(12)), 0);
        });
        return true;
    }

    private boolean focusNativeEnhancedInlineEpisode(NestedScrollView scroll, RecyclerView recycler, TmdbEpisodeAdapter adapter, int spanCount) {
        if (adapter.getItemCount() == 0) return false;
        int focus = Math.max(0, adapter.getPosition(selectedEpisode));
        return focusNativeEnhancedInlineEpisode(scroll, recycler, adapter, focus, spanCount);
    }

    private boolean focusNativeEnhancedInlineEpisode(NestedScrollView scroll, RecyclerView recycler, TmdbEpisodeAdapter adapter, int position, int spanCount) {
        if (adapter.getItemCount() == 0) return false;
        int focus = Math.max(0, Math.min(position, adapter.getItemCount() - 1));
        recycler.post(() -> {
            recycler.scrollToPosition(focus);
            recycler.post(() -> {
                RecyclerView.ViewHolder holder = recycler.findViewHolderForAdapterPosition(focus);
                if (holder != null) {
                    holder.itemView.requestFocus();
                    scroll.post(() -> alignNativeEnhancedInlineEpisodeRow(scroll, recycler, focus, spanCount));
                } else {
                    recycler.requestFocus();
                }
            });
        });
        return true;
    }

    private void alignNativeEnhancedInlineEpisodeRow(NestedScrollView scroll, RecyclerView recycler, int position, int spanCount) {
        int span = Math.max(1, spanCount);
        int rowStart = Math.max(0, position - position % span);
        if (rowStart == 0) {
            scroll.scrollTo(0, 0);
            return;
        }
        RecyclerView.ViewHolder holder = recycler.findViewHolderForAdapterPosition(rowStart);
        if (holder == null) return;
        int targetY = recycler.getTop() + holder.itemView.getTop() - ResUtil.dp2px(8);
        scroll.scrollTo(0, Math.max(0, targetY));
    }

    private boolean moveEpisodeDialogPageFocus(List<TextView> buttons, HorizontalScrollView scroll, int position, int keyCode, KeyEvent event, java.util.function.IntConsumer showPage) {
        if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
        int target = position + (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
        if (target < 0 || target >= buttons.size()) return true;
        TextView button = buttons.get(target);
        showPage.accept(target);
        button.requestFocus();
        scroll.post(() -> scroll.smoothScrollTo(Math.max(0, button.getLeft() - ResUtil.dp2px(12)), 0));
        return true;
    }

    private Map<Episode, String> inlineEpisodeTitles(List<Episode> episodes) {
        Map<Episode, String> titles = new HashMap<>();
        if (episodes == null) return titles;
        for (Episode episode : episodes) titles.put(episode, inlineEpisodeTitle(episode, episodes));
        return titles;
    }

    private String inlineEpisodeTitle(Episode episode) {
        return inlineEpisodeTitle(episode, selectedFlag == null ? null : selectedFlag.getEpisodes());
    }

    private String inlineEpisodeTitle(Episode episode, List<Episode> episodes) {
        if(episode != null && episode.isManualTmdbEpisode())return EpisodeAdapter.getTitle(episode);
        TmdbEpisode bound = episode == null ? null : episode.getAutomaticTmdbEpisode();
        if (bound != null && tmdbEpisodes.get(bound.getNumber()) == bound && TmdbEpisodeMatcher.shouldApply(episode, bound)) {
            return TmdbEpisodeAdapter.getTitle(episode, bound.getNumber(), bound.getTitle());
        }
        if (episode != null && TmdbEpisodeMatcher.usesSemanticMatching(episode)) {
            return TmdbEpisodeAdapter.getTitle(episode, episode.getNumber(), "");
        }
        EpisodePosition position = episodePosition(episode, episodes);
        String title = tmdbEpisodeTitle(position.season(), position.number());
        if (TextUtils.isEmpty(title) || !TmdbEpisodeMatcher.shouldApply(episode, position.number(), title)) return TmdbEpisodeAdapter.getTitle(episode, episode.getNumber(), "");
        return TmdbEpisodeAdapter.getTitle(episode, position.number(), title);
    }

    private EpisodePosition episodePosition(Episode episode, List<Episode> episodes) {
        int index = episode == null || episodes == null ? -1 : episodes.indexOf(episode);
        return episodePosition(episode, episodes, index);
    }

    private EpisodePosition episodePosition(Episode episode, List<Episode> episodes, int index) {
        int sourceNumber = sourceEpisodeNumber(episode);
        List<Integer> availableSeasons = availableSeasonNumbers(episodes);
        if (availableSeasons.isEmpty()) return new EpisodePosition(-1, linearEpisodeNumber(sourceNumber, index));
        int sourceSeason = sourceSeasonNumberAt(episodes, index, episode);
        if (availableSeasons.contains(sourceSeason)) return new EpisodePosition(sourceSeason, linearEpisodeNumber(sourceNumber, index));
        if (availableSeasons.size() == 1) return new EpisodePosition(availableSeasons.get(0), linearEpisodeNumber(sourceNumber, index));
        if (index < 0) return new EpisodePosition(selectedSeasonNumber, -1);
        List<Integer> sourceNumbers = new ArrayList<>(episodes.size());
        for (Episode item : episodes) sourceNumbers.add(item == null ? -1 : item.getNumber());
        if (!EpisodeSeasonPolicy.canMapFlatEpisodeNumbers(sourceNumbers, seasonNumbers, seasonEpisodeCounts)) {
            return new EpisodePosition(selectedSeasonNumber, linearEpisodeNumber(sourceNumber, index));
        }
        int start = 0;
        for (Integer season : seasonNumbers) {
            int count = Math.max(0, seasonEpisodeCounts.getOrDefault(season, 0));
            if (count <= 0) continue;
            int end = Math.min(episodes.size(), start + count);
            if (index >= start && index < end && availableSeasons.contains(season)) return new EpisodePosition(season, index - start + 1);
            start = end;
        }
        return new EpisodePosition(selectedSeasonNumber, linearEpisodeNumber(sourceNumber, index));
    }

    private int linearEpisodeNumber(int sourceNumber, int index) {
        return EpisodeSeasonPolicy.linearEpisodeNumber(sourceNumber, index);
    }

    private List<Episode> orderedInlineEpisodes() {
        List<Episode> ordered = new ArrayList<>(selectedFlag == null || selectedFlag.getEpisodes() == null ? List.of() : selectedFlag.getEpisodes());
        if (episodeReverse) Collections.reverse(ordered);
        return ordered;
    }

    private TextView createEpisodeDialogPageButton(String text, boolean selected) {
        TextView button = new TextView(this);
        button.setText(text);
        button.setTextSize(15f);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setGravity(android.view.Gravity.CENTER);
        button.setFocusable(true);
        button.setFocusableInTouchMode(false);
        button.setClickable(true);
        button.setMinWidth(ResUtil.dp2px(136));
        button.setPadding(ResUtil.dp2px(18), 0, ResUtil.dp2px(18), 0);
        applyEpisodeDialogPageState(button, selected, false);
        return button;
    }

    private void applyEpisodeDialogPageState(TextView button, boolean selected, boolean focused) {
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(ResUtil.dp2px(6));
        if (focused) {
            background.setColor(ThemeController.focusRingColor(this, lightTheme ? 0.10f : 0.33f));
            background.setStroke(focusRingWidthPx(), focusStroke());
            button.setTextColor(lightTheme ? colors.primary : 0xFFFFFFFF);
        } else if (selected) {
            background.setColor(lightTheme ? 0x1F20B866 : 0x332CC56F);
            background.setStroke(ResUtil.dp2px(2), colors.accent);
            button.setTextColor(colors.accent);
        } else {
            background.setColor(0x00000000);
            button.setTextColor(lightTheme ? colors.secondary : 0xFFC6D0D9);
        }
        button.setSelected(selected);
        button.setBackground(background);
    }

    private void applyEpisodeDialogIconState(ImageView icon, boolean focused) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(ResUtil.dp2px(6));
        if (focused) {
            background.setColor(ThemeController.focusRingColor(this, 0.33f));
            background.setStroke(focusRingWidthPx(), focusStroke());
        } else {
            background.setColor(0x00000000);
        }
        icon.setBackground(background);
    }

    private MaterialButton createInlineEpisodeModeButton() {
        MaterialButton button = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setMinWidth(ResUtil.dp2px(72));
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setTextSize(13f);
        button.setGravity(Gravity.CENTER);
        button.setPadding(ResUtil.dp2px(10), 0, ResUtil.dp2px(12), 0);
        button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        button.setIconPadding(ResUtil.dp2px(4));
        button.setIconSize(ResUtil.dp2px(16));
        button.setFocusable(true);
        button.setFocusableInTouchMode(false);
        button.setClickable(true);
        updateInlineEpisodeModeButton(button);
        button.setOnFocusChangeListener((view, focused) -> applyInlineEpisodeModeButtonState(button, focused));
        return button;
    }

    private void updateInlineEpisodeModeButton(MaterialButton button) {
        // 文字与图标表达当前视图状态，描述表达点击后的动作。
        button.setText(inlineEpisodeGridMode ? R.string.detail_episode_view_grid : R.string.detail_episode_view_list);
        button.setIconResource(inlineEpisodeGridMode ? R.drawable.ic_site_grid : R.drawable.ic_site_list);
        button.setContentDescription(getString(inlineEpisodeGridMode ? R.string.detail_episode_view_list_action : R.string.detail_episode_view_grid_action));
        applyInlineEpisodeModeButtonState(button, button.hasFocus());
    }

    private void applyInlineEpisodeModeButtonState(MaterialButton button, boolean focused) {
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        int text = focused ? (lightTheme ? colors.primary : 0xFFFFFFFF) : colors.primary;
        button.setTextColor(text);
        button.setIconTint(ColorStateList.valueOf(text));
        button.setBackgroundTintList(ColorStateList.valueOf(focused ? ThemeController.focusRingColor(this, lightTheme ? 0.10f : 0.33f) : colors.control));
        button.setStrokeColor(ColorStateList.valueOf(focused ? focusStroke() : colors.lineStrong));
        button.setStrokeWidth(focused ? focusRingWidthPx() : ResUtil.dp2px(1));
    }

    private void updateInlineEpisodeModeIcon(ImageView icon) {
        // 图标表达当前视图状态，描述表达点击后的动作。
        icon.setImageResource(inlineEpisodeGridMode ? R.drawable.ic_site_grid : R.drawable.ic_site_list);
        icon.setContentDescription(getString(inlineEpisodeGridMode ? R.string.detail_episode_view_list_action : R.string.detail_episode_view_grid_action));
        icon.setColorFilter(0xFFEAF2F8);
    }

    private void updateInlineEpisodeLayoutManager(RecyclerView recycler) {
        RecyclerView.LayoutManager current = recycler.getLayoutManager();
        if (inlineEpisodeGridMode) {
            int spanCount = inlineEpisodeSpanCount();
            if (current instanceof GridLayoutManager grid && grid.getSpanCount() == spanCount) return;
            recycler.setLayoutManager(new GridLayoutManager(this, spanCount));
        } else {
            if (current instanceof LinearLayoutManager linear && !(current instanceof GridLayoutManager) && linear.getOrientation() == LinearLayoutManager.VERTICAL) return;
            recycler.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false));
        }
    }

    private void updateNativeEnhancedInlineEpisodeLayoutManager(RecyclerView recycler, int spanCount) {
        RecyclerView.LayoutManager current = recycler.getLayoutManager();
        if (current instanceof GridLayoutManager grid && grid.getSpanCount() == spanCount) return;
        recycler.setLayoutManager(new GridLayoutManager(this, spanCount));
    }

    private NativeEnhancedInlineEpisodeLayout nativeEnhancedInlineEpisodeLayout() {
        int span = nativeEnhancedInlineEpisodeSpanCount();
        if (!Util.isMobile()) {
            return new NativeEnhancedInlineEpisodeLayout(span, 48, 34, 26, Gravity.CENTER, WindowManager.LayoutParams.MATCH_PARENT);
        }
        return new NativeEnhancedInlineEpisodeLayout(span, 36, 28, 24, Gravity.CENTER, WindowManager.LayoutParams.MATCH_PARENT);
    }

    private int nativeEnhancedInlineEpisodeSpanCount() {
        return TmdbEpisodeGridPolicy.nativeEnhancedSpanCount(Util.isMobile(), ResUtil.isPad(), ResUtil.isLand(this), getResources().getConfiguration().screenWidthDp);
    }

    private static class NativeEnhancedInlineEpisodeLayout {
        private final int spanCount;
        private final int paddingHorizontalDp;
        private final int paddingTopDp;
        private final int paddingBottomDp;
        private final int gravity;
        private final int windowWidth;

        private NativeEnhancedInlineEpisodeLayout(int spanCount, int paddingHorizontalDp, int paddingTopDp, int paddingBottomDp, int gravity, int windowWidth) {
            this.spanCount = spanCount;
            this.paddingHorizontalDp = paddingHorizontalDp;
            this.paddingTopDp = paddingTopDp;
            this.paddingBottomDp = paddingBottomDp;
            this.gravity = gravity;
            this.windowWidth = windowWidth;
        }

        private int spanCount() {
            return spanCount;
        }

        private int paddingHorizontal() {
            return ResUtil.dp2px(paddingHorizontalDp);
        }

        private int paddingTop() {
            return ResUtil.dp2px(paddingTopDp);
        }

        private int paddingBottom() {
            return ResUtil.dp2px(paddingBottomDp);
        }

        private int gravity() {
            return gravity;
        }

        private int windowWidth() {
            return windowWidth;
        }
    }

    private int inlineEpisodeSpanCount() {
        int width = ResUtil.getScreenWidth(this);
        if (width >= ResUtil.dp2px(1200)) return 5;
        if (width >= ResUtil.dp2px(720)) return 4;
        return 3;
    }

    /**
     * 释放被作废的取流请求留下的加载标记。
     *
     * <p>没有结果回调会再来收圈（回调要么随任务被取消而不执行，要么因请求失效直接返回），
     * 标记残留会让加载圈永久留在屏上，并让 {@link #isSamePendingInlinePlayback} 恒真、
     * 同一集无法再次起播。
     */
    private void releaseInlinePlaybackPending() {
        if (!inlinePlaybackPending) return;
        inlinePlaybackPending = false;
        inlinePlaybackPendingGeneration = 0;
        updateInlineDisplayPanel();
    }

    /** 只有置位该标记的那个请求才有权释放它，避免旧回调清掉新请求的标记。 */
    private void releaseInlinePlaybackPending(int generation) {
        if (inlinePlaybackPendingGeneration != generation) return;
        releaseInlinePlaybackPending();
    }

    private boolean isSamePendingInlinePlayback(Episode episode) {
        return inlinePlaybackPending && selectedEpisode != null && selectedEpisode.equals(episode);
    }

    private void selectInlineEpisode(Episode episode) {
        if (isSamePendingInlinePlayback(episode)) return;
        if (NovelRouter.route(this, getKeyText(), episode, vod, selectedFlag, () -> inlinePlay(episode))) return;
        inlinePlay(episode);
    }

    private void inlinePlay(Episode episode) {
        cancelPendingInlinePlayback();
        playbackSelectionTouched = true;
        selectedEpisode = episode;
        selectedSeasonNumber = seasonForEpisode(episode, selectedFlag.getEpisodes());
        resetEpisodeRange();
        renderSeasonSelection();
        fetchSeasonIfNeeded(selectedSeasonNumber);
        renderEpisodes();
        updatePlayLabel();
        onPlay();
    }

    private void toggleInlineFullscreen() {
        if (!isInlinePlayerMode()) return;
        if (inlineFullscreen) exitInlineFullscreen();
        else enterInlineFullscreen();
    }

    private void enterInlinePiP(boolean force) {
        if (!canEnterInlinePiP()) return;
        if (!force && !BackgroundPlaybackPolicy.isEnabled(PlayerSetting.getBackground())) return;
        hideInlineControls();
        hideInlineGestureOverlays();
        updateInlinePiPSource(binding.playerPanel);
        if (inlinePiP != null) inlinePiP.enter(this, player().getVideoWidth(), player().getVideoHeight(), getInlineScale(), force);
    }

    private boolean canEnterInlinePiP() {
        return canUseInlineSystemPiP() && isInlinePlayerMode() && inlineStarted && service() != null && player() != null && !player().isEmpty() && player().haveTrack(C.TRACK_TYPE_VIDEO);
    }

    private boolean canUseInlineSystemPiP() {
        return Util.isMobile() && !PiP.noPiP();
    }

    private void updateInlinePiPSource(View view) {
        if (!canUseInlineSystemPiP() || inlinePiP == null || view == null) return;
        inlinePiP.update(this, view);
    }

    private void updateInlinePiPActions(boolean playing) {
        if (!canUseInlineSystemPiP() || inlinePiP == null) return;
        inlinePiP.update(this, playing);
    }

    private void toggleInlineLock() {
        if (!Util.isMobile() || !inlineFullscreen) return;
        setLock(!isLock());
        if (inlineGestureDetector != null) inlineGestureDetector.setLock(isLock());
        if (isLock()) {
            setRequestedOrientation(PlaybackOrientation.getScreenOrientation(this));
            hideInlineGestureOverlays();
        } else if (inlineManualOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            // 解锁后回到用户选过的方向，而不是按视频形态重算，否则旋转按钮的效果会被解锁动作抹掉。
            setRequestedOrientation(inlineManualOrientation);
        } else {
            setInlineFullscreenOrientation();
        }
        showInlineControls(true, false);
    }

    private void rotateInlineFullscreen() {
        if (!Util.isMobile() || !inlineFullscreen || isLock()) return;
        touchInlineControls();
        // 方向由用户这次点击决定：先记下期望方向，再请求。随后到来的 VideoSize/STATE_READY
        // 会走 applyInlineShortDramaMode 按视频形态重算方向，没有这个标记就会把刚转过去的方向
        // 改回原方向，用户看到的就是「第一次点击完全没反应，第二次才转」。
        inlineManualOrientation = ResUtil.isLand(this) ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        setRequestedOrientation(inlineManualOrientation);
        scheduleMobileInlineSideControlMarginUpdate();
    }

    /**
     * 页面自报沉浸态：本页是否处于全屏播放。
     *
     * <p>只认本页自己的 {@code inlineFullscreen} 字段——{@code Util.isFullscreen} 在电视端
     * 恒为 true，拿它当判据会让 TV 上的插件入口永久消失。
     *
     * <p><b>电视端一律不算沉浸。</b>本页手机与电视共用，而电视上"播放页"本身就是全屏常态，
     * 把内嵌播放器算成沉浸态会让插件入口在电视上永远不可用——那是把功能拿掉，不是沉浸。
     * 手机才有"内嵌小窗 ⇄ 全屏"这个切换，隐藏的逻辑只对它成立。
     *
     * <p>画中画不算沉浸：{@code inlinePiPLayout} 与系统 PiP 下本页仍在内嵌形态与用户
     * 交互，入口该留着。PiP 判断读 {@link #inPip} 这个快照——本页 PiP 回调要先把内嵌布局
     * 翻转再重算入口，判据若现场问平台，两次取值可能落在翻转前后不同的时点。
     */
    @Override
    public boolean isImmersive() {
        if (Util.isLeanback()) return false;
        return inlineFullscreen && !inlinePiPLayout && !inPip;
    }

    /**
     * 页面形态变化后让插件入口重算一次，并把新形态广播给订阅者。
     *
     * <p>广播值取 {@link #isImmersive()} 而不是裸 {@code inlineFullscreen}：入口隐藏判据就是它，
     * 两处取不同值会让画中画期间事件报「全屏」而入口仍可见。
     */
    private void refreshPluginEntrances() {
        try {
            PluginController.get().refreshRender(this);
        } catch (Throwable ignored) {
            // 插件入口是可选增强：重算失败不该影响播放页。
        }
        if (Util.isLeanback()) return;
        try {
            PluginHostEvents.playbackFullscreen(this, isImmersive());
        } catch (Throwable ignored) {
            // 事件是可选增强：广播失败同样不该影响播放页。
        }
    }

    private void enterInlineFullscreen() {
        if (inlineFullscreen || inlinePiPLayout || isInPictureInPictureMode()) return;
        inlineFullscreen = true;
        // 屏显是否常驻跟着这个状态走，形态变化不回调 OSD，补一次立即重绘。
        if (inlineOsd != null) inlineOsd.refresh();
        // 进全屏后插件入口要整批消失：先重算再继续铺布局，避免芯片在全屏布局上闪一帧。
        refreshPluginEntrances();
        updateDetailThemeButtonVisibility();
        requestedOrientation = getRequestedOrientation();
        // 每次进全屏都重建自动方向基线，手动旋转的覆盖到此为止。
        inlineManualOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        // playerPanel 已提升到 root 层，全屏只需铺满整个 root，不做 reparent（避免 SurfaceView 销毁重建导致黑屏）。
        applyInlinePlayerFullscreenLayout();
        binding.playerPanel.setTranslationY(0f);
        binding.playerPanel.setTranslationZ(32f);
        binding.playerPanel.setVisibility(View.VISIBLE);
        binding.playerPanel.setRadius(0);
        updatePlayerPanelFocus();
        setInlineFullscreenIcon();
        boolean playing = service() != null && !player().isEmpty() && player().isPlaying();
        updateInlineButtons(playing);
        hideInlineControls();
        syncInlinePauseInfo(playing);
        updateInlineDisplayPanel();
        binding.playerPanel.requestFocus();
        Util.toggleFullscreen(this, true);
        setInlineFullscreenOrientation();
        // 手动点全屏按钮不走 applyInlineShortDramaMode（那条只在 STATE_READY 触发），
        // 这里也要按新形态重算手势，否则短剧进全屏后仍是长视频那套轴向。
        syncInlineShortDramaGesture();
        scheduleMobileInlineSideControlMarginUpdate();
    }

    private boolean shouldShowDetailFullscreenControlsOnReady() {
        // 详情直放模式:只在首次准备完成时显示控制栏,快进/后退导致的 STATE_READY 不显示
        return detailPlayerActive && !modeController.isFusionMode() && inlineFullscreen && !isLock() && !inlineFirstReady;
    }

    private void applyInlineShortDramaMode() {
        if (!isShortDramaSource()) {
            resetInlineShortDramaMode();
            return;
        }
        if (inlinePiPLayout || isInPictureInPictureMode()) return;
        if (!inlineFullscreen) enterInlineFullscreen();
        if (!shouldUseInlineShortDramaMode()) {
            resetInlineShortDramaMode();
            setInlineFullscreenOrientation();
            return;
        }
        inlineShortDramaMode = true;
        syncInlineShortDramaGesture();
        setInlineFullscreenOrientation();
        setInlineShortDramaVideoFrame(!shouldUseShortDramaPortrait());
        setInlinePreviewScale(SHORT_DRAMA_SCALE);
        hideInlineControls();
    }

    /**
     * 手势轴向跟着呈现形态走：短剧内嵌全屏时整屏上下滑切集、长按后上下滑调亮度/音量。
     * <p>
     * 判据不用 {@code inlineShortDramaMode}：切集时 startInlinePlayback 会先
     * resetInlineShortDramaMode 再等 STATE_READY 重新 apply，那段缓冲窗口里形态并没变，
     * 手势却会退回长视频那套，连滑两集时第二次落在侧边就被当成调亮度。
     * shouldUseInlineShortDramaMode 在尺寸未知时返回 true，正好覆盖这段窗口；
     * 横屏短剧不走竖屏铺满形态，也就不换手势。
     */
    private void syncInlineShortDramaGesture() {
        if (inlineGestureDetector != null) inlineGestureDetector.setShortDrama(inlineFullscreen && shouldUseInlineShortDramaMode());
    }

    private void resetInlineShortDramaMode() {
        boolean restoreScale = inlineShortDramaMode;
        inlineShortDramaMode = false;
        syncInlineShortDramaGesture();
        setInlineShortDramaVideoFrame(false);
        if (restoreScale && inlineStarted) setInlineScale(getInlineScale());
    }

    private void setInlineFullscreenOrientation() {
        if (!inlineFullscreen) return;
        if (inlineManualOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) return;
        int orientation = getInlineFullscreenOrientation();
        if (getRequestedOrientation() != orientation) setRequestedOrientation(orientation);
    }

    private int getInlineFullscreenOrientation() {
        if (shouldUseInlineShortDramaMode()) return shouldUseShortDramaPortrait() ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        boolean portrait = service() != null && !player().isEmpty() && player().isPortrait();
        return portrait ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    private boolean shouldUseInlineShortDramaMode() {
        if (!isShortDramaSource()) return false;
        if (!hasInlineVideoSize()) return true;
        return player().isPortrait();
    }

    private boolean shouldUseShortDramaPortrait() {
        return Util.isMobile() && !ResUtil.isPad();
    }

    private boolean hasInlineVideoSize() {
        return service() != null && player() != null && !player().isEmpty() && player().getVideoWidth() > 0 && player().getVideoHeight() > 0;
    }

    private void setInlineShortDramaVideoFrame(boolean enabled) {
        if (binding == null) return;
        if (!enabled) {
            setInlineVideoFrame(binding.exo, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            setInlineVideoFrame(binding.danmaku, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            return;
        }
        int width = binding.playerPanel.getWidth();
        int height = binding.playerPanel.getHeight();
        if (width <= 0 || height <= 0) {
            binding.playerPanel.post(() -> {
                if (inlineShortDramaMode && inlineFullscreen && binding != null) setInlineShortDramaVideoFrame(true);
            });
            return;
        }
        int frameWidth;
        int frameHeight;
        if (width * SHORT_DRAMA_FRAME_HEIGHT > height * SHORT_DRAMA_FRAME_WIDTH) {
            frameHeight = height;
            frameWidth = Math.max(1, height * SHORT_DRAMA_FRAME_WIDTH / SHORT_DRAMA_FRAME_HEIGHT);
        } else {
            frameWidth = width;
            frameHeight = Math.max(1, width * SHORT_DRAMA_FRAME_HEIGHT / SHORT_DRAMA_FRAME_WIDTH);
        }
        setInlineVideoFrame(binding.exo, frameWidth, frameHeight);
        setInlineVideoFrame(binding.danmaku, frameWidth, frameHeight);
    }

    private void setInlineVideoFrame(View view, int width, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height);
        params.gravity = Gravity.CENTER;
        view.setLayoutParams(params);
    }

    /**
     * playerPanel 已提升到 root 层。spacer 在 scroll 内占位，playerPanel 通过 translationY 对齐 spacer，
     * 从而视觉上跟随 scroll 滚动。监听 scroll 与 spacer 布局变化，实时同步位置。
     */
    private void setupInlinePlayerSpacerSync() {
        if (binding == null || binding.playerPanelSpacer == null) return;
        // playerPanel 常驻 root，进入页面即套用内嵌尺寸；全屏时才切换到铺满布局。
        if (!inlineFullscreen && !inlinePiPLayout) applyInlinePlayerEmbeddedLayout();
        binding.scroll.setOnScrollChangeListener((androidx.core.widget.NestedScrollView.OnScrollChangeListener)
                (v, scrollX, scrollY, oldScrollX, oldScrollY) -> syncInlinePlayerToSpacer());
        binding.playerPanelSpacer.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> syncInlinePlayerToSpacer());
    }

    /**
     * playerPanel 常驻 root(FrameLayout) 层。在内嵌模式下，我们通过 spacer 占位 + translationY 让 playerPanel
     * 视觉上跟随 scroll 滚动；全屏模式下把 LayoutParams 铺满整个 root。这样 SurfaceView 全程不被 reparent，
     * 避免 Surface 销毁重建导致的黑屏。
     */
    private void applyInlinePlayerEmbeddedLayout() {
        if (binding == null) return;
        // 融合模式上下 margin (22dp/20dp) 比普通模式 (14dp/16dp) 略大
        int topMarginDp = modeController.isFusionMode() ? 22 : 14;
        int bottomMarginDp = modeController.isFusionMode() ? 20 : 16;
        // TV 版左右贴边（margin=0），mobile 版左右留白 16dp
        int horizontalMarginDp = Util.isLeanback() ? 0 : 16;
        FrameLayout.LayoutParams params;
        ViewGroup.LayoutParams current = binding.playerPanel.getLayoutParams();
        if (current instanceof FrameLayout.LayoutParams framed) params = framed;
        else params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(252));
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.height = ResUtil.dp2px(252);
        params.gravity = Gravity.TOP | Gravity.START;
        params.setMargins(ResUtil.dp2px(horizontalMarginDp), ResUtil.dp2px(topMarginDp), ResUtil.dp2px(horizontalMarginDp), ResUtil.dp2px(bottomMarginDp));
        // XML 里的 layout_marginStart/End=16dp 在 RTL 解析时会覆盖 left/right，需显式清零
        params.setMarginStart(ResUtil.dp2px(horizontalMarginDp));
        params.setMarginEnd(ResUtil.dp2px(horizontalMarginDp));
        binding.playerPanel.setLayoutParams(params);
        // 内嵌 spacer 顶部对齐时，translationY 由 syncInlinePlayerToSpacer() 依据 spacer 位置更新
        alignInlinePlayerSpacerHeight();
        syncInlinePlayerToSpacer();
    }

    private void applyInlinePlayerFullscreenLayout() {
        if (binding == null) return;
        FrameLayout.LayoutParams params;
        ViewGroup.LayoutParams current = binding.playerPanel.getLayoutParams();
        if (current instanceof FrameLayout.LayoutParams framed) params = framed;
        else params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.height = ViewGroup.LayoutParams.MATCH_PARENT;
        params.gravity = Gravity.TOP | Gravity.START;
        params.setMargins(0, 0, 0, 0);
        // playerPanel 的 XML 用了 layout_marginStart/End=16dp，setMargins 只改 left/right，
        // RTL 解析时 start/end 会覆盖 left/right，导致全屏左右残留 16dp 黑边，需显式清零。
        params.setMarginStart(0);
        params.setMarginEnd(0);
        binding.playerPanel.setLayoutParams(params);
    }

    private void alignInlinePlayerSpacerHeight() {
        if (binding == null || binding.playerPanelSpacer == null) return;
        ViewGroup.LayoutParams sp = binding.playerPanelSpacer.getLayoutParams();
        if (sp == null) return;
        int target = ResUtil.dp2px(252);
        int topMargin = ResUtil.dp2px(modeController.isFusionMode() ? 22 : 14);
        int bottomMargin = ResUtil.dp2px(modeController.isFusionMode() ? 20 : 16);
        boolean changed = sp.height != target;
        if (sp instanceof ViewGroup.MarginLayoutParams marginParams) {
            if (marginParams.topMargin != topMargin || marginParams.bottomMargin != bottomMargin) {
                marginParams.topMargin = topMargin;
                marginParams.bottomMargin = bottomMargin;
                changed = true;
            }
        }
        if (changed) {
            sp.height = target;
            binding.playerPanelSpacer.setLayoutParams(sp);
        }
    }

    /**
     * 计算 spacer 顶端相对 root 的 y，把 playerPanel 的 translationY 对齐过去。全屏/PiP 时不同步。
     */
    private void syncInlinePlayerToSpacer() {
        if (binding == null || inlineFullscreen || inlinePiPLayout) return;
        if (binding.playerPanel.getVisibility() != View.VISIBLE) return;
        View spacer = binding.playerPanelSpacer;
        if (spacer == null || spacer.getWidth() <= 0) return;
        int[] rootLoc = new int[2];
        int[] spacerLoc = new int[2];
        int[] playerLoc = new int[2];
        binding.root.getLocationInWindow(rootLoc);
        spacer.getLocationInWindow(spacerLoc);
        binding.playerPanel.getLocationInWindow(playerLoc);
        // spacer 在 root 中的 y 坐标（考虑 scroll）
        float spacerY = spacerLoc[1] - rootLoc[1];
        // playerPanel 当前 layout 位置（不含 translationY）在 root 中的 y
        float playerLayoutY = playerLoc[1] - rootLoc[1] - binding.playerPanel.getTranslationY();
        // 需要的 translationY = spacer 位置 - player layout 位置
        float target = spacerY - playerLayoutY;
        if (Math.abs(binding.playerPanel.getTranslationY() - target) > 0.5f) {
            binding.playerPanel.setTranslationY(target);
        }
    }

    private void restoreInlineDetailScrollAfterOverlay() {
        if (binding == null || !isInlinePlayerMode()) return;
        binding.scroll.scrollTo(0, 0);
    }

    private void restoreInlinePlayerPanelAfterOverlay() {
        if (binding == null) return;
        restoreInlineDetailScrollAfterOverlay();
        setInlineVideoFrame(binding.exo, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        setInlineVideoFrame(binding.danmaku, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        binding.playerPanel.setTranslationZ(0f);
        binding.playerPanel.setVisibility(View.VISIBLE);
        setPlayerCard(lightTheme ? ThemeColors.light() : ThemeColors.dark());
        binding.playerPanel.requestLayout();
        binding.exo.requestLayout();
        View surface = binding.exo.getVideoSurfaceView();
        if (surface != null) surface.requestLayout();
        binding.danmaku.requestLayout();
        binding.scroll.requestLayout();
        setNightMode();
    }

    private void scheduleInlinePlayerPanelRestoreAfterOverlay() {
        if (binding == null) return;
        binding.playerPanel.post(() -> {
            if (binding == null) return;
            restoreInlineDetailScrollAfterOverlay();
            syncInlinePlayerToSpacer();
        });
        binding.root.postDelayed(() -> {
            if (binding == null) return;
            restoreInlineDetailScrollAfterOverlay();
            syncInlinePlayerToSpacer();
        }, 180);
    }

    private void exitInlineFullscreen() {
        if (!inlineFullscreen) return;
        boolean suppressDisplay = suppressInlineDisplayForLeanbackFusionExit();
        prepareInlinePlayerTransition();
        inlineFullscreen = false;
        // 退回小窗后屏显要立刻收掉，不能等下一拍。
        if (inlineOsd != null) inlineOsd.refresh();
        // 退全屏后把插件入口装回来。必须在 inlineFullscreen 置回 false 之后调，否则
        // attach 仍会认为处于沉浸态而继续不挂。
        refreshPluginEntrances();
        setInlineLock(false);
        // 恢复 root 层内嵌尺寸，不再 reparent
        applyInlinePlayerEmbeddedLayout();
        resetInlineShortDramaMode();
        restoreInlinePlayerPanelAfterOverlay();
        setInlineFullscreenIcon();
        boolean playing = service() != null && !player().isEmpty() && player().isPlaying();
        updateInlineButtons(playing);
        if (!suppressDisplay) updateInlineDisplayPanel();
        Util.toggleFullscreen(this, false);
        updateMobileInlineSideControlMargins();
        setRequestedOrientation(requestedOrientation);
        focusInlinePlayerPanel();
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        inlineManualOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        updateDetailThemeButtonVisibility();
    }

    private void enterInlinePiPLayout() {
        if (inlinePiPLayout || inlineFullscreen || !inlineStarted || binding == null) return;
        inlinePiPTranslationZ = binding.playerPanel.getTranslationZ();
        inlinePiPLayout = true;
        updateDetailThemeButtonVisibility();
        // Keep the original source rect so PiP exits back to the inline card.
        inlinePiPSourceFrozen = true;
        // 不再 reparent：playerPanel 常驻 root，PiP 时直接铺满
        applyInlinePlayerFullscreenLayout();
        binding.playerPanel.setTranslationY(0f);
        binding.playerPanel.setTranslationZ(32f);
        binding.playerPanel.setVisibility(View.VISIBLE);
        binding.playerPanel.setRadius(0);
        updatePlayerPanelFocus();
        hideInlineDisplayPanel();
    }

    private void exitInlinePiPLayout() {
        if (!inlinePiPLayout || binding == null) return;
        inlinePiPLayout = false;
        // 恢复 root 层内嵌尺寸，不再 reparent
        applyInlinePlayerEmbeddedLayout();
        restoreInlinePlayerPanelAfterOverlay();
        binding.playerPanel.setTranslationZ(inlinePiPTranslationZ);
        updateInlineDisplayPanel();
        focusInlinePlayerPanel();
        inlinePiPTranslationZ = 0f;
        binding.playerPanel.post(() -> {
            if (binding == null) return;
            inlinePiPSourceFrozen = false;
            updateInlinePiPSource(binding.playerPanel);
        });
        updateDetailThemeButtonVisibility();
    }

    private void scheduleMobileInlineSideControlMarginUpdate() {
        updateMobileInlineSideControlMargins();
        if (binding != null && detailControlRoot != null) detailControlView(R.id.danmaku, View.class).postDelayed(this::updateMobileInlineSideControlMargins, 350);
    }

    private void updateMobileInlineSideControlMargins() {
        if (!Util.isMobile() || detailControlRoot == null) return;
        View danmaku = detailControlView(R.id.danmaku, View.class);
        View danmakuParent = danmaku.getParent() instanceof View ? (View) danmaku.getParent() : danmaku;
        int margin = ResUtil.dp2px(inlineFullscreen && ResUtil.isLand(this) ? INLINE_SIDE_CONTROL_FULLSCREEN_MARGIN_DP : INLINE_SIDE_CONTROL_MARGIN_DP);
        setStartMargin(danmakuParent, margin);
        setEndMargin(detailControlView(R.id.right, View.class), margin);
    }

    private void setStartMargin(View view, int margin) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams marginParams)) return;
        marginParams.setMarginStart(margin);
        view.setLayoutParams(marginParams);
    }

    private void setEndMargin(View view, int margin) {
        ViewGroup.LayoutParams params = view.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams marginParams)) return;
        marginParams.setMarginEnd(margin);
        view.setLayoutParams(marginParams);
    }

    private void setInlineLock(boolean lock) {
        setLock(lock);
        if (inlineGestureDetector != null) inlineGestureDetector.setLock(lock);
    }

    private void closeDetailFullscreenPlayer() {
        saveInlineHistory();
        stopInlinePlaybackSync();
        inlinePlaybackGeneration++;
        inlinePlaybackSettled = true;
        introSkipPlayback.reset();
        subtitlePlaybackSession.stop(this);
        hideInlineControls();
        if (service() != null) {
            player().stop();
            player().clear();
        }
        binding.playerError.setVisibility(View.GONE);
        updateInlineDisplayPanel();
        hideInlineCover();
        binding.playerPanel.setVisibility(View.GONE);
        binding.playerPanelSpacer.setVisibility(View.GONE); // 同步隐藏 spacer
        inlineStarted = false;
        inlinePlaybackPending = false;
        detailPlayerFullscreenPending = false;
        detailPlayerActive = false;
        pendingInlineResult = null;
        currentInlineResult = null;
        inlinePlaybackEpisode = null;
        inlinePlaybackKey = "";
        inlinePlaybackFlag = "";
        inlinePlaybackFlagKey = "";
        useParse = false;
        updateInlineButtons(false);
        DanmakuApi.cancel();
        updatePlayLabel();
    }

    private void playAdjacentEpisode(int direction) {
        playAdjacentEpisode(direction, true);
    }

    private boolean playAdjacentEpisode(int direction, boolean notify) {
        if (selectedFlag == null || selectedEpisode == null || selectedFlag.getEpisodes() == null) return false;
        List<Episode> episodes = selectedFlag.getEpisodes();
        int index = episodes.indexOf(selectedEpisode);
        int next = index + direction;
        while (index >= 0 && next >= 0 && next < episodes.size() && isSameEpisodeSlot(selectedEpisode, episodes.get(next), episodes)) next += direction;
        if (index < 0 || next < 0 || next >= episodes.size()) {
            if (notify) Notify.show(direction > 0 ? R.string.error_play_next : R.string.error_play_prev);
            return false;
        }
        cancelPendingInlinePlayback();
        playbackSelectionTouched = true;
        selectedEpisode = episodes.get(next);
        selectedSeasonNumber = seasonForEpisode(selectedEpisode, episodes);
        resetEpisodeRange();
        renderEpisodes();
        onPlay();
        return true;
    }

    private boolean isSameEpisodeSlot(Episode left, Episode right, List<Episode> episodes) {
        EpisodePosition leftPosition = episodePosition(left, episodes);
        EpisodePosition rightPosition = episodePosition(right, episodes);
        return leftPosition.number() > 0
                && leftPosition.number() == rightPosition.number()
                && leftPosition.season() == rightPosition.season();
    }

    private void checkInlineNext() {
        checkInlineNext(true);
    }

    private void checkInlineNext(boolean notify) {
        advanceInlineEpisode(notify);
    }

    /** @return 是否真的切走了。末集/倒序首集切不动，调用方据此决定要不要提示「进入下一集」。 */
    private boolean advanceInlineEpisode(boolean notify) {
        return history != null && history.isRevPlay() ? onInlinePrev(notify) : onInlineNext(notify);
    }

    private void checkInlinePrev() {
        if (history != null && history.isRevPlay()) onInlineNext(true);
        else onInlinePrev(true);
    }

    private boolean onInlineNext(boolean notify) {
        if (playAdjacentEpisode(1, false)) return true;
        if (notify) Notify.show(history != null && history.isRevPlay() ? R.string.error_play_prev : R.string.error_play_next);
        return false;
    }

    private boolean onInlinePrev(boolean notify) {
        if (playAdjacentEpisode(-1, false)) return true;
        if (notify) Notify.show(history != null && history.isRevPlay() ? R.string.error_play_next : R.string.error_play_prev);
        return false;
    }

    private void checkInlineEnded(boolean notify) {
        // 先归零本集进度再切下一集：顺序反了之后 history 已经是下一集。
        resetInlineFinishedProgress();
        checkInlineNext(notify);
    }

    /**
     * 本集播完（自然结束或快进越过片尾）时清掉这一集的进度。
     *
     * <p>位置缓存留着「已越过片尾」的位置时，切回上一集会一开播就又满足片尾判据、
     * 立刻自动跳下一集，只能删历史才能再进去。只在有多集可切时处理。
     */
    private void resetInlineFinishedProgress() {
        if (history == null || selectedFlag == null) return;
        if (selectedFlag.getEpisodes().size() < 2) return;
        String cacheKey = currentInlineHistoryCacheKey();
        if (!TextUtils.isEmpty(cacheKey) && !skipEpisodePositionCache()) {
            EpisodePositionCache.get().put(getKeyText(), getIdText(), selectedFlag.getFlag(), cacheKey, 0, history.getDuration());
            Task.execute(() -> EpisodePositionCache.get().save());
        }
        history.setPosition(0);
        if (!Setting.isIncognito() && history.canSave()) {
            History snapshot = history.copy();
            Task.execute(snapshot::save);
        }
        if (SpiderDebug.isEnabled()) SpiderDebug.log("playback-ending", "action=reset-inline episode=%s", cacheKey);
    }

    private MediaMetadata buildMetadata() {
        String title = playbackHistoryName();
        String episode = selectedEpisode != null ? historyEpisodeTitle(selectedEpisode) : "";
        String artist = TextUtils.isEmpty(episode) || title.equals(episode) ? "" : episode;
        return new MediaMetadata.Builder().setTitle(title).setArtist(artist).setArtworkUri(android.net.Uri.parse(playbackHistoryPic())).build();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (binding != null && isInlineControlsVisible()) touchInlineControls();
        return super.dispatchTouchEvent(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (binding != null && KeyUtil.isActionUp(event) && KeyUtil.isBackKey(event) && binding.lutQuick.hideIfVisible()) return true;
        if (binding != null && isVisible(binding.lutQuick)) return dispatchInlineLutQuickKey(event);
        if (handleInlineFullscreenHiddenKey(event)) return true;
        if (handleDetailEpisodeNavigationKey(event)) return true;
        if (handleInlineKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private boolean handleDetailEpisodeNavigationKey(KeyEvent event) {
        if (binding == null || event == null || !isDetailEpisodeNavigationKey(event)) return false;
        View focus = getCurrentFocus();
        if (focus == null) return false;
        if (isFocusInside(focus, binding.flagScroll)) return onDetailFlagKey(event.getKeyCode(), event);
        if (isEpisodeToolButton(focus)) return onDetailEpisodeToolKey(focus, event.getKeyCode(), event);
        if (isFocusInside(focus, binding.episodeRangeScroll)) return onDetailEpisodeRangeKey(focus, event.getKeyCode(), event);
        if (isFocusInside(focus, binding.episodeContainer)) return onDetailEpisodeContainerKey(focus, event);
        if (navigateMetadataComments(focus, event)) return true;
        RecyclerView tmdbRow = detailTmdbRecyclerContainingFocus(focus);
        if (tmdbRow != null) return onDetailTmdbRowKey(tmdbRow, focus, event);
        if (isFocusInside(focus, binding.headerBar)) return onDetailHorizontalButtonGroupKey(binding.headerBar, null, focus, event);
        if (isFocusInside(focus, binding.fusionActions)) return onDetailHorizontalButtonGroupKey(binding.fusionActions, null, focus, event);
        if (isFocusInside(focus, binding.detailActions)) return onDetailHorizontalButtonGroupKey(binding.detailActions, null, focus, event);
        if (isFocusInside(focus, binding.seasonContainer)) return onDetailSeasonKey(focus, event);
        if (isFocusInside(focus, binding.externalLinksContainer)) return onDetailExternalLinksKey(focus, event);
        return false;
    }

    private boolean isDetailEpisodeNavigationKey(KeyEvent event) {
        return KeyUtil.isUpKey(event) || KeyUtil.isDownKey(event) || KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event);
    }

    private boolean onDetailHorizontalButtonGroupKey(ViewGroup group, @Nullable HorizontalScrollView scroll, View focus, KeyEvent event) {
        if (!KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        int nextId = KeyUtil.isLeftKey(event) ? focus.getNextFocusLeftId() : focus.getNextFocusRightId();
        View target = nextId == View.NO_ID ? null : focus.getRootView().findViewById(nextId);
        target = horizontalFocusTarget(group, focus, KeyUtil.isLeftKey(event));
        if (target == null) return true;
        scrollDetailChildIntoViewNow(target, 12);
        target.requestFocus(KeyUtil.isLeftKey(event) ? View.FOCUS_LEFT : View.FOCUS_RIGHT);
        scrollHorizontalChildIntoView(scroll, target);
        return true;
    }

    private boolean onDetailExternalLinksKey(View focus, KeyEvent event) {
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event) && !KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        if (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event)) return true;
        if (KeyUtil.isUpKey(event) && detailFocusableIndex(binding.externalLinksContainer, focus) == 0) {
            if (focusLastVisibleTmdbRow()) return true;
            return false;
        }
        return moveDetailFocusVertically(binding.externalLinksContainer, focus, KeyUtil.isUpKey(event));
    }

    private View horizontalFocusTarget(ViewGroup group, View focus, boolean left) {
        if (group == null || focus == null) return null;
        List<View> focusables = new ArrayList<>();
        collectDetailFocusableViews(group, focusables);
        View current = focusedDetailView(focusables, focus);
        if (current == null) return null;
        Rect currentRect = rectInAncestor(group, current);
        View best = null;
        int bestDistance = Integer.MAX_VALUE;
        int currentCenter = currentRect.centerX();
        for (View candidate : focusables) {
            if (candidate == current) continue;
            Rect rect = rectInAncestor(group, candidate);
            if (!isSameVisualRow(currentRect, rect)) continue;
            int delta = rect.centerX() - currentCenter;
            if (left ? delta >= 0 : delta <= 0) continue;
            int distance = Math.abs(delta);
            if (distance >= bestDistance) continue;
            bestDistance = distance;
            best = candidate;
        }
        return best;
    }

    private boolean moveDetailFocusVertically(ViewGroup group, View focus, boolean up) {
        int index = detailFocusableIndex(group, focus);
        List<View> focusables = new ArrayList<>();
        collectDetailFocusableViews(group, focusables);
        int targetIndex = index + (up ? -1 : 1);
        if (index < 0 || targetIndex < 0 || targetIndex >= focusables.size()) return true;
        View target = focusables.get(targetIndex);
        scrollDetailChildIntoViewNow(target, 12);
        target.requestFocus(up ? View.FOCUS_UP : View.FOCUS_DOWN);
        return true;
    }

    private int detailFocusableIndex(ViewGroup group, View focus) {
        if (group == null || focus == null) return -1;
        List<View> focusables = new ArrayList<>();
        collectDetailFocusableViews(group, focusables);
        View current = focusedDetailView(focusables, focus);
        return current == null ? -1 : focusables.indexOf(current);
    }

    private void collectDetailFocusableViews(View view, List<View> focusables) {
        if (view == null || view.getVisibility() != View.VISIBLE || !view.isShown() || !view.isEnabled()) return;
        if (view.isFocusable()) {
            focusables.add(view);
            return;
        }
        if (!(view instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) collectDetailFocusableViews(group.getChildAt(i), focusables);
    }

    @Nullable
    private View focusedDetailView(List<View> focusables, View focus) {
        for (View candidate : focusables) {
            if (candidate == focus || isFocusInside(focus, candidate)) return candidate;
        }
        return null;
    }

    private Rect rectInAncestor(ViewGroup ancestor, View child) {
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        ancestor.offsetDescendantRectToMyCoords(child, rect);
        return rect;
    }

    private boolean isSameVisualRow(Rect first, Rect second) {
        return first.bottom > second.top && second.bottom > first.top;
    }

    private void scrollHorizontalChildIntoView(@Nullable HorizontalScrollView scroll, View child) {
        if (scroll == null || child == null || scroll.getWidth() <= 0) return;
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        scroll.offsetDescendantRectToMyCoords(child, rect);
        int padding = ResUtil.dp2px(12);
        int currentX = scroll.getScrollX();
        int left = currentX + padding;
        int right = currentX + scroll.getWidth() - padding;
        int targetX = currentX;
        if (rect.left < left) targetX += rect.left - left;
        else if (rect.right > right) targetX += rect.right - right;
        if (targetX == currentX) return;
        scroll.smoothScrollTo(Math.max(0, targetX), 0);
    }

    private boolean navigateMetadataComments(View focus, KeyEvent event) {
        if (Util.isMobile() || !binding.metadataCommentsSection.isShown()) return false;
        boolean up = KeyUtil.isUpKey(event);
        if (!up && !KeyUtil.isDownKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return false;
        if (isFocusInside(focus, binding.metadataCommentsSection)) {
            int next = up ? focus.getNextFocusUpId() : focus.getNextFocusDownId();
            if (next != View.NO_ID) {
                View target = binding.metadataCommentsSection.findViewById(next);
                if (target == null || !target.isShown()) return false;
                if (!binding.metadataCommentsSection.handlesContextualFocus(target)) scrollDetailChildIntoViewNow(target, 12);
                return target.requestFocus();
            }
            return focusTmdbRecycler(adjacentMetadataCommentsRow(up));
        }
        RecyclerView neighbor = adjacentMetadataCommentsRow(!up);
        return neighbor != null && isFocusInside(focus, neighbor) && focusMetadataComments();
    }

    private RecyclerView adjacentMetadataCommentsRow(boolean above) {
        List<RecyclerView> rows = above
                ? List.of(binding.creatorList, binding.castList, binding.relatedVideoList, binding.posterList, binding.episodePhotoList)
                : List.of(binding.relatedList, binding.personalTmdbList, binding.personalDoubanList, binding.personalAiList);
        for (RecyclerView row : rows) {
            if (row.isShown() && row.getAdapter() != null && row.getAdapter().getItemCount() > 0) return row;
        }
        return null;
    }

    private RecyclerView detailTmdbRecyclerContainingFocus(View focus) {
        if (isFocusInside(focus, binding.episodePhotoList)) return binding.episodePhotoList;
        if (isFocusInside(focus, binding.castList)) return binding.castList;
        if (isFocusInside(focus, binding.creatorList)) return binding.creatorList;
        if (isFocusInside(focus, binding.relatedList)) return binding.relatedList;
        if (isFocusInside(focus, binding.personalTmdbList)) return binding.personalTmdbList;
        if (isFocusInside(focus, binding.personalDoubanList)) return binding.personalDoubanList;
        if (isFocusInside(focus, binding.personalAiList)) return binding.personalAiList;
        return null;
    }

    private boolean onDetailTmdbRowKey(RecyclerView recycler, View focus, KeyEvent event) {
        if (!KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        RecyclerView.ViewHolder holder = recycler.findContainingViewHolder(focus);
        if (adapter == null || holder == null) return true;
        int position = holder.getBindingAdapterPosition();
        if (position == RecyclerView.NO_POSITION) return true;
        int target = KeyUtil.isLeftKey(event) ? position - 1 : position + 1;
        if (target < 0 || target >= adapter.getItemCount()) return true;
        focusTmdbRecyclerItem(recycler, target);
        return true;
    }

    private boolean focusTmdbRecyclerItem(RecyclerView recycler, int position) {
        if (binding == null || recycler == null || recycler.getVisibility() != View.VISIBLE) return false;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        if (adapter == null || adapter.getItemCount() == 0) return false;
        int target = Math.max(0, Math.min(position, adapter.getItemCount() - 1));
        return focusTmdbRecyclerItem(recycler, target, 0);
    }

    private boolean focusTmdbRecyclerItem(RecyclerView recycler, int target, int attempt) {
        if (binding == null || recycler == null || recycler.getVisibility() != View.VISIBLE) return false;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        if (adapter == null || adapter.getItemCount() == 0) return false;
        int boundedTarget = Math.max(0, Math.min(target, adapter.getItemCount() - 1));
        if (recycler.isComputingLayout()) {
            if (attempt >= 6) return true;
            recycler.postOnAnimation(() -> focusTmdbRecyclerItem(recycler, boundedTarget, attempt + 1));
            return true;
        }
        recycler.stopScroll();
        RecyclerView.ViewHolder visibleHolder = recycler.findViewHolderForAdapterPosition(boundedTarget);
        if (visibleHolder != null) {
            boolean requested = visibleHolder.itemView.requestFocus();
            if (!requested) requested = visibleHolder.itemView.requestFocusFromTouch();
            if (requested && getCurrentFocus() == visibleHolder.itemView) return true;
            if (attempt >= 6) return true;
            recycler.postOnAnimation(() -> focusTmdbRecyclerItem(recycler, boundedTarget, attempt + 1));
            return true;
        }
        if (attempt == 0) recycler.scrollToPosition(boundedTarget);
        if (attempt >= 6) return true;
        recycler.postOnAnimation(() -> focusTmdbRecyclerItem(recycler, boundedTarget, attempt + 1));
        return true;
    }

    private boolean onDetailEpisodeContainerKey(View focus, KeyEvent event) {
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event) && !KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) {
            pendingDetailEpisodeTarget = RecyclerView.NO_POSITION;
            return true;
        }
        RecyclerView.ViewHolder holder = binding.episodeContainer.findContainingViewHolder(focus);
        if (holder == null) return true;
        int position = holder.getBindingAdapterPosition();
        if (position == RecyclerView.NO_POSITION) return true;
        if (event.getRepeatCount() == 0) pendingDetailEpisodeTarget = RecyclerView.NO_POSITION;
        return moveDetailEpisodeFocus(TmdbEpisodeGridPolicy.holdBasePosition(position, pendingDetailEpisodeTarget), event);
    }

    private boolean isFocusInside(View focus, View parent) {
        for (View current = focus; current != null; ) {
            if (current == parent) return true;
            Object next = current.getParent();
            current = next instanceof View ? (View) next : null;
        }
        return false;
    }

    private boolean handleInlineKey(KeyEvent event) {
        if (!isInlinePlayerMode()) return false;
        if (KeyUtil.isBackKey(event) && binding.gestureSeek.getVisibility() == View.VISIBLE) {
            if (KeyUtil.isActionUp(event)) hideInlineGestureOverlays();
            return true;
        }
        if (KeyUtil.isBackKey(event) && isLock() && inlineFullscreen) {
            if (KeyUtil.isActionUp(event)) showInlineControls(true, false);
            return true;
        }
        if (KeyUtil.isBackKey(event) && isInlineControlsVisible()) {
            if (KeyUtil.isActionUp(event)) hideInlineControls();
            return true;
        }
        if (KeyUtil.isBackKey(event) && Util.isLeanback() && inlineFullscreen) {
            if (KeyUtil.isActionUp(event)) backFromInlineFullscreen();
            return true;
        }
        if (isInlineControlsVisible()) {
            setInlineHideCallback();
            if (handleInlineControlFocusKey(event)) return true;
            rememberInlineControlFocus();
        }
        if (handleInlineSeekKey(event)) return true;
        if (KeyUtil.isMenuKey(event) && (inlineFullscreen || isInlineControlsVisible())) {
            int menuKey = Setting.getFullscreenMenuKey();
            if (isInlineControlsVisible()) hideInlineControls();
            else if (menuKey == Setting.FULLSCREEN_MENU_KEY_EPISODES) showInlineEpisodes();
            else if (menuKey == Setting.FULLSCREEN_MENU_KEY_NEXT_EPISODE) checkInlineNext();
            else showInlineControls(true);
            return true;
        }
        if (!inlineFullscreen || isInlineControlsVisible()) return false;
        if (isLock()) {
            if (KeyUtil.isActionUp(event)) showInlineControls(true, false);
            return true;
        }
        if (KeyUtil.isEnterKey(event)) {
            if (KeyUtil.isActionUp(event)) {
                if (Util.isLeanback()) toggleInlinePlayback();
                else showInlineControls(true);
            }
            return true;
        }
        if (!inlineStarted || service() == null || player() == null || player().isEmpty()) return false;
        if (event.isLongPress() && KeyUtil.isUpKey(event)) {
            onSpeedUp();
            inlineKeySpeedChanging = true;
            return true;
        }
        if (!KeyUtil.isActionUp(event)) return false;
        if (KeyUtil.isUpKey(event)) {
            if (inlineKeySpeedChanging) onSpeedEnd();
            else showInlineControls(true);
            inlineKeySpeedChanging = false;
            return true;
        }
        if (KeyUtil.isDownKey(event)) {
            showInlineControls(true);
            return true;
        }
        return false;
    }

    private boolean handleInlineFullscreenHiddenKey(KeyEvent event) {
        if (!isInlineFullscreenHiddenPlaybackKey(event)) return false;
        if (handleInlineKey(event)) return true;
        return true;
    }

    private boolean isInlineFullscreenHiddenPlaybackKey(KeyEvent event) {
        if (event == null || !isInlinePlayerMode() || !inlineFullscreen || isInlineControlsVisible()) return false;
        return KeyUtil.isEnterKey(event) || KeyUtil.isUpKey(event) || KeyUtil.isDownKey(event) || KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event);
    }

    private boolean handleInlineControlFocusKey(KeyEvent event) {
        return PlayerControlFocusHelper.handleKey(inlineControlsView(), getInlineControlFocus(), event);
    }

    private boolean handleInlineSeekKey(KeyEvent event) {
        if (!canInlineKeySeek(event)) return false;
        if (KeyUtil.isActionDown(event)) {
            inlineKeySeekTime += KeyUtil.isSeekBackKey(event) ? -Constant.INTERVAL_SEEK : Constant.INTERVAL_SEEK;
            onSeeking(inlineKeySeekTime);
            return true;
        }
        if (KeyUtil.isActionUp(event)) {
            if (inlineKeySeekTime == 0) inlineKeySeekTime = KeyUtil.isSeekBackKey(event) ? -Constant.INTERVAL_SEEK : Constant.INTERVAL_SEEK;
            App.post(inlineKeySeekEnd, 250);
            return true;
        }
        return true;
    }

    private boolean canInlineKeySeek(KeyEvent event) {
        if (!canInlineSeek() || !isInlineSeekKey(event)) return false;
        if (isInlineMediaSeekKey(event)) return true;
        if (isInlineControlsVisible()) return false;
        if (inlineFullscreen) return true;
        View focus = getCurrentFocus();
        return focus == binding.playerPanel || (inlineFullscreen && (focus == null || isFocusInside(focus, binding.playerPanel)));
    }

    private boolean canInlineSeek() {
        return isInlinePlayerMode() && inlineStarted && service() != null && controller() != null && player() != null && !player().isEmpty();
    }

    private boolean isInlineSeekKey(KeyEvent event) {
        return KeyUtil.isSeekBackKey(event) || KeyUtil.isSeekForwardKey(event);
    }

    private boolean isInlineMediaSeekKey(KeyEvent event) {
        return event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_REWIND || event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
    }

    private void onInlineKeySeekEnd() {
        long time = inlineKeySeekTime;
        inlineKeySeekTime = 0;
        onSeekEnd(time);
        hideInlineGestureOverlays();
    }

    /**
     * 播放失败回退（软解后切核心）在引擎侧换内核/解码后只发 onPlayerRebuild，
     * 不走 onPrepare，内嵌播放器的内核与解码标签必须在这里补刷，否则会一直停在起播时的值。
     *
     * 必须放在 onPrepare 之前：TmdbDetailActivityLayoutTest 用
     * [onPrepare, getInlineResumePosition) 的源码切片断言 onPrepare 的内容，
     * 插在两者之间会把本方法并进那段切片里。
     */
    @Override
    protected void onPlayerRebuilt() {
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner()) return;
        updateInlineButtons(service() != null && !player().isEmpty() && player().isPlaying());
        refreshInlineControlDialog();
    }

    /**
     * 内嵌设置弹窗只在 initView 时从宿主抄一次标签，回退期间开着弹窗就会一直显示旧的内核/解码。
     * 弹窗在 mobile flavor 里，main 源集只能反射调用，与 showInlineControlDialog 保持一致。
     */
    private void refreshInlineControlDialog() {
        try {
            Class<?> dialogClass = Class.forName("com.fongmi.android.tv.ui.dialog.ControlDialog");
            for (androidx.fragment.app.Fragment fragment : getSupportFragmentManager().getFragments()) {
                if (dialogClass.isInstance(fragment)) dialogClass.getMethod("setPlayer").invoke(fragment);
            }
        } catch (Throwable e) {
            // 只是标签刷新，失败不该影响播放；但要留痕，否则将来 setPlayer 抛异常会被永久静默成"标签不刷新"。
            SpiderDebug.log("tmdb-inline", "refresh control dialog failed errorType=%s", e.getClass().getSimpleName());
        }
    }

    @Override
    protected void onPrepare() {
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner()) return;
        setInlineScale(getInlineScale());
        prepareInlineStartPosition();
        if (history != null && service() != null && !player().isEmpty()) setInlineSpeed(getInlinePlaybackSpeed());
    }

    private long getInlineResumePosition() {
        if (history == null) return C.TIME_UNSET;
        return Math.max(history.getOpening(), history.getPosition());
    }

    /**
     * 与 mobile/leanback 两条链路对齐：进度已贴近片尾时视为该集看完，重置为从头开始，
     * 否则续播会把用户直接送到结尾并立刻触发下一集。
     *
     * 只能在真正准备起播时调用一次。不可并入 getInlineResumePosition()——后者经
     * getInlineStartPosition() 被 onTimeChanged 每秒调用（见 canUpdateProgress），
     * 在查询路径上重置进度并写库会造成反复清进度和重复 IO。
     */
    private void resetInlineHistoryIfNearEnding() {
        if (history == null || !history.isNearEnding()) return;
        SpiderDebug.log("tmdb-inline", "reset near-end history position=%d duration=%d key=%s", history.getPosition(), history.getDuration(), getHistoryKey());
        history.resetPlaybackPosition();
        if (!Setting.isIncognito()) {
            history.markSynced();
            History snapshot = history.copy();
            HistoryWriteQueue.execute(() -> snapshot.saveSnapshot(false));
        }
    }

    private long getInlineStartPosition() {
        return inlineStartPosition != C.TIME_UNSET ? inlineStartPosition : getInlineResumePosition();
    }

    private void prepareInlineStartPosition() {
        long position = getInlineStartPosition();
        if (position > 0) introSkipPlayback.setResumePosition(position);
        if (position > 0 && service() != null && player() != null && !player().isEmpty()) player().seekTo(position);
    }

    /** @return 本次是否真的下发了续播 seek——落点还没生效前不能让自动跳过介入。 */
    private boolean applyInlineStartPosition() {
        if (inlineStartPositionApplied || history == null || controller() == null) return false;
        long position = getInlineStartPosition();
        inlineStartPositionApplied = true;
        if (position <= 0) return false;
        introSkipPlayback.setResumePosition(position);
        controller().seekTo(position);
        return true;
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        if (inlineStarted && currentInlineResult != null) {
            saveInlineHistory();
            inlinePlaybackReconnectPending = true;
        }
        super.onServiceDisconnected(name);
    }

    @Override
    protected void onServiceConnected() {
        ensureInlineDanmakuController();
        restoreInlinePlaybackIfNeeded();
        startPendingInlinePlayer();
    }

    @Override
    protected void onControllerConnected() {
        restoreInlinePlaybackIfNeeded();
        startPendingInlinePlayer();
    }

    private void startPendingInlinePlayer() {
        if (pendingInlineResult == null || service() == null || controller() == null) return;
        startInlinePlayer(pendingInlineResult);
    }

    private void restoreInlinePlaybackIfNeeded() {
        if (!inlinePlaybackReconnectPending || service() == null || controller() == null || player() == null) return;
        inlinePlaybackReconnectPending = false;
        if (currentInlineResult != null && player().isEmpty()) {
            startInlinePlayer(currentInlineResult, getInlineResumePosition());
        }
    }

    private void ensureInlineDanmakuController() {
        if (service() == null || inlineControlController == null) return;
        player().setDanmakuController(binding.exo.getDanmakuController());
        inlineControlController.applyDanmakuSetting();
    }

    private void recordInlinePlayHealth(boolean success, String error) {
        if (inlinePlayHealthRecorded) return;
        inlinePlayHealthRecorded = true;
        SiteHealthStore.recordPlay(TextUtils.isEmpty(inlinePlayHealthKey) ? getKeyText() : inlinePlayHealthKey, success, error);
    }

    @Override
    protected void onFirstFrameRendered() {
        recordInlinePlayHealth(true, "");
        // 真有视频画面了：解除浏览形态的 autoEnter 压制（图集/小说接管时 stopInlinePlayerForReload 压制过）
        if (inlinePiP != null) inlinePiP.setAutoEnterEnabled(this, canEnterInlinePiP());
        if (!detailPlayerFullscreenPending || !modeController.isPlayerMode() || !inlineStarted || !isOwner()) return;
        revealDetailPlayerFullscreen();
    }

    @Override
    protected void onPlayingChanged(boolean isPlaying) {
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner()) return;
        syncInlinePauseInfo(isPlaying);
        // 播放状态一变就按「当前是否真有视频」重算 autoEnter：参数更新路径（update(view/play)）
        // 只在未压制时才允许写 true，所以压制/解除的结论必须在这里先给出。
        if (inlinePiP != null) inlinePiP.setAutoEnterEnabled(this, canEnterInlinePiP());
        updateInlinePiPActions(isPlaying);
        updateInlineButtons(isPlaying);
        updateInlineDisplayPanel();
    }

    @Override
    public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        super.onPlayWhenReadyChanged(playWhenReady, reason);
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner()) return;
        syncInlinePauseInfo(playWhenReady);
        updateInlineDisplayPanel();
    }

    @Override
    protected void onSizeChanged(VideoSize size) {
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner()) return;
        updateInlineButtons(service() != null && !player().isEmpty() && player().isPlaying());
        updateInlineDisplayPanel();
        applyResizeMode(getInlineScale());
        if (inlineStarted && (isShortDramaSource() || inlineShortDramaMode)) applyInlineShortDramaMode();
    }

    @Override
    protected void onStateChanged(int state) {
        if (!isInlinePlayerMode()) return;
        if (state == Player.STATE_READY) {
            // 新集媒体真正就绪：此后播放器读数才属于本集，进度写入重新放行。
            inlinePlayerMediaReady = true;
            hideInlineControls();
            player().reset();
            boolean pendingResumeSeekApplied = applyInlineStartPosition();
            updateInlineButtons(player().isPlaying());
            applyInlineShortDramaMode();
            requestIntroSkipPlan();
            if (!pendingResumeSeekApplied) applyAutoIntroSkip();
            if (shouldShowDetailFullscreenControlsOnReady()) {
                inlineFirstReady = true;  // 标记已显示过控制栏
                showInlineControls(true, false);
            }
            syncInlinePauseInfo(player().isPlaying());
        }
        if (state == Player.STATE_ENDED) checkInlineEnded(true);
        updateInlineDisplayPanel();
    }

    @Override
    protected void onTracksChanged() {
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner()) return;
        updateInlineButtons(service() != null && !player().isEmpty() && player().isPlaying());
        updateInlineDisplayPanel();
        // 轨道要等新引擎 prepare 完才回来，重建那一刻宿主的音轨/字幕按钮是 GONE，
        // 弹窗抄到的是这个中间态，必须在轨道就绪后再抄一次。
        refreshInlineControlDialog();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        scheduleMobileInlineSideControlMarginUpdate();
        if (!inlineFullscreen) updateEpisodeLayoutForCurrentItems();
        if (inlineStarted) applyResizeMode(getInlineScale());
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        enterInlinePiP(false);
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, @NonNull Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        inPip = isInPictureInPictureMode;
        updateDetailThemeButtonVisibility();
        if (!isInlinePlayerMode()) {
            // 非内嵌形态没有布局翻转，判据只随 inPip 变：这里算一次即可。
            refreshPluginEntrances();
            return;
        }
        if (isInPictureInPictureMode) {
            hideInlineControls();
            hideInlineGestureOverlays();
            // 内嵌卡片状态进入 PiP（含 Android 12+ autoEnter / 手势回桌面）必须铺满窗口，
            // 否则小窗里显示的是整页缩放（卡片圆角、描边、背景图都露出来）。全屏时布局已铺满，enterInlinePiPLayout 内部自带 guard。
            enterInlinePiPLayout();
            // 布局翻转之后才重算：isImmersive() 读 inlinePiPLayout，早算会拿到旧形态。
            refreshPluginEntrances();
            return;
        }
        exitInlinePiPLayout();
        // 同上：先把内嵌布局还回去，再让插件入口按终态重算。
        refreshPluginEntrances();
        updateInlineButtons(service() != null && player() != null && !player().isEmpty() && player().isPlaying());
        updateInlineDisplayPanel();
        updateDetailThemeButtonVisibility();
        App.post(this::finishIfInlinePipClosed, 0);
    }

    private void finishIfInlinePipClosed() {
        boolean atLeastStarted = getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
        if (!PipExitDecision.shouldFinishAfterPipExit(atLeastStarted, isFinishing(), isDestroyed())) return;
        saveInlineHistory();
        stopInlinePlaybackSync();
        inlineStarted = false;
        finishPlayback();
    }

    @Override
    protected boolean onSourceHttpError(int statusCode, String msg) {
        if (!isInlinePlayerMode() || !isOwner() || !isCurrentInlinePlayback(selectedEpisode)) return false;
        String episodeUrl = selectedEpisode.getUrl();
        if (!WebHomeInlineVodStore.shouldRefreshYoutubeEpisode(getKeyText(), episodeUrl, statusCode, inlineHttpRefreshAttempted)) return false;
        String failedUrl = currentInlineResult.getUrl() == null ? "" : currentInlineResult.getUrl().v();
        if (!WebHomeInlineVodStore.invalidateResolvedEpisode(episodeUrl)) return false;
        long position = player() == null ? C.TIME_UNSET : player().getPosition();
        inlineHttpRefreshAttempted = true;
        String status = String.valueOf(statusCode);
        String failureMessage = TextUtils.isEmpty(msg) ? "HTTP " + status : msg.contains(status) ? msg : msg + " (" + status + ")";
        SpiderDebug.log("webhome-inline", "http refresh start status=%d position=%d id=%s", statusCode, position, episodeUrl);
        playInline(position, failedUrl, failureMessage);
        return true;
    }

    @Override
    protected void onError(String msg) {
        if (isOriginSession()) { showOriginError(msg); return; }
        recordInlinePlayHealth(false, msg);
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner()) return;
        showInlineError(msg);
    }

    @Override
    public void onSubtitleClick() {
        SubtitleDialog.create().view(binding.exo.getSubtitleView()).player(player()).search(this::showSubtitleSearch).show(this);
    }

    private void showSubtitleSearch() {
        SubtitleSearchDialog.create().player(player()).show(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode == RESULT_OK && requestCode == 1001) PlayerHelper.onExternalResult(data, service()::dispatchNext, controller()::seekTo);
    }

    /**
     * 猫源开了内嵌设置页：这次点击的本意就是开网页，本页立刻退场。
     *
     * <p>不能等 detail 结果再判定——那份结果还要等 TMDB 富集，主线程也可能被播放服务启动堵住，
     * 这段时间里从内嵌页按返回就会落回本页（空白详情页）。用请求时刻和本次取详情的起始时间比，
     * 确认是自己触发的才退。
     */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCatWebEvent(com.fongmi.android.tv.event.CatWebEvent event) {
        if (!event.after(detailLoadStart)) return;
        SpiderDebug.log("tmdb-detail-flow", "yield to cat webview (event) key=%s id=%s", getKeyText(), getIdText());
        finish();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (!inlineStarted || service() == null || player() == null || player().isEmpty() || !isOwner()) return;
        if (event.getType() == RefreshEvent.Type.DANMAKU) {
            player().setDanmaku(Danmaku.from(event.getPath()));
            refreshInlineDanmakuButtons();
        } else if (event.getType() == RefreshEvent.Type.SUBTITLE) {
            player().setSub(Sub.from(event.getPath()));
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (!event.isVod() || isFinishing() || isDestroyed()) return;
        tmdbConfig = TmdbConfig.effectiveCurrent();
        tmdbCredentialScope = SubscriptionTmdbCredentialStore.currentScope();
        loadContent(null);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) flushPendingManualTmdbEpisodeRebind();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshManualEpisodeMatches();
        // PluginEpisodeContext 是全局单槽：播放页发布后本页的快照已被覆盖，而返回本页
        // 不触发任何重新装载。不在这里认领，用户走过一次「详情页 → 播放页 → 返回详情页」，
        // 本页的插件 chip 此后永远读不到剧集上下文。
        restoreOriginAfterExternalPlayback();
        republishPluginEpisodeContext();
        refreshSelectionAfterExternalPlayback();
        if (vod != null && binding.loading.getVisibility() != View.VISIBLE) revealDefaultPlaybackLoadingPage();
        scheduleBackdropSlide(BACKDROP_SLIDE_DELAY_MS);
    }

    private void restoreOriginAfterExternalPlayback() {
        if (!originPlaybackHandoff) return;
        com.fongmi.android.tv.playback.origin.OriginSessionClient held = PlaybackService.originLease();
        if (held != null && !held.isClosed()) return;
        originPlaybackHandoff = false;
        History resumed = OriginHistoryPlayback.restore(getIntent());
        if (resumed == null) {
            Notify.show(R.string.history_record_missing);
            finish();
            return;
        }
        history = resumed;
        OriginHistoryPlayback.putExtras(getIntent(), resumed);
        getIntent().putExtra(EXTRA_RESUME_HISTORY_CID, resumed.getCid());
        getIntent().putExtra(EXTRA_RESUME_HISTORY_KEY, HistoryResumePayload.encode(resumed));
        putIntentPlaybackSelection(getIntent(), resumed.getVodFlag(), resumed.getSourceBindingKey(), resumed.getVodRemarks(), resumed.getEpisodeUrl());
        mOrigin = null;
        origin();
    }

    private void refreshSelectionAfterExternalPlayback() {
        if (OriginHistoryPlayback.hasPayload(getIntent())) return;
        if (playbackSelectionTouched || vod == null || vod.getFlags() == null || vod.getFlags().isEmpty()) return;
        try {
            history = History.findPlayback(getHistoryKey(), List.of(vod.getName(), getNameText()),
                    vod.getFlags(), null, sourceTitleSeasonNumber());
            if (history == null) return;
            selectedFlag = TmdbUIAdapter.selectPlaybackFlag(vod.getFlags(),
                    history.getSourceBindingKey(), history.getEpisodeUrl(), history.getVodFlag());
            if (selectedFlag == null) return;
            selectedEpisode = findEpisodeByUrl(history.getEpisodeUrl(), selectedFlag.getEpisodes());
            renderFlagSelection();
            renderEpisodes();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onPause() {
        cancelBackdropSlideRequest();
        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (inlinePlayerUi != null) inlinePlayerUi.onStart();
    }

    protected void onStop() {
        super.onStop();
        if (inlinePlayerUi != null) inlinePlayerUi.onStop();
    }

    @Override
    protected void onDestroy() {
        persistOriginProgress(true);
        clearRenderChunks();
        introSkipPlayback.reset();
        loadGeneration++;
        cancelAiSeasonAnalysis(false);
        detailPrefetch.cancel();
        if (metadataSession != null) metadataSession.close();
        detailTasks.close();
        subtitlePlaybackSession.stop(this);
        if (inlinePiPLayout) exitInlinePiPLayout();
        if (inlineFullscreen) exitInlineFullscreen();
        cancelBackdropSlideRequest();
        App.removeCallbacks(inlineHideControls);
        App.removeCallbacks(inlineKeySeekEnd);
        EpisodeTitlePopup.dismiss();
        removeCardRowFocusMargin();
        saveInlineHistory();
        stopInlinePlaybackSync();
        // 确保内嵌播放退出时停止播放，避免声音继续（与 VideoActivity 保持一致）
        if (inlineStarted && isOwner() && !isPlaybackExiting()) {
            stopPlayback();
        }
        if (inlinePlayerUi != null) inlinePlayerUi.release();
        if (modeController != null) modeController.release();
        DanmakuApi.cancel();
        super.onDestroy();
    }

    @Override
    public String getSubtitlePlaybackKey() {
        return getHistoryKey();
    }

    @Override
    public Site getSubtitleSite() {
        return getCurrentSite();
    }

    @Override
    public Vod getSubtitleVod() {
        return vod;
    }

    @Override
    public Episode getSubtitleEpisode() {
        return selectedEpisode;
    }

    @Override
    public TmdbItem getSubtitleTmdbItem() {
        return matchedTmdbItem == null ? initialTmdbItem : matchedTmdbItem;
    }

    @Override
    public TmdbEpisode getSubtitleTmdbEpisode() {
        return selectedEpisode == null ? null : selectedEpisode.getTmdbEpisode();
    }

    @Override
    public PlayerManager getSubtitlePlayer() {
        return player();
    }

    @Override
    public boolean isSubtitleHostActive() {
        return !isFinishing() && !isDestroyed() && service() != null && player() != null && !player().isReleased() && inlineStarted && currentInlineResult != null && isOwner();
    }

    @Override
    protected void onBackInvoked() {
        if (binding.gestureSeek.getVisibility() == View.VISIBLE) {
            hideInlineGestureOverlays();
            return;
        }
        if (isLock() && inlineFullscreen) {
            showInlineControls(true, false);
            return;
        }
        if (isInlineControlsVisible()) {
            hideInlineControls();
            return;
        }
        if (Util.isLeanback() && inlineFullscreen) {
            backFromInlineFullscreen();
            return;
        }
        if (inlineFullscreen) {
            backFromInlineFullscreen();
            return;
        }
        super.onBackInvoked();
    }

    private void saveInlineHistory() {
        if (isOriginSession()) { persistOriginProgress(false); return; }
        if (!isInlinePlayerMode() || !inlineStarted || !isOwner() || history == null) return;

        // 保存当前集的播放位置到缓存
        if (!isInlinePlayerSettledOnSelection()) {
            // 切集解析窗口期：history 已被 updateInlineHistory 重指向新集，而播放器仍停留在
            // 旧集。此刻写入会把旧集的实时位置记到新集名下，起播时直接跳到上一集看过的位置。
            // onPlay() 在窗口开始前已按旧集完整保存过一次，这里跳过不会丢任何进度。
        } else if (!TextUtils.isEmpty(history.getVodRemarks()) && !skipEpisodePositionCache() && service() != null && player() != null && !player().isReleased()) {
            EpisodePositionCache.get().put(
                getKeyText(),
                getIdText(),
                selectedFlag != null ? selectedFlag.getFlag() : "",
                currentInlineHistoryCacheKey(),
                player().getPosition(),
                player().getDuration()
            );
        }

        updateInlineHistoryProgress();
        if (history.canSave() && !Setting.isIncognito()) {
            history.markSynced();
            History snapshot = history.copy();
            HistoryWriteQueue.execute(() -> {
                boolean saved = snapshot.saveSnapshot(true);
                // 持久化集数位置缓存
                EpisodePositionCache.get().save();
                if (saved) RefreshEvent.history();
            });
        }
    }

    private void stopInlinePlaybackSync() {
        if (!inlineStarted || !isOwner() || history == null || service() == null || player() == null || player().isReleased()) return;
        PlaybackEventCollector.get().updateHistory(history);
        PlaybackEventCollector.get().onStop(player());
    }

    private void syncInlineHistory() {
        if (isOriginSession()) { persistOriginProgress(false); return; }
        updateInlineHistoryProgress();
        if (history != null && !Setting.isIncognito()) {
            history.markSynced();
            History snapshot = history.copy();
            HistoryWriteQueue.execute(() -> snapshot.saveSnapshot(false));
        }
    }

    @Override
    protected void onSubtitleSelected(Sub sub) {
        if (SubtitleRestoreCoordinator.remember(history, sub)) persistHistorySubtitleSource();
    }

    /**
     * 落盘字幕来源，不重新采样播放器进度。
     *
     * <p>不能用 {@link #syncInlineHistory()}：那个方法会先跑
     * {@code updateInlineHistoryProgress()} 去读播放器当前位置，而恢复发生在起播之前——
     * 那时播放器还停在上一集，读到的进度会被记到新集头上。这里只写 history 对象上
     * 已有的字段快照（进度已由 {@code updateInlineHistory} 按新集重置好）。
     */
    private void persistHistorySubtitleSource() {
        if (history == null || Setting.isIncognito()) return;
        history.markSynced();
        History snapshot = history.copy();
        HistoryWriteQueue.execute(() -> snapshot.saveSnapshot(false));
    }

    private void updateInlineHistoryProgress() {
        if (history == null || service() == null || player() == null || player().isReleased() || !isOwner()) return;
        updateInlineHistoryProgress(System.currentTimeMillis(), player().getPosition(), player().getDuration());
    }

    private void updateInlineHistoryProgress(long time, long position, long duration) {
        if (history == null) return;
        if (!inlinePlaybackSettled || !isInlinePlayerCurrentMediaReady()) {
            // 切集解析窗口期：position/duration 仍来自上一集，写进已指向新集的 history
            // 就是「下一集从上一集的位置开播」的直接来源。加载期同理：stop 后到新集 READY
            // 前，播放器读数仍是旧集残留。
            history.setCreateTime(time);
            return;
        }
        history.setCreateTime(time);
        if (position > 0) history.setPosition(position);
        if (duration > 0) history.setDuration(duration);
    }

    /** 播放器已实际承载本集媒体且进入 READY；期间任何进度写入都可能是旧集残留。 */
    private boolean isInlinePlayerCurrentMediaReady() {
        return inlinePlayerMediaReady;
    }

    /**
     * 内联播放器当前实际承载的媒体是否就是选中的那一集。
     * <p>
     * 沉浸融合/详情直放切集走异步解析：{@code updateInlineHistory} 已把 history 重指向新集，
     * 但在解析结果返回并 {@code startInlinePlayer} 之前，播放器仍停留在旧集上继续走秒。
     * 这个窗口内任何把播放器实时进度写回 history 的操作都会把旧集位置记到新集名下，
     * 新集起播时会顺着 getInlineResumePosition() 续播到上一集看过的位置。
     * <p>
     * 与 {@link #isCurrentInlinePlayback(Episode)} 的区别：那个还要求「已起播」
     * （inlineStarted 且 currentInlineResult 就绪），本守卫只关心「播放器身份与选中集
     * 一致」，因此同样覆盖 startInlinePlayer 之后、首个 READY 之前的加载段。
     */
    private boolean isInlinePlayerSettledOnSelection() {
        return inlinePlaybackSettled && isInlinePlayerCurrentMediaReady();
    }

    /**
     * 用户显式换内核后记住选定值。
     * 记的是用户选的值而不是引擎状态：引擎会被播放失败后的自动回退改掉，
     * 那不代表用户改了选择；例行的进度同步也一律不碰这个字段，
     * 否则上一部剧遗留的会话内核会覆盖本剧记住的选择。
     */
    private void rememberInlinePlayerKernel(int type) {
        if (history == null || !PlayerSetting.isPlayer(type)) return;
        history.setKernelForFlag(inlineKernelFlag(), type);
    }

    /** 本剧当前线路记住的内核；该线路没有记录、或记录是跨源聚合来的，退回设置页的全局默认。 */
    private int inlineHistoryPlayerKernel() {
        return history == null ? PlayerSetting.getPlayer() : history.getPlaybackPlayerOrDefault(inlineKernelFlag());
    }

    /** 内联播放当前线路名：内核记忆按线路存，读写都必须带它。 */
    private String inlineKernelFlag() {
        return selectedFlag == null ? "" : selectedFlag.getFlag();
    }

    private void requestIntroSkipPlan() {
        if (!Setting.isIntroSkipEnabled() || player() == null) {
            introSkipPlayback.reset();
            updateInlineOpeningEndingText();
            return;
        }
        ensureIntroSkipListeners();
        IntroSkipService.Query query = buildIntroSkipQuery();
        // 切集后 plan 已被 reset，这里先刷一次，避免 query 拿不到时残留上一集的探测值
        updateInlineOpeningEndingText();
        if (query == null) return;
        introSkipPlayback.request(query, this::onIntroSkipPlanLoaded);
    }

    private void onIntroSkipPlanLoaded() {
        if (isFinishing() || isDestroyed() || !isInlinePlayerMode() || !inlineStarted
                || service() == null || player() == null || player().isReleased() || !isOwner()) return;
        updateInlineOpeningEndingText();
        applyAutoIntroSkip();
        preloadAdjacentIntroSkipPlans();
    }

    /**
     * 预热前后各一集。查询不需要时长（IntroDB 不收，TheIntroDB 可选），这里传 0 即可；
     * 缓存按剧集身份存原始段，等那一集真开播时按其实际时长折算，不再走网络。
     */
    private void preloadAdjacentIntroSkipPlans() {
        if (!Setting.isIntroSkipEnabled()) return;
        TmdbItem item = matchedTmdbItem;
        if (item == null || item.getTmdbId() <= 0 || !item.isTv()) return;
        if (selectedFlag == null || selectedFlag.getEpisodes() == null || selectedEpisode == null) return;
        List<Episode> episodes = selectedFlag.getEpisodes();
        int index = episodes.indexOf(selectedEpisode);
        if (index < 0) return;
        String imdbId = introSkipImdbId();
        for (int offset : new int[]{1, -1}) {
            int next = index + offset;
            if (next < 0 || next >= episodes.size()) continue;
            TmdbEpisode tmdbEpisode = episodes.get(next).getTmdbEpisode();
            if (tmdbEpisode == null) continue;
            int season = tmdbEpisode.getSeasonNumber();
            int number = tmdbEpisode.getNumber();
            if (season < 0 || number <= 0) continue;
            introSkipPlayback.preload(new IntroSkipService.Query(item.getTmdbId(), imdbId, item.getMediaType(), season, number, 0));
        }
    }

    private boolean applyAutoIntroSkip() {
        if (!Setting.isIntroSkipEnabled() || isFinishing() || isDestroyed() || !isInlinePlayerMode()
                || !inlineStarted || service() == null || player() == null || player().isReleased() || !isOwner()) return false;
        // notify=true：片尾无处可跳（末集/电影）时至少要有提示，不能静默无反应
        return introSkipPlayback.apply(player(), () -> advanceInlineEpisode(true));
    }

    /**
     * 内嵌播放页原先没接确认监听，确认模式下什么都不会发生。这里补上，与另两个播放页一致。
     */
    private void ensureIntroSkipListeners() {
        if (introSkipListenersReady) return;
        introSkipListenersReady = true;
        introSkipPlayback.setSkipConfirmListener((segment, action) -> {
            if (isFinishing() || isDestroyed()) return false;
            if (introSkipConfirmDialog != null && introSkipConfirmDialog.isShowing()) return false;
            introSkipConfirmDialog = new WebHtvAlertDialogBuilder(this)
                    .setTitle(R.string.intro_skip_confirm_title)
                    .setMessage(IntroSkipKinds.confirmMessage(segment))
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> action.run())
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> introSkipPlayback.declineConfirmation(segment))
                    .show();
            introSkipConfirmDialog.setOnDismissListener(dialog -> {
                introSkipPlayback.cancelConfirmation(segment);
                if (introSkipConfirmDialog == dialog) introSkipConfirmDialog = null;
            });
            return true;
        });
        introSkipPlayback.setSkipNoticeListener(IntroSkipKinds::notifySkipped);
        introSkipPlayback.setSkipConfirmDismisser(this::dismissIntroSkipConfirm);
    }

    private void dismissIntroSkipConfirm() {
        if (introSkipConfirmDialog == null) return;
        try {
            introSkipConfirmDialog.dismiss();
        } catch (Throwable ignored) {
        }
        introSkipConfirmDialog = null;
    }

    private IntroSkipService.Query buildIntroSkipQuery() {
        TmdbItem item = matchedTmdbItem;
        if (item == null || item.getTmdbId() <= 0) return null;
        int season = 0;
        int number = 0;
        if (item.isTv()) {
            TmdbEpisode tmdbEpisode = selectedEpisode == null ? null : selectedEpisode.getTmdbEpisode();
            season = tmdbEpisode != null && tmdbEpisode.getNumber() > 0 && tmdbEpisode.getSeasonNumber() >= 0 ? tmdbEpisode.getSeasonNumber() : selectedSeasonNumber;
            number = tmdbEpisode != null && tmdbEpisode.getNumber() > 0 ? tmdbEpisode.getNumber() : sourceEpisodeNumber(selectedEpisode);
            if (season < 0 || number <= 0) return null;
        }
        long duration = player() == null ? 0 : Math.max(0, player().getDuration());
        return new IntroSkipService.Query(item.getTmdbId(), introSkipImdbId(), item.getMediaType(), season, number, duration);
    }

    private String introSkipImdbId() {
        JsonObject externalIds = object(matchedTmdbDetail, "external_ids");
        return string(externalIds, "imdb_id");
    }

    @Override
    public void onTimeChanged(long time) {
        if (!isInlinePlayerMode()) return;
        if (!isOwner() || history == null || service() == null || player() == null || player().isEmpty()) return;
        long position = player().getPosition();
        long duration = player().getDuration();
        boolean canUpdateProgress = inlineStartPositionApplied || getInlineStartPosition() <= 0;
        if (canUpdateProgress) canUpdateProgress = isInlinePlayerSettledOnSelection();
        if (canUpdateProgress) {
            updateInlineHistoryProgress(time, position, duration);
        } else {
            history.setCreateTime(time);
        }
        if (canUpdateProgress) PlaybackEventCollector.get().onProgress(history, player());
        if (canUpdateProgress && history.canSave() && history.canSync()) syncInlineHistory();
        if (canUpdateProgress && applyAutoIntroSkip()) return;
        if (canUpdateProgress && history.isEndingReached(position, duration)) checkInlineEnded(false);
        if (isInlineControlsVisible()) updateMobileInlineControlTime();
        updateInlineDisplayPanel();
    }

    private final PlaybackService.NavigationCallback mNavigationCallback = new PlaybackService.NavigationCallback() {
        @Override
        public void onNext() {
            checkInlineNext();
        }

        @Override
        public void onPrev() {
            checkInlinePrev();
        }

        @Override
        public void onStop() {
            finishPlaybackToHome();
        }

        @Override
        public void onReplay() {
            if (history != null) history.setPosition(C.TIME_UNSET);
            // 同集从头重播也必须开窗：否则窗口期 tick 会把当前实时位置写回 history，
            // 起播时 getInlineResumePosition() 又读回同一位置，「重播」退化为「续播」。
            inlinePlaybackSettled = false;
            playInline();
        }
    };

    private void updateInlineHistory(Episode item) {
        if (selectedFlag == null || item == null) return;
        if (history == null) {
            history = new History();
            history.setKey(getHistoryKey());
            history.setCid(isOriginSession() ? mOrigin.history().getCid() : VodConfig.getCid());
        }
        boolean sameEpisode = isHistoryEpisode(item, history);
        boolean sameFlag = TextUtils.equals(history.getVodFlag(), selectedFlag.getFlag());
        if (inlineStarted && (!sameEpisode || !sameFlag)) stopInlinePlaybackSync();

        // 同集换线路也要开窗：播放器仍承载旧线路的解析结果，窗口期写回会把旧位置
        // 续到新线路的同一集上；开窗后由 startInlinePlayer 或 stopInlinePlayerForReload 关闭。
        if (sameEpisode && !sameFlag) inlinePlaybackSettled = false;
        if (!sameEpisode) {
            // 从这里起到 startInlinePlayer 真正接管播放器为止，播放器仍停留在旧集，
            // 而 history 已指向新集：禁止把播放器实时进度写回（见 inlinePlaybackSettled）。
            inlinePlaybackSettled = false;
            // 保存当前集的播放位置到缓存（此时 history 仍是旧集身份，写入是安全的）
            boolean skipCache = skipEpisodePositionCache();
            if (!TextUtils.isEmpty(history.getVodRemarks()) && !skipCache && service() != null && player() != null && !player().isReleased()) {
                EpisodePositionCache.get().put(
                    getKeyText(),
                    getIdText(),
                    selectedFlag.getFlag(),
                    currentInlineHistoryCacheKey(),
                    player().getPosition(),
                    player().getDuration()
                );
            }

            // 从缓存中恢复新集的播放位置
            EpisodePositionCache.EpisodePosition cached = skipCache ? null : EpisodePositionCache.get().get(
                getKeyText(),
                getIdText(),
                selectedFlag.getFlag(),
                inlineEpisodeCacheKey(item)
            );

            if (cached != null) {
                history.setPosition(cached.position);
                // duration 必须与 position 成对恢复：isNearEnding() 要求 duration>0 才生效，
                // 漏设会让上一集的脏 duration 留在 history 上，接近片尾的自愈保护随之失效。
                history.setDuration(cached.duration);
            } else {
                history.setPosition(C.TIME_UNSET);
                history.setDuration(C.TIME_UNSET);
            }
        }

        history.setCid(isOriginSession() ? mOrigin.history().getCid() : VodConfig.getCid());
        history.setVodName(playbackHistoryName());
        history.setVodFlag(selectedFlag.getFlag());
        history.setSourceBindingKey(selectedSeasonFlagKey());
        // 起播时同步偏好，避免从历史列表跨线路续播后偏好仍指向旧线路。
        savePreferredFlag(selectedFlag);
        history.setVodRemarks(historyEpisodeTitle(item));
        history.setEpisodeUrl(item.getUrl());
        setHistoryTmdbEpisodePosition(history, item);
        history.setVodPic(playbackHistoryPic());
        // 富集字段：TMDB 优先，回退源站 Vod。仅补空字段，避免匹配失败时用空值覆盖已有数据（老记录也可补齐）
        history.enrichMeta(
                coalesce(firstGenre(), vod == null ? "" : vod.getTypeName()),
                coalesce(firstCountry(), vod == null ? "" : vod.getArea()),
                coalesce(castNames(), vod == null ? "" : vod.getActor()),
                coalesce(firstCrew("Director"), vod == null ? "" : vod.getDirector()),
                yearLabel());
        if (modeController.shouldPublishPlaybackHistory()) PlaybackEventCollector.get().updateHistory(history);
        syncDanmakuCompatHistory();
    }

    private void onFollowing() {
        if (!FollowingSettings.isEnabled()) {
            Notify.show(R.string.following_enabled_hint);
            return;
        }
        if (followingActionPending) return;
        TmdbItem tmdb = followingTmdbItem();
        String siteKey = getKeyText();
        String vodId = getIdText();
        if (TextUtils.isEmpty(siteKey) || TextUtils.isEmpty(vodId)) return;
        int season = Math.max(0, currentSeasonSourceScope());
        String identityKey = tmdb == null
                ? FollowingIdentity.identityKey(VodConfig.getCid(), siteKey, vodId, season)
                : FollowingIdentity.identityKey(tmdb, season);
        followingActionPending = true;
        setFollowingButtonsEnabled(false);
        resolveFollowing(tmdb, identityKey, siteKey, vodId, season, existing -> {
            if (isFinishing() || isDestroyed()) return;
            if (isFollowed(existing)) {
                // 详情页与播放页统一为就地开关：再次点击「已追更」立即取消，绝不跳转追更页。
                cancelFollowing(identityKey);
                return;
            }
            addFollowing(tmdb, siteKey, vodId, season, identityKey);
        });
    }

    /**
     * 是否处于「已追更」状态。
     * <p>
     * `resolveFollowing` 走 TMDB 身份迁移路径时，为防复活会**故意返回墓碑行**
     * （`FollowingStore.resolveTmdb` 的墓碑守卫，C9 语义），因此这里不能只用 `!= null`
     * 判断：否则取消追更后按钮仍显示「已追更」，内联播放中再点只会重复写墓碑、
     * 永远无法重新追更。墓碑行必须视为未追更，交给 `addFollowing` 走复活路径。
     */
    private boolean isFollowed(Following item) {
        return item != null && !item.isDeleted();
    }

    /**
     * 详情页取消追更：写墓碑、取消该条 one-shot 检查，然后立即刷新按钮状态。
     * <p>
     * 无论是否处于内联播放，本页都必须就地生效而不是跳转追更页：跳页既会打断播放，
     * 也会把「取消」这种一步操作变成两步，与播放页（mobile/leanback `VideoActivity`）的
     * 就地开关语义保持一致（见 `docs/FOLLOW-1-following-updates-design.md` 8.3.1）。
     */
    private void cancelFollowing(String identityKey) {
        FollowingScheduler.cancelNext(this, identityKey);
        FollowingPlaybackBridge.deleteAsync(identityKey, error -> {
            followingActionPending = false;
            if (isFinishing() || isDestroyed()) return;
            if (error != null) {
                setFollowingButtonsEnabled(true);
                Notify.show(error.getMessage());
                return;
            }
            updateFollowingState();
            FollowingPlaybackBridge.refreshUnreadCountAsync(null);
            Notify.show(R.string.following_canceled);
        });
    }

    private void addFollowing(TmdbItem tmdb, String siteKey, String vodId, int season, String identityKey) {
        long now = System.currentTimeMillis();
        Following item = new Following();
        item.identityKey = identityKey;
        item.seriesKey = tmdb == null
                ? FollowingIdentity.seriesKey(VodConfig.getCid(), siteKey, vodId)
                : FollowingIdentity.seriesKey(tmdb);
        item.cid = VodConfig.getCid();
        item.siteKey = FollowingIdentity.normalize(siteKey);
        item.vodId = FollowingIdentity.normalize(vodId);
        item.vodName = playbackHistoryName();
        item.vodPic = playbackHistoryPic();
        item.mediaType = tmdb == null ? "tv" : FollowingIdentity.normalizeMediaType(tmdb.getMediaType());
        item.tmdbId = tmdb == null ? 0 : tmdb.getTmdbId();
        item.trackedSeason = season;
        item.trackedEpisode = history == null ? 0 : Math.max(0, history.getTmdbEpisodeNumber());
        item.watchedSeason = history == null ? 0 : Math.max(0, history.getTmdbSeasonNumber());
        item.watchedEpisode = history == null ? 0 : Math.max(0, history.getTmdbEpisodeNumber());
        item.position = history == null ? 0 : Math.max(0, history.getPosition());
        item.duration = history == null ? 0 : Math.max(0, history.getDuration());
        item.notifyEnabled = FollowingSettings.isNotificationsEnabled();
        item.enabled = true;
        item.createdAt = now;
        item.updatedAt = now;
        item.nextCheckAt = now;
        applyInitialFollowingMetadata(item);
        FollowingUpdatePolicy.initializeNew(item, FollowingUpdatePolicy.releasedEpisode(item), now);
        item.nextCheckAt = now;
        FollowingSource source = new FollowingSource();
        source.followingKey = identityKey;
        source.cid = item.cid;
        source.siteKey = item.siteKey;
        source.vodId = item.vodId;
        source.vodName = item.vodName;
        source.vodPic = item.vodPic;
        source.vodFlag = selectedFlag == null ? "" : selectedFlag.getFlag();
        source.playableSeason = Math.max(0, season);
        source.preferred = true;
        FollowingPlaybackBridge.addAsync(item, source, (saved, error) -> {
            followingActionPending = false;
            if (isFinishing() || isDestroyed()) return;
            if (error != null) {
                setFollowingButtonsEnabled(true);
                Notify.show(error.getMessage());
                return;
            }
            FollowingScheduler.ensurePeriodic(this);
            FollowingScheduler.enqueueDueNow(this);
            updateFollowingState();
            Notify.show(R.string.following_added);
        });
    }

    private TmdbItem followingTmdbItem() {
        TmdbItem item = matchedTmdbItem != null ? matchedTmdbItem : initialTmdbItem;
        return item != null && item.isTv() && item.getTmdbId() > 0 ? item : null;
    }

    private void applyInitialFollowingMetadata(Following item) {
        TmdbEpisodeInfo info = tmdbEpisodeInfo();
        if (info == null || info.isEmpty()) return;
        item.officialStatus = followingStatus(info);
        item.seriesTotalEpisodes = info.getTotalEpisodes();
        item.seasonTotalEpisodes = info.getScopedTotalEpisodes();
        item.seasonReleasedEpisodes = info.getScopedAiredEpisodes();
        if (info.getLastSeason() == item.trackedSeason) item.latestReleasedEpisode = info.getLastEpisode();
        else item.latestReleasedEpisode = info.getScopedAiredEpisodes();
        item.latestReleasedSeason = info.getLastSeason();
        item.metadataUpdatedAt = System.currentTimeMillis();
    }

    private String followingStatus(TmdbEpisodeInfo info) {
        if (info == null) return FollowingMetadataSnapshot.UNKNOWN;
        return switch (info.getState()) {
            case ONGOING -> FollowingMetadataSnapshot.RETURNING;
            case PLANNED -> FollowingMetadataSnapshot.PLANNED;
            case COMPLETE -> FollowingMetadataSnapshot.ENDED;
            case CANCELED -> FollowingMetadataSnapshot.CANCELED;
            default -> FollowingMetadataSnapshot.UNKNOWN;
        };
    }

    private FollowingMetadataSnapshot followingSnapshot() {
        TmdbEpisodeInfo info = tmdbEpisodeInfo();
        if (info == null || info.isEmpty()) return null;
        FollowingMetadataSnapshot snapshot = new FollowingMetadataSnapshot();
        snapshot.source = "tmdb";
        snapshot.status = followingStatus(info);
        snapshot.latestReleasedSeason = Math.max(0, info.getLastSeason());
        snapshot.latestReleasedEpisode = Math.max(0, info.getLastEpisode());
        snapshot.seasonTotalEpisodes = Math.max(0, info.getScopedTotalEpisodes());
        snapshot.seasonReleasedEpisodes = Math.max(0, info.getScopedAiredEpisodes());
        snapshot.seriesTotalEpisodes = Math.max(0, info.getTotalEpisodes());
        snapshot.fetchedAt = System.currentTimeMillis();
        return snapshot;
    }

    private void resolveFollowing(TmdbItem tmdb, String identityKey, String siteKey, String vodId, int season,
                                  java.util.function.Consumer<Following> callback) {
        if (tmdb == null) FollowingPlaybackBridge.findAsync(identityKey, callback);
        else FollowingPlaybackBridge.resolveTmdbAsync(tmdb, season, VodConfig.getCid(), siteKey, vodId, followingSnapshot(), callback);
    }

    private void updateFollowingState() {
        boolean enabled = FollowingSettings.isEnabled();
        boolean eligible = enabled && (followingTmdbItem() != null || (vod != null && !vod.getFlags().isEmpty()));
        int generation = ++followingUiGeneration;
        if (!eligible) {
            applyFollowingButtonState(false, false);
            return;
        }
        TmdbItem tmdb = followingTmdbItem();
        int season = Math.max(0, currentSeasonSourceScope());
        String identityKey = tmdb == null
                ? FollowingIdentity.identityKey(VodConfig.getCid(), getKeyText(), getIdText(), season)
                : FollowingIdentity.identityKey(tmdb, season);
        applyFollowingButtonState(true, false);
        resolveFollowing(tmdb, identityKey, getKeyText(), getIdText(), season, item -> {
            if (generation != followingUiGeneration || isFinishing() || isDestroyed()) return;
            applyFollowingButtonState(true, isFollowed(item));
        });
    }

    private void applyFollowingButtonState(boolean eligible, boolean followed) {
        String text = getString(followed ? R.string.following_added : R.string.following_add);
        binding.following.setVisibility(eligible ? View.VISIBLE : View.GONE);
        binding.followingTop.setVisibility(View.GONE);
        binding.followingFusion.setVisibility(eligible ? View.VISIBLE : View.GONE);
        binding.following.setText(!followed && binding.detailMore.getVisibility() == View.VISIBLE
                ? getString(R.string.following) : text);
        binding.followingTop.setText(text);
        binding.followingFusion.setText(text);
        binding.following.setSelected(followed);
        binding.followingTop.setSelected(followed);
        binding.followingFusion.setSelected(followed);
        setFollowingButtonsEnabled(true);
    }

    private void setFollowingButtonsEnabled(boolean enabled) {
        binding.following.setEnabled(enabled);
        binding.followingTop.setEnabled(enabled);
        binding.followingFusion.setEnabled(enabled);
    }

    private void onKeep() {
        Keep keep = Keep.find(getHistoryKey());
        if (keep != null) keep.delete();
        else createKeep();
        updateKeepState();
    }

    private void createKeep() {
        Keep keep = new Keep();
        keep.setKey(getHistoryKey());
        keep.setCid(VodConfig.getCid());
        keep.setVodPic(vod != null ? vod.getPic() : getPicText());
        keep.setVodName(vod != null ? vod.getName() : getNameText());
        keep.setSiteName(getSiteName());
        keep.setCreateTime(System.currentTimeMillis());
        keep.save();
    }

    private void updateKeepState() {
        boolean kept = Keep.find(getHistoryKey()) != null;
        String text = getString(TmdbDetailLabels.keepLabel(kept));
        binding.keep.setSelected(kept);
        binding.keepTop.setSelected(kept);
        binding.keepFusion.setSelected(kept);
        binding.keep.setText(text);
        binding.keepTop.setText(text);
        binding.keepFusion.setText(text);
        updateInlineKeepImg(kept);
    }

    private void updateInlineKeepImg(boolean kept) {
        if (!Util.isMobile() || detailControlRoot == null) return;
        detailControlView(R.id.keep, ImageView.class).setImageResource(kept ? R.drawable.ic_control_keep_on : R.drawable.ic_control_keep_off);
    }

    private void changeSource() {
        if (isOriginSession()) { Notify.show("原源详情不切换到当前配置的站源"); return; }
        if (vod == null) return;
        String keyword = getSourceSearchKeyword();
        int generation = loadGeneration;
        int searchGeneration = ++sourceSearchGeneration;
        Notify.show(getString(R.string.detail_source_searching));
        detailTasks.submit(() -> {
            SourceMatch match = searchChangeSource(keyword);
            runOnAliveUi(() -> {
                if (generation != loadGeneration || searchGeneration != sourceSearchGeneration || vod == null) return;
                if (match == null) {
                    revealDefaultPlaybackLoadingPage();
                    Notify.show(R.string.detail_source_empty);
                    return;
                }
                Notify.show(getString(R.string.play_switch_site, match.vod().getSiteName()));
                switchSourceDetail(match, matchedTmdbItem);
            });
        });
    }

    private SourceMatch searchAutoChangeSource(String keyword) {
        TmdbItem item = matchedTmdbItem != null ? matchedTmdbItem : initialTmdbItem;
        if (item != null && item.isTv() && item.getTmdbId() > 0 && currentSeasonSourceScope() >= 0) {
            return findSeasonHistorySource();
        }
        return searchChangeSource(keyword);
    }

    private void tryAutoChangeSource() {
        if (isOriginSession()) return;
        brokenSources.add(getKeyText());
        String keyword = getSourceSearchKeyword();
        int generation = loadGeneration;
        int searchGeneration = ++sourceSearchGeneration;
        Notify.show(getString(R.string.detail_source_searching));
        detailTasks.submit(() -> {
            SourceMatch match = searchAutoChangeSource(keyword);
            runOnAliveUi(() -> {
                if (generation != loadGeneration || searchGeneration != sourceSearchGeneration) return;
                if (match == null) {
                    revealDefaultPlaybackLoadingPage();
                    Notify.show(R.string.detail_source_empty);
                    return;
                }
                Notify.show(getString(R.string.play_switch_site, match.vod().getSiteName()));
                switchSourceDetail(match, matchedTmdbItem);
            });
        });
    }

    private boolean openGlobalSourceSearch() {
        String keyword = getSourceSearchKeyword();
        if (TextUtils.isEmpty(keyword)) return false;
        SearchActivity.direct(this, keyword);
        return true;
    }

    private String getSourceSearchKeyword() {
        if (vod != null && !TextUtils.isEmpty(vod.getName())) return vod.getName();
        String keyword = getTmdbSearchQuery();
        return TextUtils.isEmpty(keyword) ? getNameText() : keyword;
    }

    /**
     * 站内快搜：复用影视原生那套增量搜索——边搜边出结果、带站点进度，同一站源的多个命中全部列出。
     * 长按同一按钮才跳全局搜索页。
     */
    private void openInlineSourceSearch() {
        String keyword = getSourceSearchKeyword();
        if (TextUtils.isEmpty(keyword)) return;
        // 弹窗还开着就复用它重搜，否则第二次点搜索会把新结果追加到上一轮列表后面。
        if (inlineQuickSearchDialog != null && !inlineSearchClosed) {
            restartInlineSourceSearch(keyword);
            return;
        }
        closeInlineSearch();
        inlineSearchKeyword = keyword;
        inlineSearchClosed = false;
        observeInlineSearch();
        showInlineQuickSearchDialog(new ArrayList<>());
        startInlineSourceSearch(keyword);
    }

    private void startInlineSourceSearch(String keyword) {
        List<Site> sites = new ArrayList<>();
        for (Site site : VodConfig.get().getSites()) if (isChangeSourceCandidate(site)) sites.add(site);
        SiteHealthStore.sortSites(sites);
        inlineSearchModel().searchContent(sites, keyword, true);
    }

    private SiteViewModel inlineSearchModel() {
        if (inlineSearchViewModel == null) inlineSearchViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        return inlineSearchViewModel;
    }

    private void observeInlineSearch() {
        if (inlineSearchObserved) return;
        inlineSearchObserved = true;
        inlineSearchModel().getSearch().observe(this, result -> {
            if (inlineSearchClosed || result == null) return;
            List<Vod> items = new ArrayList<>(result.getList());
            items.removeIf(this::inlineSearchMismatch);
            if (!items.isEmpty()) showInlineQuickSearchDialog(items);
        });
        inlineSearchModel().getSearchProgress().observe(this, progress -> {
            if (inlineSearchClosed || progress == null || inlineQuickSearchDialog == null) return;
            invokeQuiet(inlineQuickSearchDialog, "setProgress", new Class<?>[]{int.class, int.class, boolean.class},
                    progress.current(), progress.total(), progress.finished());
        });
    }

    /**
     * 站点层面的过滤（失效站源、当前站源、可否换源）已由 isChangeSourceCandidate 完成，
     * 这里只按条目过滤：搜索期间用户可能已切源，迟到结果里的"当前条目"要排掉。
     */
    private boolean inlineSearchMismatch(Vod item) {
        if (item == null || TextUtils.isEmpty(item.getSiteKey())) return true;
        if (TextUtils.equals(item.getSiteKey(), getKeyText()) && TextUtils.equals(item.getId(), getIdText())) return true;
        String name = item.getName();
        return TextUtils.isEmpty(name) || !name.contains(inlineSearchKeyword);
    }

    /**
     * QuickSearchDialog 在两个 flavor 里各有一套（TV 是卡片弹窗、手机是底部弹层），
     * main 源集只能反射调用，与 showInlineControlDialog 保持一致。
     */
    private void showInlineQuickSearchDialog(List<Vod> items) {
        if (inlineSearchClosed) return;
        if (inlineQuickSearchDialog != null) {
            invokeQuiet(inlineQuickSearchDialog, "addAll", new Class<?>[]{List.class}, items);
            return;
        }
        try {
            Class<?> dialogClass = Class.forName("com.fongmi.android.tv.ui.dialog.QuickSearchDialog");
            Class<?> listenerClass = Class.forName("com.fongmi.android.tv.ui.adapter.QuickAdapter$OnClickListener");
            Object listener = Proxy.newProxyInstance(listenerClass.getClassLoader(), new Class<?>[]{listenerClass}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) return method.invoke(this, args);
                if ("onItemClick".equals(method.getName()) && args != null && args.length == 1) onInlineSearchItemClick((Vod) args[0]);
                return null;
            });
            Object dialog = dialogClass.getMethod("create").invoke(null);
            dialogClass.getMethod("listener", listenerClass).invoke(dialog, listener);
            dialogClass.getMethod("items", List.class).invoke(dialog, items);
            wireInlineQuickSearchExtras(dialogClass, dialog);
            dialogClass.getMethod("show", FragmentActivity.class).invoke(dialog, this);
            inlineQuickSearchDialog = dialog;
        } catch (Throwable e) {
            // 弹窗起不来就只能退回全局搜索页，否则用户点了搜索毫无反应。
            SpiderDebug.log("tmdb-inline", "quick search dialog failed errorType=%s", e.getClass().getSimpleName());
            inlineQuickSearchDialog = null;
            openGlobalSourceSearch();
        }
    }

    /**
     * 手机版弹层多一个标题栏和输入框（可在弹层里改关键词重搜），TV 版没有；
     * 两版的 dismiss 回调类型也不同。都按"有就接、没有就跳过"处理。
     */
    private void wireInlineQuickSearchExtras(Class<?> dialogClass, Object dialog) {
        invokeQuiet(dialog, "title", new Class<?>[]{String.class}, getString(R.string.play_search) + " " + inlineSearchKeyword);
        invokeQuiet(dialog, "keyword", new Class<?>[]{String.class}, inlineSearchKeyword);
        invokeQuiet(dialog, "currentSiteKey", new Class<?>[]{String.class}, getKeyText());
        // 手机版：弹层内改关键词重搜 + 自有 dismiss 接口
        bindProxyListener(dialogClass, dialog, "searchListener", dialogClass.getName() + "$OnSearchListener",
                args -> restartInlineSourceSearch(args == null || args.length != 1 ? "" : String.valueOf(args[0])));
        bindProxyListener(dialogClass, dialog, "dismissListener", dialogClass.getName() + "$OnDismissListener",
                args -> closeInlineSearch());
        // TV 版：用 android 框架的 DialogInterface.OnDismissListener
        invokeQuiet(dialog, "dismissListener", new Class<?>[]{DialogInterface.OnDismissListener.class},
                (DialogInterface.OnDismissListener) d -> closeInlineSearch());
    }

    private void bindProxyListener(Class<?> dialogClass, Object dialog, String setter, String callbackClassName, Consumer<Object[]> action) {
        try {
            Class<?> callbackClass = Class.forName(callbackClassName);
            Object proxy = Proxy.newProxyInstance(callbackClass.getClassLoader(), new Class<?>[]{callbackClass}, (p, method, args) -> {
                // Object 的 toString/hashCode/equals 也会转发过来，返回 null 会在拆箱时 NPE。
                if (method.getDeclaringClass() == Object.class) return method.invoke(this, args);
                if (method.getDeclaringClass() == callbackClass) action.accept(args);
                return null;
            });
            dialogClass.getMethod(setter, callbackClass).invoke(dialog, proxy);
        } catch (Throwable ignored) {
        }
    }

    /**
     * TV 版弹窗没有 clear()，列表只能追加。所以重搜时若清不掉就整体关掉重开，
     * 否则新一轮结果会接在上一轮后面。
     */
    private void restartInlineSourceSearch(String keyword) {
        if (TextUtils.isEmpty(keyword)) return;
        inlineSearchModel().stopSearch();
        inlineSearchKeyword = keyword;
        if (invokeQuiet(inlineQuickSearchDialog, "clear", new Class<?>[0])) {
            startInlineSourceSearch(keyword);
            return;
        }
        closeInlineSearch();
        inlineSearchClosed = false;
        showInlineQuickSearchDialog(new ArrayList<>());
        startInlineSourceSearch(keyword);
    }

    private void onInlineSearchItemClick(Vod item) {
        if (item == null) return;
        closeInlineSearch();
        Site site = VodConfig.get().getSite(item.getSiteKey());
        if (site == null || site.isEmpty()) return;
        switchSourceDetail(site, item, matchedTmdbItem);
    }

    private void closeInlineSearch() {
        inlineSearchClosed = true;
        // 先摘引用再关弹窗：dismiss 会同步回调 onDismiss -> closeInlineSearch，
        // 留着引用就会重入一层。只置 null 不关弹窗则会让残留结果灌进下一轮。
        Object dialog = inlineQuickSearchDialog;
        inlineQuickSearchDialog = null;
        invokeQuiet(dialog, "dismissAllowingStateLoss", new Class<?>[0]);
        if (inlineSearchViewModel != null) inlineSearchViewModel.stopSearch();
    }

    /**
     * 两个 flavor 的弹窗 API 不完全重叠（如 setProgress 只有 TV 版、clear 只有手机版），
     * 缺方法属于预期差异，返回 false 让调用方走降级路径。
     */
    private static boolean invokeQuiet(Object target, String method, Class<?>[] types, Object... args) {
        if (target == null) return false;
        try {
            target.getClass().getMethod(method, types).invoke(target, args);
            return true;
        } catch (NoSuchMethodException absent) {
            return false;
        } catch (Throwable e) {
            SpiderDebug.log("tmdb-inline", "quick search %s failed errorType=%s", method, e.getClass().getSimpleName());
            return false;
        }
    }

    private void loadPersonDetail(TmdbPerson person) {
        if (metadataSession != null && metadataSession.showPerson(person)) return;
        if (!canMatchTmdb()) {
            Notify.show(getString(R.string.detail_tmdb_need_key));
            return;
        }
        TmdbPersonActivity.start(this, person, getKeyText(), getDetailMode());
    }

    private void openRelatedItem(TmdbItem item) {
        Site site = getCurrentSite();
        if (site == null || site.isEmpty() || !site.isSearchable()) {
            Notify.show(R.string.detail_site_not_searchable);
            return;
        }
        int generation = loadGeneration;
        int searchGeneration = ++sourceSearchGeneration;
        Notify.show(getString(R.string.detail_work_searching, item.getTitle()));
        detailTasks.submit(() -> {
            Vod match = searchCurrentSite(item.getTitle(), site);
            runOnAliveUi(() -> {
                if (generation != loadGeneration || searchGeneration != sourceSearchGeneration) return;
                if (match == null) {
                    Notify.show(getString(R.string.detail_work_global_searching, item.getTitle()));
                    SearchActivity.direct(this, item.getTitle());
                    return;
                }
                openMatchedDetail(site, match, item);
            });
        });
    }

    private void openMatchedDetail(Site site, Vod match, TmdbItem item) {
        if (modeController.isFusionMode()) {
            switchSourceDetail(site, match, item, "");
            return;
        }
        Intent intent = new Intent(this, TmdbDetailActivity.class);
        int detailMode = getDetailMode();
        intent.putExtra("detail_mode", detailMode);
        intent.putExtra("fusion", detailMode == Setting.DETAIL_OPEN_FUSION);
        intent.putExtra("key", site.getKey());
        intent.putExtra("id", match.getId());
        intent.putExtra("name", match.getName());
        intent.putExtra("pic", match.getPic());
        intent.putExtra("mark", "");
        putTmdbItem(intent, item);
        startActivity(intent);
    }

    private void switchSourceDetail(Site site, Vod match, TmdbItem item) {
        switchSourceDetail(site, match, item, sourceSwitchMark());
    }

    private void switchSourceDetail(Site site, Vod match, TmdbItem item, String mark) {
        switchSourceDetail(site, match, item, mark, "", "", "", "", -1, 0, "");
    }

    private void switchSourceDetail(SourceMatch source, TmdbItem item) {
        switchSourceDetail(source.site(), source.vod(), item,
                TextUtils.isEmpty(source.episodeName()) ? sourceSwitchMark() : source.episodeName(),
                source.sourceFlag(), source.sourceFlagKey(), source.episodeName(), source.episodeUrl(),
                source.seasonNumber(), source.resumeHistoryCid(), source.resumeHistoryPayload());
    }

    private void switchSourceDetail(
            Site site,
            Vod match,
            TmdbItem item,
            String mark,
            String playFlag,
            String playFlagKey,
            String playEpisodeName,
            String playEpisodeUrl,
            int seasonNumber,
            int resumeHistoryCid,
            String resumeHistoryPayload) {
        TmdbBundle reusableBundle = canReuseTmdbBundle(item) ? activeTmdbBundle : null;
        Intent intent = new Intent(getIntent());
        intent.putExtra("detail_mode", getDetailMode());
        intent.putExtra("fusion", modeController.isFusionMode());
        intent.putExtra("key", site.getKey());
        intent.putExtra("id", match.getId());
        intent.putExtra("name", match.getName());
        intent.putExtra("pic", match.getPic());
        intent.putExtra("mark", mark);
        intent.removeExtra(EXTRA_PLAY_SEASON_NUMBER);
        intent.removeExtra(EXTRA_PLAY_FLAG);
        intent.removeExtra(EXTRA_PLAY_FLAG_KEY);
        intent.removeExtra(EXTRA_PLAY_EPISODE_NAME);
        intent.removeExtra(EXTRA_PLAY_EPISODE_URL);
        intent.removeExtra(EXTRA_RESUME_FROM_HISTORY);
        intent.removeExtra(EXTRA_RESUME_HISTORY_CID);
        intent.removeExtra(EXTRA_RESUME_HISTORY_KEY);
        if (seasonNumber >= 0) intent.putExtra(EXTRA_PLAY_SEASON_NUMBER, seasonNumber);
        putIntentPlaybackSelection(intent, playFlag, playFlagKey, playEpisodeName, playEpisodeUrl);
        if (!TextUtils.isEmpty(resumeHistoryPayload)
                && HistoryResumePayload.restore(resumeHistoryCid, resumeHistoryPayload) != null) {
            intent.putExtra(EXTRA_RESUME_FROM_HISTORY, true);
            intent.putExtra(EXTRA_RESUME_HISTORY_CID, resumeHistoryCid);
            intent.putExtra(EXTRA_RESUME_HISTORY_KEY, resumeHistoryPayload);
        }
        putTmdbItem(intent, item);
        setIntent(intent);
        resetDetailState();
        loadContent(reusableBundle);
    }

    private String sourceSwitchMark() {
        if (selectedEpisode != null && !TextUtils.isEmpty(selectedEpisode.getName())) return selectedEpisode.getName();
        return getMarkText();
    }

    private boolean canReuseTmdbBundle(@Nullable TmdbItem item) {
        if (activeTmdbBundle == null) return false;
        if (item == null || item.getTmdbId() <= 0 || TextUtils.isEmpty(item.getMediaType())) return true;
        TmdbItem activeItem = activeTmdbBundle.item();
        return activeItem != null && activeItem.getTmdbId() == item.getTmdbId() && item.getMediaType().equals(activeItem.getMediaType());
    }

    private Vod searchCurrentSite(String keyword, Site site) {
        try {
            Result result = SiteApi.searchContent(site, keyword, false, "1");
            return bestVod(result != null ? result.getList() : List.of(), keyword);
        } catch (Throwable e) {
            return null;
        }
    }

    private SourceMatch searchChangeSource(String keyword) {
        SourceMatch savedSource = findSeasonHistorySource();
        if (savedSource != null) return savedSource;
        ExecutorCompletionService<SourceMatch> completion = new ExecutorCompletionService<>(Task.searchExecutor());
        List<Future<SourceMatch>> futures = new ArrayList<>();
        for (Site site : VodConfig.get().getSites()) {
            if (isChangeSourceCandidate(site)) futures.add(completion.submit(() -> searchChangeSource(site, keyword)));
        }
        SourceMatch best = null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Constant.TIMEOUT_SEARCH);
        try {
            for (int i = 0; i < futures.size(); i++) {
                long timeout = deadline - System.nanoTime();
                if (timeout <= 0) break;
                Future<SourceMatch> future = completion.poll(timeout, TimeUnit.NANOSECONDS);
                if (future == null) break;
                SourceMatch match = future.get();
                if (match == null) continue;
                if (best == null || match.score() > best.score()) best = match;
                if (match.score() >= 300) break;
            }
        } catch (Throwable ignored) {
        } finally {
            for (Future<SourceMatch> future : futures) future.cancel(true);
        }
        return best;
    }

    private SourceMatch findSeasonHistorySource() {
        TmdbItem item = matchedTmdbItem != null ? matchedTmdbItem : initialTmdbItem;
        if (item == null || !item.isTv() || item.getTmdbId() <= 0) return null;
        int seasonNumber = currentSeasonSourceScope();
        if (seasonNumber < 0) return null;
        List<SourceMatch> sources = findSeasonHistorySources(item, seasonNumber);
        return sources.isEmpty() ? null : sources.get(0);
    }

    private List<SourceMatch> findSeasonHistorySources(TmdbItem item, int seasonNumber) {
        int cid = history == null ? VodConfig.getCid() : history.getCid();
        List<History> histories = AppDatabase.get().getHistoryDao()
                .findByTmdbIdentity(cid, item.getMediaType(), item.getTmdbId());
        List<TmdbSeasonProgress> snapshots = AppDatabase.get().getTmdbSeasonProgressDao()
                .findByMedia(cid, item.getMediaType(), item.getTmdbId());
        TmdbSeasonMatchCache seasonCache = Setting.getTmdbSeasonMatchCache();
        Map<String, List<TmdbSeasonMatchCache.RouteBinding>> bindingsByRoute =
                seasonCache.indexRouteBindings(item.getTmdbId(), item.getMediaType(), seasonNumber);
        String currentRoute = getKeyText() + AppDatabase.SYMBOL + getIdText();
        List<SourceMatch> result = new ArrayList<>();
        for (History saved : TmdbSeasonSourceAggregator.collect(
                histories, snapshots, seasonCache, cid, item.getMediaType(), item.getTmdbId(), seasonNumber, currentRoute)) {
            if (brokenSources.contains(saved.getSiteKey())) continue;
            Site site = VodConfig.get().getSite(saved.getSiteKey());
            if (site == null || site.isEmpty() || !site.isChangeable()) continue;
            Vod target = new Vod();
            target.setId(saved.getVodId());
            target.setName(saved.getVodName());
            target.setPic(saved.getVodPic());
            target.setRemarks(saved.getVodRemarks());
            target.setYear(saved.getYear());
            target.setTypeName(saved.getTypeName());
            target.setSite(site);
            List<TmdbSeasonMatchCache.RouteBinding> routeBindings = bindingsByRoute.getOrDefault(
                    TmdbSeasonMatchCache.routeIdentity(saved.getSiteKey(), saved.getVodId()), List.of());
            String sourceFlagKey = TmdbUIAdapter.isFlagKey(saved.getSourceBindingKey())
                    ? saved.getSourceBindingKey() : routeBindings
                    .stream()
                    .filter(binding -> TextUtils.isEmpty(saved.getVodFlag())
                            || TextUtils.equals(saved.getVodFlag(), binding.getSourceFlag()))
                    .map(TmdbSeasonMatchCache.RouteBinding::getFlagKey)
                    .findFirst()
                    .orElse("");
            String resumeHistoryPayload = HistoryResumePayload.encode(saved);
            if (HistoryResumePayload.restore(saved.getCid(), resumeHistoryPayload) == null) {
                resumeHistoryPayload = "";
            }
            result.add(new SourceMatch(site, target, 400,
                    saved.getTmdbSeasonNumber(), saved.getVodFlag(),
                    sourceFlagKey,
                    saved.getVodRemarks(), saved.getEpisodeUrl(),
                    saved.getCid(), resumeHistoryPayload));
        }
        return result;
    }

    private int currentSeasonSourceScope() {
        if (selectedSeasonNumber >= 0) return selectedSeasonNumber;
        int mappedSeason = tmdbEpisodeDataSeason(selectedFlag == null ? null : selectedFlag.getEpisodes());
        if (mappedSeason >= 0) return mappedSeason;
        int sourceSeason = sourceTitleSeasonNumber();
        if (sourceSeason >= 0) return sourceSeason;
        if (history != null && history.getTmdbEpisodeNumber() > 0 && history.getTmdbSeasonNumber() >= 0) {
            return history.getTmdbSeasonNumber();
        }
        return -1;
    }

    private SourceMatch searchChangeSource(Site site, String keyword) {
        int bestScore = Integer.MIN_VALUE;
        Vod best = null;
        try {
            Result result = SiteApi.searchContent(site, keyword, true, "1");
            for (Vod item : result != null ? result.getList() : List.<Vod>of()) {
                if (isSameSource(item, site)) continue;
                int score = scoreVod(item, keyword);
                if (score > bestScore) {
                    bestScore = score;
                    best = item;
                }
            }
        } catch (Throwable ignored) {
        }
        return bestScore > 0 ? new SourceMatch(site, best, bestScore) : null;
    }

    private boolean isChangeSourceCandidate(Site site) {
        if (site == null || site.isEmpty() || !site.isSearchable()) return false;
        if (!site.isChangeable()) return false;
        if (brokenSources.contains(site.getKey())) return false;
        return !site.getKey().equals(getKeyText());
    }

    private boolean isSameSource(Vod item, Site site) {
        if (item == null) return true;
        if (getIdText().equals(item.getId()) && getKeyText().equals(site.getKey())) return true;
        return false;
    }

    private Vod bestVod(List<Vod> items, String keyword) {
        if (items == null || items.isEmpty()) return null;
        Vod best = null;
        int score = Integer.MIN_VALUE;
        for (Vod item : items) {
            int current = scoreVod(item, keyword);
            if (current > score) {
                score = current;
                best = item;
            }
        }
        return score > 0 ? best : null;
    }

    private int scoreVod(Vod item, String keyword) {
        if (item == null) return Integer.MIN_VALUE;
        String normalizedKeyword = normalize(keyword);
        String name = normalize(item.getName());
        if (name.isEmpty()) return Integer.MIN_VALUE;
        if (name.equals(normalizedKeyword)) return 300;
        if (name.contains(normalizedKeyword) || normalizedKeyword.contains(name)) return 220;
        String remarks = normalize(item.getRemarks());
        if (!remarks.isEmpty() && (remarks.contains(normalizedKeyword) || normalizedKeyword.contains(remarks))) return 120;
        return 0;
    }

    private TmdbItem chooseTmdbMatch(List<TmdbItem> items, String keyword, @Nullable Vod sourceVod) {
        TmdbItem strict = chooseStrictTmdbMatch(items, keyword, sourceVod);
        if (strict != null || !Setting.isTmdbSmartMatch() || sourceVod == null) return strict;
        TmdbBundle bundle = chooseSmartTmdbBundle(items, keyword, sourceVod);
        return bundle == null ? null : bundle.item();
    }

    private TmdbItem chooseStrictTmdbMatch(List<TmdbItem> items, String keyword, @Nullable Vod sourceVod) {
        // 自动匹配必须保持保守：这里只允许“标题归一化后完全一致”的候选进入评分。
        // 如果站源详情或搜索词里能提取到年份，候选的 TMDB 年份也必须完全同年。
        // 源标题明确带季数时，允许用对应 TMDB 分季首播年匹配根剧集条目。
        // 演员、导演、简介里的主创信息只用于同名候选之间消歧，不允许用来放宽标题或年份规则。
        logTmdbMatch("开始自动匹配：关键词=%s，归一化=%s，站源年份=%d，站源季=%d，是否有站源详情=%s，候选原始数量=%d",
                keyword, normalize(keyword), sourceYear(keyword, sourceVod), sourceSeasonNumber(keyword, sourceVod), sourceVod != null, items == null ? 0 : items.size());
        List<TmdbCandidate> candidates = scoreTmdbCandidates(items, keyword, sourceVod);
        if (candidates.isEmpty()) {
            logTmdbMatch("自动匹配结束：没有严格标题/年份一致的候选，交给手动选择");
            return null;
        }
        if (candidates.size() == 1 && candidates.get(0).titleScore >= 210) {
            logTmdbMatch("自动匹配成功：只有一个严格候选，标题=%s，年份=%d，评分=%d",
                    candidates.get(0).item.getTitle(), tmdbItemYear(candidates.get(0).item), candidates.get(0).score);
            return candidates.get(0).item;
        }
        TmdbCandidate best = candidates.get(0);
        TmdbCandidate second = candidates.size() > 1 ? candidates.get(1) : null;
        int gap = second == null ? best.score : best.score - second.score;
        if (shouldAcceptFirstExactTmdbCandidate(best, second, keyword, sourceVod)) {
            logTmdbMatch("自动匹配成功：同名同分候选采用 TMDB 搜索首位，标题=%s，年份=%d，评分=%d",
                    best.item.getTitle(), tmdbItemYear(best.item), best.score);
            return best.item;
        }
        boolean accepted = best.score >= 360 && gap >= 50;
        logTmdbMatch("自动匹配判定：最佳=%s(%d年, 分=%d)，第二=%s，分差=%d，结果=%s",
                best.item.getTitle(), tmdbItemYear(best.item), best.score, second == null ? "无" : second.item.getTitle() + "(" + second.score + ")", gap, accepted ? "通过" : "不通过");
        return accepted ? best.item : null;
    }

    private boolean shouldAcceptFirstExactTmdbCandidate(TmdbCandidate best, @Nullable TmdbCandidate second, String keyword, @Nullable Vod sourceVod) {
        if (sourceVod != null || best == null || second == null) return false;
        if (best.score != second.score || best.titleScore < 300 || second.titleScore < 300) return false;
        if (TmdbMatchPolicy.shouldDeferPreVodExactTie(best.item, second.item)) return false;
        String normalized = normalize(keyword);
        return normalize(best.item.getTitle()).equals(normalized) && normalize(second.item.getTitle()).equals(normalized);
    }

    private TmdbBundle chooseTmdbBundle(List<TmdbItem> items, String keyword, Vod sourceVod) {
        // 走到这里说明仅靠搜索结果列表还不能稳定选出一个条目。
        // 此时只会对前几个“标题一致、年份一致”的候选拉取 TMDB 详情，
        // 再用站源演员、导演、简介中出现的完整姓名去命中 TMDB 演员/主创。
        // 这样可以解决同名剧缺少年份时的自动消歧，同时避免把《最佳女主角》误匹配成《主角》。
        logTmdbMatch("进入详情消歧：关键词=%s，站源演员=%s，站源导演=%s", keyword, sourceVod.getActor(), sourceVod.getDirector());
        List<TmdbCandidate> candidates = scoreTmdbCandidates(items, keyword, sourceVod);
        if (candidates.isEmpty()) {
            logTmdbMatch("详情消歧结束：没有可消歧候选");
            return Setting.isTmdbSmartMatch() ? chooseSmartTmdbBundle(items, keyword, sourceVod) : null;
        }
        TmdbCandidate best = null;
        TmdbCandidate second = null;
        int count = Math.min(6, candidates.size());
        logTmdbMatch("详情消歧开始拉取候选详情：候选数量=%d，拉取上限=%d", candidates.size(), count);
        JsonObject[] details = fetchDisambiguationDetails(candidates, count);
        TmdbMatchPolicy.SourceKind sourceKind = TmdbMatchPolicy.detectSourceKind(keyword, sourceVod);
        TmdbMatchPolicy.SourceEpisodeEvidence episodeEvidence = TmdbMatchPolicy.extractSourceEpisodeEvidence(keyword, sourceVod);
        for (int i = 0; i < count; i++) {
            TmdbCandidate candidate = candidates.get(i);
            JsonObject detail = details[i];
            if (detail == null) continue;
            try {
                int peopleScore = hasSourcePeople(sourceVod) ? scoreTmdbPeople(detail, sourceVod) : 0;
                int animationScore = TmdbMatchPolicy.animationKindScore(sourceKind, TmdbMatchPolicy.isTmdbAnimation(candidate.item, detail));
                int episodeScore = TmdbMatchPolicy.episodeCountScore(episodeEvidence, candidate.item, detail);
                int splitSeasonScore = TmdbMatchPolicy.splitSeasonDetailScore(tmdbMatchSourceText(keyword, sourceVod), detail);
                int score = candidate.score + peopleScore + animationScore + episodeScore + splitSeasonScore;
                logTmdbMatch("详情消歧候选：标题=%s，年份=%d，基础分=%d，演员主创分=%d，动画分=%d，集数分=%d，分季分=%d，总分=%d",
                        candidate.item.getTitle(), tmdbItemYear(candidate.item), candidate.score, peopleScore, animationScore, episodeScore, splitSeasonScore, score);
                if (animationScore < 0 || episodeScore <= -55) continue;
                TmdbCandidate scored = new TmdbCandidate(candidate.item, candidate.titleScore, score, detail);
                if (best == null || scored.score > best.score) {
                    second = best;
                    best = scored;
                } else if (second == null || scored.score > second.score) {
                    second = scored;
                }
            } catch (Throwable ignored) {
                logTmdbMatch("详情消歧候选打分失败：标题=%s，错误=%s", candidate.item.getTitle(), ignored.getMessage());
            }
        }
        if (best == null || best.detail == null) {
            logTmdbMatch("详情消歧结束：没有成功加载的候选详情");
            return Setting.isTmdbSmartMatch() ? chooseSmartTmdbBundle(items, keyword, sourceVod) : null;
        }
        int gap = second == null ? best.score : best.score - second.score;
        boolean accepted = best.score >= 420 && gap >= 50;
        logTmdbMatch("详情消歧判定：最佳=%s(%d年, 分=%d)，第二=%s，分差=%d，结果=%s",
                best.item.getTitle(), tmdbItemYear(best.item), best.score, second == null ? "无" : second.item.getTitle() + "(" + second.score + ")", gap, accepted ? "通过" : "不通过");
        if (accepted) return loadDisambiguationWinner(best.item);
        return Setting.isTmdbSmartMatch() ? chooseSmartTmdbBundle(items, keyword, sourceVod) : null;
    }

    /**
     * 并行拉取消歧候选的 lite 详情，按候选原顺序返回（失败为 {@code null}）。
     * <p>
     * 每次最多 {@link #DISAMBIGUATION_CONCURRENCY} 个在途请求；打分仍按候选原顺序串行执行，
     * 因此排序、分差判定与改造前完全一致。lite 详情只含 {@code credits}/{@code aggregate_credits}，
     * 人物打分输入不变。
     */
    private JsonObject[] fetchDisambiguationDetails(List<TmdbCandidate> candidates, int count) {
        JsonObject[] details = new JsonObject[count];
        for (int start = 0; start < count; start += DISAMBIGUATION_CONCURRENCY) {
            int end = Math.min(count, start + DISAMBIGUATION_CONCURRENCY);
            List<Future<JsonObject>> futures = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                TmdbItem item = candidates.get(i).item;
                futures.add(detailTasks.submitCallable(Task.largeExecutor(),
                        () -> tmdbService.detailForDisambiguation(item, tmdbConfig)));
            }
            for (int i = start; i < end; i++) {
                TmdbItem item = candidates.get(i).item;
                try {
                    details[i] = futures.get(i - start).get();
                } catch (Throwable e) {
                    logTmdbMatch("详情消歧候选加载失败：标题=%s，错误=%s", item.getTitle(), e.getMessage());
                }
            }
        }
        return details;
    }

    /**
     * 消歧阶段只拿到 lite 详情；最终赢家必须回到完整详情（images/translations/recommendations 等）
     * 才能渲染详情页。完整详情多命中一次 7 天文件缓存时不会产生网络请求。
     */
    @Nullable
    private TmdbBundle loadDisambiguationWinner(TmdbItem item) {
        try {
            return loadTmdbBundle(item);
        } catch (Throwable e) {
            logTmdbMatch("详情消歧赢家完整详情加载失败：标题=%s，错误=%s", item.getTitle(), e.getMessage());
            return null;
        }
    }

    private List<TmdbCandidate> scoreTmdbCandidates(List<TmdbItem> items, String keyword, @Nullable Vod sourceVod) {
        List<TmdbCandidate> candidates = new ArrayList<>();
        if (items == null || items.isEmpty()) return candidates;
        String normalized = normalize(keyword);
        int sourceYear = sourceYear(keyword, sourceVod);
        int sourceSeason = sourceSeasonNumber(keyword, sourceVod);
        for (TmdbItem item : items) {
            // 第一层过滤只看标题是否完全一致，不做 contains、相似度、首尾包含等近似判断。
            int titleScore = scoreTmdbTitle(item, normalized);
            if (titleScore <= 0) {
                logTmdbMatch("候选过滤：标题不一致，关键词=%s，候选=%s，候选年份=%d", keyword, item.getTitle(), tmdbItemYear(item));
                continue;
            }
            int itemYear = tmdbItemYear(item);
            boolean seasonYearMatched = false;
            // 第二层过滤看年份：只要站源侧有年份，TMDB 侧必须同年；源标题带季数时，可用对应季年份命中根剧集。
            if (sourceYear > 0 && itemYear != sourceYear) {
                seasonYearMatched = tmdbSeasonYearMatches(item, sourceSeason, sourceYear);
                if (!seasonYearMatched) {
                    logTmdbMatch("候选过滤：年份不一致，关键词=%s，候选=%s，站源年份=%d，TMDB年份=%d，站源季=%d", keyword, item.getTitle(), sourceYear, itemYear, sourceSeason);
                    continue;
                }
            }
            int yearScore = seasonYearMatched ? 120 : scoreTmdbYear(item, sourceYear);
            int seasonScore = seasonYearMatched ? 60 : 0;
            int typeScore = scoreTmdbMediaType(item, sourceVod);
            int creditScore = scoreTmdbPeople(item, sourceVod);
            int score = titleScore + yearScore + seasonScore + typeScore + creditScore;
            logTmdbMatch("候选保留：标题=%s，媒体=%s，年份=%d，站源季=%d，季年匹配=%s，标题分=%d，年份分=%d，季分=%d，类型分=%d，已有职员分=%d，总分=%d",
                    item.getTitle(), item.getMediaType(), itemYear, sourceSeason, seasonYearMatched, titleScore, yearScore, seasonScore, typeScore, creditScore, score);
            candidates.add(new TmdbCandidate(item, titleScore, score, null));
        }
        candidates.sort((a, b) -> Integer.compare(b.score, a.score));
        return candidates;
    }

    @Nullable
    private TmdbBundle chooseSmartTmdbBundle(List<TmdbItem> items, String keyword, @Nullable Vod sourceVod) {
        if (items == null || items.isEmpty()) return null;
        List<TmdbCandidate> candidates = scoreSmartTmdbCandidates(items, keyword, sourceVod);
        if (candidates.isEmpty()) {
            logTmdbMatch("智能匹配结束：没有可用候选");
            return null;
        }
        List<TmdbCandidate> scored = new ArrayList<>();
        int count = Math.min(6, candidates.size());
        logTmdbMatch("智能匹配开始拉取候选详情：关键词=%s，候选数量=%d，拉取上限=%d", keyword, candidates.size(), count);
        JsonObject[] details = fetchDisambiguationDetails(candidates, count);
        List<TmdbItem> candidateItems = new ArrayList<>(count);
        for (int i = 0; i < count; i++) candidateItems.add(candidates.get(i).item);
        int sourceYear = sourceYear(keyword, sourceVod);
        boolean hasAnimationConflict = TmdbMatchPolicy.hasAnimationVsLiveActionConflict(candidateItems, details);
        boolean suppressFreshness = TmdbMatchPolicy.shouldSuppressFreshness(hasAnimationConflict, sourceYear);
        TmdbMatchPolicy.SourceKind sourceKind = TmdbMatchPolicy.detectSourceKind(keyword, sourceVod);
        TmdbMatchPolicy.SourceEpisodeEvidence episodeEvidence = TmdbMatchPolicy.extractSourceEpisodeEvidence(keyword, sourceVod);
        for (int i = 0; i < count; i++) {
            TmdbCandidate candidate = candidates.get(i);
            JsonObject detail = details[i];
            if (detail == null) continue;
            try {
                int animationScore = TmdbMatchPolicy.animationKindScore(sourceKind, TmdbMatchPolicy.isTmdbAnimation(candidate.item, detail));
                int episodeScore = TmdbMatchPolicy.episodeCountScore(episodeEvidence, candidate.item, detail);
                if (animationScore < 0 || episodeScore <= -55) continue;
                int baseSmartYear = Math.max(0, scoreTmdbSmartYear(candidate.item, sourceYear));
                int activeYearBonus = (sourceYear > 0 && tmdbItemYear(candidate.item) < sourceYear)
                        ? Math.max(0, TmdbMatchPolicy.activeBroadcastYearBonus(sourceYear, candidate.item, detail) - baseSmartYear) : 0;
                if (sourceYear > 0 && baseSmartYear == 0 && activeYearBonus == 0) continue;
                int freshnessAdjustment = suppressFreshness ? -scoreTmdbFreshness(candidate.item) : 0;
                int detailScore = scoreTmdbCountry(detail, sourceVod)
                        + scoreTmdbPeople(detail, sourceVod)
                        + animationScore
                        + episodeScore
                        + activeYearBonus
                        + freshnessAdjustment
                        + TmdbMatchPolicy.splitSeasonDetailScore(tmdbMatchSourceText(keyword, sourceVod), detail);
                int score = candidate.score + detailScore;
                logTmdbMatch("智能匹配候选：标题=%s，媒体=%s，年份=%d，基础分=%d，动画分=%d，集数分=%d，在播年分=%d，近期修正=%d，详情分=%d，总分=%d",
                        candidate.item.getTitle(), candidate.item.getMediaType(), tmdbItemYear(candidate.item), candidate.score, animationScore, episodeScore, activeYearBonus, freshnessAdjustment, detailScore, score);
                scored.add(new TmdbCandidate(candidate.item, candidate.titleScore, score, detail));
            } catch (Throwable ignored) {
                logTmdbMatch("智能匹配候选打分失败：标题=%s，错误=%s", candidate.item.getTitle(), ignored.getMessage());
            }
        }
        if (scored.isEmpty()) {
            logTmdbMatch("智能匹配结束：没有成功加载详情的候选");
            return null;
        }
        scored.sort((a, b) -> Integer.compare(b.score, a.score));
        TmdbCandidate best = scored.get(0);
        TmdbCandidate second = scored.size() > 1 ? scored.get(1) : null;
        int gap = second == null ? best.score : best.score - second.score;
        boolean accepted = best.score >= smartAcceptScore(sourceYear) && (gap >= 25 || (!hasAnimationConflict && isUniqueNewest(best, scored, sourceYear)));
        logTmdbMatch("智能匹配判定：最佳=%s(%d年, 分=%d)，第二=%s，分差=%d，动画冲突=%s，结果=%s",
                best.item.getTitle(), tmdbItemYear(best.item), best.score, second == null ? "无" : second.item.getTitle() + "(" + second.score + ")", gap, hasAnimationConflict, accepted ? "通过" : "不通过");
        return accepted ? loadDisambiguationWinner(best.item) : null;
    }

    private List<TmdbCandidate> scoreSmartTmdbCandidates(List<TmdbItem> items, String keyword, @Nullable Vod sourceVod) {
        List<TmdbCandidate> candidates = new ArrayList<>();
        String normalized = normalize(keyword);
        int sourceYear = sourceYear(keyword, sourceVod);
        List<TmdbItem> exactTitleItems = new ArrayList<>();
        for (TmdbItem item : items) {
            if (scoreTmdbSmartTitle(item, normalized) > 0) exactTitleItems.add(item);
        }
        boolean hasAnimationConflict = TmdbMatchPolicy.hasAnimationVsLiveActionConflict(exactTitleItems, null);
        for (TmdbItem item : items) {
            int titleScore = scoreTmdbSmartTitle(item, normalized);
            if (titleScore <= 0) {
                logTmdbMatch("智能候选过滤：标题差异过大，关键词=%s，候选=%s，候选年份=%d", keyword, item.getTitle(), tmdbItemYear(item));
                continue;
            }
            int yearScore = scoreTmdbSmartYear(item, sourceYear);
            if (sourceYear > 0 && yearScore < 0) {
                if (TmdbMatchPolicy.shouldRetainOlderTvCandidate(sourceYear, tmdbItemYear(item), item, keyword, sourceVod, hasAnimationConflict)) {
                    yearScore = 0;
                } else {
                    logTmdbMatch("智能候选过滤：年份差异过大，关键词=%s，候选=%s，站源年份=%d，TMDB年份=%d", keyword, item.getTitle(), sourceYear, tmdbItemYear(item));
                    continue;
                }
            }
            int freshnessScore = sourceYear > 0 ? 0 : scoreTmdbFreshness(item);
            int typeScore = scoreTmdbMediaType(item, sourceVod);
            int creditScore = scoreTmdbPeople(item, sourceVod);
            int voteScore = scoreTmdbVote(item);
            int score = titleScore + yearScore + freshnessScore + typeScore + creditScore + voteScore;
            logTmdbMatch("智能候选保留：标题=%s，媒体=%s，年份=%d，标题分=%d，年份分=%d，近期分=%d，类型分=%d，已有职员分=%d，评分分=%d，总分=%d",
                    item.getTitle(), item.getMediaType(), tmdbItemYear(item), titleScore, yearScore, freshnessScore, typeScore, creditScore, voteScore, score);
            candidates.add(new TmdbCandidate(item, titleScore, score, null));
        }
        candidates.sort((a, b) -> Integer.compare(b.score, a.score));
        return candidates;
    }

    private int scoreTmdbSmartTitle(TmdbItem item, String normalizedKeyword) {
        int strict = scoreTmdbTitle(item, normalizedKeyword);
        if (strict > 0) return strict;
        int year = tmdbItemYear(item);
        String cleaned = year > 0 ? removeYearFromTitle(item.getTitle(), year) : cleanTmdbSearchQuery(item.getTitle());
        return normalize(cleaned).equals(normalizedKeyword) ? 280 : 0;
    }

    private int scoreTmdbSmartYear(TmdbItem item, int sourceYear) {
        if (sourceYear <= 0) return 0;
        int itemYear = tmdbItemYear(item);
        if (itemYear <= 0) return -20;
        int diff = Math.abs(itemYear - sourceYear);
        if (diff == 0) return 120;
        if (diff == 1) return 70;
        return -1;
    }

    private int scoreTmdbFreshness(TmdbItem item) {
        int year = tmdbItemYear(item);
        if (year <= 0) return 0;
        int age = LocalDateTime.now().getYear() - year;
        if (age <= 0) return 80;
        if (age == 1) return 70;
        if (age <= 3) return 55;
        if (age <= 5) return 45;
        if (age <= 10) return 30;
        return 15;
    }

    private int scoreTmdbVote(TmdbItem item) {
        Matcher matcher = Pattern.compile("评分\\s*([0-9](?:\\.[0-9])?)").matcher(item.getSubtitle());
        double vote = 0;
        if (matcher.find()) {
            try {
                vote = Double.parseDouble(matcher.group(1));
            } catch (Throwable ignored) {
            }
        }
        if (vote >= 8.0) return 20;
        if (vote >= 7.0) return 12;
        if (vote >= 6.0) return 5;
        return 0;
    }

    private int scoreTmdbCountry(JsonObject detail, @Nullable Vod sourceVod) {
        Set<String> preferred = preferredCountryCodes(sourceVod);
        Set<String> countries = tmdbCountryCodes(detail);
        if (countries.isEmpty()) return 0;
        boolean explicit = hasExplicitCountryPreference(sourceVod);
        for (String code : preferred) if (countries.contains(code)) return explicit ? 120 : 45;
        return explicit ? -60 : 0;
    }

    private Set<String> preferredCountryCodes(@Nullable Vod sourceVod) {
        Set<String> codes = explicitCountryCodes(sourceVod);
        if (!codes.isEmpty()) return codes;
        return Set.of("CN");
    }

    private boolean hasExplicitCountryPreference(@Nullable Vod sourceVod) {
        return !explicitCountryCodes(sourceVod).isEmpty();
    }

    private Set<String> explicitCountryCodes(@Nullable Vod sourceVod) {
        Set<String> codes = new HashSet<>();
        if (sourceVod == null) return codes;
        String text = normalize(sourceVod.getArea() + " " + sourceVod.getTypeName() + " " + sourceVod.getRemarks() + " " + sourceVod.getName());
        addCountryCode(codes, text, "CN", "中国", "中國", "大陆", "大陸", "内地", "內地", "国产", "國產", "华语", "華語");
        addCountryCode(codes, text, "HK", "香港", "港剧", "港劇");
        addCountryCode(codes, text, "TW", "台湾", "台灣", "台剧", "台劇");
        addCountryCode(codes, text, "JP", "日本", "日剧", "日劇", "日影", "日漫");
        addCountryCode(codes, text, "KR", "韩国", "韓國", "韩剧", "韓劇", "韩影", "韓影");
        addCountryCode(codes, text, "US", "美国", "美國", "美剧", "美劇", "欧美", "歐美");
        addCountryCode(codes, text, "GB", "英国", "英國", "英剧", "英劇");
        addCountryCode(codes, text, "TH", "泰国", "泰國", "泰剧", "泰劇");
        addCountryCode(codes, text, "IN", "印度");
        return codes;
    }

    private void addCountryCode(Set<String> codes, String text, String code, String... words) {
        for (String word : words) {
            if (!text.contains(normalize(word))) continue;
            codes.add(code);
            return;
        }
    }

    private Set<String> tmdbCountryCodes(JsonObject detail) {
        Set<String> codes = new HashSet<>();
        for (JsonElement element : array(detail, "origin_country")) {
            if (element.isJsonPrimitive()) codes.add(element.getAsString().toUpperCase(Locale.ROOT));
        }
        for (JsonElement element : array(detail, "production_countries")) {
            if (!element.isJsonObject()) continue;
            JsonObject country = element.getAsJsonObject();
            String code = string(country, "iso_3166_1").toUpperCase(Locale.ROOT);
            if (!TextUtils.isEmpty(code)) codes.add(code);
            String name = normalize(string(country, "name"));
            if (name.contains("china") || name.contains("中国") || name.contains("中國") || name.contains("大陆") || name.contains("大陸") || name.contains("内地") || name.contains("內地")) codes.add("CN");
        }
        return codes;
    }

    private int smartAcceptScore(int sourceYear) {
        return sourceYear > 0 ? 390 : 335;
    }

    private boolean isUniqueNewest(TmdbCandidate best, List<TmdbCandidate> candidates, int sourceYear) {
        if (sourceYear > 0 || best.titleScore < 300) return false;
        int bestYear = tmdbItemYear(best.item);
        if (bestYear <= 0) return false;
        for (TmdbCandidate candidate : candidates) {
            if (candidate == best) continue;
            int year = tmdbItemYear(candidate.item);
            if (year >= bestYear && candidate.score >= best.score - 10) return false;
        }
        return true;
    }

    private int scoreTmdbTitle(TmdbItem item, String normalizedKeyword) {
        // 标题分只给完全一致的结果。这里故意不支持“候选包含关键词”，防止短标题误吸附长标题。
        String title = normalize(item.getTitle());
        if (TextUtils.isEmpty(title) || TextUtils.isEmpty(normalizedKeyword)) return 0;
        if (title.equals(normalizedKeyword)) return 300;
        return 0;
    }

    private int scoreTmdbYear(TmdbItem item, int sourceYear) {
        // 年份只允许同年加分；不同年已经在候选过滤阶段剔除，不做近似年份匹配。
        if (sourceYear <= 0) return 0;
        return tmdbItemYear(item) == sourceYear ? 120 : 0;
    }

    private int tmdbItemYear(TmdbItem item) {
        // 搜索结果里的年份通常在副标题中，例如“剧集 · 2026-05-10 · 评分 9.2”。
        // 如果副标题没有年份，再从标题兜底提取，兼容站源或接口返回的特殊格式。
        int year = firstYear(item.getSubtitle());
        return year > 0 ? year : firstYear(item.getTitle());
    }

    private boolean tmdbSeasonYearMatches(TmdbItem item, int seasonNumber, int sourceYear) {
        if (item == null || seasonNumber <= 0 || sourceYear <= 0 || !"tv".equalsIgnoreCase(item.getMediaType())) return false;
        try {
            JsonObject detail = tmdbService.detail(item, tmdbConfig);
            int seasonYear = tmdbSeasonYear(detail, seasonNumber);
            boolean matched = seasonYear == sourceYear;
            logTmdbMatch("候选季年%s：标题=%s，季=%d，站源年份=%d，TMDB季年份=%d",
                    matched ? "命中" : "未命中", item.getTitle(), seasonNumber, sourceYear, seasonYear);
            return matched;
        } catch (Throwable ignored) {
            logTmdbMatch("候选季年检查失败：标题=%s，季=%d，错误=%s", item.getTitle(), seasonNumber, ignored.getMessage());
            return false;
        }
    }

    private int tmdbSeasonYear(JsonObject detail, int seasonNumber) {
        try {
            for (JsonElement element : array(detail, "seasons")) {
                try {
                    if (!element.isJsonObject()) continue;
                    JsonObject object = element.getAsJsonObject();
                    if (!object.has("season_number") || object.get("season_number").isJsonNull()) continue;
                    if (object.get("season_number").getAsInt() != seasonNumber) continue;
                    int year = firstYear(string(object, "air_date"));
                    return year > 0 ? year : firstYear(string(object, "name"));
                } catch (ClassCastException e) {
                    android.util.Log.e("TmdbDetailActivity", "ClassCastException in tmdbSeasonYear parsing element: " + e.getMessage());
                } catch (Throwable e) {
                    android.util.Log.e("TmdbDetailActivity", "Error parsing season element: " + e.getMessage());
                }
            }
        } catch (Throwable e) {
            android.util.Log.e("TmdbDetailActivity", "Error in tmdbSeasonYear: " + e.getMessage(), e);
        }
        return 0;
    }

    private int scoreTmdbMediaType(TmdbItem item, @Nullable Vod sourceVod) {
        // 类型只做轻量加减分，不作为放宽条件：标题/年份不一致的候选不会走到这里。
        if (sourceVod == null) return 0;
        // 站源类型名在繁体界面已被 Vod.trans() 转成繁体。这里先做简繁归一（压成繁体）再判断，
        // 关键词也只写繁体形：归一后简体「电视剧」与繁体「電視劇」落到同一个串，两种界面都能命中。
        String type = normalize(sourceVod.getTypeName() + " " + sourceVod.getRemarks());
        if (TextUtils.isEmpty(type)) return 0;
        boolean tv = type.contains("劇") || type.contains("集") || type.contains("連續") || type.contains("電視劇");
        boolean movie = type.contains("電影") || type.contains("影片");
        if (tv && "tv".equalsIgnoreCase(item.getMediaType())) return 20;
        if (movie && "movie".equalsIgnoreCase(item.getMediaType())) return 20;
        if ((tv && "movie".equalsIgnoreCase(item.getMediaType())) || (movie && "tv".equalsIgnoreCase(item.getMediaType()))) return -30;
        return 0;
    }

    private int scoreTmdbPeople(TmdbItem item, @Nullable Vod sourceVod) {
        // 部分入口会带有 credit 信息，此处只做低权重加分；主要的演员/主创消歧在详情拉取后完成。
        if (sourceVod == null) return 0;
        String text = normalize(sourceVod.getActor() + " " + sourceVod.getDirector() + " " + sourceVod.getContent());
        String credit = normalize(item.getCredit());
        if (TextUtils.isEmpty(text) || TextUtils.isEmpty(credit)) return 0;
        return text.contains(credit) || credit.contains(text) ? 80 : 0;
    }

    private int scoreTmdbPeople(JsonObject detail, Vod sourceVod) {
        // 用 TMDB 详情里的演员和主创完整姓名，去站源演员、导演、简介中查找。
        // 命中越多，说明同名候选越可能是同一部作品；但它只负责同名候选排序，不负责扩大候选范围。
        if (sourceVod == null) return 0;
        String source = normalize(sourceVod.getActor() + " " + sourceVod.getDirector() + " " + sourceVod.getContent());
        if (TextUtils.isEmpty(source)) return 0;
        int score = 0;
        int hits = 0;
        for (TmdbPerson person : tmdbService.cast(detail, tmdbConfig)) {
            if (hits >= 3) break;
            String name = normalize(person.getName());
            if (name.length() < 2 || !source.contains(name)) continue;
            logTmdbMatch("演员命中：%s，角色/说明=%s，加分=80", person.getName(), person.getSubtitle());
            score += 80;
            hits++;
        }
        for (TmdbPerson person : tmdbService.creators(detail, tmdbConfig)) {
            if (hits >= 4) break;
            String name = normalize(person.getName());
            if (name.length() < 2 || !source.contains(name)) continue;
            logTmdbMatch("主创命中：%s，职位=%s，加分=70", person.getName(), person.getSubtitle());
            score += 70;
            hits++;
        }
        return score;
    }

    private boolean hasSourcePeople(@Nullable Vod sourceVod) {
        // 没有演员、导演、简介时，无法做可靠的人名消歧，继续弹出手动选择更稳妥。
        if (sourceVod == null) return false;
        return !TextUtils.isEmpty(sourceVod.getActor()) || !TextUtils.isEmpty(sourceVod.getDirector()) || !TextUtils.isEmpty(sourceVod.getContent());
    }

    private String tmdbMatchSourceText(String keyword, @Nullable Vod sourceVod) {
        StringBuilder builder = new StringBuilder(Objects.toString(keyword, ""));
        if (sourceVod != null) {
            builder.append(' ').append(Objects.toString(sourceVod.getName(), ""));
            builder.append(' ').append(Objects.toString(sourceVod.getRemarks(), ""));
        }
        builder.append(' ').append(getNameText());
        return builder.toString();
    }

    private int sourceYear(String keyword, @Nullable Vod sourceVod) {
        // 年份优先取站源详情字段；如果站源没有年份，再从标题或搜索词里提取。
        // 这样网盘/站源标题里带“2026”的情况，也能参与严格同年判断。
        int year = sourceVod == null ? 0 : firstYear(sourceVod.getYear());
        if (year > 0) return year;
        year = sourceVod == null ? 0 : firstYear(sourceVod.getName());
        if (year > 0) return year;
        year = firstYear(getNameText());
        return year > 0 ? year : firstYear(keyword);
    }

    private int sourceSeasonNumber(String keyword, @Nullable Vod sourceVod) {
        int number = sourceVod == null ? -1 : sourceSeasonNumber(sourceVod.getName());
        if (number >= 0) return number;
        number = sourceSeasonNumber(getNameText());
        return number >= 0 ? number : sourceSeasonNumber(keyword);
    }

    @Nullable
    private SplitYearQuery splitYearQuery(String keyword, @Nullable Vod sourceVod) {
        int year = sourceYear(keyword, sourceVod);
        if (year <= 0) return null;
        List<String> sources = new ArrayList<>();
        if (!TextUtils.isEmpty(keyword)) sources.add(keyword);
        if (sourceVod != null && !TextUtils.isEmpty(sourceVod.getName())) sources.add(sourceVod.getName());
        if (!TextUtils.isEmpty(getNameText())) sources.add(getNameText());
        for (String source : sources) {
            if (firstYear(source) != year) continue;
            String query = removeYearFromTitle(source, year);
            if (TextUtils.isEmpty(query) || normalize(query).equals(normalize(source))) continue;
            logTmdbMatch("标题拆年：原始=%s，标题=%s，年份=%d", source, query, year);
            return new SplitYearQuery(query, year);
        }
        return null;
    }

    private String removeYearFromTitle(String text, int year) {
        String cleaned = Objects.toString(text, "").replaceAll("(?<!\\d)" + year + "(?!\\d)", " ");
        cleaned = cleaned.replaceAll("[\\[【「『(（]\\s*[\\]】」』)）]", " ");
        cleaned = cleaned.replaceAll("[._\\-+]+", " ");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        cleaned = cleaned.replaceAll("^[\\s:：,，.。·|/\\\\]+|[\\s:：,，.。·|/\\\\]+$", "");
        return cleanTmdbSearchQuery(cleaned);
    }

    private int firstYear(String text) {
        // 只识别 1900-2099 的四位年份，避免把集数、清晰度、评分等数字误当年份。
        Matcher matcher = Pattern.compile("(19\\d{2}|20\\d{2})").matcher(Objects.toString(text, ""));
        while (matcher.find()) {
            int year = Integer.parseInt(matcher.group(1));
            if (year >= 1900 && year <= 2099) return year;
        }
        return 0;
    }

    private void logTmdbMatch(String format, Object... args) {
        SpiderDebug.log("tmdb-match", format, args);
    }

    private int firstSeasonNumber(JsonObject detail) {
        try {
            JsonArray seasons = array(detail, "seasons");
            int fallback = -1;
            for (JsonElement element : seasons) {
                try {
                    if (!element.isJsonObject()) continue;
                    JsonObject object = element.getAsJsonObject();
                    if (!object.has("season_number") || object.get("season_number").isJsonNull()) continue;
                    int number = object.get("season_number").getAsInt();
                    if (number > 0) return number;
                    if (fallback == -1) fallback = number;
                } catch (ClassCastException e) {
                    android.util.Log.e("TmdbDetailActivity", "ClassCastException in firstSeasonNumber: " + e.getMessage());
                } catch (Throwable e) {
                    android.util.Log.e("TmdbDetailActivity", "Error parsing season in firstSeasonNumber: " + e.getMessage());
                }
            }
            return fallback;
        } catch (Throwable e) {
            android.util.Log.e("TmdbDetailActivity", "Error in firstSeasonNumber: " + e.getMessage(), e);
            return -1;
        }
    }

    private Map<Integer, Integer> seasonEpisodeCounts(JsonObject detail) {
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        JsonArray seasons = array(detail, "seasons");
        for (JsonElement element : seasons) addSeasonCount(counts, element, true);
        if (counts.isEmpty()) for (JsonElement element : seasons) addSeasonCount(counts, element, false);
        return counts;
    }

    private void addSeasonCount(Map<Integer, Integer> counts, JsonElement element, boolean regularOnly) {
        try {
            if (!element.isJsonObject()) return;
            JsonObject object = element.getAsJsonObject();
            if (!object.has("season_number") || object.get("season_number").isJsonNull()) return;
            int number = object.get("season_number").getAsInt();
            if (regularOnly && number <= 0) return;
            int count = object.has("episode_count") && !object.get("episode_count").isJsonNull() ? object.get("episode_count").getAsInt() : 0;
            counts.put(number, count);
        } catch (ClassCastException e) {
            android.util.Log.e("TmdbDetailActivity", "ClassCastException in addSeasonCount: " + e.getMessage());
        } catch (Throwable e) {
            android.util.Log.e("TmdbDetailActivity", "Error in addSeasonCount: " + e.getMessage());
        }
    }

    private String normalize(String text) {
        return plainNormalize(canonicalTitle(text));
    }

    /**
     * 只做标点/空白/大小写归一，不做简繁转换。噪声词表与类型关键词都是简体字形，
     * 一旦吃到简繁归一就会整体失配，因此这些判定必须继续走这里。
     */
    private String plainNormalize(String text) {
        return Objects.toString(text, "").replaceAll("[\\s·•:：\\-_/\\\\|()（）\\[\\]【】]+", "").trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 站源标题在繁体界面会被 Vod.trans() 逐字转繁，而 TMDB 返回的标题字形由 TmdbConfig.language
     * 决定（默认 zh-CN，简体）。两侧字形不同时逐字符比较必然失败，所以比较前统一压到繁体一侧。
     * 方向只能单向转繁：t2s 存在 10 组「多简对一繁」坍缩，会把余罪/强势/线上等常用简体词改坏。
     * 必须显式传 pass=false，Trans.s2t(String) 在简体态会短路返回原文而假绿。
     */
    private static String canonicalTitle(String text) {
        return Trans.s2t(false, Objects.toString(text, ""));
    }

    private String cleanTmdbSearchQuery(String text) {
        String raw = Objects.toString(text, "").trim();
        if (TextUtils.isEmpty(raw)) return "";
        String cleaned = raw;
        // TMDB 搜索词清洗只负责去掉资源站常见附加信息，不改变后面的严格匹配规则。
        // 例如“怪奇物语 第五季 [臻彩]”会搜“怪奇物语”，但候选标题仍必须等于“怪奇物语”。
        cleaned = cleaned.replaceAll("(?i)\\.(mkv|mp4|avi|mov|wmv|flv|rmvb|ts|m2ts)$", "");
        cleaned = removeNoiseBrackets(cleaned);
        cleaned = cleaned.replaceAll("(?i)\\b(S\\d{1,2}|Season\\s*\\d{1,2})\\b", " ");
        cleaned = cleaned.replaceAll("第\\s*[一二三四五六七八九十百零〇两0-9]+\\s*[季部]", " ");
        cleaned = cleaned.replaceAll("第\\s*[一二三四五六七八九十百零〇两0-9]+\\s*[集话話]", " ");
        cleaned = cleaned.replaceAll("(全|共|更新至|更至|连载至|連載至)\\s*[0-9一二三四五六七八九十百零〇]+\\s*[集话話]", " ");
        cleaned = cleaned.replaceAll("(?i)\\b(4K|8K|1080P|2160P|720P|HDR|HDR10|DV|WEB[- ]?DL|BluRay|BDRip|Remux|HEVC|H\\.?265|H\\.?264|x265|x264|AAC|DTS|DDP?5?\\.?1|Atmos|NF|Netflix|AMZN|DSNP)\\b", " ");
        cleaned = cleaned.replaceAll("(?i)(?<!\\d)(?:24|25|30|50|60|120)\\s*(?:fps|帧)(?![\\u4e00-\\u9fffA-Za-z0-9])", " ");
        cleaned = cleaned.replaceAll("(更新至|更至|连载至|連載至)\\s*$", " ");
        cleaned = cleaned.replaceAll("(国语版|国配版|普通话版|粤语版|台语版|闽南语版|原声版|配音版|中字版|字幕版|台版|台灣版|台湾版|港版|港澳版|大陆版|內地版|内地版|中国版|中國版|泰版|泰国版|泰國版|韩版|韩国版|韓國版|日版|日本版|美版|美国版|美國版|英版|英国版|英國版)", " ");
        cleaned = cleaned.replaceAll("(真彩|臻彩|高码|高码率|高碼|高碼率|无水印|無水印|无台标|無台標|国语|國語|国配|國配|国粤|國粵|粤语|粵語|中字|字幕|内封|內封|简繁|簡繁|双语|雙語|官中|杜比|合集|全集|完结|完結|未删减|未刪減|加长版|加長版|修复版|修復版)", " ");
        cleaned = cleaned.replaceAll("[._\\-+]+", " ");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        cleaned = cleaned.replaceAll("^[\\s:：,，.。·|/\\\\]+|[\\s:：,，.。·|/\\\\]+$", "");
        cleaned = TmdbMatchPolicy.cleanAnnualSuffix(cleaned);
        if (TextUtils.isEmpty(cleaned)) cleaned = raw;
        if (!raw.equals(cleaned)) logTmdbMatch("搜索词清洗：原始=%s，清洗后=%s", raw, cleaned);
        return cleaned;
    }

    private String removeNoiseBrackets(String text) {
        Matcher matcher = Pattern.compile("[\\[【「『(（]([^\\]】」』)）]{1,40})[\\]】」』)）]").matcher(text);
        StringBuffer buffer = new StringBuffer();
        while (matcher.find()) {
            String value = matcher.group(1);
            matcher.appendReplacement(buffer, isTmdbNoiseTag(value) ? " " : Matcher.quoteReplacement(matcher.group()));
        }
        matcher.appendTail(buffer);
        return buffer.toString();
    }

    private boolean isTmdbNoiseTag(String text) {
        // 归一后再比：资源站标签在繁体界面是「高碼/無水印/連載至」，只写一套繁体词表即可同时覆盖两种字形。
        String value = normalize(text);
        if (TextUtils.isEmpty(value)) return true;
        return value.matches("(?i).*(4k|8k|1080p|2160p|720p|hdr|hdr10|dv|webdl|bluray|bdrip|remux|hevc|h265|h264|x265|x264|aac|dts|ddp|atmos|nf|netflix|amzn|dsnp).*")
                || value.matches(".*(真彩|臻彩|高碼|高碼率|無水印|無台標|國語|國配|國粵|粵語|中字|字幕|內封|簡繁|雙語|官中|杜比|合集|全集|完結|未刪減|加長版|修復版).*")
                || value.matches(".*(國語版|國配版|普通話版|粵語版|台語版|閩南語版|原聲版|配音版|中字版|字幕版|台版|台灣版|港版|港澳版|大陸版|內地版|中國版|泰版|泰國版|韓版|韓國版|日版|日本版|美版|美國版|英版|英國版).*");
    }

    private Flag findInitialFlag(List<Flag> flags) {
        String requestedEpisodeUrl = getIntentPlaybackEpisodeUrl();
        String requestedFlagKey = getIntentPlaybackFlagKey();
        String requestedFlag = getIntentPlaybackFlag();
        Flag requested = TmdbUIAdapter.selectPlaybackFlag(
                flags, requestedFlagKey, requestedEpisodeUrl, requestedFlag);
        if (requested != null) return requested;
        // 用户在详情页显式切过的线路优先于历史记录：History.vodFlag 只在起播且有进度时才写，
        // 「切了线路没起播」或「从播放器返回后再切」都落不到库里，重进就会退回第一条线路。
        Flag preferred = findPreferredFlag(flags);
        if (preferred != null) return preferred;
        Flag selected = history == null ? null : TmdbUIAdapter.selectPlaybackFlag(
                flags, history.getSourceBindingKey(), history.getEpisodeUrl(), history.getVodFlag());
        return selected == null ? flags.get(0) : selected;
    }

    /**
     * 读取独立落盘的线路偏好。稳定键（线路名#索引）优先，避免同名线路串号；
     * 源站线路顺序变化后稳定键失效，退化用线路名匹配。
     */
    private Flag findPreferredFlag(List<Flag> flags) {
        FlagPreferenceCache.FlagPreference preference =
                FlagPreferenceCache.get().get(getKeyText(), getIdText());
        if (preference == null) return null;
        // 稳定键精确命中同名线路中的某一条。
        String stableKey = preference.getStableKey();
        if (!TextUtils.isEmpty(stableKey)) {
            for (int i = 0; i < flags.size(); i++) {
                if (TextUtils.equals(stableKey, TmdbUIAdapter.flagKey(flags.get(i), i))) return flags.get(i);
            }
        }
        // 源站线路增删导致索引漂移时退化用线路名匹配。
        String flagName = preference.getFlagName();
        if (TextUtils.isEmpty(flagName)) return null;
        for (Flag flag : flags) {
            if (flag != null && TextUtils.equals(flagName, flag.getFlag())) return flag;
        }
        return null;
    }

    /**
     * 记录用户显式选中的线路。不依赖播放状态，切一下就落盘。
     */
    private void savePreferredFlag(Flag flag) {
        if (flag == null) return;
        int index = TmdbUIAdapter.flagIndex(vod == null ? null : vod.getFlags(), flag);
        // 索引未知时不写稳定键：Flag.stableKey 会把 -1 夹成 0，留下一个会命中首条线路的假键。
        String stableKey = index < 0 ? "" : TmdbUIAdapter.flagKey(flag, index);
        FlagPreferenceCache.get().put(getKeyText(), getIdText(), stableKey, flag.getFlag());
        Task.execute(() -> FlagPreferenceCache.get().save());
    }

    private Episode findIntentPlaybackEpisode(Flag flag) {
        if (flag == null || flag.getEpisodes() == null || flag.getEpisodes().isEmpty()) return null;
        Episode byUrl = findEpisodeByUrl(getIntentPlaybackEpisodeUrl(), flag.getEpisodes());
        if (byUrl != null) return byUrl;
        String requestedFlagKey = getIntentPlaybackFlagKey();
        int index = TmdbUIAdapter.flagIndex(vod == null ? null : vod.getFlags(), flag);
        if (!TextUtils.isEmpty(requestedFlagKey)
                && !TextUtils.equals(requestedFlagKey, TmdbUIAdapter.flagKey(flag, index))) return null;
        String requestedFlag = getIntentPlaybackFlag();
        if (TextUtils.isEmpty(requestedFlagKey) && !TextUtils.isEmpty(requestedFlag)
                && !TextUtils.equals(requestedFlag, flag.getFlag())) return null;
        String requestedName = getIntentPlaybackEpisodeName();
        return TextUtils.isEmpty(requestedName) ? findFolderPlaybackEpisode(flag.getEpisodes()) : flag.find(requestedName, false);
    }

    private Episode findFolderPlaybackEpisode(List<Episode> episodes) {
        String mark = getMarkText();
        if (isResumeFromHistory() || TextUtils.isEmpty(mark)
                || !TextUtils.isEmpty(getIntentPlaybackFlag()) || !TextUtils.isEmpty(getIntentPlaybackFlagKey())
                || !TextUtils.isEmpty(getIntentPlaybackEpisodeName()) || !TextUtils.isEmpty(getIntentPlaybackEpisodeUrl())) return null;
        // 普通备注不是选集请求；同名不同 URL 也不能仅凭文件名确定版本。
        Episode matched = null;
        for (Episode episode : episodes) {
            if (!mark.equalsIgnoreCase(episode.getName())) continue;
            if (matched != null && !TextUtils.equals(matched.getUrl(), episode.getUrl())) return null;
            matched = episode;
        }
        return matched;
    }

    private MaterialButton createChipButton(String text) {
        MaterialButton button = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(text);
        button.setCheckable(false);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setInsetLeft(0);
        button.setInsetRight(0);
        button.setMaxWidth(ResUtil.dp2px(CHIP_MAX_WIDTH_DP));
        button.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        button.setMarqueeRepeatLimit(-1);
        button.setHorizontallyScrolling(true);
        button.setSingleLine(true);
        button.setTextColor(getColor(android.R.color.white));
        applyChipPadding(button);
        FlexboxLayout.LayoutParams params = new FlexboxLayout.LayoutParams(FlexboxLayout.LayoutParams.WRAP_CONTENT, FlexboxLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 12, 12);
        button.setLayoutParams(params);
        return button;
    }

    private void setChipState(MaterialButton button, boolean selected) {
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        button.setTextColor(colors.primary);
        // 必须走 backgroundTint 通道，不能用 setBackgroundColor。
        // setBackgroundColor 只把颜色写进当前那个 MaterialShapeDrawable 实例，
        // 而 Material 之后会因 inset/圆角/测量变化重建背景，重建时用的是
        // backgroundTint 字段（这些代码新建的按钮该字段仍是透明），于是填充被
        // 悄悄丢回全透明——线路与选集 chip 因此只剩描边、没有底色，压在亮色剧照
        // 上就看不清。setBackgroundTintList 写的是那个持久字段，重建后依然生效，
        // 这也是同一页里选集「第 N 季」按钮一直有底色的原因。
        button.setBackgroundTintList(ColorStateList.valueOf(selected ? colors.chipActive : colors.chip));
        button.setOnFocusChangeListener(null);
        applyChipFocus(button, selected, button.hasFocus(), colors);
        button.setOnFocusChangeListener((view, focused) -> applyChipFocus(button, selected, focused, colors));
    }

    private void applyChipFocus(MaterialButton button, boolean selected, boolean focused, ThemeColors colors) {
        button.setSelected(!Util.isLeanback() || selected || focused);
        button.setStrokeWidth(focused ? focusRingWidthPx() : ResUtil.dp2px(selected ? 2 : CHIP_STROKE_DP));
        button.setStrokeColor(ColorStateList.valueOf(focused ? focusStroke() : (selected ? colors.accent : colors.line)));
        // 描边/底色只改 MaterialShapeDrawable，不会重写 View padding（material 1.14.0 里只有
        // setInsets/updateButtonShape/loadFromAttributes 会调动它），所以这里无需再回写内边距。
    }

    private void applyChipPadding(MaterialButton button) {
        int horizontal = ResUtil.dp2px(CHIP_PADDING_H_DP);
        int vertical = ResUtil.dp2px(CHIP_PADDING_V_DP);
        button.setPadding(horizontal, vertical, horizontal, vertical);
    }

    private void styleMetaChips() {
        if (binding == null || binding.metaContainer == null) return;
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        for (int i = 0; i < binding.metaContainer.getChildCount(); i++) {
            View child = binding.metaContainer.getChildAt(i);
            if (!(child instanceof TextView chip)) continue;
            chip.setTextColor(colors.primary);
            GradientDrawable background = new GradientDrawable();
            background.setColor(colors.chip);
            background.setCornerRadius(999f);
            background.setStroke(1, colors.line);
            chip.setBackground(background);
        }
    }

    private void addMetaChip(String text) {
        if (TextUtils.isEmpty(text)) return;
        text = normalizeImdbBrand(text);
        ThemeColors colors = lightTheme ? ThemeColors.light() : ThemeColors.dark();
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextColor(colors.primary);
        chip.setTextSize(11f);
        chip.setPadding(16, 8, 16, 8);
        GradientDrawable background = new GradientDrawable();
        background.setColor(colors.chip);
        background.setCornerRadius(999f);
        background.setStroke(1, colors.line);
        chip.setBackground(background);
        FlexboxLayout.LayoutParams params = new FlexboxLayout.LayoutParams(FlexboxLayout.LayoutParams.WRAP_CONTENT, FlexboxLayout.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 10, 10);
        chip.setLayoutParams(params);
        binding.metaContainer.addView(chip);
    }

    private String normalizeImdbBrand(String text) {
        if (TextUtils.isEmpty(text)) return text;
        if (text.regionMatches(true, 0, "imdb", 0, 4)) return "IMDB" + text.substring(4);
        return text.replace("IMDb", "IMDB");
    }

    private String buildSubtitle() {
        return TmdbDetailLabels.headerSubtitle(releaseDate());
    }

    private TmdbEpisodeInfo tmdbEpisodeInfo() {
        int sourceSeason = currentSeasonContextNumber();
        if (cachedEpisodeInfo == null
                || cachedEpisodeInfoItem != matchedTmdbItem
                || cachedEpisodeInfoDetail != matchedTmdbDetail
                || cachedEpisodeInfoSeason != sourceSeason) {
            String mediaType = matchedTmdbItem == null ? "" : matchedTmdbItem.getMediaType();
            cachedEpisodeInfo = TmdbEpisodeInfo.from(mediaType, matchedTmdbDetail, sourceSeason);
            cachedEpisodeInfoItem = matchedTmdbItem;
            cachedEpisodeInfoDetail = matchedTmdbDetail;
            cachedEpisodeInfoSeason = sourceSeason;
        }
        return cachedEpisodeInfo;
    }

    private String releaseDate() {
        if (matchedTmdbDetail == null) return hasTmdbOverview() ? tmdbItemYear() : vod.getYear();
        return string(matchedTmdbDetail, "first_air_date", "release_date");
    }

    private TmdbItem playbackTmdbItem() {
        if (matchedTmdbItem == null) return null;
        return new TmdbItem(
                matchedTmdbItem.getTmdbId(),
                matchedTmdbItem.getMediaType(),
                matchedTmdbTitle(),
                buildSubtitle(),
                displayOverview(),
                TextUtils.isEmpty(matchedTmdbItem.getPosterUrl()) ? vod.getPic() : matchedTmdbItem.getPosterUrl(),
                matchedTmdbItem.getBackdropUrl(),
                matchedTmdbItem.getCredit(),
                matchedTmdbItem.getRating(),
                matchedTmdbItem.getOriginalLanguage(),
                matchedTmdbItem.getOriginCountry(),
                matchedTmdbItem.getGenreIds(),
                matchedTmdbItem.getDepartment(),
                matchedTmdbItem.getTmdbRating(),
                matchedTmdbItem.getDoubanRating(),
                matchedTmdbItem.getRecommendationReason());
    }

    private Vod playbackTmdbVod() {
        if (vod == null) return null;
        Vod item = new Vod();
        item.setName(playbackHistoryName());
        item.setContent(displayOverview());
        item.setPic(playbackHistoryPic());
        item.setYear(yearLabel());
        item.setArea(coalesce(firstCountry(), vod.getArea()));
        item.setTypeName(coalesce(firstGenre(), vod.getTypeName()));
        item.setDirector(coalesce(firstCrew("Director"), vod.getDirector()));
        item.setActor(coalesce(castNames(), vod.getActor()));
        item.setRemarks(coalesce(tmdbEpisodeInfo().detailText(this), getMarkText(), vod.getRemarks()));
        return item;
    }

    private String castNames() {
        List<String> names = new ArrayList<>();
        for (TmdbPerson person : detailCastItems) {
            String name = person.getName();
            if (TextUtils.isEmpty(name) || names.contains(name)) continue;
            names.add(name);
            if (names.size() >= 8) break;
        }
        return TextUtils.join(" / ", names);
    }

    private String yearLabel() {
        String date = releaseDate();
        if (!TextUtils.isEmpty(date) && date.length() >= 4) return date.substring(0, 4);
        return vod == null ? "" : vod.getYear();
    }

    private String metaYear() {
        if (matchedTmdbDetail != null) return yearLabel();
        if (hasTmdbOverview()) return tmdbItemYear();
        return vod == null ? "" : vod.getYear();
    }

    private String ratingLabel() {
        if (matchedTmdbDetail == null || !matchedTmdbDetail.has("vote_average") || matchedTmdbDetail.get("vote_average").isJsonNull()) return "";
        return getString(R.string.detail_score, String.format(Locale.US, "%.1f", matchedTmdbDetail.get("vote_average").getAsDouble()));
    }

    private boolean hasTmdbOverview() {
        return !TextUtils.isEmpty(tmdbOverview());
    }

    private String displayOverview() {
        String overview = tmdbOverview();
        if (TextUtils.isEmpty(overview) && vod != null) overview = vod.getContent();
        return TextUtils.isEmpty(overview) ? "" : overview.trim();
    }

    private String tmdbOverview() {
        String overview = matchedTmdbDetail == null ? "" : tmdbService.translatedOverview(matchedTmdbDetail, tmdbConfig);
        if (TextUtils.isEmpty(overview) && matchedTmdbItem != null) overview = matchedTmdbItem.getOverview();
        return TextUtils.isEmpty(overview) ? "" : overview.trim();
    }

    private String tmdbItemYear() {
        if (matchedTmdbItem == null) return "";
        String subtitle = matchedTmdbItem.getSubtitle();
        return !TextUtils.isEmpty(subtitle) && subtitle.length() >= 4 ? subtitle.substring(0, 4) : "";
    }

    private String certificationLabel() {
        if (matchedTmdbDetail == null) return "";
        boolean tv = matchedTmdbItem != null && "tv".equalsIgnoreCase(matchedTmdbItem.getMediaType());
        JsonArray results = tv ? array(matchedTmdbDetail, "content_ratings", "results") : array(matchedTmdbDetail, "release_dates", "results");
        String region = regionFromLanguage(tmdbConfig == null ? "" : tmdbConfig.getLanguage());
        String value = certificationForRegion(results, region, tv);
        if (TextUtils.isEmpty(value)) value = certificationForRegion(results, "US", tv);
        if (TextUtils.isEmpty(value)) value = firstCertification(results, tv);
        return TmdbDetailLabels.certificationLabel(value);
    }

    private String certificationForRegion(JsonArray results, String region, boolean tv) {
        try {
            if (TextUtils.isEmpty(region)) return "";
            for (JsonElement element : results) {
                try {
                    if (!element.isJsonObject()) continue;
                    JsonObject object = element.getAsJsonObject();
                    if (!region.equalsIgnoreCase(string(object, "iso_3166_1"))) continue;
                    return tv ? string(object, "rating") : firstReleaseCertification(object);
                } catch (ClassCastException e) {
                    android.util.Log.e("TmdbDetailActivity", "ClassCastException in certificationForRegion element: " + e.getMessage());
                } catch (Throwable e) {
                    android.util.Log.e("TmdbDetailActivity", "Error parsing certification element: " + e.getMessage());
                }
            }
        } catch (Throwable e) {
            android.util.Log.e("TmdbDetailActivity", "Error in certificationForRegion: " + e.getMessage(), e);
        }
        return "";
    }

    private String firstCertification(JsonArray results, boolean tv) {
        for (JsonElement element : results) {
            if (!element.isJsonObject()) continue;
            String value = tv ? string(element.getAsJsonObject(), "rating") : firstReleaseCertification(element.getAsJsonObject());
            if (!TextUtils.isEmpty(value)) return value;
        }
        return "";
    }

    private String firstReleaseCertification(JsonObject object) {
        for (JsonElement release : array(object, "release_dates")) {
            if (!release.isJsonObject()) continue;
            String value = string(release.getAsJsonObject(), "certification");
            if (!TextUtils.isEmpty(value)) return value;
        }
        return "";
    }

    private String regionFromLanguage(String language) {
        if (TextUtils.isEmpty(language)) return "";
        int separator = language.indexOf('-');
        return separator >= 0 && separator + 1 < language.length() ? language.substring(separator + 1).toUpperCase(Locale.ROOT) : "";
    }

    private String getMediaTypeLabel() {
        if (matchedTmdbItem == null) return "";
        return "tv".equalsIgnoreCase(matchedTmdbItem.getMediaType()) ? getString(R.string.detail_media_tv) : getString(R.string.detail_media_movie);
    }

    private String firstGenre() {
        JsonArray genres = array(matchedTmdbDetail, "genres");
        for (JsonElement element : genres) {
            if (element.isJsonObject()) {
                String name = string(element.getAsJsonObject(), "name");
                if (!TextUtils.isEmpty(name)) return name;
            }
        }
        return vod == null ? "" : vod.getTypeName();
    }

    private String firstCountry() {
        JsonArray countries = array(matchedTmdbDetail, "production_countries");
        for (JsonElement element : countries) {
            if (element.isJsonObject()) {
                String name = string(element.getAsJsonObject(), "name");
                if (!TextUtils.isEmpty(name)) return name;
            }
        }
        JsonArray origins = array(matchedTmdbDetail, "origin_country");
        for (JsonElement element : origins) {
            if (element.isJsonPrimitive() && !TextUtils.isEmpty(element.getAsString())) return element.getAsString();
        }
        return vod == null ? "" : vod.getArea();
    }

    private String firstCrew(String job) {
        JsonArray crew = array(matchedTmdbDetail, "credits", "crew");
        for (JsonElement element : crew) {
            if (!element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            if (job.equalsIgnoreCase(string(object, "job"))) return string(object, "name");
        }
        return "";
    }

    private JsonArray array(JsonObject object, String... keys) {
        JsonElement current = object;
        for (String key : keys) {
            if (current == null || !current.isJsonObject()) return new JsonArray();
            JsonObject currentObject = current.getAsJsonObject();
            if (!currentObject.has(key) || currentObject.get(key).isJsonNull()) return new JsonArray();
            current = currentObject.get(key);
        }
        return current != null && current.isJsonArray() ? current.getAsJsonArray() : new JsonArray();
    }

    private JsonObject object(JsonObject object, String... keys) {
        JsonElement current = object;
        for (String key : keys) {
            if (current == null || !current.isJsonObject()) return null;
            JsonObject currentObject = current.getAsJsonObject();
            if (!currentObject.has(key) || currentObject.get(key).isJsonNull()) return null;
            current = currentObject.get(key);
        }
        return current != null && current.isJsonObject() ? current.getAsJsonObject() : null;
    }

    private String string(JsonObject object, String... keys) {
        for (String key : keys) {
            if (object != null && object.has(key) && !object.get(key).isJsonNull()) {
                String value = object.get(key).getAsString();
                if (!TextUtils.isEmpty(value)) return value.trim();
            }
        }
        return "";
    }

    private String coalesce(String... values) {
        for (String value : values) if (!TextUtils.isEmpty(value)) return value;
        return "";
    }

    private Site getCurrentSite() {
        if (isOriginSession()) return mOrigin.site();
        Site site = vod != null ? vod.getSite() : null;
        if (site != null && !site.isEmpty()) return site;
        Site fallback = VodConfig.get().getSite(getKeyText());
        return fallback.isEmpty() ? null : fallback;
    }

    private static boolean isShortDramaSiteEnabled(String key) {
        Site site = VodConfig.get().getSite(key);
        return Setting.isShortDramaSiteEnabled(key, site == null ? "" : site.getName());
    }

    private boolean isShortDramaSource() {
        Site site = getCurrentSite();
        return Setting.isShortDramaSiteEnabled(site == null ? getKeyText() : site.getKey(), site == null ? "" : site.getName());
    }

    private String getSiteName() {
        Site site = getCurrentSite();
        return site == null ? getKeyText() : site.getDisplayName();
    }

    private String getHistoryKey() {
        if (isOriginSession()) return mOrigin.historyKey();
        return getKeyText() + AppDatabase.SYMBOL + getIdText() + AppDatabase.SYMBOL + VodConfig.getCid();
    }

    private void syncDanmakuCompatHistory() {
        mHistory = history;
    }

    @androidx.annotation.Keep
    private String getKey() {
        return getKeyText();
    }

    @androidx.annotation.Keep
    private String getId() {
        return getIdText();
    }

    @androidx.annotation.Keep
    private String getName() {
        return getNameText();
    }

    @androidx.annotation.Keep
    private String getPic() {
        return getPicText();
    }

    @androidx.annotation.Keep
    private String getMark() {
        return getMarkText();
    }

    @androidx.annotation.Keep
    private Site getSite() {
        Site site = getCurrentSite();
        return site == null ? new Site() : site;
    }

    @androidx.annotation.Keep
    private Flag getFlag() {
        return selectedFlag == null ? new Flag() : selectedFlag;
    }

    @androidx.annotation.Keep
    private Episode getEpisode() {
        return selectedEpisode == null ? new Episode() : selectedEpisode;
    }

    @androidx.annotation.Keep
    private History getHistory() {
        return mHistory == null ? history : mHistory;
    }

    private boolean isResumeFromHistory() {
        return getIntent().getBooleanExtra(EXTRA_RESUME_FROM_HISTORY, false);
    }

    private History getIntentResumeHistory() {
        String key = Objects.toString(getIntent().getStringExtra(EXTRA_RESUME_HISTORY_KEY), "");
        if (key.isEmpty()) return null;
        return HistoryResumePayload.restore(
                getIntent().getIntExtra(EXTRA_RESUME_HISTORY_CID, VodConfig.getCid()), key);
    }

    private String getIntentPlaybackFlag() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_PLAY_FLAG), "");
    }

    private String getIntentPlaybackFlagKey() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_PLAY_FLAG_KEY), "");
    }

    private String getIntentPlaybackEpisodeName() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_PLAY_EPISODE_NAME), "");
    }

    private String getIntentPlaybackEpisodeUrl() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_PLAY_EPISODE_URL), "");
    }

    private int getIntentPlaybackSeasonNumber() {
        return getIntent().getIntExtra(EXTRA_PLAY_SEASON_NUMBER, -1);
    }

    private String getKeyText() {
        return Objects.toString(getIntent().getStringExtra("key"), "");
    }

    private String getIdText() {
        return Objects.toString(getIntent().getStringExtra("id"), "");
    }

    private String getNameText() {
        return Objects.toString(getIntent().getStringExtra("name"), "");
    }

    private String getPicText() {
        return Objects.toString(getIntent().getStringExtra("pic"), "");
    }

    private String getTmdbPosterText() {
        return TmdbImageSelector.originalUrl(Objects.toString(getIntent().getStringExtra("tmdb_poster"), ""));
    }

    private String getBackdropText() {
        return Objects.toString(getIntent().getStringExtra("tmdb_backdrop"), "");
    }

    private String getMarkText() {
        return Objects.toString(getIntent().getStringExtra("mark"), "");
    }

    private TmdbItem getIntentTmdbItem() {
        int tmdbId = getIntent().getIntExtra("tmdb_id", 0);
        String mediaType = Objects.toString(getIntent().getStringExtra("tmdb_media_type"), "");
        if (tmdbId <= 0 || TextUtils.isEmpty(mediaType)) return null;
        return new TmdbItem(
                tmdbId,
                mediaType,
                Objects.toString(getIntent().getStringExtra("tmdb_title"), ""),
                Objects.toString(getIntent().getStringExtra("tmdb_subtitle"), ""),
                Objects.toString(getIntent().getStringExtra("tmdb_overview"), ""),
                Objects.toString(getIntent().getStringExtra("tmdb_poster"), ""),
                Objects.toString(getIntent().getStringExtra("tmdb_backdrop"), ""),
                Objects.toString(getIntent().getStringExtra("tmdb_credit"), ""));
    }

    private record TmdbLoadResult(TmdbBundle bundle, List<TmdbItem> searchItems) {
    }

    private record AutoTmdbMatch(@Nullable TmdbItem item, List<TmdbItem> items) {
    }

    private record SplitYearQuery(String query, int year) {
    }

    private record SplitYearSearch(String query, int year, List<TmdbItem> items) {
    }

    private record SourceEpisodeSeason(String name, int season) {
    }

    private record EpisodePosition(int season, int number) {
    }

    private record SourceMatch(
            Site site,
            Vod vod,
            int score,
            int seasonNumber,
            String sourceFlag,
            String sourceFlagKey,
            String episodeName,
            String episodeUrl,
            int resumeHistoryCid,
            String resumeHistoryPayload) {

        private SourceMatch(Site site, Vod vod, int score) {
            this(site, vod, score, -1, "", "", "", "", 0, "");
        }
    }

    /** 消歧候选的 lite 详情（只用于打分）；赢家再取完整详情渲染。 */
    private record TmdbCandidate(TmdbItem item, int titleScore, int score, @Nullable JsonObject detail) {
    }

    private record RatingChipTag(String platform, int color) {
    }

    private record ThemeColors(int background, int panel, int control, int chip, int chipActive, int line, int lineStrong, int primary, int secondary, int muted, int body, int accent, int play, int backdropShade) {

        static ThemeColors dark() {
            return new ThemeColors(
                    0xFF0F141A,
                    0xA6141B23,
                    0xFF2B3743,
                    0x332B3743,
                    0x6630A86B,
                    0x26FFFFFF,
                    0x4DFFFFFF,
                    0xFFFFFFFF,
                    0xCCFFFFFF,
                    0x99FFFFFF,
                    0xE6FFFFFF,
                    0xFF7EE7A2,
                    0xFF2CC56F,
                    0x180F141A
            );
        }

        static ThemeColors light() {
            return new ThemeColors(
                    0xFFF3F6F9,
                    0xAFFFFFFF,
                    0xFFE7EDF3,
                    0xFFEAF0F5,
                    0xFFE5F7EC,
                    0x33424B57,
                    0x66424B57,
                    0xFF12202D,
                    0xCC12202D,
                    0x9912202D,
                    0xE612202D,
                    0xFF1D8F5A,
                    0xFF20B866,
                    0x00F7FAFC
            );
        }

        static ThemeColors cinema(boolean light) {
            TmdbCinemaTheme.Palette palette = TmdbCinemaTheme.palette(light);
            return new ThemeColors(
                    palette.background(),
                    palette.panel(),
                    palette.control(),
                    palette.chip(),
                    palette.chipActive(),
                    palette.line(),
                    palette.lineStrong(),
                    palette.primary(),
                    palette.secondary(),
                    palette.muted(),
                    palette.body(),
                    palette.accent(),
                    palette.play(),
                    palette.backdropShade()
            );
        }
    }
}
