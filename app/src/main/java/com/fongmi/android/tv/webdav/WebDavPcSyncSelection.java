package com.fongmi.android.tv.webdav;

final class WebDavPcSyncSelection {
    final boolean history;
    final boolean favorites;
    final boolean subscriptions;

    WebDavPcSyncSelection(boolean history, boolean favorites, boolean subscriptions) {
        this.history = history;
        this.favorites = favorites;
        this.subscriptions = subscriptions;
    }

    boolean any() {
        return history || favorites || subscriptions;
    }
}
