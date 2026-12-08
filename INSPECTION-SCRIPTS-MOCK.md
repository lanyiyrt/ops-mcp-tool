# 历史脚本Mock与当前模块Mock

> 历史版本资料。当前v3.1通过Skill读取两个知识库、MCP仅四业务工具；请使用 [v3.1启动与验证手册](INSPECTION-V31-START-AND-VERIFY.md)。

v2.2默认使用智能运维-巡检模块Excel的60个后台模块，以及一套通用模块Mock。Oracle模块不等于旧oracle-orddb-awr；Redis模块不等于主备切换。默认创建工具不接受hours、expiry_days或脚本路径，也不回退18项旧演示配置。

原MockScriptAdapters、ScriptCapabilityAdapter等保留作历史能力参考，不在默认新建入口调用；未来直接脚本巡检需独立契约。已完成旧报告可经迁移按归属读取，未完成旧记录不自动改为新模块续跑。

当前模块模拟：受理→查询推进采集→合成分析→HTML/JSON/归档→逐邮箱模拟交付。没有真实SSH、SQLPlus、TLS、UDP、LLM或SMTP。不需要为60个模块分别实现采集器。

详见 [启动与验证](INSPECTION-V22-START-AND-VERIFY.md)。