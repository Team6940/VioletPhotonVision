# Violet 视觉链路：PhotonVision 原样用 + 自有 pose 进程

本文是我们这支队伍（Team 6940）的落地路线。**已定：不 fork PhotonVision。** PhotonVision 原样使用，负责 AprilTag 相机与平台能力（UI / 相机匹配 / 调光 / 标定）；pose 检测由我们自己的进程直接开相机完成，再做融合与发布。

结论均来自对 `D:\frc\photonvision`（HEAD `ceffd62f`）的源码阅读。**未编译、未在板上运行。**

> 修订记录：初版与第 2/3 版论证的是「fork PhotonVision 并加一条 `VioletPose` 管线」。该路线**已废弃**——它需要改 4 个注册点、跟随前端重构、并承担持续跟上游的成本，而收益（采集/标定/UI）在不 fork 的情况下同样能拿到。本版按新架构重写。

## 一、拓扑

```
板 A (OPi5 / 4G)                            板 B (OPi5 / 4G)
├─ PhotonVision（原样）                      ├─ PhotonVision（原样）
│   ├─ AprilTag 相机 → 现成 AprilTag 管线     │   └─ AprilTag 相机
│   └─ UI / 相机匹配 / 调光 / 标定            │
├─ pose 进程 ×2（各开一台相机）               ├─ pose 进程 ×2
└─ 融合 + 发布进程                            │
                 │                            │
                 └────────► 机器人 / 上层 ◄────┘
```

- **PhotonVision 不修改**，沿用上游制品。
- **pose 进程**：每台 pose 相机一个进程，自己打开设备、推理、解码。
- **融合进程**：订阅各路结果，做多视角融合，用既有 `TrackPublisher` 契约发布给车端。
- 共 4 路 pose + 若干 AprilTag，按角色分工，互不共享相机。

## 二、为什么不 fork（已定）

现场需要的四项能力恰好都是 PhotonVision 的存量资产：**现场 UI、相机自动匹配、相机标定、调光逻辑**。自己写要数月。

但 fork 的代价集中在「注册点是封闭集合」：`PipelineType` 枚举、`PipelineManager` 两处 switch、`DataSocketHandler` 的 `+3` 位置运算、前端两个编号不同的枚举。任何一项上游改动都要跟着改，且其中一处（`recreateUserPipeline` 是 switch **语句**）漏改会**静默失效**。

而这两项收益在**不 fork** 的前提下同样能拿到：

| 想从 PhotonVision 得到的 | 不 fork 时怎么拿 |
|---|---|
| UI / 相机匹配 / 调光 | 原样用它的 UI，管理 tag 相机与全部调光 |
| 相机标定 | 用它的标定流程做一次，把内参**导出**给 pose 进程 |
| 时间同步到机器人 | 直接读它已发布的 `offset_ns`（见 §四.2） |

结论：**fork 买到的东西，不 fork 也能拿到；fork 的维护成本则完全避免。**

## 三、PhotonVision 侧：原样使用

### 3.1 它负责什么

- AprilTag 相机：现成 AprilTag 管线，本来就是最合适的工具
- 平台能力：Web UI、相机自动匹配（`PVCameraInfo` / `matchedCameraInfo`）、曝光/增益/白平衡、标定工作流、OPi5 镜像与 systemd 运维

### 3.2 调光逻辑已经是增强过的

`GenericUSBCameraSettables` 的 V4L2 属性扫描、driver 真实 gain 量程、Advanced 栏列出驱动专属控件——这些是本仓库已完成的改动。它们让 PhotonVision 成为一个合格的「相机服务」。

### 3.3 标定内参的导出

pose 相机需要内参与畸变。做法是**一次性**用 PhotonVision 标定，然后导出：

- 标定结果在 PhotonVision 的 SQLite（`photon.sqlite`）里，按相机 `uniqueName` 存
- 也可用 UI/API 导出：`/api/settings/camera/getCalibration`、`/api/utils/getCalibrationJSON`
- pose 进程读一份 JSON 即可，**运行时不需要 PhotonVision 参与**

