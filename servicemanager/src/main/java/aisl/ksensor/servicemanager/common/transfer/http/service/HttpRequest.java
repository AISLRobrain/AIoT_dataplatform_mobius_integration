package aisl.ksensor.servicemanager.common.transfer.http.service;

import aisl.ksensor.servicemanager.common.transfer.http.data.dto.HttpResponseDTO;
import org.springframework.http.HttpMethod;
import reactor.core.publisher.Mono;

import java.util.Map;

public interface HttpRequest {

    public Mono<String> httpPostRequest(String uri, String body, Map<String, String> headers);

    public Mono<String> httpGetRequest(String uri, Map<String, String> headers);

    /**
     * 응답 상태 코드와 헤더가 필요한 요청에 사용한다.
     * 4xx/5xx 응답은 예외가 아닌 HttpResponseDTO 로 반환하며, 연결 실패 등 전송 오류만 HttpException 으로 전달한다.
     */
    public Mono<HttpResponseDTO> httpExchangeRequest(HttpMethod method, String uri, String body, Map<String, String> headers);
}
