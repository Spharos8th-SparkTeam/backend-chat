package com.spark.backend_chat.common.client;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.UUID;

@Component
public class HttpProductClient implements ProductClient {

    private final RestClient restClient;

    public HttpProductClient(
            RestClient restClient,
            @Value("${clients.product-base-url}") String baseUrl
    ) {
        this.restClient = restClient.mutate().baseUrl(baseUrl).build();
    }

    @Override
    public UUID getSellerId(UUID productId) {
        try {
            ProductDetail body = restClient.get()
                    .uri("/api/v1/products/{productId}", productId)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED);
                    })
                    .body(ProductDetail.class);
            if (body == null || body.sellerUuid() == null || body.sellerUuid().isBlank()) {
                throw new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED);
            }
            return UUID.fromString(body.sellerUuid());
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED);
        }
    }

    private record ProductDetail(String sellerUuid) {
    }
}
