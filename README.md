# 新：模拟大都市 · Fabric 移植版

在 Minecraft 里从一座城市核心起步，招募市民、建造住宅和工厂，再用仓库与商店把生产和消费连起来。这是 [New: Sim-U-Kraft](https://github.com/MeteorPointer/New-Simukraft-1.21.1) 的非官方移植版，目前为 **Alpha 测试版**。

**[下载 simukraft-fabric-0.1.0-alpha.46.jar](https://github.com/congguohan-cyber/New-Simukraft-Fabric/releases/download/v0.1.0-alpha.46/simukraft-fabric-0.1.0-alpha.46.jar)** · [版本说明与校验值](https://github.com/congguohan-cyber/New-Simukraft-Fabric/releases/tag/v0.1.0-alpha.46)

本版修复了建筑工在住宅台阶和低屋檐处卡住、下台阶时丢失移动指令，以及病人穿墙入院的问题。诊所现在分别显示预留和已入住的床位，市民抵达病床后才开始治疗。

## 适配与安装

| 组件 | 版本要求 |
| --- | --- |
| Minecraft Java 版 | 仅 **26.1.2**，不支持 Forge 或 NeoForge |
| [Fabric Loader](https://fabricmc.net/use/installer/) | 0.19.5 起 |
| [Fabric API](https://modrinth.com/mod/fabric-api) | 0.148.2 起，选择适配 26.1.2 的文件 |
| Java | 25 起 |

单人实测组合为 Loader 0.19.5、Fabric API 0.148.2+26.1.2 和 Java 25。其他组合尚未逐一验证。

1. 退出游戏，备份世界。首次使用建议先在世界副本中测试。
2. 把上方的 JAR 和 Fabric API 放进目标 Fabric 实例的 `mods` 文件夹。同一模组只保留一个版本，无需另装原版大都市、MCA 或 LDLib2。
3. 进入游戏，用建筑盒和书合成市长指南，从目录查看「怎样增加人口」和「怎样赚到第一笔钱」。放置城市核心后即可建城。按 `F8` 调整城市状态栏，按 `F12` 切换俯视模式。

> 已建城的世界请保留备份。卸载模组无法还原城市数据，尚未验证从原版 NeoForge 世界直接迁移城市。

## 现在能玩什么

- **建城与施工**　12 级城市、领地分区、115 张官方图纸、选址预览、雇工施工、维修与拆迁。施工时右键建筑盒可「查看缺料」，路线受阻后工人会自动重试。
- **市民生活**　250 张市民皮肤、工作动画、迁入、住房、分配工作、家庭与成长、消费、看病和治疗。已移除 NPC 语音，保留音乐和其他音效。
- **产业与交易**　农牧、工厂、钻井、仓储补货、银行、股票交易和跨城市场。

## 已知限制与后续计划

| 当前限制 | 计划完善 |
| --- | --- |
| 已验证三名市民固定占据通道一侧时的绕行 | 补测多名市民同时从相反方向通过狭窄通道 |
| 俯视模式只能移动部分普通单格方块 | 支持整栋建筑搬迁，补齐便携式城市核心和警戒线 |
| 物流靠列表管理，行情用分页数字展示 | 增加物流网络图、K 线图和成交量图 |
| 图纸均可解析，尚未逐栋验证全部业务功能 | 补测复杂建筑、大型城市长时间运行和独立多人服务器 |

伐木工可能误判景观树。建议将伐木工小屋与木屋、景观林相隔 32 格以上。

<details>
<summary>从源码构建与测试（Windows x64）</summary>

准备 Python 3.11、JDK 25 和已下载依赖的 26.1.2 Fabric 客户端。实例目录中需有与目录同名的完整 JSON、客户端 JAR 和 `mods`。脚本使用本地依赖，不启动游戏。请替换示例路径。

```powershell
python build.py --profile "D:\Minecraft\versions\Fabric-26.1.2" --java-home "D:\Java\jdk-25"
```

默认读取游戏根目录下的 `libraries` 和实例内的 `mods/fabric-api-0.148.2+26.1.2.jar`。可用 `--libraries` 指定依赖目录，用 `--fabric-api` 指定 API 文件。脚本在 11 组测试通过后将 JAR 写入 `build/libs/`。

</details>

## 来源与许可

感谢 [MeteorPointer 与原项目贡献者](https://github.com/MeteorPointer/New-Simukraft-1.21.1/graphs/contributors)。本项目以[官方 2.3.1](https://modrinth.com/mod/new-sim-u-kraft/version/yEV2UXRt) 为玩法参考，沿用[上游源码与资源](https://github.com/MeteorPointer/New-Simukraft-1.21.1/tree/444141fc1b975f04d3060d6204adfe3ff6825ade)，改写了 Fabric 注册、交互界面、网络通信和数据保存等部分。当前预发布版本为 `0.1.0-alpha.46`。按 [GPL-3.0-only](LICENSE) 发布。
