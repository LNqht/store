# B2C Cloud Store（Spring Cloud 微服务商城 · 毕业设计）

一个基于 Spring Cloud Alibaba 的 B2C 微服务商城后端项目，包含消费者业务服务与 Thymeleaf 后台管理端。

> 本仓库是 2026-12-30 安全加固与交易链路改造后的版本。原版仓库中的硬编码凭据已全部移除；**若你本地或远端旧历史仍包含旧凭据，请先按 [docs/凭据泄露补救指南.md](docs/凭据泄露补救指南.md) 完成轮换与历史清理。**

## 技术栈

- Spring Boot 2.3.9 / Spring Cloud Hoxton.SR10 / Spring Cloud Alibaba 2.2.5（Nacos 注册中心）
- Spring Cloud Gateway、OpenFeign、Ribbon、LoadBalancer 客户端负载均衡
- MyBatis-Plus 3.5.2、MySQL、Druid、Redis（Spring Cache）
- RabbitMQ（topic exchange）、Elasticsearch 7.12.1（IK 分词）
- Thymeleaf + EasyCaptcha（后台管理）、支付宝沙箱（电脑网站支付）、阿里云 OSS、JavaMail、BCrypt、自研 HS256 JWT

## 模块

| 模块 | 服务名 | 端口 | 说明 |
|---|---|---:|---|
| store-gateway | gateway-service | 3000 | 网关路由（唯一建议对外暴露的入口） |
| store-front-user | user-service | 3001 | 用户注册登录、地址、邮箱验证码 |
| store-static-oss | static-service | 3002 | 静态图片资源（`/public/**`） |
| store-front-carousel | carousel-service | 3003 | 轮播图 |
| store-front-product | product-service | 3004 | 商品、库存原子预扣/释放、ES 索引同步 |
| store-front-category | category-service | 3005 | 商品分类 |
| store-search | search-service | 3007 | Elasticsearch 搜索 |
| store-front-collect | collect-service | 3008 | 收藏 |
| store-front-cart | cart-service | 3009 | 购物车 |
| store-front-order | order-service | 3010 | 下单、支付、超时关单（需新增 `order_payment` 表） |
| store-admin | admin-service | 3011 | 后台管理（`/admin`，session 登录） |
| store-common-feign | - | - | 共享实体/参数/Feign 客户端、安全组件、缓存与 MQ 配置 |
| store-front-web | web (Nginx) | 8080(容器80) | 消费者前端（原生 JS 单页应用，无构建；Nginx 同源反代到网关 3000） |
| store-ai-service | ai (FastAPI) | 8000（宿主仅 127.0.0.1:8090） | AI 导购/客服助手：RAG + 只读工具调用 + 评测集 + 限流降级（无 Key 时规则检索模式） |

> 消费者前端已补齐：`store-front-web/`（原生 HTML/CSS/JS + Nginx，随 Compose 以 `web` 服务启动，入口 `http://<VM_IP>:8080/#/`），说明见 [docs/消费者前端说明.md](docs/消费者前端说明.md)；登录/下单等接口契约变化见 [docs/安全加固说明.md](docs/安全加固说明.md) 第 3 节。

## 快速开始

### 1. 环境

- JDK 8、Maven 3.8+；
- MySQL（8 个业务库：`store_user/store_product/store_order/store_cart/store_collect/store_category/store_carousel/store_admin`）、Nacos、Redis、RabbitMQ、Elasticsearch 7.12.1 + IK 分词插件；
- 支付宝沙箱应用；阿里云 OSS RAM 子账号；一个用于发送验证码的邮箱（SMTP 授权码）。

### 2. 初始化数据库

