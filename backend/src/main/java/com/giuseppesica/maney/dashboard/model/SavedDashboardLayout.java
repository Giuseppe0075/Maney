package com.giuseppesica.maney.dashboard.model;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** The dashboard layout a user saved (table {@code dashboard_layout}). */
@Entity
@Table(name = "dashboard_layout")
@Getter
@Setter
@NoArgsConstructor
public class SavedDashboardLayout {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private DashboardLayout layout;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public SavedDashboardLayout(Long userId) {
        this.userId = userId;
    }
}
