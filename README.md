# mcp定制指导

* 在com.szse.mcpserver.custtool下新增tool类，并实现com.szse.mcpserver.tool.McpTool的接口
* 实现String name方法，需要返回定制tool的名字，多个单词之间用下划线连接，如get_current_time
* 实现String description方法，需要返回定制tool的描述，用中文即可，描述该tool实现的能力
* 实现Map<String, Object> inputSchema方法，需要返回定制tool的元数据，需要包含入参类型，入参的名称等
* 实现Object execute方法，定制tool的具体实现逻辑

## 已内置 MCP 工具

企业画像的两个工具和新的法规库检索工具 `search_legal_basis` 由同一个预览开关控制，
目前默认关闭；关闭时不会出现在 `tools/list` 中，也不能通过 `tools/call` 调用：

```yaml
mcp:
  tools:
    preview-enabled: ${MCP_PREVIEW_TOOLS_ENABLED:false}
    disabled-tools: ${MCP_DISABLED_TOOLS:}
```

需要联调时，可设置环境变量 `MCP_PREVIEW_TOOLS_ENABLED=true`（或直接将配置项改为
`true`）并重启服务。还可以通过 `disabled-tools` 按 MCP 工具名关闭任意工具；被关闭的
工具不会出现在 `tools/list` 中，也不能通过 `tools/call` 调用。例如：

```yaml
mcp:
  tools:
    disabled-tools:
      - search_legal_basis
      - query_journal_knowledge_library
```

使用环境变量时，多个工具名以英文逗号分隔：

```text
MCP_DISABLED_TOOLS=search_legal_basis,query_journal_knowledge_library
```

### 案例库-公告库：监管函件检索

工具名称：

```text
search_case_announcement_library
```

功能说明：

* 检索案例库-公告库中的监管函件公告内容
* 下游公告类型固定为 `sourceType=16`，即监管函件
* 可配置是否获取 `access_token`；开启时自动缓存，并在 token 过期前重新获取

下游接口配置在 `src/main/resources/application.yaml`：

```yaml
cninfo:
  base-url: http://webapi.cninfo.com.cn
  token-path: /api-cloud-platform/oauth2/token
  search-path: /api/bigdata/ai_announcement_retrieval_prod
  document-preview-url: ${CNINFO_DOCUMENT_PREVIEW_URL:http://lawqa.sscctest.com/lawqa/document-preview}
  token-enabled: true
  access-key: <AccessKey>
  access-secret: <AccessSecret>
```

`token-enabled: true` 时，检索前自动获取并缓存 `access_token`；设置为 `false` 时不调用 token 接口，检索请求中也不会携带 `access_token`。

检索成功时返回内容为公告对象数组的 JSON 字符串，每个对象包含 `fileName`、
`secCode`、`secName`、`announcementDate`、`fileId`、`contents`、`pdfUrl` 和
`announcementType`。其中 `pdfUrl` 为带有 `type=1` 的公告预览页面地址。

常用入参：

| 参数 | 是否必填 | 说明 |
| --- | --- | --- |
| `question` | 是 | 用户检索问题 |
| `secCode` | 否 | 证券代码，不带市场后缀，例如 `300750` |
| `secName` | 否 | 证券简称 |
| `startTime` | 否 | 公告披露日期开始时间，格式 `YYYY-MM-DD` |
| `endTime` | 否 | 公告披露日期结束时间，格式 `YYYY-MM-DD` |
| `topK` | 否 | 召回段落条数，默认 20，最大 100 |
| `retrieveMethod` | 否 | 检索方法，可选 `embedding`、`keyword`、`hybrid`、`hybrid-rerank` |

调用示例：

```json
{
  "jsonrpc": "2.0",
  "id": "1",
  "method": "tools/call",
  "params": {
    "name": "search_case_announcement_library",
    "arguments": {
      "question": "监管函",
      "secCode": "300033",
      "topK": 1
    }
  }
}
```

请求地址：

```text
POST http://127.0.0.1:8080/mcp/rpc
Content-Type: application/json
```

公告原文下载接口：

```text
GET /api/v1/announcement-documents/download?url={URL 编码后的公告文件 HTTP/HTTPS 地址}
```

例如：

```text
GET /api/v1/announcement-documents/download?url=http%3A%2F%2Fexample.com%2Fannouncement.pdf
```

该接口仅接收 `url` 参数，透传公告文件内容、Range 请求及下载响应头。

### 案例库-企业画像：历史案例检索

工具名称：

```text
search_enterprise_administrative_penalty_cases
search_enterprise_disciplinary_action_cases
```

功能说明：

