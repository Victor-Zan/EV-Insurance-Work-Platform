# 云端已部署改动汇总（2026-11-29）

## 本分支与线上版本

本分支 `codex/cloud-deployment-sync-20261129` 从已上线的管理端提交 `6054f7d38f68566b446615972ba96771d535e4c8` 创建，包含截至该提交的完整源码和提交历史，并补充本次部署核对记录。此前界面修改已同步至 main，本次只新增汇总记录，不再次修改 main 或发布网站。

| 组成 | 本次读取的线上版本 | 含义 |
| --- | --- | --- |
| 管理端完整发布基线 | `02b0a40bb3381029787ef5a918cec14b3995828b` | 与后端、H5 一起发布的版本 |
| 管理端当前静态补丁 | `6054f7d38f68566b446615972ba96771d535e4c8` | 已包含下表全部界面精简和名称搜索改动 |
| 后端发布状态 current | `02b0a40bb3381029787ef5a918cec14b3995828b` | 静态页面更新没有伪装成后端更新 |
| 移动网页版 H5 | `02b0a40bb3381029787ef5a918cec14b3995828b` | 车主端与维修网点端，部署在 `/mobile/` |
| 上一完整发布 | `a1a278ec7ea28a45a15370f28fd3a369cc17ec01` | 完整发布状态中的 previous |

当前统一入口为 `https://106.55.251.21/login`，H5 直接入口为 `https://106.55.251.21/mobile/login`。管理端 build-info 同时记录完整发布基线和 frontendPatch，两者不同是本次静态发布方式的真实状态。

## 11 月 29 日已上线修改清单

| 提交 | 修改内容 | 主要源码 |
| --- | --- | --- |
| `962b94b` | 删除统一登录页底部重复的“车主 / 维修网点登录入口”，继续使用已有统一账号登录和角色分流 | `admin-web/src/views/LoginView.vue` |
| `c985549` | 手动补充门店表单删除“更多城市”，当时城市目录一次完整读取；统一控件高度与底部对齐 | `admin-web/src/features/materials/PublicWorkshopPanel.vue` |
| `0b4e934` | 停车位置删除“加载更多城市”，城市目录一次读取；搜索按钮与城市、区县和地址控件同行对齐，窄屏适配 | `admin-web/src/features/materials/ParkingLocationPanel.vue` |
| `04efe5b` | 主页面不再重复显示“已导入网点与人工派单”；原表单移入默认收起的高级信息作为备用入口 | `DispatchLocation.vue`、`ParkingLocationPanel.vue`、`../workorders/ManualDispatchChoice.vue` |
| `a838ab6` | 目录选店流程合并独立核对步骤；默认不显示第二张地图和核对复选框，最终显式确认派单才提交原确认语义 | `admin-web/src/features/workorders/DirectoryDispatchPanel.vue` |
| `02b0a40` | 合并队友 `codex/fix-dispatch-address-location` 的 `ada6e31`，处理接车地标存在多个地址候选的情况，允许显式搜索并选择实际位置，修复重复拼接区名 | `AutomaticDispatchPanel.vue`、后端 `AutomaticDispatchService.java`、`AmapMapProvider.java` |
| `6d412a7` | 手动补充门店仅保留名称搜索；自动继承已确认停车区县，显示真实搜索返回地址，点击“加入候选”复用地点确认与幂等添加流程 | `PublicWorkshopPanel.vue`、`ParkingLocationPanel.vue` |
| `fd7c8fd` | 删除搜索范围、供应商配额、筛选范围和排序长说明；缩短位置、计算、过期提示及页码 | `ParkingLocationPanel.vue`、`PublicWorkshopPanel.vue` |
| `6054f7d` | 删除截图圈出的事故区县解释、停车用途解释、停车地图指导语、前置条件文字列表及未确认停车位置黄色提示 | `AccidentDistrictReview.vue`、`ParkingLocationPanel.vue`、`PublicWorkshopPanel.vue`、`AmapLocationMap.vue` |

表中早期手动表单的城市/区县/地址字段在 `6d412a7` 已被名称搜索取代；本分支保留最终效果，不恢复旧表单。除登录组件外，上表简写的 Vue 组件位于 `admin-web/src/features/materials/` 或 `admin-web/src/features/workorders/`。

## 最终交互与保留能力

