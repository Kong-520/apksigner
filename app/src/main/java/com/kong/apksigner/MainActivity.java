package com.kong.apksigner;

import android.app.ProgressDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputLayout;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.switchmaterial.SwitchMaterial;

public class MainActivity extends AppCompatActivity implements SensorEventListener {

    private static final int REQ_UNINSTALL = 2001;
    private long shakeStartTime = 0; // 记录开始摇晃的时间
    private static final int SHAKE_THRESHOLD = 15; // 稍微降低阈值(原20)，因为要持续保持
    private static final int SHAKE_DURATION_REQUIRED = 1000; // 需要持续 1 秒
    // UI 组件
    private ProgressDialog progressDialog;
    private MaterialButton btnAction;
    private MaterialButton btnAdvanced; // 新增：高级模式按钮
    private TextView tvStatus;

    // 状态与配置
    private boolean isRunning = false;
    private File pendingInstallApk;
    private Uri selectedFileUri = null; // 用户选择的文件 URI

    // 传感器
    private SensorManager sensorManager;
    private Sensor accelerometer;
    private long lastShakeTime;

    // === 高级配置参数 (默认值) ===
    private boolean useCustomFile = false; // 是否使用用户选择的文件
    private boolean signV1 = true;
    private boolean signV2 = true;
    private boolean signV3 = true;
    private String customV1Prefix = "";
    private boolean forceRegenKey = false;
    private boolean saveToDownload = false; // true=保存, false=安装

