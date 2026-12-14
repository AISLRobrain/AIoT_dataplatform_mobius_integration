#!/bin/sh
# Mobius 컨테이너 진입점
#   1) conf.json 이 없으면 환경 변수 값으로 생성한다 (init-conf.js)
#   2) Mobius 를 기동한다
set -e

cd "${MOBIUS_HOME:-/opt/mobius}"

node /opt/aiot/init-conf.js

exec node mobius.js
