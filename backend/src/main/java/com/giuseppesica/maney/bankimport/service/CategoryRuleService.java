package com.giuseppesica.maney.bankimport.service;

import com.giuseppesica.maney.bankimport.dto.CategoryRuleRequest;
import com.giuseppesica.maney.bankimport.dto.CategoryRuleResponse;
import com.giuseppesica.maney.bankimport.model.CategoryRule;
import com.giuseppesica.maney.bankimport.model.CategoryRuleRepository;
import com.giuseppesica.maney.bankimport.model.RuleMatch;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import com.giuseppesica.maney.ledger.service.CategoryService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CategoryRuleService {

    private final CategoryRuleRepository rules;
    private final CategoryService categoryService;

    public CategoryRuleService(CategoryRuleRepository rules, CategoryService categoryService) {
        this.rules = rules;
        this.categoryService = categoryService;
    }

    /** In the order rules are tried. */
    @Transactional(readOnly = true)
    public List<CategoryRuleResponse> list(Long userId) {
        return rules.findInOrder(userId).stream()
                .map(CategoryRuleService::toResponse)
                .toList();
    }

    public CategoryRuleResponse create(Long userId, CategoryRuleRequest request) {
        CategoryRule rule = new CategoryRule(userId);
        apply(userId, rule, request, null);
        return toResponse(rules.save(rule));
    }

    public CategoryRuleResponse update(Long userId, Long id, CategoryRuleRequest request) {
        CategoryRule rule = findOwned(userId, id);
        apply(userId, rule, request, id);
        return toResponse(rule);
    }

    public void delete(Long userId, Long id) {
        rules.delete(findOwned(userId, id));
    }

    /** The user's rules, for {@link #remember}: loaded once per batch. */
    @Transactional(readOnly = true)
    public List<CategoryRule> loadForRemember(Long userId) {
        return new ArrayList<>(rules.findInOrder(userId));
    }

    /**
     * Learns "rows about {@code merchant} of this kind go to {@code category}": updates the CONTAINS rule for that
     * merchant and kind, or creates it (and adds it to {@code known}).
     *
     * @param known the user's rules, from {@link #loadForRemember}
     */
    public CategoryRule remember(
            Long userId, String merchant, Category category, TransactionKind kind, List<CategoryRule> known) {
        CategoryRule rule = known.stream()
                .filter(r -> sameRule(r, RuleMatch.CONTAINS, merchant, kind))
                .findFirst()
                .orElseGet(() -> {
                    CategoryRule created = new CategoryRule(userId);
                    created.setPattern(merchant);
                    created.setMatch(RuleMatch.CONTAINS);
                    created.setKind(kind);
                    known.add(created);
                    return created;
                });
        rule.setCategory(category);
        return rules.save(rule);
    }

    @Transactional(readOnly = true)
    public CategoryRule findOwned(Long userId, Long id) {
        return rules.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Rule not found"));
    }

    private void apply(Long userId, CategoryRule rule, CategoryRuleRequest request, Long excludeId) {
        String pattern = request.pattern().trim();
        TransactionKind kind = request.kind();
        if (kind != null && !kind.canBeCounted()) {
            throw new BadRequestException(
                    ErrorCode.RULE_INVALID_KIND, "A rule applies to expenses, incomes or both (no kind)");
        }
        if (request.match() == RuleMatch.REGEX) {
            RuleMatcher.compile(pattern);
        }
        if (find(userId, request.match(), pattern, kind, excludeId).isPresent()) {
            throw new ConflictException(ErrorCode.RULE_DUPLICATE, "A rule with this pattern already exists");
        }
        rule.setPattern(pattern);
        rule.setMatch(request.match());
        rule.setKind(kind);
        rule.setCategory(categoryService.findOwned(userId, request.categoryId()));
        rule.setPriority(request.priority() == null ? 0 : request.priority());
    }

    private Optional<CategoryRule> find(
            Long userId, RuleMatch match, String pattern, TransactionKind kind, Long excludeId) {
        return rules.findInOrder(userId).stream()
                .filter(r -> !r.getId().equals(excludeId))
                .filter(r -> sameRule(r, match, pattern, kind))
                .findFirst();
    }

    private static boolean sameRule(CategoryRule r, RuleMatch match, String pattern, TransactionKind kind) {
        return r.getMatch() == match && r.getPattern().equalsIgnoreCase(pattern) && Objects.equals(r.getKind(), kind);
    }

    static CategoryRuleResponse toResponse(CategoryRule r) {
        return new CategoryRuleResponse(
                r.getId(),
                r.getPattern(),
                r.getMatch(),
                r.getCategory().getId(),
                r.getKind(),
                r.getPriority(),
                r.getHits(),
                r.getLastUsedAt());
    }
}
