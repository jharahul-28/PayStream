package com.paystream.auth.application.service;

import com.paystream.auth.api.dto.response.AuthResponse;
import com.paystream.auth.application.command.LoginCommand;
import com.paystream.auth.application.port.out.RefreshTokenRepository;
import com.paystream.auth.application.port.out.UserRepository;
import com.paystream.auth.domain.model.Role;
import com.paystream.auth.domain.model.User;
import com.paystream.auth.domain.model.UserStatus;
import com.paystream.auth.infrastructure.persistence.entity.RefreshTokenEntity;
import com.paystream.auth.security.jwt.JwtProperties;
import com.paystream.auth.security.jwt.JwtService;
import com.paystream.common.constant.ErrorCode;
import com.paystream.common.exception.AuthException;
import com.paystream.common.util.IdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

@DisplayName("AuthApplicationService — Refresh Token Rotation & Reuse Detection Tests")
class RefreshTokenRotationTest {

    private InMemoryUserRepository userRepository;
    private InMemoryRefreshTokenRepository refreshTokenRepository;
    private JwtService jwtService;
    private PasswordEncoder passwordEncoder;
    private AuthApplicationService authService;
    private User activeUser;

    @BeforeEach
    void setUp() throws Exception {
        userRepository = new InMemoryUserRepository();
        refreshTokenRepository = new InMemoryRefreshTokenRepository();
        passwordEncoder = new BCryptPasswordEncoder(4); // fast rounds for tests

        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair keyPair = gen.generateKeyPair();

        JwtProperties props = new JwtProperties();
        props.setAccessTokenTtlSeconds(900);
        props.setRefreshTokenTtlSeconds(604_800);

        jwtService = new JwtService(keyPair.getPrivate(), keyPair.getPublic(), props);
        authService = new AuthApplicationService(
                userRepository,
                refreshTokenRepository,
                jwtService,
                props,
                passwordEncoder,
                new NoOpStringRedisTemplate()
        );

        activeUser = new User(
                IdGenerator.generate(),
                "alice@paystream.com",
                passwordEncoder.encode("SecretPass1@"),
                "Alice Paystream",
                Role.CUSTOMER,
                UserStatus.ACTIVE,
                0,
                null,
                0
        );
        userRepository.save(activeUser);
    }

    @Test
    @DisplayName("Login creates root refresh token with unique familyId and null parentTokenId")
    void login_createsRootRefreshTokenFamily() {
        AuthResponse response = authService.login(new LoginCommand("alice@paystream.com", "SecretPass1@"));

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();

        RefreshTokenEntity stored = refreshTokenRepository.findByTokenHash(sha256(response.refreshToken()))
                .orElseThrow();

        assertThat(stored.getUserId()).isEqualTo(activeUser.getId());
        assertThat(stored.getFamilyId()).isNotBlank();
        assertThat(stored.getParentTokenId()).isNull();
        assertThat(stored.getReplacedById()).isNull();
        assertThat(stored.isRevoked()).isFalse();
    }

    @Test
    @DisplayName("Refresh atomically rotates token, preserves familyId, and records parent-child lineage")
    void refresh_rotatesTokenWithinSameFamily() {
        AuthResponse loginResp = authService.login(new LoginCommand("alice@paystream.com", "SecretPass1@"));
        RefreshTokenEntity root = refreshTokenRepository.findByTokenHash(sha256(loginResp.refreshToken()))
                .orElseThrow();

        AuthResponse refresh1 = authService.refresh(loginResp.refreshToken());
        assertThat(refresh1.refreshToken()).isNotEqualTo(loginResp.refreshToken());

        RefreshTokenEntity consumedRoot = refreshTokenRepository.findByTokenHash(sha256(loginResp.refreshToken()))
                .orElseThrow();
        RefreshTokenEntity child = refreshTokenRepository.findByTokenHash(sha256(refresh1.refreshToken()))
                .orElseThrow();

        assertThat(consumedRoot.isRevoked()).isTrue();
        assertThat(consumedRoot.getUsedAt()).isNotNull();
        assertThat(consumedRoot.getReplacedById()).isEqualTo(child.getId());

        assertThat(child.isRevoked()).isFalse();
        assertThat(child.getFamilyId()).isEqualTo(root.getFamilyId());
        assertThat(child.getParentTokenId()).isEqualTo(root.getId());

        // Second rotation continues the same chain
        AuthResponse refresh2 = authService.refresh(refresh1.refreshToken());
        RefreshTokenEntity grandchild = refreshTokenRepository.findByTokenHash(sha256(refresh2.refreshToken()))
                .orElseThrow();

        assertThat(grandchild.getFamilyId()).isEqualTo(root.getFamilyId());
        assertThat(grandchild.getParentTokenId()).isEqualTo(child.getId());
    }