注意：PhotonVision **只存内参与畸变，没有 robot-to-camera 外参**。外参（`optical_to_robot`）仍由本仓库从 `rig.json` / capture 维护，与 pose 进程无关。

## 四、自有 pose 进程

### 4.1 采集与时间戳

每台 pose 相机一个独立进程，直接打开设备：

| 相机类型 | 采集方式 | 时间戳来源 |
|---|---|---|
| USB (UVC) | V4L2 mmap | `v4l2_buffer.timestamp`（`CLOCK_MONOTONIC`） |
| CSI | libcamera / GStreamer `libcamerasrc` | buffer PTS（映射到 monotonic） |

**必须复刻 PhotonVision 的「视觉得意」默认值**（`GenericUSBCameraSettables.setAllCamDefaults()`）：关自动曝光、关图像防抖、固定 60 Hz 工频、锁焦距、关场景预设。

> 不设这些，相机会在比赛中自己来回追曝光，而且这种故障很难现场定位。

**相机身份必须稳定**：用 `/dev/v4l/by-id/*` 或 udev 规则，不要用 `/dev/videoN`。否则重启后设备号对调会导致内外参错配，**且不会报错**。

### 4.2 时间戳换算：可能连实现都不用写

PhotonVision 已经在**发布**算好的偏移（`TimeSyncManager.java:49-55`）：

```
/photonvision/.timesync/<hostname>/offset_ns      int64
```

语义由 `NetworkTablesManager.java:360-366` 的 javadoc 明确：**加到这个进程的 `wpi::nt::Now()` 上得到机器人时基**。

同一块板上 Linux 的 `CLOCK_MONOTONIC` 是系统级共享的，两个进程看到同一基准。所以只要采集时间戳也取自 `CLOCK_MONOTONIC`：

```
robot_ns = capture_monotonic_ns + offset_ns
```

**前置假设必须验证**：`wpi::nt::Now()` 的基准是否就是 `CLOCK_MONOTONIC`。若不是，退回自己按同目录 `time-sync.md` 的协议实现一个客户端（UDP 5810 ping/pong，协议有文档，量不大）。

反过来，**绝不能**用「消息到达时刻」当采集时刻——那是含传输与解码延迟的到达时间。

### 4.3 推理架构选型（结论：Python + rknnlite，每相机一进程）

| 方案 | 吞吐 | 开发量 | 结论 |
|---|---|---|---|
| **Python + rknnlite，每相机一进程** | 够用（见下） | 最小 | **✅ 选它** |
| Python + rknnlite，单进程多线程 | 受 GIL 限制 | 最小 | ❌ 后处理持 GIL，两路会互拖 |
| 最小 JNI（C++ 只做 init/run/outputs） | 最高 | 中（交叉编译 + 制品） | 备用，见下 |
| 全 C++ 进程 | 最高 | 最大 | ❌ 融合是 Python，重复投入 |

**选 rknnlite 的理由**：它是 RK3588 NPU 的 Python 运行时，`inference()` 直接返回原始张量。重活（卷积）在 native 侧完成，Python 只承担：

- 每帧一次调用（2 路 × 60 Hz = 120 次/秒）
- 后处理：320×640 的 pose 头约 77 通道 × 4200 anchor ≈ 32 万 float，numpy 上是**亚毫秒级**

**每相机一个进程而不是多线程**：绕开 GIL。rknnlite 的 native 推理期间 Python 可能释放 GIL，但 numpy 后处理会持有，两路并发时多线程会互相等待。多进程代价只是每次多一次张量跨进程传输——若进程内融合，则连这个都没有。

**备用路径**：如果实测吞吐不足，升级到最小 JNI（native 只做 `rknn_init / inputs_set / run / outputs_get`，DFL 解码与 NMS 留在 Python/numpy 或下沉到 C++）。**先测量再升级，不要预先写 C++。**

> 注意：**不再需要 `rknn_jni`**。它作为 maven 制品只回 `(rect, class_id, conf)`、拿不到关键点（`RknnObjectDetector.java:128-137`），且源码不在仓库无法扩展——这条限制在我们自建进程里完全不存在。

### 4.4 后处理

顺序固定：**DFL 解码 → 置信度过滤 → NMS → 反 letterbox**。

