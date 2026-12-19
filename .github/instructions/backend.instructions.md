---
applyTo: "backend/**,frontend/**,contracts/**,scripts/**"
---

# Settlebook 애플리케이션 · 계약 · 스크립트 코드 리뷰 기준

- 금액·수수료·부가가치세 계산의 `BigDecimal` 강제(`float`/`double` 금지), 불변 복식부기 원장 역분개·균형 검증, `DDD + JPA + jOOQ` 3계층 경계(`ArchUnit` 23규칙) 위반을 우선 점검합니다.
- `Row-Level Security(행 수준 보안)` 테넌트 격리 우회, 관리 엔드포인트 `@PreAuthorize` 누락, 이중 `Spring Security` 체인(`RS256` / `HMAC-SHA256` 5분 창) 약화, 백엔드 `OpenFeature` 서버 측 `403` 차단 누락을 `High` 이상으로 지적합니다.
- 포맷·취향 제안은 결정적 린터에 위임하고 실제 결함이나 회귀 위험만 파일 경로·줄 번호·검증 근거와 함께 한국어 풀 네임으로 제시합니다.
