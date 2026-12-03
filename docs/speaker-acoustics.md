# 实体音箱声学设计

实体音箱的输出由四层组成：直达与穿墙透射、地形与门洞绕射、早期反射（一次反射与墙角二次反射），以及房间晚期混响（含相邻门洞源厅尾音）。前三层保留到达耳位的方向；晚期混响由听者所在空间与材质决定，同房间内的多台音箱共用房间效果槽。玩家侧操作与命令速查见[游玩指南](play-guide.md#音响)。

## 直达声、传播延时、指向性与 80 Hz 分频

### 传播延时与座位时间对齐

- 游戏按 1 格 = 1 米、声速 343 m/s 建模。实体音箱在输出端先施加直达传播延时 `d / 343` 秒；若反射总路程为 `r`，则在直达输出之后再施加附加延时 `(r - d) / 343` 秒，总计 `r / 343` 秒。
- 影院座位校准支持「对齐到达时间」与「保留原延时」。对齐模式以该影厅本次测得的最远有效音箱为基准，为近箱保存 `(最远距离 - 本箱距离) / 343` 的微秒补偿，直达声与该箱的间接声一起推迟；受阻、静音或超出范围的音箱保留原值，旧存档缺省补偿为 0。
- 视频、歌词和多人播放继续共用主节目时钟；直接送到佩戴耳机的节目沿用原时间线。

### 箱体指向性

- 指向性按网罩法线与两枚轴销连线的方位计算：偏离正前方时，垂直方向的高频衰减高于相同角度的水平偏离；吊装旋转仍以两枚轴销连线保持较宽覆盖。
- 反射与绕射取离开音箱的第一段方向。低音炮保持全向发射。

### 80 Hz 影院分频（可选）

- 客户端命令 `/ncpbc acoustics crossover on|off` 切换本机影院分频，新装与旧配置默认关闭并随客户端设置保存。
- 每个播放源独立检查可听的实体主箱与低音炮：两者齐备时，在完成声床分配和对象混音后，对主箱节目做 80 Hz 四阶 Linkwitz–Riley 分频，高频送主箱，低频与同一来源的原生 LFE 一并送低音炮；5.1/7.1 独立 LFE 保持自身电平，单声道和立体声切换到重定向低音。
- 若该音源没有低音炮，或低音炮被静音、拆除、离开范围，主箱自动使用全频。每个物理输出仍独立套用各自的距离、座位电平和延时补偿。

## 早期反射与材质散射

### 镜像声源与真实碰撞面

以音箱中心为声源 `S`、当前听音相机位置为 `L`，对候选墙面做镜像求 `S'`，取 `L` 与 `S'` 的连线交点 `P` 作为反射点（`S → P → L`），声音从 `L → P` 方向到达：

1. **候选平面**：沿 `±X / ±Y / ±Z` 搜索，`S` 与 `L` 均须在反射面外侧，总路程上限 32 格，按法线和面坐标合并重复命中。
2. **外露碰撞面**：`P` 必须落在已加载方块的真实碰撞形状（`VoxelShape`）外露表面上，排除相邻满方块的内部接缝；门板、玻璃片、半砖和地毯按自身厚度与高度取面。
3. **分段透射**：分别校验 `S → P` 与 `P → L`，累计沿途低频透射与额外高频损耗；跳过声源所在音箱，并对 `P` 向空侧偏移微小容差。任一段经过未加载区块即放弃本轮结果。

### 墙角二次反射与每箱配额

- 每个水平方向取最强候选墙，对相互垂直的墙 A、B 连续两次镜像，由 `L` 反推 `P₂` 再求 `P₁`（`S → P₁ → P₂ → L`），排除共边重合点，并分别按 `P₁`、`P₂` 所在方块材质与三段透射校验。
- 每台音箱最多同时保留 **2 条侧墙、1 条地面、1 条顶面一次反射，以及 1 条墙角二次反射**。
- 单台音箱全部早期反射的低频增益之和上限为其未遮挡基础增益的 50%，超出时三个频段等比缩放。

### 材质与共享三频段滤波

材质参数分别定义低（`< 300 Hz`）、中（`300 Hz–1.5 kHz`）、高（`> 1.5 kHz`）三频段的总反射振幅与散射能量比例 `s`。每次接触的镜面振幅为 `总反射振幅 × √(1 - s)`，散射能量按 `s` 计入房间漫反射：

| 反射面 | 总反射振幅（低／中／高） | 散射能量比例（低／中／高） |
| --- | --- | --- |
| 石材及普通硬质方块 | 0.60／0.55／0.48 | 8%／13%／18% |
| 圆石、苔石、深板岩圆石 | 0.60／0.55／0.48 | 20%／42%／62% |
| 玻璃及玻璃片 | 0.55／0.52／0.42 | 2.5%／3.5%／6% |
| 木材及木门 | 0.44／0.35／0.25 | 8%／18%／30% |
| 羊毛及地毯 | 0.22／0.13／0.06 | 20%／38%／58% |

每台实体音箱在首次有声路读取时，从自己的单声道 PCM 历史按需计算 300 Hz 与 1.5 kHz 两份低通（48 kHz 下各约 128 KiB，24 箱全开约 6 MiB），与干声共用媒体采样编号。各条早期反射按自己的小数采样延时读取三段分量，绕射沿用 1.5 kHz 两段；路径突变时对新旧读点交叉淡化，媒体采样编号不连续时重置滤波。

## 地形、门洞与拐角绕射

- **触发范围**：音箱与耳位相距 ≤ 256 格、直达低频振幅降到 ≤ 60% 时启动搜索，折线额外路程上限 32 格；所有段落只读已加载区块。
- **搜索顺序**：
  1. **共享开口线索**：对相距 32 格以内的音箱，优先复用附近音箱已发现的开口棱（每世界最多缓存 12 组，每箱最多试 4 组）；线索仅作起点，每箱独立重验整条路径。
  2. **三截面搜索**：在遮挡上方与两侧拉出碰撞盒外缘折线，用于山坡、普通侧门与简单拐角。
  3. **局部棱边搜索**：常规搜索未命中时，从音箱与耳位互投射线，围绕首个命中碰撞面枚举邻域外露凸棱（竖墙水平 ±6、上下 ±2；水平面 ±6），偏移 0.004 格避开贴边误差；保留最多 32 个候选点，先检单棱再按路程检最多 48 对双棱（可穿过厚墙窗洞前后两棱）。
- **衰减与稳定**：按 250 Hz 与 4 kHz 的菲涅耳数 `N = 2fδ / 343` 与 `(直线长度 / 折线长度) / √(3 + 20N)` 估算屏障损耗，以最后一条可见棱的方向作为声像。两条有效路径竞争时，新路径需具备约 1.5 dB 以上低频振幅优势才换边；旧路径被封堵则立即撤下。
- **辅助音源兜底**：若辅助音源耗尽，绕射能量与主来向并入主音源输出（此时跟随主音源时钟，无独立到达时差）。

## 晚期混响与门洞源厅尾音

- **本地房间响应**：从耳位分批发射 32 个近似均匀方向，每条最多 6 次接触（每刻最多追踪 16 段），按 10 ms 时间格统计三频段衰减估算 RT60；发生第 3 次室内返回后将前两次散射计入尾音。所有客户端同空间音箱共用 OpenAL EFX 的第 1 路 `EAXReverb` 效果槽（设备不支持 EFX 时自动降级，不影响直达、绕射与早期反射）。
- **距离平衡**：晚期混响发送量以 8 格为参考乘以 `min(2, (8 + max(1.5, d)) / 16)`，使后排直达声减弱而房间尾音保持相近响度，并在播放范围边缘统一淡出。
- **相邻影厅门洞尾音**：在 32 格内从已核实的绕射路径选出一个主要开口，复查隔墙、空气路径与源侧屋顶。同一开口连通的音箱共用一份源厅采样（每刻额外最多 6 段，每刻最多复核 2 只音箱视线），通过 OpenAL EFX 第 2 路定向 `EAXReverb` 效果槽从门口送入；换门平滑移动声像，封门渐隐，未知区块中止当次验证。仅支持单路发送的设备保留本地混响与早期路径。两个效果槽独立于反射路径预算。

## 路径调度、自动预算与播放接入

### 移动复用与查询切片

- **移动复用**：耳位相对最近验证点移动 ≥ 0.25 格后，先沿上次全搜命中的平面重算镜像交点并重取碰撞面、材质与分段透射；滑入门洞或遇未知区块即撤下，移距 ≥ 4 格、缺线索、复查到期或附近方块/区块变动时重新全搜。
- **每刻预算**：直达声每箱最快 200 ms 采样一次、每刻最多 4 箱；反射每刻最多 2 片（全搜每片 ≤ 128 候选 / 4 段传播，移动复查 ≤ 11 段）；绕射每刻最多 3 箱、每箱 6 工作单元。

### 自动路径预算与负载监控

- 早期反射与绕射共用路径预算：手动档可设 8～96 路；自动档从 96 路起步，每约 1 秒汇总世界声学耗时、音箱更新耗时、前台帧间隔以及主输出欠载/辅助音源分配失败信号。
- 连续 2 个窗口受压即降档（`96 → 72 → 48 → 32 → 16 → 8`）：单窗口内至少 1/4 世界声学更新 ≥ 8 ms、音箱更新 ≥ 6 ms，或设备欠载均计为压力；慢帧门槛取 `max(40 ms, 1.75 × 限帧间隔)`，仅帧慢且试降后改善不足 10% 时暂不继续下调。
- 存在积压需求且连续 8 个窗口有余量时尝试升档；试升很快回退时等待窗口倍增（最长 64 窗口）。
- 方向接近的弱反射可合并共用同一个 OpenAL 辅助音源（保留各自的 PCM、延时与分频增益）。设备声源紧张时，辅助音源优先让位给新启动的主音源。

### 播放器接线与清理

- 取音点位于 `SpeakerAudioRelay.feedMono`，输入为已完成多声道/对象混音的单声道 PCM；主音源消费样本数驱动媒体采样编号，辅助输出欠载时丢弃过期反射而不拖慢主时钟。
- 音量变化采用约 50 ms 淡变；暂停或跳播撤下辅助声路；自然播完等待短路径与房间尾音排空；换世界、退出或最后一路关闭时释放效果槽并清空房间历史。

## 代码入口与验证

### 核心源码

| 模块 | 入口 |
| --- | --- |
| 直达声轮询与端点索引 | [`ClientAudioOutputRegistry.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/ClientAudioOutputRegistry.java)、[`WorldSpeakerAcoustics.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/WorldSpeakerAcoustics.java) |
| 反射搜索、调度与材质 | [`SpeakerReflectionSearch.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerReflectionSearch.java)、[`SpeakerReflectionScheduler.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerReflectionScheduler.java)、[`SpeakerSurfaceMaterial.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerSurfaceMaterial.java) |
| 地形与门洞绕射 | [`SpeakerDiffractionSearch.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerDiffractionSearch.java)、[`SpeakerDiffraction.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerDiffraction.java) |
| 房间与门洞混响 | [`ListenerRoomAcoustics.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/ListenerRoomAcoustics.java)、[`DoorwayRoomAcoustics.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/DoorwayRoomAcoustics.java)、[`SpeakerReverbBus.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerReverbBus.java) |
| PCM 历史、延时与负载监控 | [`SpeakerSampleHistory.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerSampleHistory.java)、[`SpeakerReflectionTap.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerReflectionTap.java)、[`ReflectionPerformanceMonitor.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/ReflectionPerformanceMonitor.java) |
| 输出继电器、分频与 OpenAL | [`SpeakerAudioRelay.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/bili/SpeakerAudioRelay.java)、[`SpeakerCrossover.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/bili/SpeakerCrossover.java)、[`SpeakerBedBalance.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/bili/SpeakerBedBalance.java)、[`OpenALSpatialAudio.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/OpenALSpatialAudio.java) |
| 座位校准与服务端保存 | [`SeatCalibration.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SeatCalibration.java)、[`SpeakerCalibrationService.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/server/SpeakerCalibrationService.java) |
| 射线调试渲染 | [`SpeakerRayDebug.java`](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerRayDebug.java) |

### 调试命令与回归测试

游戏内可用 `/ncpbc acoustics [on|off]`、`/ncpbc acoustics reflections [on|off|budget auto|<8-96>]`、`/ncpbc acoustics diffraction [on|off]`、`/ncpbc acoustics reverb [on|off]`、`/ncpbc acoustics crossover [on|off]`、`/ncpbc acoustics monitor` 及 `/ncpbc acoustics debug [on|off|freeze]` 分层对比与排查。

自动化回归覆盖几何搜索、材质与门洞混响、原生双声道回环、80 Hz 分频、负载自适配及座位校准：

```sh
bash gradlew test --tests '*ReflectionPerformanceMonitorTest' --tests '*SeatCalibrationTest' --tests '*SpeakerPropagationDelayTest'
bash gradlew platformTest --tests '*SpeakerReflectionSearchTest' --tests '*SpeakerReflectionOutputTest' --tests '*TerrainAndRoomAcousticsTest' --tests '*SpeakerBedBalanceTest' --tests '*SeatCalibrationWireTest'
```
