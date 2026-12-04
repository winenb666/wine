# 从源码构建 APK

手动构建脚本 `android-app/build_apk.sh` 无需 Gradle / Android Studio，直接用 Android SDK 的命令行工具完成编译、打包与签名。

## 环境要求

- Linux / macOS（Windows 建议用 WSL）
- JDK 8 或以上（`javac` 可用）
- Android SDK，且已安装：
  - `build-tools/35.0.0`（用到 `aapt2`、`d8`、`zipalign`、`apksigner`）
  - `platforms/android-35/android.jar`
- `zip`、`keytool`

## 一键构建

```bash
cd android-app
./build_apk.sh
```

脚本会依次完成：

1. 把 `index.html`、`games.js`、`assets/` 拷贝进 `android-app/assets/`
2. 用 `aapt2` 编译并链接资源（图标、清单、资产）
3. 用 `javac` 编译 Java 源码
4. 用 `d8` 生成 `classes.dex`
5. 打包并 `zipalign` 对齐
6. 用 `release.keystore` 签名，输出到项目根目录的 `我的游戏库.apk`

## 关于签名密钥

脚本在首次构建时会自动生成一个自签名密钥 `android-app/release.keystore`（密码 `gamelib123`，别名 `gamelib`）。

> **重要**：这个密钥只用于个人自签名。请妥善保管，一旦丢失，将无法以相同签名更新已安装的应用（只能先卸载旧版再装）。若打算正式发布，请换成你自己的密钥并修改脚本中的签名参数。

## 自定义 SDK 路径

默认从环境变量 `ANDROID_SDK_ROOT` 读取 SDK 路径，未设置时回退到 `/opt/android-sdk`：

```bash
export ANDROID_SDK_ROOT=/path/to/your/android-sdk
./build_apk.sh
```

## 修改应用信息

- 应用名称：`android-app/res/values/strings.xml`
- 版本号：`android-app/AndroidManifest.xml` 中的 `android:versionCode` / `android:versionName`
- 应用图标：替换 `android-app/res/mipmap-*/ic_launcher.png`（需提供 mdpi 48 / hdpi 72 / xhdpi 96 / xxhdpi 144 / xxxhdpi 192 五种尺寸）

## 常见问题

- **`aapt2` 找不到**：确认 SDK 路径与 build-tools 版本匹配脚本中的 `35.0.0`。
- **签名验证失败**：删除 `android-app/assets/` 后重试（脚本会重新生成）。
- **安装提示"应用未安装"**：通常是签名不一致，卸载旧版后再安装。
