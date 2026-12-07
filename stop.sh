#!/usr/bin/env bash
# 停止并移除容器（保留 mysql 数据卷）
set -e
cd "$(dirname "$0")"
docker compose down
echo "已停止（保留 mysql 数据卷）。如需清空数据： docker compose down -v"
