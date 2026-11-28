package com.divinedoll.launcher.modding.modpacks.api;

import android.content.Context;
import android.widget.Toast;

import com.kdt.mcgui.ProgressLayout;

import com.divinedoll.launcher.MojoApplication;
import com.divinedoll.launcher.R;
import com.divinedoll.launcher.Tools;
import com.divinedoll.launcher.instances.Instance;
import com.divinedoll.launcher.instances.Instances;
import com.divinedoll.launcher.modding.modpacks.models.ModDetail;
import com.divinedoll.launcher.progresskeeper.DownloaderProgressWrapper;
import com.divinedoll.launcher.utils.DownloadUtils;
import com.divinedoll.launcher.utils.FileUtils;
import com.divinedoll.launcher.utils.lifecycle.ContextExecutor;

import java.io.File;
import java.io.IOException;

/**
 * Downloads a single mod file into the mods folder of the selected instance.
 */
public class ModInstaller {

    public static void installSingleMod(Context context, ModpackApi api, ModDetail modDetail, int selectedVersion) {
        ProgressLayout.setProgress(ProgressLayout.INSTALL_MODPACK, 0, R.string.global_waiting);
        MojoApplication.sExecutorService.execute(() -> {
            try {
                Instance instance = Instances.loadSelectedInstance();
                if(instance == null) {
                    toast(R.string.no_instance);
                    return;
                }
                String url = modDetail.versionUrls[selectedVersion];
                if(url == null || url.isEmpty()) {
                    toast(R.string.fork_mod_no_download);
                    return;
                }
                String folder = "mods";
                if("shader".equals(modDetail.projectType)) folder = "shaderpacks";
                else if("resourcepack".equals(modDetail.projectType)) folder = "resourcepacks";
                File modsDirectory = new File(instance.getGameDirectory(), folder);
                if(!FileUtils.ensureDirectorySilently(modsDirectory)) throw new IOException("Failed to create the " + folder + " directory");

                String fileName = url.substring(url.lastIndexOf('/') + 1);
                int queryStart = fileName.indexOf('?');
                if(queryStart >= 0) fileName = fileName.substring(0, queryStart);
                File target = new File(modsDirectory, FileUtils.escapeFileName(fileName));

                byte[] downloadBuffer = new byte[8192];
                DownloadUtils.ensureSha1(target, modDetail.versionHashes[selectedVersion], () ->
                        DownloadUtils.downloadFileMonitored(url, target, downloadBuffer,
                                new DownloaderProgressWrapper(R.string.modpack_download_downloading_metadata,
                                        ProgressLayout.INSTALL_MODPACK)));
                com.divinedoll.launcher.modding.modpacks.InstalledMods.mark(modDetail);
                int extra = 0;
                if(!"shader".equals(modDetail.projectType) && !"resourcepack".equals(modDetail.projectType)) {
                    try {
                        String vid = instance.versionId;
                        extra = api.installDependencies(modDetail, selectedVersion, modsDirectory,
                                com.divinedoll.launcher.utils.Modrinth.gameVersionOf(vid),
                                com.divinedoll.launcher.utils.Modrinth.loaderOf(vid));
                    } catch (Exception ignored) {
                    }
                }
                if(extra > 0) {
                    final int n = extra;
                    ContextExecutor.executeActivity(activity -> Toast.makeText(activity,
                            activity.getString(R.string.fork_mod_installed_deps, n), Toast.LENGTH_LONG).show());
                } else {
                    toast(R.string.fork_mod_installed);
                }
            } catch (IOException e) {
                Tools.showErrorRemote(context, R.string.modpack_install_download_failed, e);
            } finally {
                ProgressLayout.clearProgress(ProgressLayout.INSTALL_MODPACK);
            }
        });
    }

    private static void toast(int resId) {
        ContextExecutor.executeActivity(activity -> Toast.makeText(activity, resId, Toast.LENGTH_SHORT).show());
    }
}
