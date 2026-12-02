# 实体音箱声学修复计划

本轮七项均已接入实体音箱。自动反射预算最高 96 路，按本机负载调整。最近完成的是隔门听影厅尾音、可选的 80 Hz 低音分频，以及墙面的三频段反射和散射。[玩家操作](play-guide.md) · [传播模型](speaker-reflections-design.md)

## 已有基线

第一轮基线使用当时的自动预算（最高 32 路）和手动 8～96 路，反射和绕射共用。高预算下，多条弱反射可以共用一个 OpenAL 输出方向，每条路径仍有自己的延时和增益。比较开销时分别记录候选数、实际播放的反射和绕射条数、反射输出方向数。[调度与预算](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerReflectionScheduler.java) · [游戏内调试命令](play-guide.md)

2026 年 12 月 2 日的既有回环记录使用 Apple M4、影院存档副本、BV1kX4y197P4 的 P1 音轨和 48 kHz 双声道耳机空间化（HRTF）。每轮预热 10 秒，原地听 10 秒，再以 270°/秒转头 10 秒。下表的耗时是三轮 P95 的中位数，原生混音每块 800 个采样帧。本地构建输出 `build/reports/speaker-reflection-performance/optimized.md` 记录测试条件，同目录的 `optimized-runs.csv` 和 `optimized-samples.csv.gz` 分别保存逐轮与逐帧数据。

| 总预算 | 实播反射＋绕射 | 反射输出方向 | 原生混音 P95 | 转头时 Java 音频更新 P95 |
| --- | --- | --- | --- | --- |
| 32（自动） | 31＋1 | 25～31 | 1.58 ms | 0.78 ms |
| 48 | 47＋1 | 30～44 | 1.67 ms | 0.88 ms |
| 96 | 95＋1 | 45～50 | 1.82 ms | 0.98 ms |

上表的耳位始终固定。另用同一影院存档的内存副本，在后墙开两格高的测试门。预热后从参考座横移两格，再沿过道走到门外，原路返回，全程 20 秒。新旧版重放同一份逐帧耳位和朝向，使用相同节目片段、音量与设备设置。回环分别计时世界声学更新、Java 音频更新与原生混音。游戏整帧耗时、真实声卡欠载和可闻咔声仍需在实时播放时测量。

### 第一轮走动结果

三轮往返的对照如下。实播反射取每秒快照的中位数，耗时取各轮 P95 的中位数。表中均为修改前 → 修改后。

| 路径预算 | 实播反射 | 20 秒完整搜索次数 | 世界声学 P95 | Java 音频更新 P95 | 原生混音 P95 |
| --- | --- | --- | --- | --- | --- |
| 自动（最高 32） | 8 → 19 | 197 → 130 | 1.58 → 1.64 ms | 1.27 → 1.49 ms | 1.94 → 2.00 ms |
| 48 | 34 → 48 | 196 → 130 | 2.20 → 1.65 ms | 1.90 → 1.74 ms | 2.59 → 2.46 ms |
| 96 | 33.5 → 89.5 | 196 → 132 | 1.72 → 1.84 ms | 1.65 → 2.21 ms | 2.50 → 2.87 ms |

96 路时，20 秒内读取方块状态从 429,054 次降到 421,152 次。走动时能保留更多反射，这一档的 Java 音频更新和原生混音耗时都随之上升。48 路走动时也能用满预算，三项耗时在此次对照中均下降。三轮间耗时有波动，逐轮数据、轨迹和双声道录音见本地构建输出 `build/reports/speaker-seat-walk/summary.md`。

三档合计 43,200 个对应的音箱干声窗口，采样哈希与能量全部一致。另在相同耳位对照完整搜索，两种算法都选中的 2,941 条路径（含 448 条二次反射）的接触点、材质、延时和增益逐条一致。完整搜索另外选中了 655 条路径，定期重搜能补入新墙面。

## 移动耳位时复用反射面

耳位相对最近验证位置移动四分之一格后，调度器先拿上次全搜命中的平面，以新耳位重算镜像交点。二次反射保留两个平面的先后顺序。新交点重新取外露碰撞面（`VoxelShape`）与材质，每段传播分别核实透射。交点跨过方块接缝时会换用新方块的材质，滑进门洞或遇到未知区块就撤下这条路径。原平面仍可用于稍后从门洞另一边找回反射。离上次全搜耳位达到四格、缺少平面线索或复查到期时重新搜寻。附近方块和区块变动沿用已有的失效通知。[反射调度](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerReflectionScheduler.java) · [镜像交点与表面验证](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerReflectionSearch.java)

**验收**

在同一串耳位上，用完整搜索作为对照。沿墙走过方块接缝时，比较反射来向、附加延时和增益。挖掉命中面、封回门洞、卸载区块时，过期路径应撤下，新路径应能出现。24 箱走动段对比完整搜索次数、实际访问方块数与声学更新 P95，同时核对实播路径，避免因少播声音而得到更好的计时。[几何回归入口](../src/platformTest/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerReflectionSearchTest.java)

