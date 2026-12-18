package com.fongmi.android.tv.ui.dialog;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;

import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.databinding.DialogInfoBinding;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Map;

public class InfoDialog extends BaseAlertDialog {

    private static final String ARG_TITLE = "info_title";
    private static final String ARG_HEADER = "info_header";
    private static final String ARG_URL = "info_url";

    private DialogInfoBinding binding;
    private String header;
    private String title;
    private String url;

    public static InfoDialog create() {
        return new InfoDialog();
    }

    public InfoDialog title(CharSequence title) {
        this.title = TextUtils.isEmpty(title) ? "" : title.toString();
        return this;
    }

    public InfoDialog headers(Map<String, String> header) {
        this.header = buildHeader(header);
        return this;
    }

    public InfoDialog url(String url) {
        this.url = TextUtils.isEmpty(url) ? "" : url.startsWith("data") ? url.substring(0, Math.min(url.length(), 128)).concat("...") : url;
        return this;
    }

    public void show(FragmentActivity activity) {
        // 内容写进 arguments：旋转、进出全屏或进程重建后，同一个弹窗还能把原文恢复出来。
        Bundle args = new Bundle();
        args.putString(ARG_TITLE, title == null ? "" : title);
        args.putString(ARG_HEADER, header == null ? "" : header);
        args.putString(ARG_URL, url == null ? "" : url);
        setArguments(args);
        show(activity.getSupportFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogInfoBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return builder().setView(getBinding().getRoot());
    }

    @Override
    public void onStart() {
        super.onStart();
        setWidth(ResUtil.isLand(requireContext()) ? 0.62f : 0.92f);
    }

    @Override
    protected void initView() {
        // 重建出来的实例没有走过设置器，内容只能从 arguments 取回。
        Bundle args = getArguments();
        if (args != null) {
            title = args.getString(ARG_TITLE, "");
            header = args.getString(ARG_HEADER, "");
            url = args.getString(ARG_URL, "");
        }
        if (header == null) header = "";
        if (title == null) title = "";
        if (url == null) url = "";
        binding.url.setText(url);
        binding.title.setText(title);
        binding.header.setText(header);
        binding.title.setSingleLine(title.contains(url));
        binding.url.setVisibility(TextUtils.isEmpty(url) ? View.GONE : View.VISIBLE);
        binding.header.setVisibility(TextUtils.isEmpty(header) ? View.GONE : View.VISIBLE);
    }

    @Override
    protected void initEvent() {
        binding.url.setOnClickListener(this::onShare);
        binding.url.setOnLongClickListener(v -> onCopy(url));
        binding.header.setOnLongClickListener(v -> onCopy(header));
    }

    private void onShare(View view) {
        // 宿主没实现分享时什么都不做：不能点一下链接就崩，也不该顺手把窗关掉。
        if (!(requireActivity() instanceof Listener)) return;
        ((Listener) requireActivity()).onShare(title);
        dismiss();
    }

    private boolean onCopy(String text) {
        Util.copy(text);
        return true;
    }

    private String buildHeader(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String key : headers.keySet()) sb.append(key).append(" : ").append(headers.get(key)).append("\n");
        return Util.substring(sb.toString());
    }

    public interface Listener {

        void onShare(CharSequence title);
    }
}
