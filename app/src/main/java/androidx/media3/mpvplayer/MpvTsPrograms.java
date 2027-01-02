package androidx.media3.mpvplayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** MPV editions for a single transport stream. Their indices are neither PIDs nor chapter IDs. */
public final class MpvTsPrograms {
    public record Program(int index, String title) {}

    // demux_compose_edition_title appends a codec description for a single video stream.
    // A resolution in a broadcaster's name alone is not evidence of video parameters.
    private static final Pattern VIDEO_SIZE = Pattern.compile(
            "\\([a-zA-Z0-9_]+ (?:\\[[^\\]]{1,64}\\] )?[1-9][0-9]{1,4}x[1-9][0-9]{1,4}(?: |\\))");

    private MpvTsPrograms() {}

    // A driver may discard individual codec-config packets normally. A burst far above
    // playback rate after the native packet-property queue is full indicates runaway input.
    static final class DecoderWatch {
        private long sinceMs;
        private int unmatched;

        void reset() {
            unmatched = 0;
        }

        boolean onWarning(String prefix, String text, long nowMs) {
            if (!"ffmpeg".equals(prefix) || text == null || !text.startsWith(
                    "mediacodec decoder: Dropping unmatched MediaCodec packet properties at ts=")) return false;
            if (unmatched == 0 || nowMs < sinceMs || nowMs - sinceMs > 1_000) {
                sinceMs = nowMs;
                unmatched = 0;
            }
            return ++unmatched == 128;
        }
    }

    static List<Program> parse(String json) {
        var node = MpvPropertySnapshot.TrackList.parse(json);
        if (!node.valid() || node.entries().size() < 2 || node.entries().size() > 128) return List.of();
        List<Program> result = new ArrayList<>();
        for (var entry : node.entries()) {
            int index = result.size();
            if (!(entry.get("id") instanceof Number id) || !Integer.toString(index).equals(id.toString())) return List.of();
            String title = entry.get("title") instanceof String value ? value : "";
            if (title.length() > 512) return List.of();
            result.add(new Program(index, title.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim()));
        }
        return List.copyOf(result);
    }

    static int alternative(List<Program> programs, int current, MpvPropertySnapshot.TrackList tracks) {
        if (current < 0 || current >= programs.size() || !tracks.valid()) return -1;
        if (VIDEO_SIZE.matcher(programs.get(current).title()).find()) return -1;
        boolean video = false;
        for (Map<String, Object> track : tracks.entries()) {
            if (Boolean.TRUE.equals(track.get("external"))) continue;
            if ("audio".equals(track.get("type"))) return -1;
            if (!"video".equals(track.get("type")) || Boolean.TRUE.equals(track.get("albumart"))
                    || Boolean.TRUE.equals(track.get("image"))) continue;
            if (track.get("demux-w") instanceof Number width && width.intValue() > 0
                    && track.get("demux-h") instanceof Number height && height.intValue() > 0) return -1;
            video = true;
        }
        if (!video) return -1;
        int candidate = -1;
        for (Program program : programs) {
            if (!VIDEO_SIZE.matcher(program.title()).find()) continue;
            if (candidate >= 0) return -1; // Equally plausible broadcasts require an explicit choice.
            candidate = program.index();
        }
        return candidate;
    }
}
