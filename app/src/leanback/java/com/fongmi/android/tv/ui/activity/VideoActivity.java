package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.media.AudioManager;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.HorizontalScrollView;
import android.widget.RelativeLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.core.widget.NestedScrollView;
import androidx.appcompat.widget.LinearLayoutCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.leanback.widget.VerticalGridView;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.mpvplayer.MpvPlayer;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;
import com.bumptech.glide.request.transition.Transition;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.AdBlockStatsStore;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.AdDetectionRequest;
import com.fongmi.android.tv.bean.AdDetectionResult;
import com.fongmi.android.tv.bean.AiConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.EpisodePositionCache;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.FlagPreferenceCache;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.novel.NovelRouter;
import com.fongmi.android.tv.ui.helper.EpisodeSeasonSnapshot;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbEpisode;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbSourcePayload;
import com.fongmi.android.tv.bean.TmdbVideo;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.bean.UserAdRule;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityVideoBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.CustomTarget;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.playback.vod.VodPlaybackController;
import com.fongmi.android.tv.playback.vod.VodArtworkState;
import com.fongmi.android.tv.player.exo.NextEpisodePreload;
import com.fongmi.android.tv.model.SearchProgress;
import com.fongmi.android.tv.playback.PlaybackEventCollector;
import com.fongmi.android.tv.playback.HistoryResumePayload;
import com.fongmi.android.tv.playback.origin.OriginHistoryPlayback;
import com.fongmi.android.tv.playback.SubtitleRestoreCoordinator;
import com.fongmi.android.tv.player.IntroSkipKinds;
import com.fongmi.android.tv.player.IntroSkipPlayback;
import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackExperimentPolicy;
import com.fongmi.android.tv.player.PlaybackResourceClassifier;
import com.fongmi.android.tv.player.PlayerHelper;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.QualityLineFallback;
import com.fongmi.android.tv.player.TrickplayStore;
import com.fongmi.android.tv.player.lut.LutPreset;
import com.fongmi.android.tv.player.lut.LutStore;
import com.fongmi.android.tv.service.AiAdDetectionService;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.service.IntroSkipService;
import com.fongmi.android.tv.service.OmdbService;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerButtonSetting;
import com.fongmi.android.tv.setting.MultiThreadProxySetting;
import com.fongmi.android.tv.setting.PlaybackExperimentSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.FlagSwitchPlaybackPolicy;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteSearchScope;
import com.fongmi.android.tv.theme.PlaybackMenuScrim;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.setting.DetailRuntimeModePolicy;
import com.fongmi.android.tv.setting.TmdbSitePolicy;
import com.fongmi.android.tv.setting.TmdbSourceState;
import com.fongmi.android.tv.title.MediaTitleLearningExample;
import com.fongmi.android.tv.title.MediaTitleRequest;
import com.fongmi.android.tv.subtitle.SubtitlePlaybackSession;
import com.fongmi.android.tv.following.Following;
import com.fongmi.android.tv.following.FollowingPlaybackBridge;
import com.fongmi.android.tv.following.FollowingScheduler;
import com.fongmi.android.tv.following.FollowingSettings;
import com.fongmi.android.tv.following.FollowingSource;
import com.fongmi.android.tv.ui.activity.SearchActivity;
import com.fongmi.android.tv.ui.adapter.ArrayAdapter;
import com.fongmi.android.tv.ui.adapter.BackdropAdapter;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.fongmi.android.tv.ui.adapter.RelateAdapter;
import com.fongmi.android.tv.ui.dialog.RelateGridDialog;
import com.fongmi.android.tv.ui.adapter.ParseAdapter;
import com.fongmi.android.tv.ui.adapter.PartAdapter;
import com.fongmi.android.tv.ui.adapter.QualityAdapter;
import com.fongmi.android.tv.ui.adapter.QuickAdapter;
import com.fongmi.android.tv.ui.audio.AudioPlaybackResolver;
import com.fongmi.android.tv.ui.custom.CustomKeyDownVod;
import com.fongmi.android.tv.ui.custom.SeekPreviewStrip;
import com.fongmi.android.tv.ui.custom.CustomMovement;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.fongmi.android.tv.ui.custom.PlayerOsdController;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.ui.helper.DetailLineFolder;
import com.fongmi.android.tv.ui.dialog.CodecCapabilityDialog;
import com.fongmi.android.tv.ui.dialog.PlaybackSpeedDialog;
import com.fongmi.android.tv.ui.dialog.PlayerSheetLayout;
import com.fongmi.android.tv.ui.dialog.ContentDialog;
import com.fongmi.android.tv.ui.dialog.AdRuleEditDialog;
import com.fongmi.android.tv.ui.dialog.DanmakuDialog;
import com.fongmi.android.tv.ui.dialog.EpisodeListDialog;
import com.fongmi.android.tv.ui.dialog.MultiThreadProxyDialog;
import com.fongmi.android.tv.ui.dialog.QuickSearchDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleSearchDialog;
import com.fongmi.android.tv.ui.dialog.TmdbSearchDialog;
import com.fongmi.android.tv.ui.dialog.TitleDialog;
import com.fongmi.android.tv.ui.dialog.TrackDialog;
import com.fongmi.android.tv.ui.helper.EpisodeDisplayPolicy;
import com.fongmi.android.tv.ui.helper.EpisodeCardImagePolicy;
import com.fongmi.android.tv.ui.helper.EpisodeRangePolicy;

import com.fongmi.android.tv.ui.helper.EpisodeSeasonPolicy;
import com.fongmi.android.tv.ui.helper.SourceEpisodeSeasonCache;
import com.fongmi.android.tv.ui.helper.PlayerControlFocusHelper;
import com.fongmi.android.tv.ui.helper.TouchOptimizationHelper;
import com.fongmi.android.tv.ui.helper.TmdbEpisodeGridPolicy;
import com.fongmi.android.tv.ui.helper.TmdbMatchPolicy;
import com.fongmi.android.tv.ui.helper.TmdbNavigation;
import com.fongmi.android.tv.ui.helper.TmdbBundle;
import com.fongmi.android.tv.ui.helper.DetailMetadataSession;
import com.fongmi.android.tv.metadata.MetadataComments.Kind;
import com.fongmi.android.tv.metadata.MetadataCommentsState;
import com.fongmi.android.tv.metadata.MetadataDetailContent;
import com.fongmi.android.tv.ui.custom.MetadataCommentsView;
import com.google.android.material.textview.MaterialTextView;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.provider.TmdbMetadataProvider;
import com.fongmi.android.tv.ui.helper.TmdbSourceAdapter;
import com.fongmi.android.tv.ui.helper.TmdbSourceAvailability;
import com.fongmi.android.tv.ui.helper.TmdbSourcePayloadParser;
import com.fongmi.android.tv.ui.helper.TmdbVideoPlayback;
import com.fongmi.android.tv.ui.helper.VodEventGuard;
import com.fongmi.android.tv.ui.player.VodPlayerChrome;
import com.fongmi.android.tv.ui.player.VodPlayerUiController;
import com.fongmi.android.tv.ui.player.VodPlayerUiHost;
import com.fongmi.android.tv.ui.player.ShortDramaQueueCoordinator;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.utils.ActivityLaunch;
import com.fongmi.android.tv.utils.AudioUtil;
import com.fongmi.android.tv.utils.BrightnessPolicy;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.EpisodeHistoryTitleResolver;
import com.fongmi.android.tv.utils.EpisodeTitleFormatter;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.PictureUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PiP;
import com.fongmi.android.tv.utils.PushParser;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Sniffer;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.TmdbDetailCache;
import com.fongmi.android.tv.utils.TmdbLanguagePolicy;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.VodDetailCache;
import com.github.catvod.crawler.SpiderDebug;
import com.github.bassaer.library.MDColor;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import android.animation.ObjectAnimator;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import androidx.appcompat.app.AlertDialog;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.palette.graphics.Palette;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.fongmi.android.tv.bean.CastVideo;
import com.fongmi.android.tv.player.diagnostic.PanEndpointParser;
import com.fongmi.android.tv.player.karaoke.KaraokeController;
import com.fongmi.android.tv.player.karaoke.KaraokePitchTrackGenerator;
import com.fongmi.android.tv.player.karaoke.KaraokeResult;
import com.fongmi.android.tv.player.karaoke.KaraokeTrackRepository;
import com.fongmi.android.tv.player.lyrics.AudioPlaylistStore;
import com.fongmi.android.tv.player.lyrics.LyricsController;
import com.fongmi.android.tv.player.lyrics.LyricsLine;
import com.fongmi.android.tv.player.lyrics.LyricsRequest;
import com.fongmi.android.tv.player.lyrics.LyricsRepository;
import com.fongmi.android.tv.player.lyrics.LyricsResult;
import com.fongmi.android.tv.player.lut.LutSetting;
import com.fongmi.android.tv.player.mpv.MpvConfigStore;
import com.fongmi.android.tv.setting.LyricsSetting;
import com.fongmi.android.tv.ui.custom.FlagSelectionListener;
import com.fongmi.android.tv.ui.custom.AudioPlayerBackgroundDrawable;
import com.fongmi.android.tv.ui.custom.KaraokeResultView;
import com.fongmi.android.tv.ui.dialog.CastDialog;
import com.fongmi.android.tv.ui.dialog.ControlDialog;
import com.fongmi.android.tv.ui.dialog.PanNetworkDiagnosticDialog;
import com.fongmi.android.tv.ui.dialog.PlayerKernelDialog;
import com.fongmi.android.tv.ui.dialog.PlaybackSettingDialog;
import com.fongmi.android.tv.ui.dialog.QuickSearchDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleDialog;
import com.fongmi.android.tv.ui.dialog.TitleDialog;
import com.fongmi.android.tv.ui.dialog.TimerDialog;
import com.fongmi.android.tv.utils.Traffic;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

public class VideoActivity extends PlaybackActivity implements com.fongmi.android.tv.plugin.hiker.HikerPlay.Refresher, CustomKeyDownVod.Listener, TrackDialog.Listener, ArrayAdapter.OnClickListener, FlagAdapter.OnClickListener, EpisodeAdapter.OnClickListener, QualityAdapter.OnClickListener, QuickAdapter.OnClickListener, ParseAdapter.OnClickListener, Clock.Callback, SubtitlePlaybackSession.Host, com.fongmi.android.tv.ui.host.TmdbDetailHost, ControlDialog.Listener, DanmakuDialog.Host, CastDialog.Listener, com.fongmi.android.tv.ui.novel.NovelReaderHost {
    /**
     * 用户拖拽 seek 时加载圈的最小可见时长。
     *
     * <p>必须盖过一个完整的网速采样间隔（{@code setTraffic} 每秒一跳），因为读数是由
     * 相邻两次采样的字节差算出的：窗口短于一跳就永远只能拿到没有间隔的首跳（空白）。
     * 取 1.2s 留出余量，避免收圈与首跳采样同帧竞争。
     */
    /**
     * seek 生效判定的位置容差。与 {@code CustomSeekView} 的落地判定同量级（1.5s），
     * 覆盖「seek 落到关键帧」时目标与真实位置的小偏差。
     */
    private static final long SEEK_PROGRESS_REACH_TOLERANCE_MS = 1500L;
    /** seek 窗口重判间隔：位置一落到目标就收，不再等一秒一跳的网速 ticker。 */
    private static final long SEEK_PROGRESS_RECHECK_MS = 150L;
    /** seek 窗口的绝对上限：信号缺失（引擎不推进位置）时兜底收圈，防止永久转圈。 */
    private static final long SEEK_PROGRESS_CEILING_MS = 3000L;
    /** 上限重挂次数：片源尚未准备完（总时长 0）时最多再等这么多轮，共约 12 秒。 */
    private static final int MAX_SEEK_PROGRESS_CEILING_REARMS = 3;
    /**
     * 首帧兜底放行时长：READY 之后这么久还没收到首帧回调，就不再拿圈挡画面。
     *
     * <p>正常片源首帧都在一两秒内到，真到这一步基本是纯音频流或渲染器不回报；
     * 留着圈只会在画面（如果有）外面永久挡一层。
     */
    private static final long REVEAL_FIRST_FRAME_TIMEOUT_MS = 10_000L;
    /**
     * 已缓冲范围内跳转时抑制 BUFFERING 闪圈的时长。
     *
     * <p>这类跳转引擎只在百毫秒级完成，期间的 BUFFERING 是过场：此时把圈亮出来，
     * 就会出现「画面已经在放、圈还挂着」的自相矛盾。抑制窗只需盖过这一次过场。
     */
    private static final long SEEK_PROGRESS_SUPPRESS_MS = 600L;
    private static final long LYRICS_OFFSET_MIN_MS = -5000L;
    private static final long LYRICS_OFFSET_MAX_MS = 5000L;
    private static final long LYRICS_OFFSET_STEP_MS = 500L;
    private static final long KARAOKE_DELAY_MIN_MS = -1000L;
    private static final long KARAOKE_DELAY_MAX_MS = 1000L;
    private static final long KARAOKE_DELAY_STEP_MS = 100L;
    private static final int LYRICS_TAB_LYRICS = 0;
    private static final int LYRICS_TAB_KARAOKE = 1;
    private static final int LYRICS_TAB_TRACK = 2;
    private static final int AUDIO_QUEUE_TAB_CURRENT = 0;
    private static final int AUDIO_QUEUE_TAB_SEARCH = 1;
    private static final int SHEET_BUTTON_RADIUS_DP = 6;
    private static final int SHEET_SEGMENT_RADIUS_DP = 5;
    private static final int SHEET_TEXT_PRIMARY = 0xFFFFFFFF;
    private static final int SHEET_TEXT_SECONDARY = 0xD9FFFFFF;
    private static final int SHEET_TEXT_MUTED = 0x8CFFFFFF;
    private static final int SHEET_CONTROL_BG = 0x1FFFFFFF;
    private static final int SHEET_CONTROL_BG_SELECTED = 0x3DFFFFFF;
    private static final int SHEET_CONTROL_BG_SUBTLE = 0x12FFFFFF;
    private static final int SHEET_CONTROL_STROKE = 0x24FFFFFF;
    private static final int SHEET_CONTROL_STROKE_SELECTED = 0x4DFFFFFF;
    private static final long AUDIO_SEEK_STEP_FINE_MS = 3000L;
    private static final long AUDIO_SEEK_STEP_NORMAL_MS = 6000L;
    private static final long AUDIO_SEEK_STEP_FAST_MS = 10000L;
    private static final long AUDIO_SEEK_STEP_MAX_MS = 15000L;

private LyricsController mLyrics;
private KaraokeController mKaraoke;
private boolean mAudioStageVisible;
private boolean mAudioLightEffectAnimated;
private boolean mKaraokeResultShown;
private boolean mSkipKaraokeTrackAutoLoad;
private BottomSheetDialog mLyricsSearchDialog;
private BottomSheetDialog mLyricsResultDialog;
private Dialog mAudioQueueDialog;
private BottomSheetDialog mKaraokePitchDialog;
private ProgressBar mKaraokePitchProgress;
private TextView mKaraokePitchMessage;
private RecyclerView mAudioQueueList;
private AudioQueueAdapter mAudioQueueAdapter;
private LinearLayout mAudioQueueSearchList;
private TextView mAudioQueueStatus;
private TextView mLyricsSearchStatus;
private LinearLayout mLyricsResultList;
private List<LyricsResult> mLyricsSearchResults;
private String mLyricsSearchKeyword;
private String mLyricsLastSearchSignature;
private String mLyricsLastSearchKeyword;
private String mLyricsSelectedResultKey;
private String mDetailLyrics;
private String mInlineLyrics;
private String mPlaybackEpisodeKey;
private String mPlaybackFlagKey = "";
private String mArtworkRequestOwner;
private String mAudioArtworkColorKey;
private ObjectAnimator mAudioCoverAnimator;
private int mAudioArtworkColor = Color.rgb(55, 45, 68);
private int mAudioBackgroundRandomNonce;
private long mAudioSeekPreviewOffset;
private int mAudioSeekPreviewDirection;
private int mAudioSeekPreviewRepeat;
private boolean mAudioSeekPreviewing;
private final Map<String, String> mAudioQueueFlags = new HashMap<>();
private final Map<String, String> mAudioQueueTitles = new HashMap<>();
private final Map<String, String> mAudioQueueArtists = new HashMap<>();
private final Map<String, String> mAudioQueuePics = new HashMap<>();
private final Map<String, String> mAudioQueueLyrics = new HashMap<>();
private int mLyricsSearchSeq;
private int mLyricsSearchSheetSeq;
private int mLyricsRefreshSeq;
private int mAudioQueueSearchSeq;
private int mStatusBarInset;
private int mEpisodeBottomInset;
private Runnable mR3;
private Runnable mAudioRefreshLyricsRunnable;
private Runnable mApplyAudioBackgroundRunnable;
private Runnable mHideAudioFocusRunnable;
private long mInitialPlaybackPosition = C.TIME_UNSET;
private int runtimeDetailMode = Setting.getDetailOpenMode();
private boolean runtimeSourceOnly;
private boolean runtimeHasSourceBundle;

    private static final int SHORT_DRAMA_SCALE = 0; // 0=原始(适合TV), 4=裁剪(适合手机)
    private static final int TMDB_DETAIL_LOAD_TIMEOUT = 15000;
    private static final int TMDB_CACHED_DETAIL_APPLY_DELAY_MS = 16;
    private static final int TMDB_FAST_PLAYBACK_START_DELAY_MS = 16;
    private static final int TMDB_BIND_AFTER_REVEAL_DELAY_MS = 96;
    private static final int INIT_VIEW_STAGE_FALLBACK_DELAY_MS = 500;
    // The safety net must not outrun a slow first frame: the frame-paced chain legitimately stays silent
    // until the first traversal, so only a chain that has not advanced for this long counts as stalled.
    private static final int INIT_VIEW_STAGE_STALL_TIMEOUT_MS = 1_000;
    private static final int TMDB_OVERVIEW_ROW_GAP_DP = 12;
    private static final int TMDB_OVERVIEW_BOTTOM_GUARD_DP = 6;
    private static final int OMDB_FULL_RATING_TEXT_MAX_LENGTH = 20;
    // 原生增强播放页统一焦点规范，取值与 app/src/main/res/drawable/selector_video_item.xml 一致：
    // 焦点 3dp @color/tv_item_focus_ring，当前播放 2dp @color/tv_item_current_ring，常态 1dp @color/tv_item_normal_stroke。
    private static final int TV_ITEM_FOCUS_WIDTH_DP = 3;
    private static final int TV_ITEM_NORMAL_WIDTH_DP = 1;
    private static final String EXTRA_TMDB_PLAY_FLAG = "tmdb_play_flag";
    private static final String EXTRA_TMDB_PLAY_FLAG_KEY = "tmdb_play_flag_key";
    private static final String EXTRA_TMDB_PLAY_EPISODE_NAME = "tmdb_play_episode_name";
    private static final String EXTRA_TMDB_PLAY_EPISODE_URL = "tmdb_play_episode_url";
    private static final String EXTRA_TMDB_PLAY_SEASON_NUMBER = "tmdb_play_season_number";
    private static final String EXTRA_TMDB_PLAY_EPISODE_NUMBER = "tmdb_play_episode_number";
    private static final String EXTRA_RESUME_FROM_HISTORY = "resume_from_history";
    // 从播放历史进入：详情缓存会直接命中，站点替换变量（如 XBPQ 的 {{xxid}}）就没人填，
    // 取流时链接里还带着占位符，站点返回 400。历史播放必须向站点重取一次详情。
    private static final String EXTRA_REFRESH_DETAIL_FROM_HISTORY = "refresh_detail_from_history";
    private static final String EXTRA_RESUME_HISTORY_CID = "resume_history_cid";
    private static final String EXTRA_CAST_HISTORY = "cast_history";
    private static final String EXTRA_RESUME_HISTORY_KEY = "resume_history_key";
    private static final String EXTRA_TMDB_VOD_CACHE_KEY = "tmdb_vod_cache_key";
    private static final String EXTRA_DETAIL_RUNTIME_MODE = "detail_runtime_mode";
    private static final String EXTRA_IMMERSIVE_AUDIO_CACHE_KEY = "immersive_audio_cache_key";
    private static final String EXTRA_SEARCH_KEYWORD = "search_keyword";
    private static final java.util.concurrent.ConcurrentHashMap<String, AudioPlaybackResolver.Resolved> IMMERSIVE_AUDIO_LAUNCHES = new java.util.concurrent.ConcurrentHashMap<>();

    private ActivityVideoBinding mBinding;
    private ViewGroup.LayoutParams mFrameParams;
    private Observer<Result> mObserveDetail;
    private Observer<Result> mObservePlayer;
    private Observer<Result> mObserveSearch;
    private Observer<SearchProgress> mObserveSearchProgress;
    private EpisodeAdapter mEpisodeAdapter;
    private EpisodeAdapter mEpisodeGridAdapter;
    private QualityAdapter mQualityAdapter;
    private ArrayAdapter mArrayAdapter;
    private ParseAdapter mParseAdapter;
    private QuickAdapter mQuickAdapter;
    private FlagAdapter mFlagAdapter;
    private RelateAdapter mRelateAdapter;
    private PartAdapter mPartAdapter;
    private BackdropAdapter mBackdropAdapter;
    private final VodArtworkState mVodArtworkState = new VodArtworkState();
    private long mArtworkRequestGeneration;
    private Map<String, View> mActionButtons;
    private boolean mProgrammaticFlagSwitch;
    private boolean mDeferFlagSwitchPlayback;
    private final List<View> mCustomActionViews = new ArrayList<>();
    private HorizontalScrollView mCustomPortraitButtons;
    private LinearLayout mCustomPortraitButtonRow;
    private QuickSearchDialog mQuickSearchDialog;
    private VodPlayerUiController mPlayerUi;
    private PlayerOsdController mOsd;
    private final IntroSkipPlayback mIntroSkipPlayback = new IntroSkipPlayback();
    private androidx.appcompat.app.AlertDialog mIntroSkipConfirmDialog;
    private final SubtitlePlaybackSession subtitlePlaybackSession = new SubtitlePlaybackSession(this);
    private static final int TV_TOUCH_NONE = 0;
    private static final int TV_TOUCH_HORIZONTAL = 1;
    private static final int TV_TOUCH_VERTICAL = 2;
    private static final long TV_TOUCH_SEEK_SCALE = 50L;

    private CustomKeyDownVod mKeyDown;
    /** 长按快进/快退时的缩略图预览层（与手机端同一实现）。 */
    private SeekPreviewStrip mSeekPreview;
    private long mSeekPreviewBase;
    private long mSeekPreviewOffset;
    private boolean mSeekPreviewPending;
    /**
     * 这一排图属于「一次按住」：按下期间为 true，松手（onSeekEnd）/取消就归 false。
     * 上一排还在停留窗口里、用户又开始新一次快进时，若还拿旧的起点算游标，
     * 游标会先往回跳一步，方向和刷新次序就整排翻过来 —— 所以新会话第一下先把旧排收掉。
     */
    private boolean mSeekPreviewSessionStarted;
    private java.util.Map<String, String> mSeekPreviewHeaders;
    private final android.os.Handler mSeekPreviewHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mSeekPreviewShow = this::showPendingSeekPreview;
    private AudioManager mTvAudioManager;
    private int mTvTouchAxis;
    private boolean mTvTouchMulti;
    private float mTvTouchDownX;
    private float mTvTouchDownY;
    private float mTvTouchBright;
    private float mTvTouchVolume;
    private long mTvTouchSeek;
    private SiteViewModel mViewModel;
    private List<String> mBroken;
    private final String mDanmakuOwnerTag = "auto-danmaku-" + java.util.UUID.randomUUID();
    private AutoDanmakuToken mAutoDanmaku;
    private DanmakuApi.OwnedSearch mAutoDanmakuCall;
    private boolean mDanmakuRetired;

    private static final class AutoDanmakuToken {
        final PlaybackService binding;
        final PlayerManager manager;
        final Result result;
        final String trace, key, url, episodeName, episodeUrl, flag, name;

        AutoDanmakuToken(PlaybackService binding, PlayerManager manager, Result result,
                         String key, Episode episode, String flag, String name) {
            this.binding = binding;
            this.manager = manager;
            this.result = result;
            this.trace = manager.getPlaybackTraceId();
            this.key = key;
            this.url = result.getRealUrl();
            this.episodeName = episode.getName();
            this.episodeUrl = episode.getUrl();
            this.flag = flag;
            this.name = name;
        }
    }

    @Override
    public void invalidateAutoDanmaku() {
        DanmakuApi.cancel(mDanmakuOwnerTag);
        mAutoDanmaku = null;
        if (mAutoDanmakuCall != null) mAutoDanmakuCall.cancel();
        mAutoDanmakuCall = null;
    }

    @Override
    public PlayerManager currentDanmakuPlayer() {
        if (service() == null || mDanmakuRetired || isRedirect() || isPlaybackExiting()
                || isFinishing() || isDestroyed()) return null;
        PlayerManager manager = service().player();
        return manager != null && !manager.isReleased() && !manager.isEmpty() && isOwner()
                && !com.fongmi.android.tv.player.PlaybackTrace.NONE.equals(manager.getPlaybackTraceId())
                ? manager : null;
    }

    @Override
    public boolean isDanmakuFullscreen() {
        return isFullscreen();
    }

    private boolean ownsAutoDanmaku(AutoDanmakuToken token) {
        Episode episode = getEpisode();
        if (episode == null) return false;
        return token != null && token == mAutoDanmaku && !mDanmakuRetired
                && !isFinishing() && !isDestroyed() && !isPlaybackExiting() && !isRedirect()
                && service() == token.binding && service() != null && player() == token.manager && isOwner()
                && TextUtils.equals(token.key, getHistoryKey())
                && TextUtils.equals(token.url, token.result.getRealUrl())
                && TextUtils.equals(token.episodeName, episode.getName())
                && TextUtils.equals(token.episodeUrl, episode.getUrl())
                && TextUtils.equals(token.flag, getEpisodePlayFlag(getFlag(), episode));
    }

    private void searchAutoDanmaku(Result result, PlayerManager manager, String beforeTrace) {
        if (mAutoDanmakuCall != null) invalidateAutoDanmaku();
        if (service() == null || player() != manager || mDanmakuRetired || isRedirect() || isPlaybackExiting()
                || !isOwner() || isFinishing() || isDestroyed()) return;
        Episode episode = getEpisode();
        if (episode == null) return;
        String trace = manager.getPlaybackTraceId();
        if (com.fongmi.android.tv.player.PlaybackTrace.NONE.equals(trace) || TextUtils.equals(beforeTrace, trace)
                || !DanmakuApi.canSearchCandidates(VodConfig.get().getSite(result.getKey()))) return;
        AutoDanmakuToken token = new AutoDanmakuToken(service(), manager, result, getHistoryKey(), episode,
                getEpisodePlayFlag(getFlag(), episode), mHistory.getVodName());
        mAutoDanmaku = token;
        mAutoDanmakuCall = DanmakuApi.searchOwned(MediaTitleRequest.builder()
                .siteKey(getKey()).vodId(getId()).rawTitle(token.name)
                .rawRemarks(mHistory.getVodRemarks()).episodeName(token.episodeName)
                .tmdbId(danmakuTmdbId()).tmdbSeasonNumber(danmakuTmdbSeasonNumber())
                .source(MediaTitleLearningExample.SOURCE_DANMAKU_AUTO).allowAi(true).build(), mDanmakuOwnerTag, item -> {
            if (ownsAutoDanmaku(token) && TextUtils.equals(token.trace, token.manager.getPlaybackTraceId())) {
                if (DanmakuSetting.isSpiderFirst() && !token.result.getDanmaku().isEmpty()) token.manager.addDanmaku(item);
                else token.manager.setDanmaku(item);
            }
        });
    }

    private void renewAutoDanmaku() {
        AutoDanmakuToken token = mAutoDanmaku;
        if (!ownsAutoDanmaku(token)) return;
        String beforeTrace = token.trace;
        if (TextUtils.equals(beforeTrace, token.manager.getPlaybackTraceId())) {
            if (mAutoDanmakuCall != null && !mAutoDanmakuCall.canRetry()) return;
            beforeTrace = com.fongmi.android.tv.player.PlaybackTrace.NONE;
        }
        invalidateAutoDanmaku();
        searchAutoDanmaku(token.result, token.manager, beforeTrace);
    }

    @Override
    protected void startPlayer(String key, Result result, boolean useParse, long timeout,
                               MediaMetadata metadata, long startPositionMs) {
        invalidateAutoDanmaku();
        mPendingPlayer = null;
        // 新一次起播/换线：首帧标志必须归零，否则上一轮的画面会替这一轮收圈。
        playbackFirstFrameRendered = false;
        super.startPlayer(key, result, useParse, timeout, metadata, startPositionMs);
    }
    private History mHistory;
    private OriginHistoryPlayback mOrigin;
    private boolean mOriginFallbackPending;
    private boolean fullscreen;
    private boolean initAuto;
    private boolean autoMode;
    private boolean revealManualSearch;
    private boolean quickSearchDialogClosed;
    private boolean useParse;
    private boolean detailRequested;
    private final String[] rotateLabels = {"0°", "90°", "180°", "270°"};
    private final ArrayDeque<Runnable> mInitViewStages = new ArrayDeque<>();
    private boolean mInitViewStagesLaunched;
    private long mInitViewLastPumpAt;
    private boolean mFlagSelectionListenerRegistered;
    private boolean detailHealthRecorded;
    private boolean playHealthRecorded;
    private int followingUiGeneration;
    private boolean followingActionPending;
    private SpaceItemDecoration episodeGridDecoration;
    private boolean episodeGridMode;
    private Runnable mR1;
    private Runnable mR2;
    private Runnable mSeekProgressFallback;
    private Runnable mSeekProgressCeiling;
    /** seek 窗口兜底已重挂的次数：起播续播跳转撞上「片源还没准备完」时，3 秒上限不该立刻收圈。 */
    private int mSeekProgressCeilingReArms;
    private boolean mSeekProgressPending;
    private long mSeekProgressStartedAtMs;
    private long mSeekProgressTargetMs = C.TIME_UNSET;
    private boolean mSeekProgressForward = true;
    private long mSeekProgressSuppressedUntilMs;
    private Runnable mTmdbDetailTimeout;
    private Runnable mTmdbEpisodeTimeout;
    private final Runnable mPendingTmdbBind = this::flushPendingTmdbBind;
    private final Runnable mDeferredTmdbDataBind = this::applyDeferredTmdbDataBind;
    private final Runnable mPendingFastTmdbPlaybackStart = this::startPendingFastTmdbPlayback;
    private boolean mTmdbDetailLoading;
    private boolean mTmdbDetailRevealed;
    private boolean mTmdbEpisodeFallbackReleased;
    private boolean mTmdbDetailFieldsApplied;
    private boolean mTmdbBindPending;
    private boolean mTmdbDataBindPending;
    private Vod mPendingTmdbBindVod;
    private Vod mPendingFastTmdbPlaybackVod;
    private TmdbDetailCache.Entry mFastTmdbDetailCache;
    private Flag mFastPlaybackFlag;
    private Episode mFastPlaybackEpisode;
    private boolean mFastTmdbPlaybackStarted;
    private boolean mFastTmdbFullDetailBound;
    private boolean mFastTmdbDetailCacheChecked;
    private int mPersonalRecommendationGeneration;
    private final Task.Scope mPersonalRecommendationTasks = new Task.Scope(Task.recommendationExecutor());
    private final Task.Scope mTmdbRatingTasks = new Task.Scope(Task.recommendationExecutor());
    private String mTmdbRatingContextKey = "";
    private int mAdFeedbackGeneration;

    // TMDB 模式相关字段
    private DetailMetadataSession mMetadataSession;
    private DetailMetadata mDetailMetadataOverlay;
    private MetadataDetailContent mMetadataContent = MetadataDetailContent.EMPTY;
    private List<String> mDisplayedTmdbPhotos = List.of();
    private boolean mNativeTmdbContentBound;
    private MetadataCommentsView mMetadataCommentsView;
    private final Map<TextView, CharSequence> mLegacyMetadataText = new HashMap<>();
    private final Map<TextView, Integer> mLegacyMetadataVisibility = new HashMap<>();
    private Object mLegacyOverview;
    private final List<View> mMetadataRatingViews = new ArrayList<>();
    private int mRatingFocusUpdateDepth;
    private final Map<View, Integer> mLegacyRatingVisibility = new HashMap<>();
    private com.fongmi.android.tv.ui.helper.TmdbUIAdapter mTmdbUIAdapter;
    private com.fongmi.android.tv.ui.custom.TmdbHeaderView mTmdbHeaderView;
    private Vod mVod;
    // 站源在 vod_actor / vod_director 里下发的 [a=cr:] 点击链接（人名 → JSON）
    private com.fongmi.android.tv.ui.helper.SourceClickLinks mSourceClickLinks = com.fongmi.android.tv.ui.helper.SourceClickLinks.empty();
    private String mSourceVodName = "";
    private final SourceEpisodeSeasonCache mSourceEpisodeSeasonCache = new SourceEpisodeSeasonCache();
    private boolean mTmdbAutoDialogShown;
    private int mTmdbDialogGeneration;
    private com.fongmi.android.tv.service.AiEpisodeSeasonService mAiSeasonService;
    private AlertDialog mAiSeasonLoadingDialog;
    private TmdbItem mPendingTmdbSeasonChoice;
    private Runnable mR4;
    private Runnable mBackdropRunnable;
    private String mBackdropSignature;
    private int mCurrentBackdropPage = 0;
    // TMDB 剧照幻灯片激活时，它成为背景权威并隐藏 contextWall；此时其它 setArtwork 调用
    // 不得再把 contextWall 翻回顶层遮住幻灯片。
    private boolean mBackdropSlideshowActive;
    private Clock mClock;
    private PiP mPiP;
    private View mFocus1;
    private ViewTreeObserver.OnGlobalLayoutListener mEpisodeGridFocusListener;
    private int mEpisodeGridFocusTarget = -1;
    // 长按连续选集：最近一次请求的目标卡片。焦点落地前按住方向的重复按键以它为基准继续推进，
    // 同时充当待定对焦回调的失效令牌（换目标即作废旧回调，避免过期坐标把列表滚回原处）。
    private int mEpisodeHoldTarget = RecyclerView.NO_POSITION;
    private static final int EPISODE_HOLD_FOCUS_MAX_ATTEMPTS = 6;
    // 焦点校正的尝试次数上限：只补偿「进场时焦点丢失」这一种情况，冲击几次就放手。
    private static final int EPISODE_GRID_FOCUS_MAX_ATTEMPTS = 3;
    private int mEpisodeGridFocusAttempts;
    private ViewTreeObserver.OnGlobalLayoutListener mArrayFocusListener;
    private PersonalRecommendationService.RecommendationPage mNativePersonalTmdbPage;
    private PersonalRecommendationService.RecommendationPage mNativePersonalDoubanPage;
    private PersonalRecommendationService.RecommendationPage mNativePersonalAiPage;
    private ArrayObjectAdapter mTmdbRecommendationsObjectAdapter;
    private ArrayObjectAdapter mPersonalTmdbObjectAdapter;
    private ArrayObjectAdapter mPersonalDoubanObjectAdapter;
    private ArrayObjectAdapter mPersonalAiObjectAdapter;
    private boolean mTmdbRecommendationsLoading;
    private boolean mPersonalTmdbLoading;
    private boolean mPersonalDoubanLoading;
    private boolean mPersonalAiLoading;
    private boolean mNativePersonalTmdbLoading;
    private boolean mNativePersonalDoubanLoading;
    private final Map<String, java.util.List<String[]>> mTmdbOmdbRatingCache = Collections.synchronizedMap(new HashMap<>());
    private final Set<String> mTmdbOmdbRatingLoading = Collections.synchronizedSet(new HashSet<>());
    private final Map<String, PersonalRecommendationService.DoubanRating> mTmdbDoubanRatingCache = Collections.synchronizedMap(new HashMap<>());
    private final Set<String> mTmdbDoubanRatingLoading = Collections.synchronizedSet(new HashSet<>());
    private View mFocus2;
    private View mDialogReturnFocus;
    private Result mPendingDetail;
    private Result mPendingPlayer;
    private int playerContentGeneration;
    private int playerContentRequestId;
    private String playerContentKey = "";
    private String playerContentFlag = "";
    private String playerContentEpisode = "";
    private Result mAppliedPlayerResult;
    private boolean mPlaybackRequestActive;
    private boolean mPlaybackPlayerStarted;
    /** 本轮取流是什么时候发起的，配合 {@code mPlaybackRequestActive} 判「同一目标是否还在解析」。 */
    private long mPlayerContentStartedAt;
    /** 同一目标复用的时间窗：超过就当作上一次已经死了，允许重新发起。 */
    private static final long SAME_TARGET_REUSE_WINDOW_MS = 120_000L;
    private boolean playbackFirstFrameRendered;
    // 用户主动点集（手动播放模式）时临时置位：让本次起播不受「点播自动播放」关闭影响。
    private boolean mExplicitPlaybackRequest;
    // 手动播放模式下是否已经由用户显式起播过；未起播前预览位显示封面。
    private boolean mManualPlaybackStarted;
    private final ShortDramaQueueCoordinator mShortDramaQueue = new ShortDramaQueueCoordinator();
    private PlaySpec mShortDramaQueuedSpec;
    private Result mShortDramaQueuedResult;
    private Episode mShortDramaQueuedEpisode;
    private boolean mShortDramaQueueSessionActive;
    private boolean mShortDramaQueueFallbackUsed;
    private boolean mShortDramaEndedFallbackScheduled;
    private long mShortDramaTransitionPositionMs = C.TIME_UNSET;
    private long mShortDramaTransitionDurationMs = C.TIME_UNSET;
    private final Runnable mShortDramaEndedFallback = this::fallbackShortDramaQueued;
    private AudioPlaybackResolver.Resolved mImmersiveAudioResolved;
    private boolean mImmersiveAudioRequested;
    private boolean mPendingExplicitEpisodeHistoryMatch;
    private String mContextWallUrl;
    private String mContextWallLockedUrl;
    private String playHealthKey;
    private long detailStartTime;
    private long playerStartTime;
    private com.fongmi.android.tv.ui.custom.PictureView mPictureView;
    // 漫画交出去之后小窗显示作品封面，确认键回阅读器：留住拉起阅读器所需的上下文。
    private Result mComicResult;
    private List<Episode> mComicChapters;
    private int mComicPosition = -1;
    private com.fongmi.android.tv.ui.custom.NovelPreviewView mNovelView;
    private Result mNovelResult;
    private List<Episode> mNovelEpisodes;
    private String mNovelText = "";
    private int mNovelIndex;
    private int mNovelTotal = 1;
    private List<Episode> mPictureEpisodes;
    private String mPictureUrl = "";
    private Map<String, String> mPictureHeaders;
    private int mPictureIndex;
    private int mPictureTotal = 1;
    /** 点缩略图刚跳过的目标点，用于 0.9 秒后复核补跳。 */
    private long previewCommitTarget = C.TIME_UNSET;
    private boolean tmdbHistoryResumePending;
    private boolean pendingLutImport;
    private boolean playerKernelSwitchRefreshing;
    private int playerKernelSwitchRequestId;
    /** 本次起播已经因为「音质档解不开」降了几档，见 {@link QualityLineFallback}。 */
    private int qualityDowngradeSteps;
    private int mPendingPlayerKernel = PlayerSetting.NONE;
    private MpvPlayer mDiscMenuPlayer;
    private final Runnable mDiscMenuStateListener = this::updateDiscMenuButton;
    private MpvPlayer mCustomButtonPlayer;
    private final Runnable mCustomButtonStateListener = this::updateCustomButtonStates;

    private final ActivityResultLauncher<Intent> mLutDir = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
        LutStore.setUserDir(result.getData().getData(), result.getData().getFlags());
        Notify.show(R.string.lut_directory_selected);
        mBinding.lutQuick.refreshList();
        if (pendingLutImport) {
            pendingLutImport = false;
            chooseLutFile();
        }
    });

    private final ActivityResultLauncher<Intent> mLutFile = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
        String path = FileChooser.getPathFromUri(result.getData().getData());
        if (TextUtils.isEmpty(path)) {
            Notify.show(R.string.lut_import_failed);
            return;
        }
        Task.execute(() -> {
            try {
                LutPreset preset = LutStore.importFile(path);
                App.post(() -> {
                    Notify.show(R.string.lut_imported);
                    mBinding.lutQuick.selectImported(preset, player(), mBinding.exo, this::onLutChanged);
                });
            } catch (Exception e) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "import failed path=%s error=%s", path, e.getMessage());
                App.post(() -> Notify.show(Notify.getError(R.string.lut_import_failed, e)));
            }
        });
    });
    private final ActivityResultLauncher<Intent> mKaraokeTrackFile = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null || service() == null) return;
        String path = FileChooser.getPathFromUri(result.getData().getData());
        if (TextUtils.isEmpty(path)) {
            Notify.show(R.string.player_karaoke_track_import_failed);
            return;
        }
        Task.execute(() -> {
            KaraokeTrackRepository.ImportResult imported;
            try {
                File file = new File(path);
                imported = KaraokeTrackRepository.importFile(player(), file);
            } catch (Exception e) {
                imported = KaraokeTrackRepository.ImportResult.fail(e.getMessage());
            }
            KaraokeTrackRepository.ImportResult finalImported = imported;
            App.post(() -> onKaraokeTrackImported(finalImported));
        });
    });

    @Override
    public com.fongmi.android.tv.bean.TmdbItem getMatchedTmdbItem() {
        return mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
    }

    @Override
    public com.google.gson.JsonObject getMatchedTmdbDetail() {
        // leanback VideoActivity 不持有 detail JSON，只有 TmdbItem
        return null;
    }

    public static void push(FragmentActivity activity, String text) {
        PushParser.Parsed push = PushParser.fromText(text);
        Uri uri = Uri.parse(push.getUrl());
        if (FileChooser.isValid(activity, uri)) file(activity, FileChooser.getPathFromUri(uri), push.getTitle());
        else startPush(activity, push);
    }

    public static void push(FragmentActivity activity, String text, String name) {
        PushParser.Parsed push = PushParser.fromText(text);
        Uri uri = Uri.parse(push.getUrl());
        String title = TextUtils.isEmpty(name) ? push.getTitle() : name;
        if (FileChooser.isValid(activity, uri)) file(activity, FileChooser.getPathFromUri(uri), title);
        else if (!dispatchToContentHandler(activity, push.getUrl(), title)) start(activity, SiteApi.PUSH, push.getId(), TextUtils.isEmpty(name) ? push.getName() : name);
    }

    /**
     * 点名「下一次打开这条视频直接全屏」。用 key+id 绑定目标而不是全局布尔：
     * 历史/收藏点击可能被路由到 TMDB 详情、搜索页或阅读器，布尔标记会滞留下来，
     * 把之后随便打开的一部片子顶成全屏；按条目绑定就不会误伤别的视频。
     */
    private static String sPendingFullscreenTarget;
    private static String sPendingFullscreenName;

    public static void requestFullscreenFor(String key, String id, String name) {
        sPendingFullscreenTarget = fullscreenTarget(key, id);
        // 源变更时续播会走「按片名全站搜索」，换源后 key/id 已经不同，额外记住片名兜底。
        sPendingFullscreenName = name == null ? "" : name;
    }

    public static void startFullscreen(Activity activity, History history) {
        requestFullscreenFor(history.getSiteKey(), history.getVodId(), history.getVodName());
        start(activity, history.getSiteKey(), history.getVodId(), history.getVodName(), history.getVodPic(), null, history.getWallPic());
    }

    private static String fullscreenTarget(String key, String id) {
        return (key == null ? "" : key) + AppDatabase.SYMBOL + (id == null ? "" : id);
    }

    private boolean takePendingFullscreen() {
        String pending = sPendingFullscreenTarget;
        if (pending == null) return false;
        // 一次性消费：这次打开的是别的片子就顺手作废，避免很久以后打开同名条目突然全屏。
        sPendingFullscreenTarget = null;
        String pendingName = sPendingFullscreenName;
        sPendingFullscreenName = null;
        if (pending.equals(fullscreenTarget(getKey(), getId()))) return true;
        return !TextUtils.isEmpty(pendingName) && pendingName.equals(getName());
    }

    @Override
    protected boolean customWall() {
        return true;
    }

    @Override
    protected boolean customWallMotion() {
        return false;
    }

    public static void file(FragmentActivity activity, String path) {
        file(activity, path, "");
    }

    private static void file(FragmentActivity activity, String path, String title) {
        if (TextUtils.isEmpty(path)) return;
        PushParser.Parsed push = PushParser.of("file://" + path, TextUtils.isEmpty(title) ? new File(path).getName() : title);
        start(activity, SiteApi.PUSH, push.getId(), push.getName());
    }

    public static void cast(Activity activity, History history) {
        if (history == null) return;
        // 投屏带的是发送端的完整播放历史：连同选集、线路、进度一起续播。
        // 不能只取 siteKey/vodId 进详情页，也不能只传 key 让接收端去查本地历史，
        // 接收端没有这条记录时会丢选集/进度，甚至报“历史记录不存在”。
        startDirect(activity, history.getSiteKey(), history.getVodId(), history.getVodName(), history.getVodPic(),
                history.getVodRemarks(), history.getVodFlag(), history.getVodRemarks(), history.getEpisodeUrl(), history);
    }

    public static void collect(Activity activity, String key, Vod item) {
        collect(activity, key, item, item.getPic(), null);
    }

    public static void collect(Activity activity, String key, Vod item, String pic, String wallPic) {
        collect(activity, key, item, pic, wallPic, "");
    }

    public static void collect(Activity activity, String key, Vod item, String pic, String wallPic, String searchKeyword) {
        start(activity, key, item.getId(), item.getName(), pic, null, true, false, (TmdbItem) null, wallPic, null, searchKeyword, item.getPlayId());
    }

    public static void collect(Activity activity, String key, String id, String name, String pic) {
        start(activity, key, id, name, pic, null, true, false);
    }

    public static void collect(Activity activity, String key, String id, String name, String pic, String wallPic) {
        start(activity, key, id, name, pic, null, true, false, (TmdbItem) null, wallPic);
    }

    /** 搜索结果进入详情：把用户输入的搜索关键词一路带到 TMDB 自动匹配。 */
    public static void collect(Activity activity, String key, String id, String name, String pic, String wallPic, String searchKeyword) {
        start(activity, key, id, name, pic, null, true, false, (TmdbItem) null, wallPic, null, searchKeyword);
    }

    private static boolean canOpenLegacyTmdbDetail(String key, String id, boolean cast) {
        if (cast || TextUtils.isEmpty(key)) return false;
        if (SiteApi.PUSH.equals(key)) return TmdbSitePolicy.isEnabled(key, id);
        return !AudioUtil.isAudioSiteEnabled(key) && !isShortDramaSiteEnabled(key);
    }

    private static boolean isShortDramaSiteEnabled(String key) {
        Site site = VodConfig.get().getSite(key);
        return Setting.isShortDramaSiteEnabled(key, site == null ? "" : site.getName());
    }

    private static boolean shouldOpenLegacyTmdbDetail(String key, String id, boolean cast) {
        int mode = Setting.getDetailOpenMode();
        return canOpenLegacyTmdbDetail(key, id, cast) && Setting.isTmdbDetailModeConfigured() && Setting.isStandaloneTmdbDetailMode(mode);
    }

    public static void startDirectResolved(Activity activity, Vod vod) {
        startDirectResolved(activity, vod, false);
    }

    /**
     * @param collapse true 时压掉堆在上面的搜索页/详情页，语音点播只留首页 → 播放页，返回一次就退出。
     */
    public static void startDirectResolved(Activity activity, Vod vod, boolean collapse) {
        if (activity == null || vod == null) return;
        // 语音点播：先关掉上面堆着的搜索/详情/直播页（本页保留，靠 onNewIntent 换片）
        if (collapse) App.finishPagesExcept(VideoActivity.class.getName());
        Intent intent = new Intent(collapse ? App.get() : activity, VideoActivity.class);
        if (collapse) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("detail_mode", Setting.DETAIL_OPEN_DIRECT);
        intent.putExtra(EXTRA_DETAIL_RUNTIME_MODE, Setting.DETAIL_OPEN_DIRECT);
        intent.putExtra("scan", false);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("key", vod.getSiteKey());
        intent.putExtra("id", vod.getId());
        intent.putExtra("name", vod.getName());
        intent.putExtra("pic", vod.getPic());
        intent.putExtra("mark", vod.getRemarks());
        intent.putExtra("content", vod.getContent());
        putDetailVodCache(intent, vod);
        (collapse ? App.get() : activity).startActivity(intent);
    }

    public static void start(Activity activity, String url) {
        startPush(activity, PushParser.fromText(url));
    }

    /**
     * 本地 SMB 播放入口：id 是 {@link com.fongmi.android.tv.smb.SmbPlaybackProxy} 生成的
     * 本机 HTTP 地址，name 是 SMB 文件名。写入 smb_source 让播放页在本次会话临时使用
     * EXO，并在退出时恢复用户设置的默认内核。
     */
    public static void startSmb(Activity activity, String key, String id, String name) {
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("name", name);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        intent.putExtra("smb_source", true);
        activity.startActivity(intent);
    }

    private static void startPush(Activity activity, PushParser.Parsed push) {
        if (dispatchToContentHandler(activity, push.getUrl(), push.getTitle())) return;
        start(activity, SiteApi.PUSH, push.getId(), push.getName());
    }

    private static boolean dispatchToContentHandler(Activity activity, String url) {
        return dispatchToContentHandler(activity, url, "");
    }

    private static boolean dispatchToContentHandler(Activity activity, String url, String title) {
        return com.fongmi.android.tv.content.ContentDispatcher.dispatchUrl(activity, url, title);
    }

    public static void start(Activity activity, String key, Vod item, String mark) {
        start(activity, key, item.getId(), item.getName(), item.getPic(), item.getPlayId().isEmpty() ? mark : null, false, false, (TmdbItem) null, null, null, "", item.getPlayId());
    }

    /**
     * 起播「已经有详情入口」的片子，并定位到指定那一集。
     *
     * <p>海阔视图点某一集走的就是这里：vod_id 交给宿主 {@code detailContent} 展开成「线路 + 整页剧集」，
     * 播放页因此有完整剧集队列——播完这一集能自动接下一集，也能选集、换线路、续播。
     * 与 {@link #push} 的单条地址不同，push 只有一条地址，播完就停在片尾。
     *
     * <p>播放历史按 {@code key + vodId} 记，所以同一部片从原生列表进、从海阔视图进落在同一条历史上；
     * 集信息记在 episodeUrl 上，不会一集一条。
     */
    public static void startEpisode(Activity activity, String key, String id, String name, String pic, String mark, String episodeUrl) {
        if (activity == null || TextUtils.isEmpty(key) || TextUtils.isEmpty(id)) return;
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("launchTime", System.currentTimeMillis());
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("mark", mark == null ? "" : mark);
        intent.putExtra("name", name == null ? "" : name);
        intent.putExtra("pic", pic == null ? "" : pic);
        intent.putExtra("wallPic", "");
        intent.putExtra("content", "");
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        putIntentPlaybackSelection(intent, "", "", episodeUrl);
        activity.startActivity(intent);
    }

    public static void start(Activity activity, String key, String id, String name) {
        start(activity, key, id, name, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic) {
        start(activity, key, id, name, pic, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark) {
        start(activity, key, id, name, pic, mark, false, false);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, String wallPic) {
        start(activity, key, id, name, pic, mark, false, false, (TmdbItem) null, wallPic);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, String wallPic, String content) {
        start(activity, key, id, name, pic, mark, false, false, wallPic, content);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast) {
        start(activity, key, id, name, pic, mark, collect, cast, (String) null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, String wallPic) {
        start(activity, key, id, name, pic, mark, collect, cast, wallPic, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, String wallPic, String content) {
        start(activity, key, id, name, pic, mark, collect, cast, (TmdbItem) null, wallPic, content);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem) {
        start(activity, key, id, name, pic, mark, collect, cast, tmdbItem, null, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic) {
        start(activity, key, id, name, pic, mark, collect, cast, tmdbItem, wallPic, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content) {
        start(activity, key, id, name, pic, mark, collect, cast, tmdbItem, wallPic, content, "");
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, String searchKeyword) {
        start(activity, key, id, name, pic, mark, collect, cast, tmdbItem, wallPic, content, searchKeyword, null);
    }

    private static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, String searchKeyword, String playId) {
        long launch = System.currentTimeMillis();
        SpiderDebug.log("video-flow", "launch request key=%s id=%s name=%s collect=%s cast=%s", key, id, name, collect, cast);
        ImgUtil.preload(activity, pic);
        if (Setting.isPlaybackArtworkWall() && !TextUtils.isEmpty(wallPic) && !TextUtils.equals(wallPic, pic)) ImgUtil.preload(activity, wallPic);
        if (dispatchToContentHandler(activity, key, id, name, pic, mark, cast)) {
            SpiderDebug.log("video-flow", "dispatched to content handler key=%s", key);
            return;
        }
        startSkippingDispatch(activity, key, id, name, pic, mark, collect, cast, tmdbItem, wallPic, content, launch, searchKeyword, playId);
    }

    /** 跳过 ContentDispatcher 的启动路径（供阅读器等 handler 判定内容不归自己管时回退）。 */
    public static void startSkippingDispatch(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, long launch) {
        startSkippingDispatch(activity, key, id, name, pic, mark, collect, cast, tmdbItem, wallPic, content, launch, "", null);
    }

    public static void startSkippingDispatch(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, long launch, String searchKeyword) {
        startSkippingDispatch(activity, key, id, name, pic, mark, collect, cast, tmdbItem, wallPic, content, launch, searchKeyword, null);
    }

    private static void startSkippingDispatch(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, boolean cast, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, long launch, String searchKeyword, String playId) {
        if (tmdbItem == null && TextUtils.isEmpty(playId) && shouldOpenLegacyTmdbDetail(key, id, cast)) {
            TmdbDetailActivity.start(activity, key, id, name, pic, mark, null, Setting.getDetailOpenMode(), searchKeyword);
            return;
        }
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("launchTime", launch);
        if (!TextUtils.isEmpty(searchKeyword)) intent.putExtra(EXTRA_SEARCH_KEYWORD, searchKeyword);
        intent.putExtra("tmdbMode", tmdbItem != null);
        intent.putExtra("tmdbItem", tmdbItem);
        intent.putExtra("collect", collect);
        intent.putExtra("cast", cast);
        intent.putExtra("mark", mark);
        intent.putExtra("playId", playId);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
        intent.putExtra("wallPic", wallPic);
        intent.putExtra("content", content);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        activity.startActivity(intent);
        SpiderDebug.log("video-flow", "launch dispatched cost=%dms key=%s id=%s", System.currentTimeMillis() - launch, key, id);
    }

    public static void startWithTmdb(Activity activity, String key, String id, String name, String pic, String mark, com.fongmi.android.tv.bean.TmdbItem tmdbItem) {
        start(activity, key, id, name, pic, mark, false, false, tmdbItem);
    }

    /** 追更页通过 flavor 专用入口调用，并遵循当前详情页模式。 */
    public static void startFromFollowingHistory(Activity activity, History item) {
        HistoryResumeCoordinator.open(activity, item);
    }

    /**
     * 跨配置历史的原源入口：仍是同一个播放页外壳（详情／选集／播放器／手势／字幕／进度条），
     * 只有数据来源换成原配置 worker。intent 只带原 cid／historyKey／payload，不带大 JSON。
     */
    public static Intent originHistoryIntent(Context context, History origin) {
        Intent intent = new Intent(context, VideoActivity.class);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("key", origin.getSiteKey());
        intent.putExtra("id", origin.getVodId());
        intent.putExtra("name", origin.getVodName());
        intent.putExtra("pic", origin.getVodPic());
        intent.putExtra("mark", origin.getVodRemarks());
        putIntentPlaybackSelection(intent, origin.getVodFlag(), origin.getSourceBindingKey(), origin.getVodRemarks(), origin.getEpisodeUrl());
        intent.putExtra(EXTRA_RESUME_FROM_HISTORY, true);
        intent.putExtra(EXTRA_RESUME_HISTORY_CID, origin.getCid());
        intent.putExtra(EXTRA_RESUME_HISTORY_KEY, HistoryResumePayload.encode(origin));
        OriginHistoryPlayback.putExtras(intent, origin);
        return intent;
    }

    public static Intent originHistoryIntent(Context context, History origin, Flag flag, Episode episode) {
        History selected = origin.copy();
        if (flag != null) {
            if (!TextUtils.equals(selected.getVodFlag(), flag.getFlag())) selected.setSourceBindingKey("");
            selected.setVodFlag(flag.getFlag());
        }
        if (episode != null) {
            if (!TextUtils.equals(selected.getEpisodeUrl(), episode.getUrl())) {
                selected.setPosition(0);
                selected.setDuration(0);
            }
            selected.setEpisodeUrl(episode.getUrl());
            selected.setVodRemarks(episode.getName());
            selected.setTmdbEpisodePosition(episode.playbackIdentity());
        }
        return originHistoryIntent(context, selected);
    }

    public static void startFromOriginHistory(Activity activity, History origin, Flag flag, Episode episode) {
        if (activity == null || origin == null) return;
        activity.startActivity(originHistoryIntent(activity, origin, flag, episode));
    }

    public static void startFromOriginHistory(Activity activity, History origin) {
        if (activity == null || origin == null) return;
        activity.startActivity(originHistoryIntent(activity, origin));
    }


    public static void startFromHistory(Activity activity, History item) {
        if (shouldOpenLegacyTmdbDetail(item.getSiteKey(), item.getVodId(), false)) {
            TmdbDetailActivity.startFromHistory(activity, item);
            return;
        }
        startDirect(activity, item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic(), item.getVodRemarks(),
                item.getVodFlag(), item.getVodRemarks(), item.getEpisodeUrl(), item);
    }

    public static void startFromResolvedHistory(Activity activity, History source, Vod target, Flag flag, Episode episode) {
        if (source == null || target == null || flag == null || episode == null) return;
        if (shouldOpenLegacyTmdbDetail(target.getSiteKey(), target.getId(), false)) {
            TmdbDetailActivity.startFromResolvedHistory(activity, source, target, flag, episode);
            return;
        }
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("mark", episode.getName());
        intent.putExtra("name", target.getName());
        intent.putExtra("pic", target.getPic());
        intent.putExtra("wallPic", source.getWallPic());
        intent.putExtra("key", target.getSiteKey());
        intent.putExtra("id", target.getId());
        intent.putExtra(EXTRA_RESUME_FROM_HISTORY, true);
        intent.putExtra(EXTRA_REFRESH_DETAIL_FROM_HISTORY, true);
        intent.putExtra(EXTRA_RESUME_HISTORY_CID, source.getCid());
        intent.putExtra(EXTRA_RESUME_HISTORY_KEY, HistoryResumePayload.encode(source));
        int flagIndex = com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagIndex(target.getFlags(), flag);
        String flagKey = flagIndex < 0 ? ""
                : com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagKey(flag, flagIndex);
        putIntentPlaybackSelection(intent, flag.getFlag(), flagKey, episode.getName(), episode.getUrl());
        putDetailVodCache(intent, target);
        activity.startActivity(intent);
    }

    public static void startDirect(Activity activity, String key, String id, String name, String pic) {
        startDirect(activity, key, id, name, pic, null);
    }

    public static void startDirect(Activity activity, String key, String id, String name, String pic, String mark) {
        startDirect(activity, key, id, name, pic, mark, null, null, null);
    }

    public static void startDirect(Activity activity, String key, String id, String name, String pic, String mark,
                                   String playFlag, String playEpisodeName, String playEpisodeUrl) {
        startDirect(activity, key, id, name, pic, mark, playFlag, playEpisodeName, playEpisodeUrl, false);
    }

    public static void startDirect(Activity activity, String key, String id, String name, String pic, String mark,
                                    String playFlag, String playEpisodeName, String playEpisodeUrl, boolean resumeFromHistory) {
        startDirect(activity, key, id, name, pic, mark, playFlag, "", playEpisodeName, playEpisodeUrl, resumeFromHistory, null);
    }

    public static void startDirect(Activity activity, String key, String id, String name, String pic, String mark,
                                    String playFlag, String playEpisodeName, String playEpisodeUrl, History resumeHistory) {
        startDirect(activity, key, id, name, pic, mark, playFlag,
                resumeHistory == null ? "" : resumeHistory.getSourceBindingKey(),
                playEpisodeName, playEpisodeUrl, true, resumeHistory);
    }

    public static void startDirect(Activity activity, String key, String id, String name, String pic, String mark,
                                   String playFlag, String playFlagKey, String playEpisodeName, String playEpisodeUrl, History resumeHistory) {
        startDirect(activity, key, id, name, pic, mark, playFlag, playFlagKey,
                playEpisodeName, playEpisodeUrl, true, resumeHistory);
    }

    private static void startDirect(Activity activity, String key, String id, String name, String pic, String mark,
                                    String playFlag, String playFlagKey, String playEpisodeName, String playEpisodeUrl,
                                    boolean resumeFromHistory, History resumeHistory) {
        if (AudioActivity.startSite(activity, key, id, name, pic, mark)) return;
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("mark", mark);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        intent.putExtra(EXTRA_RESUME_FROM_HISTORY, resumeFromHistory);
        intent.putExtra(EXTRA_REFRESH_DETAIL_FROM_HISTORY, resumeFromHistory);
        if (resumeHistory != null) {
            intent.putExtra(EXTRA_RESUME_HISTORY_CID, resumeHistory.getCid());
            intent.putExtra(EXTRA_RESUME_HISTORY_KEY, HistoryResumePayload.encode(resumeHistory));
            intent.putExtra(EXTRA_CAST_HISTORY, resumeHistory.toString());
        }
        putIntentPlaybackSelection(intent, playFlag, playFlagKey, playEpisodeName, playEpisodeUrl);
        activity.startActivity(intent);
    }

    public static boolean startImmersiveAudioSite(Activity activity, String key, String id, String name, String pic, String mark) {
        if (SiteApi.PUSH.equals(key)) return false;
        if (!PlayerSetting.isImmersiveAudioMode()) return false;
        if (!AudioUtil.isAudioSiteEnabled(key)) return false;
        Notify.show("正在加载音频");
        Task.execute(() -> {
            try {
                AudioPlaybackResolver.Resolved resolved = AudioPlaybackResolver.resolveSite(key, id, name, pic, mark);
                App.post(() -> ActivityLaunch.postOnAnimation(activity, () -> startResolvedImmersiveAudio(activity, resolved, mark)));
            } catch (Throwable e) {
                App.post(() -> Notify.show(TextUtils.isEmpty(e.getMessage()) ? "音频加载失败" : e.getMessage()));
            }
        });
        return true;
    }

    private static void startResolvedImmersiveAudio(Activity activity, AudioPlaybackResolver.Resolved resolved, String mark) {
        Result result = resolved.getResult();
        Vod vod = resolved.getVod();
        Episode episode = resolved.getEpisode();
        String pic = result.hasArtwork() ? result.getArtwork() : vod.getPic();
        if (!TextUtils.isEmpty(pic)) ImgUtil.preload(activity, pic);
        String cacheKey = resolved.getSiteKey() + AppDatabase.SYMBOL + resolved.getVodId() + AppDatabase.SYMBOL + System.nanoTime();
        IMMERSIVE_AUDIO_LAUNCHES.put(cacheKey, resolved);
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("mark", mark);
        intent.putExtra("name", vod.getName());
        intent.putExtra("pic", pic);
        intent.putExtra("key", resolved.getSiteKey());
        intent.putExtra("id", resolved.getVodId());
        intent.putExtra(EXTRA_IMMERSIVE_AUDIO_CACHE_KEY, cacheKey);
        putIntentPlaybackSelection(intent, resolved.getFlag().getFlag(), episode.getName(), episode.getUrl());
        activity.startActivity(intent);
    }

    public static void startDirectTmdb(Activity activity, String key, String id, String name, String pic, String mark, ArrayList<String> episodeTitles, TmdbItem item, Vod tmdbVod) {
        startDirectTmdb(activity, key, id, name, pic, mark, episodeTitles, item, tmdbVod, null, null, null);
    }

    public static void startDirectTmdb(Activity activity, String key, String id, String name, String pic, String mark, ArrayList<String> episodeTitles, TmdbItem item, Vod tmdbVod, String playFlag, String playEpisodeName, String playEpisodeUrl) {
        startDirectTmdb(activity, key, id, name, pic, mark, episodeTitles, item, tmdbVod, null, playFlag, playEpisodeName, playEpisodeUrl);
    }

    public static void startDirectTmdb(Activity activity, String key, String id, String name, String pic, String mark, ArrayList<String> episodeTitles, TmdbItem item, Vod tmdbVod, Vod detailVod, String playFlag, String playEpisodeName, String playEpisodeUrl) {
        startDirectTmdb(activity, key, id, name, pic, mark, episodeTitles, item, tmdbVod, detailVod, "", playFlag, playEpisodeName, playEpisodeUrl, -1, -1);
    }

    public static void startDirectTmdb(Activity activity, String key, String id, String name, String pic, String mark, ArrayList<String> episodeTitles, TmdbItem item, Vod tmdbVod, Vod detailVod, String tmdbDetailCacheKey, String playFlag, String playEpisodeName, String playEpisodeUrl) {
        startDirectTmdb(activity, key, id, name, pic, mark, episodeTitles, item, tmdbVod, detailVod, tmdbDetailCacheKey, playFlag, playEpisodeName, playEpisodeUrl, -1, -1);
    }

    public static void startDirectTmdb(Activity activity, String key, String id, String name, String pic, String mark, ArrayList<String> episodeTitles, TmdbItem item, Vod tmdbVod, Vod detailVod, String tmdbDetailCacheKey, String playFlag, String playEpisodeName, String playEpisodeUrl, int playSeasonNumber, int playEpisodeNumber) {
        startDirectTmdb(activity, key, id, name, pic, mark, episodeTitles, item, tmdbVod, detailVod, tmdbDetailCacheKey, playFlag, playEpisodeName, playEpisodeUrl, playSeasonNumber, playEpisodeNumber, null);
    }

    public static void startDirectTmdb(Activity activity, String key, String id, String name, String pic, String mark, ArrayList<String> episodeTitles, TmdbItem item, Vod tmdbVod, Vod detailVod, String tmdbDetailCacheKey, String playFlag, String playEpisodeName, String playEpisodeUrl, int playSeasonNumber, int playEpisodeNumber, History resumeHistory) {
        startDirectTmdb(activity, key, id, name, pic, mark, episodeTitles, item, tmdbVod, detailVod,
                tmdbDetailCacheKey, playFlag,
                "", playEpisodeName, playEpisodeUrl, playSeasonNumber, playEpisodeNumber, resumeHistory);
    }

    public static void startDirectTmdb(Activity activity, String key, String id, String name, String pic, String mark, ArrayList<String> episodeTitles, TmdbItem item, Vod tmdbVod, Vod detailVod, String tmdbDetailCacheKey, String playFlag, String playFlagKey, String playEpisodeName, String playEpisodeUrl, int playSeasonNumber, int playEpisodeNumber, History resumeHistory) {
        if (AudioActivity.startSite(activity, key, id, name, pic, mark)) return;
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("tmdbMode", item != null);
        intent.putExtra("tmdbItem", item);
        intent.putExtra("collect", false);
        intent.putExtra("cast", false);
        intent.putExtra("mark", mark);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
        String wallPic = item == null ? "" : item.getBackdropUrl();
        if (!TextUtils.isEmpty(wallPic)) intent.putExtra("wallPic", wallPic);
        if (Setting.isPlaybackArtworkWall() && !TextUtils.isEmpty(wallPic)) ImgUtil.preload(activity, wallPic);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        intent.putExtra(EXTRA_RESUME_FROM_HISTORY, resumeHistory != null);
        intent.putExtra(EXTRA_REFRESH_DETAIL_FROM_HISTORY, resumeHistory != null);
        if (resumeHistory != null) {
            intent.putExtra(EXTRA_RESUME_HISTORY_CID, resumeHistory.getCid());
            intent.putExtra(EXTRA_RESUME_HISTORY_KEY, HistoryResumePayload.encode(resumeHistory));
        }
        intent.putStringArrayListExtra("tmdb_episode_titles", episodeTitles);
        putIntentPlaybackSelection(intent, playFlag, playFlagKey, playEpisodeName, playEpisodeUrl);
        if (playEpisodeNumber > 0) {
            intent.putExtra(EXTRA_TMDB_PLAY_SEASON_NUMBER, Math.max(-1, playSeasonNumber));
            intent.putExtra(EXTRA_TMDB_PLAY_EPISODE_NUMBER, playEpisodeNumber);
        }
        putTmdbVod(intent, tmdbVod);
        putDetailVodCache(intent, detailVod);
        if (!TextUtils.isEmpty(tmdbDetailCacheKey)) intent.putExtra(TmdbDetailCache.EXTRA_KEY, tmdbDetailCacheKey);
        activity.startActivity(intent);
    }

    private static void putIntentPlaybackSelection(Intent intent, String playFlag, String playEpisodeName, String playEpisodeUrl) {
        putIntentPlaybackSelection(intent, playFlag, "", playEpisodeName, playEpisodeUrl);
    }

    private static void putIntentPlaybackSelection(Intent intent, String playFlag, String playFlagKey,
                                                   String playEpisodeName, String playEpisodeUrl) {
        if (!TextUtils.isEmpty(playFlag)) intent.putExtra(EXTRA_TMDB_PLAY_FLAG, playFlag);
        if (!TextUtils.isEmpty(playFlagKey)) intent.putExtra(EXTRA_TMDB_PLAY_FLAG_KEY, playFlagKey);
        if (!TextUtils.isEmpty(playEpisodeName)) intent.putExtra(EXTRA_TMDB_PLAY_EPISODE_NAME, playEpisodeName);
        if (!TextUtils.isEmpty(playEpisodeUrl)) intent.putExtra(EXTRA_TMDB_PLAY_EPISODE_URL, playEpisodeUrl);
    }

    private static void putTmdbVod(Intent intent, Vod vod) {
        if (vod == null) return;
        intent.putExtra("tmdb_vod_title", vod.getName());
        intent.putExtra("tmdb_vod_content", vod.getContent());
        intent.putExtra("tmdb_vod_pic", vod.getPic());
        intent.putExtra("tmdb_vod_year", vod.getYear());
        intent.putExtra("tmdb_vod_area", vod.getArea());
        intent.putExtra("tmdb_vod_type", vod.getTypeName());
        intent.putExtra("tmdb_vod_director", vod.getDirector());
        intent.putExtra("tmdb_vod_actor", vod.getActor());
        intent.putExtra("tmdb_vod_remark", vod.getRemarks());
    }

    private static void putDetailVodCache(Intent intent, Vod vod) {
        String key = VodDetailCache.put(vod);
        if (!TextUtils.isEmpty(key)) intent.putExtra(EXTRA_TMDB_VOD_CACHE_KEY, key);
    }

    private static boolean dispatchToContentHandler(Activity activity, String key, String id, String name, String pic, String mark, boolean cast) {
        return !cast && com.fongmi.android.tv.content.ContentDispatcher.dispatchSite(activity, key, id, name, pic, mark);
    }

    private boolean isCast() {
        return getIntent().getBooleanExtra("cast", false);
    }

    private String getName() {
        return Objects.toString(getIntent().getStringExtra("name"), "");
    }

    /** 本地 SMB 播放：源站 Vod 名只是代理地址，不能用它覆盖文件名。 */
    private boolean isSmbSource() {
        if (getIntent().getBooleanExtra("smb_source", false)) return true;
        // 从历史再次播放时 smb_source 不一定会重新写入，代理地址本身仍能识别；
        // 投屏过来的是 smbcast 描述符（由本机启动代理），同样属于本地 SMB 播放。
        return SiteApi.PUSH.equals(getKey())
                && (getId().startsWith("http://127.0.0.1:") || com.fongmi.android.tv.smb.SmbCastSource.isDescriptor(getId()));
    }

    private String getPic() {
        return Objects.toString(getIntent().getStringExtra("pic"), "");
    }

    private String getTmdbVodPic() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_pic"), "");
    }

    private String getTmdbVodContent() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_content"), "");
    }

    private String getTmdbVodYear() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_year"), "");
    }

    private String getTmdbVodArea() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_area"), "");
    }

    private String getTmdbVodType() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_type"), "");
    }

    private String getTmdbVodDirector() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_director"), "");
    }

    private String getTmdbVodActor() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_actor"), "");
    }

    private String getTmdbVodRemark() {
        return Objects.toString(getIntent().getStringExtra("tmdb_vod_remark"), "");
    }

    private void applyIntentTmdbVodRemark(Vod item) {
        if (item == null || !isIntentTmdbPlayback()) return;
        String remark = getTmdbVodRemark();
        getIntent().removeExtra("tmdb_vod_remark");
        if (!TextUtils.isEmpty(remark)) item.setRemarks(remark);
    }

    private String getWallPic() {
        return Objects.toString(getIntent().getStringExtra("wallPic"), "");
    }

    private String getContent() {
        return Objects.toString(getIntent().getStringExtra("content"), "");
    }

    private String getPlayId() {
        return Objects.toString(getIntent().getStringExtra("playId"), "");
    }

    private void clearPlayId() {
        getIntent().removeExtra("playId");
    }

    private String getMark() {
        return Objects.toString(getIntent().getStringExtra("mark"), "");
    }

    private String getIntentPlaybackFlag() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_TMDB_PLAY_FLAG), "");
    }

    private String getIntentPlaybackFlagKey() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_TMDB_PLAY_FLAG_KEY), "");
    }

    private String getIntentPlaybackEpisodeName() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_TMDB_PLAY_EPISODE_NAME), "");
    }

    private String getIntentPlaybackEpisodeUrl() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_TMDB_PLAY_EPISODE_URL), "");
    }

    private Episode withIntentTmdbEpisodeIdentity(Episode episode) {
        if (episode == null) return null;
        int number = getIntent().getIntExtra(EXTRA_TMDB_PLAY_EPISODE_NUMBER, 0);
        if (number <= 0) return episode;
        int season = getIntent().getIntExtra(EXTRA_TMDB_PLAY_SEASON_NUMBER, -1);
        TmdbEpisode current = episode.getTmdbEpisode();
        if (current != null && current.getNumber() == number && current.getSeasonNumber() == season) return episode;
        // 使用副本参与历史匹配，避免仅为续播身份而改变剧集列表的卡片/标题展示。
        Episode identity = Episode.create(episode.getName(), episode.getDesc(), episode.getUrl());
        identity.setTmdbEpisode(new TmdbEpisode(number, getEpisodeTitles().get(number), "", "", "", 0, 0, 0, season));
        return identity;
    }
    private int currentSourceSeasonNumber() {
        return currentSourceSeasonNumber(mVod);
    }

    private int currentSourceSeasonNumber(Vod item) {
        int season = getIntent().getIntExtra(EXTRA_TMDB_PLAY_SEASON_NUMBER, -1);
        if (season >= 0) return season;
        Flag sourceFlag = getFlag();
        season = EpisodeSeasonPolicy.resolveExplicitSourceSeason(sourceFlag == null ? "" : sourceFlag.getShow());
        if (season >= 0) return season;
        season = resolveSourceEpisodeSeason(sourceFlag);
        if (season >= 0) return season;
        season = SiteApi.PUSH.equals(getKey())
                ? EpisodeSeasonPolicy.resolveExplicitSourceSeason(getName(), mSourceVodName,
                item == null ? "" : item.getName(), item == null ? "" : item.getRemarks())
                : EpisodeSeasonPolicy.resolveSourceSeason(getName(), mSourceVodName,
                item == null ? "" : item.getName(), item == null ? "" : item.getRemarks());
        if (season >= 0) return season;
        season = resolveSourceEpisodeSeason(item);
        if (season >= 0) return season;
        return mTmdbUIAdapter == null ? -1 : mTmdbUIAdapter.getSourceSeasonNumber();
    }

    private int resolveSourceEpisodeSeason(Flag flag) {
        return mSourceEpisodeSeasonCache.resolve(flag);
    }

    private int resolveSourceEpisodeSeason(Vod item) {
        return mSourceEpisodeSeasonCache.resolve(item);
    }
    private Episode withSourceSeasonEpisodeIdentity(Episode episode) {
        if (episode == null) return null;
        episode=episode.playbackIdentity();
        int season = currentSourceSeasonNumber();
        if (season < 0) return episode;
        TmdbEpisode current = episode.getTmdbEpisode();
        int number = current != null && current.getNumber() > 0 ? current.getNumber() : episode.getNumber();
        if (number <= 0) return episode;
        if (current != null && current.getNumber() == number && current.getSeasonNumber() == season) return episode;
        String title = current == null ? getEpisodeTitles().get(number) : current.getTitle();
        Episode identity = Episode.create(episode.getName(), episode.getDesc(), episode.getUrl());
        identity.setTmdbEpisode(new TmdbEpisode(number, title, "", "", "", 0, 0, 0, season));
        return identity;
    }

    private void updateEpisodeSeasonContext() {
        int season = currentSourceSeasonNumber();
        boolean selectable = isTmdbSourceEnabled()
                && !runtimeSourceOnly
                && mTmdbUIAdapter != null
                && mTmdbUIAdapter.getTmdbItem() != null
                && mTmdbUIAdapter.getTmdbItem().isTv()
                && mTmdbUIAdapter.hasSeasonOptions();
        mBinding.episodeTitle.setText(isTmdbSourceEnabled() && season >= 0
                ? getString(R.string.detail_episode_season_context, season)
                : selectable ? getString(R.string.tmdb_season_button) : getString(R.string.detail_episode));
        mBinding.episodeTitle.setClickable(selectable);
        mBinding.episodeTitle.setFocusable(selectable);
        mBinding.episodeTitle.setFocusableInTouchMode(false);
        mBinding.episodeTitle.setContentDescription(selectable
                ? getString(R.string.tmdb_season_match_current, mBinding.episodeTitle.getText())
                : mBinding.episodeTitle.getText());
        Drawable icon = selectable ? getDrawable(R.drawable.ic_expand_more) : null;
        if (icon != null) icon.setTint(mBinding.episodeTitle.getCurrentTextColor());
        mBinding.episodeTitle.setCompoundDrawablePadding(selectable ? ResUtil.dp2px(4) : 0);
        mBinding.episodeTitle.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, icon, null);
    }

    /** 季集富化关闭（例如“保持原始集列表”）时仍保留“季度”入口，避免无法改回绑定。 */
    private boolean shouldKeepTmdbSeasonEntry() {
        return isTmdbSourceEnabled()
                && !runtimeSourceOnly
                && mTmdbUIAdapter != null
                && mTmdbUIAdapter.isLoaded()
                && mTmdbUIAdapter.getTmdbItem() != null
                && mTmdbUIAdapter.getTmdbItem().isTv()
                && mTmdbUIAdapter.hasSeasonOptions();
    }

    private void updateEpisodeHeaderVisibility(boolean chromeVisible, boolean hasItems) {
        boolean visible = hasItems && (chromeVisible || shouldKeepTmdbSeasonEntry());
        mBinding.episodeHeader.setVisibility(visible ? View.VISIBLE : View.GONE);
        // 扁平模式只保留“季度”入口，右侧排序/视图按钮都隐藏，避免焦点跳到不可见控件。
        mBinding.episodeTitle.setNextFocusRightId(chromeVisible ? R.id.episodeReverse : View.NO_ID);
    }

    private boolean isResumeFromHistory() {
        return getIntent().getBooleanExtra(EXTRA_RESUME_FROM_HISTORY, false);
    }

    /**
     * 从播放历史进入时要跳过详情缓存、向站点重取一次详情：
     * 详情缓存命中时站点的 spider 不会执行 detailContent，那些在详情阶段才生成的替换变量
     * （典型是 XBPQ 配置里的 {{xxxid}}）就留在原位，取流时站点直接 400。
     * 推送/本地 SMB 这类自带地址的没有站源详情，跳过重取。
     */
    private boolean shouldRefreshDetailFromHistory() {
        if (!getIntent().getBooleanExtra(EXTRA_REFRESH_DETAIL_FROM_HISTORY, false)) return false;
        String key = getKey();
        if (SiteApi.PUSH.equals(key)) return false;
        if (com.fongmi.android.tv.smb.SmbCastSource.isDescriptor(getId())) return false;
        return true;
    }

    private History getIntentResumeHistory() {
        String payload = Objects.toString(getIntent().getStringExtra(EXTRA_CAST_HISTORY), "");
        if (!payload.isEmpty()) {
            History cast = History.objectFrom(payload);
            if (cast != null) return cast;
        }
        String key = Objects.toString(getIntent().getStringExtra(EXTRA_RESUME_HISTORY_KEY), "");
        if (key.isEmpty()) return null;
        return HistoryResumePayload.restore(
                getIntent().getIntExtra(EXTRA_RESUME_HISTORY_CID, VodConfig.getCid()), key);
    }

    private boolean hasIntentResumeHistory() {
        return !TextUtils.isEmpty(getIntent().getStringExtra(EXTRA_CAST_HISTORY))
                || !TextUtils.isEmpty(getIntent().getStringExtra(EXTRA_RESUME_HISTORY_KEY));
    }

    private String getTmdbVodCacheKey() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_TMDB_VOD_CACHE_KEY), "");
    }

    private String getSearchKeyword() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_SEARCH_KEYWORD), "");
    }

    private String getKey() {
        return Objects.toString(getIntent().getStringExtra("key"), "");
    }

    /** 诊断用：把详情线路表摊成「名字(集数)」串，确认按需线路是否真的挂到了详情/播放页。 */
    private static String flagNames(List<Flag> flags) {
        StringBuilder sb = new StringBuilder();
        for (Flag flag : flags) {
            if (flag == null) continue;
            List<Episode> episodes = flag.getEpisodes();
            sb.append(sb.length() == 0 ? "" : "/").append(flag.getFlag())
                    .append('(').append(episodes == null ? "null" : episodes.size()).append(')');
        }
        return sb.toString();
    }

    private String getId() {
        return Objects.toString(getIntent().getStringExtra("id"), "");
    }

    /**
     * 历史/位置缓存落库用的 vodId：一律取 mHistory 自己那条的 id。
     *
     * <p>换季时 {@code onNewIntent} 已经把 Intent 换成新季 id，此时再用 {@link #getId()} 去 put
     * 位置缓存，旧季的进度就会被写到新季头上（两季互相串味）。正常流程两者相同，只有换季期间不同。
     */
    private String historyVodId() {
        String id = mHistory == null ? "" : mHistory.getVodId();
        return TextUtils.isEmpty(id) ? getId() : id;
    }

    private String getHistoryKey() {
        if (isOriginSession()) return mOrigin.historyKey();
        // 本机 SMB 播放的 id 是带随机端口/token 的回环地址，直接当 vodId 会让同一文件每次打开
        // 都新增一条最近观看；换回 smbcast 描述符后 key 才稳定（非 SMB 地址原样返回）。
        String id = com.fongmi.android.tv.smb.SmbCastSource.stableId(getId());
        return getKey().concat(AppDatabase.SYMBOL).concat(id).concat(AppDatabase.SYMBOL) + VodConfig.getCid();
    }

    private void restoreImmersiveAudioRequest() {
        mImmersiveAudioRequested = PlayerSetting.isImmersiveAudioPlayback(getHistoryKey());
    }

    private Site getSite() {
        if (isOriginSession()) return mOrigin.site();
        return VodConfig.get().getSite(getKey());
    }

    private Flag getFlag() {
        if (mFlagAdapter != null && mFlagAdapter.getItemCount() > 0) return mFlagAdapter.getActivated();
        return mFastPlaybackFlag == null ? new Flag() : mFastPlaybackFlag;
    }

    private void setHistoryFlag(Flag flag) {
        if (mHistory == null || flag == null) return;
        mHistory.setVodFlag(flag.getFlag());
        int index = mFlagAdapter == null ? -1 : mFlagAdapter.indexOf(flag);
        if (index < 0 && mVod != null) index = com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagIndex(mVod.getFlags(), flag);
        String flagKey = index >= 0
                ? com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagKey(flag, index)
                : mTmdbUIAdapter == null ? "" : mTmdbUIAdapter.activeFlagKey(flag);
        mHistory.setSourceBindingKey(flagKey);
        syncHistory();
    }

    /**
     * 起播该停在哪条线路。历史/偏好定位出线路之后，再按这个站记住的最高可用音质档压一次：
     * 无损被封装的站不再每次都先撞一遍解不开的档（见 {@link QualityLineFallback#applyCap}）。
     * 压档只认「同名同集数」的档位线路，定位不到就照旧用解析出的线路。
     */
    private Flag resolveHistoryPlaybackFlag(List<Flag> flags) {
        return QualityLineFallback.applyCap(getKey(), flags, resolveHistoryPlaybackFlagRaw(flags));
    }

    private Flag resolveHistoryPlaybackFlagRaw(List<Flag> flags) {
        if (flags == null || flags.isEmpty()) return null;
        String flagKey = mHistory == null ? "" : mHistory.getSourceBindingKey();
        String flagName = mHistory == null ? "" : mHistory.getVodFlag();
        String episodeUrl = mHistory == null ? "" : mHistory.getEpisodeUrl();
        // 用户最后一次显式切换的线路优先于 History 里的线路快照：History.vodFlag 只是
        // 「上次起播时的线路」的副产物，切线路而没重新起播时它不会更新，杀进程后若还
        // 以它为准就会退回旧线路甚至第一条。偏好同样要能定位到这次要播的集，
        // 否则会劫持跨源解算出的、确实含目标集的那条线路。
        Flag preferred = findPreferredFlag(flags, episodeUrl);
        if (preferred != null) return preferred;
        Flag selected = com.fongmi.android.tv.ui.helper.TmdbUIAdapter.selectPlaybackFlag(
                flags, flagKey, episodeUrl, flagName);
        Flag resolved = selected == null ? flags.get(0) : selected;
        // 历史/偏好线路键可能因源站线路增删或 TMDB 季集重排而漂移。键命中了线路名，
        // 但这条线路里根本没有目标集时，继续播只会落到该线路第一集（常常是预告/空地址）。
        // 此时优先换到真正包含目标集的线路，全都定位不到再退回第一条。
        Episode target = mHistory == null ? null : mHistory.getEpisode();
        if (target != null && (!TextUtils.isEmpty(target.getUrl())
                || (target.getTmdbEpisode() != null && target.getTmdbEpisode().getNumber() > 0))) {
            if (resolved.find(target, true) != null) return resolved;
            for (Flag flag : flags) {
                if (flag != null && flag.find(target, true) != null) return flag;
            }
            return flags.get(0);
        }
        return resolved;
    }

    /**
     * 记住用户显式切换的线路。线路选择原本只作为播放副产物写进 History，而切线路后
     * 不一定重新起播（seamless 没切集时不会走 onRefresh），mHistory 的 vodFlag/
     * sourceBindingKey 仍指向旧线路，杀进程后就退回了旧线路。这里与详情页保持一致，
     * 切一下就落盘偏好，不依赖播放进度。
     */
    private void rememberFlagSelection(Flag flag) {
        if (flag == null) return;
        int index = mFlagAdapter == null ? -1 : mFlagAdapter.indexOf(flag);
        if (index < 0 && mVod != null) index = com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagIndex(mVod.getFlags(), flag);
        // 索引未知时不写稳定键：Flag.stableKey 会把 -1 夹成 0，留下一个必然命中首条线路的假键。
        String stableKey = index >= 0 ? com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagKey(flag, index) : "";
        FlagPreferenceCache.get().put(getKey(), getId(), stableKey, flag.getFlag());
        Task.execute(() -> FlagPreferenceCache.get().save());
        if (mHistory == null) return;
        // History 里的 sourceBindingKey 与既有 setHistoryFlag 保持一致：稳定键不可用时退化到适配器当前键。
        String historyKey = TextUtils.isEmpty(stableKey)
                ? (mTmdbUIAdapter == null ? "" : mTmdbUIAdapter.activeFlagKey(flag))
                : stableKey;
        mHistory.setVodFlag(flag.getFlag());
        if (!TextUtils.isEmpty(historyKey)) mHistory.setSourceBindingKey(historyKey);
        // 还没起播（无进度）时不写库，避免在「最近观看」里留下一条没有进度的空记录。
        if (mHistory.canSave()) syncHistory();
    }

    /**
     * 读取上次显式选中的线路。稳定键（线路名#索引）优先，源站线路增删导致索引漂移时
     * 退化用线路名匹配。episodeUrl 非空时要求该线路确实含这一集。
     */
    private Flag findPreferredFlag(List<Flag> flags, String episodeUrl) {
        FlagPreferenceCache.FlagPreference preference = FlagPreferenceCache.get().get(getKey(), getId());
        if (preference == null) return null;
        Flag candidate = null;
        String stableKey = preference.getStableKey();
        if (!TextUtils.isEmpty(stableKey)) {
            for (int i = 0; i < flags.size(); i++) {
                Flag flag = flags.get(i);
                if (flag != null && TextUtils.equals(stableKey, com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagKey(flag, i))) {
                    candidate = flag;
                    break;
                }
            }
        }
        if (candidate == null) {
            String flagName = preference.getFlagName();
            if (TextUtils.isEmpty(flagName)) return null;
            for (Flag flag : flags) {
                if (flag != null && TextUtils.equals(flagName, flag.getFlag())) {
                    candidate = flag;
                    break;
                }
            }
        }
        if (candidate == null) return null;
        if (TextUtils.isEmpty(episodeUrl) || candidate.containsEpisodeUrl(Episode.create("", episodeUrl))) return candidate;
        return null;
    }

    private Episode getEpisode() {
        Flag flag = getFlag();
        if (flag != null && !flag.getEpisodes().isEmpty()) {
            Episode selected = flag.getEpisodes().get(getSelectedEpisodePosition(flag.getEpisodes()));
            if (selected != null && !TextUtils.isEmpty(selected.getUrl())) return selected;
            // TMDB 合并后同集可能有空地址条目（预告/占位）。不要把它交给 playerContent，
            // 否则会走到「播放地址解析失败」；优先在同线路找第一条有地址的集。
            for (Episode episode : flag.getEpisodes()) {
                if (episode != null && !TextUtils.isEmpty(episode.getUrl())) return episode;
            }
            if (selected != null) return selected;
        }
        if (mEpisodeAdapter != null && mEpisodeAdapter.getItemCount() > 0) return mEpisodeAdapter.getActivated();
        return mFastPlaybackEpisode == null ? new Episode() : mFastPlaybackEpisode;
    }

    private int getSelectedEpisodePosition(List<Episode> episodes) {
        for (int i = 0; i < episodes.size(); i++) if (episodes.get(i).isSelected()) return i;
        if (mHistory == null) return 0;
        // URL 精确命中仍最优先；URL 失配后由 bestPlaybackPosition 按集名/正片优先/
        // 可播放地址消歧，避免同一 TMDB 集号下第一条预告把历史续播带偏。
        int best = com.fongmi.android.tv.bean.Flag.bestPlaybackPosition(episodes, mHistory.getEpisode());
        return best < 0 ? 0 : best;
    }

    private String getDanmakuEpisodeName() {
        Episode episode = getEpisode();
        return episode == null ? "" : episode.getName();
    }

    private boolean isTmdbMode() {
        return getIntent().getBooleanExtra("tmdbMode", false);
    }

    private void initializeRuntimeDetailMode() {
        runtimeDetailMode = getIntent().getIntExtra(EXTRA_DETAIL_RUNTIME_MODE, Setting.getDetailOpenMode());
        runtimeSourceOnly = false;
        runtimeHasSourceBundle = false;
    }

    private void applyRuntimeDetailMode(int mode) {
        runtimeDetailMode = Setting.isTmdbMode(mode) || mode == Setting.DETAIL_OPEN_DIRECT ? mode : Setting.DETAIL_OPEN_DIRECT;
    }

    private int runtimeDetailMode() {
        return runtimeDetailMode;
    }

    private int policyConfiguredMode() {
        int override = getIntent().getIntExtra(EXTRA_DETAIL_RUNTIME_MODE, Integer.MIN_VALUE);
        return override == Setting.DETAIL_OPEN_DIRECT ? Setting.DETAIL_OPEN_DIRECT : Setting.getDetailOpenMode();
    }

    private boolean isRuntimeFusionMode() {
        return runtimeDetailMode() == Setting.DETAIL_OPEN_FUSION || getIntent().getBooleanExtra("fusion", false);
    }

    private boolean isRuntimeOriginalEnhancedMode() {
        return runtimeDetailMode() == Setting.DETAIL_OPEN_ORIGINAL_ENHANCED;
    }

    private boolean isRuntimeDirectMode() {
        return runtimeDetailMode() == Setting.DETAIL_OPEN_DIRECT;
    }

    private boolean shouldUseUpstreamNativeEpisodeModule() {
        return isRuntimeDirectMode() && !isTmdbMode();
    }

    private boolean isTmdbSourceEnabled() {
        if (isTmdbMode()) return true;
        return Setting.isTmdbMode(runtimeDetailMode());
    }

    private com.fongmi.android.tv.bean.TmdbItem getTmdbItem() {
        return (com.fongmi.android.tv.bean.TmdbItem) getIntent().getSerializableExtra("tmdbItem");
    }

    /**
     * 载入历史时返回完整 TMDB 身份，避免电影与剧集数字 ID 相同时串进度。
     */
    private TmdbItem getHistoryTmdbItem() {
        if (!Setting.isHistoryAggregationEffective()) return null;
        TmdbItem item = getMatchedTmdbItem();
        if (item == null) item = getTmdbItem();
        return item;
    }

    private String getOsdTitle() {
        String title = EpisodeTitleFormatter.buildPlaybackTitle(getPlaybackName(), getCurrentEpisodeTitle());
        String episodeInfo = tmdbEpisodeCompactText();
        return TextUtils.isEmpty(episodeInfo) ? title : title + " · " + episodeInfo;
    }

    private String getPlaybackName() {
        CharSequence name = mBinding == null || mBinding.name == null ? "" : mBinding.name.getText();
        return TextUtils.isEmpty(name) ? getName() : name.toString();
    }

    private String getCurrentEpisodeTitle() {
        return mEpisodeAdapter == null || mEpisodeAdapter.getItemCount() == 0 ? "" : getEpisodeTitle(getEpisode());
    }

    private String getEpisodeTitle(Episode episode) {
        return episode == null ? "" : EpisodeAdapter.getTitle(episode);
    }

    private CharSequence getPlaybackControlTitle() {
        return getPlaybackControlTitle(mEpisodeAdapter == null || mEpisodeAdapter.getItemCount() == 0 ? null : getEpisode());
    }

    private CharSequence getPlaybackControlTitle(Episode episode) {
        String name = getPlaybackName();
        String title = getEpisodeTitle(episode);
        return TextUtils.isEmpty(title) || TextUtils.equals(name, title) ? name : getString(R.string.detail_title, name, title);
    }

    private int getScale() {
        return mHistory != null && mHistory.getScale() != -1 ? mHistory.getScale() : PlayerSetting.getScale();
    }

    private boolean isReplay() {
        return Setting.getReset() == 1;
    }

    private boolean isFromCollect() {
        return getIntent().getBooleanExtra("collect", false);
    }

    private long getLaunchTime() {
        return getIntent().getLongExtra("launchTime", 0);
    }

    private long getLaunchCost(long now) {
        long launchTime = getLaunchTime();
        return launchTime <= 0 ? 0 : now - launchTime;
    }

    @Override
    protected ViewBinding getBinding() {
        long start = System.currentTimeMillis();
        mBinding = ActivityVideoBinding.inflate(getLayoutInflater());
        SpiderDebug.log("video-flow", "inflate cost=%dms sinceLaunch=%dms", System.currentTimeMillis() - start, getLaunchCost(start));
        return mBinding;
    }

    @Override
    protected PlaybackService.NavigationCallback getNavigationCallback() {
        return mNavigationCallback;
    }

    @Override
    protected PlayerView getExoView() {
        return mBinding.exo;
    }

    @Override
    protected CustomSeekView getSeekView() {
        return mBinding.control.seek;
    }

    @Override
    protected long getDurationFallbackMs() {
        return mHistory == null ? C.TIME_UNSET : mHistory.getDuration();
    }

    private String getTimelineDurationTime() {
        // 复用 PlayerManager 的兜底，避免同屏出现第二个兜底来源。
        return player().getDurationTime();
    }

    @Override
    protected void onServiceConnected() {
        SpiderDebug.log("video-flow", "service ready sinceLaunch=%dms key=%s id=%s", getLaunchCost(System.currentTimeMillis()), getKey(), getId());
        player().setDanmakuController(mBinding.exo.getDanmakuController());
        player().setDanmakuEnabled(DanmakuSetting.isShow());
        applyPendingPlayerKernel();
        setPlayerKernel();
        setDecode();
        setLut();
        // C111: setViewModel() runs on the initView tick, but the adapters (mFlagAdapter/mQualityAdapter/...)
        // are only created by stage 1-recycler. A retained ViewModel replays its last Result into
        // mPendingDetail/mPendingPlayer the moment the service connects, and detail/player results then
        // dereference a not-yet-created adapter. Queue the whole tail behind the stages instead of running it
        // inline; a non-empty queue means stage 1 has not run yet, an empty one means it already has, so the
        // normal path stays inline and unchanged.
        if (!mInitViewStages.isEmpty()) {
            deferInitViewStage("4-service-results", this::applyServiceReadyResults);
            return;
        }
        applyServiceReadyResults();
    }

    private void applyServiceReadyResults() {
        if (consumeImmersiveAudioLaunch()) return;
        if (!detailRequested && mViewModel != null) checkId();
        flushPendingFastTmdbPlayback();
        if (mPendingDetail != null) {
            Result result = mPendingDetail;
            mPendingDetail = null;
            setDetail(result);
        }
        if (mPendingPlayer != null) {
            Result result = mPendingPlayer;
            mPendingPlayer = null;
            setPlayer(result);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        invalidateShortDramaQueue("new-intent");
        String oldKey = getKey();
        String oldId = getId();
        super.onNewIntent(intent);
        String key = Objects.toString(intent.getStringExtra("key"), "");
        String id = Objects.toString(intent.getStringExtra("id"), "");
        if (TextUtils.isEmpty(id) || (id.equals(oldId) && TextUtils.equals(key, oldKey) && TextUtils.isEmpty(intent.getStringExtra("playId")) && getPlayId().isEmpty())) return;
        mPendingExplicitEpisodeHistoryMatch = false;
        invalidateVodRequests();
        saveHistory();
        if (TextUtils.isEmpty(intent.getStringExtra("playId"))) clearPlayId();
        if (TextUtils.isEmpty(intent.getStringExtra("mark"))) getIntent().removeExtra("mark");
        getIntent().removeExtra(EXTRA_TMDB_PLAY_FLAG);
        getIntent().removeExtra(EXTRA_TMDB_PLAY_FLAG_KEY);
        getIntent().removeExtra(EXTRA_TMDB_PLAY_EPISODE_NAME);
        getIntent().removeExtra(EXTRA_TMDB_PLAY_EPISODE_URL);
        getIntent().removeExtra(EXTRA_TMDB_PLAY_SEASON_NUMBER);
        getIntent().removeExtra(EXTRA_TMDB_PLAY_EPISODE_NUMBER);
        getIntent().removeExtra(EXTRA_RESUME_FROM_HISTORY);
        getIntent().removeExtra(EXTRA_RESUME_HISTORY_CID);
        getIntent().removeExtra(EXTRA_RESUME_HISTORY_KEY);
        getIntent().removeExtra(OriginHistoryPlayback.EXTRA_CID);
        getIntent().removeExtra(OriginHistoryPlayback.EXTRA_KEY);
        getIntent().removeExtra(OriginHistoryPlayback.EXTRA_PAYLOAD);
        if (mOrigin != null && !OriginHistoryPlayback.hasPayload(intent)) { mOrigin.release(); mOrigin = null; }
        getIntent().putExtras(intent);
        resetPlaybackOwnership();
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mAppliedPlayerResult = null;
        mPlaybackRequestActive = false;
        mPlaybackPlayerStarted = false;
        playerKernelSwitchRequestId++;
        setAudioStageVisible(false);
        restoreImmersiveAudioRequest();
        resetDetailForNewIntent();
        detailRequested = false;
        checkId();
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        // SMB 代理地址在部分 MPV 设备上会先失败再回退；在 PlaybackActivity 绑定服务前
        // 临时把本次会话切到 EXO，避免用户在 SMB 页面播放时还要手动换内核。
        if (getIntent().getBooleanExtra("smb_source", false)) {
            PlayerSetting.setRuntimePlayerOverride(PlayerSetting.EXO);
            PlayerSetting.putActivePlayer(PlayerSetting.EXO);
        } else {
            // 本地文件不继承上一个 SMB 会话的 EXO 覆盖；否则本地 AVI 会被 EXO 接住，
            // 表现就是总时长 0、黑屏，菜单里还显示被锁在 EXO。
            PlayerSetting.clearRuntimePlayerOverride();
        }
        long start = System.currentTimeMillis();
        SpiderDebug.log("video-flow", "initView start sinceLaunch=%dms key=%s id=%s", getLaunchCost(start), getKey(), getId());
        initializeRuntimeDetailMode();
        restoreImmersiveAudioRequest();
        mTmdbDetailTimeout = this::showTmdbDetailFallback;
        mTmdbEpisodeTimeout = this::showTmdbEpisodeFallback;
        initTmdbMode();
        super.initView(savedInstanceState);
        SpiderDebug.log("video-flow", "initView after playback cost=%dms", System.currentTimeMillis() - start);
        applyPlaybackOverlay();
        mFrameParams = mBinding.video.getLayoutParams();
        mPlayerUi = new VodPlayerUiController(new VodPlayerUiHost() {
            @Override
            public PlayerManager player() {
                return service() == null ? null : VideoActivity.this.player();
            }

            @Override
            public String osdTitle() {
                return getOsdTitle();
            }

            @Override
            public boolean isFullscreen() {
                return VideoActivity.this.isFullscreen();
            }
        }, VodPlayerChrome.fromVideo(mBinding, mBinding.widget.clock, 14f), this);
        mClock = mPlayerUi.clock();
        mOsd = mPlayerUi.osd();
        mPiP = mPlayerUi.pip();
        setupAudioStageOverlay();
        mKeyDown = CustomKeyDownVod.create(this);
        setupSeekPreview();
        mTvAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        mObserveDetail = this::setDetail;
        mObservePlayer = this::setPlayer;
        mObserveSearch = this::setSearch;
        mObserveSearchProgress = this::setSearchProgress;
        mBroken = new ArrayList<>();
        mR1 = this::hideControl;
        mR2 = this::updateFocus;
        mR3 = this::setTraffic;
        mR4 = this::showEmpty;
        mSeekProgressFallback = this::hideSeekProgressIfReady;
        mSeekProgressCeiling = this::onSeekProgressCeiling;
        mAudioRefreshLyricsRunnable = this::refreshLyricsNow;
        mApplyAudioBackgroundRunnable = this::applyAudioBackground;
        mHideAudioFocusRunnable = this::hideAudioStageFocusHighlight;
        SpiderDebug.log("video-flow", "initView state ready cost=%dms", System.currentTimeMillis() - start);
        prepareInitialDetailShell();
        checkCast();
        SpiderDebug.log("video-flow", "initView preview ready cost=%dms", System.currentTimeMillis() - start);
        // C111: setViewModel() must stay synchronous. Its LiveData observers are the only receivers of the
        // detail/player results, and onServiceConnected() can arrive before the deferred stages run, where the
        // immersive-audio path dereferences mViewModel through playerContent()/updateActionQuality().
        setViewModel();
        // C111: the spinner requested by checkCast() needs real frames before the heavy tail runs, so the
        // tail is queued in original order and pumped one stage per frame (see launchInitViewStages()).
        deferInitViewStage("1-recycler", () -> {
            setRecyclerView();
            registerFlagSelectionListener();
        });
        deferInitViewStage("2-chrome", () -> {
            setShortDisplay();
            setVideoView();
        });
        deferInitViewStage("3-detail", () -> {
            // Only the detail request is left here; setViewModel() already ran on the initView tick.
            checkId();
        });
        SpiderDebug.log("video-flow", "initView stages queued=%d cost=%dms sinceLaunch=%dms", mInitViewStages.size(), System.currentTimeMillis() - start, getLaunchCost(System.currentTimeMillis()));
        SpiderDebug.log("video-flow", "initView end cost=%dms sinceLaunch=%dms", System.currentTimeMillis() - start, getLaunchCost(System.currentTimeMillis()));
        launchInitViewStages();
    }

    private void applyPlaybackOverlay() {
        if (Setting.isPlaybackOverlayEnabled()) mBinding.control.getRoot().setBackground(PlaybackMenuScrim.create(this));
        else mBinding.control.getRoot().setBackgroundResource(R.color.transparent);
    }

    /**
     * 在首帧揭开预览前先确定详情模式，避免原生增强异步详情回来前短暂显示普通详情按钮。
     * 未配置好 TMDB 时仍保留普通详情入口。
     */
    private void prepareInitialDetailShell() {
        boolean tmdbDetail = shouldLoadTmdbDetail();
        boolean enhancedDetail = tmdbDetail && (isRuntimeOriginalEnhancedMode() || isIntentTmdbPlayback());
        setOriginalEnhancedActionVisibility(enhancedDetail);
        if (enhancedDetail && shouldUseTmdbLayout()) suppressTmdbNativeTextFields();
    }

    @Override
    @SuppressLint("ClickableViewAccessibility")
    protected void initEvent() {
        mBinding.webMode.setOnClickListener(v -> openSourcePage());
        initMetadataCommentsView();
        mBinding.keep.setOnClickListener(view -> onKeep());
        mBinding.following.setOnClickListener(view -> onFollowing());
        mBinding.searchDetail.setOnClickListener(view -> onSearch());
        mBinding.searchDetail.setOnLongClickListener(view -> {
            onGlobalSearch();
            return true;
        });
        mBinding.video.setOnClickListener(view -> onVideo());
        mBinding.change1.setOnClickListener(view -> onChange());
        mBinding.change1.setOnLongClickListener(view -> {
            onGlobalSearch();
            return true;
        });
        mBinding.tmdbRematch.setOnClickListener(view -> onMetadataMatchAction());
        mBinding.tmdbRematch.setOnLongClickListener(view -> {
            showManualTmdbSeasonDialog();
            return true;
        });
        mBinding.episodeTitle.setOnClickListener(view -> showManualTmdbSeasonDialog());
        mBinding.content.setOnClickListener(view -> onContent());
        mBinding.control.action.text.setOnClickListener(guardedView(this::onTrack));
        mBinding.control.action.audio.setOnClickListener(guardedView(this::onTrack));
        mBinding.control.action.video.setOnClickListener(guardedView(this::onTrack));
        mBinding.control.action.speed.setUpListener(this::onSpeedAdd);
        mBinding.control.action.speed.setDownListener(this::onSpeedSub);
        mBinding.control.action.ending.setUpListener(this::onEndingAdd);
        mBinding.control.action.ending.setDownListener(this::onEndingSub);
        mBinding.control.action.opening.setUpListener(this::onOpeningAdd);
        mBinding.control.action.opening.setDownListener(this::onOpeningSub);
        mBinding.control.action.text.setUpListener(this::onSubtitleClick);
        mBinding.control.action.text.setDownListener(this::onSubtitleClick);
        mBinding.control.action.rotate.setUpListener(this::onRotateAdd);
        mBinding.control.action.rotate.setDownListener(this::onRotateSub);
        mBinding.control.action.next.setOnClickListener(view -> checkNext());
        mBinding.control.action.prev.setOnClickListener(view -> checkPrev());
        mBinding.control.action.episodes.setOnClickListener(view -> onEpisodes());
        mBinding.episodeReverse.setOnClickListener(view -> onRevSort());
        mBinding.episodeViewMode.setOnClickListener(view -> toggleEpisodeViewMode());
        mBinding.episodeFileName.setOnClickListener(view -> toggleEpisodeFileName());
        mBinding.episodeReverse.setOnKeyListener((view, keyCode, event) -> onEpisodeHeaderToolKey(view, keyCode, event));
        mBinding.episodeViewMode.setOnKeyListener((view, keyCode, event) -> onEpisodeHeaderToolKey(view, keyCode, event));
        mBinding.episodeFileName.setOnKeyListener((view, keyCode, event) -> onEpisodeHeaderToolKey(view, keyCode, event));
        mBinding.control.action.scale.setOnClickListener(guarded(this::onScale));
        mBinding.control.action.rotate.setOnClickListener(guarded(this::onRotate));
        mBinding.control.action.actionQuality.setOnClickListener(guarded(this::onQuality));
        mBinding.control.action.lut.setOnClickListener(guarded(this::onLut));
        mBinding.control.action.speed.setOnClickListener(guarded(this::onSpeed));
        mBinding.control.action.reset.setOnClickListener(guarded(this::onReset));
        // 错误层的重试复用控制层同一条「重做本次播放」动作：onReset() 会按用户的「重置」
        // 设置决定从头重播还是重新拉流，所以不新写播放路径，也就不会与既有的自动换源
        // （startFlow）产生第二套恢复逻辑。重试成功后的收尾由 showProgress() 负责隐藏错误层。
        mBinding.widget.retry.setOnClickListener(guarded(this::onReset));
        mBinding.control.action.title.setOnClickListener(guarded(this::onTitle));
        mBinding.control.action.player.setOnClickListener(guarded(this::onPlayerKernel));
        mBinding.control.action.player.setOnLongClickListener(view -> onPlayerKernelLong());
        mBinding.control.action.rotate.setOnLongClickListener(view -> onRotateReset());
        mBinding.control.action.decode.setOnClickListener(guarded(this::onDecode));
        mBinding.control.action.playParams.setOnClickListener(guarded(this::onPlayParams));
        mBinding.control.action.multiThreadProxy.setOnClickListener(guarded(this::onMultiThreadProxy));
        mBinding.control.action.panDiagnostic.setOnClickListener(guarded(this::onPanDiagnostic));
        mBinding.control.action.codecCapability.setOnClickListener(guarded(this::onCodecCapability));
        mBinding.control.action.ending.setOnClickListener(guarded(this::onEnding));
        mBinding.control.action.repeat.setOnClickListener(guarded(this::onRepeat));
        mBinding.control.action.search.setOnClickListener(view -> onSearch());
        mBinding.control.action.search.setOnLongClickListener(view -> {
            onGlobalSearch();
            return true;
        });
        mBinding.control.action.change2.setOnClickListener(view -> onChange());
        mBinding.control.action.fullscreen.setOnClickListener(guarded(this::onFullscreen));
        mBinding.control.action.danmaku.setOnClickListener(guarded(this::onDanmaku));
        mBinding.control.action.danmaku.setOnLongClickListener(view -> onDanmakuToggle());
        mBinding.control.action.adFeedback.setOnClickListener(view -> onAdFeedback());
        mBinding.control.action.opening.setOnClickListener(guarded(this::onOpening));
        mBinding.control.action.discMenu.setOnClickListener(view -> {
            hideControl();
            openDiscMenu();
        });
        mBinding.control.action.discMenu.setOnLongClickListener(view -> {
            hideControl();
            showDiscMenuControls();
            return true;
        });
        if (mBinding.control.action.immersiveAudio != null) mBinding.control.action.immersiveAudio.setOnClickListener(view -> toggleImmersiveAudioMode());
        if (mBinding.control.action.cast != null) mBinding.control.action.cast.setOnClickListener(view -> onCast());
        if (mBinding.control.action.timer != null) mBinding.control.action.timer.setOnClickListener(view -> onTimer());
        if (mBinding.control.action.setting != null) mBinding.control.action.setting.setOnClickListener(view -> onPlaybackSetting());
        if (mBinding.audioPlay != null) mBinding.audioPlay.setOnClickListener(view -> checkPlay());
        if (mBinding.audioNext != null) mBinding.audioNext.setOnClickListener(view -> checkNext());
        if (mBinding.audioPrev != null) mBinding.audioPrev.setOnClickListener(view -> checkPrev());
        if (mBinding.audioRepeatAction != null) mBinding.audioRepeatAction.setOnClickListener(view -> onRepeat());
        if (mBinding.audioQueueAction != null) mBinding.audioQueueAction.setOnClickListener(view -> onAudioQueue());
        if (mBinding.audioLyricsAction != null) mBinding.audioLyricsAction.setOnClickListener(view -> onLyricsSearch());
        if (mBinding.audioKeepAction != null) mBinding.audioKeepAction.setOnClickListener(view -> onKeep());
        if (mBinding.audioCastAction != null) mBinding.audioCastAction.setOnClickListener(view -> onCast());
        if (mBinding.audioSettingAction != null) mBinding.audioSettingAction.setOnClickListener(view -> onSetting());
        if (mBinding.audioKaraokeAction != null) mBinding.audioKaraokeAction.setOnClickListener(view -> onKaraokeMode());
        if (mBinding.audioBackgroundAction != null) mBinding.audioBackgroundAction.setOnClickListener(view -> randomizeAudioBackgroundMix(false));
        if (mBinding.audioMoreAction != null) mBinding.audioMoreAction.setOnClickListener(view -> onAudioMore());
        if (mBinding.audioTrackAction != null) mBinding.audioTrackAction.setOnClickListener(view -> onTrack(C.TRACK_TYPE_AUDIO));
        if (mBinding.audioSubtitleAction != null) mBinding.audioSubtitleAction.setOnClickListener(view -> onTrack(C.TRACK_TYPE_TEXT));
        if (mBinding.audioStage != null) mBinding.audioStage.setOnClickListener(view -> focusAudioStageDefault());

        mBinding.shortDisplay.setOnClickListener(view -> onShortDisplay());
        mBinding.control.action.speed.setOnLongClickListener(view -> onSpeedLong());
        mBinding.control.action.reset.setOnLongClickListener(view -> onResetToggle());
        mBinding.control.action.ending.setOnLongClickListener(view -> onEndingReset());
        mBinding.control.action.opening.setOnLongClickListener(view -> onOpeningReset());
        setActionFocusScroll();
        mBinding.video.setOnTouchListener(this::onVideoTouch);
        registerFlagSelectionListener();
        mBinding.episode.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (child != null && mBinding.video != mFocus1) mFocus1 = child.itemView;
            }
        });
        mBinding.episode.setOnKeyListener((view, keyCode, event) -> onEpisodeKey(event));
        mBinding.episodeGrid.setOnKeyListener((view, keyCode, event) -> onEpisodeKey(event));
        mBinding.array.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (child != null) selectEpisodeSegment(position, false);
            }
        });
        setupIntroSkipConfirmListener();
    }

    private void setupIntroSkipConfirmListener() {
        mIntroSkipPlayback.setSkipConfirmListener((segment, action) -> {
            if (mIntroSkipConfirmDialog != null && mIntroSkipConfirmDialog.isShowing()) return false;
            mIntroSkipConfirmDialog = new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.intro_skip_confirm_title)
                .setMessage(IntroSkipKinds.confirmMessage(segment))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> action.run())
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> mIntroSkipPlayback.declineConfirmation(segment))
                .show();
            mIntroSkipConfirmDialog.setOnDismissListener(dialog -> {
                mIntroSkipPlayback.cancelConfirmation(segment);
                if (mIntroSkipConfirmDialog == dialog) mIntroSkipConfirmDialog = null;
            });
            return true;
        });
        mIntroSkipPlayback.setSkipNoticeListener(IntroSkipKinds::notifySkipped);
        mIntroSkipPlayback.setSkipConfirmDismisser(this::dismissIntroSkipConfirm);
    }

    private void dismissIntroSkipConfirm() {
        if (mIntroSkipConfirmDialog == null) return;
        try {
            mIntroSkipConfirmDialog.dismiss();
        } catch (Throwable ignored) {
        }
        mIntroSkipConfirmDialog = null;
    }

    private void setActionFocusScroll() {
        HorizontalScrollView scroll = mBinding.control.action.getRoot();
        if (scroll.getChildCount() == 0 || !(scroll.getChildAt(0) instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            child.setOnFocusChangeListener((view, hasFocus) -> {
                if (hasFocus) scroll.post(() -> scroll.smoothScrollTo(Math.max(0, view.getLeft() - ResUtil.dp2px(24)), 0));
            });
        }
    }

    private void setupActionButtons() {
        mActionButtons = new HashMap<>();
        addActionButton(PlayerButtonSetting.NEXT, mBinding.control.action.next);
        addActionButton(PlayerButtonSetting.PREV, mBinding.control.action.prev);
        addActionButton(PlayerButtonSetting.EPISODES, mBinding.control.action.episodes);
        addActionButton(PlayerButtonSetting.RESET, mBinding.control.action.reset);
        addActionButton(PlayerButtonSetting.SEARCH, mBinding.control.action.search);
        addActionButton(PlayerButtonSetting.CHANGE, mBinding.control.action.change2);
        addActionButton(PlayerButtonSetting.FULLSCREEN, mBinding.control.action.fullscreen);
        addActionButton(PlayerButtonSetting.PLAYER, mBinding.control.action.player);
        addActionButton(PlayerButtonSetting.DECODE, mBinding.control.action.decode);
        addActionButton(PlayerButtonSetting.PLAY_PARAMS, mBinding.control.action.playParams);
        addActionButton(PlayerButtonSetting.MULTI_THREAD_PROXY, mBinding.control.action.multiThreadProxy);
        addActionButton(PlayerButtonSetting.PAN_DIAGNOSTIC, mBinding.control.action.panDiagnostic);
        addActionButton(PlayerButtonSetting.CODEC_CAPABILITY, mBinding.control.action.codecCapability);
        addActionButton(PlayerButtonSetting.SPEED, mBinding.control.action.speed);
        addActionButton(PlayerButtonSetting.SCALE, mBinding.control.action.scale);
        addActionButton(PlayerButtonSetting.ROTATE, mBinding.control.action.rotate);
        addActionButton(PlayerButtonSetting.QUALITY, mBinding.control.action.actionQuality);
        addActionButton(PlayerButtonSetting.LUT, mBinding.control.action.lut);
        addActionButton(PlayerButtonSetting.KARAOKE, mBinding.control.action.karaoke);
        addActionButton(PlayerButtonSetting.IMMERSIVE_AUDIO, mBinding.control.action.immersiveAudio);
        addActionButton(PlayerButtonSetting.TEXT, mBinding.control.action.text);
        addActionButton(PlayerButtonSetting.AUDIO, mBinding.control.action.audio);
        addActionButton(PlayerButtonSetting.VIDEO, mBinding.control.action.video);
        addActionButton(PlayerButtonSetting.OPENING, mBinding.control.action.opening);
        addActionButton(PlayerButtonSetting.ENDING, mBinding.control.action.ending);
        addActionButton(PlayerButtonSetting.DANMAKU, mBinding.control.action.danmaku);
        addActionButton(PlayerButtonSetting.AD_FEEDBACK, mBinding.control.action.adFeedback);
        addActionButton(PlayerButtonSetting.TITLE, mBinding.control.action.title);
        addActionButton(PlayerButtonSetting.CAST, mBinding.control.action.cast);
        addActionButton(PlayerButtonSetting.TIMER, mBinding.control.action.timer);
        addActionButton(PlayerButtonSetting.REPEAT, mBinding.control.action.repeat);
        addActionButton(PlayerButtonSetting.SETTING, mBinding.control.action.setting);
        PlayerButtonSetting.applyOrder(mBinding.control.action.container, mActionButtons);
        setupCustomActionButtons();
        updatePanDiagnosticAction();
        updateDiscMenuButton();
    }

    private void addActionButton(String id, View view) {
        mActionButtons.put(id, view);
    }

    /** 相关作品/季行：只有响应里给了 vod_relates 才画，源不给就整行 GONE（老样子）。 */
    private void bindRelates(Vod item) {
        if (mRelateAdapter == null) return;
        java.util.List<Vod> relates = item == null ? java.util.Collections.<Vod>emptyList() : item.getRelates();
        mRelateAdapter.addAll(relates, getId());
        boolean has = !relates.isEmpty();
        mBinding.relateBar.setVisibility(has ? View.VISIBLE : View.GONE);
        mBinding.relateMore.setVisibility(View.GONE);
        if (has) {
            updateRelateMore();
            mBinding.relate.setSelectedPosition(0);
        }
        SpiderDebug.log("video-flow", "relates id=%s count=%d visible=%s", getId(), relates.size(), has);
    }

    /** 相关作品超出一屏才露「更多」：图标单独占一格，不压在名字上面。 */
    private void updateRelateMore() {
        mBinding.relate.post(() -> {
            boolean more = mRelateAdapter != null && !mRelateAdapter.isEmpty()
                && mBinding.relate.canScrollHorizontally(1);
            mBinding.relateMore.setVisibility(more ? View.VISIBLE : View.GONE);
        });
    }

    private void onRelateClick(Vod item) {
        if (item == null) return;
        // 开新层之前先把本页停住：本页若正在放音（内嵌/预览），被盖住后按默认的后台播放策略会继续出声，
        // 上层却已经是另一条详情，等于两层同时在放。只暂停，不自动恢复——返回后由用户自己点播放。
        pauseForOverlayPlayback();
        // folder：进下一层目录（与列表卡 vod_tag=folder 同一出口）；其余：就地换片，重取详情。
        if (item.isFolder()) openRelateFolder(item);
        else switchRelate(item);
    }

    /** 二级目录：拿 vod_id 当 typeId、type_flag=1，走列表页那套逐层下潜，返回键自然退回本页。 */
    private void openRelateFolder(Vod item) {
        com.fongmi.android.tv.bean.Class type = new com.fongmi.android.tv.bean.Class();
        type.setTypeId(item.getId());
        type.setTypeName(item.getName());
        type.setTypeFlag("1");
        SpiderDebug.log("video-flow", "relate folder key=%s id=%s name=%s", getKey(), item.getId(), item.getName());
        VodActivity.start(this, getKey(), Result.type(App.gson().toJson(type)));
    }

    /**
     * 就地换季：不新开页面，把新 vod_id/名字塞回本页 Intent 后走同一套 onNewIntent 收口，
     * 旧季进度先存，随后重新取详情并重绑线路与选集。
     */
    /**
     * 非 folder 的关联条目：开一个新的详情页（同站、新条目），不在本页原地刷。
     *
     * <p>原地刷要按两下才有反应，退的时候还得靠内存栈补一层，层数感也不对；
     * 开新页后返回键天然一层层退，跟列表进详情是同一种手感。
     */
    private void switchRelate(Vod item) {
        SpiderDebug.log("video-flow", "relate open key=%s from=%s to=%s name=%s", getKey(), getId(), item.getId(), item.getName());
        VideoActivity.start(this, getKey(), item.getId(), item.getName(), item.getPic());
    }

    private void setRecyclerView() {
        mBinding.flag.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.flag.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.flag.setAdapter(mFlagAdapter = new FlagAdapter(this));
        mBinding.relate.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.relate.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.relate.setAdapter(mRelateAdapter = new RelateAdapter(this::onRelateClick));
        mBinding.relateMore.setOnClickListener(v -> RelateGridDialog.show(this, mRelateAdapter.getItems(), getId(), this::onRelateClick));
        mBinding.episode.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.episode.setVerticalSpacing(ResUtil.dp2px(8));
        mBinding.episode.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.episode.setAdapter(mEpisodeAdapter = new EpisodeAdapter(this, this::onEpisodeLongClick));
        mEpisodeAdapter.setColumn(1); // 横向滚动，固定1列
        int episodeGridSpan = getEpisodeGridSpanCount();
        mBinding.episodeGrid.setItemAnimator(null);
        mBinding.episodeGrid.setLayoutManager(new GridLayoutManager(this, episodeGridSpan));
        mBinding.episodeGrid.setAdapter(mEpisodeGridAdapter = new EpisodeAdapter(this, this::onEpisodeLongClick));
        mEpisodeGridAdapter.setGridMode(true);
        mEpisodeGridAdapter.setVerticalGridMode(true);
        mEpisodeGridAdapter.setColumn(episodeGridSpan);
        mBinding.quality.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.quality.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.quality.setAdapter(mQualityAdapter = new QualityAdapter(this));
        mBinding.array.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.array.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.array.setAdapter(mArrayAdapter = new ArrayAdapter(this));
        mArrayAdapter.setOnKeyListener((view, keyCode, event) -> onArrayKey(event));
        mBinding.array.setOnKeyListener((view, keyCode, event) -> onArrayKey(event));
        mBinding.array.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (child != null) selectEpisodeSegment(position, false);
            }
        });
        mBinding.part.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.part.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.part.setAdapter(mPartAdapter = new PartAdapter(item -> initSearch(item, false)));
        mBinding.quick.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.quick.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.quick.setAdapter(mQuickAdapter = new QuickAdapter(this));
        mBinding.control.parse.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.control.parse.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.control.parse.setAdapter(mParseAdapter = new ParseAdapter(this));
        mParseAdapter.addAll(VodConfig.get().getParses());
        setupTmdbGridViews();
    }

    private void setupTmdbGridViews() {
        mBinding.tmdbCast.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbCast.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.tmdbPhotos.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbPhotos.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        // 海报行此前漏配 rowHeight（拆分剧照/海报时新增，只加了布局没加这里的配置）：
        // Leanback 的 HorizontalGridView 不设 rowHeight 时行高塌陷为 0，
        // 于是“海报”标签正常显示但一张卡片都看不到。
        mBinding.tmdbPosters.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbPosters.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.tmdbCrew.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbCrew.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.tmdbRecommendations.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbRecommendations.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.tmdbRelatedVideos.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbRelatedVideos.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.tmdbPersonalTmdbRecommendations.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbPersonalTmdbRecommendations.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.tmdbPersonalDoubanRecommendations.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbPersonalDoubanRecommendations.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.tmdbPersonalAiRecommendations.setHorizontalSpacing(ResUtil.dp2px(12));
        mBinding.tmdbPersonalAiRecommendations.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        attachRecommendationLazyLoader(mBinding.tmdbRecommendations, RecommendationRow.RECOMMENDATIONS);
        attachRecommendationLazyLoader(mBinding.tmdbPersonalTmdbRecommendations, RecommendationRow.PERSONAL_TMDB);
        attachRecommendationLazyLoader(mBinding.tmdbPersonalDoubanRecommendations, RecommendationRow.PERSONAL_DOUBAN);
        for (HorizontalGridView row : tmdbMediaRows()) installRowCardFocusLinks(row);
    }

    /** TMDB 详情区块的横向行，顺序与 getEpisodeFocusOrders() 的纵向焦点链保持一致。 */
    private List<HorizontalGridView> tmdbMediaRows() {
        return Arrays.asList(
                mBinding.tmdbCast,
                mBinding.tmdbPhotos,
                mBinding.tmdbPosters,
                mBinding.tmdbRelatedVideos,
                mBinding.tmdbCrew,
                mBinding.tmdbRecommendations,
                mBinding.tmdbPersonalTmdbRecommendations,
                mBinding.tmdbPersonalDoubanRecommendations,
                mBinding.tmdbPersonalAiRecommendations);
    }

    /**
     * 卡片被 RecyclerView 回收后重新接入时，补写它自己的上下焦点目标。
     * 只靠容器的 nextFocusDown 不生效：焦点此刻在卡片上，Android 优先读卡片自身的声明。
     */
    private void installRowCardFocusLinks(HorizontalGridView grid) {
        grid.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View child) {
                applyCardFocusLinks(grid, child);
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View child) {
            }
        });
    }

    private void applyCardFocusLinks(HorizontalGridView grid, View card) {
        card.setNextFocusUpId(grid.getNextFocusUpId());
        card.setNextFocusDownId(grid.getNextFocusDownId());
    }

    /**
     * 按当前可见行重排纵向焦点链：每行只指向上下相邻的可见行，跳过已隐藏的区块。
     * 之前只给容器设 nextFocusDown，遥控在行内卡片上按向下会退回几何搜索，
     * 于是出现“第一张剧照下不去、第二张可以”这类与横向位置相关的不确定行为。
     */
    private void applyTmdbRowFocusChain() {
        List<View> candidates = new ArrayList<>(tmdbMediaRows());
        if (mMetadataCommentsView != null) candidates.add(candidates.indexOf(mBinding.tmdbCrew) + 1, mMetadataCommentsView);
        boolean[] present = new boolean[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            View row = candidates.get(i);
            present[i] = row != null && row.getVisibility() == View.VISIBLE;
            if (row instanceof RecyclerView grid) present[i] &= grid.getAdapter() != null && grid.getAdapter().getItemCount() > 0;
        }
        int[][] links = com.fongmi.android.tv.ui.helper.TmdbRowFocusChain.link(present);
        int ratingsId = 0;
        ViewGroup ratings = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatings);
        if (ratings != null && isVisible(ratings)) ratingsId = R.id.tmdbOmdbRatings;
        int firstRowId = View.NO_ID;
        for (int i = 0; i < candidates.size(); i++) {
            View row = candidates.get(i);
            if (row == null || !present[i]) continue;
            if (firstRowId == View.NO_ID) firstRowId = tmdbRowFocusId(row);
            int upIndex = links[i][0];
            int downIndex = links[i][1];
            int upId = upIndex < 0 ? ratingsId : tmdbRowFocusId(candidates.get(upIndex));
            int downId = downIndex < 0 ? R.id.flag : tmdbRowFocusId(candidates.get(downIndex));
            if (row instanceof MetadataCommentsView comments) {
                if (upId == 0) upId = isVisible(mBinding.tmdbRematch) ? R.id.tmdbRematch : R.id.keep;
                comments.setVerticalFocusLinks(upId, downId);
                continue;
            }
            row.setNextFocusUpId(upId == 0 ? View.NO_ID : upId);
            row.setNextFocusDownId(downId);
            if (row instanceof HorizontalGridView grid) {
                for (int child = 0; child < grid.getChildCount(); child++) {
                    applyCardFocusLinks(grid, grid.getChildAt(child));
                }
            }
        }
        setDetailButtonsNextFocus(ratingsId != 0 ? ratingsId : firstRowId);
    }

    private int tmdbRowFocusId(View row) {
        return row instanceof MetadataCommentsView comments ? comments.getEntryFocusId() : row.getId();
    }

    private void setVideoView() {
        PlayerButtonSetting.apply(mBinding.control.action.danmaku, PlayerButtonSetting.DANMAKU, DanmakuSetting.isLoad());
        PlayerButtonSetting.apply(mBinding.control.action.adFeedback, PlayerButtonSetting.AD_FEEDBACK, isAdFeedbackEnabled());
        applyDanmakuState();
        mBinding.control.action.reset.setText(ResUtil.getStringArray(R.array.select_reset)[Setting.getReset()]);
        setupActionButtons();
        setPlayerButton();
    }

    private void setupCustomActionButtons() {
        ensureCustomButtonContainers();
        for (View view : mCustomActionViews) {
            ViewParent parent = view.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(view);
        }
        mCustomActionViews.clear();
        mCustomPortraitButtonRow.removeAllViews();
        List<MpvConfigStore.CustomButton> buttons = MpvConfigStore.customButtons();
        for (int index = 0; index < buttons.size(); index++) {
            MpvConfigStore.CustomButton button = buttons.get(index);
            if (!button.isButtonVisible()) continue;
            TextView view = new TextView(this);
            view.setTextSize(13);
            view.setTextColor(Color.WHITE);
            view.setGravity(Gravity.CENTER);
            view.setMinHeight(ResUtil.dp2px(40));
            view.setMinWidth(ResUtil.dp2px(56));
            view.setPadding(ResUtil.dp2px(10), ResUtil.dp2px(4), ResUtil.dp2px(10), ResUtil.dp2px(4));
            view.setBackgroundResource(R.drawable.selector_control_sheet_button);
            view.setText(button.title);
            view.setSingleLine(true);
            view.setMaxWidth(ResUtil.dp2px(144));
            view.setEllipsize(TextUtils.TruncateAt.END);
            view.setContentDescription(button.title);
            view.setTag(button.id);
            view.setOnClickListener(item -> {
                player().sendMpvCustomButton(button.id, false);
                setR1Callback();
            });
            view.setOnLongClickListener(item -> {
                player().sendMpvCustomButton(button.id, true);
                setR1Callback();
                return true;
            });
            view.setFocusable(true);
            view.setFocusableInTouchMode(true);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(40));
            params.setMargins(ResUtil.dp2px(4), ResUtil.dp2px(2), ResUtil.dp2px(4), ResUtil.dp2px(2));
            mCustomPortraitButtonRow.addView(view, params);
            mCustomActionViews.add(view);
        }
        updateCustomButtonVisibility();
    }

    private void updateCustomButtonStates() {
        MpvPlayer mpv = service() != null && isOwner()
                && player().getPlayer() instanceof MpvPlayer active ? active : null;
        if (mCustomButtonPlayer != mpv) {
            if (mCustomButtonPlayer != null) mCustomButtonPlayer.removeCustomButtonStateListener(mCustomButtonStateListener);
            mCustomButtonPlayer = mpv;
            if (mpv != null) mpv.addCustomButtonStateListener(mCustomButtonStateListener);
        }
        for (View view : mCustomActionViews) {
            view.setSelected(mpv != null && mpv.isCustomButtonActive((String) view.getTag()));
        }
    }

    private void ensureCustomButtonContainers() {
        if (mCustomPortraitButtons != null) return;
        mCustomPortraitButtons = new HorizontalScrollView(this);
        mCustomPortraitButtons.setHorizontalScrollBarEnabled(false);
        mCustomPortraitButtons.setFillViewport(false);
        mCustomPortraitButtons.setClipToPadding(false);
        mCustomPortraitButtons.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mCustomPortraitButtonRow = new LinearLayout(this);
        mCustomPortraitButtonRow.setGravity(Gravity.CENTER_VERTICAL);
        mCustomPortraitButtonRow.setOrientation(LinearLayout.HORIZONTAL);
        mCustomPortraitButtonRow.setClipChildren(false);
        mCustomPortraitButtons.addView(mCustomPortraitButtonRow, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, ResUtil.dp2px(8));
        ((ViewGroup) mBinding.control.getRoot()).addView(mCustomPortraitButtons, 0, params);
    }

    private void updateCustomButtonVisibility() {
        updateCustomButtonStates();
        boolean visible = service() != null && player().isMpv() && isVisible(mBinding.control.getRoot());
        if (mCustomPortraitButtons != null) mCustomPortraitButtons.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void applyActionButtonSettings() {
        if (mActionButtons != null) PlayerButtonSetting.applyOrder(mBinding.control.action.container, mActionButtons);
    }

    /**
     * 面板里改过「播放器按钮」之后重建一次动作栏：先全部置 VISIBLE 作基线，
     * 再按新的隐藏集/顺序重排，最后补回按能力判断的显隐（轨道、弹幕、投屏、诊断等）。
     */
    private void refreshActionButtonsAfterPanel() {
        if (mActionButtons == null) return;
        for (View view : mActionButtons.values()) if (view != null) view.setVisibility(View.VISIBLE);
        setupActionButtons();
        applyActionButtonVisibility();
        setTrackVisible();
        mBinding.control.action.danmaku.setVisibility(DanmakuSetting.isLoad() ? View.VISIBLE : View.GONE);
        mBinding.control.action.adFeedback.setVisibility(isAdFeedbackActionVisible() ? View.VISIBLE : View.GONE);
    }

    private void applyActionButtonVisibility() {
        updateCustomButtonVisibility();
        PlayerButtonSetting.apply(mBinding.control.action.cast, PlayerButtonSetting.CAST, !isFullscreen());
        updateImmersiveAudioAction();
        updatePanDiagnosticAction();
        updateDiscMenuButton();
        if (mActionButtons != null) PlayerButtonSetting.applyVisibility(mActionButtons);
    }

    private void updatePanDiagnosticAction() {
        if (mBinding == null) return;
        PlayerButtonSetting.apply(mBinding.control.action.panDiagnostic, PlayerButtonSetting.PAN_DIAGNOSTIC, isFullscreen() && canRunPanDiagnostic());
    }

    private void setPlayerButton() {
        mBinding.control.action.player.setText(service() == null ? ResUtil.getStringArray(R.array.select_player)[PlayerSetting.getActivePlayer()] : player().getPlayerText());
    }

    private void updateDiscMenuButton() {
        updateCustomButtonStates();
        MpvPlayer mpv = service() != null && isOwner()
                && player().getPlayer() instanceof MpvPlayer active ? active : null;
        if (mDiscMenuPlayer != mpv) {
            if (mDiscMenuPlayer != null) mDiscMenuPlayer.removeDiscMenuStateListener(mDiscMenuStateListener);
            mDiscMenuPlayer = mpv;
            if (mpv != null) mpv.addDiscMenuStateListener(mDiscMenuStateListener);
        }
        boolean available = mpv != null && mpv.isDiscMenuAvailable();
        if (!available && mBinding.control.action.discMenu.hasFocus()) mBinding.control.action.playParams.requestFocus();
        mBinding.control.action.discMenu.setVisibility(available ? View.VISIBLE : View.GONE);
    }

    private boolean canRunPanDiagnostic() {
        if (service() == null || player().isEmpty()) return false;
        try {
            PanEndpointParser.parse(player().getUrl(), player().getHeaders());
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void updateImmersiveAudioAction() {
        if (mBinding == null) return;
        boolean audioContent = isAudioOnly() || isMusicLike();
        PlayerButtonSetting.apply(mBinding.control.action.immersiveAudio, PlayerButtonSetting.IMMERSIVE_AUDIO, isFullscreen() && audioContent);
        mBinding.control.action.immersiveAudio.setSelected(shouldUseImmersiveAudio());
    }

    private void toggleImmersiveAudioMode() {
        PlayerSetting.putImmersiveAudioMode(!shouldUseImmersiveAudio());
        onImmersiveAudioModeChanged();
    }

    private int getEpisodeColumn() {
        return mEpisodeAdapter == null ? 8 : EpisodeAdapter.getColumn(mEpisodeAdapter.getItems());
    }

    private int getEpisodeGridSpanCount() {
        return TmdbEpisodeGridPolicy.tvAdaptiveSpanCount(getResources().getConfiguration().screenWidthDp);
    }

    private void setDecode() {
        var button = mBinding.control.action.decode;
        String label = player().getDecodeText();
        if (!TextUtils.equals(button.getText(), label)) button.setText(label);
    }

    private void refreshMpvDecodeText() {
        var button = mBinding.control.action.decode;
        if (service() != null && player().isMpv() && button.isShown() && button.isEnabled()) setDecode();
    }

    private void setPlayerKernel() {
        mBinding.control.action.player.setText(player().getPlayerText());
    }

    /**
     * 起播前把内核切到本剧记住的选择，并返回该内核给取址用——取播放地址要按内核区分线路。
     * 记住的内核只对当前线路自己的记录生效；跨源聚合来的记录回落到设置页的全局默认。
     * 老容器（AVI/WMV/RMVB 等）Exo 没有解复用器，记忆里是 EXO 也要改走 IJK，避免总时长 0/黑屏。
     * 播放服务还没连上时先只记会话内核（取址在工作线程上读它），引擎由 onServiceConnected 补齐。
     */
    private int applyHistoryPlayerKernel(String sourceUrl, boolean forcePrepare) {
        int kernel = mHistory == null ? PlayerSetting.getPlayer() : mHistory.getPlaybackPlayerOrDefault(kernelFlag());
        // 历史只记用户的选择；这份作品在这台设备上是否跑得动由播放侧实测决定。
        // 自动回退成功过的内核必须优先，否则每集都会把同一套解码器再失败一次。
        int effective = player() == null ? PlayerSetting.NONE : player().effectivePlayerFor(getPlaybackKey());
        if (effective != PlayerSetting.NONE) kernel = effective;
        // 本地 /file 代理地址正常带原后缀；若被编码/截断丢了后缀，再用当前文件名兜底判断。
        boolean legacyContainer = PlayerSetting.isLegacyContainer(sourceUrl)
                || PlayerSetting.isLegacyContainer(getName());
        if (kernel == PlayerSetting.EXO && legacyContainer) {
            kernel = PlayerSetting.IJK;
            // 只有 SMB 入口先前把会话覆盖成 EXO 时才需要反向覆盖；本地文件没有 EXO 覆盖，
            // 不要把 IJK 写进全局运行期覆盖，否则退出后会影响后续普通播放，看起来像被锁死。
            if (isSmbSource()) PlayerSetting.setRuntimePlayerOverride(PlayerSetting.IJK);
        }
        PlayerSetting.putActivePlayer(kernel);
        if (service() == null) {
            mPendingPlayerKernel = kernel;
            return kernel;
        }
        mPendingPlayerKernel = PlayerSetting.NONE;
        player().preparePlayer(kernel, forcePrepare);
        // preparePlayer() 可能在 PlaySpec 建立前就重建引擎，此窗口内归属判假，
        // PlaybackActivity.onPlayerRebuild() 整段跳过（其中含 setProgressPlayer），
        // 进度条会继续读已释放的旧引擎、不再刷新进度，故这里显式跟上新引擎。
        getSeekView().setProgressPlayer(player().getPlayer());
        setPlayerKernel();
        setDecode();
        return kernel;
    }

    private int applyHistoryPlayerKernel(boolean forcePrepare) {
        return applyHistoryPlayerKernel(null, forcePrepare);
    }

    /** 调用点手上只有 URL，用它做老容器判断。 */
    private int applyHistoryPlayerKernel(String sourceUrl) {
        return applyHistoryPlayerKernel(sourceUrl, false);
    }

    /** 当前线路名：内核记忆按线路存，读写都必须带它。 */
    private String kernelFlag() {
        Flag flag = getFlag();
        return flag == null ? "" : flag.getFlag();
    }

    /**
     * 服务连上后补齐本页在等的内核。
     * 服务可能是上一次播放留活下来的，它建 PlayerManager 时读到的还是上一部剧的内核，
     * 所以本页在服务就绪前定下的选择要在这里落到引擎上；没有待办时不动引擎。
     */
    private void applyPendingPlayerKernel() {
        int kernel = mPendingPlayerKernel;
        mPendingPlayerKernel = PlayerSetting.NONE;
        if (!PlayerSetting.isPlayer(kernel)) return;
        player().preparePlayer(kernel);
        // 同上：服务就绪时补的内核重建同样早于 PlaySpec，重建回调被跳过。
        getSeekView().setProgressPlayer(player().getPlayer());
    }

    /**
     * 把用户刚选定的内核写回本剧历史并落盘。
     * 只在用户显式换内核时调用，且用用户选的值而不是会话/引擎状态：
     * 播放页可能重叠存在（上一部剧的 Activity 还没销毁），若挂在每次存历史上，
     * 上一部剧的收尾存档会用别人的会话内核覆盖本剧记住的选择；
     * 而引擎类型还会被播放失败后的自动回退改掉，也不代表用户改了选择。
     */
    private void rememberPlayerKernel(String flag, int type) {
        if (mHistory == null || !PlayerSetting.isPlayer(type)) return;
        mHistory.setKernelForFlag(flag, type);
        syncHistory();
    }

    private void setScale(int scale) {
        if (mHistory != null) mHistory.setScale(scale);
        if (SiteApi.PUSH.equals(getKey())) PlayerSetting.putScale(scale);
        applyResizeMode(scale);
        mBinding.exo.post(() -> applyResizeMode(scale));
        mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
    }

    private void setLut() {
        mBinding.control.action.lut.setText(player().getLutText());
    }

    private void onLutChanged() {
        setLut();
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observeForever(mObserveDetail);
        mViewModel.getPlayer().observeForever(mObservePlayer);
        mViewModel.getSearch().observeForever(mObserveSearch);
        mViewModel.getSearchProgress().observeForever(mObserveSearchProgress);
    }

    private void checkCast() {
        if ((takePendingFullscreen() || isCast()) && !isFullscreen()) enterFullscreen();
        else if (mAudioStageVisible) mBinding.progressLayout.showContent();
        else if (hasInitialPreview()) showInitialPreview();
        else mBinding.progressLayout.showProgress();
    }

    private void checkId() {
        if (detailRequested) return;
        detailRequested = true;
        if (getId().startsWith("push://")) getIntent().putExtra("key", SiteApi.PUSH).putExtra("id", getId().substring(7));
        if (getId().isEmpty() || getId().startsWith("msearch:")) setEmpty(false);
        else {
            // 历史播放要重取详情，连 Vod 级缓存也不能用，否则同样跳过 spider 的 detailContent。
            boolean refreshFromHistory = shouldRefreshDetailFromHistory();
            if (refreshFromHistory || !setCachedTmdbDetail()) getDetail(refreshFromHistory);
        }
    }

    private boolean setCachedTmdbDetail() {
        Vod cached = VodDetailCache.take(getTmdbVodCacheKey());
        VodEventGuard.alignCachedIdentity(cached, getKey(), getId());
        if (cached == null) return false;
        detailStartTime = System.currentTimeMillis();
        detailHealthRecorded = true;
        if (shouldRequestCachedDetailLoading()) mBinding.progressLayout.showProgress();
        SpiderDebug.log("video-flow", "detail cache hit queued key=%s id=%s name=%s", getKey(), getId(), cached.getName());
        if (tryStartFastTmdbPlayback(cached)) {
            return true;
        }
        if (isIntentTmdbPlayback() && shouldWaitForPlaybackService()) {
            queueFastTmdbPlaybackUntilServiceReady(cached);
            return true;
        }
        applyCachedTmdbDetailNextFrame(cached);
        return true;
    }

    private boolean shouldWaitForPlaybackService() {
        return service() == null || mViewModel == null;
    }

    private void queueFastTmdbPlaybackUntilServiceReady(Vod item) {
        mPendingFastTmdbPlaybackVod = item;
        SpiderDebug.log("video-flow", "fast tmdb playback pending service key=%s id=%s name=%s", getKey(), getId(), item.getName());
    }

    // C111: initView's heavy tail cannot run in the same tick that first requests the loading spinner,
    // otherwise the spinner never gets a frame. Stages are queued in original order and pumped one per frame.
    private void deferInitViewStage(String name, Runnable stage) {
        mInitViewStages.addLast(() -> runInitViewStage(name, stage));
        // A stage queued after the chain was launched (the service-ready tail) has no scheduler of its own:
        // the frame-paced chain may already have drained, and pumpInitViewStage() drops the queue on teardown
        // without rescheduling. Re-arm the net so a late stage is still pumped instead of waiting forever.
        if (mInitViewStagesLaunched) armInitViewStageSafetyNet();
    }

    private void runInitViewStage(String name, Runnable stage) {
        long start = System.currentTimeMillis();
        SpiderDebug.log("video-flow", "initView stage-%s begin sinceLaunch=%dms", name, getLaunchCost(start));
        try {
            stage.run();
        } finally {
            SpiderDebug.log("video-flow", "initView stage-%s end cost=%dms", name, System.currentTimeMillis() - start);
        }
    }

    private void launchInitViewStages() {
        if (mInitViewStagesLaunched || mInitViewStages.isEmpty()) return;
        mInitViewStagesLaunched = true;
        mInitViewLastPumpAt = System.currentTimeMillis();
        final View root = mBinding == null ? null : mBinding.getRoot();
        if (root == null) {
            SpiderDebug.log("video-flow", "initView stage schedule fallback root=null left=%d", mInitViewStages.size());
            App.post(this::pumpInitViewStage);
            return;
        }
        ViewTreeObserver observer = root.getViewTreeObserver();
        if (observer == null || !observer.isAlive()) {
            SpiderDebug.log("video-flow", "initView stage schedule fallback observer dead left=%d", mInitViewStages.size());
            App.post(this::pumpInitViewStage);
            return;
        }
        // Wait for one real traversal so the spinner has been painted, then hand the pump to the looper
        // queue; running inside the frame callback would still sit in front of that frame's draw.
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                ViewTreeObserver live = root.getViewTreeObserver();
                if (live.isAlive()) live.removeOnPreDrawListener(this);
                SpiderDebug.log("video-flow", "initView first frame drawn sinceLaunch=%dms stages=%d", getLaunchCost(System.currentTimeMillis()), mInitViewStages.size());
                root.post(VideoActivity.this::pumpInitViewStage);
                return true;
            }
        });
        armInitViewStageSafetyNet();
    }

    // Safety net only: the frame-paced chain owns the pacing, but it dies silently if the root detaches
    // between two stages (postOnAnimation callbacks are then dropped) and the remaining stages never run,
    // which would leave the detail request unissued. Re-arm while stages are left so a stalled chain still
    // finishes; a drained queue means the chain already did its job and the net stops.
    private void armInitViewStageSafetyNet() {
        final View root = mBinding == null ? null : mBinding.getRoot();
        if (root == null) return;
        root.postDelayed(() -> {
            if (mInitViewStages.isEmpty()) return;
            // Only take over when the frame-paced chain has really stalled; otherwise the net would add a
            // second, slower pacing source and drain one stage per 500ms on a slow first frame.
            if (System.currentTimeMillis() - mInitViewLastPumpAt < INIT_VIEW_STAGE_STALL_TIMEOUT_MS) {
                armInitViewStageSafetyNet();
                return;
            }
            SpiderDebug.log("video-flow", "initView stage schedule fallback stalled left=%d", mInitViewStages.size());
            pumpInitViewStage();
            armInitViewStageSafetyNet();
        }, INIT_VIEW_STAGE_FALLBACK_DELAY_MS);
    }

    private void pumpInitViewStage() {
        mInitViewLastPumpAt = System.currentTimeMillis();
        Runnable stage = mInitViewStages.pollFirst();
        if (stage == null) return;
        if (isFinishing() || isDestroyed()) {
            int dropped = mInitViewStages.size() + 1;
            mInitViewStages.clear();
            SpiderDebug.log("video-flow", "initView stages dropped finishing=%s destroyed=%s dropped=%d key=%s id=%s", isFinishing(), isDestroyed(), dropped, getKey(), getId());
            return;
        }
        stage.run();
        scheduleNextInitViewStage();
    }

    private void scheduleNextInitViewStage() {
        if (mInitViewStages.isEmpty()) return;
        final View root = mBinding == null ? null : mBinding.getRoot();
        if (root == null || !root.isAttachedToWindow()) {
            SpiderDebug.log("video-flow", "initView stage schedule fallback attached=false left=%d", mInitViewStages.size());
            App.post(this::pumpInitViewStage);
            return;
        }
        // Two frame callbacks leave at least two drawn frames between stages; the looper post then puts the
        // next stage after that frame's traversal instead of before it.
        root.postOnAnimation(() -> root.postOnAnimation(() -> root.post(VideoActivity.this::pumpInitViewStage)));
    }

    private void registerFlagSelectionListener() {
        if (mFlagSelectionListenerRegistered || mFlagAdapter == null) return;
        mFlagSelectionListenerRegistered = true;
        mBinding.flag.addOnChildViewHolderSelectedListener(new FlagSelectionListener(mBinding.flag, mFlagAdapter, this));
        SpiderDebug.log("video-flow", "flag selection listener registered flags=%d", mFlagAdapter.getItemCount());
    }

    // C111: request the full-page spinner only when this tick really has nothing to reveal anyway. checkCast()
    // already revealed the shell/preview for those branches, and the fast playback path forces the content
    // state a few statements later, so asking for progress there would only flip the visible state back.
    private boolean shouldRequestCachedDetailLoading() {
        if (shouldRevealShellWhileLoading()) return false;
        if (hasInitialPreview() || mAudioStageVisible) return false;
        return !isIntentTmdbPlayback();
    }

    private void flushPendingFastTmdbPlayback() {
        Vod item = mPendingFastTmdbPlaybackVod;
        if (item == null) return;
        mPendingFastTmdbPlaybackVod = null;
        if (mFastTmdbPlaybackStarted) {
            App.removeCallbacks(mPendingFastTmdbPlaybackStart);
            App.post(mPendingFastTmdbPlaybackStart, TMDB_FAST_PLAYBACK_START_DELAY_MS);
            return;
        }
        if (tryStartFastTmdbPlayback(item)) return;
        applyCachedTmdbDetailNextFrame(item);
    }

    private void applyCachedTmdbDetailNextFrame(Vod item) {
        mBinding.getRoot().postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            long start = System.currentTimeMillis();
            setDetail(Result.vod(item));
            SpiderDebug.log("video-flow", "detail cache apply cost=%dms key=%s id=%s name=%s", System.currentTimeMillis() - start, getKey(), getId(), item.getName());
        }, TMDB_CACHED_DETAIL_APPLY_DELAY_MS);
    }

    private boolean tryStartFastTmdbPlayback(Vod item) {
        if (!isIntentTmdbPlayback() || mFastTmdbPlaybackStarted || item == null) return false;
        long start = System.currentTimeMillis();
        mSourceEpisodeSeasonCache.clear();
        mVod = item;
        mFastTmdbPlaybackStarted = true;
        mFastTmdbFullDetailBound = false;
        takeFastTmdbDetailCache();
        prepareFastTmdbPlaybackItem(item);
        mBinding.name.setText(getFastTmdbPlaybackInitialName(item));
        mBinding.widget.title.setText(getFastTmdbPlaybackInitialTitle(item));
        mBinding.widget.title.setSelected(true);
        setText(item);
        hydrateFastTmdbPlaybackDetail(item);
        requestInitialPlaybackFocus();
        showProgress();
        showFastTmdbPlaybackContent();
        SpiderDebug.log("video-flow", "fast tmdb playback reveal cost=%dms key=%s episode=%s", System.currentTimeMillis() - start, getKey(), getIntentPlaybackEpisodeName());
        if (shouldWaitForPlaybackService()) {
            queueFastTmdbPlaybackUntilServiceReady(item);
            return true;
        }
        App.removeCallbacks(mPendingFastTmdbPlaybackStart);
        App.post(mPendingFastTmdbPlaybackStart, TMDB_FAST_PLAYBACK_START_DELAY_MS);
        return true;
    }

    private String getFastTmdbPlaybackInitialName(Vod item) {
        return item == null || TextUtils.isEmpty(item.getName()) ? getName() : item.getName();
    }

    private CharSequence getFastTmdbPlaybackInitialTitle(Vod item) {
        String name = getFastTmdbPlaybackInitialName(item);
        String episode = TextUtils.isEmpty(getIntentPlaybackEpisodeName()) ? getMark() : getIntentPlaybackEpisodeName();
        return TextUtils.isEmpty(episode) || TextUtils.equals(name, episode) ? name : getString(R.string.detail_title, name, episode);
    }

    private void showFastTmdbPlaybackContent() {
        if (!mBinding.progressLayout.isContent()) {
            mBinding.progressLayout.showContent();
            SpiderDebug.log("video-flow", "fast tmdb playback content reveal key=%s id=%s", getKey(), getId());
        }
    }

    private void startPendingFastTmdbPlayback() {
        if (isFinishing() || isDestroyed() || !mFastTmdbPlaybackStarted || mVod == null) return;
        if (service() == null || mViewModel == null) return;
        long start = System.currentTimeMillis();
        Vod item = mVod;
        prepareFastTmdbPlaybackItem(item);
        Flag flag = findFastTmdbPlaybackFlag(item);
        Episode episode = findFastTmdbPlaybackEpisode(flag);
        if (flag == null || episode == null || TextUtils.isEmpty(episode.getUrl())) {
            mFastTmdbPlaybackStarted = false;
            // 快速起播失败回落时从未起播，状态收圈路径全都到不了，这里必须显式收起加载圈，否则转圈永久残留。
            hideProgress();
            SpiderDebug.log("video-flow", "fast tmdb playback missing playable episode key=%s id=%s", getKey(), getId());
            applyCachedTmdbDetailNextFrame(item);
            return;
        }
        mFastPlaybackFlag = flag;
        mFastPlaybackEpisode = episode;
        if (!TextUtils.equals(mBinding.name.getText(), item.getName())) {
            mBinding.name.setText(item.getName());
        }
        CharSequence playbackTitle = getPlaybackControlTitle(episode);
        if (!TextUtils.equals(mBinding.widget.title.getText(), playbackTitle)) {
            mBinding.widget.title.setText(playbackTitle);
        }
        playerStartTime = System.currentTimeMillis();
        beginPlayHealth();
        prepareFastTmdbPlaybackHistory(item, flag, episode);
        SpiderDebug.log("video-flow", "fast tmdb playback start cost=%dms key=%s flag=%s episode=%s url=%s", System.currentTimeMillis() - start, getKey(), flag.getFlag(), episode.getName(), episode.getUrl());
        // 快播路径不经过 getPlayer：不在这里补发，插件第一次点击就会读到上一集的上下文。
        publishPluginEpisodeContext(episode);
        if (!beginPlayerContentRequest(getKey(), flag.getFlag(), episode.getUrl())) return;
        mPlaybackFlagKey = playbackFlagKey(flag);
        mViewModel.playerContent(getKey(), flag.getFlag(), episode.getUrl(), applyHistoryPlayerKernel(episode.getUrl()));
        mBinding.getRoot().post(() -> hydrateFastTmdbPlaybackDetail(item));
        applyFastTmdbPlaybackFullDetailNextFrame(item);
    }

    private void applyFastTmdbPlaybackFullDetailNextFrame(Vod item) {
        if (mFastTmdbFullDetailBound) return;
        mFastTmdbFullDetailBound = true;
        mBinding.getRoot().postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            long start = System.currentTimeMillis();
            prepareFastTmdbPlaybackItem(item);
            setDetail(Result.vod(item));
            SpiderDebug.log("video-flow", "fast tmdb full detail bind cost=%dms key=%s id=%s name=%s", System.currentTimeMillis() - start, getKey(), getId(), item.getName());
        }, TMDB_CACHED_DETAIL_APPLY_DELAY_MS);
    }

    private void prepareFastTmdbPlaybackItem(Vod item) {
        item.checkPic(firstNonEmpty(getPic(), getTmdbVodPic()));
        item.checkName(getName());
        item.checkContent(firstNonEmpty(item.getContent(), getTmdbVodContent(), getContent()));
        setIfEmpty(item.getYear(), getTmdbVodYear(), item::setYear);
        setIfEmpty(item.getArea(), getTmdbVodArea(), item::setArea);
        setIfEmpty(item.getTypeName(), getTmdbVodType(), item::setTypeName);
        setIfEmpty(item.getDirector(), getTmdbVodDirector(), item::setDirector);
        setIfEmpty(item.getActor(), getTmdbVodActor(), item::setActor);
    }

    private void hydrateFastTmdbPlaybackDetail(Vod item) {
        if (isFinishing() || isDestroyed() || item == null) return;
        long start = System.currentTimeMillis();
        boolean cacheHit = applyFastTmdbDetailCache(item);
        String content = firstNonEmpty(item.getContent(), getTmdbVodContent(), getContent());
        String artwork = firstNonEmpty(getHistoryTmdbArtwork(), getInitialArtwork(item), getPic());
        String wall = firstNonEmpty(cachedFastTmdbBackdrop(), getWallPic(), mHistory == null ? "" : mHistory.getWallPic());
        if (!TextUtils.isEmpty(content)) {
            item.setContent(content);
            mBinding.content.setTag(content);
            if (isTmdbMode() && !isIntentTmdbPlayback()) {
                suppressTmdbNativeTextFields();
                mBinding.tmdbOverview.setSingleLine(false);
                mBinding.tmdbOverview.setHorizontallyScrolling(false);
                mBinding.tmdbOverview.setMaxLines(Integer.MAX_VALUE);
                CharSequence overview = getString(R.string.detail_content, content);
                if (!TextUtils.equals(mBinding.tmdbOverview.getText(), overview)) {
                    mBinding.tmdbOverview.setText(overview);
                }
                mBinding.tmdbOverview.setVisibility(View.VISIBLE);
                mBinding.tmdbOverview.post(this::updateTmdbOverviewButton);
            }
        }
        if (!TextUtils.isEmpty(item.getName()) && !TextUtils.equals(mBinding.name.getText(), item.getName())) {
            mBinding.name.setText(item.getName());
        }
        if (!TextUtils.isEmpty(wall)) setContextWall(wall);
        if (mHistory != null) {
            if (!TextUtils.isEmpty(item.getName())) mHistory.setVodName(historyVodName(item));
            enrichHistoryMeta(item);
            if (!TextUtils.isEmpty(wall)) mHistory.setWallPic(wall);
            if (History.isMissingArtwork(mHistory.getVodPic())
                    && !TextUtils.isEmpty(artwork) && !History.isMissingArtwork(artwork)) {
                mHistory.setVodPic(artwork);
            }
            if (!TextUtils.isEmpty(mHistory.getVodPic())) {
                loadArtwork(mHistory.getVodPic());
                updateEpisodeFallbackStillUrl();
            }
            setMetadata();
            PlaybackEventCollector.get().updateHistory(mHistory);
        }
        SpiderDebug.log("video-flow", "fast tmdb detail hydrate cost=%dms key=%s content=%s artwork=%s cache=%s", System.currentTimeMillis() - start, getKey(), !TextUtils.isEmpty(content), !TextUtils.isEmpty(artwork), cacheHit);
    }

    private boolean applyFastTmdbDetailCache(Vod item) {
        TmdbDetailCache.Entry cached = takeFastTmdbDetailCache();
        if (cached == null || item == null) return false;
        mFastTmdbDetailCache = cached;
        JsonObject detail = cached.getDetail();
        String overview = cachedTmdbOverview(detail);
        if (!TextUtils.isEmpty(overview) && (TextUtils.isEmpty(item.getContent()) || overview.length() > item.getContent().length())) {
            item.setContent(overview);
        }
        String title = new com.fongmi.android.tv.service.TmdbService().preferredTitle(cached.getItem(), detail, currentTmdbConfig());
        if (TextUtils.isEmpty(title)) title = firstNonEmpty(cachedTmdbString(detail, "title"), cachedTmdbString(detail, "name"), cached.getItem() == null ? "" : cached.getItem().getTitle());
        if (!TextUtils.isEmpty(title) && TextUtils.isEmpty(item.getName())) item.setName(title);
        String artwork = firstNonEmpty(cachedFastTmdbPoster(cached), cachedFastTmdbBackdrop(cached));
        if (!TextUtils.isEmpty(artwork) && TextUtils.isEmpty(item.getPic())) item.setPic(artwork);
        return true;
    }

    private String cachedFastTmdbBackdrop() {
        return cachedFastTmdbBackdrop(mFastTmdbDetailCache);
    }

    private String cachedFastTmdbBackdrop(TmdbDetailCache.Entry cached) {
        if (cached == null) return "";
        return firstNonEmpty(cachedTmdbImage(cached.getDetail(), "backdrop_path", true), cached.getItem() == null ? "" : cached.getItem().getBackdropUrl());
    }

    private void setIfEmpty(String current, String value, java.util.function.Consumer<String> setter) {
        if (TextUtils.isEmpty(current) && !TextUtils.isEmpty(value)) setter.accept(value);
    }

    private String cachedFastTmdbPoster(TmdbDetailCache.Entry cached) {
        if (cached == null) return "";
        return firstNonEmpty(cachedTmdbImage(cached.getDetail(), "poster_path"), cached.getItem() == null ? "" : cached.getItem().getPosterUrl());
    }

    private TmdbDetailCache.Entry takeFastTmdbDetailCache() {
        if (mFastTmdbDetailCacheChecked) return mFastTmdbDetailCache;
        mFastTmdbDetailCacheChecked = true;
        mFastTmdbDetailCache = TmdbDetailCache.take(getIntent().getStringExtra(TmdbDetailCache.EXTRA_KEY), getTmdbItem(), currentTmdbLanguage());
        if (mFastTmdbDetailCache != null) {
            TmdbItem item = mFastTmdbDetailCache.getItem();
            SpiderDebug.log("video-flow", "fast tmdb detail memory-cache hit title=%s media=%s id=%d", item == null ? "" : item.getTitle(), item == null ? "" : item.getMediaType(), item == null ? 0 : item.getTmdbId());
        }
        return mFastTmdbDetailCache;
    }

    private String cachedTmdbOverview(JsonObject detail) {
        try {
            return new com.fongmi.android.tv.service.TmdbService().translatedOverview(detail, currentTmdbConfig());
        } catch (Throwable e) {
            return cachedTmdbString(detail, "overview");
        }
    }

    private com.fongmi.android.tv.bean.TmdbConfig currentTmdbConfig() {
        try {
            return com.fongmi.android.tv.bean.TmdbConfig.effectiveCurrent();
        } catch (Throwable e) {
            return null;
        }
    }

    private String currentTmdbLanguage() {
        return TmdbLanguagePolicy.requestLanguage(currentTmdbConfig(), Setting.getLanguage());
    }

    private String cachedTmdbImage(JsonObject detail, String key) {
        return cachedTmdbImage(detail, key, false);
    }

    private String cachedTmdbImage(JsonObject detail, String key, boolean backdrop) {
        String path = cachedTmdbString(detail, key);
        if (TextUtils.isEmpty(path)) return "";
        if (path.startsWith("http://") || path.startsWith("https://")) return path;
        String base = "";
        try {
            com.fongmi.android.tv.bean.TmdbConfig config = com.fongmi.android.tv.bean.TmdbConfig.effectiveCurrent();
            base = backdrop ? config.getBackdropBase() : config.getImageBase();
        } catch (Throwable ignored) {
        }
        return TextUtils.isEmpty(base) ? path : base + (path.startsWith("/") ? path : "/" + path);
    }

    private JsonObject cachedTmdbObject(JsonObject object, String key) {
        if (object == null || TextUtils.isEmpty(key) || !object.has(key) || object.get(key).isJsonNull() || !object.get(key).isJsonObject()) return null;
        return object.getAsJsonObject(key);
    }

    private JsonArray cachedTmdbArray(JsonObject object, String key) {
        if (object == null || TextUtils.isEmpty(key) || !object.has(key) || object.get(key).isJsonNull() || !object.get(key).isJsonArray()) return null;
        return object.getAsJsonArray(key);
    }

    private String cachedTmdbString(JsonObject object, String key) {
        if (object == null || TextUtils.isEmpty(key) || !object.has(key) || object.get(key).isJsonNull()) return "";
        try {
            return object.get(key).getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    private String firstNonEmpty(String... values) {
        if (values == null) return "";
        for (String value : values) if (!TextUtils.isEmpty(value)) return value;
        return "";
    }

    private Flag findFastTmdbPlaybackFlag(Vod item) {
        if (item == null) return null;
        // 不再退回第一条线路：intent 选集失配时交给正常链路按历史身份重新定位，而不是静默播列表第一条。
        return findIntentPlaybackFlag(item.getFlags(), getIntentPlaybackFlagKey(),
                getIntentPlaybackFlag(), getIntentPlaybackEpisodeUrl());
    }

    private Episode findFastTmdbPlaybackEpisode(Flag flag) {
        // 同上：定位不到就返回 null，由 startPendingFastTmdbPlayback 回落正常链路，绝不取第一集。
        return findIntentPlaybackEpisode(flag, getIntentPlaybackEpisodeName(), getIntentPlaybackEpisodeUrl());
    }

    private void prepareFastTmdbPlaybackHistory(Vod item, Flag flag, Episode episode) {
        mHistory = History.findPlayback(getHistoryKey(), List.of(item.getName(), getName()), item.getFlags(), getHistoryTmdbItem(), currentSourceSeasonNumber(item));
        mHistory = mHistory == null ? createHistory(item) : mHistory;
        if (!TextUtils.isEmpty(getWallPic())) mHistory.setWallPic(getWallPic());
        if (!TextUtils.isEmpty(getMark())) mHistory.setVodRemarks(getMark());
        mHistory.setVodName(historyVodName(item));
        applyInitialHistoryArtwork(item);
        enrichHistoryMeta(item);
        selectFastTmdbPlaybackEpisode(item, flag, episode);
        updateFastTmdbPlaybackHistory(flag, episode);
        setOpeningEndingText();
        float speed = getPlaybackSpeed();
        mBinding.control.action.speed.setText(player().setSpeed(speed));
        PlaybackEventCollector.get().updateHistory(mHistory);
    }

    private void selectFastTmdbPlaybackEpisode(Vod item, Flag selectedFlag, Episode selectedEpisode) {
        if (item == null || selectedFlag == null || selectedEpisode == null) return;
        for (Flag flag : item.getFlags()) flag.toggle(flag == selectedFlag, selectedEpisode);
    }

    private void updateFastTmdbPlaybackHistory(Flag flag, Episode episode) {
        Episode historyEpisode = withSourceSeasonEpisodeIdentity(withIntentTmdbEpisodeIdentity(episode));
        // 快速 TMDB 播放在历史续播或聚合开启时，允许同一标准季集跨线路共享进度。
        boolean crossSource = mHistory.isCrossSourcePlayback();
        boolean shareEpisodeProgress = crossSource || isResumeFromHistory() || Setting.isHistoryAggregationEffective();
        // 历史集 URL 能定位到当前线路条目（同集多版本并存）时才启用版本消歧；换线路/刷新保留集号容错。
        boolean versionAware = flag.containsEpisodeUrl(mHistory.getEpisode());
        boolean sameEpisode = historyEpisode.matchesPlayback(mHistory.getEpisode(), versionAware);
        boolean compatibleFlag = shareEpisodeProgress || TextUtils.equals(mHistory.getVodFlag(), flag.getFlag());
        if (!sameEpisode || !compatibleFlag) mIntroSkipPlayback.reset();
        if (!sameEpisode || !compatibleFlag) {
            EpisodePositionCache.EpisodePosition cached = skipEpisodePositionCache(flag) ? null : EpisodePositionCache.get().get(getKey(), getId(), flag.getFlag(), episodePositionCacheName(episode, currentSourceSeasonNumber()));
            if (cached != null) {
                mHistory.setPosition(cached.position);
                mHistory.setDuration(cached.duration);
            } else {
                mHistory.setPosition(C.TIME_UNSET);
                mHistory.setDuration(C.TIME_UNSET);
            }
        }
        setHistoryFlag(flag);
        mHistory.setVodRemarks(getHistoryEpisodeName(historyEpisode));
        mHistory.setEpisodeUrl(episode.getUrl());
        if (historyEpisode.getTmdbEpisode() != null || !sameEpisode) mHistory.setTmdbEpisodePosition(historyEpisode.playbackIdentity());
    }

    private void resetDetailForNewIntent() {
        resetMetadataSession();
        if (mTmdbUIAdapter != null) mTmdbUIAdapter.beginDetailRequest();
        detailRequested = false;
        detailHealthRecorded = false;
        playHealthRecorded = false;
        revealManualSearch = false;
        episodeGridMode = false;
        mPendingDetail = null;
        mPendingPlayer = null;
        mPendingFastTmdbPlaybackVod = null;
        App.removeCallbacks(mPendingFastTmdbPlaybackStart);
        mVod = null;
        mSourceVodName = "";
        mSourceEpisodeSeasonCache.clear();
        mFastTmdbDetailCache = null;
        mFastPlaybackFlag = null;
        mFastPlaybackEpisode = null;
        mFastTmdbPlaybackStarted = false;
        mFastTmdbDetailCacheChecked = false;
        mTmdbAutoDialogShown = false;
        mTmdbDetailLoading = false;
        mTmdbDetailRevealed = false;
        mTmdbEpisodeFallbackReleased = false;
        mPersonalRecommendationGeneration++;
        mTmdbDialogGeneration++;
        App.removeCallbacks(mR4);
        App.removeCallbacks(mTmdbDetailTimeout);
        App.removeCallbacks(mTmdbEpisodeTimeout);
        resetPendingTmdbBind();
        stopBackdropAutoScroll();
        mBackdropSignature = null;
        mBackdropSlideshowActive = false;
        if (mViewModel != null) mViewModel.stopSearch();
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        if (mBroken != null) mBroken.clear();
        clearDetailAdapters();
        clearTmdbDetailViews();
        // 换条目/重新加载：手动播放状态归零，新条目的待播封面与待办焦点重新判定。
        mManualPlaybackStarted = false;
        mBinding.scroll.scrollTo(0, 0);
        mBinding.name.setText(getName());
        mBinding.widget.title.setText(getName());
        // 换条目后初始焦点照旧交给预览框：手动模式下在预览框上按确认键即完成「全屏 + 起播」。
        requestInitialPlaybackFocus();
        updateVideoCover();
        if (service() != null) {
            player().reset();
            player().stop();
            player().clear();
        }
        updateNavigationKey();
        // singleTop 切换条目时也要先按新 Intent 准备详情壳，不能沿用旧条目的操作按钮。
        prepareInitialDetailShell();
        mBinding.progressLayout.showProgress();
    }

    private void clearDetailAdapters() {
        clearEpisodeGridDecoration();
        if (mFlagAdapter != null) mFlagAdapter.clear();
        if (mRelateAdapter != null) mRelateAdapter.clear();
        mBinding.relateBar.setVisibility(View.GONE);
        mBinding.relateMore.setVisibility(View.GONE);
        if (mEpisodeAdapter != null) {
            mEpisodeAdapter.setUseTmdbCard(false);
            mEpisodeAdapter.clear();
        }
        if (mEpisodeGridAdapter != null) {
            mEpisodeGridAdapter.setUseTmdbCard(false);
            mEpisodeGridAdapter.clear();
        }
        if (mArrayAdapter != null) mArrayAdapter.clear();
        if (mQualityAdapter != null) mQualityAdapter.addAll(Result.empty());
        if (mPartAdapter != null) mPartAdapter.clear();
        if (mQuickAdapter != null) mQuickAdapter.clear();
        mBinding.episodeContainer.setVisibility(View.GONE);
        mBinding.episodeHeader.setVisibility(View.GONE);
        mBinding.episodeReverse.setVisibility(View.GONE);
        mBinding.episodeViewMode.setVisibility(View.GONE);
        mBinding.episodeLoadingIndicator.setVisibility(View.GONE);
        mBinding.quality.setVisibility(View.GONE);
    }

    private void clearTmdbDetailViews() {
        mNativeTmdbContentBound = false;
        mMetadataContent = MetadataDetailContent.EMPTY;
        mDisplayedTmdbPhotos = List.of();
        clearTmdbGrid(mBinding.tmdbCast, R.id.tmdbCastLabel);
        clearTmdbGrid(mBinding.tmdbPhotos, R.id.tmdbPhotosLabel);
        clearTmdbGrid(mBinding.tmdbPosters, R.id.tmdbPostersLabel);
        clearTmdbGrid(mBinding.tmdbCrew, R.id.tmdbCrewLabel);
        clearTmdbGrid(mBinding.tmdbRecommendations, R.id.tmdbRecommendationsLabel);
        clearTmdbGrid(mBinding.tmdbRelatedVideos, R.id.tmdbRelatedVideosLabel);
        clearNativePersonalRecommendations();
        // 重置背景幻灯片去重签名：切换条目时 setupBackdropSlideshow 靠 signature 去重，
        // 不清则新条目剧照与旧 signature 判定“相同”而跳过更新，导致背景海报不换。
        stopBackdropAutoScroll();
        mBackdropSignature = null;
        mBinding.tmdbOverview.setText("");
        mBinding.tmdbOverview.setVisibility(View.GONE);
        mTmdbDetailFieldsApplied = false;
        View ratingsLabel = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatingsLabel);
        View ratings = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatings);
        if (ratingsLabel != null) ratingsLabel.setVisibility(View.GONE);
        if (ratings != null) ratings.setVisibility(View.GONE);
        setTmdbRematchVisible(false);
    }

    private void clearTmdbGrid(RecyclerView grid, int labelId) {
        grid.setAdapter(null);
        grid.setVisibility(View.GONE);
        View label = mBinding.getRoot().findViewById(labelId);
        if (label != null) label.setVisibility(View.GONE);
    }

    private void getDetail() {
        getDetail(false);
    }

    private void getDetail(boolean refresh) {
        if (isOriginSession()) { mOrigin.requestDetail(); return; }
        invalidateAutoDanmaku();
        mPendingPlayer = null;
        cancelKeySeek();
        detailStartTime = System.currentTimeMillis();
        detailHealthRecorded = false;
        SpiderDebug.log("video-flow", "detail start key=%s id=%s name=%s refresh=%s", getKey(), getId(), getName(), refresh);
        prefetchDirectTmdbDetail();
        mViewModel.detailContent(getKey(), getId(), refresh);
    }

    private void prefetchDirectTmdbDetail() {
        if (isRuntimeDirectMode() || mTmdbUIAdapter == null || !mTmdbUIAdapter.isReady()) return;
        mTmdbUIAdapter.beginDetailRequest();
        com.fongmi.android.tv.bean.TmdbItem item = getTmdbItem();
        if (item != null) mTmdbUIAdapter.prefetch(item);
    }

    private final NextEpisodePreload mNextEpisodePreload = new NextEpisodePreload();
    private Result mApplyingOffsetPreloadResult;
    private final com.fongmi.android.tv.playback.vod.VodEpisodeQueue mVodEpisodeQueue =
            new com.fongmi.android.tv.playback.vod.VodEpisodeQueue(this::canCommitVodEpisodeQueue,
                    this::isCurrentVodEpisodeTarget,
                    this::saveVodQueuePredecessor, this::applyVodEpisodeQueue, this::fallbackVodEpisodeQueue);
    private boolean mNextEpisodePreloadForeground;

    private String nextEpisodePreloadBlockReason() {
        if (isOriginSession()) return "origin_session";
        if (mShortDramaQueueSessionActive) return "short_drama_session";
        if (!com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()) return "disabled";
        if (!mNextEpisodePreloadForeground) return "background";
        if (isInPictureInPictureMode()) return "picture_in_picture";
        if (!isOwner() || isFinishing() || isDestroyed() || mHistory == null || service() == null || player() == null)
            return "page_not_ready";
        if (!player().isExo() && !player().isMpv()) return "unsupported_engine";
        if (player().isRepeatOne() || isAudioOnly() || isMusicLike() || hasDiscNavigationTimeline())
            return "ineligible_current_media";
        return null;
    }

    private NextEpisodePreload.Target nextEpisodePreloadTarget() {
        return nextEpisodePreloadBlockReason() == null ? logicalVodQueueTarget() : null;
    }

    private NextEpisodePreload.Target logicalVodQueueTarget() {
        Flag flag = getFlag();
        Episode current = getEpisode();
        Episode next = getAdjacentEpisode(true);
        return flag == null || current == null || next == null || next.isSelected()
                || next.getUrl().isEmpty() || PictureUtil.isPictureUrl(next.getUrl())
                || hasShortDramaStoredPosition(next) ? null
                : new NextEpisodePreload.Target(getHistoryKey(), getKey(), flag.getFlag(), current.getUrl(),
                        getEpisodePlayFlag(flag, next), next.getUrl());
    }

    private void updateNextEpisodePreload() {
        var target = nextEpisodePreloadTarget();
        if (target == null) {
            mVodEpisodeQueue.cancel();
            String reason = nextEpisodePreloadBlockReason();
            if (reason == null) reason = "no_adjacent";
            var owner = player();
            mNextEpisodePreload.traceScheduler(reason, owner != null && owner.isMpv());
            mNextEpisodePreload.reportBlocked(reason);
            return;
        }
        var owner = player();
        var nativePlayer = owner.getPlayer();
        long now = android.os.SystemClock.elapsedRealtime();
        if (mVodEpisodeQueue.isRefused(target)) {
            mNextEpisodePreload.traceScheduler("queue_previously_refused", owner.isMpv());
            resetNextEpisodePreload();
            return;
        }
        if (mVodEpisodeQueue.hasExplicitRequest()) {
            mNextEpisodePreload.traceScheduler("explicit_request", owner.isMpv());
            mVodEpisodeQueue.offer(owner, target, null, null);
            return;
        }
        mNextEpisodePreload.traceScheduler("tick", owner.isMpv());
        long effectiveOpening = effectiveNextEpisodeOpeningMs();
        long effectiveEnding = effectiveNextEpisodeEndingMs();
        boolean queueAllowed = effectiveOpening <= 0 && effectiveEnding <= 0 && PlayerSetting.isAutoPlay();
        mNextEpisodePreload.tick(nativePlayer, target, now, queueAllowed, owner.isMpv(),
                owner.hasRenderedVodFrame(), owner.takeNextEpisodeSeekPending(), effectiveEnding, effectiveOpening);
        var draft = canCommitVodEpisodeQueue(target) ? mNextEpisodePreload.peekPlaylistResult(nativePlayer, target, now) : null;
        mVodEpisodeQueue.offer(owner, canCommitVodEpisodeQueue(target) ? target : null, draft,
                draft == null ? null : buildMetadata().buildUpon().setSubtitle(getAdjacentEpisode(true).getName()).build());
        syncNextEpisodeOffsetPreload(owner, target, nativePlayer, now);
    }

    private boolean canCommitVodEpisodeQueue(NextEpisodePreload.Target target) {
        return target.equals(nextEpisodePreloadTarget()) && effectiveNextEpisodeOpeningMs() <= 0 && effectiveNextEpisodeEndingMs() <= 0;
    }

    private boolean isCurrentVodEpisodeTarget(NextEpisodePreload.Target target) {
        return target != null && target.equals(nextEpisodePreloadTarget());
    }

    private long effectiveNextEpisodeOpeningMs() {
        if (mHistory == null) return 0L;
        if (mHistory.getOpening() > 0) return mHistory.getOpening();
        return peekNextEpisodeIntroSkipOpeningMs();
    }

    private long effectiveNextEpisodeEndingMs() {
        long manual = mHistory == null ? 0L : Math.max(0L, mHistory.getEnding());
        long detected = mIntroSkipPlayback.getPreloadEndingMs(nativePlayerDuration(player()));
        return Math.max(manual, detected);
    }

    private long peekNextEpisodeIntroSkipOpeningMs() {
        Episode current = getEpisode();
        Episode next = getAdjacentEpisode(true);
        if (next == null || next == current) return 0L;
        long nextDuration = player() == null ? 0L : Math.max(0L, player().peekOffsetPreloadDurationMs(next.getUrl()));
        IntroSkipService.Query query = buildIntroSkipQuery(next, nextDuration);
        if (nextDuration > 0 && query != null) mIntroSkipPlayback.preload(query);
        return mIntroSkipPlayback.peekCachedOpeningMs(query);
    }

    private long nativePlayerDuration(com.fongmi.android.tv.player.PlayerManager owner) {
        return owner == null || owner.getPlayer() == null ? 0L : owner.getPlayer().getDuration();
    }

    private void syncNextEpisodeOffsetPreload(com.fongmi.android.tv.player.PlayerManager owner,
            NextEpisodePreload.Target target, androidx.media3.common.Player nativePlayer, long now) {
        if (owner == null || nativePlayer == null || mHistory == null || target == null
                || !com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()
                || player() == null || !player().isExo() || player().isRepeatOne() || isAudioOnly() || isMusicLike()) {
            if (owner != null) owner.cancelOffsetPreloadVod();
            mNextEpisodePreload.clearOffsetCandidate();
            return;
        }
        boolean nativeProjection = !com.fongmi.android.tv.api.SiteApi.supportsJarPreload(target.site())
                && (com.fongmi.android.tv.api.SiteApi.supportsPythonPreload(target.site())
                || com.fongmi.android.tv.api.SiteApi.supportsTypeFourPreload(target.site()));
        long effectiveOpening = effectiveNextEpisodeOpeningMs();
        long effectiveEnding = effectiveNextEpisodeEndingMs();
        boolean nativeHandles = nativeProjection && effectiveOpening <= 0 && effectiveEnding <= 0
                && com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay() && canCommitVodEpisodeQueue(target);
        if (nativeHandles) {
            owner.cancelOffsetPreloadVod();
            mNextEpisodePreload.clearOffsetCandidate();
            return;
        }
        owner.setOffsetPreloadLoadingAllowed(mNextEpisodePreload.isForegroundAdmitted());
        var candidate = mNextEpisodePreload.peekOffsetCandidate(nativePlayer, target, now);
        if (candidate == null) return;
        if (com.fongmi.android.tv.api.SiteApi.isLocalProxyPreparedResult(candidate.prepared())) return;
        var result = com.fongmi.android.tv.api.SiteApi.prepareOffsetPreloadResult(candidate.prepared());
        if (result == null) return;
        var metadata = buildMetadata().buildUpon().setSubtitle(getAdjacentEpisode(true).getName()).build();
        long startMs = Math.max(0L, effectiveOpening);
        if (mHistory.getOpening() <= 0) {
            long preloadedDuration = Math.max(0L, owner.peekOffsetPreloadDurationMs(target.next()));
            if (preloadedDuration > 0) {
                Episode nextEp = getAdjacentEpisode(true);
                IntroSkipService.Query durationQuery = buildIntroSkipQuery(nextEp, preloadedDuration);
                if (durationQuery != null) {
                    mIntroSkipPlayback.preload(durationQuery);
                    long durationOpening = mIntroSkipPlayback.peekCachedOpeningMs(durationQuery);
                    if (durationOpening > 0) startMs = durationOpening;
                }
            }
        }
        long targetMs = com.fongmi.android.tv.setting.PreloadSetting.NEXT_EPISODE_OFFSET_PRELOAD_MS;
        String targetKey = offsetPreloadKey(target, startMs);
        owner.preloadOffsetVod(targetKey, target.next(), result, candidate.prepared(), metadata,
                startMs, targetMs, candidate.createdAtMs(), candidate.loopback());
    }
    private static String offsetPreloadKey(NextEpisodePreload.Target target, long startMs) {
        return target.content() + "|" + target.site() + "|" + target.line() + "|" + target.flag()
                + "|" + target.next() + "|" + startMs;
    }

    private boolean advanceOffsetPreloadedNext(NextEpisodePreload.Target target,
            com.fongmi.android.tv.player.PlayerManager owner, Episode next, long startMs) {
        if (target == null || owner == null || next == null) return false;
        var metadata = buildMetadata().buildUpon().setSubtitle(next.getName()).build();
        String key = offsetPreloadKey(target, startMs);
        if (mHistory == null || mFlagAdapter == null || mViewModel == null) return false;
        Flag flag = getFlag();
        if (flag == null) return false;
        long position = owner.getPosition();
        if (position > 0) mHistory.setPosition(position);
        long duration = nativePlayerDuration(owner);
        if (duration > 0) mHistory.setDuration(duration);
        beginSeamlessEpisodeTransition();
        var slot = owner.activateOffsetPreloadedVod(key, startMs, metadata);
        if (slot == null) {
            endSeamlessEpisodeTransition();
            return false;
        }
        mFlagAdapter.toggle(next);
        setEpisodeAdapter(flag.getEpisodes());
        prepareVodEpisodeUi(flag, next);
        mBinding.widget.title.setSelected(true);
        updateHistory(next, false);
        if (startMs > 0) mIntroSkipPlayback.setResumePosition(startMs);
        long knownNextDuration = slot.durationMs() > 0 ? slot.durationMs() : 0L;
        IntroSkipService.Query nextPlanQuery = buildIntroSkipQuery(next, knownNextDuration);
        if (nextPlanQuery != null) mIntroSkipPlayback.request(nextPlanQuery, this::onIntroSkipPlanLoaded);
        else requestIntroSkipPlan();
        resetNextEpisodePreload();
        mApplyingOffsetPreloadResult = slot.result();
        try {
            mViewModel.adoptOffsetPreloadResult(slot.result());
        } finally {
            mApplyingOffsetPreloadResult = null;
        }
        onTracksChanged();
        return true;
    }

    private void resetNextEpisodePreload() {
        mVodEpisodeQueue.cancel();
        if (player() != null) player().cancelOffsetPreloadVod();
        mNextEpisodePreload.reset();
    }

    private void fallbackVodEpisodeQueue(com.fongmi.android.tv.playback.vod.VodEpisodeQueue.Cutover cutover, boolean moved) {
        if (isFinishing() || isDestroyed() || !isOwner() || player() == null || mViewModel == null
                || !cutover.target().equals(logicalVodQueueTarget())) return;
        resetNextEpisodePreload();
        if (!moved) { onRefresh(); return; }
        saveVodQueuePredecessor(cutover);
        Episode next = getAdjacentEpisode(true);
        Flag flag = getFlag();
        if (next == null || flag == null) return;
        mFlagAdapter.toggle(next);
        setEpisodeAdapter(flag.getEpisodes());
        updateHistory(next, false);
        onRefresh(false);
    }

    private void saveVodQueuePredecessor(com.fongmi.android.tv.playback.vod.VodEpisodeQueue.Cutover cutover) {
        if (mHistory == null || service() == null || !isOwner()) return;
        if (cutover.predecessorPosition() >= 0) mHistory.setPosition(cutover.predecessorPosition());
        if (cutover.predecessorDuration() > 0) mHistory.setDuration(cutover.predecessorDuration());
        PlaybackEventCollector.get().updateHistory(mHistory);
        PlaybackEventCollector.get().onStop(null);
        if (!Setting.isIncognito()) {
            saveShortDramaEpisodeProgress(getEpisode(), cutover.predecessorPosition(), cutover.predecessorDuration());
            mHistory.setCreateTime(System.currentTimeMillis());
            saveHistorySnapshot(false);
        }
    }

    private void applyVodEpisodeQueue(com.fongmi.android.tv.playback.vod.VodEpisodeQueue.Cutover cutover) {
        Flag flag = getFlag();
        Episode next = getAdjacentEpisode(true);
        if (flag == null || next == null || mViewModel == null) {
            fallbackVodEpisodeQueue(cutover, true);
            return;
        }
        mFlagAdapter.toggle(next);
        setEpisodeAdapter(flag.getEpisodes());
        prepareVodEpisodeUi(flag, next);
        mBinding.widget.title.setSelected(true);
        updateHistory(next, false);
        if (cutover.startPositionMs() > 0) mIntroSkipPlayback.setResumePosition(cutover.startPositionMs());
        requestIntroSkipPlan();
        resetNextEpisodePreload();
        mViewModel.adoptVodPlaylistResult(cutover.draft().result(), cutover.handoff());
        onTracksChanged();
        if (com.fongmi.android.tv.BuildConfig.DEBUG) android.util.Log.i(
                cutover.draft().mpv() ? "P12-MPV-QUEUE" : "E-SP8-QUEUE", "native_transition");
    }

    private void invalidateVodRequests() {
        mVodArtworkState.clear();
        mArtworkRequestGeneration++;
        resetNextEpisodePreload();
        mPendingDetail = null;
        mPendingPlayer = null;
        if (mViewModel != null) {
            mViewModel.cancelDetailContent();
            mViewModel.cancelPlayerContent();
        }
    }

    private void getDetail(Vod item) {
        mPendingExplicitEpisodeHistoryMatch = false;
        invalidateVodRequests();
        invalidateAutoDanmaku();
        cancelKeySeek();
        revealManualSearch = false;
        if (!isAutoMode()) mViewModel.stopSearch();
        saveHistory();
        getIntent().putExtra("key", item.getSiteKey());
        getIntent().putExtra("pic", item.getPic());
        getIntent().putExtra("id", item.getId());
        if (item.getPlayId().isEmpty()) clearPlayId();
        else {
            getIntent().putExtra("playId", item.getPlayId());
            getIntent().removeExtra("mark");
        }
        mBinding.scroll.scrollTo(0, 0);
        mClock.setCallback(null);
        updateNavigationKey();
        subtitlePlaybackSession.stop(this);
        mLyricsSearchSeq++;
        mLyricsRefreshSeq++;
        dismissLyricsResultDialog();
        clearLyrics();
        clearKaraokeState();
        if (service() != null) {
            player().reset();
            player().stop();
        }
        getDetail();
    }

    private void setDetail(Result result) {
        long cost = System.currentTimeMillis() - detailStartTime;
        SpiderDebug.log("video-flow", "detail finish cost=%dms empty=%s msg=%s", cost, result.getList().isEmpty(), result.getMsg());
        recordDetailHealth(result, cost);
        // 猫源设置项：点击的本意是开网页，detail 只是副产物。留在这儿会让内嵌页背后压着空白播放页，
        // 也不能走 setEmpty——它在 intent 带 name 时会拿动作名去别的站搜索。
        //
        // 必须排在等播放服务之前：既然不打算播放，就没有等它的理由；等下去还会让判定所依赖的
        // 时间关联窗口过期，重投时反而露出空白页。
        if (com.fongmi.android.tv.api.CatAction.shouldYieldDetail(getKey(), detailStartTime, result)) {
            SpiderDebug.log("video-flow", "detail yield to cat webview key=%s id=%s", getKey(), getId());
            finish();
            return;
        }
        // C111: the adapters are created by initView stage 1-recycler, which now runs after setViewModel()
        // registered this observer. A Result that arrives before stage 1 must wait like a missing service
        // instead of dereferencing mFlagAdapter inside setDetail(Vod).
        if (service() == null || mFlagAdapter == null) {
            mPendingDetail = result;
            SpiderDebug.log("video-flow", "detail pending service key=%s id=%s", getKey(), getId());
            return;
        }
        if (result.getList().isEmpty()) setEmpty(result.hasMsg());
        else setDetail(result.getVod());
        Notify.show(result.getMsg());
    }

    private void setEmpty(boolean finish) {
        if (!getPlayId().isEmpty()) {
            showMissingEpisodeError(R.string.error_episode_not_found);
            return;
        }
        if (finish) {
            finish();
        } else if (getName().isEmpty()) {
            showEmpty();
        } else {
            mBinding.name.setText(getName());
            App.post(mR4, 10000);
            checkSearch(false);
        }
    }

    private void showEmpty() {
        mBinding.progressLayout.showEmpty();
    }

    private void setDetail(Vod item) {
        resetMetadataSession();
        mSourceEpisodeSeasonCache.clear();
        // SMB 的源站详情名是代理 URL；详情回调在任何标题写入前统一还原为文件名，
        // 否则标题会先显示文件名，紧接着被 pushDetail 的 URL 覆盖。
        if (isSmbSource() && !TextUtils.isEmpty(getName())) item.setName(getName());
        mSourceVodName = item.getName();
        mVod = item;
        mSourceClickLinks = com.fongmi.android.tv.ui.helper.SourceClickLinks.from(item);
        resetPendingTmdbBind();
        mTmdbAutoDialogShown = false;
        mTmdbDetailFieldsApplied = false;
        mTmdbEpisodeFallbackReleased = false;
        App.removeCallbacks(mTmdbEpisodeTimeout);
        item.checkPic(getPic());
        item.checkName(getName());
        item.checkContent(getContent());
        applyIntentTmdbVodRemark(item);
        DetailMetadata rawMetadata = MetadataAccess.fromVod(item);
        DetailMetadata.Query metadataQuery = MetadataAccess.query(item);
        TmdbConfig tmdbConfig = TmdbConfig.effectiveCurrent();
        TmdbSourcePayload sourcePayload = TmdbSourcePayloadParser.parse(item.getTmdb());
        TmdbBundle sourceBundle = TmdbSourceAdapter.toBundle(sourcePayload, item, tmdbConfig);
        TmdbSourceState sourceState = TmdbSourceAvailability.classify(item, sourcePayload, sourceBundle);
        DetailRuntimeModePolicy.Decision decision = DetailRuntimeModePolicy.resolve(new DetailRuntimeModePolicy.Input(
                policyConfiguredMode(),
                tmdbConfig.isReady(),
                TmdbSitePolicy.isEnabled(tmdbConfig, getKey(), getId()),
                sourceState
        ));
        applyRuntimeDetailMode(decision.runtimeMode());
        runtimeSourceOnly = decision.sourceOnly();
        runtimeHasSourceBundle = sourceState == TmdbSourceState.RENDERABLE && sourceBundle != null;
        boolean loadTmdbDetail = shouldLoadTmdbDetail();
        setOriginalEnhancedActionVisibility(loadTmdbDetail && (isRuntimeOriginalEnhancedMode() || isIntentTmdbPlayback()));
        if (isIntentTmdbPlayback()) com.fongmi.android.tv.utils.TmdbEpisodeSorter.sort(item);
        applyTmdbEpisodeTitles(item);
        setTmdbRematchVisible(loadTmdbDetail && !runtimeSourceOnly);
        // 非 TMDB：立即揭开，全部内容一次性出现；TMDB：继续停在 loading，等富集完成再揭开
        if (!loadTmdbDetail) mBinding.progressLayout.showContent();
        mBinding.name.setText(item.getName());
        mFlagAdapter.addAll(item.getFlags());
        SpiderDebug.log("detail-flags", "ui=leanback 线路=%d 名称=%s", item.getFlags().size(), flagNames(item.getFlags()));
        bindRelates(item);
        requestInitialPlaybackFocus();
        updateVideoCover();
        App.removeCallbacks(mR4);
        if (!checkHistory(item)) return;
        VodPlaybackController.restoreTorrentSelection(item.getFlags(), mHistory.getFlag(), getPlayId());
        checkFlag(item);
        checkKeepImg();
        setText(item);
        updateKeep();
        bindMetadataSession(item, sourceBundle, rawMetadata, metadataQuery);
        if (loadTmdbDetail) App.post(mTmdbEpisodeTimeout, TMDB_DETAIL_LOAD_TIMEOUT);
        if (loadTmdbDetail) hideNativePersonalRecommendations();
        else loadNativePersonalRecommendations(item);
        if (loadTmdbDetail && shouldShowTmdbLoadingOverlay()) showTmdbDetailLoading();
        else if (loadTmdbDetail) revealShellWhileTmdbLoads();

        // TMDB 增强：自动匹配并增强 Vod
        if (shouldLoadTmdbDetail()) {
            mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory!=null && mHistory.isRevSort());
            mTmdbUIAdapter.setActiveFlag(getFlag());
            if (sourceState == TmdbSourceState.RENDERABLE && sourceBundle != null) {
                SpiderDebug.log("tmdb-tv", "source-first load vodTitle=%s tmdbId=%d media=%s sourceOnly=%s", item.getName(), sourceBundle.item().getTmdbId(), sourceBundle.item().getMediaType(), runtimeSourceOnly);
                mTmdbUIAdapter.loadSource(sourceBundle, item, sourcePayload);
            } else if (decision.networkAllowed()) {
                com.fongmi.android.tv.bean.TmdbItem tmdbItem = getTmdbItem();
                if (tmdbItem != null) {
                    SpiderDebug.log("tmdb-tv", "direct load vodTitle=%s tmdbTitle=%s tmdbId=%d media=%s cache=%s", item.getName(), tmdbItem.getTitle(), tmdbItem.getTmdbId(), tmdbItem.getMediaType(), mFastTmdbDetailCache != null);
                    mTmdbUIAdapter.load(tmdbItem, item, mFastTmdbDetailCache);
                } else {
                    mTmdbUIAdapter.autoMatch(item.getName(), item, getSearchKeyword());
                }
            }
        }
    }

    private boolean shouldLoadTmdbDetail() {
        return mTmdbUIAdapter != null && (runtimeHasSourceBundle || !runtimeSourceOnly && mTmdbUIAdapter.isReady());
    }

    private boolean shouldShowTmdbLoadingOverlay() {
        // 详情页不再整页等 TMDB：站源详情到手就上屏，TMDB 结果到了再原地补齐/替换
        return false;
    }

    /**
     * 原生增强把详情与播放放在同一页：进入即揭开页面骨架，加载态只由播放器窗口内那一层表达，
     * 不再先整页转圈、揭开后再转一次，避免同一次进入出现两层「加载中」。
     */
    private boolean shouldRevealShellWhileLoading() {
        // 影视原生与原生增强一样由播放器窗口表达加载态，避免进场后整页再转一次。
        return isRuntimeOriginalEnhancedMode() || isRuntimeDirectMode();
    }

    private void setOriginalEnhancedActionVisibility(boolean hide) {
        mBinding.shortDisplay.setVisibility(hide ? View.GONE : View.VISIBLE);
        mBinding.change1.setVisibility(hide ? View.VISIBLE : View.GONE);
        mBinding.searchDetail.setVisibility(hide ? View.GONE : View.VISIBLE);
        mBinding.keep.setNextFocusLeftId(hide ? R.id.change1 : R.id.searchDetail);
        mBinding.following.setNextFocusLeftId(R.id.keep);
    }

    private void setTmdbRematchVisible(boolean visible) {
        visible = visible || isMetadataSessionBound();
        mBinding.tmdbRematch.setText(isMetadataSessionBound() ? R.string.metadata_match_action : R.string.detail_tmdb_rematch);
        mBinding.tmdbRematch.setVisibility(visible ? View.VISIBLE : View.GONE);
        updateRematchFocusChain();
    }

    private void updateRematchFocusChain() {
        boolean following = isVisible(mBinding.following);
        boolean visible = isVisible(mBinding.tmdbRematch);
        mBinding.keep.setNextFocusRightId(following ? R.id.following : visible ? R.id.tmdbRematch : View.NO_ID);
        mBinding.following.setNextFocusLeftId(R.id.keep);
        mBinding.following.setNextFocusRightId(visible ? R.id.tmdbRematch : View.NO_ID);
        mBinding.tmdbRematch.setNextFocusLeftId(following ? R.id.following : R.id.keep);
        mBinding.tmdbRematch.setNextFocusRightId(View.NO_ID);
    }

    private void initMetadataCommentsView() {
        ViewGroup parent = (ViewGroup) mBinding.tmdbCrew.getParent();
        mMetadataCommentsView = new MetadataCommentsView(this);
        mMetadataCommentsView.setTextColors(mBinding.content.getCurrentTextColor(), mBinding.content.getCurrentTextColor());
        ViewGroup.MarginLayoutParams params = new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(ResUtil.dp2px(24), 0, ResUtil.dp2px(24), ResUtil.dp2px(16));
        parent.addView(mMetadataCommentsView, parent.indexOfChild(mBinding.tmdbCrew) + 1, params);
    }

    private void applyMetadataComments(MetadataCommentsState state) {
        if (mMetadataCommentsView == null || mMetadataSession == null) return;
        int previousVisibility = mMetadataCommentsView.getVisibility();
        mMetadataCommentsView.bind(isMetadataSessionBound() ? state : MetadataCommentsState.INACTIVE, true,
                this::selectMetadataComments, mMetadataSession::requestComments,
                mMetadataSession::showCommentsDialog, this::onMetadataMatchAction);
        if (previousVisibility != mMetadataCommentsView.getVisibility()) {
            applyTmdbRowFocusChain();
            updateRatingChipFocus();
        }
    }

    private void selectMetadataComments(Kind kind) {
        mMetadataSession.selectComments(kind);
        applyTmdbRowFocusChain();
        updateRatingChipFocus();
    }

    private void applyMetadataContent(MetadataDetailContent content) {
        mMetadataContent = content == null ? MetadataDetailContent.EMPTY : content;
        boolean nativeLoaded = mNativeTmdbContentBound && mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded();
        mDisplayedTmdbPhotos = mMetadataContent.mergePhotos(nativeLoaded ? mTmdbUIAdapter.getPhotos() : List.of());
        bindMetadataPeopleRow(mBinding.tmdbCast, R.id.tmdbCastLabel,
                mMetadataContent.mergeCast(nativeLoaded ? mTmdbUIAdapter.getCast() : List.of()));
        bindMetadataPeopleRow(mBinding.tmdbCrew, R.id.tmdbCrewLabel,
                mMetadataContent.mergeCrew(nativeLoaded ? mTmdbUIAdapter.getCreators() : List.of()));
        if (mDisplayedTmdbPhotos.isEmpty()) {
            clearTmdbGrid(mBinding.tmdbPhotos, R.id.tmdbPhotosLabel);
        } else {
            ArrayObjectAdapter adapter = new ArrayObjectAdapter(new com.fongmi.android.tv.ui.presenter.TmdbPhotoPresenter(this::onTmdbPhotoClick));
            adapter.addAll(0, mDisplayedTmdbPhotos);
            mBinding.tmdbPhotos.setAdapter(new ItemBridgeAdapter(adapter));
            mBinding.tmdbPhotos.setVisibility(View.VISIBLE);
            View label = mBinding.getRoot().findViewById(R.id.tmdbPhotosLabel);
            if (label != null) label.setVisibility(View.VISIBLE);
        }
        applyTmdbRowFocusChain();
        updateRatingChipFocus();
    }

    private void bindMetadataPeopleRow(HorizontalGridView row, int labelId, List<com.fongmi.android.tv.bean.TmdbPerson> people) {
        if (people.isEmpty()) {
            clearTmdbGrid(row, labelId);
            return;
        }
        ArrayObjectAdapter adapter = new ArrayObjectAdapter(new com.fongmi.android.tv.ui.presenter.TmdbCastPresenter(this::onTmdbPersonClick));
        adapter.addAll(0, people);
        row.setAdapter(new ItemBridgeAdapter(adapter));
        row.setVisibility(View.VISIBLE);
        View label = mBinding.getRoot().findViewById(labelId);
        if (label != null) label.setVisibility(View.VISIBLE);
    }

    private boolean isMetadataSessionBound() {
        return mMetadataSession != null && mMetadataSession.isBound();
    }

    private void bindMetadataSession(Vod item, TmdbBundle sourceBundle, DetailMetadata raw, DetailMetadata.Query query) {
        if (isCast() || SiteApi.PUSH.equals(getKey()) || AudioUtil.isAudioSiteEnabled(getKey())
                || isShortDramaSiteEnabled(getKey()) || isIntentTmdbPlayback() || mAudioStageVisible) return;
        captureLegacyMetadataDisplay();
        if (mMetadataSession == null) {
            mMetadataSession = new DetailMetadataSession(this, this::applyDetailMetadataOverlay);
            mMetadataSession.setContentRenderer(this::applyMetadataContent);
            mMetadataSession.setCommentsRenderer(this::applyMetadataComments);
        }
        mMetadataSession.bind(MetadataAccess.currentResource(getKey(), getId()), query, raw,
                sourceBundle == null ? null : TmdbMetadataProvider.fromBundle(sourceBundle));
        setTmdbRematchVisible(false);
    }

    private void updateMetadataTmdb() {
        if (!isMetadataSessionBound()) return;
        mMetadataSession.updateTmdb(mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded() ? null
                : TmdbMetadataProvider.fromTmdb(mTmdbUIAdapter.getTmdbItem(), mTmdbUIAdapter.getTmdbDetail(),
                mTmdbUIAdapter.getCast(), mTmdbUIAdapter.getCreators()),
                mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem(),
                mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbDetail());
    }

    private void resetMetadataSession() {
        applyMetadataContent(MetadataDetailContent.EMPTY);
        restoreLegacyMetadataDisplay();
        mDetailMetadataOverlay = null;
        mLegacyMetadataText.clear();
        mLegacyMetadataVisibility.clear();
        if (mMetadataSession != null) mMetadataSession.reset();
        mNativeTmdbContentBound = false;
        applyMetadataContent(MetadataDetailContent.EMPTY);
    }

    private void closeMetadataSession() {
        applyMetadataContent(MetadataDetailContent.EMPTY);
        if (mMetadataSession != null) mMetadataSession.close();
    }

    private void captureLegacyMetadataDisplay() {
        for (TextView view : new TextView[]{mBinding.name, mBinding.year, mBinding.area, mBinding.type,
                mBinding.actor, mBinding.director, mBinding.tmdbOverview}) {
            mLegacyMetadataText.put(view, view.getText());
            mLegacyMetadataVisibility.put(view, view.getVisibility());
        }
        mLegacyOverview = mBinding.content.getTag();
    }

    private void restoreLegacyMetadataDisplay() {
        for (Map.Entry<TextView, CharSequence> entry : mLegacyMetadataText.entrySet()) {
            entry.getKey().setText(entry.getValue());
            entry.getKey().setVisibility(mLegacyMetadataVisibility.get(entry.getKey()));
        }
        if (!mLegacyMetadataText.isEmpty()) mBinding.content.setTag(mLegacyOverview);
        restoreMetadataRatingDisplay();
    }

    private void applyDetailMetadataOverlay(DetailMetadata metadata) {
        mDetailMetadataOverlay = metadata;
        if (metadata == null) {
            restoreLegacyMetadataDisplay();
            updateVideoCover();
            return;
        }
        if (!isMetadataSessionBound() || mAudioStageVisible || isFinishing() || isDestroyed()) return;
        mBinding.name.setText(metadata.title());
        setText(mBinding.year, R.string.detail_year, metadata.year() == 0 ? "" : Integer.toString(metadata.year()));
        setText(mBinding.area, R.string.detail_area, metadata.region());
        setText(mBinding.type, R.string.detail_type, metadata.genre());
        setText(mBinding.actor, R.string.detail_actor, metadata.actors());
        setText(mBinding.director, R.string.detail_director, metadata.directors());
        mBinding.content.setTag(metadata.overview());
        updateOverviewPreview();
        updateVideoCover();
        applyMetadataRatingDisplay();
    }

    private String ratingFocusKey(View view) {
        Object tag = view.getTag(R.id.tmdbOmdbRatings);
        for (DetailMetadata.RatingSource source : DetailMetadata.RatingSource.values())
            if (matchesMetadataRatingSource(tag, source)) return source.name();
        return tag instanceof String name ? name : "";
    }

    private void withPreservedRatingFocus(Runnable update) {
        boolean outermost = mRatingFocusUpdateDepth++ == 0;
        ViewGroup container = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatings);
        String focusedSource = null;
        int focusedIndex = 0;
        if (outermost && container != null && container.hasFocus()) {
            int visibleIndex = 0;
            for (int i = 0; i < container.getChildCount(); i++) {
                View child = container.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE || !child.isFocusable()) continue;
                if (child.hasFocus()) {
                    focusedSource = ratingFocusKey(child);
                    focusedIndex = visibleIndex;
                    break;
                }
                visibleIndex++;
            }
        }
        try {
            update.run();
        } finally {
            mRatingFocusUpdateDepth--;
            if (focusedSource != null && container.getVisibility() == View.VISIBLE) {
                List<View> visible = new ArrayList<>();
                View target = null;
                for (int i = 0; i < container.getChildCount(); i++) {
                    View child = container.getChildAt(i);
                    if (child.getVisibility() != View.VISIBLE || !child.isFocusable()) continue;
                    visible.add(child);
                    if (focusedSource.equals(ratingFocusKey(child))) target = child;
                }
                if (target == null && !visible.isEmpty()) target = visible.get(Math.min(focusedIndex, visible.size() - 1));
                if (target != null && !target.hasFocus()) target.requestFocus();
            }
        }
    }

    private void restoreMetadataRatingDisplay() {
        withPreservedRatingFocus(() -> {
            for (View view : mMetadataRatingViews) {
                ViewGroup parent = (ViewGroup) view.getParent();
                if (parent != null) parent.removeView(view);
            }
            mMetadataRatingViews.clear();
            for (Map.Entry<View, Integer> entry : mLegacyRatingVisibility.entrySet()) entry.getKey().setVisibility(entry.getValue());
            mLegacyRatingVisibility.clear();
            updateRatingChipFocus();
            applyTmdbRowFocusChain();
        });
    }

    private boolean matchesMetadataRatingSource(Object label, DetailMetadata.RatingSource source) {
        if (!(label instanceof String name)) return false;
        return switch (source) {
            case TMDB -> "TMDB".equalsIgnoreCase(name);
            case DOUBAN -> "豆瓣".equals(name) || "Douban".equalsIgnoreCase(name);
            case BANGUMI -> "Bangumi".equalsIgnoreCase(name);
            case IMDB -> "IMDB".equalsIgnoreCase(name);
        };
    }

    private void applyMetadataRatingDisplay() {
        withPreservedRatingFocus(() -> {
            restoreMetadataRatingDisplay();
            if (mDetailMetadataOverlay == null || mDetailMetadataOverlay.ratings().isEmpty()) return;
            ViewGroup container = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatings);
            if (container == null) return;
            mLegacyRatingVisibility.put(container, container.getVisibility());
            View label = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatingsLabel);
            if (label != null) {
                mLegacyRatingVisibility.put(label, label.getVisibility());
                label.setVisibility(View.VISIBLE);
            }
            for (int i = 0; i < container.getChildCount(); i++) {
                View child = container.getChildAt(i);
                for (DetailMetadata.Rating rating : mDetailMetadataOverlay.ratings()) {
                    if (!matchesMetadataRatingSource(child.getTag(R.id.tmdbOmdbRatings), rating.source())) continue;
                    mLegacyRatingVisibility.put(child, child.getVisibility());
                    child.setVisibility(View.GONE);
                    break;
                }
            }
            for (DetailMetadata.Rating rating : mDetailMetadataOverlay.ratings()) {
                int source = switch (rating.source()) {
                    case TMDB -> R.string.metadata_match_source_tmdb;
                    case DOUBAN -> R.string.metadata_match_source_douban;
                    case BANGUMI -> R.string.metadata_match_source_bangumi;
                    case IMDB -> R.string.metadata_rating_imdb;
                };
                String value = java.math.BigDecimal.valueOf(rating.value()).stripTrailingZeros().toPlainString()
                        + "/" + rating.scale();
                View chip = createOmdbRatingChip(getString(source), value, "#21D07A");
                mMetadataRatingViews.add(chip);
                container.addView(chip);
            }
            container.setVisibility(View.VISIBLE);
            updateRatingChipFocus();
            applyTmdbRowFocusChain();
        });
    }

    private boolean canUseManualTmdbMatch() {
        TmdbConfig config = TmdbConfig.effectiveCurrent();
        return !runtimeSourceOnly && mTmdbUIAdapter != null && mTmdbUIAdapter.isReady()
                && isTmdbSourceEnabled() && config.isReady() && TmdbSitePolicy.isEnabled(config, getKey(), getId());
    }

    private void onMetadataMatchAction() {
        if (!isMetadataSessionBound()) {
            if (canUseManualTmdbMatch()) showManualTmdbMatchDialog();
            return;
        }
        mMetadataSession.showMatchDialog(canUseManualTmdbMatch() ? this::applyMetadataTmdbMatch : null);
    }

    private boolean applyMetadataTmdbMatch(TmdbItem item) {
        if (!canUseManualTmdbMatch()) return false;
        applyManualTmdb(item);
        return true;
    }

    private void showTmdbDetailLoading() {
        mTmdbDetailLoading = true;
        mTmdbDetailRevealed = false;
        // 全屏 loading：隐藏全部内容（含视频窗口），只留转圈，等 TMDB 富集完成或超时再一次性揭开
        if (!mBinding.progressLayout.isProgress()) mBinding.progressLayout.showProgress();
        // setText 等内容填充可能把 remark/actor 等子视图改回 VISIBLE，强制压回隐藏避免泄漏
        mBinding.progressLayout.hideContent();
        App.removeCallbacks(mTmdbDetailTimeout);
        App.post(mTmdbDetailTimeout, TMDB_DETAIL_LOAD_TIMEOUT);
        SpiderDebug.log("tmdb-tv", "detail loading show (full-screen progress)");
    }

    /**
     * 不遮挡整页的加载方式：站源详情到手即揭开骨架（视频窗口、选集、线路都在位），
     * TMDB 富集在原地补齐。会被 TMDB 覆盖的站源文本先压掉，避免揭开后再跳一次文本。
     */
    private void revealShellWhileTmdbLoads() {
        boolean hiddenByLoading = !mBinding.progressLayout.isContent();
        if (!mBinding.progressLayout.isContent()) mBinding.progressLayout.showContent();
        // 原生详情（标题/年份/演员/导演/简介）先展示，TMDB 富集完成后再由 applyTmdbDetailFields 接管
        if (hiddenByLoading && !mBinding.getRoot().hasFocus()) {
            mBinding.video.post(() -> {
                if (!mBinding.getRoot().hasFocus()) requestInitialPlaybackFocus();
            });
        }
        SpiderDebug.log("tmdb-tv", "detail shell revealed while tmdb loads (single loading layer)");
    }

    // TMDB 数据成功返回：揭开内容（仅一次）并应用 TMDB 字段（每次都应用）
    private void finishTmdbDetail() {
        revealTmdbDetail();
        if (mTmdbDetailFieldsApplied) return;
        mTmdbDetailFieldsApplied = true;
        applyTmdbDetailFields();
    }

    // 揭开全屏 loading、一次性显示全部内容，幂等（超时或数据到达都会调用，只执行一次）
    private void revealTmdbDetail() {
        if (mTmdbDetailRevealed) return;
        boolean hiddenByLoading = !mBinding.progressLayout.isContent();
        mTmdbDetailRevealed = true;
        mTmdbDetailLoading = false;
        App.removeCallbacks(mTmdbDetailTimeout);
        mBinding.progressLayout.showContent();
        // 内容从 INVISIBLE 恢复为 VISIBLE 后，焦点需要重新回到播放器。
        // 骨架已经先揭开时不能再抢焦点，否则会把用户已经移到选集上的焦点拽回播放器。
        if (hiddenByLoading) mBinding.video.post(this::requestInitialPlaybackFocus);
        SpiderDebug.log("tmdb-tv", "detail loading reveal (show content)");
    }

    private void applyTmdbDetailFields() {
        restoreLegacyMetadataDisplay();
        setTmdbRematchVisible(!runtimeSourceOnly);
        // 炫彩详情已经在播放页显示前带入完整文本，异步 TMDB 完成时不要再切换右侧布局。
        if (isIntentTmdbPlayback()) {
            mBinding.video.setNextFocusRightId(R.id.content);
            return;
        }

        // 去掉站源自带的集数/演员/导演，集数改用规范化后的 TMDB 信息。
        suppressTmdbNativeTextFields();
        String episodeInfo = mTmdbUIAdapter == null ? "" : mTmdbUIAdapter.getEpisodeDetailText();
        setText(mBinding.remark, 0, episodeInfo);
        mBinding.content.setVisibility(View.GONE);

        // 年份、地区、类型取 TMDB
        if (mTmdbUIAdapter != null) {
            String year = mTmdbUIAdapter.getYear();
            String area = mTmdbUIAdapter.getArea();
            String genres = mTmdbUIAdapter.getGenresText();
            if (!TextUtils.isEmpty(year)) setText(mBinding.year, R.string.detail_year, year);
            if (!TextUtils.isEmpty(area)) setText(mBinding.area, R.string.detail_area, area);
            if (!TextUtils.isEmpty(genres)) setText(mBinding.type, R.string.detail_type, genres);
        }

        // 简介移到站源行下方显示；内容相同时不重置 maxLines，避免播放页再次布局闪动。
        updateOverviewPreview();

        // 简介按钮默认隐藏，焦点先把视频右移到简介按钮（按钮显示时）或搜索按钮
        mBinding.video.setNextFocusRightId(R.id.content);
        captureLegacyMetadataDisplay();
        if (mDetailMetadataOverlay != null) applyDetailMetadataOverlay(mDetailMetadataOverlay);
    }

    /**
     * 把详情文本（mBinding.content 的 tag）铺到简介区做「预览一部分」。
     *
     * 影视原生 (DIRECT) 模式下 mTmdbUIAdapter 为 null，applyTmdbDetailFields() 永不运行，
     * 此前没有任何代码写这个节点，于是简介只能靠点按钮弹窗看，用户报告「简介不显示，
     * 必须点击简介才能弹窗，以前这里会显示一部分」。
     */
    private void updateOverviewPreview() {
        Object desc = mBinding.content.getTag();
        String overview = desc == null ? "" : desc.toString();
        if (TextUtils.isEmpty(overview)) {
            mBinding.tmdbOverview.setText("");
            mBinding.tmdbOverview.setVisibility(View.GONE);
            return;
        }
        CharSequence overviewText = getString(R.string.detail_content, overview);
        if (!TextUtils.equals(mBinding.tmdbOverview.getText(), overviewText)) {
            mBinding.tmdbOverview.setSingleLine(false);
            mBinding.tmdbOverview.setHorizontallyScrolling(false);
            mBinding.tmdbOverview.setMaxLines(Integer.MAX_VALUE);
            mBinding.tmdbOverview.setText(overviewText);
        }
        // 详情列可能已经被沉浸音频收起：setDetail() 里 checkFlag() 排在 setText() 之前，
        // checkFlag()->onItemClick()->onRefresh()->getPlayer() 会先 setAudioStageVisible(true)
        // 把整列（含本节点）收掉，这里再无条件下 show 就会把刚收起的简介重新亮在音频面板旁边。
        // 详情列的显示/隐藏以 setVideoDetailsVisible() 为唯一所有者，本写入只负责是否“有内容”。
        mBinding.tmdbOverview.setVisibility(mAudioStageVisible ? View.GONE : View.VISIBLE);
        mBinding.tmdbOverview.post(this::updateTmdbOverviewButton);
    }

    private void updateTmdbOverviewButton() {
        if (isFinishing() || isDestroyed()) return;
        TextView view = mBinding.tmdbOverview;
        android.text.Layout layout = view.getLayout();
        if (layout != null) {
            int maxLines = getTmdbOverviewMaxLines(view, layout);
            if (view.getMaxLines() != maxLines) {
                view.setMaxLines(maxLines);
                view.post(this::updateTmdbOverviewButton);
                return;
            }
        }
        boolean truncated = isTextTruncated(view);
        // 影视原生没有 TMDB 那条「按钮由富集结果决定」的回显路径，简介按钮是看全文的唯一入口，
        // 不能因为文字恰好没被截断就把它藏掉，否则简介区一旦放得下全文就再也点不开。
        boolean directMode = !isTmdbSourceEnabled();
        boolean showOverviewButton = truncated || directMode || !shouldLoadTmdbDetail();
        mBinding.content.setVisibility(showOverviewButton ? View.VISIBLE : View.GONE);
        mBinding.video.setNextFocusRightId(showOverviewButton ? R.id.content : R.id.keep);
    }

    private int getTmdbOverviewMaxLines(TextView view, android.text.Layout layout) {
        int rowTop = mBinding.row2.getTop();
        int viewTop = view.getTop();
        int verticalPadding = view.getCompoundPaddingTop() + view.getCompoundPaddingBottom();
        int available = rowTop - viewTop - verticalPadding - ResUtil.dp2px(TMDB_OVERVIEW_ROW_GAP_DP + TMDB_OVERVIEW_BOTTOM_GUARD_DP);
        int maxLines = 0;
        for (int i = 0; i < layout.getLineCount(); i++) {
            if (layout.getLineBottom(i) > available) break;
            maxLines = i + 1;
        }
        return Math.max(1, maxLines);
    }

    private boolean isTextTruncated(TextView view) {
        android.text.Layout layout = view.getLayout();
        if (layout == null) return false;
        int lines = layout.getLineCount();
        if (lines <= 0) return false;
        return layout.getEllipsisCount(lines - 1) > 0;
    }

    private void showTmdbDetailFallback() {
        if (mTmdbDetailRevealed) return;
        SpiderDebug.log("tmdb-tv", "detail loading overlay timeout fallback");
        revealTmdbDetail();
        suppressTmdbNativeTextFields();
        showTmdbEpisodeFallback();
    }

    private void showTmdbEpisodeFallback() {
        if (!isTmdbSourceEnabled() || mTmdbUIAdapter == null || !mTmdbUIAdapter.isReady()) return;
        if (mTmdbUIAdapter.isEpisodeMetadataLoaded()) {
            refreshEpisodeTitles();
            return;
        }
        // 不能再以「占位符可见」为前提：选集现在会先上屏，占位符只在一集都没有时出现。
        // 超时后必须置位 fallbackReleased，否则 tmdbEpisodeEnrichmentPending 永远为真，
        // TMDB 匹配失败时表头会永久挂着。
        mTmdbEpisodeFallbackReleased = true;
        SpiderDebug.log("tmdb-tv", "episode metadata timeout fallback, reveal native list");
        if (mBinding.episodeLoadingIndicator.getVisibility() == View.VISIBLE) finishEpisodeLoading();
        else refreshEpisodeTitles();
    }

    private String getDisplaySiteName() {
        // PUSH 不是配置里的站源，getSite() 经常拿到空名字；SMB/推送播放统一显示“推送”。
        return isSmbSource() || SiteApi.PUSH.equals(getKey()) ? getString(R.string.push) : getSite().getDisplayName();
    }

    private void setText(Vod item) {
        setText(item, false);
    }

    private void setText(Vod item, boolean partial) {
        restoreLegacyMetadataDisplay();
        if (!partial || !item.getName().isEmpty()) mBinding.name.setText(item.getName());
        if (!partial || !item.getContent().isEmpty()) mBinding.content.setTag(item.getContent());
        if (!partial) setDetailLyrics(item.getContent());
        else {
            String lyrics = getTimedLyrics(item.getContent());
            if (!TextUtils.isEmpty(lyrics)) {
                mDetailLyrics = lyrics;
                if (!isAudioQueueEpisode(getPlaybackEpisode())) mInlineLyrics = lyrics;
            }
        }
        if (!partial || !item.getYear().isEmpty()) setText(mBinding.year, R.string.detail_year, item.getYear());
        if (!partial || !item.getArea().isEmpty()) setText(mBinding.area, R.string.detail_area, item.getArea());
        if (!partial || !item.getTypeName().isEmpty()) setText(mBinding.type, R.string.detail_type, item.getTypeName());
        setText(mBinding.site, R.string.detail_site, getDisplaySiteName());
        if (!partial || !item.getDirector().isEmpty()) setText(mBinding.director, R.string.detail_director, item.getDirector());
        if (!partial || !item.getActor().isEmpty()) setText(mBinding.actor, R.string.detail_actor, item.getActor());
        if (!partial || !item.getRemarks().isEmpty()) setText(mBinding.remark, 0, item.getRemarks());
        // TMDB 模式下简介区由 applyTmdbDetailFields() 按富集结果接管，此处只喂影视原生，
        // 否则站源简介会先上屏、TMDB 到达后再换一次，产生用户可见的文本闪动。
        if (!isTmdbSourceEnabled()) updateOverviewPreview();
        else if (!shouldLoadTmdbDetail()) updateOverviewPreview();
        updateAudioStageText();
        captureLegacyMetadataDisplay();
        if (mDetailMetadataOverlay != null) applyDetailMetadataOverlay(mDetailMetadataOverlay);
    }

    private void setText(TextView view, int resId, String text) {
        if (TextUtils.isEmpty(text)) {
            // 值缺失时必须清掉文本，不能只置 GONE：带标签的字段渲染出来的是
            // getString(resId, "")，也就是 "导演：" 这种非空字符串，随后
            // setVideoDetailsVisible() 按 !getText().isEmpty() 又把它翻回 VISIBLE，
            // 于是详情页出现只有标签、没有内容的空行（用户截图所见）。
            // 保留旧文本则会在换集后泄漏上一条目的元数据，同样靠清空消掉。
            //
            // resId == 0（remark）不走这条：它的文本可能由 TMDB 集数信息经另一条路径单独写入，
            // 无条件清空会把那条路径的结果抹掉，因此保留原来的"空值不覆盖已有文本"语义。
            if (resId > 0) {
                if (!TextUtils.isEmpty(view.getText())) view.setText(null);
                view.setTag(R.id.tag_click_link, null);
                view.setVisibility(View.GONE);
            }
            return;
        }
        String value = resId > 0 ? getString(resId, text) : text;
        view.setVisibility(View.VISIBLE);
        // 原始文本（含 [a=cr:]）留在 tag 上：buildClickable 会把标记换成 span，渲染后的文本里
        // 已经找不到标记，hasClickLink() 只能靠这里判断这一行到底有没有源站超链接。
        view.setTag(R.id.tag_click_link, text);
        if (TextUtils.equals(view.getText(), value)) return;
        view.setText(Sniffer.buildClickable(value, this::clickableSpan), TextView.BufferType.SPANNABLE);
        view.setLinkTextColor(MDColor.YELLOW_500);
        CustomMovement.bind(view);
        bindExpandableDetailLine(view);
    }

    /**
     * 演员/导演行：名字多到一行放不下时，尾部超链接会被省略号截掉、点不到。
     * 折叠后末尾是可点的省略号：遥控器方向键能停到它上面，按确认键弹窗看完整名单；
     * 名字本身的源站超链接原样保留，选中名字按确认仍然跳转。
     */
    private void bindExpandableDetailLine(TextView view) {
        if (view != mBinding.actor && view != mBinding.director) return;
        DetailLineFolder.remember(view);
        Object tag = view.getTag(R.id.tag_collapsed_max_lines);
        int collapsed = tag instanceof Integer ? (Integer) tag : Math.max(1, view.getMaxLines());
        view.setTag(R.id.tag_collapsed_max_lines, collapsed);
        // 遥控器要先能把焦点停到这一行，再用方向键选中末尾的省略号，按确认键弹窗
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);
        // 宽度要等布局完成，post 一次；换片刷新时再用最新文本重建
        view.post(() -> DetailLineFolder.collapse(view, collapsed, view == mBinding.director));
    }

    private ClickableSpan clickableSpan(Result result) {
        return new ClickableSpan() {
            @Override
            public void onClick(@NonNull View view) {
                VodActivity.start(getActivity(), getKey(), result);
                setRedirect(true);
            }
        };
    }

    private void applyTmdbEpisodeTitles(Vod vod) {
        Map<Integer, String> titles = getEpisodeTitles();
        if (vod == null || titles.isEmpty() || vod.getFlags() == null) return;
        for (Flag flag : vod.getFlags()) {
            for (Episode episode : flag.getEpisodes()) {
                String title = titles.get(episode.getNumber());
                if (TextUtils.isEmpty(title)) continue;
                String displayName = EpisodeTitleFormatter.withSourceFileSize(episode.getName(), EpisodeTitleFormatter.formatTmdbTitle(episode.getNumber(), title), Setting.isTmdbEpisodeFileSize());
                if (TextUtils.equals(episode.getDisplayName(), displayName)) continue;
                episode.setDisplayName(displayName);
            }
        }
    }

    private Map<Integer, String> getEpisodeTitles() {
        Map<Integer, String> titles = new HashMap<>();
        ArrayList<String> values = getIntent().getStringArrayListExtra("tmdb_episode_titles");
        if (values == null) return titles;
        for (String value : values) {
            String[] parts = value.split("\t", 2);
            if (parts.length != 2 || TextUtils.isEmpty(parts[1])) continue;
            try {
                titles.put(Integer.parseInt(parts[0]), parts[1]);
            } catch (NumberFormatException ignored) {
            }
        }
        return titles;
    }

    private boolean isIntentTmdbPlayback() {
        ArrayList<String> values = getIntent().getStringArrayListExtra("tmdb_episode_titles");
        return values != null && !values.isEmpty();
    }

    @Override
    protected Vod getReaderVod() {
        // 把当前正在播放的 Vod（含章节列表）交给阅读器路由，支持小说/漫画章节导航
        return mVod;
    }

    /**
     * 小说/漫画阅读器切换章节时，由播放器执行解析任务（复用完整 playerContent 链路，
     * 含 parse=1 二次解析）。解析结果经 NovelRouter.routeReaderEngine 回传给前台阅读页。
     */
    @Override
    public boolean labPlayEpisode(String chapterUrl) {
        if (chapterUrl == null || chapterUrl.isEmpty()) return false;
        // 宿主已在销毁中：解析结果不会再回到阅读器，直接报「没发出」让它立刻收尾。
        // 另外 SiteViewModel 被清理后 playerContent 会抛 RejectedExecutionException，
        // 那个异常会顺着阅读器的 runOnUiThread 冒出去导致崩溃。
        if (isFinishing() || isDestroyed()) return false;
        Flag flag = getFlag();
        if (flag == null || flag.getEpisodes() == null) return false;
        for (Episode ep : flag.getEpisodes()) {
            if (chapterUrl.equals(ep.getUrl())) {
                getPlayer(flag, ep);
                return true;
            }
        }
        // 章节不在当前线路：阅读器的章节表跨线路合并，这种情况静默返回，
        // 告知调用方没有发出请求，让它立刻收尾在途标记。
        return false;
    }

    private void getPlayer(Flag flag, Episode episode) {
        getPlayer(flag, episode, null);
    }

    private String prepareVodEpisodeUi(Flag flag, Episode episode) {
        invalidateAutoDanmaku();
        // 每一次新的起播都从「还没降过档」开始计数：降档次数只约束同一首歌的连续失败。
        qualityDowngradeSteps = 0;
        mPendingPlayer = null;
        cancelKeySeek();
        publishPluginEpisodeContext(episode);
        mBinding.widget.title.setText(getPlaybackControlTitle(episode));
        playerStartTime = System.currentTimeMillis();
        beginPlayHealth();
        String playFlag = getEpisodePlayFlag(flag, episode);
        String previousEpisodeKey = Objects.toString(mPlaybackEpisodeKey, "");
        mPlaybackEpisodeKey = audioQueueEpisodeKey(episode);
        mVodArtworkState.clear();
        mSkipKaraokeTrackAutoLoad = isMusicLike() && !TextUtils.isEmpty(previousEpisodeKey) && !TextUtils.equals(previousEpisodeKey, mPlaybackEpisodeKey);
        mInlineLyrics = getEpisodeInlineLyrics(episode);
        applyPlaybackArtwork(episode);
        clearLyrics();
        clearKaraokeState();
        if (shouldUseImmersiveAudio()) setAudioStageVisible(true);
        return playFlag;
    }

    /**
     * 集地址本身就是图片时，直接在预览区显示这一张，不建播放器、不请求播放内容。
     */
    private boolean applyPictureEpisode(Flag flag, Episode episode) {
        if (flag == null || episode == null || !PictureUtil.isPictureUrl(episode.getUrl())) return false;
        List<Episode> items = flag.getEpisodes();
        if (items == null || items.isEmpty()) return false;
        int index = Math.max(getSelectedEpisodePosition(items), 0);
        mPictureEpisodes = items;
        mPictureIndex = index;
        mPictureTotal = Math.max(items.size(), 1);
        mPictureUrl = PictureUtil.stripHeaders(episode.getUrl());
        mPictureHeaders = new HashMap<>(PictureUtil.inlineHeaders(episode.getUrl()));
        updateHistory(episode);
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mPlaybackRequestActive = false;
        mPlaybackPlayerStarted = false;
        hideProgress();
        stopPlayback();
        enterPictureMode(mPictureUrl, mPictureHeaders, episode.getDisplayName(), mPictureIndex, mPictureTotal);
        SpiderDebug.log("picture", "episode name=%s index=%d/%d url=%s", episode.getDisplayName(), mPictureIndex + 1, mPictureTotal, mPictureUrl);
        return true;
    }

    /**
     * 已经解析过的漫画再次点集：直接回到看图，不再走一遍 playerContent。
     *
     * <p>XBPQ 漫画的 160 个集都指向同一个播放页地址，重新点一次就要重抓一次播放页（日志里 3~4 秒），
     * 期间播放器还在转圈。图片数组已经拿到，点哪一集就显示哪一张即可。
     */
    private boolean reopenResolvedComic(Flag flag, Episode episode) {
        if (flag == null || episode == null) return false;
        List<Episode> eps = flag.getEpisodes();
        if (eps == null || mPictureEpisodes == null || eps.size() != mPictureEpisodes.size()) return false;
        if (PictureUtil.isPictureUrl(episode.getUrl())) return false;
        if (!PictureUtil.isPictureUrl(mPictureEpisodes.get(0).getUrl())) return false;
        List<Episode> items = mPictureEpisodes;
        mPictureIndex = Math.max(getSelectedEpisodePosition(eps), 0);
        mPictureTotal = items.size();
        mPictureUrl = PictureUtil.stripHeaders(items.get(mPictureIndex).getUrl());
        Map<String, String> headers = new HashMap<>(PictureUtil.inlineHeaders(items.get(mPictureIndex).getUrl()));
        if (mPictureHeaders != null) headers.putAll(mPictureHeaders);
        mPictureHeaders = headers;
        updateHistory(items.get(mPictureIndex));
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        stopPlayback();
        enterPictureMode(mPictureUrl, mPictureHeaders, items.get(mPictureIndex).getDisplayName(), mPictureIndex, mPictureTotal);
        SpiderDebug.log("picture", "reopen comic index=%d/%d url=%s", mPictureIndex + 1, mPictureTotal, mPictureUrl);
        return true;
    }

    private void getPlayer(Flag flag, Episode episode, SiteApi.PreparedVodPlayer prepared) {
        if (reopenResolvedComic(flag, episode)) return;
        String playFlag = prepareVodEpisodeUi(flag, episode);
        // 集地址本身就是图片：直接进看图预览，不再请求 playerContent
        if (applyPictureEpisode(flag, episode)) return;
        SpiderDebug.log("video-flow", "player start key=%s flag=%s episode=%s url=%s", getKey(), playFlag, episode.getName(), episode.getUrl());
        if (!beginPlayerContentRequest(getKey(), playFlag, episode.getUrl())) return;
        mPlaybackFlagKey = playbackFlagKey(flag);
        if (isOriginSession()) {
            if (!mOrigin.requestPlay(flag, episode)) {
                invalidatePlayerContent();
                mPlaybackRequestActive = false;
                mPlaybackPlayerStarted = false;
                showOriginError("原源会话已结束，请返回后重新打开");
                return;
            }
        } else if (prepared == null) {
            mViewModel.playerContent(getKey(), playFlag, episode.getUrl(), applyHistoryPlayerKernel(episode.getUrl()));
        } else {
            mViewModel.playerContent(getKey(), playFlag, episode.getUrl(), applyHistoryPlayerKernel(episode.getUrl()), prepared);
        }
        mBinding.widget.title.setSelected(true);
        updateHistory(episode);
        showProgress();
    }

    /**
     * 把当前集的剧集身份交给插件通道。
     *
     * <p>挂在起播的唯一收口而不是各个点击处：初次进入、点集、自动连播、切线路与阅读器
     * 换章最后都汇到这一个方法，只有在这里注入才不会有某条路径漏发。上下文是可选增强，
     * 任何异常都不许影响播放，所以整段吞掉。
     */
    private void publishPluginEpisodeContext(Episode episode) {
        try {
            com.fongmi.android.tv.bean.TmdbItem item = getMatchedTmdbItem();
            if (item == null) item = getTmdbItem();
            com.google.gson.JsonObject context = com.fongmi.android.tv.plugin.PluginEpisodePayload.of(item, mVod, episode);
            com.fongmi.android.tv.plugin.PluginEpisodeContext.publish(getClass().getSimpleName(), context);
            // episode.changed 与上下文槽共用同一个 of() 结果：插件若从事件读到 A、点击时从槽里读到 B，
            // 表现就是"评论串台"，而这类错在日志里没有任何痕迹。这里传的是 JsonObject，
            // 序列化发生在 helper 内部的 hasSubscribers 短路之后，因此无订阅者时这一行确实零行为。
            com.fongmi.android.tv.plugin.PluginHostEvents.episodeChanged(this, context);
        } catch (Throwable ignored) {
            // 插件上下文是可选增强：拿不到就当没有，绝不影响播放。
        }
    }

    /**
     * 回到本页时重新认领剧集上下文。
     *
     * <p>{@code PluginEpisodeContext} 是全局单槽：播放页发布后本页的快照就被覆盖了，而
     * 返回本页不会触发任何起播路径。不在这里补发，用户走过一次「本页 → 别的页 → 返回」
     * 之后，插件 chip 读到的永远是 {@code null}（名字不匹配即 null）——这是永久缺口，
     * 不是一次竞态。
     *
     * <p>拿不到当前集时直接返回，不发布：{@code publish(name, null)} 的语义是「清除」，
     * 一次没有数据的回归发布会把原本正确的快照擦掉，比不发布更糟。
     */
    private void republishPluginEpisodeContext() {
        try {
            Episode episode = getEpisode();
            if (episode == null) return;
            publishPluginEpisodeContext(episode);
        } catch (Throwable ignored) {
            // 插件上下文是可选增强：任何异常都不许影响播放页回归。
        }
    }

    private void setPlayer(Result result) {
        // 结果到了，这一轮取流就算收工；后面的复用判据不能还认为请求在途。
        mPlayerContentStartedAt = 0;
        boolean prepared = result != null && (mVodEpisodeQueue.isApplying(result) || result == mApplyingOffsetPreloadResult);
        if (prepared && (service() == null || !player().isCurrentVodResult(result))) return;
        invalidateAutoDanmaku();
        cancelKeySeek();
        cancelPendingSeekPreview();
        if (mSeekPreview != null) mSeekPreview.dismiss();
        // null 结果表示这次取流请求已被作废（SiteViewModel.cancelPlayerContent 会向 PLAYER
        // LiveData 写入 null），不会再有结果回调来收圈。守卫若留在这里，onStateChanged 与
        // hidePlaybackProgressIfStale 两条清除路径会永久被挡下，圈再无任何清除路径。
        if (result == null) {
            mPlaybackRequestActive = false;
            mPlaybackPlayerStarted = false;
            return;
        }
        if (isFinishing() || isDestroyed()) return;
        SpiderDebug.log("video-flow", "player finish cost=%dms useParse=%s multi=%s msg=%s", System.currentTimeMillis() - playerStartTime, result.shouldUseParse(), result.getUrl().isMulti(), result.getMsg());
        // XBPQ 漫画（content 是图片地址数组）：当成一条「图集」线路走同一套看图链路
        if (applyXbpqComic(result)) return;
        // 小说正文：预览窗显示正文，确认键进全屏阅读器，不建播放器
        if (applyXbpqNovel(result)) return;
        // 图文帖（只有站点那句「本帖为图文」，没有视频地址）：同样走预览，不进播放器
        if (applyPictureText(result)) return;
        // 图集线路：预览窗显示图片，不建播放器；确认键进全屏看图
        SpiderDebug.log("picture", "check needParse=%s parse=%s multi=%s format=%s url=%s realUrl=%s", result.needParse(), result.shouldUseParse(), result.getUrl().isMulti(), result.getFormat(), result.getUrl().v(), result.getRealUrl());
        if (applyPicturePlayback(result)) return;
        // C111: same gate as setDetail(Result) — setPlayer() writes mQualityAdapter before any other guard.
        if (service() == null || mQualityAdapter == null) {
            mPendingPlayer = result;
            SpiderDebug.log("video-flow", "player pending service key=%s id=%s", getKey(), getId());
            return;
        }
        if (result.hasMsg() || result.getRealUrl().isEmpty()) {
            onError(result.hasMsg() ? result.getMsg() : getString(R.string.error_play_url));
            return;
        }
        if (!canApplyPlayerResult()) {
            // 详情尚未绑定就丢弃这个结果，本次不会再走 startPlayer，也就不会有新的 READY 回调来收圈。
            // 守卫若留在这里，onStateChanged 与 hidePlaybackProgressIfStale 都会被它挡下，圈从此没有
            // 任何清除路径——与下面「同一结果已在播」分支同源，一并释放。
            mPlaybackRequestActive = false;
            mPlaybackPlayerStarted = false;
            SpiderDebug.log("video-flow", "drop player result before detail ready key=%s id=%s", getKey(), getId());
            return;
        }
        if (result == mAppliedPlayerResult && !player().isEmpty()) {
            // 同一个结果已经在播，本次不会再走 startPlayer，也就不会有新的 READY 回调来收圈。
            // 守卫若留在这里，onStateChanged 与 hidePlaybackProgressIfStale 都会被它挡下，
            // 圈再没有任何清除路径——正是那个兜底方法要防的「画面在动、圈不走」。
            // 此时播放器已在播同一结果，加载态本身是陈旧的，直接释放。
            mPlaybackRequestActive = false;
            mPlaybackPlayerStarted = false;
            return;
        }
        mAppliedPlayerResult = result;
        VodPlaybackController.applyPlaybackDetails(result, this::updatePlaybackDetails);
        if (!result.getResolvedEpisodes().isEmpty()) {
            Episode selected = VodPlaybackController.applyTorrentFiles(getFlag(), result, mHistory.isRevSort());
            if (selected == null) return;
            setEpisodeAdapter(getFlag().getEpisodes());
            mPlaybackEpisodeKey = audioQueueEpisodeKey(selected);
            mHistory.setEpisodeUrl(selected.getUrl());
            mHistory.setVodRemarks(getHistoryEpisodeName(selected));
            PlaybackEventCollector.get().updateHistory(mHistory);
            mBinding.widget.title.setText(getPlaybackControlTitle(selected));
        }
        mQualityAdapter.addAll(result);
        mQualityAdapter.setPosition(mQualityAdapter.getPosition());
        setUseParse(result.shouldUseParse());
        setQualityVisible(result.getUrl().isMulti());
        mVodArtworkState.set(mPlaybackEpisodeKey, shouldKeepPushArtwork() ? "" : result.getArtwork());
        applyPlaybackArtwork(getPlaybackEpisode());
        if (result.hasDesc()) {
            mBinding.content.setTag(result.getDesc());
            mLegacyOverview = result.getDesc();
            setPlaybackLyrics(result.getDesc());
        }
        applyAudioQueueMetadata(getPlaybackEpisode());
        if (result.hasPosition()) mHistory.setPosition(result.getPosition());
        mBinding.control.parse.setVisibility(isUseParse() && PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE) ? View.VISIBLE : View.GONE);
        if (redirectToContentHandler(result)) {
            mPlaybackRequestActive = false;
            mPlaybackPlayerStarted = false;
            return;
        }
        PlayerManager danmakuManager = player();
        String beforeTrace = danmakuManager.getPlaybackTraceId();
        if (prepared) {
            danmakuManager.setMetadata(buildMetadata());
            danmakuManager.applyPreparedVodDanmaku(result);
            searchAutoDanmaku(result, danmakuManager, com.fongmi.android.tv.player.PlaybackTrace.NONE);
            return;
        }
        if (mHistory.getPosition() > 0 || mHistory.getOpening() > 0 || isUseParse()) NextEpisodePreload.discardReady();
        List<Danmaku> siteDanmakus = result.getDanmaku();
        mInitialPlaybackPosition = resolveInitialPlaybackPosition();
        SpiderDebug.log("video-flow", "startPlayer dispatch initialPosition=%d music=%s ijk=%s", mInitialPlaybackPosition, isMusicLike(), service() != null && player().isIjk());
        long start = System.currentTimeMillis();
        if (SubtitleRestoreCoordinator.restore(mHistory, player(), result)) syncHistory();
        mPlaybackPlayerStarted = true;
        startPlayer(getPlaybackKey(), result, isUseParse(), getSite().getTimeout(), buildMetadata(), mInitialPlaybackPosition);
        SpiderDebug.log("video-flow", "startPlayer return cost=%dms sincePlayerStart=%dms", System.currentTimeMillis() - start, System.currentTimeMillis() - playerStartTime);
        subtitlePlaybackSession.onPlaybackStarted(this, result);
        searchAutoDanmaku(result, danmakuManager, beforeTrace);
    }

    /** XBPQ 漫画内容：一串整页图片，按漫画阅读器（上下拼接长图）打开。 */
    private boolean applyXbpqComic(Result result) {
        List<String> images = com.fongmi.android.tv.utils.XbpqContentUtil.comicImages(result);
        if (images.isEmpty()) return false;
        // 注意：这里只「图集地址到手」，图还可能是 @js= 加密的整串（解密失败就是白图），
        // 所以不记可用度 —— 漫画的「能看」证据统一由漫画阅读器渲染成功那一处给。
        // 同手机端：图片数组是阅读内容，交给阅读器的漫画模式（按屏宽铺满、上下拼接连续滚动、
        // 滚到底接下一话）。看图页一张一屏、小窗又把 @js= 解密脚本当 URL 请求，两头都不成立。
        List<Episode> chapters = getFlag() == null ? new ArrayList<>() : new ArrayList<>(getFlag().getEpisodes());
        int position = Math.max(getSelectedEpisodePosition(chapters), 0);
        if (NovelRouter.handleResult(this, getHistoryKey(), getKey(), getFlag() == null ? "" : getFlag().getFlag(),
                mHistory == null ? "" : mHistory.getVodName(), mHistory == null ? "" : mHistory.getVodPic(),
                chapters, position, result)) {
            String name = chapters != null && position >= 0 && position < chapters.size() ? chapters.get(position).getDisplayName() : "";
            enterComicPreview(images, result, name, chapters, position);
            SpiderDebug.log("picture", "xbpq comic 交漫画阅读器 count=%d chapter=%d", images.size(), position + 1);
            return true;
        }
        // 阅读器不肯接（例如它刚从这一页关掉、正在压制重复拉起）：同样退回图集预览。
        enterComicPreview(images, result, "", chapters, position);
        SpiderDebug.log("picture", "xbpq comic fallback images=%d chapter=%d", images.size(), position + 1);
        return true;
    }

    /**
     * 漫画内容交出去（阅读器接了，或阅读器不肯接）之后，画面区统一换成「作品封面」。
     *
     * <p>两条路的共同前提都是「播放器已被清空」：此时画面区没有任何内容，加载圈也不会自己收。
     * 这里一次性把播放器与加载态全收掉，铺上作品封面并留住这次的解析结果——确认键重新进阅读器，
     * 与详情页小窗的封面模式同一语义，手机端同形。
     */
    private void enterComicPreview(List<String> images, Result result, String name, List<Episode> chapters, int position) {
        if (mBinding == null) return;
        mComicResult = result;
        mComicChapters = chapters == null ? null : new ArrayList<>(chapters);
        mComicPosition = chapters == null || position < 0 || position >= chapters.size() ? -1 : position;
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mPlaybackRequestActive = false;
        mPlaybackPlayerStarted = false;
        hideProgress();
        stopPlayback();
        enterComicCoverMode();
        hideProgress();
        SpiderDebug.log("picture", "comic cover name=%s images=%d chapter=%d", name, images == null ? 0 : images.size(), mComicPosition + 1);
    }

    /** 漫画小窗封面形态：显示作品封面（不带页码），确认键回阅读器，与详情页小窗封面同一语义。 */
    private void enterComicCoverMode() {
        // 封面不是图集里的一页：清掉图集字段，免确认键误进全屏看图
        mPictureUrl = "";
        mPictureEpisodes = null;
        if (mPictureView == null) {
            mPictureView = new com.fongmi.android.tv.ui.custom.PictureView(this);
            mPictureView.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            mBinding.video.addView(mPictureView);
        }
        mPictureView.setVisibility(View.VISIBLE);
        mBinding.exo.setVisibility(View.INVISIBLE);
        mBinding.widget.getRoot().setVisibility(View.INVISIBLE);
        mBinding.control.getRoot().setVisibility(View.GONE);
        mBinding.progress.getRoot().setVisibility(View.GONE);
        mBinding.osd.getRoot().setVisibility(View.GONE);
        mPictureView.bindCover(mHistory == null ? "" : mHistory.getVodPic(), null, mHistory == null ? "" : mHistory.getVodName());
        mBinding.video.requestFocus();
        // 电视端的 PiP 只有一个出口 setAutoEnterEnabled：小窗没有视频画面，要显式压掉系统切后台自动进画中画。
        if (mPiP != null) mPiP.setAutoEnterEnabled(this, false);
    }

    /** 封面形态（漫画交出播放器之后的小窗），与图集形态互斥判断用。 */
    private boolean isComicCoverMode() {
        return mComicResult != null && mPictureView != null && mPictureView.getVisibility() == View.VISIBLE;
    }

    /** 确认键回阅读器：不解析、不重取详情，用当初那份结果重新拉起。 */
    private boolean reopenComicReader() {
        Result result = mComicResult;
        if (result == null) return false;
        List<Episode> chapters = mComicChapters != null ? mComicChapters : (getFlag() == null ? null : getFlag().getEpisodes());
        Episode current = chapters == null || mComicPosition < 0 || mComicPosition >= chapters.size() ? null : chapters.get(mComicPosition);
        boolean opened = NovelRouter.openReaderAgain(this, result, getKey(),
                getFlag() == null ? "" : getFlag().getFlag(), getId(),
                mHistory == null ? "" : mHistory.getVodName(), mHistory == null ? "" : mHistory.getVodPic(),
                current, chapters);
        SpiderDebug.log("picture", "comic cover click opened=%s", opened);
        return opened;
    }

    /** 小说正文接管（XBPQ 等站点 content 是一章正文）：预览窗排版显示，不建播放器。 */
    private boolean applyXbpqNovel(Result result) {
        String text = com.fongmi.android.tv.utils.XbpqContentUtil.novelText(result);
        if (TextUtils.isEmpty(text)) return false;
        List<Episode> episodes = getFlag() == null ? null : new ArrayList<>(getFlag().getEpisodes());
        if (episodes == null || episodes.isEmpty()) episodes = new ArrayList<>();
        int index = Math.max(getSelectedEpisodePosition(episodes), 0);
        mNovelResult = result;
        mNovelEpisodes = episodes;
        mNovelText = text;
        mNovelIndex = index;
        mNovelTotal = Math.max(episodes.size(), 1);
        String name = index < episodes.size() ? episodes.get(index).getDisplayName() : "";
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mPlaybackRequestActive = false;
        mPlaybackPlayerStarted = false;
        hideProgress();
        stopPlayback();
        enterNovelPreviewMode(name);
        // 正文真的到手了：阅读类源（站名含「小说」「阅读」）不进播放器、永远等不到首帧，
        // 这里补一条「能读」的可用证据，否则一次播放失败就能把站点列表锁成红点。
        SiteHealthStore.recordSiteRead(getKey());
        SpiderDebug.log("picture", "novel preview index=%d/%d chars=%d", mNovelIndex + 1, mNovelTotal, text.length());
        return true;
    }

    /**
     * 图文帖接管：站点只为「本帖为图文」的帖子返回说明、拿不到视频地址，于是不进播放器、
     * 不报错，直接沿用小说的预览态（预览窗显示说明，确认键才进全屏阅读）。
     *
     * @return true 表示本结果已由图文预览接管，调用方不要再起播
     */
    private boolean applyPictureText(Result result) {
        if (result == null || !TextUtils.isEmpty(result.getUrl().v())) return false;
        String notice = NovelRouter.pictureTextNotice(mVod, result.getMsg());
        if (notice.isEmpty()) return false;
        showPictureTextPreview(notice);
        return true;
    }

    private void showPictureTextPreview(String notice) {
        List<Episode> episodes = getFlag() == null ? null : getFlag().getEpisodes();
        int index = Math.max(episodes == null ? 0 : getSelectedEpisodePosition(episodes), 0);
        String name = episodes != null && index < episodes.size() ? episodes.get(index).getDisplayName() : "";
        mNovelResult = null;   // 没有真实正文：确认键只提示，不开阅读器
        mNovelText = notice;
        mNovelEpisodes = episodes;
        mNovelIndex = index;
        mNovelTotal = episodes == null ? 1 : Math.max(episodes.size(), 1);
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        stopPlayback();
        enterNovelPreviewMode(name);
        SpiderDebug.log("picture", "picture-text preview index=%d/%d", mNovelIndex + 1, mNovelTotal);
    }

    private void enterNovelPreviewMode(String name) {
        if (mNovelView == null) {
            mNovelView = new com.fongmi.android.tv.ui.custom.NovelPreviewView(this);
            mNovelView.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            mNovelView.setOnClickListener(v -> openNovelFullscreen());
            mBinding.video.addView(mNovelView);
        }
        mNovelView.setVisibility(View.VISIBLE);
        mBinding.exo.setVisibility(View.INVISIBLE);
        mBinding.widget.getRoot().setVisibility(View.INVISIBLE);
        mBinding.control.getRoot().setVisibility(View.GONE);
        mBinding.progress.getRoot().setVisibility(View.GONE);
        mBinding.osd.getRoot().setVisibility(View.GONE);
        mNovelView.bind(mNovelText, name, mNovelIndex, mNovelTotal);
        mBinding.video.requestFocus();
    }

    private void exitNovelPreviewMode() {
        if (mNovelView == null || mNovelView.getVisibility() != View.VISIBLE) return;
        mNovelView.setVisibility(View.GONE);
        mNovelText = "";
        mNovelResult = null;
        mBinding.exo.setVisibility(View.VISIBLE);
        mBinding.widget.getRoot().setVisibility(View.VISIBLE);
    }

    private boolean isNovelPreviewMode() {
        return mNovelView != null && mNovelView.getVisibility() == View.VISIBLE;
    }

    private void openNovelFullscreen() {
        if (TextUtils.isEmpty(mNovelText)) return;
        if (mNovelResult == null) {
            // 图文帖只有站点说明、没有正文：说一句实话，不开阅读器（否则返回即无限重开）
            Notify.show("本帖为图文，站点未提供图文正文");
            return;
        }
        com.fongmi.android.tv.ui.novel.NovelRouter.openInlineReader(this, mNovelResult, getKey(),
                getFlag() == null ? "" : getFlag().getFlag(), mHistory == null ? getId() : mHistory.getVodId(),
                mHistory == null ? "" : mHistory.getVodName(), mHistory == null ? "" : mHistory.getVodPic(),
                mNovelEpisodes, mNovelIndex);
    }

    /**
     * 图集线路接管（见 {@link PictureUtil}）：预览窗只显示一张图，不再把「一集一张图」当成 15 秒的剧集播放。
     *
     * @return true 表示本结果已由图片链路接管，调用方不要再起播
     */
    private boolean applyPicturePlayback(Result result) {
        if (!PictureUtil.isPicture(result)) {
            exitPictureMode();
            exitNovelPreviewMode();
            return false;
        }
        Flag flag = getFlag();
        List<Episode> episodes = flag == null ? null : flag.getEpisodes();
        int index = episodes == null ? -1 : getSelectedEpisodePosition(episodes);
        String url = PictureUtil.stripHeaders(result.getUrl().v());
        String name = index >= 0 && episodes != null && index < episodes.size() ? episodes.get(index).getDisplayName() : "";
        mPictureUrl = url;
        mPictureHeaders = new HashMap<>(result.getHeader());
        mPictureIndex = Math.max(index, 0);
        mPictureTotal = episodes == null ? 1 : episodes.size();
        mPlaybackRequestActive = false;
        mPlaybackPlayerStarted = false;
        hideProgress();
        stopPlayback();
        enterPictureMode(url, mPictureHeaders, name, mPictureIndex, mPictureTotal);
        SpiderDebug.log("video-flow", "picture mode index=%d/%d url=%s", mPictureIndex + 1, mPictureTotal, url);
        return true;
    }

    private void enterPictureMode(String url, Map<String, String> headers, String name, int index, int total) {
        if (mPictureView == null) {
            mPictureView = new com.fongmi.android.tv.ui.custom.PictureView(this);
            mPictureView.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            mBinding.video.addView(mPictureView);
        }
        mPictureView.setVisibility(View.VISIBLE);
        mBinding.exo.setVisibility(View.INVISIBLE);
        mBinding.widget.getRoot().setVisibility(View.INVISIBLE);
        mBinding.control.getRoot().setVisibility(View.GONE);
        mBinding.progress.getRoot().setVisibility(View.GONE);
        mBinding.osd.getRoot().setVisibility(View.GONE);
        mPictureView.bind(url, headers, name, index, total);
        mBinding.video.requestFocus();
    }

    /** 回到视频链路（换到视频集/换线路）时撤掉图片层。 */
    private void exitPictureMode() {
        if (mPictureView == null || mPictureView.getVisibility() != View.VISIBLE) return;
        mPictureView.setVisibility(View.GONE);
        mBinding.exo.setVisibility(View.VISIBLE);
        mBinding.widget.getRoot().setVisibility(View.VISIBLE);
        mPictureUrl = "";
        mComicResult = null;
        mComicChapters = null;
        mComicPosition = -1;
        // 回到视频链路：把切后台自动进画中画按页面策略恢复（小窗形态压掉过）。
        if (mPiP != null) mPiP.setAutoEnterEnabled(this, true);
    }

    private boolean isPictureMode() {
        return mPictureView != null && mPictureView.getVisibility() == View.VISIBLE && !TextUtils.isEmpty(mPictureUrl);
    }

    /** 从全屏看图页返回时，把小窗切到刚才看到的那一张（否则回来还是第一张）。 */
    private void syncPicturePositionFromViewer() {
        if (!isPictureMode() || mPictureEpisodes == null || mPictureEpisodes.isEmpty()) return;
        int index = PictureViewerActivity.rememberedIndex(getKey(),
                getFlag() == null ? "" : getFlag().getFlag(), mHistory == null ? "" : mHistory.getVodName());
        if (index < 0 || index >= mPictureEpisodes.size() || index == mPictureIndex) return;
        Episode episode = mPictureEpisodes.get(index);
        mPictureIndex = index;
        mPictureUrl = PictureUtil.stripHeaders(episode.getUrl());
        Map<String, String> headers = new HashMap<>(PictureUtil.inlineHeaders(episode.getUrl()));
        if (mPictureHeaders != null) headers.putAll(mPictureHeaders);
        mPictureHeaders = headers;
        enterPictureMode(mPictureUrl, mPictureHeaders, episode.getDisplayName(), mPictureIndex, mPictureTotal);
        syncEpisodeSelectionToViewer(episode);
        SpiderDebug.log("picture", "resume index=%d/%d url=%s", mPictureIndex + 1, mPictureTotal, mPictureUrl);
    }

    /**
     * 全屏看图返回后，选集列表的「当前集」与焦点也要跟到刚看到的那一集。
     *
     * <p>此前只换了小窗里的图，选集 selected 还停在进入全屏前那一集：高亮、焦点、以及再点
     * 集标题时「焦点是否已在它上面」的判断全部错位。
     */
    private void syncEpisodeSelectionToViewer(Episode episode) {
        if (episode == null) return;
        Flag flag = getFlag();
        if (flag != null) flag.toggle(true, episode);
        EpisodeAdapter adapter = mEpisodeAdapter;
        if (adapter == null) return;
        int position = adapter.getSelectedPosition();
        adapter.notifyDataSetChanged();
        if (position < 0) return;
        scrollToEpisode(position, true);
    }

    private void openPictureFullscreen() {
        if (!isPictureMode()) return;
        Flag flag = getFlag();
        List<Episode> episodes = mPictureEpisodes == null || mPictureEpisodes.isEmpty()
                ? (flag == null ? null : flag.getEpisodes()) : mPictureEpisodes;
        PictureViewerActivity.start(this, getKey(), flag == null ? "" : flag.getFlag(), mHistory == null ? "" : mHistory.getVodName(), episodes, mPictureIndex, mPictureUrl, mPictureHeaders);
    }

    private boolean redirectToContentHandler(Result result) {
        boolean handled = com.fongmi.android.tv.content.ContentDispatcher.dispatchResult(this, getHistoryKey(), getKey(), getFlag().getFlag(), mHistory.getVodName(), mHistory.getVodPic(), getFlag().getEpisodes(), getSelectedEpisodePosition(getFlag().getEpisodes()), result, getSite().getTimeout());
        if (handled) {
            stopPlayback();
            // 阅读结果接管前台，但保留本页：一次返回回到来源播放页。
        }
        return handled;
    }

    private int danmakuTmdbId() {
        TmdbItem item = getMatchedTmdbItem();
        return item == null ? 0 : item.getTmdbId();
    }

    private int danmakuTmdbSeasonNumber() {
        TmdbItem item = getMatchedTmdbItem();
        if (item == null || !item.isTv()) return 0;
        Episode episode = getEpisode();
        TmdbEpisode tmdbEpisode = episode == null ? null : episode.getTmdbEpisode();
        return tmdbEpisode == null ? 0 : tmdbEpisode.getSeasonNumber();
    }

    private boolean canApplyPlayerResult() {
        if (mFlagAdapter != null && mFlagAdapter.getItemCount() > 0 && mEpisodeAdapter != null && mEpisodeAdapter.getItemCount() > 0) return true;
        return mFastPlaybackFlag != null && mFastPlaybackEpisode != null && mHistory != null;
    }

    /**
     * 发起一次取流请求。
     *
     * <p>同目标（key + 线路 + 集地址）已在解析中且还在时间窗内时直接复用，不再取消重发：规则脚本慢，
     * 一次解析要十几二十秒，任何一次「再来一遍」都会把在途请求作废，结果永远落不到播放器。
     * 返回 false 表示这次没有发起新请求，调用方必须就地收手。
     */
    private boolean beginPlayerContentRequest(String key, String flag, String episode) {
        if (mPlaybackRequestActive && !mPlaybackPlayerStarted
                && System.currentTimeMillis() - mPlayerContentStartedAt <= SAME_TARGET_REUSE_WINDOW_MS
                && TextUtils.equals(key, playerContentKey)
                && TextUtils.equals(flag, playerContentFlag)
                && TextUtils.equals(episode, playerContentEpisode)) {
            SpiderDebug.log("video-flow", "同一目标取流在途，复用不重发 key=%s flag=%s episode=%s caller=%s",
                    key, flag, briefForLog(episode), callerOf("beginPlayerContentRequest"));
            return false;
        }
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        mPlaybackRequestActive = true;
        mPlaybackPlayerStarted = false;
        mPendingPlayer = null;
        invalidatePlayerContent();
        playerContentKey = key;
        playerContentFlag = flag;
        playerContentEpisode = episode;
        mPlayerContentStartedAt = System.currentTimeMillis();
        return true;
    }

    /** 只给日志用：这是「谁触发了这个入口」，用来区分遥控/手指点的和内部回调自动跑的。 */
    private static String callerOf(String self) {
        for (StackTraceElement element : new Throwable().getStackTrace()) {
            String method = element.getMethodName();
            if (method.equals("callerOf") || method.equals(self)) continue;
            String cls = element.getClassName();
            int dot = cls.lastIndexOf('.');
            return (dot < 0 ? cls : cls.substring(dot + 1)) + "#" + method + ":" + element.getLineNumber();
        }
        return "unknown";
    }

    private static String briefForLog(String text) {
        if (text == null) return "";
        return text.length() <= 96 ? text : text.substring(0, 96) + "…";
    }

    private boolean isShortDramaSource() {
        Site site = getSite();
        return Setting.isShortDramaSiteEnabled(site == null ? getKey() : site.getKey(),
                site == null ? "" : site.getName());
    }

    private boolean isShortDramaQueueEligible(Result result) {
        if (!PlaybackExperimentSetting.isAllowed(PlaybackExperimentPolicy.Action.EXO_SHORT_DRAMA_QUEUE)) return false;
        if (!isShortDramaSource() || service() == null || player() == null || !player().isExo()
                || !player().supportsPlaylistQueue() || !PreloadSetting.isPreload(PlayerSetting.EXO)) return false;
        if (MultiThreadProxySetting.get().enabled() || player().isRepeatOne() || mHistory == null
                || mHistory.getOpening() > 0 || mHistory.getEnding() > 0
                || tmdbHistoryResumePending
                || isAudioOnly() || shouldUseImmersiveAudio()) return false;
        Flag flag = getFlag();
        if (flag == null || flag.getEpisodes().size() < 2 || result == null || result.hasMsg()
                || result.getRealUrl().isEmpty() || result.getDrm() != null
                || result.needParse() || result.shouldUseParse()) return false;
        String url = result.getRealUrl();
        if (com.fongmi.android.tv.player.exo.MediaSourceFactory.isConcatenatingUrl(url)) return false;
        PlaybackResourceClassifier.Classification classification = PlaybackResourceClassifier.classifyRequest(
                url, null, result.getFormat());
        if (classification.streamKind() == PlaybackAutoContext.StreamKind.LIVE
                || classification.streamKind() == PlaybackAutoContext.StreamKind.LOW_LATENCY_LIVE) return false;
        return classification.protocol() == PlaybackAutoContext.Protocol.HLS
                || classification.protocol() == PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP;
    }

    private ShortDramaQueueCoordinator.Episode shortDramaEpisode(Episode episode, int index) {
        return new ShortDramaQueueCoordinator.Episode("", episode == null ? "" : episode.getName(), index);
    }

    private ShortDramaQueueCoordinator.MediaKind shortDramaMediaKind(String url, String format) {
        PlaybackResourceClassifier.Classification classification = PlaybackResourceClassifier.classifyRequest(url, null, format);
        return classification.protocol() == PlaybackAutoContext.Protocol.HLS
                ? ShortDramaQueueCoordinator.MediaKind.HLS
                : ShortDramaQueueCoordinator.MediaKind.PROGRESSIVE_HTTP;
    }

    private boolean hasShortDramaStoredPosition(Episode episode) {
        if (episode == null || skipEpisodePositionCache()) return false;
        EpisodePositionCache.EpisodePosition cached = EpisodePositionCache.get().get(
                getKey(), getId(), getFlag().getFlag(), episodePositionCacheName(episode, currentSourceSeasonNumber()));
        return cached != null && cached.position > 0;
    }

    private MediaMetadata buildShortDramaMetadata(Episode episode) {
        String title = mHistory == null ? getName() : mHistory.getVodName();
        String name = episode == null ? "" : episode.getName();
        return PlayerManager.buildMetadata(title, name.isEmpty() || title.equals(name) ? "" : name,
                mHistory == null ? "" : mHistory.getVodPic());
    }

    private void beginShortDramaQueue() {
        Flag flag = getFlag();
        List<Episode> items = flag == null ? List.of() : flag.getEpisodes();
        Episode current = getEpisode();
        if (flag == null || current == null || items.size() < 2 || !isShortDramaQueueEligible(mAppliedPlayerResult)) return;
        int currentIndex = getSelectedEpisodePosition(items);
        List<ShortDramaQueueCoordinator.Episode> descriptors = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) descriptors.add(shortDramaEpisode(items.get(i), i));
        ShortDramaQueueCoordinator.Session session = new ShortDramaQueueCoordinator.Session(
                getId(), getKey(), flag.getFlag(), getEpisodePlayFlag(flag, current), descriptors,
                currentIndex, mHistory.isRevPlay());
        ShortDramaQueueCoordinator.Snapshot snapshot = mShortDramaQueue.begin(session);
        mShortDramaQueueFallbackUsed = false;
        mShortDramaQueueSessionActive = true;
        mShortDramaQueuedSpec = null;
        mShortDramaQueuedResult = null;
        mShortDramaQueuedEpisode = null;
        mShortDramaTransitionPositionMs = C.TIME_UNSET;
        mShortDramaTransitionDurationMs = C.TIME_UNSET;
        resolveShortDramaNext(snapshot);
    }

    private void resolveShortDramaNext(ShortDramaQueueCoordinator.Snapshot snapshot) {
        if (snapshot == null || snapshot.session() == null || snapshot.queued() != null || mViewModel == null) return;
        ShortDramaQueueCoordinator.ResolveRequest request = snapshot.nextRequest();
        if (request == null) return;
        int index = request.episode().index();
        List<Episode> items = getFlag() == null ? List.of() : getFlag().getEpisodes();
        if (index < 0 || index >= items.size()) return;
        Episode target = items.get(index);
        if (hasShortDramaStoredPosition(target)) return;
        String key = snapshot.session().siteKey();
        String playFlag = snapshot.session().playFlag();
        long generation = request.generation();
        mViewModel.playerContentIsolated(key, playFlag, target.getUrl(), player().getPlayerType(),
                result -> enqueueShortDramaResult(generation, request.episode(), target, result),
                error -> {
                    if (SpiderDebug.isEnabled()) SpiderDebug.log("short-drama-queue", "resolve failed generation=%d type=%s", generation, error == null ? "unknown" : error.getClass().getSimpleName());
                });
    }

    private void enqueueShortDramaResult(long generation,
                                         ShortDramaQueueCoordinator.Episode descriptor,
                                         Episode target,
                                         Result result) {
        if (isFinishing() || isDestroyed() || target == null || !isShortDramaQueueEligible(mAppliedPlayerResult)) return;
        if (result == null || result.hasMsg() || result.getRealUrl().isEmpty() || result.getDrm() != null
                || result.needParse() || result.shouldUseParse()) return;
        String url = result.getRealUrl();
        boolean concatenated = com.fongmi.android.tv.player.exo.MediaSourceFactory.isConcatenatingUrl(url);
        PlaybackResourceClassifier.Classification classification = PlaybackResourceClassifier.classifyRequest(
                url, null, result.getFormat());
        boolean live = classification.streamKind() == PlaybackAutoContext.StreamKind.LIVE
                || classification.streamKind() == PlaybackAutoContext.StreamKind.LOW_LATENCY_LIVE;
        boolean hls = classification.protocol() == PlaybackAutoContext.Protocol.HLS;
        boolean progressive = classification.protocol() == PlaybackAutoContext.Protocol.PROGRESSIVE_HTTP;
        ShortDramaQueueCoordinator.ResolvedItem resolved = new ShortDramaQueueCoordinator.ResolvedItem(
                url, new HashMap<>(result.getHeader()), result.getFormat(),
                hls ? ShortDramaQueueCoordinator.MediaKind.HLS : progressive ? ShortDramaQueueCoordinator.MediaKind.PROGRESSIVE_HTTP : null,
                false, result.needParse() || result.shouldUseParse(), live, false, concatenated, false);
        ShortDramaQueueCoordinator.QueueItem item = mShortDramaQueue.acceptResolved(generation, descriptor, resolved);
        if (item == null || !resolved.isEligible()) return;
        PlaySpec spec = PlaySpec.from(result, activePlaybackKey(), buildShortDramaMetadata(target)).checkUa();
        spec.setHeaders(new HashMap<>(result.getHeader()));
        if (!player().appendPlaylistItem(spec, item.mediaId())) {
            invalidateShortDramaQueue("append-failed");
            return;
        }
        mShortDramaQueuedSpec = spec;
        mShortDramaQueuedResult = result;
        mShortDramaQueuedEpisode = target;
        player().setPlaylistPreloadDurationMs(5_000L);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("short-drama-queue", "append generation=%d index=%d kind=%s url=%s", generation, descriptor.index(), resolved.kind(), url);
    }

    private void saveShortDramaEpisodeProgress(Episode episode) {
        saveShortDramaEpisodeProgress(episode,
                mHistory == null ? C.TIME_UNSET : mHistory.getPosition(),
                mHistory == null ? C.TIME_UNSET : mHistory.getDuration());
    }

    private void saveShortDramaEpisodeProgress(Episode episode, long position, long duration) {
        if (episode == null || mHistory == null || service() == null || !isOwner() || tmdbHistoryResumePending) return;
        String cacheName = episodePositionCacheName(episode, currentSourceSeasonNumber());
        if (!TextUtils.isEmpty(cacheName) && !skipEpisodePositionCache()) {
            long savedPosition = position > 0 ? position : mHistory.getPosition();
            long savedDuration = duration > 0 ? duration : mHistory.getDuration();
            EpisodePositionCache.get().put(getKey(), historyVodId(), getFlag().getFlag(), cacheName,
                    savedPosition, savedDuration);
        }
    }

    private void updateHistoryAfterShortDramaTransition(Episode item) {
        if (mHistory == null || item == null || getFlag() == null) return;
        Episode historyEpisode = withSourceSeasonEpisodeIdentity(item);
        EpisodePositionCache.EpisodePosition cached = skipEpisodePositionCache() ? null : EpisodePositionCache.get().get(
                getKey(), getId(), getFlag().getFlag(), episodePositionCacheName(item, currentSourceSeasonNumber()));
        if (cached != null) {
            mHistory.setPosition(cached.position);
            mHistory.setDuration(cached.duration);
        } else {
            mHistory.setPosition(C.TIME_UNSET);
            mHistory.setDuration(C.TIME_UNSET);
        }
        setHistoryFlag(getFlag());
        mHistory.setVodRemarks(getHistoryEpisodeName(item));
        mHistory.setEpisodeUrl(item.getUrl());
        if (historyEpisode.getTmdbEpisode() != null) mHistory.setTmdbEpisodePosition(historyEpisode.playbackIdentity());
        PlaybackEventCollector.get().updateHistory(mHistory);
    }

    private void commitShortDramaTransition(ShortDramaQueueCoordinator.Transition transition,
                                            Episode current,
                                            Result result,
                                            PlaySpec spec) {
        Episode previous = transition.previous() == null ? null : getEpisodeByIndex(transition.previous().index());
        if (previous != null) saveShortDramaEpisodeProgress(previous,
                mShortDramaTransitionPositionMs, mShortDramaTransitionDurationMs);
        mShortDramaTransitionPositionMs = C.TIME_UNSET;
        mShortDramaTransitionDurationMs = C.TIME_UNSET;
        Flag flag = getFlag();
        if (flag == null || current == null || result == null || spec == null) {
            fallbackShortDramaQueued();
            return;
        }
        mFlagAdapter.toggle(current);
        setEpisodeAdapter(flag.getEpisodes());
        applyAudioQueueMetadata(current);
        mBinding.widget.title.setText(getPlaybackControlTitle(current));
        mBinding.widget.title.setSelected(true);
        mInlineLyrics = getEpisodeInlineLyrics(current);
        applyPlaybackArtwork(current);
        clearLyrics();
        clearKaraokeState();
        if (result.hasDesc()) {
            setText(mBinding.content, 0, result.getDesc());
            setPlaybackLyrics(result.getDesc());
        }
        mAppliedPlayerResult = result;
        mQualityAdapter.addAll(result);
        mQualityAdapter.setPosition(mQualityAdapter.getPosition());
        setUseParse(false);
        setQualityVisible(result.getUrl().isMulti());
        updateHistoryAfterShortDramaTransition(current);
        player().setMetadata(buildShortDramaMetadata(current));
        List<Danmaku> siteDanmakus = result.getDanmaku();
        player().setDanmaku(siteDanmakus.isEmpty() ? Danmaku.empty() : siteDanmakus.get(0));
        subtitlePlaybackSession.onPlaybackStarted(this, result);
        invalidateAutoDanmaku();
        searchShortDramaDanmaku(current, siteDanmakus);
        loadTmdbRelatedVideosForCurrentEpisode();
        mShortDramaQueuedSpec = null;
        mShortDramaQueuedResult = null;
        mShortDramaQueuedEpisode = null;
        mShortDramaEndedFallbackScheduled = false;
        App.removeCallbacks(mShortDramaEndedFallback);
        ShortDramaQueueCoordinator.Snapshot snapshot = mShortDramaQueue.snapshot();
        resolveShortDramaNext(snapshot);
    }

    private void searchShortDramaDanmaku(Episode episode, List<Danmaku> siteDanmakus) {
        searchAutoDanmaku(mAppliedPlayerResult, player(), com.fongmi.android.tv.player.PlaybackTrace.NONE);
    }

    private Episode getEpisodeByIndex(int index) {
        Flag flag = getFlag();
        if (flag == null || index < 0 || index >= flag.getEpisodes().size()) return null;
        return flag.getEpisodes().get(index);
    }

    private void onShortDramaMediaItemTransition(androidx.media3.common.MediaItem mediaItem, int reason) {
        if (mediaItem == null || reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return;
        ShortDramaQueueCoordinator.Snapshot snapshot = mShortDramaQueue.snapshot();
        ShortDramaQueueCoordinator.Transition transition = mShortDramaQueue.onMediaItemTransition(
                snapshot.generation(), mediaItem.mediaId, ShortDramaQueueCoordinator.TransitionReason.AUTO);
        if (transition == null) return;
        PlaySpec spec = mShortDramaQueuedSpec;
        Result result = mShortDramaQueuedResult;
        Episode current = mShortDramaQueuedEpisode;
        // Commit changes the manager's current PlaySpec, so close the previous
        // episode's playback event before switching to the queued item.
        if (service() != null) PlaybackEventCollector.get().onStop(player());
        cancelKeySeek();
        invalidateAutoDanmaku();
        if (spec == null || result == null || current == null || !player().commitPlaylistTransition(spec)) {
            fallbackShortDramaQueued();
            return;
        }
        commitShortDramaTransition(transition, current, result, spec);
    }

    private void invalidateShortDramaQueue(String reason) {
        App.removeCallbacks(mShortDramaEndedFallback);
        mShortDramaEndedFallbackScheduled = false;
        if (mViewModel != null) mViewModel.cancelPlayerContentIsolated();
        // 这里把在途取流主动作废了，复用判据必须跟着清，否则之后同目标会被误判成「还在解析」而卡住。
        mPlayerContentStartedAt = 0;
        if (player() != null && player().isExo()) player().removePlaylistItemsAfterCurrent();
        mShortDramaQueue.invalidate();
        mShortDramaQueueSessionActive = false;
        mShortDramaQueuedSpec = null;
        mShortDramaQueuedResult = null;
        mShortDramaQueuedEpisode = null;
        mShortDramaTransitionPositionMs = C.TIME_UNSET;
        mShortDramaTransitionDurationMs = C.TIME_UNSET;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("short-drama-queue", "invalidate reason=%s", reason);
    }

    private void fallbackShortDramaQueued() {
        if (mShortDramaQueueFallbackUsed || mShortDramaQueuedEpisode == null) return;
        // 播单已经自行切走（transition 消费了 queued）就不该再补一刀。
        if (!mShortDramaQueue.shouldSuppressLegacyAutoAdvance()) return;
        mShortDramaQueueFallbackUsed = true;
        Episode target = mShortDramaQueuedEpisode;
        saveShortDramaEpisodeProgress(getEpisode());
        invalidateShortDramaQueue("queue-fallback");
        if (!isFinishing() && !isDestroyed() && target != null) onItemClick(target);
    }

    private void scheduleShortDramaEndedFallback() {
        if (mShortDramaEndedFallbackScheduled) return;
        mShortDramaEndedFallbackScheduled = true;
        // 引擎没重建时 Exo 播单会自己过渡，补切只在播单丢了下一项时才需要，没有等待的理由。
        App.post(mShortDramaEndedFallback);
    }


    private void invalidatePlayerContent() {
        playerContentGeneration++;
        playerContentRequestId++;
        playerKernelSwitchRequestId++;
        mPlayerContentStartedAt = 0;
        playerContentKey = "";
        playerContentFlag = "";
        playerContentEpisode = "";
        mPlaybackFlagKey = "";
        playerKernelSwitchRefreshing = false;
    }

    private boolean isCurrentPlayerContentContext(String key, String flag, String episode) {
        Flag currentFlag = getFlag();
        Episode currentEpisode = getEpisode();
        return TextUtils.equals(key, getKey())
                && currentFlag != null
                && TextUtils.equals(flag, currentFlag.getFlag())
                && currentEpisode != null
                && TextUtils.equals(episode, currentEpisode.getUrl());
    }

    /**
     * 这一集是否已经在解析中（且还在复用窗内）。
     *
     * <p>判据只看「在途请求的目标」与「现在要起播的目标」是不是同一个：key + 线路 + 集地址三样全等。
     * 只要有一条不等，就是真的换了目标，照旧取消重发。
     */
    private boolean sameTargetRequestInFlight(Episode target, String why) {
        if (!mPlaybackRequestActive || mPlaybackPlayerStarted || target == null) return false;
        if (System.currentTimeMillis() - mPlayerContentStartedAt > SAME_TARGET_REUSE_WINDOW_MS) return false;
        Flag flag = getFlag();
        if (flag == null) return false;
        if (!TextUtils.equals(getKey(), playerContentKey)
                || !TextUtils.equals(flag.getFlag(), playerContentFlag)
                || !TextUtils.equals(target.getUrl(), playerContentEpisode)) return false;
        SpiderDebug.log("video-flow", "同一目标取流在途，跳过重来 why=%s caller=%s name=%s",
                why, callerOf("sameTargetRequestInFlight"), target.getName());
        return true;
    }

    private String playbackFlagKey(Flag flag) {
        if (flag == null) return "";
        int index = mVod == null ? -1 : com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagIndex(mVod.getFlags(), flag);
        if (index < 0 && mFlagAdapter != null) index = mFlagAdapter.indexOf(flag);
        if (index < 0) return "";
        return com.fongmi.android.tv.ui.helper.TmdbUIAdapter.flagKey(flag, index);
    }

    private boolean isPlaybackFlag(Flag flag) {
        String key = playbackFlagKey(flag);
        return !TextUtils.isEmpty(key) && TextUtils.equals(mPlaybackFlagKey, key);
    }

    private boolean isPlayingContent(Episode episode) {
        return episode != null && episode.isSelected() && isPlaybackFlag(getFlag());
    }

    private boolean isCurrentPlayerContentRequest(int requestId, int generation,
                                                   String key, String flag, String episode) {
        return !isFinishing() && !isDestroyed()
                && requestId == playerContentRequestId
                && generation == playerContentGeneration
                && isCurrentPlayerContentContext(key, flag, episode);
    }

    private int beginPlayerContentSwitch(int requestId, String key, String flag, String episode) {
        playerContentGeneration++;
        playerContentRequestId = requestId;
        playerContentKey = key;
        playerContentFlag = flag;
        playerContentEpisode = episode;
        return playerContentGeneration;
    }

    private boolean canApplyPlayerContentRequest(int requestId, int generation,
                                                  String key, String flag, String episode) {
        return isCurrentPlayerContentRequest(requestId, generation, key, flag, episode)
                && service() != null
                && player() != null
                && !player().isReleased()
                && !player().isEmpty()
                && isOwner();
    }

    private void recordDetailHealth(Result result, long cost) {
        if (detailHealthRecorded) return;
        detailHealthRecorded = true;
        boolean success = result != null && !result.getList().isEmpty();
        String error = result == null ? "" : result.hasMsg() ? result.getMsg() : success ? "" : "empty";
        SiteHealthStore.recordDetail(getKey(), success, cost, error);
    }

    private void beginPlayHealth() {
        playHealthKey = getKey();
        SiteHealthStore.recordPlayAttempt(playHealthKey);
        playHealthRecorded = false;
    }

    private void recordPlayHealth(boolean success, String error) {
        if (playHealthRecorded) return;
        playHealthRecorded = true;
        SiteHealthStore.recordPlay(TextUtils.isEmpty(playHealthKey) ? getKey() : playHealthKey, success, error);
    }

    @Override
    public void onItemClick(Flag item) {
        if (isFinishing() || isDestroyed()) return;
        if (mFlagAdapter.getItemCount() == 0 || item == null) return;
        int position = mFlagAdapter.indexOf(item);
        Flag resolved = mFlagAdapter.get(position < 0 ? 0 : position);
        // 海阔「懒加载线路」：详情里这条线路只有名字、剧集留空，切到它时才向站点取这一段。
        // 不取就直接绑空选集 —— 点 chip 什么都不会发生、列表也不换段（原生视图以前漏掉了这段取数）。
        // 放在最前面：取数是异步的，别先把剧集队列这些状态改一遍再等结果。
        if (com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.needsFetch(getKey(), resolved)) {
            fetchLazyFlag(resolved);
            return;
        }
        invalidateShortDramaQueue("line-switch");
        // 用户亲手点了音质档：以用户为准，清掉「这个站降到某档」的自动记忆；
        // 下一次真的解不开时，错误路径会重新记住当时能播的那一档。
        if (!mProgrammaticFlagSwitch && QualityLineFallback.rank(resolved.getFlag()) > 0) {
            QualityLineFallback.clearCap(getKey());
        }
        boolean initialBinding = mEpisodeAdapter.getItemCount() == 0;
        if (resolved.isSelected() && isPlaybackFlag(resolved) && !initialBinding) return;
        if (!getPlayId().isEmpty()) clearPlayId();
        Flag previous = getFlag();
        SpiderDebug.log("playback-action", "flag switch ui=leanback site=%s from=%s to=%s fullscreen=%s", getKey(), previous == null ? "" : previous.getFlag(), resolved.getFlag(), isFullscreen());
        selectFlag(resolved);
        boolean deferFlagSwitch = FlagSwitchPlaybackPolicy.shouldDeferPlayback(PlayerSetting.isDeferFlagSwitchPlayback(), mProgrammaticFlagSwitch);
        mDeferFlagSwitchPlayback = deferFlagSwitch && !initialBinding;
        boolean episodeChanged = seamless(resolved);
        if (initialBinding && !episodeChanged) onRefresh();
        else if (deferFlagSwitch && !episodeChanged) onRefresh();
        loadTmdbRelatedVideosForCurrentEpisode();
        mDeferFlagSwitchPlayback = false;
    }

    /**
     * 取一条「只有名字」的线路的剧集，取回后重走一遍正常的切线路流程。
     *
     * <p>取不到就留在原线路并说明原因：宁可告诉用户「这条线路没取到」，也不要把选集清空。
     */
    private void fetchLazyFlag(Flag flag) {
        final String key = getKey();
        final String vodId = getId();
        final String name = flag.getFlag();
        SpiderDebug.log("hiker", "lazy flag fetch ui=leanback site=%s flag=%s", key, name);
        com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.fetch(key, vodId, flag, (target, episodes, error) -> {
            if (isFinishing() || isDestroyed()) return;
            if (episodes == null || episodes.isEmpty()) {
                SpiderDebug.log("hiker", "lazy flag failed ui=leanback site=%s flag=%s err=%s", key, name, error);
                Notify.show("这条线路没有取到剧集");
                return;
            }
            List<Episode> mine = target.getEpisodes();
            if (mine == null) {
                SpiderDebug.log("hiker", "lazy flag 无处回填 ui=leanback site=%s flag=%s episodes=%d", key, name, episodes.size());
                return;
            }
            mine.clear();
            mine.addAll(episodes);
            SpiderDebug.log("hiker", "lazy flag loaded ui=leanback site=%s flag=%s episodes=%d", key, name, mine.size());
            onItemClick(target);
        });
    }

    private void selectFlag(Flag item) {
        if (mFlagAdapter.getItemCount() == 0 || item == null) return;
        int position = mFlagAdapter.indexOf(item);
        Flag resolved = mFlagAdapter.get(position < 0 ? 0 : position);
        int oldPosition = mFlagAdapter.getSelectedPosition();
        mFlagAdapter.setSelected(resolved);
        if (mTmdbUIAdapter != null) {mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory != null && mHistory.isRevSort()); mTmdbUIAdapter.setActiveFlag(resolved);}
        rememberFlagSelection(resolved);
        int newPosition = mFlagAdapter.getSelectedPosition();
        if (newPosition != RecyclerView.NO_POSITION) mBinding.flag.setSelectedPosition(newPosition);
        notifyItemsChanged(mBinding.flag, mFlagAdapter, oldPosition, newPosition);
        setEpisodeAdapter(resolved.getEpisodes());
        setQualityVisible(false);
    }

    private void setEpisodeAdapter(List<Episode> items) {
        setEpisodeAdapter(items, true, true);
    }

    private void setEpisodeAdapter(List<Episode> items, boolean scrollToCurrent) {
        PlayerButtonSetting.apply(mBinding.control.action.episodes, PlayerButtonSetting.EPISODES, items.size() >= 2);
        applyActionButtonVisibility();
        setEpisodeAdapter(items, scrollToCurrent, true);
    }

    private void setEpisodeAdapter(List<Episode> items, boolean scrollToCurrent, boolean updateEpisodeChrome) {
        updateEpisodeSeasonContext();
        boolean isEmpty = items.isEmpty();
        boolean hasMultiple = items.size() > 1;
        boolean tmdbMode = isTmdbSourceEnabled();
        boolean tmdbAdapterReady = mTmdbUIAdapter != null && mTmdbUIAdapter.isReady();
        boolean tmdbEpisodeMetadataLoaded = mTmdbUIAdapter != null && mTmdbUIAdapter.isEpisodeMetadataLoaded();
        if (tmdbEpisodeMetadataLoaded) App.removeCallbacks(mTmdbEpisodeTimeout);
        // 富集是否仍在进行中。超时后保留已经揭开的原生列表，避免稍后的核心详情刷新再次把它隐藏。
        boolean tmdbEpisodeEnrichmentPending = !mTmdbEpisodeFallbackReleased
                && (mTmdbDetailLoading || (tmdbAdapterReady && !tmdbEpisodeMetadataLoaded));
        // 站源集数已可渲染时不再隐藏列表：先出纯文本，TMDB 到达后由 updateFlag / refreshTmdbEpisodeTitles
        // 原地换成卡片。只有一集都还没有时才需要占位符。
        boolean waitTmdbEpisodes = EpisodeDisplayPolicy.shouldWaitForTmdbEpisodes(tmdbMode, tmdbEpisodeEnrichmentPending, tmdbAdapterReady, tmdbEpisodeMetadataLoaded, items);
        // chrome 跟随「富集中」而非「隐藏中」：站源选集先上屏时表头就位，TMDB 卡片到达后
        // 不再二次插入表头造成列表跳动。
        boolean showTmdbEpisodeChrome = EpisodeDisplayPolicy.shouldShowTmdbEpisodeChrome(tmdbMode, tmdbEpisodeEnrichmentPending, items);
        boolean useTmdbCards = EpisodeDisplayPolicy.shouldUseTmdbEpisodeCards(tmdbMode, items);
        mBinding.episodeContainer.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        PlayerButtonSetting.apply(mBinding.control.action.episodes, PlayerButtonSetting.EPISODES, items.size() >= 2);
        applyActionButtonVisibility();

        if (shouldUseUpstreamNativeEpisodeModule()) {
            setUpstreamNativeEpisodeItems(items, scrollToCurrent);
            return;
        }

        // 网格模式跟随「是否真有卡片数据」而非 chrome 可见性：富集中的纯文本选集若进了
        // 按卡片宽度算 spanCount 的网格会明显错位，而此时 episodeViewMode 按钮又因
        // useTmdbCards=false 被隐藏，用户无法切回列表。
        if (useTmdbCards && hasMultiple) episodeGridMode = Setting.getTmdbEpisodeGridMode();
        if (!useTmdbCards || !hasMultiple) episodeGridMode = false;
        if (updateEpisodeChrome) {
            updateEpisodeHeaderVisibility(showTmdbEpisodeChrome, !isEmpty);
            mBinding.episodeReverse.setVisibility(showTmdbEpisodeChrome && hasMultiple ? View.VISIBLE : View.GONE);
            mBinding.episodeViewMode.setVisibility(showTmdbEpisodeChrome && hasMultiple && useTmdbCards ? View.VISIBLE : View.GONE);
            mBinding.episodeFileName.setVisibility(showTmdbEpisodeChrome && hasMultiple ? View.VISIBLE : View.GONE);
        }
        updateEpisodeFallbackStillUrl();
        mEpisodeAdapter.setUseTmdbCard(useTmdbCards);
        mEpisodeGridAdapter.setUseTmdbCard(useTmdbCards);
        applyActionButtonVisibility();

        // 优化：只加载当前集所在分段的数据，避免一次性渲染所有集数导致卡顿
        int size = items.size();
        int segmentSize = getEpisodeSegmentSize(size);
        int selectedPosition = getSelectedEpisodePosition(items);
        int segmentStart = EpisodeRangePolicy.segmentStart(size, selectedPosition, segmentSize);
        List<Episode> initialItems = items.subList(segmentStart, Math.min(segmentStart + segmentSize, size));
        mEpisodeAdapter.addAll(initialItems);
        mEpisodeGridAdapter.addAll(initialItems);

        applyEpisodeViewMode(false);

        // 控制加载指示器和选集列表的显示
        if (waitTmdbEpisodes) {
            mBinding.episodeLoadingIndicator.setVisibility(View.VISIBLE);
            setEpisodeContentVisible(false);
        } else {
            mBinding.episodeLoadingIndicator.setVisibility(View.GONE);
            setEpisodeContentVisible(true);
        }

        setArrayAdapter(size);
        selectEpisodeSegmentPosition(EpisodeRangePolicy.segmentIndex(size, selectedPosition, segmentSize) + 2);
        updateFocus();
        if (scrollToCurrent) scrollToCurrentEpisode();
        setR2Callback();
        flushPendingManualEpisodeFocus();
    }

    private void setUpstreamNativeEpisodeItems(List<Episode> items, boolean scrollToCurrent) {
        episodeGridMode = true;
        int column = EpisodeAdapter.getColumn(items);
        updateEpisodeHeaderVisibility(false, !items.isEmpty());
        mBinding.episodeReverse.setVisibility(View.GONE);
        mBinding.episodeViewMode.setVisibility(View.GONE);
        mBinding.episodeFileName.setVisibility(View.GONE);
        mBinding.episodeLoadingIndicator.setVisibility(View.GONE);
        mBinding.episode.setVisibility(View.GONE);
        mBinding.episodeGrid.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        RecyclerView.LayoutManager layoutManager = mBinding.episodeGrid.getLayoutManager();
        if (layoutManager instanceof GridLayoutManager gridLayoutManager) gridLayoutManager.setSpanCount(column);
        mEpisodeAdapter.setUseTmdbCard(false);
        mEpisodeGridAdapter.setUseTmdbCard(false);
        mEpisodeAdapter.setGridMode(false);
        mEpisodeAdapter.setVerticalGridMode(true);
        mEpisodeAdapter.setColumn(column);
        mEpisodeGridAdapter.setGridMode(true);
        mEpisodeGridAdapter.setVerticalGridMode(true);
        mEpisodeGridAdapter.setColumn(column);

        // 优化：只加载当前集所在分段的数据，避免一次性渲染所有集数导致卡顿
        int size = items.size();
        int segmentSize = getEpisodeSegmentSize(size);
        int selectedPosition = getSelectedEpisodePosition(items);
        int segmentStart = EpisodeRangePolicy.segmentStart(size, selectedPosition, segmentSize);
        List<Episode> initialItems = items.subList(segmentStart, Math.min(segmentStart + segmentSize, size));
        mEpisodeAdapter.addAll(initialItems);
        mEpisodeGridAdapter.addAll(initialItems);
        updateEpisodeGridViewport();
        updateUpstreamNativeEpisodeGridViewport();
        mBinding.episodeGrid.post(this::updateUpstreamNativeEpisodeGridViewport);
        setArrayAdapter(items.size());
        selectEpisodeSegmentPosition(EpisodeRangePolicy.segmentIndex(size, selectedPosition, segmentSize) + 2);
        updateFocus();
        if (scrollToCurrent) scrollToCurrentEpisode();
        setR2Callback();
        flushPendingManualEpisodeFocus();
    }

    // 兜底：占位符只在站源一集都没返回时出现（有集数就直接上屏了）。这里负责在 TMDB
    // 结束或超时后把它收掉，避免「正在加载剧集信息...」永久停留。
    private void finishEpisodeLoading() {
        if (mBinding.episodeLoadingIndicator.getVisibility() != View.VISIBLE) return;
        if (isTmdbSourceEnabled()
                && mTmdbUIAdapter != null
                && mTmdbUIAdapter.isReady()
                && !mTmdbEpisodeFallbackReleased
                && !mTmdbUIAdapter.isEpisodeMetadataLoaded()) return;
        episodeGridMode = false;
        mEpisodeAdapter.setUseTmdbCard(false);
        mEpisodeGridAdapter.setUseTmdbCard(false);
        applyEpisodeViewMode(false);
        updateEpisodeHeaderVisibility(false, true);
        mBinding.episodeReverse.setVisibility(View.GONE);
        mBinding.episodeViewMode.setVisibility(View.GONE);
        mBinding.episodeFileName.setVisibility(View.GONE);
        mBinding.episodeLoadingIndicator.setVisibility(View.GONE);
        setEpisodeContentVisible(true);
        if (mEpisodeAdapter != null) mEpisodeAdapter.notifyDataSetChanged();
        if (mEpisodeGridAdapter != null) mEpisodeGridAdapter.notifyDataSetChanged();
        SpiderDebug.log("tmdb-tv", "episode loading finished without tmdb episodes, reveal plain list");
    }

    private void refreshEpisodeTitles() {
        if (mEpisodeAdapter == null || mFlagAdapter == null || mFlagAdapter.getItemCount() == 0) return;
        int position = mEpisodeAdapter.getSelectedPosition();
        setEpisodeAdapter(getFlag().getEpisodes(), false);
        if (position != RecyclerView.NO_POSITION) scrollToEpisode(position);
    }

    private boolean seamless(Flag flag) {
        // 选集定位以历史身份（URL 优先、集号容错）为主，刮削标题（mark）只作兜底：
        // 只有走 find(Episode) 才命中 Flag.find 的 URL 优先分支，否则同集多版本会被集名打分选成第一版本。
        Episode episode = mHistory == null ? null : VodPlaybackController.restoreTorrent(flag, mHistory.getEpisodeUrl());
        if (episode == null && mHistory != null) episode = flag.find(mHistory.getEpisode(), true);
        if (episode == null && !getMark().isEmpty()) episode = flag.find(getMark(), false);
        setQualityVisible(episode != null && episode.isSelected() && mQualityAdapter.getItemCount() > 1);
        if (episode == null || (isPlaybackFlag(flag) && episode.isSelected())) return false;
        selectEpisode(episode, false);
        return true;
    }

    @Override
    public void onItemClick(Episode item) {
        // 预览小窗里点集标题：只有「点的就是当前选中那一集」（焦点已经在它上面）才直接进全屏；
        // 点其它集仍然只是在小窗里切换，并把焦点移过去。
        if (mComicResult != null && item != null && item.isSelected()) {
            // 漫画封面形态：点当前话就是「回阅读器」，没有图集可翻
            reopenComicReader();
            return;
        }
        if ((isPictureMode() || isNovelPreviewMode()) && item != null && item.isSelected()) {
            if (isNovelPreviewMode()) openNovelFullscreen();
            else openPictureFullscreen();
            return;
        }
        // 图集集「一张图就是一集」：进全屏横屏没有意义，点它只是换一张图看
        if (!isPictureEpisode(item) && shouldEnterFullscreen(item)) {
            // 手动播放模式：点「当前已选中集」时 shouldEnterFullscreen 只负责进全屏，
            // 而自动播放已关闭意味着取流不会自动起播 —— 这里补一次显式起播，
            // 否则用户会停在全屏的暂停画面上，仍要多按一次 OK。
            if (isManualPlaybackMode() && !player().isPlaying()) {
                mManualPlaybackStarted = true;
                updateVideoCover();
                onPlay();
            }
            return;
        }
        invalidateShortDramaQueue("manual-episode");
        // 手动播放模式：本次点集即起播，并紧接全屏，省掉「先全屏、再按一次 OK」。
        // selectEpisode 内部已经触发 onRefresh() 取流，这里只负责让那次取流必定起播。
        if (isManualPlaybackMode()) {
            // 起播是异步的（取流结果经 LiveData 回来才调 startPlayer），所以这里只置位，
            // 由 shouldAutoPlay() 在真正起播那一刻一次性消费，不能在此处立即复位。
            mExplicitPlaybackRequest = true;
            mManualPlaybackStarted = true;
            updateVideoCover();
        }
        selectEpisode(item, true, true);
        if (isManualPlaybackMode() && !isFullscreen() && !isPictureEpisode(item)) enterFullscreen();
    }

    @Override
    protected boolean shouldAutoPlay() {
        // 用户主动点集时必定起播；标志在这里一次性消费（起播是异步的，不能在点集处复位）。
        if (mExplicitPlaybackRequest) {
            mExplicitPlaybackRequest = false;
            return true;
        }
        return super.shouldAutoPlay();
    }

    @Override
    protected void onResume() {
        // 规则 refreshVideoUrl 需要找到「当前正在播的页面」，进前台即挂上、销毁即摘掉
        com.fongmi.android.tv.plugin.hiker.HikerPlay.attach(this);
        super.onResume();
        if(isTmdbSourceEnabled() && mTmdbUIAdapter!=null)mTmdbUIAdapter.refreshManualEpisodeMatches();
        syncPicturePositionFromViewer();
    }

    /**
     * 覆盖层（相关作品开新详情页）返回后的会话恢复。
     *
     * <p>上层详情页起播会顶掉本页会话，上层退出时本页还在绑着，服务按
     * {@code SUSPEND_AND_RESET} 把媒体停掉清空——回到本页就只剩一个空引擎：黑屏、点播放落到
     * {@code onRefresh} 的重取流分支，退出时又没有本页的会话可以停。这里按当前线路与选集重新
     * 取流，起播由 {@code startPlayer} 的快照分支收口：不自动播、停在让出时那一集的原位置。
     *
     * <p>必须先把「同目标取流在途」的门闩拆掉（{@code invalidatePlayerContent}），
     * 否则 {@code beginPlayerContentRequest} 会以复用为由直接返回，恢复变成空动作。
     */
    @Override
    protected void onOverlayRestoreRequired() {
        Flag flag = getFlag();
        Episode episode = getEpisode();
        if (flag == null || episode == null) return;
        if (TextUtils.isEmpty(episode.getUrl())) return;
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        getPlayer(flag, episode, null);
    }

    private void onEpisodeLongClick(Episode item) {
        if(mTmdbUIAdapter!=null)mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory!=null && mHistory.isRevSort());
        if(isTmdbSourceEnabled() && mTmdbUIAdapter!=null && mTmdbUIAdapter.showEpisodeMatchMenu(item,
                ()->onItemClick(item),()->showEpisodeDetailDialog(item)))return;
        showEpisodeDetailDialog(item);
    }

    private void showEpisodeDetailDialog(Episode item) {
        List<String> photos = runtimeSourceOnly ? java.util.Collections.emptyList() : null;
        List<com.fongmi.android.tv.bean.TmdbPerson> guests = runtimeSourceOnly ? java.util.Collections.emptyList() : null;
        com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, item, getSite(), photos, guests, null);
    }

    private void selectEpisode(Episode item, boolean scrollToEpisode) {
        selectEpisode(item, scrollToEpisode, false);
    }

    private void selectEpisode(Episode item, boolean scrollToEpisode, boolean manualStart) {
        if (SpiderDebug.isEnabled()) SpiderDebug.log("video-episode", "selectEpisode caller=%s manualStart=%b name=%s url=%s",
                callerOf("selectEpisode"), manualStart, item == null ? null : item.getName(), item == null ? null : briefForLog(item.getUrl()));
        if (!getPlayId().isEmpty()) {
            mPendingExplicitEpisodeHistoryMatch = true;
            clearPlayId();
        }
        // 点的就是正在解析的这一集：在途请求已经代表了这个目标，再取消重发起只会把它作废。
        // 但要记住「这次是用户手动要播」，结果落地时仍按手动起播处理。
        if (sameTargetRequestInFlight(item, "selectEpisode")) {
            if (manualStart && player() != null) player().requestManualEpisodeStart();
            return;
        }
        int oldPosition = mEpisodeAdapter.getSelectedPosition();
        mFlagAdapter.toggle(item);
        int newPosition = mEpisodeAdapter.indexOf(item);
        if (newPosition == RecyclerView.NO_POSITION) newPosition = mEpisodeAdapter.getSelectedPosition();
        mEpisodeAdapter.notifySelectionChanged(oldPosition, newPosition);
        if (mEpisodeGridAdapter != null) mEpisodeGridAdapter.notifySelectionChanged(oldPosition, newPosition);
        boolean episodeFocused = isEpisodeListFocused() || isEpisodeGridFocused();
        SpiderDebug.log("video-episode", "select old=%s new=%s focus=%s scroll=%s name=%s", oldPosition, newPosition, episodeFocused, scrollToEpisode, item.getName());
        if (scrollToEpisode && !episodeFocused) scrollToEpisode(newPosition);
        if (isFullscreen()) Notify.show(getString(R.string.play_ready, item.getName()));
        loadTmdbRelatedVideosForCurrentEpisode();
        if (manualStart && player() != null) player().requestManualEpisodeStart();
        onRefresh();
    }

    private void setQualityVisible(boolean visible) {
        mBinding.quality.setVisibility(visible ? View.VISIBLE : View.GONE);
        PlayerButtonSetting.apply(mBinding.control.action.actionQuality, PlayerButtonSetting.QUALITY, visible);
        applyActionButtonVisibility();
        updateActionQuality(mViewModel.getPlayer().getValue());
        updateFocus();
        updateEpisodeWindow();
        setR2Callback();
    }

    private void updateActionQuality(Result result) {
        String name = getQualityName(result, result == null ? 0 : result.getUrl().getPosition());
        mBinding.control.action.actionQuality.setText(TextUtils.isEmpty(name) ? getString(R.string.detail_quality) : getString(R.string.detail_quality) + " " + name);
    }

    private String[] getQualityItems(Result result) {
        int count = result.getUrl().getValues().size();
        String[] items = new String[count];
        for (int i = 0; i < count; i++) items[i] = getQualityName(result, i);
        return items;
    }

    private String getQualityName(Result result, int position) {
        if (result == null || position < 0 || position >= result.getUrl().getValues().size()) return "";
        String name = result.getUrl().n(position);
        return TextUtils.isEmpty(name) ? String.valueOf(position + 1) : name;
    }

    private void onQuality() {
        Result result = mViewModel.getPlayer().getValue();
        if (result == null || !result.getUrl().isMulti()) return;
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.detail_quality)
                .setSingleChoiceItems(getQualityItems(result), result.getUrl().getPosition(), (dialog, which) -> {
                    dialog.dismiss();
                    changeQuality(result, which);
                })
                .show();
    }

    private void changeQuality(Result result, int position) {
        if (result == null || !result.getUrl().isMulti()) return;
        if (result.getUrl().getPosition() == position) {
            updateActionQuality(result);
            return;
        }
        mQualityAdapter.setPosition(position);
        updateActionQuality(result);
        onItemClick(result);
    }

    @Override
    public void onItemClick(Result result) {
        invalidateShortDramaQueue("quality");
        updateActionQuality(result);
        PlayerManager manager = service() != null ? player() : null;
        String beforeTrace = manager != null ? manager.getPlaybackTraceId() : null;
        cancelKeySeek();
        beginPlayHealth();
        // 切清晰度也会重建 spec，字幕列表跟着重置，所以这里同样要恢复一次。
        if (SubtitleRestoreCoordinator.restore(mHistory, player(), result)) syncHistory();
        startPlayer(getHistoryKey(), result, isUseParse(), getSite().getTimeout(), buildMetadata());
        subtitlePlaybackSession.onPlaybackStarted(this, result);
        if (manager != null) searchAutoDanmaku(result, manager, beforeTrace);
    }

    private void reverseEpisode(boolean scroll) {
        invalidateShortDramaQueue("reverse-sort");
        mFlagAdapter.reverse();
        if(mTmdbUIAdapter!=null) {mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory!=null && mHistory.isRevSort());mTmdbUIAdapter.refreshManualEpisodeMatches();}
        // 倒序只改变列表顺序；保留已经显示的工具栏，避免一次重绑期间 TMDB 状态短暂未就绪时闪退。
        setEpisodeAdapter(getFlag().getEpisodes(), scroll, false);
        if (scroll) scrollToCurrentEpisode();
        else scrollToFirstEpisode();
    }

    private void toggleEpisodeViewMode() {
        if (mBinding.episodeViewMode.getVisibility() != View.VISIBLE) return;
        episodeGridMode = !episodeGridMode;
        Setting.putTmdbEpisodeGridMode(episodeGridMode);
        applyEpisodeViewMode(true);
    }

    private void toggleEpisodeFileName() {
        if (mBinding.episodeFileName.getVisibility() != View.VISIBLE) return;
        boolean showScraped = !Setting.getTmdbEpisodeShowScrapedName();
        Setting.putTmdbEpisodeShowScrapedName(showScraped);
        // 原文件名只改变列表标题；工具栏可见性不应随这次重绑重新计算。
        setEpisodeAdapter(getFlag().getEpisodes(), true, false);
    }

    private void applyEpisodeViewMode(boolean scrollToCurrent) {
        if (mEpisodeAdapter == null || mEpisodeGridAdapter == null) return;
        int spanCount = getEpisodeGridSpanCount();
        RecyclerView.LayoutManager layoutManager = mBinding.episodeGrid.getLayoutManager();
        if (layoutManager instanceof GridLayoutManager gridLayoutManager && gridLayoutManager.getSpanCount() != spanCount) {
            gridLayoutManager.setSpanCount(spanCount);
        }
        mBinding.episode.setHorizontalSpacing(ResUtil.dp2px(8));
        mBinding.episode.setVerticalSpacing(ResUtil.dp2px(8));
        mEpisodeAdapter.setGridMode(false);
        mEpisodeAdapter.setVerticalGridMode(false);
        mEpisodeAdapter.setColumn(1);
        mEpisodeGridAdapter.setGridMode(true);
        mEpisodeGridAdapter.setVerticalGridMode(true);
        mEpisodeGridAdapter.setColumn(spanCount);
        updateEpisodeGridViewport();
        mBinding.episodeViewMode.setText(episodeGridMode ? R.string.detail_episode_view_list : R.string.detail_episode_view_grid);
        mBinding.episodeViewMode.setContentDescription(getString(episodeGridMode ? R.string.detail_episode_view_list_action : R.string.detail_episode_view_grid_action));
        updateEpisodeFileNameButton();
        updateEpisodeReverseText();
        updateFocus();
        // 占位符可见时（站源一集都没有）不能把空列表揭出来。选集有内容时占位符恒不可见，
        // 所以这里实际上总是揭开——保留判断是为了覆盖"零集占位"那条路径。
        setEpisodeContentVisible(mBinding.episodeLoadingIndicator.getVisibility() != View.VISIBLE);
        if (scrollToCurrent) scrollToCurrentEpisode();
    }

    private void updateEpisodeReverseText() {
        if (mHistory == null) return;
        mBinding.episodeReverse.setText(mHistory.isRevSort() ? R.string.detail_episode_forward : R.string.detail_episode_reverse);
    }

    private void updateEpisodeFileNameButton() {
        boolean showScraped = Setting.getTmdbEpisodeShowScrapedName();
        mBinding.episodeFileName.setText(showScraped ? R.string.detail_episode_file_name_original : R.string.detail_episode_file_name_scraped);
    }

    private void setEpisodeContentVisible(boolean visible) {
        if (!visible) {
            mBinding.episode.setVisibility(View.INVISIBLE);
            mBinding.episode.setAlpha(0f);
            mBinding.episodeGrid.setVisibility(View.GONE);
            return;
        }
        if (episodeGridMode) {
            mBinding.episode.setVisibility(View.GONE);
            mBinding.episode.setAlpha(1f);
            mBinding.episodeGrid.setVisibility(View.VISIBLE);
            mBinding.episodeGrid.setAlpha(1f);
        } else {
            mBinding.episode.setVisibility(View.VISIBLE);
            mBinding.episode.setAlpha(1f);
            mBinding.episodeGrid.setVisibility(View.GONE);
        }
    }

    private void clearEpisodeGridDecoration() {
        if (episodeGridDecoration == null) return;
        mBinding.episodeGrid.removeItemDecoration(episodeGridDecoration);
        episodeGridDecoration = null;
    }

    private void updateEpisodeGridViewport() {
        clearEpisodeGridDecoration();
        ViewGroup.LayoutParams params = mBinding.episodeGrid.getLayoutParams();
        if (params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
            params.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            mBinding.episodeGrid.setLayoutParams(params);
        }
        mBinding.episodeGrid.setNestedScrollingEnabled(false);
    }

    private void updateUpstreamNativeEpisodeGridViewport() {
        int spacing = ResUtil.dp2px(12);
        int height = getUpstreamNativeEpisodeGridHeight(spacing);
        ViewGroup.LayoutParams params = mBinding.episodeGrid.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            mBinding.episodeGrid.setLayoutParams(params);
        }
        RecyclerView.LayoutManager layoutManager = mBinding.episodeGrid.getLayoutManager();
        int spanCount = layoutManager instanceof GridLayoutManager gridLayoutManager ? gridLayoutManager.getSpanCount() : 2;
        // 列数会随标题长度变化，旧 Decoration 会继续按过期的 spanCount 计算左右偏移。
        clearEpisodeGridDecoration();
        mBinding.episodeGrid.addItemDecoration(episodeGridDecoration = new SpaceItemDecoration(spanCount, 12));
        mBinding.episodeGrid.setNestedScrollingEnabled(true);
    }

    private int getUpstreamNativeEpisodeGridHeight(int spacing) {
        int available = getEpisodeAvailableHeight(mBinding.episodeGrid);
        if (available > 0) return available;
        int rows = ResUtil.getScreenHeight() < ResUtil.dp2px(560) ? 2 : 3;
        return ResUtil.dp2px(64) * rows + spacing * Math.max(0, rows - 1) + mBinding.episodeGrid.getPaddingTop() + mBinding.episodeGrid.getPaddingBottom();
    }

    private void scrollToCurrentEpisode() {
        scrollToEpisode(mEpisodeAdapter.getPosition());
    }

    private void scrollToFirstEpisode() {
        scrollToEpisode(0, true);
    }

    private void scrollToEpisode(int position) {
        scrollToEpisode(position, false);
    }

    private void scrollToEpisode(int position, boolean requestFocus) {
        if (position < 0 || position >= mEpisodeAdapter.getItemCount()) return;
        if (episodeGridMode) {
            mBinding.episodeGrid.post(() -> {
                updateEpisodeWindowNow();
                RecyclerView.LayoutManager layoutManager = mBinding.episodeGrid.getLayoutManager();
                if (layoutManager instanceof GridLayoutManager gridLayoutManager) {
                    gridLayoutManager.scrollToPositionWithOffset(position, 0);
                } else {
                    mBinding.episodeGrid.scrollToPosition(position);
                }
                if (requestFocus) requestEpisodeGridFocus(position);
            });
        } else {
            mBinding.episode.post(() -> {
                updateEpisodeWindowNow();
                mBinding.episode.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    mBinding.episode.setSelectedPosition(position);
                    if (requestFocus) mBinding.episode.requestFocus();
                });
            });
        }
    }

    private void updateEpisodeWindow() {
        if (mEpisodeAdapter == null || mEpisodeAdapter.getItemCount() == 0) return;
        mBinding.episode.post(this::updateEpisodeWindowNow);
    }

    private void updateEpisodeWindowNow() {
        // HorizontalGridView不需要设置固定高度
        // 已改为横向滚动，让其自动适应内容高度
    }

    private int getEpisodeWindowHeight() {
        int column = Math.max(1, EpisodeAdapter.getColumn(mEpisodeAdapter.getItems()));
        int totalRows = Math.max(1, (mEpisodeAdapter.getItemCount() + column - 1) / column);
        int rowHeight = ResUtil.dp2px(40);
        int spacing = mBinding.episode.getVerticalSpacing();
        int maxRows = getEpisodeMaxRows(rowHeight, spacing);
        int rows = Math.min(totalRows, maxRows);
        return rowHeight * rows + spacing * Math.max(0, rows - 1) + mBinding.episode.getPaddingTop() + mBinding.episode.getPaddingBottom();
    }

    private int getEpisodeMaxRows(int rowHeight, int spacing) {
        int legacyRows = ResUtil.getScreenHeight() < ResUtil.dp2px(560) ? 2 : 3;
        int available = getEpisodeAvailableHeight();
        if (available <= 0) return legacyRows;
        int content = Math.max(0, available - mBinding.episode.getPaddingTop() - mBinding.episode.getPaddingBottom());
        int rows = (content + spacing) / (rowHeight + spacing);
        return Math.max(legacyRows, rows);
    }

    private int getEpisodeAvailableHeight() {
        return getEpisodeAvailableHeight(mBinding.episode);
    }

    private int getEpisodeAvailableHeight(View episodeView) {
        int height = mBinding.scroll.getHeight();
        if (height <= 0) return 0;
        int available = height - mBinding.scroll.getPaddingTop() - mBinding.scroll.getPaddingBottom();
        if (mBinding.scroll.getChildCount() == 0 || !(mBinding.scroll.getChildAt(0) instanceof ViewGroup group)) return available;
        View target = episodeView;
        while (target.getParent() instanceof View parent && parent != group) target = parent;
        ViewGroup.LayoutParams episodeParams = target.getLayoutParams();
        if (episodeParams instanceof ViewGroup.MarginLayoutParams margins) available -= margins.topMargin + margins.bottomMargin;
        available -= group.getPaddingTop() + group.getPaddingBottom();
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child == target || child.getVisibility() == View.GONE) continue;
            available -= child.getMeasuredHeight();
            ViewGroup.LayoutParams params = child.getLayoutParams();
            if (params instanceof ViewGroup.MarginLayoutParams margins) available -= margins.topMargin + margins.bottomMargin;
        }
        return available;
    }

    @Override
    public void onItemClick(Parse item) {
        invalidateShortDramaQueue("parse");
        setParse(item);
        onRefresh();
    }

    private void setParse(Parse item) {
        invalidateAutoDanmaku();
        mPendingPlayer = null;
        cancelKeySeek();
        VodConfig.get().setParse(item);
        notifyItemChanged(mBinding.control.parse, mParseAdapter);
    }

    private void setArrayAdapter(int size) {
        int segment = getEpisodeSegmentSize(size);
        List<String> items = new ArrayList<>();
        items.add(getString(R.string.play_reverse));
        items.add(getString(mHistory.getRevPlayText()));
        mBinding.array.setVisibility(size > 1 ? View.VISIBLE : View.GONE);
        if (mHistory.isRevSort()) for (int i = size; i > 0; i -= segment) items.add(i + "-" + Math.max(i - segment + 1, 1));
        else for (int i = 0; i < size; i += segment) items.add((i + 1) + "-" + Math.min(i + segment, size));
        mArrayAdapter.setSegmentSize(segment);
        mArrayAdapter.addAll(items);
        updateFocus();
    }

    private int getEpisodeSegmentSize(int size) {
        // 优化：减小分段大小，避免一次性渲染过多卡片
        if (size <= 30) return size;   // 30集以下不分段
        if (size <= 60) return 20;     // 31-60集，每段20集
        if (size <= 100) return 30;    // 61-100集，每段30集
        return 40;                     // 100集以上，每段40集
    }

    private int findFocusDown(int index) {
        List<Integer> orders = getEpisodeFocusOrders();
        for (int i = 0; i < orders.size(); i++) if (i > index) if (isEpisodeFocusTarget(findViewById(orders.get(i)))) return orders.get(i);
        return 0;
    }

    private int findFocusUp(int index) {
        List<Integer> orders = getEpisodeFocusOrders();
        for (int i = orders.size() - 1; i >= 0; i--) if (i < index) if (isEpisodeFocusTarget(findViewById(orders.get(i)))) return orders.get(i);
        return 0;
    }

    private int episodeFocusIndex(int id) {
        return getEpisodeFocusOrders().indexOf(id);
    }

    private boolean isEpisodeFocusTarget(View view) {
        return view != null && isEffectivelyVisible(view) && (view.isFocusable() || view.hasFocusable());
    }

    /**
     * 自身与全部祖先都必须是 VISIBLE。
     * 只看自身会误判：upstream-native 选集模式会把整条 episodeHeader（选集·第 N 季 / 倒序 / 列表 / 原文件名）
     * 置为 GONE，而内部子项自身仍是 VISIBLE，于是 findFocusUp/findFocusDown 把它当成有效邻居，
     * 声明式 nextFocusDown 与 requestFocus 全部指向不可达目标 —— 表现为切线路后分段行“向下/向左选不到、焦点丢失”。
     */
    private boolean isEffectivelyVisible(View view) {
        View current = view;
        while (current != null) {
            if (current.getVisibility() != View.VISIBLE) return false;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return true;
    }

    private List<Integer> getEpisodeFocusOrders() {
        return Arrays.asList(
                R.id.flag,
                R.id.quality,
                R.id.array,
                R.id.episodeTitle,
                R.id.episodeReverse,
                R.id.episodeViewMode,
                R.id.episodeFileName,
                R.id.episode,
                R.id.episodeGrid,
                R.id.tmdbOmdbRatings,
                R.id.tmdbCast,
                R.id.tmdbPhotos,
                R.id.tmdbPosters,
                R.id.tmdbRelatedVideos,
                R.id.tmdbCrew,
                mMetadataCommentsView == null ? View.NO_ID : mMetadataCommentsView.getEntryFocusId(),
                R.id.tmdbRecommendations,
                R.id.tmdbPersonalTmdbRecommendations,
                R.id.tmdbPersonalDoubanRecommendations,
                R.id.tmdbPersonalAiRecommendations,
                R.id.part,
                R.id.quick);
    }

    private void updateFocus() {
        int array = episodeFocusIndex(R.id.array);
        int episode = episodeFocusIndex(R.id.episode);
        int episodeGrid = episodeFocusIndex(R.id.episodeGrid);
        int part = episodeFocusIndex(R.id.part);
        int quick = episodeFocusIndex(R.id.quick);
        mArrayAdapter.setNextFocus(findFocusUp(array), findFocusDown(array));
        mEpisodeAdapter.setNextFocusUp(findFocusUp(episode));
        mFlagAdapter.setNextFocusDown(findFocusDown(0));
        mEpisodeAdapter.setNextFocusDown(findFocusDown(episode));
        if (mEpisodeGridAdapter != null) {
            mEpisodeGridAdapter.setNextFocusUp(findFocusUp(episodeGrid));
            mEpisodeGridAdapter.setNextFocusDown(findFocusDown(episodeGrid));
        }
        updateEpisodeHeaderFocus();
        mPartAdapter.setNextFocus(findFocusUp(part), findFocusDown(part));
        mQuickAdapter.setNextFocus(findFocusUp(quick), findFocusDown(quick));
        updateRatingChipFocus();
        setDetailButtonsNextFocus(findFocusDown(-1));
    }

    /**
     * “评分与数据”卡片纳入纵向焦点链：上接选集网格/列表，下接演员行。
     * 卡片此前不是 focusable，遥控上下键会整行跳过，视觉上凭空少了一段。
     */
    private void updateRatingChipFocus() {
        ViewGroup container = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatings);
        if (container == null || !isVisible(container)) return;
        int ratings = episodeFocusIndex(R.id.tmdbOmdbRatings);
        int up = findFocusUp(ratings);
        int down = findFocusDown(ratings);
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (!child.isFocusable()) continue;
            child.setNextFocusUpId(up == 0 ? View.NO_ID : up);
            child.setNextFocusDownId(down == 0 ? View.NO_ID : down);
        }
    }

    private void updateEpisodeHeaderFocus() {
        int title = episodeFocusIndex(R.id.episodeTitle);
        int reverse = episodeFocusIndex(R.id.episodeReverse);
        int fileName = episodeFocusIndex(R.id.episodeFileName);
        int up = findFocusUp(isEpisodeFocusTarget(mBinding.episodeTitle) ? title : reverse);
        int down = findFocusDown(fileName);
        int upId = up == 0 ? View.NO_ID : up;
        int downId = down == 0 ? View.NO_ID : down;
        boolean titleFocusable = isEpisodeFocusTarget(mBinding.episodeTitle);
        int firstTool = firstEpisodeHeaderToolId();
        mBinding.episodeTitle.setNextFocusUpId(upId);
        mBinding.episodeTitle.setNextFocusDownId(downId);
        mBinding.episodeTitle.setNextFocusRightId(firstTool == View.NO_ID ? View.NO_ID : firstTool);
        mBinding.episodeReverse.setNextFocusUpId(upId);
        mBinding.episodeReverse.setNextFocusDownId(downId);
        mBinding.episodeReverse.setNextFocusLeftId(titleFocusable ? R.id.episodeTitle : View.NO_ID);
        mBinding.episodeReverse.setNextFocusRightId(isEpisodeFocusTarget(mBinding.episodeViewMode)
                ? R.id.episodeViewMode
                : isEpisodeFocusTarget(mBinding.episodeFileName) ? R.id.episodeFileName : View.NO_ID);
        mBinding.episodeViewMode.setNextFocusUpId(upId);
        mBinding.episodeViewMode.setNextFocusDownId(downId);
        mBinding.episodeViewMode.setNextFocusLeftId(isEpisodeFocusTarget(mBinding.episodeReverse)
                ? R.id.episodeReverse : titleFocusable ? R.id.episodeTitle : View.NO_ID);
        mBinding.episodeViewMode.setNextFocusRightId(isEpisodeFocusTarget(mBinding.episodeFileName)
                ? R.id.episodeFileName : View.NO_ID);
        mBinding.episodeFileName.setNextFocusUpId(upId);
        mBinding.episodeFileName.setNextFocusDownId(downId);
        mBinding.episodeFileName.setNextFocusLeftId(isEpisodeFocusTarget(mBinding.episodeViewMode)
                ? R.id.episodeViewMode
                : isEpisodeFocusTarget(mBinding.episodeReverse)
                ? R.id.episodeReverse : titleFocusable ? R.id.episodeTitle : View.NO_ID);
    }

    private int firstEpisodeHeaderToolId() {
        if (isEpisodeFocusTarget(mBinding.episodeReverse)) return R.id.episodeReverse;
        if (isEpisodeFocusTarget(mBinding.episodeViewMode)) return R.id.episodeViewMode;
        if (isEpisodeFocusTarget(mBinding.episodeFileName)) return R.id.episodeFileName;
        return View.NO_ID;
    }

    private boolean onEpisodeHeaderToolKey(View view, int keyCode, KeyEvent event) {
        if (!KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (!KeyUtil.isActionDown(event)) return true;
        if (KeyUtil.isLeftKey(event) && view == mBinding.episodeReverse && isEpisodeFocusTarget(mBinding.episodeTitle)) {
            mBinding.episodeTitle.requestFocus(View.FOCUS_LEFT);
            return true;
        }
        if (KeyUtil.isRightKey(event) && view == mBinding.episodeReverse && isEpisodeFocusTarget(mBinding.episodeViewMode)) {
            mBinding.episodeViewMode.requestFocus(View.FOCUS_RIGHT);
            return true;
        }
        if (KeyUtil.isRightKey(event) && view == mBinding.episodeReverse && !isEpisodeFocusTarget(mBinding.episodeViewMode) && isEpisodeFocusTarget(mBinding.episodeFileName)) {
            mBinding.episodeFileName.requestFocus(View.FOCUS_RIGHT);
            return true;
        }
        if (KeyUtil.isRightKey(event) && view == mBinding.episodeViewMode && isEpisodeFocusTarget(mBinding.episodeFileName)) {
            mBinding.episodeFileName.requestFocus(View.FOCUS_RIGHT);
            return true;
        }
        if (KeyUtil.isLeftKey(event) && view == mBinding.episodeFileName && isEpisodeFocusTarget(mBinding.episodeViewMode)) {
            mBinding.episodeViewMode.requestFocus(View.FOCUS_LEFT);
            return true;
        }
        if (KeyUtil.isLeftKey(event) && view == mBinding.episodeFileName && !isEpisodeFocusTarget(mBinding.episodeViewMode) && isEpisodeFocusTarget(mBinding.episodeReverse)) {
            mBinding.episodeReverse.requestFocus(View.FOCUS_LEFT);
            return true;
        }
        if (KeyUtil.isLeftKey(event) && view == mBinding.episodeViewMode && isEpisodeFocusTarget(mBinding.episodeReverse)) {
            mBinding.episodeReverse.requestFocus(View.FOCUS_LEFT);
            return true;
        }
        return true;
    }

    private boolean isEpisodeListFocused() {
        return isFocusInside(mBinding.episode);
    }

    private boolean isEpisodeGridFocused() {
        return isFocusInside(mBinding.episodeGrid);
    }

    private boolean isFocusInside(View view) {
        View focus = getCurrentFocus();
        while (focus != null) {
            if (focus == view) return true;
            ViewParent parent = focus.getParent();
            focus = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    /**
     * 分段行（倒序 / 分段按钮）的左右移动必须显式接管：切线路会整体重建分段行
     * （{@code ArrayAdapter.addAll} -> notifyDataSetChanged），重建后 HorizontalGridView 的
     * 焦点搜索不再在子项之间移动，遥控在分段行按左右没有反应（用户报告"切线路后分组按钮选不到"）。
     * 注意不能用 {@code getSelectedPosition()} 当当前焦点：重建后它会弹回旧值
     * （实测已移动到位置 1，松开按键又回到 2），因此以真正持有焦点的子项为基准。
     */
    private boolean moveArraySelection(int delta) {
        if (delta == 0) return false;
        int count = mArrayAdapter.getItemCount();
        if (count <= 0) return false;
        int current = focusedArrayPosition();
        if (current < 0) current = mBinding.array.getSelectedPosition();
        int target = Math.max(0, Math.min(count - 1, current + delta));
        if (target == current) return false;
        requestArrayFocus(target);
        return true;
    }

    /**
     * 分段行中真正持有焦点的子项适配器位置，焦点不在分段行时返回 -1。
     */
    private int focusedArrayPosition() {
        View focus = getCurrentFocus();
        while (focus != null) {
            ViewParent parent = focus.getParent();
            if (parent == mBinding.array) return mBinding.array.getChildAdapterPosition(focus);
            focus = parent instanceof View ? (View) parent : null;
        }
        return -1;
    }

    /**
     * 把焦点移到分段行的指定位置。分段行重建后自身会把选中位置弹回旧值，因此布局结束后再校正一次。
     */
    private void requestArrayFocus(int position) {
        if (isFinishing() || isDestroyed()) return;
        cancelPendingArrayFocus();
        applyArrayFocus(position);
        ViewTreeObserver observer = mBinding.array.getViewTreeObserver();
        if (!observer.isAlive()) return;
        mArrayFocusListener = new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                cancelPendingArrayFocus();
                if (isFinishing() || isDestroyed()) return;
                if (focusedArrayPosition() == position) return;
                // 焦点已经离开分段行（用户继续向下/向上）时不要抢回来。
                if (!isFocusInside(mBinding.array)) return;
                applyArrayFocus(position);
            }
        };
        observer.addOnGlobalLayoutListener(mArrayFocusListener);
    }

    private void applyArrayFocus(int position) {
        mArrayAdapter.setSelectedPosition(position);
        mBinding.array.setSelectedPosition(position);
        RecyclerView.ViewHolder holder = mBinding.array.findViewHolderForAdapterPosition(position);
        if (holder != null && holder.itemView.requestFocus()) return;
        mBinding.array.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (!isFocusInside(mBinding.array) || mBinding.array.getSelectedPosition() != position) return;
            RecyclerView.ViewHolder next = mBinding.array.findViewHolderForAdapterPosition(position);
            if (next != null) next.itemView.requestFocus();
        });
    }

    private void cancelPendingArrayFocus() {
        if (mArrayFocusListener == null) return;
        ViewTreeObserver observer = mBinding.array.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnGlobalLayoutListener(mArrayFocusListener);
        mArrayFocusListener = null;
    }

    private boolean onArrayKey(KeyEvent event) {
        if (KeyUtil.isActionDown(event) && (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event))) {
            return moveArraySelection(KeyUtil.isLeftKey(event) ? -1 : 1);
        }
        if (!KeyUtil.isActionDown(event) || !KeyUtil.isDownKey(event)) return false;
        int position = mBinding.array.getSelectedPosition();
        if (position <= 1) return false;
        // 只装载分段，不直接抢焦点：声明式的 nextFocusDown 目标是集数表头（“选集 · 第 N 季”），
        // 之前这里直接 scrollToEpisode(..., true) 把焦点推进选集网格，遥控在分段行按向下
        // 会跳过整行集数表头，用户报告“往下到不了选季度的按钮”。
        selectEpisodeSegment(position, false);
        if (focusEpisodeHeaderTool(View.FOCUS_DOWN)) return true;
        scrollToEpisode(getSelectedEpisodePosition(mEpisodeAdapter.getItems()), true);
        return true;
    }

    /** 集数表头（选集 · 第 N 季 / 倒序 / 列表 / 原文件名）是分段行的声明式下方目标。 */
    private boolean focusEpisodeHeaderTool(int direction) {
        if (!isEpisodeFocusTarget(mBinding.episodeTitle)) return false;
        mBinding.episodeTitle.requestFocus(direction);
        return true;
    }

    /**
     * “评分与数据”行是选集列表声明式的下方邻居（见 getEpisodeFocusOrders）。
     * 集数卡片由 adapter 动态构建，不会把 nextFocusDown 写回卡片项，所以末行向下需要显式接管。
     */
    private boolean focusRatingRow() {
        ViewGroup container = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatings);
        if (container == null || !isVisible(container)) return false;
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child.isFocusable() && child.getVisibility() == View.VISIBLE) {
                child.requestFocus(View.FOCUS_DOWN);
                return true;
            }
        }
        return false;
    }


    private boolean onEpisodeKey(KeyEvent event) {
        if (!KeyUtil.isActionUp(event) && !KeyUtil.isActionDown(event)) return false;
        if (KeyUtil.isActionUp(event)) {
            mEpisodeHoldTarget = RecyclerView.NO_POSITION;
            return false;
        }
        RecyclerView episodeView = episodeGridMode ? mBinding.episodeGrid : mBinding.episode;
        View focus = getCurrentFocus();
        if (focus == null) return false;
        RecyclerView.ViewHolder holder = episodeView.findContainingViewHolder(focus);
        if (holder == null) return false;
        int focusedPosition = holder.getBindingAdapterPosition();
        if (focusedPosition == RecyclerView.NO_POSITION) return false;
        if (event.getRepeatCount() == 0) mEpisodeHoldTarget = RecyclerView.NO_POSITION;
        int position = episodeGridMode ? TmdbEpisodeGridPolicy.holdBasePosition(focusedPosition, mEpisodeHoldTarget) : focusedPosition;
        if (episodeGridMode) {
            RecyclerView.LayoutManager layoutManager = mBinding.episodeGrid.getLayoutManager();
            int spanCount = layoutManager instanceof GridLayoutManager gridLayoutManager ? gridLayoutManager.getSpanCount() : getEpisodeGridSpanCount();
            if (KeyUtil.isDownKey(event)) {
                int target = TmdbEpisodeGridPolicy.verticalFocusTarget(position, spanCount, mEpisodeGridAdapter.getItemCount(), true);
                if (target != TmdbEpisodeGridPolicy.NO_FOCUS_TARGET) return focusEpisodeGridPosition(target);
                // 长按撞到最后一排时停在原地，别让连续按键把焦点甩出网格。
                if (event.getRepeatCount() > 0) return true;
                // 单次按下到网格最后一行：必须落到“评分与数据”，否则焦点链在选集底部断掉，
                // 用户报告“评分与数据下的卡片无法选中容易遥控跳过”。
                return focusRatingRow();
            }
            if (KeyUtil.isUpKey(event)) {
                int target = TmdbEpisodeGridPolicy.verticalFocusTarget(position, spanCount, mEpisodeGridAdapter.getItemCount(), false);
                if (target != TmdbEpisodeGridPolicy.NO_FOCUS_TARGET) return focusEpisodeGridPosition(target);
                if (event.getRepeatCount() > 0) return true;
            } else if (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event)) {
                // 集数卡片根视图不可聚焦、adapter 也没写水平 nextFocus，交回系统 FocusFinder 时
                // 向左找不到同排邻居（按键无效）、向右直接跳出选集网格落到上方「简介」按钮
                // （用户报告“再左遥控无效右遥控就跑到了简介按钮”）。这里在本排内显式移动。
                int target = TmdbEpisodeGridPolicy.horizontalFocusTarget(position, spanCount, mEpisodeGridAdapter.getItemCount(), KeyUtil.isRightKey(event));
                if (target == TmdbEpisodeGridPolicy.NO_FOCUS_TARGET) return true;
                return focusEpisodeGridPosition(target);
            } else {
                return false;
            }
        } else if (position != 0) {
            return false;
        } else if (!KeyUtil.isUpKey(event)) {
            return false;
        }
        int target = findFocusUp(episodeFocusIndex(episodeGridMode ? R.id.episodeGrid : R.id.episode));
        if (target == 0) return false;
        View view = findViewById(target);
        if (!isEpisodeFocusTarget(view)) return false;
        view.requestFocus();
        return true;
    }

    private boolean focusEpisodeGridPosition(int position) {
        return focusEpisodeGridPosition(position, 0);
    }

    /**
     * 把焦点送到集数网格的某一格，直到真正落地为止。
     *
     * <p>原来只排一次 {@code post}：焦点还没绑到新卡片时那段回调就跑到，取不到 holder 就悄悄放弃，
     * 于是按住方向键的后续重复事件仍以旧卡片为基准算出同一个目标（只走一格），
     * 而且同一时刻还挂着多条互不知情的回调，彼此用过期坐标重新对焦、把列表拽回去（用户报告松手后闪回）。
     * 这里改成「按帧重试 + 目标即令牌」：目标换了就作废旧回调，成功落地就停。
     */
    private boolean focusEpisodeGridPosition(int position, int attempt) {
        if (isFinishing() || isDestroyed()) return false;
        int count = mEpisodeGridAdapter == null ? 0 : mEpisodeGridAdapter.getItemCount();
        if (count == 0) return false;
        int target = Math.max(0, Math.min(position, count - 1));
        mEpisodeHoldTarget = target;
        RecyclerView.ViewHolder holder = mBinding.episodeGrid.findViewHolderForAdapterPosition(target);
        if (holder != null) {
            mBinding.episodeGrid.stopScroll();
            if (holder.itemView.requestFocus()) return true;
        } else if (attempt == 0) {
            mBinding.episodeGrid.scrollToPosition(target);
        }
        if (attempt >= EPISODE_HOLD_FOCUS_MAX_ATTEMPTS) return true;
        mBinding.episodeGrid.postOnAnimation(() -> {
            if (mEpisodeHoldTarget != target) return;
            focusEpisodeGridPosition(target, attempt + 1);
        });
        return true;
    }

    /**
     * 选集网格会随切线路/切分段整体重建，RecyclerView 在布局过程中回收仍持有焦点的子项，
     * 焦点被 rootViewRequestFocus() 重新搜索并落到最上方的预览框，之后遥控无法再离开
     * （用户报告"分组按钮向下/向左选不到"）。这里在布局结束后再校正一次。
     */
    private void requestEpisodeGridFocus(int position) {
        if (isFinishing() || isDestroyed()) return;
        mEpisodeGridFocusTarget = position;
        mEpisodeGridFocusAttempts = 0;
        ensureEpisodeGridFocusListener();
        focusEpisodeGridPosition(position);
    }

    /**
     * 焦点校正监听。只在「焦点真的丢了」（getCurrentFocus() == null）时补偿，
     * 一旦焦点落在任何控件（包括预览框）上就立刻注销 —— 校正的目的是把
     * 进场初始焦点送到当前集，不是长期看门狗。之前允许「焦点在预览框就抢回选集」，
     * 与 RecyclerView 回收后 rootViewRequestFocus 把焦点交回预览框互相拉锯，
     * 表现为焦点在播放器和集数按钮之间来回跳（用户报告）。
     */
    private void ensureEpisodeGridFocusListener() {
        if (mEpisodeGridFocusListener != null) return;
        ViewTreeObserver observer = mBinding.episodeGrid.getViewTreeObserver();
        if (!observer.isAlive()) return;
        mEpisodeGridFocusListener = () -> {
            int target = mEpisodeGridFocusTarget;
            if (target < 0 || isFinishing() || isDestroyed() || isFullscreen()) {
                cancelPendingEpisodeGridFocus();
                return;
            }
            if (isFocusInside(mBinding.episodeGrid)) {
                cancelPendingEpisodeGridFocus();
                return;
            }
            // 焦点已经在任意控件上，说明用户或系统已经安排好焦点：交还控制权，
            // 绝不把它从预览框或别的行拽回选集。
            if (getCurrentFocus() != null) {
                cancelPendingEpisodeGridFocus();
                return;
            }
            if (++mEpisodeGridFocusAttempts > EPISODE_GRID_FOCUS_MAX_ATTEMPTS) {
                cancelPendingEpisodeGridFocus();
                return;
            }
            focusEpisodeGridPosition(target);
        };
        observer.addOnGlobalLayoutListener(mEpisodeGridFocusListener);
    }

    private void cancelPendingEpisodeGridFocus() {
        mEpisodeGridFocusTarget = -1;
        mEpisodeGridFocusAttempts = 0;
        if (mEpisodeGridFocusListener == null) return;
        ViewTreeObserver observer = mBinding.episodeGrid.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnGlobalLayoutListener(mEpisodeGridFocusListener);
        mEpisodeGridFocusListener = null;
    }

    @Override
    public void onRevSort() {
        mHistory.setRevSort(!mHistory.isRevSort());
        reverseEpisode(false);
    }

    @Override
    public void onRevPlay(TextView view) {
        mHistory.setRevPlay(!mHistory.isRevPlay());
        view.setText(mHistory.getRevPlayText());
        Notify.show(mHistory.getRevPlayHint());
    }

    @Override
    public void onSegmentClick(int position) {
        selectEpisodeSegment(position, false);
    }

    @Override
    public void onSegmentFocus(int position) {
        selectEpisodeSegment(position, false);
    }

    private void selectEpisodeSegment(int position, boolean requestEpisodeFocus) {
        if (position <= 1) return;
        // 分段位与内容都没变时必须是纯 no-op：selectEpisodeSegmentPosition 里的
        // BaseGridView.setSelectedPosition / scrollToPosition 会再触发一次布局与选中回调，
        // 布局里派发的 selectEpisodeSegment(position) 又会回到这里，形成持续自激循环
        // （实测约 20Hz，日志里 onSegmentFocus / onChildViewHolderSelected /
        // FlagSelectionListener 三路交替），把分段行刚被左右键移动的选中位冲回原分段。
        if (!requestEpisodeFocus && position == mBinding.array.getSelectedPosition() && isSegmentContentDisplayed(position)) return;
        selectEpisodeSegmentPosition(position);
        showEpisodeSegment(position);
        if (requestEpisodeFocus) scrollToEpisode(getSelectedEpisodePosition(mEpisodeAdapter.getItems()), true);
    }

    // 该分段位置对应的集数是否已经在选集适配器里展示
    private boolean isSegmentContentDisplayed(int position) {
        if (mArrayAdapter == null || getFlag() == null) return false;
        List<Episode> episodes = getFlag().getEpisodes();
        if (episodes.isEmpty()) return false;
        int start = mArrayAdapter.getStart(position);
        if (start < 0 || start >= episodes.size()) return false;
        int end = Math.min(start + getEpisodeSegmentSize(episodes.size()), episodes.size());
        return isSegmentDisplayed(episodes.subList(start, end));
    }

    private void selectEpisodeSegmentPosition(int position) {
        if (position <= 1 || position >= mArrayAdapter.getItemCount()) return;
        // 用户正在分段行上移动时，焦点位就是权威选中位；此时不要再被线路/选集重建回调
        // 默认段位拽回去，否则刚按下的左右键会在下一帧被 BaseGridView 的
        // focusToViewInLayout 按选中位重新回焦，表现为「分段按钮左右不动」。
        int focused = focusedArrayPosition();
        if (focused >= 0 && focused != position && isFocusInside(mBinding.array)) return;
        mArrayAdapter.setSelectedPosition(position);
        mBinding.array.setSelectedPosition(position);
        mBinding.array.scrollToPosition(position);
    }

    private void showEpisodeSegment(int position) {
        List<Episode> episodes = getFlag().getEpisodes();
        if (episodes.isEmpty()) return;
        int start = mArrayAdapter.getStart(position);
        int end = Math.min(start + getEpisodeSegmentSize(episodes.size()), episodes.size());
        int selectedPosition = getSelectedEpisodePosition(episodes);
        int positionInSegment = selectedPosition >= start && selectedPosition < end ? selectedPosition - start : 0;
        List<Episode> items = episodes.subList(start, end);
        // 分段内容没变时绝不能再 addAll：分段行在布局期间会被 BaseGridView 的
        // focusToViewInLayout 反复回焦，触发 onSegmentFocus -> selectEpisodeSegment ->
        // showEpisodeSegment -> addAll(notifyDataSetChanged) -> 再次布局，形成自激循环
        // （实测约 20Hz，且 flag 网格随之重排会再经 FlagSelectionListener 触发一次
        // onItemClick(Flag) -> setEpisodeAdapter -> selectEpisodeSegmentPosition）。
        // 循环里刚用左右键移动的选中位会在 25~35ms 内被弹回原分段，
        // 表现为「切线路后分段按钮左右选不到」。内容一致就直接返回，从源头断开循环。
        if (isSegmentDisplayed(items)) return;
        mEpisodeAdapter.addAll(items);
        mEpisodeGridAdapter.addAll(items);
        scrollToEpisode(positionInSegment);
    }

    /**
     * 当前选集适配器是否已经在展示同一段集数（按首尾集的同一实例比较：
     * 这些 Episode 都是同一 Flag 里 subList 出来的对象，倒序 / 换线路 / 换详情都会让首尾不同）。
     */
    private boolean isSegmentDisplayed(List<Episode> items) {
        if (items.isEmpty()) return false;
        List<Episode> shown = mEpisodeAdapter.getItems();
        if (shown == null || shown.size() != items.size()) return false;
        return shown.get(0) == items.get(0) && shown.get(shown.size() - 1) == items.get(items.size() - 1);
    }

    private boolean isPictureEpisode(Episode item) {
        return item != null && PictureUtil.isPictureUrl(item.getUrl());
    }

    private boolean shouldEnterFullscreen(Episode item) {
        if (isPictureEpisode(item)) return false;
        boolean enter = !isFullscreen() && isPlayingContent(item);
        if (enter) enterFullscreen();
        return enter;
    }

    private void enterFullscreen() {
        mFocus1 = getCurrentFocus();
        mBinding.video.requestFocus();
        mBinding.video.setForeground(null);
        mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        if (mFlagAdapter != null) mBinding.flag.setSelectedPosition(mFlagAdapter.getPosition());
        mKeyDown.setFull(true);
        setFullscreen(true);
        mFocus2 = null;
    }

    private void exitFullscreen() {
        cancelKeySeek();
        if (mAudioStageVisible) {
            mBinding.video.setForeground(null);
            mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        } else {
            mBinding.video.setForeground(ResUtil.getDrawable(R.drawable.selector_video));
            mBinding.video.setLayoutParams(mFrameParams);
        }
        restoreEmbeddedVideoLayoutAfterFullscreen();
        getFocus1().requestFocus();
        mKeyDown.setFull(false);
        setFullscreen(false);
        mFocus2 = null;
        hideInfo();
    }

    private void restoreEmbeddedVideoLayoutAfterFullscreen() {
        mBinding.video.forceLayout();
        mBinding.video.requestLayout();
        mBinding.exo.forceLayout();
        mBinding.exo.requestLayout();
        mBinding.scroll.forceLayout();
        mBinding.scroll.requestLayout();
        mBinding.progressLayout.requestLayout();
        mBinding.video.post(() -> {
            mBinding.video.setLayoutParams(mFrameParams);
            mBinding.video.requestLayout();
            mBinding.exo.requestLayout();
            mBinding.scroll.requestLayout();
        });
        mBinding.progressLayout.postDelayed(() -> {
            mBinding.video.setLayoutParams(mFrameParams);
            mBinding.video.requestLayout();
            mBinding.exo.requestLayout();
            mBinding.scroll.requestLayout();
        }, 180);
    }

    private void onContent() {
        if (mBinding.content.getTag() == null) return;
        ContentDialog.create().content(mBinding.content.getTag().toString()).show(this);
    }

    private void onSearch() {
        String keyword = mBinding.name.getText().toString();
        if (TextUtils.isEmpty(keyword)) return;
        initSearch(keyword, false);
    }

    private void onGlobalSearch() {
        String keyword = mBinding.name.getText().toString().trim();
        if (TextUtils.isEmpty(keyword)) keyword = getName();
        if (TextUtils.isEmpty(keyword)) return;
        SearchActivity.start(this, keyword);
    }

    private void onShortDisplay() {
        Setting.putCompactEpisodeTitle(!Setting.isCompactEpisodeTitle());
        setShortDisplay();
        refreshEpisodeTitles();
    }

    private void setShortDisplay() {
        mBinding.shortDisplay.setSelected(Setting.isCompactEpisodeTitle());
    }

    private void onCodecCapability() {
        CodecCapabilityDialog.show(this, player());
        hideControl();
    }

    private void onSetting() {
        ControlDialog.create().parent(mBinding).history(mHistory).parse(isUseParse()).player(player()).show(this);
    }

    /**
     * 播放设置面板：全屏且控制栏显示时按菜单键、或控制栏里的「设置」按钮进来，
     * 用半透明对话框加载设置页内容，不再跳 Activity；关掉后继续播放。
     */
    private void onPlaybackSetting() {
        boolean wasPlaying = service() != null && player() != null && player().isPlaying();
        int scaleBefore = PlayerSetting.getScale();
        boolean[] displayBefore = PlayerSetting.getDisplayChecked();
        int badgeBefore = PlayerSetting.getMediaBadgeChoice();
        String buttonsBefore = PlayerButtonSetting.signature();
        boolean shown = PlaybackSettingDialog.show(this, () -> {
            if (isFinishing() || isDestroyed()) return;
            applyPanelSettings(scaleBefore, displayBefore, badgeBefore, buttonsBefore);
            if (wasPlaying && service() != null && player() != null && !player().isPlaying()) player().play();
        });
        if (!shown) return;
        // 面板期间停掉控制栏自动隐藏：否则 3 秒后控制栏被置 GONE，关面板后遥控没有落点。
        App.removeCallbacks(mR1);
        // 记下进面板前的焦点，关面板后由 onWindowFocusChanged 还给控制栏原来的按钮。
        mDialogReturnFocus = mBinding.control.getRoot().findFocus();
        // 面板铺满播放画面：确认面板真的打开了，才把播放暂停。
        if (wasPlaying && player() != null) player().pause();
    }

    /**
     * 面板关掉后把面板里改动过、且当前实例能立刻吃到的设置补上：
     * 画面比例直接重设；屏显（时间/网速/媒体徽标/角位/诊断）重开一次 OSD 循环读取新值。
     * 内核、渲染、缓冲这类需要重建播放器的设置不在这里强行生效，等下次加载。
     */
    private void applyPanelSettings(int scaleBefore, boolean[] displayBefore, int badgeBefore, String buttonsBefore) {
        if (service() == null || player() == null) return;
        int scale = PlayerSetting.getScale();
        if (scale != scaleBefore) {
            applyResizeMode(scale);
            mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
        }
        // 屏显开关/媒体徽标角位真的改过才重开 OSD 循环，避免只是打开面板看一眼也打断屏显。
        if (badgeBefore != PlayerSetting.getMediaBadgeChoice()
                || !java.util.Arrays.equals(displayBefore, PlayerSetting.getDisplayChecked())) {
            onDisplayChanged();
        }
        // 播放器按钮配置（显示/隐藏、排序）改过就重排控制栏，不用等下次进播放页。
        if (mActionButtons != null && !buttonsBefore.equals(PlayerButtonSetting.signature())) {
            refreshActionButtonsAfterPanel();
        }
    }

    private void onCast() {
        if (mHistory == null || TextUtils.isEmpty(mHistory.getVodId()) || service() == null || player().isEmpty() || TextUtils.isEmpty(player().getUrl())) {
            Notify.show(R.string.cast_not_ready);
            return;
        }
        CastVideo video = new CastVideo(Objects.toString(mBinding.widget.title.getText(), ""), player().getUrl(), player().getPosition(), player().getHeaders());
        // webhome_inline 的 VOD 只在发送端内存里，远端拿 history 必然 not found；
        // 改写成自包含的 push_agent 推送串（真实地址 + 请求头）后再发。
        CastDialog.create().history(SiteApi.castHistory(mHistory, player().getUrl(), player().getHeaders(), video.name()), video.name()).video(video).fm(true).show(this);
    }

    private void onTimer() {
        TimerDialog.create().show(this);
    }

    private void onKeep() {
        Keep keep = Keep.find(getHistoryKey());
        // 详情回调（setDetail -> checkHistory）之前 mHistory 还是 null，此时新增收藏会拿空历史当对象用。
        // 取消收藏只依赖 key，与详情是否就绪无关，因此只挡新增这一支。
        if (keep == null && !isKeepReady()) {
            Notify.show(R.string.keep_not_ready);
            return;
        }
        Notify.show(keep != null ? R.string.keep_del : R.string.keep_add);
        if (keep != null) keep.delete();
        else createKeep();
        checkKeepImg();
    }

    private void onVideo() {
        if (isFullscreen()) return;
        if (isComicCoverMode()) {
            // 封面形态：确认键只做「回阅读器」；拉起失败也不退回图集（这时候没有图集可看）
            reopenComicReader();
            return;
        }
        if (isPictureMode()) {
            openPictureFullscreen();
            return;
        }
        if (isNovelPreviewMode()) {
            openNovelFullscreen();
            return;
        }
        // 手动播放模式（关闭「点播自动播放」）：播放器上的确认键一次完成「全屏 + 起播」，
        // 与详情页“继续播放”按钮的语义一致 —— 用户不必先全屏、再按一次 OK 才看到画面。
        // 自动播放开启时保持原行为：只进全屏，起播由播放器自身负责。
        if (isManualPlaybackMode()) {
            mExplicitPlaybackRequest = true;
            mManualPlaybackStarted = true;
            updateVideoCover();
        }
        enterFullscreen();
        if (isManualPlaybackMode() && player() != null) {
            if (player().isEmpty()) onRefresh();
            else if (!player().isPlaying()) onPlay();
        }
    }

    private void onChange() {
        checkSearch(true);
    }

    private void onFullscreen() {
        boolean exit = isFullscreen();
        if (exit) exitFullscreen();
        else enterFullscreen();
        showControl(exit ? mBinding.control.action.fullscreen : mBinding.control.action.player);
    }

    private void onEpisodes() {
        if (mFlagAdapter.getItemCount() == 0 || mEpisodeAdapter.getItemCount() < 2) return;
        hideControl();
        Flag flag = getFlag();
        boolean tmdbCard = flag != null && EpisodeDisplayPolicy.shouldUseTmdbEpisodeCards(isTmdbSourceEnabled(), flag.getEpisodes());
        EpisodeListDialog.create().flags(mFlagAdapter.getItems()).tmdbCard(tmdbCard)
                .fallbackStill(getEpisodeFallbackStillUrl())
                .seasons(getEpisodeDialogSeasons(), getEpisodeDialogSeasonCounts()).show(this);
    }

    /**
     * 全屏菜单键=下一集：与底栏「下一集」按钮、片尾自动续播共用 checkNext()，
     * 倒序播放时由 checkNext() 自动改取上一集。无详情/无分集时静默忽略，
     * 避免 getFlag() 为空或空分集被当成真实剧集切走。
     */
    private void onMenuNextEpisode() {
        Flag flag = getFlag();
        if (flag == null || flag.getEpisodes().isEmpty()) return;
        checkNext();
    }

    private java.util.List<Integer> getEpisodeDialogSeasons() {
        return new java.util.ArrayList<>(getEpisodeDialogSeasonCounts().keySet());
    }

    private java.util.Map<Integer, Integer> getEpisodeDialogSeasonCounts() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return java.util.Map.of();
        return mTmdbUIAdapter.getSeasonEpisodeCounts();
    }

    private void onRepeat() {
        invalidateShortDramaQueue("repeat");
        player().setRepeatOne(!player().isRepeatOne());
        mBinding.control.action.repeat.setSelected(player().isRepeatOne());
    }

    private void onMultiThreadProxy() {
        MultiThreadProxyDialog.show(this, player().getUrl(), this::onMultiThreadProxySaved);
    }

    private void onMultiThreadProxySaved(boolean applyNow) {
        invalidateShortDramaQueue("multi-thread-proxy");
        setPlayParamsState();
        if (applyNow && player() != null && !player().isEmpty()) player().reloadCurrentMediaItem();
    }

    private void onPlayParams() {
        if (mOsd == null) return;
        boolean visible = !mOsd.isDiagnosticsVisible();
        PlayerSetting.putOsdDiagnostics(visible);
        mOsd.setDiagnosticsVisible(visible);
        setPlayParamsState();
        hideControl();
    }

    private void onPanDiagnostic() {
        if (!canRunPanDiagnostic()) return;
        mDialogReturnFocus = mBinding.control.action.panDiagnostic;
        App.removeCallbacks(mR1);
        PanNetworkDiagnosticDialog.show(this, player());
    }

    private void setPlayParamsState() {
        mBinding.control.action.playParams.setSelected(mOsd != null && mOsd.isDiagnosticsVisible());
        mBinding.control.action.multiThreadProxy.setSelected(MultiThreadProxySetting.get().enabled());
    }

    @Override
    public void onRepeatModeChanged(int repeatMode) {
        mBinding.control.action.repeat.setSelected(player().isRepeatOne());
    }

    private void checkNext() {
        if (!advancePreparedNext(false)) moveEpisode(true, true, true);
    }

    private boolean advancePreparedNext(boolean autoTriggered) {
        if (mVodEpisodeQueue.hasExplicitRequest()) return true;
        var target = nextEpisodePreloadTarget();
        if (target == null) return false;
        var owner = player();
        if (owner == null) return false;
        if (owner.isExo() && mHistory != null && com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()) {
            if (autoTriggered && !com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay()) return false;
            Episode offsetNext = getAdjacentEpisode(true);
            if (offsetNext != null) {
                long offsetStart = Math.max(0L, effectiveNextEpisodeOpeningMs());
                if (advanceOffsetPreloadedNext(target, owner, offsetNext, offsetStart)) return true;
                if (offsetStart > 0 && advanceOffsetPreloadedNext(target, owner, offsetNext, 0L)) return true;
            }
        }
        boolean mpvOffsetAdvance = owner != null && owner.isMpv() && com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()
                && (!autoTriggered || com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay());
        if (!canCommitVodEpisodeQueue(target) && !mpvOffsetAdvance) return false;
        Episode next = getAdjacentEpisode(true);
        if (next == null) return false;
        var metadata = buildMetadata().buildUpon().setSubtitle(next.getName()).build();
        long mpvStartMs = owner.isMpv() ? Math.max(0L, effectiveNextEpisodeOpeningMs()) : 0L;
        if (owner.isExo() && mHistory != null) {
            long startMs = NextEpisodePreload.offsetStartMs(mHistory.getOpening(), nativePlayerDuration(owner));
            if (advanceOffsetPreloadedNext(target, owner, next, startMs)) return true;
        }
        if (canCommitVodEpisodeQueue(target) && mVodEpisodeQueue.advanceExplicit(owner, target, null, metadata)) return true;
        long now = android.os.SystemClock.elapsedRealtime();
        var draft = mNextEpisodePreload.takePlaylistResult(owner.getPlayer(), target, now);
        if (draft != null) {
            try {
                if (mVodEpisodeQueue.advanceExplicit(owner, target, draft, metadata, mpvStartMs)) return true;
                mNextEpisodePreload.restoreUnconsumedPrepared(owner.getPlayer(), target, draft);
                return false;
            } finally { draft.closeUnused(); }
        }
        if (!owner.isMpv()) return false;
        var raw = mNextEpisodePreload.takeRawPrepared(owner.getPlayer(), target, now);
        if (mVodEpisodeQueue.projectExplicitMpv(owner, target, raw, metadata, mpvStartMs, () -> checkNext(true))) return true;
        mNextEpisodePreload.restoreUnconsumedRaw(owner.getPlayer(), target, raw);
        return false;
    }

    private void checkNext(boolean notify) {
        moveEpisode(true, notify, false);
    }

    /** @return 是否真的切走了。末集/倒序首集切不动，调用方据此决定要不要提示「进入下一集」。 */
    private boolean advanceEpisode(boolean notify) {
        if (advancePreparedNext(true)) return true;
        return mHistory.isRevPlay() ? onPrev(notify) : onNext(notify);
    }

    private void checkPrev() {
        moveEpisode(false, true, true);
    }

    private void moveEpisode(boolean next, boolean notify, boolean manualStart) {
        cancelKeySeek();
        Episode item = getAdjacentEpisode(next);
        if (item == null) return;
        if (!item.isSelected()) {
            if (manualStart) onItemClick(item);
            else selectEpisode(item, true, false);
        } else if (notify) {
            int offset = VodPlaybackController.episodeOffset(next, mHistory != null && mHistory.isRevPlay());
            Notify.show(offset > 0 ? R.string.error_play_next : R.string.error_play_prev);
        }
    }

    private Episode getAdjacentEpisode(boolean next) {
        return getAdjacentEpisode(VodPlaybackController.episodeOffset(next, mHistory != null && mHistory.isRevPlay()));
    }

    private boolean onNext(boolean notify) {
        cancelKeySeek();
        Episode item = getAdjacentEpisode(1);
        if (item != null && !item.isSelected()) { selectEpisode(item, true, false); return true; }
        if (notify) Notify.show(mHistory.isRevPlay() ? R.string.error_play_prev : R.string.error_play_next);
        return false;
    }

    private boolean onPrev(boolean notify) {
        cancelKeySeek();
        Episode item = getAdjacentEpisode(-1);
        if (item != null && !item.isSelected()) { selectEpisode(item, true, false); return true; }
        if (notify) Notify.show(mHistory.isRevPlay() ? R.string.error_play_next : R.string.error_play_prev);
        return false;
    }

    private List<Episode> getNavigationEpisodes() {
        Flag flag = getFlag();
        return VodPlaybackController.navigationEpisodes(mEpisodeAdapter.getItems(),
                flag == null ? null : flag.getEpisodes(), mAudioStageVisible);
    }

    private Episode getAdjacentEpisode(int offset) {
        return VodPlaybackController.relativeEpisode(getNavigationEpisodes(), offset);
    }

    private boolean hasAdjacentEpisode(int offset) {
        List<Episode> items = getNavigationEpisodes();
        if (items.isEmpty()) return false;
        int position = VodPlaybackController.selectedEpisodePosition(items) + offset;
        return position >= 0 && position < items.size();
    }

    private void onScale() {
        showResizeModeDialog(getScale(), this::setScale);
    }

    public void onScale(int tag) {
        setScale(tag);
    }

    private void rotate(boolean clockwise) {
        int current = getVideoRotation();
        int next = clockwise ? (current + 90) % 360 : (current - 90 + 360) % 360;
        setVideoRotation(next);
        mBinding.control.action.rotate.setText(rotateLabels[next / 90]);
    }

    private void onRotate() {
        onRotateAdd();
    }

    private void onRotateAdd() {
        rotate(true);
    }

    private void onRotateSub() {
        rotate(false);
    }

    private boolean onRotateReset() {
        setVideoRotation(0);
        mBinding.control.action.rotate.setText(getString(R.string.play_rotate));
        return true;
    }

    private void onLut() {
        mBinding.lutQuick.toggle(player(), mBinding.exo, this::onLutChanged, new com.fongmi.android.tv.ui.custom.LutQuickPanel.ImportCallback() {
            @Override
            public void onImportLut() {
                onLutImport();
            }

            @Override
            public void onSelectLutDir() {
                onLutDir();
            }
        });
        focusLutQuickIfVisible();
    }

    private void focusLutQuickIfVisible() {
        mBinding.lutQuick.post(this::focusLutQuickContent);
        mBinding.lutQuick.postDelayed(this::focusLutQuickContent, 220);
        mBinding.lutQuick.postDelayed(this::focusLutQuickContent, 420);
    }

    private boolean focusLutQuickContent() {
        if (!isVisible(mBinding.lutQuick)) return false;
        View focus = getCurrentFocus();
        RecyclerView recycler = findRecyclerView(mBinding.lutQuick);
        if (focus != null && isChildOf(mBinding.lutQuick, focus) && focus != recycler) return true;
        if (mBinding.lutQuick.focusSelectedEntry()) return true;
        if (focusRecyclerItem(recycler)) return true;
        return focusFirstChild(mBinding.lutQuick);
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
        if (view.isFocusable() && view.requestFocus()) return true;
        return false;
    }

    private boolean isChildOf(ViewGroup parent, View child) {
        for (View view = child; view != null; ) {
            if (view == parent) return true;
            if (!(view.getParent() instanceof View next)) return false;
            view = next;
        }
        return false;
    }

    public void onLutImport() {
        if (!LutStore.hasUserDir()) {
            pendingLutImport = true;
            chooseLutDir();
            return;
        }
        chooseLutFile();
    }

    public void onLutDir() {
        pendingLutImport = false;
        chooseLutDir();
    }


    private void chooseLutFile() {
        FileChooser.from(mLutFile).show("*/*", new String[]{"application/octet-stream", "text/*", "image/*", "*/*"});
    }

    private void chooseLutDir() {
        FileChooser.from(mLutDir).showDirectory();
    }

    private void onSpeed() {
        PlaybackSpeedDialog.show(this, player().getSpeed(), speed -> {
            if (!isServiceReady() || !isOwner() || player().isEmpty()) return;
            mBinding.control.action.speed.setText(player().setSpeed(speed));
            saveUserSpeed();
            setR1Callback();
        });
    }

    private void onSpeedAdd() {
        mBinding.control.action.speed.setText(player().addSpeed(0.25f));
        saveUserSpeed();
        setR1Callback();
    }

    private void onSpeedSub() {
        mBinding.control.action.speed.setText(player().subSpeed(0.25f));
        saveUserSpeed();
        setR1Callback();
    }

    private boolean onSpeedLong() {
        mBinding.control.action.speed.setText(player().toggleSpeed(getPlaybackSpeed()));
        saveUserSpeed();
        setR1Callback();
        return true;
    }

    private void saveUserSpeed() {
        mHistory.setUserSpeed(player().getSpeed());
    }

    @Override
    public void onReset() {
        if (isReplay()) onReplay();
        else onRefresh();
    }

    private void onReplay() {
        cancelKeySeek();
        mHistory.setPosition(C.TIME_UNSET);
        if (player().isEmpty()) onRefresh();
        else player().setMediaItem();
    }

    private void onRefresh() {
        onRefresh(true);
    }

    private void onRefresh(boolean savePrevious) {
        if (SpiderDebug.isEnabled()) SpiderDebug.log("video-flow", "onRefresh caller=%s savePrevious=%b key=%s flag=%s episode=%s",
                callerOf("onRefresh"), savePrevious, getKey(),
                getFlag() == null ? null : getFlag().getFlag(),
                getEpisode() == null ? null : briefForLog(getEpisode().getUrl()));
        if (sameTargetRequestInFlight(getEpisode(), "onRefresh")) return;
        if (!getPlayId().isEmpty()) {
            mPendingExplicitEpisodeHistoryMatch = false;
            showMissingEpisodeError(R.string.error_episode_not_found);
            return;
        }
        cancelKeySeek();
        if (mDeferFlagSwitchPlayback) {
            mDeferFlagSwitchPlayback = false;
            if (mViewModel != null) mViewModel.cancelPlayerContent();
            invalidatePlayerContent();
            return;
        }
        mVodEpisodeQueue.cancel();
        Flag targetFlag = mFlagAdapter.getItemCount() == 0 ? null : getFlag();
        Episode targetEpisode = targetFlag == null || mEpisodeAdapter.getItemCount() == 0 ? null : getEpisode();
        var prepared = targetEpisode == null || player() == null || isOriginSession() ? null : mNextEpisodePreload.takePrepared(
                player().getPlayer(), getHistoryKey(), getKey(), targetFlag.getFlag(),
                getEpisodePlayFlag(targetFlag, targetEpisode), targetEpisode.getUrl());
        if (savePrevious) saveHistory();
        invalidateShortDramaQueue("refresh");
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        subtitlePlaybackSession.stop(this);
        player().stop();
        player().clear();
        mClock.setCallback(null);
        updateVideoCover();
        clearLyrics();
        clearKaraokeState();
        if (mFlagAdapter.getItemCount() == 0 || mEpisodeAdapter.getItemCount() == 0) {
            mPendingExplicitEpisodeHistoryMatch = false;
            return;
        }
        Flag flag = getFlag();
        Episode episode = getEpisode();
        if (flag != null && episode != null) getPlayer(flag, episode, flag == targetFlag && episode == targetEpisode ? prepared : null);
    }

    private boolean onResetToggle() {
        Setting.putReset(Math.abs(Setting.getReset() - 1));
        mBinding.control.action.reset.setText(ResUtil.getStringArray(R.array.select_reset)[Setting.getReset()]);
        return true;
    }

    private void onOpening() {
        long position = player().getPosition();
        long duration = player().getDuration();
        if (player().canSetOpening(position, duration)) setOpening(position);
    }

    private void onOpeningAdd() {
        setOpening(Math.max(0, Math.max(0, mHistory.getOpening()) + 1000));
    }

    private void onOpeningSub() {
        setOpening(Math.max(0, Math.max(0, mHistory.getOpening()) - 1000));
    }

    private boolean onOpeningReset() {
        // 长按清空是「这里不要有值」，别紧接着又把探测值渲染上去，看起来像没清掉
        mIntroSkipPlayback.suppressDetected(true);
        setOpening(0);
        return true;
    }

    private void setOpening(long opening) {
        mHistory.setOpening(opening);
        setOpeningEndingText();
        syncHistory();
    }

    /**
     * 刷新片头/片尾按钮文案。手设值优先，其次显示自动探测值（带 ~ 前缀区分，不落库）。
     */
    private void setOpeningEndingText() {
        if (mBinding == null || mHistory == null) return;
        mBinding.control.action.opening.setText(openingLabel());
        mBinding.control.action.ending.setText(endingLabel());
        // 屏显左下角的总时长跟着扣掉手设的片尾；没设/不匹配时这里传 0，照真实片长显示。
        if (mOsd != null) mOsd.setEnding(mHistory.getEnding());
    }

    private String openingLabel() {
        if (mHistory.getOpening() > 0) return Util.timeMs(mHistory.getOpening());
        long detected = detectedIntroSkipValue(true);
        return detected > 0 ? getString(R.string.intro_skip_detected_value, Util.timeMs(detected)) : getString(R.string.play_op);
    }

    private String endingLabel() {
        if (mHistory.getEnding() > 0) return Util.timeMs(mHistory.getEnding());
        long detected = detectedIntroSkipValue(false);
        return detected > 0 ? getString(R.string.intro_skip_detected_value, Util.timeMs(detected)) : getString(R.string.play_ed);
    }

    /** 关掉自动跳过时不显示探测值——那种情况下这个数字不会导致任何动作，显示出来是误导。 */
    private long detectedIntroSkipValue(boolean opening) {
        // isReleased 必查：服务已 release 但 Activity 还握着 mService 的窗口里，
        // PlayerManager.getDuration() 会直接对空的 player 取值抛 NPE
        if (!Setting.isIntroSkipEnabled() || player() == null || player().isReleased()) return -1;
        return opening ? mIntroSkipPlayback.getDetectedOpeningMs() : mIntroSkipPlayback.getDetectedEndingMs(player().getDuration());
    }

    private void onEnding() {
        long position = player().getPosition();
        long duration = player().getDuration();
        if (player().canSetEnding(position, duration)) setEnding(duration - position);
    }

    private void onEndingAdd() {
        setEnding(Math.max(0, Math.max(0, mHistory.getEnding()) + 1000));
    }

    private void onEndingSub() {
        setEnding(Math.max(0, Math.max(0, mHistory.getEnding()) - 1000));
    }

    private boolean onEndingReset() {
        mIntroSkipPlayback.suppressDetected(false);
        setEnding(0);
        return true;
    }

    private void setEnding(long ending) {
        mHistory.setEnding(ending);
        setOpeningEndingText();
        syncHistory();
    }

    private void onPlayerKernel() {
        invalidateShortDramaQueue("kernel");
        if (playerKernelSwitchRefreshing) return;
        PlayerKernelDialog.show(this, player().getPlayerType(), this::switchPlayerKernel, this::onExternalPlayer);
    }

    private void onExternalPlayer() {
        // 外调播放器按后缀识别格式；从 SMB 代理 token 换回同 token 的真实文件后缀地址，
        // 避免 AVI/WMV 被当成 MP4 或打不开。
        String externalUrl = isSmbSource()
                ? com.fongmi.android.tv.smb.SmbPlaybackProxy.externalUrl(player().getUrl())
                : player().getUrl();
        PlayerHelper.choose(this, externalUrl, player().getHeaders(), player().isVod(), player().getPosition(), mBinding.widget.title.getText());
        setRedirect(true);
    }

    private void switchPlayerKernel(int type) {
        cancelKeySeek();
        if (refreshAndSwitchPlayerKernel(type)) return;
        mClock.setCallback(null);
        clearLyrics();
        player().switchPlayer(type);
        setPlayerKernel();
        setDecode();
        rememberPlayerKernel(kernelFlag(), type);
    }

    private boolean onPlayerKernelLong() {
        onPlayerKernel();
        return true;
    }

    private boolean refreshAndSwitchPlayerKernel(int type) {
        if (playerKernelSwitchRefreshing) return true;
        Flag currentFlag = getFlag();
        Episode currentEpisode = getEpisode();
        if (currentFlag == null || currentEpisode == null || TextUtils.isEmpty(currentFlag.getFlag()) || TextUtils.isEmpty(currentEpisode.getUrl())) return false;
        int nextType = PlayerSetting.sanitizePlayer(type);
        long position = Math.max(0, player().getPosition());
        float speed = player().getSpeed();
        boolean repeat = player().isRepeatOne();
        String key = getKey();
        String flag = currentFlag.getFlag();
        String episode = currentEpisode.getUrl();
        MediaMetadata metadata = buildMetadata();
        int requestId = ++playerKernelSwitchRequestId;
        int generation = beginPlayerContentSwitch(requestId, key, flag, episode);
        invalidateAutoDanmaku();
        playerKernelSwitchRefreshing = true;
        mClock.setCallback(null);
        clearLyrics();
        SpiderDebug.log("video-flow", "switch player refresh start type=%d key=%s flag=%s episode=%s", nextType, key, flag, episode);
        Task.execute(() -> {
            try {
                Result result = SiteApi.playerContent(key, flag, episode, nextType);
                App.post(() -> switchPlayerKernelWithResult(requestId, generation, key, flag, episode, nextType, result, position, speed, repeat, metadata));
            } catch (Throwable e) {
                App.post(() -> {
                    if (!isCurrentPlayerContentRequest(requestId, generation, key, flag, episode)) return;
                    playerKernelSwitchRefreshing = false;
                    setPlayerKernel();
                    setDecode();
                    Notify.show(e.getMessage());
                });
            }
        });
        return true;
    }

    private void switchPlayerKernelWithResult(int requestId, int generation, String key, String flag, String episode,
                                              int type, Result result, long position, float speed, boolean repeat, MediaMetadata metadata) {
        if (requestId != playerKernelSwitchRequestId
                || !isCurrentPlayerContentRequest(requestId, generation, key, flag, episode)) return;
        playerKernelSwitchRefreshing = false;
        if (!canApplyPlayerContentRequest(requestId, generation, key, flag, episode)) return;
        if (result == null || result.hasMsg() || result.getRealUrl().isEmpty()) {
            Notify.show(result != null && result.hasMsg() ? result.getMsg() : getString(R.string.error_play_url));
        } else {
            cancelKeySeek();
            PlayerManager danmakuManager = player();
            String beforeTrace = danmakuManager.getPlaybackTraceId();
            player().switchPlayer(type, result, activePlaybackKey(), metadata, isUseParse(), position, speed, repeat);
            rememberPlayerKernel(flag, type);
            searchAutoDanmaku(result, danmakuManager, beforeTrace);
        }
        setPlayerKernel();
        setDecode();
    }

    private void onDecode() {
        invalidateShortDramaQueue("decode");
        cancelKeySeek();
        mClock.setCallback(null);
        player().toggleDecode();
        setDecode();
    }

    private void onTrack(View view) {
        TrackDialog.create().type(Integer.parseInt(view.getTag().toString())).player(player()).search(this::showSubtitleSearch).show(this);
        hideControl();
    }

    private void onTrack(int type) {
        TrackDialog.create().type(type).player(player()).search(this::showSubtitleSearch).show(this);
        hideControl();
    }

    private void onTitle() {
        TitleDialog.create().player(player()).show(this);
        hideControl();
    }

    private void onDanmaku() {
        DanmakuDialog.create().onManualSelection(this::invalidateAutoDanmaku).player(player()).identity(getKey(), getId(), mHistory == null ? "" : mHistory.getVodName(), getDanmakuEpisodeName()).tmdb(danmakuTmdbId(), danmakuTmdbSeasonNumber()).show(this);
        hideControl();
    }

    private void onAdFeedback() {
        if (player() == null || TextUtils.isEmpty(player().getUrl())) {
            Notify.show(R.string.ad_feedback_no_url);
            return;
        }
        if (!isAdFeedbackEnabled()) {
            Notify.show(R.string.ad_feedback_ai_disabled);
            return;
        }
        hideControl();
        submitAdFeedback();
    }

    /** 是否显示「有广告」动作按钮：功能本身可用，且没有被播放器按钮配置隐藏。 */
    private boolean isAdFeedbackActionVisible() {
        return isAdFeedbackEnabled() && PlayerButtonSetting.isVisible(PlayerButtonSetting.AD_FEEDBACK);
    }

    private boolean isAdFeedbackEnabled() {
        // 功能开关 + 仅支持解析的格式(HLS/m3u8)才可反馈,因为去广分析依赖切片列表
        return Setting.isAiConfigReady() && Setting.isAdblock() && Setting.isAiAdDetection() && isAdFeedbackSupportedFormat();
    }

    private boolean isAdFeedbackSupportedFormat() {
        if (player() == null) return false;
        String url = player().getUrl();
        if (TextUtils.isEmpty(url)) return false;
        return PlaybackResourceClassifier.isHlsUrl(url);
    }

    private void setAdFeedbackVisible() {
        mBinding.control.action.adFeedback.setVisibility(isAdFeedbackActionVisible() ? View.VISIBLE : View.GONE);
        applyActionButtonVisibility();
    }

    private void submitAdFeedback() {
        AdDetectionRequest request = buildAdDetectionRequest();
        if (request == null) {
            Notify.show(R.string.ad_feedback_no_url);
            return;
        }
        // 记录 AI 反馈统计
        AdBlockStatsStore.recordFeedback(request.getSiteKey());

        Notify.show(R.string.ad_feedback_analyzing);
        int generation = ++mAdFeedbackGeneration;
        AiConfig config = AiConfig.objectFrom(Setting.getAiConfig());
        Task.execute(() -> {
            enrichRequestWithM3u8Evidence(request);
            AdDetectionResult result = new AiAdDetectionService(config).analyze(request);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != mAdFeedbackGeneration) return;
                onAdDetectionResult(request, result);
            });
        });
    }

    private AdDetectionRequest buildAdDetectionRequest() {
        if (player() == null || TextUtils.isEmpty(player().getUrl())) return null;
        String url = player().getUrl();
        Uri uri = Uri.parse(url);
        AdDetectionRequest request = new AdDetectionRequest();
        Site site = getSite();
        request.setSiteKey(site == null ? getKey() : site.getKey());
        request.setSiteName(site == null ? "" : site.getName());
        request.setVodName(mHistory == null ? getName() : mHistory.getVodName());
        request.setFlagName(getFlag() == null ? "" : getFlag().getFlag());
        request.setEpisodeName(getEpisode() == null ? "" : getEpisode().getName());
        request.setUrlHost(uri.getHost());
        request.setUrlPath(uri.getPath());
        return request;
    }

    private void enrichRequestWithM3u8Evidence(AdDetectionRequest request) {
        if (player() == null || TextUtils.isEmpty(player().getUrl())) return;
        String url = player().getUrl();
        if (!url.contains(".m3u8")) return;
        try {
            java.util.Map<String, String> headers = player().getHeaders();
            com.fongmi.android.tv.bean.M3u8Evidence evidence = com.fongmi.android.tv.utils.M3u8Parser.parse(url, headers);
            request.setEvidence(evidence);
        } catch (Exception e) {
            // Ignore parsing failures
        }
    }

    private void onAdDetectionResult(AdDetectionRequest request, AdDetectionResult result) {
        // 记录 AI 分析结果统计
        AdBlockStatsStore.recordAiAnalysis(result != null && !result.isError());

        if (result == null || result.isError()) {
            Notify.show(result == null ? getString(R.string.ad_feedback_failed) : result.getErrorMessage());
            return;
        }
        if (result.isEmpty()) {
            Notify.show(R.string.ad_feedback_no_ad);
            return;
        }
        com.fongmi.android.tv.ui.dialog.AdRulePreviewDialog.create(result).show(this, confirmedResult -> {
            UserAdRule rule = UserAdRule.fromAiResult(confirmedResult, request.getSiteKey());
            com.fongmi.android.tv.api.config.UserAdRuleStore.add(rule);
            Notify.show(R.string.ad_feedback_saved);
        });
    }

    private boolean onDanmakuToggle() {
        DanmakuSetting.putShow(!DanmakuSetting.isShow());
        applyDanmakuState();
        Notify.show(DanmakuSetting.isShow() ? R.string.danmaku_show_on : R.string.danmaku_show_off);
        return true;
    }

    private void applyDanmakuState() {
        boolean show = DanmakuSetting.isShow();
        if (player() != null) player().setDanmakuEnabled(show);
        mBinding.control.action.danmaku.setSelected(show);
    }

    private void onToggle() {
        cancelKeySeek();
        if (isVisible(mBinding.control.getRoot())) hideControl();
        else showControl(getFocus2());
    }

    private void showProgress() {
        logProgressVisibility("show");
        if (mAudioStageVisible) {
            hideProgress();
            hideCenter();
            hideError();
            return;
        }
        // 图集 / 正文接管画面区时没有播放器，亮圈只会留下「圈一直转、画面空着」：
        // 与手机端同一条判据，收圈交给 enterPictureMode / enterNovelPreviewMode。
        if (isPictureMode() || isNovelPreviewMode() || isComicCoverMode()) {
            hideProgress();
            hideError();
            return;
        }

        if (!canShowSeekProgress()) return;
        // seek 窗口开着时不能摘掉它的重判回调：那次 showProgress 属于 seek 自身，
        // 回调是窗口唯一的收尾路径；窗口没开时顺手清掉上一轮的残留。
        if (!mSeekProgressPending && mSeekProgressFallback != null) App.removeCallbacks(mSeekProgressFallback);
        mBinding.progress.getRoot().setVisibility(View.VISIBLE);
        App.post(mR3, 0);
        hideCenter();
        hideError();
    }

    private void hideProgress() {
        logProgressVisibility("hide");
        // 任何显式收圈都同时关闭 seek 窗口，避免窗口比圈活得更久。
        mSeekProgressPending = false;
        mSeekProgressStartedAtMs = 0;
        if (mSeekProgressFallback != null) App.removeCallbacks(mSeekProgressFallback);
        cancelSeekProgress();
        mBinding.progress.getRoot().setVisibility(View.GONE);
        App.removeCallbacks(mR3);
        Traffic.reset(mBinding.progress.traffic);
    }

    /**
     * 加载圈的显隐记账：只在真的要变可见性时打一条，带上调用者与播放器状态。
     * tag 用 {@code progress}（归到「内核设备」分类），即使诊断只开了部分分类也能拿到。
     */
    private void logProgressVisibility(String action) {
        if (!SpiderDebug.isEnabled()) return;
        View root = mBinding.progress.getRoot();
        boolean visible = root.getVisibility() == View.VISIBLE;
        if (("show".equals(action) && visible) || ("hide".equals(action) && !visible)) return;
        PlayerManager current = service() == null ? null : player();
        String caller = "unknown";
        StackTraceElement[] traces = new Throwable().getStackTrace();
        for (StackTraceElement trace : traces) {
            String name = trace.getMethodName();
            if (name.equals("logProgressVisibility") || name.equals("showProgress") || name.equals("hideProgress")) continue;
            caller = name;
            break;
        }
        SpiderDebug.log("progress", "%s caller=%s state=%d loading=%b duration=%d firstFrame=%b waitMs=%d pos=%d seekPending=%b",
                action, caller,
                current == null ? -1 : current.getPlaybackState(),
                current == null || current.isLoading(),
                current == null ? -1 : current.getDuration(),
                current != null && current.hasRenderedFirstFrame(),
                current == null ? -1 : current.getFirstFrameWaitElapsedMs(),
                current == null ? -1 : current.getPosition(),
                mSeekProgressPending);
    }

    private void showPlaybackContent() {
        // 收圈只有一个入口：不管谁调（控制器就绪、READY、首帧、seek 收尾、网速 ticker），
        // 都必须过同一道「能不能看」的判据，免得又冒出一条旁路把圈收掉。
        if (!canRevealPlaybackOnReady()) return;
        if (!mBinding.progressLayout.isContent()) mBinding.progressLayout.showContent();
        hideProgress();
    }

    private void showMissingEpisodeError(int resId) {
        mPendingExplicitEpisodeHistoryMatch = false;
        mVodEpisodeQueue.cancel();
        NextEpisodePreload.discardReady();
        invalidateShortDramaQueue("missing-episode");
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mPendingPlayer = null;
        if (service() != null && isOwner()) {
            subtitlePlaybackSession.stop(this);
            player().stop();
            player().clear();
        }
        mClock.setCallback(null);
        mBinding.progressLayout.showContent();
        showError(getString(resId));
    }

    private void showError(String text) {
        mBinding.widget.error.setVisibility(View.VISIBLE);
        mBinding.widget.text.setText(text);
        // 把焦点交给重试按钮：错误态下用户唯一能做的事就是重试，而播放页平时把焦点放在
        // 视频面上（mBinding.video），浮层里的按钮靠方向键不一定走得过去。
        mBinding.widget.retry.requestFocus();
        hideProgress();
    }

    private void hideError() {
        mBinding.widget.error.setVisibility(View.GONE);
        mBinding.widget.text.setText("");
        // 只有焦点确实在重试按钮上时才交还视频面：否则会抢走别的控件（例如剧集网格）的焦点。
        if (mBinding.widget.retry.hasFocus()) mBinding.video.requestFocus();
    }

    private void showInfo() {
        showTopInfo();
        mBinding.widget.center.setVisibility(View.VISIBLE);
        mBinding.widget.duration.setText(getTimelineDurationTime());
        mBinding.widget.position.setText(com.fongmi.android.tv.utils.Util.timeMs(Math.max(0, player().getPosition())));
    }

    private void showTopInfo() {
        // 控制栏显示时，统一由 OSD 显示标题（即使用户关闭了 OSD 设置）
        // 所以这里始终隐藏 widget.top，避免与 OSD 重复显示
        mBinding.widget.top.setVisibility(View.GONE);
    }

    private void hideInfo() {
        mBinding.widget.top.setVisibility(View.GONE);
        mBinding.widget.center.setVisibility(View.GONE);
    }

    private void showControl(View view) {
        cancelKeySeek();
        showTopInfo();
        setPlayParamsState();
        mBinding.control.getRoot().setVisibility(View.VISIBLE);
        refreshMpvDecodeText();
        updateCustomButtonVisibility();
        if (mOsd != null) mOsd.setControlsVisible(true);
        PlayerControlFocusHelper.ensureFocus(mBinding.control.getRoot(), view);
        setR1Callback();
    }

    private void hideControl() {
        cancelKeySeek();
        mBinding.control.getRoot().setVisibility(View.GONE);
        updateCustomButtonVisibility();
        if (mOsd != null) mOsd.setControlsVisible(false);
        if (player().isPlaying()) mBinding.widget.top.setVisibility(View.GONE);
        App.removeCallbacks(mR1);
    }

    private void hideCenter() {
        mBinding.widget.action.setImageResource(R.drawable.ic_widget_play);
        mBinding.widget.center.setVisibility(View.GONE);
        if (isGone(mBinding.control.getRoot())) mBinding.widget.top.setVisibility(View.GONE);
    }

    private void setR1Callback() {
        App.post(mR1, Constant.INTERVAL_HIDE);
    }

    private void setR2Callback() {
        App.post(mR2, 500);
    }

    private void setArtwork(String url) {
        // 历史卡片已经拿到可用海报/截图后不再改写，避免详情页空图把卡片打回首字占位。
        if (mHistory != null && !TextUtils.isEmpty(url) && History.isMissingArtwork(mHistory.getVodPic())) {
            mHistory.setVodPic(url);
        }
        if (mHistory == null || TextUtils.isEmpty(mPlaybackEpisodeKey) || mEpisodeAdapter == null || mEpisodeAdapter.getItemCount() == 0) loadArtwork(url, mPlaybackEpisodeKey);
        else applyPlaybackArtwork(getPlaybackEpisode());
        setContextWall(getContextWall());
        updateEpisodeFallbackStillUrl();
    }

    private void setArtwork() {
        if (mHistory == null) return;
        setArtwork(mHistory.getVodPic());
    }

    /** SMB 缩略图写进历史后，详情背景也立刻换成这张，不再停在纸飞机占位。 */
    @Override
    protected void applyThumbnailArtwork(String uri) {
        if (TextUtils.isEmpty(uri)) return;
        if (mHistory != null) mHistory.setVodPic(uri);
        setArtwork(uri);
    }

    private void loadArtwork(String url) {
        loadArtwork(url, mPlaybackEpisodeKey);
    }

    private void loadArtwork(String url, String owner) {
        long generation = ++mArtworkRequestGeneration;
        mArtworkRequestOwner = owner;
        String colorKey = Objects.toString(owner, "") + "|" + Objects.toString(url, "");
        if (TextUtils.isEmpty(url)) {
            mBinding.exo.setDefaultArtwork(null);
            mBinding.audioCover.setImageResource(R.drawable.artwork);
            updateAudioArtworkColor(colorKey, null);
            return;
        }
        mBinding.audioCover.setImageResource(R.drawable.artwork);
        int size = ResUtil.dp2px(256);
        ImgUtil.load(this, url, size, size, new CustomTarget<>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                if (generation != mArtworkRequestGeneration || !TextUtils.equals(mArtworkRequestOwner, owner)) return;
                mBinding.exo.setDefaultArtwork(resource);
                mBinding.audioCover.setImageDrawable(resource);
                scheduleAudioArtworkColorUpdate(owner, colorKey, resource);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                if (generation != mArtworkRequestGeneration || !TextUtils.equals(mArtworkRequestOwner, owner)) return;
                mBinding.exo.setDefaultArtwork(errorDrawable);
                if (errorDrawable == null) mBinding.audioCover.setImageResource(R.drawable.artwork);
                else mBinding.audioCover.setImageDrawable(errorDrawable);
                scheduleAudioArtworkColorUpdate(owner, colorKey, errorDrawable);
            }
        });
    }

    private String getContextWall() {
        if (!TextUtils.isEmpty(getWallPic())) return getWallPic();
        return mHistory == null ? "" : mHistory.getWallPic();
    }

    private String lockContextWall(String url) {
        String wall = Objects.toString(url, "");
        if (mContextWallLockedUrl == null && !TextUtils.isEmpty(wall)) mContextWallLockedUrl = wall;
        return mContextWallLockedUrl == null ? wall : mContextWallLockedUrl;
    }

    private void setContextWall(String url) {
        // TMDB 背景幻灯片激活时，contextWall 让位于底层跟随 TMDB 条目更新的 slideshow，
        // 不再翻回顶层遮挡（否则背景固定为进入页时的 wallPic，切换条目不生效）。
        if (mBackdropSlideshowActive) return;
        if (!Setting.isPlaybackArtworkWall()) {
            mContextWallUrl = "";
            hideContextWall();
            return;
        }
        String wall = lockContextWall(url);
        if (TextUtils.isEmpty(wall)) {
            mContextWallUrl = "";
            hideContextWall();
            return;
        }
        if (Objects.equals(mContextWallUrl, wall)) return;
        mContextWallUrl = wall;
        resetContextWallAlpha();
        if (isGone(mBinding.contextWall)) {
            mBinding.contextWall.setBackgroundColor(0xFF000000);
            mBinding.contextWall.setVisibility(View.VISIBLE);
        }
        ImgUtil.load(this, wall, new CustomTarget<>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                if (!Objects.equals(mContextWallUrl, wall)) return;
                resetContextWallAlpha();
                mBinding.contextWall.setBackgroundColor(0x00000000);
                mBinding.contextWall.setImageDrawable(resource);
                mBinding.contextWall.setVisibility(View.VISIBLE);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                if (!Objects.equals(mContextWallUrl, wall)) return;
                mContextWallUrl = "";
                hideContextWall();
            }
        });
    }

    private void resetContextWallAlpha() {
        mBinding.contextWall.animate().cancel();
        mBinding.contextWall.setAlpha(1f);
    }

    private void hideContextWall() {
        // 清空 url，使后续 setContextWall 不会因去重（Objects.equals(mContextWallUrl, wall)）
        // 而跳过重新加载——否则从“有剧照”切到“无剧照”条目时 contextWall 会保持隐藏、背景变黑。
        mContextWallUrl = "";
        resetContextWallAlpha();
        mBinding.contextWall.setImageDrawable(null);
        mBinding.contextWall.setBackgroundColor(0x00000000);
        mBinding.contextWall.setVisibility(View.GONE);
    }

    private void setPartAdapter() {
        mPartAdapter.clear();
        mBinding.part.setVisibility(View.GONE);
        updateFocus();
    }

    private void checkFlag(Vod item) {
        boolean empty = item.getFlags().isEmpty();
        mBinding.flag.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty) {
            if (!getPlayId().isEmpty()) showMissingEpisodeError(R.string.error_episode_not_found);
            else startFlow();
        } else if (!getPlayId().isEmpty()) {
            var match = VodPlaybackController.resolveExplicitEpisode(mFlagAdapter.getItems(), mHistory.getFlag(), getPlayId());
            selectFlag(match == null ? mHistory.getFlag() : match.flag());
            if (match != null) {
                mPendingExplicitEpisodeHistoryMatch = true;
                clearPlayId();
                selectEpisode(match.episode(), true, false);
            }
            if (mHistory.isRevSort()) reverseEpisode(true);
            if (match == null) showMissingEpisodeError(R.string.error_episode_not_found);
        } else if (mImmersiveAudioResolved != null) {
            applyImmersiveAudioSelection(mImmersiveAudioResolved);
            if (mHistory.isRevSort()) reverseEpisode(true);
        } else if (mFastTmdbPlaybackStarted && mFastPlaybackFlag != null && mFastPlaybackEpisode != null) {
            mFlagAdapter.setSelected(mFastPlaybackFlag);
            mBinding.flag.setSelectedPosition(mFlagAdapter.indexOf(mFastPlaybackFlag));
            notifyItemChanged(mBinding.flag, mFlagAdapter);
            setEpisodeAdapter(mFastPlaybackFlag.getEpisodes(), false);
            setQualityVisible(false);
            if (mHistory.isRevSort()) reverseEpisode(true);
        } else {
            mProgrammaticFlagSwitch = true;
            onItemClick(resolveHistoryPlaybackFlag(item.getFlags()));
            mProgrammaticFlagSwitch = false;
            if (mHistory.isRevSort()) reverseEpisode(true);
        }
    }

    private boolean checkHistory(Vod item) {
        TmdbItem tmdbItem = getHistoryTmdbItem();
        History resumeHistory = getIntentResumeHistory();
        if (hasIntentResumeHistory() && resumeHistory == null) {
            Notify.show(R.string.history_record_missing);
            finish();
            return false;
        }
        mHistory = resumeHistory == null
                ? History.findPlayback(getHistoryKey(), List.of(item.getName(), getName()), item.getFlags(), tmdbItem, currentSourceSeasonNumber(item))
                : isOriginSession() ? resumeHistory : resumeHistory.forPlaybackKey(getHistoryKey(), VodConfig.getCid());
        mHistory = mHistory == null ? createHistory(item) : mHistory;
        if (!TextUtils.isEmpty(getWallPic())) mHistory.setWallPic(getWallPic());
        // 文件夹点选需保留旧集身份，交给显式选集链路判断是否重置进度。
        if (getPlayId().isEmpty() && !TextUtils.isEmpty(getMark()) && findFolderPlaybackEpisode(item) == null) mHistory.setVodRemarks(getMark());
        applyIntentPlaybackSelection(item);
        if (resumeHistory == null && Setting.isIncognito() && mHistory.getKey().equals(getHistoryKey())) mHistory.delete();
        setOpeningEndingText();
        // 如果历史记录中已有有效倍速，使用历史倍速；否则使用默认播放倍速
        float speed = getPlaybackSpeed();
        mBinding.control.action.speed.setText(player().setSpeed(speed));
        mHistory.setVodName(historyVodName(item));
        applyInitialHistoryArtwork(item);
        enrichHistoryMeta(item);
        PlaybackEventCollector.get().updateHistory(mHistory);
        setArtwork(getInitialArtwork(item));
        setScale(getScale());
        setPartAdapter();
        // 首次播放可能还没有历史行；先落一条空封面记录，截图回调才能按 key 更新，
        // 而不是等到退出播放才插入，导致第一张历史卡片一直停在纸飞机/首字占位。
        syncHistory();
        // 历史就绪即预约封面截图；首帧/READY 的调用会被同一 key 去重。
        scheduleWebHomeSnapshot();
        return true;
    }

    private boolean shouldKeepPushArtwork() {
        return SiteApi.PUSH.equals(getKey()) && !TextUtils.isEmpty(getPic()) && !History.isMissingArtwork(getPic());
    }

    private String getInitialArtwork(Vod item) {
        return shouldKeepPushArtwork() ? getPic() : item.getPic();
    }

    /**
     * 历史已有可用海报/截图就保留；为空或失效时按 TMDB 海报、详情页图、分类图
     * 依次回填，都没有再由播放画面截图兜底。推送历史例外：保留截图优先。
     */
    private void applyInitialHistoryArtwork(Vod item) {
        if (mHistory == null || !History.isMissingArtwork(mHistory.getVodPic())) return;
        if (mHistory.isPushHistory()) {
            String artwork = item == null ? "" : getInitialArtwork(item);
            if (!TextUtils.isEmpty(artwork)) mHistory.setVodPic(artwork);
            return;
        }
        String tmdb = getHistoryTmdbArtwork();
        if (!TextUtils.isEmpty(tmdb) && !History.isMissingArtwork(tmdb)) {
            mHistory.setVodPic(tmdb);
            return;
        }
        String detail = item == null ? "" : item.getPic();
        if (!TextUtils.isEmpty(detail) && !History.isMissingArtwork(detail)) {
            mHistory.setVodPic(detail);
            return;
        }
        if (!TextUtils.isEmpty(getPic()) && !History.isMissingArtwork(getPic())) mHistory.setVodPic(getPic());
    }

    private String getHistoryTmdbArtwork() {
        if (mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            String poster = mTmdbUIAdapter.getPosterUrl();
            if (!TextUtils.isEmpty(poster)) return poster;
        }
        return getTmdbVodPic();
    }

    private void applySearchArtwork(Vod item) {
        String pic = getSearchArtworkPic();
        if (!TextUtils.isEmpty(pic)) item.setPic(pic);
    }

    private String getSearchArtworkPic() {
        if (!TextUtils.isEmpty(getPic())) return getPic();
        if (mHistory != null && !TextUtils.isEmpty(mHistory.getVodPic())) return mHistory.getVodPic();
        return "";
    }

    private void updateEpisodeFallbackStillUrl() {
        String url = getEpisodeFallbackStillUrl();
        if (mEpisodeAdapter != null) mEpisodeAdapter.setFallbackStillUrl(url);
        if (mEpisodeGridAdapter != null) mEpisodeGridAdapter.setFallbackStillUrl(url);
    }

    private String getEpisodeFallbackStillUrl() {
        // 分集无专属剧照时的兜底图按设备比例选：宽屏优先横向 backdrop，窄屏优先纵向海报，
        // 首选比例缺图时退到另一种，避免宽卡片被竖海报撑裂或窄卡片留大片空白。
        return EpisodeCardImagePolicy.fallbackFor(
                getEpisodeFallbackBackdropUrl(), getEpisodeFallbackPosterUrl(), isWideScreen());
    }

    private String getEpisodeFallbackPosterUrl() {
        // getPosterUrl() 内部已带 tmdbItem.getPosterUrl() 兜底。取当前 TMDB 条目自己的图，
        // 切换条目后兜底图才会跟随当前剧集，而非停留在进场时固定的 getPic()/tmdb_vod_pic。
        if (mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            String poster = mTmdbUIAdapter.getPosterUrl();
            if (!TextUtils.isEmpty(poster)) return poster;
        }
        if (!TextUtils.isEmpty(getPic())) return getPic();
        if (!TextUtils.isEmpty(getTmdbVodPic())) return getTmdbVodPic();
        if (mVod != null && !TextUtils.isEmpty(mVod.getPic())) return mVod.getPic();
        return mHistory == null ? "" : mHistory.getVodPic();
    }

    private String getEpisodeFallbackBackdropUrl() {
        // 有 TMDB 条目时只认它自己的剧照：mHistory 的 wall 会被 cachedFastTmdbBackdrop() 写入，
        // 重新匹配后残留的是上一条匹配的横图；退它等于让旧背景图挡在当前条目的海报前面。
        // 没有 TMDB 条目（纯原生源）才退 intent 的 wallPic —— 它随 onNewIntent 的 putExtras
        // 跟随条目刷新，且全仓只喂给 setContextWall，是这里唯一可信的横图，宽卡片靠它免吃竖海报。
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return getWallPic();
        java.util.List<String> photos = mTmdbUIAdapter.getPhotos();
        return photos == null || photos.isEmpty() ? "" : photos.get(0);
    }

    private boolean isWideScreen() {
        return ResUtil.getScreenWidth(this) >= ResUtil.getScreenHeight(this);
    }

    /**
     * 手动播放模式：关闭「点播自动播放」后，播放页收起自动起播，预览位改显示影片封面，
     * 点选集直接全屏起播。初始焦点仍留在预览窗口（见 {@link #requestInitialPlaybackFocus()}）。
     * <p>
     * 仅 TV 端生效；返回值同时受 leanback 与设置项约束，手机端行为保持不变。
     */
    private boolean isManualPlaybackMode() {
        return Util.isLeanback() && !PlayerSetting.isAutoPlay();
    }

    /**
     * 进入播放页时的初始焦点：始终交给预览窗口（与自动播放开启时一致）。
     * <p>
     * 曾经在手动播放模式下把初始焦点送到选集，但那会让用户按 UP 到播放器后又被拽回去、
     * 并在切线路后与 RecyclerView 的焦点回收互相拉锯（焦点来回跳）。用户确认的预期是：
     * 进来仍然是播放器，关闭自动播放时在播放器上按确认键一次性完成「全屏 + 起播」。
     */
    private void requestInitialPlaybackFocus() {
        mBinding.video.requestFocus();
    }

    /**
     * 选集绑定完成钩子。初始焦点已固定交给预览窗口（见 {@link #requestInitialPlaybackFocus()}），
     * 这里保持空实现：手动播放模式不再需要在选集重建后补一次「回焦选集」的动作，
     * 那正是焦点在播放器与集数按钮之间来回跳的来源。
     */
    private void flushPendingManualEpisodeFocus() {
    }

    /**
     * 手动播放模式下、播放器尚无画面时，在预览位盖一层影片封面，避免露出没有内容的黑框。
     */
    private void updateVideoCover() {
        if (mBinding == null) return;
        // 用「用户是否已显式起播过」判断，而不是 player().isEmpty()：
        // 手动模式下详情页会先 prepare（播放器非空但没播），用 isEmpty 会把封面误判成该隐藏。
        boolean show = isManualPlaybackMode()
                && !mAudioStageVisible
                && !isPictureMode()
                && !mManualPlaybackStarted;
        mBinding.videoCover.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        String url = mDetailMetadataOverlay != null && !mDetailMetadataOverlay.poster().isEmpty()
                ? mDetailMetadataOverlay.poster() : videoCoverUrl();
        if (TextUtils.isEmpty(url)) {
            mBinding.videoCover.setVisibility(View.GONE);
            return;
        }
        mBinding.videoCover.setTag(url);
        ImgUtil.load(this, url, ResUtil.dp2px(480), ResUtil.dp2px(270), new CustomTarget<>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                if (TextUtils.equals(url, Objects.toString(mBinding.videoCover.getTag(), ""))) mBinding.videoCover.setImageDrawable(resource);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                if (TextUtils.equals(url, Objects.toString(mBinding.videoCover.getTag(), ""))) mBinding.videoCover.setImageDrawable(null);
            }
        });
    }

    private String videoCoverUrl() {
        if (!TextUtils.isEmpty(getTmdbVodPic())) return getTmdbVodPic();
        if (!TextUtils.isEmpty(getPic())) return getPic();
        if (mVod != null && !TextUtils.isEmpty(mVod.getPic())) return mVod.getPic();
        return mHistory == null ? "" : mHistory.getVodPic();
    }

    private boolean hasInitialPreview() {
        return !getName().isEmpty() || !getPic().isEmpty() || !getWallPic().isEmpty();
    }

    private void showInitialPreview() {
        mBinding.progressLayout.showContent();
        mBinding.name.setText(getName());
        if (!getContent().isEmpty()) mBinding.content.setTag(getContent());
        if (!getPic().isEmpty()) setArtwork(getPic());
        else if (!getWallPic().isEmpty()) setContextWall(getWallPic());
        requestInitialPlaybackFocus();
        updateVideoCover();
    }

    /**
     * 推送片名：真实片名在 Intent 里，源站 Vod 常常只有裸地址，直接用它弹幕必然搜不到。
     */
    private String historyVodName(Vod item) {
        String name = item == null ? "" : item.getName();
        if (isSmbSource()) {
            String smbName = getName();
            if (!smbName.isEmpty()) return smbName;
        }
        if (!SiteApi.PUSH.equals(getKey())) return name;
        PushParser.Parsed push = PushParser.fromId(getId());
        if (push.hasExplicitTitle()) return push.getTitle();
        String intentName = getName();
        return TmdbMatchPolicy.shouldAutoMatchPushTitle(intentName) ? intentName : name;
    }

    private History createHistory(Vod item) {
        History history = new History();
        history.setKey(getHistoryKey());
        history.setCid(VodConfig.getCid());
        // 提前写入创建时间：首播时历史行要先落库，截图回调才能按 key 更新；
        // createTime 为 0 会被删除墓碑逻辑挡掉。
        history.setCreateTime(System.currentTimeMillis());
        history.setVodName(historyVodName(item));
        history.setVodPic(getInitialArtwork(item));
        history.setWallPic(getWallPic());
        history.findEpisode(item.getFlags());
        return history;
    }

    /**
     * 补齐历史记录的富集元数据（题材/地区/演员/主创/年份）。
     * 炫彩详情模式优先用 TMDB extra，否则用源站 Vod。仅补空字段，新老记录统一走此路径。
     */
    private void enrichHistoryMeta(Vod item) {
        if (mHistory == null || item == null) return;
        String year = TextUtils.isEmpty(getTmdbVodYear()) ? item.getYear() : getTmdbVodYear();
        String area = TextUtils.isEmpty(getTmdbVodArea()) ? item.getArea() : getTmdbVodArea();
        String type = TextUtils.isEmpty(getTmdbVodType()) ? item.getTypeName() : getTmdbVodType();
        String director = TextUtils.isEmpty(getTmdbVodDirector()) ? item.getDirector() : getTmdbVodDirector();
        String actor = TextUtils.isEmpty(getTmdbVodActor()) ? item.getActor() : getTmdbVodActor();
        mHistory.enrichMeta(type, area, actor, director, year);
    }

    private void applyIntentPlaybackSelection(Vod item) {
        String playFlag = getIntentPlaybackFlag();
        String playFlagKey = getIntentPlaybackFlagKey();
        String playName = getIntentPlaybackEpisodeName();
        String playUrl = getIntentPlaybackEpisodeUrl();
        if (TextUtils.isEmpty(playFlag) && TextUtils.isEmpty(playFlagKey)
                && TextUtils.isEmpty(playName) && TextUtils.isEmpty(playUrl)) {
            Episode folderEpisode = findFolderPlaybackEpisode(item);
            if (folderEpisode == null) return;
            playName = folderEpisode.getName();
            playUrl = folderEpisode.getUrl();
        }
        Flag flag = findIntentPlaybackFlag(item.getFlags(), playFlagKey, playFlag, playUrl);
        if (flag == null) return;
        Episode episode = findIntentPlaybackEpisode(flag, playName, playUrl);
        Episode historyEpisode = withSourceSeasonEpisodeIdentity(withIntentTmdbEpisodeIdentity(episode));
        // 历史续播、跨源复制或 TMDB 聚合开启时共享标准剧集进度；否则普通显式选集保持原始剧集身份。
        boolean crossSource = mHistory.isCrossSourcePlayback();
        boolean shareEpisodeProgress = crossSource || isResumeFromHistory() || Setting.isHistoryAggregationEffective();
        boolean compatibleFlag = shareEpisodeProgress || TextUtils.equals(mHistory.getVodFlag(), flag.getFlag());
        // 历史集 URL 能定位到当前线路条目（同集多版本并存）时才启用版本消歧；换线路/刷新保留集号容错。
        boolean versionAware = flag.containsEpisodeUrl(mHistory.getEpisode());
        boolean sameEpisode = episode != null && (shareEpisodeProgress
                ? historyEpisode.matchesPlayback(mHistory.getEpisode(), versionAware)
                : episode.matches(mHistory.getEpisode()));
        if (!compatibleFlag || (episode != null && !sameEpisode)) {
            mHistory.setPosition(C.TIME_UNSET);
            mHistory.setDuration(C.TIME_UNSET);
        }
        setHistoryFlag(flag);
        if (episode == null) return;
        mHistory.setVodRemarks(getHistoryEpisodeName(historyEpisode));
        mHistory.setEpisodeUrl(episode.getUrl());
        if (historyEpisode.getTmdbEpisode() != null || !sameEpisode) mHistory.setTmdbEpisodePosition(historyEpisode.playbackIdentity());
    }

    private Episode findFolderPlaybackEpisode(Vod item) {
        String mark = getMark();
        if (isResumeFromHistory() || TextUtils.isEmpty(mark)) return null;
        Episode matched = null;
        for (Flag flag : item.getFlags()) {
            for (Episode episode : flag.getEpisodes()) {
                if (!mark.equalsIgnoreCase(episode.getName())) continue;
                if (matched != null && !TextUtils.equals(matched.getUrl(), episode.getUrl())) return null;
                matched = episode;
            }
        }
        return matched;
    }

    private Flag findIntentPlaybackFlag(List<Flag> flags, String playFlagKey, String playFlag, String playUrl) {
        return com.fongmi.android.tv.ui.helper.TmdbUIAdapter.selectPlaybackFlag(
                flags, playFlagKey, playUrl, playFlag);
    }

    private Episode findIntentPlaybackEpisode(Flag flag, String playName, String playUrl) {
        if (flag == null || flag.getEpisodes().isEmpty()) return null;
        if (!TextUtils.isEmpty(playUrl)) {
            for (Episode episode : flag.getEpisodes()) if (TextUtils.equals(playUrl, episode.getUrl())) return episode;
        }
        if (!TextUtils.isEmpty(playName)) {
            Episode episode = flag.find(playName, true);
            // 名称通道只采纳真实命中：Flag.find 在打分全为 0 时可能用 position 槽位兜底，返回与该集名无关的条目；
            // strict 只挡首集兜底，不挡位置兜底。命中不了就继续走历史集身份兜底。
            if (episode != null && (flag.getEpisodes().size() == 1
                    || episode.getScore(playName, Util.getEpisodeNumber(playName)) > 0)) return episode;
        }
        // 集名在换源/刮削后常失真，名称通道又可能被 position 兜底伪命中，最后用历史集身份（URL 优先 + 集号容错）兜底。
        return mHistory == null ? null : flag.find(mHistory.getEpisode(), true);
    }

    private void saveHistory() {
        saveHistory(false);
    }

    private void saveHistory(boolean exit) {
        if (isOriginSession()) { persistOriginProgress(exit); return; }
        android.util.Log.d("VideoActivity", "saveHistory: exit=" + exit + " mHistory=" + (mHistory != null) +
            " canSave=" + (mHistory != null ? mHistory.canSave() : "null") +
            " incognito=" + Setting.isIncognito());
        if (mHistory == null || Setting.isIncognito()) return;
        if (service() != null && isOwner()) {
            if (!tmdbHistoryResumePending) {
                // 播放位置缓存继续使用源站集名，避免刮削展示名变化后无法恢复。
                String cacheName = getCurrentHistoryEpisodeCacheName();
                if (!TextUtils.isEmpty(cacheName) && !skipEpisodePositionCache()) {
                    EpisodePositionCache.get().put(
                        getKey(),
                        historyVodId(),
                        getFlag().getFlag(),
                        cacheName,
                        player().getPosition(),
                        player().getDuration()
                    );
                }
            }
            updatePlaybackHistoryPosition();
            mHistory.setCreateTime(System.currentTimeMillis());
        }
        if (exit && service() != null) PlaybackEventCollector.get().onStop(player());
        saveHistorySnapshot(exit);
    }

    private void saveHistorySnapshot(boolean exit) {
        if (!canSavePlaybackHistory(mHistory)) return;
        History history = mHistory.copy();
        Task.execute(() -> {
            if (history.getDuration() > 0) history.merge().save();
            else history.save();
            android.util.Log.d("VideoActivity", "saveHistory: saved! key=" + history.getKey());
            // 持久化集数位置缓存
            EpisodePositionCache.get().save();
            if (exit) RefreshEvent.history();
        });
    }

    private void syncHistory() {
        if (isOriginSession()) { persistOriginProgress(false); return; }
        if (mHistory == null || Setting.isIncognito()) return;
        History history = mHistory.copy();
        Task.execute(history::save);
    }

    private void updateHistory(Episode item) {
        updateHistory(item, true);
    }

    private void updateHistory(Episode item, boolean sampleCurrent) {
        boolean matchById = mPendingExplicitEpisodeHistoryMatch || TorrentUrl.match(item.getUrl());
        mPendingExplicitEpisodeHistoryMatch = false;
        // 换线路或源站刷新时同一集的 URL、集名格式可能变化，统一按播放恢复规则识别。
        Episode historyEpisode = withSourceSeasonEpisodeIdentity(item);
        boolean versionAware = getFlag().containsEpisodeUrl(mHistory.getEpisode());
        boolean sameEpisode = matchById ? VodPlaybackController.matchesHistoryEpisode(mHistory, item, true) : historyEpisode.matchesPlayback(mHistory.getEpisode(), versionAware);
        boolean sameFlag = TextUtils.equals(mHistory.getVodFlag(), getFlag().getFlag());
        if (!sameEpisode || !sameFlag) mIntroSkipPlayback.reset();
        if (sampleCurrent && (!sameEpisode || !sameFlag) && service() != null) {
            if (!tmdbHistoryResumePending) {
                String cacheName = getCurrentHistoryEpisodeCacheName();
                if (!TextUtils.isEmpty(cacheName) && !skipEpisodePositionCache()) {
                    EpisodePositionCache.get().put(getKey(), historyVodId(), getFlag().getFlag(), cacheName,
                            player().getPosition(), player().getDuration());
                }
                updatePlaybackHistoryPosition();
            }
            PlaybackEventCollector.get().onStop(player());
        }

        if (!sameEpisode && !tmdbHistoryResumePending) {
            // updatePlaybackHistoryPosition() 刚把旧集进度写回 History；切换新集前必须先覆盖，
            // 否则新集没有独立缓存时会继承旧集进度并从错误位置开始播放。
            EpisodePositionCache.EpisodePosition cached = (matchById || skipEpisodePositionCache()) ? null : EpisodePositionCache.get().get(
                getKey(),
                getId(),
                getFlag().getFlag(),
                episodePositionCacheName(item, currentSourceSeasonNumber())
            );

            if (cached != null) {
                mHistory.setPosition(cached.position);
                mHistory.setDuration(cached.duration);
            } else {
                mHistory.setPosition(C.TIME_UNSET);
                mHistory.setDuration(C.TIME_UNSET);
            }
        }

        setHistoryFlag(getFlag());
        mHistory.setVodRemarks(getHistoryEpisodeName(item));
        mHistory.setEpisodeUrl(item.getUrl());
        if (historyEpisode.getTmdbEpisode() != null || !sameEpisode) mHistory.setTmdbEpisodePosition(historyEpisode.playbackIdentity());
        PlaybackEventCollector.get().updateHistory(mHistory);
    }

    private void checkKeepImg() {
        mBinding.keep.setCompoundDrawablesWithIntrinsicBounds(Keep.find(getHistoryKey()) == null ? R.drawable.ic_detail_keep_off : R.drawable.ic_detail_keep_on, 0, 0, 0);
    }

    /**
     * 就绪 = 详情已给出历史，且站点仍可解析（接口刷新后站点可能消失，getSite() 会返回 null）。
     */
    private boolean isKeepReady() {
        return mHistory != null && getSite() != null;
    }

    private void createKeep() {
        if (!isKeepReady()) return;
        Keep keep = new Keep();
        keep.setKey(getHistoryKey());
        keep.setCid(VodConfig.getCid());
        keep.setVodPic(mHistory.getVodPic());
        keep.setVodName(mHistory.getVodName());
        keep.setSiteName(getSite().getDisplayName());
        keep.setCreateTime(System.currentTimeMillis());
        keep.save();
    }

    private void updateKeep() {
        Keep keep = Keep.find(getHistoryKey());
        if (keep != null) {
            keep.setVodName(mHistory.getVodName());
            keep.setVodPic(mHistory.getVodPic());
            keep.save();
        }
        updateFollowingState();
    }

    private void onFollowing() {
        if (!FollowingSettings.isEnabled()) {
            Notify.show(R.string.following_enabled_hint);
            return;
        }
        if (mHistory == null || followingActionPending || !FollowingPlaybackBridge.isEligible(mHistory)) return;
        String identityKey = FollowingPlaybackBridge.identityKey(mHistory, currentSourceSeasonNumber());
        if (TextUtils.isEmpty(identityKey)) return;
        followingActionPending = true;
        mBinding.following.setEnabled(false);
        FollowingPlaybackBridge.findAsync(identityKey, existing -> {
            if (isFinishing() || isDestroyed()) return;
            if (existing != null) {
                // 播放页保持原地：已追更时再次点击即刻取消，绝不跳转追更页打断播放。
                cancelFollowing(identityKey);
                return;
            }
            Following item = FollowingPlaybackBridge.build(mHistory, currentSourceSeasonNumber());
            FollowingSource source = FollowingPlaybackBridge.source(item, mHistory);
            FollowingPlaybackBridge.addAsync(item, source, (saved, error) -> {
                followingActionPending = false;
                if (isFinishing() || isDestroyed()) return;
                if (error != null) {
                    mBinding.following.setEnabled(true);
                    Notify.show(error.getMessage());
                    return;
                }
                FollowingScheduler.ensurePeriodic(this);
                FollowingScheduler.enqueueDueNow(this);
                updateFollowingState();
                Notify.show(R.string.following_added);
            });
        });
    }

    /** 播放页取消追更：写墓碑后立即刷新按钮状态，不离开当前播放页。 */
    private void cancelFollowing(String identityKey) {
        FollowingScheduler.cancelNext(this, identityKey);
        FollowingPlaybackBridge.deleteAsync(identityKey, error -> {
            followingActionPending = false;
            if (isFinishing() || isDestroyed()) return;
            if (error != null) {
                mBinding.following.setEnabled(true);
                Notify.show(error.getMessage());
                return;
            }
            updateFollowingState();
            FollowingPlaybackBridge.refreshUnreadCountAsync(null);
            Notify.show(R.string.following_canceled);
        });
    }

    private void updateFollowingState() {
        boolean eligible = FollowingSettings.isEnabled() && FollowingPlaybackBridge.isEligible(mHistory);
        int generation = ++followingUiGeneration;
        if (!eligible) {
            applyFollowingButtonState(false, false);
            return;
        }
        String identityKey = FollowingPlaybackBridge.identityKey(mHistory, currentSourceSeasonNumber());
        applyFollowingButtonState(true, false);
        FollowingPlaybackBridge.findAsync(identityKey, item -> {
            if (generation != followingUiGeneration || isFinishing() || isDestroyed()) return;
            applyFollowingButtonState(true, item != null);
        });
    }

    private void applyFollowingButtonState(boolean eligible, boolean followed) {
        mBinding.following.setVisibility(eligible ? View.VISIBLE : View.GONE);
        mBinding.following.setEnabled(true);
        mBinding.following.setSelected(followed);
        mBinding.following.setText(followed ? R.string.following_added : R.string.following_add);
        updateRematchFocusChain();
    }

    private void updatePlaybackDetails(Vod item) {
        if (mHistory != null) updateVod(item, true);
    }

    private void updateVod(Vod item) {
        updateVod(item, false);
    }

    /**
     * 网址站的原生详情页留一个「回网页看」入口：图标与位置同首页列表左下角的两态浮层。
     * 原生列表/详情不理想、或者这一部播不了时，从这里回原站页面自己找入口，不必退回首页再切。
     */
    private void syncWebModeButton() {
        if (mBinding == null || mBinding.webMode == null) return;
        mBinding.webMode.setVisibility(TextUtils.isEmpty(sourcePageUrl()) ? View.GONE : View.VISIBLE);
    }

    /** 回网页要打开的地址：优先这一部在原站的详情页（XBPQ 的 vod_id 就是它的地址），否则回站点首页。 */
    private String sourcePageUrl() {
        Site site = getSite();
        if (site == null || !com.fongmi.android.tv.web.WebExtractSpider.matches(site.getApi())) return "";
        String id = mVod == null ? "" : mVod.getId();
        if (id.startsWith("http://") || id.startsWith("https://")) return id;
        return site.getHomePage();
    }

    private void openSourcePage() {
        String url = sourcePageUrl();
        if (TextUtils.isEmpty(url)) return;
        try {
            startActivity(com.fongmi.android.tv.ui.web.CatWebActivity.browserIntent(this, url, mVod == null ? "" : mVod.getName(), ""));
        } catch (Throwable e) {
            SpiderDebug.log("webhome-extract", "open source page failed key=%s err=%s", getKey(), e.toString());
        }
    }

    private void updateVod(Vod item, boolean partial) {
        if (!partial) {
            mSourceEpisodeSeasonCache.clear();
            // SMB 的源站名是代理地址；详情加载后统一用 Intent 里的文件名，避免标题/历史/弹幕被 URL 覆盖。
            if (isSmbSource() && !TextUtils.isEmpty(getName())) item.setName(getName());
            mVod = item;
        }
        if (!partial) syncWebModeButton();
        boolean id = !partial && !item.getId().isEmpty();
        boolean pic = !item.getPic().isEmpty() && (!partial || !shouldKeepPushArtwork());
        boolean name = !item.getName().isEmpty();
        boolean keyChanged = false;
        if (id) {
            getIntent().putExtra("id", item.getId());
            if (mHistory != null) {
                String nextKey = getHistoryKey();
                keyChanged = !TextUtils.equals(mHistory.getKey(), nextKey);
                if (keyChanged) mHistory.replace(nextKey);
            }
        }
        boolean historyReloaded = !partial && reloadHistoryAfterTmdbMatch();
        if (name) mHistory.setVodName(historyVodName(item));
        if (name && !TextUtils.equals(mBinding.name.getText(), item.getName())) {
            mBinding.name.setText(item.getName());
        }
        // 原生增强：TMDB 富集完成后回写题材/地区/演员/主创到 History（enrichVod 已填充 item），仅补空字段
        if (mHistory != null) mHistory.enrichMeta(item.getTypeName(), item.getArea(), item.getActor(), item.getDirector(), item.getYear());
        // 跨源聚合：TMDB 匹配完成后把 tmdbId 盖章到 History，供列表去重与跨源续播使用（不依赖脆弱的名称回查缓存）
        boolean tmdbIdStamped = !partial && stampHistoryTmdbId();
        updateFlag(getFlag(), item.getFlags());
        if (historyReloaded) resumeHistoryAfterTmdbMatch();
        boolean episodeTitleChanged = refreshCurrentHistoryEpisodeTitle();
        CharSequence playbackTitle = getPlaybackControlTitle();
        if (!TextUtils.equals(mBinding.widget.title.getText(), playbackTitle)) mBinding.widget.title.setText(playbackTitle);
        // 详情页加载完成后才拿到的海报，也要回填到仍为空的历史；已有真实海报不覆盖，
        // 仍为空时再交给后面的非黑屏截图兜底。
        if (pic) applyInitialHistoryArtwork(item);
        if (pic) setArtwork(item.getPic());
        if (pic || name) setMetadata();
        // key 迁移后必须写回，避免 replace 删旧 key 后未 save 导致历史消失
        if (keyChanged || pic || name || episodeTitleChanged || tmdbIdStamped) syncHistory();
        if (pic || name) updateKeep();
        if (id) updateNavigationKey();
        if (name) setPartAdapter();
        PlaybackEventCollector.get().updateHistory(mHistory);
        setText(item, partial);
        if (shouldUseTmdbLayout() && mDetailMetadataOverlay == null) suppressTmdbNativeTextFields();
    }

    private boolean reloadHistoryAfterTmdbMatch() {
        return reloadHistoryAfterTmdbMatch(getHistoryTmdbItem());
    }

    private boolean reloadHistoryAfterTmdbMatch(TmdbItem matched) {
        Vod item = mVod;
        if (item == null || matched == null || hasIntentResumeHistory()) return false;
        if (mHistory != null && mHistory.isCrossSourcePlayback()
                && mHistory.getTmdbId() == matched.getTmdbId()
                && TextUtils.equals(mHistory.getMediaType(), matched.getMediaType())) return false;
        History resolved = History.findPlayback(getHistoryKey(), List.of(item.getName(), getName()), item.getFlags(), matched, currentSourceSeasonNumber(item));
        if (resolved == null) return false;
        mHistory = resolved;
        return resolved.isCrossSourcePlayback();
    }

    private void resumeHistoryAfterTmdbMatch() {
        if (mHistory == null || mFlagAdapter == null || mFlagAdapter.isEmpty()) return;
        Flag targetFlag = resolveHistoryPlaybackFlag(mFlagAdapter.getItems());
        Episode targetEpisode = targetFlag.find(mHistory.getEpisode(), true);
        if (targetEpisode == null) return;

        long position = Math.max(mHistory.getOpening(), mHistory.getPosition());
        if (position > 0) {
            tmdbHistoryResumePending = true;
        }
        if (!targetFlag.isSelected() || !targetEpisode.isSelected()) {
            mProgrammaticFlagSwitch = true;
            onItemClick(targetFlag);
            mProgrammaticFlagSwitch = false;
            return;
        }

        alignHistoryWithSelectedEpisode(targetFlag, targetEpisode);
        if (position > 0) {
            setPosition();
            seekToResumePosition(position);
        }
    }

    private void alignHistoryWithSelectedEpisode(Flag flag, Episode episode) {
        Episode identity = withSourceSeasonEpisodeIdentity(episode);
        setHistoryFlag(flag);
        mHistory.setVodRemarks(getHistoryEpisodeName(episode));
        mHistory.setEpisodeUrl(episode.getUrl());
        if (identity.getTmdbEpisode() != null) mHistory.setTmdbEpisodePosition(identity.playbackIdentity());
    }

    /**
     * TMDB 匹配完成后把 tmdbId/mediaType 盖章到当前 History。
     * 直接用已匹配的 TmdbItem，绕开 enrichTmdbId 依赖的脆弱名称回查缓存，
     * 保证每条历史都能可靠打上 tmdbId，供列表去重与跨源续播使用。
     *
     * @return 是否有写入（需要 syncHistory 持久化）
     */
    private boolean stampHistoryTmdbId() {
        if (mHistory == null || !Setting.isHistoryAggregationEffective()) return false;
        TmdbItem item = getMatchedTmdbItem();
        if (item == null || item.getTmdbId() <= 0) return false;
        if (mHistory.getTmdbId() == item.getTmdbId() && TextUtils.equals(mHistory.getMediaType(), item.getMediaType())) return false;
        mHistory.setTmdbId(item.getTmdbId());
        mHistory.setMediaType(item.getMediaType());
        return true;
    }

    private boolean shouldUseTmdbLayout() {
        return shouldLoadTmdbDetail();
    }

    private String tmdbEpisodeCompactText() {
        return mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()
                ? "" : mTmdbUIAdapter.getEpisodeCompactText();
    }

    private void suppressTmdbNativeTextFields() {
        if (isIntentTmdbPlayback()) return;
        mBinding.remark.setVisibility(View.GONE);
        // 只有 TMDB 真正匹配并加载完成（isLoaded()）才让出演员/导演这两行：
        // 匹配成功时它们的信息和超链接入口在 TMDB 侧（「相关作品」）已经有了；
        // 匹配失败/超时时 TMDB 这两行本来就是空的，再压掉原生行等于把信息抹成空白。
        boolean tmdbOwnsMetadata = mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded();
        if (!tmdbOwnsMetadata) return;
        mBinding.actor.setVisibility(View.GONE);
        mBinding.director.setVisibility(View.GONE);
    }

    private boolean hasClickLink(TextView view) {
        if (view == null) return false;
        // 优先看 setText 存下的原始文本；渲染后的 getText() 里 [a=cr:] 已被换成 span，匹配不到。
        Object raw = view.getTag(R.id.tag_click_link);
        CharSequence text = raw instanceof CharSequence ? (CharSequence) raw : view.getText();
        return text != null && text.length() > 0 && Sniffer.CLICKER.matcher(text).find();
    }

    private String getHistoryEpisodeName(Episode episode) {
        if(episode!=null)episode=episode.playbackIdentity();
        return EpisodeHistoryTitleResolver.resolve(
                episode,
                getEpisodeTitles(),
                Setting.getTmdbEpisodeShowScrapedName(),
                Setting.isTmdbEpisodeFileSize());
    }

    private String getCurrentHistoryEpisodeCacheName() {
        if (mHistory == null || mFlagAdapter == null) return "";
        Episode historyEpisode = mHistory.getEpisode();
        for (Flag flag : mFlagAdapter.getItems()) {
            if (!TextUtils.equals(flag.getFlag(), mHistory.getVodFlag())) continue;
            Episode episode = flag.find(historyEpisode, true);
            if (episode != null) return episodePositionCacheName(episode, mHistory.getTmdbEpisodeNumber() > 0 ? mHistory.getTmdbSeasonNumber() : -1);
        }
        if (!TextUtils.isEmpty(historyEpisode.getUrl())) {
            for (Flag flag : mFlagAdapter.getItems()) {
                for (Episode episode : flag.getEpisodes()) {
                    if (TextUtils.equals(episode.getUrl(), historyEpisode.getUrl())) return episodePositionCacheName(episode, mHistory.getTmdbEpisodeNumber() > 0 ? mHistory.getTmdbSeasonNumber() : -1);
                }
            }
        }
        return "";
    }

    /**
     * 季号不可靠且该线路混排多季时，放弃集数播放位置缓存。
     * 这种线路里两季都有"第01集"，裸集名会让没看过的一集读到另一季已看完的进度、直接跳到结尾。
     * 从头开始播比跳到错误位置好。写入侧一并跳过，避免继续污染这些有歧义的槽位。
     */
    private boolean skipEpisodePositionCache() {
        return skipEpisodePositionCache(getFlag());
    }

    private boolean skipEpisodePositionCache(Flag flag) {
        return currentSourceSeasonNumber() < 0 && mSourceEpisodeSeasonCache.hasMixedSeasons(flag);
    }

    private String episodePositionCacheName(Episode episode, int preferredSeason) {
        if (episode == null) return "";
        int season = preferredSeason;
        TmdbEpisode tmdbEpisode = episode.getAutomaticTmdbEpisode();
        if (season < 0 && tmdbEpisode != null && tmdbEpisode.getNumber() > 0 && tmdbEpisode.getSeasonNumber() >= 0) {
            season = tmdbEpisode.getSeasonNumber();
        }
        if (season < 0) season = currentSourceSeasonNumber();
        return EpisodeSeasonPolicy.episodePositionCacheKey(season, episode.getName());
    }
    private boolean refreshCurrentHistoryEpisodeTitle() {
        if (mHistory == null || mFlagAdapter == null || mFlagAdapter.getItemCount() == 0) return false;
        Flag flag = getFlag();
        if (flag == null) return false;
        Episode episode = flag.find(mHistory.getEpisode(), true);
        if (episode == null) return false;
        if(episode.isManualTmdbEpisode())return false;
        String title = getHistoryEpisodeName(episode);
        Episode historyEpisode = withSourceSeasonEpisodeIdentity(episode);
        boolean changed = historyEpisode.getTmdbEpisode() != null && mHistory.setTmdbEpisodePosition(historyEpisode.playbackIdentity());
        if (!TextUtils.isEmpty(title) && !TextUtils.equals(title, mHistory.getVodRemarks())) {
            mHistory.setVodRemarks(title);
            changed = true;
        }
        if (!TextUtils.equals(episode.getUrl(), mHistory.getEpisodeUrl())) {
            mHistory.setEpisodeUrl(episode.getUrl());
            changed = true;
        }
        return changed;
    }

    private void updateFlag(Flag activated, List<Flag> items) {
        items.forEach(item -> mFlagAdapter.getItems().stream()
                .filter(item::equals).findFirst().ifPresentOrElse(target -> {
                    target.mergeEpisodes(item.getEpisodes(), mHistory.isRevSort());
                    // 选集不再等 TMDB 才上屏，占位符只在「一集都没有」时出现，与「已有卡片数据」
                    // 互斥，原先那条淡入分支已无法命中，故只保留常规刷新。
                    if (target.equals(activated)) setEpisodeAdapter(target.getEpisodes());
                }, () -> mFlagAdapter.add(item)));
    }

    private final PlaybackService.NavigationCallback mNavigationCallback = new PlaybackService.NavigationCallback() {
        @Override
        public void onNext() {
            checkNext();
        }

        @Override
        public void onPrev() {
            checkPrev();
        }

        @Override
        public void onStop() {
            finishVideoPlayback();
        }

        @Override
        public void onReplay() {
            VideoActivity.this.onReplay();
        }
    };

    @Override
    protected String getPlaybackKey() {
        if (isOriginSession()) return mOrigin.playbackKey();
        return getHistoryKey();
    }

    /** 原源会话内核按需创建：普通历史（intent 无原源 payload）永远不会走到这里。 */
    private OriginHistoryPlayback origin() {
        if (mOrigin == null && OriginHistoryPlayback.hasPayload(getIntent())) {
            mOrigin = OriginHistoryPlayback.open(this, getIntent(), new OriginHistoryPlayback.Listener() {
                @Override public void onOriginDetail(Vod vod) { setDetail(vod); }
                @Override public void onOriginResult(Result result) { setPlayer(result); }
                @Override public void onOriginFallback(History history, String reason) {
                    mOriginFallbackPending = Setting.isGlobalHistoryEnabled();
                    showOriginError("原源播放失败：" + reason + (mOriginFallbackPending
                            ? "，将按全局历史续播设置匹配当前源" : "，全局历史续播已关闭"));
                    App.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        HistoryResumeCoordinator.fallbackToCurrent(VideoActivity.this, history, () -> {
                            mOriginFallbackPending = false;
                            markPlaybackExiting();
                            finish();
                        });
                    }, 2000);
                }
                @Override public void onOriginError(String message) {
                    showOriginError(message);
                }
            });
            if (mOrigin == null) {
                Notify.show(R.string.history_record_missing);
                finish();
            }
        }
        return mOrigin;
    }

    /** 原源失败使用纯展示错误：不能复用原生 onError 的换线/换源流程。 */
    private void showOriginError(String message) {
        Notify.show(message);
        try {
            mBinding.progressLayout.showContent();
        } catch (RuntimeException ignored) {
        }
        showError(message);
    }

    private boolean isOriginSession() {
        return origin() != null;
    }

    private void persistOriginProgress(boolean exit) {
        if (mOrigin == null || !mOrigin.isActive()) return;
        if (mHistory != null && !Setting.isIncognito() && service() != null && isOwner() && !player().isEmpty()) {
            mOrigin.writeProgress(mHistory, player().getPosition(), player().getDuration());
        }
        if (exit && service() != null) PlaybackEventCollector.get().onStop(player());
        if (exit && isFinishing() && !isChangingConfigurations()) mOrigin.release();
    }


    // C101: creating PlayerManager + ExoPlayer inside PlaybackService.onCreate is a
    // multi-hundred-millisecond main-thread stall that freezes the loading spinner.
    // PlaybackActivity already ships this gate; waiting for the first frame lets the
    // spinner keep animating while the service is built.
    @Override
    protected boolean deferPlaybackServiceBinding() {
        return true;
    }

    @Override
    protected void onPrepare() {
        android.util.Log.d("VideoActivity", "onPrepare: setting Clock callback");
        setPlayerKernel();
        setDecode();
        setLut();
        setPosition();
        setSpeed();
        mClock.setCallback(this);
        requestIntroSkipPlan();
        refreshLyrics();
    }

    @Override
    protected void onPlayerRebuilt() {
        // 引擎重建＝新引擎的第一次渲染，首帧标志必须重来，否则上一轮的首帧会替新引擎收圈。
        // 等待起点由播放器按当前片源记账，这里不用管。
        playbackFirstFrameRendered = false;
        // 换内核重建＝Exo 播单里的下一项没了：短剧队列必须作废，否则播完仍屏蔽 legacy 切集。
        if (mShortDramaQueueSessionActive || mShortDramaQueuedEpisode != null) invalidateShortDramaQueue("player-rebuild");
        setPlayerKernel();
        setDecode();
        refreshControlDialog();
    }

    // 设置弹窗自己不会跟着引擎重建刷新，回退期间开着弹窗就会一直显示旧的内核/解码。
    private void refreshControlDialog() {
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment instanceof ControlDialog dialog) dialog.setPlayer();
        }
    }

    @Override
    protected void onTracksChanged() {
        refreshLyrics();
        setTrackVisible();
        mClock.setCallback(this);
        // 轨道要等新引擎 prepare 完才回来，重建那一刻按钮还是隐藏态，弹窗必须在这里再抄一次。
        refreshControlDialog();
    }

    @Override
    protected void onSubtitleSelected(Sub sub) {
        if (SubtitleRestoreCoordinator.remember(mHistory, sub)) syncHistory();
    }

    @Override
    protected void onTitlesChanged() {
        setTitleVisible();
        refreshControlDialog();
    }

    @Override
    protected void onError(String msg) {
        // 失败地址要在清场之前取：reset() 之后 spec 就没了，无法再判断这次失败的是不是音频文件。
        String failedUrl = player() == null ? "" : Objects.toString(player().getUrl(), "");
        if (NovelRouter.isPictureTextError(msg)) {
            // 图文帖：跟小说同形态——只在预览窗里显示站点给的那句说明，按确认键才进全屏阅读器。
            // 绝不在这里直接开阅读器：阅读器一返回，播放器又会拿到同一个结果、报同一个错，
            // 就会不停开新阅读器（只能杀进程）。
            showPictureTextPreview(NovelRouter.pictureTextNotice(mVod, msg));
            return;
        }
        if (mOrigin != null) {
            showOriginError(msg);
            return;
        }
        invalidateShortDramaQueue("error");
        recordPlayHealth(false, msg);
        subtitlePlaybackSession.stop(this);
        Track.delete(player().getKey());
        mClock.setCallback(null);
        clearLyrics();
        clearKaraokeState();
        mPlaybackRequestActive = false;
        mPlaybackPlayerStarted = false;
        // 起播失败：清掉一次性起播意图与已起播标记，否则之后每次取流都会被当成「用户主动起播」。
        mExplicitPlaybackRequest = false;
        mManualPlaybackStarted = false;
        updateVideoCover();
        player().resetTrack();
        player().reset();
        cancelKeySeek();
        player().stop();
        // Automatic line fallback continues in the same failed playback session.
        // Keep the remembered kernel, but recreate its engine so the next line cannot
        // inherit a decoder/Surface failure that audio-only playback can survive.
        applyHistoryPlayerKernel(true);
        // 音质档解不开（无损给的是酷我加密封装 .mflac）不是线路/内核问题：换引擎、重试都救不回来，
        // 只能降到下一档音质重播同一首。这里在错误页出来之前就接管，其余错误照旧走 showError→换源。
        if (tryQualityDowngrade(failedUrl, msg)) return;
        showError(msg);
        startFlow();
    }

    /**
     * 音质档解不开 → 降到下一档、重播同一首。
     *
     * <p>判据只用两个结构信号：<b>失败地址是音频文件</b>（{@link AudioUtil#isAudioUrl}，覆盖 .mflac/.flac/.mp3…）
     * 且<b>错误是「媒体解析失败」</b>（{@code error_play_stage_media}，即 mpv {@code unknown_format(-17)}／
     * Exo 容器不支持那一档）。这两条同时成立说明取址没问题、是封装本身解不开——日志里
     * 206 + Content-Length 正常、位置恒 0、时长未知，正是这个形态；
     * 而档位线路本来就是同一首歌的不同封装，降一档就是换一个能解的封装。
     *
     * <p>只碰音质档位线路：{@link QualityLineFallback#lower} 对非音质线路名返回 null，
     * 所以影视的多线路、字幕线路、解析线路都不受影响。
     *
     * <p>降档后会按站点记住这次能播的最高档（{@link QualityLineFallback#capTo}），
     * 下次进这个站的音乐直接按该档起播，不再每次都先撞一遍解不开的无损。
     */
    private boolean tryQualityDowngrade(String failedUrl, String msg) {
        if (qualityDowngradeSteps >= QualityLineFallback.MAX_STEPS) return false;
        if (mFlagAdapter == null || mFlagAdapter.getItemCount() == 0 || mEpisodeAdapter == null) return false;
        if (!TextUtils.equals(msg, getString(R.string.error_play_stage_media))) return false;
        if (!AudioUtil.isAudioUrl(failedUrl)) return false;
        Flag current = getFlag();
        if (current == null) return false;
        Flag target = QualityLineFallback.lower(mFlagAdapter.getItems(), current.getFlag());
        if (target == null) return false;
        // 换档后要播的必须是同一首歌：按歌名在目标档位线路里核对，核对不到就放弃降档（宁可报错也不串歌）。
        Episode playing = getEpisode();
        Episode song = QualityLineFallback.locate(current, playing, target);
        if (song == null) {
            SpiderDebug.log("playback-action", "quality downgrade skip site=%s from=%s to=%s song=%s reason=name-not-found",
                    getKey(), current.getFlag(), target.getFlag(), playing == null ? "" : playing.getName());
            return false;
        }
        qualityDowngradeSteps++;
        QualityLineFallback.capTo(getKey(), QualityLineFallback.rank(target.getFlag()));
        Notify.show(getString(R.string.play_quality_downgrade, target.getFlag()));
        selectFlag(target);
        mFlagAdapter.toggle(song);
        setEpisodeAdapter(target.getEpisodes());
        if (mEpisodeAdapter.getPosition() != RecyclerView.NO_POSITION) mBinding.episode.setSelectedPosition(mEpisodeAdapter.getPosition());
        // 核对结果：选中的是不是刚定位的那首（同歌名）。选错就当场能看出来，不必等用户听到串歌。
        Episode picked = getEpisode();
        SpiderDebug.log("playback-action", "quality downgrade site=%s from=%s to=%s step=%d song=%s picked=%s same=%b url=%s",
                getKey(), current.getFlag(), target.getFlag(), qualityDowngradeSteps,
                song.getName(), picked == null ? "" : picked.getName(),
                picked != null && TextUtils.equals(song.getName(), picked.getName()), failedUrl);
        onRefresh();
        return true;
    }

    @Override
    protected void onReload(String msg) {
        if (PlayerManager.RELOAD_VOD_QUEUE_REFUSED.equals(msg)) {
            mVodEpisodeQueue.failQueuedItem();
            return;
        }
        if (PlayerManager.RELOAD_PREPARED_REFUSED.equals(msg)) {
            if (player() != null && mViewModel != null && isOwner()
                    && player().isCurrentVodResult(mViewModel.getPlayer().getValue())) {
                if (mHistory != null && player().getPlayer() != null) {
                    long pos = player().getPosition();
                    if (pos > 0) mHistory.setPosition(pos);
                }
                resetNextEpisodePreload();
                onRefresh();
            }
            return;
        }
        recordPlayHealth(false, msg);
        if (PlayerManager.RELOAD_LUT_WARMUP.equals(msg)) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-ui", "auto refresh after lut warmup playback failure key=%s episode=%s", getKey(), getEpisode() == null ? null : getEpisode().getName());
            onRefresh();
            return;
        }
        super.onReload(msg);
    }

    @Override
    protected void onReclaim() {
        if (!canApplyPlayerResult()) return;
        cancelKeySeek();
        Result result = mViewModel.getPlayer().getValue();
        if (result != null) setPlayer(result);
    }

    @Override
    protected void onFirstFrameRendered() {
        playbackFirstFrameRendered = true;
        recordPlayHealth(true, "");
        PlayerManager current = service() == null ? null : player();
        SpiderDebug.log("playback", "first-frame duration=%d live=%b renderedForItem=%b localFlag=%b state=%d",
                current == null ? -1 : current.getDuration(),
                current != null && current.isLive(),
                current != null && current.hasRenderedFirstFrame(),
                playbackFirstFrameRendered,
                current == null ? -1 : current.getPlaybackState());
        // 「能不能收圈」不看这里：首帧是否属于当前这一路由播放器自己记账（换片源/换内核归零），
        // 宿主侧的布尔量会被上一路迟到的事件点亮，正是「黑屏、总时长 0 却收圈」的来源。
        if (canRevealPlaybackOnReady()) showPlaybackContent();
    }

    /**
     * 纯音频源的「能播」证据。
     *
     * <p>首帧那条成功记录只由 {@code onFirstFrameRendered} 给出，而播放器只认视频轨的首帧
     * （PlayerManager 里连视频轨都没有的「首帧」不算画面）。音频书/音频电台这类没有视频轨的源
     * 于是永远拿不到一次成功：可用性里 playFail 自己攒着、playSuccess 一直是 0，
     * 站点列表就一直是红点——明明已经能正常出声。
     *
     * <p>这里只补健康记录这一条证据，不动首帧与收圈判据：音频轨在、没有视频轨、
     * READY 且已经播过 0 秒以上，才算「能播」。有视频轨的源仍以真实首帧为准，不会提前判绿。
     */
    private void recordAudioPlaybackHealth() {
        if (playHealthRecorded || playbackFirstFrameRendered) return;
        PlayerManager manager = service() == null ? null : player();
        if (manager == null) return;
        if (manager.getPlaybackState() != Player.STATE_READY) return;
        if (manager.getPosition() <= 0) return;
        androidx.media3.common.Tracks tracks;
        try {
            tracks = manager.getCurrentTracks();
        } catch (Throwable ignored) {
            return;
        }
        if (tracks == null || !tracks.containsType(C.TRACK_TYPE_AUDIO)) return;
        if (tracks.containsType(C.TRACK_TYPE_VIDEO)) return;
        recordPlayHealth(true, "");
    }

    @Override
    protected History getPlaybackHistory() {
        return mHistory;
    }

    @Override
    protected void onStateChanged(int state) {
        if (state == Player.STATE_READY) renewAutoDanmaku();
        switch (state) {
            case Player.STATE_BUFFERING:
                // 缓冲/卡顿时挂起后台抽帧，别和播放抢带宽
                TrickplayStore.setPlayerBusy(true);
                // 例外：已缓冲范围内的跳转本身就在百毫秒级完成，这次 BUFFERING 只是过场，
                // 亮圈会变成「画面在放、圈还在转」，所以抑制窗内不显示；无缝换集同理。
                if (!isSeekProgressSuppressed() && !isSeamlessEpisodeTransition()) showProgress();
                break;
            case Player.STATE_READY:
                if (mPlaybackRequestActive && !mPlaybackPlayerStarted) break;
                mPlaybackRequestActive = false;
                mPlaybackPlayerStarted = false;
                mClock.setCallback(this);
                mKaraokeResultShown = false;
                // seek 窗口未关时不能因为一次 READY 读数就收圈：引擎在 seek 真正生效前
                // 仍可能宣称 READY，那正是「拖拽后先卡画面」的那一帧。圈已由 onSeekStarted
                // 亮起，这里不收它就仍在屏上，由最小可见计时器与网速 ticker 收尾。
                if (canRevealPlaybackOnReady()) showPlaybackContent();
                // 起播不卡之后就在后台把缩略图抽出来（先抽片头应急段），不必等第一次快进
                TrickplayStore.setPlayerBusy(false);
                TrickplayStore.startBackground(this, player().getUrl(), player().getHeaders(), player().getDuration());
                refreshLyrics();
                player().reset();
                applyShortDramaMode();
                requestIntroSkipPlan();
                applyAutoIntroSkip();
                setAdFeedbackVisible(); // 播放地址确定后按格式刷新"有广告"按钮
                if (!mShortDramaQueueSessionActive) beginShortDramaQueue();
                updateVideoCover();
                // 首帧回调可能早于历史就绪或 Surface 尚未可抓帧，READY 后再补一次；
                // 截图任务自身有 key/次数去重，不会重复落库。
                scheduleWebHomeSnapshot();
                break;
            case Player.STATE_ENDED:
                if (mShortDramaQueue.shouldSuppressLegacyAutoAdvance()) {
                    if (SpiderDebug.isEnabled()) SpiderDebug.log("short-drama-queue", "ended queued=%s fallbackUsed=%s", mShortDramaQueuedEpisode != null, mShortDramaQueueFallbackUsed);
                    scheduleShortDramaEndedFallback();
                    break;
                }
                boolean terminalFullscreen = isFullscreen() && !isInPictureInPictureMode() && !mAudioStageVisible
                        && mEpisodeAdapter.getItemCount() > 0 && !hasNextEpisode();
                checkEnded(true);
                if (terminalFullscreen) {
                    showControl(getFocus2());
                    App.removeCallbacks(mR1);
                }
                break;
        }
    }

    @Override
    public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
        super.onMediaItemTransition(mediaItem, reason);
        onShortDramaMediaItemTransition(mediaItem, reason);
    }

    @Override
    protected void onPlayerPositionDiscontinuity(Player.PositionInfo oldPosition,
                                                   Player.PositionInfo newPosition,
                                                   int reason) {
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                && mShortDramaQueue.shouldSuppressLegacyAutoAdvance()) {
            mShortDramaTransitionPositionMs = oldPosition == null
                    ? C.TIME_UNSET : Math.max(0L, oldPosition.positionMs);
            mShortDramaTransitionDurationMs = player() == null
                    ? C.TIME_UNSET : player().getDuration();
        }
    }

    @Override
    protected void onPlayingChanged(boolean isPlaying) {
        if (isPlaying) warmTrickplayAspect();
        if (!isPlaying && isPaused()) cancelKeySeek();
        syncKaraokePosition();
        checkAudioPlayImg(isPlaying);
        if (isPlaying) {
            hideCenter();
        } else if (isPaused()) {
            if (isFullscreen()) showInfo();
            else hideInfo();
        }
    }

    @Override
    protected void onSizeChanged(VideoSize size) {
        if (isFinishing() || isDestroyed()) return;
        applyResizeMode(getScale());
        applyVideoRotation();
        mBinding.widget.size.setText(player().getSizeText());
    }

    @Override
    protected void onSurfaceAttached() {
        if (isFinishing() || isDestroyed()) return;
        applyResizeMode(getScale());
        applyVideoRotation();
    }

    /**
     * 判断当前能否收掉 seek 期间挂起的加载圈。
     *
     * <p>拖拽进度时 {@code onSeekStarted()} 先亮圈，随后才把 seek 交给控制器。这中间引擎仍
     * 报告 READY，于是挂在网速 ticker 上的兜底收口会在 seek 真正生效前把圈收掉——现象就是
     * 「拖拽后大概率看不到加载中/网速」。窗口打开期间必须先满过最小可见时长，且播放器确实已
     * READY 且不在真实加载阻塞中，才允许收口。窗口没关时圈就一直留着，由每秒一跳的网速
     * ticker 继续重判，不会自己冒出重试循环。
     */
    private boolean canHideLocalSeekProgress() {
        if (!mSeekProgressPending) return true;
        // 不认「READY」这个读数：引擎会在 seek 尚未生效时就报 READY（假 READY）。
        // 唯一可信的生效证据是播放位置真的落到了目标上。
        if (!isSeekTargetReached()) return false;
        return service() != null
                && player() != null
                && !player().isReleased()
                && !player().isEmpty()
                // 位置落到目标不等于能看见：起播的续播跳转一上来位置就等于目标，
                // 此时画面还是黑的，圈得留着。
                && player().hasRenderedFirstFrame()
                // 上面那条只证明「这个片源渲染过帧」，seek 之前渲染的帧同样满足它。跳转后
                // 画面要等目标位置的数据解码出来，这中间收圈就是「圈没了、画面还定在旧帧」。
                && player().hasRenderedFrameSince(mSeekProgressStartedAtMs)
                && player().getPlaybackState() == Player.STATE_READY
                && (!player().isLoading() || player().isPlaying());
    }

    /** 播放位置是否已经落到（或越过）本次跳转目标，而不是停在旧位置。 */
    private boolean isSeekTargetReached() {
        if (mSeekProgressTargetMs == C.TIME_UNSET) return true;
        if (player() == null || player().isReleased()) return true;
        long position = player().getPosition();
        return mSeekProgressForward
                ? position >= mSeekProgressTargetMs - SEEK_PROGRESS_REACH_TOLERANCE_MS
                : position <= mSeekProgressTargetMs + SEEK_PROGRESS_REACH_TOLERANCE_MS;
    }

    /** 目标是否落在当前已缓冲（含磁盘缓存）范围内：这类跳转不需要等网络。 */
    private boolean isBufferedSeekTarget(long targetMs) {
        if (player() == null || player().isReleased() || player().isEmpty()) return false;
        long position = player().getPosition();
        return targetMs >= position && targetMs <= position + player().getBufferedDuration();
    }

    private boolean isSeekProgressSuppressed() {
        return mSeekProgressPending || SystemClock.elapsedRealtime() < mSeekProgressSuppressedUntilMs;
    }

    private void onSeekProgressCeiling() {
        if (!mSeekProgressPending) return;
        PlayerManager current = service() == null ? null : player();
        SpiderDebug.log("playback", "seek-progress ceiling target=%d position=%d state=%d loading=%b duration=%d firstFrame=%b reArms=%d",
                mSeekProgressTargetMs,
                current == null ? -1 : current.getPosition(),
                current == null ? -1 : current.getPlaybackState(),
                current != null && current.isLoading(),
                current == null ? -1 : current.getDuration(),
                playbackFirstFrameRendered,
                mSeekProgressCeilingReArms);
        // 首帧还没出来：这时引擎就是没画面，3 秒到点收圈只会「圈没了、画面还是黑的」。
        // 给它有限次重挂，等首帧或时长恢复再走正常判据。
        if (current != null && !current.isReleased() && !current.isEmpty()
                && !current.hasRenderedFirstFrame()
                && mSeekProgressCeilingReArms < MAX_SEEK_PROGRESS_CEILING_REARMS) {
            mSeekProgressCeilingReArms++;
            SpiderDebug.log("playback", "seek-progress ceiling re-arm reArms=%d", mSeekProgressCeilingReArms);
            App.post(mSeekProgressCeiling, SEEK_PROGRESS_CEILING_MS);
            return;
        }
        closeSeekProgress("ceiling");
    }

    private void closeSeekProgress(String reason) {
        App.removeCallbacks(mSeekProgressFallback, mSeekProgressCeiling);
        mSeekProgressPending = false;
        mSeekProgressStartedAtMs = 0;
        mSeekProgressCeilingReArms = 0;
        SpiderDebug.log("playback", "seek-progress close reason=%s target=%d", reason, mSeekProgressTargetMs);
        showPlaybackContent();
    }

    private void hideSeekProgressIfReady() {
        if (!mSeekProgressPending) return;
        if (service() == null || player() == null || player().isReleased() || player().isEmpty()) return;
        if (!isOwner()) return;
        if (canHideLocalSeekProgress()) {
            closeSeekProgress("reached");
            return;
        }
        // 不挂在一秒一跳的网速 ticker 上：位置一落到目标就要能收，否则最快也要多等一跳。
        App.post(mSeekProgressFallback, SEEK_PROGRESS_RECHECK_MS);
    }

    /**
     * 加载圈的兜底收口。
     *
     * <p>正常路径在 {@code STATE_READY} 分支收圈；这里保留 owner 校验，避免旧会话的播放器
     * 状态收掉当前条目的加载态。控制器晚绑定导致正常 READY 回调已经错过时，由
     * {@link #onControllerReadyReconciled()} 直接补发收口。要求 {@code !isEmpty()}，避免详情
     * 尚未加载完（播放器还空着）时把详情页自己的加载态误收。
     *
     * <p>挂在 mR3（网速刷新，圈可见时每秒一跳）上，圈不可见时该循环本就已停，无额外开销。
     */
    private void hidePlaybackProgressIfStale() {
        if (mBinding.progress.getRoot().getVisibility() != View.VISIBLE) return;
        if (mPlaybackRequestActive && !mPlaybackPlayerStarted) return;
        if (service() == null || player() == null || player().isReleased() || player().isEmpty()) return;
        if (!isOwner()) return;
        if (player().getPlaybackState() != Player.STATE_READY) return;
        if (!canRevealPlaybackOnReady()) return;
        showPlaybackContent();
    }

    /**
     * READY 能不能收圈，要按「画面是否真的出来了」判。
     *
     * <p>{@code STATE_READY} 只说明引擎认为时间线可播：HLS 的 manifest 解析完就会 READY，
     * 此时首个分片可能还在路上，首帧没渲染。旧判据只看 READY 就收圈，于是出现「圈转一下
     * 就消失、画面还是黑的，一直空等到缓冲停滞看门狗超时才弹错」。
     *
     * <p>判据的顺序：渲染过首帧、且此刻不在补缓冲就收；总时长还是 0 时一律不收（时间线没建立，
     * 画面不可能出来）；预览位没要求播放、已播完，都不必再等帧，直接收；其余继续转圈。
     *
     * <p>「渲染过首帧」只证明这个片源能解码，不证明现在有画面：首帧回调常常早于 READY，
     * 之后引擎还在 BUFFERING 等后续数据，这时收圈就是「圈先消失、画面定在那一帧不动」——
     * 用户看到的是卡住却没有加载提示。所以 BUFFERING 期间一律不放行。
     *
     * <p>兜底放行只在「引擎自认就绪、没在加载、正在播」却仍然没有帧时生效（纯音频流、渲染器故障），
     * 计时由播放器按当前片源记账（{@code PlayerManager#getFirstFrameWaitElapsedMs()}）——
     * 还在 loading / buffering 就放行，正是「圈先消失、画面继续黑着」的来源。
     *
     * <p>不要拿「播放头动了」当判据：续播位置本来就不为 0，READY 那一刻位置就已经是
     * 历史进度，据此收圈必然提前。
     */
    private boolean canRevealPlaybackOnReady() {
        if (!canHideLocalSeekProgress()) return false;
        PlayerManager current = service() == null ? null : player();
        if (current == null || current.isReleased() || current.isEmpty()) return false;
        // 首帧证据来自播放器本身、且按当前媒体项记账：换片源/换内核已归零，直播（时长未知）
        // 只要引擎回报了首帧就照样收圈。宿主侧那个布尔量不参与判断。
        // 但首帧回调可以早于 READY：那一刻引擎往往还在 BUFFERING 补后续数据，画面是定住的。
        // 此时收圈就是「圈没了、画面不动」，所以补缓冲期间不放行，交给 READY 那一跳再收。
        if (current.hasRenderedFirstFrame() && current.getPlaybackState() != Player.STATE_BUFFERING) return true;
        // 总时长还是 0 = 时间线都没建立，这时候不可能已经有画面；在此收圈必然黑屏空等。
        if (current.getDuration() <= 0) {
            SpiderDebug.log("playback", "reveal hold reason=no-duration state=%d loading=%b pwr=%b",
                    current.getPlaybackState(), current.isLoading(), current.isPlayWhenReady());
            return false;
        }
        // 发起方就没要求自动播放（预览位）：不会有帧出来，圈挂着只是挡住内容。
        if (!current.isPlayRequested() && !current.isPlaying()) {
            SpiderDebug.log("playback", "reveal reason=play-not-requested duration=%d state=%d",
                    current.getDuration(), current.getPlaybackState());
            return true;
        }
        // 已经播完（ENDED）：再等也没有帧。
        if (current.getPlaybackState() == Player.STATE_ENDED) return true;
        // 首帧兜底只给「引擎自认就绪、没在加载、正在播」却仍然没有帧的情况（纯音频流、
        // 渲染器故障）：那时才有理由认为画面不会来了。起播/换源还在 loading、buffering 时
        // 放行等于「圈先消失、画面还是黑的」——这正是时有时无的那一半。计时按当前片源算，
        // 换源/重试会重置，不会把上一路的等待时长累加进来。
        long waitingMs = current.getFirstFrameWaitElapsedMs();
        if (current.getPlaybackState() == Player.STATE_READY && !current.isLoading()
                && current.isPlaying() && waitingMs >= REVEAL_FIRST_FRAME_TIMEOUT_MS) {
            SpiderDebug.log("playback", "reveal reason=first-frame-timeout duration=%d state=%d loading=%b waitMs=%d",
                    current.getDuration(), current.getPlaybackState(), current.isLoading(), waitingMs);
            return true;
        }
        SpiderDebug.log("playback", "reveal hold reason=wait-first-frame duration=%d state=%d loading=%b playing=%b waitMs=%d",
                current.getDuration(), current.getPlaybackState(), current.isLoading(), current.isPlaying(), waitingMs);
        return false;
    }

    @Override
    protected void onControllerReadyReconciled() {
        // 控制器就绪只代表能读播放器状态，不代表画面已经出来：这里同样按首帧判，否则
        // 起播阶段一建好控制器就把圈收掉，画面还是黑的（续播位置不为 0 时尤其明显）。
        if (canRevealPlaybackOnReady()) showPlaybackContent();
    }

    @Override
    protected void onSeekStarted(long targetMs) {
        // 基类共享 seek 状态机（上游）与本页 seek 窗口并存：本页入口先把它清掉，
        // 否则基类的 pending 会让 showProgress() 前置门 canShowSeekProgress() 把本页的圈挡回去。
        cancelSeekProgress();
        App.removeCallbacks(mSeekProgressFallback, mSeekProgressCeiling);
        // 用户自己拖/点了跳转，就取消启动时的「续播位置」：以前这条在 READY 后仍会再跳一次，
        // 把刚跳好的位置拉回原处（屏显到了、画面却还在原位）。
        tmdbHistoryResumePending = false;
        previewCommitTarget = C.TIME_UNSET;
        mSeekProgressPending = false;
        mSeekProgressStartedAtMs = 0;
        mSeekProgressTargetMs = targetMs;
        if (targetMs != C.TIME_UNSET && isBufferedSeekTarget(targetMs)) {
            // 目标已在缓冲范围内：引擎只需要解码，实测百毫秒级。不开窗、也不让随后的
            // BUFFERING 把圈闪出来——画面在放的时候不该有圈。
            mSeekProgressForward = true;
            mSeekProgressSuppressedUntilMs = SystemClock.elapsedRealtime() + SEEK_PROGRESS_SUPPRESS_MS;
            SpiderDebug.log("playback", "seek-progress skip target=%d position=%d buffered=%d",
                    targetMs, player() == null ? -1 : player().getPosition(),
                    player() == null ? -1 : player().getBufferedDuration());
            return;
        }
        mSeekProgressSuppressedUntilMs = 0;
        mSeekProgressForward = targetMs == C.TIME_UNSET || player() == null || targetMs >= player().getPosition();
        // 窗口必须在 showProgress() 之前打开：它内部会立刻投递网速 ticker，
        // 那个 ticker 的兜底收口会读到尚未开始 seek 的 READY。
        mSeekProgressPending = true;
        mSeekProgressCeilingReArms = 0;
        mSeekProgressStartedAtMs = SystemClock.elapsedRealtime();
        showProgress();
        App.post(mSeekProgressFallback, SEEK_PROGRESS_RECHECK_MS);
        App.post(mSeekProgressCeiling, SEEK_PROGRESS_CEILING_MS);
    }

    protected void onSeekProgressVisibilityChanged(boolean visible) {
        if (visible) showProgress();
        else showPlaybackContent();
    }

    @Override
    public void onSubtitleClick() {
        SubtitleDialog.create().view(mBinding.exo.getSubtitleView()).player(player()).search(this::showSubtitleSearch).show(this);
        App.post(this::hideControl, 100);
    }

    private void showSubtitleSearch() {
        SubtitleSearchDialog.create().player(player()).show(this);
    }

    @Override
    public void onTimeChanged(long time) {
        updateNextEpisodePreload();
        // 纯音频源没有视频首帧，可用性成功只能靠「音频轨已在推进」这条证据补（每次起播只记一次）。
        recordAudioPlaybackHealth();
        android.util.Log.d("VideoActivity", "onTimeChanged: isOwner=" + isOwner() + " mHistory=" + (mHistory != null));
        if (!isOwner() || mHistory == null) return;
        refreshMpvDecodeText();
        long position, duration;
        mHistory.setCreateTime(time);
        if (hasDiscNavigationTimeline()) {
            if (canSavePlaybackHistory(mHistory) && mHistory.canSync()) syncHistory();
            return;
        }
        updatePlaybackHistoryPosition();
        syncKaraokePosition();
        if (mLyrics != null) mLyrics.update(player());
        if (mKaraoke != null) mKaraoke.update(player(), mLyrics == null ? null : mLyrics.getLines());
        position = mHistory.getPosition();
        duration = mHistory.getDuration();
        android.util.Log.d("VideoActivity", "onTimeChanged: position=" + position + " duration=" + duration + " canSave=" + mHistory.canSave());
        PlaybackEventCollector.get().onProgress(mHistory, player());
        if (mHistory.canSave() && mHistory.canSync()) syncHistory();
        if (applyAutoIntroSkip()) return;
        if (mHistory.isEndingReached(position, duration)) {
            checkEnded(false);
        }
    }

    private void updatePlaybackHistoryPosition() {
        if (mHistory == null || tmdbHistoryResumePending) return;
        if (hasDiscNavigationTimeline()) return;
        long position = player().getPosition();
        long duration = player().getDuration();
        if (position > 0) mHistory.setPosition(position);
        if (duration > 0) mHistory.setDuration(duration);
        PlaybackEventCollector.get().updateHistory(mHistory);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (isRedirect()) return;
        if (event.getType() == RefreshEvent.Type.DETAIL) getDetail(true);
        else if (event.getType() == RefreshEvent.Type.PLAYER) onRefresh();
        else if (event.getType() == RefreshEvent.Type.VOD_CORE) {
            if (!isCurrentVodEvent(event.getVod())) {
                SpiderDebug.log("tmdb-tv", "drop stale vod event current=%s/%s event=%s/%s", getKey(), getId(), event.getVod() == null ? "" : event.getVod().getSiteKey(), event.getVod() == null ? "" : event.getVod().getId());
                return;
            }
            queueTmdbBind(event.getVod());
            updateEpisodeSeasonContext();
            updateFocus();
            maybeShowPendingTmdbSeasonDialog();
        }
        else if (event.getType() == RefreshEvent.Type.VOD_RECOMMENDATIONS) {
            if (!isCurrentVodEvent(event.getVod())) return;
            refreshTmdbRecommendations();
        }
        else if (event.getType() == RefreshEvent.Type.VOD_PERSONAL) {
            if (!isCurrentVodEvent(event.getVod())) return;
            refreshTmdbPersonalRecommendations();
        }
        else if (event.getType() == RefreshEvent.Type.VOD_EPISODE_TITLES) {
            if (!isCurrentVodEvent(event.getVod())) return;
            mergeTmdbEpisodeMetadata(event.getVod());
            refreshTmdbEpisodeTitles();
        }
        else if (event.getType() == RefreshEvent.Type.VOD_RELATED_VIDEOS) {
            if (!isCurrentVodEvent(event.getVod())) return;
            refreshTmdbRelatedVideos();
        }
        else if (event.getType() == RefreshEvent.Type.SUBTITLE) player().setSub(Sub.from(event.getPath()));
        else if (event.getType() == RefreshEvent.Type.DANMAKU) {
            invalidateAutoDanmaku();
            player().reloadDanmaku(Danmaku.from(event.getPath()));
        }
        else if (event.getType() == RefreshEvent.Type.HISTORY) refreshPersonalRecommendationsForHistory();
    }

    private boolean isCurrentVodEvent(Vod item) {
        return VodEventGuard.matches(item, getKey(), getId(), mVod == null ? "" : mVod.getId());
    }

    private void loadNativePersonalRecommendations(Vod item) {
        if (isPlaybackExiting() || isFinishing() || isDestroyed()) return;
        mPersonalRecommendationTasks.cancelAll();
        int generation = ++mPersonalRecommendationGeneration;
        if (runtimeSourceOnly || !Setting.isPersonalRecommendation()) {
            clearNativePersonalRecommendations();
            return;
        }
        clearNativePersonalRecommendations();
        mPersonalRecommendationTasks.submit(() -> {
            PersonalRecommendationService.RecommendationPages recommendations = PersonalRecommendationService.RecommendationPages.empty();
            PersonalRecommendationService service = new PersonalRecommendationService();
            try {
                recommendations = service.loadPage(item, null, null, 0, PersonalRecommendationService.DEFAULT_PAGE_SIZE);
            } catch (Throwable e) {
                SpiderDebug.log("personal-rec", "tv native core failed error=%s", e.getMessage());
            }
            if (Thread.currentThread().isInterrupted()) return;
            PersonalRecommendationService.RecommendationPages loaded = recommendations;
            runOnUiThread(() -> {
                if (isPlaybackExiting() || isFinishing() || isDestroyed() || generation != mPersonalRecommendationGeneration) return;
                bindNativePersonalRecommendations(loaded);
            });
            if (Thread.currentThread().isInterrupted()) return;
            service.enrichTmdbPageRatingsAsync(loaded.getTmdb(), enriched -> applyNativePersonalTmdbRatings(enriched, generation));
        });
        mPersonalRecommendationTasks.submit(() -> {
            PersonalRecommendationService.RecommendationPage page;
            try {
                page = new PersonalRecommendationService().loadAiPage(item, null, PersonalRecommendationService.DEFAULT_PAGE_SIZE);
            } catch (Throwable e) {
                SpiderDebug.log("personal-rec", "tv native ai failed error=%s", e.getMessage());
                page = PersonalRecommendationService.RecommendationPage.empty("");
            }
            if (Thread.currentThread().isInterrupted()) return;
            PersonalRecommendationService.RecommendationPage loaded = page;
            runOnUiThread(() -> {
                if (isPlaybackExiting() || isFinishing() || isDestroyed() || generation != mPersonalRecommendationGeneration) return;
                bindNativePersonalAiRecommendation(loaded);
            });
        });
    }

    private void bindNativePersonalRecommendations(PersonalRecommendationService.RecommendationPages recommendations) {
        mNativePersonalTmdbPage = recommendations == null ? PersonalRecommendationService.RecommendationPage.empty("") : recommendations.getTmdb();
        mNativePersonalDoubanPage = recommendations == null ? PersonalRecommendationService.RecommendationPage.empty("") : recommendations.getDouban();
        boolean hasTmdb = bindRecommendationGrid(mBinding.tmdbPersonalTmdbRecommendations, mBinding.tmdbPersonalTmdbRecommendationsLabel, mNativePersonalTmdbPage.getItems(), RecommendationRow.PERSONAL_TMDB);
        boolean hasDouban = bindRecommendationGrid(mBinding.tmdbPersonalDoubanRecommendations, mBinding.tmdbPersonalDoubanRecommendationsLabel, mNativePersonalDoubanPage.getItems(), RecommendationRow.PERSONAL_DOUBAN);
        boolean hasAi = mNativePersonalAiPage != null && !mNativePersonalAiPage.getItems().isEmpty();
        setNativePersonalRecommendationFocus(hasTmdb, hasDouban, hasAi);
    }

    private void bindNativePersonalAiRecommendation(PersonalRecommendationService.RecommendationPage page) {
        mNativePersonalAiPage = page == null ? PersonalRecommendationService.RecommendationPage.empty("") : page;
        boolean hasTmdb = mNativePersonalTmdbPage != null && !mNativePersonalTmdbPage.getItems().isEmpty();
        boolean hasDouban = mNativePersonalDoubanPage != null && !mNativePersonalDoubanPage.getItems().isEmpty();
        boolean hasAi = bindRecommendationGrid(mBinding.tmdbPersonalAiRecommendations, mBinding.tmdbPersonalAiRecommendationsLabel, mNativePersonalAiPage.getItems(), RecommendationRow.PERSONAL_AI);
        setNativePersonalRecommendationFocus(hasTmdb, hasDouban, hasAi);
    }

    private void applyNativePersonalTmdbRatings(PersonalRecommendationService.RecommendationPage page, int generation) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || generation != mPersonalRecommendationGeneration || page == null) return;
            List<TmdbItem> current = new ArrayList<>();
            if (mPersonalTmdbObjectAdapter != null) {
                for (int index = 0; index < mPersonalTmdbObjectAdapter.size(); index++) {
                    Object item = mPersonalTmdbObjectAdapter.get(index);
                    if (item instanceof TmdbItem) current.add((TmdbItem) item);
                }
            }
            if (mPersonalTmdbObjectAdapter == null) return;
            boolean changed = com.fongmi.android.tv.ui.helper.TmdbUIAdapter.mergeRecommendationRatings(current, page.getItems());
            mNativePersonalTmdbPage = page.withItems(current);
            if (changed && mPersonalTmdbObjectAdapter != null) {
                for (int index = 0; index < Math.min(current.size(), mPersonalTmdbObjectAdapter.size()); index++) {
                    mPersonalTmdbObjectAdapter.replace(index, current.get(index));
                }
            }
        });
    }

    private boolean bindTmdbVideoGrid(HorizontalGridView grid, View label, List<TmdbVideo> items) {
        if (items == null || items.isEmpty()) {
            grid.setAdapter(null);
            grid.setVisibility(View.GONE);
            label.setVisibility(View.GONE);
            return false;
        }
        ArrayObjectAdapter adapter = new ArrayObjectAdapter(new com.fongmi.android.tv.ui.presenter.TmdbVideoPresenter(this::onTmdbRelatedVideoClick));
        adapter.addAll(0, items);
        grid.setAdapter(new ItemBridgeAdapter(adapter));
        grid.setVisibility(View.VISIBLE);
        label.setVisibility(View.VISIBLE);
        return true;
    }

    private void onTmdbRelatedVideoClick(TmdbVideo item) {
        TmdbVideoPlayback.play(this, item);
    }

    private boolean bindRecommendationGrid(HorizontalGridView grid, View label, List<TmdbItem> items) {
        return bindRecommendationGrid(grid, label, items, RecommendationRow.NONE);
    }

    private boolean bindRecommendationGrid(HorizontalGridView grid, View label, List<TmdbItem> items, RecommendationRow row) {
        if (items == null || items.isEmpty()) {
            grid.setVisibility(View.GONE);
            label.setVisibility(View.GONE);
            rememberRecommendationAdapter(row, null);
            if (row == RecommendationRow.PERSONAL_AI) showAiRecommendationReason(null, false);
            return false;
        }
        com.fongmi.android.tv.ui.presenter.TmdbRecommendationPresenter presenter;
        if (row == RecommendationRow.PERSONAL_AI) {
            presenter = new com.fongmi.android.tv.ui.presenter.TmdbRecommendationPresenter(this::onTmdbRecommendationClick, item -> onRecommendationLongClick(item, "ai"), this::onAiRecommendationFocus);
        } else if (row == RecommendationRow.PERSONAL_TMDB) {
            presenter = new com.fongmi.android.tv.ui.presenter.TmdbRecommendationPresenter(this::onTmdbRecommendationClick, item -> onRecommendationLongClick(item, "tmdb"), null);
        } else if (row == RecommendationRow.PERSONAL_DOUBAN) {
            presenter = new com.fongmi.android.tv.ui.presenter.TmdbRecommendationPresenter(this::onTmdbRecommendationClick, item -> onRecommendationLongClick(item, "douban"), null);
        } else if (row == RecommendationRow.RECOMMENDATIONS) {
            presenter = new com.fongmi.android.tv.ui.presenter.TmdbRecommendationPresenter(this::onTmdbRecommendationClick, item -> onRecommendationLongClick(item, "related"), null);
        } else {
            presenter = new com.fongmi.android.tv.ui.presenter.TmdbRecommendationPresenter(this::onTmdbRecommendationClick);
        }
        ArrayObjectAdapter adapter = new ArrayObjectAdapter(presenter);
        adapter.addAll(0, items);
        grid.setAdapter(new ItemBridgeAdapter(adapter));
        rememberRecommendationAdapter(row, adapter);
        grid.setVisibility(View.VISIBLE);
        label.setVisibility(View.VISIBLE);
        return true;
    }

    private void hideNativePersonalRecommendations() {
        mPersonalRecommendationGeneration++;
        mPersonalRecommendationTasks.cancelAll();
        clearNativePersonalRecommendations();
    }

    private void clearNativePersonalRecommendations() {
        mNativePersonalTmdbPage = null;
        mNativePersonalDoubanPage = null;
        mNativePersonalAiPage = null;
        mNativePersonalTmdbLoading = false;
        mNativePersonalDoubanLoading = false;
        mPersonalTmdbObjectAdapter = null;
        mPersonalDoubanObjectAdapter = null;
        mPersonalAiObjectAdapter = null;
        mBinding.tmdbPersonalTmdbRecommendations.setVisibility(View.GONE);
        mBinding.tmdbPersonalTmdbRecommendationsLabel.setVisibility(View.GONE);
        mBinding.tmdbPersonalDoubanRecommendations.setVisibility(View.GONE);
        mBinding.tmdbPersonalDoubanRecommendationsLabel.setVisibility(View.GONE);
        mBinding.tmdbPersonalAiRecommendations.setVisibility(View.GONE);
        mBinding.tmdbPersonalAiRecommendationsLabel.setVisibility(View.GONE);
        showAiRecommendationReason(null, false);
        setNativePersonalRecommendationFocus(false, false, false);
    }

    private boolean onRecommendationLongClick(TmdbItem item, String source) {
        com.fongmi.android.tv.ui.dialog.AiRecommendationInfoDialog.show(this, item, source, this::onRecommendationNotInterested);
        return true;
    }

    private void onRecommendationNotInterested(TmdbItem item) {
        if (mTmdbUIAdapter != null) mTmdbUIAdapter.removeRecommendation(item);
        if (mTmdbRecommendationsObjectAdapter != null) mTmdbRecommendationsObjectAdapter.remove(item);
        if (mPersonalTmdbObjectAdapter != null) mPersonalTmdbObjectAdapter.remove(item);
        if (mPersonalDoubanObjectAdapter != null) mPersonalDoubanObjectAdapter.remove(item);
        if (mPersonalAiObjectAdapter != null) mPersonalAiObjectAdapter.remove(item);
        showAiRecommendationReason(item, false);
        if (mVod != null) loadNativePersonalRecommendations(mVod);
    }

    private void onAiRecommendationFocus(TmdbItem item, boolean focused) {
        showAiRecommendationReason(item, focused);
    }

    private void showAiRecommendationReason(TmdbItem item, boolean focused) {
        String text = item == null ? "" : item.getRecommendationReason();
        if (TextUtils.isEmpty(text) && item != null) text = item.getOverview();
        if (!focused || TextUtils.isEmpty(text)) {
            mBinding.tmdbPersonalAiReason.setVisibility(View.GONE);
            mBinding.tmdbPersonalAiReason.setText("");
            return;
        }
        mBinding.tmdbPersonalAiReason.setText(getString(R.string.ai_recommendation_reason_preview, text));
        mBinding.tmdbPersonalAiReason.setVisibility(View.VISIBLE);
    }

    private void setNativePersonalRecommendationFocus(boolean hasTmdb, boolean hasDouban, boolean hasAi) {
        int next = hasTmdb ? R.id.tmdbPersonalTmdbRecommendations : hasDouban ? R.id.tmdbPersonalDoubanRecommendations : hasAi ? R.id.tmdbPersonalAiRecommendations : R.id.flag;
        setDetailButtonsNextFocus(next);
        mBinding.tmdbPersonalTmdbRecommendations.setNextFocusDownId(hasDouban ? R.id.tmdbPersonalDoubanRecommendations : hasAi ? R.id.tmdbPersonalAiRecommendations : R.id.flag);
        mBinding.tmdbPersonalDoubanRecommendations.setNextFocusDownId(hasAi ? R.id.tmdbPersonalAiRecommendations : R.id.flag);
        mBinding.tmdbPersonalAiRecommendations.setNextFocusDownId(R.id.flag);
        applyTmdbRowFocusChain();
    }

    private void attachRecommendationLazyLoader(HorizontalGridView grid, RecommendationRow row) {
        grid.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                RecyclerView.Adapter<?> adapter = parent.getAdapter();
                if (adapter == null || position < 0 || adapter.getItemCount() - position > 4) return;
                loadMoreRecommendationRow(row);
            }
        });
    }

    private void loadMoreRecommendationRow(RecommendationRow row) {
        if (row == RecommendationRow.RECOMMENDATIONS) {
            if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded() || mTmdbRecommendationsLoading || !mTmdbUIAdapter.hasMoreRecommendations()) return;
            mTmdbRecommendationsLoading = true;
            mTmdbUIAdapter.loadMoreRecommendations(changed -> {
                mTmdbRecommendationsLoading = false;
                if (changed) appendLeanbackItems(mTmdbRecommendationsObjectAdapter, mTmdbUIAdapter.getRecommendations());
            });
            return;
        }
        if (mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            loadMoreTmdbPersonalRecommendationRow(row);
        } else {
            loadMoreNativePersonalRecommendations(row == RecommendationRow.PERSONAL_TMDB);
        }
    }

    private void loadMoreTmdbPersonalRecommendationRow(RecommendationRow row) {
        if (row == RecommendationRow.PERSONAL_TMDB) {
            if (mPersonalTmdbLoading || !mTmdbUIAdapter.hasMorePersonalTmdbRecommendations()) return;
            mPersonalTmdbLoading = true;
            mTmdbUIAdapter.loadMorePersonalTmdbRecommendations(changed -> {
                mPersonalTmdbLoading = false;
                if (changed) appendLeanbackItems(mPersonalTmdbObjectAdapter, mTmdbUIAdapter.getPersonalTmdbRecommendations());
            });
        } else if (row == RecommendationRow.PERSONAL_DOUBAN) {
            if (mPersonalDoubanLoading || !mTmdbUIAdapter.hasMorePersonalDoubanRecommendations()) return;
            mPersonalDoubanLoading = true;
            mTmdbUIAdapter.loadMorePersonalDoubanRecommendations(changed -> {
                mPersonalDoubanLoading = false;
                if (changed) appendLeanbackItems(mPersonalDoubanObjectAdapter, mTmdbUIAdapter.getPersonalDoubanRecommendations());
            });
        } else if (row == RecommendationRow.PERSONAL_AI) {
            if (mPersonalAiLoading || !mTmdbUIAdapter.hasMorePersonalAiRecommendations()) return;
            mPersonalAiLoading = true;
            mTmdbUIAdapter.loadMorePersonalAiRecommendations(changed -> {
                mPersonalAiLoading = false;
                if (changed) appendLeanbackItems(mPersonalAiObjectAdapter, mTmdbUIAdapter.getPersonalAiRecommendations());
            });
        }
    }

    private void loadMoreNativePersonalRecommendations(boolean tmdb) {
        PersonalRecommendationService.RecommendationPage page = tmdb ? mNativePersonalTmdbPage : mNativePersonalDoubanPage;
        if (isPlaybackExiting() || isFinishing() || isDestroyed()) return;
        if (page == null || !page.hasMore() || (tmdb ? mNativePersonalTmdbLoading : mNativePersonalDoubanLoading) || mVod == null) return;
        int generation = mPersonalRecommendationGeneration;
        if (tmdb) mNativePersonalTmdbLoading = true;
        else mNativePersonalDoubanLoading = true;
        mPersonalRecommendationTasks.submit(() -> {
            PersonalRecommendationService.RecommendationPage nextPage;
            PersonalRecommendationService service = new PersonalRecommendationService();
            try {
                nextPage = tmdb
                        ? service.loadTmdbPage(mVod, null, null, page.getNextOffset(), PersonalRecommendationService.DEFAULT_PAGE_SIZE)
                        : service.loadDoubanPage(mVod, page.getNextOffset(), PersonalRecommendationService.DEFAULT_PAGE_SIZE);
            } catch (Throwable e) {
                SpiderDebug.log("personal-rec", "tv native load more failed tmdb=%s error=%s", tmdb, e.getMessage());
                nextPage = page;
            }
            if (Thread.currentThread().isInterrupted()) return;
            PersonalRecommendationService.RecommendationPage loadedPage = nextPage;
            runOnUiThread(() -> {
                if (isPlaybackExiting() || isFinishing() || isDestroyed() || generation != mPersonalRecommendationGeneration) return;
                if (tmdb) {
                    mNativePersonalTmdbLoading = false;
                    mNativePersonalTmdbPage = loadedPage;
                    appendLeanbackItems(mPersonalTmdbObjectAdapter, loadedPage.getItems());
                } else {
                    mNativePersonalDoubanLoading = false;
                    mNativePersonalDoubanPage = loadedPage;
                    appendLeanbackItems(mPersonalDoubanObjectAdapter, loadedPage.getItems());
                }
            });
            if (tmdb && !Thread.currentThread().isInterrupted()) service.enrichTmdbPageRatingsAsync(loadedPage, enriched -> applyNativePersonalTmdbRatings(enriched, generation));
        });
    }

    private void appendLeanbackItems(ArrayObjectAdapter adapter, List<TmdbItem> items) {
        if (adapter == null || items == null || items.size() <= adapter.size()) return;
        adapter.addAll(adapter.size(), new ArrayList<>(items.subList(adapter.size(), items.size())));
    }

    private void refreshPersonalRecommendationsForHistory() {
        if (isPlaybackExiting() || isFinishing() || isDestroyed()) return;
        if (!Setting.isPersonalRecommendation() || mVod == null || mTmdbDetailLoading) return;
        if (mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            mTmdbUIAdapter.refreshPersonalRecommendations(changed -> {
                if (!changed) return;
                bindRecommendationGrid(mBinding.tmdbPersonalTmdbRecommendations, mBinding.tmdbPersonalTmdbRecommendationsLabel, mTmdbUIAdapter.getPersonalTmdbRecommendations(), RecommendationRow.PERSONAL_TMDB);
                bindRecommendationGrid(mBinding.tmdbPersonalDoubanRecommendations, mBinding.tmdbPersonalDoubanRecommendationsLabel, mTmdbUIAdapter.getPersonalDoubanRecommendations(), RecommendationRow.PERSONAL_DOUBAN);
                applyTmdbRowFocusChain();
            });
        } else {
            loadNativePersonalRecommendations(mVod);
        }
    }

    private void refreshTmdbPersonalAiRecommendations() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        boolean hasAi = bindRecommendationGrid(mBinding.tmdbPersonalAiRecommendations, mBinding.tmdbPersonalAiRecommendationsLabel, mTmdbUIAdapter.getPersonalAiRecommendations(), RecommendationRow.PERSONAL_AI);
        if (mBinding.tmdbPersonalDoubanRecommendations.getVisibility() == View.VISIBLE) {
            mBinding.tmdbPersonalDoubanRecommendations.setNextFocusDownId(hasAi ? R.id.tmdbPersonalAiRecommendations : R.id.flag);
        } else if (mBinding.tmdbPersonalTmdbRecommendations.getVisibility() == View.VISIBLE) {
            mBinding.tmdbPersonalTmdbRecommendations.setNextFocusDownId(hasAi ? R.id.tmdbPersonalAiRecommendations : R.id.flag);
        }
        mBinding.tmdbPersonalAiRecommendations.setNextFocusDownId(R.id.flag);
        applyTmdbRowFocusChain();
    }

    // 细粒度刷新：相关推荐（“猜你喜欢”）异步到达时只重绑该列表，不触碰详情头部与集数，
    // 避免整页重绑造成的闪烁与二次全屏 loading。
    private void refreshTmdbRecommendations() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded() || mTmdbDetailLoading) return;
        bindRecommendationGrid(mBinding.tmdbRecommendations, mBinding.tmdbRecommendationsLabel, mTmdbUIAdapter.getRecommendations(), RecommendationRow.RECOMMENDATIONS);
        applyTmdbRowFocusChain();
    }

    // 细粒度刷新：个性化推荐（TMDB / 豆瓣）异步到达时只重绑这两个列表。
    private void refreshTmdbRelatedVideos() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded() || mTmdbDetailLoading) return;
        bindTmdbVideoGrid(mBinding.tmdbRelatedVideos, mBinding.tmdbRelatedVideosLabel, mTmdbUIAdapter.getRelatedVideos());
        applyTmdbRowFocusChain();
        updateFocus();
    }

    private void loadTmdbRelatedVideosForCurrentEpisode() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        Episode episode = getEpisode();
        TmdbEpisode tmdbEpisode = episode == null ? null : episode.getTmdbEpisode();
        int seasonNumber = tmdbEpisode != null && tmdbEpisode.getSeasonNumber() >= 0
                ? tmdbEpisode.getSeasonNumber() : currentSourceSeasonNumber();
        int episodeNumber = tmdbEpisode == null ? (episode == null ? -1 : episode.getNumber()) : tmdbEpisode.getNumber();
        if (episodeNumber <= 0) episodeNumber = -1;
        mTmdbUIAdapter.loadRelatedVideosAsync(seasonNumber, episodeNumber);
        refreshTmdbRelatedVideos();
    }

    private void refreshTmdbPersonalRecommendations() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded() || mTmdbDetailLoading) return;
        bindRecommendationGrid(mBinding.tmdbPersonalTmdbRecommendations, mBinding.tmdbPersonalTmdbRecommendationsLabel, mTmdbUIAdapter.getPersonalTmdbRecommendations(), RecommendationRow.PERSONAL_TMDB);
        bindRecommendationGrid(mBinding.tmdbPersonalDoubanRecommendations, mBinding.tmdbPersonalDoubanRecommendationsLabel, mTmdbUIAdapter.getPersonalDoubanRecommendations(), RecommendationRow.PERSONAL_DOUBAN);
        applyTmdbRowFocusChain();
    }

    // 细粒度刷新：集数标题异步补全。useTmdbCard 由 shouldUseTmdbEpisodeCards(hasTmdbEpisodeData)
    // 决定，首次进入时集数先以纯文本渲染，TMDB 数据是此刻才补齐的——只 notify 不会重算卡片模式，
    // 会卡在文本态。这里重算卡片模式与 chrome 可见性即可，不走完整 setEpisodeAdapter：那会把
    // 列表拽回第一个分段（它只装载 items 的首段），用户停在 81-120 段时会被拉回 1-40。
    private void mergeTmdbEpisodeMetadata(Vod item) {
        if (item == null || item.getFlags() == null || mFlagAdapter == null || mFlagAdapter.isEmpty()) return;
        Flag current = getFlag();
        if (current == null) return;
        for (Flag source : item.getFlags()) {
            if (source == null || !current.equals(source) || source.getEpisodes() == null) continue;
            current.mergeEpisodes(source.getEpisodes(), mHistory != null && mHistory.isRevSort());
            return;
        }
    }
    private void refreshTmdbEpisodeTitles() {
        mSourceEpisodeSeasonCache.clear();
        updateEpisodeSeasonContext();
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded() || mTmdbDetailLoading) return;
        if (mEpisodeAdapter == null || mEpisodeGridAdapter == null) return;
        if (mFlagAdapter == null || mFlagAdapter.getItemCount() == 0) return;
        Flag flag = getFlag();
        if (flag == null) return;
        List<Episode> items = flag.getEpisodes();
        boolean hasMultiple = items.size() > 1;
        boolean tmdbMode = isTmdbSourceEnabled();
        boolean useTmdbCards = EpisodeDisplayPolicy.shouldUseTmdbEpisodeCards(tmdbMode, items);
        boolean showTmdbEpisodeChrome = EpisodeDisplayPolicy.shouldShowTmdbEpisodeChrome(tmdbMode, false, items);
        // 与 setEpisodeAdapter 保持同一判据：网格模式只跟随「真有卡片数据」。此处 chrome
        // 参数传 false 时两者恰好等价，显式写成 useTmdbCards 是为了以后改策略时不会漏掉这里。
        if (useTmdbCards && hasMultiple) episodeGridMode = Setting.getTmdbEpisodeGridMode();
        if (!useTmdbCards || !hasMultiple) episodeGridMode = false;
        updateEpisodeHeaderVisibility(showTmdbEpisodeChrome, !items.isEmpty());
        mBinding.episodeReverse.setVisibility(showTmdbEpisodeChrome && hasMultiple ? View.VISIBLE : View.GONE);
        mBinding.episodeViewMode.setVisibility(showTmdbEpisodeChrome && hasMultiple && useTmdbCards ? View.VISIBLE : View.GONE);
        mBinding.episodeFileName.setVisibility(showTmdbEpisodeChrome && hasMultiple ? View.VISIBLE : View.GONE);
        updateEpisodeFallbackStillUrl();
        // setUseTmdbCard 内部对相同值无操作，变化时才 notifyDataSetChanged 触发卡片重绑
        mEpisodeAdapter.setUseTmdbCard(useTmdbCards);
        mEpisodeGridAdapter.setUseTmdbCard(useTmdbCards);
        applyEpisodeViewMode(false);
        applyActionButtonVisibility();
        // 卡片模式未变化时 setUseTmdbCard 不会 notify，仍需刷新标题/日期等已补齐的字段
        mEpisodeAdapter.notifyDataSetChanged();
        mEpisodeGridAdapter.notifyDataSetChanged();
        updateFocus();
    }

    private void rememberRecommendationAdapter(RecommendationRow row, ArrayObjectAdapter adapter) {
        if (row == RecommendationRow.RECOMMENDATIONS) mTmdbRecommendationsObjectAdapter = adapter;
        else if (row == RecommendationRow.PERSONAL_TMDB) mPersonalTmdbObjectAdapter = adapter;
        else if (row == RecommendationRow.PERSONAL_DOUBAN) mPersonalDoubanObjectAdapter = adapter;
        else if (row == RecommendationRow.PERSONAL_AI) mPersonalAiObjectAdapter = adapter;
    }

    private enum RecommendationRow {
        NONE, RECOMMENDATIONS, PERSONAL_TMDB, PERSONAL_DOUBAN, PERSONAL_AI
    }

    private void setDetailButtonsNextFocus(int fallback) {
        int target = isVisible(mBinding.flag) ? R.id.flag : fallback;
        if (target == 0) target = View.NO_ID;
        mBinding.content.setNextFocusDownId(target);
        mBinding.shortDisplay.setNextFocusDownId(target);
        mBinding.searchDetail.setNextFocusDownId(target);
        mBinding.keep.setNextFocusDownId(target);
        mBinding.following.setNextFocusDownId(target);
        mBinding.change1.setNextFocusDownId(target);
        mBinding.tmdbRematch.setNextFocusDownId(target);
        updateRematchFocusChain();
    }

    private void bindTmdbData() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        loadTmdbRelatedVideosForCurrentEpisode();

        boolean hasTmdbContent = false;
        View lastVisibleGrid = null;

        // 海报
        java.util.List<String> posters = mTmdbUIAdapter.getPosters();
        if (!posters.isEmpty()) {
            androidx.leanback.widget.ArrayObjectAdapter postersAdapter = new androidx.leanback.widget.ArrayObjectAdapter(
                new com.fongmi.android.tv.ui.presenter.TmdbPhotoPresenter(this::onTmdbPosterClick, true)
            );
            postersAdapter.addAll(0, posters);
            mBinding.tmdbPosters.setAdapter(new androidx.leanback.widget.ItemBridgeAdapter(postersAdapter));
            mBinding.tmdbPosters.setVisibility(View.VISIBLE);
            View postersLabel = mBinding.getRoot().findViewById(R.id.tmdbPostersLabel);
            if (postersLabel != null) postersLabel.setVisibility(View.VISIBLE);
            if (lastVisibleGrid == null) setDetailButtonsNextFocus(R.id.tmdbPosters);

            if (lastVisibleGrid != null) {
                lastVisibleGrid.setNextFocusDownId(R.id.tmdbPosters);
            }
            lastVisibleGrid = mBinding.tmdbPosters;
            if (!hasTmdbContent) hasTmdbContent = true;
        } else {
            mBinding.tmdbPosters.setVisibility(View.GONE);
            View postersLabel = mBinding.getRoot().findViewById(R.id.tmdbPostersLabel);
            if (postersLabel != null) postersLabel.setVisibility(View.GONE);
        }

        // TMDB related videos
        java.util.List<TmdbVideo> relatedVideos = mTmdbUIAdapter.getRelatedVideos();
        if (bindTmdbVideoGrid(mBinding.tmdbRelatedVideos, mBinding.tmdbRelatedVideosLabel, relatedVideos)) {
            if (lastVisibleGrid == null) setDetailButtonsNextFocus(R.id.tmdbRelatedVideos);
            if (lastVisibleGrid != null) lastVisibleGrid.setNextFocusDownId(R.id.tmdbRelatedVideos);
            lastVisibleGrid = mBinding.tmdbRelatedVideos;
            if (!hasTmdbContent) hasTmdbContent = true;
        }


        // 猜你喜欢
        java.util.List<com.fongmi.android.tv.bean.TmdbItem> recommendations = mTmdbUIAdapter.getRecommendations();
        if (bindRecommendationGrid(mBinding.tmdbRecommendations, mBinding.tmdbRecommendationsLabel, recommendations, RecommendationRow.RECOMMENDATIONS)) {
            if (lastVisibleGrid == null) setDetailButtonsNextFocus(R.id.tmdbRecommendations);
            if (lastVisibleGrid != null) lastVisibleGrid.setNextFocusDownId(R.id.tmdbRecommendations);
            lastVisibleGrid = mBinding.tmdbRecommendations;
            if (!hasTmdbContent) hasTmdbContent = true;
        }

        java.util.List<com.fongmi.android.tv.bean.TmdbItem> personalTmdbRecommendations = mTmdbUIAdapter.getPersonalTmdbRecommendations();
        if (bindRecommendationGrid(mBinding.tmdbPersonalTmdbRecommendations, mBinding.tmdbPersonalTmdbRecommendationsLabel, personalTmdbRecommendations, RecommendationRow.PERSONAL_TMDB)) {
            if (lastVisibleGrid == null) setDetailButtonsNextFocus(R.id.tmdbPersonalTmdbRecommendations);
            if (lastVisibleGrid != null) lastVisibleGrid.setNextFocusDownId(R.id.tmdbPersonalTmdbRecommendations);
            lastVisibleGrid = mBinding.tmdbPersonalTmdbRecommendations;
            if (!hasTmdbContent) hasTmdbContent = true;
        }

        // 个性推荐 · 豆瓣
        java.util.List<com.fongmi.android.tv.bean.TmdbItem> personalDoubanRecommendations = mTmdbUIAdapter.getPersonalDoubanRecommendations();
        if (bindRecommendationGrid(mBinding.tmdbPersonalDoubanRecommendations, mBinding.tmdbPersonalDoubanRecommendationsLabel, personalDoubanRecommendations, RecommendationRow.PERSONAL_DOUBAN)) {
            if (lastVisibleGrid == null) setDetailButtonsNextFocus(R.id.tmdbPersonalDoubanRecommendations);
            if (lastVisibleGrid != null) lastVisibleGrid.setNextFocusDownId(R.id.tmdbPersonalDoubanRecommendations);
            lastVisibleGrid = mBinding.tmdbPersonalDoubanRecommendations;
            if (!hasTmdbContent) hasTmdbContent = true;
        }

        // 个性推荐 · 智能
        java.util.List<com.fongmi.android.tv.bean.TmdbItem> personalAiRecommendations = mTmdbUIAdapter.getPersonalAiRecommendations();
        if (bindRecommendationGrid(mBinding.tmdbPersonalAiRecommendations, mBinding.tmdbPersonalAiRecommendationsLabel, personalAiRecommendations, RecommendationRow.PERSONAL_AI)) {
            if (lastVisibleGrid == null) setDetailButtonsNextFocus(R.id.tmdbPersonalAiRecommendations);
            if (lastVisibleGrid != null) lastVisibleGrid.setNextFocusDownId(R.id.tmdbPersonalAiRecommendations);
            lastVisibleGrid = mBinding.tmdbPersonalAiRecommendations;
            if (!hasTmdbContent) hasTmdbContent = true;
        }

        // 设置最后一个Grid的nextFocusDown到flag
        if (lastVisibleGrid != null) {
            lastVisibleGrid.setNextFocusDownId(R.id.flag);
        }

        // 如果没有TMDB内容，确保按钮焦点指向flag
        if (!hasTmdbContent) {
            mBinding.content.setNextFocusDownId(R.id.flag);
            mBinding.keep.setNextFocusDownId(R.id.flag);
            mBinding.searchDetail.setNextFocusDownId(R.id.flag);
            mBinding.change1.setNextFocusDownId(R.id.flag);
            mBinding.tmdbRematch.setNextFocusDownId(R.id.flag);
            updateRematchFocusChain();
        }

        SpiderDebug.log("tmdb-tv", "绑定完成: 演员=%d 剧照=%d 海报=%d 主创=%d 推荐=%d 个性TMDB=%d 个性豆瓣=%d 个性智能=%d", mTmdbUIAdapter.getCast().size(), mTmdbUIAdapter.getPhotos().size(), posters.size(), mTmdbUIAdapter.getCreators().size(), recommendations.size(), personalTmdbRecommendations.size(), personalDoubanRecommendations.size(), personalAiRecommendations.size());
        applyTmdbRowFocusChain();
        updateFocus();

        // TMDB / OMDB 多来源评分（TMDB / IMDb / 烂番茄 / Metacritic 等）
        bindTmdbOmdbRatings();

        // 设置背景幻灯片
        setupBackdropSlideshow(mTmdbUIAdapter.getBackgroundPhotos());

        // TMDB 数据全部绑定完成，揭开遮罩并应用 TMDB 字段
        finishTmdbDetail();
        mNativeTmdbContentBound = true;
        applyMetadataContent(mMetadataContent);
        requestIntroSkipPlan();
    }

    private void queueTmdbBind(Vod item) {
        if (item == null) return;
        mPendingTmdbBindVod = item;
        mTmdbBindPending = true;
        schedulePendingTmdbBindAfterContentReveal();
    }

    private void schedulePendingTmdbBindAfterContentReveal() {
        if (!mTmdbBindPending) return;
        App.removeCallbacks(mPendingTmdbBind);
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) {
            App.post(mPendingTmdbBind, 0);
            return;
        }
        App.post(mPendingTmdbBind, TMDB_BIND_AFTER_REVEAL_DELAY_MS);
        SpiderDebug.log("tmdb-tv", "detail bind scheduled after content reveal delay=%dms", TMDB_BIND_AFTER_REVEAL_DELAY_MS);
    }

    private void flushPendingTmdbBind() {
        if (!mTmdbBindPending) return;
        Vod item = mPendingTmdbBindVod;
        mTmdbBindPending = false;
        mPendingTmdbBindVod = null;
        if (!isCurrentVodEvent(item)) return;
        updateVod(item);
        updateMetadataTmdb();
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) {
            revealTmdbDetail();
            loadNativePersonalRecommendations(item);
            if (shouldShowAutoTmdbMatchDialog(item)) showManualTmdbMatchDialog();
            finishEpisodeLoading();
            return;
        }
        finishTmdbDetail();
        finishEpisodeLoading();
        mTmdbDataBindPending = true;
        App.post(mDeferredTmdbDataBind, TMDB_BIND_AFTER_REVEAL_DELAY_MS);
        SpiderDebug.log("tmdb-tv", "detail bind reveal first, data bind delay=%dms", TMDB_BIND_AFTER_REVEAL_DELAY_MS);
    }

    private void applyDeferredTmdbDataBind() {
        if (!mTmdbDataBindPending || isFinishing() || isDestroyed()) return;
        mTmdbDataBindPending = false;
        long start = System.currentTimeMillis();
        bindTmdbData();
        SpiderDebug.log("tmdb-tv", "detail bind deferred cost=%dms", System.currentTimeMillis() - start);
    }

    private void resetPendingTmdbBind() {
        App.removeCallbacks(mPendingTmdbBind, mDeferredTmdbDataBind);
        mTmdbBindPending = false;
        mTmdbDataBindPending = false;
        mPendingTmdbBindVod = null;
    }

    /**
     * 绑定多来源评分（TMDB / IMDb / 烂番茄 / Metacritic 等）。
     * TMDB 匹配成功时优先显示 TMDB 分，OMDB 可用时再追加 IMDb 等外部来源。
     */
    private void bindTmdbOmdbRatings() {
        View label = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatingsLabel);
        ViewGroup container = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatings);
        if (container == null || mTmdbUIAdapter == null) {
            hideTmdbRatingChips(label, container);
            return;
        }
        if (runtimeSourceOnly) {
            renderTmdbRatingChips(label, container, buildTmdbRatingChips());
            return;
        }

        TmdbItem ratingItem = mTmdbUIAdapter.getTmdbItem();
        String ratingContextKey = ratingItem == null ? "" : ratingItem.getMediaType() + "|" + ratingItem.getTmdbId();
        if (!TextUtils.equals(mTmdbRatingContextKey, ratingContextKey)) {
            mTmdbRatingContextKey = ratingContextKey;
            mTmdbRatingTasks.cancelAll();
        }

        com.google.gson.JsonObject detail = mTmdbUIAdapter.getTmdbDetail();
        if (detail == null) {
            hideTmdbRatingChips(label, container);
            SpiderDebug.log("tmdb-omdb", "跳过：detail 为空");
            return;
        }

        java.util.List<String[]> baseChips = buildTmdbRatingChips();
        fetchTmdbDoubanRating();

        com.google.gson.JsonObject externalIds = detail.has("external_ids") && !detail.get("external_ids").isJsonNull()
                ? detail.getAsJsonObject("external_ids") : null;
        if (externalIds == null || !externalIds.has("imdb_id") || externalIds.get("imdb_id").isJsonNull()) {
            renderTmdbRatingChips(label, container, baseChips);
            SpiderDebug.log("tmdb-omdb", "跳过：无 imdb_id，detail keys=%s", detail.keySet());
            return;
        }
        String imdbId = externalIds.get("imdb_id").getAsString();
        if (TextUtils.isEmpty(imdbId)) {
            renderTmdbRatingChips(label, container, baseChips);
            return;
        }

        com.fongmi.android.tv.bean.TmdbConfig tmdbConfig = com.fongmi.android.tv.bean.TmdbConfig.objectFrom(Setting.getTmdbConfig());
        String omdbApiKey = tmdbConfig.getOmdbApiKey();
        if (TextUtils.isEmpty(omdbApiKey)) {
            renderTmdbRatingChips(label, container, baseChips);
            SpiderDebug.log("tmdb-omdb", "跳过：未配置 OMDB API Key");
            return;
        }

        String cacheKey = omdbRatingCacheKey(imdbId, omdbApiKey);
        java.util.List<String[]> cached = mTmdbOmdbRatingCache.get(cacheKey);
        if (cached != null) {
            container.setTag(cacheKey);
            renderTmdbRatingChips(label, container, mergeRatingChips(baseChips, cached));
            return;
        }
        if (mTmdbOmdbRatingLoading.contains(cacheKey)) {
            container.setTag(cacheKey);
            renderTmdbRatingChips(label, container, baseChips);
            SpiderDebug.log("tmdb-omdb", "跳过：请求进行中 imdbId=%s", imdbId);
            return;
        }

        container.setTag(cacheKey);
        renderTmdbRatingChips(label, container, baseChips);
        mTmdbOmdbRatingLoading.add(cacheKey);
        SpiderDebug.log("tmdb-omdb", "开始请求 imdbId=%s", imdbId);
        fetchTmdbOmdbRatings(imdbId, omdbApiKey, cacheKey, label, container);
    }

    private boolean shouldShowAutoTmdbMatchDialog(Vod item) {
        if (runtimeSourceOnly) return false;
        if (item == null || mTmdbAutoDialogShown) return false;
        if (!Setting.isTmdbMatchDialog() || getTmdbItem() != null) return false;
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isReady()) return false;
        mTmdbAutoDialogShown = true;
        return true;
    }

    private void maybeShowPendingTmdbSeasonDialog() {
        if (mPendingTmdbSeasonChoice == null || mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        TmdbItem loaded = mTmdbUIAdapter.getTmdbItem();
        if (loaded == null) return;
        boolean sameItem = loaded.getTmdbId() == mPendingTmdbSeasonChoice.getTmdbId()
                && TextUtils.equals(loaded.getMediaType(), mPendingTmdbSeasonChoice.getMediaType());
        mPendingTmdbSeasonChoice = null;
        if (!sameItem || !loaded.isTv() || mTmdbUIAdapter.getSeasonOptions().size() <= 1) return;
        mBinding.getRoot().post(this::showManualTmdbSeasonDialog);
    }

    private void showManualTmdbSeasonDialog() {
        if (runtimeSourceOnly) return;
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded() || mTmdbUIAdapter.getTmdbItem() == null || !mTmdbUIAdapter.getTmdbItem().isTv()) {
            Notify.show(R.string.detail_tmdb_empty);
            return;
        }
        java.util.List<Integer> seasons = new java.util.ArrayList<>();
        java.util.Map<Integer, Integer> counts = new java.util.HashMap<>();
        for (com.fongmi.android.tv.ui.helper.TmdbUIAdapter.SeasonOption option : mTmdbUIAdapter.getSeasonOptions()) {
            seasons.add(option.getSeasonNumber());
            counts.put(option.getSeasonNumber(), option.getEpisodeCount());
        }
        com.fongmi.android.tv.ui.dialog.ChoiceDialog.showTmdbSeason(this, seasons, counts, mTmdbUIAdapter.getSeasonResolution(), new com.fongmi.android.tv.ui.dialog.ChoiceDialog.OnTmdbSeasonChoice() {
            @Override
            public void onAuto() {
                if (mTmdbUIAdapter.clearManualSeasonBinding()) refreshTmdbEpisodeTitles();
                Notify.show(R.string.tmdb_season_match_saved);
            }

            @Override
            public void onTmdbCounts() {
                if (mTmdbUIAdapter.applyValidatedFlatSeasonMapping()) {
                    refreshTmdbEpisodeTitles();
                    Notify.show(R.string.tmdb_season_match_saved);
                } else {
                    Notify.show(R.string.tmdb_season_auto_by_counts_failed);
                }
            }

            @Override
            public void onFlat() {
                if (mTmdbUIAdapter.keepOriginalEpisodeList()) refreshTmdbEpisodeTitles();
                Notify.show(R.string.tmdb_season_match_saved);
            }

            @Override
            public void onAi() {
                analyzeTmdbSeasonWithAi();
            }

            @Override
            public void onSeason(int seasonNumber) {
                if (mTmdbUIAdapter.applyManualSeason(seasonNumber)) refreshTmdbEpisodeTitles();
                Notify.show(R.string.tmdb_season_match_saved);
            }
        });
    }

    private void analyzeTmdbSeasonWithAi() {
        Flag flag = getFlag();
        if (!Setting.isAiConfigReady()) {
            Notify.show(R.string.tmdb_season_ai_config_required);
            return;
        }
        if (mTmdbUIAdapter == null || flag == null || flag.getEpisodes() == null || flag.getEpisodes().isEmpty()) {
            Notify.show(R.string.tmdb_season_ai_failed);
            return;
        }
        cancelAiSeasonAnalysis(false);
        com.fongmi.android.tv.bean.AiConfig config = com.fongmi.android.tv.bean.AiConfig.objectFrom(Setting.getAiConfig());
        String title = mTmdbUIAdapter.getSourceTitleForAiAnalysis();
        java.util.Map<Integer, Integer> counts = mTmdbUIAdapter.getSeasonEpisodeCounts();
        List<Episode> requestEpisodes = new ArrayList<>(flag.getEpisodes());
        String requestSnapshot = EpisodeSeasonSnapshot.fingerprint(requestEpisodes, counts);
        Flag requestFlag = flag;
        int generation = ++mTmdbDialogGeneration;
        com.fongmi.android.tv.service.AiEpisodeSeasonService service =
                new com.fongmi.android.tv.service.AiEpisodeSeasonService(config);
        mAiSeasonService = service;
        mAiSeasonLoadingDialog = com.fongmi.android.tv.ui.dialog.AiAnalysisDialog.show(
                this, () -> cancelAiSeasonAnalysis(true));
        Task.execute(() -> {
            com.fongmi.android.tv.service.AiEpisodeSeasonService.AnalysisResult result =
                    service.analyze(title, requestFlag.getShow(), requestEpisodes, counts);
            runOnUiThread(() -> {
                if (mAiSeasonService != service) return;
                finishAiSeasonAnalysis(service);
                if (isFinishing() || isDestroyed() || generation != mTmdbDialogGeneration
                        || !isAiSeasonSnapshotCurrent(requestFlag, requestSnapshot)) return;
                showAiSeasonAnalysisResult(result, requestFlag, requestSnapshot);
            });
        });
    }

    private void finishAiSeasonAnalysis(com.fongmi.android.tv.service.AiEpisodeSeasonService service) {
        if (mAiSeasonService != service) return;
        mAiSeasonService = null;
        AlertDialog dialog = mAiSeasonLoadingDialog;
        mAiSeasonLoadingDialog = null;
        if (dialog != null) dialog.dismiss();
    }

    private void cancelAiSeasonAnalysis(boolean notify) {
        com.fongmi.android.tv.service.AiEpisodeSeasonService service = mAiSeasonService;
        mAiSeasonService = null;
        if (service != null) service.cancel();
        AlertDialog dialog = mAiSeasonLoadingDialog;
        mAiSeasonLoadingDialog = null;
        if (dialog != null) dialog.dismiss();
        if (notify && service != null) {
            mTmdbDialogGeneration++;
            Notify.show(R.string.tmdb_season_ai_cancelled);
        }
    }

    private boolean isAiSeasonSnapshotCurrent(Flag requestFlag, String requestSnapshot) {
        Flag currentFlag = getFlag();
        if (requestFlag != currentFlag || mTmdbUIAdapter == null) return false;
        return requestSnapshot.equals(EpisodeSeasonSnapshot.fingerprint(
                currentFlag.getEpisodes(), mTmdbUIAdapter.getSeasonEpisodeCounts()));
    }

    private void showAiSeasonAnalysisResult(
            com.fongmi.android.tv.service.AiEpisodeSeasonService.AnalysisResult result,
            Flag requestFlag,
            String requestSnapshot) {
        if (result == null || !result.isSuccess()) {
            Notify.show(R.string.tmdb_season_ai_failed);
            return;
        }
        StringBuilder message = new StringBuilder();
        message.append(result.getMode()).append(" · ").append(Math.round(result.getConfidence() * 100)).append('%');
        if (result.getSeasonNumber() >= 0) message.append("\nSeason ").append(result.getSeasonNumber());
        if (!TextUtils.isEmpty(result.getSummary())) message.append("\n\n").append(result.getSummary());
        for (String warning : result.getWarnings()) message.append("\n• ").append(warning);
        if (result.getMode() == com.fongmi.android.tv.service.AiEpisodeSeasonService.Mode.EXPLICIT_MAPPING) {
            message.append("\n\n").append(getString(R.string.tmdb_season_ai_explicit_preview_only));
            com.fongmi.android.tv.ui.dialog.ChoiceDialog.showConfirm(this, R.string.tmdb_season_ai_preview_title, message, () -> {
            });
            return;
        }
        com.fongmi.android.tv.ui.dialog.ChoiceDialog.showConfirm(this, R.string.tmdb_season_ai_preview_title, message,
                R.string.tmdb_season_ai_apply, () -> {
                    if (!isAiSeasonSnapshotCurrent(requestFlag, requestSnapshot)) {
                        Notify.show(R.string.tmdb_season_ai_failed);
                        return;
                    }
                    applyAiSeasonAnalysis(result);
                });
    }

    private void applyAiSeasonAnalysis(com.fongmi.android.tv.service.AiEpisodeSeasonService.AnalysisResult result) {
        boolean changed = switch (result.getMode()) {
            case SINGLE_SEASON -> mTmdbUIAdapter.applyManualSeason(result.getSeasonNumber());
            case KEEP_ORIGINAL -> mTmdbUIAdapter.keepOriginalEpisodeList();
            case FLAT_BY_COUNTS -> mTmdbUIAdapter.applyValidatedFlatSeasonMapping();
            case EXPLICIT_MAPPING -> false;
        };
        if (changed) {
            refreshTmdbEpisodeTitles();
            Notify.show(R.string.tmdb_season_match_saved);
        } else {
            Notify.show(result.getMode() == com.fongmi.android.tv.service.AiEpisodeSeasonService.Mode.EXPLICIT_MAPPING
                    ? R.string.tmdb_season_ai_explicit_preview_only : R.string.tmdb_season_ai_failed);
        }
    }
    private void showManualTmdbMatchDialog() {
        if (!canUseManualTmdbMatch()) return;
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isReady()) {
            Notify.show(R.string.detail_tmdb_need_key);
            return;
        }
        if (!isTmdbSourceEnabled()) {
            Notify.show(R.string.detail_tmdb_site_disabled);
            return;
        }
        String query = getTmdbSearchQuery();
        if (TextUtils.isEmpty(query)) {
            Notify.show(R.string.detail_tmdb_empty);
            return;
        }
        Notify.show(R.string.detail_tmdb_searching);
        int generation = ++mTmdbDialogGeneration;
        Task.execute(() -> {
            try {
                List<TmdbItem> items = mTmdbUIAdapter.search(query, mVod);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || generation != mTmdbDialogGeneration) return;
                    showTmdbMatchDialog(query, items);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || generation != mTmdbDialogGeneration) return;
                    Notify.show(TextUtils.isEmpty(e.getMessage()) ? getString(R.string.detail_tmdb_empty) : e.getMessage());
                });
            }
        });
    }

    private void showTmdbMatchDialog(String query, List<TmdbItem> items) {
        TmdbSearchDialog.create(this)
                .title(getString(R.string.detail_tmdb_match_title))
                .query(query)
                .items(items)
                .listener(this::applyManualTmdb)
                .searchListener(this::searchTmdb)
                .show();
    }

    private void searchTmdb(String keyword, TmdbSearchDialog dialog) {
        if (!canUseManualTmdbMatch()) return;
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isReady()) return;
        dialog.loading();
        int generation = ++mTmdbDialogGeneration;
        Task.execute(() -> {
            try {
                List<TmdbItem> items = mTmdbUIAdapter.search(keyword, mVod);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || generation != mTmdbDialogGeneration) return;
                    dialog.updateItems(items);
                });
            } catch (Throwable e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || generation != mTmdbDialogGeneration) return;
                    dialog.updateItems(new ArrayList<>());
                    Notify.show(TextUtils.isEmpty(e.getMessage()) ? getString(R.string.detail_tmdb_empty) : e.getMessage());
                });
            }
        });
    }

    private void applyManualTmdb(TmdbItem item) {
        if (!canUseManualTmdbMatch()) return;
        if (mTmdbUIAdapter == null || mVod == null || item == null) return;
        mTmdbDialogGeneration++;
        // 手动重新匹配是从已揭示的详情页触发的，细粒度事件（VOD_CORE/推荐/个性/集数标题）
        // 已能就地替换各区域，无需再盖全屏 loading（那会隐藏含视频窗口的全部内容、造成
        // “整页加载中”观感并重放揭示动画）。这里只清空旧的 TMDB 展示与背景 signature，
        // 让新数据到达时由 VOD_CORE 就地重绑，空区域走各自 else 分支隐藏、不残留旧数据。
        clearTmdbDetailViews();
        mPendingTmdbSeasonChoice = item.isTv() ? item : null;
        mTmdbUIAdapter.rememberManualMatch(mVod, item);
        if (reloadHistoryAfterTmdbMatch(item)) resumeHistoryAfterTmdbMatch();
        mTmdbUIAdapter.load(item, mVod);
        Notify.show(R.string.detail_tmdb_match_saved);
    }

    private String getTmdbSearchQuery() {
        if (mTmdbUIAdapter != null && mTmdbUIAdapter.getTmdbItem() != null && !TextUtils.isEmpty(mTmdbUIAdapter.getTmdbItem().getTitle())) {
            return mTmdbUIAdapter.getTmdbItem().getTitle();
        }
        String name = mVod != null && !TextUtils.isEmpty(mVod.getName()) ? mVod.getName() : getName();
        return mTmdbUIAdapter == null ? name : mTmdbUIAdapter.cleanSearchQuery(name);
    }

    private void fetchTmdbOmdbRatings(String imdbId, String omdbApiKey, String cacheKey, View label, ViewGroup container) {
        long policyRevision = MetadataPreferences.policyRevision();
        mTmdbRatingTasks.submit(() -> {
            try {
                com.google.gson.JsonObject jsonObj = OmdbService.fetch(imdbId, omdbApiKey);
                if (jsonObj == null) {
                    SpiderDebug.log("tmdb-omdb", "请求失败");
                    return;
                }
                if (jsonObj.has("Response") && "False".equals(jsonObj.get("Response").getAsString())) {
                    SpiderDebug.log("tmdb-omdb", "返回 Response=False");
                    return;
                }

                java.util.List<String[]> omdbChips = buildOmdbRatingChips(jsonObj);
                SpiderDebug.log("tmdb-omdb", "评分卡片数=%d", omdbChips.size());
                if (omdbChips.isEmpty()) return;
                mTmdbOmdbRatingCache.put(cacheKey, omdbChips);

                runOnUiThread(() -> {
                    if (isPlaybackExiting() || isFinishing() || isDestroyed()) return;
                    if (policyRevision != MetadataPreferences.policyRevision() || !cacheKey.equals(container.getTag())) return;
                    renderTmdbRatingChips(label, container, mergeRatingChips(buildTmdbRatingChips(), omdbChips));
                });
            } catch (Exception e) {
                SpiderDebug.log("tmdb-omdb", "获取失败: %s", e.getMessage());
            } finally {
                mTmdbOmdbRatingLoading.remove(cacheKey);
            }
        });
    }
    private void hideTmdbRatingChips(View label, ViewGroup container) {
        withPreservedRatingFocus(() -> {
            restoreMetadataRatingDisplay();
            if (label != null) label.setVisibility(View.GONE);
            if (container == null) return;
            container.setVisibility(View.GONE);
            container.setTag(null);
            container.removeAllViews();
            updateRatingChipFocus();
            // 评分行是本行的邻居，它的显隐变化必须重算行链：
            // 否则第一行 TMDB 区块的 up 目标会停留在已隐藏的评分行上。
            applyTmdbRowFocusChain();
            applyMetadataRatingDisplay();
        });
    }

    private String omdbRatingCacheKey(String imdbId, String omdbApiKey) {
        return imdbId + "|" + omdbApiKey + "|" + MetadataPreferences.policyRevision() + "|" + isMetadataSessionBound();
    }

    private void renderTmdbRatingChips(View label, ViewGroup container, java.util.List<String[]> chips) {
        withPreservedRatingFocus(() -> {
            restoreMetadataRatingDisplay();
            if (container == null) return;
            container.removeAllViews();
            if (chips == null || chips.isEmpty()) {
                if (label != null) label.setVisibility(View.GONE);
                container.setVisibility(View.GONE);
                updateRatingChipFocus();
                applyTmdbRowFocusChain();
                applyMetadataRatingDisplay();
                return;
            }
            for (String[] chip : chips) {
                if ("IMDB".equals(chip[0]) && (isMetadataSessionBound() || !MetadataPreferences.isImdbEnabled())) continue;
                container.addView(createOmdbRatingChip(chip[0], chip[1], chip[2]));
            }
            if (label != null) label.setVisibility(View.VISIBLE);
            container.setVisibility(View.VISIBLE);
            // 卡片是异步到达的（OMDB 回包），到达后必须重算焦点链，
            // 否则选集下方仍然指向旧的下一行。
            updateRatingChipFocus();
            applyTmdbRowFocusChain();
            applyMetadataRatingDisplay();
        });
    }

    private java.util.List<String[]> buildTmdbRatingChips() {
        java.util.List<String[]> chips = new java.util.ArrayList<>();
        if (mTmdbUIAdapter == null) return chips;
        String tmdbRating = mTmdbUIAdapter.getRatingText();
        if (!TextUtils.isEmpty(tmdbRating)) {
            chips.add(new String[]{"TMDB", tmdbRating + "/10", "#21D07A"});
        }
        String[] boxOffice = buildBoxOfficeChip();
        if (boxOffice != null) chips.add(boxOffice);
        PersonalRecommendationService.DoubanRating doubanRating = mTmdbDoubanRatingCache.get(currentTmdbDoubanRatingKey());
        if (doubanRating != null && !doubanRating.isEmpty()) {
            String rating = formatRating(doubanRating.getRating());
            if (!TextUtils.isEmpty(rating)) chips.add(new String[]{"豆瓣", rating + "/10", "#00B51D"});
        }
        return chips;
    }

    private String[] buildBoxOfficeChip() {
        if (mTmdbUIAdapter == null) return null;
        com.google.gson.JsonObject detail = mTmdbUIAdapter.getTmdbDetail();
        if (detail == null) return null;
        String mediaType = currentTmdbMediaType();
        if (!"movie".equalsIgnoreCase(mediaType)) return null;
        long revenue = 0;
        try {
            if (detail.has("revenue") && !detail.get("revenue").isJsonNull()) {
                revenue = detail.get("revenue").getAsLong();
            }
        } catch (Exception ignored) {
        }
        if (revenue <= 0) return null;
        return new String[]{"票房", formatBoxOffice(revenue), "#9C27B0"};
    }

    private String formatBoxOffice(long revenue) {
        if (revenue >= 1_000_000_000L) {
            return String.format(java.util.Locale.US, "$%.2fB", revenue / 1_000_000_000.0);
        } else if (revenue >= 1_000_000L) {
            return String.format(java.util.Locale.US, "$%.2fM", revenue / 1_000_000.0);
        } else {
            return String.format(java.util.Locale.US, "$%,d", revenue);
        }
    }

    private void fetchTmdbDoubanRating() {
        if (mTmdbUIAdapter == null || mTmdbUIAdapter.getTmdbItem() == null) return;
        String title = currentTmdbDoubanTitle();
        if (TextUtils.isEmpty(title)) return;
        String mediaType = currentTmdbMediaType();
        int year = parseTmdbYear(mTmdbUIAdapter.getYear());
        String cacheKey = tmdbDoubanRatingCacheKey(title, mediaType, year);
        if (mTmdbDoubanRatingCache.containsKey(cacheKey) || !mTmdbDoubanRatingLoading.add(cacheKey)) return;
        mTmdbRatingTasks.submit(() -> {
            try {
                PersonalRecommendationService.DoubanRating rating;
                try {
                    rating = new PersonalRecommendationService().loadDoubanRating(title, mediaType, year);
                } catch (java.util.concurrent.CancellationException e) {
                    return;
                } catch (Throwable e) {
                    SpiderDebug.log("tmdb-douban", "评分获取失败 title=%s error=%s", title, e.getMessage());
                    rating = PersonalRecommendationService.DoubanRating.empty();
                }
                if (Thread.currentThread().isInterrupted()) return;
                mTmdbDoubanRatingCache.put(cacheKey, rating);
                runOnUiThread(() -> {
                    if (isPlaybackExiting() || isFinishing() || isDestroyed()) return;
                    if (!cacheKey.equals(currentTmdbDoubanRatingKey())) return;
                    bindTmdbOmdbRatings();
                });
            } finally {
                mTmdbDoubanRatingLoading.remove(cacheKey);
            }
        });
    }
    private String currentTmdbDoubanRatingKey() {
        return tmdbDoubanRatingCacheKey(currentTmdbDoubanTitle(), currentTmdbMediaType(), parseTmdbYear(mTmdbUIAdapter == null ? "" : mTmdbUIAdapter.getYear()));
    }

    private String currentTmdbDoubanTitle() {
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        return item == null ? "" : item.getTitle();
    }

    private String currentTmdbMediaType() {
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        return item == null ? "" : item.getMediaType();
    }

    private String tmdbDoubanRatingCacheKey(String title, String mediaType, int year) {
        return nullToEmpty(mediaType) + "|" + nullToEmpty(title).toLowerCase(Locale.ROOT) + "|" + year;
    }

    private int parseTmdbYear(String year) {
        if (TextUtils.isEmpty(year)) return 0;
        try {
            return Integer.parseInt(year);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private String formatRating(double rating) {
        return rating <= 0 ? "" : String.format(Locale.US, "%.1f", rating);
    }

    private String nullToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private java.util.List<String[]> mergeRatingChips(java.util.List<String[]> baseChips, java.util.List<String[]> extraChips) {
        java.util.List<String[]> chips = new java.util.ArrayList<>();
        if (baseChips != null) chips.addAll(baseChips);
        if (extraChips != null) chips.addAll(extraChips);
        return chips;
    }

    /**
     * 从 OMDB 响应组装评分卡片数据：每项为 {平台名, 评分文本, 颜色}。
     */
    private java.util.List<String[]> buildOmdbRatingChips(com.google.gson.JsonObject jsonObj) {
        java.util.List<String[]> chips = new java.util.ArrayList<>();

        String imdbRating = optOmdbString(jsonObj, "imdbRating");
        if (OmdbService.rating(jsonObj) != null && !isMetadataSessionBound() && MetadataPreferences.isImdbEnabled()
                && MetadataPreferences.fieldRules().rule(com.fongmi.android.tv.metadata.MetadataFieldRules.Field.RATING).order().contains(com.fongmi.android.tv.metadata.MetadataFieldRules.Origin.IMDB)) {
            String votes = optOmdbString(jsonObj, "imdbVotes");
            String text = buildImdbRatingText(imdbRating, votes);
            chips.add(new String[]{"IMDB", text, "#F5C518"});
        }

        if (jsonObj.has("Ratings") && jsonObj.get("Ratings").isJsonArray()) {
            for (com.google.gson.JsonElement el : jsonObj.getAsJsonArray("Ratings")) {
                if (!el.isJsonObject()) continue;
                com.google.gson.JsonObject rating = el.getAsJsonObject();
                String source = optOmdbString(rating, "Source");
                String value = optOmdbString(rating, "Value");
                if (TextUtils.isEmpty(source) || TextUtils.isEmpty(value)) continue;
                if ("Internet Movie Database".equals(source)) continue;
                if ("Rotten Tomatoes".equals(source)) chips.add(new String[]{"烂番茄", value, "#FA320A"});
                else if ("Metacritic".equals(source)) chips.add(new String[]{"Metacritic", value, "#FFCC33"});
                else chips.add(new String[]{source, value, "#21D07A"});
            }
        }

        String metascore = optOmdbString(jsonObj, "Metascore");
        boolean hasMetacritic = false;
        for (String[] chip : chips) if ("Metacritic".equals(chip[0])) hasMetacritic = true;
        if (!TextUtils.isEmpty(metascore) && !hasMetacritic) {
            chips.add(new String[]{"Metascore", metascore + "/100", "#FFCC33"});
        }

        return chips;
    }

    private String optOmdbString(com.google.gson.JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return "";
        String value = obj.get(key).getAsString();
        return (TextUtils.isEmpty(value) || "N/A".equals(value)) ? "" : value.trim();
    }

    private String buildImdbRatingText(String rating, String votes) {
        if (TextUtils.isEmpty(votes)) return rating;
        String fullText = rating + " (" + votes + ")";
        if (fullText.length() <= OMDB_FULL_RATING_TEXT_MAX_LENGTH) return fullText;
        String compactVotes = compactOmdbVoteCount(votes);
        return rating + " (" + (TextUtils.isEmpty(compactVotes) ? votes : compactVotes) + ")";
    }

    private String compactOmdbVoteCount(String votes) {
        if (TextUtils.isEmpty(votes)) return "";
        String digits = votes.replaceAll("[^0-9]", "");
        if (TextUtils.isEmpty(digits)) return "";
        try {
            long count = Long.parseLong(digits);
            if (count >= 1_000_000_000L) return formatOmdbCompactCount(count / 1_000_000_000d, "B");
            if (count >= 1_000_000L) return formatOmdbCompactCount(count / 1_000_000d, "M");
            if (count >= 1_000L) return formatOmdbCompactCount(count / 1_000d, "K");
        } catch (NumberFormatException ignored) {
            return "";
        }
        return votes;
    }

    private String formatOmdbCompactCount(double value, String suffix) {
        String text = String.format(Locale.US, "%.1f", value);
        if (text.endsWith(".0")) text = text.substring(0, text.length() - 2);
        return text + suffix;
    }

    /**
     * 创建多来源评分卡片：平台名在上，评分在下。
     */
    private View createOmdbRatingChip(String platform, String value, String color) {
        androidx.appcompat.widget.LinearLayoutCompat chip = new androidx.appcompat.widget.LinearLayoutCompat(this);
        chip.setOrientation(androidx.appcompat.widget.LinearLayoutCompat.VERTICAL);
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setMinimumWidth(ResUtil.dp2px(120));
        chip.setPadding(ResUtil.dp2px(16), ResUtil.dp2px(10), ResUtil.dp2px(16), ResUtil.dp2px(10));
        // 评分卡片必须可被遥控选中：此前是纯装饰 LinearLayout，上下键会直接跳过整行
        // “评分与数据”，视觉上像凭空跳了一段。
        chip.setFocusable(true);
        chip.setFocusableInTouchMode(false);
        chip.setClickable(true);
        chip.setTag(R.id.tmdbOmdbRatings, platform);

        TextView platformView = new TextView(this);
        platformView.setText(platform);
        platformView.setTextColor(0xE6FFFFFF);
        platformView.setTextSize(13);
        platformView.setGravity(android.view.Gravity.CENTER);
        platformView.setSingleLine(true);
        platformView.setIncludeFontPadding(false);
        platformView.setMinWidth(ResUtil.dp2px(56));
        chip.addView(platformView);

        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextColor(android.graphics.Color.parseColor(color));
        valueView.setTextSize(17);
        valueView.setTypeface(null, android.graphics.Typeface.BOLD);
        valueView.setGravity(android.view.Gravity.CENTER);
        valueView.setSingleLine(true);
        valueView.setIncludeFontPadding(false);
        androidx.appcompat.widget.LinearLayoutCompat.LayoutParams valueParams =
                new androidx.appcompat.widget.LinearLayoutCompat.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valueParams.topMargin = ResUtil.dp2px(4);
        valueView.setLayoutParams(valueParams);
        chip.addView(valueView);

        androidx.appcompat.widget.LinearLayoutCompat.LayoutParams params =
                new androidx.appcompat.widget.LinearLayoutCompat.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginEnd(ResUtil.dp2px(12));
        chip.setLayoutParams(params);
        styleRatingChipBackground(chip, false);
        chip.setOnFocusChangeListener((view, focused) -> styleRatingChipBackground(view, focused));
        return chip;
    }

    /**
     * 评分卡片背景。常态保留原有深色玻璃底（0x6610141A）+ 1dp 半透明描边，
     * 让白/黄文字在明亮剧照上依旧可读；只在获得焦点时换成统一的
     * 3dp @color/tv_item_focus_ring 圆环，与选集/线路/推荐卡保持同一种“停下”视觉。
     */
    private void styleRatingChipBackground(View view, boolean focused) {
        if (view == null) return;
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setColor(0x6610141A);
        background.setCornerRadius(ResUtil.dp2px(8));
        if (focused) {
            background.setStroke(ResUtil.dp2px(TV_ITEM_FOCUS_WIDTH_DP), getColor(R.color.tv_item_focus_ring));
        } else {
            background.setStroke(ResUtil.dp2px(1), 0x33FFFFFF);
        }
        view.setBackground(background);
        View label = mBinding.getRoot().findViewById(R.id.tmdbOmdbRatingsLabel);
        if (label instanceof TextView text) {
            text.setTextColor(focused ? getColor(R.color.tv_item_focus_ring) : getColor(android.R.color.white));
        }
    }

    private void setupBackdropSlideshow(java.util.List<String> photos) {
        if (photos == null || photos.isEmpty()) {
            // 无可用 TMDB 背景图：清除幻灯片激活标志并隐藏 pager，恢复 contextWall 作为后备背景。
            mBackdropSignature = null;
            mBackdropSlideshowActive = false;
            if (mBinding.backdropPager != null) {
                mBinding.backdropPager.setVisibility(View.GONE);
            }
            setContextWall(getContextWall());
            return;
        }
        // contextWall（ImageView）叠在 backdropPager 之上，其图源是进入页时固定的 wallPic，
        // 与 TMDB 条目无关。有可用 TMDB 背景图时以幻灯片为背景权威：隐藏 contextWall、露出会随
        // TMDB 切换更新的 slideshow，并置标志阻止后续 setArtwork 把 contextWall 翻回顶层。
        mBackdropSlideshowActive = true;
        hideContextWall();
        String signature = backdropSignature(photos);
        if (TextUtils.equals(mBackdropSignature, signature)) {
            if (mBinding.backdropPager != null) mBinding.backdropPager.setVisibility(View.VISIBLE);
            SpiderDebug.log("backdrop", "背景幻灯片复用: %d张图片", photos.size());
            return;
        }

        // 初始化适配器
        if (mBackdropAdapter == null) {
            mBackdropAdapter = new BackdropAdapter();
            if (mBinding.backdropPager != null) {
                mBinding.backdropPager.setAdapter(mBackdropAdapter);
                mBinding.backdropPager.setOffscreenPageLimit(1);
            }
        }

        // 设置图片数据；切换条目时重置轮播页码，避免停在越界或旧位置
        mCurrentBackdropPage = 0;
        mBackdropAdapter.setItems(photos);
        mBackdropSignature = signature;
        if (mBinding.backdropPager != null) {
            mBinding.backdropPager.setCurrentItem(0, false);
            mBinding.backdropPager.setVisibility(View.VISIBLE);
        }

        // 启动自动轮播
        startBackdropAutoScroll();

        SpiderDebug.log("backdrop", "背景幻灯片启动: %d张图片", photos.size());
    }

    private String backdropSignature(java.util.List<String> photos) {
        return TextUtils.join("\n", photos);
    }

    private void startBackdropAutoScroll() {
        stopBackdropAutoScroll();

        if (mBackdropAdapter == null || mBackdropAdapter.getItemCount() == 0) return;

        mBackdropRunnable = new Runnable() {
            @Override
            public void run() {
                if (mBackdropAdapter == null || mBackdropAdapter.getItemCount() == 0) return;

                mCurrentBackdropPage++;
                if (mCurrentBackdropPage >= mBackdropAdapter.getItemCount()) {
                    mCurrentBackdropPage = 0;
                }

                if (mBinding.backdropPager != null) {
                    mBinding.backdropPager.setCurrentItem(mCurrentBackdropPage, true);
                }

                App.post(mBackdropRunnable, 5000); // 5秒切换一次
            }
        };

        App.post(mBackdropRunnable, 5000);
    }

    private void stopBackdropAutoScroll() {
        if (mBackdropRunnable != null) {
            App.removeCallbacks(mBackdropRunnable);
            mBackdropRunnable = null;
        }
    }

    private void onTmdbPersonClick(com.fongmi.android.tv.bean.TmdbPerson person) {
        if (person == null) return;
        if (mMetadataSession != null && mMetadataSession.showPerson(person)) return;
        String clickLink = mSourceClickLinks.find(person.getName());
        // 站源没有这个人的超链接：维持原来的 TMDB 人物资料
        if (TextUtils.isEmpty(clickLink)) {
            com.fongmi.android.tv.ui.dialog.TmdbPersonDialog.show(this, person, getSite());
            return;
        }
        // TMDB 没有这个人的资料（personId 为 0）时弹窗是空的，直接用源站链接打开相关作品
        if (person.getPersonId() <= 0) {
            openSourceClickLink(clickLink);
            return;
        }
        com.fongmi.android.tv.ui.dialog.TmdbPersonDialog.show(this, person, getSite(), () -> openSourceClickLink(clickLink));
    }

    private void openSourceClickLink(String clickLink) {
        VodActivity.start(this, getKey(), Result.type(clickLink));
        setRedirect(true);
    }

    private void onTmdbPhotoClick(String url, int position) {
        if (TextUtils.isEmpty(url)) return;
        java.util.List<String> photos = mDisplayedTmdbPhotos;
        int selected = Math.max(0, photos.indexOf(url));
        com.fongmi.android.tv.ui.dialog.PhotoViewerDialog.show(this, photos, selected, null);
    }


    private void onTmdbPosterClick(String url, int position) {
       if (TextUtils.isEmpty(url)) return;
        java.util.List<String> posters = mTmdbUIAdapter.getPosters();
        int selected = Math.max(0, posters.indexOf(url));
        com.fongmi.android.tv.ui.dialog.PhotoViewerDialog.show(this, posters, selected, null);
   }

    private void onTmdbRecommendationClick(com.fongmi.android.tv.bean.TmdbItem item) {
        TmdbNavigation.open(this, item, getSite());
    }

    private void requestIntroSkipPlan() {
        if (!Setting.isIntroSkipEnabled() || player() == null) {
            mIntroSkipPlayback.reset();
            setOpeningEndingText();
            return;
        }
        IntroSkipService.Query query = buildIntroSkipQuery();
        // 切集后 plan 已被 reset，这里先刷一次，避免 query 拿不到时残留上一集的探测值
        setOpeningEndingText();
        if (query == null) return;
        mIntroSkipPlayback.request(query, this::onIntroSkipPlanLoaded);
    }

    private void onIntroSkipPlanLoaded() {
        if (isFinishing() || isDestroyed() || player() == null || player().isReleased() || !isOwner()) return;
        // 查询可能在 EXO 首次 prepare/恢复定位期间提前返回。此时 seek 会与起播定位、
        // 去广告或播放器内部准备竞争，造成重复加载，严重时停在黑屏。统一等 READY 后再应用。
        if (player().getPlaybackState() != Player.STATE_READY) return;
        setOpeningEndingText();
        applyAutoIntroSkip();
        preloadAdjacentIntroSkipPlans();
    }

    private boolean applyAutoIntroSkip() {
        if (!Setting.isIntroSkipEnabled() || isFinishing() || isDestroyed()
                || player() == null || player().isReleased() || !isOwner()) return false;
        // notify=true：片尾无处可跳（末集/电影）时至少要有提示，不能静默无反应
        return mIntroSkipPlayback.apply(player(), () -> advanceEpisode(true));
    }

    private IntroSkipService.Query buildIntroSkipQuery() {
        long duration = player() == null ? 0 : Math.max(0, player().getDuration());
        return buildIntroSkipQuery(getEpisode(), duration);
    }

    private IntroSkipService.Query buildIntroSkipQuery(Episode episode, long duration) {
        TmdbItem item = getIntroSkipTmdbItem();
        if (item == null || item.getTmdbId() <= 0) return null;
        int season = 0;
        int number = 0;
        if (item.isTv()) {
            TmdbEpisode tmdbEpisode = episode == null ? null : episode.getTmdbEpisode();
            season = tmdbEpisode == null ? 1 : tmdbEpisode.getSeasonNumber();
            number = tmdbEpisode == null ? (episode == null ? 0 : episode.getNumber()) : tmdbEpisode.getNumber();
            if (season < 0 || number <= 0) return null;
        }
        return new IntroSkipService.Query(item.getTmdbId(), getIntroSkipImdbId(), item.getMediaType(), season, number, Math.max(0, duration));
    }

    /**
     * 预热前后各一集。查询不需要时长（IntroDB 不收，TheIntroDB 可选），所以这里传 0 即可；
     * 缓存只按剧集身份存原始段，等那一集真开播时按其实际时长折算，不会再走网络。
     */
    private void preloadAdjacentIntroSkipPlans() {
        if (!Setting.isIntroSkipEnabled()) return;
        TmdbItem item = getIntroSkipTmdbItem();
        if (item == null || item.getTmdbId() <= 0 || !item.isTv()) return;
        String imdbId = getIntroSkipImdbId();
        Episode current = getEpisode();
        for (int offset : new int[]{1, -1}) {
            Episode neighbour = getAdjacentEpisode(offset);
            // getAdjacentEpisode 越界时会夹回当前集，那样预热就是给本集重发一次请求
            if (neighbour == null || neighbour == current) continue;
            IntroSkipService.Query query = buildIntroSkipQuery(neighbour, 0);
            if (query == null) continue;
            mIntroSkipPlayback.preload(query);
        }
    }

    private TmdbItem getIntroSkipTmdbItem() {
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        return item == null ? getTmdbItem() : item;
    }

    private String getIntroSkipImdbId() {
        JsonObject detail = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbDetail();
        JsonObject externalIds = detail != null && detail.has("external_ids") && !detail.get("external_ids").isJsonNull()
                ? detail.getAsJsonObject("external_ids") : null;
        if (externalIds == null || !externalIds.has("imdb_id") || externalIds.get("imdb_id").isJsonNull()) return "";
        return externalIds.get("imdb_id").getAsString();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (isRedirect() || !event.isVod()) return;
        if (mTmdbUIAdapter != null) mTmdbUIAdapter.invalidateSubscription();
        if (mParseAdapter != null) mParseAdapter.addAll(VodConfig.get().getParses());
        if (player() != null) player().dropStaleBundleDanmaku();
    }

    /**
     * 猫源开了内嵌设置页：这次点击的本意就是开网页，本页立刻退场。
     *
     * <p>不能等 detail 结果再判定——那份结果可能被主线程堵住好几秒，这段时间里按返回就会
     * 落回本页（空白播放页）。用请求时刻和本次 detail 起始时间比，确认是自己触发的才退。
     */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCatWebEvent(com.fongmi.android.tv.event.CatWebEvent event) {
        if (isRedirect() || !event.after(detailStartTime)) return;
        SpiderDebug.log("video-flow", "detail yield to cat webview (event) key=%s id=%s", getKey(), getId());
        finish();
    }

    /** 续播补跳的回读：1 秒后打印引擎实际位置，日志里能直接看出补跳有没有落地。 */
    private void logResumeSeekVerify(long target) {
        App.post(() -> {
            if (controller() == null) return;
            SpiderDebug.log("playback", "resume-seek verify target=%d actual=%d duration=%d", target, player().getPosition(), player().getDuration());
        }, 1000L);
    }

    /** 点缩略图后 0.9 秒复核：引擎没真的到目标点就再补一次。 */
    private void retryPreviewCommitIfNeeded(long target) {
        if (controller() == null) return;
        if (previewCommitTarget != target) return;
        previewCommitTarget = C.TIME_UNSET;
        long pos = player().getPosition();
        SpiderDebug.log("playback", "preview-commit verify target=%d actual=%d", target, pos);
        if (Math.abs(pos - target) > 3000) {
            SpiderDebug.log("playback", "preview-commit retry target=%d actual=%d", target, pos);
            pinSeekDisplay(target);
            controller().seekTo(target);
        }
    }

    /** 历史进度在播放后才就绪（TMDB 匹配回来得晚）：此刻显式跳一次，位置取自历史，不读引擎回填值。 */
    private void seekToResumePosition(long positionMs) {
        if (controller() == null) return;
        pinSeekDisplay(positionMs);
        controller().seekTo(positionMs);
        SpiderDebug.log("playback", "resume-seek explicit target=%d", positionMs);
    }

    private void setPosition() {
        if (mHistory == null || hasDiscMenu()) return;
        long position = resolveInitialPlaybackPosition();
        if (position == C.TIME_UNSET || position <= 0) {
            tmdbHistoryResumePending = false;
            mInitialPlaybackPosition = C.TIME_UNSET;
            return;
        }
        mIntroSkipPlayback.setResumePosition(position);
        if (mInitialPlaybackPosition == position) {
            SpiderDebug.log("video-flow", "skip duplicate restore seek position=%d key=%s", position, getHistoryKey());
            mInitialPlaybackPosition = C.TIME_UNSET;
            tmdbHistoryResumePending = false;
            return;
        }
        // 起播位置只有这一份：直接作为播放器的起播位置交下去，exo 与 ijk 都在 prepare 之前生效。
        // 起播之后不补跳、不复核——引擎若真没落到这个位置，那要看 open start-at 日志查引擎原因，
        // 不在这里用 seekTo 掩盖。
        mInitialPlaybackPosition = position;
        pinSeekDisplay(position);
    }

    private void setSpeed() {
        if (mHistory == null) return;
        mBinding.control.action.speed.setText(player().setSpeed(getPlaybackSpeed()));
    }

    private float getPlaybackSpeed() {
        return mHistory == null ? PlayerSetting.getDefaultSpeed() : mHistory.getPlaybackSpeed(PlayerSetting.getDefaultSpeed());
    }

    private void checkEnded(boolean notify) {
        // 先把已播完的本集进度归零再切集：顺序不能反，切完 mHistory 已经是下一集了。
        resetFinishedEpisodeProgress();
        if (mVodEpisodeQueue.hasExplicitRequest()) return;
        if (advancePreparedNext(true)) return;
        if (showKaraokeResultIfNeeded(() -> checkNext(notify))) return;
        checkNext(notify);
    }

    /**
     * 本集播完（自然结束或快进越过片尾）时清掉这一集的进度。
     *
     * <p>不清的话，位置缓存里留着「已越过片尾」的位置，切回上一集时一开播就又满足片尾判据、
     * 立刻被自动推进下一集，用户除非删掉历史否则再也进不去这一集。
     * 只有存在上一集/下一集可切（多集）时才动，单集/电影不适用（没有「再切回来」这回事）。
     */
    private void resetFinishedEpisodeProgress() {
        if (mHistory == null) return;
        Flag flag = getFlag();
        if (flag == null || flag.getEpisodes().size() < 2) return;
        String cacheName = getCurrentHistoryEpisodeCacheName();
        if (!TextUtils.isEmpty(cacheName) && !skipEpisodePositionCache()) {
            // 位置写 0 而不是删记录：删了会被「保存进度」用旧的播放器位置再写回来。
            EpisodePositionCache.get().put(getKey(), historyVodId(), flag.getFlag(), cacheName, 0, mHistory.getDuration());
            Task.execute(() -> EpisodePositionCache.get().save());
        }
        mHistory.setPosition(0);
        syncHistory();
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("playback-ending", "action=reset-progress episode=%s key=%s", cacheName, getKey());
        }
    }

    private void setTrackVisible() {
        PlayerButtonSetting.apply(mBinding.control.action.text, PlayerButtonSetting.TEXT, player().haveTrack(C.TRACK_TYPE_TEXT) || player().isVod());
        PlayerButtonSetting.apply(mBinding.control.action.audio, PlayerButtonSetting.AUDIO, player().haveTrack(C.TRACK_TYPE_AUDIO));
        PlayerButtonSetting.apply(mBinding.control.action.video, PlayerButtonSetting.VIDEO, player().haveTrack(C.TRACK_TYPE_VIDEO));
        applyActionButtonVisibility();
    }

    private void setTitleVisible() {
        PlayerButtonSetting.apply(mBinding.control.action.title, PlayerButtonSetting.TITLE, player().haveTitle());
        applyActionButtonVisibility();
    }

    private MediaMetadata buildMetadata() {
        String title = mHistory.getVodName();
        String episode = getPlaybackEpisode().getName();
        boolean empty = episode.isEmpty() || title.equals(episode);
        String artist = empty ? "" : episode;
        return PlayerManager.buildMetadata(title, artist, getEpisodeArtwork(getPlaybackEpisode()));
    }

    private void setMetadata() {
        player().setMetadata(buildMetadata());
    }

    private void startFlow() {
        if (!PlayerSetting.isAutoChange()) return;
        if (!getSite().isChangeable()) return;
        if (isUseParse()) checkParse();
        else checkFlag();
    }

    private void checkParse() {
        int position = mParseAdapter.getPosition();
        boolean last = position == mParseAdapter.getItemCount() - 1;
        boolean pass = position == 0 || last;
        if (last) initParse();
        if (pass) checkFlag();
        else nextParse(position);
    }

    private void initParse() {
        if (mParseAdapter.getItemCount() == 0) return;
        setParse(mParseAdapter.first());
    }

    private void checkFlag() {
        int position = isGone(mBinding.flag) ? -1 : mFlagAdapter.getPosition();
        if (position == mFlagAdapter.getItemCount() - 1) checkSearch(false);
        else nextFlag(position);
    }

    private void checkSearch(boolean force) {
        if (!force && !PlayerSetting.isAutoChange()) return;
        if (mQuickAdapter.getItemCount() == 0) initSearch(mBinding.name.getText().toString(), true);
        else if (isAutoMode() || force) nextSite();
    }

    private void initSearch(String keyword, boolean auto) {
        setAutoMode(auto);
        setInitAuto(auto);
        revealManualSearch = !auto;
        startSearch(keyword);
        mBinding.part.setTag(keyword);
    }

    private boolean isPass(Site item) {
        if (isAutoMode() && !item.isChangeable()) return false;
        // 屏蔽/内嵌网页这类搜不出东西的源不参与换源搜索，避免白等一轮和被算进搜索统计。
        return SiteSearchScope.isSearchable(item);
    }

    private void startSearch(String keyword) {
        mQuickAdapter.clear();
        mBinding.quick.setVisibility(View.GONE);
        dismissQuickSearchDialog();
        quickSearchDialogClosed = false;
        if (!isInitAuto()) {
            revealManualSearch = false;
            showQuickSearchDialog(new ArrayList<>());
        }
        updateFocus();
        List<Site> sites = new ArrayList<>();
        for (Site site : VodConfig.get().getSites()) if (isPass(site)) sites.add(site);
        SiteHealthStore.sortSites(sites);
        mViewModel.searchContent(sites, keyword, true);
    }

    private void setSearch(Result result) {
        List<Vod> items = result.getList();
        items.removeIf(this::mismatch);
        mQuickAdapter.addAll(items);
        mBinding.quick.setVisibility(View.GONE);
        updateFocus();
        if (!isInitAuto() && !items.isEmpty()) {
            showQuickSearchDialog(items);
        }
        if (isInitAuto() && PlayerSetting.isAutoChange()) nextSite();
        if (items.isEmpty()) return;
        App.removeCallbacks(mR4);
    }

    private void setSearchProgress(SearchProgress progress) {
        if (progress == null || isInitAuto()) return;
        showQuickSearchDialog(new ArrayList<>());
        if (mQuickSearchDialog != null) mQuickSearchDialog.setProgress(progress.current(), progress.total(), progress.finished());
    }

    private void showQuickSearchDialog(List<Vod> items) {
        if (quickSearchDialogClosed) return;
        if (mQuickSearchDialog != null) {
            mQuickSearchDialog.addAll(items);
            return;
        }
        QuickSearchDialog dialog = QuickSearchDialog.create().listener(this).items(items);
        dialog.dismissListener(d -> {
            if (mQuickSearchDialog != dialog) return;
            mQuickSearchDialog = null;
            quickSearchDialogClosed = true;
        });
        mQuickSearchDialog = dialog;
        dialog.show(this);
    }

    private void dismissQuickSearchDialog() {
        QuickSearchDialog dialog = mQuickSearchDialog;
        mQuickSearchDialog = null;
        if (dialog != null) dialog.dismissAllowingStateLoss();
    }

    @Override
    public void onItemClick(Vod item) {
        setAutoMode(false);
        applySearchArtwork(item);
        getDetail(item);
    }

    private boolean mismatch(Vod item) {
        if (getId().equals(item.getId())) return true;
        if (mBroken.contains(item.getId())) return true;
        String keyword = Objects.toString(mBinding.part.getTag(), "");
        if (isAutoMode()) return !item.getName().equals(keyword);
        else return !item.getName().contains(keyword);
    }

    private void nextParse(int position) {
        Parse parse = mParseAdapter.get(position + 1);
        Notify.show(getString(R.string.play_switch_parse, parse.getName()));
        onItemClick(parse);
    }

    private void nextFlag(int position) {
        Flag flag = mFlagAdapter.get(position + 1);
        Notify.show(getString(R.string.play_switch_flag, flag.getFlag()));
        mProgrammaticFlagSwitch = true;
        onItemClick(flag);
        mProgrammaticFlagSwitch = false;
    }

    private void nextSite() {
        if (mQuickAdapter.getItemCount() == 0) return;
        int position = mQuickAdapter.getBestPosition();
        Vod item = mQuickAdapter.get(position);
        Notify.show(getString(R.string.play_switch_site, item.getSiteName()));
        mQuickAdapter.remove(position);
        mBroken.add(getId());
        setInitAuto(false);
        applySearchArtwork(item);
        getDetail(item);
    }

    private void onPaused() {
        cancelKeySeek();
        controller().pause();
    }

    private void onPlay() {
        cancelKeySeek();
        if (mHistory != null && isEnded()) controller().seekTo(mHistory.getOpening());
        if (!player().isEmpty() && isIdle()) controller().prepare();
        controller().play();
    }

    private boolean onSeekBack() {
        cancelKeySeek();
        controller().seekBack();
        return true;
    }

    private boolean onSeekForward() {
        cancelKeySeek();
        controller().seekForward();
        return true;
    }

    private boolean isFullscreen() {
        return fullscreen;
    }

    private void setFullscreen(boolean fullscreen) {
        this.fullscreen = fullscreen;
        PlayerButtonSetting.apply(mBinding.control.action.fullscreen, PlayerButtonSetting.FULLSCREEN, !fullscreen);
        mBinding.control.action.fullscreen.setText(R.string.play_fullscreen);
        applyActionButtonVisibility();
        // 屏显是否常驻取决于是不是全屏，这个状态变化没有回调能通知 OSD，
        // 这里补一次立即重绘，避免进/退全屏后要等下一拍（或手动开关控制栏）才生效。
        if (mOsd != null) mOsd.refresh();
    }

    private void initTmdbMode() {
        // TMDB 模式：通过全局开关或 Intent 参数启用
        if (!isTmdbSourceEnabled()) return;

        mTmdbUIAdapter = new com.fongmi.android.tv.ui.helper.TmdbUIAdapter(this);
        if (!mTmdbUIAdapter.isReady()) {
            SpiderDebug.log("TMDB 增强等待源内嵌数据或 API Key");
        }
        mTmdbUIAdapter.setPersonalAiUpdateListener(this::refreshTmdbPersonalAiRecommendations);
        com.fongmi.android.tv.bean.TmdbItem tmdbItem = getTmdbItem();
        if (tmdbItem != null) {
            SpiderDebug.log("TMDB 模式: 使用传入的 TmdbItem");
        }
    }

    private void applyShortDramaMode() {
        Site site = getSite();
        if (!Setting.isShortDramaSiteEnabled(site == null ? getKey() : site.getKey(), site == null ? "" : site.getName())) return;
        if (!isFullscreen()) enterFullscreen();
        // 优先使用用户手动设置的格式，如果没有设置过则使用短剧默认格式
        int scale = (mHistory != null && mHistory.getScale() != -1) ? mHistory.getScale() : SHORT_DRAMA_SCALE;
        setPreviewScale(scale);
        hideInfo();
    }

    private void setPreviewScale(int scale) {
        String[] array = ResUtil.getStringArray(R.array.select_scale);
        if (scale < 0 || scale >= array.length) return;
        if (mHistory != null) mHistory.setScale(scale);
        applyResizeMode(scale);
        mBinding.control.action.scale.setText(array[scale]);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            cancelTvTouch();
            mKeyDown.releaseSpeed();
        }
        if (!hasFocus || mDialogReturnFocus == null) return;
        View target = mDialogReturnFocus;
        mDialogReturnFocus = null;
        App.post(() -> {
            if (isFinishing() || isDestroyed() || !isFullscreen() || target.getVisibility() != View.VISIBLE) return;
            showControl(target);
        }, 120);
    }

    private boolean isInitAuto() {
        return initAuto;
    }

    private void setInitAuto(boolean initAuto) {
        this.initAuto = initAuto;
    }

    private boolean isAutoMode() {
        return autoMode;
    }

    private void setAutoMode(boolean autoMode) {
        this.autoMode = autoMode;
    }

    public boolean isUseParse() {
        return useParse;
    }

    public void setUseParse(boolean useParse) {
        this.useParse = useParse;
    }

    @Override
    public boolean isControlAudioContent() {
        return isAudioOnly() || isMusicLike();
    }

    private View getFocus1() {
        return mFocus1 == null || mFocus1.getVisibility() != View.VISIBLE ? mBinding.video : mFocus1;
    }

    private boolean hasRememberedFocus() {
        return mFocus2 != null && mFocus2.getVisibility() == View.VISIBLE
                && PlayerControlFocusHelper.isDescendant(mBinding.control.getRoot(), mFocus2)
                && mFocus2 != mBinding.control.action.opening && mFocus2 != mBinding.control.action.ending
                // 「旋转」和片头/片尾一样不算记忆落点：这是一次性动作按钮，不是用户停驻的位置。
                // 上次停在旋转上时，下次唤出控制栏应回到更早的记忆焦点；没有就落到第一颗可见按钮。
                && mFocus2 != mBinding.control.action.rotate;
    }

    private View getFocus2() {
        return hasRememberedFocus() ? mFocus2 : mBinding.control.action.next;
    }

    private boolean dispatchOpeningEndingAdjust(KeyEvent event) {
        if (!KeyUtil.isActionDown(event) || !isVisible(mBinding.control.getRoot())) return false;
        View focus = getCurrentFocus();
        if (focus == mBinding.control.action.opening) return dispatchOpeningAdjust(event);
        if (focus == mBinding.control.action.ending) return dispatchEndingAdjust(event);
        return false;
    }

    private boolean dispatchOpeningAdjust(KeyEvent event) {
        if (KeyUtil.isUpKey(event)) {
            onOpeningAdd();
            return true;
        } else if (KeyUtil.isDownKey(event)) {
            onOpeningSub();
            return true;
        }
        return false;
    }

    private boolean dispatchEndingAdjust(KeyEvent event) {
        if (KeyUtil.isUpKey(event)) {
            onEndingAdd();
            return true;
        } else if (KeyUtil.isDownKey(event)) {
            onEndingSub();
            return true;
        }
        return false;
    }

    /**
     * 「倍速」按钮的上下微调。
     *
     * <p>控制栏样式只给了 DOWN 方向的邻居（{@code Control.nextFocusDown=timeBar}），UP 方向在
     * 控制栏内没有可聚焦目标，{@link PlayerControlFocusHelper#handleKey} 因此会把 UP 判成
     * 「会把焦点甩出控制栏」并吞掉，事件根本到不了 {@code speed.setUpListener()}。
     * 这里在焦点恰为倍速按钮时先接管，与片头/片尾的写法保持一致。
     */
    private boolean dispatchSpeedAdjust(KeyEvent event) {
        if (!KeyUtil.isActionDown(event) || !isVisible(mBinding.control.getRoot())) return false;
        if (getCurrentFocus() != mBinding.control.action.speed) return false;
        if (KeyUtil.isUpKey(event)) {
            onSpeedAdd();
            return true;
        } else if (KeyUtil.isDownKey(event)) {
            onSpeedSub();
            return true;
        }
        return false;
    }

    /**
     * 「旋转」按钮的上键与确定键共用顺时针旋转；下键逆时针旋转。
     * 控制栏焦点辅助会先把 UP 当成焦点移出并吞掉，必须在它之前接管。
     */
    private boolean dispatchRotateAdjust(KeyEvent event) {
        if (!KeyUtil.isActionDown(event) || !isVisible(mBinding.control.getRoot())) return false;
        if (getCurrentFocus() != mBinding.control.action.rotate) return false;
        if (KeyUtil.isUpKey(event)) {
            onRotateAdd();
            return true;
        } else if (KeyUtil.isDownKey(event)) {
            onRotateSub();
            return true;
        }
        return false;
    }

    @Override
    protected boolean dispatchDiscMenuKey(KeyEvent event) {
        // Let TV controls own DPAD/ENTER while visible, including the shared
        // PlaybackActivity dispatch performed by super.dispatchKeyEvent().
        if (isVisible(mBinding.control.getRoot()) || isVisible(mBinding.lutQuick)) return false;
        return super.dispatchDiscMenuKey(event);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // 播放设置面板开着时，菜单/方向/确定/返回这些键只归面板：不让播放页再切控制栏、重开面板。
        // 只有极端情况下按键才会漏到播放页（个别设备对话框窗口没拿到焦点）；音量等系统键照常放行。
        if (PlaybackSettingDialog.isShowing(this)) {
            int keyCode = event.getKeyCode();
            if (KeyUtil.isBackKey(event)) {
                if (KeyUtil.isActionUp(event)) PlaybackSettingDialog.dismissIfShowing(this);
                return true;
            }
            if (KeyUtil.isMenuKey(event)) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    || keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) return true;
        }
        // 预览层只接管「上键进缩略图排」以及焦点已在排内的导航；
        // 左右键仍要留给按住快进会话，否则松手时它拿不到 UP，既不快进、界面也只剩一下闪现。
        if (mSeekPreview != null && mSeekPreview.isActive()) {
            int previewKey = event.getKeyCode();
            boolean previewDown = KeyUtil.isActionDown(event);
            // OK 键在预览条上永远归预览条：不管焦点有没有进排，都跳选中那一格。
            // 以前焦点没进排时 OK 会漏到控制栏，用户点了缩略图却什么都没发生。
            if (KeyUtil.isEnterKey(event)) {
                if (previewDown) mSeekPreview.commitCurrent();
                return true;
            }
            if (mSeekPreview.isRowFocused()) {
                if (mSeekPreview.handleKey(previewKey, previewDown)) return true;
            } else if (previewKey == KeyEvent.KEYCODE_DPAD_UP) {
                if (previewDown) mSeekPreview.handleKey(previewKey, true);
                return true;
            } else if (KeyUtil.isBackKey(event)) {
                if (previewDown) mSeekPreview.dismiss();
                return true;
            }
        }
        if (KeyUtil.isActionDown(event) && (!isFullscreen() || isVisible(mBinding.control.getRoot()) || isVisible(mBinding.lutQuick) || (!KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event) && !KeyUtil.isBackKey(event)))) cancelKeySeek();
        if (KeyUtil.isActionDown(event) && KeyUtil.isBackKey(event)) {
            boolean preview = isVisible(mBinding.widget.center);
            cancelKeySeek();
            if (preview) mBinding.widget.center.setVisibility(View.VISIBLE);
        }
        if (dispatchDiscMenuKey(event)) {
            cancelKeySeek();
            return true;
        }
        if (KeyUtil.isActionUp(event) && KeyUtil.isBackKey(event) && mBinding.lutQuick.hideIfVisible()) return true;
        if (mKeyDown.isChangingSpeed() && KeyUtil.isActionUp(event) && KeyUtil.isUpKey(event)) {
            mKeyDown.releaseSpeed();
            if (isVisible(mBinding.lutQuick)) return dispatchLutQuickKey(event);
            return true;
        }
        if (isVisible(mBinding.lutQuick)) return dispatchLutQuickKey(event);
        if (isFullscreen() && KeyUtil.isMenuKey(event) && isVisible(mBinding.control.getRoot())) {
            onPlaybackSetting();
            return true;
        }
        if (isFullscreen() && KeyUtil.isMenuKey(event)) {
            cancelKeySeek();
            int menuKey = Setting.getFullscreenMenuKey();
            if (menuKey == Setting.FULLSCREEN_MENU_KEY_EPISODES) onEpisodes();
            else if (menuKey == Setting.FULLSCREEN_MENU_KEY_NEXT_EPISODE) onMenuNextEpisode();
            else onToggle();
        }
        // 详情页（小窗预览状态）的菜单键等同于该页可见的「简介」按钮。
        if (!isFullscreen() && KeyUtil.isMenuKey(event) && isVisible(mBinding.content)) {
            onContent();
            return true;
        }
        if (isVisible(mBinding.control.getRoot())) {
            setR1Callback();
            if (dispatchOpeningEndingAdjust(event)) { cancelKeySeek(); return true; }
            if (dispatchSpeedAdjust(event)) { cancelKeySeek(); return true; }
            if (dispatchRotateAdjust(event)) { cancelKeySeek(); return true; }
            if (PlayerControlFocusHelper.handleKey(mBinding.control.getRoot(), getFocus2(), event)) { cancelKeySeek(); return true; }
            if (PlayerControlFocusHelper.containsFocus(mBinding.control.getRoot())) mFocus2 = getCurrentFocus();
        }
        if (onEpisodeKey(event)) { cancelKeySeek(); return true; }
        if (handleEpisodeLongPress(event)) { cancelKeySeek(); return true; }
        if (mAudioStageVisible && isGone(mBinding.control.getRoot()) && dispatchAudioStageKey(event)) { cancelKeySeek(); return true; }
        if (isFullscreen() && isGone(mBinding.control.getRoot()) && mKeyDown.hasEvent(event) && service() != null) return mKeyDown.onKeyDown(event);
        if (KeyUtil.isMediaFastForward(event)) return onSeekForward();
        if (KeyUtil.isMediaRewind(event)) return onSeekBack();
        return super.dispatchKeyEvent(event);
    }

    private boolean dispatchLutQuickKey(KeyEvent event) {
        if (KeyUtil.isEnterKey(event)) return dispatchLutQuickEnter(event);
        if (isLutQuickDirectionKey(event)) return dispatchLutQuickDirection(event);
        if (KeyUtil.isActionDown(event)) focusLutQuickContent();
        boolean handled = super.dispatchKeyEvent(event);
        if (KeyUtil.isActionDown(event)) {
            View focus = getCurrentFocus();
            if (focus == null || !isChildOf(mBinding.lutQuick, focus)) focusLutQuickContent();
        }
        return true;
    }

    private boolean isLutQuickDirectionKey(KeyEvent event) {
        return KeyUtil.isUpKey(event) || KeyUtil.isDownKey(event) || KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event);
    }

    private boolean dispatchLutQuickDirection(KeyEvent event) {
        if (!KeyUtil.isActionDown(event)) return true;
        RecyclerView recycler = findRecyclerView(mBinding.lutQuick);
        View focus = getCurrentFocus();
        if (recycler != null && (focus == recycler || isChildOf(recycler, focus)) && moveLutQuickRecycler(recycler, event)) return true;
        if (focus == null || !isChildOf(mBinding.lutQuick, focus) || focus == recycler) {
            focusLutQuickContent();
            focus = getCurrentFocus();
        }
        if (focus != null && isChildOf(mBinding.lutQuick, focus) && moveLutQuickFocus(focus, event)) return true;
        if (recycler != null && KeyUtil.isDownKey(event) && focusRecyclerItem(recycler)) return true;
        focusLutQuickContent();
        return true;
    }

    private boolean moveLutQuickRecycler(RecyclerView recycler, KeyEvent event) {
        if (!KeyUtil.isUpKey(event) && !KeyUtil.isDownKey(event)) return false;
        RecyclerView.Adapter<?> adapter = recycler.getAdapter();
        if (adapter == null || adapter.getItemCount() <= 0) return false;
        int current = getRecyclerFocusPosition(recycler);
        if (current == RecyclerView.NO_POSITION) return mBinding.lutQuick.focusSelectedEntry();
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

    private boolean moveLutQuickFocus(View focus, KeyEvent event) {
        List<View> focusables = new ArrayList<>();
        collectLutQuickFocusables(mBinding.lutQuick, focusables);
        View target = findLutQuickFocusTarget(focus, focusables, event);
        return target != null && target.requestFocus();
    }

    private void collectLutQuickFocusables(View view, List<View> focusables) {
        if (view == null || view.getVisibility() != View.VISIBLE || !view.isEnabled()) return;
        if (view instanceof RecyclerView recycler) {
            for (int i = 0; i < recycler.getChildCount(); i++) collectLutQuickFocusables(recycler.getChildAt(i), focusables);
            return;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collectLutQuickFocusables(group.getChildAt(i), focusables);
            return;
        }
        if (view.isFocusable()) focusables.add(view);
    }

    private View findLutQuickFocusTarget(View focus, List<View> focusables, KeyEvent event) {
        Rect current = new Rect();
        if (focus == null || !focus.getGlobalVisibleRect(current)) return null;
        View target = null;
        long bestScore = Long.MAX_VALUE;
        for (View item : focusables) {
            if (item == focus) continue;
            Rect candidate = new Rect();
            if (!item.getGlobalVisibleRect(candidate) || !isLutQuickFocusCandidate(current, candidate, event)) continue;
            long score = scoreLutQuickFocusCandidate(current, candidate, event);
            if (score < bestScore) {
                bestScore = score;
                target = item;
            }
        }
        return target;
    }

    private boolean isLutQuickFocusCandidate(Rect current, Rect candidate, KeyEvent event) {
        int dx = candidate.centerX() - current.centerX();
        int dy = candidate.centerY() - current.centerY();
        if (KeyUtil.isLeftKey(event)) return dx < 0 && isSameFocusRow(current, candidate);
        if (KeyUtil.isRightKey(event)) return dx > 0 && isSameFocusRow(current, candidate);
        if (KeyUtil.isUpKey(event)) return dy < 0;
        if (KeyUtil.isDownKey(event)) return dy > 0;
        return false;
    }

    private boolean isSameFocusRow(Rect current, Rect candidate) {
        return Math.abs(candidate.centerY() - current.centerY()) <= Math.max(current.height(), candidate.height());
    }

    private long scoreLutQuickFocusCandidate(Rect current, Rect candidate, KeyEvent event) {
        long dx = Math.abs(candidate.centerX() - current.centerX());
        long dy = Math.abs(candidate.centerY() - current.centerY());
        long primary = KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event) ? dx : dy;
        long secondary = KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event) ? dy : dx;
        return primary * 1000 + secondary;
    }

    private boolean dispatchLutQuickEnter(KeyEvent event) {
        if (KeyUtil.isActionDown(event)) {
            focusLutQuickContent();
            return true;
        }
        if (!KeyUtil.isActionUp(event)) return true;
        View focus = getCurrentFocus();
        if (focus == null || !isChildOf(mBinding.lutQuick, focus) || focus instanceof RecyclerView) {
            if (!focusLutQuickContent()) return true;
            focus = getCurrentFocus();
        }
        if (focus != null && isChildOf(mBinding.lutQuick, focus) && focus.isEnabled()) focus.performClick();
        return true;
    }

    private void cancelKeySeek() {
        if (mKeyDown != null) mKeyDown.cancelSeek();
    }

    @Override
    public boolean canSeek() {
        return service() != null && !isFinishing() && !isDestroyed() && !isPlaybackExiting() && !isRedirect() && isOwner()
                && !player().isEmpty();
    }

    @Override
    public String getSeekSession() {
        return service() == null ? com.fongmi.android.tv.player.PlaybackTrace.NONE : player().getPlaybackTraceId();
    }

    @Override
    public void onSeekCancel() {
        hideCenter();
        cancelPendingSeekPreview();
        mSeekPreviewSessionStarted = false;
        if (mSeekPreview != null) mSeekPreview.dismiss();
    }

    @Override
    public void onSeeking(long time) {
        driveSeekPreview(time);
        mBinding.widget.center.setVisibility(View.VISIBLE);
        mBinding.widget.duration.setText(getTimelineDurationTime());
        // 快进/快退期间引擎可能还报 0（尤其是刚起播或 SMB 正在定位），
        // 屏显一律用「游标起点 + 本次偏移」，绝不留成 00:00。
        long shownAt = Math.max(0, player().getPosition()) + time;
        if (shownAt <= 0 && mSeekPreviewBase > 0) shownAt = mSeekPreviewBase + time;
        mBinding.widget.position.setText(com.fongmi.android.tv.utils.Util.timeMs(Math.max(0, shownAt)));
        mBinding.widget.action.setImageResource(time > 0 ? R.drawable.ic_widget_forward : R.drawable.ic_widget_rewind);
        hideProgress();
    }

    @Override
    public void onSeekEnd(long time) {
        // 松手这一刻要真跳转：先停掉在跑的补帧，别让它和这次 seek 抢同一条连接（电视上最明显）。
        com.fongmi.android.tv.player.TrickplayStore.cancelAll();
        if (seekTo(time)) hideCenter();
        mKeyDown.reset();
        // 松手不立刻收起：留 3 秒让用户按上键进缩略图排挑图；单次点按没弹层的直接结束。
        // 这一次按住到此为止，下一段快进要重新取起点。
        mSeekPreviewSessionStarted = false;
        cancelPendingSeekPreview();
        if (mSeekPreview != null && mSeekPreview.isActive()) mSeekPreview.hold();
    }

    @Override
    public void onSpeedUp() {
        if (!player().isPlaying()) return;
        mBinding.widget.speed.setVisibility(View.VISIBLE);
        mBinding.widget.speed.startAnimation(ResUtil.getAnim(R.anim.forward));
        mBinding.control.action.speed.setText(player().setSpeed(PlayerSetting.getSpeed()));
    }

    @Override
    public void onSpeedEnd() {
        mBinding.widget.speed.clearAnimation();
        mBinding.widget.speed.setVisibility(View.GONE);
        mBinding.control.action.speed.setText(player().setSpeed(getPlaybackSpeed()));
    }

    @Override
    public void onKeyUp() {
        // 上键只是「把控制栏叫出来」：片头/片尾区间内仍停到片头/片尾按钮（原有逻辑），
        // 其余情况落到这一排最中间那个按钮，不再恢复上次点过的按钮。
        // 下键/菜单键（onKeyDown / onToggle）仍走 getFocus2() 的原有记忆逻辑。
        showControl(upKeyFocusTarget());
    }

    /**
     * 上键唤出控制栏时的落点，只看当前播放位置，不看记忆焦点。
     *
     * <p>片头/片尾按钮可见且当前时间正好落在对应区间时，就落到那个按钮上（这是它们的
     * 快捷入口，跟「上次点过什么」无关）；片尾还有「已过中点」的限定，短剧/短片开场阶段
     * 仍给片头。除此以外一律落到这一排可见按钮的中位那个。
     * 下键/菜单键（{@link #onKeyDown()} / onToggle）仍走 {@link #getFocus2()} 的记忆逻辑。
     */
    private View upKeyFocusTarget() {
        long position = player().getPosition();
        long duration = player().getDuration();
        View opening = mBinding.control.action.opening;
        View ending = mBinding.control.action.ending;
        if (isVisible(ending) && isEndingShortcutDue(position, duration)) return ending;
        if (isVisible(opening) && player().canSetOpening(position, duration)) return opening;
        if (isVisible(ending) && player().canSetEnding(position, duration)) return ending;
        return middleActionButton();
    }

    /**
     * 「快播完」时按上键的目标就是设片尾，这个入口必须优先于「恢复上次控件」。
     *
     * <p>09-29 的 c7fba76a46 为修「片头区间唤醒被抢焦点」把片头/片尾两个分支一起收进
     * {@link #hasRememberedFocus()}；而记忆焦点只在进出全屏时清空，用户只要碰过一次控制栏
     * （按过下键、点过选集/字幕/弹幕等），此后整场播放的片尾快捷入口就永久失效，片头分支
     * 却仍会在片头区间生效，表现为「能跳片头、跳不了片尾」。片头区间保留该收敛语义，
     * 片尾区间恢复上游的快捷聚焦。
     *
     * <p>限定「已过中点」才抢焦点：短剧/短片整段都落在两侧可设窗口内，开场阶段按上键
     * 仍应给片头。该条件对长内容恒成立（片尾窗口必定在后半程），不改变原本能命中的场景。
     *
     * <p>该判据只按播放位置算，与记忆焦点无关；上键路径也不再套 {@link #hasRememberedFocus()}
     * 门禁（见 {@link #upKeyFocusTarget()}）。
     */
    private boolean isEndingShortcutDue(long position, long duration) {
        return position > 0 && duration > 0 && position >= duration / 2 && player().canSetEnding(position, duration);
    }

    /**
     * 这一排中间那个按钮：按当前「可见且可获焦」的子项数取中位，跳过被按钮设置隐藏掉的项。
     * 一个都取不到时退回原来的默认目标（next），保证控制栏一定有焦点落点。
     */
    private View middleActionButton() {
        ViewGroup container = mBinding.control.action.container;
        if (container == null) return mBinding.control.action.next;
        List<View> candidates = new ArrayList<>();
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE && child.isFocusable()) candidates.add(child);
        }
        if (candidates.isEmpty()) return mBinding.control.action.next;
        return candidates.get(candidates.size() / 2);
    }

    @Override
    public void onKeyDown() {
        showControl(getFocus2());
    }

    @Override
    public void onKeyCenter() {
        if (player() == null) return;
        if (player().isPlaying()) onPaused();
        else if (player().isEmpty()) onRefresh();
        else onPlay();
        hideControl();
    }

    private boolean handleEpisodeLongPress(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_CENTER && event.getKeyCode() != KeyEvent.KEYCODE_ENTER) return false;
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (!event.isLongPress()) return false;
        View focused = getCurrentFocus();
        if (focused == null) return false;
        // 检查焦点是否在选集卡片上
        if (focused.getId() != R.id.cardContainer) return false;
        RecyclerView episodeView = episodeGridMode ? mBinding.episodeGrid : mBinding.episode;
        RecyclerView.ViewHolder holder = episodeView.findContainingViewHolder(focused);
        if (holder == null) return false;
        int pos = holder.getBindingAdapterPosition();
        if (pos >= 0 && pos < mEpisodeAdapter.getItemCount()) {
            Episode item = mEpisodeAdapter.getItems().get(pos);
            onEpisodeLongClick(item);
            return true;
        }
        return false;
    }

    private boolean onVideoTouch(View view, MotionEvent event) {
        if (dispatchDiscMenuTouch(event)) return true;
        if (!isFullscreen()) return false;
        if (!Setting.isTouchOptimized()) return mKeyDown.onTouchEvent(event);
        boolean handled = mKeyDown.onTouchEvent(event);
        handleTvTouch(event);
        return handled || event.getActionMasked() != MotionEvent.ACTION_CANCEL;
    }

    private void handleTvTouch(MotionEvent event) {
        if (event == null) return;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mTvTouchAxis = TV_TOUCH_NONE;
            mTvTouchMulti = false;
            mTvTouchDownX = event.getX();
            mTvTouchDownY = event.getY();
            mTvTouchBright = Util.getBrightness(this);
            mTvTouchVolume = mTvAudioManager == null ? 0 : mTvAudioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            mTvTouchSeek = 0;
            return;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            mTvTouchMulti = true;
            mTvTouchAxis = TV_TOUCH_NONE;
            hideTvTouchWidgets();
            return;
        }
        if (mTvTouchMulti) {
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) resetTvTouch();
            return;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (event.getPointerCount() != 1) {
                mTvTouchMulti = true;
                mTvTouchAxis = TV_TOUCH_NONE;
                hideTvTouchWidgets();
                return;
            }
            float dx = event.getX() - mTvTouchDownX;
            float dy = mTvTouchDownY - event.getY();
            if (mTvTouchAxis == TV_TOUCH_NONE) {
                float slop = ResUtil.dp2px(20);
                if (Math.hypot(dx, dy) < slop) return;
                mTvTouchAxis = Math.abs(dx) >= Math.abs(dy) ? TV_TOUCH_HORIZONTAL : TV_TOUCH_VERTICAL;
            }
            if (mTvTouchAxis == TV_TOUCH_HORIZONTAL) {
                mKeyDown.releaseSpeed();
                if (player() == null) return;
                mTvTouchSeek = (long) (dx * TV_TOUCH_SEEK_SCALE);
                onSeeking(mTvTouchSeek);
            } else if (mTvTouchDownX <= Math.max(1, mBinding.video.getWidth()) / 2f) {
                mKeyDown.releaseSpeed();
                onBright((int) (applyTvBrightness(dy) * 100));
            } else {
                onVolume(applyTvVolume(dy));
            }
            return;
        }
        if (action == MotionEvent.ACTION_UP) {
            boolean seeking = mTvTouchAxis == TV_TOUCH_HORIZONTAL;
            if (seeking && player() != null) onSeekEnd(mTvTouchSeek);
            mKeyDown.releaseSpeed();
            hideTvTouchWidgets();
            if (seeking) hideCenter();
            resetTvTouch();
        } else if (action == MotionEvent.ACTION_CANCEL) {
            boolean seeking = mTvTouchAxis == TV_TOUCH_HORIZONTAL;
            mKeyDown.releaseSpeed();
            hideTvTouchWidgets();
            if (seeking) hideCenter();
            resetTvTouch();
        }
    }

    private float applyTvBrightness(float deltaY) {
        int height = Math.max(mBinding.video.getMeasuredHeight(), 1);
        float brightness = BrightnessPolicy.scroll(mTvTouchBright, deltaY, height);
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        if (attributes.screenBrightness != brightness) {
            attributes.screenBrightness = brightness;
            getWindow().setAttributes(attributes);
        }
        return brightness;
    }

    private int applyTvVolume(float deltaY) {
        if (mTvAudioManager == null) return 0;
        int max = mTvAudioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (max <= 0) return 0;
        float value = Math.max(0, Math.min(max, mTvTouchVolume + deltaY * 2.0f / Math.max(mBinding.video.getMeasuredHeight(), 1) * max));
        int volume = (int) value;
        mTvAudioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
        return (int) (volume * 100f / max);
    }

    private void resetTvTouch() {
        mTvTouchAxis = TV_TOUCH_NONE;
        mTvTouchMulti = false;
        mTvTouchSeek = 0;
    }

    private void cancelTvTouch() {
        boolean seeking = mTvTouchAxis == TV_TOUCH_HORIZONTAL;
        mKeyDown.releaseSpeed();
        hideTvTouchWidgets();
        if (seeking) hideCenter();
        resetTvTouch();
    }

    private void hideTvTouchWidgets() {
        mBinding.widget.bright.setVisibility(View.GONE);
        mBinding.widget.volume.setVisibility(View.GONE);
        if (isVisible(mBinding.widget.center)) hideCenter();
    }

    public void onBright(int progress) {
        mBinding.widget.bright.setVisibility(View.VISIBLE);
        mBinding.widget.brightProgress.setProgress(progress);
        if (progress < 35) mBinding.widget.brightIcon.setImageResource(R.drawable.ic_widget_bright_low);
        else if (progress < 70) mBinding.widget.brightIcon.setImageResource(R.drawable.ic_widget_bright_medium);
        else mBinding.widget.brightIcon.setImageResource(R.drawable.ic_widget_bright_high);
    }

    public void onVolume(int progress) {
        mBinding.widget.volume.setVisibility(View.VISIBLE);
        mBinding.widget.volumeProgress.setProgress(progress);
        if (progress < 35) mBinding.widget.volumeIcon.setImageResource(R.drawable.ic_widget_volume_low);
        else if (progress < 70) mBinding.widget.volumeIcon.setImageResource(R.drawable.ic_widget_volume_medium);
        else mBinding.widget.volumeIcon.setImageResource(R.drawable.ic_widget_volume_high);
    }

    @Override
    public void onSingleTap() {
        if (isFullscreen()) onToggle();
    }

    @Override
    public void onDoubleTap() {
        if (isFullscreen()) onKeyCenter();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode == RESULT_OK && requestCode == 1001) PlayerHelper.onExternalResult(data, service()::dispatchNext, controller()::seekTo);
    }

    @Override
    protected void onStart() {
        mNextEpisodePreloadForeground = true;
        super.onStart();
        republishPluginEpisodeContext();
        mClock.stop().start();
        mPlayerUi.onStart();
        if (service() != null) refreshLyrics();
        setPlayParamsState();
    }

    @Override
    protected void onStop() {
        applyMetadataContent(MetadataDetailContent.EMPTY);
        cancelTvTouch();
        mNextEpisodePreloadForeground = false;
        resetNextEpisodePreload();
        cancelKeySeek();
        super.onStop();
        mKeyDown.releaseSpeed();
        mPlayerUi.onStop();
        if (mKaraoke != null) mKaraoke.clear();
        stopAudioCoverRotation();
        if (PlayerSetting.isBackgroundOff()) mClock.stop();
        // 取消延迟播放，防止 Activity 进入后台后才触发播放导致声音残留
        App.removeCallbacks(mPendingFastTmdbPlaybackStart);
        if (mOriginFallbackPending && !isChangingConfigurations()) finish();
    }

    @Override
    protected void onBackInvoked() {
        // 返回键第一下只收预览条，别顺手退全屏/结束播放。
        if (mSeekPreview != null && mSeekPreview.isActive()) {
            cancelPendingSeekPreview();
            mSeekPreviewSessionStarted = false;
            mSeekPreview.dismiss();
            hideCenter();
            return;
        }
        if (mBinding.lutQuick.hideIfVisible()) {
            return;
        } else if (isVisible(mBinding.control.getRoot())) {
            hideControl();
        } else if (isVisible(mBinding.widget.center)) {
            cancelKeySeek();
            hideCenter();
        } else if (isFullscreen()) {
            exitFullscreen();
        } else {
            finishVideoPlayback();
        }
    }

    private void finishVideoPlayback() {
        if (isPlaybackExiting()) return;
        mViewModel.stopSearch();
        markPlaybackExiting();
        saveHistory(true);
        stopPlayback();
        if (isTaskRoot()) startActivity(HomeEntryActivity.intent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        super.onBackInvoked();
    }

    @Override
    protected void markPlaybackExiting() {
        if (isPlaybackExiting()) return;
        super.markPlaybackExiting();
        mIntroSkipPlayback.reset();
        cancelAiSeasonAnalysis(false);
        mPersonalRecommendationGeneration++;
        mPersonalRecommendationTasks.close();
        mTmdbRatingTasks.close();
        if (mTmdbHeaderView != null) mTmdbHeaderView.onDestroy();
        if (mTmdbUIAdapter != null) mTmdbUIAdapter.release();
    }
    @Override
    protected void onPause() {
        if (isFinishing() && !isChangingConfigurations()) persistOriginProgress(true);
        super.onPause();
    }

    /* ---------------- 海阔规则：refreshVideoUrl ---------------- */

    /**
     * 手册 {@code refreshVideoUrl(url, reset)}：把「当前这一集」换成规则给的新地址继续播。
     *
     * <p>落到 {@code PlayerManager.refreshPlaybackResult}：沿用换线路/换内核那段「重建引擎、
     * 恢复位置」的机制，但不动内核选择与解码开关。不重新解析详情、不切集、不改标题；
     * {@code reset=true} 才从 0 开始。
     * 规则地址里带的 {@code @headers=} 已在引擎侧剥进 headers，这里合并进 Result 头。
     */
    @Override
    public boolean refreshPlayUrl(String url, java.util.Map<String, String> headers, boolean reset) {
        if (android.text.TextUtils.isEmpty(url)) return false;
        if (player() == null) {
            com.github.catvod.crawler.SpiderDebug.log("hiker", "refreshVideoUrl 当前没有播放器，已忽略 url=%s", url);
            return false;
        }
        final String target = url;
        final java.util.Map<String, String> extra = headers == null
                ? new java.util.LinkedHashMap<>() : new java.util.LinkedHashMap<>(headers);
        final boolean fromStart = reset;
        // 播放实例、选集状态、进度都只在主线程读，避免规则线程读到半更新的状态
        com.fongmi.android.tv.App.post(() -> {
            try {
                PlayerManager manager = player();
                com.fongmi.android.tv.bean.Flag flag = getFlag();
                com.fongmi.android.tv.bean.Episode episode = getEpisode();
                if (manager == null || flag == null || episode == null) {
                    com.github.catvod.crawler.SpiderDebug.log("hiker", "refreshVideoUrl 当前没有在播的一集，已忽略 url=%s", target);
                    return;
                }
                long position = fromStart ? 0 : manager.getPosition();
                float speed = manager.getSpeed();
                boolean repeat = manager.isRepeatOne();
                java.util.Map<String, String> merged = new java.util.LinkedHashMap<>();
                java.util.Map<String, String> current = manager.getHeaders();
                if (current != null) merged.putAll(current);
                merged.putAll(extra);
                com.fongmi.android.tv.bean.Result result = new com.fongmi.android.tv.bean.Result();
                result.setUrl(target);
                result.setHeader(merged);
                com.github.catvod.crawler.SpiderDebug.log("hiker",
                        "refreshVideoUrl key=%s url=%s headers=%d reset=%s position=%d",
                        getKey(), target, merged.size(), String.valueOf(fromStart), position);
                manager.refreshPlaybackResult(result, activePlaybackKey(), buildMetadata(), isUseParse(),
                        position, speed, repeat);
            } catch (Throwable e) {
                com.github.catvod.crawler.SpiderDebug.log("hiker", "refreshVideoUrl 播放器接管失败 url=%s err=%s\n%s",
                        target, e.toString(), android.util.Log.getStackTraceString(e));
            }
        });
        return true;
    }

    @Override
    protected void onDestroy() {
        com.fongmi.android.tv.plugin.hiker.HikerPlay.detach(this);
        TrickplayStore.stopBackground();
        closeMetadataSession();
        invalidateShortDramaQueue("destroy");
        cancelPendingEpisodeGridFocus();
        cancelPendingArrayFocus();
        cancelTvTouch();
        mIntroSkipPlayback.reset();
        cancelAiSeasonAnalysis(false);
        mNextEpisodePreloadForeground = false;
        resetNextEpisodePreload();
        mDanmakuRetired = true;
        invalidateAutoDanmaku();
        cancelKeySeek();
        if (mCustomButtonPlayer != null) {
            mCustomButtonPlayer.removeCustomButtonStateListener(mCustomButtonStateListener);
            mCustomButtonPlayer = null;
        }
        if (mDiscMenuPlayer != null) {
            mDiscMenuPlayer.removeDiscMenuStateListener(mDiscMenuStateListener);
            mDiscMenuPlayer = null;
        }
        mLyricsSearchSeq++;
        mLyricsRefreshSeq++;
        dismissLyricsResultDialog();
        if (mLyrics != null) mLyrics.release();
        if (mKaraoke != null) mKaraoke.release();
        subtitlePlaybackSession.stop(this);
        mPlayerUi.release();
        mPersonalRecommendationGeneration++;
        mPersonalRecommendationTasks.close();
        mTmdbRatingTasks.close();
        if (mTmdbHeaderView != null) mTmdbHeaderView.onDestroy();
        if (mTmdbUIAdapter != null) mTmdbUIAdapter.release();
        saveHistory(true);
        DanmakuApi.cancel(mDanmakuOwnerTag);
        stopBackdropAutoScroll();
        dismissQuickSearchDialog();
        RefreshEvent.keep();
        App.removeCallbacks(mR1, mR2, mR3, mR4, mSeekProgressFallback, mSeekProgressCeiling, mAudioRefreshLyricsRunnable, mApplyAudioBackgroundRunnable, mHideAudioFocusRunnable);
        App.removeCallbacks(mPendingFastTmdbPlaybackStart);
        App.removeCallbacks(mTmdbDetailTimeout);
        App.removeCallbacks(mTmdbEpisodeTimeout);
        resetPendingTmdbBind();
        if (mViewModel != null) {
            mViewModel.getResult().removeObserver(mObserveDetail);
            mViewModel.getPlayer().removeObserver(mObservePlayer);
            mViewModel.getSearch().removeObserver(mObserveSearch);
            mViewModel.getSearchProgress().removeObserver(mObserveSearchProgress);
        }
        SiteHealthStore.flush();
        super.onDestroy();
        // 运行时内核覆盖只属于本次播放页；配置变更重建时保留，避免重建后又回到 MPV。
        // 从历史重新播放 SMB/AVI 时 intent 不一定带 smb_source，但老容器自动策略同样会写入
        // IJK 覆盖；若只在 smb_source 为真时清理，覆盖会泄漏到以后所有普通播放，表现为“强制 IJK”。
        if (!isChangingConfigurations()) {
            PlayerSetting.clearRuntimePlayerOverride();
        }
    }

    @Override
    public String getSubtitlePlaybackKey() {
        return getHistoryKey();
    }

    @Override
    public Site getSubtitleSite() {
        return getSite();
    }

    @Override
    public Vod getSubtitleVod() {
        return mVod;
    }

    @Override
    public Episode getSubtitleEpisode() {
        return getEpisode();
    }

    @Override
    public TmdbItem getSubtitleTmdbItem() {
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        return item == null ? getTmdbItem() : item;
    }

    @Override
    public TmdbEpisode getSubtitleTmdbEpisode() {
        Episode episode = getEpisode();
        return episode == null ? null : episode.getTmdbEpisode();
    }

    @Override
    public PlayerManager getSubtitlePlayer() {
        return player();
    }

    @Override
    public boolean isSubtitleHostActive() {
        return !isFinishing() && !isDestroyed() && service() != null && player() != null && !player().isReleased() && !player().isEmpty() && isOwner();
    }

private class AudioQueueAdapter extends RecyclerView.Adapter<AudioQueueAdapter.Holder> {

        private final List<Episode> items = new ArrayList<>();
        private int selected = -1;

        private void setItems(List<Episode> next, int selected) {
            items.clear();
            if (next != null) items.addAll(next);
            this.selected = selected;
            notifyDataSetChanged();
        }

        private int getSelectedPosition() {
            return selected;
        }

        @Override
        public int getItemCount() {
            return Math.max(1, items.size());
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(parent.getContext());
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setFocusable(true);
            row.setFocusableInTouchMode(false);
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(44)));

            TextView title = createAudioSheetText("", 14, false);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.setSingleLine(true);
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setBackground(null);
            row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

            ImageView remove = createAudioSheetInlineIconButton(R.drawable.ic_action_delete, () -> {});
            row.addView(remove, new LinearLayout.LayoutParams(ResUtil.dp2px(36), ResUtil.dp2px(36)));
            return new Holder(row, title, remove);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            if (items.isEmpty()) {
                holder.title.setText(getString(R.string.player_audio_playlist_empty));
                holder.title.setTextColor(0x99FFFFFF);
                holder.remove.setVisibility(View.GONE);
                holder.remove.setFocusable(false);
                holder.row.setBackground(null);
                holder.row.setOnClickListener(null);
                holder.row.setOnLongClickListener(null);
                holder.row.setOnKeyListener(null);
                holder.remove.setOnKeyListener(null);
                return;
            }
            Episode item = items.get(position);
            boolean active = position == selected;
            holder.title.setText((position + 1) + ". " + item.getDisplayName());
            holder.title.setTextColor(active ? SHEET_TEXT_PRIMARY : SHEET_TEXT_SECONDARY);
            holder.remove.setVisibility(View.VISIBLE);
            holder.remove.setFocusable(true);
            holder.remove.setOnClickListener(v -> removeAudioQueueEpisode(item));
            holder.remove.setOnKeyListener((v, keyCode, event) -> {
                if (!KeyUtil.isLeftKey(event)) return false;
                if (KeyUtil.isActionDown(event)) holder.row.requestFocus();
                return true;
            });
            holder.row.setBackground(audioSheetItemBackground(active));
            holder.row.setOnClickListener(v -> playAudioQueueEpisode(item));
            holder.row.setOnLongClickListener(v -> {
                removeAudioQueueEpisode(item);
                return true;
            });
            holder.row.setOnKeyListener((v, keyCode, event) -> {
                if (!KeyUtil.isRightKey(event) || holder.remove.getVisibility() != View.VISIBLE) return false;
                if (KeyUtil.isActionDown(event)) holder.remove.requestFocus();
                return true;
            });
        }

        private class Holder extends RecyclerView.ViewHolder {

            private final LinearLayout row;
            private final TextView title;
            private final ImageView remove;

            private Holder(@NonNull LinearLayout row, TextView title, ImageView remove) {
                super(row);
                this.row = row;
                this.title = title;
                this.remove = remove;
            }
        }
    }

private interface LyricsChoiceHandler {
        void onChoice(int which);
    }

private interface AudioTextInputHandler {
        void onSubmit(String text);
    }

private interface LyricsLongSetter {
        void set(long value);
    }

private interface LyricsLongGetter {
        long get();
    }

private interface SegmentClickHandler {
        void onClick(int index);
    }

private String getEpisodePlayFlag(Flag flag, Episode episode) {
        String value = mAudioQueueFlags.get(audioQueueEpisodeKey(episode));
        return TextUtils.isEmpty(value) ? flag == null ? "" : flag.getFlag() : value;
    }

private boolean isAudioQueueEpisode(Episode episode) {
        return !TextUtils.isEmpty(mAudioQueueFlags.get(audioQueueEpisodeKey(episode)));
    }

private String audioQueueEpisodeKey(Episode episode) {
        if (episode == null) return "";
        return episode.getName().concat("|").concat(episode.getUrl());
    }

@Override
    protected void onControllerReady(Player controller) {
        mBinding.audioSeek.setPlayer(controller);
    }

private void ensureImmersiveAudioControllers() {
        if (mLyrics != null && mKaraoke != null) return;
        mLyrics = new LyricsController(mBinding.lyrics);
        mLyrics.setSecondaryView(mBinding.audioLyrics);
        mBinding.audioLyrics.setAudioStageMode(true);
        mBinding.audioLyrics.setSeekListener(this::onAudioLyricsSeek);
        mBinding.audioLyrics.setSuppressed(true);
        mKaraoke = new KaraokeController();
        mKaraoke.setListener((status, track, sample, snapshot) -> {
            boolean playing = service() != null && player().isPlaying();
            mBinding.karaoke.setPlaying(playing);
            mBinding.audioKaraoke.setPlaying(playing);
            mBinding.karaoke.setState(status, track, sample, snapshot);
            mBinding.audioKaraoke.setState(status, track, sample, snapshot);
            syncKaraokeStageVisibility();
        });
    }

private void disableLeanbackDesktopLyrics() {
        if (PlayerSetting.isDesktopLyrics()) PlayerSetting.putDesktopLyrics(false);
    }

private void setupSeekPreview() {
        if (mSeekPreview != null) return;
        mSeekPreview = new SeekPreviewStrip(this);
        mSeekPreview.setListener(new SeekPreviewStrip.Listener() {
            @Override
            public void onCommit(long positionMs) {
                SpiderDebug.log("playback", "preview-commit target=%d pos=%d canSeek=%b", positionMs,
                        player() == null ? -1 : player().getPosition(), canSeek());
                if (!canSeek()) return;
                boolean wasPlaying = player() != null && player().isPlaying();
                onSeekStarted(positionMs);
                markPreviewSeek(positionMs);
                pinSeekDisplay(positionMs);
                // 先停掉正在跑的补帧会话，把 SMB 连接让给这次跳转；否则抽帧和 seek 抢同一条连接，
                // 表现就是「卡的时候点略图不跳」。
                com.fongmi.android.tv.player.TrickplayStore.cancelAll();
                controller().seekTo(positionMs);
                controller().play();
                // 点略图跳过去后必须继续播：起播/long-press 收尾那条路径可能把播放状态压回暂停，
                // 这里在跳转后补一次确认，只在“点之前本来在播”时才补，不把用户主动暂停弄成自动播。
                if (wasPlaying) App.post(() -> {
                    try {
                        if (player() != null && !player().isPlaying()) {
                            controller().play();
                            SpiderDebug.log("playback", "preview-commit resume state=replay");
                        }
                    } catch (Throwable ignored) {
                    }
                }, 900L);
                hideCenter();
                logSeekVerify(positionMs);
                previewCommitTarget = positionMs;
                App.post(() -> retryPreviewCommitIfNeeded(positionMs), 900L);
            }

            @Override
            public void onDismiss() {
            }
        });
        android.view.ViewGroup content = findViewById(android.R.id.content);
        if (content == null) return;
        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(mSeekPreview, params);
    }

    /**
     * 长按期间按偏移量驱动游标。起始位置只取一次：进度条跟的是「原位置 + 累计步进」，
     * 不是引擎已经跳过的位置。
     */
    /**
     * 单次点按不弹预览层（否则每次快进 10 秒都会闪一排图）；按住超过 450ms 才展示，
     * 也就是等遥控器出重复键之后，露出「游标 + 缩略图」。
     */
    private void driveSeekPreview(long offsetMs) {
        if (mSeekPreview == null) return;
        // 只在全屏播放时弹预览条：详情页/半屏那层不该盖一排图。
        if (!isFullscreen()) return;
        // 网络源不抽帧：保持原来的双箭头快进/快退，不弹预览条。
        if (!com.fongmi.android.tv.player.TrickplayStore.supports(player().getUrl())) return;
        // 上一排还在停留窗口里就开始新一次快进：它记的是上一段的起点，先收掉重新定位。
        if (mSeekPreview.isActive() && !mSeekPreviewSessionStarted) {
            cancelPendingSeekPreview();
            mSeekPreview.dismiss();
        }
        mSeekPreviewSessionStarted = true;
        mSeekPreviewOffset = offsetMs;
        if (!mSeekPreview.isActive()) {
            if (!mSeekPreviewPending) {
                mSeekPreviewBase = Math.max(0, player().getPosition());
                mSeekPreviewHeaders = player().getHeaders();
                mSeekPreviewPending = true;
                mSeekPreviewHandler.postDelayed(mSeekPreviewShow, 450L);
            }
            return;
        }
        mSeekPreview.update(mSeekPreviewBase + offsetMs, (int) Math.signum(offsetMs));
    }

    private void showPendingSeekPreview() {
        if (!mSeekPreviewPending || mSeekPreview == null) return;
        mSeekPreviewPending = false;
        if (!canSeek()) return;
        mSeekPreview.begin(player().getDuration(), mSeekPreviewBase + mSeekPreviewOffset,(int) Math.signum(mSeekPreviewOffset),
                player().getUrl(), mSeekPreviewHeaders);
    }

    private void cancelPendingSeekPreview() {
        mSeekPreviewHandler.removeCallbacks(mSeekPreviewShow);
        mSeekPreviewPending = false;
    }

    private void setupAudioStageOverlay() {
        mBinding.audioStage.setSaveFromParentEnabled(false);
        ViewGroup parent = (ViewGroup) mBinding.audioStage.getParent();
        if (parent != null) parent.removeView(mBinding.audioStage);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
        params.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        mBinding.progressLayout.addOverlayView(mBinding.audioStage, params);
        mBinding.audioStage.bringToFront();
        // 与手机端一致：重挂 overlay 不改变音频舞台的显示状态，只由判据决定。
        mAudioStageVisible = shouldUseImmersiveAudio();
        mBinding.audioStage.setVisibility(mAudioStageVisible ? View.VISIBLE : View.GONE);
    }

private void setupAudioStageFocusFeedback() {
        View.OnFocusChangeListener listener = (view, hasFocus) -> {
            if (hasFocus) showAudioStageFocusHighlight(view);
            else if (isAudioStageIconButton(view)) view.setBackground(ResUtil.getDrawable(R.drawable.selector_audio_action_icon));
        };
        for (View view : audioStageFocusButtons()) view.setOnFocusChangeListener(listener);
    }

private View[] audioStageFocusButtons() {
        return new View[]{
                mBinding.audioRepeatAction, mBinding.audioPrev, mBinding.audioPlay, mBinding.audioNext, mBinding.audioQueueAction,
                mBinding.audioLyricsAction, mBinding.audioKaraokeAction, mBinding.audioMoreAction,
                mBinding.audioCastAction, mBinding.audioKeepAction, mBinding.audioSettingAction, mBinding.audioTrackAction, mBinding.audioSubtitleAction, mBinding.audioInfoAction,
                mBinding.audioBackgroundAction
        };
    }

private void showAudioStageFocusHighlight(@Nullable View target) {
        if (target == null) return;
        App.removeCallbacks(mHideAudioFocusRunnable);
        resetAudioStageIconBackgrounds();
        if (isAudioStageIconButton(target)) target.setBackground(ResUtil.getDrawable(R.drawable.shape_audio_action_icon_focused));
        App.post(mHideAudioFocusRunnable, 3000);
    }

private void hideAudioStageFocusHighlight() {
        resetAudioStageIconBackgrounds();
    }

private void resetAudioStageIconBackgrounds() {
        for (View view : audioStageIconButtons()) view.setBackground(ResUtil.getDrawable(R.drawable.selector_audio_action_icon));
    }

private boolean isAudioStageIconButton(View view) {
        for (View item : audioStageIconButtons()) if (view == item) return true;
        return false;
    }

private View[] audioStageIconButtons() {
        return new View[]{
                mBinding.audioRepeatAction, mBinding.audioPrev, mBinding.audioPlay, mBinding.audioNext, mBinding.audioQueueAction,
                mBinding.audioLyricsAction, mBinding.audioKaraokeAction, mBinding.audioMoreAction
        };
    }

private void restoreAudioEpisodeDisplayNames(List<Episode> items) {
        if (items == null) return;
        for (Episode item : items) {
            String title = mAudioQueueTitles.get(audioQueueEpisodeKey(item));
            item.setDisplayName(TextUtils.isEmpty(title) ? item.getRawDisplayName() : title);
        }
    }

private void onAudioLyricsSeek(long positionMs) {
        if (service() == null || player().isEmpty()) return;
        long duration = player().getDuration();
        long target = duration > 0 ? Math.min(Math.max(0, positionMs), Math.max(0, duration - 500)) : Math.max(0, positionMs);
        player().seekTo(target);
        if (mHistory != null) mHistory.setPosition(target);
        if (mLyrics != null) mLyrics.update(target);
    }

private boolean onLyricsSearch() {
        if (!isLyricsSearchAvailable()) return false;
        LyricsRequest request = service() == null ? null : LyricsRequest.from(player());
        String keyword = request == null ? getName() : request.displayKeyword();
        String signature = getLyricsSearchSuggestionSignature(request, getName());
        showLyricsSearchSheet(keyword, request, signature, ++mLyricsSearchSheetSeq);
        return true;
    }

private void showLyricsSearchSheet(String keyword, @Nullable LyricsRequest request, String signature, int sheetSeq) {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        if (ResUtil.isLand(this)) {
            int height = audioDrawerHeight();
            root.setMinimumHeight(height);
            root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        }
        root.addView(createAudioSheetTitle(getString(R.string.player_lyrics_reload)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setMaxLines(1);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0x70FFFFFF);
        input.setHint(getString(R.string.player_lyrics_keyword));
        input.setTextSize(15);
        input.setPadding(ResUtil.dp2px(14), 0, ResUtil.dp2px(14), 0);
        input.setBackground(audioSheetControlBackground(0x14FFFFFF, 0x32FFFFFF));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT | InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setText(TextUtils.isEmpty(keyword) ? "" : keyword);
        if (input.getText() != null) input.setSelection(input.getText().length());
        row.addView(input, new LinearLayout.LayoutParams(0, ResUtil.dp2px(50), 1));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(ResUtil.dp2px(50), ResUtil.dp2px(50));
        searchParams.leftMargin = ResUtil.dp2px(10);
        View searchButton = createAudioSheetIconButton(R.drawable.ic_action_search, () -> submitLyricsSearchSheet(input, request));
        row.addView(searchButton, searchParams);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputParams.topMargin = ResUtil.dp2px(12);
        root.addView(row, inputParams);

        dialog.setContentView(root);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            submitLyricsSearchSheet(input, request);
            return true;
        });
        LinearLayout suggestionsRoot = new LinearLayout(this);
        suggestionsRoot.setOrientation(LinearLayout.VERTICAL);
        root.addView(suggestionsRoot, audioSheetWrapTopParams(8));

        TextView status = createAudioSheetText("", 13, false);
        status.setTextColor(SHEET_TEXT_MUTED);
        status.setVisibility(View.GONE);
        root.addView(status, audioSheetTopParams(8, 26));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setVisibility(View.GONE);
        mLyricsResultList = new LinearLayout(this);
        mLyricsResultList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(mLyricsResultList, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, ResUtil.isLand(this)
                ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1)
                : lyricsResultSheetParams(1));

        showLyricsSearchSheetDialog(dialog);
        focusLyricsSearchTarget(input, searchButton);
        dialog.setOnCancelListener(d -> mLyricsSearchSeq++);
        dialog.setOnDismissListener(d -> {
            if (mLyricsSearchDialog == dialog) {
                mLyricsSearchDialog = null;
                mLyricsSearchSheetSeq++;
            }
            if (mLyricsResultDialog == dialog) {
                mLyricsResultDialog = null;
                mLyricsResultList = null;
                mLyricsSearchStatus = null;
            }
        });
        mLyricsSearchDialog = dialog;
        mLyricsResultDialog = dialog;
        mLyricsSearchStatus = status;
        loadLyricsSearchSuggestions(dialog, suggestionsRoot, input, searchButton, request, keyword, signature, sheetSeq, mLyricsSearchSeq);
    }

private void focusLyricsSearchTarget(EditText input, View focusTarget) {
        if (input == null || focusTarget == null) return;
        input.clearFocus();
        Util.hideKeyboard(input);
        focusTarget.requestFocus();
    }

private void loadLyricsSearchSuggestions(BottomSheetDialog dialog, LinearLayout root, EditText input, View searchButton, @Nullable LyricsRequest request, String keyword, String signature, int sheetSeq, int searchSeqAtOpen) {
        Task.execute(() -> {
            List<String> suggestions = request == null ? LyricsRequest.searchSuggestions(keyword) : request.searchSuggestions();
            List<String> values = withLastLyricsSearchSuggestion(suggestions, signature);
            App.post(() -> {
                if (sheetSeq != mLyricsSearchSheetSeq || !dialog.isShowing()) return;
                View firstSuggestion = addLyricsSearchSuggestions(root, input, searchButton, request, values);
                View focusTarget = firstSuggestion == null ? searchButton : firstSuggestion;
                focusLyricsSearchTarget(input, focusTarget);
                focusTarget.postDelayed(() -> focusLyricsSearchTarget(input, focusTarget), 220);
                focusTarget.postDelayed(() -> focusLyricsSearchTarget(input, focusTarget), 420);
                String current = input.getText() == null ? "" : input.getText().toString();
                String autoKeyword = firstLyricsSearchSuggestion(values);
                if (!TextUtils.isEmpty(autoKeyword) && mLyricsSearchSeq == searchSeqAtOpen && (TextUtils.isEmpty(current) || TextUtils.equals(current, keyword))) {
                    searchLyrics(autoKeyword, request, true);
                }
            });
        });
    }

private String firstLyricsSearchSuggestion(List<String> suggestions) {
        if (suggestions == null) return "";
        for (String suggestion : suggestions) {
            String value = Objects.toString(suggestion, "").trim();
            if (!TextUtils.isEmpty(value)) return value;
        }
        return "";
    }

@Nullable
    private View addLyricsSearchSuggestions(LinearLayout root, EditText input, View searchButton, @Nullable LyricsRequest request, List<String> suggestions) {
        root.removeAllViews();
        if (suggestions == null || suggestions.isEmpty()) return null;
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(HorizontalScrollView.OVER_SCROLL_NEVER);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        View first = null;
        int count = Math.min(8, suggestions.size());
        for (int i = 0; i < count; i++) {
            String text = suggestions.get(i);
            if (TextUtils.isEmpty(text)) continue;
            TextView chip = createLyricsSearchSuggestionChip(input, searchButton, request, text);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(32));
            if (row.getChildCount() > 0) params.leftMargin = ResUtil.dp2px(6);
            row.addView(chip, params);
            if (first == null) first = chip;
        }
        if (row.getChildCount() == 0) return null;
        scroll.addView(row, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(32)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32));
        params.topMargin = ResUtil.dp2px(8);
        root.addView(scroll, params);
        return first;
    }

private TextView createLyricsSearchSuggestionChip(EditText input, View searchButton, @Nullable LyricsRequest request, String text) {
        TextView chip = createAudioSheetText(text, 13, false);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setPadding(ResUtil.dp2px(10), 0, ResUtil.dp2px(10), 0);
        chip.setTextColor(SHEET_TEXT_SECONDARY);
        chip.setBackground(audioSheetControlBackground(SHEET_CONTROL_BG_SUBTLE, SHEET_CONTROL_STROKE));
        setAudioSheetFocusable(chip);
        chip.setOnClickListener(v -> {
            input.setText(text);
            if (input.getText() != null) input.setSelection(input.getText().length());
            focusLyricsSearchTarget(input, searchButton);
            searchLyrics(text, request, false);
        });
        return chip;
    }

private void submitLyricsSearchSheet(EditText input, @Nullable LyricsRequest request) {
        String keyword = input.getText() == null ? "" : input.getText().toString().trim();
        if (TextUtils.isEmpty(keyword)) {
            input.setError(getString(R.string.player_lyrics_keyword_required));
            return;
        }
        Util.hideKeyboard(input);
        searchLyrics(keyword, request, false);
    }

private void checkPlay() {
        setR1Callback();
        if (player().isPlaying()) onPaused();
        else if (player().isEmpty()) onRefresh();
        else onPlay();
    }

private void onAudioQueue() {
        restoreActiveAudioPlaylist();
        showAudioQueueSheet(getAudioStageTitle());
    }

private void showAudioQueueSheet(String keyword) {
        showAudioQueueSheet(keyword, AUDIO_QUEUE_TAB_CURRENT, false);
    }

private void showAudioQueueSheet(String keyword, int selectedTab, boolean focusSearch) {
        if (mAudioQueueDialog != null && mAudioQueueDialog.isShowing()) mAudioQueueDialog.dismiss();
        int tab = selectedTab == AUDIO_QUEUE_TAB_SEARCH ? AUDIO_QUEUE_TAB_SEARCH : AUDIO_QUEUE_TAB_CURRENT;
        boolean queueDrawer = tab == AUDIO_QUEUE_TAB_CURRENT && isLandscapeAudioSheet();
        Dialog dialog = queueDrawer ? createAudioQueueDialog() : createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        if (tab == AUDIO_QUEUE_TAB_CURRENT && isLandscapeAudioSheet()) styleAudioQueueDrawerRoot(root);
        if (tab == AUDIO_QUEUE_TAB_SEARCH) {
            root.addView(createAudioQueueSearchHeader(dialog), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));
        } else {
            root.addView(createAudioPlaylistHeader(dialog), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(42)));
        }

        TextInputEditText input = null;
        if (tab == AUDIO_QUEUE_TAB_SEARCH) {
            ScrollView scroll = new ScrollView(this);
            LinearLayout content = new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextInputLayout layout = new TextInputLayout(this);
            styleAudioSheetInput(layout, getString(R.string.player_audio_playlist_search_hint));
            input = new TextInputEditText(layout.getContext());
            input.setSingleLine(true);
            input.setMaxLines(1);
            input.setTextColor(Color.WHITE);
            input.setHintTextColor(0x70FFFFFF);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT | InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE);
            input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            input.setText(TextUtils.isEmpty(keyword) ? "" : keyword);
            if (input.getText() != null) input.setSelection(input.getText().length());
            layout.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(layout, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextInputEditText finalInput = input;
            LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(ResUtil.dp2px(46), ResUtil.dp2px(46));
            searchParams.leftMargin = ResUtil.dp2px(8);
            row.addView(createAudioSheetIconButton(R.drawable.ic_action_search, () -> submitAudioQueueSearch(finalInput)), searchParams);
            root.addView(row, audioSheetWrapTopParams(8));

            mAudioQueueStatus = createAudioSheetText("", 13, false);
            mAudioQueueStatus.setTextColor(SHEET_TEXT_MUTED);
            root.addView(mAudioQueueStatus, audioSheetTopParams(4, 24));
            content.addView(createAudioSheetSection(getString(R.string.player_audio_playlist_results)));
            mAudioQueueSearchList = new LinearLayout(this);
            mAudioQueueSearchList.setOrientation(LinearLayout.VERTICAL);
            content.addView(mAudioQueueSearchList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, audioQueueContentHeight(tab)));
        } else {
            mAudioQueueList = new RecyclerView(this);
            mAudioQueueList.setOverScrollMode(View.OVER_SCROLL_NEVER);
            mAudioQueueList.setItemAnimator(null);
            mAudioQueueList.setLayoutManager(new LinearLayoutManager(this));
            mAudioQueueList.setAdapter(mAudioQueueAdapter = new AudioQueueAdapter());
            root.addView(mAudioQueueList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, audioQueueContentHeight(tab)));
        }

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            if (mAudioQueueDialog == dialog) {
                mAudioQueueDialog = null;
                mAudioQueueList = null;
                mAudioQueueAdapter = null;
                mAudioQueueSearchList = null;
                mAudioQueueStatus = null;
                mAudioQueueSearchSeq++;
            }
        });
        mAudioQueueDialog = dialog;
        renderAudioQueueList();
        if (input != null) {
            TextInputEditText finalInput = input;
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
                submitAudioQueueSearch(finalInput);
                return true;
            });
        }
        if (queueDrawer) showAudioQueueDrawerDialog(dialog);
        else showCompactPlaybackSheet((BottomSheetDialog) dialog);
        if (focusSearch && input != null) {
            TextInputEditText finalInput = input;
            input.post(() -> Util.showKeyboard(finalInput));
        }
    }

private TextView createAudioSheetSection(String label) {
        TextView view = createAudioSheetText(label, 13, true);
        view.setTextColor(0xB8FFFFFF);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(ResUtil.dp2px(2), ResUtil.dp2px(8), ResUtil.dp2px(2), ResUtil.dp2px(2));
        return view;
    }

private void submitAudioQueueSearch(TextInputEditText input) {
        String keyword = input.getText() == null ? "" : input.getText().toString().trim();
        if (TextUtils.isEmpty(keyword)) {
            input.setError(getString(R.string.player_audio_playlist_search_required));
            return;
        }
        Util.hideKeyboard(input);
        searchAudioQueue(keyword);
    }

private void searchAudioQueue(String keyword) {
        int seq = ++mAudioQueueSearchSeq;
        setAudioQueueStatus(getString(R.string.search_loading));
        if (mAudioQueueSearchList != null) mAudioQueueSearchList.removeAllViews();
        Task.execute(() -> {
            try {
                Result result = SiteApi.searchContent(getSite(), keyword, false, "1");
                List<Vod> items = result.getList();
                items.removeIf(item -> TextUtils.isEmpty(item.getId()));
                App.post(() -> showAudioQueueSearchResults(seq, items));
            } catch (Exception e) {
                App.post(() -> {
                    if (seq == mAudioQueueSearchSeq) setAudioQueueStatus(Notify.getError(R.string.player_audio_playlist_search_failed, e));
                });
            }
        });
    }

private void showAudioQueueSearchResults(int seq, List<Vod> items) {
        if (seq != mAudioQueueSearchSeq || mAudioQueueSearchList == null) return;
        mAudioQueueSearchList.removeAllViews();
        if (items == null || items.isEmpty()) {
            setAudioQueueStatus(getString(R.string.player_audio_playlist_no_results));
            return;
        }
        setAudioQueueStatus(getString(R.string.player_audio_playlist_result_count, items.size()));
        for (int i = 0; i < items.size(); i++) {
            Vod item = items.get(i);
            TextView view = createAudioSheetItem(audioQueueVodLabel(item), () -> addAudioQueueVod(item));
            mAudioQueueSearchList.addView(view, audioSheetTopParams(i == 0 ? 4 : 0, 50));
        }
    }

private String audioQueueVodLabel(Vod item) {
        String name = item == null ? "" : item.getName();
        String remark = item == null ? "" : item.getRemarks();
        String site = item == null ? "" : item.getSiteName();
        String sub = TextUtils.isEmpty(remark) ? site : TextUtils.isEmpty(site) ? remark : remark + " · " + site;
        return TextUtils.isEmpty(sub) ? name : name + "\n" + sub;
    }

private void addAudioQueueVod(Vod item) {
        if (item == null || TextUtils.isEmpty(item.getId())) return;
        int seq = ++mAudioQueueSearchSeq;
        setAudioQueueStatus(getString(R.string.player_audio_playlist_adding, item.getName()));
        Task.execute(() -> {
            try {
                String key = TextUtils.isEmpty(item.getSiteKey()) ? getKey() : item.getSiteKey();
                Vod vod = SiteApi.detailContent(key, item.getId()).getVod();
                App.post(() -> appendAudioQueueVod(seq, vod));
            } catch (Exception e) {
                App.post(() -> {
                    if (seq == mAudioQueueSearchSeq) setAudioQueueStatus(Notify.getError(R.string.player_audio_playlist_add_failed, e));
                });
            }
        });
    }

private void appendAudioQueueVod(int seq, Vod vod) {
        if (seq != mAudioQueueSearchSeq || vod == null) return;
        Flag queue = getFlag();
        if (queue == null || vod.getFlags().isEmpty()) {
            setAudioQueueStatus(getString(R.string.player_audio_playlist_add_empty));
            return;
        }
        int added = 0;
        for (Flag source : vod.getFlags()) {
            for (Episode item : source.getEpisodes()) {
                if (TextUtils.isEmpty(item.getUrl())) continue;
                Episode episode = Episode.create(audioQueueEpisodeName(vod, item, source), item.getUrl());
                if (containsAudioQueueEpisode(queue.getEpisodes(), episode)) continue;
                queue.getEpisodes().add(episode);
                putAudioQueueMetadata(episode, vod, item, source);
                added++;
            }
        }
        setEpisodeAdapter(queue.getEpisodes());
        renderAudioQueueList();
        setAudioQueueStatus(added > 0 ? getString(R.string.player_audio_playlist_added, added) : getString(R.string.player_audio_playlist_exists));
    }

private View createAudioPlaylistHeader(Dialog dialog) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout titleGroup = new LinearLayout(this);
        titleGroup.setGravity(Gravity.CENTER_VERTICAL);
        titleGroup.setOrientation(LinearLayout.VERTICAL);
        TextView title = createAudioSheetText(getString(R.string.player_audio_playlist), 17, true);
        title.setSingleLine(true);
        TextView subtitle = createAudioSheetText(AudioPlaylistStore.active().name, 12, false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        subtitle.setTextColor(SHEET_TEXT_MUTED);
        titleGroup.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        titleGroup.addView(subtitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(titleGroup, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        row.addView(createAudioSheetMiniButton(getString(R.string.play_search), false, () -> {
            dialog.dismiss();
            showAudioQueueSheet(getAudioStageTitle(), AUDIO_QUEUE_TAB_SEARCH, true);
        }), audioSheetMiniButtonParams(58, false));
        // 先关掉队列弹层再开：两层叠在一起时，上面这层的内容会压到下层列表上，看着像「线路被遮住、点不到」。
        row.addView(createAudioSheetMiniButton(getString(R.string.player_audio_playlist_switch), false, () -> {
            dialog.dismiss();
            showAudioPlaylistSwitchSheet();
        }), audioSheetMiniButtonParams(58, true));
        row.addView(createAudioSheetMiniButton(getString(R.string.player_audio_playlist_create), false, () -> {
            dialog.dismiss();
            showAudioPlaylistCreateSheet();
        }), audioSheetMiniButtonParams(54, true));
        return row;
    }

private View createAudioQueueSearchHeader(Dialog dialog) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(createAudioSheetTitle(getString(R.string.play_search)), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        row.addView(createAudioSheetMiniButton(getString(R.string.player_audio_playlist), false, () -> {
            dialog.dismiss();
            showAudioQueueSheet("", AUDIO_QUEUE_TAB_CURRENT, false);
        }), audioSheetMiniButtonParams(58, false));
        return row;
    }

private void restoreActiveAudioPlaylist() {
        Flag queue = getFlag();
        if (queue == null) return;
        List<Episode> items = queue.getEpisodes();
        String selectedKey = audioQueueEpisodeKey(getEpisode());
        for (int i = items.size() - 1; i >= 0; i--) {
            Episode item = items.get(i);
            if (!isAudioQueueEpisode(item)) continue;
            items.remove(i);
            removeAudioQueueMetadata(item);
        }
        AudioPlaylistStore.Playlist playlist = AudioPlaylistStore.active();
        for (AudioPlaylistStore.Entry entry : playlist.items) {
            if (entry == null || TextUtils.isEmpty(entry.url)) continue;
            Episode episode = Episode.create(TextUtils.isEmpty(entry.name) ? entry.title : entry.name, entry.url);
            if (containsAudioQueueEpisode(items, episode)) continue;
            items.add(episode);
            putAudioQueueMetadata(episode, entry);
            if (TextUtils.equals(audioQueueEpisodeKey(episode), selectedKey)) episode.setSelected(true);
        }
        setEpisodeAdapter(items);
        renderAudioQueueList();
    }

private void showAudioPlaylistSwitchSheet() {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_audio_playlist_switch)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        // 歌单与线路都可能很长（聚合听书这类整本切 30 段的源）。列表必须能滚：不滚的话弹层在屏幕底部被裁，
        // 后几段线路看得见、却滚不到也点不到。
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        AudioPlaylistStore.Playlist active = AudioPlaylistStore.active();
        List<AudioPlaylistStore.Playlist> playlists = AudioPlaylistStore.list();
        for (int i = 0; i < playlists.size(); i++) {
            AudioPlaylistStore.Playlist playlist = playlists.get(i);
            TextView item = createAudioSheetItem(playlist.name + " · " + playlist.items.size(), () -> {
                AudioPlaylistStore.setActive(playlist.id);
                restoreActiveAudioPlaylist();
                dialog.dismiss();
                if (mAudioQueueDialog != null) {
                    mAudioQueueDialog.dismiss();
                    showAudioQueueSheet("", AUDIO_QUEUE_TAB_CURRENT, false);
                }
            });
            boolean selected = TextUtils.equals(active.id, playlist.id);
            item.setTextColor(selected ? SHEET_TEXT_PRIMARY : SHEET_TEXT_SECONDARY);
            item.setBackground(audioSheetItemBackground(selected));
            body.addView(item, audioSheetTopParams(i == 0 ? 8 : 0, 50));
        }
        // 音频站点里每档音质就是一条线路，直接在这个「切换」弹层里一起切；只有一条线路时不显示这一段。
        // 歌单与线路是两回事：名字撞了也各自照原样列一份，不按名字去重。
        List<Flag> lines = audioLineFlags();
        if (lines.size() > 1) {
            // tag 用 hiker：它归「内核设备」类别，用户不勾「播放流程」也照样落盘。
            SpiderDebug.log("hiker", "音频面板线路候选 ui=leanback site=%s 总数=%d 名称=%s", getKey(), lines.size(), flagNames(lines));
            body.addView(createAudioSheetTitle(getString(R.string.player_audio_flag)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
            Flag current = getFlag();
            for (int i = 0; i < lines.size(); i++) {
                Flag line = lines.get(i);
                boolean on = current != null && TextUtils.equals(current.getFlag(), line.getFlag());
                TextView lineItem = createAudioSheetItem((on ? "✓ " : "") + line.getFlag(), () -> {
                    dialog.dismiss();
                    // 待取数的分段线路先取这一段，取回后再走正常切线路流程（保持当前集名）。
                    if (com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.needsFetch(getKey(), line)) fetchAudioLazyFlag(line);
                    else switchAudioFlag(line);
                });
                lineItem.setTextColor(on ? SHEET_TEXT_PRIMARY : SHEET_TEXT_SECONDARY);
                lineItem.setBackground(audioSheetItemBackground(on));
                body.addView(lineItem, audioSheetTopParams(i == 0 ? 8 : 0, 50));
            }
        }
        // 必须是 NestedScrollView：ScrollView 不参与嵌套滚动，列表停在某处时向下的手势会被
        // BottomSheetBehavior 直接接走（整张弹层收缩），得先上滑让列表动起来才抢得回滚动。
        NestedScrollView list = new NestedScrollView(this);
        list.setClipToPadding(false);
        list.setFillViewport(false);
        list.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(ResUtil.dp2px(180), (int) (ResUtil.getScreenHeight() * 0.46f))));
        dialog.setContentView(root);
        // 这一层是纯浏览列表：不让它跟着手势收缩，否则列表滚到头时一次下拉就把整张弹层带下去了。
        showCompactPlaybackSheet(dialog, false);
    }

private void showAudioPlaylistCreateSheet() {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_audio_playlist_create)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        TextInputLayout layout = new TextInputLayout(this);
        styleAudioSheetInput(layout, getString(R.string.player_audio_playlist_name_hint));
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setSingleLine(true);
        input.setMaxLines(1);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0x70FFFFFF);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT | InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        layout.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(layout, audioSheetTopParams(12, 62));
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(createAudioSheetButton(getString(R.string.dialog_positive), true, () -> {
            String name = input.getText() == null ? "" : input.getText().toString().trim();
            AudioPlaylistStore.create(name);
            restoreActiveAudioPlaylist();
            dialog.dismiss();
            if (mAudioQueueDialog != null) {
                mAudioQueueDialog.dismiss();
                showAudioQueueSheet("", AUDIO_QUEUE_TAB_CURRENT, false);
            }
        }), audioSheetButtonParams(false));
        root.addView(actions, audioSheetTopParams(12, 44));
        dialog.setContentView(root);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_DONE) return false;
            AudioPlaylistStore.create(input.getText() == null ? "" : input.getText().toString().trim());
            restoreActiveAudioPlaylist();
            dialog.dismiss();
            if (mAudioQueueDialog != null) {
                mAudioQueueDialog.dismiss();
                showAudioQueueSheet("", AUDIO_QUEUE_TAB_CURRENT, false);
            }
            return true;
        });
        showCompactPlaybackSheet(dialog);
        input.post(() -> Util.showKeyboard(input));
    }

private String audioQueueEpisodeName(Vod vod, Episode episode, Flag flag) {
        String song = vod.getName();
        String name = episode.getName();
        boolean single = flag.getEpisodes().size() <= 1;
        if (TextUtils.isEmpty(song)) return name;
        if (single || TextUtils.isEmpty(name) || name.matches("\\d+")) return song;
        if (name.contains(song)) return name;
        return song + " - " + name;
    }

private boolean containsAudioQueueEpisode(List<Episode> items, Episode target) {
        for (Episode item : items) {
            if (!TextUtils.isEmpty(item.getUrl()) && item.getUrl().equals(target.getUrl())) return true;
            if (item.matches(target)) return true;
        }
        return false;
    }

private void renderAudioQueueList() {
        if (mAudioQueueAdapter == null) return;
        Flag flag = getFlag();
        List<Episode> items = flag == null ? new ArrayList<>() : flag.getEpisodes();
        int selected = getSelectedEpisodePosition(items);
        mAudioQueueAdapter.setItems(items, selected);
        if (mAudioQueueList != null && selected >= 0) {
            mAudioQueueList.post(() -> {
                mAudioQueueList.scrollToPosition(selected);
                mAudioQueueList.post(() -> focusAudioQueueItem(selected));
            });
        }
    }

private void focusAudioQueueItem(int position) {
        if (mAudioQueueList == null) return;
        RecyclerView.ViewHolder holder = mAudioQueueList.findViewHolderForAdapterPosition(position);
        if (holder != null) holder.itemView.requestFocus();
    }

private void focusAudioQueueSelectedItem() {
        if (mAudioQueueList == null || mAudioQueueAdapter == null) return;
        int selected = mAudioQueueAdapter.getSelectedPosition();
        if (selected < 0) return;
        mAudioQueueList.post(() -> {
            mAudioQueueList.scrollToPosition(selected);
            mAudioQueueList.post(() -> focusAudioQueueItem(selected));
        });
    }

private void playAudioQueueEpisode(Episode item) {
        if (item == null) return;
        if (mAudioQueueDialog != null) mAudioQueueDialog.dismiss();
        onItemClick(item);
    }

private void removeAudioQueueEpisode(Episode target) {
        Flag queue = getFlag();
        if (queue == null || target == null) return;
        List<Episode> items = queue.getEpisodes();
        if (items.size() <= 1) {
            setAudioQueueStatus(getString(R.string.player_audio_playlist_keep_one));
            return;
        }
        int index = indexOfAudioQueueEpisode(items, target);
        if (index < 0) return;
        Episode removed = items.get(index);
        boolean selected = removed.isSelected();
        Episode next = selected ? items.get(index + 1 < items.size() ? index + 1 : index - 1) : null;
        items.remove(index);
        removeAudioQueueMetadata(removed);
        AudioPlaylistStore.removeItem(removed.getUrl());
        if (selected && next != null) onItemClick(next);
        else setEpisodeAdapter(items);
        renderAudioQueueList();
        setAudioQueueStatus(getString(R.string.player_audio_playlist_removed, removed.getDisplayName()));
    }

private int indexOfAudioQueueEpisode(List<Episode> items, Episode target) {
        for (int i = 0; i < items.size(); i++) {
            Episode item = items.get(i);
            if (!TextUtils.isEmpty(item.getUrl()) && item.getUrl().equals(target.getUrl())) return i;
            if (item.matches(target)) return i;
        }
        return -1;
    }

private void putAudioQueueMetadata(Episode episode, Vod vod, Episode sourceEpisode, Flag source) {
        String key = audioQueueEpisodeKey(episode);
        mAudioQueueFlags.put(key, source.getFlag());
        mAudioQueueTitles.put(key, vod.getName());
        mAudioQueuePics.put(key, vod.getPic());
        mAudioQueueLyrics.put(key, getTimedLyrics(vod.getContent()));
        String artist = getArtistFromEpisode(vod.getName(), sourceEpisode.getName());
        if (!TextUtils.isEmpty(artist)) mAudioQueueArtists.put(key, artist);
        AudioPlaylistStore.Entry entry = new AudioPlaylistStore.Entry();
        entry.name = episode.getName();
        entry.url = episode.getUrl();
        entry.playFlag = source.getFlag();
        entry.title = vod.getName();
        entry.artist = artist;
        entry.pic = vod.getPic();
        entry.lyrics = getTimedLyrics(vod.getContent());
        AudioPlaylistStore.upsertItem(entry);
    }

private void putAudioQueueMetadata(Episode episode, AudioPlaylistStore.Entry entry) {
        String key = audioQueueEpisodeKey(episode);
        Flag flag = getFlag();
        String playFlag = TextUtils.isEmpty(entry.playFlag) && flag != null ? flag.getFlag() : entry.playFlag;
        mAudioQueueFlags.put(key, playFlag);
        mAudioQueueTitles.put(key, entry.title);
        mAudioQueuePics.put(key, entry.pic);
        mAudioQueueLyrics.put(key, entry.lyrics);
        if (!TextUtils.isEmpty(entry.artist)) mAudioQueueArtists.put(key, entry.artist);
    }

private void removeAudioQueueMetadata(Episode episode) {
        String key = audioQueueEpisodeKey(episode);
        mAudioQueueFlags.remove(key);
        mAudioQueueTitles.remove(key);
        mAudioQueueArtists.remove(key);
        mAudioQueuePics.remove(key);
        mAudioQueueLyrics.remove(key);
    }

private void applyAudioQueueMetadata(Episode item) {
        if (!isAudioQueueEpisode(item)) {
            updateAudioStageText();
            return;
        }
        updateAudioStageText();
    }

private void setAudioQueueStatus(String text) {
        if (mAudioQueueStatus == null) {
            Notify.show(text);
            return;
        }
        mAudioQueueStatus.setText(Objects.toString(text, ""));
    }

private void onAudioMore() {
        ArrayList<String> items = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        addAudioMoreItem(items, actions, getString(R.string.keep), this::onKeep);
        addAudioMoreItem(items, actions, getString(R.string.home_setting), this::onSetting);
        addAudioMoreItem(items, actions, getString(R.string.play_cast), this::onCast);
        addAudioMoreItem(items, actions, getString(R.string.play_timer), this::onTimer);
        addAudioMoreItem(items, actions, getString(R.string.player_audio_background), this::showAudioBackgroundPanel);
        if (service() != null && !player().isEmpty()) addAudioMoreItem(items, actions, getString(R.string.player_osd), this::onPlayParams);
        if (service() != null && player().haveTrack(C.TRACK_TYPE_AUDIO)) addAudioMoreItem(items, actions, getString(R.string.play_track_audio), () -> onTrack(C.TRACK_TYPE_AUDIO));
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_audio_more)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        root.addView(createKaraokeActionGrid(dialog, true, items.toArray(new String[0]), actions.toArray(new Runnable[0]), 3), karaokeActionGridParams(10));
        dialog.setContentView(root);
        showCompactPlaybackSheet(dialog);
    }

    /**
     * 当前影片可供切换的线路（音频站点里就是音质档位）。
     *
     * <p>海阔「懒加载线路」也必须在这里：聚合听书这类把整本切「1-50 / 51-100 …」的源，
     * 当前段以外的分段起播时剧集是空的，要点开才向站点取这一段。以前统一按 episodes 非空过滤，
     * 这种源就只剩当前段一条，下面的「线路」整段都不渲染——音频播放器里根本换不了段。
     */
    private List<Flag> audioLineFlags() {
        List<Flag> lines = new ArrayList<>();
        if (mVod == null || mVod.getFlags() == null) return lines;
        for (Flag flag : mVod.getFlags()) {
            if (flag == null || TextUtils.isEmpty(flag.getFlag())) continue;
            if (!flag.getEpisodes().isEmpty()) {
                lines.add(flag);
            } else if (com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.needsFetch(getKey(), flag)) {
                // 只有确实「待取数」的分段线路才放行：其它源的空线路照旧不列，不改变原有行为。
                lines.add(flag);
            }
        }
        return lines;
    }

    /**
     * 音频面板里切到一条「还没取数」的分段线路：先向站点取这一段，回填后再按正常切线路流程走。
     *
     * <p>取不到留在原线路并说明原因：宁可说「这条线路没取到」，也不要把选集清空。
     */
    private void fetchAudioLazyFlag(Flag flag) {
        final String key = getKey();
        final String vodId = getId();
        final String name = flag.getFlag();
        SpiderDebug.log("hiker", "音频面板取懒加载线路 ui=leanback site=%s flag=%s", key, name);
        com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.fetch(key, vodId, flag, (target, episodes, error) -> {
            if (isFinishing() || isDestroyed()) return;
            if (episodes == null || episodes.isEmpty()) {
                SpiderDebug.log("hiker", "音频面板懒加载线路失败 ui=leanback site=%s flag=%s err=%s", key, name, error);
                Notify.show("这条线路没有取到剧集");
                return;
            }
            List<Episode> mine = target.getEpisodes();
            if (mine == null) {
                SpiderDebug.log("hiker", "音频面板懒加载线路无处回填 ui=leanback site=%s flag=%s", key, name);
                return;
            }
            mine.clear();
            mine.addAll(episodes);
            SpiderDebug.log("hiker", "音频面板懒加载线路取回 ui=leanback site=%s flag=%s 集数=%d", key, name, mine.size());
            switchAudioFlag(target);
        });
    }

    /** 音频面板里换线路：保持当前这一集，按集名在新线路里找同名集，找不到就从第一集起播。 */
    private void switchAudioFlag(Flag target) {
        if (target == null) return;
        Flag current = getFlag();
        if (current != null && TextUtils.equals(current.getFlag(), target.getFlag())) return;
        String keepName = "";
        if (current != null) {
            for (Episode episode : current.getEpisodes()) {
                if (episode != null && episode.isSelected()) {
                    keepName = Objects.toString(episode.getName(), "");
                    break;
                }
            }
        }
        Flag resolved = target;
        if (mFlagAdapter != null && !mFlagAdapter.isEmpty()) {
            for (Flag item : mFlagAdapter.getItems()) {
                if (item != null && TextUtils.equals(item.getFlag(), target.getFlag())) {
                    resolved = item;
                    break;
                }
            }
            mFlagAdapter.setSelected(resolved);
        }
        setHistoryFlag(resolved);
        // 歌单条目属于「当前线路」：换线路要在新线路上重并一次歌单，否则播放已经换了、
        // 还开着的歌单弹层里仍是上一条线路的条目。
        // restoreActiveAudioPlaylist 同时会 setEpisodeAdapter + renderAudioQueueList，两个面板一起刷新。
        restoreActiveAudioPlaylist();
        setEpisodeAdapter(resolved.getEpisodes());
        Episode pick = TextUtils.isEmpty(keepName) ? null : resolved.findByName(keepName);
        if (pick == null || TextUtils.isEmpty(pick.getUrl())) {
            List<Episode> items = resolved.getEpisodes();
            pick = items.isEmpty() ? null : items.get(0);
        }
        if (pick == null) {
            Notify.show(getString(R.string.player_audio_playlist_empty));
            return;
        }
        if (SpiderDebug.isEnabled()) SpiderDebug.log("playback", "音频面板切线路 name=%s 集数=%d", resolved.getFlag(), resolved.getEpisodes().size());
        onItemClick(pick);
    }

private void addAudioMoreItem(List<String> items, List<Runnable> actions, String label, Runnable action) {
        items.add(label);
        actions.add(action);
    }

private void showAudioBackgroundPanel() {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        LinearLayout[] gridRef = new LinearLayout[1];
        String[] labels = new String[]{
                getString(PlayerSetting.isAudioBackgroundDecorated() ? R.string.player_audio_background_decorated_turn_off : R.string.player_audio_background_decorated_turn_on),
                getString(PlayerSetting.isAudioBackgroundLightEffect() ? R.string.player_audio_background_light_effect_on : R.string.player_audio_background_light_effect_off),
                getString(R.string.player_audio_background_random_plain),
                getString(R.string.player_audio_background_random_decoration),
        };
        Runnable[] actions = new Runnable[]{
                () -> {
                    toggleAudioBackgroundDecorated();
                    updateAudioBackgroundPanel(gridRef[0]);
                },
                () -> {
                    toggleAudioBackgroundLightEffect();
                    updateAudioBackgroundPanel(gridRef[0]);
                },
                () -> {
                    randomizeAudioPlainBackground();
                    updateAudioBackgroundPanel(gridRef[0]);
                },
                () -> {
                    randomizeAudioBackgroundDecoration();
                    updateAudioBackgroundPanel(gridRef[0]);
                },
        };
        root.addView(createAudioSheetTitle(getString(R.string.player_audio_background)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        gridRef[0] = createKaraokeActionGrid(dialog, true, labels, actions, 2, false);
        root.addView(gridRef[0], karaokeActionGridParams(10));
        dialog.setContentView(root);
        showAudioBackgroundSheet(dialog);
    }

private void updateAudioBackgroundPanel(LinearLayout grid) {
        if (grid == null || grid.getChildCount() == 0 || !(grid.getChildAt(0) instanceof ViewGroup row)) return;
        if (row.getChildCount() > 0 && row.getChildAt(0) instanceof TextView button) button.setText(getString(PlayerSetting.isAudioBackgroundDecorated() ? R.string.player_audio_background_decorated_turn_off : R.string.player_audio_background_decorated_turn_on));
        if (row.getChildCount() > 1 && row.getChildAt(1) instanceof TextView button) button.setText(getString(PlayerSetting.isAudioBackgroundLightEffect() ? R.string.player_audio_background_light_effect_on : R.string.player_audio_background_light_effect_off));
    }

private void toggleAudioBackgroundDecorated() {
        boolean decorated = !PlayerSetting.isAudioBackgroundDecorated();
        PlayerSetting.putAudioBackgroundDecorated(decorated);
        applyAudioBackground();
        Notify.show(getString(decorated ? R.string.player_audio_background_decorated_on : R.string.player_audio_background_decorated_off));
    }

private void toggleAudioBackgroundLightEffect() {
        boolean lightEffect = !PlayerSetting.isAudioBackgroundLightEffect();
        PlayerSetting.putAudioBackgroundLightEffect(lightEffect);
        applyAudioBackground();
        Notify.show(getString(lightEffect ? R.string.player_audio_background_light_effect_on : R.string.player_audio_background_light_effect_off));
    }

private void randomizeAudioPlainBackground() {
        PlayerSetting.putAudioBackground(PlayerSetting.AUDIO_BACKGROUND_RANDOM);
        PlayerSetting.putAudioBackgroundSeed(newAudioBackgroundSeed(0, PlayerSetting.getAudioBackgroundSeed()));
        applyAudioBackground();
        Notify.show(getString(R.string.player_audio_background_random_plain_done));
    }

private void randomizeAudioBackgroundDecoration() {
        PlayerSetting.putAudioBackground(PlayerSetting.AUDIO_BACKGROUND_RANDOM);
        PlayerSetting.putAudioBackgroundDecorated(true);
        PlayerSetting.putAudioBackgroundDecorationSeed(newAudioBackgroundDecorationSeed());
        applyAudioBackground();
        Notify.show(getString(R.string.player_audio_background_random_decoration_done));
    }

private void setAudioToolRowVisible(boolean visible, boolean requestFocus) {
        mBinding.audioToolRow.setVisibility(View.GONE);
        mBinding.audioMoreAction.setSelected(false);
    }

private void onKaraokeMode() {
        showKaraokeModePanel();
    }

private void setKaraokeMode(boolean enable) {
        if (PlayerSetting.isKaraokeMode() == enable) return;
        PlayerSetting.putKaraokeMode(enable);
        onKaraokeModeChanged();
        showControl(mBinding.control.action.karaoke);
    }

public boolean onKaraokeTrackPanel() {
        showLyricsSettingsPanel(LYRICS_TAB_TRACK);
        return true;
    }

private void showKaraokeModePanel() {
        showLyricsSettingsPanel(LYRICS_TAB_LYRICS);
    }

private void showLyricsSettingsPanel() {
        showLyricsSettingsPanel(LYRICS_TAB_LYRICS);
    }

private void showLyricsSettingsPanel(int selectedTab) {
        if (service() == null) return;
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        renderLyricsSettingsPanel(dialog, root, selectedTab);
        dialog.setContentView(root);
        showLyricsSettingsSheet(dialog);
    }

private void renderLyricsSettingsPanel(BottomSheetDialog dialog, LinearLayout root, int selectedTab) {
        while (root.getChildCount() > 1) root.removeViewAt(1);
        int tab = Math.max(LYRICS_TAB_LYRICS, Math.min(LYRICS_TAB_TRACK, selectedTab));
        root.addView(createLyricsSettingsTabs(dialog, root, tab), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));
        if (tab == LYRICS_TAB_KARAOKE) {
            root.addView(createKaraokeModeHeader(), lyricsSettingRowParams(8, 38));
            root.addView(createKaraokeDelayControl(), lyricsSettingRowParams(6, 42));
            root.addView(createKaraokeActionGrid(dialog, true,
                    new String[]{getString(R.string.player_karaoke_difficulty) + " " + karaokeDifficultyText()},
                    new Runnable[]{this::showKaraokeDifficultyPanel},
                    3), karaokeActionGridParams(8));
        } else if (tab == LYRICS_TAB_TRACK) {
            root.addView(createKaraokeActionGrid(dialog, true,
                    new String[]{
                            getString(R.string.player_karaoke_track_generate_pitch),
                            getString(R.string.player_karaoke_track_clear),
                            getString(R.string.player_karaoke_track_search),
                            getString(R.string.player_karaoke_track_import_file),
                            getString(R.string.player_karaoke_track_import_url),
                            getString(R.string.player_karaoke_track_sources),
                            getKaraokeBasicPitchLabel()
                    },
                    new Runnable[]{
                            this::generateKaraokePitchTrack,
                            this::clearKaraokeTrackBinding,
                            this::showKaraokeTrackSearchDialog,
                            this::chooseKaraokeTrackFile,
                            this::showKaraokeTrackUrlDialog,
                            this::showKaraokeTrackSourcesDialog,
                            this::toggleKaraokeBasicPitchTfliteFromSettings
                    },
                    new boolean[]{true, false, true, true, true, true, true},
                    3), karaokeActionGridParams(8));
        } else {
            root.addView(createLyricsOffsetControl(), lyricsSettingRowParams(8, 42));
            root.addView(createKaraokeActionGrid(dialog, true,
                    new String[]{
                            getString(R.string.player_lyrics_rows) + " " + getLyricsRowsText(),
                            getString(R.string.player_lyrics_size) + " " + lyricsSizeText(),
                            getString(R.string.player_lyrics_source) + " " + lyricsSourceText(),
                            getString(R.string.player_lyrics_search),
                            getString(R.string.player_lyrics_cache) + " " + getString(R.string.player_lyrics_cache_value, LyricsRepository.cacheCount())
                    },
                    new Runnable[]{
                            this::showLyricsRowsPanel,
                            this::showLyricsSizePanel,
                            this::showLyricsSourcePanel,
                            this::openLyricsSearchFromSettings,
                            this::clearLyricsCacheFromSettings
                    },
                    3), karaokeActionGridParams(8));
        }
    }

private void showLyricsRowsPanel() {
        String[] items = new String[5];
        for (int i = 0; i < items.length; i++) items[i] = getString(R.string.player_lyrics_rows_value, i + 1);
        showLyricsChoicePanel(getString(R.string.player_lyrics_rows), items, PlayerSetting.getLyricsRows() - 1, which -> {
            PlayerSetting.putLyricsRows(which + 1);
            applyLyricsRuntimeSettings();
        }, LYRICS_TAB_LYRICS);
    }

private void showLyricsSizePanel() {
        showLyricsChoicePanel(getString(R.string.player_lyrics_size), ResUtil.getStringArray(R.array.select_lyrics_size), PlayerSetting.getLyricsTextSizeOption(), which -> {
            PlayerSetting.putLyricsTextSizeOption(which);
            applyLyricsRuntimeSettings();
        }, LYRICS_TAB_LYRICS);
    }

private void showLyricsSourcePanel() {
        showLyricsChoicePanel(getString(R.string.player_lyrics_source), ResUtil.getStringArray(R.array.select_lyrics_source), LyricsSetting.getSourceMode(), which -> {
            LyricsSetting.putSourceMode(which);
            if (mLyrics != null) mLyrics.clear();
            refreshLyrics();
        }, LYRICS_TAB_LYRICS);
    }

private void showKaraokeDifficultyPanel() {
        showLyricsChoicePanel(getString(R.string.player_karaoke_difficulty), ResUtil.getStringArray(R.array.select_karaoke_difficulty), PlayerSetting.getKaraokeDifficulty(), which -> {
            PlayerSetting.putKaraokeDifficulty(which);
            reloadKaraokeTrack();
        }, LYRICS_TAB_KARAOKE);
    }

private void showLyricsChoicePanel(String title, String[] items, int selected, LyricsChoiceHandler handler, int returnTab) {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createKaraokeSheetHeader(dialog, title, () -> showLyricsSettingsPanel(returnTab)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));
        root.addView(createLyricsChoiceGrid(dialog, items, selected, handler, returnTab), karaokeActionGridParams(8));
        dialog.setContentView(root);
        showLyricsSettingsSheet(dialog);
    }

private LinearLayout createLyricsChoiceGrid(BottomSheetDialog dialog, String[] items, int selected, LyricsChoiceHandler handler, int returnTab) {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int columns = 3;
        for (int i = 0; i < items.length; i++) {
            if (i % columns == 0) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(40));
                if (i > 0) rowParams.topMargin = ResUtil.dp2px(6);
                grid.addView(row, rowParams);
            }
            LinearLayout row = (LinearLayout) grid.getChildAt(grid.getChildCount() - 1);
            final int index = i;
            row.addView(createLyricsChoiceItem(items[i], i == selected, () -> {
                dialog.dismiss();
                handler.onChoice(index);
                showLyricsSettingsPanel(returnTab);
            }), karaokeActionButtonParams(i % columns > 0));
        }
        return grid;
    }

private LinearLayout createLyricsSettingsTabs(BottomSheetDialog dialog, LinearLayout root, int selectedTab) {
        return createSegmentedControl(
                new String[]{getString(R.string.player_audio_badge_lyrics), getString(R.string.player_karaoke_mode), getString(R.string.player_karaoke_track)},
                selectedTab,
                index -> {
                    if (index == selectedTab) return;
                    FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
                    int height = sheet == null ? 0 : sheet.getHeight();
                    renderLyricsSettingsPanel(dialog, root, index);
                    root.requestLayout();
                    root.post(() -> {
                        preserveLyricsSettingsSheetHeight(dialog, height);
                        focusFirstChild(root);
                    });
                });
    }

private void preserveLyricsSettingsSheetHeight(BottomSheetDialog dialog, int height) {
        if (height <= 0) return;
        FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet == null) return;
        ViewGroup.LayoutParams params = sheet.getLayoutParams();
        params.height = height;
        sheet.setLayoutParams(params);
        BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(sheet);
        behavior.setPeekHeight(height);
        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

private void showKaraokeTrackAdvancedPanel() {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createKaraokeSheetHeader(dialog, getString(R.string.player_karaoke_track_advanced), this::showKaraokeModePanel), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));
        root.addView(createAudioSheetSection(getString(R.string.player_karaoke_track)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(40)));
        root.addView(createKaraokeActionGrid(dialog, true,
                new String[]{
                        getKaraokeBasicPitchLabel(),
                        getString(R.string.player_karaoke_track_search),
                        getString(R.string.player_karaoke_track_import_file),
                        getString(R.string.player_karaoke_track_import_url),
                        getString(R.string.player_karaoke_track_sources)
                },
                new Runnable[]{
                        this::toggleKaraokeBasicPitchTflite,
                        this::showKaraokeTrackSearchDialog,
                        this::chooseKaraokeTrackFile,
                        this::showKaraokeTrackUrlDialog,
                        this::showKaraokeTrackSourcesDialog
                },
                2), karaokeActionGridParams(6));
        dialog.setContentView(root);
        showLyricsSettingsSheet(dialog);
    }

private String getKaraokeBasicPitchLabel() {
        return getString(R.string.player_karaoke_track_basic_pitch_tflite, getString(PlayerSetting.isKaraokeBasicPitchTflite() ? R.string.player_karaoke_track_option_enabled : R.string.player_karaoke_track_option_disabled));
    }

private void toggleKaraokeBasicPitchTflite() {
        PlayerSetting.putKaraokeBasicPitchTflite(!PlayerSetting.isKaraokeBasicPitchTflite());
        showKaraokeTrackAdvancedPanel();
    }

private void toggleKaraokeBasicPitchTfliteFromSettings() {
        PlayerSetting.putKaraokeBasicPitchTflite(!PlayerSetting.isKaraokeBasicPitchTflite());
        showLyricsSettingsPanel(LYRICS_TAB_TRACK);
    }

private void chooseKaraokeTrackFile() {
        FileChooser.from(mKaraokeTrackFile).show("*/*", new String[]{"text/plain", "audio/midi", "audio/x-midi", "application/octet-stream", "*/*"});
    }

private void showKaraokeTrackUrlDialog() {
        showAudioTextInputSheet(R.string.player_karaoke_track_import_url, R.string.player_karaoke_track_url_hint, "", true, 2,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                EditorInfo.IME_ACTION_DONE,
                this::importKaraokeTrackUrl);
    }

private void showKaraokeTrackSourcesDialog() {
        showAudioTextInputSheet(R.string.player_karaoke_track_sources, R.string.player_karaoke_track_sources_hint, PlayerSetting.getKaraokeGithubSources(), true, 4,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                EditorInfo.IME_ACTION_DONE,
                this::saveKaraokeTrackSources);
    }

private void saveKaraokeTrackSources(String sources) {
        PlayerSetting.putKaraokeGithubSources(sources);
        KaraokeTrackRepository.clearSearchCache();
        Notify.show(R.string.player_karaoke_track_sources_saved);
    }

private void showKaraokeTrackSearchDialog() {
        showAudioTextInputSheet(R.string.player_karaoke_track_search, R.string.player_karaoke_track_keyword, KaraokeTrackRepository.defaultKeyword(player()), false, 1,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                EditorInfo.IME_ACTION_SEARCH,
                this::searchKaraokeTrack);
    }

private void showAudioTextInputSheet(int titleRes, int hintRes, String text, boolean multiLine, int minLines, int inputType, int imeAction, AudioTextInputHandler handler) {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(titleRes)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        TextInputLayout layout = new TextInputLayout(this);
        styleAudioSheetInput(layout, getString(hintRes));
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0x70FFFFFF);
        input.setInputType(inputType);
        input.setImeOptions(imeAction);
        input.setText(Objects.toString(text, ""));
        input.setSelectAllOnFocus(!multiLine);
        if (multiLine) {
            input.setSingleLine(false);
            input.setMinLines(minLines);
            input.setMaxLines(Math.max(minLines, 4));
        } else {
            input.setSingleLine(true);
            input.setMaxLines(1);
        }
        if (input.getText() != null) input.setSelection(input.getText().length());
        layout.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(layout, audioSheetWrapTopParams(10));

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(createAudioSheetButton(getString(R.string.dialog_negative), false, dialog::dismiss), audioSheetButtonParams(false));
        actions.addView(createAudioSheetButton(getString(R.string.dialog_positive), true, () -> {
            Util.hideKeyboard(input);
            dialog.dismiss();
            handler.onSubmit(input.getText() == null ? "" : input.getText().toString().trim());
        }), audioSheetButtonParams(true));
        root.addView(actions, audioSheetTopParams(10, 42));
        dialog.setContentView(root);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (multiLine || actionId != imeAction) return false;
            Util.hideKeyboard(input);
            dialog.dismiss();
            handler.onSubmit(input.getText() == null ? "" : input.getText().toString().trim());
            return true;
        });
        showLyricsSettingsSheet(dialog);
        input.post(() -> Util.showKeyboard(input));
    }

private void searchKaraokeTrack(String keyword) {
        if (service() == null || TextUtils.isEmpty(keyword)) return;
        Notify.show(R.string.player_karaoke_track_searching);
        KaraokeTrackRepository.search(player(), keyword, results -> {
            if (results == null || results.isEmpty()) {
                Notify.show(R.string.player_karaoke_track_not_found);
                return;
            }
            showKaraokeTrackResults(results);
        });
    }

private void generateKaraokeTrack() {
        if (service() == null || mLyrics == null || !KaraokeTrackRepository.canGenerate(mLyrics.getLines())) {
            Notify.show(R.string.player_karaoke_track_generate_no_lyrics);
            return;
        }
        onKaraokeTrackGenerated(KaraokeTrackRepository.importGenerated(player(), mLyrics.getLines()));
    }

private void onKaraokeTrackGenerated(KaraokeTrackRepository.ImportResult result) {
        if (result != null && result.isSuccess()) {
            Notify.show(R.string.player_karaoke_track_generated);
            applyKaraokeTrackChange(true);
        } else {
            String error = result == null ? "" : result.getError();
            Notify.show(getString(R.string.player_karaoke_track_generate_failed) + (TextUtils.isEmpty(error) ? "" : "\n" + error));
        }
    }

private void generateKaraokePitchTrack() {
        List<LyricsLine> lines = mLyrics == null ? null : mLyrics.getLines();
        KaraokeTrackRepository.MediaInput input = service() == null ? null : KaraokeTrackRepository.snapshot(player());
        if (!KaraokeTrackRepository.canGeneratePitch(input, lines)) {
            Notify.show(R.string.player_karaoke_track_generate_no_lyrics);
            return;
        }
        showKaraokePitchProgress();
        Task.execute(() -> {
            KaraokeTrackRepository.ImportResult result = KaraokeTrackRepository.importGeneratedPitch(input, lines, (percent, stage, elapsedMs, remainingMs) -> App.post(() -> updateKaraokePitchProgress(percent, stage, remainingMs)));
            App.post(() -> onKaraokePitchTrackGenerated(result));
        });
    }

private void onKaraokePitchTrackGenerated(KaraokeTrackRepository.ImportResult result) {
        dismissKaraokePitchProgress();
        if (result != null && result.isSuccess()) {
            applyKaraokeTrackChange(true);
            showKaraokePitchResult(R.string.player_karaoke_track_generated_pitch, getString(R.string.player_karaoke_track_generated_pitch_message));
        } else {
            String error = result == null ? "" : result.getError();
            showKaraokePitchResult(R.string.player_karaoke_track_generate_pitch_failed, getString(R.string.player_karaoke_track_generate_pitch_failed_message, TextUtils.isEmpty(error) ? getString(R.string.player_karaoke_track_generate_pitch_failed) : error));
        }
    }

private void showKaraokePitchProgress() {
        dismissKaraokePitchProgress();
        if (isFinishing() || isDestroyed()) {
            Notify.show(R.string.player_karaoke_track_generating_pitch);
            return;
        }
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_karaoke_track_generating_pitch)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        TextView message = createAudioSheetText(getString(R.string.player_karaoke_track_generating_pitch_message), 14, false);
        message.setTextColor(0xCCFFFFFF);
        message.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(message, audioSheetTopParams(10, 46));
        mKaraokePitchMessage = createAudioSheetText("", 15, true);
        mKaraokePitchMessage.setTextColor(SHEET_TEXT_SECONDARY);
        mKaraokePitchMessage.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(mKaraokePitchMessage, audioSheetTopParams(4, 36));
        mKaraokePitchProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mKaraokePitchProgress.setIndeterminate(false);
        mKaraokePitchProgress.setMax(100);
        mKaraokePitchProgress.setProgressTintList(ColorStateList.valueOf(0xE6FFFFFF));
        mKaraokePitchProgress.setProgressBackgroundTintList(ColorStateList.valueOf(0x2AFFFFFF));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(6));
        params.topMargin = ResUtil.dp2px(8);
        root.addView(mKaraokePitchProgress, params);
        dialog.setContentView(root);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        mKaraokePitchDialog = dialog;
        showAudioSheet(dialog, false);
        updateKaraokePitchProgress(1, KaraokePitchTrackGenerator.STAGE_PREPARE, -1);
    }

private void updateKaraokePitchProgress(int percent, int stage, long remainingMs) {
        if (mKaraokePitchProgress == null || mKaraokePitchMessage == null) return;
        int safePercent = Math.max(0, Math.min(100, percent));
        mKaraokePitchProgress.setProgress(safePercent);
        mKaraokePitchMessage.setText(getString(R.string.player_karaoke_track_generating_pitch_progress, safePercent, getKaraokePitchStageName(stage), formatKaraokePitchRemaining(remainingMs)));
    }

private String getKaraokePitchStageName(int stage) {
        if (stage == KaraokePitchTrackGenerator.STAGE_DECODE) return getString(R.string.player_karaoke_track_pitch_stage_decode);
        if (stage == KaraokePitchTrackGenerator.STAGE_ANALYZE) return getString(R.string.player_karaoke_track_pitch_stage_analyze);
        if (stage == KaraokePitchTrackGenerator.STAGE_WRITE) return getString(R.string.player_karaoke_track_pitch_stage_write);
        if (stage == KaraokePitchTrackGenerator.STAGE_FINISH) return getString(R.string.player_karaoke_track_pitch_stage_finish);
        return getString(R.string.player_karaoke_track_pitch_stage_prepare);
    }

private String formatKaraokePitchRemaining(long remainingMs) {
        if (remainingMs <= 0) return getString(R.string.player_karaoke_track_pitch_remaining_unknown);
        long seconds = Math.max(1, Math.round(remainingMs / 1000.0));
        if (seconds < 60) return getString(R.string.player_karaoke_track_pitch_remaining_seconds, seconds);
        return getString(R.string.player_karaoke_track_pitch_remaining_minutes, seconds / 60, seconds % 60);
    }

private void dismissKaraokePitchProgress() {
        if (mKaraokePitchDialog != null) {
            try {
                if (mKaraokePitchDialog.isShowing()) mKaraokePitchDialog.dismiss();
            } catch (Exception ignored) {
            }
        }
        mKaraokePitchDialog = null;
        mKaraokePitchProgress = null;
        mKaraokePitchMessage = null;
    }

private void showKaraokePitchResult(int title, String message) {
        if (isFinishing() || isDestroyed()) {
            Notify.show(message);
            return;
        }
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(title)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        TextView text = createAudioSheetText(message, 15, false);
        text.setTextColor(0xD9FFFFFF);
        text.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(text, audioSheetTopParams(12, 58));
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.addView(createAudioSheetButton(getString(R.string.dialog_positive), true, dialog::dismiss), audioSheetButtonParams(false));
        root.addView(actions, audioSheetTopParams(12, 44));
        dialog.setContentView(root);
        showCompactPlaybackSheet(dialog);
    }

private void showKaraokeTrackResults(List<KaraokeTrackRepository.SearchResult> results) {
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_karaoke_track_select)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32)));
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < results.size(); i++) {
            KaraokeTrackRepository.SearchResult result = results.get(i);
            String source = result.getSource() + (result.isLoginRequired() ? getString(R.string.player_karaoke_track_source_login) : "");
            String label = getString(R.string.player_karaoke_track_result_item, source, result.getArtist(), result.getTitle(), result.getNote());
            content.addView(createKaraokeTrackResultItem(label, () -> {
                dialog.dismiss();
                importKaraokeTrackUrl(result.getUrl());
            }), audioSheetTopParams(i == 0 ? 8 : 6, 76));
        }
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, karaokeTrackResultSheetHeight(results.size())));
        dialog.setContentView(root);
        showLyricsSettingsSheet(dialog);
    }

private void importKaraokeTrackUrl(String url) {
        if (service() == null || TextUtils.isEmpty(url)) return;
        KaraokeTrackRepository.importUrl(player(), url, this::onKaraokeTrackImported);
    }

private void onKaraokeTrackImported(KaraokeTrackRepository.ImportResult result) {
        if (result != null && result.isSuccess()) {
            Notify.show(R.string.player_karaoke_track_imported);
            applyKaraokeTrackChange(true);
        } else {
            String error = result == null ? "" : result.getError();
            Notify.show(getString(R.string.player_karaoke_track_import_failed) + (TextUtils.isEmpty(error) ? "" : "\n" + error));
        }
    }

private void clearKaraokeTrackBinding() {
        if (service() == null) return;
        boolean cleared = KaraokeTrackRepository.clearBinding(player());
        Notify.show(cleared ? R.string.player_karaoke_track_cleared : R.string.player_karaoke_track_none);
        applyKaraokeTrackChange(false);
    }

private void applyKaraokeTrackChange(boolean enableMode) {
        if (enableMode && !PlayerSetting.isKaraokeMode()) {
            PlayerSetting.putKaraokeMode(true);
        }
        refreshLyrics();
        reloadKaraokeTrack();
    }

private void reloadKaraokeTrack() {
        if (mKaraoke == null || service() == null) return;
        setAudioOnly(LyricsController.isAudioOnly(player()));
        mKaraoke.reload(this, player(), shouldUseImmersiveAudio());
    }

private boolean showKaraokeResultIfNeeded() {
        return showKaraokeResultIfNeeded(null);
    }

private boolean showKaraokeResultIfNeeded(@Nullable Runnable after) {
        if (mKaraoke == null || !mKaraoke.isActive() || mKaraokeResultShown || isFinishing() || isDestroyed()) return false;
        KaraokeResult result = mKaraoke.getResult();
        if (result == null) return false;
        mKaraokeResultShown = true;
        KaraokeResultView view = new KaraokeResultView(this).setLeanbackLandscapeExpanded(true).setResult(result);
        AlertDialog dialog = new WebHtvAlertDialogBuilder(this, R.style.ThemeOverlay_WebHTV_Dialog).setView(view).create();
        view.setAction(() -> {
            dialog.dismiss();
            runAfterKaraokeResult(after);
        });
        dialog.setOnCancelListener(d -> runAfterKaraokeResult(after));
        configureKaraokeResultDialog(dialog, view);
        dialog.show();
        return true;
    }

private void configureKaraokeResultDialog(AlertDialog dialog, KaraokeResultView view) {
        dialog.setOnShowListener(d -> {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                WindowManager.LayoutParams params = window.getAttributes();
                if (isLandscapeAudioSheet()) {
                    params.dimAmount = 0f;
                    params.gravity = Gravity.CENTER;
                    params.x = 0;
                    params.y = 0;
                    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    window.setAttributes(params);
                    window.setLayout(view.getPreferredDialogWidth(), WindowManager.LayoutParams.WRAP_CONTENT);
                    Util.hideSystemUI(window);
                    Util.hideSystemUI(this);
                } else {
                    params.dimAmount = 0.62f;
                    params.gravity = Gravity.CENTER;
                    window.setAttributes(params);
                    window.setLayout(view.getPreferredDialogWidth(), WindowManager.LayoutParams.WRAP_CONTENT);
                    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                }
            }
            view.requestActionFocus();
        });
    }

private void runAfterKaraokeResult(@Nullable Runnable after) {
        if (after != null) after.run();
    }

public void onLutSelected(LutPreset preset) {
        LutSetting.select(preset);
        if (preset == null) player().applyLut(true);
        else player().applyLutPreview(true);
        setLut();
        setR1Callback();
    }

    private void setTraffic() {
        if (!showParseLoadTip()) Traffic.setSpeed(mBinding.progress.traffic, service() == null ? null : player());
        hidePlaybackProgressIfStale();
        App.post(mR3, 1000);
    }

    /**
     * 解析/嗅探阶段的加载提示：把加载圈下方那一行从网速换成「嗅探中…/解析中…」。
     *
     * <p>直链起播和嗅探在界面上本来都只是一个转圈，看不出在等什么；
     * 这里按 {@link PlayerManager#isParsingContent()} 与 {@link PlayerManager#isSniffingContent()}
     * 决定是否接管这一行，返回 true 时调用方就不要再去写网速。解析出结果后状态会被清掉，
     * 下一拍自然回到网速读数。
     */
    private boolean showParseLoadTip() {
        PlayerManager manager = service() == null ? null : player();
        if (manager == null || !manager.isParsingContent()) return false;
        TextView view = mBinding.progress.traffic;
        String text = getString(manager.isSniffingContent() ? R.string.play_sniffing : R.string.play_parsing);
        if (!TextUtils.equals(view.getText(), text)) view.setText(text);
        if (view.getVisibility() != View.VISIBLE) view.setVisibility(View.VISIBLE);
        return true;
    }

private void refreshLyrics() {
        if (isMusicLike() && mAudioRefreshLyricsRunnable != null) {
            App.removeCallbacks(mAudioRefreshLyricsRunnable);
            App.post(mAudioRefreshLyricsRunnable, mAudioStageVisible ? 320 : 120);
            return;
        }
        refreshLyricsNow();
    }

private void refreshLyricsNow() {
        // 顺序与手机端 updateAudioOnlyState() 一致：先按当前播放内容认定「这一集是不是音频」，
        // 再据此决定音频舞台。反过来（先判舞台、后认内容）会让刚交付的音频结果永远进不了舞台。
        if (service() != null) setAudioOnly(mImmersiveAudioRequested || LyricsController.isAudioOnly(player()));
        boolean audioContent = shouldUseImmersiveAudio();
        setAudioStageVisible(audioContent);
        if (mLyrics == null || service() == null) return;
        int seq = ++mLyricsRefreshSeq;
        if (!audioContent) {
            mLyrics.refresh(player(), false);
            scheduleRefreshKaraoke(seq, false, 0);
            return;
        }
        LyricsRequest request = LyricsRequest.from(player());
        String playbackKey = Objects.toString(mPlaybackEpisodeKey, "");
        Task.execute(() -> {
            boolean hasChoice = mLyrics.hasChoice(request);
            App.post(() -> {
                if (seq != mLyricsRefreshSeq || service() == null || !TextUtils.equals(playbackKey, Objects.toString(mPlaybackEpisodeKey, ""))) return;
                if (!hasChoice && showInlineLyrics()) {
                    scheduleRefreshKaraoke(seq, true, 420);
                    return;
                }
                mLyrics.refresh(player(), true);
                scheduleRefreshKaraoke(seq, true, 420);
            });
        });
    }

private void scheduleRefreshKaraoke(int seq, boolean audioContent, long delayMs) {
        App.post(() -> {
            if (seq != mLyricsRefreshSeq) return;
            refreshKaraoke(audioContent);
        }, delayMs);
    }

private void setAudioStageVisible(boolean visible) {
        visible = visible && PlayerSetting.isImmersiveAudioMode();
        if (visible) ensureImmersiveAudioControllers();
        // Android may restore the View visibility independently of this cached flag.
        mBinding.audioStage.setVisibility(visible ? View.VISIBLE : View.GONE);
        // Song changes can expose progress/control layers without changing the cached stage state.
        if (visible) {
            mBinding.audioStage.bringToFront();
            hideProgress();
            hideControl();
            hideInfo();
            Util.hideSystemUI(this);
        }
        if (mAudioStageVisible == visible) {
            syncAudioStageSurface(visible);
            updateAudioStageText();
            updateAudioStageControls();
            return;
        }
        mAudioStageVisible = visible;
        if (!visible) {
            mAudioLightEffectAnimated = false;
            setAudioToolRowVisible(false, false);
        }
        if (visible) scheduleAudioBackground(96);
        syncAudioStageSurface(visible);
        applyAudioBackgroundActionInsets();
        applyAudioStageLayout(visible);
        updateAudioStageText();
        updateAudioStageControls();
        if (visible) mBinding.audioStage.post(this::focusAudioStageDefault);
    }

    private boolean shouldUseImmersiveAudio() {
        // 与手机端判据一致：显式音频入口（含用户手动选择）+ 结构判据（无视频轨/有音频轨/地址是音频文件）
        // + 文本判据（站点名/片名像音乐、有声书）。2026-07 曾单端收窄成「只认显式入口」，
        // 结果只在 url 上标注音频的规则（站点名不含 [音]/[听]）在电视端全部落到视频界面。
        return PlayerSetting.isImmersiveAudioMode() && (mImmersiveAudioRequested || isAudioOnly() || isMusicLike());
    }

private AudioPlaybackResolver.Resolved takeImmersiveAudioLaunch() {
        String cacheKey = Objects.toString(getIntent().getStringExtra(EXTRA_IMMERSIVE_AUDIO_CACHE_KEY), "");
        return TextUtils.isEmpty(cacheKey) ? null : IMMERSIVE_AUDIO_LAUNCHES.remove(cacheKey);
    }

private boolean consumeImmersiveAudioLaunch() {
        AudioPlaybackResolver.Resolved resolved = takeImmersiveAudioLaunch();
        if (resolved == null) return false;
        try {
            prepareImmersiveAudioPlayback(resolved);
            setDetail(resolved.getVod());
            mInlineLyrics = getEpisodeInlineLyrics(resolved.getEpisode());
            setAudioStageVisible(true);
            setPlayer(resolved.getResult());
            return true;
        } finally {
            mImmersiveAudioResolved = null;
        }
    }

private void prepareImmersiveAudioPlayback(AudioPlaybackResolver.Resolved resolved) {
        mImmersiveAudioRequested = true;
        mImmersiveAudioResolved = resolved;
        Vod vod = resolved.getVod();
        Result result = resolved.getResult();
        Episode episode = resolved.getEpisode();
        String pic = result.hasArtwork() ? result.getArtwork() : vod.getPic();
        getIntent().putExtra("key", resolved.getSiteKey());
        getIntent().putExtra("id", resolved.getVodId());
        PlayerSetting.putImmersiveAudioPlayback(getHistoryKey());
        getIntent().putExtra("name", vod.getName());
        getIntent().putExtra("pic", pic);
        putIntentPlaybackSelection(getIntent(), resolved.getFlag().getFlag(), episode.getName(), episode.getUrl());
        detailStartTime = System.currentTimeMillis();
        playerStartTime = detailStartTime;
        beginPlayHealth();
        mPlaybackEpisodeKey = audioQueueEpisodeKey(episode);
        mPlaybackFlagKey = playbackFlagKey(resolved.getFlag());
        clearLyrics();
        clearKaraokeState();
        setAudioOnly(true);
    }

private void applyImmersiveAudioSelection(AudioPlaybackResolver.Resolved resolved) {
        Flag flag = resolved.getFlag();
        Episode episode = resolved.getEpisode();
        mFlagAdapter.setSelected(flag);
        mFlagAdapter.toggle(episode);
        mPlaybackFlagKey = playbackFlagKey(flag);
        int position = mFlagAdapter.indexOf(flag);
        if (position != RecyclerView.NO_POSITION) mBinding.flag.setSelectedPosition(position);
        notifyItemChanged(mBinding.flag, mFlagAdapter);
        setEpisodeAdapter(flag.getEpisodes(), false);
        setQualityVisible(false);
        mBinding.widget.title.setText(getPlaybackControlTitle(episode));
        mBinding.widget.title.setSelected(true);
    }

private void syncAudioStageSurface(boolean visible) {
        boolean immersiveEnabled = PlayerSetting.isImmersiveAudioMode();
        mBinding.lyrics.setAudioStageMode(visible);
        mBinding.lyrics.setSuppressed(visible || !immersiveEnabled);
        mBinding.audioLyrics.setSuppressed(!visible);
        syncKaraokeStageVisibility();
        setVideoDetailsVisible(!visible);
    }

private void showInitialAudioStage() {
        mAudioStageVisible = true;
        mBinding.audioStage.setVisibility(View.VISIBLE);
        mBinding.audioStage.bringToFront();
        hideProgress();
        mBinding.control.getRoot().setVisibility(View.GONE);
        if (mOsd != null) mOsd.setControlsVisible(false);
        App.removeCallbacks(mR1);
        hideInfo();
        syncAudioStageSurface(true);
        applyAudioBackgroundActionInsets();
        applyAudioStageLayout(true);
        mBinding.audioTitle.setText(TextUtils.isEmpty(getName()) ? getString(R.string.player_audio_badge_audio) : getName());
        mBinding.audioSubtitle.setVisibility(View.GONE);
        Util.hideSystemUI(this);
    }

private void syncKaraokeStageVisibility() {
        if (mBinding == null) return;
        if (!PlayerSetting.isImmersiveAudioMode()) {
            mBinding.karaoke.setVisibility(View.GONE);
            mBinding.audioKaraoke.setVisibility(View.GONE);
            return;
        }
        if (mAudioStageVisible) {
            mBinding.karaoke.setVisibility(View.GONE);
            if (PlayerSetting.isKaraokeMode() && mBinding.audioKaraoke.getVisibility() == View.GONE) mBinding.audioKaraoke.setVisibility(View.INVISIBLE);
        } else {
            mBinding.audioKaraoke.setVisibility(View.GONE);
        }
    }

private void applyAudioStageLayout(boolean visible) {
        if (isFullscreen()) return;
        if (visible) {
            mBinding.video.setForeground(null);
            mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        } else {
            mBinding.video.setForeground(ResUtil.getDrawable(R.drawable.selector_video));
            mBinding.video.setLayoutParams(mFrameParams);
        }
    }

private void setVideoDetailsVisible(boolean visible) {
        int value = visible ? View.VISIBLE : View.GONE;
        // 关键：TMDB 只是“配置就绪”并不等于“匹配到了”。没匹配到（isLoaded()==false）时它既没有
        // 演员也没有导演，这里必须继续显示站源的原生行，否则两边都空，用户看到金色行一闪就没。
        boolean tmdbOwnsMetadata = shouldUseTmdbLayout() && mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded();
        boolean showNativeMetadata = visible && (isIntentTmdbPlayback()
                || (mDetailMetadataOverlay == null && (!shouldUseTmdbLayout() || !tmdbOwnsMetadata)));
        mBinding.name.setVisibility(value);
        mBinding.remark.setVisibility(shouldShowVideoDetailRemark(visible) ? View.VISIBLE : View.GONE);
        mBinding.row1.setVisibility(value);
        mBinding.director.setVisibility(showNativeMetadata && !TextUtils.isEmpty(mBinding.director.getText()) ? View.VISIBLE : View.GONE);
        mBinding.actor.setVisibility(showNativeMetadata && !TextUtils.isEmpty(mBinding.actor.getText()) ? View.VISIBLE : View.GONE);
        // 简介区必须跟着一起收：沉浸音频/纯音频播放时它叠在播放器右侧，不收会在音频面板旁边
        // 留一块详情文本。影视原生此前没有内容所以看不出来，现在它真的有文字了。
        mBinding.tmdbOverview.setVisibility(visible && !TextUtils.isEmpty(mBinding.tmdbOverview.getText()) ? View.VISIBLE : View.GONE);
        mBinding.row2.setVisibility(value);
        mBinding.scroll.setVisibility(value);
    }

private boolean shouldShowVideoDetailRemark(boolean visible) {
        if (!visible || TextUtils.isEmpty(mBinding.remark.getText())) return false;
        if (!shouldUseTmdbLayout() || isIntentTmdbPlayback()) return true;
        if (mTmdbUIAdapter == null) return false;
        String episodeInfo = mTmdbUIAdapter.getEpisodeDetailText();
        return !TextUtils.isEmpty(episodeInfo) && TextUtils.equals(mBinding.remark.getText(), episodeInfo);
    }

private void updateAudioStageText() {
        if (mBinding == null) return;
        String title = getAudioStageTitle();
        String subtitle = getAudioStageArtist(title);
        mBinding.audioTitle.setText(TextUtils.isEmpty(title) ? getString(R.string.player_audio_badge_audio) : title);
        mBinding.audioSubtitle.setText(subtitle);
        mBinding.audioSubtitle.setVisibility(TextUtils.isEmpty(subtitle) ? View.GONE : View.VISIBLE);
        mBinding.audioBadgeLyrics.setText(PlayerSetting.isKaraokeMode() ? getString(R.string.player_karaoke_mode) : getString(R.string.player_audio_badge_lyrics));
    }

private void updateAudioStageControls() {
        if (mBinding == null) return;
        if (mAudioStageVisible) setVideoDetailsVisible(false);
        applyAudioBackgroundActionInsets();
        boolean hasPrev = hasAudioAdjacent(mHistory != null && mHistory.isRevPlay() ? 1 : -1);
        boolean hasNext = hasAudioAdjacent(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
        mBinding.audioPrev.setEnabled(hasPrev);
        mBinding.audioPrev.setAlpha(hasPrev ? 1f : 0.35f);
        mBinding.audioNext.setEnabled(hasNext);
        mBinding.audioNext.setAlpha(hasNext ? 1f : 0.35f);
        mBinding.audioQueueAction.setEnabled(true);
        mBinding.audioQueueAction.setAlpha(1f);
        setAudioToolEnabled(mBinding.audioTrackAction, service() != null && player().haveTrack(C.TRACK_TYPE_AUDIO));
        setAudioToolEnabled(mBinding.audioSubtitleAction, service() != null && player().haveTrack(C.TRACK_TYPE_TEXT));
        setAudioToolEnabled(mBinding.audioInfoAction, service() != null && !player().isEmpty());
        setAudioRepeatSelected(service() != null && player().isRepeatOne());
        mBinding.audioKaraokeAction.setSelected(false);
        checkKeepImg();
        checkAudioPlayImg(service() != null && player().isPlaying());
        syncAudioCoverRotation();
    }

private void applyAudioBackgroundActionInsets() {
        if (mBinding == null || mBinding.audioBackgroundAction == null) return;
        ViewGroup.LayoutParams raw = mBinding.audioBackgroundAction.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams params)) return;
        int top = -mBinding.audioStage.getPaddingTop();
        int end = -mBinding.audioStage.getPaddingEnd();
        if (params.topMargin == top && params.getMarginEnd() == end) return;
        params.topMargin = top;
        params.setMarginEnd(end);
        mBinding.audioBackgroundAction.setLayoutParams(params);
    }

private boolean hasAudioAdjacent(int offset) {
        if (mEpisodeAdapter == null || mEpisodeAdapter.getItemCount() <= 0) return false;
        int position = mEpisodeAdapter.getSelectedPosition();
        if (position == RecyclerView.NO_POSITION) position = mEpisodeAdapter.getPosition();
        int target = position + offset;
        return target >= 0 && target < mEpisodeAdapter.getItemCount();
    }

private void setAudioToolEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.35f);
    }

private void setAudioRepeatSelected(boolean selected) {
        if (mBinding == null) return;
        mBinding.audioRepeatAction.setSelected(selected);
        mBinding.audioRepeatAction.setAlpha(selected ? 1f : 0.62f);
    }

private void applyAudioBackground() {
        if (mBinding == null || !mAudioStageVisible) return;
        mAudioLightEffectAnimated = service() != null && player().isPlaying();
        AudioPlayerBackgroundDrawable drawable = new AudioPlayerBackgroundDrawable(PlayerSetting.getAudioBackground(), mAudioArtworkColor, PlayerSetting.isAudioBackgroundDecorated(), PlayerSetting.isAudioBackgroundLightEffect(), mAudioLightEffectAnimated, PlayerSetting.getAudioBackgroundSeed(), PlayerSetting.getAudioBackgroundDecorationSeed());
        syncAudioBackgroundHalo(drawable);
        mBinding.audioStage.setBackground(drawable);
        scheduleAudioBackgroundHaloSync(drawable);
        mBinding.audioStage.invalidate();
    }

private void scheduleAudioBackgroundHaloSync(AudioPlayerBackgroundDrawable drawable) {
        mBinding.audioStage.post(() -> syncAudioBackgroundHalo(drawable));
        mBinding.audioStage.postDelayed(() -> syncAudioBackgroundHalo(drawable), 120);
        mBinding.audioStage.postDelayed(() -> syncAudioBackgroundHalo(drawable), 360);
    }

private void scheduleAudioBackground(long delayMs) {
        if (mApplyAudioBackgroundRunnable == null) return;
        App.post(mApplyAudioBackgroundRunnable, delayMs);
    }

private void randomizeAudioBackgroundMix(boolean notify) {
        PlayerSetting.putAudioBackground(PlayerSetting.AUDIO_BACKGROUND_RANDOM);
        PlayerSetting.putAudioBackgroundDecorated(true);
        PlayerSetting.putAudioBackgroundSeed(newAudioBackgroundSeed(2, PlayerSetting.getAudioBackgroundSeed()));
        PlayerSetting.putAudioBackgroundDecorationSeed(newAudioBackgroundDecorationSeed());
        applyAudioBackground();
        if (notify) Notify.show(getString(R.string.player_audio_background_random_mix_done));
    }

private int newAudioBackgroundDecorationSeed() {
        int previous = PlayerSetting.getAudioBackgroundDecorationSeed();
        int previousMotif = audioBackgroundDecorationMotif(previous);
        for (int i = 0; i < 8; i++) {
            int seed = newAudioBackgroundSeed(10 + i, previous);
            if (audioBackgroundDecorationMotif(seed) != previousMotif) return seed;
        }
        return newAudioBackgroundSeed(31, previous);
    }

private int newAudioBackgroundSeed(int salt, int previous) {
        int previousHue = audioBackgroundHue(previous);
        for (int i = 0; i < 8; i++) {
            int seed = mixAudioBackgroundSeed((int) System.nanoTime() ^ (int) System.currentTimeMillis() ^ (++mAudioBackgroundRandomNonce * 0x9E3779B9) ^ salt * 0x45D9F3B);
            if (seed != 0 && seed != previous && hueDistance(audioBackgroundHue(seed), previousHue) >= 36) return seed;
        }
        return mixAudioBackgroundSeed(previous ^ (++mAudioBackgroundRandomNonce * 0x7FEB352D) ^ salt * 0x846CA68B);
    }

private int audioBackgroundDecorationMotif(int seed) {
        return Math.floorMod(mixAudioBackgroundSeed(seed == 0 ? 0x5A17B3 : seed), 24);
    }

private int audioBackgroundHue(int seed) {
        return Math.floorMod(mixAudioBackgroundSeed(seed == 0 ? 0x5A17B3 : seed), 360);
    }

private int hueDistance(int a, int b) {
        int distance = Math.abs(a - b);
        return Math.min(distance, 360 - distance);
    }

private int mixAudioBackgroundSeed(int value) {
        value ^= value >>> 16;
        value *= 0x7FEB352D;
        value ^= value >>> 15;
        value *= 0x846CA68B;
        value ^= value >>> 16;
        return value;
    }

private void syncAudioBackgroundHalo(AudioPlayerBackgroundDrawable drawable) {
        if (mBinding == null || drawable == null) return;
        View anchor = mBinding.audioCover != null ? mBinding.audioCover : mBinding.audioDisc;
        if (mBinding.audioStage.getWidth() <= 0 || anchor.getWidth() <= 0 || anchor.getHeight() <= 0) return;
        if (mBinding.audioStage.getBackground() != drawable) return;
        Rect bounds = new Rect(0, 0, anchor.getWidth(), anchor.getHeight());
        mBinding.audioStage.offsetDescendantRectToMyCoords(anchor, bounds);
        float cx = bounds.exactCenterX();
        float cy = bounds.exactCenterY();
        float radius = Math.max(anchor.getWidth(), anchor.getHeight()) * 0.56f;
        drawable.setRecordHaloAnchor(cx, cy, radius);
    }

private void updateAudioArtworkColor(String key, @Nullable Drawable drawable) {
        if (TextUtils.equals(mAudioArtworkColorKey, key)) return;
        mAudioArtworkColorKey = key;
        mAudioArtworkColor = extractAudioArtworkColor(drawable);
        if (mAudioStageVisible && PlayerSetting.getAudioBackground() == PlayerSetting.AUDIO_BACKGROUND_ARTWORK && mApplyAudioBackgroundRunnable != null) {
            App.removeCallbacks(mApplyAudioBackgroundRunnable);
            App.post(mApplyAudioBackgroundRunnable, 240);
        }
    }

private void scheduleAudioArtworkColorUpdate(String owner, String key, @Nullable Drawable drawable) {
        long generation = mArtworkRequestGeneration;
        App.post(() -> {
            if (generation != mArtworkRequestGeneration || !TextUtils.equals(mArtworkRequestOwner, owner)) return;
            updateAudioArtworkColor(key, drawable);
        }, 180);
    }

private int extractAudioArtworkColor(@Nullable Drawable drawable) {
        if (drawable == null) return Color.rgb(255, 111, 145);
        Bitmap bitmap = null;
        try {
            bitmap = createPaletteBitmap(drawable);
            Palette palette = Palette.from(bitmap).maximumColorCount(8).generate();
            Palette.Swatch swatch = palette.getVibrantSwatch();
            if (swatch == null) swatch = palette.getLightVibrantSwatch();
            if (swatch == null) swatch = palette.getDominantSwatch();
            return swatch == null ? Color.rgb(255, 111, 145) : swatch.getRgb();
        } catch (Exception ignored) {
            return Color.rgb(255, 111, 145);
        } finally {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
        }
    }

private Bitmap createPaletteBitmap(Drawable drawable) {
        int width = 72;
        int height = 72;
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
        drawable.draw(canvas);
        return bitmap;
    }

private void checkAudioPlayImg(boolean isPlaying) {
        if (mBinding == null) return;
        mBinding.audioPlay.setImageResource(isPlaying ? androidx.media3.ui.R.drawable.exo_icon_pause : androidx.media3.ui.R.drawable.exo_icon_play);
        updateAudioLightEffectAnimation(isPlaying);
        syncAudioCoverRotation();
    }

private void updateAudioLightEffectAnimation(boolean animated) {
        if (!mAudioStageVisible || !PlayerSetting.isAudioBackgroundLightEffect() || mAudioLightEffectAnimated == animated) return;
        mAudioLightEffectAnimated = animated;
        Drawable background = mBinding.audioStage.getBackground();
        if (background instanceof AudioPlayerBackgroundDrawable drawable) drawable.setAnimated(animated);
        else scheduleAudioBackground(96);
    }

private void syncAudioCoverRotation() {
        if (!mAudioStageVisible || service() == null || !player().isPlaying()) {
            stopAudioCoverRotation();
            return;
        }
        if (mAudioCoverAnimator == null) {
            mAudioCoverAnimator = ObjectAnimator.ofFloat(mBinding.audioCover, View.ROTATION, mBinding.audioCover.getRotation(), mBinding.audioCover.getRotation() + 360f);
            mAudioCoverAnimator.setDuration(20000);
            mAudioCoverAnimator.setInterpolator(new LinearInterpolator());
            mAudioCoverAnimator.setRepeatCount(ObjectAnimator.INFINITE);
            mAudioCoverAnimator.setRepeatMode(ObjectAnimator.RESTART);
        }
        if (!mAudioCoverAnimator.isStarted()) mAudioCoverAnimator.start();
    }

private void stopAudioCoverRotation() {
        if (mAudioCoverAnimator == null) return;
        mAudioCoverAnimator.cancel();
        mAudioCoverAnimator = null;
    }

private void syncKaraokePosition() {
        if (service() == null || player().isEmpty()) return;
        long position = Math.max(0, player().getPosition() + PlayerSetting.getLyricsTimeOffsetMs());
        boolean playing = player().isPlaying();
        mBinding.karaoke.syncPosition(position, playing);
        mBinding.audioKaraoke.syncPosition(position, playing);
    }

private String getAudioStageTitle() {
        Episode episode = getEpisode();
        String queuedTitle = mAudioQueueTitles.get(audioQueueEpisodeKey(episode));
        if (!TextUtils.isEmpty(queuedTitle)) return queuedTitle;
        if (isAudioQueueEpisode(episode) && !TextUtils.isEmpty(episode.getDisplayName())) return episode.getDisplayName();
        if (mHistory != null && !TextUtils.isEmpty(mHistory.getVodName())) return mHistory.getVodName();
        if (!TextUtils.isEmpty(getName())) return getName();
        CharSequence text = mBinding.name.getText();
        return text == null ? "" : text.toString();
    }

private String getAudioStageArtist(String title) {
        Episode item = getEpisode();
        String queuedArtist = mAudioQueueArtists.get(audioQueueEpisodeKey(item));
        if (!TextUtils.isEmpty(queuedArtist)) return queuedArtist;
        String episode = item == null ? "" : item.getName();
        String artist = getArtistFromEpisode(title, cleanAudioEpisodeForArtist(episode));
        return TextUtils.equals(artist, title) ? "" : artist;
    }

private String getEpisodeArtwork(Episode episode) {
        String queuedPic = mAudioQueuePics.get(audioQueueEpisodeKey(episode));
        if (!TextUtils.isEmpty(queuedPic)) return queuedPic;
        return mVodArtworkState.get(audioQueueEpisodeKey(episode), mHistory == null ? "" : mHistory.getVodPic());
    }

private Episode getPlaybackEpisode() {
        String key = Objects.toString(mPlaybackEpisodeKey, "");
        Flag flag = getFlag();
        if (TextUtils.isEmpty(key) || flag == null) return getEpisode();
        for (Episode episode : flag.getEpisodes()) if (TextUtils.equals(audioQueueEpisodeKey(episode), key)) return episode;
        return getEpisode();
    }

private String getEpisodeInlineLyrics(Episode episode) {
        if (isAudioQueueEpisode(episode)) return Objects.toString(mAudioQueueLyrics.get(audioQueueEpisodeKey(episode)), "");
        return mDetailLyrics;
    }

private void applyPlaybackArtwork(Episode episode) {
        loadArtwork(getEpisodeArtwork(episode), audioQueueEpisodeKey(episode));
    }

private String cleanAudioEpisodeForArtist(String episode) {
        String value = Objects.toString(episode, "").trim();
        if (value.isEmpty()) return "";
        String[] parts = value.split("[|｜]");
        return parts.length == 0 ? value : parts[parts.length - 1].trim();
    }

private void refreshKaraoke(boolean audioContent) {
        if (mKaraoke == null || service() == null) return;
        boolean loadTrack = !mSkipKaraokeTrackAutoLoad;
        mKaraoke.refresh(this, player(), audioContent, loadTrack);
    }

private boolean isLyricsSearchAvailable() {
        if (mLyrics == null || service() == null) return false;
        setAudioOnly(LyricsController.isAudioOnly(player()));
        return shouldUseImmersiveAudio();
    }

private String getLyricsSearchKeyword() {
        if (service() == null) return getName();
        LyricsRequest request = LyricsRequest.from(player());
        return request.displayKeyword();
    }

private List<String> getLyricsSearchSuggestions() {
        if (service() == null) return withLastLyricsSearchSuggestion(LyricsRequest.searchSuggestions(getName()), getLyricsSearchSuggestionSignature(null, getName()));
        LyricsRequest request = LyricsRequest.from(player());
        return withLastLyricsSearchSuggestion(request.searchSuggestions(), getLyricsSearchSuggestionSignature(request, getName()));
    }

private String getLyricsSearchCacheKey(String keyword) {
        if (service() == null) return keyword;
        return LyricsRequest.from(player()).withKeyword(keyword).signature();
    }

private void rememberLyricsSearchKeyword(String keyword) {
        rememberLyricsSearchKeyword(keyword, getLyricsSearchSignature());
    }

private void rememberLyricsSearchKeyword(String keyword, String signature) {
        String value = Objects.toString(keyword, "").trim();
        if (TextUtils.isEmpty(value)) return;
        mLyricsLastSearchSignature = signature;
        mLyricsLastSearchKeyword = value;
    }

private String getLyricsSearchSignature() {
        if (service() == null) return getLyricsSearchSuggestionSignature(null, getName());
        return getLyricsSearchSuggestionSignature(LyricsRequest.from(player()), getName());
    }

private String getLyricsSearchSuggestionSignature(@Nullable LyricsRequest request, String fallback) {
        if (request == null || TextUtils.isEmpty(request.getTitle())) return Objects.toString(fallback, "");
        return "lyrics-ui|" + request.getTitle() + "|" + request.getArtist() + "|" + request.getDurationSec();
    }

private List<String> withLastLyricsSearchSuggestion(List<String> suggestions, String signature) {
        String keyword = Objects.toString(mLyricsLastSearchKeyword, "").trim();
        if (TextUtils.isEmpty(keyword) || !TextUtils.equals(mLyricsLastSearchSignature, signature)) return suggestions;
        List<String> values = new ArrayList<>();
        values.add(keyword);
        for (String suggestion : suggestions) {
            String value = Objects.toString(suggestion, "").trim();
            if (TextUtils.isEmpty(value) || containsLyricsSearchSuggestion(values, value)) continue;
            values.add(value);
            if (values.size() >= 8) break;
        }
        return values;
    }

private boolean containsLyricsSearchSuggestion(List<String> suggestions, String keyword) {
        for (String suggestion : suggestions) if (suggestion.equalsIgnoreCase(keyword)) return true;
        return false;
    }

private void searchLyrics(String keyword) {
        searchLyrics(keyword, null, false);
    }

private void searchLyrics(String keyword, @Nullable LyricsRequest baseRequest, boolean automatic) {
        if (mLyrics == null || service() == null) return;
        setAudioOnly(LyricsController.isAudioOnly(player()));
        int seq = ++mLyricsSearchSeq;
        LyricsRequest request = createLyricsSearchRequest(baseRequest, keyword);
        String cacheKey = request == null ? Objects.toString(keyword, "") : request.signature();
        rememberLyricsSearchKeyword(keyword, getLyricsSearchSuggestionSignature(request, keyword));
        if (TextUtils.equals(mLyricsSearchKeyword, cacheKey) && mLyricsSearchResults != null && !mLyricsSearchResults.isEmpty()) {
            showLyricsResults(seq, cacheKey, mLyricsSearchResults, true);
            return;
        }
        boolean audioContent = shouldUseImmersiveAudio();
        if (request == null || !audioContent) {
            showLyricsResults(seq, cacheKey, List.of(), true);
            return;
        }
        if (isLyricsSearchSheetShowing()) {
            if (!automatic) clearLyricsInlineResults();
            setLyricsSearchStatus(getString(R.string.player_lyrics_searching), true);
        } else {
            showLyricsSearching(seq);
        }
        mLyrics.search(request, (results, complete) -> showLyricsResults(seq, cacheKey, results, complete));
    }

@Nullable
    private LyricsRequest createLyricsSearchRequest(@Nullable LyricsRequest baseRequest, String keyword) {
        try {
            LyricsRequest request = baseRequest != null ? baseRequest : LyricsRequest.from(player());
            return request == null ? null : request.withKeyword(keyword);
        } catch (Throwable e) {
            SpiderDebug.log("lyrics-ui", "search request failed keyword=%s error=%s", keyword, e.getMessage());
            return null;
        }
    }

private boolean isLyricsSearchSheetShowing() {
        return mLyricsSearchDialog != null && mLyricsSearchDialog.isShowing();
    }

private void setLyricsSearchStatus(String text, boolean visible) {
        if (mLyricsSearchStatus == null) return;
        mLyricsSearchStatus.setText(Objects.toString(text, ""));
        mLyricsSearchStatus.setVisibility(visible && !TextUtils.isEmpty(text) ? View.VISIBLE : View.GONE);
    }

private void clearLyricsInlineResults() {
        mLyricsSearchResults = null;
        mLyricsSearchKeyword = "";
        updateLyricsResultList(new String[0]);
    }

private void showLyricsSearching(int seq) {
        dismissLyricsResultDialog();
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_lyrics_search)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));
        TextView message = createAudioSheetText(getString(R.string.player_lyrics_searching), 15, false);
        root.addView(message, audioSheetTopParams(14, 44));
        TextView cancel = createAudioSheetButton(getString(R.string.dialog_cancel), false, () -> {
            if (seq == mLyricsSearchSeq) mLyricsSearchSeq++;
            dialog.dismiss();
        });
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.addView(cancel, audioSheetButtonParams(false));
        root.addView(actions, audioSheetTopParams(10, 44));
        dialog.setContentView(root);
        dialog.setOnCancelListener(d -> {
            if (seq == mLyricsSearchSeq) mLyricsSearchSeq++;
        });
        dialog.setOnDismissListener(d -> {
            if (mLyricsResultDialog == dialog) mLyricsResultDialog = null;
        });
        mLyricsResultDialog = dialog;
        showAudioSheet(dialog);
    }

private void showLyricsResults(int seq, String cacheKey, List<LyricsResult> results, boolean complete) {
        if (seq != mLyricsSearchSeq) return;
        if (isFinishing()) return;
        if (results == null || results.isEmpty()) {
            if (complete) {
                if (isLyricsSearchSheetShowing()) {
                    clearLyricsInlineResults();
                    setLyricsSearchStatus(getString(R.string.player_lyrics_not_found), true);
                } else {
                    dismissLyricsResultDialog();
                    Notify.show(R.string.player_lyrics_not_found);
                }
            }
            return;
        }
        mLyricsSearchResults = results;
        mLyricsSearchKeyword = cacheKey;
        if (isLyricsSearchSheetShowing()) setLyricsSearchStatus(getString(R.string.player_lyrics_select), true);
        String[] labels = new String[results.size()];
        for (int i = 0; i < results.size(); i++) labels[i] = getLyricsResultLabel(results.get(i));
        if (mLyricsResultDialog != null && mLyricsResultList != null && mLyricsResultDialog.isShowing()) {
            updateLyricsResultList(labels);
            updateLyricsResultSheetHeight(labels.length);
            return;
        }
        dismissLyricsResultDialog();
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_lyrics_select)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        mLyricsResultList = new LinearLayout(this);
        mLyricsResultList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(mLyricsResultList, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, lyricsResultSheetParams(labels.length));
        dialog.setContentView(root);
        dialog.setOnCancelListener(d -> {
            if (seq == mLyricsSearchSeq) mLyricsSearchSeq++;
        });
        dialog.setOnDismissListener(d -> {
            if (mLyricsResultDialog == dialog) {
                mLyricsResultDialog = null;
                mLyricsResultList = null;
            }
        });
        mLyricsResultDialog = dialog;
        updateLyricsResultList(labels);
        showCompactPlaybackSheet(dialog, false);
    }

private void applyLyrics(LyricsResult result) {
        if (mLyrics == null || service() == null) return;
        mLyricsSearchSeq++;
        mInlineLyrics = "";
        mLyrics.apply(player(), result, true, applied -> {
            if (applied != null) {
                mLyricsSelectedResultKey = getLyricsResultKey(applied);
            }
            updateLyricsResultSelection();
            Notify.show(applied == null ? getString(R.string.player_lyrics_not_found) : getString(R.string.player_lyrics_loaded, applied.getSource()));
        });
    }

private void updateLyricsResultSelection() {
        if (mLyricsSearchResults == null) return;
        String[] labels = new String[mLyricsSearchResults.size()];
        for (int i = 0; i < mLyricsSearchResults.size(); i++) labels[i] = getLyricsResultLabel(mLyricsSearchResults.get(i));
        updateLyricsResultList(labels);
    }

private int getLyricsSelectedIndex() {
        if (TextUtils.isEmpty(mLyricsSelectedResultKey) || mLyricsSearchResults == null) return -1;
        for (int i = 0; i < mLyricsSearchResults.size(); i++) {
            if (TextUtils.equals(mLyricsSelectedResultKey, getLyricsResultKey(mLyricsSearchResults.get(i)))) return i;
        }
        return -1;
    }

private String getLyricsResultLabel(LyricsResult result) {
        String title = TextUtils.isEmpty(result.getTrackName()) ? getString(R.string.player_lyrics_unknown) : result.getTrackName();
        String artist = TextUtils.isEmpty(result.getArtistName()) ? getString(R.string.player_lyrics_unknown) : result.getArtistName();
        String type = result.hasWordTiming() ? getString(R.string.player_lyrics_word) : result.isSynced() ? getString(R.string.player_lyrics_synced) : getString(R.string.player_lyrics_plain);
        return getString(R.string.player_lyrics_result_item, result.getSource(), type, result.getScore(), title, artist);
    }

private String getLyricsResultKey(LyricsResult result) {
        if (result == null) return "";
        return TextUtils.join("|", new String[]{
                String.valueOf(result.getSource()),
                String.valueOf(result.getTrackName()),
                String.valueOf(result.getArtistName()),
                String.valueOf(Math.round(result.getDurationMs() / 1000.0)),
                String.valueOf(result.hasWordTiming()),
                String.valueOf(result.getLyrics() == null ? 0 : result.getLyrics().hashCode())
        });
    }

private void clearLyrics() {
        if (mLyrics != null) mLyrics.clear();
    }

private void clearKaraokeState() {
        mKaraokeResultShown = false;
        if (mKaraoke != null) mKaraoke.clear();
    }

private void dismissLyricsResultDialog() {
        if (mLyricsResultDialog == null) return;
        if (mLyricsSearchDialog == mLyricsResultDialog) mLyricsSearchDialog = null;
        mLyricsResultDialog.dismiss();
        mLyricsResultDialog = null;
        mLyricsResultList = null;
        mLyricsSearchStatus = null;
    }

private void setDetailLyrics(String text) {
        mDetailLyrics = getTimedLyrics(text);
        mInlineLyrics = mDetailLyrics;
    }

private void setPlaybackLyrics(String text) {
        String lyrics = getTimedLyrics(text);
        if (!TextUtils.isEmpty(lyrics)) mInlineLyrics = lyrics;
    }

private String getTimedLyrics(String text) {
        return LyricsController.hasTimedLyrics(text) ? text : "";
    }

private LinearLayout createKaraokeSheetHeader(BottomSheetDialog dialog, String title, Runnable backAction) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView titleView = createAudioSheetTitle(title);
        row.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        row.addView(createKaraokeHeaderButton(dialog, getString(R.string.player_karaoke_track_back), backAction), new LinearLayout.LayoutParams(ResUtil.dp2px(76), ResUtil.dp2px(32)));
        return row;
    }

private TextView createKaraokeHeaderButton(BottomSheetDialog dialog, String label, Runnable action) {
        TextView view = createAudioSheetText(label, 14, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setTextColor(0xE6FFFFFF);
        view.setBackground(audioSheetControlBackground(0x12FFFFFF, 0x24FFFFFF));
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> {
            dialog.dismiss();
            action.run();
        });
        return view;
    }

private View createKaraokeModeHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        boolean enabled = PlayerSetting.isKaraokeMode();
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.HORIZONTAL);
        text.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = createAudioSheetText(getString(R.string.player_karaoke_mode), 15, true);
        TextView status = createAudioSheetText(getString(enabled ? R.string.player_karaoke_mode_enabled : R.string.player_karaoke_mode_disabled), 13, false);
        title.setTextColor(Color.WHITE);
        status.setTextColor(enabled ? SHEET_TEXT_SECONDARY : SHEET_TEXT_MUTED);
        text.addView(title);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        statusParams.leftMargin = ResUtil.dp2px(10);
        text.addView(status, statusParams);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        FrameLayout toggle = createKaraokeModeToggle(enabled);
        row.setFocusable(true);
        row.setBackground(audioSheetItemBackground(false));
        row.setOnClickListener(v -> {
            boolean next = !PlayerSetting.isKaraokeMode();
            setKaraokeMode(next);
            status.setText(getString(next ? R.string.player_karaoke_mode_enabled : R.string.player_karaoke_mode_disabled));
            status.setTextColor(next ? SHEET_TEXT_SECONDARY : SHEET_TEXT_MUTED);
            updateKaraokeModeToggle(toggle, next);
        });
        row.addView(toggle, new LinearLayout.LayoutParams(ResUtil.dp2px(50), ResUtil.dp2px(28)));
        return row;
    }

private FrameLayout createKaraokeModeToggle(boolean enabled) {
        FrameLayout toggle = new FrameLayout(this);
        updateKaraokeModeToggle(toggle, enabled);
        return toggle;
    }

private void updateKaraokeModeToggle(FrameLayout toggle, boolean enabled) {
        toggle.removeAllViews();
        toggle.setBackground(roundRect(enabled ? SHEET_CONTROL_BG_SELECTED : 0x18FFFFFF, 8, 1, enabled ? SHEET_CONTROL_STROKE_SELECTED : 0x2EFFFFFF));
        View knob = new View(this);
        knob.setBackground(roundRect(enabled ? SHEET_TEXT_PRIMARY : 0xFFE6E8EE, 6, 0, 0));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ResUtil.dp2px(22), ResUtil.dp2px(22), enabled ? Gravity.RIGHT | Gravity.CENTER_VERTICAL : Gravity.LEFT | Gravity.CENTER_VERTICAL);
        params.leftMargin = ResUtil.dp2px(3);
        params.rightMargin = ResUtil.dp2px(3);
        toggle.addView(knob, params);
    }

private View createLyricsOffsetControl() {
        return createLyricsStepControl(getString(R.string.player_lyrics_offset), formatLyricsOffset(PlayerSetting.getLyricsTimeOffsetMs()), "-0.5s", "0", "+0.5s",
                PlayerSetting::putLyricsTimeOffsetMs, PlayerSetting::getLyricsTimeOffsetMs,
                LYRICS_OFFSET_MIN_MS, LYRICS_OFFSET_MAX_MS, LYRICS_OFFSET_STEP_MS, this::applyLyricsRuntimeSettings);
    }

private View createKaraokeDelayControl() {
        return createLyricsStepControl(getString(R.string.player_karaoke_mic_delay), getKaraokeDelayText(), "-0.1s", "0", "+0.1s",
                PlayerSetting::putKaraokeMicDelayMs, PlayerSetting::getKaraokeMicDelayMs,
                KARAOKE_DELAY_MIN_MS, KARAOKE_DELAY_MAX_MS, KARAOKE_DELAY_STEP_MS, this::reloadKaraokeTrack);
    }

private View createLyricsStepControl(String label, String valueText, String minus, String reset, String plus, LyricsLongSetter setter, LyricsLongGetter getter, long min, long max, long step, Runnable afterChange) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(ResUtil.dp2px(12), 0, ResUtil.dp2px(10), 0);
        row.setBackground(roundRect(0x12FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x22FFFFFF));
        TextView title = createAudioSheetText(label, 15, false);
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView value = createAudioSheetText(valueText, 13, true);
        value.setTextColor(SHEET_TEXT_SECONDARY);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout buttons = new LinearLayout(this);
        buttons.addView(createLyricsStepButton(minus, () -> applyLyricsLongSetting(setter, getter, min, max, -step, value, afterChange)), lyricsStepButtonParams(false));
        buttons.addView(createLyricsStepButton(reset, () -> applyLyricsLongSetting(setter, () -> 0L, min, max, 0, value, afterChange)), lyricsStepButtonParams(true));
        buttons.addView(createLyricsStepButton(plus, () -> applyLyricsLongSetting(setter, getter, min, max, step, value, afterChange)), lyricsStepButtonParams(true));
        row.addView(buttons);
        return row;
    }

private void applyLyricsLongSetting(LyricsLongSetter setter, LyricsLongGetter getter, long min, long max, long delta, TextView value, Runnable afterChange) {
        setter.set(Math.min(Math.max(getter.get() + delta, min), max));
        value.setText(formatLyricsOffset(getter.get()));
        if (afterChange != null) afterChange.run();
    }

private TextView createLyricsStepButton(String label, Runnable action) {
        TextView view = createAudioSheetText(label, 13, true);
        view.setGravity(Gravity.CENTER);
        view.setBackground(audioSheetControlBackground(0x16FFFFFF, 0x28FFFFFF));
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> action.run());
        return view;
    }

private LinearLayout.LayoutParams lyricsStepButtonParams(boolean margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ResUtil.dp2px(52), ResUtil.dp2px(34));
        if (margin) params.leftMargin = ResUtil.dp2px(6);
        return params;
    }

private TextView createLyricsChoiceItem(String label, boolean selected, Runnable action) {
        TextView item = createAudioSheetText(label, 15, selected);
        item.setGravity(Gravity.CENTER);
        item.setSingleLine(true);
        item.setTextColor(selected ? SHEET_TEXT_PRIMARY : SHEET_TEXT_SECONDARY);
        item.setBackground(lyricsResultItemBackground(selected));
        setAudioSheetFocusable(item);
        item.setOnClickListener(v -> action.run());
        return item;
    }

private LinearLayout.LayoutParams lyricsSettingRowParams(int topDp, int heightDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(heightDp));
        params.topMargin = ResUtil.dp2px(topDp);
        return params;
    }

private void openLyricsSearchFromSettings() {
        if (!onLyricsSearch()) Notify.show(R.string.player_lyrics_not_found);
    }

private void clearLyricsCacheFromSettings() {
        LyricsRepository.clearCache();
        Notify.show(R.string.player_lyrics_cache_cleared);
    }

private void applyLyricsRuntimeSettings() {
        if (service() == null || player().isEmpty()) return;
        if (mLyrics != null) {
            mLyrics.refreshStyle();
            mLyrics.update(player());
        }
        syncKaraokePosition();
        if (mKaraoke != null) mKaraoke.update(player(), mLyrics == null ? null : mLyrics.getLines());
    }

private String lyricsSizeText() {
        String[] items = ResUtil.getStringArray(R.array.select_lyrics_size);
        return items[PlayerSetting.getLyricsTextSizeOption()];
    }

private String lyricsSourceText() {
        String[] items = ResUtil.getStringArray(R.array.select_lyrics_source);
        return items[LyricsSetting.getSourceMode()];
    }

private String karaokeDifficultyText() {
        String[] items = ResUtil.getStringArray(R.array.select_karaoke_difficulty);
        return items[PlayerSetting.getKaraokeDifficulty()];
    }

private String getLyricsRowsText() {
        return getString(R.string.player_lyrics_rows_value, PlayerSetting.getLyricsRows());
    }

private String getKaraokeDelayText() {
        return formatLyricsOffset(PlayerSetting.getKaraokeMicDelayMs());
    }

private String formatLyricsOffset(long valueMs) {
        if (valueMs == 0) return "0s";
        return String.format(Locale.getDefault(), "%+.1fs", valueMs / 1000f);
    }

private LinearLayout createKaraokeActionGrid(BottomSheetDialog dialog, boolean compact, String[] labels, Runnable[] actions, int columns) {
        return createKaraokeActionGrid(dialog, compact, labels, actions, columns, true);
    }

private LinearLayout createKaraokeActionGrid(BottomSheetDialog dialog, boolean compact, String[] labels, Runnable[] actions, int columns, boolean dismissOnClick) {
        return createKaraokeActionGrid(dialog, compact, labels, actions, null, columns, dismissOnClick);
    }

private LinearLayout createKaraokeActionGrid(BottomSheetDialog dialog, boolean compact, String[] labels, Runnable[] actions, boolean[] dismissOnClicks, int columns) {
        return createKaraokeActionGrid(dialog, compact, labels, actions, dismissOnClicks, columns, true);
    }

private LinearLayout createKaraokeActionGrid(BottomSheetDialog dialog, boolean compact, String[] labels, Runnable[] actions, @Nullable boolean[] dismissOnClicks, int columns, boolean dismissOnClick) {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int safeColumns = Math.max(1, columns);
        for (int i = 0; i < labels.length; i += safeColumns) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            boolean fullRow = !compact && i + 1 == labels.length;
            for (int j = 0; j < safeColumns; j++) {
                int index = i + j;
                if (index >= labels.length) break;
                boolean dismiss = dismissOnClicks == null || index >= dismissOnClicks.length ? dismissOnClick : dismissOnClicks[index];
                row.addView(createKaraokeActionButton(dialog, labels[index], actions[index], compact, dismiss), fullRow ? karaokeActionButtonFullParams() : karaokeActionButtonParams(j > 0));
                if (fullRow) break;
            }
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(compact ? 46 : 48));
            if (i > 0) rowParams.topMargin = ResUtil.dp2px(8);
            grid.addView(row, rowParams);
        }
        return grid;
    }

private TextView createKaraokeActionButton(BottomSheetDialog dialog, String label, Runnable action, boolean compact, boolean dismissOnClick) {
        TextView view = createAudioSheetText(label, compact ? 14 : 15, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setPadding(ResUtil.dp2px(10), 0, ResUtil.dp2px(10), 0);
        view.setTextColor(0xF2FFFFFF);
        view.setBackground(audioSheetControlBackground(0x14FFFFFF, 0x22FFFFFF));
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> {
            if (dismissOnClick) dialog.dismiss();
            action.run();
        });
        return view;
    }

private LinearLayout.LayoutParams karaokeActionGridParams(int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = ResUtil.dp2px(topMarginDp);
        return params;
    }

private LinearLayout.LayoutParams karaokeActionButtonParams(boolean withStartMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        if (withStartMargin) params.leftMargin = ResUtil.dp2px(10);
        return params;
    }

private LinearLayout.LayoutParams karaokeActionButtonFullParams() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

private BottomSheetDialog createAudioSheet() {
        return new BottomSheetDialog(this);
    }

private Dialog createAudioQueueDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        return dialog;
    }

private LinearLayout createAudioSheetRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(ResUtil.dp2px(24), ResUtil.dp2px(10), ResUtil.dp2px(24), ResUtil.dp2px(18) + mEpisodeBottomInset);
        root.setBackground(audioSheetGlassBackground());
        View handle = new View(this);
        handle.setBackground(roundRect(0x55FFFFFF, 2, 0, 0));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(ResUtil.dp2px(38), ResUtil.dp2px(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = ResUtil.dp2px(14);
        root.addView(handle, handleParams);
        if (isLandscapeAudioSheet()) styleAudioDrawerRoot(root);
        return root;
    }

private boolean isLandscapeAudioSheet() {
        return mAudioStageVisible && ResUtil.isLand(this);
    }

private void styleAudioDrawerRoot(LinearLayout root) {
        root.setPadding(ResUtil.dp2px(22), ResUtil.dp2px(10), ResUtil.dp2px(22), ResUtil.dp2px(14));
        int height = audioDrawerHeight();
        root.setMinimumHeight(height);
        root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        root.setBackground(audioDrawerBackground());
    }

private void styleAudioQueueDrawerRoot(LinearLayout root) {
        root.setPadding(ResUtil.dp2px(22), ResUtil.dp2px(10), ResUtil.dp2px(22), ResUtil.dp2px(14));
        int height = audioQueueDrawerHeight();
        root.setMinimumHeight(height);
        root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        root.setBackground(audioDrawerBackground());
    }

private TextView createAudioSheetTitle(String text) {
        TextView title = createAudioSheetText(text, 17, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        return title;
    }

private TextView createAudioSheetText(String text, int sizeSp, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(sizeSp);
        view.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL);
        return view;
    }

private TextView createAudioSheetItem(String label, Runnable action) {
        TextView view = createAudioSheetText(label, 15, false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(ResUtil.dp2px(12), 0, ResUtil.dp2px(12), 0);
        view.setBackground(audioSheetItemBackground(false));
        view.setSingleLine(false);
        view.setMaxLines(2);
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> action.run());
        return view;
    }

private TextView createAudioSheetButton(String label, boolean primary, Runnable action) {
        TextView view = createAudioSheetText(label, 15, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setTextColor(SHEET_TEXT_PRIMARY);
        view.setBackground(audioSheetControlBackground(primary ? SHEET_CONTROL_BG_SELECTED : SHEET_CONTROL_BG, primary ? SHEET_CONTROL_STROKE_SELECTED : 0x32FFFFFF));
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> action.run());
        return view;
    }

private TextView createAudioSheetMiniButton(String label, boolean primary, Runnable action) {
        TextView view = createAudioSheetText(label, 13, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setTextColor(SHEET_TEXT_PRIMARY);
        view.setBackground(audioSheetControlBackground(primary ? SHEET_CONTROL_BG_SELECTED : SHEET_CONTROL_BG, primary ? SHEET_CONTROL_STROKE_SELECTED : SHEET_CONTROL_STROKE));
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> action.run());
        return view;
    }

private ImageView createAudioSheetIconButton(int resId, Runnable action) {
        ImageView view = new ImageView(this);
        view.setImageResource(resId);
        view.setColorFilter(SHEET_TEXT_SECONDARY);
        view.setPadding(ResUtil.dp2px(12), ResUtil.dp2px(12), ResUtil.dp2px(12), ResUtil.dp2px(12));
        view.setBackground(audioSheetControlBackground(0x16FFFFFF, 0x32FFFFFF));
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> action.run());
        return view;
    }

private ImageView createAudioSheetInlineIconButton(int resId, Runnable action) {
        ImageView view = new ImageView(this);
        view.setImageResource(resId);
        view.setColorFilter(SHEET_TEXT_SECONDARY);
        view.setPadding(ResUtil.dp2px(9), ResUtil.dp2px(9), ResUtil.dp2px(9), ResUtil.dp2px(9));
        view.setBackground(audioSheetControlBackground(0x10FFFFFF, 0x22FFFFFF));
        setAudioSheetFocusable(view);
        view.setOnClickListener(v -> action.run());
        return view;
    }

private LinearLayout createSegmentedControl(String[] labels, int selectedIndex, SegmentClickHandler handler) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(ResUtil.dp2px(2), ResUtil.dp2px(2), ResUtil.dp2px(2), ResUtil.dp2px(2));
        row.setBackground(roundRect(0x12FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x24FFFFFF));
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            boolean selected = index == selectedIndex;
            TextView item = createAudioSheetText(labels[i], 13, true);
            item.setGravity(Gravity.CENTER);
            item.setSingleLine(true);
            item.setEllipsize(TextUtils.TruncateAt.END);
            item.setPadding(ResUtil.dp2px(6), 0, ResUtil.dp2px(6), 0);
            item.setTextColor(selected ? SHEET_TEXT_PRIMARY : 0xE6FFFFFF);
            item.setBackground(audioSheetSegmentBackground(selected));
            setAudioSheetFocusable(item);
            item.setOnClickListener(v -> handler.onClick(index));
            row.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        return row;
    }

private void setAudioSheetFocusable(View view) {
        view.setFocusable(true);
        view.setFocusableInTouchMode(false);
    }

private LinearLayout.LayoutParams audioSheetButtonParams(boolean withStartMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ResUtil.dp2px(108), ViewGroup.LayoutParams.MATCH_PARENT);
        if (withStartMargin) params.leftMargin = ResUtil.dp2px(10);
        return params;
    }

private LinearLayout.LayoutParams audioSheetMiniButtonParams(int widthDp, boolean withStartMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ResUtil.dp2px(widthDp), ResUtil.dp2px(32));
        if (withStartMargin) params.leftMargin = ResUtil.dp2px(6);
        return params;
    }

private Drawable audioSheetItemBackground(boolean selected) {
        return audioSheetSelectableBackground(selected ? SHEET_CONTROL_BG_SELECTED : 0x00000000, selected ? SHEET_CONTROL_STROKE_SELECTED : 0, SHEET_CONTROL_BG_SELECTED, SHEET_CONTROL_STROKE_SELECTED, SHEET_BUTTON_RADIUS_DP);
    }

private Drawable audioSheetControlBackground(int normalColor, int normalStroke) {
        return audioSheetSelectableBackground(normalColor, normalStroke, 0x3DFFFFFF, 0x80FFFFFF, SHEET_BUTTON_RADIUS_DP);
    }

private Drawable audioSheetSegmentBackground(boolean selected) {
        return audioSheetSelectableBackground(selected ? SHEET_CONTROL_BG_SELECTED : 0x00000000, 0, selected ? SHEET_CONTROL_BG_SELECTED : 0x2AFFFFFF, selected ? SHEET_CONTROL_STROKE_SELECTED : 0x66FFFFFF, SHEET_SEGMENT_RADIUS_DP);
    }

private Drawable audioSheetSelectableBackground(int normalColor, int normalStroke, int focusedColor, int focusedStroke, int radiusDp) {
        android.graphics.drawable.StateListDrawable drawable = new android.graphics.drawable.StateListDrawable();
        drawable.addState(new int[]{android.R.attr.state_pressed}, roundRect(focusedColor, radiusDp, 1, focusedStroke));
        drawable.addState(new int[]{android.R.attr.state_focused}, roundRect(focusedColor, radiusDp, 1, focusedStroke));
        drawable.addState(new int[]{android.R.attr.state_selected}, roundRect(focusedColor, radiusDp, 1, focusedStroke));
        drawable.addState(new int[]{}, roundRect(normalColor, radiusDp, normalStroke == 0 ? 0 : 1, normalStroke));
        return drawable;
    }

private void styleAudioSheetInput(TextInputLayout layout, String hint) {
        layout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        layout.setBoxBackgroundColor(0x14FFFFFF);
        layout.setBoxStrokeColor(0x66FFFFFF);
        layout.setDefaultHintTextColor(ColorStateList.valueOf(0xA6FFFFFF));
        layout.setHintTextColor(ColorStateList.valueOf(0xD9FFFFFF));
        layout.setHint(hint);
    }

private GradientDrawable roundRect(int color, int radiusDp, int strokeDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(ResUtil.dp2px(radiusDp));
        if (strokeDp > 0) drawable.setStroke(ResUtil.dp2px(strokeDp), strokeColor);
        return drawable;
    }

private GradientDrawable audioDrawerBackground() {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, audioGlassColors());
        drawable.setCornerRadius(ResUtil.dp2px(18));
        drawable.setStroke(ResUtil.dp2px(1), 0x66FFFFFF);
        return drawable;
    }

private GradientDrawable audioSheetGlassBackground() {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, audioGlassColors());
        float radius = ResUtil.dp2px(22);
        drawable.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        drawable.setStroke(ResUtil.dp2px(1), 0x66FFFFFF);
        return drawable;
    }

private int[] audioGlassColors() {
        return new int[]{0xB22F315E, 0x96282955, 0x82303463};
    }

private LinearLayout.LayoutParams audioSheetTopParams(int topDp, int heightDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(heightDp));
        params.topMargin = ResUtil.dp2px(topDp);
        return params;
    }

private LinearLayout.LayoutParams audioSheetWrapTopParams(int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = ResUtil.dp2px(topDp);
        return params;
    }

private int audioQueueContentHeight(int tab) {
        if (tab == AUDIO_QUEUE_TAB_SEARCH) {
            int max = isLandscapeAudioSheet() ? audioDrawerListMaxHeight() : ResUtil.getScreenHeight(this) * (ResUtil.isLand(this) ? 32 : 28) / 100;
            int desired = isLandscapeAudioSheet() ? 320 : ResUtil.isLand(this) ? 150 : 170;
            return Math.max(ResUtil.dp2px(126), Math.min(ResUtil.dp2px(desired), max));
        }
        int max = isLandscapeAudioSheet() ? audioDrawerListMaxHeight() : ResUtil.getScreenHeight(this) * (ResUtil.isLand(this) ? 46 : 56) / 100;
        if (isLandscapeAudioSheet()) return audioQueueDrawerListMaxHeight();
        Flag flag = getFlag();
        int count = flag == null ? 1 : Math.max(1, Math.min(isLandscapeAudioSheet() ? 12 : 8, flag.getEpisodes().size()));
        int desired = 8 + count * 46;
        return Math.max(ResUtil.dp2px(102), Math.min(ResUtil.dp2px(desired), max));
    }

private int lyricsResultSheetHeight(int count) {
        if (isLandscapeAudioSheet()) {
            int rows = Math.max(1, Math.min(7, count));
            return Math.max(ResUtil.dp2px(126), Math.min(ResUtil.dp2px(rows * 64 + 8), audioDrawerListMaxHeight()));
        }
        int rows = Math.max(1, Math.min(3, count));
        return ResUtil.dp2px(rows * 64 + 8);
    }

private LinearLayout.LayoutParams lyricsResultSheetParams(int count) {
        if (isLandscapeAudioSheet()) return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, lyricsResultSheetHeight(count));
    }

private int karaokeTrackResultSheetHeight(int count) {
        if (isLandscapeAudioSheet()) {
            int rows = Math.max(1, Math.min(5, count));
            return Math.max(ResUtil.dp2px(160), Math.min(ResUtil.dp2px(rows * 82 + 8), audioDrawerListMaxHeight()));
        }
        int rows = Math.max(1, Math.min(3, count));
        return ResUtil.dp2px(rows * 82 + 8);
    }

private void showAudioSheet(BottomSheetDialog dialog) {
        showAudioSheet(dialog, true);
    }

private void showAudioSheet(BottomSheetDialog dialog, boolean draggable) {
        showAudioSheet(dialog, draggable, false);
    }

private void showAudioSheet(BottomSheetDialog dialog, boolean draggable, boolean drawerAtStart) {
        if (isLandscapeAudioSheet()) {
            showAudioDrawerSheet(dialog, drawerAtStart);
            return;
        }
        dialog.setOnShowListener(d -> {
            FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet == null) return;
            sheet.setBackgroundColor(Color.TRANSPARENT);
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(sheet);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            behavior.setSkipCollapsed(true);
            behavior.setDraggable(draggable);
            hideSystemBarsForAudioSheet(dialog);
        });
        dialog.show();
        applyAudioSheetWindowGlass(dialog);
        hideSystemBarsForAudioSheet(dialog);
        focusAudioSheetContent(dialog);
        syncAudioDialog(dialog);
    }

private void showCompactPlaybackSheet(BottomSheetDialog dialog) {
        showCompactPlaybackSheet(dialog, true);
    }

private void showCompactPlaybackSheet(BottomSheetDialog dialog, boolean draggable) {
        showCompactPlaybackSheet(dialog, draggable, false);
    }

private void showCompactPlaybackSheet(BottomSheetDialog dialog, boolean draggable, boolean drawerAtStart) {
        showAudioSheet(dialog, draggable, drawerAtStart);
        Window window = dialog.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = 0f;
        window.setAttributes(params);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

private void showLyricsSearchSheetDialog(BottomSheetDialog dialog) {
        if (!ResUtil.isLand(this)) {
            showCompactPlaybackSheet(dialog);
            return;
        }
        dialog.setOnShowListener(d -> {
            FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet == null) return;
            sheet.setBackgroundColor(Color.TRANSPARENT);
            int height = audioDrawerHeight();
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(sheet);
            behavior.setDraggable(false);
            PlayerSheetLayout.expandWithinParent(sheet, behavior, height);
            hideSystemBarsForAudioSheet(dialog);
        });
        dialog.show();
        applyAudioSheetWindowGlass(dialog);
        hideSystemBarsForAudioSheet(dialog);
        focusAudioSheetContent(dialog);
        syncAudioDialog(dialog);
        Window window = dialog.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = 0f;
        window.setAttributes(params);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

private void showAudioDrawerSheet(BottomSheetDialog dialog, boolean atStart) {
        dialog.setOnShowListener(d -> {
            FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet == null) return;
            sheet.setBackgroundColor(Color.TRANSPARENT);
            int height = audioDrawerHeight();
            int bottomMargin = audioDrawerBottomMargin();
            ViewGroup.LayoutParams raw = sheet.getLayoutParams();
            raw.width = audioDrawerWidth();
            if (raw instanceof CoordinatorLayout.LayoutParams params) {
                params.gravity = (atStart ? Gravity.START : Gravity.END) | Gravity.BOTTOM;
                params.setMargins(atStart ? ResUtil.dp2px(16) : 0, mStatusBarInset + ResUtil.dp2px(16), atStart ? 0 : ResUtil.dp2px(16), bottomMargin);
            } else if (raw instanceof ViewGroup.MarginLayoutParams params) {
                params.setMargins(atStart ? ResUtil.dp2px(16) : 0, mStatusBarInset + ResUtil.dp2px(16), atStart ? 0 : ResUtil.dp2px(16), bottomMargin);
            }
            sheet.setLayoutParams(raw);
            BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(sheet);
            behavior.setDraggable(false);
            PlayerSheetLayout.expandWithinParent(sheet, behavior, height);
            hideSystemBarsForAudioSheet(dialog);
        });
        dialog.show();
        applyAudioSheetWindowGlass(dialog);
        hideSystemBarsForAudioSheet(dialog);
        focusAudioSheetContent(dialog);
        syncAudioDialog(dialog);
    }

private void showAudioQueueDrawerDialog(Dialog dialog) {
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) return;
        int height = audioQueueDrawerHeight();
        int top = Math.max(0, audioQueueDrawerScreenHeight() - height - audioDrawerBottomMargin());
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.getDecorView().setPadding(0, 0, 0, 0);
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = audioDrawerWidth();
        params.height = height;
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = ResUtil.dp2px(16);
        params.y = top;
        params.dimAmount = 0f;
        params.windowAnimations = 0;
        window.setAttributes(params);
        window.setLayout(audioDrawerWidth(), height);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
        hideSystemBarsForAudioDialog(dialog);
        focusAudioQueueSelectedItem();
        syncAudioDialog(dialog);
    }

private void syncAudioDialog(Dialog dialog) {
        TouchOptimizationHelper.sync(dialog);
    }

private void focusAudioSheetContent(BottomSheetDialog dialog) {
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        View decor = window.getDecorView();
        decor.post(() -> focusFirstChild(decor));
        decor.postDelayed(() -> focusFirstChild(decor), 160);
        decor.postDelayed(() -> focusFirstChild(decor), 360);
    }

private void applyAudioSheetWindowGlass(BottomSheetDialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = 0f;
        window.setAttributes(params);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
    }

private void hideSystemBarsForAudioSheet(BottomSheetDialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            Util.hideSystemUI(window);
            window.getDecorView().post(() -> Util.hideSystemUI(window));
        }
        Util.hideSystemUI(this);
        mBinding.getRoot().post(() -> Util.hideSystemUI(this));
    }

private void hideSystemBarsForAudioDialog(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            Util.hideSystemUI(window);
            window.getDecorView().post(() -> Util.hideSystemUI(window));
        }
        Util.hideSystemUI(this);
        mBinding.getRoot().post(() -> Util.hideSystemUI(this));
    }

private int audioDrawerWidth() {
        return clamp(Math.round(ResUtil.getScreenWidth(this) * 0.42f), ResUtil.dp2px(380), ResUtil.dp2px(560));
    }

private int audioDrawerHeight() {
        int screenHeight = ResUtil.getScreenHeight(this);
        int topMargin = mStatusBarInset + ResUtil.dp2px(16);
        int bottomMargin = audioDrawerBottomMargin();
        int max = Math.max(ResUtil.dp2px(320), screenHeight - topMargin - bottomMargin);
        return clamp(Math.round(screenHeight * 0.84f), ResUtil.dp2px(320), max);
    }

private int audioQueueDrawerHeight() {
        int screenHeight = audioQueueDrawerScreenHeight();
        int topMargin = mStatusBarInset + ResUtil.dp2px(16);
        int bottomMargin = audioDrawerBottomMargin();
        int max = Math.max(ResUtil.dp2px(320), screenHeight - topMargin - bottomMargin);
        return clamp(Math.round(screenHeight * 0.84f), ResUtil.dp2px(320), max);
    }

private int audioQueueDrawerScreenHeight() {
        int height = ResUtil.getScreenHeight(this);
        if (mBinding != null && mBinding.getRoot().getHeight() > 0) height = Math.max(height, mBinding.getRoot().getHeight());
        android.view.Display.Mode mode = getWindowManager().getDefaultDisplay().getMode();
        int modeHeight = ResUtil.isLand(this) ? Math.min(mode.getPhysicalWidth(), mode.getPhysicalHeight()) : Math.max(mode.getPhysicalWidth(), mode.getPhysicalHeight());
        return Math.max(height, modeHeight);
    }

private int audioDrawerBottomMargin() {
        return ResUtil.dp2px(16) + mEpisodeBottomInset;
    }

private int audioDrawerListMaxHeight() {
        return Math.max(ResUtil.dp2px(126), audioDrawerHeight() - ResUtil.dp2px(88));
    }

private int audioQueueDrawerListMaxHeight() {
        return Math.max(ResUtil.dp2px(126), audioQueueDrawerHeight() - ResUtil.dp2px(88));
    }

private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

private void showAudioBackgroundSheet(BottomSheetDialog dialog) {
        showAudioSheet(dialog);
        Window window = dialog.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = 0f;
        window.setAttributes(params);
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

private void showLyricsSettingsSheet(BottomSheetDialog dialog) {
        showCompactPlaybackSheet(dialog, false, true);
    }

private void updateLyricsResultList(String[] labels) {
        if (mLyricsResultList == null) return;
        mLyricsResultList.removeAllViews();
        if (mLyricsResultList.getParent() instanceof View scroll) scroll.setVisibility(labels.length == 0 ? View.GONE : View.VISIBLE);
        int selected = getLyricsSelectedIndex();
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView item = createLyricsResultItem(labels[i], i == selected, () -> {
                if (mLyricsSearchResults != null && index >= 0 && index < mLyricsSearchResults.size()) applyLyrics(mLyricsSearchResults.get(index));
            });
            mLyricsResultList.addView(item, lyricsResultItemParams(i == 0));
        }
    }

private void updateLyricsResultSheetHeight(int count) {
        if (mLyricsResultList == null) return;
        if (!(mLyricsResultList.getParent() instanceof View scroll)) return;
        if (mLyricsSearchDialog == mLyricsResultDialog) return;
        ViewGroup.LayoutParams params = scroll.getLayoutParams();
        int height = isLandscapeAudioSheet() ? 0 : lyricsResultSheetHeight(count);
        if (params != null && params.height != height) {
            params.height = height;
            scroll.setLayoutParams(params);
        }
        scroll.requestLayout();
        mLyricsResultList.requestLayout();
        if (mLyricsResultDialog == null) return;
        FrameLayout sheet = mLyricsResultDialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet == null) return;
        sheet.requestLayout();
        sheet.post(() -> {
            if (mLyricsResultDialog == null || !mLyricsResultDialog.isShowing()) return;
            FrameLayout current = mLyricsResultDialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (current == null) return;
            BottomSheetBehavior.from(current).setState(BottomSheetBehavior.STATE_EXPANDED);
        });
    }

private TextView createLyricsResultItem(String label, boolean selected, Runnable action) {
        TextView item = createAudioSheetText(label, 15, false);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(ResUtil.dp2px(14), 0, ResUtil.dp2px(14), 0);
        item.setSingleLine(false);
        item.setMaxLines(2);
        item.setLineSpacing(ResUtil.dp2px(2), 1.0f);
        item.setTextColor(selected ? SHEET_TEXT_PRIMARY : SHEET_TEXT_SECONDARY);
        item.setBackground(lyricsResultItemBackground(selected));
        setAudioSheetFocusable(item);
        item.setOnClickListener(v -> action.run());
        return item;
    }

private LinearLayout.LayoutParams lyricsResultItemParams(boolean first) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(58));
        params.topMargin = ResUtil.dp2px(first ? 8 : 6);
        return params;
    }

private TextView createKaraokeTrackResultItem(String label, Runnable action) {
        TextView item = createAudioSheetText(label, 14, false);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(ResUtil.dp2px(14), 0, ResUtil.dp2px(14), 0);
        item.setSingleLine(false);
        item.setMaxLines(3);
        item.setLineSpacing(ResUtil.dp2px(2), 1.0f);
        item.setTextColor(Color.WHITE);
        item.setBackground(lyricsResultItemBackground(false));
        item.setOnClickListener(v -> action.run());
        return item;
    }

private Drawable lyricsResultItemBackground(boolean selected) {
        return audioSheetSelectableBackground(selected ? SHEET_CONTROL_BG_SELECTED : SHEET_CONTROL_BG_SUBTLE, selected ? SHEET_CONTROL_STROKE_SELECTED : SHEET_CONTROL_STROKE, SHEET_CONTROL_BG_SELECTED, SHEET_CONTROL_STROKE_SELECTED, SHEET_BUTTON_RADIUS_DP);
    }

private boolean showInlineLyrics() {
        if (TextUtils.isEmpty(mInlineLyrics) || !LyricsController.hasTimedLyrics(mInlineLyrics)) return false;
        Episode episode = getPlaybackEpisode();
        String title = getAudioStageTitle();
        String artist = getAudioStageArtist(title);
        String signature = getHistoryKey() + "|" + audioQueueEpisodeKey(episode);
        return mLyrics.setInlineLyrics(signature, title, artist, mInlineLyrics, player().getDuration(), player().getPosition());
    }

private boolean isMusicLike() {
        String flag = mFlagAdapter == null || mFlagAdapter.getItemCount() == 0 ? "" : getFlag().getShow();
        Site site = getSite();
        String text = (getKey() + " " + (site == null ? "" : site.getKey()) + " " + (site == null ? "" : site.getName()) + " " + flag + " " + getName());
        return LyricsController.isMusicLikeText(text);
    }

private String getLyricsArtist(String title) {
        return getArtistFromEpisode(title, getEpisode().getName());
    }

private String getArtistFromEpisode(String title, String episode) {
        String name = Objects.toString(title, "").trim();
        String value = Objects.toString(episode, "").trim();
        if (name.isEmpty() || value.isEmpty() || TextUtils.equals(name, value)) return "";
        for (String separator : new String[]{" - ", " – ", " — ", "-"}) {
            if (value.startsWith(name + separator) && value.length() > name.length() + separator.length()) {
                return value.substring(name.length() + separator.length()).trim();
            }
            if (value.endsWith(separator + name) && value.length() > name.length() + separator.length()) {
                return value.substring(0, value.length() - name.length() - separator.length()).trim();
            }
        }
        return value;
    }

private long resolveInitialPlaybackPosition() {
        if (mHistory == null) return C.TIME_UNSET;
        if (mHistory.isNearEnding()) {
            SpiderDebug.log("video-flow", "reset near-end history position=%d duration=%d key=%s", mHistory.getPosition(), mHistory.getDuration(), getHistoryKey());
            mHistory.resetPlaybackPosition();
            syncHistory();
        }
        long position = Math.max(mHistory.getOpening(), mHistory.getPosition());
        return position > 0 ? position : C.TIME_UNSET;
    }

private boolean hasNextEpisode() {
        Episode item = getAdjacentEpisode(true);
        return item != null && !item.isSelected();
    }

public void onEpisodeColumn(int column) {
        PlayerSetting.putEpisodeColumn(column);
        refreshEpisodeTitles();
    }

public void onCompactEpisodeTitleChanged() {
        refreshEpisodeTitles();
    }

public void onParse(Parse item) {
        onItemClick(item);
    }

public void onLutPanel() {
        onLut();
    }

public void onTrackPanel(int type) {
        onTrack(type);
    }

public void onTitlePanel() {
        onTitle();
    }

public void onDanmakuPanel() {
        onDanmaku();
    }

@Override
public void onDisplayChanged() {
        if (mOsd == null) return;
        mOsd.setDiagnosticsVisible(PlayerSetting.isOsdDiagnostics());
        setPlayParamsState();
        mOsd.start();
    }

public void onKaraokeModeChanged() {
        mBinding.control.action.karaoke.setSelected(false);
        mBinding.audioKaraokeAction.setSelected(false);
        updateAudioStageText();
        if (PlayerSetting.isKaraokeMode()) {
            mKaraokeResultShown = false;
            refreshLyrics();
        } else if (mKaraoke != null) {
            mKaraoke.clear();
        }
    }

@Override
    public void onImmersiveAudioModeChanged() {
        boolean enabled = PlayerSetting.isImmersiveAudioMode();
        mImmersiveAudioRequested = enabled;
        PlayerSetting.putImmersiveAudioPlayback(enabled ? getHistoryKey() : "");
        if (enabled) {
            ensureImmersiveAudioControllers();
            refreshLyrics();
        } else {
            setAudioStageVisible(false);
            if (service() != null && player().haveTrack(C.TRACK_TYPE_VIDEO)) player().restoreVideoTrack();
        }
        updateImmersiveAudioAction();
    }

private boolean dispatchAudioStageKey(KeyEvent event) {
        if (!isAudioStageNavigationKey(event)) return false;
        View focus = getCurrentFocus();
        if (KeyUtil.isActionDown(event) && focus != null && isChildOf(mBinding.audioStage, focus)) showAudioStageFocusHighlight(focus);
        if (KeyUtil.isEnterKey(event)) {
            if (focus != null && isChildOf(mBinding.audioStage, focus) && focus.isEnabled() && focus.isClickable()) {
                if (KeyUtil.isActionUp(event)) focus.performClick();
                return true;
            }
            return false;
        }
        if (dispatchAudioSeekKey(focus, event)) return true;
        if (!KeyUtil.isActionDown(event)) return true;
        if (focus == null || !isChildOf(mBinding.audioStage, focus) || focus == mBinding.audioStage || focus == mBinding.video) return focusAudioStageDefault();
        moveAudioStageFocus(focus, event);
        return true;
    }

private boolean dispatchAudioSeekKey(View focus, KeyEvent event) {
        if (focus == null || !isChildOf(mBinding.audioSeek, focus)) return false;
        if (!KeyUtil.isLeftKey(event) && !KeyUtil.isRightKey(event)) return false;
        if (KeyUtil.isActionUp(event)) {
            finishAudioSeekPreview();
            return true;
        }
        if (!KeyUtil.isActionDown(event)) return true;
        previewAudioSeek(KeyUtil.isRightKey(event) ? 1 : -1, event.getRepeatCount());
        return true;
    }

private void previewAudioSeek(int direction, int repeatCount) {
        if (service() == null || player().isEmpty()) return;
        if (mAudioSeekPreviewDirection != direction) {
            mAudioSeekPreviewOffset = 0;
            mAudioSeekPreviewRepeat = 0;
            mAudioSeekPreviewDirection = direction;
        }
        mAudioSeekPreviewing = true;
        mAudioSeekPreviewRepeat = Math.max(mAudioSeekPreviewRepeat + 1, repeatCount + 1);
        long current = player().getPosition();
        long duration = Math.max(0, player().getDuration());
        long next = current + mAudioSeekPreviewOffset + direction * getAudioSeekStep(mAudioSeekPreviewRepeat);
        long target = duration > 0 ? Math.min(Math.max(0, next), duration) : Math.max(0, next);
        mAudioSeekPreviewOffset = target - current;
        mBinding.audioSeek.previewSeekPosition(target);
        onSeeking(mAudioSeekPreviewOffset);
    }

private long getAudioSeekStep(int repeat) {
        if (repeat <= 2) return AUDIO_SEEK_STEP_FINE_MS;
        if (repeat <= 6) return AUDIO_SEEK_STEP_NORMAL_MS;
        if (repeat <= 12) return AUDIO_SEEK_STEP_FAST_MS;
        return AUDIO_SEEK_STEP_MAX_MS;
    }

private void finishAudioSeekPreview() {
        if (!mAudioSeekPreviewing) return;
        long offset = mAudioSeekPreviewOffset;
        long current = service() == null || player().isEmpty() ? 0 : player().getPosition();
        long duration = service() == null || player().isEmpty() ? 0 : Math.max(0, player().getDuration());
        long target = duration > 0 ? Math.min(Math.max(0, current + offset), duration) : Math.max(0, current + offset);
        mAudioSeekPreviewOffset = 0;
        mAudioSeekPreviewDirection = 0;
        mAudioSeekPreviewRepeat = 0;
        mAudioSeekPreviewing = false;
        if (offset != 0) onSeekEnd(offset);
        mBinding.audioSeek.commitSeekPreview(target);
    }

private boolean isAudioStageNavigationKey(KeyEvent event) {
        return KeyUtil.isEnterKey(event) || KeyUtil.isUpKey(event) || KeyUtil.isDownKey(event) || KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event);
    }

private boolean focusAudioStageDefault() {
        if (mBinding == null || !mAudioStageVisible) return false;
        if (mBinding.audioPlay.isEnabled() && mBinding.audioPlay.requestFocus()) {
            showAudioStageFocusHighlight(mBinding.audioPlay);
            return true;
        }
        return focusFirstChild(mBinding.audioStage);
    }

private boolean moveAudioStageFocus(View focus, KeyEvent event) {
        List<View> focusables = new ArrayList<>();
        collectAudioStageFocusables(mBinding.audioStage, focusables);
        View target = findAudioStageFocusTarget(focus, focusables, event);
        if (target == null || !target.requestFocus()) return false;
        showAudioStageFocusHighlight(target);
        return true;
    }

private void collectAudioStageFocusables(View view, List<View> focusables) {
        if (view == null || view.getVisibility() != View.VISIBLE || !view.isEnabled()) return;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) collectAudioStageFocusables(group.getChildAt(i), focusables);
            return;
        }
        if (view.isFocusable()) focusables.add(view);
    }

private View findAudioStageFocusTarget(View focus, List<View> focusables, KeyEvent event) {
        Rect current = new Rect();
        if (focus == null || !focus.getGlobalVisibleRect(current)) return null;
        View target = null;
        long bestScore = Long.MAX_VALUE;
        for (View item : focusables) {
            if (item == focus) continue;
            Rect candidate = new Rect();
            if (!item.getGlobalVisibleRect(candidate) || !isLutQuickFocusCandidate(current, candidate, event)) continue;
            long score = scoreLutQuickFocusCandidate(current, candidate, event);
            if (score < bestScore) {
                bestScore = score;
                target = item;
            }
        }
        return target;
    }

public void onCasted() {
        cancelKeySeek();
        clearLyrics();
        clearKaraokeState();
        player().stop();
    }

public void onShare(CharSequence title) {
        PlayerHelper.share(this, player().getUrl(), player().getHeaders(), title);
        setRedirect(true);
    }

private void finishVideoPlaybackNow() {
        mViewModel.stopSearch();
        markPlaybackExiting();
        saveHistory(true);
        stopPlayback();
        if (isTaskRoot()) startActivity(HomeEntryActivity.intent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        super.onBackInvoked();
    }

public void finishVideoForCast() {
        finishVideoPlaybackNow();
    }

}
