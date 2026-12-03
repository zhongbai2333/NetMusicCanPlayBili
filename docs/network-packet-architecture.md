# NetMusicCanPlayBili 网络包架构

> 当前使用 NeoForge payload registrar `17` 和短命名空间 `ncpb`。共 **51 个本地 payload**（30 C→S、21 S→C），另有上游 NetMusic 的刻录/播放兼容消息链。

两点框选使用 `ProjectorFramePacket`。服务端在玩家靠近设备时记录本次编辑目标，提交时复查权限、维度、设备实例和选区尺寸。取消会清除本次编辑目标。手持新设备时，两角先保存在客户端。选定安装格后，`ProjectorPlacementPacket` 为下一次原版放置登记幕布和请求号，服务端在事务提交后用 `ProjectorPlacementResult` 确认。放置被拒时玩家可以保留选区重试。

音源面板用 `SpeakerDeploymentRequest` 选择预设或结束引导。正常放置事务完成后，服务端给音响写入音源和声道。`SpeakerDeploymentStatus` 推送已就绪的声位、影院银幕和是否需要显示完成页。完成页通过 `SpeakerDeploymentChoice` 提交保留或结束指导，服务端复查当前音源、预设和实际声位后保存选择。拆除、解绑或改声道都会重新核对进度，区块卸载保留进度。

座位校准通过 `SpeakerCalibrationRequest` 发送选座、测量、保存、清除或取消意图。`SpeakerCalibrationStatus` 将对应会话的试听电平、建议朝向和每台音箱原有及拟用的延时送回发起者。`APPLY_TIME` 同时应用测得的时间补偿，`APPLY` 保留已有延时。服务端复核音源身份及各端点版本后提交，随后通过方块同步或 `AudioEndpointSnapshotPacket` 把电平、朝向和微秒补偿送给听众。延时通过 VarInt 编码，旧存档默认零补偿。端点快照用四字节传递箱体朝向。低三字节记录网罩法线，高字节记录两枚轴销连线的方位。旧存档只有法线时先按正立箱体还原，方块加载后会补上轴销方位。玩家重新瞄准或结构发生旋转、镜像时更新端点版本，远端听众可直接沿用正在播放的音频队列。

