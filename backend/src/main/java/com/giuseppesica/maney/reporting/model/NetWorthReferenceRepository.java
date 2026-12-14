package com.giuseppesica.maney.reporting.model;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NetWorthReferenceRepository extends JpaRepository<NetWorthReference, Long> {

    Optional<NetWorthReference> findByUserIdAndMonth(Long userId, LocalDate month);

    List<NetWorthReference> findByUserIdAndMonthBetweenOrderByMonth(Long userId, LocalDate from, LocalDate to);
}
