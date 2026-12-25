#!/usr/bin/env bash
# 旧的 4thline Maven 仓库不可用时，从官方源码构建 Cling 及其依赖。
# 在线：bash scripts/build-with-cling.sh :app:assembleJavaDebug
# 离线：CLING_DIR=/path/to/cling SEAMLESS_DIR=/path/to/seamless \
#       bash scripts/build-with-cling.sh --offline :app:assembleJavaDebug
# 离线运行需提前缓存 Gradle 依赖及指定提交。源码和 JAR 缓存在 build/cling/。
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
cache="$root/build/cling"
mkdir -p "$cache"
options=(--no-daemon --max-workers=4)
offline=false
if [[ ${1:-} == --offline ]]; then
    offline=true
    options+=(--offline)
    shift
fi

export_sources() {
    set -e  # Bash 默认在命令替换中忽略 errexit。
    local name=$1 rev=$2 repo=$3
    local dest="$cache/$name-$rev"
    if [[ ! -d "$dest" ]]; then
        if [[ -z "$repo" ]]; then
            if $offline; then
                echo "缺少 $name 源码，请指定对应的本地 Git 仓库或先在线构建。" >&2
                exit 1
            fi
            repo="$cache/$name.git"
            git init -q --bare "$repo"
            git -C "$repo" fetch --depth=1 "https://github.com/4thline/$name.git" "$rev"
        fi
        # 仅导出指定版本，保持用户的检出分支及本地修改不变。
        local tmp
        tmp=$(mktemp -d "$cache/$name.XXXXXXXX")
        git -C "$repo" archive "$rev" | tar -x -C "$tmp"
        mv "$tmp" "$dest"
    fi
    echo "$dest"
}

cling=$(export_sources cling c1a9b8bf37a36a45b9924902179f9b23950b7340 "${CLING_DIR:-}")
seamless=$(export_sources seamless 50c0fe2af31ce0ae4f08292de61cba1ff8c426f7 "${SEAMLESS_DIR:-}")

cd "$root"
bash gradlew "${options[@]}" --project-cache-dir "$cache/gradle" -p scripts/cling \
    "-PclingSrc=$cling" "-PseamlessSrc=$seamless" jar
if [[ $# == 0 ]]; then set -- :app:assembleJavaDebug; fi
exec bash gradlew "${options[@]}" -I scripts/cling/init.gradle "$@"
