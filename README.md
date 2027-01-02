<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/brand-horizontal-dark.png" />
    <source media="(prefers-color-scheme: light)" srcset="docs/images/brand-horizontal-light.png" />
    <img src="docs/images/brand-horizontal-light.png" width="520" alt="NovaBox — 极光星芒方框标志与品牌字标" />
  </picture>
  <h1>NovaBox</h1>
  <p>支持 Android 电视、手机、平板，HarmonyOS NEXT（手机 / 平板 / 智慧屏），Apple TV（tvOS）及 Windows / macOS / iOS 多端自适应的播放器。</p>
  <p>Android 手机：1.1.01 · Android 电视：1.1.01  · 各端独立更新</p>
  <p><a href="https://github.com/YangG93/novabox/releases"><strong>下载（GitHub Releases）</strong></a> · <a href="docs/USER_GUIDE.md">使用指南</a> · <a href="docs/BUILD.md">构建说明</a> · <a href="docs/PRIVACY.md">隐私说明</a> · <a href="https://github.com/YangG93/novabox">源码与版本记录</a></p>
  <p><strong>本软件完全免费，收费的都是二开冒充，请勿付费。</strong>安装包请从本仓库 <a href="https://github.com/YangG93/novabox/releases">Releases</a> 下载，并核对 SHA-256 校验值。</p>
</div>

> **本产品仅为播放与内容管理工具，不内置、不提供、不托管、不售卖任何影视资源，也不提供影视资源配置地址、账号或会员权益。内容及配置需由用户自行合法获取，并确保拥有相应访问和使用权。**

