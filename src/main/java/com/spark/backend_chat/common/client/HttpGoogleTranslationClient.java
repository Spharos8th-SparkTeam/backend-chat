package com.spark.backend_chat.common.client;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

@Component
public class HttpGoogleTranslationClient implements TranslationClient {

    private final RestClient restClient;
    private final String apiKey;

    @Autowired
    public HttpGoogleTranslationClient(
            @Value("${clients.google-translate.base-url}") String baseUrl,
            @Value("${clients.google-translate.api-key:}") String apiKey
    ) {
        // 외부 Google API는 Eureka 로드밸런서를 타면 안 된다
        this(RestClient.builder().baseUrl(baseUrl).build(), apiKey);
    }

    // 테스트용. Spring 주입 후보에서 제외하려면 public @Autowired 생성자가 반드시 있어야 한다
    HttpGoogleTranslationClient(RestClient restClient, String apiKey) {
        this.restClient = restClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    @Override
    public String translate(String text, String targetLanguage) {
        if (apiKey.isBlank()) {
            throw new BusinessException(ErrorCode.TRANSLATION_FAILED);
        }
        try {
            GoogleTranslateResponse body = restClient.post()
                    .uri(uriBuilder -> uriBuilder
                            .path("/language/translate/v2")
                            .queryParam("key", apiKey)
                            .build())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new GoogleTranslateRequest(text, targetLanguage, "text"))
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw new BusinessException(ErrorCode.TRANSLATION_FAILED);
                    })
                    .body(GoogleTranslateResponse.class);
            if (body == null
                    || body.data() == null
                    || body.data().translations() == null
                    || body.data().translations().isEmpty()) {
                throw new BusinessException(ErrorCode.TRANSLATION_FAILED);
            }
            String translated = body.data().translations().get(0).translatedText();
            if (translated == null || translated.isBlank()) {
                throw new BusinessException(ErrorCode.TRANSLATION_FAILED);
            }
            return translated;
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.TRANSLATION_FAILED);
        }
    }

    private record GoogleTranslateRequest(String q, String target, String format) {
    }

    private record GoogleTranslateResponse(GoogleTranslateData data) {
    }

    private record GoogleTranslateData(List<GoogleTranslateItem> translations) {
    }

    private record GoogleTranslateItem(String translatedText, String detectedSourceLanguage) {
    }
}
