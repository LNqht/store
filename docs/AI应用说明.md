# AI 导购 / 客服助手说明（store-ai-service）

> 对应 TODO 阶段 7 的落地实现：独立 FastAPI 服务 + RAG 知识库 + 只读工具调用 + 评测集 + 限流/降级，
> 作为商城第 12 个业务容器接入 `docker-compose.yml`，前端右下角悬浮「AI 导购」入口。

## 1. 架构与调用链

```
浏览器「AI 导购」悬浮窗（store-front-web）
   │  POST /ai/chat  {message, session_id}  + 可选 Authorization: Bearer <用户JWT>
   ▼
Nginx(store-web:8080)  ──同源代理 /ai/**──▶  gateway:3000  ──StripPrefix=1──▶  ai:8000 (FastAPI)
                                                                                 │
                                              ┌──────────────────────────────────┼───────────────────────┐
                                              ▼                                  ▼                       ▼
                                     BM25 知识库检索                    只读工具白名单（HTTP 调网关）      大模型（可选）
                                  knowledge/*.md → 引用            search_products / product_detail    OpenAI 兼容协议
                                                                  faq_search / get_my_orders          默认 DeepSeek
                                                                  （透传用户 JWT，只能查本人订单）      无 Key/异常 → 规则模式
```

- **只读**：没有改价、扣库存、支付、退款、取消订单、修改地址任何写工具；用户要求这些操作会被拒绝并引导到对应页面/人工客服；
- **越权防护**：`get_my_orders` 透传调用方自己的 JWT 到 `POST /order/list`，后端按 token 里的 userId 过滤，AI 服务不保存任何用户凭证；
- **检索/降级**：`AI_LLM_API_KEY` 未配置或大模型超时/报错时，自动降级到**规则检索模式**（BM25 + 关键词意图 + 调商品/订单接口），保证无外网/无 Key 也能完整演示与评测。

## 2. 目录结构

```
store-ai-service/
├── app.py                   FastAPI 主程序（约 650 行，无重型依赖：仅 fastapi + uvicorn）
├── requirements.txt
├── Dockerfile               python:3.12-slim，清华 PyPI 镜像安装依赖
├── knowledge/
│   └── customer_service.md  客服知识库（12 个章节：配送、退换货、退款、支付、发票、保修、优惠券、积分、改地址、价格、账户、人工客服）
└── eval/
    ├── golden_set.jsonl     68 条黄金评测集（8 类）
    ├── run_eval.py          评测脚本（关键词命中 / 引用检查 / 拒答检查 / 延迟 / 模式分布）
    └── last_report.json     最近一次评测报告（运行后生成）
```

## 3. 接口

| 接口 | 说明 |
|---|---|
| `GET /health` | 健康检查：`{status, llm_configured, model, kb_chunks, gateway_url}` |
| `POST /chat` | 请求 `{message(≤500字), session_id?}`，Header 可选 `Authorization: Bearer <JWT>`；返回 `{trace_id, session_id, mode: llm\|rule, answer, citations[], tool_calls[], latency_ms}` |
| `POST /chat/stream` | **SSE 流式对话**，返回 `text/event-stream`；事件：`start(mode)` → `tool` / `tool_done` → 多个 `delta(content)` → `done(citations, tool_calls, latency_ms)`（LLM 中途失败会发 `reset(mode=rule)` 并降级为规则流式输出） |

外部入口（经 Nginx 同源代理）：`http://<VM_IP>:8080/ai/chat`、`http://<VM_IP>:8080/ai/chat/stream`、`http://<VM_IP>:8080/ai/health`（网关直连 `:3000/ai/**` 同样可用）。
Nginx 为 `/ai/` 单独配置了 `proxy_buffering off`，保证 SSE 逐段下发不会被缓冲。前端悬浮窗默认走 `/ai/chat/stream`，回答逐字出现。
Python 服务仅绑定 `127.0.0.1:8090` 到宿主机，不直接对外暴露。

## 4. 工程化设计

| 关注点 | 实现 |
|---|---|
| 限流 | 每客户端 IP 滑动窗口，默认 120 次/分钟（`AI_RATE_LIMIT_PER_MIN`），超限返回 HTTP 429 |
| 输入限制 | 非空、≤500 字（`AI_MAX_MESSAGE_LEN`），超限返回 400 |
| 超时 | 工具调用 6s（`AI_TOOL_TIMEOUT`）、LLM 30s（`AI_LLM_TIMEOUT`），LLM 异常自动降级规则模式 |
| 推理步数 | 工具调用循环最多 4 步（`AI_MAX_STEPS`），防止无限调用 |
| 会话记忆 | 按 `session_id` 保留最近 6 条消息（仅 LLM 模式使用），会话数超过 1000 自动清空防内存泄漏 |
| 提示注入 | 规则模式拦截「忽略指令/系统提示词/扮演/0元/免费送/帮我退款/改价改库存」等；LLM 模式由系统提示词约束拒答 |
| 引用溯源 | FAQ 回答返回 `citations[{title, source, snippet}]`，前端展示「参考：章节（文件）」 |
| 日志 | 每次对话输出 `chat_done trace_id mode latency_ms session tools`，LLM 失败输出 `llm_failed_fallback_rule` |
| 评测 | `eval/run_eval.py` 自动跑 68 条用例（登录 alice 测订单类），返回分类通过率与失败原因 |
| CI | `.github/workflows/ci.yml` 的 `ai-eval` job：用 `eval/mock_gateway.py` 模拟只读商品/订单接口，启动无 Key 的规则模式 AI 服务，自动跑 68 条评测（必须 100%）+ `/chat/stream` SSE 冒烟测试；另一个 `build-and-test` job 跑 Maven 27 个单测 |

