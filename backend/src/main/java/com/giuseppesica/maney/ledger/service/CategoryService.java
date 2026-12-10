package com.giuseppesica.maney.ledger.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.dto.CategoryRequest;
import com.giuseppesica.maney.ledger.dto.CategoryResponse;
import com.giuseppesica.maney.ledger.model.Category;
import com.giuseppesica.maney.ledger.model.CategoryRepository;
import com.giuseppesica.maney.ledger.model.TransactionRepository;
import com.giuseppesica.maney.user.service.UserRegisteredEvent;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CategoryService {

    /** Categories every new user starts with: the ones from the original spreadsheet. Users can edit them. */
    static final List<String[]> DEFAULTS = List.of(
            new String[] {"💼", "Stipendio"},
            new String[] {"🛒", "Spesa"},
            new String[] {"🍸", "Mangiate e Bevute"},
            new String[] {"🚙", "Auto"},
            new String[] {"🎾", "Sport"},
            new String[] {"🏠", "Casa"},
            new String[] {"🏠", "Affitto"},
            new String[] {"👕", "Abbigliamento"},
            new String[] {"🔁", "Abbonamenti"},
            new String[] {"🎉", "Divertimento"},
            new String[] {"📈", "Investimenti"},
            new String[] {"🎁", "Regali"},
            new String[] {"✈️", "Viaggi"},
            new String[] {"💇", "Cura / Benessere"},
            new String[] {"🚊", "Trasporto pubblico"},
            new String[] {"⚕️", "Salute"},
            new String[] {"🎭", "Cultura"},
            new String[] {"💻", "Tecnologia"},
            new String[] {"📦", "Altro"});

    private static final Comparator<Category> BY_NAME =
            Comparator.comparing(c -> c.getName().toLowerCase());

    private final CategoryRepository categories;
    private final TransactionRepository transactions;

    public CategoryService(CategoryRepository categories, TransactionRepository transactions) {
        this.categories = categories;
        this.transactions = transactions;
    }

    @EventListener
    public void createDefaults(UserRegisteredEvent event) {
        categories.saveAll(DEFAULTS.stream()
                .map(d -> new Category(event.userId(), d[1], d[0], null))
                .toList());
    }

    /** Top-level categories, each with its subcategories, sorted by name. */
    @Transactional(readOnly = true)
    public List<CategoryResponse> list(Long userId) {
        List<Category> all = categories.findByUserId(userId);
        return all.stream()
                .filter(Category::isTopLevel)
                .sorted(BY_NAME)
                .map(top -> toResponse(
                        top,
                        all.stream()
                                .filter(c ->
                                        !c.isTopLevel() && c.getParent().getId().equals(top.getId()))
                                .sorted(BY_NAME)
                                .map(c -> toResponse(c, List.of()))
                                .toList()))
                .toList();
    }

    public CategoryResponse create(Long userId, CategoryRequest request) {
        Category parent = parentFor(userId, request.parentId(), null);
        String name = request.name().trim();
        ensureUniqueName(userId, name, parent, null);
        Category saved = categories.save(new Category(userId, name, blankToNull(request.emoji()), parent));
        return toResponse(saved, List.of());
    }

    public CategoryResponse update(Long userId, Long id, CategoryRequest request) {
        Category category = findOwned(userId, id);
        Category parent = parentFor(userId, request.parentId(), category);
        if (parent != null && hasChildren(userId, category)) {
            throw new BadRequestException("A category with subcategories cannot become a subcategory");
        }
        String name = request.name().trim();
        ensureUniqueName(userId, name, parent, id);
        category.setName(name);
        category.setEmoji(blankToNull(request.emoji()));
        category.setParent(parent);
        return toResponse(category, List.of());
    }

    public void delete(Long userId, Long id) {
        Category category = findOwned(userId, id);
        if (hasChildren(userId, category)) {
            throw new ConflictException("Delete or move its subcategories first");
        }
        if (transactions.existsByCategoryId(id)) {
            throw new ConflictException("Some transactions use this category: move them to another category first");
        }
        categories.delete(category);
    }

    @Transactional(readOnly = true)
    public Category findOwned(Long userId, Long id) {
        return categories.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Category not found"));
    }

    private Category parentFor(Long userId, Long parentId, Category category) {
        if (parentId == null) {
            return null;
        }
        if (category != null && parentId.equals(category.getId())) {
            throw new BadRequestException("A category cannot be its own parent");
        }
        Category parent = categories
                .findByUserIdAndId(userId, parentId)
                .orElseThrow(() -> new NotFoundException("Parent category not found"));
        if (!parent.isTopLevel()) {
            throw new BadRequestException("Subcategories cannot have subcategories");
        }
        return parent;
    }

    private boolean hasChildren(Long userId, Category category) {
        return categories.findByUserId(userId).stream()
                .anyMatch(c -> c.getParent() != null && c.getParent().getId().equals(category.getId()));
    }

    private void ensureUniqueName(Long userId, String name, Category parent, Long excludeId) {
        Long parentId = parent == null ? null : parent.getId();
        boolean taken = categories.findByUserId(userId).stream()
                .anyMatch(c -> !c.getId().equals(excludeId)
                        && c.getName().equalsIgnoreCase(name)
                        && Objects.equals(
                                c.getParent() == null ? null : c.getParent().getId(), parentId));
        if (taken) {
            throw new ConflictException("A category named \"" + name + "\" already exists here");
        }
    }

    private static CategoryResponse toResponse(Category c, List<CategoryResponse> children) {
        return new CategoryResponse(
                c.getId(),
                c.getName(),
                c.getEmoji(),
                c.getParent() == null ? null : c.getParent().getId(),
                children);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
