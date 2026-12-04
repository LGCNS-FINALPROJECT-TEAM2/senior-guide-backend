#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
contract_python="${CONTRACT_PYTHON:-python3}"
c1="contracts/c1-app-server.openapi.yaml"
c2="contracts/c2-server-ai.openapi.yaml"
c3="contracts/c3-maps.openapi.yaml"

npx --yes @redocly/cli@2.87.0 lint --config contracts/redocly.yaml "$c1" "$c2" "$c3"

"$contract_python" contracts/tools/check_examples.py "$c1" contracts/examples/korail
"$contract_python" contracts/tools/check_examples.py "$c2" contracts/examples/korail-ai
"$contract_python" contracts/tools/check_examples.py "$c2" contracts/examples/kakao-list-ai

"$contract_python" contracts/tools/check_semantics.py contracts/examples/korail-ai
"$contract_python" contracts/tools/check_semantics.py contracts/examples/kakao-list-ai
"$contract_python" contracts/tools/test_check_semantics.py

"$contract_python" contracts/tools/check_common.py contracts
"$contract_python" contracts/tools/check_map.py contracts/c3-connectome.schema.json contracts/examples/korail-map
