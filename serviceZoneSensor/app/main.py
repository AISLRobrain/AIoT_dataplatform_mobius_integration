import configparser
import os
import logging
import numpy as np
import multiprocessing
import uuid
import time

from kafka_broker.common_kafka import setup_consumer, setup_producer, send_message
from api_util.iot_platform_api_util import get_iot_platform_sub_nu, post_iot_platform_sensing_cin, wait_sensors_ready, all_cin_get_uri, check_iot_platform_status
from api_util.data_hub_api_util import post_data_hub_sensing_cin

# Config 파일 로드
config = configparser.ConfigParser()
config.read('./config/config.ini')

def get_config(section, key):
    """config.ini 값을 읽되, 같은 이름의 환경 변수가 있으면 환경 변수 값을 우선 적용한다."""
    return os.environ.get(key, config[section][key])

# COMMON 섹션에서 기본 변수 로드
ENGINE_TYPE = get_config('COMMON', 'ENGINE_TYPE')
# 센서 ready 상태 대기 한도(초). 0 이면 제한 없이 대기한다.
SENSOR_READY_TIMEOUT = float(get_config('COMMON', 'SENSOR_READY_TIMEOUT')) or None

# KAFKA 섹션에서 기본 변수 로드
KAFKA_HOST = get_config('KAFKA', 'KAFKA_HOST')
KAFKA_PORT = get_config('KAFKA', 'KAFKA_PORT')
KAFKA_REQUEST_TOPIC = get_config('KAFKA', 'KAFKA_REQUEST_TOPIC')
KAFKA_RESPONSE_TOPIC = get_config('KAFKA', 'KAFKA_RESPONSE_TOPIC')
KAFKA_GROUP_ID = get_config('KAFKA', 'KAFKA_GROUP_ID')

# API 섹션에서 기본 변수 로드
IOTTPLATFORM_URL_HOST = get_config('API', 'IOTTPLATFORM_URL_HOST')
IOTPLATFORM_HTTP_PORT = get_config('API', 'IOTPLATFORM_HTTP_PORT')
# 구독 알림 전달용 MQTT 브로커 (IoT Platform 과 다른 호스트에서 운영할 수 있다)
IOTPLATFORM_MQTT_HOST = get_config('API', 'IOTPLATFORM_MQTT_HOST')
IOTPLATFORM_MQTT_PORT = get_config('API', 'IOTPLATFORM_MQTT_PORT')
IOTPLATFORM_URL_HTTP = get_config('API', 'IOTPLATFORM_URL_HTTP')
IOTPLATFORM_URL_MQTT = get_config('API', 'IOTPLATFORM_URL_MQTT')
# 값을 비워 두면 Data Hub 적재를 건너뛰고 IoT Platform 연동만 수행한다.
DATAHUB_URL_HOST_INGEST_ENDPOINT = get_config('API', 'DATAHUB_URL_HOST_INGEST_ENDPOINT')
DATAHUB_ENABLED = bool(DATAHUB_URL_HOST_INGEST_ENDPOINT.strip())

# 임의로 SERVICE_ID 설정 (추후 환경 셋업 후 삭제 및 아래 주석 해지 요망)
SERVICE_ID = os.environ['SERVICE_ID']
SENSOR_TYPE = os.environ['SENSOR_TYPE']

logger = logging.getLogger(SERVICE_ID + "\'s" + ENGINE_TYPE +"Logger")
handler = logging.StreamHandler()
formatter = logging.Formatter('%(asctime)s - %(name)s - %(levelname)s - %(message)s')
handler.setFormatter(formatter)
logger.addHandler(handler)
logger.setLevel(logging.INFO)

logger.info(f"Service ID: {SERVICE_ID}")

