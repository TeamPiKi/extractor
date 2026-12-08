# PiKi · extractor

[PiKi](https://piki.day) 의 상품 추출 서비스입니다. 상품 링크나 업로드한 이미지에서 상품명 · 가격 · 이미지를 추출합니다. 서비스 소개와 시스템 전체 구성은 [core](https://github.com/TeamPiKi/core) 에 있습니다.

## 시스템 안의 위치

- 호출하는 쪽은 core 하나입니다. 추출 요청과 결과는 Redis Streams(`parse:requests` · `parse:results`), 관리자의 모델 · 규칙 점검은 HTTP 입니다.
- JS 로 그려지는 페이지는 renderer 로 렌더링합니다. renderer 응답의 홉 목록에서 상품 페이지 선택은 이 서비스에서 합니다.
- DB 가 없는 무상태 서비스입니다. 재시도와 상태 관리는 core 에 있습니다.

## 추출 순서

1. 페이지를 가져옵니다. 필요하면 renderer 를 거칩니다.
2. 몰별 추출 규칙이 있으면 먼저 적용합니다.
3. 공통 구조화 데이터(JSON-LD · OpenGraph)로 빈칸을 채웁니다.
4. 그래도 모자란 필드만 LLM(Gemini)으로 채웁니다.

## 설계 결정

| 결정 | 근거 |
|---|---|
| 몰별 추출 규칙을 배포 없이 Redis 에서 읽음 | [#157](https://github.com/TeamPiKi/extractor/pull/157) · [#159](https://github.com/TeamPiKi/extractor/pull/159) |
| 추출 요청을 Redis Streams 소비자로 받음 | [#163](https://github.com/TeamPiKi/extractor/pull/163) |
| 내용이 비어 있는 페이지는 LLM 에 넘기지 않음 | [#26](https://github.com/TeamPiKi/extractor/pull/26) |
| 내부 주소 검사(SSRF)를 extractor 가 직접 여는 연결 한 곳에서 수행. 렌더 경로는 renderer 에서 검사 | [#112](https://github.com/TeamPiKi/extractor/pull/112) |

## 계약

요청 · 응답 모양과 동작 규칙의 정본은 [infra 의 `contracts/`](https://github.com/TeamPiKi/infra/tree/main/contracts) 입니다.

## 스택

Java · Spring Boot(virtual threads) · Redis · Gemini
