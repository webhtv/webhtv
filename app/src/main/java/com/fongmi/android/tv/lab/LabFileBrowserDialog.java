package com.fongmi.android.tv.lab;

import android.app.Activity;
import android.os.Environment;
import android.widget.ArrayAdapter;
import android.widget.ListView;

import androidx.appcompat.app.AlertDialog;

import com.fongmi.android.tv.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

public final class LabFileBrowserDialog {

    private final Activity activity;
    private final boolean directory;
    private final Consumer<String> callback;
    /** 多选模式：勾好后一次回一整个列表（导入多个小程序包用）。 */
    private Consumer<List<String>> multiCallback;
    private boolean multi;
    private File current;
    private List<File> files = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private ListView list;
    private AlertDialog dialog;

    public LabFileBrowserDialog(Activity activity, boolean directory, Consumer<String> callback) {
        this.activity = activity;
        this.directory = directory;
        this.callback = callback;
        this.current = Environment.getExternalStorageDirectory();
    }

    /** 多选：打开一个可勾选的文件列表，确认后把勾中的文件路径一次交回去（不选目录）。 */
    public static LabFileBrowserDialog multi(Activity activity, Consumer<List<String>> callback) {
        LabFileBrowserDialog dialog = new LabFileBrowserDialog(activity, false, null);
        dialog.multi = true;
        dialog.multiCallback = callback;
        return dialog;
    }

    public void show() {
        list = new ListView(activity);
        adapter = new ArrayAdapter<>(activity,
                multi ? android.R.layout.simple_list_item_multiple_choice : android.R.layout.simple_list_item_1,
                new ArrayList<>());
        list.setAdapter(adapter);
        if (multi) list.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        MaterialAlertDialogBuilder builder = new WebHtvAlertDialogBuilder(activity, R.style.Theme_App_Lab_Dialog)
                .setTitle(directory ? "选择目录" : (multi ? "选择文件（可多选）" : "选择文件"))
                .setView(list)
                .setNegativeButton("取消", null);
        if (multi) builder.setPositiveButton("导入选中", (d, w) -> submitChecked());
        dialog = builder.create();
        dialog.show();
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (directory && position == 0) {
                callback.accept(current.getAbsolutePath());
                dialog.dismiss();
                return;
            }
            boolean hasParentRow = current.getParentFile() != null;
            int offset = (directory ? 1 : 0) + (hasParentRow ? 1 : 0);
            int index = position - offset;
            if (index < 0) {
                goUp();
                return;
            }
            if (index >= files.size()) return;
            File file = files.get(index);
            if (file.isDirectory()) {
                current = file;
                refresh();
            } else if (multi) {
                // 多选模式：点文件只切换勾选，不关闭
            } else if (!directory) {
                callback.accept(file.getAbsolutePath());
                dialog.dismiss();
            }
        });
        refresh();
    }

    /** 多选确认：把勾中的文件路径按列表顺序交回去；一个都没勾就提示一句。 */
    private void submitChecked() {
        List<String> picked = new ArrayList<>();
        boolean hasParentRow = current.getParentFile() != null;
        int offset = hasParentRow ? 1 : 0;
        for (int position = 0; position < adapter.getCount(); position++) {
            if (!list.isItemChecked(position)) continue;
            int index = position - offset;
            if (index < 0 || index >= files.size()) continue;
            File file = files.get(index);
            if (file.isFile()) picked.add(file.getAbsolutePath());
        }
        if (picked.isEmpty()) {
            android.widget.Toast.makeText(activity, "还没有勾选文件", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        dialog.dismiss();
        multiCallback.accept(picked);
    }

    private void refresh() {
        files = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        if (directory) rows.add("【选择此目录】" + current.getAbsolutePath());
        if (current.getParentFile() != null) rows.add("..");
        File[] children = current.listFiles();
        if (children != null) {
            List<File> dirs = new ArrayList<>();
            List<File> fileList = new ArrayList<>();
            for (File file : children) {
                if (file.isDirectory()) dirs.add(file);
                else fileList.add(file);
            }
            dirs.sort(Comparator.comparing(File::getName));
            fileList.sort(Comparator.comparing(File::getName));
            files.addAll(dirs);
            files.addAll(fileList);
            for (File file : files) {
                rows.add((file.isDirectory() ? "📁 " : "📄 ") + file.getName());
            }
        } else {
            rows.add("(无法访问，请授予「所有文件访问」权限)");
        }
        if (multi) {
            // 换了目录，之前勾的位置就不再对应这些文件：先清勾选，再换数据（顺序反了勾选会残留）
            list.clearChoices();
        }
        adapter.clear();
        adapter.addAll(rows);
        if (multi) {
            dialog.setTitle(current.getAbsolutePath() + "（点文件勾选，可多选）");
        } else {
            dialog.setTitle(current.getAbsolutePath());
        }
    }

    private void goUp() {
        File parent = current.getParentFile();
        if (parent != null) {
            current = parent;
            refresh();
        }
    }
}
