package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.dto.UploadKeyCreated;
import com.giuseppesica.maney.bankimport.dto.UploadKeyStatus;
import com.giuseppesica.maney.bankimport.model.UploadKey;
import com.giuseppesica.maney.bankimport.model.UploadKeyRepository;
import com.giuseppesica.maney.common.exception.UnauthorizedException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The key an iPhone Shortcut sends with a statement, because it has no login. It only opens the inbox of shared
 * statements for writing: it cannot read anything.
 */
@Service
public class UploadKeyService {

    static final String PREFIX = "maney_";

    private static final String BEARER = "Bearer ";

    private final UploadKeyRepository keys;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public UploadKeyService(UploadKeyRepository keys, Clock clock) {
        this.keys = keys;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public UploadKeyStatus status(Long userId) {
        return keys.findById(userId)
                .map(key -> new UploadKeyStatus(true, key.getCreatedAt(), key.getLastUsedAt()))
                .orElseGet(() -> new UploadKeyStatus(false, null, null));
    }

    /** Creates the user's key. A key they already had stops working. */
    @Transactional
    public UploadKeyCreated create(Long userId) {
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String value = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        UploadKey key = keys.findById(userId).orElseGet(() -> new UploadKey(userId));
        key.setKeyHash(hash(value));
        key.setCreatedAt(clock.instant());
        key.setLastUsedAt(null);
        keys.save(key);
        return new UploadKeyCreated(value);
    }

    @Transactional
    public void revoke(Long userId) {
        keys.deleteById(userId);
    }

    /**
     * The user whose key is in an {@code Authorization: Bearer} header. The key is 256 random bits, so a plain hash is
     * enough and guessing it is hopeless.
     *
     * @throws UnauthorizedException if the header is missing or the key is unknown or replaced
     */
    @Transactional
    public Long authenticate(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            throw new UnauthorizedException("An upload key is required");
        }
        String hash = hash(authorization.substring(BEARER.length()).trim());
        // The update locks the row, so the key cannot be replaced between the two statements.
        if (keys.markUsed(hash, clock.instant()) == 0) {
            throw new UnauthorizedException("The upload key is not valid");
        }
        return keys.findUserId(hash).orElseThrow(() -> new UnauthorizedException("The upload key is not valid"));
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