# IoT Platform(Mobius) 연동 상태 사전 점검
IOTPLATFORM_CSE_URL = IOTPLATFORM_URL_HTTP.format(IOTTPLATFORM_URL_HOST, IOTPLATFORM_HTTP_PORT).rstrip('/')
iot_platform_status = check_iot_platform_status(IOTPLATFORM_CSE_URL, IOTPLATFORM_MQTT_HOST, IOTPLATFORM_MQTT_PORT)
logger.info(f"IoT Platform status: {iot_platform_status}")
if not iot_platform_status['http']:
    logger.warning(f"IoT Platform is not reachable: {IOTPLATFORM_CSE_URL}")
if not iot_platform_status['mqtt']:
    logger.warning(f"MQTT broker is not reachable: {IOTPLATFORM_MQTT_HOST}:{IOTPLATFORM_MQTT_PORT}")
if iot_platform_status['unsupported_resource_types']:
    logger.warning(f"IoT Platform does not support resource types: {iot_platform_status['unsupported_resource_types']}")

KAFKA_GROUP_ID = SERVICE_ID + '_' + ENGINE_TYPE

# Consumer 및 Producer 설정
consumer = setup_consumer(KAFKA_HOST, KAFKA_PORT, KAFKA_REQUEST_TOPIC, KAFKA_GROUP_ID)
producer = setup_producer(KAFKA_HOST, KAFKA_PORT)


