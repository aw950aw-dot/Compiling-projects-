package com.compilingprojects.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class MainActivity extends Activity {
    private static final int PICK_PROJECT = 100;
    private static final int PICK_TOOLCHAIN = 101;
    private static final int SAVE_APK = 102;

    private final int bg = Color.rgb(11, 16, 32);
    private final int panel = Color.rgb(22, 30, 52);
    private final int text = Color.rgb(238, 242, 255);
    private final int muted = Color.rgb(157, 169, 194);
    private final int blue = Color.rgb(80, 129, 255);
    private final int green = Color.rgb(47, 190, 133);
    private final int red = Color.rgb(230, 84, 102);

    private LinearLayout content;
    private TextView projectValue, toolchainValue, statusValue, progressValue, etaValue, logValue, storageValue;
    private ProgressBar progressBar;
    private Button buildButton, cancelButton, saveButton, shareButton, installButton;
    private File projectRoot, currentApk, workspaceRoot, outputRoot, toolchainRoot;
    private BuildEngine.Toolchain toolchain;
    private BuildEngine engine;
    private Thread buildThread;
    private boolean building;
    private boolean useSd;
    private final StringBuilder visibleLog = new StringBuilder();
    private int taskCount = 0;
    private int totalTasks = -1;
    private static final Pattern TOTAL_PATTERN = Pattern.compile("APK_BUILDER_TASK_COUNT=(\\d+)");
    private static final Pattern TASK_PATTERN = Pattern.compile("^> Task (:[^ ]+)");

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        SharedPreferences prefs = getSharedPreferences("builder", MODE_PRIVATE);
        useSd = prefs.getBoolean("use_sd", false);
        toolchainRoot = new File(getFilesDir(), "toolchain");
        outputRoot = new File(getFilesDir(), "apk-output");
        if (!outputRoot.exists()) outputRoot.mkdirs();
        workspaceRoot = resolveWorkspace();
        engine = new BuildEngine();
        buildUi();
        loadPreviousProject();
        refreshToolchainStatus();
        refreshStorageStatus();
        refreshButtons();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(bg);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(28));
        scroll.addView(content);
        setContentView(scroll);

        TextView eyebrow = textView("ANDROID • OFFLINE BUILD", 11, muted, true);
        content.addView(eyebrow);
        TextView title = textView("Pocket APK Builder", 28, text, true);
        LinearLayout.LayoutParams titleLp = params(-1, -2);
        titleLp.topMargin = dp(5);
        content.addView(title, titleLp);
        TextView subtitle = textView("בוחרים פרויקט ZIP, בונים מקומית ושומרים APK.", 14, muted, false);
        LinearLayout.LayoutParams subLp = params(-1, -2);
        subLp.topMargin = dp(6);
        content.addView(subtitle, subLp);

        LinearLayout projectCard = card();
        addSectionTitle(projectCard, "01  פרויקט");
        projectValue = textView("עדיין לא נבחר פרויקט", 14, muted, false);
        projectCard.addView(projectValue, params(-1, -2));
        Button choose = button("בחירת קובץ ZIP", blue);
        choose.setOnClickListener(v -> pickFile(PICK_PROJECT));
        projectCard.addView(choose, topMargin(12));
        content.addView(projectCard, topMargin(20));

        LinearLayout toolsCard = card();
        addSectionTitle(toolsCard, "02  סביבת קומפילציה");
        toolchainValue = textView("לא הותקנה חבילת כלים אופליין", 14, muted, false);
        toolsCard.addView(toolchainValue, params(-1, -2));
        Button importTools = button("ייבוא חבילת כלים ZIP", Color.rgb(50, 65, 95));
        importTools.setOnClickListener(v -> pickFile(PICK_TOOLCHAIN));
        toolsCard.addView(importTools, topMargin(12));
        TextView toolNote = textView("ה-JDK, Gradle, Android SDK ותלויות Gradle חייבים להיות בחבילה המקומית. האפליקציה אינה מורידה רכיבים בזמן בנייה.", 12, muted, false);
        toolsCard.addView(toolNote, topMargin(8));
        content.addView(toolsCard, topMargin(12));

        LinearLayout buildCard = card();
        addSectionTitle(buildCard, "03  בנייה");
        statusValue = textView("מוכן לבדיקת פרויקט", 14, text, true);
        buildCard.addView(statusValue, params(-1, -2));
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        LinearLayout.LayoutParams barLp = topMargin(14);
        barLp.height = dp(9);
        buildCard.addView(progressBar, barLp);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        progressValue = textView("0%", 13, text, true);
        etaValue = textView("זמן נותר: —", 12, muted, false);
        row.addView(progressValue, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(etaValue, new LinearLayout.LayoutParams(-2, -2));
        buildCard.addView(row, topMargin(8));
        buildButton = button("BUILD APK", green);
        buildButton.setOnClickListener(v -> startBuild());
        buildCard.addView(buildButton, topMargin(15));
        cancelButton = button("ביטול בנייה", red);
        cancelButton.setOnClickListener(v -> cancelBuild());
        buildCard.addView(cancelButton, topMargin(8));
        TextView buildNote = textView("במהלך הבנייה יש להשאיר את האפליקציה פתוחה. במכשירים עם 4GB RAM הבנייה מוגבלת לשני workers ולזיכרון JVM מצומצם.", 12, muted, false);
        buildCard.addView(buildNote, topMargin(10));
        content.addView(buildCard, topMargin(12));

        LinearLayout resultCard = card();
        addSectionTitle(resultCard, "04  תוצאה");
        saveButton = button("שמירת APK…", blue);
        saveButton.setOnClickListener(v -> saveApk());
        resultCard.addView(saveButton, params(-1, -2));
        shareButton = button("שיתוף APK", Color.rgb(50, 65, 95));
        shareButton.setOnClickListener(v -> shareApk());
        resultCard.addView(shareButton, topMargin(8));
        installButton = button("התקנת APK", Color.rgb(50, 65, 95));
        installButton.setOnClickListener(v -> installApk());
        resultCard.addView(installButton, topMargin(8));
        content.addView(resultCard, topMargin(12));

        LinearLayout storageCard = card();
        addSectionTitle(storageCard, "אחסון");
        storageValue = textView("", 13, muted, false);
        storageCard.addView(storageValue, params(-1, -2));
        Button storageButton = button("החלפת מיקום הפרויקט", Color.rgb(50, 65, 95));
        storageButton.setOnClickListener(v -> toggleStorage());
        storageCard.addView(storageButton, topMargin(10));
        content.addView(storageCard, topMargin(12));

        LinearLayout logCard = card();
        addSectionTitle(logCard, "יומן בנייה ואבחון");
        logValue = textView("כאן יופיעו שלבי הבנייה והשגיאות המדויקות.", 12, muted, false);
        logValue.setTypeface(Typeface.MONOSPACE);
        logValue.setTextIsSelectable(true);
        logCard.addView(logValue, params(-1, -2));
        content.addView(logCard, topMargin(12));

        TextView footer = textView("Offline mode • Gradle projects • APK output", 11, muted, false);
        footer.setGravity(Gravity.CENTER);
        content.addView(footer, topMargin(18));
    }

    private LinearLayout card() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(16));
        box.setBackground(round(panel, 18));
        return box;
    }

    private void addSectionTitle(LinearLayout parent, String value) {
        TextView label = textView(value, 15, text, true);
        LinearLayout.LayoutParams lp = params(-1, -2);
        lp.bottomMargin = dp(12);
        parent.addView(label, lp);
    }

    private TextView textView(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private Button button(String label, int color) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setPadding(dp(14), dp(8), dp(14), dp(8));
        button.setBackground(round(color, 13));
        return button;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams params(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    private LinearLayout.LayoutParams topMargin(int value) {
        LinearLayout.LayoutParams lp = params(-1, -2);
        lp.topMargin = dp(value);
        return lp;
    }

    private void pickFile(int requestCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException e) {
            toast("לא נמצא מנהל קבצים לבחירת ZIP");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == PICK_PROJECT) importProject(uri);
        else if (requestCode == PICK_TOOLCHAIN) importToolchain(uri);
        else if (requestCode == SAVE_APK) copyApkToUri(uri);
    }

    private void importProject(Uri uri) {
        statusValue.setText("מעתיק ומחלץ פרויקט…");
        appendLog("קבלת ZIP והתחלת חילוץ בטוח.");
        new Thread(() -> {
            try {
                File input = new File(getCacheDir(), "project-import.zip");
                copyUri(uri, input, 2L * 1024L * 1024L * 1024L);
                File extracted = new File(workspaceRoot, "project");
                SafeArchive.extractProject(input, extracted);
                File detected = SafeArchive.findProjectRoot(extracted);
                projectRoot = detected;
                getSharedPreferences("builder", MODE_PRIVATE).edit()
                        .putString("project_path", detected.getAbsolutePath()).apply();
                runOnUiThread(() -> {
                    projectValue.setText(detected.getName() + "\n" + detected.getAbsolutePath());
                    statusValue.setText("הפרויקט נטען ומוכן");
                    appendLog("זוהה פרויקט Gradle: " + detected.getAbsolutePath());
                    refreshButtons();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    statusValue.setText("טעינת הפרויקט נכשלה");
                    appendLog("שגיאה בחילוץ: " + e.getMessage());
                    refreshButtons();
                    dialog("לא ניתן לטעון את הפרויקט", safeMessage(e));
                });
            }
        }, "project-import").start();
    }

    private void importToolchain(Uri uri) {
        statusValue.setText("מייבא חבילת כלים עצמאית…");
        appendLog("ייבוא סביבת Android ARM64 מובנית — ללא אפליקציית Termux.");
        new Thread(() -> {
            File temp = new File(getFilesDir(), "toolchain-importing");
            File input = new File(getCacheDir(), "toolchain-import.zip");
            try {
                copyUri(uri, input, 10L * 1024L * 1024L * 1024L);
                SafeArchive.extractToolchain(input, temp);
                // The expanded toolchain is installed into private storage; free
                // the potentially multi-gigabyte source archive before validation.
                SafeArchive.deleteTree(input);
                File manifest = findManifest(temp);
                if (manifest == null) throw new IOException("לא נמצא builder-toolchain.json בחבילה");
                JSONObject config = new JSONObject(readText(manifest));
                if (config.optInt("formatVersion", 1) != 2) {
                    throw new IOException("גרסת חבילת הכלים ישנה. נדרשת חבילת ARM64 עצמאית בפורמט 2.");
                }
                BuildEngine.Toolchain installed = installToolchainV2(manifest.getParentFile(), config);
                toolchain = installed;
                runOnUiThread(() -> {
                    toolchainValue.setText("מוכנה: OpenJDK 21 • Gradle 8.11.1 • SDK 35 • ARM64");
                    statusValue.setText("הכלים הותקנו ונבדקו בהרצה");
                    appendLog("ה-JDK, Gradle ו-aapt2 פועלים מתוך האפליקציה עצמה.");
                    refreshButtons();
                    refreshStorageStatus();
                });
            } catch (Exception e) {
                SafeArchive.deleteTree(input);
                SafeArchive.deleteTree(temp);
                runOnUiThread(() -> {
                    toolchain = null;
                    statusValue.setText("ייבוא/בדיקת חבילת הכלים נכשלו");
                    appendLog("TOOLCHAIN ERROR: " + e.getClass().getSimpleName() + ": " + safeMessage(e));
                    refreshButtons();
                    dialog("חבילת הכלים אינה מוכנה", safeMessage(e));
                });
            }
        }, "toolchain-import").start();
    }

    private BuildEngine.Toolchain installToolchainV2(File bundleRoot, JSONObject config) throws Exception {
        String expectedPackage = getPackageName();
        if (!expectedPackage.equals(config.optString("appPackage", ""))) {
            throw new IOException("חבילת הכלים נבנתה לאפליקציה אחרת. נדרש appPackage=" + expectedPackage);
        }
        if (!"aarch64".equals(config.optString("architecture", ""))) {
            throw new IOException("חבילת הכלים אינה מיועדת למעבד ARM64/aarch64.");
        }

        String prefixRelative = config.optString("prefixRelative", "usr");
        File prefixSource = safeChild(bundleRoot, prefixRelative);
        File gradleSource = safeChild(bundleRoot, config.optString("gradleHome", "gradle/gradle-8.11.1"));
        File sdkSource = safeChild(bundleRoot, config.optString("androidSdk", "android-sdk"));
        File cacheSource = safeChild(bundleRoot, config.optString("gradleUserHome", "gradle-user-home"));
        if (!prefixSource.isDirectory() || !gradleSource.isDirectory()
                || !sdkSource.isDirectory() || !cacheSource.isDirectory()) {
            throw new IOException("חסרה אחת מתיקיות ה-runtime, Gradle, Android SDK או מטמון התלויות.");
        }
        if (!new File(prefixSource, "lib/jvm/java-21-openjdk/bin/java").isFile()) {
            throw new IOException("לא נמצא OpenJDK 21 מותאם Android בתוך ה-bootstrap.");
        }
        if (!new File(prefixSource, "bin/aapt2").isFile()) {
            throw new IOException("לא נמצא aapt2 מותאם Android/ARM64 בתוך ה-bootstrap.");
        }
        if (!new File(sdkSource, "platforms/android-35/android.jar").isFile()
                || !new File(sdkSource, "build-tools/35.0.0/aapt2").isFile()) {
            throw new IOException("חסרים Android platform 35 או aapt2 במבנה ה-SDK.");
        }

        File prefixStaging = new File(getFilesDir(), "usr-staging");
        File toolchainStaging = new File(getFilesDir(), "toolchain-staging");
        File prefixTarget = new File(getFilesDir(), "usr");
        File prefixBackup = new File(getFilesDir(), "usr-previous");
        File toolchainBackup = new File(getFilesDir(), "toolchain-previous");
        SafeArchive.deleteTree(prefixStaging);
        SafeArchive.deleteTree(toolchainStaging);
        SafeArchive.deleteTree(prefixBackup);
        SafeArchive.deleteTree(toolchainBackup);

        copyDirectory(prefixSource, prefixStaging);
        restoreBootstrapSymlinks(prefixStaging);
        markExecutableTree(prefixStaging);
        markExecutableTree(sdkSource);
        File stagedJava = new File(prefixStaging, "lib/jvm/java-21-openjdk/bin/java");
        File stagedAapt = new File(prefixStaging, "bin/aapt2");
        if (!stagedJava.isFile() || !stagedJava.canExecute() || !stagedAapt.isFile() || !stagedAapt.canExecute()) {
            throw new IOException("שחזור הרשאות/קישורים נכשל: Java או aapt2 אינם ניתנים להרצה.");
        }

        // The Termux-derived binaries have an install prefix compiled into them.
        // It must live at /data/data/<this-app-id>/files/usr, not in an arbitrary subfolder.
        SafeArchive.deleteTree(prefixSource);
        if (!bundleRoot.renameTo(toolchainStaging)) {
            copyDirectory(bundleRoot, toolchainStaging);
            SafeArchive.deleteTree(bundleRoot);
        }

        boolean hadPrefix = prefixTarget.exists();
        boolean hadToolchain = toolchainRoot.exists();
        if (hadPrefix && !prefixTarget.renameTo(prefixBackup)) {
            throw new IOException("לא ניתן לגבות את סביבת הכלים הקיימת.");
        }
        if (hadToolchain && !toolchainRoot.renameTo(toolchainBackup)) {
            if (hadPrefix) prefixBackup.renameTo(prefixTarget);
            throw new IOException("לא ניתן לגבות את חבילת הכלים הקיימת.");
        }

        boolean newToolchainInstalled = false;
        boolean newPrefixInstalled = false;
        try {
            if (!toolchainStaging.renameTo(toolchainRoot)) {
                throw new IOException("לא ניתן להתקין את תיקיית הכלים החדשה.");
            }
            newToolchainInstalled = true;
            if (!prefixStaging.renameTo(prefixTarget)) {
                throw new IOException("לא ניתן להתקין את Android runtime בתיקיית האפליקציה.");
            }
            newPrefixInstalled = true;

            File jdk = new File(prefixTarget, "lib/jvm/java-21-openjdk");
            File gradle = safeChild(toolchainRoot, config.optString("gradleHome", "gradle/gradle-8.11.1"));
            File sdk = safeChild(toolchainRoot, config.optString("androidSdk", "android-sdk"));
            File gradleHome = safeChild(toolchainRoot, config.optString("gradleUserHome", "gradle-user-home"));
            BuildEngine.Toolchain installed = new BuildEngine.Toolchain(
                    getFilesDir(), jdk, gradle, sdk, gradleHome, new File("/system/bin/sh"));
            validateToolchainV2(installed);
            String check = engine.verifyToolchain(installed);
            runOnUiThread(() -> appendLog("בדיקת כלים: " + check));

            SafeArchive.deleteTree(prefixBackup);
            SafeArchive.deleteTree(toolchainBackup);
            SafeArchive.deleteTree(toolchainStaging);
            return installed;
        } catch (Exception e) {
            if (newPrefixInstalled) SafeArchive.deleteTree(prefixTarget);
            if (newToolchainInstalled) SafeArchive.deleteTree(toolchainRoot);
            if (hadToolchain && toolchainBackup.exists()) toolchainBackup.renameTo(toolchainRoot);
            if (hadPrefix && prefixBackup.exists()) prefixBackup.renameTo(prefixTarget);
            throw e;
        } finally {
            SafeArchive.deleteTree(prefixStaging);
            SafeArchive.deleteTree(toolchainStaging);
        }
    }

    private void validateToolchainV2(BuildEngine.Toolchain tools) throws IOException {
        File java = new File(tools.jdk, "bin/java");
        File gradle = new File(tools.gradle, "bin/gradle");
        File androidJar = new File(tools.sdk, "platforms/android-35/android.jar");
        File aapt2 = new File(tools.sdk, "build-tools/35.0.0/aapt2");
        if (!java.isFile() || !java.canExecute()) throw new IOException("OpenJDK 21 חסר או לא ניתן להרצה.");
        if (!gradle.isFile()) throw new IOException("Gradle 8.11.1 חסר.");
        if (!androidJar.isFile()) throw new IOException("android.jar של API 35 חסר.");
        if (!aapt2.isFile() || !aapt2.canExecute()) throw new IOException("aapt2 ל-Android ARM64 חסר או אינו ניתן להרצה.");
        if (!tools.gradleUserHome.isDirectory()) throw new IOException("מטמון Gradle אופליין חסר.");
    }

    private void restoreBootstrapSymlinks(File prefix) throws IOException {
        File links = new File(prefix, "SYMLINKS.txt");
        if (!links.isFile()) throw new IOException("קובץ SYMLINKS.txt חסר ב-bootstrap של Termux.");
        String expectedAbsolutePrefix = "/data/data/" + getPackageName() + "/files/usr";
        java.nio.file.Path prefixPath = prefix.toPath().toAbsolutePath().normalize();

        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(new FileInputStream(links), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                int separator = line.indexOf('←');
                if (separator <= 0 || separator == line.length() - 1) {
                    throw new IOException("רשומת קישור לא תקינה ב-SYMLINKS.txt.");
                }
                String target = line.substring(0, separator);
                String link = line.substring(separator + 1);
                java.nio.file.Path relativeLink = java.nio.file.Paths.get(link).normalize();
                if (relativeLink.isAbsolute()) throw new IOException("קישור מוחלט אסור בחבילת הכלים.");
                java.nio.file.Path linkPath = prefixPath.resolve(relativeLink).normalize();
                if (!linkPath.startsWith(prefixPath) || linkPath.equals(prefixPath)) {
                    throw new IOException("קישור חורג מתיקיית ה-runtime.");
                }

                java.nio.file.Path targetPath = java.nio.file.Paths.get(target);
                if (targetPath.isAbsolute()) {
                    String absoluteTarget = targetPath.normalize().toString();
                    boolean insideAppPrefix = absoluteTarget.equals(expectedAbsolutePrefix)
                            || absoluteTarget.startsWith(expectedAbsolutePrefix + File.separator);
                    boolean androidSystemTarget = absoluteTarget.startsWith("/system/")
                            || absoluteTarget.startsWith("/apex/")
                            || absoluteTarget.startsWith("/vendor/")
                            || absoluteTarget.startsWith("/proc/")
                            || absoluteTarget.startsWith("/dev/");
                    if (!insideAppPrefix && !androidSystemTarget) {
                        throw new IOException("קישור מוחלט ליעד לא מורשה: " + absoluteTarget);
                    }
                } else {
                    java.nio.file.Path normalizedTarget = linkPath.getParent().resolve(targetPath).normalize();
                    if (!normalizedTarget.startsWith(prefixPath)) {
                        throw new IOException("יעד קישור חורג מתיקיית ה-runtime.");
                    }
                }

                File parent = linkPath.getParent().toFile();
                if (!parent.exists() && !parent.mkdirs()) throw new IOException("לא ניתן ליצור תיקיית קישור.");
                java.nio.file.Files.deleteIfExists(linkPath);
                java.nio.file.Files.createSymbolicLink(linkPath, targetPath);
            }
        }
        // The metadata file is no longer needed after the symbolic links are restored.
        //noinspection ResultOfMethodCallIgnored
        links.delete();
    }

    private File findManifest(File root) {
        File direct = new File(root, "builder-toolchain.json");
        if (direct.isFile()) return direct;
        File[] children = root.listFiles();
        if (children != null) for (File child : children) {
            if (child.isDirectory()) {
                File candidate = new File(child, "builder-toolchain.json");
                if (candidate.isFile()) return candidate;
            }
        }
        return null;
    }

    private File safeChild(File root, String relative) throws IOException {
        File child = new File(root, relative);
        String base = root.getCanonicalPath() + File.separator;
        if (!child.getCanonicalPath().startsWith(base)) throw new IOException("נתיב לא בטוח בחבילת הכלים");
        return child;
    }

    private void validateToolchain(File jdk, File gradle, File sdk, File gradleHome) throws IOException {
        File java = new File(jdk, "bin/java");
        File gradleScript = new File(gradle, "bin/gradle");
        if (!java.isFile() || !java.canExecute()) throw new IOException("jdk/bin/java חסר או לא סומן להרצה עבור ARM64/Android");
        if (!gradleScript.isFile()) throw new IOException("חסר gradle/bin/gradle");
        if (!new File(sdk, "platforms").isDirectory()) throw new IOException("חסרה תיקיית android-sdk/platforms");
        if (!new File(sdk, "build-tools").isDirectory()) throw new IOException("חסרה תיקיית android-sdk/build-tools");
        if (!gradleHome.isDirectory()) throw new IOException("חסרה תיקיית gradle-user-home עם מטמון תלויות אופליין");
        File aapt2 = findNamedFile(sdk, "aapt2");
        if (aapt2 == null || !aapt2.canExecute() || findNamedFile(sdk, "android.jar") == null) {
            throw new IOException("חסר aapt2 בר-הרצה או android.jar");
        }
    }

    private File findNamedFile(File root, String name) {
        if (root == null || !root.isDirectory()) return null;
        File[] children = root.listFiles();
        if (children == null) return null;
        for (File child : children) {
            if (child.isDirectory()) {
                File found = findNamedFile(child, name);
                if (found != null) return found;
            } else if (name.equals(child.getName())) return child;
        }
        return null;
    }

    private void markExecutables(File root, File jdk, File gradle, File sdk) {
        markExecutableTree(new File(jdk, "bin"));
        markExecutableTree(new File(gradle, "bin"));
        markExecutableTree(new File(sdk, "build-tools"));
    }

    // ZIP extraction does not reliably preserve Unix executable bits. Reapply them
    // only to ELF binaries and shebang scripts, rather than making every file executable.
    private void markExecutableTree(File directory) {
        File[] files = directory == null ? null : directory.listFiles();
        if (files == null) return;
        for (File file : files) {
            // Do not recurse through directory symlinks: they can point outside
            // the extracted root or form cycles. File symlinks to ELF executables
            // are safe to mark because setExecutable applies to their target.
            boolean symbolicLink = java.nio.file.Files.isSymbolicLink(file.toPath());
            if (symbolicLink && file.isDirectory()) {
                continue;
            }
            if (!symbolicLink && file.isDirectory()) {
                markExecutableTree(file);
            } else if (isExecutableFile(file)) {
                //noinspection ResultOfMethodCallIgnored
                file.setExecutable(true, false);
            }
        }
    }

    private boolean isExecutableFile(File file) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] header = new byte[4];
            int count = in.read(header);
            if (count >= 4 && header[0] == 0x7f && header[1] == 'E'
                    && header[2] == 'L' && header[3] == 'F') return true;
            if (count >= 2 && header[0] == '#' && header[1] == '!') return true;
        } catch (IOException ignored) {
        }
        return false;
    }

    private void copyDirectory(File source, File destination) throws IOException {
        if (source.isDirectory()) {
            if (!destination.mkdirs() && !destination.isDirectory()) throw new IOException("לא ניתן ליצור תיקיית כלים");
            File[] files = source.listFiles();
            if (files != null) for (File f : files) copyDirectory(f, new File(destination, f.getName()));
        } else {
            copyFile(source, destination);
        }
    }

    private void loadPreviousProject() {
        String path = getSharedPreferences("builder", MODE_PRIVATE).getString("project_path", null);
        if (path == null) return;
        File saved = new File(path);
        if (saved.isDirectory()) {
            projectRoot = saved;
            projectValue.setText(saved.getName() + "\n" + saved.getAbsolutePath());
        }
    }

    private void refreshToolchainStatus() {
        File manifest = findManifest(toolchainRoot);
        if (manifest == null) {
            toolchainValue.setText("לא הותקנה חבילת כלים אופליין");
            toolchain = null;
            return;
        }
        try {
            JSONObject config = new JSONObject(readText(manifest));
            File root = manifest.getParentFile();
            if (config.optInt("formatVersion", 1) == 2) {
                if (!getPackageName().equals(config.optString("appPackage", ""))) {
                    throw new IOException("ה-bootstrap שייך למזהה אפליקציה אחר.");
                }
                File prefix = new File(getFilesDir(), "usr");
                File jdk = new File(prefix, "lib/jvm/java-21-openjdk");
                File gradle = safeChild(root, config.optString("gradleHome", "gradle/gradle-8.11.1"));
                File sdk = safeChild(root, config.optString("androidSdk", "android-sdk"));
                File gh = safeChild(root, config.optString("gradleUserHome", "gradle-user-home"));
                BuildEngine.Toolchain installed = new BuildEngine.Toolchain(getFilesDir(), jdk, gradle, sdk, gh, new File("/system/bin/sh"));
                validateToolchainV2(installed);
                toolchain = installed;
                toolchainValue.setText("מוכנה: OpenJDK 21 • Gradle 8.11.1 • SDK 35 • ARM64");
            } else {
                toolchain = null;
                toolchainValue.setText("חבילת הכלים הישנה אינה נתמכת. יש לייבא חבילת ARM64 עצמאית.");
            }
        } catch (Exception e) {
            toolchain = null;
            toolchainValue.setText("חבילת הכלים אינה שלמה: " + e.getMessage());
        }
    }

    private File resolveWorkspace() {
        File internal = new File(getFilesDir(), "workspace");
        if (!useSd) {
            if (!internal.exists()) internal.mkdirs();
            return internal;
        }
        File sd = findRemovableWorkspace();
        if (sd != null) return sd;
        if (!internal.exists()) internal.mkdirs();
        return internal;
    }

    private File findRemovableWorkspace() {
        File[] dirs = getExternalFilesDirs(null);
        if (dirs == null) return null;
        for (int i = 1; i < dirs.length; i++) {
            File dir = dirs[i];
            if (dir == null) continue;
            try {
                if (Environment.isExternalStorageRemovable(dir)
                        && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(dir))) {
                    File candidate = new File(dir, "PocketApkBuilder");
                    if ((!candidate.exists() && candidate.mkdirs()) || candidate.isDirectory()) return candidate;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private void refreshStorageStatus() {
        File sd = findRemovableWorkspace();
        if (useSd && sd != null) {
            workspaceRoot = sd;
            storageValue.setText("הפרויקטים והקבצים הזמניים: כרטיס SD. קובצי ההפעלה של הכלים נשארים בזיכרון הפנימי.");
        } else {
            workspaceRoot = new File(getFilesDir(), "workspace");
            if (!workspaceRoot.exists()) workspaceRoot.mkdirs();
            storageValue.setText(sd == null
                    ? "לא זוהה כרטיס SD זמין. הפרויקטים נשמרים באחסון הפנימי."
                    : "הפרויקטים נשמרים באחסון הפנימי. אפשר להעביר לכרטיס SD.");
            if (useSd && sd == null) useSd = false;
        }
    }

    private void toggleStorage() {
        File sd = findRemovableWorkspace();
        if (sd == null) {
            toast("לא זוהה כרטיס SD שניתן לכתיבה");
            return;
        }
        if (projectRoot != null) dialog("החלפת מיקום", "כדי להעביר פרויקט קיים, ייבא אותו מחדש אחרי החלפת מיקום האחסון.");
        useSd = !useSd;
        getSharedPreferences("builder", MODE_PRIVATE).edit().putBoolean("use_sd", useSd).apply();
        refreshStorageStatus();
        toast(useSd ? "אחסון פרויקטים בכרטיס SD" : "אחסון פרויקטים בזיכרון הפנימי");
    }

    private void startBuild() {
        if (building || projectRoot == null || toolchain == null) return;
        building = true;
        currentApk = null;
        visibleLog.setLength(0);
        taskCount = 0;
        totalTasks = -1;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        statusValue.setText("מכין סביבת בנייה אופליין…");
        progressBar.setProgress(3);
        progressValue.setText("3%");
        etaValue.setText("מחשב זמן…");
        appendLog("התחלת Gradle במצב --offline.");
        refreshButtons();

        buildThread = new Thread(() -> {
            try {
                BuildEngine.Result result = engine.build(projectRoot, toolchain, outputRoot,
                        (line, completed, total, elapsed) -> runOnUiThread(() -> updateProgress(line, completed, total, elapsed)));
                runOnUiThread(() -> finishBuild(result));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    building = false;
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    statusValue.setText("הבנייה נכשלה");
                    progressBar.setProgress(0);
                    progressValue.setText("0%");
                    etaValue.setText("זמן נותר: —");
                    appendLog("BUILD ERROR: " + e.getClass().getSimpleName() + ": " + safeMessage(e));
                    refreshButtons();
                    dialog("הבנייה נכשלה", safeMessage(e));
                });
            }
        }, "apk-builder");
        buildThread.start();
    }

    private void updateProgress(String line, int completed, int total, long elapsed) {
        if (!building) return;
        if (line != null && line.length() > 0) {
            appendLog(line);
            Matcher totalMatcher = TOTAL_PATTERN.matcher(line);
            if (totalMatcher.find()) {
                try { totalTasks = Integer.parseInt(totalMatcher.group(1)); } catch (NumberFormatException ignored) {}
            }
            Matcher taskMatcher = TASK_PATTERN.matcher(line);
            if (taskMatcher.find()) taskCount = Math.max(taskCount, completed);
        }
        if (total > 0) totalTasks = total;
        int percent = totalTasks > 0
                ? 8 + (int) Math.min(84, Math.round(84.0 * taskCount / totalTasks))
                : Math.min(88, 8 + taskCount * 3);
        progressBar.setProgress(percent);
        progressValue.setText(percent + "%");
        if (totalTasks > 0 && taskCount > 0 && elapsed > 0 && taskCount < totalTasks) {
            long estimate = (long) ((elapsed / (double) taskCount) * (totalTasks - taskCount));
            etaValue.setText("נותרו בערך " + formatTime(estimate));
        } else {
            etaValue.setText(totalTasks > 0 ? "מסיים שלבים…" : "מחשב זמן…");
        }
        statusValue.setText(totalTasks > 0
                ? "בונה: " + taskCount + " מתוך " + totalTasks + " משימות"
                : "Gradle עובד…");
    }

    private void finishBuild(BuildEngine.Result result) {
        building = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (result.success()) {
            currentApk = result.apk;
            progressBar.setProgress(100);
            progressValue.setText("100%");
            etaValue.setText("הסתיים");
            statusValue.setText("הבנייה הצליחה");
            appendLog("APK נוצר: " + currentApk.getAbsolutePath());
            appendLog("גודל: " + (currentApk.length() / 1024) + " KB");
            toast("ה-APK מוכן");
        } else {
            progressBar.setProgress(0);
            progressValue.setText("נכשל");
            etaValue.setText("זמן נותר: —");
            statusValue.setText("הבנייה נכשלה");
            appendLog(result.diagnosis);
            if (result.log != null) appendLog("יומן מלא: " + result.log.getAbsolutePath());
            dialog("הבנייה נכשלה", result.diagnosis);
        }
        refreshButtons();
    }

    private void cancelBuild() {
        if (!building) return;
        engine.cancel();
        statusValue.setText("בקשת ביטול נשלחה…");
        appendLog("המשתמש ביקש לעצור את תהליך Gradle.");
    }

    private void saveApk() {
        if (!isApkReady()) return;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.android.package-archive");
        intent.putExtra(Intent.EXTRA_TITLE, currentApk.getName());
        startActivityForResult(intent, SAVE_APK);
    }

    private void copyApkToUri(Uri uri) {
        if (!isApkReady()) return;
        new Thread(() -> {
            try (InputStream in = new FileInputStream(currentApk);
                 OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("לא ניתן לפתוח יעד שמירה");
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                out.flush();
                runOnUiThread(() -> toast("ה-APK נשמר בהצלחה"));
            } catch (Exception e) {
                runOnUiThread(() -> dialog("שמירת APK נכשלה", safeMessage(e)));
            }
        }).start();
    }

    private void shareApk() {
        if (!isApkReady()) return;
        Uri uri = ApkProvider.uriFor(currentApk, getPackageName() + ".apkprovider");
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("application/vnd.android.package-archive");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(send, "שיתוף קובץ APK"));
    }

    private void installApk() {
        if (!isApkReady()) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Intent settings = new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()));
            startActivity(settings);
            toast("אפשר הרשאת התקנת אפליקציות ואז לחץ שוב על התקנה");
            return;
        }
        Uri uri = ApkProvider.uriFor(currentApk, getPackageName() + ".apkprovider");
        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(uri, "application/vnd.android.package-archive");
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(view);
        } catch (ActivityNotFoundException e) {
            toast("לא נמצא מתקין חבילות במכשיר");
        }
    }

    private boolean isApkReady() {
        if (currentApk == null || !currentApk.isFile()) {
            toast("עדיין לא נוצר APK");
            return false;
        }
        return true;
    }

    private void refreshButtons() {
        boolean ready = currentApk != null && currentApk.isFile();
        saveButton.setEnabled(ready);
        shareButton.setEnabled(ready);
        installButton.setEnabled(ready);
        buildButton.setEnabled(!building && projectRoot != null && toolchain != null);
        cancelButton.setEnabled(building);
        buildButton.setAlpha(buildButton.isEnabled() ? 1f : 0.45f);
        cancelButton.setAlpha(cancelButton.isEnabled() ? 1f : 0.45f);
        saveButton.setAlpha(ready ? 1f : 0.45f);
        shareButton.setAlpha(ready ? 1f : 0.45f);
        installButton.setAlpha(ready ? 1f : 0.45f);
    }

    private void appendLog(String line) {
        if (logValue == null) return;
        visibleLog.append(line == null ? "" : line).append('\n');
        if (visibleLog.length() > 24000) visibleLog.delete(0, visibleLog.length() - 18000);
        logValue.setText(visibleLog.toString());
    }

    private void copyUri(Uri uri, File destination, long maxBytes) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(destination)) {
            if (in == null) throw new IOException("לא ניתן לקרוא את קובץ המקור");
            byte[] buffer = new byte[64 * 1024];
            int count;
            long total = 0;
            while ((count = in.read(buffer)) != -1) {
                total += count;
                if (total > maxBytes) throw new IOException("הקובץ גדול מדי");
                out.write(buffer, 0, count);
            }
            out.flush();
        }
    }

    private String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file);
             java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) bytes.write(buffer, 0, count);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void copyFile(File from, File to) throws IOException {
        File parent = to.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) throw new IOException("לא ניתן ליצור תיקיית יעד");
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        }
    }

    private String safeMessage(Exception e) { return e.getMessage() == null ? e.toString() : e.getMessage(); }

    private String formatTime(long millis) {
        long seconds = Math.max(0, millis / 1000);
        long minutes = seconds / 60;
        seconds %= 60;
        return minutes > 0 ? String.format(Locale.US, "%d:%02d דקות", minutes, seconds)
                : String.format(Locale.US, "%d שניות", seconds);
    }

    private void dialog(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton("סגור", null).show();
    }

    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }

    @Override protected void onDestroy() {
        if (building) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }
}