```mermaid
flowchart LR
    classDef client fill:#102a43,stroke:#4dabf7,color:#fff,stroke-width:1.5px
    classDef c2s fill:#3b1d5a,stroke:#c77dff,color:#fff,stroke-width:1.5px
    classDef gate fill:#5c3a00,stroke:#ffd166,color:#fff,stroke-width:2px
    classDef server fill:#123524,stroke:#51cf66,color:#fff,stroke-width:1.5px
    classDef s2c fill:#5a1f2b,stroke:#ff8787,color:#fff,stroke-width:1.5px
    classDef upstream fill:#263238,stroke:#90a4ae,color:#fff,stroke-width:1.5px
    classDef note fill:#fff3bf,stroke:#f59f00,color:#352900,stroke-dasharray: 5 5

    subgraph CLIENT["① 客户端：UI、Tick 与自动策略"]
        direction TB
        C_CFG["方块/装备 UI<br/>唱片机 · 直播机 · 中控台 · 音箱<br/>歌词/视频投影 · 全息眼镜"]:::client
        C_TOOL["媒体管理工具 UI<br/>绑定 · 清除 · 举报"]:::client
        C_WL["白名单管理 UI<br/>活动/历史 · 备注删除 · 评论 · 导出 · 预览<br/>请求号关联 · 幂等重试 · 失败保留输入 · 键盘操作"]:::client
        C_MP4["MP4 客户端<br/>状态脏合并 · 控制 · 自动恢复<br/>失败重试 · EOF/失败回报"]:::client
        C_PAD["Pad 客户端<br/>10t 文档合并 · 发布 · 播放控制"]:::client
        C_CD["NetMusic 刻录界面<br/>刻录机解析 B 站选集 · 电脑探测第三方直链"]:::upstream
    end

    subgraph C2S["② C → S：30 个本地请求包"]
        direction TB
        P_CFG["配置/控制（16）<br/>ModernTurntableControlPacket · LiveStreamerControlPacket<br/>LyricProjectorConfigPacket · SpeakerConfigPacket · ProjectorFramePacket · ProjectorPlacementPacket<br/>SpeakerDeploymentRequest · SpeakerDeploymentChoice · SpeakerCalibrationRequest<br/>VideoProjectorConfigPacket · HolographicGlassesConfigPacket<br/>ControlConsoleConfigPacket · ControlConsoleAccessPacket<br/>ControlConsoleEditLeasePacket · ControlConsoleConsumerLeasePacket<br/>ClearEquippedBindingPacket *"]:::c2s
        P_TOOL["媒体工具（3）<br/>MediaToolConfirmBindingPacket<br/>MediaToolClearBindingPacket<br/>MediaToolReportPacket"]:::c2s
        P_WL["白名单（1）<br/>WhitelistReviewActionPacket<br/>REMOVE 备注 / COMMENT 评论"]:::c2s
        P_MP4["MP4（6）<br/>MP4StatePacket · MP4PlaybackControlPacket<br/>MP4PlaybackRetryPacket · MP4PlaybackEndPacket<br/>MP4EnsureDeviceIdPacket · MP4EnsureInventoryDeviceIdPacket"]:::c2s
        P_PAD["Pad（4）<br/>PadStatePacket · PadPublishPacket<br/>PadPlaybackControlPacket · PadPlaybackRetryPacket"]:::c2s
    end

    GATE["③ 服务端信任边界<br/><br/>主线程 handler / 异步解析后回 server executor<br/>按包执行：1 秒窗口限流（2/3/4/8/12 次）<br/>距离 ≤ 8 格 · 方块实体类型 · 菜单上下文<br/>必须持有对应 deviceId · timestamp + sequence 去旧<br/>索引/音量/时间钳制 · VIP/白名单校验<br/>白名单管理权限默认 OP4"]:::gate

    subgraph AUTH["④ 服务端权威域"]
        direction TB
        S_BLOCK["方块与装备状态<br/>ModernTurntable / Speaker / Projectors<br/>Holographic Glasses ItemStack<br/>markDirtyAndSync → 原版 BE 同步"]:::server
        S_BIND["绑定与审计<br/>MediaBindingData / CleanupService<br/>PlaybackAuditManager / 服务端菜单"]:::server
        S_WL["白名单权威数据<br/>BiliWhitelistManager<br/>世界目录 JSON"]:::server
        S_ID["MP4 身份与位置<br/>MP4DeviceIdentity<br/>MP4DeviceLocationIndex（best-effort）<br/>HolderTracker：5t 扫描 / 300t 强镜像"]:::server
        S_MP4["MP4 权威状态<br/>MP4DeviceStateStore<br/>MP4PlaybackSavedData<br/>队列以服务端 ItemStack 为准"]:::server
        S_PAD["Pad 权威文档<br/>PadDocumentStore / SavedData<br/>草稿持有验证 · 锁定副本共享 deviceId<br/>HolderTracker：5t 扫描 / 300t 强镜像"]:::server
        S_MEDIA["统一媒体会话<br/>MP4PlaybackSyncManager<br/>MP4PlaybackSourceSessionRegistry<br/>Pad 与 MP4 共用<br/>20t timeline · 300t full sync<br/>普通 MP4 无耳机投递时走附近广播<br/>Pad PLAYER 源按 owner 分支投递<br/>耳机绑定监听者定向单播"]:::server
        S_SCOPE["Pad 地图世界作用域<br/>PadMapScopeSavedData<br/>玩家登录时推送"]:::server
    end

    subgraph S2C["⑤ S → C：21 个本地回包/广播包"]
        direction TB
        R_AUDIO["音频/区域（3）<br/>ModernTurntableStopPacket<br/>AudioEndpointSnapshotPacket · AreaAudioListenerPacket"]:::s2c
        R_DEPLOY["部署与安装结果（3）<br/>SpeakerDeploymentStatus · SpeakerCalibrationStatus · ProjectorPlacementResult"]:::s2c
        R_CONSOLE["中控台结果（3）<br/>ControlConsoleEditLeaseResultPacket<br/>ControlConsoleConsumerLeaseResultPacket<br/>ControlConsoleConfigResultPacket"]:::s2c
        R_ID["身份（3）<br/>MP4DeviceIdPacket<br/>MP4InventoryDeviceIdPacket<br/>MP4ContainerDeviceIdPacket *"]:::s2c
        R_STATE["权威镜像（2）<br/>MP4DeviceStateMirrorPacket<br/>PadStateMirrorPacket"]:::s2c
        R_PLAY["播放同步（2）<br/>MP4PlaybackSyncPacket：完整会话<br/>MP4PlaybackTimelinePacket：轻量校时"]:::s2c
        R_WL["白名单结果（4）<br/>WhitelistReviewPacket（活动/历史分页 + 评论）<br/>WhitelistReviewMutationResultPacket（删除/评论明确回执）<br/>WhitelistPreviewPacket<br/>WhitelistCsvExportPacket（64 KiB 分块）"]:::s2c
        R_SCOPE["地图作用域（1）<br/>PadMapWorldScopePacket"]:::s2c
    end

    subgraph CLIENT_STATE["⑥ 客户端最终落点"]
        direction TB
        D_DEPLOY["预设场景与音响部署 HUD"]:::client
        D_BLOCK["方块实体同步状态 / 装备 ItemStack"]:::client
        D_MP4["MP4Client<br/>device state · queue · headphone link"]:::client
        D_PAD["PadClient 文档缓存"]:::client
        D_PLAY["ClientMediaPlaybackRegistry<br/>ClientMediaSoundRegistry<br/>sourceId + sessionId 防串台<br/>timeline 不匹配则丢弃"]:::client
        D_WL["审核/预览 Screen<br/>删除后保持页码/滚动邻域<br/>失败保稿与客户端 CSV 文件"]:::client
        D_MAP["地图磁盘缓存<br/>world scope / dimension"]:::client
    end

    subgraph NETMUSIC["⑦ 上游 NetMusic 兼容协议（不属于 ncpb payload）"]
        direction TB
        U_SET["SetMusicIDMessage<br/>唱片刻录机 / 电脑 → 服务端"]:::upstream
        U_GUARD["SetMusicIDMessageMixin<br/>规范化 B 站选集 · 拦截 B 站临时 CDN 地址<br/>按服务端配置校验白名单"]:::gate
        U_MUSIC["MusicToClientMessage<br/>现代唱片机 → tracking players"]:::upstream
        U_CLIENT["MusicToClientMessageClientMixin<br/>接管默认播放<br/>歌词/视频/ModernTurntableSound"]:::upstream
    end

    C_CFG --> P_CFG
    C_TOOL --> P_TOOL
    C_WL --> P_WL
    C_MP4 --> P_MP4
    C_PAD --> P_PAD

    P_CFG --> GATE
    P_TOOL --> GATE
    P_WL --> GATE
    P_MP4 --> GATE
    P_PAD --> GATE

    GATE --> S_BLOCK
    GATE --> S_BIND
    GATE --> S_WL
    GATE --> S_ID
    GATE --> S_MP4
    GATE --> S_PAD
    GATE --> S_MEDIA

    S_BLOCK --> R_DEPLOY --> D_DEPLOY
    S_BLOCK --> R_CONSOLE
    S_MEDIA --> R_AUDIO
    S_ID --> R_ID
    S_ID --> R_STATE
    S_MP4 --> R_STATE
    S_PAD --> R_STATE
    S_MEDIA --> R_PLAY
    S_WL --> R_WL
    S_SCOPE --> R_SCOPE

    S_BLOCK -. "原版 BlockEntity 更新" .-> D_BLOCK
    R_AUDIO --> D_PLAY
    R_CONSOLE --> D_BLOCK
    R_ID --> D_MP4
    R_STATE --> D_MP4
    R_STATE --> D_PAD
    R_PLAY --> D_PLAY
    R_WL --> D_WL
    R_SCOPE --> D_MAP

    C_CD -->|"NetworkHandler.sendToServer"| U_SET
    U_SET --> U_GUARD
    U_GUARD --> S_WL
    S_BLOCK --> U_MUSIC
    U_MUSIC --> U_CLIENT
    U_CLIENT --> D_PLAY

    N1["* 已注册但当前源码未找到主动发送点：<br/>ClearEquippedBindingPacket<br/>MP4ContainerDeviceIdPacket"]:::note
    N2["三类同步不要混淆：<br/>Mirror = UI/文档权威状态<br/>Full Sync = 创建/替换播放会话<br/>Timeline = 只校时，不能创建会话"]:::note
    N3["关键授权语义：<br/>Pad 以‘持有同 deviceId’为编辑/播放依据，不是作者 ACL；<br/>MP4 UUID 去重与位置索引不是全服务器强一致扫描。"]:::note
    P_CFG -.-> N1
    R_ID -.-> N1
    R_PLAY -.-> N2
    S_ID -.-> N3
    S_PAD -.-> N3
```

