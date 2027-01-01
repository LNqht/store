# 电商从零上线 + AI 应用 TODO 清单

> 起点：本地已有完整项目 `store-master`（含 `target/*.jar`、`sql/init_full.sql`、`docker-compose.yml`）；Linux VM 里有 Docker/应用商店；数据库、配置、账号需要从零建立。
> 用法：**按顺序执行、一次只做一项**，每项完成就勾选。卡住时，把该项相关命令的完整输出发给 AI。
> 相关文档：[Docker部署指南](Docker部署指南.md) · [数据库重建说明](数据库重建说明.md) · [安全加固说明](安全加固说明.md) · [凭据泄露补救指南](凭据泄露补救指南.md)

---

## 阶段总览

| 阶段 | 目标 | 预计时间 | 必须 |
|---|---|---|---|
| 0 | 准备账号、文件、确认 VM 条件 | 0.5 天 | ✅ |
| 1 | 配置 VM：Docker、内核参数、端口、停掉冲突中间件 | 0.5 天 | ✅ |
| 2 | 把带 jar 的代码放到 VM `/opt/store` | 0.5 天 | ✅ |
| 3 | 编写 `.env`（安全密钥、数据库、支付宝） | 0.5 小时 | ✅ |
| 4 | `docker compose` 启动全部中间件与服务 | 0.5–1 天（含首次拉镜像） | ✅ |
| 5 | 按验收清单验证电商后端/后台核心链路 | 0.5 天 | ✅ |
| 6 | 消费者前端、支付宝沙箱、可选邮件/OSS | 1–5 天 | ✅（完整商城） |
| 7 | 加 AI 应用（导购/客服 Agent + RAG + 评测） | 3–4 周 | 第二阶段 |
| 8 | 安全、备份、GitHub/演示材料 | 持续 | ✅ |

---

## 阶段 0：准备（先想清楚再动手）

### [ ] 0.1 确认 VM 架构、内存、IP、Docker 状态

- **做什么**：在 VM 执行：
  ```bash
  uname -m
  free -h
  nproc
  df -h
  docker version
  docker compose version
  ip addr | grep -E 'inet ' | grep -v 127.0.0.1
  ```
- **为什么**：项目要跑 5 个中间件 + 11 个 Java 服务，建议 **8GB+ 内存、4 核、10GB+ 磁盘**；ES 7.12.1 + IK 镜像需要 **x86_64**；`aarch64` 会带来镜像兼容问题，需要单独处理。
- **完成标志**：记下 `<VM_IP>`；`docker` 正常；`docker compose version` 有输出。
- **注意**：若 Windows 是 VMware/VirtualBox NAT 网络，Windows 可能无法直接用 VM IP；可用“桥接模式”、宿主机端口转发，或在 VM 内部用终端/curl 测试。

### [ ] 0.2 准备外部账号（分成“现在必需”和“后续需要”）

- **做什么**：
  - **支付宝沙箱**（用于下单/支付）：登录支付宝开放平台 → 沙箱应用 → 拿到 `APPID`、`商户应用私钥`、`支付宝公钥`、`seller_id`。**旧的沙箱密钥已泄露，必须重置后用新的**。
  - **LLM API Key**（阶段 7 才用）：DeepSeek、通义千问等 OpenAI 兼容接口的 API Key。
  - **可选**：163 邮箱 SMTP 授权码（邮件验证码）；阿里云 OSS RAM 子账号/Bucket（后台上传新图片）。
- **为什么**：代码统一从环境变量读取这些配置；演示商品的图片来自仓库自带的 `store-static-oss`，所以 **OSS 可以晚点配**；邮件验证码也可以晚点配。
- **完成标志**：支付宝沙箱应用有可用的 appId + 私钥 + 支付宝公钥；LLM Key 已记录到安全的地方（不要进 Git）。

### [ ] 0.3 确认本地文件：必须包含 11 个可执行 jar

