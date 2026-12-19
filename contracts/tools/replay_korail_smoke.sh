#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."
fixture="contracts/examples/korail/ok05-next-map"
expected_response="$fixture.response.json"

test_dir="$(mktemp -d "${TMPDIR:-/tmp}/dotori-korail-XXXXXX")"
response_file="$test_dir/received.json"
export GUIDE_SMOKE_PORT=0
export KORAIL_MOCK_RESPONSE="$test_dir/served.json"
suffix="$(basename "$test_dir" | tr '[:upper:]' '[:lower:]')"
compose=(docker compose --project-name "$suffix")

cleanup() {
  local status=$?
  trap - EXIT
  if (( status != 0 )); then
    "${compose[@]}" ps --all || true
    "${compose[@]}" logs --no-color --tail 30 backend ai || true
  fi
  "${compose[@]}" down --volumes || status=1
  rm -f -- "$response_file" "$KORAIL_MOCK_RESPONSE"
  rmdir -- "$test_dir"
  exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

cp "$expected_response" "$KORAIL_MOCK_RESPONSE"
"${compose[@]}" config --quiet
"${compose[@]}" up -d
base_url="http://$("${compose[@]}" port backend 80)"

# The existing smoke route also waits for the mock backend and AI to be ready.
curl --silent --show-error --fail --retry 8 --retry-all-errors \
  --retry-delay 1 --retry-max-time 25 --max-time 3 \
  --output "$response_file" "$base_url/guide"
jq -se 'length == 1 and (.[0] | .mode == "mock" and .target == "attach_button")' \
  "$response_file" >/dev/null
printf '%s\n' 'PASS  GET /guide (mode=mock, target=attach_button)'

check_korail() {
  local http_status actual_idx
  http_status="$(curl --silent --show-error --max-time 5 \
    --header 'Content-Type: application/json' --data-binary "@$fixture.request.json" \
    --output "$response_file" --write-out '%{http_code}' "$base_url/v1/guide/next")" || return 1
  if [[ "$http_status" != "200" ]]; then
    printf 'POST /v1/guide/next: expected HTTP 200, received %s\n' "$http_status" >&2
    return 1
  fi
  if ! jq -se 'length == 1 and (.[0] | type == "object")' "$response_file" >/dev/null; then
    printf '%s\n' 'POST /v1/guide/next: expected one JSON object' >&2
    return 1
  fi

  actual_idx="$(jq -r '.target.idx' "$response_file")"
  printf 'POST /v1/guide/next: HTTP %s, target.idx=%s\n' "$http_status" "$actual_idx"
  if ! jq -se --slurpfile expected "$expected_response" '
    def guide_fields: {requestId, snapshotId, status, target, source};
    ($expected | length) == 1 and (.[0] | guide_fields) == ($expected[0] | guide_fields)
  ' "$response_file" >/dev/null; then
    printf '%s\n' 'C1 mismatch: requestId, snapshotId, status, target or source differs from ok05-next-map' >&2
    return 2
  fi
}
check_korail
printf '%s\n' 'PASS  C1 ok05-next-map 정상 응답'

# Change only the temporary response served by the mock, keeping the contract intact.
jq '.target.idx = (if .target.idx == 5 then 3 else 5 end)' "$expected_response" \
  > "$KORAIL_MOCK_RESPONSE"
if check_korail; then
  printf '%s\n' 'FAIL  잘못된 버튼 번호가 계약 검사를 통과했습니다.' >&2
  exit 1
elif [[ "$?" != 2 ]]; then
  printf '%s\n' 'FAIL  계약 불일치와 다른 이유로 실패했습니다.' >&2
  exit 1
fi
jq -es --slurpfile served "$KORAIL_MOCK_RESPONSE" \
  '.[0].target.idx == $served[0].target.idx' "$response_file" >/dev/null
printf '%s\n' 'PASS  HTTP 200이어도 틀린 버튼 번호를 거절했습니다.'
