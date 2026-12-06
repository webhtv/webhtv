package com.fongmi.android.tv.webdav;
import java.util.*;
public final class WebDavRunResult {
 public final boolean success;
 public final int uploaded,downloaded,deleted;
 public final List<WebDavConflict> conflicts;
 public final List<String> warnings;
 public final String message;
 public WebDavRunResult(boolean success,int uploaded,int downloaded,int deleted,List<WebDavConflict> conflicts,List<String> warnings,String message) { this.success=success; this.uploaded=uploaded; this.downloaded=downloaded; this.deleted=deleted; this.conflicts=Collections.unmodifiableList(new ArrayList<>(conflicts)); this.warnings=Collections.unmodifiableList(new ArrayList<>(warnings)); this.message=message; }
}
