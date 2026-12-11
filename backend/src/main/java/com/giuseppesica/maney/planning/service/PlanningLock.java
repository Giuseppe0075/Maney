package com.giuseppesica.maney.planning.service;

import com.giuseppesica.maney.planning.model.RecurringTemplateRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The per-user advisory lock of the planning package, held until the caller's transaction ends. Every planning change
 * that checks before it writes (recurring occurrences, budget overlaps, the targets' replace-all) takes it first, so
 * two simultaneous calls of one user run one after the other.
 */
@Component
public class PlanningLock {

    /** "RECU" in the high half of the key, the user id in the low half (single-bigint key space). */
    private static final long PREFIX = 0x52454355L << 32;

    private final RecurringTemplateRepository templates;

    public PlanningLock(RecurringTemplateRepository templates) {
        this.templates = templates;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(Long userId) {
        templates.lock(PREFIX | (userId & 0xFFFFFFFFL));
    }
}
