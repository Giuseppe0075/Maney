package com.giuseppesica.maney.bankimport.model;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A statement sent from a phone, waiting for the user to import or discard it. */
@Entity
@Table(name = "shared_statement")
@Getter
@NoArgsConstructor
public class SharedStatement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, updatable = false)
    private byte[] content;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    public SharedStatement(Long userId, byte[] content, Instant receivedAt) {
        this.userId = userId;
        this.content = content;
        this.receivedAt = receivedAt;
    }
}
