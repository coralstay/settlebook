// ---
// title: settlebook-api/experiment/infra/grpc/ExperimentLabGrpcEndpoint
// description: 'Protocol Buffers 기반 실시간 실험 스트리밍(JVM·화이트리스트 CLI)과 키셋 커서 이력 조회를 제공하는 gRPC 서비스 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] 웹 콘솔의 Next.js gRPC 브리지와 외부 CLI 클라이언트가 단일 .proto 계약으로 실시간 실행 로그 스트리밍과
//   무한 스크롤용 키셋 커서 이력 페이지를 바이너리 프레임으로 주고받아야 한다.
// [동작] ListExperimentRuns는 읽기·쓰기 역할 모두에게 키셋 페이지를 반환하고, StreamExperimentRun은
//   TENANT_ADMIN·SUPER_ADMIN 및 chaos_simulator 권한을 확인한 뒤 IN_PROCESS_JVM 또는 LOCAL_CLI_COMMAND 엔진을 실행해
//   진행·로그·측정 이벤트를 순차 전송하고 완료 시 ExperimentRunHistoryStore에 기록한다.
// [확인] ExperimentGrpcIntegrationTest(인증·권한·JVM 스트림·CLI 스트림·키셋 페이지네이션)로 검증한다.
// [한계] 단방향 서버 스트리밍 RPC이며 실행 중 대화형 표준입력 전달은 지원하지 않는다(취소는 gRPC Context.cancel 사용).

package com.settlebook.api.experiment.infra.grpc;

import com.settlebook.api.experiment.application.ExperimentLabService;
import com.settlebook.api.experiment.application.ExperimentViews.ExperimentExecutionView;
import com.settlebook.api.experiment.application.ExperimentViews.ScenarioExecutionResultView;
import com.settlebook.api.experiment.application.ExperimentViews;
import com.settlebook.api.experiment.infra.grpc.ExperimentCliRunner.CliCommandSpec;
import com.settlebook.api.experiment.infra.grpc.ExperimentCliRunner.CliExecutionResult;
import com.settlebook.api.experiment.infra.grpc.ExperimentRunHistoryStore.ExperimentRunEntry;
import com.settlebook.api.experiment.infra.grpc.ExperimentStreamEventFactory.RunCompletionSpec;
import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.domain.FeatureKey;
import com.settlebook.api.proto.experiment.EventKind;
import com.settlebook.api.proto.experiment.ExecutionEngine;
import com.settlebook.api.proto.experiment.ExperimentStreamEvent;
import com.settlebook.api.proto.experiment.ListExperimentRunsRequest;
import com.settlebook.api.proto.experiment.ListExperimentRunsResponse;
import com.settlebook.api.proto.experiment.StreamExperimentRequest;
import io.grpc.BindableService;
import io.grpc.Context;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.stub.ServerCalls;
import io.grpc.stub.StreamObserver;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * gRPC service implementation streaming live JVM & whitelisted CLI experiment runs and serving keyset run history.
 */
@Component
@RequiredArgsConstructor
class ExperimentLabGrpcEndpoint implements BindableService {

	private static final Set<String> READ_ROLES = Set.of("SUPER_ADMIN", "TENANT_ADMIN", "FINANCE_VIEWER");
	private static final Set<String> WRITE_ROLES = Set.of("SUPER_ADMIN", "TENANT_ADMIN");
	private static final List<String> ALL_SCENARIO_ORDER = List.of("C1", "C2", "C3", "R1", "R2", "R3", "R4");

	private final ExperimentLabService experimentLabService;
	private final ExperimentCliRunner cliRunner;
	private final ExperimentRunHistoryStore historyStore;
	private final FeatureFlagService featureFlagService;
	private final ExperimentStreamEventFactory eventFactory;
	private final Clock clock;

	@Override
	public ServerServiceDefinition bindService() {
		return ServerServiceDefinition.builder(ExperimentLabGrpcDescriptor.SERVICE_NAME)
			.addMethod(
				ExperimentLabGrpcDescriptor.STREAM_EXPERIMENT_RUN,
				ServerCalls.asyncServerStreamingCall(this::streamExperimentRun)
			)
			.addMethod(
				ExperimentLabGrpcDescriptor.LIST_EXPERIMENT_RUNS,
				ServerCalls.asyncUnaryCall(this::listExperimentRuns)
			)
			.build();
	}

	public void listExperimentRuns(
		ListExperimentRunsRequest request,
		StreamObserver<ListExperimentRunsResponse> responseObserver
	) {
		String role = JwtGrpcServerInterceptor.ROLE_CTX_KEY.get();
		if (role == null || !READ_ROLES.contains(role)) {
			responseObserver.onError(Status.PERMISSION_DENIED.withDescription("Insufficient role for experiment history").asRuntimeException());
			return;
		}
		ListExperimentRunsResponse response = historyStore.listRuns(
			request.getCursorSeq(),
			request.getLimit(),
			request.getScenarioFilter(),
			request.getEngineFilter()
		);
		responseObserver.onNext(response);
		responseObserver.onCompleted();
	}

