package com.giuseppesica.maney.bankimport.service;

import java.util.Map;

/**
 * Jev's answers by question id. {@code type} says what the answer is: a {@code choice} has {@code choice} and {@code
 * probabilities}, a {@code noul} has {@code noul}; anything else (e.g. {@code refusal}) carries neither.
 */
public record JevAnswer(String model, Map<String, JevAnswer.Result> answers) {

    public record Result(String type, String choice, Map<String, Double> probabilities, Double noul) {}
}