## 协议维护入口

协议 17 的白名单消息可以传输最长 8192 个字符的第三方直链资源标识，其他审核标识仍限 512 个字符。升级时需要同时更新客户端和服务端，协议 16 与 17 在连接协商时会被判定为不兼容。

注册清单以 `src/main/java/com/zhongbai233/net_music_can_play_bili/network/ModernTurntableNetwork.java` 为准。
新增或调整 payload 时，同步检查协议版本、方向、Codec、handler 和本图；上游 NetMusic 消息不计入本地 payload 数量。

`MP4PlaybackEndPacket` 携带客户端结束原因和传输标识，服务端验证所有权及当前会话后再决定忽略、停止或推进队列。
已知时长的自然结束由服务端精确时钟判断；客户端报告不能绕过正在解析的命令或终止新的会话。

`MP4PlaybackSyncManager` 负责服务端编排，手动命令在 `MP4PlaybackCommands`，结束协调在
`MP4PlaybackTerminationApplication`，会话和缺源宽限状态由 `MP4PlaybackSourceSessionRegistry` 保存。
Pad 文档与 MP4 队列分开维护，两者复用播放同步链路。

## 读图顺序

从左向右看：客户端行为产生 C→S payload，经服务端信任边界验证后修改权威状态；服务端再通过身份回包、状态镜像、完整播放同步、轻量时间轴或管理结果回到客户端。MP4 与 Pad 的数据模型彼此独立，但两者最终共用同一套媒体会话同步与客户端播放器。

