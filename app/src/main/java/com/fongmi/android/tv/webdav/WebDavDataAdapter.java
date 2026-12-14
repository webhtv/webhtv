package com.fongmi.android.tv.webdav;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static com.fongmi.android.tv.webdav.WebDavDataCodec.*;

/** Portable rows and preferences; never invokes the destructive legacy backup restore. */
public final class WebDavDataAdapter implements WebDavAdapter {
    private final WebDavDataStore store;
    private final WebDavSourceAliases aliases;
    private java.util.function.BooleanSupplier applyAllowed = () -> true;
    void setApplyAllowed(java.util.function.BooleanSupplier allowed) { applyAllowed = Objects.requireNonNull(allowed); }
    private void requireAllowed() { if (!applyAllowed.getAsBoolean()) throw new IllegalStateException("Apply cancelled"); }
    private static final String SYMBOL = "@@@";
    public WebDavDataAdapter() { this(new WebDavDataAndroidStore()); }
    WebDavDataAdapter(WebDavDataStore store) { this(store, null); }
    WebDavDataAdapter(java.io.File directory) { this(new WebDavDataAndroidStore(), directory); }
    WebDavDataAdapter(WebDavDataStore store, java.io.File directory) { this.store = store; this.aliases = new WebDavSourceAliases(directory); }

    @Override public WebDavSnapshot capture(Set<WebDavModule> selected) throws Exception {
        final WebDavSnapshot[] result = new WebDavSnapshot[1];
        store.transaction(() -> result[0] = captureInside(selected));
        return result[0];
    }

    private WebDavSnapshot captureInside(Set<WebDavModule> selected) throws Exception {
        Map<String, WebDavItem> items = new LinkedHashMap<>();
        Set<WebDavModule> complete = new LinkedHashSet<>(selected);
        List<String> warnings = new ArrayList<>();
        Set<String> bindings = new LinkedHashSet<>();
        boolean orphanHistory = false;
        String generation = store.generation();
        aliases.load(generation);
        if (!generation.isEmpty()) bindings.add(generation);
        Map<Integer, JsonObject> configs = new LinkedHashMap<>();
        try {
            for (JsonObject config : store.rows("Config")) {
                configs.put(integer(config, "id"), config);
                String binding = sourceBinding(generation, config);
                if (!binding.isEmpty()) bindings.add(binding);
            }
        } catch (Exception e) {
            complete.removeAll(Arrays.asList(WebDavModule.CONFIG, WebDavModule.HISTORY, WebDavModule.KEEP, WebDavModule.TRACKS));
            warnings.add("Source configuration capture incomplete");
        }
        for (String table : COLUMNS.keySet()) {
            WebDavModule module = module(table);
            if (!selected.contains(module)) continue;
            if (module == WebDavModule.HISTORY && !historyAllowed()) { complete.remove(module); warnings.add("History synchronization disabled by privacy settings"); continue; }
            try {
                for (JsonObject original : store.rows(table)) {
                    // An unselected PC subscription is local-only; older v3 clients would activate it on import.
                    if (table.equals("Config") && integer(original, "type") == 0
                            && number(original, "time") == com.fongmi.android.tv.db.dao.ConfigDao.PC_CANDIDATE_TIME) continue;
                    JsonObject row = new JsonObject();
                    for (String column : COLUMNS.get(table)) row.add(column, original.get(column));
                    JsonObject source = null; boolean suffix = false;
                    String binding = generation;
                    if (table.equals("Config") || table.equals("Track") || table.equals("Device")) row.remove("id");
                    if (table.equals("History") || table.equals("Keep") && integer(row, "type") == 0) {
                        JsonObject config = configs.get(integer(row, "cid"));
                        if (config == null || text(config, "url").isEmpty()) {
                            if (module != WebDavModule.HISTORY) throw new IllegalStateException("Missing source");
                            orphanHistory = true;
                            continue;
                        }
                        source = source(config); binding = sourceBinding(generation, config);
                        suffix = stripSuffix(row, integer(original, "cid"));
                        row.remove("cid");
                    } else if (table.equals("Keep")) {
                        // Live favorites have no source relation; their cid is always a local placeholder.
                        row.remove("cid");
                    } else if (table.equals("Track")) {
                        String key = text(row, "key"); int at = key.lastIndexOf(SYMBOL);
                        if (at >= 0) {
                            try {
                                int cid = Integer.parseInt(key.substring(at + SYMBOL.length()));
                                JsonObject config = configs.get(cid);
                                if (config == null || text(config, "url").isEmpty()) throw new IllegalStateException("Missing track source");
                                source = source(config); binding = sourceBinding(generation, config); suffix = stripSuffix(row, cid);
                            } catch (NumberFormatException ignored) { }
                        }
                    }
                    if (table.equals("Config") && text(row, "url").isEmpty()) throw new IllegalStateException("Missing source URL");
                    if (table.equals("Device") && (text(row, "uuid").isEmpty() || text(row, "name").isEmpty())) throw new IllegalStateException("Missing device identity");
                    JsonObject payload = envelope(table, row, source, suffix);
                    WebDavItem item = new WebDavItem(identity(table, row, source), module, bytes(payload), number(row, "time") + number(row, "createTime"), binding);
                    if (items.put(item.key, item) != null) throw new IllegalStateException("Ambiguous portable identity");
                }
            } catch (Exception e) { complete.remove(module); warnings.add(table + " capture incomplete; deletion disabled"); }
        }
        try {
            for (Map.Entry<String, ?> entry : store.preferences().entrySet()) {
                WebDavModule module = owner(entry.getKey());
                if (module == null || !prefSelected(entry.getKey(), module, selected)) continue;
                try {
                    JsonObject row = typed(entry.getKey(), entry.getValue());
                    String key = identity("pref", row, null);
                    items.put(key, new WebDavItem(key, module, bytes(envelope("pref", row, null, false)), 0, generation));
                } catch (Exception e) {
                    for (WebDavModule selection : selected) if (prefSelected(entry.getKey(), module, Collections.singleton(selection))) complete.remove(selection);
                    warnings.add("A typed preference could not be captured");
                }
            }
        } catch (Exception e) { complete.clear(); warnings.add("Preference capture incomplete"); }
        if (selected.contains(WebDavModule.REMOTE_RELAY)) {
            try {
                for (JsonObject row : store.relays()) {
                    String key = identity("relay", row, null);
                    items.put(key, new WebDavItem(key, WebDavModule.REMOTE_RELAY, bytes(envelope("relay", row, null, false)), 0, ""));
                }
            } catch (Exception e) { complete.remove(WebDavModule.REMOTE_RELAY); warnings.add("Relay capture incomplete"); }
        }
        Set<String> partialHistory = new LinkedHashSet<>();
        if (orphanHistory) {
            if (complete.remove(WebDavModule.HISTORY)) {
                for (WebDavItem item : items.values()) {
                    if (item.module == WebDavModule.HISTORY && item.key.startsWith("db/history/") && !item.binding.isEmpty())
                        partialHistory.add(item.key);
                }
            }
            warnings.add(WebDavDiagnostic.HISTORY_SOURCE_UNAVAILABLE);
        }
        if (complete.contains(WebDavModule.HISTORY)) {
            try { bindings.add("history-events/" + digest(GSON.toJson(new TreeMap<>(store.historyDeletions())))); }
            catch (Exception e) { complete.remove(WebDavModule.HISTORY); warnings.add("History deletion capture incomplete"); }
        }
        aliases.project(items, partialHistory);
        return new WebDavSnapshot(items, complete, warnings, bindings, partialHistory);
    }

