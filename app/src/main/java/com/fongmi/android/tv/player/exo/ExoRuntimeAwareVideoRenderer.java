package com.fongmi.android.tv.player.exo;

import android.content.Context;
import android.os.Handler;

import androidx.media3.common.Format;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.List;

/** MediaCodec renderer that removes only exact, observed runtime-blacklisted combinations. */
final class ExoRuntimeAwareVideoRenderer extends MediaCodecVideoRenderer {

    private final ExoDecoderRuntimeSession runtimeSession;
    private final ExoDecoderRuntimeSession.OutputConfig output;
    private final ExoDiagnosticCollector diagnostics;

    ExoRuntimeAwareVideoRenderer(
            Context context,
            MediaCodecAdapter.Factory codecAdapterFactory,
            MediaCodecSelector mediaCodecSelector,
            long allowedJoiningTimeMs,
            boolean enableDecoderFallback,
            Handler eventHandler,
            VideoRendererEventListener eventListener,
            ExoDecoderRuntimeSession runtimeSession,
            ExoDecoderRuntimeSession.OutputConfig output,
            ExoFrameSchedulingExperimentPolicy.Decision
                    frameSchedulingDecision, ExoDiagnosticCollector diagnostics) {
        super(builder(
                context,
                codecAdapterFactory,
                mediaCodecSelector,
                allowedJoiningTimeMs,
                enableDecoderFallback,
                eventHandler,
                eventListener,
                frameSchedulingDecision));
        this.runtimeSession = runtimeSession;
        this.output = output;
        this.diagnostics = diagnostics;
    }

    @Override
    public String getName() {
        return "MediaCodecVideoRenderer-RuntimeProfile";
    }

    /**
     * 真正初始化的解码器名只有这里能拿到；日志里此前一律是 RuntimeProfile 这个假名，
     * 无法判断「最终跑的是哪颗 codec、初始化耗时多少、用的什么尺寸」。
     */
    @Override
    protected void onCodecInitialized(String name, MediaCodecAdapter.Configuration configuration,
            long initializedTimestampMs, long initializationDurationMs) {
        super.onCodecInitialized(name, configuration, initializedTimestampMs, initializationDurationMs);
        if (!SpiderDebug.isEnabled()) return;
        Format format = null;
        try {
            format = configuration == null ? null : configuration.format;
        } catch (Throwable ignored) {
        }
        SpiderDebug.log("exo-codec-init",
                "decoder=%s size=%dx%d@%.2f mime=%s tunneling=%s initMs=%d",
                name,
                format == null ? 0 : format.width,
                format == null ? 0 : format.height,
                format == null ? 0f : format.frameRate,
                format == null ? "-" : format.sampleMimeType,
                output.tunneling(),
                initializationDurationMs);
    }

    @Override
    protected List<MediaCodecInfo> getDecoderInfos(
            MediaCodecSelector selector,
            Format format,
            boolean secure) throws MediaCodecUtil.DecoderQueryException {
        return filter(super.getDecoderInfos(selector, format, secure), format, secure);
    }

    private List<MediaCodecInfo> filter(
            List<MediaCodecInfo> infos,
            Format format,
            boolean secure) {
        if (infos == null || infos.isEmpty()) return List.of();
        List<MediaCodecInfo> allowed = new ArrayList<>(infos.size());
        long nowEpochMs = System.currentTimeMillis();
        for (MediaCodecInfo info : infos) {
            boolean excluded = info == null || runtimeSession.shouldExclude(
                    info.name, format, secure, output, nowEpochMs);
            if (info != null && diagnostics != null) diagnostics.log.emit("video.candidates", "runtime-profile-selector", e -> e
                    .observed("decoderName", info.name).observed("accepted", !excluded)
                    .observed("reason", excluded ? "existing-runtime-profile-exclusion" : "runtime-profile-allowed"));
            if (excluded) {
                continue;
            }
            allowed.add(info);
        }
        if (SpiderDebug.isEnabled()) {
            StringBuilder kept = new StringBuilder();
            StringBuilder dropped = new StringBuilder();
            for (MediaCodecInfo info : infos) {
                if (info == null) continue;
                boolean excluded = !allowed.contains(info);
                StringBuilder target = excluded ? dropped : kept;
                if (target.length() > 0) target.append(',');
                target.append(info.name);
            }
            SpiderDebug.log("exo-codec-filter",
                    "mime=%s size=%dx%d@%.2f secure=%s tunneling=%s kept=[%s] excluded=[%s]",
                    format.sampleMimeType, format.width, format.height, format.frameRate,
                    secure, output.tunneling(), kept, dropped);
        }
        ExoDiagnosticCodecAdapter.candidates(diagnostics, allowed, format.sampleMimeType, secure, output.tunneling(), "runtime-renderer-final-order");
        return allowed;
    }

    private static Builder builder(
            Context context,
            MediaCodecAdapter.Factory codecAdapterFactory,
            MediaCodecSelector mediaCodecSelector,
            long allowedJoiningTimeMs,
            boolean enableDecoderFallback,
            Handler eventHandler,
            VideoRendererEventListener eventListener,
            ExoFrameSchedulingExperimentPolicy.Decision
                    frameSchedulingDecision) {
        Builder builder = new Builder(context)
                .setCodecAdapterFactory(codecAdapterFactory)
                .setMediaCodecSelector(mediaCodecSelector)
                .setAllowedJoiningTimeMs(allowedJoiningTimeMs)
                // 实测机型（Redmi 8A / Android 10）：HEVC 首候选 qcom OMX 报 720p 上限，
                // 1080p 初始化 -49999 后整条轨直接落到软解；同机别的播放器能硬解 1080p。
                // 这里让媒体层继续尝试下一个平台候选，而不是一次失败就判死。
                .setEnableDecoderFallback(true)
                .setEventHandler(eventHandler)
                .setEventListener(eventListener)
                .setMaxDroppedFramesToNotify(
                        DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY);
        ExoFrameSchedulingRendererSettings.from(frameSchedulingDecision)
                .apply(builder);
        // One shared accessor: media3 defaults this to 15 ms, so only C.TIME_UNSET disables it.
        builder.experimentalSetLateThresholdToDropDecoderInputUs(
                ExoUtil.effectiveLateDropThresholdUs());
        return builder;
    }
}
