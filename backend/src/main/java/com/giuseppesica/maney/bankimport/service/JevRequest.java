package com.giuseppesica.maney.bankimport.service;

import java.util.Map;

/**
 * A request to Jev's {@code POST /v1/systemone}: the state the questions are about and the questions by id. A
 * question's {@code criteria} are a Choice's options (name → description or null) or a Noul's {@code true}/{@code
 * false}. Built by {@link JevQuestions}.
 */
public record JevRequest(String model, Map<String, Object> state, Map<String, JevRequest.Question> questions) {

    /** {@code instructions}: the question as text, or an object with the question and the context it needs. */
    public record Question(String type, Object instructions, Map<String, Object> criteria) {}
}
