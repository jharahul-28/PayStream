package com.paystream.auth.infrastructure.persistence.repository;

import com.paystream.auth.infrastructure.persistence.entity.RefreshTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RefreshTokenJpaRepository extends JpaRepository<RefreshTokenEntity, String> {

    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    List<RefreshTokenEntity> findByFamilyId(String familyId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE RefreshTokenEntity rt
            SET rt.revoked = true, rt.replacedById = :replacedById, rt.usedAt = :usedAt
            WHERE rt.id = :tokenId AND rt.revoked = false
            """)
    int consumeTokenAtomically(
            @Param("tokenId") String tokenId,
            @Param("replacedById") String replacedById,
            @Param("usedAt") Instant usedAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshTokenEntity rt SET rt.revoked = true WHERE rt.familyId = :familyId AND rt.revoked = false")
    void revokeByFamilyId(@Param("familyId") String familyId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshTokenEntity rt SET rt.revoked = true WHERE rt.userId = :userId AND rt.revoked = false")
    void revokeAllByUserId(@Param("userId") String userId);
}