- **做什么**：确认 Windows 上 `store-master` 目录里有：
  ```
  docker-compose.yml
  .env.example
  sql/init_full.sql
  以及 11 个模块各自 target/xxx-1.0.0.jar
  ```
  如果使用下载的 zip（不含 `target`），先在本地执行 `mvn -DskipTests package`，或到 VM 上构建。
- **为什么**：Compose 是把已经打好的 jar 挂载进容器的，**没有 jar 容器启动不了**。我在本机已成功执行 `mvn -DskipTests package`，11 个模块都生成了可执行 jar；本地 `target` 目录里有它们。
- **完成标志**：在本地能列出 11 个 `*.jar`（admin、gateway、search、static-oss、user、product、category、carousel、collect、cart、order）。

### [ ] 0.4 熟悉入口和初始账号

- **做什么**：记住：
  - 网关 API：`http://<VM_IP>:3000`
  - 后台管理：`http://<VM_IP>:3000/admin/`，初始 `admin123 / admin123`
  - 消费者：`alice / Alice@123456`、`bob / Bob@123456`
  - 应用连数据库：`store_app / Store@2027!Demo`
- **为什么**：这些是演示数据；正式公开前要改。
- **完成标志**：知道每个入口、账号密码，并知道消费者前端目前**不在仓库里**。

---

## 阶段 1：VM 环境（Docker 应用商店的冲突要处理）

### [ ] 1.1 安装/确认 Docker + Compose v2

- **做什么**：
  ```bash
  docker --version
  docker compose version   # 必须是 "Docker Compose version v2.x"
  ```
  若没有 Docker，可参考官方/发行版文档安装（或继续用应用商店的 Docker）；**但必须确保 `docker compose` 插件可用**，不能只有 `docker-compose` 旧版。
- **为什么**：Compose 文件使用了 v2 语法/new Compose。
- **完成标志**：`docker compose version` 成功输出。

### [ ] 1.2 把用户加入 docker 组

- **做什么**：`sudo usermod -aG docker $USER`，然后重新登录（或 `newgrp docker`）。
- **为什么**：避免每条 docker 命令都要 sudo，也避免后续脚本权限问题。
- **完成标志**：不用 sudo 也能 `docker ps`。

### [ ] 1.3 设置 Elasticsearch 内核参数

- **做什么**：
  ```bash
  sudo sysctl -w vm.max_map_count=262144
  echo 'vm.max_map_count=262144' | sudo tee -a /etc/sysctl.conf
  ```
- **为什么**：ES 7.12 启动会检查虚拟内存映射数，不满足时容器会退出。
- **完成标志**：`sysctl vm.max_map_count` 输出 262144。

### [ ] 1.4 停掉应用商店里的 MySQL/Redis/RabbitMQ/Nacos/ES

- **做什么**：
  ```bash
  docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Ports}}\t{{.Status}}'
  ss -lntp | grep -E ':(3000|3306|6379|5672|8848|9200|15672)\b' || true
  ```
  若发现应用商店的上述容器：在应用商店界面停止并禁用自启，或 `docker stop <名字>` + `docker update --restart=no <名字>`。
- **为什么**：
  1. 它们会占用本项目 Compose 要用的端口；
  2. 应用商店的 ES 通常没有 IK 插件或版本不匹配（项目要求 ES 7.12.1 + IK）、Nacos/Redis/RabbitMQ 也可能版本/认证不兼容；
  3. 两套中间件一起跑会吃光内存。
  只保留 Docker（和应用商店面板本身）即可。
- **完成标志**：上述端口空闲（`ss` 无输出），应用商店里这几个中间件不再自动启动。

### [ ] 1.5 防火墙/安全组：只开放 3000

- **做什么**：VM 防火墙/云安全组放行 `3000/tcp`；不要放行 3306/6379/5672/8848/9200/15672。需要管理界面时用 SSH 隧道：
  ```bash
  ssh -L 13306:127.0.0.1:3306 -L 18848:127.0.0.1:8848 -L 19200:127.0.0.1:9200 -L 15673:127.0.0.1:15672 <用户>@<VM_IP>
  ```