- 输入张量约定见本方案早先的 Java 参考实现（已删除，仅作思路）；numpy 版本要自己写，因为 rknnlite 返回的是**原始张量**，不是 ultralytics 的结果对象
- **反 letterbox 的精确公式可以直接参照 `violet-vision` 的 `perception/inference.py`**（`CompletePosePredictor.construct_result`，约 4 行）：那里写死了 PhotonVision 同款的取整约定 `round(... - 0.1)`，这正是亚像素误差最容易差一位的地方，不要自己重推
- **输出坐标一律是原始图像像素**，消费端不再做几何换算

> **不能直接复用的是推理调用本身。** `perception/inference.py` 依赖 `ultralytics` 的 `PosePredictor` 与 torch，而板上走 rknnlite 只有裸张量——所以 DFL 解码与关键点解码必须自己实现。能复用的只有上面那条反变换公式，以及类别/关键点约定。

### 4.5 模型与量化（INT8）

1. `rebuilt-2026-mixed-{90,120}.pt` → airockchip ultralytics fork（`--rknpu`）导出 ONNX
2. `rknn-toolkit2` 转 `.rknn`，固定输入 **1×3×320×640**（`rknn-toolkit2` 只能在 Linux 上跑）
3. **量化：全 INT8（w8a8）**，不做 hybrid、不保留 fp16 分支。`rknn.build(do_quantization=True)` 的默认 `quantized_dtype` 就是 `w8a8`，无需额外选项
4. 校准集用真实采集帧，**300–500 张**，必须覆盖实际场地的光照与距离分布
5. **闸门**：同一批 100 帧比对 RKNN-INT8 与 torch-fp32——框 IoU、关键点像素误差、四点可见性一致性。**这关不过，后续全部白做**

三个后端均强制量化（TFLite 在 `TFLiteObjectDetector.java:91-92`、RKNN 在 `RknnObjectDetector.java:81-82` 抛 `"Model must be quantized."`）。

> **INT8 是唯一选项，所以它同时是最大风险。** 框回归对量化不敏感，但**亚像素关键点是最敏感的**：4 个关键点的像素误差经三角化后会放大成 3D 位姿误差，而融合又依赖跨视角的对应关系。别按「框没问题就说明量化没问题」来判断，必须单独看关键点误差。
>
> 若 INT8 下关键点误差超阈，按此顺序处理，**不要**退回 hybrid：
> 1. 先换更好的校准集（最常见的原因，不是模型问题）
> 2. 提高输入分辨率（320×640 → 480×960），用算力换精度
> 3. 换更大的 backbone（n → s）
> 4. 最后才考虑放宽关键点精度要求，改用框 + 几何拟合求四点

> **输入尺寸不是限制。** 初版曾写「640×640 是 PhotonVision 的限制」，错误。我们自己的进程更不受此约束，320×640 直接可用。


## 五、多板协同

**原则：板间把事情解决完，只把最终结果推给机器人。** 两块板各跑 2 路 pose + PhotonVision，板间交换逐相机观测，融合在一块板上做，机器人只收到融合/跟踪后的结果。

### 5.0 谁订阅什么（为什么机器人负担为零）

NT4 是**订阅制**：客户端只收到自己订阅过的 topic，未订阅的不传输。这条性质让「只推结果给机器人」自然成立：

| 订阅方 | 订阅内容 | 收不到的内容 |
|---|---|---|
| 板 A（融合） | 板 A 本地 2 路 + **板 B 的 2 路** | — |
| 板 B | 不订阅 | 全部 pose 观测 |
| **机器人应用** | **只订阅融合结果**（沿用 `TrackPublisher` 既有契约） | 逐相机观测**根本不会发到机器人** |

所以机器人侧的 NT 流量和 CPU 开销与「4 路相机全在机器人上融合」相比可以忽略。

**车端因此不需要改代码**：融合结果沿用既有契约，之前「车端可改、可自发布 lib」的余量在这里用不上。

### 5.1 命名与发现

PhotonVision 已有一份相机注册表（`NetworkTablesManager.java:250-291`），以 MAC 为键：

