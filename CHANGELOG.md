# 更新日志

按版本记录搜索与摧毁附属的改动和验收情况。旧版条目反映当时的规则与配置。当前安装、玩法和地图配置见 [README](README.md)。`build/` 下的路径指向相应版本在本地生成的验收记录。

## 0.7.19b 包点高度和主动丢包（2026-12-07）

- A、B 包区按已保存的两个角点检查玩家脚底的 X、Y、Z。玩家脚底从较低角方块的底面到较高角方块的顶面均有效，需同时满足安全地面与支撑条件。越过高度边界时，安包提示消失、按键无法开始安装，进行中的读条也会取消。同层地板、半砖和楼梯上的有效站位仍可安包。
- 部署面板显示角点的 XYZ，工具的预览框覆盖实际三维选区。旧地图直接读入已保存的角点。若包点高度与地图的活动高度没有交集，「校验部署」会提示管理员重新标记。
- 存活的攻方持包者可按 G 主动丢包，可在「搜索与摧毁模式 → 丢下炸弹」改键。丢包会取消正在进行的安装，其他存活攻方可按交互键拾取。与 TaCZ 切换射击模式共键时，持包期间优先丢包。
- 炸弹输入协议升至 4，客户端和服务端需一起更新。CodPattern 最低版本为 0.9.18b。

开发环境构建成功，20 项 Forge GameTest 全部通过，覆盖包区上下边界、有支撑地面的错层、读条中越界，以及主动丢包后队友接包并完成安装。日志位于 `build/gametest/run/logs/latest.log`。

## 0.7.18b 统一换房（2026-12-04）

- 在模式菜单选择目标房间即可发起换房，3 秒内可取消。水中或浮空时也可进入搜索与摧毁房间。
- CodPattern 最低版本升至 0.9.18b。

## 0.7.17b 首回合开局时序（2026-12-04）

- 接入 CodPattern 的统一开局时序。投票通过后先倒计时 5 秒，再传送到出生点并准备 15 秒。后续回合仍使用 `warmupSeconds`。
- 准备期在客户端扳机入口阻止射击。首回合开场左下角显示地图名和世界时间。
- CodPattern 最低版本升至 0.9.17b。

## 0.7.16b 公共开局申请（2026-12-03）

- 将投票编号和投票时确定的参赛名单绑定到同一比赛代次。补充投票被否决后重新发起、重复确认和最后一名玩家离房时的回归验证。
- CodPattern 最低版本升至 0.9.11b。

## 0.7.15b 房间投票界面（2026-12-02）

- 改用 CodPattern 的房间投票按钮规则，依据当前房间的准备状态决定按钮是否可用及所显示的提示。
- CodPattern 最低版本升至 0.9.8b。

## 0.7.14b 共用装备和回合界面逻辑（2026-12-02）

- 装备栏接入 CodPattern 提供的缩放、弹药显示位置及可读性判定，保留第一人称和队友观战在窄窗口中的布局调整。
- 回合 HUD 接入共用的屏幕效果和本机状态接口。CodPattern 最低版本升至 0.9.7b。

## 0.7.13b 半砖和楼梯安包（2026-11-24）

- 按持包者脚底的实际位置检测支撑并放置 C4。下半砖、楼梯及竖半砖旁有净空的落脚位置可安包。
- 新增部分方块上的完整安拆回归，发行包通过 19 项 Forge 服务端 GameTest。CodPattern 最低版本为 0.9.0b。

## 0.7.12b Modrinth 编译依赖（2026-11-24）

- 构建从 Modrinth Maven 获取 CodPattern 发行包。客户端与服务端接受 CodPattern 0.9.0b 或更高版本，发行验证会核对实际加载的版本。

## 0.7.11b 回合和决胜局结算（2026-11-24）

- 普通回合结算为 6 秒。先显示胜负和原因，再在同一页展开比分与所有参赛队员的累计战绩。
- 决胜局采用团队竞技和前线模式的两页结算，共 12.5 秒，首屏在胜负标题下显示结束原因。

