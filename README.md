# 米家直连 · MijiaDirectCOUI

面向 ColorOS 17 的 LSPosed 模块。将米家设备接入设备空间、控制中心和小布语音助手，在系统界面查看设备状态、切换开关、调节参数和执行手动场景。

**版本 1.0.0** · Android 13 及以上 · libxposed API 101+ · COUI 2.3.0

## 可以做什么

| 入口 | 功能 |
| --- | --- |
| 设备空间 | 点卡片查看设备详情，点电源按钮切换状态。功能开关支持整行点击 |
| 控制中心 | 配置设备和场景磁贴，打开快捷面板，按家庭、房间或常用设备筛选 |
| 小布语音助手 | 按名称和房间匹配设备，查询状态，调节亮度、温度、湿度或挡位 |
| 米家直连应用 | 授权与同步、选择显示的家庭、配置多键开关、管理自动化和安全锁 |

控制面板根据 MIoT 规格生成。以支持恒湿的加湿器为例，面板可以分别显示当前湿度、目标湿度、运行模式、风档和指示灯。温湿度传感器则以读数和趋势图为主。实际可用项目取决于设备型号、固件、在线状态和账号权限。

## 安装与启用

1. 在已配置 LSPosed 的设备上安装从本仓库构建的 APK。
2. 在 LSPosed 中启用「米家直连」，根据需要勾选下表中的作用域。不同系统版本可能只安装了其中一部分应用。
3. 重启手机，让系统界面和其他目标进程重新加载模块。
4. 打开「米家直连」，检查模块激活状态。选择与米家账号对应的服务器节点，完成小米账号授权并同步设备。
5. 选择希望显示的家庭。打开设备空间，先核对设备名称和读数，再尝试控制。需要快捷入口时，在控制中心编辑磁贴。

| 功能 | 作用域包名 |
| --- | --- |
| 控制中心与系统界面 | `com.android.systemui` |
| 设备空间 | `com.heytap.mydevices` |
| 小布语音助手 | `com.heytap.speechassist`、`com.coloros.speechassist`、`com.oplus.ovoicemanager` |
| 米家应用联动 | `com.xiaomi.smarthome` |

作用域以 [scope.list](app/src/main/resources/META-INF/xposed/scope.list) 为准。Android 13 是最低安装版本。设备空间和小布的集成依赖 ColorOS 对应的系统组件，其他 ROM 或不同版本的宿主应用可能无法使用部分功能。

## 语音示例

- “小布，打开客厅台灯”
- “把加湿器调到二档”
- “把加湿器湿度设为百分之五十五”
- “关闭加湿器指示灯”

同名设备建议带上房间名。相对调节需要先取得当前值。遇到设备匹配不明确或安全锁拦截时，请在面板中核对目标设备。

## 从源码构建

准备 JDK 21、Android SDK Platform 37 和 Build Tools 37.0.0。设置 `JAVA_HOME` 与 `ANDROID_HOME`，或在本地 `local.properties` 中配置 `sdk.dir`。首次构建需要下载 Gradle 和 Maven 依赖。

**Windows PowerShell**

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

**Linux / macOS**

```sh
./gradlew testDebugUnitTest assembleDebug
```

调试安装包生成于 `app/build/outputs/apk/debug/app-debug.apk`。测试报告位于 `app/build/reports/tests/testDebugUnitTest/index.html`。可以额外运行 `./gradlew lintDebug` 进行静态检查。

### 分架构发布

运行 `./gradlew -PsplitAbi=true assembleRelease`，在 `app/build/outputs/apk/release/` 生成四个独立 APK。Windows 可运行 `.\build-release.ps1` 同时检查架构、模块入口和 5 MB 体积上限。

默认压缩 DEX，优先减少下载体积。使用 `-PdirectDex=true` 或 `.\build-release.ps1 -DirectDex` 可改为直接映射 DEX，减少部分系统的安装占用。脚本分别将校验后的安装包保存到 `build/distributions/compact` 和 `build/distributions/direct`。

在「设置 → 外观与主题 → 语言」选择跟随系统、简体中文、繁體中文或 English。设备和房间名称沿用米家原始名称。

