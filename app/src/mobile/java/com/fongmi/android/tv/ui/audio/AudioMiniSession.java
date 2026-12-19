package com.fongmi.android.tv.ui.audio;

import android.app.Activity;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

/** Main-thread bridge between the current playback page and the visible browser. */
public final class AudioMiniSession {
    public static final AudioMiniSession INSTANCE = new AudioMiniSession();

    public record Track(String title, String artist, String artwork, boolean playing, boolean previous, boolean next) {}

    public interface Owner {
        Track miniTrack();
        void miniToggle();
        void miniPrevious();
        void miniNext();
        void miniClose();
        void miniExpand(Activity host);
    }

    private WeakReference<Owner> active = new WeakReference<>(null);
    private Runnable listener;

    public Owner owner() {
        return active.get();
    }

    public void show(Owner owner) {
        active = new WeakReference<>(owner);
        notifyListener();
    }

    public void clear(Owner owner) {
        if (owner == null || owner != owner()) return;
        active.clear();
        notifyListener();
    }

    public void changed(Owner owner) {
        if (owner != null && owner == owner()) notifyListener();
    }

    public void act(Owner displayed, Consumer<Owner> action) {
        if (displayed != null && displayed == owner() && displayed.miniTrack() != null) action.accept(displayed);
    }

    public void listen(Runnable callback) {
        listener = callback;
        callback.run();
    }

    public void unlisten(Runnable callback) {
        if (listener == callback) listener = null;
    }

    private void notifyListener() {
        if (listener != null) listener.run();
    }
}
