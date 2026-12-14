package aisl.ksensor.servicemanager.dataresource.service.impl;

import aisl.ksensor.servicemanager.common.code.ServiceManagerCode.DataResourceCode;
import aisl.ksensor.servicemanager.common.code.ServiceManagerCode.ErrorCode;
import aisl.ksensor.servicemanager.common.exception.HttpException;
import aisl.ksensor.servicemanager.common.exception.IoTPlatformException;
import aisl.ksensor.servicemanager.common.transfer.http.data.dto.HttpResponseDTO;
import aisl.ksensor.servicemanager.common.transfer.http.service.HttpRequest;
import aisl.ksensor.servicemanager.dataresource.data.dto.IoTPlatformStatusDTO;
import aisl.ksensor.servicemanager.dataresource.data.dto.ServiceResourceStatusDTO;
import aisl.ksensor.servicemanager.dataresource.service.IoTPlatformService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class IoTPlatformServiceImpl implements IoTPlatformService {

    /** 본 플랫폼이 IoT 플랫폼에 생성하는 리소스 타입: AE(2), CNT(3), CIN(4), SUB(23) */
    private static final List<Integer> REQUIRED_RESOURCE_TYPES = List.of(2, 3, 4, 23);

    private static final int RESOURCE_TYPE_CNT = 3;
    private static final int RESOURCE_TYPE_SUB = 23;

    /** oneM2M 시각 표기 (UTC) */
    private static final DateTimeFormatter M2M_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");

    @Value("${url.iotplatform.http}")
    private String IOTPLATFORMCSEBASEURL;

    @Value("${url.iotplatform.mqtt}")
    private String IOTPLATFORMMQTTURL;

    @Value("${iotplatform.mqtt.port:1883}")
    private int IOTPLATFORMMQTTPORT;

    @Value("${iotplatform.status.timeout:5000}")
    private int STATUSTIMEOUT;

    @Value("${iotplatform.discovery.limit:1000}")
    private int DISCOVERYLIMIT;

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

    public Mono<ServiceResourceStatusDTO> retrieveServiceResourceStatus(String serviceId) {
        if (!isValidResourceName(serviceId)) {
            return Mono.error(new IoTPlatformException(ErrorCode.INVALID_PARAMETER, "Invalid service id: " + serviceId));
        }

        String aePath = DataResourceCode.IOTPLATFORM_CSEBASE_ENDPOINT.getCode() + "/" + serviceId;

        return retrieveResource(aePath)
                .flatMap(aeResponse -> {
                    JsonNode ae = aeResponse.path("m2m:ae");
                    if (ae.isMissingNode()) {
                        return Mono.error(new IoTPlatformException(ErrorCode.NOT_EXIST_ENTITY, "Service resource(AE) does not exist: " + aePath));
                    }

                    ServiceResourceStatusDTO statusDTO = new ServiceResourceStatusDTO();
                    statusDTO.setServiceId(serviceId);
                    statusDTO.setPath(aePath);
                    statusDTO.setAeId(ae.path("aei").asText(null));
                    statusDTO.setCreatedAt(toIsoTime(ae.path("ct").asText(null)));
                    statusDTO.setCheckedAt(LocalDateTime.now());

                    return Mono.zip(
                                    retrieveChildResources(aePath, RESOURCE_TYPE_CNT, "m2m:cnt"),
                                    retrieveChildResources(aePath, RESOURCE_TYPE_SUB, "m2m:sub"))
                            .map(children -> {
                                buildSensorResources(statusDTO, ae.path("ri").asText(), children.getT1(), children.getT2());
                                return statusDTO;
                            });
                })
                .flatMap(this::fillLatestControlMessages);
    }

    public Mono<ServiceResourceStatusDTO> deleteServiceResource(String serviceId) {
        return retrieveServiceResourceStatus(serviceId)
                .onErrorResume(IoTPlatformException.class, e -> {
                    if (ErrorCode.NOT_EXIST_ENTITY.getCode().equals(e.getErrorCode())) {
                        log.info("Service resource(AE) does not exist. Nothing to delete: {}", serviceId);
                        return Mono.empty();
                    }
                    return Mono.error(e);
                })
                .flatMap(statusDTO -> {
                    // AE 삭제 권한은 생성자(AE 자신)에게 있으므로 AE-ID 를 Origin 으로 사용한다.
                    Map<String, String> headers = createRetrieveHeaders();
                    headers.put("X-M2M-Origin", statusDTO.getAeId());

                    return requestIoTPlatform(HttpMethod.DELETE, IOTPLATFORMCSEBASEURL + statusDTO.getPath(), headers)
                            .flatMap(response -> {
                                if (!response.isSuccessful() && response.getStatusCode() != 404) {
                                    return Mono.error(new IoTPlatformException(ErrorCode.IOTPLATFORM_REQUEST_ERROR,
                                            "IoT Platform resource deletion failed (" + response.getStatusCode() + "): " + response.getBody()));
                                }
                                log.info("Service resource(AE) is deleted: {} (sensors={})",
                                        statusDTO.getPath(), statusDTO.getSummary().getSensorCount());
                                return Mono.just(statusDTO);
                            });
                });
    }

    /**
     * 탐색 결과(컨테이너, 구독)를 부모 리소스 ID(pi) 기준으로 묶어 센서별 리소스 트리를 구성한다.
     */
    private void buildSensorResources(ServiceResourceStatusDTO statusDTO, String aeResourceId,
                                      List<JsonNode> containers, List<JsonNode> subscriptions) {
        Map<String, List<JsonNode>> containersByParent = groupByParent(containers);
        Map<String, List<JsonNode>> subscriptionsByParent = groupByParent(subscriptions);

        ServiceResourceStatusDTO.Summary summary = new ServiceResourceStatusDTO.Summary();

        for (JsonNode sensorNode : containersByParent.getOrDefault(aeResourceId, List.of())) {
            ServiceResourceStatusDTO.SensorResource sensor = new ServiceResourceStatusDTO.SensorResource();
            String sensorPath = statusDTO.getPath() + "/" + sensorNode.path("rn").asText();
            sensor.setSensorId(sensorNode.path("rn").asText());
            sensor.setPath(sensorPath);

            for (JsonNode child : containersByParent.getOrDefault(sensorNode.path("ri").asText(), List.of())) {
                String childName = child.path("rn").asText();
                String childPath = sensorPath + "/" + childName;

                if (DataResourceCode.TRAINCNT.getCode().equals(childName)) {
                    sensor.setTrain(buildDataContainer(child, childPath, containersByParent));
                } else if (DataResourceCode.TESTCNT.getCode().equals(childName)) {
                    sensor.setTest(buildDataContainer(child, childPath, containersByParent));
                } else if (DataResourceCode.TARGETCNT.getCode().equals(childName)) {
                    sensor.setTarget(buildControlContainer(child, childPath, subscriptionsByParent));
                } else if (DataResourceCode.STATECNT.getCode().equals(childName)) {
                    sensor.setState(buildControlContainer(child, childPath, subscriptionsByParent));
                }
            }

            if (sensor.getTrain() != null) {
                summary.setTrainDataCount(summary.getTrainDataCount() + sensor.getTrain().getDataCount());
                summary.setDataBytes(summary.getDataBytes() + sensor.getTrain().getDataBytes());
            }
            if (sensor.getTest() != null) {
                summary.setTestDataCount(summary.getTestDataCount() + sensor.getTest().getDataCount());
                summary.setDataBytes(summary.getDataBytes() + sensor.getTest().getDataBytes());
            }

            statusDTO.getSensors().add(sensor);
        }

        summary.setSensorCount(statusDTO.getSensors().size());
        statusDTO.setSummary(summary);
    }

    private ServiceResourceStatusDTO.DataContainer buildDataContainer(JsonNode container, String containerPath,
                                                                      Map<String, List<JsonNode>> containersByParent) {
        ServiceResourceStatusDTO.DataContainer dataContainer = new ServiceResourceStatusDTO.DataContainer();
        dataContainer.setPath(containerPath);
        dataContainer.setDataCount(container.path("cni").asLong());
        dataContainer.setDataBytes(container.path("cbs").asLong());

        for (JsonNode parameterNode : containersByParent.getOrDefault(container.path("ri").asText(), List.of())) {
            ServiceResourceStatusDTO.ParameterSet parameterSet = new ServiceResourceStatusDTO.ParameterSet();
            parameterSet.setParameterId(parameterNode.path("rn").asText());
            parameterSet.setPath(containerPath + "/" + parameterNode.path("rn").asText());
            parameterSet.setDataCount(parameterNode.path("cni").asLong());
            parameterSet.setDataBytes(parameterNode.path("cbs").asLong());
            parameterSet.setMaxBytes(parameterNode.path("mbs").asLong());
            parameterSet.setCreatedAt(toIsoTime(parameterNode.path("ct").asText(null)));

            dataContainer.getParameterSets().add(parameterSet);
            dataContainer.setDataCount(dataContainer.getDataCount() + parameterSet.getDataCount());
            dataContainer.setDataBytes(dataContainer.getDataBytes() + parameterSet.getDataBytes());
        }

        return dataContainer;
    }

    private ServiceResourceStatusDTO.ControlContainer buildControlContainer(JsonNode container, String containerPath,
                                                                            Map<String, List<JsonNode>> subscriptionsByParent) {
        ServiceResourceStatusDTO.ControlContainer controlContainer = new ServiceResourceStatusDTO.ControlContainer();
        controlContainer.setPath(containerPath);
        controlContainer.setMessageCount(container.path("cni").asLong());

        for (JsonNode subscriptionNode : subscriptionsByParent.getOrDefault(container.path("ri").asText(), List.of())) {
            ServiceResourceStatusDTO.Subscription subscription = new ServiceResourceStatusDTO.Subscription();
            subscription.setName(subscriptionNode.path("rn").asText());
            subscription.setPath(containerPath + "/" + subscriptionNode.path("rn").asText());
            subscriptionNode.path("nu").forEach(nu -> subscription.getNotificationUri().add(nu.asText()));
            controlContainer.getSubscriptions().add(subscription);
        }

        return controlContainer;
    }

    /**
     * 메시지가 있는 target/state 컨테이너의 최신 contentInstance(la)를 조회하여 최근 제어 명령과 센서 상태를 채운다.
     */
    private Mono<ServiceResourceStatusDTO> fillLatestControlMessages(ServiceResourceStatusDTO statusDTO) {
        List<ServiceResourceStatusDTO.ControlContainer> controlContainers = new ArrayList<>();
        for (ServiceResourceStatusDTO.SensorResource sensor : statusDTO.getSensors()) {
            if (sensor.getTarget() != null && sensor.getTarget().getMessageCount() > 0) {
                controlContainers.add(sensor.getTarget());
            }
            if (sensor.getState() != null && sensor.getState().getMessageCount() > 0) {
                controlContainers.add(sensor.getState());
            }
        }

        return Flux.fromIterable(controlContainers)
                .concatMap(controlContainer -> retrieveResource(controlContainer.getPath() + "/la")
                        .doOnNext(latest -> {
                            JsonNode contentInstance = latest.path("m2m:cin");
                            controlContainer.setLatestValue(objectMapper.convertValue(contentInstance.path("con"), Object.class));
                            controlContainer.setLatestAt(toIsoTime(contentInstance.path("ct").asText(null)));
                        })
                        .onErrorResume(IoTPlatformException.class, e -> {
                            log.warn("Latest message is not available: {} ({})", controlContainer.getPath(), e.getMessage());
                            return Mono.empty();
                        }))
                .then(Mono.just(statusDTO));
    }

    /**
     * 리소스 단건 조회
     */
    private Mono<JsonNode> retrieveResource(String resourcePath) {
        return requestIoTPlatform(HttpMethod.GET, IOTPLATFORMCSEBASEURL + resourcePath, createRetrieveHeaders())
                .flatMap(response -> toJson(response, resourcePath));
    }

    /**
     * 하위 리소스 조회 (rcn=4, 지정한 리소스 타입만)
     * 결과가 잘린 경우(X-M2M-CTS) 다음 오프셋(X-M2M-CTO)부터 이어서 조회한다.
     */
    private Mono<List<JsonNode>> retrieveChildResources(String resourcePath, int resourceType, String resourceKey) {
        List<JsonNode> resources = new ArrayList<>();
        return retrieveChildResourcePage(resourcePath, resourceType, resourceKey, 0, resources)
                .thenReturn(resources);
    }

    private Mono<Void> retrieveChildResourcePage(String resourcePath, int resourceType, String resourceKey,
                                                 int offset, List<JsonNode> resources) {
        String url = IOTPLATFORMCSEBASEURL + resourcePath
                + "?rcn=4&ty=" + resourceType + "&lim=" + DISCOVERYLIMIT + "&ofst=" + offset;

        return requestIoTPlatform(HttpMethod.GET, url, createRetrieveHeaders())
                .flatMap(response -> toJson(response, resourcePath)
                        .flatMap(body -> {
                            JsonNode page = body.path("m2m:rsp").path(resourceKey);
                            page.forEach(resources::add);

                            String nextOffset = response.getHeader("X-M2M-CTO");
                            if (response.getHeader("X-M2M-CTS") == null || nextOffset == null || page.size() == 0) {
                                return Mono.<Void>empty();
                            }
                            return retrieveChildResourcePage(resourcePath, resourceType, resourceKey,
                                    Integer.parseInt(nextOffset.trim()), resources);
                        }));
    }

    /**
     * IoT 플랫폼 요청. 연결 실패 등 전송 오류는 IoTPlatformException 으로 변환한다.
     */
    private Mono<HttpResponseDTO> requestIoTPlatform(HttpMethod method, String url, Map<String, String> headers) {
        return httpRequest.httpExchangeRequest(method, url, null, headers)
                .onErrorMap(HttpException.class, e -> new IoTPlatformException(ErrorCode.IOTPLATFORM_REQUEST_ERROR,
                        "IoT Platform is not reachable: " + e.getMessage(), e));
    }

    private Mono<JsonNode> toJson(HttpResponseDTO response, String resourcePath) {
        if (response.getStatusCode() == 404) {
            return Mono.error(new IoTPlatformException(ErrorCode.NOT_EXIST_ENTITY, "Resource does not exist: " + resourcePath));
        }
        if (!response.isSuccessful()) {
            return Mono.error(new IoTPlatformException(ErrorCode.IOTPLATFORM_REQUEST_ERROR,
                    "IoT Platform request failed (" + response.getStatusCode() + "): " + response.getBody()));
        }
        try {
            return Mono.just(objectMapper.readTree(response.getBody()));
        } catch (Exception e) {
            return Mono.error(new IoTPlatformException(ErrorCode.RESPONSE_MESSAGE_PARSING_ERROR, e));
        }
    }

    private Map<String, List<JsonNode>> groupByParent(List<JsonNode> resources) {
        Map<String, List<JsonNode>> resourcesByParent = new HashMap<>();
        for (JsonNode resource : resources) {
            resourcesByParent.computeIfAbsent(resource.path("pi").asText(), key -> new ArrayList<>()).add(resource);
        }
        return resourcesByParent;
    }

    /**
     * 리소스 이름이 URL 경로의 한 마디로 안전한지 확인한다.
     */
    public boolean isValidResourceName(String resourceName) {
        return resourceName != null && resourceName.matches("[A-Za-z0-9._~-]{1,200}");
    }

    private String toIsoTime(String m2mTime) {
        if (m2mTime == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(m2mTime, M2M_TIME_FORMAT).atOffset(ZoneOffset.UTC).toString();
        } catch (Exception e) {
            return m2mTime;
        }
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
