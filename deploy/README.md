# 통합 실행 환경 (Docker Compose)

AIoT 데이터 플랫폼이 연동하는 외부 시스템을 한 번에 실행하기 위한 구성입니다.
oneM2M IoT 플랫폼은 KETI의 오픈소스 [Mobius](https://github.com/IoTKETI/Mobius)를 빌드 시점에 내려받아 사용합니다.

## 구성

| 서비스 | 이미지 | 호스트 포트 | 용도 |
|--------|--------|-------------|------|
| `mobius` | `deploy/mobius` 에서 빌드 (Mobius 3.2.0) | 7579 | oneM2M IN-CSE (센서 데이터·제어 리소스 저장) |
| `mosquitto` | `eclipse-mosquitto:2` | 1883 | Mobius 구독(Subscription) 알림 전달용 MQTT 브로커 |
| `kafka` | `apache/kafka:3.7.0` | 9092 | 모듈 간 비동기 메시징 |
| `postgres` | `postgres:14` | 5431 | Service Manager 메타데이터 |
| `redis` | `redis:7-alpine` | 6379 | 캐시 |
| `servicemanager` | `servicemanager/dockerfile` 에서 빌드 | 9090 | Service Manager (`app` 프로파일에서만 실행) |

```
deploy/
├── docker-compose.yml
├── .env.example                 # 환경 설정 예시 (.env 로 복사해서 사용)
├── mobius/
│   ├── Dockerfile               # Mobius 소스 내려받기 및 의존성 설치
│   ├── entrypoint.sh            # 설정 파일 생성 후 Mobius 기동
│   ├── init-conf.js             # 환경 변수로 conf.json 생성 (비대화형)
│   └── healthcheck.sh           # CSEBase 조회 기반 상태 점검
├── mosquitto/mosquitto.conf
└── postgres/init/               # service_manager 스키마 생성
```

## 실행

```bash
cd deploy
cp .env.example .env             # MOBIUS_SUPERUSER, POSTGRES_PASSWORD 값 변경

# 인프라만 실행 (Service Manager 는 호스트에서 직접 실행)
docker compose up -d --build

# 인프라 + Service Manager
docker compose --profile app up -d --build

docker compose ps                # mobius, postgres 가 healthy 인지 확인
```

Mobius 동작 확인:

```bash
curl -H 'Accept: application/json' -H 'X-M2M-RI: 12345' -H 'X-M2M-Origin: S' \
     http://localhost:7579/Mobius
# {"m2m:cb":{"rn":"Mobius","csi":"/Mobius2", ...}}
```

종료:

```bash
docker compose --profile app down        # 컨테이너 종료 (데이터 유지)
docker compose --profile app down -v     # 데이터(볼륨)까지 삭제
```

## Mobius 설정

Mobius 3.x 는 최초 기동 시 대화형 터미널에서 설정 값을 입력받아 `conf.json` 을 만듭니다.
컨테이너에서는 `init-conf.js` 가 Mobius 의 설정 저장소(`tools/conf_store.js`)를 이용해 아래 환경 변수로 `conf.json` 을 생성합니다.

| 환경 변수 (.env) | 기본값 | 설명 |
|------------------|--------|------|
| `MOBIUS_REF` | `3.2.0` | 내려받을 Mobius 태그 또는 브랜치 |
| `MOBIUS_CSE_BASE` | `Mobius` | CSEBase 이름 (리소스 경로의 첫 마디) |
| `MOBIUS_CSE_ID` | `/Mobius2` | CSE-ID (MQTT 알림 토픽에 사용) |
| `MOBIUS_SP_ID` | `//keti.re.kr` | SP-ID |
| `MOBIUS_SUPERUSER` | (필수) | 수퍼유저 Origin. 모든 접근 제어를 통과하므로 반드시 변경 |
| `MOBIUS_HTTP_PORT` | `7579` | 호스트에 노출할 HTTP 포트 |

- 저장소는 SQLite 를 사용하며 `mobius-data` 볼륨(`/data/mobius.db`)에 보관됩니다.
- 구독 알림은 `mosquitto` 브로커의 `/oneM2M/req/{CSE-ID}/{nu 경로}/json` 토픽으로 발행됩니다.

## Service Manager / Service Zone Sensor 연결

### Service Manager

`local` 프로파일(`servicemanager/src/main/resources/application-local.properties`)이 위 환경의 접속 정보를 담고 있습니다.

```bash
cd servicemanager
export POSTGRES_PASSWORD=<.env 의 POSTGRES_PASSWORD>
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

`DATAHUB_URL`(=`url.iotdatahub.http`) 을 비워 두면 Data Hub 연동(Dataset/DataFlow 생성)을 건너뛰고 Mobius 만으로 동작합니다.

기동 후 Mobius 연동 상태를 확인합니다.

```bash
curl http://localhost:9090/iotplatform/status
# {"status":"UP","http":{"reachable":true,...},"cse":{"name":"Mobius","cseId":"/Mobius2",...},"mqtt":{"reachable":true,...}}
```

### Service Zone Sensor

`config.ini` 의 각 항목은 같은 이름의 환경 변수로 덮어쓸 수 있습니다.

```bash
cd serviceZoneSensor/app
export SERVICE_ID=<서비스_ID> SENSOR_TYPE=<센서_타입>
export KAFKA_HOST=localhost KAFKA_PORT=9092
export IOTTPLATFORM_URL_HOST=localhost IOTPLATFORM_HTTP_PORT=7579
export IOTPLATFORM_MQTT_HOST=localhost IOTPLATFORM_MQTT_PORT=1883
export DATAHUB_URL_HOST_INGEST_ENDPOINT=      # 비워 두면 Data Hub 적재 생략
python3 main.py
```
