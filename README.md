<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/brand-horizontal-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/images/brand-horizontal-light.png" />
    <img src="docs/images/brand-horizontal-light.png" width="520" alt="NovaBox — 极光星芒方框标志与品牌字标" />
  </picture>
  <h1>NovaBox</h1>
  <p>面向 Android 电视 / 电视盒子与 Android 手机 / 平板的双端原生播放器。</p>
  <p>作者：<a href="https://github.com/Pilipala9919">Pilipala</a> · Android 电视：1.1.01 · Android 手机 / 平板：1.1.01 · 各端独立更新</p>
  <p><a href="https://github.com/YangG93/novabox/releases"><strong>下载（GitHub Releases）</strong></a> · <a href="docs/USER_GUIDE.md">使用指南</a> · <a href="docs/BUILD.md">构建说明</a> · <a href="docs/PRIVACY.md">隐私说明</a> · <a href="https://github.com/YangG93/novabox">源码与版本记录</a></p>
  <p><strong>本软件完全免费，收费的都是二开冒充，请勿付费。</strong>安装包请从本仓库 <a href="https://github.com/YangG93/novabox/releases">Releases</a> 下载，并核对 SHA-256 校验值。</p>
</div>

> **本产品仅为播放与内容管理工具，不内置、不提供、不托管、不售卖任何影视资源，也不提供影视资源配置地址、账号或会员权益。内容及配置需由用户自行合法获取，并确保拥有相应访问和使用权。**

