package com.giuseppesica.maney.bankimport.controller;

import com.giuseppesica.maney.bankimport.dto.UploadKeyCreated;
import com.giuseppesica.maney.bankimport.dto.UploadKeyStatus;
import com.giuseppesica.maney.bankimport.service.UploadKeyService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** The logged-in user's key for sending statements from a phone ({@link SharedStatementController#receive}). */
@RestController
@RequestMapping("/upload-key")
public class UploadKeyController {

    private final UploadKeyService keys;
    private final AuthenticationHelper auth;

    public UploadKeyController(UploadKeyService keys, AuthenticationHelper auth) {
        this.keys = keys;
        this.auth = auth;
    }

    @GetMapping
    public UploadKeyStatus status(Authentication authentication) {
        return keys.status(auth.currentUserId(authentication));
    }

    /** Creates the key, or replaces it. The response is the only place the key ever appears. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UploadKeyCreated create(Authentication authentication) {
        return keys.create(auth.currentUserId(authentication));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(Authentication authentication) {
        keys.revoke(auth.currentUserId(authentication));
    }
}
