package com.fongmi.android.tv.utils;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recovery decisions and locked durable consumption, independent of Android and debug settings. */
final class CrashRecoveryState {
    record Run(String id, int pid, long started, String main) { }

    /**
     * One claim on a confirmed death. {@code eventId} is durable before the claim is returned, so a
     * process that dies before the crash screen opened it hands the same claim over on the next
     * launch. Only {@link #acknowledge(String)} proves the screen displayed it.
     */
    record Recovery(String eventId, int pid, String details) { }

    /**
     * One platform exit record. {@code runId} is the process state summary published by the run that
     * died and is the only cross-channel identity this platform offers: a reused pid, a wall-clock
     * window or a reason code cannot attribute a record to another death. An empty runId still proves
     * a death, so it is reported as its own event rather than guessed into an existing one.
     * {@code trace} is whatever bounded text the platform exit record could be reduced to; it is
     * derived evidence, never a parsed native stack, and empty when the platform kept none.
     */
    record Exit(String process, int pid, long timestamp, int reason, int status, String description, String runId, String trace) {
        Exit(String process, int pid, long timestamp, int reason, int status, String description, String runId) {
            this(process, pid, timestamp, reason, status, description, runId, "");
        }
    }

    private final File file;
    private File selectedGeneration;
    CrashRecoveryState(File file) { this.file = file; }

    static Exit latestMain(List<Exit> exits, String main) {
        Exit latest = null;
        if (exits == null || main == null) return null;
        for (Exit exit : exits) {
            if (exit != null && main.equals(exit.process()) && (latest == null || exit.timestamp() > latest.timestamp())) latest = exit;
        }
        return latest;
    }

    private static final int REASON_CRASH = 4;
    private static final int REASON_CRASH_NATIVE = 5;
    private static final int REASON_ANR = 6;

    static boolean confirmed(int reason) { return reason == REASON_CRASH || reason == REASON_CRASH_NATIVE || reason == REASON_ANR; }

    /** True only when the run that published this exit is provably the persisted Java run. */
    static boolean sameProcessRun(Exit exit, String javaRun) {
        String runId = exit == null ? null : exit.runId();
        return runId != null && !runId.isEmpty() && runId.equals(javaRun);
    }

    boolean recordJava(Run run, String event, long timestamp, String details) {
        try {
            return transaction(state -> {
                String text = "# Java fatal recovery\nevent=" + safe(event,128) + "\nrun=" + run.id()
                        + "\nprocess=" + run.main() + "\npid=" + run.pid() + "\ntimestamp=" + timestamp
                        + "\nreason=JAVA_FATAL\n" + safe(details,8192);
                try (Events events = new Events()) {
                    migrate(state, events);
                    events.add(new Recovery(event,run.pid(),text),false);
                }
                state.setProperty("java.event",event);
                state.setProperty("java.run",run.id());
                state.setProperty("java.main",run.main());
                state.setProperty("java.pid",Integer.toString(run.pid()));
                state.setProperty("java.consumed","true");
                state.setProperty("java.details",text);
                return true;
            });
        } catch (Exception ignored) { return false; }
    }

    boolean acknowledge(String event) {
        if(event == null || event.isEmpty()) return false;
        try {
            return transaction(state -> {
                try(Events events = new Events()) {
                    migrate(state,events);
                    return events.acknowledge(event);
                }
            });
        } catch(Exception ignored) { return false; }
    }

    Recovery begin(Run run,int api,List<Exit> exits) {
        try {
            return transaction(state -> {
                if(run.id().equals(state.getProperty("run"))) return null;
                try(Events events = new Events()) {
                    migrate(state,events);
                    Exit latest = api >= 30 ? latestMain(exits,run.main()) : null;
                    if(latest != null && confirmed(latest.reason())) {
                        boolean javaRun = sameProcessRun(latest,state.getProperty("java.run"))
                                || (latest.runId() != null && !latest.runId().isEmpty()
                                && events.find("java:"+latest.runId()) != null);
                        String identity=exitIdentity(latest);
                        if(!javaRun && !seen(state).contains(identity))
                            events.add(new Recovery(identity,latest.pid(),exitDetails(latest)),false);
                    }
                    // Observe and persist the latest confirmed fact BEFORE choosing an older delivery.
                    // The journal itself deduplicates observations, including consumed records.
                    state.setProperty("run",run.id());
                    return events.firstPending();
                }
            });
        } catch(Exception ignored) { return null; }
    }

