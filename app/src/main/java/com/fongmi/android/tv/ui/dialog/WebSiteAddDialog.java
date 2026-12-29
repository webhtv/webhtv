package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.ui.helper.MultiRepoTheme;
import com.fongmi.android.tv.utils.QRCode;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.web.WebSiteStore;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/**
 * 「网址站」建站 / 编辑对话框（main 源集，手机与电视同一套表单）。
 *
 * <p>手机：名称 + 网址 + 两个脚本开关；键盘在手上，不给二维码。
 * <p>电视：左侧二维码，手机扫码后在本机设置页填「名称 | 网址」一行，电视端收到即填入，
 * 省掉遥控器打字；脚本开关仍在本机确认，扫码不越过用户的开关选择。
 *
 * <p>编辑已有网址站时预填名称与网址，并把两个开关按该站文件里的当前值摆好；同一对话框
 * 也是「后期手动禁用」的入口。
 */
public final class WebSiteAddDialog extends DialogFragment {

    public interface Callback {
        /**
         * 新建或改名/改址成功，参数是刷回列表后应当高亮的站点。
         *
         * @param created 这一次是新建（不是编辑）：调用方据此决定要不要问「是否跳转到该站点」
         */
        void onSaved(Site site, boolean created);

        /** 删除成功。 */
        void onDeleted(Site site);
    }

    private TextInputEditText nameEdit;
    private TextInputEditText urlEdit;
    private SwitchCompat adblockSwitch;
    private SwitchCompat snifferSwitch;
    private Callback callback;
    private Site editing;
    private String lastKey;

    public static WebSiteAddDialog create() {
        return new WebSiteAddDialog();
    }

    public WebSiteAddDialog editing(Site site) {
        this.editing = site;
        return this;
    }

