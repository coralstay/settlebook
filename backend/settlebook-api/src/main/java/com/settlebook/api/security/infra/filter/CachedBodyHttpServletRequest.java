// ---
// title: settlebook-api/security/infra/filter/CachedBodyHttpServletRequest
// description: '웹훅 서명 검증과 하위 JSON 역직렬화가 동일 요청 본문을 재읽기하도록 감싸는 서블릿 래퍼'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-24'
// ---
// [왜] 서블릿 InputStream은 한 번 읽으면 소진되므로 보안 필터가 원본 바이트로 HMAC-SHA256 서명을 검증한 뒤
//   컨트롤러가 동일한 요청 본문을 다시 JSON으로 역직렬화하려면 메모리에 바이트 배열을 캐싱해야 하며,
//   초대형 본문으로 인한 힙 메모리 고갈(OOM DoS)을 막기 위해 최대 바이트 상한을 강제해야 했다.
// [동작] 입력: 원본 HttpServletRequest 및 최대 허용 바이트 수(기본 256 KiB) → 처리: maxBytes+1까지만 버퍼링하며
//   상한 초과 시 PayloadTooLargeException을 던지고, 정상 크기면 getInputStream/getReader마다 ByteArrayInputStream 제공 →
//   출력: 재읽기 가능한 요청 래퍼 및 getCachedBody().
// [확인] M2SecurityAndRulesIntegrationTest · M3EndToEndPipelineIntegrationTest ·
//   M3HardeningAndEdgeCaseTest(256 KiB 초과 413 거부 포함, ./gradlew check, 2026-12-14).
// [한계] 비동기 서블릿 ReadListener는 지원하지 않는다(UnsupportedOperationException).

package com.settlebook.api.security.infra.filter;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Caches bounded HTTP request body bytes so webhook HMAC verification and downstream JSON deserialization
 * inspect the exact same payload bytes without allowing unbounded heap memory exhaustion (OWASP API4).
 */
public final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

	public static final int DEFAULT_MAX_BODY_BYTES = 262_144; // 256 KiB

	private final byte[] cachedBody;

	public CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
		this(request, DEFAULT_MAX_BODY_BYTES);
	}

	public CachedBodyHttpServletRequest(HttpServletRequest request, int maxBodyBytes) throws IOException {
		super(request);
		long contentLength = request.getContentLengthLong();
		if (contentLength > maxBodyBytes) {
			throw new PayloadTooLargeException(maxBodyBytes);
		}
		this.cachedBody = readBounded(request.getInputStream(), maxBodyBytes);
	}

	private static byte[] readBounded(InputStream in, int maxBodyBytes) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBodyBytes, 8192));
		byte[] buffer = new byte[4096];
		int total = 0;
		int read;
		while ((read = in.read(buffer)) != -1) {
			total += read;
			if (total > maxBodyBytes) {
				throw new PayloadTooLargeException(maxBodyBytes);
			}
			out.write(buffer, 0, read);
		}
		return out.toByteArray();
	}

	public static final class PayloadTooLargeException extends IOException {
		private final int maxBodyBytes;

		public PayloadTooLargeException(int maxBodyBytes) {
			super("Webhook payload exceeds maximum allowed size of " + maxBodyBytes + " bytes");
			this.maxBodyBytes = maxBodyBytes;
		}

		public int getMaxBodyBytes() {
			return maxBodyBytes;
		}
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
