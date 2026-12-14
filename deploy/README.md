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
| `sensor-controller` | `serviceZoneSensor/dockerfile` 에서 빌드 | - | Service Zone Sensor (`scenario` 프로파일) |
| `virtual-sensor` | 위와 같은 이미지 | - | oneM2M 가상 센서 시뮬레이터 (`scenario` 프로파일) |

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
├── postgres/init/               # service_manager 스키마 생성
└── scenario/
    └── run_scenario.py          # Mobius 연동 통합 운영 시나리오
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

## 통합 운영 시나리오

물리 센서 없이 서비스 등록부터 데이터 수집, 수집 현황 확인, 리소스 회수까지의 전 구간을 한 번에 검증합니다.
센서 역할은 가상 센서 시뮬레이터(`serviceZoneSensor/app/simulator/virtual_sensor.py`)가 대신합니다.

```
Service Manager ──(Kafka)──▶ 센서 컨트롤러 ──(HTTP: target 에 수집 명령)──▶ Mobius ──(MQTT 알림)──▶ 가상 센서
                                   ▲                                          │                          │
                                   └──────────(MQTT 알림: state = ready)──────┴◀──(HTTP: train/test 데이터, state)──┘
```

```bash
# 1) 인프라 + Service Manager 실행
cd deploy
docker compose --profile app up -d --build

# 2) 시나리오 실행 (Python 3 표준 라이브러리만 사용)
python3 scenario/run_scenario.py
```

```
서비스 ID: scenario_1214165533, 센서: Sensor1, Sensor2, Service Manager: http://localhost:9090
[1/7] IoT 플랫폼 연동 상태 점검 ... OK (UP, CSE Mobius(/Mobius2), 응답 62 ms)
[2/7] 서비스 등록 및 프로비저닝 ... OK (AE /Mobius/scenario_1214165533, 센서 2개, 구독 4개)
[3/7] 센서 파라미터 등록 ... OK (파라미터 ID 6ed92639)
[4/7] 센서 컨트롤러·가상 센서 기동 ... OK (가상 센서 2개 대기 중)
[5/7] 데이터 수집 실행 ... OK (수집 명령 전송)
[6/7] 수집 현황 확인 ... OK (학습 16건, 평가 4건, 2384 bytes, 센서 상태 ready)
[7/7] 서비스 해제 및 리소스 회수 ... OK (센서 2개, 학습 16건, 평가 4건 회수)

결과: 성공 (26.0초)
```

| 단계 | 요청 | 확인 내용 |
|------|------|-----------|
| 1 | `GET /iotplatform/status` | Mobius, MQTT 브로커 상태가 `UP` |
| 2 | `POST /setup` | Mobius 에 AE, 센서별 Container·Subscription 생성 |
| 3 | `POST /update/parameters` | 파라미터 조합별 train/test Container 생성 |
| 4 | `docker compose --profile scenario up` | 센서 컨트롤러 기동, 가상 센서가 수집 명령 알림 구독 |
| 5 | `POST /run/sensor-controller` | Kafka 로 수집 실행 메시지 전달 |
| 6 | `GET /iotplatform/resources/{serviceId}` | 학습·평가 데이터 건수, 센서 상태 `ready`, 센서 컨트롤러 완료 응답 |
| 7 | `DELETE /setup/{serviceId}` | Mobius 리소스와 메타데이터 회수 |

주요 옵션:

| 옵션 | 기본값 | 설명 |
|------|--------|------|
| `--service-manager` | `http://localhost:9090` | Service Manager 주소 |
| `--service-id` | `scenario_<시각>` | 시나리오에 사용할 서비스 ID |
| `--sensors` | `Sensor1,Sensor2` | 센서 ID 목록 |
| `--train-count` / `--test-count` | `8` / `2` | 센서별 학습/평가 데이터 건수 |
| `--timeout` | `120` | 데이터 수집 완료 대기 한도(초) |
| `--keep` | - | 검증 후 서비스와 컨테이너를 남겨 둠 (리소스 직접 확인용) |
| `--no-build` | - | 센서 컨트롤러 이미지를 다시 빌드하지 않음 |

실패하면 해당 단계와 원인, 센서 컨트롤러·가상 센서의 최근 로그를 출력하고 종료 코드 1 을 반환합니다.

> 운영 환경에서는 Service Manager 가 서비스 존(Service Zone)에 센서 컨트롤러 컨테이너를 배포합니다.
> 이 시나리오는 서비스 존 없이 검증할 수 있도록 센서 컨트롤러를 Docker Compose 로 직접 실행합니다.
> 최적화·ML·필터 매니저는 이 저장소에 포함되지 않으므로, 서비스 등록 시 해당 매니저로의 전파 요청은 실패 로그만 남고 Mobius 연동 검증에는 영향을 주지 않습니다.

### 가상 센서 단독 실행

이미 등록된 서비스에 가상 센서만 붙일 수도 있습니다.

```bash
cd serviceZoneSensor/app
export SERVICE_ID=<서비스_ID>
export IOTTPLATFORM_URL_HOST=localhost IOTPLATFORM_HTTP_PORT=7579
export IOTPLATFORM_MQTT_HOST=localhost IOTPLATFORM_MQTT_PORT=1883
python3 -m simulator.virtual_sensor
```

| 환경 변수 (`config.ini` 의 `[SIMULATOR]`) | 기본값 | 설명 |
|-------------------------------------------|--------|------|
| `SIM_SENSOR_IDS` | (자동 탐색) | 대상 센서 ID. 비워 두면 서비스(AE) 하위의 센서를 모두 사용 |
| `SIM_TRAIN_COUNT` / `SIM_TEST_COUNT` | `8` / `2` | 수집 명령 1건당 생성할 학습/평가 데이터 건수 |
| `SIM_SAMPLE_SIZE` | `16` | 데이터 1건의 값 개수 |
| `SIM_INTERVAL` | `0.1` | 데이터 저장 간격(초) |
| `SIM_SEED` | (없음) | 난수 시드 |

데이터 컨테이너의 최대 저장 크기(`mbs`)는 16,384 bytes 이므로, 건수와 값 개수를 늘릴 때는 저장 크기가 이 한도를 넘지 않도록 합니다.
