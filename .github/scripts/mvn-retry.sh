#!/usr/bin/env bash
# 带退避重试的 Maven 包装脚本，用于缓解 Maven Central 429 限流导致的偶发失败。
# 用法：mvn-retry.sh clean verify -B
set -uo pipefail

MAX_ATTEMPTS="${MVN_RETRY_ATTEMPTS:-4}"
BASE_DELAY="${MVN_RETRY_DELAY:-15}"

attempt=1
while true; do
  # 首次失败后追加 -U，强制重新检查之前下载失败的依赖
  extra_args=()
  if [ "$attempt" -gt 1 ]; then
    extra_args+=("-U")
  fi

  if mvn "${extra_args[@]}" "$@"; then
    exit 0
  fi

  if [ "$attempt" -ge "$MAX_ATTEMPTS" ]; then
    echo "mvn 连续失败 ${attempt} 次，放弃重试 (´；ω；｀)" >&2
    exit 1
  fi

  delay=$((BASE_DELAY * attempt))
  echo "mvn 第 ${attempt} 次失败，${delay}s 后重试..." >&2
  sleep "$delay"
  attempt=$((attempt + 1))
done
