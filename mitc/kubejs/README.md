# kubejs/（命名空间约定）

本目录放置与 `mitc` 模组配套的 KubeJS 侧内容，**新增/魔改内容的命名空间统一为 `mitck`**：

- 资源：`kubejs/assets/mitck/...`（lang、textures、models、shaders 等）
- 数据：`kubejs/data/mitck/...`（recipe、loot_table、tags、advancement 等）
- 脚本里注册的配方 / 物品 / 方块的 ID：`mitck:<path>`（例如 `.id('mitck:deploying_xxx')`）

不要把自己的内容写进 `minecraft`、`kubejs` 或其他模组（`create`、`aeronautics` 等）的命名空间；
引用/覆盖他人内容时保持其原命名空间不变。

当前整合包实例中已经落地的约定：
- `kubejs/server_scripts/customrecipegui/generated/*.js` 的 20 个配方均带 `.id('mitck:<脚本名>')`
- `kubejs/assets/mitck/textures/qq20260523-172701.png`（FTB Quests 使用的贴图）
