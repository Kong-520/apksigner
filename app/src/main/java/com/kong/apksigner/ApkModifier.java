package com.kong.apksigner;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public class ApkModifier {

    /**
     * 核心预处理引擎：读取 JSON -> 验证 SO -> 动态重命名 -> 全局 Zipalign 对齐 (完美过 res=-2)
     */
    public static void modifyAndAlign(File inApk, File outApk) throws Exception {
        String oldSoName = null;
        String randomSoName = null;
        byte[] newJsonBytes = null;

        // ==========================================
        // 1. 初步扫描：检查 kong.json 与目标 SO 文件是否存在
        // ==========================================
        try (ZipFile zipFile = new ZipFile(inApk)) {
            ZipEntry jsonEntry = zipFile.getEntry("assets/kong.json");
            if (jsonEntry != null) {
                try (InputStream is = zipFile.getInputStream(jsonEntry)) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buffer = new byte[1024];
                    int len;
                    while ((len = is.read(buffer)) != -1) baos.write(buffer, 0, len);
                    String jsonStr = new String(baos.toByteArray(), "UTF-8");

                    JSONObject json = new JSONObject(jsonStr);
                    if (json.has("Im_GUI_so")) {
                        String tempSoName = json.getString("Im_GUI_so");

                        boolean soExists = false;
                        String targetSuffix = "/lib" + tempSoName + ".so";
                        Enumeration<? extends ZipEntry> entries = zipFile.entries();
                        while (entries.hasMoreElements()) {
                            if (entries.nextElement().getName().endsWith(targetSuffix)) {
                                soExists = true;
                                break;
                            }
                        }

                        if (soExists) {
                            oldSoName = tempSoName;
                            randomSoName = generateRandomName();
                            json.put("Im_GUI_so", randomSoName);
                            newJsonBytes = json.toString(4).replace("\\/", "/").getBytes("UTF-8");
                        }
                    }
                }
            }
        }

        // ==========================================
        // 2. 重打包与 4KB Zipalign 对齐 (核心算法)
        // ==========================================
        try (ZipFile zipFile = new ZipFile(inApk);
             FileOutputStream fos = new FileOutputStream(outApk)) {

            CountingOutputStream cos = new CountingOutputStream(fos);
            ZipOutputStream zos = new ZipOutputStream(cos);

            Enumeration<? extends ZipEntry> entries = zipFile.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();

                if (name.startsWith("META-INF/")) continue;

                if (newJsonBytes != null && name.equals("assets/kong.json")) {
                    ZipEntry newEntry = new ZipEntry("assets/kong.json");
                    newEntry.setMethod(ZipEntry.DEFLATED);
                    newEntry.setTime(System.currentTimeMillis());
                    zos.putNextEntry(newEntry);
                    zos.write(newJsonBytes);
                    zos.closeEntry();
                    continue;
                }

                if (oldSoName != null && name.startsWith("lib/") && name.endsWith("/lib" + oldSoName + ".so")) {
                    name = name.replace("/lib" + oldSoName + ".so", "/lib" + randomSoName + ".so");
                }

                ZipEntry newEntry = new ZipEntry(name);

                // 【核心修复区开始：破除 res=-2 魔咒】
                boolean isSo = name.endsWith(".so");

                // 1. 强制将所有 .so 文件设为 STORED (无压缩状态)
                int method = isSo ? ZipEntry.STORED : entry.getMethod();
                newEntry.setMethod(method);

                // 保持原时间戳，防止 ZipOutputStream 自动插入额外时间戳字段导致偏移量计算错误
                long time = entry.getTime();
                newEntry.setTime(time != -1 ? time : System.currentTimeMillis());

                if (method == ZipEntry.STORED) {
                    // 对于 STORED，必须显式传递大小和 CRC，无论它原本是否被压缩，ZipFile 都能提供正确的值
                    newEntry.setSize(entry.getSize());
                    newEntry.setCompressedSize(entry.getSize());
                    newEntry.setCrc(entry.getCrc());

                    long currentOffset = cos.getCount();
                    byte[] nameBytes = name.getBytes("UTF-8");
                    long headerSize = 30 + nameBytes.length; // ZIP 本地文件头固定 30 字节 + 名字长度

                    // 2. Android 底层 Linker 强行要求 .so 库必须是 4096 (4KB) 页对齐！
                    int alignment = isSo ? 4096 : 4;

                    long dataStartOffset = currentOffset + headerSize + 4;
                    int padding = (int) ((alignment - (dataStartOffset % alignment)) % alignment);

                    // 构造 Zipalign 空白填充特征标
                    byte[] extra = new byte[4 + padding];
                    extra[0] = (byte) 0x35;
                    extra[1] = (byte) 0xD9;
                    extra[2] = (byte) (padding & 0xFF);
                    extra[3] = (byte) ((padding >> 8) & 0xFF);

                    newEntry.setExtra(extra);
                }
                // 【核心修复区结束】

                zos.putNextEntry(newEntry);
                try (InputStream is = zipFile.getInputStream(entry)) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = is.read(buffer)) != -1) zos.write(buffer, 0, len);
                }
                zos.closeEntry();
            }
            zos.close();
        }
    }

    private static String generateRandomName() {
        String chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        Random rnd = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            sb.append(chars.charAt(rnd.nextInt(chars.length())));
        }
        return sb.toString();
    }

    /**
     * 字节游标计数器：用于精准抓取当前写入流的底层偏移量
     */
    private static class CountingOutputStream extends FilterOutputStream {
        private long count = 0;
        public CountingOutputStream(OutputStream out) { super(out); }
        @Override public void write(int b) throws IOException { out.write(b); count++; }
        @Override public void write(byte[] b, int off, int len) throws IOException { out.write(b, off, len); count += len; }
        public long getCount() { return count; }
    }
}