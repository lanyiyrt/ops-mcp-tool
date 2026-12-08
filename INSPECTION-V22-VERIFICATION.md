# v2.2 开发与验证记录

日期：2026-12-07（Asia/Shanghai）。实现范围：双Excel来源、无MCP草稿、答案列模块映射、当前用户全部邮箱、通用执行Mock及直接提交。真实后台/原调度器未接入，未发送真实邮件。

## 已完成

- MateClaw本次巡检新增的Java提供器/接口/分支及专用测试已撤回，原三处MCP运行时文件与巡检前HEAD一致。新Jar中不含旧InspectionInvocationContextProvider或McpBusinessContextContributor。
- Skill 2.2.0已打包，8工具，取消旧草稿和脚本参数。
- 原模块Excel的只读副本用于目录，60条、大小写、答案映射、分页/全量、版本变化均验证。
- Wiki原材料元数据/固定材料ID/下载/凭据与重定向控制通过本地HTTP协议测试；也支持两个源单独覆盖连接设置。
- 当前账号精确邮箱查询、双邮箱、非法/冲突阻止新建、冻结快照和逐地址模拟结果已验证。
- 同request_id并发防重、参数冲突、显式再次执行、按request_id核实及归属校验已验证。
- 通用Mock生命周期、HTML/JSON、归档、文件完整性、模拟计划/显式子执行通过。
- Windows PowerShell 5.1初始化、本地HTTP验证、Wiki源配置脚本及脚本语法验证通过。
- v1迁移单元测试通过；实际旧库9条记录只读导入到data/inspection-mock-v2/migration-check。源H2保留，默认新库未被覆盖。
- 原始D盘模块Excel SHA-256仍为203126a8b98c57a48ba02c1ceef929b4b40a35e5fef996056119849bae8236c2，未修改。

## 自动化结果

| 范围 | 测试数 | 失败/错误 |
| --- | ---: | --- |
| MCP巡检、源读取、迁移、真实适配器本地桩、既有ops回归 | 34 | 0/0 |
| MateClaw身份、包装器、发现、缓存、既有ops与飞书卡片回归 | 35 | 0/0 |

这是明确范围内的69项测试，不代表全仓所有测试通过，也不表示140项自然语言用例已在真实模型上全部人工跑完。原项目此前记录的无关全量失败未纳入本次改造。

最新打包文件：

- ops-mcp-tool/target/mcpserver-0.0.1-SNAPSHOT.jar
- mateclaw-3.0.0/mateclaw-server/target/mateclaw-server-ops.jar
- mateclaw-3.0.0/data/ops-deploy/inspection-assistant.zip

HTTP自测最近一次成功示例：执行b49f00fdb22b4f11807e4511cb7bf3b0，计划680bda404f6846b5982f7b703990c898；使用LOCAL_EXCEL模块和合成用户表，2个收件人，未真实AI/发信。每次运行生成4条新记录。

## 需要环境配置后验收

1. 在真实MateClaw知识库导入模块表和用户表，提供固定kbId/rawId及有读取权限的凭据，再验证MATECLAW_WIKI_EXCEL。
2. 更新连接、8工具和Skill绑定，在已有模型上按启动手册V01—V20验证自然语言选择、取消、插入查询与回复。
3. 原/system_inspection、多邮箱字段、真实定时表DDL/唯一约束/字段长度/cron、原调度器和邮件结果，取得真实契约后再启用LIVE。

未使用生产数据库、远端脚本、真实AI模型或SMTP完成本次自动化。临时HTTP验收服务已停止，可按 [启动与验证手册](INSPECTION-V22-START-AND-VERIFY.md) 启动。