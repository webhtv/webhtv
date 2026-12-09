package androidx.media3.mpvplayer;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A native terminal cache range, scoped to one input generation. */
public final class MpvLocalProxyTailProof {
    private record Range(double start, double end) {}
    private long generation = -1;
    private long observedAt = -1;
    private String uri;
    private List<Range> ranges = List.of();
    private boolean eof;
    private boolean readerEof;
    private double reader = -1, forwardEnd = -1, forwardDuration = -1;
    private long certifiedPosition = -1, certifiedDuration = -1, certifiedAt = -1;
    private double certifiedEnd = -1;
    private boolean consumed;

    public synchronized void update(long generation, String uri, String json, long now) {
        if (json == null || json.length() > 65_536 || uri == null || generation < 0 || now < 0) { clear(); return; }
        try {
            var node = JsonParser.parseString(json).getAsJsonObject();
            var remaining = node.getAsJsonArray("seekable-ranges");
            boolean sameCertificate = this.generation == generation && java.util.Objects.equals(this.uri, uri)
                    && certifiedAt >= 0 && now >= certifiedAt && now - certifiedAt <= 5_000;
            long previousPosition = certifiedPosition, previousDuration = certifiedDuration, previousAt = certifiedAt;
            double previousReader = reader, previousEnd = forwardEnd, previousCertifiedEnd = certifiedEnd;
            if (sameCertificate
                    && node.has("eof") && node.get("eof").getAsBoolean()
                    && node.has("underrun") && !node.get("underrun").getAsBoolean()
                    && remaining != null && remaining.isEmpty()
                    && remainingPacketsAreContinuous(node, previousReader, forwardEnd)) {
                consumed = true;
                observedAt = now;
                ranges = List.of();
                if (node.has("reader-pts") && !node.get("reader-pts").isJsonNull()) {
                    reader = node.get("reader-pts").getAsDouble();
                    forwardEnd = node.get("cache-end").getAsDouble();
                    forwardDuration = node.get("cache-duration").getAsDouble();
                }
                return;
            }
            clear();
            var flag = node.get("eof-cached");
            if (flag == null || !flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isBoolean() || !flag.getAsBoolean()) return;
            var values = node.getAsJsonArray("seekable-ranges");
            if (values == null || values.isEmpty() || values.size() > 256) return;
            var parsed = new ArrayList<Range>();
            for (var value : values) {
                var range = value.getAsJsonObject();
                double start = range.get("start").getAsDouble(), end = range.get("end").getAsDouble();
                if (!Double.isFinite(start) || !Double.isFinite(end) || start < 0 || end < start) return;
                parsed.add(new Range(start, end));
            }
            parsed.sort(Comparator.comparingDouble(Range::start));
            this.generation = generation;
            this.uri = uri;
            observedAt = now;
            ranges = List.copyOf(parsed);
            eof = true;
            readerEof = node.has("eof") && node.get("eof").getAsBoolean()
                    && node.has("underrun") && !node.get("underrun").getAsBoolean();
            if (readerEof) {
                reader = node.get("reader-pts").getAsDouble();
                forwardEnd = node.get("cache-end").getAsDouble();
                forwardDuration = node.get("cache-duration").getAsDouble();
                if (sameCertificate && ranges.size() == 1 && Double.isFinite(reader) && reader >= previousReader
                        && Double.isFinite(forwardEnd) && forwardEnd >= reader && forwardEnd >= previousEnd
                        && ranges.get(0).end() == previousCertifiedEnd
                        && Double.isFinite(forwardDuration) && forwardDuration > 0
                        && forwardDuration >= forwardEnd - reader) {
                    certifiedPosition = previousPosition;
                    certifiedDuration = previousDuration;
                    certifiedAt = previousAt;
                    certifiedEnd = previousCertifiedEnd;
                }
            }
        } catch (RuntimeException invalid) { clear(); }
    }

    private static boolean remainingPacketsAreContinuous(com.google.gson.JsonObject node, double previousReader, double previousEnd) {
        if (!node.has("cache-duration")) return false;
        double duration = node.get("cache-duration").getAsDouble();
        boolean noReader = !node.has("reader-pts") || node.get("reader-pts").isJsonNull();
        boolean noEnd = !node.has("cache-end") || node.get("cache-end").isJsonNull();
        if (noReader || noEnd) return noReader && noEnd && duration == 0;
        double reader = node.get("reader-pts").getAsDouble(), end = node.get("cache-end").getAsDouble();
        return Double.isFinite(reader) && Double.isFinite(end) && Double.isFinite(duration)
                && reader >= previousReader && end >= previousEnd && end >= reader
                && duration >= 0 && duration >= end - reader;
    }

    public synchronized boolean covers(long generation, String uri, long now, long positionMs, long durationMs, boolean seeking) {
        if (!eof || this.generation != generation || !java.util.Objects.equals(this.uri, uri)
                || seeking || now < observedAt || now - observedAt > 5_000 || durationMs <= 0
                || positionMs < 0 || positionMs > durationMs) return false;
        if (consumed) {
            if (now < certifiedAt || now - certifiedAt > 5_000 || positionMs < certifiedPosition
                    || durationMs != certifiedDuration) return false;
            certifiedPosition = positionMs;
            return true;
        }
        if (positionMs == durationMs) return false;
        double position = positionMs / 1_000.0;
        double end = -1, terminal = -1;
        for (var range : ranges) {
            terminal = Math.max(terminal, range.end());
            if (end < 0) {
                if (range.start() <= position && position <= range.end()) end = range.end();
            } else if (range.start() <= end) end = Math.max(end, range.end());
        }
        // Seek ranges start at reusable keyframes; current decoded frames can precede that start.
        boolean covered = end >= 0 && end == terminal
                || readerEof && ranges.size() == 1 && Double.isFinite(reader) && reader >= 0
                && Double.isFinite(forwardEnd) && forwardEnd > position && forwardEnd >= reader
                && Double.isFinite(forwardDuration) && forwardDuration > 0
                && forwardDuration >= forwardEnd - reader;
        // The display clock can pass the demux common end before the last audio seek point.
        if (!covered && readerEof && ranges.size() == 1 && certifiedAt >= 0
                && now >= certifiedAt && now - certifiedAt <= 5_000
                && durationMs == certifiedDuration && positionMs >= certifiedPosition
                && position >= forwardEnd && position < ranges.get(0).start() && terminal == certifiedEnd) {
            certifiedPosition = positionMs;
            return true;
        }
        if (covered && readerEof) {
            certifiedPosition = positionMs;
            certifiedDuration = durationMs;
            certifiedAt = observedAt;
            certifiedEnd = terminal;
        }
        return covered;
    }

    public synchronized void clear() {
        generation = -1;
        observedAt = -1;
        uri = null;
        ranges = List.of();
        eof = false;
        readerEof = false;
        reader = forwardEnd = forwardDuration = -1;
        certifiedPosition = certifiedDuration = certifiedAt = -1;
        certifiedEnd = -1;
        consumed = false;
    }
}
