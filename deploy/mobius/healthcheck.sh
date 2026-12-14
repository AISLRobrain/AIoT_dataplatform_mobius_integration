#!/bin/sh
# Mobius 컨테이너 상태 점검: CSEBase 리소스 조회가 성공하면 정상으로 판단한다.
exec curl -fsS -o /dev/null \
    -H 'Accept: application/json' \
    -H 'X-M2M-RI: healthcheck' \
    -H 'X-M2M-Origin: SHealthCheck' \
    "http://localhost:${MOBIUS_PORT:-7579}/${MOBIUS_CSE_BASE:-Mobius}"
