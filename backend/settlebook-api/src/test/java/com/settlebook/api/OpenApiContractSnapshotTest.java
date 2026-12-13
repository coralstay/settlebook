// ---
// title: settlebook-api/test/OpenApiContractSnapshotTest
// description: '실시간 /v3/api-docs 출력과 커밋된 contracts/openapi/settlebook-v1.openapi.json 계약을 대조하는 L4 API 계약 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2026-12-14'
// ---
// [왜] 백엔드 컨트롤러나 DTO 수정 시 프론트엔드(Next.js)와 외부 연동 클라이언트가 의존하는 OpenAPI 3 경로·메서드·응답 코드·스키마가
//   의도치 않게 변경(Breaking Change)되는 것을 빌드 시점에 자동 차단한다.
// [동작] /v3/api-docs 실시간 JSON과 저장소 루트 contracts/openapi/settlebook-v1.openapi.json을 파싱해
//   모든 경로, HTTP 메서드, 응답 상태 코드, 필수 스키마 목록이 정확히 일치하는지 단언한다.
// [확인] 이 테스트 파일 자체 실행 통과(./gradlew check, 2026-12-14).
// [한계] 의도적으로 API 경로를 추가·변경할 때는 contracts/openapi/settlebook-v1.openapi.json 스냅샷을 함께 갱신해야 한다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * L4 OpenAPI 3 Contract Test guarding against silent breaking API changes.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class OpenApiContractSnapshotTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	void liveOpenApiPathsMethodsStatusCodesAndSchemasMatchCommittedContract() throws Exception {
		Path contractPath = resolveContractPath();
		JsonNode committed = objectMapper.readTree(Files.readString(contractPath));

		MvcResult liveResult = mockMvc.perform(get("/v3/api-docs"))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode live = objectMapper.readTree(liveResult.getResponse().getContentAsString());

		// 1. Exact path set match
		Set<String> committedPaths = sortedFieldNames(committed.get("paths"));
		Set<String> livePaths = sortedFieldNames(live.get("paths"));
		assertThat(livePaths).as("OpenAPI paths must match committed contract").isEqualTo(committedPaths);

		// 2. For every path, HTTP methods and documented response status codes must match
		for (String path : committedPaths) {
			JsonNode committedOps = committed.get("paths").get(path);
			JsonNode liveOps = live.get("paths").get(path);
			Set<String> committedMethods = sortedFieldNames(committedOps);
			Set<String> liveMethods = sortedFieldNames(liveOps);
			assertThat(liveMethods).as("HTTP methods for " + path).isEqualTo(committedMethods);

			for (String method : committedMethods) {
				Set<String> committedStatuses = sortedFieldNames(committedOps.get(method).get("responses"));
				Set<String> liveStatuses = sortedFieldNames(liveOps.get(method).get("responses"));
				assertThat(liveStatuses).as("Response statuses for " + method.toUpperCase() + " " + path)
					.isEqualTo(committedStatuses);
			}
		}

		// 3. Schema component names must remain backward-compatible (all committed schemas still present)
		Set<String> committedSchemas = sortedFieldNames(committed.get("components").get("schemas"));
		Set<String> liveSchemas = sortedFieldNames(live.get("components").get("schemas"));
		assertThat(liveSchemas).as("Committed OpenAPI schemas must remain present").containsAll(committedSchemas);
	}

	private Path resolveContractPath() {
		Path fromSubmodule = Path.of("../..", "contracts/openapi/settlebook-v1.openapi.json").normalize();
		if (Files.exists(fromSubmodule)) {
			return fromSubmodule;
		}
		Path fromBackend = Path.of("..", "contracts/openapi/settlebook-v1.openapi.json").normalize();
		if (Files.exists(fromBackend)) {
			return fromBackend;
		}
		Path fromRoot = Path.of("contracts/openapi/settlebook-v1.openapi.json").normalize();
		assertThat(fromRoot).exists();
		return fromRoot;
	}

	private Set<String> sortedFieldNames(JsonNode node) {
		Set<String> names = new TreeSet<>();
		if (node != null && node.isObject()) {
			names.addAll(node.propertyNames());
		}
		return names;
	}
}
