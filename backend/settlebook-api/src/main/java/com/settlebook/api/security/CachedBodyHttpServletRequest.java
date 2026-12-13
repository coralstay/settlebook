// ---
// title: settlebook-api/security/CachedBodyHttpServletRequest
// description: '웹훅 서명 검증과 하위 JSON 역직렬화가 동일 요청 본문을 재읽기하도록 감싸는 서블릿 래퍼'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 서블릿 InputStream은 한 번 읽으면 소진되므로 보안 필터가 원본 바이트로 HMAC-SHA256 서명을 검증한 뒤
//   컨트롤러가 동일한 요청 본문을 다시 JSON으로 역직렬화하려면 메모리에 바이트 배열을 캐싱해야 했다.
// [동작] 입력: 원본 HttpServletRequest → 처리: 생성 시점에 InputStream 전체를 바이트 배열로 읽어 보관하고
//   getInputStream/getReader 호출마다 ByteArrayInputStream 기반 새 스트림을 제공 → 출력: 재읽기 가능한 요청 래퍼 및 getCachedBody().
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   M3HardeningAndEdgeCaseTest(웹훅 HMAC 검증 후 JSON 본문 파싱 통합 테스트, ./gradlew check, 2026-12-13).
// [한계] 요청 본문 전체를 힙 메모리에 적재하며 최대 크기 상한 검사는 서블릿 컨테이너·프록시 설정에 의존하고,
//   비동기 서블릿 ReadListener는 지원하지 않는다(UnsupportedOperationException).

package com.settlebook.api.security;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Caches HTTP request body bytes so webhook HMAC verification and downstream JSON deserialization
 * inspect the exact same payload bytes without consuming the stream twice.
 */
public final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

	private final byte[] cachedBody;

	public CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
		super(request);
		this.cachedBody = request.getInputStream().readAllBytes();
	}

	public byte[] getCachedBody() {
		return cachedBody;
	}

	@Override
	public ServletInputStream getInputStream() {
		ByteArrayInputStream bais = new ByteArrayInputStream(cachedBody);
		return new ServletInputStream() {
			@Override
			public int read() {
				return bais.read();
			}

			@Override
			public boolean isFinished() {
				return bais.available() == 0;
			}

			@Override
			public boolean isReady() {
				return true;
			}

			@Override
			public void setReadListener(ReadListener readListener) {
				throw new UnsupportedOperationException("Async read listener not supported");
			}
		};
	}

	@Override
	public BufferedReader getReader() {
		return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
	}
}
