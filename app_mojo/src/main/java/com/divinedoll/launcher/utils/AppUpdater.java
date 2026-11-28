package com.divinedoll.launcher.utils;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.divinedoll.launcher.R;
import com.divinedoll.launcher.Tools;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Downloads the APK of a new release and hands it to the system installer. */
public final class AppUpdater {
    private static volatile boolean sBusy;

    private AppUpdater() {}

    public static void prompt(Activity act, String tag, String apkUrl) {
        new AlertDialog.Builder(act)
                .setTitle(R.string.fork_update_title)
                .setMessage(act.getString(R.string.fork_update_message, tag))
                .setPositiveButton(R.string.fork_update_install, (d, w) -> download(act, apkUrl))
                .setNegativeButton(R.string.fork_update_later, null)
                .show();
    }

    private static void download(Activity act, String apkUrl) {
        if(sBusy) return;
        sBusy = true;
        File dir = new File(act.getCacheDir(), "updates");
        File apk = new File(dir, "DivineLauncher-update.apk");
        AlertDialog progress = new AlertDialog.Builder(act)
                .setTitle(R.string.fork_update_title)
                .setMessage(act.getString(R.string.fork_update_downloading, 0))
                .setCancelable(false)
                .show();
        new Thread(() -> {
            try {
                dir.mkdirs();
                HttpURLConnection con = (HttpURLConnection) new URL(apkUrl).openConnection();
                con.setConnectTimeout(15000);
                con.setReadTimeout(30000);
                con.setInstanceFollowRedirects(true);
                long total = con.getContentLengthLong();
                try(InputStream in = con.getInputStream(); FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[16384];
                    long done = 0;
                    int last = -1, n;
                    while((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : 0;
                        if(pct != last) {
                            last = pct;
                            final int shown = pct;
                            Tools.runOnUiThread(() -> progress.setMessage(act.getString(R.string.fork_update_downloading, shown)));
                        }
                    }
                }
                Tools.runOnUiThread(() -> {
                    progress.dismiss();
                    install(act, apk);
                });
            } catch(Exception e) {
                Tools.runOnUiThread(() -> {
                    progress.dismiss();
                    Toast.makeText(act, R.string.fork_update_failed, Toast.LENGTH_LONG).show();
                });
            } finally {
                sBusy = false;
            }
        }).start();
    }

    private static void install(Activity act, File apk) {
        if(Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(act, R.string.fork_update_allow, Toast.LENGTH_LONG).show();
            act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.getPackageName())));
            return;
        }
        Uri uri = FileProvider.getUriForFile(act, act.getPackageName() + ".updates", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        act.startActivity(intent);
    }
}
