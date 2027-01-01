// ---
// title: settlebook-api/config/SettlebookP6SpyJdbcEventListener
// description: 'P6Spy JdbcEventListener로 바인딩 파라미터 없는 준비된 SQL 템플릿과 실행 시간·예외만 계측하는 어댑터'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2027-01-01'
// updated_date: '2027-01-01'
// ---
// [왜] P6Spy 기본 포맷터는 바인딩 파라미터가 치환된 완성 SQL을 생성해 민감정보 유출과 문자열 포맷팅 부하를 유발하므로,
//   SimpleJdbcEventListener를 직접 구현해 statementInformation.getSql()(플레이스홀더 ? 원형)만 저오버헤드로 수집해야 한다.
// [동작] PreparedStatement·Statement의 실행 완료 콜백(onAfterExecute, onAfterExecuteQuery, onAfterExecuteUpdate,
//   onAfterExecuteBatch)에서 나노초 실행 시간과 SQL 템플릿·SQLException을 P6SpySqlTelemetryRegistry에 전달한다.
// [확인] P6SpySqlObservabilityIntegrationTest로 JPA·jOOQ 단일 수집과 바인딩 값 비노출을 검증한다.
// [한계] StatementInformation.getSqlWithValues()는 보안 정책상 절대 호출하지 않으며, Flyway 전용 admin DataSource는 제외한다.

package com.settlebook.api.config;

import com.p6spy.engine.common.PreparedStatementInformation;
import com.p6spy.engine.common.StatementInformation;
import com.p6spy.engine.event.SimpleJdbcEventListener;
import java.sql.SQLException;
import java.util.concurrent.TimeUnit;

/**
 * Low-overhead P6Spy JDBC event listener capturing only parameter-free prepared SQL templates and execution latency.
 */
public class SettlebookP6SpyJdbcEventListener extends SimpleJdbcEventListener {

	private final P6SpySqlTelemetryRegistry telemetryRegistry;

	public SettlebookP6SpyJdbcEventListener(P6SpySqlTelemetryRegistry telemetryRegistry) {
		this.telemetryRegistry = telemetryRegistry;
	}

	@Override
	public void onAfterExecute(PreparedStatementInformation statementInformation, long timeElapsedNanos, SQLException exception) {
		recordTemplate(statementInformation.getSql(), timeElapsedNanos, exception);
	}

	@Override
	public void onAfterExecute(StatementInformation statementInformation, long timeElapsedNanos, String sql, SQLException exception) {
		recordTemplate(resolveTemplate(statementInformation, sql), timeElapsedNanos, exception);
	}

	@Override
	public void onAfterExecuteQuery(PreparedStatementInformation statementInformation, long timeElapsedNanos, SQLException exception) {
		recordTemplate(statementInformation.getSql(), timeElapsedNanos, exception);
	}

	@Override
	public void onAfterExecuteQuery(StatementInformation statementInformation, long timeElapsedNanos, String sql, SQLException exception) {
		recordTemplate(resolveTemplate(statementInformation, sql), timeElapsedNanos, exception);
	}

	@Override
	public void onAfterExecuteUpdate(PreparedStatementInformation statementInformation, long timeElapsedNanos, int rowCount, SQLException exception) {
		recordTemplate(statementInformation.getSql(), timeElapsedNanos, exception);
	}

	@Override
	public void onAfterExecuteUpdate(StatementInformation statementInformation, long timeElapsedNanos, String sql, int rowCount, SQLException exception) {
		recordTemplate(resolveTemplate(statementInformation, sql), timeElapsedNanos, exception);
	}

	@Override
	public void onAfterExecuteBatch(StatementInformation statementInformation, long timeElapsedNanos, int[] updateCounts, SQLException exception) {
		recordTemplate(statementInformation.getSql(), timeElapsedNanos, exception);
	}

	private void recordTemplate(String preparedTemplate, long timeElapsedNanos, SQLException exception) {
		long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, timeElapsedNanos));
		telemetryRegistry.recordExecution(preparedTemplate, elapsedMillis, exception);
	}

	private static String resolveTemplate(StatementInformation statementInformation, String fallbackSql) {
		String statementSql = statementInformation.getSql();
		if (statementSql != null && !statementSql.isBlank()) {
			return statementSql;
		}
		return fallbackSql;
	}
}