	public void streamExperimentRun(
		StreamExperimentRequest request,
		StreamObserver<ExperimentStreamEvent> responseObserver
	) {
		String role = JwtGrpcServerInterceptor.ROLE_CTX_KEY.get();
		UUID tenantId = JwtGrpcServerInterceptor.TENANT_CTX_KEY.get();
		if (role == null || !WRITE_ROLES.contains(role)) {
			responseObserver.onError(Status.PERMISSION_DENIED.withDescription("Experiment execution requires TENANT_ADMIN or SUPER_ADMIN").asRuntimeException());
			return;
		}
		if (!featureFlagService.isEnabled(FeatureKey.CHAOS_SIMULATOR, tenantId, role)) {
			responseObserver.onError(Status.PERMISSION_DENIED.withDescription("Feature chaos_simulator is disabled").asRuntimeException());
			return;
		}
		if (request.getEngine() == ExecutionEngine.LOCAL_CLI_COMMAND) {
			streamCliRun(request.getCliCommandId(), responseObserver);
		} else {
			streamJvmRun(request.getScenario(), responseObserver);
		}
	}

	private void streamJvmRun(String rawScenario, StreamObserver<ExperimentStreamEvent> observer) {
		String scenario = normalizeRequestedScenario(rawScenario);
		if (!ExperimentViews.ALLOWED_SCENARIOS.contains(scenario)) {
			observer.onError(Status.INVALID_ARGUMENT.withDescription("Unsupported scenario: " + rawScenario).asRuntimeException());
			return;
		}
		JvmRunSession session = new JvmRunSession(
			"jvm-" + UUID.randomUUID().toString().substring(0, 8),
			scenario,
			"ALL".equals(scenario) ? ALL_SCENARIO_ORDER : List.of(scenario),
			System.nanoTime()
		);
		String startMessage = "[gRPC · JVM] 실행 시작 (runId=" + session.runId + ", 대상=" + scenario + ", 시나리오 " + session.targets.size() + "건)";
		session.allLogs.add(startMessage);
		eventFactory.emitSimple(observer, session.runId, session.sequenceCounter, EventKind.RUN_STARTED, scenario, startMessage);
		try {
			if (executeJvmTargets(session, observer)) {
				finalizeJvmRun(session, observer);
			}
		} catch (RuntimeException failure) {
			ExperimentStreamEventFactory.emitError(observer, failure, "Experiment execution error");
		}
	}

	private boolean executeJvmTargets(JvmRunSession session, StreamObserver<ExperimentStreamEvent> observer) {
		for (String targetScenario : session.targets) {
			if (Context.current().isCancelled()) {
				return false;
			}
			executeSingleJvmTarget(session, targetScenario, observer);
		}
		return true;
	}

	private void executeSingleJvmTarget(
		JvmRunSession session,
		String targetScenario,
		StreamObserver<ExperimentStreamEvent> observer
	) {
		String stepMessage = "[" + targetScenario + "] 격리 테넌트 생성 및 PostgreSQL 18 실측 실행 시작...";
		session.allLogs.add(stepMessage);
		eventFactory.emitSimple(observer, session.runId, session.sequenceCounter, EventKind.SCENARIO_STARTED, targetScenario, stepMessage);

		ExperimentExecutionView executionView = experimentLabService.runScenario(targetScenario);
		ScenarioExecutionResultView result = executionView.results().get(0);
		if (!result.passed()) {
			session.allPassed = false;
		}
		Map<String, String> stringMetrics = ExperimentStreamEventFactory.toStringMetrics(result.measuredMetrics());
		mergeScenarioMetrics(session, targetScenario, stringMetrics);
		streamScenarioAssertions(session, targetScenario, result.assertions(), observer);
		eventFactory.emitScenarioCompleted(observer, session.runId, session.sequenceCounter, targetScenario, result, stringMetrics);
	}

	private void mergeScenarioMetrics(
		JvmRunSession session,
		String targetScenario,
		Map<String, String> stringMetrics
	) {
		boolean prefixKeys = session.targets.size() > 1;
		for (Map.Entry<String, String> metricEntry : stringMetrics.entrySet()) {
			String metricKey = prefixKeys ? targetScenario + "." + metricEntry.getKey() : metricEntry.getKey();
			session.combinedMetrics.put(metricKey, metricEntry.getValue());
		}
	}

	private void streamScenarioAssertions(
		JvmRunSession session,
		String targetScenario,
		List<String> assertions,
		StreamObserver<ExperimentStreamEvent> observer
	) {
		for (String assertionText : assertions) {
			String logLine = "[" + targetScenario + "] " + assertionText;
			session.allLogs.add(logLine);
			eventFactory.emitSimple(observer, session.runId, session.sequenceCounter, EventKind.LOG_LINE, targetScenario, logLine);
		}
	}