- **为什么**：这些中间件没有强认证或仅适合内网；只暴露网关最安全，也符合项目的安全设计。
- **完成标志**：从 Windows 能 `Test-NetConnection <VM_IP> -Port 3000`（此时还没启动，可能暂时失败，启动后再测）；3306/8848/9200/15672 对 Windows 不可达。

### [ ] 1.6 内存不足时的保底处理

- **做什么**：如果 `free -h` 显示 4GB 或更少，加 2–4GB swap：
  ```bash
  sudo fallocate -l 4G /swapfile && sudo chmod 600 /swapfile
  sudo mkswap /swapfile && sudo swapon /swapfile
  echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
  ```
  最好还是把 VM 内存调到 8GB+。
- **为什么**：11 个 JVM + MySQL + ES + Nacos + RabbitMQ + Redis，内存吃紧时容器会被 OOM 杀掉。
- **完成标志**：`free -h` 有足够可用内存/swap。

---

## 阶段 2：把项目放到 VM

### [ ] 2.1 上传整个 `store-master`（含 `target`）到 `/opt/store`

- **做什么**（Windows PowerShell）：
  ```powershell
  scp -r "C:\Users\涛\Documents\deepseek-harness\default-workspace\store-master" <VM用户>@<VM_IP>:/opt/store
  ```
  如果 scp 不可用：使用 VMware 共享文件夹、WinSCP，或在 VM 内通过 Git/网盘获取。**必须带各模块 `target/` 下的 jar**。
- **为什么**：VM 需要源码里的配置/SQL 和已经打好的 jar；直接复制最省事。若只拿到 GitHub 旧版 `master` 会缺 `sql/init_full.sql` 和 `docker-compose.yml`（最新 2 个提交还没推上去）。
- **完成标志**：VM 上 `ls /opt/store/docker-compose.yml /opt/store/sql/init_full.sql` 均存在。

### [ ] 2.2 验证 11 个 jar；没有就构建

- **做什么**：
  ```bash
  cd /opt/store
  ls */target/*-1.0.0.jar
  # 如果没有：需要 JDK8 + Maven，执行：
  mvn -DskipTests package
  ```
- **为什么**：Docker 里只运行 jar；JDK8/Maven 只是构建工具，不在运行时镜像里。
- **完成标志**：11 个 jar 都存在（user/product/gateway/static-oss/carousel/category/search/collect/cart/order/admin）。

---

## 阶段 3：配置 `.env`

### [ ] 3.1 复制模板

- **做什么**：`cd /opt/store && cp .env.example .env`
- **为什么**：`.env` 同时用于 Compose 变量替换和每个容器的 `env_file`；已被 `.gitignore` 忽略，不要提交。
- **完成标志**：`/opt/store/.env` 存在。

### [ ] 3.2 设置敏感密钥（必须改）

- **做什么**：编辑 `.env`，填入：
  ```dotenv
  MYSQL_ROOT_PASSWORD=<自己设的强密码>
  JWT_SECRET=<openssl rand -base64 48>
  INTERNAL_API_TOKEN=<openssl rand -hex 32>
  ```
- **为什么**：
  - `MYSQL_ROOT_PASSWORD` 只用于 Compose 里的 MySQL root 初始化/运维；
  - `JWT_SECRET` 用来签发/校验登录 token，短于 32 字节时所有业务服务会故意启动失败；
  - `INTERNAL_API_TOKEN` 保护库存预扣/释放等服务间接口；
  - 不要把真实值写进 `application.yml` 提交到 Git。
- **完成标志**：三项都已填；或从 Windows 生成后粘贴。不要用 `$`、`#` 等易被解析的字符。

### [ ] 3.3 保留数据库/消息账号默认值（或成对修改）

