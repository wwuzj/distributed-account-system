@echo off
chcp 65001 >nul
cd /d %~dp0
docker compose down
echo 已停止（保留 mysql 数据卷）。如需清空数据： docker compose down -v
pause
