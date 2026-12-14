# serviceZoneSensor
지능센서플랫폼 센서 컨트롤러

## 가상 센서 시뮬레이터

물리 센서 없이 IoT Platform(Mobius) 연동을 검증할 때 사용합니다. (`app/simulator/virtual_sensor.py`)

```bash
cd app
SERVICE_ID=<서비스_ID> python3 -m simulator.virtual_sensor
```

설정과 통합 운영 시나리오는 [deploy/README.md](../deploy/README.md#통합-운영-시나리오)를 참고하세요.
