package com.giuseppesica.maney.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ForbiddenException;
import com.giuseppesica.maney.common.exception.InvalidCredentialsException;
import com.giuseppesica.maney.common.exception.TooManyRequestsException;
import com.giuseppesica.maney.config.ManeyProperties;
import com.giuseppesica.maney.security.LoginAttemptService;
import com.giuseppesica.maney.user.model.User;
import com.giuseppesica.maney.user.model.UserRepository;
import com.giuseppesica.maney.user.service.UserService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserServiceTest {

    private static final String EMAIL = "john@example.com";
    private static final String PASSWORD = "correct-password";

    /** A clock the tests can move forward. */
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T10:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(4);
    private UserRepository userRepository;
    private MutableClock clock;
    private UserService userService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        clock = new MutableClock();
        ManeyProperties properties = new ManeyProperties(
                new ManeyProperties.Registration(List.of(" John@Example.com "), List.of()),
                new ManeyProperties.Login(3, Duration.ofMinutes(15)),
                null,
                null);
        userService = new UserService(
                userRepository, passwordEncoder, new LoginAttemptService(properties, clock), properties, event -> {});
    }

    private User existingUser() {
        User user = new User();
        user.setId(1L);
        user.setUsername("john");
        user.setEmail(EMAIL);
        user.setPasswordHash(passwordEncoder.encode(PASSWORD));
        return user;
    }

    @Nested
    class Register {

        @Test
        void allowedEmailIsRegisteredLowerCasedWithHashedPasswordAndPortfolio() {
            when(userRepository.existsByEmail(EMAIL)).thenReturn(false);
            when(userRepository.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

            User user = userService.register(" john ", "  JOHN@example.com ", PASSWORD);

            assertThat(user.getEmail()).isEqualTo(EMAIL);
            assertThat(user.getUsername()).isEqualTo("john");
            assertThat(passwordEncoder.matches(PASSWORD, user.getPasswordHash()))
                    .isTrue();
            assertThat(user.getPortfolio()).isNotNull();
            assertThat(user.getPortfolio().getUser()).isSameAs(user);
        }

        @Test
        void emailNotInAllowListIsRefused() {
            assertThatThrownBy(() -> userService.register("eve", "eve@example.com", PASSWORD))
                    .isInstanceOf(ForbiddenException.class);
            verify(userRepository, never()).save(any());
        }

        @Test
        void duplicateEmailIsAConflict() {
            when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

            assertThatThrownBy(() -> userService.register("john", EMAIL, PASSWORD))
                    .isInstanceOf(ConflictException.class);
            verify(userRepository, never()).save(any());
        }
    }

    @Nested
    class Authenticate {

        @Test
        void correctPasswordReturnsUserWhateverTheEmailCase() {
            User user = existingUser();
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));

            assertThat(userService.authenticate(" John@Example.COM", PASSWORD)).isSameAs(user);
        }

        @Test
        void wrongPasswordAndUnknownEmailGiveTheSameError() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(existingUser()));
            when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> userService.authenticate(EMAIL, "wrong"))
                    .isInstanceOf(InvalidCredentialsException.class)
                    .hasMessage("Invalid email or password");
            assertThatThrownBy(() -> userService.authenticate("nobody@example.com", PASSWORD))
                    .isInstanceOf(InvalidCredentialsException.class)
                    .hasMessage("Invalid email or password");
        }

        @Test
        void tooManyFailuresLockTheEmailEvenForTheRightPasswordUntilTheLockExpires() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(existingUser()));
            for (int i = 0; i < 3; i++) {
                assertThatThrownBy(() -> userService.authenticate(EMAIL, "wrong"))
                        .isInstanceOf(InvalidCredentialsException.class);
            }

            assertThatThrownBy(() -> userService.authenticate(EMAIL, PASSWORD))
                    .isInstanceOf(TooManyRequestsException.class);

            clock.advance(Duration.ofMinutes(16));
            assertThat(userService.authenticate(EMAIL, PASSWORD).getEmail()).isEqualTo(EMAIL);
        }

        @Test
        void successResetsTheFailureCounter() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(existingUser()));
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> userService.authenticate(EMAIL, "wrong"))
                        .isInstanceOf(InvalidCredentialsException.class);
            }
            userService.authenticate(EMAIL, PASSWORD);

            // Two more failures after a success must not lock (the limit is 3 in a row).
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> userService.authenticate(EMAIL, "wrong"))
                        .isInstanceOf(InvalidCredentialsException.class);
            }
            assertThat(userService.authenticate(EMAIL, PASSWORD)).isNotNull();
        }
    }

    @Nested
    class UserFromAuthentication {

        @Test
        void returnsTheUserBehindTheAuthentication() {
            User user = existingUser();
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));

            var auth = UsernamePasswordAuthenticationToken.authenticated(EMAIL, null, List.of());
            assertThat(userService.userFromAuthentication(auth)).isSameAs(user);
        }

        @Test
        void rejectsMissingOrUnauthenticatedAuthentication() {
            assertThatThrownBy(() -> userService.userFromAuthentication(null))
                    .isInstanceOf(IllegalArgumentException.class);
            var unauthenticated = UsernamePasswordAuthenticationToken.unauthenticated(EMAIL, null);
            assertThatThrownBy(() -> userService.userFromAuthentication(unauthenticated))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejectsAUserThatNoLongerExists() {
            when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.empty());
            var auth = UsernamePasswordAuthenticationToken.authenticated(EMAIL, null, List.of());
            assertThatThrownBy(() -> userService.userFromAuthentication(auth))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