	private void finalizeJvmRun(JvmRunSession session, StreamObserver<ExperimentStreamEvent> observer) {
		long totalDurationMillis = (System.nanoTime() - session.startNanos) / 1_000_000L;
		String statusLabel = session.allPassed ? "PASS" : "FAIL";
		String summary = "[gRPC · JVM] " + session.scenario + " 실행 완료 (" + statusLabel + ", " + totalDurationMillis + "ms)";
		String reproCommand = "ALL".equals(session.scenario) ? "make experiment" : "make experiment SCENARIO=" + session.scenario;
		session.allLogs.add(summary);

		historyStore.recordRun(new ExperimentRunEntry(
			session.runId,
			session.scenario,
			ExecutionEngine.IN_PROCESS_JVM,
			"",
			session.allPassed,
			totalDurationMillis,
			clock.instant().toString(),
			summary,
			session.allLogs,
			session.combinedMetrics,
			reproCommand
		));
		eventFactory.emitRunFinished(observer, new RunCompletionSpec(
			session.runId,
			session.sequenceCounter,
			session.scenario,
			session.allPassed,
			totalDurationMillis,
			summary,
			session.combinedMetrics,
			reproCommand
		));
		observer.onCompleted();
	}

	private void streamCliRun(String rawCommandId, StreamObserver<ExperimentStreamEvent> observer) {
		CliCommandSpec commandSpec = resolveCliSpecOrEmitError(rawCommandId, observer);
		if (commandSpec == null) {
			return;
		}
		String runId = "cli-" + UUID.randomUUID().toString().substring(0, 8);
		AtomicLong sequenceCounter = new AtomicLong();
		String startMessage = "[gRPC · CLI] 화이트리스트 명령 실행 시작: " + commandSpec.displayCommand();
		eventFactory.emitRunStartedWithCommand(
			observer, runId, sequenceCounter, commandSpec.scenario(), startMessage, commandSpec.displayCommand()
		);
		try {
			CliExecutionResult result = cliRunner.execute(
				commandSpec,
				line -> eventFactory.emitSimple(observer, runId, sequenceCounter, EventKind.LOG_LINE, commandSpec.scenario(), line),
				() -> Context.current().isCancelled()
			);
			if (!result.cancelled() && !Context.current().isCancelled()) {
				finalizeCliRun(runId, sequenceCounter, commandSpec, result, observer);
			}
		} catch (RuntimeException failure) {
			ExperimentStreamEventFactory.emitError(observer, failure, "CLI execution error");
		}
	}

	private CliCommandSpec resolveCliSpecOrEmitError(
		String rawCommandId,
		StreamObserver<ExperimentStreamEvent> observer
	) {
		try {
			return cliRunner.resolveAllowedCommand(rawCommandId);
		} catch (IllegalArgumentException invalidCommand) {
			observer.onError(Status.INVALID_ARGUMENT.withDescription(invalidCommand.getMessage()).asRuntimeException());
			return null;
		}
	}

	private void finalizeCliRun(
		String runId,
		AtomicLong sequenceCounter,
		CliCommandSpec commandSpec,
		CliExecutionResult result,
		StreamObserver<ExperimentStreamEvent> observer
	) {
		Map<String, String> metrics = Map.of(
			"exitCode", String.valueOf(result.exitCode()),
			"outputLines", String.valueOf(result.lines().size()),
			"durationMs", String.valueOf(result.durationMs())
		);
		String summary = "[gRPC · CLI] " + commandSpec.id() + " 종료 (exit=" + result.exitCode() + ", " + result.durationMs() + "ms)";
		historyStore.recordRun(new ExperimentRunEntry(
			runId,
			commandSpec.scenario(),
			ExecutionEngine.LOCAL_CLI_COMMAND,
			commandSpec.id(),
			result.passed(),
			result.durationMs(),
			clock.instant().toString(),
			summary,
			result.lines(),
			metrics,
			commandSpec.displayCommand()
		));
		eventFactory.emitRunFinished(observer, new RunCompletionSpec(
			runId,
			sequenceCounter,
			commandSpec.scenario(),
			result.passed(),
			result.durationMs(),
			summary,
			metrics,
			commandSpec.displayCommand()
		));
		observer.onCompleted();
	}

	private static String normalizeRequestedScenario(String rawScenario) {
		return (rawScenario == null || rawScenario.isBlank()) ? "ALL" : rawScenario.trim().toUpperCase(Locale.ROOT);
	}

	private static final class JvmRunSession {
		private final String runId;
		private final String scenario;
		private final List<String> targets;
		private final long startNanos;
		private final AtomicLong sequenceCounter = new AtomicLong();
		private final List<String> allLogs = new ArrayList<>();
		private final Map<String, String> combinedMetrics = new LinkedHashMap<>();
		private boolean allPassed = true;

		private JvmRunSession(String runId, String scenario, List<String> targets, long startNanos) {
			this.runId = runId;
			this.scenario = scenario;
			this.targets = targets;
			this.startNanos = startNanos;
		}
	}
}