```
/photonvision/coprocessors/<MAC>/hostname      string
/photonvision/coprocessors/<MAC>/cameraNames   string[]
```

但**它只登记 PhotonVision 管理的相机**（tag 相机）。pose 相机不在其中，所以**我们自己要发布一份对称的注册表**，例如：

```
/VioletVision/nodes/<boardId>/hostname        string
/VioletVision/nodes/<boardId>/poseCameras     string[]
```

融合进程靠它枚举所有相机，不需要硬编码。`boardId` 用 hostname（**必须全局唯一**）。

### 5.2 数据 topic

每条流独立命名，**必须带板标识**，否则两块板会撞名互相覆盖：

```
/VioletVision/pose/v1/<boardId>/<cameraId>    bytes
```

格式见 §5.5。

### 5.3 时间域

每块板各自读自己的 `offset_ns`（§4.2），发布时**已经换算到机器人域**。所以：

- 融合端可以**直接比较**跨板时间戳
- 融合端**绝对不能再加一次 offset** ——二次补偿是这类架构最常见的 bug

### 5.4 存活与陈旧

- 每路发布**心跳**：帧计数 + 最近采集时间戳
- 融合进程对每路设**陈旧门限**（例如 200 ms 无更新即视为该相机离线），只用新鲜数据融合
- 相机离线时融合降级（3 路、2 路继续），**不要整链路停摆**

### 5.5 帧格式

沿用仓库既有风格（`track_stream.py:11-13` 的 `struct.Struct` + 大端）：

```
header: "VVP1" | sequence u64 | capture_ts_ns u64
record: class_id u8 | conf f32 | box 4×f32 | kpt 4×(x, y, vis) 12×f32
```

**类别与关键点约定**（取自 `violet-vision` 的 `perception/dataset.py`）：

```
CLASSES     = ("robot_red", "robot_blue", "coral", "algae", "non_pickup")
KEYPOINTS   = 4
MISSING_POINT = (0, 0, 0)
```

- 模型一律输出 **4 个关键点**，所以定长 `12×f32` 是对的
- **缺失的关键点编码为 `(0, 0, 0)`**，即 `vis = 0`。消费端必须靠 `vis` 判断有效性，**不能靠坐标判零**——否则「像素 (0,0) 处的有效点」会被误判为缺失
- `coral` 在某些模型上只训练了 2 个端点（运行时 `coral_endpoints_trained=False`），另两个槽位就是 `(0,0,0)`
- `non_pickup` 是训练用的辅助类，融合前会被过滤掉，但**类别索引必须保留在协议里**，否则其余类别的索引会错位

`capture_ts_ns` 必须是**机器人时基**。topic 名带 `v1`，格式变更就换 `v2` 并行一段时间。

**不做 serde。** 消费方只有自家 Python 融合进程一个；为单一语言、单一消费者的对接点去动 `photon-serde/messages.yaml` 和生成器，会把维护面从「零」扩大到「跨语言协议」，不划算。若将来车端要直接消费，再上升也不迟。

### 5.6 NT 服务器归谁：**必须留给机器人**

一个自然的想法是「让融合所在板充当 NT 服务器，板间数据走回环，彻底不经过机器人」。**这条走不通**，原因是时间域：

- PhotonVision 在 **server 模式**下 `getOffset()` 直接返回 **0**（`TimeSyncManager.java:70-71`，注释写明「作为服务器时我们的时间就是网络时间」）
- 于是发布的 `capture_ts_ns` 是本板 `wpi::nt::Now()` 域，**不是机器人的域**
- 而车端契约要求 `capture_nt_us` 落在**机器人时钟域**，并用它算帧龄、按 150 ms 门限丢帧

服务器一换，整条时间契约就断了，而且是**静默错**——帧龄算出来是数亿纳秒的常数偏移，要么全丢要么全收。

**所以：机器人继续做 NT 服务器，两块板都是客户端。** 代价是板间数据多一跳：

```
板 B ──► 机器人 NT 服务器 ──► 板 A（融合）
              （仅转发）
```

