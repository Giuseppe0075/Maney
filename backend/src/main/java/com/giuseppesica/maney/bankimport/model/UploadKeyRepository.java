package com.giuseppesica.maney.bankimport.model;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** One key per user: its id is the user id. */
public interface UploadKeyRepository extends JpaRepository<UploadKey, Long> {

    /**
     * Marks the key as used; 0 when no user has it. Writes only that column, and only while the hash is still the
     * current one: saving the whole entity would bring back a key replaced in the meantime.
     */
    @Modifying
    @Query("update UploadKey k set k.lastUsedAt = :now where k.keyHash = :keyHash")
    int markUsed(String keyHash, Instant now);

    @Query("select k.userId from UploadKey k where k.keyHash = :keyHash")
    Optional<Long> findUserId(String keyHash);
}
