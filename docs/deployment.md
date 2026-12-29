# HIS 部署与运维手册

适用版本：一期 v1.0（1A～1F）　读者：医院信息科、实施工程师

本手册说明生产环境的安装、配置、初始化、离线应急服务器、备份恢复、升级和日常运维。本机开发和演示的运行方法见 [README](../README.md)。

> **一期验证范围**：一期全部测试在单台应用服务器 + PostgreSQL 16 + Redis 7 上完成。双应用服务器、数据库主备切换、人大金仓（KingbaseES）、麒麟 / 统信 UOS 尚未实测，本手册中相关内容为部署方案，上线前须按第 9 章验证。

## 1 部署架构

```
工作站浏览器（Chrome / Edge）+ 本地助手（127.0.0.1:18620）
   |
   | HTTPS 443
   v
Nginx：前端静态文件，/api 反向代理
   |
   | HTTP 8080（仅内网）
   v
HIS 应用服务器 ----> PostgreSQL 主库 ==流复制==> 备库
   +----> Redis
   ^
   | 定时同步快照；恢复后回传应急单据
   |
离线应急服务器：同一程序包、应急模式，自带数据库与 Redis
```

| 组件 | 说明 |
|---|---|
| Nginx | HTTPS 终止，提供前端静态文件（`frontend/dist`），`/api` 转发到应用服务器 |
| 应用服务器 | `his-server-*.jar`，Spring Boot，端口 8080，只允许 Nginx 访问 |
| PostgreSQL 16 | 业务数据全部在数据库中（包括病历、附件类数据），系统不在磁盘上另存文件 |
| Redis 7 | 只存会话、双因素登录票据、未知账号登录失败计数等临时数据；重启后所有用户需重新登录，不需要备份 |
| 离线应急服务器 | 主系统不可用时继续挂号、收费、发药，恢复后回传（第 7 章） |
| 本地助手 | 每台工作站安装，见 [agent/README.md](../agent/README.md) |

### 1.1 参考配置

以下为 100 床、日门诊约 50 人次、高峰在线 100 人的参考值。一期尚未做正式压测，上线前应以压测结果为准。

| 服务器 | CPU / 内存 | 磁盘 | 数量 |
|---|---|---|---|
| 应用服务器（含 Nginx） | 4 核 / 8 GB | 100 GB | 1（可选第 2 台，见 9.2） |
| 数据库服务器 | 8 核 / 16 GB | SSD 500 GB（数据）＋ 独立备份盘 | 主、备各 1 |
| 离线应急服务器 | 4 核 / 8 GB | 100 GB | 1（放在门诊收费处附近，接 UPS） |
| 备份存储 | — | ≥ 2 TB，异地或离线介质 | 1 |

### 1.2 端口

| 端口 | 用途 | 访问范围 |
|---|---|---|
| 443 | Nginx HTTPS | 院内工作站 |
| 8080 | 应用服务器 | 只允许 Nginx 所在主机 |
| 5432 | PostgreSQL | 只允许应用服务器、备库、备份主机 |
| 6379 | Redis | 只允许应用服务器 |
| 18620 | 本地助手 | 仅本机 127.0.0.1 |

## 2 安装前准备

- 操作系统：64 位 Linux（目标兼容麒麟、统信 UOS，一期未实测）。
- Java 21（OpenJDK 或毕昇 JDK 等兼容发行版）。
- PostgreSQL 16、Redis 7、Nginx。
- **时间同步**：所有服务器和工作站配置 NTP。三员账号的双因素动态码按 30 秒计算，服务器时间偏差超过 30 秒会导致无法登录；单据时间、审计日志也依赖准确时间。
- 时区 Asia/Shanghai，系统字符集 UTF-8。
- HTTPS 证书（院内 CA 或商业证书）。

## 3 数据库与 Redis

### 3.1 PostgreSQL

