package aisl.ksensor.servicemanager.dataresource.data.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 서비스 단위 IoT 플랫폼(Mobius) 리소스 및 학습 데이터 수집 현황
 *
 * <pre>
 * {serviceId} (AE)
 * └── {sensorId} (CNT)
 *     ├── train / test (CNT)  →  {parameterId} (CNT)  →  수집 데이터 (CIN)
 *     ├── target (CNT)        →  센서 제어 명령 (CIN), 센서 측 알림용 SUB
 *     └── state (CNT)         →  센서 상태 (CIN), 센서 컨트롤러 측 알림용 SUB
 * </pre>
 */
@Data
public class ServiceResourceStatusDTO {

    private String serviceId;
    private String path;
    /** IoT 플랫폼이 부여한 AE-ID (aei) */
    private String aeId;
    private String createdAt;
    private LocalDateTime checkedAt;
    private Summary summary;
    private List<SensorResource> sensors = new ArrayList<>();

    @Data
    public static class Summary {
        private int sensorCount;
        private long trainDataCount;
        private long testDataCount;
        /** train/test 컨테이너에 저장된 데이터 크기 합계 (bytes) */
        private long dataBytes;
    }

    @Data
    public static class SensorResource {
        private String sensorId;
        private String path;
        private DataContainer train;
        private DataContainer test;
        private ControlContainer target;
        private ControlContainer state;
    }

    /**
     * 학습/평가 데이터 컨테이너 (train, test)
     */
    @Data
    public static class DataContainer {
        private String path;
        private long dataCount;
        private long dataBytes;
        private List<ParameterSet> parameterSets = new ArrayList<>();
    }

    /**
     * 센서 파라미터 조합(최적화 반복) 단위 데이터 컨테이너
     */
    @Data
    public static class ParameterSet {
        private String parameterId;
        private String path;
        /** 저장된 데이터 건수 (cni) */
        private long dataCount;
        /** 저장된 데이터 크기 (cbs, bytes) */
        private long dataBytes;
        /** 컨테이너 최대 저장 크기 (mbs, bytes) */
        private long maxBytes;
        private String createdAt;
    }

    /**
     * 센서 제어/상태 컨테이너 (target, state)
     */
    @Data
    public static class ControlContainer {
        private String path;
        /** 누적 메시지 건수 (cni) */
        private long messageCount;
        /** 가장 최근 메시지 내용 (target: 제어 명령, state: 센서 상태) */
        private Object latestValue;
        private String latestAt;
        private List<Subscription> subscriptions = new ArrayList<>();
    }

    @Data
    public static class Subscription {
        private String name;
        private String path;
        /** 알림 전달 주소 (nu) */
        private List<String> notificationUri = new ArrayList<>();
    }
}
