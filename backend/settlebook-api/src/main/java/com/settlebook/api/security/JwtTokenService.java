package com.settlebook.api.security;

import com.settlebook.api.domain.tenant.UserEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
public class JwtTokenService {

	private static final SecureRandom SECURE_RANDOM = new SecureRandom();

	private final JwtEncoder jwtEncoder;
	private final SecurityProperties properties;

	public JwtTokenService(JwtEncoder jwtEncoder, SecurityProperties properties) {
		this.jwtEncoder = jwtEncoder;
		this.properties = properties;
	}

	public IssuedAccessToken issueAccessToken(UserEntity user, Instant now) {
		Instant expiresAt = now.plus(properties.jwt().accessTokenTtl());
		JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
			.id(UUID.randomUUID().toString())
			.issuer(properties.jwt().issuer())
			.issuedAt(now)
			.expiresAt(expiresAt)
			.subject(user.getId().toString())
			.claim("email", user.getEmail())
			.claim("role", user.getRole());

		if (user.getTenantId() != null) {
			claims.claim("tenant_id", user.getTenantId().toString());
		}

		String tokenValue = jwtEncoder.encode(JwtEncoderParameters.from(claims.build())).getTokenValue();
		return new IssuedAccessToken(tokenValue, expiresAt);
	}

	public String generateOpaqueRefreshToken() {
		byte[] bytes = new byte[32];
		SECURE_RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	public String sha256Hex(String rawToken) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 algorithm unavailable", e);
		}
	}

	public record IssuedAccessToken(String token, Instant expiresAt) {
	}
}