用 `adb shell getprop ro.product.cpu.abi` 查看设备架构，安装对应的一个 APK 即可。常见的 64 位 ARM 手机选择 `arm64-v8a`，其他可选架构为 `armeabi-v7a`、`x86_64` 和 `x86`。Release 启用了 R8、资源裁剪及 DEX 压缩。保留本次构建的 `app/build/outputs/mapping/release/mapping.txt`，便于还原混淆后的崩溃堆栈。

工程沿用本地调试签名配置，包括 release 构建。仓库不含签名私钥。覆盖安装需要使用与原安装包相同的签名，正式分发前请自行配置独立签名。

## 常见问题

**设备空间没有显示米家设备**

检查模块是否激活、设备空间是否在作用域内、米家账号所在区域是否正确，以及当前家庭是否被过滤。修改作用域后需要重新启动对应进程。

**如何使用融合控制卡片**

在「控制中心 → 交互模式」选择「融合控制卡片」。首次安装或升级模块后重启系统界面，解锁手机，竖屏下拉分离式控制中心。卡片位于大磁贴区与小磁贴区之间，随小磁贴重新分页，不占用大磁贴格子。旧版用户可以在编辑界面移除原来的「米家直连」快捷磁贴。

- 「自动行数」把「全部设备」计为最后一项。1–3 台设备显示一行，4 台及以上显示两行，无设备时隐藏。收藏设备优先。
- 「单行图标」每页四项。「双行图标」在 1–3 台设备时显示名称和状态，设备更多时每页八项。超出容量时在卡片内左右滑动翻页，点省略号打开完整面板。
- 点设备名称查看详情。可开关设备的图标用于切换电源，长按图标查看详情。锁屏及编辑时隐藏卡片。
- 适配 ColorOS 17 分离式控制中心。其他系统可能缺少所需布局或凝光组件，可使用「仅悬浮面板」。

**在米家删除设备后，设备空间仍显示旧卡片**

打开设备空间时先显示缓存，再后台同步家庭、房间和设备。自动同步成功后 60 秒内复用结果，失败后 10 秒可重试。需要立即更新时，点击「米家直连」首页刷新按钮，或在设备详情中选择「刷新设备状态」。

设备归属包含自有家庭和共享家庭。离线不会触发移除。仍有归属但缺少详情时保留旧卡片并标为离线。只有两次家庭和房间清单一致且设备已无归属时，才从本地列表移除。同步失败或清单不完整时沿用上次结果。此过程不会在米家中删除设备。

**开关显示“未同步”或调节后没有立即更新**

模块会读取实际属性确认写入。设备响应慢或网络暂时不可用时，先刷新状态。局域网直连依赖设备支持和网络可达性，需要时可以关闭局域网直连进行对照。

**菜单没有模糊效果**

检查应用的材质模糊设置。应用内使用 [COUI](https://suqi8.github.io/coui/zh_CN/components/) 的原生下拉组件和底部弹窗。设备空间使用宿主提供的 COUI 控件。系统渲染能力、宿主版本和材质设置都会影响效果。

## 源码导航

- [core](app/src/main/java/com/mijiadirect/coui/core) 包含 OAuth 授权、云端与局域网通信、MIoT 规格及本地存储。
- [xposed](app/src/main/java/com/mijiadirect/coui/xposed) 包含模块入口和各宿主应用的适配。
- [ipc](app/src/main/java/com/mijiadirect/coui/ipc) 负责模块与宿主进程之间的通信。
- [ui](app/src/main/java/com/mijiadirect/coui/ui) 包含设备、控制中心、设置和悬浮面板。
- [单元测试](app/src/test/java/com/mijiadirect/coui) 覆盖设备控制、语音解析、安全锁、局域网协议及备份等逻辑。

## 隐私与反馈

模块需要访问米家授权信息和设备数据。提交问题时可提供系统版本、LSPosed 版本、宿主应用版本、设备型号和复现步骤。请先移除授权回调地址、令牌、设备 ID、家庭名称、局域网地址和其他个人信息。

本项目为第三方社区项目，与小米、OPPO 及其关联公司无隶属关系。
