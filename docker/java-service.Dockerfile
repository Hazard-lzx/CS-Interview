# =====================================================================
# 通用 Java 服务镜像：构建参数 SERVICE 指定模块名
#   interview-gateway / interview-app / interview-judge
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
# 容器内服务通过 Docker Compose 服务名和静态 URL 互通
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-jar", "/app/app.jar"]