    // 文件选择器
    private final ActivityResultLauncher<String> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) {
                    selectedFileUri = uri;
                    tvStatus.setText("已选择文件 (准备就绪)");
                    Toast.makeText(this, "文件已选择", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(com.google.android.material.R.style.Theme_MaterialComponents_Light_NoActionBar);
        super.onCreate(savedInstanceState);
        checkInstallPermission();
        initSensor(); // 初始化摇一摇

        // ===== 背景渐变 =====
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#4A90E2"), Color.parseColor("#50C9C3")}
        );

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackground(bg);
        root.setPadding(50, 50, 50, 50);

        // ===== 卡片 =====
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(36f);
        card.setCardElevation(16f);
        card.setCardBackgroundColor(Color.WHITE);
        card.setContentPadding(60, 80, 60, 80);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = new TextView(this);
        title.setText("Kong APK 签名器");
        title.setTextSize(24);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.parseColor("#222222"));
        content.addView(title);

        TextView sub = new TextView(this);
        sub.setText("内置 APK · 自动签名 · 智能安装");
        sub.setTextSize(14);
        sub.setTextColor(Color.GRAY);
        sub.setPadding(0, 20, 0, 40);
        content.addView(sub);

        tvStatus = new TextView(this);
        tvStatus.setText("状态：等待操作");
        tvStatus.setTextColor(Color.parseColor("#555555"));
        tvStatus.setPadding(0, 0, 0, 40);
        content.addView(tvStatus);

        btnAction = new MaterialButton(this);
        btnAction.setText("签名并安装");
        btnAction.setCornerRadius(24);
        btnAction.setTextSize(16);
        btnAction.setPadding(0, 40, 0, 40);
        btnAction.setOnClickListener(v -> {
            if (!isRunning) startSign();
        });
        content.addView(btnAction);

        // ===== 新增：高级模式按钮 (默认隐藏) =====
        btnAdvanced = new MaterialButton(this);
        btnAdvanced.setText("高级设置已开启");
        btnAdvanced.setBackgroundColor(Color.parseColor("#FF9800")); // 橙色区分
        btnAdvanced.setCornerRadius(24);
        btnAdvanced.setVisibility(View.GONE); // 初始不可见
        btnAdvanced.setOnClickListener(v -> showAdvancedDialog());
        // 加一点上边距
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 30;
        btnAdvanced.setLayoutParams(lp);
        content.addView(btnAdvanced);

        card.addView(content);
        root.addView(card);
        setContentView(root);

        progressDialog = new ProgressDialog(this);
        progressDialog.setMessage("正在处理，请稍候…");
        progressDialog.setCancelable(false);
    }

    /* ======================== 摇一摇检测逻辑 ======================== */

    private void initSensor() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sensorManager != null) {
            sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            float x = event.values[0];
            float y = event.values[1];
            float z = event.values[2];

            // 计算重力加速度
            float gForce = (float) Math.sqrt(x * x + y * y + z * z);

            // 逻辑：必须持续保持高加速度，中间一旦停顿就会重置计时
            if (gForce > SHAKE_THRESHOLD) {
                long now = System.currentTimeMillis();

                // 如果是刚开始摇
                if (shakeStartTime == 0) {
                    shakeStartTime = now;
                }

                // 检查是否已经持续了足够的时间
                if (now - shakeStartTime >= SHAKE_DURATION_REQUIRED) {
                    onShakeDetected();
                    shakeStartTime = 0; // 触发后重置，防止连续触发
                }
            } else {
                // 如果中途力度不够（停顿了），立即重置计时
                shakeStartTime = 0;
            }
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void onShakeDetected() {
        if (btnAdvanced.getVisibility() != View.VISIBLE) {
            btnAdvanced.setVisibility(View.VISIBLE);
            Toast.makeText(this, "已激活高级开发者模式！", Toast.LENGTH_SHORT).show();
            // 震动一下提升体验 (需要 VIBRATE 权限，简单起见这里省略)
        }
    }

    /* ======================== 高级设置弹窗 ======================== */

    private void showAdvancedDialog() {
        // 使用 MaterialAlertDialogBuilder，自带圆角和主题样式
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle("⚡ 高级开发者模式");
        builder.setBackgroundInsetStart(40);
        builder.setBackgroundInsetEnd(40);

        // 主容器
        LinearLayout mainLayout = new LinearLayout(this);
        mainLayout.setOrientation(LinearLayout.VERTICAL);
        mainLayout.setPadding(50, 40, 50, 20);

        ScrollView scrollView = new ScrollView(this);
        scrollView.addView(mainLayout);

        // --- 1. 核心数据源部分 ---
        addSectionTitle(mainLayout, "数据来源");

        RadioGroup rgSource = new RadioGroup(this);
        rgSource.setOrientation(LinearLayout.VERTICAL);

        RadioButton rbAssets = new RadioButton(this);
        rbAssets.setText("内置模板 (Assets)");
        rbAssets.setTextSize(15);
        rbAssets.setPadding(20, 0, 0, 0);
        rbAssets.setChecked(!useCustomFile);

        RadioButton rbFile = new RadioButton(this);
        rbFile.setText("本地文件 (手机存储)");
        rbFile.setTextSize(15);
        rbFile.setPadding(20, 0, 0, 0);
        rbFile.setChecked(useCustomFile);

        rgSource.addView(rbAssets);
        rgSource.addView(rbFile);
        mainLayout.addView(rgSource);

        // 文件选择按钮 (样式美化)
        MaterialButton btnPick = new MaterialButton(this);
        btnPick.setText("📂 点击选择 APK 文件");
        btnPick.setCompoundDrawablePadding(20);
        btnPick.setCornerRadius(12);
        btnPick.setBackgroundColor(Color.parseColor("#E0E0E0")); // 默认灰色
        btnPick.setTextColor(Color.BLACK);
        btnPick.setEnabled(useCustomFile);

        // 动态改变按钮颜色
        if(useCustomFile) btnPick.setBackgroundColor(Color.parseColor("#4A90E2"));

        btnPick.setOnClickListener(v -> filePickerLauncher.launch("application/vnd.android.package-archive"));

        LinearLayout.LayoutParams lpBtn = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpBtn.topMargin = 10;
        mainLayout.addView(btnPick, lpBtn);

        // 监听单选变化
        rgSource.setOnCheckedChangeListener((group, checkedId) -> {
            boolean isFile = (checkedId == rbFile.getId());
            useCustomFile = isFile;
            btnPick.setEnabled(isFile);
            // 切换颜色提示状态
            if (isFile) {
                btnPick.setBackgroundColor(Color.parseColor("#4A90E2"));
                btnPick.setTextColor(Color.WHITE);
                if (selectedFileUri == null) filePickerLauncher.launch("application/vnd.android.package-archive");
            } else {
                btnPick.setBackgroundColor(Color.parseColor("#E0E0E0"));
                btnPick.setTextColor(Color.GRAY);
            }
        });

        addSpacer(mainLayout);

        // --- 2. 签名方案部分 ---
        addSectionTitle(mainLayout, "签名方案组合");

        LinearLayout checkGroup = new LinearLayout(this);
        checkGroup.setOrientation(LinearLayout.HORIZONTAL);

        CheckBox cbV1 = new CheckBox(this); cbV1.setText("V1"); cbV1.setChecked(signV1);
        CheckBox cbV2 = new CheckBox(this); cbV2.setText("V2"); cbV2.setChecked(signV2);
        CheckBox cbV3 = new CheckBox(this); cbV3.setText("V3"); cbV3.setChecked(signV3);

        // 平均分配宽度
        LinearLayout.LayoutParams lpCheck = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        checkGroup.addView(cbV1, lpCheck);
        checkGroup.addView(cbV2, lpCheck);
        checkGroup.addView(cbV3, lpCheck);
        mainLayout.addView(checkGroup);

        // V1 自定义前缀输入框 (使用 Material TextInputLayout)
        TextInputLayout tilPrefix = new TextInputLayout(this, null, com.google.android.material.R.style.Widget_MaterialComponents_TextInputLayout_OutlinedBox);
        tilPrefix.setHint("V1 Manifest 前缀 (可选)");
        tilPrefix.setBoxCornerRadii(12, 12, 12, 12);

        TextInputEditText etPrefix = new TextInputEditText(tilPrefix.getContext());
        etPrefix.setText(customV1Prefix);
        etPrefix.setTextSize(14);
        tilPrefix.addView(etPrefix);

        LinearLayout.LayoutParams lpInput = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpInput.topMargin = 20;
        mainLayout.addView(tilPrefix, lpInput);

        addSpacer(mainLayout);

        // --- 3. 高级开关 ---
        addSectionTitle(mainLayout, "其他选项");

        // 密钥重置开关
        SwitchMaterial swRegen = new SwitchMaterial(this);
        swRegen.setText("强制重置密钥库");
        swRegen.setTextColor(Color.parseColor("#D32F2F")); // 红色警告色
        swRegen.setChecked(forceRegenKey);
        mainLayout.addView(swRegen);

        TextView tvRegenHint = new TextView(this);
        tvRegenHint.setText("警告：将删除旧密钥并生成全新证书");
        tvRegenHint.setTextSize(10);
        tvRegenHint.setTextColor(Color.GRAY);
        tvRegenHint.setPadding(10, 0, 0, 0);
        mainLayout.addView(tvRegenHint);

        // 导出开关
        SwitchMaterial swSave = new SwitchMaterial(this);
        swSave.setText("仅保存文件 (不自动安装)");
        swSave.setChecked(saveToDownload);
        mainLayout.addView(swSave);

        builder.setView(scrollView);

        // --- 底部按钮 ---
        builder.setPositiveButton("应用配置", (dialog, which) -> {
            signV1 = cbV1.isChecked();
            signV2 = cbV2.isChecked();
            signV3 = cbV3.isChecked();
            customV1Prefix = etPrefix.getText() != null ? etPrefix.getText().toString().trim() : "";
            forceRegenKey = swRegen.isChecked();
            saveToDownload = swSave.isChecked();
            // useCustomFile 已在监听器中更新

            // 更新主界面状态文字
            String srcText = useCustomFile ? "本地文件" : "内置模版";
            String outText = saveToDownload ? "保存" : "安装";
            tvStatus.setText("模式：" + srcText + " + " + outText);

            Toast.makeText(this, "配置已更新", Toast.LENGTH_SHORT).show();
        });

        builder.setNegativeButton("取消", null);

        // 显示弹窗
        builder.show();
    }

    // 辅助方法：添加小标题
    private void addSectionTitle(LinearLayout layout, String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(Color.parseColor("#4A90E2")); // 主题蓝
        layout.addView(tv);
    }

    // 辅助方法：添加分隔间距
    private void addSpacer(LinearLayout layout) {
        View v = new View(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 40); // 40px 间距
        v.setLayoutParams(lp);
        layout.addView(v);
    }


    /* ======================== 核心流程 (已修改) ======================== */

    private void startSign() {
        if (useCustomFile && selectedFileUri == null) {
            Toast.makeText(this, "请先在高级设置中选择文件！", Toast.LENGTH_SHORT).show();
            showAdvancedDialog();
            return;
        }

        isRunning = true;
        btnAction.setEnabled(false);
        tvStatus.setText("状态：准备数据中…");
        progressDialog.show();

        new Thread(() -> {
            try {
                // 1. 准备输入文件 input.apk
                File inputApk = new File(getCacheDir(), "input.apk");

                if (useCustomFile && selectedFileUri != null) {
                    copyUriToFile(selectedFileUri, inputApk);
                } else {
                    try (InputStream is = getAssets().open("target.apk");
                         FileOutputStream fos = new FileOutputStream(inputApk)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = is.read(buf)) != -1) fos.write(buf, 0, len);
                    }
                }

                // ========================================================
                // [新增流程] 2. 预处理：JSON 读取、SO 动态重命名与 Zip 对齐
                // ========================================================
                runOnUiThread(() -> tvStatus.setText("状态：检查配置与 Zip 对齐中…"));
                File alignedApk = new File(getCacheDir(), "aligned.apk");

                // 无论有没有 kong.json，这里都会执行全盘 Zipalign 并抹除旧签名！
                ApkModifier.modifyAndAlign(inputApk, alignedApk);

                // 3. 准备输出签名 APK 的路径
                String fileName = "signed_" + System.currentTimeMillis() + ".apk";
                File signedApk = new File(getCacheDir(), fileName);

                // 4. 执行核心签名逻辑 (将对齐后的 alignedApk 传入)
                runOnUiThread(() -> tvStatus.setText("状态：正在执行底层 V1/V2/V3 签名…"));
                SignManager.sign(this, alignedApk, signedApk,
                        signV1, signV2, signV3,
                        customV1Prefix, forceRegenKey);

                forceRegenKey = false;

                // 5. 结尾安装
                runOnUiThread(() -> {
                    progressDialog.dismiss();
                    if (saveToDownload) {
                        saveApkToDownloads(signedApk);
                    } else {
                        checkAndInstall(signedApk);
                    }
                });

            } catch (Exception e) {
                e.printStackTrace();
                runOnUiThread(() -> onFailed(e.getMessage()));
            }
        }).start();
    }

    /* ======================== 新增工具方法 ======================== */

    // 将 Uri 内容复制到临时文件
    private void copyUriToFile(Uri uri, File dest) throws Exception {
        try (InputStream is = getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(dest)) {
            if (is == null) throw new Exception("无法读取选中的文件");
            byte[] buf = new byte[8192];
            int len;
            while ((len = is.read(buf)) != -1) fos.write(buf, 0, len);
        }
    }

    // 保存到 Download 目录 (适配所有版本)
    private void saveApkToDownloads(File apkFile) {
        tvStatus.setText("状态：正在保存到下载目录...");

        new Thread(() -> {
            try {
                String fileName = "Signed_" + System.currentTimeMillis() + ".apk";

                // === 版本分流处理 ===
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    // 方案 A: Android 10 (API 29) +
                    // 使用 MediaStore，无需敏感权限
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive");
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);

                    // 这里加了判断后，编译器就知道只会运行在 API 29+ 环境，不会报错了
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);

                    if (uri != null) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri);
                             FileInputStream fis = new FileInputStream(apkFile)) {
                            byte[] buf = new byte[8192];
                            int len;
                            while ((len = fis.read(buf)) != -1) os.write(buf, 0, len);
                        }
                    } else {
                        throw new Exception("MediaStore 创建记录失败");
                    }

                } else {
                    // 方案 B: Android 9 (API 28) 及以下
                    // 使用传统文件路径
                    // 【重要】请确保 AndroidManifest.xml 有 <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" />
                    File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    if (!downloadsDir.exists()) downloadsDir.mkdirs();

                    File destFile = new File(downloadsDir, fileName);

                    try (FileInputStream fis = new FileInputStream(apkFile);
                         FileOutputStream fos = new FileOutputStream(destFile)) {
                        byte[] buf = new byte[8192];
                        int len;
                        while ((len = fis.read(buf)) != -1) fos.write(buf, 0, len);
                    }

                    // 广播通知系统扫描新文件，否则在文件管理中可能看不到
                    sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(destFile)));
                }

                runOnUiThread(() -> {
                    resetUI();
                    tvStatus.setText("状态：保存成功");
                    Toast.makeText(this, "已保存到 Download 文件夹", Toast.LENGTH_LONG).show();
                });

            } catch (Exception e) {
                e.printStackTrace();
                runOnUiThread(() -> onFailed("保存失败: " + e.getMessage() + "\n(低版本需确保存储权限)"));
            }
        }).start();
    }


    /* ======================== 原有安装逻辑 (未修改核心) ======================== */

    private void checkAndInstall(File apk) {
        try {
            PackageInfo apkInfo = getApkInfo(apk);
            if (apkInfo == null) {
                onFailed("无法解析 APK (可能签名损坏)");
                return;
            }

            String pkg = apkInfo.packageName;

            if (!isInstalled(pkg)) {
                installApk(apk);
                return;
            }

            Signature[] installed = getInstalledSignatures(pkg);
            Signature[] target = getApkSignatures(apk);

            if (isSignatureSame(installed, target)) {
                installApk(apk);
            } else {
                tvStatus.setText("状态：签名不同，需先卸载");
                requestUninstall(pkg, apk);
            }

        } catch (Exception e) {
            onFailed(e.getMessage());
        }
    }

    private void installApk(File apk) {
        tvStatus.setText("状态：等待安装确认");

        Uri uri = FileProvider.getUriForFile(
                this,
                getPackageName() + ".fileprovider",
                apk
        );

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(intent);

        resetUI();
    }

    private void requestUninstall(String pkg, File apk) {
        pendingInstallApk = apk;
        Intent intent = new Intent(Intent.ACTION_DELETE);
        intent.setData(Uri.parse("package:" + pkg));
        startActivityForResult(intent, REQ_UNINSTALL);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQ_UNINSTALL && pendingInstallApk != null) {
            installApk(pendingInstallApk);
            pendingInstallApk = null;
        }
    }

    /* ======================== 工具方法 ======================== */

    private PackageInfo getApkInfo(File apk) {
        return getPackageManager().getPackageArchiveInfo(
                apk.getAbsolutePath(),
                PackageManager.GET_SIGNING_CERTIFICATES
        );
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private Signature[] getInstalledSignatures(String pkg) throws Exception {
        PackageInfo info = getPackageManager().getPackageInfo(
                pkg, PackageManager.GET_SIGNING_CERTIFICATES);

        // 修复：先判断 signingInfo 是否为 null
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            return info.signingInfo.getApkContentsSigners();
        }

        // 如果是低版本，或者高版本但 signingInfo 为空（罕见），回退到 signatures
        return info.signatures;
    }

    private Signature[] getApkSignatures(File apk) {
        PackageInfo info = getApkInfo(apk);
        if (info == null) return null;

        // 修复：先判断 signingInfo 是否为 null
        if (Build.VERSION.SDK_INT >= 28 && info.signingInfo != null) {
            return info.signingInfo.getApkContentsSigners();
        }

        return info.signatures;
    }

    private boolean isSignatureSame(Signature[] a, Signature[] b) throws Exception {
        if (a == null || b == null) return false;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return Arrays.equals(
                md.digest(a[0].toByteArray()),
                md.digest(b[0].toByteArray())
        );
    }

    private void checkInstallPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !getPackageManager().canRequestPackageInstalls()) {
            startActivity(new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
        }
    }

    private void resetUI() {
        isRunning = false;
        btnAction.setEnabled(true);
    }

    private void onFailed(String msg) {
        progressDialog.dismiss();
        resetUI();
        tvStatus.setText("状态：失败");
        Toast.makeText(this, "失败：" + msg, Toast.LENGTH_LONG).show();
    }
}
