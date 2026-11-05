# AEGIS C4 源素材

`AEGIS_04_an.bbmodel` 是用户提供的原始工程副本，来源为 `E:/blenderMCproject/exports/aegis_04/AEGIS_04_an.bbmodel`。这两个原始文件均未修改。

原文件 SHA256：`ee3f09e7d4fa35f8786b1559d31be699a338bc14ba629666e996bdab526ddf7e`。

后续编辑使用 [AEGIS_04_idle_view.bbmodel](AEGIS_04_idle_view.bbmodel)。该工作副本保留原有模型、贴图和全部动画，额外增加独立的 `positioning → idle_view` 定位组，以及组内的 `idle_view_preview` 预览相机。

## 调整第一人称机位

1. 在 Blockbench 打开上述工作副本，在编辑模式选中 `positioning` 下的 **`idle_view` 分组**。移动和旋转该分组来调整观察位置、远近与俯仰。当前枢轴为 `[0, 22.75146, 36.14992]`，旋转为 `[3, 0, 0]`；父组 `positioning` 位于 `[0, 2, -4]`。这些是用户最新保存的机位，转换与游戏渲染会正确累计父子定位关系。
2. 安装 Cameras 插件后，可选中组内 `idle_view_preview`，使用 **Link Camera to Preview** 预览构图。预览相机为 FOV 70、16:9。调整定位组本身，预览相机会随组移动；单独移动预览相机不会改变游戏机位。
3. `idle_view` 只读取编辑模式的静态位置和旋转。原 `root`、双手及 `use` 动画继续负责安装动作；不要给定位组制作动画关键帧。
4. 保存后，在附属项目根目录运行 `python tools/convert_aegis.py`，再构建或更新游戏资源。转换器读取此工作副本，自动忽略预览相机；游戏不依赖 Cameras 插件。

只有安包动画使用此定位组。拆包保留普通手持显示和 HUD 读条，不播放第一人称 C4 动画。安包、拆包完成时保持玩家当前朝向；安包的收回效果只移动手持模型。物品栏、普通手持和地面模型仍采用各自的展示位置。第一人称渲染会读定位组的静态逆变换，旧资源缺少定位组时才回退默认机位。

## 转换资源

在项目根目录运行 `python tools/convert_aegis.py` 可重建游戏资源，无额外 Python 依赖。转换保留 332 个立方体、24 个网格、39 个原有骨骼与 2 个新增定位组、两张嵌入贴图；其中两只预览手臂只在第一人称安装期间显示。`use` 动画长 4.9 秒，Bezier 曲线以每秒 200 个采样点烘焙，LED 的离散切换单独保留。

生成资源位于 `src/main/resources/assets/codpattern_snd/models/c4/` 与 `textures/item/`，需与源工程和转换工具一起更新。运行时只加载生成资源。