- **做什么**：保持：
  ```dotenv
  MYSQL_USER=store_app
  MYSQL_PASSWORD=Store@2027!Demo
  RABBITMQ_USERNAME=store
  RABBITMQ_PASSWORD=Store@2027!Demo
  ```
- **为什么**：`store_app / Store@2027!Demo` 是 `sql/init_full.sql` 最后创建的；RabbitMQ 容器初次启动时用 `RABBITMQ_USERNAME/PASSWORD` 创建账号（guest 远程不可用）。想改必须同时改两边/重建卷。
- **完成标志**：值之间匹配；`.env` 保存。

### [ ] 3.4 配置支付宝沙箱（要测下单/支付就必须）

- **做什么**：填入（用重置后的新沙箱密钥）：
  ```dotenv
  ALIPAY_APP_ID=...
  ALIPAY_SELLER_ID=...
  ALIPAY_MERCHANT_PRIVATE_KEY=...单行私钥...
  ALIPAY_ALIPAY_PUBLIC_KEY=...
  ALIPAY_RETURN_URL=http://<VM_IP>:8080/#/order   # 改成你的前端订单页
  ALIPAY_NOTIFY_URL=                               # 有公网 HTTPS 地址再填，如 https://xxx/order/alipay/notify
  ```
- **为什么**：订单服务创建支付宝支付表单需要这些；如果先不填，`/order/save` 会报“支付服务未配置”，`order` 服务也可能启动失败。支付结果自动确认需要支付宝服务器能访问 `notify_url`（本地可用内网穿透）。
- **完成标志**：沙箱控制台有应用；`.env` 已填；知道 `notify_url` 的可选性。

### [ ] 3.5 邮件和 OSS 可以稍后填

- **做什么**：`MAIL_*`（163 SMTP 授权码）、`OSS_*`（RAM 子账号）先留占位。
- **为什么**：演示商品图由 `store-static-oss` 提供，不依赖 OSS；注册/登录不需要强制邮箱验证码（当前代码不强制）。需要测试验证码/后台上传新图片时再配置。
- **完成标志**：知道这两个不是第一阶段阻塞项。

---

## 阶段 4：启动全套系统

### [ ] 4.1 一条命令启动

- **做什么**：
  ```bash
  cd /opt/store
  bash scripts/vm-start.sh
  ```
- **为什么**：脚本分阶段启动并等待 MySQL 初始化（`init_full.sql`）和 ES/Nacos 就绪，避免服务启动顺序问题；会启动 5 个中间件 + 11 个服务。
- **完成标志**：脚本输出容器列表；`docker compose ps` 大多为 Up/healthy。

### [ ] 4.2 首次启动要等镜像/构建

- **做什么**：首次会拉取 `mysql:8.0`、`redis:7-alpine`、`rabbitmq:3.13-management`、`nacos/nacos-server:v2.2.3`、`elasticsearch:7.12.1`、`eclipse-temurin:8-jre-jammy`，并构建带 IK 的 ES 镜像；耗时 3–8 分钟。看日志：
  ```bash
  docker compose ps
  docker compose logs --tail=50 mysql
  docker compose logs --tail=50 nacos
  docker compose logs --tail=50 elasticsearch
  ```
- **为什么**：MySQL 首次要跑 8 个库建表+种子数据；ES 镜像要下载 IK；Nacos 启动有初始化时间。中途不要反复 Ctrl+C。
- **完成标志**：MySQL 有 `init_full.sql` 执行完成日志；Nacos/ES Up；业务容器陆续 Up。

### [ ] 4.3 验证数据库初始化

- **做什么**：
  ```bash
  docker compose exec mysql sh -c \
    'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SELECT COUNT(*) FROM store_product.product; SELECT COUNT(*) FROM store_order.order_payment;"'
  ```
- **为什么**：确认 `sql/init_full.sql` 真的执行了（8 库、11 表、14 商品、1 条支付记录），而不是只有系统库。
- **完成标志**：输出 `14` 和 `1`。

