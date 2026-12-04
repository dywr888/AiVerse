#!/usr/bin/env bash
# select-gradle-mirror.sh — 按优先级探测 Gradle 分发包镜像，选第一个返回 2xx 的改写进 wrapper 配置。
# 背景：单一镜像偶发自定义错误码（如腾讯云 616）时 wrapper 会直接退出，不再往下兜底；
# 这里遇到非 2xx 就切下一个镜像，全部不可用才失败退出。
set -euo pipefail

cd "$(dirname "$0")/.."

PROPERTIES="gradle/wrapper/gradle-wrapper.properties"
if [ ! -f "$PROPERTIES" ]; then
  echo "[mirror] 找不到 $PROPERTIES" >&2
  exit 1
fi

# 从现有 distributionUrl 取分发包文件名（如 gradle-8.14-all.zip），版本升级后自动跟随，不硬编码。
CUR_URL=$(grep '^distributionUrl=' "$PROPERTIES" | sed 's/^distributionUrl=//; s/\\//g')
FILENAME=$(basename "$CUR_URL")
if [ -z "$FILENAME" ] || [ "$FILENAME" = "/" ]; then
  echo "[mirror] 无法从 $PROPERTIES 解析分发包文件名: $CUR_URL" >&2
  exit 1
fi

# 镜像前缀，顺序即优先级：华为第一，腾讯第二，官方兜底。
MIRRORS=(
  "https://mirrors.huaweicloud.com/gradle/"
  "https://mirrors.cloud.tencent.com/gradle/"
  "https://services.gradle.org/distributions/"
)

pick_url=""
for PREFIX in "${MIRRORS[@]}"; do
  URL="${PREFIX}${FILENAME}"
  CODE=$(curl -sIL --max-time 15 -o /dev/null -w '%{http_code}' "$URL" 2>/dev/null || echo "000")
  echo "[mirror] 探测 $URL -> HTTP $CODE"
  if [ "$CODE" -ge 200 ] && [ "$CODE" -lt 300 ]; then
    pick_url="$URL"
    break
  fi
done

if [ -z "$pick_url" ]; then
  echo "[mirror] 所有镜像均不可用（2xx 才算成功），停止构建" >&2
  exit 1
fi

# 重建配置：去掉旧 distributionUrl 行后追加选中的镜像（URL 原样写入，避免 sed 替换串解析反斜杠）。
{ grep -v '^distributionUrl=' "$PROPERTIES"; echo "distributionUrl=$pick_url"; } > "$PROPERTIES.tmp"
mv "$PROPERTIES.tmp" "$PROPERTIES"
echo "[mirror] 选用镜像: $pick_url"
grep '^distributionUrl=' "$PROPERTIES"
