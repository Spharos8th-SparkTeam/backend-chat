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
    public static final String INTERNAL_TOKEN_AUTH = "internalTokenHeader";

    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("backend-chat")
                        .description("채팅 REST는 Gateway가 붙이는 "
                                + LoginMember.MEMBER_UUID_HEADER
                                + " + "
                                + LoginMember.INTERNAL_TOKEN_HEADER
                                + " 로 회원을 식별한다. "
                                + "Swagger 직접 호출 시 Authorize에 둘 다 넣는다. "
                                + "내부 토큰 subject는 회원 UUID와 같아야 한다. "
                                + "로그인 JWT Bearer가 아니다.")
                        .version("v1"))
                .components(new Components()
                        .addSecuritySchemes(
                                MEMBER_UUID_AUTH,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.APIKEY)
                                        .in(SecurityScheme.In.HEADER)
                                        .name(LoginMember.MEMBER_UUID_HEADER)
                                        .description("테스트용 회원 UUID. Authorize에 UUID만 넣는다."))
                        .addSecuritySchemes(
                                INTERNAL_TOKEN_AUTH,
                                new SecurityScheme()
                                        .type(SecurityScheme.Type.APIKEY)
                                        .in(SecurityScheme.In.HEADER)
                                        .name(LoginMember.INTERNAL_TOKEN_HEADER)
                                        .description("Gateway 내부 서명 JWT. subject=회원 UUID. "
                                                + "로컬 시크릿은 chat LoginMember LOCAL_INTERNAL_SECRET과 같아야 한다.")))
                .addSecurityItem(new SecurityRequirement()
                        .addList(MEMBER_UUID_AUTH)
                        .addList(INTERNAL_TOKEN_AUTH));
    }
}
