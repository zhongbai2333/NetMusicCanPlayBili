# 文档索引

这里索引当前维护的用户文档、开发入口与模块设计说明。现行功能与默认值以源码为准；历史变更记录由 Git 提交历史保留。

[项目首页](../README.md) · [English overview and installation](../README.en.md)

## 安装与使用

| 文档 | 内容 |
| --- | --- |
| [游玩指南](play-guide.md) | 安装、设备操作、音响部署、MP4、Pad、穿戴设备、命令、隐私和故障排查 |
| [媒体能力与第三方许可](release-native-capabilities.md) | 当前内置解码库、平台前置条件、硬件限制和许可材料 |
| [内存诊断](memory-diagnostics.md) | 诊断开关、指标含义与自动熔断保护 |

## 开发与验证

| 文档 | 内容 |
| --- | --- |
| [开发说明](development.md) | 本地构建、测试分工、代码定位、重构边界与发布流程 |
| [发布前人工检查单](testing/manual-release-checklist.md) | 游戏内快速档与完整档验收 |
| [Bench 场景](bench-feature-coverage.md) | 当前保留的可选集成场景、启用条件与运行命令 |

## 架构与模块设计

| 文档 | 内容 |
| --- | --- |
| [网络包架构](network-packet-architecture.md) | 本地协议版本、消息方向、服务端信任边界与播放投递规则 |
| [实体音箱声学设计](speaker-acoustics.md) | 直达延时与座位校准、80 Hz 分频、早期反射、绕射、房间与门洞混响及自动预算 |
| [中控台设计](control-console-design.md) | 元素模型、局部坐标、权威文档、hardRange 消费与所有权约束 |
| [Pad 设计](pad-design.md) | 草稿与锁定副本、点位触发、编辑同步和持久化 |
| [Scene Editor 集成](scene-editor-publishing.md) | 外部库版本、公开接口、持久化 schema 与 JiJ 结构校验 |
