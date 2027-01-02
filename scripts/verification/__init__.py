# ---
# title: scripts/verification/__init__
# description: 'Settlebook Z3 정형 검증·4대 영역 카오스·LLM 적대적 카오스·3대 장애 훈련·동시성 대사 실험 스크립트 패키지 마커'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-02'
# updated_date: '2027-01-02'
# ---
# [왜] 정형 검증·카오스 엔지니어링·장애 복구·동시성 실험 스크립트(scripts/verification/)가 unittest discover -s scripts에서 자동 탐색되도록 패키지 경계를 선언한다.
# [동작] 실행 로직 없는 패키지 초기화 모듈로, scripts/verification/ 하위 테스트 모듈의 재귀 발견을 지원한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint --strict . 실행으로 검증한다.
# [한계] 패키지 마커 전용 파일이므로 실행 로직이나 외부 의존성 임포트를 두지 않는다.

"""Package marker for formal verification, chaos engineering, outage drills, and concurrency experiment scripts."""
