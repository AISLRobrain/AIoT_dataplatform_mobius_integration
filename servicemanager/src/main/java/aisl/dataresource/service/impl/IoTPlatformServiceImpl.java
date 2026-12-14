package aisl.ksensor.servicemanager.dataresource.service.impl;

import aisl.ksensor.servicemanager.common.code.ServiceManagerCode.DataResourceCode;
import aisl.ksensor.servicemanager.common.transfer.http.data.dto.HttpResponseDTO;
import aisl.ksensor.servicemanager.common.transfer.http.service.HttpRequest;
import aisl.ksensor.servicemanager.dataresource.data.dto.IoTPlatformStatusDTO;
import aisl.ksensor.servicemanager.dataresource.service.IoTPlatformService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class IoTPlatformServiceImpl implements IoTPlatformService {

    /** 본 플랫폼이 IoT 플랫폼에 생성하는 리소스 타입: AE(2), CNT(3), CIN(4), SUB(23) */
    private static final List<Integer> REQUIRED_RESOURCE_TYPES = List.of(2, 3, 4, 23);

    @Value("${url.iotplatform.http}")
    private String IOTPLATFORMCSEBASEURL;

    @Value("${url.iotplatform.mqtt}")
    private String IOTPLATFORMMQTTURL;

    @Value("${iotplatform.mqtt.port:1883}")
    private int IOTPLATFORMMQTTPORT;

    @Value("${iotplatform.status.timeout:5000}")
    private int STATUSTIMEOUT;

    @Autowired
    private HttpRequest httpRequest;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public Mono<IoTPlatformStatusDTO> checkStatus() {
        IoTPlatformStatusDTO statusDTO = new IoTPlatformStatusDTO();
        statusDTO.setCheckedAt(LocalDateTime.now());

        return Mono.zip(checkCseBase(statusDTO), checkMqttBroker())
                .map(result -> {
                    IoTPlatformStatusDTO.HttpStatus httpStatus = result.getT1();
                    IoTPlatformStatusDTO.MqttStatus mqttStatus = result.getT2();
                    statusDTO.setHttp(httpStatus);
                    statusDTO.setMqtt(mqttStatus);
                    statusDTO.setStatus(decideStatus(statusDTO));
                    log.info("IoT Platform status: {} (http={}, mqtt={})",
                            statusDTO.getStatus(), httpStatus.isReachable(), mqttStatus.isReachable());
                    return statusDTO;
                });
    }

    /**
     * CSEBase 리소스를 조회하여 oneM2M HTTP 바인딩 상태를 점검하고, 조회에 성공하면 CSE 정보를 채운다.
     */
    private Mono<IoTPlatformStatusDTO.HttpStatus> checkCseBase(IoTPlatformStatusDTO statusDTO) {
        String cseBaseUrl = IOTPLATFORMCSEBASEURL + DataResourceCode.IOTPLATFORM_CSEBASE_ENDPOINT.getCode();

        IoTPlatformStatusDTO.HttpStatus httpStatus = new IoTPlatformStatusDTO.HttpStatus();
        httpStatus.setUrl(cseBaseUrl);

        long startTime = System.currentTimeMillis();

        return httpRequest.httpExchangeRequest(HttpMethod.GET, cseBaseUrl, null, createRetrieveHeaders())
                .timeout(Duration.ofMillis(STATUSTIMEOUT))
                .map(response -> {
                    httpStatus.setResponseTimeMs(System.currentTimeMillis() - startTime);
                    httpStatus.setStatusCode(response.getStatusCode());
                    httpStatus.setResponseStatusCode(response.getHeader("X-M2M-RSC"));

                    if (!response.isSuccessful()) {
                        httpStatus.setReachable(false);
                        httpStatus.setMessage(response.getBody());
                        return httpStatus;
                    }

                    IoTPlatformStatusDTO.CseInformation cseInformation = parseCseBase(response);
                    if (cseInformation == null) {
                        httpStatus.setReachable(false);
                        httpStatus.setMessage("CSEBase(m2m:cb) resource is not found in the response");
                        return httpStatus;
                    }

                    httpStatus.setReachable(true);
                    statusDTO.setCse(cseInformation);
                    return httpStatus;
                })
                .onErrorResume(e -> {
                    httpStatus.setResponseTimeMs(System.currentTimeMillis() - startTime);
                    httpStatus.setReachable(false);
                    httpStatus.setMessage(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                    return Mono.just(httpStatus);
                });
    }

    private IoTPlatformStatusDTO.CseInformation parseCseBase(HttpResponseDTO response) {
        try {
            JsonNode cseBase = objectMapper.readTree(response.getBody()).get("m2m:cb");
            if (cseBase == null) {
                return null;
            }

            IoTPlatformStatusDTO.CseInformation cseInformation = new IoTPlatformStatusDTO.CseInformation();
            cseInformation.setName(cseBase.path("rn").asText(null));
            cseInformation.setCseId(cseBase.path("csi").asText(null));
            cseInformation.setResourceId(cseBase.path("ri").asText(null));

            List<String> supportedReleaseVersions = new ArrayList<>();
            cseBase.path("srv").forEach(version -> supportedReleaseVersions.add(version.asText()));
            cseInformation.setSupportedReleaseVersions(supportedReleaseVersions);

            List<Integer> supportedResourceTypes = new ArrayList<>();
            cseBase.path("srt").forEach(type -> supportedResourceTypes.add(type.asInt()));
            cseInformation.setSupportedResourceTypes(supportedResourceTypes);

            List<Integer> unsupportedRequiredResourceTypes = new ArrayList<>();
            for (Integer requiredType : REQUIRED_RESOURCE_TYPES) {
                if (!supportedResourceTypes.contains(requiredType)) {
                    unsupportedRequiredResourceTypes.add(requiredType);
                }
            }
            cseInformation.setUnsupportedRequiredResourceTypes(unsupportedRequiredResourceTypes);

            List<String> pointOfAccess = new ArrayList<>();
            cseBase.path("poa").forEach(poa -> pointOfAccess.add(poa.asText()));
            cseInformation.setPointOfAccess(pointOfAccess);

            return cseInformation;
        } catch (Exception e) {
            log.error("CSEBase response parsing error: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 구독 알림 전달용 MQTT 브로커에 TCP 접속이 가능한지 점검한다.
     */
    private Mono<IoTPlatformStatusDTO.MqttStatus> checkMqttBroker() {
        return Mono.fromCallable(() -> {
            IoTPlatformStatusDTO.MqttStatus mqttStatus = new IoTPlatformStatusDTO.MqttStatus();
            long startTime = System.currentTimeMillis();

            try {
                URI mqttUri = URI.create(IOTPLATFORMMQTTURL);
                mqttStatus.setHost(mqttUri.getHost());
                mqttStatus.setPort(mqttUri.getPort() > 0 ? mqttUri.getPort() : IOTPLATFORMMQTTPORT);

                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(mqttStatus.getHost(), mqttStatus.getPort()), STATUSTIMEOUT);
                    mqttStatus.setReachable(true);
                }
            } catch (Exception e) {
                mqttStatus.setReachable(false);
                mqttStatus.setMessage(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }

            mqttStatus.setResponseTimeMs(System.currentTimeMillis() - startTime);
            return mqttStatus;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private String decideStatus(IoTPlatformStatusDTO statusDTO) {
        if (!statusDTO.getHttp().isReachable()) {
            return IoTPlatformStatusDTO.STATUS_DOWN;
        }

        boolean requiredResourceTypesSupported = statusDTO.getCse() != null
                && statusDTO.getCse().getUnsupportedRequiredResourceTypes().isEmpty();

        if (!statusDTO.getMqtt().isReachable() || !requiredResourceTypesSupported) {
            return IoTPlatformStatusDTO.STATUS_DEGRADED;
        }

        return IoTPlatformStatusDTO.STATUS_UP;
    }

    private Map<String, String> createRetrieveHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept", DataResourceCode.ACCEPT_HEADERVALUE.getCode());
        headers.put("X-M2M-RI", DataResourceCode.X_M2M_RI_HEADERVALUE.getCode());
        headers.put("X-M2M-Origin", DataResourceCode.X_M2M_ORIGIN_HEADERVALUE.getCode());
        return headers;
    }
}
