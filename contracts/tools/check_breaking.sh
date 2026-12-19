#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
base_commit="${1:?Usage: check_breaking.sh <base-commit>}"
git cat-file -e "$base_commit^{commit}"
oasdiff_bin="${OASDIFF:-oasdiff}"
base_dir="$(mktemp -d)"
trap 'rm -rf -- "$base_dir"' EXIT

# Preserve relative references such as the C3 map schema in the base revision.
if git cat-file -e "$base_commit:contracts" 2>/dev/null; then
  git archive "$base_commit" contracts | tar -x -C "$base_dir"
fi

for name in c1-app-server c2-server-ai c3-maps; do
  spec="contracts/$name.openapi.yaml"
  base_file="$base_dir/$spec"
  if [[ ! -f "$base_file" ]]; then
    printf '%s\n' "$spec: 처음 추가한 계약이므로 비교 기준이 없습니다."
    continue
  fi
  if "$oasdiff_bin" breaking "$base_file" "$spec" --fail-on ERR; then
    continue
  else
    status=$?
  fi
  case "$status" in
    1) printf '::warning file=%s::이전 클라이언트에 영향을 주는 변경이 있습니다. CHANGELOG와 관련 파트 확인 필요\n' "$spec" ;;
    *) printf '%s\n' "oasdiff 실행 오류 (exit $status): $spec" >&2; exit "$status" ;;
  esac
done
