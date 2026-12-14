package com.giuseppesica.maney.ledger.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Category or subcategory (only two levels: a subcategory's parent is always a top-level category). */
@Entity
@Table(name = "category")
@Getter
@Setter
@NoArgsConstructor
public class Category {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    private Category parent;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 16)
    private String emoji;

    /** What the user files under the category, in their own words (sent to Jev with bank import suggestions). */
    @Column(length = 500)
    private String hint;

    public Category(Long userId, String name, String emoji, Category parent) {
        this.userId = userId;
        this.name = name;
        this.emoji = emoji;
        this.parent = parent;
    }

    public boolean isTopLevel() {
        return parent == null;
    }
}
