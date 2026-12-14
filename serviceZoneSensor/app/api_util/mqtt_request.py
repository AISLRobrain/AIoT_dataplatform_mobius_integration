import json
import threading

import paho.mqtt.client as mqtt
from urllib.parse import urlparse

# IoT Platform(Mobius)이 구독 알림을 발행하는 토픽: /oneM2M/req/{CSE-ID}/{nu 경로}/json
NOTIFICATION_TOPIC = '/oneM2M/req/+/{}/#'

# 브로커 접속 및 구독 완료 대기 한도(초)
SUBSCRIBE_TIMEOUT = 10

def on_connect(client, userdata, flags, rc):
    if rc == 0:
        print("connected OK")
    else:
        print("Bad connection Returned code=", rc)

def on_disconnect(client, userdata, flags, rc=0):
    print(str(rc))

def on_subscribe(client, userdata, mid, granted_qos):
    print("subscribed: " + str(mid) + " " + str(granted_qos))

def parse_notification(payload):
    """MQTT 로 받은 oneM2M 알림 메시지(JSON)를 dict 로 변환한다. JSON 이 아니면 None."""
    try:
        return json.loads(payload.decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        return None

def get_notification_content(msg):
    """알림(m2m:sgn)에 담긴 contentInstance 의 con 값을 꺼낸다. 알림 형식이 아니면 None."""
    try:
        return msg['pc']['m2m:sgn']['nev']['rep']['m2m:cin']['con']
    except (TypeError, KeyError):
        return None

def get_notification_topic_id(topic):
    """알림 토픽(/oneM2M/req/{CSE-ID}/{nu 경로}/json)에서 nu 경로를 꺼낸다."""
    segments = topic.split('/')
    return segments[4] if len(segments) > 4 else None

def subscribing_once(ip, port, topic):

    received_msg = None  # To store the received message

    def on_message(client, userdata, msg):
        nonlocal received_msg  # Declare received_msg as nonlocal
        msg = parse_notification(msg.payload)
        print(msg)
        content = get_notification_content(msg)
        if content is not None:
            received_msg = content  # Store the received message
            print("Stopping sub the loop and disconnecting.")
            client.loop_stop()  # Stop the loop
            client.disconnect()  # Disconnect the client
        else:
            # 알림 형식이 아닌 메시지는 건너뛰고 계속 대기한다.
            received_msg = msg

    client = mqtt.Client()
    client.on_connect = on_connect
    client.on_disconnect = on_disconnect
    client.on_subscribe = on_subscribe
    client.on_message = on_message
    client.connect(ip, port)
    client.subscribe(NOTIFICATION_TOPIC.format(topic), 1)
    client.loop_forever()  # Blocking function

    return received_msg  # Return the received message

def subscribing_until_ready(ip, port, topics, on_subscribed=None, ready_value="ready", timeout=None):
    """여러 센서의 상태 알림을 한 번에 구독하고, 모든 센서가 ready 를 알릴 때까지 대기한다.

    알림은 QoS 0 으로 발행되어 구독 전에 발생한 알림은 받을 수 없으므로,
    모든 토픽의 구독이 끝난 뒤에 on_subscribed 콜백(센서 제어 명령 전송)을 호출한다.

    :param topics: 알림 토픽 식별자(nu 경로) 목록
    :param on_subscribed: 구독 완료 후 호출할 함수
    :param timeout: ready 대기 한도(초). None 이면 제한 없이 대기
    :return: (모든 센서 ready 여부, ready 를 알리지 않은 토픽 목록)
    """
    pending = set(topics)
    lock = threading.Lock()
    subscribed = threading.Event()
    all_ready = threading.Event()
    granted = []

    def on_connect_subscribe(client, userdata, flags, rc):
        on_connect(client, userdata, flags, rc)
        if rc == 0:
            # 재접속 시에도 다시 구독한다.
            for topic in topics:
                client.subscribe(NOTIFICATION_TOPIC.format(topic), 1)

    def on_subscribe_all(client, userdata, mid, granted_qos):
        on_subscribe(client, userdata, mid, granted_qos)
        granted.append(mid)
        if len(granted) >= len(topics):
            subscribed.set()

    def on_message(client, userdata, msg):
        content = get_notification_content(parse_notification(msg.payload))
        topic_id = get_notification_topic_id(msg.topic)
        print(f"{topic_id}: {content}")
        if content == ready_value:
            with lock:
                pending.discard(topic_id)
                if not pending:
                    all_ready.set()

    if not pending:
        if on_subscribed is not None:
            on_subscribed()
        return True, []

    client = mqtt.Client()
    client.on_connect = on_connect_subscribe
    client.on_disconnect = on_disconnect
    client.on_subscribe = on_subscribe_all
    client.on_message = on_message
    client.connect(ip, port)
    client.loop_start()

    try:
        if not subscribed.wait(timeout=SUBSCRIBE_TIMEOUT):
            raise TimeoutError(f"MQTT subscribe timeout: {ip}:{port}")
        if on_subscribed is not None:
            on_subscribed()
        finished = all_ready.wait(timeout=timeout)
    finally:
        client.loop_stop()
        client.disconnect()

    with lock:
        return finished, sorted(pending)

if __name__ == "__main__":
    NU = 'mqtt://203.250.148.120/aislOptSensor1?ct=json'
    PORT = 20516

    # received_message = sub_iot_platform_cin_con(NU, PORT)
    # print("Received Message:", received_message)
