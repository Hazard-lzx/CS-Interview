# =====================================================================
# 通用 Java 服务镜像（M10）：构建参数 SERVICE 指定模块名
#   interview-gateway / interview-user / interview-question /
#   interview-interview / interview-judge / interview-plan
# 构建上下文必须为 backend/ 目录
# =====================================================================
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
# Maven 阿里云镜像（国内构建加速）
RUN mkdir -p /root/.m2 \
 && printf '%s\n' \
    '<settings xmlns="http://maven.apache.org/SETTINGS/1.0.0">' \
    '  <mirrors>' \
    '    <mirror>' \
    '      <id>aliyun</id>' \
    '      <mirrorOf>central</mirrorOf>' \
    '      <url>https://maven.aliyun.com/repository/public</url>' \
    '    </mirror>' \
    '  </mirrors>' \
    '</settings>' > /root/.m2/settings.xml
COPY . .
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:17-jre
ARG SERVICE
WORKDIR /app
COPY --from=build /src/interview-${SERVICE}/target/*.jar /app/app.jar
ENV TZ=Asia/Shanghai
# 容器内注册到 Nacos 的 IP 由 Docker 网络自动分配，无需指定
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/app.jar"]