### [ ] 4.4 失败时按清单排错，再决定是否重置

- **做什么**：
  ```bash
  docker compose ps
  docker compose logs --tail=100 <出错的服务名>
  ```
  常见原因：端口占用、内存不足、`.env` 没填、ES `vm.max_map_count`、Nacos/镜像拉取失败、支付宝配置为空。详见 [Docker部署指南](Docker部署指南.md) 第 8 节。
  只有在“首次初始化已完成但后来改过 SQL/账号/想重来”时才执行：
  ```bash
  docker compose down -v     # ⚠️ 会删除所有数据卷！
  bash scripts/vm-start.sh
  ```
- **为什么**：容器重启不会重新执行 MySQL 初始化脚本；需要清卷才能重新初始化。
- **完成标志**：大多数服务 Up，gateway 可访问；或把报错发给 AI 继续。

---

## 阶段 5：电商验收（后端 + 后台）

### [ ] 5.1 后台管理端登录

- **做什么**：Windows 浏览器访问 `http://<VM_IP>:3000/admin/`，输入 `admin123 / admin123` + 图形验证码。
- **为什么**：验证 admin-service、MySQL、gateway 路由、session 登录工作正常。
- **完成标志**：进入管理后台，能看到商品/分类/轮播图/订单等菜单。

### [ ] 5.2 公开 API 和搜索

- **做什么**：
  ```bash
  curl -s -X POST http://<VM_IP>:3000/product/category/list
  curl -s -X POST http://<VM_IP>:3000/product/all \
    -H 'Content-Type: application/json' -d '{"currentPage":1,"pageSize":5}'
  curl -s -X POST http://<VM_IP>:3000/product/search \
    -H 'Content-Type: application/json' -d '{"search":"华为","currentPage":1,"pageSize":5}'
  ```
- **为什么**：验证商品、分类、ES 搜索和缓存链路；`search` 服务可能刚启动完成索引同步。
- **完成标志**：返回商品/分类数据；搜索返回华为商品。

### [ ] 5.3 消费者登录与受保护接口

- **做什么**：
  ```bash
  curl -s -X POST http://<VM_IP>:3000/user/login \
    -H 'Content-Type: application/json' \
    -d '{"userName":"alice","password":"Alice@123456"}'
  ```
  记录返回 JSON 中的 `data.token`，带 `Authorization: Bearer <token>` 访问 `/cart/list`、`/order/list` 等。
- **为什么**：验证 JWT、角色鉴权、新登录契约（响应从 User 变成 `{token,user}`）。
- **完成标志**：拿到 token；访问 `/cart/list` 成功；不带 token 返回 401；普通用户访问 `/product/save` 返回 403。

### [ ] 5.4 下单与支付链路（需要支付宝沙箱配置好）

- **做什么**：用 Postman/curl（或前端）：
  ```bash
  curl -s -X POST http://<VM_IP>:3000/order/save \
    -H 'Content-Type: application/json' -H "Authorization: Bearer <token>" \
    -d '{"request_id":"demo-20261231-001","products":[{"productID":1,"num":1}]}'
  ```
  返回 `data.pay_form`（支付宝 HTML 表单）→ 渲染提交/沙箱支付；订单列表 `/order/list` 查看 `pay_status`/`total_amount`；同一 `request_id` 重复请求应返回同一订单。
- **为什么**：验证服务端计价、库存预扣、幂等、支付宝表单、订单支付主表；没有 `notify_url` 时支付状态不会自动变 PAID，这是已知限制（可先用内网穿透配置回调）。
- **完成标志**：订单创建成功、库存正确扣减；重复提交不新增订单；若配置了公网回调，支付后 `order_payment.status=PAID`。

### [ ] 5.5 管理后台操作 + 备份

- **做什么**：后台改一个商品、管理用户/订单；验证删除商品被订单/购物车拦截；执行一次数据库备份：
  ```bash
  docker compose exec mysql sh -c \
    'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --databases store_user store_product store_order store_cart store_collect store_category store_carousel store_admin' \
    > ~/store-backup-$(date +%F).sql
  ```