```sql
-- 以 postgres 超级用户执行；口令请替换为医院自己的强口令
CREATE USER his WITH PASSWORD '<数据库口令>';
CREATE DATABASE his OWNER his ENCODING 'UTF8' TEMPLATE template0;
```

- `max_connections` ≥ 应用服务器数 × 30 + 20（每台应用服务器连接池最多 30 个连接）。
- `pg_hba.conf` 只允许应用服务器、备库、备份主机连接，使用 `scram-sha-256`。
- 表结构不用手工创建：应用首次启动时由 Flyway 自动执行迁移脚本（一期共 41 个）。

### 3.2 Redis

- 设置口令（`requirepass`），只监听内网地址。
- 不需要开启持久化；Redis 重启只会让在线用户重新登录。

## 4 密钥与环境变量

生产环境的密钥和口令**只能通过环境变量提供**，不得写入配置文件或代码仓库。建议写在 `/etc/his/his.env`，属主 root、权限 600，由 systemd 加载（见 5.2）。

### 4.1 必须设置

| 变量 | 说明 |
|---|---|
| `SPRING_PROFILES_ACTIVE=prod` | **必须设置**。未设置时程序使用开发配置（公开的开发密钥 + 演示数据），连接非本机数据库时会被启动保护拒绝（见 4.3） |
| `HIS_DB_URL` | 如 `jdbc:postgresql://10.0.0.21:5432/his` |
| `HIS_DB_USER` / `HIS_DB_PASSWORD` | 数据库账号 |
| `HIS_REDIS_HOST` / `HIS_REDIS_PORT` / `HIS_REDIS_PASSWORD` | Redis |
| `HIS_SM4_KEY` | 32 位十六进制 SM4 密钥，用于加密身份证号、手机号等敏感字段。未设置或长度不对时程序拒绝启动 |
| `HIS_HMAC_KEY` | 检索摘要密钥（按身份证号、手机号查找患者用） |
| `HIS_INIT_ADMIN_PASSWORD` | 首次启动创建三员账号的初始口令（首次登录强制修改）。账号创建后可删除此变量 |
| `HIS_EMG_KEY` | 主系统与应急服务器共用的同步密钥（≥ 16 位）。为空时应急同步和回传关闭 |

生成密钥：

```bash
openssl rand -hex 16       # HIS_SM4_KEY（32 位十六进制）
openssl rand -base64 32    # HIS_HMAC_KEY
openssl rand -base64 24    # HIS_EMG_KEY
```

> **密钥保管（重要）**
> - `HIS_SM4_KEY` 丢失后，数据库中加密的身份证号、手机号等将**永久无法解密**；`HIS_HMAC_KEY` 更换后，已有患者无法再按身份证号、手机号检索。
> - 两个密钥生成后立即离线备份两份（如密封纸质 + 加密 U 盘），分别由信息科负责人和院方指定人员保管；上线后**不得更换**。
> - 恢复数据库备份时必须使用同一对密钥（第 8 章）。

### 4.2 可选

| 变量 | 默认 | 说明 |
|---|---|---|
| `SERVER_PORT` | 8080 | 应用端口 |
| `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE` | 30 | 每台应用服务器的数据库连接数上限 |
| `HIS_INS_MODE` / `HIS_PAY_MODE` / `HIS_EINV_MODE` / `HIS_LIS_MODE` / `HIS_PACS_MODE` | SIM | 外部接口模式。一期只有模拟服务（SIM），真实接口在二期对接 |
| `HIS_INS_FIXMEDINS_CODE` / `HIS_INS_FIXMEDINS_NAME` / `HIS_INS_ADMVS` | 演示值 | 医保定点机构编码、名称、行政区划 |
| `HIS_EINV_SELLER_NAME` / `HIS_EINV_TAX_NO` | 演示值 | 发票销售方名称、税号 |
| `HIS_PAY_KEY` / `HIS_EINV_KEY` | 空 | 签名密钥；模拟模式为空时每次启动随机生成 |
| `HIS_EMG_MODE` / `HIS_EMG_CODE` / `HIS_EMG_MAIN_URL` / `HIS_EMG_SYNC_MINUTES` / `HIS_EMG_SCHEDULE_DAYS` | — | 应急服务器使用，见第 7 章 |
| `HIS_ALLOW_DEV_CONFIG` | false | 只用于独立的演示服务器：允许开发配置连接非本机数据库（见 4.3）。生产环境不得设置 |

