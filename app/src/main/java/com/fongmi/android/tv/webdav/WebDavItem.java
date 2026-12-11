package com.fongmi.android.tv.webdav;
import java.io.File;
import java.util.Objects;
public final class WebDavItem {
 public final String key;
 public final WebDavModule module;
 public final byte[] data;
 public final File file;
 public final long modifiedAt;
 public final String binding;
 public WebDavItem(String key, WebDavModule module, byte[] data, long modifiedAt, String binding) { this(key,module,Objects.requireNonNull(data).clone(),null,modifiedAt,binding); }
 public WebDavItem(String key, WebDavModule module, File file, long modifiedAt, String binding) { this(key,module,null,Objects.requireNonNull(file),modifiedAt,binding); }
 private WebDavItem(String key, WebDavModule module, byte[] data, File file, long modifiedAt, String binding) {
 this.key=Objects.requireNonNull(key); this.module=Objects.requireNonNull(module); this.data=data; this.file=file; this.modifiedAt=modifiedAt; this.binding=Objects.requireNonNull(binding);
 }
}
