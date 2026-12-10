package com.giuseppesica.maney.ledger.model;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TagRepository extends JpaRepository<Tag, Long> {

    Optional<Tag> findByUserIdAndId(Long userId, Long id);

    List<Tag> findByUserIdOrderByNameAsc(Long userId);
}
