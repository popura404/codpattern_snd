# CodPattern 爆破模式开发计划

独立附属的模组 ID 为 `codpattern_snd`，游戏类型为 `searchanddestroy`。玩家通过本体房间菜单进入单命攻防，沿用个人配装，在 A、B 两处包区争夺每回合唯一的炸弹。

- [README](README.md) 维护当前安装、地图部署、玩法、服务端配置与构建说明。
- [CHANGELOG](CHANGELOG.md) 维护各版本改动和历史验收记录。
- [AEGIS C4 源素材](model-source/README.md) 维护第一人称机位、资源转换和素材来源。

## 当前交付状态

当前版本为 **0.7.19b**。项目用 Java 17 和 Gradle Wrapper 构建，从 Modrinth Maven 获取 CodPattern **0.9.18b**。运行环境为 Minecraft **1.20.1**、Forge **47.4.0**、CodPattern **0.9.18b 或更高版本**及本体所需的 TaCZ。爆破输入协议版本为 **4**，客户端和服务端需要一起更新。依赖版本和运行任务见 [gradle.properties](gradle.properties)、[build.gradle](build.gradle) 与 [模组元数据](src/main/resources/META-INF/mods.toml)。

| 范围 | 已实现 |
| --- | --- |
| 房间与开局 | 接入公共房间菜单、换房及恢复。玩家全部准备后由房员发起 15 秒开局投票，冻结的投票名单须全票同意。单人可发起并通过自己的投票。投票通过后先倒计时 5 秒，传送后准备 15 秒，后续回合默认准备 5 秒。传送前可移动，传送后准备期间锁定站位。两个阶段都可选配装。 |
| 地图部署 | 专用部署工具支持创建地图、编辑、保存和校验。地图点位与区域可从旧存档加载。A、B 包点按保存的角点限制脚底高度，范围含较高角点所在方块的顶面。同一楼层可选两个地板角。部署预览同步显示三维范围。 |
| 回合与恢复 | 每回合单命，按攻守职责分配出生点，准备结束后发放已选配装。每 3 回合换边，默认先得 6 分结束。判定结果后等待 2 秒，普通回合结算 6 秒，决胜局结算 12.5 秒。支持队友观战、攻方全灭后观看已安装的 C4、整场结束、强制结束、恢复重试及同图重开。 |
| 炸弹 | F 默认负责拾取和安拆，G 默认负责丢包。服务端检验真实持包资格、包区 XYZ 和脚下支撑，也在安包读条中复查。主动丢包立即取消安包，队友可接手。守方在安装后获得目标位置。 |

0.7.19b 已构建重混淆 JAR，开发环境的 **20 项 Forge GameTest** 全部通过。包点高度用例覆盖同一水平位置的上下错层、上下边界及读条中越界。主动丢包用例覆盖拒绝其他玩家代丢、取消当前安装、地面炸弹唯一及队友接手完成安装。测试日志随本地运行生成于 `build/gametest/run/logs/latest.log`。真人客户端和正式专服的本版本验收列在下方。

## 实现边界

| 模块 | 维护要点 | 代码 |
| --- | --- | --- |
| 注册、入房、换房 | 通过本体模式贡献接口注册游戏定义和地图。候场换队保留原入房恢复记录，入房和跨房间转移共用目标房间资格校验。离房恢复失败时保留恢复记录，修复落点后可重试。 | [SndModeModule](src/main/java/com/cdp/codpattern/snd/SndModeModule.java) · [SndRoom](src/main/java/com/cdp/codpattern/snd/room/SndRoom.java) |
| 投票与回合 | 开局票号、冻结名单与本体开局申请使用同一比赛代次。回合由 `ModeRoomTickPort` 驱动，独立维护小局号、比分、存活名单及截止 tick。行动和引信截止在同 tick 优先。团灭判定要求双方都曾在本回合获得参赛生命且双方仍有成员，单方训练照常计时。 | [SndStartVote](src/main/java/com/cdp/codpattern/snd/room/SndStartVote.java) · [SndRounds](src/main/java/com/cdp/codpattern/snd/room/SndRounds.java) |
| 配装与观战 | 换局发装前结束旧改装会话、登记回合库存，再用本体发放最后选定的背包。战斗中预选下回合背包，配件预览请求由服务端限制。阵亡、迟进和重进时先进入受限观战。 | [SndRounds](src/main/java/com/cdp/codpattern/snd/room/SndRounds.java) · [RefitRequestMixin](src/main/java/com/cdp/codpattern/snd/mixin/RefitRequestMixin.java) · [SndSpectators](src/main/java/com/cdp/codpattern/snd/room/SndSpectators.java) |
| 炸弹输入与同步 | 客户端发送房间、比赛代次、回合、输入序号与操作意图，服务端持有目标、位置和进度。安拆有 2 tick 松键容错，超出合法条件立即取消。丢包复用已有掉落和拾取流程。HUD 按接收者读取快照，未安装的位置和持包人身份仅对攻方可见。 | [SndBomb](src/main/java/com/cdp/codpattern/snd/room/SndBomb.java) · [SndBombNetwork](src/main/java/com/cdp/codpattern/snd/network/SndBombNetwork.java) |
| 地图存储 | 地图定义保存边界、点位与两角坐标。写盘成功后发布新部署版本，编辑过期或保存失败时保留原布局。A、B 的水平范围须互不重叠。包区高度完全落在地图外时阻止开局并保留旧存档供编辑。整场规则从世界配置读取，开局时取一次快照。 | [SndDeployService](src/main/java/com/cdp/codpattern/snd/deploy/SndDeployService.java) · [SndMapStorage](src/main/java/com/cdp/codpattern/snd/storage/SndMapStorage.java) · [SndDeployment](src/main/java/com/cdp/codpattern/snd/storage/SndDeployment.java) · [SndMatchRules](src/main/java/com/cdp/codpattern/snd/SndMatchRules.java) |

