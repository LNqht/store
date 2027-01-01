# Linux 虚拟机 + Docker 从零部署指南

> 适用环境：Linux 虚拟机（x86_64），已安装 Docker 与 Docker Compose v2。
> 目标架构：**中间件（MySQL、Redis、RabbitMQ、Nacos、Elasticsearch+IK）、全部 Java 微服务和消费者前端 Nginx 都运行在同一台 Linux VM 的 Docker 里**，对外只需暴露网关 3000 与前端 8080（若不用自带前端，只开 3000）。
> 相关文件：仓库根目录 `docker-compose.yml`、`deploy/es/Dockerfile`、`scripts/vm-start.sh`、`.env.example`、`sql/init_full.sql`。

---

## 0. 架构与端口

```
Windows 浏览器/前端 ──> http://<VM_IP>:3000  (gateway-service)
                              │
        ┌─────────────────────┼──────────────────────────────┐
        ▼                     ▼                              ▼
  user/product/category/carousel/collect/cart/order/search/static-oss/admin
        │
        ├── mysql:3306（首次启动自动执行 sql/init_full.sql）
        ├── redis:6379
        ├── rabbitmq:5672（管理台 15672，仅映射到 VM 的 127.0.0.1）
        ├── nacos:8848（仅映射到 VM 的 127.0.0.1）
        └── elasticsearch:9200（自定义镜像含 IK，仅映射到 VM 的 127.0.0.1）
```

- 对外暴露：**gateway 的 3000（API + 后台）与 web 的 8080（消费者前端）**；web 由 Nginx 托管 `store-front-web/` 并把 `/user /product /cart /collect /order /carousel /category /search /public` 同源反代到 `gateway:3000`，因此浏览器无 CORS 问题；
- MySQL/Nacos/RabbitMQ 管理台/ES 的端口在 `docker-compose.yml` 里绑定为 `127.0.0.1`，在 VM 内可访问，Windows 需要通过 SSH 隧道访问；
- 各服务端口不单独暴露：user 3001、static 3002、carousel 3003、product 3004、category 3005、search 3007、collect 3008、cart 3009、order 3010、admin 3011。它们通过 Docker 网络以容器名互相访问。

---

## 1. 先检查虚拟机

```bash
# 内核架构（需要 x86_64；elasticsearch:7.12.1 官方镜像对 arm64 支持有限）
uname -m

# 资源：建议 8GB+ 内存、4 核、至少 10GB 空闲磁盘；4GB 内存会很紧张
free -h
nproc
df -h

# Docker & Compose
docker version
docker compose version

# 宿主机 IP（后续访问用）
ip addr show | grep -E "inet " | grep -v 127.0.0.1
```

如果还没装 Docker（Ubuntu/Debian 示例，任选其一）：

```bash
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER
newgrp docker        # 或者重新登录，让 docker 组生效
docker run --rm hello-world
```

如果 `get.docker.com` 访问慢：用系统包管理器或云厂商镜像源安装 Docker，并确认有 `docker compose`（v2）插件。

### Elasticsearch 必需的内核参数

```bash
# 临时生效
sudo sysctl -w vm.max_map_count=262144
# 永久生效
echo 'vm.max_map_count=262144' | sudo tee -a /etc/sysctl.conf
```

如果 VM 是 4GB 内存，建议先加 swap（2~4GB），或者把 `.env` 里不需要的服务（如 mail/OSS）保持空值并且只启动部分微服务；最稳妥还是 8GB+。

---

## 2. 把项目放到虚拟机

方式 A：在 Windows 上构建好，再把整个目录传过去（你现在本地就有这份代码）：

```powershell
# 在 Windows PowerShell（不是仓库目录里执行，注意路径）
scp -r "C:\Users\涛\Documents\deepseek-harness\default-workspace\store-master" <linux用户名>@<VM_IP>:/opt/store
```

方式 B：把最新代码推到 GitHub 后，在 VM 上 `git clone https://github.com/LNqht/store.git /opt/store`（需确认远端已包含本版 `sql/init_full.sql`、`docker-compose.yml`、`deploy/`、`scripts/`）。

