# ---
# title: scripts/reports/__init__
# description: 'Settlebook 검증 리포트·주간 운영 리포트·SQL 텔레메트리·주간 통합 메일 다이제스트 스크립트 패키지 마커'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-02'
# updated_date: '2027-01-02'
# ---
# [왜] 기계 실측 리포트 생성 및 주간 다이제스트 발송 스크립트(scripts/reports/)가 unittest discover -s scripts에서 자동 탐색되도록 패키지 경계를 선언한다.
# [동작] 실행 로직 없는 패키지 초기화 모듈로, scripts/reports/ 하위 테스트 모듈의 재귀 발견을 지원한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint --strict . 실행으로 검증한다.
# [한계] 패키지 마커 전용 파일이므로 실행 로직이나 외부 의존성 임포트를 두지 않는다.

"""Package marker for machine-verified report generation and weekly digest scripts."""
