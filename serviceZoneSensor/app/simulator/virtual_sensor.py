"""oneM2M 가상 센서 시뮬레이터

물리 센서 없이 IoT Platform(Mobius) 연동 전 구간을 검증하기 위한 가상 센서.
실제 센서 장치와 같은 방식으로 Mobius 리소스를 통해 동작한다.

  1. 센서별 target 컨테이너의 구독 알림(MQTT)으로 데이터 수집 명령을 수신한다.
  2. 명령에 담긴 센서 파라미터로 가상 센싱 데이터를 만들어 train/test 컨테이너에 저장한다. (contentInstance)
  3. state 컨테이너에 상태(sensing -> ready)를 기록한다. 센서 컨트롤러는 이 알림으로 수집 완료를 인지한다.

실행 (serviceZoneSensor/app 디렉토리에서):
    SERVICE_ID=<서비스_ID> python -m simulator.virtual_sensor

설정은 config/config.ini 의 [API], [SIMULATOR] 섹션을 사용하며, 같은 이름의 환경 변수로 덮어쓸 수 있다.
"""
import configparser
import logging
import os
import signal
import threading
import time
from urllib.parse import urlparse

import numpy as np
import paho.mqtt.client as mqtt
import requests

from api_util.http_request import IOT_PLATFORM_ORIGIN
from api_util.iot_platform_api_util import get_notification_topic, post_iot_platform_sensing_cin
from api_util.mqtt_request import NOTIFICATION_TOPIC, get_notification_content, get_notification_topic_id, parse_notification

# Config 파일 로드
config = configparser.ConfigParser()
config.read('./config/config.ini')

def get_config(section, key, default=None):
    """config.ini 값을 읽되, 같은 이름의 환경 변수가 있으면 환경 변수 값을 우선 적용한다."""
    return os.environ.get(key, config.get(section, key, fallback=default))

# API 섹션에서 IoT Platform 접속 정보 로드
IOTTPLATFORM_URL_HOST = get_config('API', 'IOTTPLATFORM_URL_HOST')
IOTPLATFORM_HTTP_PORT = get_config('API', 'IOTPLATFORM_HTTP_PORT')
IOTPLATFORM_MQTT_HOST = get_config('API', 'IOTPLATFORM_MQTT_HOST')
IOTPLATFORM_MQTT_PORT = get_config('API', 'IOTPLATFORM_MQTT_PORT')
IOTPLATFORM_URL_HTTP = get_config('API', 'IOTPLATFORM_URL_HTTP')

# SIMULATOR 섹션에서 가상 센서 설정 로드
SIM_SENSOR_IDS = [sensor_id.strip() for sensor_id in get_config('SIMULATOR', 'SIM_SENSOR_IDS', '').split(',') if sensor_id.strip()]
SIM_TRAIN_COUNT = int(get_config('SIMULATOR', 'SIM_TRAIN_COUNT', '8'))
SIM_TEST_COUNT = int(get_config('SIMULATOR', 'SIM_TEST_COUNT', '2'))
SIM_SAMPLE_SIZE = int(get_config('SIMULATOR', 'SIM_SAMPLE_SIZE', '16'))
SIM_INTERVAL = float(get_config('SIMULATOR', 'SIM_INTERVAL', '0.1'))
SIM_DISCOVERY_INTERVAL = float(get_config('SIMULATOR', 'SIM_DISCOVERY_INTERVAL', '3'))
SIM_SEED = get_config('SIMULATOR', 'SIM_SEED', '')

SERVICE_ID = os.environ['SERVICE_ID']

# 센서 상태 값: 센서 컨트롤러는 ready 를 수집 완료로 판단한다.
STATE_SENSING = "sensing"
STATE_READY = "ready"
STATE_ERROR = "error"

IOTPLATFORM_BASE_URL = 'http://' + IOTTPLATFORM_URL_HOST + ':' + IOTPLATFORM_HTTP_PORT
IOTPLATFORM_CSE_URL = IOTPLATFORM_URL_HTTP.format(IOTTPLATFORM_URL_HOST, IOTPLATFORM_HTTP_PORT).rstrip('/')

