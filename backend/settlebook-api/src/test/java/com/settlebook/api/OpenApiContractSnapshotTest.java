// ---
// title: settlebook-api/test/OpenApiContractSnapshotTest
// description: '실시간 /v3/api-docs 출력과 커밋된 contracts/openapi/settlebook-v1.openapi.json 계약을 스키마 필드 단위까지 대조하는 L4 API 계약 회귀 테스트'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-14'
// updated_date: '2027-01-02'
// ---
// [왜] 백엔드 컨트롤러나 DTO 수정 시 프론트엔드(Next.js)와 외부 연동 클라이언트가 의존하는 OpenAPI 3 계약이 의도치 않게
//   바뀌는 것(Breaking Change)을 빌드 시점에 막아야 한다. 경로·메서드·스키마 이름만 보면 필드 이름 변경·타입 변경·형식
//   변경·필수 여부 변경·열거값 변경을 놓치므로, 프론트엔드가 같은 계약 파일로 테스트하려면 필드 단위 일치가 필요하다.
// [동작] /v3/api-docs 실시간 JSON과 저장소 루트 계약 파일을 파싱해 paths(파라미터·요청 본문·응답 코드·응답 스키마)와
//   components.schemas 전체를 재귀 비교한다. 문서용 문구(description·summary·example·examples·externalDocs)만 무시하되
//   properties·schemas·paths·responses·content 아래의 이름 맵에서는 같은 이름의 필드(예: description 필드)도 비교한다.
//   파라미터 배열은 in+name으로, required·enum 배열은 순서 없이 비교하고, 차이를 "위치: 계약=… 실서버=…" 목록으로 보고한다.
// [확인] 이 테스트 파일 자체 실행(./gradlew :settlebook-api:test --tests OpenApiContractSnapshotTest). 처음 실행에서 이름만
//   보던 이전 검사가 놓친 실서버·계약 차이 17건(입력 상한 maximum·maxLength·enum 추가 등)을 잡아 계약을 갱신했고, 비교기 자체는
//   comparatorReportsFieldLevelDriftThatNameOnlyChecksMiss로 고정했다(2026-12-15).
// [한계] 의도적으로 API를 바꿀 때는 이 테스트가 남긴 build/openapi/live-api-docs.json으로
//   scripts/ci/update_openapi_contract.py를 돌려 계약 파일을 갱신하고 함께 커밋해야 한다. 계약 자체가 required·nullable을
//   거의 선언하지 않아 필드 필수 여부는 springdoc이 내보내는 수준까지만 고정된다.

