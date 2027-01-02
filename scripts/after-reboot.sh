#!/usr/bin/env bash
# ============================================================================
# 电脑/虚拟机重启后的“一键恢复”脚本（在 VM 上执行）
# 作用：
#   1) 先 docker compose down 停掉开机自启时可能启动顺序错误的容器（绝不加 -v，数据卷全部保留）；
#   2) 再调用 scripts/vm-start.sh 按阶段等待中间件就绪后启动全部服务；
#   3) 最后打印关键状态与验证结果。
# 用法（在 VM 上）：
#   cd /opt/store/store-master && bash scripts/after-reboot.sh
# ============================================================================
set -euo pipefail

cd "$(dirname "$0")/.."

if ! docker compose version >/dev/null 2>&1; then
    echo "[错误] docker compose 不可用，请确认已安装 Docker + Compose v2"
    exit 1
fi

echo "[1/3] 停止开机自启的旧容器（数据卷保留）..."
docker compose down --remove-orphans

echo "[2/3] 分阶段启动全套服务（约 3~8 分钟）..."
bash scripts/vm-start.sh

echo "[3/3] 验证..."
echo "--- 容器数（期望 18 个 Up/healthy）---"
docker compose ps --format 'table {{.Name}}\t{{.Status}}' | tail -n +2 | wc -l
echo "--- 网关分类接口 ---"
curl -s -m 8 -X POST http://127.0.0.1:3000/product/category/list | head -c 160 || true
echo
echo "--- AI 助手健康检查（期望 llm_configured:true）---"
curl -s -m 8 http://127.0.0.1:3000/ai/health || true
echo
echo "--- Nacos 已注册服务数（期望 11）---"
curl -s -m 5 'http://127.0.0.1:8848/nacos/v1/ns/service/list?pageNo=1&pageSize=50' | grep -o '"count":[0-9]*' || true
echo "--- ES 商品索引数（期望 15；刚重启时若为 0 等 search 同步 30~60 秒）---"
curl -s -m 5 http://127.0.0.1:9200/product/_count || true
echo
echo "--- 磁盘剩余（可用应大于 1G，使用率 < 90% 更稳）---"
df -h / | tail -1
echo
echo "完成。如果分类接口为空或 Nacos 服务数不足 10，等 30 秒后再看，或执行：docker compose restart gateway"
