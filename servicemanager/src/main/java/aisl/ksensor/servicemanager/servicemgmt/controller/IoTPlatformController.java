package aisl.ksensor.servicemanager.servicemgmt.controller;

import aisl.ksensor.servicemanager.common.code.ServiceManagerCode.ErrorCode;
import aisl.ksensor.servicemanager.common.exception.IoTPlatformException;
import aisl.ksensor.servicemanager.dataresource.data.dto.IoTPlatformStatusDTO;
import aisl.ksensor.servicemanager.dataresource.data.dto.ServiceResourceStatusDTO;
import aisl.ksensor.servicemanager.dataresource.service.IoTPlatformService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@Tag(name = "IoT 플랫폼 연동", description = "IoT 플랫폼(Mobius) 연동 운영 관련 API")
@RestController
@Slf4j
public class IoTPlatformController {

    @Autowired
    IoTPlatformService ioTPlatformService;

    /**
     * check IoT Platform(Mobius) status
     * @return 200 (UP, DEGRADED) / 503 (DOWN)
     */
    @Operation(summary = "IoT 플랫폼 연동 상태 점검", description = "CSEBase 조회 및 MQTT 브로커 접속 여부로 IoT 플랫폼(Mobius) 연동 상태를 점검하는 메서드")
    @GetMapping("/iotplatform/status")
    public Mono<ResponseEntity<IoTPlatformStatusDTO>> getIoTPlatformStatus() {
        log.info("IoT Platform status check request");

        return ioTPlatformService.checkStatus()
                .map(status -> {
                    HttpStatus httpStatus = IoTPlatformStatusDTO.STATUS_DOWN.equals(status.getStatus())
                            ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK;
                    return ResponseEntity.status(httpStatus).body(status);
                });
    }

    /**
     * retrieve service resources and data collection status
     * @param serviceId service id (AE resource name)
     * @return 200 / 400 (invalid service id) / 404 (not exist) / 502 (IoT Platform error)
     */
    @Operation(summary = "서비스 리소스 및 학습 데이터 수집 현황 조회", description = "IoT 플랫폼(Mobius)의 서비스 하위 리소스를 탐색하여 센서별 학습 데이터 수집 현황을 조회하는 메서드")
    @GetMapping("/iotplatform/resources/{serviceId}")
    public Mono<ResponseEntity<ServiceResourceStatusDTO>> getServiceResourceStatus(@PathVariable("serviceId") String serviceId) {
        log.info("Service resource status request: {}", serviceId);

        return ioTPlatformService.retrieveServiceResourceStatus(serviceId)
                .map(ResponseEntity::ok)
                .onErrorMap(IoTPlatformException.class, this::toResponseStatusException);
    }

    private ResponseStatusException toResponseStatusException(IoTPlatformException e) {
        HttpStatus httpStatus;
        if (ErrorCode.NOT_EXIST_ENTITY.getCode().equals(e.getErrorCode())) {
            httpStatus = HttpStatus.NOT_FOUND;
        } else if (ErrorCode.INVALID_PARAMETER.getCode().equals(e.getErrorCode())) {
            httpStatus = HttpStatus.BAD_REQUEST;
        } else {
            httpStatus = HttpStatus.BAD_GATEWAY;
        }
        return new ResponseStatusException(httpStatus, e.getMessage(), e);
    }
}