**全新/空 MySQL 实例（推荐）**：直接导入全量脚本（8 个库的建表 + 演示数据，已包含 `order_payment` 表、密码列扩宽与唯一索引，无需再单独执行 `hardening.sql`）：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\init-db.ps1
```

> 上面这条命令适用于 Windows PowerShell 默认"禁止运行脚本"的策略：`-ExecutionPolicy Bypass` 只对这一次 `powershell` 进程生效。脚本会提示输入 MySQL root 密码，然后自动导入并运行校验。
>
> 如果你已经开着 PowerShell，也可以先执行 `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass`，再执行 `& .\scripts\init-db.ps1`（只影响当前窗口）。

也可以使用 Navicat 运行 `sql/init_full.sql`，然后运行 `sql/verify_seed.sql`。详细说明见 [docs/数据库重建说明.md](docs/数据库重建说明.md)，演示账号：

- 后台管理员：`admin123 / admin123`
- 消费者：`alice / Alice@123456`、`bob / Bob@123456`

> 如需保留已有数据，只需在旧库执行 `sql/hardening.sql`。如需清空重建，先执行 `sql/reset_databases.sql`（⚠️ 会永久删除本项目的 8 个库）再执行 `init_full.sql`。

### 3. 配置环境变量

复制 `.env.example` 为 `.env`（已被 `.gitignore` 忽略），填入你的真实配置，然后在当前 PowerShell 会话加载：

```powershell
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass   # 仅当前窗口生效
. .\scripts\load-env.ps1
```

最少需要设置：`MYSQL_*`（全量脚本会创建演示账号 `store_app / Store@2027!Demo`，见 `.env.example`）、`JWT_SECRET`（≥32 字节随机串）、`INTERNAL_API_TOKEN`（≥16 字节随机串）、Nacos/Redis/RabbitMQ/ES 连接信息；订单与支付需要 `ALIPAY_*`；删除商品需 OSS；邮件验证码需 `MAIL_*`。

### 4. 构建与启动

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk1.8.0_291"   # 按实际 JDK8 路径
mvn -DskipTests package
```

按顺序启动：中间件 → 各业务服务 → gateway。

### 5. 冒烟测试

见 [docs/安全加固说明.md](docs/安全加固说明.md) 第 4 节（包含 curl 示例、支付宝回调说明、管理员流程说明）。

## Docker 部署（Linux 虚拟机，推荐）

如果要在 Linux VM 的 Docker 中从零运行整套系统（MySQL、Redis、RabbitMQ、Nacos、Elasticsearch+IK 和 11 个微服务），仓库已提供 `docker-compose.yml` 与启动脚本：

```bash
cd store-master
mvn -DskipTests package              # 生成 11 个可执行 jar（本机已验证）
cp .env.example .env                 # 填 MYSQL_ROOT_PASSWORD、JWT_SECRET、INTERNAL_API_TOKEN、ALIPAY_* 等
bash scripts/vm-start.sh              # 分阶段启动并等待中间件就绪
```

访问入口：消费者前端 `http://<VM_IP>:8080/#/`，网关 `http://<VM_IP>:3000`，后台 `http://<VM_IP>:3000/admin/`。对外只暴露 8080 与 3000（`web` 与 `gateway` 两个容器），MySQL/Nacos/ES/RabbitMQ 管理台仅绑定 VM 的 `127.0.0.1`。详细步骤、SSH 隧道、重置方式和排错见 **[docs/Docker部署指南.md](docs/Docker部署指南.md)**。

## 本次安全加固要点

- 全部凭据外置为环境变量；`.gitignore` 排除 `.env`/`.idea`/`target`；删除 `alipay-sandbox.properties`；
- 消费者 JWT（登录返回 `{token, user}`，请求带 `Authorization: Bearer <token>`）；管理端 session 内部签发 ADMIN JWT 供 Feign 透传；统一 `AuthInterceptor` 做角色/公开接口控制；
- 下单改为服务端 `BigDecimal` 计价、`user_id + request_id` 幂等、同步原子预扣库存、`order_payment` 状态机、支付宝异步通知 RSA2 验签、超时未支付自动关单并回补库存；
- 密码升级 BCrypt（旧 MD5 登录后自动迁移）；修复越权读取/删除地址、购物车清空消息、缓存污染、`Thread.sleep` 等缺陷。

完整改动与风险清单见 [docs/安全加固说明.md](docs/安全加固说明.md)。

## 目录

