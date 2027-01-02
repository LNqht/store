#!/usr/bin/env bash
# ============================================================================
# 在 Linux 虚拟机（Docker Compose v2）上分阶段启动 b2c-cloud-store。
# 用法（在仓库根目录）：
#   bash scripts/vm-start.sh
# 前置条件：
#   - 已安装 Docker 与 docker compose 插件
#   - 已执行 mvn clean package -DskipTests，生成 11 个可执行 jar
#   - 已 cp .env.example .env 并填好必要配置
# ============================================================================
set -euo pipefail

cd "$(dirname "$0")/.."

if ! command -v docker >/dev/null 2>&1; then
    echo "[错误] 未找到 docker，请先安装 Docker。"
    exit 1
fi
if ! docker compose version >/dev/null 2>&1; then
    echo "[错误] docker compose 插件不可用，请安装 Docker Compose v2。"
    exit 1
fi
if [ ! -f .env ]; then
    echo "[错误] 缺少 .env：请先执行 cp .env.example .env 并填写必要配置。"
    exit 1
fi

jars=(
    "store-front-category/target/store-front-category-1.0.0.jar"
    "store-front-product/target/store-front-product-1.0.0.jar"
    "store-front-user/target/store-front-user-1.0.0.jar"
    "store-front-carousel/target/store-front-carousel-1.0.0.jar"
    "store-front-collect/target/store-front-collect-1.0.0.jar"
    "store-front-cart/target/store-front-cart-1.0.0.jar"
    "store-front-order/target/store-front-order-1.0.0.jar"
    "store-search/target/store-search-1.0.0.jar"
    "store-static-oss/target/store-static-oss-1.0.0.jar"
    "store-admin/target/store-admin-1.0.0.jar"
    "store-gateway/target/store-gateway-1.0.0.jar"
)
for jar in "${jars[@]}"; do
    if [ ! -f "$jar" ]; then
        echo "[错误] 缺少可执行 jar：$jar"
        echo "请先在仓库根目录执行：mvn clean package -DskipTests"
        exit 1
    fi
done

mysql_ok() {
    docker compose exec -T mysql sh -c \
        'mysql -h localhost -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SELECT COUNT(*) FROM store_product.product;"' \
        2>/dev/null | grep -qE '^[0-9]+$'
}
redis_ok() {
    docker compose exec -T redis redis-cli ping 2>/dev/null | grep -q PONG
}
rabbit_ok() {
    docker compose exec -T rabbitmq rabbitmq-diagnostics -q ping >/dev/null 2>&1
}
port_ok() {
    (exec 3<>"/dev/tcp/127.0.0.1/$1") >/dev/null 2>&1
}
wait_for() {
    local name="$1"
    shift
    local i
    for i in $(seq 1 120); do
        if "$@" >/dev/null 2>&1; then
            echo "  - $name 已就绪"
            return 0
        fi
        sleep 2
    done
    echo "  - [超时] $name 未就绪，请检查日志：docker compose logs $name"
    return 1
}

echo "[1/4] 启动中间件：mysql / redis / rabbitmq / elasticsearch(含IK) / nacos"
docker compose up -d mysql redis rabbitmq elasticsearch nacos
echo "等待中间件就绪（首次启动需要初始化 MySQL 演示库、构建/启动 ES+IK、启动 Nacos，约 1~3 分钟）..."
wait_for "MySQL（含 init_full.sql）" mysql_ok
wait_for "Redis" redis_ok
wait_for "RabbitMQ" rabbit_ok
wait_for "Elasticsearch（端口 9200）" port_ok 9200
wait_for "Nacos（端口 8848）" port_ok 8848
sleep 8

echo "[2/4] 启动基础业务服务：category / product / user / carousel / collect / cart / order / static-oss"
docker compose up -d category product user carousel collect cart order static-oss
sleep 20

echo "[3/4] 启动 search 服务（会连接 ES 并从 product-service 拉取商品做索引初始化）"
docker compose up -d search
sleep 15

echo "[4/4] 启动 admin / gateway、消费者前端 web 与 AI 导购服务 ai"
docker compose up -d admin gateway
sleep 5
docker compose up -d web
docker compose up -d ai
sleep 2

echo ""
echo "==================== 启动结束 ===================="
docker compose ps
echo ""
echo "消费者前端：http://<虚拟机IP>:8080/#/"
echo "网关地址：http://<虚拟机IP>:3000"
echo "后台入口：http://<虚拟机IP>:3000/admin/"
VM_IP="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
if [ -n "${VM_IP:-}" ]; then
    echo "本机检测到的 IP：$VM_IP"
    echo "  消费者前端 http://$VM_IP:8080/#/"
    echo "  网关       http://$VM_IP:3000"
    echo "  管理后台   http://$VM_IP:3000/admin/"
fi
echo "查看日志：docker compose logs -f --tail=100 <服务名>"
echo "注意：如果某个服务反复重启，看日志定位；常见原因是 .env 未填好（JWT_SECRET/INTERNAL_API_TOKEN/ALIPAY_*）或内存不足。"
