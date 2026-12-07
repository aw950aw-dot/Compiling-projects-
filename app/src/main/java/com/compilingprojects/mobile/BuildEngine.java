package com.compilingprojects.mobile;

import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class BuildEngine {
    interface Listener {
        void onLine(String line, int completedTasks, int totalTasks, long elapsedMs);
    }

    static final class Toolchain {
        final File root, jdk, gradle, sdk, gradleUserHome, shell;
        Toolchain(File root, File jdk, File gradle, File sdk, File gradleUserHome, File shell) {
            this.root = root; this.jdk = jdk; this.gradle = gradle;
            this.sdk = sdk; this.gradleUserHome = gradleUserHome; this.shell = shell;
        }
    }

    static final class Result {
        final int exitCode;
        final File apk;
        final File log;
        final String diagnosis;
        Result(int exitCode, File apk, File log, String diagnosis) {
            this.exitCode = exitCode; this.apk = apk; this.log = log; this.diagnosis = diagnosis;
        }
        boolean success() { return exitCode == 0 && apk != null && apk.isFile(); }
    }

    private static final Pattern TASK = Pattern.compile("^> Task (:[^ ]+)");
    private static final Pattern TOTAL = Pattern.compile("APK_BUILDER_TASK_COUNT=(\\d+)");
    private volatile Process process;

    Result build(File project, Toolchain tools, File outputDir, Listener listener) throws Exception {
        if (Build.VERSION.SDK_INT < 26) throw new IOException("נדרש Android 8.0 ומעלה");
        File javaExecutable = new File(tools.jdk, "bin/java");
        File gradleScript = new File(tools.gradle, "bin/gradle");
        File androidJar = new File(tools.sdk, "platforms/android-35/android.jar");
        File aapt2 = new File(tools.sdk, "build-tools/35.0.0/aapt2");
        if (!javaExecutable.isFile() || !javaExecutable.canExecute()
                || !gradleScript.isFile() || !androidJar.isFile()
                || !aapt2.isFile() || !aapt2.canExecute()) {
            throw new IOException("חסרים רכיבים ברי-הרצה: JDK/Gradle/Android platform 35/ARM64 aapt2");
        }
        if (!tools.gradleUserHome.isDirectory()) {
            throw new IOException("חסר מטמון Gradle המקומי. לא ניתן לבנות אופליין בלי מטמון תלויות.");
        }
        if (!outputDir.exists() && !outputDir.mkdirs()) throw new IOException("לא ניתן ליצור תיקיית פלט");

        File initScript = new File(project, ".apkbuilder-init.gradle");
        writeText(initScript, "gradle.taskGraph.whenReady { graph -> println('APK_BUILDER_TASK_COUNT=' + graph.allTasks.size()) }\n");

        String task = new File(project, "app").isDirectory() ? ":app:assembleDebug" : "assembleDebug";
        List<String> command = new ArrayList<>();
        command.add("/system/bin/sh");
        command.add(gradleScript.getAbsolutePath());
        command.add("--offline");
        command.add("--no-daemon");
        command.add("--console=plain");
        command.add("--stacktrace");
        command.add("--max-workers=1");
        command.add("-Dorg.gradle.jvmargs=-Xmx768m -XX:MaxMetaspaceSize=384m -Dfile.encoding=UTF-8");
        command.add("-Pkotlin.compiler.execution.strategy=in-process");
        command.add("-Pandroid.aapt2FromMavenOverride=" + aapt2.getAbsolutePath());
        command.add("-I");
        command.add(initScript.getAbsolutePath());
        command.add(task);

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(project);
        builder.redirectErrorStream(true);
        java.util.Map<String, String> env = builder.environment();
        File prefix = new File(tools.root, "usr");
        File tmp = new File(tools.root, "tmp");
        File home = new File(tools.root, "build-home");
        if (!home.exists() && !home.mkdirs()) throw new IOException("לא ניתן ליצור HOME לסביבת הבנייה");
        env.put("JAVA_HOME", tools.jdk.getAbsolutePath());
        env.put("ANDROID_HOME", tools.sdk.getAbsolutePath());
        env.put("ANDROID_SDK_ROOT", tools.sdk.getAbsolutePath());
        env.put("GRADLE_USER_HOME", tools.gradleUserHome.getAbsolutePath());
        env.put("HOME", home.getAbsolutePath());
        env.put("PREFIX", prefix.getAbsolutePath());
        env.put("TERMUX_PREFIX", prefix.getAbsolutePath());
        env.put("TMPDIR", tmp.getAbsolutePath());
        env.put("PATH", new File(prefix, "bin").getAbsolutePath() + ":"
                + new File(tools.jdk, "bin").getAbsolutePath() + ":"
                + new File(tools.gradle, "bin").getAbsolutePath() + ":/system/bin");
        String oldLdPath = env.get("LD_LIBRARY_PATH");
        String libPath = new File(prefix, "lib").getAbsolutePath() + ":"
                + new File(tools.jdk, "lib").getAbsolutePath() + ":"
                + new File(tools.jdk, "lib/server").getAbsolutePath();
        if (oldLdPath != null && !oldLdPath.isEmpty()) libPath += ":" + oldLdPath;
        env.put("LD_LIBRARY_PATH", libPath);
        if (!tmp.exists() && !tmp.mkdirs()) throw new IOException("לא ניתן ליצור תיקיית זמניים לכלים");

        File logFile = new File(outputDir, "build.log");
        Set<String> seenTasks = new LinkedHashSet<>();
        int totalTasks = -1;
        long started = System.currentTimeMillis();
        StringBuilder fullLog = new StringBuilder();

        process = builder.start();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (fullLog.length() < 2_000_000) fullLog.append(line).append('\n');
                Matcher totalMatcher = TOTAL.matcher(line);
                if (totalMatcher.find()) {
                    try { totalTasks = Integer.parseInt(totalMatcher.group(1)); } catch (NumberFormatException ignored) {}
                }
                Matcher taskMatcher = TASK.matcher(line);
                if (taskMatcher.find()) seenTasks.add(taskMatcher.group(1));
                if (listener != null) listener.onLine(line, seenTasks.size(), totalTasks,
                        System.currentTimeMillis() - started);
            }
        }
        int exit = process.waitFor();
        process = null;
        writeText(logFile, fullLog.toString());

        File apk = exit == 0 ? findApk(project) : null;
        String diagnosis = diagnose(fullLog.toString(), exit, apk);
        if (apk != null) {
            File finalApk = new File(outputDir, safeName(project.getName()) + "-debug.apk");
            copy(apk, finalApk);
            apk = finalApk;
        }
        return new Result(exit, apk, logFile, diagnosis);
    }


    String verifyToolchain(Toolchain tools) throws Exception {
        File prefix = new File(tools.root, "usr");
        File tmp = new File(tools.root, "tmp");
        File home = new File(tools.root, "build-home");
        if (!tmp.exists() && !tmp.mkdirs()) throw new IOException("לא ניתן ליצור תיקיית זמניים");
        if (!home.exists() && !home.mkdirs()) throw new IOException("לא ניתן ליצור HOME לסביבת הבנייה");
        java.util.Map<String, String> env = new java.util.HashMap<>();
        env.put("JAVA_HOME", tools.jdk.getAbsolutePath());
        env.put("ANDROID_HOME", tools.sdk.getAbsolutePath());
        env.put("ANDROID_SDK_ROOT", tools.sdk.getAbsolutePath());
        env.put("GRADLE_USER_HOME", tools.gradleUserHome.getAbsolutePath());
        env.put("HOME", home.getAbsolutePath());
        env.put("PREFIX", prefix.getAbsolutePath());
        env.put("TERMUX_PREFIX", prefix.getAbsolutePath());
        env.put("TMPDIR", tmp.getAbsolutePath());
        env.put("PATH", new File(prefix, "bin").getAbsolutePath() + ":"
                + new File(tools.jdk, "bin").getAbsolutePath() + ":"
                + new File(tools.gradle, "bin").getAbsolutePath() + ":/system/bin");
        env.put("LD_LIBRARY_PATH", new File(prefix, "lib").getAbsolutePath() + ":"
                + new File(tools.jdk, "lib").getAbsolutePath() + ":"
                + new File(tools.jdk, "lib/server").getAbsolutePath());

        String javaOutput = runCheck(new String[]{new File(tools.jdk, "bin/java").getAbsolutePath(), "-version"}, env, 60);
        if (!javaOutput.toLowerCase().contains("openjdk")) {
            throw new IOException("בדיקת Java נכשלה: " + javaOutput);
        }
        String aaptOutput = runCheck(new String[]{new File(tools.sdk, "build-tools/35.0.0/aapt2").getAbsolutePath(), "version"}, env, 60);
        String gradleOutput = runCheck(new String[]{"/system/bin/sh",
                new File(tools.gradle, "bin/gradle").getAbsolutePath(), "--version"}, env, 120);
        if (!gradleOutput.contains("Gradle 8.11.1")) {
            throw new IOException("גרסת Gradle לא צפויה. נדרשת 8.11.1. פלט: " + gradleOutput);
        }
        return "Java, ARM64 aapt2 ו-Gradle 8.11.1 הופעלו בהצלחה. " + aaptOutput.trim();
    }

    private static String runCheck(String[] command, java.util.Map<String, String> environment,
                                   int timeoutSeconds) throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(true);
        builder.environment().putAll(environment);
        Process process = builder.start();
        StringBuilder output = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (BufferedReader stream = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = stream.readLine()) != null) {
                    if (output.length() < 16000) output.append(line).append('\n');
                }
            } catch (IOException ignored) {}
        }, "toolchain-check-reader");
        reader.start();
        boolean finished = process.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            reader.join(2000);
            throw new IOException("בדיקת כלי הסתיימה בזמן: " + command[0]);
        }
        reader.join(2000);
        String log = output.toString();
        if (process.exitValue() != 0) {
            throw new IOException("הפעלת כלי נכשלה (exit " + process.exitValue() + "): "
                    + command[0] + "\n" + log);
        }
        return log;
    }

    void cancel() {
        Process running = process;
        if (running != null) running.destroyForcibly();
    }

    private static File findApk(File project) {
        File outputs = new File(project, "app/build/outputs/apk");
        if (!outputs.isDirectory()) outputs = new File(project, "build/outputs/apk");
        if (!outputs.isDirectory()) return null;
        List<File> apks = new ArrayList<>();
        collectApks(outputs, apks);
        apks.removeIf(f -> f.getName().toLowerCase().contains("androidtest")
                || f.getName().toLowerCase().contains("test"));
        apks.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return apks.isEmpty() ? null : apks.get(0);
    }

    private static void collectApks(File dir, List<File> out) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (file.isDirectory()) collectApks(file, out);
            else if (file.getName().toLowerCase().endsWith(".apk")) out.add(file);
        }
    }

    private static File findFirst(File root, String targetName) {
        if (root == null || !root.isDirectory()) return null;
        File[] files = root.listFiles();
        if (files == null) return null;
        for (File file : files) {
            if (file.isDirectory()) {
                File match = findFirst(file, targetName);
                if (match != null) return match;
            } else if (targetName.equals(file.getName())) return file;
        }
        return null;
    }

    private static String diagnose(String log, int exit, File apk) {
        if (exit == 0 && apk == null) return "Gradle הסתיים בקוד הצלחה, אבל לא נמצא APK בתיקיית build/outputs/apk.";
        if (exit == 0) return "הבנייה הסתיימה בהצלחה.";
        String[] lines = log.split("\\r?\\n");
        String[] markers = {"What went wrong:", "Execution failed for task", "Could not resolve",
                "No cached version of", "Could not find", "e: ", " error:", "Caused by:"};
        for (int i = 0; i < lines.length; i++) {
            for (String marker : markers) {
                if (lines[i].contains(marker)) {
                    StringBuilder result = new StringBuilder("Gradle נכשל. השורה החשובה ביותר נמצאה ביומן:\n");
                    int end = Math.min(lines.length, i + 4);
                    for (int j = i; j < end; j++) result.append(lines[j]).append('\n');
                    return result.toString();
                }
            }
        }
        return "Gradle נכשל (קוד יציאה " + exit + "). פתח את יומן הבנייה המלא כדי לראות את השגיאה.";
    }

    private static String safeName(String value) { return value.replaceAll("[^A-Za-z0-9._-]", "_"); }

    private static void writeText(File file, String value) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void copy(File from, File to) throws IOException {
        try (java.io.InputStream in = new java.io.FileInputStream(from);
             java.io.OutputStream out = new java.io.FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int count;
            while ((count = in.read(buf)) != -1) out.write(buf, 0, count);
            out.flush();
        }
    }
}