> 如果你的 VM 与 Windows 是共享目录/挂载盘，也可以直接从共享目录复制到 `/opt/store`。Linux 上路径不要带 Windows 盘符。

---

## 3. 构建 11 个可执行 jar

项目已把 `spring-boot-maven-plugin` 加到 11 个可运行模块（user/product/gateway/static-oss/carousel/category/search/collect/cart/order/admin），`mvn package` 会产出可 `java -jar` 的 fat jar。

### 在 Linux VM 上构建（推荐，需 JDK 8 + Maven）

```bash
cd /opt/store
mvn -v            # 需要 Java 1.8 与 Maven 3.8+
mvn -DskipTests package
```

产出的 jar：

```
store-front-user/target/store-front-user-1.0.0.jar
store-front-product/target/store-front-product-1.0.0.jar
store-front-category/target/store-front-category-1.0.0.jar
store-front-carousel/target/store-front-carousel-1.0.0.jar
store-front-collect/target/store-front-collect-1.0.0.jar
store-front-cart/target/store-front-cart-1.0.0.jar
store-front-order/target/store-front-order-1.0.0.jar
store-search/target/store-search-1.0.0.jar
store-static-oss/target/store-static-oss-1.0.0.jar
store-admin/target/store-admin-1.0.0.jar
store-gateway/target/store-gateway-1.0.0.jar
```

