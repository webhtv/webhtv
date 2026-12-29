package com.fongmi.android.tv.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Effect;
import androidx.media3.common.Format;
import androidx.media3.common.MediaEdition;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Timeline;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.effect.ColorLut;
import androidx.media3.ui.danmaku.DanmakuConfig;
import androidx.media3.ui.danmaku.DanmakuController;
import androidx.media3.mpvplayer.MpvPlayer;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Drm;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.impl.ParseCallback;
import com.fongmi.android.tv.node.NodeRuntime;
import com.fongmi.android.tv.player.codec.CodecCapabilityInspector;
import com.fongmi.android.tv.player.engine.ExoPlayerEngine;
import com.fongmi.android.tv.player.exo.ass.AssInput;
import com.fongmi.android.tv.player.exo.ass.ExoAssSession;
import com.fongmi.android.tv.player.exo.subtitle.ExoSubtitleSession;
import com.fongmi.android.tv.player.engine.IjkPlayerEngine;
import com.fongmi.android.tv.player.engine.MpvPlayerEngine;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.player.engine.PlayerCacheState;
import com.fongmi.android.tv.player.engine.PlayerEngine;
import com.fongmi.android.tv.player.engine.SystemPlayerEngine;
import com.fongmi.android.tv.player.audio.PlaybackMediaClock;
import com.fongmi.android.tv.player.audio.PlaybackMediaSessionController;
import com.fongmi.android.tv.player.audio.PlaybackMediaSignalHub;
import com.fongmi.android.tv.player.cache.PlaybackDiskBufferStore;
import com.fongmi.android.tv.player.exo.TrackUtil;
import com.fongmi.android.tv.player.exo.ExoDecoderResourceRecoveryLimiter;
import com.fongmi.android.tv.player.exo.ExoNetworkGuardBufferPolicy;
import com.fongmi.android.tv.player.exo.ExoNetworkGuardController;
import com.fongmi.android.tv.player.exo.ExoNetworkGuardEligibility;
import com.fongmi.android.tv.player.exo.ExoRtspLiveLagController;
import com.fongmi.android.tv.player.exo.ExoRtspLiveLagPolicy;
import com.fongmi.android.tv.player.cenc.CencRegistry;
import com.fongmi.android.tv.player.exo.ExoUtil;
import com.fongmi.android.tv.player.exo.ForwardBufferTrend;
import com.fongmi.android.tv.player.exo.PlaybackAnalyticsListener;
import com.fongmi.android.tv.player.ijk.IjkBufferController;
import com.fongmi.android.tv.player.ijk.IjkBufferPolicy;
import com.fongmi.android.tv.player.ijk.IjkDecodePressureController;
import com.fongmi.android.tv.player.ijk.IjkDecodePressurePolicy;
import com.fongmi.android.tv.player.ijk.IjkFirstFrameWatchdog;
import com.fongmi.android.tv.player.ijk.IjkRealtimeRecoveryController;
import com.fongmi.android.tv.player.ijk.IjkRealtimeRecoveryPolicy;
import com.fongmi.android.tv.player.ijk.IjkRuntimeProfileController;
import com.fongmi.android.tv.player.ijk.IjkRuntimeProfilePolicy;
import com.fongmi.android.tv.player.ijk.IjkRuntimeProfiles;
import com.fongmi.android.tv.player.danmaku.DanmakuUrlPolicy;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuBatcher;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuBuffer;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuMessage;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuMetrics;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuParser;
import com.fongmi.android.tv.player.danmaku.LiveDanmakuWebSocketSession;
import com.fongmi.android.tv.player.danmaku.SpiderDanmakuSession;
import com.fongmi.android.tv.player.lut.DynamicLutEffect;
import com.fongmi.android.tv.player.lut.LutEffectFactory;
import com.fongmi.android.tv.player.lut.LutEligibility;
import com.fongmi.android.tv.player.lut.LutPreset;
import com.fongmi.android.tv.player.lut.LutSetting;
import com.fongmi.android.tv.player.lut.LutStore;
import com.fongmi.android.tv.player.lut.MpvLutShader;
import com.fongmi.android.tv.player.lut.MpvLutShaderFactory;
import com.fongmi.android.tv.player.mpv.MpvAutoController;
import com.fongmi.android.tv.player.mpv.MpvAutoControlPolicy;
import com.fongmi.android.tv.player.mpv.MpvAutoOutputPolicy;
import com.fongmi.android.tv.player.mpv.MpvAutoRenderPolicy;
import com.fongmi.android.tv.player.mpv.MpvBackCacheController;
import com.fongmi.android.tv.player.mpv.MpvBackCachePolicy;
import com.fongmi.android.tv.player.mpv.MpvCacheTargetCoordinator;
import com.fongmi.android.tv.player.mpv.MpvConfigStore;
import com.fongmi.android.tv.player.mpv.MpvForwardCacheController;
import com.fongmi.android.tv.player.mpv.MpvForwardCachePolicy;
import com.fongmi.android.tv.player.mpv.MpvHlsVariantController;
import com.fongmi.android.tv.player.mpv.MpvHlsVariantPolicy;
import com.fongmi.android.tv.player.mpv.MpvPreloadController;
import com.fongmi.android.tv.player.mpv.MpvPreloadPolicy;
import com.fongmi.android.tv.player.mpv.MpvResourcePressureController;
import com.fongmi.android.tv.player.mpv.MpvVulkanFallbackPolicy;
import com.fongmi.android.tv.player.mpv.MpvSoftwareFallbackPolicy;
import com.fongmi.android.tv.player.mpv.MpvResourcePressurePolicy;
import com.fongmi.android.tv.player.mpv.MpvVulkanBackendPolicy;
import com.fongmi.android.tv.player.subtitle.LiveSubtitleTranslation;
import com.fongmi.android.tv.player.subtitle.SubtitleSelection;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.player.subtitle.SubtitleTranslation;
import com.fongmi.android.tv.server.proxy.MultiThreadProxy;
import com.fongmi.android.tv.server.proxy.ProxyPlaybackPolicy;
import com.fongmi.android.tv.server.proxy.ProxyRuntimeConfig;
import com.fongmi.android.tv.server.proxy.ProxyStreamRegistration;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.setting.ExoPerformanceSetting;
import com.fongmi.android.tv.setting.IjkPerformanceSetting;
import com.fongmi.android.tv.setting.MpvPerformanceSetting;
import com.fongmi.android.tv.setting.MultiThreadProxySetting;
import com.fongmi.android.tv.setting.PlaybackExperimentSetting;
import com.fongmi.android.tv.setting.PlaybackLightweightAssessmentSetting;
import com.fongmi.android.tv.setting.PlaybackPerformanceCatalog;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.setting.PlaybackProfileAbSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.SubtitleTranslationSetting;
import com.fongmi.android.tv.subtitle.RealtimeSubtitleController;
import com.fongmi.android.tv.ui.custom.LiveSubtitleOverlay;
import com.fongmi.android.tv.utils.LocalProxyDebug;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SubtitleArchive;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.google.common.net.HttpHeaders;

import is.xyz.mpv.MPVLib;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PlayerManager implements ParseCallback {

    public static final String RELOAD_LUT_WARMUP = "__webhtv_lut_warmup_reload__";
    static final int FALLBACK_NONE = 0;
    static final int FALLBACK_DECODE = 1;
    static final int FALLBACK_PLAYER = 2;
    public static final String RELOAD_PREPARED_REFUSED = "reload-prepared-refused";
    public static final String RELOAD_VOD_QUEUE_REFUSED = "reload-vod-queue-refused";
    private static final String NETWORK_GUARD_DEBUG = "EXO_NETWORK_GUARD";

    private static void logNetworkGuard(String message) {
        if (SpiderDebug.isEnabled()) Log.d(NETWORK_GUARD_DEBUG, message);
    }

    private static final long LOCAL_PROXY_READY_TIMEOUT_MS = 5000;
    private static final long LOCAL_PROXY_RETRY_DELAY_MS = 1000;
    private static final long HARD_DECODE_SWITCH_RETRY_DELAY_MS = 1200;
    private static final long EXO_TUNNELING_RETRY_DELAY_MS = 250;
    private static final long EXO_DECODER_RUNTIME_RETRY_DELAY_MS = 1200;
    private static final long EXO_DECODER_RESOURCE_RECOVERY_DELAY_MS = 500;
    private static final long EXO_DV7_FIRST_FRAME_FALLBACK_DELAY_MS = 1200;
    private static final long MPV_AUTO_OUTPUT_PROBE_INTERVAL_MS = 250;
    private static final int LOCAL_PROXY_MAX_RETRY = 2;
    /** 直播合并源会整段返回空体/400：取不到流时重试本项远比重试换内核有效。 */
    private static final int TRANSIENT_SOURCE_MAX_RETRY = 6;
    /** 点播失败要尽快暴露给换源/换线路径，只给两次短重试，避免死链让用户等十几秒。 */
    private static final int TRANSIENT_SOURCE_VOD_MAX_RETRY = 2;
    private static final long[] TRANSIENT_SOURCE_RETRY_DELAYS_MS = {600, 1200, 2000, 3000, 3000, 3000};
    /**
     * 片尾取不到尾部数据不是播放故障：不少源在末尾那次 m3u8 刷新会返回解析不了的内容，
     * Exo 把它当成解析/解码失败（3003/hf5）而不是播完。已经越过结尾就按「播完」交付，
     * 否则错误链会换核并重建播放器——重建会作废短剧队列并从 0 重播本集，正是
     * 「片尾又回到本集开头」的来源。500ms 只用来兜住时长取整与末帧时间戳误差。
     */
    private static final long TAIL_ERROR_GRACE_MS = 500L;
    // 以内核常量为下标，长度随顺序表推导，避免新增内核时标记表长度漏改。
    private static final int PLAYER_COUNT = PlayerSetting.kernelIndexSize();
    private static final int MPV_AUTO_OUTPUT_PROBE_MAX_ATTEMPTS = 20;
    private static final int LUT_WARMUP_RECOVERED_ERROR_REFRESH_THRESHOLD = 3;
    private static final long DANMAKU_FORCE_RELOAD_DEBOUNCE_MS = 10000;
    private static final long LIVE_DANMAKU_METRICS_INTERVAL_MS = 15000L;
    private static final long PLAYBACK_TELEMETRY_INTERVAL_MS = 5000L;
    private static final long MPV_FRAME_TIMING_LOG_INTERVAL_MS = 5000L;
    private static final long DISK_RANGE_GAP_TOLERANCE_MS = 2000L;
    private static final long BUFFERING_STALL_POLL_INTERVAL_MS = 1000L;
    private static final long LUT_PREVIEW_FRAME_INTERVAL_MS = 16L;
    private static final float[] SPEED_PRESETS = new float[]{0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 5f};
    private static final DecimalFormat SPEED_FORMAT = new DecimalFormat("0.##x");
    private static final Pattern HTTP_STATUS = Pattern.compile("(?i)(?:response code|http status|http error)\\D+(\\d{3})");

    private final Runnable runnable;
    private final Runnable bufferingStallRunnable;
    private final Runnable liveDanmakuMetricsRunnable;
    private final Runnable networkProtectionRunnable;
    private final Runnable playbackTelemetryRunnable;
    private final BufferingStallWatchdog bufferingStallWatchdog =
            new BufferingStallWatchdog();
    private final Runnable mpvVideoOutputRunnable = () -> {
        maybeRecoverMpvVideoOutput(SystemClock.elapsedRealtime());
        scheduleMpvVideoOutputCheck();
    };
    private final com.fongmi.android.tv.player.mpv.MpvVideoOutputRecovery mpvVideoOutputRecovery =
            new com.fongmi.android.tv.player.mpv.MpvVideoOutputRecovery();
    private final Callback callback;
    private final PlaybackMediaSignalHub mediaSignals = new PlaybackMediaSignalHub(8);
    private final PlaybackMediaClock mediaClock = new PlaybackMediaClock(500L);
    private final PlaybackMediaSessionController mediaSession =
            new PlaybackMediaSessionController(mediaSignals, mediaClock);
    private final TimeshiftPlayback timeshift;
    private final DynamicLutEffect dynamicLutEffect;
    private final AudioManager.OnAudioFocusChangeListener audioFocusChangeListener;
    private final BroadcastReceiver noisyReceiver;
    private final PlaybackBufferingTracker playbackBufferingTracker;
    private final PlaybackTrace playbackTrace;
    private volatile java.util.concurrent.CopyOnWriteArraySet<Runnable> playbackTraceListeners;
    private Set<File> retainedSubtitles = new HashSet<>();
    private final CopyOnWriteArrayList<Runnable> translationListeners = new CopyOnWriteArrayList<>();
    private final LiveSubtitleOverlay liveSubtitleOverlay = new LiveSubtitleOverlay();
    private final SubtitleTranslation subtitleTranslation = new SubtitleTranslation();
    private final LiveSubtitleTranslation liveSubtitleTranslation = new LiveSubtitleTranslation();
    @Nullable private volatile TranslationSession translationSession;
    @Nullable private SubtitleTranslation.TranslatedTrack lastTranslatedSubtitle;
    private PlaySpec subtitleOwner;
    private volatile boolean playbackStopped;
    private long preparedItemGeneration;
    private SubtitleReload subtitleReload;
    private Track pendingSecondarySubtitle;
    private boolean skipPersistedTextTrackRestore;
    private long subtitleSelectionRevision;
    private long secondarySubtitleRevision;
    private final PlaybackAutoContextStore playbackAutoContextStore;
    private final PlaybackTelemetryCoordinator playbackTelemetryCoordinator;
    private final PlaybackProfileAbCoordinator playbackProfileAbCoordinator;
    private final PlaybackProfileAbCoordinator
            playbackLightweightAssessmentCoordinator;
    private final PlaybackMediaFactsCoordinator playbackMediaFactsCoordinator;
    private final ExoDecoderResourceRecoveryLimiter
            exoDecoderResourceRecoveryLimiter;
    private final ExoNetworkGuardController networkProtectionController;
    private final ExoRtspLiveLagController rtspLiveLagController;
    private final MpvAutoController mpvAutoController;
    private final MpvForwardCacheController mpvForwardCacheController;
    private final MpvBackCacheController mpvBackCacheController;
    private final MpvCacheTargetCoordinator mpvCacheTargetCoordinator;
    private final MpvHlsVariantController mpvHlsVariantController;
    private final MpvResourcePressureController mpvResourcePressureController;
    private final MpvPreloadController mpvPreloadController;
    private final PlaybackMemoryCoordinator.Registration mpvResourceMemoryRegistration;
    private final PlaybackMemoryCoordinator.Registration ijkBufferMemoryRegistration;
    private final PlaybackSystemConditionCoordinator.Registration mpvResourceSystemRegistration;
    private final PlaybackExperimentCoordinator playbackExperimentCoordinator;
    private final PlaybackExperimentCoordinator.Registration playbackExperimentRegistration;
    private final IjkBufferController ijkBufferController;
    private final IjkDecodePressureController ijkDecodePressureController;
    private final IjkRealtimeRecoveryController ijkRealtimeRecoveryController;
    private final IjkRuntimeProfileController ijkRuntimeProfileController;
    private final IjkFirstFrameWatchdog ijkFirstFrameWatchdog;
    private final ForwardBufferTrend networkProtectionTrend;
    private final LiveDanmakuBatcher liveDanmakuBatcher;
    private final LiveDanmakuBuffer liveDanmakuBuffer;
    private final LiveDanmakuMetrics liveDanmakuMetrics;
    private final SpeedToggleState speedToggleState;
    private final ExoSpeedRestoreState exoSpeedRestoreState;
    private final CopyOnWriteArrayList<LongConsumer> danmakuTimeOffsetListeners = new CopyOnWriteArrayList<>();
    private final BiConsumer<String, Typeface> danmakuFontTypefaceListener = this::onDanmakuTypefaceLoaded;
    private DanmakuController danmakuController;
    private LiveDanmakuWebSocketSession liveDanmakuSession;
    private SpiderDanmakuSession spiderDanmakuSession;
    private PlayerEngine engine;
    private ParseJob parseJob;
    /**
     * 是否有一次解析/嗅探正在进行，以及它是不是 WebView 嗅探。
     *
     * <p>加载圈靠这两个状态决定下方那一行显示什么：直链加载显示网速，
     * 嗅探/解析阶段显示「嗅探中 / 解析中」，否则两种加载在界面上完全一样。
     * 由 {@link #startParseJob} 置位，成功/失败/停止解析时清位。
     */
    private volatile boolean parseActive;
    private volatile boolean parseSniffing;
    private PlaySpec spec;
    private ProxyStreamRegistration multiThreadProxyRegistration;
    private Player player;
    private LongSupplier durationFallback;
    private TrackSelectionParameters realtimeSubtitleTrackSelection;
    private String currentDanmakuUrl;
    private String currentDanmakuKey;
    private String loadingDanmakuKey;
    private volatile long danmakuTimeOffsetMs;
    private long danmakuSourceOwnerSequence;
    private volatile long danmakuSourceOwnerToken;
    private volatile long liveDanmakuOwnerToken;
    private volatile long liveDanmakuOwnerGeneration = -1L;
    private volatile long spiderDanmakuOwnerToken;
    private volatile SpiderDanmakuSession.State spiderDanmakuState = SpiderDanmakuSession.State.STOPPED;
    private volatile String spiderDanmakuStatusMessage = "";
    private String lastLoggedRouteTraceId = PlaybackTrace.NONE;
    private IjkTimelinePublicationKey lastIjkTimelinePublicationKey;
    private IjkBufferController.Decision pendingIjkBufferDecision;
    private IjkDecodePressureController.Decision pendingIjkDecodePressureDecision;
    private IjkRealtimeRecoveryPolicy.Decision pendingIjkRealtimeRecoveryDecision;
    private ExoDecoderResourceRecovery pendingExoDecoderResourceRecovery;
    private PlaybackAutoContext.SessionToken playbackAutoSession = PlaybackAutoContext.SessionToken.none();
    private long playbackTrackSequence;
    private long danmakuLoadStartedAtMs;
    private volatile long liveDanmakuGeneration;
    private volatile boolean liveDanmakuPlaybackActive;
    private long pendingSwitchPositionMs = C.TIME_UNSET;
    private long pendingInitialStartPositionMs = C.TIME_UNSET;
    /**
     * 本次起播请求的历史进度。ijk 起播阶段做 buffer/解码的安全重载时，
     * {@code player.getCurrentPosition()} 还是 0，以前直接拿 0 重开，历史进度就被丢掉、
     * 从片头开始播。这里记一份，重载时若当前位置还在片头附近就沿用它。
     */
    private long mediaStartPositionMs = C.TIME_UNSET;
    /**
     * 宿主从 History 里恢复出来的外挂字幕，等本次起播前注入。
     *
     * <p>不让宿主直接改 spec：spec 在 {@code parse()} 路径里是 PlayerManager 自己
     * 构造的，宿主拿不到。取用一次即清，避免换集时复用上一集的字幕。
     */
    private Sub pendingRestoreSub;
    private float pendingSwitchSpeed = 1f;
    private boolean danmakuLoadInProgress;
    private boolean danmakuForeground = true;
    private boolean pendingSwitchRepeat;
    private boolean pendingSwitchRestore;
    private boolean audioFocusHeld;
    private boolean noisyReceiverRegistered;
    private boolean resumeOnAudioFocusGain;
    private Object audioFocusRequest;

    private boolean initTrack;
    private boolean videoEffectsActive;
    private boolean videoEffectsDirty;
    private boolean parseHealthRecorded;
    private boolean lutAppliedForItem;
    private boolean lutApplyInProgress;
    private boolean lutPipelineReadyForItem;
    private boolean lutPipelinePrepareInProgress;
    private boolean pendingLutPreview;
    private boolean waitingLutBeforePlay;
    private boolean playWhenReady = true;
    /**
     * 当前这一路片源是否真的渲染出过首帧。
     *
     * <p>首帧必须由播放器自己记账、并且随每次换片源/换内核归零：宿主侧的布尔量会被
     * 「上一路迟到的事件」点亮，靠它收圈就会在黑屏、连总时长都还是 0 的时候把圈收掉。
     * 直播总时长本来就未知，这里不看时长，只看引擎是否回报了首帧。
     */
    private boolean renderedFirstFrameForCurrentItem;
    /**
     * 最近一次首帧渲染回调的时间（elapsedRealtime）。
     *
     * <p>{@link #renderedFirstFrameForCurrentItem} 只回答「这个片源渲染过帧没有」，它对一次
     * seek 是不敏感的：seek 之前渲染过的帧会一直留着 true。于是「位置已到目标 + READY」
     * 又加上一条旧的首帧证据，就会在目标位置的数据还没解码出来时把圈收掉——画面定在旧帧上，
     * 而屏上没有任何加载提示。这个时间戳用来回答另一个问题：「从某个时刻起，是否真的又
     * 渲染出了新帧」。media3 的渲染器在 seek/flush 之后会重新回调 onRenderedFirstFrame
     * （{@code PlaybackAnalyticsListener#onRenderedFirstFrame} 里按 {@code activeSeek} 记录
     * seek 后首帧就是依赖这个行为），所以对 exo 它是一次 seek 的可靠画面证据。
     */
    private long lastRenderedFirstFrameAtMs;
    /**
     * 当前这一路片源从「开始等待首帧」到现在的起点（elapsedRealtime）。
     *
     * <p>与 {@link #renderedFirstFrameForCurrentItem} 一样随换片源/换内核/新播放请求归零。
     * 起播兜底放行必须按这里计时：原来用宿主的绝对时间，一次 replace-media / 重试之后就
     * 已经把「等这一路的时长」算多了，于是在画面还没出来的时候先到点放行——圈提前消失、
     * 黑屏空等，且同一部影片随加载快慢时好时坏。
     */
    private long firstFrameWaitStartedAtMs;
    private long manualEpisodeStartExpiresAt;
    private boolean lutWarmupRecoveryActive;
    private boolean lutWarmupRefreshRequested;
    private boolean lutWarmupReloadPreviewPending;
    private boolean hardDecodeSwitchRetryArmed;
    private boolean softDecodeFallbackAttempted;
    private final MpvSoftwareFallbackPolicy mpvSoftwareFallback = new MpvSoftwareFallbackPolicy();
    private boolean lutAllowed = true;
    private boolean manualPlayerSwitchPending;
    private boolean mpvAutoOutputEvaluated;
    private boolean mpvAutoOutputFrameReady;
    private boolean mpvAutoOutputEvaluationScheduled;
    private boolean mpvAutoOutputProbeGaveUp;
    private boolean mpvExplicitSubtitlePreference;
    private Sub pendingSubtitleApply;
    private boolean pendingSubtitleSelectionIssued;
    private Consumer<Boolean> subtitleApplyListener;
    /** 主线程观察到的最近一次已知总时长；未知或直播时为 0。 */
    private volatile long lastKnownDurationMs;
    private boolean mpvAutoGpuPinnedForSession;
    private boolean mpvAutoVulkanPinnedForItem;
    private boolean mpvAutoVulkanDisabledForItem;
    private boolean mpvVulkanOpenGlFallbackForItem;
    private boolean mpvSurfaceFallbackTried;
    private boolean mpvVulkanFallbackTried;
    private boolean mpvCopyFallbackTried;
    private boolean mpvHlsManagedReload;
    private boolean ijkBufferManagedReload;
    private boolean ijkRuntimeTemporaryFallback;
    private boolean ijkRuntimeManualOverride;
    private boolean pendingIjkRuntimeFallbackReparse;
    private boolean playbackForeground;
    private boolean exoDecoderResourceRecoveryInProgress;
    private int playerType;
    private int retry;
    private int localProxyRetry;
    private int transientSourceRetry;
    /** 本条目已经按「片尾播完」交付过，避免同一处 EOF 误报重复触发切集。 */
    private boolean tailEndedDelivered;
    private int prepareSeq;
    private int lutApplySeq;
    private long parseHealthStartedAt;
    private boolean[] playerFallbackTried;
    private final KernelFallbackState kernelFallbackState = new KernelFallbackState();
    /**
     * 自动回退后实测出过画面的内核，按作品键记录。
     *
     * <p>回退是「这台设备 + 这份流跑不动某个内核」的结论，同一部作品的下一集面对的是同一套
     * 解码器和同一个站源，恢复成原意图只会把同一次失败再演一遍（日志里表现为每集先
     * {@code IJK→EXO} 失败再回退，白等数秒）。所以只有换作品才还原用户的选择。</p>
     */
    private String effectiveKernelKey;
    private int effectiveKernelPlayer = PlayerSetting.NONE;
    private String pendingEffectiveKernelKey;
    private int pendingEffectiveKernelPlayer = PlayerSetting.NONE;
    private int lutWarmupRecoveredErrors;
    private int mpvOutputEvaluationSeq;
    private int mpvAutoOutputProbeAttempts;
    private float userPlaybackSpeed = 1f;
    /** Guards the one speed-change audio rebuild; {@link #rebuildAudioPipeline()} re-applies speed. */
    private boolean speedChangeAudioRebuildInProgress;
    private float networkProtectionSpeed = 1f;
    private float networkProtectionSupportedSpeed = 1f;
    private long networkProtectionMediaBitrate;
    private long lastMpvFrameTimingLogMs;
    private ExoNetworkGuardController.State networkProtectionState = ExoNetworkGuardController.State.NORMAL;
    private ExoNetworkGuardController.ProtectionTier networkProtectionTier = ExoNetworkGuardController.ProtectionTier.NONE;
    private String networkProtectionReason = "waiting";
    private PlaybackExperimentCoordinator.Token networkProtectionExperimentToken;

    public PlayerManager(Callback callback) {
        this.callback = callback;
        PlaybackExperimentSetting.ensureInitialized();
        this.playbackExperimentCoordinator =
                PlaybackExperimentCoordinator.process();
        this.playbackExperimentRegistration =
                playbackExperimentCoordinator.addListener(update ->
                        App.post(() -> onPlaybackExperimentPolicyChanged(update)));
        this.runnable = this::onPlaybackTimeout;
        this.bufferingStallRunnable = this::checkBufferingStall;
        this.liveDanmakuMetricsRunnable = () -> logLiveDanmakuMetrics("periodic", true);
        this.networkProtectionRunnable = this::evaluateNetworkProtection;
        this.playbackTelemetryRunnable = this::publishPlaybackTelemetryTick;
        this.playbackBufferingTracker = new PlaybackBufferingTracker();
        this.playbackTrace = new PlaybackTrace();
        this.playbackAutoContextStore = PlaybackAutoContextStore.process();
        this.playbackTelemetryCoordinator = PlaybackTelemetryCoordinator.process();
        this.playbackProfileAbCoordinator = PlaybackProfileAbCoordinator.process();
        this.playbackLightweightAssessmentCoordinator =
                PlaybackLightweightAssessmentSetting.coordinator();
        this.playbackMediaFactsCoordinator = new PlaybackMediaFactsCoordinator(playbackAutoContextStore);
        this.exoDecoderResourceRecoveryLimiter =
                new ExoDecoderResourceRecoveryLimiter();
        this.networkProtectionController = new ExoNetworkGuardController();
        this.rtspLiveLagController = new ExoRtspLiveLagController();
        this.mpvAutoController = new MpvAutoController();
        this.mpvForwardCacheController = new MpvForwardCacheController();
        this.mpvBackCacheController = new MpvBackCacheController();
        this.mpvCacheTargetCoordinator = new MpvCacheTargetCoordinator();
        this.mpvHlsVariantController = new MpvHlsVariantController();
        this.mpvResourcePressureController = new MpvResourcePressureController();
        this.mpvPreloadController = new MpvPreloadController();
        this.ijkBufferController = new IjkBufferController();
        this.ijkDecodePressureController =
                new IjkDecodePressureController();
        this.ijkRealtimeRecoveryController =
                new IjkRealtimeRecoveryController();
        this.ijkRuntimeProfileController =
                IjkRuntimeProfiles.process().newController();
        this.ijkFirstFrameWatchdog = new IjkFirstFrameWatchdog();
        this.mpvResourceMemoryRegistration = PlaybackMemoryCoordinator.process().addListener(update ->
                App.post(() -> onMpvResourceMemoryUpdate(update)));
        this.ijkBufferMemoryRegistration = PlaybackMemoryCoordinator.process().addListener(update ->
                App.post(() -> onIjkBufferMemoryUpdate(update)));
        this.mpvResourceSystemRegistration = PlaybackSystemConditionCoordinator.process().addListener(update ->
                App.post(() -> onMpvResourceSystemUpdate(update)));
        this.networkProtectionTrend = new ForwardBufferTrend();
        this.liveDanmakuBuffer = new LiveDanmakuBuffer();
        this.liveDanmakuMetrics = new LiveDanmakuMetrics();
        this.liveDanmakuBatcher = new LiveDanmakuBatcher(liveDanmakuBuffer, this::onLiveDanmakuBatch);
        this.speedToggleState = new SpeedToggleState();
        this.exoSpeedRestoreState = new ExoSpeedRestoreState();
        this.dynamicLutEffect = new DynamicLutEffect();
        this.audioFocusChangeListener = this::onNativeAudioFocusChanged;
        this.noisyReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) return;
                onNativeAudioBecomingNoisy();
            }
        };
        // 播放页可能在服务起来之前就定好了本次要用的内核（按剧集记住的选择），
        // 所以这里读会话内核；没有会话时它自然退回设置页的全局默认。
        this.playerType = PlayerSetting.getActivePlayer();
        PlayerSetting.putActivePlayer(this.playerType);
        this.playerFallbackTried = new boolean[PLAYER_COUNT];
        mediaSession.begin(0L);
        this.engine = buildEngine(playerType, PlayerEngine.HARD);
        this.player = engine.getPlayer();
        this.timeshift = new TimeshiftPlayback(this);
        DanmakuSetting.addFontTypefaceListener(danmakuFontTypefaceListener);
    }

    public void release() {
        resetKnownDuration();
        mediaSession.beforeRelease();
        PlayerSetting.clearActivePlayer();
        timeshift.clear();
        stopSubtitlePlayback();
        translationListeners.clear();
        liveSubtitleOverlay.unbind(null);
        var listeners = playbackTraceListeners;
        if (listeners != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) listeners.clear();
            else App.post(listeners::clear);
        }
        mpvVideoOutputRecovery.clear();
        prepareSeq++;
        exoSpeedRestoreState.clear();
        lutApplySeq++;
        prepareTerminalRelease();
        resetNetworkProtectionSession("release");
        clearExoDecoderResourceRecovery(true);
        player.removeListener(listener);
        App.removeCallbacks(runnable);
        cancelBufferingStallWatchdog();
        App.removeCallbacks(networkProtectionRunnable);
        App.removeCallbacks(playbackTelemetryRunnable);
        App.removeCallbacks(mpvVideoOutputRunnable);
        mpvResourceMemoryRegistration.close();
        ijkBufferMemoryRegistration.close();
        mpvResourceSystemRegistration.close();
        playbackExperimentRegistration.close();
        stopNativeAudioSession();
        DanmakuSetting.removeFontTypefaceListener(danmakuFontTypefaceListener);
        clearDanmaku("release");
        danmakuTimeOffsetListeners.clear();
        releaseLiveDanmakuSession();
        releaseSpiderDanmakuSession();
        liveDanmakuBatcher.release();
        App.removeCallbacks(liveDanmakuMetricsRunnable);
        if (danmakuController != null) danmakuController.setListener(null);
        danmakuController = null;
        endPlaybackTelemetrySession("release");
        clearPlaybackAutoContext();
        clearPendingSubtitleApply();
        ijkRuntimeTemporaryFallback = false;
        ijkRuntimeManualOverride = false;
        pendingIjkRuntimeFallbackReparse = false;
        closeMultiThreadProxyRegistration();
        mpvAutoGpuPinnedForSession = false;
        mpvAutoVulkanPinnedForItem = false;
        mpvAutoVulkanDisabledForItem = false;
        if (engine == null) {
            mediaSession.close();
            return;
        }
        engine.release();
        engine = null;
        player = null;
        realtimeSubtitleTrackSelection = null;
        videoEffectsActive = false;
        videoEffectsDirty = false;
        lutAppliedForItem = false;
        lutApplyInProgress = false;
        lutPipelineReadyForItem = false;
        lutPipelinePrepareInProgress = false;
        mediaSession.close();
        pendingLutPreview = false;
        waitingLutBeforePlay = false;
        lutWarmupReloadPreviewPending = false;
        clearLutWarmupRecovery();
        playbackBufferingTracker.reset();
        playbackTrace.clear();
        lastLoggedRouteTraceId = PlaybackTrace.NONE;
    }

    public void prepareTerminalRelease() {
        if (engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) mpv.prepareTerminalRelease();
    }

    private boolean experimentAllowed(PlaybackExperimentPolicy.Action action) {
        return PlaybackExperimentSetting.isAllowed(action);
    }

    private void onPlaybackExperimentPolicyChanged(
            PlaybackExperimentCoordinator.Update update) {
        if (update == null) return;
        invalidatePlaybackProfileAssessments(
                PlaybackProfileAbCoordinator.InvalidationReason
                        .GENERATION_CHANGED);
        PlaybackExperimentPolicy.State policy =
                PlaybackExperimentSetting.getState();
        PlaybackTrace.log(
                "playback-experiment",
                playbackTrace.current(),
                "generation=%d change=%s strategy=%s frameAb=%s profileAb=%s action=invalidate-internal-experiments",
                update.generation(),
                update.change(),
                policy.strategyId(),
                policy.allows(PlaybackExperimentPolicy.Action
                        .EXO_FRAME_SCHEDULING_AB),
                policy.allows(PlaybackExperimentPolicy.Action
                        .SHARED_PROFILE_AB_VALIDATION));
    }

    private void resetLutRuntimeState(String reason, boolean clearEngineEffects) {
        lutApplySeq++;
        if (clearEngineEffects && engine != null && engine.supportsNativeLut()) {
            safeSetNativeLut(null, reason + "_reset");
        } else if (clearEngineEffects && engine != null && videoEffectsActive) {
            try {
                engine.setVideoEffects(Collections.emptyList());
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "clear effects before reset reason=%s", reason);
            } catch (Throwable e) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "clear effects before reset failed reason=%s error=%s", reason, causeChain(e));
            }
        }
        dynamicLutEffect.clear();
        videoEffectsActive = false;
        videoEffectsDirty = false;
        lutAppliedForItem = false;
        lutApplyInProgress = false;
        lutPipelineReadyForItem = false;
        lutPipelinePrepareInProgress = false;
        pendingLutPreview = false;
        waitingLutBeforePlay = false;
        lutWarmupReloadPreviewPending = false;
        clearLutWarmupRecovery();
    }

    public Player getPlayer() {
        return player;
    }

    public TimeshiftPlayback getTimeshift() {
        return timeshift;
    }

    public ExoAssSession getAssSession() {
        return engine instanceof ExoPlayerEngine exo ? exo.getAssSession() : null;
    }

    public ExoSubtitleSession getSubtitleSession() {
        return engine instanceof ExoPlayerEngine exo ? exo.getSubtitleSession() : null;
    }

    public LiveSubtitleOverlay getLiveSubtitleOverlay() {
        return liveSubtitleOverlay;
    }

    public boolean startWholeSubtitleTranslation(SubtitleSource source, String language) {
        if (!isSubtitlePlaybackActive() || !SubtitleTranslation.supports(source) || TextUtils.isEmpty(language)) return false;
        stopSubtitleTranslation();
        TranslationSession session = new TranslationSession(false, false);
        translationSession = session;
        boolean started = subtitleTranslation.start(source, language, source.label(), session::isCurrent,
                new SubtitleTranslation.Callback() {
                    @Override
                    public void onProgress(SubtitleTranslation.Progress progress, @Nullable SubtitleTranslationSetting.Service service) {
                        session.post(PlayerManager.this::notifySubtitleTranslationListeners);
                    }

                    @Override
                    public void onComplete(SubtitleTranslation.TranslatedTrack track) {
                        if (!session.isCurrent()) return;
                        // The engine pins its file only until this worker callback returns.
                        try {
                            SubtitleTranslation.TranslatedTrack copy = archiveTranslation(track);
                            App.post(() -> {
                                if (!session.isCurrent()) {
                                    SubtitleArchive.release(copy.file());
                                    return;
                                }
                                translationSession = null;
                                releaseLastTranslatedSubtitle();
                                lastTranslatedSubtitle = copy;
                                String mime = TextUtils.isEmpty(copy.mimeType()) ? MimeTypes.TEXT_VTT : copy.mimeType();
                                String label = TextUtils.isEmpty(copy.label()) ? copy.file().getName() : copy.label();
                                String lang = copy.language() == null ? "" : copy.language();
                                setSub(Sub.from(label, copy.file().getAbsolutePath(), lang, mime));
                                notifySubtitleTranslationListeners();
                            });
                        } catch (IOException | RuntimeException error) {
                            onError(ResUtil.getString(R.string.error_subtitle_add));
                        }
                    }

                    @Override
                    public void onError(String message) {
                        session.post(() -> {
                            stopSubtitleTranslation();
                            Notify.show(message);
                        });
                    }
                });
        if (!started) translationSession = null;
        notifySubtitleTranslationListeners();
        return started;
    }

    private static SubtitleTranslation.TranslatedTrack archiveTranslation(SubtitleTranslation.TranslatedTrack track) throws IOException {
        if (track == null || track.file() == null || !track.file().isFile()) {
            throw new IOException("Missing translated subtitle");
        }
        File directory = Path.cache("subtitle/translation-player");
        if (Files.isSymbolicLink(directory.getParentFile().toPath()) || Files.isSymbolicLink(directory.toPath())) {
            throw new IOException("Invalid subtitle archive");
        }
        Files.createDirectories(directory.toPath());
        String extension = MimeTypes.TEXT_SSA.equals(track.mimeType()) ? ".ass" : ".vtt";
        File file = new File(directory, UUID.randomUUID() + extension);
        // Pin the unique destination before it becomes visible to concurrent archive pruning.
        SubtitleArchive.retain(file);
        try {
            Files.copy(track.file().toPath(), file.toPath());
            return new SubtitleTranslation.TranslatedTrack(file, track.mimeType(), track.label(), track.language());
        } catch (IOException | RuntimeException error) {
            SubtitleArchive.release(file);
            try { Files.deleteIfExists(file.toPath()); } catch (IOException ignored) { }
            throw error;
        }
    }

    public boolean startLiveSubtitleTranslation(boolean secondary, String language) {
        if (!canLiveTranslateSubtitle(secondary) || TextUtils.isEmpty(language) || player == null) return false;
        stopSubtitleTranslation();
        TranslationSession session = new TranslationSession(true, secondary);
        translationSession = session;
        if (player instanceof MpvPlayer mpv) {
            mpv.observeSubtitleText(secondary, session::accept);
            session.input = mpv.getCurrentSubtitleText(secondary);
        } else if (secondary) {
            ExoSubtitleSession subtitles = getSubtitleSession();
            if (subtitles == null) { stopSubtitleTranslation(); return false; }
            subtitles.setSecondaryCueListener(session::accept);
            session.input = subtitles.getCurrentSecondaryText();
        } else {
            CueGroup cues = player.getCurrentCues();
            session.input = cues == null ? "" : ExoSubtitleSession.extractPlainText(cues.cues);
        }
        boolean started = liveSubtitleTranslation.start(language, session::isCurrent, () -> session.input,
                session::display, () -> session.post(() -> {
                    if (liveSubtitleTranslation.isRunning()) notifySubtitleTranslationListeners();
                    else stopSubtitleTranslation();
                }), message -> session.post(() -> {
                    if (!liveSubtitleTranslation.isRunning()) stopSubtitleTranslation();
                    Notify.show(message);
                }));
        if (!started) stopSubtitleTranslation();
        return started;
    }

    public boolean setLiveSubtitleTranslationLanguage(String language) {
        TranslationSession session = translationSession;
        if (!isLiveSubtitleTranslationRunning() || language == null) return false;
        String trimmed = language.trim();
        if (trimmed.isEmpty()) return false;
        if (!trimmed.equals(liveSubtitleTranslation.getLanguage())) session.revision++;
        return liveSubtitleTranslation.setLanguage(trimmed);
    }

    public void stopSubtitleTranslation() {
        TranslationSession session = translationSession;
        if (session == null) return;
        translationSession = null;
        subtitleTranslation.cancel();
        liveSubtitleTranslation.cancel();
        if (session.live) {
            if (session.player instanceof MpvPlayer mpv) mpv.observeSubtitleText(session.secondary, null);
            else if (session.secondary && session.subtitles != null) session.subtitles.setSecondaryCueListener(null);
        }
        liveSubtitleOverlay.clear();
        notifySubtitleTranslationListeners();
    }

    private void resetSubtitleTranslation() {
        boolean hadResult = lastTranslatedSubtitle != null;
        releaseLastTranslatedSubtitle();
        if (translationSession != null) stopSubtitleTranslation();
        else {
            liveSubtitleOverlay.clear();
            if (hadResult) notifySubtitleTranslationListeners();
        }
    }

    private void releaseLastTranslatedSubtitle() {
        if (lastTranslatedSubtitle != null) SubtitleArchive.release(lastTranslatedSubtitle.file());
        lastTranslatedSubtitle = null;
    }

    public boolean isWholeSubtitleTranslationRunning() {
        TranslationSession session = translationSession;
        return session != null && !session.live && session.isCurrent();
    }

    public boolean isLiveSubtitleTranslationRunning() {
        TranslationSession session = translationSession;
        return session != null && session.live && session.isCurrent() && liveSubtitleTranslation.isRunning();
    }

    public boolean hasActiveSubtitleTranslation() {
        return isWholeSubtitleTranslationRunning() || isLiveSubtitleTranslationRunning();
    }

    public @Nullable SubtitleTranslation.Progress getSubtitleTranslationProgress() {
        return isWholeSubtitleTranslationRunning() ? subtitleTranslation.getProgress() : null;
    }

    public @Nullable SubtitleTranslationSetting.Service getActiveSubtitleTranslationService() {
        if (isWholeSubtitleTranslationRunning()) return subtitleTranslation.getActiveService();
        return isLiveSubtitleTranslationRunning() ? liveSubtitleTranslation.getActiveService() : null;
    }

    public @Nullable String getLiveSubtitleTranslationLanguage() {
        return isLiveSubtitleTranslationRunning() ? liveSubtitleTranslation.getLanguage() : null;
    }

    public @Nullable SubtitleTranslation.TranslatedTrack getLastTranslatedSubtitle() {
        return lastTranslatedSubtitle;
    }

    public boolean canLiveTranslateSubtitle(boolean secondary) {
        if (!isSubtitlePlaybackActive() || engine == null || player == null || !(isExo() || player instanceof MpvPlayer)) return false;
        if (secondary && !supportsSecondarySubtitle()) return false;
        if (secondary && !(player instanceof MpvPlayer) && getSubtitleSession() == null) return false;
        Tracks tracks = getCurrentTracks();
        if (tracks == null) return false;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                Format format = group.getTrackFormat(i);
                String mime = MimeTypes.APPLICATION_MEDIA3_CUES.equals(format.sampleMimeType) ? format.codecs : format.sampleMimeType;
                if (MimeTypes.APPLICATION_PGS.equals(mime) || MimeTypes.APPLICATION_VOBSUB.equals(mime)
                        || MimeTypes.APPLICATION_DVBSUBS.equals(mime)
                        || (mime != null && mime.startsWith("image/"))) continue;
                if (secondary ? isSecondarySubtitleSelected(format) : isPrimarySubtitleSelected(format)) return true;
            }
        }
        return false;
    }

    public void addSubtitleTranslationListener(Runnable listener) {
        if (listener != null) translationListeners.addIfAbsent(listener);
    }

    public void removeSubtitleTranslationListener(Runnable listener) {
        translationListeners.remove(listener);
    }

    private void notifySubtitleTranslationListeners() {
        if (translationListeners.isEmpty()) return;
        for (Runnable listener : translationListeners) {
            if (Looper.myLooper() == Looper.getMainLooper()) listener.run();
            else App.post(() -> { if (translationListeners.contains(listener)) listener.run(); });
        }
    }

    private final class TranslationSession {
        final Player player = PlayerManager.this.player;
        final ExoSubtitleSession subtitles = getSubtitleSession();
        final PlaySpec owner = spec;
        final String playbackId = getSubtitlePlaybackId();
        final boolean live;
        final boolean secondary;
        volatile String input = "";
        volatile long revision;

        TranslationSession(boolean live, boolean secondary) {
            this.live = live;
            this.secondary = secondary;
        }

        boolean isCurrent() {
            return translationSession == this && owner == spec && player == PlayerManager.this.player
                    && playbackId.equals(getSubtitlePlaybackId()) && isSubtitlePlaybackActive();
        }

        void accept(String text) {
            if (!isCurrent() || input.equals(text)) return;
            revision++;
            input = text;
            liveSubtitleTranslation.onInputChanged();
        }

        void display(String text) {
            long expected = revision;
            post(() -> {
                if (expected == revision) liveSubtitleOverlay.setText(text);
            });
        }

        void post(Runnable action) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (isCurrent()) action.run();
            } else App.post(() -> { if (isCurrent()) action.run(); });
        }
    }

    public Tracks getCurrentTracks() {
        return engine.getCurrentTracks();
    }

    public List<MediaEdition> getCurrentMediaEditions() {
        return engine.getCurrentMediaEditions();
    }

    public MediaItem getCurrentMediaItem() {
        return player.getCurrentMediaItem();
    }

    public PlaySpec appendPreparedVod(Result result, String mediaId, MediaMetadata metadata,
                                      @Nullable androidx.media3.mpvplayer.VodMpvQueueTransport transport,
                                      @Nullable androidx.media3.mpvplayer.MpvPlayer.VodQueueListener mpvListener) {
        if (spec == null || engine == null || result == null || mediaId == null) return null;
        // Prepared MPV advance bypasses normal per-item renderer restoration.
        if (engine instanceof MpvPlayerEngine
                && (mpvSoftwareFallback.ownsSoftwareMode() || mpvVulkanOpenGlFallbackForItem)) return null;
        PlaySpec next = createPreparedVodSpec(result, metadata);
        if (next == null) return null;
        if (engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) {
            return transport != null && mpvListener != null
                    && mpv.appendProtectedVod(next, mediaId, transport.playbackUrl(), transport, mpvListener) ? next : null;
        }
        return transport == null && engine.appendVodPlaylistItem(next, mediaId) ? next : null;
    }

    public PlaySpec appendLocalProxyPreparedVod(Result result, String mediaId, MediaMetadata metadata,
            com.fongmi.android.tv.player.exo.LocalProxyPreloadTask.QueueLease lease) {
        if (!(engine instanceof ExoPlayerEngine exo) || lease == null) return null;
        PlaySpec next = createPreparedVodSpec(result, metadata);
        return next != null && exo.appendVodPlaylistItem(next, mediaId, lease) ? next : null;
    }

    public boolean preloadOffsetVod(
            String targetKey,
            String mediaId,
            Result result,
            com.fongmi.android.tv.api.SiteApi.PreparedVodPlayer prepared,
            MediaMetadata metadata,
            long startPositionMs,
            long targetBufferMs,
            long createdAtMs,
            boolean fromLoopback) {
        if (!(engine instanceof ExoPlayerEngine exo) || result == null || prepared == null) return false;
        PlaySpec next = createPreparedVodSpec(result, metadata);
        if (next == null) return false;
        return exo.preloadOffsetVod(targetKey, mediaId, next, result, prepared,
                startPositionMs, targetBufferMs, createdAtMs, fromLoopback);
    }

    public void setOffsetPreloadLoadingAllowed(boolean allowed) {
        if (engine instanceof ExoPlayerEngine exo) exo.setOffsetPreloadLoadingAllowed(allowed);
    }

    public void cancelOffsetPreloadVod() {
        if (engine instanceof ExoPlayerEngine exo) exo.cancelOffsetPreloadVod();
    }

    public boolean hasOffsetPreloadedVod(@Nullable String targetKey) {
        return engine instanceof ExoPlayerEngine exo && exo.hasOffsetPreloadedVod(targetKey);
    }

    public long peekOffsetPreloadDurationMs(@Nullable String mediaId) {
        return engine instanceof ExoPlayerEngine exo ? exo.peekOffsetPreloadDurationMs(mediaId) : C.TIME_UNSET;
    }

    @Nullable
    public com.fongmi.android.tv.player.exo.ExoOffsetPreloader.Slot activateOffsetPreloadedVod(
            String targetKey,
            long startPositionMs,
            MediaMetadata metadata) {
        if (!(engine instanceof ExoPlayerEngine exo)) return null;
        var slot = exo.activateOffsetPreloadedVod(targetKey, startPositionMs, true);
        if (slot == null) return null;
        resetDanmakuTimeOffset();
        spec = slot.spec();
        if (metadata != null) spec.setMetadata(metadata);
        bindPlaybackTrace();
        preparedItemGeneration++;
        notifyPlaybackTraceListeners();
        initTrack = false;
        playWhenReady = true;
        applySubtitleStyle();
        startNativeAudioSession(true);
        App.removeCallbacks(runnable);
        App.post(runnable, Constant.TIMEOUT_PLAY);
        return slot;
    }

    public PlaySpec createPreparedVodSpec(Result result, MediaMetadata metadata) {
        if (spec == null || result == null) return null;
        PlaySpec next = PlaySpec.from(result, spec.getKey(), metadata);
        next.setHeaders(new java.util.HashMap<>(next.getHeaders()));
        next.checkUa();
        next.setPlaybackTraceId(playbackTrace.current());
        return next;
    }

    public com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult advancePreparedVod(
            PlaySpec next, String mediaId, @Nullable androidx.media3.mpvplayer.VodMpvQueueTransport transport) {
        return advancePreparedVod(next, mediaId, transport, 0L);
    }

    public com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult advancePreparedVod(
            PlaySpec next, String mediaId, @Nullable androidx.media3.mpvplayer.VodMpvQueueTransport transport, long startPositionMs) {
        if (engine == null || next == null || mediaId == null
                || engine instanceof MpvPlayerEngine && mpvVulkanOpenGlFallbackForItem)
            return com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult.REJECTED;
        var result = engine.advancePreparedVod(next, mediaId, transport, startPositionMs);
        if (result == com.fongmi.android.tv.player.engine.PlayerEngine.VodAdvanceResult.STARTED) {
            resetDanmakuTimeOffset();
            beginPreparedMpvItem();
            spec = next;
            bindPlaybackTrace();
            preparedItemGeneration++;
            notifyPlaybackTraceListeners();
            initTrack = false;
            applySubtitleStyle();
        }
        return result;
    }

    public boolean commitPreparedVod(PlaySpec next, String mediaId) {
        if (engine == null || next == null) return false;
        boolean committed = engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv ? mpv.commitProtectedVod(next, mediaId)
                : engine.commitVodPlaylistItem(next, mediaId);
        if (!committed) return false;
        resetDanmakuTimeOffset();
        beginPreparedMpvItem();
        spec = next;
        bindPlaybackTrace();
        preparedItemGeneration++;
        notifyPlaybackTraceListeners();
        initTrack = false;
        applySubtitleStyle();
        return true;
    }

    private void beginPreparedMpvItem() {
        resetSubtitleTranslation();
        releaseSubtitles();
        if (!(engine instanceof MpvPlayerEngine)) return;
        if (engine.isHard()) mpvSoftwareFallback.restoreHardwareForNewItem();
        mpvSoftwareFallback.beginItem();
    }

    public void cancelPreparedVod(Player expected) {
        if (engine == null || expected == null || engine.getPlayer() != expected) return;
        if (engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) mpv.cancelProtectedVod();
        else engine.cancelVodPlaylistItem();
    }

    public void applyPreparedVodDanmaku(Result result) {
        if (isCurrentVodResult(result)) setDanmakus(DanmakuSetting.isLoad() ? spec.getDanmakus() : Collections.emptyList());
    }

    public boolean isCurrentVodResult(Result result) {
        return result != null && spec != null && spec.getParseResult() == result;
    }

    public String getPlaybackTraceId() {
        return playbackTrace == null ? "" : playbackTrace.current();
    }

    public void addPlaybackTraceListener(Runnable listener) {
        if (listener == null) return;
        if (playbackTraceListeners == null) {
            synchronized (this) {
                if (playbackTraceListeners == null) playbackTraceListeners = new java.util.concurrent.CopyOnWriteArraySet<>();
            }
        }
        playbackTraceListeners.add(listener);
    }

    public void removePlaybackTraceListener(Runnable listener) {
        var listeners = playbackTraceListeners;
        if (listeners != null && listener != null) listeners.remove(listener);
    }

    public boolean isSubtitlePlaybackActive() {
        return !playbackStopped && !isReleased() && !isEmpty();
    }

    public String getSubtitlePlaybackId() {
        return getPlaybackTraceId() + ":" + preparedItemGeneration;
    }

    private void notifyPlaybackTraceListeners() {
        var listeners = playbackTraceListeners;
        if (listeners == null || listeners.isEmpty()) return;
        for (Runnable listener : listeners) {
            if (Looper.myLooper() == Looper.getMainLooper()) listener.run();
            else App.post(() -> { if (listeners.contains(listener)) listener.run(); });
        }
    }

    private void stopSubtitlePlayback() {
        playbackStopped = true;
        resetSubtitleTranslation();
        subtitleSelectionRevision++;
        if (engine != null) engine.cancelPendingSubtitleSelection();
        if (subtitleReload != null) prepareSeq++;
        releaseSubtitles();
        notifyPlaybackTraceListeners();
    }

    private void releaseSubtitles() {
        Set<File> retained = retainedSubtitles();
        retained.forEach(SubtitleArchive::release);
        retained.clear();
        subtitleOwner = null;
        subtitleReload = null;
        pendingSecondarySubtitle = null;
    }

    private Set<File> retainedSubtitles() {
        if (retainedSubtitles == null) retainedSubtitles = new HashSet<>();
        return retainedSubtitles;
    }

    public PlaybackAutoContext getPlaybackAutoContext() {
        return playbackAutoContextStore.snapshot();
    }

    public void publishPlaybackRenderTarget(PlaybackAutoContext.RenderTarget renderTarget) {
        playbackMediaFactsCoordinator.publishRenderTarget(
                playbackAutoSession, renderTarget, SystemClock.elapsedRealtime());
    }

    public void publishPlaybackDisplayFacts(
            PlaybackAutoContext.DisplayMode currentMode,
            PlaybackAutoContext.DisplayMode requestedMode) {
        playbackMediaFactsCoordinator.publishDisplayFacts(
                playbackAutoSession, currentMode, requestedMode, SystemClock.elapsedRealtime());
    }

    public void publishPlaybackDecision(PlaybackTelemetry.DecisionEvent event) {
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession, event, SystemClock.elapsedRealtime());
    }

    public int getPlaybackState() {
        return player.getPlaybackState();
    }

    public boolean isPlaying() {
        return player.isPlaying();
    }

    /** 引擎当前的 playWhenReady：反映的是播放器此刻的意愿，起播前后会短暂为 false。 */
    public boolean isPlayWhenReady() {
        return player != null && player.getPlayWhenReady();
    }

    /**
     * 本次起播是否要求自动播放（{@code start/parse} 传入的 playWhenReady）。
     *
     * <p>与 {@link #isPlayWhenReady()} 的区别：这个是「发起方意图」而不是引擎瞬时状态。
     * 起播阶段引擎的 playWhenReady 可能还没置上，用它判断「预览位不自动播」才不会被误判。
     */
    public boolean isPlayRequested() {
        return playWhenReady;
    }

    /** 当前媒体项是否已经渲染出首帧；换片源、换内核时归零。 */
    public boolean hasRenderedFirstFrame() {
        return renderedFirstFrameForCurrentItem;
    }

    /**
     * 从 {@code sinceMs} 这个时刻起，是否又渲染出了新的首帧（= 画面确实刷新过）。
     *
     * <p>用于区分「这一刻有画面」与「这个片源曾经有过画面」：seek 之前渲染的帧会让
     * {@link #hasRenderedFirstFrame()} 一直为 true，只凭它在 seek 窗口里收圈，就会在目标
     * 位置的帧还没解出来时把圈收掉。
     *
     * <p>只有 media3（exo）在 seek/flush 后会重新回调首帧，{@link #lastRenderedFirstFrameAtMs}
     * 才有「seek 之后」的语义；mpv/ijk 的首次帧标记只在整个文件开始播放时置位，seek 不会重发。
     * 对它们不做收紧，维持原有判据，避免因为拿不到新证据就无限转圈。
     *
     * @param sinceMs elapsedRealtime 基准时刻；{@code <= 0} 表示不约束
     */
    public boolean hasRenderedFrameSince(long sinceMs) {
        if (sinceMs <= 0) return true;
        if (!renderedFirstFrameForCurrentItem) return false;
        if (!isExo()) return true;
        return lastRenderedFirstFrameAtMs >= sinceMs;
    }

    /** 当前媒体项等待首帧已经过去多久（毫秒）；换片源/换内核时从 0 重新算。 */
    public long getFirstFrameWaitElapsedMs() {
        return firstFrameWaitStartedAtMs <= 0 ? 0 : SystemClock.elapsedRealtime() - firstFrameWaitStartedAtMs;
    }

    /**
     * 换片源 / 换内核 / 新播放请求：首帧记账与等待起点一起归零。
     *
     * <p>四个入口（buildEngine、setMediaItemNow、start、parse）必须走这一个方法，
     * 免得哪天新加一个入口只清了标志、没清计时，又把「上一路的等待时长」算到这一路上。
     */
    private void resetFirstFrameAccounting() {
        renderedFirstFrameForCurrentItem = false;
        lastRenderedFirstFrameAtMs = 0;
        firstFrameWaitStartedAtMs = SystemClock.elapsedRealtime();
    }

    public boolean isReleased() {
        return player == null;
    }

    public String getUrl() {
        return spec != null ? spec.getUrl() : null;
    }

    /** 是否有一次解析/嗅探尚未出结果。供加载圈区分「直链起播」与「嗅探/解析」。 */
    public boolean isParsingContent() {
        return parseActive;
    }

    /** 当前这次解析是不是 WebView 嗅探（type 0），不是则走解析接口。 */
    public boolean isSniffingContent() {
        return parseActive && parseSniffing;
    }

    public String getKey() {
        return spec != null ? spec.getKey() : null;
    }

    public boolean supportsPlaylistQueue() {
        return engine != null && engine.supportsPlaylistQueue();
    }

    public boolean appendPlaylistItem(PlaySpec nextSpec, String mediaId) {
        return engine != null && engine.appendPlaylistItem(nextSpec, mediaId);
    }

    public boolean removePlaylistItemsAfterCurrent() {
        return engine != null && engine.removePlaylistItemsAfterCurrent();
    }

    public boolean setPlaylistPreloadDurationMs(long durationMs) {
        return engine != null && engine.setPlaylistPreloadDurationMs(durationMs);
    }

    /** Commits a Media3 natural transition without replacing the active playlist/player. */
    public boolean commitPlaylistTransition(PlaySpec nextSpec) {
        if (engine == null || nextSpec == null) return false;
        if (spec != null) nextSpec.setPlaybackTraceId(spec.getPlaybackTraceId());
        if (!engine.commitPlaylistTransition(nextSpec)) return false;
        spec = nextSpec;
        bindPlaybackTrace();
        return true;
    }

    public List<Danmaku> getDanmakus() {
        return spec != null ? spec.getDanmakus() : null;
    }

    public Sub getSelectedSubtitleSub() {
        if (spec == null) return null;
        List<Sub> subs = spec.getSubs();
        Tracks tracks = getCurrentTracks();
        if (isExo() && !com.fongmi.android.tv.player.exo.MediaSourceFactory.isConcatenatingUrl(spec.getUrl())) {
            Format selected = getSelectedFormat(tracks, C.TRACK_TYPE_TEXT);
            if (selected != null) {
                int offset = AssInput.externalIdOffset(selected.id);
                if (offset >= 0) return findExternalAssSub(spec, getCurrentMediaItem(), selected.id.substring(offset));
                if (MimeTypes.TEXT_SSA.equals(selected.sampleMimeType)) return null;
            }
        }
        return findSelectedSubtitleSub(subs, tracks);
    }

    private static Sub findExternalAssSub(PlaySpec spec, MediaItem item, String id) {
        List<Sub> subs = spec.getSubs();
        if (subs == null || item == null || item.localConfiguration == null || TextUtils.isEmpty(spec.getUrl())
                || !spec.getUri().equals(item.requestMetadata.mediaUri)) return null;
        for (MediaItem.SubtitleConfiguration subtitle : item.localConfiguration.subtitleConfigurations) {
            if (!id.equals(subtitle.id) || !MimeTypes.TEXT_SSA.equals(subtitle.mimeType)) continue;
            Sub match = null;
            for (Sub sub : subs) {
                if (sub == null || sub.getUrl().isEmpty() || !subtitle.uri.equals(Uri.parse(UrlUtil.convert(sub.getUrl())))) continue;
                if (match != null) return null;
                match = sub;
            }
            return match;
        }
        return null;
    }

    public List<Sub> getSubtitleSubs() {
        return spec == null || spec.getSubs() == null ? Collections.emptyList() : spec.getSubs();
    }

    public MediaMetadata getMetadata() {
        return spec != null ? spec.getMetadata() : null;
    }

    public Result getCurrentResult() {
        return snapshotCurrentResult(spec);
    }

    static Result snapshotCurrentResult(PlaySpec spec) {
        if (spec == null) return Result.empty();
        return Result.playbackSnapshot(
                spec.getParseResult(),
                spec.getUrl(),
                spec.getHeaders(),
                spec.getFormat(),
                spec.getDrm(),
                spec.getSubs());
    }

    public Map<String, String> getHeaders() {
        return spec == null || spec.getHeaders() == null ? new HashMap<>() : spec.getHeaders();
    }

    /**
     * 当前阶段的播放地址。
     *
     * <p>解析 / 嗅探进行中 {@code spec.url} 还是空的，真正在跑的是交给 ParseJob 的那个播放页地址；
     * 出结果之后才是可直接起播的直链。信息弹窗按阶段显示，解析期间才不会是一片空白。
     */
    public String getStageUrl() {
        if (spec == null) return null;
        if (parseActive) {
            Result result = spec.getParseResult();
            String stage = result == null ? "" : result.getUrl().v();
            if (!TextUtils.isEmpty(stage)) return stage;
        }
        return spec.getUrl();
    }

    /** 与 {@link #getStageUrl()} 配套的请求头：解析阶段用播放页请求头，出结果后用实际起播请求头。 */
    public Map<String, String> getStageHeaders() {
        if (spec != null && parseActive) {
            Result result = spec.getParseResult();
            if (result != null && !result.getHeader().isEmpty()) return result.getHeader();
        }
        return getHeaders();
    }

    public float getSpeed() {
        return userPlaybackSpeed;
    }

    public float getEffectiveSpeed() {
        return player == null ? userPlaybackSpeed : player.getPlaybackParameters().speed;
    }

    public String getNetworkProtectionText() {
        if (!isExo() || !ExoPerformanceSetting.isNetworkProtectionEnabled()) return "";
        if (Math.abs(userPlaybackSpeed - 1f) > 0.001f) return "手动倍速时停用";
        if (!isVod()) return "仅支持点播";
        ExoNetworkGuardEligibility.Decision eligibility = getNetworkProtectionEligibility();
        if (!eligibility.eligible()) return networkProtectionEligibilityText(eligibility.reason());
        return switch (networkProtectionState) {
            case NORMAL -> "正常";
            case WARNING -> "评估中";
            case PROTECT -> "降速中";
            case RECOVERY -> "恢复中";
            case UNSUSTAINABLE -> "网络不足";
        };
    }

    private String networkProtectionEligibilityText(String reason) {
        return switch (reason == null ? "" : reason) {
            case "preserve-passthrough" -> "音频直通时停用";
            case "preserve-tunneling" -> "隧道模式时停用";
            case "speed-unsupported" -> "播放器不支持调速";
            case "user-speed" -> "手动倍速时停用";
            case "vod-only" -> "仅支持点播";
            default -> "未启用";
        };
    }

    public long getNetworkProtectionMediaBitrate() {
        return networkProtectionMediaBitrate;
    }

    /** Runtime metrics reported by the active native engine, or unknown when absent. */
    public PlayerEngine.RuntimeMetrics getRuntimeMetrics() {
        return engine == null ? PlayerEngine.RuntimeMetrics.unknown() : engine.getRuntimeMetrics();
    }

    public long getNetworkProtectionStableThroughput() {
        return networkProtectionMediaBitrate <= 0 ? 0 : Math.max(0, Math.round(networkProtectionMediaBitrate * networkProtectionSupportedSpeed));
    }

    public long getNetworkProtectionConsumption() {
        return networkProtectionMediaBitrate <= 0 ? 0 : Math.max(0, Math.round(networkProtectionMediaBitrate * getEffectiveSpeed()));
    }

    public float getNetworkProtectionSupportedSpeed() {
        return networkProtectionSupportedSpeed;
    }

    public boolean isEmpty() {
        return spec == null || TextUtils.isEmpty(spec.getUrl());
    }

    public boolean isPortrait() {
        return getVideoHeight() > getVideoWidth();
    }

    public boolean isLandscape() {
        return getVideoWidth() > getVideoHeight();
    }

    /**
     * 引擎尚未就绪（{@code engine == null}）时本方法与 {@code isVod()} 同为 {@code false}，
     * 是这个门面上唯一残留的第三态窗口；本轮只记录，不改其语义。
     */
    public boolean isLive() {
        return timeshift.isActive() || (engine != null && engine.isLive());
    }

    /** 与 {@code isLive()} 互补；引擎尚未就绪时两者同为 {@code false}，详见 {@code isLive()}。 */
    public boolean isVod() {
        return !timeshift.isActive() && engine != null && engine.isVod();
    }

    public boolean canSeek() {
        return timeshift.isActive() || (player != null && !isLive() && player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM));
    }

    public boolean haveTrack(int type) {
        return engine.haveTrack(type);
    }

    public boolean haveTitle() {
        return engine.haveTitle();
    }

    public boolean haveDanmaku() {
        return getDanmakus() != null && getDanmakus().stream().anyMatch(Danmaku::isSelected);
    }

    public boolean canSetOpening(long position, long duration) {
        return position > 0 && duration > 0 && position <= Constant.getOpEdLimit(duration);
    }

    public boolean canSetEnding(long position, long duration) {
        return position > 0 && duration > 0 && duration - position <= Constant.getOpEdLimit(duration);
    }

    public int getVideoWidth() {
        VideoSize size = player == null ? null : player.getVideoSize();
        return size == null ? 0 : size.width;
    }

    public int getVideoHeight() {
        VideoSize size = player == null ? null : player.getVideoSize();
        return size == null ? 0 : size.height;
    }

    public long getPosition() {
        return timeshift.isActive() ? timeshift.getPosition() : getProgressPosition(player);
    }

    public static long getProgressPosition(Player player) {
        long position = Math.max(0, player.getCurrentPosition());
        long duration = player.getDuration();
        return duration >= 0 && !player.isCurrentMediaItemLive() && !player.isPlayingAd()
                ? Math.min(position, duration) : position;
    }

    public PlaybackMediaSignalHub mediaSignals() {
        return mediaSignals;
    }

    public PlaybackMediaClock mediaClock() {
        return mediaClock;
    }

    public long getBufferedDuration() {
        if (timeshift.isActive()) return Math.max(0, timeshift.getBufferedPosition() - getPosition());
        return Math.max(0, getEffectiveBufferedPosition() - getPosition());
    }

    /** Raw Exo buffered duration, free of the disk-range folding used for the progress bar. */
    public long getNativeBufferedDuration() {
        return player == null ? 0 : Math.max(0, player.getBufferedPosition() - getPosition());
    }

    public String getStartupSummary() {
        return playbackTrace.startupSummary();
    }

    public String getSlowestStartupStage() {
        return playbackTrace.slowestStage();
    }

    public int getBufferedPercentage() {
        if (timeshift.isActive()) {
            long duration = getDuration();
            if (duration <= 0) return 100;
            return Math.max(0, Math.min(100, androidx.media3.common.util.Util.percentInt(timeshift.getBufferedPosition(), duration)));
        }
        if (!isExo()) return player.getBufferedPercentage();
        long duration = player.getDuration();
        if (duration == 0) return 100;
        if (duration < 0) return 0;
        return Math.max(0, Math.min(100, androidx.media3.common.util.Util.percentInt(
                getEffectiveBufferedPosition(), duration)));
    }

    private long getEffectiveBufferedPosition() {
        long nativeBuffered = Math.max(0, player.getBufferedPosition());
        if (!isExo()) return nativeBuffered;
        String mediaKey = PlaybackDiskBufferStore.mediaKey(player.getCurrentMediaItem());
        return PlaybackDiskBufferStore.process().effectiveEnd(
                mediaKey, nativeBuffered, player.getDuration(), DISK_RANGE_GAP_TOLERANCE_MS);
    }

    public boolean isLoading() {
        return player.isLoading();
    }

    public String getSizeText() {
        int width = getVideoWidth();
        int height = getVideoHeight();
        if (width <= 0 || height <= 0) {
            Format format = getVideoFormat();
            if (format != null) {
                if (width <= 0) width = format.width;
                if (height <= 0) height = format.height;
            }
        }
        return width <= 0 || height <= 0 ? "" : width + " x " + height;
    }

    public String getVideoParamsText() {
        StringBuilder builder = new StringBuilder();
        append(builder, "分辨率", getSizeText());
        Format video = getSelectedFormat(C.TRACK_TYPE_VIDEO);
        Format audio = getSelectedFormat(C.TRACK_TYPE_AUDIO);
        if (video != null) {
            if (video.frameRate > 0) append(builder, "帧率", String.format(Locale.getDefault(), "%.2f fps", video.frameRate));
            append(builder, "视频编码", firstText(video.codecs, video.sampleMimeType, video.containerMimeType));
            append(builder, "视频码率", formatBitrate(video.averageBitrate > 0 ? video.averageBitrate : video.peakBitrate));
        }
        if (audio != null) {
            append(builder, "音频编码", firstText(audio.codecs, audio.sampleMimeType, audio.containerMimeType));
            append(builder, "采样率", audio.sampleRate > 0 ? audio.sampleRate + " Hz" : "");
            append(builder, "声道", audio.channelCount > 0 ? String.valueOf(audio.channelCount) : "");
            append(builder, "音频码率", formatBitrate(audio.averageBitrate > 0 ? audio.averageBitrate : audio.peakBitrate));
        }
        append(builder, "解码", getDecodeText());
        append(builder, "倍速", getSpeedText());
        append(builder, "时长", getDurationTime());
        return builder.toString();
    }

    public Format getVideoFormat() {
        return engine.getVideoFormat();
    }

    public PlayerCacheState getCacheState() {
        return engine == null ? PlayerCacheState.empty() : engine.getCacheState();
    }

    public String getRenderDiagnostics() {
        return engine == null ? "" : engine.getRenderDiagnostics();
    }

    public String getRuntimeDiagnostics() {
        return engine == null ? "" : engine.getRuntimeDiagnostics();
    }

    public String getGpuLoadDiagnostics() {
        return engine == null ? "" : engine.getGpuLoadDiagnostics();
    }

    public void setGpuLoadDiagnosticsEnabled(boolean enabled) {
        if (engine != null) engine.setGpuLoadDiagnosticsEnabled(enabled);
    }

    public PlayerEngine.VideoPlaybackDetails getVideoPlaybackDetails() {
        return engine == null
                ? PlayerEngine.VideoPlaybackDetails.empty()
                : engine.getVideoPlaybackDetails();
    }

    public AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() {
        return engine == null
                ? AudioPlaybackDiagnostics.Snapshot.empty()
                : engine.getAudioPlaybackDiagnostics();
    }

    public long getDroppedFrames() {
        return engine == null ? 0 : engine.getDroppedFrames();
    }

    public int getRebufferCount() {
        long discCount = player instanceof MpvPlayer mpv ? mpv.getDiscRebufferCount() : 0;
        return (int) Math.min(Integer.MAX_VALUE, playbackBufferingTracker.getRebufferCount() + discCount);
    }

    public long getRebufferTotalMs() {
        return getRebufferTotalMs(SystemClock.elapsedRealtime());
    }

    private long getRebufferTotalMs(long nowMs) {
        long discMs = player instanceof MpvPlayer mpv ? mpv.getDiscRebufferTotalMs(nowMs) : 0;
        return playbackBufferingTracker.getRebufferTotalMs(nowMs) + discMs;
    }

    public boolean supportsSubtitleStyle() {
        return engine != null && engine.supportsSubtitleStyle();
    }

    public boolean supportsSecondarySubtitle() {
        return engine != null && engine.supportsSecondarySubtitle();
    }

    public boolean isSecondarySubtitleSelected(Format format) {
        return engine != null && engine.isSecondarySubtitleSelected(format);
    }

    public boolean isPrimarySubtitleSelected(Format format) {
        return engine != null && engine.isPrimarySubtitleSelected(format);
    }

    public SubtitleSelection getSubtitleSelection() {
        String playbackId = getSubtitlePlaybackId();
        long revision = subtitleSelectionRevision + secondarySubtitleRevision;
        if (isSubtitlePlaybackActive()) {
            if (player instanceof MpvPlayer mpv) return mpv.getSubtitleSelection(playbackId, revision);
            if (isExo()) return SubtitleSelection.fromExo(player, playbackId, revision, getCurrentMediaItem(),
                    getCurrentTracks(), this::isPrimarySubtitleSelected, this::isSecondarySubtitleSelected);
        }
        return new SubtitleSelection(player, playbackId, revision, null, null);
    }

    public String getAudioPassThroughText() {
        if (!PlayerSetting.isAudioPassThrough(playerType)) return "关";
        if (!isMpv()) return "开";
        String codecs = engine == null ? "" : engine.getAudioSpdifCodecs();
        return TextUtils.isEmpty(codecs) ? "开/PCM" : "开/" + codecs;
    }

    public void setSubtitleStyle(float textSize, float position) {
        if (engine != null) engine.setSubtitleStyle(textSize, position);
        liveSubtitleOverlay.applyStyle();
    }

    public void setVideoAspect(float aspectRatio, boolean stretch) {
        if (engine != null) engine.setVideoAspect(aspectRatio, stretch);
    }

    public String getSpeedText() {
        return SPEED_FORMAT.format(getSpeed());
    }

    /**
     * Decode label that reflects the running decoder, not only the configured profile. In the
     * hard-decode profile Exo still installs the FFmpeg renderer as a fallback for codecs
     * MediaCodec refuses, so a session labelled 硬解 can be decoding in software; showing only
     * the configured value hides exactly the case a user needs when playback is slow.
     */
    public String getDecodeText() {
        return DecodeLabelPolicy.decodeLabel(
                engine.getDecodeText(), getSoftDecodeLabel(),
                engine.isHard(), getActualDecodeMode());
    }

    /** Index 0 of the same localized array every engine's label comes from. */
    private String getSoftDecodeLabel() {
        String[] labels = ResUtil.getStringArray(R.array.select_decode);
        return labels.length > PlayerEngine.SOFT ? labels[PlayerEngine.SOFT] : "";
    }

    /**
     * The load-shedding mode IJK actually applied, or null when not on IJK. Read from the
     * engine rather than re-derived from settings: IJK forces {@code TuneMode.OFF} in the
     * hard-decode profile even when a mode is configured, so re-deriving would claim shedding
     * is active while it is not.
     */
    @Nullable
    public IjkDecodePressurePolicy.TuneMode getAppliedIjkTuneMode() {
        return engine instanceof IjkPlayerEngine ijk
                ? ijk.getAppliedDecodeControlConfig().tuneMode() : null;
    }

    /** Configured profile only; callers deciding behavior must not see the label adjustment. */
    public boolean isHardDecode() {
        return engine.isHard();
    }

    /** True when the profile says hardware but a software decoder is actually running. */
    public boolean isHardProfileRunningSoftware() {
        return DecodeLabelPolicy.isHardwareProfileRunningSoftware(
                engine.isHard(), getActualDecodeMode());
    }

    /**
     * The decode mode already resolved by {@link PlaybackMediaFactsMapper}, which trusts each
     * engine's self-reported decoder kind before falling back to name parsing. Reading it here
     * keeps one source of truth and works for every kernel, not only Exo.
     */
    public PlaybackAutoContext.DecodeMode getActualDecodeMode() {
        PlaybackAutoContext.Fact<PlaybackAutoContext.DecodeMode> fact =
                playbackAutoContextStore.snapshot().media().decoder().videoDecodeMode();
        return fact.hasValue() ? fact.value() : PlaybackAutoContext.DecodeMode.UNKNOWN;
    }

    public String getPlayerText() {
        return getPlayerText(playerType);
    }

    public int getPlayerType() {
        return playerType;
    }

    public String getLutText() {
        return LutSetting.getButtonText();
    }

    public void setLutAllowed(boolean allowed) {
        if (lutAllowed == allowed) return;
        lutAllowed = allowed;
        if (engine instanceof MpvPlayerEngine mpv) mpv.setLutAllowed(allowed);
        if (!allowed) resetLutRuntimeState("lut_disallowed", true);
    }

    public String getLutUnavailableReason() {
        return LutEligibility.getUnavailableReason(engine, spec);
    }

    public boolean selectLut(@Nullable LutPreset preset, boolean preview) {
        boolean autoSwitchMpvToGpu = preset != null
                && MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO
                && engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv
                && mpv.isSurfaceDirect();
        if (preset != null) {
            String reason = autoSwitchMpvToGpu
                    ? LutEligibility.getUnavailableReason(engine, spec, true)
                    : getLutUnavailableReason();
            if (!TextUtils.isEmpty(reason)) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-ui", "reject preset=%s reason=%s", preset.getId(), reason);
                Notify.show(reason);
                return false;
            }
        }
        LutSetting.select(preset);
        callback.onPlayerRenderRequired();
        if (autoSwitchMpvToGpu) {
            if (SpiderDebug.isEnabled()) {
                SpiderDebug.log("lut-mpv", "auto output switch surface-direct -> gpu preset=%s preview=%s",
                        preset.getId(), preview);
            }
            return rebuildAndRestartMpv(false, "auto-lut-selected");
        }
        if (preset != null && preview) applyLutPreview(true);
        else applyLut(true);
        return true;
    }

    public boolean isIjk() {
        return playerType == PlayerSetting.IJK;
    }

    public boolean useNativeVideoOutput() {
        return PlayerSetting.useNativeVideoOutput(playerType);
    }

    private String getPlayerText(int type) {
        String[] items = ResUtil.getStringArray(R.array.select_player_kernel);
        return type >= 0 && type < items.length ? items[type] : items[PlayerSetting.EXO];
    }

    /**
     * 唯一的内核/软硬解切换原因日志。
     *
     * <p>以前每个切换点各自打印，字段与措辞都不一致（`fallback player from=… to=…`、
     * `switch player type=…`、`switch decode decode=…`），无法回答“这次到底是为什么换的”。
     * 现在所有路径都经过这里，统一输出：
     * <ul>
     *   <li>{@code kind=kernel|decode|none} 区分换内核、换软硬解，以及两者都没变
     *       （{@code none}：调用方只是想记一条原因，实际切换参数与当前一致）；</li>
     *   <li>{@code cause=} 机器可读原因（见各调用点）；</li>
     *   <li>{@code chosen=} 本次切换是否由用户选定（仅归因，与会话内核无关——会话内核
     *       一律跟随实际引擎，自动回退也写），因此用户手动换软硬解时它同样是 {@code false}；</li>
     *   <li>{@code from/to} 同时给出内核名与软硬解，避免只看到其中一个维度。</li>
     * </ul>
     *
     * <p>{@code position} 由调用方在切换前读好再传进来，而不是在方法内部读：多数调用点
     * 位于引擎 {@code release()} 之后，此时再读只能拿到已释放播放器的状态。
     */
    private void logSwitchCause(String kind, String cause, int fromType, int toType,
                                int fromDecode, int toDecode, boolean chosen, long positionMs) {
        PlaybackTrace.log("switch-cause", playbackTrace.current(),
                "kind=%s cause=%s chosen=%s from=%s/%s to=%s/%s position=%d",
                kind, cause, chosen,
                getPlayerText(fromType), decodeText(fromDecode),
                getPlayerText(toType), decodeText(toDecode),
                Math.max(0, positionMs));
    }

    /**
     * 切换原因日志的 kind 由实际变化推导，不由调用方声明：内核变了就是 kernel，
     * 内核没变而软硬解变了就是 decode。这样 {@code fallbackDecode()} 这种“同一个内核、
     * 只换软硬解”的路径不会被误报成换内核。
     */
    private void logSwitchCause(String cause, int fromType, int toType,
                                int fromDecode, int toDecode, boolean chosen, long positionMs) {
        String kind = fromType != toType ? "kernel" : fromDecode != toDecode ? "decode" : "none";
        logSwitchCause(kind, cause, fromType, toType, fromDecode, toDecode, chosen, positionMs);
    }

    private static String decodeText(int decode) {
        if (decode == PlayerEngine.HARD) return "hard";
        if (decode == PlayerEngine.SOFT) return "soft";
        return "unknown";
    }

    private Format getSelectedFormat(int type) {
        return getSelectedFormat(getCurrentTracks(), type);
    }

    static Format getSelectedFormat(Tracks tracks, int type) {
        if (tracks == null || tracks.isEmpty()) return null;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) {
                if (group.isTrackSelected(i)) return group.getTrackFormat(i);
            }
        }
        return null;
    }

    static Sub findSelectedSubtitleSub(List<Sub> subs, Tracks tracks) {
        Sub selected = findSubtitleSub(subs, getSelectedFormat(tracks, C.TRACK_TYPE_TEXT));
        if (selected != null || hasTrack(tracks, C.TRACK_TYPE_TEXT)) return selected;
        return firstSubtitleSub(subs);
    }

    static Sub findSubtitleSub(List<Sub> subs, Format format) {
        if (subs == null || format == null) return null;
        Sub mimeLanguageMatch = null;
        for (Sub sub : subs) {
            if (sub == null) continue;
            if (!TextUtils.isEmpty(format.label) && TextUtils.equals(format.label, sub.getName()) && mimeMatches(sub, format)) return sub;
            if (TextUtils.isEmpty(format.label) && mimeMatches(sub, format) && languageMatches(sub, format)) {
                if (mimeLanguageMatch != null) return null;
                mimeLanguageMatch = sub;
            }
        }
        return mimeLanguageMatch;
    }

    private static boolean hasTrack(Tracks tracks, int type) {
        if (tracks == null || tracks.isEmpty()) return false;
        for (Tracks.Group group : tracks.getGroups()) if (group.getType() == type && group.length > 0) return true;
        return false;
    }

    private static boolean hasHandledTrack(Tracks tracks, int type) {
        if (tracks == null || tracks.isEmpty()) return false;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) if (group.getTrackSupport(i) == C.FORMAT_HANDLED) return true;
        }
        return false;
    }

    private static Sub firstSubtitleSub(List<Sub> subs) {
        if (subs == null) return null;
        for (Sub sub : subs) if (sub != null && !TextUtils.isEmpty(sub.getUrl())) return sub;
        return null;
    }

    private static boolean mimeMatches(Sub sub, Format format) {
        return TextUtils.isEmpty(format.sampleMimeType) || TextUtils.isEmpty(sub.getFormat()) || TextUtils.equals(format.sampleMimeType, sub.getFormat());
    }

    /** Media3 把轨道语言标签规范成小写 BCP-47，与字幕里的写法大小写不敏感地比较。 */
    private static boolean languageMatches(Sub sub, Format format) {
        return TextUtils.isEmpty(format.language) || TextUtils.isEmpty(sub.getLang()) || format.language.equalsIgnoreCase(sub.getLang());
    }

    private static void append(StringBuilder builder, String name, String value) {
        if (TextUtils.isEmpty(value)) return;
        builder.append(name).append(" : ").append(value).append("\n");
    }

    private static String firstText(String... values) {
        for (String value : values) if (!TextUtils.isEmpty(value)) return value;
        return "";
    }

    private static String formatBitrate(int bitrate) {
        if (bitrate <= 0) return "";
        return bitrate >= 1_000_000 ? String.format(Locale.getDefault(), "%.2f Mbps", bitrate / 1_000_000f) : bitrate / 1000 + " Kbps";
    }

    public boolean isMpv() {
        return playerType == PlayerSetting.MPV;
    }

    public boolean sendMpvCustomButton(String id, boolean longPress) {
        if (!isMpv() || TextUtils.isEmpty(id) || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)) return false;
        return mpv.sendScriptMessage(MpvConfigStore.CUSTOM_BUTTON_MESSAGE, id, longPress ? "long" : "short");
    }

    public boolean isMpvSurfaceDirect() {
        return engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv && mpv.isSurfaceDirect();
    }

    /**
     * True while MPV reports BUFFERING because a seek is in flight rather than because the
     * source stalled. Scoped to {@link androidx.media3.mpvplayer.MpvPlayer} because it is the
     * only engine that tracks the distinction; the other kernels keep whatever rebuffer
     * accounting they had, so this cannot change their behaviour.
     */
    private boolean isMpvSeekBuffering() {
        return engine instanceof MpvPlayerEngine mpv && mpv.isSeekBuffering();
    }

    /**
     * Keep the native player's shutter visible while automatic MPV output is
     * still being selected. This prevents a failed direct DV probe from
     * exposing a stale poster or the last frame before the GPU rebuild.
     * The probe frame only exists when automatic output can actually reach
     * surface direct, so the shutter asks the same cheap gates
     * {@link MpvPerformanceSetting#resolveSurfaceDirect} applies before it can
     * return true: not zero-copy blocked, TV, hard decode. Dropping the TV term
     * would close the shutter on phones, where direct output is unreachable
     * ({@code leanback=false} makes the decision {@code not-tv}) — the shutter
     * would then only withhold the picture while audio already plays, which is
     * the regression fixed by 6a458ec11c.
     * Probing that gives up without a decision also releases the shutter,
     * otherwise the picture would stay hidden for the rest of the item.
     */
    public boolean shouldKeepVideoShutterClosed() {
        return isMpv()
                && MpvPerformanceSetting.isAutoSurfaceDirectEnabled()
                && Util.isLeanback()
                && engine != null && engine.isHard()
                && MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO
                && !mpvAutoOutputEvaluated
                && !mpvAutoOutputProbeGaveUp
                && !mpvAutoOutputFrameReady;
    }

    public boolean isExo() {
        return playerType == PlayerSetting.EXO;
    }

    public boolean requiresTextureRenderForLut() {
        return isExo()
                && LutSetting.isEnabled()
                && canWarmLutPipeline()
                && TextUtils.isEmpty(getLutUnavailableReason());
    }

    public boolean isNativePlayer() {
        return !isExo();
    }

    public String getPositionTime(long delta) {
        // 时长未知时不能把它当成上界 0，否则相对拖动的时间文本会被夹成 00:00；
        // 未知就只受 0 下限约束。
        long duration = resolveDuration();
        long time = Math.max(0, Math.min(getPosition() + delta, duration > 0 ? duration : Long.MAX_VALUE));
        return Util.timeMs(time);
    }

    public long getDuration() {
        return timeshift.isActive() ? timeshift.getDuration() : player.getDuration();
    }

    /**
     * 引擎还没吐出总时长时的兜底。时长未知期间引擎返回 {@code C.TIME_UNSET}，
     * 展示层直接使用它只能得到 00:00；宿主知道这一集的历史时长，可以让它先顶上。
     * 传 {@code null} 取消兜底；返回值 {@code <= 0} 或抛异常都视作没有兜底。
     */
    public void setDurationFallback(@Nullable LongSupplier durationFallback) {
        this.durationFallback = durationFallback;
    }

    /** 最近一次在主线程观察到的总时长；0 表示未知（直播或尚未就绪）。 */
    public long getLastKnownDurationMs() {
        return lastKnownDurationMs;
    }

    void resetKnownDuration() {
        lastKnownDurationMs = 0L;
    }

    private void rememberDuration() {
        if (player == null) return;
        long duration = player.getDuration();
        if (duration <= 0 && durationFallback != null) duration = fallbackDuration();
        if (duration > 0) lastKnownDurationMs = duration;
    }

    private long fallbackDuration() {
        try {
            return durationFallback.getAsLong();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private long resolveDuration() {
        long duration = getDuration();
        if (duration > 0) return duration;
        LongSupplier fallback = durationFallback;
        if (fallback == null) return 0;
        try {
            return Math.max(0, fallback.getAsLong());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public String getDurationTime() {
        return Util.timeMs(resolveDuration());
    }

    private record SubtitleReload(PlaySpec owner, Sub sub, File pin, boolean inserted, long position, Track secondary) {}

    public void setSub(Sub sub) {
        setSub(sub, false);
    }

    /**
     * 挂载外挂字幕。
     *
     * <p>{@code expectSelected} 为真时，重启后必须确认这条字幕真的成了当前选中轨，
     * 否则通过 {@code subtitleApplyListener} 回报失败。自动匹配过去只检查「调用过
     * setSub」，而 setSub 只给 Media3 打 SELECTION_FLAG_DEFAULT 就等待自动选轨，
     * 语言标签不合法或残留的禁用轨都会让选轨落空，界面却已经提示「已匹配」。
     */
    public void setSub(Sub sub, boolean expectSelected) {
        if (sub == null || sub.isEmpty() || spec == null || engine == null || !isSubtitlePlaybackActive()) {
            if (expectSelected) notifySubtitleApplyResult(false);
            return;
        }
        if (expectSelected) {
            pendingSubtitleApply = sub;
            pendingSubtitleSelectionIssued = false;
            armSubtitleApplyTimeout();
        } else {
            clearPendingSubtitleApply();
        }
        stopSubtitleTranslation();
        engine.cancelPendingSubtitleSelection();
        PlaySpec current = spec;
        String playbackId = getSubtitlePlaybackId();
        long revision = ++subtitleSelectionRevision;
        File file = new File(sub.getUrl());
        File pin = file.isAbsolute() && retainedSubtitles().add(file) ? file : null;
        if (pin != null) SubtitleArchive.retain(pin);
        subtitleOwner = current;
        boolean automaticOutput = MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO;
        boolean leaveSurfaceDirect = MpvAutoOutputPolicy.shouldLeaveSurfaceDirectForSubtitle(automaticOutput, isMpvSurfaceDirect(), true, false);
        if (!leaveSurfaceDirect) {
            PlayerEngine.SubtitleAddition addition = engine.addSubtitle(sub, added -> {
                if (spec != current || !playbackId.equals(getSubtitlePlaybackId())
                        || subtitleSelectionRevision != revision || !isSubtitlePlaybackActive()) {
                    releaseSubtitlePin(pin);
                    return;
                }
                if (added) {
                    if (App.get() != null) Track.delete(getKey(), C.TRACK_TYPE_TEXT);
                    current.setSub(sub);
                    mpvExplicitSubtitlePreference = true;
                    if (callback != null) {
                        callback.onSubtitleSelected(sub);
                        callback.onTracksChanged();
                    }
                    if (expectSelected && pendingSubtitleApply == sub) resolvePendingSubtitleApply();
                } else {
                    releaseSubtitlePin(pin);
                    if (expectSelected && pendingSubtitleApply == sub) notifySubtitleApplyResult(false);
                    Notify.show(R.string.error_subtitle_add);
                }
            });
            if (addition == PlayerEngine.SubtitleAddition.SUBMITTED) return;
            if (addition == PlayerEngine.SubtitleAddition.REJECTED) {
                releaseSubtitlePin(pin);
                if (expectSelected && pendingSubtitleApply == sub) notifySubtitleApplyResult(false);
                Notify.show(R.string.error_subtitle_add);
                return;
            }
        }
        if (App.get() != null) Track.delete(getKey(), C.TRACK_TYPE_TEXT);
        engine.resetTrack(C.TRACK_TYPE_TEXT);
        long position = isVod() ? getPosition() : C.TIME_UNSET;
        Track secondary = currentSecondarySubtitle();
        boolean inserted = current.getSubs() == null || !current.getSubs().contains(sub);
        SubtitleReload reload = new SubtitleReload(current, sub, pin, inserted, position, secondary);
        subtitleReload = reload;
        try {
            current.setSub(sub);
            // 这里是本地文件、在线搜索、AI 翻译、局域网推送四条路径的唯一收口，
            // 一处上报就够，不需要在各 UI 入口分别接线。集地址由宿主从自己的
            // History 里取，PlayerManager 不掺和历史记录的事。
            if (callback != null) callback.onSubtitleSelected(sub);
            if (leaveSurfaceDirect) {
                mpvExplicitSubtitlePreference = true;
                skipPersistedTextTrackRestore = true;
                pendingSecondarySubtitle = secondary;
                subtitleReload = null;
                resetMpvOutputEvaluationState();
                if (!rebuildAndRestartMpv(false, "external-subtitle-selected")) {
                    subtitleReload = reload;
                    rollbackSubtitle(reload);
                }
            } else if (playbackTrace != null) {
                setMediaItem();
            } else {
                subtitleReload = null;
            }
        } catch (RuntimeException e) {
            rollbackSubtitle(reload);
            throw e;
        }
    }

    private void releaseSubtitlePin(@Nullable File pin) {
        if (pin != null && retainedSubtitles().remove(pin)) SubtitleArchive.release(pin);
    }

    private Track currentSecondarySubtitle() {
        if (!supportsSecondarySubtitle()) return null;
        for (Tracks.Group group : getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                Format format = group.getTrackFormat(i);
                if (!isSecondarySubtitleSelected(format)) continue;
                Track track = new Track(C.TRACK_TYPE_TEXT, format.label, PlayerHelper.describeFormat(format));
                track.setSelected(true);
                return track;
            }
        }
        return pendingSecondarySubtitle;
    }

    private void rollbackSubtitle(SubtitleReload reload) {
        if (subtitleReload != reload) return;
        subtitleReload = null;
        pendingSecondarySubtitle = null;
        if (reload.pin() != null && retainedSubtitles().remove(reload.pin())) SubtitleArchive.release(reload.pin());
        if (reload.inserted() && reload.owner().getSubs() != null && reload.owner().getSubs().contains(reload.sub())) {
            reload.owner().getSubs().remove(reload.sub());
        }
    }

    /** 登记一次性回调：期待的字幕是否真的成为了当前选中轨。 */
    public void setSubtitleApplyListener(Consumer<Boolean> listener) {
        subtitleApplyListener = listener;
    }

    /** 超时调度；生产实现走 App 主线程队列，测试注入假实现以便驱动到期行为。 */
    interface SubtitleApplyTimer {
        void schedule(Runnable runnable, long delayMs);

        void cancel(Runnable runnable);
    }

    private static final SubtitleApplyTimer APP_SUBTITLE_APPLY_TIMER = new SubtitleApplyTimer() {
        @Override
        public void schedule(Runnable runnable, long delayMs) {
            App.removeCallbacks(runnable);
            App.post(runnable, delayMs);
        }

        @Override
        public void cancel(Runnable runnable) {
            App.removeCallbacks(runnable);
        }
    };

    private SubtitleApplyTimer subtitleApplyTimer;
    private Runnable subtitleApplyTimeoutFallback;

    private SubtitleApplyTimer subtitleApplyTimer() {
        return subtitleApplyTimer == null ? APP_SUBTITLE_APPLY_TIMER : subtitleApplyTimer;
    }

    private void armSubtitleApplyTimeout() {
        subtitleApplyTimer().schedule(subtitleApplyTimeoutRunnable(), Constant.TIMEOUT_PLAY);
    }

    /** 供 arm 与 cancel 复用的同一个 Runnable 实例；Unsafe 构造的测试实例没有初始化 final 字段。 */
    private Runnable subtitleApplyTimeoutRunnable() {
        if (subtitleApplyTimeoutRunnable != null) return subtitleApplyTimeoutRunnable;
        if (subtitleApplyTimeoutFallback == null) subtitleApplyTimeoutFallback = this::onSubtitleApplyTimeout;
        return subtitleApplyTimeoutFallback;
    }

    /** 丢弃「待确认字幕」的登记：它绑定的是当前 item 的轨道，换集/换源/release 后即失效。 */
    void clearPendingSubtitleApply() {
        subtitleApplyTimer().cancel(subtitleApplyTimeoutRunnable());
        pendingSubtitleApply = null;
        pendingSubtitleSelectionIssued = false;
        subtitleApplyListener = null;
    }

    private void notifySubtitleApplyResult(boolean applied) {
        Consumer<Boolean> listener = subtitleApplyListener;
        clearPendingSubtitleApply();
        if (listener != null) listener.accept(applied);
    }


    /**
     * 轨道就绪后把待校验的外挂字幕选成当前轨道，并复核真实结果。
     *
     * <p>只有确认选中才允许报到成功；定位不到目标轨道、或选中项还没变成目标，一律保持
     * 登记，由下一次轨道回调或到期检查按真实状态收口。轨道表为空、或只到了别的轨道组，
     * 都不能当作失败证据——那一刻的轨道信息本来就不完整。
     */
    void resolvePendingSubtitleApply() {
        Sub target = pendingSubtitleApply;
        if (target == null || engine == null) return;
        if (pendingSubtitleSelectionIssued) {
            if (isSubtitleSelected(target)) notifySubtitleApplyResult(true);
            return;
        }
        Track track = findTrackForSub(target);
        if (track == null) return;
        pendingSubtitleSelectionIssued = true;
        armSubtitleApplyTimeout();
        applyTrackSelection(Collections.singletonList(track));
        if (pendingSubtitleApply == target && isSubtitleSelected(target)) notifySubtitleApplyResult(true);
    }

    private final Runnable subtitleApplyTimeoutRunnable = this::onSubtitleApplyTimeout;

    /** 到期不再假设失败：读一次实际选中状态，确认不了才判未生效。 */
    void onSubtitleApplyTimeout() {
        Sub target = pendingSubtitleApply;
        if (target == null) return;
        notifySubtitleApplyResult(isSubtitleSelected(target));
    }

    private Track findTrackForSub(Sub sub) {
        if (sub == null || engine == null) return null;
        Format selected = getSelectedFormat(getCurrentTracks(), C.TRACK_TYPE_TEXT);
        Format match = findSubtitleFormat(engine.getCurrentTracks(), sub, selected);
        if (match == null) return null;
        return selectionTrack(match, sub);
    }

    /**
     * 构造一条「要选中的字幕轨」。
     *
     * <p>{@code Track.selected} 默认是 false，而 Exo 的 {@code TrackUtil.setTrackSelection}
     * 只对 {@code isSelected()} 为真的轨道写选中索引：漏掉这一位会得到空索引 override，
     * 等价于把字幕组整个清空——界面表现为「关闭字幕」被选中，正是自动匹配后
     * 字幕不进画面的直接原因。MPV 侧同理由 {@code hasRequestedSubtitle} 依赖该标志。
     */
    static Track selectionTrack(Format format, Sub sub) {
        Track track = new Track(C.TRACK_TYPE_TEXT, describeSubtitleName(format, sub), PlayerHelper.describeFormat(format)).playerId(format.id);
        track.setSelected(true);
        return track;
    }

    private static String describeSubtitleName(Format format, Sub sub) {
        return TextUtils.isEmpty(format.label) ? sub.getName() : format.label;
    }

    static Format findSubtitleFormat(Tracks tracks, Sub sub, Format selectedFallback) {
        if (tracks == null || tracks.isEmpty() || sub == null) return null;
        List<Format> candidates = new ArrayList<>();
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) candidates.add(group.getTrackFormat(i));
        }
        if (candidates.isEmpty()) return null;
        for (Format format : candidates) {
            if (!TextUtils.isEmpty(format.label) && TextUtils.equals(format.label, sub.getName()) && mimeMatches(sub, format)) return format;
        }
        // 无匹配 label 就无法确认外挂身份；选中标志、唯一候选或同 mime/语言均不足以证明。
        return null;
    }

    private boolean isSubtitleSelected(Sub sub) {
        if (sub == null || engine == null) return false;
        Tracks tracks = getCurrentTracks();
        Format selected = getSelectedFormat(tracks, C.TRACK_TYPE_TEXT);
        if (selected == null) return false;
        return findSubtitleFormat(tracks, sub, selected) == selected;
    }

    /**
     * 登记一条待恢复的外挂字幕，下一次起播时注入。
     *
     * <p>必须在 {@code start()} / {@code parse()} 之前调用。是否该恢复由宿主用
     * {@code SubtitleRestorePolicy} 判定，这里只负责搬运。
     */
    public void setPendingRestoreSub(Sub sub) {
        pendingRestoreSub = sub;
    }

    public void setFormat(String format) {
        if (spec != null) spec.setFormat(format);
        setMediaItem();
    }

    public void setTitle(MediaEdition edition) {
        if (edition == null) return;
        if (isMpv() && engine.selectEdition(edition)) return;
        if (spec != null) spec.setUrl(spec.getUri().buildUpon().fragment("edition=" + edition.index).build().toString());
        if (engine.selectEdition(edition)) return;
        setMediaItem();
        seekTo(0);
    }

    public static MediaMetadata buildMetadata(String title, String artist, String artUri) {
        Uri artwork = TextUtils.isEmpty(artUri) ? null : Uri.parse(artUri);
        return new MediaMetadata.Builder().setTitle(title).setArtist(artist).setArtworkUri(artwork).build();
    }

    public void setMetadata(MediaMetadata data) {
        if (spec != null) spec.setMetadata(data);
        engine.setMetadata(data);
    }

    public void setDanmakuController(DanmakuController controller) {
        if (danmakuController == controller) {
            configureDanmakuController(controller);
            return;
        }
        long ownerToken = nextDanmakuSourceOwnerToken();
        stopSpiderDanmakuSession("controller_rebind");
        stopLiveDanmakuSession("controller_rebind");
        if (danmakuController != null) {
            danmakuController.setListener(null);
            danmakuController.clearItems();
        }
        danmakuController = controller;
        if (danmakuController == null) return;
        configureDanmakuController(danmakuController);
        restoreDanmakuDataSource();
        activateCurrentDanmakuSource(ownerToken);
    }

    public List<androidx.media3.ui.danmaku.Danmaku> getDanmakuItems() {
        if (danmakuController == null || TextUtils.isEmpty(currentDanmakuUrl)
                || !DanmakuUrlPolicy.classify(currentDanmakuUrl).isStatic()) {
            return Collections.emptyList();
        }
        return danmakuController.getItems();
    }

    public long getDanmakuTimeOffsetMs() {
        return danmakuTimeOffsetMs;
    }

    public void setDanmakuTimeOffsetMs(long offsetMs) {
        long clamped = Math.max(-300_000L, Math.min(300_000L, offsetMs));
        if (danmakuTimeOffsetMs == clamped) return;
        danmakuTimeOffsetMs = clamped;
        runDanmakuCallbackOnMain(() -> {
            if (danmakuController != null) setDanmakuConfig(DanmakuSetting.getConfig());
            notifyDanmakuTimeOffsetListeners();
        });
    }

    public void addDanmakuTimeOffsetListener(LongConsumer listener) {
        if (listener == null || !danmakuTimeOffsetListeners.addIfAbsent(listener)) return;
        runDanmakuCallbackOnMain(() -> {
            if (danmakuTimeOffsetListeners.contains(listener)) listener.accept(danmakuTimeOffsetMs);
        });
    }

    public void removeDanmakuTimeOffsetListener(LongConsumer listener) {
        if (listener != null) danmakuTimeOffsetListeners.remove(listener);
    }

    public DanmakuConfig getDanmakuConfig() {
        return DanmakuSetting.getConfig().buildUpon().setTimeOffsetMs(danmakuTimeOffsetMs).build();
    }

    private void notifyDanmakuTimeOffsetListeners() {
        runDanmakuCallbackOnMain(() -> {
            long current = danmakuTimeOffsetMs;
            for (LongConsumer listener : danmakuTimeOffsetListeners) listener.accept(current);
        });
    }

    private static void runDanmakuCallbackOnMain(Runnable callback) {
        if (Looper.myLooper() == Looper.getMainLooper()) callback.run();
        else App.post(callback);
    }

    private void onDanmakuTypefaceLoaded(String fontKey, Typeface typeface) {
        if (typeface == null) return;
        runDanmakuCallbackOnMain(() -> {
            if (!TextUtils.equals(fontKey, DanmakuSetting.getFontKey()) || danmakuController == null) return;
            DanmakuConfig current = danmakuController.getConfig();
            if (current != null) danmakuController.setConfig(current.buildUpon().setTypeface(typeface).build());
        });
    }

    private void resetDanmakuTimeOffset() {
        setDanmakuTimeOffsetMs(0L);
    }

    private void configureDanmakuController(DanmakuController controller) {
        if (controller == null) return;
        controller.setOkHttpClient(OkHttp.player());
        controller.setConfig(getDanmakuConfig());
        controller.setEnabled(DanmakuSetting.isShow());
        controller.setListener(new DanmakuController.Listener() {
            @Override
            public void onLoadCompleted(Uri uri, int count) {
                logDanmakuLoad("completed", uri, count, null);
                finishDanmakuLoad(uri);
            }

            @Override
            public void onLoadError(Uri uri, IOException error) {
                logDanmakuLoad("error", uri, -1, error);
                finishDanmakuLoad(uri);
            }
        });
    }

    private void restoreDanmakuDataSource() {
        if (danmakuController == null || TextUtils.isEmpty(currentDanmakuUrl)) return;
        if (isStaleBundleDanmaku(currentDanmakuUrl)) {
            clearDanmaku("stale_bundle_source");
            return;
        }
        if (!DanmakuUrlPolicy.classify(currentDanmakuUrl).isStatic()) return;
        loadingDanmakuKey = currentDanmakuKey;
        danmakuLoadStartedAtMs = SystemClock.elapsedRealtime();
        danmakuLoadInProgress = true;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "restore controller %s key=%s", DanmakuUrlPolicy.logSummary(currentDanmakuUrl), summarizeUrl(currentDanmakuKey));
        danmakuController.setDataSource(Uri.parse(currentDanmakuUrl));
    }

    public void setDanmakuConfig(DanmakuConfig config) {
        if (danmakuController != null && config != null) {
            danmakuController.setConfig(config.buildUpon().setTimeOffsetMs(danmakuTimeOffsetMs).build());
        }
    }

    public void setDanmakuEnabled(boolean enabled) {
        if (danmakuController != null) danmakuController.setEnabled(enabled);
        if (!enabled) {
            nextDanmakuSourceOwnerToken();
            stopSpiderDanmakuSession("hidden");
            stopLiveDanmakuSession("hidden");
        } else {
            long ownerToken = nextDanmakuSourceOwnerToken();
            if (danmakuForeground && DanmakuSetting.isShow()) activateCurrentDanmakuSource(ownerToken);
            else {
                stopSpiderDanmakuSession("hidden");
                stopLiveDanmakuSession("hidden");
            }
        }
    }

    public void setDanmakuForeground(boolean foreground) {
        if (danmakuForeground == foreground) return;
        danmakuForeground = foreground;
        if (!foreground) {
            nextDanmakuSourceOwnerToken();
            stopSpiderDanmakuSession("background");
            stopLiveDanmakuSession("background");
            discardLiveDanmakuPending();
            if (danmakuController != null) danmakuController.clearLiveItems();
        } else if (DanmakuSetting.isShow()) {
            activateCurrentDanmakuSource(nextDanmakuSourceOwnerToken());
        } else {
            nextDanmakuSourceOwnerToken();
            stopSpiderDanmakuSession("hidden");
            stopLiveDanmakuSession("hidden");
        }
    }

    public void setPlaybackForeground(boolean foreground) {
        playbackForeground = foreground;
        if (!foreground || pendingExoDecoderResourceRecovery == null) return;
        ExoDecoderResourceRecovery recovery = pendingExoDecoderResourceRecovery;
        pendingExoDecoderResourceRecovery = null;
        scheduleExoDecoderResourceRecovery(recovery, "foreground");
    }

    public void sendDanmaku(String text) {
        if (danmakuController != null) danmakuController.sendNow(text);
    }

    public String setSpeed(float speed) {
        speedToggleState.clear();
        return applySpeed(speed);
    }

    private String applySpeed(float speed) {
        if (!player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) return getSpeedText();
        RealtimeSubtitleController realtime = RealtimeSubtitleController.get();
        if (Math.abs(speed - 1f) > 0.001f && (realtime.isEnabled() || realtime.isPreparing())) {
            realtime.disable();
            Notify.show(R.string.subtitle_realtime_speed_disabled);
        }
        if (Math.abs(speed - userPlaybackSpeed) >= 0.001f) {
            invalidatePlaybackProfileAssessments(
                    PlaybackProfileAbCoordinator.InvalidationReason.USER_SPEED);
        }
        userPlaybackSpeed = speed;
        resetNetworkProtectionSession("user-speed");
        if (Math.abs(speed - 1f) < 0.001f) scheduleNetworkProtection(0);
        return getSpeedText();
    }

    private void applyEffectiveSpeed(float speed, String reason) {
        if (player == null || !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
            logNetworkGuard("apply skipped reason=" + reason + " player=" + (player != null)
                    + " command=" + (player != null && player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)));
            return;
        }
        float current = player.getPlaybackParameters().speed;
        if (Math.abs(speed - userPlaybackSpeed) >= 0.001f) {
            invalidatePlaybackProfileAssessments(
                    PlaybackProfileAbCoordinator.InvalidationReason
                            .SPEED_RESCUE_CONFOUND);
        }
        logNetworkGuard(String.format(java.util.Locale.US,
                "apply request reason=%s requested=%.3f current=%.3f user=%.3f state=%d playing=%s loading=%s",
                reason, speed, current, userPlaybackSpeed, player.getPlaybackState(), player.isPlaying(), player.isLoading()));
        if (prepareExoAudioForSpeed(speed, current, reason)) return;
        if (Math.abs(current - speed) < 0.001f) return;
        player.setPlaybackParameters(player.getPlaybackParameters().withSpeed(speed));
        logNetworkGuard(String.format(java.util.Locale.US,
                "apply result reason=%s requested=%.3f actual=%.3f", reason, speed, player.getPlaybackParameters().speed));
        PlaybackTrace.log("exo-network-protection", playbackTrace.current(), "speed %.3f->%.3f reason=%s user=%.2f", current, speed, reason, userPlaybackSpeed);
    }

    private boolean prepareExoAudioForSpeed(float speed, float current, String reason) {
        if (!(engine instanceof ExoPlayerEngine exo)) return false;
        Player expectedPlayer = player;
        if (exo.applyPlaybackParametersForSpeed(player.getPlaybackParameters().withSpeed(speed), () -> {
            if (player != expectedPlayer || engine != exo) return;
            userPlaybackSpeed = player.getPlaybackParameters().speed;
            networkProtectionSpeed = 1f;
            Notify.show(R.string.error_play_stage_audio_output);
        })) return true;
        exo.setPlaybackSpeed(speed);
        // Tunneling remains the existing shared audio/video contract, outside this audio-only seam.
        if (speedChangeAudioRebuildInProgress || Math.abs(speed - 1f) < 0.001f
                || Math.abs(current - 1f) >= 0.001f
                || player.getPlaybackState() != Player.STATE_READY) return false;
        AudioPlaybackDiagnostics.OutputMode mode = getAudioPlaybackDiagnostics().outputMode();
        if (mode != AudioPlaybackDiagnostics.OutputMode.PASSTHROUGH
                && mode != AudioPlaybackDiagnostics.OutputMode.COMPRESSED_DIRECT) return false;
        // Non-tunneled PCM/FFmpeg outputs never need the old whole-player rebuild.
        if (!exo.isTunnelingEnabledForSession()) return false;
        speedChangeAudioRebuildInProgress = true;
        try {
            PlaybackTrace.log("exo-audio-direct", playbackTrace.current(),
                    "speed %.3f->%.3f reason=%s rebuild=pcm tunnel=true", current, speed, reason);
            rebuildAudioPipeline();
        } finally {
            speedChangeAudioRebuildInProgress = false;
        }
        return false;
    }

    private void resetNetworkProtectionSession(String reason) {
        App.removeCallbacks(networkProtectionRunnable);
        networkProtectionController.reset();
        networkProtectionTrend.reset();
        networkProtectionState = ExoNetworkGuardController.State.NORMAL;
        networkProtectionTier = ExoNetworkGuardController.ProtectionTier.NONE;
        networkProtectionReason = reason;
        networkProtectionSpeed = 1f;
        networkProtectionSupportedSpeed = 1f;
        networkProtectionMediaBitrate = 0;
        networkProtectionExperimentToken = null;
        if (isExo() && exoSpeedRestoreState.deferSpeed(userPlaybackSpeed)) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "exo speed deferred target=%.2f reason=%s", userPlaybackSpeed, reason);
        } else {
            applyEffectiveSpeed(userPlaybackSpeed, reason);
        }
    }

    private ExoNetworkGuardEligibility.Decision getNetworkProtectionEligibility() {
        AudioPlaybackDiagnostics.OutputMode audioOutputMode = getAudioPlaybackDiagnostics()
                .outputMode();
        return ExoNetworkGuardEligibility.resolve(new ExoNetworkGuardEligibility.Request(
                ExoPerformanceSetting.isNetworkProtectionEnabled()
                        && experimentAllowed(
                        PlaybackExperimentPolicy.Action.EXO_NETWORK_SPEED),
                player != null && isExo(),
                isVod(),
                Math.abs(userPlaybackSpeed - 1f) < 0.001f,
                player != null && player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH),
                PlayerSetting.isTunnel(),
                audioOutputMode));
    }

    private void scheduleNetworkProtection(long delayMs) {
        App.removeCallbacks(networkProtectionRunnable);
        ExoNetworkGuardEligibility.Decision eligibility = getNetworkProtectionEligibility();
        AudioPlaybackDiagnostics.OutputMode audioOutputMode = getAudioPlaybackDiagnostics()
                .outputMode();
        logNetworkGuard("schedule delay=" + delayMs + " eligible=" + eligibility.eligible()
                + " reason=" + eligibility.reason() + " exo=" + isExo() + " vod=" + isVod()
                + " userSpeed=" + userPlaybackSpeed + " tunnel=" + PlayerSetting.isTunnel()
                + " configuredPassthrough=" + PlayerSetting.isAudioPassThrough(PlayerSetting.EXO)
                + " audioOutput=" + audioOutputMode
                + " state=" + (player == null ? -1 : player.getPlaybackState())
                + " playing=" + (player != null && player.isPlaying()));
        if (!eligibility.eligible()) {
            if (networkProtectionSpeed < 0.999f) resetNetworkProtectionSession(eligibility.reason());
            else {
                networkProtectionState = ExoNetworkGuardController.State.NORMAL;
                networkProtectionTier = ExoNetworkGuardController.ProtectionTier.NONE;
                networkProtectionReason = eligibility.reason();
            }
            return;
        }
        if (player.getPlaybackState() != Player.STATE_READY || !player.isPlaying()) return;
        networkProtectionExperimentToken = playbackExperimentCoordinator.capture(
                PlaybackExperimentPolicy.Action.EXO_NETWORK_SPEED);
        App.post(networkProtectionRunnable, delayMs);
    }

    private void evaluateNetworkProtection() {
        if (player == null) return;
        if (!playbackExperimentCoordinator.isCurrent(
                networkProtectionExperimentToken)
                || !experimentAllowed(
                PlaybackExperimentPolicy.Action.EXO_NETWORK_SPEED)) {
            resetNetworkProtectionSession("experiment-disabled");
            return;
        }
        ExoNetworkGuardEligibility.Decision eligibility = getNetworkProtectionEligibility();
        boolean eligible = eligibility.eligible();
        long nowMs = SystemClock.elapsedRealtime();
        boolean ready = player.getPlaybackState() == Player.STATE_READY;
        boolean playing = player.isPlaying();
        boolean loading = player.isLoading();
        long bufferedMs = Math.max(0, player.getTotalBufferedDuration());
        networkProtectionTrend.observe(
                nowMs,
                bufferedMs,
                eligible && ready && playing,
                loading);
        ForwardBufferTrend.Snapshot trend = networkProtectionTrend.snapshot();
        PlaybackAnalyticsListener.Snapshot analytics = PlaybackAnalyticsListener.getSnapshot();
        PlaybackAnalyticsListener.DisplayMediaBitrateEstimate media = PlaybackAnalyticsListener.getDisplayMediaBitrateEstimate(getVideoFormat());
        boolean networkEstimateKnown = isTrustedNetworkEstimate(analytics, media);
        float networkSupportedSpeed = networkEstimateKnown ? Math.min(2f, analytics.bandwidthEstimate() * 0.90f / media.bitrateBitsPerSecond()) : 1f;
        long safeBufferMs = getNetworkProtectionSafeBufferMs();
        float previousEffectiveSpeed = getEffectiveSpeed();
        ExoNetworkGuardController.State previousState = networkProtectionState;
        ExoNetworkGuardController.ProtectionTier previousTier = networkProtectionTier;
        ExoNetworkGuardController.Decision decision = networkProtectionController.evaluate(new ExoNetworkGuardController.Input(
                nowMs,
                eligible,
                ready,
                playing,
                loading,
                bufferedMs,
                trend.known(),
                trend.slopeMsPerSecond(),
                trend.fastSlopeMsPerSecond(),
                trend.slowSlopeMsPerSecond(),
                trend.windowMs(),
                analytics.rebufferCount(),
                previousEffectiveSpeed,
                ExoPerformanceSetting.getNetworkProtectionMinimumSpeed(),
                safeBufferMs,
                networkEstimateKnown,
                networkSupportedSpeed));
        logNetworkGuard(String.format(java.util.Locale.US,
                "evaluate eligible=%s ready=%s playing=%s loading=%s buffered=%d safe=%d trendKnown=%s slope=%d fast=%d slow=%d window=%d rebuffer=%d current=%.3f networkKnown=%s networkSupported=%.3f decision=%s tier=%s reason=%s changed=%s target=%.3f supported=%.3f raw=%.3f calculated=%.3f tte=%d ttr=%d requiredSlew=%.4f appliedSlew=%.4f feasible=%s",
                eligible, ready, playing, loading, bufferedMs, safeBufferMs, trend.known(), trend.slopeMsPerSecond(),
                trend.fastSlopeMsPerSecond(), trend.slowSlopeMsPerSecond(), trend.windowMs(), analytics.rebufferCount(),
                getEffectiveSpeed(), networkEstimateKnown, networkSupportedSpeed, decision.state(), decision.tier(), decision.reason(),
                decision.changed(), decision.targetSpeed(), decision.supportedSpeed(), decision.rawTargetSpeed(),
                decision.calculatedTargetSpeed(), decision.timeToEmptyMs(), decision.timeToReserveMs(),
                decision.requiredSlewPerSecond(), decision.appliedSlewPerSecond(), decision.rampFeasible()));
        networkProtectionState = decision.state();
        networkProtectionTier = decision.tier();
        networkProtectionReason = decision.reason();
        networkProtectionSpeed = decision.targetSpeed();
        networkProtectionSupportedSpeed = decision.supportedSpeed();
        networkProtectionMediaBitrate = media.bitrateBitsPerSecond();
        if (decision.changed()) applyEffectiveSpeed(networkProtectionSpeed, "guard-" + decision.reason());
        PlaybackTelemetry.DecisionOutcome telemetryOutcome = decision.changed()
                ? PlaybackTelemetry.DecisionOutcome.APPLIED
                : !eligible || !ready || !playing
                ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                : PlaybackTelemetry.DecisionOutcome.HELD;
        playbackTelemetryCoordinator.publishDecision(playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.NETWORK_PROTECTION,
                        telemetryOutcome,
                        previousState.name().toLowerCase(java.util.Locale.US),
                        decision.state().name().toLowerCase(java.util.Locale.US),
                        networkProtectionState.name().toLowerCase(java.util.Locale.US),
                        decision.reason(),
                        telemetryOutcome == PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                                ? eligibility.reason() : telemetryOutcome == PlaybackTelemetry.DecisionOutcome.HELD ? "no-change" : "none",
                        List.of(
                                PlaybackTelemetry.DecisionInput.bool("eligible", eligible, PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("ready", ready, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("playing", playing, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("loading", loading, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.number("buffered_ms", bufferedMs, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.number("safe_buffer_ms", safeBufferMs, PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH),
                                networkEstimateKnown ? PlaybackTelemetry.DecisionInput.number("bandwidth_bps", analytics.bandwidthEstimate(), PlaybackAutoContext.ValueSource.ESTIMATOR, PlaybackAutoContext.Confidence.MEDIUM) : PlaybackTelemetry.DecisionInput.unknown("bandwidth_bps"),
                                media.bitrateBitsPerSecond() > 0 ? PlaybackTelemetry.DecisionInput.number("media_bitrate_bps", media.bitrateBitsPerSecond(), PlaybackAutoContext.ValueSource.ESTIMATOR, telemetryConfidence(media.confidence())) : PlaybackTelemetry.DecisionInput.unknown("media_bitrate_bps"),
                                PlaybackTelemetry.DecisionInput.number("rebuffer_count", analytics.rebufferCount(), PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                trend.known() ? PlaybackTelemetry.DecisionInput.number("buffer_slope_msps", trend.slopeMsPerSecond(), PlaybackAutoContext.ValueSource.ESTIMATOR, PlaybackAutoContext.Confidence.MEDIUM) : PlaybackTelemetry.DecisionInput.unknown("buffer_slope_msps"),
                                PlaybackTelemetry.DecisionInput.decimal("current_speed", previousEffectiveSpeed, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.decimal("target_speed", decision.targetSpeed(), PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH))),
                nowMs);
        if (decision.changed() || previousState != networkProtectionState || previousTier != networkProtectionTier) {
            PlaybackTrace.log("exo-network-protection", playbackTrace.current(), "state=%s tier=%s reason=%s speed=%.3f supported=%.3f rawTarget=%.3f target=%.3f floor=%.2f buffered=%d safe=%d tte=%d ttr=%d requiredSlew=%.4f appliedSlew=%.4f feasible=%s loading=%s slope=%d fast=%d slow=%d window=%d rebuffer=%d networkKnown=%s networkSupported=%.3f route=%s",
                    networkProtectionState, networkProtectionTier, networkProtectionReason, networkProtectionSpeed, decision.supportedSpeed(), decision.rawTargetSpeed(), decision.calculatedTargetSpeed(), ExoPerformanceSetting.getNetworkProtectionMinimumSpeed(),
                    player.getTotalBufferedDuration(), decision.safeBufferMs(), decision.timeToEmptyMs(), decision.timeToReserveMs(), decision.requiredSlewPerSecond(), decision.appliedSlewPerSecond(), decision.rampFeasible(),
                    player.isLoading(), trend.slopeMsPerSecond(), trend.fastSlopeMsPerSecond(), trend.slowSlopeMsPerSecond(), trend.windowMs(), analytics.rebufferCount(), networkEstimateKnown, networkSupportedSpeed, getEffectivePlaybackRoute().route());
        }
        if (eligible && player.getPlaybackState() == Player.STATE_READY && player.isPlaying()) scheduleNetworkProtection(getNetworkProtectionEvaluationDelayMs());
    }

    private long getNetworkProtectionEvaluationDelayMs() {
        return switch (networkProtectionState) {
            case WARNING, PROTECT, RECOVERY -> ExoNetworkGuardController.CONTROL_INTERVAL_MS;
            case NORMAL, UNSUSTAINABLE -> ExoNetworkGuardController.OBSERVE_INTERVAL_MS;
        };
    }

    private long getNetworkProtectionSafeBufferMs() {
        PlaybackRoute.Resolution route = getEffectivePlaybackRoute();
        return ExoNetworkGuardBufferPolicy.resolve(route.loopback(), ExoPerformanceSetting.getRebufferMs());
    }

    private boolean isTrustedNetworkEstimate(PlaybackAnalyticsListener.Snapshot analytics, PlaybackAnalyticsListener.DisplayMediaBitrateEstimate media) {
        if (analytics.bandwidthEstimate() <= 0 || media.bitrateBitsPerSecond() <= 0) return false;
        if ("unknown".equals(media.source()) || "low".equals(media.confidence()) || "unknown".equals(media.confidence())) return false;
        return getEffectivePlaybackRoute().route() == PlaybackRoute.DIRECT_REMOTE_HTTP;
    }

    public String addSpeed() {
        return setSpeed(nextPresetSpeed());
    }

    public String addSpeed(float value) {
        return setSpeed(Math.min(getSpeed() + value, 5));
    }

    public String subSpeed(float value) {
        return setSpeed(Math.max(getSpeed() - value, 0.25f));
    }

    public String toggleSpeed() {
        return toggleSpeed(1.0f, 1.0f);
    }

    public String toggleSpeed(float normalSpeed) {
        return toggleSpeed(normalSpeed, PlayerSetting.getDefaultSpeed());
    }

    private String toggleSpeed(float normalSpeed, float fallbackSpeed) {
        if (!player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) return getSpeedText();
        return applySpeed(speedToggleState.next(getSpeed(), normalSpeed, PlayerSetting.getSpeed(), fallbackSpeed));
    }

    static final class SpeedToggleState {

        private static final float EPSILON = 0.001f;
        private float restoreSpeed = Float.NaN;

        float next(float currentSpeed, float normalSpeed, float fastSpeed, float fallbackSpeed) {
            if (isClose(currentSpeed, fastSpeed)) {
                float target = isValid(restoreSpeed) ? restoreSpeed : restoreSpeed(normalSpeed, fastSpeed, fallbackSpeed);
                clear();
                return target;
            }
            restoreSpeed = restoreSpeed(normalSpeed, fastSpeed, fallbackSpeed);
            return fastSpeed;
        }

        void clear() {
            restoreSpeed = Float.NaN;
        }

        private static float restoreSpeed(float normalSpeed, float fastSpeed, float fallbackSpeed) {
            if (isValid(normalSpeed) && !isClose(normalSpeed, fastSpeed)) return normalSpeed;
            if (isValid(fallbackSpeed) && !isClose(fallbackSpeed, fastSpeed)) return fallbackSpeed;
            return 1.0f;
        }

        private static boolean isClose(float first, float second) {
            return Math.abs(first - second) < EPSILON;
        }

        private static boolean isValid(float speed) {
            return speed > 0 && !Float.isNaN(speed) && !Float.isInfinite(speed);
        }
    }

    static final class ExoSpeedRestoreState {

        private int generation = -1;
        private float targetSpeed = Float.NaN;

        float beginPrepare(int generation, float desiredSpeed) {
            this.generation = generation;
            this.targetSpeed = desiredSpeed;
            return 1.0f;
        }

        void cancelPrepare(int generation) {
            if (this.generation == generation) this.generation = -1;
        }

        boolean deferSpeed(float speed) {
            if (!hasDeferredSpeed()) return false;
            targetSpeed = speed;
            return true;
        }

        float effectiveSpeed(float actualSpeed) {
            return hasDeferredSpeed() ? targetSpeed : actualSpeed;
        }

        float takeReadySpeed(int generation) {
            if (!isPending() || this.generation != generation) return Float.NaN;
            float speed = targetSpeed;
            clear();
            return speed;
        }

        void clear() {
            generation = -1;
            targetSpeed = Float.NaN;
        }

        private boolean hasDeferredSpeed() {
            return !Float.isNaN(targetSpeed);
        }

        private boolean isPending() {
            return generation >= 0 && hasDeferredSpeed();
        }
    }

    private float nextPresetSpeed() {
        float speed = getSpeed();
        for (float preset : SPEED_PRESETS) if (speed < preset - 0.01f) return preset;
        return SPEED_PRESETS[0];
    }

    /**
     * 用户/界面选轨入口。
     *
     * <p>字幕相关的手动选择优先于自动匹配：用户点了别的字幕或关掉字幕，就不能再被
     * 后到的自动目标覆盖，所以这里先丢掉待确认登记。音轨/视轨选择不动字幕登记，
     * 免得无关操作中断正在进行的字幕匹配。
     */
    public void setTrack(List<Track> tracks) {
        if (tracks != null && containsSubtitleTrack(tracks)) {
            clearPendingSubtitleApply();
            stopSubtitleTranslation();
            subtitleSelectionRevision++;
            if (engine != null) engine.cancelPendingSubtitleSelection();
        }
        applyTrackSelection(tracks);
    }

    private static boolean containsSubtitleTrack(List<Track> tracks) {
        for (Track track : tracks) if (track != null && track.getType() == C.TRACK_TYPE_TEXT) return true;
        return false;
    }

    /** 内部选轨通道：不清待确认登记，自动匹配的两阶段确认依赖它。 */
    private void applyTrackSelection(List<Track> tracks) {
        mpvExplicitSubtitlePreference = hasRequestedSubtitle(tracks);
        if (mpvExplicitSubtitlePreference && engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) {
            mpv.retainSubtitleSurfaceForCurrentItem();
        }
        if (!tracks.isEmpty()) engine.setTrack(tracks);
    }

    public void setSecondarySubtitleTrack(Track track) {
        stopSubtitleTranslation();
        secondarySubtitleRevision++;
        if (track != null && !track.isDisabled()
                && engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) {
            mpv.retainSubtitleSurfaceForCurrentItem();
        }
        if (engine != null) engine.setSecondarySubtitleTrack(track);
    }

    /** Ensures the next user-selected episode starts despite the separate auto-advance preference. */
    public void requestManualEpisodeStart() {
        manualEpisodeStartExpiresAt = SystemClock.elapsedRealtime() + 60_000L;
    }

    private boolean consumeManualEpisodeStart(boolean requestedPlayWhenReady) {
        long expiresAt = manualEpisodeStartExpiresAt;
        manualEpisodeStartExpiresAt = 0;
        return requestedPlayWhenReady || expiresAt > 0 && SystemClock.elapsedRealtime() <= expiresAt;
    }

    public void play() {
        startNativeAudioSession(true);
        player.play();
        timeshift.onPlaybackPlayStateChanged(true, player.isPlaying());
    }

    public void pause() {
        invalidatePlaybackProfileAssessments(
                PlaybackProfileAbCoordinator.InvalidationReason.PAUSED);
        player.pause();
        timeshift.onPlaybackPlayStateChanged(false, false);
        stopNativeAudioSession();
    }

    public void stop() {
        timeshift.clear();
        stopSubtitlePlayback();
        stopNativeAudioSession();
        clearDanmaku("stop");
        engine.stop();
        stopParse();
    }

    public void clearMediaItems() {
        timeshift.clear();
        stopSubtitlePlayback();
        engine.cancelPendingPrepare();
        stopNativeAudioSession();
        clearDanmaku("clear_media_items");
        mpvAutoGpuPinnedForSession = false;
        player.clearMediaItems();
    }

    public boolean isRepeatOne() {
        return engine.isRepeatOne();
    }

    public void setRepeatOne(boolean repeat) {
        engine.setRepeatOne(repeat);
    }

    private boolean nextEpisodeSeekPending;

    public boolean takeNextEpisodeSeekPending() {
        boolean pending = nextEpisodeSeekPending;
        nextEpisodeSeekPending = false;
        return pending;
    }

    public boolean hasRenderedVodFrame() {
        if (engine instanceof ExoPlayerEngine exo) return exo.hasRenderedVodFrame();
        return engine instanceof MpvPlayerEngine mpv && mpv.hasSubmittedVideoFrame();
    }

    public void seekTo(long time) {
        mediaSession.beforeSeek(Math.max(0L, time));
        if (timeshift.isActive()) {
            nextEpisodeSeekPending = true;
            long now = SystemClock.elapsedRealtime();
            invalidatePlaybackProfileAssessments(PlaybackProfileAbCoordinator.InvalidationReason.USER_SEEK);
            rtspLiveLagController.onUserSeek(playbackAutoSession, now);
            ijkRealtimeRecoveryController.onUserSeek(playbackAutoSession, now);
            ijkDecodePressureController.onUserSeek(playbackAutoSession, now);
            resetNetworkProtectionSession("user-seek");
            timeshift.seekTo(time);
            return;
        }
        nextEpisodeSeekPending = true;
        long now = SystemClock.elapsedRealtime();
        invalidatePlaybackProfileAssessments(
                PlaybackProfileAbCoordinator.InvalidationReason.USER_SEEK);
        rtspLiveLagController.onUserSeek(playbackAutoSession, now);
        ijkRealtimeRecoveryController.onUserSeek(playbackAutoSession, now);
        ijkDecodePressureController.onUserSeek(playbackAutoSession, now);
        resetNetworkProtectionSession("user-seek");
        if (isExo()) {
            PlaybackAnalyticsListener.onUserSeekRequested(
                    player.getCurrentPosition(),
                    time,
                    player.getPlaybackState(),
                    player.getBufferedPosition(),
                    player.getTotalBufferedDuration(),
                    player.isLoading(),
                    player.isPlaying());
        }
        player.seekTo(time);
        cancelBufferingStallWatchdog();
        armBufferingStallWatchdog();
    }

    public long getTextOffsetMs() {
        if (player.isCommandAvailable(Player.COMMAND_GET_TEXT_OFFSET)) return player.getTextOffsetMs();
        return 0;
    }

    public void setTextOffsetMs(long offsetMs) {
        if (player.isCommandAvailable(Player.COMMAND_SET_TEXT_OFFSET)) player.setTextOffsetMs(offsetMs);
    }

    public long getAudioOffsetMs() {
        if (player.isCommandAvailable(Player.COMMAND_GET_AUDIO_OFFSET)) return player.getAudioOffsetMs();
        return 0;
    }

    public void setAudioOffsetMs(long offsetMs) {
        if (player.isCommandAvailable(Player.COMMAND_SET_AUDIO_OFFSET)) player.setAudioOffsetMs(offsetMs);
    }

    public void reset() {
        App.removeCallbacks(runnable);
        cancelBufferingStallWatchdog();
        boolean activePlayback = player != null
                && player.getPlaybackState() == Player.STATE_READY
                && player.getPlayWhenReady();
        if (activePlayback) scheduleNetworkProtection(0);
        else resetNetworkProtectionSession("reset");
        retry = 0;
        localProxyRetry = 0;
        transientSourceRetry = 0;
        resetPlayerFallback();
        hardDecodeSwitchRetryArmed = false;
        clearPendingSwitchRestore();
    }

    public void clear() {
        resetKnownDuration();
        timeshift.clear();
        stopSubtitlePlayback();
        prepareSeq++;
        if (engine != null) engine.cancelPendingPrepare();
        lutApplySeq++;
        clearExoDecoderResourceRecovery(true);
        resetNetworkProtectionSession("clear");
        resetMpvOutputRuntime();
        closeMultiThreadProxyRegistration();
        spec = null;
        // 待恢复字幕是绑定「下一次起播」的一次性登记。若那次起播被提前拦下
        // （DRM 不支持、阅读器路由、地址为空），登记会留在这里；不清掉的话
        // 会被后续某次无关起播（例如音频迷你播放器）取走并挂上。
        pendingRestoreSub = null;
        // 切集换媒体后，上一条字幕的待确认登记与它的到期检查都不该再落地。
        clearPendingSubtitleApply();
        clearPendingSwitchRestore();
        clearDanmaku("clear");
        lutAppliedForItem = false;
        lutApplyInProgress = false;
        lutPipelineReadyForItem = false;
        lutPipelinePrepareInProgress = false;
        parseHealthRecorded = false;
        parseHealthStartedAt = 0;
        pendingLutPreview = false;
        waitingLutBeforePlay = false;
        clearLutWarmupRecovery();
        endPlaybackTelemetrySession("clear");
        playbackBufferingTracker.reset();
        clearPlaybackAutoContext();
        playbackTrace.clear();
        lastLoggedRouteTraceId = PlaybackTrace.NONE;
    }

    public void resetTrack() {
        stopSubtitleTranslation();
        subtitleSelectionRevision++;
        if (engine != null) engine.cancelPendingSubtitleSelection();
        engine.resetTrack();
    }

public void resetTrack(int type) {
        engine.resetTrack(type);
    }

    public void disableSubtitleTrackForRealtime() {
        if (player == null || engine == null) return;
        if (isExo() && realtimeSubtitleTrackSelection == null) realtimeSubtitleTrackSelection = player.getTrackSelectionParameters();
        setTrack(Collections.singletonList(Track.disabled(C.TRACK_TYPE_TEXT, "")));
    }

    public void restoreSubtitleTrackAfterRealtime() {
        if (player == null || engine == null) {
            realtimeSubtitleTrackSelection = null;
            return;
        }
        if (isExo() && realtimeSubtitleTrackSelection != null) player.setTrackSelectionParameters(realtimeSubtitleTrackSelection);
        realtimeSubtitleTrackSelection = null;
    }

    public void rebuildAudioPipeline() {
        if (!isExo() || spec == null || spec.getUrl() == null || engine == null || player == null) return;
        PlaySpec target = spec;
        long position = isLive() ? C.TIME_UNSET : Math.max(0, getPosition());
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        mediaSignals.detachPipeline();
        mediaSession.reset(position == C.TIME_UNSET ? 0L : position,
                PlaybackMediaSignalHub.ResetReason.ENGINE_REBUILD);
        ++prepareSeq;
        App.removeCallbacks(runnable);
        rebuildPlayer();
        playWhenReady = wasPlayWhenReady;
        setDanmakus(target.getDanmakus());
        prepareLutPipeline();
        initTrack = false;
        waitingLutBeforePlay = false;
        applySubtitleStyle();
        startWithProxy(target, position, wasPlayWhenReady);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
        App.post(runnable, Constant.TIMEOUT_PLAY);
        callback.onPrepare();
    }

    public void restoreVideoTrack() {
        if (engine != null) engine.restoreVideoTrack();
    }

    public void toggleDecode() {
        mpvSoftwareFallback.manualSelection();
        beginIjkRuntimeManualOverride();
        int previousDecode = engine.getDecode();
        int next = engine.isHard() ? PlayerEngine.SOFT : PlayerEngine.HARD;
        boolean resetVideoSurface = playerType == PlayerSetting.EXO && next == PlayerEngine.HARD;
        hardDecodeSwitchRetryArmed = next == PlayerEngine.HARD;
        beginPlaybackTrace("switch-decode");
        // The control bar's decode button is the primary manual soft/hard switch, so it must be
        // attributable like every other switch. switchDecode(…) logs for the source-refresh path
        // only; without this line the most common manual switch produced no switch-cause row at all.
        logSwitchCause("decode", "user-choice", playerType, playerType,
                previousDecode, next, false, getPosition());
        engine.setDecode(next);
        if (engine instanceof ExoPlayerEngine exo) {
            exo.prepareFrameSchedulingForNextPlayback();
        }
        rebuildPlayer(resetVideoSurface);
        setMediaItem();
    }

    /**
     * Hard decode registers hardware decoders exclusively, so on a device without a
     * hardware decoder for the stream's codec the session runs on platform software
     * decoders while the OSD still reports hardware decode, and the soft-decode
     * tuning plus the matching renderer set stay inactive. Two states are answered
     * here with one software switch per playback request: a video track that no
     * renderer can decode, and a video track whose codec has no hardware decoder.
     * ExoPlayer drops the first kind silently and keeps playing audio and subtitles
     * over the cover image, so neither state is visible as an error.
     */
    private void maybeFallbackToSoftDecode(Tracks tracks) {
        if (softDecodeFallbackAttempted) return;
        if (engine == null || !isExo() || !engine.isHard()) return;
        if (!PlaybackPerformanceSetting.isDecoderFallbackEnabled()) return;
        if (!needsSoftDecode(tracks)) return;
        softDecodeFallbackAttempted = true;
        PlaybackTrace.log("switch-decode", playbackTrace.current(), "auto software mode: hard decode has no hardware video path");
        App.post(this::fallbackToSoftDecode);
    }

    /**
     * True when hard decode cannot serve the video track with a hardware decoder. The video track
     * playback actually selected decides whenever a renderer selected one, and the whole-set
     * "nothing is decodable at all" state is the only other proof. A container may carry several
     * video track groups, so an undecodable or software-only group that is not the one playing is
     * not evidence that the playing track has no hardware path.
     */
    private static boolean needsSoftDecode(Tracks tracks) {
        if (tracks == null || tracks.isEmpty()) return false;
        Format selected = getSelectedFormat(tracks, C.TRACK_TYPE_VIDEO);
        if (selected != null) return !ExoUtil.hasHardwareVideoDecoder(selected.sampleMimeType);
        return hasTrack(tracks, C.TRACK_TYPE_VIDEO) && !hasHandledTrack(tracks, C.TRACK_TYPE_VIDEO);
    }

    private void fallbackToSoftDecode() {
        if (engine == null || !engine.isHard()) return;
        int previousDecode = engine.getDecode();
        hardDecodeSwitchRetryArmed = false;
        beginPlaybackTrace("switch-decode-auto");
        logSwitchCause("decode", "auto-no-hardware-decoder", playerType, playerType,
                previousDecode, PlayerEngine.SOFT, false, getPosition());
        engine.setDecode(PlayerEngine.SOFT);
        if (engine instanceof ExoPlayerEngine exo) {
            exo.prepareFrameSchedulingForNextPlayback();
        }
        rebuildPlayer(false);
        setMediaItem();
    }

    public void switchDecode(PlaySpec freshSpec, long position, float speed, boolean repeat) {
        if (engine == null || player == null || freshSpec == null) return;
        timeshift.clear();
        mpvSoftwareFallback.manualSelection();
        beginIjkRuntimeManualOverride();
        beginPlaybackTrace("switch-decode-fresh");
        int next = engine.isHard() ? PlayerEngine.SOFT : PlayerEngine.HARD;
        logSwitchCause("decode", "user-choice", playerType, playerType, engine.getDecode(), next, false, position);
        boolean resetVideoSurface = playerType == PlayerSetting.EXO && next == PlayerEngine.HARD;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        prepareSeq++;
        resetLutRuntimeState("switch_decode_fresh", true);
        stopNativeAudioSession();
        engine.release();
        spec = freshSpec;
        timeshift.start(spec);
        bindPlaybackTrace();
        hardDecodeSwitchRetryArmed = next == PlayerEngine.HARD;
        engine = buildEngine(playerType, next);
        player = engine.getPlayer();
        playWhenReady = wasPlayWhenReady;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch decode fresh decode=%d position=%d spec=%s", next, position, debugSpec());
        callback.onPlayerRebuild(player, resetVideoSurface);
        setMediaItem(Constant.TIMEOUT_PLAY);
        if (position > 0 && !timeshift.isActive()) seekTo(position);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
    }

    public void switchDecode(Result result, String key, MediaMetadata metadata, boolean useParse, long position, float speed, boolean repeat) {
        if (engine == null || player == null || result == null || result.hasMsg() || result.getRealUrl().isEmpty()) return;
        timeshift.clear();
        mpvSoftwareFallback.manualSelection();
        beginIjkRuntimeManualOverride();
        beginPlaybackTrace("switch-decode-result");
        int next = engine.isHard() ? PlayerEngine.SOFT : PlayerEngine.HARD;
        logSwitchCause("decode", "user-choice", playerType, playerType, engine.getDecode(), next, false, position);
        boolean resetVideoSurface = playerType == PlayerSetting.EXO && next == PlayerEngine.HARD;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        prepareSeq++;
        resetLutRuntimeState("switch_decode_result", true);
        stopNativeAudioSession();
        stopParse();
        engine.release();
        hardDecodeSwitchRetryArmed = next == PlayerEngine.HARD;
        engine = buildEngine(playerType, next);
        player = engine.getPlayer();
        playWhenReady = wasPlayWhenReady;
        callback.onPlayerRebuild(player, resetVideoSurface);
        if (result.needParse() || useParse) {
            pendingSwitchRestore = true;
            pendingSwitchPositionMs = position;
            pendingSwitchSpeed = speed;
            pendingSwitchRepeat = repeat;
            spec = PlaySpec.fromParse(result, key, metadata, useParse);
            timeshift.start(spec);
            bindPlaybackTrace();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch decode fresh parse decode=%d position=%d useParse=%s spec=%s", next, position, useParse, debugSpec());
            startParseJob(result, useParse);
        } else {
            spec = PlaySpec.from(result, key, metadata);
            timeshift.start(spec);
            bindPlaybackTrace();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch decode fresh result decode=%d position=%d spec=%s", next, position, debugSpec());
            setMediaItem(Constant.TIMEOUT_PLAY);
            if (position > 0 && !timeshift.isActive()) seekTo(position);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
        }
    }

    public void togglePlayer() {
        switchPlayerManually(PlayerSetting.nextPlayer(playerType));
    }

    public void switchPlayer(int type) {
        switchPlayer(type, false);
    }

    public void switchPlayerManually(int type) {
        switchPlayer(type, true);
    }

    /**
     * 为即将开始的一次播放切到指定内核（通常来自历史记录里记住的选择）。
     * 与 switchPlayer 不同：这里不保留旧 spec 的进度、也不重新起播旧地址，
     * 因为调用方紧接着就会 start/parse 新地址；只换引擎并记下本次会话内核。
     */
    public void preparePlayer(int type) {
        preparePlayer(type, false);
    }

    /**
     * 自动线路回退需要丢弃失败现场的 renderer/Surface 状态。
     * force 只允许错误恢复路径使用；普通起播保持“同核心不重建”的原有行为。
     *
     * <p>force 同时就是归因信号：只有 onError 重试会传 true，所以原因无需额外参数。
     */
    public void preparePlayer(int type, boolean force) {
        kernelFallbackState.clear();
        int next = resolveAvailablePlayer(PlayerSetting.sanitizePlayer(type));
        PlayerSetting.putActivePlayer(next);
        if (engine == null || player == null || (next == playerType && !force)) return;
        int decode = engine.getDecode();
        int previousType = playerType;
        resetPlayerFallback();
        // Read the position while the old engine is still alive: the switch-cause log below runs
        // after engine.release(), and getPosition() would then report the released player's state
        // instead of where playback actually was when the kernel was swapped.
        long positionBeforeRelease = Math.max(0, getPosition());
        manualPlayerSwitchPending = false;
        beginPlaybackTrace("prepare-player");
        prepareSeq++;
        resetLutRuntimeState("prepare_player", true);
        stopNativeAudioSession();
        stopParse();
        engine.release();
        playerType = next;
        logSwitchCause(force ? "history-kernel-retry-after-error" : "history-kernel-before-play",
                previousType, next, decode, decode, true, positionBeforeRelease);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "prepare player type=%d decode=%d", next, decode);
        engine = buildEngine(playerType, sanitizeDecode(decode));
        player = engine.getPlayer();
        // Keep the previous ownership key until the UI has rebound the replacement
        // player. Clearing it first makes isOwner() fail and skips setRender(),
        // leaving PlayerView attached to the released player while audio continues.
        callback.onPlayerRebuild(player, force);
        spec = null;
        clearPendingSwitchRestore();
    }

    public void switchPlayer(int type, PlaySpec freshSpec, long position, float speed, boolean repeat) {
        kernelFallbackState.clear();
        if (engine == null || player == null || freshSpec == null) return;
        timeshift.clear();
        beginIjkRuntimeManualOverride();
        beginPlaybackTrace("switch-player-fresh");
        type = PlayerSetting.sanitizePlayer(type);
        boolean resetVideoSurface = type != playerType;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        int decode = engine.getDecode();
        prepareSeq++;
        resetLutRuntimeState("switch_player_fresh", true);
        stopNativeAudioSession();
        engine.release();
        playerType = type;
        PlayerSetting.putActivePlayer(type);
        spec = freshSpec;
        timeshift.start(spec);
        bindPlaybackTrace();
        playWhenReady = wasPlayWhenReady;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch player fresh type=%d position=%d spec=%s", type, position, debugSpec());
        engine = buildEngine(playerType, decode);
        player = engine.getPlayer();
        callback.onPlayerRebuild(player, resetVideoSurface);
        setMediaItem(Constant.TIMEOUT_PLAY);
        if (position > 0 && !timeshift.isActive()) seekTo(position);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
    }

    public void switchPlayer(int type, Result result, String key, MediaMetadata metadata, boolean useParse, long position, float speed, boolean repeat) {
        kernelFallbackState.clear();
        // 用户亲手换内核：之前的「实测内核」不能再压着他这次的选择。
        forgetEffectiveKernel();
        if (engine == null || player == null || result == null || result.hasMsg() || result.getRealUrl().isEmpty()) return;
        // 这里只会从用户主动选择内核的路径进入；清掉自动起播设置的会话覆盖，
        // 让后续取址/重建按用户刚选的内核走，而不是继续被旧覆盖拉回 IJK。
        PlayerSetting.clearRuntimePlayerOverride();
        timeshift.clear();
        beginIjkRuntimeManualOverride();
        beginPlaybackTrace("switch-player-result");
        type = PlayerSetting.sanitizePlayer(type);
        manualPlayerSwitchPending = true;
        boolean resetVideoSurface = type != playerType;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        int decode = engine.getDecode();
        int previousType = playerType;
        prepareSeq++;
        resetLutRuntimeState("switch_player_result", true);
        stopNativeAudioSession();
        stopParse();
        engine.release();
        playerType = type;
        PlayerSetting.putActivePlayer(type);
        logSwitchCause("user-choice", previousType, type, decode, decode, true, position);
        engine = buildEngine(playerType, decode);
        player = engine.getPlayer();
        playWhenReady = wasPlayWhenReady;
        callback.onPlayerRebuild(player, resetVideoSurface);
        if (result.needParse() || useParse) {
            pendingSwitchRestore = true;
            pendingSwitchPositionMs = position;
            pendingSwitchSpeed = speed;
            pendingSwitchRepeat = repeat;
            spec = PlaySpec.fromParse(result, key, metadata, useParse);
            timeshift.start(spec);
            bindPlaybackTrace();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch player fresh parse type=%d position=%d useParse=%s spec=%s", type, position, useParse, debugSpec());
            startParseJob(result, useParse);
        } else {
            spec = PlaySpec.from(result, key, metadata);
            timeshift.start(spec);
            bindPlaybackTrace();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch player fresh result type=%d position=%d spec=%s", type, position, debugSpec());
            setMediaItem(Constant.TIMEOUT_PLAY);
            if (position > 0 && !timeshift.isActive()) seekTo(position);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
        }
    }

    /**
     * 用一个新的取流结果顶替「当前这一条」继续播：保持内核与解码不变、保持播放位置。
     *
     * <p>和 {@link #switchPlayer(int, Result, String, MediaMetadata, boolean, long, float, boolean)}
     * 的区别只在「谁发起的」：那个是用户亲手换内核，要作废实测内核记忆、清会话覆盖；
     * 这里是解析规则自己算出了新地址（海阔的 {@code refreshVideoUrl}），
     * 绝不能顺手把内核选择也改掉，否则规则一刷新地址，用户的解码选择就被冲掉了。
     *
     * <p>没有「一边解一边换流」的热替换：引擎会重建，因此有短暂中断，
     * 与自动换源同量级；{@code position} 由调用方给（0 表示从头）。
     */
    public void refreshPlaybackResult(Result result, String key, MediaMetadata metadata, boolean useParse, long position, float speed, boolean repeat) {
        if (engine == null || player == null || result == null || result.hasMsg() || result.getRealUrl().isEmpty()) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "refresh result skip：引擎或结果不可用");
            return;
        }
        timeshift.clear();
        beginPlaybackTrace("refresh-result");
        int decode = engine.getDecode();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        prepareSeq++;
        resetLutRuntimeState("refresh_result", true);
        stopNativeAudioSession();
        stopParse();
        engine.release();
        engine = buildEngine(playerType, decode);
        player = engine.getPlayer();
        playWhenReady = wasPlayWhenReady;
        callback.onPlayerRebuild(player, false);
        if (result.needParse() || useParse) {
            pendingSwitchRestore = true;
            pendingSwitchPositionMs = position;
            pendingSwitchSpeed = speed;
            pendingSwitchRepeat = repeat;
            spec = PlaySpec.fromParse(result, key, metadata, useParse);
            timeshift.start(spec);
            bindPlaybackTrace();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "refresh result parse decode=%d position=%d spec=%s", decode, position, debugSpec());
            startParseJob(result, useParse);
        } else {
            spec = PlaySpec.from(result, key, metadata);
            timeshift.start(spec);
            bindPlaybackTrace();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "refresh result fresh decode=%d position=%d spec=%s", decode, position, debugSpec());
            setMediaItem(Constant.TIMEOUT_PLAY);
            if (position > 0 && !timeshift.isActive()) seekTo(position);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
        }
    }

    private void switchPlayer(int type, boolean manual) {
        kernelFallbackState.clear();
        // 用户亲手选内核＝重新给出意图，之前的「实测内核」不能再压着他的选择。
        if (manual) forgetEffectiveKernel();
        if (engine == null || player == null) return;
        type = PlayerSetting.sanitizePlayer(type);
        type = manual ? resolveManualPlayer(type) : resolveAvailablePlayer(type);
        if (type == playerType) return;
        resetPlayerFallback();
        manualPlayerSwitchPending = manual;
        if (manual) {
            // 老容器/SMB 起播会设置本次会话的临时内核覆盖；用户手动选定内核后必须撤销，
            // 否则后续 PlayerSetting.getPlayer() 仍读回旧覆盖，表现为“只能 IJK、切了又回去”。
            PlayerSetting.clearRuntimePlayerOverride();
            beginIjkRuntimeManualOverride();
        }
        beginPlaybackTrace("switch-player");
        switchEngine(type, true, true, true, engine.getDecode(), "user-choice");
    }

    /**
     * 会话内核（{@link PlayerSetting#putActivePlayer}）一律跟随本次实际建起来的引擎，
     * 自动回退也不例外：取播放地址、IJK 运行时判定、LUT 资格都读它，
     * 保留旧值只会让「以为在跑 A、实际在跑 B」的分叉继续传播。
     * 用户选定的内核由历史记录承载（{@code rememberPlayerKernel}），不靠这里保留。
     * {@code chosen} 只用于归因日志：本次切换是否由用户选定。
     */
    private void switchEngine(int type, boolean chosen, boolean preserveState, boolean notifyPrepare) {
        int decode = engine.getDecode();
        switchEngine(type, chosen, preserveState, notifyPrepare, decode, "user-choice");
    }

    private void switchEngine(int type, boolean chosen, boolean preserveState, boolean notifyPrepare, int decode) {
        switchEngine(type, chosen, preserveState, notifyPrepare, decode, "unspecified");
    }

    private void switchEngine(int type, boolean chosen, boolean preserveState, boolean notifyPrepare, int decode, String cause) {
        long position = preserveState ? getPosition() : 0;
        float speed = preserveState ? getSpeed() : 1f;
        boolean repeat = preserveState && isRepeatOne();
        boolean wasPlayWhenReady = preserveState && player != null ? player.getPlayWhenReady() : playWhenReady;
        switchEngine(type, chosen, notifyPrepare, decode, position, speed, repeat, wasPlayWhenReady, cause);
    }

    private void switchEngine(int type, boolean chosen, boolean notifyPrepare, int decode, long position, float speed, boolean repeat, boolean wasPlayWhenReady) {
        switchEngine(type, chosen, notifyPrepare, decode, position, speed, repeat, wasPlayWhenReady, "unspecified");
    }

    private void switchEngine(int type, boolean chosen, boolean notifyPrepare, int decode, long position, float speed, boolean repeat, boolean wasPlayWhenReady, String cause) {
        int previousType = playerType;
        if (!chosen) {
            kernelFallbackState.recordAutomaticTransition(previousType, type);
            // 只有自动换核才可能变成「这份作品的实测内核」；用户手选的由历史记录承载。
            pendingEffectiveKernelKey = getKey();
            pendingEffectiveKernelPlayer = type;
        } else {
            // 用户亲手选内核：之前那次自动回退还没结账就作废，别让它顶掉用户的选择。
            pendingEffectiveKernelKey = null;
            pendingEffectiveKernelPlayer = PlayerSetting.NONE;
        }
        int previousDecode = engine == null ? -1 : engine.getDecode();
        prepareSeq++;
        resetLutRuntimeState("switch_player", true);
        stopSubtitleTranslation();
        stopNativeAudioSession();
        engine.release();
        playerType = type;
        // 会话内核必须等于刚建起来的这个引擎。自动回退（失败换核、内核不可用）也走这里：
        // 留下旧值会让取播放地址、IJK 运行时判定、LUT 资格继续按已放弃的内核分叉，
        // 于是「以为在跑 A、实际在跑 B」被后续每一次取址放大。用户的选择由历史记录承载，
        // 每次起播 applyHistoryPlayerKernel() 会重新写回它。
        PlayerSetting.putActivePlayer(type);
        logSwitchCause(cause, previousType, type, previousDecode, sanitizeDecode(decode), chosen, position);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch player type=%d chosen=%s position=%d spec=%s", type, chosen, position, debugSpec());
        engine = buildEngine(playerType, sanitizeDecode(decode));
        player = engine.getPlayer();
        // A Surface used by a CPU renderer stays connected after decoder release.
        // A different player needs a new Surface before its GPU/codec can connect.
        callback.onPlayerRebuild(player, true);
        timeshift.onPlayerRestart();
        if (spec == null || spec.getUrl() == null) return;
        this.playWhenReady = wasPlayWhenReady;
        if (reparseForPlayerSwitch(position, speed, repeat)) return;
        if (notifyPrepare) setMediaItem(Constant.TIMEOUT_PLAY);
        else setMediaItemNow(Constant.TIMEOUT_PLAY, false);
        if (position > 0 && !timeshift.isActive()) seekTo(position);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
    }

    private void rebuildPlayer() {
        rebuildPlayer(false);
    }

    private void rebuildPlayer(boolean resetVideoSurface) {
        stopSubtitleTranslation();
        stopNativeAudioSession();
        player = engine.rebuild(listener);
        restoreIjkStagedBufferConfig();
        videoEffectsActive = false;
        videoEffectsDirty = false;
        lutAppliedForItem = false;
        lutApplyInProgress = false;
        lutPipelineReadyForItem = false;
        lutPipelinePrepareInProgress = false;
        pendingLutPreview = false;
        waitingLutBeforePlay = false;
        callback.onPlayerRebuild(player, resetVideoSurface);
        timeshift.onPlayerRestart();
    }

    private void applyMpvHlsInitialControl(
            MpvPlayerEngine mpv,
            PlaybackAutoContext context,
            boolean automatic,
            long now) {
        String networkIdentity = PlaybackSystemConditionMonitor.process()
                .currentNetworkIdentityDigest();
        PlaybackThroughputHistory.Match history = PlaybackThroughputHistory
                .process().lookup(context, networkIdentity, now);
        MpvHlsVariantPolicy.InitialAssessment assessment =
                MpvHlsVariantPolicy.resolveInitial(
                        automatic,
                        isMpv(),
                        MpvPerformanceSetting.isPerformancePriority(),
                        history);
        MpvHlsVariantController.Snapshot before =
                mpvHlsVariantController.snapshot();
        MpvHlsVariantController.Decision decision =
                mpvHlsVariantController.evaluateInitial(
                        playbackAutoSession,
                        context == null ? PlaybackAutoContext.SessionToken.none()
                                : context.session(),
                        assessment);
        boolean pendingContextRestore = !decision.requestsApply()
                && decision.reason()
                == MpvHlsVariantController.Reason.ACTION_PENDING
                && before.state() != MpvHlsVariantController.State.APPLYING
                && assessment.active()
                && !TextUtils.isEmpty(before.targetOption());
        String requestedOption = pendingContextRestore
                ? before.targetOption() : decision.targetOption();
        boolean started = false;
        MpvPlayer.AutoHlsBitrateResult result =
                MpvPlayer.AutoHlsBitrateResult.REJECTED;
        if (pendingContextRestore) {
            result = mpv.applyAutoHlsBitrate(
                    playbackTrace.current(), requestedOption);
        } else if (decision.requestsApply()) {
            started = mpvHlsVariantController.beginApply(
                    playbackAutoSession, decision, now);
            if (started) {
                result = mpv.applyAutoHlsBitrate(
                        playbackTrace.current(), decision.targetOption());
                mpvHlsVariantController.completeApply(
                        playbackAutoSession,
                        decision,
                        result.accepted(),
                        result.staged(),
                        now);
            }
        } else if (decision.reason()
                != MpvHlsVariantController.Reason.ACTION_PENDING) {
            mpv.clearAutoHlsBitrate();
            if (!automatic
                    || assessment.reason()
                    == MpvHlsVariantPolicy.Reason.CONFIG_PRIORITY) {
                mpvHlsVariantController.suppress(playbackAutoSession);
            }
        }
        PlaybackTelemetry.DecisionOutcome outcome =
                !automatic
                        || assessment.reason()
                        == MpvHlsVariantPolicy.Reason.CONFIG_PRIORITY
                        ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                        : pendingContextRestore && !result.accepted()
                        ? PlaybackTelemetry.DecisionOutcome.FAILED
                        : pendingContextRestore && result.staged()
                        ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                        : pendingContextRestore
                        ? PlaybackTelemetry.DecisionOutcome.APPLIED
                        : !decision.requestsApply()
                        ? PlaybackTelemetry.DecisionOutcome.HELD
                        : !started || !result.accepted()
                        ? PlaybackTelemetry.DecisionOutcome.FAILED
                        : result.staged()
                        ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                        : PlaybackTelemetry.DecisionOutcome.APPLIED;
        String suppression = !automatic
                ? "not-automatic"
                : assessment.reason() == MpvHlsVariantPolicy.Reason.CONFIG_PRIORITY
                ? "mpv-conf-priority"
                : pendingContextRestore && !result.accepted()
                ? "native-restore-failed"
                : pendingContextRestore
                ? "none"
                : decision.requestsApply() && !started
                ? "action-rejected"
                : decision.requestsApply() && !result.accepted()
                ? "native-apply-failed"
                : "none";
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "ceiling_bps", assessment.ceilingBitsPerSecond(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(assessment.trustedThroughputBitsPerSecond() > 0
                ? PlaybackTelemetry.DecisionInput.number(
                "trusted_throughput_bps",
                assessment.trustedThroughputBitsPerSecond(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                assessment.confidence())
                : PlaybackTelemetry.DecisionInput.unknown(
                "trusted_throughput_bps"));
        inputs.add(history.usable()
                ? PlaybackTelemetry.DecisionInput.number(
                "evidence_age_ms", history.ageMs(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                history.confidence())
                : PlaybackTelemetry.DecisionInput.unknown("evidence_age_ms"));
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "history_reason", history.reason().label(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(assessment.pathKind() == PlaybackAutoContext.PathKind.UNKNOWN
                ? PlaybackTelemetry.DecisionInput.unknown("path")
                : PlaybackTelemetry.DecisionInput.text(
                "path", assessment.pathKind().label(),
                PlaybackAutoContext.ValueSource.ROUTE_CLASSIFIER,
                assessment.confidence()));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "native_readbacks",
                mpv.getAutoHlsRuntimeSnapshot().observedCount(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_HLS_VARIANT,
                        outcome,
                        hlsOptionLabel(before.targetOption()),
                        hlsOptionLabel(requestedOption),
                        result.accepted()
                                ? hlsOptionLabel(requestedOption)
                                : hlsOptionLabel(before.targetOption()),
                        decision.reason().label(),
                        suppression,
                        inputs),
                now);
    }

    private void applyMpvAutoInitialControl() {
        if (!(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) || !playbackAutoSession.active()) return;
        long now = SystemClock.elapsedRealtime();
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        boolean automaticForward = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.BUFFER_BYTES);
        boolean automaticBack = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.BACK_BUFFER);
        boolean automatic = automaticForward || automaticBack;
        applyMpvHlsInitialControl(
                mpv,
                context,
                PlaybackPerformanceSetting.isAuto(
                        PlayerSetting.MPV,
                        PlaybackPerformanceCatalog.MPV_HLS_BITRATE),
                now);
        MpvAutoControlPolicy.Request request = MpvAutoControlPolicy.requestFrom(
                context,
                automatic,
                isMpv(),
                MpvPerformanceSetting.isPerformancePriority(),
                now);
        MpvAutoControlPolicy.Decision decision = mpvAutoController.evaluate(
                playbackAutoSession,
                context.session(),
                request);
        MpvAutoController.Snapshot before = mpvAutoController.snapshot();
        if (!automatic) {
            mpv.clearAutoCacheBaseline();
            mpvForwardCacheController.suppress(playbackAutoSession);
            mpvBackCacheController.suppress(playbackAutoSession);
            mpvCacheTargetCoordinator.suppress(playbackAutoSession);
            evaluateMpvCaches(
                    null,
                    null,
                    MpvBackCachePolicy.SeekObservation.none(),
                    now);
            return;
        }

        boolean started = false;
        boolean applied = false;
        boolean staged = false;
        String applyResult = "not-requested";
        MpvForwardCacheController.Trigger forwardTrigger = null;
        MpvBackCacheController.Trigger backTrigger = null;
        long targetForwardBytes = automaticForward
                ? decision.forwardBytes() : mpv.getConfiguredForwardCacheBytes();
        long targetBackBytes = automaticBack
                ? decision.backBytes() : mpv.getConfiguredBackCacheBytes();
        if (targetBackBytes > targetForwardBytes) {
            if (automaticForward && !automaticBack) {
                targetForwardBytes = targetBackBytes;
            } else if (!automaticForward && automaticBack) {
                targetBackBytes = targetForwardBytes;
            }
        }
        if (decision.requestsApply()) {
            started = mpvAutoController.beginApply(playbackAutoSession, decision);
            MpvPlayer.AutoCacheBaselineResult result = started
                    ? mpv.applyAutoCacheBaseline(
                    playbackTrace.current(), targetForwardBytes, targetBackBytes)
                    : MpvPlayer.AutoCacheBaselineResult.REJECTED;
            applied = result.accepted();
            staged = result.staged();
            applyResult = result.label();
            if (started) {
                mpvAutoController.completeApply(
                        playbackAutoSession, decision, applied, staged);
            }
        } else {
            mpv.clearAutoCacheBaseline();
            mpvForwardCacheController.suppress(playbackAutoSession);
            mpvBackCacheController.suppress(playbackAutoSession);
            mpvCacheTargetCoordinator.suppress(playbackAutoSession);
        }
        if (applied) {
            MpvForwardCacheController.Snapshot forwardBefore = mpvForwardCacheController.snapshot();
            MpvBackCacheController.Snapshot backBefore = mpvBackCacheController.snapshot();
            boolean preserveForwardTarget = forwardBefore.baselineInitialized();
            boolean preserveBackTarget = backBefore.baselineInitialized();
            mpvForwardCacheController.recordBaseline(
                    playbackAutoSession, targetForwardBytes, preserveForwardTarget);
            mpvBackCacheController.recordBaseline(
                    playbackAutoSession, targetBackBytes, preserveBackTarget);
            mpvCacheTargetCoordinator.recordBaseline(
                    playbackAutoSession, targetForwardBytes, targetBackBytes);
            forwardTrigger = !automaticForward ? null : preserveForwardTarget
                    ? MpvForwardCacheController.Trigger.REBUILD
                    : MpvForwardCacheController.Trigger.BASELINE;
            backTrigger = !automaticBack ? null : preserveBackTarget
                    ? MpvBackCacheController.Trigger.REBUILD
                    : MpvBackCacheController.Trigger.BASELINE;
        }
        MpvAutoController.Snapshot after = mpvAutoController.snapshot();
        PlaybackTelemetry.DecisionOutcome outcome =
                decision.reason() == MpvAutoControlPolicy.Reason.CONFIG_PRIORITY
                        ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                        : !decision.requestsApply()
                        ? PlaybackTelemetry.DecisionOutcome.HELD
                        : staged
                        ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                        : applied
                        ? PlaybackTelemetry.DecisionOutcome.APPLIED
                        : PlaybackTelemetry.DecisionOutcome.FAILED;
        String oldValue = before.appliedForwardBytes() >= 0
                ? "forward-" + before.appliedForwardBytes()
                + "-back-" + before.appliedBackBytes()
                : "startup-baseline";
        String resultValue = applied ? decision.targetLabel() : oldValue;
        String suppression = decision.reason() == MpvAutoControlPolicy.Reason.CONFIG_PRIORITY
                ? "mpv-conf-priority"
                : decision.requestsApply() && !started
                ? "action-rejected"
                : decision.requestsApply() && !applied
                ? "native-apply-failed"
                : "none";

        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(decision.requestsApply()
                ? PlaybackTelemetry.DecisionInput.number(
                "forward_bytes", decision.forwardBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("forward_bytes"));
        inputs.add(decision.requestsApply()
                ? PlaybackTelemetry.DecisionInput.number(
                "back_bytes", decision.backBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("back_bytes"));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "performance_priority", request.performancePriority(),
                PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(request.pressureUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "memory_pressure", request.memoryPressure().label(),
                context.device().memoryPressure().source(),
                context.device().memoryPressure().confidence())
                : PlaybackTelemetry.DecisionInput.unknown("memory_pressure"));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "memory_snapshot_usable", request.snapshotUsable(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(request.snapshotUsable()
                && request.memorySnapshot().lowRamDevice() != null
                ? PlaybackTelemetry.DecisionInput.bool(
                "low_ram", request.memorySnapshot().lowRamDevice(),
                context.device().memorySnapshot().source(),
                context.device().memorySnapshot().confidence())
                : PlaybackTelemetry.DecisionInput.unknown("low_ram"));
        inputs.add(request.protocolUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "protocol", request.protocol().label(),
                context.resource().protocol().source(),
                context.resource().protocol().confidence())
                : PlaybackTelemetry.DecisionInput.unknown("protocol"));
        inputs.add(request.streamKindUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "stream", request.streamKind().label(),
                context.resource().streamKind().source(),
                context.resource().streamKind().confidence())
                : PlaybackTelemetry.DecisionInput.unknown("stream"));
        inputs.add(request.playerPathUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "player_path", request.playerPath().label(),
                context.path().playerPath().source(),
                context.path().playerPath().confidence())
                : PlaybackTelemetry.DecisionInput.unknown("player_path"));
        inputs.add(request.upstreamPathUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "upstream_path", request.upstreamPath().label(),
                context.path().upstreamPath().source(),
                context.path().upstreamPath().confidence())
                : PlaybackTelemetry.DecisionInput.unknown("upstream_path"));
        inputs.add(request.upstreamStateUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "upstream_state", request.upstreamState().label(),
                context.path().upstreamState().source(),
                context.path().upstreamState().confidence())
                : PlaybackTelemetry.DecisionInput.unknown("upstream_state"));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "apply_attempts", after.applyAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));

        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_CACHE,
                        outcome,
                        oldValue,
                        decision.targetLabel(),
                        resultValue,
                        decision.reason().label(),
                        suppression,
                        inputs),
                now);
        PlaybackTrace.log("mpv-auto", playbackTrace.current(),
                "state=%s action=%s reason=%s forwardBytes=%d backBytes=%d capped=%s attempts=%d result=%s",
                after.state().label(),
                decision.action().label(),
                decision.reason().label(),
                decision.forwardBytes(),
                decision.backBytes(),
                decision.capped(),
                after.applyAttempts(),
                decision.requestsApply() ? applyResult : outcome.label());
        if (forwardTrigger != null || backTrigger != null) {
            evaluateMpvCaches(forwardTrigger, backTrigger,
                    MpvBackCachePolicy.SeekObservation.none(), now);
        } else {
            evaluateMpvCaches(
                    null,
                    null,
                    MpvBackCachePolicy.SeekObservation.none(),
                    now);
        }
    }

    private void applyIjkAutoInitialControl() {
        if (!(engine instanceof IjkPlayerEngine ijk)
                || !playbackAutoSession.active()) return;
        long now = SystemClock.elapsedRealtime();
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        IjkBufferPolicy.Request request = buildIjkBufferRequest(
                context, now, false);
        IjkBufferPolicy.Decision policy = mergeIjkBufferDecision(
                IjkBufferPolicy.resolve(request));
        IjkBufferController.Decision decision =
                ijkBufferController.stageInitial(
                        playbackAutoSession, context.session(), policy);
        IjkBufferPolicy.Config stagedConfig = decision.targetConfig();
        if (isLegacyIjkContainer()) {
            // 老容器不能靠运行期重开来把缓冲档位调大（重开要回收 SDL+EGL，会崩在 libijkplayer.so），
            // 所以起播前就一次到位：档位顶到高水位（受内存天花板约束），水位 100/1000/5000ms。
            // 这样“准备工作”全发生在 prepare 之前，播放中不再重启。
            int ceiling = Math.max(IjkBufferPolicy.LOW_BUFFER_MB, decision.policy().memoryCeilingMb());
            stagedConfig = new IjkBufferPolicy.Config(
                    Math.min(IjkBufferPolicy.HIGH_BUFFER_MB, ceiling), 100, 1_000, 5_000);
            PlaybackTrace.log("ijk-buffer", playbackTrace.current(),
                    "action=stage-initial-legacy config=%s ceiling=%d url=%s",
                    stagedConfig.label(), decision.policy().memoryCeilingMb(),
                    spec == null ? "" : spec.getUrl());
        }
        if (policy.managed()) {
            ijk.stageAutomaticInputBufferConfig(stagedConfig);
        }
        IjkDecodePressureController.Decision decodeDecision =
                ijkDecodePressureController.stageInitial(
                        playbackAutoSession,
                        context.session(),
                        hasAutomaticIjkDecodeOptions());
        if (hasAutomaticIjkDecodeOptions()) {
            ijk.stageAutomaticDecodeControlConfig(
                    mergeIjkDecodeConfig(decodeDecision.targetConfig()));
        }
        publishIjkBufferDecision(
                decision, request, IjkBufferController.Trigger.INITIAL,
                false, true, now);
        publishIjkDecodePressureDecision(
                decodeDecision,
                null,
                false,
                false,
                now);
    }

    private void restoreIjkStagedBufferConfig() {
        if (!(engine instanceof IjkPlayerEngine ijk)
                || !PlaybackPerformanceSetting.hasAutomaticOptions(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_BUFFER,
                PlaybackPerformanceCatalog.IJK_WATER,
                PlaybackPerformanceCatalog.IJK_PICTURE_QUEUE,
                PlaybackPerformanceCatalog.IJK_SOFT_TUNE)
                || !playbackAutoSession.active()) return;
        IjkBufferController.Snapshot snapshot = ijkBufferController.snapshot();
        if (!playbackAutoSession.equals(snapshot.session())) return;
        ijk.stageAutomaticInputBufferConfig(
                mergeIjkBufferConfig(snapshot.stagedConfig()));
        IjkDecodePressureController.Snapshot decode =
                ijkDecodePressureController.snapshot();
        if (playbackAutoSession.equals(decode.session())) {
            ijk.stageAutomaticDecodeControlConfig(
                    mergeIjkDecodeConfig(decode.stagedConfig()));
        }
    }

    private void onIjkBufferMemoryUpdate(
            PlaybackMemoryCoordinator.Update update) {
        if (update == null || !playbackAutoSession.active()
                || !playbackAutoSession.equals(update.session())) return;
        evaluateIjkBuffer(IjkBufferController.Trigger.MEMORY,
                SystemClock.elapsedRealtime());
    }

    private void evaluateIjkBuffer(
            IjkBufferController.Trigger trigger,
            long nowElapsedMs) {
        if (!(engine instanceof IjkPlayerEngine ijk)
                || !playbackAutoSession.active()) return;
        long now = Math.max(0, nowElapsedMs);
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        IjkBufferPolicy.Request request = buildIjkBufferRequest(
                context, now, true);
        IjkBufferPolicy.Decision policy = mergeIjkBufferDecision(
                IjkBufferPolicy.resolve(request));
        IjkBufferController.Decision decision = ijkBufferController.evaluate(
                playbackAutoSession,
                context.session(),
                policy,
                ijk.getAppliedInputBufferConfig(),
                trigger,
                player != null && player.getPlaybackState()
                        == Player.STATE_BUFFERING,
                playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME)
                        || playbackTrace.hasStage(
                        PlaybackTrace.Stage.AUDIO_PLAYABLE),
                request.rebufferUsable() ? request.rebufferCount() : 0,
                now);

        boolean applyStarted = false;
        boolean applySucceeded = decision.action()
                != IjkBufferController.Action.RELOAD;
        if (decision.requestsReload()) {
            // 老容器（PS/AVI 系）整会话重载要在 stop/reset 里回收 SDL+EGL，这段回收本身在这些片子上
            // 会崩（日志 reason=CRASH_NATIVE status=11，栈落在 libijkplayer.so 的 pthread_cond_wait）。
            // 缓冲配置对这类片子收益有限：不重开，只记一条跳过，配置留给下一次自然重开时应用。
            if (isLegacyIjkContainer() && !isSafetyReloadNote(decision)) {
                PlaybackTrace.log("ijk-buffer", playbackTrace.current(),
                        "action=reload skip=legacy-container url=%s reason=%s",
                        spec == null ? "" : spec.getUrl(), decision.reason().label());
                publishIjkBufferDecision(decision, request, trigger, false, false, now);
                return;
            }
            boolean safetyReload = decision.reason()
                    == IjkBufferController.Reason.SAFETY_RELOAD;
            PlaybackExperimentPolicy.Action reloadAction = safetyReload
                    ? PlaybackExperimentPolicy.Action.IJK_BUFFER_SAFETY_RELOAD
                    : PlaybackExperimentPolicy.Action.IJK_BUFFER_RELOAD;
            if (!experimentAllowed(reloadAction)) {
                decision = ijkBufferController.deferExperimentalReload(
                        playbackAutoSession, decision);
                applySucceeded = false;
            } else {
                applyStarted = ijkBufferController.beginApply(
                        playbackAutoSession, decision);
                if (applyStarted) {
                    ijk.stageAutomaticInputBufferConfig(
                            mergeIjkBufferConfig(
                                    ijkBufferController.snapshot().stagedConfig()));
                    pendingIjkBufferDecision = decision;
                    boolean restartStarted = restartIjkBuffer(ijk, decision);
                    applySucceeded = restartStarted
                            && decision.targetConfig().equals(
                            ijk.getAppliedInputBufferConfig());
                    if (!applySucceeded) {
                        completeIjkBufferManagedReload(
                                false, "start-failed", now, false);
                        if (!restartStarted) ijkBufferManagedReload = false;
                    }
                }
            }
        }
        if (policy.managed()) {
            ijk.stageAutomaticInputBufferConfig(
                    mergeIjkBufferConfig(
                            ijkBufferController.snapshot().stagedConfig()));
        }
        publishIjkBufferDecision(
                decision, request, trigger, applyStarted,
                applySucceeded, now);
    }

    private IjkBufferPolicy.Request buildIjkBufferRequest(
            PlaybackAutoContext context,
            long nowElapsedMs,
            boolean allowEngineScene) {
        PlaybackAutoContext current = context == null
                ? PlaybackAutoContext.empty() : context;
        long now = Math.max(0, nowElapsedMs);
        PlaybackAutoContext.Fact<PlaybackAutoContext.Protocol> protocolFact =
                current.resource().protocol();
        PlaybackAutoContext.Fact<PlaybackAutoContext.StreamKind> streamFact =
                current.resource().streamKind();
        PlaybackAutoContext.Fact<PlaybackAutoContext.ManifestFacts> manifestFact =
                current.resource().manifest();
        PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> pressureFact =
                current.device().memoryPressure();
        PlaybackAutoContext.Fact<PlaybackAutoContext.MemorySnapshot> snapshotFact =
                current.device().memorySnapshot();
        PlaybackAutoContext.Fact<Long> bitrateFact =
                current.runtime().mediaBitrateBitsPerSecond();
        PlaybackAutoContext.Fact<Integer> rebufferFact =
                current.runtime().rebufferCount();
        PlaybackAutoContext.Fact<Long> liveLagFact =
                current.runtime().liveLagMs();
        boolean protocolUsable = protocolFact.isUsable(now);
        PlaybackAutoContext.Protocol protocol = protocolUsable
                ? protocolFact.value() : PlaybackAutoContext.Protocol.UNKNOWN;
        boolean streamUsable = streamFact.isUsable(now);
        PlaybackAutoContext.StreamKind stream = streamUsable
                ? streamFact.value() : PlaybackAutoContext.StreamKind.UNKNOWN;
        int configuredScene = PlaybackPerformanceSetting.isOverridden(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_SCENE)
                ? IjkPerformanceSetting.getScene()
                : IjkPerformanceSetting.SCENE_AUTO;
        if (configuredScene != IjkPerformanceSetting.SCENE_AUTO) {
            stream = switch (configuredScene) {
                case IjkPerformanceSetting.SCENE_VOD ->
                        PlaybackAutoContext.StreamKind.VOD;
                case IjkPerformanceSetting.SCENE_LIVE_LOW_LATENCY ->
                        PlaybackAutoContext.StreamKind.LOW_LATENCY_LIVE;
                default -> PlaybackAutoContext.StreamKind.LIVE;
            };
            streamUsable = true;
        }
        boolean segmented = protocol == PlaybackAutoContext.Protocol.HLS
                || protocol == PlaybackAutoContext.Protocol.DASH;
        if (!streamUsable && allowEngineScene && !segmented
                && engine instanceof IjkPlayerEngine ijk) {
            if (ijk.isVod()) {
                stream = PlaybackAutoContext.StreamKind.VOD;
                streamUsable = true;
            } else if (ijk.isLive()) {
                stream = PlaybackAutoContext.StreamKind.LIVE;
                streamUsable = true;
            }
        }
        boolean snapshotUsable = snapshotFact.isUsable(now)
                && snapshotFact.value().hasEvidence();
        return new IjkBufferPolicy.Request(
                PlaybackPerformanceSetting.hasAutomaticOptions(
                        PlayerSetting.IJK,
                        PlaybackPerformanceCatalog.IJK_BUFFER,
                        PlaybackPerformanceCatalog.IJK_WATER),
                isIjk(),
                protocolUsable,
                protocol,
                streamUsable,
                stream,
                manifestFact.isUsable(now),
                manifestFact.value(),
                pressureFact.isUsable(now),
                pressureFact.value(),
                snapshotUsable,
                snapshotFact.value(),
                bitrateFact.isUsable(now) && bitrateFact.value() > 0,
                bitrateFact.isUsable(now) ? bitrateFact.value() : 0,
                rebufferFact.isUsable(now),
                rebufferFact.isUsable(now) ? rebufferFact.value() : 0,
                liveLagFact.isUsable(now) && liveLagFact.value() >= 0,
                liveLagFact.isUsable(now) ? liveLagFact.value() : -1);
    }

    private IjkBufferPolicy.Config mergeIjkBufferConfig(
            IjkBufferPolicy.Config automatic) {
        IjkBufferPolicy.Config safe = automatic == null
                ? IjkBufferPolicy.safeInitialConfig() : automatic;
        int bufferMb = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_BUFFER)
                ? safe.bufferMb() : IjkPerformanceSetting.getBufferMb();
        if (PlaybackPerformanceSetting.isAuto(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_WATER)) {
            return new IjkBufferPolicy.Config(
                    bufferMb,
                    safe.firstWaterMs(),
                    safe.nextWaterMs(),
                    safe.lastWaterMs());
        }
        return new IjkBufferPolicy.Config(
                bufferMb,
                IjkPerformanceSetting.getFirstWaterMs(),
                IjkPerformanceSetting.getNextWaterMs(),
                IjkPerformanceSetting.getLastWaterMs());
    }

    private IjkBufferPolicy.Decision mergeIjkBufferDecision(
            IjkBufferPolicy.Decision decision) {
        IjkBufferPolicy.Decision safe = decision == null
                ? IjkBufferPolicy.resolve(null) : decision;
        return new IjkBufferPolicy.Decision(
                safe.managed(),
                mergeIjkBufferConfig(safe.target()),
                safe.reason(),
                safe.memoryCeilingMb(),
                safe.liveLagHigh(),
                safe.targetOffsetMs(),
                safe.mediaDemandBytes());
    }

    private void evaluateIjkRealtimeRecovery(long nowElapsedMs) {
        if (!(engine instanceof IjkPlayerEngine ijk)
                || !playbackAutoSession.active()) return;
        long now = Math.max(0, nowElapsedMs);
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        PlaybackAutoContext.Fact<PlaybackAutoContext.Protocol> protocolFact =
                context.resource().protocol();
        boolean protocolUsable = protocolFact.isUsable(now);
        PlaybackAutoContext.Protocol protocol = protocolUsable
                ? protocolFact.value() : PlaybackAutoContext.Protocol.UNKNOWN;
        boolean automatic = PlaybackPerformanceSetting.hasAutomaticOptions(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_BUFFER,
                PlaybackPerformanceCatalog.IJK_WATER) && experimentAllowed(
                PlaybackExperimentPolicy.Action.IJK_REALTIME_REBUILD);
        boolean realtime = protocol == PlaybackAutoContext.Protocol.RTSP
                || protocol == PlaybackAutoContext.Protocol.RTMP;
        if (!automatic || !protocolUsable || !realtime) {
            ijkRealtimeRecoveryController.onPositionDiscontinuity(
                    playbackAutoSession);
            return;
        }
        IjkBufferController.Snapshot reloadState =
                ijkBufferController.snapshot();
        IjkRealtimeRecoveryController.Input input =
                new IjkRealtimeRecoveryController.Input(
                        playbackAutoSession,
                        automatic,
                        isIjk(),
                        protocolUsable,
                        protocol,
                        isIjkPlaybackActive(),
                        playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME)
                                || playbackTrace.hasStage(
                                PlaybackTrace.Stage.AUDIO_PLAYABLE),
                        Math.abs(getSpeed() - 1f) < 0.01f,
                        false,
                        reloadState.applyInProgress(),
                        ijk.getRealtimeQueueSnapshot(),
                        ijk.getAppliedInputBufferConfig(),
                        now);
        IjkRealtimeRecoveryPolicy.Decision decision =
                ijkRealtimeRecoveryController.evaluate(input);
        IjkRealtimeRecoveryController.Snapshot stateAtDecision =
                ijkRealtimeRecoveryController.snapshot();
        IjkBufferController.Decision reloadGate = null;
        boolean actionStarted = false;
        boolean restartStarted = false;
        if (decision.requestsRecovery()) {
            reloadGate = ijkBufferController.requestRealtimeRecovery(
                    playbackAutoSession,
                    context.session(),
                    ijk.getAppliedInputBufferConfig(),
                    now);
            if (reloadGate.requestsReload()) {
                boolean reloadReserved = ijkBufferController.beginApply(
                        playbackAutoSession, reloadGate);
                boolean recoveryReserved = reloadReserved
                        && ijkRealtimeRecoveryController.beginAction(
                        playbackAutoSession, decision, now);
                actionStarted = reloadReserved && recoveryReserved;
                if (actionStarted) {
                    pendingIjkBufferDecision = reloadGate;
                    pendingIjkRealtimeRecoveryDecision = decision;
                    ijk.stageAutomaticInputBufferConfig(
                            mergeIjkBufferConfig(
                                    ijkBufferController.snapshot().stagedConfig()));
                    restartStarted = restartIjkRealtimeRecovery(
                            ijk, reloadGate, decision);
                    if (!restartStarted) {
                        completeIjkBufferManagedReload(
                                false, "start-failed", now, false);
                    }
                } else if (reloadReserved) {
                    ijkBufferController.completeApply(
                            playbackAutoSession, reloadGate, false, now);
                }
            }
        }
        publishIjkRealtimeRecoveryDecision(
                decision,
                protocol,
                reloadGate,
                stateAtDecision,
                actionStarted,
                restartStarted,
                now);
    }

    private void evaluateIjkDecodePressure(long nowElapsedMs) {
        if (!(engine instanceof IjkPlayerEngine ijk)
                || !playbackAutoSession.active()) return;
        long now = Math.max(0, nowElapsedMs);
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        PlaybackAutoContext.DecoderFacts decoder = context.media().decoder();
        PlaybackAutoContext.Fact<PlaybackAutoContext.DecodeMode> decodeFact =
                decoder.videoDecodeMode();
        PlaybackAutoContext.Fact<PlaybackAutoContext.ThermalState> thermalFact =
                context.device().thermalState();
        PlaybackAutoContext.Fact<Float> frameRateFact =
                context.media().videoTrack().frameRate();
        boolean decoderUsable = decoder.trackSequence()
                == context.media().trackSequence()
                && decodeFact.isUsable(now);
        IjkDecodePressurePolicy.Input policyInput =
                new IjkDecodePressurePolicy.Input(
                        isIjkDecodePressureAutomatic()
                                && experimentAllowed(
                                PlaybackExperimentPolicy.Action.IJK_DECODE_REBUILD),
                        isIjk(),
                        isIjkPlaybackActive(),
                        playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME)
                                || playbackTrace.hasStage(
                                PlaybackTrace.Stage.AUDIO_PLAYABLE),
                        Math.abs(getSpeed() - 1f) < 0.01f,
                        false,
                        false,
                        decoderUsable,
                        decoderUsable ? decodeFact.value()
                                : PlaybackAutoContext.DecodeMode.UNKNOWN,
                        thermalFact.isUsable(now),
                        thermalFact.isUsable(now) ? thermalFact.value()
                                : PlaybackAutoContext.ThermalState.UNKNOWN,
                        frameRateFact.isUsable(now)
                                && frameRateFact.value() > 0,
                        frameRateFact.isUsable(now)
                                ? frameRateFact.value() : -1f,
                        ijk.getDecodePressureSnapshot());
        IjkBufferController.Snapshot reloadState =
                ijkBufferController.snapshot();
        IjkDecodePressureController.Decision decision =
                ijkDecodePressureController.evaluate(
                        new IjkDecodePressureController.Input(
                                playbackAutoSession,
                                context.session(),
                                policyInput,
                                automaticIjkDecodeView(
                                        ijk.getAppliedDecodeControlConfig()),
                                reloadState.applyInProgress(),
                                now));

        IjkBufferController.Decision reloadGate = null;
        boolean actionStarted = false;
        boolean restartStarted = false;
        if (decision.requestsReload()) {
            reloadGate = ijkBufferController.requestDecodePressureReload(
                    playbackAutoSession,
                    context.session(),
                    ijk.getAppliedInputBufferConfig(),
                    now);
            if (reloadGate.requestsReload()) {
                boolean reloadReserved = ijkBufferController.beginApply(
                        playbackAutoSession, reloadGate);
                boolean decodeReserved = reloadReserved
                        && ijkDecodePressureController.beginAction(
                        playbackAutoSession, decision);
                actionStarted = reloadReserved && decodeReserved;
                if (actionStarted) {
                    pendingIjkBufferDecision = reloadGate;
                    pendingIjkDecodePressureDecision = decision;
                    ijk.stageAutomaticInputBufferConfig(
                            mergeIjkBufferConfig(
                                    ijkBufferController.snapshot().stagedConfig()));
                    ijk.stageAutomaticDecodeControlConfig(
                            mergeIjkDecodeConfig(
                                    ijkDecodePressureController.snapshot()
                                            .stagedConfig()));
                    restartStarted = restartIjkDecodePressure(
                            ijk, reloadGate, decision);
                    boolean applied = restartStarted
                            && mergeIjkDecodeConfig(
                            decision.targetConfig()).equals(
                            ijk.getAppliedDecodeControlConfig());
                    if (!applied) {
                        completeIjkBufferManagedReload(
                                false, "start-failed", now, false);
                        if (!restartStarted) ijkBufferManagedReload = false;
                    }
                } else if (reloadReserved) {
                    ijkBufferController.completeApply(
                            playbackAutoSession, reloadGate, false, now);
                }
            }
        }
        if (hasAutomaticIjkDecodeOptions()) {
            ijk.stageAutomaticDecodeControlConfig(
                    mergeIjkDecodeConfig(
                            ijkDecodePressureController.snapshot().stagedConfig()));
        }
        publishIjkDecodePressureDecision(
                decision,
                reloadGate,
                actionStarted,
                restartStarted,
                now);
    }

    private boolean hasAutomaticIjkDecodeOptions() {
        return PlaybackPerformanceSetting.hasAutomaticOptions(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_PICTURE_QUEUE,
                PlaybackPerformanceCatalog.IJK_SOFT_TUNE);
    }

    private boolean isIjkDecodePressureAutomatic() {
        return PlaybackPerformanceSetting.isAuto(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_SOFT_TUNE);
    }

    private IjkDecodePressurePolicy.Config automaticIjkDecodeView(
            IjkDecodePressurePolicy.Config applied) {
        IjkDecodePressurePolicy.Config safe = applied == null
                ? IjkDecodePressurePolicy.automaticInitialConfig()
                : applied;
        return new IjkDecodePressurePolicy.Config(
                IjkDecodePressurePolicy.AUTOMATIC_PICTURE_QUEUE,
                safe.tuneMode());
    }

    private IjkDecodePressurePolicy.Config mergeIjkDecodeConfig(
            IjkDecodePressurePolicy.Config automatic) {
        IjkDecodePressurePolicy.Config safe = automatic == null
                ? IjkDecodePressurePolicy.automaticInitialConfig()
                : automatic;
        int pictureQueue = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_PICTURE_QUEUE)
                ? safe.pictureQueue() : IjkPerformanceSetting.getPictureQueue();
        IjkDecodePressurePolicy.TuneMode tune = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.IJK,
                PlaybackPerformanceCatalog.IJK_SOFT_TUNE)
                ? safe.tuneMode() : switch (IjkPerformanceSetting.getSoftTuneMode()) {
            case IjkPerformanceSetting.SOFT_TUNE_AGGRESSIVE ->
                    IjkDecodePressurePolicy.TuneMode.AGGRESSIVE;
            case IjkPerformanceSetting.SOFT_TUNE_MILD ->
                    IjkDecodePressurePolicy.TuneMode.MILD;
            default -> IjkDecodePressurePolicy.TuneMode.OFF;
        };
        return new IjkDecodePressurePolicy.Config(pictureQueue, tune);
    }

    private boolean isIjkPlaybackActive() {
        if (player == null || !player.getPlayWhenReady()
                || player.getPlaybackState() != Player.STATE_READY) {
            return false;
        }
        try {
            return player.isPlaying();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * mpg/avi 这类 PS/AVI 系老容器，重开一次会话就要走一遍 ijk 的 stop/reset 回收。
     * 命中判定在下面统一 {@code toLowerCase}，所以光盘里大写的 {@code AVSEQ01.DAT} 一样命中；
     * 小写 {@code .dat} 只是不会播放（视频判定只认大写），落在这里也不会有任何实际影响。
     */
    private static final Set<String> LEGACY_IJK_CONTAINERS = Set.of(
            "mpg", "mpeg", "mpe", "vob", "avi", "wmv", "rm", "rmvb", "asf", "flv", "3gp", "f4v", "dat");

    private boolean isLegacyIjkContainer() {
        if (spec == null || TextUtils.isEmpty(spec.getUrl())) return false;
        String path = spec.getUrl();
        int cut = path.indexOf('?');
        if (cut >= 0) path = path.substring(0, cut);
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        if (dot < 0) return false;
        return LEGACY_IJK_CONTAINERS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** 安全重载是兜底手段（不重开可能一直卡 buffering），老容器也保留这一条。 */
    private static boolean isSafetyReloadNote(IjkBufferController.Decision decision) {
        return decision != null
                && decision.reason() == IjkBufferController.Reason.SAFETY_RELOAD;
    }

    private boolean restartIjkBuffer(
            IjkPlayerEngine ijk,
            IjkBufferController.Decision decision) {
        if (spec == null || TextUtils.isEmpty(spec.getUrl())
                || player == null) return false;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        long position = ijk.isVod()
                ? Math.max(0, player.getCurrentPosition()) : C.TIME_UNSET;
        // 首帧还没出来之前，引擎报的「当前位置」没有意义（就是 0）：这段区间内的重载必须沿用
        // 本次打开的起播位置，否则重开一次就从 0 播。用「首帧是否已出」判断，不再用位置大小猜。
        if (!playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME) && mediaStartPositionMs > 0) {
            PlaybackTrace.log("ijk-buffer", playbackTrace.current(),
                    "action=reload resume-from-start target=%d current=%d", mediaStartPositionMs, position);
            position = mediaStartPositionMs;
        }
        try {
            prepareSeq++;
            App.removeCallbacks(runnable);
            initTrack = false;
            playWhenReady = wasPlayWhenReady;
            ijkBufferManagedReload = true;
            PlaybackTrace.log("ijk-buffer", playbackTrace.current(),
                    "action=reload old=%s target=%s resume=%d play=%s reason=%s",
                    decision.appliedConfig().label(),
                    decision.targetConfig().label(),
                    position == C.TIME_UNSET ? 0 : position,
                    wasPlayWhenReady,
                    decision.reason().label());
            restartWithProxy(spec, position, wasPlayWhenReady);
        } catch (Throwable error) {
            PlaybackTrace.log("ijk-buffer", playbackTrace.current(),
                    "action=reload result=failed errorType=%s",
                    error.getClass().getSimpleName());
            return false;
        }
        try {
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
        } catch (Throwable error) {
            PlaybackTrace.log("ijk-buffer", playbackTrace.current(),
                    "action=restore-state result=partial errorType=%s",
                    error.getClass().getSimpleName());
        }
        App.post(runnable, Constant.TIMEOUT_PLAY);
        return true;
    }

    private boolean restartIjkRealtimeRecovery(
            IjkPlayerEngine ijk,
            IjkBufferController.Decision reloadGate,
            IjkRealtimeRecoveryPolicy.Decision recovery) {
        if (spec == null || TextUtils.isEmpty(spec.getUrl())
                || player == null) return false;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        try {
            prepareSeq++;
            App.removeCallbacks(runnable);
            initTrack = false;
            playWhenReady = wasPlayWhenReady;
            ijkBufferManagedReload = true;
            PlaybackTrace.log("ijk-realtime", playbackTrace.current(),
                    "action=rebuild-session trigger=%s bufferedMs=%d bytes=%d packets=%d play=%s reloadReason=%s",
                    recovery.trigger().label(),
                    recovery.queue().playableDurationMs(),
                    recovery.queue().totalBytes(),
                    recovery.queue().totalPackets(),
                    wasPlayWhenReady,
                    reloadGate.reason().label());
            restartWithProxy(spec, C.TIME_UNSET, wasPlayWhenReady);
        } catch (Throwable error) {
            PlaybackTrace.log("ijk-realtime", playbackTrace.current(),
                    "action=rebuild-session result=failed errorType=%s",
                    error.getClass().getSimpleName());
            return false;
        }
        try {
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
        } catch (Throwable error) {
            PlaybackTrace.log("ijk-realtime", playbackTrace.current(),
                    "action=restore-state result=partial errorType=%s",
                    error.getClass().getSimpleName());
        }
        App.post(runnable, Constant.TIMEOUT_PLAY);
        return true;
    }

    private boolean restartIjkDecodePressure(
            IjkPlayerEngine ijk,
            IjkBufferController.Decision reloadGate,
            IjkDecodePressureController.Decision decision) {
        if (spec == null || TextUtils.isEmpty(spec.getUrl())
                || player == null) return false;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        long position = ijk.isVod()
                ? Math.max(0, player.getCurrentPosition()) : C.TIME_UNSET;
        IjkDecodePressurePolicy.Metrics metrics =
                decision.assessment().metrics();
        try {
            prepareSeq++;
            App.removeCallbacks(runnable);
            initTrack = false;
            playWhenReady = wasPlayWhenReady;
            ijkBufferManagedReload = true;
            PlaybackTrace.log("ijk-decode", playbackTrace.current(),
                    "action=reload old=%s target=%s pressure=%s thermalReason=%s targetFps=%d decodeFps=%d outputFps=%d play=%s reloadReason=%s",
                    decision.appliedConfig().label(),
                    decision.targetConfig().label(),
                    decision.assessment().pressure().label(),
                    decision.assessment().reason().label(),
                    Math.round(metrics.targetFps() * 1_000f),
                    Math.round(metrics.decodeFps() * 1_000f),
                    Math.round(metrics.outputFps() * 1_000f),
                    wasPlayWhenReady,
                    reloadGate.reason().label());
            restartWithProxy(spec, position, wasPlayWhenReady);
        } catch (Throwable error) {
            PlaybackTrace.log("ijk-decode", playbackTrace.current(),
                    "action=reload result=failed errorType=%s",
                    error.getClass().getSimpleName());
            return false;
        }
        try {
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
        } catch (Throwable error) {
            PlaybackTrace.log("ijk-decode", playbackTrace.current(),
                    "action=restore-state result=partial errorType=%s",
                    error.getClass().getSimpleName());
        }
        App.post(runnable, Constant.TIMEOUT_PLAY);
        return true;
    }

    private void completeIjkBufferManagedReload(
            boolean succeeded,
            String completionReason,
            long nowElapsedMs,
            boolean publishCompletion) {
        IjkBufferController.Decision pending = pendingIjkBufferDecision;
        IjkDecodePressureController.Decision decode =
                pendingIjkDecodePressureDecision;
        IjkRealtimeRecoveryPolicy.Decision recovery =
                pendingIjkRealtimeRecoveryDecision;
        pendingIjkBufferDecision = null;
        pendingIjkDecodePressureDecision = null;
        pendingIjkRealtimeRecoveryDecision = null;
        if (pending != null || decode != null || recovery != null) {
            long now = Math.max(0, nowElapsedMs);
            if (pending != null) {
                ijkBufferController.completeApply(
                        playbackAutoSession, pending, succeeded, now);
            }
            if (recovery != null) {
                ijkRealtimeRecoveryController.completeAction(
                        playbackAutoSession, succeeded);
            }
            if (decode != null) {
                ijkDecodePressureController.completeAction(
                        playbackAutoSession, succeeded);
            }
            if (engine instanceof IjkPlayerEngine ijk
                    && PlaybackPerformanceSetting.hasAutomaticOptions(
                    PlayerSetting.IJK,
                    PlaybackPerformanceCatalog.IJK_BUFFER,
                    PlaybackPerformanceCatalog.IJK_WATER,
                    PlaybackPerformanceCatalog.IJK_PICTURE_QUEUE,
                    PlaybackPerformanceCatalog.IJK_SOFT_TUNE)
                    && playbackAutoSession.active()) {
                ijk.stageAutomaticInputBufferConfig(
                        mergeIjkBufferConfig(
                                ijkBufferController.snapshot().stagedConfig()));
                ijk.stageAutomaticDecodeControlConfig(
                        mergeIjkDecodeConfig(
                                ijkDecodePressureController.snapshot().stagedConfig()));
            }
            String domain = recovery != null ? "ijk-realtime"
                    : decode != null ? "ijk-decode" : "ijk-buffer";
            String target = decode != null
                    ? decode.targetConfig().label()
                    : pending == null ? "unknown"
                    : pending.targetConfig().label();
            PlaybackTrace.log(domain, playbackTrace.current(),
                    "action=reload-complete result=%s reason=%s target=%s",
                    succeeded ? "ready" : "failed",
                    PlaybackTelemetry.safeLabel(completionReason),
                    target);
            if (publishCompletion) {
                if (recovery != null) {
                    publishIjkRealtimeRecoveryCompletion(
                            recovery, succeeded, completionReason, now);
                } else if (decode != null) {
                    publishIjkDecodePressureCompletion(
                            decode, succeeded, completionReason, now);
                } else if (pending != null) {
                    publishIjkBufferCompletion(
                            pending, succeeded, completionReason, now);
                }
            }
        }
        ijkBufferManagedReload = false;
    }

    private void publishIjkDecodePressureCompletion(
            IjkDecodePressureController.Decision decision,
            boolean succeeded,
            String completionReason,
            long nowElapsedMs) {
        IjkDecodePressureController.Snapshot decode =
                ijkDecodePressureController.snapshot();
        IjkBufferController.Snapshot reload =
                ijkBufferController.snapshot();
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "action_attempts", decode.actionAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "successful_actions", decode.successfulActions(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "failed_actions", decode.failedActions(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "shared_reload_attempts", reload.reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_DECODE_PRESSURE,
                        succeeded ? PlaybackTelemetry.DecisionOutcome.APPLIED
                                : PlaybackTelemetry.DecisionOutcome.FAILED,
                        decision.appliedConfig().label(),
                        decision.targetConfig().label(),
                        succeeded ? decision.targetConfig().label()
                                : decision.appliedConfig().label(),
                        succeeded ? "reload-ready" : "reload-failed",
                        succeeded ? "none"
                                : PlaybackTelemetry.safeLabel(
                                completionReason),
                        inputs),
                nowElapsedMs);
    }

    private void publishIjkBufferCompletion(
            IjkBufferController.Decision decision,
            boolean succeeded,
            String completionReason,
            long nowElapsedMs) {
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        IjkBufferController.Snapshot snapshot = ijkBufferController.snapshot();
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "reload_attempts", snapshot.reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "successful_reloads", snapshot.successfulReloads(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_BUFFER,
                        succeeded ? PlaybackTelemetry.DecisionOutcome.APPLIED
                                : PlaybackTelemetry.DecisionOutcome.FAILED,
                        decision.appliedConfig().label(),
                        decision.targetConfig().label(),
                        succeeded ? decision.targetConfig().label()
                                : decision.appliedConfig().label(),
                        succeeded ? "reload-ready" : "reload-failed",
                        succeeded ? "none"
                                : PlaybackTelemetry.safeLabel(completionReason),
                        inputs),
                nowElapsedMs);
    }

    private void publishIjkBufferDecision(
            IjkBufferController.Decision decision,
            IjkBufferPolicy.Request request,
            IjkBufferController.Trigger trigger,
            boolean applyStarted,
            boolean applySucceeded,
            long nowElapsedMs) {
        if (decision == null || request == null) return;
        PlaybackTelemetry.DecisionOutcome outcome = !decision.policy().managed()
                ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                : decision.action() == IjkBufferController.Action.RELOAD
                ? applyStarted && applySucceeded
                ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                : PlaybackTelemetry.DecisionOutcome.FAILED
                : decision.action() == IjkBufferController.Action.STAGE
                ? PlaybackTelemetry.DecisionOutcome.SELECTED
                : PlaybackTelemetry.DecisionOutcome.HELD;
        String result = applyStarted && applySucceeded
                || decision.action() == IjkBufferController.Action.STAGE
                ? decision.targetConfig().label()
                : decision.appliedConfig().label();
        PlaybackAutoContext.Fact<Long> liveLagFact =
                playbackAutoContextStore.snapshot().runtime().liveLagMs();
        boolean liveLagFactUsable = liveLagFact.isUsable(nowElapsedMs);
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "trigger", trigger.name().toLowerCase(java.util.Locale.US),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "memory_ceiling_mb", decision.policy().memoryCeilingMb(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "target_first_ms", decision.targetConfig().firstWaterMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "target_next_ms", decision.targetConfig().nextWaterMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "target_last_ms", decision.targetConfig().lastWaterMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(request.mediaBitrateUsable()
                ? PlaybackTelemetry.DecisionInput.number(
                "media_bps", request.mediaBitrateBitsPerSecond(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM)
                : PlaybackTelemetry.DecisionInput.unknown("media_bps"));
        inputs.add(request.liveLagUsable()
                ? PlaybackTelemetry.DecisionInput.number(
                "live_lag_ms", request.liveLagMs(),
                liveLagFactUsable ? liveLagFact.source()
                        : PlaybackAutoContext.ValueSource.UNKNOWN,
                liveLagFactUsable ? liveLagFact.confidence()
                        : PlaybackAutoContext.Confidence.UNKNOWN)
                : PlaybackTelemetry.DecisionInput.unknown("live_lag_ms"));
        inputs.add(request.rebufferUsable()
                ? PlaybackTelemetry.DecisionInput.number(
                "rebuffer_count", request.rebufferCount(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("rebuffer_count"));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "reload_attempts",
                ijkBufferController.snapshot().reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "cooldown_ms", decision.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_BUFFER,
                        outcome,
                        decision.appliedConfig().label(),
                        decision.targetConfig().label(),
                        result,
                        decision.reason().label(),
                        decision.policy().reason().label(),
                        inputs),
                nowElapsedMs);
    }

    private void publishIjkDecodePressureDecision(
            IjkDecodePressureController.Decision decision,
            IjkBufferController.Decision reloadGate,
            boolean actionStarted,
            boolean restartStarted,
            long nowElapsedMs) {
        if (decision == null) return;
        boolean suppressed = switch (decision.reason()) {
            case STALE_SESSION,
                 STALE_SAMPLE,
                 NOT_MANAGED,
                 INELIGIBLE,
                 ACTION_PENDING -> true;
            default -> false;
        };
        PlaybackTelemetry.DecisionOutcome outcome;
        if (decision.action() == IjkDecodePressureController.Action.STAGE) {
            outcome = PlaybackTelemetry.DecisionOutcome.SELECTED;
        } else if (!decision.requestsReload()) {
            outcome = suppressed
                    ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                    : PlaybackTelemetry.DecisionOutcome.HELD;
        } else if (reloadGate != null && !reloadGate.requestsReload()) {
            outcome = PlaybackTelemetry.DecisionOutcome.HELD;
        } else {
            outcome = actionStarted && restartStarted
                    ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                    : PlaybackTelemetry.DecisionOutcome.FAILED;
        }
        String suppression = reloadGate != null
                && !reloadGate.requestsReload()
                ? reloadGate.reason().label()
                : suppressed ? decision.assessment().reason().label()
                : "none";
        String result = decision.action()
                == IjkDecodePressureController.Action.STAGE
                || actionStarted && restartStarted
                ? decision.targetConfig().label()
                : decision.appliedConfig().label();
        IjkDecodePressureController.Snapshot state =
                ijkDecodePressureController.snapshot();
        IjkBufferController.Snapshot reload =
                ijkBufferController.snapshot();
        IjkDecodePressurePolicy.Metrics metrics =
                decision.assessment().metrics();
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        long now = Math.max(0, nowElapsedMs);
        PlaybackAutoContext.Fact<PlaybackAutoContext.DecodeMode> decoder =
                context.media().decoder().videoDecodeMode();
        PlaybackAutoContext.Fact<PlaybackAutoContext.ThermalState> thermal =
                context.device().thermalState();
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "pressure", decision.assessment().pressure().label(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(decoder.isUsable(now)
                ? PlaybackTelemetry.DecisionInput.text(
                "actual_decode", decoder.value().label(),
                decoder.source(), decoder.confidence())
                : PlaybackTelemetry.DecisionInput.unknown("actual_decode"));
        inputs.add(thermal.isUsable(now)
                ? PlaybackTelemetry.DecisionInput.text(
                "thermal", thermal.value().label(),
                thermal.source(), thermal.confidence())
                : PlaybackTelemetry.DecisionInput.unknown("thermal"));
        inputs.add(metrics.targetFps() > 0
                ? PlaybackTelemetry.DecisionInput.number(
                "target_fps_milli",
                Math.round(metrics.targetFps() * 1_000f),
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.MEDIUM)
                : PlaybackTelemetry.DecisionInput.unknown(
                "target_fps_milli"));
        inputs.add(metrics.fpsUsable()
                ? PlaybackTelemetry.DecisionInput.number(
                "decode_fps_milli",
                Math.round(metrics.decodeFps() * 1_000f),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM)
                : PlaybackTelemetry.DecisionInput.unknown(
                "decode_fps_milli"));
        inputs.add(metrics.fpsUsable()
                ? PlaybackTelemetry.DecisionInput.number(
                "output_fps_milli",
                Math.round(metrics.outputFps() * 1_000f),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM)
                : PlaybackTelemetry.DecisionInput.unknown(
                "output_fps_milli"));
        inputs.add(metrics.outputRatioPermille() >= 0
                ? PlaybackTelemetry.DecisionInput.number(
                "output_ratio_permille",
                metrics.outputRatioPermille(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM)
                : PlaybackTelemetry.DecisionInput.unknown(
                "output_ratio_permille"));
        inputs.add(metrics.outputToDecodePermille() >= 0
                ? PlaybackTelemetry.DecisionInput.number(
                "output_decode_permille",
                metrics.outputToDecodePermille(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM)
                : PlaybackTelemetry.DecisionInput.unknown(
                "output_decode_permille"));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "risk_samples", state.consecutiveRiskSamples(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "recovery_samples", state.consecutiveRecoverySamples(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "reload_attempts", reload.reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "cooldown_ms", reloadGate == null
                        ? 0 : reloadGate.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_DECODE_PRESSURE,
                        outcome,
                        decision.appliedConfig().label(),
                        decision.targetConfig().label(),
                        result,
                        decision.reason().label(),
                        suppression,
                        inputs),
                now);
        if (decision.action() != IjkDecodePressureController.Action.HOLD
                || state.consecutiveRiskSamples() > 0
                || state.consecutiveRecoverySamples() > 0
                || reloadGate != null) {
            PlaybackTrace.log("ijk-decode", playbackTrace.current(),
                    "action=%s reason=%s pressure=%s targetFps=%d decodeFps=%d outputFps=%d outputRatio=%d outputDecodeRatio=%d riskSamples=%d recoverySamples=%d reloadGate=%s result=%s",
                    decision.action().label(),
                    decision.reason().label(),
                    decision.assessment().pressure().label(),
                    Math.round(metrics.targetFps() * 1_000f),
                    Math.round(metrics.decodeFps() * 1_000f),
                    Math.round(metrics.outputFps() * 1_000f),
                    metrics.outputRatioPermille(),
                    metrics.outputToDecodePermille(),
                    state.consecutiveRiskSamples(),
                    state.consecutiveRecoverySamples(),
                    reloadGate == null ? "none"
                            : reloadGate.reason().label(),
                    outcome.label());
        }
    }

    private void publishIjkRealtimeRecoveryDecision(
            IjkRealtimeRecoveryPolicy.Decision decision,
            PlaybackAutoContext.Protocol protocol,
            IjkBufferController.Decision reloadGate,
            IjkRealtimeRecoveryController.Snapshot stateAtDecision,
            boolean actionStarted,
            boolean restartStarted,
            long nowElapsedMs) {
        if (decision == null) return;
        boolean suppressed = switch (decision.reason()) {
            case NOT_AUTOMATIC_IJK,
                 NOT_REALTIME_PROTOCOL,
                 INACTIVE,
                 STARTUP,
                 NON_UNIT_SPEED,
                 USER_SEEK,
                 ACTION_PENDING,
                 EVIDENCE_UNKNOWN,
                 STALE_SESSION,
                 STALE_SAMPLE -> true;
            default -> false;
        };
        PlaybackTelemetry.DecisionOutcome outcome;
        if (!decision.requestsRecovery()) {
            outcome = suppressed
                    ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                    : PlaybackTelemetry.DecisionOutcome.HELD;
        } else if (reloadGate != null && !reloadGate.requestsReload()) {
            outcome = PlaybackTelemetry.DecisionOutcome.HELD;
        } else {
            outcome = actionStarted && restartStarted
                    ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                    : PlaybackTelemetry.DecisionOutcome.FAILED;
        }
        String suppression = reloadGate != null
                && !reloadGate.requestsReload()
                ? reloadGate.reason().label()
                : suppressed ? decision.reason().label() : "none";
        IjkRealtimeRecoveryPolicy.QueueSnapshot queue = decision.queue();
        IjkBufferController.Snapshot reloadState =
                ijkBufferController.snapshot();
        IjkRealtimeRecoveryController.Snapshot recoveryState =
                stateAtDecision == null
                        ? ijkRealtimeRecoveryController.snapshot()
                        : stateAtDecision;
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "protocol", protocol == null
                        ? PlaybackAutoContext.Protocol.UNKNOWN.label()
                        : protocol.label(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "trigger", decision.trigger().label(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(queue.durationUsable()
                ? PlaybackTelemetry.DecisionInput.number(
                "buffered_ms", queue.playableDurationMs(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM)
                : PlaybackTelemetry.DecisionInput.unknown("buffered_ms"));
        inputs.add(decision.durationGrowthMsPerSecond() == Long.MIN_VALUE
                ? PlaybackTelemetry.DecisionInput.unknown(
                "duration_growth_msps")
                : PlaybackTelemetry.DecisionInput.number(
                "duration_growth_msps",
                decision.durationGrowthMsPerSecond(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "cached_bytes", queue.totalBytes(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(decision.bytesGrowthPerSecond() == Long.MIN_VALUE
                ? PlaybackTelemetry.DecisionInput.unknown("bytes_growth_ps")
                : PlaybackTelemetry.DecisionInput.number(
                "bytes_growth_ps", decision.bytesGrowthPerSecond(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "cached_packets", queue.totalPackets(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(decision.packetsGrowthPerSecond() == Long.MIN_VALUE
                ? PlaybackTelemetry.DecisionInput.unknown(
                "packets_growth_ps")
                : PlaybackTelemetry.DecisionInput.number(
                "packets_growth_ps", decision.packetsGrowthPerSecond(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "occupancy_permille",
                queue.occupancyPermille(
                        decision.thresholds().maxBufferBytes()),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "risk_samples", recoveryState.consecutiveRiskSamples(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "reload_attempts", reloadState.reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "cooldown_ms", reloadGate == null
                        ? 0 : reloadGate.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_REALTIME_RECOVERY,
                        outcome,
                        "monitoring",
                        decision.action().label(),
                        actionStarted && restartStarted
                                ? "rebuild-pending" : "hold",
                        decision.reason().label(),
                        suppression,
                        inputs),
                nowElapsedMs);
        if (decision.trigger() != IjkRealtimeRecoveryPolicy.Trigger.NONE
                || reloadGate != null) {
            PlaybackTrace.log("ijk-realtime", playbackTrace.current(),
                    "action=%s reason=%s trigger=%s bufferedMs=%d bytes=%d packets=%d durationGrowth=%d byteGrowth=%d packetGrowth=%d samples=%d reloadGate=%s result=%s",
                    decision.action().label(),
                    decision.reason().label(),
                    decision.trigger().label(),
                    queue.playableDurationMs(),
                    queue.totalBytes(),
                    queue.totalPackets(),
                    decision.durationGrowthMsPerSecond(),
                    decision.bytesGrowthPerSecond(),
                    decision.packetsGrowthPerSecond(),
                    recoveryState.consecutiveRiskSamples(),
                    reloadGate == null ? "none"
                            : reloadGate.reason().label(),
                    outcome.label());
        }
    }

    private void publishIjkRealtimeRecoveryCompletion(
            IjkRealtimeRecoveryPolicy.Decision decision,
            boolean succeeded,
            String completionReason,
            long nowElapsedMs) {
        IjkRealtimeRecoveryController.Snapshot recovery =
                ijkRealtimeRecoveryController.snapshot();
        IjkBufferController.Snapshot reload =
                ijkBufferController.snapshot();
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "recovery_attempts", recovery.recoveryAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "successful_recoveries", recovery.successfulRecoveries(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "failed_recoveries", recovery.failedRecoveries(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "shared_reload_attempts", reload.reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_REALTIME_RECOVERY,
                        succeeded ? PlaybackTelemetry.DecisionOutcome.APPLIED
                                : PlaybackTelemetry.DecisionOutcome.FAILED,
                        "rebuild-pending",
                        "ready",
                        succeeded ? "ready" : "failed",
                        succeeded ? "rebuild-ready" : "rebuild-failed",
                        succeeded ? "none"
                                : PlaybackTelemetry.safeLabel(
                                completionReason),
                        inputs),
                nowElapsedMs);
        PlaybackTrace.log("ijk-realtime", playbackTrace.current(),
                "action=rebuild-complete result=%s trigger=%s attempts=%d successes=%d failures=%d reason=%s",
                succeeded ? "ready" : "failed",
                decision.trigger().label(),
                recovery.recoveryAttempts(),
                recovery.successfulRecoveries(),
                recovery.failedRecoveries(),
                PlaybackTelemetry.safeLabel(completionReason));
    }

    private void activateIjkRuntimeProfileIfEligible(long nowElapsedMs) {
        if (ijkRuntimeManualOverride
                || !playbackAutoSession.active()
                || playerType != PlayerSetting.IJK
                || !PlaybackPerformanceSetting.isAuto(PlayerSetting.IJK)
                || PlayerSetting.getActivePlayer() != PlayerSetting.IJK) return;
        long now = Math.max(0, nowElapsedMs);
        IjkRuntimeProfileController.Facts facts = currentIjkRuntimeFacts(now);
        IjkRuntimeProfileController.RuntimeSample sample =
                currentIjkRuntimeSample(null, now);
        IjkRuntimeProfilePolicy.Path path = engine != null && engine.isHard()
                ? IjkRuntimeProfilePolicy.Path.IJK_HARD
                : IjkRuntimeProfilePolicy.Path.IJK_SOFT;
        if (!ijkRuntimeProfileController.activate(
                playbackAutoSession, path, facts, sample, now)) return;
        PlaybackTrace.log(
                "ijk-runtime-profile",
                playbackTrace.current(),
                "action=activate path=%s profile=%s",
                path.label(),
                ijkRuntimeProfileController.snapshot().profileId());
    }

    private IjkRuntimeProfileController.Facts currentIjkRuntimeFacts(
            long nowElapsedMs) {
        boolean automatic = PlayerSetting.getActivePlayer() == PlayerSetting.IJK
                && PlaybackPerformanceSetting.isAuto(PlayerSetting.IJK)
                && !ijkRuntimeManualOverride;
        return IjkRuntimeProfileController.Facts.fromContext(
                playbackAutoContextStore.snapshot(),
                automatic,
                Math.max(0, nowElapsedMs));
    }

    private IjkRuntimeProfileController.RuntimeSample currentIjkRuntimeSample(
            PlaybackTelemetry.RuntimeObservation observation,
            long nowElapsedMs) {
        boolean active = false;
        if (player != null) {
            try {
                active = player.getPlaybackState() == Player.STATE_READY
                        && player.getPlayWhenReady()
                        && player.isPlaying();
            } catch (Throwable ignored) {
            }
        }
        boolean decodeFpsUsable = false;
        float decodeFps = 0f;
        boolean outputFpsUsable = false;
        float outputFps = 0f;
        boolean dropRateUsable = false;
        int dropRatePermille = 0;
        if (engine instanceof IjkPlayerEngine ijk) {
            IjkDecodePressurePolicy.DecodeSnapshot decode =
                    ijk.getDecodePressureSnapshot();
            decodeFpsUsable = decode.available()
                    && decode.decodeFps() > 0;
            decodeFps = decodeFpsUsable ? decode.decodeFps() : 0f;
            outputFpsUsable = decode.available()
                    && decode.outputFps() > 0;
            outputFps = outputFpsUsable ? decode.outputFps() : 0f;
            IjkPlayerEngine.DropRateSnapshot drop =
                    ijk.getDropRateSnapshot();
            dropRateUsable = drop.available();
            dropRatePermille = drop.permille();
        } else if (observation != null
                && observation.renderedFrameRate().known()
                && observation.renderedFrameRate().value() > 0) {
            outputFpsUsable = true;
            outputFps = observation.renderedFrameRate().value();
        }
        int rebufferCount = observation != null
                && observation.rebufferCount().known()
                ? Math.max(0, observation.rebufferCount().value())
                : getRebufferCount();
        boolean droppedFramesUsable = observation != null
                && observation.droppedFrames().known();
        long droppedFrames = droppedFramesUsable
                ? Math.max(0, observation.droppedFrames().value()) : 0;
        long nativeHeapBytes = -1;
        long pssBytes = -1;
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        long now = Math.max(0, nowElapsedMs);
        if (playbackAutoSession.equals(context.session())) {
            PlaybackAutoContext.Fact<PlaybackAutoContext.MemorySnapshot>
                    memory = context.device().memorySnapshot();
            if (memory.isUsable(now)
                    && memory.value().nativeHeapAllocatedBytes() != null) {
                nativeHeapBytes = memory.value().nativeHeapAllocatedBytes();
            }
            PlaybackAutoContext.Fact<Long> pss =
                    context.device().diagnosticPssBytes();
            if (pss.isUsable(now) && pss.value() >= 0) {
                pssBytes = pss.value();
            }
        }
        return new IjkRuntimeProfileController.RuntimeSample(
                active,
                rebufferCount,
                decodeFpsUsable,
                decodeFps,
                outputFpsUsable,
                outputFps,
                dropRateUsable,
                dropRatePermille,
                droppedFramesUsable,
                droppedFrames,
                nativeHeapBytes,
                pssBytes);
    }

    private void onIjkRuntimeFirstFrame(long nowElapsedMs) {
        if (!playbackAutoSession.active()) return;
        long now = Math.max(0, nowElapsedMs);
        IjkRuntimeProfileController.Observation observation =
                ijkRuntimeProfileController.onFirstFrame(
                        playbackAutoSession,
                        currentIjkRuntimeFacts(now),
                        currentIjkRuntimeSample(null, now),
                        now,
                        System.currentTimeMillis());
        publishIjkRuntimeObservation(observation, now);
    }

    private boolean evaluateIjkRuntimeProfile(
            PlaybackTelemetry.RuntimeObservation runtime,
            long nowElapsedMs) {
        if (!playbackAutoSession.active()) return false;
        long now = Math.max(0, nowElapsedMs);
        IjkRuntimeProfileController.Facts facts = currentIjkRuntimeFacts(now);
        IjkRuntimeProfileController.RuntimeSample sample =
                currentIjkRuntimeSample(runtime, now);
        IjkRuntimeProfileController.Observation observation =
                ijkRuntimeProfileController.observe(
                        playbackAutoSession,
                        facts,
                        sample,
                        now,
                        System.currentTimeMillis());
        publishIjkRuntimeObservation(observation, now);
        if (experimentAllowed(
                PlaybackExperimentPolicy.Action.IJK_RUNTIME_KERNEL_FALLBACK)) {
            IjkRuntimeProfileController.Decision decision =
                    ijkRuntimeProfileController.handleFirstFrameTimeout(
                            playbackAutoSession,
                            facts,
                            sample,
                            now,
                            System.currentTimeMillis());
            if (decision != null) {
                publishIjkRuntimeFailureDecision(decision, now);
                if (decision.requestsSwitch()) {
                    boolean switched = switchIjkRuntimeFallback(decision);
                    if (!switched) {
                        ijkRuntimeProfileController.onSwitchStartFailed(
                                playbackAutoSession,
                                System.currentTimeMillis());
                        publishIjkRuntimeSwitchStartFailure(
                                "switch-start-failed");
                    }
                    if (switched) return true;
                }
            }
        }
        return evaluateIjkFirstFrameWatchdog(facts, sample, now);
    }

    private boolean evaluateIjkFirstFrameWatchdog(
            IjkRuntimeProfileController.Facts facts,
            IjkRuntimeProfileController.RuntimeSample sample,
            long nowElapsedMs) {
        IjkFirstFrameWatchdog.Decision decision =
                ijkFirstFrameWatchdog.evaluate(
                        playbackAutoSession,
                        new IjkFirstFrameWatchdog.RuntimeSample(
                                sample.active(),
                                hasVideoTrackForFirstFrame(facts),
                                sample.outputFrameRateUsable()),
                        nowElapsedMs);
        if (!decision.timedOut()) return false;
        int fallbackMode = PlayerSetting.getFailureFallback();
        int decode = engine == null ? PlayerEngine.HARD : engine.getDecode();
        int fallbackAction = nextFallbackAction(fallbackMode, decode);
        PlaybackTrace.log(
                "ijk-first-frame-watchdog",
                playbackTrace.current(),
                "action=timeout activeMs=%d decode=%d fallbackMode=%d fallbackAction=%d",
                decision.activeDurationMs(),
                decode,
                fallbackMode,
                fallbackAction);
        App.removeCallbacks(runnable);
        completeIjkBufferManagedReload(
                false, "first-frame-timeout", nowElapsedMs, true);
        ijkRealtimeRecoveryController.onPlaybackError(playbackAutoSession);
        ijkDecodePressureController.onPlaybackError(playbackAutoSession);
        PlaybackException error = new PlaybackException(
                ResUtil.getString(R.string.error_play_stage_output),
                null,
                PlaybackException.ERROR_CODE_DECODING_FAILED);
        if (fallbackPlayback(error)) {
            PlaybackTrace.log(
                    "ijk-first-frame-watchdog",
                    playbackTrace.current(),
                    "action=fallback result=started fallbackAction=%d",
                    fallbackAction);
            return true;
        }
        PlaybackTrace.log(
                "ijk-first-frame-watchdog",
                playbackTrace.current(),
                "action=fallback result=unavailable fallbackAction=%d",
                fallbackAction);
        finishPlaybackProfileAbSession(
                "first-frame-timeout", nowElapsedMs);
        callback.onError(ResUtil.getString(R.string.error_play_stage_output));
        return true;
    }

    // 首帧看门狗的视频轨证据：轨道列表在 prepared 后即可得，不依赖
    // onVideoSizeChanged，因此黑屏且从未回调尺寸的场景也能被判定。
    private boolean hasVideoTrackForFirstFrame(
            IjkRuntimeProfileController.Facts facts) {
        if (engine != null) {
            try {
                Tracks tracks = engine.getCurrentTracks();
                if (tracks != null && tracks.containsType(C.TRACK_TYPE_VIDEO)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return facts.hasVideoTrackEvidence();
    }

    private void finishIjkRuntimeProfileSession(
            PlaybackTelemetry.RuntimeObservation runtime,
            long nowElapsedMs) {
        if (!playbackAutoSession.active()) return;
        long now = Math.max(0, nowElapsedMs);
        ijkRuntimeProfileController.finishSession(
                playbackAutoSession,
                currentIjkRuntimeFacts(now),
                currentIjkRuntimeSample(runtime, now),
                System.currentTimeMillis());
    }

    private boolean retryIjkRuntimeProfileFallback(
            PlaybackException error,
            PlaybackErrorClassifier.Failure failure,
            PlayerEngine.ErrorAction engineAction) {
        if (engineAction == PlayerEngine.ErrorAction.RECOVERED
                || error == null
                || failure == null
                || !experimentAllowed(
                PlaybackExperimentPolicy.Action.IJK_RUNTIME_KERNEL_FALLBACK)
                || !playbackAutoSession.active()) return false;
        long now = SystemClock.elapsedRealtime();
        IjkPlayerEngine.ErrorSnapshot ijkError =
                engine instanceof IjkPlayerEngine ijk
                        ? ijk.getLastErrorSnapshot()
                        : IjkPlayerEngine.ErrorSnapshot.none();
        IjkRuntimeProfileController.Decision decision =
                ijkRuntimeProfileController.handleFailure(
                        playbackAutoSession,
                        currentIjkRuntimeFacts(now),
                        currentIjkRuntimeSample(
                                collectPlaybackTelemetry(
                                        PlaybackAutoContext.PlaybackPhase.ERROR,
                                        now),
                                now),
                        new IjkRuntimeProfileController.FailureEvent(
                                failure.stage(),
                                error.errorCode,
                                ijkError.what(),
                                ijkError.extra(),
                                ijkError.prepared()),
                        now,
                        System.currentTimeMillis());
        publishIjkRuntimeFailureDecision(decision, now);
        if (!decision.requestsSwitch()) return false;
        boolean switched = switchIjkRuntimeFallback(decision);
        if (!switched) {
            ijkRuntimeProfileController.onSwitchStartFailed(
                    playbackAutoSession, System.currentTimeMillis());
            publishIjkRuntimeSwitchStartFailure("switch-start-failed");
        }
        return switched;
    }

    private boolean switchIjkRuntimeFallback(
            IjkRuntimeProfileController.Decision decision) {
        if (decision == null
                || !decision.requestsSwitch()
                || engine == null
                || player == null
                || spec == null
                || TextUtils.isEmpty(spec.getUrl())) return false;
        IjkRuntimeProfilePolicy.Path targetPath = decision.targetPath();
        int targetPlayer = playerTypeForIjkRuntimePath(targetPath);
        int targetDecode = targetPath == IjkRuntimeProfilePolicy.Path.IJK_SOFT
                ? PlayerEngine.SOFT : PlayerEngine.HARD;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        long now = SystemClock.elapsedRealtime();
        long position = ijkRuntimeVodResumePosition(now);
        PlayerEngine replacement;
        try {
            replacement = buildEngine(targetPlayer, targetDecode);
        } catch (Throwable error) {
            PlaybackTrace.log(
                    "ijk-runtime-profile",
                    playbackTrace.current(),
                    "action=build-fallback target=%s result=failed errorType=%s",
                    targetPath.label(),
                    error.getClass().getSimpleName());
            return false;
        }
        Player replacementPlayer = replacement.getPlayer();
        try {
            prepareSeq++;
            App.removeCallbacks(runnable);
            App.removeCallbacks(networkProtectionRunnable);
            resetNetworkProtectionSession("ijk-runtime-fallback");
            resetLutRuntimeState("ijk_runtime_fallback", true);
            stopSubtitleTranslation();
            stopNativeAudioSession();
            stopParse();
            engine.release();
            engine = replacement;
            player = replacementPlayer;
            kernelFallbackState.recordAutomaticTransition(PlayerSetting.IJK, targetPlayer);
            playerType = targetPlayer;
            playWhenReady = wasPlayWhenReady;
            hardDecodeSwitchRetryArmed = false;
            initTrack = false;
            ijkRuntimeTemporaryFallback = true;
            pendingIjkRuntimeFallbackReparse = false;
            callback.onPlayerRebuild(player, false);
            PlaybackTrace.log(
                    "ijk-runtime-profile",
                    playbackTrace.current(),
                    "action=switch from=%s target=%s count=%d resume=%d play=%s",
                    decision.fromPath().label(),
                    targetPath.label(),
                    decision.fallbackCount(),
                    position == C.TIME_UNSET ? 0 : position,
                    wasPlayWhenReady);
            pendingIjkRuntimeFallbackReparse = true;
            if (reparseForPlayerSwitch(position, speed, repeat)) {
                return true;
            }
            pendingIjkRuntimeFallbackReparse = false;
            setMediaItem(Constant.TIMEOUT_PLAY);
            if (position > 0) seekTo(position);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
            return true;
        } catch (Throwable error) {
            PlaybackTrace.log(
                    "ijk-runtime-profile",
                    playbackTrace.current(),
                    "action=switch target=%s result=failed errorType=%s",
                    targetPath.label(),
                    error.getClass().getSimpleName());
            try {
                if (engine != replacement) replacement.release();
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    private long ijkRuntimeVodResumePosition(long nowElapsedMs) {
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        PlaybackAutoContext.Fact<PlaybackAutoContext.StreamKind> stream =
                context.resource().streamKind();
        if (!playbackAutoSession.equals(context.session())
                || !stream.isUsable(Math.max(0, nowElapsedMs))
                || stream.value() != PlaybackAutoContext.StreamKind.VOD) {
            return C.TIME_UNSET;
        }
        return Math.max(0, getPosition());
    }

    private static int playerTypeForIjkRuntimePath(
            IjkRuntimeProfilePolicy.Path path) {
        if (path == IjkRuntimeProfilePolicy.Path.MPV) {
            return PlayerSetting.MPV;
        }
        if (path == IjkRuntimeProfilePolicy.Path.EXO) {
            return PlayerSetting.EXO;
        }
        return PlayerSetting.IJK;
    }

    /**
     * 同一部作品内实测可播的内核；没有记录或换了作品就返回 {@link PlayerSetting#NONE}。
     *
     * <p>给上层「起播前按历史选内核」用：历史只记录用户的选择，不代表这份流在这台设备上跑得动，
     * 所以实测结论优先。</p>
     */
    public int effectivePlayerFor(String key) {
        if (effectiveKernelPlayer == PlayerSetting.NONE) return PlayerSetting.NONE;
        if (TextUtils.isEmpty(key) || !key.equals(effectiveKernelKey)) return PlayerSetting.NONE;
        return effectiveKernelPlayer;
    }

    /** 新内核真正起播（READY）才算数：换核后立刻失败的内核不能变成「实测内核」。 */
    private void confirmEffectiveKernel() {
        int pending = pendingEffectiveKernelPlayer;
        String key = pendingEffectiveKernelKey;
        pendingEffectiveKernelPlayer = PlayerSetting.NONE;
        pendingEffectiveKernelKey = null;
        if (pending == PlayerSetting.NONE || TextUtils.isEmpty(key)) return;
        effectiveKernelKey = key;
        effectiveKernelPlayer = playerType;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "effective-kernel key=%s player=%s",
                key, getPlayerText(playerType));
    }

    private void forgetEffectiveKernel() {
        effectiveKernelKey = null;
        effectiveKernelPlayer = PlayerSetting.NONE;
        pendingEffectiveKernelKey = null;
        pendingEffectiveKernelPlayer = PlayerSetting.NONE;
    }

    private void restoreKernelForNewPlayback() {
        // 上一次播放遗留的候选内核不许跨作品结账。
        pendingEffectiveKernelKey = null;
        pendingEffectiveKernelPlayer = PlayerSetting.NONE;
        // 同一部作品的自动连播沿用实测内核：回退判据是解码器/站源能力，不会因为换了一集而变。
        int effective = effectivePlayerFor(getKey());
        if (effective != PlayerSetting.NONE) {
            kernelFallbackState.clear();
            if (effective != playerType) preparePlayer(effective);
            return;
        }
        int intended = kernelFallbackState.consumeOr(playerType);
        if (intended != playerType) preparePlayer(intended);
    }

    private void prepareIjkRuntimeForUserPlayback() {
        ijkRuntimeManualOverride = false;
        pendingIjkRuntimeFallbackReparse = false;
        if (!ijkRuntimeTemporaryFallback) return;
        if (PlayerSetting.getActivePlayer() != PlayerSetting.IJK
                || !PlaybackPerformanceSetting.isAuto(PlayerSetting.IJK)) {
            ijkRuntimeTemporaryFallback = false;
            return;
        }
        if (engine instanceof IjkPlayerEngine && engine.isHard()) {
            playerType = PlayerSetting.IJK;
            ijkRuntimeTemporaryFallback = false;
            return;
        }
        PlayerEngine replacement;
        try {
            replacement = buildEngine(PlayerSetting.IJK, PlayerEngine.HARD);
        } catch (Throwable error) {
            PlaybackTrace.log(
                    "ijk-runtime-profile",
                    playbackTrace.current(),
                    "action=restore-default result=failed errorType=%s",
                    error.getClass().getSimpleName());
            return;
        }
        try {
            prepareSeq++;
            stopSubtitleTranslation();
            stopNativeAudioSession();
            if (engine != null) engine.release();
            engine = replacement;
            player = replacement.getPlayer();
            playerType = PlayerSetting.IJK;
            callback.onPlayerRebuild(player, false);
            ijkRuntimeTemporaryFallback = false;
            PlaybackTrace.log(
                    "ijk-runtime-profile",
                    playbackTrace.current(),
                    "action=restore-default target=ijk-hard result=applied");
        } catch (Throwable error) {
            PlaybackTrace.log(
                    "ijk-runtime-profile",
                    playbackTrace.current(),
                    "action=restore-default result=failed errorType=%s",
                    error.getClass().getSimpleName());
        }
    }

    private void beginIjkRuntimeManualOverride() {
        ijkRuntimeManualOverride = true;
        ijkRuntimeTemporaryFallback = false;
        pendingIjkRuntimeFallbackReparse = false;
        ijkRuntimeProfileController.cancel(playbackAutoSession);
    }

    private void publishIjkRuntimeObservation(
            IjkRuntimeProfileController.Observation observation,
            long nowElapsedMs) {
        if (observation == null || !observation.material()) return;
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "profile", observation.profileId(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "rebuffer_count", observation.rebufferCount(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        addNumberInput(inputs, "drop_rate_permille",
                observation.dropRatePermille(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM);
        addNumberInput(inputs, "rendered_ratio_permille",
                observation.renderedRatioPermille(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM);
        addNumberInput(inputs, "native_growth_bytes",
                observation.nativeHeapGrowthBytes(),
                PlaybackAutoContext.ValueSource.SYSTEM_API,
                PlaybackAutoContext.Confidence.MEDIUM);
        addNumberInput(inputs, "pss_growth_bytes",
                observation.pssGrowthBytes(),
                PlaybackAutoContext.ValueSource.SYSTEM_API,
                PlaybackAutoContext.Confidence.LOW);
        PlaybackTelemetry.DecisionOutcome outcome =
                observation.fallbackSucceeded()
                        ? PlaybackTelemetry.DecisionOutcome.APPLIED
                        : observation.action()
                        == IjkRuntimeProfileController.ObservationAction.STABLE
                        ? PlaybackTelemetry.DecisionOutcome.SELECTED
                        : PlaybackTelemetry.DecisionOutcome.OBSERVED;
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_RUNTIME_PROFILE,
                        outcome,
                        observation.path().label(),
                        observation.action().label(),
                        observation.path().label(),
                        observation.reason().label(),
                        "none",
                        inputs),
                nowElapsedMs);
        PlaybackTrace.log(
                "ijk-runtime-profile",
                playbackTrace.current(),
                "action=%s reason=%s key=%s path=%s stable=%s fallbackSuccess=%s rebuffers=%d dropPermille=%d renderedPermille=%d nativeGrowth=%d pssGrowth=%d",
                observation.action().label(),
                observation.reason().label(),
                observation.profileId(),
                observation.path().label(),
                observation.health().stable(),
                observation.fallbackSucceeded(),
                observation.rebufferCount(),
                observation.dropRatePermille(),
                observation.renderedRatioPermille(),
                observation.nativeHeapGrowthBytes(),
                observation.pssGrowthBytes());
    }

    private void publishIjkRuntimeFailureDecision(
            IjkRuntimeProfileController.Decision decision,
            long nowElapsedMs) {
        if (decision == null
                || decision.reason()
                == IjkRuntimeProfileController.Reason.NOT_MANAGED) return;
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "profile", decision.profileId(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "failure_kind", decision.assessment().kind().label(),
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "fallback_count", decision.fallbackCount(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "failure_persisted", decision.failurePersisted(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "fallback_failure_recorded",
                decision.fallbackFailureRecorded(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_RUNTIME_PROFILE,
                        decision.requestsSwitch()
                                ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                                : PlaybackTelemetry.DecisionOutcome.HELD,
                        decision.fromPath().label(),
                        decision.targetPath() == null
                                ? "hold" : decision.targetPath().label(),
                        decision.requestsSwitch()
                                ? "switch-pending" : decision.fromPath().label(),
                        decision.reason().label(),
                        decision.requestsSwitch()
                                ? "none" : decision.reason().label(),
                        inputs),
                nowElapsedMs);
        PlaybackTrace.log(
                "ijk-runtime-profile",
                playbackTrace.current(),
                "action=%s reason=%s key=%s from=%s target=%s kind=%s persist=%s fallbackCount=%d",
                decision.action().label(),
                decision.reason().label(),
                decision.profileId(),
                decision.fromPath().label(),
                decision.targetPath() == null
                        ? "none" : decision.targetPath().label(),
                decision.assessment().kind().label(),
                decision.failurePersisted(),
                decision.fallbackCount());
    }

    private void publishIjkRuntimeSwitchStartFailure(String reason) {
        long now = SystemClock.elapsedRealtime();
        IjkRuntimeProfileController.Snapshot snapshot =
                ijkRuntimeProfileController.snapshot();
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.IJK_RUNTIME_PROFILE,
                        PlaybackTelemetry.DecisionOutcome.FAILED,
                        snapshot.currentPath().label(),
                        snapshot.currentPath().label(),
                        "failed",
                        IjkRuntimeProfileController.Reason
                                .SWITCH_START_FAILED.label(),
                        PlaybackTelemetry.safeLabel(reason),
                        List.of(
                                PlaybackTelemetry.DecisionInput.number(
                                        "fallback_count",
                                        snapshot.fallbackCount(),
                                        PlaybackAutoContext.ValueSource
                                                .PLAYER_MANAGER,
                                        PlaybackAutoContext.Confidence.HIGH))),
                now);
    }

    private void onMpvResourceMemoryUpdate(PlaybackMemoryCoordinator.Update update) {
        if (update == null || !playbackAutoSession.active()
                || !playbackAutoSession.equals(update.session())) return;
        evaluateMpvCaches(
                MpvForwardCacheController.Trigger.MEMORY,
                MpvBackCacheController.Trigger.MEMORY,
                MpvBackCachePolicy.SeekObservation.none(),
                SystemClock.elapsedRealtime());
    }

    private void onMpvResourceSystemUpdate(
            PlaybackSystemConditionCoordinator.Update update) {
        if (update == null || !playbackAutoSession.active()
                || !playbackAutoSession.equals(update.session())) return;
        evaluateMpvCaches(
                MpvForwardCacheController.Trigger.RESOURCE,
                MpvBackCacheController.Trigger.RESOURCE,
                MpvBackCachePolicy.SeekObservation.none(),
                SystemClock.elapsedRealtime());
    }

    private void evaluateMpvCaches(
            MpvForwardCacheController.Trigger forwardTrigger,
            MpvBackCacheController.Trigger backTrigger,
            MpvBackCachePolicy.SeekObservation seekObservation,
            long nowElapsedMs) {
        if (!(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) || !playbackAutoSession.active()) return;
        long now = Math.max(0, nowElapsedMs);
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        boolean automaticForward = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.BUFFER_BYTES);
        boolean automaticBack = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.BACK_BUFFER);
        boolean automaticPreload = PlaybackPerformanceSetting.isAuto(
                PlayerSetting.MPV,
                PlaybackPerformanceCatalog.PRELOAD);
        boolean automatic = automaticForward || automaticBack || automaticPreload;
        boolean performancePriority = MpvPerformanceSetting.isPerformancePriority();
        MpvForwardCacheController.Snapshot forwardBefore = mpvForwardCacheController.snapshot();
        MpvBackCacheController.Snapshot backBefore = mpvBackCacheController.snapshot();
        long baseline = forwardBefore.initialBaselineBytes() > 0
                ? forwardBefore.initialBaselineBytes() : MpvForwardCachePolicy.MIN_FORWARD_BYTES;
        long resourceForward = forwardBefore.controlledTargetBytes() > 0
                ? forwardBefore.controlledTargetBytes() : baseline;
        long resourceBack = backBefore.controlledTargetBytes() >= 0
                ? backBefore.controlledTargetBytes() : 0;
        MpvResourcePressurePolicy.Assessment resourceAssessment =
                MpvResourcePressurePolicy.assess(
                        context,
                        automatic,
                        isMpv(),
                        performancePriority,
                        now);
        MpvResourcePressureController.Snapshot resourceBefore =
                mpvResourcePressureController.snapshot();
        MpvResourcePressureController.Trigger resourceTrigger =
                mpvResourceTrigger(forwardTrigger, backTrigger);
        MpvResourcePressureController.Decision resourceDecision =
                mpvResourcePressureController.evaluate(
                        playbackAutoSession,
                        context.session(),
                        resourceAssessment,
                        resourceTrigger,
                        resourceForward,
                        resourceBack,
                        now);
        boolean resourcePreloadChanged = resourceBefore.preloadAllowed()
                != resourceDecision.preloadAllowed();
        publishMpvResourcePressureDecision(
                resourceBefore,
                resourceAssessment,
                resourceDecision,
                resourcePreloadChanged,
                now);
        evaluateMpvPreload(mpv, context, resourceDecision, automaticPreload,
                performancePriority, now);
        MpvForwardCachePolicy.Assessment forwardAssessment = MpvForwardCachePolicy.assess(
                context,
                automaticForward,
                isMpv(),
                performancePriority,
                baseline,
                now);
        MpvForwardCacheController.Decision forwardDecision = !automaticForward
                || forwardTrigger == null
                ? null : mpvForwardCacheController.evaluate(
                playbackAutoSession, context.session(), forwardAssessment, resourceDecision,
                forwardTrigger, now);
        MpvForwardCacheController.Snapshot forwardEvaluated =
                mpvForwardCacheController.snapshot();
        long currentForward = !automaticForward
                ? mpv.getConfiguredForwardCacheBytes()
                : forwardEvaluated.controlledTargetBytes() > 0
                ? forwardEvaluated.controlledTargetBytes() : baseline;
        long targetForward = forwardDecision != null && forwardDecision.requestsApply()
                ? forwardDecision.targetBytes() : currentForward;

        boolean seekableForBack = isCurrentMpvMediaSeekable()
                || backTrigger == MpvBackCacheController.Trigger.REBUILD
                && backBefore.controlledTargetBytes() > 0;
        MpvBackCachePolicy.Request backRequest = MpvBackCachePolicy.requestFrom(
                context,
                automaticBack,
                isMpv(),
                performancePriority,
                seekableForBack,
                isCurrentMpvMediaLive(),
                targetForward,
                forwardAssessment,
                now);
        MpvBackCachePolicy.Assessment backAssessment =
                MpvBackCachePolicy.resolve(backRequest);
        MpvBackCacheController.Decision backDecision = !automaticBack
                || backTrigger == null
                ? null : mpvBackCacheController.evaluate(
                playbackAutoSession, context.session(), backAssessment, resourceDecision,
                backTrigger, seekObservation, now);
        MpvBackCacheController.Snapshot backEvaluated = mpvBackCacheController.snapshot();
        long currentBack = !automaticBack
                ? mpv.getConfiguredBackCacheBytes()
                : backEvaluated.controlledTargetBytes() >= 0
                ? backEvaluated.controlledTargetBytes() : 0;
        long targetBack = backDecision != null && backDecision.requestsApply()
                ? backDecision.targetBytes() : currentBack;
        if (automaticForward && !automaticBack && targetBack > targetForward) {
            targetForward = targetBack;
        } else if (!automaticForward && automaticBack
                && targetBack > targetForward) {
            targetBack = targetForward;
        }

        boolean cacheExpansionAllowed = experimentAllowed(
                PlaybackExperimentPolicy.Action.MPV_CACHE_EXPANSION);
        boolean forwardPolicyRequested = forwardDecision != null
                && forwardDecision.requestsApply();
        boolean backPolicyRequested = backDecision != null
                && backDecision.requestsApply();
        boolean forwardRequested = forwardPolicyRequested
                && (targetForward <= currentForward || cacheExpansionAllowed);
        boolean backRequested = backPolicyRequested
                && (targetBack <= currentBack || cacheExpansionAllowed);
        boolean expansionSuppressed = forwardPolicyRequested && !forwardRequested
                || backPolicyRequested && !backRequested;
        if (forwardPolicyRequested && !forwardRequested) {
            targetForward = currentForward;
        }
        if (backPolicyRequested && !backRequested) {
            targetBack = currentBack;
        }
        boolean applyRequested = forwardRequested || backRequested;
        boolean forwardStarted = !forwardRequested;
        boolean backStarted = !backRequested;
        boolean coordinatorStarted = false;
        boolean adopted = false;
        boolean accepted = false;
        boolean staged = false;
        String applyResult = expansionSuppressed
                ? "experiment-disabled" : "not-requested";
        MpvCacheTargetCoordinator.Decision combinedDecision = null;
        if (applyRequested) {
            combinedDecision = mpvCacheTargetCoordinator.evaluate(
                    playbackAutoSession, targetForward, targetBack);
            if (forwardRequested) {
                forwardStarted = mpvForwardCacheController.beginApply(
                        playbackAutoSession, forwardDecision);
            }
            if (backRequested) {
                backStarted = mpvBackCacheController.beginApply(
                        playbackAutoSession, backDecision);
            }
            boolean controllersStarted = forwardStarted && backStarted;
            if (controllersStarted && combinedDecision.requestsApply()) {
                coordinatorStarted = mpvCacheTargetCoordinator.beginApply(
                        playbackAutoSession, combinedDecision);
                MpvPlayer.AutoCacheBaselineResult result = coordinatorStarted
                        ? mpv.applyAutoCacheBaseline(
                        playbackTrace.current(), targetForward, targetBack)
                        : MpvPlayer.AutoCacheBaselineResult.REJECTED;
                accepted = result.accepted();
                staged = result.staged();
                applyResult = result.label();
                if (coordinatorStarted) {
                    mpvCacheTargetCoordinator.completeApply(
                            playbackAutoSession, combinedDecision, accepted, staged);
                }
            } else if (controllersStarted
                    && combinedDecision.reason()
                    == MpvCacheTargetCoordinator.Reason.TARGET_STABLE) {
                adopted = true;
                accepted = true;
                applyResult = "already-applied";
            } else if (!controllersStarted) {
                applyResult = "controller-rejected";
            } else {
                applyResult = combinedDecision.reason().label();
            }
            boolean controllerAccepted = accepted && (coordinatorStarted || adopted);
            if (forwardRequested && forwardStarted) {
                mpvForwardCacheController.completeApply(
                        playbackAutoSession, forwardDecision,
                        controllerAccepted, staged, now);
            }
            if (backRequested && backStarted) {
                mpvBackCacheController.completeApply(
                        playbackAutoSession, backDecision,
                        controllerAccepted, staged, now);
            }
            if (controllerAccepted) {
                mpvForwardCacheController.syncNativeTarget(
                        playbackAutoSession, targetForward);
                mpvBackCacheController.syncNativeTarget(
                        playbackAutoSession, targetBack);
            }
        }

        MpvForwardCacheController.Snapshot forwardAfter = mpvForwardCacheController.snapshot();
        MpvBackCacheController.Snapshot backAfter = mpvBackCacheController.snapshot();
        PlayerCacheState cache = mpv.getAutoCacheSnapshot();
        boolean commitStarted = coordinatorStarted || adopted;
        String forwardApplyResult = forwardPolicyRequested && !forwardRequested
                ? "experiment-disabled" : applyResult;
        String backApplyResult = backPolicyRequested && !backRequested
                ? "experiment-disabled" : applyResult;
        if (forwardDecision != null) {
            publishMpvForwardCacheDecision(
                    forwardTrigger,
                    forwardAssessment,
                    forwardDecision,
                    forwardAfter,
                    cache,
                    context,
                    now,
                    forwardRequested && forwardStarted && commitStarted,
                    accepted,
                    staged,
                    forwardApplyResult);
        }
        if (backDecision != null) {
            publishMpvBackCacheDecision(
                    backTrigger,
                    backAssessment,
                    backDecision,
                    backAfter,
                    cache,
                    context,
                    now,
                    backRequested && backStarted && commitStarted,
                    accepted,
                    staged,
                    backApplyResult);
        }
        if (applyRequested || expansionSuppressed) {
            PlaybackTrace.log("mpv-cache-target", playbackTrace.current(),
                    "forward=%d back=%d totalBudget=%d forwardChanged=%s backChanged=%s coordinator=%s result=%s",
                    targetForward, targetBack, backAssessment.totalBudgetBytes(),
                    forwardRequested, backRequested,
                    combinedDecision == null ? "none" : combinedDecision.reason().label(),
                    applyResult);
        }
    }

    private void evaluateMpvPreload(
            MpvPlayerEngine mpv,
            PlaybackAutoContext context,
            MpvResourcePressureController.Decision resourceDecision,
            boolean automatic,
            boolean performancePriority,
            long now) {
        boolean experimentalAutomatic = automatic && experimentAllowed(
                PlaybackExperimentPolicy.Action.MPV_AUTO_PRELOAD);
        MpvPlayer.AutoHlsRuntimeSnapshot hls = mpv.getAutoHlsRuntimeSnapshot();
        MpvPlayer.AutoHlsPreloadRuntimeSnapshot proxy =
                mpv.getAutoHlsPreloadRuntimeSnapshot();
        PlaybackAutoContext.Fact<PlaybackAutoContext.Protocol> protocolFact =
                context.resource().protocol();
        PlaybackAutoContext.Fact<PlaybackAutoContext.StreamKind> streamFact =
                context.resource().streamKind();
        PlaybackAutoContext.Fact<PlaybackAutoContext.PathKind> playerPathFact =
                context.path().playerPath();
        PlaybackAutoContext.Fact<PlaybackAutoContext.PathKind> upstreamPathFact =
                context.path().upstreamPath();
        PlaybackAutoContext.Fact<PlaybackAutoContext.UpstreamState> upstreamStateFact =
                context.path().upstreamState();
        PlaybackAutoContext.Fact<Long> bufferFact =
                context.runtime().bufferedDurationMs();
        PlaybackAutoContext.Fact<Integer> rebufferFact =
                context.runtime().rebufferCount();
        PlaybackAutoContext.Fact<Long> positionFact =
                context.runtime().positionMs();
        boolean protocolUsable = protocolFact.isUsable(now);
        boolean streamUsable = streamFact.isUsable(now);
        PlaybackAutoContext.StreamKind streamKind = streamUsable
                ? streamFact.value() : PlaybackAutoContext.StreamKind.UNKNOWN;
        if (streamKind == PlaybackAutoContext.StreamKind.VOD && !proxy.vod()) {
            streamUsable = false;
            streamKind = PlaybackAutoContext.StreamKind.UNKNOWN;
        }
        boolean bufferUsable = bufferFact.isUsable(now);
        long selectedBits = hls.selectedVariant() == null
                ? 0 : hls.selectedVariant().selectionBitsPerSecond();
        if (selectedBits <= 0 && hls.variants().size() == 1) {
            selectedBits = hls.variants().get(0).selectionBitsPerSecond();
        }
        if (selectedBits <= 0) {
            PlaybackAutoContext.Fact<Long> mediaBitrateFact =
                    context.runtime().mediaBitrateBitsPerSecond();
            if (mediaBitrateFact.isUsable(now) && mediaBitrateFact.value() > 0) {
                selectedBits = mediaBitrateFact.value();
            }
        }
        boolean buffering = player != null
                && player.getPlaybackState() == Player.STATE_BUFFERING;
        MpvPreloadPolicy.Request request = new MpvPreloadPolicy.Request(
                experimentalAutomatic,
                isMpv(),
                performancePriority,
                proxy.preloadConfigured(),
                protocolUsable ? protocolFact.value()
                        : PlaybackAutoContext.Protocol.UNKNOWN,
                protocolUsable,
                streamKind,
                streamUsable,
                playerPathFact.isUsable(now) ? playerPathFact.value()
                        : PlaybackAutoContext.PathKind.UNKNOWN,
                playerPathFact.isUsable(now),
                upstreamPathFact.isUsable(now) ? upstreamPathFact.value()
                        : PlaybackAutoContext.PathKind.UNKNOWN,
                upstreamPathFact.isUsable(now),
                upstreamStateFact.isUsable(now) ? upstreamStateFact.value()
                        : PlaybackAutoContext.UpstreamState.UNKNOWN,
                upstreamStateFact.isUsable(now),
                resourceDecision.preloadAllowed(),
                proxy.cacheEnabled(),
                proxy.cacheStorageKnown(),
                proxy.cacheBudgetAvailable(),
                proxy.cacheCircuitOpen(),
                proxy.upstreamBitsPerSecond(),
                proxy.throughputKnown(),
                proxy.throughputFresh(),
                proxy.throughputSampleAtElapsedMs(),
                selectedBits,
                bufferUsable,
                bufferUsable ? bufferFact.value() : 0,
                bufferUsable ? bufferFact.sampledAtElapsedMs() : -1,
                rebufferFact.hasValue() ? rebufferFact.value() : 0,
                buffering,
                false,
                false,
                proxy.foregroundRequests(),
                context.revision());
        MpvPreloadController.Snapshot before = mpvPreloadController.snapshot();
        MpvPreloadController.Decision decision = mpvPreloadController.evaluate(
                playbackAutoSession, context.session(), request, now);
        boolean automaticPreloadManaged = MpvPreloadPolicy.ownsProxyControl(
                automatic, performancePriority);
        boolean gateChanged = mpv.updateAutomaticPreloadControl(
                automaticPreloadManaged,
                experimentalAutomatic && resourceDecision.preloadAllowed(),
                experimentalAutomatic && decision.preloadAllowed());
        boolean scheduled = false;
        if (experimentalAutomatic && automaticPreloadManaged
                && decision.preloadAllowed()
                && positionFact.isUsable(now)) {
            mpv.requestAutomaticHlsPreload(Math.max(0, positionFact.value()));
            scheduled = true;
        }
        publishMpvPreloadDecision(
                before, decision, request, proxy, gateChanged, scheduled, now);
    }

    private void publishMpvPreloadDecision(
            MpvPreloadController.Snapshot before,
            MpvPreloadController.Decision decision,
            MpvPreloadPolicy.Request request,
            MpvPlayer.AutoHlsPreloadRuntimeSnapshot proxy,
            boolean gateChanged,
            boolean scheduled,
            long now) {
        PlaybackTelemetry.DecisionOutcome outcome;
        if (decision.policyReason() == MpvPreloadPolicy.Reason.CONFIG_PRIORITY
                || decision.policyReason() == MpvPreloadPolicy.Reason.NOT_AUTOMATIC) {
            outcome = PlaybackTelemetry.DecisionOutcome.SUPPRESSED;
        } else if (gateChanged || decision.cancellationRequested()
                || decision.action() == MpvPreloadController.Action.ALLOW) {
            outcome = PlaybackTelemetry.DecisionOutcome.REQUESTED;
        } else if (decision.changed()) {
            outcome = PlaybackTelemetry.DecisionOutcome.OBSERVED;
        } else {
            outcome = PlaybackTelemetry.DecisionOutcome.HELD;
        }
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        addNumberInput(inputs, "upstream_bps",
                request.throughputKnown() ? request.upstreamBitsPerSecond() : -1,
                PlaybackAutoContext.ValueSource.PROXY,
                request.throughputKnown()
                        ? PlaybackAutoContext.Confidence.MEDIUM
                        : PlaybackAutoContext.Confidence.UNKNOWN);
        addNumberInput(inputs, "throughput_age_ms",
                request.throughputKnown() ? proxy.throughputAgeMs() : -1,
                PlaybackAutoContext.ValueSource.PROXY,
                request.throughputKnown()
                        ? PlaybackAutoContext.Confidence.MEDIUM
                        : PlaybackAutoContext.Confidence.UNKNOWN);
        addNumberInput(inputs, "selected_bps",
                request.selectedBitsPerSecond() > 0
                        ? request.selectedBitsPerSecond() : -1,
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                request.selectedBitsPerSecond() > 0
                        ? PlaybackAutoContext.Confidence.HIGH
                        : PlaybackAutoContext.Confidence.UNKNOWN);
        addNumberInput(inputs, "ratio_permille", decision.ratioPermille(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "buffer_ms",
                request.bufferUsable() ? request.bufferedDurationMs() : -1,
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                request.bufferUsable()
                        ? PlaybackAutoContext.Confidence.HIGH
                        : PlaybackAutoContext.Confidence.UNKNOWN);
        addNumberInput(inputs, "foreground", request.foregroundRequests(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "cache_physical", proxy.cachePhysicalBytes(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "cache_reserved", proxy.cacheReservedBytes(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "cache_write_budget",
                proxy.cacheNewWriteBudgetBytes(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "cache_effective",
                proxy.cacheEffectiveCapacityBytes(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "recovery_samples", decision.recoverySamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "recovery_ms", decision.recoveryRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "throughput_filter",
                proxy.lastThroughputRejectReason(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "resource_allowed", request.resourcePreloadAllowed(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "cache_budget", request.cacheBudgetAvailable(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "cache_circuit", request.cacheCircuitOpen(),
                PlaybackAutoContext.ValueSource.PROXY,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_PRELOAD,
                        outcome,
                        before.lastDecision().targetLabel(),
                        decision.targetLabel(),
                        scheduled ? "scheduled" : gateChanged
                                ? "gate-updated" : "held",
                        decision.policyReason().label(),
                        decision.reason().label(),
                        inputs),
                now);
        PlaybackTrace.log("mpv-preload", playbackTrace.current(),
                "state=%s action=%s reason=%s policy=%s threads=%d ratio=%d upstream=%d selected=%d buffer=%d foreground=%d cachePhysical=%d cacheReserved=%d cacheBudget=%d cacheEffective=%d circuit=%s recoverySamples=%d recoveryMs=%d gateChanged=%s scheduled=%s",
                decision.state().label(), decision.action().label(),
                decision.reason().label(), decision.policyReason().label(),
                decision.concurrency(), decision.ratioPermille(),
                request.upstreamBitsPerSecond(), request.selectedBitsPerSecond(),
                request.bufferedDurationMs(), request.foregroundRequests(),
                proxy.cachePhysicalBytes(), proxy.cacheReservedBytes(),
                proxy.cacheNewWriteBudgetBytes(),
                proxy.cacheEffectiveCapacityBytes(), proxy.cacheCircuitOpen(),
                decision.recoverySamples(), decision.recoveryRemainingMs(),
                gateChanged, scheduled);
    }

    private static MpvResourcePressureController.Trigger mpvResourceTrigger(
            MpvForwardCacheController.Trigger forwardTrigger,
            MpvBackCacheController.Trigger backTrigger) {
        if (forwardTrigger == MpvForwardCacheController.Trigger.RESOURCE
                || backTrigger == MpvBackCacheController.Trigger.RESOURCE) {
            return MpvResourcePressureController.Trigger.SYSTEM;
        }
        if (forwardTrigger == MpvForwardCacheController.Trigger.MEMORY
                || backTrigger == MpvBackCacheController.Trigger.MEMORY) {
            return MpvResourcePressureController.Trigger.MEMORY;
        }
        if (forwardTrigger == MpvForwardCacheController.Trigger.REBUILD
                || backTrigger == MpvBackCacheController.Trigger.REBUILD) {
            return MpvResourcePressureController.Trigger.REBUILD;
        }
        if (forwardTrigger == MpvForwardCacheController.Trigger.BASELINE
                || backTrigger == MpvBackCacheController.Trigger.BASELINE) {
            return MpvResourcePressureController.Trigger.BASELINE;
        }
        return MpvResourcePressureController.Trigger.RUNTIME;
    }

    private void publishMpvResourcePressureDecision(
            MpvResourcePressureController.Snapshot before,
            MpvResourcePressurePolicy.Assessment assessment,
            MpvResourcePressureController.Decision decision,
            boolean preloadGateChanged,
            long now) {
        MpvResourcePressureController.Snapshot previous = before == null
                ? mpvResourcePressureController.snapshot() : before;
        PlaybackTelemetry.DecisionOutcome outcome = !assessment.active()
                && assessment.reason() == MpvResourcePressurePolicy.Reason.CONFIG_PRIORITY
                ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                : decision.changed() || preloadGateChanged
                ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                : decision.action() == MpvResourcePressureController.Action.STABLE
                ? PlaybackTelemetry.DecisionOutcome.OBSERVED
                : PlaybackTelemetry.DecisionOutcome.HELD;
        String oldValue = mpvResourceTargetLabel(
                previous.forwardCeilingBytes(),
                previous.backCeilingBytes(),
                previous.preloadAllowed());
        String targetValue = decision.targetLabel();
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "level",
                assessment.level().label(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(assessment.memoryUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "memory_pressure",
                assessment.memoryPressure().label(),
                PlaybackAutoContext.ValueSource.SYSTEM_API,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("memory_pressure"));
        inputs.add(assessment.thermalUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "thermal",
                assessment.thermal().label(),
                PlaybackAutoContext.ValueSource.SYSTEM_API,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("thermal"));
        inputs.add(assessment.powerUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "power",
                assessment.power().label(),
                PlaybackAutoContext.ValueSource.SYSTEM_API,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("power"));
        inputs.add(assessment.networkCostUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "network_cost",
                assessment.networkCost().label(),
                PlaybackAutoContext.ValueSource.SYSTEM_API,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("network_cost"));
        inputs.add(assessment.networkSnapshotUsable()
                ? PlaybackTelemetry.DecisionInput.text(
                "data_saver",
                assessment.networkSnapshot().dataSaverState().label(),
                PlaybackAutoContext.ValueSource.SYSTEM_API,
                PlaybackAutoContext.Confidence.HIGH)
                : PlaybackTelemetry.DecisionInput.unknown("data_saver"));
        addNumberInput(inputs, "forward_ceiling", decision.forwardCeilingBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "back_ceiling", decision.backCeilingBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "expansion_allowed",
                decision.expansionAllowed(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "preload_allowed",
                decision.preloadAllowed(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "preload_gate_changed",
                preloadGateChanged,
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        addNumberInput(inputs, "normal_samples", decision.normalSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "cooldown_ms", decision.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_RESOURCE_PRESSURE,
                        outcome,
                        oldValue,
                        targetValue,
                        targetValue,
                        decision.policyReason().label(),
                        decision.reason().label(),
                        inputs),
                now);
        PlaybackTrace.log("mpv-resource-pressure", playbackTrace.current(),
                "state=%s trigger=%s input=%s action=%s reason=%s policy=%s forwardCeiling=%d backCeiling=%d expansion=%s preload=%s gateChanged=%s normalSamples=%d cooldown=%d",
                mpvResourcePressureController.snapshot().state().label(),
                decision.trigger().label(),
                decision.inputLevel().label(),
                decision.action().label(),
                decision.reason().label(),
                decision.policyReason().label(),
                decision.forwardCeilingBytes(),
                decision.backCeilingBytes(),
                decision.expansionAllowed(),
                decision.preloadAllowed(),
                preloadGateChanged,
                decision.normalSamples(),
                decision.cooldownRemainingMs());
    }

    private static String mpvResourceTargetLabel(
            long forwardBytes,
            long backBytes,
            boolean preloadAllowed) {
        return "forward-" + Math.max(0, forwardBytes)
                + "-back-" + Math.max(0, backBytes)
                + "-preload-" + preloadAllowed;
    }

    private void publishMpvForwardCacheDecision(
            MpvForwardCacheController.Trigger trigger,
            MpvForwardCachePolicy.Assessment assessment,
            MpvForwardCacheController.Decision decision,
            MpvForwardCacheController.Snapshot after,
            PlayerCacheState cache,
            PlaybackAutoContext context,
            long now,
            boolean started,
            boolean accepted,
            boolean staged,
            String applyResult) {
        PlaybackTelemetry.DecisionOutcome outcome;
        if (!assessment.active()
                && assessment.inactiveReason() == MpvForwardCachePolicy.Reason.CONFIG_PRIORITY) {
            outcome = PlaybackTelemetry.DecisionOutcome.SUPPRESSED;
        } else if ("experiment-disabled".equals(applyResult)) {
            outcome = PlaybackTelemetry.DecisionOutcome.SUPPRESSED;
        } else if (!decision.requestsApply()) {
            outcome = PlaybackTelemetry.DecisionOutcome.OBSERVED;
        } else if (!started || !accepted) {
            outcome = PlaybackTelemetry.DecisionOutcome.FAILED;
        } else if (staged) {
            outcome = PlaybackTelemetry.DecisionOutcome.REQUESTED;
        } else {
            outcome = PlaybackTelemetry.DecisionOutcome.APPLIED;
        }
        String oldValue = forwardTargetLabel(decision.oldNativeTargetBytes());
        String targetValue = forwardTargetLabel(decision.targetBytes());
        String resultValue = forwardTargetLabel(after.nativeTargetBytes());
        String suppression = "experiment-disabled".equals(applyResult)
                ? "experiment-disabled"
                : !decision.requestsApply()
                ? decision.reason().label()
                : !started
                ? "action-rejected"
                : !accepted
                ? "native-apply-failed"
                : "none";
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        addBitrateInput(inputs, "average_bps", assessment.averageBitrate());
        addBitrateInput(inputs, "peak_bps", assessment.peakBitrate());
        addNumberInput(inputs, "media_target", assessment.mediaReliable()
                ? assessment.mediaTargetBytes() : -1,
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "safe_capacity", assessment.safeTargetBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "initial_baseline", after.initialBaselineBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "actual_fw", cache.forwardBytes(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM);
        addNumberInput(inputs, "actual_total", cache.totalBytes(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM);
        PlaybackAutoContext.Fact<PlaybackAutoContext.MemorySnapshot> memoryFact =
                context.device().memorySnapshot();
        addNumberInput(inputs, "native_heap",
                memoryFact.isUsable(now) && memoryFact.value().nativeHeapAllocatedBytes() != null
                        ? memoryFact.value().nativeHeapAllocatedBytes() : -1,
                memoryFact.isUsable(now) ? memoryFact.source() : PlaybackAutoContext.ValueSource.UNKNOWN,
                memoryFact.isUsable(now) ? memoryFact.confidence() : PlaybackAutoContext.Confidence.UNKNOWN);
        PlaybackAutoContext.Fact<Long> pssFact = context.device().diagnosticPssBytes();
        addNumberInput(inputs, "diagnostic_pss",
                pssFact.isUsable(now) ? pssFact.value() : -1,
                pssFact.isUsable(now) ? pssFact.source() : PlaybackAutoContext.ValueSource.UNKNOWN,
                pssFact.isUsable(now) ? pssFact.confidence() : PlaybackAutoContext.Confidence.UNKNOWN);
        PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> pressureFact =
                context.device().memoryPressure();
        if (pressureFact.isUsable(now)) {
            inputs.add(PlaybackTelemetry.DecisionInput.text(
                    "memory_pressure", pressureFact.value().label(),
                    pressureFact.source(), pressureFact.confidence()));
        } else {
            inputs.add(PlaybackTelemetry.DecisionInput.unknown("memory_pressure"));
        }
        addNumberInput(inputs, "stable_samples", after.demandSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "cooldown_ms", decision.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_FORWARD_CACHE,
                        outcome,
                        oldValue,
                        targetValue,
                        resultValue,
                        decision.reason().label(),
                        suppression,
                        inputs),
                now);
        PlaybackTrace.log("mpv-forward-cache", playbackTrace.current(),
                "state=%s trigger=%s action=%s reason=%s old=%s target=%s result=%s fw=%d total=%d stable=%d cooldown=%d apply=%s",
                after.state().label(), trigger == null ? "runtime" : trigger.label(),
                decision.action().label(), decision.reason().label(), oldValue,
                targetValue, resultValue, cache.forwardBytes(), cache.totalBytes(),
                after.demandSamples(), decision.cooldownRemainingMs(), applyResult);
    }

    private void publishMpvBackCacheDecision(
            MpvBackCacheController.Trigger trigger,
            MpvBackCachePolicy.Assessment assessment,
            MpvBackCacheController.Decision decision,
            MpvBackCacheController.Snapshot after,
            PlayerCacheState cache,
            PlaybackAutoContext context,
            long now,
            boolean started,
            boolean accepted,
            boolean staged,
            String applyResult) {
        PlaybackTelemetry.DecisionOutcome outcome;
        if (!assessment.active()
                && assessment.reason() == MpvBackCachePolicy.Reason.CONFIG_PRIORITY) {
            outcome = PlaybackTelemetry.DecisionOutcome.SUPPRESSED;
        } else if ("experiment-disabled".equals(applyResult)) {
            outcome = PlaybackTelemetry.DecisionOutcome.SUPPRESSED;
        } else if (!decision.requestsApply()) {
            outcome = PlaybackTelemetry.DecisionOutcome.OBSERVED;
        } else if (!started || !accepted) {
            outcome = PlaybackTelemetry.DecisionOutcome.FAILED;
        } else if (staged) {
            outcome = PlaybackTelemetry.DecisionOutcome.REQUESTED;
        } else {
            outcome = PlaybackTelemetry.DecisionOutcome.APPLIED;
        }
        String oldValue = backTargetLabel(decision.oldNativeTargetBytes());
        String targetValue = backTargetLabel(decision.targetBytes());
        String resultValue = backTargetLabel(after.nativeTargetBytes());
        String suppression = "experiment-disabled".equals(applyResult)
                ? "experiment-disabled"
                : !decision.requestsApply()
                ? decision.reason().label()
                : !started
                ? "action-rejected"
                : !accepted
                ? "native-apply-failed"
                : "none";
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        addNumberInput(inputs, "seek_distance_ms",
                decision.lastBackwardSeekDistanceMs() > 0
                        ? decision.lastBackwardSeekDistanceMs() : -1,
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                decision.lastBackwardSeekDistanceMs() > 0
                        ? PlaybackAutoContext.Confidence.HIGH
                        : PlaybackAutoContext.Confidence.UNKNOWN);
        addNumberInput(inputs, "seek_evidence", decision.backwardSeekEvidence(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "learned_target", decision.learnedTargetBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "safe_back", assessment.safeBackBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "total_budget", assessment.totalBudgetBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "forward_target", assessment.forwardBytes(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "actual_fw", cache.forwardBytes(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM);
        addNumberInput(inputs, "actual_total", cache.totalBytes(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM);
        PlaybackAutoContext.Fact<PlaybackAutoContext.MemoryPressure> pressureFact =
                context.device().memoryPressure();
        if (pressureFact.isUsable(now)) {
            inputs.add(PlaybackTelemetry.DecisionInput.text(
                    "memory_pressure", pressureFact.value().label(),
                    pressureFact.source(), pressureFact.confidence()));
        } else {
            inputs.add(PlaybackTelemetry.DecisionInput.unknown("memory_pressure"));
        }
        addNumberInput(inputs, "normal_samples", after.normalSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "cooldown_ms", decision.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "apply_attempts", after.applyAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_BACK_CACHE,
                        outcome,
                        oldValue,
                        targetValue,
                        resultValue,
                        decision.reason().label(),
                        suppression,
                        inputs),
                now);
        PlaybackTrace.log("mpv-back-cache", playbackTrace.current(),
                "state=%s trigger=%s action=%s reason=%s old=%s target=%s result=%s seekDistance=%d seekEvidence=%d learned=%d safe=%d forward=%d totalBudget=%d fw=%d total=%d cooldown=%d apply=%s",
                after.state().label(), trigger == null ? "runtime" : trigger.label(),
                decision.action().label(), decision.reason().label(), oldValue,
                targetValue, resultValue, decision.lastBackwardSeekDistanceMs(),
                decision.backwardSeekEvidence(), decision.learnedTargetBytes(),
                assessment.safeBackBytes(), assessment.forwardBytes(),
                assessment.totalBudgetBytes(), cache.forwardBytes(), cache.totalBytes(),
                decision.cooldownRemainingMs(), applyResult);
    }

    private boolean isCurrentMpvMediaSeekable() {
        if (player == null
                || !player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
            return false;
        }
        try {
            Timeline timeline = player.getCurrentTimeline();
            int index = player.getCurrentMediaItemIndex();
            if (timeline.isEmpty() || index < 0 || index >= timeline.getWindowCount()) return false;
            Timeline.Window window = new Timeline.Window();
            timeline.getWindow(index, window);
            return window.isSeekable;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isCurrentMpvMediaLive() {
        if (player == null) return false;
        try {
            return player.isCurrentMediaItemLive();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String forwardTargetLabel(long bytes) {
        return bytes < 0 ? "unknown" : "forward-" + bytes;
    }

    private static String backTargetLabel(long bytes) {
        return bytes < 0 ? "unknown" : "back-" + bytes;
    }

    private static void addBitrateInput(
            List<PlaybackTelemetry.DecisionInput> inputs,
            String name,
            MpvForwardCachePolicy.BitrateEvidence evidence) {
        if (evidence != null && evidence.reliable()) {
            inputs.add(PlaybackTelemetry.DecisionInput.number(
                    name, evidence.bitsPerSecond(), evidence.valueSource(), evidence.confidence()));
        } else {
            inputs.add(PlaybackTelemetry.DecisionInput.unknown(name));
        }
    }

    private static void addNumberInput(
            List<PlaybackTelemetry.DecisionInput> inputs,
            String name,
            long value,
            PlaybackAutoContext.ValueSource source,
            PlaybackAutoContext.Confidence confidence) {
        if (value < 0 || source == PlaybackAutoContext.ValueSource.UNKNOWN
                || confidence == PlaybackAutoContext.Confidence.UNKNOWN) {
            inputs.add(PlaybackTelemetry.DecisionInput.unknown(name));
        } else {
            inputs.add(PlaybackTelemetry.DecisionInput.number(name, value, source, confidence));
        }
    }

    private static List<MpvHlsVariantPolicy.Variant> toPolicyVariants(
            List<MpvPlayer.HlsVariant> variants) {
        if (variants == null || variants.isEmpty()) return List.of();
        List<MpvHlsVariantPolicy.Variant> result =
                new ArrayList<>(variants.size());
        for (MpvPlayer.HlsVariant variant : variants) {
            MpvHlsVariantPolicy.Variant mapped = toPolicyVariant(variant);
            if (mapped != null) result.add(mapped);
        }
        return List.copyOf(result);
    }

    @Nullable
    private static MpvHlsVariantPolicy.Variant toPolicyVariant(
            @Nullable MpvPlayer.HlsVariant variant) {
        if (variant == null) return null;
        return new MpvHlsVariantPolicy.Variant(
                variant.bandwidthBitsPerSecond(),
                variant.averageBandwidthBitsPerSecond(),
                variant.width(),
                variant.height());
    }

    private static String hlsOptionLabel(String option) {
        if (TextUtils.isEmpty(option)) return "unset";
        String value = option.trim();
        if ("min".equals(value) || "max".equals(value)
                || "no".equals(value)) return value;
        long bits = optionBits(value);
        return bits > 0 ? "bps-" + bits : "invalid";
    }

    private static long optionBits(String option) {
        if (TextUtils.isEmpty(option)) return 0;
        try {
            return Math.max(0, Long.parseLong(option.trim()));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private record MpvHlsApplyResult(
            boolean started,
            boolean optionAccepted,
            boolean reloadStarted,
            boolean succeeded,
            String optionResult) {

        private MpvHlsApplyResult {
            optionResult = optionResult == null ? "unknown" : optionResult;
        }

        private static MpvHlsApplyResult notRequested() {
            return new MpvHlsApplyResult(
                    false, false, false, false, "not-requested");
        }

        private static MpvHlsApplyResult rejected() {
            return new MpvHlsApplyResult(
                    false, false, false, false, "rejected");
        }
    }

    public void applyPerformanceSettings() {
        if (isExo()) {
            resetNetworkProtectionSession("performance-settings-changed");
            scheduleNetworkProtection(0);
            if (engine instanceof ExoPlayerEngine exo) {
                if (exo.requiresDv7Hdr10FallbackRebuild()) {
                    rebuildAndRestartExo("dv7-fallback-setting-changed");
                } else if (exo.requiresDecoderPrewarmingRebuild()) {
                    rebuildAndRestartExo("decoder-prewarming-setting-changed");
                }
            }
            return;
        }
        if (!isMpv() || spec == null || TextUtils.isEmpty(spec.getUrl()) || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)) return;
        resetMpvOutputEvaluationState();
        mpvSurfaceFallbackTried = false; // An explicit settings change permits a fresh attempt.
        mpvVulkanOpenGlFallbackForItem = false;
        mpvAutoVulkanPinnedForItem = false;
        mpvAutoVulkanDisabledForItem = false;
        mpv.setSurfaceDirectOverride(null);
        mpv.clearHwdecOverride();
        mpv.setVulkanRenderOverride(null);
        mpv.resetDv7HandlingForNewItem();
        mpv.resetDv8HandlingForNewItem();
        prepareMpvFelOutput(mpv);
        rebuildAndRestartMpv(null, "performance-settings-changed");
    }

    private boolean rebuildAndRestartExo(String reason) {
        if (!isExo() || spec == null || TextUtils.isEmpty(spec.getUrl())) {
            return false;
        }
        long position = Math.max(0, player.getCurrentPosition());
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        prepareSeq++;
        App.removeCallbacks(runnable);
        initTrack = false;
        rebuildPlayer();
        playWhenReady = wasPlayWhenReady;
        applySubtitleStyle();
        playbackTrace.mark(PlaybackTrace.Stage.PREPARE,
                "player=" + playerType + " decode=" + engine.getDecode()
                        + " exo=" + reason);
        startWithProxy(spec, position, wasPlayWhenReady);
        startNativeAudioSession(wasPlayWhenReady);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
        App.post(runnable, Constant.TIMEOUT_PLAY);
        return true;
    }

    private boolean rebuildAndRestartMpv(Boolean surfaceDirectOverride, String reason) {
        if (!isMpv() || spec == null || TextUtils.isEmpty(spec.getUrl()) || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)) return false;
        if (com.fongmi.android.tv.api.SiteApi.usesPreparedTransport(spec.getParseResult()) && !mpv.hasProtectedVodLease(spec)) {
            callback.onReload(RELOAD_PREPARED_REFUSED);
            return true;
        }
        long position = MpvSoftwareFallbackPolicy.resumePositionMs(
                player.getCurrentPosition(), pendingInitialStartPositionMs);
        pendingInitialStartPositionMs = C.TIME_UNSET;
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        prepareSeq++;
        resetMpvOutputEvaluationState();
        App.removeCallbacks(runnable);
        Boolean effectiveSurfaceDirectOverride = surfaceDirectOverride;
        if (effectiveSurfaceDirectOverride == null
                && (mpvAutoGpuPinnedForSession || mpvSurfaceFallbackTried)
                && MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO) {
            effectiveSurfaceDirectOverride = false;
        }
        mpv.setSurfaceDirectOverride(effectiveSurfaceDirectOverride);
        initTrack = false;
        rebuildPlayer();
        playWhenReady = wasPlayWhenReady;
        applySubtitleStyle();
        applyMpvAutoInitialControl();
        playbackTrace.mark(PlaybackTrace.Stage.PREPARE, "player=" + playerType + " decode=" + engine.getDecode() + " mpv-output=" + reason);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv-output", "rebuild reason=%s directOverride=%s position=%d play=%s speed=%s repeat=%s spec=%s", reason, effectiveSurfaceDirectOverride, position, wasPlayWhenReady, speed, repeat, debugSpec());
        startWithProxy(spec, position, wasPlayWhenReady);
        scheduleMpvAutoOutputEvaluation();
        startNativeAudioSession(wasPlayWhenReady);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
        App.post(runnable, Constant.TIMEOUT_PLAY);
        return true;
    }

    private void prepareMpvOutputForNewItem() {
        boolean restoreHardware = mpvSoftwareFallback.restoreHardwareForNewItem()
                && engine instanceof MpvPlayerEngine;
        if (restoreHardware) engine.setDecode(PlayerEngine.HARD);
        mpvSoftwareFallback.beginItem();
        resetMpvOutputEvaluationState();
        // 必须在 instanceof 早退之前注入：Exo 和 IJK 也要恢复外挂字幕。
        // 也必须在下面算 externalSubtitleActive 之前，否则 MPV 的输出模式判定
        // 会漏掉这条刚挂上的字幕。
        restorePendingSubtitle();
        mpvSurfaceFallbackTried = false;
        List<Track> persistedTracks = Track.find(getKey());
        Track persistedSubtitle = findRequestedSubtitle(persistedTracks);
        mpvExplicitSubtitlePreference = persistedSubtitle != null;
        if (!(engine instanceof MpvPlayerEngine mpv)) return;
        boolean hwdecOverrideCleared = mpv.clearHwdecOverride();
        mpv.prepareSubtitleForNewItem(persistedSubtitle);
        boolean dv7HandlingChanged = mpv.resetDv7HandlingForNewItem();
        boolean dv8HandlingChanged = mpv.resetDv8HandlingForNewItem();
        boolean clearAutoVulkanRenderer = (mpvAutoVulkanPinnedForItem
                || mpvVulkanOpenGlFallbackForItem) && !mpv.isDv7FelOutputEnabled();
        mpvVulkanOpenGlFallbackForItem = false;
        mpvAutoVulkanPinnedForItem = false;
        mpvAutoVulkanDisabledForItem = false;
        mpv.setVulkanRenderOverride(null);
        boolean automaticOutput = MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO;
        if (shouldKeepVideoShutterClosed()) callback.onPlayerOutputPending();
        mpv.setSurfaceDirectOverride(null);
        boolean autoDirectEligible = MpvAutoOutputPolicy.canStartSurfaceDirect(
                engine.isHard(),
                Util.isLeanback(),
                videoEffectsActive || videoEffectsDirty || MpvPerformanceSetting.isInterpolation()
                        || lutAllowed && LutSetting.isEnabled(),
                MpvConfigStore.hasGpuVideoProcessing());
        if (mpvAutoGpuPinnedForSession
                && MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO) {
            autoDirectEligible = false;
        }
        boolean shouldStartDirect = MpvPerformanceSetting.shouldUseSurfaceDirect(
                autoDirectEligible, Util.isLeanback(), engine.isHard());
        boolean externalSubtitleActive = spec != null && spec.getSubs() != null && !spec.getSubs().isEmpty();
        boolean leaveForSubtitle = MpvAutoOutputPolicy.shouldLeaveSurfaceDirectForSubtitle(
                automaticOutput, mpv.isSurfaceDirect(), externalSubtitleActive, mpvExplicitSubtitlePreference);
        if (leaveForSubtitle) shouldStartDirect = false;
        if (automaticOutput && MpvPerformanceSetting.isAutoSurfaceDirectEnabled()
                && mpv.isConfiguredSurfaceDirect() && shouldStartDirect) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv-output", "preserve direct output for new item reason=auto-sticky");
            return;
        }
        if (mpv.isConfiguredSurfaceDirect() == shouldStartDirect
                && !hwdecOverrideCleared && !restoreHardware
                && !clearAutoVulkanRenderer && !dv7HandlingChanged && !dv8HandlingChanged) return;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv-output", "prepare new item rebuild currentDirect=%s desiredDirect=%s mode=%s hwdecOverrideCleared=%s clearAutoVulkan=%s dv7HandlingChanged=%s dv8HandlingChanged=%s", mpv.isSurfaceDirect(), shouldStartDirect, MpvPerformanceSetting.getOutputModeText(), hwdecOverrideCleared, clearAutoVulkanRenderer, dv7HandlingChanged, dv8HandlingChanged);
        mpv.setSurfaceDirectOverride(shouldStartDirect);
        rebuildPlayer();
    }

    /**
     * 把宿主放在 spec 上的待恢复字幕挂进字幕列表。
     *
     * <p>发生在 {@code setMediaItem} 之前，所以走的是正常起播路径——不会触发
     * {@link #setSub(Sub)} 里的重启分支，用户也就看不到画面闪一下。三个内核
     * 统一从 {@code PlaySpec.subs} 取字幕，因此这里不区分内核。
     */
    private void restorePendingSubtitle() {
        Sub sub = pendingRestoreSub;
        pendingRestoreSub = null;
        if (spec == null || sub == null) return;
        // setSub() 内部会先 remove 再插首位，源站自带同一个 url 时天然幂等。
        spec.setSub(sub);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("subtitle-restore", "inject persisted subtitle name=%s key=%s", sub.getName(), getKey());
    }

    private void resetMpvOutputRuntime() {
        resetMpvOutputEvaluationState();
        mpvSurfaceFallbackTried = false;
        mpvAutoGpuPinnedForSession = false;
        mpvAutoVulkanPinnedForItem = false;
        mpvAutoVulkanDisabledForItem = false;
        mpvVulkanOpenGlFallbackForItem = false;
        lastMpvFrameTimingLogMs = 0;
        if (engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) {
            mpv.setSurfaceDirectOverride(null);
            mpv.clearHwdecOverride();
            mpv.setVulkanRenderOverride(null);
        }
    }

    private void resetMpvOutputEvaluationState() {
        mpvAutoOutputEvaluated = false;
        mpvAutoOutputFrameReady = false;
        mpvAutoOutputEvaluationScheduled = false;
        mpvAutoOutputProbeGaveUp = false;
        mpvAutoOutputProbeAttempts = 0;
        mpvVulkanFallbackTried = false;
        mpvCopyFallbackTried = false;
        mpvOutputEvaluationSeq++;
    }

    private void scheduleMpvAutoOutputEvaluation() {
        if (!isMpv()
                || !shouldEvaluateMpvOutput()) return;
        if (mpvAutoOutputEvaluated || mpvAutoOutputEvaluationScheduled) return;
        mpvAutoOutputEvaluationScheduled = true;
        int seq = ++mpvOutputEvaluationSeq;
        App.post(() -> {
            if (seq != mpvOutputEvaluationSeq) return;
            mpvAutoOutputEvaluationScheduled = false;
            if (mpvHlsManagedReload) {
                scheduleMpvAutoOutputEvaluation();
                return;
            }
            mpvAutoOutputProbeAttempts++;
            boolean evaluated = evaluateMpvAutoOutput();
            if (!evaluated && !mpvAutoOutputEvaluated && mpvAutoOutputProbeAttempts < MPV_AUTO_OUTPUT_PROBE_MAX_ATTEMPTS) {
                scheduleMpvAutoOutputEvaluation();
            } else if (!evaluated) {
                // Probing gave up without a decision. Release the shutter so the
                // picture is never withheld indefinitely; a later size or track
                // callback can still re-run the evaluation, so this must not set
                // mpvAutoOutputEvaluated — that would end automatic output for
                // the whole item.
                // Set the latch first: onPlayerOutputReady re-enters syncShutter
                // synchronously, which re-reads shouldKeepVideoShutterClosed().
                mpvAutoOutputProbeGaveUp = true;
                callback.onPlayerOutputReady();
                if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv-output", "auto probe exhausted attempts=%d size=%dx%d tracksEmpty=%s", mpvAutoOutputProbeAttempts, getVideoWidth(), getVideoHeight(), engine == null || engine.getCurrentTracks() == null || engine.getCurrentTracks().isEmpty());
            }
        }, MPV_AUTO_OUTPUT_PROBE_INTERVAL_MS);
    }

    private boolean evaluateMpvAutoOutput() {
        if (!isMpv() || mpvAutoOutputEvaluated
                || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)) return true;
        if (mpvHlsManagedReload) return false;
        if (mpv.isDv7FelRequested() && !mpv.isNativeOutputSelectionReady()) return false;
        prepareMpvFelOutput(mpv);
        if (mpv.isDv7FelOutputEnabled()) {
            // Already selected by native before decoder initialization. A
            // second App-level transition would reopen the same media.
            mpvAutoOutputEvaluated = true;
            return true;
        }
        Tracks tracks = engine.getCurrentTracks();
        boolean tracksReady = tracks != null && !tracks.isEmpty();
        if (!tracksReady) return false;
        boolean automaticOutput = MpvPerformanceSetting.getOutputMode()
                == MpvPerformanceSetting.OUTPUT_AUTO;
        Format format = tracksReady ? engine.getVideoFormat() : null;
        PlayerEngine.VideoPlaybackDetails videoDetails = engine.getVideoPlaybackDetails();
        boolean dolbyVision = videoDetails != null
                && videoDetails.hasDolbyVisionSource();
        // P8 HDR10 compatibility is also required with an explicit output
        // backend. Leave other explicit-mode content on its existing path.
        if (!automaticOutput && (!mpv.isHard() || !dolbyVision
                || videoDetails.dolbyVisionProfile() != 8)) {
            mpvAutoOutputEvaluated = true;
            return true;
        }
        if (!dolbyVision && (format == null || !tracks.containsType(C.TRACK_TYPE_VIDEO))) {
            return false;
        }
        VideoSize probedSize = mpv.getVideoSizeSnapshot();
        int width = format != null && format.width > 0 ? format.width : probedSize.width > 0 ? probedSize.width : getVideoWidth();
        int height = format != null && format.height > 0 ? format.height : probedSize.height > 0 ? probedSize.height : getVideoHeight();
        if (width <= 0 || height <= 0) return false;
        boolean externalSubtitleActive = spec != null && spec.getSubs() != null && !spec.getSubs().isEmpty();
        boolean earlyEvaluation = false;
        boolean subtitleActive = externalSubtitleActive || mpvExplicitSubtitlePreference;
        boolean lutOrFilterActive = videoEffectsActive || videoEffectsDirty || lutAllowed && LutSetting.isEnabled() || MpvPerformanceSetting.isInterpolation();
        boolean customGpuProcessing = MpvConfigStore.hasGpuVideoProcessing();
        boolean dv7Hdr10FallbackEnabled = dolbyVision
                && videoDetails.dolbyVisionProfile() == 7
                && mpv.isDv7Hdr10Active();
        MpvAutoOutputPolicy.DolbyVisionSupport dolbyVisionSupport = dolbyVision
                ? CodecCapabilityInspector.dolbyVisionSupport(
                App.get(), videoDetails, format, width, height)
                : MpvAutoOutputPolicy.DolbyVisionSupport.UNKNOWN;
        MpvAutoOutputPolicy.DolbyVisionSupport profile81Support =
                dolbyVision && videoDetails.dolbyVisionProfile() == 7
                        && PlaybackPerformanceSetting.getMpvDv7HandlingMode()
                        == PlaybackPerformanceSetting.DV7_HANDLING_P81
                        ? CodecCapabilityInspector.dolbyVisionProfileSupport(
                        App.get(), 8, videoDetails.dolbyVisionLevel(),
                        videoDetails.sourceCodecs(), format, width, height)
                        : MpvAutoOutputPolicy.DolbyVisionSupport.UNKNOWN;
        boolean dv7HandlingChanged = dolbyVision
                && videoDetails.dolbyVisionProfile() == 7
                && mpv.updateDv7Handling(dolbyVisionSupport, profile81Support);
        MpvAutoOutputPolicy.DolbyVisionSupport hevcHdr10Support =
                dolbyVision && videoDetails.dolbyVisionProfile() == 8
                        ? CodecCapabilityInspector.hevcHdr10Support(
                        App.get(), format, width, height)
                        : MpvAutoOutputPolicy.DolbyVisionSupport.UNKNOWN;
        boolean dv8HandlingChanged = dolbyVision
                && videoDetails.dolbyVisionProfile() == 8
                && mpv.updateDv8Handling(dolbyVisionSupport, hevcHdr10Support);
        if (!automaticOutput) {
            mpvAutoOutputEvaluated = true;
            if (dv8HandlingChanged) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv-output", "P8 compatibility handling=%s dvSupport=%s hdr10Support=%s explicitOutput=%d", mpv.getDv8HandlingOption(), dolbyVisionSupport, hevcHdr10Support, MpvPerformanceSetting.getOutputMode());
                // Preserve the chosen output/render backend and decode mode.
                rebuildAndRestartMpv(null, "compat-dv8-" + mpv.getDv8HandlingOption());
            }
            return true;
        }
        dv7Hdr10FallbackEnabled = dolbyVision
                && videoDetails.dolbyVisionProfile() == 7
                && mpv.isDv7Hdr10Active();
        MpvAutoOutputPolicy.Decision decision = MpvAutoOutputPolicy.evaluate(
                width, height, mpv.isHardwareOutputEligible(),
                Util.isLeanback(), lutOrFilterActive, customGpuProcessing,
                dolbyVisionSupport,
                dolbyVision ? videoDetails.dolbyVisionProfile() : C.INDEX_UNSET,
                dv7Hdr10FallbackEnabled,
                hevcHdr10Support);
        decision = MpvAutoOutputPolicy.afterSurfaceFailure(decision, mpvSurfaceFallbackTried);
        decision = MpvAutoOutputPolicy.forFelReconstruction(decision,
                mpv.isDv7FelOutputEnabled());
        int dolbyVisionProfile = dolbyVision
                ? videoDetails.dolbyVisionProfile() : C.INDEX_UNSET;
        boolean currentlyVulkan = mpv.isVulkanRenderer();
        MpvAutoRenderPolicy.Decision renderDecision = MpvAutoRenderPolicy.evaluate(
                PlaybackPerformanceSetting.isAuto(
                        PlayerSetting.MPV, PlaybackPerformanceCatalog.MPV_RENDER),
                mpv.isHardwareOutputEligible(), dolbyVisionProfile, dolbyVisionSupport,
                MPVLib.isBundledVulkanEnabled(App.get()),
                MPVLib.isDeviceVulkan13Capable(App.get()),
                currentlyVulkan, mpvAutoVulkanDisabledForItem,
                mpv.isDv7FelOutputEnabled());
        boolean enableAutoVulkan = renderDecision.action()
                == MpvAutoRenderPolicy.Action.ENABLE_VULKAN;
        if (enableAutoVulkan) {
            mpvAutoVulkanPinnedForItem = true;
            mpv.setVulkanRenderOverride(true);
        }
        if (dolbyVision && decision.reason().startsWith("dolby-vision-hw-")) {
            mpvAutoGpuPinnedForSession = true;
        }
        mpvAutoOutputEvaluated = true;
        boolean currentlyDirect = isMpvSurfaceDirect();
        boolean effectiveEligible = MpvPerformanceSetting.isAutoSurfaceDirectEnabled() && decision.eligible();
        MpvAutoOutputPolicy.Transition transition = MpvAutoOutputPolicy.transition(effectiveEligible, currentlyDirect);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv-output", "auto decision eligible=%s effectiveEligible=%s transition=%s reason=%s renderAction=%s renderReason=%s size=%dx%d tracksReady=%s early=%s subtitle=%s lutOrFilter=%s customGpu=%s dvProfile=%d dvSupport=%s direct=%s gpuPinned=%s autoVulkan=%s attempts=%d", decision.eligible(), effectiveEligible, transition, decision.reason(), renderDecision.action(), renderDecision.reason(), width, height, tracksReady, earlyEvaluation, subtitleActive, lutOrFilterActive, customGpuProcessing, dolbyVisionProfile, dolbyVisionSupport, currentlyDirect, mpvAutoGpuPinnedForSession, mpvAutoVulkanPinnedForItem, mpvAutoOutputProbeAttempts);
        boolean transitionRequested = dv7HandlingChanged || dv8HandlingChanged || enableAutoVulkan
                || transition == MpvAutoOutputPolicy.Transition.ENTER_SURFACE_DIRECT
                || transition == MpvAutoOutputPolicy.Transition.LEAVE_SURFACE_DIRECT;
        boolean requestAccepted = true;
        if (dv7HandlingChanged || dv8HandlingChanged) {
            Boolean outputOverride = enableAutoVulkan
                    || transition == MpvAutoOutputPolicy.Transition.LEAVE_SURFACE_DIRECT
                    ? Boolean.FALSE
                    : transition == MpvAutoOutputPolicy.Transition.ENTER_SURFACE_DIRECT
                    ? Boolean.TRUE : null;
            String reason = dv7HandlingChanged
                    ? "auto-dv7-" + mpv.getDv7HandlingOption()
                    : "auto-dv8-" + mpv.getDv8HandlingOption();
            requestAccepted = rebuildAndRestartMpv(outputOverride, reason);
        } else if (enableAutoVulkan) {
            requestAccepted = rebuildAndRestartMpv(false,
                    "auto-" + renderDecision.reason());
        } else if (transition == MpvAutoOutputPolicy.Transition.ENTER_SURFACE_DIRECT) {
            requestAccepted = rebuildAndRestartMpv(true, "auto-" + decision.reason());
        } else if (transition == MpvAutoOutputPolicy.Transition.LEAVE_SURFACE_DIRECT) {
            requestAccepted = rebuildAndRestartMpv(false, "auto-" + decision.reason());
        }
        String oldOutput = currentlyDirect ? "surface-direct"
                : currentlyVulkan ? "gpu-vulkan" : "gpu-opengl";
        String targetOutput = enableAutoVulkan ? "gpu-vulkan"
                : effectiveEligible ? "surface-direct" : "gpu";
        PlaybackTelemetry.DecisionOutcome telemetryOutcome = transitionRequested
                ? requestAccepted ? PlaybackTelemetry.DecisionOutcome.REQUESTED : PlaybackTelemetry.DecisionOutcome.FAILED
                : PlaybackTelemetry.DecisionOutcome.HELD;
        playbackTelemetryCoordinator.publishDecision(playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_OUTPUT,
                        telemetryOutcome,
                        oldOutput,
                        targetOutput,
                        transitionRequested && requestAccepted ? targetOutput : oldOutput,
                        enableAutoVulkan ? renderDecision.reason() : decision.reason(),
                        transitionRequested ? requestAccepted ? "none" : "rebuild-rejected" : "no-transition",
                        List.of(
                                PlaybackTelemetry.DecisionInput.number("width", width, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.number("height", height, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("hard_decode", mpv.isHardwareOutputEligible(), PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("leanback", Util.isLeanback(), PlaybackAutoContext.ValueSource.SYSTEM_API, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("tracks_ready", tracksReady, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("early_evaluation", earlyEvaluation, PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("subtitle_active", subtitleActive, PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("lut_or_filter", lutOrFilterActive, PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("custom_gpu", customGpuProcessing, PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("currently_direct", currentlyDirect, PlaybackAutoContext.ValueSource.NATIVE_RUNTIME, PlaybackAutoContext.Confidence.MEDIUM),
                                PlaybackTelemetry.DecisionInput.bool("eligible", decision.eligible(), PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.bool("effective_eligible", effectiveEligible, PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST, PlaybackAutoContext.Confidence.HIGH),
                                PlaybackTelemetry.DecisionInput.number("probe_attempts", mpvAutoOutputProbeAttempts, PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH))),
                SystemClock.elapsedRealtime());
        if (!transitionRequested || !requestAccepted) {
            callback.onPlayerOutputReady();
        }
        return true;
    }

    private boolean hasRequestedSubtitle(List<Track> tracks) {
        return findRequestedSubtitle(tracks) != null;
    }

    private Track findRequestedSubtitle(List<Track> tracks) {
        if (tracks == null || tracks.isEmpty()) return null;
        for (Track track : tracks) {
            if (track.getType() == C.TRACK_TYPE_TEXT
                    && track.isSelected() && !track.isDisabled()) return track;
        }
        return null;
    }

    static List<Track> filterOutTextTracks(List<Track> tracks) {
        if (tracks == null || tracks.isEmpty()) return Collections.emptyList();
        List<Track> filtered = new ArrayList<>(tracks.size());
        for (Track track : tracks) if (track != null && track.getType() != C.TRACK_TYPE_TEXT) filtered.add(track);
        return filtered;
    }

    private void restoreTrackSelection(List<Track> tracks) {
        if (tracks != null && !tracks.isEmpty()) engine.setTrack(tracks);
    }

    private void onMpvVideoSizeProbed(Integer width, Integer height) {
        if (width == null || height == null || width <= 0 || height <= 0) return;
        if (!isMpv()
                || !shouldEvaluateMpvOutput()
                || mpvAutoOutputEvaluated) return;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv-output", "auto size probe size=%dx%d attempts=%d", width, height, mpvAutoOutputProbeAttempts);
        mpvAutoOutputEvaluationScheduled = false;
        mpvOutputEvaluationSeq++;
        if (!evaluateMpvAutoOutput()) scheduleMpvAutoOutputEvaluation();
    }

    private boolean shouldEvaluateMpvOutput() {
        return MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO
                || engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv
                && (mpv.isDv7FelRequested() || mpv.isHard());
    }

    private boolean prepareMpvFelOutput(MpvPlayerEngine mpv) {
        if (!mpv.updateDv7FelOutputForCurrentItem()) return false;
        if (mpv.isDv7FelOutputEnabled() && mpv.isVulkanRenderer()
                && engine.isHard() && PlaybackPerformanceSetting.isAuto(
                        PlayerSetting.MPV, PlaybackPerformanceCatalog.MPV_RENDER)) {
            // Retain runtime failure recovery without changing the configured
            // renderer: native owns this per-source automatic choice.
            mpvAutoVulkanPinnedForItem = true;
        }
        PlaybackTrace.log("mpv-dv", playbackTrace.current(),
                "native FEL selection: active=%s single-load=1",
                mpv.isDv7FelOutputEnabled());
        return true;
    }

    private boolean retryMpvDv7P81Failure(PlaybackException error) {
        if (error == null || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || !mpv.isDv7P81Active()) return false;
        String message = error.getMessage();
        boolean conversionOrDecodeFailure = error.errorCode
                == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                || message != null && (message.startsWith(MpvPlayer.ERROR_DECODE_FAILED)
                || message.startsWith(MpvPlayer.ERROR_INVALID_MEDIA_DATA));
        if (!conversionOrDecodeFailure || !mpv.prepareDv7P81Hdr10Fallback()) {
            return false;
        }
        return rebuildAndRestartMpv(null, "dv7-p81-hdr10-fallback");
    }

    private boolean retryMpvDv7P81FirstFrameTimeout() {
        if (!(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || player == null
                || !mpv.isDv7P81Active()
                || playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME)
                || !mpv.prepareDv7P81Hdr10Fallback()) {
            return false;
        }
        long position = Math.max(0, player.getCurrentPosition());
        PlaybackTrace.log("mpv-dv", playbackTrace.current(),
                "P8.1 produced no first frame before startup timeout; retry HDR10 position=%d",
                position);
        return rebuildAndRestartMpv(null, "dv7-p81-first-frame-timeout");
    }

    private boolean retryMpvSurfaceDirectFailure(PlaybackException error) {
        if (!isMpvSurfaceDirect() || mpvSurfaceFallbackTried || error == null) return false;
        if (isDv7NativeAttemptRequested()) return false;
        String message = error.getMessage();
        boolean outputFailure = error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                || message != null && (message.startsWith(MpvPlayer.ERROR_VIDEO_OUTPUT_FAILED) || message.startsWith(MpvPlayer.ERROR_DECODE_FAILED));
        if (!outputFailure) return false;
        mpvSurfaceFallbackTried = true;
        mpvAutoOutputEvaluated = true;
        mpvOutputEvaluationSeq++;
        PlaybackTrace.log("mpv-output", playbackTrace.current(), "surface direct failed; fallback gpu once code=%d message=%s", error.errorCode, message);
        return rebuildAndRestartMpv(false, "surface-direct-failure");
    }

    private boolean retryMpvGpuCopyFailure(PlaybackException error) {
        if (!(engine instanceof MpvPlayerEngine mpv)
                || spec == null
                || TextUtils.isEmpty(spec.getUrl())
                || error == null) return false;
        boolean automaticHwdec = MpvPerformanceSetting.getHwdecMode()
                == MpvPerformanceSetting.HWDEC_AUTO;
        if (!shouldRetryMpvCopy(
                automaticHwdec,
                mpv.isHard(),
                mpv.isSurfaceDirect(),
                mpv.isMediaCodecCopyOnly(),
                mpvCopyFallbackTried,
                error.errorCode,
                error.getMessage())) return false;
        mpvCopyFallbackTried = true;
        mpvAutoOutputEvaluated = true;
        mpvOutputEvaluationSeq++;
        mpv.forceMediaCodecCopy();
        PlaybackTrace.log(
                "mpv-hwdec",
                playbackTrace.current(),
                "gpu direct failed; fallback mediacodec-copy once code=%d message=%s",
                error.errorCode,
                error.getMessage());
        return rebuildAndRestartMpv(false, "gpu-hwdec-copy-failure");
    }

    static boolean shouldRetryMpvCopy(
            boolean automaticHwdec,
            boolean hardDecode,
            boolean surfaceDirect,
            boolean copyOnly,
            boolean alreadyTried,
            int errorCode,
            String message) {
        if (!automaticHwdec || !hardDecode || surfaceDirect || copyOnly || alreadyTried) return false;
        if (message != null
                && (message.startsWith(MpvPlayer.ERROR_VIDEO_OUTPUT_FAILED)
                || message.startsWith(MpvPlayer.ERROR_DECODE_FAILED))) return true;
        return switch (errorCode) {
            case PlaybackException.ERROR_CODE_TIMEOUT,
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                    PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
                    PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED -> true;
            default -> false;
        };
    }

    private boolean retryMpvVulkanBackendFailure(PlaybackException error) {
        if (mpvVulkanFallbackTried || error == null
                || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || !mpv.shouldFallbackVulkanToStable()) return false;
        String message = error.getMessage();
        boolean outputFailure = error.errorCode
                == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
                || message != null
                && message.startsWith(MpvPlayer.ERROR_VIDEO_OUTPUT_FAILED);
        if (!outputFailure) return false;
        return retryMpvVulkanBackendToStable(mpv, "direct-output-failure");
    }

    private boolean retryMpvVulkanBackendTimeout() {
        if (mpvVulkanFallbackTried || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || !mpv.shouldFallbackVulkanToStable()) return false;
        VideoSize size = mpv.getVideoSizeSnapshot();
        if ((size == null || size.width <= 0 || size.height <= 0)
                && getVideoWidth() <= 0 && getVideoHeight() <= 0) return false;
        return retryMpvVulkanBackendToStable(mpv, "direct-first-frame-timeout");
    }

    private boolean retryMpvVulkanBackendToStable(MpvPlayerEngine mpv,
                                                   String reason) {
        mpvVulkanFallbackTried = true;
        MpvVulkanBackendPolicy.rememberDirectFailure();
        mpv.setVulkanBackendOverride(MpvVulkanBackendPolicy.STABLE);
        PlaybackTrace.log("mpv-vulkan", playbackTrace.current(),
                "backend direct failed; fallback stable once reason=%s", reason);
        return rebuildAndRestartMpv(false, reason);
    }

    private boolean retryMpvSoftwareDecode(PlaybackException error) {
        if (!(engine instanceof MpvPlayerEngine mpv) || !engine.isHard()
                || spec == null || player == null || mpv.isDv7FelRequested()
                || mpv.isDv7FelOutputEnabled() || error == null) return false;
        String message = error.getMessage();
        if (message == null || !(message.startsWith(MpvPlayer.ERROR_VIDEO_DECODE_RECOVERY)
                || error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED
                && message.startsWith(MpvPlayer.ERROR_DECODE_FAILED)
                && ((MpvPlayer) player).hasVideoDecoderFailure())) return false;
        if (!((MpvPlayer) player).canRecoverVideoDecode() || !mpvSoftwareFallback.claim()) return false;
        hardDecodeSwitchRetryArmed = false;
        PlaybackTrace.log("mpv-video-recovery", playbackTrace.current(),
                "action=software-once reason=%s position=%d", message,
                MpvSoftwareFallbackPolicy.resumePositionMs(
                        player.getCurrentPosition(), pendingInitialStartPositionMs));
        mpv.beginAutomaticSoftwareRecovery();
        return rebuildAndRestartMpv(false, "video-decode-software-once");
    }

    private boolean retryMpvVulkanOutputFailure(PlaybackException error) {
        if (error == null) return false;
        String message = error.getMessage();
        boolean outputFailure = error.errorCode
                == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
                || message != null
                && message.startsWith(MpvPlayer.ERROR_VIDEO_OUTPUT_FAILED);
        return outputFailure
                && retryMpvVulkanToOpenGl("vulkan-output-failure", true, false);
    }

    private boolean retryMpvVulkanToOpenGl(String reason, boolean outputFailure,
                                          boolean firstFrameTimeout) {
        if (!(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || !MpvVulkanFallbackPolicy.shouldFallback(mpv.isVulkanRenderer(),
                        mpvVulkanOpenGlFallbackForItem, outputFailure, firstFrameTimeout,
                        playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME),
                        mpv.isDv7FelOutputEnabled() && !mpvAutoVulkanPinnedForItem)) return false;
        mpvVulkanOpenGlFallbackForItem = true;
        mpvAutoVulkanPinnedForItem = false;
        mpvAutoVulkanDisabledForItem = true;
        mpv.setVulkanRenderOverride(false);
        mpv.setVulkanBackendOverride(null);
        PlaybackTrace.log("mpv-vulkan", playbackTrace.current(),
                "Vulkan video output failed; fallback OpenGL once reason=%s",
                reason);
        return rebuildAndRestartMpv(false, reason);
    }

    private boolean isDv7NativeAttemptRequested() {
        if (!isMpv() || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || !engine.isHard() || !mpv.isDv7NativeActive()) return false;
        PlayerEngine.VideoPlaybackDetails details =
                engine.getVideoPlaybackDetails();
        return details != null && details.dolbyVisionProfile() == 7;
    }

    private PlayerEngine buildEngine(int type, int decode) {
        // 换内核就是换播放器实例：上一实例的首帧不能算到新实例头上，等待起点也重来。
        resetFirstFrameAccounting();
        if (type != PlayerSetting.EXO) {
            exoSpeedRestoreState.clear();
            mediaSignals.detachPipeline();
        }
        PlayerEngine next = switch (type) {
            case PlayerSetting.IJK -> new IjkPlayerEngine(decode, listener);
            case PlayerSetting.SYSTEM -> new SystemPlayerEngine(decode, listener);
            case PlayerSetting.MPV -> new MpvPlayerEngine(decode, lutAllowed, listener, this::onMpvVideoSizeProbed);
            default -> new ExoPlayerEngine(decode, listener, mediaSignals, mediaClock);
        };
        return next;
    }

    public void browse(PlaySpec spec) {
        reset();
        clear();
        stopParse();
        start(spec, Constant.TIMEOUT_PLAY);
    }

    public void start(PlaySpec spec, long timeout) {
        start(spec, timeout, true);
    }

    public void start(PlaySpec spec, long timeout, boolean playWhenReady) {
        start(spec, timeout, playWhenReady, C.TIME_UNSET);
    }

    public void start(PlaySpec spec, long timeout, boolean playWhenReady, long positionMs) {
        mediaSession.begin(0L);
        timeshift.clear();
        playWhenReady = consumeManualEpisodeStart(playWhenReady);
        resetDanmakuTimeOffset();
        endPlaybackTelemetrySession("replace-start");
        this.spec = spec;
        restoreKernelForNewPlayback();
        resetKnownDuration();
        clearPendingSubtitleApply();
        prepareIjkRuntimeForUserPlayback();
        stopParse();
        clearPendingSwitchRestore();
        clearDanmaku("start");
        if (SpiderDebug.isEnabled()) {
            com.fongmi.android.tv.bean.Drm drm = spec.getDrm();
            SpiderDebug.log("player", "start drm=%s scheme=%s forceKey=%s keyLen=%d", drm == null ? "none" : drm.getType(), drm == null ? "-" : drm.getUUID(), drm != null && drm.isForceKey(), drm == null || drm.getKey() == null ? 0 : drm.getKey().length());
        }
        timeshift.start(spec);
        pendingInitialStartPositionMs = positionMs > 0 ? positionMs : C.TIME_UNSET;
        mediaStartPositionMs = positionMs > 0 ? positionMs : C.TIME_UNSET;
        prepareMpvOutputForNewItem();
        beginPlaybackTrace("start", false);
        this.playWhenReady = playWhenReady;
        // 新的播放请求：首帧记账先清零，中途提前返回（换内核、等代理）也不会继承上一路。
        resetFirstFrameAccounting();
        manualPlayerSwitchPending = false;
        localProxyRetry = 0;
        transientSourceRetry = 0;
        resetPlayerFallback();
        hardDecodeSwitchRetryArmed = false;
        softDecodeFallbackAttempted = false;
        setMediaItem(timeout);
    }

    public void parse(String key, Result result, boolean useParse, MediaMetadata metadata) {
        parse(key, result, useParse, metadata, true);
    }

    public void parse(String key, Result result, boolean useParse, MediaMetadata metadata, boolean playWhenReady) {
        parse(key, result, useParse, metadata, playWhenReady, C.TIME_UNSET);
    }

    public void parse(String key, Result result, boolean useParse, MediaMetadata metadata,
                      boolean playWhenReady, long positionMs) {
        mediaSession.begin(0L);
        timeshift.clear();
        playWhenReady = consumeManualEpisodeStart(playWhenReady);
        resetDanmakuTimeOffset();
        endPlaybackTelemetrySession("replace-parse");
        resetKnownDuration();
        clearPendingSubtitleApply();
        stopParse();
        clearPendingSwitchRestore();
        clearDanmaku("parse");
        PlaySpec newSpec = PlaySpec.fromParse(result, key, metadata, useParse);
        spec = newSpec;
        restoreKernelForNewPlayback();
        spec = newSpec;
        prepareIjkRuntimeForUserPlayback();
        timeshift.start(spec);
        pendingInitialStartPositionMs = positionMs > 0 ? positionMs : C.TIME_UNSET;
        mediaStartPositionMs = positionMs > 0 ? positionMs : C.TIME_UNSET;
        prepareMpvOutputForNewItem();
        beginPlaybackTrace("parse", false);
        this.playWhenReady = playWhenReady;
        // 新的播放请求：首帧记账先清零，中途提前返回（换内核、等代理）也不会继承上一路。
        resetFirstFrameAccounting();
        manualPlayerSwitchPending = false;
        localProxyRetry = 0;
        parseHealthStartedAt = System.currentTimeMillis();
        parseHealthRecorded = false;
        resetPlayerFallback();
        hardDecodeSwitchRetryArmed = false;
        softDecodeFallbackAttempted = false;
        startParseJob(result, useParse);
    }

    private void stopParse() {
        if (parseJob != null) parseJob.stop();
        parseJob = null;
        parseActive = false;
        parseSniffing = false;
    }

    /**
     * 统一的解析/嗅探入口：把 job 启动与「加载圈提示」状态绑在一起。
     *
     * <p>{@link ParseJob} 在 start() 里才决定走 WebView 嗅探还是解析接口，
     * 因此先启动再读 {@link ParseJob#isSniffing()}，保证界面状态与真正执行的路径一致。
     */
    private void startParseJob(Result result, boolean useParse) {
        stopParse();
        ParseJob job = ParseJob.create(this);
        parseJob = job.start(result, useParse);
        parseSniffing = job.isSniffing();
        // 放在 start 之后：万一启动就抛异常，这里保持 false，不会把加载圈永远钉在「嗅探中」。
        parseActive = true;
    }

    private boolean reparseForPlayerSwitch(long position, float speed, boolean repeat) {
        if (spec != null && SiteApi.isLocalProxyQueueResult(spec.getParseResult())) {
            refreshLocalProxyForPlayerSwitch(position, speed, repeat);
            return true;
        }
        if (spec == null || !spec.canReparse() || !spec.isParseSource()) return false;
        Result result = spec.getParseResult();
        boolean useParse = spec.isParseUseParse();
        MediaMetadata metadata = spec.getMetadata();
        String key = spec.getKey();
        pendingSwitchRestore = true;
        pendingSwitchPositionMs = position;
        pendingSwitchSpeed = speed;
        pendingSwitchRepeat = repeat;
        stopParse();
        if (spec.isParseSource()) {
            spec = PlaySpec.fromParse(result, key, metadata, useParse);
            timeshift.start(spec);
            bindPlaybackTrace();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch player reparse type=%d position=%d useParse=%s spec=%s", playerType, position, useParse, debugSpec());
            startParseJob(result, useParse);
        } else {
            refreshDirectForPlayerSwitch(result, key, metadata);
        }
        return true;
    }

    private void refreshLocalProxyForPlayerSwitch(long position, float speed, boolean repeat) {
        PlaySpec expected = spec;
        PlayerEngine expectedEngine = engine;
        int seq = prepareSeq;
        int requestedPlayer = playerType;
        if (!pendingSwitchRestore) {
            pendingSwitchRestore = true;
            pendingSwitchPositionMs = position;
            pendingSwitchSpeed = speed;
            pendingSwitchRepeat = repeat;
        }
        Task.execute(() -> {
            try {
                Result fresh = SiteApi.refreshLocalProxyQueueResult(expected.getParseResult(), requestedPlayer);
                App.post(() -> {
                    if (seq != prepareSeq || spec != expected || engine != expectedEngine) return;
                    startRefreshedSwitchResult(fresh, expected.getKey(), expected.getMetadata());
                });
            } catch (Exception failure) {
                App.post(() -> {
                    if (seq != prepareSeq || spec != expected || engine != expectedEngine) return;
                    clearPendingSwitchRestore();
                    callback.onError(failure.getMessage());
                });
            }
        });
    }

    private void refreshDirectForPlayerSwitch(Result result, String key, MediaMetadata metadata) {
        int requestSeq = prepareSeq;
        int requestPlayerType = playerType;
        PlaySpec requestSpec = spec;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch player refresh direct type=%d keyLen=%d flag=%s url=%s", requestPlayerType, safeLength(key), result.getFlag(), summarizeUrl(result.getUrl().v()));
        Task.execute(() -> {
            try {
                Result refreshed = SiteApi.playerContent(key, result.getFlag(), result.getUrl().v(), requestPlayerType);
                App.post(() -> {
                    if (!isCurrentDirectSwitchRefresh(pendingSwitchRestore, requestSeq, prepareSeq, requestPlayerType, playerType, requestSpec, spec)) return;
                    startRefreshedSwitchResult(refreshed, key, metadata);
                });
            } catch (Throwable e) {
                App.post(() -> {
                    if (!isCurrentDirectSwitchRefresh(pendingSwitchRestore, requestSeq, prepareSeq, requestPlayerType, playerType, requestSpec, spec)) return;
                    clearPendingSwitchRestore();
                    callback.onError(e.getMessage());
                });
            }
        });
    }

    private void startRefreshedSwitchResult(Result result, String key, MediaMetadata metadata) {
        if (result == null || result.hasMsg() || result.getRealUrl().isEmpty()) {
            clearPendingSwitchRestore();
            callback.onError(result == null ? ResUtil.getString(R.string.error_play_url) : result.hasMsg() ? result.getMsg() : ResUtil.getString(R.string.error_play_url));
            return;
        }
        if (result.needParse()) {
            spec = PlaySpec.fromParse(result, key, metadata, false);
            timeshift.start(spec);
            bindPlaybackTrace();
            startParseJob(result, false);
            return;
        }
        spec = PlaySpec.from(result, key, metadata);
        timeshift.start(spec);
        bindPlaybackTrace();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "switch player refreshed direct spec=%s", debugSpec());
        setMediaItem(Constant.TIMEOUT_PLAY);
        restoreAfterSwitchReparse();
    }

    private void restoreAfterSwitchReparse() {
        if (!pendingSwitchRestore) return;
        long position = pendingSwitchPositionMs;
        float speed = pendingSwitchSpeed;
        boolean repeat = pendingSwitchRepeat;
        clearPendingSwitchRestore();
        if (position > 0 && !timeshift.isActive()) seekTo(position);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
    }

    private void clearPendingSwitchRestore() {
        pendingSwitchRestore = false;
        pendingIjkRuntimeFallbackReparse = false;
        pendingSwitchPositionMs = C.TIME_UNSET;
        pendingSwitchSpeed = 1f;
        pendingSwitchRepeat = false;
    }

    public void setMediaItem() {
        playWhenReady = player == null || player.getPlayWhenReady();
        setMediaItem(Constant.TIMEOUT_PLAY);
    }

    Object getTimeshiftOwner() {
        return spec;
    }

    void applyTimeshift(Result result, boolean wasReplaying) {
        if (spec == null || result == null || result.getRealUrl().isEmpty()) return;
        boolean keepPlayWhenReady = player == null ? playWhenReady : player.getPlayWhenReady();
        Result merged = new Result();
        merged.setUrl(result.getRealUrl());
        merged.setFormat(result.getFormat() != null ? result.getFormat() : spec.getFormat());
        merged.setHeader(new HashMap<>(result.getHeader()));
        merged.setAuth(result.getAuth());
        merged.setDrm(spec.getDrm());
        merged.setSubs(spec.getSubs());
        merged.setTimeshift(spec.getTimeshift());
        PlaySpec next = PlaySpec.from(merged, spec.getKey(), spec.getMetadata());
        Danmaku selected = null;
        for (Danmaku item : spec.getDanmakus()) {
            next.addDanmaku(item);
            if (item.isSelected()) selected = item;
        }
        next.setDanmaku(selected);
        spec = next;
        playWhenReady = keepPlayWhenReady;
        setMediaItem(Constant.TIMEOUT_PLAY, true);
        if (player != null) player.setPlayWhenReady(keepPlayWhenReady);
        syncLiveDanmakuForTimeshift(wasReplaying);
    }

    void onTimeshiftChanged() {
        if (callback != null) callback.onTimeshiftChanged();
    }

    void onTimeshiftError() {
        Notify.show(R.string.error_play_url);
    }

    private void syncLiveDanmakuForTimeshift(boolean wasReplaying) {
        DanmakuUrlPolicy.SourceType sourceType = DanmakuUrlPolicy.classify(currentDanmakuUrl);
        if (!sourceType.isLive() && !sourceType.isSpider()) return;
        if (timeshift.isReplaying()) {
            nextDanmakuSourceOwnerToken();
            stopSpiderDanmakuSession("timeshift_replay");
            stopLiveDanmakuSession("timeshift_replay");
            discardLiveDanmakuPending();
            if (danmakuController != null) danmakuController.clearLiveItems();
        } else if (wasReplaying && danmakuForeground && DanmakuSetting.isShow()) {
            activateCurrentDanmakuSource(nextDanmakuSourceOwnerToken());
        }
    }

    private void setMediaItem(long timeout) {
        setMediaItem(timeout, false);
    }

    private void setMediaItem(long timeout, boolean preserveDanmaku) {
        if (spec == null || spec.getUrl() == null) return;
        if (!ensurePlayerAvailableForPlayback()) return;
        int seq = ++prepareSeq;
        if (needsLocalCenc() && isMpv() && engine != null) {
            // 本机解密只存在于 Exo 的取流数据源，MPV 拿不到明文流，必须先换内核再起播
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "cenc requires exo, switch from mpv spec=%s", debugSpec());
            switchEngine(PlayerSetting.EXO, false, false, true, engine.getDecode(), "cenc-requires-exo");
            return;
        }
        if (needsLocalCenc() || needsCencRebuild()) {
            awaitCencAndSetMediaItem(seq, timeout, preserveDanmaku);
            return;
        }
        if (rejectMpvDrmMedia()) {
            if (subtitleReload != null) rollbackSubtitle(subtitleReload);
            return;
        }
        if (LocalProxyDebug.shouldAwaitReady(spec.getUrl())) {
            awaitLocalProxyAndSetMediaItem(seq, timeout, preserveDanmaku);
            return;
        }
        setMediaItemNow(timeout, true, preserveDanmaku);
    }

    public void reloadCurrentMediaItem() {
        restartCurrentItemWithState();
    }

    private void restartCurrentItemWithState() {
        if (spec == null || spec.getUrl() == null || engine == null || player == null) return;
        if (player.getCurrentMediaItem() == null || player.getPlaybackState() == Player.STATE_IDLE) {
            setMediaItem();
            return;
        }
        if (!ensurePlayerAvailableForPlayback()) return;
        long position = Math.max(0, player.getCurrentPosition());
        boolean playWhenReady = player.getPlayWhenReady();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "restart media item position=%d play=%s spec=%s", position, playWhenReady, debugSpec());
        App.removeCallbacks(runnable);
        currentDanmakuUrl = null;
        setDanmakus(spec.getDanmakus());
        initTrack = false;
        waitingLutBeforePlay = false;
        restartWithProxy(spec, position, playWhenReady);
        App.post(runnable, Constant.TIMEOUT_PLAY);
    }

    /**
     * 源把"直链 + 内联 ClearKey"交过来时，播放层没有任何 CENC 能力（media3 只对分片 MP4 解析加密），
     * 这里先在本机把样本索引建好登记，取流时由数据源按样本还原明文，播放地址保持直链不变。
     * 解析失败就保持原样，让后面的错误处理照旧走（不改变原有失败路径）。
     */
    private boolean needsLocalCenc() {
        if (spec == null || spec.getDrm() == null || spec.isCencLocal()) return false;
        com.fongmi.android.tv.bean.Drm drm = spec.getDrm();
        if (drm.getType().toLowerCase(java.util.Locale.ROOT).contains("clear")
                && !drm.getKey().isEmpty()
                && spec.getUrl() != null
                && (spec.getUrl().startsWith("http://") || spec.getUrl().startsWith("https://"))) return true;
        return false;
    }

    /** 索引被逐出或重启当前条目时，靠 spec 里保留的密钥重建，避免退回密文。 */
    private boolean needsCencRebuild() {
        return spec != null && spec.isCencLocal() && spec.getDrm() != null && spec.getUrl() != null
                && CencRegistry.find(spec.getUrl()) == null;
    }

    private void awaitCencAndSetMediaItem(int seq, long timeout, boolean preserveDanmaku) {
        PlaySpec target = spec;
        String url = target.getUrl();
        java.util.Map<String, String> headers = target.getHeaders();
        String key = target.getDrm().getKey();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "cenc prepare start seq=%d spec=%s", seq, debugSpec());
        Task.execute(() -> {
            boolean ready = CencRegistry.prepare(url, headers, key);
            App.post(() -> {
                if (seq != prepareSeq || spec != target || engine == null) {
                    if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "cenc prepare skip seq=%d current=%d ready=%s", seq, prepareSeq, ready);
                    return;
                }
                if (!ready) {
                    if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "cenc prepare failed, keep original spec=%s", debugSpec());
                    setMediaItemNow(timeout, true, preserveDanmaku);
                    return;
                }
                if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "cenc prepared url=%s", url);
                target.setCencLocal(true);
                setMediaItemNow(timeout, true, preserveDanmaku);
            });
        });
    }

    private void awaitLocalProxyAndSetMediaItem(int seq, long timeout, boolean preserveDanmaku) {
        PlaySpec target = spec;
        String url = target.getUrl();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "local proxy await start seq=%d timeout=%d spec=%s", seq, timeout, debugSpec());
        Task.execute(() -> {
            boolean ready = LocalProxyDebug.awaitReady(url, LOCAL_PROXY_READY_TIMEOUT_MS);
            App.post(() -> {
                if (seq != prepareSeq || spec != target || engine == null) {
                    if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "local proxy await skip seq=%d current=%d ready=%s", seq, prepareSeq, ready);
                    return;
                }
                if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "local proxy await done seq=%d ready=%s spec=%s", seq, ready, debugSpec());
                setMediaItemNow(timeout, true, preserveDanmaku);
            });
        });
    }

    private void prepareExoSpeedForMediaItem(int generation) {
        if (!isExo() || player == null || !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
            exoSpeedRestoreState.clear();
            return;
        }
        float actualSpeed = player.getPlaybackParameters().speed;
        float targetSpeed = getSpeed();
        // Avoid configuring MediaCodec with an accelerated operating rate on affected Android TV decoders.
        setActualPlaybackSpeed(exoSpeedRestoreState.beginPrepare(generation, targetSpeed));
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "exo speed prepare generation=%d target=%.2f previous=%.2f", generation, targetSpeed, actualSpeed);
    }

    private void restoreExoSpeedAfterPrepare(int generation) {
        if (!isExo() || player == null || !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) return;
        float speed = exoSpeedRestoreState.takeReadySpeed(generation);
        if (Float.isNaN(speed)) return;
        setActualPlaybackSpeed(speed);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "exo speed restored generation=%d target=%.2f", generation, speed);
    }

    private void cancelExoSpeedPrepare(int generation) {
        exoSpeedRestoreState.cancelPrepare(generation);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "exo speed prepare canceled generation=%d", generation);
    }

    private void setActualPlaybackSpeed(float speed) {
        player.setPlaybackParameters(player.getPlaybackParameters().withSpeed(speed));
    }

    private void setMediaItemNow(long timeout, boolean notifyPrepare) {
        setMediaItemNow(timeout, notifyPrepare, false);
    }

    private void setMediaItemNow(long timeout, boolean notifyPrepare, boolean preserveDanmaku) {
        if (spec == null || spec.getUrl() == null || engine == null) return;
        playbackStopped = false;
        SubtitleReload reload = subtitleReload;
        try {
            prepareMediaItem(timeout, notifyPrepare, reload, preserveDanmaku);
        } catch (RuntimeException e) {
            if (reload != null) rollbackSubtitle(reload);
            throw e;
        }
    }

    private void prepareMediaItem(long timeout, boolean notifyPrepare, @Nullable SubtitleReload reload, boolean preserveDanmaku) {
        // 每次新的媒体项从默认约束重来，避免上一次「解除约束重试」的状态漏到下一个片源。
        ExoUtil.resetSessionConstraintMode();
        // 硬解起播也要保留「一次重试」的机会：旧逻辑只有手动切到硬解时才 arm，
        // 首次起播直接硬解失败就一路落到软解，等于没验证过「换约束能否硬解」。
        hardDecodeSwitchRetryArmed = engine.isHard();
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("decode-path", "step=1 action=initial player=%s decode=%s constraintMode=%s",
                    getPlayerText(playerType),
                    engine.getDecode() == PlayerEngine.SOFT ? "software" : "hardware",
                    ExoUtil.describeConstraintMode(ExoUtil.getSessionConstraintMode()));
        }
        prepareExoFrameSchedulingForNewPlayback();
        // 新的媒体项：首帧记账清零，等引擎回报；等待起点同步重来（replace-media 不继承上一路时长）。
        resetFirstFrameAccounting();
        spec.setPlaybackTraceId(playbackTrace.ensure());
        spec.refreshPlaybackRoute();
        publishPlaybackAutoContext(false);
        activateIjkRuntimeProfileIfEligible(SystemClock.elapsedRealtime());
        applyIjkAutoInitialControl();
        applyMpvAutoInitialControl();
        logPlaybackRoute();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "setMediaItem timeout=%d notify=%s spec=%s", timeout, notifyPrepare, debugSpec());
        resetNetworkProtectionSession("new-media");
        App.removeCallbacks(runnable);
        if (reload == null && !preserveDanmaku) setDanmakus(spec.getDanmakus());
        prepareLutPipeline();
        initTrack = false;
        waitingLutBeforePlay = false;
        applySubtitleStyle();
        playbackTrace.mark(PlaybackTrace.Stage.PREPARE, "player=" + playerType + " decode=" + engine.getDecode());
        long initialPositionMs = reload == null ? pendingInitialStartPositionMs : reload.position();
        skipPersistedTextTrackRestore = reload != null;
        if (reload != null) pendingSecondarySubtitle = reload.secondary();
        pendingInitialStartPositionMs = C.TIME_UNSET;
        startWithProxy(spec, initialPositionMs, playWhenReady);
        if (reload != null) {
            subtitleReload = null;
            applyEffectiveSpeed(userPlaybackSpeed, "subtitle-reload");
        }
        publishPlaybackTelemetry();
        schedulePlaybackTelemetry();
        scheduleMpvAutoOutputEvaluation();
        startNativeAudioSession(playWhenReady);
        App.post(runnable, timeout);
        if (notifyPrepare) callback.onPrepare();
    }

    private void startWithProxy(PlaySpec source, boolean playWhenReady) {
        runWithProxy(source, playbackSpec -> engine.start(playbackSpec, playWhenReady));
    }

    private void startWithProxy(PlaySpec source, long position, boolean playWhenReady) {
        runWithProxy(source, playbackSpec -> engine.start(playbackSpec, position, playWhenReady));
    }

    private void restartWithProxy(PlaySpec source, long position, boolean playWhenReady) {
        runWithProxy(source, playbackSpec -> engine.restart(playbackSpec, position, playWhenReady));
    }

    private void beginPlaybackAttempt() {
        if (!playbackAutoSession.active()) return;
        long now = SystemClock.elapsedRealtime();
        // 自动档位只有在实验开关允许时才会走 handleFirstFrameTimeout；
        // 否则由独立看门狗接管，避免两条路径都不生效留下无保护缺口。
        boolean ijkRuntimeCoversFirstFrame =
                ijkRuntimeProfileController.snapshot().managed()
                        && experimentAllowed(PlaybackExperimentPolicy.Action
                        .IJK_RUNTIME_KERNEL_FALLBACK);
        ijkRuntimeProfileController.onPlaybackAttemptStarted(
                playbackAutoSession, currentIjkRuntimeSample(null, now));
        ijkFirstFrameWatchdog.beginAttempt(
                playbackAutoSession, isIjk() && !ijkRuntimeCoversFirstFrame);
    }

    private void runWithProxy(PlaySpec source, ProxyPlaybackAction action) {
        ProxyStreamRegistration previousProxyRegistration = multiThreadProxyRegistration;
        PreparedProxyPlayback prepared = prepareProxyPlayback(source);
        try {
            beginPlaybackAttempt();
            action.run(prepared.spec());
            commitProxyPlayback(previousProxyRegistration, prepared.registration());
        } catch (RuntimeException | Error failure) {
            if (prepared.registration() != null) prepared.registration().close();
            throw failure;
        }
    }

    private PreparedProxyPlayback prepareProxyPlayback(PlaySpec source) {
        PlaySpec playbackSpec = source.checkUa();
        ProxyStreamRegistration nextProxyRegistration = null;
        ProxyRuntimeConfig proxyConfig = MultiThreadProxySetting.get();
        try {
            MultiThreadProxy.apply(proxyConfig, MultiThreadProxySetting.getDomainRules());
            if (ProxyPlaybackPolicy.shouldProxy(proxyConfig.enabled(), source.getUrl(), source.getFormat())) {
                nextProxyRegistration = MultiThreadProxy.register(source.getUrl(), source.getHeaders());
                playbackSpec = source.copyForPlayback(nextProxyRegistration.url(), Map.of());
            }
        } catch (IOException | RuntimeException e) {
            if (nextProxyRegistration != null) nextProxyRegistration.close();
            nextProxyRegistration = null;
            if (SpiderDebug.isEnabled()) {
                SpiderDebug.log("player", "multi-thread proxy bypass cause=%s", e.getClass().getSimpleName());
            }
        }
        return new PreparedProxyPlayback(playbackSpec, nextProxyRegistration);
    }

    private void commitProxyPlayback(ProxyStreamRegistration previous, ProxyStreamRegistration next) {
        multiThreadProxyRegistration = next;
        if (previous != null) previous.close();
    }

    @FunctionalInterface
    private interface ProxyPlaybackAction {
        void run(PlaySpec playbackSpec);
    }

    private record PreparedProxyPlayback(PlaySpec spec, ProxyStreamRegistration registration) {
    }

    private void closeMultiThreadProxyRegistration() {
        ProxyStreamRegistration registration = multiThreadProxyRegistration;
        multiThreadProxyRegistration = null;
        if (registration != null) registration.close();
    }

    private void prepareExoFrameSchedulingForNewPlayback() {
        if (!(engine instanceof ExoPlayerEngine exo)) return;
        boolean needsRebuild = exo.prepareFrameSchedulingForNextPlayback();
        if (exo.requiresDecoderPrewarmingRebuild()) needsRebuild = true;
        if (!needsRebuild) return;
        rebuildPlayer(false);
    }

    private void applySubtitleStyle() {
        if (engine != null) engine.setSubtitleStyle(PlayerSetting.getSubtitleTextSize(), PlayerSetting.getSubtitlePosition());
        liveSubtitleOverlay.applyStyle();
    }

    private void startNativeAudioSession(boolean shouldPlay) {
        if (!shouldPlay || !isNativePlayer()) return;
        requestNativeAudioFocus();
        registerNoisyReceiver();
    }

    private void stopNativeAudioSession() {
        unregisterNoisyReceiver();
        abandonNativeAudioFocus();
        resumeOnAudioFocusGain = false;
    }

    private void requestNativeAudioFocus() {
        AudioManager manager = audioManager();
        if (manager == null || audioFocusHeld) return;
        int result;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest = AudioFocusApi26.request(manager, audioFocusChangeListener, raw -> diagnosticNativeFocus("request", raw, 0));
            result = audioFocusRequest == null ? AudioManager.AUDIOFOCUS_REQUEST_FAILED : AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } else {
            result = manager.requestAudioFocus(audioFocusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            diagnosticNativeFocus("request", result, 0);
        }
        audioFocusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (!audioFocusHeld && SpiderDebug.isEnabled()) SpiderDebug.log("player", "native audio focus request denied type=%d", playerType);
    }

    private void abandonNativeAudioFocus() {
        if (!audioFocusHeld) return;
        AudioManager manager = audioManager();
        if (manager != null) {
            int result = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? AudioFocusApi26.abandon(manager, audioFocusRequest) : manager.abandonAudioFocus(audioFocusChangeListener);
            diagnosticNativeFocus("abandon", result, 0);
        }
        audioFocusRequest = null;
        audioFocusHeld = false;
    }

    private void registerNoisyReceiver() {
        if (noisyReceiverRegistered) return;
        try {
            App.get().registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyReceiverRegistered = true;
        } catch (Throwable e) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "register noisy receiver failed error=%s", causeChain(e));
        }
    }

    private void unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) return;
        try {
            App.get().unregisterReceiver(noisyReceiver);
        } catch (Throwable e) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "unregister noisy receiver failed error=%s", causeChain(e));
        }
        noisyReceiverRegistered = false;
    }

    private void onNativeAudioBecomingNoisy() {
        if (!isNativePlayer() || player == null) return;
        boolean wasPlaying = player.isPlaying();
        player.pause();
        stopNativeAudioSession();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "native audio noisy pause type=%d wasPlaying=%s", playerType, wasPlaying);
    }

    private void onNativeAudioFocusChanged(int focusChange) {
        if (!isNativePlayer() || player == null) return;
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumeOnAudioFocusGain) {
                    resumeOnAudioFocusGain = false;
                    startNativeAudioSession(true);
                    player.play();
                }
            }
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                resumeOnAudioFocusGain = player.isPlaying();
                player.pause();
            }
            case AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnAudioFocusGain = false;
                player.pause();
                stopNativeAudioSession();
            }
        }
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "native audio focus changed type=%d change=%d resume=%s", playerType, focusChange, resumeOnAudioFocusGain);
        diagnosticNativeFocus("callback", 0, focusChange);
    }

    private void diagnosticNativeFocus(String action, int result, int change) {
        if (!com.github.catvod.crawler.DebugLogStore.isEnabled()) return;
        com.github.catvod.crawler.DebugLogStore.event(new com.github.catvod.crawler.diagnostics.DiagnosticEvent("audio.focus", getPlaybackTraceId(),
                "native-focus-controller", 0, 0).observed("focusOwner", "App/native-player").observed("focusAction", action)
                .observed("focusGain", AudioManager.AUDIOFOCUS_GAIN).observed("focusResult", result).observed("focusChange", change)
                .observed("usage", android.media.AudioAttributes.USAGE_MEDIA).observed("contentType", android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                .observed("playWhenReady", player != null && player.getPlayWhenReady()).observed("active", audioFocusHeld)
                .observed("metricScope", "controller focus session; callback result is a focus change, not a new request"));
    }

    private AudioManager audioManager() {
        return (AudioManager) App.get().getSystemService(Context.AUDIO_SERVICE);
    }

    private static final class AudioFocusApi26 {

        private static Object request(AudioManager manager, AudioManager.OnAudioFocusChangeListener listener, java.util.function.IntConsumer observe) {
            android.media.AudioAttributes attributes = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build();
            android.media.AudioFocusRequest request = new android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(listener)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(true)
                    .build();
            int result = manager.requestAudioFocus(request); observe.accept(result);
            return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ? request : null;
        }

        private static int abandon(AudioManager manager, Object request) {
            return request instanceof android.media.AudioFocusRequest ? manager.abandonAudioFocusRequest((android.media.AudioFocusRequest) request) : AudioManager.AUDIOFOCUS_REQUEST_FAILED;
        }
    }

    private boolean rejectMpvDrmMedia() {
        if (!isMpv() || spec == null || spec.getDrm() == null || spec.isCencLocal()) return false;
        App.removeCallbacks(runnable);
        clearPendingSwitchRestore();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "reject drm for mpv spec=%s drm=%s", debugSpec(), spec.getDrm().getType());
        callback.onError(ResUtil.getString(R.string.error_play_mpv_drm_unsupported));
        return true;
    }

    private void prepareLutPipeline() {
        lutApplySeq++;
        lutAppliedForItem = false;
        lutApplyInProgress = false;
        lutPipelineReadyForItem = false;
        lutPipelinePrepareInProgress = false;
        pendingLutPreview = false;
        dynamicLutEffect.clear();
        clearLutWarmupRecovery();
        if (videoEffectsDirty) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "rebuild clean player before media item reason=prepare spec=%s", debugSpec());
            rebuildPlayer();
        }
        if (shouldPreinstallDynamicLutPipeline()
                && safeSetVideoEffects(dynamicLutEffect.effects(), "prepare_dynamic_passthrough")) {
            lutPipelineReadyForItem = true;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "preinstalled dynamic pipeline before playback spec=%s", debugSpec());
            return;
        }
        clearVideoEffects("prepare");
    }

    private boolean shouldPreinstallDynamicLutPipeline() {
        return LutSetting.isEnabled()
                && engine != null
                && !engine.supportsNativeLut()
                && canWarmLutPipeline()
                && TextUtils.isEmpty(getLutUnavailableReason());
    }

    private boolean shouldPrepareLutBeforePlay() {
        return false;
    }

    public void applyLut(boolean notify) {
        applyLut(notify, false);
    }

    public void applyLutPreview(boolean notify) {
        applyLut(notify, true);
    }

    private void applyLut(boolean notify, boolean preview) {
        if (engine == null) return;
        int seq = ++lutApplySeq;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "request seq=%d notify=%s preview=%s enabled=%s preset=%s state=%s videoFormat=%s tracksEmpty=%s active=%s dirty=%s applied=%s applying=%s pendingPreview=%s", seq, notify, preview, LutSetting.isEnabled(), LutSetting.getPresetId(), stateName(player.getPlaybackState()), engine.getVideoFormat(), engine.getCurrentTracks() == null || engine.getCurrentTracks().isEmpty(), videoEffectsActive, videoEffectsDirty, lutAppliedForItem, lutApplyInProgress, pendingLutPreview);
        if (!lutAllowed) {
            lutAppliedForItem = true;
            lutApplyInProgress = false;
            pendingLutPreview = false;
            lutWarmupReloadPreviewPending = false;
            setNeutralVideoEffects("disallowed");
            completeLutBeforePlay("disallowed");
            return;
        }
        if (!LutSetting.isEnabled()) {
            if (waitingLutBeforePlay && shouldWaitForVideoFormat()) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "wait video format before neutral start reason=off state=%s spec=%s", stateName(player.getPlaybackState()), debugSpec());
                return;
            }
            lutAppliedForItem = true;
            lutApplyInProgress = false;
            pendingLutPreview = false;
            lutWarmupReloadPreviewPending = false;
            setNeutralVideoEffects("off");
            completeLutBeforePlay("off");
            return;
        }
        LutPreset preset = LutStore.find(LutSetting.getPresetId());
        if (preset == null) {
            if (waitingLutBeforePlay && shouldWaitForVideoFormat()) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "wait video format before neutral start reason=missing state=%s spec=%s", stateName(player.getPlaybackState()), debugSpec());
                return;
            }
            lutAppliedForItem = true;
            lutApplyInProgress = false;
            pendingLutPreview = false;
            lutWarmupReloadPreviewPending = false;
            setNeutralVideoEffects("missing");
            completeLutBeforePlay("missing");
            if (notify) Notify.show(R.string.lut_missing);
            return;
        }
        String reason = getLutUnavailableReason();
        if (!TextUtils.isEmpty(reason)) {
            lutAppliedForItem = true;
            lutApplyInProgress = false;
            pendingLutPreview = false;
            lutWarmupReloadPreviewPending = false;
            setNeutralVideoEffects(reason);
            completeLutBeforePlay(reason);
            if (notify) Notify.show(reason);
            return;
        }
        if (shouldWaitForLutFormat()) {
            lutAppliedForItem = false;
            lutApplyInProgress = false;
            if (notify || preview) pendingLutPreview = preview;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "wait video format notify=%s preview=%s state=%s spec=%s", notify, preview, stateName(player.getPlaybackState()), debugSpec());
            return;
        }
        if (notify || preview) pendingLutPreview = preview;
        if (engine.supportsNativeLut()) {
            applyNativeLut(seq, preset, notify, preview);
            return;
        }
        if (!ensureLutPipelineReadyForCurrentItem("request")) {
            return;
        }
        lutAppliedForItem = false;
        lutApplyInProgress = true;
        pendingLutPreview = false;
        int strength = LutSetting.getStrength();
        int previewSeconds = LutSetting.getPreviewSeconds();
        Task.execute(() -> {
            long start = System.currentTimeMillis();
            try {
                ColorLut colorLut = LutEffectFactory.createColorLut(preset, strength);
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "create dynamic preset=%s format=%s strength=%d preview=%s seconds=%d cost=%dms", preset.getId(), preset.getFormat(), strength, preview, previewSeconds, System.currentTimeMillis() - start);
                App.post(() -> applyLutColor(seq, colorLut, notify, preview, previewSeconds));
            } catch (Throwable e) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "create failed preset=%s strength=%d error=%s", preset.getId(), strength, causeChain(e));
                App.post(() -> {
                    if (seq != lutApplySeq || engine == null) return;
                    lutApplyInProgress = false;
                    setNeutralVideoEffects("error");
                    completeLutBeforePlay("error");
                    if (notify) Notify.show(R.string.lut_apply_failed);
                });
            }
        });
    }

    private void applyNativeLut(int seq, LutPreset preset, boolean notify, boolean preview) {
        lutAppliedForItem = false;
        lutApplyInProgress = true;
        pendingLutPreview = false;
        int strength = LutSetting.getStrength();
        int previewSeconds = LutSetting.getPreviewSeconds();
        Task.execute(() -> {
            long start = System.currentTimeMillis();
            try {
                MpvLutShader shader = MpvLutShaderFactory.create(preset, strength, preview);
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-mpv", "create shader preset=%s format=%s strength=%d preview=%s seconds=%d clock=monotonic cost=%dms", preset.getId(), preset.getFormat(), strength, preview, previewSeconds, System.currentTimeMillis() - start);
                App.post(() -> applyNativeLutShader(seq, shader, notify, preview));
            } catch (Throwable e) {
                if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-mpv", "create shader failed preset=%s strength=%d error=%s", preset.getId(), strength, causeChain(e));
                App.post(() -> {
                    if (seq != lutApplySeq || engine == null) return;
                    lutApplyInProgress = false;
                    setNeutralVideoEffects("native_error");
                    completeLutBeforePlay("native_error");
                    if (notify) Notify.show(R.string.lut_apply_failed);
                });
            }
        });
    }

    private void applyNativeLutShader(int seq, MpvLutShader shader, boolean notify, boolean preview) {
        if (seq != lutApplySeq || engine == null) return;
        String reason = getLutUnavailableReason();
        if (!TextUtils.isEmpty(reason)) {
            lutApplyInProgress = false;
            setNeutralVideoEffects(reason);
            completeLutBeforePlay(reason);
            if (notify) Notify.show(reason);
            return;
        }
        if (safeSetNativeLut(shader, preview ? "preview_native" : "apply_native")) {
            lutAppliedForItem = true;
            pendingLutPreview = false;
            if (preview) scheduleNativeLutPreviewCommit(seq);
        } else {
            lutAppliedForItem = false;
        }
        lutApplyInProgress = false;
        completeLutBeforePlay(preview ? "preview_native" : "apply_native");
    }

    private void scheduleNativeLutPreviewCommit(int seq) {
        int holdMs = Math.max(1, LutSetting.getPreviewSeconds()) * 1000;
        long slideStartMs = SystemClock.elapsedRealtime() + holdMs;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-mpv", "preview scheduled seq=%d hold=%d slide=%d", seq, holdMs, MpvLutShaderFactory.PREVIEW_SLIDE_MS);
        App.post(() -> updateNativeLutPreview(seq, slideStartMs), holdMs);
    }

    private void updateNativeLutPreview(int seq, long slideStartMs) {
        if (seq != lutApplySeq || engine == null || !engine.supportsNativeLut()) return;
        if (!lutAllowed || !LutSetting.isEnabled()) return;
        long elapsedMs = Math.max(0, SystemClock.elapsedRealtime() - slideStartMs);
        float progress = Math.min(1f, elapsedMs / (float) MpvLutShaderFactory.PREVIEW_SLIDE_MS);
        engine.setNativeLutPreviewProgress(progress);
        if (progress < 1f) {
            App.post(() -> updateNativeLutPreview(seq, slideStartMs), LUT_PREVIEW_FRAME_INTERVAL_MS);
            return;
        }
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-mpv", "preview completed seq=%d elapsed=%d", seq, elapsedMs);
    }

    private void applyLutColor(int seq, ColorLut colorLut, boolean notify, boolean preview, int previewSeconds) {
        if (seq != lutApplySeq || engine == null) return;
        String reason = getLutUnavailableReason();
        if (!TextUtils.isEmpty(reason)) {
            dynamicLutEffect.clear();
            lutApplyInProgress = false;
            setNeutralVideoEffects(reason);
            completeLutBeforePlay(reason);
            if (notify) Notify.show(reason);
            return;
        }
        if (shouldWaitForLutFormat()) {
            lutAppliedForItem = false;
            lutApplyInProgress = false;
            if (notify || preview) pendingLutPreview = preview;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "wait video format before set effects preview=%s spec=%s", preview, debugSpec());
            return;
        }
        dynamicLutEffect.set(colorLut, preview, previewSeconds);
        boolean applied = videoEffectsActive;
        if (applied) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "updated dynamic pipeline in place reason=%s preview=%s", preview ? "preview_dynamic" : "apply_dynamic", preview);
        } else {
            applied = safeSetVideoEffects(dynamicLutEffect.effects(), preview ? "preview_dynamic" : "apply_dynamic");
        }
        if (applied) {
            lutAppliedForItem = true;
            pendingLutPreview = false;
        } else {
            lutAppliedForItem = false;
        }
        lutApplyInProgress = false;
        completeLutBeforePlay(preview ? "preview" : "apply");
    }

    private void applyLutForCurrentItem() {
        if (engine == null) return;
        if (!lutAllowed) {
            if (lutAppliedForItem && !videoEffectsActive && !waitingLutBeforePlay) return;
            lutAppliedForItem = true;
            lutApplyInProgress = false;
            pendingLutPreview = false;
            lutWarmupReloadPreviewPending = false;
            setNeutralVideoEffects("auto_disallowed");
            completeLutBeforePlay("auto_disallowed");
            return;
        }
        if (!LutSetting.isEnabled()) {
            if (lutAppliedForItem && !videoEffectsActive && !waitingLutBeforePlay) return;
            lutAppliedForItem = true;
            lutApplyInProgress = false;
            pendingLutPreview = false;
            lutWarmupReloadPreviewPending = false;
            setNeutralVideoEffects("auto_off");
            completeLutBeforePlay("auto_off");
            return;
        }
        String reason = getLutUnavailableReason();
        if (!TextUtils.isEmpty(reason)) {
            lutAppliedForItem = true;
            lutApplyInProgress = false;
            pendingLutPreview = false;
            lutWarmupReloadPreviewPending = false;
            setNeutralVideoEffects(reason);
            completeLutBeforePlay(reason);
            return;
        }
        if (shouldWaitForLutFormat()) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "wait video format before auto apply state=%s spec=%s", stateName(player.getPlaybackState()), debugSpec());
            return;
        }
        if (lutApplyInProgress) return;
        if (lutAppliedForItem) return;
        if (!ensureLutPipelineReadyForCurrentItem("auto")) return;
        boolean preview = pendingLutPreview || lutWarmupReloadPreviewPending;
        lutWarmupReloadPreviewPending = false;
        applyLut(false, preview);
    }

    private void completeLutBeforePlay(String reason) {
        if (!waitingLutBeforePlay || player == null) return;
        waitingLutBeforePlay = false;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "start playback after lut decision reason=%s active=%s dirty=%s", reason, videoEffectsActive, videoEffectsDirty);
        player.play();
    }

    private boolean ensureLutPipelineReadyForCurrentItem(String reason) {
        if (lutPipelineReadyForItem) return true;
        if (lutPipelinePrepareInProgress) return false;
        if (!canWarmLutPipeline()) return true;
        if (shouldWaitForVideoFormat()) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "wait video format before pipeline warmup reason=%s state=%s spec=%s", reason, stateName(player.getPlaybackState()), debugSpec());
            return false;
        }
        String unavailable = getLutUnavailableReason();
        if (!TextUtils.isEmpty(unavailable)) return true;
        return prepareLutPipelineForCurrentItem(reason);
    }

    private boolean prepareLutPipelineForCurrentItem(String reason) {
        if (spec == null || engine == null || player == null) return true;
        lutPipelinePrepareInProgress = true;
        lutAppliedForItem = false;
        lutApplyInProgress = false;
        dynamicLutEffect.clear();
        long position = Math.max(0, getPosition());
        boolean playWhenReady = player.getPlayWhenReady();
        float speed = getSpeed();
        if (!safeSetVideoEffects(dynamicLutEffect.effects(), reason + "_prepare_dynamic_passthrough")) {
            lutPipelinePrepareInProgress = false;
            return true;
        }
        lutPipelineReadyForItem = true;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "prepare current item with effects reason=%s position=%d play=%s spec=%s", reason, position, playWhenReady, debugSpec());
        startLutWarmupRecovery();
        restartWithProxy(spec, position, playWhenReady);
        if (speed != 1f) setSpeed(speed);
        lutPipelinePrepareInProgress = false;
        return false;
    }

    private void startLutWarmupRecovery() {
        lutWarmupRecoveryActive = true;
        lutWarmupRefreshRequested = false;
        lutWarmupRecoveredErrors = 0;
    }

    private void clearLutWarmupRecovery() {
        lutWarmupRecoveryActive = false;
        lutWarmupRefreshRequested = false;
        lutWarmupRecoveredErrors = 0;
    }

    private boolean retryLutWarmupByRefresh(String reason) {
        if (!lutWarmupRecoveryActive || lutWarmupRefreshRequested || !LutSetting.isEnabled()) return false;
        lutWarmupRefreshRequested = true;
        lutWarmupRecoveryActive = false;
        lutWarmupReloadPreviewPending = true;
        App.removeCallbacks(runnable);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "request playback refresh after warmup failure reason=%s errors=%d spec=%s", reason, lutWarmupRecoveredErrors, debugSpec());
        callback.onReload(RELOAD_LUT_WARMUP);
        return true;
    }

    private boolean retryLutWarmupByRefresh(PlayerEngine.ErrorAction action, PlaybackException e) {
        if (!lutWarmupRecoveryActive || lutWarmupRefreshRequested || !LutSetting.isEnabled()) return false;
        if (action == PlayerEngine.ErrorAction.RECOVERED && ++lutWarmupRecoveredErrors < LUT_WARMUP_RECOVERED_ERROR_REFRESH_THRESHOLD) return false;
        if (action != PlayerEngine.ErrorAction.RECOVERED && action != PlayerEngine.ErrorAction.FATAL && action != PlayerEngine.ErrorAction.RELOAD) return false;
        return retryLutWarmupByRefresh("error_" + e.errorCode + "_" + action);
    }

    private boolean shouldWaitForLutFormat() {
        if (engine == null || !LutSetting.isEnabled()) return false;
        return shouldWaitForVideoFormat();
    }

    private boolean shouldWaitForVideoFormat() {
        if (engine == null) return false;
        Format currentFormat = engine.getVideoFormat();
        if (isUsableVideoFormat(currentFormat)) return false;
        Tracks tracks = engine.getCurrentTracks();
        if (tracks == null || tracks.isEmpty()) return true;
        boolean hasVideo = false;
        boolean hasUsableFormat = false;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_VIDEO) continue;
            hasVideo = true;
            for (int i = 0; i < group.length; i++) {
                if (isUsableVideoFormat(group.getTrackFormat(i))) {
                    hasUsableFormat = true;
                    break;
                }
            }
            if (hasUsableFormat) break;
        }
        return hasVideo && !hasUsableFormat;
    }

    private boolean isUsableVideoFormat(Format format) {
        if (format == null) return false;
        return !TextUtils.isEmpty(format.sampleMimeType) || !TextUtils.isEmpty(format.codecs) || format.colorInfo != null || format.width > 0 || format.height > 0;
    }

    private void clearVideoEffects(String reason) {
        dynamicLutEffect.clear();
        if (engine != null && engine.supportsNativeLut()) {
            safeSetNativeLut(null, reason);
            return;
        }
        safeSetVideoEffects(Collections.emptyList(), reason);
    }

    private void setNeutralVideoEffects(String reason) {
        dynamicLutEffect.clear();
        if (engine != null && engine.supportsNativeLut()) {
            safeSetNativeLut(null, reason);
            return;
        }
        if (canKeepWarmNeutralEffects()) safeSetVideoEffects(dynamicLutEffect.effects(), reason + "_dynamic_passthrough");
        else clearVideoEffects(reason);
    }

    private boolean canKeepWarmNeutralEffects() {
        if (!LutSetting.isEnabled()) return false;
        if (!canWarmLutPipeline()) return false;
        if (shouldWaitForVideoFormat()) return false;
        return TextUtils.isEmpty(getLutUnavailableReason());
    }

    private boolean canWarmLutPipeline() {
        if (!lutAllowed) return false;
        if (engine == null || !engine.supportsVideoEffects()) return false;
        if (spec != null && spec.getDrm() != null) return false;
        if (PlayerSetting.isTunnel()) return false;
        if (engine.getDecode() == PlayerEngine.SOFT) return false;
        if (PlayerSetting.isVideoPrefer(playerType)) return false;
        return true;
    }

    private boolean safeSetVideoEffects(List<Effect> effects, String reason) {
        if (engine == null) return false;
        boolean empty = effects == null || effects.isEmpty();
        if (empty && !videoEffectsActive) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "skip clear effects reason=%s", reason);
            return false;
        }
        if (!empty && videoEffectsActive) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "reuse active effects reason=%s", reason);
            return true;
        }
        try {
            engine.setVideoEffects(empty ? Collections.emptyList() : effects);
            if (empty) {
                videoEffectsActive = false;
            } else {
                videoEffectsActive = true;
                videoEffectsDirty = true;
            }
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "set effects=%d reason=%s active=%s dirty=%s", empty ? 0 : effects.size(), reason, videoEffectsActive, videoEffectsDirty);
            return true;
        } catch (Throwable e) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "set effects failed reason=%s error=%s", reason, causeChain(e));
            return false;
        }
    }

    private boolean safeSetNativeLut(MpvLutShader shader, String reason) {
        if (engine == null || !engine.supportsNativeLut()) return false;
        try {
            engine.setNativeLutShader(shader);
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-mpv", "set shader=%s reason=%s", shader == null ? "none" : shader.diagnostics(), reason);
            return true;
        } catch (Throwable e) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("lut-mpv", "set shader failed reason=%s error=%s", reason, causeChain(e));
            return false;
        }
    }

    private void setDanmakus(List<Danmaku> items) {
        if (items == null || items.isEmpty()) { setDanmaku(Danmaku.empty()); return; }
        Danmaku first = null;
        for (Danmaku item : items) {
            if (item == null || item.isEmpty()) continue;
            if (item.isSelected()) { setDanmaku(item); return; }
            if (first == null) first = item;
        }
        setDanmaku(first == null ? Danmaku.empty() : first);
    }

    public void setDanmaku(Danmaku item) {
        setDanmaku(item, false);
    }

    public void reloadDanmaku(Danmaku item) {
        setDanmaku(item, true);
    }

    private void setDanmaku(Danmaku item, boolean force) {
        if (item == null || item.isEmpty()) {
            if (spec != null) spec.setDanmaku(item);
            clearDanmaku("empty_source");
            return;
        }
        if (danmakuController == null) return;
        String url = DanmakuUrlPolicy.normalize(DanmakuSetting.getValidApiUrl(), item.getRealUrl());
        if (isStaleBundleDanmaku(url)) {
            clearDanmaku("stale_bundle_source");
            return;
        }
        DanmakuUrlPolicy.SourceType sourceType = DanmakuUrlPolicy.classify(url);
        if (!sourceType.isSupported()) {
            if (spec != null) spec.setDanmaku(item);
            if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "reject %s", DanmakuUrlPolicy.logSummary(url));
            clearDanmaku("unsupported_source");
            return;
        }
        String key = normalizeDanmakuKey(url);
        if (!force && TextUtils.equals(currentDanmakuUrl, url)) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "skip same %s", DanmakuUrlPolicy.logSummary(url));
            return;
        }
        if (force && shouldSkipForcedDanmakuReload(key)) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "skip duplicate reload key=%s %s", summarizeUrl(key), DanmakuUrlPolicy.logSummary(url));
            return;
        }
        if (spec != null) spec.setDanmaku(item);
        if (force && currentDanmakuUrl != null) danmakuController.clearItems();
        currentDanmakuUrl = url;
        currentDanmakuKey = key;
        long ownerToken = nextDanmakuSourceOwnerToken();
        stopSpiderDanmakuSession("source_switch");
        stopLiveDanmakuSession("source_switch");
        loadingDanmakuKey = null;
        danmakuLoadStartedAtMs = 0;
        danmakuLoadInProgress = false;
        if (sourceType.isSpider()) {
            danmakuController.clearItems();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "select spider source %s", DanmakuUrlPolicy.logSummary(url));
            if (canStartSpiderDanmaku(url)) connectSpiderDanmakuSession(url, ownerToken);
            return;
        }
        if (sourceType.isLive()) {
            danmakuController.clearItems();
            if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "select live source pending websocket connection %s", DanmakuUrlPolicy.logSummary(url));
            if (canStartLiveDanmaku(url)) connectLiveDanmakuSession(url, ownerToken);
            return;
        }
        if (!sourceType.isStatic()) {
            clearDanmaku("unsupported_source");
            return;
        }
        loadingDanmakuKey = key;
        danmakuLoadStartedAtMs = SystemClock.elapsedRealtime();
        danmakuLoadInProgress = true;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "%s name=%s %s key=%s", force ? "reload" : "load", item.getName(), DanmakuUrlPolicy.logSummary(url), summarizeUrl(key));
        danmakuController.setDataSource(Uri.parse(url));
    }

    private boolean shouldSkipForcedDanmakuReload(String key) {
        if (TextUtils.isEmpty(key) || !TextUtils.equals(currentDanmakuKey, key) || danmakuLoadStartedAtMs <= 0) return false;
        if (danmakuLoadInProgress && (TextUtils.isEmpty(loadingDanmakuKey) || TextUtils.equals(loadingDanmakuKey, key))) return true;
        long elapsed = SystemClock.elapsedRealtime() - danmakuLoadStartedAtMs;
        return elapsed >= 0 && elapsed < DANMAKU_FORCE_RELOAD_DEBOUNCE_MS;
    }

    private void finishDanmakuLoad(Uri uri) {
        String key = normalizeDanmakuKey(uri == null ? "" : uri.toString());
        if (!TextUtils.isEmpty(loadingDanmakuKey) && !TextUtils.equals(loadingDanmakuKey, key)) return;
        danmakuLoadInProgress = false;
        loadingDanmakuKey = null;
    }

    private void clearDanmakuState() {
        currentDanmakuUrl = null;
        currentDanmakuKey = null;
        loadingDanmakuKey = null;
        danmakuLoadStartedAtMs = 0;
        danmakuLoadInProgress = false;
    }

    /** 换源后上一场本地包加载的弹幕还挂在屏幕上，这里把它清掉。 */
    public void dropStaleBundleDanmaku() {
        if (isStaleBundleDanmaku(currentDanmakuUrl)) clearDanmaku("stale_bundle_source");
    }

    /** 只有「属于本地包、且本地包已经不是当前源」的回环地址才算残留。 */
    private static boolean isStaleBundleDanmaku(String url) {
        // 只有「属于本地包、且本地包已经不是当前源」的回环地址才算残留：
        // 反过来问「用户有没有配置」会把仍在工作的本地包弹幕也清掉（条目地址是 ws://127.0.0.1:<端口>/live，
        // 既不等于配置的 api 地址，也不等于兜底地址）。归属只认 NodeRuntime 真的开过的端口：
        // 形态（回环 + path /danmaku）不是归属证明，用户自建的回环弹幕服务形态相同。
        if (TextUtils.isEmpty(url)) return false;
        if (TextUtils.equals(url, DanmakuSetting.getConfiguredApiUrl())) return false;
        if (!DanmakuUrlPolicy.isLoopback(url)) return false;
        if (DanmakuSetting.isBundleSource()) return false;
        return NodeRuntime.ownsLoopbackPort(url);
    }

    private long nextDanmakuSourceOwnerToken() {
        if (danmakuSourceOwnerSequence == Long.MAX_VALUE) throw new IllegalStateException("Danmaku source owner sequence exhausted");
        danmakuSourceOwnerToken = ++danmakuSourceOwnerSequence;
        return danmakuSourceOwnerToken;
    }

    private boolean canStartLiveDanmaku(String url) {
        return !timeshift.isReplaying() && danmakuController != null && danmakuForeground && DanmakuSetting.isShow()
                && TextUtils.equals(currentDanmakuUrl, url)
                && DanmakuUrlPolicy.classify(url).isLive();
    }

    private boolean canStartSpiderDanmaku(String url) {
        return !timeshift.isReplaying() && danmakuController != null && danmakuForeground && DanmakuSetting.isShow()
                && TextUtils.equals(currentDanmakuUrl, url)
                && DanmakuUrlPolicy.classify(url).isSpider();
    }

    private boolean canAcceptLiveDanmakuBatch(long ownerToken, long generation) {
        return !timeshift.isReplaying() && ownerToken != 0L && ownerToken == danmakuSourceOwnerToken
                && ownerToken == liveDanmakuOwnerToken && generation == liveDanmakuGeneration
                && generation == liveDanmakuOwnerGeneration && danmakuController != null
                && danmakuForeground && DanmakuSetting.isShow() && liveDanmakuPlaybackActive
                && DanmakuUrlPolicy.classify(currentDanmakuUrl).isLive();
    }

    private void activateCurrentDanmakuSource(long ownerToken) {
        if (timeshift.isReplaying() || ownerToken == 0L || ownerToken != danmakuSourceOwnerToken
                || danmakuController == null || !danmakuForeground || !DanmakuSetting.isShow()) return;
        if (DanmakuUrlPolicy.classify(currentDanmakuUrl).isSpider()) {
            connectSpiderDanmakuSession(currentDanmakuUrl, ownerToken);
        } else if (DanmakuUrlPolicy.classify(currentDanmakuUrl).isLive()) {
            connectLiveDanmakuSession(currentDanmakuUrl, ownerToken);
        }
    }

    private boolean isCurrentSpiderSession(long ownerToken) {
        return !timeshift.isReplaying() && ownerToken != 0L && ownerToken == danmakuSourceOwnerToken
                && ownerToken == spiderDanmakuOwnerToken && danmakuController != null
                && danmakuForeground && DanmakuSetting.isShow()
                && DanmakuUrlPolicy.classify(currentDanmakuUrl).isSpider();
    }

    private boolean canAcceptSpiderBatch(long ownerToken) {
        return isCurrentSpiderSession(ownerToken) && liveDanmakuPlaybackActive;
    }

    private void stopSpiderDanmakuSession(String reason) {
        spiderDanmakuOwnerToken = 0L;
        spiderDanmakuState = SpiderDanmakuSession.State.STOPPED;
        spiderDanmakuStatusMessage = "";
        if (spiderDanmakuSession != null) spiderDanmakuSession.stop();
        if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku-spider", "stop reason=%s", reason);
    }

    private void clearDanmaku(String reason) {
        if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku", "clear reason=%s current=%s", reason, DanmakuUrlPolicy.logSummary(currentDanmakuUrl));
        nextDanmakuSourceOwnerToken();
        stopSpiderDanmakuSession(reason);
        stopLiveDanmakuSession(reason);
        liveDanmakuBatcher.clear();
        liveDanmakuBuffer.clear();
        if (danmakuController != null) danmakuController.clearItems();
        clearDanmakuState();
    }

    private void connectLiveDanmakuSession(String url, long ownerToken) {
        if (ownerToken == 0L || ownerToken != danmakuSourceOwnerToken || !canStartLiveDanmaku(url)) return;
        liveDanmakuOwnerToken = ownerToken;
        liveDanmakuOwnerGeneration = -1L;
        if (liveDanmakuSession == null) {
            liveDanmakuSession = new LiveDanmakuWebSocketSession(App.get(), new LiveDanmakuWebSocketSession.Listener() {
                @Override
                public void onStateChanged(LiveDanmakuWebSocketSession.State state, long generation, String sourceUrl, int code, String detail) {
                    onLiveDanmakuStateChanged(state, generation, sourceUrl, code, detail);
                }

                @Override
                public void onMessage(long generation, String text) {
                    if (generation != liveDanmakuGeneration || generation != liveDanmakuOwnerGeneration
                            || liveDanmakuOwnerToken == 0L || liveDanmakuOwnerToken != danmakuSourceOwnerToken
                            || !DanmakuUrlPolicy.classify(currentDanmakuUrl).isLive()) return;
                    liveDanmakuMetrics.onFrame();
                    long parseStartedNs = SystemClock.elapsedRealtimeNanos();
                    LiveDanmakuParser.Result result = LiveDanmakuParser.parse(text, generation, SystemClock.elapsedRealtime());
                    liveDanmakuMetrics.onParse(result, SystemClock.elapsedRealtimeNanos() - parseStartedNs);
                    if (!result.isAccepted()) return;
                    LiveDanmakuWebSocketSession session = liveDanmakuSession;
                    if (session != null) session.markMessageAccepted(generation);
                    if (result.kind() == LiveDanmakuParser.Kind.ONLINE) {
                        liveDanmakuBuffer.updateOnline(generation, result.online());
                    } else {
                        if (!liveDanmakuPlaybackActive) return;
                        LiveDanmakuMessage message = result.message();
                        LiveDanmakuBuffer.OfferResult offer = liveDanmakuBuffer.offer(message);
                        liveDanmakuMetrics.onOffer(offer);
                        if (offer != LiveDanmakuBuffer.OfferResult.STALE) liveDanmakuBatcher.requestDrain(generation);
                    }
                }
            });
        }
        liveDanmakuGeneration = liveDanmakuSession.connect(url);
        liveDanmakuOwnerGeneration = liveDanmakuGeneration;
    }

    private void onLiveDanmakuStateChanged(LiveDanmakuWebSocketSession.State state, long generation, String sourceUrl, int code, String detail) {
        LiveDanmakuWebSocketSession session = liveDanmakuSession;
        if (session == null || generation != session.generation()) return;
        liveDanmakuGeneration = generation;
        boolean currentOwner = liveDanmakuOwnerToken != 0L
                && liveDanmakuOwnerToken == danmakuSourceOwnerToken
                && TextUtils.equals(sourceUrl, currentDanmakuUrl)
                && DanmakuUrlPolicy.classify(currentDanmakuUrl).isLive();
        if (currentOwner) {
            liveDanmakuOwnerGeneration = state == LiveDanmakuWebSocketSession.State.CONNECTING
                    || state == LiveDanmakuWebSocketSession.State.OPEN ? generation : -1L;
        } else if (liveDanmakuOwnerToken != 0L && liveDanmakuOwnerToken != danmakuSourceOwnerToken) {
            liveDanmakuOwnerGeneration = -1L;
        }
        liveDanmakuMetrics.onState(state, code, SystemClock.elapsedRealtime());
        if (state == LiveDanmakuWebSocketSession.State.CONNECTING) {
            liveDanmakuBuffer.reset(generation);
            liveDanmakuBatcher.reset(generation);
        } else if (state == LiveDanmakuWebSocketSession.State.RETRY_WAIT || state == LiveDanmakuWebSocketSession.State.STOPPED || state == LiveDanmakuWebSocketSession.State.RELEASED) {
            liveDanmakuBatcher.clear();
            liveDanmakuBuffer.clear();
        }
        if (state != LiveDanmakuWebSocketSession.State.OPEN) {
            App.post(() -> logLiveDanmakuMetrics("state_" + state, false));
            clearLiveDanmakuRenderer(generation);
        }
        if (state == LiveDanmakuWebSocketSession.State.CONNECTING || state == LiveDanmakuWebSocketSession.State.OPEN || state == LiveDanmakuWebSocketSession.State.RETRY_WAIT) scheduleLiveDanmakuMetrics();
        else App.removeCallbacks(liveDanmakuMetricsRunnable);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku-ws", "state=%s generation=%d code=%d detail=%s %s", state, generation, code, detail, DanmakuUrlPolicy.logSummary(sourceUrl));
    }

    private void stopLiveDanmakuSession(String reason) {
        liveDanmakuOwnerToken = 0L;
        liveDanmakuOwnerGeneration = -1L;
        if (liveDanmakuSession != null) liveDanmakuGeneration = liveDanmakuSession.stop(reason);
    }

    private void releaseLiveDanmakuSession() {
        liveDanmakuOwnerToken = 0L;
        liveDanmakuOwnerGeneration = -1L;
        if (liveDanmakuSession == null) return;
        liveDanmakuSession.release();
        liveDanmakuSession = null;
    }

    private void connectSpiderDanmakuSession(String url, long ownerToken) {
        if (ownerToken == 0L || ownerToken != danmakuSourceOwnerToken || !canStartSpiderDanmaku(url)) return;
        if (spiderDanmakuSession == null) {
            spiderDanmakuSession = new SpiderDanmakuSession(new SpiderDanmakuSession.Listener() {
                @Override
                public void onBatch(long sourceOwnerToken, List<androidx.media3.ui.danmaku.Danmaku> items) {
                    onSpiderDanmakuBatch(sourceOwnerToken, items);
                }

                @Override
                public void onState(long sourceOwnerToken, SpiderDanmakuSession.State state, String message) {
                    onSpiderDanmakuState(sourceOwnerToken, state, message);
                }
            });
        }
        spiderDanmakuOwnerToken = ownerToken;
        spiderDanmakuState = SpiderDanmakuSession.State.CONNECTING;
        spiderDanmakuStatusMessage = "";
        spiderDanmakuSession.start(Uri.parse(url), ownerToken);
    }

    private void onSpiderDanmakuBatch(long ownerToken, List<androidx.media3.ui.danmaku.Danmaku> items) {
        if (items == null || items.isEmpty()) return;
        App.post(() -> {
            if (!canAcceptSpiderBatch(ownerToken)) return;
            danmakuController.offerLiveBatch(items);
        });
    }

    private void onSpiderDanmakuState(long ownerToken, SpiderDanmakuSession.State state, String message) {
        runDanmakuCallbackOnMain(() -> {
            if (!isCurrentSpiderSession(ownerToken)) return;
            spiderDanmakuState = state;
            spiderDanmakuStatusMessage = message == null ? "" : message;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("danmaku-spider", "state=%s owner=%d message=%s", state, ownerToken, spiderDanmakuStatusMessage);
        });
    }

    private void releaseSpiderDanmakuSession() {
        spiderDanmakuOwnerToken = 0L;
        if (spiderDanmakuSession != null) {
            spiderDanmakuSession.close();
            spiderDanmakuSession = null;
        }
        spiderDanmakuState = SpiderDanmakuSession.State.CLOSED;
        spiderDanmakuStatusMessage = "";
    }

    private void onLiveDanmakuBatch(long generation, List<LiveDanmakuMessage> messages) {
        long ownerToken = generation == liveDanmakuOwnerGeneration ? liveDanmakuOwnerToken : 0L;
        if (ownerToken == 0L) return;
        long scheduledAtMs = SystemClock.elapsedRealtime();
        App.post(() -> {
            if (!canAcceptLiveDanmakuBatch(ownerToken, generation) || messages == null || messages.isEmpty()) return;
            liveDanmakuMetrics.onBatch(messages.size(), SystemClock.elapsedRealtime() - scheduledAtMs);
            List<androidx.media3.ui.danmaku.Danmaku> batch = new ArrayList<>(messages.size());
            for (LiveDanmakuMessage message : messages) {
                int pool = message.type() == LiveDanmakuMessage.Type.SUPER_CHAT ? androidx.media3.ui.danmaku.Danmaku.POOL_SPECIAL : androidx.media3.ui.danmaku.Danmaku.POOL_NORMAL;
                long ttlMs = message.type() == LiveDanmakuMessage.Type.SUPER_CHAT ? LiveDanmakuBuffer.DEFAULT_PRIORITY_TTL_MS : LiveDanmakuBuffer.DEFAULT_NORMAL_TTL_MS;
                batch.add(new androidx.media3.ui.danmaku.Danmaku(message.text(), 0L, androidx.media3.ui.danmaku.Danmaku.TYPE_SCROLL, message.colorArgb(), 0f, pool, "", 0L)
                        .setLiveExpiryElapsedRealtimeMs(message.receivedAtMs() + ttlMs));
            }
            danmakuController.offerLiveBatch(batch);
        });
    }

    private void clearLiveDanmakuRenderer(long generation) {
        long ownerToken = liveDanmakuOwnerToken;
        App.post(() -> {
            if (ownerToken == 0L || ownerToken != danmakuSourceOwnerToken
                    || ownerToken != liveDanmakuOwnerToken || generation != liveDanmakuGeneration
                    || danmakuController == null || !danmakuForeground
                    || !DanmakuSetting.isShow() || !DanmakuUrlPolicy.classify(currentDanmakuUrl).isLive()) return;
            danmakuController.clearLiveItems();
        });
    }

    private void discardLiveDanmakuPending() {
        liveDanmakuBuffer.discardPending();
        liveDanmakuBatcher.reset(liveDanmakuGeneration);
        clearLiveDanmakuRenderer(liveDanmakuGeneration);
    }

    private void scheduleLiveDanmakuMetrics() {
        if (!SpiderDebug.isEnabled()) return;
        App.post(liveDanmakuMetricsRunnable, LIVE_DANMAKU_METRICS_INTERVAL_MS);
    }

    private void logLiveDanmakuMetrics(String reason, boolean reschedule) {
        if (!SpiderDebug.isEnabled()) return;
        long nowMs = SystemClock.elapsedRealtime();
        LiveDanmakuMetrics.Snapshot metrics = liveDanmakuMetrics.snapshotAndReset(nowMs);
        LiveDanmakuBuffer.Snapshot buffer = liveDanmakuBuffer.snapshot();
        androidx.media3.ui.danmaku.DanmakuView.LiveStats render = danmakuController == null ? androidx.media3.ui.danmaku.DanmakuView.LiveStats.EMPTY : danmakuController.getLiveStats();
        SpiderDebug.log("danmaku-ws-metrics", "reason=%s state=%s stateMs=%d openMs=%d code=%d received=%d parsed=%d invalid=%d normal=%d super=%d online=%d queued=%d overflow=%d stale=%d batches=%d batchMessages=%d parseAvgUs=%d parseMaxUs=%d mainAvgMs=%d mainMaxMs=%d retries=%d appPending=%d/%d appExpired=%d appHigh=%d renderOffered=%d renderAdmitted=%d renderOverflow=%d renderExpired=%d trackWaits=%d renderPending=%d renderHigh=%d active=%d", reason, metrics.state(), metrics.stateDurationMs(), metrics.openDurationMs(), metrics.lastCode(), metrics.received(), metrics.parsed(), metrics.invalid(), metrics.normal(), metrics.superChat(), metrics.online(), metrics.queued(), metrics.overflow(), metrics.stale(), metrics.batches(), metrics.batchedMessages(), metrics.averageParseNanos() / 1000L, metrics.maxParseNanos() / 1000L, metrics.averageMainDelayMs(), metrics.maxMainDelayMs(), metrics.retryWaits(), buffer.normalPending(), buffer.priorityPending(), buffer.droppedExpired(), buffer.highWaterMark(), render.offered, render.admitted, render.droppedOverflow, render.droppedExpired, render.trackWaits, render.pending, render.highWaterMark, render.active);
        if (reschedule && liveDanmakuSession != null && liveDanmakuSession.state() != LiveDanmakuWebSocketSession.State.STOPPED && liveDanmakuSession.state() != LiveDanmakuWebSocketSession.State.RELEASED) scheduleLiveDanmakuMetrics();
    }

    private void logDanmakuLoad(String event, Uri uri, int count, IOException error) {
        if (!SpiderDebug.isEnabled()) return;
        long elapsed = danmakuLoadStartedAtMs <= 0 ? -1 : SystemClock.elapsedRealtime() - danmakuLoadStartedAtMs;
        if (error == null) {
            SpiderDebug.log("danmaku", "load %s count=%d elapsed=%dms %s", event, count, elapsed, DanmakuUrlPolicy.logSummary(uri == null ? "" : uri.toString()));
        } else {
            SpiderDebug.log("danmaku", "load %s elapsed=%dms %s error=%s", event, elapsed, DanmakuUrlPolicy.logSummary(uri == null ? "" : uri.toString()), error.getMessage());
        }
    }

    private static String normalizeDanmakuKey(String url) {
        if (TextUtils.isEmpty(url)) return "";
        String value = url.trim();
        try {
            Uri uri = Uri.parse(value);
            String nested = getNestedDanmakuUrl(uri);
            return TextUtils.isEmpty(nested) ? value : normalizeDanmakuKey(nested);
        } catch (Throwable e) {
            return value;
        }
    }

    private static String getNestedDanmakuUrl(Uri uri) {
        if (uri == null) return "";
        String path = uri.getPath();
        if (TextUtils.isEmpty(path) || !path.endsWith("/danmaku")) return "";
        return uri.getQueryParameter("url");
    }

    public void addDanmaku(Danmaku item) {
        if (danmakuController == null || item.isEmpty()) return;
        if (spec != null) spec.addDanmaku(item);
        if (currentDanmakuUrl == null) setDanmaku(item);
    }

    @Override
    public void onParseSuccess(Map<String, String> headers, String url, String from) {
        parseActive = false;
        parseSniffing = false;
        if (!TextUtils.isEmpty(from)) Notify.show(ResUtil.getString(R.string.parse_from, from));
        playbackTrace.mark(PlaybackTrace.Stage.PARSE_COMPLETE, "headers=" + (headers == null ? 0 : headers.size()));
        PlaybackTrace.log("player", playbackTrace.current(), "parseSuccess from=%s url=%s headers=%s", from, summarizeUrl(url), headers == null ? 0 : headers.size());
        recordParseHealth(true, "");
        if (headers != null) headers.remove(HttpHeaders.RANGE);
        if (spec != null) spec.setHeaders(headers);
        if (spec != null) spec.setUrl(url);
        setMediaItem(Constant.TIMEOUT_PLAY);
        restoreAfterSwitchReparse();
    }

    @Override
    public void onParseError() {
        // 嗅探和解析接口失败要给不同的说法：嗅探是「打开播放页没抓到流」，
        // 解析接口失败是「接口没给地址」，混成一句「播放地址解析失败」看不出卡在哪一步。
        boolean sniffing = parseSniffing;
        String error = ResUtil.getString(sniffing ? R.string.error_play_sniff : R.string.error_play_parse);
        parseActive = false;
        parseSniffing = false;
        recordParseHealth(false, error);
        if (pendingIjkRuntimeFallbackReparse) {
            ijkRuntimeProfileController.onSwitchStartFailed(
                    playbackAutoSession, System.currentTimeMillis());
            publishIjkRuntimeSwitchStartFailure("reparse-failed");
        }
        clearPendingSwitchRestore();
        callback.onError(error);
    }

    private void recordParseHealth(boolean success, String error) {
        if (parseHealthRecorded || spec == null) return;
        parseHealthRecorded = true;
        long cost = parseHealthStartedAt <= 0 ? 0 : System.currentTimeMillis() - parseHealthStartedAt;
        SiteHealthStore.recordParse(spec.getKey(), success, cost, error);
    }

    private String debugSpec() {
        if (spec == null) return "null";
        return "trace=" + playbackTrace.current() +
                ", keyLen=" + safeLength(spec.getKey()) +
                ", url=" + summarizeUrl(spec.getUrl()) +
                ", format=" + spec.getFormat() +
                ", headers=" + (spec.getHeaders() == null ? 0 : spec.getHeaders().size()) +
                ", subs=" + (spec.getSubs() == null ? 0 : spec.getSubs().size()) +
                ", danmakus=" + (spec.getDanmakus() == null ? 0 : spec.getDanmakus().size());
    }

    private void beginPlaybackTrace(String reason) {
        beginPlaybackTrace(reason, true);
    }

    private void beginPlaybackTrace(String reason, boolean finishCurrentSession) {
        resetSubtitleTranslation();
        if (finishCurrentSession) {
            endPlaybackTelemetrySession("replace-" + reason);
        }
        playbackBufferingTracker.reset();
        clearExoDecoderResourceRecovery(true);
        lastIjkTimelinePublicationKey = null;
        playbackTrace.begin();
        if (subtitleOwner != spec || !finishCurrentSession) releaseSubtitles();
        playbackStopped = false;
        notifyPlaybackTraceListeners();
        long now = SystemClock.elapsedRealtime();
        playbackAutoSession = playbackAutoContextStore.beginSession(playbackTrace.current(), now);
        rtspLiveLagController.beginSession(playbackAutoSession);
        mpvAutoController.beginSession(playbackAutoSession);
        mpvForwardCacheController.beginSession(playbackAutoSession);
        mpvBackCacheController.beginSession(playbackAutoSession);
        mpvCacheTargetCoordinator.beginSession(playbackAutoSession);
        mpvHlsVariantController.beginSession(playbackAutoSession);
        mpvResourcePressureController.beginSession(playbackAutoSession);
        mpvPreloadController.beginSession(playbackAutoSession);
        mpvHlsManagedReload = false;
        ijkBufferController.beginSession(playbackAutoSession, now);
        ijkDecodePressureController.beginSession(playbackAutoSession);
        ijkRealtimeRecoveryController.beginSession(playbackAutoSession);
        ijkRuntimeProfileController.beginSession(playbackAutoSession);
        ijkFirstFrameWatchdog.beginSession(playbackAutoSession);
        ijkBufferManagedReload = false;
        pendingIjkBufferDecision = null;
        pendingIjkDecodePressureDecision = null;
        pendingIjkRealtimeRecoveryDecision = null;
        playbackTrackSequence = 1;
        playbackMediaFactsCoordinator.beginSession(playbackAutoSession);
        PlaybackMemoryMonitor.process().beginSession(playbackAutoSession);
        PlaybackSystemConditionMonitor.process().beginSession(playbackAutoSession);
        playbackTelemetryCoordinator.beginSession(playbackAutoSession, now);
        beginPlaybackProfileAbSession(now);
        lastLoggedRouteTraceId = PlaybackTrace.NONE;
        bindPlaybackTrace();
        playbackTrace.mark(PlaybackTrace.Stage.REQUEST, "reason=" + reason + " player=" + playerType + " decode=" + (engine == null ? -1 : engine.getDecode()));
        publishPlaybackTelemetry();
        schedulePlaybackTelemetry();
    }

    private void bindPlaybackTrace() {
        if (subtitleOwner != null && subtitleOwner != spec) releaseSubtitles();
        if (spec != null) spec.setPlaybackTraceId(playbackTrace.current());
    }

    private void beginPlaybackProfileAbSession(long nowElapsedMs) {
        PlaybackProfileAbPolicy.EnrollmentResolution enrollment =
                PlaybackProfileAbSetting.getEnrollmentResolution();
        PlaybackProfileAbPolicy.Arm arm = currentPlaybackProfileAbArm();
        playbackProfileAbCoordinator.beginSession(
                playbackAutoSession,
                new PlaybackProfileAbCoordinator.StartConfig(
                        enrollment.active()
                                && playbackProfileAbGateOpen()
                                && arm != null,
                        arm,
                        enrollment.enrollment().deviceDigest(),
                        playbackExperimentCoordinator.generation(),
                        Math.abs(userPlaybackSpeed - 1f) < 0.001f),
                nowElapsedMs);
        PlaybackProfileAbPolicy.EnrollmentResolution lightweightEnrollment =
                PlaybackLightweightAssessmentSetting
                        .getEnrollmentResolution();
        PlaybackProfileAbPolicy.Arm lightweightArm =
                currentPlaybackLightweightAssessmentArm();
        playbackLightweightAssessmentCoordinator.beginSession(
                playbackAutoSession,
                new PlaybackProfileAbCoordinator.StartConfig(
                        lightweightEnrollment.active()
                                && playbackProfileAbGateOpen()
                                && lightweightArm != null,
                        lightweightArm,
                        lightweightEnrollment.enrollment().deviceDigest(),
                        playbackExperimentCoordinator.generation(),
                        Math.abs(userPlaybackSpeed - 1f) < 0.001f),
                nowElapsedMs);
    }

    private void observePlaybackProfileAb(
            PlaybackTelemetry.RuntimeObservation observation,
            long nowElapsedMs) {
        if (!playbackAutoSession.active()) return;
        boolean playbackIntended = false;
        if (player != null) {
            try {
                playbackIntended = player.getPlayWhenReady()
                        && (player.isPlaying()
                        || player.getPlaybackState()
                        == Player.STATE_BUFFERING);
            } catch (Throwable ignored) {
            }
        }
        boolean frameSchedulingExperimentActive = false;
        if (isExo()) {
            try {
                var frameScheduling = PlaybackAnalyticsListener
                        .getFrameSchedulingExperimentSnapshot();
                frameSchedulingExperimentActive = frameScheduling.active()
                        && playbackTrace.current().equals(
                        frameScheduling.traceId());
            } catch (Throwable ignored) {
            }
        }
        playbackProfileAbCoordinator.observe(
                playbackAutoSession,
                new PlaybackProfileAbCoordinator.RuntimeInput(
                        PlaybackProfileAbSetting.isEnrolled()
                                && playbackProfileAbGateOpen(),
                        currentPlaybackProfileAbArm(),
                        playbackExperimentCoordinator.generation(),
                        playbackAutoContextStore.snapshot(),
                        observation,
                        playbackIntended,
                        frameSchedulingExperimentActive,
                        false),
                nowElapsedMs);
        playbackLightweightAssessmentCoordinator.observe(
                playbackAutoSession,
                new PlaybackProfileAbCoordinator.RuntimeInput(
                        PlaybackLightweightAssessmentSetting.isEnrolled()
                                && playbackProfileAbGateOpen(),
                        currentPlaybackLightweightAssessmentArm(),
                        playbackExperimentCoordinator.generation(),
                        playbackAutoContextStore.snapshot(),
                        observation,
                        playbackIntended,
                        frameSchedulingExperimentActive,
                        false),
                nowElapsedMs);
    }

    private void finishPlaybackProfileAbSession(
            String reason,
            long nowElapsedMs) {
        playbackProfileAbCoordinator.endSession(
                playbackAutoSession,
                new PlaybackProfileAbCoordinator.EndConfig(
                        PlaybackProfileAbSetting.isEnrolled()
                                && playbackProfileAbGateOpen(),
                        currentPlaybackProfileAbArm(),
                        playbackExperimentCoordinator.generation(),
                        reason),
                nowElapsedMs,
                System.currentTimeMillis());
        playbackLightweightAssessmentCoordinator.endSession(
                playbackAutoSession,
                new PlaybackProfileAbCoordinator.EndConfig(
                        PlaybackLightweightAssessmentSetting.isEnrolled()
                                && playbackProfileAbGateOpen(),
                        currentPlaybackLightweightAssessmentArm(),
                        playbackExperimentCoordinator.generation(),
                        reason),
                nowElapsedMs,
                System.currentTimeMillis());
    }

    private PlaybackProfileAbPolicy.Arm currentPlaybackProfileAbArm() {
        return PlaybackProfileAbPolicy.armForProfile(
                PlaybackPerformanceSetting.getProfile(playerType));
    }

    private PlaybackProfileAbPolicy.Arm
    currentPlaybackLightweightAssessmentArm() {
        return PlaybackLightweightAssessmentPolicy.armForProfile(
                PlaybackPerformanceSetting.getProfile(playerType));
    }

    private void invalidatePlaybackProfileAssessments(
            PlaybackProfileAbCoordinator.InvalidationReason reason) {
        playbackProfileAbCoordinator.invalidate(
                playbackAutoSession, reason);
        playbackLightweightAssessmentCoordinator.invalidate(
                playbackAutoSession, reason);
    }

    private boolean playbackProfileAbGateOpen() {
        return PlaybackProfileAbPolicy.gateAllows(
                PlaybackExperimentSetting.getState(),
                playbackAutoKernel(playerType));
    }

    private PlaybackResourceClassifier.Classification currentResourceClassification() {
        PlaybackResourceClassifier.Classification request = PlaybackResourceClassifier.classifyRequest(
                spec == null ? null : spec.getUrl(),
                spec == null ? null : spec.getFormat(),
                spec == null ? null : spec.getFormat());
        PlaybackResourceClassifier.Classification observed =
                engine == null ? null : engine.getResourceClassification();
        return PlaybackResourceClassifier.merge(request, observed);
    }

    private void publishPlaybackAutoContext(boolean acceptDecoder) {
        if (spec == null || engine == null || !playbackAutoSession.active()) return;
        PlaybackResourceClassifier.Classification classification = currentResourceClassification();
        PlaybackRoute.Resolution observedRoute = engine.getEffectivePlaybackRoute();
        if (observedRoute == null || observedRoute.route() == PlaybackRoute.OTHER) observedRoute = spec.getPlaybackRoute();
        long now = SystemClock.elapsedRealtime();
        PlaybackAutoContext.Fact<PlaybackAutoContext.Kernel> kernel = PlaybackAutoContext.Fact.forSession(
                playbackAutoKernel(playerType), PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH, now);
        PlaybackAutoContext.Fact<PlaybackAutoContext.DecodeMode> decode = PlaybackAutoContext.Fact.forSession(
                engine.isHard() ? PlaybackAutoContext.DecodeMode.HARDWARE : PlaybackAutoContext.DecodeMode.SOFTWARE,
                PlaybackAutoContext.ValueSource.PLAYBACK_REQUEST, PlaybackAutoContext.Confidence.HIGH, now);
        PlaybackAutoContext.PathFacts path = classification.toPathFacts(observedRoute, now);
        PlaybackAutoContext.ResourceFacts resource = classification.toResourceFacts(now);
        if (!playbackAutoContextStore.publishPlaybackFacts(playbackAutoSession, kernel, decode, resource, path, now)) return;
        try {
            playbackMediaFactsCoordinator.publishEngineFacts(
                    playbackAutoSession,
                    playbackTrackSequence,
                    engine.getPlaybackFactsSnapshot(),
                    acceptDecoder,
                    now);
        } catch (Throwable error) {
            PlaybackTrace.log("playback-auto-context", playbackTrace.current(),
                    "media facts unavailable type=%s action=keep-partial", error.getClass().getSimpleName());
        }
        PlaybackAutoContext snapshot = playbackAutoContextStore.snapshot();
        if (playbackAutoSession.equals(snapshot.session())) {
            PlaybackTrace.log("playback-auto-context", playbackTrace.current(), "%s", snapshot.logSummary());
            PlaybackTrace.log("playback-auto-resource", playbackTrace.current(), "%s", classification.logSummary());
        }
    }

    private void publishPlaybackTelemetryTick() {
        if (!playbackAutoSession.active()) return;
        publishPlaybackTelemetry();
        schedulePlaybackTelemetry();
    }

    private void maybeRecoverMpvVideoOutput(long now) {
        if (!(engine instanceof MpvPlayerEngine mpv) || !(player instanceof MpvPlayer nativeMpv) || spec == null) {
            mpvVideoOutputRecovery.clear();
            return;
        }
        boolean eligible = allowsMpvVideoRecovery(mpv) && nativeMpv.hasMissingVideoOutput();
        if (!mpvVideoOutputRecovery.shouldRecover(spec, now, eligible, mpv.hasSubmittedVideoFrame(),
                nativeMpv.observedVideoRecoveryPositionMs(), nativeMpv.videoRecoveryInterruption())) return;
        recoverMpvSoftwareOutput(mpv, "no-video-frame-software");
    }

    private boolean allowsMpvVideoRecovery(MpvPlayerEngine mpv) {
        return mpv.isHard() && PlaybackPerformanceSetting.isDecoderFallbackEnabled()
                && !isDv7NativeAttemptRequested() && !mpv.isDv7P81Active() && !mpv.isDv7FelOutputEnabled()
                && !mpvHlsManagedReload && player instanceof MpvPlayer mpvPlayer
                && mpvPlayer.canRecoverVideoDecode();
    }

    private boolean recoverMpvDecoderInitialization(PlaybackException error) {
        if (!(engine instanceof MpvPlayerEngine mpv) || !(player instanceof MpvPlayer) || spec == null
                || error.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || error.getMessage() == null || !error.getMessage().startsWith(MpvPlayer.ERROR_VIDEO_DECODER_INIT_FAILED)) return false;
        boolean eligible = allowsMpvVideoRecovery(mpv) && player.getPlayWhenReady();
        if (!mpvVideoOutputRecovery.claimDecoderFailure(spec, eligible, mpv.hasSubmittedVideoFrame())) return false;
        return recoverMpvSoftwareOutput(mpv, "terminal-video-decoder-init");
    }

    private boolean recoverMpvSoftwareOutput(MpvPlayerEngine mpv, String reason) {
        if (!mpvSoftwareFallback.claim()) return false;
        App.removeCallbacks(mpvVideoOutputRunnable);
        hardDecodeSwitchRetryArmed = false;
        softDecodeFallbackAttempted = true;
        PlaybackTrace.log("switch-decode", playbackTrace.current(),
                "auto software mode: reason=%s preserve media position=%d", reason, getPosition());
        mpv.beginAutomaticSoftwareRecovery();
        rebuildAndRestartMpv(false, reason);
        return true;
    }

    private void scheduleMpvVideoOutputCheck() {
        App.removeCallbacks(mpvVideoOutputRunnable);
        if (!playbackAutoSession.active() || spec == null || !(engine instanceof MpvPlayerEngine mpv)
                || !(player instanceof MpvPlayer) || !allowsMpvVideoRecovery(mpv)
                || mpv.hasSubmittedVideoFrame() || !player.getPlayWhenReady()
                || player.getPlaybackState() != Player.STATE_READY) return;
        App.post(mpvVideoOutputRunnable, 500);
    }

    private void publishPlaybackTelemetry() {
        publishPlaybackTelemetry(null);
    }

    private void publishPlaybackTelemetry(PlaybackAutoContext.PlaybackPhase phaseOverride) {
        publishPlaybackTelemetry(phaseOverride, true);
    }

    private void publishPlaybackTelemetry(
            PlaybackAutoContext.PlaybackPhase phaseOverride,
            boolean evaluateMpvHlsVariant) {
        if (!playbackAutoSession.active()) return;
        long now = SystemClock.elapsedRealtime();
        PlaybackTelemetry.RuntimeObservation observation =
                collectPlaybackTelemetry(phaseOverride, now);
        playbackTelemetryCoordinator.publishRuntime(
                playbackAutoSession, observation, now);
        observePlaybackProfileAb(observation, now);
        if (evaluateIjkRuntimeProfile(observation, now)) return;
        evaluateExoRtspLiveLag(observation, now);
        if (phaseOverride != PlaybackAutoContext.PlaybackPhase.ERROR) {
            evaluateIjkBuffer(IjkBufferController.Trigger.RUNTIME, now);
            evaluateIjkRealtimeRecovery(now);
            evaluateIjkDecodePressure(now);
        }
        if (isMpv()) {
            if (evaluateMpvHlsVariant) {
                evaluateMpvHlsVariant(observation, now);
            }
            evaluateMpvCaches(
                    MpvForwardCacheController.Trigger.RUNTIME,
                    MpvBackCacheController.Trigger.RUNTIME,
                    MpvBackCachePolicy.SeekObservation.none(),
                    now);
        }
    }

    private void evaluateMpvHlsVariant(
            PlaybackTelemetry.RuntimeObservation telemetry,
            long now) {
        if (!(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || !playbackAutoSession.active()) return;
        PlaybackAutoContext context = playbackAutoContextStore.snapshot();
        MpvPlayer.AutoHlsRuntimeSnapshot runtime =
                mpv.getAutoHlsRuntimeSnapshot();
        PlaybackAutoContext.Fact<PlaybackAutoContext.Protocol> protocolFact =
                context.resource().protocol();
        PlaybackAutoContext.Fact<PlaybackAutoContext.StreamKind> streamFact =
                context.resource().streamKind();
        boolean protocolUsable = protocolFact.isUsable(now);
        boolean streamUsable = streamFact.isUsable(now);
        PlaybackTelemetry.Metric<Long> bufferedMetric = telemetry == null
                ? PlaybackTelemetry.Metric.unknown()
                : telemetry.bufferedDurationMs();
        PlaybackTelemetry.Metric<Long> positionMetric = telemetry == null
                ? PlaybackTelemetry.Metric.unknown() : telemetry.positionMs();
        PlaybackTelemetry.Metric<Integer> rebufferMetric = telemetry == null
                ? PlaybackTelemetry.Metric.unknown() : telemetry.rebufferCount();
        boolean buffering = player != null
                && player.getPlaybackState() == Player.STATE_BUFFERING;
        MpvHlsVariantController.RuntimeObservation observation =
                new MpvHlsVariantController.RuntimeObservation(
                        PlaybackPerformanceSetting.isAuto(
                                PlayerSetting.MPV,
                                PlaybackPerformanceCatalog.MPV_HLS_BITRATE)
                                && experimentAllowed(
                                PlaybackExperimentPolicy.Action.MPV_HLS_RUNTIME_RELOAD),
                        isMpv(),
                        MpvPerformanceSetting.isPerformancePriority(),
                        protocolUsable ? protocolFact.value()
                                : PlaybackAutoContext.Protocol.UNKNOWN,
                        protocolUsable,
                        streamUsable ? streamFact.value()
                                : PlaybackAutoContext.StreamKind.UNKNOWN,
                        streamUsable,
                        toPolicyVariants(runtime.variants()),
                        toPolicyVariant(runtime.selectedVariant()),
                        runtime.underrun(),
                        runtime.underrunCount(),
                        rebufferMetric.known()
                                ? Math.max(0, rebufferMetric.value())
                                : getRebufferCount(),
                        buffering,
                        bufferedMetric.known(),
                        bufferedMetric.known()
                                ? Math.max(0, bufferedMetric.value()) : 0,
                        runtime.rawInputBitsPerSecond(),
                        runtime.rawInputRateUsable(),
                        positionMetric.known()
                                ? Math.max(0, positionMetric.value()) : 0);
        MpvHlsVariantController.Decision decision =
                mpvHlsVariantController.evaluateRuntime(
                        playbackAutoSession, context.session(), observation, now);
        MpvHlsApplyResult apply = decision.requestsApply()
                ? executeMpvHlsVariantDecision(mpv, decision, now)
                : MpvHlsApplyResult.notRequested();
        MpvHlsVariantController.Snapshot snapshot =
                mpvHlsVariantController.snapshot();
        if (decision.reason() == MpvHlsVariantController.Reason.ROLLBACK_TIMEOUT
                || decision.requestsApply() && !apply.succeeded()) {
            mpvHlsManagedReload = false;
        }
        PlaybackTelemetry.DecisionOutcome outcome =
                decision.policyReason() == MpvHlsVariantPolicy.Reason.NOT_AUTOMATIC
                        || decision.policyReason()
                        == MpvHlsVariantPolicy.Reason.CONFIG_PRIORITY
                        ? PlaybackTelemetry.DecisionOutcome.SUPPRESSED
                        : !decision.requestsApply()
                        ? PlaybackTelemetry.DecisionOutcome.HELD
                        : apply.succeeded()
                        ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                        : PlaybackTelemetry.DecisionOutcome.FAILED;
        String suppression = decision.policyReason()
                == MpvHlsVariantPolicy.Reason.NOT_AUTOMATIC
                ? "not-automatic"
                : decision.policyReason()
                == MpvHlsVariantPolicy.Reason.CONFIG_PRIORITY
                ? "mpv-conf-priority"
                : decision.requestsApply() && !apply.started()
                ? "action-rejected"
                : decision.requestsApply() && !apply.optionAccepted()
                ? "native-apply-failed"
                : decision.requestsApply() && !apply.reloadStarted()
                ? "reload-start-failed"
                : decision.reason().label();
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        addNumberInput(inputs, "selected_bps",
                decision.targetBitsPerSecond() > 0
                        ? optionBits(decision.oldOption())
                        : runtime.selectedVariant() == null
                        ? -1 : runtime.selectedVariant().selectionBitsPerSecond(),
                PlaybackAutoContext.ValueSource.MANIFEST,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "target_bps", decision.targetBitsPerSecond(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH);
        addNumberInput(inputs, "raw_input_bps",
                runtime.rawInputRateUsable()
                        ? runtime.rawInputBitsPerSecond() : -1,
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.MEDIUM);
        addNumberInput(inputs, "buffered_ms",
                bufferedMetric.known() ? bufferedMetric.value() : -1,
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH);
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "underrun_count", runtime.underrunCount(),
                PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "rebuffer_count", observation.rebufferCount(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "risk_samples", decision.riskSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "hard_risk_samples", decision.hardRiskSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "throughput_risk_samples", decision.throughputRiskSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "buffer_risk_samples", decision.bufferRiskSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "reload_attempts", snapshot.reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "cooldown_ms", decision.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_HLS_VARIANT,
                        outcome,
                        hlsOptionLabel(decision.oldOption()),
                        hlsOptionLabel(decision.targetOption()),
                        apply.succeeded()
                                ? hlsOptionLabel(decision.targetOption())
                                : hlsOptionLabel(decision.oldOption()),
                        decision.reason().label(),
                        suppression,
                        inputs),
                now);
    }

    private MpvHlsApplyResult executeMpvHlsVariantDecision(
            MpvPlayerEngine mpv,
            MpvHlsVariantController.Decision decision,
            long now) {
        boolean started = mpvHlsVariantController.beginApply(
                playbackAutoSession, decision, now);
        if (!started) return MpvHlsApplyResult.rejected();
        MpvPlayer.AutoHlsBitrateResult option = mpv.applyAutoHlsBitrate(
                playbackTrace.current(), decision.targetOption());
        boolean reloadStarted = option.accepted()
                && restartMpvHlsVariant(decision);
        boolean succeeded = option.accepted() && reloadStarted;
        if (!succeeded && !TextUtils.isEmpty(decision.oldOption())) {
            mpv.applyAutoHlsBitrate(
                    playbackTrace.current(), decision.oldOption());
        }
        mpvHlsVariantController.completeApply(
                playbackAutoSession,
                decision,
                succeeded,
                option.staged(),
                SystemClock.elapsedRealtime());
        return new MpvHlsApplyResult(
                true, option.accepted(), reloadStarted, succeeded,
                option.label());
    }

    private boolean restartMpvHlsVariant(
            MpvHlsVariantController.Decision decision) {
        if (!decision.reloadsMedia()
                || spec == null
                || TextUtils.isEmpty(spec.getUrl())
                || engine == null
                || player == null) return false;
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        long position = decision.preservesVodPosition()
                ? decision.resumePositionMs() : C.TIME_UNSET;
        try {
            prepareSeq++;
            App.removeCallbacks(runnable);
            mpvHlsManagedReload = true;
            initTrack = false;
            playWhenReady = wasPlayWhenReady;
            PlaybackTrace.log("mpv-hls-variant", playbackTrace.current(),
                    "action=%s stream=%s target=%d resume=%d play=%s",
                    decision.action().label(), decision.streamKind().label(),
                    decision.targetBitsPerSecond(),
                    position == C.TIME_UNSET ? 0 : position,
                    wasPlayWhenReady);
            restartWithProxy(spec, position, wasPlayWhenReady);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
            App.post(runnable, Constant.TIMEOUT_PLAY);
            return true;
        } catch (Throwable error) {
            mpvHlsManagedReload = false;
            PlaybackTrace.log("mpv-hls-variant", playbackTrace.current(),
                    "action=%s result=failed errorType=%s",
                    decision.action().label(),
                    error.getClass().getSimpleName());
            return false;
        }
    }

    private void schedulePlaybackTelemetry() {
        App.removeCallbacks(playbackTelemetryRunnable);
        if (!playbackAutoSession.active() || player == null || player.getPlaybackState() == Player.STATE_ENDED) return;
        App.post(playbackTelemetryRunnable, PLAYBACK_TELEMETRY_INTERVAL_MS);
    }

    private void endPlaybackTelemetrySession(String reason) {
        App.removeCallbacks(playbackTelemetryRunnable);
        App.removeCallbacks(mpvVideoOutputRunnable);
        if (!playbackAutoSession.active()) return;
        long now = SystemClock.elapsedRealtime();
        PlaybackTelemetry.RuntimeObservation observation =
                collectPlaybackTelemetry(null, now);
        observePlaybackProfileAb(observation, now);
        finishPlaybackProfileAbSession(reason, now);
        finishIjkRuntimeProfileSession(observation, now);
        playbackTelemetryCoordinator.endSession(
                playbackAutoSession, reason, observation, now);
        rtspLiveLagController.endSession(playbackAutoSession);
    }

    private PlaybackTelemetry.RuntimeObservation collectPlaybackTelemetry(
            PlaybackAutoContext.PlaybackPhase phaseOverride,
            long now) {
        PlaybackAutoContext.PlaybackPhase phaseValue = phaseOverride == null ? playbackPhaseSnapshot() : phaseOverride;
        PlaybackTelemetry.Metric<PlaybackAutoContext.PlaybackPhase> phase = phaseValue == PlaybackAutoContext.PlaybackPhase.UNKNOWN
                ? PlaybackTelemetry.Metric.unknown()
                : PlaybackTelemetry.Metric.of(phaseValue, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH);
        PlaybackTelemetry.Metric<Boolean> loading = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Long> position = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Long> duration = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Long> buffered = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Long> bandwidth = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Long> mediaBitrate = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Float> renderedFrameRate = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Long> droppedFrames = PlaybackTelemetry.Metric.unknown();
        PlaybackTelemetry.Metric<Long> liveLag = PlaybackTelemetry.Metric.unknown();
        if (player != null) {
            try {
                loading = PlaybackTelemetry.Metric.of(player.isLoading(), PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                        PlaybackAutoContext.Confidence.HIGH);
            } catch (Throwable ignored) {
            }
            try {
                long value = player.getCurrentPosition();
                if (value >= 0) position = PlaybackTelemetry.Metric.of(value, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                        PlaybackAutoContext.Confidence.HIGH);
            } catch (Throwable ignored) {
            }
            try {
                long value = player.getDuration();
                if (value >= 0 && value != C.TIME_UNSET) duration = PlaybackTelemetry.Metric.of(value,
                        PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH);
            } catch (Throwable ignored) {
            }
            try {
                long value = player.getTotalBufferedDuration();
                if (value >= 0) buffered = PlaybackTelemetry.Metric.of(value, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                        PlaybackAutoContext.Confidence.HIGH);
            } catch (Throwable ignored) {
            }
        }
        if (isExo() && playbackTrace.current().equals(PlaybackAnalyticsListener.getPlaybackTraceId())) {
            PlaybackAnalyticsListener.Snapshot analytics = PlaybackAnalyticsListener.getSnapshot();
            if (analytics.bandwidthEstimate() > 0) {
                bandwidth = PlaybackTelemetry.Metric.of(analytics.bandwidthEstimate(), PlaybackAutoContext.ValueSource.ESTIMATOR,
                        PlaybackAutoContext.Confidence.MEDIUM);
            }
            PlaybackAnalyticsListener.DisplayMediaBitrateEstimate media =
                    PlaybackAnalyticsListener.getDisplayMediaBitrateEstimate(getVideoFormat());
            if (media.bitrateBitsPerSecond() > 0) {
                PlaybackAutoContext.ValueSource source = "format".equals(media.source())
                        ? PlaybackAutoContext.ValueSource.PLAYER_CALLBACK : PlaybackAutoContext.ValueSource.ESTIMATOR;
                mediaBitrate = PlaybackTelemetry.Metric.of(media.bitrateBitsPerSecond(), source,
                        telemetryConfidence(media.confidence()));
            }
            PlaybackAnalyticsListener.DisplayFrameRateEstimate frameRate = PlaybackAnalyticsListener.getDisplayFrameRateEstimate();
            if (frameRate.frameRate() > 0 && frameRate.sampleCount() > 0) {
                renderedFrameRate = PlaybackTelemetry.Metric.of(frameRate.frameRate(), PlaybackAutoContext.ValueSource.ESTIMATOR,
                        frameRate.sampleCount() >= 12 ? PlaybackAutoContext.Confidence.HIGH : PlaybackAutoContext.Confidence.MEDIUM);
            }
            if (analytics.everReady() || analytics.videoFormat() != null) {
                droppedFrames = PlaybackTelemetry.Metric.of(Math.max(0, analytics.droppedFrames()),
                        PlaybackAutoContext.ValueSource.PLAYER_CALLBACK, PlaybackAutoContext.Confidence.HIGH);
            }
            try {
                long value = player.getCurrentLiveOffset();
                if (player.isCurrentMediaItemLive() && value >= 0 && value != C.TIME_UNSET) {
                    liveLag = PlaybackTelemetry.Metric.of(value, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                            PlaybackAutoContext.Confidence.HIGH);
                }
            } catch (Throwable ignored) {
            }
        } else if (engine != null) {
            try {
                PlayerEngine.RuntimeMetrics metrics = engine.getRuntimeMetrics();
                if (metrics.bandwidthBitsPerSecond() != null) bandwidth = PlaybackTelemetry.Metric.of(
                        metrics.bandwidthBitsPerSecond(), PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                        PlaybackAutoContext.Confidence.MEDIUM);
                if (metrics.mediaBitrateBitsPerSecond() != null) mediaBitrate = PlaybackTelemetry.Metric.of(
                        metrics.mediaBitrateBitsPerSecond(), PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                        PlaybackAutoContext.Confidence.MEDIUM);
                if (metrics.renderedFrameRate() != null) renderedFrameRate = PlaybackTelemetry.Metric.of(
                        metrics.renderedFrameRate(), PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                        PlaybackAutoContext.Confidence.MEDIUM);
                if (metrics.droppedFrames() != null) droppedFrames = PlaybackTelemetry.Metric.of(
                        metrics.droppedFrames(), PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                        PlaybackAutoContext.Confidence.HIGH);
            } catch (Throwable error) {
                PlaybackTrace.log("playback-telemetry", playbackTrace.current(),
                        "native metrics unavailable type=%s action=keep-unknown", error.getClass().getSimpleName());
            }
        }
        if (player != null && isIjk()) {
            try {
                long value = player.getCurrentLiveOffset();
                if (player.isCurrentMediaItemLive()
                        && value >= 0 && value != C.TIME_UNSET) {
                    liveLag = PlaybackTelemetry.Metric.of(
                            value,
                            PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                            PlaybackAutoContext.Confidence.HIGH);
                }
            } catch (Throwable ignored) {
            }
            if (!liveLag.known() && engine instanceof IjkPlayerEngine ijk) {
                try {
                    Long value = ijk.getLiveLagLowerBoundMs();
                    if (value != null && value >= 0) {
                        liveLag = PlaybackTelemetry.Metric.of(
                                value,
                                PlaybackAutoContext.ValueSource.PROXY,
                                PlaybackAutoContext.Confidence.MEDIUM);
                    }
                } catch (Throwable error) {
                    PlaybackTrace.log("ijk-buffer", playbackTrace.current(),
                            "live-lag unavailable errorType=%s action=keep-unknown",
                            error.getClass().getSimpleName());
                }
            }
        }
        long firstFrameMs = playbackTrace.stageElapsedMs(PlaybackTrace.Stage.FIRST_FRAME);
        PlaybackTelemetry.Metric<Long> firstFrame = firstFrameMs < 0 ? PlaybackTelemetry.Metric.unknown()
                : PlaybackTelemetry.Metric.of(firstFrameMs, PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH);
        logMpvFrameTiming(now);
        return new PlaybackTelemetry.RuntimeObservation(
                phase,
                loading,
                position,
                duration,
                buffered,
                bandwidth,
                mediaBitrate,
                renderedFrameRate,
                droppedFrames,
                PlaybackTelemetry.Metric.of(getRebufferCount(),
                        PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH),
                PlaybackTelemetry.Metric.of(getRebufferTotalMs(now),
                        PlaybackAutoContext.ValueSource.PLAYER_MANAGER, PlaybackAutoContext.Confidence.HIGH),
                firstFrame,
                liveLag);
    }

    private void logMpvFrameTiming(long now) {
        if (!SpiderDebug.isEnabled() || !(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)) return;
        if (now - lastMpvFrameTimingLogMs < MPV_FRAME_TIMING_LOG_INTERVAL_MS) return;
        lastMpvFrameTimingLogMs = now;
        MpvPlayer.FrameTimingSnapshot timing = mpv.getFrameTimingSnapshot();
        PlaybackTrace.log("mpv-frame-timing", playbackTrace.current(),
                "dec=%d out=%d mistimed=%d delayed=%d avSyncMs=%d contentFps=%.3f displayFps=%.3f direct=%s observed=%s",
                timing.decoderDroppedFrames(),
                timing.outputDroppedFrames(),
                timing.mistimedFrames(),
                timing.delayedFrames(),
                Math.round(timing.avSyncSeconds() * 1000.0),
                timing.contentFrameRate(),
                timing.displayFrameRate(),
                mpv.isSurfaceDirect(),
                timing.observed());
    }

    private void evaluateExoRtspLiveLag(
            PlaybackTelemetry.RuntimeObservation observation,
            long nowMs) {
        if (!playbackAutoSession.active()) return;
        boolean automatic = PlaybackPerformanceSetting.isAuto(PlayerSetting.EXO)
                && experimentAllowed(
                PlaybackExperimentPolicy.Action.EXO_RTSP_RECOVERY);
        boolean exo = isExo() && engine instanceof ExoPlayerEngine;
        PlaybackResourceClassifier.Classification classification =
                currentResourceClassification();
        boolean rtsp = classification.protocol() == PlaybackAutoContext.Protocol.RTSP;
        boolean classifiedLive = classification.streamKind() == PlaybackAutoContext.StreamKind.LIVE
                || classification.streamKind() == PlaybackAutoContext.StreamKind.LOW_LATENCY_LIVE;
        boolean mediaItemLive = false;
        boolean active = false;
        boolean loading = false;
        boolean seekAvailable = false;
        if (player != null) {
            try {
                mediaItemLive = player.isCurrentMediaItemLive();
            } catch (Throwable ignored) {
            }
            try {
                int state = player.getPlaybackState();
                active = player.getPlayWhenReady()
                        && (player.isPlaying()
                        || state == Player.STATE_READY
                        || state == Player.STATE_BUFFERING);
            } catch (Throwable ignored) {
            }
            try {
                loading = player.isLoading();
            } catch (Throwable ignored) {
            }
            try {
                seekAvailable = player.isCommandAvailable(
                        Player.COMMAND_SEEK_TO_DEFAULT_POSITION);
            } catch (Throwable ignored) {
            }
        }
        boolean live = isLiveLagRecoveryLiveInput(classifiedLive, mediaItemLive);
        boolean startupComplete = playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME)
                || playbackTrace.hasStage(PlaybackTrace.Stage.AUDIO_PLAYABLE);
        long liveLagMs = metricLong(observation == null ? null : observation.liveLagMs());
        long bufferedMs = metricLong(observation == null ? null : observation.bufferedDurationMs());
        boolean liveEdgeReliable = isReliableDynamicLiveEdge(
                live, seekAvailable, liveLagMs);
        ExoRtspLiveLagPolicy.Decision decision = rtspLiveLagController.evaluate(
                new ExoRtspLiveLagController.Input(
                        playbackAutoSession,
                        automatic,
                        exo,
                        rtsp,
                        live,
                        active,
                        startupComplete,
                        false,
                        loading,
                        liveEdgeReliable,
                        seekAvailable,
                        liveLagMs,
                        bufferedMs,
                        nowMs));
        ExoRtspLiveLagController.Snapshot stateAtDecision =
                rtspLiveLagController.snapshot();

        // Do not fill the shared decision log with inapplicable HLS/DASH/native observations.
        if (!automatic || !exo || !rtsp) return;
        if (!decision.requestsRecovery()) {
            publishExoRtspLiveLagDecision(
                    decision,
                    PlaybackTelemetry.DecisionOutcome.HELD,
                    false,
                    active,
                    loading,
                    seekAvailable,
                    liveEdgeReliable,
                    stateAtDecision,
                    nowMs);
            return;
        }

        boolean started = rtspLiveLagController.beginAction(
                playbackAutoSession, decision.action(), nowMs);
        boolean succeeded = started && executeExoRtspLiveLagRecovery(decision.action());
        if (started) {
            rtspLiveLagController.completeAction(
                    playbackAutoSession, decision.action(), succeeded);
        }
        publishExoRtspLiveLagDecision(
                decision,
                succeeded ? PlaybackTelemetry.DecisionOutcome.APPLIED
                        : PlaybackTelemetry.DecisionOutcome.FAILED,
                succeeded,
                active,
                loading,
                seekAvailable,
                liveEdgeReliable,
                stateAtDecision,
                nowMs);
    }

    private boolean executeExoRtspLiveLagRecovery(
            ExoRtspLiveLagPolicy.Action action) {
        try {
            return switch (action) {
                case SEEK_LIVE_EDGE -> engine instanceof ExoPlayerEngine exo
                        && exo.recoverRtspLiveEdge();
                case REBUILD_SESSION -> restartExoRtspLiveSession();
                case HOLD -> false;
            };
        } catch (Throwable error) {
            PlaybackTrace.log("exo-rtsp-live", playbackTrace.current(),
                    "action=%s result=failed errorType=%s",
                    action.label(), error.getClass().getSimpleName());
            return false;
        }
    }

    private boolean restartExoRtspLiveSession() {
        if (!(engine instanceof ExoPlayerEngine)
                || player == null
                || spec == null
                || TextUtils.isEmpty(spec.getUrl())) {
            return false;
        }
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        prepareSeq++;
        App.removeCallbacks(runnable);
        App.removeCallbacks(networkProtectionRunnable);
        resetNetworkProtectionSession("rtsp-live-rebuild");
        setDanmakus(spec.getDanmakus());
        initTrack = false;
        waitingLutBeforePlay = false;
        playWhenReady = wasPlayWhenReady;
        applySubtitleStyle();
        PlaybackTrace.log("exo-rtsp-live", playbackTrace.current(),
                "action=rebuild-session play=%s speed=%.3f repeat=%s",
                wasPlayWhenReady, speed, repeat);
        restartWithProxy(spec, C.TIME_UNSET, wasPlayWhenReady);
        if (speed != 1f) setSpeed(speed);
        setRepeatOne(repeat);
        App.post(runnable, Constant.TIMEOUT_PLAY);
        callback.onPrepare();
        return true;
    }

    boolean isLiveLagRecoveryLiveInput(boolean classifiedLive, boolean mediaItemLive) {
        return classifiedLive && mediaItemLive && !timeshift.isReplaying();
    }

    private boolean isReliableDynamicLiveEdge(
            boolean live,
            boolean seekAvailable,
            long liveLagMs) {
        if (!live || timeshift.isReplaying() || !seekAvailable || liveLagMs < 0 || player == null) return false;
        try {
            Timeline timeline = player.getCurrentTimeline();
            int index = player.getCurrentMediaItemIndex();
            if (timeline == null || timeline.isEmpty()
                    || index < 0 || index >= timeline.getWindowCount()) {
                return false;
            }
            Timeline.Window window = timeline.getWindow(index, new Timeline.Window());
            return window.isLive() && window.isDynamic;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void publishExoRtspLiveLagDecision(
            ExoRtspLiveLagPolicy.Decision decision,
            PlaybackTelemetry.DecisionOutcome outcome,
            boolean succeeded,
            boolean active,
            boolean loading,
            boolean seekAvailable,
            boolean liveEdgeReliable,
            ExoRtspLiveLagController.Snapshot stateAtDecision,
            long nowMs) {
        ExoRtspLiveLagController.Snapshot snapshot =
                rtspLiveLagController.snapshot();
        ExoRtspLiveLagController.Snapshot decisionState = stateAtDecision == null
                ? snapshot : stateAtDecision;
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "trigger", decision.trigger().label(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(decision.liveLagMs() < 0
                ? PlaybackTelemetry.DecisionInput.unknown("live_lag_ms")
                : PlaybackTelemetry.DecisionInput.number(
                "live_lag_ms", decision.liveLagMs(),
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(decision.lagGrowthMsPerSecond() == Long.MIN_VALUE
                ? PlaybackTelemetry.DecisionInput.unknown("lag_growth_msps")
                : PlaybackTelemetry.DecisionInput.number(
                "lag_growth_msps", decision.lagGrowthMsPerSecond(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(decision.bufferedMs() < 0
                ? PlaybackTelemetry.DecisionInput.unknown("buffered_ms")
                : PlaybackTelemetry.DecisionInput.number(
                "buffered_ms", decision.bufferedMs(),
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(decision.bufferGrowthMsPerSecond() == Long.MIN_VALUE
                ? PlaybackTelemetry.DecisionInput.unknown("buffer_growth_msps")
                : PlaybackTelemetry.DecisionInput.number(
                "buffer_growth_msps", decision.bufferGrowthMsPerSecond(),
                PlaybackAutoContext.ValueSource.ESTIMATOR,
                PlaybackAutoContext.Confidence.MEDIUM));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "active", active,
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "loading", loading,
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "edge_reliable", liveEdgeReliable,
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.bool(
                "seek_available", seekAvailable,
                PlaybackAutoContext.ValueSource.PLAYER_CALLBACK,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "risk_samples", decisionState.consecutiveRiskSamples(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "recoveries", snapshot.recoveryAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "cooldown_ms", decision.cooldownRemainingMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.RTSP_LIVE_RECOVERY,
                        outcome,
                        decisionState.lastAction().label(),
                        decision.action().label(),
                        succeeded ? decision.action().label() : "hold",
                        decision.reason().label(),
                        decision.requestsRecovery() ? succeeded ? "none" : "action-failed"
                                : decision.reason().label(),
                        inputs),
                nowMs);
    }

    private static long metricLong(PlaybackTelemetry.Metric<Long> metric) {
        return metric == null || !metric.known() || metric.value() < 0
                ? -1 : metric.value();
    }

    private PlaybackAutoContext.PlaybackPhase playbackPhaseSnapshot() {
        if (player == null) return PlaybackAutoContext.PlaybackPhase.IDLE;
        return switch (player.getPlaybackState()) {
            case Player.STATE_BUFFERING -> PlaybackAutoContext.PlaybackPhase.BUFFERING;
            case Player.STATE_READY -> PlaybackAutoContext.PlaybackPhase.READY;
            case Player.STATE_ENDED -> PlaybackAutoContext.PlaybackPhase.ENDED;
            case Player.STATE_IDLE -> spec == null ? PlaybackAutoContext.PlaybackPhase.IDLE : PlaybackAutoContext.PlaybackPhase.PREPARING;
            default -> PlaybackAutoContext.PlaybackPhase.UNKNOWN;
        };
    }

    private static PlaybackAutoContext.Confidence telemetryConfidence(String value) {
        if (value == null) return PlaybackAutoContext.Confidence.UNKNOWN;
        return switch (value) {
            case "high" -> PlaybackAutoContext.Confidence.HIGH;
            case "medium" -> PlaybackAutoContext.Confidence.MEDIUM;
            case "low" -> PlaybackAutoContext.Confidence.LOW;
            default -> PlaybackAutoContext.Confidence.UNKNOWN;
        };
    }

    private void clearPlaybackAutoContext() {
        mpvForwardCacheController.endSession(playbackAutoSession);
        mpvBackCacheController.endSession(playbackAutoSession);
        mpvCacheTargetCoordinator.endSession(playbackAutoSession);
        mpvHlsVariantController.endSession(playbackAutoSession);
        mpvResourcePressureController.endSession(playbackAutoSession);
        mpvPreloadController.endSession(playbackAutoSession);
        ijkBufferController.endSession(playbackAutoSession);
        ijkDecodePressureController.endSession(playbackAutoSession);
        ijkRealtimeRecoveryController.endSession(playbackAutoSession);
        ijkRuntimeProfileController.endSession(playbackAutoSession);
        ijkFirstFrameWatchdog.endSession(playbackAutoSession);
        ijkBufferManagedReload = false;
        pendingIjkBufferDecision = null;
        pendingIjkDecodePressureDecision = null;
        pendingIjkRealtimeRecoveryDecision = null;
        mpvHlsManagedReload = false;
        mpvAutoController.endSession(playbackAutoSession);
        PlaybackSystemConditionMonitor.process().endSession(playbackAutoSession);
        PlaybackMemoryMonitor.process().endSession(playbackAutoSession);
        playbackMediaFactsCoordinator.endSession(playbackAutoSession);
        playbackAutoContextStore.clear(playbackAutoSession);
        playbackAutoSession = PlaybackAutoContext.SessionToken.none();
        playbackTrackSequence = 0;
    }

    private static PlaybackAutoContext.Kernel playbackAutoKernel(int playerType) {
        return switch (PlayerSetting.sanitizePlayer(playerType)) {
            case PlayerSetting.IJK -> PlaybackAutoContext.Kernel.IJK;
            case PlayerSetting.MPV -> PlaybackAutoContext.Kernel.MPV;
            default -> PlaybackAutoContext.Kernel.EXO;
        };
    }

    private void logPlaybackRoute() {
        if (spec == null) return;
        String traceId = playbackTrace.current();
        if (traceId.equals(lastLoggedRouteTraceId)) return;
        PlaybackRoute.Resolution resolution = spec.getPlaybackRoute();
        PlaybackTrace.log("playback-route", traceId, "%s", resolution.logSummary());
        DiagnosticControls.forTrace(traceId, "input.route", "resolved-playback-route", e -> e
                .observed("inputRoute", resolution.route().name()).observed("source", resolution.owner().name())
                .observed("reason", resolution.evidence().name()).observed("input", resolution.logSummary())
                .observed("metricScope", "resolved local route; external proxy upstream is not observed"));
        lastLoggedRouteTraceId = traceId;
    }

    private static String summarizeUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        return "scheme=" + (TextUtils.isEmpty(scheme) ? "unknown" : scheme)
                + " len=" + url.length();
    }

    private static int safeLength(String value) {
        return value == null ? 0 : value.length();
    }

    private static String stateName(int state) {
        return switch (state) {
            case Player.STATE_IDLE -> "IDLE";
            case Player.STATE_BUFFERING -> "BUFFERING";
            case Player.STATE_READY -> "READY";
            case Player.STATE_ENDED -> "ENDED";
            default -> String.valueOf(state);
        };
    }

    private void markStartupCompletion(boolean ready, Tracks tracks) {
        if (tracks == null) return;
        boolean hasVideo = tracks.containsType(C.TRACK_TYPE_VIDEO);
        boolean hasAudio = tracks.containsType(C.TRACK_TYPE_AUDIO);
        boolean videoSubmitted = engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv
                && mpv.hasSubmittedVideoFrame();
        PlaybackStartupPolicy.Completion completion = PlaybackStartupPolicy.resolve(ready, videoSubmitted, hasVideo, hasAudio);
        if (completion == PlaybackStartupPolicy.Completion.FIRST_FRAME) {
            if (playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME)) return;
            playbackTrace.mark(PlaybackTrace.Stage.FIRST_FRAME, "source=mpv-vo-submitted player=" + playerType);
            onIjkRuntimeFirstFrame(SystemClock.elapsedRealtime());
        } else if (completion == PlaybackStartupPolicy.Completion.AUDIO_PLAYABLE) {
            playbackTrace.mark(PlaybackTrace.Stage.AUDIO_PLAYABLE, "source=ready player=" + playerType);
        }
    }

    private void completeMpvDirectFirstFrame(int state) {
        if (!(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) || !mpv.hasSubmittedVideoFrame()) return;
        if (!MpvAutoOutputPolicy.canRevealDirectFrame(
                MpvPerformanceSetting.getOutputMode() == MpvPerformanceSetting.OUTPUT_AUTO,
                mpvAutoOutputEvaluated,
                state == Player.STATE_READY,
                isMpvSurfaceDirect(),
                getVideoWidth(),
                getVideoHeight())) return;
        mpvAutoOutputFrameReady = true;
        callback.onPlayerOutputReady();
        if (!playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME)) {
            playbackTrace.mark(PlaybackTrace.Stage.FIRST_FRAME,
                    "source=mpv-vo-submitted-direct player=" + playerType);
            onIjkRuntimeFirstFrame(SystemClock.elapsedRealtime());
        }
        PlaybackTrace.log("mpv-output", playbackTrace.current(),
                "auto shutter release reason=direct-playback-restart size=%dx%d evaluated=%s",
                getVideoWidth(), getVideoHeight(), mpvAutoOutputEvaluated);
    }

    private void recordBufferingState(int state) {
        if (player == null) return;
        if (state == Player.STATE_BUFFERING
                && !playbackBufferingTracker.isBuffering()
                && isMpvSeekBuffering()) {
            // A seek is a user-requested discontinuity, not a network stall. Counting it
            // would inflate the rebuffer count that the network guard and the HLS variant
            // policy read, so every scrub would look like degrading throughput.
            PlaybackTrace.log("mpv-seek",
                    playbackTrace.current(),
                    "action=seek-buffering result=excluded-from-rebuffer");
            return;
        }
        if (isExo()
                && state == Player.STATE_BUFFERING
                && !playbackBufferingTracker.isBuffering()
                && PlaybackAnalyticsListener.isSeekRecoveryActive()) {
            PlaybackTrace.log("playback-buffer", playbackTrace.current(),
                    "event=excluded phase=seek outcome=user-action");
            return;
        }
        if ((mpvHlsManagedReload || ijkBufferManagedReload)
                && state == Player.STATE_BUFFERING
                && !playbackBufferingTracker.isBuffering()) {
            String domain = mpvHlsManagedReload
                    ? "mpv-hls-variant"
                    : pendingIjkDecodePressureDecision != null
                    ? "ijk-decode"
                    : pendingIjkRealtimeRecoveryDecision == null
                    ? "ijk-buffer" : "ijk-realtime";
            PlaybackTrace.log(domain,
                    playbackTrace.current(),
                    "action=managed-reload-buffering result=excluded-from-rebuffer");
            return;
        }
        boolean startupComplete = playbackTrace.hasStage(PlaybackTrace.Stage.FIRST_FRAME) || playbackTrace.hasStage(PlaybackTrace.Stage.AUDIO_PLAYABLE);
        PlaybackBufferingTracker.Event event = playbackBufferingTracker.update(
                state == Player.STATE_BUFFERING,
                startupComplete,
                SystemClock.elapsedRealtime(),
                state,
                currentPositionSnapshot(),
                forwardBufferedSnapshot(),
                loadingSnapshot());
        if (event == null) return;
        PlaybackTrace.log("playback-buffer", playbackTrace.current(),
                "event=%s phase=%s outcome=%s duration=%dms count=%d total=%dms position=%d forward=%d state=%s loading=%s",
                event.type().label(), event.phase().label(), bufferingOutcome(event), event.durationMs(), event.rebufferCount(), event.rebufferTotalMs(),
                event.positionMs(), event.forwardBufferedMs(), stateName(event.playbackState()), event.loading());
    }

    private long currentPositionSnapshot() {
        try {
            return Math.max(0, player.getCurrentPosition());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private long forwardBufferedSnapshot() {
        try {
            return Math.max(0, player.getTotalBufferedDuration());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private boolean loadingSnapshot() {
        try {
            return player.isLoading();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String bufferingOutcome(PlaybackBufferingTracker.Event event) {
        if (event.type() == PlaybackBufferingTracker.Type.START) return "-";
        return switch (event.playbackState()) {
            case Player.STATE_READY -> "ready";
            case Player.STATE_ENDED -> "ended";
            case Player.STATE_IDLE -> "idle";
            default -> "left-buffering";
        };
    }

    private void onMpvHlsPlaybackReady(long now) {
        if (!isMpv() || !playbackAutoSession.active()) return;
        MpvHlsVariantController.Completion completion =
                mpvHlsVariantController.onPlaybackReady(
                        playbackAutoSession, now);
        MpvHlsVariantController.Snapshot snapshot =
                mpvHlsVariantController.snapshot();
        if (snapshot.pendingMode()
                == MpvHlsVariantController.PendingMode.NONE) {
            mpvHlsManagedReload = false;
        }
        if (!completion.changed()) return;
        MpvHlsVariantController.Decision action = snapshot.lastDecision();
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "reload_attempts", snapshot.reloadAttempts(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "successful_downgrades", snapshot.successfulDowngrades(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "rollback_count", snapshot.rollbackCount(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "failed_actions", snapshot.failedActions(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        if (engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) {
            MpvPlayer.AutoHlsRuntimeSnapshot runtime =
                    mpv.getAutoHlsRuntimeSnapshot();
            inputs.add(PlaybackTelemetry.DecisionInput.number(
                    "native_readbacks", runtime.observedCount(),
                    PlaybackAutoContext.ValueSource.NATIVE_RUNTIME,
                    PlaybackAutoContext.Confidence.HIGH));
        }
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_HLS_VARIANT,
                        PlaybackTelemetry.DecisionOutcome.APPLIED,
                        hlsOptionLabel(action.oldOption()),
                        hlsOptionLabel(action.targetOption()),
                        hlsOptionLabel(completion.option()),
                        completion.reason().label(),
                        "none",
                        inputs),
                now);
    }

    private boolean recoverMpvHlsVariantError() {
        if (!(engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv)
                || !playbackAutoSession.active()) return false;
        MpvHlsVariantController.Decision decision =
                mpvHlsVariantController.requestRollbackOnError(
                        playbackAutoSession);
        if (!decision.requestsApply()) {
            if (mpvHlsVariantController.snapshot().pendingMode()
                    == MpvHlsVariantController.PendingMode.ROLLBACK) {
                mpvHlsManagedReload = false;
            }
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        MpvHlsApplyResult apply = executeMpvHlsVariantDecision(
                mpv, decision, now);
        PlaybackTelemetry.DecisionOutcome outcome = apply.succeeded()
                ? PlaybackTelemetry.DecisionOutcome.REQUESTED
                : PlaybackTelemetry.DecisionOutcome.FAILED;
        List<PlaybackTelemetry.DecisionInput> inputs = new ArrayList<>();
        inputs.add(PlaybackTelemetry.DecisionInput.number(
                "resume_position_ms", decision.resumePositionMs(),
                PlaybackAutoContext.ValueSource.PLAYER_MANAGER,
                PlaybackAutoContext.Confidence.HIGH));
        inputs.add(PlaybackTelemetry.DecisionInput.text(
                "stream", decision.streamKind().label(),
                PlaybackAutoContext.ValueSource.MANIFEST,
                PlaybackAutoContext.Confidence.HIGH));
        playbackTelemetryCoordinator.publishDecision(
                playbackAutoSession,
                new PlaybackTelemetry.DecisionEvent(
                        PlaybackTelemetry.DecisionDomain.MPV_HLS_VARIANT,
                        outcome,
                        hlsOptionLabel(decision.oldOption()),
                        hlsOptionLabel(decision.targetOption()),
                        apply.succeeded()
                                ? hlsOptionLabel(decision.targetOption())
                                : hlsOptionLabel(decision.oldOption()),
                        decision.reason().label(),
                        apply.succeeded() ? "none" : "rollback-start-failed",
                        inputs),
                now);
        if (!apply.succeeded()) mpvHlsManagedReload = false;
        return apply.succeeded();
    }

    private static String trackSummary(Tracks tracks) {
        return "video=" + tracks.containsType(C.TRACK_TYPE_VIDEO) +
                " audio=" + tracks.containsType(C.TRACK_TYPE_AUDIO) +
                " text=" + tracks.containsType(C.TRACK_TYPE_TEXT) +
                " groups=" + tracks.getGroups().size();
    }

    private static String causeChain(Throwable error) {
        if (error == null) return "null";
        StringBuilder builder = new StringBuilder();
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 8) {
            if (builder.length() > 0) builder.append(" <- ");
            builder.append(current.getClass().getName());
            current = current.getCause();
        }
        return builder.toString();
    }

    public interface Callback {

        void onPrepare();

        void onTracksChanged();

        void onTitlesChanged();

        default boolean onSourceHttpError(int statusCode, String msg) {
            return false;
        }

        void onError(String msg);

        void onReload(String msg);

        /**
         * 片尾取不到尾部数据，已按「播完」处理：宿主应该走片尾推进，不要当播放错误弹提示。
         */
        default void onPlaybackTailError(long position, long duration, int code) {
        }

        default void onPlayerRenderRequired() {
        }

        default void onPlayerOutputPending() {
        }

        default void onPlayerOutputReady() {
        }

        default void onExoFirstFrame() {
        }

        /**
         * 用户选中了一个外挂字幕。宿主负责写进自己的 History——PlayerManager
         * 不持有 History 引用，也不该持有。
         */
        default void onSubtitleSelected(Sub sub) {
        }

        default void onTimeshiftChanged() {
        }

        void onPlayerRebuild(Player newPlayer, boolean resetVideoSurface);
    }

    private final Player.Listener listener = new Player.Listener() {

        @Override
        public void onCues(@NonNull CueGroup group) {
            TranslationSession session = translationSession;
            if (session != null && session.live && !session.secondary && isExo()) {
                session.accept(ExoSubtitleSession.extractPlainText(group.cues));
            }
        }

        @Override
        public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
            timeshift.onPlaybackPlayStateChanged(playWhenReady, player != null && player.isPlaying());
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            timeshift.onPlaybackPlayStateChanged(player != null && player.getPlayWhenReady(), isPlaying);
            liveDanmakuPlaybackActive = isPlaying;
            if (!isPlaying) discardLiveDanmakuPending();
            if (isPlaying) scheduleNetworkProtection(0);
            else if (player.getPlaybackState() == Player.STATE_READY && !player.getPlayWhenReady()) {
                invalidatePlaybackProfileAssessments(
                        PlaybackProfileAbCoordinator.InvalidationReason.PAUSED);
                resetNetworkProtectionSession("paused");
            } else if (player.getPlaybackState() != Player.STATE_BUFFERING) {
                App.removeCallbacks(networkProtectionRunnable);
                networkProtectionController.disrupt(networkProtectionSpeed);
                networkProtectionTrend.reset();
                networkProtectionState = networkProtectionController.getState();
                networkProtectionTier = networkProtectionController.getTier();
            } else {
                // A rebuffer is exactly the evidence the guard needs after playback resumes.
                // Keep the current protection speed, controller history, and forward-buffer
                // trend instead of forcing another warm-up window on every stall.
                App.removeCallbacks(networkProtectionRunnable);
                networkProtectionReason = "buffering-hold";
            }
            publishPlaybackTelemetry();
            scheduleMpvVideoOutputCheck();
        }

        @Override
        public void onPlaybackStateChanged(int state) {
            if (state != Player.STATE_IDLE) App.removeCallbacks(runnable);
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "state=%s spec=%s", stateName(state), debugSpec());
            publishPlaybackAutoContext(state != Player.STATE_IDLE);
            // 片尾交付标记按条目生命周期重算：READY 是这一路真的在播（新条目/换源/重试），
            // IDLE 是这一路结束。留着旧标记会让换集后的片尾误报被静默丢掉。
            if (state == Player.STATE_READY || state == Player.STATE_IDLE) tailEndedDelivered = false;
            if (state == Player.STATE_READY) {
                // 起播成功。环境不再靠锁独占（进详情时搜索已经停掉），这里不需要放手动作。
                confirmEffectiveKernel();
                rememberDuration();
                cancelBufferingStallWatchdog();
                completeMpvDirectFirstFrame(state);
                manualPlayerSwitchPending = false;
                long nowReady = SystemClock.elapsedRealtime();
                ijkRuntimeProfileController.onPrepared(playbackAutoSession, nowReady);
                ijkFirstFrameWatchdog.onPrepared(playbackAutoSession, nowReady);
                onMpvHlsPlaybackReady(SystemClock.elapsedRealtime());
                if (isIjk()) {
                    completeIjkBufferManagedReload(
                            true, "ready", SystemClock.elapsedRealtime(), true);
                }
                playbackTrace.mark(PlaybackTrace.Stage.READY, "player=" + playerType);
                markStartupCompletion(true, getCurrentTracks());
                hardDecodeSwitchRetryArmed = false;
                clearLutWarmupRecovery();
                applyLutForCurrentItem();
                scheduleNetworkProtection(0);
            } else if (state == Player.STATE_BUFFERING) {
                armBufferingStallWatchdog();
                App.removeCallbacks(networkProtectionRunnable);
                // Do not reset/disrupt the network guard here. BUFFERING is transient and
                // clearing its trend makes repeated stalls permanently outrun the 10 s
                // confirmation window. READY schedules an immediate evaluation using the
                // retained pre-stall trend plus the newly recorded rebuffer count.
                networkProtectionReason = "buffering-hold";
            } else {
                cancelBufferingStallWatchdog();
                resetNetworkProtectionSession(state == Player.STATE_ENDED ? "ended" : "inactive");
            }
            recordBufferingState(state);
            publishPlaybackTelemetry();
            if (state == Player.STATE_ENDED) {
                App.removeCallbacks(playbackTelemetryRunnable);
                finishPlaybackProfileAbSession(
                        "ended", SystemClock.elapsedRealtime());
            } else {
                schedulePlaybackTelemetry();
            }
            scheduleMpvVideoOutputCheck();
        }

        @Override
        public void onTimelineChanged(@NonNull Timeline timeline, int reason) {
            if (!timeline.isEmpty()) rememberDuration();
            if (isExo()) scheduleNetworkProtection(0);
            if (!(engine instanceof IjkPlayerEngine)) return;
            int index = player == null ? C.INDEX_UNSET : player.getCurrentMediaItemIndex();
            if (timeline.isEmpty() || index < 0 || index >= timeline.getWindowCount()) return;
            Timeline.Window window = timeline.getWindow(index, new Timeline.Window());
            if (window.manifest == null) return;
            IjkTimelinePublicationKey key = new IjkTimelinePublicationKey(
                    window.manifest,
                    window.liveConfiguration,
                    window.isDynamic);
            if (key.equals(lastIjkTimelinePublicationKey)) return;
            lastIjkTimelinePublicationKey = key;
            publishPlaybackAutoContext(false);
            evaluateIjkBuffer(IjkBufferController.Trigger.MANIFEST,
                    SystemClock.elapsedRealtime());
        }

        @Override
        public void onPositionDiscontinuity(@NonNull Player.PositionInfo oldPosition, @NonNull Player.PositionInfo newPosition, int reason) {
            if (reason != Player.DISCONTINUITY_REASON_SEEK) {
                mediaSession.reset(Math.max(0L, newPosition.positionMs),
                        PlaybackMediaSignalHub.ResetReason.SOURCE_CHANGED);
            }
            if (oldPosition.mediaItem == newPosition.mediaItem && reason == Player.DISCONTINUITY_REASON_SEEK)
                nextEpisodeSeekPending = true;
            rtspLiveLagController.onPositionDiscontinuity(playbackAutoSession);
            ijkRealtimeRecoveryController.onPositionDiscontinuity(
                    playbackAutoSession);
            ijkDecodePressureController.onPositionDiscontinuity(
                    playbackAutoSession);
            resetNetworkProtectionSession("discontinuity-" + reason);
            scheduleNetworkProtection(ExoNetworkGuardController.OBSERVE_INTERVAL_MS);
            if (isMpv()) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    mpvPreloadController.disrupt(playbackAutoSession);
                }
                MpvBackCachePolicy.SeekObservation seek = MpvBackCachePolicy.observeSeek(
                        reason == Player.DISCONTINUITY_REASON_SEEK,
                        oldPosition.mediaItemIndex == newPosition.mediaItemIndex,
                        oldPosition.positionMs,
                        newPosition.positionMs);
                evaluateMpvCaches(
                        null,
                        MpvBackCacheController.Trigger.SEEK,
                        seek,
                        SystemClock.elapsedRealtime());
            }
        }

        @Override
        public void onVideoSizeChanged(@NonNull VideoSize size) {
            publishPlaybackAutoContext(true);
            publishPlaybackTelemetry();
            applyLutForCurrentItem();
            scheduleMpvAutoOutputEvaluation();
        }

        @Override
        public void onTracksChanged(@NonNull Tracks tracks) {
            if (playbackTrackSequence < Long.MAX_VALUE) playbackTrackSequence++;
            rememberDuration();
            publishPlaybackAutoContext(false);
            if (isExo()) scheduleNetworkProtection(0);
            if (!tracks.isEmpty() && !initTrack) {
                playbackTrace.mark(PlaybackTrace.Stage.TRACKS, trackSummary(tracks));
                List<Track> savedTracks = Track.find(getKey());
                if (skipPersistedTextTrackRestore) {
                    skipPersistedTextTrackRestore = false;
                    savedTracks = filterOutTextTracks(savedTracks);
                }
                restoreTrackSelection(savedTracks);
                if (pendingSecondarySubtitle != null && engine.supportsSecondarySubtitle()) {
                    Track secondary = pendingSecondarySubtitle;
                    pendingSecondarySubtitle = null;
                    engine.setSecondarySubtitleTrack(secondary);
                }
                if (engine instanceof com.fongmi.android.tv.player.engine.MpvPlayerEngine mpv) {
                    mpv.completeInitialSubtitleTrackRestore();
                }
                callback.onTracksChanged();
                initTrack = true;
            }
            // 放在 initTrack 守卫之外：显式选轨会再次触发本回调，而那时 initTrack 已是
            // true。留在守卫内会让「选轨已下发」永远等不到复核，最终只能靠超时兜底。
            if (pendingSubtitleApply != null) resolvePendingSubtitleApply();
            markStartupCompletion(player != null && player.getPlaybackState() == Player.STATE_READY, tracks);
            publishPlaybackTelemetry();
            applyLutForCurrentItem();
            scheduleMpvAutoOutputEvaluation();
            maybeFallbackToSoftDecode(tracks);
        }

        @Override
        public void onRenderedFirstFrame() {
            App.removeCallbacks(mpvVideoOutputRunnable);
            // 唯一可信的首帧证据：引擎自己回报，且已被上面的换片源/换内核归零过。
            // 再加一道轨道校验：连视频轨道都还没发布就来的「首帧」不是画面（纯音频/hls 目录帧）。
            boolean hasVideoTrack = player.getCurrentTracks().containsType(C.TRACK_TYPE_VIDEO);
            if (SpiderDebug.isEnabled()) SpiderDebug.log("decode-path",
                    "step=first-frame player=%s videoTrack=%b duration=%d", playerType, hasVideoTrack, player.getDuration());
            renderedFirstFrameForCurrentItem = hasVideoTrack;
            if (hasVideoTrack) lastRenderedFirstFrameAtMs = SystemClock.elapsedRealtime();
            // A rendered video frame proves that the media and video decoder are
            // working even if a slow audio track keeps Exo in BUFFERING briefly.
            // Do not let the generic startup timer turn that valid playback into
            // a false connection-timeout error.
            if (isExo()) App.removeCallbacks(runnable);
            playbackTrace.mark(PlaybackTrace.Stage.FIRST_FRAME,
                    "source=" + (isMpv() ? "mpv-vo-submitted" : "media3") + " player=" + playerType);
            if (isMpv()) {
                mpvAutoOutputFrameReady = true;
                callback.onPlayerOutputReady();
            }
            publishPlaybackAutoContext(true);
            onIjkRuntimeFirstFrame(SystemClock.elapsedRealtime());
            ijkFirstFrameWatchdog.onFirstFrame(playbackAutoSession);
            publishPlaybackTelemetry();
            if (isExo()) {
                if (SpiderDebug.isEnabled()) {
                    Format summary = getVideoFormat();
                    SpiderDebug.log("decode-path",
                            "step=done action=first-frame decode=%s size=%s constraintMode=%s startup=%s",
                            engine.getDecode() == PlayerEngine.SOFT ? "software" : "hardware",
                            summary == null ? "unknown" : summary.width + "x" + summary.height + "@" + summary.frameRate,
                            ExoUtil.describeConstraintMode(ExoUtil.getSessionConstraintMode()),
                            playbackTrace.startupSummary());
                }
                callback.onExoFirstFrame();
            }
        }

        @Override
        public void onMediaEditionsChanged(@NonNull List<MediaEdition> editions) {
            callback.onTitlesChanged();
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException e) {
            if (deliverTailErrorAsEnded(e)) return;
            App.removeCallbacks(mpvVideoOutputRunnable);
            if (recoverMpvDecoderInitialization(e)) return;
            App.removeCallbacks(runnable);
            App.removeCallbacks(networkProtectionRunnable);
            if (handleExoDecoderResourcesReclaimed(e)) return;
            completeIjkBufferManagedReload(
                    false, "playback-error",
                    SystemClock.elapsedRealtime(), true);
            rtspLiveLagController.onPlaybackError(playbackAutoSession);
            ijkRealtimeRecoveryController.onPlaybackError(
                    playbackAutoSession);
            ijkDecodePressureController.onPlaybackError(
                    playbackAutoSession);
            // Publish the failing runtime snapshot without letting the periodic
            // HLS timeout path start a rollback before this concrete error is
            // classified. A downgrade error gets exactly one rollback attempt;
            // an error from that rollback continues through the normal handler.
            publishPlaybackTelemetry(
                    PlaybackAutoContext.PlaybackPhase.ERROR, false);
            if (recoverMpvHlsVariantError()) return;
            if (retryMpvDv7P81Failure(e)) return;
            if (retryMpvSoftwareDecode(e)) return;
            if (retryMpvSurfaceDirectFailure(e)) return;
            if (retryMpvVulkanBackendFailure(e)) return;
            if (retryMpvVulkanOutputFailure(e)) return;
            if (engine.claimVodQueueRefusal(e)) {
                callback.onReload(RELOAD_VOD_QUEUE_REFUSED);
                return;
            }
            MediaItem currentVod = player == null ? null : player.getCurrentMediaItem();
            if (spec != null && currentVod != null
                    && com.fongmi.android.tv.api.SiteApi.isPreparedTransportRefusalFor(e, currentVod.mediaId)
                    && (com.fongmi.android.tv.api.SiteApi.claimPreparedTransportRefusal(spec.getParseResult(), e)
                        || engine instanceof ExoPlayerEngine exo && exo.claimLocalProxyPlaybackRefusal(e, currentVod.mediaId))) {
                callback.onReload(RELOAD_PREPARED_REFUSED);
                return;
            }
            if (engine instanceof ExoPlayerEngine exo && exo.claimOffsetPreloadRefusal(e)) {
                SpiderDebug.log("exo-next-episode", "actor=offset-preload phase=playback_error_recovering code=%d", e.errorCode);
                callback.onReload(RELOAD_PREPARED_REFUSED);
                return;
            }
            PlaybackErrorClassifier.Failure failure = PlaybackErrorClassifier.classify(e, getEffectivePlaybackRoute());
            PlayerEngine.ErrorAction action = engine.handleError(e);
            int statusCode = httpStatus(e);
            String errorMessage = engine.getErrorMessage(e);
            PlaybackTrace.log("playback-error", playbackTrace.current(), "%s action=%s player=%d decode=%d", failure.logSummary(), action, playerType, engine.getDecode());
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "error code=%d http=%d errorType=%s message=%s action=%s retry=%d spec=%s causeTypes=%s", e.errorCode, statusCode, e.getClass().getSimpleName(), e.getMessage(), action, retry, debugSpec(), causeChain(e));
            if (SpiderDebug.isEnabled() && spec != null && spec.getDrm() != null) {
                com.fongmi.android.tv.bean.Drm drm = spec.getDrm();
                SpiderDebug.log("player", "error drm type=%s scheme=%s forceKey=%s keyLen=%d code=%d message=%s", drm.getType(), drm.getUUID(), drm.isForceKey(), drm.getKey() == null ? 0 : drm.getKey().length(), e.errorCode, e.getMessage());
            }
            LocalProxyDebug.dumpIfLocalFailure(spec == null ? null : spec.getUrl(), e);
            if (statusCode > 0 && callback.onSourceHttpError(statusCode, errorMessage)) return;
            if (retryLutFailure(e)) return;
            if (retryLutWarmupByRefresh(action, e)) return;
            if (retryMpvGpuCopyFailure(e)) return;
            boolean decoderRuntimeObserved = action == PlayerEngine.ErrorAction.DECODE
                    && engine instanceof ExoPlayerEngine exo
                    && exo.observeDecoderRuntimeFailure(e);
            if (action == PlayerEngine.ErrorAction.DECODE && retryExoTunnelingFailure(e)) return;
            if (decoderRuntimeObserved && retryExoDecoderRuntimeFailure(e)) return;
            if (action == PlayerEngine.ErrorAction.DECODE && retryHardDecodeSwitch(e)) return;
            if (action == PlayerEngine.ErrorAction.FATAL && retryLocalProxy(e)) return;
            if (retryTransientSourceFailure(e, failure)) return;
            if (shouldStopOnManualSwitchFailure(manualPlayerSwitchPending, action)) {
                finishPlaybackProfileAbSession(
                        "manual-switch-error", SystemClock.elapsedRealtime());
                callback.onError(errorMessage);
                return;
            }
            if (retryIjkRuntimeProfileFallback(e, failure, action)) return;
            if (action == PlayerEngine.ErrorAction.RELOAD) {
                finishPlaybackProfileAbSession(
                        "player-error", SystemClock.elapsedRealtime());
                callback.onReload(getPlaybackErrorMessage(failure));
                return;
            }
            if (action == PlayerEngine.ErrorAction.RECOVERED) {
                if (spec != null) setDanmakus(spec.getDanmakus());
                return;
            }
            if (fallbackPlayback(e)) return;
            finishPlaybackProfileAbSession(
                    "player-error", SystemClock.elapsedRealtime());
            callback.onError(getPlaybackErrorMessage(failure));
        }
    };

    private void armBufferingStallWatchdog() {
        if (player == null || spec == null) return;
        long position = Math.max(0, player.getCurrentPosition());
        long buffered = nativeBufferedPosition();
        bufferingStallWatchdog.arm(SystemClock.elapsedRealtime(), position, buffered);
        PlaybackTrace.log("buffering-stall", playbackTrace.current(),
                "action=arm player=%d decode=%d position=%d buffered=%d loading=%s",
                playerType, engine == null ? -1 : engine.getDecode(), position, buffered, player.isLoading());
        App.post(bufferingStallRunnable, BUFFERING_STALL_POLL_INTERVAL_MS);
    }

    private void cancelBufferingStallWatchdog() {
        bufferingStallWatchdog.reset();
        App.removeCallbacks(bufferingStallRunnable);
    }

    private long nativeBufferedPosition() {
        return player == null ? 0 : Math.max(0, player.getBufferedPosition());
    }

    private void checkBufferingStall() {
        if (player == null || spec == null) {
            cancelBufferingStallWatchdog();
            return;
        }
        int state = player.getPlaybackState();
        if (state == Player.STATE_READY || state == Player.STATE_ENDED || state == Player.STATE_IDLE) {
            cancelBufferingStallWatchdog();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!player.getPlayWhenReady()) {
            bufferingStallWatchdog.arm(now,
                    Math.max(0, player.getCurrentPosition()), nativeBufferedPosition());
            App.post(bufferingStallRunnable, BUFFERING_STALL_POLL_INTERVAL_MS);
            return;
        }
        long position = Math.max(0, player.getCurrentPosition());
        long buffered = nativeBufferedPosition();
        bufferingStallWatchdog.observe(now, position, buffered);
        if (bufferingStallWatchdog.shouldTimeout(now, position, buffered, player.isLoading())) {
            onBufferingStall(position, buffered);
            return;
        }
        App.post(bufferingStallRunnable, BUFFERING_STALL_POLL_INTERVAL_MS);
    }

    private void onBufferingStall(long positionMs, long bufferedPositionMs) {
        // Read the measured stall *before* disarming: cancelBufferingStallWatchdog() resets the
        // watchdog, and stalledDurationMs() reports -1 once disarmed — the log would then always
        // claim stalledMs=-1 instead of the duration that actually tripped the timeout.
        long stalledMs = bufferingStallWatchdog.stalledDurationMs(SystemClock.elapsedRealtime());
        cancelBufferingStallWatchdog();
        boolean loading = player != null && player.isLoading();
        PlaybackTrace.log("buffering-stall", playbackTrace.current(),
                "action=timeout stalledMs=%d loading=%s position=%d buffered=%d player=%d decode=%d",
                stalledMs, loading, positionMs, bufferedPositionMs, playerType,
                engine == null ? -1 : engine.getDecode());
        PlaybackException e = new PlaybackException(
                ResUtil.getString(R.string.error_play_timeout), null, PlaybackException.ERROR_CODE_TIMEOUT);
        if (fallbackPlayback(e)) return;
        finishPlaybackProfileAbSession("buffering-stall", SystemClock.elapsedRealtime());
        callback.onError(ResUtil.getString(R.string.error_play_timeout));
    }

    private void onPlaybackTimeout() {
        cancelBufferingStallWatchdog();
        completeIjkBufferManagedReload(
                false, "timeout", SystemClock.elapsedRealtime(), true);
        PlaybackException e = new PlaybackException(ResUtil.getString(R.string.error_play_timeout), null, PlaybackException.ERROR_CODE_TIMEOUT);
        if (retryLutWarmupByRefresh("timeout")) return;
        if (retryMpvDv7P81FirstFrameTimeout()) return;
        if (retryMpvVulkanBackendTimeout()) return;
        if (retryMpvVulkanToOpenGl("vulkan-first-frame-timeout", false, true)) return;
        if (retryExoDv7FirstFrameTimeout()) return;
        if (manualPlayerSwitchPending) {
            finishPlaybackProfileAbSession(
                    "manual-switch-timeout", SystemClock.elapsedRealtime());
            callback.onError(ResUtil.getString(R.string.error_play_timeout));
            return;
        }
        // A standard offload output that accepted payload but never consumed it is only
        // recoverable by changing the output mode. Switching decode mode or kernel cannot help and
        // would cost a second timeout, so this must run before the generic fallback.
        if (PlayerSetting.getFailureFallback() != PlayerSetting.FALLBACK_DISABLED
                && engine instanceof ExoPlayerEngine exo
                && exo.recoverStalledOffloadOutputWithPcm()) {
            // The engine restarts the item internally, bypassing setMediaItem, so re-arm the
            // startup guard that path would otherwise have armed on its own.
            App.post(runnable, Constant.TIMEOUT_PLAY);
            return;
        }
        if (fallbackPlayback(e)) return;
        finishPlaybackProfileAbSession(
                "timeout", SystemClock.elapsedRealtime());
        callback.onError(ResUtil.getString(R.string.error_play_timeout));
    }

    private record IjkTimelinePublicationKey(
            Object manifest,
            MediaItem.LiveConfiguration liveConfiguration,
            boolean dynamic) {
    }

    private record ExoDecoderResourceRecovery(
            PlaySpec target,
            long positionMs,
            float speed,
            boolean repeat,
            boolean playWhenReady,
            long textOffsetMs,
            long audioOffsetMs) {
    }

    private PlaybackRoute.Resolution getEffectivePlaybackRoute() {
        PlaybackRoute.Resolution route = engine == null ? null : engine.getEffectivePlaybackRoute();
        if (route != null && route.route() != PlaybackRoute.OTHER) return route;
        return spec == null ? PlaybackRoute.resolve(null) : spec.getPlaybackRoute();
    }

    private String getPlaybackErrorMessage(PlaybackErrorClassifier.Failure failure) {
        return switch (failure.stage()) {
            case LOCAL_ENDPOINT -> switch (failure.route().owner()) {
                case APP_MAIN_SERVER, APP_HLS_PROXY -> ResUtil.getString(R.string.error_play_stage_app_local);
                default -> ResUtil.getString(R.string.error_play_stage_external_local);
            };
            case NETWORK_IO -> PlaybackRouteCapabilities.resolve(failure.route()).externalUpstreamOpaque()
                    ? ResUtil.getString(R.string.error_play_stage_external_supply)
                    : ResUtil.getString(R.string.error_play_stage_network);
            case MEDIA_PARSING -> ResUtil.getString(R.string.error_play_stage_media);
            case DECODER -> ResUtil.getString(R.string.error_play_stage_decoder);
            case OUTPUT -> isAudioOutputFailure(failure)
                    ? ResUtil.getString(R.string.error_play_stage_audio_output)
                    : isVideoOutputFailure(failure)
                    ? ResUtil.getString(R.string.error_play_stage_video_output)
                    : ResUtil.getString(R.string.error_play_stage_output);
            case DRM -> ResUtil.getString(R.string.error_play_stage_drm);
            case UNKNOWN -> ResUtil.getString(R.string.error_play_stage_unknown);
        };
    }

    private boolean isAudioOutputFailure(PlaybackErrorClassifier.Failure failure) {
        return hasErrorCode(failure, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED)
                || hasErrorCode(failure, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED)
                || hasErrorCode(failure, PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED)
                || hasErrorCode(failure, PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED);
    }

    private boolean isVideoOutputFailure(PlaybackErrorClassifier.Failure failure) {
        return hasErrorCode(failure, PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED)
                || hasErrorCode(failure, PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED)
                || "mpv-video-output-marker".equals(failure.evidence());
    }

    private boolean hasErrorCode(
            PlaybackErrorClassifier.Failure failure, int errorCode) {
        return PlaybackException.getErrorCodeName(errorCode).equals(failure.errorCode());
    }

    private boolean handleExoDecoderResourcesReclaimed(
            PlaybackException error) {
        if (error.errorCode
                != PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED) {
            return false;
        }
        if (pendingExoDecoderResourceRecovery != null
                || exoDecoderResourceRecoveryInProgress) {
            PlaybackTrace.log(
                    "exo-decoder-resource",
                    playbackTrace.current(),
                    "action=suppress-duplicate pending=%s inProgress=%s",
                    pendingExoDecoderResourceRecovery != null,
                    exoDecoderResourceRecoveryInProgress);
            return true;
        }
        ExoDecoderResourceRecovery recovery =
                captureExoDecoderResourceRecovery();
        ExoDecoderResourceRecoveryLimiter.Action action =
                exoDecoderResourceRecoveryLimiter.request(
                        error.errorCode,
                        engine instanceof ExoPlayerEngine,
                        engine != null && player != null,
                        recovery != null,
                        playbackForeground);
        if (action
                == ExoDecoderResourceRecoveryLimiter.Action.DEFER_UNTIL_FOREGROUND) {
            hardDecodeSwitchRetryArmed = false;
            pendingExoDecoderResourceRecovery = recovery;
            App.removeCallbacks(playbackTelemetryRunnable);
            resetNetworkProtectionSession("exo-resource-reclaimed-deferred");
            PlaybackTrace.log(
                    "exo-decoder-resource",
                    playbackTrace.current(),
                    "action=defer position=%d play=%s",
                    recovery.positionMs(),
                    recovery.playWhenReady());
            return true;
        }
        if (action
                != ExoDecoderResourceRecoveryLimiter.Action.RECOVER_NOW) {
            PlaybackTrace.log(
                    "exo-decoder-resource",
                    playbackTrace.current(),
                    "action=pass-through reason=%s",
                    action);
            return false;
        }
        hardDecodeSwitchRetryArmed = false;
        scheduleExoDecoderResourceRecovery(recovery, "foreground-error");
        return true;
    }

    @Nullable
    private ExoDecoderResourceRecovery captureExoDecoderResourceRecovery() {
        if (!(engine instanceof ExoPlayerEngine)
                || player == null
                || spec == null
                || spec.getUrl() == null) {
            return null;
        }
        return new ExoDecoderResourceRecovery(
                spec,
                Math.max(0, getPosition()),
                getSpeed(),
                isRepeatOne(),
                player.getPlayWhenReady(),
                getTextOffsetMs(),
                getAudioOffsetMs());
    }

    private void scheduleExoDecoderResourceRecovery(
            ExoDecoderResourceRecovery recovery,
            String reason) {
        if (recovery == null) return;
        if (!playbackForeground) {
            pendingExoDecoderResourceRecovery = recovery;
            PlaybackTrace.log(
                    "exo-decoder-resource",
                    playbackTrace.current(),
                    "action=defer-before-rebuild reason=%s",
                    reason);
            return;
        }
        if (!(engine instanceof ExoPlayerEngine exo)
                || player == null
                || spec != recovery.target()) {
            return;
        }
        exoDecoderResourceRecoveryInProgress = true;
        int seq = ++prepareSeq;
        App.removeCallbacks(runnable);
        App.removeCallbacks(networkProtectionRunnable);
        App.removeCallbacks(playbackTelemetryRunnable);
        resetNetworkProtectionSession("exo-resource-reclaimed");
        rebuildPlayer(true);
        this.playWhenReady = recovery.playWhenReady();
        initTrack = false;
        PlaybackTrace.log(
                "exo-decoder-resource",
                playbackTrace.current(),
                "action=rebuild delay=%d position=%d play=%s reason=%s",
                EXO_DECODER_RESOURCE_RECOVERY_DELAY_MS,
                recovery.positionMs(),
                recovery.playWhenReady(),
                reason);
        App.post(() -> {
            if (seq != prepareSeq
                    || spec != recovery.target()
                    || engine != exo
                    || player == null) {
                exoDecoderResourceRecoveryInProgress = false;
                return;
            }
            if (!playbackForeground) {
                pendingExoDecoderResourceRecovery = recovery;
                exoDecoderResourceRecoveryInProgress = false;
                PlaybackTrace.log(
                        "exo-decoder-resource",
                        playbackTrace.current(),
                        "action=defer-before-prepare");
                return;
            }
            try {
                setDanmakus(recovery.target().getDanmakus());
                waitingLutBeforePlay = false;
                applySubtitleStyle();
                startWithProxy(
                        recovery.target(),
                        recovery.positionMs(),
                        recovery.playWhenReady());
                setSpeed(recovery.speed());
                setRepeatOne(recovery.repeat());
                setTextOffsetMs(recovery.textOffsetMs());
                setAudioOffsetMs(recovery.audioOffsetMs());
                App.post(runnable, Constant.TIMEOUT_PLAY);
                callback.onPrepare();
                PlaybackTrace.log(
                        "exo-decoder-resource",
                        playbackTrace.current(),
                        "action=prepare position=%d play=%s",
                        recovery.positionMs(),
                        recovery.playWhenReady());
            } finally {
                exoDecoderResourceRecoveryInProgress = false;
            }
        }, EXO_DECODER_RESOURCE_RECOVERY_DELAY_MS);
    }

    private void clearExoDecoderResourceRecovery(boolean resetBudget) {
        pendingExoDecoderResourceRecovery = null;
        exoDecoderResourceRecoveryInProgress = false;
        if (resetBudget) exoDecoderResourceRecoveryLimiter.reset();
    }

    private void rebuildHardDecodeRetryEngine() {
        stopSubtitleTranslation();
        if (engine instanceof ExoPlayerEngine) {
            player = engine.rebuild(listener);
        } else {
            engine.release();
            engine = buildEngine(playerType, PlayerEngine.HARD);
            player = engine.getPlayer();
        }
    }

    private boolean retryHardDecodeSwitch(PlaybackException e) {
        if (!hardDecodeSwitchRetryArmed || engine == null || player == null || spec == null || !engine.isHard()) return false;
        if (e.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && e.errorCode != PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED && e.errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED) return false;
        hardDecodeSwitchRetryArmed = false;
        // 第二次硬解不再带本应用自设的尺寸/帧率/码率上限：若首次失败源于约束参数，
        // 这一支会成功；若仍失败，说明是平台解码器本身不接受该格式，日志可据此判死。
        ExoUtil.setSessionConstraintMode(ExoUtil.CONSTRAINT_OFF);
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("decode-path",
                    "step=2 action=retry-hard-constraint-off position=%d errorCode=%d cause=%s",
                    Math.max(0, getPosition()), e.errorCode, causeChain(e));
        }
        int seq = ++prepareSeq;
        PlaySpec target = spec;
        long position = Math.max(0, getPosition());
        logSwitchCause("decode", "hard-decode-switch-retry", playerType, playerType,
                engine.getDecode(), PlayerEngine.HARD, false, position);
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        App.removeCallbacks(runnable);
        resetLutRuntimeState("hard_decode_switch_retry", true);
        rebuildHardDecodeRetryEngine();
        restoreIjkStagedBufferConfig();
        callback.onPlayerRebuild(player, true);
        this.playWhenReady = wasPlayWhenReady;
        initTrack = false;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "hard decode switch retry delay=%d position=%d errorType=%s", HARD_DECODE_SWITCH_RETRY_DELAY_MS, position, e.getClass().getSimpleName());
        App.post(() -> {
            if (seq != prepareSeq || spec != target || engine == null || player == null || !engine.isHard()) return;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "hard decode switch retry start position=%d", position);
            setDanmakus(target.getDanmakus());
            initTrack = false;
            waitingLutBeforePlay = false;
            applySubtitleStyle();
            startWithProxy(target, position, wasPlayWhenReady);
            scheduleMpvAutoOutputEvaluation();
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
            App.post(runnable, Constant.TIMEOUT_PLAY);
            callback.onPrepare();
        }, HARD_DECODE_SWITCH_RETRY_DELAY_MS);
        return true;
    }

    private boolean retryExoTunnelingFailure(PlaybackException e) {
        if (!(engine instanceof ExoPlayerEngine exo) || player == null || spec == null) return false;
        if (e.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && e.errorCode != PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED && e.errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED) return false;
        if (!exo.disableTunnelingForSession()) return false;
        int seq = ++prepareSeq;
        PlaySpec target = spec;
        long position = Math.max(0, getPosition());
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        App.removeCallbacks(runnable);
        rebuildPlayer(true);
        this.playWhenReady = wasPlayWhenReady;
        initTrack = false;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("exo-tunnel", "fallback scheduled delay=%d position=%d errorType=%s", EXO_TUNNELING_RETRY_DELAY_MS, position, e.getClass().getSimpleName());
        App.post(() -> {
            if (seq != prepareSeq || spec != target || engine != exo || player == null) return;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("exo-tunnel", "fallback start position=%d", position);
            setDanmakus(target.getDanmakus());
            waitingLutBeforePlay = false;
            applySubtitleStyle();
            startWithProxy(target, position, wasPlayWhenReady);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
            App.post(runnable, Constant.TIMEOUT_PLAY);
            callback.onPrepare();
        }, EXO_TUNNELING_RETRY_DELAY_MS);
        return true;
    }

    private boolean retryExoDecoderRuntimeFailure(PlaybackException e) {
        if (!(engine instanceof ExoPlayerEngine exo)
                || player == null
                || spec == null) {
            return false;
        }
        boolean dolbyVisionFallback =
                exo.isDolbyVisionP81RuntimeFailurePending();
        if (!dolbyVisionFallback
                && !experimentAllowed(
                PlaybackExperimentPolicy.Action.EXO_DECODER_RUNTIME_REBUILD)) {
            return false;
        }
        if (!exo.prepareDecoderRuntimeFallback()) {
            return false;
        }
        hardDecodeSwitchRetryArmed = false;
        int seq = ++prepareSeq;
        PlaySpec target = spec;
        long position = Math.max(0, getPosition());
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        App.removeCallbacks(runnable);
        rebuildPlayer(true);
        this.playWhenReady = wasPlayWhenReady;
        initTrack = false;
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log(
                    "exo-decoder-profile",
                    "action=retry-scheduled delay=%d position=%d errorType=%s",
                    EXO_DECODER_RUNTIME_RETRY_DELAY_MS,
                    position,
                    e.getClass().getSimpleName());
        }
        App.post(() -> {
            if (seq != prepareSeq || spec != target || engine != exo || player == null) return;
            if (SpiderDebug.isEnabled()) {
                SpiderDebug.log(
                        "exo-decoder-profile",
                        "action=retry-start position=%d",
                        position);
            }
            setDanmakus(target.getDanmakus());
            waitingLutBeforePlay = false;
            applySubtitleStyle();
            startWithProxy(target, position, wasPlayWhenReady);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
            App.post(runnable, Constant.TIMEOUT_PLAY);
            callback.onPrepare();
        }, EXO_DECODER_RUNTIME_RETRY_DELAY_MS);
        return true;
    }

    private boolean retryExoDv7FirstFrameTimeout() {
        if (!(engine instanceof ExoPlayerEngine exo)
                || player == null
                || spec == null
                || !exo.prepareDv7Hdr10FallbackForFirstFrameTimeout()) {
            return false;
        }
        int seq = ++prepareSeq;
        PlaySpec target = spec;
        long position = Math.max(0, player.getCurrentPosition());
        float speed = getSpeed();
        boolean repeat = isRepeatOne();
        boolean wasPlayWhenReady = player.getPlayWhenReady();
        App.removeCallbacks(runnable);
        rebuildPlayer(true);
        this.playWhenReady = wasPlayWhenReady;
        initTrack = false;
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log(
                    "exo-dv",
                    "action=first-frame-timeout-fallback-scheduled delay=%d position=%d",
                    EXO_DV7_FIRST_FRAME_FALLBACK_DELAY_MS,
                    position);
        }
        App.post(() -> {
            if (seq != prepareSeq || spec != target || engine != exo || player == null) return;
            setDanmakus(target.getDanmakus());
            waitingLutBeforePlay = false;
            applySubtitleStyle();
            startWithProxy(target, position, wasPlayWhenReady);
            if (speed != 1f) setSpeed(speed);
            setRepeatOne(repeat);
            App.post(runnable, Constant.TIMEOUT_PLAY);
            callback.onPrepare();
            if (SpiderDebug.isEnabled()) {
                SpiderDebug.log(
                        "exo-dv",
                        "action=first-frame-timeout-fallback-start position=%d",
                        position);
            }
        }, EXO_DV7_FIRST_FRAME_FALLBACK_DELAY_MS);
        return true;
    }

    private boolean retryLutFailure(PlaybackException e) {
        if (!LutSetting.isEnabled()) return false;
        if (e.errorCode != PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED && e.errorCode != PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED) return false;
        App.removeCallbacks(runnable);
        LutSetting.select(null);
        lutAppliedForItem = true;
        lutApplyInProgress = false;
        pendingLutPreview = false;
        lutWarmupReloadPreviewPending = false;
        clearVideoEffects("lut_error_retry");
        Notify.show(R.string.lut_apply_failed);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("lut", "disable and retry after frame processing error code=%d spec=%s cause=%s", e.errorCode, debugSpec(), causeChain(e));
        if (spec != null) setMediaItem();
        return true;
    }

    private boolean retryLocalProxy(PlaybackException e) {
        if (spec == null || !LocalProxyDebug.isLocalProxyUrl(spec.getUrl())) return false;
        if (!LocalProxyDebug.isConnectionRefused(e)) return false;
        if (++localProxyRetry > LOCAL_PROXY_MAX_RETRY) return false;
        int attempt = localProxyRetry;
        if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "local proxy retry schedule attempt=%d delay=%d spec=%s", attempt, LOCAL_PROXY_RETRY_DELAY_MS, debugSpec());
        App.removeCallbacks(runnable);
        App.post(() -> {
            if (spec == null || attempt != localProxyRetry) return;
            if (SpiderDebug.isEnabled()) SpiderDebug.log("player", "local proxy retry start attempt=%d spec=%s", attempt, debugSpec());
            setMediaItem();
        }, LOCAL_PROXY_RETRY_DELAY_MS);
        return true;
    }

    /**
     * 片尾取不到尾部数据按「播完」交付，不当播放故障处理。
     *
     * <p>判据只有位置：时长已知、非直播，且已越过结尾（留 {@link #TAIL_ERROR_GRACE_MS}
     * 兜住取整误差）就认定是 EOF 误报。此时任何换核/重试/重建都只会把已经播完的内容
     * 从头再放一遍，并且顺手作废短剧队列，所以直接交给宿主走片尾推进。
     */
    private boolean deliverTailErrorAsEnded(PlaybackException e) {
        if (player == null || spec == null || tailEndedDelivered || isLive()) return false;
        long duration = player.getDuration();
        if (duration <= 0) return false;
        long position = Math.max(0, player.getCurrentPosition());
        if (position < duration - TAIL_ERROR_GRACE_MS) return false;
        tailEndedDelivered = true;
        int code = e == null ? 0 : e.errorCode;
        PlaybackTrace.log("playback-error", playbackTrace.current(),
                "tail-as-ended position=%d duration=%d code=%d", position, duration, code);
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("player",
                    "tail-as-ended position=%d duration=%d code=%d cause=%s spec=%s",
                    position, duration, code, causeChain(e), debugSpec());
        }
        callback.onPlaybackTailError(position, duration, code);
        return true;
    }

    /**
     * 取不到/读不懂流时重试本项，而不是换内核。
     * <p>
     * 实测（2026-10，本地包直播）：合并源会整段返回空体 / 400 / 非 m3u8 文本，
     * EXO 报 {@code code=2000}，旧逻辑立刻换内核（EXO→系统→软解）把可用内核一并烧掉，
     * 用户看到的就是「0 KB/s 黑屏、标签一路变」。这类失败与解码器无关，重试本项才有意义；
     * 重试窗口用完才继续走换线/换源的既有路径。
     */
    private boolean retryTransientSourceFailure(PlaybackException e, PlaybackErrorClassifier.Failure failure) {
        if (spec == null || spec.getUrl() == null || engine == null || failure == null) return false;
        if (!PlaybackErrorClassifier.isTransientSourceFailure(failure.stage(), e.errorCode)) return false;
        // 直播端点抖动值得多等；点播死链不该把「换源」推迟十几秒，因此用更小的窗口让上层尽早接管。
        int maxRetry = isLive() ? TRANSIENT_SOURCE_MAX_RETRY : TRANSIENT_SOURCE_VOD_MAX_RETRY;
        if (transientSourceRetry >= maxRetry) return false;
        int attempt = ++transientSourceRetry;
        long delay = TRANSIENT_SOURCE_RETRY_DELAYS_MS[Math.min(attempt - 1, TRANSIENT_SOURCE_RETRY_DELAYS_MS.length - 1)];
        PlaybackTrace.log("player", playbackTrace.current(),
                "transient-source-retry attempt=%d/%d delay=%d stage=%s errorCode=%s",
                attempt, maxRetry, delay, failure.stage().label(), failure.errorCode());
        App.removeCallbacks(runnable);
        App.post(() -> {
            if (spec == null || attempt != transientSourceRetry) return;
            setMediaItem();
        }, delay);
        return true;
    }

    /**
     * 网络/解析/本机端点故障只是「取不到流」，换内核解不了它；只有解码器相关失败才值得换核。
     * <p>
     * 这里必须比 {@link #retryTransientSourceFailure} 更严格：媒体容器/编解码「不支持」是内容
     * 能力边界，换 IJK/MPV 往往仍能播（AVS3、RMVB 等），把整类 MEDIA_PARSING 都挡在内核回退
     * 之外会让这些源从「换核可播」退化成「直接报错」，所以只把 manifest 格式错误视为临时失败，
     * 其余解析失败仍允许换核。
     */
    private boolean isKernelFallbackEligible(PlaybackException e) {
        PlaybackErrorClassifier.Failure failure = PlaybackErrorClassifier.classify(e, getEffectivePlaybackRoute());
        if (!PlaybackErrorClassifier.isTransientSourceFailure(failure.stage(), e.errorCode)) return true;
        PlaybackTrace.log("player", playbackTrace.current(),
                "skip-kernel-fallback stage=%s errorCode=%s", failure.stage().label(), failure.errorCode());
        return false;
    }

    private boolean fallbackPlayback(PlaybackException e) {
        if (engine == null) return false;
        if (retryMpvGpuCopyFailure(e)) return true;
        return switch (nextFallbackAction(PlayerSetting.getFailureFallback(), engine.getDecode())) {
            case FALLBACK_DECODE -> fallbackDecode(e);
            case FALLBACK_PLAYER -> fallbackPlayer(e);
            default -> false;
        };
    }

    private boolean fallbackDecode(PlaybackException e) {
        if (spec == null || spec.getUrl() == null || engine == null || !engine.isHard()) return false;
        if (SpiderDebug.isEnabled()) {
            SpiderDebug.log("decode-path", "step=3 action=fallback-soft errorCode=%d constraintMode=%s cause=%s",
                    e.errorCode, ExoUtil.describeConstraintMode(ExoUtil.getSessionConstraintMode()), causeChain(e));
        }
        SpiderDebug.log("player", "fallback decode player=%s from=hard to=soft spec=%s cause=%s", getPlayerText(playerType), debugSpec(), causeChain(e));
        App.removeCallbacks(runnable);
        localProxyRetry = 0;
        hardDecodeSwitchRetryArmed = false;
        switchEngine(playerType, false, true, true, PlayerEngine.SOFT, "fallback-decode:" + fallbackTrigger(e));
        return true;
    }

    private boolean fallbackPlayer(PlaybackException e) {
        if (spec == null || spec.getUrl() == null || engine == null) return false;
        if (!isKernelFallbackEligible(e)) return false;
        int next = nextFallbackPlayer();
        if (next == PlayerSetting.NONE) return false;
        String from = getPlayerText(playerType);
        String to = getPlayerText(next);
        SpiderDebug.log("player", "fallback player from=%s to=%s spec=%s cause=%s", from, to, debugSpec(), causeChain(e));
        App.removeCallbacks(runnable);
        localProxyRetry = 0;
        switchEngine(next, false, true, true, fallbackDecode(PlayerSetting.getFailureFallback(), playerType, next, engine.getDecode()), "fallback-kernel:" + fallbackTrigger(e));
        return true;
    }

    /**
     * 把触发回退的异常归成短标签，让 {@code cause=} 直接回答“为什么换的”。
     * 保留 errorCode 数值，因为同一标签下不同 code 的处置不同（例如解码失败与超时）。
     */
    private static String fallbackTrigger(PlaybackException e) {
        if (e == null) return "unknown";
        String label = switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_TIMEOUT -> "timeout";
            case PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "decoder-init";
            case PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "decoder-query";
            case PlaybackException.ERROR_CODE_DECODING_FAILED -> "decoding";
            case PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "format-unsupported";
            case PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED -> "video-frame";
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "http-status";
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> "network-connect";
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "network-timeout";
            default -> "code-" + e.errorCode;
        };
        return label;
    }

    private boolean ensurePlayerAvailableForPlayback() {
        if (PlayerSetting.isPlayerAvailable(playerType)) return true;
        int from = playerType;
        int next = nextFallbackPlayer();
        if (next == PlayerSetting.NONE) {
            callback.onError(ResUtil.getString(R.string.error_play_ijk_unavailable));
            return false;
        }
        logUnavailablePlayer(from, next);
        switchEngine(next, false, false, true, engine == null ? PlayerEngine.HARD : engine.getDecode(), "kernel-unavailable");
        return false;
    }

    /**
     * 按内核优先级顺序（EXO → IJK → MPV → 系统）挑下一个没试过的内核。
     * 当前内核先标记成已试，所以回退天然跳过自身：MPV 失败就走 EXO → IJK → 系统。
     */
    private int nextFallbackPlayer() {
        markPlayerFallbackTried(playerType);
        int next = PlayerSetting.firstUntriedPlayer(playerFallbackTried);
        while (next != PlayerSetting.NONE) {
            markPlayerFallbackTried(next);
            if (PlayerSetting.isPlayerAvailable(next)) return next;
            next = PlayerSetting.firstUntriedPlayer(playerFallbackTried);
        }
        return PlayerSetting.NONE;
    }

    static int nextFallbackAction(int mode, int decode) {
        int currentDecode = sanitizeDecode(decode);
        return switch (mode) {
            case PlayerSetting.FALLBACK_DECODE_ONLY -> currentDecode == PlayerEngine.HARD ? FALLBACK_DECODE : FALLBACK_NONE;
            case PlayerSetting.FALLBACK_PLAYER_ONLY -> FALLBACK_PLAYER;
            case PlayerSetting.FALLBACK_DISABLED -> FALLBACK_NONE;
            default -> currentDecode == PlayerEngine.HARD ? FALLBACK_DECODE : FALLBACK_PLAYER;
        };
    }

    static int fallbackDecode(int mode, int from, int to, int decode) {
        int currentDecode = sanitizeDecode(decode);
        if (from == to || mode == PlayerSetting.FALLBACK_PLAYER_ONLY) return currentDecode;
        return PlayerEngine.HARD;
    }

    private static int sanitizeDecode(int decode) {
        return decode == PlayerEngine.SOFT ? PlayerEngine.SOFT : PlayerEngine.HARD;
    }

    private int resolveAvailablePlayer(int type) {
        if (PlayerSetting.isPlayerAvailable(type)) return type;
        int next = PlayerSetting.nextPlayer(type);
        while (next != type) {
            if (PlayerSetting.isPlayerAvailable(next)) {
                logUnavailablePlayer(type, next);
                return next;
            }
            next = PlayerSetting.nextPlayer(next);
        }
        return playerType;
    }

    private int resolveManualPlayer(int type) {
        if (PlayerSetting.isPlayerAvailable(type)) return type;
        SpiderDebug.log("player", "manual player unavailable type=%s package=%s", getPlayerText(type), App.get().getPackageName());
        Notify.show(ResUtil.getString(R.string.error_play_ijk_unavailable));
        return playerType;
    }

    private void logUnavailablePlayer(int from, int to) {
        SpiderDebug.log("player", "player unavailable from=%s to=%s package=%s", getPlayerText(from), getPlayerText(to), App.get().getPackageName());
    }

    private void resetPlayerFallback() {
        playerFallbackTried = new boolean[PLAYER_COUNT];
    }

    private void markPlayerFallbackTried(int type) {
        if (type >= 0 && type < playerFallbackTried.length) playerFallbackTried[type] = true;
    }

    static boolean shouldStopOnManualSwitchFailure(boolean manualSwitchPending, PlayerEngine.ErrorAction action) {
        return manualSwitchPending && action != PlayerEngine.ErrorAction.RECOVERED;
    }

    static boolean isCurrentDirectSwitchRefresh(boolean pending, int requestSeq, int currentSeq, int requestPlayerType, int currentPlayerType, PlaySpec requestSpec, PlaySpec currentSpec) {
        return pending && requestSeq == currentSeq && requestPlayerType == currentPlayerType && requestSpec == currentSpec;
    }

    static int httpStatus(Throwable error) {
        int depth = 0;
        for (Throwable cause = error; cause != null && depth++ < 8; cause = cause.getCause()) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException response) return response.responseCode;
            String message = cause.getMessage();
            if (TextUtils.isEmpty(message)) continue;
            Matcher matcher = HTTP_STATUS.matcher(message);
            if (!matcher.find()) continue;
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }
}