* `search_enterprise_administrative_penalty_cases`：检索行政处罚历史案例
* `search_enterprise_disciplinary_action_cases`：检索纪律处分历史案例
* 当前企业画像下游接口暂不可用，默认启用 mock 数据，便于先调通 agent 主流程

下游接口配置在 `src/main/resources/application.yaml`：

```yaml
enterprise-profile:
  base-url: http://api.sepic.saas.cn/sepic/epi-rcs-webapp/open/api/v1
  authorization: <authorization>
  mock-enabled: true
```

切换真实接口时，将 `mock-enabled` 改为 `false`，并配置真实 `authorization`。

行政处罚调用示例：

```json
{
  "jsonrpc": "2.0",
  "id": "1",
  "method": "tools/call",
  "params": {
    "name": "search_enterprise_administrative_penalty_cases",
    "arguments": {
      "keyword": "信息披露",
      "caseSearchScope": "TITLE_AND_CONTENT",
      "current": 1,
      "size": 5
    }
  }
}
```

纪律处分调用示例：

```json
{
  "jsonrpc": "2.0",
  "id": "2",
  "method": "tools/call",
  "params": {
    "name": "search_enterprise_disciplinary_action_cases",
    "arguments": {
      "keyword": "股份减持",
      "caseSearchScope": "content",
      "current": 1,
      "size": 5
    }
  }
}
```

### 法规案例库：法规问答

工具名称：

```text
query_regulatory_case_library
```

该工具是 `NEW_RAG_FRAMEWORK/main_stream.py` 中 `query(...)` 流程的 Java 实现，直接运行在本 MCP 服务内，不依赖 Python Web 服务。保留的业务模式包括：

* 普通法规问答：问题分解、机构提取、多路 LakeSearch 检索、深交所第二路补充、排序去重、上下文补全、片段清洗和盘古答案生成
* 法规原文复述：识别法规名和章节条款，读取对应法规原文
* 法律法规 FAQ 对比：`tags` 包含 `文档对比` 时，匹配 FAQ 问题并生成答案
* 上传文件全文对比：`compareEnabled=true`，且 `fileList` 必须恰好包含两个文件名
* 公众号专业解读：`searchEnabled=true`，并行执行原问题搜索和关键词分解搜索
* 多轮问答：`qaHistory` 参与问题改写和最终答案生成

`searchEnabled` 的优先级高于 `compareEnabled`，与原 Python `if/elif` 顺序一致。

所有下游地址、仓库 ID、账号、密钥、超时、重试、默认标签和机构别名均配置在 `src/main/resources/application.yaml` 的 `law-knowledge` 节点：

```yaml
law-knowledge:
  retry-count: 3
  lake-search:
    base-url: https://<lake-search-host>/LakeSearch/SearchServer/12
    insecure-skip-tls-verify: false
    rag-repository-id: <法规知识库 repo id>
    file-compare-repository-id: <全文对比 repo id>
    mock-enabled: true
    mock-resource: classpath:law-mocks/lake-search-searchtext.json
    mock-file-search-resource: classpath:law-mocks/lake-search-files-search.json
    mock-download-resource: file:D:/huawei/接口文档/上市公司国有股权监督管理办法.pdf
    mock-download-resources:
      mock-listed-company-state-owned-equity-supervision: file:D:/huawei/接口文档/上市公司国有股权监督管理办法.pdf
      mock-enterprise-state-owned-assets-transaction-supervision: file:D:/huawei/接口文档/企业国有资产交易监督管理办法.pdf
      mock-prc-enterprise-state-owned-assets-law: file:D:/huawei/接口文档/中华人民共和国企业国有资产法.pdf
      mock-securities-company-internal-control-guidelines: file:D:/huawei/接口文档/证券公司内部控制指引.pdf
      mock-securities-company-governance-guidelines: file:D:/huawei/接口文档/证券公司治理准则.pdf
      mock-securities-company-supervision-regulations: file:D:/huawei/接口文档/证券公司监督管理条例.pdf
      mock-prc-securities-law: file:D:/huawei/接口文档/中华人民共和国证券法.pdf
      mock-enterprise-state-owned-assets-supervision-interim-regulations: file:D:/huawei/接口文档/企业国有资产监督管理暂行条例.pdf
      mock-sse-listed-company-agreement-transfer-guidelines: file:D:/huawei/接口文档/上海证券交易所上市公司协议转让业务办理指引.pdf
      mock-listed-company-takeover-measures: file:D:/huawei/接口文档/上市公司收购管理办法.pdf
      mock-securities-investment-fund-management-company-governance-guidelines: file:D:/huawei/接口文档/证券投资基金管理公司治理准则.pdf
      mock-securities-company-and-fund-management-company-compliance-measures: file:D:/huawei/接口文档/证券公司和证券投资基金管理公司合规管理办法.pdf
      mock-securities-company-proprietary-trading-guidelines: file:D:/huawei/接口文档/证券公司证券自营业务指引.pdf
      mock-prc-company-law: file:D:/huawei/接口文档/中华人民共和国公司法.pdf
      mock-securities-company-proprietary-investment-scope-provisions: file:D:/huawei/接口文档/关于证券公司证券自营业务投资范围及有关事项的规定.pdf
      mock-szse-listed-company-disciplinary-action-standards: file:D:/huawei/接口文档/深圳证券交易所上市公司自律监管指引第 12 号——纪律处分实施标准.pdf
      mock-listed-company-fund-transactions-and-guarantees-guideline-8: file:D:/huawei/接口文档/上市公司监管指引第8 号——上市公司资金往来、对外担保的监管要求.pdf
      mock-listed-company-information-disclosure-measures: file:D:/huawei/接口文档/上市公司信息披露管理办法.pdf
  pangu:
    chat-url: http://<pangu-host>/v1/chat/completions
    quick-chat-url: http://<pangu-host>/v1/chat/completions
  internet-search:
    token-url: http://<search-host>/openApi/v1/get-token
    query-url: http://<search-host>/openApi/v1/algo/news/query
```

