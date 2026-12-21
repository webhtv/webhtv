package com.fongmi.android.tv.lanmesh;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class LanMeshBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            LanMeshService.syncState(context.getApplicationContext());
        }
    }
}
