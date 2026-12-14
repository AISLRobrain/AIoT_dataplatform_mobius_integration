#!/usr/bin/env python3
"""Mobius 연동 통합 운영 시나리오

물리 센서 없이 서비스 등록부터 데이터 수집, 수집 현황 확인, 리소스 회수까지의 전 구간을 한 번에 검증한다.

  [1] IoT 플랫폼 연동 상태 점검      GET    /iotplatform/status
  [2] 서비스 등록 및 프로비저닝      POST   /setup                      -> Mobius 에 AE/CNT/SUB 생성
  [3] 센서 파라미터 등록             POST   /update/parameters          -> 파라미터 조합별 데이터 컨테이너 생성
  [4] 센서 컨트롤러·가상 센서 기동   docker compose --profile scenario
  [5] 데이터 수집 실행               POST   /run/sensor-controller      -> Kafka -> 센서 컨트롤러 -> Mobius -> 가상 센서
  [6] 수집 현황 확인                 GET    /iotplatform/resources/{id} -> 학습/평가 데이터 건수, 센서 상태
  [7] 서비스 해제 및 리소스 회수     DELETE /setup/{id}

사전 조건
  - deploy 환경(Mobius, MQTT 브로커, Kafka, PostgreSQL, Redis)과 Service Manager(local 프로파일)가 실행 중이어야 한다.
      cd deploy && docker compose --profile app up -d --build

실행
  python3 deploy/scenario/run_scenario.py
  python3 deploy/scenario/run_scenario.py --sensors Sensor1,Sensor2,Sensor3 --train-count 20 --keep

Python 표준 라이브러리만 사용한다. 성공하면 종료 코드 0, 실패하면 1 을 반환한다.
"""
import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

DEPLOY_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCENARIO_SERVICES = ["sensor-controller", "virtual-sensor"]
SENSOR_CONTROLLER = "sensor-controller"
STATE_READY = "ready"
POLL_INTERVAL = 2


class ScenarioError(Exception):
    pass


def request(method, url, body=None, timeout=15):
    """HTTP 요청. (상태 코드, 응답 본문) 을 반환하며 연결에 실패하면 상태 코드는 0 이다."""
    data = json.dumps(body).encode("utf-8") if body is not None else None
    http_request = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        http_request.add_header("Content-Type", "application/json")

    try:
        with urllib.request.urlopen(http_request, timeout=timeout) as response:
            status, text = response.status, response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        status, text = error.code, error.read().decode("utf-8")
    except (urllib.error.URLError, OSError) as error:
        return 0, str(error)

    try:
        return status, json.loads(text) if text else None
    except ValueError:
        return status, text


def compose(arguments, environment=None, capture=False):
    """deploy 디렉토리에서 docker compose (scenario 프로파일) 명령을 실행한다."""
    command = ["docker", "compose", "--profile", "scenario"] + arguments
    process_environment = dict(os.environ)
    process_environment.update(environment or {})
    return subprocess.run(command, cwd=DEPLOY_DIR, env=process_environment, text=True,
                          stdout=subprocess.PIPE if capture else subprocess.DEVNULL,
                          stderr=subprocess.STDOUT if capture else subprocess.PIPE)


def wait_until(condition, timeout, description):
    """condition() 이 참인 값을 반환할 때까지 주기적으로 확인한다."""
    deadline = time.time() + timeout
    while True:
        result = condition()
        if result:
            return result
        if time.time() >= deadline:
            raise ScenarioError(f"{description} ({timeout}초 초과)")
        time.sleep(POLL_INTERVAL)


