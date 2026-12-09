package com.fongmi.android.tv.webdav;
import java.util.*;
public final class WebDavRunResult {
 public final boolean success;
 public final int uploaded,downloaded,deleted;
 public final List<WebDavConflict> conflicts;
 public final List<String> warnings;
 public final String message;
 public final boolean countsConfirmed;
 public final int uploadedFiles,downloadedFiles;
 public final boolean transferCountsConfirmed;
 public final WebDavDiagnostic diagnostic;
 public WebDavRunResult(boolean success,int uploaded,int downloaded,int deleted,List<WebDavConflict> conflicts,List<String> warnings,String message) { this(success,uploaded,downloaded,deleted,conflicts,warnings,message,true,null); }
 private WebDavRunResult(boolean success,int uploaded,int downloaded,int deleted,List<WebDavConflict> conflicts,List<String> warnings,String message,boolean countsConfirmed,WebDavDiagnostic diagnostic) { this(success,uploaded,downloaded,deleted,conflicts,warnings,message,countsConfirmed,diagnostic,0,0,false); }
 private WebDavRunResult(boolean success,int uploaded,int downloaded,int deleted,List<WebDavConflict> conflicts,List<String> warnings,String message,boolean countsConfirmed,WebDavDiagnostic diagnostic,int uploadedFiles,int downloadedFiles,boolean transferCountsConfirmed) { this.uploadedFiles=uploadedFiles; this.downloadedFiles=downloadedFiles; this.transferCountsConfirmed=transferCountsConfirmed; this.success=success; this.uploaded=uploaded; this.downloaded=downloaded; this.deleted=deleted; this.conflicts=Collections.unmodifiableList(new ArrayList<>(conflicts)); this.warnings=Collections.unmodifiableList(new ArrayList<>(warnings)); this.message=message; this.countsConfirmed=countsConfirmed; this.diagnostic=diagnostic; }
 WebDavRunResult withTransfers(int uploadedFiles,int downloadedFiles) { return new WebDavRunResult(success,uploaded,downloaded,deleted,conflicts,warnings,message,countsConfirmed,diagnostic,uploadedFiles,downloadedFiles,true); }
 public static WebDavRunResult failed(String message,WebDavDiagnostic diagnostic) { return new WebDavRunResult(false,0,0,0,Collections.emptyList(),Collections.emptyList(),message,false,diagnostic); }
}
