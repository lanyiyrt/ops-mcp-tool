# 巡检助手 v3.1

当前新服务器部署采用“仅代码与Skill、重新配置环境”。统一编译/启动命令见[新服务器部署说明](../mateclaw/scripts/ops/inspection-setup.md)。独立巡检构建命令为`mvn -Pinspection-standalone clean package -DskipTests`，产物`target/inspection-standalone/ops-inspection-mcp.jar`；不包含旧application.yaml、其他业务MCP类和本地数据。下列旧包名和迁移数据记录为历史说明。

当前入口是 [v3.1启动与验证手册](INSPECTION-V31-START-AND-VERIFY.md)，[实现与验证记录](INSPECTION-V31-VERIFICATION.md)。Skill负责业务工号、知识库邮箱与模块取数，MCP仅四业务工具，接收显式参数，不依赖知识库、用户映射或逐用户JWT。构建包target/mcpserver-inspection-v31.jar，Skill3.1.0。

脚本默认配置为data/inspection-mock-v31。以下v3/v2说明为历史版本，当前使用上面的v3.1入口。

## v3.0历史说明

当前入口是 [v3.0启动与验证手册](INSPECTION-V3-START-AND-VERIFY.md)，构建包为`target/mcpserver-inspection-v3.jar`，Skill版本3.0.0。四个业务工具加一个完整目录只读工具；创建立即返回已创建，由Skill每15秒查询一次、最多6次。生产不依赖本地提交台账。

实现与检查记录见 [v3.0验证记录](INSPECTION-V3-VERIFICATION.md)。下面保留v2.2历史说明；脚本默认配置已经切换v3，旧工具参数不能直接照用。

## v2.2历史说明

入口 `/mcp/inspection`，8个业务工具；用户身份使用MateClaw原有签名JWT。会话补参数由MateClaw处理，MCP不保存草稿。模块来自Excel知识库“智能运维-巡检模块”：问题为module_id，答案为后台inspection_items值。用户邮箱来自另一份Excel源，按可信业务账号精确读取全部地址。

完整操作请看 [启动与验证手册](INSPECTION-V22-START-AND-VERIFY.md)。设计历史见 [v2.2方案](docs/巡检助手双知识库模块改造方案-v2.2.md)。

已实现：本地/既有Wiki原始Excel读取、60条真实模块、大小写匹配、分页与版本、完整参数立即/定时创建、request_id防重及冲突、多邮箱快照、归属查询、通用模块模拟生命周期/报告/逐邮箱交付、显式计划触发、只读v1迁移。

默认 `data/inspection-mock-v2` 为真实模块副本+合成用户表+MOCK执行。导入两份Excel并运行configure-knowledge-sources.ps1后可验证真实知识库；不会因为读取真实知识库就真实巡检或发信。

真实后台适配器提供已验证契约门槛、答案映射及多邮箱编码骨架，未连接生产。原后台/调度器契约、实际Wiki授权和实际模型对话需环境联调。旧18项脚本目录不作为新模块回退；不支持草稿工具、脚本专用参数、一次性预约或已创建计划编辑/删除。
