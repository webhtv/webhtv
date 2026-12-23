package com.fongmi.android.tv.utils;

import android.Manifest;
import android.os.Build;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.impl.PermissionCallback;
import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.crawler.SpiderDebug;
import com.permissionx.guolindev.PermissionX;

import java.util.function.Consumer;

public class PermissionUtil {

    public static void requestAudio(FragmentActivity activity, Consumer<Boolean> callback) {
        PermissionX.init(activity).permissions(Manifest.permission.RECORD_AUDIO).request(new PermissionCallback(callback));
    }

    public static void requestFile(FragmentActivity activity, Consumer<Boolean> callback) {
        if (hasFileAccess(callback)) return;
        boolean managerAvailable = Setting.hasFileManager();
        boolean useManager = shouldRequestFileManager(Build.VERSION.SDK_INT, managerAvailable);
        SpiderDebug.log("permission", "request file access managerAvailable=%s useManager=%s", managerAvailable, useManager);
        if (useManager) PermissionX.init(activity).permissions().requestManageExternalStoragePermissionNow(new PermissionCallback(result -> finishFileRequest(callback, result)));
        else PermissionX.init(activity).permissions(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE).request(new PermissionCallback(result -> finishFileRequest(callback, result)));
    }

    public static void requestFile(Fragment fragment, Consumer<Boolean> callback) {
        if (hasFileAccess(callback)) return;
        boolean managerAvailable = Setting.hasFileManager();
        boolean useManager = shouldRequestFileManager(Build.VERSION.SDK_INT, managerAvailable);
        SpiderDebug.log("permission", "request file access managerAvailable=%s useManager=%s", managerAvailable, useManager);
        if (useManager) PermissionX.init(fragment).permissions().requestManageExternalStoragePermissionNow(new PermissionCallback(result -> finishFileRequest(callback, result)));
        else PermissionX.init(fragment).permissions(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE).request(new PermissionCallback(result -> finishFileRequest(callback, result)));
    }

    public static boolean shouldRequestFileManager(int sdkInt, boolean managerAvailable) {
        return sdkInt >= Build.VERSION_CODES.R && managerAvailable;
    }

    private static boolean hasFileAccess(Consumer<Boolean> callback) {
        if (!Setting.hasFileAccess()) return false;
        SpiderDebug.log("permission", "file access already granted");
        if (callback != null) callback.accept(true);
        return true;
    }

    private static void finishFileRequest(Consumer<Boolean> callback, boolean result) {
        boolean granted = Setting.hasFileAccess();
        SpiderDebug.log("permission", "file access request result callback=%s granted=%s", result, granted);
        if (callback != null) callback.accept(granted);
    }

    public static void requestNotify(FragmentActivity activity) {
        PermissionX.init(activity).permissions(PermissionX.permission.POST_NOTIFICATIONS).request(new PermissionCallback());
    }
}
