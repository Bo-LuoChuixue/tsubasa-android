# Tsubasa 翼 · Android（手机 + 电视）

把 [tsubasa](https://github.com/AFK-in-RL/tsubasa)（312.25）的抗丢包 UDP 隧道/VPN 带到 Android 手机和 Android TV / 电视盒子上。协议内核完全是上游的 Go 代码（relay / link / FEC / 重排序 / 多路径 / obfs / QUIC look），本工程只做了三件事：

1. **Android 适配**：`VpnService` 建立 TUN 并把 fd 交给 Go 引擎（`tun.FromFD`），每个 socket 通过 `relay.Config.Control` 回调 `VpnService.protect()`，避免流量绕回隧道。
2. **手机 + 电视界面（1.0.1 起为液态玻璃风格）**：动态极光渐变背景 + 折射磨砂玻璃卡片（`GlassCard` 实时重绘卡片背后的极光并柔化，叠加白色磨砂与高光描边）+ 胶囊渐变按钮 + 自定义玻璃开关；深色主题、遥控器方向键焦点高亮、Leanback 启动入口与 TV 横幅；配置、日志、状态一屏可见。
3. **可更新**：应用内检查更新 → 下载 APK → SHA-256 校验 → 系统 `PackageInstaller` 安装；附带 GitHub Actions 工作流，每次打 tag 自动产出 APK + `update.json`。

> ⚠️ 上游 tsubasa 使用 **PolyForm Noncommercial 1.0.0** 许可证：允许个人、学习、研究等非商业用途的修改与分发；**任何商业用途需联系上游作者授权**。分发本应用时请随附上游 `LICENSE` 与 `NOTICE`（Required Notice: Copyright 2026 AFK-in-RL）。

---

## 功能

- 整机 VPN（`VpnService`）：全局或分流路由、自定义 DNS、可选 IPv6 内层地址（`10.9.0.2/24,fd09::2/64`）
- 协议选项对齐 `tsubasa-tun` 312.25 客户端：
  - FEC（代大小 / 残余丢包目标 / HARQ）、多路径 `paths`、重排序、自校准（含 PMTU）
  - 混淆 `obfs`（none / tls 前缀）、线路外观 `look=quic` + 伪装域名、会话轮换 `hop`
  - 多服务器故障转移、`also` 附加地址、保活间隔、实验性拥塞控制 `cc`
- `tsubasa://` 分享链接一键导入、订阅地址批量导入（解析上游 `subscribe` 包）
- 状态面板：延迟 / 带宽 / 残余丢包 / FEC 修复数 / 上下行流量 / 时长 / 后量子密钥是否协商
- 运行日志实时查看、一键复制
- 应用内更新：清单支持本项目 `update.json` 或 GitHub `releases/latest` API；支持自动检查（默认每 6 小时最多一次）
- 前台服务通知：显示状态并提供“断开”按钮；被系统或其它 VPN 顶掉（`onRevoke`）时自动清理

## 环境要求

- 服务端：Linux 上运行上游 `tsubasa-tun -mode server`（建议 `-fec -streams -multi -gateway`）。`-streams` 只对 yamabiko 生效，本客户端与 `tsubasa-tun -mode client` 一样走逐包模式，这是上游的既定行为。
- 客户端隧道地址与服务端 `-tun-addr` 同网段（例如服务端 `10.9.0.1/24`，客户端 `10.9.0.2/24`；多客户端时每台设备用不同地址，如 `10.9.0.3/24`，或让服务端用 `-peers` 分配并通过链接里的 `ip=` 导入）。
- Android 8.0（API 26）及以上；手机与 Android TV 通用。电视上可用遥控器完成全部操作（配置页的文本输入可用遥控器/外接键盘/手机输入法）。

## 使用

1. 安装 APK（`adb install app-release.apk`，或电视上用 U 盘 / 文件管理器安装）。
2. 打开应用 → **配置**：
   - 最快方式：把服务端 `tsubasa-tun -link host:port` 输出的 `tsubasa://...` 链接粘到“快速导入”，点 **导入链接**；或填订阅地址点 **导入订阅**。
   - 手动填写：服务器 `host:port`、密码（与服务端 `TSUBASA_PASSWORD` 相同）、隧道内地址。
   - 其余选项保持默认即可（默认开启 FEC、4 条路径、自校准）。
3. 回到主页点 **连接**，首次会弹出系统 VPN 授权，确定即可。
4. 状态变为 **已连接** 后即可上网；下拉通知栏可看状态或断开。

### 关于传输方式

Android 非 root 环境无法创建原始套接字，因此 `-transport` 固定为 `udp`；`faketcp` / `faketcp-auto` / `look=tls` 的链接会被按 UDP 导入并给出提示。`-streams` 加速仅上游 yamabiko 客户端可用，本客户端与桌面 `tsubasa-tun` 客户端同为逐包模式。

## 更新机制

应用内更新流程：

```
检查清单 (update.json 或 GitHub releases/latest)
   → 比较 versionCode（1.2.3 → 10203，与应用 versionCode 同一规则）
   → 下载 APK 到 cacheDir
   → 校验 SHA-256（清单提供时）
   → PackageInstaller 会话安装（首次需在系统设置允许“安装未知应用”）
```

- 默认更新源：`https://github.com/Bo-LuoChuixue/tsubasa-android/releases/latest/download/update.json`（可在 配置 → 软件更新 修改）。
- `update.json` 格式：

```json
{
  "versionCode": 10001,
  "versionName": "1.0.1",
  "url": "https://github.com/<owner>/<repo>/releases/download/v1.0.1/tsubasa-android-1.0.1.apk",
  "sha256": "<apk 的 sha256>",
  "size": 12345678,
  "notes": "更新说明",
  "engine": "312.25"
}
```

- 也直接支持 GitHub `releases/latest` API 返回：取 `tag_name` 作为版本、第一个 `.apk` 资产作为下载地址、`digest` 字段作为 SHA-256。
- **签名一致性**：所有版本必须用同一签名。工程内置了演示用 release 密钥 `keystore/tsubasa-release.jks.b64`（base64 文本，构建时自动解码到 `build/tsubasa-release.jks`；store/key 密码 `tsubasa2026`，别名 `tsubasa`），本地与 CI 默认使用它，保证“装得上、盖得住”。正式分发请替换成自己的密钥，并在 CI 里用 Secrets（`TSUBASA_STORE_PASSWORD` / `TSUBASA_KEY_ALIAS` / `TSUBASA_KEY_PASSWORD`）注入，同时保持 `versionCode` 单调递增。
- 发版：`git tag v1.0.1 && git push origin v1.0.1`，工作流会自动编译引擎 AAR、打 release APK、生成 `update.json` 并发布 Release。

## 目录结构

```
tsubasa-android/
├── app/                          Android 应用（Kotlin，无第三方依赖，仅 framework API）
│   ├── libs/tsubasa.aar          gomobile 生成的引擎绑定（构建产物，不入库）
│   └── src/main/java/com/tsubasa/mobile/
│       ├── MainActivity.kt       状态面板（脉冲状态点 + 2×2 指标网格）+ 连接控制 + 自动检查更新
│       ├── ConfigActivity.kt     配置表单（分组玻璃卡片）+ 链接/订阅导入
│       ├── TsubasaVpnService.kt  VpnService + 前台通知 + 引擎生命周期
│       ├── LogsActivity.kt       引擎日志
│       ├── UpdateManager.kt      清单解析 / 下载 / SHA-256 / PackageInstaller
│       ├── UpdateActivity.kt     更新界面
│       ├── Config.kt             配置模型与持久化
│       └── widget/
│           ├── AuroraBackgroundView.kt  动态极光背景（5 个漂移色场）
│           ├── GlassCard.kt             液态玻璃容器（折射背景 + 磨砂 + 高光边）
│           └── PulseDotView.kt          状态脉冲点
├── engine/                       Go 侧补丁（复制进上游源码树）
│   ├── tun_fd_linux.go           tun.FromFD：包装 VpnService 传入的 fd
│   └── engine.go                 mobile 包：Start/Stop/Status/Logs/ParseLink/FetchSubscription
├── scripts/
│   ├── apply-engine.sh           把 engine/ 补丁应用到 tsubasa v312.25 源码
│   └── build-engine.sh           用 gomobile 编译 app/libs/tsubasa.aar
├── keystore/tsubasa-release.jks.b64  演示用签名密钥（base64 文本，请替换）
└── .github/workflows/android.yml 自动构建 + 发布 + update.json
```

## 本地构建

需要：Go 1.27.5+、JDK 17、Android SDK（platform 34、build-tools 34.0.0）、NDK 26.3.11579264、Gradle 8.7。

```bash
# 1. 取上游 312.25 源码
git clone --depth 1 --branch v312.25 https://github.com/AFK-in-RL/tsubasa.git tsubasa-src

# 2. 应用 Android 补丁
./scripts/apply-engine.sh tsubasa-src

# 3. 安装 gomobile 并生成 AAR（新版 gomobile 要求 x/mobile 在模块依赖图里）
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/26.3.11579264
go install golang.org/x/mobile/cmd/gomobile@latest
go install golang.org/x/mobile/cmd/gobind@latest
gomobile init
(cd tsubasa-src && go get golang.org/x/mobile@latest && gomobile bind -target android/arm64,android/arm -androidapi 26 \
   -javapkg com.tsubasa \
   -ldflags "-X github.com/AFK-in-RL/tsubasa/version.Version=312.25" \
   -o ../app/libs/tsubasa.aar ./mobile)

# 4. 打包
gradle --no-daemon assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

也可以直接 `./scripts/build-engine.sh tsubasa-src` 一步完成第 3 步。

## 已知限制

- 仅 UDP 传输；不支持 fake-TCP（需要 root/原始套接字）。
- 不提供 `yamabiko` 的 TCP streams 加速与分应用代理；内层 TCP 走隧道逐包传输（由 FEC 保护）。
- IPv6：默认只配置 IPv4 隧道地址；如需 IPv6，请在隧道内地址追加 `,fd09::2/64` 且服务端也启用 IPv6。
- 更新安装需要用户允许“安装未知应用”；Android TV 上部分系统对 PackageInstaller 的确认弹窗需要遥控器确认。
- 未做开机自启、分应用路由（`VpnService.Builder` 的 per-app 规则）、快捷设置磁贴。

## 上游与许可

- tsubasa：https://github.com/AFK-in-RL/tsubasa （PolyForm Noncommercial 1.0.0，Required Notice: Copyright 2026 AFK-in-RL）
- 本工程对上游的修改（`engine/` 下两个文件）同样按 PolyForm Noncommercial 1.0.0 提供；商业使用请联系上游作者。
