package com.aad.downloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class MainActivity extends Activity {

    private static final int REQ_CREATE_DOCUMENT = 42;
    private static final int FORMAT_ZIP = 0;
    private static final int FORMAT_APK = 1;

    private final List<AppItem> allApps = new ArrayList<>();
    private final List<AppItem> shownApps = new ArrayList<>();
    private AppAdapter adapter;
    private TextView countLabel;
    private TextView selectedLabel;
    private Button btnDownload;
    private AppItem selected;
    private int pendingFormat = FORMAT_ZIP;
    private ProgressDialog progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        countLabel = findViewById(R.id.count_label);
        selectedLabel = findViewById(R.id.selected_label);
        btnDownload = findViewById(R.id.btn_download);
        EditText search = findViewById(R.id.search);
        ListView list = findViewById(R.id.app_list);

        adapter = new AppAdapter(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            selected = shownApps.get(position);
            adapter.setItems(shownApps, selected);
            updateSelectedUi();
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                applyFilter(s.toString());
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        btnDownload.setEnabled(false);
        btnDownload.setOnClickListener(v -> showDownloadMenu());

        countLabel.setText("Loading apps…");
        loadAppsInBackground();
    }

    private void updateSelectedUi() {
        if (selected != null) {
            selectedLabel.setText("Selected: " + selected.label + "  (" + selected.packageName + ")");
            btnDownload.setEnabled(true);
        } else {
            selectedLabel.setText("No app selected — tap one in the list");
            btnDownload.setEnabled(false);
        }
    }

    // ---------- loading installed apps ----------

    private void loadAppsInBackground() {
        new Thread(() -> {
            PackageManager pm = getPackageManager();
            @SuppressWarnings("deprecation")
            List<ApplicationInfo> infos = pm.getInstalledApplications(PackageManager.GET_META_DATA);
            List<AppItem> loaded = new ArrayList<>();
            for (ApplicationInfo info : infos) {
                try {
                    AppItem item = new AppItem();
                    item.label = String.valueOf(pm.getApplicationLabel(info));
                    item.packageName = info.packageName;
                    item.systemApp = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                            || (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                    item.sourceDir = info.sourceDir;
                    item.splitDirs = info.splitSourceDirs;
                    item.targetSdk = info.targetSdkVersion;
                    item.minSdk = info.minSdkVersion;
                    try {
                        PackageInfo pi = pm.getPackageInfo(info.packageName, 0);
                        if (pi.versionName != null) item.versionName = pi.versionName;
                        item.versionCode = pi.versionCode;
                    } catch (Exception ignored) { }
                    item.icon = loadIcon(pm, info);
                    long size = 0;
                    if (item.sourceDir != null) size += new File(item.sourceDir).length();
                    if (item.splitDirs != null) {
                        for (String split : item.splitDirs) size += new File(split).length();
                    }
                    item.sizeBytes = size;
                    loaded.add(item);
                } catch (Exception ignored) { }
            }
            Collections.sort(loaded, Comparator.comparing(a -> a.label.toLowerCase(Locale.ROOT)));
            runOnUiThread(() -> {
                allApps.clear();
                allApps.addAll(loaded);
                applyFilter("");
            });
        }).start();
    }

    private Bitmap loadIcon(PackageManager pm, ApplicationInfo info) {
        try {
            Drawable d = pm.getApplicationIcon(info);
            if (d instanceof BitmapDrawable) {
                Bitmap b = ((BitmapDrawable) d).getBitmap();
                return Bitmap.createScaledBitmap(b, 96, 96, true);
            }
            Bitmap bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            d.setBounds(0, 0, 96, 96);
            d.draw(canvas);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private void applyFilter(String query) {
        shownApps.clear();
        String q = query.trim().toLowerCase(Locale.ROOT);
        for (AppItem item : allApps) {
            if (q.isEmpty()
                    || item.label.toLowerCase(Locale.ROOT).contains(q)
                    || item.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                shownApps.add(item);
            }
        }
        adapter.setItems(shownApps, selected);
        countLabel.setText(allApps.size() + " apps installed" + (shownApps.size() != allApps.size()
                ? "  •  " + shownApps.size() + " shown" : ""));
    }

    // ---------- download / share menu ----------

    private void showDownloadMenu() {
        if (selected == null) return;
        String[] options = {
                "Save as .zip  (full contents)",
                "Save as .apk  (base APK only)",
                "Share .zip",
                "Share .apk"
        };
        new AlertDialog.Builder(this)
                .setTitle("Download contents of " + selected.label + " as…")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) startSave(FORMAT_ZIP);
                    else if (which == 1) startSave(FORMAT_APK);
                    else if (which == 2) startShare(FORMAT_ZIP);
                    else startShare(FORMAT_APK);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String suggestedFileName(AppItem item, int format) {
        String ext = format == FORMAT_ZIP ? ".zip" : ".apk";
        return item.packageName + "_" + item.versionName + ext;
    }

    private String mimeFor(int format) {
        return format == FORMAT_ZIP ? "application/zip" : "application/vnd.android.package-archive";
    }

    /** Ask the user where to save (system file picker), then write the file there. */
    private void startSave(int format) {
        if (selected.splitDirs != null && selected.splitDirs.length > 0 && format == FORMAT_APK) {
            Toast.makeText(this, "Note: this app has split APKs. The .zip includes them all; .apk is base only.",
                    Toast.LENGTH_LONG).show();
        }
        pendingFormat = format;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mimeFor(format));
        intent.putExtra(Intent.EXTRA_TITLE, suggestedFileName(selected, format));
        startActivityForResult(intent, REQ_CREATE_DOCUMENT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CREATE_DOCUMENT || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || selected == null) return;
        final AppItem item = selected;
        final int format = pendingFormat;
        exportAsync(() -> {
            OutputStream out = getContentResolver().openOutputStream(uri);
            if (out == null) throw new IOException("Could not open output");
            writeContents(out, item, format);
            out.close();
        }, "Saved " + suggestedFileName(item, format));
    }

    /** Write contents to a cache file and open the share sheet. */
    private void startShare(int format) {
        final AppItem item = selected;
        exportAsync(() -> {
            File dir = new File(getCacheDir(), "shared");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File file = new File(dir, suggestedFileName(item, format));
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
                writeContents(out, item, format);
            }
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mimeFor(format));
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_SUBJECT, item.label + " (" + item.packageName + ")");
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> startActivity(Intent.createChooser(send, "Send " + file.getName())));
            return null;
        }, null);
    }

    // ---------- export workers ----------

    private interface ExportTask {
        Object run() throws Exception;
    }

    private void exportAsync(ExportTask task, String doneMessage) {
        progress = ProgressDialog.show(this, "Please wait", "Preparing contents…", true, false);
        new Thread(() -> {
            try {
                task.run();
                runOnUiThread(() -> {
                    if (progress != null && progress.isShowing()) progress.dismiss();
                    if (doneMessage != null) {
                        Toast.makeText(this, doneMessage, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (progress != null && progress.isShowing()) progress.dismiss();
                    Toast.makeText(this, "Failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void writeContents(OutputStream out, AppItem item, int format) throws IOException {
        if (format == FORMAT_APK) {
            copyFile(item.sourceDir, out);
        } else {
            ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(out));
            copyFileAsEntry(zos, item.sourceDir, "base.apk");
            if (item.splitDirs != null) {
                for (String split : item.splitDirs) {
                    copyFileAsEntry(zos, split, new File(split).getName());
                }
            }
            zos.putNextEntry(new ZipEntry("manifest.txt"));
            zos.write(manifestText(item).getBytes("UTF-8"));
            zos.closeEntry();
            zos.finish();
        }
        out.flush();
    }

    private String manifestText(AppItem item) {
        StringBuilder sb = new StringBuilder();
        sb.append("AAD export\n");
        sb.append("Label: ").append(item.label).append("\n");
        sb.append("Package: ").append(item.packageName).append("\n");
        sb.append("Version: ").append(item.versionName).append(" (").append(item.versionCode).append(")\n");
        sb.append("Target SDK: ").append(item.targetSdk).append("\n");
        sb.append("Min SDK: ").append(item.minSdk).append("\n");
        sb.append("System app: ").append(item.systemApp).append("\n");
        sb.append("Base APK: base.apk\n");
        if (item.splitDirs != null) {
            for (String split : item.splitDirs) {
                sb.append("Split APK: ").append(new File(split).getName()).append("\n");
            }
        }
        return sb.toString();
    }

    private void copyFile(String path, OutputStream out) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(path))) {
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    private void copyFileAsEntry(ZipOutputStream zos, String path, String entryName) throws IOException {
        zos.putNextEntry(new ZipEntry(entryName));
        copyFile(path, zos);
        zos.closeEntry();
    }

    // ---------- helpers ----------

    static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0);
    }
}