6v6 结算实机记录位于 `build/settlement-250-red/` 和 `build/settlement-250-blue/`。运行 `python scripts/check-result-stages.py build/settlement-250-blue` 可检查普通回合先出标题、决胜局两页切换和小窗口两侧各六行战绩。正式发行包的服务端测试结果位于 `build/production-smoke/run-settlement-250-release/result.json`。

## 0.7.10b 包区地面边框（2026-11-24）

- 按部署范围绘制 A、B 包区地面边框。边框颜色和显示的包区随攻守身份和炸弹安装状态切换，被墙壁或楼板遮挡的线段会隐藏。
- 适配 CodPattern 0.9.0b。完成 26 个客户端截图场景和 18 项正式发行包服务端 GameTest。

## 0.7.9b 开局、C4 提醒与回合结算

投票通过到黑屏传送前可以移动。安装完成时守方收到一次提醒，拆除开始时在 C4 位置播放拆除音。队友沿用内置团队竞技的浅蓝色名字与白色轮廓。普通回合与决胜回合都在判胜 40 tick 后显示结算原因。

发行包通过 18 项独立 Forge 服务端 GameTest，记录见 `build/production-smoke/run-combined-079b/result.json`。客户端的开局、安拆音效、隔墙描边、普通回合及整场结算分别在 `build/opening-round-079b/`、`build/c4-release-079b-vote/`、`build/snd-teammate-outline/`、`build/round-reasons-079b-recheck/` 和 `build/match-reason-079b/` 留有对应测试结果及截图。

## 0.7.8b C4 倒计时音效

C4 安装后，倒计时滴声从包体的实际位置响起，在 32 格内随距离衰减。慢滴和完整录音均以 90% 音量播放，受客户端「方块」音量控制。拆除、爆炸、回合结束或退房时停播。

音效使用提供的 `c4.ogg`，保留原录音的滴声节奏，混为单声道并提升 12 dB。默认 45 秒引信先播放慢速滴声，在最后约 38.91 秒接入完整录音。较短的引信或中途进入时，从与剩余时间对应的位置播放。

客户端音频检查目录为 `build/c4-countdown-check/`，正式发行包 GameTest 结果路径为 `build/production-smoke/run-c4-countdown-078b/result.json`。

## 0.7.7b 方形目标标识与敌我配色

包点和 C4 在 1280×720 画面下约为 49 像素见方，目标名居上，动作居下。两行布局取代原先的距离行。比分和结算继续按真实队伍记分，换边后也从观看者视角显示友蓝敌红。

19 个中文客户端标识场景及像素检查见 `build/square-markers-compact/`。红队视角的比分、存活人数和击杀播报截图在 `build/hud-relative-colors-red-v2/`，两队视角的整场结算截图在 `build/relative-final-red/` 和 `build/relative-final-blue-verified/`。正式 JAR 的服务端 GameTest 结果见 `build/production-smoke/run-square-markers-compact-077b/result.json`。

## 0.7.6b 攻方全灭后的 C4 视角

A 或 B 点的炸弹已安装、进攻方最后一人被淘汰时，已在观战的攻方队员自动切到 C4。最后阵亡的队员在死亡镜头结束后切入同一包点。镜头固定朝向炸弹，左上角显示包点和引信倒计时；拆除或爆炸后转入正常结算。客户端和服务端需一起更新到 0.7.6b。

中文客户端实测记录在 `build/c4-camera-release-076b/`，含 B 点 C4 镜头和未安包时的黑屏对照截图。正式包通过 18 项服务端 GameTest，覆盖安包后攻方全灭、观战退房、爆炸、拆除和下一回合恢复；结果见 `build/production-smoke/run-c4-camera-release-076b/result.json`。

## 0.7.5b 整场结算

决胜回合结束后依次显示本队胜负和双方最终胜局数、胜队 MVP 与败队 SVP，以及双方出场队员的击杀、阵亡和最高连杀。最佳队员优先看 K/D，再比较击杀和最高连杀。此前出场后离房的队员也计入全场战绩。三页结束后自动返回候场。

该版本的新世界使用 `[match].matchResultSeconds` 配置，默认 15 秒，每页 5 秒。