logger = logging.getLogger(SERVICE_ID + "\'s" + "virtual-sensor" + "Logger")
handler = logging.StreamHandler()
formatter = logging.Formatter('%(asctime)s - %(name)s - %(levelname)s - %(message)s')
handler.setFormatter(formatter)
logger.addHandler(handler)
logger.setLevel(logging.INFO)

random_generator = np.random.default_rng(int(SIM_SEED)) if SIM_SEED else np.random.default_rng()
random_lock = threading.Lock()


def retrieve(url):
    """IoT Platform 리소스 조회. 리소스가 없거나 요청에 실패하면 None."""
    headers = {
        'Accept': 'application/json',
        'X-M2M-RI': '12345',
        'X-M2M-Origin': IOT_PLATFORM_ORIGIN
    }
    try:
        response = requests.get(url, headers=headers, timeout=10)
        if response.status_code != 200:
            return None
        return response.json()
    except (requests.RequestException, ValueError):
        return None


def discover_sensor_ids():
    """서비스(AE) 바로 아래의 컨테이너 이름을 센서 ID 로 사용한다."""
    discovered = retrieve(f"{IOTPLATFORM_CSE_URL}/{SERVICE_ID}?fu=1&ty=3&lvl=1")
    if discovered is None:
        return []
    return [uri.rsplit('/', 1)[-1] for uri in discovered.get('m2m:uril', [])]


def get_target_topic(sensor_id):
    """센서의 target 컨테이너에 등록된 구독(SUB)에서 수집 명령 알림 토픽을 찾는다. 아직 없으면 None."""
    target_url = f"{IOTPLATFORM_CSE_URL}/{SERVICE_ID}/{sensor_id}/target"
    discovered = retrieve(f"{target_url}?fu=1&ty=23")
    if discovered is None:
        return None

    for subscription_uri in discovered.get('m2m:uril', []):
        subscription = retrieve(f"{IOTPLATFORM_BASE_URL}/{subscription_uri}")
        if subscription is None:
            continue
        for nu in subscription.get('m2m:sub', {}).get('nu', []):
            if urlparse(nu).scheme == 'mqtt':
                return get_notification_topic(nu)
    return None


def to_iot_platform_url(resource_url):
    """수집 명령에 담긴 리소스 주소에서 경로만 취해 이 시뮬레이터의 IoT Platform 접속 주소로 바꾼다."""
    return IOTPLATFORM_BASE_URL + urlparse(resource_url).path


def generate_sample(sensor_param):
    """센서 파라미터를 반영한 가상 센싱 데이터(실수 배열)를 만든다.

    숫자형 파라미터 값의 합을 신호 진폭으로 사용하고, 진폭의 5% 크기의 잡음을 더한다.
    """
    numeric_params = [float(value) for value in sensor_param.values()
                      if isinstance(value, (int, float)) and not isinstance(value, bool)]
    amplitude = sum(numeric_params) if numeric_params else 1.0

    phase = np.linspace(0.0, 2.0 * np.pi, SIM_SAMPLE_SIZE, endpoint=False)
    with random_lock:
        noise = random_generator.normal(0.0, 0.05 * max(abs(amplitude), 1.0), SIM_SAMPLE_SIZE)
        offset = random_generator.uniform(0.0, 2.0 * np.pi)

    return np.round(amplitude * np.sin(phase + offset) + noise, 4).tolist()


def upload_samples(sensor_id, data_url, count, sensor_param):
    """가상 센싱 데이터를 contentInstance 로 저장한다. 저장에 성공한 건수를 반환한다."""
    uploaded = 0
    for _ in range(count):
        if post_iot_platform_sensing_cin(data_url, generate_sample(sensor_param)) is None:
            logger.error(f"{sensor_id} data upload failed: {data_url}")
            break
        uploaded += 1
        time.sleep(SIM_INTERVAL)
    return uploaded


