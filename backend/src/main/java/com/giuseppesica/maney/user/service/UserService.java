package com.giuseppesica.maney.user.service;

import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.ForbiddenException;
import com.giuseppesica.maney.common.exception.InvalidCredentialsException;
import com.giuseppesica.maney.common.exception.TooManyRequestsException;
import com.giuseppesica.maney.config.ManeyProperties;
import com.giuseppesica.maney.portfolio.model.Portfolio;
import com.giuseppesica.maney.security.LoginAttemptService;
import com.giuseppesica.maney.user.model.User;
import com.giuseppesica.maney.user.model.UserRepository;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User registration, login and lookup.
 * Emails are always stored and compared trimmed and lower-cased.
 */
@Service
public class UserService {

    private static final Logger logger = LoggerFactory.getLogger(UserService.class);
    private static final String INVALID_CREDENTIALS = "Invalid email or password";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttemptService;
    private final ManeyProperties.Registration registration;
    /** Compared against when the email is unknown, so a login takes the same time whether or not the user exists. */
    private final String dummyPasswordHash;

    private final ApplicationEventPublisher events;

    public UserService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            LoginAttemptService loginAttemptService,
            ManeyProperties properties,
            ApplicationEventPublisher events) {
        this.userRepository = userRepository;
        this.events = events;
        this.passwordEncoder = passwordEncoder;
        this.loginAttemptService = loginAttemptService;
        this.registration = properties.registration();
        this.dummyPasswordHash = passwordEncoder.encode("maney-timing-equalizer");
    }

    /**
     * Registers a user and creates their (empty) portfolio.
     *
     * @throws ForbiddenException if the email is not in {@code maney.registration.allowed-emails}
     * @throws ConflictException  if the email is already registered
     */
    @Transactional
    public User register(String username, String email, String plainPassword) {
        String normalizedEmail = normalizeEmail(email);
        if (!registration.isAllowed(normalizedEmail)) {
            logger.warn("Registration refused for an email that is not allowed");
            throw new ForbiddenException(ErrorCode.REGISTRATION_CLOSED, "Registration is closed");
        }
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ConflictException(ErrorCode.DUPLICATE_EMAIL, "Email already in use");
        }

        User user = new User();
        user.setUsername(username.trim());
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(plainPassword));
        user.setPortfolio(new Portfolio());
        User saved = userRepository.save(user);
        logger.info("Registered user id={}", saved.getId());
        // Listeners run in this transaction (e.g. default categories are created with the user).
        events.publishEvent(new UserRegisteredEvent(saved.getId()));
        return saved;
    }

    /** A demo account (maney.registration.demo-emails), whose data can be reset to made-up demo data. */
    public boolean isDemo(User user) {
        return registration.isDemo(user.getEmail());
    }

    /**
     * Checks email and password.
     *
     * @throws TooManyRequestsException    if this email is temporarily locked after too many failures
     * @throws InvalidCredentialsException if the email is unknown or the password is wrong (same message for both)
     */
    @Transactional(readOnly = true)
    public User authenticate(String email, String plainPassword) {
        String normalizedEmail = normalizeEmail(email);
        if (loginAttemptService.isLocked(normalizedEmail)) {
            throw new TooManyRequestsException("Too many failed attempts. Try again later.");
        }

        Optional<User> user = userRepository.findByEmail(normalizedEmail);
        String hash = user.map(User::getPasswordHash).orElse(dummyPasswordHash);
        boolean passwordMatches = passwordEncoder.matches(plainPassword, hash);

        if (user.isEmpty() || !passwordMatches) {
            loginAttemptService.recordFailure(normalizedEmail);
            throw new InvalidCredentialsException(INVALID_CREDENTIALS);
        }
        loginAttemptService.recordSuccess(normalizedEmail);
        return user.get();
    }

    @Transactional(readOnly = true)
    public Optional<User> findByEmail(String email) {
        return userRepository.findByEmail(normalizeEmail(email));
    }

    /**
     * Loads the user behind a Spring Security authentication (its name is the email).
     *
     * @throws IllegalArgumentException if not authenticated or the user no longer exists
     */
    public User userFromAuthentication(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new IllegalArgumentException("User is not authenticated");
        }
        return userRepository
                .findByEmail(authentication.getName())
                .orElseThrow(() -> new IllegalArgumentException("User not found"));
    }

    static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