package com.settlebook.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * L4 OpenAPI 3 Contract Test guarding against silent breaking API changes down to individual schema fields.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class OpenApiContractSnapshotTest {

	private static final Set<String> DOC_ONLY_KEYWORDS = Set.of("description", "summary", "example", "examples", "externalDocs");
	private static final Set<String> NAME_MAP_KEYWORDS = Set.of("properties", "schemas", "paths", "responses", "content", "patternProperties");
	private static final Set<String> UNORDERED_ARRAYS = Set.of("required", "enum", "type");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	void livePathsOperationsAndSchemasMatchCommittedContractFieldByField() throws Exception {
		JsonNode committed = objectMapper.readTree(Files.readString(resolveContractPath()));
		MvcResult liveResult = mockMvc.perform(get("/v3/api-docs"))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode live = objectMapper.readTree(liveResult.getResponse().getContentAsString());
		Path liveSnapshot = Path.of("build", "openapi", "live-api-docs.json");
		Files.createDirectories(liveSnapshot.getParent());
		Files.writeString(liveSnapshot, liveResult.getResponse().getContentAsString());

		List<String> differences = new ArrayList<>();
		diff("paths", committed.get("paths"), live.get("paths"), true, differences);
		diff("components.schemas", committed.get("components").get("schemas"), live.get("components").get("schemas"), true, differences);

		assertThat(differences)
			.as("Live OpenAPI must match contracts/openapi/settlebook-v1.openapi.json field by field. "
				+ "If the change is intentional, run: python3 scripts/ci/update_openapi_contract.py "
				+ "(reads backend/settlebook-api/build/openapi/live-api-docs.json written by this test)")
			.isEmpty();
	}

	@Test
	void comparatorReportsFieldLevelDriftThatNameOnlyChecksMiss() throws Exception {
		JsonNode committed = objectMapper.readTree("""
			{"VoucherView":{"type":"object","required":["id","status"],"properties":{
			  "id":{"type":"string","format":"uuid"},
			  "status":{"type":"string","enum":["SENT","FAILED"]},
			  "description":{"type":"string","description":"memo"}}}}
			""");
		JsonNode live = objectMapper.readTree("""
			{"VoucherView":{"type":"object","required":["status"],"properties":{
			  "id":{"type":"string"},
			  "status":{"type":"string","enum":["FAILED","SENT","PENDING"]},
			  "totalKrw":{"type":"integer","format":"int64"},
			  "description":{"type":"integer","description":"changed prose is ignored"}}}}
			""");

		List<String> differences = new ArrayList<>();
		diff("components.schemas", committed, live, true, differences);

		assertThat(differences).containsExactlyInAnyOrder(
			"components.schemas.VoucherView.properties.description.type: 계약=\"string\" 실서버=\"integer\"",
			"components.schemas.VoucherView.properties.id.format: 실서버에서 사라짐 (계약=\"uuid\")",
			"components.schemas.VoucherView.properties.status.enum: 계약=[\"FAILED\",\"SENT\"] 실서버=[\"FAILED\",\"PENDING\",\"SENT\"]",
			"components.schemas.VoucherView.properties.totalKrw: 계약에 없는 항목이 실서버에 추가됨 -> {\"type\":\"integer\",\"format\":\"int64\"}",
			"components.schemas.VoucherView.required: 계약=[\"id\",\"status\"] 실서버=[\"status\"]"
		);
	}

	private void diff(String at, JsonNode committed, JsonNode live, boolean nameMap, List<String> out) {
		boolean committedMissing = committed == null || committed.isMissingNode();
		boolean liveMissing = live == null || live.isMissingNode();
		if (committedMissing && liveMissing) {
			return;
		}
		if (committedMissing) {
			out.add(at + ": 계약에 없는 항목이 실서버에 추가됨 -> " + live);
			return;
		}
		if (liveMissing) {
			out.add(at + ": 실서버에서 사라짐 (계약=" + committed + ")");
			return;
		}
		if (committed.isObject() && live.isObject()) {
			Set<String> keys = new TreeSet<>(committed.propertyNames());
			keys.addAll(live.propertyNames());
			for (String key : keys) {
				if (!nameMap && DOC_ONLY_KEYWORDS.contains(key)) {
					continue;
				}
				diff(at + "." + key, committed.get(key), live.get(key), !nameMap && NAME_MAP_KEYWORDS.contains(key), out);
			}
			return;
		}
		if (committed.isArray() && live.isArray()) {
			String keyword = at.substring(at.lastIndexOf('.') + 1);
			if (UNORDERED_ARRAYS.contains(keyword)) {
				Set<String> committedValues = sortedValues(committed);
				Set<String> liveValues = sortedValues(live);
				if (!committedValues.equals(liveValues)) {
					out.add(at + ": 계약=" + committedValues.stream().toList().toString().replace(", ", ",")
						+ " 실서버=" + liveValues.stream().toList().toString().replace(", ", ","));
				}
				return;
			}
			if (keyword.equals("parameters")) {
				Map<String, JsonNode> committedByKey = parametersByKey(committed);
				Map<String, JsonNode> liveByKey = parametersByKey(live);
				Set<String> keys = new TreeSet<>(committedByKey.keySet());
				keys.addAll(liveByKey.keySet());
				for (String key : keys) {
					diff(at + "[" + key + "]", committedByKey.get(key), liveByKey.get(key), false, out);
				}
				return;
			}
			int size = Math.max(committed.size(), live.size());
			for (int i = 0; i < size; i++) {
				diff(at + "[" + i + "]", committed.get(i), live.get(i), false, out);
			}
			return;
		}
		if (!committed.equals(live)) {
			out.add(at + ": 계약=" + committed + " 실서버=" + live);
		}
	}

	private Set<String> sortedValues(JsonNode array) {
		Set<String> values = new TreeSet<>();
		array.forEach(value -> values.add(value.toString()));
		return values;
	}

	private Map<String, JsonNode> parametersByKey(JsonNode parameters) {
		Map<String, JsonNode> byKey = new LinkedHashMap<>();
		parameters.forEach(parameter -> byKey.put(parameter.path("in").asString() + ":" + parameter.path("name").asString(), parameter));
		return byKey;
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
}
