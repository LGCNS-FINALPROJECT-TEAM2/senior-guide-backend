#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
contract_python="${CONTRACT_PYTHON:-python3}"
export PYTHONDONTWRITEBYTECODE=1
c1="contracts/c1-app-server.openapi.yaml"
c2="contracts/c2-server-ai.openapi.yaml"
c3="contracts/c3-maps.openapi.yaml"

npx --yes @redocly/cli@2.87.0 lint --config contracts/redocly.yaml "$c1" "$c2" "$c3"

for suite in korail baemin kakao account v090; do
  "$contract_python" contracts/tools/check_examples.py "$c1" "contracts/examples/$suite"
done
# 기존 C2 예시 폴더가 통째로 빠져도 검사가 조용히 생략되지 않게 한다.
required_c2=(korail-ai kakao-list-ai baemin-ai v040-ai)
c2_version=$("$contract_python" -c 'import sys, yaml; print(yaml.safe_load(open(sys.argv[1], encoding="utf-8"))["info"]["version"])' "$c2")
if [[ "$c2_version" == 0.6.* || "$c2_version" == 0.7.* ]]; then
  required_c2+=(v060-ai)
fi
if [[ "$c2_version" == 0.7.* ]]; then
  required_c2+=(v070-ai)
fi
for suite in "${required_c2[@]}"; do
  if [[ ! -f "contracts/examples/$suite/manifest.json" ]]; then
    echo "C2 예시 목록 누락: $suite/manifest.json" >&2
    exit 1
  fi
done
# 새 버전의 예시(예: v060-ai)도 동일한 두 검사를 거친다.
for dir in contracts/examples/*-ai/; do
  echo "C2 검사: $dir"
  "$contract_python" contracts/tools/check_examples.py "$c2" "$dir"
  "$contract_python" contracts/tools/check_semantics.py "$dir"
done
"$contract_python" contracts/tools/check_examples.py "$c3" contracts/examples/apps
"$contract_python" contracts/tools/check_privacy.py contracts/c4-common.yaml \
  contracts/examples/korail contracts/examples/baemin contracts/examples/kakao

"$contract_python" contracts/tools/test_check_semantics.py
"$contract_python" contracts/tools/test_intent_change.py

"$contract_python" contracts/tools/check_common.py contracts
"$contract_python" contracts/tools/check_map.py contracts/c3-connectome.schema.json contracts/examples/korail-map
"$contract_python" contracts/tools/check_map_select.py contracts/examples/map-select/cases.json
# (12/22) 없앤 문구가 다시 나오면 실패. 목록 contracts/retired-phrases.yaml
"$contract_python" contracts/tools/check_retired.py --selftest
"$contract_python" contracts/tools/check_retired.py contracts
