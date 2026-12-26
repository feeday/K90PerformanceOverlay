package com.ppt.k90monitor;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** One monolithic APK stays byte-identical. Preserve every installed split as a separate APK. */
final class ApkArchive {
    static final class App {
        final String name, pkg, version;
        final File[] parts;
        final boolean system;
        final long size;

        App(String label, String pkg, String version, String base, String[] splits, boolean system) {
            this.name = label;
            this.pkg = pkg;
            this.version = version;
            this.system = system;
            this.parts = new File[1 + (splits == null ? 0 : splits.length)];
            parts[0] = new File(base);
            for (int i = 1; i < parts.length; i++) parts[i] = new File(splits[i - 1]);
            long total = 0;
            for (File f : parts) total += f.length();
            this.size = total;
        }

        String title() {
            String safe = version.replaceAll("[^a-zA-Z0-9._-]", "_");
            return pkg + "-" + safe.substring(0, Math.min(safe.length(), 60));
        }
    }

    interface Progress { void bytes(int index, long delta) throws InterruptedIOException; }

    static boolean singleApk(List<App> apps) {
        return apps.size() == 1 && apps.get(0).parts.length == 1;
    }

    static String fileName(List<App> apps) {
        if (apps.size() > 1) return "K90-APK-" + apps.size() + ".zip";
        return apps.get(0).title() + (singleApk(apps) ? ".apk" : ".apks");
    }

    static void write(List<App> apps, OutputStream out, Progress progress) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        if (singleApk(apps)) {
            copy(apps.get(0).parts[0], out, buffer, 0, progress);
            return;
        }
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.setLevel(0);
            for (int i = 0; i < apps.size(); i++) {
                App app = apps.get(i);
                String prefix = apps.size() == 1 ? "" : app.title() + "/";
                for (int n = 0; n < app.parts.length; n++) {
                    File file = app.parts[n];
                    String name = n == 0 ? "base.apk" : file.getName();
                    if (!name.endsWith(".apk") || name.indexOf('\\') >= 0) throw new IOException();
                    zip.putNextEntry(new ZipEntry(prefix + name));
                    copy(file, zip, buffer, i, progress);
                    zip.closeEntry();
                }
            }
        }
    }

    private static void copy(File file, OutputStream out, byte[] buffer, int index, Progress progress)
            throws IOException {
        long expected = file.length(), copied = 0;
        if (expected <= 0) throw new IOException();
        try (FileInputStream input = new FileInputStream(file)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                out.write(buffer, 0, count);
                copied += count;
                progress.bytes(index, count);
            }
        }
        if (copied != expected) throw new IOException();
    }
}
