package com.fongmi.android.tv.player.exo;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.ContextWrapper;
import android.media.MediaCodec;
import android.media.MediaFormat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.util.Clock;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.RendererConfiguration;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.audio.*;
import androidx.media3.exoplayer.mediacodec.*;
import androidx.media3.exoplayer.source.SampleStream;
import java.lang.reflect.*;
import java.nio.ByteBuffer;
import java.util.Collections;
import org.junit.Test;

public class ExoSpeedAudioRendererTest {
    private static final int SPEED_MESSAGE = 10001;
    private static final Format AAC = new Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setCodecs("mp4a.40.2").setChannelCount(2).setSampleRate(48000).build();

    @Test
    public void runningBypass_drainsAudioAndConfiguresPcmWithoutResettingStream() throws Exception {
        Fixture f = new Fixture();
        f.renderer.render(0, 0);
        assertTrue(bypass(f.renderer));
        assertEquals(0, f.encodedBytes);
        int flushes = f.flushes;
        f.policy.setPlaybackSpeed(3f);
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(3f));
        f.acceptEncoded = true;
        f.stream.samples = 1;
        for (int i = 0; i < 5 && f.pcmConfigurations == 0; i++) f.renderer.render(0, i);
        assertFalse("existing renderer must leave bypass", bypass(f.renderer));
        assertEquals(1, f.pcmConfigurations);
        assertEquals(4, f.encodedBytes);
        assertEquals(1, f.codecCreations);
        assertEquals(flushes, f.flushes);
        assertSame(f.stream, f.renderer.getStream());
        assertEquals(f.renderer.STATE_STARTED, f.renderer.getState());
        assertEquals(3f, f.renderer.getPlaybackParameters().speed, 0f);
        assertEquals(1, f.readyGeneration);
    }

    @Test
    public void releaseWhileBypassIsDraining_neverAppliesOldThreeX() throws Exception {
        Fixture f = new Fixture();
        f.renderer.render(0, 0);
        f.policy.setPlaybackSpeed(3f);
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(3f));
        f.policy.setPlaybackSpeed(1f);
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(1f));
        f.acceptEncoded = true;
        f.stream.samples = 1;
        for (int i = 0; i < 5 && f.pcmConfigurations == 0; i++) f.renderer.render(0, i);
        assertFalse(bypass(f.renderer));
        assertEquals(1, f.pcmConfigurations);
        assertEquals(1f, f.renderer.getPlaybackParameters().speed, 0f);
        assertFalse(f.appliedThreeX);
        assertEquals(2, f.readyGeneration);
    }

    @Test
    public void missingDecoder_rejectsWithoutChangingRateOrDrainingStream() throws Exception {
        Fixture f = new Fixture(false);
        f.renderer.render(0, 0);
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(3f));
        assertTrue(bypass(f.renderer));
        assertEquals(1, f.rejectedRequests);
        assertEquals(0, f.codecCreations);
        assertEquals(0, f.pcmConfigurations);
        assertEquals(1f, f.renderer.getPlaybackParameters().speed, 0f);
        assertSame(f.stream, f.renderer.getStream());
    }

    @Test
    public void staleRequestFromReplacedMedia_doesNotTouchRenderer() throws Exception {
        Fixture f = new Fixture();
        f.renderer.render(0, 0);
        ExoAudioSpeedTransition state = new ExoAudioSpeedTransition();
        ExoAudioSpeedTransition.Request old = state.request(new PlaybackParameters(3f));
        state.invalidate();
        f.renderer.handleMessage(SPEED_MESSAGE, old);
        assertTrue(bypass(f.renderer));
        assertEquals(0, f.codecCreations);
        assertEquals(0, f.readyGeneration);
        assertEquals(1f, f.renderer.getPlaybackParameters().speed, 0f);
    }

    @Test
    public void pcmRateChanges_doNotReinitializeOrForceOneXBackToBypass() throws Exception {
        Fixture f = new Fixture();
        f.renderer.render(0, 0);
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(3f));
        f.acceptEncoded = true;
        f.stream.samples = 1;
        for (int i = 0; i < 5 && f.pcmConfigurations == 0; i++) f.renderer.render(0, i);
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(1f));
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(2.5f));
        assertFalse(bypass(f.renderer));
        assertEquals(1, f.codecCreations);
        assertEquals(1, f.pcmConfigurations);
        assertEquals(2.5f, f.renderer.getPlaybackParameters().speed, 0f);
    }

    @Test
    public void decodedPcm_implementsThreeXWithSonicAndRestoresOneX() throws Exception {
        androidx.media3.common.audio.SonicAudioProcessor sonic = new androidx.media3.common.audio.SonicAudioProcessor();
        sonic.setSpeed(3f);
        sonic.configure(new androidx.media3.common.audio.AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT));
        sonic.flush(new androidx.media3.common.audio.AudioProcessor.StreamMetadata.Builder().build());
        ByteBuffer input = ByteBuffer.allocateDirect(48000 * 4).order(java.nio.ByteOrder.nativeOrder());
        while (input.hasRemaining()) input.putShort((short) 1000);
        input.flip();
        sonic.queueInput(input);
        sonic.queueEndOfStream();
        int outputFrames = sonic.getOutput().remaining() / 4;
        assertEquals(16000, outputFrames, 256);
        sonic.setSpeed(1f);
        sonic.flush(new androidx.media3.common.audio.AudioProcessor.StreamMetadata.Builder().build());
        assertFalse(sonic.isActive());
    }

    @Test
    public void capturedDrmReference_isReleasedAndRendererRegistrationDoesNotOutliveRelease() throws Exception {
        Fixture f = new Fixture();
        f.renderer.render(0, 0);
        int[] references = {0};
        androidx.media3.exoplayer.drm.DrmSession drm = (androidx.media3.exoplayer.drm.DrmSession)
                Proxy.newProxyInstance(androidx.media3.exoplayer.drm.DrmSession.class.getClassLoader(),
                        new Class<?>[]{androidx.media3.exoplayer.drm.DrmSession.class}, (p, m, a) -> {
                            if (m.getName().equals("acquire")) references[0]++;
                            if (m.getName().equals("release")) references[0]--;
                            return defaultValue(m.getReturnType());
                        });
        FormatHolder holder = new FormatHolder(); holder.format = AAC; holder.drmSession = drm;
        Method change = ExoSpeedAudioRenderer.class.getDeclaredMethod("onInputFormatChanged", FormatHolder.class);
        change.setAccessible(true); change.invoke(f.renderer, holder);
        assertEquals(2, references[0]);
        holder.drmSession = null;
        f.renderer.stop();
        f.renderer.disable();
        f.renderer.reset();
        f.renderer.release();
        assertEquals(0, references[0]);
        assertNull(f.policy.getSpeedAudioRenderer());
    }

    @Test
    public void speedChangeAfterFormatAdmissionBeforeFirstOutput_stillTransitionsAudioOnly() throws Exception {
        Fixture f = new Fixture();
        FormatHolder holder = new FormatHolder(); holder.format = AAC;
        Method change = ExoSpeedAudioRenderer.class.getDeclaredMethod("onInputFormatChanged", FormatHolder.class);
        change.setAccessible(true); change.invoke(f.renderer, holder);
        f.stream.formatSent = true;
        assertTrue(bypass(f.renderer));
        assertEquals(0, f.pcmConfigurations);
        assertTrue("engine must observe already-admitted bypass before output configuration",
                ((ExoSpeedAudioRenderer) f.renderer).needsPcmTransition());
        f.renderer.handleMessage(SPEED_MESSAGE, f.request(3f));
        for (int i = 0; i < 5 && f.pcmConfigurations == 0; i++) f.renderer.render(0, i);
        assertFalse(bypass(f.renderer));
        assertEquals(1, f.pcmConfigurations);
        assertEquals(0, f.encodedBytes);
        assertEquals(3f, f.renderer.getPlaybackParameters().speed, 0f);
    }

    private static boolean bypass(MediaCodecAudioRenderer renderer) throws Exception {
        Field field = MediaCodecRenderer.class.getDeclaredField("bypassEnabled");
        field.setAccessible(true);
        return field.getBoolean(renderer);
    }

    private static final class Fixture implements InvocationHandler {
        final ExoCompressedAudioDirectPolicy policy = new ExoCompressedAudioDirectPolicy(
                (format, attributes) -> AudioOffloadSupport.DEFAULT_UNSUPPORTED,
                (format, attributes) -> true, Clock.DEFAULT,
                config -> { throw new AudioOutputProvider.InitializationException(); });
        final Stream stream = new Stream();
        final ExoAudioSpeedTransition transition = new ExoAudioSpeedTransition();
        MediaCodecAudioRenderer renderer;
        PlaybackParameters parameters = PlaybackParameters.DEFAULT;
        boolean acceptEncoded, appliedThreeX;
        int encodedBytes, pcmConfigurations, codecCreations, flushes, rejectedRequests;
        long readyGeneration;

        Fixture() throws Exception { this(true); }

        Fixture(boolean decoderAvailable) throws Exception {
            Context context = allocate(TestContext.class);
            AudioSink sink = (AudioSink) Proxy.newProxyInstance(AudioSink.class.getClassLoader(),
                    new Class<?>[]{AudioSink.class}, this);
            MediaCodecSelector selector = (mime, secure, tunnel) -> decoderAvailable ? Collections.singletonList(
                    MediaCodecInfo.newInstance("test.aac", mime, mime, null,
                            false, true, false, false, false)) : Collections.emptyList();
            MediaCodecAdapter.Factory factory = config -> {
                codecCreations++;
                final boolean[] formatRead = {false};
                final boolean[] outputPending = {false};
                return (MediaCodecAdapter) Proxy.newProxyInstance(MediaCodecAdapter.class.getClassLoader(),
                        new Class<?>[]{MediaCodecAdapter.class}, (proxy, method, args) -> {
                            switch (method.getName()) {
                                case "dequeueOutputBufferIndex":
                                    if (!formatRead[0]) { formatRead[0] = true; return MediaCodec.INFO_OUTPUT_FORMAT_CHANGED; }
                                    if (outputPending[0]) {
                                        outputPending[0] = false;
                                        MediaCodec.BufferInfo info = (MediaCodec.BufferInfo) args[0];
                                        info.offset = 0; info.size = 4; info.presentationTimeUs = 1000; info.flags = 0;
                                        return 0;
                                    }
                                    return MediaCodec.INFO_TRY_AGAIN_LATER;
                                case "getOutputFormat":
                                    MediaFormat output = new MediaFormat();
                                    output.setInteger(MediaFormat.KEY_CHANNEL_COUNT, 2);
                                    output.setInteger(MediaFormat.KEY_SAMPLE_RATE, 48000);
                                    return output;
                                case "dequeueInputBufferIndex": return 0;
                                case "getInputBuffer": return ByteBuffer.allocate(1024);
                                case "useInputBuffer": ((Runnable) args[0]).run(); return null;
                                case "queueInputBuffer": outputPending[0] = true; return null;
                                case "getOutputBuffer": return ByteBuffer.allocate(4);
                                case "useOutputBuffer": ((Runnable) args[0]).run(); return null;
                                default: return defaultValue(method.getReturnType());
                            }
                        });
            };
            renderer = new ExoSpeedAudioRenderer(context, factory, selector, true, null, null, sink, policy);
            ((ExoSpeedAudioRenderer) renderer).setSpeedListener(new ExoSpeedAudioRenderer.Listener() {
                @Override public void onReady(ExoAudioSpeedTransition.Request request) {
                    readyGeneration = request.generation();
                }
                @Override public void onUnavailable(ExoAudioSpeedTransition.Request request) {
                    rejectedRequests++;
                }
            });
            renderer.init(0, PlayerId.UNSET, Clock.DEFAULT);
            renderer.enable(RendererConfiguration.DEFAULT, new Format[]{AAC}, stream,
                    0, false, false, 0, 0, null);
            renderer.start();
        }

        ExoAudioSpeedTransition.Request request(float speed) {
            return transition.request(new PlaybackParameters(speed));
        }

        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "supportsFormat": return MimeTypes.AUDIO_RAW.equals(((Format) args[0]).sampleMimeType)
                        || Math.abs(parametersForPolicy() - 1f) < 0.001f;
                case "getFormatSupport": return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY;
                case "getAudioOffloadSupport": return AudioOffloadSupport.DEFAULT_UNSUPPORTED;
                case "configure":
                    if (MimeTypes.AUDIO_RAW.equals(((AudioSink.AudioSinkConfig) args[0]).format.sampleMimeType)) pcmConfigurations++;
                    return null;
                case "handleBuffer":
                    ByteBuffer buffer = (ByteBuffer) args[0];
                    if (pcmConfigurations == 0 && !acceptEncoded) return false;
                    if (pcmConfigurations == 0) encodedBytes += buffer.remaining();
                    buffer.position(buffer.limit()); return true;
                case "setPlaybackParameters":
                    parameters = (PlaybackParameters) args[0];
                    if (parameters.speed == 3f) appliedThreeX = true;
                    return null;
                case "getPlaybackParameters": return parameters;
                case "flush": flushes++; return null;
                case "getCurrentPositionUs": return 0L;
                case "isEnded": return false;
                case "toString": return "SpeedTestAudioSink";
                default: return defaultValue(method.getReturnType());
            }
        }

        private float parametersForPolicy() {
            AudioOutputProvider delegate = (AudioOutputProvider) Proxy.newProxyInstance(
                    AudioOutputProvider.class.getClassLoader(), new Class<?>[]{AudioOutputProvider.class},
                    (p, m, a) -> m.getName().equals("getFormatSupport")
                            ? AudioOutputProvider.FormatSupport.UNSUPPORTED : defaultValue(m.getReturnType()));
            AudioOutputProvider.FormatConfig config = new AudioOutputProvider.FormatConfig.Builder(AAC)
                    .setAudioAttributes(AudioAttributes.DEFAULT).build();
            return policy.wrapOutputProvider(delegate).getFormatSupport(config).supportLevel
                    == AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY ? 1f : 3f;
        }
    }

    private static final class Stream implements SampleStream {
        boolean formatSent;
        int samples = 1;
        @Override public boolean isReady() { return true; }
        @Override public void maybeThrowError() { }
        @Override public int skipData(long positionUs) { return 0; }
        @Override public int readData(FormatHolder holder, DecoderInputBuffer buffer, int flags) {
            if (!formatSent || (flags & FLAG_REQUIRE_FORMAT) != 0) {
                formatSent = true; holder.format = AAC; return C.RESULT_FORMAT_READ;
            }
            if (samples == 0) return C.RESULT_NOTHING_READ;
            samples--;
            buffer.ensureSpaceForWrite(4);
            buffer.data.putInt(42);
            buffer.timeUs = 1000;
            buffer.setFlags(C.BUFFER_FLAG_KEY_FRAME);
            return C.RESULT_BUFFER_READ;
        }
    }

    public static final class TestContext extends ContextWrapper {
        private TestContext() { super(null); }
        @Override public Context getApplicationContext() { return this; }
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field field = unsafeClass.getDeclaredField("theUnsafe"); field.setAccessible(true);
        return (T) unsafeClass.getMethod("allocateInstance", Class.class).invoke(field.get(null), type);
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
