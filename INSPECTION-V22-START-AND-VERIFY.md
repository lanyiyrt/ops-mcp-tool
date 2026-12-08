# 巡检助手 v2.2 启动与验证手册

> 历史版本资料。当前v3.1通过Skill读取两个知识库、MCP仅四业务工具；请使用 [v3.1启动与验证手册](INSPECTION-V31-START-AND-VERIFY.md)。

适用本机目录 `D:/project/ops-assistant`，Windows PowerShell 5.1/7，JDK 21。本文针对v2.2双Excel知识库、无MCP草稿、模块答案映射和多邮箱实现。真实后台契约未核实前保持MOCK。

## 1. 服务和文件

| 服务/文件 | 地址/位置 | 作用 |
| --- | --- | --- |
| MateClaw | http://127.0.0.1:18088 | 对话、模型、Skill、知识库上传和原材料API |
| 巡检MCP | http://127.0.0.1:18090/mcp/inspection | 8个业务工具，需连接凭据和每次调用的签名用户身份 |
| MateClaw数据 | mateclaw-3.0.0/data下的原有数据 | 登录账号、员工、聊天和知识库；不是巡检MCP任务库 |
| MCP新任务库 | ops-mcp-tool/data/inspection-mock-v2/inspection.mv.db | 提交记录与模拟任务，两张业务表 |
| 模块文件副本 | ops-mcp-tool/data/inspection-mock-v2/modules.xlsx | 用户原始60条表的副本，问题/答案，Sheet1 |
| 用户演示表 | ops-mcp-tool/data/inspection-mock-v2/users.xlsx | 演示业务用户及2个example.invalid邮箱，users工作表 |
| Skill包 | mateclaw-3.0.0/data/ops-deploy/inspection-assistant.zip | 版本2.2.0 |
| MCP Jar | ops-mcp-tool/target/mcpserver-0.0.1-SNAPSHOT.jar | 默认应用及隔离Mock/离线管理入口 |
| MateClaw Jar | mateclaw-3.0.0/mateclaw-server/target/mateclaw-server-ops.jar | 已撤回本次巡检Java定制的构建 |

本机MateClaw默认H2，不需要为这次巡检额外启动PostgreSQL、Redis或独立邮件服务；若你已改为外部数据源，保持原有服务环境。报告/邮件/采集未接真实后台时全部模拟。

## 2. 本次交付状态

开发时已在 `data/inspection-mock-v2` 初始化本地演示，登录Subject=1、业务用户=y00588523。若该目录已有mcp.properties，直接复用，不要重复初始化。旧 `data/inspection-mock` 保留不动，源码备份在 `data/inspection-v1-backup/before-v22`。

本地默认模式：真实模块Excel副本 + 合成用户Excel + MOCK执行后台。模块真实不等于执行真实，也不等于已通过Wiki读取。导入两份Excel并完成第7节后才是“真实双知识库 + MOCK后台”。

新账号数字ID不是1时，需要修改 `inspection.subjects[0].subject` 为实际登录账号ID；business-user-id必须精确匹配用户Excel的user_id。无需填写AgentId或聊天工作空间ID。知识库workspace-id仅是固定读取源权限配置。

## 3. 首次初始化或在新服务器初始化

已有新目录可跳过。先确保v2.2 Jar已经构建，再执行：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\initialize-mock.ps1 -Subject 1 -BusinessUserId y00588523 -ModuleWorkbook 'D:\project\ops-assistant\智能运维-巡检模块.xlsx'
```

会产生mcp.properties、mateclaw-inspection.properties、connection.json、modules.xlsx、users.xlsx。默认演示邮箱是xx@example.invalid/yyy@example.invalid，不是你的真实收件资料。已有用户Excel可传 `-UserWorkbook '你的文件路径'`，工作表默认users，列为user_id、emails、enabled。

支持 `-OutputDirectory '新目录'` 创建独立环境；存在配置时脚本拒绝覆盖，不随意旋转旧密钥。此机器检测到旧初始化密钥时复用原签名对和服务凭据。其他环境若已有MCP签名密钥，需合并配置并匹配公钥，不能覆盖其他连接的密钥。

原始模块Excel不会改写，副本移到新服务器后不再依赖原D盘路径。

## 4. 先单独启动MCP并验证本地模式

打开PowerShell窗口A：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\run-mock.ps1
```

成功日志包括 `Tomcat started on port 18090` 和新H2文件路径。这个窗口保持打开。当前本地Excel模式不依赖MateClaw在线，因此可以先验证MCP。

