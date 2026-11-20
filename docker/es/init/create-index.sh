#!/bin/sh
# ES question 索引初始化（幂等，由 es-init 一次性容器执行）
set -e

until curl -sf http://es:9200 >/dev/null 2>&1; do
  echo "waiting for elasticsearch..."
  sleep 2
done

STATUS=$(curl -s -o /dev/null -w "%{http_code}" http://es:9200/question)
if [ "$STATUS" = "200" ]; then
  echo "index 'question' already exists, skip creating"
else
  curl -sf -X PUT http://es:9200/question \
    -H 'Content-Type: application/json' \
    --data-binary @/init/question-index.json
  echo ""
  echo "index 'question' created"
fi
