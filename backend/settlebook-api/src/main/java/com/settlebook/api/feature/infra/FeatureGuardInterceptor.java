// ---
// title: settlebook-api/feature/infra/FeatureGuardInterceptor
// description: '@RequiresFeature 애노테이션을 서버 요청 진입 시점에 강제하고 비운영 환경 noindex 헤더를 부착하는 인터셉터'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-15'
// updated_date: '2026-12-25'
// ---
// [왜] 컨트롤러 메서드 실행 전 단계에서 테넌트·역할별 기능 권한을 일괄 검증해 미허용 API 호출을 차단하고,
//   개발·프리뷰 환경 응답이 검색 엔진에 색인되지 않도록 X-Robots-Tag 헤더를 자동 부착한다.
// [동작] HandlerMethod에서 메서드/클래스 @RequiresFeature를 조회해 FeatureFlagService.requireEnabled()를 실행한다.
// [확인] FeatureFlagServiceTest 슬라이스 테스트 및 ArchitectureBoundaryTest로 검증한다.
// [한계] Spring MVC 디스패처 서블릿을 거치는 경로(/api/**)에만 적용된다.

package com.settlebook.api.feature.infra;

import com.settlebook.api.feature.application.FeatureFlagService;
import com.settlebook.api.feature.domain.RequiresFeature;
import com.settlebook.api.tenancy.domain.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
@RequiredArgsConstructor
public class FeatureGuardInterceptor implements HandlerInterceptor {

	private final FeatureFlagService featureFlagService;

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		if (!featureFlagService.isProduction()) {
			response.setHeader("X-Robots-Tag", "noindex, nofollow");
		}
		if (!(handler instanceof HandlerMethod handlerMethod)) {
			return true;
		}
		RequiresFeature required = handlerMethod.getMethodAnnotation(RequiresFeature.class);
		if (required == null) {
			required = handlerMethod.getBeanType().getAnnotation(RequiresFeature.class);
		}
		if (required == null) {
			return true;
		}
		UUID tenantId = TenantContext.get().orElse(null);
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		String role = featureFlagService.extractRole(auth);
		featureFlagService.requireEnabled(required.value(), tenantId, role);
		return true;
	}
}
