# KETI Mobius(oneM2M IN-CSE) 오픈소스를 내려받아 실행하는 이미지
#   - 소스: https://github.com/IoTKETI/Mobius (BSD-3-Clause)
#   - 본 저장소에는 Mobius 소스를 포함하지 않고, 빌드 시점에 지정한 버전을 내려받는다.
FROM node:20-bookworm-slim

ARG MOBIUS_REPO=https://github.com/IoTKETI/Mobius.git
ARG MOBIUS_REF=3.2.0

RUN apt-get update \
    && apt-get install -y --no-install-recommends git ca-certificates curl \
    && rm -rf /var/lib/apt/lists/*

RUN git clone --depth 1 --branch ${MOBIUS_REF} ${MOBIUS_REPO} /opt/mobius

WORKDIR /opt/mobius
RUN npm install --omit=dev --no-audit --no-fund

# 최초 기동 시 conf.json 을 비대화형으로 만드는 스크립트
COPY init-conf.js /opt/aiot/init-conf.js
COPY entrypoint.sh /opt/aiot/entrypoint.sh
COPY healthcheck.sh /opt/aiot/healthcheck.sh
RUN chmod +x /opt/aiot/entrypoint.sh /opt/aiot/healthcheck.sh && mkdir -p /data

ENV MOBIUS_HOME=/opt/mobius \
    MOBIUS_SQLITE_PATH=/data/mobius.db

EXPOSE 7579
VOLUME ["/data"]

ENTRYPOINT ["/opt/aiot/entrypoint.sh"]
