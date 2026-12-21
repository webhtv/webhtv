package androidx.media3.mpvplayer;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Build;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.CaptioningManager;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.ColorInfo;
import androidx.media3.common.Format;
import androidx.media3.common.MediaEdition;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.SimpleBasePlayer;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;

import com.fongmi.android.tv.BuildConfig;
import com.fongmi.android.tv.player.AudioPlaybackDiagnostics;
import com.fongmi.android.tv.player.PlaybackAutoContext;
import com.fongmi.android.tv.player.PlaybackAutoContextStore;
import com.fongmi.android.tv.player.PlaybackRoute;
import com.fongmi.android.tv.player.PlaybackResourceClassifier;
import com.fongmi.android.tv.player.PlaybackSystemConditionMonitor;
import com.fongmi.android.tv.player.PlaybackTrace;
import com.fongmi.android.tv.player.PreloadPausePolicy;
import com.fongmi.android.tv.player.cache.DiskCacheCapacityPolicy;
import com.fongmi.android.tv.player.cache.PlaybackDiskBufferStore;
import com.fongmi.android.tv.player.engine.PlayerCacheState;
import com.fongmi.android.tv.player.exo.LocalProxyPreloadPolicy;
import com.fongmi.android.tv.player.exo.NextEpisodePreload;
import com.fongmi.android.tv.player.iso.IsoSessionManager;
import com.fongmi.android.tv.player.lut.MpvLutShader;
import com.fongmi.android.tv.player.mpv.MpvDirectAudioPolicy;
import com.fongmi.android.tv.player.mpv.MpvConfigStore;
import com.fongmi.android.tv.player.mpv.MpvNetworkRecoveryPolicy;
import com.fongmi.android.tv.player.mpv.MpvSubtitleStylePolicy;
import com.fongmi.android.tv.player.mpv.PlaybackRecoveryMonitor;
import com.fongmi.android.tv.player.subtitle.SubtitleSelection;
import com.fongmi.android.tv.player.subtitle.SubtitleSource;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PlaybackPerformanceCatalog;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.setting.MpvPerformanceSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.AudioUtil;
import com.fongmi.android.tv.utils.FileUtil;
import com.github.catvod.crawler.SpiderDebug;
import com.google.common.collect.ImmutableList;
import com.google.common.net.HttpHeaders;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import is.xyz.mpv.MPVLib;

@UnstableApi
public final class MpvPlayer extends SimpleBasePlayer implements MPVLib.EventObserver, MPVLib.LogObserver {

    private static final String TAG = "TV-mpv";
    private static final String SIZE_TAG = "MPV_SIZE";
    private static final long STATE_REFRESH_INTERVAL_MS = 1000;
    private static final long PROPERTY_EVENT_COALESCE_MS = 50;
    private static final long MAIN_THREAD_WATCHDOG_INTERVAL_MS = 500;
    private static final long MAIN_THREAD_STALL_THRESHOLD_MS = 1500;
    private static final long MAIN_THREAD_STALL_LOG_INTERVAL_MS = 5000;
    // A 60 Hz display has only 16.67 ms per frame. Record shorter calls too;
    // a 100 ms threshold hides the single-frame misses that accumulate into bursts.
    private static final long SLOW_MPV_NATIVE_CALL_THRESHOLD_MS = 16;
    private static final long END_FILE_VALIDATION_DELAY_MS = 800;
    private static final long LOAD_START_RETRY_DELAY_MS = 1000;
    private static final long POST_RESTART_TRACK_REFRESH_DELAY_MS = 120;
    private static final long INITIAL_TRACK_SELECTION_LOAD_TIMEOUT_MS = 15000;
    private static final long INITIAL_TRACK_SELECTION_RESTORE_TIMEOUT_MS = 1500;
    private static final long MEDIA_REPLACEMENT_STOP_TIMEOUT_MS = 1200;
    private static final long TRACK_REFRESH_DEBOUNCE_MS = 80;
    // Last resort out of the seek buffering window. PLAYBACK_RESTART and the
    // paused-for-cache observer are the normal exits; this only covers a seek mpv
    // never answers, so it must outlast a slow-but-working seek. Matches the seek
    // latch timeout in MpvSeekPositionState so both give up on the same evidence.
    private static final long SEEK_BUFFERING_TIMEOUT_MS = MpvSeekPositionState.TARGET_TIMEOUT_MS;

    private static final int MAX_OBSERVED_TRACKS = 64;
    private static final int MAX_OBSERVED_CHAPTERS = 512;
    private static final float FRAME_RATE_REQUEST_EPSILON = 0.001f;
    private static final int MAX_LOAD_START_RETRIES = 2;
    private static final double SECONDS_TO_MS = 1000.0;
    private static final double DEFAULT_SUBTITLE_TEXT_SIZE_FRACTION = 0.0533;
    private static final double MICROSECONDS_TO_SECONDS = 1_000_000.0;
    private static final String CONCAT_SOURCE_SEPARATOR = "***";
    private static final String CONCAT_SOURCE_SEPARATOR_REGEX = "\\*\\*\\*";
    private static final String CONCAT_DURATION_SEPARATOR = "|||";
    private static final String CONCAT_DURATION_SEPARATOR_REGEX = "\\|\\|\\|";
    private static final String HLS_LOAD_OPTIONS = "demuxer=lavf,demuxer-lavf-format=hls,demuxer-lavf-probesize=10485760,demuxer-lavf-analyzeduration=5";
    private static final String DASH_LOAD_OPTIONS = "demuxer=lavf,demuxer-lavf-format=dash,demuxer-lavf-probesize=10485760,demuxer-lavf-analyzeduration=5";
    private static final int RECENT_LOG_LIMIT = 32;
    private static final Object NATIVE_CONTEXT_LOCK = new Object();
    private static final AtomicLong NATIVE_REQUEST_IDS = new AtomicLong(1);
    @Nullable
    private static MpvPlayer nativeContextOwner;

    public static final String ERROR_HLS_PLAYBACK_FAILED = "MPV_HLS_PLAYBACK_FAILED";
    public static final String ERROR_LOAD_FAILED = "MPV_LOAD_FAILED";
    public static final String ERROR_NETWORK_FAILED = "MPV_NETWORK_FAILED";
    public static final String ERROR_DRM_UNSUPPORTED = "MPV_DRM_UNSUPPORTED";
    public static final String ERROR_UNEXPECTED_IMAGE = "MPV_UNEXPECTED_IMAGE";
    public static final String ERROR_NO_AV_DATA = "MPV_NO_AV_DATA";
    public static final String ERROR_INVALID_MEDIA_DATA = "MPV_INVALID_MEDIA_DATA";
    public static final String ERROR_DECODE_FAILED = "MPV_DECODE_FAILED";
    public static final String ERROR_VIDEO_DECODER_INIT_FAILED = "MPV_VIDEO_DECODER_INIT_FAILED";
    public static final String ERROR_VIDEO_OUTPUT_FAILED = "MPV_VIDEO_OUTPUT_FAILED";
    public static final String ERROR_VIDEO_DECODE_RECOVERY = "MPV_VIDEO_DECODE_RECOVERY";

    private static final Commands COMMANDS = new Commands.Builder()
            .add(COMMAND_PLAY_PAUSE)
            .add(COMMAND_PREPARE)
            .add(COMMAND_STOP)
            .add(COMMAND_RELEASE)
            .add(COMMAND_SET_REPEAT_MODE)
            .add(COMMAND_GET_CURRENT_MEDIA_ITEM)
            .add(COMMAND_GET_TIMELINE)
            .add(COMMAND_GET_METADATA)
            .add(COMMAND_SET_MEDIA_ITEM)
            .add(COMMAND_CHANGE_MEDIA_ITEMS)
            .add(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
            .add(COMMAND_SEEK_TO_DEFAULT_POSITION)
            .add(COMMAND_GET_VOLUME)
            .add(COMMAND_SET_VOLUME)
            .add(COMMAND_SET_SPEED_AND_PITCH)
            .add(COMMAND_GET_TEXT_OFFSET)
            .add(COMMAND_SET_TEXT_OFFSET)
            .add(COMMAND_GET_AUDIO_OFFSET)
            .add(COMMAND_SET_AUDIO_OFFSET)
            .add(COMMAND_SET_VIDEO_SURFACE)
            .add(COMMAND_GET_TRACKS)
            .build();

    private final Context context;
    private final MpvPlayerConfig config;
    private Map<String, String> decoderOptions = Map.of();
    private Map<String, String> preparedVodDecoderOptions = Map.of();
    private Map<String, String> activeLoadDecoderOptions = Map.of();
    private String requestedHwdec;
    private boolean configuredVideoDisabled;
    private boolean configuredSoftwareFallbackDisabled;
    private final Handler mainHandler;
    private final Object propertyEventLock;
    private final Map<String, Object> coalescedPropertyEvents;
    private final Map<String, Integer> cachedVideoIntProperties;
    private final Runnable coalescedPropertyDrainRunnable;
    private final Runnable stateRefreshRunnable;
    private final Runnable discRebufferRunnable = this::sampleDiscRebuffer;
    private final MpvDiscRebufferTracker discRebufferTracker = new MpvDiscRebufferTracker();
    private long discInputQuietUntilMs;
    private long discDebugRequest;
    private long discDebugLastHoverMs;
    private final Runnable mainThreadHeartbeatRunnable;
    private final Runnable mainThreadWatchdogRunnable;
    private final AtomicBoolean mainThreadHeartbeatPending;
    private final Runnable endFileValidationRunnable;
    private final Runnable loadStartRetryRunnable;
    private final Runnable seekBufferingTimeoutRunnable;
    private final Runnable mediaReplacementStopTimeoutRunnable;
    private final Runnable trackRefreshRunnable;
    private final Runnable chapterRefreshRunnable;
    private final Runnable initialTrackSelectionGateTimeoutRunnable;
    private final Runnable isoTrackMetadataReadyListener;
    private final MpvHlsProxy hlsProxy;
    private final HlsAdTimeline.SkipState hlsAdSkipState = new HlsAdTimeline.SkipState();
    private final MpvHlsAdBoundaryState hlsAdBoundary = new MpvHlsAdBoundaryState();
    private String hlsAdOriginalEnd;
    private String hlsAdOriginalKeepOpen;
    private String hlsAdOriginalKeepOpenPause;
    private String hlsAdAppliedEnd;
    private boolean hlsAdClipStillActive;
    private boolean hlsAdBoundaryUnavailable;
    private MpvHlsAdRecovery adRecovery;
    private final Runnable adRecoveryTimeout = this::onAdRecoveryTimeout;
    private boolean adWaitingForCache;
    private long lastRestartNanos;
    private record AdTracks(String audio, String primary, String secondary, String primaryExternalKey,
                            String secondaryExternalKey, List<MediaItem.SubtitleConfiguration> subtitles) {}
    private AdTracks adTracks;
    private String pendingAdPrimaryExternalKey;
    private String pendingAdSecondaryExternalKey;
    private final MpvAutoCacheBaselineState autoCacheBaselineState;
    private final MpvAutoHlsBitrateState autoHlsBitrateState;
    private final MpvCacheObserverState cacheObserverState;
    private final MpvPropertyCache propertyCache;
    private final Set<String> observedPropertyNames;
    private final MpvPropertySnapshot propertySnapshot = new MpvPropertySnapshot();
    private final MpvLocalProxyTailProof localProxyTailProof = new MpvLocalProxyTailProof();
    private boolean cachedNativeSeeking;
    private final MpvDiagnosticCollector diagnostics = new MpvDiagnosticCollector(propertySnapshot);
    private String diagnosticBaseMsgLevel;
    private String diagnosticAppliedMsgLevel;
    private volatile boolean diagnosticLogLevelApplied;
    private volatile boolean diagnosticDepthApplied;
    private volatile int diagnosticCategoriesApplied = -1;
    private final AtomicBoolean diagnosticLogUpdatePending = new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicLong propertyGeneration =
            new java.util.concurrent.atomic.AtomicLong();
    private final AtomicLong mediaGeneration = new AtomicLong();
    private record DeferredVideoDecoderFailure(String line, long nativeGeneration, long javaGeneration) {}
    private DeferredVideoDecoderFailure deferredVideoDecoderFailure;
    private boolean initialVideoRecoverySeek;
    private record PropertyUpdate(long generation, Object value, long receivedNanos) {}
    private boolean pendingQueuedSubtitles;
    private boolean videoDisabledByUser;
    private long videoRecoveryInterruption;
    private final MpvCacheTimeState cacheTimeState;
    private final MpvSeekPositionState seekPositionState;
    private final MpvMediaReplacementCoordinator mediaReplacementCoordinator;
    private final List<String> recentLogs;
    private final List<ParcelFileDescriptor> contentFds;
    @Nullable
    private final File subtitleDiagnosticFile;
    private final File preloadCacheDir;
    private final long preloadCacheCapacityBytes;
    private final MpvSurfaceTeardownPolicy surfaceTeardownPolicy;
    private MediaItem mediaItem;
    private SurfaceHolder surfaceHolder;
    private SurfaceHolder osdSurfaceHolder;
    private SurfaceView osdSurfaceView;
    private Surface surface;
    private Surface osdSurface;
    private Surface attachedSurface;
    private Surface attachedOsdSurface;
    private Surface lastFrameRateSurface;
    private Object videoOutput;
    private MpvLutShader lutShader;
    private String currentPlayableUri;
    private static final String VOD_QUEUE_PROPERTY = "user-data/webhtv-vod-queue";
    private static final String VOD_QUEUE_SCRIPT = "webhtv_vod_queue";
    private static final java.util.concurrent.atomic.AtomicLong VOD_QUEUE_EPOCH = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong VOD_QUEUE_COMMAND = new java.util.concurrent.atomic.AtomicLong(1L << 40);
    private volatile VodQueueSlot vodQueue;
    private VodQueueSlot committedVodQueue;
    private MpvVodQueueEvidence committedVodEvidence;
    private VodMpvQueueTransport committedVodTransport;
    private MpvVodQueueEvidence.AdSeek pendingVodAdSeek;
    private long terminatedVodGeneration;
    private final Runnable committedVodTerminalTimeout = this::expireCommittedVodTerminal;
    private boolean vodQueueScriptLoaded;
    private String lastProtectedVodMediaId = "";
    private long priorVodGeneration;
    private boolean skipQueuedStart;
    private boolean skipQueuedLoaded;
    private final Runnable vodQueueTimeout = this::expireVodQueue;

    public interface VodQueueListener {
        default boolean canTransition(String mediaId) { return true; }
        void onTransition(String mediaId, long predecessorPosition, long predecessorDuration);
        void onRefused(String mediaId, boolean predecessorEnded);
        default void onPredecessorFailed(String mediaId) { }
    }

    private record DeferredVodEnd(int reason, int error, String detail) {}

    private static final class VodQueueSlot {
        Map<String, String> decoderOptions = Map.of();
        final MediaItem item;
        final String protectedUri;
        final MpvVodQueueRelay relay;
        final VodQueueListener listener;
        final java.util.function.BooleanSupplier mediaRequested;
        final MpvVodQueueEvidence evidence;
        final VodMpvQueueTransport localProxyTransport;
        volatile boolean localProxyTransitioning;
        Long eofObservedNanos;
        boolean mediaReadLogged;
        final long baseGeneration;
        long position;
        long duration;
        boolean baseEnded;
        boolean transitioned;
        boolean sawStart;
        boolean sawLoaded;
        boolean sawRestart;
        boolean heldTerminal;
        DeferredVodEnd heldEnd;
        final java.util.Map<String, PropertyUpdate> successorProperties = new java.util.LinkedHashMap<>();

        VodQueueSlot(MediaItem item, String protectedUri, VodQueueListener listener,
                     long baseGeneration, long position, long duration, java.util.function.BooleanSupplier mediaRequested,
                     MpvVodQueueEvidence evidence, VodMpvQueueTransport localProxyTransport) {
            this.item = item;
            this.protectedUri = protectedUri;
            this.listener = listener;
            this.mediaRequested = mediaRequested;
            this.evidence = evidence;
            this.localProxyTransport = localProxyTransport;
            this.baseGeneration = baseGeneration;
            this.position = position;
            this.duration = duration;
            relay = new MpvVodQueueRelay(VOD_QUEUE_EPOCH.incrementAndGet());
        }
    }
    private volatile String playbackTraceId = PlaybackTrace.NONE;
    private volatile PlaybackResourceClassifier.Classification resourceClassification;
    private String currentIsoUri;
    private boolean discMenuActive;
    private boolean discMenuAvailable;
    private boolean discNavigationActive;
    private boolean isoTrackListDumped;
    private long isoMetadataListenerSessionId = -1;
    private String appliedLutShaderPath;
    private PlaybackParameters playbackParameters;
    private PlaybackException playerError;
    private Tracks currentTracks;
    private VideoTrackDiagnostics selectedVideoTrackDiagnostics;
    private VideoTrackDiagnostics availableVideoTrackDiagnostics;
    private AudioPlaybackDiagnostics.Track selectedAudioTrackDiagnostics;
    private AudioPlaybackDiagnostics.Track automaticAudioOriginalTrack;
    private AudioPlaybackDiagnostics.Track automaticAudioActiveTrack;
    private AudioPlaybackDiagnostics.Track dtsHdFallbackSourceTrack;
    private List<MediaEdition> currentChapters;
    private VideoSize videoSize;
    private String lastVideoSizeCandidateLog;
    private int playbackState;
    private long initialSeekPositionMs;
    private long loadStartPositionMs;
    private long cachedPositionMs;
    private long cachedDurationMs;
    private long cachedCacheDurationMs;
    private long cachedCacheEndMs;
    private long cachedCacheReaderPositionMs;
    private long cachedCacheForwardBytes;
    private long cachedCacheTotalBytes;
    private long cachedCacheFileBytes;
    private long cachedCacheSpeedBytesPerSecond;
    private long cachedCacheSpeedSampleAtMs = -1;
    private long cachedCacheUnderrunCount;
    private volatile long cachedSelectedHlsBitrate;
    private long effectiveDemuxerMaxBytes;
    private long preloadCacheBaselineBytes;
    private long preloadCacheTargetBytes;
    private int preloadCacheBaselineSeconds;
    private int preloadCacheTargetSeconds;
    private long textOffsetMs;
    private long audioOffsetMs;
    private float subtitleTextSize;
    private float subtitlePosition;
    private float videoAspectRatio;
    private boolean stretchVideo;
    private boolean playWhenReady;
    private boolean loading;
    private boolean repeatOne;
    private boolean ownsSurface;
    private boolean initialized;
    private volatile boolean released;
    private boolean surfaceAttached;
    private boolean osdSurfaceAttached;
    private boolean osdSurfaceRequested;
    private boolean initialOsdSurfaceRequested;
    private boolean osdSurfaceUsedForCurrentMedia;
    private boolean initialTrackSelectionGateRequested;
    private boolean initialTrackSelectionGateActive;
    private String initialSubtitleTrackId;
    private final Map<String, String> loadedExternalSubtitleIds = new java.util.LinkedHashMap<>();
    private final SubtitleSources subtitleSources = new SubtitleSources();
    private long pendingSubtitleGeneration;
    private static final String SUB_TEXT_PROPERTY = "sub-text";
    private static final String SECONDARY_SUB_TEXT_PROPERTY = "secondary-sub-text";
    private volatile String currentPrimarySubtitleText = "";
    private volatile String currentSecondarySubtitleText = "";
    private final AtomicLong primarySubtitleTextGeneration = new AtomicLong();
    private final AtomicLong secondarySubtitleTextGeneration = new AtomicLong();
    @Nullable private volatile Consumer<String> primarySubtitleTextListener;
    @Nullable private volatile Consumer<String> secondarySubtitleTextListener;
    private boolean primarySubtitleTextObserved;
    private boolean secondarySubtitleTextObserved;
    private boolean pendingOsdSurfaceAttach;
    private volatile long pendingOsdSurfaceRequestId;
    private long pendingSurfaceLoadGeneration = C.INDEX_UNSET;
    private Surface pendingOsdSurface;
    private boolean fileLoaded;
    private boolean loadStarted;
    private boolean playbackRestarted;
    private boolean stopping;
    // True between a seek request and the discontinuity that resolves it. Lets the
    // rebuffer accounting in PlayerManager tell a user-initiated seek apart from a
    // network stall, since both surface as STATE_BUFFERING.
    private boolean seekBufferingActive;
    private boolean eofReached;
    private boolean idleActive;
    private boolean currentLikelyHls;
    private boolean currentLikelyDash;
    private boolean preloadCacheOverlayApplied;
    private boolean preloadCacheBytesOwned;
    private boolean shortTailCacheApplied;
    private long shortTailFileGeneration = -1;
    private long shortTailPositionGeneration = -1;
    private long shortTailPositionMs = -1;
    private boolean shortTailPositionAdvancing;
    private long shortTailFrameGeneration = -1;
    private long shortTailFrameObservedAtNanos;
    private long shortTailPositionObservedAtNanos;
    private volatile long shortTailSeekAtNanos;
    private long shortTailRestartAtNanos;
    private boolean sawNoAvData;
    private boolean sawInvalidData;
    private boolean sawPngVideo;
    private boolean sawNetworkError;
    private boolean sawDecodeError;
    private boolean sawVideoOutputError;
    private boolean sawDrmError;
    private boolean cachedCacheIdle;
    private boolean cachedCacheUnderrun;
    private boolean cachedCacheBof;
    private boolean cachedCacheEof;
    private boolean observedCurrentVo;
    private boolean observedHwdecCurrent;
    private boolean preferAacApplied;
    private boolean directAudioApplied;
    private boolean audioTrackManuallySelected;
    private boolean dtsHdCoreFallbackAttempted;
    private String automaticAudioDowngradeReason;
    private String activeAudioSpdif;
    private BiConsumer<Integer, Integer> videoSizeProbeListener;
    private final List<Runnable> discMenuStateListeners = new ArrayList<>();
    private final List<Runnable> customButtonStateListeners = new ArrayList<>();
    private String customButtonStates = "";
    private boolean trackRefreshScheduled;
    private boolean chapterRefreshScheduled;
    private boolean trackRefreshPrioritized;
    private int trackRefreshCoalescedEvents;
    private long trackRefreshFirstScheduledAtMs;
    private String trackRefreshLastReason;
    private long fileLoadedAtElapsedRealtimeMs;
    private boolean coalescedPropertyDrainScheduled;
    private int loadStartRetryCount;
    private int videoReconfigCount;
    private int currentChapter;
    private int cachedCacheBufferingState;
    private int surfaceWidth;
    private int surfaceHeight;
    private int osdSurfaceWidth;
    private int osdSurfaceHeight;
    private String appliedAndroidSurfaceSize;
    private String appliedAndroidOsdSurfaceSize;
    private String attachedVo;
    private String effectiveVo;
    private String lastFailureLog;
    private int lastEndFileReason;
    private int lastEndFileError;
    private String lastEndFileErrorText;
    private String cachedCurrentVo;
    private boolean androidFelActive;
    private boolean videoFrameSubmitted;
    private final MpvVideoOutputRecoveryPolicy videoOutputRecovery = new MpvVideoOutputRecoveryPolicy();
    private boolean recoveryVideoTrack;
    private boolean recoveryVideoDisabled;
    private boolean recoverySoftwareFallbackDisabled;
    private boolean recoverySeeking;
    private boolean recoveryNativePaused;
    private boolean firstVideoFrameReported;
    private boolean newlyRenderedFirstFrame;
    private String cachedCurrentGpuContext;
    private String cachedGpuApi;
    private String cachedCurrentAo;
    private String cachedAudioDevice;
    private String cachedAudioFormat;
    private String cachedAudioOutFormat;
    private String cachedAudioDecoder;
    private String cachedAudioCodecProfile;
    private int cachedAudioChannels;
    private int cachedAudioSampleRate;
    private int cachedAudioOutChannels;
    private int cachedAudioOutSampleRate;
    private String cachedHwdecCurrent;
    private double cachedAvSyncSeconds;
    private double cachedDisplayFps;
    private double cachedEstimatedDisplayFps;
    private double cachedContainerFps;
    private double cachedEstimatedVfFps;
    private float cachedContentFrameRate;
    private float lastRequestedFrameRate = Float.NaN;
    private int lastFrameRateCompatibility = -1;
    private int lastFrameRateStrategy = -1;
    private long cachedDecoderDroppedFrames;
    private long cachedOutputDroppedFrames;
    private boolean observedDroppedFrames;
    private long cachedMistimedFrames;
    private long cachedDelayedFrames;
    private boolean cachedDisplaySyncActive;
    private float volume;
    private HandlerThread mainThreadWatchdogThread;
    private Handler mainThreadWatchdogHandler;
    private volatile boolean mainThreadWatchdogRunning;
    private volatile long mainThreadHeartbeatPostedAtMs;
    private volatile long lastMainThreadStallLogAtMs;
    private long lastNativeLogQueueWarningAtMs;
    private volatile long activeMpvNativeCallStartedAtMs;
    private volatile String activeMpvNativeCallKind = "";
    private volatile String activeMpvNativeCallTarget = "";
    private volatile PlaybackRecoveryMonitor playbackRecoveryMonitor;

    public MpvPlayer(Context context, MpvPlayerConfig config) {
        super(Looper.getMainLooper());
        this.context = context.getApplicationContext();
        this.config = config;
        this.requestedHwdec = config.hwdec();
        mainHandler = new Handler(Looper.getMainLooper());
        propertyEventLock = new Object();
        coalescedPropertyEvents = new LinkedHashMap<>();
        cachedVideoIntProperties = new LinkedHashMap<>();
        coalescedPropertyDrainRunnable = this::drainCoalescedPropertyEvents;
        cacheObserverState = new MpvCacheObserverState();
        propertyCache = new MpvPropertyCache();
        observedPropertyNames = new HashSet<>();
        MpvCacheTimePolicy.Decision initialCacheTimeDecision = MpvCacheTimePolicy.resolve(
                config.performanceOptionsPriority(),
                config.automaticCacheTime(),
                config.cache(),
                config.cacheSeconds(),
                config.demuxerReadaheadSeconds(),
                config.rebufferMs(),
                PlaybackAutoContext.Protocol.UNKNOWN,
                PlaybackAutoContext.PathKind.UNKNOWN);
        cacheTimeState = new MpvCacheTimeState(
                initialCacheTimeDecision,
                config.cacheSeconds(),
                config.demuxerReadaheadSeconds(),
                config.demuxerHysteresisSeconds());
        seekPositionState = new MpvSeekPositionState();
        mediaReplacementCoordinator = new MpvMediaReplacementCoordinator();
        surfaceTeardownPolicy = new MpvSurfaceTeardownPolicy();
        stateRefreshRunnable = this::refreshPlaybackState;
        mainThreadHeartbeatPending = new AtomicBoolean();
        mainThreadHeartbeatRunnable = () -> {
            mainThreadHeartbeatPostedAtMs = 0;
            mainThreadHeartbeatPending.set(false);
        };
        mainThreadWatchdogRunnable = this::runMainThreadWatchdog;
        endFileValidationRunnable = this::validateEarlyEndFile;
        loadStartRetryRunnable = this::retryLoadIfNotStarted;
        seekBufferingTimeoutRunnable = this::timeOutSeekBuffering;
        mediaReplacementStopTimeoutRunnable = this::resumeMediaReplacementAfterStopTimeout;
        trackRefreshRunnable = this::runScheduledTrackRefresh;
        chapterRefreshRunnable = this::runScheduledChapterRefresh;
        initialTrackSelectionGateTimeoutRunnable =
                () -> releaseInitialTrackSelectionGate("timeout");
        isoTrackMetadataReadyListener = this::onIsoTrackMetadataReady;
        hlsProxy = new MpvHlsProxy();
        diagnostics.felBindProbe().connect(mainHandler::post, action -> {
            if (!initialized || released || nativeContextOwner != this) return false;
            if (action.equals("start") && !com.github.catvod.crawler.DebugLogStore.isEnabled()) return false;
            return mpvSetPropertyString("android-fel-bind-probe", action) >= 0;
        });
        autoCacheBaselineState = new MpvAutoCacheBaselineState();
        autoHlsBitrateState = new MpvAutoHlsBitrateState();
        recentLogs = new ArrayList<>();
        contentFds = new ArrayList<>();
        preloadCacheDir = new File(config.cacheDir(), "mpv-demuxer-cache");
        preloadCacheCapacityBytes = resolvePreloadCacheCapacity(preloadCacheDir);
        effectiveDemuxerMaxBytes = config.demuxerMaxBytes();
        File externalFiles = this.context.getExternalFilesDir(null);
        subtitleDiagnosticFile = externalFiles == null ? null : new File(externalFiles, "mpv-subtitle-debug.log");
        if (subtitleDiagnosticFile != null && subtitleDiagnosticFile.length() > 2 * 1024 * 1024) subtitleDiagnosticFile.delete();
        playbackParameters = PlaybackParameters.DEFAULT;
        loadedExternalSubtitleIds.clear();
        subtitleSources.clear();
        pendingSubtitleGeneration++;
        currentTracks = Tracks.EMPTY;
        selectedVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
        availableVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
        resetAudioPlaybackDiagnostics();
        currentChapters = List.of();
        videoSize = VideoSize.UNKNOWN;
        playbackState = Player.STATE_IDLE;
        initialSeekPositionMs = C.TIME_UNSET;
        loadStartPositionMs = C.TIME_UNSET;
        cachedDurationMs = C.TIME_UNSET;
        currentChapter = C.INDEX_UNSET;
        lastEndFileReason = MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_UNKNOWN;
        textOffsetMs = 0;
        audioOffsetMs = 0;
        subtitleTextSize = 0f;
        subtitlePosition = 0f;
        playWhenReady = true;
        volume = 1f;
        activeAudioSpdif = config.audioSpdif();
    }

    @Override
    protected State getState() {
        int state = playbackState;
        MediaItem currentItem = mediaItem;
        if (currentItem == null && state != Player.STATE_IDLE && state != Player.STATE_ENDED) {
            Log.w(TAG, "Coerce empty playlist state=" + state + " loading=" + loading + " fileLoaded=" + fileLoaded + " playbackRestarted=" + playbackRestarted);
            state = Player.STATE_IDLE;
        }
        boolean firstFrameEvent = newlyRenderedFirstFrame;
        newlyRenderedFirstFrame = false;
        State.Builder builder = new State.Builder()
                .setAvailableCommands(COMMANDS)
                .setPlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(state)
                .setIsLoading(currentItem != null && loading && state != Player.STATE_IDLE && state != Player.STATE_ENDED)
                .setPlayerError(playerError)
                .setRepeatMode(repeatOne ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF)
                .setPlaybackParameters(playbackParameters)
                .setTextOffsetMs(textOffsetMs)
                .setAudioOffsetMs(audioOffsetMs)
                .setVideoSize(videoSize)
                .setNewlyRenderedFirstFrame(firstFrameEvent)
                .setVolume(volume)
                .setCurrentMediaEditions(currentChapters)
                .setPlaylist(currentItem == null ? ImmutableList.of() : ImmutableList.of(mediaItemData(currentItem)))
                .setCurrentMediaItemIndex(currentItem == null ? C.INDEX_UNSET : 0);
        if (currentItem != null) {
            long duration = cachedDurationMs > 0 ? cachedDurationMs : C.TIME_UNSET;
            long position = Math.max(0, cachedPositionMs);
            PositionSupplier positionSupplier = isPlayingInternal()
                    ? PositionSupplier.getExtrapolating(position, playbackParameters.speed)
                    : PositionSupplier.getConstant(position);
            builder.setContentPositionMs(positionSupplier);
            builder.setContentBufferedPositionMs(PositionSupplier.getConstant(bufferedPositionMs(position, duration)));
            builder.setTotalBufferedDurationMs(PositionSupplier.getConstant(Math.max(0, bufferedPositionMs(position, duration) - position)));
        }
        return builder.build();
    }

    private MediaItemData mediaItemData(MediaItem item) {
        long duration = cachedDurationMs > 0 ? cachedDurationMs : C.TIME_UNSET;
        return new MediaItemData.Builder(item.mediaId)
                .setMediaItem(item)
                .setMediaMetadata(item.mediaMetadata)
                .setDurationUs(duration == C.TIME_UNSET ? C.TIME_UNSET : duration * 1000)
                .setIsSeekable(duration > 0)
                .setIsDynamic(duration == C.TIME_UNSET)
                .setTracks(currentTracks)
                .build();
    }

    @Override
    protected ListenableFuture<?> handleSetMediaItems(List<MediaItem> mediaItems, int startIndex, long startPositionMs) {
        clearSubtitleText();
        cancelProtectedVod();
        clearAdRecovery();
        clearVodQueueEventFence();
        restoreHlsAdBoundary();
        hlsAdBoundary.clear();
        hlsAdBoundary.resetFileOptions();
        hlsAdBoundaryUnavailable = false;
        hlsAdClipStillActive = false;
        restorePreloadCacheOverlay();
        clearCoalescedPropertyEvents();
        boolean reusingContext = canReuseContextForMediaReplacement();
        boolean hadActiveMedia = mediaItem != null && (fileLoaded || loadStarted || playbackState != Player.STATE_IDLE);
        cancelScheduledTrackRefresh();
        cancelScheduledChapterRefresh();
        mediaGeneration.incrementAndGet();
        shortTailFileGeneration = -1;
        mediaItem = mediaItems.isEmpty() ? null : mediaItems.get(0);
        videoDisabledByUser = false;
        videoRecoveryInterruption++;
        initialSeekPositionMs = mediaItem != null && startPositionMs > 0
                ? startPositionMs : C.TIME_UNSET;
        initialVideoRecoverySeek = initialSeekPositionMs != C.TIME_UNSET;
        deferredVideoDecoderFailure = null;
        loadStartPositionMs = C.TIME_UNSET;
        seekPositionState.clear();
        endSeekBuffering("set-media-items");
        cachedPositionMs = Math.max(0, startPositionMs == C.TIME_UNSET ? 0 : startPositionMs);
        cachedDurationMs = C.TIME_UNSET;
        resetVideoMetadataCache();
        resetCacheState();
        propertyCache.clear();
        loadedExternalSubtitleIds.clear();
        subtitleSources.clear();
        pendingSubtitleGeneration++;
        currentTracks = Tracks.EMPTY;
        selectedVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
        availableVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
        resetAudioPlaybackDiagnostics();
        pendingSurfaceLoadGeneration = C.INDEX_UNSET;
        osdSurfaceUsedForCurrentMedia = initialOsdSurfaceRequested
                || mediaItem != null && mediaItem.localConfiguration != null
                && !mediaItem.localConfiguration.subtitleConfigurations.isEmpty();
        setOsdSurfaceRequested(osdSurfaceUsedForCurrentMedia);
        mainHandler.removeCallbacks(initialTrackSelectionGateTimeoutRunnable);
        initialTrackSelectionGateActive = mediaItem != null
                && initialTrackSelectionGateRequested;
        currentChapters = List.of();
        playbackState = mediaItem == null ? Player.STATE_IDLE : Player.STATE_IDLE;
        loading = false;
        fileLoaded = false;
        fileLoadedAtElapsedRealtimeMs = 0;
        playbackRestarted = false;
        loadStarted = false;
        loadStartRetryCount = 0;
        eofReached = false;
        idleActive = false;
        preferAacApplied = false;
        directAudioApplied = false;
        audioTrackManuallySelected = false;
        currentPlayableUri = null;
        closeIsoSession();
        currentLikelyHls = false;
        currentLikelyDash = false;
        currentChapter = C.INDEX_UNSET;
        resetFailureSignals();
        videoOutputRecovery.begin(-1);
        recoveryVideoTrack = false;
        refreshVideoRecoveryConstraints();
        recoverySeeking = false;
        recentLogs.clear();
        playerError = null;
        mainHandler.removeCallbacks(mediaReplacementStopTimeoutRunnable);
        if (mediaItem == null) {
            mediaReplacementCoordinator.reset();
        } else {
            if (initialized && !reusingContext) releaseNativeContext("new media");
            // PlaybackService may keep this player after preparing a terminal
            // Surface detach. Retire that context before allowing a new binding.
            surfaceTeardownPolicy.beginNewMedia();
            long generation = mediaReplacementCoordinator.begin(reusingContext, hadActiveMedia, stopping);
            if (reusingContext) {
                SpiderDebug.log("mpv", "context reused reason=new-media generation=%d stopPending=%s active=%s player=%s", generation, stopping, hadActiveMedia, identity(this));
            }
        }
        mainHandler.removeCallbacks(endFileValidationRunnable);
        mainHandler.removeCallbacks(loadStartRetryRunnable);
        closeContentFds();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleAddMediaItems(int index, List<MediaItem> mediaItems) {
        if (mediaItem == null && !mediaItems.isEmpty()) mediaItem = mediaItems.get(0);
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleReplaceMediaItems(int fromIndex, int toIndex, List<MediaItem> mediaItems) {
        if (mediaItems.isEmpty()) {
            stopInternal(true);
            stopMainThreadWatchdog();
            mediaItem = null;
            invalidateState();
        } else {
            clearSubtitleText();
            mediaItem = mediaItems.get(0);
        }
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleRemoveMediaItems(int fromIndex, int toIndex) {
        stopInternal(true);
        stopMainThreadWatchdog();
        mediaItem = null;
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handlePrepare() {
        long generation = mediaReplacementCoordinator.generation();
        boolean reusingContext = canReuseContextForMediaReplacement();
        if (mediaReplacementCoordinator.deferPrepare(reusingContext, stopping)) {
            SpiderDebug.log("mpv", "media replace deferred generation=%d reason=stop-pending player=%s", generation, identity(this));
            mainHandler.removeCallbacks(mediaReplacementStopTimeoutRunnable);
            mainHandler.postDelayed(mediaReplacementStopTimeoutRunnable, MEDIA_REPLACEMENT_STOP_TIMEOUT_MS);
        } else {
            openCurrent(generation);
        }
        return Futures.immediateVoidFuture();
    }

    private boolean canReuseContextForMediaReplacement() {
        return initialized && !released && nativeContextOwner == this
                && surfaceTeardownPolicy.shouldBindSurface()
                && MpvMediaReplacementCoordinator.isReusableVideoOutputVo(activeVideoOutputVo());
    }

    @Override
    protected ListenableFuture<?> handleSetPlayWhenReady(boolean playWhenReady) {
        if (this.playWhenReady != playWhenReady) videoRecoveryInterruption++;
        if (this.playWhenReady != playWhenReady) {
            this.playWhenReady = playWhenReady;
            armAdDeadline();
        }
        hlsProxy.setPlaybackPaused(!playWhenReady);
        updateHlsAdBoundary(cachedPositionMs);
        if (initialized && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED) {
            safeSetPropertyBoolean("pause", shouldPauseNativePlayback());
        }
        updatePreloadCacheOverlay();
        if (!playWhenReady) requestHlsPreload(cachedPositionMs);
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleStop() {
        diagnostics.end(MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_STOP, 0);
        loadedExternalSubtitleIds.clear();
        subtitleSources.clear();
        pendingSubtitleGeneration++;
        stopInternal(true);
        stopMainThreadWatchdog();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleRelease() {
        diagnostics.end(MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_QUIT, 0);
        prepareTerminalRelease();
        released = true;
        loadedExternalSubtitleIds.clear();
        subtitleSources.clear();
        pendingSubtitleGeneration++;
        startMainThreadWatchdog();
        videoSizeProbeListener = null;
        cancelScheduledTrackRefresh();
        cancelScheduledChapterRefresh();
        mainHandler.removeCallbacks(mediaReplacementStopTimeoutRunnable);
        mediaReplacementCoordinator.reset();
        try {
            stopInternal(false);
            hlsProxy.release();
            clearVideoOutput();
            mainHandler.removeCallbacks(stateRefreshRunnable);
            mainHandler.removeCallbacks(endFileValidationRunnable);
            mainHandler.removeCallbacks(seekBufferingTimeoutRunnable);
            releaseNativeContext("release");
        } finally {
            discMenuStateListeners.clear();
            customButtonStateListeners.clear();
            primarySubtitleTextListener = null;
            secondarySubtitleTextListener = null;
            stopMainThreadWatchdog();
        }
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSetRepeatMode(int repeatMode) {
        repeatOne = repeatMode == Player.REPEAT_MODE_ONE;
        if (initialized) safeSetPropertyString("loop-file",
                hasActiveHlsAdClipOptions() ? "no" : repeatOne ? "inf" : "no");
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSeek(int mediaItemIndex, long positionMs, int seekCommand) {
        return seekToPosition(positionMs, false);
    }

    private ListenableFuture<?> seekToPosition(long positionMs, boolean automaticAdSkip) {
        deferredVideoDecoderFailure = null;
        initialVideoRecoverySeek = false;
        videoRecoveryInterruption++;
        if (positionMs == C.TIME_UNSET) positionMs = 0;
        if (discMenuActive) return Futures.immediateVoidFuture();
        long fromMs = cachedPositionMs;
        boolean overlappingSeek = seekPositionState.hasTarget();
        pendingVodAdSeek = null;
        var boundary = hlsAdBoundary.range();
        clearAdRecovery();
        if (!automaticAdSkip) {
            hlsAdSkipState.clear();
            hlsAdBoundary.clear();
        }
        positionMs = resolveHlsAdSeekTarget(Math.max(0, positionMs));
        cachedPositionMs = Math.max(0, positionMs);
        if (automaticAdSkip) hlsAdBoundary.skipStarted(cachedPositionMs);
        boolean crossedAdClip = boundary != null && cachedPositionMs >= boundary.endMs()
                || hlsAdClipStillActive;
        long durationMs = effectiveHlsDurationMs();
        if (fileLoaded && initialized && currentLikelyHls && !stopping && vodQueue == null && committedVodQueue == null
                && (automaticAdSkip || crossedAdClip
                && durationMs > 0 && durationMs - cachedPositionMs > 15000)) {
            adRecovery = new MpvHlsAdRecovery(propertyGeneration.get(), cachedPositionMs, !automaticAdSkip);
            armAdDeadline();
        }
        resetCacheTimelineForSeek(cachedPositionMs);
        if (!fileLoaded) {
            // Keep only the latest target until FILE_LOADED restores it once,
            // or recognizes that loadfile's start option already covered it.
            initialSeekPositionMs = cachedPositionMs;
            invalidateState();
            return Futures.immediateVoidFuture();
        }
        if (initialized && playbackState != Player.STATE_IDLE) {
            long nowMs = SystemClock.elapsedRealtime();
            if (fileLoaded) {
                initialSeekPositionMs = C.TIME_UNSET;
                seekPositionState.begin(cachedPositionMs, nowMs);
                cacheObserverState.onPlaybackDiscontinuity(nowMs);
            }
            if (currentLikelyHls && playbackRestarted) {
                hlsProxy.cancelAutomaticPreloadForDiscontinuity();
            }
            updateHlsAdBoundary(cachedPositionMs);
            var evidence = automaticAdSkip && hlsAdBoundary.committedTimeline(currentPlayableUri) != null
                    ? committedVodEvidence : null;
            var adSeek = evidence == null ? null : evidence.beginAdSeek(
                    propertyGeneration.get(), System.nanoTime(), fromMs, cachedPositionMs);
            shortTailSeekAtNanos = System.nanoTime();
            withdrawShortTailCacheOverlay();
            boolean accepted = seekMpv(cachedPositionMs);
            if (!accepted) shortTailRestartAtNanos = System.nanoTime();
            if (playerError != null) return Futures.immediateVoidFuture();
            if (!accepted && adRecovery != null) {
                reloadHlsAfterAd("seek-rejected");
                return Futures.immediateVoidFuture();
            }
            if (recoveringAd()) {
                playbackState = Player.STATE_BUFFERING;
                playbackRestarted = false;
                loading = true;
                startStateRefresh();
            }
            if (adSeek != null) {
                if (adSeek.track(accepted, overlappingSeek)) pendingVodAdSeek = adSeek;
                diagnostics.vodQueueEvidence(evidence, evidence.adSeekRequested(adSeek, accepted, overlappingSeek));
            }
            if (currentLikelyHls && playbackRestarted) requestHlsPreload(cachedPositionMs);
            int nextState = MpvPlaybackState.resolveAfterSeekRequest(playbackState, fileLoaded, stopping);
            // Re-arm for a seek that lands inside an open seek window too, so scrubbing
            // does not keep running against the first seek's deadline. A BUFFERING that
            // came from a stall is deliberately not adopted: its rebuffer is already
            // counted, and arming the timeout there could publish READY over a session
            // that really is stuck.
            if (nextState == Player.STATE_BUFFERING
                    && (playbackState != Player.STATE_BUFFERING || seekBufferingActive)) {
                beginSeekBuffering("request");
            }
            playbackState = nextState;
        }
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    public long selectedHlsBitrateForPreload() {
        return Math.max(0, cachedSelectedHlsBitrate);
    }

    private HlsAdTimeline currentHlsAdTimeline() {
        HlsAdTimeline prepared = hlsAdBoundary.committedTimeline(currentPlayableUri);
        if (prepared == null) return hlsProxy.adTimeline(cachedSelectedHlsBitrate);
        if (!com.fongmi.android.tv.setting.Setting.isAdblock()) return HlsAdTimeline.NONE;
        var transport = committedVodTransport;
        return transport != null && transport.playbackUrl().equals(currentPlayableUri)
                ? transport.adTimeline(cachedSelectedHlsBitrate) : prepared;
    }

    private long resolveHlsAdSeekTarget(long positionMs) {
        return currentLikelyHls
                ? currentHlsAdTimeline().skipTargetMs(positionMs)
                : positionMs;
    }

    private void maybeSkipHlsAd() {
        if (recoveringAd() || !currentLikelyHls || !fileLoaded || !playbackRestarted || !playWhenReady
                || released || stopping || eofReached || !initialized) return;
        HlsAdTimeline timeline = currentHlsAdTimeline();
        long targetMs = hlsAdSkipState.nextTargetMs(timeline, cachedPositionMs);
        if (targetMs < 0) return;
        PlaybackTrace.log("mpv-adblock", playbackTraceId,
                "skip from=%d to=%d ranges=%d timeline=source detector=exo-hls",
                cachedPositionMs, targetMs, timeline.ranges().size());
        seekToPosition(targetMs, true);
    }

    private void updateHlsAdBoundary(long positionMs) {
        if (!initialized || !fileLoaded || released || stopping) return;
        HlsAdTimeline.Range next = currentLikelyHls
                ? hlsAdBoundary.nextNativeRange(currentHlsAdTimeline(), positionMs, vodQueue != null || committedVodQueue != null)
                : null;
        if (next == null) {
            if (hlsAdBoundary.pending() && hlsAdOriginalEnd != null) {
                // Keep looping disabled while jumping to the last programme segment.
                if (!MpvHlsAdBoundaryState.sameOptionValue(hlsAdOriginalEnd, hlsAdAppliedEnd)) {
                    if (restoreHlsAdOption("end", hlsAdAppliedEnd, hlsAdOriginalEnd)) {
                        hlsAdAppliedEnd = hlsAdOriginalEnd;
                    } else {
                        hlsAdClipStillActive = true;
                        disableHlsAdClip("release-failed");
                    }
                }
                hlsAdBoundary.arm(null);
                return;
            }
            restoreHlsAdBoundary();
            return;
        }
        if (hlsAdBoundaryUnavailable || next.equals(hlsAdBoundary.range())) return;
        try {
            // Read native options only when ownership changes, never on ordinary progress ticks.
            String currentEnd = hlsAdOption("end");
            if (hlsAdOriginalEnd == null) {
                String observedEnd = hlsAdOption("end");
                String end = observedEnd == null ? null : hlsAdBoundary.resolveBaselineOption("end", observedEnd, "none");
                String length = hlsAdOption("length");
                String loopA = hlsAdOption("ab-loop-a");
                String loopB = hlsAdOption("ab-loop-b");
                String observedKeep = hlsAdOption("keep-open");
                String observedPause = hlsAdOption("keep-open-pause");
                String keep = observedKeep == null ? null : hlsAdBoundary.resolveBaselineOption("keep-open", observedKeep, "no");
                String pause = observedPause == null ? null : hlsAdBoundary.resolveBaselineOption("keep-open-pause", observedPause, "yes");
                if (!"none".equals(end) || !"none".equals(length)
                        || !"no".equals(loopA) || !"no".equals(loopB)
                        || keep == null || pause == null) {
                    disableHlsAdClip("unknown-or-user-range");
                    return;
                }
                hlsAdOriginalEnd = end;
                hlsAdOriginalKeepOpen = keep;
                hlsAdOriginalKeepOpenPause = pause;
                if (!applyHlsAdOption("keep-open", "always")
                        || !applyHlsAdOption("keep-open-pause", "no")
                        || !setHlsAdOption("loop-file", "no")
                        || !"always".equals(hlsAdOption("keep-open"))
                        || !"no".equals(hlsAdOption("keep-open-pause"))) {
                    throw new IllegalStateException("clip lifecycle options rejected");
                }
            } else if (!MpvHlsAdBoundaryState.sameOptionValue(hlsAdAppliedEnd, currentEnd)) {
                restoreHlsAdBoundary();
                disableHlsAdClip("end-changed");
                return;
            }
            String end = String.format(Locale.US, "%.3f", next.startMs() / SECONDS_TO_MS);
            if (!applyHlsAdOption("end", end)) throw new IllegalStateException("clip end rejected");
            hlsAdAppliedEnd = end;
            String observed = hlsAdOption("end");
            if (!MpvHlsAdBoundaryState.sameOptionValue(end, observed)) {
                throw new IllegalStateException("clip end not observed");
            }
            hlsAdBoundary.arm(next);
            PlaybackTrace.log("mpv-adblock", playbackTraceId,
                    "clip armed start=%d end=%d mode=native-output-boundary generation=%d readback=%s",
                    next.startMs(), next.endMs(), propertyGeneration.get(), observed);
        } catch (RuntimeException rejected) {
            restoreHlsAdBoundary();
            disableHlsAdClip("set-failed");
        }
    }

    private String hlsAdOption(String option) {
        String observed = stringProperty("options/" + option, null);
        return observed != null ? observed : nativeStringProperty("options/" + option, null);
    }

    private void disableHlsAdClip(String reason) {
        hlsAdBoundaryUnavailable = true;
        PlaybackTrace.log("mpv-adblock", playbackTraceId,
                "clip unavailable generation=%d reason=%s", propertyGeneration.get(), reason);
    }

    private boolean handleHlsAdBoundaryEof(boolean unloaded) {
        if (!currentLikelyHls || stopping || released || playerError != null || mediaItem == null
                || vodQueue != null || committedVodQueue != null) return false;
        if (adRecovery != null && adRecovery.awaitingLoadedFile()) return true;
        if (!fileLoaded || isFailedLoadedMedia() || !Setting.isAdblock()) return false;
        long durationMs = effectiveHlsDurationMs();
        long position = doubleSecondsToMs(doubleProperty("playback-time",
                cachedPositionMs / SECONDS_TO_MS), cachedPositionMs);
        if (adRecovery != null) {
            // A valid short tail may end before there are two distinct position samples.
            if (durationMs > 0 && (position >= durationMs - 250 || cachedPositionMs >= durationMs - 250)) return false;
            if (adRecovery.watching() && (durationMs <= 0 || adRecovery.targetMs >= durationMs - 15000)) return false;
            if (unloaded || adRecovery.watching()) reloadHlsAfterAd(unloaded ? "unloaded" : "early-eof");
            return true;
        }
        if (hlsAdBoundary.suppressesEof(position, durationMs)) {
            eofReached = false;
            return true;
        }
        long target = unloaded
                ? hlsAdBoundary.consumeEndFile(position, seekPositionState.hasTarget())
                : hlsAdBoundary.consumeEof(position, seekPositionState.hasTarget());
        if (target < 0) return false;
        PlaybackTrace.log("mpv-adblock", playbackTraceId,
                "clip reached position=%d target=%d generation=%d unloaded=%s",
                position, target, propertyGeneration.get(), unloaded);
        eofReached = false;
        if (durationMs > 0 && target >= durationMs - 1) {
            if (unloaded) forgetHlsAdOptions();
            else restoreHlsAdBoundary();
            hlsAdBoundary.clear();
            if (!repeatOne) markPlaybackEnded("adblock:terminal-boundary");
            else if (!unloaded) seekToPosition(0, false);
            else {
                adRecovery = new MpvHlsAdRecovery(propertyGeneration.get(), 0, false);
                reloadHlsAfterAd("repeat");
            }
        } else if (unloaded) {
            adRecovery = new MpvHlsAdRecovery(propertyGeneration.get(), target, false);
            reloadHlsAfterAd("unloaded");
        } else {
            seekToPosition(target, true);
        }
        return true;
    }

    private boolean recoveringAd() {
        return adRecovery != null && !adRecovery.watching();
    }

    private long effectiveHlsDurationMs() {
        long nativeDuration = doublePropertyMs("duration", C.TIME_UNSET);
        if (nativeDuration > 0) return nativeDuration;
        return cachedDurationMs > 0 ? cachedDurationMs : C.TIME_UNSET;
    }

    private boolean hasActiveHlsAdClipOptions() {
        return hlsAdOriginalEnd != null || hlsAdClipStillActive;
    }

    private void clearAdRecovery() {
        mainHandler.removeCallbacks(adRecoveryTimeout);
        adRecovery = null;
        adTracks = null;
        pendingAdPrimaryExternalKey = null;
        pendingAdSecondaryExternalKey = null;
        adWaitingForCache = false;
    }

    private void armAdDeadline() {
        mainHandler.removeCallbacks(adRecoveryTimeout);
        if (adRecovery != null && playWhenReady && !adWaitingForCache) {
            mainHandler.postDelayed(adRecoveryTimeout, MpvSeekPositionState.TARGET_TIMEOUT_MS);
        }
    }

    private void onAdRecoveryTimeout() {
        if (adRecovery == null || !playWhenReady || released || stopping || playerError != null) return;
        if (adRecovery.watching()) {
            clearAdRecovery();
            return;
        }
        if (adWaitingForCache) return;
        if (fileLoaded && nativeBooleanProperty("paused-for-cache", booleanProperty("paused-for-cache", false))) {
            adWaitingForCache = true;
            return;
        }
        reloadHlsAfterAd("timeout");
    }

    private void reloadHlsAfterAd(String reason) {
        if (adRecovery == null || released || stopping || playerError != null) return;
        if (!adRecovery.reserveReload() || TextUtils.isEmpty(currentPlayableUri)) {
            fail(new IOException("HLS recovery failed: " + reason), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
            return;
        }
        long target = adRecovery.targetMs;
        String primarySid = propertySnapshot.string("sid");
        String secondarySid = propertySnapshot.string("secondary-sid");
        String primaryExternalKey = externalSubtitleKeyForSelection(primarySid, "current-tracks/sub/id");
        String secondaryExternalKey = externalSubtitleKeyForSelection(secondarySid, "current-tracks/sub2/id");
        adTracks = new AdTracks(propertySnapshot.string("aid"), primarySid, secondarySid,
                primaryExternalKey, secondaryExternalKey, List.copyOf(subtitleSources.configs.values()));
        pendingAdPrimaryExternalKey = null;
        pendingAdSecondaryExternalKey = null;
        loadedExternalSubtitleIds.clear();
        pendingSubtitleGeneration++;
        mainHandler.removeCallbacks(loadStartRetryRunnable);
        mainHandler.removeCallbacks(endFileValidationRunnable);
        clearCoalescedPropertyEvents();
        pendingVodAdSeek = null;
        hlsAdBoundary.clear();
        forgetHlsAdOptions();
        seekPositionState.clear();
        hlsProxy.cancelAutomaticPreloadForDiscontinuity();
        resetCacheTimelineForSeek(target);
        cacheObserverState.onPlaybackDiscontinuity(SystemClock.elapsedRealtime());
        cachedPositionMs = initialSeekPositionMs = target;
        loadStartPositionMs = C.TIME_UNSET;
        fileLoaded = playbackRestarted = loadStarted = eofReached = false;
        adWaitingForCache = false;
        playbackState = Player.STATE_BUFFERING;
        loading = true;
        try {
            int result = loadHlsAtCurrentUri();
            PlaybackTrace.log("mpv-adblock", playbackTraceId,
                    "reopen reason=%s generation=%d target=%d attempt=1 result=%d",
                    reason, propertyGeneration.get(), target, result);
            if (result < 0) {
                fail(new IOException("HLS recovery loadfile: " + result), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
                return;
            }
        } catch (RuntimeException error) {
            fail(error, PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
            return;
        }
        armAdDeadline();
        startStateRefresh();
        invalidateState();
    }

    private void observeAdProgress(PropertyUpdate update) {
        if (adRecovery == null || !fileLoaded || adWaitingForCache || !(update.value() instanceof Number value)
                || !Double.isFinite(value.doubleValue()) || value.doubleValue() < 0) return;
        long position = doubleSecondsToMs(value, -1);
        if (!adRecovery.confirms(update.generation(), update.receivedNanos(), position, playWhenReady)) return;
        boolean recovering = recoveringAd();
        clearAdRecovery();
        if (!recovering) return;
        hlsAdBoundary.playbackRestarted(position);
        hlsAdBoundary.playbackPositionChanged(position);
        if (hlsAdBoundary.range() == null) restoreHlsAdBoundary();
        PlaybackTrace.log("mpv-adblock", playbackTraceId,
                "resumed generation=%d observed=%d playing=%s", update.generation(), position, playWhenReady);
        playbackState = Player.STATE_READY;
        loading = false;
        invalidateState();
    }

    private void restoreHlsAdBoundary() {
        if (hlsAdOriginalEnd != null && initialized) {
            boolean restored = restoreHlsAdOption("end", hlsAdAppliedEnd, hlsAdOriginalEnd);
            restored &= restoreHlsAdOption("keep-open", "always", hlsAdOriginalKeepOpen);
            restored &= restoreHlsAdOption("keep-open-pause", "no", hlsAdOriginalKeepOpenPause);
            restored &= restoreHlsAdOption("loop-file", "no", repeatOne ? "inf" : "no");
            if (!restored) {
                hlsAdClipStillActive = true;
                disableHlsAdClip("restore-failed");
            } else {
                hlsAdClipStillActive = false;
            }
        }
        forgetHlsAdOptions();
    }

    private void forgetHlsAdOptions() {
        hlsAdOriginalEnd = null;
        hlsAdOriginalKeepOpen = null;
        hlsAdOriginalKeepOpenPause = null;
        hlsAdAppliedEnd = null;
        hlsAdBoundary.arm(null);
    }

    private boolean restoreHlsAdOption(String option, String applied, String original) {
        if (applied == null) return true;
        String current = hlsAdOption(option);
        if (current != null && !hlsAdBoundary.shouldRestoreOption(option, applied, original, current)) return true;
        if (original.equals(current)) return true;
        if (!setHlsAdOption(option, original)) return false;
        String after = hlsAdOption(option);
        return after != null && MpvHlsAdBoundaryState.sameOptionValue(original, after);
    }

    private boolean setHlsAdOption(String option, String value) {
        try {
            if (mpvSetPropertyString("file-local-options/" + option, value) < 0) return false;
            propertyCache.put("options/" + option, value);
            return true;
        } catch (Throwable unavailable) {
            return false;
        }
    }

    private boolean applyHlsAdOption(String option, String value) {
        if (!setHlsAdOption(option, value)) return false;
        hlsAdBoundary.recordAppliedOption(option, value);
        return true;
    }

    @Override
    protected ListenableFuture<?> handleSetPlaybackParameters(PlaybackParameters playbackParameters) {
        this.playbackParameters = playbackParameters;
        if (initialized) safeSetPropertyDouble("speed", playbackParameters.speed);
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSetVolume(float volume, int volumeOperationType) {
        this.volume = Math.max(0f, Math.min(1f, volume));
        if (initialized) safeSetPropertyDouble("volume", this.volume * 100.0);
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSetTextOffsetMs(long offsetMs) {
        textOffsetMs = offsetMs;
        applyTextOffset();
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleSetAudioOffsetMs(long offsetMs) {
        audioOffsetMs = offsetMs;
        applyAudioOffset();
        invalidateState();
        return Futures.immediateVoidFuture();
    }

    public void setSubtitleStyle(float textSize, float position) {
        subtitleTextSize = textSize;
        subtitlePosition = position;
        applySubtitleStyle();
        invalidateState();
    }

    public void setVideoAspect(float aspectRatio, boolean stretch) {
        float normalized = Float.isFinite(aspectRatio) && aspectRatio > 0f ? aspectRatio : 0f;
        if (Float.compare(videoAspectRatio, normalized) == 0 && stretchVideo == stretch) return;
        videoAspectRatio = normalized;
        stretchVideo = stretch;
        applyVideoAspect();
    }

    public void prepareTerminalRelease() {
        if (surfaceTeardownPolicy.requestTerminalRelease()) {
            SpiderDebug.log("mpv", "terminal Surface release requested player=%s", identity(this));
        }
    }

    public String getAudioSpdifCodecs() {
        return activeAudioSpdif;
    }

    public void setPlaybackTraceId(String playbackTraceId) {
        this.playbackTraceId = PlaybackTrace.normalize(playbackTraceId);
    }

    public String getPlaybackTraceId() {
        return playbackTraceId;
    }

    /** Sends an application-owned script message without exposing MPVLib to UI code. */
    public boolean sendScriptMessage(String message, String... args) {
        if (!initialized || TextUtils.isEmpty(message)) return false;
        String[] command = new String[2 + (args == null ? 0 : args.length)];
        command[0] = "script-message";
        command[1] = message;
        if (args != null) System.arraycopy(args, 0, command, 2, args.length);
        return enqueueMpvCommand(command);
    }

    /** Lua-owned state cached on the main thread; no synchronous native reads. */
    public boolean isCustomButtonActive(String id) {
        return !TextUtils.isEmpty(id) && ("," + customButtonStates + ",").contains("," + id + ",");
    }

    public void addCustomButtonStateListener(Runnable listener) {
        if (!released && !customButtonStateListeners.contains(listener)) {
            customButtonStateListeners.add(listener);
        }
    }

    public void removeCustomButtonStateListener(Runnable listener) {
        customButtonStateListeners.remove(listener);
    }

    private void setCustomButtonStates(String states) {
        if (customButtonStates.equals(states)) return;
        customButtonStates = states;
        for (Runnable listener : List.copyOf(customButtonStateListeners)) listener.run();
    }

    public PlaybackRoute.Resolution getPlaybackRouteResolution() {
        return PlaybackRoute.resolve(currentPlayableUri);
    }

    @Nullable
    public PlaybackResourceClassifier.Classification getResourceClassification() {
        PlaybackResourceClassifier.Classification current = resourceClassification;
        PlaybackResourceClassifier.Classification proxy = hlsProxy.resourceClassification();
        if (proxy != null) current = PlaybackResourceClassifier.merge(current, proxy);
        if (current == null) return null;
        try {
            return PlaybackResourceClassifier.observePlayer(current, isCurrentMediaItemLive(), getDuration());
        } catch (Throwable ignored) {
            return current;
        }
    }

    public void setLutShader(@Nullable MpvLutShader shader) {
        lutShader = shader;
        applyShaderPipeline(false);
    }

    public void setLutPreviewProgress(float progress) {
        if (!initialized || lutShader == null || !lutShader.isPreview()) return;
        float value = Math.max(0f, Math.min(1f, progress));
        safeCommand(new String[]{
                "change-list", "glsl-shader-opts", "append",
                lutShader.getPreviewOptionKey() + "=" + String.format(Locale.US, "%.5f", value)});
    }

    public AutoCacheBaselineResult applyAutoCacheBaseline(long forwardBytes, long backBytes) {
        if (!autoCacheBaselineState.stage(
                config.performanceOptionsPriority(), forwardBytes, backBytes)) {
            return AutoCacheBaselineResult.REJECTED;
        }
        if (!initialized) {
            PlaybackTrace.log("mpv-auto", playbackTraceId,
                    "action=initial-cache result=staged forwardBytes=%d backBytes=%d",
                    forwardBytes, backBytes);
            return AutoCacheBaselineResult.STAGED;
        }
        boolean applied = applyAutoCacheBaselineToNative();
        PlaybackTrace.log("mpv-auto", playbackTraceId,
                "action=initial-cache result=%s forwardBytes=%d backBytes=%d",
                applied ? "applied" : "failed", forwardBytes, backBytes);
        return applied ? AutoCacheBaselineResult.APPLIED : AutoCacheBaselineResult.FAILED;
    }

    public void clearAutoCacheBaseline() {
        autoCacheBaselineState.clear();
    }

    public boolean updateAutomaticPreloadControl(
            boolean automatic,
            boolean resourceAllowed,
            boolean trafficAllowed) {
        return hlsProxy.updateAutomaticPreloadControl(
                automatic, resourceAllowed, trafficAllowed);
    }

    public void requestAutomaticHlsPreload(long positionMs) {
        hlsProxy.requestAutomaticPreload(
                positionMs,
                selectedHlsBitsPerSecond());
    }

    private void requestHlsPreload(long positionMs) {
        if (!currentLikelyHls) return;
        if (playWhenReady) {
            hlsProxy.preloadAround(positionMs);
        } else {
            hlsProxy.preloadWhilePaused(positionMs, selectedHlsBitsPerSecond());
        }
    }

    private long selectedHlsBitsPerSecond() {
        MpvHlsProxy.HlsVariant selected = MpvHlsProxy.resolveSelectedVariant(
                hlsProxy.variantSnapshot().variants(), cachedSelectedHlsBitrate);
        return selected == null ? 0 : selected.selectionBitsPerSecond();
    }

    public AutoHlsBitrateResult applyAutoHlsBitrate(String option) {
        if (!autoHlsBitrateState.stage(
                config.performanceOptionsPriority(),
                config.automaticHlsVariant(),
                option)) {
            return AutoHlsBitrateResult.REJECTED;
        }
        if (!initialized) {
            PlaybackTrace.log("mpv-hls-variant", playbackTraceId,
                    "action=apply-option result=staged target=%s",
                    autoHlsBitrateState.snapshot().stagedOption());
            return AutoHlsBitrateResult.STAGED;
        }
        boolean applied = applyAutoHlsBitrateToNative();
        PlaybackTrace.log("mpv-hls-variant", playbackTraceId,
                "action=apply-option result=%s target=%s",
                applied ? "applied" : "failed",
                autoHlsBitrateState.snapshot().stagedOption());
        return applied ? AutoHlsBitrateResult.APPLIED
                : AutoHlsBitrateResult.FAILED;
    }

    public void clearAutoHlsBitrate() {
        autoHlsBitrateState.clear();
    }

    /** Cached track/proxy HLS state; this method never performs a native query. */
    public AutoHlsRuntimeSnapshot getAutoHlsRuntimeSnapshot() {
        MpvHlsProxy.HlsVariantSnapshot proxy = hlsProxy.variantSnapshot();
        List<HlsVariant> variants = new ArrayList<>(proxy.variants().size());
        for (MpvHlsProxy.HlsVariant variant : proxy.variants()) {
            variants.add(toPublicVariant(variant));
        }
        MpvHlsProxy.HlsVariant selected = MpvHlsProxy.resolveSelectedVariant(
                proxy.variants(), cachedSelectedHlsBitrate);
        MpvAutoHlsBitrateState.Snapshot option = autoHlsBitrateState.snapshot();
        return new AutoHlsRuntimeSnapshot(
                currentLikelyHls,
                variants,
                selected == null ? null : toPublicVariant(selected),
                saturatingMultiply(cachedCacheSpeedBytesPerSecond, 8L),
                isFreshCacheSpeedSample(SystemClock.elapsedRealtime()),
                cachedCacheUnderrun,
                cachedCacheUnderrunCount,
                option.stagedOption(),
                option.acceptedOption(),
                option.observedBitsPerSecond(),
                option.observedCount());
    }

    /** Proxy-only upstream and disk facts; this never trusts MPV loopback speed. */
    public AutoHlsPreloadRuntimeSnapshot getAutoHlsPreloadRuntimeSnapshot() {
        MpvHlsProxy.PreloadRuntimeSnapshot proxy =
                hlsProxy.preloadRuntimeSnapshot(SystemClock.elapsedRealtime());
        return new AutoHlsPreloadRuntimeSnapshot(
                proxy.preloadConfigured(),
                proxy.vod(),
                proxy.upstreamBitsPerSecond(),
                proxy.throughputKnown(),
                proxy.throughputFresh(),
                proxy.throughputSampleAtElapsedMs(),
                proxy.throughputAgeMs(),
                proxy.acceptedThroughputSamples(),
                proxy.rejectedThroughputSamples(),
                proxy.lastThroughputRejectReason(),
                proxy.foregroundRequests(),
                proxy.cacheEnabled(),
                proxy.cacheStorageKnown(),
                proxy.cacheBudgetAvailable(),
                proxy.cacheCircuitOpen(),
                proxy.cachePhysicalBytes(),
                proxy.cacheReservedBytes(),
                proxy.cacheNewWriteBudgetBytes(),
                proxy.cacheEffectiveCapacityBytes(),
                proxy.preloadTasks());
    }

    public enum AutoCacheBaselineResult {
        REJECTED("rejected", false, false),
        STAGED("staged", true, true),
        APPLIED("applied", true, false),
        FAILED("failed", false, false);

        private final String label;
        private final boolean accepted;
        private final boolean staged;

        AutoCacheBaselineResult(String label, boolean accepted, boolean staged) {
            this.label = label;
            this.accepted = accepted;
            this.staged = staged;
        }

        public String label() {
            return label;
        }

        public boolean accepted() {
            return accepted;
        }

        public boolean staged() {
            return staged;
        }
    }

    public enum AutoHlsBitrateResult {
        REJECTED("rejected", false, false),
        STAGED("staged", true, true),
        APPLIED("applied", true, false),
        FAILED("failed", false, false);

        private final String label;
        private final boolean accepted;
        private final boolean staged;

        AutoHlsBitrateResult(String label, boolean accepted, boolean staged) {
            this.label = label;
            this.accepted = accepted;
            this.staged = staged;
        }

        public String label() {
            return label;
        }

        public boolean accepted() {
            return accepted;
        }

        public boolean staged() {
            return staged;
        }
    }

    public record HlsVariant(
            long bandwidthBitsPerSecond,
            long averageBandwidthBitsPerSecond,
            int width,
            int height) {

        public HlsVariant {
            bandwidthBitsPerSecond = Math.max(0, bandwidthBitsPerSecond);
            averageBandwidthBitsPerSecond = Math.max(0,
                    averageBandwidthBitsPerSecond);
            width = Math.max(0, width);
            height = Math.max(0, height);
        }

        public long selectionBitsPerSecond() {
            return bandwidthBitsPerSecond > 0
                    ? bandwidthBitsPerSecond : averageBandwidthBitsPerSecond;
        }
    }

    public record AutoHlsRuntimeSnapshot(
            boolean likelyHls,
            List<HlsVariant> variants,
            @Nullable HlsVariant selectedVariant,
            long rawInputBitsPerSecond,
            boolean rawInputRateUsable,
            boolean underrun,
            long underrunCount,
            String stagedOption,
            String acceptedOption,
            long observedBitsPerSecond,
            int observedCount) {

        public AutoHlsRuntimeSnapshot {
            variants = variants == null ? List.of() : List.copyOf(variants);
            rawInputBitsPerSecond = Math.max(0, rawInputBitsPerSecond);
            underrunCount = Math.max(0, underrunCount);
            stagedOption = stagedOption == null ? "" : stagedOption;
            acceptedOption = acceptedOption == null ? "" : acceptedOption;
            observedCount = Math.max(0, observedCount);
        }
    }

    public record AutoHlsPreloadRuntimeSnapshot(
            boolean preloadConfigured,
            boolean vod,
            long upstreamBitsPerSecond,
            boolean throughputKnown,
            boolean throughputFresh,
            long throughputSampleAtElapsedMs,
            long throughputAgeMs,
            int acceptedThroughputSamples,
            int rejectedThroughputSamples,
            String lastThroughputRejectReason,
            int foregroundRequests,
            boolean cacheEnabled,
            boolean cacheStorageKnown,
            boolean cacheBudgetAvailable,
            boolean cacheCircuitOpen,
            long cachePhysicalBytes,
            long cacheReservedBytes,
            long cacheNewWriteBudgetBytes,
            long cacheEffectiveCapacityBytes,
            int preloadTasks) {

        public AutoHlsPreloadRuntimeSnapshot {
            upstreamBitsPerSecond = Math.max(0, upstreamBitsPerSecond);
            acceptedThroughputSamples = Math.max(0, acceptedThroughputSamples);
            rejectedThroughputSamples = Math.max(0, rejectedThroughputSamples);
            lastThroughputRejectReason = lastThroughputRejectReason == null
                    ? "none" : lastThroughputRejectReason;
            foregroundRequests = Math.max(0, foregroundRequests);
            cachePhysicalBytes = Math.max(0, cachePhysicalBytes);
            cacheReservedBytes = Math.max(0, cacheReservedBytes);
            cacheNewWriteBudgetBytes = Math.max(0, cacheNewWriteBudgetBytes);
            cacheEffectiveCapacityBytes = Math.max(0, cacheEffectiveCapacityBytes);
            preloadTasks = Math.max(0, preloadTasks);
        }
    }

    /** Observer-only cache snapshot for UI diagnostics and periodic telemetry. */
    public PlayerCacheState getCacheState() {
        return buildCacheState();
    }

    /** Observer-only cache snapshot for periodic telemetry; never queries native properties. */
    public PlayerCacheState getCachedCacheState() {
        return buildCacheState();
    }

    private PlayerCacheState buildCacheState() {
        MpvCacheTimeState.Snapshot cacheTime = cacheTimeState.snapshot();
        return new PlayerCacheState(
                cacheObserverState.hasObservedValues(),
                config.cache(),
                cachedCacheIdle,
                cachedCacheUnderrun,
                cachedCacheBof,
                cachedCacheEof,
                cachedCacheBufferingState,
                cachedCacheDurationMs,
                cachedCacheEndMs,
                cachedCacheReaderPositionMs,
                cachedCacheForwardBytes,
                cachedCacheTotalBytes,
                cachedCacheFileBytes,
                cachedCacheSpeedBytesPerSecond,
                effectiveDemuxerMaxBytes,
                config.demuxerMaxBackBytes(),
                cacheTime.master().label(),
                cacheTime.reason().label(),
                cacheTime.cacheSeconds(),
                cacheTime.readaheadSeconds(),
                cacheTime.hysteresisSeconds(),
                cacheTime.observedOptions());
    }

    public String getRenderDiagnostics() {
        refreshRenderState(MpvDiagnosticsPolicy.Request.PANEL);
        String requested = isConfiguredVulkan() ? "vulkan" : "opengl";
        String currentVo = cachedCurrentVo;
        String currentGpuContext = cachedCurrentGpuContext;
        String gpuApi = cachedGpuApi;
        boolean runtimeReported = !TextUtils.isEmpty(currentVo)
                || !TextUtils.isEmpty(currentGpuContext)
                || !TextUtils.isEmpty(gpuApi);
        String actual = runtimeReported
                ? (isRuntimeVulkan(currentVo, currentGpuContext, gpuApi) ? "vulkan" : "opengl")
                : "等待上报";
        return "请求 " + requested
                + " / 实际 " + actual
                + " / vo " + emptyDash(currentVo)
                + " / context " + emptyDash(currentGpuContext)
                + " / api " + emptyDash(gpuApi);
    }

    public String getRuntimeDiagnostics() {
        refreshRuntimeDiagnostics(MpvDiagnosticsPolicy.Request.PANEL);
        String hwdec = TextUtils.isEmpty(cachedHwdecCurrent) ? "等待上报" : cachedHwdecCurrent;
        String ao = TextUtils.isEmpty(cachedCurrentAo) ? "等待上报" : cachedCurrentAo;
        String audioDevice = cachedAudioDevice;
        return joinParts(
                "hwdec " + hwdec,
                "ao " + ao,
                TextUtils.isEmpty(audioDevice) ? "" : "device " + shortText(audioDevice, 32),
                formatAvSync(),
                formatDisplayFps(),
                formatDisplaySync(),
                formatShader());
    }

    /** Whole-device GPU sampling is owned by the panel's background resource monitor. */
    public String getGpuLoadDiagnostics() {
        return "";
    }

    public void setGpuLoadDiagnosticsEnabled(boolean enabled) {
    }

    /** Cached values from mpv runtime property observers; never falls back to requested config. */
    public String getObservedHwdecCurrent() {
        return !observedHwdecCurrent || cachedHwdecCurrent == null ? "" : cachedHwdecCurrent;
    }

    public boolean hasObservedHwdecCurrent() {
        return observedHwdecCurrent;
    }

    /** Cached values from mpv runtime property observers; never falls back to requested config. */
    public String getObservedCurrentVideoOutput() {
        return !observedCurrentVo || cachedCurrentVo == null ? "" : cachedCurrentVo;
    }

    public boolean hasObservedCurrentVideoOutput() {
        return observedCurrentVo;
    }

    public boolean isAndroidFelActive() {
        return androidFelActive;
    }

    public boolean isNativeOutputSelectionReady() {
        return fileLoaded;
    }

    public boolean isObservedVulkanRenderer() {
        return "androidvk".equals(cachedCurrentGpuContext);
    }

    /** The native VO accepted a frame in this seek/reconfigure epoch. This is
     * submission evidence, not a physical display presentation timestamp. */
    public boolean hasSubmittedVideoFrame() {
        return videoFrameSubmitted;
    }

    public long videoRecoveryInterruption() { return videoRecoveryInterruption; }

    public long observedVideoRecoveryPositionMs() { return cachedPositionMs; }

    public boolean hasMissingVideoOutput() {
        return mediaItem != null && fileLoaded && playbackRestarted && !released && !stopping && !eofReached
                && vodQueue == null && cachedPositionMs > 0 && isPlayingInternal() && !cachedNativeSeeking && !seekPositionState.hasTarget()
                && !videoFrameSubmitted && !firstVideoFrameReported && !videoDisabledByUser
                && !isDisabledTrackChoice(config.extraOptions().get("vid"))
                && currentTracks.containsType(C.TRACK_TYPE_VIDEO);
    }

    private boolean reportFirstSubmittedVideoFrame() {
        if (!fileLoaded || !videoFrameSubmitted || firstVideoFrameReported) return false;
        firstVideoFrameReported = true;
        newlyRenderedFirstFrame = true;
        return true;
    }

    public long getDroppedFrames() {
        return Math.max(0, cachedDecoderDroppedFrames) + Math.max(0, cachedOutputDroppedFrames);
    }

    public boolean hasObservedDroppedFrames() {
        return observedDroppedFrames;
    }

    public long getObservedDroppedFrames() {
        return Math.max(0, cachedDecoderDroppedFrames) + Math.max(0, cachedOutputDroppedFrames);
    }

    /**
     * True while the BUFFERING currently published exists because of a seek.
     *
     * <p>Rebuffer statistics drive the network guard and the HLS variant policy, and a seek
     * is a user action rather than evidence that the source cannot keep up. Callers use this
     * to keep the seek window out of those counters.
     */
    public boolean isSeekBuffering() {
        return seekBufferingActive;
    }

    /** Cached observer values only; this method never queries MPV synchronously. */
    public FrameTimingSnapshot getFrameTimingSnapshot() {
        double displayFps = cachedEstimatedDisplayFps > 0
                ? cachedEstimatedDisplayFps : cachedDisplayFps;
        return new FrameTimingSnapshot(
                Math.max(0, cachedDecoderDroppedFrames),
                Math.max(0, cachedOutputDroppedFrames),
                Math.max(0, cachedMistimedFrames),
                Math.max(0, cachedDelayedFrames),
                cachedAvSyncSeconds,
                getObservedContentFrameRate(),
                displayFps > 0 && Double.isFinite(displayFps) ? displayFps : 0,
                observedDroppedFrames);
    }

    public record FrameTimingSnapshot(
            long decoderDroppedFrames,
            long outputDroppedFrames,
            long mistimedFrames,
            long delayedFrames,
            double avSyncSeconds,
            float contentFrameRate,
            double displayFrameRate,
            boolean observed) {
    }

    public float getObservedContentFrameRate() {
        return cachedContentFrameRate > 0 && Float.isFinite(cachedContentFrameRate) ? cachedContentFrameRate : 0f;
    }

    public float getObservedDisplayFrameRate() {
        double value = cachedEstimatedDisplayFps > 0 ? cachedEstimatedDisplayFps : cachedDisplayFps;
        return value > 0 && Double.isFinite(value) && value <= Float.MAX_VALUE ? (float) value : 0f;
    }

    @Override
    protected ListenableFuture<?> handleSetVideoOutput(Object videoOutput) {
        this.videoOutput = videoOutput;
        setVideoOutput(videoOutput);
        return Futures.immediateVoidFuture();
    }

    @Override
    protected ListenableFuture<?> handleClearVideoOutput(@Nullable Object videoOutput) {
        if (videoOutput == null || videoOutput == this.videoOutput) {
            this.videoOutput = null;
            withdrawShortTailCacheOverlay();
            clearVideoOutput();
            resumePendingSurfaceLoad();
        }
        return Futures.immediateVoidFuture();
    }

    @Override
    public void eventProperty(String property) {
        dispatchProperty(property, null);
    }

    @Override
    public void eventProperty(String property, long value) {
        dispatchProperty(property, value);
    }

    @Override
    public void eventProperty(String property, boolean value) {
        dispatchProperty(property, value);
    }

    @Override
    public void eventProperty(String property, String value) {
        dispatchProperty(property, value);
    }

    @Override
    public void eventProperty(String property, double value) {
        dispatchProperty(property, value);
    }

    @Override
    public void event(int eventId) {
        var slot = vodQueue;
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_START_FILE && slot != null && slot.localProxyTransport != null
                && slot.localProxyTransport.beginLocalProxyTransition()) slot.localProxyTransitioning = true;
        long generation = eventId == MPVLib.MpvEvent.MPV_EVENT_START_FILE
                ? propertyGeneration.incrementAndGet() : propertyGeneration.get();
        boolean seekEvidenceEvent = eventId == MPVLib.MpvEvent.MPV_EVENT_SEEK
                || eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART;
        long receivedNanos = seekEvidenceEvent ? System.nanoTime() : 0L;
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_SEEK) shortTailSeekAtNanos = receivedNanos;
        if (eventId == MPVLib.MpvEvent.MPV_EVENT_START_FILE) propertySnapshot.diagnosticBegin(generation);
        diagnostics.event(eventId, generation);
        postToMain(() -> {
            if (released) return;
            if (holdVodQueueEvent(eventId, generation)) return;
            if (generation != propertyGeneration.get() && (seekEvidenceEvent || eventId == MPVLib.MpvEvent.MPV_EVENT_END_FILE
                    || eventId == MPVLib.MpvEvent.MPV_EVENT_IDLE)) return;
            if (eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART) lastRestartNanos = receivedNanos;
            if (eventId == MPVLib.MpvEvent.MPV_EVENT_START_FILE) propertySnapshot.beginFile(generation);
            if (seekEvidenceEvent && pendingVodAdSeek != null) {
                if (eventId == MPVLib.MpvEvent.MPV_EVENT_SEEK) pendingVodAdSeek.noteSeekStarted(generation, receivedNanos);
                else pendingVodAdSeek.noteRestart(generation, receivedNanos);
            }
            if (generation == propertyGeneration.get()) {
                if (eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED) {
                    shortTailFileGeneration = generation;
                    shortTailPositionGeneration = -1;
                    shortTailRestartAtNanos = 0;
                }
                if (eventId == MPVLib.MpvEvent.MPV_EVENT_SEEK) withdrawShortTailCacheOverlay();
                if (eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART) shortTailRestartAtNanos = receivedNanos;
            }
            handleEvent(eventId);
        });
    }

    @Override
    public void eventPropertyNode(String property, String json) {
        if (released) return;
        if (json == null) PlaybackTrace.log("mpv-native", playbackTraceId,
                "NODE snapshot rejected for %s: invalid or over bounded serializer limits; no synchronous fallback", property);
        if ("demuxer-cache-state".equals(property)) {
            dispatchProperty(property, json);
            return;
        }
        if ("chapter-list".equals(property)) {
            dispatchProperty(property, json);
            return;
        }
        if (!"track-list".equals(property)) return;
        MpvPropertySnapshot.TrackList tracks = MpvPropertySnapshot.TrackList.parse(json);
        if (!tracks.valid()) PlaybackTrace.log("mpv-native", playbackTraceId,
                "track snapshot rejected: invalid or oversized NODE; no synchronous fallback");
        dispatchProperty(property, tracks);
    }

    @Override
    public void eventCommandReply(long requestId, int error) {
        diagnostics.command("async-reply", requestId, error, "completed", -1);
        if (requestId == pendingOsdSurfaceRequestId) {
            postToMain(() -> handleOsdSurfaceReply(requestId, error));
            return;
        }
        if (error >= MPVLib.MpvError.MPV_ERROR_SUCCESS) return;
        postToMain(() -> {
            String message = "asynchronous command failed request=" + requestId + " error=" + error;
            Log.e(TAG, message);
            rememberLog(message);
            markFailureSignal(message);
        });
    }

    @Override
    public void endFile(int reason, int error, String errorText) {
        var pending = vodQueue;
        if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF && pending != null && pending.localProxyTransport != null
                && pending.localProxyTransport.beginLocalProxyTransition()) pending.localProxyTransitioning = true;
        diagnostics.endFile(reason, error);
        long generation = propertyGeneration.get();
        postToMain(() -> {
            if (holdVodQueueEvent(MPVLib.MpvEvent.MPV_EVENT_END_FILE, generation)) {
                var slot = vodQueue;
                if (slot != null && generation == slot.baseGeneration) slot.heldEnd = new DeferredVodEnd(reason, error, errorText);
                return;
            }
            if (generation == propertyGeneration.get()) handleEndFile(reason, error, errorText);
        });
    }

    @Override
    public void logMessage(String prefix, int level, String text) {
        if (released) return;
        diagnostics.nativeLog(prefix, level, text);
        if (MpvDiagnosticCollector.isHook(text)) return;
        int performanceKind = MpvDiagnosticsPolicy.felPerformanceKind(prefix, level, text);
        if (performanceKind >= 0) {
            // Diagnostic measurements are persisted directly, never sent through playback state.
            return;
        }
        // Added INFO coverage must not introduce new inputs to the legacy recovery policy.
        if (diagnosticLogLevelApplied && !MpvDiagnosticsPolicy.includedByLogLevel(prefix, level, diagnosticBaseMsgLevel)) return;
        String line = MpvDiagnosticsPolicy.redactSensitive(prefix + ": " + text);
        String traceId = playbackTraceId;
        long logGeneration = propertyGeneration.get();
        long logMediaGeneration = mediaGeneration.get();
        boolean debug = SpiderDebug.isEnabled();
        boolean fatalFel = MpvDiagnosticsPolicy.isFatalFelLog(level, text);
        boolean decoderInitFailed = MpvVideoOutputRecoveryPolicy.isDecoderInitFailure(prefix, text);
        long enqueuedAtMs = debug ? SystemClock.elapsedRealtime() : 0;
        // This callback must never call MPV. Record essential native evidence before
        // a stalled UI can delay it; playback state is still confined to the main thread.
        postToMain(() -> {
            if (released || logGeneration != propertyGeneration.get()
                    || logMediaGeneration != mediaGeneration.get()) return;
            if (enqueuedAtMs > 0) {
                long nowMs = SystemClock.elapsedRealtime();
                long delayMs = Math.max(0, nowMs - enqueuedAtMs);
                if (delayMs >= MAIN_THREAD_STALL_THRESHOLD_MS
                        && nowMs - lastNativeLogQueueWarningAtMs >= MAIN_THREAD_STALL_LOG_INTERVAL_MS) {
                    lastNativeLogQueueWarningAtMs = nowMs;
                    PlaybackTrace.log("mpv-anr", traceId,
                            "native-log-queue delay=%dms level=%d", delayMs, level);
                }
            }
            rememberLog(line);
            markFailureSignal(line);
            if (decoderInitFailed) videoOutputRecovery.noteDecoderInitFailure(logGeneration);
            if (allowsTerminalVideoDecoderFailure() && "vd".equals(prefix) && level <= 20
                    && text != null && text.trim().matches("Failed to initialize a decoder for codec '[^']{1,128}'\\.")) {
                if (recoveryVideoTrack && initialSeekPositionMs == C.TIME_UNSET
                        && !seekPositionState.hasTarget() && !cachedNativeSeeking) {
                    fail(mpvError(ERROR_VIDEO_DECODER_INIT_FAILED, line), PlaybackException.ERROR_CODE_DECODER_INIT_FAILED);
                    return;
                }
                if (initialVideoRecoverySeek || (!recoveryVideoTrack
                        && initialSeekPositionMs == C.TIME_UNSET
                        && !seekPositionState.hasTarget() && !cachedNativeSeeking)) {
                    deferredVideoDecoderFailure = new DeferredVideoDecoderFailure(line, logGeneration, logMediaGeneration);
                }
            }
            if (fatalFel && playerError == null) {
                fail(mpvError(ERROR_DECODE_FAILED, line), PlaybackException.ERROR_CODE_DECODING_FAILED);
                return;
            }
            maybeRetryDtsHdAsCore(line);
            String lower = line.toLowerCase(Locale.US);
            if (shouldDebugLogMpvLine(line)) PlaybackTrace.log("mpv", playbackTraceId, "%s", line);
            if (lower.contains("sub") || lower.contains("font") || lower.contains("track switched") || lower.contains("mkv: select track")) appendSubtitleDiagnostic("native " + line);
        });
    }

    private boolean allowsTerminalVideoDecoderFailure() {
        return !released && playerError == null && mediaItem != null && allowsVideoDecodeRecovery()
                && !videoDisabledByUser && !isDisabledTrackChoice(config.extraOptions().get("vid"))
                && !videoFrameSubmitted && !firstVideoFrameReported;
    }

    private void replayDeferredVideoDecoderFailure() {
        if (!recoveryVideoTrack || initialSeekPositionMs != C.TIME_UNSET || seekPositionState.hasTarget() || cachedNativeSeeking) return;
        initialVideoRecoverySeek = false;
        var pending = deferredVideoDecoderFailure;
        if (pending == null) return;
        mainHandler.post(() -> {
            if (pending != deferredVideoDecoderFailure || seekPositionState.hasTarget() || cachedNativeSeeking) return;
            deferredVideoDecoderFailure = null;
            if (pending.nativeGeneration() == propertyGeneration.get()
                    && pending.javaGeneration() == mediaGeneration.get() && recoveryVideoTrack
                    && allowsTerminalVideoDecoderFailure()) {
                fail(mpvError(ERROR_VIDEO_DECODER_INIT_FAILED, pending.line()), PlaybackException.ERROR_CODE_DECODER_INIT_FAILED);
            }
        });
    }

    private void openCurrent(long generation) {
        if (!mediaReplacementCoordinator.isCurrent(generation) || mediaItem == null || mediaItem.localConfiguration == null) return;
        diagnostics.begin(playbackTraceId);
        startMainThreadWatchdog();
        try {
            ensureInitialized();
            if (!mediaReplacementCoordinator.isCurrent(generation)) return;
            restoreConfiguredAudioSpdifForNewMedia();
            playbackState = Player.STATE_BUFFERING;
            loading = true;
            playerError = null;
            fileLoaded = false;
            fileLoadedAtElapsedRealtimeMs = 0;
            loadStarted = false;
            playbackRestarted = false;
            loadStartPositionMs = C.TIME_UNSET;
            loadStartRetryCount = 0;
            videoReconfigCount = 0;
            lastVideoSizeCandidateLog = null;
            lastNativeLogQueueWarningAtMs = 0;
            eofReached = false;
            idleActive = false;
            cachedDurationMs = C.TIME_UNSET;
            cachedCacheDurationMs = 0;
            resetRuntimeDiagnostics();
            resetFailureSignals();
            recentLogs.clear();
            mainHandler.removeCallbacks(endFileValidationRunnable);
            closeContentFds();
            if (hasDrmConfiguration(mediaItem)) {
                fail(mpvError(ERROR_DRM_UNSUPPORTED, "MediaItem DRM configuration is not supported by libmpv"), PlaybackException.ERROR_CODE_DRM_UNSPECIFIED);
                return;
            }
            Map<String, String> headers = applyMediaOptions(mediaItem);
            prepareDeclaredSubtitleSurface();
            bindVideoOutput();
            safeSetPropertyBoolean("pause", shouldPauseNativePlayback());
            safeSetPropertyString("loop-file", repeatOne ? "inf" : "no");
            safeSetPropertyDouble("speed", playbackParameters.speed);
            safeSetPropertyDouble("volume", volume * 100.0);
            applyTextOffset();
            applyAudioOffset();
            applySubtitleStyle();
            applyVideoAspect();
            currentPlayableUri = nativePlayableUri(mediaItem);
            logSourceDiagnostics(mediaItem, currentPlayableUri, headers);
            boolean declaredIso = isLikelyIso(mediaItem, currentPlayableUri);
            boolean blurayMenuEnabled = PlayerSetting.isBlurayMenu();
            safeSetPropertyString("disc-menu", blurayMenuEnabled ? "yes" : "no");
            if (!declaredIso && shouldProbeOpaqueIso(mediaItem, currentPlayableUri)) {
                String probingUri = currentPlayableUri;
                IsoSessionManager.probeAndCreateAsync(probingUri, headers, isoUri -> mainHandler.post(() -> {
                    if (released || stopping || !mediaReplacementCoordinator.isCurrent(generation) || !TextUtils.equals(currentPlayableUri, probingUri)) {
                        IsoSessionManager.closeUri(isoUri);
                        return;
                    }
                    currentIsoUri = MpvDiscMenuPolicy.isoUri(isoUri, blurayMenuEnabled);
                    requestIsoOsdSurface();
                    attachIsoTrackMetadataListener();
                    if (currentIsoUri != null) currentPlayableUri = currentIsoUri;
                    continueOpenCurrent(headers, generation);
                }));
                return;
            }
            if (declaredIso) {
                currentIsoUri = IsoSessionManager.create(currentPlayableUri, headers);
                currentIsoUri = MpvDiscMenuPolicy.isoUri(currentIsoUri, blurayMenuEnabled);
                requestIsoOsdSurface();
                attachIsoTrackMetadataListener();
            }
            if (currentIsoUri != null) currentPlayableUri = currentIsoUri;
            continueOpenCurrent(headers, generation);
        } catch (Throwable e) {
            fail(classifyLoadError(e, e.getMessage()), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        }
    }

    private void continueOpenCurrent(Map<String, String> headers, long generation) {
        if (!mediaReplacementCoordinator.isCurrent(generation)) return;
        try {
            String sourceMime = mediaItem == null || mediaItem.localConfiguration == null ? null : mediaItem.localConfiguration.mimeType;
            resourceClassification = PlaybackResourceClassifier.classifyRequest(currentPlayableUri, sourceMime, sourceMime);
            if (currentIsoUri != null) {
                currentLikelyHls = false;
                currentLikelyDash = false;
                hlsProxy.clear();
                Log.i(TAG, "load remote optical-disc ISO session");
            } else {
                currentLikelyHls = isLikelyHls(mediaItem, currentPlayableUri);
                currentLikelyDash = isLikelyDash(mediaItem, currentPlayableUri);
            }
            applyPreloadDiskCacheMode();
            applyCacheTimePolicy();
            if (currentIsoUri == null && hlsAdBoundary.committedTimeline(currentPlayableUri) == null
                    && shouldProxyHls(currentPlayableUri, currentLikelyHls)) {
                String originalUri = currentPlayableUri;
                currentPlayableUri = hlsProxy.proxy(
                        originalUri, headers,
                        PlaybackDiskBufferStore.mediaKey(mediaItem));
                if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "hls proxy enabled original=%s proxy=%s", MpvDiagnosticsPolicy.sourceSummary(originalUri), MpvDiagnosticsPolicy.sourceSummary(currentPlayableUri));
            } else {
                hlsProxy.clear();
            }
            MpvNetworkRecoveryPolicy.Decision recovery = MpvNetworkRecoveryPolicy.resolve(currentPlayableUri);
            PlaybackTrace.log("mpv", playbackTraceId, "network recovery route=%s routeOwner=%s evidence=%s confidence=%s observedLeg=%s upstreamVisibility=%s controlScope=%s recoveryBoundary=%s policyKnown=%s nativeRemote=%s appOverlay=%s", recovery.route(), recovery.routeOwner(), recovery.routeEvidence(), recovery.routeConfidence(), recovery.observedLeg(), recovery.upstreamVisibility(), recovery.controlScope(), recovery.recoveryBoundary(), recovery.upstreamRecoveryPolicyKnown(), recovery.nativeRemoteRecovery(), recovery.appReconnectOverlay());
            if (!mediaReplacementCoordinator.isCurrent(generation)) return;
            applyShaderPipeline(true);
            Log.d(TAG, "load scheme=" + safeScheme(currentPlayableUri) + " urlLen=" + (currentPlayableUri == null ? 0 : currentPlayableUri.length()) + " hls=" + currentLikelyHls + " dash=" + currentLikelyDash);
            PlaybackTrace.log("mpv", playbackTraceId, "load scheme=%s urlLen=%d hls=%s dash=%s surface=%s attached=%s hwdec=%s vo=%s gpuContext=%s gpuApi=%s", safeScheme(currentPlayableUri), currentPlayableUri == null ? 0 : currentPlayableUri.length(), currentLikelyHls, currentLikelyDash, surface != null && surface.isValid(), surfaceAttached, config.hwdec(), config.vo(), config.gpuContext(), config.gpuApi());
            if (deferLoadUntilSurfaceReady(generation)) return;
            startPreparedMedia(generation);
        } catch (Throwable e) {
            fail(classifyLoadError(e, e.getMessage()), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        }
    }

    private boolean isSurfaceReadyForLoad() {
        // A visible SurfaceView may exist before Android creates its Surface.
        // Headless/background audio must not wait for a window that is not shown.
        boolean surfaceViewShown = videoOutput instanceof SurfaceView view
                && view.isShown() && view.getWindowVisibility() == View.VISIBLE;
        boolean videoSurfaceReady = !(videoOutput instanceof SurfaceView)
                || (surface != null && surface.isValid() && surfaceAttached
                && attachedSurface == surface);
        if (MpvSurfaceLoadPolicy.shouldWaitForVideoSurface(
                isLikelyAudioOnlyMedia(), requiresOsdSurface(),
                surfaceViewShown, videoSurfaceReady)) return false;
        return !requiresOsdSurface() || !(videoOutput instanceof SurfaceView)
                || (pendingOsdSurfaceRequestId == 0
                && osdSurfaceAttached == osdSurfaceRequested);
    }

    private boolean isLikelyAudioOnlyMedia() {
        String mimeType = mediaItem == null || mediaItem.localConfiguration == null
                ? null : mediaItem.localConfiguration.mimeType;
        if (!TextUtils.isEmpty(mimeType)
                && mimeType.toLowerCase(Locale.ROOT).startsWith("audio/")) {
            return true;
        }
        return AudioUtil.isAudioUrl(currentPlayableUri);
    }

    private boolean deferLoadUntilSurfaceReady(long generation) {
        if (isSurfaceReadyForLoad()) return false;
        pendingSurfaceLoadGeneration = generation;
        SpiderDebug.log("mpv", "initial surface gate waiting before load generation=%d videoAttached=%s osdRequested=%s osdAttached=%s pending=%d",
                generation, surfaceAttached, osdSurfaceRequested, osdSurfaceAttached,
                pendingOsdSurfaceRequestId);
        return true;
    }

    private void resumePendingSurfaceLoad() {
        long generation = pendingSurfaceLoadGeneration;
        if (generation == C.INDEX_UNSET || released || stopping || !initialized
                || playerError != null || !isSurfaceReadyForLoad()) return;
        pendingSurfaceLoadGeneration = C.INDEX_UNSET;
        SpiderDebug.log("mpv", "initial surface gate ready before load generation=%d", generation);
        startPreparedMedia(generation);
    }

    private void startPreparedMedia(long generation) {
        if (!mediaReplacementCoordinator.isCurrent(generation) || loadStarted) return;
        try {
            safeSetPropertyBoolean("pause", true);
            if (!TextUtils.isEmpty(initialSubtitleTrackId)) {
                safeSetPropertyString("sid", initialSubtitleTrackId);
                PlaybackTrace.log("mpv", playbackTraceId,
                        "initial subtitle preselect sid=%s phase=before-load",
                        initialSubtitleTrackId);
            }
            loadCurrentUri();
            if (initialTrackSelectionGateActive) {
                mainHandler.removeCallbacks(initialTrackSelectionGateTimeoutRunnable);
                mainHandler.postDelayed(initialTrackSelectionGateTimeoutRunnable,
                        INITIAL_TRACK_SELECTION_LOAD_TIMEOUT_MS);
                PlaybackTrace.log("mpv", playbackTraceId,
                        "initial track gate waiting phase=load timeoutMs=%d",
                        INITIAL_TRACK_SELECTION_LOAD_TIMEOUT_MS);
            }
            scheduleLoadStartRetry();
            invalidateState();
            startStateRefresh();
        } catch (Throwable e) {
            fail(classifyLoadError(e, e.getMessage()), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        }
    }

    private void ensureInitialized() throws IOException {
        synchronized (NATIVE_CONTEXT_LOCK) {
            if (initialized && nativeContextOwner == this) return;
            if (nativeContextOwner != null && nativeContextOwner != this) {
                MpvPlayer previousOwner = nativeContextOwner;
                SpiderDebug.log("mpv", "native context takeover old=%s new=%s", identity(previousOwner), identity(this));
                previousOwner.released = true;
                previousOwner.releaseNativeContextLocked("takeover");
                previousOwner.stopMainThreadWatchdog();
            }
            if (!MPVLib.ensureLoaded(context)) {
                Throwable e = MPVLib.getLoadError();
                if (e instanceof IOException io) throw io;
                if (e instanceof RuntimeException runtime) throw runtime;
                throw new IOException(e == null ? "MPV native libraries are unavailable" : e.getMessage(), e);
            }
            copySupportAssets();
            // Claim ownership only once the native context exists. Assigning before the
            // attempt leaves a failed create owning the process-wide slot: this method's
            // takeover branch above has already released the previous owner, so nothing
            // else would ever reset it, and every later playback would take the takeover
            // path against an instance whose initialized flag is still false.
            if (!mpvTryCreate(context)) {
                nativeContextOwner = null;
                throw new IOException("MPV native context creation is already in progress");
            }
            nativeContextOwner = this;
            applyPreInitOptions();
            mpvInit();
            initialized = true;
            activeAudioSpdif = config.audioSpdif();
            dtsHdCoreFallbackAttempted = false;
            MPVLib.addObserver(this);
            MPVLib.addLogObserver(this);
            applyPostInitOptions();
            applyVideoAspect();
            applyShaderPipeline(true);
            observeProperties();
            loadVodQueueScript();
            syncDiagnosticLogLevel();
        }
    }

    private void loadVodQueueScript() {
        vodQueueScriptLoaded = false;
        if (!com.fongmi.android.tv.setting.PreloadSetting.isNextEpisodePreload()) return;
        try (var source = context.getAssets().open("mpv/webhtv_vod_queue.lua")) {
            var file = new java.io.File(context.getCacheDir(), "webhtv_vod_queue.lua");
            try (var sink = new java.io.FileOutputStream(file)) {
                byte[] bytes = new byte[8192];
                for (int count; (count = source.read(bytes)) >= 0; ) sink.write(bytes, 0, count);
            }
            vodQueueScriptLoaded = mpvCommand(new String[]{"load-script", file.getAbsolutePath()}) >= 0;
        } catch (java.io.IOException | RuntimeException unavailable) {
            vodQueueScriptLoaded = false;
        }
    }

    public boolean canYieldVodQueueEndEvents() {
        return adRecovery == null && hlsAdBoundary.canYieldNativeEndEvents(hasActiveHlsAdClipOptions());
    }

    public boolean appendProtectedVod(MediaItem next, VodMpvQueueTransport transport, VodQueueListener listener) {
        return appendProtectedVod(next, transport.playbackUrl(), listener, transport::hasNativeMediaRequest,
                transport.queueEvidence(), transport.isLocalProxyLease() ? transport : null);
    }

    public boolean appendProtectedVod(MediaItem next, String protectedUri, VodQueueListener listener, java.util.function.BooleanSupplier mediaRequested) {
        return appendProtectedVod(next, protectedUri, listener, mediaRequested, null, null);
    }

    private boolean appendProtectedVod(MediaItem next, String protectedUri, VodQueueListener listener,
                                       java.util.function.BooleanSupplier mediaRequested, MpvVodQueueEvidence evidence,
                                       VodMpvQueueTransport localProxyTransport) {
        if (released || !initialized || !vodQueueScriptLoaded || vodQueue != null || listener == null
                || next == null || next.localConfiguration == null || mediaItem == null || !fileLoaded
                || !canYieldVodQueueEndEvents() || repeatOne || !isPlayingInternal() || playbackState != Player.STATE_READY
                || cachedDurationMs <= 0 || cachedDurationMs - cachedPositionMs < 500
                || protectedUri == null || !protectedUri.matches("http://127\\.0\\.0\\.1:[0-9]{1,5}/mpv-vod-queue/[a-f0-9-]{36}/index\\.(m3u8|mp4|media)")) return false;
        var slot = new VodQueueSlot(next, protectedUri, listener, propertyGeneration.get(),
                cachedPositionMs, cachedDurationMs, mediaRequested, evidence, localProxyTransport);
        slot.decoderOptions = preparedVodDecoderOptions;
        vodQueue = slot;
        if (queueMessage("webhtv-arm", Long.toString(slot.relay.epoch()), protectedUri,
                slot.decoderOptions.isEmpty() ? "" : new org.json.JSONObject(slot.decoderOptions).toString()) < 0) {
            vodQueue = null;
            return false;
        }
        armVodQueueTimeout(2000);
        return true;
    }

    public Map<String, String> decoderOptionsForNextItem() {
        return activeLoadDecoderOptions.isEmpty() ? decoderOptions : activeLoadDecoderOptions;
    }

    public void setPreparedVodDecoderOptions(Map<String, String> options) {
        preparedVodDecoderOptions = options == null ? Map.of() : Map.copyOf(options);
    }

    public boolean usePreparedVodDecoderOptions() {
        if (preparedVodDecoderOptions.isEmpty()) return false;
        activeLoadDecoderOptions = preparedVodDecoderOptions;
        requestedHwdec = activeLoadDecoderOptions.get("hwdec");
        return true;
    }

    public boolean hasPreparedVodDecoderOptions() {
        return !activeLoadDecoderOptions.isEmpty();
    }

    public boolean canStartPreparedVod() {
        return !released && Looper.myLooper() == mainHandler.getLooper();
    }

    public void failPreparedVodStart(RuntimeException error, Runnable releaseLeases) {
        // Deliver only after the caller has committed the accepted ownership transaction.
        long generation = mediaReplacementCoordinator.generation();
        mainHandler.post(() -> {
            try {
                if (!released && mediaReplacementCoordinator.isCurrent(generation)) {
                    stopInternal(true);
                    fail(error, PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
                }
            } finally {
                releaseLeases.run();
            }
        });
    }

    public void refuseUnleasedPreparedVod() {
        fail(new java.io.IOException("Prepared MPV lease unavailable"), PlaybackException.ERROR_CODE_IO_NO_PERMISSION);
    }

    public boolean hasLocalProxyTailCoverage(String expectedUri) {
        return fileLoaded && !released && !stopping && !eofReached && !currentLikelyHls && !currentLikelyDash
                && (java.util.Objects.equals(expectedUri, currentPlayableUri)
                || committedVodTransport != null && committedVodTransport.isLocalProxyLease()
                && committedVodTransport.playbackUrl().equals(currentPlayableUri)
                && committedVodTransport.matchesPreparedSource(expectedUri, java.util.Map.of()))
                && localProxyTailProof.covers(propertyGeneration.get(), currentPlayableUri, SystemClock.elapsedRealtime(),
                        cachedPositionMs, cachedDurationMs, cachedNativeSeeking || seekPositionState.hasTarget());
    }

    public boolean hasCurrentLocalProxyReadEvidence(MediaItem expected, String expectedUri) {
        return mediaItem == expected && isPlayingInternal() && (videoFrameSubmitted || firstVideoFrameReported)
                && hasLocalProxyTailCoverage(expectedUri);
    }

    public java.util.function.BooleanSupplier localProxyTailCoverage(String expectedUri) {
        if (!hasLocalProxyTailCoverage(expectedUri)) return null;
        long generation = propertyGeneration.get();
        return () -> propertyGeneration.get() == generation && hasLocalProxyTailCoverage(expectedUri);
    }

    public boolean isCurrentInputFullyBuffered() {
        if (!cachedCacheEof || !fileLoaded || stopping || eofReached || cachedDurationMs <= 0) return false;
        long position = Math.max(0, cachedPositionMs);
        long covered = bufferedPositionMs(position, cachedDurationMs);
        // Native cache-end is a packet timestamp and can precede the reported duration by one frame interval.
        return covered >= position && covered >= cachedDurationMs - Math.min(250, cachedDurationMs);
    }

    public record VodForegroundSample(int state, boolean playing, boolean playingAd, long positionMs, long durationMs,
                                      long bufferedMs, long bufferedPositionMs, boolean cacheEof,
                                      boolean nativeFullyBuffered, boolean seekTargetPending) {
        int flags() {
            return (playing ? 1 : 0) | (playingAd ? 2 : 0) | (cacheEof ? 4 : 0)
                    | (nativeFullyBuffered ? 8 : 0) | (seekTargetPending ? 16 : 0);
        }
    }

    public VodForegroundSample vodForegroundSample() {
        return new VodForegroundSample(getPlaybackState(), isPlaying(), isPlayingAd(), getCurrentPosition(), getDuration(),
                getTotalBufferedDuration(), getBufferedPosition(), cachedCacheEof, isCurrentInputFullyBuffered(),
                seekPositionState.hasTarget());
    }

    public void logVodForegroundBlock(String mediaId, String phase, String reason, VodForegroundSample sample) {
        if (mediaId == null) {
            diagnostics.vodPreparationBlock(phase, reason, sample);
            return;
        }
        var slot = vodQueue;
        if (slot != null && slot.evidence != null && mediaId.equals(slot.item.mediaId))
            diagnostics.vodQueueEvidence(slot.evidence, slot.evidence.foregroundBlocked(reason, sample));
    }

    public boolean hasArmedProtectedVod() {
        return vodQueue != null && vodQueue.relay.holdNativeCompletion();
    }

    public boolean hasReadProtectedVodMedia() {
        var slot = vodQueue;
        return hasArmedProtectedVod() && slot != null && slot.evidence != null && slot.evidence.firstMediaRead() != null;
    }

    public boolean hasPrefetchedProtectedVod() {
        return hasArmedProtectedVod() && vodQueue.mediaRequested.getAsBoolean();
    }

    public String getLastProtectedVodMediaId() { return lastProtectedVodMediaId; }

    public boolean isProtectedVodTransitioning(String mediaId) {
        var slot = vodQueue;
        return slot != null && (slot.baseEnded || slot.localProxyTransitioning)
                && mediaId != null && mediaId.equals(slot.item.mediaId);
    }

    public boolean isProtectedVodCurrent(String mediaId) {
        return vodQueue != null && vodQueue.transitioned && mediaItem == vodQueue.item
                && mediaId != null && mediaId.equals(mediaItem.mediaId);
    }

    public void cancelProtectedVod() {
        var slot = vodQueue;
        if (slot == null) return;
        vodQueue = null;
        mainHandler.removeCallbacks(vodQueueTimeout);
        queueMessage("webhtv-cancel", Long.toString(slot.relay.epoch()));
        logVodFirstRead(slot);
        if (slot.evidence != null) diagnostics.vodQueueEvidence(slot.evidence, slot.evidence.finished(false, slot.eofObservedNanos));
    }

    public void bindCommittedVodAdTimeline(VodMpvQueueTransport transport) {
        pendingVodAdSeek = null;
        committedVodTransport = transport;
        committedVodEvidence = transport == null ? null : transport.queueEvidence();
        hlsAdBoundary.bindCommittedTimeline(transport == null ? null : transport.playbackUrl(),
                transport == null ? null : transport.adTimeline());
    }

    public void completeProtectedVod(String mediaId) {
        completeProtectedVod(mediaId, null);
    }

    public void completeProtectedVod(String mediaId, VodMpvQueueTransport transport) {
        if (!isProtectedVodCurrent(mediaId)) return;
        if (transport != null && !transport.playbackUrl().equals(currentPlayableUri)) return;
        var slot = vodQueue;
        lastProtectedVodMediaId = mediaId;
        priorVodGeneration = slot.baseGeneration + 1;
        skipQueuedStart = !slot.sawStart;
        skipQueuedLoaded = !slot.sawLoaded;
        committedVodQueue = slot;
        vodQueue = null;
        mainHandler.removeCallbacks(vodQueueTimeout);
        bindCommittedVodAdTimeline(transport);
        logVodFirstRead(slot);
        if (slot.evidence != null) diagnostics.vodQueueEvidence(slot.evidence, slot.evidence.finished(true, slot.eofObservedNanos));
        var adTimeline = currentHlsAdTimeline();
        if (committedVodEvidence != null && transport.hlsAdblockAtPrepare() != null) {
            diagnostics.vodQueueEvidence(committedVodEvidence,
                    committedVodEvidence.adPlan(adTimeline.ranges().size(), transport.hlsAdblockAtPrepare()));
        }
        if (transport != null && !adTimeline.ranges().isEmpty()) {
            PlaybackTrace.log("mpv-adblock", playbackTraceId, "source=prepared timeline=source ranges=%d", adTimeline.ranges().size());
            updateHlsAdBoundary(cachedPositionMs);
            maybeSkipHlsAd();
        }
    }

    private void logVodFirstRead(VodQueueSlot slot) {
        if (slot.evidence == null || slot.mediaReadLogged) return;
        var read = slot.evidence.firstMediaRead();
        if (read == null) return;
        slot.mediaReadLogged = true;
        diagnostics.vodQueueEvidence(slot.evidence, slot.evidence.read(read, slot.eofObservedNanos));
    }

    private void clearVodQueueEventFence() {
        pendingVodAdSeek = null;
        priorVodGeneration = 0;
        committedVodQueue = null;
        terminatedVodGeneration = 0;
        mainHandler.removeCallbacks(committedVodTerminalTimeout);
        skipQueuedStart = false;
        skipQueuedLoaded = false;
    }

    private int queueMessage(String command, String... arguments) {
        if (released || nativeContextOwner != this) return -1;
        String[] nativeCommand = new String[3 + arguments.length];
        nativeCommand[0] = "script-message-to";
        nativeCommand[1] = VOD_QUEUE_SCRIPT;
        nativeCommand[2] = command;
        System.arraycopy(arguments, 0, nativeCommand, 3, arguments.length);
        try { return mpvEnqueueCommand(VOD_QUEUE_COMMAND.incrementAndGet(), nativeCommand); }
        catch (RuntimeException unavailable) { return -1; }
    }

    private void armVodQueueTimeout(long delay) {
        mainHandler.removeCallbacks(vodQueueTimeout);
        mainHandler.postDelayed(vodQueueTimeout, delay);
    }

    private void expireVodQueue() {
        var slot = vodQueue;
        if (slot == null) return;
        cancelProtectedVod();
        if (!slot.baseEnded && slot.heldEnd != null) {
            slot.listener.onPredecessorFailed(slot.item.mediaId);
            handleEndFile(slot.heldEnd.reason(), slot.heldEnd.error(), slot.heldEnd.detail());
        } else slot.listener.onRefused(slot.item.mediaId, slot.baseEnded || slot.transitioned);
    }

    private boolean holdVodQueueEvent(int eventId, long generation) {
        boolean start = eventId == MPVLib.MpvEvent.MPV_EVENT_START_FILE;
        boolean loaded = eventId == MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED;
        boolean end = eventId == MPVLib.MpvEvent.MPV_EVENT_END_FILE || eventId == MPVLib.MpvEvent.MPV_EVENT_IDLE;
        boolean restart = eventId == MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART;
        var slot = vodQueue;
        if (slot != null && !slot.transitioned) {
            if (start) slot.sawStart = true;
            if (loaded) slot.sawLoaded = true;
            if (restart && generation <= slot.baseGeneration) return false;
            if (restart && generation == slot.baseGeneration + 1 && slot.sawStart) slot.sawRestart = true;
            if (end && !slot.heldTerminal) { slot.heldTerminal = true; armVodQueueTimeout(3500); }
            return start || loaded || end || restart;
        }
        if (start && skipQueuedStart && generation == priorVodGeneration) { skipQueuedStart = false; return true; }
        if (loaded && skipQueuedLoaded && generation == priorVodGeneration) { skipQueuedLoaded = false; return true; }
        if (end && terminatedVodGeneration != 0 && generation == terminatedVodGeneration) return true;
        if (end && committedVodQueue != null && generation == priorVodGeneration) {
            if (!mainHandler.hasCallbacks(committedVodTerminalTimeout)) mainHandler.postDelayed(committedVodTerminalTimeout, 2000);
            return true;
        }
        return end && priorVodGeneration != 0 && generation < priorVodGeneration;
    }

    private void onVodQueuePacket(@Nullable Object value, long receivedNanos) {
        var slot = vodQueue;
        if ((slot == null && committedVodQueue == null) || !(value instanceof String json)) return;
        String wire;
        try {
            Object decoded = new JSONTokener(json).nextValue();
            if (!(decoded instanceof String packet)) return;
            wire = packet;
        } catch (JSONException invalid) { return; }
        var reply = slot == null ? null : slot.relay.receive(wire);
        if (reply == null || reply.signal() == MpvVodQueueRelay.Signal.IGNORED) {
            onCommittedVodPacket(wire);
            return;
        }
        if (reply.ack() > 0) queueMessage("webhtv-ack", Long.toString(slot.relay.epoch()), Long.toString(reply.ack()));
        switch (reply.signal()) {
            case ARMED -> {
                if (!slot.heldTerminal) mainHandler.removeCallbacks(vodQueueTimeout);
                Log.d("P12-MPV-QUEUE", "armed");
                if (slot.evidence != null) diagnostics.vodQueueEvidence(slot.evidence, slot.evidence.queued());
            }
            case EOF -> {
                slot.baseEnded = true;
                slot.eofObservedNanos = receivedNanos;
                logVodFirstRead(slot);
                slot.position = slot.duration > 0 ? slot.duration : slot.position;
                armVodQueueTimeout(3500);
            }
            case STARTED -> {
                slot.baseEnded = true;
                armVodQueueTimeout(3500);
            }
            case LOADED -> {
                if (!slot.listener.canTransition(slot.item.mediaId)) {
                    expireVodQueue();
                    return;
                }
                mainHandler.removeCallbacks(vodQueueTimeout);
                slot.transitioned = true;
                propertySnapshot.beginFile(slot.baseGeneration + 1);
                clearAdRecovery();
                mediaItem = slot.item;
                videoDisabledByUser = false;
                currentPlayableUri = slot.protectedUri;
                currentLikelyHls = isLikelyHls(mediaItem, currentPlayableUri);
                currentLikelyDash = isLikelyDash(mediaItem, currentPlayableUri);
                currentIsoUri = null;
                discMenuActive = false;
                hlsProxy.clear();
                hlsAdBoundary.clear();
                hlsAdBoundaryUnavailable = false;
                hlsAdClipStillActive = false;
                String mime = mediaItem.localConfiguration == null ? null : mediaItem.localConfiguration.mimeType;
                resourceClassification = PlaybackResourceClassifier.classifyRequest(currentPlayableUri, mime, mime);
                cachedPositionMs = 0;
                cachedDurationMs = C.TIME_UNSET;
                loadedExternalSubtitleIds.clear();
                subtitleSources.clear();
                pendingSubtitleGeneration++;
                currentTracks = Tracks.EMPTY;
                resetVideoMetadataCache();
                resetCacheState();
                seekPositionState.clear();
                initialSeekPositionMs = C.TIME_UNSET;
                loadStartPositionMs = C.TIME_UNSET;
                activeLoadDecoderOptions = slot.decoderOptions;
                if (!activeLoadDecoderOptions.isEmpty()) requestedHwdec = activeLoadDecoderOptions.get("hwdec");
                handleEvent(MPVLib.MpvEvent.MPV_EVENT_START_FILE);
                pendingQueuedSubtitles = true;
                handleEvent(MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED);
                slot.successorProperties.forEach(this::applyPropertyUpdate);
                slot.successorProperties.clear();
                if (slot.sawRestart) handleEvent(MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART);
                slot.listener.onTransition(slot.item.mediaId, slot.position, slot.duration);
            }
            case FAILED -> {
                if ("BASE_ERROR".equals(reply.reason())) {
                    cancelProtectedVod();
                    slot.listener.onPredecessorFailed(slot.item.mediaId);
                    var end = slot.heldEnd;
                    handleEndFile(MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR,
                            end == null ? MPVLib.MpvError.MPV_ERROR_LOADING_FAILED : end.error(),
                            end == null ? null : end.detail());
                } else expireVodQueue();
            }
            case DISCARDED, INVALID -> expireVodQueue();
            default -> { }
        }
    }

    private void onCommittedVodPacket(String wire) {
        var slot = committedVodQueue;
        if (slot == null || mediaItem != slot.item) return;
        var reply = slot.relay.receive(wire);
        if (reply.ack() > 0) queueMessage("webhtv-ack", Long.toString(slot.relay.epoch()), Long.toString(reply.ack()));
        if (reply.signal() != MpvVodQueueRelay.Signal.TERMINATED) return;
        committedVodQueue = null;
        terminatedVodGeneration = priorVodGeneration;
        mainHandler.removeCallbacks(committedVodTerminalTimeout);
        if ("NEXT_EOF".equals(reply.reason())) markPlaybackEnded("queue:verified-successor-eof");
        else fail(new java.io.IOException("Protected queued MPV item ended unexpectedly"), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        invalidateState();
    }

    private void expireCommittedVodTerminal() {
        var slot = committedVodQueue;
        if (slot == null || mediaItem != slot.item) return;
        committedVodQueue = null;
        terminatedVodGeneration = priorVodGeneration;
        fail(new java.io.IOException("Protected MPV terminal event not confirmed"), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
    }

    private void applyPreInitOptions() {
        MpvCacheTimePolicy.Decision initialCacheTimeDecision = MpvCacheTimePolicy.resolve(
                config.performanceOptionsPriority(),
                config.automaticCacheTime(),
                config.cache(),
                config.cacheSeconds(),
                config.demuxerReadaheadSeconds(),
                config.rebufferMs(),
                PlaybackAutoContext.Protocol.UNKNOWN,
                PlaybackAutoContext.PathKind.UNKNOWN);
        cacheTimeState.reset(
                initialCacheTimeDecision,
                config.cacheSeconds(),
                config.demuxerReadaheadSeconds(),
                config.demuxerHysteresisSeconds());
        setOption("config", "yes");
        setOption("config-dir", config.configDir().getAbsolutePath());
        setOption("gpu-shader-cache-dir", config.cacheDir().getAbsolutePath());
        setOption("icc-cache-dir", config.cacheDir().getAbsolutePath());
        setOption("vo", config.vo());
        setOption("gpu-context", config.gpuContext());
        if (!TextUtils.isEmpty(config.gpuApi())) setOption("gpu-api", config.gpuApi());
        if (config.openglEs()) setOption("opengl-es", "yes");
        setOption("hwdec", config.hwdec());
        setOption("hwdec-codecs", MpvOptionPriorityPolicy.HARDWARE_CODECS);
        setOption("ao", config.ao());
        setOption("ad", MpvAudioDecoderPolicy.decoderList(config.audioSpdif()));
        if (!TextUtils.isEmpty(config.audioSpdif())) setOption("audio-spdif", config.audioSpdif());
        setOption("audio-set-media-role", "yes");
        setOption("tls-verify", config.tlsVerify() ? "yes" : "no");
        if (config.caFile().isFile()) setOption("tls-ca-file", config.caFile().getAbsolutePath());
        setOption("input-default-bindings", "yes");
        // libbluray owns HDMV menu VM state; ordinary media ignores this.
        setOption("disc-menu", PlayerSetting.isBlurayMenu() ? "yes" : "no");
        setOption("cache", config.cache() ? "yes" : "no");
        setOption("cache-on-disk", "no");
        if (preloadCacheCapacityBytes > 0) {
            setOption("demuxer-cache-dir", preloadCacheDir.getAbsolutePath());
        }
        setOption("cache-secs", String.valueOf(config.cacheSeconds()));
        setOption("cache-pause", MpvStartupBufferPolicy.CACHE_PAUSE);
        // Baseline for fast startup. mpv.conf can still replace it during init
        // when the user explicitly selects config priority.
        setOption("cache-pause-initial", MpvStartupBufferPolicy.CACHE_PAUSE_INITIAL);
        setOption("cache-pause-wait", String.format(Locale.US, "%.3f", config.rebufferMs() / SECONDS_TO_MS));
        setOption("demuxer-thread", "yes");
        setOption("demuxer-seekable-cache", "auto");
        setOption("demuxer-max-bytes", String.valueOf(config.demuxerMaxBytes()));
        setOption("demuxer-max-back-bytes", String.valueOf(config.demuxerMaxBackBytes()));
        setOption("demuxer-readahead-secs", String.valueOf(config.demuxerReadaheadSeconds()));
        setOption("demuxer-hysteresis-secs", String.valueOf(config.demuxerHysteresisSeconds()));
        // Keep these in native initialization because user configs may replace the
        // bundled defaults. Fontconfig indexes readable Android system font directories
        // and lets libass fall back per glyph without bundling a font in the APK.
        setOption("sub-ass", "yes");
        setOption("sub-ass-override", MpvSubtitleStylePolicy.ASS_OVERRIDE);
        setOption("embeddedfonts", "yes");
        setOption("sub-fix-timing", "yes");
        setOption("sub-use-margins", "yes");
        setOption("sub-font-provider", "fontconfig");
        // Keep disc input outcomes visible even when normal playback logging
        // uses all=warn. This does not enable verbose decoder/network logs.
        String discLogLevel = BuildConfig.DEBUG ? "debug" : "info";
        setOption("msg-level", config.logLevel() + ",iso=" + discLogLevel
                + ",bd=" + discLogLevel + ",bdmv/bluray=" + discLogLevel);
        for (Map.Entry<String, String> entry : config.extraOptions().entrySet()) setOption(entry.getKey(), entry.getValue());
    }

    private void applyPostInitOptions() {
        setRuntimeString("save-position-on-quit", "no");
        setRuntimeString("force-window", "no");
        setRuntimeString("idle", "yes");
        int overlayCount = applyPerformanceOptionOverlay();
        effectiveVo = MpvOptionPriorityPolicy.resolveVideoOutput(
                config.performanceOptionsPriority(),
                config.vo(),
                stringProperty("vo", ""));
        configuredVideoDisabled = "no".equalsIgnoreCase(stringProperty("vid", "auto"));
        configuredSoftwareFallbackDisabled = "no".equalsIgnoreCase(stringProperty("hwdec-software-fallback", "3"));
        refreshVideoRecoveryConstraints();
        requestedHwdec = stringProperty("hwdec", config.hwdec());
        decoderOptions = Map.of(
                "hwdec", requestedHwdec,
                "hwdec-software-fallback", stringProperty("hwdec-software-fallback", "3"),
                "vd-lavc-fast", stringProperty("vd-lavc-fast", "no"),
                "vd-lavc-threads", stringProperty("vd-lavc-threads", "0"),
                "vd-lavc-skiploopfilter", stringProperty("vd-lavc-skiploopfilter", "default"));
        if ("mediacodec_embed".equals(videoOutputVo())) {
            setRuntimeString("hwdec-software-fallback",
                    MpvVideoOutputRecoveryPolicy.nativeSoftwareFallbackOption(videoOutputVo(), null));
        }
        boolean autoCacheApplied = applyAutoCacheBaselineToNative();
        boolean autoHlsApplied = applyAutoHlsBitrateToNative();
        applyHardwareSafetyOptions();
        if (!autoCacheBaselineState.snapshot().isEmpty()) {
            PlaybackTrace.log("mpv-auto", playbackTraceId,
                    "action=initial-cache result=%s phase=post-init",
                    autoCacheApplied ? "applied" : "failed");
        }
        if (autoHlsBitrateState.snapshot().staged()) {
            PlaybackTrace.log("mpv-hls-variant", playbackTraceId,
                    "action=apply-option result=%s phase=post-init target=%s",
                    autoHlsApplied ? "applied" : "failed",
                    autoHlsBitrateState.snapshot().stagedOption());
        }
        if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "option priority=%s overlayCount=%d effective cache maxBytes=%s backBytes=%s timeMaster=%s cacheSecs=%s readaheadSecs=%s hysteresisSecs=%s initial=%s rebufferWait=%s", MpvOptionPriorityPolicy.priorityName(config.performanceOptionsPriority()), overlayCount, stringProperty("demuxer-max-bytes", "?"), stringProperty("demuxer-max-back-bytes", "?"), cacheTimeState.snapshot().master().label(), stringProperty("cache-secs", "?"), stringProperty("demuxer-readahead-secs", "?"), stringProperty("demuxer-hysteresis-secs", "?"), stringProperty("cache-pause-initial", "?"), stringProperty("cache-pause-wait", "?"));
    }

    private void applyHardwareSafetyOptions() {
        if (!MpvPerformanceSetting.isZeroCopyBlocked()) return;
        String effectiveHwdec = "no".equals(config.hwdec()) ? "no" : "mediacodec-copy";
        if (!"no".equals(config.hwdec())) setRuntimeString("hwdec", "mediacodec-copy");
        setRuntimeString("vo", config.vo());
        Log.i(TAG, "hardware safety override applied hwdec=" + effectiveHwdec + " vo=" + config.vo());
        SpiderDebug.log("mpv", "hardware safety override hwdec=%s vo=%s", effectiveHwdec, config.vo());
    }

    private boolean applyAutoCacheBaselineToNative() {
        Map<String, String> options = autoCacheBaselineState.snapshot();
        if (options.isEmpty() || !initialized) return false;
        boolean applied = true;
        for (Map.Entry<String, String> entry : options.entrySet()) {
            boolean accepted = setRuntimeStringChecked(entry.getKey(), entry.getValue());
            if (accepted) recordEffectiveCacheOption(entry.getKey(), entry.getValue());
            applied &= accepted;
        }
        if (shortTailCacheApplied) updatePreloadCacheOverlay();
        return applied;
    }

    private boolean applyAutoHlsBitrateToNative() {
        MpvAutoHlsBitrateState.Snapshot snapshot = autoHlsBitrateState.snapshot();
        if (!snapshot.staged() || !initialized) return false;
        boolean applied = setRuntimeStringChecked(
                "hls-bitrate", snapshot.stagedOption());
        if (applied) autoHlsBitrateState.recordAccepted(snapshot.stagedOption());
        return applied;
    }

    private int applyPerformanceOptionOverlay() {
        Map<String, String> overlay = MpvOptionPriorityPolicy.resolvePerformanceOverlay(config);
        for (Map.Entry<String, String> entry : overlay.entrySet()) {
            if (setRuntimeStringChecked(entry.getKey(), entry.getValue())) {
                cacheTimeState.recordAccepted(entry.getKey(), entry.getValue());
                recordEffectiveCacheOption(entry.getKey(), entry.getValue());
            }
        }
        return overlay.size();
    }

    private void recordEffectiveCacheOption(String name, String value) {
        if (!"demuxer-max-bytes".equals(name)) return;
        try {
            effectiveDemuxerMaxBytes = Math.max(0, Long.parseLong(value));
            if (preloadCacheOverlayApplied) {
                preloadCacheBaselineBytes = effectiveDemuxerMaxBytes;
                preloadCacheTargetBytes = effectiveDemuxerMaxBytes;
                preloadCacheBytesOwned = false;
            }
        } catch (NumberFormatException ignored) {
        }
    }

    private void observeProperties() {
        observedPropertyNames.clear();
        propertyCache.clear();
        primarySubtitleTextObserved = false;
        secondarySubtitleTextObserved = false;
        for (String property : new String[]{"mpv-version", "ffmpeg-version", "options/msg-level", "hwdec", "hwdec-interop",
                "video-codec", "audio-codec", "current-tracks/video/decoder", "current-tracks/video/codec-profile",
                "audio-params/channels", "audio-out-params/channels", "video-dec-params/pixelformat", "video-params/pixelformat",
                "video-out-params/pixelformat", "audio-spdif", "options/af", "file-format",
                "options/end", "options/length", "options/ab-loop-a", "options/ab-loop-b",
                "options/keep-open", "options/keep-open-pause"}) observe(property, MPVLib.MpvFormat.MPV_FORMAT_STRING);
        for (String property : new String[]{"volume", "speed", "audio-delay", "video-pts", "audio-pts", "playback-time"}) observe(property, MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("mute", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("seeking", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("seekable", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("current-edition", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("time-pos/full", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("duration/full", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-cache-state", MPVLib.MpvFormat.MPV_FORMAT_NODE);
        observe("demuxer-cache-duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-cache-time", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-cache-idle", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("cache-speed", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("cache-buffering-state", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("demuxer-cache-state/cache-duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-cache-state/cache-end", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-cache-state/reader-pts", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-cache-state/fw-bytes", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("demuxer-cache-state/total-bytes", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("demuxer-cache-state/file-cache-bytes", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("demuxer-cache-state/raw-input-rate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("demuxer-cache-state/bof-cached", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("demuxer-cache-state/eof-cached", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("cache-secs", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-readahead-secs", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("demuxer-hysteresis-secs", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("hls-bitrate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("demuxer-cache-state/idle", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("demuxer-cache-state/underrun", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("paused-for-cache", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("idle-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("sub-visibility", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("disc-menu-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("path", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("file-format", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("video-codec", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("audio-codec", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("vo-configured", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("width", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("height", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-params/w", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-params/h", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-params/dw", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-params/dh", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-out-params/w", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-out-params/h", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-out-params/dw", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-out-params/dh", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("container-fps", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("estimated-vf-fps", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("video-bitrate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("audio-bitrate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("video-params/primaries", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("video-params/gamma", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("video-params/colorlevels", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("video-params/colormatrix", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("current-vo", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("android-dovi-fel-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("android-fel-bind-probe", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("video-frame-submitted", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("current-gpu-context", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("gpu-api", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("current-ao", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("audio-device", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("audio-params/format", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("audio-params/channel-count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("audio-params/samplerate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("audio-out-params/format", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("audio-out-params/channel-count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("audio-out-params/samplerate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("current-tracks/audio/decoder", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("current-tracks/audio/codec-profile", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("hwdec-current", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("avsync", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("display-fps", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("estimated-display-fps", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
        observe("decoder-frame-drop-count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("frame-drop-count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("mistimed-frame-count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("vo-delayed-frame-count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("display-sync-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("track-list", MPVLib.MpvFormat.MPV_FORMAT_NODE);
        observe("video-bitrate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("audio-bitrate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("vid", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("aid", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("sid", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("secondary-sid", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("sub-visibility", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe("current-tracks/video/id", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("current-tracks/video/demux-w", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("current-tracks/video/demux-h", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("current-tracks/audio/id", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("current-tracks/sub/id", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("current-tracks/sub2/id", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe("chapter", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("chapter-list", MPVLib.MpvFormat.MPV_FORMAT_NODE);
        observe("chapter-list/count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        observe("disc-menu-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
        observe(MpvConfigStore.CUSTOM_BUTTON_STATE_PROPERTY, MPVLib.MpvFormat.MPV_FORMAT_STRING);
        observe(VOD_QUEUE_PROPERTY, MPVLib.MpvFormat.MPV_FORMAT_STRING);
        if (primarySubtitleTextListener != null) {
            primarySubtitleTextObserved = true;
            observe(SUB_TEXT_PROPERTY, MPVLib.MpvFormat.MPV_FORMAT_STRING);
        }
        if (secondarySubtitleTextListener != null) {
            secondarySubtitleTextObserved = true;
            observe(SECONDARY_SUB_TEXT_PROPERTY, MPVLib.MpvFormat.MPV_FORMAT_STRING);
        }
    }

    private void observeTrackProperties(int count) {
        int limit = Math.min(Math.max(0, count), MAX_OBSERVED_TRACKS);
        for (int i = 0; i < limit; i++) {
            String prefix = "track-list/" + i + "/";
            observe(prefix + "type", MPVLib.MpvFormat.MPV_FORMAT_STRING);
            observe(prefix + "albumart", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
            observe(prefix + "id", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            observe(prefix + "title", MPVLib.MpvFormat.MPV_FORMAT_STRING);
            observe(prefix + "lang", MPVLib.MpvFormat.MPV_FORMAT_STRING);
            observe(prefix + "demux-id", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            observe(prefix + "src-id", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            observe(prefix + "codec", MPVLib.MpvFormat.MPV_FORMAT_STRING);
            observe(prefix + "selected", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
            observe(prefix + "demux-w", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            observe(prefix + "demux-h", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            observe(prefix + "demux-samplerate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            observe(prefix + "demux-channel-count", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            observe(prefix + "demux-bitrate", MPVLib.MpvFormat.MPV_FORMAT_INT64);
        }
    }

    private void observeChapterProperties(int count) {
        int limit = Math.min(Math.max(0, count), MAX_OBSERVED_CHAPTERS);
        for (int i = 0; i < limit; i++) {
            String prefix = "chapter-list/" + i + "/";
            observe(prefix + "time", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
            observe(prefix + "title", MPVLib.MpvFormat.MPV_FORMAT_STRING);
        }
    }

    private void dispatchProperty(String property, @Nullable Object value) {
        if (SUB_TEXT_PROPERTY.equals(property) || SECONDARY_SUB_TEXT_PROPERTY.equals(property)) {
            boolean secondary = SECONDARY_SUB_TEXT_PROPERTY.equals(property);
            Consumer<String> listener = secondary ? secondarySubtitleTextListener : primarySubtitleTextListener;
            if (listener == null) return;
            AtomicLong generationCounter = secondary ? secondarySubtitleTextGeneration : primarySubtitleTextGeneration;
            long generation = generationCounter.get();
            PropertyUpdate update = new PropertyUpdate(propertyGeneration.get(), value, 0L);
            postToMain(() -> {
                if (generation != generationCounter.get()
                        || listener != (secondary ? secondarySubtitleTextListener : primarySubtitleTextListener)) return;
                applyPropertyUpdate(property, update);
            });
            return;
        }
        boolean evidenceClock = VOD_QUEUE_PROPERTY.equals(property) || isTimePositionProperty(property)
                || "video-frame-submitted".equals(property);
        PropertyUpdate update = new PropertyUpdate(propertyGeneration.get(), value, evidenceClock ? System.nanoTime() : 0L);
        if (SpiderDebug.isEnabled()) {
            propertySnapshot.diagnosticUpdate(update.generation(), property, value, SystemClock.elapsedRealtime(),
                    com.github.catvod.crawler.DebugLogStore.captureGeneration());
            diagnostics.propertyChanged(property);
        }
        if (!isCoalescedProperty(property)) {
            postToMain(() -> applyPropertyUpdate(property, update));
            return;
        }
        boolean scheduleDrain = false;
        synchronized (propertyEventLock) {
            coalescedPropertyEvents.put(property, update);
            if (!coalescedPropertyDrainScheduled) {
                coalescedPropertyDrainScheduled = true;
                scheduleDrain = true;
            }
        }
        if (scheduleDrain) mainHandler.postDelayed(
                coalescedPropertyDrainRunnable, PROPERTY_EVENT_COALESCE_MS);
    }

    private void drainCoalescedPropertyEvents() {
        Map<String, Object> snapshot;
        synchronized (propertyEventLock) {
            snapshot = new LinkedHashMap<>(coalescedPropertyEvents);
            coalescedPropertyEvents.clear();
        }
        for (Map.Entry<String, Object> entry : snapshot.entrySet()) {
            applyPropertyUpdate(entry.getKey(), (PropertyUpdate) entry.getValue());
        }
        synchronized (propertyEventLock) {
            if (coalescedPropertyEvents.isEmpty()) {
                coalescedPropertyDrainScheduled = false;
            } else {
                mainHandler.postDelayed(
                        coalescedPropertyDrainRunnable,
                        PROPERTY_EVENT_COALESCE_MS);
            }
        }
    }

    private boolean isCoalescedProperty(String property) {
        return switch (property) {
            case "time-pos", "time-pos/full",
                    "demuxer-cache-duration", "demuxer-cache-state/cache-duration",
                    "demuxer-cache-time", "demuxer-cache-state/cache-end",
                    "demuxer-cache-state/reader-pts",
                    "cache-speed", "demuxer-cache-state/raw-input-rate",
                    "cache-buffering-state", "demuxer-cache-state/fw-bytes",
                    "demuxer-cache-state/total-bytes", "demuxer-cache-state/file-cache-bytes",
                    "avsync", "display-fps", "estimated-display-fps",
                    "decoder-frame-drop-count", "frame-drop-count",
                    "mistimed-frame-count", "vo-delayed-frame-count",
                    "width", "height", "video-params/w", "video-params/h",
                    "video-params/dw", "video-params/dh", "video-out-params/w",
                    "video-out-params/h", "video-out-params/dw", "video-out-params/dh",
                    "current-tracks/video/demux-w", "current-tracks/video/demux-h",
                    "container-fps", "estimated-vf-fps" -> true;
            default -> false;
        };
    }

    private void clearCoalescedPropertyEvents() {
        mainHandler.removeCallbacks(coalescedPropertyDrainRunnable);
        synchronized (propertyEventLock) {
            coalescedPropertyEvents.clear();
            coalescedPropertyDrainScheduled = false;
        }
    }

    private void applyPropertyUpdate(String property, PropertyUpdate update) {
        if (released) return;
        if (VOD_QUEUE_PROPERTY.equals(property)) {
            onVodQueuePacket(update.value(), update.receivedNanos());
            return;
        }
        var slot = vodQueue;
        if (slot != null && !slot.transitioned) {
            if (update.generation() > slot.baseGeneration) {
                Object value = update.value();
                if (update.generation() == slot.baseGeneration + 1
                        && (slot.successorProperties.size() < 32 || slot.successorProperties.containsKey(property))
                        && !"eof-reached".equals(property) && !"idle-active".equals(property)
                        && (value instanceof Number || value instanceof Boolean || value instanceof MpvPropertySnapshot.TrackList
                        || value instanceof String text && text.length() <= 256)) {
                    slot.successorProperties.put(property, update);
                }
                return;
            }
            if (("eof-reached".equals(property) || "idle-active".equals(property)) && Boolean.TRUE.equals(update.value())) {
                if (!slot.heldTerminal) { slot.heldTerminal = true; armVodQueueTimeout(3500); }
                return;
            }
        }
        if (priorVodGeneration > 0 && update.generation() < priorVodGeneration) return;
        if (Boolean.TRUE.equals(update.value()) && ("eof-reached".equals(property) || "idle-active".equals(property))
                && holdVodQueueEvent(MPVLib.MpvEvent.MPV_EVENT_END_FILE, update.generation())) return;
        if (!propertySnapshot.update(update.generation(), property, update.value())) return;
        if ("video-frame-submitted".equals(property) && update.generation() == propertyGeneration.get()
                && update.generation() == shortTailFileGeneration
                && update.receivedNanos() > shortTailSeekAtNanos) {
            shortTailFrameGeneration = update.generation();
            shortTailFrameObservedAtNanos = Boolean.TRUE.equals(update.value()) ? update.receivedNanos() : 0;
        }
        if ("demuxer-cache-state".equals(property)) {
            localProxyTailProof.update(update.generation(), currentPlayableUri,
                    update.value() instanceof String json ? json : null, SystemClock.elapsedRealtime());
        }
        if (isTimePositionProperty(property)) {
            if (pendingVodAdSeek != null) noteVodAdLanding(update);
            if (update.generation() == shortTailFileGeneration
                    && shortTailRestartAtNanos != 0
                    && update.receivedNanos() >= shortTailRestartAtNanos
                    && shortTailRestartAtNanos >= shortTailSeekAtNanos) {
                long positionMs = doubleSecondsToMs(update.value(), -1);
                if (shortTailPositionGeneration != update.generation()
                        || shortTailPositionObservedAtNanos < shortTailRestartAtNanos
                        || positionMs < shortTailPositionMs) {
                    shortTailPositionAdvancing = false;
                } else if (shortTailPositionMs >= 0 && positionMs > shortTailPositionMs) {
                    shortTailPositionAdvancing = true;
                }
                shortTailPositionGeneration = update.generation();
                shortTailPositionObservedAtNanos = update.receivedNanos();
                shortTailPositionMs = positionMs;
            }
        }
        handleProperty(property, update.value());
        if (isTimePositionProperty(property)) observeAdProgress(update);
    }

    private static boolean isTimePositionProperty(String property) {
        return "time-pos".equals(property) || "time-pos/full".equals(property);
    }

    private void noteVodAdLanding(PropertyUpdate update) {
        var seek = pendingVodAdSeek;
        var evidence = committedVodEvidence;
        if (evidence == null || hlsAdBoundary.committedTimeline(currentPlayableUri) == null) {
            pendingVodAdSeek = null;
            return;
        }
        if (!(update.value() instanceof Number value) || !Double.isFinite(value.doubleValue()) || value.doubleValue() < 0) return;
        long actualMs = doubleSecondsToMs(value, -1L);
        if (!seek.landed(update.generation(), update.receivedNanos(), actualMs)) return;
        pendingVodAdSeek = null;
        diagnostics.vodQueueEvidence(evidence, evidence.adSeekLanded(seek, actualMs));
    }

    private void handleProperty(String property, @Nullable Object value) {
        if (released) return;
        if ("options/msg-level".equals(property) && value instanceof String text) {
            // An initial mpv.conf readback or a later user change is a new restoration baseline.
            // Our own observer acknowledgement must not become that baseline.
            if (!text.equals(diagnosticAppliedMsgLevel)) {
                diagnosticBaseMsgLevel = text;
                diagnosticLogLevelApplied = false;
            }
            syncDiagnosticLogLevel();
        }
        if (MpvConfigStore.CUSTOM_BUTTON_STATE_PROPERTY.equals(property)) {
            // user-data is a NODE property: MPV_FORMAT_STRING serializes it as JSON,
            // including quotes around string values. Decode before matching button IDs.
            String states = "";
            if (value instanceof String json) {
                try {
                    Object decoded = new JSONTokener(json).nextValue();
                    if (decoded instanceof String ids) states = ids;
                } catch (JSONException ignored) {
                }
            }
            setCustomButtonStates(states);
            return;
        }
        boolean firstCacheTimeReadback = cacheTimeState.recordObserved(property, value);
        if (firstCacheTimeReadback) {
            MpvCacheTimeState.Snapshot cacheTime = cacheTimeState.snapshot();
            if (cacheTime.observedOptions() == 3) {
                PlaybackTrace.log("mpv-cache-time", playbackTraceId,
                        "master=%s reason=%s cache=%d readahead=%d hysteresis=%d observed=%d result=native-readback",
                        cacheTime.master().label(), cacheTime.reason().label(),
                        cacheTime.cacheSeconds(), cacheTime.readaheadSeconds(),
                        cacheTime.hysteresisSeconds(), cacheTime.observedOptions());
            }
        }
        boolean firstHlsReadback = autoHlsBitrateState.recordObserved(
                property, value);
        if (firstHlsReadback) {
            MpvAutoHlsBitrateState.Snapshot hls = autoHlsBitrateState.snapshot();
            PlaybackTrace.log("mpv-hls-variant", playbackTraceId,
                    "action=native-readback observed=%d count=%d",
                    hls.observedBitsPerSecond(), hls.observedCount());
        }
        if (mediaItem == null) {
            playbackState = Player.STATE_IDLE;
            loading = false;
            return;
        }
        propertyCache.put(property, value);
        boolean firstObservedCacheMetric = cacheObserverState.record(property, value, SystemClock.elapsedRealtime()) && cacheObserverState.observedCount() == 1;
        if (firstObservedCacheMetric) PlaybackTrace.log("mpv", playbackTraceId, "cache source=observer-first property=%s", property);
        cacheObservedVideoProperty(property, value);
        boolean stateChanged = false;
        switch (property) {
            case "time-pos", "time-pos/full" -> {
                long positionMs = doubleSecondsToMs(value, cachedPositionMs);
                hlsAdBoundary.playbackPositionChanged(positionMs);
                cachedPositionMs = stabilizedPositionMs(positionMs);
                updateHlsAdBoundary(cachedPositionMs);
                maybeSkipHlsAd();
            }
            case "duration", "duration/full" -> {
                long durationMs = doubleSecondsToMs(value, cachedDurationMs);
                // mpv can publish an initial duration observation as zero before the
                // demuxer knows the real timeline. If the later value does not change,
                // no property-change event arrives, so zero would stick. Keep the
                // timeline unset instead of materializing an unknown duration as zero.
                if (durationMs == 0) durationMs = C.TIME_UNSET;
                if (durationMs != cachedDurationMs) {
                    cachedDurationMs = durationMs;
                    stateChanged = true;
                }
            }
            case "seeking" -> {
                recoverySeeking = Boolean.TRUE.equals(value);
                if (Boolean.TRUE.equals(value) && !cachedNativeSeeking) videoRecoveryInterruption++;
                cachedNativeSeeking = Boolean.TRUE.equals(value);
                if (cachedNativeSeeking) {
                    localProxyTailProof.clear();
                    withdrawShortTailCacheOverlay();
                }
                else replayDeferredVideoDecoderFailure();
            }
            case "demuxer-cache-duration", "demuxer-cache-state/cache-duration" -> cachedCacheDurationMs = Math.max(0, doubleSecondsToMs(value, cachedCacheDurationMs));
            case "demuxer-cache-time", "demuxer-cache-state/cache-end" -> cachedCacheEndMs = Math.max(0, doubleSecondsToMs(value, cachedCacheEndMs));
            case "demuxer-cache-state/reader-pts" -> cachedCacheReaderPositionMs = Math.max(0, doubleSecondsToMs(value, cachedCacheReaderPositionMs));
            case "cache-speed", "demuxer-cache-state/raw-input-rate" -> {
                cachedCacheSpeedBytesPerSecond = Math.max(0,
                        longValue(value, cachedCacheSpeedBytesPerSecond));
                if (value instanceof Number) {
                    cachedCacheSpeedSampleAtMs = SystemClock.elapsedRealtime();
                }
            }
            case "cache-buffering-state" -> cachedCacheBufferingState = Math.max(0, (int) Math.min(100, longValue(value, cachedCacheBufferingState)));
            case "demuxer-cache-state/fw-bytes" -> cachedCacheForwardBytes = Math.max(0, longValue(value, cachedCacheForwardBytes));
            case "demuxer-cache-state/total-bytes" -> cachedCacheTotalBytes = Math.max(0, longValue(value, cachedCacheTotalBytes));
            case "demuxer-cache-state/file-cache-bytes" -> cachedCacheFileBytes = Math.max(0, longValue(value, cachedCacheFileBytes));
            case "demuxer-cache-idle", "demuxer-cache-state/idle" -> cachedCacheIdle = Boolean.TRUE.equals(value);
            case "demuxer-cache-state/underrun" -> recordCacheUnderrun(
                    Boolean.TRUE.equals(value));
            case "demuxer-cache-state/bof-cached" -> cachedCacheBof = Boolean.TRUE.equals(value);
            case "demuxer-cache-state/eof-cached" -> cachedCacheEof = Boolean.TRUE.equals(value);
            case "pause" -> {
                if (value instanceof Boolean paused) {
                    if (paused) videoRecoveryInterruption++;
                    recoveryNativePaused = paused;
                    boolean activeMedia = fileLoaded
                            && !stopping
                            && !eofReached
                            && playbackState != Player.STATE_IDLE
                            && playbackState != Player.STATE_ENDED;
                    boolean effectivePlayWhenReady = playWhenReady
                            && !initialTrackSelectionGateActive;
                    MpvPauseIntentPolicy.Action action = MpvPauseIntentPolicy.resolve(
                            effectivePlayWhenReady, paused, activeMedia);
                    if (action == MpvPauseIntentPolicy.Action.REASSERT_REQUESTED_STATE) {
                        boolean requestedPaused = shouldPauseNativePlayback();
                        PlaybackTrace.log("mpv", playbackTraceId,
                                "pause intent reconcile observed=%s requested=%s state=%d",
                                paused, requestedPaused, playbackState);
                        safeSetPropertyBoolean("pause", requestedPaused);
                    }
                }
            }
            case "paused-for-cache" -> {
                boolean nextLoading = Boolean.TRUE.equals(value);
                if (recoveringAd()) {
                    if (adWaitingForCache != nextLoading) {
                        adWaitingForCache = nextLoading;
                        armAdDeadline();
                    }
                    break;
                }
                if (nextLoading && !loading) videoRecoveryInterruption++;
                int nextPlaybackState = playbackState;
                if (nextLoading) nextPlaybackState = Player.STATE_BUFFERING;
                else if (playbackState == Player.STATE_BUFFERING && fileLoaded && playbackRestarted) nextPlaybackState = Player.STATE_READY;
                stateChanged = loading != nextLoading || playbackState != nextPlaybackState;
                loading = nextLoading;
                playbackState = nextPlaybackState;
                if (nextPlaybackState == Player.STATE_READY) endSeekBuffering("paused-for-cache");
                if (nextLoading) withdrawShortTailCacheOverlay();
            }
            case "eof-reached" -> {
                if (playerError != null) break;
                if (Boolean.TRUE.equals(value) && handleHlsAdBoundaryEof(false)) break;
                boolean wasEnded = playbackState == Player.STATE_ENDED;
                eofReached = MpvDiscMenuPolicy.isTerminalEof(
                        Boolean.TRUE.equals(value), discNavigationActive);
                if (eofReached) markPlaybackEnded("property:eof-reached");
                stateChanged = !wasEnded && playbackState == Player.STATE_ENDED;
            }
            case "idle-active" -> {
                if (playerError != null) break;
                boolean wasEnded = playbackState == Player.STATE_ENDED;
                idleActive = Boolean.TRUE.equals(value);
                if (idleActive && fileLoaded && !stopping && !handleHlsAdBoundaryEof(true)) {
                    markPlaybackEnded("property:idle-active");
                }
                stateChanged = !wasEnded && playbackState == Player.STATE_ENDED;
            }
            case "width", "height", "video-params/w", "video-params/h", "video-params/dw", "video-params/dh", "video-out-params/w", "video-out-params/h", "video-out-params/dw", "video-out-params/dh", "current-tracks/video/demux-w", "current-tracks/video/demux-h" -> {
                int previousWidth = videoSize.width;
                int previousHeight = videoSize.height;
                updateVideoSize("property:" + property);
                stateChanged = previousWidth != videoSize.width || previousHeight != videoSize.height;
                scheduleTrackRefresh(property);
            }
            case "container-fps", "estimated-vf-fps" -> {
                cachedContentFrameRate = videoFrameRate();
                applySurfaceFrameRate();
                scheduleTrackRefresh(property);
            }
            case "video-params/primaries", "video-params/gamma", "video-params/colorlevels", "video-params/colormatrix" -> scheduleTrackRefresh(property);
            case "current-vo" -> {
                observedCurrentVo = value instanceof String;
                cachedCurrentVo = value instanceof String text ? text : cachedCurrentVo;
            }
            case "android-dovi-fel-active" -> androidFelActive = Boolean.TRUE.equals(value);
            case "android-fel-bind-probe" -> diagnostics.felBindProbe().observed(value instanceof String text ? text : "unavailable");
            case "video-frame-submitted" -> {
                videoFrameSubmitted = Boolean.TRUE.equals(value);
                if (videoFrameSubmitted) videoOutputRecovery.noteSubmitted(propertyGeneration.get());
                stateChanged = reportFirstSubmittedVideoFrame();
            }
            case "current-gpu-context" -> cachedCurrentGpuContext = stringValue(value, cachedCurrentGpuContext);
            case "gpu-api" -> cachedGpuApi = stringValue(value, cachedGpuApi);
            case "current-ao" -> cachedCurrentAo = stringValue(value, cachedCurrentAo);
            case "audio-device" -> cachedAudioDevice = stringValue(value, cachedAudioDevice);
            case "audio-params/format" -> cachedAudioFormat = stringValue(value, "");
            case "audio-params/channel-count" -> cachedAudioChannels = Math.max(0,
                    (int) longValue(value, cachedAudioChannels));
            case "audio-params/samplerate" -> cachedAudioSampleRate = Math.max(0,
                    (int) longValue(value, cachedAudioSampleRate));
            case "audio-out-params/format" -> cachedAudioOutFormat = stringValue(value, "");
            case "audio-out-params/channel-count" -> cachedAudioOutChannels = Math.max(0,
                    (int) longValue(value, cachedAudioOutChannels));
            case "audio-out-params/samplerate" -> cachedAudioOutSampleRate = Math.max(0,
                    (int) longValue(value, cachedAudioOutSampleRate));
            case "current-tracks/audio/decoder" ->
                    cachedAudioDecoder = stringValue(value, "");
            case "current-tracks/audio/codec-profile" ->
                    cachedAudioCodecProfile = stringValue(value, "");
            case "hwdec-current" -> {
                observedHwdecCurrent = value instanceof String;
                cachedHwdecCurrent = value instanceof String text ? text : cachedHwdecCurrent;
            }
            case "avsync" -> cachedAvSyncSeconds = doubleValue(value, cachedAvSyncSeconds);
            case "display-fps" -> cachedDisplayFps = doubleValue(value, cachedDisplayFps);
            case "estimated-display-fps" -> cachedEstimatedDisplayFps = doubleValue(value, cachedEstimatedDisplayFps);
            case "decoder-frame-drop-count" -> {
                observedDroppedFrames = value instanceof Number;
                cachedDecoderDroppedFrames = Math.max(0, longValue(value, cachedDecoderDroppedFrames));
            }
            case "frame-drop-count" -> {
                observedDroppedFrames = value instanceof Number;
                cachedOutputDroppedFrames = Math.max(0, longValue(value, cachedOutputDroppedFrames));
            }
            case "mistimed-frame-count" -> cachedMistimedFrames = Math.max(0, longValue(value, cachedMistimedFrames));
            case "vo-delayed-frame-count" -> cachedDelayedFrames = Math.max(0, longValue(value, cachedDelayedFrames));
            case "display-sync-active" -> cachedDisplaySyncActive = Boolean.TRUE.equals(value);
            case "track-list/count" -> observeTrackProperties((int) Math.max(0, longValue(value, 0)));
            case "track-list" -> {
                if (value instanceof MpvPropertySnapshot.TrackList tracks && tracks.valid()) {
                    recoveryVideoTrack = tracks.entries().stream().anyMatch(track ->
                            MpvVideoOutputRecoveryPolicy.isMotionVideoTrack(
                                    String.valueOf(track.get("type")),
                                    Boolean.TRUE.equals(track.get("albumart")),
                                    Boolean.TRUE.equals(track.get("image"))));
                    replayDeferredVideoDecoderFailure();
                    applyPendingAdExternalSubtitles();
                }
                int previousWidth = videoSize.width;
                int previousHeight = videoSize.height;
                updateVideoSize("property:" + property);
                stateChanged = previousWidth != videoSize.width || previousHeight != videoSize.height;
                scheduleTrackRefresh(property);
            }
            // Native clears vid after decoder-init failure; that is not user intent.
            case "vid" -> scheduleTrackRefresh(property);
            case "aid", "current-tracks/video/id", "current-tracks/audio/id", "current-tracks/sub/id", "current-tracks/sub2/id" -> scheduleTrackRefresh(property);
            case "sid" -> {
                if ("no".equals(value)) updateSubtitleText(false, "");
                scheduleTrackRefresh(property);
            }
            case "secondary-sid" -> {
                if ("no".equals(value)) updateSubtitleText(true, "");
                scheduleTrackRefresh(property);
            }
            case "sub-visibility" -> {
                if (Boolean.FALSE.equals(value)) {
                    updateSubtitleText(false, "");
                    updateSubtitleText(true, "");
                }
                scheduleTrackRefresh(property);
            }
            case SUB_TEXT_PROPERTY -> updateSubtitleText(false, value instanceof String text ? text : "");
            case SECONDARY_SUB_TEXT_PROPERTY -> updateSubtitleText(true, value instanceof String text ? text : "");
            case "chapter" -> {
                if (value instanceof Number number) currentChapter = number.intValue();
                if (!shouldDeferStartupMetadataRefresh()) scheduleChapterRefresh();
            }
            case "chapter-list" -> {
                if (!shouldDeferStartupMetadataRefresh()) handleChapterListProperty(value);
            }
            case "disc-menu-active" -> {
                setDiscMenuActive(Boolean.TRUE.equals(value));
                Log.d(TAG, "disc menu active=" + discMenuActive + " available=" + discMenuAvailable);
                PlaybackTrace.log("mpv", playbackTraceId, "disc menu active=%s available=%s",
                        discMenuActive, discMenuAvailable);
                if (discMenuActive) requestIsoOsdSurface();
            }
            case "chapter-list/count" -> {
                observeChapterProperties((int) Math.max(0, longValue(value, 0)));
                if (!shouldDeferStartupMetadataRefresh()) scheduleChapterRefresh();
            }
            default -> {
                if (property.startsWith("track-list/")) scheduleTrackRefresh(property);
                else if (property.startsWith("chapter-list/")) scheduleChapterRefresh();
            }
        }
        if (stateChanged) invalidateState();
    }

    public Tracks getCurrentTracksSnapshot() {
        return currentTracks;
    }

    public VideoTrackDiagnostics getSelectedVideoTrackDiagnostics() {
        return selectedVideoTrackDiagnostics;
    }

    public AudioPlaybackDiagnostics.Snapshot getAudioPlaybackDiagnostics() {
        AudioPlaybackDiagnostics.Track current = selectedAudioTrackDiagnostics == null
                ? AudioPlaybackDiagnostics.Track.empty() : selectedAudioTrackDiagnostics;
        boolean automaticTrackDowngrade = !TextUtils.isEmpty(
                automaticAudioDowngradeReason)
                && sameAudioTrack(current, automaticAudioActiveTrack);
        AudioPlaybackDiagnostics.Track original = automaticTrackDowngrade
                ? automaticAudioOriginalTrack : current;
        AudioPlaybackDiagnostics.Track active = current;
        String reason = automaticTrackDowngrade
                ? automaticAudioDowngradeReason : "";
        // audio-params/* describes the decoder/filter side, not the active
        // AudioTrack.  Do not infer PCM from it before mpv publishes the
        // actual audio-out-params/* values; the panel must report runtime
        // output rather than a configured or intermediate format.
        String outputFormat = cachedAudioOutFormat;
        AudioPlaybackDiagnostics.OutputMode outputMode =
                AudioPlaybackDiagnostics.mpvOutputMode(outputFormat);
        if (outputMode == AudioPlaybackDiagnostics.OutputMode.PASSTHROUGH) {
            AudioPlaybackDiagnostics.Track passthrough =
                    AudioPlaybackDiagnostics.passthroughTrack(active, outputFormat);
            String originalCodec = original.codec().toLowerCase(Locale.US);
            if ("DTS Core".equals(passthrough.codec())
                    && (originalCodec.contains("dts-hd")
                    || originalCodec.contains("dts:x"))) {
                if (dtsHdFallbackSourceTrack.available()) {
                    original = dtsHdFallbackSourceTrack;
                }
                active = AudioPlaybackDiagnostics.passthroughTrack(original, outputFormat);
                reason = "dts-hd-core";
            } else {
                active = passthrough;
            }
        }
        int outputChannels = cachedAudioOutChannels;
        int outputSampleRate = cachedAudioOutSampleRate;
        AudioPlaybackDiagnostics.DecodeMode decodeMode =
                outputMode == AudioPlaybackDiagnostics.OutputMode.PASSTHROUGH
                        ? AudioPlaybackDiagnostics.DecodeMode.NONE
                        : isRawPcmTrack(active)
                        ? AudioPlaybackDiagnostics.DecodeMode.NONE
                        : outputMode == AudioPlaybackDiagnostics.OutputMode.PCM
                        ? mpvAudioDecodeMode(cachedAudioDecoder)
                        : AudioPlaybackDiagnostics.DecodeMode.UNKNOWN;
        if (isAudioDiagnosticsFailure(current)) {
            AudioPlaybackDiagnostics.FailureReason failureReason =
                    AudioPlaybackDiagnostics.failureReason(playerError.errorCode);
            AudioPlaybackDiagnostics.DecodeMode attemptedDecode =
                    cachedAudioDecoder == null || cachedAudioDecoder.isBlank()
                            ? decodeMode : mpvAudioDecodeMode(cachedAudioDecoder);
            return new AudioPlaybackDiagnostics.Snapshot(original, active,
                    attemptedDecode, cachedAudioDecoder, outputMode, outputChannels,
                    outputSampleRate, false, reason,
                    AudioPlaybackDiagnostics.lastAttemptLevel(
                            failureReason, outputMode, attemptedDecode),
                    AudioPlaybackDiagnostics.RuntimeState.FAILED, failureReason);
        }
        return new AudioPlaybackDiagnostics.Snapshot(original, active,
                decodeMode, cachedAudioDecoder, outputMode, outputChannels,
                outputSampleRate, false, reason);
    }

    private boolean isAudioDiagnosticsFailure(AudioPlaybackDiagnostics.Track current) {
        if (playerError == null || current == null || !current.available()) return false;
        String message = playerError.getMessage();
        if (message != null && (message.startsWith(ERROR_NETWORK_FAILED)
                || message.startsWith(ERROR_NO_AV_DATA)
                || message.startsWith(ERROR_INVALID_MEDIA_DATA)
                || message.startsWith(ERROR_VIDEO_OUTPUT_FAILED)
                || message.startsWith(ERROR_DRM_UNSUPPORTED))) {
            return false;
        }
        return AudioPlaybackDiagnostics.failureReason(playerError.errorCode)
                != AudioPlaybackDiagnostics.FailureReason.UNKNOWN
                || !TextUtils.isEmpty(cachedAudioDecoder)
                || !TextUtils.isEmpty(cachedAudioFormat);
    }

    /** Metadata for the first video track, including when mpv temporarily reports vid=no. */
    public VideoTrackDiagnostics getAvailableVideoTrackDiagnostics() {
        return availableVideoTrackDiagnostics;
    }

    public VideoSize getVideoSizeSnapshot() {
        return videoSize;
    }

    public void setVideoSizeProbeListener(@Nullable BiConsumer<Integer, Integer> listener) {
        videoSizeProbeListener = listener;
    }

    public void setInitialOsdSurfaceRequested(boolean requested) {
        initialOsdSurfaceRequested = requested;
        if (mediaItem != null) return;
        osdSurfaceUsedForCurrentMedia = requested;
        setOsdSurfaceRequested(requested);
    }

    public void setInitialTrackSelectionGateRequested(boolean requested) {
        initialTrackSelectionGateRequested = requested;
    }

    public void setInitialSubtitleTrackId(@Nullable String trackId) {
        initialSubtitleTrackId = trackId;
    }

    public void releaseInitialTrackSelectionGate() {
        releaseInitialTrackSelectionGate("tracks-restored");
    }

    private void releaseInitialTrackSelectionGate(String reason) {
        if (!initialTrackSelectionGateActive) return;
        initialTrackSelectionGateActive = false;
        mainHandler.removeCallbacks(initialTrackSelectionGateTimeoutRunnable);
        PlaybackTrace.log("mpv", playbackTraceId,
                "initial track gate released reason=%s play=%s fileLoaded=%s restart=%s",
                reason, playWhenReady, fileLoaded, playbackRestarted);
        if (initialized && fileLoaded && !stopping && !eofReached) {
            safeSetPropertyBoolean("pause", shouldPauseNativePlayback());
            invalidateState();
        }
    }

    private boolean shouldPauseNativePlayback() {
        return MpvInitialTrackSelectionPolicy.shouldPauseNativePlayback(
                playWhenReady, initialTrackSelectionGateActive);
    }

    public void resetTrackSelection() {
        audioTrackManuallySelected = true;
        preferAacApplied = true;
        clearAutomaticAudioDowngrade();
        setMpvTrack(C.TRACK_TYPE_VIDEO, "auto");
        setMpvTrack(C.TRACK_TYPE_AUDIO, "auto");
        setMpvTrack(C.TRACK_TYPE_TEXT, "auto");
        setSecondarySubtitleTrackSelection("no");
        refreshTracks();
        invalidateState();
    }

    public void setTrackSelection(int type, String mpvId) {
        if (TextUtils.isEmpty(mpvId)) return;
        if (type == C.TRACK_TYPE_AUDIO) {
            audioTrackManuallySelected = true;
            preferAacApplied = true;
            clearAutomaticAudioDowngrade();
        }
        setMpvTrack(type, mpvId);
        refreshTracks();
        invalidateState();
    }

    public void restoreVideoTrackSelection() {
        if (!initialized || config.deferStartupTrackRefresh() && !playbackRestarted) return;
        int count = Math.max(0, intProperty("track-list/count", 0));
        for (int index = 0; index < count; index++) {
            TrackInfo info = readTrackInfo(index, C.INDEX_UNSET);
            if (info == null || info.type != C.TRACK_TYPE_VIDEO) continue;
            setMpvTrack(C.TRACK_TYPE_VIDEO, info.id);
            SpiderDebug.log("mpv", "restore video track id=%s codec=%s", info.id, info.codec);
            refreshTracks();
            invalidateState();
            return;
        }
        SpiderDebug.log("mpv", "restore video track skipped no video track");
    }

    public void setSecondarySubtitleTrackSelection(String mpvId) {
        if (TextUtils.isEmpty(mpvId) || !initialized) return;
        safeSetPropertyString("secondary-sid", mpvId);
        syncOsdSurfaceRequirementFromMpv();
        SpiderDebug.log("mpv", "select secondary subtitle id=%s", mpvId);
        refreshTracks();
        invalidateState();
    }

    public boolean isSecondarySubtitleSelected(String mpvId) {
        if (TextUtils.isEmpty(mpvId)) return false;
        String selected = secondarySubtitleTrackId();
        if (TextUtils.isEmpty(selected) || isAutoTrackChoice(selected) || isDisabledTrackChoice(selected)) return false;
        return selected.equals(mpvId) || normalizeTrackId(selected).equals(normalizeTrackId(mpvId));
    }

    public boolean selectEdition(MediaEdition edition) {
        if (edition == null || edition.index < 0 || edition.index >= currentChapters.size()) return false;
        currentChapter = edition.index;
        if (initialized) safeSetPropertyInt("chapter", edition.index);
        refreshChapters();
        invalidateState();
        return true;
    }

    private void setMpvTrack(int type, String mpvId) {
        if (type == C.TRACK_TYPE_VIDEO) {
            videoRecoveryInterruption++;
            videoDisabledByUser = isDisabledTrackChoice(mpvId);
        }
        if (type == C.TRACK_TYPE_VIDEO) recoveryVideoDisabled = isDisabledTrackChoice(mpvId);
        if (!initialized) return;
        String property = mpvTrackProperty(type);
        if (property == null) return;
        String current = propertyStringOrInt(property);
        if (MpvInitialTrackSelectionPolicy.isSameTrackSelection(
                current, mpvId)) {
            SpiderDebug.log("mpv",
                    "select track skipped type=%d property=%s id=%s reason=already-selected",
                    type, property, mpvId);
            return;
        }
        try {
            mpvSetPropertyString(property, mpvId);
            if (type == C.TRACK_TYPE_TEXT) syncOsdSurfaceRequirementFromMpv();
            Log.d(TAG, "set track property=" + property + " requested=" + mpvId + " actual=" + propertyStringOrInt(property));
        } catch (Throwable e) {
            Log.e(TAG, "set track failed property=" + property + " requested=" + mpvId, e);
        }
        SpiderDebug.log("mpv", "select track type=%d property=%s id=%s", type, property, mpvId);
    }

    @Nullable
    private String mpvTrackProperty(int type) {
        return switch (type) {
            case C.TRACK_TYPE_VIDEO -> "vid";
            case C.TRACK_TYPE_AUDIO -> "aid";
            case C.TRACK_TYPE_TEXT -> "sid";
            default -> null;
        };
    }

    private void handleEvent(int eventId) {
        if (released) return;
        if (playerError != null && eventId != MPVLib.MpvEvent.MPV_EVENT_SHUTDOWN) return;
        if (adRecovery != null && adRecovery.waitingForStart() && eventId != MPVLib.MpvEvent.MPV_EVENT_START_FILE
                && eventId != MPVLib.MpvEvent.MPV_EVENT_SHUTDOWN) return;
        if (mediaItem == null && eventId != MPVLib.MpvEvent.MPV_EVENT_SHUTDOWN) {
            playbackState = Player.STATE_IDLE;
            loading = false;
            Log.d(TAG, "Ignore stale mpv event without media item event=" + eventId);
            invalidateState();
            return;
        }
        switch (eventId) {
            case MPVLib.MpvEvent.MPV_EVENT_START_FILE -> {
                withdrawShortTailCacheOverlay();
                videoOutputRecovery.begin(propertyGeneration.get());
                recoveryVideoTrack = false;
                recoverySeeking = false;
                recoveryNativePaused = !playWhenReady;
                if (adRecovery != null && !adRecovery.startFile(propertyGeneration.get())) clearAdRecovery();
                hlsAdSkipState.clear();
                hlsAdBoundary.clear();
                hlsAdBoundary.resetFileOptions();
                forgetHlsAdOptions();
                hlsAdClipStillActive = false;
                hlsAdBoundaryUnavailable = false;
                androidFelActive = false;
                videoFrameSubmitted = false;
                firstVideoFrameReported = false;
                newlyRenderedFirstFrame = false;
                mediaReplacementCoordinator.onStartFile();
                mainHandler.removeCallbacks(mediaReplacementStopTimeoutRunnable);
                loadStarted = true;
                subtitleSources.clear();
                clearSubtitleText();
                pendingQueuedSubtitles = false;
                playbackState = Player.STATE_BUFFERING;
                loading = true;
                fileLoaded = false;
                fileLoadedAtElapsedRealtimeMs = 0;
                playbackRestarted = false;
                stopping = false;
                eofReached = false;
                idleActive = false;
                // A new load supersedes any open seek window. Leaving it armed lets its
                // timeout fire once this load reaches FILE_LOADED and publish READY over
                // a file that has not restarted playback yet.
                endSeekBuffering("start-file");
                resetFailureSignals();
                if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "event=start-file source=%s", MpvDiagnosticsPolicy.sourceSummary(currentPlayableUri));
                mainHandler.removeCallbacks(endFileValidationRunnable);
                mainHandler.removeCallbacks(loadStartRetryRunnable);
                startStateRefresh();
            }
            case MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                if (loadedUnexpectedImage()) {
                    fail(mpvError(ERROR_UNEXPECTED_IMAGE, "path=" + firstNonEmpty(stringProperty("path", ""), currentPlayableUri)), PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED);
                    return;
                }
                fileLoaded = true;
                if (adRecovery != null) adRecovery.fileLoaded(propertyGeneration.get());
                refreshVideoRecoveryConstraints();
                recoverySoftwareFallbackDisabled |= "no".equalsIgnoreCase(
                        MpvConfigStore.getOptionValue("hwdec-software-fallback"));
                recoveryVideoDisabled |= MpvVideoOutputRecoveryPolicy.isExplicitVideoDisabled(
                        MpvConfigStore.getOptionValue("vid"), config.extraOptions().get("vid"));
                // Resolve the actual native chain once at this lifecycle
                // boundary. Property-change delivery may follow FILE_LOADED;
                // an earlier cached false must not trigger an App rebuild.
                androidFelActive = booleanProperty("android-dovi-fel-active", false);
                if (androidFelActive) {
                    cachedCurrentVo = stringProperty("current-vo", "gpu-next");
                    observedCurrentVo = true;
                    cachedCurrentGpuContext = stringProperty("current-gpu-context", "");
                    if (config.restoreFelAutomaticSubtitles()
                            && TextUtils.isEmpty(initialSubtitleTrackId)
                            && "no".equals(config.extraOptions().get("sid"))) {
                        // Undo only the App's direct-output startup default.
                        // Saved/manual selections and explicit mpv.conf sid
                        // stay authoritative; file-local reset protects reuse.
                        safeSetPropertyString("file-local-options/sid", "auto");
                    }
                }
                reportFirstSubmittedVideoFrame();
                discNavigationActive = MpvDiscMenuPolicy.usesRawIso(currentIsoUri)
                        && booleanProperty("disc-nav-active", false);
                discMenuAvailable |= discNavigationActive;
                if (discNavigationActive) {
                    // Navigation deliberately reads on demand, so waiting for a
                    // read-ahead cache to fill repeatedly pauses menu playback.
                    // Keep this override file-local: ordinary titles retain the
                    // configured cache policy on the next load, even on reuse.
                    safeSetPropertyString("file-local-options/cache-pause", "no");
                    Log.i(TAG, "disc navigation start: ignore flat history position="
                            + initialSeekPositionMs + " cache-pause="
                            + booleanProperty("cache-pause", true));
                    initialSeekPositionMs = C.TIME_UNSET;
                    loadStartPositionMs = C.TIME_UNSET;
                    cachedPositionMs = 0;
                    seekPositionState.clear();
                }
                fileLoadedAtElapsedRealtimeMs = SystemClock.elapsedRealtime();
                cacheObserverState.onFileLoaded(SystemClock.elapsedRealtime());
                mainHandler.removeCallbacks(endFileValidationRunnable);
                playbackState = Player.STATE_BUFFERING;
                loading = true;
                updateVideoSize("event=file-loaded");
                applyVideoAspect();
                if (config.deferStartupTrackRefresh()) {
                    scheduleTrackRefresh("event=file-loaded");
                } else {
                    refreshTracks();
                    refreshChapters();
                }
                if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "event=file-loaded duration=%d size=%dx%d path=%s", cachedDurationMs, videoSize.width, videoSize.height, MpvDiagnosticsPolicy.sourceSummary(currentPlayableUri));
                if (!pendingQueuedSubtitles) addSubtitleConfigurations();
                if (adTracks != null) restoreAdTracks();
                if (initialSeekPositionMs != C.TIME_UNSET) {
                    long targetPositionMs = resolveHlsAdSeekTarget(initialSeekPositionMs);
                    initialSeekPositionMs = C.TIME_UNSET;
                    resetCacheTimelineForSeek(targetPositionMs);
                    seekPositionState.begin(
                            targetPositionMs, SystemClock.elapsedRealtime());
                    boolean loadedAtTarget = loadStartPositionMs == targetPositionMs;
                    if (!loadedAtTarget) {
                        seekMpv(targetPositionMs);
                    } else if (shouldCollectDebugDetails()) {
                        PlaybackTrace.log("mpv", playbackTraceId,
                                "initial seek embedded target=%d observed=%d",
                                targetPositionMs, cachedPositionMs);
                    }
                }
                if (loadStartPositionMs != C.TIME_UNSET && !cachedNativeSeeking) {
                    stabilizedPositionMs(cachedPositionMs);
                }
                loadStartPositionMs = C.TIME_UNSET;
                updateHlsAdBoundary(resolveHlsAdSeekTarget(cachedPositionMs));
                safeSetPropertyBoolean("pause", shouldPauseNativePlayback());
                updatePreloadCacheOverlay();
                startStateRefresh();
            }
            case MPVLib.MpvEvent.MPV_EVENT_SEEK -> {
                // mpv stops playback here and only resumes at PLAYBACK_RESTART. Seeks that
                // mpv starts on its own (chapter jumps, its own EDL/loop handling) never
                // pass through handleSeek, so this is the second entrance to the same
                // window; handleSeek covers the ones the app requests.
                boolean reseekingInWindow = playbackState == Player.STATE_BUFFERING && seekBufferingActive;
                if (fileLoaded && !stopping && playbackState != Player.STATE_IDLE
                        && playbackState != Player.STATE_ENDED
                        && (playbackState != Player.STATE_BUFFERING || reseekingInWindow)) {
                    // A BUFFERING that a cache stall opened is left alone: it is not a seek,
                    // and claiming it would drop a real rebuffer from the statistics. An open
                    // seek window does restart its deadline, so a chain of chapter jumps
                    // cannot inherit the remaining time of the first one.
                    playbackState = Player.STATE_BUFFERING;
                    beginSeekBuffering("event");
                }
            }
            case MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                recoverySeeking = false;
                if (adRecovery != null) {
                    if (!fileLoaded) return;
                    adRecovery.restarted(propertyGeneration.get(), lastRestartNanos);
                } else {
                    boolean finishingAdSeek = hlsAdBoundary.pending();
                    hlsAdBoundary.playbackRestarted(doubleSecondsToMs(
                            doubleProperty("playback-time", cachedPositionMs / SECONDS_TO_MS), cachedPositionMs));
                    if (finishingAdSeek && !hlsAdBoundary.pending() && hlsAdBoundary.range() == null) restoreHlsAdBoundary();
                }
                playbackRestarted = true;
                endSeekBuffering("playback-restart");
                // Some sources do not send a second duration change after the startup
                // zero observation. Read the settled timeline once playback restarts.
                if (cachedDurationMs == C.TIME_UNSET || cachedDurationMs == 0) {
                    long durationMs = doublePropertyMs("duration", C.TIME_UNSET);
                    if (durationMs != cachedDurationMs) {
                        cachedDurationMs = durationMs;
                        invalidateState();
                    }
                }
                if (takeQueuedSubtitles()) addSubtitleConfigurations();
                if (config.deferStartupTrackRefresh()) {
                    scheduleTrackRefresh("event=playback-restart");
                }
                if (initialTrackSelectionGateActive) {
                    mainHandler.removeCallbacks(initialTrackSelectionGateTimeoutRunnable);
                    mainHandler.postDelayed(initialTrackSelectionGateTimeoutRunnable,
                            INITIAL_TRACK_SELECTION_RESTORE_TIMEOUT_MS);
                }
                if (currentLikelyHls) requestHlsPreload(cachedPositionMs);
                updateVideoSize("event=playback-restart");
                if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "event=playback-restart position=%d duration=%d size=%dx%d", cachedPositionMs, cachedDurationMs, videoSize.width, videoSize.height);
                if (!recoveringAd() && playbackState != Player.STATE_ENDED) {
                    playbackState = Player.STATE_READY;
                    loading = false;
                    startStateRefresh();
                }
            }
            case MPVLib.MpvEvent.MPV_EVENT_VIDEO_RECONFIG -> {
                videoReconfigCount++;
                updateVideoSize("event=video-reconfig#" + videoReconfigCount);
            }
            case MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
                handleEndFile(MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_UNKNOWN, MPVLib.MpvError.MPV_ERROR_SUCCESS, null);
                return;
            }
            case MPVLib.MpvEvent.MPV_EVENT_IDLE -> {
                if (adRecovery != null && adRecovery.awaitingLoadedFile()) return;
                if (fileLoaded && !stopping) {
                    if (handleHlsAdBoundaryEof(true)) return;
                    markPlaybackEnded("event:idle");
                } else if (loading && !stopping) {
                    playbackState = Player.STATE_BUFFERING;
                    mainHandler.removeCallbacks(endFileValidationRunnable);
                    mainHandler.postDelayed(endFileValidationRunnable, END_FILE_VALIDATION_DELAY_MS);
                    startStateRefresh();
                }
            }
            case MPVLib.MpvEvent.MPV_EVENT_SHUTDOWN -> {
                if (playerError != null) return;
                if (fileLoaded && !stopping) {
                    markPlaybackEnded("event:shutdown");
                } else {
                    playbackState = Player.STATE_IDLE;
                    loading = false;
                    stopStateRefresh();
                }
            }
            default -> {
            }
        }
        invalidateState();
    }

    private void handleEndFile(int reason, int error, @Nullable String errorText) {
        if (released) return;
        if (mediaReplacementCoordinator.shouldIgnoreEndFile(stopping, loadStarted)) {
            SpiderDebug.log("mpv", "ignore replaced-media end-file generation=%d reason=%s(%d) error=%s(%d)", mediaReplacementCoordinator.generation(), endFileReasonName(reason), reason, mpvErrorName(error), error);
            return;
        }
        if (!stopping && (playerError != null || adRecovery != null && adRecovery.waitingForStart())) return;
        if (!stopping && adRecovery != null && adRecovery.awaitingLoadedFile()
                && reason != MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) return;
        if (!stopping && fileLoaded
                && (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF
                || reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_UNKNOWN)
                && error == MPVLib.MpvError.MPV_ERROR_SUCCESS
                && handleHlsAdBoundaryEof(true)) {
            invalidateState();
            return;
        }
        // The file is over however this ends, so no seek inside it can still resolve.
        endSeekBuffering("end-file");
        clearAdRecovery();
        forgetHlsAdOptions();
        clearSubtitleText();
        lastEndFileReason = reason;
        lastEndFileError = error;
        lastEndFileErrorText = errorText;
        if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "event=end-file reason=%s(%d) error=%s(%d) text=%s loaded=%s restart=%s eof=%s stopping=%s source=%s",
                endFileReasonName(reason), reason, mpvErrorName(error), error, TextUtils.isEmpty(errorText) ? "-" : MpvDiagnosticsPolicy.redactSensitive(errorText),
                fileLoaded, playbackRestarted, eofReached, stopping, MpvDiagnosticsPolicy.sourceSummary(currentPlayableUri));
        stopStateRefresh();
        loading = false;
        boolean resumeReplacement = false;
        if (stopping) {
            stopping = false;
            resumeReplacement = mediaReplacementCoordinator.resumeAfterStopAcknowledged();
        } else if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) {
            fail(nativeEndFileError(reason, error, errorText), nativeEndFilePlaybackExceptionCode(error));
            return;
        } else if (isSuccessfulNaturalEof(reason, error)) {
            playbackState = Player.STATE_ENDED;
        } else if (isFailedLoadedMedia()) {
            fail(new IOException(failedLoadedMediaMessage()), PlaybackException.ERROR_CODE_DECODING_FAILED);
            return;
        } else if (fileLoaded || eofReached) {
            markPlaybackEnded("event:end-file");
        } else {
            loading = true;
            playbackState = Player.STATE_BUFFERING;
            mainHandler.removeCallbacks(endFileValidationRunnable);
            mainHandler.postDelayed(endFileValidationRunnable, END_FILE_VALIDATION_DELAY_MS);
            startStateRefresh();
        }
        invalidateState();
        if (resumeReplacement) resumeMediaReplacement("stop-ack");
    }

    private void markPlaybackEnded(String reason) {
        clearAdRecovery();
        if (playbackState == Player.STATE_ENDED) return;
        endSeekBuffering("ended");
        eofReached = true;
        loading = false;
        playbackState = Player.STATE_ENDED;
        stopStateRefresh();
        mainHandler.removeCallbacks(endFileValidationRunnable);
        mainHandler.removeCallbacks(loadStartRetryRunnable);
        SpiderDebug.log("mpv", "playback ended reason=%s position=%d duration=%d", reason, cachedPositionMs, cachedDurationMs);
        stopMainThreadWatchdog();
    }

    private boolean isSuccessfulNaturalEof(int reason, int error) {
        if (reason != MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF || error != MPVLib.MpvError.MPV_ERROR_SUCCESS || !fileLoaded) return false;
        if (eofReached) return true;
        long duration = cachedDurationMs;
        long position = cachedPositionMs;
        if (duration == C.TIME_UNSET || duration <= 0) return playbackRestarted && position > 0 && !sawNetworkError && !sawDecodeError && !sawDrmError;
        long tolerance = Math.max(3000L, Math.min(15000L, duration / 100L));
        return position >= Math.max(0, duration - tolerance);
    }

    private boolean isLikelyHls(MediaItem item, String uri) {
        if (uri != null && uri.startsWith("edl://")) return false;
        if (item.localConfiguration != null) {
            String mimeType = item.localConfiguration.mimeType;
            if (MimeTypes.APPLICATION_M3U8.equals(mimeType)
                    || "application/vnd.apple.mpegurl".equalsIgnoreCase(mimeType)
                    || "application/x-mpegurl".equalsIgnoreCase(mimeType)
                    || "hls".equalsIgnoreCase(mimeType)) {
                return true;
            }
        }
        String lower = uri == null ? "" : uri.toLowerCase(Locale.US);
        return lower.contains("m3u8");
    }

    private boolean isLikelyDash(MediaItem item, String uri) {
        if (uri != null && uri.startsWith("edl://")) return false;
        if (item.localConfiguration != null) {
            String mimeType = item.localConfiguration.mimeType;
            if (MimeTypes.APPLICATION_MPD.equals(mimeType)
                    || "application/dash+xml".equalsIgnoreCase(mimeType)
                    || "dash".equalsIgnoreCase(mimeType)) {
                return true;
            }
        }
        String lower = uri == null ? "" : uri.toLowerCase(Locale.US);
        return lower.contains(".mpd") || lower.contains("type=mpd") || lower.contains("format=mpd");
    }

    private boolean loadedUnexpectedImage() {
        String path = firstNonEmpty(stringProperty("path", ""), currentPlayableUri);
        if (!isImageUri(path)) return false;
        if (!TextUtils.isEmpty(currentPlayableUri) && sameUri(path, currentPlayableUri)) return false;
        Log.w(TAG, "unexpected image pathScheme=" + safeScheme(path)
                + " requestedScheme=" + safeScheme(currentPlayableUri)
                + " requestedLen=" + (currentPlayableUri == null ? 0 : currentPlayableUri.length()));
        return true;
    }

    private String safeScheme(String value) {
        try {
            return String.valueOf(Uri.parse(value).getScheme());
        } catch (Throwable ignored) {
            return "invalid";
        }
    }

    private boolean isImageUri(String uri) {
        if (TextUtils.isEmpty(uri)) return false;
        String lower = uri.toLowerCase(Locale.US);
        int end = lower.length();
        int query = lower.indexOf('?');
        int fragment = lower.indexOf('#');
        if (query >= 0) end = Math.min(end, query);
        if (fragment >= 0) end = Math.min(end, fragment);
        lower = lower.substring(0, end);
        return lower.endsWith(".png")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".webp")
                || lower.endsWith(".gif")
                || lower.endsWith(".bmp")
                || lower.endsWith(".avif");
    }

    private boolean sameUri(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    private boolean shouldProxyHls(String uri, boolean likelyHls) {
        if (!likelyHls || TextUtils.isEmpty(uri)) return false;
        Uri parsed = Uri.parse(uri);
        String scheme = parsed.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return false;
        return !"/mpv/index.m3u8".equals(parsed.getPath()) && !"/mpv/item".equals(parsed.getPath());
    }

    private boolean hasDrmConfiguration(MediaItem item) {
        return item != null && item.localConfiguration != null && item.localConfiguration.drmConfiguration != null;
    }

    private Map<String, String> applyMediaOptions(MediaItem item) {
        MpvRequestHeaderPolicy.Resolved resolved = MpvRequestHeaderPolicy.resolve(extractHeaders(item), config.userAgent());
        Map<String, String> headers = resolved.headers();
        String userAgent = resolved.userAgent();
        String referer = resolved.referer();
        String origin = resolved.origin();
        String headerFields = buildHeaderFields(headers);
        setRuntimeString("user-agent", userAgent == null ? "" : userAgent);
        setRuntimeString("referrer", referer == null ? "" : referer);
        setRuntimeString("http-header-fields", headerFields);
        if (item.mediaMetadata.title != null) setRuntimeString("force-media-title", item.mediaMetadata.title.toString());
        SpiderDebug.log("mpv", "media options sourceHeadersOnly=true uaEmpty=%s refererEmpty=%s originEmpty=%s headerNames=%s headerFields=%s",
                TextUtils.isEmpty(userAgent), TextUtils.isEmpty(referer), TextUtils.isEmpty(origin), headerNames(headers), !TextUtils.isEmpty(headerFields));
        return headers;
    }

    private Map<String, String> extractHeaders(MediaItem item) {
        if (item.requestMetadata.extras == null) return Map.of();
        android.os.Bundle extras = item.requestMetadata.extras;
        java.util.LinkedHashMap<String, String> headers = new java.util.LinkedHashMap<>();
        for (String key : extras.keySet()) {
            Object raw = extras.get(key);
            if (raw instanceof String value) headers.put(key, value);
        }
        return headers;
    }

    private String buildHeaderFields(Map<String, String> headers) {
        if (headers.isEmpty()) return "";
        List<String> fields = new ArrayList<>();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String key = entry.getKey();
            if (equalsHeader(key, HttpHeaders.USER_AGENT) || equalsHeader(key, HttpHeaders.REFERER) || equalsHeader(key, HttpHeaders.RANGE)) continue;
            fields.add(key + ": " + escapeListValue(entry.getValue()));
        }
        return String.join(",", fields);
    }

    private List<String> headerNames(Map<String, String> headers) {
        if (headers.isEmpty()) return List.of();
        List<String> names = new ArrayList<>();
        for (String key : headers.keySet()) names.add(key);
        return names;
    }

    private String escapeListValue(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace(",", "\\,");
    }

    private boolean equalsHeader(String a, String b) {
        return a != null && a.equalsIgnoreCase(b);
    }

    private String playableUri(Uri uri) throws IOException {
        String value = uri.toString();
        if (isConcatenatingUri(value)) return edlUri(value);
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(uri, "r");
            if (fd == null) throw new IOException("Unable to open content uri: " + uri);
            contentFds.add(fd);
            return "fd://" + fd.getFd();
        }
        return value;
    }

    private String nativePlayableUri(MediaItem item) throws IOException {
        if (committedVodTransport != null && committedVodTransport.isLocalProxyLease()) {
            if (!committedVodTransport.matchesPreparedSource(item.localConfiguration.uri.toString(), java.util.Map.of()))
                throw new IOException("Owned local proxy transport unavailable");
            return committedVodTransport.playbackUrl();
        }
        return playableUri(item);
    }

    private String playableUri(MediaItem item) throws IOException {
        Uri requestUri = item.requestMetadata.mediaUri;
        if (requestUri != null && isConcatenatingUri(requestUri.toString())) return edlUri(requestUri.toString());
        return playableUri(item.localConfiguration.uri);
    }

    private boolean isConcatenatingUri(String uri) {
        return uri != null && uri.contains(CONCAT_SOURCE_SEPARATOR) && uri.contains(CONCAT_DURATION_SEPARATOR);
    }

    private String edlUri(String uri) throws IOException {
        StringBuilder builder = new StringBuilder("edl://");
        int count = 0;
        for (String split : uri.split(CONCAT_SOURCE_SEPARATOR_REGEX)) {
            String[] info = split.split(CONCAT_DURATION_SEPARATOR_REGEX, 2);
            if (info.length < 2 || TextUtils.isEmpty(info[0])) continue;
            if (count++ > 0) builder.append(';');
            builder.append("file=").append(edlValue(info[0]));
            long durationUs = parseLong(info[1], C.TIME_UNSET);
            if (durationUs > 0) builder.append(",length=").append(String.format(Locale.US, "%.3f", durationUs / MICROSECONDS_TO_SECONDS));
        }
        if (count == 0) throw new IOException("Invalid concatenating media uri");
        SpiderDebug.log("mpv", "concat uri converted to EDL segments=%d", count);
        return builder.toString();
    }

    private String edlValue(String value) {
        return "%" + value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + "%" + value;
    }

    private long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private void prepareDeclaredSubtitleSurface() {
        if (mediaItem != null && mediaItem.localConfiguration != null
                && !mediaItem.localConfiguration.subtitleConfigurations.isEmpty()) {
            setOsdSurfaceRequested(true);
        }
    }

    private boolean takeQueuedSubtitles() {
        if (!pendingQueuedSubtitles) return false;
        pendingQueuedSubtitles = false;
        return true;
    }

    public void cancelPendingSubtitleSelection() {
        pendingSubtitleGeneration++;
    }

    public boolean addSubtitle(@Nullable MediaItem.SubtitleConfiguration subtitle, @Nullable Consumer<Boolean> onCompleted) {
        if (!canAddSubtitle() || subtitle == null || subtitle.uri == null) return false;
        String path;
        try {
            path = playableUri(subtitle.uri);
        } catch (Throwable error) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv", "dynamic sub-add uri error msg=%s", error.getMessage());
            return false;
        }
        if (TextUtils.isEmpty(path)) return false;
        long generation = ++pendingSubtitleGeneration;
        String existingId = findLoadedExternalSubtitleId(path);
        if (!TextUtils.isEmpty(existingId)) {
            subtitleSources.remember(path, subtitle);
            safeSetPropertyBoolean("sub-visibility", true);
            setMpvTrack(C.TRACK_TYPE_TEXT, existingId);
            syncOsdSurfaceRequirementFromMpv();
            refreshTracks();
            invalidateState();
            SpiderDebug.log("mpv", "dynamic sub-select reused existing id=%s", existingId);
            deliverSubtitleAddition(generation, onCompleted, true);
            return true;
        }
        java.util.Set<String> beforeIds = collectSubtitleTrackIds();
        int result = runExternalSubAdd(path, subtitle, true);
        if (result < 0) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv", "dynamic sub-add failed err=%d", result);
            deliverSubtitleAddition(generation, onCompleted, false);
            return true;
        }
        subtitleSources.remember(path, subtitle);
        safeSetPropertyBoolean("sub-visibility", true);
        syncOsdSurfaceRequirementFromMpv();
        refreshTracks();
        String addedId = resolveAddedSubtitleTrackId(beforeIds);
        if (!TextUtils.isEmpty(addedId)) {
            rememberLoadedExternalSubtitle(path, addedId);
            setMpvTrack(C.TRACK_TYPE_TEXT, addedId);
            refreshTracks();
        } else {
            scheduleTrackRefresh("sub-add");
        }
        invalidateState();
        SpiderDebug.log("mpv", "dynamic sub-add ok id=%s", addedId);
        deliverSubtitleAddition(generation, onCompleted, true);
        return true;
    }

    public boolean canAddSubtitle() {
        return initialized && !released && fileLoaded
                && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING);
    }

    private void deliverSubtitleAddition(long generation, @Nullable Consumer<Boolean> onCompleted, boolean added) {
        if (onCompleted == null || released || generation != pendingSubtitleGeneration) return;
        onCompleted.accept(added);
    }

    private int runExternalSubAdd(String path, MediaItem.SubtitleConfiguration sub, boolean select) {
        String previousDemuxer = nativeStringProperty("demuxer", "");
        String previousLavfFormat = nativeStringProperty("demuxer-lavf-format", "");
        boolean resetDemuxer = !TextUtils.isEmpty(previousDemuxer) || currentLikelyHls || currentLikelyDash;
        boolean resetLavfFormat = !TextUtils.isEmpty(previousLavfFormat) || currentLikelyHls || currentLikelyDash;
        String fdFormat = path.startsWith("fd://")
                ? MpvSubtitleSourcePolicy.lavfFormat(sub == null || sub.uri == null ? null : sub.uri.toString(), sub == null ? null : sub.mimeType)
                : null;
        boolean configuredFdDemuxer = !TextUtils.isEmpty(fdFormat);
        if (resetDemuxer) safeSetPropertyString("demuxer", "");
        if (resetLavfFormat) safeSetPropertyString("demuxer-lavf-format", "");
        if (configuredFdDemuxer) configureSubtitleDemuxer(fdFormat);
        try {
            return mpvCommand(buildSubAddCommand(path, sub, select));
        } catch (Throwable error) {
            if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv", "sub-add error select=%s msg=%s", select, error.getMessage());
            return -1;
        } finally {
            if (configuredFdDemuxer) resetSubtitleDemuxer();
            if (resetLavfFormat) safeSetPropertyString("demuxer-lavf-format", previousLavfFormat);
            if (resetDemuxer) safeSetPropertyString("demuxer", previousDemuxer);
        }
    }

    private void restoreAdTracks() {
        AdTracks saved = adTracks;
        adTracks = null;
        Map<String, String> restoredIdsByKey = new java.util.LinkedHashMap<>();
        if (mediaItem != null && mediaItem.localConfiguration != null) {
            for (var sub : mediaItem.localConfiguration.subtitleConfigurations) {
                String key = subtitleIdentityKey(sub.uri);
                String id = findExternalSubtitleIdByIdentityKey(key);
                if (TextUtils.isEmpty(id)) id = findLoadedExternalSubtitleId(sub.uri.toString());
                if (!TextUtils.isEmpty(key) && !TextUtils.isEmpty(id)) restoredIdsByKey.put(key, id);
            }
        }
        // The ordinary FILE_LOADED path already restored the declared subtitles.
        for (var sub : saved.subtitles()) {
            if (mediaItem != null && mediaItem.localConfiguration != null
                    && mediaItem.localConfiguration.subtitleConfigurations.contains(sub)) continue;
            try {
                String path = playableUri(sub.uri);
                java.util.Set<String> beforeIds = collectSubtitleTrackIds();
                if (runExternalSubAdd(path, sub, false) >= 0) {
                    subtitleSources.remember(path, sub);
                    String addedId = resolveAddedSubtitleTrackId(beforeIds);
                    if (!TextUtils.isEmpty(addedId)) {
                        rememberLoadedExternalSubtitle(path, addedId);
                        String key = subtitleIdentityKey(sub.uri);
                        if (!TextUtils.isEmpty(key)) restoredIdsByKey.put(key, addedId);
                    }
                }
            } catch (IOException unavailable) {
                PlaybackTrace.log("mpv-adblock", playbackTraceId, "subtitle unavailable on reopen");
            }
        }
        if (!TextUtils.isEmpty(saved.audio())) safeSetPropertyString("aid", saved.audio());
        restoreAdSubtitleSelection("sid", saved.primary(), saved.primaryExternalKey(), restoredIdsByKey, false);
        restoreAdSubtitleSelection("secondary-sid", saved.secondary(), saved.secondaryExternalKey(), restoredIdsByKey, true);
        safeSetPropertyDouble("speed", playbackParameters.speed);
    }

    private void restoreAdSubtitleSelection(String property, @Nullable String rawChoice,
                                            @Nullable String externalKey, Map<String, String> restoredIdsByKey,
                                            boolean secondary) {
        if (!TextUtils.isEmpty(externalKey)) {
            String resolved = restoredIdsByKey.get(externalKey);
            if (TextUtils.isEmpty(resolved)) resolved = findExternalSubtitleIdByIdentityKey(externalKey);
            if (!TextUtils.isEmpty(resolved)) {
                safeSetPropertyString(property, resolved);
            } else if (secondary) {
                pendingAdSecondaryExternalKey = externalKey;
            } else {
                pendingAdPrimaryExternalKey = externalKey;
            }
            return;
        }
        if (!TextUtils.isEmpty(rawChoice)) safeSetPropertyString(property, rawChoice);
    }

    private void applyPendingAdExternalSubtitles() {
        if (pendingAdPrimaryExternalKey != null) {
            String id = findExternalSubtitleIdByIdentityKey(pendingAdPrimaryExternalKey);
            if (!TextUtils.isEmpty(id)) {
                pendingAdPrimaryExternalKey = null;
                safeSetPropertyString("sid", id);
            }
        }
        if (pendingAdSecondaryExternalKey != null) {
            String id = findExternalSubtitleIdByIdentityKey(pendingAdSecondaryExternalKey);
            if (!TextUtils.isEmpty(id)) {
                pendingAdSecondaryExternalKey = null;
                safeSetPropertyString("secondary-sid", id);
            }
        }
    }

    @Nullable
    private String externalSubtitleKeyForSelection(@Nullable String optionValue, String currentTrackProperty) {
        if ("no".equals(optionValue)) return null;
        String id = propertySnapshot.string(currentTrackProperty);
        if (TextUtils.isEmpty(id)) id = optionValue;
        if (TextUtils.isEmpty(id) || !TextUtils.isDigitsOnly(id)) return null;
        Integer count = propertySnapshot.integer("track-list/count");
        if (count == null || count <= 0) return null;
        for (int i = 0; i < count; i++) {
            String prefix = "track-list/" + i + "/";
            if (!id.equals(propertySnapshot.string(prefix + "id"))
                    || !"sub".equals(propertySnapshot.string(prefix + "type"))
                    || !Boolean.TRUE.equals(propertySnapshot.flag(prefix + "external"))) continue;
            String path = propertySnapshot.string(prefix + "external-filename");
            if (TextUtils.isEmpty(path)) return null;
            MediaItem.SubtitleConfiguration config = subtitleSources.configs.get(SubtitleSources.pathKey(path));
            return config != null ? subtitleIdentityKey(config.uri) : normalizeSubtitlePath(path);
        }
        return null;
    }

    @Nullable
    private String findExternalSubtitleIdByIdentityKey(String identityKey) {
        if (TextUtils.isEmpty(identityKey)) return null;
        Integer count = propertySnapshot.integer("track-list/count");
        if (count == null || count <= 0) return null;
        for (int i = 0; i < count; i++) {
            String prefix = "track-list/" + i + "/";
            if (!"sub".equals(propertySnapshot.string(prefix + "type"))
                    || !Boolean.TRUE.equals(propertySnapshot.flag(prefix + "external"))) continue;
            String path = propertySnapshot.string(prefix + "external-filename");
            if (TextUtils.isEmpty(path)) continue;
            MediaItem.SubtitleConfiguration config = subtitleSources.configs.get(SubtitleSources.pathKey(path));
            String candidateKey = config != null ? subtitleIdentityKey(config.uri) : normalizeSubtitlePath(path);
            if (identityKey.equals(candidateKey)) {
                String id = propertySnapshot.string(prefix + "id");
                if (!TextUtils.isEmpty(id)) return id;
            }
        }
        return null;
    }

    private static String subtitleIdentityKey(@Nullable Uri uri) {
        if (uri == null) return "";
        String text = uri.toString();
        return text.startsWith("content://") ? text : normalizeSubtitlePath(text);
    }

    private void addSubtitleConfigurations() {
        if (mediaItem == null || mediaItem.localConfiguration == null || mediaItem.localConfiguration.subtitleConfigurations.isEmpty()) return;
        List<MediaItem.SubtitleConfiguration> subs = mediaItem.localConfiguration.subtitleConfigurations;
        int forcedIndex = findFirstForcedSubtitleIndex(subs);
        String previousDemuxer = nativeStringProperty("demuxer", "");
        String previousLavfFormat = nativeStringProperty("demuxer-lavf-format", "");
        boolean resetDemuxer = !TextUtils.isEmpty(previousDemuxer) || currentLikelyHls || currentLikelyDash;
        boolean resetLavfFormat = !TextUtils.isEmpty(previousLavfFormat) || currentLikelyHls || currentLikelyDash;
        if (resetDemuxer) safeSetPropertyString("demuxer", "");
        if (resetLavfFormat) safeSetPropertyString("demuxer-lavf-format", "");
        int added = 0;
        boolean selectedForced = false;
        try {
            for (int i = 0; i < subs.size(); i++) {
                MediaItem.SubtitleConfiguration sub = subs.get(i);
                boolean select = forcedIndex >= 0 ? i == forcedIndex : (sub.selectionFlags & C.SELECTION_FLAG_DEFAULT) != 0;
                String fdFormat = null;
                try {
                    String path = playableUri(sub.uri);
                    if (path.startsWith("fd://")) {
                        fdFormat = MpvSubtitleSourcePolicy.lavfFormat(sub.uri == null ? null : sub.uri.toString(), sub.mimeType);
                        if (!TextUtils.isEmpty(fdFormat)) configureSubtitleDemuxer(fdFormat);
                    }
                    java.util.Set<String> beforeIds = collectSubtitleTrackIds();
                    int result = mpvCommand(buildSubAddCommand(path, sub, select));
                    if (result >= 0) {
                        subtitleSources.remember(path, sub);
                        added++;
                        if (select) selectedForced = true;
                        String addedId = resolveAddedSubtitleTrackId(beforeIds);
                        if (!TextUtils.isEmpty(addedId)) rememberLoadedExternalSubtitle(path, addedId);
                    } else if (SpiderDebug.isEnabled()) {
                        SpiderDebug.log("mpv", "sub-add failed index=%d select=%s err=%d", i, select, result);
                    }
                } catch (Throwable error) {
                    if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv", "sub-add error index=%d msg=%s", i, error.getMessage());
                } finally {
                    if (!TextUtils.isEmpty(fdFormat)) resetSubtitleDemuxer();
                }
            }
        } finally {
            if (resetLavfFormat) safeSetPropertyString("demuxer-lavf-format", previousLavfFormat);
            if (resetDemuxer) safeSetPropertyString("demuxer", previousDemuxer);
        }
        if (selectedForced) safeSetPropertyBoolean("sub-visibility", true);
        if (added > 0) {
            if (config != null && config.deferStartupTrackRefresh() && !playbackRestarted) scheduleTrackRefresh("sub-add");
            else refreshTracks();
        }
    }

    public SubtitleSelection getSubtitleSelection(String playbackId, long revision) {
        if (!fileLoaded || released || stopping) return new SubtitleSelection(this, playbackId, revision, null, null);
        return subtitleSources.selection(this, playbackId, revision, propertySnapshot);
    }

    public String getCurrentSubtitleText(boolean secondary) {
        if (released || stopping) return "";
        return secondary ? currentSecondarySubtitleText : currentPrimarySubtitleText;
    }

    public void observeSubtitleText(boolean secondary, @Nullable Consumer<String> listener) {
        if (secondary) {
            secondarySubtitleTextGeneration.incrementAndGet();
            secondarySubtitleTextListener = listener;
            if (listener == null) {
                currentSecondarySubtitleText = "";
                return;
            }
            if (initialized && !released && !secondarySubtitleTextObserved) {
                secondarySubtitleTextObserved = true;
                observe(SECONDARY_SUB_TEXT_PROPERTY, MPVLib.MpvFormat.MPV_FORMAT_STRING);
            }
        } else {
            primarySubtitleTextGeneration.incrementAndGet();
            primarySubtitleTextListener = listener;
            if (listener == null) {
                currentPrimarySubtitleText = "";
                return;
            }
            if (initialized && !released && !primarySubtitleTextObserved) {
                primarySubtitleTextObserved = true;
                observe(SUB_TEXT_PROPERTY, MPVLib.MpvFormat.MPV_FORMAT_STRING);
            }
        }
    }

    private void updateSubtitleText(boolean secondary, @Nullable String raw) {
        if (released || stopping) return;
        String text = raw == null ? "" : raw.trim();
        if (secondary) {
            if (text.equals(currentSecondarySubtitleText)) return;
            currentSecondarySubtitleText = text;
            Consumer<String> listener = secondarySubtitleTextListener;
            if (listener != null) listener.accept(text);
        } else {
            if (text.equals(currentPrimarySubtitleText)) return;
            currentPrimarySubtitleText = text;
            Consumer<String> listener = primarySubtitleTextListener;
            if (listener != null) listener.accept(text);
        }
    }

    private void clearSubtitleText() {
        primarySubtitleTextGeneration.incrementAndGet();
        secondarySubtitleTextGeneration.incrementAndGet();
        currentPrimarySubtitleText = "";
        currentSecondarySubtitleText = "";
        Consumer<String> primary = primarySubtitleTextListener;
        Consumer<String> secondary = secondarySubtitleTextListener;
        if (primary == null && secondary == null) return;
        postToMain(() -> {
            if (primary != null && primary == primarySubtitleTextListener) primary.accept("");
            if (secondary != null && secondary == secondarySubtitleTextListener) secondary.accept("");
        });
    }

    static final class SubtitleSources {
        private final Map<String, MediaItem.SubtitleConfiguration> configs = new LinkedHashMap<>();

        void remember(String path, MediaItem.SubtitleConfiguration config) {
            configs.put(pathKey(path), config);
        }

        void clear() {
            configs.clear();
        }

        SubtitleSelection selection(Object player, String playbackId, long revision, MpvPropertySnapshot snapshot) {
            String primary = selectedId(snapshot, "sid", "current-tracks/sub/id");
            String secondary = selectedId(snapshot, "secondary-sid", "current-tracks/sub2/id");
            if (primary != null && primary.equals(secondary)) {
                return new SubtitleSelection(player, playbackId, revision, null, null);
            }
            return new SubtitleSelection(player, playbackId, revision, source(snapshot, primary), source(snapshot, secondary));
        }

        @Nullable
        private static String selectedId(MpvPropertySnapshot snapshot, String option, String current) {
            String choice = snapshot.string(option);
            if ("no".equals(choice)) return null;
            String id = snapshot.string(current);
            if (TextUtils.isEmpty(id)) id = choice;
            return TextUtils.isEmpty(id) || !TextUtils.isDigitsOnly(id) ? null : id;
        }

        @Nullable
        private SubtitleSource source(MpvPropertySnapshot snapshot, @Nullable String id) {
            if (id == null) return null;
            String match = null;
            int count = snapshot.integer("track-list/count");
            for (int i = 0; i < count; i++) {
                String prefix = "track-list/" + i + "/";
                if (!id.equals(snapshot.string(prefix + "id")) || !"sub".equals(snapshot.string(prefix + "type"))) continue;
                if (match != null || !Boolean.TRUE.equals(snapshot.flag(prefix + "external"))) return null;
                match = prefix;
            }
            if (match == null) return null;
            String path = snapshot.string(match + "external-filename");
            if (path == null || path.trim().isEmpty()) return null;
            MediaItem.SubtitleConfiguration config = configs.get(pathKey(path));
            // A playable fd:// is only valid for libmpv; the reader needs the original content URI.
            if (config == null && path.startsWith("fd://")) return null;
            Uri uri = config == null ? Uri.parse(path) : config.uri;
            String mime = config == null ? null : config.mimeType;
            if (uri.toString().trim().isEmpty()) return null;
            if (mime == null || mime.trim().isEmpty() || MimeTypes.APPLICATION_MEDIA3_CUES.equals(mime)) {
                String codec = snapshot.string(match + "codec");
                if (TextUtils.isEmpty(codec)) return null;
                mime = subtitleMimeType(codec.toLowerCase(Locale.US));
                if (MimeTypes.APPLICATION_MEDIA3_CUES.equals(mime)) return null;
            }
            String label = config == null ? snapshot.string(match + "title") : config.label;
            return new SubtitleSource(uri, mime, label);
        }

        private static String pathKey(String path) {
            return path.startsWith("file://") ? Uri.parse(path).getPath() : path;
        }
    }

    static String normalizeSubtitlePath(@Nullable String path) {
        if (path == null) return "";
        String trimmed = path.trim();
        if (trimmed.startsWith("file://")) {
            String parsed = Uri.parse(trimmed).getPath();
            trimmed = !TextUtils.isEmpty(parsed) && trimmed.startsWith("file:///") ? parsed : trimmed.substring("file://".length());
        }
        if (trimmed == null || trimmed.isEmpty()) return "";
        try {
            File file = new File(trimmed);
            if (trimmed.startsWith("/") || file.isAbsolute()) return file.getCanonicalPath();
        } catch (IOException ignored) {
        }
        return trimmed;
    }

    private void rememberLoadedExternalSubtitle(String path, String trackId) {
        String key = normalizeSubtitlePath(path);
        if (!key.isEmpty() && !TextUtils.isEmpty(trackId)) loadedExternalSubtitleIds.put(key, trackId);
    }

    @Nullable
    private String findLoadedExternalSubtitleId(String path) {
        String key = normalizeSubtitlePath(path);
        if (key.isEmpty()) return null;
        String remembered = loadedExternalSubtitleIds.get(key);
        if (!TextUtils.isEmpty(remembered) && hasSubtitleTrackId(remembered)) return remembered;
        int count = Math.max(0, intProperty("track-list/count", 0));
        for (int i = 0; i < count; i++) {
            if (!"sub".equals(stringProperty("track-list/" + i + "/type", ""))) continue;
            if (!booleanProperty("track-list/" + i + "/external", false)) continue;
            String ext = normalizeSubtitlePath(stringProperty("track-list/" + i + "/external-filename", ""));
            if (key.equals(ext)) {
                String id = propertyStringOrInt("track-list/" + i + "/id");
                if (!TextUtils.isEmpty(id)) {
                    loadedExternalSubtitleIds.put(key, id);
                    return id;
                }
            }
        }
        return null;
    }

    private boolean hasSubtitleTrackId(String targetId) {
        if (TextUtils.isEmpty(targetId)) return false;
        if (collectSubtitleTrackIds().contains(targetId)) return true;
        for (Tracks.Group group : currentTracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                if (targetId.equals(group.getTrackFormat(i).id)) return true;
            }
        }
        return false;
    }

    private java.util.Set<String> collectSubtitleTrackIds() {
        java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        int count = Math.max(0, intProperty("track-list/count", 0));
        for (int i = 0; i < count; i++) {
            if (!"sub".equals(stringProperty("track-list/" + i + "/type", ""))) continue;
            String id = propertyStringOrInt("track-list/" + i + "/id");
            if (!TextUtils.isEmpty(id)) ids.add(id);
        }
        return ids;
    }

    @Nullable
    private String resolveAddedSubtitleTrackId(java.util.Set<String> beforeIds) {
        for (String id : collectSubtitleTrackIds()) {
            if (!beforeIds.contains(id)) return id;
        }
        String currentSub = propertyStringOrInt("current-tracks/sub/id");
        if (!TextUtils.isEmpty(currentSub) && !isDisabledTrackChoice(currentSub) && !beforeIds.contains(currentSub)) return currentSub;
        String sid = propertyStringOrInt("sid");
        return !TextUtils.isEmpty(sid) && !isDisabledTrackChoice(sid) && !"auto".equals(sid) && !beforeIds.contains(sid) ? sid : null;
    }

    static int findFirstForcedSubtitleIndex(List<MediaItem.SubtitleConfiguration> subs) {
        if (subs == null) return -1;
        for (int i = 0; i < subs.size(); i++) {
            MediaItem.SubtitleConfiguration sub = subs.get(i);
            if (sub != null && (sub.selectionFlags & C.SELECTION_FLAG_FORCED) != 0) return i;
        }
        return -1;
    }

    static String[] buildSubAddCommand(String playableUri, MediaItem.SubtitleConfiguration sub, boolean select) {
        String flag = select ? "select" : "auto";
        String title = sub == null || sub.label == null ? "" : sub.label;
        String lang = sub == null || sub.language == null ? "" : sub.language;
        if (!lang.isEmpty()) return new String[]{"sub-add", playableUri, flag, title, lang};
        if (!title.isEmpty()) return new String[]{"sub-add", playableUri, flag, title};
        return new String[]{"sub-add", playableUri, flag};
    }

    private void configureSubtitleDemuxer(String format) {
        MPVLib.command(new String[]{"set", "sub-demuxer", "lavf"});
        MPVLib.command(new String[]{"set", "demuxer-lavf-format", format});
    }

    private void resetSubtitleDemuxer() {
        try {
            MPVLib.command(new String[]{"set", "demuxer-lavf-format", ""});
        } finally {
            MPVLib.command(new String[]{"set", "sub-demuxer", ""});
        }
    }

    private void setVideoOutput(Object output) {
        clearSurfaceFrameRate();
        resetSurfaceFrameRateRequest();
        detachMpvSurface();
        detachSurfaceHolder();
        removeOsdSurfaceView();
        surfaceWidth = 0;
        surfaceHeight = 0;
        Log.d(SIZE_TAG, "mpv setVideoOutput output=" + surfaceOutputName(output));
        if (output instanceof SurfaceView view) {
            updateSurfaceSize(view);
            setSurfaceHolder(view.getHolder());
        } else if (output instanceof TextureView view && view.getSurfaceTexture() != null) {
            updateSurfaceSize(view);
            releaseOwnedSurface();
            surface = new Surface(view.getSurfaceTexture());
            ownsSurface = true;
        } else if (output instanceof SurfaceHolder holder) {
            setSurfaceHolder(holder);
        } else if (output instanceof Surface s) {
            releaseOwnedSurface();
            surface = s;
            ownsSurface = false;
        }
        reconcileOsdSurface();
        bindVideoOutput();
    }

    private void setSurfaceHolder(SurfaceHolder holder) {
        surfaceHolder = holder;
        updateSurfaceSize(holder);
        Log.d(SIZE_TAG, "mpv setSurfaceHolder frame=" + surfaceFrame(holder) + " cached=" + surfaceWidth + "x" + surfaceHeight);
        surfaceHolder.addCallback(surfaceCallback);
        surface = surfaceHolder.getSurface();
        ownsSurface = false;
    }

    private boolean requiresOsdSurface() {
        return "mediacodec_embed".equals(videoOutputVo()) || !TextUtils.isEmpty(currentIsoUri);
    }

    private void requestIsoOsdSurface() {
        if (!TextUtils.isEmpty(currentIsoUri)) setOsdSurfaceRequested(true);
    }

    public boolean isDiscMenuActive() {
        return discMenuActive;
    }

    public void addDiscMenuStateListener(Runnable listener) {
        if (!released && !discMenuStateListeners.contains(listener)) {
            discMenuStateListeners.add(listener);
        }
    }

    public void removeDiscMenuStateListener(Runnable listener) {
        discMenuStateListeners.remove(listener);
    }

    private void setDiscMenuActive(boolean active) {
        discMenuAvailable |= active;
        if (discMenuActive == active) return;
        discMenuActive = active;
        // Property events and UI registrations both run on the main thread.
        for (Runnable listener : List.copyOf(discMenuStateListeners)) listener.run();
    }

    public boolean isDiscMenuAvailable() {
        return initialized && discMenuAvailable && !TextUtils.isEmpty(currentIsoUri);
    }

    public boolean hasDiscNavigationTimeline() {
        return !MpvDiscMenuPolicy.hasSinglePlaybackTimeline(
                currentIsoUri, fileLoaded, discNavigationActive);
    }

    public boolean hasStartedDiscNavigation() {
        return discNavigationActive && fileLoaded && playbackRestarted;
    }

    public int getDiscRebufferCount() {
        return discRebufferTracker.count();
    }

    public long getDiscRebufferTotalMs(long nowMs) {
        return discRebufferTracker.totalMs(nowMs);
    }

    public boolean sendDiscNav(String action) {
        if (!initialized || TextUtils.isEmpty(action)) {
            if (BuildConfig.DEBUG) PlaybackTrace.log("mpv", playbackTraceId,
                    "disc-debug rejected action=%s initialized=%s", action, initialized);
            return false;
        }
        return sendDiscNavCommand(new String[]{"discnav", action});
    }

    private boolean sendDiscNavCommand(String[] command) {
        String action = command[1];
        long debugStarted = SystemClock.elapsedRealtime();
        long debugRequest = ++discDebugRequest;
        boolean debug = BuildConfig.DEBUG && (!action.equals("mouse-move")
                || debugStarted - discDebugLastHoverMs >= 250);
        if (debug) {
            if (action.equals("mouse-move")) discDebugLastHoverMs = debugStarted;
            PlaybackTrace.log("mpv", playbackTraceId,
                    "disc-debug request=%d phase=begin t_ms=%d command=%s initialized=%s "
                            + "active=%s available=%s navigation=%s loaded=%s restarted=%s "
                            + "positionMs=%d durationMs=%d video=%dx%d surface=%s attached=%s",
                    debugRequest, debugStarted, String.join(" ", command), initialized,
                    discMenuActive, discMenuAvailable, discNavigationActive, fileLoaded,
                    playbackRestarted, cachedPositionMs, cachedDurationMs,
                    videoSize.width, videoSize.height, surface != null && surface.isValid(), surfaceAttached);
        }
        if (!action.equals("mouse-move") && !action.equals("up") && !action.equals("down")
                && !action.equals("left") && !action.equals("right")) {
            long now = SystemClock.elapsedRealtime();
            discRebufferTracker.interrupt(now);
            discInputQuietUntilMs = now + 1000;
        }
        try {
            int result = mpvCommand(command);
            Log.d(TAG, "disc navigation action=" + action + " result=" + result);
            PlaybackTrace.log("mpv", playbackTraceId, "disc navigation action=%s result=%d",
                    action, result);
            if (debug) {
                PlaybackTrace.log("mpv", playbackTraceId,
                        "disc-debug request=%d phase=returned result=%d elapsedMs=%d active=%s",
                        debugRequest, result, SystemClock.elapsedRealtime() - debugStarted, discMenuActive);
                if (!action.equals("mouse-move")) {
                    String debugTrace = playbackTraceId;
                    mainHandler.postDelayed(() -> {
                        if (released || !debugTrace.equals(playbackTraceId)) return;
                        PlaybackTrace.log("mpv", debugTrace,
                                "disc-debug request=%d phase=settled elapsedMs=%d active=%s "
                                        + "available=%s positionMs=%d loaded=%s restarted=%s",
                                debugRequest, SystemClock.elapsedRealtime() - debugStarted,
                                discMenuActive, discMenuAvailable, cachedPositionMs, fileLoaded, playbackRestarted);
                    }, 1000);
                }
            }
            return result >= MPVLib.MpvError.MPV_ERROR_SUCCESS;
        } catch (Throwable error) {
            if (debug) PlaybackTrace.log("mpv", playbackTraceId,
                    "disc-debug request=%d phase=exception type=%s elapsedMs=%d",
                    debugRequest, error.getClass().getSimpleName(), SystemClock.elapsedRealtime() - debugStarted);
            return false;
        }
    }

    public boolean sendDiscNavPointer(int pointerX, int pointerY, boolean activate) {
        if (!initialized || !discMenuActive) {
            if (BuildConfig.DEBUG && activate) PlaybackTrace.log("mpv", playbackTraceId,
                    "disc-debug pointer-rejected x=%d y=%d initialized=%s active=%s",
                    pointerX, pointerY, initialized, discMenuActive);
            return false;
        }
        return sendDiscNavCommand(MpvDiscMenuPolicy.pointerCommand(pointerX, pointerY, activate));
    }

    private String videoOutputVo() {
        return TextUtils.isEmpty(effectiveVo) ? config.vo() : effectiveVo;
    }

    private String activeVideoOutputVo() {
        if (androidFelActive) return "gpu-next";
        return observedCurrentVo && !TextUtils.isEmpty(cachedCurrentVo)
                ? cachedCurrentVo : videoOutputVo();
    }

    private void createOsdSurfaceView() {
        if (!requiresOsdSurface() || osdSurfaceView != null
                || !(videoOutput instanceof SurfaceView videoView)) return;
        if (!(videoView.getParent() instanceof ViewGroup parent)) {
            Log.e(TAG, "Unable to create direct-output OSD surface without a ViewGroup parent");
            return;
        }

        SurfaceView overlay = new SurfaceView(videoView.getContext());
        overlay.setZOrderMediaOverlay(true);
        overlay.setClickable(false);
        overlay.setFocusable(false);
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        overlay.getHolder().setFormat(PixelFormat.TRANSLUCENT);
        overlay.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        int videoIndex = parent.indexOfChild(videoView);
        int overlayIndex = videoIndex < 0 ? parent.getChildCount() : Math.min(parent.getChildCount(), videoIndex + 1);
        osdSurfaceView = overlay;
        osdSurfaceHolder = overlay.getHolder();
        osdSurfaceHolder.addCallback(osdSurfaceCallback);
        parent.addView(overlay, overlayIndex);
        osdSurface = osdSurfaceHolder.getSurface();
        SpiderDebug.log("mpv", "created transparent OSD SurfaceView parent=%s index=%d", parent.getClass().getSimpleName(), overlayIndex);
    }

    private void removeOsdSurfaceView() {
        if (osdSurfaceHolder != null) {
            try {
                osdSurfaceHolder.removeCallback(osdSurfaceCallback);
            } catch (Throwable ignored) {
            }
        }
        if (osdSurfaceView != null && osdSurfaceView.getParent() instanceof ViewGroup parent) {
            try {
                parent.removeView(osdSurfaceView);
            } catch (Throwable ignored) {
            }
        }
        osdSurfaceHolder = null;
        osdSurfaceView = null;
        osdSurface = null;
        osdSurfaceWidth = 0;
        osdSurfaceHeight = 0;
        appliedAndroidOsdSurfaceSize = null;
    }

    private void syncOsdSurfaceRequirementFromMpv() {
        if (!initialized) return;
        boolean subtitlesVisible = booleanProperty("sub-visibility", true);
        String primarySelection = propertyStringOrInt("sid");
        String secondarySelection = propertyStringOrInt("secondary-sid");
        if (!MpvOsdSurfacePolicy.needsCurrentTrackQuery(
                subtitlesVisible, primarySelection, secondarySelection)) {
            setOsdSurfaceRequested(false);
            return;
        }
        String primaryCurrent = isDisabledTrackChoice(primarySelection)
                ? "" : currentTrackId(C.TRACK_TYPE_TEXT);
        String secondaryCurrent = isDisabledTrackChoice(secondarySelection)
                ? "" : propertyStringOrInt("current-tracks/sub2/id");
        boolean requested = requiresOsdSurface()
                && MpvOsdSurfacePolicy.requiresSurface(
                subtitlesVisible, primaryCurrent, primarySelection,
                secondaryCurrent, secondarySelection);
        setOsdSurfaceRequested(requested);
    }

    private void setOsdSurfaceRequested(boolean requested) {
        if (requested) osdSurfaceUsedForCurrentMedia = true;
        requested = MpvOsdSurfacePolicy.shouldKeepSurface(
                requested, osdSurfaceUsedForCurrentMedia);
        requested = requested && requiresOsdSurface();
        if (osdSurfaceRequested != requested) {
            osdSurfaceRequested = requested;
            String primary = initialized ? propertyStringOrInt("sid") : "pending";
            String secondary = initialized ? propertyStringOrInt("secondary-sid") : "pending";
            SpiderDebug.log("mpv", "OSD surface requested=%s sid=%s secondarySid=%s visible=%s",
                    requested, primary, secondary,
                    initialized && booleanProperty("sub-visibility", true));
        }
        reconcileOsdSurface();
    }

    private void reconcileOsdSurface() {
        if (osdSurfaceRequested) createOsdSurfaceView();
        if (!initialized || !surfaceTeardownPolicy.shouldBindSurface()) return;
        if (pendingOsdSurfaceRequestId != 0) return;

        Surface target = osdSurface;
        boolean targetValid = target != null && target.isValid();
        if (osdSurfaceRequested) {
            if (!surfaceAttached) return;
            if (!targetValid) {
                if (osdSurfaceAttached) enqueueOsdSurfaceUpdate(false, null);
                return;
            }
            if (osdSurfaceAttached && attachedOsdSurface == target) return;
            if (osdSurfaceAttached) {
                enqueueOsdSurfaceUpdate(false, null);
            } else {
                enqueueOsdSurfaceUpdate(true, target);
            }
            return;
        }

        if (osdSurfaceAttached) {
            enqueueOsdSurfaceUpdate(false, null);
        } else {
            removeOsdSurfaceView();
        }
    }

    private void enqueueOsdSurfaceUpdate(boolean attach, @Nullable Surface target) {
        if (pendingOsdSurfaceRequestId != 0) return;
        if (attach && (target == null || !target.isValid())) return;
        long requestId = NATIVE_REQUEST_IDS.getAndIncrement();
        pendingOsdSurfaceRequestId = requestId;
        pendingOsdSurfaceAttach = attach;
        pendingOsdSurface = target;
        try {
            int result = mpvEnqueueOsdSurface(requestId, attach ? target : null);
            if (result < MPVLib.MpvError.MPV_ERROR_SUCCESS) {
                pendingOsdSurfaceRequestId = 0;
                pendingOsdSurfaceAttach = false;
                pendingOsdSurface = null;
                SpiderDebug.log("mpv", "OSD surface queue failed attach=%s error=%d", attach, result);
                return;
            }
            SpiderDebug.log("mpv", "OSD surface update queued request=%d attach=%s surface=%s",
                    requestId, attach, target);
        } catch (Throwable e) {
            pendingOsdSurfaceRequestId = 0;
            pendingOsdSurfaceAttach = false;
            pendingOsdSurface = null;
            SpiderDebug.log("mpv", "OSD surface queue failed attach=%s error=%s", attach, e.getMessage());
        }
    }

    private void handleOsdSurfaceReply(long requestId, int error) {
        if (requestId != pendingOsdSurfaceRequestId) return;
        boolean attach = pendingOsdSurfaceAttach;
        Surface requestedSurface = pendingOsdSurface;
        pendingOsdSurfaceRequestId = 0;
        pendingOsdSurfaceAttach = false;
        pendingOsdSurface = null;
        if (error >= MPVLib.MpvError.MPV_ERROR_SUCCESS) {
            osdSurfaceAttached = attach;
            attachedOsdSurface = attach ? requestedSurface : null;
            SpiderDebug.log("mpv", "OSD surface update applied request=%d attach=%s surface=%s",
                    requestId, attach, requestedSurface);
        } else {
            String message = "OSD surface update failed request=" + requestId + " attach=" + attach + " error=" + error;
            Log.e(TAG, message);
            rememberLog(message);
            markFailureSignal(message);
        }
        reconcileOsdSurface();
        if (error >= MPVLib.MpvError.MPV_ERROR_SUCCESS) {
            resumePendingSurfaceLoad();
        }
    }

    private void bindVideoOutput() {
        if (!initialized || !surfaceTeardownPolicy.shouldBindSurface()
                || surface == null || !surface.isValid()) return;
        try {
            boolean sameVideoSurface = surfaceAttached && attachedSurface == surface;
            String targetVo = videoOutputVo();
            if (sameVideoSurface) {
                // Re-read holder size on fast-path resize — surfaceChanged may not fire after fullscreen exit.
                if (surfaceHolder != null) updateSurfaceSize(surfaceHolder);
                applyAndroidSurfaceSize();
                applyAndroidOsdSurfaceSize();
                applySurfaceFrameRate();
                if (!TextUtils.equals(attachedVo, targetVo)) {
                    if (enqueueMpvCommand("set", "vo", targetVo)) attachedVo = targetVo;
                }
                Log.d(SIZE_TAG, "mpv resize attached surface cached=" + surfaceWidth + "x" + surfaceHeight + " vo=" + targetVo);
                SpiderDebug.log("mpv", "surface resized surface=%s size=%dx%d vo=%s", surface, surfaceWidth, surfaceHeight, targetVo);
                reconcileOsdSurface();
                resumePendingSurfaceLoad();
                return;
            }
            if (surfaceAttached || osdSurfaceAttached) detachMpvSurface();
            mpvAttachSurface(surface);
            surfaceAttached = true;
            attachedSurface = surface;
            applyAndroidSurfaceSize();
            applyAndroidOsdSurfaceSize();
            applySurfaceFrameRate();
            // Opening force-window while idle creates a disposable 960x540 VO
            // before the real MediaCodec format is known, causing an extra reconfig.
            if (enqueueMpvCommand("set", "vo", targetVo)) attachedVo = targetVo;
            Log.d(SIZE_TAG, "mpv bind surface valid=" + surface.isValid() + " cached=" + surfaceWidth + "x" + surfaceHeight + " vo=" + targetVo);
            SpiderDebug.log("mpv", "surface attached video=%s osd=%s size=%dx%d vo=%s", surface, osdSurface, surfaceWidth, surfaceHeight, targetVo);
            reconcileOsdSurface();
            resumePendingSurfaceLoad();
        } catch (Throwable e) {
            fail(mpvError(ERROR_VIDEO_OUTPUT_FAILED, e.getMessage(), e), PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED);
        }
    }

    private void clearVideoOutput() {
        clearSurfaceFrameRate();
        resetSurfaceFrameRateRequest();
        detachSurfaceHolder();
        detachMpvSurface();
        removeOsdSurfaceView();
        releaseOwnedSurface();
        surface = null;
        surfaceWidth = 0;
        surfaceHeight = 0;
        osdSurfaceWidth = 0;
        osdSurfaceHeight = 0;
        resetAppliedSurfaceSizes();
    }

    private void detachMpvSurface() {
        detachMpvSurface(true);
    }

    private void detachMpvSurface(boolean resetVideoOutput) {
        if (!initialized) return;
        if (!surfaceAttached && !osdSurfaceAttached
                && pendingOsdSurfaceRequestId == 0) return;
        if (!surfaceTeardownPolicy.shouldDetachSurface()) {
            clearMpvSurfaceAttachmentState();
            return;
        }
        try {
            boolean detachDirectVideoFirst = surfaceAttached
                    && "mediacodec_embed".equals(activeVideoOutputVo());
            // Clearing wid first lets direct output tear down MediaCodec before
            // Android releases the Surface. Resetting vo first can reconfigure
            // the decoder against an already released Surface.
            if (detachDirectVideoFirst) mpvDetachSurface();
            if (resetVideoOutput) {
                enqueueMpvCommand("set", "vo", "null");
                enqueueMpvCommand("set", "force-window", "no");
            }
            if (osdSurfaceAttached || pendingOsdSurfaceRequestId != 0) {
                mpvDetachOsdSurface();
            }
            if (surfaceAttached && !detachDirectVideoFirst) mpvDetachSurface();
        } catch (Throwable ignored) {
        }
        clearMpvSurfaceAttachmentState();
    }

    private void clearMpvSurfaceAttachmentState() {
        surfaceAttached = false;
        osdSurfaceAttached = false;
        pendingOsdSurfaceRequestId = 0;
        pendingOsdSurfaceAttach = false;
        pendingOsdSurface = null;
        attachedSurface = null;
        attachedOsdSurface = null;
        attachedVo = null;
    }

    private void detachSurfaceHolder() {
        if (surfaceHolder == null) return;
        try {
            surfaceHolder.removeCallback(surfaceCallback);
        } catch (Throwable ignored) {
        }
        surfaceHolder = null;
    }

    private void updateSurfaceSize(View view) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) return;
        surfaceWidth = view.getWidth();
        surfaceHeight = view.getHeight();
        Log.d(SIZE_TAG, "mpv updateSurfaceSize view=" + surfaceOutputName(view) + " size=" + surfaceWidth + "x" + surfaceHeight);
    }

    private void updateSurfaceSize(SurfaceHolder holder) {
        if (holder == null) return;
        Rect frame = holder.getSurfaceFrame();
        if (frame == null || frame.width() <= 0 || frame.height() <= 0) return;
        surfaceWidth = frame.width();
        surfaceHeight = frame.height();
        Log.d(SIZE_TAG, "mpv updateSurfaceSize holder frame=" + frame.width() + "x" + frame.height());
    }

    private void updateSurfaceSize(int width, int height) {
        if (width <= 0 || height <= 0) return;
        surfaceWidth = width;
        surfaceHeight = height;
        Log.d(SIZE_TAG, "mpv updateSurfaceSize changed=" + surfaceWidth + "x" + surfaceHeight);
    }

    private void updateOsdSurfaceSize(SurfaceHolder holder) {
        if (holder == null) return;
        Rect frame = holder.getSurfaceFrame();
        if (frame == null) return;
        updateOsdSurfaceSize(frame.width(), frame.height());
    }

    private void updateOsdSurfaceSize(int width, int height) {
        if (width <= 0 || height <= 0) return;
        osdSurfaceWidth = width;
        osdSurfaceHeight = height;
        Log.d(SIZE_TAG, "mpv updateOsdSurfaceSize changed="
                + osdSurfaceWidth + "x" + osdSurfaceHeight);
    }

    private void applyAndroidSurfaceSize() {
        String targetVo = videoOutputVo();
        if (!MpvSurfaceSizePolicy.usesAndroidSurfaceSize(targetVo)) return;
        String value = MpvSurfaceSizePolicy.sizeValue(surfaceWidth, surfaceHeight);
        if (value == null || TextUtils.equals(appliedAndroidSurfaceSize, value)) return;
        if (!enqueueMpvCommand("set", "android-surface-size", value)) return;
        appliedAndroidSurfaceSize = value;
        Log.d(SIZE_TAG, "mpv android-surface-size queued=" + value + " vo=" + targetVo);
    }

    private void applyAndroidOsdSurfaceSize() {
        boolean validSurface = osdSurface != null && osdSurface.isValid();
        if (!MpvSurfaceSizePolicy.shouldApplyOsdSize(
                osdSurfaceRequested, validSurface, osdSurfaceWidth, osdSurfaceHeight)) return;
        String value = MpvSurfaceSizePolicy.sizeValue(osdSurfaceWidth, osdSurfaceHeight);
        if (TextUtils.equals(appliedAndroidOsdSurfaceSize, value)) return;
        if (!enqueueMpvCommand("set", "android-osd-surface-size", value)) return;
        appliedAndroidOsdSurfaceSize = value;
        Log.d(SIZE_TAG, "mpv android-osd-surface-size queued=" + value);
    }

    private void resetAppliedSurfaceSizes() {
        appliedAndroidSurfaceSize = null;
        appliedAndroidOsdSurfaceSize = null;
    }

    private void applySurfaceFrameRate() {
        Surface target = surface;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || target == null || !target.isValid()) return;
        float rate = MpvPerformanceSetting.getFrameRateMode() == MpvPerformanceSetting.FRAME_RATE_SEAMLESS ? cachedContentFrameRate : 0f;
        if (rate < 0) rate = 0f;
        int compatibility = rate > 0f ? Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE : Surface.FRAME_RATE_COMPATIBILITY_DEFAULT;
        requestSurfaceFrameRate(target, rate, compatibility, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
    }

    private void requestSurfaceFrameRate(Surface target, float rate, int compatibility, int strategy) {
        if (target == lastFrameRateSurface
                && Math.abs(rate - lastRequestedFrameRate) <= FRAME_RATE_REQUEST_EPSILON
                && compatibility == lastFrameRateCompatibility
                && strategy == lastFrameRateStrategy) return;
        try {
            target.setFrameRate(rate, compatibility, strategy);
            lastFrameRateSurface = target;
            lastRequestedFrameRate = rate;
            lastFrameRateCompatibility = compatibility;
            lastFrameRateStrategy = strategy;
            SpiderDebug.log("mpv", "surface frame rate request=%.3f mode=%s", rate, MpvPerformanceSetting.getFrameRateText());
        } catch (Throwable e) {
            SpiderDebug.log("mpv", "surface frame rate request failed rate=%.3f error=%s", rate, e.getMessage());
        }
    }

    private void clearSurfaceFrameRate() {
        Surface target = surface;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && target != null && target.isValid() && target == lastFrameRateSurface) {
            requestSurfaceFrameRate(target, 0f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
        }
    }

    private void resetSurfaceFrameRateRequest() {
        lastFrameRateSurface = null;
        lastRequestedFrameRate = Float.NaN;
        lastFrameRateCompatibility = -1;
        lastFrameRateStrategy = -1;
    }

    private String surfaceOutputName(Object output) {
        if (output == null) return "null";
        return output.getClass().getSimpleName();
    }

    private String surfaceFrame(SurfaceHolder holder) {
        if (holder == null || holder.getSurfaceFrame() == null) return "null";
        Rect frame = holder.getSurfaceFrame();
        return frame.width() + "x" + frame.height();
    }

    private void releaseOwnedSurface() {
        if (ownsSurface && surface != null) surface.release();
        ownsSurface = false;
    }

    private final SurfaceHolder.Callback surfaceCallback = new SurfaceHolder.Callback() {

        @Override
        public void surfaceCreated(SurfaceHolder holder) {
            surface = holder.getSurface();
            updateSurfaceSize(holder);
            Log.d(SIZE_TAG, "mpv surfaceCreated frame=" + surfaceFrame(holder) + " valid=" + (surface != null && surface.isValid()));
            bindVideoOutput();
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            surface = holder.getSurface();
            updateSurfaceSize(width, height);
            Log.d(SIZE_TAG, "mpv surfaceChanged format=" + format + " size=" + width + "x" + height + " frame=" + surfaceFrame(holder));
            bindVideoOutput();
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
            Log.d(SIZE_TAG, "mpv surfaceDestroyed frame=" + surfaceFrame(holder));
            clearSurfaceFrameRate();
            resetSurfaceFrameRateRequest();
            surface = null;
            // Android normally destroys the OSD Surface first. Direct MediaCodec
            // output detaches video first without resetting VO to avoid reopening
            // the decoder on a released Surface; gpu-next resets VO before rebind.
            detachMpvSurface(surfaceTeardownPolicy.shouldResetVideoOutputOnSurfaceLoss(activeVideoOutputVo()));
            resumePendingSurfaceLoad();
        }
    };

    private final SurfaceHolder.Callback osdSurfaceCallback = new SurfaceHolder.Callback() {

        @Override
        public void surfaceCreated(SurfaceHolder holder) {
            osdSurface = holder.getSurface();
            updateOsdSurfaceSize(holder);
            Log.d(SIZE_TAG, "mpv OSD surfaceCreated frame=" + surfaceFrame(holder)
                    + " valid=" + (osdSurface != null && osdSurface.isValid()));
            applyAndroidOsdSurfaceSize();
            reconcileOsdSurface();
        }

        @Override
        public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            osdSurface = holder.getSurface();
            updateOsdSurfaceSize(width, height);
            applyAndroidOsdSurfaceSize();
            Log.d(SIZE_TAG, "mpv OSD surfaceChanged format=" + format + " size=" + width + "x" + height);
            reconcileOsdSurface();
        }

        @Override
        public void surfaceDestroyed(SurfaceHolder holder) {
            Log.d(SIZE_TAG, "mpv OSD surfaceDestroyed frame=" + surfaceFrame(holder));
            osdSurface = null;
            osdSurfaceWidth = 0;
            osdSurfaceHeight = 0;
            appliedAndroidOsdSurfaceSize = null;
            if (MpvOsdSurfacePolicy.shouldDeferDestroyedSurfaceDetach(
                    osdSurfaceRequested, surfaceAttached)) {
                SpiderDebug.log("mpv", "defer OSD detach until video Surface loss");
                return;
            }
            reconcileOsdSurface();
        }
    };

    private void stopInternal(boolean resetState) {
        deferredVideoDecoderFailure = null;
        initialVideoRecoverySeek = false;
        cancelProtectedVod();
        clearAdRecovery();
        clearVodQueueEventFence();
        restoreHlsAdBoundary();
        hlsAdBoundary.clear();
        hlsAdBoundary.resetFileOptions();
        hlsAdBoundaryUnavailable = false;
        hlsAdClipStillActive = false;
        pendingSurfaceLoadGeneration = C.INDEX_UNSET;
        initialTrackSelectionGateActive = false;
        mainHandler.removeCallbacks(initialTrackSelectionGateTimeoutRunnable);
        restorePreloadCacheOverlay();
        clearCoalescedPropertyEvents();
        cancelScheduledTrackRefresh();
        cancelScheduledChapterRefresh();
        mainHandler.removeCallbacks(mediaReplacementStopTimeoutRunnable);
        mediaReplacementCoordinator.cancelDeferredPrepare();
        stopMpv(true);
        clearSurfaceFrameRate();
        closeContentFds();
        endSeekBuffering("stop");
        loading = false;
        fileLoaded = false;
        hlsAdSkipState.clear();
        fileLoadedAtElapsedRealtimeMs = 0;
        loadStarted = false;
        playbackRestarted = false;
        loadStartRetryCount = 0;
        eofReached = false;
        preferAacApplied = false;
        directAudioApplied = false;
        audioTrackManuallySelected = false;
        cachedPositionMs = 0;
        cachedDurationMs = C.TIME_UNSET;
        resetVideoMetadataCache();
        resetCacheState();
        propertyCache.clear();
        currentTracks = Tracks.EMPTY;
        selectedVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
        availableVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
        resetAudioPlaybackDiagnostics();
        cachedSelectedHlsBitrate = 0;
        currentChapters = List.of();
        videoSize = VideoSize.UNKNOWN;
        playerError = null;
        initialSeekPositionMs = C.TIME_UNSET;
        loadStartPositionMs = C.TIME_UNSET;
        seekPositionState.clear();
        idleActive = false;
        currentPlayableUri = null;
        resourceClassification = null;
        closeIsoSession();
        currentLikelyHls = false;
        currentLikelyDash = false;
        currentChapter = C.INDEX_UNSET;
        resetFailureSignals();
        hlsProxy.clear();
        clearSubtitleText();
        mainHandler.removeCallbacks(endFileValidationRunnable);
        mainHandler.removeCallbacks(loadStartRetryRunnable);
        if (resetState) playbackState = Player.STATE_IDLE;
        stopStateRefresh();
        invalidateState();
    }

    private void stopMpv(boolean markStopping) {
        if (!initialized) return;
        boolean previousStopping = stopping;
        if (markStopping) stopping = true;
        if (!enqueueMpvCommand("stop")) {
            stopping = previousStopping;
        }
    }

    private void resumeMediaReplacementAfterStopTimeout() {
        if (released || mediaItem == null || !mediaReplacementCoordinator.resumeAfterTimeout()) return;
        stopping = false;
        SpiderDebug.log("mpv", "media replace resume generation=%d reason=stop-timeout player=%s", mediaReplacementCoordinator.generation(), identity(this));
        openCurrent(mediaReplacementCoordinator.generation());
    }

    private void resumeMediaReplacement(String reason) {
        mainHandler.removeCallbacks(mediaReplacementStopTimeoutRunnable);
        long generation = mediaReplacementCoordinator.generation();
        SpiderDebug.log("mpv", "media replace resume generation=%d reason=%s player=%s", generation, reason, identity(this));
        mainHandler.post(() -> openCurrent(generation));
    }

    private void releaseNativeContext(String reason) {
        synchronized (NATIVE_CONTEXT_LOCK) {
            releaseNativeContextLocked(reason);
        }
    }

    private void releaseNativeContextLocked(String reason) {
        if (!initialized) return;
        boolean ownsNativeContext = nativeContextOwner == this;
        try {
            if (ownsNativeContext && (surfaceAttached || osdSurfaceAttached)) detachMpvSurface();
        } catch (Throwable ignored) {
        }
        try {
            MPVLib.removeObserver(this);
            MPVLib.removeLogObserver(this);
            if (ownsNativeContext) mpvDestroyCreatedContext();
        } catch (Throwable ignored) {
        } finally {
            if (ownsNativeContext) nativeContextOwner = null;
            mainHandler.removeCallbacks(mediaReplacementStopTimeoutRunnable);
            mediaReplacementCoordinator.reset();
            initialized = false;
            observedPropertyNames.clear();
            propertyCache.clear();
            primarySubtitleTextObserved = false;
            secondarySubtitleTextObserved = false;
            setCustomButtonStates("");
            autoHlsBitrateState.onNativeContextReleased();
            surfaceAttached = false;
            osdSurfaceAttached = false;
            attachedSurface = null;
            attachedOsdSurface = null;
            attachedVo = null;
            effectiveVo = null;
            osdSurfaceWidth = 0;
            osdSurfaceHeight = 0;
            resetAppliedSurfaceSizes();
            stopping = false;
            loadStarted = false;
            loadStartRetryCount = 0;
        }
        SpiderDebug.log("mpv", "context released reason=%s owner=%s player=%s", reason, ownsNativeContext, identity(this));
    }

    private static String identity(MpvPlayer player) {
        return Integer.toHexString(System.identityHashCode(player));
    }

    private boolean seekMpv(long positionMs) {
        pendingVodAdSeek = null;
        try {
            return mpvCommand(new String[]{"seek", String.format(Locale.US, "%.3f", positionMs / SECONDS_TO_MS), "absolute+exact"})
                    >= MPVLib.MpvError.MPV_ERROR_SUCCESS;
        } catch (Throwable e) {
            fail(e, PlaybackException.ERROR_CODE_UNSPECIFIED);
            return false;
        }
    }

    /**
     * Opens the buffering window that spans a seek.
     *
     * <p>The window closes on an mpv-side signal: the MPV_EVENT_PLAYBACK_RESTART event or the
     * {@code paused-for-cache} observer reaching READY. If a seek is swallowed natively neither
     * arrives, so the window also carries a deadline — one that closes the window but only
     * overrides the state once it has confirmed mpv is not still waiting on its cache, since a
     * genuine stall must keep reporting BUFFERING. The latch in {@link MpvSeekPositionState}
     * cannot serve as that guard: it only clamps the reported position, never the state.
     */
    private void beginSeekBuffering(String source) {
        seekBufferingActive = true;
        loading = true;
        mainHandler.removeCallbacks(seekBufferingTimeoutRunnable);
        mainHandler.postDelayed(seekBufferingTimeoutRunnable, SEEK_BUFFERING_TIMEOUT_MS);
        startStateRefresh();
        if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "seek-buffering action=enter source=%s targetMs=%d", source, cachedPositionMs);
    }

    private void endSeekBuffering(String reason) {
        if (!seekBufferingActive) return;
        seekBufferingActive = false;
        mainHandler.removeCallbacks(seekBufferingTimeoutRunnable);
        if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "seek-buffering action=exit reason=%s positionMs=%d", reason, cachedPositionMs);
    }

    private void timeOutSeekBuffering() {
        if (released || !seekBufferingActive) return;
        endSeekBuffering("timeout");
        if (stopping || playbackState != Player.STATE_BUFFERING || !fileLoaded || recoveringAd()) return;
        // Neither exit signal arrived, so decide from mpv rather than from the clock. Ask for
        // paused-for-cache directly: the observed copy cannot be trusted here, since the very
        // situation this covers is a seek whose observer callbacks never came. This is a rare
        // fallback path, so one synchronous read is affordable.
        //
        // Still waiting on the cache means the BUFFERING is honest. Publishing READY would hide
        // the progress indicator over a frozen frame — the exact bug the seek window fixes, just
        // 15 s later — and would also cancel the stall watchdog, since checkBufferingStall()
        // disarms on READY. Leave the state alone and let that watchdog own the stall.
        boolean pausedForCache = nativeBooleanProperty("paused-for-cache", true);
        if (pausedForCache) {
            PlaybackTrace.log("mpv", playbackTraceId, "seek-buffering action=hold reason=paused-for-cache positionMs=%d", cachedPositionMs);
            return;
        }
        playbackState = Player.STATE_READY;
        loading = false;
        PlaybackTrace.log("mpv", playbackTraceId, "seek-buffering action=release reason=timeout positionMs=%d", cachedPositionMs);
        invalidateState();
        startStateRefresh();
    }

    private String loadStartOptions() {
        String startOption = "";
        if (!MpvDiscMenuPolicy.usesRawIso(currentIsoUri)
                && initialSeekPositionMs != C.TIME_UNSET && initialSeekPositionMs > 0) {
            loadStartPositionMs = initialSeekPositionMs;
            startOption = "start=" + String.format(Locale.US, "%.3f",
                    initialSeekPositionMs / SECONDS_TO_MS);
        }
        for (var entry : activeLoadDecoderOptions.entrySet()) {
            startOption = appendLoadOption(startOption, encodeLoadOption(entry.getKey(), entry.getValue()));
        }
        return startOption;
    }

    private int loadHlsAtCurrentUri() {
        loadStartPositionMs = initialSeekPositionMs;
        return sendHlsLoad(loadStartOptions());
    }

    private int sendHlsLoad(String startOption) {
        return mpvCommand(new String[]{"loadfile", currentPlayableUri, "replace", "-1",
                appendLoadOption(HLS_LOAD_OPTIONS, startOption)});
    }

    private void loadCurrentUri() {
        if (currentIsoUri != null && shouldCollectDebugDetails()) {
            PlaybackTrace.log("mpv", playbackTraceId,
                    "ISO routing raw=%s disc-menu=%s access-references=%s",
                    MpvDiscMenuPolicy.usesRawIso(currentIsoUri),
                    stringProperty("disc-menu", "unavailable"),
                    stringProperty("access-references", "unavailable"));
        }
        String startOption = loadStartOptions();
        if (currentLikelyHls) {
            sendHlsLoad(startOption);
        } else if (currentLikelyDash) {
            mpvCommand(new String[]{"loadfile", currentPlayableUri, "replace", "-1",
                    appendLoadOption(DASH_LOAD_OPTIONS, startOption)});
        } else if (!startOption.isEmpty()) {
            mpvCommand(new String[]{"loadfile", currentPlayableUri, "replace", "-1", startOption});
        } else {
            mpvCommand(new String[]{"loadfile", currentPlayableUri, "replace"});
        }
        if (shouldCollectDebugDetails() && !startOption.isEmpty()) {
            PlaybackTrace.log("mpv", playbackTraceId,
                    "load initial position=%d option=%s", loadStartPositionMs, startOption);
        }
    }

    private static String encodeLoadOption(String name, String value) {
        return name + "=%" + value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length + "%" + value;
    }

    private String appendLoadOption(String options, String option) {
        return TextUtils.isEmpty(option) ? options : options + "," + option;
    }

    private void scheduleLoadStartRetry() {
        mainHandler.removeCallbacks(loadStartRetryRunnable);
        mainHandler.postDelayed(loadStartRetryRunnable, LOAD_START_RETRY_DELAY_MS);
    }

    private void retryLoadIfNotStarted() {
        if (released || loadStarted || fileLoaded || playerError != null) return;
        if (playbackState != Player.STATE_BUFFERING || TextUtils.isEmpty(currentPlayableUri)) return;
        if (loadStartRetryCount >= MAX_LOAD_START_RETRIES) return;
        loadStartRetryCount++;
        if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId, "load retry attempt=%d source=%s idle=%s", loadStartRetryCount, MpvDiagnosticsPolicy.sourceSummary(currentPlayableUri), booleanProperty("idle-active", idleActive));
        try {
            loadCurrentUri();
            scheduleLoadStartRetry();
        } catch (Throwable e) {
            fail(classifyLoadError(e, e.getMessage()), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        }
    }

    private void updateVideoSize(String reason) {
        SizeCandidate candidate = videoSizeCandidate();
        logVideoSizeCandidates(reason, candidate);
        if (candidate == null || candidate.width <= 0 || candidate.height <= 0) return;
        if (videoSize.width == candidate.width && videoSize.height == candidate.height) return;
        videoSize = new VideoSize(candidate.width, candidate.height);
        BiConsumer<Integer, Integer> listener = videoSizeProbeListener;
        if (listener != null) {
            int width = candidate.width;
            int height = candidate.height;
            mainHandler.postAtFrontOfQueue(() -> {
                if (!released && listener == videoSizeProbeListener) listener.accept(width, height);
            });
        }
        Log.d(SIZE_TAG, "mpv videoSize=" + candidate.width + "x" + candidate.height + " source=" + candidate.source + " reason=" + reason + " surface=" + surfaceWidth + "x" + surfaceHeight);
    }

    @Nullable
    private SizeCandidate videoSizeCandidate() {
        SizeCandidate candidate = candidateFromProperties("current-tracks/video/demux-w", "current-tracks/video/demux-h", "current-track");
        if (candidate != null) return candidate;
        candidate = candidateFromSelectedVideoTrack();
        if (candidate != null) return candidate;
        candidate = candidateFromProperties("video-params/dw", "video-params/dh", "video-params-display");
        if (candidate != null) return candidate;
        candidate = candidateFromProperties("video-params/w", "video-params/h", "video-params");
        if (candidate != null) return candidate;
        candidate = candidateFromProperties("width", "height", "width-height");
        if (candidate != null) return candidate;
        if (!canUseVideoOutSizeFallback()) return null;
        candidate = candidateFromProperties("video-out-params/dw", "video-out-params/dh", "video-out-display");
        if (candidate != null) return candidate;
        return candidateFromProperties("video-out-params/w", "video-out-params/h", "video-out");
    }

    private boolean canUseVideoOutSizeFallback() {
        return videoSize.width <= 0 && videoSize.height <= 0 && (fileLoaded || playbackRestarted);
    }

    @Nullable
    private SizeCandidate candidateFromProperties(String widthProperty, String heightProperty, String source) {
        int width = cachedVideoIntProperty(widthProperty, 0);
        int height = cachedVideoIntProperty(heightProperty, 0);
        return width > 0 && height > 0 ? new SizeCandidate(width, height, source) : null;
    }

    @Nullable
    private SizeCandidate candidateFromSelectedVideoTrack() {
        SizeCandidate firstVideo = null;
        for (Tracks.Group group : currentTracks.getGroups()) {
            if (group.length <= 0) continue;
            Format format = group.getTrackFormat(0);
            if (!MimeTypes.isVideo(format.sampleMimeType)) continue;
            int width = format.width;
            int height = format.height;
            if (width <= 0 || height <= 0) continue;
            SizeCandidate candidate = new SizeCandidate(width, height, "tracks-cache");
            if (firstVideo == null) firstVideo = candidate;
            if (group.isTrackSelected(0)) return candidate;
        }
        return firstVideo;
    }

    private void logVideoSizeCandidates(String reason, @Nullable SizeCandidate candidate) {
        if (!shouldCollectDebugDetails()) return;
        String text = "mpv size candidates reason=" + reason
                + " selected=" + candidateText(candidate)
                + " stable=" + size("current", "current-tracks/video/demux-w", "current-tracks/video/demux-h")
                + " track=" + selectedTrackSizeText()
                + " paramsDisplay=" + size("vp-d", "video-params/dw", "video-params/dh")
                + " params=" + size("vp", "video-params/w", "video-params/h")
                + " legacy=" + size("wh", "width", "height")
                + " outDisplay=" + size("vo-d", "video-out-params/dw", "video-out-params/dh")
                + " out=" + size("vo", "video-out-params/w", "video-out-params/h")
                + " fileLoaded=" + fileLoaded
                + " restarted=" + playbackRestarted
                + " reconfig=" + videoReconfigCount
                + " surface=" + surfaceWidth + "x" + surfaceHeight;
        if (text.equals(lastVideoSizeCandidateLog)) return;
        lastVideoSizeCandidateLog = text;
        Log.d(SIZE_TAG, text);
        PlaybackTrace.log("mpv", playbackTraceId, "%s", text);
    }

    private String candidateText(@Nullable SizeCandidate candidate) {
        return candidate == null ? "none" : candidate.source + ":" + candidate.width + "x" + candidate.height;
    }

    private String size(String label, String widthProperty, String heightProperty) {
        return label + ":" + cachedVideoIntProperty(widthProperty, 0) + "x"
                + cachedVideoIntProperty(heightProperty, 0);
    }

    private String selectedTrackSizeText() {
        return candidateText(candidateFromSelectedVideoTrack());
    }

    private record SizeCandidate(int width, int height, String source) {
    }

    private void startStateRefresh() {
        mainHandler.removeCallbacks(stateRefreshRunnable);
        mainHandler.postDelayed(stateRefreshRunnable, STATE_REFRESH_INTERVAL_MS);
        mainHandler.removeCallbacks(discRebufferRunnable);
        if (discNavigationActive) mainHandler.postDelayed(discRebufferRunnable, 100);
    }

    private void stopStateRefresh() {
        mainHandler.removeCallbacks(stateRefreshRunnable);
        mainHandler.removeCallbacks(discRebufferRunnable);
        discRebufferTracker.interrupt(SystemClock.elapsedRealtime());
    }

    private void sampleDiscRebuffer() {
        long now = SystemClock.elapsedRealtime();
        boolean running = initialized && !released && !stopping && discNavigationActive
                && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED
                && playerError == null;
        boolean eligible = running && fileLoaded && playbackRestarted && playWhenReady
                && playbackState == Player.STATE_READY && !initialTrackSelectionGateActive
                && !seekPositionState.hasTarget() && now >= discInputQuietUntilMs;
        boolean wasActive = discRebufferTracker.active();
        long demandWait = running ? IsoSessionManager.demandWaitMs(currentIsoUri) : 0;
        discRebufferTracker.update(now, eligible, cachedPositionMs, cachedCacheDurationMs, demandWait);
        if (wasActive != discRebufferTracker.active()) {
            PlaybackTrace.log("mpv-disc-buffer", playbackTraceId,
                    "event=%s count=%d totalMs=%d positionMs=%d bufferedMs=%d demandWaitMs=%d",
                    discRebufferTracker.active() ? "start" : "end", discRebufferTracker.count(),
                    discRebufferTracker.totalMs(now), cachedPositionMs, cachedCacheDurationMs, demandWait);
        }
        if (running) mainHandler.postDelayed(discRebufferRunnable, 100);
    }

    private void startMainThreadWatchdog() {
        if (mainThreadWatchdogRunning) return;
        playbackRecoveryMonitor = new PlaybackRecoveryMonitor(context);
        HandlerThread thread = new HandlerThread("mpv-main-watchdog", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        mainThreadWatchdogThread = thread;
        mainThreadWatchdogHandler = handler;
        mainThreadWatchdogRunning = true;
        mainThreadHeartbeatPending.set(false);
        mainThreadHeartbeatPostedAtMs = 0;
        lastMainThreadStallLogAtMs = 0;
        handler.post(mainThreadWatchdogRunnable);
        SpiderDebug.log("mpv-anr", "watchdog start player=%s", identity(this));
    }

    private void stopMainThreadWatchdog() {
        mainThreadWatchdogRunning = false;
        Handler handler = mainThreadWatchdogHandler;
        if (handler != null) handler.removeCallbacks(mainThreadWatchdogRunnable);
        PlaybackRecoveryMonitor recovery = playbackRecoveryMonitor;
        playbackRecoveryMonitor = null;
        if (handler != null && recovery != null) handler.post(recovery::close);
        mainHandler.removeCallbacks(mainThreadHeartbeatRunnable);
        mainThreadHeartbeatPending.set(false);
        mainThreadHeartbeatPostedAtMs = 0;
        activeMpvNativeCallStartedAtMs = 0;
        activeMpvNativeCallKind = "";
        activeMpvNativeCallTarget = "";
        HandlerThread thread = mainThreadWatchdogThread;
        mainThreadWatchdogHandler = null;
        mainThreadWatchdogThread = null;
        if (thread != null) thread.quitSafely();
    }

    private void runMainThreadWatchdog() {
        if (!mainThreadWatchdogRunning) return;
        diagnostics.tick(false);
        if ((SpiderDebug.isEnabled() != diagnosticLogLevelApplied
                || diagnosticLogLevelApplied && (diagnosticDepthApplied != diagnostics.depthActive()
                || diagnosticCategoriesApplied != com.github.catvod.crawler.DebugLogStore.categories()))
                && diagnosticLogUpdatePending.compareAndSet(false, true)) {
            mainHandler.post(() -> {
                diagnosticLogUpdatePending.set(false);
                if (!released) syncDiagnosticLogLevel();
            });
        }
        long nowMs = SystemClock.elapsedRealtime();
        long postedAtMs = mainThreadHeartbeatPostedAtMs;
        if (mainThreadHeartbeatPending.get() && postedAtMs > 0) {
            long stalledMs = nowMs - postedAtMs;
            PlaybackRecoveryMonitor recovery = playbackRecoveryMonitor;
            if (recovery != null) recovery.onStall(postedAtMs, nowMs, playbackTraceId);
            if (SpiderDebug.isEnabled() && stalledMs >= MAIN_THREAD_STALL_THRESHOLD_MS
                    && (lastMainThreadStallLogAtMs == 0
                    || nowMs - lastMainThreadStallLogAtMs >= MAIN_THREAD_STALL_LOG_INTERVAL_MS)) {
                lastMainThreadStallLogAtMs = nowMs;
                logMainThreadStall(stalledMs);
            }
        } else if (mainThreadHeartbeatPending.compareAndSet(false, true)) {
            PlaybackRecoveryMonitor recovery = playbackRecoveryMonitor;
            if (recovery != null) recovery.onHeartbeat();
            mainThreadHeartbeatPostedAtMs = nowMs;
            if (!mainHandler.post(mainThreadHeartbeatRunnable)) {
                mainThreadHeartbeatPending.set(false);
                mainThreadHeartbeatPostedAtMs = 0;
            }
        }
        Handler handler = mainThreadWatchdogHandler;
        if (mainThreadWatchdogRunning && handler != null) {
            handler.postDelayed(mainThreadWatchdogRunnable, MAIN_THREAD_WATCHDOG_INTERVAL_MS);
        }
    }

    private void logMainThreadStall(long stalledMs) {
        long nativeStartedAtMs = activeMpvNativeCallStartedAtMs;
        String nativeCall = TextUtils.isEmpty(activeMpvNativeCallKind)
                ? "none"
                : activeMpvNativeCallKind + (TextUtils.isEmpty(activeMpvNativeCallTarget)
                ? "" : ":" + activeMpvNativeCallTarget);
        long nativeElapsedMs = nativeStartedAtMs > 0
                ? Math.max(0, SystemClock.elapsedRealtime() - nativeStartedAtMs) : 0;
        String stack = formatMainThreadStack(Looper.getMainLooper().getThread().getStackTrace());
        String message = "main stalled=" + stalledMs + "ms native=" + nativeCall
                + " nativeElapsed=" + nativeElapsedMs + "ms stack=" + stack;
        Log.w(TAG, "ANR_DIAGNOSTIC " + message);
        SpiderDebug.log("mpv-anr", "%s", message);
    }

    private String formatMainThreadStack(StackTraceElement[] stack) {
        if (stack == null || stack.length == 0) return "empty";
        StringBuilder builder = new StringBuilder();
        int count = Math.min(stack.length, 32);
        for (int i = 0; i < count; i++) {
            if (i > 0) builder.append(" <- ");
            builder.append(stack[i].toString());
        }
        return builder.toString();
    }

    private long beginMpvNativeCall(String kind, String target) {
        if (!mainThreadWatchdogRunning || Looper.myLooper() != Looper.getMainLooper()) return -1;
        long startedAtMs = SystemClock.elapsedRealtime();
        activeMpvNativeCallKind = kind;
        activeMpvNativeCallTarget = target == null ? "" : target;
        activeMpvNativeCallStartedAtMs = startedAtMs;
        return startedAtMs;
    }

    private void endMpvNativeCall(long startedAtMs, String kind, String target) {
        if (startedAtMs < 0) return;
        long elapsedMs = Math.max(0, SystemClock.elapsedRealtime() - startedAtMs);
        if (activeMpvNativeCallStartedAtMs == startedAtMs) {
            activeMpvNativeCallStartedAtMs = 0;
            activeMpvNativeCallKind = "";
            activeMpvNativeCallTarget = "";
        }
        if (elapsedMs >= SLOW_MPV_NATIVE_CALL_THRESHOLD_MS) {
            String operation = kind + (TextUtils.isEmpty(target) ? "" : ":" + target);
            Log.w(TAG, "SLOW_MPV_CALL operation=" + operation + " elapsed=" + elapsedMs + "ms");
            SpiderDebug.log("mpv-anr", "slow-native operation=%s elapsed=%dms", operation, elapsedMs);
        }
    }

    private void refreshPlaybackState() {
        if (released || mediaItem == null || playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED || playerError != null) return;
        updateHlsAdBoundary(cachedPositionMs);
        updatePreloadCacheOverlay();
        if (currentLikelyHls) requestHlsPreload(cachedPositionMs);
        // Always try to get duration if we don't have it cached, to recover from missing events.
        if (initialized && cachedDurationMs <= 0) {
            long timelineDurationMs = doublePropertyMs("duration", -1);
            if (timelineDurationMs > 0 && timelineDurationMs != cachedDurationMs) {
                cachedDurationMs = timelineDurationMs;
            }
        }
        if (maybeRecoverMissingVideoOutput()) return;
        invalidateState();
        startStateRefresh();
    }

    private void applyPausedForCache(boolean pausedForCache) {
        loading = pausedForCache;
        playbackState = MpvPlaybackState.resolveAfterCachePoll(playbackState, fileLoaded, playbackRestarted, stopping, pausedForCache);
    }

    private boolean isSoftwareMode() {
        return MpvVideoOutputRecoveryPolicy.isSoftwareMode(
                requestedHwdec, observedHwdecCurrent, cachedHwdecCurrent);
    }

    private boolean maybeRecoverMissingVideoOutput() {
        if (vodQueue != null) return false;
        boolean ordinary = recoveryVideoTrack && !recoveryVideoDisabled
                && !recoverySoftwareFallbackDisabled
                && !androidFelActive && !discNavigationActive
                && !"yes".equals(config.extraOptions().get("android-dovi-fel"))
                && !"no".equals(config.extraOptions().get("hwdec-software-fallback"));
        boolean active = initialized && fileLoaded && playbackRestarted && playWhenReady
                && !initialTrackSelectionGateActive && !recoveryNativePaused
                && !loading && !cachedCacheUnderrun && !recoverySeeking
                && !seekPositionState.hasTarget() && !stopping && !eofReached
                && playbackState == Player.STATE_READY && surfaceAttached
                && surface != null && surface.isValid();
        boolean software = isSoftwareMode();
        MpvVideoOutputRecoveryPolicy.Decision decision = videoOutputRecovery.evaluate(
                propertyGeneration.get(), SystemClock.elapsedRealtime(), ordinary, active, software);
        if (decision == MpvVideoOutputRecoveryPolicy.Decision.NONE) return false;
        PlaybackTrace.log("mpv-video-recovery", playbackTraceId,
                "reason=%s generation=%d submitted=%s videoTrack=%s",
                decision, propertyGeneration.get(), videoFrameSubmitted, recoveryVideoTrack);
        fail(mpvError(ERROR_VIDEO_DECODE_RECOVERY, decision.name()),
                PlaybackException.ERROR_CODE_DECODING_FAILED);
        return true;
    }

    public boolean hasVideoDecoderFailure() {
        return videoOutputRecovery.hasDecoderFailure(propertyGeneration.get());
    }

    public boolean canRecoverVideoDecode() {
        return recoveryVideoTrack && allowsVideoDecodeRecovery();
    }

    private void refreshVideoRecoveryConstraints() {
        recoverySoftwareFallbackDisabled = configuredSoftwareFallbackDisabled;
        recoveryVideoDisabled = configuredVideoDisabled || MpvVideoOutputRecoveryPolicy.isExplicitVideoDisabled(
                null, config.extraOptions().get("vid"));
    }

    private boolean allowsVideoDecodeRecovery() {
        return vodQueue == null && !videoDisabledByUser
                && !recoveryVideoDisabled && !recoverySoftwareFallbackDisabled
                && !androidFelActive
                && !discNavigationActive
                && !"yes".equals(config.extraOptions().get("android-dovi-fel"))
                && !"no".equals(config.extraOptions().get("hwdec-software-fallback"))
                && !isSoftwareMode();
    }

    private void refreshCacheState() {
        if (!initialized) return;
        long nowMs = SystemClock.elapsedRealtime();
        boolean speedActive = cachedCacheSpeedBytesPerSecond > 0
                && isFreshCacheSpeedSample(nowMs);
        boolean cacheActive = loading || !cachedCacheIdle || speedActive;
        boolean timelineQueried = cacheObserverState.shouldQueryPausedTimeline(
                fileLoaded, !playWhenReady, config.cache(), nowMs);
        if (timelineQueried) {
            refreshCacheTimeline();
            cacheObserverState.onPausedTimelineQuery(nowMs);
        }
        if (!cacheObserverState.shouldQueryFallback(
                fileLoaded, cacheActive, isPlayingInternal(), nowMs)) return;
        if (!timelineQueried && (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.DURATION, cacheActive, nowMs)
                || cacheObserverState.needsFallback(MpvCacheObserverState.Metric.END, cacheActive, nowMs))) {
            refreshCacheTimeline();
        }
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.READER_POSITION, cacheActive, nowMs)) cachedCacheReaderPositionMs = Math.max(0, doublePropertyMs("demuxer-cache-state/reader-pts", cachedCacheReaderPositionMs));
        if (cacheObserverState.needsFallback(
                MpvCacheObserverState.Metric.SPEED, cacheActive, nowMs)) {
            Long speed = nullableLongProperty(
                    "demuxer-cache-state/raw-input-rate");
            if (speed == null) speed = nullableLongProperty("cache-speed");
            if (speed != null) {
                cachedCacheSpeedBytesPerSecond = Math.max(0, speed);
                cachedCacheSpeedSampleAtMs = nowMs;
            }
        }
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.FORWARD_BYTES, cacheActive, nowMs)) cachedCacheForwardBytes = Math.max(0, nativeLongProperty("demuxer-cache-state/fw-bytes", cachedCacheForwardBytes));
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.TOTAL_BYTES, cacheActive, nowMs)) cachedCacheTotalBytes = Math.max(0, nativeLongProperty("demuxer-cache-state/total-bytes", cachedCacheTotalBytes));
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.FILE_BYTES, cacheActive, nowMs)) cachedCacheFileBytes = Math.max(0, nativeLongProperty("demuxer-cache-state/file-cache-bytes", cachedCacheFileBytes));
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.BUFFERING_STATE, cacheActive, nowMs)) cachedCacheBufferingState = Math.max(0, Math.min(100, (int) nativeLongProperty("cache-buffering-state", cachedCacheBufferingState)));
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.IDLE, cacheActive, nowMs)) cachedCacheIdle = nativeBooleanProperty("demuxer-cache-state/idle", nativeBooleanProperty("demuxer-cache-idle", cachedCacheIdle));
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.UNDERRUN, cacheActive, nowMs)) recordCacheUnderrun(nativeBooleanProperty("demuxer-cache-state/underrun", cachedCacheUnderrun));
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.BOF, cacheActive, nowMs)) cachedCacheBof = nativeBooleanProperty("demuxer-cache-state/bof-cached", cachedCacheBof);
        if (cacheObserverState.needsFallback(MpvCacheObserverState.Metric.EOF, cacheActive, nowMs)) cachedCacheEof = nativeBooleanProperty("demuxer-cache-state/eof-cached", cachedCacheEof);
        cacheObserverState.onFallbackQuery(nowMs);
    }

    private void refreshCacheTimeline() {
        cachedCacheDurationMs = Math.max(0, doublePropertyMs(
                "demuxer-cache-state/cache-duration",
                doublePropertyMs("demuxer-cache-duration", cachedCacheDurationMs)));
        cachedCacheEndMs = Math.max(0, doublePropertyMs(
                "demuxer-cache-state/cache-end",
                doublePropertyMs("demuxer-cache-time", cachedCacheEndMs)));
    }

    private void validateEarlyEndFile() {
        if (released || stopping || fileLoaded || eofReached || playerError != null || playbackState != Player.STATE_BUFFERING) return;
        // An idle native player is expected until the visible Surface is bound.
        if (pendingSurfaceLoadGeneration != C.INDEX_UNSET) return;
        if (idleActive) {
            fail(classifyLoadError(null, "idle-active=true"), PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
        } else {
            startStateRefresh();
        }
    }

    private boolean isFailedLoadedMedia() {
        if (!fileLoaded) return false;
        if (sawNoAvData || sawInvalidData || sawPngVideo || sawNetworkError || sawDecodeError || sawVideoOutputError || sawDrmError) return true;
        if (recentLogsContain("no audio or video data played", "invalid data found when processing input", "video: png", "could not open codec", "failed to initialize decoder", "video output failed")) return true;
        return playbackRestarted && videoSize.width <= 0 && videoSize.height <= 0 && positionMs() <= 0 && durationMs() == C.TIME_UNSET;
    }

    private String failedLoadedMediaMessage() {
        if (currentLikelyHls && (sawNoAvData
                || sawInvalidData
                || sawPngVideo
                || recentLogsContain("no audio or video data played", "invalid data found when processing input", "video: png")
                || playbackRestarted && videoSize.width <= 0 && videoSize.height <= 0 && positionMs() <= 0)) {
            return ERROR_HLS_PLAYBACK_FAILED + detailSuffix("hls input failed");
        }
        if (sawDrmError) return ERROR_DRM_UNSUPPORTED + detailSuffix("drm/encrypted media");
        if (sawVideoOutputError) return ERROR_VIDEO_OUTPUT_FAILED + detailSuffix("video output failed");
        if (sawNetworkError) return ERROR_NETWORK_FAILED + detailSuffix("network/io failure");
        if (sawNoAvData || recentLogsContain("no audio or video data played")) return ERROR_NO_AV_DATA + detailSuffix("no audio or video data played");
        if (sawInvalidData || sawPngVideo || recentLogsContain("invalid data found when processing input", "video: png")) return ERROR_INVALID_MEDIA_DATA + detailSuffix("invalid media data");
        return ERROR_DECODE_FAILED + detailSuffix("no playable audio/video output");
    }

    private IOException classifyLoadError(@Nullable Throwable cause, @Nullable String detail) {
        String code;
        if (sawDrmError) code = ERROR_DRM_UNSUPPORTED;
        else if (sawVideoOutputError) code = ERROR_VIDEO_OUTPUT_FAILED;
        else if (sawNetworkError) code = ERROR_NETWORK_FAILED;
        else if (sawInvalidData || sawPngVideo) code = ERROR_INVALID_MEDIA_DATA;
        else if (sawNoAvData) code = ERROR_NO_AV_DATA;
        else code = ERROR_LOAD_FAILED;
        return cause == null ? mpvError(code, detail) : mpvError(code, detail, cause);
    }

    private IOException nativeEndFileError(int reason, int error, @Nullable String errorText) {
        return mpvError(nativeEndFileErrorCode(error), nativeEndFileDetail(reason, error, errorText));
    }

    private String nativeEndFileErrorCode(int error) {
        if (sawDrmError) return ERROR_DRM_UNSUPPORTED;
        if (sawVideoOutputError || error == MPVLib.MpvError.MPV_ERROR_VO_INIT_FAILED) return ERROR_VIDEO_OUTPUT_FAILED;
        if (sawNetworkError) return ERROR_NETWORK_FAILED;
        if (currentLikelyHls && (sawNoAvData
                || sawInvalidData
                || sawPngVideo
                || error == MPVLib.MpvError.MPV_ERROR_NOTHING_TO_PLAY
                || error == MPVLib.MpvError.MPV_ERROR_UNKNOWN_FORMAT
                || error == MPVLib.MpvError.MPV_ERROR_UNSUPPORTED)) {
            return ERROR_HLS_PLAYBACK_FAILED;
        }
        if (sawNoAvData || error == MPVLib.MpvError.MPV_ERROR_NOTHING_TO_PLAY) return ERROR_NO_AV_DATA;
        if (sawInvalidData
                || sawPngVideo
                || error == MPVLib.MpvError.MPV_ERROR_UNKNOWN_FORMAT
                || error == MPVLib.MpvError.MPV_ERROR_UNSUPPORTED) {
            return ERROR_INVALID_MEDIA_DATA;
        }
        if (sawDecodeError) return ERROR_DECODE_FAILED;
        return error == MPVLib.MpvError.MPV_ERROR_LOADING_FAILED ? ERROR_LOAD_FAILED : ERROR_DECODE_FAILED;
    }

    private int nativeEndFilePlaybackExceptionCode(int error) {
        if (error == MPVLib.MpvError.MPV_ERROR_LOADING_FAILED) return PlaybackException.ERROR_CODE_IO_UNSPECIFIED;
        if (error == MPVLib.MpvError.MPV_ERROR_VO_INIT_FAILED) return PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED;
        return PlaybackException.ERROR_CODE_DECODING_FAILED;
    }

    private String nativeEndFileDetail(int reason, int error, @Nullable String errorText) {
        StringBuilder builder = new StringBuilder();
        builder.append("native end-file reason=").append(endFileReasonName(reason)).append('(').append(reason).append(')');
        builder.append(" error=").append(mpvErrorName(error)).append('(').append(error).append(')');
        if (!TextUtils.isEmpty(errorText)) builder.append(' ').append(errorText);
        return builder.toString();
    }

    private String endFileReasonName(int reason) {
        return switch (reason) {
            case MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_EOF -> "eof";
            case MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_STOP -> "stop";
            case MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_QUIT -> "quit";
            case MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR -> "error";
            case MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_REDIRECT -> "redirect";
            case MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_UNKNOWN -> "unknown";
            default -> "unknown";
        };
    }

    private String mpvErrorName(int error) {
        return switch (error) {
            case MPVLib.MpvError.MPV_ERROR_SUCCESS -> "success";
            case MPVLib.MpvError.MPV_ERROR_LOADING_FAILED -> "loading_failed";
            case MPVLib.MpvError.MPV_ERROR_AO_INIT_FAILED -> "ao_init_failed";
            case MPVLib.MpvError.MPV_ERROR_VO_INIT_FAILED -> "vo_init_failed";
            case MPVLib.MpvError.MPV_ERROR_NOTHING_TO_PLAY -> "nothing_to_play";
            case MPVLib.MpvError.MPV_ERROR_UNKNOWN_FORMAT -> "unknown_format";
            case MPVLib.MpvError.MPV_ERROR_UNSUPPORTED -> "unsupported";
            case MPVLib.MpvError.MPV_ERROR_GENERIC -> "generic";
            default -> "unknown";
        };
    }

    private IOException mpvError(String code, @Nullable String detail) {
        return new IOException(code + detailSuffix(detail));
    }

    private IOException mpvError(String code, @Nullable String detail, Throwable cause) {
        return new IOException(code + detailSuffix(detail), cause);
    }

    private String detailSuffix(@Nullable String detail) {
        StringBuilder builder = new StringBuilder();
        if (!TextUtils.isEmpty(detail)) builder.append(": ").append(detail);
        String recent = recentLogSuffix();
        if (!TextUtils.isEmpty(recent)) builder.append(recent);
        return builder.toString();
    }

    private void rememberLog(String line) {
        if (recentLogs.size() >= RECENT_LOG_LIMIT) recentLogs.remove(0);
        recentLogs.add(line);
    }

    private void markFailureSignal(String line) {
        String lower = line == null ? "" : line.toLowerCase(Locale.US);
        if (lower.contains("no audio or video data played")) sawNoAvData = true;
        if (lower.contains("invalid data found when processing input")) sawInvalidData = true;
        if (lower.contains("video: png")) sawPngVideo = true;
        if (isNetworkFailureLog(lower)) sawNetworkError = true;
        if (isDecodeFailureLog(lower)) sawDecodeError = true;
        if (isVideoOutputFailureLog(lower)) sawVideoOutputError = true;
        if (isDrmFailureLog(lower)) sawDrmError = true;
        if (sawNoAvData || sawInvalidData || sawPngVideo || sawNetworkError || sawDecodeError || sawVideoOutputError || sawDrmError || lower.contains("failed") || lower.contains("error")) lastFailureLog = line;
    }

    private void resetCacheState() {
        localProxyTailProof.clear();
        cachedNativeSeeking = false;
        cacheObserverState.reset();
        cachedCacheDurationMs = 0;
        cachedCacheEndMs = 0;
        cachedCacheReaderPositionMs = 0;
        cachedCacheForwardBytes = 0;
        cachedCacheTotalBytes = 0;
        cachedCacheFileBytes = 0;
        cachedCacheSpeedBytesPerSecond = 0;
        cachedCacheSpeedSampleAtMs = -1;
        cachedCacheBufferingState = 0;
        cachedCacheIdle = false;
        cachedCacheUnderrun = false;
        cachedCacheUnderrunCount = 0;
        cachedCacheBof = false;
        cachedCacheEof = false;
    }

    private void resetCacheTimelineForSeek(long targetPositionMs) {
        localProxyTailProof.clear();
        long target = Math.max(0, targetPositionMs);
        cachedCacheDurationMs = 0;
        cachedCacheEndMs = target;
        cachedCacheReaderPositionMs = target;
        cachedCacheForwardBytes = 0;
        cachedCacheTotalBytes = 0;
        cachedCacheFileBytes = 0;
        cachedCacheBufferingState = 0;
        cachedCacheBof = false;
        cachedCacheEof = false;
    }

    private long resolvePreloadCacheCapacity(File directory) {
        if (!PreloadSetting.isPreload(PlayerSetting.MPV)) return 0;
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) return 0;
            long existingBytes = FileUtil.getDirectorySize(directory);
            FileUtil.StorageSpace storage = FileUtil.getStorageSpace(directory);
            DiskCacheCapacityPolicy.Decision decision =
                    DiskCacheCapacityPolicy.resolve(
                            storage.available(),
                            PreloadSetting.getPreloadSizeBytes(PlayerSetting.MPV),
                            existingBytes,
                            storage.availableBytes(),
                            storage.totalBytes());
            long capacityBytes = decision.state()
                    == DiskCacheCapacityPolicy.State.UNAVAILABLE
                    ? 0 : decision.newWriteBudgetBytes();
            SpiderDebug.log("mpv-preload-cache",
                    "action=capacity state=%s configuredBytes=%d existingBytes=%d availableBytes=%d reserveBytes=%d capacityBytes=%d",
                    decision.state(), decision.configuredCapacityBytes(),
                    decision.existingCacheBytes(), decision.availableStorageBytes(),
                    decision.reserveBytes(), capacityBytes);
            return Math.max(0, capacityBytes);
        } catch (Throwable error) {
            SpiderDebug.log("mpv-preload-cache",
                    "action=capacity state=unavailable error=%s",
                    error.getClass().getSimpleName());
            return 0;
        }
    }

    private void applyPreloadDiskCacheMode() {
        PlaybackResourceClassifier.Classification classification = resourceClassification;
        PlaybackAutoContext.Protocol protocol = classification == null
                ? PlaybackAutoContext.Protocol.UNKNOWN : classification.protocol();
        PlaybackAutoContext.PathKind playerPath = classification == null
                ? PlaybackAutoContext.PathKind.UNKNOWN : classification.playerPath();
        boolean progressive = !currentLikelyHls && !currentLikelyDash
                && MpvPreloadCachePolicy.supportsForwardPreload(
                protocol, playerPath);
        boolean enable = config.performanceOptionsPriority()
                && PreloadSetting.isPreload(PlayerSetting.MPV)
                && preloadCacheCapacityBytes > 0
                && progressive;
        boolean directoryApplied = !enable || setRuntimeStringChecked(
                "demuxer-cache-dir", preloadCacheDir.getAbsolutePath());
        boolean applied = setRuntimeStringChecked(
                "cache-on-disk", enable && directoryApplied ? "yes" : "no");
        PlaybackTrace.log("mpv-preload-cache", playbackTraceId,
                "action=disk-mode requested=%s result=%s capacityBytes=%d protocol=%s path=%s hls=%s dash=%s",
                enable, applied ? "applied" : "failed",
                preloadCacheCapacityBytes, protocol.label(), playerPath.label(),
                currentLikelyHls, currentLikelyDash);
    }

    private void recordCacheUnderrun(boolean underrun) {
        if (underrun && !cachedCacheUnderrun
                && cachedCacheUnderrunCount < Long.MAX_VALUE) {
            cachedCacheUnderrunCount++;
        }
        cachedCacheUnderrun = underrun;
    }

    private void applyCacheTimePolicy() {
        PlaybackResourceClassifier.Classification classification = resourceClassification;
        PlaybackAutoContext.Protocol protocol = currentLikelyHls
                ? PlaybackAutoContext.Protocol.HLS
                : currentLikelyDash
                ? PlaybackAutoContext.Protocol.DASH
                : classification == null
                ? PlaybackAutoContext.Protocol.UNKNOWN
                : classification.protocol();
        PlaybackAutoContext.PathKind playerPath = classification == null
                ? PlaybackAutoContext.PathKind.UNKNOWN : classification.playerPath();
        MpvCacheTimePolicy.Decision decision = MpvCacheTimePolicy.resolve(
                config.performanceOptionsPriority(),
                config.automaticCacheTime(),
                config.cache(),
                config.cacheSeconds(),
                config.demuxerReadaheadSeconds(),
                config.rebufferMs(),
                protocol,
                playerPath);
        cacheTimeState.select(decision);
        boolean applied = decision.runtimeManaged();
        for (Map.Entry<String, String> entry : decision.runtimeOptions().entrySet()) {
            boolean accepted = setRuntimeStringChecked(entry.getKey(), entry.getValue());
            if (accepted) cacheTimeState.recordAccepted(entry.getKey(), entry.getValue());
            applied &= accepted;
        }
        MpvCacheTimeState.Snapshot snapshot = cacheTimeState.snapshot();
        PlaybackTrace.log("mpv-cache-time", playbackTraceId,
                "master=%s reason=%s protocol=%s path=%s cache=%d readahead=%d hysteresis=%d rebufferWait=%d observed=%d result=%s",
                decision.master().label(), decision.reason().label(),
                decision.protocol().label(), decision.playerPath().label(),
                snapshot.cacheSeconds(), snapshot.readaheadSeconds(),
                snapshot.hysteresisSeconds(), decision.rebufferWaitSeconds(),
                snapshot.observedOptions(),
                !decision.runtimeManaged() ? "mpv-conf" : applied ? "applied" : "failed");
    }

    private void withdrawShortTailCacheOverlay() {
        if (shortTailCacheApplied) updatePreloadCacheOverlay(false);
    }

    private int shortTailCacheSeconds(int baselineSeconds,
            @Nullable PlaybackResourceClassifier.Classification classification) {
        if (!initialized || nativeContextOwner != this || released || !fileLoaded || !playbackRestarted
                || !isPlayingInternal() || recoveryNativePaused || cachedNativeSeeking || mediaItem == null
                || classification == null || isCurrentMediaItemLive()
                || currentLikelyHls || currentLikelyDash || LocalProxyPreloadPolicy.proxyOrigin(currentPlayableUri) == null
                || shortTailFrameGeneration != propertyGeneration.get()
                || shortTailFrameObservedAtNanos <= shortTailSeekAtNanos
                || !shortTailPositionAdvancing
                || !MpvPreloadCachePolicy.freshTailPosition(propertyGeneration.get(), shortTailFileGeneration,
                        shortTailPositionGeneration, shortTailSeekAtNanos, shortTailRestartAtNanos,
                        shortTailPositionObservedAtNanos, seekPositionState.hasTarget())
                || !(videoOutput instanceof View view) || !view.isShown()
                || view.getWindowVisibility() != View.VISIBLE || !surfaceAttached
                || surface == null || !surface.isValid() || attachedSurface != surface
                || !config.automaticCacheTime() || !config.performanceOptionsPriority()
                || !config.cache()
                || !PlaybackPerformanceSetting.isAuto(PlayerSetting.MPV, PlaybackPerformanceCatalog.BUFFER_BYTES)) {
            return 0;
        }
        var autoContext = PlaybackAutoContextStore.process().snapshot();
        long now = SystemClock.elapsedRealtime();
        var observedResource = PlaybackResourceClassifier.observePlayer(classification, false, cachedDurationMs);
        return MpvPreloadCachePolicy.shortTailSeconds(baselineSeconds, observedResource.protocol(),
                observedResource.streamKind(),
                cachedDurationMs, shortTailPositionMs, autoContext.device().memoryPressure(), now,
                autoContext.session().active() && autoContext.session().traceId().equals(playbackTraceId)
                        && NextEpisodePreload.isShortVodTailBufferAllowed(this, mediaItem, autoContext.session(), now));
    }

    private void updatePreloadCacheOverlay() {
        updatePreloadCacheOverlay(true);
    }

    private void updatePreloadCacheOverlay(boolean allowShortTail) {
        int baselineSeconds = preloadCacheOverlayApplied
                ? preloadCacheBaselineSeconds : cacheTimeState.snapshot().cacheSeconds();
        long baselineBytes = preloadCacheOverlayApplied
                ? preloadCacheBaselineBytes : effectiveDemuxerMaxBytes;
        PlaybackResourceClassifier.Classification classification = resourceClassification;
        PlaybackAutoContext.Protocol protocol = classification == null
                ? PlaybackAutoContext.Protocol.UNKNOWN : classification.protocol();
        PlaybackAutoContext.StreamKind streamKind = classification == null
                ? PlaybackAutoContext.StreamKind.UNKNOWN : classification.streamKind();
        PlaybackAutoContext.PathKind playerPath = classification == null
                ? PlaybackAutoContext.PathKind.UNKNOWN : classification.playerPath();
        boolean pauseAllowed = PreloadPausePolicy.evaluate(
                playWhenReady,
                PreloadSetting.getPausePreloadPolicy(PlayerSetting.MPV),
                PlaybackSystemConditionMonitor.process().currentNetworkSnapshot()).allowed();
        long capacityBytes = config.automaticCacheTime()
                ? baselineBytes : preloadCacheCapacityBytes;
        MpvPreloadCachePolicy.Decision decision =
                MpvPreloadCachePolicy.resolve(
                        new MpvPreloadCachePolicy.Request(
                                !playWhenReady,
                                PreloadSetting.isPreload(PlayerSetting.MPV),
                                pauseAllowed,
                                config.performanceOptionsPriority(),
                                config.cache(),
                                protocol,
                                streamKind,
                                playerPath,
                                baselineSeconds,
                                baselineBytes,
                                PreloadSetting.getPreloadAheadSeconds(PlayerSetting.MPV),
                                capacityBytes,
                                cachedPositionMs,
                                cachedDurationMs));
        int shortTailSeconds = allowShortTail ? shortTailCacheSeconds(baselineSeconds, classification) : 0;
        applyPreloadCacheOverlay(decision, baselineSeconds, baselineBytes, shortTailSeconds);
    }

    private void applyPreloadCacheOverlay(MpvPreloadCachePolicy.Decision decision,
            int baselineSeconds, long baselineBytes, int shortTailSeconds) {
        if (!decision.apply() && shortTailSeconds == 0) {
            restorePreloadCacheOverlay();
            return;
        }
        if (!initialized || !fileLoaded) return;
        if (!preloadCacheOverlayApplied) {
            preloadCacheBaselineSeconds = baselineSeconds;
            preloadCacheBaselineBytes = baselineBytes;
            preloadCacheOverlayApplied = true;
        }
        // Only the existing generic overlay latches targets. The short-tail increment is lease-scoped.
        int genericTargetSeconds = decision.apply()
                ? Math.max(preloadCacheTargetSeconds, decision.targetSeconds()) : baselineSeconds;
        int targetSeconds = Math.max(genericTargetSeconds, shortTailSeconds);
        long targetBytes = decision.apply()
                ? Math.max(preloadCacheTargetBytes, decision.targetBytes()) : baselineBytes;
        boolean timeOnly = shortTailSeconds != 0 && !preloadCacheBytesOwned && targetBytes == baselineBytes;
        boolean secondsCurrent = cacheTimeState.snapshot().cacheSeconds() == targetSeconds;
        boolean bytesCurrent = timeOnly || effectiveDemuxerMaxBytes == targetBytes;
        if (secondsCurrent && bytesCurrent) {
            preloadCacheTargetSeconds = genericTargetSeconds;
            shortTailCacheApplied = shortTailSeconds > genericTargetSeconds;
            preloadCacheTargetBytes = targetBytes;
            return;
        }
        boolean bytesAccepted = bytesCurrent
                || setRuntimeStringChecked("demuxer-max-bytes", String.valueOf(targetBytes));
        if (bytesAccepted && !bytesCurrent) {
            effectiveDemuxerMaxBytes = targetBytes;
            preloadCacheBytesOwned = targetBytes != preloadCacheBaselineBytes;
        }
        boolean secondsAccepted = secondsCurrent
                || setRuntimeStringChecked("cache-secs", String.valueOf(targetSeconds));
        if (secondsAccepted) {
            cacheTimeState.recordAccepted("cache-secs", String.valueOf(targetSeconds));
        }
        if (!bytesAccepted || !secondsAccepted) {
            rollbackPreloadCacheOverlay(secondsAccepted && !secondsCurrent,
                    bytesAccepted && !bytesCurrent);
            PlaybackTrace.log("mpv-preload-cache", playbackTraceId,
                    "action=extend result=failed mode=%s protocol=%s stream=%s path=%s",
                    playWhenReady ? "playing" : "paused",
                    decision.request().protocol().label(), decision.request().streamKind().label(),
                    decision.request().playerPath().label());
            return;
        }
        preloadCacheTargetSeconds = genericTargetSeconds;
        shortTailCacheApplied = shortTailSeconds > genericTargetSeconds;
        preloadCacheTargetBytes = targetBytes;
        PlaybackTrace.log("mpv-preload-cache", playbackTraceId,
                "action=extend result=applied mode=%s baselineSeconds=%d targetSeconds=%d baselineBytes=%d targetBytes=%d disk=%s protocol=%s stream=%s path=%s",
                playWhenReady ? "playing" : "paused",
                preloadCacheBaselineSeconds, targetSeconds,
                preloadCacheBaselineBytes, targetBytes,
                preloadCacheCapacityBytes > 0,
                decision.request().protocol().label(), decision.request().streamKind().label(),
                decision.request().playerPath().label());
    }

    private void rollbackPreloadCacheOverlay(
            boolean restoreSeconds,
            boolean restoreBytes) {
        if (shortTailCacheApplied) {
            restorePreloadCacheOverlay();
            return;
        }
        boolean secondsRestored = !restoreSeconds
                || setRuntimeStringChecked("cache-secs",
                String.valueOf(preloadCacheBaselineSeconds));
        if (secondsRestored && restoreSeconds) {
            cacheTimeState.recordAccepted("cache-secs",
                    String.valueOf(preloadCacheBaselineSeconds));
        }
        restoreBytes &= preloadCacheBytesOwned;
        boolean bytesRestored = !restoreBytes
                || setRuntimeStringChecked("demuxer-max-bytes",
                String.valueOf(preloadCacheBaselineBytes));
        if (bytesRestored && restoreBytes) {
            effectiveDemuxerMaxBytes = preloadCacheBaselineBytes;
        }
        if (secondsRestored && bytesRestored) clearPreloadCacheOverlay();
    }

    private void restorePreloadCacheOverlay() {
        if (!preloadCacheOverlayApplied) return;
        if (!initialized) {
            clearPreloadCacheOverlay();
            return;
        }
        boolean secondsRestored = setRuntimeStringChecked(
                "cache-secs", String.valueOf(preloadCacheBaselineSeconds));
        if (secondsRestored) {
            cacheTimeState.recordAccepted("cache-secs",
                    String.valueOf(preloadCacheBaselineSeconds));
        }
        boolean bytesRestored = !preloadCacheBytesOwned || setRuntimeStringChecked(
                "demuxer-max-bytes", String.valueOf(preloadCacheBaselineBytes));
        if (bytesRestored && preloadCacheBytesOwned) {
            effectiveDemuxerMaxBytes = preloadCacheBaselineBytes;
            preloadCacheBytesOwned = false;
        }
        if (!secondsRestored || !bytesRestored) return;
        PlaybackTrace.log("mpv-preload-cache", playbackTraceId,
                "action=restore baselineSeconds=%d baselineBytes=%d previousTargetSeconds=%d previousTargetBytes=%d",
                preloadCacheBaselineSeconds, preloadCacheBaselineBytes,
                preloadCacheTargetSeconds, preloadCacheTargetBytes);
        clearPreloadCacheOverlay();
    }

    private void clearPreloadCacheOverlay() {
        preloadCacheOverlayApplied = false;
        preloadCacheBytesOwned = false;
        shortTailCacheApplied = false;
        preloadCacheBaselineSeconds = 0;
        preloadCacheBaselineBytes = 0;
        preloadCacheTargetSeconds = 0;
        preloadCacheTargetBytes = 0;
    }

    private boolean isNetworkFailureLog(String lower) {
        if (MpvRenderLogPolicy.isRenderPipelineTimeout(lower)) return false;
        return lower.contains("http error")
                || lower.contains("server returned")
                || lower.contains("connection timed out")
                || lower.contains("connection refused")
                || lower.contains("connection reset")
                || lower.contains("network is unreachable")
                || lower.contains("name resolution")
                || lower.contains("cannot resolve")
                || lower.contains("timed out")
                || ((lower.contains("tls") || lower.contains("ssl")) && (lower.contains("failed") || lower.contains("error") || lower.contains("certificate")))
                || lower.contains("error reading")
                || lower.contains("failed to open http")
                || lower.contains("failed to open https");
    }

    private boolean isDecodeFailureLog(String lower) {
        return lower.contains("could not open codec")
                || lower.contains("failed to initialize decoder")
                || lower.contains("failed to init decoder")
                || lower.contains("decoder init failed")
                || lower.contains("error while decoding")
                || lower.contains("error decoding")
                || lower.contains("decoding failed")
                || lower.contains("no decoders available")
                || lower.contains("hardware decoding failed");
    }

    private boolean isVideoOutputFailureLog(String lower) {
        if (MpvRenderLogPolicy.isRecoveredRenderFallback(lower)) return false;
        return lower.contains("video output failed")
                || lower.contains("failed to create android surface")
                || lower.contains("could not create egl")
                || (lower.contains("egl") && lower.contains("failed"))
                || (lower.contains("vo/") && lower.contains("failed"));
    }

    private boolean isDrmFailureLog(String lower) {
        return (lower.contains("widevine") && (lower.contains("unsupported") || lower.contains("not supported") || lower.contains("failed") || lower.contains("error")))
                || (lower.contains("encrypted") && (lower.contains("unsupported") || lower.contains("not supported") || lower.contains("failed")))
                || (lower.contains("drm") && (lower.contains("unsupported") || lower.contains("not supported") || lower.contains("failed") || lower.contains("error")));
    }

    private boolean shouldDebugLogMpvLine(String line) {
        String lower = line == null ? "" : line.toLowerCase(Locale.US);
        return lower.contains("error")
                || lower.contains("failed")
                || lower.contains("invalid")
                || lower.contains("no audio")
                || lower.contains("video:")
                || lower.contains("audio:")
                || lower.contains("found 'hls'")
                || lower.contains("iso detected")
                || lower.contains("iso image")
                || lower.contains("blu-ray")
                || lower.contains("aacs")
                || lower.contains("bd+")
                || lower.contains("bdnav: cfg_title")
                || lower.contains("bdnav: hdmv entered")
                || lower.contains("bdnav: menu start")
                || lower.contains("discnav action=")
                || lower.contains("discnav pump")
                || lower.contains("discnav explicit menu override")
                || lower.contains("bdnav-debug")
                || lower.contains("opening")
                || lower.contains("lavf")
                || lower.contains("demux")
                || lower.contains("codec")
                || lower.contains("track")
                || lower.contains("aimagereader")
                || lower.contains("vulkan")
                || lower.contains("fence")
                || lower.contains("bufferqueue")
                || lower.contains("surface pool")
                || lower.contains("conversion pool")
                || lower.contains("mediacodec output");
    }

    private void resetFailureSignals() {
        sawNoAvData = false;
        sawInvalidData = false;
        sawPngVideo = false;
        sawNetworkError = false;
        sawDecodeError = false;
        sawVideoOutputError = false;
        sawDrmError = false;
        lastFailureLog = null;
        lastEndFileReason = MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_UNKNOWN;
        lastEndFileError = MPVLib.MpvError.MPV_ERROR_SUCCESS;
        lastEndFileErrorText = null;
    }

    private boolean recentLogsContain(String... needles) {
        for (String log : recentLogs) {
            String lower = log == null ? "" : log.toLowerCase(Locale.US);
            for (String needle : needles) {
                if (lower.contains(needle)) return true;
            }
        }
        return false;
    }

    private long positionMs() {
        return cachedPositionMs;
    }

    private long durationMs() {
        return cachedDurationMs > 0 ? cachedDurationMs : C.TIME_UNSET;
    }

    private long stabilizedPositionMs(long observedPositionMs) {
        long targetPositionMs = seekPositionState.targetPositionMs();
        long resolvedPositionMs = seekPositionState.resolve(
                observedPositionMs, SystemClock.elapsedRealtime());
        if (targetPositionMs != MpvSeekPositionState.NO_TARGET
                && !seekPositionState.hasTarget()) {
            PlaybackTrace.log("mpv", playbackTraceId,
                    "seek-latch action=release targetMs=%d observedMs=%d",
                    targetPositionMs, observedPositionMs);
            replayDeferredVideoDecoderFailure();
        }
        return resolvedPositionMs;
    }

    private long bufferedPositionMs(long position, long duration) {
        PlaybackResourceClassifier.Classification classification = resourceClassification;
        boolean local = classification != null
                && classification.playerPath() == PlaybackAutoContext.PathKind.LOCAL;
        return MpvBufferedPositionPolicy.resolve(
                position,
                duration,
                cachedCacheDurationMs,
                cachedCacheEndMs,
                local,
                !TextUtils.isEmpty(currentIsoUri));
    }

    private boolean isPlayingInternal() {
        return playbackState == Player.STATE_READY && playWhenReady && !loading;
    }

    private void scheduleTrackRefresh(String reason) {
        if (released) return;
        long nowMs = SystemClock.elapsedRealtime();
        if (!trackRefreshScheduled) {
            trackRefreshFirstScheduledAtMs = nowMs;
            trackRefreshCoalescedEvents = 0;
        }
        trackRefreshScheduled = true;
        trackRefreshCoalescedEvents++;
        trackRefreshLastReason = reason;
        boolean prioritizePlaybackRestart = config.deferStartupTrackRefresh()
                && "event=playback-restart".equals(reason);
        boolean prioritizeDeclaredSubtitle = fileLoaded && playbackRestarted && "track-list".equals(reason)
                && mediaItem != null && mediaItem.localConfiguration != null
                && !mediaItem.localConfiguration.subtitleConfigurations.isEmpty()
                && currentTracks.getGroups().stream().noneMatch(group -> group.getType() == C.TRACK_TYPE_TEXT);
        boolean prioritize = prioritizePlaybackRestart || prioritizeDeclaredSubtitle;
        if (trackRefreshPrioritized && !prioritizePlaybackRestart) return;
        if (prioritize) trackRefreshPrioritized = true;
        mainHandler.removeCallbacks(trackRefreshRunnable);
        long delayMs = prioritize
                ? POST_RESTART_TRACK_REFRESH_DELAY_MS
                : MpvTrackRefreshPolicy.delayMs(
                fileLoaded, fileLoadedAtElapsedRealtimeMs, nowMs);
        mainHandler.postDelayed(trackRefreshRunnable, delayMs);
    }

    private void runScheduledTrackRefresh() {
        int coalescedEvents = trackRefreshCoalescedEvents;
        long spanMs = Math.max(0, SystemClock.elapsedRealtime()
                - trackRefreshFirstScheduledAtMs);
        String lastReason = trackRefreshLastReason;
        trackRefreshScheduled = false;
        resetTrackRefreshDiagnostics();
        if (released) return;
        if (shouldCollectDebugDetails()) {
            PlaybackTrace.log("mpv", playbackTraceId,
                    "track refresh run coalesced=%d span=%dms last=%s startup=%s",
                    coalescedEvents, spanMs, lastReason,
                    MpvTrackRefreshPolicy.isStartupWindow(fileLoaded,
                            fileLoadedAtElapsedRealtimeMs,
                            SystemClock.elapsedRealtime()));
        }
        if (config.deferStartupTrackRefresh() && !playbackRestarted) {
            if (shouldCollectDebugDetails()) PlaybackTrace.log("mpv", playbackTraceId,
                    "track refresh deferred until playback restart");
            return;
        }
        refreshTracks();
        if (config.deferStartupTrackRefresh()) refreshChapters();
        invalidateState();
    }

    private void cancelScheduledTrackRefresh() {
        trackRefreshScheduled = false;
        mainHandler.removeCallbacks(trackRefreshRunnable);
        resetTrackRefreshDiagnostics();
    }

    private void resetTrackRefreshDiagnostics() {
        trackRefreshPrioritized = false;
        trackRefreshCoalescedEvents = 0;
        trackRefreshFirstScheduledAtMs = 0;
        trackRefreshLastReason = null;
    }

    private void scheduleChapterRefresh() {
        if (released || chapterRefreshScheduled) return;
        chapterRefreshScheduled = true;
        mainHandler.postDelayed(chapterRefreshRunnable, TRACK_REFRESH_DEBOUNCE_MS);
    }

    private void runScheduledChapterRefresh() {
        chapterRefreshScheduled = false;
        if (!released) refreshChapters();
    }

    private void cancelScheduledChapterRefresh() {
        chapterRefreshScheduled = false;
        mainHandler.removeCallbacks(chapterRefreshRunnable);
    }

    private void refreshTracks() {
        if (trackRefreshScheduled) cancelScheduledTrackRefresh();
        if (config.deferStartupTrackRefresh() && !playbackRestarted) return;
        if (!initialized) {
            currentTracks = Tracks.EMPTY;
            selectedVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
            availableVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
            cachedSelectedHlsBitrate = 0;
            return;
        }
        syncOsdSurfaceRequirementFromMpv();
        int count = Math.max(0, intProperty("track-list/count", 0));
        if (count <= 0) {
            currentTracks = Tracks.EMPTY;
            selectedVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
            availableVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
            cachedSelectedHlsBitrate = 0;
            return;
        }
        if (!isoTrackListDumped && !TextUtils.isEmpty(currentIsoUri)) {
            isoTrackListDumped = true;
            PlaybackTrace.log("mpv", playbackTraceId, "async track snapshot count=%d", count);
        }
        List<TrackInfo> infos = new ArrayList<>();
        recoveryVideoTrack = false;
        int audioIndex = 0;
        int subtitleIndex = 0;
        for (int i = 0; i < count; i++) {
            String mpvType = stringProperty("track-list/" + i + "/type", "");
            if ("video".equals(mpvType) && MpvVideoOutputRecoveryPolicy.isMotionVideoTrack(mpvType,
                    booleanProperty("track-list/" + i + "/albumart", false),
                    booleanProperty("track-list/" + i + "/image", false))) recoveryVideoTrack = true;
            int typeIndex = "audio".equals(mpvType) ? audioIndex++ : "sub".equals(mpvType) ? subtitleIndex++ : C.INDEX_UNSET;
            TrackInfo info = readTrackInfo(i, typeIndex);
            if (info == null) continue;
            infos.add(info);
            if (info.type == C.TRACK_TYPE_TEXT && booleanProperty("track-list/" + i + "/external", false)) {
                String extPath = stringProperty("track-list/" + i + "/external-filename", "");
                if (!TextUtils.isEmpty(extPath) && !TextUtils.isEmpty(info.id)) rememberLoadedExternalSubtitle(extPath, info.id);
            }
        }
        replayDeferredVideoDecoderFailure();
        if (infos.isEmpty()) {
            currentTracks = Tracks.EMPTY;
            selectedVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
            availableVideoTrackDiagnostics = VideoTrackDiagnostics.empty();
            cachedSelectedHlsBitrate = 0;
            return;
        }
        String selectedVideo = selectedTrackId(C.TRACK_TYPE_VIDEO);
        String selectedAudio = selectedTrackId(C.TRACK_TYPE_AUDIO);
        String selectedText = selectedTrackId(C.TRACK_TYPE_TEXT);
        TrackInfo selectedVideoInfo = findTrack(
                infos, C.TRACK_TYPE_VIDEO, selectedVideo);
        if (selectedVideoInfo == null && isAutoOrUnknownTrackChoice(selectedVideo)) {
            selectedVideoInfo = firstTrack(infos, C.TRACK_TYPE_VIDEO);
        }
        TrackInfo selectedAudioInfo = findTrack(
                infos, C.TRACK_TYPE_AUDIO, selectedAudio);
        selectedAudioTrackDiagnostics = selectedAudioInfo == null
                ? AudioPlaybackDiagnostics.Track.empty()
                : selectedAudioInfo.toAudioPlaybackTrack(cachedAudioCodecProfile);
        TrackInfo firstVideoInfo = firstTrack(infos, C.TRACK_TYPE_VIDEO);
        availableVideoTrackDiagnostics = firstVideoInfo == null
                ? VideoTrackDiagnostics.empty()
                : firstVideoInfo.toVideoTrackDiagnostics();
        selectedVideoTrackDiagnostics = selectedVideoInfo == null
                ? VideoTrackDiagnostics.empty()
                : selectedVideoInfo.toVideoTrackDiagnostics();
        cachedSelectedHlsBitrate = selectedVideoInfo != null
                && selectedVideoInfo.hlsBitrate > 0
                ? selectedVideoInfo.hlsBitrate
                : selectedAudioInfo != null && selectedAudioInfo.hlsBitrate > 0
                ? selectedAudioInfo.hlsBitrate : 0;
        boolean hasSelectedVideo = hasSelectedTrack(infos, C.TRACK_TYPE_VIDEO, selectedVideo);
        boolean hasSelectedAudio = hasSelectedTrack(infos, C.TRACK_TYPE_AUDIO, selectedAudio);
        boolean hasSelectedText = hasSelectedTrack(infos, C.TRACK_TYPE_TEXT, selectedText);
        boolean autoVideoFallbackUsed = false;
        boolean autoAudioFallbackUsed = false;
        boolean autoTextFallbackUsed = false;
        List<Tracks.Group> groups = new ArrayList<>();
        for (TrackInfo info : infos) {
            boolean selected = isTrackSelected(info, trackIdForType(info.type, selectedVideo, selectedAudio, selectedText));
            if (!selected && info.type == C.TRACK_TYPE_VIDEO && !hasSelectedVideo && isAutoOrUnknownTrackChoice(selectedVideo) && !autoVideoFallbackUsed) {
                selected = true;
                autoVideoFallbackUsed = true;
            } else if (!selected && info.type == C.TRACK_TYPE_AUDIO && !hasSelectedAudio && isAutoOrUnknownTrackChoice(selectedAudio) && !autoAudioFallbackUsed) {
                selected = true;
                autoAudioFallbackUsed = true;
            } else if (!selected && info.type == C.TRACK_TYPE_TEXT && !hasSelectedText && isAutoTrackChoice(selectedText) && !autoTextFallbackUsed) {
                selected = true;
                autoTextFallbackUsed = true;
            }
            Format format = info.toFormat();
            TrackGroup mediaGroup = new TrackGroup("mpv:" + info.type + ":" + info.id, format);
            groups.add(new Tracks.Group(mediaGroup, false, new int[]{C.FORMAT_HANDLED}, new boolean[]{selected}));
        }
        currentTracks = groups.isEmpty() ? Tracks.EMPTY : new Tracks(groups);
        if (!maybeSelectPreferredDirectAudio(infos, selectedAudio)) {
            maybeSelectPreferredAac(infos, selectedAudio);
        }
        logTrackSnapshot(infos, selectedVideo, selectedAudio, selectedText, currentTracks);
        if (SpiderDebug.isEnabled()) SpiderDebug.log("mpv", "tracks refreshed count=%d groups=%d", count, groups.size());
    }

    private boolean maybeSelectPreferredDirectAudio(List<TrackInfo> infos, String selectedAudio) {
        if (directAudioApplied || audioTrackManuallySelected || !initialized
                || !"mediacodec_embed".equals(activeVideoOutputVo())) return false;
        TrackInfo selected = findTrack(infos, C.TRACK_TYPE_AUDIO, selectedAudio);
        if (selected == null) return false;
        List<MpvDirectAudioPolicy.Candidate> candidates = new ArrayList<>();
        for (TrackInfo info : infos) {
            if (info.type != C.TRACK_TYPE_AUDIO) continue;
            candidates.add(new MpvDirectAudioPolicy.Candidate(
                    info.id, info.lang, info.codec, info.title, info.channels));
        }
        MpvDirectAudioPolicy.Selection selection = MpvDirectAudioPolicy.select(
                candidates, selected.id, activeAudioSpdif,
                config.multichannelPcm());
        directAudioApplied = true;
        preferAacApplied = true;
        TrackInfo target = selected;
        for (TrackInfo info : infos) {
            if (info.type == C.TRACK_TYPE_AUDIO
                    && TextUtils.equals(info.id, selection.id())) {
                target = info;
                break;
            }
        }
        if (selection.changed()) {
            automaticAudioOriginalTrack = selected.toAudioPlaybackTrack(
                    cachedAudioCodecProfile);
            automaticAudioActiveTrack = target.toAudioPlaybackTrack("");
            automaticAudioDowngradeReason = selection.reason();
            setMpvTrack(C.TRACK_TYPE_AUDIO, selection.id());
        }
        SpiderDebug.log("mpv", "direct automatic audio selection changed=%s reason=%s previous=%s/%s/%dch/%s selected=%s/%s/%dch/%s",
                selection.changed(), selection.reason(), selected.id, selected.codec,
                selected.channels, selected.lang, target.id, target.codec,
                target.channels, target.lang);
        return true;
    }

    private void maybeSelectPreferredAac(List<TrackInfo> infos, String selectedAudio) {
        if (!PlayerSetting.isPreferAAC(PlayerSetting.MPV) || preferAacApplied
                || directAudioApplied || audioTrackManuallySelected || !initialized) return;
        TrackInfo selected = findTrack(infos, C.TRACK_TYPE_AUDIO, selectedAudio);
        if (selected != null && isAacTrack(selected)) {
            preferAacApplied = true;
            return;
        }
        TrackInfo preferred = findPreferredAacTrack(infos, selected);
        if (preferred == null || TextUtils.equals(preferred.id, selected == null ? "" : selected.id)) return;
        preferAacApplied = true;
        setMpvTrack(C.TRACK_TYPE_AUDIO, preferred.id);
        SpiderDebug.log("mpv", "prefer AAC audio track selected id=%s codec=%s previous=%s", preferred.id, preferred.codec, selected == null ? selectedAudio : selected.id);
    }

    @Nullable
    private TrackInfo findTrack(List<TrackInfo> infos, int type, String selectedId) {
        for (TrackInfo info : infos) if (info.type == type && isTrackSelected(info, selectedId)) return info;
        return null;
    }

    @Nullable
    private TrackInfo firstTrack(List<TrackInfo> infos, int type) {
        for (TrackInfo info : infos) if (info.type == type) return info;
        return null;
    }

    @Nullable
    private TrackInfo findPreferredAacTrack(List<TrackInfo> infos, @Nullable TrackInfo selected) {
        TrackInfo first = null;
        for (TrackInfo info : infos) {
            if (info.type != C.TRACK_TYPE_AUDIO || !isAacTrack(info)) continue;
            if (first == null) first = info;
            if (selected != null && !TextUtils.isEmpty(selected.lang) && TextUtils.equals(selected.lang, info.lang)) return info;
        }
        return first;
    }

    private boolean isAacTrack(TrackInfo info) {
        return info != null && sampleMimeType(info).equals(MimeTypes.AUDIO_AAC);
    }

    private void refreshChapters() {
        if (released || !initialized || shouldDeferStartupMetadataRefresh()) return;
        currentChapter = intProperty("chapter", currentChapter);
        List<MediaEdition> chapters = parseChapters(stringProperty("chapter-list", ""));
        updateCurrentChapters(chapters);
    }

    private void handleChapterListProperty(@Nullable Object value) {
        if (shouldDeferStartupMetadataRefresh()) return;
        List<MediaEdition> chapters = value instanceof String string ? parseChapters(string) : List.of();
        if (chapters.isEmpty()) {
            scheduleChapterRefresh();
            return;
        }
        updateCurrentChapters(chapters);
    }

    private boolean shouldDeferStartupMetadataRefresh() {
        return config.deferStartupTrackRefresh() && !playbackRestarted;
    }

    private void updateCurrentChapters(List<MediaEdition> chapters) {
        if (chapters == null) chapters = List.of();
        if (chapters.equals(currentChapters)) return;
        currentChapters = chapters;
        SpiderDebug.log("mpv", "chapters refreshed count=%d selected=%d", chapters.size(), currentChapter);
        invalidateState();
    }

    private List<MediaEdition> parseChapters(String json) {
        if (TextUtils.isEmpty(json)) return List.of();
        String trimmed = json.trim();
        if (!trimmed.startsWith("[")) return List.of();
        try {
            JSONArray array = new JSONArray(trimmed);
            List<MediaEdition> items = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                items.add(MediaEdition.edition(i, secondsToUs(item.optDouble("time", 0)), chapterLabel(i, item.optString("title", null)), i == currentChapter));
            }
            return items;
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    private List<MediaEdition> readChaptersFromProperties() {
        int count = Math.max(0, intProperty("chapter-list/count", 0));
        if (count <= 0) return List.of();
        List<MediaEdition> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String prefix = "chapter-list/" + i + "/";
            items.add(MediaEdition.edition(i, secondsToUs(doubleProperty(prefix + "time", 0)), chapterLabel(i, stringProperty(prefix + "title", null)), i == currentChapter));
        }
        return items;
    }

    private String chapterLabel(int index, @Nullable String title) {
        title = emptyToNull(title);
        return title == null ? "Chapter " + (index + 1) : title;
    }

    private long secondsToUs(double seconds) {
        if (seconds <= 0 || Double.isNaN(seconds) || Double.isInfinite(seconds)) return 0;
        return Math.round(seconds * 1_000_000.0);
    }

    @Nullable
    private String emptyToNull(@Nullable String value) {
        if (TextUtils.isEmpty(value)) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void logTrackSnapshot(List<TrackInfo> infos, String selectedVideo, String selectedAudio, String selectedText, Tracks tracks) {
        if (!shouldCollectDebugDetails()) return;
        String rawVid = propertyStringOrInt("vid");
        String rawAid = propertyStringOrInt("aid");
        String rawSid = propertyStringOrInt("sid");
        String rawSecondarySid = propertyStringOrInt("secondary-sid");
        StringBuilder builder = new StringBuilder();
        builder.append("tracks snapshot ");
        builder.append("vid=").append(selectedVideo).append(" aid=").append(selectedAudio).append(" sid=").append(selectedText);
        builder.append(" rawVid=").append(rawVid);
        builder.append(" rawAid=").append(rawAid);
        builder.append(" rawSid=").append(rawSid);
        builder.append(" secondarySid=").append(rawSecondarySid);
        builder.append(" currentVideo=").append(propertyStringOrInt("current-tracks/video/id"));
        builder.append(" currentAudio=").append(propertyStringOrInt("current-tracks/audio/id"));
        builder.append(" currentSub=").append(isDisabledTrackChoice(rawSid)
                ? rawSid : propertyStringOrInt("current-tracks/sub/id"));
        builder.append(" currentSub2=").append(isDisabledTrackChoice(rawSecondarySid)
                ? rawSecondarySid : propertyStringOrInt("current-tracks/sub2/id"));
        builder.append(" size=").append(videoSize.width).append("x").append(videoSize.height);
        builder.append(" width=").append(intProperty("width", C.LENGTH_UNSET));
        builder.append(" height=").append(intProperty("height", C.LENGTH_UNSET));
        builder.append(" fps=").append(videoFrameRate());
        builder.append(" color primaries=").append(stringProperty("video-params/primaries", ""));
        builder.append(" gamma=").append(stringProperty("video-params/gamma", ""));
        builder.append(" levels=").append(stringProperty("video-params/colorlevels", ""));
        builder.append(" matrix=").append(stringProperty("video-params/colormatrix", ""));
        for (int i = 0; i < infos.size(); i++) {
            TrackInfo info = infos.get(i);
            builder.append(" | track[").append(i).append("]");
            builder.append(" type=").append(trackTypeName(info.type));
            builder.append(" id=").append(info.id);
            builder.append(" demuxId=").append(info.demuxId);
            builder.append(" srcId=").append(info.srcId);
            builder.append(" rawSelected=").append(info.selected);
            builder.append(" finalSelected=").append(isTrackSelectedInSnapshot(tracks, info));
            builder.append(" title=").append(info.title);
            builder.append(" lang=").append(info.lang);
            builder.append(" codec=").append(info.codec);
            builder.append(" decoder=").append(info.decoder);
            builder.append(" doviProfile=").append(info.dolbyVisionProfile);
            builder.append(" doviLevel=").append(info.dolbyVisionLevel);
            Format format = info.toFormat();
            builder.append(" label=").append(format.label);
            builder.append(" formatLang=").append(format.language);
            builder.append(" size=").append(info.width).append("x").append(info.height);
            builder.append(" fps=").append(info.frameRate);
            builder.append(" sr=").append(info.sampleRate);
            builder.append(" ch=").append(info.channels);
            builder.append(" br=").append(info.bitrate);
            builder.append(" color=").append(info.colorInfo == null ? "" : info.colorInfo.toLogString());
        }
        String text = builder.toString();
        Log.d(TAG, text);
        PlaybackTrace.log("mpv", playbackTraceId, "%s", text);
    }

    private boolean isTrackSelectedInSnapshot(Tracks tracks, TrackInfo info) {
        if (tracks == null || tracks.isEmpty()) return false;
        String groupId = "mpv:" + info.type + ":" + info.id;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.length <= 0 || !group.getMediaTrackGroup().id.equals(groupId)) continue;
            return group.isTrackSelected(0);
        }
        return false;
    }

    private String trackTypeName(int type) {
        return switch (type) {
            case C.TRACK_TYPE_VIDEO -> "video";
            case C.TRACK_TYPE_AUDIO -> "audio";
            case C.TRACK_TYPE_TEXT -> "text";
            default -> String.valueOf(type);
        };
    }

    private boolean hasSelectedTrack(List<TrackInfo> infos, int type, String selectedId) {
        for (TrackInfo info : infos) {
            if (info.type == type && isTrackSelected(info, selectedId)) return true;
        }
        return false;
    }

    private boolean isTrackSelected(TrackInfo info, String selectedId) {
        if (info.selected) return true;
        if (TextUtils.isEmpty(selectedId) || isAutoTrackChoice(selectedId) || isDisabledTrackChoice(selectedId)) return false;
        return selectedId.equals(info.id) || normalizeTrackId(selectedId).equals(normalizeTrackId(info.id));
    }

    private String selectedTrackId(int type) {
        String property = mpvTrackProperty(type);
        if (property == null) return "";
        String selected = propertyStringOrInt(property);
        if (isDisabledTrackChoice(selected)) return selected;
        String current = currentTrackId(type);
        return !TextUtils.isEmpty(current) ? current : selected;
    }

    private String currentTrackId(int type) {
        String property = switch (type) {
            case C.TRACK_TYPE_VIDEO -> "current-tracks/video/id";
            case C.TRACK_TYPE_AUDIO -> "current-tracks/audio/id";
            case C.TRACK_TYPE_TEXT -> "current-tracks/sub/id";
            default -> null;
        };
        return property == null ? "" : propertyStringOrInt(property);
    }

    private String secondarySubtitleTrackId() {
        String selected = propertyStringOrInt("secondary-sid");
        if (isDisabledTrackChoice(selected)) return selected;
        String current = propertyStringOrInt("current-tracks/sub2/id");
        if (!TextUtils.isEmpty(current)) return current;
        return selected;
    }

    private String propertyStringOrInt(String property) {
        String value = stringProperty(property, "");
        if (!TextUtils.isEmpty(value)) return value;
        int intValue = intProperty(property, Integer.MIN_VALUE);
        return intValue == Integer.MIN_VALUE ? "" : String.valueOf(intValue);
    }

    private String trackIdForType(int type, String selectedVideo, String selectedAudio, String selectedText) {
        return switch (type) {
            case C.TRACK_TYPE_VIDEO -> selectedVideo;
            case C.TRACK_TYPE_AUDIO -> selectedAudio;
            case C.TRACK_TYPE_TEXT -> selectedText;
            default -> "";
        };
    }

    private boolean isAutoTrackChoice(String value) {
        return "auto".equalsIgnoreCase(value);
    }

    private boolean isAutoOrUnknownTrackChoice(String value) {
        return TextUtils.isEmpty(value) || isAutoTrackChoice(value);
    }

    private boolean isDisabledTrackChoice(String value) {
        return "no".equalsIgnoreCase(value);
    }

    private String normalizeTrackId(String value) {
        if (value == null) return "";
        String normalized = value.trim();
        while (normalized.startsWith("0") && normalized.length() > 1) normalized = normalized.substring(1);
        return normalized;
    }

    @Nullable
    private TrackInfo readTrackInfo(int index, int typeIndex) {
        String prefix = "track-list/" + index + "/";
        String mpvType = stringProperty(prefix + "type", "");
        int type = mediaTrackType(mpvType);
        if (type == C.TRACK_TYPE_UNKNOWN) return null;
        if (type == C.TRACK_TYPE_VIDEO && booleanProperty(prefix + "albumart", false)) return null;
        String id = stringProperty(prefix + "id", "");
        if (TextUtils.isEmpty(id)) id = String.valueOf(intProperty(prefix + "id", index + 1));
        String title = stringProperty(prefix + "title", "");
        String lang = stringProperty(prefix + "lang", "");
        int demuxId = intProperty(prefix + "demux-id", C.INDEX_UNSET);
        int srcId = intProperty(prefix + "src-id", C.INDEX_UNSET);
        if (TextUtils.isEmpty(lang) && typeIndex >= 0 && !TextUtils.isEmpty(currentIsoUri)) {
            int isoTrackType = type == C.TRACK_TYPE_AUDIO ? 1 : type == C.TRACK_TYPE_TEXT ? 2 : 0;
            if (isoTrackType != 0) {
                int isoTrackId = demuxId > 0 ? demuxId : srcId;
                lang = IsoSessionManager.getTrackLanguage(IsoSessionManager.parseId(currentIsoUri), isoTrackType, isoTrackId, typeIndex);
            }
        }
        String codec = stringProperty(prefix + "codec", "");
        String decoder = stringProperty(prefix + "decoder", "");
        int dolbyVisionProfile = intProperty(prefix + "dolby-vision-profile", C.INDEX_UNSET);
        int dolbyVisionLevel = intProperty(prefix + "dolby-vision-level", C.INDEX_UNSET);
        int sourceDolbyVisionProfile = intProperty(prefix + "source-dolby-vision-profile", C.INDEX_UNSET);
        int sourceDolbyVisionLevel = intProperty(prefix + "source-dolby-vision-level", C.INDEX_UNSET);
        boolean selected = booleanProperty(prefix + "selected", false);
        int width = intProperty(prefix + "demux-w", C.LENGTH_UNSET);
        int height = intProperty(prefix + "demux-h", C.LENGTH_UNSET);
        float frameRate = type == C.TRACK_TYPE_VIDEO ? videoFrameRate() : C.RATE_UNSET;
        if (type == C.TRACK_TYPE_VIDEO) {
            if (width <= 0) width = videoSize.width > 0 ? videoSize.width : intProperty("width", C.LENGTH_UNSET);
            if (height <= 0) height = videoSize.height > 0 ? videoSize.height : intProperty("height", C.LENGTH_UNSET);
        }
        int sampleRate = intProperty(prefix + "demux-samplerate", C.RATE_UNSET_INT);
        int channels = intProperty(prefix + "demux-channel-count", C.LENGTH_UNSET);
        int bitrate = intProperty(prefix + "demux-bitrate", C.LENGTH_UNSET);
        if (bitrate <= 0 && type == C.TRACK_TYPE_VIDEO) bitrate = intProperty("video-bitrate", C.LENGTH_UNSET);
        if (bitrate <= 0 && type == C.TRACK_TYPE_AUDIO) bitrate = intProperty("audio-bitrate", C.LENGTH_UNSET);
        int hlsBitrate = intProperty(prefix + "hls-bitrate", C.LENGTH_UNSET);
        ColorInfo colorInfo = type == C.TRACK_TYPE_VIDEO ? videoColorInfo() : null;
        return new TrackInfo(type, id, demuxId, srcId, title, lang, codec,
                decoder, dolbyVisionProfile, dolbyVisionLevel,
                sourceDolbyVisionProfile, sourceDolbyVisionLevel,
                selected, width, height, frameRate, sampleRate, channels,
                bitrate, hlsBitrate, colorInfo);
    }

    private float videoFrameRate() {
        double fps = cachedContainerFps > 0 ? cachedContainerFps : cachedEstimatedVfFps;
        return fps > 0 ? (float) fps : C.RATE_UNSET;
    }

    @Nullable
    private ColorInfo videoColorInfo() {
        int colorSpace = mpvColorSpace();
        int colorRange = mpvColorRange();
        int colorTransfer = mpvColorTransfer();
        if (colorSpace == C.LENGTH_UNSET && colorRange == C.LENGTH_UNSET && colorTransfer == C.LENGTH_UNSET) return null;
        ColorInfo.Builder builder = new ColorInfo.Builder();
        if (colorSpace != C.LENGTH_UNSET) builder.setColorSpace(colorSpace);
        if (colorRange != C.LENGTH_UNSET) builder.setColorRange(colorRange);
        if (colorTransfer != C.LENGTH_UNSET) builder.setColorTransfer(colorTransfer);
        return builder.build();
    }

    private int mpvColorSpace() {
        String primaries = lowerProperty("video-params/primaries");
        String matrix = lowerProperty("video-params/colormatrix");
        String value = !TextUtils.isEmpty(primaries) ? primaries : matrix;
        if (value.contains("bt.2020") || value.contains("bt2020") || value.contains("2020")) return C.COLOR_SPACE_BT2020;
        if (value.contains("bt.709") || value.contains("bt709") || value.contains("709")) return C.COLOR_SPACE_BT709;
        if (value.contains("bt.601") || value.contains("bt601") || value.contains("601") || value.contains("smpte-170m") || value.contains("smpte170m")) return C.COLOR_SPACE_BT601;
        return C.LENGTH_UNSET;
    }

    private int mpvColorRange() {
        String value = lowerProperty("video-params/colorlevels");
        if (value.contains("full") || value.contains("pc")) return C.COLOR_RANGE_FULL;
        if (value.contains("limited") || value.contains("tv")) return C.COLOR_RANGE_LIMITED;
        return C.LENGTH_UNSET;
    }

    private int mpvColorTransfer() {
        String value = lowerProperty("video-params/gamma");
        if (value.contains("pq") || value.contains("st.2084") || value.contains("st2084")) return C.COLOR_TRANSFER_ST2084;
        if (value.contains("hlg")) return C.COLOR_TRANSFER_HLG;
        if (value.contains("srgb")) return C.COLOR_TRANSFER_SRGB;
        if (value.contains("linear")) return C.COLOR_TRANSFER_LINEAR;
        if (value.contains("gamma2.2") || value.contains("bt.470m") || value.contains("bt470m")) return C.COLOR_TRANSFER_GAMMA_2_2;
        if (value.contains("bt.1886") || value.contains("bt1886") || value.contains("709") || value.contains("601")) return C.COLOR_TRANSFER_SDR;
        return C.LENGTH_UNSET;
    }

    private String lowerProperty(String property) {
        return stringProperty(property, "").toLowerCase(Locale.US);
    }

    private int mediaTrackType(String mpvType) {
        if ("video".equals(mpvType)) return C.TRACK_TYPE_VIDEO;
        if ("audio".equals(mpvType)) return C.TRACK_TYPE_AUDIO;
        if ("sub".equals(mpvType)) return C.TRACK_TYPE_TEXT;
        return C.TRACK_TYPE_UNKNOWN;
    }

    private static String subtitleMimeType(String codec) {
        if (codec.contains("pgs") || codec.contains("hdmv")) return MimeTypes.APPLICATION_PGS;
        if (codec.contains("dvd") || codec.contains("vobsub")) return MimeTypes.APPLICATION_VOBSUB;
        if (codec.contains("dvb")) return MimeTypes.APPLICATION_DVBSUBS;
        if (codec.contains("ass") || codec.contains("ssa")) return MimeTypes.TEXT_SSA;
        if (codec.contains("webvtt") || codec.contains("vtt")) return MimeTypes.TEXT_VTT;
        if (codec.contains("srt") || codec.contains("subrip")) return MimeTypes.APPLICATION_SUBRIP;
        if (codec.contains("ttml")) return MimeTypes.APPLICATION_TTML;
        return TextUtils.isEmpty(codec) ? MimeTypes.TEXT_UNKNOWN : MimeTypes.BASE_TYPE_TEXT + "/" + codec;
    }

    private String sampleMimeType(TrackInfo info) {
        String codec = info.codec == null ? "" : info.codec.toLowerCase(Locale.US);
        if (info.type == C.TRACK_TYPE_TEXT) return subtitleMimeType(codec);
        if (info.type == C.TRACK_TYPE_AUDIO) {
            return audioSampleMimeType(codec);
        }
        if (codec.contains("hevc") || codec.contains("h265")) return MimeTypes.VIDEO_H265;
        if (codec.contains("h264") || codec.contains("avc")) return MimeTypes.VIDEO_H264;
        if (codec.contains("av1")) return MimeTypes.VIDEO_AV1;
        if (codec.contains("vp9")) return MimeTypes.VIDEO_VP9;
        if (codec.contains("vp8")) return MimeTypes.VIDEO_VP8;
        if (codec.contains("mpeg2")) return MimeTypes.VIDEO_MPEG2;
        return MimeTypes.BASE_TYPE_VIDEO + "/" + (TextUtils.isEmpty(codec) ? "unknown" : codec);
    }

    private double doubleProperty(String property, double fallback) {
        return propertyCache.getDouble(property, fallback);
    }

    static String audioSampleMimeType(String codec) {
        return MpvAudioMimeTypes.fromCodec(codec);
    }

    private long doublePropertyMs(String property, long fallback) {
        try {
            Double value = mpvGetPropertyDouble(property);
            if (value == null || value.isNaN() || value.isInfinite()) return fallback;
            return Math.max(0, Math.round(value * SECONDS_TO_MS));
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private double nativeDoubleProperty(String property, double fallback) {
        try {
            Double value = mpvGetPropertyDouble(property);
            if (value == null || value.isNaN() || value.isInfinite()) return fallback;
            return value;
        } catch (Throwable ignored) {
            return fallback;
        }
    }


    private double doubleValue(@Nullable Object value, double fallback) {
        if (!(value instanceof Number number)) return fallback;
        double result = number.doubleValue();
        return Double.isNaN(result) || Double.isInfinite(result) ? fallback : result;
    }

    private long doubleSecondsToMs(@Nullable Object value, long fallback) {
        if (value instanceof Number number) return Math.max(0, Math.round(number.doubleValue() * SECONDS_TO_MS));
        return fallback;
    }

    private long longValue(@Nullable Object value, long fallback) {
        if (value instanceof Number number) return number.longValue();
        return fallback;
    }

    private static long saturatingMultiply(long value, long multiplier) {
        if (value <= 0 || multiplier <= 0) return 0;
        return value > Long.MAX_VALUE / multiplier
                ? Long.MAX_VALUE : value * multiplier;
    }

    private boolean isFreshCacheSpeedSample(long nowMs) {
        long now = Math.max(0, nowMs);
        return cachedCacheSpeedSampleAtMs >= 0
                && now >= cachedCacheSpeedSampleAtMs
                && now - cachedCacheSpeedSampleAtMs
                <= MpvCacheObserverState.DYNAMIC_OBSERVER_STALE_MS;
    }

    private static HlsVariant toPublicVariant(MpvHlsProxy.HlsVariant variant) {
        return new HlsVariant(
                variant.bandwidthBitsPerSecond(),
                variant.averageBandwidthBitsPerSecond(),
                variant.width(),
                variant.height());
    }

    private long longProperty(String property, long fallback) {
        return propertyCache.getLong(property, fallback);
    }

    private long nativeLongProperty(String property, long fallback) {
        try {
            Integer value = mpvGetPropertyInt(property);
            return value == null ? fallback : value.longValue();
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    @Nullable
    private Long nullableLongProperty(String property) {
        try {
            Integer value = mpvGetPropertyInt(property);
            return value == null ? null : value.longValue();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private int intProperty(String property, int fallback) {
        return propertyCache.getInt(property, fallback);
    }

    private boolean booleanProperty(String property, boolean fallback) {
        return propertyCache.getBoolean(property, fallback);
    }

    private boolean nativeBooleanProperty(String property, boolean fallback) {
        try {
            Boolean value = mpvGetPropertyBoolean(property);
            return value == null ? fallback : value;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private String stringProperty(String property, String fallback) {
        return propertyCache.getString(property, fallback);
    }

    private String nativeStringProperty(String property, String fallback) {
        try {
            String value = mpvGetPropertyString(property);
            return value == null ? fallback : value;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private void refreshRenderState(MpvDiagnosticsPolicy.Request request) {
        if (!initialized || !MpvDiagnosticsPolicy.allowsSynchronousProperties(request, SpiderDebug.isEnabled())) return;
        cachedCurrentVo = firstNonEmpty(nativeStringProperty("current-vo", cachedCurrentVo), cachedCurrentVo);
        cachedCurrentGpuContext = firstNonEmpty(nativeStringProperty("current-gpu-context", cachedCurrentGpuContext), cachedCurrentGpuContext);
        cachedGpuApi = firstNonEmpty(nativeStringProperty("gpu-api", cachedGpuApi), cachedGpuApi);
    }

    private void refreshRuntimeDiagnostics(MpvDiagnosticsPolicy.Request request) {
        if (!initialized || !MpvDiagnosticsPolicy.allowsSynchronousProperties(request, SpiderDebug.isEnabled())) return;
        cachedCurrentAo = firstNonEmpty(nativeStringProperty("current-ao", cachedCurrentAo), cachedCurrentAo);
        cachedAudioDevice = firstNonEmpty(nativeStringProperty("audio-device", cachedAudioDevice), cachedAudioDevice);
        cachedHwdecCurrent = firstNonEmpty(nativeStringProperty("hwdec-current", cachedHwdecCurrent), cachedHwdecCurrent);
        cachedAvSyncSeconds = nativeDoubleProperty("avsync", cachedAvSyncSeconds);
        cachedDisplayFps = nativeDoubleProperty("display-fps", cachedDisplayFps);
        cachedEstimatedDisplayFps = nativeDoubleProperty("estimated-display-fps", cachedEstimatedDisplayFps);
        cachedDecoderDroppedFrames = Math.max(0, nativeLongProperty("decoder-frame-drop-count", cachedDecoderDroppedFrames));
        cachedOutputDroppedFrames = Math.max(0, nativeLongProperty("frame-drop-count", cachedOutputDroppedFrames));
        cachedMistimedFrames = Math.max(0, nativeLongProperty("mistimed-frame-count", cachedMistimedFrames));
        cachedDelayedFrames = Math.max(0, nativeLongProperty("vo-delayed-frame-count", cachedDelayedFrames));
        cachedDisplaySyncActive = nativeBooleanProperty("display-sync-active", cachedDisplaySyncActive);
    }

    private void resetRuntimeDiagnostics() {
        observedCurrentVo = false;
        observedHwdecCurrent = false;
        cachedCurrentVo = null;
        androidFelActive = false;
        videoFrameSubmitted = false;
        firstVideoFrameReported = false;
        newlyRenderedFirstFrame = false;
        cachedCurrentGpuContext = null;
        cachedGpuApi = null;
        cachedCurrentAo = null;
        cachedAudioDevice = null;
        cachedAudioFormat = null;
        cachedAudioOutFormat = null;
        cachedAudioDecoder = null;
        cachedAudioCodecProfile = null;
        cachedAudioChannels = 0;
        cachedAudioSampleRate = 0;
        cachedAudioOutChannels = 0;
        cachedAudioOutSampleRate = 0;
        cachedHwdecCurrent = null;
        cachedAvSyncSeconds = 0;
        cachedDisplayFps = 0;
        cachedEstimatedDisplayFps = 0;
        cachedContainerFps = 0;
        cachedEstimatedVfFps = 0;
        cachedContentFrameRate = 0;
        cachedDecoderDroppedFrames = 0;
        cachedOutputDroppedFrames = 0;
        observedDroppedFrames = false;
        cachedMistimedFrames = 0;
        cachedDelayedFrames = 0;
        cachedDisplaySyncActive = false;
    }

    private void resetAudioPlaybackDiagnostics() {
        selectedAudioTrackDiagnostics = AudioPlaybackDiagnostics.Track.empty();
        automaticAudioOriginalTrack = AudioPlaybackDiagnostics.Track.empty();
        automaticAudioActiveTrack = AudioPlaybackDiagnostics.Track.empty();
        dtsHdFallbackSourceTrack = AudioPlaybackDiagnostics.Track.empty();
        automaticAudioDowngradeReason = "";
    }

    private void clearAutomaticAudioDowngrade() {
        automaticAudioOriginalTrack = AudioPlaybackDiagnostics.Track.empty();
        automaticAudioActiveTrack = AudioPlaybackDiagnostics.Track.empty();
        automaticAudioDowngradeReason = "";
    }

    private boolean sameAudioTrack(AudioPlaybackDiagnostics.Track first,
                                   AudioPlaybackDiagnostics.Track second) {
        if (first == null || second == null || !first.available() || !second.available()) {
            return false;
        }
        return TextUtils.equals(first.codec(), second.codec())
                && (first.channels() <= 0 || second.channels() <= 0
                || first.channels() == second.channels())
                && (first.sampleRate() <= 0 || second.sampleRate() <= 0
                || first.sampleRate() == second.sampleRate());
    }

    private boolean isRawPcmTrack(AudioPlaybackDiagnostics.Track track) {
        return track != null && "PCM".equalsIgnoreCase(track.codec());
    }

    private AudioPlaybackDiagnostics.DecodeMode mpvAudioDecodeMode(String decoderName) {
        if (TextUtils.isEmpty(decoderName)) {
            return AudioPlaybackDiagnostics.DecodeMode.UNKNOWN;
        }
        String lower = decoderName.toLowerCase(Locale.US);
        // The patched FFmpeg MediaCodec decoders are named <codec>_mediacodec.
        if (lower.contains("mediacodec")) {
            return AudioPlaybackDiagnostics.DecodeMode.HARDWARE;
        }
        // A spdif decoder is an encoded/direct path; wait for audio-out-params
        // to identify the concrete output mode instead of calling it PCM soft decode.
        if (lower.startsWith("spdif_")) {
            return AudioPlaybackDiagnostics.DecodeMode.UNKNOWN;
        }
        // Once mpv exposes a concrete non-MediaCodec audio decoder, it is the
        // FFmpeg software path (including codec-specific lavc decoder names).
        return AudioPlaybackDiagnostics.DecodeMode.SOFTWARE;
    }

    private void resetVideoMetadataCache() {
        cachedVideoIntProperties.clear();
        cachedContainerFps = 0;
        cachedEstimatedVfFps = 0;
        cachedContentFrameRate = 0;
    }

    private void cacheObservedVideoProperty(String property, @Nullable Object value) {
        switch (property) {
            case "width", "height", "video-params/w", "video-params/h",
                    "video-params/dw", "video-params/dh", "video-out-params/w",
                    "video-out-params/h", "video-out-params/dw", "video-out-params/dh",
                    "current-tracks/video/demux-w", "current-tracks/video/demux-h" -> {
                if (value instanceof Number number) {
                    cachedVideoIntProperties.put(property, number.intValue());
                }
            }
            case "container-fps" -> cachedContainerFps = doubleValue(value, cachedContainerFps);
            case "estimated-vf-fps" -> cachedEstimatedVfFps = doubleValue(value, cachedEstimatedVfFps);
            default -> {
            }
        }
    }

    private int cachedVideoIntProperty(String property, int fallback) {
        Integer value = cachedVideoIntProperties.get(property);
        return value == null ? fallback : value;
    }

    private String stringValue(@Nullable Object value, String fallback) {
        return value instanceof String text && !TextUtils.isEmpty(text) ? text : fallback;
    }

    private String joinParts(String... values) {
        StringBuilder builder = new StringBuilder();
        if (values == null) return "";
        for (String value : values) {
            if (TextUtils.isEmpty(value)) continue;
            if (builder.length() > 0) builder.append(" / ");
            builder.append(value);
        }
        return builder.toString();
    }

    private String shortText(String value, int maxLength) {
        if (TextUtils.isEmpty(value) || maxLength <= 0 || value.length() <= maxLength) return value;
        return value.substring(0, maxLength - 1) + "...";
    }

    private String formatAvSync() {
        long ms = Math.round(cachedAvSyncSeconds * 1000.0);
        return "A-V " + ms + "ms";
    }

    private String formatDisplayFps() {
        if (cachedDisplayFps <= 0 && cachedEstimatedDisplayFps <= 0) return "";
        if (cachedDisplayFps > 0 && cachedEstimatedDisplayFps > 0 && Math.abs(cachedDisplayFps - cachedEstimatedDisplayFps) >= 0.01) {
            return "刷新 " + formatHz(cachedDisplayFps) + "/估" + formatHz(cachedEstimatedDisplayFps);
        }
        return "刷新 " + formatHz(cachedDisplayFps > 0 ? cachedDisplayFps : cachedEstimatedDisplayFps);
    }

    private String formatDroppedFrames() {
        long total = cachedDecoderDroppedFrames + cachedOutputDroppedFrames;
        if (total <= 0 && cachedMistimedFrames <= 0 && cachedDelayedFrames <= 0) return "";
        return joinParts(
                total > 0 ? "掉帧 dec " + cachedDecoderDroppedFrames + "/out " + cachedOutputDroppedFrames : "",
                cachedMistimedFrames > 0 ? "mistimed " + cachedMistimedFrames : "",
                cachedDelayedFrames > 0 ? "delayed " + cachedDelayedFrames : "");
    }

    private String formatDisplaySync() {
        return cachedDisplaySyncActive ? "display-sync 开" : "";
    }

    private String formatShader() {
        return lutShader == null ? "" : "shader 开";
    }

    private String formatHz(double value) {
        if (value <= 0) return "-";
        double rounded = Math.rint(value);
        if (Math.abs(value - rounded) < 0.01) return String.valueOf((long) rounded) + "Hz";
        return String.format(Locale.US, "%.2fHz", value);
    }

    private String firstNonEmpty(String... values) {
        if (values == null) return "";
        for (String value : values) {
            if (!TextUtils.isEmpty(value)) return value;
        }
        return "";
    }

    private String emptyDash(String value) {
        return TextUtils.isEmpty(value) ? "-" : value;
    }

    private boolean isConfiguredVulkan() {
        return TextUtils.equals(config.vo(), "gpu-next")
                && TextUtils.equals(config.gpuContext(), "androidvk")
                && TextUtils.equals(config.gpuApi(), "vulkan");
    }

    private boolean isRuntimeVulkan(String currentVo, String currentGpuContext, String gpuApi) {
        return containsIgnoreCase(currentGpuContext, "vk")
                || containsIgnoreCase(currentGpuContext, "vulkan")
                || containsIgnoreCase(gpuApi, "vulkan")
                || containsIgnoreCase(currentVo, "gpu-next") && isConfiguredVulkan();
    }

    private boolean containsIgnoreCase(String value, String needle) {
        return value != null && needle != null && value.toLowerCase(Locale.US).contains(needle.toLowerCase(Locale.US));
    }

    private void fail(Throwable e, int errorCode) {
        clearAdRecovery();
        hlsAdBoundary.clear();
        playerError = new PlaybackException(e.getMessage(), e, errorCode);
        endSeekBuffering("fail");
        playbackState = Player.STATE_IDLE;
        loading = false;
        fileLoaded = false;
        closeContentFds();
        mainHandler.removeCallbacks(endFileValidationRunnable);
        stopStateRefresh();
        if (MpvDiagnosticsPolicy.allowsDetailedDiagnostics(MpvDiagnosticsPolicy.Request.ERROR_DETAILED, SpiderDebug.isEnabled())) PlaybackTrace.log("mpv", playbackTraceId, "fail code=%d message=%s diagnostics=%s", errorCode, MpvDiagnosticsPolicy.redactSensitive(e.getMessage()), diagnosticSummary());
        invalidateState();
        stopMainThreadWatchdog();
    }

    private void maybeRetryDtsHdAsCore(String line) {
        if (!initialized || mediaItem == null || !loadStarted) return;
        if (!MpvDtsHdFallbackPolicy.shouldInspectAudioState(
                activeAudioSpdif, line, dtsHdCoreFallbackAttempted)) return;
        // firstNonEmpty(cached, query()) eagerly queried native code for every log
        // line, even with PCM output or a populated cache. Only a real DTS-HD
        // AudioTrack init failure may need a missing property, and only once.
        String audioFormat = TextUtils.isEmpty(cachedAudioFormat)
                ? stringProperty("audio-params/format", "") : cachedAudioFormat;
        String codecProfile = TextUtils.isEmpty(cachedAudioCodecProfile)
                ? stringProperty("current-tracks/audio/codec-profile", "") : cachedAudioCodecProfile;
        MpvDtsHdFallbackPolicy.Decision decision =
                MpvDtsHdFallbackPolicy.evaluate(activeAudioSpdif,
                        audioFormat, codecProfile, line,
                        dtsHdCoreFallbackAttempted);
        if (!decision.retry()) return;
        dtsHdCoreFallbackAttempted = true;
        boolean applied = setRuntimeStringChecked(
                "audio-spdif", decision.codecs());
        if (applied) {
            activeAudioSpdif = decision.codecs();
            dtsHdFallbackSourceTrack = selectedAudioTrackDiagnostics;
        }
        SpiderDebug.log("mpv-audio",
                "dts-hd fallback attempted=true applied=%s reason=%s format=%s profile=%s codecs=%s",
                applied, decision.reason(), audioFormat, codecProfile,
                applied ? activeAudioSpdif : "unchanged");
    }

    private void restoreConfiguredAudioSpdifForNewMedia() {
        if (!TextUtils.equals(activeAudioSpdif, config.audioSpdif())) {
            boolean restored = setRuntimeStringChecked(
                    "audio-spdif", config.audioSpdif());
            if (restored) activeAudioSpdif = config.audioSpdif();
            SpiderDebug.log("mpv-audio",
                    "dts-hd fallback reset restored=%s codecs=%s",
                    restored, restored ? activeAudioSpdif : "unchanged");
        }
        dtsHdCoreFallbackAttempted = false;
        dtsHdFallbackSourceTrack = AudioPlaybackDiagnostics.Track.empty();
    }

    private synchronized void appendSubtitleDiagnostic(String text) {
        if (subtitleDiagnosticFile == null) return;
        File parent = subtitleDiagnosticFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        String line = System.currentTimeMillis() + " " + text + "\n";
        try (OutputStream out = new FileOutputStream(subtitleDiagnosticFile, true)) {
            out.write(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
    }

    private String diagnosticSummary() {
        List<String> parts = new ArrayList<>();
        parts.add("trace=" + playbackTraceId);
        parts.add("source=" + MpvDiagnosticsPolicy.sourceSummary(currentPlayableUri));
        parts.add("hls=" + currentLikelyHls);
        parts.add("dash=" + currentLikelyDash);
        parts.add("loaded=" + fileLoaded);
        parts.add("started=" + loadStarted);
        parts.add("restart=" + playbackRestarted);
        parts.add("size=" + videoSize.width + "x" + videoSize.height);
        parts.add("position=" + cachedPositionMs);
        parts.add("duration=" + cachedDurationMs);
        parts.add("tracks=" + currentTracks.getGroups().size());
        // A failure report must not wait on the decoder that just failed.
        parts.add("audio-decoder=" + cachedAudioDecoder);
        parts.add("hwdec=" + cachedHwdecCurrent);
        parts.add("vo=" + cachedCurrentVo);
        parts.add("shader=" + (lutShader == null ? "-" : lutShader.diagnostics()));
        parts.add("end-file=" + endFileReasonName(lastEndFileReason) + "/" + mpvErrorName(lastEndFileError) + "(" + lastEndFileError + ")");
        if (!TextUtils.isEmpty(lastEndFileErrorText)) parts.add("end-file-text=" + MpvDiagnosticsPolicy.redactSensitive(lastEndFileErrorText));
        if (currentLikelyHls) parts.add("hls-proxy=" + hlsProxy.diagnostics());
        return String.join(" ", parts);
    }

    private String recentLogSuffix() {
        if (!TextUtils.isEmpty(lastFailureLog)) return ": " + lastFailureLog;
        if (recentLogs.isEmpty()) return "";
        return ": " + recentLogs.get(recentLogs.size() - 1);
    }

    private void applyShaderPipeline(boolean force) {
        if (!initialized) return;
        String target = lutShader == null ? "" : lutShader.getPath();
        if (!force && TextUtils.equals(appliedLutShaderPath, target)) return;
        if (!TextUtils.isEmpty(appliedLutShaderPath)) {
            String optionKey = MpvLutShader.getPreviewOptionKey(appliedLutShaderPath);
            if (!optionKey.isEmpty()) safeCommand(new String[]{"change-list", "glsl-shader-opts", "del", optionKey});
            safeCommand(new String[]{"change-list", "glsl-shaders", "remove", appliedLutShaderPath});
            SpiderDebug.log("mpv", "shader remove lut=%s", appliedLutShaderPath);
        }
        if (!TextUtils.isEmpty(target)) {
            if (lutShader != null && lutShader.isPreview()) setLutPreviewProgress(0f);
            safeCommand(new String[]{"change-list", "glsl-shaders", "append", target});
            SpiderDebug.log("mpv", "shader append lut=%s", target);
        }
        appliedLutShaderPath = target;
    }

    private void postToMain(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) runnable.run();
        else mainHandler.post(runnable);
    }

    private boolean shouldCollectDebugDetails() {
        return MpvDiagnosticsPolicy.allowsDetailedDiagnostics(MpvDiagnosticsPolicy.Request.DEBUG_LOG, SpiderDebug.isEnabled());
    }

    private boolean mpvTryCreate(Context appContext) {
        long startedAtMs = beginMpvNativeCall("lifecycle", "create");
        try {
            return MPVLib.tryCreate(appContext);
        } finally {
            endMpvNativeCall(startedAtMs, "lifecycle", "create");
        }
    }

    private void mpvInit() {
        long startedAtMs = beginMpvNativeCall("lifecycle", "init");
        try {
            MPVLib.initializeCreatedContext();
        } finally {
            endMpvNativeCall(startedAtMs, "lifecycle", "init");
        }
    }

    private void mpvDestroyCreatedContext() {
        long startedAtMs = beginMpvNativeCall("lifecycle", "destroy");
        try {
            MPVLib.destroyCreatedContext();
        } finally {
            endMpvNativeCall(startedAtMs, "lifecycle", "destroy");
        }
    }

    private int mpvSetOptionString(String property, String value) {
        long startedAtMs = beginMpvNativeCall("set-option", property);
        try {
            int result = MPVLib.setOptionString(property, value);
            if ("msg-level".equals(property) && result >= 0) diagnosticBaseMsgLevel = value;
            diagnostics.option(property, value, result, false);
            return result;
        } finally {
            endMpvNativeCall(startedAtMs, "set-option", property);
        }
    }

    private Integer mpvGetPropertyInt(String property) {
        if (propertySnapshot.contains(property)) return propertySnapshot.integer(property);
        long startedAtMs = beginMpvNativeCall("get-int", property);
        try {
            return MPVLib.getPropertyInt(property);
        } finally {
            endMpvNativeCall(startedAtMs, "get-int", property);
        }
    }

    private Double mpvGetPropertyDouble(String property) {
        if (propertySnapshot.contains(property)) return propertySnapshot.decimal(property);
        long startedAtMs = beginMpvNativeCall("get-double", property);
        try {
            return MPVLib.getPropertyDouble(property);
        } finally {
            endMpvNativeCall(startedAtMs, "get-double", property);
        }
    }

    private Boolean mpvGetPropertyBoolean(String property) {
        if (propertySnapshot.contains(property)) return propertySnapshot.flag(property);
        long startedAtMs = beginMpvNativeCall("get-boolean", property);
        try {
            return MPVLib.getPropertyBoolean(property);
        } finally {
            endMpvNativeCall(startedAtMs, "get-boolean", property);
        }
    }

    private String mpvGetPropertyString(String property) {
        if (propertySnapshot.contains(property)) return propertySnapshot.string(property);
        long startedAtMs = beginMpvNativeCall("get-string", property);
        try {
            return MPVLib.getPropertyString(property);
        } finally {
            endMpvNativeCall(startedAtMs, "get-string", property);
        }
    }

    private int mpvSetPropertyInt(String property, int value) {
        long startedAtMs = beginMpvNativeCall("set-int", property);
        try {
            int result = MPVLib.setPropertyInt(property, value);
            if (result >= 0) propertySnapshot.acceptedWrite(property, value);
            return result;
        } finally {
            endMpvNativeCall(startedAtMs, "set-int", property);
        }
    }

    private int mpvSetPropertyDouble(String property, double value) {
        long startedAtMs = beginMpvNativeCall("set-double", property);
        try {
            int result = MPVLib.setPropertyDouble(property, value);
            if (result >= 0) propertySnapshot.acceptedWrite(property, value);
            return result;
        } finally {
            endMpvNativeCall(startedAtMs, "set-double", property);
        }
    }

    private int mpvSetPropertyBoolean(String property, boolean value) {
        long startedAtMs = beginMpvNativeCall("set-boolean", property);
        try {
            int result = MPVLib.setPropertyBoolean(property, value);
            if (result >= 0) propertySnapshot.acceptedWrite(property, value);
            return result;
        } finally {
            endMpvNativeCall(startedAtMs, "set-boolean", property);
        }
    }

    private int mpvSetPropertyString(String property, String value) {
        long startedAtMs = beginMpvNativeCall("set-string", property);
        try {
            int result = MPVLib.setPropertyString(property, value);
            diagnostics.option(property, value, result, true);
            if (result >= 0) propertySnapshot.acceptedWrite(property, value);
            return result;
        } finally {
            endMpvNativeCall(startedAtMs, "set-string", property);
        }
    }

    private int mpvCommand(String[] command) {
        String target = command == null || command.length == 0 ? "unknown" : command[0];
        long startedAtMs = beginMpvNativeCall("command", target);
        boolean load = "loadfile".equals(target);
        var diagnosticLoad = load ? diagnostics.loadRequested(startedAtMs) : null;
        boolean returned = false;
        int result = -1;
        try {
            result = MPVLib.command(command);
            returned = true;
            if (!load) diagnostics.command(target, 0, result, "returned", startedAtMs < 0 ? -1 : SystemClock.elapsedRealtime() - startedAtMs);
            return result;
        } finally {
            if (diagnosticLoad != null) {
                if (returned) diagnostics.loadReturned(diagnosticLoad, result);
                else diagnostics.loadThrew(diagnosticLoad);
            }
            endMpvNativeCall(startedAtMs, "command", target);
        }
    }

    private int mpvEnqueueCommand(long requestId, String[] command) {
        String target = command == null || command.length == 0 ? "unknown" : command[0];
        long startedAtMs = beginMpvNativeCall("enqueue-command", target);
        try {
            int result = MPVLib.enqueueCommand(requestId, command);
            diagnostics.command(target, requestId, result, "submitted", startedAtMs < 0 ? -1 : SystemClock.elapsedRealtime() - startedAtMs);
            return result;
        } finally {
            endMpvNativeCall(startedAtMs, "enqueue-command", target);
        }
    }

    private int mpvObserveProperty(String property, int format) {
        long startedAtMs = beginMpvNativeCall("observe", property);
        try {
            int result = MPVLib.observeProperty(property, format);
            propertySnapshot.diagnosticRegister(property, result);
            diagnostics.registration(property, format, result);
            return result;
        } finally {
            endMpvNativeCall(startedAtMs, "observe", property);
        }
    }

    private void mpvAttachSurface(Surface target) {
        long startedAtMs = beginMpvNativeCall("surface", "attach-video");
        try {
            MPVLib.attachSurface(target);
        } finally {
            endMpvNativeCall(startedAtMs, "surface", "attach-video");
        }
    }

    private void mpvDetachSurface() {
        long startedAtMs = beginMpvNativeCall("surface", "detach-video");
        try {
            MPVLib.detachSurface();
        } finally {
            endMpvNativeCall(startedAtMs, "surface", "detach-video");
        }
    }

    private void mpvDetachOsdSurface() {
        long startedAtMs = beginMpvNativeCall("surface", "detach-osd");
        try {
            MPVLib.detachOsdSurface();
        } finally {
            endMpvNativeCall(startedAtMs, "surface", "detach-osd");
        }
    }

    private int mpvEnqueueOsdSurface(long requestId, @Nullable Surface target) {
        String operation = target == null ? "detach-osd-async" : "attach-osd-async";
        long startedAtMs = beginMpvNativeCall("surface", operation);
        try {
            return MPVLib.enqueueOsdSurface(requestId, target);
        } finally {
            endMpvNativeCall(startedAtMs, "surface", operation);
        }
    }

    private void setOption(String name, String value) {
        if (value == null) value = "";
        try {
            mpvSetOptionString(name, value);
        } catch (Throwable ignored) {
        }
    }

    private void syncDiagnosticLogLevel() {
        if (!com.github.catvod.crawler.DebugLogStore.isEnabled()) diagnostics.felBindProbe().cancel();
        if (!initialized || released) return;
        boolean enabled = SpiderDebug.isEnabled();
        boolean deep = enabled && diagnostics.depthActive();
        int categories = com.github.catvod.crawler.DebugLogStore.categories();
        if (enabled == diagnosticLogLevelApplied && (!enabled || deep == diagnosticDepthApplied && categories == diagnosticCategoriesApplied)
                || diagnosticBaseMsgLevel == null) return;
        String value = enabled ? MpvDiagnosticsPolicy.diagnosticLogLevel(diagnosticBaseMsgLevel, categories, deep) : diagnosticBaseMsgLevel;
        // A diagnostic-only option write on the existing owner looper; never a synchronous query.
        String previous = diagnosticAppliedMsgLevel;
        diagnosticAppliedMsgLevel = value;
        if (setRuntimeStringChecked("msg-level", value)) {
            diagnosticLogLevelApplied = enabled; diagnosticDepthApplied = deep; diagnosticCategoriesApplied = categories;
        }
        else diagnosticAppliedMsgLevel = previous;
    }

    private void setRuntimeString(String name, String value) {
        setRuntimeStringChecked(name, value);
    }

    private boolean setRuntimeStringChecked(String name, String value) {
        if (value == null) value = "";
        if (!initialized) return false;
        try {
            return mpvSetPropertyString(name, value) >= 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void observe(String property, int format) {
        propertySnapshot.register(property);
        if (!observedPropertyNames.add(property)) return;
        try {
            mpvObserveProperty(property, format);
        } catch (Throwable ignored) {
            observedPropertyNames.remove(property);
        }
    }

    private void safeSetPropertyBoolean(String property, boolean value) {
        try {
            mpvSetPropertyBoolean(property, value);
        } catch (Throwable ignored) {
        }
    }

    private void applyTextOffset() {
        if (initialized) safeSetPropertyDouble("sub-delay", textOffsetMs / SECONDS_TO_MS);
    }

    private void applyAudioOffset() {
        if (initialized) safeSetPropertyDouble("audio-delay", audioOffsetMs / SECONDS_TO_MS);
    }

    private void applyVideoAspect() {
        if (!initialized) return;
        safeSetPropertyString("video-aspect-override", videoAspectRatio > 0f && !stretchVideo ? String.format(Locale.US, "%.6f", videoAspectRatio) : "no");
        safeSetPropertyString("keepaspect", stretchVideo ? "no" : "yes");
    }

    private void applySubtitleStyle() {
        if (!initialized) return;
        CaptionStyle style = captionStyle();
        safeSetPropertyDouble("sub-scale", subtitleScale());
        safeSetPropertyDouble("sub-pos", subtitlePosition());
        safeSetPropertyString("sub-font", style.font);
        safeSetPropertyString("sub-bold", style.bold ? "yes" : "no");
        safeSetPropertyString("sub-italic", style.italic ? "yes" : "no");
        safeSetPropertyString("sub-color", mpvColor(style.foreground));
        safeSetPropertyString("sub-border-color", mpvColor(style.edge));
        safeSetPropertyString("sub-shadow-color", mpvColor(style.back));
        safeSetPropertyString("sub-back-color", mpvColor(style.back));
        safeSetPropertyString("sub-border-style", style.borderStyle);
        safeSetPropertyDouble("sub-border-size", style.borderSize);
        safeSetPropertyDouble("sub-shadow-offset", style.shadowOffset);
        // sub-* supplies the plain-text/default caption style. ASS keeps its own
        // font/style under sub-ass-override=scale; writing FontName through
        // sub-ass-style-overrides would override every script's named styles.
        // Leave explicit mpv.conf/Lua overrides under their existing ownership.
    }

    private double subtitleScale() {
        if (subtitleTextSize <= 0) return 1.0;
        return Math.max(0.5, Math.min(2.5, subtitleTextSize / DEFAULT_SUBTITLE_TEXT_SIZE_FRACTION));
    }

    private double subtitlePosition() {
        return Math.max(0, Math.min(150, 100.0 - subtitlePosition * 100.0));
    }

    private CaptionStyle captionStyle() {
        if (!PlayerSetting.isCaption()) return defaultCaptionStyle();
        try {
            CaptioningManager manager = (CaptioningManager) context.getSystemService(Context.CAPTIONING_SERVICE);
            CaptioningManager.CaptionStyle style = manager == null ? null : manager.getUserStyle();
            if (style == null) return defaultCaptionStyle();
            int foreground = style.hasForegroundColor() ? style.foregroundColor : Color.WHITE;
            int background = style.hasBackgroundColor() ? style.backgroundColor : Color.TRANSPARENT;
            int edge = style.hasEdgeColor() ? style.edgeColor : Color.BLACK;
            int edgeType = style.hasEdgeType() ? style.edgeType : CaptioningManager.CaptionStyle.EDGE_TYPE_OUTLINE;
            Typeface typeface = style.getTypeface();
            String font = captionFont(typeface);
            boolean bold = typeface != null && typeface.isBold();
            boolean italic = typeface != null && typeface.isItalic();
            return switch (edgeType) {
                case CaptioningManager.CaptionStyle.EDGE_TYPE_NONE -> captionStyle(font, bold, italic, foreground, edge, background, Color.TRANSPARENT, 0.0, 0.0);
                case CaptioningManager.CaptionStyle.EDGE_TYPE_DROP_SHADOW -> captionStyle(font, bold, italic, foreground, edge, background, edge, 0.0, 2.0);
                case CaptioningManager.CaptionStyle.EDGE_TYPE_RAISED, CaptioningManager.CaptionStyle.EDGE_TYPE_DEPRESSED -> captionStyle(font, bold, italic, foreground, edge, background, edge, 1.0, 1.0);
                default -> captionStyle(font, bold, italic, foreground, edge, background, Color.TRANSPARENT, 3.0, 0.0);
            };
        } catch (Throwable ignored) {
            return defaultCaptionStyle();
        }
    }

    private CaptionStyle captionStyle(String font, boolean bold, boolean italic, int foreground, int edge, int background, int shadow, double borderSize, double shadowOffset) {
        boolean hasBackground = Color.alpha(background) > 0;
        return new CaptionStyle(font, bold, italic, foreground, edge, hasBackground ? background : shadow, hasBackground ? "background-box" : "outline-and-shadow", borderSize, hasBackground ? 2.0 : shadowOffset);
    }

    private CaptionStyle defaultCaptionStyle() {
        return new CaptionStyle("sans-serif", false, false, Color.WHITE, Color.BLACK, Color.TRANSPARENT, "outline-and-shadow", 3.0, 0.0);
    }

    private String captionFont(@Nullable Typeface typeface) {
        if (typeface == null || Typeface.DEFAULT.equals(typeface) || Typeface.SANS_SERIF.equals(typeface)) return "sans-serif";
        if (Typeface.SERIF.equals(typeface)) return "serif";
        if (Typeface.MONOSPACE.equals(typeface)) return "monospace";
        String value = typeface.toString().toLowerCase(Locale.US);
        if (value.contains("mono")) return "monospace";
        if (value.contains("serif")) return "serif";
        return "sans-serif";
    }

    private String mpvColor(int color) {
        return String.format(Locale.US, "%.4f/%.4f/%.4f/%.4f", Color.red(color) / 255.0, Color.green(color) / 255.0, Color.blue(color) / 255.0, Color.alpha(color) / 255.0);
    }

    private void safeSetPropertyDouble(String property, double value) {
        try {
            mpvSetPropertyDouble(property, value);
        } catch (Throwable ignored) {
        }
    }

    private void safeSetPropertyInt(String property, int value) {
        try {
            mpvSetPropertyInt(property, value);
        } catch (Throwable ignored) {
        }
    }

    private void safeSetPropertyString(String property, String value) {
        try {
            mpvSetPropertyString(property, value);
        } catch (Throwable ignored) {
        }
    }

    private void safeCommand(String[] command) {
        try {
            mpvCommand(command);
        } catch (Throwable ignored) {
        }
    }

    private boolean enqueueMpvCommand(String... command) {
        if (!initialized) return false;
        long requestId = NATIVE_REQUEST_IDS.getAndIncrement();
        if (requestId <= 0) {
            NATIVE_REQUEST_IDS.compareAndSet(requestId + 1, 2);
            requestId = 1;
        }
        try {
            int result = mpvEnqueueCommand(requestId, command);
            if (result >= MPVLib.MpvError.MPV_ERROR_SUCCESS) return true;
            Log.e(TAG, "Unable to enqueue mpv command request=" + requestId + " error=" + result);
        } catch (Throwable e) {
            Log.e(TAG, "Unable to enqueue mpv command request=" + requestId, e);
        }
        return false;
    }

    private void closeContentFds() {
        if (contentFds.isEmpty()) return;
        for (ParcelFileDescriptor fd : contentFds) {
            try {
                fd.close();
            } catch (IOException ignored) {
            }
        }
        contentFds.clear();
    }

    private void closeIsoSession() {
        if (TextUtils.isEmpty(currentIsoUri)) return;
        if (isoMetadataListenerSessionId > 0) {
            IsoSessionManager.removeTrackMetadataListener(isoMetadataListenerSessionId, isoTrackMetadataReadyListener);
            isoMetadataListenerSessionId = -1;
        }
        IsoSessionManager.closeUri(currentIsoUri);
        currentIsoUri = null;
        discMenuAvailable = false;
        discNavigationActive = false;
        mainHandler.removeCallbacks(discRebufferRunnable);
        discRebufferTracker.reset();
        discInputQuietUntilMs = 0;
        setDiscMenuActive(false);
        isoTrackListDumped = false;
    }

    private void attachIsoTrackMetadataListener() {
        long sessionId = IsoSessionManager.parseId(currentIsoUri);
        if (sessionId <= 0) return;
        if (isoMetadataListenerSessionId > 0) {
            IsoSessionManager.removeTrackMetadataListener(isoMetadataListenerSessionId, isoTrackMetadataReadyListener);
        }
        isoMetadataListenerSessionId = sessionId;
        IsoSessionManager.addTrackMetadataListener(sessionId, isoTrackMetadataReadyListener);
    }

    private void onIsoTrackMetadataReady() {
        long sessionId = isoMetadataListenerSessionId;
        mainHandler.post(() -> {
            if (released || sessionId <= 0 || sessionId != IsoSessionManager.parseId(currentIsoUri)) return;
            SpiderDebug.log("mpv", "iso track metadata ready session=%d", sessionId);
            refreshTracks();
            invalidateState();
        });
    }

    private boolean isLikelyIso(MediaItem item, String uri) {
        if (item != null && item.localConfiguration != null) {
            String mime = item.localConfiguration.mimeType;
            if ("video/x-iso".equalsIgnoreCase(mime)
                    || "application/x-iso9660-image".equalsIgnoreCase(mime)
                    || "application/x-iso9660".equalsIgnoreCase(mime)) return true;
        }
        String lower = uri == null ? "" : uri.toLowerCase(Locale.US);
        try {
            String path = Uri.parse(uri).getPath();
            if (path != null && path.toLowerCase(Locale.US).endsWith(".iso")) return true;
        } catch (Throwable ignored) {
        }
        if (lower.contains(".iso?") || lower.contains("%2eiso")) return true;
        CharSequence title = item == null ? null : item.mediaMetadata.title;
        return title != null && title.toString().trim().toLowerCase(Locale.US).endsWith(".iso");
    }

    private void logSourceDiagnostics(MediaItem item, String uri, Map<String, String> headers) {
        if (!shouldCollectDebugDetails()) return;
        String scheme = "";
        boolean loopback = false;
        boolean pathIso = false;
        try {
            Uri parsed = Uri.parse(uri);
            scheme = String.valueOf(parsed.getScheme());
            String host = String.valueOf(parsed.getHost());
            loopback = "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "::1".equals(host);
            String path = parsed.getPath();
            pathIso = path != null && path.toLowerCase(Locale.US).endsWith(".iso");
        } catch (Throwable ignored) {
        }
        String mime = item != null && item.localConfiguration != null ? item.localConfiguration.mimeType : null;
        String mediaId = item == null ? null : item.mediaId;
        CharSequence title = item == null ? null : item.mediaMetadata.title;
        PlaybackTrace.log("mpv", playbackTraceId, "source diagnostic scheme=" + scheme
                + " loopback=" + loopback
                + " urlLen=" + (uri == null ? 0 : uri.length())
                + " pathIso=" + pathIso
                + " mime=" + mime
                + " mediaIdLen=" + (mediaId == null ? 0 : mediaId.length())
                + " mediaIdIso=" + containsIso(mediaId)
                + " titleIso=" + containsIso(title == null ? null : title.toString())
                + " headers=" + (headers == null ? 0 : headers.size()));
    }

    private boolean containsIso(String value) {
        return value != null && value.toLowerCase(Locale.US).contains(".iso");
    }

    private boolean isOpaqueLocalProxy(String uri) {
        try {
            Uri parsed = Uri.parse(uri);
            String host = parsed.getHost();
            return ("http".equalsIgnoreCase(parsed.getScheme()) || "https".equalsIgnoreCase(parsed.getScheme()))
                    && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host) || "::1".equals(host));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean shouldProbeOpaqueIso(MediaItem item, String uri) {
        if (!isOpaqueLocalProxy(uri)) return false;
        if (containsIso(uri)) return true;
        if (item == null) return false;
        if (containsIso(item.mediaId)) return true;
        CharSequence title = item.mediaMetadata.title;
        return title != null && containsIso(title.toString());
    }

    private void copySupportAssets() throws IOException {
        copyAsset("cacert.pem", config.caFile());
        MpvFontConfig.write(config.configDir(), config.cacheDir());
    }

    private void copyAsset(String name, File outFile) throws IOException {
        AssetManager assets = context.getAssets();
        try (InputStream in = assets.open(name, AssetManager.ACCESS_STREAMING)) {
            long size = in.available();
            if (outFile.length() == size && size > 0) return;
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("Unable to create " + parent);
            try (OutputStream out = new FileOutputStream(outFile)) {
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            }
        }
    }

    private final class TrackInfo {
        final int type;
        final String id;
        final int demuxId;
        final int srcId;
        final String title;
        final String lang;
        final String codec;
        final String decoder;
        final int dolbyVisionProfile;
        final int dolbyVisionLevel;
        final int sourceDolbyVisionProfile;
        final int sourceDolbyVisionLevel;
        final boolean selected;
        final int width;
        final int height;
        final float frameRate;
        final int sampleRate;
        final int channels;
        final int bitrate;
        final int hlsBitrate;
        final ColorInfo colorInfo;

        TrackInfo(int type, String id, int demuxId, int srcId, String title,
                  String lang, String codec, String decoder,
                  int dolbyVisionProfile, int dolbyVisionLevel,
                  int sourceDolbyVisionProfile, int sourceDolbyVisionLevel,
                  boolean selected, int width, int height, float frameRate,
                  int sampleRate, int channels, int bitrate, int hlsBitrate,
                  @Nullable ColorInfo colorInfo) {
            this.type = type;
            this.id = id;
            this.demuxId = demuxId;
            this.srcId = srcId;
            this.title = title;
            this.lang = lang;
            this.codec = codec;
            this.decoder = decoder;
            this.dolbyVisionProfile = dolbyVisionProfile;
            this.dolbyVisionLevel = dolbyVisionLevel;
            this.sourceDolbyVisionProfile = sourceDolbyVisionProfile;
            this.sourceDolbyVisionLevel = sourceDolbyVisionLevel;
            this.selected = selected;
            this.width = width;
            this.height = height;
            this.frameRate = frameRate;
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.bitrate = bitrate;
            this.hlsBitrate = hlsBitrate;
            this.colorInfo = colorInfo;
        }

        Format toFormat() {
            String label = TextUtils.isEmpty(title) ? (TextUtils.isEmpty(lang) ? trackLabel() : null) : title;
            Format.Builder builder = new Format.Builder()
                    .setId(type + ":" + id)
                    .setLabel(label)
                    .setCodecs(TextUtils.isEmpty(codec) ? null : codec)
                    .setLanguage(TextUtils.isEmpty(lang) ? null : lang)
                    .setSampleMimeType(sampleMimeType(this));
            if (width > 0) builder.setWidth(width);
            if (height > 0) builder.setHeight(height);
            if (frameRate > 0) builder.setFrameRate(frameRate);
            if (colorInfo != null) builder.setColorInfo(colorInfo);
            if (sampleRate > 0) builder.setSampleRate(sampleRate);
            if (channels > 0) builder.setChannelCount(channels);
            if (bitrate > 0) builder.setAverageBitrate(bitrate);
            return builder.build();
        }

        VideoTrackDiagnostics toVideoTrackDiagnostics() {
            int sourceProfile = sourceDolbyVisionProfile > 0
                    ? sourceDolbyVisionProfile : dolbyVisionProfile;
            int sourceLevel = sourceDolbyVisionProfile > 0
                    ? sourceDolbyVisionLevel : dolbyVisionLevel;
            return new VideoTrackDiagnostics(
                    sourceCodecs(sourceProfile, sourceLevel),
                    dolbyVisionProfile, dolbyVisionLevel,
                    sourceProfile, sourceLevel,
                    codec, decoder, colorInfo);
        }

        AudioPlaybackDiagnostics.Track toAudioPlaybackTrack(String profile) {
            return AudioPlaybackDiagnostics.track(codec, title, profile,
                    sampleMimeType(this), channels, sampleRate, lang, bitrate);
        }

        private String sourceCodecs(int profile, int level) {
            if (profile <= 0) return codec;
            String value = String.format(Locale.US, "dvhe.%02d", profile);
            return level >= 0
                    ? value + String.format(Locale.US, ".%02d", level)
                    : value;
        }

        private String trackLabel() {
            String prefix = switch (type) {
                case C.TRACK_TYPE_VIDEO -> "Video";
                case C.TRACK_TYPE_AUDIO -> "Audio";
                case C.TRACK_TYPE_TEXT -> "Subtitle";
                default -> "Track";
            };
            return prefix + " " + id;
        }
    }

    public record VideoTrackDiagnostics(
            String sourceCodecs,
            int dolbyVisionProfile,
            int dolbyVisionLevel,
            int sourceDolbyVisionProfile,
            int sourceDolbyVisionLevel,
            String decodedCodec,
            String decoderName,
            @Nullable ColorInfo outputColorInfo) {

        public VideoTrackDiagnostics {
            sourceCodecs = sourceCodecs == null ? "" : sourceCodecs;
            decodedCodec = decodedCodec == null ? "" : decodedCodec;
            decoderName = decoderName == null ? "" : decoderName;
        }

        public VideoTrackDiagnostics(
                String sourceCodecs,
                int dolbyVisionProfile,
                int dolbyVisionLevel,
                String decodedCodec,
                String decoderName,
                @Nullable ColorInfo outputColorInfo) {
            this(sourceCodecs, dolbyVisionProfile, dolbyVisionLevel,
                    dolbyVisionProfile, dolbyVisionLevel,
                    decodedCodec, decoderName, outputColorInfo);
        }

        public boolean hasDolbyVisionSource() {
            return sourceDolbyVisionProfile > 0;
        }

        public static VideoTrackDiagnostics empty() {
            return new VideoTrackDiagnostics("", C.INDEX_UNSET, C.INDEX_UNSET,
                    C.INDEX_UNSET, C.INDEX_UNSET, "", "", null);
        }
    }

    private record CaptionStyle(String font, boolean bold, boolean italic, int foreground, int edge, int back, String borderStyle, double borderSize, double shadowOffset) {
    }
}
