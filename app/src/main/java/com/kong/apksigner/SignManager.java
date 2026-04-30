package com.kong.apksigner;

import android.content.Context;
import com.android.apksig.ApkSigner;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.Date;
import java.util.Random;

public class SignManager {

    private static final String KS_NAME = "internal_kong_keystore.p12";
    private static final String ALIAS = "kong_identity";
    private static final char[] PASSWORD = "kong_password_123".toCharArray();

    /**
     * 核心签名方法（升级版）
     */
    public static void sign(Context context,
                            File inputApk,
                            File outputApk,
                            boolean enableV1, boolean enableV2, boolean enableV3,
                            String customV1Prefix,
                            boolean forceRegenerateKey) throws Exception {

        // 1. 准备 V1 前缀
        String v1Prefix = (customV1Prefix != null && !customV1Prefix.isEmpty())
                ? customV1Prefix
                : generateRandomV1Prefix();

        // 2. 获取密钥库 (如果需要强制重置，先删除旧文件)
        KeyStore ks = getOrGenerateKeyStore(context, forceRegenerateKey);
        PrivateKey privateKey = (PrivateKey) ks.getKey(ALIAS, PASSWORD);
        X509Certificate certificate = (X509Certificate) ks.getCertificate(ALIAS);

        // 3. 构建签名配置
        ApkSigner.SignerConfig signerConfig =
                new ApkSigner.SignerConfig.Builder(
                        v1Prefix,
                        privateKey,
                        Collections.singletonList(certificate)
                ).build();

        // 4. 执行签名
        ApkSigner.Builder builder = new ApkSigner.Builder(Collections.singletonList(signerConfig))
                .setInputApk(inputApk)
                .setOutputApk(outputApk)
                .setV1SigningEnabled(enableV1)
                .setV2SigningEnabled(enableV2)
                .setV3SigningEnabled(enableV3);

        builder.build().sign();
    }

    private static String generateRandomV1Prefix() {
        String base = "ABCDEFGHIJKLMNOPQRSTUVWXYZqwertyuiopasldkfjghzmxncbv1234569870";
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            sb.append(base.charAt(r.nextInt(base.length())));
        }
        return sb.toString();
    }

    private static KeyStore getOrGenerateKeyStore(Context context, boolean forceNew) throws Exception {
        File ksFile = new File(context.getFilesDir(), KS_NAME);

        // 如果强制重新生成，且文件存在，则删除
        if (forceNew && ksFile.exists()) {
            ksFile.delete();
        }

        KeyStore ks = KeyStore.getInstance("PKCS12");

        if (ksFile.exists()) {
            try (FileInputStream fis = new FileInputStream(ksFile)) {
                ks.load(fis, PASSWORD);
            }
        } else {
            // 生成新密钥
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();

            X509Certificate cert = generateRandomCertificate(kp);

            ks.load(null, null);
            ks.setKeyEntry(ALIAS, kp.getPrivate(), PASSWORD, new Certificate[]{cert});

            try (FileOutputStream fos = new FileOutputStream(ksFile)) {
                ks.store(fos, PASSWORD);
            }
        }
        return ks;
    }

    private static X509Certificate generateRandomCertificate(KeyPair kp) throws Exception {
        String dn = "CN=Dev_" + rand(16) +
                ", O=Org_" + rand(14) +
                ", OU=Unit_" + rand(12) +
                ", C=CN";

        X500Name name = new X500Name(dn);
        Date from = new Date();
        Date to = new Date(from.getTime() + 100L * 365 * 24 * 60 * 60 * 1000); // 100年
        BigInteger serial = BigInteger.valueOf(System.currentTimeMillis());

        X509v3CertificateBuilder builder =
                new JcaX509v3CertificateBuilder(
                        name, serial, from, to, name, kp.getPublic());

        ContentSigner signer =
                new JcaContentSignerBuilder("SHA256WithRSA")
                        .build(kp.getPrivate());

        return new JcaX509CertificateConverter()
                .getCertificate(builder.build(signer));
    }

    private static String rand(int len) {
        String base = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        Random r = new Random();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            sb.append(base.charAt(r.nextInt(base.length())));
        }
        return sb.toString();
    }
}