```
docs/
  安全加固说明.md          本次代码改动、接口变化、启动与验证、剩余风险
  凭据泄露补救指南.md       OSS/邮箱/支付宝/中间件凭据轮换 + Git 历史清理步骤
  数据库重建说明.md         8 个库完整表结构、演示数据、导入步骤、账号与排错
  Docker部署指南.md         Linux VM + Docker Compose 从零部署整套系统
  从零上线TODO清单.md       阶段 0–8 逐项操作/解释/完成标志（含消费者前端与 AI 阶段）
  新手上线操作手册.md       从只有代码到跑起来的按序命令手册（架构图、功能对照、验收、排错）
  电脑重启后恢复电商手册.md   Windows 重启后逐步恢复 VM/容器/cpolar/回调的 checklist
  消费者前端说明.md         消费者端页面/路由、接口契约适配、Nginx 代理与验收清单
  AI应用说明.md             AI 导购/客服助手：架构、只读工具、RAG、68 条评测集、启用大模型步骤
  可观测性说明.md           Actuator /actuator/health + 网关到微服务全链路 X-Request-Id traceId 日志
  压测报告.md               读接口 50 并发 / 搜索 30 并发 / 60 并发抢 20 件库存防超卖实测数据
  售后与评价说明.md         商品评价（购买资格校验）、售后/退款申请与后台审核、订单详情页
  面试项目讲解与高频20问.md  项目介绍话术、功能/组件清单、20 道面试题参考答案、简历写法与答辩自检
  零基础学习路线图.md       从零看懂本项目的 6 阶段路线、每天学什么、必会问题与急救版计划
docker-compose.yml          一键编排：5 个中间件 + 11 个微服务 + 网关 + 消费者前端(web) + AI 服务(ai)
store-front-web/            消费者前端（index.html / assets/app.js / assets/app.css / nginx.conf）
store-ai-service/           AI 导购/客服助手（app.py / knowledge / eval）
.github/workflows/ci.yml    GitHub Actions：push 自动 mvn test
scripts/                    init-db / load-env / vm-start / after-reboot（重启后一键恢复）
deploy/es/Dockerfile        Elasticsearch 7.12.1 + IK 分词插件镜像
sql/
  hardening.sql            order_payment 建表、密码列扩宽、建议索引
  init_full.sql            全量建库/建表/演示数据（重建或全新部署用这个）
  reset_databases.sql      ⚠️ 清空本项目 8 个库（重建前可选）
  verify_seed.sql          导入后核对各表行数与抽样查询
scripts/
  load-env.ps1             读取 .env 注入当前 PowerShell 会话
  init-db.ps1              自动导入 init_full.sql 并执行校验（交互输入 root 密码）
  vm-start.sh              Linux VM 上分阶段启动 Docker Compose（需 bash）
.env.example               环境变量模板（不含任何真实凭据）
```

## 构建验证记录

