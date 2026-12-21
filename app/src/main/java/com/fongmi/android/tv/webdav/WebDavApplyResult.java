package com.fongmi.android.tv.webdav;
import java.util.*;
public final class WebDavApplyResult {
 public final Set<String> applied;
 public final List<String> warnings;
 final boolean aliasesPrepared;
 public WebDavApplyResult(Set<String> applied,List<String> warnings) { this(applied, warnings, false); }
 WebDavApplyResult(Set<String> applied,List<String> warnings,boolean aliasesPrepared) {
  this.applied=Collections.unmodifiableSet(new HashSet<>(applied));
  this.warnings=Collections.unmodifiableList(new ArrayList<>(warnings));
  this.aliasesPrepared=aliasesPrepared;
 }
}
