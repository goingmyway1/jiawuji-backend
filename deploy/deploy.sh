#!/usr/bin/env bash
# 一键部署：本地打包 -> 上传 jar/编排文件 -> 服务器上重建容器
# 用法：
#   1) 已配置 .env.deploy 时直接运行：./deploy/deploy.sh
#   2) 或临时覆盖服务器：SERVER=root@1.2.3.4 ./deploy/deploy.sh
# 可选：APP_DIR=/opt/jiawuji（默认 /opt/jiawuji），SKIP_BUILD=1（跳过本地重新打包）
set -euo pipefail

cd "$(dirname "$0")/.."

if [[ -f ".env.deploy" ]]; then
  set -a
  # shellcheck disable=SC1091
  source ".env.deploy"
  set +a
fi

SERVER="${SERVER:?请指定服务器（或在 .env.deploy 中配置 SERVER=root@x.x.x.x），例如 SERVER=root@1.2.3.4 ./deploy/deploy.sh}"
APP_DIR="${APP_DIR:-/opt/jiawuji}"

# 开启 SSH 连接复用：未配免密公钥时全程也只需输入 1 次密码
SSH_CTL="/tmp/jiawuji-deploy-%C"
SSH_OPTS=(-o ControlMaster=auto -o "ControlPath=${SSH_CTL}" -o ControlPersist=120s -o StrictHostKeyChecking=accept-new)
cleanup() {
  ssh "${SSH_OPTS[@]}" -O exit "$SERVER" >/dev/null 2>&1 || true
}
trap cleanup EXIT

if [[ "${SKIP_BUILD:-0}" != "1" ]]; then
  echo "==> 本地打包（需要 JDK 25）"
  ./mvnw -B -Dmaven.test.skip=true package
fi

echo "==> 连接服务器并上传文件到 ${SERVER}:${APP_DIR}"
ssh "${SSH_OPTS[@]}" "$SERVER" "mkdir -p ${APP_DIR}/target"
scp "${SSH_OPTS[@]}" target/jiawuji-backend-0.0.1-SNAPSHOT.jar "$SERVER:${APP_DIR}/target/"
scp "${SSH_OPTS[@]}" Dockerfile docker-compose.prod.yml "$SERVER:${APP_DIR}/"

if ! ssh "${SSH_OPTS[@]}" "$SERVER" "test -f ${APP_DIR}/.env"; then
  scp "${SSH_OPTS[@]}" .env.example "$SERVER:${APP_DIR}/.env.example"
  cat <<EOF
==> 首次部署，需要先填写环境变量：
    ssh ${SERVER}
    cd ${APP_DIR}
    cp .env.example .env && vi .env   # 填 DB_PASSWORD / REDIS_PASSWORD / JWT_SECRET / WX_*
  填好后重新执行本脚本。
EOF
  exit 1
fi

echo "==> 构建并重启容器（Flyway 将自动执行 V2 增量迁移）"
ssh "${SSH_OPTS[@]}" "$SERVER" "cd ${APP_DIR} && docker compose -f docker-compose.prod.yml up -d --build"

echo "==> 等待应用就绪并做健康检查"
ssh "${SSH_OPTS[@]}" "$SERVER" "for i in \$(seq 1 30); do curl -fsS http://127.0.0.1:8080/actuator/health && echo '' && exit 0; sleep 2; done; echo '健康检查失败，查看日志：docker logs jiawuji-app'; exit 1"

echo "==> 部署完成"
