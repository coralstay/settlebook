// ---
// title: settlebook-api/experiment/infra/grpc/ExperimentGrpcServerLifecycle
// description: 'Netty 기반 임베디드 gRPC 서버의 기동·정상 종료 수명 주기를 Spring SmartLifecycle로 관리하는 컴포넌트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-25'
// ---
// [왜] Spring MVC HTTP 서버(8080)와 별도로 Protocol Buffers 서버 스트리밍을 처리하는 Netty gRPC 서버(기본 9091)가
//   애플리케이션 기동 시 자동 바인딩되고 종료 시 진행 중인 RPC를 안전하게 드레인해야 한다.
// [동작] settlebook.grpc.enabled=true일 때 NettyServerBuilder에 JwtGrpcServerInterceptor를 장착한
//   ExperimentLabGrpcEndpoint를 등록해 시작하고, stop()에서 5초 유예 후 정상 종료한다.
// [확인] ExperimentGrpcIntegrationTest(임시 포트 0 바인딩·실제 Netty gRPC 호출·정상 종료)로 검증한다.
// [한계] 평문 HTTP/2(클러스터 내부·로컬 브리지 전용)로 바인딩하며 외부 직접 노출 시 TLS 종단이 앞단에 필요하다.

package com.settlebook.api.experiment.infra.grpc;

import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Manages the embedded Netty gRPC server lifecycle inside Spring Boot.
 */
@Slf4j
@Component
public class ExperimentGrpcServerLifecycle implements SmartLifecycle {

	private final ExperimentLabGrpcEndpoint endpoint;
	private final JwtGrpcServerInterceptor jwtInterceptor;
	private final boolean enabled;
	private final int configuredPort;
	private final AtomicBoolean running = new AtomicBoolean(false);
	private Server server;

	public ExperimentGrpcServerLifecycle(
		ExperimentLabGrpcEndpoint endpoint,
		JwtGrpcServerInterceptor jwtInterceptor,
		@Value("${settlebook.grpc.enabled:true}") boolean enabled,
		@Value("${settlebook.grpc.port:9091}") int configuredPort
	) {
		this.endpoint = endpoint;
		this.jwtInterceptor = jwtInterceptor;
		this.enabled = enabled;
		this.configuredPort = configuredPort;
	}

	@Override
	public void start() {
		if (!enabled || !running.compareAndSet(false, true)) {
			return;
		}
		try {
			this.server = NettyServerBuilder.forPort(configuredPort)
				.addService(ServerInterceptors.intercept(endpoint, jwtInterceptor))
				.build()
				.start();
			log.info("Started ExperimentLab Netty gRPC server on port {}", server.getPort());
		} catch (IOException exception) {
			running.set(false);
			throw new IllegalStateException("Failed to start ExperimentLab gRPC server on port " + configuredPort, exception);
		}
	}

	@Override
	public void stop() {
		if (!running.compareAndSet(true, false) || server == null) {
			return;
		}
		server.shutdown();
		try {
			if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
				server.shutdownNow();
			}
		} catch (InterruptedException ie) {
			Thread.currentThread().interrupt();
			server.shutdownNow();
		}
		log.info("Stopped ExperimentLab Netty gRPC server");
	}

	@Override
	public boolean isRunning() {
		return running.get();
	}

	public int actualPort() {
		return server != null ? server.getPort() : -1;
	}
}