当 LakeSearch 只能通过 `https://IP:port` 访问，且服务端证书的 SAN 不包含该 IP 时，可临时将
`insecure-skip-tls-verify` 设置为 `true`。该开关只作用于配置的 LakeSearch 基础路径，但会跳过其证书链和主机名校验；生产环境应优先改用证书 SAN 中的域名，或重新签发包含该 IP SAN 的证书。

当前 `mock-enabled: true`，普通法规检索、检索片段上下文补全和法规原文复述会读取
`src/main/resources/law-mocks/lake-search-searchtext.json`。`search_legal_basis` 的文档查询会读取
`src/main/resources/law-mocks/lake-search-files-search.json`，文档下载则读取
`mock-download-resources` 按文档 ID 指定的本地 PDF（未命中时兼容回退到
`mock-download-resource`）；这些流程都不会访问不可达的 LakeSearch
`searchtext`、`files/search` 或 `files/{file_id}` 接口。
将其改为 `false` 即恢复真实 LakeSearch 调用。现有 mock 只包含用户提供的法规检索结果，FAQ 对比和上传文件全文对比仍需真实 LakeSearch 服务。

#### 法规文档下载 HTTP 接口

法规原文可通过普通 HTTP 接口按 LakeSearch 文档 ID 流式下载；该接口不是 MCP 工具，
不会出现在 `tools/list` 中：

```http
GET /api/v1/regulatory-documents/{fileId}/download
```

请求无 Body。服务端使用 `law-knowledge.lake-search` 中配置的凭证访问 LakeSearch，
不会把调用方的 `Authorization` 或 `Cookie` 转发给下游。接口透传文件相关响应头、
下游错误状态及错误响应体，并支持将 `Range`、`If-Range` 传递给 LakeSearch。

```bash
curl -OJ "http://localhost:8080/api/v1/regulatory-documents/<file-id>/download"
```

`search_legal_basis` 的 Planner 和条文提取提示词分别位于
`src/main/resources/law-prompts/legal-basis/planner_prompt.txt` 与
`extractor_prompt.txt`。应用启动时会一次性加载到内存。Planner 在一次调用中使用
`exchange_rules`、`securities_compliance`、`laws_and_regulations` 三个专家视角；
程序按标准化法规名称去重，并通过 `expert_types` 保留全部专家来源。

入参说明：

| 参数 | 是否必填 | 说明 |
| --- | --- | --- |
| `query` | 是 | 用户问题 |
| `tags` | 否 | 法规来源机构；包含 `文档对比` 时进入 FAQ 对比 |
| `fileList` | 否 | 全文对比文件名列表，必须恰好两个 |
| `searchEnabled` | 否 | 是否启用公众号专业解读，默认 `false` |
| `compareEnabled` | 否 | 是否启用上传文件全文对比，默认 `false` |
| `qaHistory` | 否 | 历史对话列表，元素支持 `role`、`content`、`time` |

返回文本是 JSON，包含 `errorFlag`、`answer`、`mode` 和 `subQueries`。`answer` 保留原服务的 SSE 文本格式。主要错误码与 Python 一致：`1` 非法规问题、`2` 原文未找到、`3` 对比参数或 FAQ 匹配失败、`4` 联网查询异常、`6` 未检索到法规片段。

