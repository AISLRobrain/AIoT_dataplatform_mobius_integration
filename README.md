# AIoT 데이터 플랫폼 - Mobius 연동 버전 (AIoT Data Platform with Mobius)

KETI Mobius(oneM2M) 오픈소스와 함께 바로 실행하고 운영할 수 있는 AI 학습 데이터 수집·관리 플랫폼

> 이 저장소는 IoTOcean 오픈소스에 등록된 [AIoT Data Platform](https://developers.iotocean.org/opensource/aiot-data-platform)의 **Mobius 연동 버전**입니다.
> 기존 공개 버전의 학습 데이터 수집 파이프라인에 Mobius 연동 실행 환경과 통합 운영 기능을 더했습니다.

![Mobius 연동 버전 구조도](./docs/images/mobius_integration_architecture.png)

## 목차
- [소개](#소개)
- [기존 공개 버전 대비 달라진 점](#기존-공개-버전-대비-달라진-점)
- [빠른 시작](#빠른-시작)
- [시스템 구성](#시스템-구성)
- [Mobius 연동 기능](#mobius-연동-기능)
- [API 문서](#api-문서)
- [주요 기능](#주요-기능)
- [주요 모듈](#주요-모듈)
- [기술 스택](#기술-스택)
- [사전 요구사항](#사전-요구사항)
- [설치 및 설정](#설치-및-설정)
- [실행 방법](#실행-방법)
- [개발 가이드](#개발-가이드)
- [트러블슈팅](#트러블슈팅)
- [버전](#버전)
- [라이선스](#라이선스)
- [참고 자료](#참고-자료)

---

## 소개

AIoT 데이터 플랫폼은 AI 모델 학습에 쓸 센서 데이터를 oneM2M 표준 IoT 플랫폼에 모으고 관리합니다.
**Mobius 연동 버전**은 KETI 의 오픈소스 [Mobius](https://github.com/IoTKETI/Mobius)를 플랫폼과 함께 실행하고 운영하는 데 필요한 기능을 더한 버전입니다.

### 주요 특징
- oneM2M 표준 리소스(AE·Container·Subscription) 기반 학습·평가 데이터 수집
- Kafka 기반 모듈 간 비동기 메시징과 센서 컨트롤러 연계
- KETI Mobius, MQTT 브로커, Kafka, PostgreSQL, Redis 를 Docker Compose 로 일괄 실행
- Data Hub 없이 Mobius 만으로 동작하는 로컬 연동 프로파일
- Mobius·MQTT 브로커 연동 상태 점검 API
- 리소스 탐색(Discovery) 기반 센서별 학습·평가 데이터 수집 현황 조회 API
- 서비스 해제 시 Mobius 리소스 회수, 중복 등록 방지, 기존 리소스 재사용
- 물리 센서 없이 전 구간을 검증하는 가상 센서 시뮬레이터와 통합 운영 시나리오

---

## 기존 공개 버전 대비 달라진 점

기존 공개 버전([AIoT Data Platform](https://developers.iotocean.org/opensource/aiot-data-platform))은 미리 구축된 Mobius 서버에 센서 데이터를 저장하는 수집 파이프라인을 제공합니다.
Mobius 연동 버전은 같은 파이프라인을 Mobius 오픈소스와 함께 바로 실행하고 운영할 수 있도록 다음을 더했습니다.

| 구분 | 기존 공개 버전 | Mobius 연동 버전 |
|------|------|------|
| 실행 환경 | 외부에 미리 구축된 Mobius·Data Hub 서버 주소에 의존 | KETI Mobius 오픈소스를 포함한 전체 환경을 Docker Compose 로 일괄 실행, Data Hub 없이도 동작 |
| 연동 상태 확인 | 요청 실패 후 로그로 확인 | `GET /iotplatform/status` 로 Mobius·MQTT 브로커 상태(UP/DEGRADED/DOWN) 점검 |
| 수집 현황 확인 | Mobius 리소스를 직접 조회 | `GET /iotplatform/resources/{serviceId}` 로 센서별 학습·평가 데이터 건수와 센서 상태 조회 |
| 서비스 해제 | 미지원 (Mobius 리소스가 남음) | `DELETE /setup/{serviceId}` 로 Mobius 리소스와 메타데이터 회수 |
| 중복·재등록 | 같은 이름의 리소스가 있으면 등록 실패 | 중복 서비스 ID 차단(409), 이미 있는 리소스를 재사용하여 중단된 등록 복구 |
| 다중 센서 수집 | 마지막 센서의 상태 알림만 대기 | 상태 알림을 먼저 구독한 뒤 명령을 전송하고 모든 센서의 `ready` 를 확인, 대기 한도 설정 |
| 연동 검증 | 물리 센서와 서비스 존 필요 | 가상 센서 시뮬레이터와 7단계 통합 운영 시나리오로 물리 센서 없이 전 구간 검증 |

---

## 빠른 시작

Docker 와 Docker Compose v2 만 있으면 Mobius 를 포함한 전체 환경을 실행할 수 있습니다.

```bash
git clone https://github.com/AISLRobrain/AIoT_dataplatform_mobius_integration.git
cd AIoT_dataplatform_mobius_integration/deploy
cp .env.example .env                         # MOBIUS_SUPERUSER, POSTGRES_PASSWORD 값 변경
docker compose --profile app up -d --build   # Mobius + MQTT + Kafka + PostgreSQL + Redis + Service Manager

curl http://localhost:9090/iotplatform/status   # Mobius 연동 상태 확인 ("status": "UP")

python3 scenario/run_scenario.py             # 서비스 등록 → 데이터 수집 → 현황 확인 → 리소스 회수 일괄 검증
```

실행 환경의 구성과 설정은 [deploy/README.md](./deploy/README.md)를 참고하세요.

---

## 시스템 구성

| 구성 요소 | 구현 | 역할 |
|------|------|------|
| Service Manager | Java 17 · Spring Boot | 서비스 등록·프로비저닝, Mobius 리소스 관리, 모듈 간 메시지 전달 |
| Service Zone Sensor | Python 3.11 | 센서 컨트롤러. 센서별 수집 명령 전송, 센서 상태 알림(MQTT) 수신 |
| KETI Mobius | oneM2M IN-CSE (오픈소스) | 센서 데이터·수집 명령·센서 상태 리소스 저장 |
| MQTT Broker | Eclipse Mosquitto | Mobius 구독(Subscription) 알림 전달 |
| Apache Kafka | KRaft 단일 노드 | Service Manager 와 엔진(센서 컨트롤러 등) 사이의 비동기 메시징 |
| PostgreSQL · Redis | - | 서비스 메타데이터, 캐시 |
| 가상 센서 시뮬레이터 | Python 3.11 | 물리 센서를 대신하는 oneM2M 가상 센서 (연동 검증용) |

### oneM2M 리소스 구조

서비스를 등록하면 Mobius 에 다음 리소스가 만들어지고, 센서 데이터는 이 구조에 저장됩니다.

```
Mobius (CSEBase)
└── {serviceId}                   AE            서비스
    └── {sensorId}                Container     센서
        ├── train/{parameterId}   Container     학습 데이터 (ContentInstance)
        ├── test/{parameterId}    Container     평가 데이터 (ContentInstance)
        ├── target                Container     수집 명령 + Subscription (MQTT 알림)
        └── state                 Container     센서 상태 + Subscription (MQTT 알림)
```

---

## Mobius 연동 기능

| 기능 | 제공 방식 | 설명 |
|------|------|------|
| 통합 실행 환경 | `deploy/docker-compose.yml` | KETI Mobius 오픈소스, MQTT 브로커, Kafka, PostgreSQL, Redis, Service Manager 일괄 실행 |
| 연동 상태 점검 | `GET /iotplatform/status` | CSEBase 조회, 지원 리소스 타입, MQTT 브로커 접속 여부 점검 |
| 수집 현황 조회 | `GET /iotplatform/resources/{serviceId}` | 리소스 탐색 기반 센서별 학습·평가 데이터 건수 및 센서 상태 조회 |
| 리소스 수명주기 관리 | `POST /setup`, `DELETE /setup/{serviceId}` | 중복 등록 방지, 기존 리소스 재사용, 서비스 해제 시 리소스 회수 |
| 가상 센서 시뮬레이터 | `serviceZoneSensor/app/simulator/virtual_sensor.py` | 물리 센서 없이 수집 명령 수신, 데이터 저장, 상태 알림 수행 |
| 통합 운영 시나리오 | `deploy/scenario/run_scenario.py` | 서비스 등록부터 데이터 수집, 현황 확인, 리소스 회수까지 일괄 검증 |

### 가상 센서 시뮬레이터

실제 센서와 같은 방식으로 Mobius 리소스를 통해 동작합니다.

1. 센서별 Target Container 의 Subscription 알림(MQTT)으로 수집 명령 수신
2. 명령에 담긴 센서 파라미터로 가상 센싱 데이터를 생성하여 Train/Test Container 에 저장
3. State Container 에 상태(`sensing` → `ready`) 기록 → Service Zone Sensor 가 수집 완료를 인지

### 통합 운영 시나리오

서비스 등록부터 리소스 회수까지 7단계를 한 번에 실행하여 Mobius 연동 전 구간을 검증합니다.

![통합 운영 시나리오 흐름](./docs/images/integration_scenario_flow.png)

```bash
cd deploy
docker compose --profile app up -d --build   # 인프라 + Service Manager
python3 scenario/run_scenario.py             # 7단계 시나리오 실행 (성공 시 종료 코드 0)
```

자세한 사용법과 옵션은 [deploy/README.md](./deploy/README.md#통합-운영-시나리오)를 참고하세요.

---

## API 문서

Service Manager는 Swagger UI를 통해 API 문서를 제공합니다.

### Swagger UI 접속

```
http://localhost:9090/api-docs
```

### 주요 API 엔드포인트

#### 1. 서비스 등록 및 프로비저닝

**POST** `/setup`

서비스를 등록하고 필요한 데이터 리소스를 자동으로 생성합니다.

**Request Body**:
```json
{
  "serviceId": "parking_service_01",
  "sensorType": "ParkingSpot",
  "sensorParam": [
    {
      "sensor_01": {
        "param1": {
          "min": 0,
          "max": 100
        }
      }
    }
  ],
  "optimizationParam": {},
  "hyperParam": {},
  "filterParam": {},
  "sensingStopCondition": {
    "type": "count",
    "value": 1000
  },
  "sensorTargets": []
}
```

**Response**: 200 OK

| HTTP 응답 | 의미 |
|-----------|------|
| 200 | 등록 요청 접수 |
| 400 | 서비스 ID 형식 오류 (영문, 숫자, `.`, `_`, `~`, `-` 만 사용 가능) |
| 409 | 이미 등록된 서비스 ID |

생성되는 리소스:
- IoT Platform에 AE, Container, Subscription 리소스 생성
- Data Hub에 Dataset 및 DataFlow 생성
- PostgreSQL에 서비스 메타데이터 저장

IoT Platform에 같은 이름의 리소스가 이미 있으면(409 Conflict) 해당 리소스를 재사용하고 나머지 리소스만 생성합니다.
따라서 프로비저닝이 중간에 중단되었거나 서비스 메타데이터만 유실된 경우에도 같은 요청으로 다시 등록할 수 있습니다.

#### 2. 엔진 실행

**POST** `/run/{serviceType}`

특정 엔진(센서, ML, 최적화)을 실행합니다.

**Path Parameters**:
- `serviceType`: 실행할 엔진 타입 (예: `sensor-controller`, `ml-engine`, `optimization-engine`)

**Request Body**:
```json
{
  "serviceId": "parking_service_01"
}
```

**Response**: 200 OK

#### 3. 최적화 파라미터 업데이트

**POST** `/update/parameters`

서비스의 최적화 파라미터를 업데이트합니다.

**Request Body**:
```json
{
  "serviceId": "parking_service_01",
  "sensorParam": {
    "sensor_01": {
      "frequency": 10
    }
  },
  "filterParam": {},
  "hyperParam": {}
}
```

**Response**: 200 OK

#### 4. IoT 플랫폼 연동 상태 점검

**GET** `/iotplatform/status`

IoT 플랫폼(Mobius)과의 연동 상태를 점검합니다.

- CSEBase 리소스 조회로 oneM2M HTTP 요청 가능 여부와 응답 시간을 확인합니다.
- CSE가 지원하는 리소스 타입(`srt`)에 본 플랫폼이 사용하는 AE, Container, ContentInstance, Subscription이 포함되는지 확인합니다.
- 구독(Subscription) 알림 전달에 사용하는 MQTT 브로커의 접속 가능 여부를 확인합니다.

| `status` | HTTP 응답 | 의미 |
|----------|-----------|------|
| `UP` | 200 | Mobius, MQTT 브로커 모두 정상 |
| `DEGRADED` | 200 | 리소스 요청은 가능하지만 MQTT 브로커 접속 불가 또는 필수 리소스 타입 미지원 |
| `DOWN` | 503 | CSEBase 조회 실패 (IoT 플랫폼 사용 불가) |

**Response** (예시):
```json
{
  "status": "UP",
  "checkedAt": "2026-12-14T16:37:31.88811",
  "http": {
    "url": "http://localhost:7579/Mobius",
    "reachable": true,
    "statusCode": 200,
    "responseStatusCode": "2000",
    "responseTimeMs": 13,
    "message": null
  },
  "cse": {
    "name": "Mobius",
    "cseId": "/Mobius2",
    "resourceId": "5-2026121407235281500001000",
    "supportedReleaseVersions": ["1", "2", "2a"],
    "supportedResourceTypes": [1, 2, 3, 4, 5, 9, 10, 13, 14, 16, 23, 24, 27, 28],
    "unsupportedRequiredResourceTypes": [],
    "pointOfAccess": ["http://172.21.0.6:7579"]
  },
  "mqtt": {
    "host": "localhost",
    "port": 1883,
    "reachable": true,
    "responseTimeMs": 1,
    "message": null
  }
}
```

Service Zone Sensor도 기동 시 같은 항목(CSEBase 조회, MQTT 브로커 접속)을 점검하여 결과를 로그로 남깁니다.

```
INFO - IoT Platform status: {'http': True, 'mqtt': True, 'cse': {'rn': 'Mobius', 'csi': '/Mobius2', 'srv': ['1', '2', '2a']}, 'unsupported_resource_types': []}
```

#### 5. 서비스 리소스 및 학습 데이터 수집 현황 조회

**GET** `/iotplatform/resources/{serviceId}`

IoT 플랫폼(Mobius)에서 서비스(AE) 하위 리소스를 탐색하여 센서별 학습 데이터 수집 현황을 조회합니다.

- 서비스 하위의 Container, Subscription을 리소스 탐색(`rcn=4`, 리소스 타입 필터)으로 조회하여 센서별 트리로 구성합니다.
  탐색 결과가 한 번에 내려오지 않으면 다음 오프셋부터 이어서 조회합니다 (`iotplatform.discovery.limit`).
- `train`/`test`: 파라미터 조합(최적화 반복)별 데이터 건수(`cni`), 저장 크기(`cbs`), 최대 저장 크기(`mbs`)
- `target`/`state`: 누적 메시지 건수, 가장 최근 제어 명령·센서 상태, 알림 전달 주소(`nu`)

**Path Parameters**:
- `serviceId`: 서비스 ID (AE 리소스 이름)

**Response** (예시):
```json
{
  "serviceId": "parking_service_01",
  "path": "/Mobius/parking_service_01",
  "aeId": "S202612140730574760001k000",
  "createdAt": "2026-12-14T07:30:57Z",
  "checkedAt": "2026-12-14T16:43:42.512",
  "summary": {
    "sensorCount": 1,
    "trainDataCount": 3,
    "testDataCount": 1,
    "dataBytes": 48
  },
  "sensors": [
    {
      "sensorId": "sensor_01",
      "path": "/Mobius/parking_service_01/sensor_01",
      "train": {
        "path": "/Mobius/parking_service_01/sensor_01/train",
        "dataCount": 3,
        "dataBytes": 39,
        "parameterSets": [
          {
            "parameterId": "986fc495",
            "path": "/Mobius/parking_service_01/sensor_01/train/986fc495",
            "dataCount": 3,
            "dataBytes": 39,
            "maxBytes": 16384,
            "createdAt": "2026-12-14T07:32:26Z"
          }
        ]
      },
      "test": { "path": "...", "dataCount": 1, "dataBytes": 9, "parameterSets": [ ... ] },
      "target": {
        "path": "/Mobius/parking_service_01/sensor_01/target",
        "messageCount": 1,
        "latestValue": { "trainDataPath": "...", "testDataPath": "...", "sensorParam": { "frequency": 10 } },
        "latestAt": "2026-12-14T07:33:42Z",
        "subscriptions": [
          {
            "name": "parking_service_01sensor_01",
            "path": "/Mobius/parking_service_01/sensor_01/target/parking_service_01sensor_01",
            "notificationUri": ["mqtt://localhost/parking_service_01sensor_01?ct=json"]
          }
        ]
      },
      "state": {
        "path": "/Mobius/parking_service_01/sensor_01/state",
        "messageCount": 1,
        "latestValue": "ready",
        "latestAt": "2026-12-14T07:42:26Z",
        "subscriptions": [ ... ]
      }
    }
  ]
}
```

| HTTP 응답 | 의미 |
|-----------|------|
| 200 | 조회 성공 |
| 400 | 서비스 ID 형식 오류 |
| 404 | IoT 플랫폼에 해당 서비스 리소스(AE)가 없음 |
| 502 | IoT 플랫폼 요청 실패 |

#### 6. 서비스 해제 및 리소스 회수

**DELETE** `/setup/{serviceId}`

서비스 등록 시 생성한 리소스를 회수합니다.

1. IoT 플랫폼(Mobius)에서 서비스 AE를 삭제합니다. 하위 리소스(Container, ContentInstance, Subscription)가 함께 삭제됩니다.
   AE 삭제 권한은 AE 자신에게 있으므로, AE 조회로 얻은 AE-ID(`aei`)를 `X-M2M-Origin`으로 사용합니다.
2. Service Manager의 서비스 메타데이터와 최적화 이력을 삭제합니다.

IoT 플랫폼 리소스 회수에 실패하면 메타데이터를 삭제하지 않으므로 같은 요청으로 다시 시도할 수 있습니다.

**Path Parameters**:
- `serviceId`: 서비스 ID

**Response**:
```json
{
  "serviceId": "parking_service_01",
  "ioTPlatformResourceDeleted": true,
  "metadataDeleted": true,
  "releasedSensorCount": 2,
  "releasedTrainDataCount": 16,
  "releasedTestDataCount": 4
}
```

| HTTP 응답 | 의미 |
|-----------|------|
| 200 | 회수 완료 (IoT 플랫폼 리소스 또는 메타데이터 중 하나 이상 삭제) |
| 400 | 서비스 ID 형식 오류 |
| 404 | IoT 플랫폼 리소스와 메타데이터가 모두 없음 |
| 502 | IoT 플랫폼 요청 실패 (메타데이터 유지) |

---

## 주요 기능

### 1. 서비스 프로비저닝

서비스 등록 시 다음 작업이 자동으로 수행됩니다:

1. **IoT Platform 리소스 생성**
   - Application Entity (AE): 서비스의 루트 리소스
   - Container (CNT): 센서별 데이터 컨테이너
     - Train Data Container
     - Test Data Container
     - Target Container (센서 제어용)
     - State Container (센서 상태용)
   - Subscription (SUB): 센서 상태 변경 알림

2. **Data Hub 리소스 생성**
   - Dataset: 학습 데이터셋 메타데이터
   - DataFlow: 데이터 저장 플로우 설정

3. **데이터베이스 저장**
   - 서비스 메타데이터
   - 센서 파라미터 범위
   - 최적화 설정

서비스가 더 이상 필요하지 않으면 `DELETE /setup/{serviceId}`로 IoT Platform 리소스와 메타데이터를 회수합니다.

### 2. 센서 데이터 수집

데이터 수집 프로세스:

1. Service Manager가 Kafka 메시지를 통해 센서 수집 명령 전송
2. Service Zone Sensor가 메시지 수신
3. 각 센서에 대해:
   - State Subscription의 알림 토픽을 먼저 구독 (MQTT)
   - Target Container에 수집 파라미터 전송 (HTTP)
   - 모든 센서가 `ready` 상태를 알릴 때까지 대기 (`SENSOR_READY_TIMEOUT`으로 대기 한도 설정)
4. 수집된 데이터를 Data Hub로 전송
   - Train Data와 Test Data 분리 저장
   - NGSI-LD 포맷으로 변환
5. 완료 메시지를 Kafka를 통해 Service Manager로 전송

### 3. 데이터 리소스 관리

학습 데이터는 다음과 같이 구조화되어 관리됩니다:

```
IoT Platform (Mobius)
└── ServiceID (AE)
    └── SensorID (CNT)
        ├── train (CNT)
        │   └── {paramId} (CNT)
        │       └── data (CIN)
        ├── test (CNT)
        │   └── {paramId} (CNT)
        │       └── data (CIN)
        ├── target (CNT)
        │   └── {serviceId}{sensorId} (SUB)
        └── state (CNT)
            └── {serviceId}{sensorId}_state (SUB)

Data Hub
├── {serviceId}{sensorId}_train_{paramId} (Dataset)
├── {serviceId}{sensorId}_test_{paramId} (Dataset)
├── {serviceId}{sensorId}_train_filter_{paramId} (Dataset)
└── {serviceId}{sensorId}_test_filter_{paramId} (Dataset)
```

### 4. 비동기 메시징 (Kafka)

모듈 간 통신은 Kafka를 통해 비동기로 처리됩니다:

**Topics**:
- `notification.request.controller.sensor`: 센서 제어 요청
- `notification.response.controller.sensor`: 센서 응답

**메시지 포맷**:
```json
{
  "eventId": "uuid",
  "eventTransId": "transaction-id",
  "fromSystemName": "EAI",
  "toSystemName": "sensor-controller",
  "contentType": "application/json",
  "messageType": "request",
  "content": {
    "serviceId": "parking_service_01",
    "sensorParam": {},
    "dataResourceInformation": {},
    "sensingStopCondition": {}
  }
}
```

### 5. 최적화 반복 (Optimization Iteration)

AI 모델 최적화를 위한 반복 실행 지원:

1. 초기 서비스 등록 (`optIter = 0`)
2. 센서 데이터 수집 및 ML 학습 실행
3. 최적화 엔진이 새로운 파라미터 제안
4. 파라미터 업데이트 (`optIter++`)
5. 새로운 데이터셋 생성 및 재학습
6. 2-5 반복

---

## 주요 모듈

### 1. Service Manager

**역할**: 전체 데이터 플랫폼의 중앙 관리 및 오케스트레이션

**주요 기능**:
- 서비스 등록 및 프로비저닝
- 데이터 리소스 자동 생성 (IoT Platform 및 Data Hub)
- 센서 파라미터 관리 및 최적화
- 학습 데이터셋 생성 및 관리
- 엔진(센서, ML, 최적화) 실행 제어
- Kafka를 통한 비동기 메시지 브로커링

**기술 스택**:
- Java 17
- Spring Boot 3.1.1
- Spring Data JPA
- Spring WebFlux (비동기 처리)
- PostgreSQL (메타데이터 저장)
- Apache Kafka (메시지 큐)
- Redis (캐싱)
- Swagger/OpenAPI (API 문서화)

**디렉토리 구조**:
```
servicemanager/
├── src/main/java/aisl/ksensor/servicemanager/
│   ├── ServicemanagerApplication.java      # 애플리케이션 진입점
│   ├── config/                             # 설정 (Swagger 등)
│   ├── servicemgmt/                        # 서비스 관리
│   │   ├── controller/                     # REST API 컨트롤러
│   │   ├── service/                        # 비즈니스 로직
│   │   ├── data/                           # 데이터 엔티티 및 DTO
│   ├── dataresource/                       # 데이터 리소스 관리
│   │   ├── service/                        # IoT Platform/Data Hub 연동
│   ├── parameterbroker/                    # 파라미터 브로커 (Kafka)
│   ├── component/                          # 컴포넌트 프로비저닝
│   └── common/                             # 공통 모듈
│       ├── transfer/                       # HTTP/Kafka 통신
│       ├── engine/                         # 엔진 관리
│       └── exception/                      # 예외 처리
└── src/main/resources/
    ├── application.properties              # 애플리케이션 설정
    └── logback-spring.xml                  # 로깅 설정
```

### 2. Service Zone Sensor

**역할**: 센서 데이터 수집 및 IoT Platform과의 실시간 통신

**주요 기능**:
- Kafka 메시지 수신 및 센서 제어
- IoT Platform (Mobius) 센서 데이터 수집 명령 전송
- MQTT를 통한 센서 상태 모니터링
- 수집된 데이터를 Data Hub로 전송
- 학습 데이터(Train/Test) 분리 및 저장

**기술 스택**:
- Python 3.x
- kafka-python (Kafka 클라이언트)
- paho-mqtt (MQTT 클라이언트)
- requests (HTTP 통신)
- numpy (데이터 처리)
- multiprocessing (병렬 처리)

**디렉토리 구조**:
```
serviceZoneSensor/
├── app/
│   ├── main.py                             # 애플리케이션 진입점
│   ├── kafka_broker/                       # Kafka 통신 모듈
│   │   └── common_kafka.py                 # Kafka Producer/Consumer
│   ├── api_util/                           # API 유틸리티
│   │   ├── iot_platform_api_util.py        # IoT Platform API
│   │   ├── data_hub_api_util.py            # Data Hub API
│   │   ├── http_request.py                 # HTTP 요청
│   │   ├── mqtt_request.py                 # MQTT 요청
│   │   └── iot_platform_dto/               # IoT Platform DTO
│   ├── multi_process/                      # 멀티프로세스 처리
│   ├── simulator/                          # 가상 센서 시뮬레이터
│   │   └── virtual_sensor.py               # oneM2M 가상 센서 (통합 운영 검증용)
│   └── config/                             # 설정 파일
│       └── config.ini                      # 환경 설정
└── requirements.txt                        # Python 의존성
```

---

## 기술 스택

### Service Manager
| 구분 | 기술 | 버전 | 용도 |
|------|------|------|------|
| 언어 | Java | 17 | 애플리케이션 개발 |
| 프레임워크 | Spring Boot | 3.1.1 | 백엔드 프레임워크 |
| 데이터베이스 | PostgreSQL | - | 메타데이터 저장 |
| 메시징 | Apache Kafka | - | 비동기 메시지 큐 |
| 캐싱 | Redis | - | 데이터 캐싱 |
| 빌드 도구 | Maven | - | 의존성 관리 및 빌드 |
| API 문서 | Swagger/OpenAPI | 2.0.0 | API 문서화 |

### Service Zone Sensor
| 구분 | 기술 | 버전 | 용도 |
|------|------|------|------|
| 언어 | Python | 3.x | 애플리케이션 개발 |
| Kafka | kafka-python | 2.0.2 | Kafka 클라이언트 |
| MQTT | paho-mqtt | 1.6.1 | MQTT 통신 |
| HTTP | requests | 2.31.0 | HTTP 통신 |
| 데이터 처리 | numpy | 1.25.2 | 데이터 처리 |

### 외부 시스템
- **IoT Platform**: Mobius (oneM2M 표준 기반)
- **Data Hub**: NGSI-LD 기반 데이터 저장소
- **Message Broker**: Apache Kafka

---

## 사전 요구사항

### 공통 요구사항
- Docker & Docker Compose (선택사항, [통합 실행 환경](#통합-실행-환경-docker-compose) 사용 시 필요)
- Apache Kafka (203.250.148.120:20517)
- IoT Platform (Mobius) (203.250.148.120:20519)
- Data Hub (203.250.148.119:20517)

### Service Manager 요구사항
- **JDK 17 이상**
  ```bash
  # 설치 확인
  java -version
  # 출력 예시: openjdk version "17.0.x" ...
  ```

- **Maven 3.6 이상**
  ```bash
  # 설치 확인
  mvn -version
  ```

- **PostgreSQL 12 이상**
  - Host: localhost
  - Port: 5431
  - Database: intelligence_sensor_platform
  - Schema: service_manager
  - Username: postgres
  - Password: postgres

- **Redis**
  - Host: localhost
  - Port: 6379

### Service Zone Sensor 요구사항
- **Python 3.8 이상**
  ```bash
  # 설치 확인
  python3 --version
  # 출력 예시: Python 3.8.x
  ```

- **pip** (Python 패키지 관리자)

---

## 설치 및 설정

### 1. 프로젝트 클론

```bash
git clone https://github.com/AISLRobrain/AIoT_dataplatform_mobius_integration.git
cd AIoT_dataplatform_mobius_integration
```

### 2. Service Manager 설정

#### 2.1 의존성 설치

```bash
cd servicemanager
mvn clean install
```

#### 2.2 데이터베이스 설정

PostgreSQL 데이터베이스 생성:

```sql
CREATE DATABASE intelligence_sensor_platform;
\c intelligence_sensor_platform
CREATE SCHEMA service_manager;
```

#### 2.3 설정 파일 수정

`servicemanager/src/main/resources/application.properties` 파일을 환경에 맞게 수정:

```properties
# 서버 포트
server.port=9090

# 데이터베이스 설정
spring.datasource.url=jdbc:postgresql://localhost:5431/intelligence_sensor_platform?currentSchema=service_manager
spring.datasource.username=postgres
spring.datasource.password=postgres

# Kafka 설정
kafka.bootstrap-server=203.250.148.120:20517

# Redis 설정
spring.data.redis.host=localhost
spring.data.redis.port=6379

# IoT Platform URL
url.iotplatform.http=http://203.250.148.120:20519
url.iotplatform.mqtt=mqtt://203.250.148.120
iotplatform.mqtt.port=20516
# 서비스 AE의 poa (쉼표로 구분, 비워 두면 설정하지 않음)
iotplatform.ae.poa=http://203.250.148.120:9727

# Data Hub URL
url.iotdatahub.http=http://203.250.148.119:20517
```

### 3. Service Zone Sensor 설정

#### 3.1 의존성 설치

```bash
cd serviceZoneSensor
pip install -r requirements.txt
```

또는

```bash
pip3 install certifi==2023.7.22
pip3 install charset-normalizer==3.2.0
pip3 install idna==3.4
pip3 install kafka-python==2.0.2
pip3 install numpy==1.25.2
pip3 install paho-mqtt==1.6.1
pip3 install requests==2.31.0
pip3 install urllib3==2.0.4
```

#### 3.2 설정 파일 수정

`serviceZoneSensor/app/config/config.ini` 파일을 환경에 맞게 수정:

```ini
[COMMON]
ENGINE_TYPE = sensor-controller
# 센서 ready 상태 대기 한도(초). 0 이면 제한 없이 대기
SENSOR_READY_TIMEOUT = 0

[KAFKA]
KAFKA_HOST = 203.250.148.120
KAFKA_PORT = 20517
KAFKA_REQUEST_TOPIC = notification.request.controller.sensor
KAFKA_RESPONSE_TOPIC = notification.response.controller.sensor
KAFKA_GROUP_ID = sensor_controller

[API]
IOTTPLATFORM_URL_HOST = 203.250.148.120
IOTPLATFORM_HTTP_PORT = 20519
IOTPLATFORM_MQTT_HOST = 203.250.148.120
IOTPLATFORM_MQTT_PORT = 20516
IOTPLATFORM_URL_HTTP = http://{}:{}/Mobius/
IOTPLATFORM_URL_MQTT = mqtt://{}:{}/{}/ct=json
DATAHUB_URL_HOST_INGEST_ENDPOINT = http://203.250.148.119:20516/entityOperations/upsert
```

#### 3.3 환경 변수 설정

Service Zone Sensor는 다음 환경 변수가 필요합니다:

```bash
export SERVICE_ID=<서비스_ID>
export SENSOR_TYPE=<센서_타입>
```

예시:
```bash
export SERVICE_ID=parking_service_01
export SENSOR_TYPE=ParkingSpot
```

---

## 실행 방법

### 1. 인프라 실행 (사전 준비)

다음 서비스들이 실행 중이어야 합니다:
- PostgreSQL
- Redis
- Apache Kafka
- IoT Platform (Mobius)
- Data Hub

#### 통합 실행 환경 (Docker Compose)

`deploy/` 디렉토리의 Docker Compose 구성으로 IoT Platform(Mobius), MQTT 브로커, Kafka, PostgreSQL, Redis를 한 번에 실행할 수 있습니다.
Mobius는 KETI 오픈소스 저장소([IoTKETI/Mobius](https://github.com/IoTKETI/Mobius))에서 지정한 버전(기본 3.2.0)을 내려받아 빌드합니다.

```bash
cd deploy
cp .env.example .env                        # MOBIUS_SUPERUSER, POSTGRES_PASSWORD 값 변경
docker compose up -d --build                # 인프라 실행
docker compose --profile app up -d --build  # 인프라 + Service Manager 실행
docker compose ps
```

| 서비스 | 포트 | 설명 |
|--------|------|------|
| mobius | 7579 | oneM2M IoT Platform (KETI Mobius) |
| mosquitto | 1883 | Mobius 구독 알림 전달용 MQTT 브로커 |
| kafka | 9092 | 메시지 브로커 |
| postgres | 5431 | Service Manager 메타데이터 |
| redis | 6379 | 캐시 |
| servicemanager | 9090 | Service Manager (`app` 프로파일) |

이 환경에 연결할 때 Service Manager는 `local` 프로파일을 사용하고, Service Zone Sensor는 환경 변수로 `config.ini` 값을 덮어씁니다.
Data Hub 주소를 비워 두면 Data Hub 연동을 건너뛰고 Mobius만으로 동작합니다. 자세한 내용은 [deploy/README.md](./deploy/README.md)를 참고하세요.

```bash
# Service Manager (local 프로파일)
cd servicemanager
export POSTGRES_PASSWORD=<.env 의 POSTGRES_PASSWORD>
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

### 2. Service Manager 실행

#### 방법 1: Maven을 이용한 실행

```bash
cd servicemanager
mvn spring-boot:run
```

#### 방법 2: JAR 파일 빌드 후 실행

```bash
cd servicemanager
mvn clean package
java -jar target/servicemanager-0.0.1-SNAPSHOT.jar
```

실행 확인:
```bash
# Swagger UI 접속
http://localhost:9090/api-docs
```

### 3. Service Zone Sensor 실행

```bash
cd serviceZoneSensor/app
export SERVICE_ID=<서비스_ID>
export SENSOR_TYPE=<센서_타입>
python3 main.py
```

실행 로그 예시:
```
2024-11-20 10:00:00,000 - parking_service_01's sensor-controllerLogger - INFO - Service ID: parking_service_01
2024-11-20 10:00:01,000 - parking_service_01's sensor-controllerLogger - INFO - Kafka consumer connected
```

---

## 개발 가이드

### Service Manager 개발

#### 새로운 엔티티 추가

1. `src/main/java/aisl/ksensor/servicemanager/servicemgmt/data/entity/` 에 엔티티 클래스 추가
2. Repository 인터페이스 생성
3. DAO 구현
4. Service 레이어에 비즈니스 로직 추가
5. Controller에 API 엔드포인트 추가

#### 로깅

```java
@Slf4j
public class YourClass {
    public void yourMethod() {
        log.info("Info message");
        log.error("Error message", exception);
    }
}
```

### Service Zone Sensor 개발

#### 새로운 API 유틸리티 추가

`serviceZoneSensor/app/api_util/` 디렉토리에 새 모듈 추가:

```python
import requests

def your_api_function(url, data):
    response = requests.post(url, json=data)
    return response.json()
```

#### 로깅

```python
import logging

logger = logging.getLogger(__name__)
logger.info("Info message")
logger.error(f"Error message: {error}")
```

---

## 트러블슈팅

### Service Manager

#### 1. 데이터베이스 연결 실패

**증상**: `Connection refused` 또는 `Connection timeout`

**해결**:
```bash
# PostgreSQL 실행 확인
sudo systemctl status postgresql

# 포트 확인
netstat -an | grep 5431
```

#### 2. Kafka 연결 실패

**증상**: `Failed to connect to Kafka broker`

**해결**:
```bash
# Kafka 서버 확인
telnet 203.250.148.120 20517

# application.properties 설정 확인
kafka.bootstrap-server=203.250.148.120:20517
```

### Service Zone Sensor

#### 1. 환경 변수 미설정

**증상**: `KeyError: 'SERVICE_ID'`

**해결**:
```bash
export SERVICE_ID=your_service_id
export SENSOR_TYPE=your_sensor_type
python3 main.py
```

#### 2. MQTT 연결 실패

**증상**: `MQTT connection failed`

**해결**:
- `config.ini`의 MQTT 설정(`IOTPLATFORM_MQTT_HOST`, `IOTPLATFORM_MQTT_PORT`) 확인
- IoT Platform의 MQTT 브로커가 실행 중인지 확인
- `GET /iotplatform/status` 응답의 `mqtt.reachable` 값 확인

---

## 버전

현재 버전은 **v1.0** 입니다.

| 버전 | 주요 내용 |
|------|------|
| v0.1 | KETI Mobius 통합 실행 환경(Docker Compose)과 Mobius 연동 상태 점검 API |
| v0.4 | Mobius 리소스 탐색(Discovery) 기반 센서별 학습·평가 데이터 수집 현황 조회 API |
| v0.71 | 서비스 해제 시 Mobius 리소스 회수, 중복 등록 방지, 기존 리소스 재사용 |
| v1.0 | 가상 센서 시뮬레이터, 통합 운영 시나리오, 다중 센서 상태 알림 수신 안정화, 연동 구조도 |

---

## 라이선스

본 프로젝트는 [LICENSE](LICENSE) 파일을 참조하세요.

---

## 참고 자료

- [oneM2M 표준](http://www.onem2m.org/)
- [Mobius IoT Platform](https://github.com/IoTKETI/Mobius)
- [NGSI-LD](https://www.etsi.org/deliver/etsi_gs/CIM/001_099/009/01.04.01_60/gs_cim009v010401p.pdf)
- [Spring Boot Documentation](https://spring.io/projects/spring-boot)
- [Apache Kafka Documentation](https://kafka.apache.org/documentation/)
- [IoTOcean 오픈소스 - AIoT Data Platform](https://developers.iotocean.org/opensource/aiot-data-platform)