class Scenario:

    def __init__(self, options):
        self.service_manager = options.service_manager.rstrip("/")
        self.service_id = options.service_id or time.strftime("scenario_%m%d%H%M%S")
        self.sensors = [sensor.strip() for sensor in options.sensors.split(",") if sensor.strip()]
        self.train_count = options.train_count
        self.test_count = options.test_count
        self.timeout = options.timeout
        self.build = not options.no_build
        self.compose_environment = {
            "SCENARIO_SERVICE_ID": self.service_id,
            "SCENARIO_TRAIN_COUNT": str(self.train_count),
            "SCENARIO_TEST_COUNT": str(self.test_count),
        }
        self.service_registered = False
        self.containers_started = False

    # ------------------------------------------------------------------ 조회 도우미
    def resource_status(self):
        status, body = request("GET", f"{self.service_manager}/iotplatform/resources/{self.service_id}")
        return body if status == 200 else None

    def container_logs(self, service):
        return compose(["logs", "--no-log-prefix", service], self.compose_environment, capture=True).stdout or ""

    # ------------------------------------------------------------------ 시나리오 단계
    def check_iot_platform(self):
        status, body = request("GET", f"{self.service_manager}/iotplatform/status")
        if status == 0:
            raise ScenarioError(f"Service Manager 에 연결할 수 없습니다: {self.service_manager} ({body})")
        if not isinstance(body, dict) or body.get("status") != "UP":
            raise ScenarioError(f"IoT 플랫폼 상태가 UP 이 아닙니다: HTTP {status}, {json.dumps(body, ensure_ascii=False)}")
        cse = body["cse"]
        return f"{body['status']}, CSE {cse['name']}({cse['cseId']}), 응답 {body['http']['responseTimeMs']} ms"

    def setup_service(self):
        setup_request = {
            "serviceId": self.service_id,
            "sensorType": "radar",
            "sensorParam": [{sensor: {"range": {"min": 0, "max": 10}}} for sensor in self.sensors],
            "optimizationParam": {},
            "hyperParam": {},
            "filterParam": {},
            "sensingStopCondition": {"stopCondition": "count", "stopConditionValue": self.train_count + self.test_count},
            "sensorTargets": {sensor: "target" for sensor in self.sensors},
        }
        status, body = request("POST", f"{self.service_manager}/setup", setup_request)
        if status != 200:
            raise ScenarioError(f"서비스 등록 실패: HTTP {status}, {body}")
        self.service_registered = True

        def provisioned():
            resources = self.resource_status()
            if resources is None or len(resources["sensors"]) != len(self.sensors):
                return None
            for sensor in resources["sensors"]:
                if not (sensor["train"] and sensor["test"] and sensor["target"] and sensor["state"]):
                    return None
                if not (sensor["target"]["subscriptions"] and sensor["state"]["subscriptions"]):
                    return None
            return resources

        resources = wait_until(provisioned, 60, "IoT 플랫폼 리소스 생성 대기")
        subscription_count = sum(len(sensor["target"]["subscriptions"]) + len(sensor["state"]["subscriptions"])
                                 for sensor in resources["sensors"])
        return f"AE {resources['path']}, 센서 {len(resources['sensors'])}개, 구독 {subscription_count}개"

    def update_parameters(self):
        parameter_request = {
            "serviceId": self.service_id,
            "sensorParam": {sensor: {"range": 5 + index} for index, sensor in enumerate(self.sensors)},
            "filterParam": {},
            "hyperParam": {},
        }

        # 서비스 메타데이터는 프로비저닝 직후 비동기로 저장되므로 저장이 끝날 때까지 다시 시도한다.
        def updated():
            status, _ = request("POST", f"{self.service_manager}/update/parameters", parameter_request)
            return status == 200

        wait_until(updated, 30, "센서 파라미터 등록 대기")

        def parameter_sets_created():
            resources = self.resource_status()
            if resources is None:
                return None
            for sensor in resources["sensors"]:
                if not (sensor["train"]["parameterSets"] and sensor["test"]["parameterSets"]):
                    return None
            return resources

        resources = wait_until(parameter_sets_created, 30, "파라미터 컨테이너 생성 대기")
        return f"파라미터 ID {resources['sensors'][0]['train']['parameterSets'][0]['parameterId']}"

    def start_containers(self):
        arguments = ["up", "-d"] + (["--build"] if self.build else []) + SCENARIO_SERVICES
        self.containers_started = True
        result = compose(arguments, self.compose_environment)
        if result.returncode != 0:
            raise ScenarioError(f"컨테이너 기동 실패: {result.stderr.strip()}")

        # 가상 센서가 모든 센서의 수집 명령 알림을 구독할 때까지 기다린다.
        def sensors_waiting():
            logs = self.container_logs("virtual-sensor")
            return all(f"{sensor} is waiting for data collection command" in logs for sensor in self.sensors)

        wait_until(sensors_waiting, 90, "가상 센서 준비 대기")
        return f"가상 센서 {len(self.sensors)}개 대기 중"

    def run_sensor_controller(self):
        status, body = request("POST", f"{self.service_manager}/run/{SENSOR_CONTROLLER}", {"serviceId": self.service_id})
        if status != 200:
            raise ScenarioError(f"데이터 수집 실행 요청 실패: HTTP {status}, {body}")
        return "수집 명령 전송"

    def check_collection(self):
        expected_train = self.train_count * len(self.sensors)
        expected_test = self.test_count * len(self.sensors)

        def collected():
            resources = self.resource_status()
            if resources is None:
                return None
            summary = resources["summary"]
            if summary["trainDataCount"] != expected_train or summary["testDataCount"] != expected_test:
                return None
            if any(sensor["state"]["latestValue"] != STATE_READY for sensor in resources["sensors"]):
                return None
            return resources

        resources = wait_until(collected, self.timeout, f"데이터 수집 완료 대기 (학습 {expected_train}건, 평가 {expected_test}건)")

        # 센서 컨트롤러가 수집 완료를 확인하고 응답 메시지를 보냈는지 확인한다.
        wait_until(lambda: f"{self.service_id} done" in self.container_logs(SENSOR_CONTROLLER),
                   60, "센서 컨트롤러 완료 응답 대기")

        summary = resources["summary"]
        return f"학습 {summary['trainDataCount']}건, 평가 {summary['testDataCount']}건, {summary['dataBytes']} bytes, 센서 상태 {STATE_READY}"

    def release_service(self):
        status, body = request("DELETE", f"{self.service_manager}/setup/{self.service_id}")
        if status != 200 or not body.get("ioTPlatformResourceDeleted"):
            raise ScenarioError(f"서비스 해제 실패: HTTP {status}, {body}")
        self.service_registered = False

        status, _ = request("GET", f"{self.service_manager}/iotplatform/resources/{self.service_id}")
        if status != 404:
            raise ScenarioError(f"IoT 플랫폼에 서비스 리소스가 남아 있습니다: HTTP {status}")

        self.stop_containers()
        return (f"센서 {body['releasedSensorCount']}개, 학습 {body['releasedTrainDataCount']}건, "
                f"평가 {body['releasedTestDataCount']}건 회수")

    # ------------------------------------------------------------------ 정리
    def stop_containers(self):
        if self.containers_started:
            compose(["rm", "--stop", "--force"] + SCENARIO_SERVICES, self.compose_environment)
            self.containers_started = False

    def cleanup(self):
        if self.service_registered:
            request("DELETE", f"{self.service_manager}/setup/{self.service_id}")
        self.stop_containers()

    def print_container_logs(self):
        if not self.containers_started:
            return
        for service in SCENARIO_SERVICES:
            print(f"\n--- {service} 로그 (마지막 20줄) ---")
            print("\n".join(self.container_logs(service).splitlines()[-20:]))


