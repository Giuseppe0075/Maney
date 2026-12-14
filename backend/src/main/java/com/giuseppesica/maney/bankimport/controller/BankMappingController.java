package com.giuseppesica.maney.bankimport.controller;

import com.giuseppesica.maney.bankimport.dto.BankMappingRequest;
import com.giuseppesica.maney.bankimport.dto.BankMappingResponse;
import com.giuseppesica.maney.bankimport.dto.PresetResponse;
import com.giuseppesica.maney.bankimport.service.BankMappingService;
import com.giuseppesica.maney.security.AuthenticationHelper;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/bank-mappings")
public class BankMappingController {

    private final BankMappingService mappingService;
    private final AuthenticationHelper auth;

    public BankMappingController(BankMappingService mappingService, AuthenticationHelper auth) {
        this.mappingService = mappingService;
        this.auth = auth;
    }

    @GetMapping("/presets")
    public List<PresetResponse> presets() {
        return mappingService.presets();
    }

    @GetMapping
    public List<BankMappingResponse> list(Authentication authentication) {
        return mappingService.list(auth.currentUserId(authentication));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BankMappingResponse create(Authentication authentication, @Valid @RequestBody BankMappingRequest request) {
        return mappingService.create(auth.currentUserId(authentication), request);
    }

    @PutMapping("/{id}")
    public BankMappingResponse update(
            Authentication authentication, @PathVariable Long id, @Valid @RequestBody BankMappingRequest request) {
        return mappingService.update(auth.currentUserId(authentication), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable Long id) {
        mappingService.delete(auth.currentUserId(authentication), id);
    }
}
