package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.dto.BankMappingRequest;
import com.giuseppesica.maney.bankimport.dto.BankMappingResponse;
import com.giuseppesica.maney.bankimport.dto.PresetResponse;
import com.giuseppesica.maney.bankimport.model.BankMapping;
import com.giuseppesica.maney.bankimport.model.BankMappingRepository;
import com.giuseppesica.maney.bankimport.model.BankPreset;
import com.giuseppesica.maney.bankimport.model.MappingSnapshot;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class BankMappingService {

    private final BankMappingRepository mappings;
    private final AccountRepository accounts;

    public BankMappingService(BankMappingRepository mappings, AccountRepository accounts) {
        this.mappings = mappings;
        this.accounts = accounts;
    }

    public List<PresetResponse> presets() {
        return Arrays.stream(BankPreset.values())
                .map(p -> new PresetResponse(p, BankPresets.settings(p)))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<BankMappingResponse> list(Long userId) {
        return mappings.findByUserIdOrderByNameAsc(userId).stream()
                .map(BankMappingService::toResponse)
                .toList();
    }

    public BankMappingResponse create(Long userId, BankMappingRequest request) {
        BankMapping mapping = new BankMapping(userId);
        apply(userId, mapping, request, null);
        return toResponse(mappings.save(mapping));
    }

    public BankMappingResponse update(Long userId, Long id, BankMappingRequest request) {
        BankMapping mapping = findOwned(userId, id);
        apply(userId, mapping, request, id);
        return toResponse(mapping);
    }

    /** Imports keep a copy of the mapping they were read with, so deleting it changes none of them. */
    public void delete(Long userId, Long id) {
        mappings.delete(findOwned(userId, id));
    }

    /**
     * The mapping an upload uses: a saved mapping or a preset, exactly one of them.
     *
     * @throws BadRequestException for GENERIC, which has no columns until the user saves a mapping
     */
    @Transactional(readOnly = true)
    public MappingSnapshot resolve(Long userId, Long mappingId, BankPreset preset) {
        if ((mappingId == null) == (preset == null)) {
            throw new BadRequestException(
                    ErrorCode.MAPPING_OR_PRESET_REQUIRED, "Choose either a saved mapping (mappingId) or a preset");
        }
        if (mappingId != null) {
            BankMapping mapping = findOwned(userId, mappingId);
            return new MappingSnapshot(mapping.getId(), mapping.getName(), mapping.getPreset(), mapping.getSettings());
        }
        if (preset == BankPreset.GENERIC) {
            throw new BadRequestException(
                    ErrorCode.GENERIC_NEEDS_MAPPING,
                    "GENERIC needs its columns mapped: save a mapping and upload with its mappingId");
        }
        return new MappingSnapshot(null, preset.name(), preset, BankPresets.settings(preset));
    }

    private void apply(Long userId, BankMapping mapping, BankMappingRequest request, Long excludeId) {
        String name = request.name().trim();
        boolean taken = mappings.findByUserIdOrderByNameAsc(userId).stream()
                .anyMatch(m -> !m.getId().equals(excludeId) && m.getName().equalsIgnoreCase(name));
        if (taken) {
            throw new ConflictException(ErrorCode.DUPLICATE_NAME, "A mapping named \"" + name + "\" already exists");
        }
        if (request.accountId() != null) {
            accounts.findByUserIdAndId(userId, request.accountId())
                    .orElseThrow(() -> new NotFoundException("Account not found"));
        }
        BankCsvParser.validate(request.settings());
        mapping.setName(name);
        mapping.setAccountId(request.accountId());
        mapping.setPreset(request.preset());
        mapping.setSettings(request.settings());
    }

    private BankMapping findOwned(Long userId, Long id) {
        return mappings.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Mapping not found"));
    }

    private static BankMappingResponse toResponse(BankMapping m) {
        return new BankMappingResponse(m.getId(), m.getName(), m.getAccountId(), m.getPreset(), m.getSettings());
    }
}
