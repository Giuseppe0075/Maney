package com.giuseppesica.maney.bankimport.service;

/**
 * Asks TypeSafe's Jev (through OpenRouter). The bean exists only when {@code maney.jev.api-key} is set
 * ({@link JevConfig}); tests supply a fake one.
 */
public interface JevClient {

    /**
     * @throws JevException if the call fails (refused key or request, rate limit, timeout, an error or an unreadable
     *     answer): a failure is never an answer
     */
    JevAnswer ask(JevRequest request);
}
