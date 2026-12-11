#!/usr/bin/env bash
# 一键部署：本地打包 -> 上传 jar/编排文件 -> 服务器上重建容器
# 用法：SERVER=root@1.2.3.4 ./deploy/deploy.sh
# 可选：APP_DIR=/opt/jiawuji（默认 /opt/jiawuji）
set -euo pipefail

SERVER="${SERVER:?请指定服务器，例如 SERVER=root@1.2.3.4 ./deploy/deploy.sh}"
APP_DIR="${APP_DIR:-/opt/jiawuji}"

cd "$(dirname "$0")/.."

echo "==> 本地打包（需要 JDK 25）"
./mvnw -B -Dmaven.test.skip=true package

echo "==> 上传文件到 ${SERVER}:${APP_DIR}"
ssh "$SERVER" "mkdir -p ${APP_DIR}/target"
scp target/jiawuji-backend-0.0.1-SNAPSHOT.jar "$SERVER:${APP_DIR}/target/"
scp Dockerfile docker-compose.prod.yml "$SERVER:${APP_DIR}/"

if ! ssh "$SERVER" "test -f ${APP_DIR}/.env"; then
  scp .env.example "$SERVER:${APP_DIR}/.env.example"
  cat <<EOF
==> 首次部署，需要先填写环境变量：
    ssh ${SERVER}
    cd ${APP_DIR}
    cp .env.example .env && vi .env   # 填 DB_PASSWORD / REDIS_PASSWORD / JWT_SECRET / WX_*
  填好后重新执行本脚本。
EOF
  exit 1
fi

echo "==> 构建并重启容器"
ssh "$SERVER" "cd ${APP_DIR} && docker compose -f docker-compose.prod.yml up -d --build"

echo "==> 等待应用就绪并做健康检查"
ssh "$SERVER" "for i in \$(seq 1 30); do curl -fsS http://127.0.0.1:8080/actuator/health && exit 0; sleep 2; done; echo '健康检查失败，查看日志：docker logs jiawuji-app'; exit 1"

echo "==> 部署完成"
