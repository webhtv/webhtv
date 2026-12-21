package com.fongmi.android.tv.player.exo;

import android.content.Context;
import android.media.MediaFormat;
import android.os.Handler;
import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.drm.DrmSession;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;

/** Re-announces only the audio format to Media3's existing bypass drain/reinitialize path. */
public final class ExoSpeedAudioRenderer extends MediaCodecAudioRenderer {
    public static final int MSG_SET_AUDIO_SPEED = 10001;

    public interface Listener {
        void onReady(ExoAudioSpeedTransition.Request request);
        void onUnavailable(ExoAudioSpeedTransition.Request request);
    }

    private final ExoCompressedAudioDirectPolicy policy;
    private final MediaCodecSelector selector;
    @Nullable private Format currentFormat;
    @Nullable private DrmSession retainedDrmSession;
    @Nullable private ExoAudioSpeedTransition.Request speedRequest;
    @Nullable private volatile Listener speedListener;
    private volatile boolean compressedOutputActive;
    private volatile boolean changingToPcm;

    public ExoSpeedAudioRenderer(Context context, MediaCodecAdapter.Factory adapterFactory,
            MediaCodecSelector selector, boolean enableDecoderFallback, @Nullable Handler handler,
            @Nullable AudioRendererEventListener listener, AudioSink sink,
            ExoCompressedAudioDirectPolicy policy) {
        super(context, adapterFactory, selector, enableDecoderFallback, handler, listener, sink);
        this.selector = selector;
        this.policy = policy;
        policy.registerSpeedAudioRenderer(this);
    }

    public void setSpeedListener(@Nullable Listener listener) {
        speedListener = listener;
    }

    public boolean needsPcmTransition() {
        return compressedOutputActive || changingToPcm;
    }

    @Override
    public void handleMessage(int type, @Nullable Object payload) throws ExoPlaybackException {
        if (type != MSG_SET_AUDIO_SPEED) {
            super.handleMessage(type, payload);
            return;
        }
        ExoAudioSpeedTransition.Request request = (ExoAudioSpeedTransition.Request) payload;
        if (!request.isCurrent()) return;
        speedRequest = request;
        policy.setPlaybackSpeed(request.parameters().speed);
        if (changingToPcm) return;
        if (!compressedOutputActive || Math.abs(request.parameters().speed - 1f) < 0.001f) {
            setPlaybackParameters(request.parameters());
            notifyReady();
            return;
        }
        if (currentFormat == null) {
            rejectRequest();
            return;
        }
        policy.setPcmSpeedTransitionPending(true);
        try {
            boolean secure = retainedDrmSession != null
                    && retainedDrmSession.requiresSecureDecoder(currentFormat.sampleMimeType);
            if (getDecoderInfos(selector, currentFormat, secure).isEmpty()) {
                rejectRequest();
                return;
            }
        } catch (MediaCodecUtil.DecoderQueryException error) {
            rejectRequest();
            return;
        }
        changingToPcm = true;
        FormatHolder holder = new FormatHolder();
        holder.format = currentFormat;
        holder.drmSession = retainedDrmSession;
        super.onInputFormatChanged(holder);
    }

    @Override
    @Nullable
    protected DecoderReuseEvaluation onInputFormatChanged(FormatHolder holder)
            throws ExoPlaybackException {
        currentFormat = holder.format;
        DrmSession.replaceSession(retainedDrmSession, holder.drmSession);
        retainedDrmSession = holder.drmSession;
        DecoderReuseEvaluation evaluation = super.onInputFormatChanged(holder);
        updateCompressedOutputState(currentFormat);
        return evaluation;
    }

    @Override
    protected void onCodecInitialized(String name, MediaCodecAdapter.Configuration configuration,
            long initializedTimestampMs, long initializationDurationMs) {
        super.onCodecInitialized(name, configuration, initializedTimestampMs, initializationDurationMs);
        updateCompressedOutputState(currentFormat);
    }

    private void updateCompressedOutputState(@Nullable Format format) {
        MediaCodecInfo info = getCodecInfo();
        compressedOutputActive = format != null && !MimeTypes.AUDIO_RAW.equals(format.sampleMimeType)
                && (isBypassEnabled() || (info != null && MimeTypes.AUDIO_RAW.equals(info.mimeType)));
    }

    @Override
    protected DecoderReuseEvaluation canReuseCodec(MediaCodecInfo info, Format oldFormat,
            Format newFormat, boolean adaptive) {
        if (changingToPcm && MimeTypes.AUDIO_RAW.equals(info.mimeType)
                && !MimeTypes.AUDIO_RAW.equals(newFormat.sampleMimeType)) {
            return new DecoderReuseEvaluation(info.name, oldFormat, newFormat,
                    DecoderReuseEvaluation.REUSE_RESULT_NO,
                    DecoderReuseEvaluation.DISCARD_REASON_APP_OVERRIDE);
        }
        return super.canReuseCodec(info, oldFormat, newFormat, adaptive);
    }

    @Override
    protected void onOutputFormatChanged(Format format, @Nullable MediaFormat mediaFormat)
            throws ExoPlaybackException {
        super.onOutputFormatChanged(format, mediaFormat);
        updateCompressedOutputState(format);
        if (changingToPcm && !compressedOutputActive) {
            changingToPcm = false;
            policy.setPcmSpeedTransitionPending(false);
            // The sink may still drain its old output, but pending PCM prevents applying the
            // encoded/default processor rate again. Store the latest rate before returning to render.
            if (speedRequest != null && speedRequest.isCurrent())
                setPlaybackParameters(speedRequest.parameters());
            notifyReady();
        }
    }

    private void notifyReady() {
        ExoAudioSpeedTransition.Request request = speedRequest;
        speedRequest = null;
        Listener listener = speedListener;
        if (request != null && request.isCurrent() && listener != null) listener.onReady(request);
    }

    private void rejectRequest() {
        policy.setPcmSpeedTransitionPending(false);
        ExoAudioSpeedTransition.Request request = speedRequest;
        if (request != null && request.isCurrent())
            policy.setPlaybackSpeed(getPlaybackParameters().speed);
        speedRequest = null;
        Listener listener = speedListener;
        if (request != null && request.isCurrent() && listener != null) listener.onUnavailable(request);
    }

    @Override
    protected void onDisabled() {
        rejectRequest();
        changingToPcm = false;
        compressedOutputActive = false;
        currentFormat = null;
        DrmSession.replaceSession(retainedDrmSession, null);
        retainedDrmSession = null;
        super.onDisabled();
    }

    @Override
    protected void onRelease() {
        speedListener = null;
        speedRequest = null;
        policy.releaseSpeedAudioRenderer(this);
        DrmSession.replaceSession(retainedDrmSession, null);
        retainedDrmSession = null;
        super.onRelease();
    }
}
