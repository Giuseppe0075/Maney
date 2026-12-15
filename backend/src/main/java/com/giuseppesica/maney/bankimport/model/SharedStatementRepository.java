package com.giuseppesica.maney.bankimport.model;

import com.giuseppesica.maney.bankimport.dto.SharedStatementResponse;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface SharedStatementRepository extends JpaRepository<SharedStatement, Long> {

    Optional<SharedStatement> findByUserIdAndIdAndReceivedAtGreaterThanEqual(Long userId, Long id, Instant oldest);

    /** Newest first, without the files themselves. */
    @Query("""
            select new com.giuseppesica.maney.bankimport.dto.SharedStatementResponse(s.id, s.receivedAt)
            from SharedStatement s
            where s.userId = :userId and s.receivedAt >= :oldest
            order by s.receivedAt desc, s.id desc""")
    List<SharedStatementResponse> findWaiting(Long userId, Instant oldest);

    @Modifying
    @Query("delete from SharedStatement s where s.userId = :userId and s.id in :ids")
    int deleteByUserIdAndIds(Long userId, List<Long> ids);

    @Modifying
    @Query("delete from SharedStatement s where s.receivedAt < :oldest")
    void deleteReceivedBefore(Instant oldest);
}
