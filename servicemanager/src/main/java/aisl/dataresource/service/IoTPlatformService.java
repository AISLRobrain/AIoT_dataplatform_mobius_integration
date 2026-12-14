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
     * IoT 플랫폼 리소스 이름(서비스 ID 등)으로 사용할 수 있는 값인지 확인
     * (영문, 숫자, '.', '_', '~', '-' 로 구성된 1~200자)
     */
    public boolean isValidResourceName(String resourceName);

    /**
     * 서비스(AE) 하위 리소스를 탐색하여 센서별 학습 데이터 수집 현황을 조회
     * - train/test 컨테이너의 파라미터 조합별 데이터 건수(cni), 크기(cbs)
     * - target/state 컨테이너의 구독 정보 및 최근 센서 상태
     *
     * @throws aisl.ksensor.servicemanager.common.exception.IoTPlatformException 서비스 리소스가 없거나 IoT 플랫폼 요청에 실패한 경우
     */
    public Mono<ServiceResourceStatusDTO> retrieveServiceResourceStatus(String serviceId);

    /**
     * 서비스(AE) 리소스 회수
     * - AE 를 삭제하면 하위 리소스(CNT, CIN, SUB)가 함께 삭제된다.
     * - AE 는 생성 시 부여된 AE-ID(aei)를 Origin 으로 삭제한다.
     *
     * @return 삭제 직전의 리소스 현황. 서비스 리소스가 없으면 empty
     * @throws aisl.ksensor.servicemanager.common.exception.IoTPlatformException IoT 플랫폼 요청에 실패한 경우
     */
    public Mono<ServiceResourceStatusDTO> deleteServiceResource(String serviceId);
}
