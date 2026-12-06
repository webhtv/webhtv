package com.fongmi.android.tv.webdav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class WebDavSnapshot {
    public final Map<String, WebDavItem> items;
    public final Set<WebDavModule> completeModules;
    public final List<String> warnings;
    public final Set<String> activeBindings;

    public WebDavSnapshot(Map<String, WebDavItem> items, Set<WebDavModule> completeModules, List<String> warnings) {
        this(items, completeModules, warnings, Collections.emptySet());
    }

    public WebDavSnapshot(Map<String, WebDavItem> items, Set<WebDavModule> completeModules, List<String> warnings,
            Set<String> activeBindings) {
        this.items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        this.completeModules = Collections.unmodifiableSet(new HashSet<>(completeModules));
        this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
        this.activeBindings = Collections.unmodifiableSet(new HashSet<>(activeBindings));
    }
}
