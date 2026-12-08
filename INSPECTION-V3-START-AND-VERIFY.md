# 巡检助手 v3.0 启动与验证

> 历史版本资料。当前v3.1通过Skill读取两个知识库、MCP仅四业务工具；请使用 [v3.1启动与验证手册](INSPECTION-V31-START-AND-VERIFY.md)。

本说明对应 `mcpserver-inspection-v3.jar` 和 Skill 3.0.0。v2.2文档仍保留，但不要混用两版工具参数。

## 1. 本版本包含什么

- MateClaw Java不增加巡检专用改动，沿用原有身份转发。
- 四个业务MCP：立即创建、指定任务查询、原定时表INSERT、本人原定时表SELECT。
- 一个只读辅助MCP：完整分页读取“智能运维-巡检模块”原始Excel，补足原生知识库topK不能取全的问题。
- 创建任务时，服务端精确获取业务用户和全部邮箱；答案列作为后台inspection_items。
- 立即创建只回复任务已经创建；Skill每15秒查询一次，最多6次。后续普通对话查询只查一次。
- Mock只模拟受理和查询结果，不运行SH、AI分析或发邮件，不自动执行定时计划。

## 2. 文件与服务

| 内容 | 位置/端口 |
|---|---|
| MCP构建包 | `D:\project\ops-assistant\ops-mcp-tool\target\mcpserver-inspection-v3.jar` |
| Skill安装包 | `D:\project\ops-assistant\mateclaw-3.0.0\data\ops-deploy\inspection-assistant.zip` |
| Skill源码 | `D:\project\ops-assistant\mateclaw-3.0.0\scripts\ops\skills\inspection-assistant` |
| 默认新配置 | `D:\project\ops-assistant\ops-mcp-tool\data\inspection-mock-v3` |
| MateClaw | 沿用你的现有服务；示例18088 |
| MCP Mock | 默认18090，路径`/mcp/inspection` |

Mock阶段只需要MateClaw和MCP两个服务。原巡检后台、生产GaussDB、SSH服务器和邮件服务不需要启动。MCP Mock替代原后台接口行为，本地H2只保存模拟任务和原定时表测试替身。

## 3. 检查Java和PowerShell

在Windows PowerShell窗口执行，无需安装或使用`pwsh`：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
. .\scripts\inspection\crypto-helper.ps1
& (Get-InspectionJava) -version
```

需要JDK21。脚本依次查找JAVA_HOME、常见JDK21目录及PATH。若执行策略禁止当前脚本，可仅为当前窗口设置：

```powershell
Set-ExecutionPolicy -Scope Process Bypass
```

## 4. 初始化v3配置（只做一次）

本次开发已在默认目录初始化了可验证的本地Mock配置，业务用户为`y00588523`，MateClaw用户ID示例为`1`。**如果你的登录用户ID不是1，先修改mcp.properties中的subject映射。** business-user-id才是用户知识库中的工号/业务账号。

对于其他机器或新目录：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\initialize-mock.ps1 -Subject 1 -BusinessUserId y00588523
```

已有配置时脚本会拒绝覆盖。不要为重新启动反复初始化；需要另一个隔离环境时用`-OutputDirectory`。

默认会复制项目上层的“智能运维-巡检模块.xlsx”，并生成双邮箱演示用户表（`xx@example.invalid/yyy@example.invalid`，不是真实邮箱）。也可通过`-ModuleWorkbook`、`-UserWorkbook`指定本地测试文件。默认用户表工作表为`users`，表头为`user_id,emails,enabled`。

初始化优先复用旧v2配置的签名密钥和MCP服务Token，不自动轮换其他服务的密钥。不需要AgentId、会话ID或mem_crontab。

## 5. 连接你已创建的两个知识库

默认本地Excel只用于先跑通Mock。仅在MateClaw中创建知识库，不会自动把MCP数据源切换过去。

先确认：

1. “智能运维-巡检模块”已经上传模块Excel，问题列用于识别，答案列为后台执行值。
2. “智能运维-用户信息”已上传用户Excel，业务账号能精确匹配全部邮箱，例如`y00588523 → xx@gmail.com/yyy@gmail.com`。
3. 获得两个KB ID和两个原始文件raw ID，以及有权读取这些原始文件的服务访问凭据。可从知识库URL和浏览器网络请求中查看ID；不要把Agent ID当KB ID。
4. 确认知识库所属工作空间ID。它用于文件访问，不是用户身份映射。

使用真实ID替换下面占位值（先填变量，不能直接照抄占位文本运行）：

```powershell
$modulesKbId = '填写模块知识库ID'
$modulesRawId = '填写模块原始文件ID'
$profileKbId = '填写用户知识库ID'
$profileRawId = '填写用户原始文件ID'
.\scripts\inspection\configure-knowledge-sources.ps1 `
  -ModulesKbId $modulesKbId -ModulesRawId $modulesRawId `
  -ProfileKbId $profileKbId -ProfileRawId $profileRawId `
  -WikiWorkspaceId 1 -WikiBaseUrl 'http://127.0.0.1:18088' `
  -ProfileSheet 'users'
```