### 期刊知识库：关键词检索

工具名称：

```text
query_journal_knowledge_library
```

期刊知识库复用法规知识库的检索、排序、上下文补全、片段清洗和响应模式，但使用独立的
LakeSearch 账号及仓库：

```yaml
law-knowledge:
  journal-knowledge:
    username: ${JOURNAL_KNOWLEDGE_USERNAME:}
    password: ${JOURNAL_KNOWLEDGE_PASSWORD:}
    repository-id: ${JOURNAL_KNOWLEDGE_REPOSITORY_ID:}
```

`query` 为必填检索关键词，`tags` 为可选过滤条件。返回文本仍为包含
`errorFlag`、`answer`、`mode` 和 `subQueries` 的 JSON，不改变现有 MCP 协议响应结构。

普通法规问答示例：

```json
{
  "jsonrpc": "2.0",
  "id": "3",
  "method": "tools/call",
  "params": {
    "name": "query_regulatory_case_library",
    "arguments": {
      "query": "上市公司发生重大诉讼时应当如何披露？",
      "tags": ["深圳证券交易所"],
      "qaHistory": []
    }
  }
}
```

### 法律依据精准检索

工具名称：

```text
search_legal_basis
```

法规全文查询、下载和解析会按法规并行执行，法条模型过滤会按文档批次并行执行；同一
法规的别名查询仍按顺序回退。并发数可通过以下配置或对应环境变量调整：

```yaml
legal-basis-search:
  # 法规原文预览页；rule_url 会自动追加 url（文档 ID）、title（文档名）和 type=0。
  document-preview-url: ${LEGAL_BASIS_DOCUMENT_PREVIEW_URL:http://lawqa.sscctest.com/lawqa/document-preview}
  filter-unverified-rules: ${LEGAL_BASIS_FILTER_UNVERIFIED_RULES:true}
  document-concurrency: ${LEGAL_BASIS_DOCUMENT_CONCURRENCY:4}
  extractor-concurrency: ${LEGAL_BASIS_EXTRACTOR_CONCURRENCY:3}
  executor-queue-capacity: ${LEGAL_BASIS_EXECUTOR_QUEUE_CAPACITY:100}
  consensus:
    planner:
      enabled: ${LEGAL_BASIS_PLANNER_CONSENSUS_ENABLED:true}
      agreement-threshold: ${LEGAL_BASIS_PLANNER_AGREEMENT_THRESHOLD:0.8}
      minimum-votes: ${LEGAL_BASIS_PLANNER_MINIMUM_VOTES:2}
      attempt-candidate-top-n: 3
      concurrency: ${LEGAL_BASIS_PLANNER_CONCURRENCY:2}
    extractor:
      enabled: ${LEGAL_BASIS_EXTRACTOR_CONSENSUS_ENABLED:true}
      initial-attempts: ${LEGAL_BASIS_EXTRACTOR_INITIAL_ATTEMPTS:3}
      max-attempts: ${LEGAL_BASIS_EXTRACTOR_MAX_ATTEMPTS:3}
      agreement-threshold: ${LEGAL_BASIS_EXTRACTOR_AGREEMENT_THRESHOLD:1.0}
      minimum-votes: ${LEGAL_BASIS_EXTRACTOR_MINIMUM_VOTES:2}
      attempt-concurrency: ${LEGAL_BASIS_EXTRACTOR_ATTEMPT_CONCURRENCY:9}
```

当前 Extractor 对每个法规批次固定并发调用3次并按两票通过；`extractor-concurrency`
控制同时处理的批次数，`attempt-concurrency` 控制所有批次共享的模型调用并发数。默认值9
可支持3个批次分别并发3次。Planner 和 Extractor 都可以通过 `initial-attempts: 2`、
`max-attempts: 3` 恢复“2+1”模式，也可以通过各自的 `enabled` 开关回退为单次调用。

Planner 每次最多返回3部统一排名的法规，不再要求模型输出主观置信度；三次结果按规范化
法规名称投票，至少两票进入核心候选，同票时依次比较平均名次和第一名次数，普通单例不保留。
Extractor 按“来源文件 + 规范化条号”投票，并仅允许能在原文中定位的条文参与共识。明确引用
的法规始终进入原文核查；明确引用到具体条号时，未形成多数票的法条可以
`CITATION_REVIEW` 状态保留供复核。

该工具面向智能体法规检索步骤，依次执行：

