// ---
// title: settlebook-api/experiment/ExperimentLabGrpcEndpoint
// description: 'Protocol Buffers 기반 실시간 실험 스트리밍(JVM·화이트리스트 CLI)과 키셋 커서 이력 조회를 제공하는 gRPC 서비스 구현체'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-17'
// ---
// [왜] 웹 콘솔의 Next.js gRPC 브리지와 외부 CLI 클라이언트가 단일 .proto 계약으로 실시간 실행 로그 스트리밍과
//   무한 스크롤용 키셋 커서 이력 페이지를 바이너리 프레임으로 주고받아야 한다.
// [동작] ListExperimentRuns는 읽기·쓰기 역할 모두에게 키셋 페이지를 반환하고, StreamExperimentRun은
//   TENANT_ADMIN·SUPER_ADMIN 및 chaos_simulator 권한을 확인한 뒤 IN_PROCESS_JVM 또는 LOCAL_CLI_COMMAND 엔진을 실행해
//   진행·로그·측정 이벤트를 순차 전송하고 완료 시 ExperimentRunHistoryStore에 기록한다.
// [확인] ExperimentGrpcIntegrationTest(인증·권한·JVM 스트림·CLI 스트림·키셋 페이지네이션)로 검증한다.
// [한계] 단방향 서버 스트리밍 RPC이며 실행 중 대화형 표준입력 전달은 지원하지 않는다(취소는 gRPC Context.cancel 사용).

package com.settlebook.api.experiment;

