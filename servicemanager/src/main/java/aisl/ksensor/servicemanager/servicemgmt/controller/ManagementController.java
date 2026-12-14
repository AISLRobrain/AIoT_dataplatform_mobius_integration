package aisl.ksensor.servicemanager.servicemgmt.controller;

import aisl.ksensor.servicemanager.dataresource.data.dto.DatasetDTO;
import aisl.ksensor.servicemanager.common.exception.IoTPlatformException;
import aisl.ksensor.servicemanager.dataresource.service.DataResourceService;
import aisl.ksensor.servicemanager.dataresource.service.IoTPlatformService;
import aisl.ksensor.servicemanager.servicemgmt.data.dto.EAIEngineRunRequestDTO;
import aisl.ksensor.servicemanager.common.data.dto.OptimizationParameters;
import aisl.ksensor.servicemanager.servicemgmt.data.dto.ServiceReleaseResultDTO;
import aisl.ksensor.servicemanager.servicemgmt.data.dto.ServiceSetupRequestDTO;
import aisl.ksensor.servicemanager.servicemgmt.service.ManagementService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@Tag(name = "최적화 서비스", description = "최적화 서비스 관련 API")
@RestController
@Slf4j
public class ManagementController {


    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    ManagementService managementService;

    @Autowired
    DataResourceService dataResourceService;

    @Autowired
    IoTPlatformService ioTPlatformService;

    /**
     * create dataModel
     * @param request HttpServletRequest
     * @param response HttpServletResponse
     * @param serviceRequestDTO create dataModel data
     * @throws Exception create error
     */
    @Operation(summary = "서비스 등록 및 프로비저닝", description = "서비스 등록 및 프로비저닝 메서드")
    @PostMapping("/setup")
    public @ResponseBody void setupService(HttpServletRequest request,
                                                HttpServletResponse response,
                                                @RequestBody ServiceSetupRequestDTO serviceRequestDTO) throws Exception {
        log.info("SetupOptimization Request msg: '{}'", serviceRequestDTO);

        // 1. Validation
        // TODO: Essential Value Check
        String retrieveServiceId = serviceRequestDTO.getServiceId();
        if (!ioTPlatformService.isValidResourceName(retrieveServiceId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Service ID");
        }

        // 2. Duplicate Check
        if (managementService.existsService(retrieveServiceId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Duplicate Service ID");
        }

        managementService.setupService(serviceRequestDTO).subscribe();
    }

    /**
     * provisioning
     * @param request
     * @param response
     * @param engineType
     * @param engineRunRequestDTO
     * @throws Exception
     */
    @Operation(summary = "엔진 run", description = "엔진 run 메서드")
    @PostMapping("/run/{serviceType}")
    public @ResponseBody void runOptimization(HttpServletRequest request,
                                              HttpServletResponse response,
                                              @PathVariable("serviceType") String engineType,
                                              @RequestBody EAIEngineRunRequestDTO engineRunRequestDTO) throws Exception {

        log.info("Run Request Engine Type: {}", engineType);
        log.info("RunOptimization Request msg= '{}'", engineRunRequestDTO);

        boolean sendMessageResponse = managementService.runService(engineRunRequestDTO.getServiceId(), engineType);
    }

    @PostMapping("/update/parameters")
    public @ResponseBody void updateParameters(HttpServletRequest request,
                                               HttpServletResponse response,
                                               @RequestBody OptimizationParameters optimizationDTO) throws Exception {

        log.info("Update Parameter Request {}", optimizationDTO);

        managementService.updateOptimizationParameters(optimizationDTO);
    }

    /**
     * release service
     * @param serviceId service id
     * @return 200 / 400 (invalid service id) / 404 (not exist) / 502 (IoT Platform error)
     */
    @Operation(summary = "서비스 해제 및 리소스 회수", description = "IoT 플랫폼(Mobius)의 서비스 리소스와 서비스 메타데이터를 삭제하는 메서드")
    @DeleteMapping("/setup/{serviceId}")
    public Mono<ResponseEntity<ServiceReleaseResultDTO>> releaseService(@PathVariable("serviceId") String serviceId) {

        log.info("ReleaseService Request serviceId: '{}'", serviceId);

        if (!ioTPlatformService.isValidResourceName(serviceId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Service ID");
        }

        return managementService.deleteService(serviceId)
                .map(releaseResult -> {
                    if (!releaseResult.isIoTPlatformResourceDeleted() && !releaseResult.isMetadataDeleted()) {
                        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(releaseResult);
                    }
                    return ResponseEntity.ok(releaseResult);
                })
                .onErrorMap(IoTPlatformException.class, e -> new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage(), e));
    }

    @PostMapping("/testapi")
    public @ResponseBody void testapi(HttpServletRequest request,
                                               HttpServletResponse response,
                                               @RequestBody DatasetDTO datasetDTO) throws Exception {

        log.info("{}", datasetDTO);

        dataResourceService.postDataset(datasetDTO.getId(), datasetDTO.getDataModelId()).subscribe();


    }

//    /**
//     * provisioning
//     * @param request
//     * @param response
//     * @param sensorControllerRunDTO
//     * @throws Exception
//     */
//    @Operation(summary = "센서 run", description = "센서 run 메서드")
//    @PostMapping("/run/sensor")
//    public @ResponseBody void runSensor(HttpServletRequest request,
//                                              HttpServletResponse response,
//                                              @RequestBody SensorControllerRunDTO sensorControllerRunDTO) throws Exception {
//
//        log.info("RunSensor Request msg= '{}'", sensorControllerRunDTO);
//    }
}
