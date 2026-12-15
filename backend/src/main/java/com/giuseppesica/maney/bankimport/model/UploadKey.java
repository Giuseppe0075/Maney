package com.giuseppesica.maney.bankimport.model;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The user's key for sending statements from a phone. The key itself is never stored, only its SHA-256. */
@Entity
@Table(name = "upload_key")
@Getter
@Setter
@NoArgsConstructor
public class UploadKey {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "key_hash", nullable = false, length = 64)
    private String keyHash;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    public UploadKey(Long userId) {
        this.userId = userId;
    }
}
