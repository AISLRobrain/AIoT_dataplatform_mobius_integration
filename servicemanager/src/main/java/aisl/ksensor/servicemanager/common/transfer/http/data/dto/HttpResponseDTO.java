package aisl.ksensor.servicemanager.common.transfer.http.data.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * HTTP 응답 상태 코드, 본문, 헤더를 함께 전달하기 위한 DTO
 * (4xx/5xx 응답도 예외로 바꾸지 않고 호출 측에서 상태 코드로 분기할 때 사용)
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class HttpResponseDTO {

    private int statusCode;
    private String body;
    private Map<String, String> headers;

    public boolean isSuccessful() {
        return statusCode >= 200 && statusCode < 300;
    }

    /**
     * 헤더 조회 (헤더 이름은 대소문자를 구분하지 않는다)
     */
    public String getHeader(String name) {
        if (headers == null || name == null) {
            return null;
        }
        for (Map.Entry<String, String> header : headers.entrySet()) {
            if (name.equalsIgnoreCase(header.getKey())) {
                return header.getValue();
            }
        }
        return null;
    }
}
