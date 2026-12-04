package com.paystream.auth.application.port.out;

import com.paystream.auth.infrastructure.persistence.entity.RefreshTokenEntity;

import java.time.Instant;
import java.util.Optional;

/** Output port — refresh token persistence and rotation lifecycle. */
public interface RefreshTokenRepository {

    RefreshTokenEntity save(RefreshTokenEntity token);

    /** Finds a token by SHA-256 hash regardless of revocation state (enables reuse detection). */
    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    /**
     * Atomically marks an active token as consumed in a single conditional update.
     *
     * @return number of rows updated (1 if active token was claimed, 0 if already revoked/rotated)
     */
    int consumeTokenAtomically(String tokenId, String replacedById, Instant usedAt);

    /** Revokes every token sharing the same login session family (used on reuse detection). */
    void revokeByFamilyId(String familyId);

    void revokeAllByUserId(String userId);
}