    private String sourceBinding(String generation, JsonObject config) {
        return generation.isEmpty() ? "" : generation + "/source/" + integer(config, "id") + "/" + digest(source(config).toString()) + "/" + number(config, "time");
    }
    private boolean stripSuffix(JsonObject row, int cid) {
        String key = text(row, "key"), suffix = SYMBOL + cid;
        if (!key.endsWith(suffix)) return false;
        row.addProperty("key", key.substring(0, key.length() - suffix.length())); return true;
    }
    private WebDavModule owner(String name) {
        String owner = store.preferenceOwner(name);
        for (WebDavModule module : WebDavModule.values()) if (module.id().equals(owner)) return module;
        return null;
    }
    private boolean prefSelected(String name, WebDavModule module, Set<WebDavModule> selected) {
        JsonObject row = new JsonObject(); row.addProperty("name", name);
        return module != null && WebDavModule.enables(identity("pref", row, null), module, selected);
    }
    private boolean historyAllowed() {
        Map<String, ?> prefs = store.preferences();
        return !Boolean.TRUE.equals(prefs.get("incognito")) && !Boolean.FALSE.equals(prefs.get("viewing_record_sync_enabled"));
    }
    private boolean incognito() { return Boolean.TRUE.equals(store.preferences().get("incognito")); }