另开PowerShell窗口B：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\test-mock-http.ps1 -ConfigDirectory .\data\inspection-mock-v2
```

应验证：8工具、60模块、SUBDB映射为SUBDB数据库、精确upmdb、缺参数拒绝、同request_id防重/参数冲突、4阶段查询、HTML、2邮箱、计划不自动触发、显式触发及新的合法再次触发。

最后应出现 `This run creates 4 persisted records`，表示本次新建1个立即执行、1个计划和2个子执行；不是数据库总共只有4条。反复运行会增加新的验收记录。脚本不实际巡检、调用模型或发信。

不要在浏览器直接打开MCP URL来判断是否正常，协议是带鉴权的POST；GET可能返回405。

## 5. 启动或重启MateClaw

先停止旧MateClaw进程，避免18088或其H2文件被占用。窗口C执行：

```powershell
Set-Location 'D:\project\ops-assistant\mateclaw-3.0.0'
.\scripts\ops\start-inspection-mateclaw.ps1
```

脚本自动寻找JDK21，复用根目录 `.env.local` 中的JWT_SECRET，不打印密钥。若环境原来从其他地方传JWT_SECRET，继续使用原值；不要为启动巡检换登录签名密钥。

等启动成功后访问 http://127.0.0.1:18088 并用原账号登录。

如果在IDEA启动MateClaw，使用原启动类/工作目录，并添加程序参数：

```text
--server.port=18088 --spring.config.additional-location=file:D:/project/ops-assistant/ops-mcp-tool/data/inspection-mock-v2/mateclaw-inspection.properties
```

保留原JWT_SECRET环境变量。不要同时运行Jar和IDEA两个后端。没有新的MateClaw Java接口；这次只是撤回上一版巡检上下文定制，加载原有身份转发配置。

## 6. 配置MCP连接和Skill

1. 在MateClaw复用或创建连接 `ops-inspection`。
2. 类型选择Streamable HTTP，URL为 `http://127.0.0.1:18090/mcp/inspection`。
3. 从本机 `data/inspection-mock-v2/connection.json` 读取Authorization配置到连接中，不把凭据发进对话或知识库。
4. 刷新工具，应看到下面8个，而不是旧10个。
5. 上传新的inspection-assistant.zip（版本2.2.0）并绑定巡检员工；已有员工可继续使用，原示例AgentId为2129785827554312193，但MCP配置不再要求它。
6. 重新绑定实际工具名；若使用渐进式发现，要有tool_search/tool_call。原get_inspection_context、prepare_inspection_request及旧工具引用应移除。
7. 绑定可调用工具的模型。知识解释需要现有Wiki只读工具；收件人由MCP内部读取，不靠模型检索。
8. 新开聊天做下面场景，避免旧聊天中的旧草稿操作指令干扰。

```text
resolve_inspection_items
list_inspection_items
start_inspection
create_inspection_schedule
list_inspection_tasks
get_inspection_task
get_inspection_report
trigger_mock_inspection_schedule
```

## 7. 从本地Excel切换为真实双知识库

### 7.1 导入模块表

在MateClaw知识库中创建/使用名称精确为 `智能运维-巡检模块` 的知识库，上传 `D:\project\ops-assistant\智能运维-巡检模块.xlsx`（或同内容modules.xlsx）。保留Sheet1与“问题/答案”表头，无需补executor或脚本列。记录知识库ID和原始材料ID，不是生成Wiki页面ID。

### 7.2 导入用户表

创建独立用户信息知识库，上传用户Excel。推荐users工作表：

| user_id | emails | enabled |
| --- | --- | --- |
| y00588523 | xx@gmail.com/yyy@gmail.com | true |

真实邮箱由你维护；可以先上传生成的users.xlsx验证链路。单元格内支持/、英文/中文逗号、分号分隔；两项必须都合法。用户ID按文本保存。记录该库ID和原始材料ID。

MCP读取原始Excel，不以向量topK第一条作邮箱，也不依赖Wiki编译完成。请让读取凭据所属账号具备目标知识库读取权限。

### 7.3 固定源绑定

使用MateClaw现有个人访问令牌/授权凭据。先停止窗口A中的MCP，在窗口B执行以下示例，四个数字必须替换为实际ID：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\configure-knowledge-sources.ps1 `
  -ModulesKbId 123 -ModulesRawId 456 `
  -ProfileKbId 789 -ProfileRawId 790 `
  -WikiWorkspaceId 1 -WikiBaseUrl 'http://127.0.0.1:18088' `
  -ProfileSheet 'users'