红方胜利和蓝方阵亡后看到失败的实机记录分别在 `build/match-result-final-red-075b/` 与 `build/match-result-075b-blue/`。两次 2v2 测试都打完三个回合，以红方 2:1 结束并返回候场。正式发行包通过 17 项服务端 GameTest，见 `build/production-smoke/run-match-result-final-075b/result.json`。

## 0.7.4b 阵亡提示音

阵亡播报使用与开局提示相同的清脆音色。每次有效淘汰仅播放一次，队友为低音（0.75 倍音高），敌人为高音（1.5 倍音高）。服务端随击杀播报告知各听者所属队伍，客户端以完整音量播放，音量不随镜头位置衰减。客户端和服务端需一起更新到 0.7.4b。

客户端实测记录 `build/death-cues-074b/result.json` 包含真实致命伤、敌我提示音的 OpenAL 播放声道、解码素材和音高，以及本人阵亡的静音检查。正式包的 17 项服务端 GameTest 全部通过，见 `build/production-smoke/run-death-cues-074b/result.json`。

## 0.7.3b 已安装 C4 的呼吸效果

A 或 B 点安装成功后，两队人数栏中央的 C4 字标变为橙色。在引信倒计时期间，字标每 1.4 秒放大、变亮一次，再平滑回落。安装读条期间仍显示静止的灰色字标。

蓝方客户端的 20 帧实测截图位于 `build/hud-c4-pulse-073b/screenshots/`。可用 `python scripts/check-survivor-hud.py build/hud-c4-pulse-073b --require-pulse` 复核周期、字号和亮度。发行包已通过全部 17 项服务端测试。

## 0.7.2b 呼吸回血

爆破沿用内置团队竞技和前线的呼吸回血。行动阶段（含炸弹引信倒计时），存活队员受伤后默认等待 **6 秒（120 tick）**，随后以每秒 **2.5 颗心（5 点生命值）** 的速度恢复至满血。再次受到有效伤害会重新计时，队友命中不会打断回血。淘汰、退房或回合结束时清除计时。

服务器沿用本体当前世界 `serverconfig/codpattern/maps/builtin/rules/config.json` 的 `combatRegenDelayTicks`（等待 tick 数）和 `combatRegenHalfHeartsPerSecond`（每秒恢复的半心数）。

同一发行包在新建世界和从 0.7.1b 升级的测试世界中均通过 17 项 Forge 服务端 GameTest。回血用例逐 tick 检查实际血量，覆盖友伤、再次受伤、满血、观战和下一回合。记录位于 `build/production-smoke/run-combat-regen-final-fresh-072b/result.json` 和 `build/production-smoke/run-combat-regen-final-upgrade-072b/result.json`。

## 0.7.1b 对局伤害与敌方血条

每回合开战时清除参战玩家残留的免伤状态，退房时恢复入房前的设置。友军命中会在受伤冷却开始前被拦截，敌人紧接着命中时可以正常造成伤害。

对局中保留队友头顶名字，隐藏敌方头顶 ID。敌方血条沿用内置团队竞技的红色样式，瞄到可见的敌人时显示，敌人进入掩体后立即隐藏。观战队友时按所跟随队友的视角判断。

发行包通过 16 项正式服务端 GameTest。双向近战、AK 与 M4 对射、友伤、半血显示和墙后隐藏的客户端验收记录见 `build/pvp-id-health/result.json`。

## 0.7.0b 开始投票与目标标记

全员准备后由玩家手动发起投票，每位房员都同意才进入倒计时。单人训练沿用相同流程。进入首回合时播放一次开场提示，第二回合起直接进入普通准备。实机开局、黑屏期间经 Esc 换包并领取配装的记录在 `build/start-vote-opening/result.json`。攻守两侧的远距离标记对照截图在 `build/objective-marker-render/screenshots/`。

## 0.6.6b 部署工具

部署面板靠左显示，地图边界、出生点、取包点和 A/B 区都可以直接在露出的场景内标记。编辑已有地图时，面板列出五个必填项的配置进度，结束传送点为可选项。标记先进入草稿，点击「保存标记」后才更新地图。

