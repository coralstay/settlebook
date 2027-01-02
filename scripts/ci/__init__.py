# ---
# title: scripts/ci/__init__
# description: 'Settlebook CI 정책·라이선스·번들 예산·OpenAPI 호환성·서명 커밋·소스 헤더 훅 스크립트 패키지 마커'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-02'
# updated_date: '2027-01-02'
# ---
# [왜] CI 게이트 및 정책 검증 스크립트(scripts/ci/)가 python3 -m unittest discover -s scripts에서 자동 탐색되도록 패키지 경계를 선언한다.
# [동작] 실행 로직 없는 패키지 초기화 모듈로, scripts/ci/ 하위 테스트 모듈의 재귀 발견을 지원한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint --strict . 실행으로 검증한다.
# [한계] 패키지 마커 전용 파일이므로 실행 로직이나 외부 의존성 임포트를 두지 않는다.

"""Package marker for CI policy, contract, and hook scripts."""
