package com.fongmi.android.tv.webdav;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import static com.fongmi.android.tv.webdav.WebDavPcSyncDocument.*;

final class WebDavPcEngine {
    private static final int MAX_ATTEMPTS = 3;
    private final WebDavPcJournal journal;
    private final WebDavPcTransport transport;
    private final WebDavPcDataAdapter adapter;

    WebDavPcEngine(File directory, WebDavPcTransport transport, WebDavPcDataAdapter adapter) {
        this.journal = new WebDavPcJournal(directory);
        this.transport = transport;
        this.adapter = adapter;
    }

    WebDavPcRunResult run(WebDavPcSyncSelection selection, WebDavCrypto.Check check) throws Exception {
        int conflicts = 0;
        String phase = "pc_journal";
        WebDavCrypto.Check guarded = () -> {
            try {
                check.run();
                transport.checkAllowed();
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            } catch (IOException stopped) {
                throw new InterruptedIOException("PC sync cancelled");
            }
        };
        try {
            guarded.run();
            if (!selection.any()) return WebDavPcRunResult.complete(0, 0, 0, 0, 0);
            WebDavPcJournal.State previous = journal.load(guarded);
            phase = "pc_local";
            WebDavPcDataAdapter.Snapshot captured = adapter.capture(selection, previous.local(), previous.bindings(), guarded);
            guarded.run();
            WebDavPcSyncDocument pending = changes(captured.document, previous.local(), selection);

            WebDavTransport.Fetched reread = null;
            for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                guarded.run();
                phase = "pc_read";
                WebDavTransport.Fetched fetched = reread == null ? transport.fetch(guarded) : reread;
                reread = null;
                phase = "pc_format";
                boolean missing = fetched.bytes == null;
                WebDavPcSyncDocument remote = missing ? WebDavPcSyncDocument.empty() : WebDavPcSyncCodec.decode(fetched.bytes);
                WebDavPcSyncDocument merged = merge(missing ? captured.document : pending, remote, previous.authoredDeletes(), selection);
                if (missing) merged = withoutDeletes(merged);
                int uploaded = 0;
                if (missing || !equal(merged, remote)) {
                    byte[] outgoing = WebDavPcSyncCodec.encode(merged);
                    phase = "pc_write";
                    if (!transport.publish(outgoing, fetched.etag, guarded)) {
                        conflicts++;
                        continue;
                    }
                    phase = "pc_verify";
                    if (!Arrays.equals(outgoing, transport.fetch(guarded).bytes)) {
                        return WebDavPcRunResult.failed(phase, conflicts);
                    }
                    uploaded = uploaded(merged, remote);
                } else {
                    phase = "pc_verify";
                    WebDavTransport.Fetched verified = transport.fetch(guarded);
                    if (!Objects.equals(fetched.etag, verified.etag) || !Arrays.equals(fetched.bytes, verified.bytes)) {
                        if (Objects.equals(fetched.etag, verified.etag)) return WebDavPcRunResult.failed(phase, conflicts);
                        conflicts++;
                        reread = verified;
                        continue;
                    }
                }

                phase = "pc_local";
                guarded.run();
                WebDavPcDataAdapter.ApplyResult applied = adapter.apply(captured,
                        select(merged, WebDavPcSyncDocument.empty(), selection), selection, guarded);
                WebDavPcDataAdapter.Snapshot confirmed = applied.confirmed;
                phase = "pc_journal";
                guarded.run();
                WebDavPcSyncDocument local = select(confirmed.document, previous.local(), selection);
                WebDavPcSyncDocument authored = settledDeletes(previous.authoredDeletes(), pending, merged, selection);
                if (!equal(merged, previous.remote()) || !equal(local, previous.local())
                        || !equal(authored, previous.authoredDeletes()) || !confirmed.bindings.equals(previous.bindings())) {
                    journal.save(new WebDavPcJournal.State(merged, local, authored, confirmed.bindings), guarded);
                }
                return WebDavPcRunResult.complete(uploaded, applied.downloaded, applied.deleted, captured.skipped + applied.skipped, conflicts);
            }
            guarded.run();
            return WebDavPcRunResult.failed("pc_conflict", conflicts);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return WebDavPcRunResult.failed("pc_cancelled", conflicts);
        } catch (InterruptedIOException e) {
            return WebDavPcRunResult.failed("pc_cancelled", conflicts);
        } catch (Exception e) {
            WebDavDiagnostic diagnostic = WebDavDiagnostic.from(e);
            if (diagnostic != null) {
                if (diagnostic.reason == WebDavDiagnostic.Reason.CANCELLED) phase = "pc_cancelled";
                else if (diagnostic.reason == WebDavDiagnostic.Reason.ETAG && !"pc_verify".equals(phase)) phase = "pc_etag";
                else if (diagnostic.reason == WebDavDiagnostic.Reason.FORMAT && "pc_read".equals(phase)) phase = "pc_format";
                else if (diagnostic.reason == WebDavDiagnostic.Reason.VERIFY_MISMATCH
                        || diagnostic.stage == WebDavDiagnostic.Stage.VERIFY_TEMP_INDEX) phase = "pc_verify";
            }
            return WebDavPcRunResult.failed(phase, conflicts);
        }
    }

    private static WebDavPcSyncDocument changes(WebDavPcSyncDocument current, WebDavPcSyncDocument confirmed,
                                                 WebDavPcSyncSelection selection) {
        return new WebDavPcSyncDocument(
                selection.history ? changes(current.history, confirmed.history, WebDavPcEngine::historyFingerprint) : Map.of(),
                selection.favorites ? changes(current.favorites, confirmed.favorites, WebDavPcEngine::favoriteFingerprint) : Map.of(),
                selection.history ? current.historyTombstones : Map.of(),
                selection.favorites ? current.favoriteTombstones : Map.of(),
                selection.subscriptions ? changes(current.subscriptions, confirmed.subscriptions, WebDavPcEngine::subscriptionFingerprint) : Map.of(),
                null);
    }

    private static <T> Map<String, T> changes(Map<String, T> current, Map<String, T> confirmed, Function<T, String> fingerprint) {
        Map<String, T> out = new HashMap<>();
        current.forEach((key, value) -> {
            T previous = confirmed.get(key);
            if (previous == null || !fingerprint.apply(value).equals(fingerprint.apply(previous))) out.put(key, value);
        });
        return out;
    }

    private static WebDavPcSyncDocument merge(WebDavPcSyncDocument local, WebDavPcSyncDocument remote,
                                               WebDavPcSyncDocument authored, WebDavPcSyncSelection selection) {
        Map<String, Long> historyTombs = selection.history
                ? mergeTombs(local.historyTombstones, remote.historyTombstones, authored.historyTombstones, remote.history) : remote.historyTombstones;
        Map<String, Long> favoriteTombs = selection.favorites
                ? mergeTombs(local.favoriteTombstones, remote.favoriteTombstones, authored.favoriteTombstones, remote.favorites) : remote.favoriteTombstones;
        return new WebDavPcSyncDocument(
                selection.history ? mergeEntries(local.history, remote.history, historyTombs,
                        HistoryItem::updatedAt, WebDavPcEngine::historyFingerprint) : remote.history,
                selection.favorites ? mergeEntries(local.favorites, remote.favorites, favoriteTombs,
                        FavoriteItem::updatedAt, WebDavPcEngine::favoriteFingerprint) : remote.favorites,
                historyTombs, favoriteTombs,
                selection.subscriptions ? mergeEntries(local.subscriptions, remote.subscriptions, null,
                        SubscriptionItem::updatedAt, WebDavPcEngine::subscriptionFingerprint) : remote.subscriptions,
                remote.preferences);
    }

    private static Map<String, Long> mergeTombs(Map<String, Long> local, Map<String, Long> remote,
                                               Map<String, Long> authored, Map<String, ?> live) {
        Map<String, Long> result = new HashMap<>(local);
        remote.forEach((key, at) -> result.merge(key, at, Math::max));
        // A previously published native intent only guards a matching live item, not empty cloud state.
        authored.forEach((key, at) -> {
            if (live.containsKey(key)) result.merge(key, at, Math::max);
        });
        return result;
    }

    private static WebDavPcSyncDocument withoutDeletes(WebDavPcSyncDocument captured) {
        return new WebDavPcSyncDocument(captured.history, captured.favorites, Map.of(), Map.of(), captured.subscriptions, null);
    }

    private static WebDavPcSyncDocument settledDeletes(WebDavPcSyncDocument previous, WebDavPcSyncDocument local,
                                                        WebDavPcSyncDocument merged, WebDavPcSyncSelection selection) {
        return new WebDavPcSyncDocument(Map.of(), Map.of(), selection.history
                ? settledDeletes(previous.historyTombstones, local.historyTombstones, merged.historyTombstones, merged.history, HistoryItem::updatedAt)
                : previous.historyTombstones, selection.favorites
                ? settledDeletes(previous.favoriteTombstones, local.favoriteTombstones, merged.favoriteTombstones, merged.favorites, FavoriteItem::updatedAt)
                : previous.favoriteTombstones, Map.of(), null);
    }

    private static <T> Map<String, Long> settledDeletes(Map<String, Long> previous, Map<String, Long> local,
                                                       Map<String, Long> merged, Map<String, T> live, ToLongFunction<T> time) {
        Map<String, Long> result = new HashMap<>(previous);
        local.forEach((key, at) -> {
            if (merged.getOrDefault(key, 0L) >= at) result.merge(key, at, Math::max);
        });
        live.forEach((key, item) -> {
            if (time.applyAsLong(item) > result.getOrDefault(key, Long.MAX_VALUE)) result.remove(key);
        });
        return result;
    }

    private static <T> Map<String, T> mergeEntries(Map<String, T> local, Map<String, T> remote, Map<String, Long> tombstones,
                                                   ToLongFunction<T> time, Function<T, String> fingerprint) {
        Map<String, T> result = new HashMap<>(local);
        remote.forEach((key, entry) -> result.merge(key, entry, (a, b) -> {
            int order = Long.compare(time.applyAsLong(a), time.applyAsLong(b));
            if (order == 0) order = fingerprint.apply(a).compareTo(fingerprint.apply(b));
            return order >= 0 ? a : b;
        }));
        if (tombstones != null) {
            result.entrySet().removeIf(entry -> {
                Long tomb = tombstones.get(entry.getKey());
                if (tomb == null) return false;
                if (time.applyAsLong(entry.getValue()) <= tomb) return true;
                tombstones.remove(entry.getKey());
                return false;
            });
        }
        return result;
    }

    private static WebDavPcSyncDocument select(WebDavPcSyncDocument selected, WebDavPcSyncDocument fallback,
                                                WebDavPcSyncSelection selection) {
        return new WebDavPcSyncDocument(selection.history ? selected.history : fallback.history,
                selection.favorites ? selected.favorites : fallback.favorites,
                selection.history ? selected.historyTombstones : fallback.historyTombstones,
                selection.favorites ? selected.favoriteTombstones : fallback.favoriteTombstones,
                selection.subscriptions ? selected.subscriptions : fallback.subscriptions, fallback.preferences);
    }

    private static boolean equal(WebDavPcSyncDocument a, WebDavPcSyncDocument b) {
        return a.history.equals(b.history) && a.favorites.equals(b.favorites) && a.subscriptions.equals(b.subscriptions)
                && a.historyTombstones.equals(b.historyTombstones) && a.favoriteTombstones.equals(b.favoriteTombstones)
                && Objects.equals(a.preferences, b.preferences);
    }

    private static int uploaded(WebDavPcSyncDocument merged, WebDavPcSyncDocument remote) {
        return changedCount(merged.history, remote.history) + changedCount(merged.favorites, remote.favorites)
                + changedCount(merged.subscriptions, remote.subscriptions) + changedCount(merged.historyTombstones, remote.historyTombstones)
                + changedCount(merged.favoriteTombstones, remote.favoriteTombstones);
    }

    private static <T> int changedCount(Map<String, T> merged, Map<String, T> previous) {
        int count = 0;
        for (var entry : merged.entrySet()) if (!entry.getValue().equals(previous.get(entry.getKey()))) count++;
        return count;
    }

    private static String historyFingerprint(HistoryItem item) {
        return fingerprint(item.episodeId(), item.vodName(), item.episodeName(), item.positionMs(), item.durationMs(),
                item.updatedAt(), item.completed(), item.vodPic() == null ? "" : item.vodPic(), item.vodYear(), item.tmdbId(), item.mediaType());
    }

    private static String favoriteFingerprint(FavoriteItem item) {
        return fingerprint(item.title(), item.subtitle() == null ? "" : item.subtitle(), item.vodPic(), item.updatedAt());
    }

    private static String subscriptionFingerprint(SubscriptionItem item) {
        return fingerprint(item.url(), item.name(), item.updatedAt());
    }

    // Dart compares UTF-16 code units of jsonEncode's compact array, without escaping U+2028/U+2029.
    private static String fingerprint(Object... fields) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) out.append(',');
            if (fields[i] instanceof String text) appendJsonString(out, text);
            else out.append(fields[i]);
        }
        return out.append(']').toString();
    }

    private static void appendJsonString(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '"', '\\' -> out.append('\\').append(c);
                default -> {
                    if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                        out.append(c).append(text.charAt(++i));
                    } else if (c < 0x20 || Character.isSurrogate(c)) {
                        out.append("\\u");
                        for (int shift = 12; shift >= 0; shift -= 4) out.append(Character.forDigit((c >> shift) & 15, 16));
                    } else out.append(c);
                }
            }
        }
        out.append('"');
    }
}