### 4.3 启动保护

程序在连接数据库、执行数据库迁移之前检查配置，发现使用了仓库中公开的开发值（开发密钥、开发同步密钥、初始口令 `Admin@123456`、演示数据）时：

- 启用了 `prod` 配置 —— 一律拒绝启动；
- 未启用 `prod` 且数据库不在本机（localhost、127.x、::1 以外）—— 拒绝启动，除非设置 `HIS_ALLOW_DEV_CONFIG=true`。

拒绝时日志第一条错误以"启动保护"开头，并列出是哪些配置项。这样即使漏设 `SPRING_PROFILES_ACTIVE=prod`，也不会把演示数据写进正式数据库，或用公开密钥加密真实患者信息。

## 5 构建与安装

### 5.1 构建

```bash
# 后端：运行单元测试并打包，生成 backend/target/his-server-0.0.1-SNAPSHOT.jar
cd backend && ./mvnw package

# 前端：生成 frontend/dist
cd frontend && npm ci && npm run build

# 本地助手：生成 agent/target/his-agent.jar
cd agent && ./mvnw package
```

### 5.2 应用服务器（systemd）

```ini
# /etc/systemd/system/his.service
[Unit]
Description=HIS server
After=network-online.target

[Service]
User=his
WorkingDirectory=/opt/his
EnvironmentFile=/etc/his/his.env
ExecStart=/usr/bin/java -Xms2g -Xmx4g -jar /opt/his/his-server.jar
Restart=on-failure
SuccessExitStatus=143

[Install]
WantedBy=multi-user.target
```

```bash
useradd -r -s /sbin/nologin his
mkdir -p /opt/his && cp his-server-0.0.1-SNAPSHOT.jar /opt/his/his-server.jar
systemctl daemon-reload && systemctl enable --now his
journalctl -u his -f        # 查看日志
```

### 5.3 Nginx

```nginx
server {
    listen 443 ssl;
    server_name his.hospital.local;
    ssl_certificate     /etc/nginx/ssl/his.crt;
    ssl_certificate_key /etc/nginx/ssl/his.key;
    ssl_protocols TLSv1.2 TLSv1.3;

    root /opt/his/dist;
    location / { try_files $uri $uri/ /index.html; }

    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        # 必须用 $remote_addr 覆盖，不能追加：系统取 X-Forwarded-For 第一个地址作为审计日志中的客户端 IP
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        client_max_body_size 6m;      # 批量导入文件上限 5 MB
        proxy_read_timeout 120s;
    }

    # 应急同步接口只允许应急服务器访问
    location /api/public/emg/ {
        allow 10.0.0.31;              # 应急服务器地址
        deny all;
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header X-Forwarded-For $remote_addr;
    }

    location /actuator/ { deny all; }
}
server { listen 80; server_name his.hospital.local; return 301 https://$host$request_uri; }
```

应用服务器的 8080 端口用防火墙限制为只允许 Nginx 访问，否则客户端可以伪造 X-Forwarded-For。

### 5.4 工作站

- 浏览器：Chrome 或 Edge 最新两个版本，分辨率不低于 1366×768。
- 安装本地助手，并把 `config.json` 中的 `allowedOrigins` 改为 HIS 访问地址（如 `https://his.hospital.local`），详见 [agent/README.md](../agent/README.md)。没装本地助手时系统自动回退为浏览器打印、手工录入。

## 6 首次启动与初始化

