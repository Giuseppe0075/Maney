package com.giuseppesica.maney.user.dto;

import com.giuseppesica.maney.user.model.User;
import java.time.Instant;
import lombok.Getter;

/**
 * Data Transfer Object for user response data.
 * Contains safe user information to return to clients.
 * Excludes sensitive data like password hash.
 */
@Getter
public class UserResponseDto {

    /**
     * User's unique identifier.
     */
    private final Long id;

    /**
     * User's username.
     */
    private final String username;

    /**
     * User's email address.
     */
    private final String email;

    /**
     * Timestamp when the user account was created.
     */
    private final Instant createdAt;

    /** A demo account (maney.registration.demo-emails): its data can be reset to made-up demo data. */
    private final boolean demo;

    /**
     * Constructor to create a DTO from a User entity.
     * Only includes safe, non-sensitive user information.
     *
     * @param user The User entity to convert
     * @param demo whether it is a demo account
     */
    public UserResponseDto(User user, boolean demo) {
        this.id = user.getId();
        this.username = user.getUsername();
        this.email = user.getEmail();
        this.createdAt = user.getCreatedAt();
        this.demo = demo;
    }
}
