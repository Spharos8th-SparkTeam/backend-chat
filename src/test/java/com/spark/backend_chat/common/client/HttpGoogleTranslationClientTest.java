package com.spark.backend_chat.common.client;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpGoogleTranslationClientTest {

    @Test
    void translate_sendsApiKeyHeaderWithoutQuery() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://translation.googleapis.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://translation.googleapis.com/language/translate/v2"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-key"))
                .andRespond(withSuccess(
                        "{\"data\":{\"translations\":[{\"translatedText\":\"Hello\",\"detectedSourceLanguage\":\"ko\"}]}}",
                        MediaType.APPLICATION_JSON
                ));

        HttpGoogleTranslationClient client = new HttpGoogleTranslationClient(builder.build(), "test-key");

        assertThat(client.translate("안녕하세요", "en")).isEqualTo("Hello");
        server.verify();
    }

    @Test
    void translate_requiresApiKey() {
        HttpGoogleTranslationClient client = new HttpGoogleTranslationClient(
                RestClient.builder().baseUrl("https://translation.googleapis.com").build(),
                " "
        );

        assertThatThrownBy(() -> client.translate("hi", "ko"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.TRANSLATION_FAILED);
    }

    @Test
    void translate_mapsHttpError() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://translation.googleapis.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://translation.googleapis.com/language/translate/v2"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-key"))
                .andRespond(withServerError());

        HttpGoogleTranslationClient client = new HttpGoogleTranslationClient(builder.build(), "test-key");

        assertThatThrownBy(() -> client.translate("hi", "ko"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.TRANSLATION_FAILED);
        server.verify();
    }
}
