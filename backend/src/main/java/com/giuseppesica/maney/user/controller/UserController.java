package com.giuseppesica.maney.user.controller;

import com.giuseppesica.maney.security.AuthenticationHelper;
import com.giuseppesica.maney.user.dto.DeleteDataRequest;
import com.giuseppesica.maney.user.dto.UserLoginDto;
import com.giuseppesica.maney.user.dto.UserRegistrationDto;
import com.giuseppesica.maney.user.dto.UserResponseDto;
import com.giuseppesica.maney.user.model.User;
import com.giuseppesica.maney.user.service.UserDataService;
import com.giuseppesica.maney.user.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login, registration and the current user. Logout is handled by Spring Security
 * ({@code POST /user/logout}, see {@code SecurityConfig}).
 */
@RestController
@RequestMapping("/user")
public class UserController {

    private static final Logger logger = LoggerFactory.getLogger(UserController.class);

    private final UserService userService;
    private final UserDataService userDataService;
    private final AuthenticationHelper authenticationHelper;
    private final SecurityContextRepository securityContextRepository;
    private final SecurityContextHolderStrategy securityContextHolderStrategy =
            SecurityContextHolder.getContextHolderStrategy();

    public UserController(
            UserService userService,
            UserDataService userDataService,
            AuthenticationHelper authenticationHelper,
            SecurityContextRepository securityContextRepository) {
        this.userService = userService;
        this.userDataService = userDataService;
        this.authenticationHelper = authenticationHelper;
        this.securityContextRepository = securityContextRepository;
    }

    /** Checks the credentials and stores the authentication in a fresh HTTP session. */
    @PostMapping("/login")
    public ResponseEntity<UserResponseDto> login(
            @Valid @RequestBody UserLoginDto loginDto, HttpServletRequest request, HttpServletResponse response) {
        User user = userService.authenticate(loginDto.getEmail(), loginDto.getPassword());

        Authentication auth = UsernamePasswordAuthenticationToken.authenticated(
                user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContext context = securityContextHolderStrategy.createEmptyContext();
        context.setAuthentication(auth);
        securityContextHolderStrategy.setContext(context);

        // A new session id after login prevents session fixation.
        request.getSession(true);
        request.changeSessionId();
        securityContextRepository.saveContext(context, request, response);

        logger.info("Login OK for user id={}", user.getId());
        return ResponseEntity.ok(new UserResponseDto(user, userService.isDemo(user)));
    }

    /** Registers a new user. Only emails listed in {@code maney.registration.allowed-emails} are accepted. */
    @PostMapping("/register")
    public ResponseEntity<UserResponseDto> register(@Valid @RequestBody UserRegistrationDto registrationDto) {
        User user = userService.register(
                registrationDto.getUsername(), registrationDto.getEmail(), registrationDto.getPassword());
        return ResponseEntity.status(HttpStatus.CREATED).body(new UserResponseDto(user, userService.isDemo(user)));
    }

    /** The logged-in user; 401 if there is no valid session. Used by the frontend to restore the login state. */
    @GetMapping("/me")
    public ResponseEntity<UserResponseDto> me(Authentication authentication) {
        User user = authenticationHelper.getAuthenticatedUser(authentication);
        return ResponseEntity.ok(new UserResponseDto(user, userService.isDemo(user)));
    }

    /**
     * Deletes everything the user entered or imported and keeps the login; {@code confirm} must be "DELETE". The user
     * starts again with the default categories.
     */
    @PostMapping("/me/delete-data")
    public ResponseEntity<Void> deleteData(
            Authentication authentication, @Valid @RequestBody DeleteDataRequest request) {
        userDataService.deleteAll(authenticationHelper.currentUserId(authentication), request.confirm());
        return ResponseEntity.noContent().build();
    }
}
