package aisl.ksensor.servicemanager.servicemgmt.controller;

import aisl.ksensor.servicemanager.dataresource.data.dto.IoTPlatformStatusDTO;
import aisl.ksensor.servicemanager.dataresource.service.IoTPlatformService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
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
}
