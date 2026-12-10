package com.giuseppesica.maney.ledger.controller;

import com.giuseppesica.maney.ledger.dto.TagRequest;
import com.giuseppesica.maney.ledger.dto.TagResponse;
import com.giuseppesica.maney.ledger.service.TagService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Tags are created by naming them on a transaction; here they are listed, renamed and deleted. */
@RestController
@RequestMapping("/tags")
public class TagController {

    private final TagService tagService;
    private final AuthenticationHelper auth;

    public TagController(TagService tagService, AuthenticationHelper auth) {
        this.tagService = tagService;
        this.auth = auth;
    }

    @GetMapping
    public List<TagResponse> list(Authentication authentication) {
        return tagService.list(auth.currentUserId(authentication));
    }

    @PutMapping("/{id}")
    public TagResponse rename(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody TagRequest request) {
        return tagService.rename(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        tagService.delete(auth.currentUserId(authentication), id);
    }
}
