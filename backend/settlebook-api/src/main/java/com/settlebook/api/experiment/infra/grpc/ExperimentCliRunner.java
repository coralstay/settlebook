// ---
// title: settlebook-api/experiment/infra/grpc/ExperimentCliRunner
// description: '고정 화이트리스트 명령 식별자만 셸 미경유 ProcessBuilder로 실행하고 표준출력을 실시간 스트리밍하는 로컬 CLI 실행기'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2027-01-02'
// ---
// [왜] 웹 실험실에서 make/Python/Gradle 명령어를 직접 재현 실행하되, 임의 셸 문자열 주입(Command Injection)을
//   원천 차단하고 클라이언트 취소 시 하위 프로세스를 즉시 회수해야 한다.
// [동작] 고정 Map에 등록된 CLI 명령 식별자(CLI_EXP_REPORT_CHECK·CLI_EXP_COMPARE·CLI_EXP_UNIT_TESTS·CLI_EXP_GRADLE_*)만
//   인수 배열로 ProcessBuilder를 기동해 한 줄씩 lineSink에 전달하고, 취소 신호 또는 180초 초과 시 프로세스를 강제 종료한다.
// [확인] ExperimentGrpcIntegrationTest(실제 Python 화이트리스트 명령 실행·표준출력 스트리밍·미허용 명령 거부)로 검증한다.
// [한계] 저장소 루트의 scripts/ 디렉터리가 없는 경량 운영 컨테이너 이미지에서는 cli-enabled=false 또는 경로 부재로 안전 거부(fail-closed)된다.

package com.settlebook.api.experiment.infra.grpc;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whitelist-only, shell-free ProcessBuilder runner streaming local CLI experiment output line by line.
 */
@Component
class ExperimentCliRunner {

	private static final long MAX_CLI_TIMEOUT_SECONDS = 180L;
	private static final Map<String, CliCommandSpec> WHITELIST = buildWhitelist();

	private final boolean cliEnabled;

	ExperimentCliRunner(
		@Value("${settlebook.experiment.cli-enabled:true}") boolean cliEnabled
	) {
		this.cliEnabled = cliEnabled;
	}

	CliCommandSpec resolveAllowedCommand(String rawCommandId) {
		String key = rawCommandId == null ? "" : rawCommandId.trim().toUpperCase(Locale.ROOT);
		CliCommandSpec spec = WHITELIST.get(key);
		if (spec == null) {
			throw new IllegalArgumentException("허용되지 않은 CLI 명령 식별자입니다: " + rawCommandId + " (허용 목록: " + WHITELIST.keySet() + ")");
		}
		return spec;
	}

	CliExecutionResult execute(
		CliCommandSpec spec,
		Consumer<String> lineSink,
		BooleanSupplier isCancelled
	) {
		if (!cliEnabled) {
			throw new IllegalStateException("로컬 CLI 실행 엔진이 비활성화되어 있습니다 (settlebook.experiment.cli-enabled=false).");
		}
		Path repoRoot = resolveRepoRoot();
		long startNanos = System.nanoTime();
		Process process = startCommandProcess(spec, repoRoot);
		Thread watchdogThread = spawnTerminationWatchdog(process, isCancelled);
		List<String> capturedLines = streamProcessOutput(process, lineSink, isCancelled);
		int exitCode = awaitProcessExit(process, watchdogThread);
		long durationMillis = (System.nanoTime() - startNanos) / 1_000_000L;
		boolean wasCancelled = isCancelled.getAsBoolean();
		return new CliExecutionResult(exitCode == 0 && !wasCancelled, exitCode, wasCancelled, durationMillis, capturedLines);
	}

	private static Process startCommandProcess(CliCommandSpec spec, Path repoRoot) {
		ProcessBuilder processBuilder = new ProcessBuilder(spec.args());
		processBuilder.directory(repoRoot.toFile());
		processBuilder.redirectErrorStream(true);
		try {
			return processBuilder.start();
		} catch (IOException ioError) {
			throw new IllegalStateException("명령줄 프로세스 기동에 실패했습니다: " + ioError.getMessage(), ioError);
		}
	}

	private static Thread spawnTerminationWatchdog(Process process, BooleanSupplier isCancelled) {
		// Watchdog thread terminates child process immediately on gRPC client cancellation or timeout
		return Thread.ofVirtual().start(() -> monitorProcessLifetime(process, isCancelled));
	}

