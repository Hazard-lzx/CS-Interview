# =====================================================================
# 前端镜像（M10）：Node 构建 + Nginx 托管（构建上下文为 frontend/ 目录）
# =====================================================================
FROM node:20-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
# npmmirror 镜像（国内构建加速）
RUN npm ci --registry=https://registry.npmmirror.com
COPY . .
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=build /src/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
