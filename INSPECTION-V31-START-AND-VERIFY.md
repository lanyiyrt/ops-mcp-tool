# 巡检助手 v3.1 启动与验证

> 新服务器只部署代码与Skill、重新配置全部资料，请使用[新的编译与启动命令](../mateclaw/scripts/ops/inspection-setup.md)。以下为本机历史Mock操作记录；不迁移旧data、登录密钥、账号或知识库，当前独立部署包为target/inspection-standalone/ops-inspection-mcp.jar。

日期：2026-12-08。本版对应Skill3.1.0、MCP发布版本3.1.0。内部工具契约编号为4，和旧v3.0的契约3不同，不能混用参数。

## 1. 新版本的边界

- MateClaw Java、前端、登录和数据库结构未修改。
- Skill获取业务工号，在MateClaw原生Wiki中读取全部邮箱和模块答案，组装普通业务参数。
- MCP只有四工具：start_inspection、create_inspection_schedule、get_inspection_task、list_inspection_tasks。
- MCP不连接两个知识库，不读取本地Excel，不要求用户映射、签名公钥或用户JWT。
- 立即创建只表示任务已创建。Skill每15秒查询一次、最多6次；普通后续查询默认立即查一次。
- 本期按用户要求使用传入user_id，不认证它与登录者的对应关系。查询按该账号过滤，服务Token用于连接认证。

## 2. 文件和服务

| 内容 | 路径/说明 |
|---|---|
| 新MCP包 | `D:\project\ops-assistant\ops-mcp-tool\target\mcpserver-inspection-v31.jar` |
| Skill包 | `D:\project\ops-assistant\mateclaw\data\ops-deploy\inspection-assistant.zip`，版本3.1.0 |
| 新配置 | `D:\project\ops-assistant\ops-mcp-tool\data\inspection-mock-v31` |
| MateClaw | 使用现有实例，示例端口18088 |
| MCP Mock | 默认18090，入口`/mcp/inspection` |

Mock阶段只需MateClaw和MCP两个服务，不启动原巡检后台、生产GaussDB、SH服务器或邮件服务。新旧Mock数据目录独立，旧v3包及配置未覆盖。

## 3. 首次初始化：现在只生成两个配置文件

本次开发已经生成默认v31配置，可以直接复用。对新机器/新目录才运行：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\initialize-mock.ps1
```

不需要pwsh，Windows PowerShell5.1直接运行即可。若当前窗口禁止脚本执行，可用`Set-ExecutionPolicy -Scope Process Bypass`。

初始化仅生成：

```text
data/inspection-mock-v31/
  mcp.properties
  connection.json
```

mcp.properties配置MOCK、端口、固定服务Token、本地H2位置、时区、cron方言、模拟完成时长。connection.json用于在MateClaw中填写MCP连接。

不生成modules.xlsx、users.xlsx、签名密钥或mateclaw-inspection.properties；不要求Subject、BusinessUserId、AgentId、工作空间ID或知识库ID。已有配置会拒绝覆盖，平时启动无需重新初始化。

需要指定新测试目录/端口时：

```powershell
.\scripts\inspection\initialize-mock.ps1 -OutputDirectory .\data\inspection-mock-v31\another -Port 18091
```

服务Token默认随机生成且不打印；也可初始化前通过OPS_INSPECTION_SERVICE_TOKEN环境变量提供。不把Token放进Skill提示词。

## 4. 启动MCP

先在旧MCP服务窗口正常Ctrl+C停止占用同一端口的服务，再启动新版：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\run-mock.ps1
```

默认读取v31配置，加载v31 JAR，在18090启动。脚本需要JDK21，会从JAVA_HOME、常见目录或PATH找Java。

另端口验证：

```powershell
.\scripts\inspection\run-mock.ps1 -Port 18091
```

此时客户端URL和测试BaseUrl也要改成18091。两个进程不能同时打开同一个H2文件；并行服务必须用不同配置目录和不同端口。

run-mock使用隔离启动器，不加载原应用的其他业务配置，并禁止改为LIVE。

## 5. MateClaw如何启动

已运行的MateClaw不必因为本次开发重建或重启。需要启动时：

```powershell
Set-Location 'D:\project\ops-assistant\mateclaw'
.\scripts\ops\start-inspection-mateclaw.ps1
```

该脚本沿用现有MateClaw JAR和登录JWT_SECRET，默认18088，不再默认加载MCP生成的身份签名配置，也不读取兄弟项目的MCP配置文件。

