package com.aad.downloader;

import android.graphics.Bitmap;

/** One installed app on the phone. */
class AppItem {
    String label;
    String packageName;
    String versionName = "?";
    int versionCode = 0;
    int targetSdk = 0;
    int minSdk = 0;
    boolean systemApp = false;
    String sourceDir;
    String[] splitDirs;
    long sizeBytes = 0;
    Bitmap icon;
}
