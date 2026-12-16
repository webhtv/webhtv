package com.fongmi.android.tv.webdav;
import java.util.*;
public final class WebDavRunResult {
 public final boolean success;
 public final int uploaded,downloaded,deleted;
 public final List<WebDavConflict> conflicts;
 public final List<String> warnings;
 public final String message;
 public final boolean countsConfirmed;
 public final WebDavDiagnostic diagnostic;
 public WebDavRunResult(boolean success,int uploaded,int downloaded,int deleted,List<WebDavConflict> conflicts,List<String> warnings,String message) { this(success,uploaded,downloaded,deleted,conflicts,warnings,message,true,null); }
 private WebDavRunResult(boolean success,int uploaded,int downloaded,int deleted,List<WebDavConflict> conflicts,List<String> warnings,String message,boolean countsConfirmed,WebDavDiagnostic diagnostic) { this.success=success; this.uploaded=uploaded; this.downloaded=downloaded; this.deleted=deleted; this.conflicts=Collections.unmodifiableList(new ArrayList<>(conflicts)); this.warnings=Collections.unmodifiableList(new ArrayList<>(warnings)); this.message=message; this.countsConfirmed=countsConfirmed; this.diagnostic=diagnostic; }
 public static WebDavRunResult failed(String message,WebDavDiagnostic diagnostic) { return new WebDavRunResult(false,0,0,0,Collections.emptyList(),Collections.emptyList(),message,false,diagnostic); }
}