1. 按第 4 章配置环境变量后启动应用。首次启动自动建表（Flyway），`prod` 配置不加载演示数据。
2. 日志出现 `Created administrator accounts sysadmin / secadmin / auditadmin` 即三员账号已创建（系统管理员、安全管理员、审计管理员）。如日志提示 `HIS_INIT_ADMIN_PASSWORD is not set`，设置后重启。
3. 三员分别用初始口令登录，按提示修改口令，并用手机身份验证器（支持 TOTP 的任意 App）扫码绑定双因素认证。口令由使用者本人保管。
4. 系统管理员维护基础数据：机构与科室病区、人员（可用导入模板批量导入）、字典、收费项目与价格（价格经财务或院领导审批后生效）、打印模板、系统参数。
5. 安全管理员给业务人员分配角色和数据范围（科室、病区、药房、收费点）。
6. 检查以下参数是否符合本院要求（系统管理 → 系统参数；安全类参数由安全管理员修改）：

| 参数 | 默认 | 说明 |
|---|---|---|
| `security.session.timeoutMinutes` | 30 | 无操作自动退出（分钟） |
| `security.login.maxFailCount` / `security.login.lockMinutes` | 5 / 30 | 连续登录失败锁定 |
| `security.password.minLength` / `expireDays` / `historyCount` | 8 / 90 / 3 | 口令复杂度与更换周期 |
| `security.mfa.adminRequired` | true | 三员登录须双因素认证 |
| `security.audit.retainMonths` | 6 | 审计日志保存期限（不少于 6 个月，系统不提供删除） |
| `sto.drugStores` / `sto.materialStores` | — | 药库、物资库对应的科室编码 |
| `eqp.manageDept` | — | 设备管理科室 |
| `ops.emergencyDepts` | — | 急诊科室（离线应急号源） |

## 7 离线应急服务器

主系统或网络故障时，门诊收费处在应急服务器上继续挂号、收费、发药；恢复后把应急单据回传主系统入账。

### 7.1 部署

应急服务器使用**与主系统同一版本**的程序包，独立的数据库和 Redis（主系统故障时不依赖主系统的任何组件）。

| 变量 | 值 |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `prod` |
| `HIS_EMG_MODE` | `EMERGENCY` |
| `HIS_EMG_CODE` | 应急服务器编码（1～8 位大写字母或数字，如 `01`），出现在应急单据号中；多台应急服务器必须不同 |
| `HIS_EMG_MAIN_URL` | 应急服务器访问主系统的地址，如 `https://his.hospital.local` |
| `HIS_EMG_KEY` | 与主系统相同 |
| `HIS_SM4_KEY` / `HIS_HMAC_KEY` | **与主系统相同**（快照中的身份证号、手机号是加密的） |
| `HIS_DB_*` / `HIS_REDIS_*` | 应急服务器本机的数据库和 Redis |
| `HIS_EMG_SYNC_MINUTES` | 自动同步间隔，默认 30 分钟；0 表示只手动同步 |
| `HIS_EMG_SCHEDULE_DAYS` | 同步号源天数（含当天），默认 3 |

应急服务器上同样部署 Nginx 和前端，访问地址单独发给收费处（如 `https://his-emg.hospital.local`）。主系统的 `HIS_EMG_KEY` 也必须设置。

### 7.2 工作方式

- 应急服务器定时从主系统拉取快照：科室、人员、收费项目与价格、药房库存、号源、患者，以及持有应急权限的账号（挂号收费员、分诊护士、药剂师），登录口令与主系统一致。主系统不可达时继续使用上一次快照。
- 应急模式只开放应急挂号、收费、发药、同步与上传，其他接口一律拒绝（HTTP 503），避免在过期数据上做正式业务。
- 恢复后，收费员在应急服务器"同步与上传"中上传单据；主系统"应急回传与对账"（财务运营、门诊办公室可入账，院领导可查看）逐个确认患者（关联已有 / 新建）、处理库存差异后整批入账，再导出对账表核对各收费员各支付方式金额和缺号。

### 7.3 演练

每季度演练一次：断开应急服务器与主系统的网络 → 应急挂号、收费、发药 → 恢复网络 → 上传 → 主系统入账、对账。一期已在测试环境完成断网营业和恢复回传的实测。

