package com.settlebook.api.security;

import com.settlebook.api.domain.auth.RefreshTokenEntity;
import com.settlebook.api.domain.auth.RefreshTokenRepository;
import com.settlebook.api.domain.tenant.UserEntity;
import com.settlebook.api.domain.tenant.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

	private static final Logger log = LoggerFactory.getLogger(AuthService.class);

	private final UserRepository userRepository;
	private final RefreshTokenRepository refreshTokenRepository;
	private final RefreshTokenRevocationService revocationService;
	private final PasswordEncoder passwordEncoder;
	private final JwtTokenService jwtTokenService;
	private final SecurityProperties securityProperties;
	private final Clock clock;

	public AuthService(
		UserRepository userRepository,
		RefreshTokenRepository refreshTokenRepository,
		RefreshTokenRevocationService revocationService,
		PasswordEncoder passwordEncoder,
		JwtTokenService jwtTokenService,
		SecurityProperties securityProperties
	) {
		this.userRepository = userRepository;
		this.refreshTokenRepository = refreshTokenRepository;
		this.revocationService = revocationService;
		this.passwordEncoder = passwordEncoder;
		this.jwtTokenService = jwtTokenService;
		this.securityProperties = securityProperties;
		this.clock = Clock.systemUTC();
	}

	@Transactional
	public AuthTokens login(String email, String rawPassword) {
		UserEntity user = userRepository.findByEmailIgnoreCase(email)
			.orElseThrow(() -> new BadCredentialsException("Invalid credentials"));

		if (!user.isEnabled() || !passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
			throw new BadCredentialsException("Invalid credentials");
		}

		Instant now = clock.instant();
		UUID familyId = UUID.randomUUID();
		return issueSessionTokens(user, familyId, now);
	}

	@Transactional
	public AuthTokens refresh(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			throw new BadCredentialsException("Missing refresh token");
		}

		Instant now = clock.instant();
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);
		RefreshTokenEntity existing = refreshTokenRepository.findByTokenHash(tokenHash)
			.orElseThrow(() -> new BadCredentialsException("Invalid refresh token"));

		if (existing.getRotatedAt() != null) {
			int revoked = revocationService.revokeFamilyImmediately(existing.getFamilyId(), now);
			log.warn("Refresh token reuse detected for familyId={} userId={}, revoked={}",
				existing.getFamilyId(), existing.getUserId(), revoked);
			throw new BadCredentialsException("Refresh token reuse detected; session revoked");
		}

		if (existing.getRevokedAt() != null || existing.getExpiresAt().isBefore(now)) {
			throw new BadCredentialsException("Refresh token expired or revoked");
		}

		UserEntity user = userRepository.findById(existing.getUserId())
			.filter(UserEntity::isEnabled)
			.orElseThrow(() -> new BadCredentialsException("User disabled or not found"));

		existing.markRotated(now);
		refreshTokenRepository.saveAndFlush(existing);

		return issueSessionTokens(user, existing.getFamilyId(), now);
	}

	@Transactional
	public void logout(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			return;
		}
		String tokenHash = jwtTokenService.sha256Hex(rawRefreshToken);
		refreshTokenRepository.findByTokenHash(tokenHash)
			.ifPresent(token -> revocationService.revokeFamilyImmediately(token.getFamilyId(), clock.instant()));
	}

	private AuthTokens issueSessionTokens(UserEntity user, UUID familyId, Instant now) {
		JwtTokenService.IssuedAccessToken access = jwtTokenService.issueAccessToken(user, now);
		String rawRefresh = jwtTokenService.generateOpaqueRefreshToken();
		String refreshHash = jwtTokenService.sha256Hex(rawRefresh);
		Instant refreshExpiresAt = now.plus(securityProperties.jwt().refreshTokenTtl());

		refreshTokenRepository.save(new RefreshTokenEntity(
			UUID.randomUUID(),
			user.getId(),
			user.getTenantId(),
			familyId,
			refreshHash,
			now,
			refreshExpiresAt
		));

		return new AuthTokens(
			access.token(),
			access.expiresAt(),
			rawRefresh,
			refreshExpiresAt,
			user.getId(),
			user.getTenantId(),
			user.getEmail(),
			user.getRole()
		);
	}

	public record AuthTokens(
		String accessToken,
		Instant accessTokenExpiresAt,
		String refreshToken,
		Instant refreshTokenExpiresAt,
		UUID userId,
		UUID tenantId,
		String email,
		String role
	) {
	}
}