    public void show(@NonNull FragmentActivity activity, @Nullable Callback callback) {
        this.callback = callback;
        show(activity.getSupportFragmentManager(), WebSiteAddDialog.class.getSimpleName());
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);
        return dialog;
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog dialog = getDialog();
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        WindowManager.LayoutParams params = window.getAttributes();
        boolean land = ResUtil.isLand(requireContext());
        // 电视横屏要留出二维码的宽度，手机竖屏按 0.85 屏宽。
        if (land) {
            params.width = (int) (ResUtil.getScreenWidth(requireContext()) * (Util.isLeanback() ? 0.68f : 0.58f));
        } else {
            params.width = (int) (ResUtil.getScreenWidth(requireContext()) * 0.85f);
        }
        params.height = WindowManager.LayoutParams.WRAP_CONTENT;
        params.dimAmount = 0.58f;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.getDecorView().setPadding(0, 0, 0, 0);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setAttributes(params);
        window.setLayout(params.width, params.height);
        if (Util.isLeanback()) EventBus.getDefault().register(this);
    }

    @Override
    public void onStop() {
        super.onStop();
        if (Util.isLeanback() && EventBus.getDefault().isRegistered(this)) EventBus.getDefault().unregister(this);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        LinearLayout root = new LinearLayout(requireContext());
        root.setOrientation(LinearLayout.VERTICAL);
        MultiRepoTheme.applyPanel(root);
        root.setPadding(ResUtil.dp2px(24), ResUtil.dp2px(20), ResUtil.dp2px(24), ResUtil.dp2px(20));

        MaterialTextView title = new MaterialTextView(requireContext());
        title.setText(isEditing() ? R.string.web_site_edit_title : R.string.web_site_add_title);
        title.setTextColor(MultiRepoTheme.onSurface(requireContext()));
        title.setTextSize(18);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (Util.isLeanback()) buildTvContent(root);
        else buildMobileContent(root);
        return root;
    }

    private boolean isEditing() {
        return editing != null;
    }

    /** 电视端：二维码在左，表单在右。 */
    private void buildTvContent(LinearLayout root) {
        LinearLayout content = new LinearLayout(requireContext());
        content.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = ResUtil.dp2px(12);
        content.setLayoutParams(cp);

        int qrSize = ResUtil.dp2px(168);
        ImageView qrImage = new ImageView(requireContext());
        qrImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap qrBitmap = QRCode.getLightBitmap(Server.get().getAddress(4), 200, 0);
        if (qrBitmap != null) qrImage.setImageBitmap(qrBitmap);
        content.addView(qrImage, new LinearLayout.LayoutParams(qrSize, qrSize));

        LinearLayout right = new LinearLayout(requireContext());
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rp.leftMargin = ResUtil.dp2px(12);
        right.setLayoutParams(rp);

        MaterialTextView info = new MaterialTextView(requireContext());
        info.setText(ResUtil.getString(R.string.web_site_push_info, Server.get().getAddress()).replace("\uff0c", "\n"));
        info.setTextColor(MultiRepoTheme.infoText(requireContext()));
        info.setTextSize(13);
        info.setLineSpacing(ResUtil.dp2px(4), 1f);
        info.setMaxLines(3);
        right.addView(info, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addForm(right);
        content.addView(right);
        root.addView(content);
    }

    /** 手机端：纯表单。 */
    private void buildMobileContent(LinearLayout root) {
        addForm(root);
    }

    private void addForm(LinearLayout parent) {
        nameEdit = addInput(parent, R.string.web_site_name, R.string.web_site_name_hint);
        urlEdit = addInput(parent, R.string.web_site_url, R.string.web_site_url_hint);
        adblockSwitch = addSwitch(parent, R.string.web_site_adblock, R.string.web_site_adblock_summary);
        snifferSwitch = addSwitch(parent, R.string.web_site_sniffer, R.string.web_site_sniffer_summary);

        String name = "";
        String url = "";
        boolean adblock = true;
        boolean sniffer = true;
        if (isEditing()) {
            name = plainName(editing.getName());
            url = editing.getHomePage();
            adblock = WebSiteStore.adblock(editing.getKey(), true);
            sniffer = WebSiteStore.sniffer(editing.getKey(), true);
        }
        nameEdit.setText(name);
        urlEdit.setText(url);
        adblockSwitch.setChecked(adblock);
        snifferSwitch.setChecked(sniffer);
        addButtonRow(parent);
    }

    /** 列表里显示的是「名称 | web」，编辑时要把后缀摘掉，否则每改一次名就多一层后缀。 */
    private String plainName(String displayName) {
        String value = TextUtils.isEmpty(displayName) ? "" : displayName.trim();
        return value.endsWith(WebSiteStore.NAME_SUFFIX)
                ? value.substring(0, value.length() - WebSiteStore.NAME_SUFFIX.length()).trim() : value;
    }

    private void addButtonRow(LinearLayout parent) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = ResUtil.dp2px(18);

        if (isEditing()) {
            MaterialButton delete = makeButton(getString(R.string.web_site_delete), false, v -> onDelete());
            row.addView(delete);
            LinearLayout.LayoutParams leftEnd = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            leftEnd.leftMargin = ResUtil.dp2px(6);
            MaterialButton cancel = makeButton(getString(R.string.dialog_negative), false, v -> dismiss());
            row.addView(cancel, leftEnd);
        } else {
            row.addView(makeButton(getString(R.string.dialog_negative), false, v -> dismiss()));
        }

        LinearLayout.LayoutParams okParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        okParams.leftMargin = ResUtil.dp2px(12);
        row.addView(makeButton(getString(R.string.web_site_save), true, v -> onSave()), okParams);
        parent.addView(row, rowParams);
    }

    private void onSave() {
        String name = nameEdit.getText() == null ? "" : nameEdit.getText().toString().trim();
        String url = WebSiteStore.normalizeUrl(urlEdit.getText() == null ? "" : urlEdit.getText().toString());
        if (TextUtils.isEmpty(name)) {
            nameEdit.setError(getString(R.string.web_site_name_empty));
            return;
        }
        if (TextUtils.isEmpty(url)) {
            urlEdit.setError(getString(R.string.web_site_url_empty));
            return;
        }
        if (isEditing()) {
            if (!WebSiteStore.update(editing.getKey(), name, url)) {
                urlEdit.setError(getString(R.string.web_site_save_failed));
                return;
            }
        } else {
            Site created = WebSiteStore.add(name, url);
            if (created == null) {
                urlEdit.setError(getString(R.string.web_site_save_failed));
                return;
            }
            lastKey = created.getKey();
        }
        String key = isEditing() ? editing.getKey() : lastKey;
        boolean created = !isEditing();
        // 开关先落盘，再重建站点清单：刷新是从目录读的，顺序反了会把旧开关带进列表。
        WebSiteStore.setFlags(key, adblockSwitch.isChecked(), snifferSwitch.isChecked());
        com.fongmi.android.tv.api.config.VodConfig.refreshWebSites();
        Site saved = WebSiteStore.sites().stream()
                .filter(item -> item.getKey().equals(key)).findFirst().orElse(null);
        // 先收掉本表单，再交给调用方：新建后的「是否跳转」不能压在一个正在关的表单上面。
        dismiss();
        if (callback != null) callback.onSaved(saved, created);
    }

    private void onDelete() {
        Site item = editing;
        if (item == null || !WebSiteStore.delete(item.getKey())) {
            dismiss();
            return;
        }
        com.fongmi.android.tv.api.config.VodConfig.refreshWebSites();
        if (callback != null) callback.onDeleted(item);
        dismiss();
    }

    private TextInputEditText addInput(LinearLayout parent, int labelRes, int hintRes) {
        MaterialTextView label = new MaterialTextView(requireContext());
        label.setText(labelRes);
        MultiRepoTheme.applyLabel(label);
        label.setTextSize(14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ResUtil.dp2px(12);
        parent.addView(label, lp);

        TextInputEditText edit = new TextInputEditText(requireContext());
        edit.setHint(hintRes);
        edit.setTextSize(15);
        edit.setSingleLine(true);
        MultiRepoTheme.applyInput(edit);
        edit.setPadding(ResUtil.dp2px(4), ResUtil.dp2px(10), ResUtil.dp2px(4), ResUtil.dp2px(10));
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.topMargin = ResUtil.dp2px(4);
        parent.addView(edit, ep);
        return edit;
    }

    private SwitchCompat addSwitch(LinearLayout parent, int titleRes, int summaryRes) {
        SwitchCompat view = new SwitchCompat(requireContext());
        view.setText(titleRes);
        view.setTextColor(MultiRepoTheme.onSurface(requireContext()));
        view.setTextSize(14);
        view.setChecked(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ResUtil.dp2px(14);
        parent.addView(view, lp);

        MaterialTextView summary = new MaterialTextView(requireContext());
        summary.setText(summaryRes);
        summary.setTextColor(MultiRepoTheme.infoText(requireContext()));
        summary.setTextSize(12);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = ResUtil.dp2px(2);
        parent.addView(summary, sp);
        return view;
    }

    private MaterialButton makeButton(String text, boolean primary, View.OnClickListener listener) {
        MaterialButton btn = new MaterialButton(requireContext());
        btn.setAllCaps(false);
        btn.setText(text);
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(ResUtil.dp2px(40));
        btn.setInsetTop(0);
        btn.setInsetBottom(0);
        btn.setCornerRadius(ResUtil.dp2px(6));
        btn.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = ResUtil.dp2px(6);
        btn.setLayoutParams(params);
        btn.setStrokeWidth(ResUtil.dp2px(1));
        if (primary) MultiRepoTheme.filled(btn, false);
        else MultiRepoTheme.ghost(btn, false);
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            if (primary) MultiRepoTheme.filled(btn, hasFocus);
            else MultiRepoTheme.ghost(btn, hasFocus);
        });
        return btn;
    }

    /** 手机扫码回传：名称与网址分别落到对应输入框，脚本开关仍由电视上这台机器确认。 */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        if (event.type() != ServerEvent.Type.SETTING) return;
        String name = TextUtils.isEmpty(event.name()) ? "" : event.name().trim();
        String url = TextUtils.isEmpty(event.text()) ? "" : event.text().trim();
        // 一栏式输入（「名称 | 网址」）也认：页面只给一个框时把整行拆开。
        if (TextUtils.isEmpty(event.name()) && url.contains("|")) {
            int index = url.indexOf('|');
            name = url.substring(0, index).trim();
            url = url.substring(index + 1).trim();
        }
        if (nameEdit != null && !TextUtils.isEmpty(name)) nameEdit.setText(name);
        if (urlEdit != null && !TextUtils.isEmpty(url)) {
            urlEdit.setText(url);
            urlEdit.setSelection(urlEdit.getText() == null ? 0 : urlEdit.getText().length());
        }
    }
}
