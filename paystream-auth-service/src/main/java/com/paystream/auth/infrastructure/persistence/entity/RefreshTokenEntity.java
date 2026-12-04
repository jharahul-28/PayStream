package com.paystream.auth.infrastructure.persistence.entity;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * JPA entity for {@code refresh_tokens} table.
 * Only the SHA-256 hash of the opaque refresh token is stored — never the raw value.
 *
 * <p>Supports OAuth 2.0 Refresh Token Rotation with family lineage:
 * each login creates a new {@code familyId}; each rotation atomically consumes
 * the current token, records {@code replacedById}/{@code usedAt}, and spawns a
 * child token in the same family. Replay of any previously consumed token triggers
 * revocation of the entire family.
 */
@Entity
@Table(name = "refresh_tokens")
public class RefreshTokenEntity {

    @Id
    @Column(name = "id", length = 26, nullable = false, updatable = false)
    private String id;

    @Column(name = "user_id", length = 26, nullable = false, updatable = false)
    private String userId;

    @Column(name = "family_id", length = 26, nullable = false, updatable = false)
    private String familyId;

    @Column(name = "parent_token_id", length = 26, updatable = false)
    private String parentTokenId;

    @Column(name = "replaced_by_id", length = 26)
    private String replacedById;

    @Column(name = "token_hash", nullable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked", nullable = false)
    private boolean revoked;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RefreshTokenEntity() {}

    public RefreshTokenEntity(String id, String userId, String tokenHash, Instant expiresAt) {
        this(id, userId, id, null, tokenHash, expiresAt);
    }

    private RefreshTokenEntity(
            String id,
            String userId,
            String familyId,
            String parentTokenId,
            String tokenHash,
            Instant expiresAt) {
        this.id            = id;
        this.userId        = userId;
        this.familyId      = familyId;
        this.parentTokenId = parentTokenId;
        this.tokenHash     = tokenHash;
        this.expiresAt     = expiresAt;
        this.revoked       = false;
        this.createdAt     = Instant.now();
    }

    public static RefreshTokenEntity issueRoot(
            String id, String userId, String familyId, String tokenHash, Instant expiresAt) {
        return new RefreshTokenEntity(id, userId, familyId, null, tokenHash, expiresAt);
    }

    public static RefreshTokenEntity issueRotated(
            String id, String userId, String familyId, String parentTokenId, String tokenHash, Instant expiresAt) {
        return new RefreshTokenEntity(id, userId, familyId, parentTokenId, tokenHash, expiresAt);
    }

    public String getId()            { return id; }
    public String getUserId()        { return userId; }
    public String getFamilyId()      { return familyId; }
    public String getParentTokenId() { return parentTokenId; }
    public String getReplacedById()  { return replacedById; }
    public String getTokenHash()     { return tokenHash; }
    public Instant getExpiresAt()    { return expiresAt; }
    public boolean isRevoked()       { return revoked; }
    public Instant getUsedAt()       { return usedAt; }
    public Instant getCreatedAt()    { return createdAt; }

    public void revoke() {
        this.revoked = true;
    }

    public void markRotated(String replacedById, Instant usedAt) {
        this.revoked      = true;
        this.replacedById = replacedById;
        this.usedAt       = usedAt;
    }
}