> **上游项目**：NovaBox 基于 [MarcoMovie](https://github.com/Pilipala9919/MarcoMovie)（作者 [Pilipala](https://github.com/Pilipala9919)）的开源源码二次开发，遵循 GPL-3.0-only 许可；上游项目的名称、版权与署名归原作者所有。


## 安装与开始使用

1. 在本仓库 [Releases](https://github.com/YangG93/novabox/releases) 下载对应系统的安装包，并核对公布的 SHA-256 校验值。
2. 根据设备选择独立安装包：
   - **Android 设备**：电视/盒子用 `-android-tv.apk`（ARM 32 位），手机/平板用 `-android-mobile.apk`（ARM 32/64 位）；旧 Android 4.0+ 设备选择独立 `-android-lite.apk`。
最低系统声明不代表已通过每台设备的实测；每次修复与验证范围见[版本记录](CHANGELOG.md)。
3. 打开应用导入配置：
   - **手机 / 平板 / 桌面端**：直接在首页欢迎卡片输入网址，或复制配置链接/JSON 后一键读取剪贴板导入，也可选择本地 JSON 文件，无需扫码。
   - **电视与智慧屏端（Android TV / Apple TV / 鸿蒙智慧屏）**：打开局域网配对二维码，用同一局域网的手机扫码粘贴自行合法获取的配置地址即可推送；也可手动输入或通过 WebDAV 同步导入。本项目不提供获取影视资源的方法或地址。
4. 原生 Android 标准版的扩展执行默认开启，可在设置中关闭；仅导入信任的配置。Apple TV 与 HarmonyOS NEXT 内置 QuickJS-NG 轻量脚本宿主与 CMS / 4K 网盘解析器，不等同于 Android JAR 虚拟机运行环境。
5. 在“设置”中调整解码、倍速、比例、WebDAV 同步和备份选项。需要网盘授权时，应由本人在服务提供方界面扫码完成登录。

发版说明模板见 [docs/RELEASE_NOTES_TEMPLATE.md](docs/RELEASE_NOTES_TEMPLATE.md)（首行固定放下载引导）。

同一应用签名的安装包一般可以覆盖升级；自行编译或自签会生成自己的开发签名，不能保证覆盖官方项目发布包。卸载会删除应用本地数据，请先妥善保存必要配置。详细操作见[使用指南](docs/USER_GUIDE.md)。

## 设备与兼容性说明

- **Android**：标准版最低 Android 6.0（API 23），Lite 版最低 Android 4.0（API 14）；当前主要实机验证环境为 Android 9、ARM 32 位电视。
- **Windows / macOS / iOS / iPadOS**：macOS 最低 14.0（Sonoma，Universal `arm64 + x86_64` 原生桌面端，不支持 macOS 13 及更早系统）；iOS / iPadOS 最低 15.0（Xcode 27.2 / iOS 27.2 SDK 编译下支持真系统级 `UITabBar` + `UIGlassContainerEffect` 液态玻璃宿主、二阶物理弹簧与 `AVPlayer` + `libmpv` 双引擎，iOS 15–18 / iOS 16.4 巨魔自动平滑回退）；Windows x64 内置免安装 Python 3.11.9 运行时、三档 MPV HDR 色调映射与蓝光 `.iso` 流式代理；Windows / macOS 可选热切换 MIT 许可 `Anime4K v4.0.1` 实时超分着色器。
- **Apple TV（tvOS）**：最低 tvOS 16.0（当前版本 `0.1.3`）；已通过干净检出脚本资源同步、Swift 自动化回归与 Xcode Release 云端构建验证，支持 `AVPlayer` 原生播放控件常驻选集、QuickJS-NG 脚本源、`marco-movie-sync` v2 与局域网扫码直绑 WebDAV、四盘扫码 + 有界流式 6 路并发 Range 代理及逐层返回焦点恢复，尚未宣称完成全型号物理 Apple TV 真机验收。
- **HarmonyOS NEXT（纯血鸿蒙）**：最低 API 12（HarmonyOS 5.0+），单 HAP 同时适配手机、平板/2in1 与鸿蒙智慧屏（大屏自动切换 10 英尺遥控焦点界面）；已通过 OpenHarmony Flutter 与 DevEco SDK 云端构建打包及自动化回归验证，尚未完成物理鸿蒙真机实测验收。
- 兼容标准 JSON/XML 内容接口及各端已实现的脚本/网盘扩展形式。没有承诺所有配置、网盘、直播列表、编码或第三方服务都可使用。
- 磁力组件属于 Android 实验能力，要求 Android 8.0+；已完成本地协议测试，尚不作为所有设备上的稳定视频播放能力宣传。
- DRM 仅传递合法授权相关参数，不绕过授权；尚未完成授权样本的端到端验收。

跨端差异和本轮修复状态见[兼容与验证边界](docs/COMPATIBILITY.md)。更多状态见[功能与验证范围](docs/STATUS.md)。遇到问题可提交 [Issue](https://github.com/YangG93/novabox/issues)，请勿附带账号、Cookie、私有配置地址、二维码或无权分享的内容。

```

当前构建流程基于 Windows、Python 3、JDK 17 与 Android SDK 工具。构建时从依赖发布方下载清单中固定版本的依赖并校验摘要。详见[构建说明](docs/BUILD.md)；不会下载影视配置或内容。


原创代码、文档和项目品牌素材按 [GNU GPL v3（GPL-3.0-only）](LICENSE) 发布，另有声明的文件除外。修改与分发时请遵守许可证并保留署名；第三方组件继续适用各自许可。详见 [NOTICE](NOTICE)。


NovaBox 完全免费开源，不影响任何功能。感谢你的支持。

## 工具与内容声明

本产品只是工具，不含任何影视资源。仓库及发布包不包含影视片库、站点配置、订阅地址、直播频道资源、第三方内容插件载荷、账号凭据或会员权益。使用者需要自行合法获取配置与内容，并遵守相关服务条款和适用规则。

项目不承诺第三方内容的合法性、准确性、可用性或持续性，不提供绕过付费、访问控制或数字版权保护的功能。这里的说明用于明确产品边界，不意味着可以忽略版权或其他应承担的责任。请不要在本仓库提交资源分享、侵权内容或账号交易请求。

完整说明见 [DISCLAIMER.md](DISCLAIMER.md)，数据处理见[隐私说明](docs/PRIVACY.md)。
