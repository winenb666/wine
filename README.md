# 我的游戏库 · My Game Library

一个轻量的个人游戏收藏管理应用，支持网页版与 Android App 双端。把玩过和想玩的（视觉小说 / Galgame 等）游戏整理成一座可翻阅的"书架"，支持封面、简介、标签、开发商、年份、收藏、搜索、翻译，以及一键跳转到购买页面。

> 所有数据只保存在你自己的设备本地，不上传任何服务器，隐私无忧。

## 📥 直接下载安装（无需构建）

**[⬇️ 点此下载最新版 APK](https://github.com/winenb666/wine/releases/latest/download/MyGameLibrary.apk)**

手机浏览器打开上面的链接即可下载安装，不需要任何构建工具。若提示"禁止安装未知来源"，在系统设置里允许一下即可（最低 Android 7.0）。

- **最新版直链**（更新后链接不变）：`https://github.com/winenb666/wine/releases/latest/download/MyGameLibrary.apk`
- **历史版本与更新说明**：[Releases 页面](https://github.com/winenb666/wine/releases)

> 提供的是**空库版**：不含任何预置游戏数据，也不含 API Key（翻译需在 App 内自行填写）。放心分享。

## ✨ 功能

- **书架管理**：已玩 / 未玩 / 收藏 分类，支持搜索与排序
- **卡片式界面**：书脊 + 封面 + 悬停快捷操作，支持深浅色主题
- **联网搜索录入**：添加游戏时可搜索 Steam / VNDB，自动填入名称、简介、开发商、年份、封面
- **AI 翻译**：一键把外文简介翻译成中文，支持多种厂商 API（见下）
- **购买跳转**：每个游戏可配置多个购买链接（Steam / 官网 / DLsite 等），一键在系统浏览器打开；未配置时自动按游戏名去 Steam / VNDB / Google 搜索
- **自定义外观**：深浅色主题、自定义背景图
- **多厂商翻译 API**：智谱 / DeepSeek / 通义千问 / Kimi / OpenAI / 自定义（OpenAI 兼容接口），Key 只存本机

## 📁 项目结构

```
.
├── index.html          # 应用主体（HTML + CSS + JS，单文件）
├── games.js            # 初始游戏数据（默认空库）
├── assets/             # 静态资源
│   ├── covers/         # 示例封面图（可自由增删）
│   ├── fonts/          # 字体文件
│   └── bg/             # 背景图
└── android-app/        # Android 工程（无 Gradle，手动构建）
    ├── java/           # Java 源码（WebView 容器 + 原生桥接）
    ├── res/            # 图标等资源
    ├── build_apk.sh    # 一键构建脚本
    ├── release.keystore# 签名密钥
    └── AndroidManifest.xml
```

## 🚀 使用方式

### 网页版
直接用浏览器打开 `index.html` 即可（部分联网功能需通过本地 HTTP 服务访问时更稳定）。

### Android App
直接下载 [最新版 APK](https://github.com/winenb666/wine/releases/latest/download/MyGameLibrary.apk) 安装即可，最低支持 Android 7.0（API 24）；也可按 [BUILD.md](BUILD.md) 从源码自行构建。

## 🔑 关于 API Key

**本项目源码中不含任何 API Key。** 翻译功能需要在 App 内「设置 → 翻译服务」中自行填写你自己的 Key：

1. 选择服务商（如智谱、DeepSeek 等）
2. 填写该服务商的 Base URL（选择服务商时会自动填入默认值）
3. 填写你的 API Key
4. 填写模型名（选择服务商时会自动填入默认值）
5. 保存

Key 只保存在你设备的本地存储中，不会随项目分发，也不会上传到任何服务器。

## 📖 数据说明

游戏数据存放于浏览器 / App 的 `localStorage`，键名：

| 键名 | 内容 |
|---|---|
| `myGameLibrary.v1` | 游戏列表（已玩 / 未玩、封面、简介等） |
| `myGameLibrary.settings.v1` | 主题、背景、翻译服务配置 |
| `myGameLibrary.buy.v1` | 每款游戏的购买链接 |

游戏对象字段：

| 字段 | 说明 |
|---|---|
| `id` | 唯一标识 |
| `name` | 游戏名称 |
| `cover` / `customCover` | 封面路径 / 用户上传的封面（base64） |
| `intro` | 简介 |
| `dev` / `year` | 开发商 / 年份 |
| `tags` | 标签数组 |
| `fav` | 是否收藏 |

## 🛠 从源码构建 APK

见 [BUILD.md](BUILD.md)。

## ⚠️ 素材说明

见 [ASSETS_NOTE.md](ASSETS_NOTE.md)。
