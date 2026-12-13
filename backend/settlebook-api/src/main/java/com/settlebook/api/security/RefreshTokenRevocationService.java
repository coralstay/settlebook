package com.settlebook.api.security;

import com.settlebook.api.domain.auth.RefreshTokenRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Commits refresh token family revocation in an independent REQUIRES_NEW transaction
 * so revocation is persisted even when the caller immediately throws an authentication error.
 */
@Service
public class RefreshTokenRevocationService {

	private final RefreshTokenRepository refreshTokenRepository;

	public RefreshTokenRevocationService(RefreshTokenRepository refreshTokenRepository) {
		this.refreshTokenRepository = refreshTokenRepository;
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int revokeFamilyImmediately(UUID familyId, Instant now) {
		return refreshTokenRepository.revokeFamily(familyId, now);
	}
}