for message in consumer:
    if message.key == SERVICE_ID:
        try:
            message_content = message.value['content']
            logger.info(f"message_content: {message_content}")
            sensor_list = list(message_content['sensorParam'].keys())
            logger.info(f"sensor_list: {sensor_list}")
            state_paths = message_content['dataResourceInformation']['ioTPlatformInformation']['statePath']
            target_paths = message_content['dataResourceInformation']['ioTPlatformInformation']['targetPath']
            train_paths = message_content['dataResourceInformation']['ioTPlatformInformation']['trainDataPath']
            test_paths = message_content['dataResourceInformation']['ioTPlatformInformation']['testDataPath']
            logger.info(f"target_paths: {target_paths}")

            # 센서별 상태 구독(SUB)의 알림 주소(nu) 조회
            state_nu_list = []
            for SENSOR_ID in sensor_list:
                SENSOR_STATE_SUBSCRIPTION_RESOURCE_PATH = 'http://' + IOTTPLATFORM_URL_HOST + ':' + IOTPLATFORM_HTTP_PORT + next((path for path in state_paths if SENSOR_ID in path), None)
                logger.info(f"SENSOR_STATE_SUBSCRIPTION_RESOURCE_PATH: {SENSOR_STATE_SUBSCRIPTION_RESOURCE_PATH}")
                nu = next(iter(get_iot_platform_sub_nu(SENSOR_STATE_SUBSCRIPTION_RESOURCE_PATH)))
                logger.info(f"{SENSOR_ID}'s nu: {nu}")
                state_nu_list.append(nu)

            #센서 파라미터 별로 데이터 수집 명령 및 센서 상태 변경
            def send_sensing_commands():
                for SENSOR_ID in sensor_list:
                    time.sleep(2)
                    logger.info(f"SENSOR_ID: {SENSOR_ID}")

                    SENSOR_TARGET_RESOURCE_PATH = 'http://' + IOTTPLATFORM_URL_HOST + ':' + IOTPLATFORM_HTTP_PORT + next((path for path in target_paths if SENSOR_ID in path), None)
                    SENSOR_TARGET_CNT_PATH = "/".join(SENSOR_TARGET_RESOURCE_PATH.rsplit("/", 1)[:-1])

                    logger.info(f"SENSOR_TARGET_CNT_PATH: {SENSOR_TARGET_CNT_PATH}")
                    sensor_ctrl_msg = {
                        "trainDataPath" : 'http://' + IOTTPLATFORM_URL_HOST + ':' + IOTPLATFORM_HTTP_PORT + next((path for path in train_paths if SENSOR_ID in path), None),
                        "testDataPath" : 'http://' + IOTTPLATFORM_URL_HOST + ':' + IOTPLATFORM_HTTP_PORT + next((path for path in test_paths if SENSOR_ID in path), None),
                        "sensorParam" : message_content['sensorParam'][SENSOR_ID]
                    }
                    logger.info(f"sensor_ctrl_msg: {sensor_ctrl_msg}")
                    if post_iot_platform_sensing_cin(SENSOR_TARGET_CNT_PATH, sensor_ctrl_msg) is None:
                        raise RuntimeError(f"{SENSOR_ID} data collection command failed")
                    logger.info(f"{SENSOR_ID} data collection start")

            # 센서 상태 알림을 먼저 구독한 뒤 수집 명령을 전송한다.
            # (센서가 명령 직후 ready 를 알려도 알림을 놓치지 않고, 모든 센서의 ready 를 확인한다)
            logger.info(f"{sensor_list} subscribe start")
            all_ready, pending_topics = wait_sensors_ready(IOTPLATFORM_MQTT_HOST, IOTPLATFORM_MQTT_PORT, state_nu_list, send_sensing_commands, SENSOR_READY_TIMEOUT)
            if not all_ready:
                raise TimeoutError(f"sensor ready timeout: {pending_topics}")
            logger.info(f"{sensor_list} subscribe end")
            
            data_hub_train_paths = message_content['dataResourceInformation']['dataHubInformation']['rawTrainDataPath']
            data_hub_test_paths = message_content['dataResourceInformation']['dataHubInformation']['rawTestDataPath']

            for SENSOR_ID in sensor_list:
                each_train_path = 'http://' + IOTTPLATFORM_URL_HOST + ':' + IOTPLATFORM_HTTP_PORT + next((path for path in train_paths if SENSOR_ID in path), None)
                train_data_list = all_cin_get_uri(each_train_path)
                logger.info(f"SENSOR_ID: {SENSOR_ID}")
                logger.info(f"train_data_list: {train_data_list}") 
                each_datahub_train_path = next((path for path in data_hub_train_paths if SENSOR_ID in path), None)
                if not DATAHUB_ENABLED:
                    logger.info(f"{SENSOR_ID} train data: {len(train_data_list)} (Data Hub ingest skipped)")
                    continue
                for train_data in train_data_list:
                # DTO 객체 생성
                    logger.info(f"train_data: {train_data}")
                    response = post_data_hub_sensing_cin(SENSOR_TYPE, DATAHUB_URL_HOST_INGEST_ENDPOINT, each_datahub_train_path, SENSOR_ID, train_data)
                    logger.info(f"response: {response}")
            for SENSOR_ID in sensor_list:
                each_test_path = 'http://' + IOTTPLATFORM_URL_HOST + ':' + IOTPLATFORM_HTTP_PORT + next((path for path in test_paths if SENSOR_ID in path), None)
                test_data_list = all_cin_get_uri(each_test_path)
                each_datahub_test_path = next((path for path in data_hub_test_paths if SENSOR_ID in path), None)
                if not DATAHUB_ENABLED:
                    logger.info(f"{SENSOR_ID} test data: {len(test_data_list)} (Data Hub ingest skipped)")
                    continue
                for test_data in test_data_list:
                # DTO 객체 생성
                    response = post_data_hub_sensing_cin(SENSOR_TYPE, DATAHUB_URL_HOST_INGEST_ENDPOINT, each_datahub_test_path, SENSOR_ID, test_data)
                    logger.info(f"response: {response}")
                

            response_msg = {'eventId': str(uuid.uuid4()), 'eventTransId': message.value['eventTransId'], 'fromSystemName': ENGINE_TYPE, 'toSystemName': 'EAI', 'contentType': 'application/json', 'messageType': 'response', 'content': {'serviceId': SERVICE_ID, 'engineType': ENGINE_TYPE, 'state': 'Done'}}
            send_message(producer, KAFKA_RESPONSE_TOPIC, SERVICE_ID, response_msg)
            logger.info(f"{message.key} done")
        except Exception as e:
            logger.error(f"{message.key} error: {e}")
            continue
    else:
        logger.info(f"{message.key} bypass")
        continue