def collect(sensor_id, command):
    """수집 명령 1건 처리: 상태(sensing) 기록 -> train/test 데이터 저장 -> 상태(ready) 기록"""
    state_url = f"{IOTPLATFORM_CSE_URL}/{SERVICE_ID}/{sensor_id}/state"
    sensor_param = command.get('sensorParam') or {}

    logger.info(f"{sensor_id} data collection start: sensorParam={sensor_param}")
    post_iot_platform_sensing_cin(state_url, STATE_SENSING)

    train_count = upload_samples(sensor_id, to_iot_platform_url(command['trainDataPath']), SIM_TRAIN_COUNT, sensor_param)
    test_count = upload_samples(sensor_id, to_iot_platform_url(command['testDataPath']), SIM_TEST_COUNT, sensor_param)

    if train_count < SIM_TRAIN_COUNT or test_count < SIM_TEST_COUNT:
        logger.error(f"{sensor_id} data collection failed: train={train_count}/{SIM_TRAIN_COUNT}, test={test_count}/{SIM_TEST_COUNT}")
        post_iot_platform_sensing_cin(state_url, STATE_ERROR)
        return

    post_iot_platform_sensing_cin(state_url, STATE_READY)
    logger.info(f"{sensor_id} data collection done: train={train_count}, test={test_count}")


# 알림 토픽 -> 센서 ID
sensor_topics = {}
sensor_topics_lock = threading.Lock()


def on_connect(client, userdata, flags, rc):
    if rc != 0:
        logger.error(f"MQTT connection failed: rc={rc}")
        return
    logger.info(f"MQTT connected: {IOTPLATFORM_MQTT_HOST}:{IOTPLATFORM_MQTT_PORT}")
    # 재접속 시 기존 토픽을 다시 구독한다.
    with sensor_topics_lock:
        for topic in sensor_topics:
            client.subscribe(NOTIFICATION_TOPIC.format(topic), 1)


def on_message(client, userdata, msg):
    command = get_notification_content(parse_notification(msg.payload))
    with sensor_topics_lock:
        sensor_id = sensor_topics.get(get_notification_topic_id(msg.topic))

    if sensor_id is None or not isinstance(command, dict) or 'trainDataPath' not in command or 'testDataPath' not in command:
        return

    # 데이터 저장은 시간이 걸리므로 MQTT 수신 루프와 분리하여 센서별로 동시에 처리한다.
    threading.Thread(target=collect, args=(sensor_id, command), daemon=True).start()


def refresh_sensor_topics(client):
    """서비스의 센서 목록을 확인하여 새로 준비된 센서의 수집 명령 알림을 구독한다."""
    for sensor_id in (SIM_SENSOR_IDS or discover_sensor_ids()):
        with sensor_topics_lock:
            if sensor_id in sensor_topics.values():
                continue

        topic = get_target_topic(sensor_id)
        if topic is None:
            continue

        with sensor_topics_lock:
            sensor_topics[topic] = sensor_id
        client.subscribe(NOTIFICATION_TOPIC.format(topic), 1)
        logger.info(f"{sensor_id} is waiting for data collection command (topic: {topic})")


def main():
    logger.info(f"Service ID: {SERVICE_ID}")
    logger.info(f"IoT Platform: {IOTPLATFORM_CSE_URL}, MQTT broker: {IOTPLATFORM_MQTT_HOST}:{IOTPLATFORM_MQTT_PORT}")
    logger.info(f"train={SIM_TRAIN_COUNT}, test={SIM_TEST_COUNT}, sample size={SIM_SAMPLE_SIZE}")

    stop_event = threading.Event()
    signal.signal(signal.SIGTERM, lambda signum, frame: stop_event.set())
    signal.signal(signal.SIGINT, lambda signum, frame: stop_event.set())

    client = mqtt.Client()
    client.on_connect = on_connect
    client.on_message = on_message
    client.connect(IOTPLATFORM_MQTT_HOST, int(IOTPLATFORM_MQTT_PORT))
    client.loop_start()

    try:
        # 서비스 등록(프로비저닝)이 시뮬레이터 기동보다 늦거나 센서가 추가되어도 동작하도록 주기적으로 확인한다.
        while not stop_event.is_set():
            refresh_sensor_topics(client)
            stop_event.wait(SIM_DISCOVERY_INTERVAL)
    finally:
        client.loop_stop()
        client.disconnect()
        logger.info("virtual sensor stopped")


if __name__ == "__main__":
    main()