图中 `*` 表示包已注册并绑定 handler，但当前源码未找到主动发送点。方块实体常规数据使用 Minecraft 原生 BlockEntity 同步，不会额外占用一个 `ncpb` payload。刻录和现代唱片机播放还复用了上游 NetMusic 消息，因此单独画在最下方。

## 白名单回执语义

白名单审核操作会额外返回 `WhitelistReviewMutationResultPacket`：删除和评论明确区分成功、限频、无权限、条目不存在、输入无效、必填缺失、条目过期和保存失败，刷新、预览及拖动被拒绝或限频时也会立即结束客户端等待；客户端只有收到成功变更回执才清除输入，失败或超时会保留原备注/评论供重试。同一请求号的成功变更会在服务端短期幂等回放，避免确认丢失后重复追加评论；预览及拖动请求也使用独立请求号，服务器校正时间点后仍能安全匹配最新回包。

## 播放投递边界

普通 MP4 的 PLAYER 来源与 Pad 的 PLAYER 来源不使用同一个公开路由：没有耳机投递时，普通 MP4 可向附近玩家广播；
Pad 按在线 owner 分支投递。耳机监听者先定向投递，再由 `MediaAudienceRoutingPolicy` 决定是否仍需公开路由，避免重复。
停止包另有附近广播规则，PLAYER 来源的投递逻辑不限于 owner。
