# 채팅 내 구매 신청 · 승인 · 거절 흐름

와이어 화면 4장 기준. 메시지 저장은 채팅(Mongo `messages`), 거래 상태·금액·계좌·주소는 구매/회원.

## 화면 매핑

| 화면 | 역할 | 채팅이 하는 일 | 구매/회원이 하는 일 |
|---|---|---|---|
| 1. 구매자 | 구매 신청 후 대기 | `SYSTEM` + `PURCHASE_REQUEST` 메시지 조회/표시 | 구매 신청 API로 거래 생성(수락대기) |
| 2. 판매자 | 거절 / 판매 승인 버튼 | 같은 `PURCHASE_REQUEST` 조회. 버튼은 프론트 | 버튼 클릭 → 구매 API 호출 |
| 3. 판매 승인 모달 | 금액·주소·계좌 확인 후 결제 요청 | 승인 성공 후 `PAYMENT_REQUEST` 메시지 생성 | 수수료·실수령, 주소/계좌 목록, 판매 승인 API |
| 4. 거절 결과 | 거절 안내 | `PURCHASE_REJECTED` 메시지 생성 | 거절 API (상품 판매중 유지) |

## 메시지 `system_code`

| code | 누가 보는 UI | body 예시 |
|---|---|---|
| `PURCHASE_REQUEST` | 구매자: 대기 문구 / 판매자: 거절·판매승인 버튼(조건부) | `{상품명} 구매를 신청합니다. 수락해 주세요.` |
| `PAYMENT_REQUEST` | 구매자: 결제 진행 안내 | 판매자가 구매를 승인했어요. 결제를 진행해 주세요. |
| `PURCHASE_REJECTED` | 양쪽: 안내 카드 | 판매자가 구매 신청을 거절했습니다. 상품은 판매중으로 유지됩니다. |

## 판매자 버튼 표시 조건 (중요)

`system_code`만으로 버튼을 켜면 안 된다. 승인·거절 후에도 원본 카드는 계속 `PURCHASE_REQUEST`로 남는다.

1. 카드 식별: 메시지에 `purchase_uuid`(구매 서비스 거래 UUID)를 둔다.
2. 프론트(또는 BFF)는 해당 `purchase_uuid`로 **구매 서비스 현재 상태**를 조회한다.
3. **수락 대기(AWAITING_ACCEPT / 동등 phase)일 때만** 판매자에게 거절·판매승인 버튼을 활성화한다.
4. 이미 승인/거절/만료된 거래면 같은 `PURCHASE_REQUEST` 카드라도 버튼은 숨기거나 disabled 한다.
5. 승인 성공 → 채팅에 `PAYMENT_REQUEST`(+ 같은 `purchase_uuid`) 추가.  
   거절 성공 → 채팅에 `PURCHASE_REJECTED`(+ 같은 `purchase_uuid`) 추가.

## 권장 API 경계

### 채팅 (`/api/v1/chats/**`)

- 메시지 목록/전송 (기존)
- 시스템 메시지 생성 시 `system_code` + `purchase_uuid` 저장
- (내부 또는 연동) 시스템 메시지 생성: purchase 서비스가 호출하거나, purchase 성공 후 채팅이 이벤트 소비
- 클라이언트는 수락/거절을 **채팅 API로 보내지 않음**

### 구매/배송

- 구매 신청 (채팅방/상품 기준) → 성공 시 채팅에 `PURCHASE_REQUEST` + `purchase_uuid` 생성 요청
- 판매 거절 → 성공 시 채팅에 `PURCHASE_REJECTED` 생성 요청
- 판매 승인(+ 발송지·정산계좌) → 성공 시 채팅에 `PAYMENT_REQUEST` 생성 요청
- 승인 모달용: 금액·수수료·실수령 조회 (회원 주소/계좌는 회원 API)
- 거래 상태 조회 API: 프론트가 버튼 활성 여부 판단에 사용

### 회원

- 판매자 주소 목록, 정산 계좌 목록 (모달 드롭다운)

## 회원·상품 미완일 때

1. 채팅: `system_code` 3종 + `purchase_uuid` 저장·조회
2. 구매: 신청/승인/거절 API stub + 상태 조회 stub
3. 모달 금액·주소·계좌: 더미 응답 또는 회원 완성 후 연동

카드 UI 분기는 `system_code` + `purchase_uuid`에 대한 **구매 상태**를 함께 본다.