- **为什么**：确认后台功能、外键式业务校验正常；备份可防再次误删。上传新商品图片需要配置 OSS。
- **完成标志**：后台可操作、备份文件存在且非空。

---

## 阶段 6：消费者前端 + 支付/可选服务

### [x] 6.1 决定前端来源

- **已完成**：没有使用旧前端，直接新增原生 JS 消费者端 `store-front-web/`（无构建步骤，Nginx 托管），随 Compose 以 `web` 服务启动，入口 `http://<VM_IP>:8080/#/`。页面覆盖：首页（轮播/分类/热门/分类热销）、全部商品与分类分页、搜索、商品详情（多图/加购/立即购买/收藏）、登录、注册、购物车、收藏、确认订单（地址选择/新增 + 提交）、我的订单、收货地址。
- **为什么**：**仓库里没有消费者前端代码**，只有 REST API + 后台 Thymeleaf；没有前端，演示只能靠 Postman/curl/后台，不算完整电商。
- **详见**：[消费者前端说明](消费者前端说明.md)。
- **完成标志**：`docker compose ps` 中 `store-web` Up；浏览器打开 `http://<VM_IP>:8080/#/` 可完成 登录→浏览→加购→下单。

### [x] 6.2 适配接口契约

- **已完成**：`store-front-web/assets/app.js` 已按新契约实现：
  - 登录响应 `data = {token, user}`，token 存 localStorage，后续请求带 `Authorization: Bearer <token>`，401 自动清会话并跳登录页；
  - cart/collect/order/address 均不传 `user_id`（由后端从 JWT 取）；
  - `/order/save` 自动生成并持久化 `request_id`（UUID，同一结算会话内重试复用，防止重复下单），响应 `data = {order_id,total_amount,pay_status,pay_form}`，`pay_form` 通过新标签页提交到支付宝；
  - 地址 `list` 是 `POST /user/address/list` 空 body；新增 `POST /user/address/save {add:{linkman,phone,address}}`；删除 `{id}`；
  - `/order/list` 按订单分组渲染，展示 `pay_status`（PENDING/PAID/CANCELLED）与 `total_amount`。
- **为什么**：加固版的鉴权和下单流程改变了接口契约，旧前端直接接会失败（详见 [安全加固说明](安全加固说明.md) 第 3 节）。
- **完成标志**：前端能完成登录→浏览→加购→下单流程（需在 VM 上实测确认）。

### [x] 6.3 接口地址/跨域/代理

- **已完成**：前端所有请求使用同源相对路径，由 `store-front-web/nginx.conf` 反向代理 `/user /product /cart /collect /order /carousel /category /search /public` 到 `gateway:3000`，浏览器不再跨域，网关也无需改 CORS。
- **为什么**：浏览器同源策略会拦截跨域 AJAX；当前网关未加 CORS。
- **完成标志**：浏览器无 CORS 报错；若前端要单独部署到别的域名/端口，改 Nginx 反代或给网关加 CORS 即可。

### [ ] 6.4 支付返回地址与回调

- **做什么**：`.env` 的 `ALIPAY_RETURN_URL` 设成前端订单页地址；要自动确认支付结果，配置公网 HTTPS 的 `ALIPAY_NOTIFY_URL`（本地可用内网穿透/云服务器公网 IP + 域名）。
- **为什么**：支付宝同步跳转只能让页面回来，**服务器确认支付依赖异步通知**；没有回调，订单会停在 PENDING。
- **完成标志**：沙箱支付后订单状态更新；无回调时至少能展示 `pay_form` 且说明限制。

### [ ] 6.5 邮件/OSS（可选，完整功能需要）

