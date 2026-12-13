package com.settlebook.api.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Computes and verifies webhook HMAC-SHA256 signatures in constant time.
 *
 * Canonical input: "<unixTimestampSeconds>.<rawRequestBody>"
 * Signature header format: "v1=<64-char-lowercase-hex>"
 */
public final class WebhookHmacSigner {

	public static final String HEADER_TENANT_CODE = "X-Settlebook-Tenant-Code";
	public static final String HEADER_TIMESTAMP = "X-Settlebook-Timestamp";
	public static final String HEADER_SIGNATURE = "X-Settlebook-Signature";
	private static final String VERSION_PREFIX = "v1=";
	private static final String HMAC_ALGORITHM = "HmacSHA256";

	private WebhookHmacSigner() {
	}

	public static String sign(String secretKey, long timestampSeconds, byte[] rawBody) {
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			mac.init(new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
			mac.update((timestampSeconds + ".").getBytes(StandardCharsets.UTF_8));
			byte[] digest = mac.doFinal(rawBody);
			return VERSION_PREFIX + HexFormat.of().formatHex(digest);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Failed to compute HMAC-SHA256 signature", e);
		}
	}

	public static boolean verify(String secretKey, long timestampSeconds, byte[] rawBody, String providedSignature) {
		if (providedSignature == null || !providedSignature.startsWith(VERSION_PREFIX)) {
			return false;
		}
		String expected = sign(secretKey, timestampSeconds, rawBody);
		return MessageDigest.isEqual(
			expected.getBytes(StandardCharsets.UTF_8),
			providedSignature.getBytes(StandardCharsets.UTF_8)
		);
	}
}
