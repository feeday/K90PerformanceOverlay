package com.ppt.k90monitor;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Only platform-authorized APK paths. Never trust a pathname from a picker or text field. */
final class AppCatalog {
    private final PackageManager pm;
    AppCatalog(PackageManager pm) { this.pm = pm; }

    static Intent launcher() {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
    }

    static final class Result {
        final Map<String, ApkArchive.App> entries = new LinkedHashMap<>();
        boolean partial;

        List<ApkArchive.App> sorted() {
            List<ApkArchive.App> result = new ArrayList<>(entries.values());
            result.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
            return result;
        }
    }

    Result scan() {
        Result result = new Result();
        // OEMs can filter each of these APIs differently. Failure of one must not erase the rest.
        try {
            for (PackageInfo p : pm.getInstalledPackages(0)) {
                if (Thread.currentThread().isInterrupted()) return result;
                if (p != null) add(result, p.applicationInfo, p);
            }
        } catch (RuntimeException denied) { result.partial = true; }
        try {
            for (ApplicationInfo a : pm.getInstalledApplications(0)) {
                if (Thread.currentThread().isInterrupted()) return result;
                add(result, a, null);
            }
        } catch (RuntimeException denied) { result.partial = true; }
        try {
            for (ResolveInfo r : pm.queryIntentActivities(launcher(), 0)) {
                if (Thread.currentThread().isInterrupted()) return result;
                if (r != null && r.activityInfo != null) add(result, r.activityInfo.applicationInfo, null);
            }
        } catch (RuntimeException denied) { result.partial = true; }
        return result;
    }

    private void add(Result target, ApplicationInfo app, PackageInfo pkg) {
        if (app == null || app.packageName == null || target.entries.containsKey(app.packageName)) return;
        try {
            if (pkg == null) pkg = info(app.packageName);
            if (pkg != null && pkg.applicationInfo != null && pkg.applicationInfo.sourceDir != null)
                app = pkg.applicationInfo;
            if (app.sourceDir != null) target.entries.put(app.packageName, describe(app, pkg));
        } catch (RuntimeException ignored) { target.partial = true; }
    }

    private PackageInfo info(String name) {
        try { return pm.getPackageInfo(name, 0); }
        catch (PackageManager.NameNotFoundException | RuntimeException denied) { return null; }
    }

    ApkArchive.App lookup(String name) {
        PackageInfo pkg = info(name);
        ApplicationInfo a = pkg == null ? null : pkg.applicationInfo;
        try {
            if (a == null || a.sourceDir == null) a = pm.getApplicationInfo(name, 0);
            if (a != null && name.equals(a.packageName) && a.sourceDir != null) return describe(a, pkg);
        } catch (PackageManager.NameNotFoundException | RuntimeException denied) { }
        return null;
    }

    private ApkArchive.App describe(ApplicationInfo a, PackageInfo p) {
        String label = a.packageName;
        try {
            CharSequence value = a.loadLabel(pm);
            if (value != null && value.length() > 0) label = value.toString();
        } catch (RuntimeException ignored) { }
        String version = p == null ? "installed" : p.versionName == null ? String.valueOf(p.versionCode) : p.versionName;
        return new ApkArchive.App(label, a.packageName, version, a.sourceDir, a.splitSourceDirs,
                (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0);
    }
}
