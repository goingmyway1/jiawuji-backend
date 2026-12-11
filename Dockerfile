# 生产镜像：只包含 JRE + 本地预构建的 jar，避免在 4G 服务器上跑 Maven 构建
# 使用前提：先在本机执行 ./mvnw -B -Dmaven.test.skip=true package
FROM eclipse-temurin:25-jre

ENV TZ=Asia/Shanghai \
    JAVA_OPTS="-Xms256m -Xmx1024m -XX:MaxMetaspaceSize=256m -XX:+ExitOnOutOfMemoryError"

WORKDIR /app
COPY target/jiawuji-backend-0.0.1-SNAPSHOT.jar app.jar

EXPOSE 8080

# 用 sh -c + exec 保证 java 进程能正确收到 SIGTERM，容器 stop 时优雅退出
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
