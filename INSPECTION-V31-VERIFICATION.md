# 巡检助手 v3.1 实现与验证记录

日期：2026-12-08，Asia/Shanghai。

## 实现范围

本次按已审核的Skill取数与四工具方案开发。MateClaw平台Java/前端/登录未修改；Skill和辅助启动/打包检查脚本已更新。

默认发布版本3.1.0，内部接口契约编号4。四个工具接收显式业务user_id；创建还接收模块答案和全部recipient_emails。没有目录工具，没有MCP侧知识库读取、模块存在性检查、静态账号映射和逐用户JWT前置条件。保留连接层服务Token、参数格式检查、固定SQL、原接口适配与时间驱动Mock。

旧v2/v3代码仅作兼容，默认装配不产生KnowledgeWorkbookSource、InspectionCatalog、InspectionUserProfileProvider、InspectionIdentityVerifier或InspectionStore实例。旧包/数据目录保留，新包文件名和默认配置目录独立。

Skill通过既有Wiki取完整账号/模块记录；无工号先问，完整清单不足则不执行“全部”冒充全量。立即创建后同一账号/ID每15秒查一次、最多6次，普通查询只查一次。

## 自动化验证

巡检相关测试共75项，0失败、0错误，包含旧版本回归及20项新增v3.1检查。重点覆盖：

- 恰好四工具；工具描述携带cron方言和时区。
- 无知识库、公钥、用户映射配置的Mock/LIVE组件装配；无本地提交台账。
- 原生MCP SDK发现版本3.1.0并在无用户JWT时创建任务。
- 显式user_id、模块答案和双邮箱透传；格式、去重、数量、缺字段及控制字符检查。
- 旧MateClaw保留字段兼容剥离；仅连接层服务Token为必需认证。
- 查询按每次传入账号过滤，原计划表历史数据分页、参数化SQL。
- 本地HTTP/数据库替身上的LIVE适配：原接口传完整参数、多邮箱编码、原表INSERT/SELECT、历史结果字段。
- 时间驱动执行，查询不会推进阶段；空异常结果、失败、临时查询失败、提交不明、中断等待和后续单次查询。

这些是相关测试，未宣称全仓库所有测试通过。LIVE适配检查使用本机HTTP和H2替身，不是生产联调。

```powershell
$env:JAVA_HOME='C:\Program Files\Java\latest\jdk-21'
& 'D:\project\ops-assistant\mateclaw-3.0.0\mateclaw-server\target\local-tools\apache-maven-3.9.11\bin\mvn.cmd' '-Dtest=com.szse.mcpserver.inspection.*Test' test
```

## Windows PowerShell5.1与实际服务检查

1. 初始化只生成mcp.properties和connection.json；没有Excel副本、用户映射、签名文件或MateClaw附加配置。
2. 重复初始化已有目录会拒绝，原mcp.properties哈希保持不变。
3. 最小配置启动独立MCP成功，真实HTTP检查通过四工具、完整参数、保留字段兼容、缺字段和邮箱检查、原表计划创建/列表。
4. 普通30秒场景任务`6fchj974gp`：第1次PENDING、第2次COMPLETED；每次约15.01秒，提前退出。
5. 长任务180秒场景`4iwtgvdyvs`：连续6次PENDING，每次约15.01—15.02秒，六次后退出，后台任务未取消。
6. 后续对同一账号/ID省略wait_seconds查询，约0.19秒返回COMPLETED，未重新创建任务。

计时证据位于data/inspection-mock-v31/polling-verification.json及其verification-long子目录的同名文件。测试使用端口18091/18092和独立数据文件，临时服务在收尾时停止。

## Skill验证

使用MateClaw实际SkillFrontmatterParser/SkillManifestParser读取Skill3.1.0，验证4条约束、7个引用文件和ZIP根目录/源码一致性通过。Skill包共有8项：SKILL.md及7个references文件。

此检查验证格式与安装包完整性，不代替真实LLM对话。没有自动安装到用户Agent、修改真实知识库页面或提交真实巡检任务。

## 交付

- target/mcpserver-inspection-v31.jar。
- 相邻MateClaw项目data/ops-deploy/inspection-assistant.zip，版本3.1.0。
- data/inspection-mock-v31最小Mock配置。
- INSPECTION-V31-START-AND-VERIFY.md：各服务启动、知识库绑定、参数样例、轮询和异常验证。
- docs/巡检助手Skill取数与四工具简化方案-v3.1.md：审核方案及30项场景。

## 尚需环境验收

- 两个真实知识库是否可由Agent读取到完整原文，用户双邮箱和完整模块清单是否保真。
- 真正Agent是否正确询问工号、取全部邮箱和模块答案、输出进度、停止在第6次、普通查询仅一次。
- 原HTTP契约、生产DDL/实例/驱动、任务ID、cron方言、多邮箱格式及真实调度/发信。

MCP直测只证明传参和执行适配正确，不能据此宣称Skill已经完成真实知识库取数或生产报告已发送。
