# HIS 本地助手（INT-05）

安装在每台工作站上的小程序。HIS 网页通过 `http://127.0.0.1:18620` 调用它，完成浏览器自己做不到的事：

| 功能 | 说明 |
|---|---|
| 静默打印 | 网页把打印 HTML 发给本地助手 → 本机 Chrome/Edge 无头模式转成 PDF（与预览同一排版引擎，纸张取自模板）→ 发送到该单据分配的打印机，不弹对话框 |
| 读身份证 / 社保卡 | 驱动接口 `CardReader`；目前只有模拟读卡器（虚构人员，与医保模拟服务一致） |
| 扫码 | USB 键盘式扫码枪由网页直接识别（`useScanner`）；串口扫码枪等设备事件经 `/api/events` 推送 |

没装本地助手时，HIS 自动回退：浏览器打印对话框、手工录入。

## 构建与运行

```bash
./mvnw package            # 运行测试并生成 target/his-agent.jar（约 6 MB）
java -jar target/his-agent.jar            # 带托盘图标
java -jar target/his-agent.jar --no-tray  # 无托盘（服务器、调试）
```

需要 Java 21；正式安装包自带运行时，工作站不用装 Java。

## 配置

配置目录：Windows `%APPDATA%\HISAgent`，macOS `~/Library/Application Support/HISAgent`。首次启动生成 `config.json`：

| 项 | 说明 |
|---|---|
| `port` | 端口，默认 18620（改了要在 HIS"本地助手"设置里同步修改地址） |
| `allowedOrigins` | **允许调用的 HIS 网页地址**，部署时改成医院 HIS 的访问地址，如 `http://his.hospital.local`。也可用环境变量 `HIS_AGENT_ORIGINS`（逗号分隔）追加 |
| `browserPath` | Chrome / Edge 路径，空表示自动查找（Windows 10/11 自带 Edge） |
| `defaultPrinter` / `printerMap` | 默认打印机、按单据类型分配的打印机。一般在 HIS 页面右上角 → 本地助手 中设置 |
| `cardReader` | 读卡器驱动，目前只有 `SIM` |

`prints/` 是虚拟打印机 `HIS-PDF` 的输出目录，`logs/` 是运行日志（不记录打印内容和卡内信息）。

## 安全

- 只监听 127.0.0.1，其他电脑访问不到。
- 校验 Host 头（防 DNS 重绑定）和 Origin（只有 `allowedOrigins` 里的网页能调用，其他网站拿不到身份证信息、也不能打印）。
- 写操作必须是 JSON 请求，浏览器跨域时一定先预检；已应答 Chrome 私有网络访问预检。
- 打印 HTML 注入 CSP，禁止脚本和一切网络请求；浏览器域名解析全部指向无效地址；每个任务用独立临时目录，结束即删除。
- 新版 Chrome / Edge 会在网页第一次访问本机服务时询问"是否允许访问本地网络"，点允许即可；也可用组策略 `LocalNetworkAccessAllowedForUrls` 预先放行 HIS 地址。

## 打 Windows 安装包

在一台 Windows 电脑上（jpackage 只能打本平台的包，需要 JDK 21 和 WiX Toolset 3）：

```bat
mvnw.cmd package
jpackage --type msi --name HISAgent --app-version 0.1.0 --vendor "HIS" ^
  --input target --main-jar his-agent.jar --main-class com.his.agent.AgentMain ^
  --win-per-user-install --win-menu --win-shortcut --java-options "-Dfile.encoding=UTF-8"
```

开机自启：把"HISAgent"快捷方式放入 `shell:startup`，或由医院 IT 用组策略下发。

## 接入真实读卡器

读卡器型号确定后：

1. 实现 `device/CardReader`（厂家 SDK 一般是 Windows DLL，用 JNA 调用）；性别、民族转成 GB/T 2261.1、GB 3304 代码；
2. 在 `AgentMain.start` 的 `cardReader` 分支登记驱动名；
3. 读卡失败抛 `ApiError`（`NO_CARD` / `READ_FAILED`），网页会显示原因；
4. 不要把卡内信息写进日志。