def main():
    parser = argparse.ArgumentParser(description="Mobius 연동 통합 운영 시나리오")
    parser.add_argument("--service-manager", default="http://localhost:9090", help="Service Manager 주소")
    parser.add_argument("--service-id", default=None, help="시나리오에 사용할 서비스 ID (기본: scenario_<시각>)")
    parser.add_argument("--sensors", default="Sensor1,Sensor2", help="센서 ID 목록 (쉼표로 구분)")
    parser.add_argument("--train-count", type=int, default=8, help="센서별 학습 데이터 건수")
    parser.add_argument("--test-count", type=int, default=2, help="센서별 평가 데이터 건수")
    parser.add_argument("--timeout", type=int, default=120, help="데이터 수집 완료 대기 한도(초)")
    parser.add_argument("--keep", action="store_true", help="검증 후 서비스와 컨테이너를 남겨 둔다")
    parser.add_argument("--no-build", action="store_true", help="센서 컨트롤러 이미지를 다시 빌드하지 않는다")
    options = parser.parse_args()

    scenario = Scenario(options)
    steps = [
        ("IoT 플랫폼 연동 상태 점검", scenario.check_iot_platform),
        ("서비스 등록 및 프로비저닝", scenario.setup_service),
        ("센서 파라미터 등록", scenario.update_parameters),
        ("센서 컨트롤러·가상 센서 기동", scenario.start_containers),
        ("데이터 수집 실행", scenario.run_sensor_controller),
        ("수집 현황 확인", scenario.check_collection),
    ]
    if not options.keep:
        steps.append(("서비스 해제 및 리소스 회수", scenario.release_service))

    print(f"서비스 ID: {scenario.service_id}, 센서: {', '.join(scenario.sensors)}, Service Manager: {scenario.service_manager}")

    started_at = time.time()
    for number, (title, step) in enumerate(steps, start=1):
        print(f"[{number}/{len(steps)}] {title} ... ", end="", flush=True)
        try:
            print(f"OK ({step()})")
        except ScenarioError as error:
            print(f"FAIL\n      {error}")
            scenario.print_container_logs()
            if not options.keep:
                scenario.cleanup()
            print(f"\n결과: 실패 ({time.time() - started_at:.1f}초)")
            return 1

    if options.keep:
        print(f"서비스와 컨테이너를 남겨 두었습니다. 정리: curl -X DELETE {scenario.service_manager}/setup/{scenario.service_id}")
    print(f"\n결과: 성공 ({time.time() - started_at:.1f}초)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