	private static void monitorProcessLifetime(Process process, BooleanSupplier isCancelled) {
		long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(MAX_CLI_TIMEOUT_SECONDS);
		while (process.isAlive()) {
			if (isCancelled.getAsBoolean() || System.nanoTime() > deadlineNanos) {
				destroyProcessTree(process);
				return;
			}
			try {
				Thread.sleep(100);
			} catch (InterruptedException interruptedException) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	private static void destroyProcessTree(Process process) {
		process.descendants().forEach(ProcessHandle::destroyForcibly);
		process.destroyForcibly();
	}

	private static List<String> streamProcessOutput(
		Process process,
		Consumer<String> lineSink,
		BooleanSupplier isCancelled
	) {
		List<String> capturedLines = new ArrayList<>();
		try (BufferedReader reader = new BufferedReader(
			new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)
		)) {
			String line;
			while ((line = reader.readLine()) != null) {
				if (isCancelled.getAsBoolean()) {
					process.destroyForcibly();
					break;
				}
				capturedLines.add(line);
				lineSink.accept(line);
			}
		} catch (IOException ioError) {
			if (!isCancelled.getAsBoolean()) {
				throw new IllegalStateException("명령줄 출력 스트림 읽기 중 오류가 발생했습니다: " + ioError.getMessage(), ioError);
			}
		}
		return capturedLines;
	}

	private static int awaitProcessExit(Process process, Thread watchdogThread) {
		try {
			boolean finished = process.waitFor(5, TimeUnit.SECONDS);
			if (!finished) {
				process.destroyForcibly();
				return -1;
			}
			return process.exitValue();
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			process.destroyForcibly();
			return -1;
		} finally {
			watchdogThread.interrupt();
		}
	}

	private Path resolveRepoRoot() {
		Path candidateDir = Path.of("").toAbsolutePath().normalize();
		for (int depth = 0; depth < 3 && candidateDir != null; depth++) {
			if (Files.isRegularFile(candidateDir.resolve("scripts/verification/run_concurrency_reconciliation_experiment.py"))) {
				return candidateDir;
			}
			candidateDir = candidateDir.getParent();
		}
		throw new IllegalStateException("저장소 루트(scripts/verification/run_concurrency_reconciliation_experiment.py)를 찾을 수 없어 로컬 CLI 실행이 불가합니다.");
	}

	private static Map<String, CliCommandSpec> buildWhitelist() {
		Map<String, CliCommandSpec> map = new LinkedHashMap<>();
		map.put("CLI_EXP_REPORT_CHECK", new CliCommandSpec(
			"CLI_EXP_REPORT_CHECK",
			"ALL",
			"make experiment-report-check",
			List.of("python3", "scripts/verification/run_concurrency_reconciliation_experiment.py", "--check-report")
		));
		map.put("CLI_EXP_COMPARE", new CliCommandSpec(
			"CLI_EXP_COMPARE",
			"ALL",
			"make experiment-compare BEFORE=docs/reports/experiments/baseline.json AFTER=docs/reports/experiments/after.json",
			List.of(
				"python3",
				"scripts/verification/run_concurrency_reconciliation_experiment.py",
				"--compare",
				"docs/reports/experiments/baseline.json",
				"docs/reports/experiments/after.json"
			)
		));
		map.put("CLI_EXP_UNIT_TESTS", new CliCommandSpec(
			"CLI_EXP_UNIT_TESTS",
			"ALL",
			"python3 -m unittest discover -s scripts -p 'test_run_concurrency*.py' -v",
			List.of("python3", "-m", "unittest", "discover", "-s", "scripts", "-p", "test_run_concurrency*.py", "-v")
		));
		for (String sc : List.of("C1", "C2", "C3", "R1", "R2", "R3", "R4", "ALL")) {
			String id = "CLI_EXP_GRADLE_" + sc;
			map.put(id, new CliCommandSpec(
				id,
				sc,
				"ALL".equals(sc) ? "make experiment" : "make experiment SCENARIO=" + sc,
				List.of(
					"python3",
					"scripts/verification/run_concurrency_reconciliation_experiment.py",
					"--scenario",
					sc,
					"--output",
					"backend/settlebook-api/build/reports/experiments/cli-live-" + sc.toLowerCase(Locale.ROOT) + ".json"
				)
			));
		}
		return Map.copyOf(map);
	}

	record CliCommandSpec(String id, String scenario, String displayCommand, List<String> args) {
	}

	record CliExecutionResult(boolean passed, int exitCode, boolean cancelled, long durationMs, List<String> lines) {
	}
}