import com.settlebook.api.experiment.ExperimentCliRunner.CliCommandSpec;
import com.settlebook.api.experiment.ExperimentCliRunner.CliExecutionResult;
import com.settlebook.api.experiment.ExperimentViews.ExperimentExecutionView;
import com.settlebook.api.experiment.ExperimentViews.ScenarioExecutionResultView;
import com.settlebook.api.feature.FeatureFlagService;
import com.settlebook.api.feature.FeatureKey;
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

		ExecutionEngine engine = request.getEngine() == ExecutionEngine.LOCAL_CLI_COMMAND
			? ExecutionEngine.LOCAL_CLI_COMMAND
			: ExecutionEngine.IN_PROCESS_JVM;

		if (engine == ExecutionEngine.LOCAL_CLI_COMMAND) {
			streamCliRun(request.getCliCommandId(), responseObserver);
		} else {
			streamJvmRun(request.getScenario(), responseObserver);
		}
	}

	private void streamJvmRun(String rawScenario, StreamObserver<ExperimentStreamEvent> observer) {
		String scenario = rawScenario == null || rawScenario.isBlank() ? "ALL" : rawScenario.trim().toUpperCase(Locale.ROOT);
		if (!ExperimentViews.ALLOWED_SCENARIOS.contains(scenario)) {
			observer.onError(Status.INVALID_ARGUMENT.withDescription("Unsupported scenario: " + rawScenario).asRuntimeException());
			return;
		}

		String runId = "jvm-" + UUID.randomUUID().toString().substring(0, 8);
		AtomicLong seq = new AtomicLong();
		long runStart = System.nanoTime();
		List<String> targets = "ALL".equals(scenario) ? ALL_SCENARIO_ORDER : List.of(scenario);
		List<String> allLogs = new ArrayList<>();
		Map<String, String> combinedMetrics = new LinkedHashMap<>();
		boolean allPassed = true;

		String startMsg = "[gRPC · JVM] 실행 시작 (runId=" + runId + ", 대상=" + scenario + ", 시나리오 " + targets.size() + "건)";
		allLogs.add(startMsg);
		emit(observer, ExperimentStreamEvent.newBuilder()
			.setRunId(runId)
			.setSequence(seq.incrementAndGet())
			.setKind(EventKind.RUN_STARTED)
			.setScenarioId(scenario)
			.setMessage(startMsg)
			.setTimestampIso(clock.instant().toString())
			.build());

		try {
			for (String target : targets) {
				if (Context.current().isCancelled()) {
					return;
				}
				String stepStartMsg = "[" + target + "] 격리 테넌트 생성 및 PostgreSQL 18 실측 실행 시작...";
				allLogs.add(stepStartMsg);
				emit(observer, ExperimentStreamEvent.newBuilder()
					.setRunId(runId)
					.setSequence(seq.incrementAndGet())
					.setKind(EventKind.SCENARIO_STARTED)
					.setScenarioId(target)
					.setMessage(stepStartMsg)
					.setTimestampIso(clock.instant().toString())
					.build());

				ExperimentExecutionView exec = experimentLabService.runScenario(target);
				ScenarioExecutionResultView result = exec.results().get(0);
				if (!result.passed()) {
					allPassed = false;
				}

				Map<String, String> stringMetrics = toStringMetrics(result.measuredMetrics());
				for (Map.Entry<String, String> e : stringMetrics.entrySet()) {
					combinedMetrics.put(targets.size() > 1 ? target + "." + e.getKey() : e.getKey(), e.getValue());
				}
				for (String assertion : result.assertions()) {
					String line = "[" + target + "] " + assertion;
					allLogs.add(line);
					emit(observer, ExperimentStreamEvent.newBuilder()
						.setRunId(runId)
						.setSequence(seq.incrementAndGet())
						.setKind(EventKind.LOG_LINE)
						.setScenarioId(target)
						.setMessage(line)
						.setTimestampIso(clock.instant().toString())
						.build());
				}

				emit(observer, ExperimentStreamEvent.newBuilder()
					.setRunId(runId)
					.setSequence(seq.incrementAndGet())
					.setKind(EventKind.SCENARIO_COMPLETED)
					.setScenarioId(target)
					.setMessage(result.summary())
					.setTimestampIso(clock.instant().toString())
					.setPassed(result.passed())
					.setDurationMs(result.durationMs())
					.putAllMeasuredMetrics(stringMetrics)
					.addAllAssertions(result.assertions())
					.setReproCommand(result.reproCommand())
					.build());
			}

			long totalDurationMs = (System.nanoTime() - runStart) / 1_000_000L;
			String summary = "[gRPC · JVM] " + scenario + " 실행 완료 (" + (allPassed ? "PASS" : "FAIL") + ", " + totalDurationMs + "ms)";
			String reproCmd = "ALL".equals(scenario) ? "make experiment" : "make experiment SCENARIO=" + scenario;
			allLogs.add(summary);

			historyStore.recordRun(
				runId,
				scenario,
				ExecutionEngine.IN_PROCESS_JVM,
				"",
				allPassed,
				totalDurationMs,
				clock.instant().toString(),
				summary,
				allLogs,
				combinedMetrics,
				reproCmd
			);

			emit(observer, ExperimentStreamEvent.newBuilder()
				.setRunId(runId)
				.setSequence(seq.incrementAndGet())
				.setKind(allPassed ? EventKind.RUN_COMPLETED : EventKind.RUN_FAILED)
				.setScenarioId(scenario)
				.setMessage(summary)
				.setTimestampIso(clock.instant().toString())
				.setPassed(allPassed)
				.setDurationMs(totalDurationMs)
				.putAllMeasuredMetrics(combinedMetrics)
				.setReproCommand(reproCmd)
				.build());
			observer.onCompleted();
		} catch (IllegalArgumentException ex) {
			observer.onError(Status.INVALID_ARGUMENT.withDescription(ex.getMessage()).asRuntimeException());
		} catch (IllegalStateException ex) {
			observer.onError(Status.FAILED_PRECONDITION.withDescription(ex.getMessage()).asRuntimeException());
		} catch (RuntimeException ex) {
			observer.onError(Status.INTERNAL.withDescription(ex.getMessage() != null ? ex.getMessage() : "Experiment execution error").asRuntimeException());
		}
	}

	private void streamCliRun(String rawCommandId, StreamObserver<ExperimentStreamEvent> observer) {
		CliCommandSpec spec;
		try {
			spec = cliRunner.resolveAllowedCommand(rawCommandId);
		} catch (IllegalArgumentException ex) {
			observer.onError(Status.INVALID_ARGUMENT.withDescription(ex.getMessage()).asRuntimeException());
			return;
		}

		String runId = "cli-" + UUID.randomUUID().toString().substring(0, 8);
		AtomicLong seq = new AtomicLong();
		String startMsg = "[gRPC · CLI] 화이트리스트 명령 실행 시작: " + spec.displayCommand();
		emit(observer, ExperimentStreamEvent.newBuilder()
			.setRunId(runId)
			.setSequence(seq.incrementAndGet())
			.setKind(EventKind.RUN_STARTED)
			.setScenarioId(spec.scenario())
			.setMessage(startMsg)
			.setTimestampIso(clock.instant().toString())
			.setReproCommand(spec.displayCommand())
			.build());

		try {
			CliExecutionResult result = cliRunner.execute(
				spec,
				line -> emit(observer, ExperimentStreamEvent.newBuilder()
					.setRunId(runId)
					.setSequence(seq.incrementAndGet())
					.setKind(EventKind.LOG_LINE)
					.setScenarioId(spec.scenario())
					.setMessage(line)
					.setTimestampIso(clock.instant().toString())
					.build()),
				() -> Context.current().isCancelled()
			);

			if (result.cancelled() || Context.current().isCancelled()) {
				return;
			}

			Map<String, String> metrics = Map.of(
				"exitCode", String.valueOf(result.exitCode()),
				"outputLines", String.valueOf(result.lines().size()),
				"durationMs", String.valueOf(result.durationMs())
			);
			String summary = "[gRPC · CLI] " + spec.id() + " 종료 (exit=" + result.exitCode() + ", " + result.durationMs() + "ms)";

			historyStore.recordRun(
				runId,
				spec.scenario(),
				ExecutionEngine.LOCAL_CLI_COMMAND,
				spec.id(),
				result.passed(),
				result.durationMs(),
				clock.instant().toString(),
				summary,
				result.lines(),
				metrics,
				spec.displayCommand()
			);

			emit(observer, ExperimentStreamEvent.newBuilder()
				.setRunId(runId)
				.setSequence(seq.incrementAndGet())
				.setKind(result.passed() ? EventKind.RUN_COMPLETED : EventKind.RUN_FAILED)
				.setScenarioId(spec.scenario())
				.setMessage(summary)
				.setTimestampIso(clock.instant().toString())
				.setPassed(result.passed())
				.setDurationMs(result.durationMs())
				.putAllMeasuredMetrics(metrics)
				.setReproCommand(spec.displayCommand())
				.build());
			observer.onCompleted();
		} catch (IllegalStateException ex) {
			observer.onError(Status.FAILED_PRECONDITION.withDescription(ex.getMessage()).asRuntimeException());
		} catch (RuntimeException ex) {
			observer.onError(Status.INTERNAL.withDescription(ex.getMessage() != null ? ex.getMessage() : "CLI execution error").asRuntimeException());
		}
	}

	private static void emit(StreamObserver<ExperimentStreamEvent> observer, ExperimentStreamEvent event) {
		if (!Context.current().isCancelled()) {
			observer.onNext(event);
		}
	}

	private static Map<String, String> toStringMetrics(Map<String, Object> raw) {
		Map<String, String> out = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : raw.entrySet()) {
			out.put(entry.getKey(), String.valueOf(entry.getValue()));
		}
		return out;
	}
}