## 8 备份与恢复

目标（需求规格 7.2）：RPO ≤ 5 分钟，RTO ≤ 1 小时。

| 内容 | 方式 | 频率与保留 |
|---|---|---|
| 数据库全量 | `pg_dump -Fc` 或 `pg_basebackup` | 每日 01:30，保留 30 天；每周一份复制到异地或离线介质 |
| 数据库增量 | WAL 归档（`archive_mode=on`，`archive_timeout=60`）或流复制备库 | 持续；WAL 保留到上一份全量之后 |
| 密钥 | `HIS_SM4_KEY`、`HIS_HMAC_KEY`、`HIS_EMG_KEY` 离线备份 | 生成时一次；变更时更新 |
| 配置 | `/etc/his/his.env`、Nginx 配置、证书 | 每次变更后 |
| 应急服务器数据库 | `pg_dump -Fc` | 每日；应急使用期间每次上传后 |

不需要备份：Redis、应用服务器本身（可随时重装）。

示例（每日全量）：

```bash
# /etc/cron.d/his-backup
30 1 * * * postgres pg_dump -Fc -d his -f /backup/his-$(date +\%Y\%m\%d).dump && find /backup -name 'his-*.dump' -mtime +30 -delete
```

恢复步骤：

1. 停止应用服务器（`systemctl stop his`）。
2. 新建空库并恢复：`createdb -O his his && pg_restore -d his /backup/his-YYYYMMDD.dump`；需要恢复到某一时刻时，用全量备份 + WAL 做时间点恢复。
3. 确认环境变量中的 `HIS_SM4_KEY`、`HIS_HMAC_KEY` 与备份时相同。
4. 启动应用，抽查患者身份证号显示、按身份证号检索、收费和库存数据；审计管理员手工执行一次完整性校验。

**每季度做一次恢复演练**，在独立服务器上恢复最近一份备份并按第 4 步核对，记录耗时。

## 9 数据库主备与双应用服务器

### 9.1 数据库主备

- 配置 PostgreSQL 流复制（`pg_basebackup -R` 建备库），建议同步或准同步复制以满足 RPO。
- 主库故障时人工切换：确认主库不可恢复 → 在备库执行 `pg_ctl promote` → 修改应用服务器 `HIS_DB_URL` 指向新主库 → 重启应用 → 尽快重建新备库。
- 一期未演练主备切换，上线前须演练一次并记录 RTO。

### 9.2 双应用服务器

会话存在 Redis 中，两台应用服务器共用同一 Redis 和数据库，Nginx 用 `upstream` 轮询即可。但请注意：

- 一期全部测试在单台应用服务器上完成，双节点未实测。
- 后台定时任务在两台服务器上都会运行。住院每日计费、医嘱执行记录生成、调价损益、检查报告有数据库唯一约束防止重复；**退费重试、发票重试、检查检验申请发送**在两台同时运行时可能重复调用外部接口。

建议：上线初期用单台应用服务器 + 一台冷备（装好程序、不启动），故障时启动冷备并切换 Nginx。需要双节点同时运行时，先由开发方增加"定时任务只在一个节点运行"的开关并完成双节点测试。

## 10 升级

1. 通知用户，选在业务低峰（避开 02:40 完整性校验）。
2. 备份数据库（第 8 章）。
3. 停止应用 → 替换 `his-server.jar` 和 `dist` → 启动。新版本的数据库迁移由 Flyway 自动执行，日志中可看到执行的迁移版本。
4. 检查健康状态和日志，抽查主要业务。
5. 应急服务器同步升级到同一版本。

回退：Flyway 不支持自动降级。需要回退时停止应用，恢复第 2 步的备份，换回旧程序包启动。

注意：已执行过的迁移脚本不得修改（Flyway 校验不通过会拒绝启动）；新的表结构变更一律通过新的迁移脚本。

## 11 日常运维