中文客户端验证了直接选两角建新图、设置守方出生点，以及在 320×240 界面载入旧图、更改结束传送点并写盘。截图保存在 `build/deployment-workflow/screenshots/`，实机记录见 `build/deployment-workflow/result.json`。正式发行包通过 14 项服务端 GameTest，记录见 `build/production-smoke/run-deploy-tool-066b/result.json`。

## 0.6.5b 模式更名

中文版大厅、房间、部署工具和按键设置统一显示「搜索与摧毁」。已有地图仍使用 `searchanddestroy` 目录。

## 0.6.4b 回合结算与阵亡提示（2026-11-06）

大厅悬停「爆破」时，按其他模式相同的方式显示手绘 C4 封面。回合结束动画只显示本队胜负、下一回合倒计时，以及需要时的换边提示。

中文版 2v2 实机探针（一名实际客户端、三名合成玩家）记录在 `build/round-result-animation/result.json`：三个回合都显示 3、2、1；阵亡玩家从全黑切到失败小结时首帧即可看到场景；第 3 回合提示换边，第 4 回合实际更换攻守。音效引擎收到的敌方阵亡音高为 1.5，队友阵亡为 0.75，本人阵亡没有额外提示。回合结算动图为 `build/round-result-animation/round-summary.gif`。正式发行包通过全部 14 项服务端 GameTest，记录在 `build/production-smoke/run-round-splash-cover-064b/result.json`。

## 0.6.3b 枪卡与投掷物（2026-11-06）

右下枪卡跟随僵尸模式的缩放规则，最大占屏宽的 30%、屏高的 20%。弹匣和备弹数字采用相同的阴影偏移。枪卡上方的投掷物图标宽、高均增至原来的两倍，右侧数字继续显示剩余数量。

GUI 缩放 2 的实机对照图在 `build/hud-align-063b-blue/hud-card-before-after.png`。窗口过小而备弹数字难以辨认时，本人视角使用 TaCZ 的紧凑显示，观战视角显示所跟随队友的枪图、弹药和投掷物。640 × 480 的观战截图保存在 `build/hud-align-063b-stock/screenshots/`。正式发行包通过 14 项服务端 GameTest，记录在 `build/production-smoke/run-gun-align-063b/result.json`。

## 0.6.2b 队员和 C4 图标（2026-11-06）

队员图标简化为头和双肩组成的对称半身剪影。中央的 C4 只显示「C4」字样，安装后字标变为橙色。比分栏标题为「胜局」，行动时只标「进攻方」或「防守方」。回合计时、安装后的引信倒计时和击杀播报照常显示。

中文实机截图在 `build/hud-copy-062b-red/` 与 `build/hud-copy-062b-blue/`。在 1280 × 720、GUI 缩放 2 下，爆破与僵尸模式的枪卡都是 384 × 100 像素，枪卡对照图保存在蓝方目录的 `hud-card-comparison.png`。小窗口下两者采用不同的最小宽度。正式包通过全部 14 项服务端 GameTest，记录在 `build/production-smoke/run-mini-062b-copy/result.json`。

## 0.6.1b 存活队员（2026-11-06）

胜局和击杀播报仍在左上。行动阶段在屏幕距顶部 22% 处显示本回合实际出场的队员，每人一个对称剪影，己方在左、敌方在右。战术核心为红色，特别小组为蓝色；攻守互换不改变阵营色。减员后对应的一格由阵营色变白，图标下方亮起约一秒的当前人数（例如 `2 V 1`）。两队中间的 C4 标识平时为中性色，安装后变橙。

阵亡或掉线会保留本回合的白色人形，中途加入的玩家从下一回合开始占位。死亡镜头隐藏人数，跟随队友后恢复；若炸弹已安装且回合继续，即使攻方全灭也保留人数条。进入回合结算时收起。

红、蓝阵营的中文实机验收分别使用 `build/hud-silhouettes-red/`、`build/hud-silhouettes-blue/`。两个目录都保留原始客户端截图，运行 `python scripts/check-survivor-hud.py build/hud-silhouettes-red`（或将路径换成蓝方）可检查人形位置和颜色、人数提示及 C4 状态。发行包的正式 Forge 服务端测试通过 14/14，记录在 `build/production-smoke/run-silhouettes-061b/result.json`。

## 0.6.0b 对局 HUD（2026-11-06）

