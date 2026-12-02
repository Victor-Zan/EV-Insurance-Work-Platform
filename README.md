# 电动车保险维修案件协同平台

面向平台客服、管理员、维修网点和电动车主的保险维修案件协同平台。平台覆盖从建单、派单、报价和核损，到维修交付、车主确认收车及资金登记的流程。工作人员录入保险公司的核损确认与回款信息，实际款项在线下处理。

## 本地运行

### 启动网页端与后端

需要 Git、Java 21、Node.js 24、npm 11 和 Docker Compose。后端使用仓库自带的 Maven Wrapper。下面的 PowerShell 命令适用于首次运行的独立本地演示库。

1. 首次配置时，在仓库根目录执行 `Copy-Item .env.example .env`。在 `.env` 中配置本地 PostgreSQL 和 MinIO 凭据，确保 `DB_PASSWORD` 与 `POSTGRES_PASSWORD` 一致，并填好应用连接 MinIO 所需的 `MINIO_ACCESS_KEY` 和 `MINIO_SECRET_KEY`。为 `JWT_SECRET_BASE64` 填入至少 32 字节随机数据的 Base64 编码。设置 `SPRING_PROFILES_ACTIVE=dev`，并填写四个 `DEV_*_PASSWORD`。地图与 OCR 采用模板里的 `MOCK_V1`，首次体验无需第三方密钥。详细配置见 [环境变量说明](docs/LOCAL_DEVELOPMENT.md#2-准备环境变量)。

2. 在仓库根目录启动 PostgreSQL 和 MinIO，再加载 `.env` 并启动后端。这里额外加载仓库自带的测试区划数据，为全新演示库中的 `V31.2` 提供深圳父级区划。

   ```powershell
   docker compose --env-file .env -f infra/docker-compose.yml -p ev-insurance-demo up -d --wait
   Get-Content .env | ForEach-Object {
     if ($_ -match '^([^#][^=]*)=(.*)$') {
       [Environment]::SetEnvironmentVariable($matches[1].Trim(), $matches[2].Trim(), 'Process')
     }
   }
   Set-Location backend
   $env:SPRING_FLYWAY_LOCATIONS = 'classpath:db/migration,classpath:db/dev,filesystem:src/test/resources/db/test-dev'
   .\mvnw.cmd spring-boot:run
   ```

3. 另开两个终端，分别进入 `admin-web/` 和 `h5-web/`，在各自目录运行 `npm.cmd ci` 和 `npm.cmd run dev`。使用你在 `.env` 设置的对应开发密码登录。

   | 入口 | 默认地址 | 演示账号 |
   | --- | --- | --- |
   | 管理端 | `http://127.0.0.1:5173` | `dev_admin`、`dev_customer_service` |
   | 移动 H5 | `http://127.0.0.1:5174` | `dev_repair_shop`、`dev_owner` |
   | 后端健康检查 | `http://localhost:8080/api/v1/health` | |
   | Swagger UI | `http://localhost:8080/swagger-ui.html` | |

### 在浏览器预览小程序

如果只想体验车主和网点页面，在仓库根目录执行以下命令，然后访问 `http://127.0.0.1:5196`。浏览器预览使用示例案件，可体验接单、手填报价、维修进度和收车评价，无需运行后端或登录微信。

```powershell
Set-Location miniapp
npm.cmd ci
npm.cmd run build:demo
npm.cmd run preview:demo
```

## 当前功能

| 模块 | 支持的操作 |
| --- | --- |
| 建单与档案 | 管理端支持表单建单、重复核对，以及从文件夹或 ZIP 读取 TXT 和现场照片后人工核对。历史案件可从工作簿导入并归档查询。 |
| 派单 | 接车地点独立于事故地点核对和编辑。系统按接车地点计算候选网点的驾车距离并排序，工作人员确认后派单，网点可接单。见 [派单说明](docs/AUTOMATIC_DISPATCH.md)。 |
| 报价、核损与维修 | 网点上传到店照、识别或手填报价清单。工作人员保留网点原报价，核对项目、数量和单价后生成正式版本，可选固定金额或百分比加价。录入最终核损金额并记录保险公司与客服确认后开放维修权限，网点上传维修进度及完工照。 |
| 配件价格库 | 工作人员可导入报价样本工作簿、搜索配件参考价格并查看样本依据。见 [价格导入说明](docs/PRICE_IMPORT.md)。 |
| 车主服务 | 车主查看已关联案件的状态和资料，确认收车、提交评价或反馈。 |
| 资金与经营分析 | 工作人员人工登记保险回款和网点结算，可查看经营看板。新完成核损确认的工单若最终核损低于核对后的未加价合计，结算阶段手工录入协商应付，上限为最终核损金额。既有确认记录沿用原口径。 |
| 账号与权限 | 支持邀请激活、账号密码登录、工单关联和站内通知。管理员可创建测试网点并为其邀请账号，也可将新账号绑定到已有启用网点。服务端按角色、工单归属和字段权限校验访问。 |

当前源码的正式 Flyway 迁移已到 `V43`。外部地图服务及 OCR 的配置见 [高德接入说明](docs/AMAP_INTEGRATION.md) 和 [本地开发说明](docs/LOCAL_DEVELOPMENT.md)。

## 仓库结构

```text
.
├── backend/      # Java 21 + Spring Boot 4.1.1 后端
├── admin-web/    # 管理员与客服桌面端
├── h5-web/       # 维修网点与车主移动 H5
├── miniapp/      # 车主与维修网点微信小程序及独立开发预览
├── infra/        # PostgreSQL 与 MinIO 本地 Docker 配置
└── docs/         # 需求、架构、决策、进度和本地开发文档
```

## 微信小程序开发版

`miniapp/` 提供车主和维修网点的微信小程序，支持微信登录构建、微信开发者工具免登录预览和浏览器预览。正常构建和预览分别输出。微信登录后端默认关闭，正式接入需要按发布说明配置微信身份、HTTPS API 域名，并完成真机联调。详见 [小程序构建与预览](miniapp/README.md)、[身份接口契约](docs/MINIAPP_S02_CONTRACT.md) 和 [发布准备](docs/MINIAPP_RELEASE.md)。

## 快速入口

- [本地开发详细说明](docs/LOCAL_DEVELOPMENT.md)
- [现有Windows网站启动、停止与恢复](docs/本地网站使用说明.md)
- [特定 Windows 工作区的一键启动与自动恢复](docs/LOCAL_RUNTIME.md)
- [受邀开通与统一登录](docs/ACCOUNT_ACTIVATION.md)
- [高德辅助派单与调用边界](docs/AMAP_INTEGRATION.md)
- [需求基线](docs/REQUIREMENTS.md)
- [业务流程与状态流](docs/WORKFLOW.md)
- [数据字典](docs/DATA_DICTIONARY.md)
- [架构说明](docs/ARCHITECTURE.md)
- [技术与产品决策](docs/DECISIONS.md)
- [项目进度](docs/PROGRESS.md)
- [待确认问题](docs/OPEN_QUESTIONS.md)
- [仓库协作规则](AGENTS.md)
- [价格导入字段与操作说明](docs/PRICE_IMPORT.md)
- [设计学习与适配记录](docs/DESIGN_RESEARCH.md)
- [阶段5—6可公开验证证据](docs/validation/README.md)
- [第7阶段验证](docs/PHASE7_VERIFICATION.md)
- [第8阶段验证](docs/PHASE8_VERIFICATION.md)
- [高德隔离验收记录](docs/AMAP_LIVE_ACCEPTANCE_20261022.md)
- [可用性修复与新版视觉复查](docs/USABILITY_VISUAL_RECHECK.md)
- [功能全流程修复与验证](docs/WORKFLOW_FIXES.md)
- [阶段8验证辅助脚本](scripts/validation/README.md)
