# Kong APK 签名器 (ApkSigner)

一个专为 Android 开发者打造的高级 APK 处理与签名工具，支持动态资源修改、全版本签名方案以及智能对齐优化。

## 🌟 核心功能

- **全版本签名支持**：集成 [apksig](https://android.googlesource.com/platform/tools/apksig/) 库，支持 V1 (Jar Signature)、V2 (Full APK Signature) 和 V3 (APK Signature Scheme v3) 方案。
- **动态 SO 重命名引擎**：
    - 自动扫描并解析 `assets/kong.json`。
    - 随机化重命名指定的 `.so` 动态链接库文件。
    - 自动同步更新 APK 内部 JSON 配置文件，确保逻辑一致性。
- **4KB 页对齐 (ZipAlign)**：
    - 针对 `.so` 文件实现严苛的 4096 字节对齐。
    - 解决 Android 11+ 环境下因未对齐导致的安装失败（`res=-2`）。
    - 优化运行内存占用，支持 SO 库直接从 APK 读取执行。
- **智能安装逻辑**：
    - 自动检测本地已安装应用。
    - 比对签名 SHA-256 指纹，若签名冲突则引导用户一键卸载后再安装。
- **高级开发者模式**：
    - **激活方式**：在主界面持续“摇一摇”手机 1 秒即可激活。
    - 支持自定义 V1 Manifest 前缀（随机生成以规避特征检测）。
    - 支持强制重置证书密钥库（KeyStore）。
    - 可选“仅保存到下载目录”而不触发安装。

## 🛠️ 技术实现

- **语言**：Java / Kotlin
- **核心算法**：手动构造 ZIP Local File Header 的 Extra Field 以实现字节对齐。
- **安全**：内置 PKCS12 密钥库生成逻辑，每次生成的证书均为唯一随机标识。
- **UI 风格**：基于 Google Material Components 3 的沉浸式设计。

## 🚀 快速开始

1. **普通模式**：点击“签名并安装”，程序会自动处理内置的 `target.apk`。
2. **高级模式**：
    - 摇一摇手机激活。
    - 点击“高级设置”选择手机本地的 APK 文件。
    - 配置所需的签名方案（V1/V2/V3）。
    - 点击“应用配置”后进行处理。

## 📦 项目结构

- `MainActivity.java`: 主交互逻辑与传感器监听。
- `SignManager.java`: 封装底层 apksig 库，管理证书生成与签名流程。
- `ApkModifier.java`: 核心预处理引擎，负责 ZIP 重构、SO 处理与对齐。

## ⚠️ 注意事项

- 本工具生成的签名证书为随机生成的自签名证书，请勿用于发布正式版应用。
- 若要保存文件到下载目录，在 Android 10 以下版本请确保已授予存储权限。

---
*Created by Kong*