JWT_SECRET是MateClaw自己的登录配置，仍需沿用原值；这与本期取消巡检逐用户JWT是两件事。脚本优先使用已有环境变量，其次读取现有`.env.local`，不会生成新登录密钥。

如果你原来用IDEA或其他启动方式，继续使用原方式即可。其他MCP的身份转发配置无需修改；即使旧巡检连接还自动附带身份保留字段，新MCP也会兼容忽略。

## 6. 配置MCP连接并导入Skill

在MateClaw界面配置：

- 连接名：`ops-inspection`。
- 传输：Streamable HTTP。
- URL：`http://127.0.0.1:18090/mcp/inspection`。
- Authorization请求头：使用v31目录connection.json中的值。
- 读取/调用超时：建议至少60秒，覆盖15秒等待和后台接口耗时。

刷新工具后只能看到四个业务工具。仍有目录工具说明连到旧服务或工具列表缓存未刷新。

导入/更新inspection-assistant.zip，确认版本3.1.0，绑定到巡检Agent；不要同时加载旧巡检Skill。Agent工具轮次应容纳Wiki取数、创建和6次查询，建议至少20，复杂清单按实际提高。

## 7. 两个知识库只在MateClaw中绑定

不再执行configure-knowledge-sources.ps1，不在MCP配置KB ID/raw ID/Wiki访问凭据。

在巡检Agent中绑定：

1. 智能运维-用户信息。
2. 智能运维-巡检模块。
3. 现有Wiki只读工具，包括wiki_list_kbs、wiki_search_pages/wiki_semantic_search、wiki_read_page，必要时wiki_list_pages。

原生Wiki工具要求的agentId、kbId、页面slug仍由平台上下文/工具结果提供；这些不是巡检MCP初始化参数。

用户表可沿用QA格式或账号/邮箱字段，但Agent可读页面必须保留完整记录，例如：

```text
业务账号：y00588523
邮箱：xx@gmail.com/yyy@gmail.com
```

先在知识库页面预览中核对：账号和两个邮箱都保留、没有被编译成省略邮箱的摘要；相似账号未混为一条。若只有原始Excel未形成可读页面，先按平台现有流程完成编译或补齐对应资料页。

Skill先检索定位，再读完整记录核对账号；不直接拿相似度最高的片段取第一个邮箱。每次新创建获取该账号当前全部邮箱，查询任务无需读取邮箱。

### 全部模块

模块问题用于识别，答案用于传后台，例如SUBDB→SUBDB数据库。单项识别可按问题检索并读完整QA。

“全部巡检”和“支持哪些模块”需要知识库中的完整清单页面。优先核对Excel编译出的页面是否包含全部问题/答案；只有摘要时，使用平台现有页面维护功能补齐完整表格。该页内容应与Excel对应，更新Excel后同步维护。

wiki_read_page省略maxChars可全文读取，也可按明确章节读取；跨多页必须取完并按答案去重。语义检索topK、页面标题列表、截断摘要均不能证明已获取全部。

没有完整清单时，Skill会提示补齐，不能执行局部结果冒充全部。不会重新启用目录MCP。本次未替用户创建或更新真实知识库页面。

## 8. 工号怎么获得

当前网页对话不保证向Skill暴露登录工号。可靠的无Java改动路径是：

```text
用户：立即巡检SUBDB。
助手：请提供你的业务账号/工号，用于查询报告邮箱和创建任务。
用户：y00588523。
```

之后同一聊天复用工号。也可以第一句说“我是y00588523，立即巡检SUBDB”。不要输入MateClaw内部数字ID代替工号。

用户切换工号后，新创建重新查对应邮箱；已创建任务的当前轮询固定原工号与任务ID。新聊天缺账号会重新询问，不使用全局默认用户。

## 9. MCP快速验证（不依赖知识库）

保持MCP窗口运行，在第二个PowerShell窗口执行：

```powershell
Set-Location 'D:\project\ops-assistant\ops-mcp-tool'
.\scripts\inspection\test-mock-http.ps1
```

预期打印`V3.1 quick HTTP verification passed`。该脚本直接构造演示工号、模块答案和两个example.invalid邮箱，验证四工具、必填/邮箱检查、身份保留字段兼容、创建回执、定时表写入与列表、按传入账号过滤。

不读本地Excel，不调用Wiki，不签用户JWT。每次快速验证创建1个Mock立即任务和1个Mock计划；它不证明真实Skill已经正确读取知识库。

修改测试账号可用`-BusinessUserId`；另端口加`-BaseUrl http://127.0.0.1:18091`。自定义目录用`-ConfigDirectory`。

## 10. 实际15秒轮询与异常场景

正常场景默认30秒完成：