    @Test
    @DisplayName("Replay of already-rotated token triggers reuse detection and revokes entire family")
    void refresh_replayOfRevokedToken_revokesEntireFamily() {
        AuthResponse loginResp = authService.login(new LoginCommand("alice@paystream.com", "SecretPass1@"));
        String t1 = loginResp.refreshToken();

        // Legitimate rotation: T1 -> T2
        AuthResponse refreshResp = authService.refresh(t1);
        String t2 = refreshResp.refreshToken();

        // Attacker replays stolen T1
        assertThatThrownBy(() -> authService.refresh(t1))
                .isInstanceOf(AuthException.class)
                .hasMessageContaining("reuse detected")
                .extracting(e -> ((AuthException) e).getErrorCode())
                .isEqualTo(ErrorCode.AUTH_INVALID);

        // Active descendant T2 must now be revoked too
        RefreshTokenEntity t2Entity = refreshTokenRepository.findByTokenHash(sha256(t2)).orElseThrow();
        assertThat(t2Entity.isRevoked()).isTrue();

        // Legitimate client holding T2 is now forced to re-authenticate
        assertThatThrownBy(() -> authService.refresh(t2))
                .isInstanceOf(AuthException.class);
    }

    @Test
    @DisplayName("Reuse detection isolates breach to compromised family without killing unrelated sessions")
    void refresh_reuseInOneSession_doesNotRevokeOtherSessionFamily() {
        AuthResponse sessionA = authService.login(new LoginCommand("alice@paystream.com", "SecretPass1@"));
        AuthResponse sessionB = authService.login(new LoginCommand("alice@paystream.com", "SecretPass1@"));

        // Rotate session A (T1_A -> T2_A)
        authService.refresh(sessionA.refreshToken());

        // Replay old T1_A -> revokes family A
        assertThatThrownBy(() -> authService.refresh(sessionA.refreshToken()))
                .isInstanceOf(AuthException.class);

        // Session B (separate family) remains valid and rotatable
        AuthResponse refreshedB = authService.refresh(sessionB.refreshToken());
        assertThat(refreshedB.accessToken()).isNotBlank();
    }

    @Test
    @DisplayName("Concurrent double-rotation loses atomic claim, revokes family, and rejects second caller")
    void refresh_concurrentRaceCondition_revokesFamily() {
        AuthResponse loginResp = authService.login(new LoginCommand("alice@paystream.com", "SecretPass1@"));
        String token = loginResp.refreshToken();

        // Simulate another concurrent thread winning consumeTokenAtomically right before update
        refreshTokenRepository.simulateLostRaceOnce = true;

        assertThatThrownBy(() -> authService.refresh(token))
                .isInstanceOf(AuthException.class)
                .hasMessageContaining("reuse detected");

        RefreshTokenEntity entity = refreshTokenRepository.findByTokenHash(sha256(token)).orElseThrow();
        assertThat(entity.isRevoked()).isTrue();
    }

    @Test
    @DisplayName("Expired active refresh token throws AUTH_EXPIRED (PS-4002)")
    void refresh_expiredToken_throwsExpired() {
        String raw = "expired-raw-token";
        RefreshTokenEntity expired = RefreshTokenEntity.issueRoot(
                IdGenerator.generate(),
                activeUser.getId(),
                IdGenerator.generate(),
                sha256(raw),
                Instant.now().minusSeconds(60)
        );
        refreshTokenRepository.save(expired);

        assertThatThrownBy(() -> authService.refresh(raw))
                .isInstanceOf(AuthException.class)
                .extracting(e -> ((AuthException) e).getErrorCode())
                .isEqualTo(ErrorCode.AUTH_EXPIRED);
    }

