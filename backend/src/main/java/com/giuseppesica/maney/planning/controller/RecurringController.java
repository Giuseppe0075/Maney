package com.giuseppesica.maney.planning.controller;

import com.giuseppesica.maney.planning.dto.ConfirmRequest;
import com.giuseppesica.maney.planning.dto.DueResponse;
import com.giuseppesica.maney.planning.dto.OccurrenceResponse;
import com.giuseppesica.maney.planning.dto.RecurringTemplateRequest;
import com.giuseppesica.maney.planning.dto.RecurringTemplateResponse;
import com.giuseppesica.maney.planning.service.RecurringService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/recurring")
public class RecurringController {

    private final RecurringService recurringService;
    private final AuthenticationHelper auth;

    public RecurringController(RecurringService recurringService, AuthenticationHelper auth) {
        this.recurringService = recurringService;
        this.auth = auth;
    }

    @GetMapping
    public List<RecurringTemplateResponse> list(Authentication authentication) {
        return recurringService.list(auth.currentUserId(authentication));
    }

    @GetMapping("/{id}")
    public RecurringTemplateResponse get(Authentication authentication, @PathVariable Long id) {
        return recurringService.get(auth.currentUserId(authentication), id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RecurringTemplateResponse create(
            Authentication authentication, @Valid @RequestBody RecurringTemplateRequest request) {
        return recurringService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public RecurringTemplateResponse update(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody RecurringTemplateRequest request) {
        return recurringService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        recurringService.delete(auth.currentUserId(authentication), id);
    }

    /** Posts the due occurrences of auto-post templates first, then lists what is waiting. */
    @GetMapping("/due")
    public DueResponse due(Authentication authentication) {
        return recurringService.due(auth.currentUserId(authentication));
    }

    /** The body (overrides) is optional. */
    @PostMapping("/due/{templateId}/{date}/confirm")
    public OccurrenceResponse confirm(
            Authentication authentication,
            @PathVariable Long templateId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @Valid @RequestBody(required = false) ConfirmRequest request) {
        return recurringService.confirm(auth.currentUserId(authentication), templateId, date, request);
    }

    @PostMapping("/due/{templateId}/{date}/skip")
    public OccurrenceResponse skip(
            Authentication authentication,
            @PathVariable Long templateId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return recurringService.skip(auth.currentUserId(authentication), templateId, date);
    }
}