左上角按内置模式排列战术核心与特别小组，主数字是各阵营赢下的回合数，行动时也显示各自的存活人数。下方显示回合、剩余时间、炸弹状态和本房击杀播报。左下角显示队伍、攻守身份、玩家名和血条。

右下角沿用僵尸模式枪卡的枪图、弹匣、备弹和射击模式布局，卡片使用中性背景。两个投掷槽仅显示小图标和实际剩余数量，在卡片上方右对齐。第一人称观战显示当前队友的武器与投掷物，死亡镜头仍只显示击杀者。新增房间击杀播报通道，客户端和服务端需同时更新。

0.6.0 中文实机验收使用一名实际客户端和三名合成玩家完成 2v2 对局。首次淘汰产生一条击杀播报，胜局为 0:0；赢下回合后变为 1:0。换枪、投掷物耗尽、窄屏布局、切换到队友的 M4 和 4/1 投掷槽、通过房间退房请求恢复原版 HUD 均通过。结果与截图位于 `build/hud-ui-factions/`，独立探针由 `scripts/hud-smoke.init.gradle` 加载。

0.6.0 发行 JAR 在正式 Forge/SRG 服务端通过全部 14 项 GameTest，记录为 `build/production-smoke/run-hud-060-factions/result.json`。该验收包的 SHA256 为 `26DE49C175385EA33C156624BF96A516662FF4BCD68E470E1E1CA22C8D286727`。

0.6.0b 是此次对局 HUD 的版本标识更新。新版发行包的 SHA256 见 `build/libs/codpattern-snd-0.6.0b.jar.sha256`。

## 0.5.0 死亡镜头与队友观战（2026-11-06）

新增独立观战网络通道，客户端与服务端需同时更新。死亡后的 2 秒固定镜头和 2 秒加速渐黑不会启动本体 TDM 的复活倒计时；黑屏确认与服务端最短 80 tick 同时满足才允许跟随队友。观战输入校验场次、回合、会话及递增序号，旧请求无法切换新回合的镜头。安包提示与实际安装使用相同的服务端资格判定，进入或离开有效位置时当 tick 更新。

渐黑使用三次加速曲线，前段更缓、末段加速；「击杀者」文字始终位于遮罩上方，背景完全变黑时仍可见，切到队友后移除。死亡过渡隐藏回合倒计时、炸弹位置提示、实体名牌、旁观操作提示和成就弹出提示。

可通过 `-I scripts/spectator-check.init.gradle runGameTestServer` 在独立测试世界运行全部 14 项回归。客户端探针使用独立 sourceSet，不打入发行包。

开发环境 **14/14 GameTest** 通过，日志为 `build/spectator-final-check.log`；正式 Forge/SRG 服务端 **14/14 通过、退出码 0**，记录为 `build/production-smoke/run-spectator-050-release/result.json`。覆盖死亡 80 tick 与全黑确认双门槛、旧请求拒绝、同队切换、死亡/离房补位、下一回合和结束清理，以及死亡前已排队的 TaCZ 连发在死亡/观战期间被逐发拦截、开战后恢复。

最终中文客户端结果 `build/spectator-ui-final/result.json` 为 `success=true`，日志为 `build/spectator-release-client.log`。使用一名实际客户端、两名合成队友和一名合成击杀者，经过真实输入和网络路径验证 G 键安包提示、三次渐黑、击杀者文字顶层、黑屏确认先于跟随、左右切人、F5/潜行锁定、目标阵亡补位、无队友黑屏、菜单显示及下一回合按键恢复。截图保存在该目录的 `screenshots/`；实际渲染镜头与所选队友眼睛位置的偏差小于 0.000001 格，文字矩形以外的全黑帧逐像素为 RGB 零。这不替代多名真人联机验收。

最终 JAR 的 SHA256 为 `1F87CE6FB757D05D6CE12A52492630E511E4CCDF9516D465F2A7350A6D36F854`，同目录附 `.jar.sha256`。正式服务端验收后仅补充了客户端遮罩深度清理，并通过上述客户端复验；服务端类及其余打包资源与正式验收包逐字节一致，记录为 `build/spectator-release-equivalence.json`。复现客户端检查：先运行 `python scripts/prepare-c4-smoke.py <新的目录名>` 复制已关闭的部署仪测试世界，再用 `-I scripts/spectator-smoke.init.gradle -PspectatorSmokeDir=build/<目录名> runClient` 启动独立探针。

