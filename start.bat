@echo off
chcp 65001 >nul
cd /d %~dp0

echo == 构建并启动 distributed-account-system（mysql / redis / rocketmq / account / transaction / ai）==
docker compose up -d --build

echo == 容器状态 ==
docker compose ps

echo ==
echo 启动完成。
echo  跟踪日志:    docker compose logs -f
echo  停止(保留数据):  stop.bat
echo  停止(清数据):    docker compose down -v
echo  含可观测性:      docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d --build
echo 演示步骤见 README.md
pause