    @Override public Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions(WebDavSnapshot expected) throws Exception {
        if (!expected.completeModules.contains(WebDavModule.HISTORY) || !historyAllowed()) return Collections.emptyMap();
        final Map<String, WebDavJsonMaster.HistoryDeletion>[] result = new Map[]{Collections.emptyMap()};
        store.transaction(() -> {
            requireAllowed(); WebDavSnapshot fresh=captureInside(expected.completeModules);
            if (!sameSnapshot(expected,fresh)) throw new IllegalStateException("History changed during event capture");
            result[0]=store.historyDeletions();
        });
        return result[0];
    }
    @Override public boolean mergeHistoryDeletions(Map<String, WebDavJsonMaster.HistoryDeletion> events, WebDavSnapshot expected) throws Exception {
        if (events.isEmpty()) return true;
        if (!expected.completeModules.contains(WebDavModule.HISTORY) || !historyAllowed()) return false;
        final boolean[] ok={false};
        try { store.transaction(() -> {
            requireAllowed(); if (!historyAllowed() || !expected.completeModules.contains(WebDavModule.HISTORY)) return;
            WebDavSnapshot fresh=captureInside(expected.completeModules); if (!sameSnapshot(expected,fresh)) return;
            for (WebDavJsonMaster.HistoryDeletion event : events.values()) {
                if (event==null || !WebDavProtocolState.isId(event.id) || !WebDavProtocolState.isId(event.sourceId)) throw new IllegalArgumentException("Invalid deletion event");
                store.historyDeletion(event);
            }
            for (JsonObject row : store.rows("History")) {
                JsonObject config=null; for(JsonObject candidate:store.rows("Config")) if(integer(candidate,"id")==integer(row,"cid")){config=candidate;break;}
                if(config==null) continue;
                JsonObject envelope=envelope("History",row,source(config),false);
                WebDavItem item=new WebDavItem(identity("History",row,source(config)),WebDavModule.HISTORY,bytes(envelope),number(row,"createTime"),sourceBinding(store.generation(),config));
                if(historyDeleted(item,events)) store.delete("History",row);
            }
            requireAllowed(); if (!historyAllowed()) throw new IllegalStateException("History privacy changed");
            ok[0]=true;
        }); } catch (IllegalStateException changed) { return false; }
        return ok[0];
    }
    @Override public boolean historyDeleted(WebDavItem item, Map<String, WebDavJsonMaster.HistoryDeletion> events) {
        if(item==null || item.module!=WebDavModule.HISTORY || item.key==null || events==null || events.isEmpty()) return false;
        try {
            JsonObject payload=decode(item), row=payload.getAsJsonObject("row"), source=payload.getAsJsonObject("source");
            String key=text(row,"key"); if(row.has("cid")) stripSuffix(row,integer(row,"cid")); key=text(row,"key");
            String[] parts=key.split(SYMBOL,-1); String site=parts.length>0?parts[0]:"", vod=parts.length>1?parts[1]:"";
            for(WebDavJsonMaster.HistoryDeletion event:events.values()) {
                if(event==null || integer(source,"type")!=event.configType) continue;
                String id=text(source,"syncIdentity"); if(id.isEmpty() || !aliases.sameSource(id, event.sourceId, event.configType) || number(row,"createTime")>event.deletedAt) continue;
                if("all".equals(event.scope) || "site".equals(event.scope) && Objects.equals(event.siteKey,site)
                        || "item".equals(event.scope) && ((event.siteKey != null && !event.siteKey.isEmpty() && Objects.equals(event.siteKey,site) && Objects.equals(event.vodId,vod)) || (event.historyKey != null && !event.historyKey.isEmpty() && Objects.equals(event.historyKey,key)))) return true;
            }
        } catch(Exception ignored) { }
        return false;
    }
    private boolean sameSnapshot(WebDavSnapshot a, WebDavSnapshot b) {
        if(!b.completeModules.contains(WebDavModule.HISTORY) || !a.activeBindings.containsAll(b.activeBindings)) return false;
        for (WebDavItem item : a.items.values()) if (item.module == WebDavModule.HISTORY && !same(item,b.items.get(item.key),true)) return false;
        for (WebDavItem item : b.items.values()) if (item.module == WebDavModule.HISTORY && !same(item,a.items.get(item.key),true)) return false;
        return true;
    }
    @Override public boolean prepareSourceAliases(Map<String, WebDavItem> incoming, WebDavSnapshot expected) throws Exception {
        final boolean[] changed = {false};
        store.transaction(() -> {
            changed[0] = prepareSourceAliasesInside(incoming, expected, false);
        });
        return changed[0];
    }
    private boolean prepareSourceAliasesInside(Map<String, WebDavItem> incoming, WebDavSnapshot expected, boolean lenient) throws Exception {
        requireAllowed();
        if (incognito()) throw new IllegalStateException("Privacy mode enabled");
        String generation = store.generation();
        if (generation.isEmpty() || !expected.activeBindings.contains(generation)) return false;
        aliases.load(generation);
        Map<String, JsonObject> mapped = aliases.copy();
        boolean changed = false;
        for (WebDavItem item : incoming.values()) {
            requireAllowed();
            if (incognito()) throw new IllegalStateException("Privacy mode enabled");
            try {
                if (!item.key.startsWith("db/") || item.data == null || !expected.completeModules.contains(item.module)) continue;
                if (item.module == WebDavModule.HISTORY && !historyAllowed()) continue;
                JsonObject payload = decode(item), source = payload.getAsJsonObject("source"), row = payload.getAsJsonObject("row");
                String kind = text(payload, "kind");
                boolean configuration = kind.equals("Config");
                if (row == null || !configuration && (source == null || !(kind.equals("History") || kind.equals("Keep") || kind.equals("Track")))) continue;
                if (item.module != module(kind) || !item.key.equals(identity(kind, row, source))) throw new IllegalArgumentException("Invalid source projection");
                if (configuration) source = source(row);
                JsonObject config = resolveSource(source);
                if (config == null || !expected.activeBindings.contains(sourceBinding(generation, config))) continue;
                localRow(kind, row, configuration ? null : source, payload, false);
                String localKey = configuration ? identity(kind, config, null) : identity(kind, row, source(config));
                if (localKey.equals(item.key)) continue;
                if (mapped.containsKey(localKey)) throw new IllegalStateException("Chained source mapping is not allowed");
                JsonObject entry = new JsonObject();
                entry.addProperty("localKey", localKey);
                entry.addProperty("localSourceId", text(config, "syncIdentity"));
                entry.add("source", source.deepCopy());
                JsonObject previous = mapped.get(item.key);
                JsonObject active = previous == null ? null : previous.deepCopy();
                if (active != null) active.remove("retired");
                if (active != null && !active.equals(entry)) throw new IllegalStateException("Source mapping changed");
                if (previous == null || previous.has("retired")) { mapped.put(item.key, entry); changed = true; }
            } catch (IllegalStateException | IllegalArgumentException failure) {
                if (!lenient || !applyAllowed.getAsBoolean() || incognito()) throw failure;
            }
        }
        requireAllowed();
        if (changed) aliases.save(mapped);
        return changed;
    }
    private static final class PostConfigAliases {
        final WebDavSnapshot expected;
        final boolean changed;
        final Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes;
        PostConfigAliases(WebDavSnapshot expected, boolean changed, Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes) {
            this.expected = expected; this.changed = changed; this.historyDeletes = historyDeletes;
        }
    }
    private PostConfigAliases prepareAliasesAfterConfigApply(Map<String, WebDavItem> candidates, WebDavSnapshot expected, Set<String> appliedConfigs) throws Exception {
        final PostConfigAliases[] holder = {new PostConfigAliases(expected, false, Collections.emptyMap())};
        store.transaction(() -> {
            requireAllowed();
            if (incognito()) throw new IllegalStateException("Privacy mode enabled");
            String generation = store.generation();
            WebDavSnapshot effective = expected;
            if (!generation.isEmpty() && expected.activeBindings.contains(generation)) {
                aliases.load(generation);
                Set<String> appliedConfigLocalKeys = new HashSet<>();
                for (String key : appliedConfigs) { appliedConfigLocalKeys.add(key); appliedConfigLocalKeys.add(aliases.localKey(key)); }
                Set<String> bindings = new LinkedHashSet<>(expected.activeBindings);
                for (JsonObject config : store.rows("Config")) {
                    if (integer(config, "type") == 0 && number(config, "time") == com.fongmi.android.tv.db.dao.ConfigDao.PC_CANDIDATE_TIME) continue;
                    if (!appliedConfigLocalKeys.contains(identity("Config", config, null))) continue;
                    String binding = sourceBinding(generation, config);
                    if (!binding.isEmpty()) bindings.add(binding);
                }
                effective = new WebDavSnapshot(expected.items, expected.completeModules, expected.warnings, bindings, expected.partialHistory, expected.absentImplicitRoots);
            }
            boolean changed = prepareSourceAliasesInside(candidates, effective, true);
            Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes = Collections.emptyMap();
            if (changed) {
                for (String key : candidates.keySet()) {
                    if (key.startsWith("db/history/")) { historyDeletes = store.historyDeletions(); break; }
                }
            }
            holder[0] = new PostConfigAliases(effective, changed, historyDeletes);
        });
        return holder[0];
    }