- **做什么**：填入 163 授权码和 OSS RAM 子账号；测试注册验证码、后台商品图片上传。
- **为什么**：邮件验证码、OSS 图片上传是完整业务的一部分，但演示种子数据不依赖它们。
- **完成标志**：验证码邮件能收到；后台能上传图片。

### [ ] 6.6 演示材料

- **做什么**：写一个 5–10 步的演示脚本（登录→搜索→加购→下单→支付→后台查看），录 3–5 分钟视频/截图。
- **为什么**：答辩和面试时能快速展示；也可防现场环境故障。
- **完成标志**：有演示视频、截图、README 使用说明。

---

## 阶段 7：加入 AI 应用（电商跑通后再做）

> 目标：在现有商城上加一个 AI 服务，而不是重写商城。首选 **“商品导购 + 政策 FAQ 问答 Agent”**，先只读，不做退款/改价/支付。

### [ ] 7.1 写一页需求与评测计划

- **做什么**：写清楚 3 个场景、边界（不做什么）、评测指标；准备 80–150 条黄金问题（商品搜索、FAQ、工具调用、越权/提示注入）。
- **为什么**：AI 项目区分度来自“可测量”；没有评测集，RAG/Agent 无法证明有效，面试也很难讲。
- **完成标志**：有一份评测集文件和指标定义（Recall@K、工具准确率、任务成功率、拒答/安全检查、P95、成本）。

### [ ] 7.2 准备 LLM API 与 AI 服务骨架

- **做什么**：申请 DeepSeek/通义等 API Key；用 Python + FastAPI 新建 `ai-service`；加入 `docker-compose.yml`（以及可选的 pgvector/Postgres 容器用于向量检索）；Key 放 `.env`，不提交。
- **为什么**：AI 服务独立于 Java 商城，读写边界清晰；商城仍是价格/订单/权限的唯一权威。通过内部 Docker 网络调用 `http://gateway:3000` 或具体服务。
- **完成标志**：`docker compose up -d ai` 能启动；有 `/health` 和最小 `/chat` 接口。

### [ ] 7.3 做 RAG（FAQ/政策/商品说明）

- **做什么**：文档清洗/分块（标题+chunk+metadata）→ embedding → pgvector + ES 混合检索 → rerank → 带引用的回答；用评测集比较改进前后。
- **为什么**：先用政策/FAQ 做 RAG 比让模型查商品价格更安全（价格/库存以商城接口为准）；引用可验证，能减少幻觉。
- **完成标志**：评测指标有提升记录；回答带文档引用。

### [ ] 7.4 做只读工具调用 Agent

- **做什么**：先实现 `search_products`、`faq_search`；再实现 `get_my_orders`（**透传用户 JWT**，只查当前用户）；工具白名单、schema 校验、最大步数、超时、参数校验；拒绝 refund/改价/写操作。
- **为什么**：工具调用是 AI 应用工程化的核心，也是安全风险最大的部分；用户身份不能由模型决定。
- **完成标志**：测试集里工具选择/参数正确；越权用例（查别人订单、提示注入让模型退款）全部被拒。

### [ ] 7.5 建立评测 + CI

- **做什么**：规则断言（工具调用顺序/参数、禁止行为、金额不变量）+ LLM Judge（忠实度/质量）；CI 中跑回归并输出报告。
- **为什么**：面试官会问“你怎么证明改了 prompt 后没变差”；有自动回归报告最能体现工程化。
- **完成标志**：每次改动都有评测报告，能对比前后指标。

### [ ] 7.6 可观测性与可靠性

- **做什么**：Langfuse/OpenTelemetry 或结构化 trace（每步工具、token、耗时、成本）；超时重试、降级到关键词/FAQ、缓存、限流、敏感信息脱敏。
- **为什么**：线上 AI 不只是“回答正确”，还要可排查、可控成本、可降级。
- **完成标志**：有 trace 查询能力；统计每请求成本/延迟；模型不可用时能降级。

### [ ] 7.7 接入商城前端与网关

