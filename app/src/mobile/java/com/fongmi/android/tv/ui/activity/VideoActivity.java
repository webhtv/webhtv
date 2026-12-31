package com.fongmi.android.tv.ui.activity;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Layout;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.LinearLayoutCompat;
import androidx.core.widget.NestedScrollView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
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
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.ChangeBounds;
import androidx.transition.TransitionManager;
import androidx.viewbinding.ViewBinding;
import com.bumptech.glide.request.transition.Transition;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.ui.novel.NovelRouter;
import com.fongmi.android.tv.ui.audio.AudioMiniSession;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.AdBlockStatsStore;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.AdDetectionRequest;
import com.fongmi.android.tv.bean.AdDetectionResult;
import com.fongmi.android.tv.bean.AiConfig;
import com.fongmi.android.tv.bean.CastVideo;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.EpisodePositionCache;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.FlagPreferenceCache;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.helper.EpisodeSeasonSnapshot;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.bean.UserAdRule;
import com.fongmi.android.tv.bean.TmdbEpisode;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbSourcePayload;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.metadata.DetailMetadata;
import com.fongmi.android.tv.metadata.MetadataCommentsState;
import com.fongmi.android.tv.metadata.MetadataDetailContent;
import com.fongmi.android.tv.metadata.MetadataAccess;
import com.fongmi.android.tv.metadata.provider.TmdbMetadataProvider;
import com.fongmi.android.tv.ui.helper.DetailMetadataSession;
import com.fongmi.android.tv.databinding.ActivityVideoBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.download.DownloadService;
import com.fongmi.android.tv.event.CastEvent;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.following.Following;
import com.fongmi.android.tv.following.FollowingPlaybackBridge;
import com.fongmi.android.tv.following.FollowingScheduler;
import com.fongmi.android.tv.following.FollowingSettings;
import com.fongmi.android.tv.following.FollowingSource;
import com.fongmi.android.tv.impl.CustomTarget;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.playback.vod.VodArtworkState;
import com.fongmi.android.tv.playback.vod.VodPlaybackController;
import com.fongmi.android.tv.player.exo.NextEpisodePreload;
import com.fongmi.android.tv.playback.PlaybackEventCollector;
import com.fongmi.android.tv.playback.HistoryResumePayload;
import com.fongmi.android.tv.playback.origin.OriginHistoryPlayback;
import com.fongmi.android.tv.playback.PlaybackOrientation;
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
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.lut.LutPreset;
import com.fongmi.android.tv.player.lut.LutSetting;
import com.fongmi.android.tv.player.lut.LutStore;
import com.fongmi.android.tv.service.AiAdDetectionService;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.service.PersonalRecommendationService;
import com.fongmi.android.tv.service.IntroSkipService;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerButtonSetting;
import com.fongmi.android.tv.setting.MultiThreadProxySetting;
import com.fongmi.android.tv.setting.PlaybackExperimentSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.FlagSwitchPlaybackPolicy;
import com.fongmi.android.tv.ui.helper.DetailLineFolder;
import com.fongmi.android.tv.ui.dialog.PlayerKernelDialog;
import com.fongmi.android.tv.ui.dialog.PlaybackSettingDialog;
import com.fongmi.android.tv.ui.dialog.PlaybackSpeedDialog;
import com.fongmi.android.tv.ui.dialog.PlayerSheetLayout;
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
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.EpisodeGroupAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.fongmi.android.tv.ui.adapter.RelateAdapter;
import com.fongmi.android.tv.ui.dialog.RelateGridDialog;
import com.fongmi.android.tv.ui.adapter.ParseAdapter;
import com.fongmi.android.tv.ui.adapter.QualityAdapter;
import com.fongmi.android.tv.ui.adapter.QuickAdapter;
import com.fongmi.android.tv.ui.adapter.TmdbRecommendationAdapter;
import com.fongmi.android.tv.ui.audio.AudioPlaybackResolver;
import com.fongmi.android.tv.ui.base.ViewType;
import com.fongmi.android.tv.ui.custom.CustomKeyDown;
import com.fongmi.android.tv.ui.custom.SeekPreviewStrip;
import com.fongmi.android.tv.ui.custom.CustomMovement;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.fongmi.android.tv.ui.custom.PlayerOsdController;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.ui.dialog.AdRuleEditDialog;
import com.fongmi.android.tv.ui.dialog.CastDialog;
import com.fongmi.android.tv.ui.dialog.CodecCapabilityDialog;
import com.fongmi.android.tv.ui.dialog.ControlDialog;
import com.fongmi.android.tv.ui.dialog.DanmakuDialog;
import com.fongmi.android.tv.ui.dialog.EpisodeGridDialog;
import com.fongmi.android.tv.ui.dialog.EpisodeListDialog;
import com.fongmi.android.tv.ui.dialog.InfoDialog;
import com.fongmi.android.tv.ui.dialog.LutPanelDialog;
import com.fongmi.android.tv.ui.dialog.MultiThreadProxyDialog;
import com.fongmi.android.tv.ui.dialog.QuickSearchDialog;
import com.fongmi.android.tv.ui.dialog.ReceiveDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleSearchDialog;
import com.fongmi.android.tv.ui.dialog.TmdbSearchDialog;
import com.fongmi.android.tv.ui.dialog.TitleDialog;
import com.fongmi.android.tv.ui.dialog.TrackDialog;
import com.fongmi.android.tv.ui.dialog.VideoContentDialog;
import com.fongmi.android.tv.ui.helper.DetailThemeVisibility;
import com.fongmi.android.tv.ui.helper.EpisodeDisplayPolicy;
import com.fongmi.android.tv.ui.helper.EpisodeCardImagePolicy;
import com.fongmi.android.tv.ui.helper.EpisodeSeasonPolicy;
import com.fongmi.android.tv.ui.helper.SourceEpisodeSeasonCache;
import com.fongmi.android.tv.ui.helper.EpisodeRangePolicy;
import com.fongmi.android.tv.ui.helper.PlayerControlFocusHelper;
import com.fongmi.android.tv.ui.helper.TmdbMatchPolicy;
import com.fongmi.android.tv.ui.helper.TmdbNavigation;
import com.fongmi.android.tv.ui.helper.TmdbBundle;
import com.fongmi.android.tv.ui.helper.TmdbSourceAdapter;
import com.fongmi.android.tv.ui.helper.TmdbSourceAvailability;
import com.fongmi.android.tv.ui.helper.TmdbSourcePayloadParser;
import com.fongmi.android.tv.ui.helper.VodEventGuard;
import com.fongmi.android.tv.ui.player.VodPlayerChrome;
import com.fongmi.android.tv.ui.player.VodPlayerUiController;
import com.fongmi.android.tv.ui.player.VodPlayerUiHost;
import com.fongmi.android.tv.ui.player.ShortDramaQueueCoordinator;
import com.fongmi.android.tv.utils.ActivityLaunch;
import com.fongmi.android.tv.utils.AudioUtil;
import com.fongmi.android.tv.utils.BatteryUtil;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.EpisodeHistoryTitleResolver;
import com.fongmi.android.tv.utils.EpisodeTitleFormatter;
import com.fongmi.android.tv.utils.Formatters;
import com.fongmi.android.tv.utils.PictureUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.PiP;
import com.fongmi.android.tv.utils.PushParser;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Sniffer;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.Timer;
import com.fongmi.android.tv.utils.TmdbDetailCache;
import com.fongmi.android.tv.utils.Traffic;
import com.fongmi.android.tv.utils.TorrentUrl;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.utils.VodDetailCache;
import com.github.catvod.crawler.SpiderDebug;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.gson.JsonObject;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import java.io.File;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import android.animation.ObjectAnimator;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.text.InputType;
import android.view.Window;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import androidx.appcompat.app.AlertDialog;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.graphics.Insets;
import androidx.palette.graphics.Palette;
import com.fongmi.android.tv.player.karaoke.KaraokeController;
import com.fongmi.android.tv.player.karaoke.KaraokePitchTrackGenerator;
import com.fongmi.android.tv.player.karaoke.KaraokeResult;
import com.fongmi.android.tv.player.karaoke.KaraokeTrackRepository;
import com.fongmi.android.tv.player.lyrics.AudioPlaylistStore;
import com.fongmi.android.tv.player.lyrics.LyricsController;
import com.fongmi.android.tv.player.lyrics.LyricsLine;
import com.fongmi.android.tv.player.lyrics.LyricsRepository;
import com.fongmi.android.tv.player.lyrics.LyricsRequest;
import com.fongmi.android.tv.player.lyrics.LyricsResult;
import com.fongmi.android.tv.player.mpv.MpvConfigStore;
import com.fongmi.android.tv.setting.LyricsSetting;
import com.fongmi.android.tv.ui.custom.AudioPlayerBackgroundDrawable;
import com.fongmi.android.tv.ui.custom.KaraokeResultView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

public class VideoActivity extends PlaybackActivity implements com.fongmi.android.tv.plugin.hiker.HikerPlay.Refresher, AudioMiniSession.Owner, Clock.Callback, CustomKeyDown.Listener, TrackDialog.Listener, ControlDialog.Listener, DanmakuDialog.Host, FlagAdapter.OnClickListener, EpisodeAdapter.OnClickListener, EpisodeGroupAdapter.OnClickListener, QualityAdapter.OnClickListener, QuickAdapter.OnClickListener, ParseAdapter.OnClickListener, CastDialog.Listener, InfoDialog.Listener, SubtitlePlaybackSession.Host, com.fongmi.android.tv.ui.novel.NovelReaderHost, com.fongmi.android.tv.plugin.PluginSurface.ImmersiveAware {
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
    private static final String STATE_KARAOKE_RESULT = "karaoke_result";
    private static final String STATE_KARAOKE_RESULT_ACTION = "karaoke_result_action";
    private static final int KARAOKE_RESULT_ACTION_NONE = 0;
    private static final int KARAOKE_RESULT_ACTION_NEXT = 1;
    private static final int KARAOKE_RESULT_ACTION_NEXT_SILENT = 2;
    private static final int KARAOKE_RESULT_ACTION_FINISH = 3;
    private static final int KARAOKE_RESULT_ACTION_SYSTEM_BACK = 4;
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

private LyricsController mLyrics;
private KaraokeController mKaraoke;
private boolean mAudioStageVisible;
    private boolean mAudioMiniMode;
    private boolean mAudioMiniExpanding;
private boolean mAudioLightEffectAnimated;
private boolean mKaraokeResultShown;
private int mKaraokeResultAction;
private KaraokeResult mPendingKaraokeResult;
private AlertDialog mKaraokeResultDialog;
private boolean mSuppressKaraokeResultAction;
private boolean mRestoringConfigurationPlayback;
private boolean mProgrammaticFlagSwitch;
private boolean mDeferFlagSwitchPlayback;
private boolean mSkipKaraokeTrackAutoLoad;
private BottomSheetDialog mLyricsResultDialog;
private BottomSheetDialog mAudioQueueDialog;
private BottomSheetDialog mKaraokePitchDialog;
private ProgressBar mKaraokePitchProgress;
private TextView mKaraokePitchMessage;
private Future<?> mKaraokePitchFuture;
private AtomicBoolean mKaraokePitchCancel;
private ObjectAnimator mAudioCoverAnimator;
private LinearLayout mLyricsResultList;
private RecyclerView mAudioQueueList;
private AudioQueueAdapter mAudioQueueAdapter;
private LinearLayout mAudioQueueSearchList;
private TextView mAudioQueueStatus;
private List<LyricsResult> mLyricsSearchResults;
private String mLyricsSearchKeyword;
private String mLyricsLastSearchSignature;
private String mLyricsLastSearchKeyword;
private String mLyricsSelectedResultKey;
private String mDetailLyrics;
private String mInlineLyrics;
private long mLyricsLoopLastPlayerPosition = C.TIME_UNSET;
private boolean mLyricsLoopLastPlaying;
private String mPlaybackEpisodeKey;
private String mPlaybackFlagKey = "";
private int runtimeDetailMode = Setting.getDetailOpenMode();
private boolean runtimeSourceOnly;
private boolean runtimeHasSourceBundle;
private String mArtworkRequestUrl;
private String mArtworkRequestOwner;
private Vod mPendingDetailVod;
private java.util.ArrayList<String> episodeTitleValues;
private boolean episodeTitleValuesReady;
private java.util.Map<Integer, String> episodeTitles;
private boolean episodeTitlesReady;
private Result mPendingPlayerResult;
private int playerContentGeneration;
private int playerContentRequestId;
private String playerContentKey = "";
private String playerContentFlag = "";
private String playerContentEpisode = "";
/**
 * 当前这一次取流请求是否还没回来。
 *
 * <p>用途只有一个：同一目标（key + 线路 + 集地址完全相同）已经在解析时，不要再取消它重发一次。
 * 规则脚本慢的时候一次解析要十几二十秒，任何一次「再来一遍」都会把在途请求作废，结果永远落不到
 * 播放器，表现就是「一直转圈、时长 0、点播放没反应」。
 */
private boolean playerContentPending;
private long playerContentStartedAt;
/** 同一目标复用的时间窗：超过就当作上一次已经死了，允许重新发起。 */
private static final long SAME_TARGET_REUSE_WINDOW_MS = 120_000L;
    private Result mAppliedPlayerResult;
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
private long mInitialPlaybackPosition = C.TIME_UNSET;
private AudioPlaybackResolver.Resolved mImmersiveAudioResolved;
private int mAudioArtworkColor = Color.rgb(55, 45, 68);
private final Map<String, String> mAudioQueueFlags = new HashMap<>();
private final Map<String, String> mAudioQueueTitles = new HashMap<>();
private final Map<String, String> mAudioQueueArtists = new HashMap<>();
private final Map<String, String> mAudioQueuePics = new HashMap<>();
private final Map<String, String> mAudioQueueLyrics = new HashMap<>();
private int mStatusBarInset;
private int mNavigationRightInset;
private int mLyricsSearchSeq;
private int mAudioQueueSearchSeq;
private int mAudioPlaylistCurrentIndex = -1;
private int mAudioBackgroundRandomNonce;

    private static final int SHORT_DRAMA_SCALE = 4;
    private static final int SHORT_DRAMA_EDGE_MARGIN_DP = 12;
    private static final int FUSION_PLAYER_TOP_MARGIN_DP = 72;
    private static final int FUSION_PLAYER_SIDE_MARGIN_DP = 16;
    private static final int FUSION_PLAYER_HEIGHT_DP = 252;
    private static final int FUSION_PLAYER_BOTTOM_GAP_DP = 14;
    private static final int EPISODE_CARD_HEIGHT_DP = 190;
    private static final int EPISODE_CARD_VERTICAL_MARGIN_DP = 12;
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
    private static final String EXTRA_TMDB_DETAIL_THEME = "tmdb_detail_theme";
    private static final String EXTRA_IMMERSIVE_AUDIO_CACHE_KEY = "immersive_audio_cache_key";
    private static final String EXTRA_SEARCH_KEYWORD = "search_keyword";
    private static final java.util.concurrent.ConcurrentHashMap<String, AudioPlaybackResolver.Resolved> IMMERSIVE_AUDIO_LAUNCHES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int TMDB_TABLET_PLAYER_MIN_WIDTH_DP = 440;
    private static final int TMDB_TABLET_PLAYER_MAX_WIDTH_DP = 640;
    private static final int TMDB_TABLET_PLAYER_SIDE_MARGIN_DP = 24;
    private static final int TMDB_TABLET_PLAYER_GUTTER_DP = 16;
    private static final int TMDB_TABLET_PLAYER_TOP_MARGIN_DP = 16;
    private static final int TMDB_TABLET_SUMMARY_MIN_WIDTH_DP = 280;
    private static final int TMDB_DETAIL_LOAD_TIMEOUT = 15000;
    private static final int TMDB_CACHED_DETAIL_APPLY_DELAY_MS = 16;

    private static final String SIZE_TAG = "MPV_SIZE";

    private ActivityVideoBinding mBinding;
    private ViewGroup.LayoutParams mFrameParams;
    private int mFrameHeight;
    private Observer<Result> mObserveDetail;
    private Observer<Result> mObservePlayer;
    private Observer<Result> mObserveSearch;
    private EpisodeAdapter mEpisodeAdapter;
    private EpisodeGroupAdapter mEpisodeGroupAdapter;
    private SpaceItemDecoration mEpisodeDecoration;
    private QualityAdapter mQualityAdapter;
    private QuickAdapter mQuickAdapter;
    private QuickSearchDialog mQuickSearchDialog;
    private String mQuickSearchKeyword;
    private ParseAdapter mParseAdapter;
    private TmdbRecommendationAdapter mPersonalTmdbRecommendationAdapter;
    private TmdbRecommendationAdapter mPersonalDoubanRecommendationAdapter;
    private TmdbRecommendationAdapter mPersonalAiRecommendationAdapter;
    private PersonalRecommendationService.RecommendationPage mNativePersonalTmdbPage;
    private PersonalRecommendationService.RecommendationPage mNativePersonalDoubanPage;
    private PersonalRecommendationService.RecommendationPage mNativePersonalAiPage;
    private boolean mPendingExplicitEpisodeHistoryMatch;
    private String mDetailYear;
    private String mDetailArea;
    private String mDetailTypeName;
    private final VodArtworkState mPlaybackArtwork = new VodArtworkState();
    private Map<String, View> mActionButtons;
    private MaterialButton mTmdbDownloadAction;
    private final List<View> mCustomActionViews = new ArrayList<>();
    private HorizontalScrollView mCustomLeftButtons;
    private HorizontalScrollView mCustomRightButtons;
    private HorizontalScrollView mCustomPortraitButtons;
    private LinearLayout mCustomLeftButtonRow;
    private LinearLayout mCustomRightButtonRow;
    private LinearLayout mCustomPortraitButtonRow;
    private SiteViewModel mViewModel;
    private FlagAdapter mFlagAdapter;
    private RelateAdapter mRelateAdapter;
    private VodPlayerUiController mPlayerUi;
    private PlayerOsdController mOsd;
    private final IntroSkipPlayback mIntroSkipPlayback = new IntroSkipPlayback();
    private final SubtitlePlaybackSession subtitlePlaybackSession = new SubtitlePlaybackSession(this);
    private androidx.appcompat.app.AlertDialog mIntroSkipConfirmDialog;
    private ValueAnimator mAnimator;
    private CustomKeyDown mKeyDown;
    /** 横滑快进/快退时的缩略图预览层（与电视端同一实现）。 */
    private SeekPreviewStrip mSeekPreview;
    private long mSeekPreviewBase;
    private long mSeekPreviewOffset;
    private boolean mSeekPreviewPending;
    /** 同上（电视端）：一排图只对应一次按住，松手即结束；下一段要重新取起点。 */
    private boolean mSeekPreviewSessionStarted;
    private java.util.Map<String, String> mSeekPreviewHeaders;
    private final android.os.Handler mSeekPreviewHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable mSeekPreviewShow = this::showPendingSeekPreview;
    private View mNightModeOverlay;
    private int mNightModeLevel = PlayerSetting.NIGHT_MODE_OFF;
    private List<String> mBroken;
    private final String mDanmakuOwnerTag = "auto-danmaku-" + java.util.UUID.randomUUID();
    private AutoDanmakuToken mAutoDanmaku;
    private DanmakuApi.OwnedSearch mAutoDanmakuCall;
    private AutoDanmakuToken mDecodeRestoreToken;
    private Object mDecodeRestoreOwner;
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
        mDecodeRestoreToken = null;
        mDecodeRestoreOwner = null;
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
                refreshDanmakuControls();
            }
        });
    }

    private void finishDecodeRestore(Object owner, boolean restoreCurrent) {
        if (mDecodeRestoreOwner != owner) return;
        AutoDanmakuToken pending = mDecodeRestoreToken;
        mDecodeRestoreOwner = null;
        mDecodeRestoreToken = null;
        if (restoreCurrent && mAutoDanmaku == null) mAutoDanmaku = pending;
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
        mPendingPlayerResult = null;
        // 新一次起播/换线：首帧标志必须归零，否则上一轮的画面会替这一轮收圈。
        playbackFirstFrameRendered = false;
        String previousTrace = player() == null ? null : player().getPlaybackTraceId();
        super.startPlayer(key, result, useParse, timeout, metadata, startPositionMs);
        if (player() != null && !TextUtils.equals(previousTrace, player().getPlaybackTraceId())) updateAudioMiniPlayer();
    }
    private History mHistory;
    private OriginHistoryPlayback mOrigin;
    private boolean mOriginFallbackPending;
    private History mOriginFallbackHistory;
    private boolean fullscreen;
    /**
     * 本页当前的画中画状态。
     *
     * <p>两个写点，各有分工：{@code onPictureInPictureModeChanged} 用形参写（回调是唯一能保证
     * 事件顺序的地方），{@code initView} 用 {@code isInPictureInPictureMode()} 写初值——进程在
     * 画中画中被回收后恢复不会再走一次回调，字段停在 {@code false} 会把恢复中的小窗当全屏。
     *
     * <p><b>为什么消费侧读字段而不是现场问平台。</b>不是为了绕开回调时序（平台在派发前已写好
     * 该状态，回调里问也是新值），而是为了让"这一次形态变更"只有一个快照：判据在重算入口与
     * 发事件之间必须看到同一个值，现场再问一次就可能取到别的时点。
     */
    private boolean inPip;
    private boolean initAuto;
    private boolean autoMode;
    private boolean revealManualSearch;
    private boolean useParse;
    private boolean rotate;
    private boolean manualRotate;
    private boolean detailHealthRecorded;
    private boolean playHealthRecorded;
    private boolean mNativePersonalTmdbLoading;
    private boolean mNativePersonalDoubanLoading;
    private boolean mEpisodeGridMode = Setting.getTmdbEpisodeGridMode();
    private int playerKernelSwitchRequestId;
    private int decodeSwitchRequestId;
    /** 本次起播已经因为「音质档解不开」降了几档，见 {@link QualityLineFallback}。 */
    private int qualityDowngradeSteps;
    private int mPendingPlayerKernel = PlayerSetting.NONE;
    private boolean decodeSwitchRefreshing;
    private int deferredFullscreenOrientation = Configuration.ORIENTATION_UNDEFINED;
    private int mEpisodeSpanCount;
    private int mEpisodeBottomInset;
    private int mEpisodeMaxHeight = -1;
    private Runnable mR1;
    private Runnable mR2;
    private Runnable mR3;
    private Runnable mR4;
    private Runnable mSeekProgressFallback;
    private Runnable mSeekProgressCeiling;
    /** seek 窗口兜底已重挂的次数：起播续播跳转撞上「片源还没准备完」时，3 秒上限不该立刻收圈。 */
    private int mSeekProgressCeilingReArms;
    private boolean mSeekProgressPending;
    private boolean playbackFirstFrameRendered;
    private long mSeekProgressStartedAtMs;
    private long mSeekProgressTargetMs = C.TIME_UNSET;
    private boolean mSeekProgressForward = true;
    private long mSeekProgressSuppressedUntilMs;
    private Runnable mTmdbDetailTimeout;
    private Clock mClock;
    private MpvPlayer mDiscMenuPlayer;
    private MpvPlayer mCustomButtonPlayer;
    private final Runnable mCustomButtonStateListener = this::updateCustomButtonStates;
    private final Runnable mDiscMenuStateListener = this::updateDiscMenuTools;
    private PiP mPiP;
    private String mContextWallUrl;
    private String mContextWallLockedUrl;
    private String playHealthKey;
    private long detailStartTime;
    private int followingUiGeneration;
    private boolean followingActionPending;
    private long playerStartTime;
    private com.fongmi.android.tv.ui.custom.PictureView mPictureView;
    // 漫画交出去之后小窗显示的是「作品封面」，点它要回到阅读器：留住抬起阅读器所需的上下文。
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
    private boolean shortDramaSession;
    /** setQualityVisible 最近一次的结论，供短剧 dock 图标复用，避免两个真值来源。 */

    // TMDB 模式相关字段
    private com.fongmi.android.tv.ui.helper.TmdbUIAdapter mTmdbUIAdapter;
    private com.fongmi.android.tv.ui.custom.TmdbHeaderView mTmdbHeaderView;
    private Vod mVod;
    private String mSourceVodName = "";
    private final SourceEpisodeSeasonCache mSourceEpisodeSeasonCache = new SourceEpisodeSeasonCache();
    private boolean mTmdbContentLoaded = false;
    private boolean mTmdbFallbackToNative = false;
    // TMDB 模式下先按站源原生字段上屏，等 TMDB 匹配结果回来再切成 TMDB 布局
    private boolean mNativePreviewShown = false;
    // 站源在 vod_actor / vod_director 里下发的 [a=cr:] 点击链接（人名 → JSON）
    private com.fongmi.android.tv.ui.helper.SourceClickLinks mSourceClickLinks = com.fongmi.android.tv.ui.helper.SourceClickLinks.empty();
    private boolean mTmdbControlsMoved = false;
    private boolean mTmdbAutoDialogShown = false;
    private boolean mFusionChromeApplied = false;
    private boolean mTmdbTabletLayoutApplied = false;
    private MaterialButton mFusionThemeButton;
    private com.google.android.material.textview.MaterialTextView mMetadataMatchButton;
    private MetadataDetailContent mMetadataContent = MetadataDetailContent.EMPTY;
    private MetadataCommentsState mMetadataCommentsState = MetadataCommentsState.INACTIVE;
    private com.fongmi.android.tv.ui.custom.TmdbHeaderView mMetadataContentHeader;
    private DetailMetadata mMetadataOverlay;
    private final List<Runnable> mMetadataRestore = new ArrayList<>();
    private DetailMetadataSession mMetadataSession;
    private DetailMetadata mRawDetailMetadata = DetailMetadata.EMPTY;
    private View mFusionPlayerBottomSpacer;
    private int mTmdbDialogGeneration;
    private com.fongmi.android.tv.service.AiEpisodeSeasonService mAiSeasonService;
    private AlertDialog mAiSeasonLoadingDialog;
    private TmdbItem mPendingTmdbSeasonChoice;
    private int mPersonalRecommendationGeneration;
private final Task.Scope mPersonalRecommendationTasks = new Task.Scope(Task.recommendationExecutor());
    private int mAdFeedbackGeneration;
    private final List<TmdbMovedView> mTmdbMovedViews = new ArrayList<>();
    private boolean pendingLutImport;
    private boolean skipPausePiP;
    private RelativeLayout.LayoutParams mDefaultFrameParams;

    private final ActivityResultLauncher<Intent> mLutDir = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) return;
        LutStore.setUserDir(result.getData().getData(), result.getData().getFlags());
        Notify.show(R.string.lut_directory_selected);
        if (hasLutQuick()) mBinding.lutQuick.refreshList();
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
                    if (isFullscreen() && hasLutQuick()) mBinding.lutQuick.selectImported(preset, player(), mBinding.exo, this::onLutChanged);
                    else onLutSelected(preset);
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
     * 点名「下一次打开这条视频直接全屏」。用 key+id 绑定目标，而不是一个全局布尔：
     * 历史/收藏点击可能被路由到 TMDB 详情、搜索页或阅读器，布尔标记会滞留下来，
     * 把之后随便打开的一部片子顶成全屏；按条目绑定就不会误伤别的视频。
     */
    private static String sPendingFullscreenTarget;
    private static String sPendingFullscreenName;

    public static void requestFullscreenFor(String key, String id, String name) {
        sPendingFullscreenTarget = fullscreenTarget(key, id);
        // 源变更时续播会走「按片名全站搜索」，用户在结果里换源播放时 key/id 已经不同，
        // 额外记住片名，让这条续播链在换源后仍然直接全屏。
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
    protected Vod getReaderVod() {
        // 把当前正在播放的 Vod（含章节列表）交给阅读器路由，支持小说/漫画章节导航
        return mVod;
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
        start(activity, key, item.getId(), item.getName(), pic, null, true, (TmdbItem) null, wallPic, item.getContent(), searchKeyword, item.getPlayId());
    }

    public static void start(Activity activity, String key, Vod item, String mark) {
        start(activity, key, item.getId(), item.getName(), item.getPic(), item.getPlayId().isEmpty() ? mark : null, false, (TmdbItem) null, null, item.getContent(), "", item.getPlayId());
    }

    public static void collect(Activity activity, String key, String id, String name, String pic) {
        start(activity, key, id, name, pic, null, true);
    }

    public static void collect(Activity activity, String key, String id, String name, String pic, String wallPic) {
        start(activity, key, id, name, pic, null, true, (TmdbItem) null, wallPic);
    }

    /** 搜索结果进入详情：把用户输入的搜索关键词一路带到 TMDB 自动匹配。 */
    public static void collect(Activity activity, String key, String id, String name, String pic, String wallPic, String searchKeyword) {
        start(activity, key, id, name, pic, null, true, (TmdbItem) null, wallPic, null, searchKeyword);
    }

    private static boolean canOpenLegacyTmdbDetail(String key, String id) {
        if (TextUtils.isEmpty(key)) return false;
        if (SiteApi.PUSH.equals(key)) return TmdbSitePolicy.isEnabled(key, id);
        return !AudioUtil.isAudioSiteEnabled(key) && !isShortDramaSiteEnabled(key);
    }

    private static boolean isShortDramaSiteEnabled(String key) {
        Site site = VodConfig.get().getSite(key);
        return Setting.isShortDramaSiteEnabled(key, site == null ? "" : site.getName());
    }

    private static boolean shouldOpenLegacyTmdbDetail(String key, String id) {
        int mode = Setting.getDetailOpenMode();
        return canOpenLegacyTmdbDetail(key, id) && Setting.isTmdbDetailModeConfigured() && Setting.isStandaloneTmdbDetailMode(mode);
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
        intent.putExtra("collect", false);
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
        start(activity, key, id, name, pic, mark, false);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, String wallPic) {
        start(activity, key, id, name, pic, mark, false, (TmdbItem) null, wallPic);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, String wallPic, String content) {
        start(activity, key, id, name, pic, mark, false, wallPic, content);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect) {
        start(activity, key, id, name, pic, mark, collect, (TmdbItem) null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, String wallPic) {
        start(activity, key, id, name, pic, mark, collect, (TmdbItem) null, wallPic, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, String wallPic, String content) {
        start(activity, key, id, name, pic, mark, collect, (TmdbItem) null, wallPic, content);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem) {
        start(activity, key, id, name, pic, mark, collect, tmdbItem, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic) {
        start(activity, key, id, name, pic, mark, collect, tmdbItem, wallPic, null);
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content) {
        start(activity, key, id, name, pic, mark, collect, tmdbItem, wallPic, content, "");
    }

    public static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, String searchKeyword) {
        start(activity, key, id, name, pic, mark, collect, tmdbItem, wallPic, content, searchKeyword, null);
    }

    private static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, String wallPic, String content, String playId) {
        start(activity, key, id, name, pic, mark, collect, (TmdbItem) null, wallPic, content, "", playId);
    }

    private static void start(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, String searchKeyword, String playId) {
        ImgUtil.preload(activity, pic);
        if (Setting.isPlaybackArtworkWall() && !TextUtils.isEmpty(wallPic) && !TextUtils.equals(wallPic, pic)) ImgUtil.preload(activity, wallPic);
        if (dispatchToContentHandler(activity, key, id, name, pic, mark)) return;
        startSkippingDispatch(activity, key, id, name, pic, mark, collect, tmdbItem, wallPic, content, searchKeyword, playId);
    }

    /** 跳过 ContentDispatcher 的启动路径（供阅读器等 handler 判定内容不归自己管时回退）。 */
    public static void startSkippingDispatch(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content) {
        startSkippingDispatch(activity, key, id, name, pic, mark, collect, tmdbItem, wallPic, content, "", null);
    }

    public static void startSkippingDispatch(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, String searchKeyword) {
        startSkippingDispatch(activity, key, id, name, pic, mark, collect, tmdbItem, wallPic, content, searchKeyword, null);
    }

    private static void startSkippingDispatch(Activity activity, String key, String id, String name, String pic, String mark, boolean collect, com.fongmi.android.tv.bean.TmdbItem tmdbItem, String wallPic, String content, String searchKeyword, String playId) {
        if (tmdbItem == null && TextUtils.isEmpty(playId) && shouldOpenLegacyTmdbDetail(key, id)) {
            TmdbDetailActivity.start(activity, key, id, name, pic, mark, null, Setting.getDetailOpenMode(), searchKeyword);
            return;
        }
        Intent intent = new Intent(activity, VideoActivity.class);
        if (!TextUtils.isEmpty(searchKeyword)) intent.putExtra(EXTRA_SEARCH_KEYWORD, searchKeyword);
        intent.putExtra("tmdbMode", tmdbItem != null);
        intent.putExtra("tmdbItem", tmdbItem);
        intent.putExtra("collect", collect);
        intent.putExtra("mark", mark);
        intent.putExtra("playId", playId);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
        intent.putExtra("wallPic", wallPic);
        intent.putExtra("content", content);
        intent.putExtra("key", key);
        intent.putExtra("id", id);
        activity.startActivity(intent);
    }

    public static void startWithTmdb(Activity activity, String key, String id, String name, String pic, String mark, com.fongmi.android.tv.bean.TmdbItem tmdbItem) {
        start(activity, key, id, name, pic, mark, false, tmdbItem);
    }

    /** 追更页通过 flavor 专用入口调用；普通历史记录仍使用原有模式路由。 */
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
        if (shouldOpenLegacyTmdbDetail(item.getSiteKey(), item.getVodId())) {
            TmdbDetailActivity.startFromHistory(activity, item);
            return;
        }
        startDirect(activity, item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic(), item.getVodRemarks(),
                item.getVodFlag(), item.getVodRemarks(), item.getEpisodeUrl(), item);
    }

    public static void startFromResolvedHistory(Activity activity, History source, Vod target, Flag flag, Episode episode) {
        if (source == null || target == null || flag == null || episode == null) return;
        if (shouldOpenLegacyTmdbDetail(target.getSiteKey(), target.getId())) {
            TmdbDetailActivity.startFromResolvedHistory(activity, source, target, flag, episode);
            return;
        }
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("collect", false);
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
        intent.putExtra("mark", mark);
        intent.putExtra("name", vod.getName());
        intent.putExtra("pic", pic);
        intent.putExtra("key", resolved.getSiteKey());
        intent.putExtra("id", resolved.getVodId());
        intent.putExtra(EXTRA_IMMERSIVE_AUDIO_CACHE_KEY, cacheKey);
        putIntentPlaybackSelection(intent, resolved.getFlag().getFlag(), episode.getName(), episode.getUrl());
        activity.startActivity(intent);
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
        intent.putExtra(EXTRA_TMDB_DETAIL_THEME, Setting.getTmdbDetailTheme());
        intent.putExtra("tmdbItem", item);
        intent.putExtra("collect", false);
        intent.putExtra("mark", mark);
        intent.putExtra("name", name);
        intent.putExtra("pic", pic);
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

    private static boolean dispatchToContentHandler(Activity activity, String key, String id, String name, String pic, String mark) {
        return com.fongmi.android.tv.content.ContentDispatcher.dispatchSite(activity, key, id, name, pic, mark);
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

    private String getSearchKeyword() {
        return Objects.toString(getIntent().getStringExtra(EXTRA_SEARCH_KEYWORD), "");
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

    private boolean isResumeFromHistory() {
        return getIntent().getBooleanExtra(EXTRA_RESUME_FROM_HISTORY, false);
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

    private Site getSite() {
        if (isOriginSession()) return mOrigin.site();
        return VodConfig.get().getSite(getKey());
    }

    private Flag getFlag() {
        return mFlagAdapter == null || mFlagAdapter.isEmpty() ? null : mFlagAdapter.getActivated();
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
        if (flag != null) {
            List<Episode> items = flag.getEpisodes();
            Episode selected = null;
            for (Episode item : items) if (item.isSelected()) {
                selected = item;
                break;
            }
            if (selected != null && !TextUtils.isEmpty(selected.getUrl())) return selected;
            for (Episode item : items) if (!TextUtils.isEmpty(item.getUrl())) return item;
            if (selected != null) return selected;
            if (!items.isEmpty()) return items.get(0);
        }
        return mEpisodeAdapter == null || mEpisodeAdapter.isEmpty() ? null : mEpisodeAdapter.getActivated();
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

    private void applySourceOnlyActionVisibility() {
        refreshMetadataContent();
        if (mTmdbHeaderView == null || mTmdbHeaderView.getHeaderRoot() == null) return;
        View rematch = mTmdbHeaderView.getHeaderRoot().findViewById(R.id.tmdbRematch);
        boolean available = metadataEligible() && mMetadataSession != null && mMetadataSession.isBound();
        if (rematch != null) {
            rematch.setVisibility(available || !runtimeSourceOnly ? View.VISIBLE : View.GONE);
            rematch.setClickable(available || !runtimeSourceOnly);
            rematch.setContentDescription(getString(R.string.metadata_match_action));
        }
    }

    private boolean isTmdbSourceEnabled() {
        if (isTmdbMode()) return true;
        return Setting.isTmdbMode(runtimeDetailMode());
    }

    private boolean shouldUseTmdbEpisodeCards(List<Episode> items) {
        return EpisodeDisplayPolicy.shouldUseTmdbEpisodeCards(isTmdbSourceEnabled(), items);
    }

    private boolean hasTmdbDetailAdapter() {
        return isTmdbSourceEnabled() && mTmdbHeaderView != null && shouldLoadTmdbDetail();
    }

    private boolean shouldLoadTmdbDetail() {
        return mTmdbUIAdapter != null && (runtimeHasSourceBundle || !runtimeSourceOnly && mTmdbUIAdapter.isReady());
    }

    private boolean shouldUseTmdbDetailLayout() {
        return hasTmdbDetailAdapter() && !mTmdbFallbackToNative;
    }

    private boolean shouldUseTmdbBackdropSurface() {
        return !isRuntimeFusionMode() && (isRuntimeOriginalEnhancedMode() || shouldUseTmdbDetailLayout() && (runtimeDetailMode() == Setting.DETAIL_OPEN_ENHANCED || Setting.isTmdbNativeStyle()));
    }

    private com.fongmi.android.tv.bean.TmdbItem getTmdbItem() {
        return (com.fongmi.android.tv.bean.TmdbItem) getIntent().getSerializableExtra("tmdbItem");
    }

    /**
     * 跨源聚合必须携带完整 TMDB 身份（mediaType + tmdbId），避免电影与剧集数字 ID 相同时串进度。
     */
    private TmdbItem getHistoryTmdbItem() {
        if (!Setting.isHistoryAggregationEffective()) return null;
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        if (item == null) item = getTmdbItem();
        return item;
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
     * TMDB 匹配完成后把 tmdbId/mediaType 盖章到 History，供列表去重与跨源续播使用。
     *
     * @return 是否有字段被更新（需调用方持久化）
     */
    private boolean stampHistoryTmdbId() {
        if (mHistory == null || !Setting.isHistoryAggregationEffective()) return false;
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        if (item == null) item = getTmdbItem();
        if (item == null || item.getTmdbId() <= 0) return false;
        if (mHistory.getTmdbId() == item.getTmdbId() && TextUtils.equals(mHistory.getMediaType(), item.getMediaType())) return false;
        mHistory.setTmdbId(item.getTmdbId());
        mHistory.setMediaType(item.getMediaType());
        return true;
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
        return mEpisodeAdapter == null || mEpisodeAdapter.isEmpty() ? "" : getEpisodeTitle(getEpisode());
    }

    private String getEpisodeTitle(Episode episode) {
        return episode == null ? "" : EpisodeAdapter.getTitle(episode);
    }

    private CharSequence getPlaybackControlTitle() {
        return getPlaybackControlTitle(mEpisodeAdapter == null || mEpisodeAdapter.isEmpty() ? null : getEpisode());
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

    private boolean isAutoRotate() {
        return Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
    }

    private boolean isLand() {
        return mBinding.getRoot().getTag().equals("land");
    }

    private boolean isPort() {
        return mBinding.getRoot().getTag().equals("port");
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityVideoBinding.inflate(getLayoutInflater());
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

    @Override
    protected void onServiceConnected() {
        player().setDanmakuController(mBinding.exo.getDanmakuController());
        applyPendingPlayerKernel();
        // The history kernel can rebuild the service player before a PlaySpec
        // exists. In that window PlaybackActivity's ownership guard correctly
        // skips its rebuild callback, so refresh the direct progress source
        // after the pending kernel has been applied.
        getSeekView().setProgressPlayer(player().getPlayer());
        syncDesktopLyricsAudioContent();
        setPlayerKernel();
        setDecode();
        setLut();
        applyDeferredFullscreenOrientation();
        checkLand();
        if (mAudioMiniMode) AudioMiniSession.INSTANCE.show(this);
        if (consumePendingPlaybackResult()) return;
        if (consumeImmersiveAudioLaunch()) return;
        checkId();
    }

    @Override
    protected void onPlayerRebuilt() {
        // 引擎重建＝新引擎的第一次渲染，首帧标志必须重来，否则上一轮的首帧会替新引擎收圈。
        // 等待起点由播放器按当前片源记账（buildEngine 里已归零），宿主这边不用管。
        playbackFirstFrameRendered = false;
        // 换内核重建＝Exo 播单里的下一项没了：短剧队列必须作废，否则播完仍屏蔽 legacy 切集。
        if (mShortDramaQueueSessionActive || mShortDramaQueuedEpisode != null) invalidateShortDramaQueue("player-rebuild");
        setPlayerKernel();
        setDecode();
        setLut();
        refreshControlDialog();
    }

    private void refreshControlDialog() {
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment instanceof ControlDialog dialog) dialog.setPlayer();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        clearMetadataContent();
        if (mAudioMiniMode && (intent.getFlags() & Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0 && miniTrack() != null) {
            mAudioMiniExpanding = true;
            super.onNewIntent(intent);
            return;
        }
        mAudioMiniExpanding = mAudioMiniMode;
        invalidateShortDramaQueue("new-intent");
        String oldKey = getKey();
        String oldId = getId();
        super.onNewIntent(intent);
        String key = Objects.toString(intent.getStringExtra("key"), "");
        String id = Objects.toString(intent.getStringExtra("id"), "");
        if (TextUtils.isEmpty(id) || (id.equals(oldId) && TextUtils.equals(key, oldKey) && TextUtils.isEmpty(intent.getStringExtra("playId")) && getPlayId().isEmpty())) return;
        mPendingExplicitEpisodeHistoryMatch = false;
        invalidateVodRequests();
        resetMetadata();
        mBinding.swipeLayout.setRefreshing(true);
        saveHistory();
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
        if (TextUtils.isEmpty(intent.getStringExtra("playId"))) clearPlayId();
        if (TextUtils.isEmpty(intent.getStringExtra("mark"))) getIntent().removeExtra("mark");
        getIntent().putExtras(intent);
        // intent 换了，缓存的集数标题必须一起失效，否则新条目会沿用上一部的标题。
        invalidateEpisodeTitlesCache();
        resetPlaybackOwnership();
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mPendingDetailVod = null;
        mPendingPlayerResult = null;
        mAppliedPlayerResult = null;
        if (service() != null) {
            subtitlePlaybackSession.stop(this);
            player().reset();
            player().stop();
            player().clear();
        }
        if (mTmdbUIAdapter != null) mTmdbUIAdapter.beginDetailRequest();
        mSourceEpisodeSeasonCache.clear();
        mSourceVodName = "";
        // 换到新条目才重置会话形态；换源(getDetail)不走这里，见 isShortDramaSession()。
        // 此处 intent 已更新（上面 putExtras），故 isShortDramaSource() 读到的是新条目的站点：
        // 新条目不再是短剧时必须交还 enterShortDramaFullscreen 锁定的竖屏方向与全屏布局参数，
        // 否则长视频会卡在竖屏全屏且无法旋转。仍是短剧则保持形态，避免无谓的进出全屏抖动。
        if (shortDramaSession && !isShortDramaSource()) exitFullscreen();
        shortDramaSession = false;
        // 形态可能仍是短剧全屏（新条目也是短剧时上面不退出），所以按当前形态重算而不是一律清掉，
        // 否则新条目在到达 STATE_READY 之前会用长视频那套手势，侧边竖滑又变成调亮度。
        syncShortDramaGesture();
        setOrient();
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
        initializeRuntimeDetailMode();
        mTmdbDetailTimeout = this::showTmdbDetailFallback;
        super.initView(savedInstanceState);
        // 初始值必须来自平台真实状态：进程在画中画里被回收后重建时不会再走一次回调，
        // 字段留在默认 false 就会把恢复中的 PiP 短暂当成全屏。
        inPip = isInPictureInPictureMode();
        applyPlaybackOverlay();
        mRestoringConfigurationPlayback = savedInstanceState != null;
        mAudioMiniMode = savedInstanceState != null && savedInstanceState.getBoolean("audioMiniMode");
        ViewCompat.setOnApplyWindowInsetsListener(mBinding.getRoot(), (v, insets) -> setStatusBar(insets));
        mKeyDown = CustomKeyDown.create(this, mBinding.exo);
        setupSeekPreview();
        mFrameParams = mBinding.video.getLayoutParams();
        mFrameHeight = mFrameParams.height;
        if (mFrameParams instanceof RelativeLayout.LayoutParams params) mDefaultFrameParams = new RelativeLayout.LayoutParams(params);
        mBinding.swipeLayout.setEnabled(false);
        mObserveDetail = this::setDetail;
        mObservePlayer = this::setPlayer;
        mObserveSearch = this::setSearch;
        mBroken = new ArrayList<>();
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

        }, VodPlayerChrome.fromVideo(mBinding, null, 12f), this);
        mClock = mPlayerUi.clock();
        mOsd = mPlayerUi.osd();
        mPiP = mPlayerUi.pip();
        setupAudioStageOverlay();
        android.util.Log.d("VideoActivity", "Clock started in initView");
        mR1 = this::hideControl;
        mR2 = this::setTraffic;
        mR3 = this::setOrient;
        mR4 = this::showEmpty;
        mSeekProgressFallback = this::hideSeekProgressIfReady;
        mSeekProgressCeiling = this::onSeekProgressCeiling;
        setRecyclerView();
        setVideoView();
        setViewModel();
        initMetadataMatchAction();
        mMetadataSession = new DetailMetadataSession(this, this::applyMetadataOverlay);
        mMetadataSession.setContentRenderer(this::applyMetadataContent);
        mMetadataSession.setCommentsRenderer(this::applyMetadataComments);
        initTmdbMode();
        setShortDisplay();
        if (hasInitialPreview()) showInitialPreview();
        else mBinding.progressLayout.showProgress();
        setAnimator();
        initNightModeOverlay();
        // 短剧源不再一进页面就强制竖屏全屏：此时画面尺寸还没拿到，方向按「是不是短剧」判会把
        // 横屏短剧也转成竖屏。方向统一等到 STATE_READY 拿到画面比例后再定。
        if (hasPendingImmersiveAudioLaunch()) setAudioStageVisible(true);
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

    @Override
    @SuppressLint("ClickableViewAccessibility")
    protected void initEvent() {
        mBinding.webMode.setOnClickListener(v -> openSourcePage());
        mBinding.name.setOnClickListener(view -> onName());
        mBinding.more.setOnClickListener(view -> onMore());
        mBinding.shortDisplay.setOnClickListener(view -> onShortDisplay());
        if (mBinding.following != null) mBinding.following.setOnClickListener(view -> onFollowing());
        mBinding.search.setOnClickListener(view -> onSearch());
        mBinding.castAction.setOnClickListener(guarded(this::onCast));
        if (mBinding.downloadAction != null) mBinding.downloadAction.setOnClickListener(guarded(this::onDownload));
        mBinding.settingAction.setOnClickListener(view -> onSetting());
        mBinding.actor.setOnClickListener(view -> onActor());
        mBinding.content.setOnClickListener(view -> onContent());
        mBinding.episodeTitle.setOnClickListener(view -> showManualTmdbSeasonDialog());
        mBinding.reverse.setOnClickListener(view -> onReverse());
        if (mBinding.episodeFileName != null) mBinding.episodeFileName.setOnClickListener(view -> toggleEpisodeFileName());
        if (mBinding.episodeViewMode != null) mBinding.episodeViewMode.setOnClickListener(view -> toggleEpisodeViewMode());
        mBinding.director.setOnClickListener(view -> onDirector());
        mBinding.name.setOnLongClickListener(view -> onChange());
        mBinding.content.setOnLongClickListener(view -> onCopy());
        mBinding.control.back.setOnClickListener(view -> onBack());
        mBinding.control.cast.setOnClickListener(guarded(this::onCast));
        mBinding.control.info.setOnClickListener(guarded(this::onInfo));
        mBinding.control.keep.setOnClickListener(view -> onKeep());
        mBinding.control.nightMode.setOnClickListener(view -> toggleNightMode());
        mBinding.control.osdDiagnostics.setOnClickListener(view -> onOsdDiagnostics());
        mBinding.control.play.setOnClickListener(guarded(this::checkPlay));
        mBinding.control.next.setOnClickListener(view -> checkNext());
        mBinding.control.prev.setOnClickListener(view -> checkPrev());
        mBinding.control.setting.setOnClickListener(view -> onSetting());
        mBinding.control.action.setting.setOnClickListener(view -> onPlaybackSetting());
        mBinding.control.title.setOnLongClickListener(view -> onChange());
        mBinding.control.right.lock.setOnClickListener(view -> onLock());
        mBinding.control.right.rotate.setOnClickListener(view -> onRotate());
        mBinding.control.right.pip.setOnClickListener(guarded(this::onPiP));
        mBinding.control.fullscreen.setOnClickListener(guarded(this::onFullscreen));
        mBinding.control.action.text.setOnClickListener(guardedView(this::onTrack));
        mBinding.control.action.audio.setOnClickListener(guardedView(this::onTrack));
        mBinding.control.action.video.setOnClickListener(guardedView(this::onTrack));
        mBinding.control.action.scale.setOnClickListener(guarded(this::onScale));
        mBinding.control.action.actionQuality.setOnClickListener(guarded(this::onQuality));
        mBinding.control.action.lut.setOnClickListener(guarded(this::onLut));
        mBinding.control.action.karaoke.setOnClickListener(view -> onKaraokeMode());
        mBinding.control.action.speed.setOnClickListener(guarded(this::onSpeed));
        mBinding.control.action.reset.setOnClickListener(guarded(this::onReset));
        // 错误层的重试复用控制层同一条「重做本次播放」动作：onReset() 会按用户的「重置」
        // 设置决定从头重播还是重新拉流，所以不新写播放路径，也就不会与既有的自动换源
        // 产生第二套恢复逻辑。重试成功后的收尾由 showProgress() 负责隐藏错误层。
        mBinding.widget.errorRetry.setOnClickListener(guarded(this::onReset));
        mBinding.control.action.change2.setOnClickListener(view -> onChange());
        mBinding.control.action.title.setOnClickListener(guarded(this::onTitle));
        mBinding.control.action.discMenu.setOnClickListener(view -> {
            hideControl();
            openDiscMenu();
        });
        mBinding.control.action.discMenu.setOnLongClickListener(view -> {
            hideControl();
            showDiscMenuControls();
            return true;
        });
        mBinding.discTools.fullscreen.setOnClickListener(view -> onFullscreen());
        mBinding.control.action.player.setOnClickListener(guarded(this::onPlayerKernel));
        mBinding.control.action.player.setOnLongClickListener(view -> onChooseLong());
        mBinding.control.action.prev.setOnClickListener(view -> checkPrev());
        mBinding.control.action.next.setOnClickListener(view -> checkNext());
        mBinding.control.action.decode.setOnClickListener(guarded(this::onDecode));
        mBinding.control.action.playParams.setOnClickListener(guarded(this::onPlayParams));
        mBinding.control.action.multiThreadProxy.setOnClickListener(guarded(this::onMultiThreadProxy));
        mBinding.control.action.codecCapability.setOnClickListener(guarded(this::onCodecCapabilityPanel));
        mBinding.control.action.ending.setOnClickListener(guarded(this::onEnding));
        mBinding.control.action.repeat.setOnClickListener(guarded(this::onRepeat));
        mBinding.control.action.opening.setOnClickListener(guarded(this::onOpening));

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
        if (mBinding.audioStage != null) mBinding.audioStage.setOnClickListener(view -> { });

        mBinding.control.action.danmaku.setOnClickListener(guarded(this::onDanmaku));
        mBinding.control.action.adFeedback.setOnClickListener(view -> onAdFeedback());
        mBinding.control.action.episodes.setOnClickListener(view -> onEpisodes());
        mBinding.control.action.text.setOnLongClickListener(view -> onTextLong());
        mBinding.control.action.speed.setOnLongClickListener(view -> onSpeedLong());
        mBinding.control.action.reset.setOnLongClickListener(view -> onResetToggle());
        mBinding.control.action.ending.setOnLongClickListener(view -> onEndingReset());
        mBinding.control.action.opening.setOnLongClickListener(view -> onOpeningReset());
        // 控制层显示时会先于 video 容器接收事件，空白区域必须直接转发给手势检测器。
        mBinding.control.getRoot().setOnTouchListener(this::onPlayerControlTouch);
        mBinding.video.setOnTouchListener((view, event) ->
                (!isVisible(mBinding.control.getRoot()) && dispatchDiscMenuTouch(event))
                        || mKeyDown.onTouchEvent(event));
        mBinding.control.action.getRoot().setOnTouchListener(this::onActionTouch);
        mBinding.swipeLayout.setOnRefreshListener(this::onSwipeRefresh);
    }

private void setupSeekPreview() {
        if (mSeekPreview != null) return;
        mSeekPreview = new SeekPreviewStrip(this);
        mSeekPreview.setListener(new SeekPreviewStrip.Listener() {
            @Override
            public void onCommit(long positionMs) {
                SpiderDebug.log("playback", "preview-commit target=%d pos=%d canSeek=%b", positionMs,
                        player() == null ? -1 : player().getPosition(), canPreviewSeek());
                if (!canPreviewSeek()) return;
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
                logSeekVerify(positionMs);
                previewCommitTarget = positionMs;
                App.post(() -> retryPreviewCommitIfNeeded(positionMs), 900L);
            }

            @Override
            public void onDismiss() {
            }
        });
        mSeekPreview.setOnTouchListener((view, event) -> mSeekPreview.handleTouch(event));
        android.view.ViewGroup content = findViewById(android.R.id.content);
        if (content == null) return;
        android.widget.FrameLayout.LayoutParams params = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(mSeekPreview, params);
    }

    /**
     * 手机上也是「拖起来才出图」：位移超过一点距离或持续超过 450ms 才弹预览层，
     * 轻点屏幕不会闪一排缩略图。
     */
    private void driveSeekPreview(long offsetMs) {
        if (mSeekPreview == null) return;
        // 只在全屏下弹预览条：竖屏/半屏拖动条上不该盖一排图。
        if (!isFullscreen()) return;
        // 网络源不抽帧：保持原来的双箭头快进/快退，不弹预览条。
        if (!com.fongmi.android.tv.player.TrickplayStore.supports(player().getUrl())) return;
        // 上一排还在停留窗口里就开始新一次拖动：它记的是上一段的起点，先收掉重新定位。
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
        if (!canPreviewSeek()) return;
        mSeekPreview.begin(player().getDuration(), mSeekPreviewBase + mSeekPreviewOffset,(int) Math.signum(mSeekPreviewOffset),
                player().getUrl(), mSeekPreviewHeaders);
    }

    private boolean canPreviewSeek() {
        return service() != null && !isFinishing() && !isDestroyed() && !player().isEmpty();
    }

    private void cancelPendingSeekPreview() {
        mSeekPreviewHandler.removeCallbacks(mSeekPreviewShow);
        mSeekPreviewPending = false;
    }

        private WindowInsetsCompat setStatusBar(WindowInsetsCompat insets) {
        int top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
        Insets nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
        int bottom = nav.bottom;
        mStatusBarInset = top;
        mNavigationRightInset = nav.right;
        applyStatusBarSpacer();
        setEpisodeBottomInset(bottom);
        return insets;
    }

    private void setEpisodeBottomInset(int bottom) {
        mEpisodeBottomInset = bottom;
        int padding = ResUtil.dp2px(12);
        mBinding.episode.setPaddingRelative(mBinding.episode.getPaddingStart(), mBinding.episode.getPaddingTop(), mBinding.episode.getPaddingEnd(), padding);
        applyAudioStageInsets();
        mBinding.episode.post(this::updateEpisodeViewportHeight);
    }

    private void updateEpisodeViewportHeight() {
        updateEpisodeTouchHandling();
        if (mBinding.episode.getVisibility() != View.VISIBLE) return;
        int limit = ResUtil.isPad() || ResUtil.isLand(this) ? ResUtil.dp2px(328) : ResUtil.dp2px(280);
        // The episode list lives inside a scroll container, so capping it by the
        // current on-screen remainder can collapse the viewport to a single row
        // when the section is laid out below the fold. Keep a stable cap here
        // and let the parent page handle the rest of the scrolling.
        int height = usesOuterEpisodePageScroll() ? 0 : limit;
        if (!usesOuterEpisodePageScroll() && isTmdbEpisodeCardMode()) height = Math.max(height, getEpisodeCardMinHeight());
        if (height == mEpisodeMaxHeight) return;
        mEpisodeMaxHeight = height;
        mBinding.episode.setMaxHeight(height);
        mBinding.episode.requestLayout();
    }

    private void updateEpisodeTouchHandling() {
        mBinding.episode.setNestedScrollingEnabled(shouldUseUpstreamNativeEpisodeModule());
        mBinding.episode.setOnTouchListener((view, event) -> {
            if (!usesOuterEpisodePageScroll()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                if (view.getParent() != null) view.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
    }

    private boolean usesOuterEpisodePageScroll() {
        return isRuntimeOriginalEnhancedMode()
                || mTmdbControlsMoved && shouldUseTmdbBackdropSurface();
    }

    private boolean isTmdbEpisodeCardMode() {
        return mEpisodeAdapter != null && !mEpisodeAdapter.isEmpty() && mEpisodeAdapter.isUsingTmdbCard();
    }

    private int getEpisodeCardMinHeight() {
        return ResUtil.dp2px(EPISODE_CARD_HEIGHT_DP + EPISODE_CARD_VERTICAL_MARGIN_DP);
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
        }
        SpiderDebug.log("video-flow", "relates id=%s count=%d visible=%s", getId(), relates.size(), has);
    }

    /** 相关作品超出一屏才露「更多」：图标单独占一格，不压在名字上面。 */
    private void updateRelateMore() {
        // 触屏端不参与焦点：这个图标跟着一行 chip 走，留 focusable 会多出一圈焦点框/来回走位。
        mBinding.relateMore.setFocusable(com.fongmi.android.tv.utils.Util.isLeanback());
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
        FolderActivity.start(this, getKey(), Result.type(App.gson().toJson(type)));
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
        mBinding.flag.setHasFixedSize(true);
        mBinding.flag.setItemAnimator(null);
        mBinding.flag.addItemDecoration(new SpaceItemDecoration(8));
        mBinding.flag.setAdapter(mFlagAdapter = new FlagAdapter(this));
        mBinding.relate.setLayoutManager(new LinearLayoutManager(this, RecyclerView.HORIZONTAL, false));
        mBinding.relate.addItemDecoration(new SpaceItemDecoration(8));
        mBinding.relate.setAdapter(mRelateAdapter = new RelateAdapter(this::onRelateClick));
        mBinding.relateMore.setOnClickListener(v -> RelateGridDialog.show(this, mRelateAdapter.getItems(), getId(), this::onRelateClick));
        mBinding.quick.setAdapter(mQuickAdapter = new QuickAdapter(this));
        if (mBinding.tmdbPersonalTmdbRecommendations != null) {
            mBinding.tmdbPersonalTmdbRecommendations.setHasFixedSize(true);
            mBinding.tmdbPersonalTmdbRecommendations.setItemAnimator(null);
            mBinding.tmdbPersonalTmdbRecommendations.addItemDecoration(new SpaceItemDecoration(8));
            mBinding.tmdbPersonalTmdbRecommendations.setAdapter(mPersonalTmdbRecommendationAdapter = new TmdbRecommendationAdapter());
            mPersonalTmdbRecommendationAdapter.setOnItemClickListener(this::onPersonalRecommendationClick);
            mPersonalTmdbRecommendationAdapter.setOnItemLongClickListener(item -> onPersonalRecommendationLongClick(item, "tmdb"));
            mBinding.tmdbPersonalTmdbRecommendations.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (dx > 0 && isNearRecommendationRowEnd(recyclerView)) loadMoreNativePersonalRecommendations(true);
                }
            });
        }
        if (mBinding.tmdbPersonalDoubanRecommendations != null) {
            mBinding.tmdbPersonalDoubanRecommendations.setHasFixedSize(true);
            mBinding.tmdbPersonalDoubanRecommendations.setItemAnimator(null);
            mBinding.tmdbPersonalDoubanRecommendations.addItemDecoration(new SpaceItemDecoration(8));
            mBinding.tmdbPersonalDoubanRecommendations.setAdapter(mPersonalDoubanRecommendationAdapter = new TmdbRecommendationAdapter());
            mPersonalDoubanRecommendationAdapter.setOnItemClickListener(this::onPersonalRecommendationClick);
            mPersonalDoubanRecommendationAdapter.setOnItemLongClickListener(item -> onPersonalRecommendationLongClick(item, "douban"));
            mBinding.tmdbPersonalDoubanRecommendations.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (dx > 0 && isNearRecommendationRowEnd(recyclerView)) loadMoreNativePersonalRecommendations(false);
                }
            });
        }
        if (mBinding.tmdbPersonalAiRecommendations != null) {
            mBinding.tmdbPersonalAiRecommendations.setHasFixedSize(true);
            mBinding.tmdbPersonalAiRecommendations.setItemAnimator(null);
            mBinding.tmdbPersonalAiRecommendations.addItemDecoration(new SpaceItemDecoration(8));
            mBinding.tmdbPersonalAiRecommendations.setAdapter(mPersonalAiRecommendationAdapter = new TmdbRecommendationAdapter());
            mPersonalAiRecommendationAdapter.setOnItemClickListener(this::onPersonalRecommendationClick);
            mPersonalAiRecommendationAdapter.setOnItemLongClickListener(item -> onPersonalRecommendationLongClick(item, "ai"));
        }
        mBinding.episodeGroup.setHasFixedSize(true);
        mBinding.episodeGroup.setItemAnimator(null);
        mBinding.episodeGroup.setAdapter(mEpisodeGroupAdapter = new EpisodeGroupAdapter(this));
        mEpisodeSpanCount = getEpisodeSpanCount();
        mBinding.episode.setNestedScrollingEnabled(false);
        mBinding.episode.setHasFixedSize(false);
        mBinding.episode.setItemAnimator(null);
        mBinding.episode.setLayoutManager(new GridLayoutManager(this, mEpisodeSpanCount));
        mBinding.episode.addItemDecoration(mEpisodeDecoration = new SpaceItemDecoration(mEpisodeSpanCount, 8));
        mBinding.episode.setAdapter(mEpisodeAdapter = new EpisodeAdapter(this, ViewType.GRID));
        mEpisodeAdapter.setOnEpisodeLongClickListener(this::onEpisodeLongClick,this::isTmdbSourceEnabled);
        mEpisodeAdapter.setOnTitleReadyListener(this::onEpisodeTitlesReady);
        installEpisodeLongPressFallback();
        mBinding.episode.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                syncEpisodeGroupByScroll();
            }
        });
        mBinding.quality.setHasFixedSize(true);
        mBinding.quality.setItemAnimator(null);
        mBinding.quality.addItemDecoration(new SpaceItemDecoration(8));
        mBinding.quality.setAdapter(mQualityAdapter = new QualityAdapter(this));
        mBinding.control.parse.setHasFixedSize(true);
        mBinding.control.parse.setItemAnimator(null);
        mBinding.control.parse.addItemDecoration(new SpaceItemDecoration(8));
        mBinding.control.parse.setAdapter(mParseAdapter = new ParseAdapter(this, ViewType.DARK));
    }

    private void installEpisodeLongPressFallback() {
        Handler handler = new Handler(Looper.getMainLooper());
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        mBinding.episode.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            private Runnable pending;
            private float downX;
            private float downY;

            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent event) {
                handle(event);
                return false;
            }

            @Override
            public void onTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent event) {
                handle(event);
            }

            private void handle(MotionEvent event) {
                if(isTmdbSourceEnabled()) return;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getX();
                        downY = event.getY();
                        View child = mBinding.episode.findChildViewUnder(downX, downY);
                        if (child == null || mEpisodeAdapter == null) return;
                        int position = mBinding.episode.getChildAdapterPosition(child);
                        if (position == RecyclerView.NO_POSITION || position >= mEpisodeAdapter.getItems().size()) return;
                        pending = () -> {
                            if (mEpisodeAdapter == null) return;
                            int current = mBinding.episode.getChildAdapterPosition(child);
                            if (current == RecyclerView.NO_POSITION || current >= mEpisodeAdapter.getItems().size()) return;
                            EpisodeAdapter.showTitlePopup(child, mEpisodeAdapter.getItems().get(current));
                        };
                        handler.postDelayed(pending, ViewConfiguration.getLongPressTimeout());
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(event.getX() - downX) > slop || Math.abs(event.getY() - downY) > slop) clear();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        clear();
                        break;
                    default:
                        break;
                }
            }

            private void clear() {
                if (pending == null) return;
                handler.removeCallbacks(pending);
                pending = null;
            }
        });
    }

    private int getEpisodeGridSpanCount() {
        if (ResUtil.isPad()) return ResUtil.isLand(this) ? 4 : 3;
        return ResUtil.isLand(this) ? 3 : 2;
    }

    private int getEpisodeSpanCount() {
        return EpisodeGridLayoutPolicy.getMaxSpan(isLand(), ResUtil.isPad());
    }

    private void setVideoView() {
        mBinding.control.action.danmaku.setVisibility(DanmakuSetting.isLoad() ? View.VISIBLE : View.GONE);
        mBinding.control.action.adFeedback.setVisibility(isAdFeedbackActionVisible() ? View.VISIBLE : View.GONE);
        mBinding.control.action.reset.setText(ResUtil.getStringArray(R.array.select_reset)[Setting.getReset()]);
        setupActionButtons();
        mBinding.video.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            mPiP.update(this, view);
            updateCustomButtonLayout();
            Log.d(SIZE_TAG, "video layout new=" + (right - left) + "x" + (bottom - top)
                    + " old=" + (oldRight - oldLeft) + "x" + (oldBottom - oldTop)
                    + " fullscreen=" + isFullscreen()
                    + " land=" + isLand()
                    + " scale=" + getScale()
                    + " player=" + (service() == null ? "none" : player().getPlayerText()));
        });
        // 初始化时隐藏底部控制栏，避免竖屏小窗时显示
        mBinding.control.action.getRoot().setVisibility(View.GONE);
        setPlayer();
    }

    private void setPlayer() {
        mBinding.control.action.player.setText(service() == null ? ResUtil.getStringArray(R.array.select_player)[PlayerSetting.getActivePlayer()] : player().getPlayerText());
    }

    private void setupActionButtons() {
        mActionButtons = new HashMap<>();
        addActionButton(PlayerButtonSetting.CHANGE, mBinding.control.action.change2);
        addActionButton(PlayerButtonSetting.FULLSCREEN, mBinding.control.action.fullscreen);
        addActionButton(PlayerButtonSetting.PLAYER, mBinding.control.action.player);
        addActionButton(PlayerButtonSetting.DECODE, mBinding.control.action.decode);
        addActionButton(PlayerButtonSetting.PLAY_PARAMS, mBinding.control.action.playParams);
        addActionButton(PlayerButtonSetting.MULTI_THREAD_PROXY, mBinding.control.action.multiThreadProxy);
        addActionButton(PlayerButtonSetting.CODEC_CAPABILITY, mBinding.control.action.codecCapability);
        addActionButton(PlayerButtonSetting.SPEED, mBinding.control.action.speed);
        addActionButton(PlayerButtonSetting.SCALE, mBinding.control.action.scale);
        addActionButton(PlayerButtonSetting.QUALITY, mBinding.control.action.actionQuality);
        addActionButton(PlayerButtonSetting.LUT, mBinding.control.action.lut);
        addActionButton(PlayerButtonSetting.RESET, mBinding.control.action.reset);
        addActionButton(PlayerButtonSetting.REPEAT, mBinding.control.action.repeat);
        addActionButton(PlayerButtonSetting.TEXT, mBinding.control.action.text);
        addActionButton(PlayerButtonSetting.AUDIO, mBinding.control.action.audio);
        addActionButton(PlayerButtonSetting.VIDEO, mBinding.control.action.video);
        addActionButton(PlayerButtonSetting.OPENING, mBinding.control.action.opening);
        addActionButton(PlayerButtonSetting.ENDING, mBinding.control.action.ending);
        addActionButton(PlayerButtonSetting.DANMAKU, mBinding.control.action.danmaku);
        addActionButton(PlayerButtonSetting.KARAOKE, mBinding.control.action.karaoke);
        addActionButton(PlayerButtonSetting.AD_FEEDBACK, mBinding.control.action.adFeedback);
        addActionButton(PlayerButtonSetting.TITLE, mBinding.control.action.title);
        addActionButton(PlayerButtonSetting.PREV, mBinding.control.action.prev);
        addActionButton(PlayerButtonSetting.NEXT, mBinding.control.action.next);
        addActionButton(PlayerButtonSetting.EPISODES, mBinding.control.action.episodes);
        addActionButton(PlayerButtonSetting.SETTING, mBinding.control.action.setting);
        applyActionButtonSettings();
        addActionButton(PlayerButtonSetting.CHANGE, mBinding.control.action.change2);
        PlayerButtonSetting.applyOrder(mBinding.control.action.container, mActionButtons);
        setupCustomActionButtons();
        setPlayParamsState();
    }

    private void addActionButton(String id, View view) {
        mActionButtons.put(id, view);
    }

    private void setupCustomActionButtons() {
        ensureCustomButtonContainers();
        for (View view : mCustomActionViews) {
            ViewParent parent = view.getParent();
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(view);
        }
        mCustomActionViews.clear();
        mCustomLeftButtonRow.removeAllViews();
        mCustomRightButtonRow.removeAllViews();
        mCustomPortraitButtonRow.removeAllViews();
        List<MpvConfigStore.CustomButton> buttons = MpvConfigStore.customButtons();
        boolean landscape = isLand();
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
            if (Util.isLeanback()) {
                view.setFocusable(true);
                view.setFocusableInTouchMode(true);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(40));
            params.setMargins(ResUtil.dp2px(4), ResUtil.dp2px(2), ResUtil.dp2px(4), ResUtil.dp2px(2));
            LinearLayout target = landscape
                    ? (index < 4 ? mCustomLeftButtonRow : mCustomRightButtonRow)
                    : mCustomPortraitButtonRow;
            target.addView(view, params);
            mCustomActionViews.add(view);
        }
        updateCustomButtonLayout();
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
        if (mCustomLeftButtons != null) return;
        mCustomLeftButtons = createCustomButtonScroll();
        mCustomRightButtons = createCustomButtonScroll();
        mCustomPortraitButtons = createCustomButtonScroll();
        mCustomLeftButtonRow = createCustomButtonRow(mCustomLeftButtons);
        mCustomRightButtonRow = createCustomButtonRow(mCustomRightButtons);
        mCustomPortraitButtonRow = createCustomButtonRow(mCustomPortraitButtons);
        mCustomRightButtons.setFillViewport(true);
        mCustomRightButtonRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        mCustomRightButtonRow.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;

        FrameLayout.LayoutParams leftParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.TOP);
        FrameLayout.LayoutParams rightParams = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.TOP);
        int margin = ResUtil.dp2px(8);
        leftParams.setMargins(margin, 0, margin, 0);
        rightParams.setMargins(margin, 0, margin, 0);
        mBinding.video.addView(mCustomLeftButtons, leftParams);
        mBinding.video.addView(mCustomRightButtons, rightParams);

        RelativeLayout.LayoutParams portraitParams = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        portraitParams.addRule(RelativeLayout.ABOVE, R.id.bottom);
        portraitParams.setMargins(margin, 0, margin, ResUtil.dp2px(2));
        ((ViewGroup) mBinding.control.getRoot()).addView(mCustomPortraitButtons, portraitParams);
    }

    private HorizontalScrollView createCustomButtonScroll() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        return scroll;
    }

    private LinearLayout createCustomButtonRow(HorizontalScrollView scroll) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        scroll.addView(row, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private void updateCustomButtonLayout() {
        if (mCustomLeftButtons == null || mBinding.video.getWidth() <= 0) return;
        boolean landscape = isLand();
        if (!landscape) return;

        int margin = ResUtil.dp2px(8);
        int width = Math.max(ResUtil.dp2px(96), mBinding.video.getWidth() / 2 - margin * 2);
        int height = Math.max(mCustomLeftButtons.getMeasuredHeight(), ResUtil.dp2px(40));
        int top = Math.max(margin, Math.round(mBinding.video.getHeight() * 0.65f - height / 2f));
        FrameLayout.LayoutParams leftParams = (FrameLayout.LayoutParams) mCustomLeftButtons.getLayoutParams();
        FrameLayout.LayoutParams rightParams = (FrameLayout.LayoutParams) mCustomRightButtons.getLayoutParams();
        if (leftParams.width != width || leftParams.topMargin != top) {
            leftParams.width = width;
            leftParams.topMargin = top;
            mCustomLeftButtons.setLayoutParams(leftParams);
        }
        if (rightParams.width != width || rightParams.topMargin != top) {
            rightParams.width = width;
            rightParams.topMargin = top;
            mCustomRightButtons.setLayoutParams(rightParams);
        }
    }

    private void updateCustomButtonVisibility() {
        updateCustomButtonStates();
        boolean visible = service() != null && player().isMpv() && isVisible(mBinding.control.getRoot());
        if (mCustomLeftButtons != null) mCustomLeftButtons.setVisibility(visible && isLand() ? View.VISIBLE : View.GONE);
        if (mCustomRightButtons != null) mCustomRightButtons.setVisibility(visible && isLand() ? View.VISIBLE : View.GONE);
        if (mCustomPortraitButtons != null) mCustomPortraitButtons.setVisibility(visible && !isLand() ? View.VISIBLE : View.GONE);
        updateCustomButtonLayout();
    }

    private void applyActionButtonVisibility() {
        if (mActionButtons != null) PlayerButtonSetting.applyVisibility(mActionButtons);
        updateDiscMenuTools();
        updateCustomButtonVisibility();
    }

    private void applyActionButtonSettings() {
        if (mActionButtons != null) PlayerButtonSetting.applyOrder(mBinding.control.action.container, mActionButtons);
    }

    /**
     * 面板里改过「播放器按钮」之后重建一次动作栏：先全部置 VISIBLE 作基线，
     * 再按新的隐藏集/顺序重排，最后补回按能力判断的显隐（轨道、弹幕等）。
     */
    private void refreshActionButtonsAfterPanel() {
        if (mActionButtons == null) return;
        for (View view : mActionButtons.values()) if (view != null) view.setVisibility(View.VISIBLE);
        setupActionButtons();
        setTrackVisible();
        refreshDanmakuControls();
    }

    private void setVideoView(boolean isInPictureInPictureMode) {
        if (isInPictureInPictureMode) {
            mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        } else {
            mBinding.video.setLayoutParams(mFrameParams);
            restoreContextWall();
        }
    }

    private void setAnimator() {
        mAnimator = new ValueAnimator();
        mAnimator.setInterpolator(new DecelerateInterpolator());
        mAnimator.addUpdateListener(animation -> {
            if (isLand() || isFullscreen() || isInPictureInPictureMode() || mFusionChromeApplied) return;
            mFrameParams.height = (int) animation.getAnimatedValue();
            mBinding.video.setLayoutParams(mFrameParams);
        });
    }

    private void initNightModeOverlay() {
        mNightModeOverlay = new View(this);
        mNightModeOverlay.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));
        mNightModeOverlay.setBackgroundColor(0x00000000);
        mNightModeOverlay.setClickable(false);
        mNightModeOverlay.setFocusable(false);
        // 插在 exo 之上、widget 之下(index 1),只压暗视频画面,不盖住控制栏
        ((ViewGroup) mBinding.video).addView(mNightModeOverlay, 1);

        int defaultMode = PlayerSetting.getNightModeDefault();
        if (defaultMode == PlayerSetting.NIGHT_MODE_ALWAYS_ON) {
            mNightModeLevel = PlayerSetting.getNightModeLevel();
            if (mNightModeLevel == PlayerSetting.NIGHT_MODE_OFF) {
                mNightModeLevel = PlayerSetting.NIGHT_MODE_LOW;
            }
        } else {
            mNightModeLevel = PlayerSetting.NIGHT_MODE_OFF;
        }
        applyNightMode();
    }

    private void toggleNightMode() {
        mNightModeLevel++;
        if (mNightModeLevel > PlayerSetting.NIGHT_MODE_HIGH) {
            mNightModeLevel = PlayerSetting.NIGHT_MODE_OFF;
        }
        PlayerSetting.putNightModeLevel(mNightModeLevel);
        applyNightMode();
        showNightModeToast();
    }

    private void applyNightMode() {
        if (mNightModeOverlay == null) return;
        int alpha;
        float maxBrightness;
        int iconRes;
        switch (mNightModeLevel) {
            case PlayerSetting.NIGHT_MODE_LOW:
                alpha = (int) (255 * 0.15f);
                maxBrightness = 0.6f; // 亮度上限 60%
                iconRes = R.drawable.ic_control_night_mode_on;
                break;
            case PlayerSetting.NIGHT_MODE_MEDIUM:
                alpha = (int) (255 * 0.30f);
                maxBrightness = 0.4f; // 亮度上限 40%
                iconRes = R.drawable.ic_control_night_mode_on;
                break;
            case PlayerSetting.NIGHT_MODE_HIGH:
                alpha = (int) (255 * 0.45f);
                maxBrightness = 0.25f; // 亮度上限 25%
                iconRes = R.drawable.ic_control_night_mode_on;
                break;
            default:
                alpha = 0;
                maxBrightness = -1f; // -1 表示恢复系统亮度
                iconRes = R.drawable.ic_control_night_mode_off;
                break;
        }
        // 双重策略:View 覆盖层(压 TextureView) + 窗口亮度上限(压 SurfaceView)
        mNightModeOverlay.setBackgroundColor((alpha << 24) | 0x000000);
        // 上限交给手势控制器与用户亮度合并，避免直接覆写窗口亮度吞掉手势设定
        if (mKeyDown != null) mKeyDown.setBrightLimit(maxBrightness);
        // 更新按钮图标
        mBinding.control.nightMode.setImageResource(iconRes);
    }

    private void showNightModeToast() {
        int messageId;
        switch (mNightModeLevel) {
            case PlayerSetting.NIGHT_MODE_LOW:
                messageId = R.string.night_mode_low;
                break;
            case PlayerSetting.NIGHT_MODE_MEDIUM:
                messageId = R.string.night_mode_medium;
                break;
            case PlayerSetting.NIGHT_MODE_HIGH:
                messageId = R.string.night_mode_high;
                break;
            default:
                messageId = R.string.night_mode_off;
                break;
        }
        Notify.show(messageId);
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

    private void setDecodeSwitchPending(boolean pending) {
        mBinding.control.action.decode.setEnabled(!pending);
        mBinding.control.action.decode.setAlpha(pending ? 0.65f : 1.0f);
    }

    private void setNextDecodeText() {
        int next = player().isHardDecode() ? PlayerEngine.SOFT : PlayerEngine.HARD;
        mBinding.control.action.decode.setText(ResUtil.getStringArray(R.array.select_decode)[next]);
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
        // preparePlayer() is intentionally allowed before playback ownership
        // is established; keep the mobile seek view on the replacement player.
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
        // See applyHistoryPlayerKernel(): this rebuild happens before the
        // first media spec and therefore may not reach onPlayerRebuilt().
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

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observeForever(mObserveDetail);
        mViewModel.getPlayer().observeForever(mObservePlayer);
        mViewModel.getSearch().observeForever(mObserveSearch);
    }

    private void checkId() {
        if (getId().startsWith("push://")) getIntent().putExtra("key", SiteApi.PUSH).putExtra("id", getId().substring(7));
        if (getId().isEmpty() || getId().startsWith("msearch:")) setEmpty(false);
        else {
            // 历史播放要重取详情，连 Vod 级缓存也不能用，否则同样跳过 spider 的 detailContent。
            boolean refreshFromHistory = shouldRefreshDetailFromHistory();
            if (refreshFromHistory || !setCachedTmdbDetail()) getDetail(refreshFromHistory);
        }
    }

    /**
     * 从播放历史进入时要跳过详情缓存、向站点重取一次详情：
     * 详情缓存命中时站点的 spider 不会执行 detailContent，那些在详情阶段才生成的替换变量
     * （典型是 XBPQ 配置里的 {{xxxid}}）就留在原位，取流时站点直接 400。
     * 推送/本地 SMB 这类自带地址的没有站源详情，跳过重取。
     */
    private boolean shouldRefreshDetailFromHistory() {
        if (!getIntent().getBooleanExtra(EXTRA_REFRESH_DETAIL_FROM_HISTORY, false)) return false;
        if (SiteApi.PUSH.equals(getKey())) return false;
        if (com.fongmi.android.tv.smb.SmbCastSource.isDescriptor(getId())) return false;
        return true;
    }

    private boolean setCachedTmdbDetail() {
        Vod cached = VodDetailCache.take(getTmdbVodCacheKey());
        if (cached == null) return false;
        VodEventGuard.alignCachedIdentity(cached, getKey(), getId());
        detailStartTime = System.currentTimeMillis();
        detailHealthRecorded = true;
        if (!shouldRevealShellWhileLoading()) mBinding.progressLayout.showProgress();
        SpiderDebug.log("video-flow", "detail cache hit queued key=%s id=%s name=%s", getKey(), getId(), cached.getName());
        mBinding.getRoot().postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            long start = System.currentTimeMillis();
            setDetail(Result.vod(cached));
            SpiderDebug.log("video-flow", "detail cache apply cost=%dms key=%s id=%s name=%s", System.currentTimeMillis() - start, getKey(), getId(), cached.getName());
        }, TMDB_CACHED_DETAIL_APPLY_DELAY_MS);
        return true;
    }

    private void checkLand() {
        boolean requested = takePendingFullscreen();
        if (requested || (isPort() && ResUtil.isLand(this))) enterFullscreen();
        // 播放器实例还没就绪时 enterFullscreen 会直接返回，把请求留给这条片子下次进来再用，
        // 不能因为一次时序问题就让「历史/收藏点播全屏」失效。
        if (requested && !isFullscreen()) requestFullscreenFor(getKey(), getId(), getName());
    }

    private void getDetail() {
        getDetail(false);
    }

    private void getDetail(boolean refresh) {
        resetMetadata();
        if (isOriginSession()) { mOrigin.requestDetail(); return; }
        invalidateAutoDanmaku();
        mPendingPlayerResult = null;
        detailStartTime = System.currentTimeMillis();
        detailHealthRecorded = false;
        cancelTmdbDetailFallback();
        SpiderDebug.log("video-flow", "detail start key=%s id=%s name=%s refresh=%s", getKey(), getId(), getName(), refresh);
        // 骨架已经揭开时不能再整页转圈：那会把刚露出的视频窗口与选集重新压成 INVISIBLE，
        // 变回「先整页转一次、再在播放器窗口里转一次」的两层加载。
        if (!shouldRevealShellWhileLoading()) mBinding.progressLayout.showProgress();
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
        Episode next = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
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
            mNextEpisodePreload.reportBlocked(reason == null ? "no_adjacent" : reason);
            return;
        }
        var owner = player();
        var nativePlayer = owner.getPlayer();
        long now = android.os.SystemClock.elapsedRealtime();
        if (mVodEpisodeQueue.isRefused(target)) { resetNextEpisodePreload(); return; }
        if (mVodEpisodeQueue.hasExplicitRequest()) {
            mVodEpisodeQueue.offer(owner, target, null, null);
            return;
        }
        long effectiveOpening = effectiveNextEpisodeOpeningMs();
        long effectiveEnding = effectiveNextEpisodeEndingMs();
        boolean queueAllowed = effectiveOpening <= 0 && effectiveEnding <= 0 && PlayerSetting.isAutoPlay();
        mNextEpisodePreload.tick(nativePlayer, target, now, queueAllowed, owner.isMpv(),
                owner.hasRenderedVodFrame(), owner.takeNextEpisodeSeekPending(), effectiveEnding, effectiveOpening);
        var draft = canCommitVodEpisodeQueue(target) ? mNextEpisodePreload.peekPlaylistResult(nativePlayer, target, now) : null;
        mVodEpisodeQueue.offer(owner, canCommitVodEpisodeQueue(target) ? target : null, draft,
                draft == null ? null : buildMetadata().buildUpon().setSubtitle(getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1).getName()).build());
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
        Episode next = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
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
        var metadata = buildMetadata().buildUpon().setSubtitle(getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1).getName()).build();
        long startMs = Math.max(0L, effectiveOpening);
        if (mHistory.getOpening() <= 0) {
            long preloadedDuration = Math.max(0L, owner.peekOffsetPreloadDurationMs(target.next()));
            if (preloadedDuration > 0) {
                Episode nextEp = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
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
        mBinding.control.title.setSelected(true);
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
        Episode next = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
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
        Episode next = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
        if (flag == null || next == null || mViewModel == null) {
            fallbackVodEpisodeQueue(cutover, true);
            return;
        }
        mFlagAdapter.toggle(next);
        setEpisodeAdapter(flag.getEpisodes());
        prepareVodEpisodeUi(flag, next);
        mBinding.control.title.setSelected(true);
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
        mPlaybackArtwork.clear();
        mArtworkRequestUrl = null;
        mArtworkRequestOwner = null;
        resetNextEpisodePreload();
        mPendingDetailVod = null;
        mPendingPlayerResult = null;
        if (mViewModel != null) {
            mViewModel.cancelDetailContent();
            mViewModel.cancelPlayerContent();
        }
    }

    private void getDetail(Vod item) {
        resetMetadata();
        mPendingExplicitEpisodeHistoryMatch = false;
        invalidateVodRequests();
        invalidateAutoDanmaku();
        revealManualSearch = false;
        if (!isAutoMode()) mViewModel.stopSearch();
        saveHistory();
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        getIntent().putExtra("key", item.getSiteKey());
        getIntent().putExtra("pic", item.getPic());
        getIntent().putExtra("id", item.getId());
        if (item.getPlayId().isEmpty()) clearPlayId();
        else {
            getIntent().putExtra("playId", item.getPlayId());
            getIntent().removeExtra("mark");
        }
        mBinding.swipeLayout.setRefreshing(true);
        mBinding.swipeLayout.setEnabled(false);
        mBinding.scroll.scrollTo(0, 0);
        mClock.setCallback(null);
        updateNavigationKey();
        subtitlePlaybackSession.stop(this);
        mLyricsSearchSeq++;
        cancelKaraokePitchGeneration(false);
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
        mBinding.swipeLayout.setRefreshing(false);
        // 猫源设置项：点击的本意是开网页，detail 只是副产物。留在这儿会让内嵌页背后压着空白播放页，
        // 也不能走 setEmpty——它在 intent 带 name 时会拿动作名去别的站搜索。
        if (com.fongmi.android.tv.api.CatAction.shouldYieldDetail(getKey(), detailStartTime, result)) {
            SpiderDebug.log("video-flow", "detail yield to cat webview key=%s id=%s", getKey(), getId());
            finish();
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
        if (isFromCollect() || finish) {
            finish();
        } else if (getName().isEmpty()) {
            showEmpty();
        } else {
            mBinding.name.setText(getName());
            App.post(mR4, 10000);
            checkSearch(false);
        }
    }

    private void showMissingEpisodeError(int resId) {
        mPendingExplicitEpisodeHistoryMatch = false;
        mVodEpisodeQueue.cancel();
        NextEpisodePreload.discardReady();
        mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mPendingPlayerResult = null;
        if (service() != null && isOwner()) {
            invalidateShortDramaQueue("missing-episode");
            subtitlePlaybackSession.stop(this);
            player().stop();
            player().clear();
        }
        mClock.setCallback(null);
        mBinding.swipeLayout.setRefreshing(false);
        mBinding.progressLayout.showContent();
        showError(getString(resId));
    }

    private void showEmpty() {
        showError(getString(R.string.error_detail));
        mBinding.swipeLayout.setEnabled(true);
        mBinding.progressLayout.showEmpty();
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

    private void setDetail(Vod item) {
        if (service() == null) {
            mPendingDetailVod = item;
            return;
        }
        mSourceEpisodeSeasonCache.clear();
        // SMB 的源站详情名是代理 URL；详情回调在任何标题写入前统一还原为文件名，
        // 否则标题会先显示文件名，紧接着被 pushDetail 的 URL 覆盖。
        if (isSmbSource() && !TextUtils.isEmpty(getName())) item.setName(getName());
        mSourceVodName = item.getName();
        mVod = item;
        mSourceClickLinks = com.fongmi.android.tv.ui.helper.SourceClickLinks.from(item);
        syncWebModeButton();
        bindMetadata(item);
        item.checkPic(getPic());
        item.checkName(getName());
        item.checkContent(getTmdbVodContent());
        item.checkContent(getContent());
        applyIntentTmdbVodRemark(item);
        TmdbConfig tmdbConfig = TmdbConfig.effectiveCurrent();
        TmdbSourcePayload sourcePayload = TmdbSourcePayloadParser.parse(item.getTmdb());
        TmdbBundle sourceBundle = TmdbSourceAdapter.toBundle(sourcePayload, item, tmdbConfig);
        if (mMetadataSession != null && sourceBundle != null) mMetadataSession.updateTmdb(TmdbMetadataProvider.fromBundle(sourceBundle), sourceBundle.item(), sourceBundle.detail());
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
        applySourceOnlyActionVisibility();
        boolean tmdbMode = shouldLoadTmdbDetail();
        mTmdbFallbackToNative = false;
        mTmdbContentLoaded = false;
        mTmdbAutoDialogShown = false;
        setOriginalEnhancedActionVisibility(tmdbMode);
        if (tmdbMode) {
            hideTmdbHeader();
            // TMDB 匹配要等网络，先把站源原生详情上屏（标题/导演/演员/简介/选集都可用），
            // TMDB 结果回来后在 onTmdbContentReady 里切布局，匹配失败或超时也停在这套原生详情上。
            mNativePreviewShown = true;
            applyTmdbTabletVideoLayoutIfNeeded();
            setNativeDetailInfoVisible(true);
            mBinding.quick.setVisibility(View.GONE);
            mBinding.search.setVisibility(View.VISIBLE);
            if (mBinding.videoShadow != null) mBinding.videoShadow.setVisibility(View.VISIBLE);
            scheduleTmdbDetailFallback();
        } else {
            mNativePreviewShown = false;
            cancelTmdbDetailFallback();
            restoreDefaultVideoLayout();
            restoreFlagAndEpisodeFromTmdb();
            setNativeDetailInfoVisible(true);
            mBinding.search.setVisibility(View.VISIBLE);
            if (mBinding.videoShadow != null) mBinding.videoShadow.setVisibility(View.VISIBLE);
            android.util.Log.d("VideoActivity", "setDetail - 调用 showContent()");
            mBinding.progressLayout.showContent();
        }

        // 源站详情一旦可用就先显示当前集数页；TMDB 头部在富集完成后增量出现。
        ViewGroup scrollContainer = (ViewGroup) mBinding.scroll.getChildAt(0);
        scrollContainer.setVisibility(View.VISIBLE);

        // TMDB 集数处理：排序和应用标题
        if (isIntentTmdbPlayback()) com.fongmi.android.tv.utils.TmdbEpisodeSorter.sort(item);
        applyTmdbEpisodeTitles(item);

        // TMDB 富集完成前保留源站标题，避免详情页只剩全屏转圈。
        mBinding.name.setText(item.getName());
        mBinding.name.setVisibility(View.VISIBLE);
        if (mMetadataMatchButton != null) mMetadataMatchButton.setVisibility(metadataEligible() ? View.VISIBLE : View.GONE);
        mFlagAdapter.addAll(item.getFlags());
        SpiderDebug.log("detail-flags", "ui=mobile 线路=%d 名称=%s", item.getFlags().size(), flagNames(item.getFlags()));
        bindRelates(item);
        App.removeCallbacks(mR4);
        if (!checkHistory(item)) return;
        VodPlaybackController.restoreTorrentSelection(item.getFlags(), mHistory.getFlag(), getPlayId());
        checkFlag(item);
        checkKeepImg();
        updateTmdbKeepState();
        setText(item);
        updateKeep();
        if (tmdbMode) {
            hideNativePersonalRecommendations();
            showDetailContent();
        } else {
            loadNativePersonalRecommendations(item);
        }

        // TMDB 增强：全局开关启用或 Intent 传入 TmdbItem 时触发
        if (shouldLoadTmdbDetail()) {
            mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory!=null && mHistory.isRevSort());
            mTmdbUIAdapter.setActiveFlag(getFlag());
            if (sourceState == TmdbSourceState.RENDERABLE && sourceBundle != null) {
                SpiderDebug.log("tmdb-mobile", "source-first load vodTitle=%s tmdbId=%d media=%s sourceOnly=%s", item.getName(), sourceBundle.item().getTmdbId(), sourceBundle.item().getMediaType(), runtimeSourceOnly);
                mTmdbUIAdapter.loadSource(sourceBundle, item, sourcePayload);
            } else if (decision.networkAllowed()) {
                com.fongmi.android.tv.bean.TmdbItem tmdbItem = getTmdbItem();
                if (tmdbItem != null) {
                // 直接使用传入的 TmdbItem
                SpiderDebug.log("tmdb-mobile", "direct load vodTitle=%s tmdbTitle=%s tmdbId=%d media=%s", item.getName(), tmdbItem.getTitle(), tmdbItem.getTmdbId(), tmdbItem.getMediaType());
                mTmdbUIAdapter.load(tmdbItem, item);
                } else {
                    mTmdbUIAdapter.autoMatch(item.getName(), item, getSearchKeyword());
                }
            }
        }
    }

    private String getDisplaySiteName() {
        // PUSH 不是配置里的站源，getSite() 经常拿到空名字；SMB/推送播放统一显示“推送”。
        return isSmbSource() || SiteApi.PUSH.equals(getKey()) ? getString(R.string.push) : getSite().getDisplayName();
    }

    private void setText(Vod item) {
        setText(item, false);
    }

    private void setText(Vod item, boolean partial) {
        restoreMetadataViews();
        if (!partial) setDetailLyrics(item.getContent());
        else {
            String lyrics = getTimedLyrics(item.getContent());
            if (!TextUtils.isEmpty(lyrics)) {
                mDetailLyrics = lyrics;
                if (!isAudioQueueEpisode(getPlaybackEpisode())) mInlineLyrics = lyrics;
            }
        }
        // 富集仍在进行时不填充会被 TMDB 覆盖的站源文本：骨架可以先揭开，
        // 但文本要等 TMDB 落定再写，避免揭开后再跳一次。
        if (isTmdbDetailEnrichmentPending() && !mNativePreviewShown) {
            applyFusionNativeTextColors();
            return;
        }
        setText(mBinding.site, R.string.detail_site, getDisplaySiteName());

        // 非 TMDB 模式才填充原生字段
        // 基于 TMDB 开关和配置是否就绪
        boolean tmdbMode = shouldUseTmdbDetailLayout() && !mNativePreviewShown;
        if (!tmdbMode) {
            if (!partial) restoreDefaultVideoLayout();
            if (!partial) setNativeDetailInfoVisible(true);
            if (!partial || !item.getDirector().isEmpty()) setText(mBinding.director, R.string.detail_director, item.getDirector());
            if (!partial || !item.getActor().isEmpty()) setText(mBinding.actor, R.string.detail_actor, item.getActor());
            if (!partial || !item.getRemarks().isEmpty()) setText(mBinding.remark, 0, item.getRemarks());
            setOther(mBinding.other, item, partial);
            if (!partial || !item.getContent().isEmpty()) setText(mBinding.content, 0, item.getContent());
        } else {
            if (!partial) applyTmdbTabletVideoLayoutIfNeeded();
            if (!partial) bindTmdbTabletTopSummary(item);
            else if (shouldUseTmdbTabletWideLayout()) {
                if (!item.getRemarks().isEmpty()) setPlainText(mBinding.remark, item.getRemarks());
                setOther(mBinding.other, item, true);
            }
        }
        applyFusionNativeTextColors();
        updateAudioStageText();
        applyMetadataOverlay(mMetadataOverlay);
    }

    private boolean shouldUseTmdbTabletWideLayout() {
        return canUseTmdbTabletWideLayout() && !isFullscreen() && !isInPictureInPictureMode();
    }

    private boolean canUseTmdbTabletWideLayout() {
        return isLand() && ResUtil.isPad() && shouldUseTmdbDetailLayout() && !isRuntimeFusionMode() && mDefaultFrameParams != null;
    }

    private void applyTmdbTabletVideoLayoutIfNeeded() {
        if (!canUseTmdbTabletWideLayout()) {
            restoreDefaultVideoLayout();
            return;
        }
        if (isFullscreen() || isInPictureInPictureMode()) return;
        int side = ResUtil.dp2px(TMDB_TABLET_PLAYER_SIDE_MARGIN_DP);
        int gutter = ResUtil.dp2px(TMDB_TABLET_PLAYER_GUTTER_DP);
        int minPlayerWidth = ResUtil.dp2px(TMDB_TABLET_PLAYER_MIN_WIDTH_DP);
        int maxPlayerWidth = ResUtil.dp2px(TMDB_TABLET_PLAYER_MAX_WIDTH_DP);
        int minSummaryWidth = ResUtil.dp2px(TMDB_TABLET_SUMMARY_MIN_WIDTH_DP);
        int screenWidth = ResUtil.getScreenWidth(App.get());  // 使用 App.get() 获取实时屏幕宽度
        int available = screenWidth - side * 2 - gutter;
        if (available < minPlayerWidth + minSummaryWidth) {
            restoreDefaultVideoLayout();
            return;
        }
        int playerWidth = Math.min(maxPlayerWidth, Math.round(screenWidth * 0.48f));
        playerWidth = Math.max(minPlayerWidth, Math.min(playerWidth, available - minSummaryWidth));
        int playerHeight = playerWidth * 9 / 16;

        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(playerWidth, playerHeight);
        params.addRule(RelativeLayout.BELOW, R.id.statusBar);
        params.setMargins(side, ResUtil.dp2px(TMDB_TABLET_PLAYER_TOP_MARGIN_DP), gutter, 0);
        mFrameParams = params;
        mFrameHeight = playerHeight;
        mTmdbTabletLayoutApplied = true;
        mBinding.video.setLayoutParams(params);
    }

    private void restoreDefaultVideoLayout() {
        if (!mTmdbTabletLayoutApplied || mFusionChromeApplied || mDefaultFrameParams == null) return;
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(mDefaultFrameParams);
        if (sameFrameParams(mFrameParams, params)) {
            mTmdbTabletLayoutApplied = false;
            return;
        }
        mFrameParams = params;
        mFrameHeight = params.height;
        mTmdbTabletLayoutApplied = false;
        if (isFullscreen() || isInPictureInPictureMode()) return;
        mBinding.video.setLayoutParams(params);
    }

    private boolean sameFrameParams(ViewGroup.LayoutParams current, RelativeLayout.LayoutParams target) {
        if (!(current instanceof RelativeLayout.LayoutParams params)) return false;
        return params.width == target.width
                && params.height == target.height
                && params.leftMargin == target.leftMargin
                && params.topMargin == target.topMargin
                && params.rightMargin == target.rightMargin
                && params.bottomMargin == target.bottomMargin;
    }

    private void bindTmdbTabletTopSummary(Vod item) {
        if (!shouldUseTmdbDetailLayout()) return;
        restoreMetadataViews();
        setNativeDetailInfoVisible(false);
        if (!shouldUseTmdbTabletWideLayout()) {
            applyMetadataOverlay(mMetadataOverlay);
            return;
        }
        setPlainText(mBinding.name, item.getName());
        setPlainText(mBinding.remark, item.getRemarks());
        setPlainText(mBinding.site, getString(R.string.detail_site, getDisplaySiteName()));
        setOther(mBinding.other, item, false);
        mBinding.director.setVisibility(View.GONE);
        mBinding.actor.setVisibility(View.GONE);
        mBinding.contentLayout.setVisibility(View.GONE);
        applyMetadataOverlay(mMetadataOverlay);
    }

    // 站源演员/导演带 [a=cr:] 点击链接时，即使 TMDB 已接管详情也保留这两行，
    // 否则 TMDB 匹配成功后站源人物的点击入口会整行消失。
    private void revealClickLinkRows() {
        if (hasClickLink(mBinding.actor)) mBinding.actor.setVisibility(View.VISIBLE);
        if (hasClickLink(mBinding.director)) mBinding.director.setVisibility(View.VISIBLE);
    }

    private boolean hasClickLink(TextView view) {
        if (view == null) return false;
        // 优先看 setText 存下的原始文本；渲染后的 getText() 里 [a=cr:] 已被换成 span，匹配不到。
        Object raw = view.getTag(R.id.tag_click_link);
        CharSequence text = raw instanceof CharSequence ? (CharSequence) raw : view.getText();
        return text != null && text.length() > 0 && Sniffer.CLICKER.matcher(text).find();
    }

    private void setPlainText(TextView view, String text) {
        String value = Objects.toString(text, "");
        view.setText(value);
        view.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void setNativeDetailInfoVisible(boolean visible) {
        int visibility = visible ? View.VISIBLE : View.GONE;
        mBinding.name.setVisibility(visibility);
        mBinding.remark.setVisibility(visibility);
        mBinding.site.setVisibility(visibility);
        mBinding.other.setVisibility(visibility);
        // 导演/演员的值可能为空：这里不能再无条件翻开，否则就是只有标签的空行。
        // 有内容时随后 setText 会自己置为 VISIBLE，所以按文本判可见性不会漏显示。
        mBinding.director.setVisibility(visible && hasText(mBinding.director) ? View.VISIBLE : View.GONE);
        mBinding.actor.setVisibility(visible && hasText(mBinding.actor) ? View.VISIBLE : View.GONE);
        mBinding.contentLayout.setVisibility(visibility);
    }

    private boolean hasText(TextView view) {
        return view != null && view.getText() != null && view.getText().toString().trim().length() > 0;
    }

    private void initMetadataMatchAction() {
        if (mMetadataMatchButton != null || mBinding.actionRow == null) return;
        mMetadataMatchButton = new com.google.android.material.textview.MaterialTextView(this);
        mMetadataMatchButton.setText(R.string.metadata_match_action);
        mMetadataMatchButton.setContentDescription(getString(R.string.metadata_match_action));
        mMetadataMatchButton.setAllCaps(false);
        mMetadataMatchButton.setFocusable(false);
        mMetadataMatchButton.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        mMetadataMatchButton.setBackground(mBinding.search.getBackground().getConstantState().newDrawable());
        mMetadataMatchButton.setGravity(Gravity.CENTER);
        mMetadataMatchButton.setMaxLines(2);
        mMetadataMatchButton.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_action_search_shadow, 0, 0);
        mMetadataMatchButton.setTextColor(Color.WHITE);
        mMetadataMatchButton.setTextSize(12);
        mMetadataMatchButton.setOnClickListener(view -> showMetadataMatch());
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(0, ResUtil.dp2px(48), 1);
        params.setMargins(ResUtil.dp2px(4), 0, 0, 0);
        mBinding.actionRow.addView(mMetadataMatchButton, params);
        mMetadataMatchButton.setVisibility(View.GONE);
    }

    private void applyMetadataContent(MetadataDetailContent content) {
        mMetadataContent = isMetadataSessionBound() && content != null ? content : MetadataDetailContent.EMPTY;
        refreshMetadataContent();
    }

    private void applyMetadataComments(MetadataCommentsState state) {
        boolean wasAvailable = mMetadataCommentsState.available();
        mMetadataCommentsState = isMetadataSessionBound() ? state : MetadataCommentsState.INACTIVE;
        if (mTmdbHeaderView != null) bindMetadataComments(mTmdbHeaderView);
        if (mMetadataContentHeader != null) bindMetadataComments(mMetadataContentHeader);
        if (wasAvailable != mMetadataCommentsState.available()) refreshMetadataContent();
    }

    private void bindMetadataComments(com.fongmi.android.tv.ui.custom.TmdbHeaderView header) {
        if (mMetadataSession == null) return;
        header.setMetadataComments(mMetadataCommentsState, mMetadataSession::selectComments,
                mMetadataSession::requestComments, mMetadataSession::showCommentsDialog, this::showMetadataMatch);
    }

    private void refreshMetadataContent() {
        if (mBinding == null) return;
        if (mTmdbHeaderView != null) {
            mTmdbHeaderView.setMetadataPersonRouter(person -> mMetadataSession != null && mMetadataSession.showPerson(person));
            mTmdbHeaderView.setMetadataContent(mMetadataContent);
        }
        boolean nativeHeader = mTmdbHeaderView != null && mTmdbHeaderView.getHeaderRoot() != null
                && mTmdbHeaderView.getHeaderRoot().getVisibility() == View.VISIBLE;
        boolean available = !mMetadataContent.photos().isEmpty() || !mMetadataContent.credits().isEmpty()
                || mMetadataCommentsState.available();
        if (!nativeHeader && available && mMetadataContentHeader == null) {
            ViewGroup flow = (ViewGroup) mBinding.scroll.getChildAt(0);
            mMetadataContentHeader = new com.fongmi.android.tv.ui.custom.TmdbHeaderView(this, flow);
            mMetadataContentHeader.inflateContentOnly(mBinding.episode);
            bindMetadataComments(mMetadataContentHeader);
        }
        if (mMetadataContentHeader != null) {
            if (!nativeHeader && available) mMetadataContentHeader.anchorAfter(mBinding.episode);
            mMetadataContentHeader.setMetadataPersonRouter(person -> mMetadataSession != null && mMetadataSession.showPerson(person));
            mMetadataContentHeader.refreshTheme();
            mMetadataContentHeader.setMetadataContent(mMetadataContent);
            mMetadataContentHeader.getHeaderRoot().setVisibility(!nativeHeader && available ? View.VISIBLE : View.GONE);
        }
    }

    private void clearMetadataContent() {
        applyMetadataComments(MetadataCommentsState.INACTIVE);
        applyMetadataContent(MetadataDetailContent.EMPTY);
    }

    private boolean isMetadataSessionBound() {
        return metadataEligible() && mMetadataSession != null && mMetadataSession.isBound();
    }

    private boolean metadataEligible() {
        return mVod != null && getSite() != null && !SiteApi.PUSH.equals(getKey())
                && !AudioUtil.isAudioSiteEnabled(getKey()) && !isShortDramaSession() && !isAudioOnly()
                && !getIntent().getBooleanExtra("cast", false);
    }

    private void bindMetadata(Vod item) {
        resetMetadata();
        DetailMetadata raw = MetadataAccess.fromVod(item);
        mRawDetailMetadata = raw;
        if (mMetadataSession == null) return;
        if (!metadataEligible()) { mMetadataSession.reset(); return; }
        mMetadataSession.bind(MetadataAccess.currentResource(getKey(), getId()), MetadataAccess.query(item), raw, null);
        refreshMetadataContent();
    }

    private void showMetadataMatch() {
        if (!metadataEligible() || mMetadataSession == null || !mMetadataSession.isBound()) return;
        mMetadataSession.showMatchDialog(canUseManualTmdbMatch() ? this::applyMetadataTmdbMatch : null);
    }

    private boolean canUseManualTmdbMatch() {
        return !runtimeSourceOnly && mTmdbUIAdapter != null && mTmdbUIAdapter.isReady() && isTmdbSourceEnabled();
    }

    private boolean applyMetadataTmdbMatch(TmdbItem item) {
        if (!canUseManualTmdbMatch()) return false;
        applyManualTmdb(item);
        return true;
    }

    private void resetMetadata() {
        clearMetadataContent();
        if (mMetadataSession != null) mMetadataSession.reset();
        refreshMetadataContent();
        restoreMetadataViews();
        mMetadataOverlay = null;
        mRawDetailMetadata = DetailMetadata.EMPTY;
        if (mMetadataMatchButton != null) mMetadataMatchButton.setVisibility(View.GONE);
    }

    private void restoreMetadataViews() {
        for (Runnable restore : mMetadataRestore) restore.run();
        mMetadataRestore.clear();
    }

    private void overlayMetadataText(TextView view, String text) {
        if (view == null) return;
        CharSequence old = view.getText();
        int visibility = view.getVisibility();
        mMetadataRestore.add(() -> { view.setText(old); view.setVisibility(visibility); });
        view.setText(text);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void overlayMetadataImage(View root, int id, String url) {
        ImageView view = root.findViewById(id);
        if (view == null || url.isEmpty()) return;
        Drawable previous = view.getDrawable();
        mMetadataRestore.add(() -> { com.bumptech.glide.Glide.with(this).clear(view); view.setImageDrawable(previous); });
        ImgUtil.load("", url, view);
    }

    private String metadataRatingText(DetailMetadata metadata) {
        StringBuilder text = new StringBuilder();
        for (DetailMetadata.Rating rating : metadata.ratings()) {
            if (text.length() > 0) text.append("\n");
            int label = switch (rating.source()) {
                case TMDB -> R.string.metadata_match_source_tmdb;
                case DOUBAN -> R.string.metadata_match_source_douban;
                case BANGUMI -> R.string.metadata_match_source_bangumi;
                    case IMDB -> R.string.metadata_rating_imdb;
            };
            text.append(getString(label)).append(" ")
                    .append(java.math.BigDecimal.valueOf(rating.value()).stripTrailingZeros().toPlainString())
                    .append("/").append(rating.scale());
        }
        return text.toString();
    }

    private String metadataFusionSubtitle(TextView view, DetailMetadata metadata) {
        String legacy = view.getText().toString();
        for (DetailMetadata.Rating rating : metadata.ratings()) {
            if (rating.source() != DetailMetadata.RatingSource.TMDB) continue;
            List<String> parts = new ArrayList<>();
            for (String part : legacy.split(" · ")) if (!part.startsWith("评分 ")) parts.add(part);
            legacy = TextUtils.join(" · ", parts);
            break;
        }
        return legacy;
    }

    private void allowMetadataRatingLines(TextView view) {
        if (view != mBinding.other) return;
        // Before API 29 this exact view is singleLine=true in every activity_video layout.
        boolean horizontalScrolling = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? view.isHorizontallyScrollable() : true;
        int maxLines = view.getMaxLines();
        android.text.method.TransformationMethod transformation = view.getTransformationMethod();
        mMetadataRestore.add(() -> {
            view.setMaxLines(maxLines);
            view.setHorizontallyScrolling(horizontalScrolling);
            view.setTransformationMethod(transformation);
        });
        view.setMaxLines(Integer.MAX_VALUE);
        view.setHorizontallyScrolling(false);
        view.setTransformationMethod(null);
    }

    private boolean matchesMetadataRatingSource(String label, DetailMetadata.RatingSource source) {
        return switch (source) {
            case TMDB -> "TMDB".equalsIgnoreCase(label);
            case DOUBAN -> "豆瓣".equals(label) || "Douban".equalsIgnoreCase(label);
            case BANGUMI -> "Bangumi".equalsIgnoreCase(label);
            case IMDB -> "IMDB".equalsIgnoreCase(label);
        };
    }

    private void suppressMetadataRatingChip(View child, DetailMetadata metadata) {
        String label = "";
        if (child instanceof TextView text) {
            label = text.getText().toString().split(" ★ ", 2)[0];
        } else if (child instanceof ViewGroup group && group.getChildCount() > 0
                && group.getChildAt(0) instanceof TextView text) {
            label = text.getText().toString();
        }
        if ("IMDB".equalsIgnoreCase(label) && isMetadataSessionBound()) {
            int visibility = child.getVisibility();
            mMetadataRestore.add(() -> child.setVisibility(visibility));
            child.setVisibility(View.GONE);
            return;
        }
        for (DetailMetadata.Rating rating : metadata.ratings()) {
            if (!matchesMetadataRatingSource(label, rating.source())) continue;
            int visibility = child.getVisibility();
            mMetadataRestore.add(() -> child.setVisibility(visibility));
            child.setVisibility(View.GONE);
            break;
        }
    }

    private void suppressMetadataRatingChips(View root, DetailMetadata metadata) {
        ViewGroup container = root.findViewById(R.id.tmdbOmdbRatings);
        if (container == null) return;
        for (int i = 0; i < container.getChildCount(); i++)
            suppressMetadataRatingChip(container.getChildAt(i), metadata);
        container.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override public void onChildViewAdded(View parent, View child) {
                suppressMetadataRatingChip(child, metadata);
            }
            @Override public void onChildViewRemoved(View parent, View child) { }
        });
        mMetadataRestore.add(() -> container.setOnHierarchyChangeListener(null));
    }

    private void applyMetadataOverlay(DetailMetadata metadata) {
        restoreMetadataViews();
        mMetadataOverlay = metadata;
        refreshMetadataContent();
        if (metadata == null || !metadataEligible()) return;
        DetailMetadata display = metadata;
        StringBuilder other = new StringBuilder();
        if (display.year() > 0) other.append(getString(R.string.detail_year, String.valueOf(display.year()))).append("  ");
        if (!display.region().isEmpty()) other.append(getString(R.string.detail_area, display.region())).append("  ");
        if (!display.genre().isEmpty()) other.append(getString(R.string.detail_type, display.genre()));
        String rating = metadataRatingText(display);
        if (!shouldUseTmdbDetailLayout()) {
            overlayMetadataText(mBinding.name, display.title());
            overlayMetadataText(mBinding.content, display.overview());
            overlayMetadataText(mBinding.actor, display.actors().isEmpty() ? "" : getString(R.string.detail_actor, display.actors()));
            overlayMetadataText(mBinding.director, display.directors().isEmpty() ? "" : getString(R.string.detail_director, display.directors()));
            overlayMetadataText(mBinding.other, (other + "\n" + rating).trim());
            if (!rating.isEmpty()) allowMetadataRatingLines(mBinding.other);
            int visibility = mBinding.contentLayout.getVisibility();
            mMetadataRestore.add(() -> mBinding.contentLayout.setVisibility(visibility));
            mBinding.contentLayout.setVisibility(display.overview().isEmpty() ? View.GONE : View.VISIBLE);
        } else if (shouldUseTmdbTabletWideLayout()) {
            overlayMetadataText(mBinding.name, display.title());
            overlayMetadataText(mBinding.other, other.toString().trim());
        }
        if (mTmdbHeaderView != null && mTmdbHeaderView.getHeaderRoot() != null && mTmdbHeaderView.getHeaderRoot().getVisibility() == View.VISIBLE) {
            View root = mTmdbHeaderView.getHeaderRoot();
            overlayMetadataText(root.findViewById(R.id.tmdbTitle), display.title());
            overlayMetadataText(root.findViewById(R.id.tmdbFusionTitle), display.title());
            overlayMetadataText(root.findViewById(R.id.tmdbMeta), other.toString().trim());
            overlayMetadataText(root.findViewById(R.id.tmdbGenres), display.genre());
            String summary = display.overview();
            if (!display.actors().isEmpty()) summary += "\n" + getString(R.string.detail_actor, display.actors());
            if (!display.directors().isEmpty()) summary += "\n" + getString(R.string.detail_director, display.directors());
            overlayMetadataText(root.findViewById(R.id.tmdbOverview), summary.trim());
            overlayMetadataText(root.findViewById(R.id.tmdbFusionOverview), summary.trim());
            if (!rating.isEmpty()) {
                View fusion = root.findViewById(R.id.tmdbFusionInfoCard);
                if (fusion != null && fusion.getVisibility() == View.VISIBLE) {
                    TextView subtitle = root.findViewById(R.id.tmdbFusionSubtitle);
                    if (subtitle != null) overlayMetadataText(subtitle, metadataFusionSubtitle(subtitle, display));
                }
                mTmdbHeaderView.setMetadataRatings(display);
                mMetadataRestore.add(() -> mTmdbHeaderView.setMetadataRatings(null));
                suppressMetadataRatingChips(root, display);
            }
            overlayMetadataImage(root, R.id.tmdbPoster, display.poster());
            overlayMetadataImage(root, R.id.tmdbFusionPoster, display.poster());
            overlayMetadataImage(root, R.id.tmdbBackdrop, display.backdrop());
        }
    }

    private void setOriginalEnhancedActionVisibility(boolean hide) {
        mBinding.actionRow.setVisibility(hide ? View.GONE : View.VISIBLE);
        refreshMetadataContent();
    }

    private void setText(TextView view, int resId, String text) {
        if (TextUtils.isEmpty(text) && resId > 0) {
            // 带标签的字段渲染出来的是 getString(resId, "")，即「导演：」这种非空串；而
            // setNativeDetailInfoVisible(true) 又按可见性批量翻开，于是值缺失时详情页会留下
            // 只有标签、后面什么都没有的空行（用户截图所见）。先清文本再隐藏，两者一起才干净。
            view.setText(null);
            view.setTag(R.id.tag_click_link, null);
            view.setVisibility(View.GONE);
            CustomMovement.bind(view);
            return;
        }
        if (TextUtils.isEmpty(text) && !TextUtils.isEmpty(view.getText())) return;
        // 原始文本（含 [a=cr:]）留在 tag 上：buildClickable 会把标记换成 span，渲染后的文本里
        // 已经找不到标记，hasClickLink() 只能靠这里判断这一行到底有没有源站超链接。
        view.setTag(R.id.tag_click_link, text);
        view.setText(Sniffer.buildClickable(resId > 0 ? getString(resId, text) : text, this::clickableSpan), TextView.BufferType.SPANNABLE);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        if (view == mBinding.content) setContentVisible();
        // 超链接沿用线路/剧集选中态的金黄色（selector_video_text 用的就是 yellow_500），
        // 而不是白色——源站提供的演员/导演超链接要能一眼看出可点。
        view.setLinkTextColor(isRuntimeFusionMode() && isFusionLightTheme() ? 0xFF1D8F5A : com.github.bassaer.library.MDColor.YELLOW_500);
        CustomMovement.bind(view);
        bindExpandableDetailLine(view);
    }

    /**
     * 演员/导演行：名字多到一行放不下时，尾部超链接会被省略号截掉、点不到。
     * 折叠成单行、末尾留一个可点的省略号，点它弹窗看完整名单（不撑开详情页布局）；
     * 名字本身的源站超链接原样保留，点名字仍然跳转。
     */
    private void bindExpandableDetailLine(TextView view) {
        if (view != mBinding.actor && view != mBinding.director) return;
        DetailLineFolder.remember(view);
        Object tag = view.getTag(R.id.tag_collapsed_max_lines);
        int collapsed = tag instanceof Integer ? (Integer) tag : Math.max(1, view.getMaxLines());
        view.setTag(R.id.tag_collapsed_max_lines, collapsed);
        // 宽度要等布局完成，post 一次；换片刷新时再用最新文本重建
        view.post(() -> DetailLineFolder.collapse(view, collapsed, view == mBinding.director));
    }

    private void setContentVisible() {
        // TMDB 模式下不显示原生简介区域（原生预览阶段除外）
        boolean tmdbMode = shouldUseTmdbDetailLayout() && !mNativePreviewShown;
        if (tmdbMode) {
            mBinding.contentLayout.setVisibility(View.GONE);
        } else {
            mBinding.contentLayout.setVisibility(mBinding.content.getVisibility());
        }
    }

    private ClickableSpan clickableSpan(Result result) {
        return new ClickableSpan() {
            @Override
            public void onClick(@NonNull View view) {
                FolderActivity.start(getActivity(), getKey(), result);
                // 不再借跳转把这一行撑成多行：详情页布局会整体下移，完整名单走省略号弹窗
                setRedirect(true);
            }
        };
    }

    private void setOther(TextView view, Vod item, boolean partial) {
        if (!partial || !item.getYear().isEmpty()) mDetailYear = item.getYear();
        if (!partial || !item.getArea().isEmpty()) mDetailArea = item.getArea();
        if (!partial || !item.getTypeName().isEmpty()) mDetailTypeName = item.getTypeName();
        StringBuilder sb = new StringBuilder();
        if (!TextUtils.isEmpty(mDetailYear)) sb.append(getString(R.string.detail_year, mDetailYear)).append("  ");
        if (!TextUtils.isEmpty(mDetailArea)) sb.append(getString(R.string.detail_area, mDetailArea)).append("  ");
        if (!TextUtils.isEmpty(mDetailTypeName)) sb.append(getString(R.string.detail_type, mDetailTypeName)).append("  ");
        view.setVisibility(sb.length() == 0 ? View.GONE : View.VISIBLE);
        view.setText(Util.substring(sb.toString(), 2));
    }

    private void applyTmdbEpisodeTitles(Vod vod) {
        java.util.Map<Integer, String> titles = getEpisodeTitles();
        if (vod == null || titles.isEmpty() || vod.getFlags() == null) return;
        int applied = 0;
        boolean includeFileSize = Setting.isTmdbEpisodeFileSize();
        for (Flag flag : vod.getFlags()) {
            for (Episode episode : flag.getEpisodes()) {
                String title = titles.get(episode.getNumber());
                if (android.text.TextUtils.isEmpty(title)) continue;
                String displayName = EpisodeTitleFormatter.withSourceFileSize(episode.getName(), EpisodeTitleFormatter.formatTmdbTitle(episode.getNumber(), title), includeFileSize);
                if (android.text.TextUtils.equals(episode.getDisplayName(), displayName)) continue;
                episode.setDisplayName(displayName);
                applied++;
            }
        }
        // 原来每集打一行日志，一部几十集的剧就是几十行主线程 logcat；合并成一行。
        if (applied > 0) Log.d("VideoActivity", "applyTmdbEpisodeTitles applied=" + applied + "/" + titles.size());
    }

    /**
     * intent 里的集数标题在 Activity 生命周期内是不变量：只有 onNewIntent 的 putExtras 会换掉它。
     * 但一次进入播放页这个方法会被 setDetail / 身份解析 / 历史标题解析各调一次（设备实测 3 次），
     * 每次 getStringArrayListExtra 都是一次 Parcelable 反序列化，原来还各打一行日志。
     * 这里缓存结果，由 onNewIntent 在 putExtras 之后失效。
     */
    private java.util.Map<Integer, String> getEpisodeTitles() {
        if (episodeTitlesReady) return episodeTitles;
        java.util.Map<Integer, String> titles = new java.util.HashMap<>();
        java.util.ArrayList<String> values = episodeTitleValues();
        if (values != null) {
            for (String value : values) {
                String[] parts = value.split("\t", 2);
                if (parts.length != 2 || android.text.TextUtils.isEmpty(parts[1])) continue;
                try {
                    titles.put(Integer.parseInt(parts[0]), parts[1]);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        episodeTitles = titles;
        episodeTitlesReady = true;
        return titles;
    }

    private java.util.ArrayList<String> episodeTitleValues() {
        if (!episodeTitleValuesReady) {
            episodeTitleValues = getIntent().getStringArrayListExtra("tmdb_episode_titles");
            episodeTitleValuesReady = true;
        }
        return episodeTitleValues;
    }

    private void invalidateEpisodeTitlesCache() {
        episodeTitleValuesReady = false;
        episodeTitleValues = null;
        episodeTitlesReady = false;
        episodeTitles = null;
    }

    private boolean isIntentTmdbPlayback() {
        java.util.ArrayList<String> values = episodeTitleValues();
        return values != null && !values.isEmpty();
    }

    private void getPlayer(Flag flag, Episode episode) {
        getPlayer(flag, episode, null);
    }

    private String prepareVodEpisodeUi(Flag flag, Episode episode) {
        invalidateAutoDanmaku();
        // 每一次新的起播都从「还没降过档」开始计数：降档次数只约束同一首歌的连续失败，
        // 不能跟着上一首的失败一路背下去，否则换一首后连一次降档机会都不给。
        qualityDowngradeSteps = 0;
        mPendingPlayerResult = null;
        publishPluginEpisodeContext(episode);
        mBinding.control.title.setText(getPlaybackControlTitle(episode));
        playerStartTime = System.currentTimeMillis();
        beginPlayHealth();
        String playFlag = getEpisodePlayFlag(flag, episode);
        String previousEpisodeKey = Objects.toString(mPlaybackEpisodeKey, "");
        mPlaybackEpisodeKey = audioQueueEpisodeKey(episode);
        mPlaybackArtwork.clear();
        mSkipKaraokeTrackAutoLoad = isMusicLike() && !TextUtils.isEmpty(previousEpisodeKey) && !TextUtils.equals(previousEpisodeKey, mPlaybackEpisodeKey);
        mInlineLyrics = getEpisodeInlineLyrics(episode);
        applyPlaybackArtwork(episode);
        clearLyrics();
        clearKaraokeState();
        if (shouldUseImmersiveAudio()) setAudioStageVisible(true);
        return playFlag;
    }

    /**
     * 集地址本身就是图片时，直接在预览小窗显示这一张，不建播放器、不请求播放内容。
     *
     * <p>这是图集线路的源头拦截：插件把「图1..图N」当成普通剧集下发，若等到 playerContent
     * 返回再判定，期间已经建了播放器、按「一集」起了进度与自动连播；而图片本身不需要嗅探/解析，
     * 先请求一遍只会让预览窗白转一次圈。
     */
    private boolean applyPictureEpisode(Flag flag, Episode episode) {
        if (flag == null || episode == null || !PictureUtil.isPictureUrl(episode.getUrl())) return false;
        List<Episode> items = getCurrentEpisodeItems();
        if (items == null || items.isEmpty()) items = flag.getEpisodes();
        mPictureEpisodes = items;
        mPictureIndex = Math.max(getSelectedEpisodePosition(items), 0);
        mPictureTotal = Math.max(items.size(), 1);
        mPictureUrl = PictureUtil.stripHeaders(episode.getUrl());
        mPictureHeaders = new HashMap<>(PictureUtil.inlineHeaders(episode.getUrl()));
        updateHistory(episode);
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mBinding.swipeLayout.setRefreshing(false);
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
        mBinding.swipeLayout.setRefreshing(false);
        stopPlayback();
        enterPictureMode(mPictureUrl, mPictureHeaders, items.get(mPictureIndex).getDisplayName(), mPictureIndex, mPictureTotal);
        SpiderDebug.log("picture", "reopen comic index=%d/%d url=%s", mPictureIndex + 1, mPictureTotal, mPictureUrl);
        return true;
    }

    private void getPlayer(Flag flag, Episode episode, SiteApi.PreparedVodPlayer prepared) {
        if (reopenResolvedComic(flag, episode)) return;
        String playFlag = prepareVodEpisodeUi(flag, episode);
        // 集地址本身就是图片：直接进看图预览，不再请求 playerContent（图不需要嗅探，只会白转圈）
        if (applyPictureEpisode(flag, episode)) return;
        SpiderDebug.log("video-flow", "player start key=%s flag=%s episode=%s url=%s", getKey(), playFlag, episode.getName(), episode.getUrl());
        if (!beginPlayerContentRequest(getKey(), playFlag, episode.getUrl())) return;
        mPlaybackFlagKey = playbackFlagKey(flag);
        if (isOriginSession()) {
            if (!mOrigin.requestPlay(flag, episode)) {
                invalidatePlayerContent();
                showOriginError("原源会话已结束，请返回后重新打开");
                return;
            }
        } else if (prepared == null) {
            mViewModel.playerContent(getKey(), playFlag, episode.getUrl(), applyHistoryPlayerKernel(episode.getUrl()));
        } else {
            mViewModel.playerContent(getKey(), playFlag, episode.getUrl(), applyHistoryPlayerKernel(episode.getUrl()), prepared);
        }
        mBinding.control.title.setSelected(true);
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
            com.fongmi.android.tv.bean.TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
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

    /**
     * 发起一次取流请求。
     *
     * <p>取流请求只有一个取消点，就在这里：同目标（key + 线路 + 集地址）已在解析中且还在时间窗内时
     * 直接复用，不再取消重发。理由见 {@code playerContentPending}。返回 false 表示「这次没有发起新的
     * 请求」，调用方必须就地收手，别再往下走起播流程。
     */
    private boolean beginPlayerContentRequest(String key, String flag, String episode) {
        if (playerContentPending
                && System.currentTimeMillis() - playerContentStartedAt <= SAME_TARGET_REUSE_WINDOW_MS
                && TextUtils.equals(key, playerContentKey)
                && TextUtils.equals(flag, playerContentFlag)
                && TextUtils.equals(episode, playerContentEpisode)) {
            SpiderDebug.log("video-flow", "同一目标取流在途，复用不重发 key=%s flag=%s episode=%s caller=%s",
                    key, flag, briefForLog(episode), callerOf("beginPlayerContentRequest"));
            return false;
        }
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        mPendingPlayerResult = null;
        invalidatePlayerContent();
        playerContentKey = key;
        playerContentFlag = flag;
        playerContentEpisode = episode;
        playerContentPending = true;
        playerContentStartedAt = System.currentTimeMillis();
        return true;
    }

    /** 只给日志用：这是「谁触发了这个入口」，用来区分手指点的和内部回调自动跑的。 */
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
        mBinding.control.title.setText(getPlaybackControlTitle(current));
        mBinding.control.title.setSelected(true);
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
        playerContentPending = false;
        playerContentStartedAt = 0;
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
        decodeSwitchRequestId++;
        playerContentPending = false;
        playerContentStartedAt = 0;
        playerContentKey = "";
        playerContentFlag = "";
        playerContentEpisode = "";
        mPlaybackFlagKey = "";
        decodeSwitchRefreshing = false;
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
        if (!playerContentPending || target == null) return false;
        if (System.currentTimeMillis() - playerContentStartedAt > SAME_TARGET_REUSE_WINDOW_MS) return false;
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

    private int beginPlayerContentSwitch(int requestId, String key, String flag, String episode) {
        playerContentGeneration++;
        playerContentRequestId = requestId;
        playerContentKey = key;
        playerContentFlag = flag;
        playerContentEpisode = episode;
        return playerContentGeneration;
    }

    private boolean isCurrentPlayerContentRequest(int requestId, int generation,
                                                   String key, String flag, String episode) {
        return !isFinishing() && !isDestroyed()
                && requestId == playerContentRequestId
                && generation == playerContentGeneration
                && isCurrentPlayerContentContext(key, flag, episode);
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

    private void setPlayer(Result result) {
        if (result == null) return;
        // 结果到了，这一轮取流就算收工；后面的复用判据不能还认为请求在途。
        playerContentPending = false;
        playerContentStartedAt = 0;
        boolean prepared = mVodEpisodeQueue.isApplying(result) || result == mApplyingOffsetPreloadResult;
        if (prepared && (service() == null || !player().isCurrentVodResult(result))) return;
        invalidateAutoDanmaku();
        if (result == null || isFinishing() || isDestroyed()) return;
        if (service() == null) {
            mPendingPlayerResult = result;
            return;
        }
        SpiderDebug.log("video-flow", "player finish cost=%dms useParse=%s multi=%s msg=%s", System.currentTimeMillis() - playerStartTime, result.shouldUseParse(), result.getUrl().isMulti(), result.getMsg());
        // XBPQ 漫画（content 是图片地址数组）：当成一条「图集」线路走同一套看图链路
        if (applyXbpqComic(result)) return;
        // 小说正文（content 是文本）：小窗预览正文，点小窗进全屏阅读器，同样不建播放器
        if (applyXbpqNovel(result)) return;
        // 图文帖（只有站点那句「本帖为图文」，没有视频地址）：同样走预览，不进播放器
        if (applyPictureText(result)) return;
        // 图集线路：小窗显示图片，不建播放器；点小窗进全屏看图
        SpiderDebug.log("picture", "check needParse=%s parse=%s multi=%s format=%s url=%s realUrl=%s", result.needParse(), result.shouldUseParse(), result.getUrl().isMulti(), result.getFormat(), result.getUrl().v(), result.getRealUrl());
        if (applyPicturePlayback(result)) return;
        if (result == mAppliedPlayerResult && !player().isEmpty()) return;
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
            mBinding.control.title.setText(getPlaybackControlTitle(selected));
        }
        mQualityAdapter.addAll(result);
        mQualityAdapter.setPosition(mQualityAdapter.getPosition());
        setUseParse(result.shouldUseParse());
        mBinding.swipeLayout.setRefreshing(false);
        setQualityVisible(result.getUrl().isMulti());
        if (!shouldKeepPushArtwork()) mPlaybackArtwork.set(mPlaybackEpisodeKey, result.getArtwork());
        applyPlaybackArtwork(getPlaybackEpisode());
        if (result.hasArtwork() && !shouldKeepPushArtwork()) setContextWall(getContextWall());
        if (result.hasPosition()) mHistory.setPosition(result.getPosition());
        if (result.hasDesc()) {
            setText(mBinding.content, 0, result.getDesc());
            setPlaybackLyrics(result.getDesc());
        }
        applyAudioQueueMetadata(getPlaybackEpisode());
        mBinding.control.parse.setVisibility(isFullscreen() && isUseParse() && PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE) ? View.VISIBLE : View.GONE);
        if (redirectToAudioIfNeeded(result)) return;
        List<Danmaku> siteDanmakus = result.getDanmaku();
        mInitialPlaybackPosition = resolveInitialPlaybackPosition();
        SpiderDebug.log("video-flow", "startPlayer dispatch initialPosition=%d music=%s ijk=%s", mInitialPlaybackPosition, isMusicLike(), service() != null && player().isIjk());
        if (SubtitleRestoreCoordinator.restore(mHistory, player(), result)) syncHistory();
        PlayerManager danmakuManager = player();
        String beforeTrace = danmakuManager.getPlaybackTraceId();
        if (prepared) {
            danmakuManager.setMetadata(buildMetadata());
            danmakuManager.applyPreparedVodDanmaku(result);
            searchAutoDanmaku(result, danmakuManager, com.fongmi.android.tv.player.PlaybackTrace.NONE);
            return;
        }
        if (mHistory.getPosition() > 0 || mHistory.getOpening() > 0 || isUseParse()) NextEpisodePreload.discardReady();
        startPlayer(getPlaybackKey(), result, isUseParse(), getSite().getTimeout(), buildMetadata(), mInitialPlaybackPosition);
        subtitlePlaybackSession.onPlaybackStarted(this, result);
        searchAutoDanmaku(result, danmakuManager, beforeTrace);
    }

    /** XBPQ 漫画内容：内容本身就是一串整页图片，按漫画阅读器（上下拼接长图）打开。 */
    private boolean applyXbpqComic(Result result) {
        List<String> images = com.fongmi.android.tv.utils.XbpqContentUtil.comicImages(result);
        if (images.isEmpty()) return false;
        // 注意：这里只「图集地址到手」，图还可能是 @js= 加密的整串（解密失败就是白图），
        // 所以不记可用度 —— 漫画的「能看」证据统一由漫画阅读器渲染成功那一处给。
        // 图片数组是阅读内容（海阔 type=cartoon / XBPQ 漫画）：直接进阅读器的漫画模式。
        // 阅读器里所有页按屏宽铺满、上下首尾相接排成一列连续滚动，滚到底再下滑就是下一话。
        // 以前走「小窗预览 + 横向翻页看图」那一套，两个硬伤都在这条路上：
        // 看图页是一张一屏（漫画单张常是一整条长图，被切成一屏一张就没法连着看）；
        // 小窗又把 «地址 + @js= 解密脚本» 整串当 URL 去请求，站点必回 404（表现为「这张图没加载出来」）。
        List<Episode> chapters = getCurrentEpisodeItems();
        int position = Math.max(getSelectedEpisodePosition(chapters), 0);
        if (NovelRouter.handleResult(this, getHistoryKey(), getKey(), getFlag() == null ? "" : getFlag().getFlag(),
                mHistory == null ? "" : mHistory.getVodName(), mHistory == null ? "" : mHistory.getVodPic(),
                chapters, position, result)) {
            // 交出去之后小窗必须换形态：播放器已被 stopPlayback 清空，而画面区如果只留一页黑，
            // 顶层那个加载圈（转圈 + KB/s）就没有任何人负责收——看上去正是「小窗还是视频播放器」。
            String name = chapters != null && position >= 0 && position < chapters.size() ? chapters.get(position).getDisplayName() : "";
            enterComicPreview(images, result, name, chapters, position);
            SpiderDebug.log("picture", "xbpq comic 交漫画阅读器 count=%d chapter=%d", images.size(), position + 1);
            return true;
        }
        // 阅读器不肯接（例如它刚从这一页关掉、正在压制重复拉起）：同样退回图集小窗，至少能看到第一张。
        enterComicPreview(images, result, "", chapters, position);
        SpiderDebug.log("picture", "xbpq comic fallback images=%d chapter=%d", images.size(), position + 1);
        return true;
    }

    /**
     * 漫画内容交出去（阅读器接了，或阅读器不肯接）之后，小窗统一换成「作品封面」。
     *
     * <p>两条路都要走这里，是因为两条路的共同前提都是「播放器已被清空」：此时画面区没有任何
     * 内容，加载圈也不会自己收，于是小窗看起来仍是视频播放器在缓冲。这里一次性把播放器、
     * 加载圈、错误层全都收掉，铺上作品封面，并把这一次的解析结果留住——点封面重新进阅读器。
     */
    private void enterComicPreview(List<String> images, Result result, String name, List<Episode> chapters, int position) {
        if (mBinding == null) return;
        mComicResult = result;
        mComicChapters = chapters == null ? null : new ArrayList<>(chapters);
        mComicPosition = chapters == null || position < 0 || position >= chapters.size() ? -1 : position;
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mBinding.swipeLayout.setRefreshing(false);
        stopPlayback();
        // stopPlayback 之后仍可能有只剩空的 BUFFERING 回调要把圈亮回来，所以先切形态再收圈
        enterComicCoverMode();
        hideProgress();
        hideError();
        SpiderDebug.log("picture", "comic cover name=%s images=%d chapter=%d", name, images == null ? 0 : images.size(), mComicPosition + 1);
    }

    /**
     * 漫画小窗的封面形态：显示作品封面（不是图集里的一页，所以不带「第 x/y 张」），
     * 点封面重新进阅读器 —— 与电视端详情页小窗封面同一语义。
     *
     * <p>封面取不到时只留标题、不留转圈（取图链路失败会自己把进度收掉）。
     */
    private void enterComicCoverMode() {
        String cover = mHistory == null ? "" : mHistory.getVodPic();
        // 封面不是图集里的一页：清掉图集字段，免得「阅读器拒接」时拿上一部作品的页去开全屏看图
        mPictureUrl = "";
        mPictureEpisodes = null;
        if (mPictureView == null) {
            mPictureView = new com.fongmi.android.tv.ui.custom.PictureView(this);
            mPictureView.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            mPictureView.setOnClickListener(v -> {
                // 这一层是漫画封面：点它回阅读器；只有普通图集形态才进全屏看图
                if (mComicResult != null && reopenComicReader()) return;
                openPictureFullscreen();
            });
            mBinding.video.addView(mPictureView);
        }
        mPictureView.setVisibility(View.VISIBLE);
        mBinding.exo.setVisibility(View.INVISIBLE);
        mBinding.widget.getRoot().setVisibility(View.INVISIBLE);
        mBinding.control.getRoot().setVisibility(View.GONE);
        mBinding.progress.getRoot().setVisibility(View.GONE);
        mBinding.osd.getRoot().setVisibility(View.GONE);
        mPictureView.bindCover(cover, null, mHistory == null ? "" : mHistory.getVodName());
        if (mPiP != null) mPiP.disableAutoEnter(this);
    }

    /** 点封面回阅读器：不解析、不重取详情，用当初那份结果重新拉起（与电视端封面点击同一套）。 */
    private boolean reopenComicReader() {
        Result result = mComicResult;
        if (result == null) return false;
        List<Episode> chapters = mComicChapters != null ? mComicChapters : getCurrentEpisodeItems();
        Episode current = chapters == null || mComicPosition < 0 || mComicPosition >= chapters.size() ? null : chapters.get(mComicPosition);
        boolean opened = NovelRouter.openReaderAgain(this, result, getKey(),
                getFlag() == null ? "" : getFlag().getFlag(), getId(),
                mHistory == null ? "" : mHistory.getVodName(), mHistory == null ? "" : mHistory.getVodPic(),
                current, chapters);
        SpiderDebug.log("picture", "comic cover click opened=%s", opened);
        return opened;
    }

    /**
     * 小说正文接管：XBPQ 等站点的 content 是一章正文，交给播放器只会转圈 + 空地址。
     * 这里把小窗换成正文预览，点小窗进全屏阅读器（按屏宽重新排版）。
     */
    private boolean applyXbpqNovel(Result result) {
        String text = com.fongmi.android.tv.utils.XbpqContentUtil.novelText(result);
        if (TextUtils.isEmpty(text)) return false;
        // 单页图 + 正文可能同时存在：图集优先，避免把图文混排当纯文本
        List<Episode> episodes = getCurrentEpisodeItems();
        if (episodes == null || episodes.isEmpty()) episodes = getFlag() == null ? new ArrayList<>() : getFlag().getEpisodes();
        int index = Math.max(getSelectedEpisodePosition(episodes), 0);
        mNovelResult = result;
        mNovelEpisodes = episodes;
        mNovelText = text;
        mNovelIndex = index;
        mNovelTotal = Math.max(episodes.size(), 1);
        String name = index < episodes.size() ? episodes.get(index).getDisplayName() : "";
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        mBinding.swipeLayout.setRefreshing(false);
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
     * 不报错，直接沿用小说的预览态（小窗显示说明，点小窗/集标题才进全屏阅读）。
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
        List<Episode> episodes = getCurrentEpisodeItems();
        if (episodes == null || episodes.isEmpty()) episodes = getFlag() == null ? null : getFlag().getEpisodes();
        int index = Math.max(getSelectedEpisodePosition(episodes), 0);
        String name = episodes != null && index < episodes.size() ? episodes.get(index).getDisplayName() : "";
        mNovelResult = null;   // 没有真实正文：点小窗只提示，不开阅读器
        mNovelText = notice;
        mNovelEpisodes = episodes;
        mNovelIndex = index;
        mNovelTotal = episodes == null ? 1 : Math.max(episodes.size(), 1);
        if (mViewModel != null) mViewModel.cancelPlayerContent();
        invalidatePlayerContent();
        if (mBinding != null) mBinding.swipeLayout.setRefreshing(false);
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
        // 纯文本浏览没有画面，别让系统在切后台时自动开画中画
        if (mPiP != null) mPiP.disableAutoEnter(this);
    }

    private void exitNovelPreviewMode() {
        if (mNovelView == null || mNovelView.getVisibility() != View.VISIBLE) return;
        mNovelView.setVisibility(View.GONE);
        mNovelText = "";
        mNovelResult = null;
        mBinding.exo.setVisibility(View.VISIBLE);
        mBinding.widget.getRoot().setVisibility(View.VISIBLE);
        if (mPiP != null) mPiP.restoreAutoEnter(this);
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
     * 图集线路接管（见 {@link com.fongmi.android.tv.utils.PictureUtil}）。
     *
     * <p>一条「图集」线路的每一集就是一张图，交给播放器会变成「N 集、每集 15 秒」的假剧集：
     * 加载圈、进度条、网速、「准备播放：图1」、「已经是最后一集了」全会串味。
     * 这里改成在小窗里显示这张图，点小窗进全屏看图页。
     *
     * @return true 表示本结果已由图片链路接管，调用方不要再起播
     */
    private boolean applyPicturePlayback(Result result) {
        if (!PictureUtil.isPicture(result)) {
            exitPictureMode();
            exitNovelPreviewMode();
            return false;
        }
        List<Episode> episodes = getCurrentEpisodeItems();
        if (episodes == null || episodes.isEmpty()) episodes = getFlag() == null ? List.of() : getFlag().getEpisodes();
        mPictureEpisodes = episodes;
        int index = getSelectedEpisodePosition(episodes);
        String url = PictureUtil.stripHeaders(result.getUrl().v());
        String name = index >= 0 && index < episodes.size() ? episodes.get(index).getDisplayName() : "";
        mPictureUrl = url;
        mPictureHeaders = new HashMap<>(result.getHeader());
        mPictureIndex = Math.max(index, 0);
        mPictureTotal = Math.max(episodes.size(), 1);
        mBinding.swipeLayout.setRefreshing(false);
        stopPlayback();
        enterPictureMode(url, mPictureHeaders, name, mPictureIndex, mPictureTotal);
        SpiderDebug.log("video-flow", "picture mode index=%d/%d url=%s", mPictureIndex + 1, mPictureTotal, url);
        return true;
    }

    private void enterPictureMode(String url, Map<String, String> headers, String name, int index, int total) {
        if (mPictureView == null) {
            mPictureView = new com.fongmi.android.tv.ui.custom.PictureView(this);
            mPictureView.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            mPictureView.setOnClickListener(v -> openPictureFullscreen());
            mBinding.video.addView(mPictureView);
        }
        mPictureView.setVisibility(View.VISIBLE);
        mBinding.exo.setVisibility(View.INVISIBLE);
        mBinding.widget.getRoot().setVisibility(View.INVISIBLE);
        mBinding.control.getRoot().setVisibility(View.GONE);
        mBinding.progress.getRoot().setVisibility(View.GONE);
        mBinding.osd.getRoot().setVisibility(View.GONE);
        mPictureView.bind(url, headers, name, index, total);
        // 看图形态同样要关掉系统 autoEnter，否则切后台还是会弹悬浮窗
        if (mPiP != null) mPiP.disableAutoEnter(this);
    }

    /** 回到视频链路（换到视频集/换线路）时撤掉图片层，恢复播放器相关视图。 */
    private void exitPictureMode() {
        if (mPictureView == null || mPictureView.getVisibility() != View.VISIBLE) return;
        mPictureView.setVisibility(View.GONE);
        mBinding.exo.setVisibility(View.VISIBLE);
        mBinding.widget.getRoot().setVisibility(View.VISIBLE);
        mPictureUrl = "";
        // 离开封面形态：漫画上下文一起清掉，免得后面点小窗又拉起阅读器
        mComicResult = null;
        mComicChapters = null;
        mComicPosition = -1;
        if (mPiP != null) mPiP.restoreAutoEnter(this);
    }

    private boolean isPictureMode() {
        return mPictureView != null && mPictureView.getVisibility() == View.VISIBLE;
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
     * <p>此前只换了小窗里显示的图，但选集的 selected 还停在进入全屏前的那一集：列表高亮、
     * 焦点、以及再点集标题时的「是否已在焦点上」判断全都错位（点当前看图的那集反而只切小窗，
     * 点旧集反而直接进全屏）。
     */
    private void syncEpisodeSelectionToViewer(Episode episode) {
        if (episode == null) return;
        Flag flag = getFlag();
        if (flag != null) flag.toggle(true, episode);
        EpisodeAdapter adapter = mEpisodeAdapter;
        if (adapter == null) return;
        adapter.notifyDataSetChanged();
        int position = adapter.getPosition(episode);
        if (position < 0) return;
        mBinding.episode.post(() -> scrollEpisodeToPosition(position));
        requestEpisodeFocus(position, 0);
    }

    private void requestEpisodeFocus(int position, int attempt) {
        mBinding.episode.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || !isPictureMode()) return;
            RecyclerView list = mBinding.episode;
            for (int i = 0; i < list.getChildCount(); i++) {
                View child = list.getChildAt(i);
                RecyclerView.ViewHolder holder = list.findContainingViewHolder(child);
                if (holder == null || holder.getBindingAdapterPosition() != position) continue;
                if (!child.hasFocus()) child.requestFocus();
                return;
            }
            if (attempt < 2) requestEpisodeFocus(position, attempt + 1);
        }, attempt == 0 ? 0 : 120);
    }

    private void openPictureFullscreen() {
        if (TextUtils.isEmpty(mPictureUrl)) return;
        PictureViewerActivity.start(this, getKey(), getFlag() == null ? "" : getFlag().getFlag(), mHistory == null ? "" : mHistory.getVodName(), mPictureEpisodes, mPictureIndex, mPictureUrl, mPictureHeaders);
    }

    private boolean redirectToAudioIfNeeded(Result result) {
        List<Episode> episodes = getCurrentEpisodeItems();
        boolean handled = com.fongmi.android.tv.content.ContentDispatcher.dispatchResult(this, getHistoryKey(), getKey(), getFlag().getFlag(), mHistory.getVodName(), mHistory.getVodPic(), episodes, getSelectedEpisodePosition(episodes), result, getSite().getTimeout());
        if (handled) {
            stopPlayback();
            // 阅读结果接管前台，但保留本页：一次返回回到来源播放页。
        }
        return handled;
    }

    private int danmakuTmdbId() {
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        if (item == null) item = getTmdbItem();
        return item == null ? 0 : item.getTmdbId();
    }

    private int danmakuTmdbSeasonNumber() {
        TmdbItem item = mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem();
        if (item == null) item = getTmdbItem();
        if (item == null || !item.isTv()) return 0;
        Episode episode = getEpisode();
        TmdbEpisode tmdbEpisode = episode == null ? null : episode.getTmdbEpisode();
        return tmdbEpisode == null ? 0 : tmdbEpisode.getSeasonNumber();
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
        if (item == null || mFlagAdapter.isEmpty()) return;
        int position = mFlagAdapter.indexOf(item);
        Flag resolved = mFlagAdapter.get(position < 0 ? 0 : position);
        // 海阔「懒加载线路」：详情里这条线路只有名字、剧集留空，切到它时才向站点取这一段。
        // 不取就直接绑空选集 —— 点 chip 什么都不会发生、列表也不换段（原生视图以前漏掉了这段取数）。
        // 放在最前面：取数是异步的，别先把 playId / 短剧队列这些状态改一遍再等结果。
        if (com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.needsFetch(getKey(), resolved)) {
            fetchLazyFlag(resolved);
            return;
        }
        boolean hadPlayId = !getPlayId().isEmpty();
        if (hadPlayId) {
            clearPlayId();
            mPendingExplicitEpisodeHistoryMatch = false;
        }
        invalidateShortDramaQueue("line-switch");
        // 用户亲手点了音质档：以用户为准，清掉「这个站降到某档」的自动记忆；
        // 下一次真的解不开时，错误路径会重新记住当时能播的那一档。
        if (!mProgrammaticFlagSwitch && QualityLineFallback.rank(resolved.getFlag()) > 0) {
            QualityLineFallback.clearCap(getKey());
        }
        boolean initialBinding = mEpisodeAdapter == null || mEpisodeAdapter.isEmpty();
        if (resolved.isSelected() && isPlaybackFlag(resolved) && !initialBinding && !hadPlayId) return;
        Flag previous = getFlag();
        SpiderDebug.log("playback-action", "flag switch ui=mobile site=%s from=%s to=%s fullscreen=%s", getKey(), previous == null ? "" : previous.getFlag(), resolved.getFlag(), isFullscreen());
        mFlagAdapter.setSelected(resolved);
        if (mTmdbUIAdapter != null) {mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory!=null && mHistory.isRevSort());mTmdbUIAdapter.setActiveFlag(resolved);}
        rememberFlagSelection(resolved);
        scrollToPosition(mBinding.flag, mFlagAdapter.getPosition());
        boolean deferFlagSwitch = FlagSwitchPlaybackPolicy.shouldDeferPlayback(PlayerSetting.isDeferFlagSwitchPlayback(), mProgrammaticFlagSwitch);
        mDeferFlagSwitchPlayback = deferFlagSwitch && !initialBinding;
        boolean episodeChanged = seamless(resolved);
        if (!episodeChanged) setEpisodeAdapter(resolved.getEpisodes());
        scrollEpisodeToSelected();
        setQualityVisible(false);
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
        SpiderDebug.log("hiker", "lazy flag fetch ui=mobile site=%s flag=%s", key, name);
        com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.fetch(key, vodId, flag, (target, episodes, error) -> {
            if (isFinishing() || isDestroyed()) return;
            if (episodes == null || episodes.isEmpty()) {
                SpiderDebug.log("hiker", "lazy flag failed ui=mobile site=%s flag=%s err=%s", key, name, error);
                Notify.show("这条线路没有取到剧集");
                return;
            }
            List<Episode> mine = target.getEpisodes();
            if (mine == null) {
                SpiderDebug.log("hiker", "lazy flag 无处回填 ui=mobile site=%s flag=%s episodes=%d", key, name, episodes.size());
                return;
            }
            mine.clear();
            mine.addAll(episodes);
            SpiderDebug.log("hiker", "lazy flag loaded ui=mobile site=%s flag=%s episodes=%d", key, name, mine.size());
            onItemClick(target);
        });
    }

    private void selectFlag(Flag item) {
        if (item == null || mFlagAdapter.isEmpty()) return;
        int position = mFlagAdapter.indexOf(item);
        Flag resolved = mFlagAdapter.get(position < 0 ? 0 : position);
        mFlagAdapter.setSelected(resolved);
        if (mTmdbUIAdapter != null) {
            mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory != null && mHistory.isRevSort());
            mTmdbUIAdapter.setActiveFlag(resolved);
        }
        rememberFlagSelection(resolved);
        scrollToPosition(mBinding.flag, mFlagAdapter.getPosition());
        setEpisodeAdapter(resolved.getEpisodes());
        scrollEpisodeToSelected();
        setQualityVisible(false);
    }

    private boolean onEpisodeLongClick(Episode item) {
        if(mTmdbUIAdapter!=null)mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory!=null && mHistory.isRevSort());
        if(!isTmdbSourceEnabled())return false;
        if(mTmdbUIAdapter != null && mTmdbUIAdapter.showEpisodeMatchMenu(item,()->onItemClick(item),
                ()->showEpisodeDetailDialog(item)))return true;
        showEpisodeDetailDialog(item);
        return true;
    }

    private void showEpisodeDetailDialog(Episode item) {
        List<String> photos = runtimeSourceOnly ? java.util.Collections.emptyList() : null;
        List<com.fongmi.android.tv.bean.TmdbPerson> guests = runtimeSourceOnly ? java.util.Collections.emptyList() : null;
        com.fongmi.android.tv.ui.dialog.EpisodeDetailDialog.show(this, item, getSite(), photos, guests);
    }

    @Override
    public void onItemClick(Episode item) {
        // 预览小窗里点集标题：只有「点的就是当前选中那一集」（焦点已经在它上面）才直接进全屏；
        // 点其它集仍然只是在小窗里切换，并把焦点移过去。否则一次点击跳两级，还会因为选中集
        // 尚未切换而永远停在前一张。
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
        // 图集集「一张图就是一集」：不进全屏横屏，也不弹「准备播放」——点它只是在预览窗换一张图
        if (!PictureUtil.isPictureUrl(item == null ? "" : item.getUrl()) && shouldEnterFullscreen(item)) return;
        selectEpisode(item, true, true);
    }

    private void selectEpisode(Episode item, boolean manualStart) {
        selectEpisode(item, manualStart, true);
    }

    private void selectEpisode(Episode item, boolean manualStart, boolean allowFullscreen) {
        if (SpiderDebug.isEnabled()) SpiderDebug.log("video-episode", "selectEpisode caller=%s manualStart=%b name=%s url=%s",
                callerOf("selectEpisode"), manualStart, item == null ? null : item.getName(), item == null ? null : briefForLog(item.getUrl()));
        if (!getPlayId().isEmpty()) {
            mPendingExplicitEpisodeHistoryMatch = true;
            clearPlayId();
        } else if (allowFullscreen && !mPendingExplicitEpisodeHistoryMatch && shouldEnterFullscreen(item)) {
            return;
        }
        // 点的就是正在解析的这一集：在途请求已经代表了这个目标，再取消重发起只会把它作废。
        // 但要记住「这次是用户手动要播」，结果落地时仍按手动起播处理。
        if (sameTargetRequestInFlight(item, "selectEpisode")) {
            if (manualStart && player() != null) player().requestManualEpisodeStart();
            return;
        }
        invalidateShortDramaQueue("manual-episode");
        syncCurrentAudioPlaylistMetadata();
        Flag flag = getFlag();
        if (mFlagAdapter != null) mFlagAdapter.toggle(item);
        if (flag != null) setEpisodeAdapter(flag.getEpisodes());
        applyAudioQueueMetadata(item);
        if (isFullscreen() && !PictureUtil.isPictureUrl(item.getUrl())) Notify.show(getString(R.string.play_ready, item.getName()));
        loadTmdbRelatedVideosForCurrentEpisode();
        if (manualStart && player() != null) player().requestManualEpisodeStart();
        onRefresh();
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
        invalidateShortDramaQueue("reader-episode");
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

    @Override
    public void onItemClick(EpisodeGroupAdapter.Group item) {
        mEpisodeGroupAdapter.setSelected(item);
        if (shouldUseEpisodeRangePaging(getCurrentEpisodeItems())) {
            setEpisodeItems(getCurrentEpisodeItems());
            mBinding.episode.post(() -> scrollEpisodeToPosition(0));
        } else {
            scrollEpisodeToPosition(item.start);
        }
        scrollToPosition(mBinding.episodeGroup, mEpisodeGroupAdapter.getPosition());
    }

    @Override
    public void onItemClick(Result result) {
        invalidateShortDramaQueue("quality");
        updateActionQuality(result);
        PlayerManager manager = service() != null ? player() : null;
        String beforeTrace = manager != null ? manager.getPlaybackTraceId() : null;
        beginPlayHealth();
        // 切清晰度也会重建 spec，字幕列表跟着重置，所以这里同样要恢复一次。
        if (SubtitleRestoreCoordinator.restore(mHistory, player(), result)) syncHistory();
        startPlayer(getHistoryKey(), result, isUseParse(), getSite().getTimeout(), buildMetadata());
        subtitlePlaybackSession.onPlaybackStarted(this, result);
        if (manager != null) searchAutoDanmaku(result, manager, beforeTrace);
    }

    @Override
    public void onItemClick(Vod item) {
        setAutoMode(false);
        applySearchArtwork(item);
        getDetail(item);
    }

    @Override
    public void onItemClick(Parse item) {
        invalidateShortDramaQueue("parse");
        setParse(item);
        onRefresh();
    }

    private void setParse(Parse item) {
        invalidateAutoDanmaku();
        mPendingPlayerResult = null;
        VodConfig.get().setParse(item);
        notifyItemChanged(mBinding.control.parse, mParseAdapter);
    }

    private void setEpisodeAdapter(List<Episode> items) {
        updateEpisodeSeasonContext();
        int size = items.size();
        boolean useTmdbCard = shouldUseTmdbEpisodeCards(items);
        PlayerButtonSetting.apply(mBinding.control.action.episodes, PlayerButtonSetting.EPISODES, size >= 2);
        PlayerButtonSetting.apply(mBinding.control.action.next, PlayerButtonSetting.NEXT, size >= 2);
        PlayerButtonSetting.apply(mBinding.control.action.prev, PlayerButtonSetting.PREV, size >= 2);
        applyActionButtonVisibility();
        // 中间悬浮的上集/下集按钮只根据集数显示，不受底部动作栏设置影响。
        mBinding.control.next.setVisibility(size < 2 ? View.GONE : View.VISIBLE);
        mBinding.control.prev.setVisibility(size < 2 ? View.GONE : View.VISIBLE);
        mBinding.reverse.setVisibility(size < 2 ? View.GONE : View.VISIBLE);
        updateEpisodeReverseButton();
        if (shouldUseUpstreamNativeEpisodeModule()) {
            setUpstreamNativeEpisodeItems(items);
            return;
        }
        mEpisodeAdapter.setUseTmdbCard(useTmdbCard);
        boolean showViewMode = size > 1;
        if (showViewMode) mEpisodeGridMode = Setting.getTmdbEpisodeGridMode();
        if (!showViewMode) mEpisodeGridMode = true;
        updateEpisodeViewModeButton();
        updateEpisodeFileNameButton();
        android.util.Log.d("VideoActivity", "setEpisodeAdapter - showViewMode=" + showViewMode + ", useTmdbCard=" + useTmdbCard + ", size=" + size);
        if (mBinding.episodeViewMode != null) mBinding.episodeViewMode.setVisibility(showViewMode ? View.VISIBLE : View.GONE);
        if (mBinding.episodeFileName != null) {
            mBinding.episodeFileName.setVisibility(showViewMode ? View.VISIBLE : View.GONE);
            android.util.Log.d("VideoActivity", "episodeFileName visibility set to " + (showViewMode ? "VISIBLE" : "GONE"));
        }
        mBinding.episode.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        mBinding.more.setVisibility(View.GONE);
        int maxGroupSize = shouldUseTmdbDetailLayout() ? EpisodeRangePolicy.CARD_PAGE_MAX_SIZE : 0;
        List<EpisodeGroupAdapter.Group> groups = EpisodeGroupAdapter.build(size, getSelectedEpisodePosition(items), mHistory != null && mHistory.isRevSort(), maxGroupSize);
        mEpisodeGroupAdapter.addAll(groups);
        updateEpisodeGroupVisibility();
        setEpisodeItems(items, useTmdbCard);
        mBinding.episode.post(this::updateEpisodeViewportHeight);
    }

    private boolean shouldUseUpstreamNativeEpisodeModule() {
        return isRuntimeDirectMode() && !isTmdbMode();
    }

    private void setUpstreamNativeEpisodeItems(List<Episode> items) {
        int size = items.size();
        mEpisodeGridMode = Setting.getTmdbEpisodeGridMode();
        mEpisodeAdapter.setUseTmdbCard(false);
        updateEpisodeViewModeButton();
        updateEpisodeFileNameButton();
        if (mBinding.episodeViewMode != null) mBinding.episodeViewMode.setVisibility(size > 1 ? View.VISIBLE : View.GONE);
        if (mBinding.episodeFileName != null) mBinding.episodeFileName.setVisibility(size > 1 ? View.VISIBLE : View.GONE);
        mBinding.episode.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        mBinding.more.setVisibility(View.GONE);
        List<EpisodeGroupAdapter.Group> groups = EpisodeGroupAdapter.build(size, getSelectedEpisodePosition(items), mHistory != null && mHistory.isRevSort());
        mEpisodeGroupAdapter.addAll(groups);
        mBinding.episodeGroup.setVisibility(groups.size() > 1 ? View.VISIBLE : View.GONE);
        setEpisodeItems(items, false);
        mBinding.episode.post(this::updateEpisodeViewportHeight);
    }

    private void updateEpisodeGroupVisibility() {
        if (mEpisodeGroupAdapter == null) return;
        boolean visible = EpisodeDisplayPolicy.shouldShowEpisodeGroup(mEpisodeGroupAdapter.getItemCount(), shouldUseTmdbDetailLayout());
        mBinding.episodeGroup.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void syncEpisodeGroupByScroll() {
        if (shouldUseEpisodeRangePaging(getCurrentEpisodeItems())) return;
        RecyclerView.LayoutManager manager = mBinding.episode.getLayoutManager();
        if (!(manager instanceof GridLayoutManager)) return;
        int position = getEpisodeGroupSyncPosition((GridLayoutManager) manager);
        if (position == RecyclerView.NO_POSITION) return;
        selectEpisodeGroupByPosition(position);
    }

    private int getEpisodeGroupSyncPosition(GridLayoutManager manager) {
        if (!mBinding.episode.canScrollVertically(1) && mBinding.episode.canScrollVertically(-1)) {
            return manager.findLastVisibleItemPosition();
        }
        return manager.findFirstVisibleItemPosition();
    }

    private void selectEpisodeGroupByPosition(int position) {
        if (mEpisodeGroupAdapter == null || mEpisodeGroupAdapter.isEmpty()) return;
        int current = mEpisodeGroupAdapter.getPosition();
        List<EpisodeGroupAdapter.Group> groups = mEpisodeGroupAdapter.getItems();
        for (int i = 0; i < groups.size(); i++) {
            EpisodeGroupAdapter.Group group = groups.get(i);
            if (position < group.start || position >= group.end) continue;
            if (i != current) {
                mEpisodeGroupAdapter.setSelected(group);
                mBinding.episodeGroup.scrollToPosition(i);
            }
            return;
        }
    }

    private void scrollEpisodeToPosition(int position) {
        RecyclerView.LayoutManager manager = mBinding.episode.getLayoutManager();
        if (manager instanceof GridLayoutManager) {
            int rowStart = getEpisodeRowStart((GridLayoutManager) manager, position);
            int offset = rowStart >= ((GridLayoutManager) manager).getSpanCount() ? -ResUtil.dp2px(4) : 0;
            ((GridLayoutManager) manager).scrollToPositionWithOffset(rowStart, offset);
        }
        else mBinding.episode.scrollToPosition(position);
    }

    private void scrollEpisodeToSelected() {
        mBinding.episode.post(() -> scrollEpisodeToPosition(mEpisodeAdapter.getPosition()));
    }

    private int getEpisodeRowStart(GridLayoutManager manager, int position) {
        int span = Math.max(1, manager.getSpanCount());
        return Math.max(0, position - position % span);
    }

    private void setEpisodeItems(List<Episode> items) {
        setEpisodeItems(items, shouldUseTmdbEpisodeCards(items));
    }

    private void setEpisodeItems(List<Episode> items, boolean useTmdbCard) {
        List<Episode> displayItems = getEpisodeDisplayItems(items);
        if (items.size() < 2) mEpisodeGridMode = true;
        updateEpisodeFallbackStillUrl();
        mEpisodeAdapter.setUseTmdbCard(useTmdbCard);
        mEpisodeAdapter.setNativeGridExpanded(mEpisodeGridMode && !useTmdbCard && isOriginalEnhancedEpisodeFallback());
        mEpisodeAdapter.setViewType(!mEpisodeGridMode ? ViewType.HORI : ViewType.GRID);
        mEpisodeAdapter.addAll(displayItems);
        updateEpisodeLayout(displayItems, useTmdbCard);
        if (shouldUseEpisodeRangePaging(items)) scrollToPosition(mBinding.episodeGroup, mEpisodeGroupAdapter.getPosition());
        else selectEpisodeGroupByPosition(mEpisodeAdapter.getPosition());
        updateEpisodeViewModeButton();
        mBinding.episode.post(this::updateEpisodeViewportHeight);
    }

    private void updateEpisodeLayout(List<Episode> items) {
        updateEpisodeLayout(items, shouldUseTmdbEpisodeCards(items));
    }

    private void updateEpisodeLayout(List<Episode> items, boolean useTmdbCard) {
        if (!mEpisodeGridMode) {
            RecyclerView.LayoutManager manager = mBinding.episode.getLayoutManager();
            if (!(manager instanceof LinearLayoutManager) || manager instanceof GridLayoutManager || ((LinearLayoutManager) manager).getOrientation() != LinearLayoutManager.HORIZONTAL) {
                mBinding.episode.setLayoutManager(new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
            }
            updateEpisodeDecoration(new SpaceItemDecoration(8));
            return;
        }
        int span = getEpisodeSpan(items, useTmdbCard);
        mEpisodeSpanCount = span;
        RecyclerView.LayoutManager manager = mBinding.episode.getLayoutManager();
        if (!(manager instanceof GridLayoutManager) || ((GridLayoutManager) manager).getSpanCount() != mEpisodeSpanCount) {
            mBinding.episode.setLayoutManager(new GridLayoutManager(this, mEpisodeSpanCount));
        }
        updateEpisodeDecoration(new SpaceItemDecoration(mEpisodeSpanCount, 8));
    }

    private void updateEpisodeDecoration(SpaceItemDecoration decoration) {
        if (mEpisodeDecoration != null) mBinding.episode.removeItemDecoration(mEpisodeDecoration);
        mBinding.episode.addItemDecoration(mEpisodeDecoration = decoration);
    }

    private int getEpisodeSpan(List<Episode> items) {
        return getEpisodeSpan(items, shouldUseTmdbEpisodeCards(items));
    }

    private int getEpisodeSpan(List<Episode> items, boolean useTmdbCard) {
        if (useTmdbCard) return getEpisodeGridSpanCount();
        if (items.size() == 1) return 1;
        int maxLen = 0;
        for (Episode item : items) maxLen = Math.max(maxLen, EpisodeAdapter.getNativeDisplayTitle(item).length());
        if (isOriginalEnhancedEpisodeFallback()) {
            return EpisodeGridLayoutPolicy.getOriginalEnhancedFallbackSpan(items.size(), maxLen, PlayerSetting.getEpisodeColumn());
        }
        if (maxLen >= 12) return PlayerSetting.getEpisodeColumn();
        int ideal = maxLen >= 10 ? 130 : maxLen >= 7 ? 104 : 80;
        int width = EpisodeGridLayoutPolicy.getAvailableWidth(
                mBinding.episode.getWidth(),
                ResUtil.getScreenWidth(this),
                ResUtil.getScreenHeight(this),
                ResUtil.dp2px(32),
                isLand(),
                ResUtil.isLand(this));
        int span = width / ResUtil.dp2px(ideal);
        return Math.max(2, Math.min(getEpisodeSpanCount(), span));
    }

    private boolean isOriginalEnhancedEpisodeFallback() {
        return isRuntimeOriginalEnhancedMode() && isTmdbSourceEnabled();
    }

    private List<Episode> getEpisodeDisplayItems(List<Episode> items) {
        EpisodeGroupAdapter.Group group = getSelectedEpisodeGroup();
        if (!shouldUseEpisodeRangePaging(items) || group == null) return items;
        return EpisodeRangePolicy.slice(items, new EpisodeRangePolicy.Range(group.name, group.start, group.end, group.selected));
    }

    private boolean shouldUseEpisodeRangePaging(List<Episode> items) {
        return shouldUseTmdbDetailLayout() && items != null && mEpisodeGroupAdapter != null && mEpisodeGroupAdapter.getItemCount() > 1;
    }

    private EpisodeGroupAdapter.Group getSelectedEpisodeGroup() {
        if (mEpisodeGroupAdapter == null || mEpisodeGroupAdapter.isEmpty()) return null;
        int position = Math.max(0, Math.min(mEpisodeGroupAdapter.getPosition(), mEpisodeGroupAdapter.getItemCount() - 1));
        return mEpisodeGroupAdapter.getItems().get(position);
    }

    private List<Episode> getCurrentEpisodeItems() {
        if (mFlagAdapter != null && !mFlagAdapter.isEmpty()) return getFlag().getEpisodes();
        return mEpisodeAdapter == null ? List.of() : mEpisodeAdapter.getItems();
    }

    private int getSelectedEpisodePosition(List<Episode> items) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).isSelected()) return i;
        if (mHistory == null) return 0;
        // 与 leanback 对齐：URL 精确命中仍最优先；URL 失配后按集名/正片优先/可播放地址
        // 消歧，避免同一 TMDB 集号下第一条预告把历史续播带偏。
        int best = com.fongmi.android.tv.bean.Flag.bestPlaybackPosition(items, mHistory.getEpisode());
        return best < 0 ? 0 : best;
    }

    private void syncSelectedEpisode(Flag flag) {
        if (flag == null || mHistory == null) return;
        Episode episode = flag.find(mHistory.getEpisode(), false);
        if (episode != null) flag.toggle(true, episode);
    }

    private int getEpisodeCount() {
        return mFlagAdapter == null || mFlagAdapter.isEmpty() ? mEpisodeAdapter.getItemCount() : getFlag().getEpisodes().size();
    }

    private boolean seamless(Flag flag) {
        // 与 leanback 对齐：先按历史集身份定位（URL 优先、集号容错），刮削标题只作兜底。
        Episode episode = mHistory == null ? null : VodPlaybackController.restoreTorrent(flag, mHistory.getEpisodeUrl());
        if (episode == null && mHistory != null) episode = flag.find(mHistory.getEpisode(), true);
        if (episode == null && !getMark().isEmpty()) episode = flag.find(getMark(), false);
        setQualityVisible(episode != null && episode.isSelected() && mQualityAdapter.getItemCount() > 1);
        if (episode == null || (isPlaybackFlag(flag) && episode.isSelected())) return false;
        // 防御性守卫：mHistory 在历史创建/恢复之后恒非空（:1379 定位结果、:6010 resumeHistory、:6013 createHistory 兜底），
        // 此处仅防止早期回调路径在历史尚未建立时解引用；返回 false 表示未处理。
        if (mHistory == null) return false;
        // 只有定位到的集与历史身份一致（或历史尚无 URL）时才回写，避免把错版本固化成下次续播目标。
        boolean sameHistoryIdentity = TextUtils.isEmpty(mHistory.getEpisodeUrl()) || episode.matchesPlayback(mHistory.getEpisode(), flag.containsEpisodeUrl(mHistory.getEpisode()));
        // 集名与 URL 同为身份键（Flag.find 按 remarks 打分、History.matchesEpisode 严格比对），必须同进同退，
        // 否则会落库 (remarks=兜底集标题, url=旧URL) 的矛盾身份。
        if (sameHistoryIdentity) mHistory.setVodRemarks(getHistoryEpisodeName(episode));
        if (sameHistoryIdentity) mHistory.setEpisodeUrl(episode.getUrl());
        onItemClick(episode);
        return true;
    }

    private void setQualityVisible(boolean visible) {
        mBinding.qualityText.setVisibility(visible ? View.VISIBLE : View.GONE);
        mBinding.quality.setVisibility(visible ? View.VISIBLE : View.GONE);
        PlayerButtonSetting.apply(mBinding.control.action.actionQuality, PlayerButtonSetting.QUALITY, visible);
        applyActionButtonVisibility();
        updateActionQuality(mViewModel.getPlayer().getValue());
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

    private void reverseEpisode(boolean scroll) {
        mFlagAdapter.reverse();
        if(mTmdbUIAdapter!=null) {mTmdbUIAdapter.setManualEpisodeSourceReversed(mHistory!=null && mHistory.isRevSort());mTmdbUIAdapter.refreshManualEpisodeMatches();}
        setEpisodeAdapter(getFlag().getEpisodes());
        if (scroll) scrollEpisodeToSelected();
    }

    private void onName() {
        String name = mBinding.name.getText().toString();
        Notify.show(getString(R.string.detail_search, name));
        showQuickSearch(name);
        initSearch(name, false);
    }

    private void onSearch() {
        onName();
    }

    private void onShortDisplay() {
        Setting.putCompactEpisodeTitle(!Setting.isCompactEpisodeTitle());
        setShortDisplay();
        refreshEpisodeTitles();
    }

    private void setShortDisplay() {
        mBinding.shortDisplay.setSelected(Setting.isCompactEpisodeTitle());
        // 原生模式下铅笔按钮就是短显开关，图标要跟着一起翻。
        updateEpisodeFileNameButton();
    }

    private void onMore() {
        syncSelectedEpisode(getFlag());
        List<Episode> episodes = getFlag().getEpisodes();
        EpisodeGridDialog.create().reverse(mHistory.isRevSort()).episodes(episodes).tmdbCard(shouldUseTmdbEpisodeCards(episodes)).show(this);
    }

    private void onActor() {
        mBinding.actor.setMaxLines(mBinding.actor.getMaxLines() == 1 ? Integer.MAX_VALUE : 1);
    }

    private void onDirector() {
        mBinding.director.setMaxLines(mBinding.director.getMaxLines() == 1 ? Integer.MAX_VALUE : 1);
    }

    private void onContent() {
        CharSequence content = mBinding.content.getText();
        if (TextUtils.isEmpty(content)) return;
        VideoContentDialog.create().content(content).show(this);
    }

    private void showQuickSearch(String keyword) {
        mQuickSearchKeyword = TextUtils.isEmpty(mQuickSearchKeyword) ? keyword : mQuickSearchKeyword;
        mQuickSearchDialog = QuickSearchDialog.create()
                .title(getString(R.string.detail_search, mQuickSearchKeyword))
                .keyword(mQuickSearchKeyword)
                .listener(this)
                .searchListener(this::onQuickSearch)
                .dismissListener(this::onQuickSearchDismiss)
                .items(mQuickAdapter.getItems());
        mQuickSearchDialog.show(this);
    }

    private void onQuickSearch(String keyword) {
        initSearch(keyword, false);
    }

    private void onQuickSearchDismiss() {
        mViewModel.stopSearch();
        mQuickSearchKeyword = null;
        mQuickAdapter.clear();
        mBinding.quick.setVisibility(View.GONE);
        revealManualSearch = false;
    }

    private void onReverse() {
        invalidateShortDramaQueue("reverse-sort");
        mHistory.setRevSort(!mHistory.isRevSort());
        reverseEpisode(false);
    }

    private void toggleEpisodeViewMode() {
        if (mBinding.episodeViewMode == null || mBinding.episodeViewMode.getVisibility() != View.VISIBLE) {
            onEpisodes();
            return;
        }
        mEpisodeGridMode = !mEpisodeGridMode;
        Setting.putTmdbEpisodeGridMode(mEpisodeGridMode);
        setEpisodeItems(getCurrentEpisodeItems());
        scrollToPosition(mBinding.episode, mEpisodeAdapter.getPosition());
    }

    private void updateEpisodeReverseButton() {
        if (mHistory == null) return;
        // 图标表达当前排序状态，描述表达点击后的动作。
        boolean reversed = mHistory.isRevSort();
        mBinding.reverse.setImageResource(reversed ? R.drawable.ic_action_sort_desc : R.drawable.ic_action_sort_asc);
        mBinding.reverse.setContentDescription(getString(reversed ? R.string.detail_episode_forward : R.string.detail_episode_reverse));
        applyTmdbPlaybackControlColors();
    }


    private void updateEpisodeViewModeButton() {
        if (mBinding.episodeViewMode == null) return;
        // 图标表达当前视图状态，描述表达点击后的动作。
        boolean grid = mEpisodeGridMode;
        mBinding.episodeViewMode.setImageResource(grid ? R.drawable.ic_site_grid : R.drawable.ic_site_list);
        mBinding.episodeViewMode.setContentDescription(getString(grid ? R.string.detail_episode_view_list_action : R.string.detail_episode_view_grid_action));
        applyTmdbPlaybackControlColors();
    }

    private void toggleEpisodeFileName() {
        if (mBinding.episodeFileName == null || mBinding.episodeFileName.getVisibility() != View.VISIBLE) {
            return;
        }
        // 影视原生模式没有 TMDB 刮削标题，切换刮削/原文件名不会有任何变化，改为等同「短显」
        if (shouldUseUpstreamNativeEpisodeModule()) {
            onShortDisplay();
            return;
        }
        boolean showScraped = !Setting.getTmdbEpisodeShowScrapedName();
        android.util.Log.d("VideoActivity", "toggleEpisodeFileName - showScraped=" + showScraped + ", mTmdbControlsMoved=" + mTmdbControlsMoved);
        Setting.putTmdbEpisodeShowScrapedName(showScraped);
        updateEpisodeFileNameButton();
        // Fusion 模式 reparent 后 RecyclerView 刷新失效，强制重建 adapter
        if (mTmdbControlsMoved && mEpisodeAdapter != null) {
            android.util.Log.d("VideoActivity", "Fusion mode detected, recreating adapter. Item count=" + mEpisodeAdapter.getItemCount());
            int position = mEpisodeAdapter.getPosition();
            boolean useTmdbCard = mEpisodeAdapter.isUsingTmdbCard();
            ArrayList<Episode> items = new ArrayList<>(getCurrentEpisodeItems());
            android.util.Log.d("VideoActivity", "First episode tmdbEpisode=" + (items.isEmpty() ? "empty" : (items.get(0).getTmdbEpisode() != null ? "not null" : "null")));
            int viewType = !mEpisodeGridMode ? ViewType.HORI : ViewType.GRID;
            mEpisodeAdapter = new EpisodeAdapter(this, viewType, items);
            mEpisodeAdapter.setOnEpisodeLongClickListener(this::onEpisodeLongClick,this::isTmdbSourceEnabled);
            mEpisodeAdapter.setOnTitleReadyListener(this::onEpisodeTitlesReady);
            mEpisodeAdapter.setUseTmdbCard(useTmdbCard);
            mEpisodeAdapter.setNativeGridExpanded(mEpisodeGridMode && !useTmdbCard && isOriginalEnhancedEpisodeFallback());
            updateEpisodeFallbackStillUrl();
            mBinding.episode.setAdapter(mEpisodeAdapter);
            scrollToPosition(mBinding.episode, position);
        } else {
            android.util.Log.d("VideoActivity", "Normal mode, calling setEpisodeItems");
            setEpisodeItems(getCurrentEpisodeItems());
            scrollToPosition(mBinding.episode, mEpisodeAdapter.getPosition());
        }
    }

    private void updateEpisodeFileNameButton() {
        if (mBinding.episodeFileName == null) return;
        // 图标表达当前标题状态，描述表达点击后的动作。
        if (shouldUseUpstreamNativeEpisodeModule()) {
            // 原生模式没有刮削标题，这个按钮等同「短显」。
            boolean compact = Setting.isCompactEpisodeTitle();
            mBinding.episodeFileName.setImageResource(compact ? R.drawable.ic_action_name_short : R.drawable.ic_action_name_full);
            mBinding.episodeFileName.setContentDescription(getString(R.string.play_short_display));
            applyTmdbPlaybackControlColors();
            return;
        }
        boolean showScraped = Setting.getTmdbEpisodeShowScrapedName();
        // 刮削名是「序号 + 剧集标题」的规整短标题，原文件名则是完整长文件名。
        mBinding.episodeFileName.setImageResource(showScraped ? R.drawable.ic_action_name_short : R.drawable.ic_action_name_full);
        mBinding.episodeFileName.setContentDescription(getString(showScraped ? R.string.detail_episode_file_name_original_action : R.string.detail_episode_file_name_scraped_action));
        applyTmdbPlaybackControlColors();
    }

    private boolean onChange() {
        checkSearch(true);
        return true;
    }

    private boolean onSearchGlobal() {
        SearchActivity.start(this, mBinding.name.getText().toString());
        return true;
    }

    private boolean onCopy() {
        Util.copy(mBinding.content.getText().toString());
        return true;
    }

    private void onBack() {
        if (isFullscreen() && isShortDramaSession()) finishShortDrama();
        else if (isFullscreen()) exitFullscreen();
        else finishVideoPlayback();
    }

    private void finishVideoPlayback() {
        markPlaybackExiting();
        saveHistory(true);
        finishPlayback();
    }

    private void onDownload() {
        if (mHistory == null || TextUtils.isEmpty(mHistory.getVodId()) || player() == null || player().isEmpty() || TextUtils.isEmpty(player().getUrl())) {
            Notify.show(R.string.cast_not_ready);
            return;
        }
        String title = mBinding.name.getText().toString();
        String name = title + "_" + (mHistory.getVodRemarks() != null ? mHistory.getVodRemarks() : "");
        // 写入下载目录需要文件访问权限（与项目其它落盘入口一致），无权限时先申请
        PermissionUtil.requestFile(this, granted -> {
            if (!granted) {
                Notify.show(R.string.download_need_file_permission);
                return;
            }
            PermissionUtil.requestNotify(this);
            DownloadService.start(this, name, player().getUrl(), player().getHeaders());
            Notify.show(getString(R.string.download_started));
        });
    }

    private void onCast() {
        if (mHistory == null || TextUtils.isEmpty(mHistory.getVodId()) || service() == null || player().isEmpty() || TextUtils.isEmpty(player().getUrl())) {
            Notify.show(R.string.cast_not_ready);
            return;
        }
        CastVideo video = new CastVideo(mBinding.name.getText().toString(), player().getUrl(), player().getPosition(), player().getHeaders());
        // webhome_inline 的 VOD 只在发送端内存里，远端拿 history 必然 not found；
        // 改写成自包含的 push_agent 推送串（真实地址 + 请求头）后再发。
        CastDialog.create().history(SiteApi.castHistory(mHistory, player().getUrl(), player().getHeaders(), video.name()), video.name()).video(video).fm(true).show(this);
    }

    private void onInfo() {
        PlayerManager current = player();
        // 信息按钮在任何阶段都可打开：解析 / 嗅探中说清楚「现在在处理哪个地址」，
        // 拿到直链后才是最终地址；连 playerContent 都还没回来时，只能报请求出去的那个播放页。
        String url = current == null ? null : current.getStageUrl();
        if (TextUtils.isEmpty(url)) url = playerContentEpisode;
        InfoDialog.create().title(mBinding.control.title.getText())
                .headers(current == null ? null : current.getStageHeaders())
                .url(url)
                .show(this);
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
        updateTmdbKeepState();
    }

    private void checkPlay() {
        setR1Callback();
        if (player() == null) return;
        if (player().isPlaying()) onPaused();
        else if (player().isEmpty()) onRefresh();
        else onPlay();
    }

    private void checkNext() {
        if (!advancePreparedNext(false)) checkNext(true, true);
    }

    private boolean advancePreparedNext(boolean autoTriggered) {
        if (mVodEpisodeQueue.hasExplicitRequest()) return true;
        var target = nextEpisodePreloadTarget();
        if (target == null) return false;
        var owner = player();
        if (owner == null) return false;
        if (owner.isExo() && mHistory != null && com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()) {
            if (autoTriggered && !com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay()) return false;
            Episode offsetNext = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
            if (offsetNext != null) {
                long offsetStart = Math.max(0L, effectiveNextEpisodeOpeningMs());
                if (advanceOffsetPreloadedNext(target, owner, offsetNext, offsetStart)) return true;
                if (offsetStart > 0 && advanceOffsetPreloadedNext(target, owner, offsetNext, 0L)) return true;
            }
        }
        boolean mpvOffsetAdvance = owner != null && owner.isMpv() && com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()
                && (!autoTriggered || com.fongmi.android.tv.setting.PlayerSetting.isAutoPlay());
        if (!canCommitVodEpisodeQueue(target) && !mpvOffsetAdvance) return false;
        Episode next = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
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
        checkNext(notify, false);
    }

    /** @return 是否真的切走了。末集切不动，调用方据此决定要不要提示「进入下一集」。 */
    private boolean advanceEpisode(boolean notify) {
        if (advancePreparedNext(true)) return true;
        setR1Callback();
        int offset = mHistory != null && mHistory.isRevPlay() ? -1 : 1;
        Episode item = getAdjacentEpisode(offset);
        if (item != null && !item.isSelected()) { selectEpisode(item, false); return true; }
        if (notify) Notify.show(offset > 0 ? R.string.error_play_next : R.string.error_play_prev);
        return false;
    }

    private void checkNext(boolean notify, boolean manualStart) {
        setR1Callback();
        int offset = mHistory != null && mHistory.isRevPlay() ? -1 : 1;
        Episode item = getAdjacentEpisode(offset);
        if (item == null) return;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("audio-auto-next", "fallback next notify=%s selected=%s name=%s adapter=%d", notify, item.isSelected(), item.getName(), mEpisodeAdapter.getItemCount());
        if (!item.isSelected()) selectEpisode(item, manualStart);
        else if (notify) Notify.show(offset > 0 ? R.string.error_play_next : R.string.error_play_prev);
    }

    private void checkPrev() {
        checkPrev(true);
    }

    private void checkPrev(boolean notify) {
        setR1Callback();
        int offset = mHistory != null && mHistory.isRevPlay() ? 1 : -1;
        Episode item = getAdjacentEpisode(offset);
        if (item == null) return;
        if (!item.isSelected()) selectEpisode(item, true);
        else if (notify) Notify.show(offset > 0 ? R.string.error_play_next : R.string.error_play_prev);
    }

    private List<Episode> getNavigationEpisodes() {
        Flag flag = getFlag();
        return VodPlaybackController.navigationEpisodes(mEpisodeAdapter.getItems(),
                flag == null ? null : flag.getEpisodes(), mAudioStageVisible);
    }

    private Episode getAdjacentEpisode(int offset) {
        return VodPlaybackController.relativeEpisode(getNavigationEpisodes(), offset);
    }


    private void onSetting() {
        setTrackVisible();
        ControlDialog.create().parent(mBinding).history(mHistory).parse(isUseParse()).player(player()).show(this);
    }

    /**
     * 播放设置面板：半透明对话框里直接加载设置页内容，关掉后如果进来时正在播放就继续播放。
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
        // 面板期间停掉控制栏自动隐藏，关面板后控制栏还在，不用再摸一次屏幕唤出。
        App.removeCallbacks(mR1);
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

    private void onLock() {
        setLock(!isLock());
        setRequestedOrientation(getLockOrient());
        mKeyDown.setLock(isLock());
        checkLockImg();
        showControl();
    }

    private void onRotate() {
        setR1Callback();
        setRotate(!isRotate());
        // 用户显式选择的方向要压过 checkOrientation 的自动纠正：切下一集时新视频的尺寸回调
        // 会再次进来，否则「横屏视频手动转竖屏」会被当成过时状态立刻改回横屏。
        manualRotate = true;
        SpiderDebug.log("short-drama-queue", "orient manual rotate=%s portraitVideo=%s", isRotate(), isPortraitVideo());
        setRequestedOrientation(PlaybackOrientation.getRotateOrientation(isRotate()));
    }

    private void onFullscreen() {
        boolean exit = isFullscreen();
        if (exit) exitFullscreen();
        else enterFullscreen();
        showControl();
        if (!exit) scheduleFullscreenControlReveal();
    }

    private void onPiP() {
        if (!canShowPiP(isShortDramaSession())) return;
        hideControl();
        mPiP.enter(this, player().getVideoWidth(), player().getVideoHeight(), getScale(), true);
    }

    private void onTrack(View view) {
        TrackDialog.create().type(Integer.parseInt(view.getTag().toString())).player(player()).search(this::showSubtitleSearch).show(this);
        hideControl();
    }

    private void onTrack(int type) {
        TrackDialog.create().type(type).player(player()).search(this::showSubtitleSearch).show(this);
        hideControl();
    }

    @Override
    public void onTrackPanel(int type) {
        TrackDialog.create().type(type).player(player()).search(this::showSubtitleSearch).show(this);
    }

    private void onTitle() {
        TitleDialog.create().player(player()).show(this);
        hideControl();
    }

    @Override
    public void onTitlePanel() {
        TitleDialog.create().player(player()).show(this);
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

    @Override
    public void onDanmakuPanel() {
        DanmakuDialog.create().onManualSelection(this::invalidateAutoDanmaku).player(player()).identity(getKey(), getId(), mHistory == null ? "" : mHistory.getVodName(), getDanmakuEpisodeName()).tmdb(danmakuTmdbId(), danmakuTmdbSeasonNumber()).show(this);
    }

    @Override
    public void onDisplayChanged() {
        if (mOsd != null) {
            mOsd.setDiagnosticsVisible(PlayerSetting.isOsdDiagnostics());
            mOsd.start();
        }
        setPlayParamsState();
        if (service() == null || player() == null) return;
        mBinding.control.osdDiagnostics.setVisibility(PlayerSetting.isOsdDiagnostics() && !player().isEmpty() ? View.VISIBLE : View.GONE);
        mBinding.control.osdDiagnostics.setAlpha(mOsd != null && mOsd.isDiagnosticsVisible() ? 1f : 0.72f);
    }

    @Override
    public void onImmersiveAudioModeChanged() {
        boolean enabled = PlayerSetting.isImmersiveAudioMode();
        boolean wasAudioStageVisible = mAudioStageVisible;
        updateAudioOnlyState();
        if (enabled) {
            ensureImmersiveAudioControllers();
            applyPlaybackArtwork(getPlaybackEpisode());
            refreshLyrics();
            reloadKaraokeTrack();
        } else if (wasAudioStageVisible) {
            restoreVideoTrackAfterAudioStage();
        }
        SpiderDebug.log("audio-mode", "toggle enabled=%s stage=%s artwork=%s owner=%s", enabled, mAudioStageVisible, !TextUtils.isEmpty(mArtworkRequestUrl), mPlaybackEpisodeKey);
    }

    private void restoreVideoTrackAfterAudioStage() {
        mBinding.video.postDelayed(() -> {
            if (service() == null || mAudioStageVisible || PlayerSetting.isImmersiveAudioMode() || !player().haveTrack(C.TRACK_TYPE_VIDEO)) return;
            player().restoreVideoTrack();
            SpiderDebug.log("audio-mode", "restore video track player=%s position=%d", player().getPlayerText(), player().getPosition());
        }, 200);
    }

    @Override
    public void onKaraokeModeChanged() {
        setKaraokeActionState();
        syncKaraokeStageVisibility();
        if (PlayerSetting.isKaraokeMode()) {
            mKaraokeResultShown = false;
            refreshLyrics();
        }
        else if (mKaraoke != null) mKaraoke.clear();
    }

    private void onKaraokeMode() {
        showKaraokeModePanel();
    }

    private void setKaraokeMode(boolean enable) {
        if (PlayerSetting.isKaraokeMode() == enable) return;
        PlayerSetting.putKaraokeMode(enable);
        onKaraokeModeChanged();
        showControl();
    }

    @Override
    public void onKaraokeTrackPanel() {
        showLyricsSettingsPanel(LYRICS_TAB_TRACK);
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
        int tab = Math.max(LYRICS_TAB_LYRICS, Math.min(LYRICS_TAB_TRACK, selectedTab));
        root.addView(createLyricsSettingsTabs(dialog, tab), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));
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
                            getString(R.string.player_desktop_lyrics) + " " + getSwitch(PlayerSetting.isDesktopLyrics()),
                            getString(R.string.player_lyrics_cache) + " " + getString(R.string.player_lyrics_cache_value, LyricsRepository.cacheCount())
                    },
                    new Runnable[]{
                            this::showLyricsRowsPanel,
                            this::showLyricsSizePanel,
                            this::showLyricsSourcePanel,
                            this::openLyricsSearchFromSettings,
                            this::toggleDesktopLyrics,
                            this::clearLyricsCacheFromSettings
                    },
                    3), karaokeActionGridParams(8));
        }
        dialog.setContentView(root);
        showLyricsSettingsSheet(dialog);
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

    private interface LyricsChoiceHandler {
        void onChoice(int which);
    }

    private LinearLayout createLyricsSettingsTabs(BottomSheetDialog dialog, int selectedTab) {
        return createSegmentedControl(
                new String[]{getString(R.string.player_audio_badge_lyrics), getString(R.string.player_karaoke_mode), getString(R.string.player_karaoke_track)},
                selectedTab,
                index -> {
                    if (index == selectedTab) return;
                    dialog.dismiss();
                    showLyricsSettingsPanel(index);
                });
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
        view.setBackground(roundRect(0x12FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x24FFFFFF));
        view.setOnClickListener(v -> {
            dialog.dismiss();
            action.run();
        });
        return view;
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

    private TextView createKaraokeActionButton(BottomSheetDialog dialog, String label, Runnable action, boolean compact) {
        return createKaraokeActionButton(dialog, label, action, compact, true);
    }

    private TextView createKaraokeActionButton(BottomSheetDialog dialog, String label, Runnable action, boolean compact, boolean dismissOnClick) {
        TextView view = createAudioSheetText(label, compact ? 14 : 15, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setPadding(ResUtil.dp2px(10), 0, ResUtil.dp2px(10), 0);
        view.setTextColor(0xF2FFFFFF);
        view.setBackground(roundRect(0x14FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x22FFFFFF));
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

    private View createKaraokeModeHeader() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 0, 0, 0);
        boolean enabled = PlayerSetting.isKaraokeMode();

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.HORIZONTAL);
        text.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = createAudioSheetText(getString(R.string.player_karaoke_mode), 15, true);
        TextView status = createAudioSheetText(getString(enabled ? R.string.player_karaoke_mode_enabled : R.string.player_karaoke_mode_disabled), 13, false);
        title.setTextColor(Color.WHITE);
        title.setSingleLine(true);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setTextColor(enabled ? SHEET_TEXT_SECONDARY : SHEET_TEXT_MUTED);
        text.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        statusParams.leftMargin = ResUtil.dp2px(10);
        text.addView(status, statusParams);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        FrameLayout toggle = createKaraokeModeToggle(enabled);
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
        return createLyricsStepControl(getString(R.string.player_lyrics_offset), getLyricsOffsetText(), "-0.5s", "0", "+0.5s",
                value -> PlayerSetting.putLyricsTimeOffsetMs(value),
                () -> PlayerSetting.getLyricsTimeOffsetMs(),
                LYRICS_OFFSET_MIN_MS,
                LYRICS_OFFSET_MAX_MS,
                LYRICS_OFFSET_STEP_MS,
                this::applyLyricsRuntimeSettings);
    }

    private View createKaraokeDelayControl() {
        return createLyricsStepControl(getString(R.string.player_karaoke_mic_delay), getKaraokeDelayText(), "-0.1s", "0", "+0.1s",
                value -> PlayerSetting.putKaraokeMicDelayMs(value),
                () -> PlayerSetting.getKaraokeMicDelayMs(),
                KARAOKE_DELAY_MIN_MS,
                KARAOKE_DELAY_MAX_MS,
                KARAOKE_DELAY_STEP_MS,
                this::reloadKaraokeTrack);
    }

    private View createLyricsStepControl(String label, String valueText, String minus, String reset, String plus, LyricsLongSetter setter, LyricsLongGetter getter, long min, long max, long step, Runnable afterChange) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(ResUtil.dp2px(12), 0, ResUtil.dp2px(10), 0);
        row.setBackground(roundRect(0x12FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x22FFFFFF));

        LinearLayout text = new LinearLayout(this);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setOrientation(LinearLayout.HORIZONTAL);
        TextView title = createAudioSheetText(label, 15, false);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        TextView value = createAudioSheetText(valueText, 13, true);
        value.setSingleLine(true);
        value.setTextColor(SHEET_TEXT_SECONDARY);
        text.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        valueParams.leftMargin = ResUtil.dp2px(10);
        text.addView(value, valueParams);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(createLyricsStepButton(minus, () -> applyLyricsLongSetting(setter, getter, min, max, -step, value, afterChange)), lyricsStepButtonParams(false));
        buttons.addView(createLyricsStepButton(reset, () -> applyLyricsLongSetting(setter, () -> 0L, min, max, 0, value, afterChange)), lyricsStepButtonParams(true));
        buttons.addView(createLyricsStepButton(plus, () -> applyLyricsLongSetting(setter, getter, min, max, step, value, afterChange)), lyricsStepButtonParams(true));
        row.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private void applyLyricsLongSetting(LyricsLongSetter setter, LyricsLongGetter getter, long min, long max, long delta, TextView value, Runnable afterChange) {
        long next = Math.min(Math.max(getter.get() + delta, min), max);
        setter.set(next);
        value.setText(formatLyricsOffset(getter.get()));
        if (afterChange != null) afterChange.run();
    }

    private TextView createLyricsStepButton(String label, Runnable action) {
        TextView view = createAudioSheetText(label, 13, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setTextColor(0xF2FFFFFF);
        view.setBackground(roundRect(0x16FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x28FFFFFF));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private LinearLayout.LayoutParams lyricsStepButtonParams(boolean withStartMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ResUtil.dp2px(52), ResUtil.dp2px(34));
        if (withStartMargin) params.leftMargin = ResUtil.dp2px(6);
        return params;
    }

    private TextView createLyricsChoiceItem(String label, boolean selected, Runnable action) {
        TextView item = createAudioSheetText(label, 15, selected);
        item.setGravity(Gravity.CENTER);
        item.setPadding(ResUtil.dp2px(14), 0, ResUtil.dp2px(14), 0);
        item.setSingleLine(true);
        item.setEllipsize(TextUtils.TruncateAt.END);
        item.setTextColor(selected ? SHEET_TEXT_PRIMARY : SHEET_TEXT_SECONDARY);
        item.setBackground(lyricsResultItemBackground(selected));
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

    private boolean toggleDesktopLyrics() {
        boolean enabled = !PlayerSetting.isDesktopLyrics();
        PlayerSetting.putDesktopLyrics(enabled);
        if (enabled && !canDrawOverlays()) openOverlayPermission();
        return enabled;
    }

    private boolean canDrawOverlays() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
    }

    private void openOverlayPermission() {
        Notify.show(R.string.player_desktop_lyrics_permission);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
        }
    }

    private String getSwitch(boolean value) {
        return getString(value ? R.string.setting_on : R.string.setting_off);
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

    private String getLyricsOffsetText() {
        return formatLyricsOffset(PlayerSetting.getLyricsTimeOffsetMs());
    }

    private String getKaraokeDelayText() {
        return formatLyricsOffset(PlayerSetting.getKaraokeMicDelayMs());
    }

    private String formatLyricsOffset(long valueMs) {
        if (valueMs == 0) return "0s";
        return String.format(Locale.getDefault(), "%+.1fs", valueMs / 1000f);
    }

    private interface LyricsLongSetter {
        void set(long value);
    }

    private interface LyricsLongGetter {
        long get();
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

    private interface AudioTextInputHandler {
        void onSubmit(String text);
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
        List<LyricsLine> lines = getKaraokeGenerationLines();
        android.util.Log.i("karaoke-generate", "rhythm requested lines=" + lines.size() + " inline=" + (!TextUtils.isEmpty(mInlineLyrics)) + " service=" + (service() != null));
        if (service() == null || !KaraokeTrackRepository.canGenerate(lines)) {
            Notify.show(R.string.player_karaoke_track_generate_no_lyrics);
            return;
        }
        onKaraokeTrackGenerated(KaraokeTrackRepository.importGenerated(player(), lines));
    }

    private void onKaraokeTrackGenerated(KaraokeTrackRepository.ImportResult result) {
        if (result != null && result.isSuccess()) {
            Notify.show(R.string.player_karaoke_track_generated);
            applyKaraokeTrackChange(true);
            restartKaraokePlaybackAfterGeneration();
        } else {
            String error = result == null ? "" : result.getError();
            Notify.show(getString(R.string.player_karaoke_track_generate_failed) + (TextUtils.isEmpty(error) ? "" : "\n" + error));
        }
    }

    private void generateKaraokePitchTrack() {
        List<LyricsLine> lines = getKaraokeGenerationLines();
        KaraokeTrackRepository.MediaInput input = service() == null ? null : KaraokeTrackRepository.snapshot(player());
        android.util.Log.i("karaoke-generate", "pitch requested basicPitch=" + PlayerSetting.isKaraokeBasicPitchTflite() + " lines=" + lines.size() + " input=" + (input == null ? "null" : input.getUrl()));
        if (!KaraokeTrackRepository.canGeneratePitch(input, lines)) {
            Notify.show(R.string.player_karaoke_track_generate_no_lyrics);
            return;
        }
        cancelKaraokePitchGeneration(false);
        AtomicBoolean cancel = new AtomicBoolean(false);
        mKaraokePitchCancel = cancel;
        showKaraokePitchProgress();
        mKaraokePitchFuture = Task.submit(() -> {
            KaraokeTrackRepository.ImportResult result = KaraokeTrackRepository.importGeneratedPitch(input, lines, (percent, stage, elapsedMs, remainingMs) -> {
                if (cancel.get() || Thread.currentThread().isInterrupted()) throw new CancellationException("cancelled");
                App.post(() -> updateKaraokePitchProgress(percent, stage, remainingMs));
            });
            App.post(() -> onKaraokePitchTrackGenerated(result, cancel));
        });
    }

    private List<LyricsLine> getKaraokeGenerationLines() {
        List<LyricsLine> lines = mLyrics == null ? null : mLyrics.getLines();
        if (lines != null && !lines.isEmpty()) return lines;
        String raw = !TextUtils.isEmpty(mInlineLyrics) ? mInlineLyrics : mDetailLyrics;
        if (!LyricsController.hasTimedLyrics(raw)) return new ArrayList<>();
        LyricsResult result = new LyricsResult("Inline", getAudioStageTitle(), getAudioStageArtist(getAudioStageTitle()), "", raw, player().getDuration(), true, 100);
        return new ArrayList<>(result.getLines(player().getDuration()));
    }

    private void onKaraokePitchTrackGenerated(KaraokeTrackRepository.ImportResult result, AtomicBoolean cancel) {
        if (cancel != null && cancel.get()) {
            if (mKaraokePitchCancel == cancel) {
                mKaraokePitchFuture = null;
                mKaraokePitchCancel = null;
                dismissKaraokePitchProgress();
            }
            return;
        }
        mKaraokePitchFuture = null;
        if (mKaraokePitchCancel == cancel) mKaraokePitchCancel = null;
        dismissKaraokePitchProgress();
        if (result != null && result.isSuccess()) {
            applyKaraokeTrackChange(true);
            restartKaraokePlaybackAfterGeneration();
            showKaraokePitchResult(R.string.player_karaoke_track_generated_pitch, getString(R.string.player_karaoke_track_generated_pitch_message));
        } else {
            String error = result == null ? "" : result.getError();
            showKaraokePitchResult(R.string.player_karaoke_track_generate_pitch_failed, getString(R.string.player_karaoke_track_generate_pitch_failed_message, getKaraokePitchFailureMessage(error)));
        }
    }

    private String getKaraokePitchFailureMessage(String error) {
        if (KaraokeTrackRepository.isUnsupportedPitchSourceError(error)) return getString(R.string.player_karaoke_track_generate_pitch_unsupported_source);
        return TextUtils.isEmpty(error) ? getString(R.string.player_karaoke_track_generate_pitch_failed) : error;
    }

    private void restartKaraokePlaybackAfterGeneration() {
        if (service() == null || player().isEmpty()) return;
        player().seekTo(0);
        if (mHistory != null) mHistory.setPosition(0);
        if (mLyrics != null) mLyrics.update(0);
        syncKaraokePosition();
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
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(createAudioSheetButton(getString(R.string.player_karaoke_track_generation_stop), false, () -> cancelKaraokePitchGeneration(true)), audioSheetButtonParams(false));
        root.addView(actions, audioSheetTopParams(12, 40));
        dialog.setContentView(root);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> cancelKaraokePitchGeneration(true));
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

    private void cancelKaraokePitchGeneration(boolean notify) {
        AtomicBoolean cancel = mKaraokePitchCancel;
        if (cancel != null) cancel.set(true);
        Future<?> future = mKaraokePitchFuture;
        if (future != null) future.cancel(true);
        mKaraokePitchFuture = null;
        mKaraokePitchCancel = null;
        dismissKaraokePitchProgress();
        if (notify) Notify.show(R.string.player_karaoke_track_generation_stopped);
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

    private void setKaraokeActionState() {
        if (mBinding.control.action.karaoke != null) {
            mBinding.control.action.karaoke.setSelected(PlayerSetting.isKaraokeMode());
            mBinding.control.action.karaoke.setVisibility(View.GONE);
        }
        if (mBinding.audioKaraokeAction != null) mBinding.audioKaraokeAction.setSelected(PlayerSetting.isKaraokeMode());
        applyActionButtonVisibility();
    }

    private void applyKaraokeTrackChange(boolean enableMode) {
        if (enableMode && !PlayerSetting.isKaraokeMode()) {
            PlayerSetting.putKaraokeMode(true);
            setKaraokeActionState();
        }
        refreshLyrics();
        reloadKaraokeTrack();
    }

    private void reloadKaraokeTrack() {
        if (mKaraoke == null || service() == null) return;
        updateAudioOnlyState();
        mKaraoke.reload(this, player(), isAudioOnly() || isMusicLike());
    }

    private boolean showKaraokeResultIfNeeded(int action) {
        if (mKaraoke == null || !mKaraoke.isActive() || mKaraokeResultShown || isFinishing() || isDestroyed()) return false;
        KaraokeResult result = mKaraoke.getResult();
        if (result == null) return false;
        mKaraokeResultShown = true;
        mPendingKaraokeResult = result;
        mKaraokeResultAction = action;
        if (mViewModel != null) mViewModel.setKaraokeResult(result, action);
        SpiderDebug.log("karaoke-result", "show action=%d", action);
        showKaraokeResultDialog(result, action);
        return true;
    }

    private void showKaraokeResultDialog(KaraokeResult result, int action) {
        if (result == null || isFinishing() || isDestroyed()) return;
        if (mKaraokeResultDialog != null && mKaraokeResultDialog.isShowing()) return;
        KaraokeResultView view = new KaraokeResultView(this).setResult(result);
        AlertDialog dialog = new WebHtvAlertDialogBuilder(this, R.style.ThemeOverlay_WebHTV_Dialog).setView(view).create();
        view.setAction(() -> {
            dialog.dismiss();
            completeKaraokeResult(action);
        });
        dialog.setOnCancelListener(d -> {
            if (!isChangingConfigurations() && !mSuppressKaraokeResultAction) completeKaraokeResult(action);
        });
        dialog.setOnDismissListener(d -> {
            if (mKaraokeResultDialog == dialog) mKaraokeResultDialog = null;
        });
        mKaraokeResultDialog = dialog;
        configureKaraokeResultDialog(dialog, view);
        dialog.show();
    }

    private void configureKaraokeResultDialog(AlertDialog dialog, KaraokeResultView view) {
        dialog.setOnShowListener(d -> {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams params = window.getAttributes();
                if (isLandscapeAudioSheet()) {
                    params.dimAmount = 0f;
                    params.gravity = Gravity.CENTER;
                    params.x = 0;
                    params.y = 0;
                    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    window.setAttributes(params);
                    window.setLayout(view.getPreferredDialogWidth(), WindowManager.LayoutParams.WRAP_CONTENT);
                } else {
                    params.dimAmount = 0.62f;
                    params.gravity = Gravity.CENTER;
                    params.y = isLand() ? -ResUtil.dp2px(12) : 0;
                    window.setAttributes(params);
                    window.setLayout(view.getPreferredDialogWidth(), WindowManager.LayoutParams.WRAP_CONTENT);
                    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                }
            }
            view.requestActionFocus();
        });
    }

    private void completeKaraokeResult(int action) {
        mPendingKaraokeResult = null;
        mKaraokeResultAction = KARAOKE_RESULT_ACTION_NONE;
        if (mViewModel != null) mViewModel.clearKaraokeResult();
        switch (action) {
            case KARAOKE_RESULT_ACTION_NEXT -> {
                if (!playNextAudioPlaylistEntry()) checkNext(true, true);
            }
            case KARAOKE_RESULT_ACTION_NEXT_SILENT -> {
                if (!playNextAudioPlaylistEntry()) checkNext(false);
            }
            case KARAOKE_RESULT_ACTION_FINISH -> finishVideoPlaybackNow();
            case KARAOKE_RESULT_ACTION_SYSTEM_BACK -> finishVideoPlaybackFromSystemBack();
            default -> {
            }
        }
    }

    @Override
    public void onCodecCapabilityPanel() {
        CodecCapabilityDialog.show(this, player());
    }

    @Override
    public void onPlayParamsPanel() {
        onPlayParams();
    }

    @Override
    public ActivityVideoBinding getControlBinding() {
        return mBinding;
    }

    @Override
    public PlayerManager getControlPlayer() {
        return service() == null ? null : player();
    }

    @Override
    public History getControlHistory() {
        return mHistory;
    }

    @Override
    public boolean isControlParseEnabled() {
        return isUseParse();
    }

    @Override
    public boolean isControlAudioContent() {
        return isAudioOnly() || isMusicLike();
    }

    @Override
    public boolean isDanmakuFullscreen() {
        return isFullscreen();
    }

    private void onRepeat() {
        invalidateShortDramaQueue("repeat");
        player().setRepeatOne(!player().isRepeatOne());
        mBinding.control.action.repeat.setSelected(player().isRepeatOne());
    }

    @Override
    public void onRepeatModeChanged(int repeatMode) {
        mBinding.control.action.repeat.setSelected(player().isRepeatOne());
    }

    private void onScale() {
        if (mKeyDown.getScale() != 1.0f) mKeyDown.resetScale();
        else showResizeModeDialog(getScale(), this::setScale);
        setR1Callback();
    }

    private void onLut() {
        if (hasLutQuick()) {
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
        }
        else LutPanelDialog.create().player(player()).show(this);
        setR1Callback();
    }

    @Override
    public void onLutPanel() {
        if (isFullscreen() && hasLutQuick()) onLut();
        else LutPanelDialog.create().player(player()).show(this);
    }

    private boolean hasLutQuick() {
        return mBinding.lutQuick != null;
    }

    private void onLutChanged() {
        setLut();
    }

    @Override
    public void onLutImport() {
        if (!LutStore.hasUserDir()) {
            pendingLutImport = true;
            chooseLutDir();
            return;
        }
        chooseLutFile();
    }

    @Override
    public void onLutDir() {
        pendingLutImport = false;
        chooseLutDir();
    }

    private void chooseLutFile() {
        skipPausePiP = true;
        FileChooser.from(mLutFile).show("*/*", new String[]{"application/octet-stream", "text/*", "image/*", "*/*"});
    }

    private void chooseLutDir() {
        skipPausePiP = true;
        FileChooser.from(mLutDir).showDirectory();
    }

    @Override
    public void onLutSelected(LutPreset preset) {
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-ui", "activity select preset=%s enabledBefore=%s current=%s", preset == null ? "original" : preset.getId(), LutSetting.isEnabled(), LutSetting.getPresetId());
        if (!player().selectLut(preset, preset != null)) return;
        setLut();
        setR1Callback();
    }

    private void onSpeed() {
        PlaybackSpeedDialog.show(this, player().getSpeed(), speed -> {
            if (!isServiceReady() || !isOwner() || player().isEmpty()) return;
            mBinding.control.action.speed.setText(player().setSpeed(speed));
            saveUserSpeed();
            setR1Callback();
        });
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
        if (!mDeferFlagSwitchPlayback && sameTargetRequestInFlight(getEpisode(), "onRefresh")) return;
        if (mDeferFlagSwitchPlayback) {
            mDeferFlagSwitchPlayback = false;
            if (mViewModel != null) mViewModel.cancelPlayerContent();
            invalidatePlayerContent();
            return;
        }
        if (!getPlayId().isEmpty()) {
            mPendingExplicitEpisodeHistoryMatch = false;
            showMissingEpisodeError(R.string.error_episode_not_found);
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
        clearLyrics();
        clearKaraokeState();
        if (mFlagAdapter.isEmpty() || mEpisodeAdapter.isEmpty()) {
            mPendingExplicitEpisodeHistoryMatch = false;
            return;
        }
        Flag flag = getFlag();
        Episode episode = getEpisode();
        if (flag != null && episode != null) getPlayer(flag, episode, flag == targetFlag && episode == targetEpisode ? prepared : null);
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

    private boolean onResetToggle() {
        Setting.putReset(Math.abs(Setting.getReset() - 1));
        mBinding.control.action.reset.setText(ResUtil.getStringArray(R.array.select_reset)[Setting.getReset()]);
        return true;
    }

    private void onDecode() {
        invalidateShortDramaQueue("decode");
        if (refreshAndSwitchDecode()) return;
        mClock.setCallback(null);
        player().toggleDecode();
        setR1Callback();
        setDecode();
    }

    private boolean refreshAndSwitchDecode() {
        if (decodeSwitchRefreshing) return true;
        if (getFlag() == null || getEpisode() == null) return false;
        PlaybackService binding = service();
        PlayerManager manager = player();
        long position = manager.getPosition();
        float speed = manager.getSpeed();
        boolean repeat = manager.isRepeatOne();
        String key = getKey();
        String flag = getFlag().getFlag();
        String episode = getEpisode().getUrl();
        MediaMetadata metadata = buildMetadata();
        int requestId = ++decodeSwitchRequestId;
        int generation = beginPlayerContentSwitch(requestId, key, flag, episode);
        decodeSwitchRefreshing = true;
        AutoDanmakuToken restore = mAutoDanmaku;
        invalidateAutoDanmaku();
        Object owner = new Object();
        mDecodeRestoreOwner = owner;
        mDecodeRestoreToken = restore;
        setNextDecodeText();
        setDecodeSwitchPending(true);
        mClock.setCallback(null);
        SpiderDebug.log("video-flow", "switch decode refresh start key=%s flag=%s episode=%s", key, flag, episode);
        Task.execute(() -> {
            try {
                Result result = SiteApi.playerContent(key, flag, episode);
                App.post(() -> switchDecodeWithResult(owner, binding, manager, requestId, generation, key, flag, episode, result, position, speed, repeat, metadata));
            } catch (Throwable e) {
                App.post(() -> {
                    if (service() != binding || player() != manager
                            || mDecodeRestoreOwner != owner || requestId != decodeSwitchRequestId
                            || !canApplyPlayerContentRequest(requestId, generation, key, flag, episode)) return;
                    decodeSwitchRefreshing = false;
                    finishDecodeRestore(owner, true);
                    setDecodeSwitchPending(false);
                    setDecode();
                    Notify.show(e.getMessage());
                });
            }
        });
        return true;
    }

    private void switchDecodeWithResult(Object owner, PlaybackService binding, PlayerManager manager, int requestId, int generation, String key, String flag, String episode,
                                        Result result, long position, float speed, boolean repeat, MediaMetadata metadata) {
        if (service() != binding || player() != manager
                || mDecodeRestoreOwner != owner || requestId != decodeSwitchRequestId
                || !canApplyPlayerContentRequest(requestId, generation, key, flag, episode)) return;
        decodeSwitchRefreshing = false;
        setDecodeSwitchPending(false);
        if (result == null || result.hasMsg() || result.getRealUrl().isEmpty()) {
            finishDecodeRestore(owner, true);
            player().toggleDecode();
        } else {
            finishDecodeRestore(owner, false);
            PlayerManager danmakuManager = player();
            String beforeTrace = danmakuManager.getPlaybackTraceId();
            player().switchDecode(result, activePlaybackKey(), metadata, isUseParse(), position, speed, repeat);
            searchAutoDanmaku(result, danmakuManager, beforeTrace);
        }
        setR1Callback();
        setDecode();
    }

    private void onEnding() {
        long position = player().getPosition();
        long duration = player().getDuration();
        if (player().canSetEnding(position, duration)) setEnding(duration - position);
        setR1Callback();
    }

    private boolean onEndingReset() {
        setR1Callback();
        mIntroSkipPlayback.suppressDetected(false);
        setEnding(0);
        return true;
    }

    private void setEnding(long ending) {
        mHistory.setEnding(ending);
        setOpeningEndingText();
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

    private void onOpening() {
        long position = player().getPosition();
        long duration = player().getDuration();
        if (player().canSetOpening(position, duration)) setOpening(position);
        setR1Callback();
    }

    private boolean onOpeningReset() {
        setR1Callback();
        // 长按清空是「这里不要有值」，别紧接着又把探测值渲染上去，看起来像没清掉
        mIntroSkipPlayback.suppressDetected(true);
        setOpening(0);
        return true;
    }

    private void setOpening(long opening) {
        mHistory.setOpening(opening);
        setOpeningEndingText();
    }

    private void onEpisodes() {
        if (mFlagAdapter == null || mFlagAdapter.isEmpty() || mHistory == null) return;
        Flag flag = getFlag();
        syncSelectedEpisode(flag);
        EpisodeListDialog.create().flags(mFlagAdapter.getItems()).reverse(mHistory.isRevSort())
                .tmdbCard(shouldUseTmdbEpisodeCards(flag.getEpisodes()))
                .fallbackStill(getEpisodeFallbackStillUrl())
                .seasons(getEpisodeDialogSeasons(), getEpisodeDialogSeasonCounts()).show(this);
    }

    private List<Integer> getEpisodeDialogSeasons() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return List.of();
        return new ArrayList<>(getEpisodeDialogSeasonCounts().keySet());
    }

    private Map<Integer, Integer> getEpisodeDialogSeasonCounts() {
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return Map.of();
        return mTmdbUIAdapter.getSeasonEpisodeCounts();
    }

    private void onChoose() {
        String[] kernel = PlayerKernelDialog.kernels(getResources());
        String[] items = new String[kernel.length + 1];
        System.arraycopy(kernel, 0, items, 0, kernel.length);
        items[kernel.length] = getString(R.string.player_kernel_external);
        new WebHtvAlertDialogBuilder(this).setItems(items, (dialog, index) -> {
            if (index < kernel.length) {
                int which = PlayerSetting.kernelAt(index);
                if (!refreshAndSwitchPlayerKernel(which)) {
                    clearLyrics();
                    player().switchPlayerManually(which);
                    setPlayer();
                    setDecode();
                    rememberPlayerKernel(kernelFlag(), which);
                }
            } else {
                playerKernelSwitchRequestId++;
                // 外调播放器按后缀识别格式；从 SMB 代理 token 换回同 token 的真实文件后缀地址，
                // 避免 AVI/WMV 被当成 MP4 或打不开。
                String externalUrl = isSmbSource()
                        ? com.fongmi.android.tv.smb.SmbPlaybackProxy.externalUrl(player().getUrl())
                        : player().getUrl();
                PlayerHelper.choose(this, externalUrl, player().getHeaders(), player().isVod(), player().getPosition(), mBinding.control.title.getText());
                setRedirect(true);
            }
        }).show();
    }

    private void onPlayerKernel() {
        invalidateShortDramaQueue("kernel");
        mClock.setCallback(null);
        onChoose();
        setR1Callback();
    }

    private boolean onPlayerKernelLong() {
        onPlayerKernel();
        return true;
    }

    private boolean refreshAndSwitchPlayerKernel(int type) {
        int requestId = ++playerKernelSwitchRequestId;
        Flag currentFlag = getFlag();
        Episode currentEpisode = getEpisode();
        if (currentFlag == null || currentEpisode == null || TextUtils.isEmpty(currentFlag.getFlag()) || TextUtils.isEmpty(currentEpisode.getUrl())) return false;
        int nextType = PlayerSetting.sanitizePlayer(type);
        long position = getPlayerSwitchPosition();
        float speed = player().getSpeed();
        boolean repeat = player().isRepeatOne();
        String key = getKey();
        String flag = currentFlag.getFlag();
        String episode = currentEpisode.getUrl();
        MediaMetadata metadata = buildMetadata();
        int generation = beginPlayerContentSwitch(requestId, key, flag, episode);
        invalidateAutoDanmaku();
        mClock.setCallback(null);
        SpiderDebug.log("video-flow", "switch player refresh start type=%d key=%s flag=%s episode=%s", nextType, key, flag, episode);
        Task.execute(() -> {
            try {
                Result result = SiteApi.playerContent(key, flag, episode, nextType);
                App.post(() -> switchPlayerKernelWithResult(requestId, generation, key, flag, episode, nextType, result, position, speed, repeat, metadata));
            } catch (Throwable e) {
                App.post(() -> {
                    if (requestId != playerKernelSwitchRequestId
                            || !isCurrentPlayerContentRequest(requestId, generation, key, flag, episode)) return;
                    setPlayerKernel();
                    setDecode();
                    setR1Callback();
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
        if (!canApplyPlayerContentRequest(requestId, generation, key, flag, episode)) return;
        if (result == null || result.hasMsg() || result.getRealUrl().isEmpty()) {
            Notify.show(result != null && result.hasMsg() ? result.getMsg() : getString(R.string.error_play_url));
        } else {
            PlayerManager danmakuManager = player();
            String beforeTrace = danmakuManager.getPlaybackTraceId();
            player().switchPlayer(type, result, activePlaybackKey(), metadata, isUseParse(), position, speed, repeat);
            rememberPlayerKernel(flag, type);
            searchAutoDanmaku(result, danmakuManager, beforeTrace);
        }
        setPlayerKernel();
        setDecode();
        setR1Callback();
    }

    private boolean onTextLong() {
        if (!player().haveTrack(C.TRACK_TYPE_TEXT)) return false;
        onSubtitleClick();
        return true;
    }

    private boolean onPlayerControlTouch(View view, MotionEvent event) {
        setR1Callback();
        return mKeyDown.onTouchEvent(event);
    }

    private boolean onActionTouch(View v, MotionEvent e) {
        setR1Callback();
        return false;
    }

    private void onSwipeRefresh() {
        if (mBinding.progressLayout.isEmpty()) getDetail();
        else onRefresh();
    }

    private boolean shouldEnterFullscreen(Episode item) {
        if (PictureUtil.isPictureUrl(item == null ? "" : item.getUrl())) return false;
        boolean enter = !isFullscreen() && isPlayingContent(item);
        if (enter) enterFullscreen();
        return enter;
    }

    private void enterFullscreen() {
        if (isPictureMode()) { openPictureFullscreen(); return; }
        if (isFullscreen()) return;
        if (service() == null) {
            SpiderDebug.log("video-flow", "fullscreen enter deferred reason=player-not-ready");
            return;
        }
        PlayerManager current = player();
        if (current == null) return;
        logVideoFrame("enterFullscreen before");
        setFullscreen(true);
        if (isLand() && !current.isPortrait()) setTransition();
        mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        mBinding.video.bringToFront();
        setRequestedOrientation(PlaybackOrientation.getEnterFullscreenOrientation(current.isPortrait()));
        SpiderDebug.log("short-drama-queue", "orient enter fullscreen portraitVideo=%s shortDrama=%s", current.isPortrait(), isShortDramaSession());
        mBinding.control.title.setVisibility(View.VISIBLE);
        setSizeText();
        setRotate(current.isPortrait());
        // 重新进全屏就按当前视频形态重建自动基线，手动覆盖到此为止，避免 rotate 与标记互相矛盾。
        manualRotate = false;
        mKeyDown.resetScale();
        // 短剧会话退出全屏后再双击/点全屏按钮进来不走 enterShortDramaFullscreen，
        // 这里也要按新形态重算，否则回到全屏时手势还是长视频那套轴向。
        syncShortDramaGesture();
        App.post(mR3, 2000);
        hideControl();
        logVideoFrame("enterFullscreen after");
    }

    private void scheduleFullscreenControlReveal() {
        mBinding.video.post(this::showControlIfFullscreen);
        mBinding.video.postDelayed(this::showControlIfFullscreen, 300);
    }

    private void showControlIfFullscreen() {
        if (!isFullscreen() || isLock() || isInPictureInPictureMode()) return;
        showControl();
    }

    private void exitFullscreen() {
        if (!isFullscreen()) return;
        PlayerManager current = player();
        if (service() == null) {
            SpiderDebug.log("video-flow", "fullscreen exit deferred reason=player-not-ready");
            return;
        }
        if (current == null) return;
        logVideoFrame("exitFullscreen before");
        setFullscreen(false);
        if (current != null && isLand() && !current.isPortrait()) setTransition();
        setRequestedOrientation(PlaybackOrientation.getExitFullscreenOrientation(isPort()));
        mBinding.episodeGroup.postDelayed(() -> scrollToPosition(mBinding.episodeGroup, mEpisodeGroupAdapter.getPosition()), 100);
        mBinding.episode.postDelayed(this::scrollEpisodeToSelected, 100);
        mBinding.control.title.setVisibility(View.INVISIBLE);
        setSizeText();
        mBinding.video.setLayoutParams(mFrameParams);
        restoreEmbeddedVideoLayoutAfterFullscreen();
        mKeyDown.resetScale();
        // 退出全屏就交还短剧手势：内嵌小窗上竖滑要留给详情页滚动，不能再切集。
        syncShortDramaGesture();
        App.post(mR3, 2000);
        setRotate(false);
        // 退出全屏即结束本次手动覆盖，下次进全屏按视频形态重新建立自动基线。
        manualRotate = false;
        hideControl();
        logVideoFrame("exitFullscreen after");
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
        mBinding.episode.post(this::refreshEpisodeLayoutAfterFullscreen);
        mBinding.episode.postDelayed(this::refreshEpisodeLayoutAfterFullscreen, 180);
    }

    private void refreshEpisodeLayoutAfterFullscreen() {
        // Detail data can bind holders against the temporary fullscreen width; rebind after rotation settles.
        if (isFullscreen() || mEpisodeAdapter == null || mEpisodeAdapter.isEmpty()) return;
        updateEpisodeLayout(mEpisodeAdapter.getItems());
        mEpisodeAdapter.notifyItemRangeChanged(0, mEpisodeAdapter.getItemCount());
        mBinding.episode.requestLayout();
        mBinding.episode.post(this::updateEpisodeViewportHeight);
    }

    private void setTransition() {
        PlayerManager current = player();
        if (!shouldAnimateVideoFrameTransition(current)) {
            Log.d(SIZE_TAG, "video transition skipped native player=" + current.getPlayerText());
            return;
        }
        ChangeBounds transition = new ChangeBounds();
        transition.setDuration(150);
        ViewGroup parent = (ViewGroup) mBinding.video.getParent();
        TransitionManager.beginDelayedTransition(parent, transition);
    }

    private boolean shouldAnimateVideoFrameTransition(PlayerManager current) {
        return current == null || !current.isNativePlayer();
    }

    private int getLockOrient() {
        return PlaybackOrientation.getLockOrientation(this, isLock(), isRotate(), isPort() && isAutoRotate());
    }

    private void showProgress() {
        logProgressVisibility("show");
        if (mAudioStageVisible) {
            hideProgress();
            hideError();
            return;
        }
        // 图集 / 正文接管小窗时画面区根本没有播放器：这里再亮圈就是「圈一直转、画面上没有任何东西」，
        // 用户看到的就是「小窗还是视频播放器」。这两个形态自己的收圈由 enterPictureMode /
        // enterNovelPreviewMode 负责，这里坚绝不亮。
        if (isPictureMode() || isNovelPreviewMode()) {
            hideProgress();
            hideError();
            return;
        }

        if (!canShowSeekProgress()) return;
        // seek 窗口开着时不能摘掉它的重判回调：那次 showProgress 属于 seek 自身，
        // 回调是窗口唯一的收尾路径；窗口没开时顺手清掉上一轮的残留。
        if (!mSeekProgressPending && mSeekProgressFallback != null) App.removeCallbacks(mSeekProgressFallback);
        mBinding.progress.getRoot().setVisibility(View.VISIBLE);
        if (mVod == null && shouldLoadTmdbDetail() && !mTmdbContentLoaded && !shouldRevealShellWhileLoading()) mBinding.progressLayout.showProgress();
        else if (mVod != null && !mBinding.progressLayout.isContent()) mBinding.progressLayout.showContent();
        App.post(mR2, 0);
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
        App.removeCallbacks(mR2);
        Traffic.reset(mBinding.progress.traffic);
    }

    /**
     * 加载圈的显隐记账。
     *
     * <p>只在「真要变可见性」时打一条，循环里的空转不产生噪音。带上调用者、播放器状态、
     * 首帧与等待时长，下一次「圈提前消失」就能直接看出是哪条路径收的，不用再猜。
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

    private void showDetailContent() {
        if (!canRevealPlaybackContent()) return;
        View child = mBinding.scroll.getChildAt(0);
        if (child != null) child.setVisibility(View.VISIBLE);
        if (!mBinding.progressLayout.isContent()) mBinding.progressLayout.showContent();
    }

    private void showPlaybackContent() {
        // 收圈只有一个入口：不管谁调（控制器就绪、READY、首帧、seek 收尾、网速 ticker），
        // 都必须过同一道「能不能看」的判据，免得又冒出一条旁路把圈收掉。
        if (!canRevealPlaybackOnReady()) return;
        hideProgress();
        showDetailContent();
    }

    private void onTmdbContentReady() {
        android.util.Log.d("VideoActivity", "TMDB 内容加载完成");
        cancelTmdbDetailFallback();
        if (shouldUseTmdbBackdropSurface() && mTmdbHeaderView != null) {
            mTmdbHeaderView.hideNativeHeroBackdrop();
        }
        mTmdbContentLoaded = true;
        // 原生预览退场：改由 TMDB 接管标题、简介与演职员
        mNativePreviewShown = false;
        mBinding.name.setVisibility(View.GONE);
        mBinding.search.setVisibility(View.GONE);
        if (mBinding.videoShadow != null) mBinding.videoShadow.setVisibility(View.GONE);
        if (mVod != null) setText(mVod);
        revealClickLinkRows();
        // 选集列表在 TMDB 就绪前就已构建，那时 mTmdbUIAdapter.isLoaded() 为 false，
        // 兜底图取不到海报；此处重算，否则无 TMDB 数据的集会一直是无图卡片。
        updateEpisodeFallbackStillUrl();
        showDetailContent();
    }

    private void showError(String text) {
        mBinding.widget.error.setVisibility(View.VISIBLE);
        mBinding.widget.errorText.setText(text);
        hideProgress();
    }

    private void hideError() {
        mBinding.widget.error.setVisibility(View.GONE);
        mBinding.widget.errorText.setText("");
    }

    private void showDanmaku() {
        player().setDanmakuEnabled(DanmakuSetting.isShow());
    }

    private void hideDanmaku() {
        player().setDanmakuEnabled(false);
    }

    private void refreshDanmakuControls() {
        mBinding.control.action.danmaku.setVisibility(DanmakuSetting.isLoad() ? View.VISIBLE : View.GONE);
        mBinding.control.action.adFeedback.setVisibility(isAdFeedbackActionVisible() ? View.VISIBLE : View.GONE);
        applyActionButtonVisibility();
    }

    private void showControl() {
        if (service() == null || isInPictureInPictureMode()) return;
        if (mAudioStageVisible && !isFullscreen()) {
            hideWidgetOverlay();
            hideControl();
            return;
        }
        setTrackVisible();
        setOsdSuppressed(true);
        boolean shortDrama = isShortDramaSession();
        boolean showPiP = canShowPiP(shortDrama);
        hideWidgetOverlay();
        mBinding.control.setting.setVisibility(mHistory == null || isFullscreen() ? View.GONE : View.VISIBLE);
        mBinding.control.right.getRoot().setVisibility(isFullscreen() || showPiP ? View.VISIBLE : View.GONE);
        mBinding.control.right.rotate.setVisibility(isFullscreen() && !isLock() ? View.VISIBLE : View.GONE);
        mBinding.control.right.pip.setVisibility(showPiP ? View.VISIBLE : View.GONE);
        // 进度条旁的全屏按钮只根据锁定状态和短剧模式显示。
        mBinding.control.fullscreen.setVisibility(isLock() || shortDrama ? View.GONE : View.VISIBLE);
        mBinding.control.keep.setVisibility(mHistory == null ? View.GONE : View.VISIBLE);
        mBinding.control.nightMode.setVisibility(mHistory == null ? View.GONE : View.VISIBLE);
        // 电池+时间与沉浸融合模式内联播放器同规则：全屏、未锁定且已开始播放才显示。
        mBinding.control.batteryInfo.setVisibility(isFullscreen() && !isLock() && mHistory != null && !player().isEmpty() ? View.VISIBLE : View.GONE);
        updateBatteryInfo();
        boolean showPlayParams = PlayerButtonSetting.isVisible(PlayerButtonSetting.PLAY_PARAMS);
        mBinding.control.action.playParams.setVisibility(showPlayParams ? View.VISIBLE : View.GONE);
        mBinding.control.action.playParams.setSelected(mOsd != null && mOsd.isDiagnosticsVisible());
        mBinding.control.osdDiagnostics.setVisibility(PlayerSetting.isOsdDiagnostics() && showPlayParams && !player().isEmpty() ? View.VISIBLE : View.GONE);
        mBinding.control.osdDiagnostics.setAlpha(mOsd != null && mOsd.isDiagnosticsVisible() ? 1f : 0.72f);
        mBinding.control.parse.setVisibility(isFullscreen() && isUseParse() && PlayerButtonSetting.isVisible(PlayerButtonSetting.PARSE) ? View.VISIBLE : View.GONE);
        // 控制栏按钮排：只要在播全屏（横屏/竖屏/短剧一视同仁）就给出同一排按钮
        //（EXO/解码/比例/音轨/字幕/倍速/片头片尾/换源/画质/选集…），与电视端一致。
        // 这一排本身是 HorizontalScrollView，竖屏窄也能横向滑动；小窗/内嵌（非全屏）保持隐藏。
        mBinding.control.action.getRoot().setVisibility(isFullscreen() || isFusionPlayerActionsDocked() ? View.VISIBLE : View.GONE);
        mBinding.control.right.lock.setVisibility(isFullscreen() ? View.VISIBLE : View.GONE);
        // 信息按钮常显：没拿到直链之前也要能看当前阶段的链接，不再依赖「已有播放地址」。
        mBinding.control.info.setVisibility(View.VISIBLE);
        // 顶部投屏图标只根据全屏和播放状态显示。
        mBinding.control.cast.setVisibility(isFullscreen() && mHistory != null && !player().isEmpty() ? View.VISIBLE : View.GONE);
        mBinding.control.center.setVisibility(isLock() ? View.GONE : View.VISIBLE);
        mBinding.control.bottom.setVisibility(isLock() ? View.GONE : View.VISIBLE);
        mBinding.control.back.setVisibility(isLock() ? View.GONE : View.VISIBLE);
        mBinding.control.top.setVisibility(isLock() ? View.GONE : View.VISIBLE);
        mBinding.control.getRoot().setVisibility(View.VISIBLE);
        refreshMpvDecodeText();
        updateDiscMenuTools();
        updateCustomButtonVisibility();
        if (mOsd != null) mOsd.setControlsVisible(true);
        checkFullscreenImg();
        mBinding.control.getRoot().post(() -> PlayerControlFocusHelper.ensureFocus(mBinding.control.getRoot(), mBinding.control.play));
        setR1Callback();
    }

    private boolean canShowPiP(boolean shortDrama) {
        return !shortDrama && !isFullscreen() && !isLock() && !player().isEmpty() && player().haveTrack(C.TRACK_TYPE_VIDEO) && !PiP.noPiP();
    }

    private void hideControl() {
        mBinding.control.getRoot().setVisibility(View.GONE);
        updateDiscMenuTools();
        updateCustomButtonVisibility();
        if (mOsd != null) mOsd.setControlsVisible(false);
        App.removeCallbacks(mR1);
        setOsdSuppressed(false);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (dispatchDiscMenuKey(event)) return true;
        if (isVisible(mBinding.control.getRoot()) && PlayerControlFocusHelper.handleKey(mBinding.control.getRoot(), mBinding.control.play, event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private void setOsdSuppressed(boolean suppressed) {
        if (mOsd != null) mOsd.setSuppressed(suppressed);
    }

    private void onOsdDiagnostics() {
        if (mOsd == null) return;
        mOsd.toggleDiagnostics();
        hideControl();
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

    private void setPlayParamsState() {
        boolean selected = mOsd != null && mOsd.isDiagnosticsVisible();
        mBinding.control.action.playParams.setSelected(selected);
        mBinding.control.action.multiThreadProxy.setSelected(MultiThreadProxySetting.get().enabled());
    }

    private void hideWidgetOverlay() {
        mBinding.widget.seek.setVisibility(View.GONE);
        mBinding.widget.speed.clearAnimation();
        mBinding.widget.speed.setVisibility(View.GONE);
        mBinding.widget.bright.setVisibility(View.GONE);
        mBinding.widget.volume.setVisibility(View.GONE);
    }

    private void hideSheet() {
        getSupportFragmentManager().getFragments().stream().filter(fragment -> fragment instanceof BottomSheetDialogFragment).map(fragment -> (BottomSheetDialogFragment) fragment).forEach(BottomSheetDialogFragment::dismiss);
    }

    private void setTraffic() {
        if (!showParseLoadTip()) Traffic.setSpeed(mBinding.progress.traffic, service() == null ? null : player());
        hidePlaybackProgressIfStale();
        App.post(mR2, 1000);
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

    /**
     * 刷新控制栏的电池+时间块（与沉浸融合模式 TmdbDetailActivity.updateMobileInlineControlStatus
     * 同源：都走 BatteryUtil 与 Formatters.TIME）。容器隐藏时直接返回，避免无谓地注册
     * ACTION_BATTERY_CHANGED 粘性广播；电量读不到（level < 0）时整条隐藏，不显示错误档位。
     */
    private void updateBatteryInfo() {
        if (!isVisible(mBinding.control.batteryInfo)) return;
        mBinding.control.batteryTime.setText(LocalDateTime.now().format(Formatters.TIME));
        int level = BatteryUtil.getLevel(this);
        if (level < 0) {
            mBinding.control.batteryInfo.setVisibility(View.GONE);
            return;
        }
        mBinding.control.battery.setImageResource(BatteryUtil.getIcon(level));
    }

    private void setOrient() {
        if (isPort() && isAutoRotate()) setRequestedOrientation(PlaybackOrientation.getPortAutoRotateOrientation());
        if (isLand() && isAutoRotate()) setRequestedOrientation(PlaybackOrientation.getLandAutoRotateOrientation());
    }

    private void setR1Callback() {
        App.post(mR1, Constant.INTERVAL_HIDE);
    }

    private void setArtwork(String url) {
        // 历史卡片已经拿到可用海报/截图后不再改写，避免详情页空图把卡片打回首字占位。
        if (mHistory != null && !TextUtils.isEmpty(url) && History.isMissingArtwork(mHistory.getVodPic())) {
            mHistory.setVodPic(url);
        }
        if (mHistory == null || TextUtils.isEmpty(mPlaybackEpisodeKey)) loadArtwork(url, mPlaybackEpisodeKey);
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
        String requestUrl = Objects.toString(url, "");
        String requestOwner = Objects.toString(owner, "");
        mArtworkRequestUrl = requestUrl;
        mArtworkRequestOwner = requestOwner;
        updateAudioMiniPlayer();
        if (TextUtils.isEmpty(requestUrl)) {
            mBinding.exo.setDefaultArtwork(null);
            mBinding.audioCover.setImageResource(R.drawable.artwork);
            updateAudioArtworkColor(null);
            return;
        }
        mBinding.audioCover.setImageResource(R.drawable.artwork);
        ImgUtil.load(this, requestUrl, new CustomTarget<>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                if (isFinishing() || isDestroyed()) return;
                if (!isCurrentArtworkRequest(requestUrl, requestOwner)) return;
                mBinding.exo.setDefaultArtwork(resource);
                mBinding.audioCover.setImageDrawable(resource);
                updateAudioArtworkColor(resource);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                if (isFinishing() || isDestroyed()) return;
                if (!isCurrentArtworkRequest(requestUrl, requestOwner)) return;
                mBinding.exo.setDefaultArtwork(errorDrawable);
                if (errorDrawable == null) mBinding.audioCover.setImageResource(R.drawable.artwork);
                else mBinding.audioCover.setImageDrawable(errorDrawable);
                updateAudioArtworkColor(errorDrawable);
            }
        });
    }

    private String getContextWall() {
        if (!TextUtils.isEmpty(getWallPic())) return getWallPic();
        if (mHistory != null && !TextUtils.isEmpty(mHistory.getWallPic())) return mHistory.getWallPic();
        // SMB 这类没有真实详情的条目，mVod.getPic() 一直是 push_image 占位（纸飞机）；
        // 它排在 mHistory.getVodPic() 前面就会把真图挡住，所以占位图直接跳过。
        if (mVod != null && !TextUtils.isEmpty(mVod.getPic()) && !History.isMissingArtwork(mVod.getPic())) {
            return mVod.getPic();
        }
        if (mHistory != null && !TextUtils.isEmpty(mHistory.getVodPic())) return mHistory.getVodPic();
        return getPic();
    }

    private String lockContextWall(String url) {
        String wall = Objects.toString(url, "");
        // 占位图（纸飞机）不算「已锁定」：它进页时先到，会把后面拿到的真图永远挡住。
        if (History.isMissingArtwork(mContextWallLockedUrl)) mContextWallLockedUrl = null;
        if (History.isMissingArtwork(wall)) return mContextWallLockedUrl == null ? wall : mContextWallLockedUrl;
        if (mContextWallLockedUrl == null) mContextWallLockedUrl = wall;
        return mContextWallLockedUrl;
    }

    private void setContextWall(String url) {
        setContextWall(url, false);
    }

    private void setContextWall(String url, boolean skipLock) {
        if (!Setting.isPlaybackArtworkWall() && !isRuntimeFusionMode() && !shouldUseTmdbBackdropSurface()) {
            mContextWallUrl = "";
            hideContextWall();
            return;
        }
        // 轮播场景（原生增强/Fusion 的 backdrop 变化）需要跳过锁定，否则永远只显示第一张
        String wall = skipLock ? Objects.toString(url, "") : lockContextWall(url);
        if (TextUtils.isEmpty(wall)) {
            mContextWallUrl = "";
            hideContextWall();
            return;
        }
        if (Objects.equals(mContextWallUrl, wall)) {
            android.util.Log.d("VideoActivity", "setContextWall: URL 相同，跳过（wall=" + wall + ")");
            return;
        }
        android.util.Log.d("VideoActivity", "setContextWall: 切换背景 wall=" + wall);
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
                android.util.Log.d("VideoActivity", "setContextWall: 图片加载完成");
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                if (!Objects.equals(mContextWallUrl, wall)) return;
                mContextWallUrl = "";
                hideContextWall();
                android.util.Log.w("VideoActivity", "setContextWall: 图片加载失败");
            }
        });
    }

    private void resetContextWallAlpha() {
        mBinding.contextWall.animate().cancel();
        mBinding.contextWall.setAlpha(1f);
    }

    private void restoreContextWall() {
        if (!Setting.isPlaybackArtworkWall() && !isRuntimeFusionMode() && !shouldUseTmdbBackdropSurface()) return;
        String wall = getContextWall();
        if (TextUtils.isEmpty(wall)) {
            hideContextWall();
        } else if (Objects.equals(mContextWallUrl, wall) && mBinding.contextWall.getDrawable() != null) {
            resetContextWallAlpha();
            mBinding.contextWall.setBackgroundColor(Color.TRANSPARENT);
            mBinding.contextWall.setVisibility(View.VISIBLE);
        } else {
            mContextWallUrl = "";
            setContextWall(wall);
        }
    }

    private void hideContextWall() {
        resetContextWallAlpha();
        mBinding.contextWall.setImageDrawable(null);
        mBinding.contextWall.setBackgroundColor(0x00000000);
        mBinding.contextWall.setVisibility(View.GONE);
    }

    private void checkFlag(Vod item) {
        boolean empty = item.getFlags().isEmpty();
        mBinding.flag.setVisibility(empty ? View.GONE : View.VISIBLE);
        boolean preservePlayback = mRestoringConfigurationPlayback && service() != null && !player().isEmpty();
        if (preservePlayback) {
            if (!empty) restoreFlagSelectionWithoutPlayback();
        } else if (!getPlayId().isEmpty()) {
            var match = empty ? null : VodPlaybackController.resolveExplicitEpisode(mFlagAdapter.getItems(), mHistory.getFlag(), getPlayId());
            if (match == null) {
                if (!empty) {
                    selectFlag(mHistory.getFlag());
                    if (mHistory.isRevSort()) reverseEpisode(true);
                }
                showMissingEpisodeError(R.string.error_episode_not_found);
            } else {
                selectFlag(match.flag());
                mPendingExplicitEpisodeHistoryMatch = true;
                clearPlayId();
                selectEpisode(match.episode(), false, false);
                if (mHistory.isRevSort()) reverseEpisode(true);
            }
        } else if (empty) {
            startFlow();
        } else if (mImmersiveAudioResolved != null) {
            applyImmersiveAudioSelection(mImmersiveAudioResolved);
            if (mHistory.isRevSort()) reverseEpisode(true);
        } else {
            mProgrammaticFlagSwitch = true;
            onItemClick(resolveHistoryPlaybackFlag(item.getFlags()));
            mProgrammaticFlagSwitch = false;
            if (mHistory.isRevSort()) reverseEpisode(true);
        }
        if (preservePlayback) SpiderDebug.log("karaoke-result", "configuration restore preserved playback key=%s episode=%s", player().getKey(), mHistory.getVodRemarks());
        mRestoringConfigurationPlayback = false;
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
        // 首次播放可能还没有历史行；先落一条空封面记录，截图回调才能按 key 更新，
        // 而不是等到退出播放才插入，导致第一张历史卡片一直停在纸飞机/首字占位。
        syncHistory();
        // 历史就绪即预约封面截图；首帧/READY 的调用会被同一 key 去重。
        scheduleWebHomeSnapshot();
        return true;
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
        if (mEpisodeAdapter != null) mEpisodeAdapter.setFallbackStillUrl(getEpisodeFallbackStillUrl());
    }

    private String getEpisodeFallbackStillUrl() {
        // 分集无专属剧照时的兜底图按设备比例选：宽屏优先横向 backdrop，窄屏优先纵向海报，
        // 首选比例缺图时退到另一种，避免宽卡片被竖海报撑裂或窄卡片留大片空白。
        return EpisodeCardImagePolicy.fallbackFor(
                getEpisodeFallbackBackdropUrl(), getEpisodeFallbackPosterUrl(), isWideScreen());
    }

    private String getEpisodeFallbackPosterUrl() {
        // getPosterUrl() 内部已带 tmdbItem.getPosterUrl() 兜底。下面几项是进场 intent 的值，
        // 从 TMDB 详情页进来时可能全为空。
        if (mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            String poster = mTmdbUIAdapter.getPosterUrl();
            if (!TextUtils.isEmpty(poster)) return poster;
        }
        if (!TextUtils.isEmpty(getPic())) return getPic();
        if (!TextUtils.isEmpty(getTmdbVodPic())) return getTmdbVodPic();
        if (mVod != null && !TextUtils.isEmpty(mVod.getPic())) return mVod.getPic();
        return mHistory == null ? "" : mHistory.getVodPic();
    }

    private boolean isWideScreen() {
        return ResUtil.getScreenWidth(this) >= ResUtil.getScreenHeight(this);
    }

    private String getEpisodeFallbackBackdropUrl() {
        // 有 TMDB 条目时只认它自己的剧照，避免重新匹配后旧横图挡在当前条目的海报前面。
        // 没有 TMDB 条目（纯原生源）才退 intent 的 wallPic：它随 onNewIntent 的 putExtras 跟随
        // 条目刷新，且按约定是横图，宽卡片靠它免吃竖海报。这里不能用 getContextWall()——
        // 那条链混了 mVod.getPic()/mHistory.getVodPic() 等竖海报，与按比例选图的约定相悖。
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return getWallPic();
        java.util.List<String> photos = mTmdbUIAdapter.getPhotos();
        return photos == null || photos.isEmpty() ? "" : photos.get(0);
    }

    private boolean hasInitialPreview() {
        return !getName().isEmpty() || !getPic().isEmpty() || !getWallPic().isEmpty();
    }

    /** TMDB 富集是否仍在进行：决定要不要先填充会被 TMDB 覆盖的站源文本。 */
    private boolean isTmdbDetailEnrichmentPending() {
        return shouldLoadTmdbDetail() && !mTmdbContentLoaded && !mTmdbFallbackToNative;
    }

    private boolean shouldWaitForTmdbDetailReveal() {
        return isTmdbDetailEnrichmentPending() && !mNativePreviewShown && !shouldRevealShellWhileLoading();
    }

    /**
     * 原生增强以及从独立 TMDB 详情页直达播放时都立即揭开页面骨架，
     * 加载态只由播放器窗口内那一层表达，避免整页先显示主题色遮盖层。
     */
    private boolean shouldRevealShellWhileLoading() {
        // 影视原生与原生增强一样由播放器窗口表达加载态，避免进场后整页再转一次。
        return isRuntimeOriginalEnhancedMode() || isRuntimeDirectMode() || getIntent().hasExtra(EXTRA_TMDB_DETAIL_THEME);
    }

    private boolean canRevealPlaybackContent() {
        return mVod != null || !shouldWaitForTmdbDetailReveal();
    }

    private void showInitialPreview() {
        // 原生增强把详情与播放放在同一页：进入即揭开骨架并填上 intent 已知的标题，
        // 否则 ProgressLayout 停在初始态、随后被 getDetail 的整页转圈盖掉。
        if (shouldRevealShellWhileLoading()) {
            if (!mBinding.progressLayout.isContent()) mBinding.progressLayout.showContent();
            if (!getName().isEmpty()) mBinding.name.setText(getName());
        }
        if (!getPic().isEmpty()) setArtwork(getPic());
        else if (!getWallPic().isEmpty()) setContextWall(getWallPic());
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
        return TextUtils.isEmpty(playName) ? null : flag.find(playName, true);
    }

    private void saveHistory() {
        saveHistory(false);
    }

    private void saveHistory(boolean exit) {
        if (isOriginSession()) { persistOriginProgress(exit); return; }
        if (mHistory == null || Setting.isIncognito()) return;
        boolean hasPlayback = service() != null && isOwner() && !player().isEmpty();
        if (hasPlayback) {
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
        // 图集/小说预览是阅读行为，不该在视频历史里留一条空进度记录（阅读侧另有记录）
        if (isPictureMode() || isNovelPreviewMode()) return;
        boolean hasPlayback = service() != null && isOwner() && !player().isEmpty();
        if (!canSavePlaybackHistory(mHistory) && !hasPlayback) return;
        History history = mHistory.copy();
        Task.execute(() -> {
            history.save();
            // 持久化集数位置缓存
            EpisodePositionCache.get().save();
            if (exit) RefreshEvent.history();
        });
    }

    private void syncHistory() {
        if (isOriginSession()) { persistOriginProgress(false); return; }
        if (isPictureMode() || isNovelPreviewMode()) return;
        if (mHistory == null || Setting.isIncognito()) return;
        History history = mHistory.copy();
        Task.execute(history::save);
    }

    private void updateHistory(Episode item) {
        updateHistory(item, true);
    }

    private void updateHistory(Episode item, boolean sampleCurrent) {
        Flag flag = getFlag();
        String vodFlag = flag == null ? "" : flag.getFlag();
        Episode historyEpisode = withSourceSeasonEpisodeIdentity(item);
        boolean matchById = mPendingExplicitEpisodeHistoryMatch || TorrentUrl.match(item.getUrl());
        mPendingExplicitEpisodeHistoryMatch = false;
        boolean versionAware = flag != null && flag.containsEpisodeUrl(mHistory.getEpisode());
        boolean sameEpisode = matchById
                ? VodPlaybackController.matchesHistoryEpisode(mHistory, item, true)
                : historyEpisode.matchesPlayback(mHistory.getEpisode(), versionAware);
        boolean sameFlag = TextUtils.equals(mHistory.getVodFlag(), vodFlag);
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

    private void checkControl() {
        if (isVisible(mBinding.control.getRoot())) showControl();
    }

    private void checkKeepImg() {
        mBinding.control.keep.setImageResource(Keep.find(getHistoryKey()) == null ? R.drawable.ic_control_keep_off : R.drawable.ic_control_keep_on);
        updateTmdbKeepState();
    }

    private void checkLockImg() {
        mBinding.control.right.lock.setImageResource(isLock() ? R.drawable.ic_control_lock_on : R.drawable.ic_control_lock_off);
    }

    private void checkFullscreenImg() {
        mBinding.control.fullscreen.setImageResource(isFullscreen() ? R.drawable.ic_control_fullscreen_exit : R.drawable.ic_control_fullscreen);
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
        if (mTmdbHeaderView != null) {
            mTmdbHeaderView.setFollowingVisible(eligible);
            mTmdbHeaderView.setFollowingSelected(followed);
        }
    }

    private void updatePlaybackDetails(Vod item) {
        if (mHistory != null) updateVod(item, true);
    }

    private void updateVod(Vod item) {
        updateVod(item, false);
    }

    private void updateVod(Vod item, boolean partial) {
        restoreMetadataViews();
        if (!partial) {
            if (mVod != item) mSourceEpisodeSeasonCache.clear();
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
        if (name) mBinding.name.setText(item.getName());
        // 原生增强：TMDB 富集完成后回写题材/地区/演员/主创到 History（enrichVod 已填充 item，仅补空字段）
        if (mHistory != null) {
            mHistory.enrichMeta(item.getTypeName(), item.getArea(), item.getActor(), item.getDirector(), item.getYear());
        }
        // 跨源聚合：TMDB 匹配完成后把 tmdbId 盖章到 History，供列表去重与跨源续播使用（不依赖脆弱的名称回查缓存）
        boolean tmdbIdStamped = !partial && stampHistoryTmdbId();
        updateFlag(getFlag(), item.getFlags());
        if (historyReloaded) resumeHistoryAfterTmdbMatch();
        boolean episodeTitleChanged = refreshCurrentHistoryEpisodeTitle();
        mBinding.control.title.setText(getPlaybackControlTitle());
        // 详情页加载完成后才拿到的海报，也要回填到仍为空的历史；已有真实海报不覆盖，
        // 仍为空时再交给后面的非黑屏截图兜底。
        if (pic) applyInitialHistoryArtwork(item);
        if (pic) setArtwork(item.getPic());
        if (pic || name) setMetadata();
        // key 迁移后必须写回，避免 replace 删旧 key 后未 save 导致历史消失
        if (keyChanged || pic || name || episodeTitleChanged || tmdbIdStamped) syncHistory();
        if (pic || name) updateKeep();
        if (id) updateNavigationKey();
        if (mMetadataSession != null && mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            mMetadataSession.updateTmdb(TmdbMetadataProvider.fromTmdb(mTmdbUIAdapter.getTmdbItem(), mTmdbUIAdapter.getTmdbDetail(), mTmdbUIAdapter.getCast(), mTmdbUIAdapter.getCreators()), mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbItem(), mTmdbUIAdapter == null ? null : mTmdbUIAdapter.getTmdbDetail());
        }
        PlaybackEventCollector.get().updateHistory(mHistory);
        setText(item, partial);

        // TMDB 模式：数据加载完成后填充头部面板
        if (!partial && mTmdbHeaderView != null) {
            boolean loaded = mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded();
            android.util.Log.d("VideoActivity", "updateVod - TMDB isLoaded=" + loaded);
            if (loaded) {
                bindLoadedTmdbDetail();
            } else {
                android.util.Log.d("VideoActivity", "TMDB 加载失败，回退到原生详情");
                showNativeDetailFallback(item);
                if (shouldShowAutoTmdbMatchDialog(item)) showManualTmdbMatchDialog();
            }
        }
    }

    private String tmdbEpisodeCompactText() {
        return mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()
                ? "" : mTmdbUIAdapter.getEpisodeCompactText();
    }

    private void bindLoadedTmdbDetail() {
        if (mTmdbHeaderView == null || mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        mTmdbFallbackToNative = false;
        hideNativePersonalRecommendations();
        moveFlagAndEpisodeToTmdb();
        restoreMetadataViews();
        mTmdbHeaderView.bind(mTmdbUIAdapter);
        applySourceOnlyActionVisibility();
        applyMetadataOverlay(mMetadataOverlay);
        loadTmdbRelatedVideosForCurrentEpisode();
        styleTmdbSourceInFlagTitle();
        applyTmdbPlaybackControlColors();
        applyFusionPlayerBelowSpacing();
        updateTmdbKeepState();
        requestIntroSkipPlan();
        refreshLyrics();
    }

    /** Keep the mobile download action next to the TMDB match button instead of giving it a row. */
    private void installTmdbDownloadAction(View tmdbRoot) {
        if (mTmdbDownloadAction != null || tmdbRoot == null) return;
        // 电视端全屏控制栏已有投屏按钮，这个详情行按钮只在手机端打开，布局默认 gone
        MaterialButton cast = tmdbRoot.findViewById(R.id.tmdbCastAction);
        if (cast != null) {
            cast.setVisibility(View.VISIBLE);
            cast.setOnClickListener(guarded(this::onCast));
        }
        MaterialButton download = tmdbRoot.findViewById(R.id.tmdbDownload);
        if (download == null) return;
        download.setVisibility(View.VISIBLE);
        download.setOnClickListener(guarded(this::onDownload));
        mTmdbDownloadAction = download;
    }

    private void refreshTmdbRecommendations() {
        if (mTmdbHeaderView == null || mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        mTmdbHeaderView.refreshRecommendations();
    }

    private void refreshTmdbRelatedVideos() {
        if (mTmdbHeaderView == null || mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        mTmdbHeaderView.refreshRelatedVideos();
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
        if (mTmdbHeaderView != null) mTmdbHeaderView.refreshRelatedVideos();
    }

    private void refreshTmdbPersonalRecommendations() {
        if (mTmdbHeaderView == null || mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        mTmdbHeaderView.refreshPersonalRecommendationRows();
    }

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
        if (mTmdbUIAdapter == null || !mTmdbUIAdapter.isLoaded()) return;
        mSourceEpisodeSeasonCache.clear();
        updateEpisodeSeasonContext();
        if (mTmdbHeaderView != null) {
            restoreMetadataViews();
            mTmdbHeaderView.refreshEpisodeMetadata();
            applyMetadataOverlay(mMetadataOverlay);
        }
        if (mEpisodeAdapter == null || mEpisodeGroupAdapter == null || mFlagAdapter == null || mFlagAdapter.isEmpty()) return;
        Flag flag = getFlag();
        if (flag == null) return;
        List<Episode> items = flag.getEpisodes();
        int size = items.size();
        boolean useTmdbCard = shouldUseTmdbEpisodeCards(items);
        boolean showViewMode = size > 1;
        if (showViewMode) mEpisodeGridMode = Setting.getTmdbEpisodeGridMode();
        if (!showViewMode) mEpisodeGridMode = true;
        PlayerButtonSetting.apply(mBinding.control.action.episodes, PlayerButtonSetting.EPISODES, size >= 2);
        PlayerButtonSetting.apply(mBinding.control.action.next, PlayerButtonSetting.NEXT, size >= 2);
        PlayerButtonSetting.apply(mBinding.control.action.prev, PlayerButtonSetting.PREV, size >= 2);
        applyActionButtonVisibility();
        mBinding.control.next.setVisibility(size < 2 ? View.GONE : View.VISIBLE);
        mBinding.control.prev.setVisibility(size < 2 ? View.GONE : View.VISIBLE);
        mBinding.reverse.setVisibility(size < 2 ? View.GONE : View.VISIBLE);
        if (mBinding.episodeViewMode != null) mBinding.episodeViewMode.setVisibility(showViewMode ? View.VISIBLE : View.GONE);
        if (mBinding.episodeFileName != null) mBinding.episodeFileName.setVisibility(showViewMode ? View.VISIBLE : View.GONE);
        mBinding.episode.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        mBinding.more.setVisibility(View.GONE);
        int maxGroupSize = shouldUseTmdbDetailLayout() ? EpisodeRangePolicy.CARD_PAGE_MAX_SIZE : 0;
        List<EpisodeGroupAdapter.Group> groups = EpisodeGroupAdapter.build(size, getSelectedEpisodePosition(items), mHistory != null && mHistory.isRevSort(), maxGroupSize);
        mEpisodeGroupAdapter.addAll(groups);
        updateEpisodeGroupVisibility();
        List<Episode> displayItems = getEpisodeDisplayItems(items);
        updateEpisodeFallbackStillUrl();
        mEpisodeAdapter.setUseTmdbCard(useTmdbCard);
        mEpisodeAdapter.setNativeGridExpanded(mEpisodeGridMode && !useTmdbCard && isOriginalEnhancedEpisodeFallback());
        mEpisodeAdapter.setViewType(!mEpisodeGridMode ? ViewType.HORI : ViewType.GRID);
        mEpisodeAdapter.refreshMetadata(displayItems);
        updateEpisodeLayout(displayItems, useTmdbCard);
        if (shouldUseEpisodeRangePaging(items)) scrollToPosition(mBinding.episodeGroup, mEpisodeGroupAdapter.getPosition());
        else selectEpisodeGroupByPosition(mEpisodeAdapter.getPosition());
        updateEpisodeViewModeButton();
        updateEpisodeFileNameButton();
        boolean episodeTitleChanged = refreshCurrentHistoryEpisodeTitle();
        mBinding.control.title.setText(getPlaybackControlTitle());
        if (episodeTitleChanged) syncHistory();
        if (mHistory != null) PlaybackEventCollector.get().updateHistory(mHistory);
        scrollEpisodeToSelected();
        mBinding.episode.post(this::updateEpisodeViewportHeight);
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
     * 季号不可靠且当前线路混排多季时，放弃集数播放位置缓存。
     * 这种线路里两季都有"第01集"，裸集名会让没看过的一集读到另一季已看完的进度、直接跳到结尾。
     * 从头开始播比跳到错误位置好。写入侧一并跳过，避免继续污染这些有歧义的槽位。
     */
    private boolean skipEpisodePositionCache() {
        return currentSourceSeasonNumber() < 0 && mSourceEpisodeSeasonCache.hasMixedSeasons(getFlag());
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
        if (mHistory == null || mFlagAdapter == null || mFlagAdapter.isEmpty()) return false;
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
                    if (target == item || target.getEpisodes() == item.getEpisodes()) return;
                    target.mergeEpisodes(item.getEpisodes(), mHistory.isRevSort());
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

        @Override
        public void onAudio() {
            setAudioOnly(true);
            syncPiPForPlaybackMode();
            moveTaskToBack(true);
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
                    mOriginFallbackHistory = history;
                    showOriginError("原源播放失败：" + reason + (mOriginFallbackPending
                            ? "，将按全局历史续播设置匹配当前源" : "，全局历史续播已关闭"));
                    App.post(VideoActivity.this::dispatchOriginFallback, 2000);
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

    /**
     * 原源起播前失败后的全局续播派发：错误文案先留 2 秒再匹配，避免用户还没看到失败就被换页。
     * 目标入口启动成功后才结束本页：同 key/id 的 VideoActivity 是 singleTop，先结束会把新入口变成 onNewIntent。
     */
    private void dispatchOriginFallback() {
        if (isFinishing() || isDestroyed()) return;
        // 全局续播关闭时 pending 为 false：错误页原地保留，不再触发匹配，也不再重复提示。
        if (!mOriginFallbackPending) return;
        History history = mOriginFallbackHistory;
        if (history == null) return;
        HistoryResumeCoordinator.fallbackToCurrent(this, history, () -> {
            mOriginFallbackPending = false;
            markPlaybackExiting();
            finish();
        });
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


    // C101: see the leanback flavor note; deferring keeps the loading spinner animating
    // while PlaybackService builds PlayerManager and the ExoPlayer instance.
    @Override
    protected boolean deferPlaybackServiceBinding() {
        return true;
    }

    @Override
    protected void onControllerReadyReconciled() {
        // 控制器就绪只代表能读播放器状态，不代表画面已经出来：这里同样按首帧判，否则
        // 起播阶段一建好控制器就把圈收掉，画面还是黑的（续播位置不为 0 时尤其明显）。
        if (canRevealPlaybackOnReady()) showPlaybackContent();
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
    }

    @Override
    protected void onTracksChanged() {
        updateAudioOnlyState();
        syncPiPForPlaybackMode();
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

    private void updateAudioOnlyState() {
        if (service() == null) return;
        setAudioOnly(mAudioMiniMode || LyricsController.isAudioOnly(player()));
        syncDesktopLyricsAudioContent();
        setAudioStageVisible(shouldUseImmersiveAudio());
        setKaraokeActionState();
    }

    private void syncDesktopLyricsAudioContent() {
        if (service() != null) service().setDesktopLyricsAudioContent(isAudioOnly() || isMusicLike());
    }

    private void setAudioStageVisible(boolean visible) {
        boolean immersiveEnabled = PlayerSetting.isImmersiveAudioMode();
        visible = visible && immersiveEnabled;
        if (visible) ensureImmersiveAudioControllers();
        if (visible && isAutoRotate() && !isLock() && !isRotate()) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        if (mAudioStageVisible == visible) {
            syncPiPForPlaybackMode();
            updateAudioStageText();
            updateAudioStageControls();
            return;
        }
        mAudioStageVisible = visible;
        syncPiPForPlaybackMode();
        if (!visible) mAudioLightEffectAnimated = false;
        applyStatusBarSpacer();
        applyAudioStageInsets();
        mBinding.audioStage.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) mBinding.audioStage.bringToFront();
        if (visible) applyAudioBackground();
        mBinding.lyrics.setSuppressed(!immersiveEnabled || visible);
        mBinding.audioLyrics.setSuppressed(!visible);
        syncKaraokeStageVisibility();
        applyAudioStageLayout(visible);
        applyAudioPageMode(visible);
        updateAudioStageText();
        updateAudioStageControls();
    }

    private void syncKaraokeStageVisibility() {
        if (mBinding == null) return;
        if (!PlayerSetting.isImmersiveAudioMode()) {
            if (mBinding.karaoke != null) mBinding.karaoke.setVisibility(View.GONE);
            mBinding.audioKaraoke.setSpectrumMode(false);
            mBinding.audioKaraoke.setVisibility(View.GONE);
            return;
        }
        if (mAudioStageVisible) {
            if (mBinding.karaoke != null) mBinding.karaoke.setVisibility(View.GONE);
            boolean karaokeMode = PlayerSetting.isKaraokeMode();
            mBinding.audioKaraoke.setSpectrumMode(!karaokeMode);
            if (karaokeMode && mBinding.audioKaraoke.getVisibility() == View.GONE) mBinding.audioKaraoke.setVisibility(View.INVISIBLE);
        } else {
            mBinding.audioKaraoke.setSpectrumMode(false);
            mBinding.audioKaraoke.setVisibility(View.GONE);
        }
    }

    private void applyAudioStageLayout(boolean visible) {
        if (isFullscreen() || isInPictureInPictureMode()) return;
        if (!visible) {
            if (mFrameHeight > 0) mFrameParams.height = mFrameHeight;
        } else if (isPort()) {
            mFrameParams.height = 0;
        } else {
            mFrameParams.height = mFrameHeight;
        }
        mBinding.video.setLayoutParams(mFrameParams);
    }

    private void applyAudioPageMode(boolean visible) {
        if (mBinding.videoShadow != null) mBinding.videoShadow.setVisibility(visible ? View.GONE : View.VISIBLE);
        mBinding.name.setVisibility(visible ? View.GONE : View.VISIBLE);
        mBinding.remark.setVisibility(visible ? View.GONE : View.VISIBLE);
        mBinding.site.setVisibility(visible ? View.GONE : mBinding.site.getText().length() == 0 ? View.GONE : View.VISIBLE);
        mBinding.other.setVisibility(visible ? View.GONE : mBinding.other.getText().length() == 0 ? View.GONE : View.VISIBLE);
        mBinding.director.setVisibility(visible ? View.GONE : mBinding.director.getText().length() == 0 ? View.GONE : View.VISIBLE);
        mBinding.actor.setVisibility(visible ? View.GONE : mBinding.actor.getText().length() == 0 ? View.GONE : View.VISIBLE);
        mBinding.contentLayout.setVisibility(visible ? View.GONE : mBinding.content.getText().length() == 0 ? View.GONE : View.VISIBLE);
        mBinding.actionRow.setVisibility(visible ? View.GONE : View.VISIBLE);
        refreshMetadataContent();
        mBinding.flag.setVisibility(visible || mFlagAdapter == null || mFlagAdapter.isEmpty() ? View.GONE : View.VISIBLE);
        boolean qualityVisible = mQualityAdapter != null && mQualityAdapter.getItemCount() > 1;
        boolean episodeGroupVisible = mEpisodeGroupAdapter != null && mEpisodeGroupAdapter.getItemCount() > 1;
        boolean episodeVisible = mEpisodeAdapter != null && mEpisodeAdapter.getItemCount() > 0;
        boolean quickVisible = mQuickAdapter != null && mQuickAdapter.getItemCount() > 0;
        mBinding.qualityText.setVisibility(visible || !qualityVisible ? View.GONE : View.VISIBLE);
        mBinding.quality.setVisibility(visible || !qualityVisible ? View.GONE : View.VISIBLE);
        mBinding.episodeGroup.setVisibility(visible || !episodeGroupVisible ? View.GONE : View.VISIBLE);
        mBinding.episode.setVisibility(visible || !episodeVisible ? View.GONE : View.VISIBLE);
        mBinding.quick.setVisibility(visible || !quickVisible ? View.GONE : View.VISIBLE);
    }

    private void updateAudioStageText() {
        if (mBinding == null) return;
        String title = getAudioStageTitle();
        String subtitle = getAudioStageArtist(title);
        mBinding.audioTitle.setText(TextUtils.isEmpty(title) ? getString(R.string.player_audio_badge_audio) : title);
        mBinding.audioSubtitle.setText(subtitle);
        updateAudioMiniPlayer();
        mBinding.audioSubtitle.setVisibility(TextUtils.isEmpty(subtitle) ? View.GONE : View.VISIBLE);
        mBinding.audioBadgeLyrics.setText(PlayerSetting.isKaraokeMode() ? getString(R.string.player_karaoke_mode) : getString(R.string.player_audio_badge_lyrics));
    }

    private void updateAudioStageControls() {
        if (mBinding == null) return;
        if (mAudioStageVisible) applyAudioPageMode(true);
        boolean hasPrev = hasAdjacentEpisode(-1);
        boolean hasNext = hasAdjacentEpisode(1);
        mBinding.audioPrev.setEnabled(hasPrev);
        mBinding.audioPrev.setAlpha(hasPrev ? 1f : 0.35f);
        mBinding.audioNext.setEnabled(hasNext);
        mBinding.audioNext.setAlpha(hasNext ? 1f : 0.35f);
        mBinding.audioQueueAction.setEnabled(true);
        mBinding.audioQueueAction.setAlpha(1f);
        setAudioRepeatSelected(service() != null && player().isRepeatOne());
        mBinding.audioKaraokeAction.setSelected(PlayerSetting.isKaraokeMode());
        mBinding.audioKeepAction.setSelected(Keep.find(getHistoryKey()) != null);
        checkAudioPlayImg(service() != null && player().isPlaying());
        syncAudioCoverRotation();
        updateAudioMiniPlayer();
    }

    private void applyAudioBackground() {
        if (mBinding == null) return;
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

    private void updateAudioArtworkColor(@Nullable Drawable drawable) {
        mAudioArtworkColor = extractAudioArtworkColor(drawable);
        if (mAudioStageVisible && PlayerSetting.getAudioBackground() == PlayerSetting.AUDIO_BACKGROUND_ARTWORK) applyAudioBackground();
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

    private void setAudioRepeatSelected(boolean selected) {
        if (mBinding == null) return;
        mBinding.audioRepeatAction.setSelected(selected);
        mBinding.audioRepeatAction.setAlpha(selected ? 1f : 0.62f);
    }

    private void syncAudioCoverRotation() {
        if (!mAudioStageVisible || mAudioMiniMode || service() == null || !player().isPlaying()) {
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

    private String getAudioStageTitle() {
        String currentTrack = getCurrentTrackMetadata();
        if (!TextUtils.isEmpty(currentTrack)) return splitCurrentTrack(currentTrack)[0];
        Episode episode = getEpisode();
        String queuedTitle = mAudioQueueTitles.get(audioQueueEpisodeKey(episode));
        if (!TextUtils.isEmpty(queuedTitle)) return queuedTitle;
        AudioPlaylistStore.Entry entry = findCurrentAudioPlaylistEntry(episode);
        if (entry != null) return getAudioQueueSongTitle(entry.title, entry.name);
        if (isAudioQueueEpisode(episode) && !TextUtils.isEmpty(episode.getDisplayName())) return episode.getDisplayName();
        if (mHistory != null && !TextUtils.isEmpty(mHistory.getVodName())) return mHistory.getVodName();
        if (!TextUtils.isEmpty(getName())) return getName();
        CharSequence text = mBinding.name.getText();
        return text == null ? "" : text.toString();
    }

    private String getAudioStageArtist(String title) {
        String currentTrack = getCurrentTrackMetadata();
        if (!TextUtils.isEmpty(currentTrack)) return splitCurrentTrack(currentTrack)[1];
        Episode item = getEpisode();
        String queuedArtist = mAudioQueueArtists.get(audioQueueEpisodeKey(item));
        if (!TextUtils.isEmpty(queuedArtist)) return queuedArtist;
        AudioPlaylistStore.Entry entry = findCurrentAudioPlaylistEntry(item);
        if (entry != null && !TextUtils.isEmpty(entry.artist)) return entry.artist;
        String episode = item == null ? "" : item.getName();
        String artist = getArtistFromEpisode(title, cleanAudioEpisodeForArtist(episode));
        return TextUtils.equals(artist, title) ? "" : artist;
    }

    private String getCurrentTrackMetadata() {
        if (service() == null || player().getMetadata() == null) return "";
        MediaMetadata metadata = player().getMetadata();
        if (metadata.subtitle != null && !TextUtils.isEmpty(metadata.subtitle.toString().trim())) return metadata.subtitle.toString().trim();
        if (metadata.artist != null && !TextUtils.isEmpty(metadata.artist.toString().trim())) return metadata.artist.toString().trim();
        return "";
    }

    private void syncCurrentAudioPlaylistMetadata() {
        if (!mAudioStageVisible || service() == null) return;
        Episode episode = getPlaybackEpisode();
        if (episode == null) return;
        AudioPlaylistStore.Entry entry = findCurrentAudioPlaylistEntry(episode);
        String track = getCurrentTrackMetadata();
        if (TextUtils.isEmpty(track) || !isCurrentAudioQueueTrack(track, episode)) return;
        String[] parts = splitCurrentTrack(track);
        String title = parts[0];
        String artist = parts[1];
        if (!isUsefulAudioQueueTitle(title, episode)) return;
        String key = audioQueueEpisodeKey(episode);
        boolean changed = !TextUtils.equals(title, mAudioQueueTitles.get(key));
        if (!TextUtils.isEmpty(artist) && !TextUtils.equals(artist, mAudioQueueArtists.get(key))) changed = true;
        if (!changed) return;
        mAudioQueueTitles.put(key, title);
        if (!TextUtils.isEmpty(artist)) mAudioQueueArtists.put(key, artist);
        AudioPlaylistStore.putMetadata(episode.getUrl(), title, artist);
        if (entry != null) {
            entry.title = title;
            if (!TextUtils.isEmpty(artist)) entry.artist = artist;
            AudioPlaylistStore.upsertItem(entry);
        }
        if (mAudioQueueAdapter != null) mAudioQueueAdapter.notifyDataSetChanged();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("audio-playlist", "metadata learned name=%s title=%s artist=%s", episode.getName(), title, artist);
    }

    private String[] splitCurrentTrack(String value) {
        String text = Objects.toString(value, "").replaceFirst("^\\s*\\d+[.、\\s]+", "").trim();
        for (String separator : new String[]{" - ", " – ", " — "}) {
            int index = text.lastIndexOf(separator);
            if (index > 0 && index + separator.length() < text.length()) {
                return new String[]{text.substring(0, index).trim(), text.substring(index + separator.length()).trim()};
            }
        }
        return new String[]{text, ""};
    }

    private String getAudioQueueDisplayName(Episode episode, boolean active) {
        String fallback = episode == null ? "" : episode.getDisplayName();
        if (!isAudioQueuePlaceholderName(fallback)) return fallback;
        String title = mAudioQueueTitles.get(audioQueueEpisodeKey(episode));
        String artist = mAudioQueueArtists.get(audioQueueEpisodeKey(episode));
        if (active) {
            String track = getCurrentTrackMetadata();
            if (!TextUtils.isEmpty(track) && isCurrentAudioQueueTrack(track, episode)) {
                String[] parts = splitCurrentTrack(track);
                if (isUsefulAudioQueueTitle(parts[0], episode)) {
                    title = parts[0];
                    artist = parts[1];
                }
            }
        }
        if (!isUsefulAudioQueueTitle(title, episode)) return fallback;
        if (TextUtils.isEmpty(artist) || title.contains(artist)) return title;
        return title + " - " + artist;
    }

    private boolean isUsefulAudioQueueTitle(String title, Episode episode) {
        String value = Objects.toString(title, "").trim();
        if (TextUtils.isEmpty(value) || isAudioQueuePlaceholderName(value)) return false;
        if (episode == null || !isAudioQueuePlaceholderName(episode.getDisplayName())) return true;
        String collection = mHistory == null ? "" : Objects.toString(mHistory.getVodName(), "").trim();
        if (!TextUtils.isEmpty(collection) && TextUtils.equals(value, collection)) return false;
        if (!TextUtils.isEmpty(getName()) && TextUtils.equals(value, getName())) return false;
        return !isAudioQueueCollectionTitle(value);
    }

    private boolean isAudioQueuePlaceholderName(String name) {
        String value = Objects.toString(name, "").trim();
        return value.matches("(?i)^(?:\\[?p\\s*0*\\d{1,4}\\]?|0*\\d{1,4})[.．、_\\-\\s]*$");
    }

    private boolean isCurrentAudioQueueTrack(String track, Episode episode) {
        String episodeNumber = audioQueueTrackNumber(episode == null ? "" : episode.getDisplayName(), true);
        if (TextUtils.isEmpty(episodeNumber)) return true;
        String trackNumber = audioQueueTrackNumber(track, false);
        return TextUtils.isEmpty(trackNumber) || TextUtils.equals(trackNumber, episodeNumber);
    }

    private String audioQueueTrackNumber(String text, boolean placeholder) {
        String value = Objects.toString(text, "").trim();
        String number;
        if (placeholder) {
            if (!isAudioQueuePlaceholderName(value)) return "";
            number = value.replaceAll("\\D", "");
        } else {
            number = value.replaceFirst("^\\s*(\\d{1,4})[.．、\\s]+.*$", "$1");
            if (TextUtils.equals(number, value)) return "";
        }
        number = number.replaceFirst("^0+(?!$)", "");
        return number;
    }

    private boolean isAudioQueueCollectionTitle(String title) {
        String value = Objects.toString(title, "").trim().toLowerCase(Locale.ROOT);
        return value.contains("合集")
                || value.contains("歌单")
                || value.contains("排行榜")
                || value.contains("热门歌曲")
                || value.contains("最好听")
                || value.contains("精选")
                || value.matches(".*\\d+\\s*(首|曲).*");
    }

    private AudioPlaylistStore.Entry findCurrentAudioPlaylistEntry(Episode episode) {
        String url = episode == null ? "" : Objects.toString(episode.getUrl(), "");
        if (TextUtils.isEmpty(url)) return null;
        AudioPlaylistStore.Playlist playlist = AudioPlaylistStore.active();
        if (playlist == null || playlist.items == null) return null;
        for (AudioPlaylistStore.Entry entry : playlist.items) {
            if (entry != null && TextUtils.equals(entry.url, url)) return entry;
        }
        return null;
    }

    private String getEpisodeArtwork(Episode episode) {
        String queuedPic = mAudioQueuePics.get(audioQueueEpisodeKey(episode));
        if (!TextUtils.isEmpty(queuedPic)) return queuedPic;
        return mPlaybackArtwork.get(audioQueueEpisodeKey(episode), mHistory == null ? "" : mHistory.getVodPic());
    }

    private Episode getPlaybackEpisode() {
        String key = Objects.toString(mPlaybackEpisodeKey, "");
        Flag flag = getFlag();
        if (TextUtils.isEmpty(key) || flag == null) return getEpisode();
        for (Episode episode : flag.getEpisodes()) {
            if (TextUtils.equals(audioQueueEpisodeKey(episode), key)) return episode;
        }
        return getEpisode();
    }

    private String getEpisodeInlineLyrics(Episode episode) {
        if (isAudioQueueEpisode(episode)) return Objects.toString(mAudioQueueLyrics.get(audioQueueEpisodeKey(episode)), "");
        return mDetailLyrics;
    }

    private void applyPlaybackArtwork(Episode episode) {
        loadArtwork(getEpisodeArtwork(episode), audioQueueEpisodeKey(episode));
    }

    private void restorePlaybackArtwork() {
        Episode episode = getPlaybackEpisode();
        String owner = audioQueueEpisodeKey(episode);
        String url = getEpisodeArtwork(episode);
        if (TextUtils.isEmpty(url) && TextUtils.equals(owner, mArtworkRequestOwner)) url = mArtworkRequestUrl;
        SpiderDebug.log("audio-artwork", "restore owner=%s url=%s requestOwner=%s request=%s", owner, !TextUtils.isEmpty(url), mArtworkRequestOwner, !TextUtils.isEmpty(mArtworkRequestUrl));
        loadArtwork(url, owner);
    }

    private String cleanAudioEpisodeForArtist(String episode) {
        String value = Objects.toString(episode, "").trim();
        if (value.isEmpty()) return "";
        String[] parts = value.split("[|｜]");
        return parts.length == 0 ? value : parts[parts.length - 1].trim();
    }

    private void refreshLyrics() {
        if (mLyrics == null || service() == null) return;
        debugLyricsLoop("refreshLyrics", true);
        updateAudioOnlyState();
        boolean audioContent = isAudioOnly() || isMusicLike();
        if (!mLyrics.hasChoice(player()) && showInlineLyrics()) {
            refreshKaraoke(audioContent);
            return;
        }
        mLyrics.refresh(player(), audioContent);
        refreshKaraoke(audioContent);
    }

    private void refreshKaraoke(boolean audioContent) {
        if (mKaraoke == null || service() == null) return;
        boolean loadTrack = !mSkipKaraokeTrackAutoLoad;
        mKaraoke.refresh(this, player(), audioContent, loadTrack);
    }

    private void debugPlaybackControl(String event) {
        if (!SpiderDebug.isEnabled()) return;
        if (service() == null || player().isEmpty()) {
            SpiderDebug.log("playback-control", "video.%s noPlayer owner=%s service=%s", event, isOwner(), service() != null);
            return;
        }
        SpiderDebug.log("playback-control", "video.%s pos=%d dur=%d state=%d playing=%s playWhenReady=%s repeat=%s owner=%s audioStage=%s controller=%s",
                event, player().getPosition(), player().getDuration(), player().getPlaybackState(), player().isPlaying(), player().getPlayer().getPlayWhenReady(), player().isRepeatOne(), isOwner(), mAudioStageVisible, controller() != null);
    }

    private void debugLyricsLoop(String event, boolean force) {
        if (!SpiderDebug.isEnabled()) return;
        if (service() == null || player().isEmpty()) {
            if (force) SpiderDebug.log("lyrics-loop", "video.%s noPlayer owner=%s service=%s", event, isOwner(), service() != null);
            return;
        }
        long position = Math.max(0, player().getPosition());
        long duration = player().getDuration();
        boolean playing = player().isPlaying();
        boolean nearStart = position <= 5000;
        boolean nearEnd = duration > 0 && duration - position <= 5000;
        boolean backward = mLyricsLoopLastPlayerPosition != C.TIME_UNSET && position + 1200 < mLyricsLoopLastPlayerPosition;
        boolean playingChanged = playing != mLyricsLoopLastPlaying;
        if (force || nearStart || nearEnd || backward || playingChanged) {
            SpiderDebug.log("lyrics-loop", "video.%s pos=%d last=%d dur=%d state=%d playing=%s playWhenReady=%s repeat=%s nearStart=%s nearEnd=%s backward=%s lyricsLines=%d main={%s} audio={%s} karaokePos=%d",
                    event, position, mLyricsLoopLastPlayerPosition, duration, player().getPlaybackState(), playing, player().getPlayer().getPlayWhenReady(), player().isRepeatOne(), nearStart, nearEnd, backward,
                    mLyrics == null ? -1 : mLyrics.getLines().size(),
                    mBinding == null || mBinding.lyrics == null ? "null" : mBinding.lyrics.debugState(),
                    mBinding == null || mBinding.audioLyrics == null ? "null" : mBinding.audioLyrics.debugState(),
                    mKaraoke == null || mKaraoke.getSnapshot() == null ? -1 : mKaraoke.getSnapshot().getPositionMs());
        }
        mLyricsLoopLastPlayerPosition = position;
        mLyricsLoopLastPlaying = playing;
    }

    private boolean isLyricsSearchAvailable() {
        if (mLyrics == null || service() == null) return false;
        updateAudioOnlyState();
        return isAudioOnly() || isMusicLike();
    }

    private String getLyricsSearchKeyword() {
        if (service() == null) return getName();
        LyricsRequest request = LyricsRequest.from(player());
        return request.displayKeyword();
    }

    private List<String> getLyricsSearchSuggestions() {
        if (service() == null) return withLastLyricsSearchSuggestion(LyricsRequest.searchSuggestions(getName()), getName());
        LyricsRequest request = LyricsRequest.from(player());
        return withLastLyricsSearchSuggestion(request.searchSuggestions(), request.stableSignature());
    }

    private String getLyricsSearchCacheKey(String keyword) {
        if (service() == null) return keyword;
        return LyricsRequest.from(player()).withKeyword(keyword).signature();
    }

    private void rememberLyricsSearchKeyword(String keyword) {
        String value = Objects.toString(keyword, "").trim();
        if (TextUtils.isEmpty(value)) return;
        mLyricsLastSearchSignature = getLyricsSearchSignature();
        mLyricsLastSearchKeyword = value;
    }

    private String getLyricsSearchSignature() {
        if (service() == null) return getName();
        return LyricsRequest.from(player()).stableSignature();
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
        if (mLyrics == null || service() == null) return;
        updateAudioOnlyState();
        int seq = ++mLyricsSearchSeq;
        String cacheKey = getLyricsSearchCacheKey(keyword);
        rememberLyricsSearchKeyword(keyword);
        if (TextUtils.equals(mLyricsSearchKeyword, cacheKey) && mLyricsSearchResults != null && !mLyricsSearchResults.isEmpty()) {
            showLyricsResults(seq, cacheKey, mLyricsSearchResults, true);
            return;
        }
        showLyricsSearching(seq);
        mLyrics.search(player(), isAudioOnly() || isMusicLike(), keyword, (results, complete) -> showLyricsResults(seq, cacheKey, results, complete));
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
                dismissLyricsResultDialog();
                Notify.show(R.string.player_lyrics_not_found);
            }
            return;
        }
        mLyricsSearchResults = results;
        mLyricsSearchKeyword = cacheKey;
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
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, lyricsResultSheetHeight(labels.length)));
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

    private BottomSheetDialog createAudioSheet() {
        return new BottomSheetDialog(this);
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
        root.setMinimumHeight(audioDrawerHeight());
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
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private TextView createAudioSheetButton(String label, boolean primary, Runnable action) {
        TextView view = createAudioSheetText(label, 15, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setTextColor(SHEET_TEXT_PRIMARY);
        view.setBackground(roundRect(primary ? SHEET_CONTROL_BG_SELECTED : SHEET_CONTROL_BG, SHEET_BUTTON_RADIUS_DP, 1, primary ? SHEET_CONTROL_STROKE_SELECTED : 0x32FFFFFF));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private TextView createAudioSheetMiniButton(String label, boolean primary, Runnable action) {
        TextView view = createAudioSheetText(label, 13, true);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setTextColor(SHEET_TEXT_PRIMARY);
        view.setBackground(roundRect(primary ? SHEET_CONTROL_BG_SELECTED : SHEET_CONTROL_BG, SHEET_BUTTON_RADIUS_DP, 1, primary ? SHEET_CONTROL_STROKE_SELECTED : SHEET_CONTROL_STROKE));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private ImageView createAudioSheetIconButton(int resId, Runnable action) {
        ImageView view = new ImageView(this);
        view.setImageResource(resId);
        view.setColorFilter(SHEET_TEXT_SECONDARY);
        view.setPadding(ResUtil.dp2px(12), ResUtil.dp2px(12), ResUtil.dp2px(12), ResUtil.dp2px(12));
        view.setBackground(roundRect(0x16FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x32FFFFFF));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private ImageView createAudioSheetInlineIconButton(int resId, Runnable action) {
        ImageView view = new ImageView(this);
        view.setImageResource(resId);
        view.setColorFilter(SHEET_TEXT_SECONDARY);
        view.setPadding(ResUtil.dp2px(9), ResUtil.dp2px(9), ResUtil.dp2px(9), ResUtil.dp2px(9));
        view.setBackground(roundRect(0x10FFFFFF, SHEET_BUTTON_RADIUS_DP, 1, 0x22FFFFFF));
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private LinearLayout.LayoutParams audioSheetButtonParams(boolean withStartMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ResUtil.dp2px(108), ViewGroup.LayoutParams.MATCH_PARENT);
        if (withStartMargin) params.leftMargin = ResUtil.dp2px(10);
        return params;
    }

    private LinearLayout.LayoutParams audioSheetSmallButtonParams() {
        return new LinearLayout.LayoutParams(ResUtil.dp2px(78), ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams audioSheetMiniButtonParams(int widthDp, boolean withStartMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ResUtil.dp2px(widthDp), ResUtil.dp2px(32));
        if (withStartMargin) params.leftMargin = ResUtil.dp2px(6);
        return params;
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
            item.setBackground(roundRect(selected ? SHEET_CONTROL_BG_SELECTED : 0x00000000, SHEET_SEGMENT_RADIUS_DP, 0, 0));
            item.setOnClickListener(v -> handler.onClick(index));
            row.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        return row;
    }

    private interface SegmentClickHandler {
        void onClick(int index);
    }

    private GradientDrawable audioSheetItemBackground(boolean selected) {
        return roundRect(selected ? SHEET_CONTROL_BG_SELECTED : 0x00000000, SHEET_BUTTON_RADIUS_DP, selected ? 1 : 0, selected ? SHEET_CONTROL_STROKE_SELECTED : 0);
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
        });
        dialog.show();
        applyAudioSheetWindowGlass(dialog);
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
        });
        dialog.show();
        applyAudioSheetWindowGlass(dialog);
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

    private int audioDrawerBottomMargin() {
        return ResUtil.dp2px(16) + mEpisodeBottomInset;
    }

    private int audioDrawerListMaxHeight() {
        return Math.max(ResUtil.dp2px(126), audioDrawerHeight() - ResUtil.dp2px(88));
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void showLyricsSettingsSheet(BottomSheetDialog dialog) {
        showCompactPlaybackSheet(dialog, false, true);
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

    private void updateLyricsResultList(String[] labels) {
        if (mLyricsResultList == null) return;
        mLyricsResultList.removeAllViews();
        int selected = getLyricsSelectedIndex();
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView item = createLyricsResultItem(labels[i], i == selected, () -> {
                if (index >= 0 && index < mLyricsSearchResults.size()) applyLyrics(mLyricsSearchResults.get(index));
            });
            mLyricsResultList.addView(item, lyricsResultItemParams(i == 0));
        }
    }

    private void updateLyricsResultSheetHeight(int count) {
        if (mLyricsResultList == null) return;
        if (!(mLyricsResultList.getParent() instanceof View scroll)) return;
        ViewGroup.LayoutParams params = scroll.getLayoutParams();
        int height = lyricsResultSheetHeight(count);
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

    private GradientDrawable lyricsResultItemBackground(boolean selected) {
        return roundRect(selected ? SHEET_CONTROL_BG_SELECTED : SHEET_CONTROL_BG_SUBTLE, SHEET_BUTTON_RADIUS_DP, 1, selected ? SHEET_CONTROL_STROKE_SELECTED : SHEET_CONTROL_STROKE);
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
        mPendingKaraokeResult = null;
        mKaraokeResultAction = KARAOKE_RESULT_ACTION_NONE;
        if (mViewModel != null) mViewModel.clearKaraokeResult();
        if (mKaraokeResultDialog != null) {
            mSuppressKaraokeResultAction = true;
            mKaraokeResultDialog.dismiss();
            mSuppressKaraokeResultAction = false;
            mKaraokeResultDialog = null;
        }
        if (mKaraoke != null) mKaraoke.clear();
    }

    private void dismissLyricsResultDialog() {
        if (mLyricsResultDialog == null) return;
        mLyricsResultDialog.dismiss();
        mLyricsResultDialog = null;
        mLyricsResultList = null;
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

    private boolean showInlineLyrics() {
        if (TextUtils.isEmpty(mInlineLyrics) || !LyricsController.hasTimedLyrics(mInlineLyrics)) return false;
        String title = getAudioStageTitle();
        String artist = getAudioStageArtist(title);
        String signature = getHistoryKey() + "|" + getEpisode().getName();
        return mLyrics.setInlineLyrics(signature, title, artist, mInlineLyrics, player().getDuration(), player().getPosition());
    }

    private boolean isMusicLike() {
        Flag current = getFlag();
        String flag = current == null ? "" : current.getShow();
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

    @Override
    protected void onTitlesChanged() {
        updateAudioMiniPlayer();
        setTitleVisible();
        refreshControlDialog();
    }

    @Override
    protected void onError(String msg) {
        // 失败地址要在清场之前取：reset() 之后 spec 就没了，无法再判断这次失败的是不是音频文件。
        String failedUrl = player() == null ? "" : Objects.toString(player().getUrl(), "");
        if (NovelRouter.isPictureTextError(msg)) {
            // 图文帖：跟小说同形态——只在小窗预览里显示站点给的那句说明，点小窗/集标题才进全屏阅读器。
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
        mBinding.swipeLayout.setEnabled(true);
        Track.delete(player().getKey());
        mClock.setCallback(null);
        clearLyrics();
        clearKaraokeState();
        player().resetTrack();
        player().reset();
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
        if (mFlagAdapter == null || mFlagAdapter.isEmpty() || mEpisodeAdapter == null) return false;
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
        scrollEpisodeToSelected();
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
                // 播放器缓冲时始终显示加载动画（转圈+流量），不管 TMDB 内容是否加载完成。
                // 例外：已缓冲范围内的跳转本身就在百毫秒级完成，这次 BUFFERING 只是过场，
                // 亮圈会变成「画面在放、圈还在转」，所以抑制窗内不显示；预载无缝切集同理。
                if (!isSeekProgressSuppressed() && !isSeamlessEpisodeTransition()) showProgress();
                break;
            case Player.STATE_READY:
                mClock.setCallback(this);
                hideError();
                // seek 窗口未关时不能因为一次 READY 读数就收圈：引擎在 seek 真正生效前
                // 仍可能宣称 READY，那正是「拖拽后先卡画面」的那一帧。圈已由 onSeekStarted
                // 亮起，这里不收它就仍在屏上，由最小可见计时器与网速 ticker 收尾。
                if (canRevealPlaybackOnReady()) showPlaybackContent();
                if (mPendingKaraokeResult == null) mKaraokeResultShown = false;
                // 起播不卡之后就在后台把缩略图抽出来（先抽片头应急段），不必等第一次快进
                TrickplayStore.setPlayerBusy(false);
                TrickplayStore.startBackground(this, player().getUrl(), player().getHeaders(), player().getDuration());
                checkControl();
                refreshLyrics();
                player().reset();
                applyShortDramaMode();
                requestIntroSkipPlan();
                applyAutoIntroSkip();
                setAdFeedbackVisible(); // 播放地址确定后按格式刷新"有广告"按钮
                if (!mShortDramaQueueSessionActive) beginShortDramaQueue();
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
                updatePlayControl(false, syncPiPForPlaybackMode());
                if (terminalFullscreen) {
                    showControl();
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
    protected void onPlayingChanged(boolean isPlaying) {
        if (isPlaying) warmTrickplayAspect();
        updateAudioMiniPlayer();
        syncLyricsPlaybackState(isPlaying);
        syncKaraokePosition();
        boolean audioMode = syncPiPForPlaybackMode();
        if (isPlaying || isPaused()) updatePlayControl(isPlaying, audioMode);
    }

    private void updatePlayControl(boolean isPlaying, boolean audioMode) {
        if (!audioMode) mPiP.update(this, isPlaying);
        mBinding.control.play.setImageResource(isPlaying ? androidx.media3.ui.R.drawable.exo_icon_pause : androidx.media3.ui.R.drawable.exo_icon_play);
        checkAudioPlayImg(isPlaying);
    }

    @Override
    protected void onSizeChanged(VideoSize size) {
        logVideoFrame("onSizeChanged before size=" + size.width + "x" + size.height);
        mPiP.update(this, size.width, size.height, getScale());
        setSizeText();
        updateVideoHeight();
        applyResizeMode(getScale());
        checkOrientation(size);
        logVideoFrame("onSizeChanged after size=" + size.width + "x" + size.height);
    }

    @Override
    protected void onSurfaceAttached() {
        logVideoFrame("onSurfaceAttached before");
        applyResizeMode(getScale());
        logVideoFrame("onSurfaceAttached after");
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
     * <p>圈只在 {@code STATE_READY} 分支被收（onStateChanged），而那条回调受 isOwner() 把关。
     * 归属判定一旦因任何原因失配，圈就永久留在屏上——画面在动、圈不走。这里不依赖归属，
     * 直接读播放器状态：已在播且已 READY 就收圈。要求 {@code !isEmpty()}，避免详情尚未加载完
     * （播放器还空着）时把详情页自己的加载态误收。
     *
     * <p>挂在 mR2（网速刷新，圈可见时每秒一跳）上，圈不可见时该循环本就已停，无额外开销。
     */
    private void hidePlaybackProgressIfStale() {
        if (mBinding.progress.getRoot().getVisibility() != View.VISIBLE) return;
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
     * 就消失、画面还是黑的，一直空等到 20~60 秒的缓冲停滞看门狗超时才弹错」。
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
        hideControl();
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
        // 控制栏可见时每秒刷新一次电量与时间（与沉浸融合模式刷新内联时间的节奏一致）。
        if (isVisible(mBinding.control.getRoot())) updateBatteryInfo();
        if (!isOwner() || mHistory == null) return;
        refreshMpvDecodeText();
        long position, duration;
        mHistory.setCreateTime(time);
        if (hasDiscNavigationTimeline()) {
            if (canSavePlaybackHistory(mHistory) && mHistory.canSync()) syncHistory();
            return;
        }
        updatePlaybackHistoryPosition();
        syncCurrentAudioPlaylistMetadata();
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
    public void onCastEvent(CastEvent event) {
        if (isRedirect()) return;
        ReceiveDialog.create().event(event).show(this);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (isRedirect()) return;
        if (event.getType() == RefreshEvent.Type.DETAIL) getDetail(true);
        else if (event.getType() == RefreshEvent.Type.PLAYER) onRefresh();
        else if (event.getType() == RefreshEvent.Type.VOD_CORE) {
            if (!isCurrentVodEvent(event.getVod())) {
                SpiderDebug.log("tmdb-mobile", "drop stale vod event current=%s/%s event=%s/%s", getKey(), getId(), event.getVod() == null ? "" : event.getVod().getSiteKey(), event.getVod() == null ? "" : event.getVod().getId());
                return;
            }
            updateVod(event.getVod());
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
        else if (event.getType() == RefreshEvent.Type.HISTORY) refreshPersonalRecommendationsForHistory();
        else if (event.getType() == RefreshEvent.Type.SUBTITLE) player().setSub(Sub.from(event.getPath()));
        else if (event.getType() == RefreshEvent.Type.DANMAKU) {
            invalidateAutoDanmaku();
            player().reloadDanmaku(Danmaku.from(event.getPath()));
            refreshDanmakuControls();
        }
    }

    private boolean isCurrentVodEvent(Vod item) {
        return VodEventGuard.matches(item, getKey(), getId(), mVod == null ? "" : mVod.getId());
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
        if (mParseAdapter != null) mParseAdapter.reload();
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

    private void checkOrientation(VideoSize size) {
        // 用户点过旋转按钮之后方向由他决定：这里只负责在用户没表态时按视频宽高自动纠正。
        // 否则全屏下把横屏视频手动转成竖屏，切下一集的尺寸回调会立刻把方向改回去。
        if (manualRotate) return;
        if (isFullscreen() && !isRotate() && size.height > size.width) {
            setRequestedOrientation(PlaybackOrientation.getPortraitVideoSizeOrientation());
            setRotate(true);
        } else if (isFullscreen() && isRotate() && size.width > size.height) {
            setRequestedOrientation(PlaybackOrientation.getLandscapeVideoSizeOrientation());
            setRotate(false);
        }
    }

    private void updateVideoHeight() {
        if (isLand() || isFullscreen() || isInPictureInPictureMode()) return;
        if (mFrameHeight <= 0 || mFrameParams.height == mFrameHeight) return;
        logVideoFrame("updateVideoHeight restore from=" + mFrameParams.height + " to=" + mFrameHeight);
        mFrameParams.height = mFrameHeight;
        mBinding.video.setLayoutParams(mFrameParams);
    }

    private void logVideoFrame(String step) {
        if (mBinding == null) return;
        Log.d(SIZE_TAG, "video " + step
                + " frameParam=" + (mFrameParams == null ? "null" : mFrameParams.width + "x" + mFrameParams.height)
                + " frameHeight=" + mFrameHeight
                + " video=" + viewSize(mBinding.video)
                + " exo=" + viewSize(mBinding.exo)
                + " fullscreen=" + isFullscreen()
                + " land=" + isLand()
                + " scale=" + getScale()
                + " player=" + (service() == null ? "none" : player().getPlayerText()));
    }

    private static String viewSize(View view) {
        if (view == null) return "null";
        return view.getWidth() + "x" + view.getHeight();
    }

    private void checkEnded(boolean notify) {
        // 先把已播完的本集进度归零再切集：顺序不能反，切完 mHistory 已经是下一集了。
        resetFinishedEpisodeProgress();
        if (mVodEpisodeQueue.hasExplicitRequest()) return;
        if (advancePreparedNext(true)) return;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("audio-auto-next", "checkEnded notify=%s audioStage=%s adapter=%d", notify, mAudioStageVisible, mEpisodeAdapter.getItemCount());
        if (showKaraokeResultIfNeeded(notify ? KARAOKE_RESULT_ACTION_NEXT : KARAOKE_RESULT_ACTION_NEXT_SILENT)) return;
        if (mAudioStageVisible && playNextAudioPlaylistEntry()) return;
        checkNext(notify, false);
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
        mBinding.control.action.discMenu.setVisibility(hasDiscMenu() ? View.VISIBLE : View.GONE);
        updateDiscMenuTools();
        PlayerButtonSetting.apply(mBinding.control.action.text, PlayerButtonSetting.TEXT, player().haveTrack(C.TRACK_TYPE_TEXT) || player().isVod());
        PlayerButtonSetting.apply(mBinding.control.action.audio, PlayerButtonSetting.AUDIO, player().haveTrack(C.TRACK_TYPE_AUDIO));
        PlayerButtonSetting.apply(mBinding.control.action.video, PlayerButtonSetting.VIDEO, player().haveTrack(C.TRACK_TYPE_VIDEO));
        applyActionButtonVisibility();
    }

    private void updateDiscMenuTools() {
        updateCustomButtonStates();
        MpvPlayer mpv = service() != null && isOwner()
                && player().getPlayer() instanceof MpvPlayer active ? active : null;
        if (mDiscMenuPlayer != mpv) {
            if (mDiscMenuPlayer != null) mDiscMenuPlayer.removeDiscMenuStateListener(mDiscMenuStateListener);
            mDiscMenuPlayer = mpv;
            if (mpv != null) mpv.addDiscMenuStateListener(mDiscMenuStateListener);
        }
        boolean visible = mpv != null && mpv.isDiscMenuActive() && !isLock() && !isInPictureInPictureMode()
                && !mAudioStageVisible && !isVisible(mBinding.control.getRoot());
        mBinding.discTools.getRoot().setVisibility(visible ? View.VISIBLE : View.GONE);
        mBinding.discTools.fullscreen.setImageResource(isFullscreen()
                ? R.drawable.ic_control_fullscreen_exit : R.drawable.ic_control_fullscreen);
        mBinding.discTools.fullscreen.setContentDescription(getString(isFullscreen()
                ? R.string.play_exit_fullscreen : R.string.play_fullscreen));
    }

    private void setTitleVisible() {
        PlayerButtonSetting.apply(mBinding.control.action.title, PlayerButtonSetting.TITLE, player().haveTitle());
        applyActionButtonVisibility();
    }

    private void setSizeText() {
        String text = player().getSizeText();
        boolean hasTitle = !TextUtils.isEmpty(mBinding.control.title.getText());
        mBinding.control.title.setVisibility(hasTitle ? View.VISIBLE : View.INVISIBLE);
        mBinding.control.size.setText(text);
        mBinding.control.size.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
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
        if (mParseAdapter.isEmpty()) return;
        setParse(mParseAdapter.first());
    }

    private void checkFlag() {
        int position = isGone(mBinding.flag) ? -1 : mFlagAdapter.getPosition();
        if (position == mFlagAdapter.getItemCount() - 1) checkSearch(false);
        else nextFlag(position);
    }

    private void checkSearch(boolean force) {
        if (!force && !PlayerSetting.isAutoChange()) return;
        if (mQuickAdapter.isEmpty()) initSearch(mBinding.name.getText().toString(), true);
        else if (isAutoMode() || force) nextSite();
    }

    private void initSearch(String keyword, boolean auto) {
        setAutoMode(auto);
        setInitAuto(auto);
        revealManualSearch = !auto;
        startSearch(keyword);
    }

    private boolean isPass(Site item) {
        if (isAutoMode() && !item.isChangeable()) return false;
        // 屏蔽/内嵌网页这类搜不出东西的源不参与换源搜索，避免白等一轮和被算进搜索统计。
        return SiteSearchScope.isSearchable(item);
    }

    private void startSearch(String keyword) {
        mQuickSearchKeyword = keyword;
        mQuickAdapter.clear();
        mBinding.quick.setVisibility(View.GONE);
        if (isQuickSearchVisible()) mQuickSearchDialog.clear();
        List<Site> sites = new ArrayList<>();
        for (Site item : VodConfig.get().getSites()) if (isPass(item)) sites.add(item);
        SiteHealthStore.sortSites(sites);
        mViewModel.searchContent(sites, keyword, true);
    }

    private void setSearch(Result result) {
        List<Vod> items = result.getList();
        items.removeIf(this::mismatch);
        boolean showQuick = !shouldUseTmdbDetailLayout() && !isQuickSearchVisible();
        mBinding.quick.setVisibility(showQuick ? View.VISIBLE : View.GONE);
        mQuickAdapter.addAll(items);
        if (isQuickSearchVisible()) mQuickSearchDialog.addAll(items);
        if (showQuick && revealManualSearch && !items.isEmpty()) {
            revealManualSearch = false;
            mBinding.quick.post(() -> mBinding.scroll.smoothScrollTo(0, mBinding.quick.getTop()));
        } else if (revealManualSearch && !items.isEmpty()) {
            revealManualSearch = false;
        }
        if (isInitAuto() && PlayerSetting.isAutoChange()) nextSite();
        if (items.isEmpty()) return;
        App.removeCallbacks(mR4);
    }

    private boolean isQuickSearchVisible() {
        return mQuickSearchDialog != null && mQuickSearchDialog.isActive();
    }

    private boolean mismatch(Vod item) {
        if (getId().equals(item.getId())) return true;
        if (mBroken.contains(item.getId())) return true;
        String keyword = TextUtils.isEmpty(mQuickSearchKeyword) ? mBinding.name.getText().toString() : mQuickSearchKeyword;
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
        if (mQuickAdapter.isEmpty()) return;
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
        controller().pause();
    }

    private void onPlay() {
        if (mHistory != null && isEnded()) controller().seekTo(mHistory.getOpening());
        if (!player().isEmpty() && isIdle()) controller().prepare();
        controller().play();
    }

    private boolean isFullscreen() {
        return fullscreen;
    }

    private void setFullscreen(boolean fullscreen) {
        Util.toggleFullscreen(this, this.fullscreen = fullscreen);
        updateFusionThemeButtonVisibility();
        notifyPluginFullscreen();
        // 屏显常驻与否跟着这个状态走，但形态变化不会回调 OSD，这里补一次立即重绘。
        if (mOsd != null) mOsd.refresh();
    }

    /**
     * 页面自报沉浸态：本页是否处于全屏播放。
     *
     * <p>画中画不算：PiP 下用户仍在与本页交互，入口该留着。判断读 {@link #inPip} 这个快照，
     * 让"重算入口"与"广播事件"看到同一份形态，而不是各自去问一次平台。
     */
    @Override
    public boolean isImmersive() {
        return fullscreen && !inPip;
    }

    /**
     * 全屏形态变化后通知插件层：先重算入口可见性，再把新形态广播给订阅者。
     *
     * <p>挂在这里而不是 {@code enterFullscreen} / {@code exitFullscreen} 上：那两条只是入口，
     * 短剧、旋转、PiP 恢复各自还有自己的路径，只有 {@code setFullscreen} 与 PiP 回调是所有变化的收口。
     *
     * <p>广播值取 {@link #isImmersive()} 而不是裸 {@code fullscreen}：入口的隐藏判据就是它。
     * 两处取不同值会让画中画期间事件报「全屏」而入口仍然可见，声明与行为脱钩。
     */
    private void notifyPluginFullscreen() {
        try {
            com.fongmi.android.tv.plugin.PluginController.get().refreshRender(this);
        } catch (Throwable ignored) {
            // 插件入口是可选增强：重算失败不该影响播放页。
        }
        try {
            com.fongmi.android.tv.plugin.PluginHostEvents.playbackFullscreen(this, isImmersive());
        } catch (Throwable ignored) {
            // 事件是可选增强：广播失败同样不该影响播放页。
        }
    }

    private boolean isShortDramaSource() {
        Site site = getSite();
        return Setting.isShortDramaSiteEnabled(site == null ? getKey() : site.getKey(), site == null ? "" : site.getName());
    }

    /**
     * 本次播放会话是否按短剧竖屏形态呈现。
     * <p>
     * 换源（onChange -> getDetail）会改写 intent 的 key，进而让 isShortDramaSource() 由 true 变 false，
     * 于是同一个竖屏会话中途退回长视频布局：右侧 dock 被拆、横屏 action 栏露出，
     * 就是用户看到的「换源后样式变了」。会话形态一旦按短剧进入就保持，
     * 直到退出播放页（finishShortDrama / onDestroy）或换到新条目（onNewIntent）为止。
     */
    private boolean isShortDramaSession() {
        if (isShortDramaSource()) shortDramaSession = true;
        return shortDramaSession;
    }

    private boolean isTmdbContentLoaded() {
        return mTmdbContentLoaded;
    }

    private void initTmdbMode() {
        // TMDB 模式：通过全局开关或 Intent 参数启用
        if (!isTmdbSourceEnabled()) return;

        mTmdbUIAdapter = new com.fongmi.android.tv.ui.helper.TmdbUIAdapter(this);
        if (!mTmdbUIAdapter.isReady()) {
            SpiderDebug.log("TMDB 增强等待源内嵌数据或 API Key");
        }
        mTmdbUIAdapter.setPersonalAiUpdateListener(() -> {
            if (mTmdbHeaderView != null && mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded() && !mTmdbFallbackToNative) {
                mTmdbHeaderView.refreshPersonalAiRecommendations();
            }
        });

        // 注入 TMDB 风格头部面板
        ViewGroup scrollContainer = (ViewGroup) mBinding.scroll.getChildAt(0);
        mTmdbHeaderView = new com.fongmi.android.tv.ui.custom.TmdbHeaderView(this, scrollContainer);
        mTmdbHeaderView.setMetadataPersonRouter(person -> mMetadataSession != null && mMetadataSession.showPerson(person));
        bindMetadataComments(mTmdbHeaderView);
        mTmdbHeaderView.setMetadataContent(mMetadataContent);
        mTmdbHeaderView.setMetadataRatingsOwned(this::isMetadataSessionBound);
        mTmdbHeaderView.setDetailThemeMode(getFusionDetailThemeMode());
        mTmdbHeaderView.inflate();
        // 站源提供了演员/导演超链接时：TMDB 演员卡片点开有资料 → 弹窗里出“相关作品”；
        // TMDB 没有这个人的资料 → 直接打开站源列表
        mTmdbHeaderView.setSourceClickLink(
                name -> mSourceClickLinks.find(name),
                link -> FolderActivity.start(this, getKey(), Result.type(link)));
        installTmdbDownloadAction(mTmdbHeaderView.getHeaderRoot());
        mTmdbHeaderView.setActionListener(new com.fongmi.android.tv.ui.custom.TmdbHeaderView.ActionListener() {
            @Override
            public void onChangeSource() {
                onChange();
            }

            @Override
            public void onChangeSourceLongClick() {
                onSearchGlobal();
            }

            @Override
            public void onRematch() {
                showMetadataMatch();
            }

            @Override
            public void onRematchLongClick() {
                showManualTmdbSeasonDialog();
            }

            @Override
            public void onKeep() {
                VideoActivity.this.onKeep();
            }

            @Override
            public void onFollowing() {
                VideoActivity.this.onFollowing();
            }
        });

        // 设置图片加载完成监听器
        mTmdbHeaderView.setOnImagesLoadedListener(new com.fongmi.android.tv.ui.custom.TmdbHeaderView.OnImagesLoadedListener() {
            @Override
            public void onImagesLoaded() {
                onTmdbContentReady();
            }
        });

        // 原生增强、原生样式和 Fusion 模式：设置 Backdrop 变化监听器，同步轮播到 contextWall
        if (isRuntimeFusionMode() || shouldUseTmdbBackdropSurface()) {
            mTmdbHeaderView.setOnBackdropChangeListener(new com.fongmi.android.tv.ui.custom.TmdbHeaderView.OnBackdropChangeListener() {
                @Override
                public void onBackdropChanged(String imageUrl) {
                    // 将轮播的图片同步到全屏背景（跳过锁定，允许切换）
                    android.util.Log.d("VideoActivity", "接收到 backdrop 变化通知，URL=" + imageUrl);
                    setContextWall(imageUrl, true);
                }
            });
        }

        // TMDB 模式下：隐藏原生详情信息（但保持容器可见，因为 TMDB 内容也在里面）
        setNativeDetailInfoVisible(false);
        mBinding.quick.setVisibility(View.GONE);
        mBinding.search.setVisibility(View.GONE);
        if (mBinding.videoShadow != null) mBinding.videoShadow.setVisibility(View.GONE);  // 隐藏播放器下方的阴影

        if (isRuntimeFusionMode()) {
            applyFusionDetailChrome();
        } else if (shouldUseTmdbBackdropSurface()) {
            // 原生增强模式：启用全屏背景
            applyOriginalEnhancedBackdropLayout();
            mBinding.getRoot().setBackgroundColor(enhancedBackdropBaseColor());
            mBinding.scroll.setBackgroundColor(Color.TRANSPARENT);
            mBinding.swipeLayout.setBackgroundColor(Color.TRANSPARENT);
            mBinding.progressLayout.setBackgroundColor(Color.TRANSPARENT);
            if (mBinding.nativeContentContainer != null) {
                mBinding.nativeContentContainer.setBackgroundColor(Color.TRANSPARENT);
            }
            applyTmdbTabletVideoLayoutIfNeeded();
        } else {
            mBinding.scroll.setBackgroundColor(com.fongmi.android.tv.ui.custom.TmdbHeaderView.getThemeBackgroundColor());
            applyTmdbTabletVideoLayoutIfNeeded();
        }

        // 移除 nativeContentContainer 的 padding，避免空白间隔
        if (mBinding.nativeContentContainer != null) mBinding.nativeContentContainer.setPadding(0, 0, 0, 0);
    }

    private void applyFusionDetailChrome() {
        if (mFusionChromeApplied) return;
        RelativeLayout chromeRoot = getFusionChromeRoot();
        if (chromeRoot == null) return;
        mFusionChromeApplied = true;
        applyFusionThemeSurface();

        applyFusionBackdropLayout();

        RelativeLayout.LayoutParams videoParams = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, ResUtil.dp2px(FUSION_PLAYER_HEIGHT_DP));
        videoParams.addRule(RelativeLayout.BELOW, R.id.statusBar);
        videoParams.setMargins(ResUtil.dp2px(FUSION_PLAYER_SIDE_MARGIN_DP), ResUtil.dp2px(FUSION_PLAYER_TOP_MARGIN_DP), ResUtil.dp2px(FUSION_PLAYER_SIDE_MARGIN_DP), 0);
        mFrameParams = videoParams;
        mBinding.video.setLayoutParams(videoParams);
        setFusionPlayerBottomGap();
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.BLACK);
        background.setCornerRadius(ResUtil.dp2px(20));
        mBinding.video.setBackground(background);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) mBinding.video.setClipToOutline(true);

        ensureFusionThemeButton();
        updateFusionThemeButton();
    }

    private void applyFusionBackdropLayout() {
        RelativeLayout.LayoutParams wallParams = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_START);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_END);
        mBinding.contextWall.setLayoutParams(wallParams);
        mBinding.statusBar.setBackgroundColor(Color.TRANSPARENT);
        if (mBinding.videoContextScrim != null) {
            RelativeLayout.LayoutParams scrimParams = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_START);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_END);
            mBinding.videoContextScrim.setLayoutParams(scrimParams);
            mBinding.videoContextScrim.setVisibility(View.VISIBLE);
            applyContextWallScrimTheme();
        }
    }

    /**
     * 原生增强靠全屏 backdrop 当背景，但 contextWall 初始是 gone、图也要等网络。
     * root 若留 TRANSPARENT，这段空窗期会直接露出 Material3 动态取色的窗口底色（设备上可能是紫色）。
     * 给 root 垫一层不透明底色即可：contextWall 是首个子视图、绘制在内容之下，
     * 图到达后它自己就盖住这层底色，不需要再改回 TRANSPARENT。
     */
    private int enhancedBackdropBaseColor() {
        return isTmdbPlaybackLightTheme() ? 0xFFF3F6F9 : 0xFF0F141A;
    }

    private void applyOriginalEnhancedBackdropLayout() {
        // 设置全屏背景布局（类似 Fusion）
        RelativeLayout.LayoutParams wallParams = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_START);
        wallParams.addRule(RelativeLayout.ALIGN_PARENT_END);
        mBinding.contextWall.setLayoutParams(wallParams);
        mBinding.statusBar.setBackgroundColor(Color.TRANSPARENT);

        // 设置遮罩层为全屏
        if (mBinding.videoContextScrim != null) {
            RelativeLayout.LayoutParams scrimParams = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_START);
            scrimParams.addRule(RelativeLayout.ALIGN_PARENT_END);
            mBinding.videoContextScrim.setLayoutParams(scrimParams);
            mBinding.videoContextScrim.setBackgroundResource(R.drawable.shape_video_context_scrim);
            mBinding.videoContextScrim.setVisibility(View.VISIBLE);
        }
    }

    private void setFusionPlayerBottomGap() {
        ensureFusionPlayerBottomSpacer();
        if (mFusionPlayerBottomSpacer == null) return;
        ViewGroup.LayoutParams params = mBinding.swipeLayout.getLayoutParams();
        if (!(params instanceof RelativeLayout.LayoutParams layoutParams)) return;
        layoutParams.addRule(RelativeLayout.BELOW, mFusionPlayerBottomSpacer.getId());
        layoutParams.topMargin = 0;
        mBinding.swipeLayout.setLayoutParams(layoutParams);
    }

    private void ensureFusionPlayerBottomSpacer() {
        if (mFusionPlayerBottomSpacer != null) return;
        RelativeLayout chromeRoot = getFusionChromeRoot();
        if (chromeRoot == null) return;
        mFusionPlayerBottomSpacer = new View(this);
        mFusionPlayerBottomSpacer.setId(View.generateViewId());
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, ResUtil.dp2px(FUSION_PLAYER_BOTTOM_GAP_DP));
        params.addRule(RelativeLayout.BELOW, R.id.video);
        chromeRoot.addView(mFusionPlayerBottomSpacer, params);
    }

    private void ensureFusionThemeButton() {
        if (mFusionThemeButton != null) return;
        if (mTmdbHeaderView == null || mTmdbHeaderView.getHeaderRoot() == null) return;
        mFusionThemeButton = mTmdbHeaderView.getHeaderRoot().findViewById(R.id.tmdbThemeToggle);
        if (mFusionThemeButton != null) {
            mFusionThemeButton.setOnClickListener(view -> cycleFusionTheme());
        }
        updateFusionThemeButton();
    }

    private RelativeLayout getFusionChromeRoot() {
        if (mBinding.video.getParent() instanceof RelativeLayout parent) return parent;
        if (mBinding.getRoot() instanceof RelativeLayout root) return root;
        return null;
    }

    private void cycleFusionTheme() {
        int theme = isFusionLightTheme() ? 1 : 2;
        Setting.putTmdbDetailTheme(theme);
        getIntent().putExtra(EXTRA_TMDB_DETAIL_THEME, theme);
        applyFusionThemeSurface();
        updateFusionThemeButton();
        if (mTmdbHeaderView != null && mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            restoreMetadataViews();
        mTmdbHeaderView.bind(mTmdbUIAdapter);
        applySourceOnlyActionVisibility();
        applyMetadataOverlay(mMetadataOverlay);
            styleTmdbSourceInFlagTitle();
            applyTmdbPlaybackControlColors();
            applyFusionPlayerBelowSpacing();
        }
    }

    private void applyFusionPlayerBelowSpacing() {
        if (!isRuntimeFusionMode() || mTmdbHeaderView == null || mTmdbHeaderView.getHeaderRoot() == null) return;
        View actions = mTmdbHeaderView.getHeaderRoot().findViewById(R.id.tmdbActionsScroll);
        if (actions == null || !(actions.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params)) return;
        params.topMargin = 0;
        actions.setLayoutParams(params);
    }

    private void applyFusionThemeSurface() {
        boolean light = isFusionLightTheme();
        // 顺序有意义：TMDB 未匹配回退要透出 App 壁纸，必须优先于 backdrop surface 判定。
        // 其次是原生增强(backdrop surface)：垫不透明底色而非 TRANSPARENT，否则 backdrop 图到达前
        // 会露出窗口动态取色。contextWall 是首个子视图、绘制在 root 底色之上，图到达后自然盖住。
        int base = mTmdbFallbackToNative ? Color.TRANSPARENT
                : shouldUseTmdbBackdropSurface() ? enhancedBackdropBaseColor()
                : light ? 0xFFF3F6F9 : 0xFF0F141A;
        mBinding.getRoot().setBackgroundColor(base);
        mBinding.scroll.setBackgroundColor(Color.TRANSPARENT);
        mBinding.swipeLayout.setBackgroundColor(Color.TRANSPARENT);
        mBinding.progressLayout.setBackgroundColor(Color.TRANSPARENT);
        if (mBinding.nativeContentContainer != null) mBinding.nativeContentContainer.setBackgroundColor(Color.TRANSPARENT);
        applyContextWallScrimTheme();
        syncFusionHeaderTheme();
        if (mFlagAdapter != null) mFlagAdapter.setTmdbLight(isTmdbPlaybackLightTheme());
        applyFusionNativeTextColors();
        styleTmdbSourceInFlagTitle();
        applyTmdbPlaybackControlColors();
    }

    private void applyContextWallScrimTheme() {
        if (mBinding.videoContextScrim == null) return;
        if (mTmdbFallbackToNative) {
            mBinding.videoContextScrim.setBackgroundResource(R.drawable.shape_video_context_scrim);
            mBinding.videoContextScrim.setVisibility(View.VISIBLE);
            return;
        }
        boolean light = isRuntimeFusionMode() && isFusionLightTheme();
        mBinding.videoContextScrim.setBackgroundResource(light ? R.drawable.shape_video_context_scrim_light : R.drawable.shape_video_context_scrim);
    }

    private void applyFusionNativeTextColors() {
        if ((!isRuntimeFusionMode() && !mTmdbFallbackToNative) || mBinding.nativeContentContainer == null) return;
        tintFusionNativeTextTree(mBinding.nativeContentContainer, !mTmdbFallbackToNative && isFusionLightTheme());
    }

    private void tintFusionNativeTextTree(View view, boolean light) {
        if (view instanceof RecyclerView) return;
        if (view instanceof TextView textView) {
            textView.setTextColor(light ? 0xFF12202D : 0xFFFFFFFF);
            // 超链接不能跟着正文一起刷成白色：正文是白/深色随主题，链接要一直是线路/剧集那种金黄，
            // 否则详情页一进入融合模式（或 TMDB 兜底）就把之前点得进去的金色链接洗成白色。
            textView.setLinkTextColor(light ? 0xFF1D8F5A : com.github.bassaer.library.MDColor.YELLOW_500);
            if (light) textView.setShadowLayer(0, 0, 0, 0);
            else textView.setShadowLayer(ResUtil.dp2px(2), 0, ResUtil.dp2px(1), 0xB0000000);
        }
        if (!(view instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) tintFusionNativeTextTree(group.getChildAt(i), light);
    }

    private void applyTmdbPlaybackControlColors() {
        if (mTmdbHeaderView == null || mTmdbHeaderView.getHeaderRoot() == null) return;
        boolean light = !shouldUseTmdbBackdropSurface() && isTmdbPlaybackLightTheme();
        int color = shouldUseTmdbBackdropSurface() ? Color.WHITE : tmdbPlaybackControlColor(light);
        if (mFlagAdapter != null) mFlagAdapter.setTmdbLight(light);
        tintFusionPlaybackTextTree(mBinding.flagTitleBar, color, light);
        tintFusionPlaybackTextTree(mBinding.episodeTitleBar, color, light);
        tintFusionPlaybackText(mBinding.qualityText, color, light);
        tintFusionPlaybackIcon(mBinding.reverse, color);
        if (mBinding.episodeFileName != null) tintFusionPlaybackIcon(mBinding.episodeFileName, color);
        tintFusionPlaybackIcon(mBinding.episodeViewMode, color);
        tintFusionPlaybackIcon(mBinding.more, color);
        boolean playerOverlay = isFullscreen() || mBinding.control.action.getRoot().getParent() == mBinding.control.bottom;
        tintFusionPlaybackTextTree(mBinding.control.action.getRoot(), playerOverlay ? Color.WHITE : color, !playerOverlay && light);
    }

    private boolean isTmdbPlaybackLightTheme() {
        return mTmdbHeaderView == null ? isFusionLightTheme() : mTmdbHeaderView.isCurrentDetailLightTheme();
    }

    private int tmdbPlaybackControlColor(boolean light) {
        if (mTmdbHeaderView != null) return mTmdbHeaderView.getFusionSectionTitleColor();
        return light ? 0xFF12202D : Color.WHITE;
    }

    private void tintFusionPlaybackTextTree(View view, int color, boolean light) {
        if (view == null || view instanceof RecyclerView) return;
        if (view instanceof TextView textView) tintFusionPlaybackText(textView, color, light);
        if (!(view instanceof ViewGroup group)) return;
        for (int i = 0; i < group.getChildCount(); i++) tintFusionPlaybackTextTree(group.getChildAt(i), color, light);
    }

    private void tintFusionPlaybackText(TextView textView, int color, boolean light) {
        if (textView == null) return;
        textView.setTextColor(color);
        // 同上：正文按主题走，链接保持金黄。
        textView.setLinkTextColor(light ? 0xFF1D8F5A : com.github.bassaer.library.MDColor.YELLOW_500);
        if (light) textView.setShadowLayer(0, 0, 0, 0);
        else textView.setShadowLayer(ResUtil.dp2px(2), 0, ResUtil.dp2px(1), 0xB0000000);
    }

    private void tintFusionPlaybackIcon(View view, int color) {
        if (view instanceof ImageView imageView) imageView.setColorFilter(color);
    }

    private void updateFusionThemeButton() {
        if (mFusionThemeButton == null) return;
        mFusionThemeButton.setText(fusionThemeLabel());
        updateFusionThemeButtonVisibility();
    }

    private void updateFusionThemeButtonVisibility() {
        if (mFusionThemeButton == null) return;
        boolean show = DetailThemeVisibility.showFusionThemeButton(isRuntimeFusionMode(), isFullscreen(), isInPictureInPictureMode());
        mFusionThemeButton.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private String fusionThemeLabel() {
        return isFusionLightTheme() ? getString(R.string.detail_theme_light) : getString(R.string.detail_theme_dark);
    }

    private boolean isFusionLightTheme() {
        return Setting.resolveTmdbDetailLightTheme(getFusionDetailThemeMode(), isSystemNight());
    }

    private int getFusionDetailThemeMode() {
        return Setting.getTmdbDetailTheme() == 1 ? 1 : 2;
    }

    private void syncFusionHeaderTheme() {
        if (mTmdbHeaderView != null) mTmdbHeaderView.setDetailThemeMode(getFusionDetailThemeMode());
    }

    private boolean isSystemNight() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private void hideTmdbHeader() {
        if (mTmdbHeaderView == null || mTmdbHeaderView.getHeaderRoot() == null) return;
        mTmdbHeaderView.getHeaderRoot().setVisibility(View.GONE);
        refreshMetadataContent();
    }

    private void scheduleTmdbDetailFallback() {
        App.post(mTmdbDetailTimeout, TMDB_DETAIL_LOAD_TIMEOUT);
    }

    private void cancelTmdbDetailFallback() {
        App.removeCallbacks(mTmdbDetailTimeout);
    }

    private void showTmdbDetailFallback() {
        if (mTmdbContentLoaded) return;
        // 原生预览已经上屏，就不必再走一次「超时切原生」：布局没变化，只会多一次背景/列表重刷
        if (mNativePreviewShown) return;
        SpiderDebug.log("tmdb-mobile", "detail loading timeout fallback");
        if (mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded()) {
            bindLoadedTmdbDetail();
            if (mTmdbContentLoaded) return;
        }
        if (mVod != null) showNativeDetailFallback(mVod);
    }

    private void showNativeDetailFallback(Vod item) {
        cancelTmdbDetailFallback();
        mNativePreviewShown = false;
        mTmdbFallbackToNative = true;
        mTmdbContentLoaded = true;
        hideTmdbHeader();
        applyNativeFallbackWallpaperSurface();
        restoreFlagAndEpisodeFromTmdb();
        updateEpisodeGroupVisibility();
        restoreDefaultVideoLayout();
        setNativeDetailInfoVisible(true);
        setOriginalEnhancedActionVisibility(false);
        mBinding.name.setText(item.getName());
        mBinding.name.setVisibility(View.VISIBLE);
        mBinding.search.setVisibility(View.VISIBLE);
        if (mBinding.videoShadow != null) mBinding.videoShadow.setVisibility(View.VISIBLE);
        setText(item);
        mBinding.progressLayout.showContent();
        loadNativePersonalRecommendations(item);
        // 「TMDB 没数据、回退原生详情」只负责把页面骨架放出来，不负责收播放加载圈。
        // 之前这里无条件 hideProgress()：详情回退常在起播后半秒~一秒发生（TMDB 匹配不上就走
        // 这条），于是圈刚出现就被摘掉，而首帧还要等 manifest + 首个分片——画面继续黑着好几秒。
        // 视频窗里的圈一律归播放判据管（showPlaybackContent），只有播放器上根本没有待播内容时
        // 才在这里收掉，避免「从未起播」的页面留一个永久转圈。
        PlayerManager current = service() == null ? null : player();
        if (current == null || current.isReleased() || current.isEmpty()) hideProgress();
    }

    private void applyNativeFallbackWallpaperSurface() {
        mBinding.getRoot().setBackgroundColor(Color.TRANSPARENT);
        mBinding.scroll.setBackgroundColor(Color.TRANSPARENT);
        mBinding.swipeLayout.setBackgroundColor(Color.TRANSPARENT);
        mBinding.progressLayout.setBackgroundColor(Color.TRANSPARENT);
        if (mBinding.nativeContentContainer != null) mBinding.nativeContentContainer.setBackgroundColor(Color.TRANSPARENT);
        applyContextWallScrimTheme();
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
                SpiderDebug.log("personal-rec", "mobile native core failed error=%s", e.getMessage());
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
                SpiderDebug.log("personal-rec", "mobile native ai failed error=%s", e.getMessage());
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
        bindNativePersonalRecommendationRow(mBinding.tmdbPersonalTmdbRecommendationsLabel, mBinding.tmdbPersonalTmdbRecommendations, mPersonalTmdbRecommendationAdapter, mNativePersonalTmdbPage.getItems());
        bindNativePersonalRecommendationRow(mBinding.tmdbPersonalDoubanRecommendationsLabel, mBinding.tmdbPersonalDoubanRecommendations, mPersonalDoubanRecommendationAdapter, mNativePersonalDoubanPage.getItems());
    }

    private void bindNativePersonalAiRecommendation(PersonalRecommendationService.RecommendationPage page) {
        mNativePersonalAiPage = page == null ? PersonalRecommendationService.RecommendationPage.empty("") : page;
        bindNativePersonalRecommendationRow(mBinding.tmdbPersonalAiRecommendationsLabel, mBinding.tmdbPersonalAiRecommendations, mPersonalAiRecommendationAdapter, mNativePersonalAiPage.getItems());
    }

    private void applyNativePersonalTmdbRatings(PersonalRecommendationService.RecommendationPage page, int generation) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || generation != mPersonalRecommendationGeneration || page == null) return;
            List<TmdbItem> current = mPersonalTmdbRecommendationAdapter == null
                    ? new ArrayList<>()
                    : mPersonalTmdbRecommendationAdapter.getItems();
            if (mPersonalTmdbRecommendationAdapter == null) return;
            boolean changed = com.fongmi.android.tv.ui.helper.TmdbUIAdapter.mergeRecommendationRatings(current, page.getItems());
            mNativePersonalTmdbPage = page.withItems(current);
            if (changed && mPersonalTmdbRecommendationAdapter != null) mPersonalTmdbRecommendationAdapter.setItems(current);
        });
    }

    private void bindNativePersonalRecommendationRow(View label, View recycler, TmdbRecommendationAdapter adapter, List<TmdbItem> items) {
        if (label == null || recycler == null || adapter == null) return;
        if (items != null && !items.isEmpty()) {
            adapter.setItems(items);
            label.setVisibility(View.VISIBLE);
            recycler.setVisibility(View.VISIBLE);
        } else {
            adapter.setItems(new ArrayList<>());
            label.setVisibility(View.GONE);
            recycler.setVisibility(View.GONE);
        }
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
        if (mPersonalTmdbRecommendationAdapter != null) mPersonalTmdbRecommendationAdapter.setItems(new ArrayList<>());
        if (mPersonalDoubanRecommendationAdapter != null) mPersonalDoubanRecommendationAdapter.setItems(new ArrayList<>());
        if (mPersonalAiRecommendationAdapter != null) mPersonalAiRecommendationAdapter.setItems(new ArrayList<>());
        if (mBinding.tmdbPersonalTmdbRecommendationsLabel != null) mBinding.tmdbPersonalTmdbRecommendationsLabel.setVisibility(View.GONE);
        if (mBinding.tmdbPersonalTmdbRecommendations != null) mBinding.tmdbPersonalTmdbRecommendations.setVisibility(View.GONE);
        if (mBinding.tmdbPersonalDoubanRecommendationsLabel != null) mBinding.tmdbPersonalDoubanRecommendationsLabel.setVisibility(View.GONE);
        if (mBinding.tmdbPersonalDoubanRecommendations != null) mBinding.tmdbPersonalDoubanRecommendations.setVisibility(View.GONE);
        if (mBinding.tmdbPersonalAiRecommendationsLabel != null) mBinding.tmdbPersonalAiRecommendationsLabel.setVisibility(View.GONE);
        if (mBinding.tmdbPersonalAiRecommendations != null) mBinding.tmdbPersonalAiRecommendations.setVisibility(View.GONE);
    }

    private void onPersonalRecommendationClick(TmdbItem item) {
        TmdbNavigation.open(this, item, getSite());
    }

    private boolean onPersonalRecommendationLongClick(TmdbItem item, String source) {
        com.fongmi.android.tv.ui.dialog.AiRecommendationInfoDialog.show(this, item, source, this::onRecommendationNotInterested);
        return true;
    }

    private void onRecommendationNotInterested(TmdbItem item) {
        if (mPersonalTmdbRecommendationAdapter != null) mPersonalTmdbRecommendationAdapter.removeItem(item);
        if (mPersonalDoubanRecommendationAdapter != null) mPersonalDoubanRecommendationAdapter.removeItem(item);
        if (mPersonalAiRecommendationAdapter != null) mPersonalAiRecommendationAdapter.removeItem(item);
        refreshPersonalRecommendationsForHistory();
    }

    private void refreshPersonalRecommendationsForHistory() {
        if (isPlaybackExiting() || isFinishing() || isDestroyed()) return;
        if (!Setting.isPersonalRecommendation() || mVod == null) return;
        if (mTmdbHeaderView != null && mTmdbUIAdapter != null && mTmdbUIAdapter.isLoaded() && !mTmdbFallbackToNative) {
            mTmdbHeaderView.refreshPersonalRecommendations();
        } else if (mTmdbFallbackToNative || !shouldUseTmdbDetailLayout()) {
            loadNativePersonalRecommendations(mVod);
        }
    }

    private boolean isNearRecommendationRowEnd(RecyclerView recyclerView) {
        RecyclerView.Adapter<?> adapter = recyclerView.getAdapter();
        RecyclerView.LayoutManager manager = recyclerView.getLayoutManager();
        if (adapter == null || !(manager instanceof LinearLayoutManager)) return false;
        int lastVisible = ((LinearLayoutManager) manager).findLastVisibleItemPosition();
        return lastVisible >= 0 && adapter.getItemCount() - lastVisible <= 4;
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
                SpiderDebug.log("personal-rec", "native load more failed tmdb=%s error=%s", tmdb, e.getMessage());
                nextPage = page;
            }
            if (Thread.currentThread().isInterrupted()) return;
            PersonalRecommendationService.RecommendationPage loadedPage = nextPage;
            runOnUiThread(() -> {
                if (isPlaybackExiting() || isFinishing() || isDestroyed() || generation != mPersonalRecommendationGeneration) return;
                if (tmdb) {
                    mNativePersonalTmdbLoading = false;
                    mNativePersonalTmdbPage = loadedPage;
                    if (mPersonalTmdbRecommendationAdapter != null) mPersonalTmdbRecommendationAdapter.appendItems(loadedPage.getItems());
                } else {
                    mNativePersonalDoubanLoading = false;
                    mNativePersonalDoubanPage = loadedPage;
                    if (mPersonalDoubanRecommendationAdapter != null) mPersonalDoubanRecommendationAdapter.appendItems(loadedPage.getItems());
                }
            });
            if (tmdb && !Thread.currentThread().isInterrupted()) service.enrichTmdbPageRatingsAsync(loadedPage, enriched -> applyNativePersonalTmdbRatings(enriched, generation));
        });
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
        if (runtimeSourceOnly) return;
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
        if (runtimeSourceOnly) return;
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
        if (runtimeSourceOnly) return;
        if (mTmdbUIAdapter == null || mVod == null || item == null) return;
        mTmdbDialogGeneration++;
        mTmdbFallbackToNative = false;
        mTmdbContentLoaded = false;
        hideTmdbHeader();
        if (mBinding.videoShadow != null) mBinding.videoShadow.setVisibility(View.GONE);
        mBinding.progressLayout.showProgress();
        scheduleTmdbDetailFallback();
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

    private void updateTmdbKeepState() {
        if (mTmdbHeaderView != null) mTmdbHeaderView.setKeepSelected(Keep.find(getHistoryKey()) != null);
        updateFollowingState();
    }

    private void moveFlagAndEpisodeToTmdb() {
        // 将站源、线路和选集移到 TMDB 头部的 playback controls 容器中
        if (mTmdbHeaderView == null) return;

        View tmdbRoot = mTmdbHeaderView.getHeaderRoot();
        if (tmdbRoot == null) return;

        ViewGroup playbackControls = tmdbRoot.findViewById(com.fongmi.android.tv.R.id.tmdbPlaybackControls);
        if (playbackControls == null) return;

        // 移除旧内容
        playbackControls.removeAllViews();
        setTmdbFlagStyle(true);
        moveTmdbSourceToFlagTitle(tmdbRoot);

        for (View view : getTmdbMovableViews()) {
            if (view == null) continue;
            rememberTmdbMovedView(view);
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent != null) parent.removeView(view);
            playbackControls.addView(view);
        }
        moveFusionPlayerActionsToTmdb(playbackControls);
        mTmdbControlsMoved = true;
        updateTmdbPlaybackScrollContentHeight();
        mBinding.episode.post(this::updateEpisodeViewportHeight);
        updateEpisodeGroupVisibility();
        mTmdbHeaderView.refreshTheme();
        if (shouldUseTmdbBackdropSurface()) mTmdbHeaderView.hideNativeHeroBackdrop();
        applyFusionThemeSurface();
    }

    private void restoreFlagAndEpisodeFromTmdb() {
        if (!mTmdbControlsMoved) return;
        setTmdbFlagStyle(false);
        for (TmdbMovedView item : mTmdbMovedViews) {
            ViewGroup parent = (ViewGroup) item.view.getParent();
            if (parent != null) parent.removeView(item.view);
            item.parent.addView(item.view, Math.min(item.index, item.parent.getChildCount()), item.layoutParams);
        }
        mTmdbControlsMoved = false;
        if (mMetadataContentHeader != null) mMetadataContentHeader.anchorAfter(mBinding.episode);
        updateTmdbPlaybackScrollContentHeight();
        mBinding.episode.post(this::updateEpisodeViewportHeight);
        updateEpisodeGroupVisibility();
    }

    private void updateTmdbPlaybackScrollContentHeight() {
        if (mBinding == null || mBinding.scroll.getChildCount() == 0) return;
        View child = mBinding.scroll.getChildAt(0);
        if (!(child instanceof ViewGroup content)) return;
        int height = mTmdbControlsMoved && usesOuterEpisodePageScroll()
                ? ViewGroup.LayoutParams.WRAP_CONTENT : ViewGroup.LayoutParams.MATCH_PARENT;
        ViewGroup.LayoutParams params = content.getLayoutParams();
        if (params == null || params.height == height) return;
        params.height = height;
        content.setLayoutParams(params);
        content.requestLayout();
        mBinding.scroll.requestLayout();
    }

    private void moveTmdbSourceToFlagTitle(View tmdbRoot) {
        View source = tmdbRoot.findViewById(R.id.tmdbFusionSource);
        if (source == null) source = mBinding.flagTitleBar.findViewById(R.id.tmdbFusionSource);
        if (source == null) return;
        rememberTmdbMovedView(source);
        if (source.getParent() instanceof ViewGroup parent) parent.removeView(source);
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginStart(ResUtil.dp2px(12));
        source.setLayoutParams(params);
        mBinding.flagTitleBar.addView(source);
        styleTmdbSourceInFlagTitle();
    }

    private void styleTmdbSourceInFlagTitle() {
        View source = mBinding.flagTitleBar.findViewById(R.id.tmdbFusionSource);
        if (!(source instanceof TextView textView)) return;
        TextView flagTitle = mBinding.flagText;
        boolean light = isTmdbPlaybackLightTheme();
        int titleColor = tmdbPlaybackControlColor(light);
        textView.setAlpha(1f);
        textView.setTextColor(titleColor);
        textView.setLinkTextColor(titleColor);
        if (flagTitle != null) textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, flagTitle.getTextSize());
        textView.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        textView.setSingleLine(true);
        textView.setMaxWidth(ResUtil.dp2px(260));
        if (light) textView.setShadowLayer(0, 0, 0, 0);
        else if (isLightText(titleColor)) textView.setShadowLayer(ResUtil.dp2px(2), 0, ResUtil.dp2px(1), 0xB0000000);
        else textView.setShadowLayer(0, 0, 0, 0);
    }

    private boolean isLightText(int color) {
        return Color.red(color) + Color.green(color) + Color.blue(color) > 384;
    }

    private void setTmdbFlagStyle(boolean enabled) {
        mFlagAdapter.setTmdbLight(isTmdbPlaybackLightTheme());
        mFlagAdapter.setTmdbStyle(enabled);
        mBinding.flag.setAdapter(null);
        mBinding.flag.setAdapter(mFlagAdapter);
        scrollToPosition(mBinding.flag, mFlagAdapter.getPosition());
    }

    private void rememberTmdbMovedView(View view) {
        if (view == null) return;
        for (TmdbMovedView item : mTmdbMovedViews) if (item.view == view) return;
        if (view.getParent() instanceof ViewGroup) mTmdbMovedViews.add(new TmdbMovedView(view));
    }

    private void moveFusionPlayerActionsToTmdb(ViewGroup playbackControls) {
        if (!isRuntimeFusionMode()) {
            return;
        }
        View actions = mBinding.control.action.getRoot();
        rememberTmdbMovedView(actions);
        if (actions.getParent() instanceof ViewGroup parent) parent.removeView(actions);
        actions.setLayoutParams(new LinearLayoutCompat.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        playbackControls.addView(actions);
        actions.setVisibility(View.VISIBLE);
        applyActionButtonSettings();
    }

    private boolean isFusionPlayerActionsDocked() {
        return isRuntimeFusionMode() && mBinding.control.action.getRoot().getParent() != mBinding.control.bottom;
    }

    private View[] getTmdbMovableViews() {
        return new View[]{
                mBinding.flagTitleBar,
                mBinding.flag,
                mBinding.qualityText,
                mBinding.quality,
                mBinding.episodeTitleBar,
                mBinding.episodeGroup,
                mBinding.episode,
        };
    }

    private void applyShortDramaMode() {
        if (!isShortDramaSession()) return;
        // 详情页里不替用户决定全屏：预览/详情拿到 READY 也不能自动跳到全屏，否则返回会直接退页。
        if (!isFullscreen()) return;
        boolean portrait = isPortraitVideo();
        SpiderDebug.log("short-drama-queue", "orient apply portrait=%s manualRotate=%s rotate=%s", portrait, manualRotate, isRotate());
        // 用户手动转过方向就由他决定：这里只按当前形态还布局与手势，绝不改方向。
        // 否则每集 READY 都会把用户转出来的方向按素材重新摆一次。
        if (manualRotate) {
            applyNormalFullscreenLayout();
            syncShortDramaGesture();
            hideControl();
            return;
        }
        // 旋转/铺满看画面比例，不看是不是短剧：横屏素材保持普通全屏形态。
        if (!portrait) {
            resetShortDramaLayout();
            return;
        }
        enterShortDramaFullscreen();
        setShortDramaScale();
        mBinding.exo.postDelayed(this::setShortDramaScale, 250);
        hideControl();
    }

    private void enterShortDramaFullscreen() {
        if (!isFullscreen()) {
            setFullscreen(true);
            mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
            // 方向按素材宽高比定，和 enterFullscreen 同一条规则：竖屏素材才锁竖屏。
            setRequestedOrientation(PlaybackOrientation.getEnterFullscreenOrientation(isPortraitVideo()));
            mKeyDown.resetScale();
        }
        syncShortDramaGesture();
        setShortDramaScale();
        hideControl();
        ViewCompat.requestApplyInsets(mBinding.getRoot());
    }

    /**
     * 手势轴向跟着呈现形态走：短剧竖屏全屏时整屏上下滑切集、长按后上下滑调亮度/音量。
     * <p>
     * 必须由「当前是否处于短剧全屏」推导，不能在进入时置一次了事：横屏素材在普通全屏形态下
     * 由旋转按钮换向，退回内嵌小窗时若手势仍是短剧那套，在详情页上竖滑就会误切集。
     * 同理换到另一部短剧时形态保持不变，标记也不该被清掉。
     */
    private void syncShortDramaGesture() {
        if (mKeyDown != null) mKeyDown.setShortDrama(isFullscreen() && isShortDramaSession() && isPortraitVideo());
    }

    private boolean isPortraitVideo() {
        return service() != null && player() != null && !player().isEmpty()
                && player().getVideoWidth() > 0 && player().getVideoHeight() > 0 && player().isPortrait();
    }

    /** 普通全屏形态的画面布局（不动方向）：横屏素材与用户手动转过方向时共用。 */
    private void applyNormalFullscreenLayout() {
        mBinding.video.setLayoutParams(new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT));
        if (mKeyDown != null) mKeyDown.resetScale();
        // 短剧竖屏铺满的裁切要一起交还，否则横过来还是被裁过的那块画面。
        applyResizeMode(getScale());
    }

    /**
     * 横屏短剧全屏：回到普通全屏形态并锁定横屏。
     *
     * <p>这里不能用 {@code FULL_USER}：它跟随手机握持方向，竖持看横屏短剧会被摆回竖屏，
     * 于是「从历史进入」「快进后」「切集后」都变成了强制竖屏。方向要由素材宽高比决定，
     * 用户想改就按旋转按钮走 {@link #onRotate()}。
     */
    private void resetShortDramaLayout() {
        applyNormalFullscreenLayout();
        setRequestedOrientation(PlaybackOrientation.getEnterFullscreenOrientation(false));
        setRotate(false);
    }

    private void setShortDramaScale() {
        int scale = (mHistory != null && mHistory.getScale() != -1) ? getScale() : SHORT_DRAMA_SCALE;
        applyResizeMode(scale);
        mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
    }

    private void finishShortDrama() {
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
        markPlaybackExiting();
        saveHistory(true);
        finishPlayback();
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

    public boolean isRotate() {
        return rotate;
    }

    public void setRotate(boolean rotate) {
        this.rotate = rotate;
        if (fullscreen && !rotate) setPadding(mBinding.control.getRoot());
        else noPadding(mBinding.control.getRoot());
    }

    private void notifyItemChanged(RecyclerView view, RecyclerView.Adapter<?> adapter) {
        view.post(() -> adapter.notifyItemRangeChanged(0, adapter.getItemCount()));
    }

    private void scrollToPosition(RecyclerView view, int position) {
        view.post(() -> {
            RecyclerView.Adapter<?> adapter = view.getAdapter();
            if (adapter == null || position < 0 || position >= adapter.getItemCount()) return;
            view.scrollToPosition(position);
        });
    }

    @Override
    public void onCasted() {
        subtitlePlaybackSession.stop(this);
        player().stop();
    }

    @Override
    public void onScale(int tag) {
        mKeyDown.resetScale();
        setScale(tag);
    }

    @Override
    public void onEpisodeColumn(int column) {
        PlayerSetting.putEpisodeColumn(column);
        refreshEpisodeTitles();
    }

    @Override
    public void onCompactEpisodeTitleChanged() {
        // 设置面板改短显时也要同步「短显」高亮与铅笔图标，与 onShortDisplay() 对齐。
        setShortDisplay();
        refreshEpisodeTitles();
    }

    private void onEpisodeTitlesReady() {
        if (isFinishing() || isDestroyed() || mEpisodeAdapter == null || mEpisodeAdapter.isEmpty()) return;
        RecyclerView.LayoutManager previous = mBinding.episode.getLayoutManager();
        Parcelable state = previous == null ? null : previous.onSaveInstanceState();
        updateEpisodeLayout(mEpisodeAdapter.getItems(), mEpisodeAdapter.isUsingTmdbCard());
        RecyclerView.LayoutManager current = mBinding.episode.getLayoutManager();
        if (state != null && current != null) current.onRestoreInstanceState(state);
        mBinding.episode.post(this::updateEpisodeViewportHeight);
    }

    private void refreshEpisodeTitles() {
        updateEpisodeSeasonContext();
        if (mEpisodeAdapter == null) return;
        if ((mFlagAdapter == null || mFlagAdapter.isEmpty()) && !shouldUseEpisodeRangePaging(getCurrentEpisodeItems())) {
            mEpisodeAdapter.refreshTitles();
        } else {
            setEpisodeItems(getCurrentEpisodeItems());
        }
        scrollEpisodeToSelected();
        mBinding.episode.post(this::updateEpisodeViewportHeight);
    }

    @Override
    public void onParse(Parse item) {
        onItemClick(item);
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
        mBinding.control.action.speed.setText(player().setSpeed(getPlaybackSpeed()));
    }

    @Override
    public void onBright(int progress) {
        mBinding.widget.bright.setVisibility(View.VISIBLE);
        mBinding.widget.brightProgress.setProgress(progress);
        if (progress < 35) mBinding.widget.brightIcon.setImageResource(R.drawable.ic_widget_bright_low);
        else if (progress < 70) mBinding.widget.brightIcon.setImageResource(R.drawable.ic_widget_bright_medium);
        else mBinding.widget.brightIcon.setImageResource(R.drawable.ic_widget_bright_high);
    }

    @Override
    public void onVolume(int progress) {
        mBinding.widget.volume.setVisibility(View.VISIBLE);
        mBinding.widget.volumeProgress.setProgress(progress);
        if (progress < 35) mBinding.widget.volumeIcon.setImageResource(R.drawable.ic_widget_volume_low);
        else if (progress < 70) mBinding.widget.volumeIcon.setImageResource(R.drawable.ic_widget_volume_medium);
        else mBinding.widget.volumeIcon.setImageResource(R.drawable.ic_widget_volume_high);
    }

    @Override
    public void onFlingUp() {
        if (getEpisodeCount() == 1) onRefresh();
        else checkNext();
    }

    @Override
    public void onFlingDown() {
        if (getEpisodeCount() == 1) onRefresh();
        else checkPrev();
    }

    @Override
    public void onSeeking(long time) {
        driveSeekPreview(time);
        mBinding.widget.action.setImageResource(time > 0 ? R.drawable.ic_widget_forward : R.drawable.ic_widget_rewind);
        // 快进/快退期间引擎可能还报 0（尤其是刚起播或 SMB 正在定位），
        // 屏显一律用「游标起点 + 本次偏移」，绝不留成 00:00。
        long shownAt = Math.max(0, player().getPosition()) + time;
        if (shownAt <= 0 && mSeekPreviewBase > 0) shownAt = mSeekPreviewBase + time;
        mBinding.widget.time.setText(com.fongmi.android.tv.utils.Util.timeMs(Math.max(0, shownAt)));
        mBinding.widget.seek.setVisibility(View.VISIBLE);
        hideProgress();
    }

    @Override
    public void onSeekEnd(long time) {
        // 松手这一刻要真跳转：先停掉在跑的补帧，别让它和这次 seek 抢同一条连接（电视上最明显）。
        com.fongmi.android.tv.player.TrickplayStore.cancelAll();
        seekTo(time);
        mSeekPreviewSessionStarted = false;
        cancelPendingSeekPreview();
        if (mSeekPreview != null && mSeekPreview.isActive()) mSeekPreview.hold();
    }

    @Override
    public void onSingleTap() {
        if (isVisible(mBinding.control.getRoot())) hideControl();
        else showControl();
    }

    @Override
    public void onDoubleTap() {
        if (isLock()) return;
        if (!isFullscreen()) {
            enterFullscreen();
        } else if (player().isPlaying()) {
            showControl();
            onPaused();
        } else {
            hideControl();
            onPlay();
        }
    }

    @Override
    public void onTouchEnd() {
        mBinding.widget.seek.setVisibility(View.GONE);
        mBinding.widget.speed.setVisibility(View.GONE);
        mBinding.widget.bright.setVisibility(View.GONE);
        mBinding.widget.volume.setVisibility(View.GONE);
    }

    @Override
    public void onShare(CharSequence title) {
        PlayerHelper.share(this, player().getUrl(), player().getHeaders(), title);
        setRedirect(true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode == RESULT_OK && requestCode == 1001) PlayerHelper.onExternalResult(data, service()::dispatchNext, controller()::seekTo);
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            preparePiP("userLeaveHint");
        } else {
            requestPiP("userLeaveHint");
        }
    }

    @Override
    public boolean onPictureInPictureRequested() {
        return requestPiP("systemRequest");
    }

    private boolean preparePiP(String reason) {
        // 图文/图集/小说是纯浏览，没有视频画面，弹悬浮窗只会盖住阅读界面
        if (isPictureMode() || isNovelPreviewMode()) return false;
        if (isRedirect() || isPlaybackExiting()) return false;
        if (syncPiPForPlaybackMode()) return false;
        if (service() == null || !player().haveTrack(C.TRACK_TYPE_VIDEO)) return false;
        mPiP.update(this, player().getVideoWidth(), player().getVideoHeight(), getScale());
        return true;
    }

    private boolean requestPiP(String reason) {
        if (!preparePiP(reason)) return false;
        if (isLock()) App.post(this::onLock, 500);
        return enterPiP(reason);
    }

    private boolean enterPiP(String reason) {
        if (isPictureMode() || isNovelPreviewMode()) return false;
        if (syncPiPForPlaybackMode()) return false;
        if (service() == null || !player().haveTrack(C.TRACK_TYPE_VIDEO)) return false;
        return mPiP.enter(this, player().getVideoWidth(), player().getVideoHeight(), getScale());
    }

    private boolean syncPiPForPlaybackMode() {
        boolean audioMode = isAudioBackgroundMode();
        if (mPiP != null) mPiP.setAudioMode(this, audioMode);
        return audioMode;
    }

    private boolean isAudioBackgroundMode() {
        return mAudioStageVisible || isAudioOnly();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, @NonNull Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        inPip = isInPictureInPictureMode;
        // 判据已随形参翻转：本页只依赖 fullscreen 与 inPip，这里一次重算就够。
        notifyPluginFullscreen();
        updateFusionThemeButtonVisibility();
        if (isInPictureInPictureMode) resetNextEpisodePreload();
        if (!isFullscreen()) setVideoView(isInPictureInPictureMode);
        if (isInPictureInPictureMode) {
            hideControl();
            hideDanmaku();
            hideSheet();
        } else {
            showDanmaku();
            restoreContextWall();
            if (isStop()) finish();
        }
        updateDiscMenuTools();
    }

    @Override
    protected void onResume() {
        // 规则 refreshVideoUrl 需要找到「当前正在播的页面」，进前台即挂上、销毁即摘掉
        com.fongmi.android.tv.plugin.hiker.HikerPlay.attach(this);
        if (mAudioMiniMode && !mAudioMiniExpanding) {
            super.onResume();
            showLastBrowser();
            return;
        }
        boolean wasMini = mAudioMiniMode;
        mAudioMiniExpanding = false;
        mAudioMiniMode = false;
        AudioMiniSession.INSTANCE.clear(this);
        super.onResume();
        if(isTmdbSourceEnabled() && mTmdbUIAdapter!=null)mTmdbUIAdapter.refreshManualEpisodeMatches();
        republishPluginEpisodeContext();
        if (wasMini) updateAudioOnlyState();
        restoreContextWall();
        if (mAudioStageVisible) restorePlaybackArtwork();
        if (mAudioStageVisible) applyAudioBackground();
        syncLyricsPlaybackState();
        syncKaraokePosition();
        syncPicturePositionFromViewer();
    }


    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (shouldRecreateAudioStageForOrientation(newConfig)) {
            setAudioOnly(true);
            recreate();
            return;
        }
        syncFullscreenForOrientation(newConfig.orientation);
        setupCustomActionButtons();
        if (!isFullscreen()) {
            applyTmdbTabletVideoLayoutIfNeeded();
            if (mVod != null) bindTmdbTabletTopSummary(mVod);
        }
        if (!isFullscreen()) refreshEpisodeLayoutAfterFullscreen();
        applyResizeMode(getScale());
        if (isFullscreen()) {
            Util.hideSystemUI(this);
            if (isVisible(mBinding.control.getRoot())) showControl();
        }
        updateDiscMenuTools();
    }

    private void syncFullscreenForOrientation(int orientation) {
        if (!isAutoRotate() || !isPort()) {
            deferredFullscreenOrientation = Configuration.ORIENTATION_UNDEFINED;
            return;
        }
        if (service() == null) {
            deferredFullscreenOrientation = orientation;
            SpiderDebug.log("video-flow", "fullscreen orientation deferred orientation=%d reason=player-not-ready", orientation);
            return;
        }
        deferredFullscreenOrientation = Configuration.ORIENTATION_UNDEFINED;
        if (orientation == Configuration.ORIENTATION_PORTRAIT && !isRotate() && !isLock()) exitFullscreen();
        if (orientation == Configuration.ORIENTATION_LANDSCAPE) enterFullscreen();
    }

    private void applyDeferredFullscreenOrientation() {
        int orientation = deferredFullscreenOrientation;
        if (orientation == Configuration.ORIENTATION_UNDEFINED) return;
        SpiderDebug.log("video-flow", "fullscreen orientation resume orientation=%d", orientation);
        syncFullscreenForOrientation(orientation);
    }

    private boolean shouldRecreateAudioStageForOrientation(Configuration config) {
        if (!mAudioStageVisible || config == null) return false;
        if (config.orientation == Configuration.ORIENTATION_LANDSCAPE) return isPort();
        if (config.orientation == Configuration.ORIENTATION_PORTRAIT) return isLand();
        return false;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (isFullscreen() && hasFocus) Util.hideSystemUI(this);
        updateDiscMenuTools();
    }

    @Override
    protected void onStart() {
        mNextEpisodePreloadForeground = true;
        super.onStart();
        android.util.Log.d("VideoActivity", "onStart: calling mClock.stop().start()");
        mClock.stop().start();
        mPlayerUi.onStart();
        setAudioOnly(mAudioMiniMode);
        setStop(false);
        if (service() != null) refreshLyrics();
        syncLyricsPlaybackState();
        syncKaraokePosition();
        updateDiscMenuTools();
    }

    @Override
    protected void onStop() {
        mNextEpisodePreloadForeground = false;
        resetNextEpisodePreload();
        if (mAudioMiniMode) setAudioOnly(true);
        super.onStop();
        mPlayerUi.onStop();
        if (mKaraoke != null) mKaraoke.clear();
        stopAudioCoverRotation();
        if (PlayerSetting.isBackgroundOff()) mClock.stop();
        if (!isAudioOnly()) setStop(true);
        updateDiscMenuTools();
        if (mOriginFallbackPending && !isChangingConfigurations()) finish();
    }

    @Override
    protected void onBackInvoked() {
        // 手势返回第一下先收预览条，不要直接退出全屏/结束播放。
        if (mSeekPreview != null && mSeekPreview.isActive()) {
            cancelPendingSeekPreview();
            mSeekPreviewSessionStarted = false;
            mSeekPreview.dismiss();
            return;
        }
        if (hasLutQuick() && mBinding.lutQuick.hideIfVisible()) {
            return;
        } else if (isVisible(mBinding.control.getRoot())) {
            hideControl();
        } else if (isFullscreen() && isShortDramaSession()) {
            finishShortDrama();
        } else if (isFullscreen() && !isLock()) {
            exitFullscreen();
        } else if (!isLock()) {
            mViewModel.stopSearch();
            markPlaybackExiting();
            saveHistory(true);
            stopPlayback();
            if (isTaskRoot()) startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            super.onBackInvoked();
        }
    }

    @Override
    protected void markPlaybackExiting() {
        if (isPlaybackExiting()) return;
        super.markPlaybackExiting();
        mIntroSkipPlayback.reset();
        cancelAiSeasonAnalysis(false);
        mPersonalRecommendationGeneration++;
        mPersonalRecommendationTasks.close();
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
        cancelPendingSeekPreview();
        mSeekPreviewHandler.removeCallbacksAndMessages(null);
        if (mSeekPreview != null) mSeekPreview.dismiss();
        if (mMetadataContentHeader != null) mMetadataContentHeader.onDestroy();
        if (mMetadataSession != null) mMetadataSession.close();
        AudioMiniSession.INSTANCE.clear(this);
        resetNextEpisodePreload();
        mDanmakuRetired = true;
        invalidateAutoDanmaku();
        if (mCustomButtonPlayer != null) {
            mCustomButtonPlayer.removeCustomButtonStateListener(mCustomButtonStateListener);
            mCustomButtonPlayer = null;
        }
        if (mDiscMenuPlayer != null) {
            mDiscMenuPlayer.removeDiscMenuStateListener(mDiscMenuStateListener);
            mDiscMenuPlayer = null;
        }
        invalidateShortDramaQueue("destroy");
        mIntroSkipPlayback.reset();
        cancelAiSeasonAnalysis(false);
        dismissKaraokeResultDialogForRecreation();
        mLyricsSearchSeq++;
        cancelKaraokePitchGeneration(false);
        dismissLyricsResultDialog();
        stopAudioCoverRotation();
        if (mLyrics != null) {
            mLyrics.setListener(null);
            mLyrics.release();
        }
        if (mKaraoke != null) mKaraoke.release();
        subtitlePlaybackSession.stop(this);
        mPlayerUi.release();
        mPersonalRecommendationGeneration++;
        mPersonalRecommendationTasks.close();
        if (mTmdbHeaderView != null) mTmdbHeaderView.onDestroy();
        if (mTmdbUIAdapter != null) mTmdbUIAdapter.release();
        saveHistory(true);
        Timer.get().reset();
        DanmakuApi.cancel(mDanmakuOwnerTag);
        RefreshEvent.keep();
        App.removeCallbacks(mR1, mR2, mR3, mR4, mSeekProgressFallback, mSeekProgressCeiling, mTmdbDetailTimeout);
        mViewModel.getResult().removeObserver(mObserveDetail);
        mViewModel.getPlayer().removeObserver(mObservePlayer);
        mViewModel.getSearch().removeObserver(mObserveSearch);
        SiteHealthStore.flush();
        if (mKeyDown != null) mKeyDown.release();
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
            // Parse m3u8 evidence (blocking I/O)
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
        request.setVodName(mHistory == null ? mBinding.name.getText().toString() : mHistory.getVodName());
        request.setFlagName(getFlag() == null ? "" : getFlag().getFlag());
        request.setEpisodeName(getEpisode() == null ? "" : getEpisode().getName());
        request.setUrlHost(uri.getHost());
        request.setUrlPath(uri.getPath());
        return request;
    }

    private void enrichRequestWithM3u8Evidence(AdDetectionRequest request) {
        if (player() == null || TextUtils.isEmpty(player().getUrl())) return;
        String url = player().getUrl();
        if (!url.contains(".m3u8")) return; // Only parse m3u8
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
        // Show preview dialog
        com.fongmi.android.tv.ui.dialog.AdRulePreviewDialog.create(result).show(this, confirmedResult -> {
            UserAdRule rule = UserAdRule.fromAiResult(confirmedResult, request.getSiteKey());
            com.fongmi.android.tv.api.config.UserAdRuleStore.add(rule);
            Notify.show(R.string.ad_feedback_saved);
        });
    }

    private static class TmdbMovedView {
        private final View view;
        private final ViewGroup parent;
        private final ViewGroup.LayoutParams layoutParams;
        private final int index;

        private TmdbMovedView(View view) {
            this.view = view;
            this.parent = (ViewGroup) view.getParent();
            this.layoutParams = view.getLayoutParams();
            this.index = parent.indexOfChild(view);
        }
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
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(44)));

            TextView title = createAudioSheetText("", 14, false);
            title.setGravity(Gravity.CENTER_VERTICAL);
            title.setSingleLine(true);
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setBackground(null);
            row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

            ImageView remove = createAudioSheetInlineIconButton(R.drawable.ic_action_delete, () -> {
            });
            row.addView(remove, new LinearLayout.LayoutParams(ResUtil.dp2px(36), ResUtil.dp2px(36)));
            return new Holder(row, title, remove);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            if (items.isEmpty()) {
                holder.title.setText(getString(R.string.player_audio_playlist_empty));
                holder.title.setTextColor(0x99FFFFFF);
                holder.remove.setVisibility(View.GONE);
                holder.row.setBackground(null);
                holder.row.setOnClickListener(null);
                holder.row.setOnLongClickListener(null);
                return;
            }
            Episode item = items.get(position);
            boolean active = position == selected || TextUtils.equals(audioQueueEpisodeKey(item), Objects.toString(mPlaybackEpisodeKey, ""));
            holder.title.setText((position + 1) + ". " + getAudioQueueDisplayName(item, active));
            holder.title.setTextColor(active ? SHEET_TEXT_PRIMARY : SHEET_TEXT_SECONDARY);
            holder.remove.setVisibility(View.VISIBLE);
            holder.remove.setOnClickListener(v -> removeAudioQueueEpisode(item));
            holder.row.setBackground(audioSheetItemBackground(active));
            holder.row.setOnClickListener(v -> playAudioQueueEpisode(item));
            holder.row.setOnLongClickListener(v -> {
                removeAudioQueueEpisode(item);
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

@Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("audioMiniMode", mAudioMiniMode);
        if (mPendingKaraokeResult == null) return;
        outState.putSerializable(STATE_KARAOKE_RESULT, mPendingKaraokeResult);
        outState.putInt(STATE_KARAOKE_RESULT_ACTION, mKaraokeResultAction);
        SpiderDebug.log("karaoke-result", "save action=%d dialog=%s changing=%s", mKaraokeResultAction, mKaraokeResultDialog != null && mKaraokeResultDialog.isShowing(), isChangingConfigurations());
    }

@SuppressWarnings("deprecation")
    private void restoreKaraokeResultDialog(Bundle state) {
        KaraokeResult result = null;
        int action = KARAOKE_RESULT_ACTION_NONE;
        if (state != null) {
            Object saved = state.getSerializable(STATE_KARAOKE_RESULT);
            if (saved instanceof KaraokeResult value) result = value;
            action = state.getInt(STATE_KARAOKE_RESULT_ACTION, KARAOKE_RESULT_ACTION_NONE);
        }
        if (result == null && mViewModel != null) {
            result = mViewModel.getKaraokeResult();
            action = mViewModel.getKaraokeResultAction();
        }
        if (result == null) return;
        mPendingKaraokeResult = result;
        mKaraokeResultAction = action;
        mKaraokeResultShown = true;
        KaraokeResult restored = result;
        int restoredAction = action;
        SpiderDebug.log("karaoke-result", "restore action=%d bundle=%s", action, state != null);
        mBinding.getRoot().post(() -> showKaraokeResultDialog(restored, restoredAction));
    }

private void ensureImmersiveAudioControllers() {
        if (!PlayerSetting.isImmersiveAudioMode() || mLyrics != null || mBinding == null) return;
        mLyrics = new LyricsController(mBinding.lyrics);
        mLyrics.setSecondaryView(mBinding.audioLyrics);
        mLyrics.setListener((result, lines) -> {
            if (service() != null) service().setDesktopLyricsSnapshot(result, lines);
        });
        mKaraoke = new KaraokeController();
        mKaraoke.setListener((status, track, sample, snapshot) -> {
            boolean playing = service() != null && player().isPlaying();
            if (mBinding.karaoke != null) mBinding.karaoke.setPlaying(playing);
            mBinding.audioKaraoke.setPlaying(playing);
            if (mBinding.karaoke != null) mBinding.karaoke.setState(status, track, sample, snapshot);
            mBinding.audioKaraoke.setState(status, track, sample, snapshot);
            syncKaraokeStageVisibility();
        });
    }

private boolean shouldUseImmersiveAudio() {
        return PlayerSetting.isImmersiveAudioMode() && (isAudioOnly() || isMusicLike());
    }

private void setupAudioStageOverlay() {
        ViewGroup parent = (ViewGroup) mBinding.audioStage.getParent();
        if (parent != null) parent.removeView(mBinding.audioStage);
        RelativeLayout.LayoutParams params = new RelativeLayout.LayoutParams(RelativeLayout.LayoutParams.MATCH_PARENT, RelativeLayout.LayoutParams.MATCH_PARENT);
        params.addRule(RelativeLayout.ALIGN_PARENT_TOP);
        params.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        ((ViewGroup) mBinding.getRoot()).addView(mBinding.audioStage, params);
        mBinding.audioStage.bringToFront();
    }

private void configureAudioLandscapeActions() {
        if (mBinding == null || !ResUtil.isLand(this)) return;
        if (mBinding.audioTransport instanceof ViewGroup transport) {
            for (int i = 0; i < transport.getChildCount(); i++) {
                View child = transport.getChildAt(i);
                if (!(child instanceof ViewGroup group)) continue;
                for (int j = 0; j < group.getChildCount(); j++) {
                    View item = group.getChildAt(j);
                    if (item instanceof TextView) item.setVisibility(View.GONE);
                    else if (item instanceof ImageView) {
                        ViewGroup.LayoutParams params = item.getLayoutParams();
                        params.width = ResUtil.dp2px(40);
                        params.height = ResUtil.dp2px(40);
                        item.setLayoutParams(params);
                    }
                }
            }
        }
        normalizeLandscapeAudioAction(mBinding.audioLyricsAction);
        normalizeLandscapeAudioAction(mBinding.audioKaraokeAction);
        normalizeLandscapeAudioAction(mBinding.audioMoreAction);
    }

private void normalizeLandscapeAudioAction(TextView view) {
        if (view == null) return;
        view.setText("");
        view.setGravity(Gravity.CENTER);
        view.setCompoundDrawablePadding(0);
        view.setPadding(ResUtil.dp2px(8), ResUtil.dp2px(8), ResUtil.dp2px(8), ResUtil.dp2px(8));
    }

private void applyStatusBarSpacer() {
        if (mBinding == null) return;
        ViewGroup.LayoutParams lp = mBinding.statusBar.getLayoutParams();
        int height = mAudioStageVisible ? 0 : mStatusBarInset;
        if (lp.height == height) return;
        lp.height = height;
        mBinding.statusBar.setLayoutParams(lp);
    }

private void applyAudioStageInsets() {
        if (mBinding == null) return;
        mBinding.audioStage.setPaddingRelative(mBinding.audioStage.getPaddingStart(), ResUtil.dp2px(18) + mStatusBarInset, mBinding.audioStage.getPaddingEnd(), ResUtil.dp2px(14) + mEpisodeBottomInset);
        applyAudioBackgroundActionInsets();
    }

private void applyAudioBackgroundActionInsets() {
        ViewGroup.LayoutParams raw = mBinding.audioBackgroundAction.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams params)) return;
        int top = -mBinding.audioStage.getPaddingTop();
        int end = -mBinding.audioStage.getPaddingEnd() - ResUtil.dp2px(4);
        if (params.topMargin == top && params.getMarginEnd() == end) return;
        params.topMargin = top;
        params.setMarginEnd(end);
        mBinding.audioBackgroundAction.setLayoutParams(params);
    }

@Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (mAudioStageVisible && isSystemNavigationTouch(event)) return false;
        if (dispatchAudioStageTouch(event)) return true;
        return super.dispatchTouchEvent(event);
    }

private boolean dispatchAudioStageTouch(MotionEvent event) {
        if (!mAudioStageVisible || mBinding == null || event == null) return false;
        if (!isPointInside(mBinding.audioStage, event)) return false;
        if (isAudioStageInteractiveTouch(event)) return false;
        return true;
    }

private boolean isAudioStageInteractiveTouch(MotionEvent event) {
        return mBinding.audioLyrics.isAudioStageTouchPoint(event.getRawX(), event.getRawY())
                || isPointInside(mBinding.audioSeek, event)
                || isPointInside(mBinding.audioRepeatAction, event)
                || isPointInside(mBinding.audioPrev, event)
                || isPointInside(mBinding.audioPlay, event)
                || isPointInside(mBinding.audioNext, event)
                || isPointInside(mBinding.audioQueueAction, event)
                || isPointInside(mBinding.audioLyricsAction, event)
                || isPointInside(mBinding.audioKaraokeAction, event)
                || isPointInside(mBinding.audioMoreAction, event)
                || isPointInside(mBinding.audioCastAction, event)
                || isPointInside(mBinding.audioKeepAction, event)
                || isPointInside(mBinding.audioSettingAction, event)
                || isPointInside(mBinding.audioTrackAction, event)
                || isPointInside(mBinding.audioSubtitleAction, event)
                || isPointInside(mBinding.audioInfoAction, event)
                || isPointInside(mBinding.audioBackgroundAction, event);
    }

private boolean isSystemNavigationTouch(MotionEvent event) {
        if (mNavigationRightInset <= 0 && mEpisodeBottomInset <= 0) return false;
        Rect rect = new Rect();
        if (!mBinding.getRoot().getGlobalVisibleRect(rect)) return false;
        return (mNavigationRightInset > 0 && event.getRawX() >= rect.right - mNavigationRightInset)
                || (mEpisodeBottomInset > 0 && event.getRawY() >= rect.bottom - mEpisodeBottomInset);
    }

private boolean isPointInside(View view, MotionEvent event) {
        if (view == null || view.getVisibility() != View.VISIBLE) return false;
        Rect rect = new Rect();
        return view.getGlobalVisibleRect(rect) && rect.contains((int) event.getRawX(), (int) event.getRawY());
    }

private boolean consumePendingPlaybackResult() {
        boolean consumed = false;
        Vod detail = mPendingDetailVod;
        if (detail != null) {
            mPendingDetailVod = null;
            setDetail(detail);
            consumed = true;
        }
        Result result = mPendingPlayerResult;
        if (result != null) {
            mPendingPlayerResult = null;
            if (player().isEmpty()) setPlayer(result);
            consumed = true;
        }
        if (consumed && !player().isEmpty()) {
            refreshLyrics();
            syncKaraokePosition();
        }
        return consumed;
    }

private AudioPlaybackResolver.Resolved takeImmersiveAudioLaunch() {
        String cacheKey = Objects.toString(getIntent().getStringExtra(EXTRA_IMMERSIVE_AUDIO_CACHE_KEY), "");
        return TextUtils.isEmpty(cacheKey) ? null : IMMERSIVE_AUDIO_LAUNCHES.remove(cacheKey);
    }

    private boolean hasPendingImmersiveAudioLaunch() {
        String cacheKey = Objects.toString(getIntent().getStringExtra(EXTRA_IMMERSIVE_AUDIO_CACHE_KEY), "");
        return !TextUtils.isEmpty(cacheKey) && IMMERSIVE_AUDIO_LAUNCHES.containsKey(cacheKey);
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
        mImmersiveAudioResolved = resolved;
        Vod vod = resolved.getVod();
        Result result = resolved.getResult();
        Episode episode = resolved.getEpisode();
        String pic = result.hasArtwork() ? result.getArtwork() : vod.getPic();
        getIntent().putExtra("key", resolved.getSiteKey());
        getIntent().putExtra("id", resolved.getVodId());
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
        scrollToPosition(mBinding.flag, mFlagAdapter.getPosition());
        setEpisodeAdapter(flag.getEpisodes());
        scrollEpisodeToSelected();
        setQualityVisible(false);
        mBinding.control.title.setText(getPlaybackControlTitle(episode));
        mBinding.control.title.setSelected(true);
    }

private void updateEpisodeSpan(List<Episode> items) {
        int span = getEpisodeSpan(items);
        if (span == mEpisodeSpanCount) return;
        mEpisodeSpanCount = span;
        mBinding.episode.setLayoutManager(new GridLayoutManager(this, mEpisodeSpanCount));
        if (mEpisodeDecoration != null) mBinding.episode.removeItemDecoration(mEpisodeDecoration);
        mBinding.episode.addItemDecoration(mEpisodeDecoration = new SpaceItemDecoration(mEpisodeSpanCount, 8));
    }

private boolean onLyricsSearch() {
        if (!isLyricsSearchAvailable()) return false;
        showLyricsSearchSheet(getLyricsSearchKeyword(), getLyricsSearchSuggestions());
        return true;
    }

private void showLyricsSearchSheet(String keyword, List<String> suggestions) {
        int searchSeqAtOpen = mLyricsSearchSeq;
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        root.addView(createAudioSheetTitle(getString(R.string.player_lyrics_reload)), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(34)));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextInputLayout layout = new TextInputLayout(this);
        styleAudioSheetInput(layout, getString(R.string.player_lyrics_keyword));
        TextInputEditText input = new TextInputEditText(layout.getContext());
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
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(ResUtil.dp2px(50), ResUtil.dp2px(50));
        searchParams.leftMargin = ResUtil.dp2px(10);
        row.addView(createAudioSheetIconButton(R.drawable.ic_action_search, () -> submitLyricsSearchSheet(dialog, input)), searchParams);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputParams.topMargin = ResUtil.dp2px(12);
        root.addView(row, inputParams);
        addLyricsSearchSuggestions(root, input, suggestions);

        dialog.setContentView(root);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            submitLyricsSearchSheet(dialog, input);
            return true;
        });
        showCompactPlaybackSheet(dialog);
        String autoKeyword = firstLyricsSearchSuggestion(suggestions);
        input.post(() -> {
            if (!dialog.isShowing() || mLyricsSearchSeq != searchSeqAtOpen) return;
            String current = input.getText() == null ? "" : input.getText().toString();
            if (!TextUtils.isEmpty(autoKeyword) && (TextUtils.isEmpty(current) || TextUtils.equals(current, keyword))) {
                input.setText(autoKeyword);
                if (input.getText() != null) input.setSelection(input.getText().length());
                Util.hideKeyboard(input);
                SpiderDebug.log("lyrics-ui", "mobile auto search suggestion=%s", autoKeyword);
                searchLyrics(autoKeyword);
            } else {
                Util.showKeyboard(input);
            }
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

private void addLyricsSearchSuggestions(LinearLayout root, TextInputEditText input, List<String> suggestions) {
        if (suggestions == null || suggestions.isEmpty()) return;
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOverScrollMode(HorizontalScrollView.OVER_SCROLL_NEVER);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int count = Math.min(8, suggestions.size());
        for (int i = 0; i < count; i++) {
            String text = suggestions.get(i);
            if (TextUtils.isEmpty(text)) continue;
            TextView chip = createLyricsSearchSuggestionChip(input, text);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(32));
            if (row.getChildCount() > 0) params.leftMargin = ResUtil.dp2px(6);
            row.addView(chip, params);
        }
        if (row.getChildCount() == 0) return;
        scroll.addView(row, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ResUtil.dp2px(32)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(32));
        params.topMargin = ResUtil.dp2px(8);
        root.addView(scroll, params);
    }

private TextView createLyricsSearchSuggestionChip(TextInputEditText input, String text) {
        TextView chip = createAudioSheetText(text, 13, false);
        chip.setGravity(Gravity.CENTER);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setPadding(ResUtil.dp2px(10), 0, ResUtil.dp2px(10), 0);
        chip.setTextColor(SHEET_TEXT_SECONDARY);
        chip.setBackground(roundRect(SHEET_CONTROL_BG_SUBTLE, SHEET_BUTTON_RADIUS_DP, 1, SHEET_CONTROL_STROKE));
        chip.setOnClickListener(v -> {
            input.setText(text);
            if (input.getText() != null) input.setSelection(input.getText().length());
            input.requestFocus();
            Util.showKeyboard(input);
        });
        return chip;
    }

private void submitLyricsSearchSheet(BottomSheetDialog dialog, TextInputEditText input) {
        String keyword = input.getText() == null ? "" : input.getText().toString().trim();
        if (TextUtils.isEmpty(keyword)) {
            input.setError(getString(R.string.player_lyrics_keyword_required));
            return;
        }
        Util.hideKeyboard(input);
        dialog.dismiss();
        searchLyrics(keyword);
    }

private void onAudioLyricsSeek(long positionMs) {
        if (service() == null || player().isEmpty()) return;
        long duration = player().getDuration();
        long target = duration > 0 ? Math.min(Math.max(0, positionMs), Math.max(0, duration - 500)) : Math.max(0, positionMs);
        player().seekTo(target);
        if (mHistory != null) mHistory.setPosition(target);
        if (mLyrics != null) mLyrics.update(target);
    }

private void finishVideoPlaybackNow() {
        markPlaybackExiting();
        saveHistory(true);
        finishPlayback();
    }

private boolean hasAdjacentEpisode(int offset) {
        Flag flag = getFlag();
        List<Episode> items = mAudioStageVisible ? mEpisodeAdapter.getItems() : flag == null ? mEpisodeAdapter.getItems() : flag.getEpisodes();
        if (items.isEmpty()) return false;
        int position = getSelectedEpisodePosition(items) + offset;
        return position >= 0 && position < items.size();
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
        BottomSheetDialog dialog = createAudioSheet();
        LinearLayout root = createAudioSheetRoot();
        int tab = selectedTab == AUDIO_QUEUE_TAB_SEARCH ? AUDIO_QUEUE_TAB_SEARCH : AUDIO_QUEUE_TAB_CURRENT;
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
        showCompactPlaybackSheet(dialog);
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

private View createAudioPlaylistHeader(BottomSheetDialog dialog) {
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

private View createAudioQueueSearchHeader(BottomSheetDialog dialog) {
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
            SpiderDebug.log("hiker", "音频面板线路候选 ui=mobile site=%s 总数=%d 名称=%s", getKey(), lines.size(), flagNames(lines));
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
        restoreLearnedAudioQueueMetadata(items);
        int selected = getSelectedEpisodePosition(items);
        mAudioQueueAdapter.setItems(items, selected);
        if (mAudioQueueList != null && selected >= 0) {
            mAudioQueueList.post(() -> mAudioQueueList.scrollToPosition(selected));
        }
    }

private void restoreLearnedAudioQueueMetadata(List<Episode> items) {
        if (items == null) return;
        for (Episode item : items) {
            AudioPlaylistStore.Metadata metadata = AudioPlaylistStore.getMetadata(item.getUrl());
            if (metadata == null || TextUtils.isEmpty(metadata.title)) continue;
            String key = audioQueueEpisodeKey(item);
            mAudioQueueTitles.put(key, metadata.title);
            if (!TextUtils.isEmpty(metadata.artist)) mAudioQueueArtists.put(key, metadata.artist);
        }
    }

private void playAudioQueueEpisode(Episode item) {
        if (item == null) return;
        mAudioPlaylistCurrentIndex = findAudioPlaylistIndex(item.getUrl());
        if (mAudioQueueDialog != null) mAudioQueueDialog.dismiss();
        onItemClick(item);
    }

private int findAudioPlaylistIndex(String url) {
        AudioPlaylistStore.Playlist playlist = AudioPlaylistStore.active();
        if (playlist == null || playlist.items == null) return -1;
        for (int i = 0; i < playlist.items.size(); i++) {
            AudioPlaylistStore.Entry entry = playlist.items.get(i);
            if (entry != null && TextUtils.equals(entry.url, url)) return i;
        }
        return -1;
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
        String songTitle = getAudioQueueSongTitle(vod.getName(), sourceEpisode.getName());
        mAudioQueueTitles.put(key, songTitle);
        mAudioQueuePics.put(key, vod.getPic());
        mAudioQueueLyrics.put(key, getTimedLyrics(vod.getContent()));
        String artist = TextUtils.isEmpty(vod.getActor()) ? getArtistFromEpisode(songTitle, sourceEpisode.getName()) : vod.getActor();
        if (!TextUtils.isEmpty(artist)) mAudioQueueArtists.put(key, artist);
        AudioPlaylistStore.Entry entry = new AudioPlaylistStore.Entry();
        entry.name = episode.getName();
        entry.url = episode.getUrl();
        entry.playFlag = source.getFlag();
        entry.title = songTitle;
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
        String title = entry.title;
        if (TextUtils.isEmpty(title) || mHistory != null && TextUtils.equals(title, mHistory.getVodName())) title = getAudioQueueSongTitle(title, entry.name);
        mAudioQueueTitles.put(key, title);
        mAudioQueuePics.put(key, entry.pic);
        mAudioQueueLyrics.put(key, entry.lyrics);
        if (!TextUtils.isEmpty(entry.artist)) mAudioQueueArtists.put(key, entry.artist);
    }

private String getAudioQueueSongTitle(String collection, String episode) {
        String title = Objects.toString(episode, "").trim();
        String parent = Objects.toString(collection, "").trim();
        if (title.isEmpty() || title.matches("\\d+")) return parent;
        for (String separator : new String[]{" - ", " – ", " — "}) {
            if (!parent.isEmpty() && title.startsWith(parent + separator)) return title.substring(parent.length() + separator.length()).trim();
        }
        return title;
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
        if (canMinimizeAudio()) addAudioMoreItem(items, actions, getString(R.string.audio_mini_minimize), this::minimizeAudioPlayer);
        addAudioMoreItem(items, actions, getString(R.string.keep), this::onKeep);
        addAudioMoreItem(items, actions, getString(R.string.nav_setting), this::onSetting);
        addAudioMoreItem(items, actions, getString(R.string.player_audio_background), this::showAudioBackgroundPanel);
        if (service() != null && !player().isEmpty()) addAudioMoreItem(items, actions, getString(R.string.player_osd), this::onInfo);
        if (service() != null && player().haveTrack(C.TRACK_TYPE_AUDIO)) addAudioMoreItem(items, actions, getString(R.string.play_track_audio), () -> onTrack(C.TRACK_TYPE_AUDIO));
        addAudioMoreItem(items, actions, getString(R.string.play_cast), this::onCast);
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
        SpiderDebug.log("hiker", "音频面板取懒加载线路 ui=mobile site=%s flag=%s", key, name);
        com.fongmi.android.tv.plugin.hiker.HikerLazyFlag.fetch(key, vodId, flag, (target, episodes, error) -> {
            if (isFinishing() || isDestroyed()) return;
            if (episodes == null || episodes.isEmpty()) {
                SpiderDebug.log("hiker", "音频面板懒加载线路失败 ui=mobile site=%s flag=%s err=%s", key, name, error);
                Notify.show("这条线路没有取到剧集");
                return;
            }
            List<Episode> mine = target.getEpisodes();
            if (mine == null) {
                SpiderDebug.log("hiker", "音频面板懒加载线路无处回填 ui=mobile site=%s flag=%s", key, name);
                return;
            }
            mine.clear();
            mine.addAll(episodes);
            SpiderDebug.log("hiker", "音频面板懒加载线路取回 ui=mobile site=%s flag=%s 集数=%d", key, name, mine.size());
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
        // 还开着的歌单弹层里仍是上一条线路的条目（列表点一下也不会变）。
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

    private boolean canMinimizeAudio() {
        return mAudioStageVisible && !isFinishing() && !isPlaybackExiting() && service() != null
                && !player().isReleased() && !player().isEmpty() && isOwner();
    }

    private void minimizeAudioPlayer() {
        if (!canMinimizeAudio()) return;
        mAudioMiniMode = true;
        setAudioOnly(true);
        stopAudioCoverRotation();
        saveHistory();
        AudioMiniSession.INSTANCE.show(this);
        showLastBrowser();
    }

    @Override
    public AudioMiniSession.Track miniTrack() {
        if (!mAudioMiniMode || !canMinimizeAudio() || mEpisodeAdapter == null) return null;
        String title = getAudioStageTitle();
        String artwork = TextUtils.isEmpty(mArtworkRequestUrl) ? getPic() : mArtworkRequestUrl;
        return new AudioMiniSession.Track(title, getAudioStageArtist(title), artwork,
                player().isPlaying(), hasAdjacentEpisode(-1), hasAdjacentEpisode(1));
    }

    @Override
    public void miniToggle() {
        if (controller() != null) checkPlay();
    }

    @Override
    public void miniPrevious() {
        service().dispatchPrev();
    }

    @Override
    public void miniNext() {
        service().dispatchNext();
    }

    @Override
    public void miniClose() {
        AudioMiniSession.INSTANCE.clear(this);
        mAudioMiniMode = false;
        mViewModel.stopSearch();
        saveHistory(true);
        finishPlayback();
    }

    @Override
    public void miniExpand(Activity host) {
        if (miniTrack() == null) return;
        mAudioMiniExpanding = true;
        Intent intent = new Intent(host, VideoActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        Bundle extras = getIntent().getExtras();
        if (extras != null) intent.putExtras(extras);
        host.startActivity(intent);
    }

    @Override
    protected boolean closeOnNewPlaybackBinding() {
        if (!mAudioMiniMode) return super.closeOnNewPlaybackBinding();
        saveHistory(true);
        mViewModel.stopSearch();
        invalidateVodRequests();
        markPlaybackExiting();
        AudioMiniSession.INSTANCE.clear(this);
        mAudioMiniMode = false;
        return true;
    }

    private void updateAudioMiniPlayer() {
        if (service() != null && isOwner() && com.fongmi.android.tv.ui.audio.AudioMiniPlayer.isActive()) {
            com.fongmi.android.tv.ui.audio.AudioMiniPlayer.deactivateForFull(service());
        }
        AudioMiniSession.INSTANCE.changed(this);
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
        return Math.floorMod(mixAudioBackgroundSeed((seed == 0 ? 0x5A17B3 : seed)), 360);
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

private TextView createAudioMoreItem(BottomSheetDialog dialog, String label, Runnable action) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setTextSize(16);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setSingleLine(true);
        view.setPadding(ResUtil.dp2px(6), 0, ResUtil.dp2px(6), 0);
        view.setBackground(audioSheetItemBackground(false));
        view.setOnClickListener(v -> {
            dialog.dismiss();
            action.run();
        });
        return view;
    }

private LinearLayout.LayoutParams audioMoreItemParams(boolean first) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ResUtil.dp2px(44));
        params.topMargin = ResUtil.dp2px(first ? 8 : 2);
        return params;
    }


private boolean isKaraokeActionAvailable() {
        return service() != null && (isAudioOnly() || isMusicLike());
    }

private boolean onChooseLong() {
        onChoose();
        return true;
    }

private long getPlayerSwitchPosition() {
        long position = Math.max(0, player().getPosition());
        long history = mHistory == null ? 0 : Math.max(0, mHistory.getPosition());
        if (mAudioStageVisible && position < 2000 && history > 5000) {
            SpiderDebug.log("video-flow", "switch player recover transient position current=%d history=%d", position, history);
            return history;
        }
        return position;
    }

private boolean isCurrentArtworkRequest(String url, String owner) {
        return TextUtils.equals(mArtworkRequestUrl, url) && TextUtils.equals(mArtworkRequestOwner, owner);
    }

private void restoreFlagSelectionWithoutPlayback() {
        mFlagAdapter.setSelected(resolveHistoryPlaybackFlag(mFlagAdapter.getItems()));
        Flag flag = getFlag();
        if (flag == null) return;
        syncSelectedEpisode(flag);
        setEpisodeAdapter(flag.getEpisodes());
        scrollEpisodeToSelected();
        setQualityVisible(false);
        if (mHistory.isRevSort()) reverseEpisode(true);
    }


@Override
    protected void onPlayerPositionDiscontinuity(Player.PositionInfo oldPosition, Player.PositionInfo newPosition, int reason) {
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION
                && mShortDramaQueue.shouldSuppressLegacyAutoAdvance()) {
            mShortDramaTransitionPositionMs = oldPosition == null
                    ? C.TIME_UNSET : Math.max(0L, oldPosition.positionMs);
            mShortDramaTransitionDurationMs = player() == null
                    ? C.TIME_UNSET : player().getDuration();
        }
        debugPlaybackControl("positionDiscontinuity=" + reason + " old=" + oldPosition.positionMs + " new=" + newPosition.positionMs);
        debugLyricsLoop("positionDiscontinuity=" + reason, true);
        syncLyricsPlaybackState(player().isPlaying());
        syncKaraokePosition();
        if (mKaraoke != null) mKaraoke.update(player(), mLyrics == null ? null : mLyrics.getLines());
    }

private void syncLyricsPlaybackState() {
        if (mLyrics == null || service() == null || player().isEmpty()) return;
        debugLyricsLoop("syncLyricsPlaybackState", false);
        mLyrics.update(player());
    }

    private void syncLyricsPlaybackState(boolean isPlaying) {
        if (mLyrics == null || service() == null || player().isEmpty()) return;
        debugLyricsLoop("syncLyricsPlaybackState=" + isPlaying, false);
        mLyrics.update(player(), isPlaying);
    }

private void checkAudioPlayImg(boolean isPlaying) {
        mBinding.audioPlay.setImageResource(isPlaying ? androidx.media3.ui.R.drawable.exo_icon_pause : androidx.media3.ui.R.drawable.exo_icon_play);
        mBinding.audioKaraoke.setPlaying(isPlaying);
        updateAudioLightEffectAnimation(isPlaying);
        syncAudioCoverRotation();
    }

private void updateAudioLightEffectAnimation(boolean animated) {
        if (!mAudioStageVisible || !PlayerSetting.isAudioBackgroundLightEffect() || mAudioLightEffectAnimated == animated) return;
        mAudioLightEffectAnimated = animated;
        Drawable background = mBinding.audioStage.getBackground();
        if (background instanceof AudioPlayerBackgroundDrawable drawable) drawable.setAnimated(animated);
        else applyAudioBackground();
    }

private void syncKaraokePosition() {
        if (service() == null || player().isEmpty()) return;
        long position = Math.max(0, player().getPosition() + PlayerSetting.getLyricsTimeOffsetMs());
        boolean playing = player().isPlaying();
        debugLyricsLoop("syncKaraokePosition", false);
        if (mBinding.karaoke != null) mBinding.karaoke.syncPosition(position, playing);
        mBinding.audioKaraoke.syncPosition(position, playing);
    }

private boolean playNextAudioPlaylistEntry() {
        AudioPlaylistStore.Playlist playlist = AudioPlaylistStore.active();
        if (playlist == null || playlist.items == null || playlist.items.size() < 2) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("audio-auto-next", "playlist unavailable");
            return false;
        }
        int current = mAudioPlaylistCurrentIndex;
        if (current < 0) current = findAudioPlaylistIndex(getEpisode() == null ? "" : getEpisode().getUrl());
        if (current < 0) current = findAudioPlaylistIndexByMetadata();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("audio-auto-next", "playlist=%s size=%d current=%d", playlist.name, playlist.items.size(), current);
        if (current < 0 || current + 1 >= playlist.items.size()) return false;
        int nextIndex = current + 1;
        AudioPlaylistStore.Entry next = playlist.items.get(nextIndex);
        if (next == null || TextUtils.isEmpty(next.url)) return false;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("audio-auto-next", "play next index=%d name=%s", nextIndex, next.name);
        Episode episode = Episode.create(TextUtils.isEmpty(next.name) ? next.title : next.name, next.url);
        putAudioQueueMetadata(episode, next);
        mAudioPlaylistCurrentIndex = nextIndex;
        playAudioQueueEpisode(episode);
        return true;
    }

private int findAudioPlaylistIndexByMetadata() {
        String track = getCurrentTrackMetadata();
        String title = splitCurrentTrack(track)[0];
        if (TextUtils.isEmpty(track) && TextUtils.isEmpty(title)) return -1;
        AudioPlaylistStore.Playlist playlist = AudioPlaylistStore.active();
        if (playlist == null || playlist.items == null) return -1;
        for (int i = 0; i < playlist.items.size(); i++) {
            AudioPlaylistStore.Entry entry = playlist.items.get(i);
            if (entry == null) continue;
            String name = Objects.toString(entry.name, "");
            String savedTitle = Objects.toString(entry.title, "");
            if (TextUtils.equals(name, track) || TextUtils.equals(savedTitle, title) || name.contains(title)) return i;
        }
        return -1;
    }

private boolean hasNextEpisode() {
        Episode item = getAdjacentEpisode(mHistory != null && mHistory.isRevPlay() ? -1 : 1);
        return item != null && !item.isSelected();
    }

private void finishVideoPlaybackFromSystemBack() {
        mViewModel.stopSearch();
        markPlaybackExiting();
        saveHistory(true);
        stopPlayback();
        if (isTaskRoot()) startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        super.onBackInvoked();
    }

private void dismissKaraokeResultDialogForRecreation() {
        if (!isChangingConfigurations() || mKaraokeResultDialog == null) return;
        mSuppressKaraokeResultAction = true;
        mKaraokeResultDialog.dismiss();
        mSuppressKaraokeResultAction = false;
        mKaraokeResultDialog = null;
        SpiderDebug.log("karaoke-result", "dismiss old window for configuration change");
    }

    private void applyPlaybackOverlay() {
        mBinding.control.getRoot().setBackgroundResource(R.color.transparent);
        if (Setting.isPlaybackOverlayEnabled()) mBinding.control.bottom.setBackground(PlaybackMenuScrim.create(this));
        else mBinding.control.bottom.setBackgroundResource(R.color.transparent);
    }

}