## 0.4.1 包区与安拆移动规则（2026-11-06）

部署工具改名为“爆破模式部署工具”。A/B 包区按两个角点的 X/Z 范围判定，忽略角点高度；地图自身的三维边界和安全落点要求保留。历史配置沿用 X/Z 范围，若旧 A/B 只靠高度分隔且水平重叠，需要重新划区。

拆包只按水平圆形半径 1.5 格、垂直高度差 2.5 格判定，两项均含边界；不检查遮挡、安全地面、浮空、卡墙或趴伏姿态，仍保留回合、身份、存活和地图范围等基本资格限制。拾包维持原有三维 2.5 格范围及无遮挡检查。安拆和未满 2 tick 的松键容错内直接阻止输入与物理位移，允许转动视角；死亡、失效或完成后解除。

按 F 发出交互请求时客户端先暂停移动预测，收到服务端确认后由实际安拆状态决定是否继续禁止移动；拾包和无效请求收到确认即恢复。服务端即时同步开始与结束状态，并避免合法空中拆包触发原版浮空误踢。输入协议升级为 **3**，客户端和服务端需同时更新到本版。

构建及开发环境 **11/11 GameTest** 通过，日志为 `build/bomb-rules-final-check.log`；最终发行 JAR 在正式 Forge/SRG 服务端同样 **11/11 通过、退出码 0**，记录为 `build/production-smoke/run-bomb-rules-041/result.json`。覆盖地板包区、水平/垂直距离边界、隔墙/卡墙/趴伏/空中拆包、安拆移动包与物理位移阻止、2 tick 松键缓冲和超过 80 tick 的浮空误踢回归。

客户端移动层实测记录为 `build/bomb-rules-client/result.json`，`success=true`。通过实际 F 键及网络通道验证请求确认前禁止移动、安拆期间水平/垂直位移被阻止且视角可转、取消和完成后恢复移动；使用一名真实客户端配合一名合成对手。发行 JAR 的 SHA256 为 `0E091EDEE365230E4E915CC1C9A1B3AF50330AA9BCF4C602ADB9562E180CD56E`，同目录附 `.jar.sha256`。

## 0.3.2 松手容错调整（2026-11-06）

安拆操作松开交互键后，读条在 2 tick 容错内继续推进并可完成；容错内重按保留原开始时间，满 2 tick 才取消清零。重复释放或续按消息不会延长容错。越界、换栏、打开界面、失焦、阵亡和离房仍立即取消，计时截止优先于同 tick 的目标完成。

构建与 **9/9 开发环境 GameTest** 已通过，日志为 `build/release-grace-check.log`。安包、拆包分别验证了松开第 1 tick 进度继续、重按续上、连续松开 2 tick 清零、重复消息不延期、恰好到期重按从零，以及最后 1 tick 松手后仍可完成。立即取消、阵亡、退房、换栏、越界和原行动/引信到期优先的规则也通过回归。

相同发行 JAR 在正式 SRG 独立服务端也为 **9/9 通过、退出码 0**，结果位于 `build/production-smoke/run-release-grace-plain/result.json`。

真实客户端结果 `build/bomb-ui-grace-final/result.json` 为 `success=true`，启动日志为 `build/release-grace-final-client.log`。安包和拆包分别经过正式 F 键输入与网络通道，确认短松重按的操作开始时间保持不变、长松在服务端 2 tick 截止时取消；打开界面会实际发送立即取消消息，松键后再开界面会依次发送释放和取消。取消消息通过测试专用的只读网络观察器核对，不混用客户端与服务端时钟判断是否早于截止。

客户端使用正式的安装 5 秒、拆除 5 秒、引信 45 秒，只将准备缩为 1 秒。两场分别完成 A 点安装、攻方阵亡后爆炸获胜及 B 点拆除获胜，随后恢复候场并通过界面退房；全部 196 个场地方块保持不变。验证使用一名实际客户端配合合成对手，生产源码与上述发行包一致。

