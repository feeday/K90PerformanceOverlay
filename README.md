# K90 性能悬浮监控

![K90](https://github.com/feeday/K90PerformanceOverlay/blob/main/ads.png)

面向 **Redmi K90 / 小米平板 8 Pro / HyperOS / Android 及其他兼容设备** 的轻量悬浮性能监控 APK。设备支持取决于系统节点访问权限。

当前版本 **7.2**（话筒原地收音和播报、系统识别错误处理、应用列表与分包导出改进）

项目核心目标：**普通权限、无需 Root、无需 Shizuku，也能稳定显示 K90 的系统性能、温度和实时网速。**

当前还集成：

- CPU 压力测试
- 局域网 FTP 文件传输
- FTP 后台常驻传输
- 悬浮窗内 FTP 快速开关
- 悬浮窗显示 FTP 地址 / 连接数 / 上传下载速率
- 可选红魔散热器遥测扩展
- Android 15 / 16 Edge-to-Edge 安全区适配

红魔散热器属于可选扩展。即使没有红魔散热器、没有连接红魔官方 App、没有运行任何桥接，K90 系统悬浮监控和 CPU 压力测试仍然可以独立使用。

---

## 语音助手

首页选择 **语音与 API 设置**。新安装默认用 OpenAI 兼容转写、OpenAI 对话与手机朗读。使用 OpenAI 官方服务时，只需填写 OpenAI API Key，点 **保存并开启**。使用兼容代理时先展开 **模型与代理地址**，输入服务商地址、模型名，再填写该服务的密钥。地址须使用 HTTPS，支持以 `/v1` 结尾的基础地址、完整的 `/chat/completions` 或 `/responses` 路径。只输入域名时自动添加 `/v1`。OpenAI API 有独立计费。请在自己设备上使用限额密钥，避免将个人密钥交给不可信的代理。

- 初次开启时，请在应用前台授权悬浮窗与麦克风。开启后悬浮话筒独立于性能监控，不需要允许后台弹出界面。等话筒显示后即可返回桌面或其他应用。安卓可能显示常驻通知和麦克风使用指示。
- 轻触一次，图标变红时说话。停顿后自动转写和提问，蓝圈表示等待，绿色声波表示播报。再点可提前结束收音、取消等待或打断播报。拖动定位，长按隐藏。所有操作都在原图标上完成。橙色感叹号表示失败，可在通知栏或重新打开语音设置查看原因。
- 已保存的系统识别选项继续生效。系统输入优先尝试可用的端侧引擎，启动不兼容时尝试系统默认服务。遇到错误 5 或假结果“语音识别失败”，不会将这类错误当作问题发给模型。可手动选择 **OpenAI 兼容转写** 或 **豆包极速识别**，跳过系统引擎。
- 选择云端输入后，本次录音以 16 kHz 单声道 WAV 发送。约 1.3 秒停顿自动结束，收音最多 45 秒，10 秒无语音会自动停止。未检测到人声不会上传。兼容转写需要服务提供 `/audio/transcriptions` 和相应模型。代理仅支持文字对话时，可使用独立语音地址和密钥。
- 回复方式可选系统朗读、豆包、兼容 `/audio/speech` 或 OpenAI Realtime。系统音色来自手机已安装引擎，可调语速、音调。云端可填写音色名称或 ID。Realtime 需要服务支持 WebSocket，语音模型可能调整措辞。可点 **保存并试听** 先试听合成语音，云服务可能按量收费。
- 豆包新版只填**豆包语音 API Key**，旧版填 **App ID** 和 **Access Token**。默认资源为 `seed-tts-2.0`，音色为 `zh_female_vv_uranus_bigtts`，可改为账号已授权的资源和音色。豆包语音与对话模型分别鉴权，极速识别和合成需分别开通。
- 兼容转写及语音接口默认跟随对话服务，可填写独立的语音地址和密钥。独立地址不会自动收到对话密钥。更换地址后需重填对应密钥。兼容性取决于服务商支持的端点和模型。
- 待机时没有持续录音或唤醒词。每次点按只启动一轮，播报后需再次点按才能追问。最近 4 轮只保留在内存中，息屏、隐藏话筒或更换配置会停止本轮并清除上下文。试听和文字测试都在设置页内完成。
- 系统识别和系统朗读可能由系统引擎联网处理。云端转写会发送本次录音，对话接口会收到提示词、问题和最近的对话上下文，云端播报仅接收待朗读的回复文字。语音配置通过 Android Keystore 加密保存在本机。不要在仓库、日志或截图中分享密钥。

## APK 导出备份

打开 **APK 导出备份** 可直接保存本应用，或按名称、包名筛选系统允许本应用查看的已安装应用。勾选要导出的应用后选择 **导出所选**，用系统选择器指定文件位置。导出时请保持页面打开。无需 Root 和全部文件权限。

- 仅在用户进入备份功能时读取系统允许查看的应用信息。安装包、已安装应用与桌面入口合并去重，应用清单不会发往任何语音接口。
- 列表很短时，先检查 **权限设置** 中的 **获取应用列表** 并刷新。也可用 **系统选应用** 或输入完整包名点 **查包名**，确认勾选项后再导出。部分系统没有提供应用选择器。
- HyperOS 可能拒绝未知来源应用的敏感权限。手选和包名查询同样受系统限制。无法读取的应用不会被当作已备份。仅为导出 APK 不必开启 Root。

| 选择 | 输出 |
| --- | --- |
| 单个普通应用 | 原始签名 APK，直接复制安装文件 |
| 单个分包应用 | APKS 压缩包，包含 base.apk 和当前设备的全部已安装分包 |
| 多个应用 | ZIP，每个包名及版本对应一个目录，保留其独立 APK 文件 |

分包须一起安装，可解压后用支持分包的安装器选择同一应用的全部 APK。当前设备的分包不一定适用于其他硬件或语言环境。导出不包含账号、应用数据、API 配置、录音或 OBB。系统可能限制部分应用的读取。GitHub Actions 各次构建可能使用不同的调试证书，安装冲突时请先备份重要数据。

## 主要功能

### K90 系统监控

- CPU 实时总占用率
- CPU 当前最高核心频率
- CPU / CPUSS 温度
- GPU / GPUSS 温度
- BAT 电池温度
- RAM 已用 / 总内存 / 占用率
- 实时下载速度
- 实时上传速度
- 默认约 1 秒刷新一次
- 半透明悬浮窗
- 悬浮框可拖动
- 长按悬浮框关闭
- 全部模式和展开的融合仪表可直接开关 FTP
- FTP 运行时显示地址、连接数和实时传输速率
- Android 16 前台服务
- 无需 Root
- 无需 Shizuku
- 无需连接任何外设

> 仅在融合仪表开启 Root 增强且获得有效前台图层时间戳时显示 FPS。屏幕刷新率和悬浮窗自身帧率都不参与计算。

---

## 三种悬浮显示模式

应用会记住上一次选择。原有挖孔校准、温度模式、全部模式和压力测试保留。

### 融合仪表

1. 在首页授权悬浮窗，选择 **融合仪表**，点 **开始悬浮监控**。默认使用普通权限，无需安装其他监控程序。
2. 可选 **Root 增强**。仅在融合仪表运行期间请求 `su`，与压力测试的选项相互独立。取消勾选或切走模式即停止增强采样。
3. 轻触仪表主体可收起为横向四环，再点展开。拖动可移动，横竖屏分别记住位置。长按约 0.65 秒后松开可关闭。可在首页选择 70%、80%、90%、100%、115% 或 130%，默认 90%，剩余空间不足时自动缩小。
4. 展开后可在底部开关 FTP，运行时显示地址、连接数和传输速率。检测到有效的红魔背夹数据时，在底部追加温度、转速和功率。

| 区域 | 读数说明 |
| --- | --- |
| 左侧四环 | CPU 总占用、GPU 负载、电池电量、内存占用。环下显示当前最高 CPU 频率、GPU 频率或温度、电池温度和已用内存。 |
| 温度与内存 | CPU、GPU、DDR 取名称匹配的可读温度最高值。RAM 显示已用和总量，SWP 为交换空间使用率。GMEM 取 KGSL 的 page_alloc 字节计数，按 MiB 显示，仅代表该计数器覆盖的分配。DDR 频率按 DMC 或 MCCC 节点报告的时钟换算为 MHz。 |
| 逐核 | 显示核心编号、当前 MHz、负载条和百分比。相邻调频策略组交替着色。共享调频策略的多个核心可能报告相同频率。逐核负载优先读 /proc/stat 差分，也支持 cpuidle 时间差分。 |
| 指令速率 | 仅在系统自带 simpleperf、内核已允许计数且返回有效结果时显示。按实际计数时长折算为百万条指令每秒。应用不调整内核权限。 |
| FPS | 读取前台应用候选 SurfaceView 或窗口图层的实际呈现时间戳，剔除重复、未呈现和过期的帧，按最近约 1 秒的间隔估算。系统可能不提供数据。多图层或分屏时可能与游戏引擎内部统计不同。 |
| 电池 | 显示电压、电池侧瞬时功率。电压乘以电流，按 Android 约定正值充电、负值放电。数值受厂商电流上报方式影响。 |
| 存储和网速 | UFS 或 I/O 为 sda 或 mmcblk0 整盘读写增量，识别到 UFS 驱动才标 UFS。NET 显示全机下载和上传。速度单位 B、K、M、G 按 1024 进位。 |

**权限状态**　`APP` 表示普通采样，`ROOT` 表示已确认 UID 0 且增强快照仍有效。申请期间普通监控继续运行。无 su、拒绝、超时或输出不完整时显示 `APP · 回退`，本次运行停止重试，取消勾选后重新勾选可重试。空缺、尚无差分基线或无访问权限的项目显示 `—`。测得的 0 保留。

普通读数每轮完成后间隔约一秒刷新。增强采样在独立线程执行固定的只读命令，完成后间隔约 1.5 秒，超过 3.5 秒的增强快照不再使用。首次授权最多等待 15 秒，后续批次最多等待 4.5 秒。熄屏暂停仪表采样。前台包名和图层名仅在本机选择图层时临时使用，不保存或上传。不会改频率、温控或系统权限。

### 温度模式

#### K90 挖孔布局

首次安装在 K90 上默认选择温度模式并开启“温度模式贴合挖孔”。升级会保留已选的显示模式。在主页选择“温度模式”，勾选“温度模式贴合挖孔”，再点“开始悬浮监控”。

沿用 6.7.1 的挖孔位置和微调方式。K90 上的圆环、胶囊和文字默认一起向镜头所在的屏幕边缘移动半个数字高度，横屏自动换向。点“温度模式贴合挖孔”旁的“微调”，每次可上移或下移 1 px，调整立即保存。“复位”恢复默认位置。

竖屏时，镜头左侧只显示 CPU 频率。加粗的等宽数字保留两位小数，旁边以小字标注 CPU 和 GHz。镜头右侧分为两排。

| 右侧 | 从左至右 | 示例 |
| --- | --- | --- |
| 上排温度 | C 处理器、G 图形处理器、B 电池 | C 42°　G 41°　B 37° |
| 下排网速 | ↓ 下载、↑ 上传 | ↓ 2.0M　↑ 38K |

下载和上传各占半行，数值在各自区域内居中。B、K、M、G 分别表示 B/s、KB/s、MB/s、GB/s，按 1024 进位。收到背夹温度时，上排末尾增加 R。四项温度同时显示时省略度数符号，单位仍为摄氏度。横屏时两组数据保留左右顺序，整体移到镜头靠屏幕中心的一侧。

旋转时胶囊跟随镜头换边，文字始终保持正向。拖出挖孔区域可恢复自由双行小窗，拖回镜头附近松手可重新贴合。长按松开可关闭监控。若状态栏接管触摸，可在主页取消勾选或停止监控。

Android 11 及以上优先使用系统给出的挖孔边界。仅在识别到 K90 且系统没有返回边界时，按屏幕短边和旋转方向估算位置。其他设备默认关闭贴合，不支持的挖孔布局自动使用自由小窗。系统可能限制第三方悬浮窗在状态栏的显示。

#### 自由双行布局

固定分组，最多两行。第一行 F（CPU频率 GHz）、C（CPU温度）、G（GPU温度），第二行 B（电池温度）、R（红魔背夹温度）、↓下载、↑上传（设备总网速）。
网速 B/K/M/G 为每秒字节数，按 1024 进位。示例：

```text
F:4.32G C:60 G:38
B:31 R:18 ↓1.2M ↑32K
```

没有背夹时：

```text
F:4.32G C:60 G:38
B:31 ↓1.2M ↑32K
```

缺失字段不占位，整行为空时隐藏。温度整数显示（支持负温），频率两位小数。
紧凑宽度、必要时自动缩小字体，保持最多两行。可拖动、长按关闭。全部模式不变。

### 全部模式

全部模式已经移除顶部 `K90 MONITOR` 标题，主体直接显示监控数据：

```text
CPU  10.6%  1.79GHz  40.1°C
GPU  33.0°C   BAT 33.3°C
RAM  7.1G / 14.8G  48.3%
NET ↓0B/s  ↑117B/s
```

如果检测到红魔实时数据，会自动追加：

```text
REDMAGIC
FAN 6520 RPM   CLAMP -3.0°C
PWR 37 W
```

FTP 未开启时底部控制区：

```text
FTP:关    长按关闭
```

FTP 开启后会额外显示：

```text
ftp://192.168.1.100:2121
连接 1  ↓12.4MB/s  ↑3.1MB/s
FTP:开    长按关闭
```

其中：

- `ftp://...`：当前 FTP 局域网地址
- `连接 N`：当前 FTP 控制连接数量
- `↓`：FTP 客户端从手机 **下载** 文件的实时速率
- `↑`：FTP 客户端向手机 **上传** 文件的实时速率
- 没有文件传输时速率回落到 `0B/s`
- FTP 速率只统计 FTP 文件数据，不使用系统总网速冒充
- 点击 `FTP:开 / 关` 可切换 FTP 服务
- 长按悬浮框仍然可以关闭悬浮监控
- FTP 状态约每秒刷新

---

## CPU 压力测试与精确诊断

- 30 秒 / 1 / 3 / 5 / 15 / 30 / 60 分钟；默认 3 分钟。
- 单线程 / 双线程 / 全部可用线程负载；线程由 Android 调度，**不绑定指定核心**。
- APP 目标 100ms 频率采样（实际速率在结果显示），独立慢采样约 1 秒；可选 Root 读取采用独立有超时的 su 只读批处理，间隔约 2.5 秒加执行耗时，不等于 100ms Root 采样。
- 自动发现 CPU 与 CPUFreq policy，逐核心显示在线状态、当前频率、驱动硬件最高、系统最高/最低、governor、读取方式及覆盖率。优先 APP 读取硬件报告的 cpuinfo_cur_freq，再读 scaling_cur_freq；可选 Root 补齐不可读数据。共享 policy 不是独立核心硬件测量。
- 频率仅按 Linux CPUFreq kHz 解析，不把当前频率冒充硬件上限。完整在线核心样本才计入全核均值；快慢样本分开统计，不把单个最高值冒充全核平均。
- 全部 thermal_zone 显示名称、路径编号、原始值、读数与访问方式。采用标准毫摄氏度换算；疑似非标准单位或越界值标记不可读，不猜测。CPU 热点为名称匹配的候选最高值，不保证为物理结温。
- 可选 su UID 0 检测：默认关闭，仅用户勾选时发起。权限拒绝/超时后不循环申请。不会写 sysfs、改 governor、解除温控或超频；没有 su 的设备仍可普通权限运行。
- 实际吞吐：固定数学循环迭代数及每秒迭代数；不是通用 CPU 跑分。近 60 个慢采样点显示峰值、均值、CPU 温度趋势。
- CSV 通过 Android 系统文件选择器导出，包含每核心慢采样频率、上下限、来源、温度原始值、热状态和吞吐。仅保留本次 Activity 最近一次结果，退出前请导出。
- 恢复旧版 CPU 阈值：CPU ≥105°C、电池 ≥45°C 或 Android thermal status ≥ SEVERE（API 29+）停止；CPU 与电池同时不可读，或 CPU 与系统热状态均不可读时停止。停止后仍可查看诊断；离开测试页面立即停止负载。系统保护始终保持原状。

6.5 界面：默认只显示实际时长、线程数、平均/最高/最低频率、完整样本、占用率、CPU与电池最高温度及吞吐；逐核快慢统计、趋势、频率上限和全部传感器分别折叠。首页版本号取已安装包的 versionName。压力算法及保护阈值保持不变。

6.1 修复：恢复 CPU 105°C 停止阈值与默认三分钟，保留电池 45°C 和 Android 严重热状态保护；同一 policy 的频率上限按每次采样共享，已知电压/电流/BCL 等非温度节点只显示原始值；核心详情和传感器默认折叠，结果明确标记结束快照。高温仍可能提前结束，不保证跑满设定时间。

### K90 与平板 8 Pro 比较方法

两台设备拔掉充电器、相近室温和起始温度、同一应用版本，先点击只读诊断，再分别运行 30 秒单线程与全线程测试。查看每核心上限、快采样峰值、完整样本比例、温度来源及实际吞吐。若系统最高低于驱动硬件最高，只证明此接口报告的当前上限较低；不证明永久锁频。若读不到核心或传感器，结论应为未知。测试前可关闭 FTP、悬浮窗及其他负载，以降低干扰。

---

## FTP 文件传输

内置 **局域网 FTP Server**，可以直接在手机和电脑之间传文件。

FTP 与性能监控服务相互独立，目前支持：

1. 在 APP 主界面启动 / 停止 FTP
2. 在“全部模式”或展开的“融合仪表”底部点击 `FTP:开 / 关`
3. FTP 启动后切换到其他 App 继续后台运行
4. 悬浮窗实时显示 FTP 地址、连接数和上传 / 下载速率

### 默认设置

```text
端口：2121
用户名：k90
密码：123456
```

端口、用户名和密码都可以在应用主界面修改。

悬浮窗启动 FTP 时，会使用主界面已经保存的端口、用户名和密码。

启动后会显示当前 FTP 地址，例如：

```text
ftp://192.168.1.100:2121
```

电脑和手机需要处于可以互相访问的同一局域网中。

### FTP 后台运行

FTP 已按后台传输场景进行保活：

- 使用 Android 前台服务
- `stopWithTask=false`
- 切换其他 App 不主动停止 FTP
- 使用 `PARTIAL_WAKE_LOCK` 保持传输期间 CPU 可运行
- 使用 Wi-Fi 高性能锁减少后台 Wi-Fi 休眠对局域网 socket 的影响
- FTP 服务与悬浮监控服务彼此独立

正常预期：

```text
在 K90 应用内启动 FTP
        ↓
切换到游戏 / 浏览器 / 桌面 / 其他 App
        ↓
FTP 服务继续监听 2121 端口
        ↓
电脑仍可继续连接和传输
```

### Android 12+ 后台启动限制

Android 12 及更高版本限制应用在已经处于后台时随意启动新的前台服务。

因此最稳定的使用流程是：

```text
先打开 K90 应用
        ↓
启动 FTP
        ↓
确认 FTP:开
        ↓
再切换到其他 App
```

如果 FTP 尚未启动，而应用已经完全进入后台，此时再从悬浮窗第一次启动 FTP，系统仍可能拒绝该前台服务启动。

当前悬浮开关已经增加异常保护：

```text
后台启动被系统拒绝 -> 显示提示，不允许整个应用 / 悬浮窗闪退
```

关闭 FTP 改为直接停止现有服务，不再通过“重新启动前台服务再发送停止命令”的方式处理。

### FTP 连接与速率统计

FTP 服务内部维护独立统计：

- 当前控制连接数量
- `RETR`：客户端下载字节数
- `STOR`：客户端上传字节数
- `APPE`：客户端追加上传字节数

悬浮窗约每秒读取累计字节差值计算速率。

例如：

```text
连接 2  ↓35.8MB/s  ↑0B/s
```

这里表示当前有 2 个 FTP 控制连接，并且客户端正在从手机读取文件。

### 支持功能

- 启动 FTP
- 停止 FTP
- 后台持续运行
- 悬浮窗快速开 / 关 FTP
- 显示当前 FTP 地址
- 显示当前连接数
- 显示 FTP 上传 / 下载实时速率
- 一键复制 FTP 地址
- 用户名 / 密码认证
- 文件上传
- 文件下载
- 文件夹浏览
- 新建目录
- 删除文件
- 删除空目录
- 文件 / 目录重命名
- `SIZE`
- `MDTM`
- `REST` 断点读取
- PASV 被动模式
- EPSV 扩展被动模式

可使用：

```text
FileZilla
WinSCP
Windows / Android FTP 客户端
其他标准 FTP 客户端
```

### FTP 共享目录

如果 Android 11+ 已授予“所有文件访问”权限：

```text
FTP 根目录 -> 手机内部存储根目录
```

如果没有授予“所有文件访问”权限：

```text
FTP 根目录 -> 本应用自己的 ftp 文件夹
```

也就是说，不授权全部存储时，FTP 仍然可以使用，只是访问范围会被限制在应用目录内。

### FTP 安全说明

FTP 本身是明文协议，用户名、密码和文件内容不会像 SFTP / HTTPS 那样加密。

建议：

- 只在可信局域网中使用
- 使用后及时停止 FTP
- 不要长期使用默认密码 `123456`
- 不建议直接把 FTP 端口暴露到公网

---

## Android 15 / 16 系统栏适配

项目 `targetSdk` 为 Android API 36。

Android 15 / 16 会更积极地启用 Edge-to-Edge，普通页面如果没有处理系统 Insets，容易出现：

- 顶部标题被状态栏 / 挖孔区域覆盖
- 底部按钮被手势导航条覆盖
- 横屏左右内容贴到系统导航区域

当前已经增加全局安全区处理：

- 状态栏 Insets
- 导航栏 Insets
- Display Cutout / 挖孔区域
- 横屏左右安全区域

并修复了一次安全区适配引起的运行时闪退。

之前的问题代码使用了系统资源 ID 作为 `View.setTag(int, Object)` 的 key，在部分 Android / HyperOS 设备上可能抛出 `IllegalArgumentException`。

当前实现已移除该危险标记逻辑，并增加异常保护：

```text
安全区适配失败 -> 不允许导致整个 Activity 闪退
```

### 系统状态栏文字说明

普通 APK 无法直接把自定义 CPU 温度 / 频率文字写进 Android `SystemUI` 的真正状态栏区域。

如果以后增加“状态栏模式”，实现方式会是顶部极细悬浮层模拟状态栏显示，而不是修改 SystemUI 本身。真正修改系统状态栏通常需要 Root / LSPosed / 系统级权限。

---

## 红魔散热器扩展

当前针对 **REDMAGIC Cooler 8 Pro / 红魔散热背夹 8 Pro** 做了遥测适配。

支持显示：

- 背夹温度
- 风扇转速 RPM
- 实时功耗 W

红魔数据采用**条件显示**：

- 没有实时 RPM 时，悬浮窗不显示无效红魔数据
- 检测到有效且未过期的 RPM 后，自动显示红魔数据
- 红魔数据中断或过期后，相关数据自动隐藏
- 红魔数据异常不会影响 K90 系统监控
- 温度模式下没有背夹温度时，`R` 整项隐藏

### 负温度支持

已确认支持负温度，例如：

```text
-1°C
-2°C
-3°C
```

红魔官方日志实测会出现：

```text
Jacket8ProViewModel onTemperature values=[-2]
Jacket8ProViewModel onTemperature values=[-3]
```

同时原始数据也能看到：

```text
[fe] -> -2°C
[fd] -> -3°C
```

桥接脚本直接读取：

```text
Jacket8ProViewModel onTemperature values=[...]
```

避免被其他中间状态温度字段覆盖成 `0°C`。

---

## 红魔数据工作方式

当前稳定使用方式仍然是由红魔官方 App 负责：

```text
BLE 连接
设备鉴权
散热器控制
官方数据解析
```

官方 App 连接散热器后会输出类似日志：

```text
Jacket8ProViewModel onTemperature values=[-3]
Jacket8ProViewModel onFanSpeed value=6520
Jacket8ProViewModel onFanPower value=37
```

桥接脚本将最新结果写入：

```text
/sdcard/Android/data/com.ppt.k90monitor/files/redmagic_metrics.txt
```

文件格式：

```text
TEMP=-3
RPM=6520
POWER=37
UPDATED=1787980000
```

APK 读取这个文件并显示实时遥测数据。

### 为什么普通 APK 不能直接读取红魔 App 日志

Android 16 下，普通第三方 APK 无权读取其他 App 的完整 logcat。

项目曾尝试 `READ_LOGS`，但当前 K90 / HyperOS 环境下无法通过普通 `pm grant` 为第三方 APK 获得该权限。

因此当前稳定方案为：

```text
K90 系统监控      -> 普通 APK 独立运行
红魔官方日志读取   -> 需要 shell/root 级桥接
```

这不会影响普通的 CPU / GPU 温度 / BAT / RAM / NET 监控，也不会影响 CPU 压力测试。

---

## 红魔桥接脚本

应用启动后会自动生成：

```text
/sdcard/Android/data/com.ppt.k90monitor/files/redmagic_bridge.sh
```

目前可通过 AYA shell 等具有 shell 权限的环境运行。

桥接带有单实例保护：

- 启动新版桥接前自动结束旧 `redmagic_bridge.sh`
- 清理旧 metrics / tmp 文件
- 使用 PID 文件避免多个桥接实例同时运行
- 避免多个旧脚本互相抢写 `TEMP=0`

PID 文件：

```text
/sdcard/Android/data/com.ppt.k90monitor/files/redmagic_bridge.pid
```

启动命令可以直接在 APP 中复制。

等价命令示例：

```sh
pkill -f '[r]edmagic_bridge.sh' 2>/dev/null || true; sleep 1; rm -f /sdcard/Android/data/com.ppt.k90monitor/files/redmagic_metrics.txt /sdcard/Android/data/com.ppt.k90monitor/files/redmagic_metrics.tmp /sdcard/Android/data/com.ppt.k90monitor/files/redmagic_bridge.pid; nohup sh /sdcard/Android/data/com.ppt.k90monitor/files/redmagic_bridge.sh >/sdcard/Android/data/com.ppt.k90monitor/files/redmagic_bridge.log 2>&1 &
```

如果怀疑数据不正确，可以直接检查：

```sh
cat /sdcard/Android/data/com.ppt.k90monitor/files/redmagic_metrics.txt
```

例如官方 App 显示 `-3°C` 时，应看到：

```text
TEMP=-3
RPM=6520
POWER=37
```

---

## K90 实机适配

当前主要针对以下设备环境开发与测试：

```text
Device: annibale
Model: 2510DRK44C
SoC: Qualcomm SM8750
Platform: sun
Android API: 36
HyperOS: Android 16
```

当前数据支持情况：

| 指标 | 状态 |
| --- | --- |
| CPU 占用率 | ✅ 可读取 |
| CPU 频率 | ✅ 可读取 |
| CPU / CPUSS 温度 | ✅ 可读取 |
| GPU / GPUSS 温度 | ✅ 可读取 |
| RAM | ✅ 可读取 |
| 电池温度 | ✅ 可读取 |
| 实时下载速度 | ✅ 可读取 |
| 实时上传速度 | ✅ 可读取 |
| CPU 压力测试 | ✅ 30 秒至 60 分钟 |
| FTP 局域网文件传输 | ✅ 可用 |
| FTP 后台运行 | ✅ 前台服务 + WakeLock + Wi-Fi Lock |
| FTP 当前连接数 | ✅ 可显示 |
| FTP 实时上传 / 下载速率 | ✅ 可显示 |
| 悬浮窗 FTP 开关 | ✅ 全部模式与展开的融合仪表可用 |
| GPU 占用率 | 融合仪表按节点权限读取，可选 Root 增强 |
| GPU 频率 | 融合仪表按节点权限读取，可选 Root 增强 |
| GPU 压力测试 | ❌ 已移除 |
| 前台图层 FPS | 融合仪表可选 Root 读取，需要有效图层帧时间 |
| 真正 SystemUI 状态栏自定义文字 | ❌ 普通 APK 无权限 |
| 红魔背夹温度 | ⚙️ 可选扩展 |
| 红魔风扇 RPM | ⚙️ 可选扩展 |
| 红魔功耗 | ⚙️ 可选扩展 |

---

## 系统数据读取方式

K90 系统数据主要通过 Android 公共 API 和普通应用可访问的系统节点读取：

- RAM：`ActivityManager.MemoryInfo`
- 电池温度：`ACTION_BATTERY_CHANGED`
- 网络流量：`TrafficStats.getTotalRxBytes()` / `getTotalTxBytes()`
- CPU 占用：多级回退
  - `/proc/stat`
  - CPU idle 累计时间差值
  - Android `top` 输出回退
- CPU 频率：`/sys/devices/system/cpu/cpu*/cpufreq/`
- CPU / GPU 温度：动态扫描 `/sys/class/thermal/thermal_zone*`

实时网速通过总收发字节增量计算：

```text
NET ↓26.8MB/s  ↑3.2MB/s
```

FTP 自身的速率统计独立于 `NET`：

```text
NET -> 手机系统总网络流量
FTP -> 仅 RETR / STOR / APPE 文件数据流量
```

---

## GPU 占用率与频率的可用条件

K90 上 Qualcomm KGSL 相关节点实际存在，例如：

```text
/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage
/sys/class/kgsl/kgsl-3d0/gpubusy
/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load
/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq
/sys/class/kgsl/kgsl-3d0/clock_mhz
/sys/class/kgsl/kgsl-3d0/gpuclk
```

但在当前 HyperOS / Android 16 环境下，普通第三方 APK 对这些节点通常表现为：

```text
EXISTS=true
READ=false
```

融合仪表先尝试普通读取，开启可选增强后才通过 su 补充受限的 GPU 节点。若驱动没有开放相应值，仪表保留可用的 GPU 温度并将缺项显示为 `—`。

---

## 使用方法

### 只使用 K90 系统监控

1. 安装 APK
2. 打开应用
3. 授予“显示在其他应用上层 / 悬浮窗”权限
4. 选择“温度模式”“全部模式”或“融合仪表”
5. 点击“开始悬浮监控”
6. 温度模式可以贴合挖孔，也可以拖动悬浮框调整位置
7. 长按悬浮框关闭

不需要：

```text
Root
Shizuku
READ_LOGS
蓝牙权限
红魔官方 App
红魔散热器
AYA
```

### 使用 CPU 压力测试

1. 打开主应用
2. 找到“CPU 压力测试”
3. 点击“进入 CPU 压力测试”
4. 选择 3 / 5 / 15 / 30 / 60 分钟
5. 点击“开始 CPU 压力测试”
6. 页面实时显示 CPU 占用、平均频率、CPU 温度、电池温度
7. 测试完成后查看平均 / 最高 / 最低频率及温度统计

### 使用 FTP

推荐方式：

1. 打开应用
2. 找到“FTP 文件传输”
3. 根据需要修改端口、用户名和密码
4. 如需访问整个内部存储，授予“所有文件访问”权限
5. 在 APP 仍处于前台时点击启动 FTP
6. 确认状态显示 `FTP:开`
7. 复制 FTP 地址
8. 此后可以切换到游戏、桌面或其他 App
9. 在电脑 FTP 客户端中输入地址并登录

悬浮窗会显示：

```text
ftp://192.168.1.100:2121
连接 1  ↓0B/s  ↑0B/s
FTP:开    长按关闭
```

如果已经后台且 FTP 尚未启动，首次从悬浮窗启动可能被 Android 12+ 的后台前台服务限制拦截；此时重新打开主应用启动即可。

默认示例：

```text
地址：ftp://192.168.1.100:2121
用户名：k90
密码：123456
```

### 使用红魔散热器扩展

1. 安装并打开最新版 APK 一次，让应用生成桥接脚本
2. 打开红魔官方 App
3. 让官方 App 正常连接散热器
4. 确认官方 App 能显示背夹温度 / RPM / 功耗
5. 在具有 shell 权限的环境中启动桥接命令
6. K90 悬浮窗检测到有效 RPM 后自动显示红魔数据

如果散热器断开或数据停止更新，红魔相关数据会自动隐藏，系统监控继续运行。

---

## HyperOS 后台建议

FTP 已加入前台服务、WakeLock 和 Wi-Fi Lock 保活，但 HyperOS 仍可能在激进省电策略下限制第三方后台服务。

如果锁屏或长时间后台后悬浮服务或 FTP 服务仍被系统回收，建议在系统应用管理中：

- 允许后台运行
- 关闭本应用省电限制
- 必要时允许自启动
- 不要手动“强行停止”应用

正常的“切换到其他 App / 返回桌面”不应该主动停止 FTP。

---

## GitHub Actions 一键构建 APK

仓库已经配置 `Build APK` workflow，不需要在电脑安装 Android Studio。

构建流程会：

- Checkout 最新 `main`
- 输出当前 commit / versionCode / versionName
- 安装 Android 16 SDK
- 运行布局、采样、备份、语音检测测试和模拟接口单元测试，再构建 debug APK
- 生成 APK SHA256
- 生成 `BUILD_INFO.txt`
- 上传 Artifact：`K90PerformanceOverlay-APK`

使用方法：

1. 打开仓库顶部 `Actions`
2. 选择 `Build APK`
3. 点击 `Run workflow`
4. 等待构建显示 `Success`
5. 打开对应构建记录
6. 在 `Artifacts` 下载 `K90PerformanceOverlay-APK`

Artifact 中包含：

```text
K90PerformanceOverlay-debug.apk
K90PerformanceOverlay-debug.apk.sha256
BUILD_INFO.txt
```

---

## 本地构建

推荐环境：

```text
JDK 17
Android SDK 36
Android Build Tools 36.0.0
Gradle 8.13
```

Android Studio：

```text
Build -> Build APK(s)
```

默认输出：

```text
app/build/outputs/apk/debug/app-debug.apk
```

用 JDK 17 在项目根目录运行挖孔布局和仪表回归测试。仪表测试模拟授权和采样，无需手机，也不会调用 su。

```sh
src=app/src/main/java/com/ppt/k90monitor
javac -encoding UTF-8 -d build/layout-test "$src/CutoutLayout.java" "$src/PanelCounters.java" "$src/PanelRoot.java" tests/CutoutLayoutTest.java tests/PanelTest.java
java -cp build/layout-test com.ppt.k90monitor.CutoutLayoutTest
java -cp build/layout-test com.ppt.k90monitor.PanelTest
java -cp build/layout-test com.ppt.k90monitor.PanelTest --script | sh -n
```

---

## 权限原则

K90 系统监控坚持尽量使用普通 Android 权限和公开可访问数据源。

基础系统监控和 CPU 压力测试不要求：

```text
Root
Shizuku
READ_LOGS
蓝牙权限
红魔官方 App
红魔散热器
```

FTP 后台保活使用：

```text
FOREGROUND_SERVICE
FOREGROUND_SERVICE_SPECIAL_USE
WAKE_LOCK
ACCESS_WIFI_STATE
INTERNET
```

其中 WakeLock / Wi-Fi 状态权限属于普通应用权限，不需要 Root。

FTP 如果只使用应用自己的 FTP 目录，不需要“所有文件访问”；只有需要通过 FTP 管理整个内部存储时才需要额外授权 `MANAGE_EXTERNAL_STORAGE`。

红魔遥测属于可选功能，只在存在有效桥接数据时显示。

---

## 最近更新

### 2026-09-05

- 压力测试改为 **CPU-only**
- 移除 GPU 压力测试
- 移除 CPU + GPU 双烤
- CPU 测试时长调整为 **3 / 5 / 15 / 30 / 60 分钟**
- 保留 CPU 平均 / 最高 / 最低频率统计
- 保留 CPU 平均占用、最高温度、电池最高温度统计
- **取消 CPU 频率曲线图**，结果页只保留关键数字
- 全部模式移除 `K90 MONITOR` 顶部标题
- 全部模式底部改为 `FTP:开/关    长按关闭`
- 悬浮窗可直接启动 / 停止 FTP
- FTP 开启后显示局域网地址
- FTP 开启后显示当前控制连接数
- FTP 开启后显示独立的上传 / 下载实时速率
- FTP 速率按 `RETR / STOR / APPE` 实际传输字节统计
- FTP 增加后台常驻支持
- FTP 服务设置 `stopWithTask=false`
- FTP 增加 `PARTIAL_WAKE_LOCK`
- FTP 增加 Wi-Fi 高性能锁
- 修正悬浮窗停止 FTP 的服务调用方式
- 增加 Android 12+ 后台前台服务启动异常保护，避免切换 FTP 导致应用闪退
- 温度模式继续保持纯单行显示
- 单 APP / 单桌面图标，压力测试从主界面进入
- 增加 Android 15 / 16 状态栏、导航栏、挖孔安全区适配
- 修复安全区 `View.setTag()` 使用系统资源 ID 导致的运行时闪退
- README 补充真正 SystemUI 状态栏无法由普通 APK 自定义文字的说明

---

## 安装安全提示

GitHub Actions 当前主要生成 **debug 签名 APK**，适合个人设备侧载、测试和开发验证。

如果未来正式发布，应使用独立 release keystore 签名，并安全保管签名材料。
