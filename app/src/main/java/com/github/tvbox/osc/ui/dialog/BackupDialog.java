package com.github.tvbox.osc.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;

import com.chad.library.adapter.base.BaseQuickAdapter;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.data.AppDataManager;
import com.github.tvbox.osc.ui.adapter.BackupAdapter;
import com.github.tvbox.osc.util.AudioTrackMemory;
import com.github.tvbox.osc.util.FileUtils;
import com.hjq.permissions.OnPermissionCallback;
import com.hjq.permissions.Permission;
import com.hjq.permissions.XXPermissions;
import com.owen.tvrecyclerview.widget.TvRecyclerView;

import org.jetbrains.annotations.NotNull;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Map;
import java.util.List;

public class BackupDialog extends BaseDialog {

    public BackupDialog(@NonNull @NotNull Context context) {
        super(context);
        setContentView(R.layout.dialog_backup);
        TvRecyclerView tvRecyclerView = ((TvRecyclerView) findViewById(R.id.list));
        BackupAdapter adapter = new BackupAdapter();
        tvRecyclerView.setAdapter(adapter);
        adapter.setNewData(allBackup());
        adapter.setOnItemChildClickListener(new BaseQuickAdapter.OnItemChildClickListener() {
            @Override
            public void onItemChildClick(BaseQuickAdapter adapter, View view, int position) {
                if (view.getId() == R.id.tvName) {
                    restore((String) adapter.getItem(position));
                }
                else if (view.getId() == R.id.tvDel) {
                    delete((String) adapter.getItem(position));
                    adapter.setNewData(allBackup());
                }
            }
        });
        findViewById(R.id.backupNow).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                backup();
                adapter.setNewData(allBackup());
            }
        });
        findViewById(R.id.storagePermission).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (XXPermissions.isGranted(getContext(), Permission.Group.STORAGE)) {
                    Toast.makeText(getContext(), "已获得存储权限", Toast.LENGTH_SHORT).show();
                } else {
                    XXPermissions.with(getContext())
                            .permission(Permission.Group.STORAGE)
                            .request(new OnPermissionCallback() {
                                @Override
                                public void onGranted(List<String> permissions, boolean all) {
                                    if (all) {
                                        adapter.setNewData(allBackup());
                                        Toast.makeText(getContext(), "已获得存储权限", Toast.LENGTH_SHORT).show();
                                    }
                                }

                                @Override
                                public void onDenied(List<String> permissions, boolean never) {
                                    if (never) {
                                        Toast.makeText(getContext(), "获取存储权限失败,请在系统设置中开启", Toast.LENGTH_SHORT).show();
                                        XXPermissions.startPermissionActivity((Activity) getContext(), permissions);
                                    } else {
                                        Toast.makeText(getContext(), "获取存储权限失败", Toast.LENGTH_SHORT).show();
                                    }
                                }
                            });
                }
            }
        });
    }

    private static File backupDirectory() {
        return new File(Environment.getExternalStorageDirectory(), "TVBoxX3/Backup");
    }

    List<String> allBackup() {
        ArrayList<String> result = new ArrayList<>();
        try {
            File file = backupDirectory();
            File[] list = file.listFiles();
            if (list == null) return result;
            Arrays.sort(list, new Comparator<File>() {
                @Override
                public int compare(File o1, File o2) {
                    if (o1.isDirectory() && o2.isFile()) return -1;
                    return o1.isFile() && o2.isDirectory() ? 1 : o2.getName().compareTo(o1.getName());
                }
            });
            if (file.exists()) {
                for (File f : list) {
                    if (result.size() > 10) {
                        FileUtils.recursiveDelete(f);
                        continue;
                    }
                    if (f.isDirectory()) {
                        result.add(f.getName());
                    }
                }
            }
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return result;
    }

    private static SharedPreferences preferences(String name) {
        return App.getInstance().getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    private static String readSettings(File file) throws IOException {
        byte[] data = FileUtils.readSimple(file);
        if (data == null || data.length != file.length()) throw new IOException("Incomplete settings");
        return new String(data, StandardCharsets.UTF_8);
    }

    private static void commit(SharedPreferences.Editor editor) throws IOException {
        if (!editor.commit()) throw new IOException("Cannot write preferences");
    }

    void restore(String dir) {
        try {
            File backup = new File(backupDirectory(), dir);
            // 完整读取并校验设置后再替换数据库，旧备份不包含音轨文件。
            Map<String, String> changes = PlaybackBackup.hawkChanges(readSettings(new File(backup, "hawk")));
            File audioFile = new File(backup, "audio_tracks");
            Map<String, Integer> tracks = audioFile.exists()
                    ? PlaybackBackup.audioTracks(readSettings(audioFile)) : null;
            if (!AppDataManager.restore(new File(backup, "sqlite"))) {
                Toast.makeText(getContext(), "数据库备份不可用", Toast.LENGTH_SHORT).show();
                return;
            }
            String cipherKey = changes.remove("cipher_key");
            if (cipherKey != null) {
                commit(preferences("crypto.KEY_256").edit().putString("cipher_key", cipherKey));
            }
            SharedPreferences.Editor hawk = preferences("Hawk2").edit();
            for (Map.Entry<String, String> entry : changes.entrySet()) {
                if (entry.getValue() == null) hawk.remove(entry.getKey());
                else hawk.putString(entry.getKey(), entry.getValue());
            }
            commit(hawk);
            if (tracks != null) {
                SharedPreferences.Editor audio = preferences(AudioTrackMemory.PREFS_NAME).edit().clear();
                for (Map.Entry<String, Integer> entry : tracks.entrySet()) {
                    audio.putInt(entry.getKey(), entry.getValue());
                }
                commit(audio);
            }
            Toast.makeText(getContext(), "恢复成功，即将自动重启应用", Toast.LENGTH_SHORT).show();
            new Handler().postDelayed(this::restartApp, 3000);
        } catch (Exception e) {
            Toast.makeText(getContext(), "恢复失败，请检查备份完整性和存储空间", Toast.LENGTH_LONG).show();
        }
    }

    private void restartApp() {
        Context context = getContext();
        if (context != null) {
            Intent i = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                context.startActivity(i);
                System.exit(0);
            }
        }
    }
    void backup() {
        File backup = new File(backupDirectory(), new SimpleDateFormat("yyyy-MM-dd-HHmmss").format(new Date()));
        if (!backup.mkdirs()) {
            Toast.makeText(getContext(), "无法创建备份目录，请检查存储权限或稍后重试", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (!AppDataManager.backup(new File(backup, "sqlite"))) {
                throw new IOException("Missing database");
            }
            // 保持原有 hawk 文件结构，音轨索引使用独立的整数快照。
            JSONObject hawk = new JSONObject(preferences("Hawk2").getAll());
            hawk.put("cipher_key", preferences("crypto.KEY_256").getString("cipher_key", null));
            JSONObject audio = new JSONObject(preferences(AudioTrackMemory.PREFS_NAME).getAll());
            if (!FileUtils.writeSimple(audio.toString().getBytes(StandardCharsets.UTF_8), new File(backup, "audio_tracks"))
                    || !FileUtils.writeSimple(hawk.toString().getBytes(StandardCharsets.UTF_8), new File(backup, "hawk"))) {
                throw new IOException("Cannot write settings");
            }
            Toast.makeText(getContext(), "备份成功", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            FileUtils.recursiveDelete(backup);
            Toast.makeText(getContext(), "备份失败，请检查存储空间", Toast.LENGTH_SHORT).show();
        }
    }

    void delete(String dir) {
        try {
            File backup = new File(backupDirectory(), dir);
            FileUtils.recursiveDelete(backup);
            Toast.makeText(getContext(), "删除成功!", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }
}