package androidx.media3.mpvplayer;

final class MpvVodQueueRelay {
    enum Signal { IGNORED, INVALID, REPLAY, ARMED, STARTED, EOF, LOADED, TERMINATED, FAILED, DISCARDED }

    record Reply(Signal signal, long ack, String reason) {}

    private final long epoch;
    private long sequence;
    private long base;
    private long next;
    private Signal phase = Signal.IGNORED;
    private boolean ended;

    MpvVodQueueRelay(long epoch) {
        if (epoch <= 0) throw new IllegalArgumentException("invalid queue epoch");
        this.epoch = epoch;
    }

    long epoch() { return epoch; }

    boolean holdNativeCompletion() { return phase == Signal.ARMED || phase == Signal.STARTED; }

    Reply receive(String wire) {
        if (wire == null || wire.length() > 150) return answer(Signal.IGNORED);
        String[] parts = wire.split("\\|", -1);
        if (parts.length != 6 || !parts[5].matches("[A-Za-z0-9_-]{0,32}")) return answer(Signal.IGNORED);
        long scope = numeric(parts[0]);
        long seq = numeric(parts[1]);
        long prior = numeric(parts[3]);
        long upcoming = numeric(parts[4]);
        if (scope != epoch || seq <= 0 || prior < 0 || upcoming < 0) return answer(Signal.IGNORED);
        if (seq <= sequence) return new Reply(Signal.REPLAY, seq, "");
        Signal signal;
        try { signal = Signal.valueOf(parts[2]); }
        catch (IllegalArgumentException ignored) { return answer(Signal.INVALID); }
        if (seq != sequence + 1 && signal != Signal.DISCARDED) return answer(Signal.INVALID);
        if (signal == Signal.ARMED) {
            if (phase != Signal.IGNORED || prior == 0 || upcoming == 0 || prior == upcoming) return answer(Signal.INVALID);
            base = prior;
            next = upcoming;
            phase = signal;
        } else if (phase == Signal.IGNORED) {
            if (prior != 0 || upcoming != 0 || signal != Signal.FAILED && signal != Signal.DISCARDED)
                return answer(Signal.INVALID);
            phase = signal;
        } else if (phase == Signal.LOADED && signal == Signal.TERMINATED) {
            if (prior != base || upcoming != next || !java.util.Set.of("NEXT_EOF", "NEXT_ERROR", "NEXT_INTERRUPTED").contains(parts[5]))
                return answer(Signal.INVALID);
            phase = signal;
        } else {
            if (prior != base || upcoming != next || !holdNativeCompletion()) return answer(Signal.INVALID);
            switch (signal) {
                case EOF -> {
                    if (phase != Signal.ARMED || ended || !"BASE_EOF".equals(parts[5])) return answer(Signal.INVALID);
                    ended = true;
                }
                case STARTED -> {
                    if (phase != Signal.ARMED) return answer(Signal.INVALID);
                    phase = signal;
                }
                case LOADED -> {
                    if (phase != Signal.STARTED) return answer(Signal.INVALID);
                    phase = signal;
                }
                case FAILED, DISCARDED -> phase = signal;
                default -> { return answer(Signal.INVALID); }
            }
        }
        sequence = seq;
        return new Reply(signal, seq, parts[5]);
    }

    private static Reply answer(Signal signal) { return new Reply(signal, 0, ""); }

    private static long numeric(String value) {
        if (value.isEmpty() || value.length() > 19) return -1;
        for (int i = 0; i < value.length(); i++) if (value.charAt(i) < '0' || value.charAt(i) > '9') return -1;
        try { return Long.parseLong(value); }
        catch (NumberFormatException ignored) { return -1; }
    }
}
