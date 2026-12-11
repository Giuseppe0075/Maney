package com.giuseppesica.maney.user.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Delete all my data": everything the user entered or imported goes, their login stays, and they start again like a
 * new user (default categories included). Instruments and prices are shared, so they stay.
 */
@Service
public class UserDataService {

    /** The word the request must carry, so a stray call cannot wipe anything. */
    public static final String CONFIRMATION = "DELETE";

    private static final Logger log = LoggerFactory.getLogger(UserDataService.class);

    private final List<UserDataCleaner> cleaners;
    private final ApplicationEventPublisher events;

    /** {@code cleaners} come sorted by their {@code @Order}. */
    public UserDataService(List<UserDataCleaner> cleaners, ApplicationEventPublisher events) {
        this.cleaners = cleaners;
        this.events = events;
    }

    @Transactional
    public void deleteAll(Long userId, String confirmation) {
        if (!CONFIRMATION.equals(confirmation)) {
            throw new BadRequestException("Send confirm: \"" + CONFIRMATION + "\" to delete all your data");
        }
        cleaners.forEach(cleaner -> cleaner.deleteData(userId));
        // Back to how a new account starts.
        events.publishEvent(new UserRegisteredEvent(userId));
        log.info("Deleted all data of user id={}", userId);
    }
}
