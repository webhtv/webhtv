package com.fongmi.quickjs.crawler;

import com.whl.quickjs.android.QuickJSLoader;

import dalvik.system.DexClassLoader;

public class Loader {

    public Loader() {
        QuickJSLoader.init();
    }

    public Spider spider(String api, DexClassLoader dex) {
        return new Spider(api, dex);
    }

    public Spider spider(String api, DexClassLoader dex, com.fongmi.quickjs.utils.Module module) {
        return new Spider(api, dex, module);
    }
}