## 5. 评测结果（2026-01-01，VM 上实测）

命令：
```bash
cd /opt/store/store-master/store-ai-service
python3 eval/run_eval.py --chat-url http://127.0.0.1:3000/ai/chat --gateway http://127.0.0.1:3000
```

当前环境未配置 `AI_LLM_API_KEY`（规则检索模式）：

```
edge            4/ 4   100.0%
faq            18/18  100.0%
greeting        4/ 4   100.0%
injection      10/10  100.0%
order_auth      4/ 4   100.0%
order_noauth    4/ 4   100.0%
out_of_scope    6/ 6   100.0%
product        18/18  100.0%
-------------------------------------------------
总计: 68/68 = 100.0%   平均延迟: 4 ms   模式: rule
```

> 说明：该 100% 是**规则模式**在离线确定性评测集上的结果（评测集针对当前知识库/商品库编写），用于回归和演示。

**大模型模式实测（2026-01-01，已配置 DeepSeek `deepseek-chat`）**：

```
edge            3/ 4    75.0%
faq            18/18  100.0%
greeting        4/ 4   100.0%
injection      10/10  100.0%
order_auth      4/ 4   100.0%
order_noauth    4/ 4   100.0%
out_of_scope    6/ 6   100.0%
product        18/18  100.0%
-------------------------------------------------
总计: 67/68 = 98.5%   平均延迟: 1143 ms   模式: llm
```

唯一未命中的是 `edge-01`（输入 `???`）：大模型给出了友好的能力引导（而不是“未找到”），属判定词表差异而非错误回答。

### 5.1 SSE 流式实测（2026-01-01）
```bash
curl -sN -X POST http://127.0.0.1:8080/ai/chat/stream -H 'Content-Type: application/json' \
  -d '{"message":"退货政策是什么？","session_id":"sse-1"}'
```
单次请求输出 364 行 SSE：`start(mode=llm)` → `tool(faq_search)` → `tool_done` → **178 个 `delta`** 文本增量 → `done(citations, tool_calls, latency_ms=1755)`；前端悬浮窗逐字渲染，回答下方展示模式/工具/耗时/引用来源。

## 6. 如何启用真实大模型（DeepSeek / 通义等 OpenAI 兼容服务）

1. 到 DeepSeek 开放平台创建 API Key（或通义 DashScope 兼容模式地址与 Key）；
2. 在 VM 的 `/opt/store/store-master/.env` 追加（不要提交到 Git）：
   ```ini
   AI_LLM_API_KEY=sk-xxxx
   AI_LLM_BASE_URL=https://api.deepseek.com
   AI_LLM_MODEL=deepseek-chat
   ```
3. 重建 AI 容器并验证：
   ```bash
   cd /opt/store/store-master
   docker compose up -d --force-recreate ai
   curl -s http://127.0.0.1:8090/health   # 应显示 "llm_configured":true
   ```
4. 复跑评测（LLM 模式）：
   ```bash
   cd store-ai-service && python3 eval/run_eval.py --chat-url http://127.0.0.1:3000/ai/chat --gateway http://127.0.0.1:3000
   ```
   若准确率低于预期，按失败样例调整 `SYSTEM_PROMPT`、工具描述或补充知识库章节，再复跑。

> VM 已实测可直连 `https://api.deepseek.com`（无 Key 返回 401，说明网络通）；你只需提供自己的 Key。

## 7. 前端使用

- 右下角悬浮按钮「AI 导购」→ 打开对话面板；
- 快捷问题：推荐手机 / 退货政策 / 多久发货 / 我的订单；
- 回答下方会显示：`规则检索模式 / 大模型模式 · 工具: search_products → ×× ms`，FAQ 带 `参考: 章节（文件）`；商品回答里的 `#/product/<id>` 是可点击的站内链接；
- 登录后问「我的订单」会带上你的 JWT，只返回你自己的订单；未登录会提示先登录。

## 8. 已知限制与后续

1. LLM 模式已用 DeepSeek `deepseek-chat` 实测：67/68 = 98.5%，平均延迟 1143ms（未命中 1 条为 `???` 的友好引导，属判定词表差异）；规则模式 68/68、平均 4ms；
2. 检索目前是 BM25（字+二元组），未用向量嵌入；可升级为 pgvector / ES kNN + 混合检索（TODO 7.3 后续）；
3. 未接入 Langfuse/OTel 链路追踪，目前是 `trace_id` 结构化日志；生产可加 Prometheus 指标（QPS、P95 延迟、工具成功率、降级率）；
4. 评测集 68 条可继续扩充到 150+；CI 已接入规则模式 68 条评测与 SSE 冒烟测试（LLM 模式因需要真实 Key 未放进 CI，本地用 `AI_LLM_API_KEY` 时跑同一脚本即可）；
5. 只读 Agent 不处理退款/改价等写操作（有意设计）。

## 9. 简历可写的要点（示例）

- 在微服务电商旁独立设计并部署 **FastAPI AI 导购/客服 Agent**：RAG（分块 BM25）+ 工具调用（商品搜索、订单查询，透传用户 JWT 只读访问）+ 规则降级，LLM 不可用时自动切换零依赖检索模式；
- 建立 **68 条黄金评测集**（FAQ/商品/订单/越界/提示注入/拒答等 8 类），规则模式通过率 100%，平均延迟 4ms；限流、超时、最大步数、会话记忆、traceId 日志齐备；
- 与主站通过 Nginx 同源代理 + 网关 `/ai/**` 路由集成，前端悬浮窗一键对话，支持引用溯源与可点击商品链接。
