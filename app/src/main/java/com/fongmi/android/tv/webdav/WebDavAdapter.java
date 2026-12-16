package com.fongmi.android.tv.webdav;
import java.util.*;
public interface WebDavAdapter {
 WebDavSnapshot capture(Set<WebDavModule> modules) throws Exception;
 WebDavApplyResult apply(Map<String,WebDavItem> upserts, Set<String> deletes, WebDavSnapshot expected) throws Exception;
}
