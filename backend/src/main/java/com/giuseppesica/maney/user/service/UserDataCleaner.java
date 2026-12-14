package com.giuseppesica.maney.user.service;

/**
 * Deletes one feature's data of a user, for "delete all my data". Each feature with user-owned tables registers one;
 * they run in {@link org.springframework.core.annotation.Order} order inside one transaction, features first and the
 * ledger (accounts and categories that the others point to) last.
 */
public interface UserDataCleaner {

    /**
     * Order of every feature's cleaner. It must be set: a cleaner without {@code @Order} would sort last, after the
     * ledger.
     */
    int FEATURE_ORDER = 0;

    /** Order of the ledger's cleaner: after every feature whose rows point to accounts, categories or transactions. */
    int LEDGER_ORDER = 1000;

    void deleteData(Long userId);
}