```powershell
.\scripts\inspection\test-mock-http.ps1 -RealTimePolling
```

预期两次附近查询完成并提前退出，每次实际等待约15秒。每次查询只有一次后端读取，次数上限由脚本/Skill控制。

六次无结果场景：先停止MCP，再配置并重启：

```powershell
.\scripts\inspection\set-mock-scenario.ps1 -Scenario Long
.\scripts\inspection\run-mock.ps1
```

第二窗口：

```powershell
.\scripts\inspection\test-mock-http.ps1 -RealTimePolling -ExpectedPollOutcome PENDING
```

Long默认180秒后完成；六次仍未完成会结束本轮。到达完成时间后，用同一账号和任务ID手工查询，应单次返回完成，任务不会被取消。

需要直接验证后续单次查询时：

```powershell
. .\scripts\inspection\mock-client.ps1
Call-InspectionTool 'get_inspection_task' @{
  user_id='y00588523'
  task_id='填写刚才返回的任务ID'
}
```

其他场景均需停止/重启MCP，使新配置作用于新任务：

| Scenario | 行为 | 验证方式 |
|---|---|---|
| Normal | 约30秒完成 | 默认或-RealTimePolling |
| Long | 约180秒完成 | -RealTimePolling -ExpectedPollOutcome PENDING |
| Failure | 约15秒失败 | -RealTimePolling -ExpectedPollOutcome FAILED |
| Transient | 首次查询临时失败 | Agent对话或单次查询后继续，计入轮询预算 |
| Unknown | Mock已建任务但回执不明 | -CreationScenario Unknown；核查原ID不重建 |
| Reject | 明确拒绝创建 | -CreationScenario Rejected |
| Never | 一直未完成 | -RealTimePolling -ExpectedPollOutcome PENDING |

旧任务保留创建时的场景。验证后用Scenario Normal恢复并重启。计时证据写在所用配置目录的polling-verification.json。

## 11. 真实Agent对话验收

必须使用新版Skill和已绑定知识库另做验收：

| 场景 | 预期 |
|---|---|
| 新聊天立即巡检，缺工号 | 先问工号，不猜平台用户ID |
| y00588523有两个邮箱 | Wiki完整取两个邮箱，创建一次并全部传递 |
| 只有相似账号/邮箱冲突 | 不用相似记录，不创建，提示补充资料 |
| 支持哪些模块 | 只读知识库，不问工号、不调用业务MCP |
| 全部巡检 | 完整读取清单并答案去重；不把topK当全部 |
| 缺完整清单 | 明确提示补齐，不局部创建冒充全量 |
| 定时缺时间→补充每天9点 | 承接原模块/工号，补齐后写一次，不建草稿 |
| 立即创建 | 先输出已创建进度，再继续轮询，终态提前停 |
| 六次未完成 | 无第7次；告知稍后查询，后台继续 |
| 普通查询某任务 | 带工号、task_id，一次立即查询，无需邮箱 |
| 查询我的全部任务 | 查询原定时表，标题明确是定时巡检任务 |
| 修改账号或停止等待 | 新操作按新账号；既有轮询固定原账号，停止不取消任务 |

完整30场景见`docs/巡检助手Skill取数与四工具简化方案-v3.1.md`第12节。HTTP验证不能代替LLM对话中的参数提取、进度输出、停止条件和知识库完整性验证。

## 12. 本地数据和真实联调

本地H2仍为两张表：T_SCHEDULED_TASK（原定时表替身）和MOCK_INSPECTION_TASK（模拟原后台立即任务）。没有提交台账、用户映射表或会话草稿表。

连接H2前停止占用该文件的MCP，避免file locked。默认本地连接：

```text
JDBC: jdbc:h2:file:D:/project/ops-assistant/ops-mcp-tool/data/inspection-mock-v31/inspection;IFEXISTS=TRUE
用户: sa
密码: 空
```

真实配置样例：`src/main/resources/inspection/live-v31.properties.example`。需原接口样例、DDL、数据库实例/驱动、cron方言、任务ID格式和多邮箱编码，核实后才切LIVE；独立Mock启动器禁止LIVE。

原后台负责落库执行、脚本、AI分析、报告与发信，MCP不扩展这些功能。查询无邮件投递字段时不声称邮箱已经收到。

旧包/数据目录保留。切换时同步更新MCP、Skill和连接Token；旧Skill与新参数不兼容。旧身份转发如仍启用无需全局关闭；新路径只剥离保留字段。要回退应使用对应旧包、旧Skill和旧配置，真实已创建任务不会因回退撤销。