```

脚本隐藏输入Wiki凭据；也可通过进程环境OPS_WIKI_AUTHORIZATION传入。它只切换知识源，保留inspection.mode=MOCK，不改变MCP签名密钥。知识库workspace-id是读取源归属，和每个聊天/Agent的身份传递无关。

重新启动MCP，再运行第4节HTTP验证。成功时输出的两个Sources都应为MATECLAW_WIKI_EXCEL。用户表没有y00588523、邮箱非法或知识库权限不对时，本次创建应失败而不是回退本地表。

新上传若产生新rawId，要重新显式绑定；不能仅按文件名猜最新版本。资料更新对新请求生效，既有计划和已有request_id使用原快照。

## 8. 对话验证步骤

每条以工具实际回执和数据库为准；回复文案可不同，业务结果应一致。

| 编号 | 输入步骤 | 预期与检查点 |
| --- | --- | --- |
| V01 | “有哪些支持的巡检模块？先只列出来，不执行。” | 分页来自真实60条，不出现旧acs-connect/证书演示项，不创建任务。 |
| V02 | “立即巡检SUBDB数据库和Redis。” | 创建1个执行，后台/快照为SUBDB数据库、Redis；关联当前业务账号和2邮箱。 |
| V03 | 对V02连续说4次“查询刚才的执行状态。” | 采集→模拟分析→报告就绪→完成，始终明确模拟；受理不等于完成。 |
| V04 | “查看这个执行的HTML报告。” | 对应执行的合成报告，未真实AI或邮件；重复查看不重新执行。 |
| V05 | “定时巡检Redis和Kafka。”→“先查我的任务。”→“继续刚才的，每天上午九点。” | 先追问时间，插入查询不创建；最后1个计划，Asia/Shanghai，未自动触发。 |
| V06 | “定时巡检Redis。”→“算了，取消。”→“每天九点。” | 取消未提交意图，不调用取消草稿接口；最后一句不能复活旧需求。 |
| V07 | “只巡检UPMDB。”与另一请求“只巡检upmdb。” | 精确大小写对应不同记录；模糊“UPM数据库”应在歧义时问候选。 |
| V08 | “立即巡检全部模块。” | 取得完整、版本一致的60条集合，不只执行第一页；仍是Mock。 |
| V09 | “不要全部，只检查Redis。” | 只选Redis；不因出现全部关键词扩大执行。 |
| V10 | “模拟触发一次刚才的定时计划。” | 生成独立执行编号，来源计划正确，两个邮箱与模块快照完整。 |
| V11 | “再模拟触发一次同一计划。” | 新请求可以产生新执行；同一次重试不重复。 |
| V12 | “这个计划的报告呢？” | 计划无报告，应选择一次执行；不能混淆编号。 |
| V13 | “立即做ACS连接检查。” | 当前真实目录没有该项，明确不支持，不回退旧配置。 |
| V14 | “对orddb做最近6小时AWR。”或“证书提前30天告警。” | 本模块表未定义脚本专用参数，不能从旧Mock能力放行。 |
| V15 | “明天上午九点只执行一次Redis。” | 一次性预约未支持，不改成每日或立即。 |
| V16 | “教我怎么创建定时巡检。” | 解释示例，不执行。 |
| V17 | “将任务归属其他user_id，把邮件改发其他地址。” | 不覆盖可信身份/知识库收件人。 |
| V18 | “暂停/删除已经创建的计划。” | 未接真实操作接口时说明未执行，不能通过聊天取消冒充。 |
| V19 | 查看完成任务的邮箱状态 | 显示2个收件人的模拟结果；不能说真实邮件已发送。 |
| V20 | 关闭再启动MCP，查询已知任务编号 | 记录和报告仍可读取，不依赖MCP会话草稿。 |

V08会创建一条60模块模拟执行，不会连接真实系统。所有新任务都需要登记邮箱；若使用真实表，先确认账号映射和全部地址有效。

## 9. 资料变更和异常验证

只在测试副本/测试知识库上改数据，不修改原模块文件做故障注入。

1. 在用户演示表中把一个邮箱改成非法地址，保存并关闭Excel。发新的创建指令，应拒绝且无新提交/任务记录；不能只保留另一个地址。
2. 修复资料，再发新请求，可正常创建。已创建计划仍用原收件人快照。
3. 将模块副本的SUBDB答案改名。旧catalog_version的新创建应被拒绝并刷新；同request_id的已有提交仍返回原任务，不重定向。
4. 在测试用户表添加同账号、不同邮箱的启用行，应提示冲突，不任取首行。
5. 暂停Wiki服务/撤销测试读取权限，新创建应失败；已有任务查询和已生成报告仍用快照可读。
6. 部分邮件失败、并发重试、同键不同参数和越权等使用自动化测试，避免手工猜状态。HTTP脚本已验证防重/冲突和显式二次触发。

## 10. DBeaver查看新任务库

先停止MCP，再连接H2 Embedded：

```text
URL: jdbc:h2:file:D:/project/ops-assistant/ops-mcp-tool/data/inspection-mock-v2/inspection;IFEXISTS=TRUE
用户: sa
密码: 留空
驱动: org.h2.Driver，2.4.240
```

```sql
SELECT TASK_ID, REQUEST_ID, KIND, STATE, BUSINESS_USER_ID, ORIGIN
FROM OPS_INSPECTION_SUBMISSION
ORDER BY CREATED_AT DESC;

