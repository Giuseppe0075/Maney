package com.giuseppesica.maney.dashboard.service;

import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.dashboard.dto.DashboardLayoutResponse;
import com.giuseppesica.maney.dashboard.model.DashboardLayout;
import com.giuseppesica.maney.dashboard.model.SavedDashboardLayout;
import com.giuseppesica.maney.dashboard.model.SavedDashboardLayoutRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The saved dashboard layout of a user (docs/dashboard-widgets.md, "Backend"). */
@Service
@Transactional
public class DashboardLayoutService {

    private final SavedDashboardLayoutRepository layouts;
    private final Clock clock;

    public DashboardLayoutService(SavedDashboardLayoutRepository layouts, Clock clock) {
        this.layouts = layouts;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public DashboardLayoutResponse layout(Long userId) {
        return new DashboardLayoutResponse(
                layouts.findById(userId).map(SavedDashboardLayout::getLayout).orElse(null));
    }

    /** Saves the layout, replacing the one saved before. */
    public DashboardLayoutResponse save(Long userId, DashboardLayout layout) {
        Set<String> ids = new HashSet<>();
        for (DashboardLayout.Widget widget : layout.widgets()) {
            if (!ids.add(widget.id())) {
                throw new BadRequestException("Duplicate widget id " + widget.id());
            }
        }
        for (Map.Entry<String, List<DashboardLayout.GridItem>> breakpoint :
                layout.layouts().entrySet()) {
            Set<String> placed = new HashSet<>();
            for (DashboardLayout.GridItem item : breakpoint.getValue()) {
                if (!ids.contains(item.i())) {
                    throw new BadRequestException(
                            "Grid item " + item.i() + " on " + breakpoint.getKey() + " names no widget");
                }
                if (!placed.add(item.i())) {
                    throw new BadRequestException("Grid item " + item.i() + " appears twice on " + breakpoint.getKey());
                }
            }
        }
        SavedDashboardLayout saved = layouts.findById(userId).orElseGet(() -> new SavedDashboardLayout(userId));
        saved.setLayout(layout);
        saved.setUpdatedAt(Instant.now(clock));
        return new DashboardLayoutResponse(layouts.save(saved).getLayout());
    }

    /** Back to the default layout. Nothing to delete is fine. */
    public void reset(Long userId) {
        layouts.deleteById(userId);
    }
}