- 统一登录后按后台角色授权进入管理端或 H5。
- 停车城市、区县、地址及搜索按钮对齐；停车位置与事故区县分别保存。
- 地点歧义由工作人员选择实际候选，不能直接取首项或区县中心。
- 公开门店查询与手动名称搜索共用已确认的停车上下文。名称搜索仍采用现有接口的 4 至 80 字符要求，输入或停车上下文变化时丢弃旧结果。
- 手动搜索结果加入候选不等于创建正式合作网点或提交派单，成功加入后禁用重复添加。
- 备用人工派单仍可从高级信息展开；默认主流程不重复展示。
- 删除解释文字只改变展示。原按钮前置条件、会话有效期、资格、角色权限、版本、审计和幂等校验继续执行。
- 停车地图隐藏指导段落通过 `showGuidance=false` 控制；其他使用该地图组件的页面保持原默认显示。

## 既有云端能力与配置边界

车主和维修网点的浏览器版本已随前期发布纳入源码，使用同源后端和已有数据库/附件服务。具体功能、账号开通和构建步骤见 [MOBILE_WEB_RELEASE.md](MOBILE_WEB_RELEASE.md)。微信小程序发布与 H5 部署是不同流程。

价格库版本导入规则见 [PRICE_IMPORT.md](PRICE_IMPORT.md)，维修网点目录、地点搜索和地图集成见 [AMAP_INTEGRATION.md](AMAP_INTEGRATION.md) 与 [AMAP_JS_MAP.md](AMAP_JS_MAP.md)。本次分支归档不重新导入价格或网点，不把生产业务库内容复制到 GitHub。

此前云端 AI 配置通过服务器环境变量注入，涉及 `BIGMODEL_API_KEY`、`BIGMODEL_MODEL`、`BIGMODEL_BASE_URL` 和 `SILICONFLOW_API_KEY`。密钥值继续由服务器管理；本次不读取或提交生产环境文件、私钥、证书私钥、数据库备份、账号口令和真实案件信息。

`pacbikeins.com` 的备案/域名接入准备不等于域名正式启用，本次未重新核验备案进度，也未调整 DNS、证书或公网入口。

## 验证记录及其范围

### 当前核对

- 只读读取服务器完整发布状态、管理端 build-info 和 H5 build-info，得到上表版本关系。
- 按最后一次静态更新的 manifest 核对 23 个页面/资源文件 SHA-256，全部一致。这是该次更新集合的检查，不声称重新比对服务器留存的所有历史哈希资源。
- 应用健康接口返回 `UP`。
- 本次新增分支不修改应用源码、服务器、配置或数据库，不触发线上发布。
- 机器可读核对结果与部署文件清单见 [validation/cloud-snapshot-20261129.json](validation/cloud-snapshot-20261129.json)。

### 已完成的最近一次页面验证

`6054f7d` 发布前，管理端 lint、TypeScript 检查、317 项测试和生产构建通过。隔离浏览器使用实际 Vue 组件验证：圈选文字不再显示；选择城市和区县后搜索按钮启用；未确认停车位置时门店查询仍禁用。未用真实案件或真实地图请求做测试。

### 完整发布与回退依据

`02b0a40` 的完整发布验证记录为：发布器 14 项、后端单元 163 项、后端 PostgreSQL 集成 247 项、管理端 313 项、H5 76 项，及对应 lint、类型检查和构建。GitHub Actions `46244418459` 的构建/检查阶段通过；因远端上传缓慢，使用同一已校验产物中转至服务器，取消重复上传后通过既有受信发布器完成发布。工作流最终状态为 cancelled，不应记录为 Actions 发布 success。

该次完整发布记录数据库版本 V42、55 张关键业务表发布前后指纹一致。上述为当次发布证据，本次整理没有重跑后端集成测试或重新读取业务表。

最近一次页面补丁的服务器备份：`/var/backups/ev-insurance/circled-copy-20261129/20261129-175214`。上两次补丁备份分别位于 `trim-help-20261129/20261129-173623` 和 `name-search-20261129/20261129-172456`，均在 `/var/backups/ev-insurance/` 下。不要把旧完整发布的回退误当作仅撤销最后一次页面文案修改。

## 队友后续使用

本分支提供当前线上代码快照和说明，可用于审阅、拉取和继续开发。正式发布工作流仍只接受 main 及已授权发布操作员，详见 [REMOTE_DEPLOYMENT.md](REMOTE_DEPLOYMENT.md)；创建本分支不会赋予新权限或更改发布来源。若以后将本分支继续开发的应用改动部署到正式环境，应按既有流程审阅合入 main，再执行发布检查。
