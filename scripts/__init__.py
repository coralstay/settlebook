# ---
# title: scripts/__init__
# description: 'Settlebook 주제별 Python 자동화·검증 스크립트 최상위 패키지 마커 (unittest 재귀 탐색 지원)'
# authors: [coralstay, ai-antigravity]
# license: Apache-2.0
# status: draft
# created_date: '2027-01-02'
# updated_date: '2027-01-02'
# ---
# [왜] scripts/ 아래 78개 스크립트를 6개 주제 폴더(ci·docs·infra·ops·reports·verification)로 분리했을 때
#   python3 -m unittest discover -s scripts -p "test_*.py"가 모든 하위 패키지를 빠짐없이 재귀 탐색하도록 보장한다.
# [동작] 실행 로직 없는 패키지 초기화 모듈로, 표준 unittest 탐색기와 scripts.* 네임스페이스 임포트를 활성화한다.
# [확인] python3 -m unittest discover -s scripts -p "test_*.py" -v 및 source-header lint --strict . 실행으로 검증한다.
# [한계] 패키지 마커 전용 파일이므로 비즈니스·운영 로직이나 부수 효과(import-time I/O)를 추가하지 않는다.

"""Top-level package marker enabling recursive unittest discovery across scripts/ topic folders."""
