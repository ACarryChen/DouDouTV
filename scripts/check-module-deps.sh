#!/usr/bin/env bash
# 模块依赖方向校验：只允许内层模块被外层依赖，禁止反向依赖与循环。
# 规则一旦被代码破坏，CI 在这里直接拦住。
set -euo pipefail
cd "$(dirname "$0")/.."

modules=(core designsystem data player fongmi catvod app)
declare -A allowed=(
  [core]=""
  [designsystem]="core"
  [data]="core fongmi"
  [player]="core data fongmi"
  [fongmi]="catvod"
  [catvod]=""
  [app]="core designsystem data player fongmi catvod"
)

fail=0
for mod in "${modules[@]}"; do
  file="${mod}/build.gradle.kts"
  [ -f "$file" ] || { echo "::error::缺少模块构建文件：$file"; fail=1; continue; }
  deps=$(grep -oE 'project\(":[A-Za-z0-9_-]+"\)' "$file" | sed -E 's/project\(":([^"]+)"\)/\1/' | sort -u || true)
  for dep in $deps; do
    if [[ " ${allowed[$mod]} " != *" $dep "* ]]; then
      echo "::error::依赖方向违规：:${mod} -> :${dep}（允许：:${mod} -> ${allowed[$mod]:-无}）"
      fail=1
    fi
  done
done

if [ "$fail" -ne 0 ]; then
  exit 1
fi
echo "模块依赖方向检查通过：:core <- :designsystem/:data/:player <- :app"
