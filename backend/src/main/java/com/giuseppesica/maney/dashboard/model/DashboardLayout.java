package com.giuseppesica.maney.dashboard.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * A user's dashboard, as the frontend sends and reads it: the widget instances and, per breakpoint ({@code lg},
 * {@code sm}, {@code xs}), the grid items that place them. The backend does not know widget types or settings; it only
 * checks the shape. Every {@code i} names a widget and widget ids are unique (checked by the service).
 */
public record DashboardLayout(
        @NotNull @Size(max = 50) List<@NotNull @Valid Widget> widgets,

        @NotNull @Size(max = 3)
        Map<
                        @Pattern(regexp = "lg|sm|xs", message = "must be lg, sm or xs") String,
                        @NotNull @Size(max = 50) List<@NotNull @Valid GridItem>>
                layouts) {

    public static final String ID_PATTERN = "[A-Za-z0-9_-]{1,64}";

    /** {@code settings} is optional and left out of the JSON when absent. */
    public record Widget(
            @NotNull @Pattern(regexp = ID_PATTERN) String id,

            @NotNull @Pattern(regexp = "[A-Za-z0-9]{1,40}") String type,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Size(max = 10)
            Map<@Pattern(regexp = "[A-Za-z0-9]{1,40}") String, @NotNull @Size(max = 100) String> settings) {}

    /** A widget's place on one breakpoint's grid, in columns and rows. */
    public record GridItem(
            @NotNull @Pattern(regexp = ID_PATTERN) String i,
            @NotNull @Min(0) @Max(1000) Integer x,
            @NotNull @Min(0) @Max(1000) Integer y,
            @NotNull @Min(1) @Max(12) Integer w,
            @NotNull @Min(1) @Max(100) Integer h) {}
}
