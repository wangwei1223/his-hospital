# HIS 项目开发约定

需求基线：《HIS 需求规格说明书 v1.1》（功能编号如 PAT-01、OPD-03；不随代码发布）。新功能先对照编号。

## 架构
- 模块化单体：`com.his.<模块>`。模块之间只调用对方的 Service，**不得直接读写其他模块的表**。
- 外部系统（医保、支付、发票、LIS/PACS）一律走适配器接口，一期实现为模拟服务。
- 工作站硬件（静默打印、读卡、扫码）一律经本地助手 `agent/`，网页侧调用 `frontend/src/agent`；本地助手不可用时必须能回退（浏览器打印、手工录入）。
- 需要在患者合并时迁移数据的模块，实现 `patient.PatientMergeListener`。

## 数据库
- 迁移脚本：结构与基础数据放 `db/migration/V{n}__*.sql`，演示数据只放 `db/demo/R__*.sql`（必须幂等）。**已发布的 V 脚本不得修改**，改动写新版本。
- 只用 PostgreSQL 与人大金仓共同支持的语法。
- 业务表继承 `BaseEntity`：雪花主键、`org_id`、审计字段、`deleted` 作废标志（逻辑删除，不物理删除）、`version` 乐观锁。
- MyBatis-Plus 全局 `update-strategy: always`：实体必须**先读后改**再 `updateById`，不要构造半空实体去更新。
- 院内码为字典主键；国标码、医保码走映射表（带生效/失效日期）。金额 numeric(12,2)，单价 numeric(12,4)。
- 字段与值域参照 WS 445 / GB/T 标准，值域放 `dict_type` / `dict_item`。

## 安全（等保三级）
- 敏感字段（身份证号、手机号、地址）：`*_enc` 存 SM4 密文，需要检索的另存 `*_hash`（HMAC-SM3）。接口返回脱敏值，明文查看必须有单独权限并记审计。
- 写操作在 Controller 方法上加 `@Audited`；不要把请求参数内容写进审计日志。
- 权限码形如 `module:resource[:action]`，在迁移脚本的 `sys_permission` 中登记，`grant_kind` 决定能授予哪类角色（三员分立）。Controller 用 `@PreAuthorize("hasAuthority('...')")`。
- Long 一律序列化为字符串（前端 ID 用 string）。

## 国际化
- 前端所有界面文字放 `frontend/src/i18n/zh-CN.ts` 和 `en-US.ts`，键必须一致（`npm run i18n:check`）。英文术语以《HIS / LIS / PACS 中英对照词表》为准（不随代码发布）。
- vue-i18n 消息中 `@`、`|`、`{`、`}` 是特殊字符，字面量要写成 `{'@'}` 这类形式。
- 后端提示文案放 `messages.properties` / `messages_en.properties`，用 `BizException("key", args)` 抛出。
- 字典和组织数据有 `name` + `name_en`，前端用 `useLocaleName().ln()` 显示。

## 验证
- 后端：`./mvnw test`；改动接口后用 curl 实测。
- 前端：`npm run type-check`、`npm run i18n:check`；页面改动用无头 Chrome 走查并截图检查控制台错误。