    @Test
    @DisplayName("Suspended user cannot refresh token and their session family is revoked")
    void refresh_suspendedUser_revokesFamilyAndRejects() {
        AuthResponse loginResp = authService.login(new LoginCommand("alice@paystream.com", "SecretPass1@"));
        User suspended = new User(
                activeUser.getId(),
                activeUser.getEmail(),
                activeUser.getPasswordHash(),
                activeUser.getFullName(),
                activeUser.getRole(),
                UserStatus.SUSPENDED,
                0,
                null,
                1
        );
        userRepository.save(suspended);

        assertThatThrownBy(() -> authService.refresh(loginResp.refreshToken()))
                .isInstanceOf(AuthException.class);

        RefreshTokenEntity entity = refreshTokenRepository.findByTokenHash(sha256(loginResp.refreshToken())).orElseThrow();
        assertThat(entity.isRevoked()).isTrue();
    }

    @Test
    @DisplayName("Blank or unknown refresh token throws AUTH_INVALID (PS-4001)")
    void refresh_blankOrUnknownToken_throwsAuthInvalid() {
        assertThatThrownBy(() -> authService.refresh("   "))
                .isInstanceOf(AuthException.class)
                .extracting(e -> ((AuthException) e).getErrorCode())
                .isEqualTo(ErrorCode.AUTH_INVALID);

        assertThatThrownBy(() -> authService.refresh("non-existent-token"))
                .isInstanceOf(AuthException.class)
                .extracting(e -> ((AuthException) e).getErrorCode())
                .isEqualTo(ErrorCode.AUTH_INVALID);
    }

    // -------------------------------------------------------------------------
    // Helpers & Lightweight In-Memory Fakes
    // -------------------------------------------------------------------------

    private static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return Base64.getEncoder().encodeToString(md.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class InMemoryUserRepository implements UserRepository {
        private final Map<String, User> byId = new ConcurrentHashMap<>();

        @Override
        public User save(User user) {
            byId.put(user.getId(), user);
            return user;
        }

        @Override
        public Optional<User> findById(String id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<User> findByEmail(String email) {
            return byId.values().stream().filter(u -> u.getEmail().equals(email)).findFirst();
        }

        @Override
        public boolean existsByEmail(String email) {
            return findByEmail(email).isPresent();
        }
    }

    private static final class InMemoryRefreshTokenRepository implements RefreshTokenRepository {
        private final Map<String, RefreshTokenEntity> byId = new ConcurrentHashMap<>();
        boolean simulateLostRaceOnce = false;

        @Override
        public RefreshTokenEntity save(RefreshTokenEntity token) {
            byId.put(token.getId(), token);
            return token;
        }

        @Override
        public Optional<RefreshTokenEntity> findByTokenHash(String tokenHash) {
            return byId.values().stream().filter(t -> t.getTokenHash().equals(tokenHash)).findFirst();
        }

        @Override
        public synchronized int consumeTokenAtomically(String tokenId, String replacedById, Instant usedAt) {
            if (simulateLostRaceOnce) {
                simulateLostRaceOnce = false;
                return 0;
            }
            RefreshTokenEntity entity = byId.get(tokenId);
            if (entity == null || entity.isRevoked()) {
                return 0;
            }
            entity.markRotated(replacedById, usedAt);
            return 1;
        }

        @Override
        public void revokeByFamilyId(String familyId) {
            byId.values().stream()
                    .filter(t -> t.getFamilyId().equals(familyId))
                    .forEach(RefreshTokenEntity::revoke);
        }

        @Override
        public void revokeAllByUserId(String userId) {
            byId.values().stream()
                    .filter(t -> t.getUserId().equals(userId))
                    .forEach(RefreshTokenEntity::revoke);
        }
    }

    private static final class NoOpStringRedisTemplate extends StringRedisTemplate {
        @Override
        public Boolean hasKey(String key) {
            return Boolean.FALSE;
        }

        @Override
        public Boolean delete(String key) {
            return Boolean.TRUE;
        }

        @Override
        public Boolean expire(String key, long timeout, TimeUnit unit) {
            return Boolean.TRUE;
        }
    }
}
