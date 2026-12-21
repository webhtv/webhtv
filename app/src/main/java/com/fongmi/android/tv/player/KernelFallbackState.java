package com.fongmi.android.tv.player;

final class KernelFallbackState {
    private int intendedPlayer = -1;

    void recordAutomaticTransition(int from, int to) {
        if (from == to || intendedPlayer >= 0) return;
        intendedPlayer = from;
    }

    int consumeOr(int currentPlayer) {
        int intended = intendedPlayer;
        intendedPlayer = -1;
        return intended >= 0 ? intended : currentPlayer;
    }

    void clear() {
        intendedPlayer = -1;
    }
}
