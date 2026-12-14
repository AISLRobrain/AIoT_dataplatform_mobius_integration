package aisl.ksensor.servicemanager.dataresource.service;

import aisl.ksensor.servicemanager.dataresource.data.dto.IoTPlatformStatusDTO;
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
}
