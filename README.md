# 原版亡者 · 尸身内容包

服务端通过 `UndeadContent.bundle()` 取得 `meridian_undead:corpse@1`。安装包内的类人组索引将该模板加入 `human:humanoid`。身体结构来自 `human:adult@1`，腹部的尸丹与任脉相连。

## 构建与测试

不需要维护者用的 kz 脚本。装好 JDK 25，把 [Kizuna-Meridian-Mod-Framework](https://github.com/Kizunad/Kizuna-Meridian-Mod-Framework) 和本仓克隆到同一个目录，在本仓目录运行：

```sh
python3 ../Kizuna-Meridian-Mod-Framework/scripts/siblings.py
./gradlew test
```

`siblings.py` 克隆缺的兄弟仓，并编好编译时要读的别的仓 JAR。GameTest、客户端验收和提 PR 的约定见[参与开发](https://github.com/Kizunad/Kizuna-Meridian-Mod-Framework/blob/main/CONTRIBUTING.md)。
