package com.fongmi.android.tv.webdav;

import com.fongmi.android.tv.playback.ViewingRecordSyncStore;
import com.fongmi.android.tv.setting.Setting;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

public final class SyncAggregateAdapter implements WebDavAdapter, AutoCloseable {
    private final BooleanSupplier allowed;
    private final WebDavDataAdapter data = new WebDavDataAdapter();
    private final WebDavFileAdapter files = new WebDavFileAdapter();

    public SyncAggregateAdapter(BooleanSupplier allowed) {
        this.allowed = () -> allowed.getAsBoolean() && !Setting.isIncognito();
        data.setApplyAllowed(this.allowed);
        files.setApplyAllowed(this.allowed);
    }

    private void guard() throws InterruptedIOException {
        if (!allowed.getAsBoolean()) throw new InterruptedIOException("cancelled");
    }

    @Override
    public WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception {
        guard();
        Set<WebDavModule> effective = EnumSet.noneOf(WebDavModule.class);
        effective.addAll(modules);
        if (!ViewingRecordSyncStore.isEnabled()) effective.remove(WebDavModule.HISTORY);
        WebDavSnapshot first = data.capture(effective);
        guard();
        WebDavSnapshot second = files.capture(effective);
        Map<String, WebDavItem> items = new LinkedHashMap<>(first.items);
        for (Map.Entry<String, WebDavItem> entry : second.items.entrySet()) {
            if (items.put(entry.getKey(), entry.getValue()) != null) throw new IllegalStateException("Duplicate adapter ownership");
        }
        Set<WebDavModule> complete = EnumSet.noneOf(WebDavModule.class);
        complete.addAll(first.completeModules);
        complete.retainAll(second.completeModules);
        List<String> warnings = new ArrayList<>(first.warnings);
        warnings.addAll(second.warnings);
        Set<String> bindings = new HashSet<>(first.activeBindings);
        bindings.addAll(second.activeBindings);
        Set<String> partialHistory = second.completeModules.contains(WebDavModule.HISTORY) ? first.partialHistory : Collections.emptySet();
        return new WebDavSnapshot(items, complete, warnings, bindings, partialHistory, second.absentImplicitRoots);
    }

    @Override
    public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions(WebDavSnapshot expected) throws Exception {
        guard();
        return data.historyDeletions(expected);
    }

    @Override
    public boolean mergeHistoryDeletions(Map<String, WebDavJsonMaster.HistoryDeletion> events, WebDavSnapshot expected) throws Exception {
        guard();
        return data.mergeHistoryDeletions(events, expected);
    }

    @Override
    public boolean historyDeleted(WebDavItem item, Map<String, WebDavJsonMaster.HistoryDeletion> events) throws Exception {
        guard();
        return data.historyDeleted(item, events);
    }

    @Override
    public WebDavApplyResult apply(Map<String, WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception {
        guard();
        Set<String> applied = new HashSet<>();
        List<String> warnings = new ArrayList<>();
        for (WebDavAdapter adapter : new WebDavAdapter[]{data, files}) {
            guard();
            Map<String, WebDavItem> owned = new LinkedHashMap<>();
            Set<String> removed = new HashSet<>();
            for (Map.Entry<String, WebDavItem> entry : upserts.entrySet()) {
                if (ownedByFiles(entry.getKey()) != (adapter == files)) continue;
                if (entry.getValue().module == WebDavModule.HISTORY && !ViewingRecordSyncStore.isEnabled()) continue;
                owned.put(entry.getKey(), entry.getValue());
            }
            for (String key : deletes) {
                if (ownedByFiles(key) != (adapter == files)) continue;
                WebDavItem item = expected.items.get(key);
                if (item != null && item.module == WebDavModule.HISTORY && !ViewingRecordSyncStore.isEnabled()) continue;
                removed.add(key);
            }
            WebDavApplyResult result = adapter.apply(owned, removed, expected);
            applied.addAll(result.applied);
            warnings.addAll(result.warnings);
        }
        return new WebDavApplyResult(applied, warnings);
    }

    public void finish(boolean success) {
        files.finish(success && allowed.getAsBoolean());
    }

    @Override
    public void close() {
        files.close();
    }

    private static boolean ownedByFiles(String key) {
        return key.startsWith("file/") || key.startsWith("secret/gitToken/");
    }
}
