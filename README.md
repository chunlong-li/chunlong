# 春龙开源（chunlong）

> Android 多应用壳：一个 App 装下族谱、记工、知识库、游戏厅这些自建系统。
> 左侧悬浮箭头唤出菜单切换，地址填一次就记住。

**下载安装**：[更新网关](https://zupu-update.lijiacore.com:4440/chunlong/latest.json)（自签证书，浏览器会提示风险） ·
[GitHub Releases](https://github.com/chunlong-li/chunlong/releases) · 需要 Android 7.0+（minSdk 24）

**自己打包**：改个名字就行，不碰代码

```bash
gradle assembleRelease -PappLabel="我家的门户"            # 只换显示名
gradle assembleRelease -PappLabel="李家门户" -PappId=com.lijia.portal   # 连包名一起换
```

签名：仓库里**不带** keystore，自己生成一个即可（换包名后本来也得换签名）。

内网填 IP 直接连，映射到公网后在外面也能用；地址填一次就记住，下次打开直接回到上次用的那个。

> 和「族谱 App」是两个独立 App（包名不同、签名不同，可以同时装）。

## 图标

印章龙：深棕渐变底 + 金色圆角框 + 「龙」字。传统图标框贴边，自适应图标把框缩到圆形安全区内
（Android 8+ 会按系统形状裁切，不缩的话四角会被切掉）。

![图标](docs/screenshots/0-icon.png)

改配色/换字：编辑 `tools/make-icon.py` 后 `python3 tools/make-icon.py`。

## 长什么样

| 空白首页 | 菜单 | 添加应用 | 设置 |
|---|---|---|---|
| ![](docs/screenshots/1b-home-with-handle.png) | ![](docs/screenshots/2-menu-with-apps.png) | ![](docs/screenshots/3-add-app.png) | ![](docs/screenshots/4-settings.png) |

## 怎么用

1. 打开 App → **直接进上次用的那个应用**；第一次装（或还没加应用）才是空白页 + 自动弹出菜单；
2. 点「添加应用」→ 填服务器地址（账号/密码/记住密码）→ 点「登录并添加」；
   地址填完会自动识别是哪个系统（见下表）；
3. 菜单里点应用即切换；**按住行右侧的「≡」上下拖**可以自定义排序（顺序会记住）；
   **长按应用行**有四件事：
   重命名 / 修改地址与登录 / 刷新页面 / 删除。
   「修改地址与登录」打开的是和添加一样的窗口，地址、账号、密码都已填好，改完点「登录」即可；
   免登录的应用（游戏厅、通用网页）这里叫「修改应用」，只改地址、不用登录。
4. 左侧那个半透明箭头：点一下开菜单，按住上下拖可改位置（会记住）。

## 能认出来的系统

| 填的地址返回 | 判定 | 登录方式 |
|---|---|---|
| `/api/meta` 里 `contract=2.0` | 族谱 2.0 | `POST /api/auth/login` → 会话 Cookie |
| 首页标题含「族谱」 | 族谱 1.x | `POST /api/auth/login` → token 注入 localStorage |
| 首页标题含「记工」 | 记工 | `POST /api/login` → 会话 Cookie |
| 首页标题含「知识库」 | 家族知识库 | `POST /api/kb/login` → `kb_token` Cookie |
| 首页标题含「游戏厅」 | 游戏厅 | 不用登录，直接打开 |
| 都不匹配 | 通用网页应用 | 直接打开网页，在网页里自己登录 |

识别只影响「能不能免登录」，认错了也能照常打开。

## 编译

需要 JDK 17 + Android SDK 34 + Gradle 8.x（`JAVA_HOME` / `ANDROID_HOME` 指对即可）：

```bash
bash scripts/build.sh
```

产物在 `dist/chunlong-v<版本>-release.apk`（可用 `APP_OUT_DIR` 改目录）。
签名材料要自己放：`keystore/chunlong-release.jks` + `keystore/keystore.pass`（别名 `chunlong`），
没有会打出未签名包。

> ⚠️ 在**纯 ASCII 路径**下编译（脚本会自动复制到 `/tmp/chunlong-build`）：
> 中文路径会让 aapt / keytool 报「文件不存在」。

## 发布（更新网关）

```bash
bash scripts/build.sh                                  # 出 APK
bash scripts/publish-update.sh "这一版改了什么"          # 传到网关 + 写 latest.json
```

- 网关目录：`$CHUNLONG_GW_DIR`（脚本默认走我这台的路径，别人用要改）
- 公网清单：<https://zupu-update.lijiacore.com:4440/chunlong/latest.json>
- 直链示例：<https://zupu-update.lijiacore.com:4440/chunlong/chunlong-v1.0.0.apk>

App 里「设置 → 检查 App 更新」读的就是 `latest.json`，比对 `versionCode`。
`.apk` 在网关上是公开可直接下载的，把直链发给家里人就能装。

> 自己搭的话：把 `AppUpdate.MANIFEST` 改成你的地址，`publish-update.sh` 里 `CHUNLONG_GW_DIR`、
> `CHUNLONG_UPDATE_BASE` 用环境变量传，别把别人的网关地址带进来。

## 开源发布（GitHub）

仓库：<https://github.com/chunlong-li/chunlong>（MIT）。发正式版时：

1. 改 `versionCode` / `versionName`，`bash scripts/build.sh` 出包；
2. `bash scripts/publish-update.sh "更新说明"` 发到更新网关；
3. 用干净源码导出（不含 `keystore/`、`local.env`、`dist/`）后推到 GitHub，把 APK 作为 Release 资产：
   资产名 `chunlong-v<版本>-android.apk`。

> 仓库里**没有**签名材料和 CI：正式包在本机出，签名材料不进仓库。
> 别人 fork 后自己生成 keystore 即可（换包名本来也要换签名）。

## 测试

没有真机也能跑：Robolectric 在 JVM 里把每个 Activity 真 inflate 一遍，并用 native 渲染截图。

```bash
bash scripts/test.sh          # 跑冒烟测试 + 出 5 张界面截图到 docs/screenshots/
```

## 签名

`keystore/chunlong-release.jks`（别名 `chunlong`，密码在 `keystore/keystore.pass`）。
**换证书会导致已安装用户无法覆盖升级，切勿更换。**

## 版本

当前正式版 **`1.0.1`**（versionCode 12），测试版号形如 `1.0.0.1206.1`。
版本规则与族谱系统一致：只递增第三段；测试版前三位永远等于当前正式版号。
更新日志见 [CHANGELOG.md](CHANGELOG.md)。
当前 `versionCode 1`。

## 证书

自建服务（族谱网关 `:4440`、游戏厅 `:7777` 等）常用**自签名证书**。WebView 遇到不受信任的证书
默认「取消加载」→ 页面一片空白、还没有任何提示。所以：

- 默认**放行**自签名证书（设置里有开关，关掉就是严格校验）；
- OkHttp 的登录/探测也跟着走同一个开关，否则 https 的族谱/记工地址会「识别不出来 + 登不上」。

## 下载 / 上传 / 登录态

- **下载**：网页里的下载链接由 App 接管，文件存到 App 自己的目录（不需要存储权限）；
  面板里有「下载管理」，按**下载过的应用**分标签，可以打开、删除。
  支持**断点续传**：断网/退出后点「继续下载」，从本地已有大小用 HTTP Range 接着下；
  服务端不支持 Range（回 200 全量）时自动从头重下；失败自动重试 3 次。
  （`blob:` / `data:` 这类网页内生成的下载暂不支持。）
- **上传**：网页里的 `<input type="file">` 会打开系统文件选择器，支持多选、按 accept 过滤类型。
  上传走的是网页自己的表单 POST，**不支持断点续传**（续传需要服务端配合分片，壳层替不了）。
- **登录态**：页面出现可见的密码输入框就当作登录失效，用保存的账号密码**静默重登**并刷新页面；
  没保存密码才提示先去「修改地址与登录」。每 3 秒巡检一次，连续两次看到登录框才动手。

## 已知限制

- 桌面图标下的名字是打包时固定的 `@string/app_label`（现在「春龙开源」）；
  应用内显示名（菜单标题）可以在设置里随便改。想换图标名 → 改 `app/build.gradle.kts`
  里的 `resValue("string","app_label","…")` 重新打包。
- 左侧箭头常驻在网页上层，会盖住贴近左边缘的一小块（30dp × 84dp），可在设置里关掉。
- 同时最多保留 4 个 WebView（超了自动回收最久没用的那个），切换太快的老应用会重新加载。
- 放行自签名证书 = 不校验服务器身份，公网部署且在意安全的话请在设置里关掉。
- 在线更新指向 `https://zupu-update.lijiacore.com:4440/chunlong/latest.json`，
  没发布过更新包时点「检查更新」会提示失败。
- 只扫当前 /24 网段的常用端口（8080/8888/8090/8900/8910）。

## 目录

```
app/src/main/java/com/chunlong/app/
  MainActivity.kt       壳：空白页 / 悬浮箭头 / 切换面板 / 多 WebView
  EdgeHandleView.kt     左侧悬浮箭头（半透明 + 外发光，可拖动）
  AddAppActivity.kt     添加应用（地址/账号/密码/记住密码 + 自动识别）
  AppProbe.kt           地址 → 系统类型识别
  AppEntry.kt           应用模型 + 本地存储
  Net.kt                登录（token / Cookie）、局域网发现
  AppSettingsActivity.kt 设置（应用名、箭头开关、返回键、检查更新）
  DiscoveryActivity.kt  局域网扫描
  AppUpdate.kt          在线更新
scripts/build.sh        一键编译出 APK
scripts/test.sh         冒烟测试 + 界面截图
tools/make-icon.py      生成图标
docs/ui-preview/        早期方案图（箭头造型对比）
```