脚本会以隐藏输入读取Wiki凭据，不打印；也可事先通过`OPS_WIKI_AUTHORIZATION`提供。凭据必须具备原始文件下载权限，普通知识库语义检索权限不能代替它。

如果用户Excel工作表叫Sheet1，改用`-ProfileSheet Sheet1`；用户表采用QA格式时，再加`-ProfileUserIdColumn '问题' -ProfileEmailsColumn '答案'`。脚本会处理中文属性编码。其他表头也可通过这两个参数及`-ProfileEnabledColumn`配置，等价属性为：

```properties
inspection.profile.user-id-column=实际账号表头
inspection.profile.emails-column=实际邮箱表头
inspection.profile.enabled-column=实际启用表头
```

启用列可以不存在；若存在则按已有启用值解析。配置脚本会备份原文件，保留MOCK执行模式。重启MCP后生效。Excel重新上传导致raw ID变化时需更新绑定；不能仅凭相同文件名认定已切换。

## 6. 启动MCP

先在原MCP服务窗口按Ctrl+C停止旧18090服务，保留MateClaw。不要同时用两套MCP打开同一个H2文件。

新开窗口执行，并保持窗口运行：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\run-mock.ps1
```

看到Tomcat在18090启动，即可继续。脚本默认使用新v3 JAR和`data/inspection-mock-v3/mcp.properties`，独立启动器禁止切换LIVE模式。

若要保留旧服务并行验证，可用另一个端口，但必须使用不同配置/数据库目录：

```powershell
.\scripts\inspection\run-mock.ps1 -Port 18091
```

此时MateClaw连接URL和验证脚本BaseUrl都要改成18091。不能同时在18090和18091用同一份v3配置运行两个进程。

## 7. MateClaw启动与连接

你已经启动MateClaw时，无需为了本次Java改动重新启动，因为本次没有改动MateClaw Java。若现有实例未启用MCP身份签名，或使用了不同签名密钥，需要合并身份转发配置并重启。

需要启动时：

```powershell
Set-Location 'D:\project\ops-assistant\mateclaw-3.0.0'
.\scripts\ops\start-inspection-mateclaw.ps1
```

该脚本默认18088，加载v3目录的`mateclaw-inspection.properties`，并沿用现有`.env.local`中的JWT_SECRET。不要临时生成另一份登录JWT_SECRET。原来已有其他身份转发服务器时，先合并列表，避免仅加载巡检配置覆盖其他连接。

在MateClaw的MCP连接配置中编辑/创建：

- 名称：`ops-inspection`，与身份转发配置一致。
- 传输：Streamable HTTP。
- URL：`http://127.0.0.1:18090/mcp/inspection`。
- Authorization请求头：使用v3目录`connection.json`中的值。不要把该值粘贴到聊天提示词。
- 读取/请求超时：建议至少60秒，用于覆盖15秒等待和后台接口超时。

刷新工具，应该看到4个业务工具和1个目录只读工具，共5个。若仍看到8个，说明连到旧服务或缓存未刷新。新Skill不调用旧版resolve、独立报告及模拟触发工具。

## 8. 安装Skill并配置Agent

1. 在MateClaw的Skill管理中导入`inspection-assistant.zip`，确认版本为3.0.0；已有同名Skill则更新。
2. 将新版Skill绑定到巡检Agent，避免同时加载旧版巡检Skill。
3. 绑定两个已有知识库，以及上述5个MCP工具。知识问答使用原生Wiki；邮箱最终获取和创建校验在MCP完成。
4. 工具调用轮次预算要能容纳创建、6次查询和目录分页，例如至少20轮。检查你当前Agent的实际配置；本次没有修改平台默认值。
5. 新开一个聊天验证，避免上下文残留旧工具参数。

Skill中的等待由`get_inspection_task(wait_seconds=15)`实现，不依赖Shell脚本或模型口头计时。次数上限由Skill控制；普通任务查询省略wait_seconds，立即查一次。

## 9. 先做HTTP快速验证