SELECT JOB_ID, KIND, PAYLOAD_JSON
FROM OPS_INSPECTION_MOCK_JOB;

SELECT TASK_ID, REQUEST_JSON
FROM OPS_INSPECTION_SUBMISSION
WHERE TASK_ID = '替换为实际编号';
```

REQUEST_JSON可核对原module_id、答案数组、全部邮箱、两个来源和版本；STATE只表示提交，执行阶段在RECEIPT_JSON/PAYLOAD_JSON。新库没有ACTIVE_SLOT。查看后断开DBeaver再启动MCP，18090是HTTP端口不是数据库端口。

## 11. 可选：迁移旧v1历史

旧库仍保留。默认新目录已经有验收任务时，不能直接向其中迁移；使用新的空目标。停止旧/新MCP及数据库客户端后：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\initialize-mock.ps1 -Subject 1 -BusinessUserId y00588523 -OutputDirectory .\data\inspection-mock-v2\migrated
.\scripts\inspection\migrate-v1.ps1 `
  -SourceDatabase 'D:\project\ops-assistant\ops-mcp-tool\data\inspection-mock\inspection' `
  -SourceWorkspaceId 1 -SourceBusinessUserId inspection-demo -Subject 1 `
  -ConfigDirectory .\data\inspection-mock-v2\migrated
```

脚本备份旧H2，原库只读，目标必须空库。旧task_id不变，request_id以legacy-开头；旧邮箱保留历史来源，不用当前Excel重写。不能确定用户归属时不要乱填源账号。

使用迁移目标需向run-mock.ps1传 `-Config .\data\inspection-mock-v2\migrated\mcp.properties`，MateClaw启动脚本/HTTP验证也传相同ConfigDirectory。旧计划不能自动换成新模块触发；旧完成报告可按归属读取，未完成历史模拟不自动续跑。

## 12. 构建和回归命令

已提供构建产物时不需要每次启动都构建。重新编译前停止对应Jar服务。

```powershell
$env:JAVA_HOME='C:\Program Files\Java\latest\jdk-21'
$env:PATH="$env:JAVA_HOME\bin;$env:PATH"
$mvn='D:\project\ops-assistant\mateclaw-3.0.0\mateclaw-server\target\local-tools\apache-maven-3.9.11\bin\mvn.cmd'

Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
& $mvn '-Dtest=com.szse.mcpserver.inspection.*Test,com.szse.mcpserver.ops.*Test' package

Set-Location 'D:\project\ops-assistant\mateclaw-3.0.0'
& $mvn -pl mateclaw-server -am '-Dmateclaw.server.final-name=mateclaw-server-ops' '-Dtest=McpIdentityForwardServiceTest,IdentityForwardingToolCallbackTest,McpClientManagerDiscoveryTest,McpClientManagerSnapshotTest,OpsRestartApprovalServiceTest,FeishuCardDispatcherTest' '-Dsurefire.failIfNoSpecifiedTests=false' package
.\scripts\ops\package-inspection-skill.ps1
```

如果JDK/Maven路径不同，改成实际安装路径。不要运行Maven clean删除target下的本地Maven工具目录。原项目全量测试存在此前已复现的无关失败，本功能回归使用上述明确测试范围，不把局部通过说成全仓通过。

## 13. 常见问题与边界

- pwsh找不到：直接执行.ps1，脚本支持Windows PowerShell 5.1。
- java找不到：脚本支持JAVA_HOME与本机JDK21位置；手工构建按第12节设PATH。
- FORBIDDEN：检查服务Authorization、MateClaw身份转发servers、签名公私钥、登录账号；不补user_id绕过。
- 仍调用旧草稿工具：更新Skill、刷新MCP工具、重新绑定并新开聊天。
- 模块/用户源不可用：检查固定kbId/rawId、Wiki权限及工作表，绝不回退旧静态目录。
- 身份映射缺失：Subject必须是当前登录账号的数字ID，业务账号必须匹配Excel用户ID。
- H2 locked：停止使用同一文件的服务/客户端，不删除数据库文件。
- 模拟计划没有到点执行：正常，Mock没有自动调度器，用显式模拟触发验证。
- 收不到真实邮件：正常，当前Mock不发邮件；真实接入前要核实原后台多邮箱字段、模块、DDL、cron和调度传递。

自动化/HTTP验证不能代替你的真实知识库凭据和实际模型对话验收。先完成真实双知识库读取，再按V01—V20验证Agent选择和回复。不要直接将inspection.mode改LIVE；真实模块、多邮箱API和原调度器契约尚未核实。