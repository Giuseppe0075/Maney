package com.giuseppesica.maney.planning.model;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface AllocationTargetRepository extends JpaRepository<AllocationTarget, Long> {

    List<AllocationTarget> findByUserIdOrderByKeyAsc(Long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from AllocationTarget t where t.userId = :userId")
    void deleteByUserId(Long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from AllocationTarget t where t.userId = :userId and t.key = :key")
    int deleteByUserIdAndKey(Long userId, String key);
}