- **做什么**：前端加聊天窗口；给 gateway 增加 `/ai/**` 路由（如 `lb://ai-service`，AI 服务需注册 Nacos；或使用网关静态路由/反向代理）；重新打包并重启 gateway/ai。
- **为什么**：让用户从商城页面直接使用 AI 导购/客服；这是完整演示的最后一公里。
- **完成标志**：从前端打开聊天→问商品问题→得到带引用的回答；订单查询只返回当前用户。

### [ ] 7.8 简历、面试、文档

- **做什么**：把真实指标、安全测试、架构图、取舍写进 README/简历；复盘难点。
- **为什么**：项目价值要通过表达兑现；只写“接入大模型”会被追问穿。
- **完成标志**：能 2 分钟讲清项目；能回答 RAG 评测、工具越权、成本/延迟、降级等追问。

---

## 阶段 8：安全、备份与持续维护

### [ ] 8.1 修改所有演示密码并轮换泄露凭据

- **做什么**：后台 `admin123`、消费者 `alice/bob`、数据库 `store_app`、MySQL root、RabbitMQ 密码全部改掉；轮换旧 OSS AccessKey、163 授权码、支付宝沙箱密钥；清理 GitHub 旧历史；开启 Secret Scanning/Push Protection。
- **为什么**：这些密码曾在公开仓库/演示数据中出现；不轮换会有实际风险。
- **完成标志**：旧凭据失效；`.env` 与数据库账号使用新密码；不在代码里硬编码。

### [ ] 8.2 只暴露 3000 + 使用 HTTPS 反向代理（公网时）

- **做什么**：VM 安全组只放行 3000（和 SSH）；公网服务在网关前加 Nginx/Caddy 做 HTTPS；中间件继续只绑 127.0.0.1。
- **为什么**：明文 HTTP 和未授权中间件会带来数据泄露风险。
- **完成标志**：公网只能访问网关；管理台按需加访问控制。

### [ ] 8.3 做好备份与恢复演练

- **做什么**：定期 `mysqldump`；备份 `.env`/配置；知道 `docker compose down -v` 的重置代价；测试一次备份恢复。
- **为什么**：你已经经历过一次数据库丢失；这次要避免重演。
- **完成标志**：有可用备份和恢复步骤。

### [ ] 8.4 更新 GitHub 与交接文档

- **做什么**：把本地的数据库重建/部署/AI 代码提交并推送 GitHub；README 更新启动方式、架构图、演示链接；`.env` 永不提交。
- **为什么**：GitHub 目前落后本地 2 个提交（数据库初始化 + Docker 部署）；面试官会看仓库。
- **完成标志**：GitHub 最新提交包含 `sql/init_full.sql`、`docker-compose.yml`、`docs/`；仓库无密钥。

---

## 不要做的事（常见坑）

- ❌ 不要把应用商店里的 MySQL/Nacos/ES 与本项目 Compose 同时运行占着端口；先停用冲突服务。
- ❌ 不要把 `.env`、私钥、OSS AccessKey、支付宝私钥提交到 Git 或贴到聊天/截图里。
- ❌ 不要在容器启动时把 3306/6379/5672/8848/9200/15672 放开到公网。
- ❌ 不要只 `docker compose restart mysql` 就期待重新初始化数据库；初始化只在空数据卷首次启动时执行，重新初始化需要 `down -v`（会清数据！）。
- ❌ 不要在没验证后端和前端前就宣称“完整电商已上线”；当前仓库没有消费者前端。
- ❌ 不要先做 AI 再修基础部署；先把商城交易链路跑通，AI 作为增值模块。

---

## 卡住时发什么给 AI

1. 你做到第几项（编号，如 `4.1`）；
2. 执行了什么命令；
3. 完整报错/日志：
   ```bash
   docker compose ps
   docker compose logs --tail=100 <容器名>
   free -h
   ss -lntp | grep -E ':(3000|3306|6379|5672|8848|9200|15672)\b' || true
   ```
4. 期望结果 vs 实际结果。

