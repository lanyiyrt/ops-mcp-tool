# 巡检助手 v3.0 实现与验证记录

日期：2026-12-07（Asia/Shanghai）。本次交付为本地Mock开发完成，真实知识库授权、原后台接口、GaussDB和模型对话仍需部署环境验收。

## 实现

- MateClaw沿用原Java身份转发，没有新增巡检专用Java业务代码。
- 默认API v3：start_inspection、get_inspection_task、create_inspection_schedule、list_inspection_tasks；另保留只读list_inspection_items用于完整目录。
- 创建传Excel答案，服务端可信账号精确获取全部邮箱；不收模型user_id/邮箱/任意SQL；不再要求request_id/catalog_version。
- 立即任务只确认创建。查询接受wait_seconds=0或15，每次仅查一次，不占用事务等待；Skill控制最多6次及提前结束，手工查询默认不等待。
- 定时计划直接操作原表适配，不以本地提交台账作为查询历史前置条件；本人原表分页可包含MAAS旧计划。
- LIVE查询适配增加用户归属核验、终态映射和可配置结果字段保留，没有邮件字段就不推断投递成功。
- Mock改为时间驱动，两张测试表；不生成报告归档或模拟脚本/邮件流水线。
- 支持明确的SPRING_6与UNIX_5 cron校验，保持原表达式，不擅自转换方言；未知方言拒绝。
- 保留API v2兼容实现和旧数据，使用独立v3目录；默认工具不暴露旧报告和模拟触发。

## 自动化检查

相关巡检测试共55项，0失败、0错误，覆盖原有回归及新增v3行为。检查包括：

- 真实60行模块样例、答案映射、完整分页、大小写和授权、双邮箱和异常资料。
- 立即回执、时间驱动而非查询推进、无异常的正常终态、执行失败、临时查询失败。
- 六次未完成后任务仍可完成，手工查询不等待、等待中断、无本地提交台账。
- 原表历史计划可见、固定参数化查询、本人过滤及分页。
- LIVE HTTP请求保留用户/全部邮箱；历史结果字段、空结果、归属不符、未知状态及提交编号不一致。
- LIVE Spring组件装配不需要inspectionDataSource或InspectionStore。
- 两种cron字段数、范围、命名星期/月及拒绝不支持的扩展。

测试命令：

```powershell
$env:JAVA_HOME='C:\Program Files\Java\latest\jdk-21'
& 'D:\project\ops-assistant\mateclaw-3.0.0\mateclaw-server\target\local-tools\apache-maven-3.9.11\bin\mvn.cmd' '-Dtest=com.szse.mcpserver.inspection.*Test' test
```

没有把这些检查声称为整个仓库的全量测试。MateClaw未改Java业务代码，Skill另外使用其真实SkillFrontmatterParser/SkillManifestParser解析并检查ZIP一致性，验证版本3.0.0、4条约束及引用文件完整。

## 打包服务与真实时间检查

使用Windows PowerShell5.1运行初始化、场景配置和HTTP检查，MCP独立启动成功。没有停止用户原先运行的18088/18090服务；本次验证服务使用18091/18092和独立数据目录。

1. 普通HTTP检查通过：5工具、60模块、答案映射、身份/cron/等待参数校验、创建回执、原表计划创建和列表。
2. 正常30秒场景：任务`8wkphvc3w1`，第1次PENDING、第2次COMPLETED；两次调用约15.24秒、15.25秒，提前结束。
3. 长任务180秒场景：任务`crw1w99mu6`，连续6次PENDING；各次调用约15.24—15.26秒，六次后脚本退出，任务未被取消。
4. 到达完成时间后对同一个`crw1w99mu6`做单次wait_seconds=0查询，约0.44秒返回COMPLETED，未重新创建任务。
5. 计时证据分别保存在本地默认配置目录及verification-long子目录的polling-verification.json，不包含服务Token和签名私钥。
6. 双知识库配置脚本在隔离副本上通过Windows PowerShell5.1验证，保持执行模式MOCK；没有以此声称实际知识库访问成功。

HTTP脚本执行的是Skill设计的调用顺序，证明等待工具及后台行为可用；它不能证明实际LLM每次都会遵守6次上限或正确输出进度消息。实际Agent仍需导入新版Skill、绑定知识库后完成对话验收。

## 交付与运行状态

- 新MCP包：target/mcpserver-inspection-v3.jar。
- Skill包：相邻mateclaw-3.0.0/data/ops-deploy/inspection-assistant.zip。
- 默认Mock配置：data/inspection-mock-v3，LOCAL_EXCEL读取真实模块副本和合成双邮箱用户表。
- 用户现有MateClaw Agent/Skill/MCP绑定没有自动更新；请按启动手册成套切换。
- 首次沿用原JAR文件名打包时遇到在用文件的重命名失败，随后改为独立v3产物；旧文件名目标已恢复为可执行的兼容包。旧进程未由本次开发重启，切换时应在原服务窗口正常停止后启动新包。

## 尚未验收

两个真实知识库原始文件访问和授权、真实Agent对话、生产数据库实例/DDL/驱动、原HTTP结果/状态与归属契约、多邮箱实际发送、cron原调度器执行、原task_id约束。

本版本LIVE适配在缺少已验证契约时拒绝相关操作，不会用Mock通过代替生产验收。启动与36个对话场景入口见INSPECTION-V3-START-AND-VERIFY.md。