1. DeepSeek-Pro 多次规划候选法规，并按法规名称、投票次数、平均名次和显式引用合并候选；
2. 使用 LakeSearch `/{repo_id}/files/search` 按候选法规名称查询文档 ID；
3. 使用 LakeSearch `/files/{file_id}` 下载原始文档，并解析 PDF、DOC/DOCX、
   PPT/PPTX、XLS/XLSX、TXT 等常见格式；
4. 将客户问题与解析后的文档原文一并交给 DeepSeek-Flash，按条文边界分批多次提取；
5. 对规范化条号取共识、按相关度稳定排序，并校验模型返回的条文确实存在于下载原文。

模型接口采用 OpenAI-compatible `POST /v1/chat/completions` 响应格式。建议通过部署环境提供配置：

```yaml
legal-basis-search:
  repository-id: ${LEGAL_BASIS_REPOSITORY_ID:}
  top-n: ${LEGAL_BASIS_TOP_N:}
  candidate-document-top-n: 3
  minimum-relevance-score: 3
  filter-unverified-rules: ${LEGAL_BASIS_FILTER_UNVERIFIED_RULES:true}
  article-batch-max-chars: 24000
  max-batches-per-document: 8
  max-document-chars: 2000000
  planner:
    url: https://api.deepseek.com/chat/completions
    model: deepseek-v4-pro
    api-key: ${DEEPSEEK_API_KEY:}
    max-tokens: 8000
    temperature: 0.0
    top-p: 1.0
    thinking-enabled: true
  extractor:
    url: https://api.deepseek.com/chat/completions
    model: deepseek-v4-flash
    api-key: ${DEEPSEEK_API_KEY:}
    max-tokens: 16000
    temperature: 0.0
    top-p: 1.0
    thinking-enabled: false
```

`top-n` 配置后会覆盖 `search_legal_basis` 调用参数中的 `topN`；留空时仍使用调用方传入的
`topN`（未传时默认 8）。`repository-id` 未配置时复用
`law-knowledge.lake-search.rag-repository-id`。DeepSeek 官方
接口只从环境变量 `DEEPSEEK_API_KEY` 读取 Bearer API Key，不使用 Pangu 地址或认证。

调用示例：

```json
{
  "jsonrpc": "2.0",
  "id": "5",
  "method": "tools/call",
  "params": {
    "name": "search_legal_basis",
    "arguments": {
      "query": "上市公司发生重大诉讼时应当履行哪些信息披露义务？",
      "coreQuestion": "重大诉讼触发信息披露的条件和时点",
      "entities": "上市公司（信息披露义务人）、投资者（信息接收方）",
      "key_facts": "上市公司发生重大诉讼；诉讼可能对公司经营产生重大影响",
      "topN": 8,
      "tags": ["中国证券监督管理委员会", "深圳证券交易所"]
    }
  }
}
```

全文对比示例：

```json
{
  "jsonrpc": "2.0",
  "id": "4",
  "method": "tools/call",
  "params": {
    "name": "query_regulatory_case_library",
    "arguments": {
      "query": "比较两个版本的主要修订内容",
      "fileList": ["旧版规则.docx", "新版规则.docx"],
      "compareEnabled": true
    }
  }
}
```

## 运维 MCP

本项目的 `POST /mcp/ops` 单独提供两个工具。现有 `/mcp/rpc` 工具目录保持独立。

| 工具 | 参数 | 执行 |
| --- | --- | --- |
| `restart_service` | `service`、`nodes`、`approval_id` | 以服务账号并发执行各节点的 `stopapp && startapp`，按审批编号和节点保存结果 |
| `service_status` | `service`、`nodes` | 以服务账号执行 `status`，返回各节点结果 |

服务名使用小写 Linux 账号名。每次调用接受 1 至 16 个去重后的 IPv4 地址，全局同时最多执行四个节点。SSH 使用专用私钥与已验证的 `known_hosts`，连接或执行结果不明确时返回 `UNKNOWN`。已发起过的审批编号和节点组合不会重复重启。

通过 `OPS_MCP_TOKEN`、`OPS_SSH_IDENTITY`、`OPS_SSH_KNOWN_HOSTS`、`OPS_LEDGER` 环境变量部署，客户端使用 `Authorization: Bearer <token>`。员工通过 MateClaw 原生外部 MCP 连接调用工具。

重启前，MCP 向 `OPS_APPROVAL_VERIFICATION_URL` 发送 JSON `{approvalId, service, nodes}`，并在 `X-Ops-Approval-Key` 请求头中携带 `OPS_APPROVAL_VERIFICATION_KEY`。校验服务返回 HTTP 204 后才能执行重启。状态查询只需 MCP 连接凭据。完整编译和部署见相邻 MateClaw 项目的 `scripts/ops/README.md`。