    @Override public boolean keepReferencedSource(String key, WebDavSnapshot expected) throws Exception {
        if (!key.startsWith("db/config/") || !expected.completeModules.contains(WebDavModule.CONFIG)) return false;
        WebDavItem prior = expected.items.get(key);
        if (prior == null) return false;
        final boolean[] keep = {false};
        store.transaction(() -> {
            requireAllowed(); if (incognito()) return;
            JsonObject row = decode(prior).getAsJsonObject("row");
            WebDavItem current = captureOneItem("Config", WebDavModule.CONFIG, key, row);
            if (!same(prior, current, true)) return;
            JsonObject existing = resolveSource(row);
            keep[0] = existing != null && referenced(integer(existing, "id"));
        });
        return keep[0];
    }

    @Override public WebDavApplyResult apply(Map<String, WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception {
        Set<String> applied = new LinkedHashSet<>(); Set<String> appliedLocalKeys = new HashSet<>(); List<String> warnings = new ArrayList<>();
        boolean aliasesPrepared = false;
        List<String> deleteKeys = new ArrayList<>(deletes);
        deleteKeys.sort((a, b) -> Boolean.compare(a.startsWith("db/config/"), b.startsWith("db/config/")));
        List<String> upsertKeys = new ArrayList<>(upserts.keySet());
        upsertKeys.sort((a, b) -> Boolean.compare(!a.startsWith("db/config/"), !b.startsWith("db/config/")));
        List<String> dbDeletes = new ArrayList<>(), otherDeletes = new ArrayList<>();
        for (String key : deleteKeys) { if (key.startsWith("db/")) dbDeletes.add(key); else otherDeletes.add(key); }
        List<String> configUpserts = new ArrayList<>(), otherDbUpserts = new ArrayList<>(), otherUpserts = new ArrayList<>();
        for (String key : upsertKeys) {
            if (key.startsWith("db/config/")) configUpserts.add(key);
            else if (key.startsWith("db/")) otherDbUpserts.add(key);
            else otherUpserts.add(key);
        }
        Comparator<String> newestFirst = (a, b) -> {
            WebDavItem ia = upserts.get(a), ib = upserts.get(b);
            int byTime = Long.compare(ib == null ? 0 : ib.modifiedAt, ia == null ? 0 : ia.modifiedAt);
            return byTime != 0 ? byTime : a.compareTo(b);
        };
        configUpserts.sort(newestFirst);
        otherDbUpserts.sort(newestFirst);
        for (String key : otherDeletes) applyOne(expected, key, null, applied, appliedLocalKeys, warnings, Collections.emptyMap());
        if (configUpserts.isEmpty()) {
            applyDependentDbUpserts(expected, dbDeletes, otherDbUpserts, upserts, applied, appliedLocalKeys, warnings, Collections.emptyMap());
        } else {
            applyDbBatch(expected, dbDeletes, configUpserts, upserts, applied, appliedLocalKeys, warnings, Collections.emptyMap());
            Set<String> appliedConfigs = new LinkedHashSet<>();
            List<String> failedConfigs = new ArrayList<>();
            for (String key : configUpserts) { if (applied.contains(key)) appliedConfigs.add(key); else failedConfigs.add(key); }
            WebDavSnapshot effectiveExpected = expected;
            Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes = Collections.emptyMap();
            if (!appliedConfigs.isEmpty() && (!otherDbUpserts.isEmpty() || !failedConfigs.isEmpty())) {
                if (!applyAllowed.getAsBoolean()) return new WebDavApplyResult(applied, warnings, false);
                Map<String, WebDavItem> candidates = new LinkedHashMap<>();
                for (String key : failedConfigs) candidates.put(key, upserts.get(key));
                for (String key : otherDbUpserts) candidates.put(key, upserts.get(key));
                try {
                    PostConfigAliases post = prepareAliasesAfterConfigApply(candidates, expected, appliedConfigs);
                    effectiveExpected = post.expected;
                    aliasesPrepared = post.changed;
                    historyDeletes = post.historyDeletes;
                } catch (IllegalStateException cancelled) {
                    if (!applyAllowed.getAsBoolean()) return new WebDavApplyResult(applied, warnings, false);
                    throw cancelled;
                }
            }
            if (!otherDbUpserts.isEmpty()) {
                applyDependentDbUpserts(effectiveExpected, Collections.emptyList(), otherDbUpserts, upserts, applied, appliedLocalKeys, warnings, historyDeletes);
            }
        }
        for (String key : otherUpserts) applyOne(expected, key, upserts.get(key), applied, appliedLocalKeys, warnings, Collections.emptyMap());
        return new WebDavApplyResult(applied, warnings, aliasesPrepared);
    }
    private void applyDependentDbUpserts(WebDavSnapshot expected, List<String> dbDeletes, List<String> dbUpserts, Map<String, WebDavItem> upserts,
            Set<String> applied, Set<String> appliedLocalKeys, List<String> warnings, Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes) {
        List<String> primary = new ArrayList<>(), secondary = new ArrayList<>();
        Set<String> seenLocalKeys = new HashSet<>();
        for (String key : dbUpserts) {
            if (seenLocalKeys.add(aliases.localKey(key))) primary.add(key);
            else secondary.add(key);
        }
        applyDbBatch(expected, dbDeletes, primary, upserts, applied, appliedLocalKeys, warnings, historyDeletes);
        if (!secondary.isEmpty()) {
            applyDbBatch(expected, Collections.emptyList(), secondary, upserts, applied, appliedLocalKeys, warnings, historyDeletes);
        }
    }
    private void applyDbBatch(WebDavSnapshot expected, List<String> dbDeletes, List<String> dbUpserts, Map<String, WebDavItem> upserts,
            Set<String> applied, Set<String> appliedLocalKeys, List<String> warnings, Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes) {
        if (dbDeletes.size() + dbUpserts.size() > 1) {
            Set<String> batchApplied = new LinkedHashSet<>(applied);
            Set<String> batchLocalKeys = new HashSet<>(appliedLocalKeys);
            try {
                store.transaction(() -> {
                    for (String key : dbDeletes) applyOneInside(expected, key, null, batchApplied, batchLocalKeys, historyDeletes);
                    for (String key : dbUpserts) applyOneInside(expected, key, upserts.get(key), batchApplied, batchLocalKeys, historyDeletes);
                });
                applied.addAll(batchApplied);
                appliedLocalKeys.addAll(batchLocalKeys);
            } catch (Exception fallback) {
                for (String key : dbDeletes) applyOne(expected, key, null, applied, appliedLocalKeys, warnings, historyDeletes);
                for (String key : dbUpserts) applyOne(expected, key, upserts.get(key), applied, appliedLocalKeys, warnings, historyDeletes);
            }
        } else {
            for (String key : dbDeletes) applyOne(expected, key, null, applied, appliedLocalKeys, warnings, historyDeletes);
            for (String key : dbUpserts) applyOne(expected, key, upserts.get(key), applied, appliedLocalKeys, warnings, historyDeletes);
        }
    }
    private void applyOne(WebDavSnapshot expected, String key, WebDavItem desired, Set<String> applied, Set<String> appliedLocalKeys,
            List<String> warnings, Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes) {
        if (!key.startsWith("db/") && !key.startsWith("pref/") && !key.startsWith("relay/")) return;
        try {
            store.transaction(() -> applyOneInside(expected, key, desired, applied, appliedLocalKeys, historyDeletes));
        } catch (Exception e) {
            applied.remove(key);
            if (warnings.size() < 5 && (e instanceof IllegalStateException || e instanceof IllegalArgumentException)) {
                try { android.util.Log.w("WebDAV", "apply_pending key=" + key.substring(0, Math.min(18, key.length())) + " msg=" + e.getMessage()); } catch (Throwable ignored) { }
            }
            warnings.add("Data item pending (" + key.substring(0, Math.min(24, key.length())) + "): " + safeReason(e));
        }
    }
    private void applyOneInside(WebDavSnapshot expected, String key, WebDavItem desired, Set<String> applied, Set<String> appliedLocalKeys,
            Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletes) throws Exception {
                requireAllowed();
                if (incognito()) throw new IllegalStateException("Privacy mode enabled");
                Set<WebDavModule> scope = new LinkedHashSet<>(expected.completeModules);
                WebDavItem prior = expected.items.get(key);
                WebDavItem basis = desired == null ? prior : desired;
                if (basis == null) return;
                if (!key.equals(basis.key)) throw new IllegalArgumentException("Mismatched key");
                JsonObject payload = decode(basis); String kind = text(payload, "kind");
                JsonObject row = payload.getAsJsonObject("row");
                JsonObject source = payload.has("source") ? payload.getAsJsonObject("source") : null;
                WebDavModule owner = kind.equals("pref") ? owner(text(row, "name")) : kind.equals("relay") ? WebDavModule.REMOTE_RELAY : module(kind);
                boolean partial = owner == WebDavModule.HISTORY && kind.equals("History") && prior != null
                        && desired != null && expected.partialHistory.contains(key);
                boolean selected = kind.equals("pref") ? prefSelected(text(row, "name"), owner, scope) : scope.contains(owner) || partial;
                if (owner == null || basis.module != owner || !selected || !key.equals(identity(kind, row, source))) throw new IllegalArgumentException("Item outside selected scope");
                if (owner == WebDavModule.HISTORY && !historyAllowed()) throw new IllegalStateException("History disabled");
                WebDavItem current = captureOneItem(kind, owner, key, row);
                if (!same(prior, current, true) && desired != null && same(desired, current, false)
                        && (prior == null ? expected.activeBindings.contains(current.binding) : sameBinding(prior, current))
                        && appliedLocalKeys.contains(aliases.localKey(key))) {
                    requireAllowed(); applied.add(key); appliedLocalKeys.add(aliases.localKey(key)); return;
                }
                if (!same(prior, current, true))
                    throw new IllegalStateException("Local value changed");
                requireAllowed();
                if (kind.equals("pref")) {
                    store.preference(text(row, "name"), desired == null ? null : untyped(row), prior == null ? null : untyped(decode(prior).getAsJsonObject("row")), this::requireAllowed);
                } else if (kind.equals("relay")) {
                    if (desired == null) throw new IllegalStateException("Relay deletion would remove local trust");
                    store.relay(row, prior == null ? null : decode(prior).getAsJsonObject("row"), this::requireAllowed);
                } else {
                    if (desired == null && aliases.get(key) != null) {
                        requireAllowed(); aliases.retire(key); applied.add(key); appliedLocalKeys.add(aliases.localKey(key)); return;
                    }
                    if (desired == null && current == null) { applied.add(key); appliedLocalKeys.add(aliases.localKey(key)); return; }
                JsonObject local = localRow(kind, row, source, payload, desired != null && !partial);
                JsonObject existing = findExisting(kind, local);
                if (kind.equals("Config") && existing != null) {
                    if (aliases.get(key) != null) local.add("syncIdentity", existing.get("syncIdentity"));
                    else if (desired != null && !text(existing, "syncIdentity").isEmpty()
                            && !text(existing, "syncIdentity").equals(text(local, "syncIdentity")))
                        throw new IllegalStateException("Source identity mismatch; alias required");
                }
                    if (partial) {
                        JsonObject old = decode(prior);
                        JsonObject mapped = localRow(kind, old.getAsJsonObject("row"), old.getAsJsonObject("source"), old, false);
                        if (existing == null || !text(local, "key").equals(text(mapped, "key")) || integer(local, "cid") != integer(mapped, "cid"))
                            throw new IllegalStateException("Partial history cannot insert or change source");
                    }
                    if (desired == null) {
                        if (existing != null && kind.equals("Config") && referenced(integer(existing, "id"))) throw new IllegalStateException("Source still referenced by local records");
                        if (existing != null) store.delete(kind, existing);
                    } else {
                        if (kind.equals("History") && (store.historyBlocked(local, source) || !historyDeletes.isEmpty() && historyDeleted(desired, historyDeletes)))
                            throw new IllegalStateException("Local playback deletion protects this record");
                        if (existing != null && (kind.equals("History") || kind.equals("Keep")) && integer(existing, "cid") != integer(local, "cid")) throw new IllegalStateException("Record key belongs to another source");
                        if (kind.equals("Config") && (!storedAliases(local).isEmpty() || existing != null && (!storedAliases(existing).isEmpty() || !text(existing,"url").equals(text(local,"url"))))) {
                    Set<String> aliases = storedAliases(local);
                    if (existing != null) {
                        aliases.addAll(storedAliases(existing));
                        String oldUrl=text(existing,"url"), newUrl=text(local,"url");
                        if (!oldUrl.isEmpty() && !oldUrl.equals(newUrl)) aliases.add(oldUrl);
                    }
                    local.addProperty("syncAddressAliasesJson", GSON.toJson(aliases));
                }
                store.put(kind, local, existing);
                    }
                }
                WebDavItem after = captureOneItem(kind, owner, key, row);
                if (!same(desired, after, false) || partial && (after == null || after.binding.isEmpty() || !sameBinding(prior, after)))
                    throw new IllegalStateException("Stored value not confirmed");
                requireAllowed();
                applied.add(key);
                appliedLocalKeys.add(aliases.localKey(key));
    }
    private WebDavItem captureOneItem(String kind, WebDavModule owner, String key, JsonObject portableRow) throws Exception {
        String generation = store.generation();
        aliases.load(generation);
        JsonObject alias = aliases.get(key);
        if (alias != null) return aliases.project(key, captureOneItem(kind, owner, text(alias, "localKey"), portableRow));
        if (kind.equals("pref")) {
            String name = text(portableRow, "name");
            Map<String, ?> prefs = store.preferences();
            if (!prefs.containsKey(name)) return null;
            JsonObject typedRow = typed(name, prefs.get(name));
            return new WebDavItem(key, owner, bytes(envelope("pref", typedRow, null, false)), 0, generation);
        }
        if (kind.equals("relay")) {
            for (JsonObject candidate : store.relays()) {
                if (key.equals(identity("relay", candidate, null)))
                    return new WebDavItem(key, WebDavModule.REMOTE_RELAY, bytes(envelope("relay", candidate, null, false)), 0, "");
            }
            return null;
        }
        Map<Integer, JsonObject> configs = Collections.emptyMap();
        if (kind.equals("History") || kind.equals("Keep") || kind.equals("Track")) {
            configs = new LinkedHashMap<>();
            for (JsonObject config : store.rows("Config")) configs.put(integer(config, "id"), config);
        }
        WebDavItem matched = null;
        for (JsonObject original : store.rows(kind)) {
            if (kind.equals("History")) {
                String target = text(portableRow, "key"), raw = text(original, "key");
                if (!raw.equals(target) && !raw.equals(target + SYMBOL + integer(original, "cid"))) continue;
            }
            if (kind.equals("Config") && integer(original, "type") == 0
                    && number(original, "time") == com.fongmi.android.tv.db.dao.ConfigDao.PC_CANDIDATE_TIME) continue;
            JsonObject copy = new JsonObject();
            for (String column : COLUMNS.get(kind)) copy.add(column, original.get(column));
            JsonObject src = null; boolean suffix = false; String binding = generation;
            if (kind.equals("Config") || kind.equals("Track") || kind.equals("Device")) copy.remove("id");
            if (kind.equals("History") || kind.equals("Keep") && integer(copy, "type") == 0) {
                JsonObject config = configs.get(integer(copy, "cid"));
                if (config == null || text(config, "url").isEmpty()) {
                    if (owner != WebDavModule.HISTORY) throw new IllegalStateException("Missing source");
                    continue;
                }
                src = source(config); binding = sourceBinding(generation, config);
                suffix = stripSuffix(copy, integer(original, "cid"));
                copy.remove("cid");
            } else if (kind.equals("Keep")) {
                copy.remove("cid");
            } else if (kind.equals("Track")) {
                String rawKey = text(copy, "key"); int at = rawKey.lastIndexOf(SYMBOL);
                if (at >= 0) {
                    try {
                        int cid = Integer.parseInt(rawKey.substring(at + SYMBOL.length()));
                        JsonObject config = configs.get(cid);
                        if (config == null || text(config, "url").isEmpty()) throw new IllegalStateException("Missing track source");
                        src = source(config); binding = sourceBinding(generation, config); suffix = stripSuffix(copy, cid);
                    } catch (NumberFormatException ignored) { }
                }
            }
            if (kind.equals("Config") && text(copy, "url").isEmpty()) throw new IllegalStateException("Missing source URL");
            if (kind.equals("Device") && (text(copy, "uuid").isEmpty() || text(copy, "name").isEmpty())) throw new IllegalStateException("Missing device identity");
            if (!key.equals(identity(kind, copy, src))) continue;
            JsonObject payload = envelope(kind, copy, src, suffix);
            WebDavItem item = new WebDavItem(key, owner, bytes(payload), number(copy, "time") + number(copy, "createTime"), binding);
            if (matched != null) throw new IllegalStateException("Ambiguous portable identity");
            matched = item;
        }
        return matched;
    }
    private String safeReason(Exception e) {
        if (e instanceof IllegalStateException || e instanceof IllegalArgumentException) return "local change, protected data, or invalid payload";
        return "storage operation failed";
    }
    private JsonObject decode(WebDavItem item) {
        if (item.data == null || item.data.length > 4 * 1024 * 1024) throw new IllegalArgumentException("Invalid data payload");
        return JsonParser.parseString(new String(item.data, StandardCharsets.UTF_8)).getAsJsonObject();
    }
    private boolean sameBinding(WebDavItem a, WebDavItem b) {
        return a != null && b != null && a.binding.equals(b.binding);
    }
    private boolean same(WebDavItem a, WebDavItem b, boolean binding) {
        if (a == null || b == null) return a == b;
        return a.module == b.module && Arrays.equals(a.data, b.data) && (!binding || Objects.equals(a.binding, b.binding));
    }
    private JsonObject localRow(String kind, JsonObject portable, JsonObject source, JsonObject payload, boolean createSource) throws Exception {
        JsonObject row = portable.deepCopy();
        if (!COLUMNS.containsKey(kind)) throw new IllegalArgumentException("Unknown table");
        if (source != null && !kind.equals("History") && !kind.equals("Keep") && !kind.equals("Track")) throw new IllegalArgumentException("Unexpected source");
        Set<String> allowed = new HashSet<>(Arrays.asList(COLUMNS.get(kind)));
        allowed.remove("id"); allowed.remove("cid");
        if (!row.keySet().equals(allowed)) throw new IllegalArgumentException("Incomplete portable row");
        if (kind.equals("History") || kind.equals("Keep") && integer(row, "type") == 0 || source != null) {
            if (source == null || text(source, "url").isEmpty() || source.size() != 4) throw new IllegalArgumentException("Missing source");
            JsonObject config = null;
            config = resolveSource(source);
            if (config == null && createSource) {
                JsonObject identity = new JsonObject(); identity.add("url", source.get("url")); identity.add("type", source.get("type")); identity.addProperty("time", 0L);
                identity.add("syncIdentity", source.get("syncIdentity")); identity.add("syncAddressAliasesJson", source.get("syncAddressAliasesJson"));
                for (String field : Arrays.asList("json", "name", "logo", "home", "parse")) identity.add(field, JsonNull.INSTANCE);
                store.put("Config", identity, null);
                config = resolveSource(source);
            }
            if (config == null) throw new IllegalStateException("Source not found");
            int cid = integer(config, "id");
            if (kind.equals("History") || kind.equals("Keep")) row.addProperty("cid", cid);
            if (payload.has("cidSuffix") && payload.get("cidSuffix").getAsBoolean()) row.addProperty("key", text(row, "key") + SYMBOL + cid);
        } else if (kind.equals("Keep")) row.addProperty("cid", 0);
        return row;
    }
    private Set<String> storedAliases(JsonObject row) {
        Set<String> result = new LinkedHashSet<>();
        try { for (JsonElement value : JsonParser.parseString(text(row, "syncAddressAliasesJson")).getAsJsonArray()) if (value.isJsonPrimitive() && !value.getAsString().isEmpty()) result.add(value.getAsString()); } catch (Exception ignored) { }
        return result;
    }
    private Set<String> addresses(JsonObject row) {
        Set<String> result = new TreeSet<>();
        String url = text(row, "url"); if (!url.isEmpty()) result.add(url);
        try { for (JsonElement value : JsonParser.parseString(text(row, "syncAddressAliasesJson")).getAsJsonArray()) if (value.isJsonPrimitive() && !value.getAsString().isEmpty()) result.add(value.getAsString()); } catch (Exception ignored) { }
        return result;
    }
    private JsonObject resolveSource(JsonObject portable) throws Exception {
        List<JsonObject> ids = new ArrayList<>(), aliases = new ArrayList<>();
        Set<String> remote = addresses(portable);
        for (JsonObject candidate : store.rows("Config")) {
            if (integer(candidate, "type") != integer(portable, "type")) continue;
            if (!text(portable, "syncIdentity").isEmpty() && text(candidate, "syncIdentity").equals(text(portable, "syncIdentity"))) ids.add(candidate);
            Set<String> common = addresses(candidate); common.retainAll(remote);
            if (!common.isEmpty()) aliases.add(candidate);
        }
        List<JsonObject> matches = ids.isEmpty() ? aliases : ids;
        if (matches.size() > 1) throw new IllegalStateException("Ambiguous source identity");
        return matches.isEmpty() ? null : matches.get(0);
    }
    private JsonObject findExisting(String table, JsonObject row) throws Exception {
        if (table.equals("Config")) return resolveSource(row);
        for (JsonObject candidate : store.rows(table)) {
            boolean match;
            if (table.equals("Device")) match = Objects.equals(candidate.get("uuid"), row.get("uuid")) && Objects.equals(candidate.get("name"), row.get("name"));
            else if (table.equals("Track")) match = Objects.equals(candidate.get("key"), row.get("key")) && Objects.equals(candidate.get("type"), row.get("type"));
            else match = Objects.equals(candidate.get(table.equals("Live") ? "name" : "key"), row.get(table.equals("Live") ? "name" : "key"));
            if (match) return candidate;
        }
        return null;
    }
    private boolean referenced(int cid) throws Exception {
        for (String table : Arrays.asList("History", "Keep")) for (JsonObject row : store.rows(table)) if (integer(row, "cid") == cid) return true;
        for (JsonObject row : store.rows("Track")) if (text(row, "key").endsWith(SYMBOL + cid)) return true;
        return false;
    }
}
