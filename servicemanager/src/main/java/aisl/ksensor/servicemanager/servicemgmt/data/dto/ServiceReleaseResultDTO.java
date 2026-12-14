package aisl.ksensor.servicemanager.servicemgmt.data.dto;

import lombok.Data;

/**
 * 서비스 해제(리소스 회수) 결과
 */
@Data
public class ServiceReleaseResultDTO {

    private String serviceId;

    /** IoT 플랫폼(Mobius)의 서비스 리소스(AE 및 하위 리소스) 삭제 여부 */
    private boolean ioTPlatformResourceDeleted;

    /** Service Manager 메타데이터(서비스, 최적화 이력) 삭제 여부 */
    private boolean metadataDeleted;

    /** 회수된 센서 수 */
    private int releasedSensorCount;

    /** 회수된 학습 데이터 건수 */
    private long releasedTrainDataCount;

    /** 회수된 평가 데이터 건수 */
    private long releasedTestDataCount;
}