> **上游项目**：NovaBox 基于 [MarcoMovie](https://github.com/Pilipala9919/MarcoMovie)（作者 [Pilipala](https://github.com/Pilipala9919)）的开源源码二次开发，遵循 GPL-3.0-only 许可；上游项目的名称、版权与署名归原作者所有。

## 产品介绍

NovaBox 是基于上游开源项目 MarcoMovie 二次开发的 Android 播放器。本仓库目前只包含两个**完全独立、各自演进、互不同步**的原生 Android 工程：

- **`android-tv/`（电视端）**：面向 Android TV / 电视盒子的大屏界面，使用遥控器方向键与确认键操作：顶部 Dock、连续焦点移动、按返回键回到原浏览位置，只编打 32 位 `armeabi-v7a`。
- **`android-mobile/`（手机 / 平板端）**：面向触屏手机与平板的独立移动端界面：自适应导航、原生输入法与剪贴板导入、全屏手势播放，编打 `armeabi-v7a` + `arm64-v8a`。

两端应用包名均为 `com.novabox.app`，通过 `AndroidManifest.xml` 中的 `com.novabox.app.EDITION`（`tv` / `mobile`）与各自的更新通道（`updates/android-tv-ota.json` / `updates/android-mobile-ota.json`）严格隔离，不能互相覆盖，也不能安装在同一台设备的同一个应用位上。界面、配置管理、播放控制和本地搜索匹配都在设备上运行；本项目不运营影视内容服务。应用没有预装片库，第一次打开时，用户需要自行导入有权使用的配置。

## 能做什么

| 功能 | 当前能力 |
| --- | --- |
| 电视端大屏交互 | 10 英尺界面：首页悬浮 Dock / 顶部 Dock、遥控方向键连续焦点移动、分类筛选与返回恢复原浏览位置 |
| 手机 / 平板专属 UI | 独立移动端界面：保留系统状态栏、去除遥控器焦点框，随横竖屏切换底部或侧边导航，原生键盘搜索与剪贴板一键粘贴导入 |
| 内容详情与选集 | 电视端沉浸海报详情与分栏滚动；手机端左海报右信息紧凑卡片、可折叠简介、线路胶囊、每 50 集自动分组、正序 / 倒序与触控选集网格；两端接入纯文字媒体规格徽章（`4K` / `HDR10+` / `DV · ATMOS` 等，零第三方商标图形） |
| 我的收藏与历史 | 详情页一键收藏，观看历史与收藏本地保存，支持单条删除与一键清空、继续观看卡片 |
| 全局搜索 | 在已导入且可搜索的配置项之间并发检索；电视端内置遥控拼音键盘（中文、全拼、首拼），手机端调起系统输入法软键盘 |
| 播放控制与手势 | 电视端确认键暂停 / 继续、长按快进预览、片头片尾跳过与定时关闭；手机端支持双击自定义、左右滑快进快退、左右半屏亮度 / 音量、长按 `2.0×` 倍速及横滑 `1.25×–5.0×`、上滑锁定 |
| 播放内核 | Android 两端基于 Media3 1.10：FFmpeg 音频扩展、libvpx / libgav1 软解与可选 MPV 播放内核；详见 [DECODERS.md](docs/DECODERS.md) |
| 字幕与弹幕 | 外挂 SRT / VTT / ASS / TTML 字幕及流内音轨 / 字幕轨切换（字幕渲染在弹幕上方）；内置 30 秒分片弹幕引擎，仅在用户自行配置兼容服务或导入本地 XML / JSON 弹幕文件后生效，不提供在线弹幕资源 |
| 直播与列表 | 读取用户提供的 M3U / TXT 直播列表与分组，电视端遥控快速换台，手机端分组 / 频道点选即播 |
| 配置导入与备份 | 电视端提供同一局域网手机扫码推送、遥控手动输入与备份导入；手机端提供原生输入框、剪贴板一键粘贴与本地 JSON 文件选择；两端支持配置备份与还原 |
| 推送到电视（局域网） | **推送安装包**：同一 Wi-Fi 下，电视打开「手机扫码配置」保持局域网服务在线，手机端「推送 APK 到电视」可把任意 APK 直传电视。NovaBox TV 版更新包会校验类型、签名与版本；其他 APK 同样可推送，仅校验安装包格式、minSdk 与降级，电视端确认弹窗会显示应用名、包名与版本后再安装。**推送配置**：扫码或网页表单把订阅源推到电视 |
| 多端网络同步 | 两端互通 `marco-movie-sync` v2 协议：支持用户自配 WebDAV（坚果云 / NAS / Alist / Nextcloud 等）自动云同步，以及同一局域网内的点对点双向互传，合并观看历史、收藏与可选的订阅源配置；隐私空间与网盘 / Emby 登录凭据隔离保存 |
| 网盘与 Emby | 支持 Emby、Alist、网盘账号扫码授权与本地回环分片代理播放；账号与凭据仅保存在本机，不内置任何账号 |
| 投屏与遥控 | 电视端内置 DLNA / UPnP 渲染器接收手机投屏，并提供扫码网页遥控 / 搜索输入 |
| 软件更新 | 设置内检查更新：镜像线路与 GitHub 直连可切换（均指向本仓库 Releases），下载后核对 SHA-256 与签名，更新清单发布于本仓库 `updates/` |
| 个性化 | 极光氛围背景、分级转场动效、自定义壁纸与界面缩放；按系统「减少动态效果」设置自动停帧 |

全局搜索的范围是**用户已导入的配置**，不是互联网全网搜索。拼音匹配结合本地字词典和已浏览 / 搜索过的标题，首拼存在歧义时可改用完整中文。功能存在不代表任意配置或服务都兼容。

## 安装与开始使用

1. 在本仓库 [Releases](https://github.com/YangG93/novabox/releases) 下载对应的安装包，并核对同页公布的 `.sha256` 校验值：
   - **Android 电视 / 盒子**：`NovaBox-<版本>-android-tv.apk`（仅 ARM 32 位 `armeabi-v7a`）
   - **Android 手机 / 平板**：`NovaBox-<版本>-android-mobile.apk`（`armeabi-v7a` + `arm64-v8a`）
2. 当前版本为 `1.1.01`（构建 `10101`），两端最低要求 Android 6.0（API 23）。手机 / 平板安装包直接安装即可；电视端如提示未知来源受限，请在系统设置中允许对应安装器或文件管理器安装未知来源应用。
3. 打开应用导入配置：
   - **手机 / 平板端**：直接在首页欢迎卡片输入网址，或复制配置链接 / JSON 后一键读取剪贴板导入，也可选择本地 JSON 文件，无需扫码。
   - **电视端**：打开「手机扫码配置」二维码，用同一 Wi-Fi 下的手机扫码粘贴自行合法获取的配置地址即可推送；也可遥控器手动输入或通过 WebDAV 同步导入。本项目不提供获取影视资源的方法或地址。
4. 需要给电视安装或更新安装包时，不必使用 U 盘：保持电视端「手机扫码配置」的局域网服务在线，在手机端「云同步与隐私互联 → 推送 APK 到电视」选择 APK 并填入 / 扫描电视地址即可推送。推 NovaBox TV 版更新包会校验签名与版本；推其他 APK 时电视端会显示应用名、包名与版本，确认后才调用系统安装器。
5. Android 标准版的扩展脚本执行默认开启，可在设置中关闭；仅导入信任的配置。需要网盘或 Emby 授权时，应由本人在服务提供方界面完成登录。

发版说明模板见 [docs/RELEASE_NOTES_TEMPLATE.md](docs/RELEASE_NOTES_TEMPLATE.md)（首行固定放下载引导）。

同一应用签名的安装包一般可以覆盖升级；自行编译或自签会生成自己的开发签名，不能保证覆盖官方发布包。卸载会删除应用本地数据，请先妥善保存必要配置。详细操作见[使用指南](docs/USER_GUIDE.md)。

## 设备与兼容性说明

- **系统版本**：两端最低 Android 6.0（API 23），`targetSdkVersion` 为 28。
- **CPU 架构**：电视端仅 `armeabi-v7a`（32 位）；手机 / 平板端同时包含 `armeabi-v7a` 与 `arm64-v8a`。
- **包名与共存**：两端包名同为 `com.novabox.app`，靠 `EDITION` 区分类型；同一台设备只能安装其中一端，不能并存，更新也走各自独立通道。
- **设备差异**：不同电视厂商对 32 位应用、未知来源安装、外置存储与后台保活策略不同；仓库不承诺所有机型与所有第三方配置 / 服务可用，修复与验证记录见 [CHANGELOG.md](CHANGELOG.md)。
- 兼容标准 JSON / XML 内容接口及已实现的脚本 / 网盘扩展形式。
- 磁力组件属于 Android 实验能力，要求 Android 8.0+；DRM 仅传递合法授权相关参数，不绕过授权。

更多使用与构建细节见 [docs/USER_GUIDE.md](docs/USER_GUIDE.md)、[docs/BUILD.md](docs/BUILD.md) 与 [docs/STATUS.md](docs/STATUS.md)。`docs/` 与 `CHANGELOG.md` 中保留了上游项目的历史多平台文档与记录，如与本仓库实际内容不一致，以本 README 与当前仓库目录为准。遇到问题可提交 [Issue](https://github.com/YangG93/novabox/issues)，请勿附带账号、Cookie、私有配置地址、二维码或无权分享的内容。

## 项目结构与开发

```text
android-tv/             独立原生 Android TV / 盒子工程（armeabi-v7a）、独立测试与依赖清单
android-mobile/         独立原生 Android 手机 / 平板工程（armeabi-v7a + arm64-v8a）、独立测试与依赖清单
shared/                 两端共享层（Java 公共代码、CatPaw 运行时、js-host / python-host 脚本宿主、一致性样本）
updates/                两端独立更新清单（android-tv-ota.json / android-mobile-ota.json）
scripts/                构建、依赖准备、公开内容检查、README 版本同步
docs/                   使用、构建、隐私、兼容性与历史版本记录
```

两端各自独立构建，互不同步：

```powershell
python -X utf8 scripts/build_android_tv.py      # 输出 dist/NovaBox-<version>-android-tv.apk 及 .sha256
python -X utf8 scripts/build_android_mobile.py  # 输出 dist/NovaBox-<version>-android-mobile.apk 及 .sha256
```

当前构建流程基于 Windows、Python 3、JDK 17 与 Android SDK Build Tools；依赖从各模块目录中的 JSON 清单固定版本下载并校验 SHA-256，不下载影视配置或内容。测试位于 `android-tv/tests/` 与 `android-mobile/tests/`（`run_*.py`），详见[构建说明](docs/BUILD.md)。

## 作者与第三方致谢

**NovaBox · Pilipala**  
GitHub：[@Pilipala9919](https://github.com/Pilipala9919)  
Copyright © 2026 Pilipala

感谢 AndroidX Media3、OkHttp、Okio、Gson、QuickJS 及其 Java 包装库、ZXing、jsoup、CryptoJS、JSONPath、libtorrent / jlibtorrent、Rime 与 Unicode 等项目。它们保留各自作者署名和许可，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。本项目的作者署名不替代第三方版权信息。

原创代码、文档和项目品牌素材按 [GNU GPL v3（GPL-3.0-only）](LICENSE) 发布，另有声明的文件除外。修改与分发时请遵守许可证并保留署名；第三方组件继续适用各自许可。详见 [NOTICE](NOTICE)。

## 捐赠支持

NovaBox 完全免费开源，不影响任何功能。感谢你的支持。

| 微信收款码 | 支付宝收款码 |
| --- | --- |
| <img src="docs/images/donate-wechat.jpg" width="260" alt="微信捐赠收款码"> | <img src="docs/images/donate-alipay.jpg" width="260" alt="支付宝捐赠收款码"> |

## 工具与内容声明

本产品只是工具，不含任何影视资源。仓库及发布包不包含影视片库、站点配置、订阅地址、直播频道资源、第三方内容插件载荷、账号凭据或会员权益。使用者需要自行合法获取配置与内容，并遵守相关服务条款和适用规则。

项目不承诺第三方内容的合法性、准确性、可用性或持续性，不提供绕过付费、访问控制或数字版权保护的功能。这里的说明用于明确产品边界，不意味着可以忽略版权或其他应承担的责任。请不要在本仓库提交资源分享、侵权内容或账号交易请求。

完整说明见 [DISCLAIMER.md](DISCLAIMER.md)，数据处理见[隐私说明](docs/PRIVACY.md)。
