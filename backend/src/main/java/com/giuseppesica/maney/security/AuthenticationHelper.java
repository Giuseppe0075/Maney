package com.giuseppesica.maney.security;

import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.common.exception.UnauthorizedException;
import com.giuseppesica.maney.user.model.User;
import com.giuseppesica.maney.user.service.UserService;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Helper class for handling authentication-related operations.
 * Centralizes authentication logic to avoid code duplication across controllers.
 */
@Component
public class AuthenticationHelper {

    private final UserService userService;

    public AuthenticationHelper(UserService userService) {
        this.userService = userService;
    }

    /**
     * Extracts the authenticated user from the Spring Security Authentication object.
     *
     * @param authentication Spring Security authentication object
     * @return authenticated User entity
     * @throws UnauthorizedException if authentication is null or user is not authenticated
     * @throws NotFoundException if user is not found in database
     */
    public User getAuthenticatedUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new UnauthorizedException("User is not authenticated");
        }

        try {
            return userService.userFromAuthentication(authentication);
        } catch (IllegalArgumentException e) {
            throw new NotFoundException("User not found: " + e.getMessage());
        }
    }

    /**
     * Retrieves the portfolio of the authenticated user.
     *
     * @param authentication Spring Security authentication object
     * @return Portfolio of the authenticated user
     * @throws UnauthorizedException if user is not authenticated
     * @throws NotFoundException if user or portfolio is not found
     */
    /** Id of the logged-in user: every user-owned query is scoped by it. */
    public Long currentUserId(Authentication authentication) {
        return getAuthenticatedUser(authentication).getId();
    }

    /** The portfolio shares the user's primary key, so its id is the user id. */
    public Long getAuthenticatedUserPortfolioId(Authentication authentication) {
        return currentUserId(authentication);
    }
}
