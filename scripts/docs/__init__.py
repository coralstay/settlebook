# ---
# title: scripts/docs/__init__
# description: 'Settlebook 정적 사이트·기술 스택 허브·유스케이스·피트니스 함수·문서 정합성 스크립트 패키지 마커'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-02'
# updated_date: '2027-01-02'
# ---
# [왜] 문서·카탈로그·GitHub Pages 동기화 및 정합성 스크립트(scripts/docs/)가 unittest discover -s scripts에서 자동 탐색되도록 패키지 경계를 선언한다.
# [동작] 실행 로직 없는 패키지 초기화 모듈로, scripts/docs/ 하위 테스트 모듈의 재귀 발견을 지원한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint --strict . 실행으로 검증한다.
# [한계] 패키지 마커 전용 파일이므로 실행 로직이나 외부 의존성 임포트를 두지 않는다.

"""Package marker for documentation, catalog, and showcase site scripts."""
