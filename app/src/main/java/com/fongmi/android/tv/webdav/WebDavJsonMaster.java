package com.fongmi.android.tv.webdav;

import java.io.IOException;
import java.util.*;

public final class WebDavJsonMaster {
    final WebDavProtocolState state;
    final SortedMap<String, PackageInfo> packages;
    final SortedMap<String, Long> retired;
    final SortedMap<String, HistoryDeletion> historyDeletes;

    WebDavJsonMaster(WebDavProtocolState state, SortedMap<String, PackageInfo> packages, SortedMap<String, Long> retired) {
        this(state, packages, retired, new TreeMap<>());
    }

    WebDavJsonMaster(WebDavProtocolState state, SortedMap<String, PackageInfo> packages, SortedMap<String, Long> retired, SortedMap<String, HistoryDeletion> historyDeletes) {
        this.state = Objects.requireNonNull(state);
        this.packages = new TreeMap<>(packages);
        this.retired = new TreeMap<>(retired);
        this.historyDeletes = new TreeMap<>(historyDeletes);
    }

    static final class PackageInfo {
        final String id;
        final WebDavModule module;
        final byte[] hash;
        final long size;
        final SortedSet<String> members;
        PackageInfo(String id, WebDavModule module, byte[] hash, long size) { this(id, module, hash, size, Collections.emptySet()); }
        PackageInfo(String id, WebDavModule module, byte[] hash, long size, Set<String> members) {
            this.id = id; this.module = module; this.hash = hash == null ? null : hash.clone(); this.size = size;
            this.members = new TreeSet<>(members);
        }
    }

    public static final class HistoryDeletion {
        public final String id, sourceId, scope, historyKey, siteKey, vodId;
        public final int configType;
        public final long deletedAt;
        public HistoryDeletion(String id, String sourceId, int configType, String scope, String historyKey, String siteKey, String vodId, long deletedAt) {
            this.id=id; this.sourceId=sourceId; this.configType=configType; this.scope=scope;
            this.historyKey=historyKey; this.siteKey=siteKey; this.vodId=vodId; this.deletedAt=deletedAt;
        }
    }

    static void validate(WebDavJsonMaster master) throws IOException {
        WebDavProtocolState s = master.state;
        if (s.generation <= 0) throw WebDavProtocolState.invalid();
        WebDavProtocolState.bound(s.entries.size(), WebDavProtocolState.MAX_ITEMS, "index entries");
        WebDavProtocolState.bound(master.packages.size(), WebDavProtocolState.MAX_ITEMS, "packages");
        WebDavProtocolState.bound(master.retired.size(), WebDavProtocolState.MAX_ITEMS, "retired packages");
        WebDavProtocolState.bound(master.historyDeletes.size(), WebDavProtocolState.MAX_ITEMS, "history deletion events");
        Set<String> versionIds = new HashSet<>(), allMembers = new HashSet<>();
        Map<String, PackageInfo> byPackageId = new HashMap<>();
        int inlineTotal=0;
        Map<String, Set<String>> requiredMembers = new HashMap<>();
        Map<String, WebDavModule> objectModules = new HashMap<>();
        for (Map.Entry<String, WebDavProtocolState.Entry> item : s.entries.entrySet()) {
            if (!WebDavProtocolState.validKey(item.getKey()) || item.getValue()==null || item.getValue().module==null || !WebDavModule.canonical(item.getKey(),item.getValue().module)) throw WebDavProtocolState.invalid();
            List<WebDavProtocolState.Version> versions=item.getValue().versions;
            if (versions==null || versions.isEmpty() || versions.size()>WebDavProtocolState.MAX_VARIANTS || item.getValue().module.recordLike() && versions.size()!=1) throw WebDavProtocolState.invalid();
            for (WebDavProtocolState.Version v:versions) {
                if (v==null || !WebDavProtocolState.isId(v.id) || !versionIds.add(v.id) || v.clock==null || v.clock.isEmpty() || v.clock.size()>WebDavProtocolState.MAX_ACTORS) throw WebDavProtocolState.invalid();
                for (Map.Entry<String,Long> c:v.clock.entrySet()) if (!WebDavProtocolState.isId(c.getKey()) || c.getValue()==null || c.getValue()<=0) throw WebDavProtocolState.invalid();
                if (!v.deleted()) {
                    if (!WebDavProtocolState.isId(v.object) || v.hash==null || v.hash.length!=32 || v.size<0 || v.size>(v.file?WebDavProtocolState.MAX_FILE:WebDavProtocolState.MAX_DATA)) throw WebDavProtocolState.invalid();
                    if (v.inline!=null) {
                        if (v.deleted() || v.file || v.size!=v.inline.length || v.size>WebDavProtocolState.MAX_INLINE || !java.security.MessageDigest.isEqual(v.hash,sha(v.inline))) throw WebDavProtocolState.invalid();
                        inlineTotal=WebDavProtocolState.bound(inlineTotal+v.inline.length,WebDavProtocolState.MAX_INLINE_TOTAL,"inline data");
                    }
                    if (v.inline==null) {
                        requiredMembers.computeIfAbsent(v.object,k->new HashSet<>()).add(v.id);
                        WebDavModule prior=objectModules.put(v.object,item.getValue().module);
                        if(prior!=null && prior!=item.getValue().module) throw WebDavProtocolState.invalid();
                    }
                } else if (v.hash!=null || v.size!=0 || v.inline!=null) throw WebDavProtocolState.invalid();
            }
        }
        for (Map.Entry<String,PackageInfo> p:master.packages.entrySet()) {
            PackageInfo d=p.getValue();
            if (d==null || !WebDavProtocolState.isId(p.getKey()) || !p.getKey().equals(d.id) || d.module==null || d.hash==null || d.hash.length!=32 || d.size<0 || d.size>WebDavTransport.MAX_PACKAGE_BYTES || d.members==null || d.members.isEmpty()) throw WebDavProtocolState.invalid();
            for(String member:d.members) if(!WebDavProtocolState.isId(member) || !allMembers.add(member)) throw WebDavProtocolState.invalid();
            byPackageId.put(d.id,d);
        }
        for(Map.Entry<String,Set<String>> required:requiredMembers.entrySet()) {
            PackageInfo p=byPackageId.get(required.getKey());
            if(p==null || p.module!=objectModules.get(required.getKey()) || !p.members.containsAll(required.getValue())) throw WebDavProtocolState.invalid();
        }
        for(Map.Entry<String,Long> r:master.retired.entrySet()) if(!WebDavProtocolState.isId(r.getKey()) || r.getValue()==null || r.getValue()<=0) throw WebDavProtocolState.invalid();
        Set<String> deleteIds=new HashSet<>();
        for(Map.Entry<String,HistoryDeletion> e:master.historyDeletes.entrySet()) {
            HistoryDeletion d=e.getValue();
            if(d==null || !WebDavProtocolState.isId(e.getKey()) || !e.getKey().equals(d.id) || !deleteIds.add(d.id) || !WebDavProtocolState.isId(d.sourceId) || d.deletedAt<=0 || !("all".equals(d.scope)||"site".equals(d.scope)||"item".equals(d.scope)) || d.historyKey==null || d.siteKey==null || d.vodId==null) throw WebDavProtocolState.invalid();
        }
    }
    private static byte[] sha(byte[] data) throws IOException { try{return java.security.MessageDigest.getInstance("SHA-256").digest(data);}catch(Exception e){throw new IOException(e);} }
}