## 同一实体音箱共享 1.5 kHz 分频

每台实体音箱首次有声路读取分频时，从本箱的单声道 PCM 历史补算 1.5 kHz 低通。此后随干声一起写入相同媒体采样编号。各条路径按自己的小数延时读取两者，用原信号减去低通得到高频，再应用各自的频段增益与延时过渡。不同音箱即使共用一个输出方向，也各自读取自己的节目。媒体采样编号不连续时重置滤波。这轮的 1.5 kHz 历史在 48 kHz 下每箱增加 128 KiB，24 箱共 3 MiB。新的三频段镜面反射按需再分配一份同尺寸的 300 Hz 历史，24 箱全部启用时两份合计 6 MiB，另有逐路混音工作区。[逐路延时与增益](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerReflectionTap.java) · [共享采样历史](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerSampleHistory.java)

单独测量 24 台箱的分频，每块处理 256 个采样。96 条路径保持固定延时时，P95 从 0.0731 降到 0.0444 ms，定期改变延时和增益时从 0.0798 降到 0.0737 ms。32 和 48 路的固定延时也有收益，切换延时则分别增加 0.0033 和 0.0020 ms。以旧实现的同一路输出为参考，切换延时期间 122,880 个采样的误差能量占比为 0.00012%。

**验收**

用同一脉冲和干录对白对照逐路实现。固定路径核对小数采样位置与左右波形，移动路径单测延时交叉淡化时的瞬态。覆盖环形缓冲回绕、中途加入、跳播、暂停恢复以及只拆掉同方向两台音箱中的一台。用上表三档复测 Java 混音开销，原生 HRTF 耗时单列。[原生双声道回环测试](../src/platformTest/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerReflectionOutputTest.java)

## 自动预算与本机负载监控

进入一个世界或选择自动模式后，反射和绕射共用 96 个名额。客户端用真实节目测量，每约一秒汇总世界声学耗时、各节目累计的音箱更新耗时、前台帧间隔，以及音箱主输出欠载或辅助音源分配失败的信号。连续三个窗口至少 80% 的采样刻确实播满当前档，才显示该档持续成立。候选不足的房间显示实际需求。游戏内输入 `/ncpbc acoustics monitor` 即可查看。[负载监控](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/ReflectionPerformanceMonitor.java)

连续两个窗口出现压力才降一档。在单个窗口，至少四分之一的世界声学更新达到 8 ms、音箱更新达到 6 ms，或者设备发生欠载，都构成压力。慢帧门槛取 40 ms 和玩家限帧间隔的 1.75 倍中的较大值。至少三分之一的帧越界时，结合声学开销或足够多的实播路径试降。若只有帧慢，试降后平均帧间隔改善不足 10%，先维持当前档。有积压需求和余量达八个窗口后再试升一级，试升很快失败时，下次等候加倍，最长 64 个窗口。手动档只报告负载。

在 24 箱原影院副本重放 P1，原座转头时第 6 秒确认持续播满 95 条反射和 1 条绕射。走动段的早期反射中位数为 89.5，自动上限仍为 96。在 50 秒回环中给第 10 至 16 秒的每次音箱更新额外计入 9 ms，依次降到 72、48、32 路，解除压力后第 41 秒回到 96，第 44 秒再次确认播满。手动 96 路在相同注入下保持固定。世界几何与原生混音使用实际代码，渲染帧间隔按 60 Hz 模拟。逐秒数据与脉冲测量保存在本地构建输出 `build/reports/speaker-adaptive-budget/summary.md`。[负载与恢复回归](../src/test/java/com/zhongbai233/net_music_can_play_bili/media/audio/ReflectionPerformanceMonitorTest.java)

## 直达声传播与座位延时校准

每格一米，声速 343 米/秒。实体音箱在输出端先加入直达传播时间 `d / 343`。若某条反射全长为 `r`，就接着加现有的 `(r − d) / 343`，总计 `r / 343`。远距广播按实际可听距离核算延时缓冲。视频、歌词和多人播放继续共用节目时钟，直接送到佩戴耳机的节目沿用原时间线。[反射计时](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerReflection.java) · [音箱输出与起播](../src/main/java/com/zhongbai233/net_music_can_play_bili/bili/SpeakerAudioRelay.java)