> VM 上没装 JDK8/Maven：在 Windows 上同样执行 `mvn -DskipTests package`（本机已验证 11 个模块均能生成可执行 jar），然后把 **整个目录（包含各模块 target/*.jar）** 拷到 VM。注意不要只复制源码不复制 target，否则 `docker-compose.yml` 挂载不到 jar。  
> Windows 上本地构建验证：2026-12-31 已执行 `mvn -o -B -DskipTests package`，11 个服务均 `repackage` 成功。

---

## 4. 编写 `.env`

```bash
cd /opt/store
cp .env.example .env
nano .env
```

必须检查/修改的项：

| 变量 | 说明 |
|---|---|
| `MYSQL_ROOT_PASSWORD` | **必须改**；只给 Docker 内 MySQL root 用，应用不用 root |
| `MYSQL_USER` / `MYSQL_PASSWORD` | 默认 `store_app / Store@2027!Demo`，与 `sql/init_full.sql` 里创建的一致；如要改密码，需同时改 SQL 用户或数据库 |
| `RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD` | 默认 `store / Store@2027!Demo`；RabbitMQ 容器会用它创建账号，不要再用 `guest`（guest 只能本机访问） |
| `JWT_SECRET` | 至少 32 字节；生成：`openssl rand -base64 48` |
| `INTERNAL_API_TOKEN` | 至少 16 字节；生成：`openssl rand -hex 32` |
| `ALIPAY_APP_ID` / `ALIPAY_MERCHANT_PRIVATE_KEY` / `ALIPAY_ALIPAY_PUBLIC_KEY` / `ALIPAY_SELLER_ID` | 订单服务生成支付表单需要；用沙箱应用的新密钥。`ALIPAY_NOTIFY_URL` 若没有公网 HTTPS 回调地址可以先留占位（支付回调无法确认，但不影响启动/演示其他模块） |
| `ALIPAY_RETURN_URL` | 支付完成后浏览器跳转的地址，改成你的前端订单页（如 `http://<VM_IP>:8080/#/order`） |
| `MAIL_*` | 邮件验证码；可先留占位，需要注册验证码时再填真实授权码 |
| `OSS_*` | 商品图片上传；种子数据图片由 `store-static-oss` 提供，不填也能看演示商品；后台新增商品上传需要真实 OSS |

> Docker Compose 会自动把容器里的 `MYSQL_HOST` 覆盖成 `mysql`、`NACOS_ADDR` 覆盖成 `nacos:8848`、`REDIS_HOST` 覆盖成 `redis`、`RABBITMQ_HOST` 覆盖成 `rabbitmq`、`ES_HOST` 覆盖成 `http://elasticsearch:9200`，你不需要手动改这些 host。
>
> **密码/密钥里尽量不要使用 `$`、`#`、空格**，避免被 Compose / shell 误解析；如果必须用，放单引号并检查 Compose 解析结果。

---

## 5. 启动

### 5.1 推荐：分阶段一键脚本

```bash
cd /opt/store
bash scripts/vm-start.sh
```

脚本做了：

1. 检查 `.env` 和 11 个 jar 是否齐全；
2. 先启动 middleware：MySQL、Redis、RabbitMQ、Elasticsearch（自动构建含 IK 镜像）、Nacos；
3. 等待 MySQL 执行完 `sql/init_full.sql`、Redis/RabbitMQ/ES/Nacos 就绪；
4. 再启动 category、product、user、carousel、collect、cart、order、static-oss；
5. 再启动 search（依赖 ES 和 product-service 初始化索引）；
6. 最后启动 admin 和 gateway；
7. 打印容器状态和访问地址。

> 第一次启动：
> - 会 pull `mysql:8.0`、`redis:7-alpine`、`rabbitmq:3.13-management`、`nacos/nacos-server:v2.2.3`、`elasticsearch:7.12.1`、`eclipse-temurin:8-jre-jammy` 等镜像；
> - 会执行 `deploy/es/Dockerfile`：基于 `elasticsearch:7.12.1` 安装 IK 插件（下载 `release.infinilabs.com` 的 7.12.1 版本，约 5MB）；
> - MySQL 首次启动会执行挂载的 `sql/init_full.sql`，初始化 8 个库 + 演示数据 + `store_app` 账号，约 20~60 秒；
> - 总计首次 3~8 分钟（取决于网络和 VM 性能），以后启动更快。

### 5.2 手动等价命令（了解流程 / 排错用）

```bash
cd /opt/store
docker compose up -d mysql redis rabbitmq elasticsearch nacos
# 等 60 秒左右（首次），查看状态/日志
docker compose ps
docker compose logs --tail=50 mysql
docker compose logs --tail=50 nacos
docker compose logs --tail=50 elasticsearch

docker compose up -d category product user carousel collect cart order static-oss
sleep 20
docker compose up -d search
sleep 15
docker compose up -d admin gateway
docker compose ps
```

### 5.3 查看运行状态

```bash
docker compose ps
docker compose logs -f --tail=100 gateway
docker compose logs -f --tail=100 order
```

正常状态应为所有容器 `Up`/`healthy`（或至少 `Up`）。若某个服务反复重启，看它的日志定位。

---

## 6. 访问地址与验证

把 `<VM_IP>` 换成 `ip addr` 看到的虚拟机地址（NAT 模式的 VM 需在虚拟化软件里做端口转发，或改用桥接网络）。

### 6.0 消费者前端（新增）

浏览器打开：`http://<VM_IP>:8080/#/`（容器 `store-web`，nginx:1.27-alpine）。

- 演示账号：`alice / Alice@123456`、`bob / Bob@123456`；
- 页面：首页/分类/搜索/商品详情/购物车/收藏/确认订单/我的订单/收货地址；
- 页面路由与字段契约见 [消费者前端说明](消费者前端说明.md)；
- 需要防火墙放行 8080；若没启动 `web`，先执行 `docker compose up -d web`。

### 6.1 后台管理端

浏览器打开：`http://<VM_IP>:3000/admin/`

账号：

| 账号 | 密码 |
|---|---|
| `admin123` | `admin123` |

（登录页默认已填这对；首次登录后自动升级为 BCrypt；正式环境请修改。）

### 6.2 消费者 API（前端不在本仓库，先用 curl 验证）

```bash
# 公开接口：分类列表
curl -s -X POST http://127.0.0.1:3000/product/category/list

# 公开接口：分页查询商品
curl -s -X POST http://127.0.0.1:3000/product/all \
  -H 'Content-Type: application/json' \
  -d '{"currentPage":1,"pageSize":3}'

# 登录（注意新接口：data 里是 {token, user}）
curl -s -X POST http://127.0.0.1:3000/user/login \
  -H 'Content-Type: application/json' \
  -d '{"userName":"alice","password":"Alice@123456"}'
```

演示账号：`alice / Alice@123456`、`bob / Bob@123456`；后续请求需带 `Authorization: Bearer <登录返回的 token>`。

### 6.3 核对数据库

```bash
docker compose exec mysql sh -c \
  'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SELECT COUNT(*) FROM store_product.product; SELECT COUNT(*) FROM store_order.order_payment;"'
```

期望输出 `14` 和 `1`。也可以从 Windows 用 Navicat 连 `VM_IP:3306`（compose 把 3306 绑定在 VM 的 `127.0.0.1`，需要做 SSH 隧道）：

```bash
# 在 Windows PowerShell 中建立隧道（保持窗口不要关闭）
ssh -L 13306:127.0.0.1:3306 -L 18848:127.0.0.1:8848 -L 19200:127.0.0.1:9200 -L 15673:127.0.0.1:15672 <用户>@<VM_IP>
# 然后本机连 127.0.0.1:13306（MySQL）、http://127.0.0.1:18848/nacos、http://127.0.0.1:19200、http://127.0.0.1:15673
```

如果你在 Windows 本机也开着 3306 端口，请使用上面的本地高位端口 13306。

---

## 7. 更新/重置

### 更新某个服务

```bash
# 修改代码后重新打包
mvn -DskipTests package
docker compose restart order      # 服务名：user/product/order/search/admin/gateway/...
docker compose logs --tail=100 order
```

> 挂载的 jar 在容器启动时读取，替换 jar 后需要重启对应容器。所有服务都更新可用 `docker compose up -d --force-recreate`。

### 彻底重置（会删除数据库、Redis、RabbitMQ、ES 数据）

```bash
docker compose down -v
docker compose up -d mysql redis rabbitmq elasticsearch nacos
# 等初始化完成后，再按第 5 节启动业务服务
```

> ⚠️ `down -v` 会删除 `mysql_data` 卷，下一次 MySQL 首次初始化才会重新执行 `sql/init_full.sql`。仅重启（`docker compose restart mysql`）不会重新执行初始化脚本。

---

## 8. 常见问题

| 现象 | 原因/处理 |
|---|---|
| `JWT_SECRET is required` 或服务日志 `JWT_SECRET 未配置或长度不足 32 字节` | `.env` 未创建或 `JWT_SECRET` 太短；用 `openssl rand -base64 48` 生成并写入 |
| `INTERNAL_API_TOKEN is required` | 同上，生成 ≥16 字节放进 `.env` |
| 容器 `Exited`，日志提示 `Access denied for user 'store_app'` | MySQL 首次初始化没有成功执行或没有用 `sql/init_full.sql`；`docker compose logs mysql` 看初始化日志，必要时 `down -v` 后重来（会清数据） |
| MySQL 表不存在 / 只有系统库 | `sql/init_full.sql` 挂载后只在首次空卷执行；修改 SQL 后必须 `down -v` 清卷重来 |
| RabbitMQ 报 `ACCESS_REFUSED - Login was refused ... user 'store'` | `RABBITMQ_DEFAULT_USER/PASS` 只在首次初始化数据卷时创建；如果之前用别的凭据起过 RabbitMQ，`docker compose down -v` 重置，或 `docker compose exec rabbitmq rabbitmqctl add_user ...` 手工创建用户并赋权 |
| `nacos/nacos-server:v2.2.3` 拉取失败/超时 | 检查网络/镜像加速；也可把 `docker-compose.yml` 中该镜像 tag 换成 `v1.4.1`（与项目旧客户端同代）后重新 `docker compose up -d nacos` |
| Elasticsearch 构建失败（IK 下载失败） | 需要能访问 `https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-7.12.1.zip`；检查代理/网络；重试 `docker compose build elasticsearch` |
| Elasticsearch 启动失败：`max virtual memory areas vm.max_map_count ... too low` | 在 VM 执行 `sudo sysctl -w vm.max_map_count=262144` 并写入 `/etc/sysctl.conf`（见第 1 节） |
| Elasticsearch OOM / 容器无限重启 | VM 内存不足；给 VM 加到 8GB+，或降低 `ES_JAVA_OPTS` / `JAVA_OPTS`（见 compose 中各服务设置） |
| VM 内存不足导致 Kafka 等容器被杀（OOM） | 11 个 JVM + 中间件都需要内存；建议 8GB 以上，4GB 不够时只启动部分服务或加 swap |
| 服务启动报 Nacos 连接失败 | 先确认 `docker compose ps` 中 nacos 已 Up，`docker compose logs nacos` 正常；等 30~60 秒后重启失败的服务：`docker compose restart user` 等 |
| search 服务启动失败、ES 没有索引 | 先确认 product-service 已启动并能处理 `/product/list`，ES 健康；`docker compose logs search`，等 product 就绪后 `docker compose restart search`。search 启动时会重新拉全量商品建索引 |
| 端口被占用（3306/8848/9200/15672/3000） | 停止 VM 上已有的旧 MySQL/Nacos/ES/服务，或修改 `docker-compose.yml` 的 `ports:` 左侧（宿主机端口） |
| 8080 打不开或页面 503 | 确认 `docker compose ps` 中 `store-web`、`store-gateway` 均 Up，防火墙放行 8080；503 文案表示 Nginx 连不上网关，看 `docker compose logs --tail=100 gateway` |
| 3000 端口打不开 | 检查 VM 防火墙/云安全组是否放行 3000；确认 `docker compose ps` 中 gateway Up；`curl http://127.0.0.1:3000/product/category/list -X POST` 在 VM 内测试 |
| 页面/接口 403、登录后没带 token | 新版本接口要求 `Authorization: Bearer <token>`；登录返回 `data: {token, user}`；如果是旧前端需要适配（见 [安全加固说明](安全加固说明.md)） |
| 浏览器前端跨域报错 | 前端与网关不同源时浏览器会拦截；给前端 dev server 配代理指向 `http://<VM_IP>:3000`，或在网关加 CORS 配置（当前仓库未内置 CORS） |
| 支付宝无法支付 | 检查 `.env` 的 `ALIPAY_*` 是沙箱新密钥；`ALIPAY_NOTIFY_URL` 必须公网可达，本地演示可用内网穿透工具；`return_url` 指向你的前端订单页 |

---

## 9. 安全与后续

- **不要**把 3306/8848/9200/15672 改成 `0.0.0.0` 暴露公网；当前 compose 只把它们绑定在 VM 的 127.0.0.1。
- 修改 `.env` 里的所有演示密码（`MYSQL_ROOT_PASSWORD`、`MYSQL_PASSWORD`、`RABBITMQ_*`、后台 `admin123` 等）；为公网部署准备正式域名、HTTPS 反向代理及更强的口令。
- `.env`、JWT 密钥、OSS/支付宝私钥不要提交到 Git；`.gitignore` 已忽略 `.env`。
- 前端：本仓库已带消费者前端 `store-front-web/`（`http://<VM_IP>:8080/#/`，见 `docs/消费者前端说明.md`）；如自行另写前端，网关 API 根地址是 `http://<VM_IP>:3000`，后台管理在 `/admin/`，需适配新的登录/鉴权/下单契约（`docs/安全加固说明.md` 第 3 节）。
- 如果前面把数据库创建在 Windows 本机：VM 里的 Docker 使用的是**容器内新建的 MySQL**（自动导入 `sql/init_full.sql`），不需要也不建议去连 Windows 上的 MySQL；两套数据库各自独立。
- 本指南中的镜像 tag 是在 2026-12 时常用版本；如 Docker Hub 访问困难，可在 `/etc/docker/daemon.json` 配镜像加速，或换成你内网镜像仓库里的等价镜像。

---

*相关文档：[数据库重建说明](数据库重建说明.md)、[安全加固说明](安全加固说明.md)、[凭据泄露补救指南](凭据泄露补救指南.md)。*
