package aisl.ksensor.servicemanager.dataresource.data.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * IoT 플랫폼(Mobius) 연동 상태 점검 결과
 */
@Data
public class IoTPlatformStatusDTO {

    /** HTTP(oneM2M 요청), MQTT(구독 알림) 모두 정상 */
    public static final String STATUS_UP = "UP";
    /** 리소스 요청은 가능하지만 알림 전달 또는 필수 리소스 타입 지원에 문제가 있음 */
    public static final String STATUS_DEGRADED = "DEGRADED";
    /** CSEBase 조회 실패 (IoT 플랫폼 사용 불가) */
    public static final String STATUS_DOWN = "DOWN";

    private String status;
    private LocalDateTime checkedAt;
    private HttpStatus http;
    private CseInformation cse;
    private MqttStatus mqtt;

    /**
     * oneM2M HTTP 바인딩 점검 결과 (CSEBase 조회)
     */
    @Data
    public static class HttpStatus {
        private String url;
        private boolean reachable;
        private Integer statusCode;
        /** oneM2M 응답 상태 코드 (X-M2M-RSC) */
        private String responseStatusCode;
        private Long responseTimeMs;
        private String message;
    }

    /**
     * CSEBase 리소스 정보
     */
    @Data
    public static class CseInformation {
        private String name;
        private String cseId;
        private String resourceId;
        /** 지원 릴리스 버전 (srv) */
        private List<String> supportedReleaseVersions;
        /** 지원 리소스 타입 (srt) */
        private List<Integer> supportedResourceTypes;
        /** 본 플랫폼이 사용하는 리소스 타입(AE, CNT, CIN, SUB) 중 CSE 가 지원하지 않는 타입 */
        private List<Integer> unsupportedRequiredResourceTypes;
        private List<String> pointOfAccess;
    }

    /**
     * 구독 알림 전달용 MQTT 브로커 점검 결과 (TCP 접속 가능 여부)
     */
    @Data
    public static class MqttStatus {
        private String host;
        private int port;
        private boolean reachable;
        private Long responseTimeMs;
        private String message;
    }
}
