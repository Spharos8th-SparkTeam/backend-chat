# backend-chat

ReSpark(글로벌 완구 중고거래 플랫폼)의 **채팅 서비스**입니다.

## 프로젝트 소개 및 목적

- 거래 당사자 간 채팅방·메시지 기능을 제공한다.
- 다른 서비스와는 각 서비스가 제공하는 API로만 통신한다.

## 주요 기능

- 채팅방 생성 (상품글 채팅하기, 1:1, 정지 유저 제한)
- 채팅방 목록 조회 (메시지 없는 방 미노출)
- 메시지 조회·전송 (미디어 첨부, 레이트리밋, 거래 시스템 메시지)
- 메시지 번역
- 채팅방 나가기 (soft delete)

> 채팅방·메시지·번역 API는 연동됨. 상세는 `docs/feature-spec.md`, `docs/api-spec.md`를 따른다.

## 기술 스택

| 영역 | 기술 |
| :--- | :--- |
| 언어 / 프레임워크 | Java 17, Spring Boot 4.0.10 |
| 빌드 | Gradle |
| 데이터베이스 | MongoDB, Spring Data MongoDB |
| 보안 | Gateway JWT 검증 · 서비스는 비즈니스 권한 검증 |
| API 문서 | springdoc-openapi (Swagger UI) |
| 기타 | Lombok |
| CI/CD | GitHub Actions, Docker |

## 인증/인가 역할 분담

| 역할 | 담당 |
| :--- | :--- |
| 회원 인증 및 JWT 발급 | Member Service |
| JWT 검증 및 공통 접근 제어 | Gateway |
| 비즈니스 예외 처리와 세부 권한 검증 | 각 서비스 |

## 디렉터리 구조

```
backend-chat
├── .github/workflows/
├── docs/
└── src/main/java/com/spark/backend_chat/
    ├── BackendChatApplication.java
    ├── common/
    │   ├── config/SwaggerConfig.java
    │   └── error/
    ├── room/          # 채팅방 (document, repository, CRUD)
    └── message/       # 메시지 (document, repository, api 골격)
```


## 실행 방법

### 사전 준비

- JDK 17
- MongoDB (로컬 `localhost:27017`, 데이터베이스 `respark_chat`)
- `.env.example`을 참고해 프로젝트 루트에 로컬 `.env`를 구성한다 (`spring.config.import`로 자동 로드, 없어도 기동 가능)

### 환경변수

| 변수 | 설명 |
| :--- | :--- |
| `MONGODB_URI` | MongoDB 연결 URI |
| `TEST_MONGODB_URI` | 테스트 전용 Mongo URI (미설정 시 `mongodb://localhost:27017/respark_chat_test`) |
| `SPRING_PROFILES_ACTIVE` | Spring Profile. 로컬 Eureka 등록은 `local` (`application-local.yaml`) |
| `SERVER_PORT` | 서버 포트. 미설정 시 `0`(동적). Dev/Prod Docker도 미주입이라 Eureka 등록 포트를 쓴다 |
| `PRODUCT_BASE_URL` | 상품 서비스 base URL. 로컬은 `http://localhost:8080`, 서비스명은 `http://backend-product` |
| `EUREKA_CLIENT_SERVICEURL_DEFAULTZONE` | Eureka 주소. 로컬은 `http://127.0.0.1:8761/eureka/` 권장(`localhost` LoadBalancer 이슈 회피) |
| `JWT_SECRET_BASE64` | 회원 Access Token 검증용 HS256 Secret(Base64). 회원 서비스·Gateway와 동일해야 한다 |
| `JWT_ISSUER` | Access Token iss |
| `JWT_AUDIENCE` | Access Token aud |
| `GATEWAY_INTERNAL_TOKEN_SECRET` | Gateway Internal Token Secret |
| `GOOGLE_TRANSLATE_API_KEY` | Google Cloud Translation API 키. 없으면 번역 호출이 `TRANSLATION_FAILED` |
| `CHAT_S3_BUCKET` | 채팅 미디어 버킷. 없으면 upload-url이 `MEDIA_STORAGE_NOT_CONFIGURED` |
| `CHAT_S3_REGION` | S3 리전. 기본 `ap-northeast-2` |
| `CHAT_S3_UPLOAD_EXPIRE_SECONDS` | presigned PUT 만료(초). 기본 300 |
| `CHAT_S3_MAX_IMAGE_BYTES` | 사진 최대 크기. 기본 10MB |
| `CHAT_S3_MAX_VIDEO_BYTES` | 동영상 최대 크기. 기본 100MB |
| `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` | 로컬 S3 자격증명. 배포는 인스턴스/역할 체인 가능 |

> `gradlew test`는 개발 DB(`respark_chat`)가 아닌 테스트 URI를 사용한다. CI/로컬에서 Mongo를 제공하거나 `TEST_MONGODB_URI`로 주입한다.

### 실행

```bash
# Windows
gradlew.bat bootRun

# macOS / Linux
./gradlew bootRun
```

- 로컬 서버 포트: 기본 `0` (동적 할당). 고정하려면 `SERVER_PORT` 설정
- Dev/Prod: Docker에 `SERVER_PORT`를 넣지 않는다. Gateway는 Eureka의 등록 포트로 라우팅한다
- Swagger UI: 기동 로그의 포트 기준 `http://localhost:{port}/swagger-ui/index.html`

## 협업 및 Git 브랜치 전략

- 브랜치는 `main` / `develop` / `feature`만 사용한다.
- Issue 생성 후 `feature`에서 작업하고 `develop`으로 PR한다.
