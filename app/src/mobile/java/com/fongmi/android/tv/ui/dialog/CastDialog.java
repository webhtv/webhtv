package com.fongmi.android.tv.ui.dialog;

import android.app.Activity;
import android.content.Intent;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.CastVideo;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.databinding.DialogDeviceBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.dlna.DLNACast;
import com.fongmi.android.tv.dlna.DLNACastManager;
import com.fongmi.android.tv.server.LanClient;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.smb.SmbCastSource;
import com.fongmi.android.tv.ui.activity.ScanActivity;
import com.fongmi.android.tv.ui.adapter.DeviceAdapter;
import com.fongmi.android.tv.ui.custom.SpaceItemDecoration;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ScanTask;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Util;

import java.io.IOException;
import java.util.ArrayList;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Response;

public class CastDialog extends BaseBottomSheetDialog implements DeviceAdapter.OnClickListener, ScanTask.Listener, DLNACastManager.DeviceListener {

    private final FormBody.Builder body;
    private final OkHttpClient client;

    private DialogDeviceBinding binding;
    private DeviceAdapter adapter;
    private ScanTask scanTask;
    private CastVideo video;
    private boolean historyReady;
    private boolean fm;
    /** 只选一台设备来发起配对：不投屏、不要求带着片子，选中后按需走配对流程。 */
    private boolean pairing;
    private String historyName;
    private boolean sending;
    private Call castCall;

    public CastDialog() {
        scanTask = new ScanTask(this);
        body = new FormBody.Builder();
        body.add("device", Device.get().toString());
        body.add("config", Config.vod().toString());
        client = OkHttp.client(Constant.TIMEOUT_SYNC);
    }

    public static CastDialog create() {
        return new CastDialog();
    }

    public CastDialog history(History history) {
        if (history == null || TextUtils.isEmpty(history.getVodId())) return this;
        String fd = history.getVodId();
        if (fd.startsWith("/")) fd = Server.get().getAddress() + "/file" + fd.replace(Path.rootPath(), "");
        if (fd.startsWith("file")) fd = Server.get().getAddress() + "/" + fd.replace(Path.rootPath(), "").replace("://", "");
        // 本地 SMB 播放只传 SMB 连接要素（主机/共享/路径/账号），由接收端自己启动
        // SmbPlaybackProxy 并走它自己的 127.0.0.1 播放：不依赖发送端的进程、端口和局域网地址，
        // 发送端退出后接收端仍能继续播。SMB 是共享本身可达，不是发送端代理可达。
        String smb = SmbCastSource.describe(fd);
        if (!TextUtils.isEmpty(smb)) fd = smb;
        // 其余本机代理地址（HLS、文件服务等）仍要把回环地址换成局域网地址才发得出去。
        else if (fd.contains("127.0.0.1")) {
            String ip = Util.getIp();
            if (!TextUtils.isEmpty(ip)) fd = fd.replace("127.0.0.1", ip);
        }
        History copy = History.objectFrom(history.toString());
        if (copy == null) return this;
        // 发送端的本地截图在远端不存在，占位图/坏图也一并清空，让接收端按自己的非黑屏截图重新兜底。
        if (History.isMissingArtwork(copy.getVodPic())) copy.setVodPic("");
        if (History.isMissingArtwork(copy.getWallPic())) copy.setWallPic("");
        if (!TextUtils.isEmpty(historyName)) copy.setVodName(historyName);
        // 关键：用结构化的 key 重写，不再在已序列化的 JSON 里做字符串替换。
        // 旧写法 copy.toString().replace(copy.getVodId(), fd) 匹配不上——Gson 会把地址里的
        // “?”“=”等字符转义成 \u003d，导致发出去的仍是发送端本机地址，接收端连自己的
        // 127.0.0.1 失败，表现就是 0 时长、一直转圈、最后报“本地代理端口连接失败”。
        copy.setKey(copy.getSiteKey() + AppDatabase.SYMBOL + fd + AppDatabase.SYMBOL + copy.getCid());
        body.add("history", copy.toString());
        historyReady = true;
        return this;
    }

