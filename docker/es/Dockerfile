# Elasticsearch 8.13.4 + ik 中文分词插件（版本必须与 ES 主版本一致）
# 基础镜像改用 Docker Hub 官方 tag（可走国内镜像加速器；docker.elastic.co 不受加速器代理）
# ik 插件改从 infinilabs 官方 CDN 下载（GitHub releases 国内不可达）
FROM elasticsearch:8.13.4

RUN bin/elasticsearch-plugin install --batch \
    https://get.infini.cloud/elasticsearch/analysis-ik/8.13.4