这一跳在 LAN 内通常亚毫秒，且机器人侧只是 ntcore 的转发线程，**不占机器人应用算力**——机器人应用仍然只订阅融合结果（§5.0）。

### 5.7 单点故障

融合跑在板 A，板 A 挂了整条链路的融合就没了。可选项：

- **接受单点**，用「板 A 掉线时机器人告警」兜底（最简单）
- **双机热备**：两块板都跑融合进程，但只有板 A 发布；主备靠 NT 上的心跳选主，切换在百毫秒级
- **不放车端**：roboRIO 是双核 A53 @667MHz / 512MB，比 OPi5 弱一个数量级，把融合压上去与 §5.0 的初衷相悖

### 5.8 带宽预算

按 §5.5 的记录格式逐字节算：`class_id u8(1) + conf f32(4) + box 4×f32(16) + kpt 12×f32(48)` = **69 B/条**；header `"VVP1"(4) + sequence u64(8) + capture_ts_ns u64(8)` = **20 B**。相机与板标识放在 topic 名里，不占载荷。

单条消息 = `20 + N×69` B。板间 2 路 × 60 Hz：

| 每帧目标数 | 单帧 | 板间总带宽 |
|---|---|---|
| 5 | 365 B | 43 KB/s = **0.34 Mbps** |
| 10 | 710 B | 85 KB/s = **0.68 Mbps** |
| 20 | 1.4 KB | 168 KB/s = **1.34 Mbps** |

加上 NT4 的 topic 与 TCP 分帧开销（约 20–50 B/条、~30%），最坏约 **1.7 Mbps**，即百兆口的 **0.7%–1.7%**。小包在 LAN 上延迟为亚毫秒级。

**结论：pose 观测这条流完全不是瓶颈，差两到三个数量级。** 不需要批量化、不需要 fp16 打包、不需要压缩——69 B/条的格式保持原样即可。

真正占带宽的是别处，别搞错对象：

| 数据 | 量级 | 是否本方案引入 |
|---|---|---|
| pose 观测（板间） | ≤1.7 Mbps | ✅ 新增，可忽略 |
| 融合结果 → 机器人 | 更小 | ✅ 新增 |
| **MJPEG 预览流** | 每路 5–15 Mbps，4 路可达 **20–60 Mbps** | ❌ 既有，才是链路上的大头 |
| 帧 → NPU（板内） | 320×640×3B × 120/s ≈ **74 MB/s** | ❌ 走内存总线，不占网络 |

MJPEG 那条的注意点：司机站若通过 **WiFi** 同时看 4 路，会打满无线带宽。这与 pose 数据无关，是既有的预览流量；真出问题就调预览流的分辨率/帧率设置（本仓库 Phase C 新增的能力）。

## 六、待验证假设（按顺序，前面的不过不要做后面的）

| # | 假设 | 怎么验 | 不过怎么办 |
|---|---|---|---|
| 1 | **纯 INT8（w8a8）下关键点精度可接受** | **进行中：`violet_vision` 已在做 INT8 适配。** 收尾时须补一项——100 帧离线比对 RKNN-INT8 vs torch-fp32，且**单独看关键点像素误差**，不能只看框 IoU | 换校准集 → 提分辨率 → 换大 backbone（顺序见 §4.5），**不退回 hybrid** |
| 2 | `wpi::nt::Now()` 基准 == `CLOCK_MONOTONIC` | 同板两进程打点比对 | 自己实现 time-sync 客户端 |
| 3 | rknnlite 在 RK3588 上能撑 2 路 × 60 Hz | 板上压测 120 次/秒 | 降帧率到 30 Hz，或升级最小 JNI |
| 4 | 单板 CPU/内存有余量（4GB，含 PhotonVision + 2 pose 进程 + 融合） | 端到端跑，看 GC 与 RSS | 融合挪到另一台 |
| 5 | 跨板时钟残差足够小 | 两块板对同一事件打点比差 | 提高 ping 频率；**不要把 NT 服务器挪到板上**（§5.6） |

> **带宽不在上表里**——§5.8 已算出最坏 1.7 Mbps（百兆口 1.7%），不构成待验证项。别把它混进闸门。

## 七、风险