    private void migrate(Properties state,Events events) throws IOException {
        String held=state.getProperty("handoff.event");
        if(held != null && !held.isEmpty()) {
            events.add(new Recovery(held,(int)number(state,"handoff.pid",0),state.getProperty("handoff.details","")),false);
            state.remove("handoff.event"); state.remove("handoff.pid"); state.remove("handoff.details");
        }
        String java=state.getProperty("java.event");
        if(java != null && !java.isEmpty()) {
            events.add(new Recovery(java,(int)number(state,"java.pid",0),state.getProperty("java.details","")),
                    "true".equals(state.getProperty("java.consumed")));
            state.setProperty("java.consumed","true");
        }
    }

    /** Append-only event ledger, under the state's file lock. Memory is bounded to one record;
     * retained identities have no count cap, so neither queue overflow nor a later SIGNALLED exit
     * can discard an already observed death. A partial final append is never a committed record. */
    private final class Events implements AutoCloseable {
        private static final int COMMIT=0x43524153;
        private static final int MAX_RECORD=32768;
        private final RandomAccessFile data;
        private long validEnd;
        private long foundFlag;
        private boolean foundConsumed;

        Events() throws IOException { data=new RandomAccessFile(file.getPath()+".events","rw"); }

        Recovery find(String identity) throws IOException { return scan(identity,false); }
        Recovery firstPending() throws IOException { return scan(null,true); }

        private Recovery scan(String identity,boolean pending) throws IOException {
            data.seek(0); validEnd=0;
            Recovery selected=null;
            while(data.getFilePointer()<data.length()) {
                long start=data.getFilePointer();
                if(data.length()-start<4) break;
                int length=data.readInt();
                if(length<1 || length>MAX_RECORD) throw new IOException("invalid event size");
                if(data.length()-data.getFilePointer()<length+5L) break;
                long flag=data.getFilePointer();
                int consumed=data.readUnsignedByte();
                byte[] payload=new byte[length]; data.readFully(payload);
                if(data.readInt()!=COMMIT || consumed>1) throw new IOException("invalid event record");
                validEnd=data.getFilePointer();
                Recovery recovery;
                try(DataInputStream input=new DataInputStream(new ByteArrayInputStream(payload))) {
                    recovery=new Recovery(input.readUTF(),input.readInt(),input.readUTF());
                    if(input.available()!=0) throw new IOException("trailing event data");
                }
                if(selected==null && (pending ? consumed==0 : recovery.eventId().equals(identity))) {
                    selected=recovery; foundFlag=flag; foundConsumed=consumed==1;
                }
            }
            return selected;
        }

        void add(Recovery recovery,boolean consumed) throws IOException {
            if(find(recovery.eventId())!=null) return;
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(DataOutputStream output=new DataOutputStream(bytes)) {
                output.writeUTF(recovery.eventId()); output.writeInt(recovery.pid());
                output.writeUTF(safe(recovery.details(),8192));
            }
            byte[] payload=bytes.toByteArray();
            if(payload.length>MAX_RECORD) throw new IOException("oversized event");
            // Only an incomplete tail can be removed; all committed records stay untouched.
            data.setLength(validEnd); data.seek(validEnd);
            data.writeInt(payload.length); data.writeByte(consumed ? 1 : 0);
            data.write(payload); data.writeInt(COMMIT); data.getFD().sync();
        }

        boolean acknowledge(String event) throws IOException {
            if(find(event)==null) return false;
            if(!foundConsumed) {
                data.seek(foundFlag); data.writeByte(1); data.getFD().sync();
            }
            return true;
        }

