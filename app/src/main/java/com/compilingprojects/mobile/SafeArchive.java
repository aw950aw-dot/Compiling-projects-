package com.compilingprojects.mobile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class SafeArchive {
    private static final int MAX_ENTRIES = 50000;
    private static final long MAX_PROJECT_BYTES = 2L * 1024L * 1024L * 1024L;
    private static final long MAX_TOOLCHAIN_BYTES = 8L * 1024L * 1024L * 1024L;

    private SafeArchive() {}

    static void extractProject(File zip, File destination) throws IOException {
        extract(zip, destination, MAX_PROJECT_BYTES);
    }

    static void extractToolchain(File zip, File destination) throws IOException {
        extract(zip, destination, MAX_TOOLCHAIN_BYTES);
    }

    private static void extract(File zip, File destination, long maxBytes) throws IOException {
        if (!zip.isFile() || zip.length() == 0) throw new IOException("קובץ ZIP ריק או לא תקין");
        deleteTree(destination);
        if (!destination.mkdirs() && !destination.isDirectory()) throw new IOException("לא ניתן ליצור תיקיית חילוץ");
        String root = destination.getCanonicalPath();
        long total = 0;
        int entries = 0;
        byte[] buffer = new byte[32 * 1024];

        try (ZipInputStream input = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("הארכיון מכיל יותר מדי קבצים");
                String entryName = entry.getName();
                if (entryName == null || entryName.length() == 0 || entryName.indexOf('\0') >= 0) {
                    throw new IOException("שם קובץ לא תקין בארכיון");
                }
                entryName = entryName.replace('\\', '/');
                if (entryName.startsWith("/") || entryName.matches("^[A-Za-z]:.*")) {
                    throw new IOException("הארכיון מכיל נתיב מוחלט לא בטוח");
                }
                File output = new File(destination, entryName);
                String canonical = output.getCanonicalPath();
                if (!canonical.equals(root) && !canonical.startsWith(root + File.separator)) {
                    throw new IOException("נחסמה כניסה לנתיב מחוץ לתיקיית הפרויקט: " + entryName);
                }
                if (entry.isDirectory()) {
                    if (!output.mkdirs() && !output.isDirectory()) throw new IOException("לא ניתן ליצור תיקייה: " + entryName);
                } else {
                    File parent = output.getParentFile();
                    if (parent != null && !parent.mkdirs() && !parent.isDirectory()) {
                        throw new IOException("לא ניתן ליצור תיקיית יעד");
                    }
                    try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(output))) {
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            total += count;
                            if (total > maxBytes) throw new IOException("הגודל לאחר חילוץ חורג מהמגבלה הבטוחה");
                            out.write(buffer, 0, count);
                        }
                    }
                }
                input.closeEntry();
            }
        } catch (IOException e) {
            deleteTree(destination);
            throw e;
        }
        if (entries == 0) throw new IOException("לא נמצאו קבצים בארכיון ZIP");
    }

    static File findProjectRoot(File extracted) throws IOException {
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(extracted, 0));
        File best = null;
        while (!queue.isEmpty()) {
            Node node = queue.removeFirst();
            File dir = node.file;
            if (!dir.isDirectory()) continue;
            boolean hasSettings = new File(dir, "settings.gradle").isFile()
                    || new File(dir, "settings.gradle.kts").isFile();
            boolean hasBuild = new File(dir, "build.gradle").isFile()
                    || new File(dir, "build.gradle.kts").isFile();
            boolean hasAppBuild = new File(dir, "app/build.gradle").isFile()
                    || new File(dir, "app/build.gradle.kts").isFile();
            if ((hasSettings && hasBuild) || (hasBuild && hasAppBuild)) {
                if (best == null || dir.getAbsolutePath().length() < best.getAbsolutePath().length()) best = dir;
                continue;
            }
            if (node.depth >= 4) continue;
            File[] children = dir.listFiles();
            if (children == null) continue;
            for (File child : children) {
                if (child.isDirectory() && !child.getName().startsWith(".")
                        && !"build".equals(child.getName()) && !"node_modules".equals(child.getName())) {
                    queue.addLast(new Node(child, node.depth + 1));
                }
            }
        }
        if (best == null) throw new IOException("לא זוהה פרויקט Gradle. נדרשים settings.gradle ו-build.gradle או מבנה app/build.gradle.");
        return best;
    }

    static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static final class Node {
        final File file;
        final int depth;
        Node(File file, int depth) { this.file = file; this.depth = depth; }
    }
}