本版输入协议升为 2，客户端和服务端需要一起更新。发行 JAR 的 SHA256 为 `CB6AD4333845D1ADDDE081334997C9703D7EF0E8F0BFF33EFEA3F100F3E5D3B7`，同目录提供 `.jar.sha256`。下方 0.3.1 和 0.3.0 记录属于各自版本的历史验收。

## 0.3.1 拆包时间调整（2026-11-05）

默认拆包从 7 秒改为 **5 秒（100 tick）**，安装仍为 5 秒，引信仍为 45 秒。构建和已有 **9/9 Forge GameTest** 全部通过，默认时间断言同步为 5/5/45。测试使用新建的 `build/gametest-defuse5/run` 世界，日志为 `build/defuse5-check.log`。

`codpattern-snd-0.3.1.jar` 的 SHA256 为 `977E2E12568A1AB035442F751F0B6FAA1B4882C77CB8C66DBF8AD3C233F5317A`，同目录提供 `.jar.sha256`。本次为配置默认值调整；正式 SRG 共装与真实客户端的完整流程记录保留在下方 0.3.0 历史验收中。

## 0.3.0 第三阶段历史验收（2026-11-05）

以下表格和客户端记录均属于 **0.3.0** 的历史验收，不代表后续版本的验收结果。0.3.0 最终构建与三组服务器验收全部通过，以下两组正式环境使用同一发行 JAR：

| 0.3.0 环境 | 结果 | 记录 |
| --- | --- | --- |
| 开发环境构建与 Forge GameTest | 9/9，构建成功 | `build/bomb-final-check.log` |
| 正式 SRG：CodPattern＋爆破 | 9/9，退出码 0 | `build/production-smoke/run-bomb-final-plain/result.json` |
| 正式 SRG：CodPattern＋爆破＋CDPZ 0.2.7b | 9/9，退出码 0 | `build/production-smoke/run-bomb-final-cdpz/result.json` |

CDPZ 组沿用已生成世界，保留原 0.2.1 配置以验证新规则项的自动补全。新世界初始化的 CDPZ 既有问题仍见下方历史记录。最终 `codpattern-snd-0.3.0.jar` 的 SHA256 为 `E12740A375DF53EDED5A81FFA501819D579288ED484315ABA4439F8BB1C1A842`，同目录提供 `.jar.sha256` 校验文件。

0.3.0 保留原 6 项测试，新增 3 项炸弹 GameTest。覆盖抢包唯一、非攻方与遮挡拾取拒绝、阵亡/退房/断线掉包、越界回收、守方隐藏信息、A/B 安拆、松手/换栏/越界/心跳丢失中断，以及安拆期间射击与投掷禁止、正常伤害仍然有效。

计时测试使用真实服务器 tick，覆盖安包后攻方全灭仍继续引信、行动或引信恰好到期优先、旧代次/旧回合/旧序号拒绝、结束清理、下一回合新炸弹和只记一分。默认安装 5 秒、拆除 7 秒、引信 45 秒也有断言。

验收期间发现旧 GameTest 逐项修改配置会触发 Forge 文件监听器异步重载，影响其他测试的准备与行动时间。现已仅在测试夹具中改用内存配置，取完本场规则快照立即还原；生产规则代码不变，运行前后的世界规则文件校验一致。

真实客户端最终记录位于 `build/bomb-ui-marker/result.json`，`success=true`。玩家通过大厅加入、选队和准备，F 输入经正式客户端逻辑和网络包完成拾取、取消安装并重新安装 A 点；唯一攻方阵亡后仍等到爆炸并取得红队 1 分。第二场改为蓝队，F 拆除 B 点取得蓝队 1 分。两场均回到候场并通过界面退房，全部 196 个场地方块未改变。

客户端复验也修正了近距离目标文字过大遮挡视线的问题。最终截图位于 `build/bomb-ui-marker/screenshots/`，包括 `snd-bomb-plant-progress.png`、`snd-bomb-spectator-fuse.png`、`snd-bomb-explosion-result.png` 和 `snd-bomb-defuse-result.png`。