        @Override public void close() throws IOException { data.close(); }
    }
    private static List<String> seen(Properties state) {
        String events = state.getProperty("seen.events", "");
        return events.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(events.split("\n")));
    }

    private static String exitIdentity(Exit exit) {
        return "exit:" + safe(exit.process(), 256) + ":" + exit.pid() + ":" + exit.timestamp()
                + ":" + exit.reason() + ":" + safe(exit.runId(), 128);
    }

    private static final int MAX_TRACE_CHARS = 4096;
    private static final int MAX_LOCK_CHAIN_DEPTH = 4;
    private static final Pattern THREAD_TID_PATTERN = Pattern.compile("\\btid=(\\d+)\\b");
    private static final Pattern HELD_BY_THREAD_PATTERN = Pattern.compile("held by thread(?:id=)?\\s*(\\d+)");

    /**
     * Bounded text reduction of a platform exit trace.
     *
     * <p>An ANR trace is text: when the main thread is blocked on a monitor held by another thread,
     * the bounded reduction retains both the blocked main thread and the lock-owner thread stack(s).
     * A native crash trace is a protobuf tombstone whose readable facts — signal line, thread names,
     * backtrace symbols — exist only as printable runs of bytes; those runs are evidence, while the
     * enclosing framing is not. Nothing here parses a native stack, so the result is labelled derived
     * rather than reported as a native stack.
     */
    static String traceText(byte[] raw, int reason) {
        if (raw == null || raw.length == 0) return "";
        if (reason == REASON_ANR) return reduceAnrTrace(new String(raw, StandardCharsets.UTF_8), MAX_TRACE_CHARS);
        return safe(printableRuns(raw), MAX_TRACE_CHARS);
    }

    /**
     * Reduces a platform ANR dump to {@code maxChars} while keeping both the blocked main thread
     * and any thread(s) referenced by {@code held by thread N} along the lock wait chain.
     */
    static String reduceAnrTrace(String text, int maxChars) {
        if (text == null || text.isEmpty() || maxChars <= 0) return "";
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        // ART thread IDs are local to a single process dump.
        int end = normalized.indexOf("\n----- end ");
        int nextProcess = normalized.indexOf("\n----- pid ", normalized.indexOf("----- pid ") + 1);
        if (end < 0 || nextProcess >= 0 && nextProcess < end) end = nextProcess;
        if (end >= 0) normalized = normalized.substring(0, end);
        if (normalized.length() <= maxChars) return normalized;

        Map<Integer, String> threadsByTid = new LinkedHashMap<>();
        int mainBlockEnd = -1;
        String mainBlock = null;
        int length = normalized.length();
        int pos = 0;
        while (pos < length) {
            int lineEnd = normalized.indexOf('\n', pos);
            if (lineEnd < 0) lineEnd = length;
            if (pos < lineEnd && normalized.charAt(pos) == '"') {
                String header = normalized.substring(pos, lineEnd);
                Matcher tidMatcher = THREAD_TID_PATTERN.matcher(header);
                if (tidMatcher.find()) {
                    int tid = parseTid(tidMatcher.group(1));
                    int blockEnd = findThreadBlockEnd(normalized, lineEnd);
                    String block = normalized.substring(pos, blockEnd).trim();
                    if (tid > 0 && !threadsByTid.containsKey(tid)) threadsByTid.put(tid, block);
                    if (mainBlock == null && (header.startsWith("\"main\"") || tid == 1)) {
                        mainBlock = block;
                        mainBlockEnd = blockEnd;
                    }
                    pos = blockEnd;
                    continue;
                }
            }
            pos = lineEnd < length ? lineEnd + 1 : length;
        }
        if (mainBlock == null || mainBlockEnd <= 0) return safe(normalized, maxChars);

        List<String> ownerSections = new ArrayList<>();
        Set<Integer> visited = new LinkedHashSet<>();
        visited.add(1);
        List<String> frontier = new ArrayList<>();
        frontier.add(mainBlock);
        for (int depth = 0; depth < MAX_LOCK_CHAIN_DEPTH && !frontier.isEmpty(); depth++) {
            List<String> next = new ArrayList<>();
            for (String block : frontier) {
                Matcher heldMatcher = HELD_BY_THREAD_PATTERN.matcher(block);
                while (heldMatcher.find()) {
                    int ownerTid = parseTid(heldMatcher.group(1));
                    if (ownerTid <= 0 || !visited.add(ownerTid)) continue;
                    String ownerBlock = threadsByTid.get(ownerTid);
                    if (ownerBlock == null || ownerBlock.isEmpty()) continue;
                    ownerSections.add("\n--- Lock owner (tid=" + ownerTid + ") ---\n" + ownerBlock);
                    next.add(ownerBlock);
                }
            }
            frontier = next;
        }
        if (ownerSections.isEmpty()) return safe(normalized, maxChars);

        String mainSection = normalized.substring(0, mainBlockEnd).trim();
        int ownersTotal = 0;
        for (String section : ownerSections) ownersTotal += section.length();
        if (mainSection.length() + ownersTotal <= maxChars) {
            StringBuilder combined = new StringBuilder(mainSection.length() + ownersTotal);
            combined.append(mainSection);
            for (String section : ownerSections) combined.append(section);
            return combined.toString();
        }

        int ownerBudgetTotal = Math.min(ownersTotal, Math.max(maxChars / 2, maxChars - mainSection.length()));
        int mainBudget = Math.max(0, maxChars - ownerBudgetTotal);
        StringBuilder out = new StringBuilder(maxChars);
        out.append(safe(mainSection, mainBudget));
        int remainingOwners = ownerSections.size();
        int remainingBudget = maxChars - out.length();
        for (String section : ownerSections) {
            int share = remainingOwners <= 1 ? remainingBudget : Math.max(1, remainingBudget / remainingOwners);
            String piece = safe(section, Math.min(section.length(), share));
            out.append(piece);
            remainingBudget = maxChars - out.length();
            remainingOwners--;
            if (remainingBudget <= 0) break;
        }
        return out.toString();
    }

    private static int findThreadBlockEnd(String text, int afterHeaderLineEnd) {
        int length = text.length();
        int pos = afterHeaderLineEnd < length ? afterHeaderLineEnd + 1 : length;
        while (pos < length) {
            int lineEnd = text.indexOf('\n', pos);
            if (lineEnd < 0) return length;
            if (lineEnd == pos) return pos;
            if (text.charAt(pos) == '"' && THREAD_TID_PATTERN.matcher(text.substring(pos, lineEnd)).find()) return pos;
            pos = lineEnd + 1;
        }
        return length;
    }

    private static int parseTid(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static String printableRuns(byte[] raw) {
        StringBuilder out = new StringBuilder(Math.min(raw.length, MAX_TRACE_CHARS));
        StringBuilder run = new StringBuilder();
        for (byte value : raw) {
            char c = (char) (value & 0xFF);
            if (c >= 0x20 && c < 0x7F) {
                run.append(c);
                continue;
            }
            flushRun(out, run);
            if (out.length() >= MAX_TRACE_CHARS) break;
        }
        flushRun(out, run);
        return out.toString();
    }

    /** A run shorter than the printable minimum is protobuf framing noise, not evidence. */
    private static void flushRun(StringBuilder out, StringBuilder run) {
        if (run.length() >= 4) {
            if (out.length() > 0) out.append(' ');
            out.append(run);
        }
        run.setLength(0);
    }

    private static String exitDetails(Exit exit) {
        String reason = switch (exit.reason()) {
            case REASON_CRASH -> "CRASH";
            case REASON_CRASH_NATIVE -> "CRASH_NATIVE";
            case REASON_ANR -> "ANR";
            default -> "UNKNOWN";
        };
        String trace = safe(exit.trace(), 4096);
        return "# previous-process-recovery v1\nprocess=" + exit.process() + "\npid=" + exit.pid()
                + "\ntimestamp=" + exit.timestamp() + "\nreason=" + reason + "\nstatus=" + exit.status()
                + "\ndescription=" + safe(exit.description(), 2048)
                + "\ntraceFormat=" + (trace.isEmpty() ? "unavailable" : traceFormat(exit.reason()))
                + "\ntrace=" + (trace.isEmpty() ? "none" : oneLine(trace))
                + (trace.isEmpty()
                        ? "\n# The platform kept no trace for this exit; the failure site is not known.\n"
                        : "\n# Trace reduced from the platform exit record; no native stack was parsed.\n")
                + "# Confirmed platform exit; not a report from the current process.\n";
    }

    private static String traceFormat(int reason) {
        return switch (reason) {
            case REASON_ANR -> "anr-text-prefix";
            case REASON_CRASH_NATIVE -> "tombstone-derived-strings";
            default -> "platform-trace-strings";
        };
    }

    private interface Change<T> { T apply(Properties state) throws IOException; }

    private <T> T transaction(Change<T> change) throws IOException {
        synchronized (CrashRecoveryState.class) {
            File directory = file.getParentFile();
            if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) throw new IOException("state directory unavailable");
            try (RandomAccessFile lockFile = new RandomAccessFile(file.getPath() + ".lock", "rw");
                 FileLock lock = lockFile.getChannel().tryLock()) {
                if (lock == null) throw new IOException("state busy");
                Properties state = read();
                T result = change.apply(state);
                save(state);
                return result;
            }
        }
    }

    /**
     * The newest readable generation wins.
     *
     * <p>Every save stages a complete numbered generation before the published names change, so an
     * interruption can leave the published file, the staged {@code .new} generation and the previous
     * {@code .bak} generation behind. Picking the newest instead of the first readable one is what
     * stops a death inside {@code save()} from resurrecting an older generation that still claimed
     * the event was unconsumed. Damaged generations are skipped; when none is readable nothing is
     * recovered and nothing is overwritten, so a corrupt state fails open instead of replaying.
     */
    private Properties read() throws IOException {
        Properties newest = null;
        selectedGeneration = null;
        long newestGen = Long.MIN_VALUE;
        IOException failure = null;
        for (File candidate : new File[]{file, new File(file.getPath() + ".new"), new File(file.getPath() + ".bak")}) {
            if (!candidate.exists()) continue;
            Properties state;
            try {
                state = load(candidate);
            } catch (IOException unreadable) {
                if (failure == null) failure = unreadable;
                continue;
            }
            long gen = number(state, "gen", 0);
            if (newest == null || gen > newestGen) {
                newest = state;
                selectedGeneration = candidate;
                newestGen = gen;
            }
        }
        if (newest != null) return newest;
        if (failure != null) throw failure;
        return new Properties();
    }

    private static Properties load(File source) throws IOException {
        if (source.length() > 128 * 1024) throw new IOException("oversized state");
        Properties state = new Properties();
        try (FileInputStream input = new FileInputStream(source)) {
            state.load(input);
        } catch (IllegalArgumentException malformed) {
            // A damaged code point in the file makes Properties.load throw IllegalArgumentException,
            // which is not an IOException; normalize it so the generation fallback above still applies.
            throw new IOException("malformed state", malformed);
        }
        if (!"1".equals(state.getProperty("version"))) throw new IOException("invalid state");
        try {
            long gen=number(state,"gen",0);
            if(gen<0 || gen==Long.MAX_VALUE) throw new NumberFormatException("invalid generation");
        } catch(NumberFormatException invalid) { throw new IOException("invalid generation",invalid); }
        return state;
    }

    private void save(Properties state) throws IOException {
        long generation = number(state, "gen", 0);
        if (generation < 0 || generation >= Long.MAX_VALUE - 1) throw new IOException("state generation exhausted");
        state.setProperty("version", "1");
        state.setProperty("gen", Long.toString(generation + 1));
        File temporary = new File(file.getPath() + ".tmp");
        File staged = new File(file.getPath() + ".new");
        File backup = new File(file.getPath() + ".bak");
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            state.store(output, null);
            output.getFD().sync();
        }
        publish(temporary, staged, file, backup, selectedGeneration);
    }

    static void publish(File temporary,File staged,File file,File backup,File selected) throws IOException {
        // Preserve the actual readable source, never rotate a merely existing corrupt generation.
        if(staged.exists() && !staged.equals(selected) && !staged.delete()) throw new IOException("cannot clear corrupt or older staged state");
        if(selected != null && !selected.equals(backup)) {
            if(backup.exists() && !backup.delete()) throw new IOException("cannot rotate backup");
            if(!selected.renameTo(backup)) throw new IOException("cannot preserve selected state");
        }
        if(!temporary.renameTo(staged)) throw new IOException("cannot stage state");
        if(file.exists() && !file.delete()) throw new IOException("cannot replace published state");
        if(!staged.renameTo(file)) throw new IOException("cannot publish state");
        if(backup.exists()) backup.delete();
    }
    private static long number(Properties state, String key, long fallback) {
        String value = state.getProperty(key);
        return value == null ? fallback : Long.parseLong(value);
    }

    /** Keeps a derived trace on one line so the surrounding {@code key=value} block stays parseable. */
    private static String oneLine(String value) {
        return value.replace('\r', ' ').replace('\n', ' ');
    }

    private static String safe(String value, int limit) {
        if (value == null) return "";
        return value.substring(0, Math.min(value.length(), limit)).replace('\r', ' ');
    }
}