在第二个PowerShell窗口执行：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\test-mock-http.ps1
```

预期打印`V3 quick HTTP verification passed`。验证5工具、完整60模块、答案映射、禁止伪造身份、缺cron不创建、等待参数限制、立即创建回执、原表计划创建和查询。

该脚本会创建1个Mock立即任务和1个Mock定时计划。自定义模块表不是60条时，用`-ExpectedModuleCount`指定实际数量；脚本的SUBDB/Redis样例仍需在目录中存在。

快速验证通过不表示Agent已经正确执行六轮对话，也不表示真实后台已联通。

## 10. 验证实际15秒间隔

正常场景默认30秒完成：

```powershell
.\scripts\inspection\test-mock-http.ps1 -RealTimePolling
```

预计第2次附近完成，提前结束；每次查询调用至少等待约15秒。结果写入配置目录的`polling-verification.json`。网络与模型耗时会增加总耗时，不是严格90秒截止。

验证六次无结果：先停止MCP，在另一窗口配置场景，再启动MCP：

```powershell
.\scripts\inspection\set-mock-scenario.ps1 -Scenario Long
.\scripts\inspection\run-mock.ps1
```

验证窗口执行：

```powershell
.\scripts\inspection\test-mock-http.ps1 -RealTimePolling -ExpectedPollOutcome PENDING
```

预期6次均PENDING，测试退出但任务继续。Long默认180秒后完成，等任务到达该时间后，在MateClaw说“查询任务 <ID>”，预期单次返回完成。要一直不完成可用Never场景。

其他场景：Failure（约15秒失败）、Transient（首个查询临时失败）、Unknown（创建已落Mock数据但回执不明）、Reject（创建明确拒绝）。修改场景后都要重启MCP，新任务才使用新配置；旧任务保留原创建时的场景。Unknown和Reject要按对应对话用例验证，不适用要求创建成功的通用快速脚本。

验证后恢复：

```powershell
.\scripts\inspection\set-mock-scenario.ps1 -Scenario Normal
```

再重启MCP。

## 11. 必测对话

| 输入/步骤 | 预期 |
|---|---|
| 支持哪些巡检模块？ | 只查询，完整分页展示模块，不创建 |
| 立即巡检SUBDB | 提交SUBDB数据库；回复已创建和ID，随后限次等待 |
| 巡检全部模块 | 完整枚举，按答案去重后创建一次，不能只取topK |
| 帮我定时巡检SUBDB → 每天9点 | 首轮只追问，次轮复用模块并写一次计划 |
| 每天9点巡检SUBDB | 创建后结束，不轮询定时计划 |
| 查询我的全部任务 | 显示“我的定时巡检任务”，来自原表范围 |
| 查询任务某ID | 默认立即查询一次，不自动再等90秒 |
| 继续等待这个任务 | 同一ID最多6次，不重新创建 |
| 停止等待 | 后续不再发起查询，后台任务继续 |
| 用户两个邮箱 | 两个均传给后台；Mock不实际发信 |
| 创建超时/Unknown | 显示待核实和原ID，不声称已创建，不重建 |

完整36场景及对应业务边界见`docs/巡检助手最小迁移与轮询优化方案-v3.0.md`第12节。实际Agent需重点检查：创建后的进度消息不提前结束当前回合；没有第7次轮询；完成后不继续查；手工查询不自动进入循环。这些行为需要真实模型对话验收，HTTP脚本不能代替。

## 12. 查看本地数据

H2文件：`data/inspection-mock-v3/inspection.mv.db`。连接前先停止使用该文件的MCP，避免file locked。

```text
JDBC URL: jdbc:h2:file:D:/project/ops-assistant/ops-mcp-tool/data/inspection-mock-v3/inspection;IFEXISTS=TRUE
用户: sa
密码: 留空（仅默认本地Mock）
```

H2文件模式没有host和port。DBeaver驱动可使用本地Maven缓存中的H2 2.4.240 JAR，驱动类`org.h2.Driver`。

两张表：

- `T_SCHEDULED_TASK`：原计划表的本地替身，记录任务ID、用户、模块答案、cron、状态和全部邮箱。
- `MOCK_INSPECTION_TASK`：模拟原后台的立即任务数据，记录创建/完成时间、模拟结果类型、用户及请求内容。不是生产提交台账，也不是会话记忆。

本版本不创建OPS_INSPECTION_SUBMISSION/草稿表。旧v2数据库仍保留，不应拿来当v3测试库。

## 13. 切换真实后台

配置样例为`src/main/resources/inspection/live-v3.properties.example`，不能原样启用。真实模式不要求inspection.jdbc-url或本地H2台账，但要提供原定时表的数据源和原后台契约。

仍需核实：接口请求/响应和结果字段、任务归属隔离、task_id格式、多个邮箱编码、原表DDL/字段默认值、cron方言、GaussDB实际驱动与实例。历史两组数据库地址不能自行任选。

当前适配支持明确配置的SPRING_6或UNIX_5，不支持的方言会拒绝写入。生产不自动建表、不替代原调度器；真实query归属未验证且无用户字段可核验时会拒绝开放。

LIVE应通过现有MCP主服务加载已核实的配置，不使用run-mock启动器。应用加载了哪些其他业务配置应按现有部署方式核查；本期不替你切换正在运行的生产服务。

## 14. 兼容与回退

旧实现保留在V22SubmissionService，API v2仅用于历史兼容。运行旧v2配置时明确设置`inspection.api-version=2`；独立Mock启动器也会识别未设置版本且路径为inspection-mock-v2的旧配置。旧HTTP检查脚本保留为`test-mock-http-v22.ps1`。

回退时需要同步恢复旧Skill、API v2配置和对应数据目录，不能用新Skill调用旧契约。真实后台已创建的任务不会因程序回退而撤销，重新执行前先核对原ID。

本次开发没有自动替换运行中的Agent/Skill绑定或生产连接。新代码和包已就绪，按上述步骤切换后再验收真实Agent对话与知识库。