- 2026-12-30：`mvn -o -B -DskipTests compile` 13 个模块编译通过；
- 2026-12-30：`mvn -o -B test` 全模块构建成功；common 模块 16 个测试全部通过（JWT、鉴权拦截器、Feign 凭据透传、BCrypt/历史 MD5 兼容，以及 1 个启动真实 Spring Boot 上下文+HTTP 请求的冒烟测试）；
- 2026-12-31：在本机 MySQL 8.0.41 上实际导入 `sql/init_full.sql` 成功——8 个库、11 张表全部建立，`verify_seed.sql` 的 11 项行数全部符合预期；`store_app` 账号连接与查询验证通过；
- 2026-12-31：`mvn -o -B -DskipTests package` 成功生成 11 个可执行 Spring Boot jar（均已 `repackage`）；Docker Compose 部署文件已提供（未在本机 Docker 运行验证，本机未安装 Docker；请按 Docker 部署指南在 Linux VM 上执行）；
- 2027-01-01：Feign 透传全链路 traceId（`FeignAuthRequestInterceptor` 从 MDC/request attribute 取 traceId 写入下游 `X-Request-Id`，`TraceIdFilter` 兼容 request attribute；实测 `trace-feign-demo02` 在网关与 product 日志同 id，直接请求 search 响应头回写同 id）；支付回跳兜底——新增 `POST /order/sync`（`alipay.trade.query` 主动查单，金额一致才置 PAID，与回调幂等），前端 `#/order?out_trade_no=...` 自动查单并清理参数、PENDING 订单每 3 秒轮询最多 10 次；`OrderSyncTest` 9 条，订单模块 28 条、全量 47 条；
- 2027-01-01：售后审核接入支付宝原路退款——后台点「通过」调用 `alipay.trade.refund`（`out_trade_no=订单号`、`refund_amount=实付金额`、`out_request_no=RF+refundId` 幂等、全额的才允许），成功后售后单 `APPROVED` 且 `order_payment.status` `PAID→REFUNDED`，失败不改状态返回支付宝原因；沙箱实测 ¥29 订单退款成功（`code=10000, fund_change=Y, buyer=dmk***@sandbox.co`）；`OrderRefundTest` 增至 9 条，订单模块 19 条、全量 36 条；
- 2027-01-01：P2 功能上线——商品评价（`/product/review/list` 公开、`/product/review/add` 需已购买并支付，经 Feign 调 `/order/review/eligible` 校验资格，`UNIQUE(product_id,user_id)` 防重复；详情页评价区）、售后/退款申请（`/order/refund/apply`、`/order/refund/list`，状态机 APPLIED→APPROVED/REJECTED，被拒可重提；后台订单页新增售后表格与通过/拒绝审核，通过仅代表同意退款、资金人工退还）、订单详情页 `#/order/:id`；新增 `sql/fix_p2_features.sql`；新增 `OrderRefundTest` 7 条，订单模块测试 17 条、全量 34 条；
- 2027-01-01：压测（`scripts/loadtest.py`，Windows 客户端经网关访问 VM）：只读混合 50 并发 314.1 RPS / P99 419.7ms / 0 错误；搜索 30 并发 484.3 RPS / P99 189ms；抢购 60 并发抢 20 件库存 → 20 成功 40 库存不足、库存 0 不为负、取消后库存精确回补，0 超卖；详见 `docs/压测报告.md`；
- 2027-01-01：新增用户主动取消订单 `POST /order/cancel`（条件更新 PENDING→CANCELLED + 复用 `releaseStock` 回补库存 + 幂等/已支付拒绝），前端「我的订单」增加「取消订单」；实测：下单后库存 399→398→取消后 399、二次取消幂等成功、已支付种子订单被拒、无 token 401；订单单测增至 10 个（全量 27 个）；
- 2027-01-01：AI 助手升级为 SSE 流式输出（`POST /ai/chat/stream`；Nginx `/ai/` 关闭代理缓冲；前端悬浮窗逐字渲染，实测单次 178 个 delta + 工具事件）；评测接入 GitHub Actions：`ai-eval` job 用 `eval/mock_gateway.py` 模拟网关跑 68 条黄金评测（68/68 通过）+ SSE 冒烟测试；
- 2027-01-01：可观测性上线——所有业务服务与网关接入 Actuator `/actuator/health`（网关与 product/order 实测 UP），网关 `TraceIdGlobalFilter` + 服务 `TraceIdFilter` 实现 `X-Request-Id` 全链路透传与日志 `[traceId]` 输出（`demo-trace-888` 实测网关/product 日志同 id 命中）；
- 2027-01-01：`mvn -o -B test` 全模块通过 22 个测试（common 17：JWT/鉴权/BCrypt/MD5 前导零兼容/Feign 透传/启动冒烟；order 5：继续支付 5 条路径单测）；新增 GitHub Actions CI；
- 2027-01-01：新增 AI 导购/客服助手 `store-ai-service`（FastAPI + RAG + 只读工具 + 规则降级），VM 上 Docker 构建运行并通过 68/68 条黄金评测（规则模式，平均 4ms）；配置 DeepSeek `deepseek-chat` 后 LLM 模式实测 67/68 = 98.5%（平均 1143ms）；已接入网关 `/ai/**` 与前端悬浮窗；
- 2027-01-01：修复依赖冲突——根 `pom.xml` 显式锁定 MyBatis 3.5.10（`mybatis-plus 3.5.2` 需要，原先被 `mybatis-spring-boot-starter 2.1.1` 传递的 3.5.3 覆盖，导致 `store-front-product` 在 VM 上启动报 `NoSuchMethodError: org.apache.ibatis.annotations.Update.databaseId()` 反复重启）；已重新 `mvn -o -B -DskipTests package` 成功；
- 2027-01-01：新增消费者前端 `store-front-web/` 与 Compose `web` 服务（8080）；`node --check store-front-web/assets/app.js` 语法检查通过；接口字段逐一对照后端控制器实现；Nginx 托管与反代未在本机实际运行（无 Docker），待 VM 上验收；
- 端到端运行尚未在真实中间件/支付宝沙箱环境中验证，请按文档完成冒烟测试。

## 说明

本项目原为毕业设计 / 学习项目；改造版用于 2027 届春招简历主项目。请只在理解并亲自验证过改动后，再将相关能力写入简历。
