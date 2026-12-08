# 我的游戏库 · My Game Library

一个轻量的个人游戏收藏管理应用，支持网页版与 Android App 双端。把玩过和想玩的（视觉小说 / Galgame 等）游戏整理成一座可翻阅的"书架"，支持封面、简介、标签、开发商、年份、收藏、搜索、翻译，以及一键跳转到购买页面。

> 所有数据只保存在你自己的设备本地，不上传任何服务器，隐私无忧。

## 📥 直接下载安装（无需构建）

**[⬇️ 点此下载最新版 APK](https://github.com/winenb666/wine/releases/latest/download/MyGameLibrary.apk)**

手机浏览器打开上面的链接即可下载安装，不需要任何构建工具。若提示"禁止安装未知来源"，在系统设置里允许一下即可（最低 Android 7.0）。

- **最新版直链**（更新后链接不变）：`https://github.com/winenb666/wine/releases/latest/download/MyGameLibrary.apk`
- **历史版本与更新说明**：[Releases 页面](https://github.com/winenb666/wine/releases)

> 提供的是**空库版**：不含任何预置游戏数据，也无需任何 API Key。放心分享。

## ✨ 功能

- **书架管理**：已玩 / 未玩 / 收藏 分类，支持搜索与排序
- **卡片式界面**：书脊 + 封面 + 悬停快捷操作，支持深浅色主题
- **联网搜索录入**：添加游戏时可搜索 Steam / VNDB，自动填入名称、简介、开发商、年份、封面
- **免 Key 翻译**：一键把外文简介翻译成中文，内置免费翻译服务，**无需申请或填写任何 API Key**
- **游玩记录**：已玩游戏可记录个人星级、一句话感想、游玩时长、评分、通关日期，直接显示在卡片上
- **安利海报分享**：把游戏生成精美海报（三种样式），分享到微信 / QQ / 微博等；海报含二维码
- **分享码一键入库**：朋友扫海报上的二维码即可唤起本 App，弹出这款游戏并一键加入自己的书库
- **购买跳转**：每个游戏可配置多个购买链接（Steam / 官网 / DLsite 等），一键在系统浏览器打开
- **自定义外观**：深浅色主题、自定义背景图、漂浮光斑动效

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

## 🌐 关于翻译

**本项目不含任何 API Key，也无需用户填写。** 翻译功能内置了免费翻译服务（Google 翻译免费端点，MyMemory 兜底自动切换），点一下「翻译成中文」即可用。设置里已移除所有 Key 相关配置，避免暴露与申请门槛。

## 📖 数据说明

游戏数据存放于浏览器 / App 的 `localStorage`，键名：

| 键名 | 内容 |
|---|---|
| `myGameLibrary.v1` | 游戏列表（已玩 / 未玩、封面、简介、游玩记录等） |
| `myGameLibrary.settings.v1` | 主题、背景 |
| `myGameLibrary.buy.v1` | 每款游戏的购买链接 |
| `myGameLibrary.shareTpl.v1` | 上次使用的海报样式 |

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
| `rating` | 个人星级（0-5，已玩） |
| `note` / `hours` / `score` / `finish` | 感想 / 时长 / 评分 / 日期（已玩） |

## 📤 关于分享码

海报上的二维码是一个深链（`mygamelib://share/?g=...`），内含游戏的核心信息（不含封面）。朋友用本 App 扫码后会唤起应用，弹出这款游戏，可选择加入「已玩」或「未玩」。海报底部标注了本项目 GitHub 地址，方便朋友自行下载。

## 🛠 从源码构建 APK

见 [BUILD.md](BUILD.md)。

## ⚠️ 素材说明

见 [ASSETS_NOTE.md](ASSETS_NOTE.md)。
