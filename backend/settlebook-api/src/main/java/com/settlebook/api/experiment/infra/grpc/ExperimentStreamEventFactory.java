// ---
// title: settlebook-api/experiment/infra/grpc/ExperimentStreamEventFactory
// description: 'gRPC 실시간 실험 스트리밍용 Protocol Buffers 이벤트 빌더와 예외-상태 매핑을 전담하는 팩토리'
// authors: [coralstay, ai-antigravity]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-23'
// updated_date: '2026-12-24'
// ---
// [왜] ExperimentLabGrpcEndpoint가 이벤트 빌더 체이닝, 시퀀스 증가, 취소 검사, gRPC Status 예외 변환까지
//   한 메서드에 몰아 두어 streamJvmRun(111줄·CC 18)과 streamCliRun(74줄·CC 8)이 복잡도 상한을 초과했다.
// [동작] ExperimentStreamEvent의 RUN_STARTED·SCENARIO_STARTED·LOG_LINE·SCENARIO_COMPLETED·RUN_COMPLETED/FAILED
//   메시지를 생성하고 취소되지 않은 스트림에만 전달하며, 실행 예외를 gRPC Status로 변환한다.
// [확인] ExperimentLabIntegrationTest 및 checkstyleMain으로 검증한다.
// [한계] gRPC 프로토콜 메시지 조립만 담당하며 권한 검증과 실행 엔진 제어는 ExperimentLabGrpcEndpoint에 둔다.

package com.settlebook.api.experiment.infra.grpc;

import com.settlebook.api.experiment.application.ExperimentViews.ScenarioExecutionResultView;
import com.settlebook.api.proto.experiment.EventKind;
import com.settlebook.api.proto.experiment.ExperimentStreamEvent;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Factory assembling Protocol Buffers stream events and status errors for ExperimentLabGrpcEndpoint.
 */
@Component
@RequiredArgsConstructor
class ExperimentStreamEventFactory {

	private final Clock clock;

	void emitSimple(
		StreamObserver<ExperimentStreamEvent> observer,
		String runId,
		AtomicLong sequenceCounter,
		EventKind eventKind,
		String scenarioId,
		String message
	) {
		emitIfActive(observer, ExperimentStreamEvent.newBuilder()
			.setRunId(runId)
			.setSequence(sequenceCounter.incrementAndGet())
			.setKind(eventKind)
			.setScenarioId(scenarioId)
			.setMessage(message)
			.setTimestampIso(clock.instant().toString())
			.build());
	}

	void emitRunStartedWithCommand(
		StreamObserver<ExperimentStreamEvent> observer,
		String runId,
		AtomicLong sequenceCounter,
		String scenarioId,
		String message,
		String reproCommand
	) {
		emitIfActive(observer, ExperimentStreamEvent.newBuilder()
			.setRunId(runId)
			.setSequence(sequenceCounter.incrementAndGet())
			.setKind(EventKind.RUN_STARTED)
			.setScenarioId(scenarioId)
			.setMessage(message)
			.setTimestampIso(clock.instant().toString())
			.setReproCommand(reproCommand)
			.build());
	}

	void emitScenarioCompleted(
		StreamObserver<ExperimentStreamEvent> observer,
		String runId,
		AtomicLong sequenceCounter,
		String scenarioId,
		ScenarioExecutionResultView result,
		Map<String, String> stringMetrics
	) {
		emitIfActive(observer, ExperimentStreamEvent.newBuilder()
			.setRunId(runId)
			.setSequence(sequenceCounter.incrementAndGet())
			.setKind(EventKind.SCENARIO_COMPLETED)
			.setScenarioId(scenarioId)
			.setMessage(result.summary())
			.setTimestampIso(clock.instant().toString())
			.setPassed(result.passed())
			.setDurationMs(result.durationMs())
			.putAllMeasuredMetrics(stringMetrics)
			.addAllAssertions(result.assertions())
			.setReproCommand(result.reproCommand())
			.build());
	}

	void emitRunFinished(
		StreamObserver<ExperimentStreamEvent> observer,
		RunCompletionSpec completionSpec
	) {
		emitIfActive(observer, ExperimentStreamEvent.newBuilder()
			.setRunId(completionSpec.runId())
			.setSequence(completionSpec.sequenceCounter().incrementAndGet())
			.setKind(completionSpec.allPassed() ? EventKind.RUN_COMPLETED : EventKind.RUN_FAILED)
			.setScenarioId(completionSpec.scenarioId())
			.setMessage(completionSpec.summary())
			.setTimestampIso(clock.instant().toString())
			.setPassed(completionSpec.allPassed())
			.setDurationMs(completionSpec.totalDurationMs())
			.putAllMeasuredMetrics(completionSpec.measuredMetrics())
			.setReproCommand(completionSpec.reproCommand())
			.build());
	}

	static void emitError(StreamObserver<ExperimentStreamEvent> observer, RuntimeException failure, String fallbackMessage) {
		Status grpcStatus = switch (failure) {
			case IllegalArgumentException invalidArgument -> Status.INVALID_ARGUMENT.withDescription(invalidArgument.getMessage());
			case IllegalStateException failedPrecondition -> Status.FAILED_PRECONDITION.withDescription(failedPrecondition.getMessage());
			default -> Status.INTERNAL.withDescription(failure.getMessage() != null ? failure.getMessage() : fallbackMessage);
		};
		observer.onError(grpcStatus.asRuntimeException());
	}

	static Map<String, String> toStringMetrics(Map<String, Object> rawMetrics) {
		Map<String, String> stringMetrics = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : rawMetrics.entrySet()) {
			stringMetrics.put(entry.getKey(), String.valueOf(entry.getValue()));
		}
		return stringMetrics;
	}

	private static void emitIfActive(StreamObserver<ExperimentStreamEvent> observer, ExperimentStreamEvent event) {
		if (!Context.current().isCancelled()) {
			observer.onNext(event);
		}
	}

	record RunCompletionSpec(
		String runId,
		AtomicLong sequenceCounter,
		String scenarioId,
		boolean allPassed,
		long totalDurationMs,
		String summary,
		Map<String, String> measuredMetrics,
		String reproCommand
	) {
	}
}
