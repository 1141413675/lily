#!/usr/bin/env bash
# Runs Gradle with build output and caches kept outside the checkout.
# Usage: scripts/gradle.sh [--online] <gradle args...>
#   XIAOMAN_TOOLCHAIN  optional env script to source first (sets JAVA_HOME, ANDROID_HOME, ...)
#   XIAOMAN_BUILD_DIR  out-of-tree build root
#                       (default: <toolchain dir>/builds/<checkout hash>/out if XIAOMAN_TOOLCHAIN is set,
#                       else ${XDG_CACHE_HOME:-~/.cache}/xiaoman/<checkout hash>/out)
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Android SDK 里的 debug keystore：固定用 ~/.android 下的那份。
# 工具链环境常把 XDG_CONFIG_HOME 指到沙箱里，AGP 会跟着去找 $XDG_CONFIG_HOME/.android/debug.keystore，
# 那是另一个密钥——装到手机上会报 INSTALL_FAILED_UPDATE_INCOMPATIBLE（签名对不上）。
# 这里显式指回用户真实的 keystore，跟手机上已装的那版保持一致。
export ANDROID_USER_HOME="${ANDROID_USER_HOME:-$HOME/.android}"
# iCloud「桌面与文稿」会把目录里的文件复制成「名字 2.class」这类副本，落在 build 里会让 dex 报重复类。
# 构建前清掉 build 下的副本；源码里出现就停下并列出清单，避免带着脏源码继续编。
dupes_src="$(find "$here" -path "*/src/*" -name "* [0-9].*" -type f 2>/dev/null || true)"
if [[ -n "$dupes_src" ]]; then
  printf '发现疑似同步副本，先手动确认再构建：\n%s\n' "$dupes_src" >&2
  exit 1
fi
find "$here" -path "*/build/*" -name "* [0-9].*" -type f -delete 2>/dev/null || true
sha1() { if command -v sha1sum >/dev/null; then sha1sum; else shasum -a 1; fi; }
key="$(printf '%s' "$here" | sha1 | cut -c1-12)"
toolchain="${XIAOMAN_TOOLCHAIN:-}"
if [[ -n "$toolchain" ]]; then
  base="$(dirname "$toolchain")/builds/$key"
  # shellcheck disable=SC1090
  source "$toolchain"
else
  base="${XDG_CACHE_HOME:-$HOME/.cache}/xiaoman/$key"
fi
# A plain string, not an array: bash 3.2 (macOS) treats an empty array as unset under `set -u`.
offline="--offline"
if [[ "${1:-}" == "--online" ]]; then offline=""; shift; fi
export XIAOMAN_BUILD_DIR="${XIAOMAN_BUILD_DIR:-$base/out}"
mkdir -p "$XIAOMAN_BUILD_DIR" "$base/project-cache" "$base/kotlin"
gradle_bin="$(command -v gradle || true)"
if [[ -x "$here/gradlew" && -f "$here/gradle/wrapper/gradle-wrapper.jar" ]]; then gradle_bin="$here/gradlew"; fi
exec "$gradle_bin" -p "$here" ${offline:+"$offline"} \
  --project-cache-dir "$base/project-cache" \
  -Pkotlin.project.persistent.dir="$base/kotlin" \
  "$@"
