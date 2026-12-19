package com.fongmi.android.tv.webdav;
import java.util.*;
public interface WebDavAdapter {
 default boolean prepareSourceAliases(Map<String, WebDavItem> incoming, WebDavSnapshot expected) throws Exception { return false; }
 default boolean keepReferencedSource(String key, WebDavSnapshot expected) throws Exception { return false; }
 default Map<String, WebDavJsonMaster.HistoryDeletion> historyDeletions(WebDavSnapshot expected) throws Exception { return Collections.emptyMap(); }
 default boolean mergeHistoryDeletions(Map<String, WebDavJsonMaster.HistoryDeletion> events, WebDavSnapshot expected) throws Exception { return events.isEmpty(); }
 default boolean historyDeleted(WebDavItem item, Map<String, WebDavJsonMaster.HistoryDeletion> events) throws Exception { return false; }
 WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception;
 WebDavApplyResult apply(Map<String,WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception;
}
