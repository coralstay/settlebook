// ---
// title: settlebook-api/config/OpenApiConfig
// description: 'OpenAPI 3 문서 메타데이터와 Bearer JSON 웹 토큰 보안 스키마 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] springdoc-openapi가 생성하는 /v3/api-docs 명세와 Swagger UI에서 서비스 설명과 Bearer JSON
//   웹 토큰 인증 헤더 입력 기능을 일관되게 제공해야 한다.
// [동작] OpenAPI 빈을 등록해 문서 제목(Settlebook Delivery Settlement & Accounting API), 버전(1.0.0),
//   설명을 설정하고 HTTP Bearer JSON 웹 토큰 방식의 bearerAuth 보안 스키마와 전역 보안 요구 사항을 부착한다.
// [확인] M4ReconciliationAndQueryOptimizationTest에서 인증 없이 GET /v3/api-docs 호출 시 HTTP 200과
//   info.title 일치 여부를 검증했고, SettlebookApiApplicationTests 및 ArchitectureBoundaryTest를 통과함.
// [한계] 모든 경로에 bearerAuth 전역 보안 요구 사항을 부여하므로 공개 인증 엔드포인트나 웹훅 해시 기반
//   메시지 인증 코드 헤더 스키마는 OpenAPI 문서상 별도 보안 스키마로 분리 표기되지 않는다.

package com.settlebook.api.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

	@Bean
	OpenAPI settlebookOpenApi() {
		return new OpenAPI()
			.info(new Info()
				.title("Settlebook Delivery Settlement & Accounting API")
				.version("1.0.0")
				.description("Multi-tenant delivery sales settlement, double-entry bookkeeping, 3-way reconciliation, and ERP voucher automation API"))
			.addSecurityItem(new SecurityRequirement().addList("bearerAuth"))
			.components(new Components()
				.addSecuritySchemes("bearerAuth", new SecurityScheme()
					.type(SecurityScheme.Type.HTTP)
					.scheme("bearer")
					.bearerFormat("JWT")));
	}
}
