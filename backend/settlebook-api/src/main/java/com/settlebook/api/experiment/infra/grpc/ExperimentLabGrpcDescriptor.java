// ---
// title: settlebook-api/experiment/infra/grpc/ExperimentLabGrpcDescriptor
// description: 'contracts/proto/experiment_lab.proto와 1:1 일치하는 gRPC MethodDescriptor·ProtoUtils 마샬러 정의'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-17'
// updated_date: '2026-12-24'
// ---
// [왜] Apple Silicon(arm64) 환경에서 x86_64 전용 protoc-gen-grpc-java 바이너리에 의존하지 않고도
//   protoc로 생성한 정식 Protocol Buffers 메시지 클래스와 표준 gRPC HTTP/2 와이어 규격을 완벽히 결합해야 한다.
// [동작] settlebook.experiment.v1.ExperimentLabGrpcService의 StreamExperimentRun(SERVER_STREAMING)과
//   ListExperimentRuns(UNARY) MethodDescriptor를 ProtoUtils.marshaller로 구성해 서버·테스트 클라이언트가 공유한다.
// [확인] ExperimentGrpcIntegrationTest(실제 Netty gRPC 서버 ↔ 표준 gRPC 클라이언트 및 @grpc/grpc-js 상호 운용)로 검증한다.
// [한계] contracts/proto/experiment_lab.proto에 새 RPC 메서드를 추가할 때는 이 디스크립터에도 동일 메서드를 등록해야 한다.

package com.settlebook.api.experiment.infra.grpc;

import com.settlebook.api.proto.experiment.ExperimentStreamEvent;
import com.settlebook.api.proto.experiment.ListExperimentRunsRequest;
import com.settlebook.api.proto.experiment.ListExperimentRunsResponse;
import com.settlebook.api.proto.experiment.StreamExperimentRequest;
import io.grpc.MethodDescriptor;
import io.grpc.protobuf.ProtoUtils;

/**
 * Standard gRPC MethodDescriptors wired directly to protoc-generated Protocol Buffers messages,
 * 100% wire-compatible with contracts/proto/experiment_lab.proto across ARM64 and AMD64 without Rosetta.
 */
final class ExperimentLabGrpcDescriptor {

	static final String SERVICE_NAME = "settlebook.experiment.v1.ExperimentLabGrpcService";

	static final MethodDescriptor<StreamExperimentRequest, ExperimentStreamEvent> STREAM_EXPERIMENT_RUN =
		MethodDescriptor.<StreamExperimentRequest, ExperimentStreamEvent>newBuilder()
			.setType(MethodDescriptor.MethodType.SERVER_STREAMING)
			.setFullMethodName(MethodDescriptor.generateFullMethodName(SERVICE_NAME, "StreamExperimentRun"))
			.setSampledToLocalTracing(true)
			.setRequestMarshaller(ProtoUtils.marshaller(StreamExperimentRequest.getDefaultInstance()))
			.setResponseMarshaller(ProtoUtils.marshaller(ExperimentStreamEvent.getDefaultInstance()))
			.build();

	static final MethodDescriptor<ListExperimentRunsRequest, ListExperimentRunsResponse> LIST_EXPERIMENT_RUNS =
		MethodDescriptor.<ListExperimentRunsRequest, ListExperimentRunsResponse>newBuilder()
			.setType(MethodDescriptor.MethodType.UNARY)
			.setFullMethodName(MethodDescriptor.generateFullMethodName(SERVICE_NAME, "ListExperimentRuns"))
			.setSampledToLocalTracing(true)
			.setRequestMarshaller(ProtoUtils.marshaller(ListExperimentRunsRequest.getDefaultInstance()))
			.setResponseMarshaller(ProtoUtils.marshaller(ListExperimentRunsResponse.getDefaultInstance()))
			.build();

	private ExperimentLabGrpcDescriptor() {
	}
}