## 剩余联机验收

使用独立测试世界和已校验的地图。建立一张分层包点图及另一张用于并行房间的地图。用两个玩家验证换边和跨房，四个玩家验证观战、接包和残局。记录发行包校验值、依赖版本、双方客户端录像或截图及服务器日志。

| 场景 | 操作与通过条件 |
| --- | --- |
| 分层地图 | 在相同 X/Z 分别站到合法层、楼上和楼下。合法层有安包提示并可安装，越界层无提示且按 F 无效。读条中用测试夹具改变高度后应中断，半砖与楼梯的合法站位仍可安装。旧地图从磁盘加载后检查两个角的高度及校验提示。 |
| 主动丢包与键位 | 持包按 G，接包队友能在落点按 F 拾取。安包中按 G，读条和移动锁立即解除。改绑键盘或鼠标后重复一次。与 TaCZ 切换射击模式共键时验证持包优先丢包，未持包可切换射击模式。 |
| 单人开局和跨房 | 分别从安全地面、浮空及水中加入房间，确认返回路径。单人准备并全票通过后打完一个回合。换入另一房间前分别取消一次并完成一次，记录投票、装备、视角和位置恢复。 |
| 真实断线与接包 | 持包者在合法位置断线时队友可接包。越界后断线时炸弹回到取包点。原持包人重连后等待下一回合，检查队伍身份、恢复状态和唯一炸弹。 |
| 默认决胜局 | 两队打到 5 比 5，核对第 4、7、10 回合换边及第 11 回合沿用攻守。记录决胜局结束原因、最终战绩、退回候场及同图再开。 |
| 截止与重开 | 用测试夹具分别在行动或引信到期前一 tick 及同 tick 完成操作，检查截止优先和单次计分。在准备发装时强制结束并重开，检查旧场次请求被拒且新场次可正常进行。 |
| 配装与投掷物 | 在战斗中消耗弹药后预选另一套配装，检查本局余弹和下局发放。在允许和禁用可选投掷物的配置下各测一局。带着配件预览跨回合或强制结束，检查旧界面关闭后装备仍与当前回合或房间一致。 |
| 并行房间与正式专服 | 两间爆破房同时运行，其中一间安包后强制结束，核对另一房的装备、比分、时钟和目标。使用重混淆 JAR 在独立安装和与僵尸附属共装的专服上复验，分别记录新世界及升级存档结果。 |

## 已完成阶段的历史证据

- **0.1.0** 在 CodPattern 0.8.18b 上验证附属加载、建图、进退房、空房释放与冷启动读图。首版测试用管理员命令建图，现行方式见 README 的部署工具说明。旧生产日志位于 `build/production-smoke/run-2/console.log`，冷启动日志位于 `build/stage1-client-restart.log`。
- **0.3.0–0.4.0** 覆盖 A 点引爆、B 点拆除、唯一炸弹、短松键续读与 C4 第一人称安装动画。0.3.0 独立专服和与 CDPZ 0.2.7b 共装均通过 9 项正式服测试。共装复验使用已有世界，新世界初始化缺陷记录在历史验收。真人客户端配合服务端合成对手确认基本流程。
- **0.7.10b–0.7.18b** 先后加入包区地面边框、统一结算、半砖与楼梯安包、公共武器栏与开局、浮空和水中进房及换房。各版本变更与已有证据见更新日志。
