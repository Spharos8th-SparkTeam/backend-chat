package com.spark.backend_chat.common.client;

import com.spark.backend_chat.common.error.BusinessException;
import com.spark.backend_chat.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Component
public class HttpProductClient implements ProductClient {

    private final RestClient restClient;

    // absolute 로컬 URL(localhost/127.0.0.1)은 @LoadBalanced 가 host를 서비스명으로 해석한다.
    // 그 외(http://backend-product 등)는 LoadBalanced Builder로 Eureka 해석을 유지한다.
    public HttpProductClient(
            @Qualifier("loadBalancedRestClientBuilder") RestClient.Builder loadBalancedRestClientBuilder,
            @Value("${clients.product-base-url}") String baseUrl) {
        if (isDirectHostUrl(baseUrl)) {
            this.restClient = RestClient.builder().baseUrl(baseUrl).build();
        } else {
            this.restClient = loadBalancedRestClientBuilder.baseUrl(baseUrl).build();
        }
    }

    static boolean isDirectHostUrl(String baseUrl) {
        try {
            String host = URI.create(baseUrl).getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            String normalized = host.trim().toLowerCase();
            return "localhost".equals(normalized) || "127.0.0.1".equals(normalized);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            return false;
        }
    }

    @Override
    public ProductSnapshot getProduct(UUID productId) {
        try {
            ProductDetail body = restClient.get()
                    .uri("/api/v1/products/{productId}", productId)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> {
                        throw new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED);
                    })
                    .body(ProductDetail.class);
            if (body == null || body.productUuid() == null || body.sellerUuid() == null || body.price() == null) {
                throw new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED);
            }
            if (body.title() == null || body.title().isBlank()) {
                throw new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED);
            }
            return new ProductSnapshot(
                    body.productUuid(),
                    body.title(),
                    body.price(),
                    body.sellerUuid(),
                    body.status(),
                    thumbnail(body.medias())
            );
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.PRODUCT_LOOKUP_FAILED);
        }
    }

    private String thumbnail(List<ProductMedia> medias) {
        if (medias == null) {
            return null;
        }
        return medias.stream()
                .filter(media -> media.fileName() != null && !media.fileName().isBlank())
                .min(Comparator.comparingInt(media -> media.sortOrder() == null ? Integer.MAX_VALUE : media.sortOrder()))
                .map(ProductMedia::fileName)
                .orElse(null);
    }

    private record ProductDetail(
            UUID productUuid,
            String title,
            BigDecimal price,
            String status,
            UUID sellerUuid,
            List<ProductMedia> medias
    ) {
    }

    private record ProductMedia(String fileName, Integer sortOrder) {
    }
}
