package aisl.ksensor.servicemanager.dataresource.service;

import aisl.ksensor.servicemanager.dataresource.data.dto.IoTPlatformStatusDTO;
import aisl.ksensor.servicemanager.dataresource.data.dto.ServiceResourceStatusDTO;
import reactor.core.publisher.Mono;

/**
 * IoT 플랫폼(Mobius) 연동 운영 서비스
 */
public interface IoTPlatformService {

    /**
     * IoT 플랫폼 연동 상태 점검
     * - CSEBase 조회(HTTP) 및 지원 리소스 타입 확인
     * - 구독 알림 전달용 MQTT 브로커 접속 가능 여부 확인
     */
    public Mono<IoTPlatformStatusDTO> checkStatus();

    /**
     * 서비스(AE) 하위 리소스를 탐색하여 센서별 학습 데이터 수집 현황을 조회
     * - train/test 컨테이너의 파라미터 조합별 데이터 건수(cni), 크기(cbs)
     * - target/state 컨테이너의 구독 정보 및 최근 센서 상태
     *
     * @throws aisl.ksensor.servicemanager.common.exception.IoTPlatformException 서비스 리소스가 없거나 IoT 플랫폼 요청에 실패한 경우
     */
    public Mono<ServiceResourceStatusDTO> retrieveServiceResourceStatus(String serviceId);
}
