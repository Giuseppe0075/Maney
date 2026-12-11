package com.giuseppesica.maney.ledger.service;

import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.dto.TagRequest;
import com.giuseppesica.maney.ledger.dto.TagResponse;
import com.giuseppesica.maney.ledger.model.Tag;
import com.giuseppesica.maney.ledger.model.TagRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class TagService {

    private final TagRepository tags;

    public TagService(TagRepository tags) {
        this.tags = tags;
    }

    @Transactional(readOnly = true)
    public List<TagResponse> list(Long userId) {
        return tags.findByUserIdOrderByNameAsc(userId).stream()
                .map(TagService::toResponse)
                .toList();
    }

    public TagResponse rename(Long userId, Long id, TagRequest request) {
        Tag tag = tags.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Tag not found"));
        String name = request.name().trim();
        boolean taken = tags.findByUserIdOrderByNameAsc(userId).stream()
                .anyMatch(t -> !t.getId().equals(id) && t.getName().equalsIgnoreCase(name));
        if (taken) {
            throw new ConflictException(ErrorCode.DUPLICATE_NAME, "A tag named \"" + name + "\" already exists");
        }
        tag.setName(name);
        return toResponse(tag);
    }

    /** Deleting a tag removes it from its transactions (the join rows cascade). */
    public void delete(Long userId, Long id) {
        Tag tag = tags.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Tag not found"));
        tags.delete(tag);
    }

    /** The user's tags with these names (case-insensitive), creating the missing ones. */
    public Set<Tag> resolve(Long userId, Collection<String> names) {
        return resolve(userId, names, index(userId));
    }

    /**
     * Same as {@link #resolve(Long, Collection)} with a caller-held index of the user's tags by lower-case name, so
     * bulk callers load the tags once. New tags are added to the index.
     */
    public Set<Tag> resolve(Long userId, Collection<String> names, Map<String, Tag> index) {
        Set<Tag> result = new LinkedHashSet<>();
        if (names == null) {
            return result;
        }
        for (String raw : names) {
            String name = raw == null ? "" : raw.trim();
            if (name.isEmpty()) {
                continue;
            }
            result.add(index.computeIfAbsent(name.toLowerCase(Locale.ROOT), key -> tags.save(new Tag(userId, name))));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Tag> index(Long userId) {
        Map<String, Tag> index = new HashMap<>();
        tags.findByUserIdOrderByNameAsc(userId)
                .forEach(t -> index.put(t.getName().toLowerCase(Locale.ROOT), t));
        return index;
    }

    private static TagResponse toResponse(Tag tag) {
        return new TagResponse(tag.getId(), tag.getName());
    }
}