- **INT8 伤关键点**（推断，未实测）：框回归通常无感，但亚像素关键点最敏感，且误差经三角化会放大成 3D 位姿误差。**因为 INT8 是唯一选项，这是第一道也是最重要的一道闸门**（§六 #1）。
- **相机默认值**：不复刻「视觉得意」设置会导致曝光来回追，且难定位。**这是最容易漏、最难查的一条。**
- **相机身份**：用 `/dev/videoN` 会在重启后错配内外参且不报错。必须用 `by-id` 或 udev。
- **跨板时钟残差**：offset 是用 ping/pong 估的，有线网下通常亚毫秒；但网络不对称时会到数毫秒，60 Hz 下对快速运动有影响，需实测（§六 #5）。
- **板间数据绕经机器人**：为了保住时间契约，NT 服务器必须留给机器人（§5.6），板间数据因此多一跳。**这是有意的取舍**，换来的是车端零改动 + 时间域正确。
- **MJPEG 不是帧源**：MJPEG 不携带采集时间戳，只剩到达时刻，会系统性低估帧龄。这就是本方案让 pose 进程自己开相机的原因。
- **融合单点**：见 §5.7。
- **4GB 内存**：板 A 同时跑 PhotonVision + 2 个 pose 进程 + 融合进程 + 2 路 MJPEG，是最紧的一台，必须实测。

## 八、验证状态

**已核实**（读源码确认）：

- PhotonVision 发布相机注册表 `/photonvision/coprocessors/<MAC>/{hostname,cameraNames}`（`NetworkTablesManager.java:56-61, 250-291`）
- 时间偏移发布在 `/photonvision/.timesync/<hostname>/offset_ns`（`TimeSyncManager.java:49-55`），语义见 `NetworkTablesManager.java:360-366` javadoc
- **server 模式下 `getOffset()` 直接返回 0**（`TimeSyncManager.java:70-71`）——这是 §5.6「NT 服务器必须留给机器人」的依据
- 发布结果时已加过 offset（`NTDataPublisher.java:202-213`）；结果按相机昵称建子表（`:183`）
- `setAllCamDefaults()` 关自动曝光/防抖/锁焦距（`GenericUSBCameraSettables`）
- `rknn_jni` 为 maven 制品、`detect()` 只回 `(rect, class_id, conf)`、`RknnJNI.java` 不在仓库（`RknnObjectDetector.java:128-137`）
- letterbox 语义与反变换（`vision/objects/Letterbox.java`）
- 相机端口 `1181 + streamIndex*2`（`VisionModule.java:238-239`）
- 三个后端强制量化；RKNN 的 `rknn.build(do_quantization=True)` 默认即 **w8a8（INT8 权重 + INT8 激活）**（`TFLiteObjectDetector.java:91-92`、`RknnObjectDetector.java:81-82`、`docs/.../benchmarks/rknn-model-benchmarks.md:11`）

**推断**（未实测）：

- rknnlite 每相机一进程能撑 2 路 × 60 Hz
- **纯 INT8 下关键点精度可接受**（最大不确定性）——`violet_vision` 的 INT8 适配**进行中**，待其收尾时补关键点像素误差的独立比对
- 同板 `CLOCK_MONOTONIC` 与 `wpi::nt::Now()` 同基准
- 板间与板到机器人的带宽充裕（§5.8 已算，最坏 1.7 Mbps）

**未验证**：未编译、未量化、未在 RK3588 上跑过任何推理、未核对 OPi5 的 CSI 端口数与 MIPI 带宽。

## 九、废弃内容

初版的以下章节随「不 fork」一并作废，保留说明以免误用：

- 往 PhotonVision 注册 `VioletPose` 管线（`PipelineType` 枚举、`@Json.SubTypes`、`PipelineManager` 两处 switch、`DataSocketHandler` 的 `+3` 位置运算）
- 前端 6 处注册点与两个编号不同的枚举
- `extraConsumers` 注入缝（进程内机制，跨进程用不上）
- 「单趟双输出」（同帧同时跑 AprilTag 与 pose）——架构上不需要，多相机各跑各的即可
- 走 `photon-serde` 的跨语言协议
