# go-judge 判题沙箱（M8）
# 基础镜像默认不含 JDK/Node，这里补齐三语言运行时：
#   java（javac 编译 + java 运行）/ python3 / node
# 国内网络拉不动 Docker Hub 时，先手动拉取并 retag：
#   docker pull docker.1ms.run/criyle/executorserver:latest
#   docker tag  docker.1ms.run/criyle/executorserver:latest criyle/executorserver:latest
# 或经 build arg 覆盖基础镜像前缀。
ARG EXECUTOR_IMAGE=criyle/executorserver:latest
FROM ${EXECUTOR_IMAGE}

RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      openjdk-17-jdk-headless \
      python3 \
      nodejs \
 && rm -rf /var/lib/apt/lists/*