影院座位校准可以选择「对齐到达时间」或「保留原延时」。以本次影厅校准中最远的有效音箱为参照，按 `(最远距离 − 本箱距离) / 343` 给近箱加延时，直达与该箱的间接声一起推迟。按物理音箱保存补偿，同声道的不同箱也可能有不同值。受阻、静音或超出播放范围的箱子保留已存值。预览只影响操作玩家，确认后随影厅配置同步。旧存档缺省补偿为零，公园广播保留自然到达先后。[校准计算](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SeatCalibration.java) · [服务端测量与保存](../src/main/java/com/zhongbai233/net_music_can_play_bili/server/SpeakerCalibrationService.java) · [Genelec 的距离对齐方法](https://support.genelec.com/hc/en-us/articles/360013406479-Where-do-I-place-my-monitors-in-a-surround-sound-installation)

**验收**

48 kHz 原生回环中，8 格与 20 格的直达脉冲相差 **1,679 个采样**。近箱加 **34.985 ms** 补偿后，两次录音的峰都落在第 4,841 个采样。再加入 20 ms 的反射，峰落在第 5,801 个采样。150 格广播的片尾也能播全，节目时钟停在实际媒体末尾。自动测试覆盖跳播、存档缺省值和端点同步。游戏画面闪白与耳机录音的实际偏移、多名玩家同时试听的效果留待实机核对。[原生脉冲回归](../src/platformTest/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerReflectionOutputTest.java) · [座位校准回归](../src/test/java/com/zhongbai233/net_music_can_play_bili/media/audio/SeatCalibrationTest.java) · [校准网络契约](../src/platformTest/java/com/zhongbai233/net_music_can_play_bili/network/SeatCalibrationWireTest.java)

## 门洞传来的影厅尾音

玩家在走廊时，走廊保留自己的混响。一处敞开的门可以把相邻影厅的余响带到门口。客户端从已核实的绕射路径中选择一个主要开口，复查隔墙、从音箱到耳位的各段空气路径和源侧屋顶。矮柜或孤立窄柱的绕行路径只用于绕射。同一开口的音箱与厅内采样点确认连通后，共用一份源厅响应。优先沿用当前开口，换门平滑移动声像，封门渐隐。未知区块会中止该次验证。[开口筛选与房间采样](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/DoorwayRoomAcoustics.java) · [开口定位的研究背景](https://www.microsoft.com/en-us/research/project/project-triton/)

第一版在 32 格内判断一个相邻空间。本地房间每刻最多采 16 段，源厅额外最多 6 段，开口路径复核另计。每刻最多再核实两只音箱到源厅采样点的视线。EAXReverb 发送 0 留给本地空间，发送 1 给源厅尾音。只有一路发送时，保留本地混响与已有的直达、反射和绕射。两个效果槽独立于反射路径预算。[原生混响发送](../src/main/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerReverbBus.java)

**实测**　固定耳位，在石厅摆 24 只音箱，走廊铺羊毛。以一路脉冲激励，同时保留 24 只音箱的混响发送，比较脉冲后 60～250 ms 的原生双声道输出。左右门分别测试，封门再录一遍。下表以开门一侧为正，独立贡献由同一布置开关源厅发送的两次录音相减取得。

| 开口 | 影厅尾音的左右差 | 含走廊尾音的左右差 | 原生效果槽 |
| --- | --- | --- | --- |
| 只开左门 | 左侧高 8.78 dB | 左侧高 4.23 dB | 2 个，各接收 24 路 |
| 只开右门 | 右侧高 8.86 dB | 右侧高 4.64 dB | 2 个，各接收 24 路 |
| 两门封死 | 源厅贡献为零 | 仅有走廊响应 | 1 个，接收 24 路 |

稳定后 60 刻，左门场景中单箱与 24 箱的门洞模块分别读取 9,750、10,568 次方块状态，右门分别为 9,840、10,526 次。统计包括源厅采样、开口和成员视线复核，初次发现绕射的成本单独计。另有回归覆盖开口区块卸载、封门时仍收到旧路径、转头后的左右位置，以及单发送设备的录音。[几何回归](../src/platformTest/java/com/zhongbai233/net_music_can_play_bili/client/audio/TerrainAndRoomAcousticsTest.java) · [原生回环](../src/platformTest/java/com/zhongbai233/net_music_can_play_bili/media/audio/SpeakerReflectionOutputTest.java)

## 低音炮与主箱的分频衔接

输入 `/ncpbc acoustics crossover on` 启用本机影院分频，`off` 关闭，新装和旧配置均默认关闭。每个播放源独立检查可听的实体主箱和低音炮。同一来源两者齐备时，在完成声床分配和对象混音后，对主箱节目做 80 Hz 四阶 Linkwitz–Riley 分频。高频送主箱，低频随同一来源的原生 LFE 送低音炮。5.1、7.1 的独立 LFE 保持自己的电平。单声道和立体声切换到重定向低音，同一节目声道的重复箱共享电平。只有全频广播或低音炮被静音、拆除、离开范围时，主箱使用全频。分频开关随本机设置保存，每个物理输出继续使用自己的距离、座位电平和延时补偿。[分频器](../src/main/java/com/zhongbai233/net_music_can_play_bili/bili/SpeakerCrossover.java) · [声床与低音分配](../src/main/java/com/zhongbai233/net_music_can_play_bili/bili/SpeakerBedBalance.java) · [Genelec 低频管理](https://www.genelec.com/key-technologies/bass-management-system)

**实测**　48 kHz，40～120 Hz 每 5 Hz 测一点。数字路由中，80 Hz 处两支均为 −6.02 dB，合成幅度回到全频参考。另在原生双声道回环中关闭反射、混响，主箱距座位 12 格，分别录主箱、低音炮和两者合成。以下为相对同一主箱全频播放的合成电平。

| 低音炮位置 | 自然到达，80 Hz | 座位时间对齐后，80 Hz | 对齐后 40～120 Hz 全段 |
| --- | ---: | ---: | --- |
| 左前，距座位 7 格 | −1.11 dB | +0.07 dB | −0.007 至 +0.345 dB |
| 右前，距座位 14 格 | −15.42 dB | +0.04 dB | −0.004 至 +0.202 dB |

单独送 LFE、仅主声道有低频、移除或静音低音炮，以及两只不同音量的主箱和两只低音炮都有自动回归。实际房间的反射、听者离开参考座和扬声器回放设备仍会改变频响。[分频与重复声道回归](../src/platformTest/java/com/zhongbai233/net_music_can_play_bili/bili/SpeakerBedBalanceTest.java)

## 墙面的吸收与散射

早期反射采用 300 Hz 和 1.5 kHz 两处分频。已反射能量按材质和频带分成镜面与散射两份，比例为 `1 − s` 和 `s`，转回振幅后再混音。房间采样按各带能量选择镜面方向或朝外半球方向，并校正抽样权重。前两次接触的散射在确认有第三次室内返回后计入尾音，露天平地仍可单独产生早期反射。圆石、苔石和深板岩圆石使用粗糙石材系数，伸出墙面的整格或半格继续按实际碰撞面计算。[材质参数](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/SpeakerSurfaceMaterial.java) · [房间能量采样](../src/main/java/com/zhongbai233/net_music_can_play_bili/client/audio/ListenerRoomAcoustics.java) · [Steam Audio 的吸收与散射模型](https://valvesoftware.github.io/steam-audio/doc/unreal/material.html)

**实测**　固定声源、耳位和房间外尺寸。早期峰单独取右墙路径，表内 RT60 为房间采样估计值。每种材质、每个频段都检验了镜面与散射能量之和，并以实际 PCM 对照移动延时、缓冲回绕和跳播后的三频段输出。

| 内表面 | 右墙反射时差 | 到达角（正前为 0°） | 右墙反射峰值 | 高频 RT60 |
| --- | ---: | ---: | ---: | ---: |
| 平整石墙 | 10.50 ms | 54.5° | 0.0965 | 1.09 s |
| 同位置平整圆石 | 10.50 ms | 54.5° | 0.0689 | 1.09 s |
| 局部向内凸一格的圆石墙 | 6.04 ms | 45.0° | 0.0789 | 1.04 s |
| 同位置羊毛墙 | 10.50 ms | 54.5° | 0.0115 | 0.15 s |

24 箱开启影院分频并重放同一 P1 音轨时，原座转头阶段的实播中位数为 95 条反射加 1 条绕射。走出门再返回阶段的反射中位数为 89.5 条，两轮自动上限均维持 96。对监控器额外注入每次 9 ms 的负载后，自动预算降到 32，解除压力后回到 96。

本轮按几何、数字路由和原生 OpenAL 回环验收。逐项 CSV、双声道对照录音与 24 箱走动、转头的分项计时保存在本地构建输出 `build/reports/speaker-acoustic-rooms/summary.md`。2026 年 12 月 2 日，玩家在游戏内试听后反馈“实际听起来效果很好”。整帧耗时和物理声卡欠载次数仍待实机采样。

## 第一轮复测入口

几何测试覆盖移动耳位、墙面材质接缝、二次反射、分段验证时卸载区块，以及走近此前未选中的墙面。音频测试覆盖分数采样延迟、两个读点之间的渐变、环形边界、跳播和原生双声道输出。两组回归可分别运行。

```sh
bash gradlew platformTest --tests '*SpeakerReflectionSearchTest'
bash gradlew platformTest --tests '*SpeakerReflectionOutputTest'
```

游戏内用 `/ncpbc acoustics reflections budget auto`、`/ncpbc acoustics reflections budget 48` 和 `/ncpbc acoustics reflections budget 96` 切换三组预算。先录关闭调试绘制时的性能，再用 `/ncpbc acoustics debug on` 与 `/ncpbc acoustics debug freeze` 核对相同耳位的路径。每项分别保存修改前后的计时、双声道录音和试听观察，按同一场景判断收益。
