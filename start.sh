#!/usr/bin/env bash
# 一键启动 distributed-account-system（应用栈）
set -e
cd "$(dirname "$0")"

echo "==> 构建并启动（mysql / redis / rocketmq / account / transaction / ai）"
docker compose up -d --build

echo "==> 容器状态"
docker compose ps

cat <<'EOF'
启动完成。
- 跟踪日志： docker compose logs -f
- 查看某服务： docker compose logs -f transaction-service
- 停止(保留数据)： ./stop.sh
- 停止(清数据)：   docker compose down -v
- 含可观测性：     docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d --build
演示步骤见 README.md
EOF