客户端测试使用一名实际 Minecraft 客户端和一名服务端合成玩家，安装/拆除/引信在独立测试世界缩短为 2/3/12 秒，以检查完整输入和结算链路；0.3.0 当时的正式默认值为 5/7/45 秒。这不等同于真人 2v2、真实网络掉线或多房间联机验收。

## 0.2.1 准备阶段验收（2026-11-05）

构建和开发环境 **6/6** 测试通过，日志为 `build/warmup-check.log`。新增测试使用正常服务器时钟，验证每场首次 300 tick、后续 100 tick，准备期选包用于本回合，实际 TaCZ 射击入口与原版投掷入口拒绝、伤害拒绝、位置/速度恢复，以及开战、取消、退房后解除限制。

正式 SRG 环境的独立与 CDPZ 同装两组均 **6/6 通过、退出码 0**，结果位于 `build/production-smoke/run-warmup-release-plain/result.json` 和 `run-warmup-release-cdpz/result.json`。CDPZ 组使用已生成世界，原有新世界初始化问题见下方记录。

真实客户端验证 `build/warmup-ui/result.json` 为 `success=true`，确认 15 秒首次准备 HUD、客户端开火/投掷/移动限制，以及普通选包请求在准备期间被服务端接受、选择的背包在第一回合开战时发放。最终 JAR 的 SHA256 为 `5A12DD541AEECAA6AD027935F3539751AE30919B8A47E1213F2B9C0B824720AB`。

## 0.2.0 第二阶段验收记录

2026-11-04 的开发环境构建与 5 项 GameTest 已通过，日志在 `build/stage2-final-check.log`。用例实际推进服务器 tick，覆盖完整 6 胜、第 4 回合换边、选包下回合生效、阵亡和队友视角、迟进和重进、准备取消、超时、空队退赛、正常/强制结束以及安全落点修复后的恢复重试。候场可打开真实 TaCZ 枪械改装，战斗期同一请求被服务端拒绝。

两轮真实客户端结果分别在 `build/stage2-ui/result.json` 和 `build/stage2-ui-final/result.json`。第一轮用部署仪和界面完成建图、所有必要点位、换队及两次进退房；第二轮冷加载已保存地图，经真实准备按钮进入预热与实战，确认领取 TaCZ 枪械、橙色 HUD、强制结束和退房。第二轮对手由测试夹具创建，不等同于双人或 2v2 真人联机验收。模式卡片和 HUD 截图在第二轮的 `screenshots` 目录。当时的 0.2.0 最终发布包与实机验证包的生产类和资源逐字节相同，后续仅修改测试场地及失败诊断。

正式 Forge/SRG 运行环境的两组最终结果均为 **5/5 通过、退出码 0**，分别保存到 `build/production-smoke/run-stage2-release-plain/` 与 `run-stage2-release-cdpz/`，由各目录的 `result.json` 记录通过数、退出码、依赖版本和 SHA256。CDPZ 组使用原失败测试世界的独立副本复验。

最终 `codpattern-snd-0.2.0.jar` 的 SHA256 为 `8F2E9296F94E55AD2E6E569EADA822495333AF361ABF1A1C5DB401234EA1B2BB`。

同装验收曾因地下自然熔岩流入测试场地而让结束传送进入待恢复状态。现场日志证实退出点脚部为熔岩，安全恢复正确拒绝；现已封闭测试场地，生产恢复规则未放宽。另发现 **CDPZ 0.2.7b 的新世界加载缺陷仍待单独修复**：预加载阶段生成掉落物时，`ZombiesAreaProtectionContributor` 会在 FPSMCore 初始化前访问地图表，可能报 `FPSM core not initialized`。记录见 `build/production-smoke/run-stage2-cdpz-repeat/console.log`。此次没有修改本体或 CDPZ 源码。

## 0.1.0 首个可进房版本（2026-11-04）

独立附属在 CodPattern 0.8.18b、Forge 47.4.0 和 TaCZ 1.1.8-hotfix2 下验证建图存档、冷启动读图、大厅人数、分队、切队、退出和重新加入。早期工具与测试结果见 [开发计划](PLAN.md) 中的阶段 1 验收记录。
