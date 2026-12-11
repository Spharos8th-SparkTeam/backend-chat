package com.spark.backend_chat.common.config;

import com.spark.backend_chat.common.auth.LoginMember;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SwaggerConfig {

    public static final String MEMBER_UUID_AUTH = "memberUuidHeader";

    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("backend-chat")
                        .description("채팅 REST는 Gateway가 검증한 "
                                + LoginMember.MEMBER_UUID_HEADER
                                + "로 회원을 식별한다. "
                                + "Swagger Authorize에 회원 UUID 문자열만 넣으면 각 API 요청 헤더에 붙는다. "
                                + "JWT Bearer가 아니다.")
                        .version("v1"))
                .components(new Components().addSecuritySchemes(
                        MEMBER_UUID_AUTH,
                        new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name(LoginMember.MEMBER_UUID_HEADER)
                                .description("테스트용 회원 UUID. Authorize에 UUID만 넣는다 (Bearer 접두어 없음).")))
                .addSecurityItem(new SecurityRequirement().addList(MEMBER_UUID_AUTH));
    }
}
