# ============================================
# 苍穹外卖 — 多阶段 Docker 构建
# 构建命令：docker build -t sky-take-out:latest .
# ============================================

# ---------- 阶段1: Maven 构建 ----------
FROM maven:3.9-eclipse-temurin-21-alpine AS builder

WORKDIR /build

# 先复制 pom 文件，利用 Docker 缓存层加速依赖下载
COPY pom.xml .
COPY sky-common/pom.xml sky-common/
COPY sky-pojo/pom.xml sky-pojo/
COPY sky-server/pom.xml sky-server/

# 下载依赖（此层会被缓存，除非 pom 变化）
RUN mvn dependency:go-offline -B -q

# 复制源代码
COPY sky-common/src sky-common/src
COPY sky-pojo/src sky-pojo/src
COPY sky-server/src sky-server/src

# 构建（跳过测试以加速 CI 构建）
RUN mvn package -DskipTests -B -q

# ---------- 阶段2: 运行时镜像 ----------
FROM eclipse-temurin:21-jre-alpine

# 创建非 root 用户
RUN addgroup -S app && adduser -S app -G app

WORKDIR /app

# 从构建阶段复制 jar
COPY --from=builder /build/sky-server/target/sky-server-*.jar app.jar

# 创建日志目录
RUN mkdir -p /app/logs && chown app:app /app/logs

# 切换到非 root 用户
USER app

# 暴露端口
EXPOSE 8080

# JVM 参数（可根据服务器内存调整）
ENV JAVA_OPTS="-Xms256m -Xmx512m -XX:+UseG1GC -XX:MaxGCPauseMillis=200"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