### 11.1 健康检查与日志

- 健康检查：`curl http://127.0.0.1:8080/actuator/health`，返回 `{"status":"UP"}` 表示应用、数据库、Redis 均正常。可接入医院监控。
- 日志输出到标准输出，由 systemd 写入 journald（`journalctl -u his`）。需要文件日志时设置 `LOGGING_FILE_NAME=/var/log/his/his.log`，并配置按天滚动。
- 审计日志不记录请求参数内容；接口日志中的敏感字段已脱敏。

### 11.2 每日检查

| 检查项 | 位置 |
|---|---|
| 应用健康状态、错误日志 | 健康检查、journald |
| 夜间完整性校验结果（审计日志哈希链、单据封签） | 审计管理员 → 完整性校验 |
| 备份是否成功、备份盘空间 | 备份目录 |
| 磁盘、数据库连接数 | 服务器监控 |
| 应急服务器最近一次同步时间 | 应急服务器"同步与上传" |
| HTTPS 证书到期时间 | 每月 |

### 11.3 后台定时任务

| 任务 | 频率 |
|---|---|
| 审计日志与单据完整性校验 | 每日 02:40 |
| 住院每日计费（床位、护理等） | 每 30 分钟检查，漏计自动补 |
| 长期医嘱执行记录生成 | 每 10 分钟 |
| 超时未付款单据取消、退费与发票重试 | 每分钟 |
| 检查检验申请发送与结果接收 | 每分钟 |
| 危急值超时提醒 | 每分钟 |
| 预约爽约标记 | 每 5 分钟 |
| 药房预占释放 | 每 10 分钟 |
| 调价损益计算 | 每分钟 |
| 应急服务器同步（仅应急服务器） | 按 `HIS_EMG_SYNC_MINUTES` |

### 11.4 账号与安全

- 连续登录失败被锁定的账号由安全管理员解锁，或到锁定时间后自动解锁。
- 三员更换手机时，由安全管理员重置其双因素绑定，本人重新扫码绑定。
- 审计日志只能由审计管理员查看，系统不提供删除。
- 人员离职时由系统管理员停用账号（不删除，保留历史记录与审计关联）。

## 12 常见问题

| 现象 | 原因 | 处理 |
|---|---|---|
| 启动失败，日志以"启动保护"开头 | 使用了公开的开发配置：漏设 `SPRING_PROFILES_ACTIVE=prod`，或环境变量里填了开发密钥 | 按日志列出的配置项改为生产值（第 4 章） |
| 启动失败：`his.crypto.sm4-key must be 32 hex chars` | 未设置或设置错误的 `HIS_SM4_KEY` | 检查环境变量是否加载（`EnvironmentFile`） |
| 日志：`HIS_INIT_ADMIN_PASSWORD is not set; administrator accounts were not created` | 首次启动未设置初始口令 | 设置后重启 |
| 页面显示演示医院、演示账号能登录 | 未设置 `SPRING_PROFILES_ACTIVE=prod`，且数据库在本机或设置了 `HIS_ALLOW_DEV_CONFIG` | **立即停止**，设置后用新库重新初始化 |
| 启动失败：Flyway `checksum mismatch` | 已执行的迁移脚本被修改 | 换回正确版本的程序包，不要修改迁移脚本 |
| `too many clients already` | 数据库连接数不足 | 调大 `max_connections` 或调小连接池 |
| 三员双因素动态码总是错误 | 服务器或手机时间不准 | 检查 NTP |
| 患者身份证号显示乱码或解密失败 | 恢复备份时用了不同的 `HIS_SM4_KEY` | 换回原密钥 |
| 应急服务器同步失败 | 网络不通、`HIS_EMG_KEY` 两端不一致、Nginx 未放行应急服务器地址 | 查看应急服务器同步日志中的原因 |
| 工作站不能静默打印、读卡 | 本地助手未运行或 `allowedOrigins` 未包含 HIS 地址 | 检查本地助手托盘图标和配置 |