    public CastDialog history(History history, String name) {
        this.historyName = name;
        return history(history);
    }

    public CastDialog video(CastVideo video) {
        this.video = video;
        return this;
    }

    public CastDialog fm(boolean fm) {
        this.fm = fm;
        return this;
    }

    /**
     * 「局域网控制授权 · 发起配对」用这一个：同一个设备扫描框，只是选中设备不投屏，而是走配对。
     *
     * <p>投屏这条路必须既有片子又有 history 才能发（{@code historyReady}），配对不需要任何播放内容；
     * 所以这里只是换掉「选中之后做什么」，扫描、列表、刷新全部复用同一套。
     */
    public CastDialog pairing() {
        this.pairing = true;
        return this;
    }

    public void show(FragmentActivity activity) {
        for (Fragment f : activity.getSupportFragmentManager().getFragments()) if (f instanceof CastDialog) return;
        show(activity.getSupportFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogDeviceBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        binding.scan.setVisibility(fm && !pairing ? View.VISIBLE : View.GONE);
        DLNACastManager.get().init(requireActivity());
        // 配对只对「装了本 app 且在运行」的设备有意义（要 uuid 与证书指纹），DLNA 设备没有配对概念，
        // 所以配对模式下不挂 DLNA 监听，列表里只留 App 设备。
        DLNACastManager.get().setDeviceListener(pairing ? null : this);
        setRecyclerView();
        getDevice();
    }

    @Override
    protected void initEvent() {
        binding.scan.setOnClickListener(v -> onScan());
        binding.refresh.setOnClickListener(v -> onRefresh());
    }

    private void setRecyclerView() {
        binding.recycler.setHasFixedSize(false);
        binding.recycler.setAdapter(adapter = new DeviceAdapter(this));
        binding.recycler.addItemDecoration(new SpaceItemDecoration(1, 16));
    }

    private void setRecyclerVisible() {
        if (binding == null) return;
        binding.recycler.setVisibility(adapter.getItemCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void getDevice() {
        if (pairing) {
            // 配对列表只放「装了本 app 且在运行」的设备：这类设备只能由同网扫描的 /device 应答得到，
            // 设备库里的旧条目可能是已经退出的机器，所以这里不预填、扫到谁列谁。
            adapter.setItems(new ArrayList<>(), this::setRecyclerVisible);
            scanTask.startScanOnly();
            return;
        }
        adapter.setItems(Device.getAll(), () -> {
            adapter.sort(DLNACastManager.get().getRegistered(), this::setRecyclerVisible);
            if (adapter.getItemCount() == 0) onRefresh();
            else DLNACastManager.get().search();
        });
    }

    private void onScan() {
        launcher.launch(new Intent(requireActivity(), ScanActivity.class));
    }

    private void onRefresh() {
        // 配对模式下刷新＝重新扫一遍同网 App 设备；投屏那条会先 Device.delete() 清库，
        // 对「发起配对」来说等于把已经扫到的设备全删掉再等一轮，没必要。
        if (pairing) {
            adapter.clear(scanTask::startScanOnly);
            return;
        }
        adapter.clear(() -> {
            Device.delete();
            if (fm) scanTask.start();
            DLNACastManager.get().search();
            adapter.sort(DLNACastManager.get().getRegistered(), this::setRecyclerVisible);
        });
    }

    private void onCasted() {
        if (binding == null || !isAdded()) return;
        if (requireActivity() instanceof CastDialog.Listener listener) listener.onCasted();
        dismiss();
    }

    @Override
    public void onDeviceAdded(Device device) {
        if (binding == null || pairing) return;
        binding.recycler.setVisibility(View.VISIBLE);
        adapter.sort(device);
    }

    @Override
    public void onDeviceRemoved(Device device) {
        adapter.remove(device);
    }

    @Override
    public void onFind(Device device) {
        if (binding == null || (pairing && !device.isApp())) return;
        binding.recycler.setVisibility(View.VISIBLE);
        adapter.sort(device);
    }

    @Override
    public void onItemClick(Device item) {
        if (sending || binding == null) return;
        if (pairing) {
            // 配对是 App 之间的事（要 uuid 和证书指纹）：DLNA 设备不参与，直接说明。
            if (item.isDLNA()) {
                Notify.show(R.string.lan_pairing_dlna_not_needed);
                return;
            }
            Device target = LanRemotePairDialog.snapshot(item);
            DialogDeviceBinding current = binding;
            LanRemotePairDialog.withPairing(requireActivity(), target, () -> binding == current,
                    () -> {
                        Notify.show(R.string.lan_pairing_pair_done);
                        if (binding == current) dismiss();
                    },
                    () -> {});
            return;
        }
        if (item.isDLNA()) {
            if (video == null || TextUtils.isEmpty(video.url())) {
                Notify.show(R.string.cast_not_ready);
                return;
            }
            new DLNACast(video, this::onCasted).cast(item);
        } else {
            if (!historyReady) {
                Notify.show(R.string.cast_not_ready);
                return;
            }
            Device target = LanRemotePairDialog.snapshot(item);
            DialogDeviceBinding current = binding;
            FormBody payload = body.build();
            sending = true;
            LanRemotePairDialog.withPairing(requireActivity(), target, () -> binding == current,
                    () -> send(target, payload, current), () -> { if (binding == current) sending = false; });
        }
    }

    private void send(Device target, FormBody payload, DialogDeviceBinding current) {
        Task.execute(() -> {
            Call pending;
            try {
                pending = LanClient.newCall(client, target.getIp().concat("/action?do=cast"), target.getUuid(), payload);
            } catch (IOException e) {
                App.post(() -> finishCast(current, target, R.string.lan_pairing_required));
                return;
            }
            App.post(() -> {
                if (binding != current) {
                    pending.cancel();
                    return;
                }
                castCall = pending;
                pending.enqueue(new Callback() {
                    @Override
                    public void onFailure(@NonNull Call call, @NonNull IOException e) {
                        if (!call.isCanceled()) App.post(() -> finishCast(current, target, LanRemotePairDialog.connectionError(e)));
                    }

                    @Override
                    public void onResponse(@NonNull Call call, @NonNull Response response) {
                        int message;
                        try (Response res = response) {
                            if (LanRemotePairDialog.denied(res.code())) message = R.string.lan_pairing_denied;
                            else message = res.isSuccessful() && res.body() != null && "OK".equals(res.body().string())
                                    ? 0 : R.string.lan_pairing_send_failed;
                        } catch (IOException e) {
                            message = R.string.lan_pairing_send_failed;
                        }
                        int result = message;
                        if (!call.isCanceled()) App.post(() -> finishCast(current, target, result));
                    }
                });
            });
        });
    }

    private void finishCast(DialogDeviceBinding current, Device target, int message) {
        if (binding != current) return;
        sending = false;
        if (message == 0) onCasted();
        else if (LanRemotePairDialog.repairable(message)) LanRemotePairDialog.offerRepair(getActivity(), target, message);
        else Notify.show(message);
    }

    @Override
    public boolean onLongClick(Device item) {
        return false;
    }

    @Override
    public void onDestroyView() {
        if (castCall != null) castCall.cancel();
        sending = false;
        super.onDestroyView();
        DLNACastManager.get().setDeviceListener(null);
        DLNACastManager.get().release(requireActivity());
        scanTask.stop();
        binding = null;
    }

    private final ActivityResultLauncher<Intent> launcher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) scanTask.start(result.getData().getStringExtra("address"));
    });

    public interface Listener {

        void onCasted();
    }
}
