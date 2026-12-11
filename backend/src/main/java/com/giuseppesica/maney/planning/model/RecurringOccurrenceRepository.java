package com.giuseppesica.maney.planning.model;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Occurrences are owned through their template: callers check the template belongs to the user first. */
public interface RecurringOccurrenceRepository extends JpaRepository<RecurringOccurrence, Long> {

    Optional<RecurringOccurrence> findByTemplateIdAndDueOn(Long templateId, LocalDate dueOn);

    List<RecurringOccurrence> findByTemplateIdInAndDueOnGreaterThanEqual(Collection<Long> templateIds, LocalDate from);

    @Query("select max(o.dueOn) from RecurringOccurrence o where o.templateId = :templateId")
    Optional<LocalDate> findLastDueOn(Long templateId);
}
