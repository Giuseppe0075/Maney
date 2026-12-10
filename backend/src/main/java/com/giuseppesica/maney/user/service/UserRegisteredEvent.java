package com.giuseppesica.maney.user.service;

/** Published inside the registration transaction, after the user is saved. */
public record UserRegisteredEvent(Long userId) {}
