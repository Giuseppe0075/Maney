package com.giuseppesica.maney.illiquidasset.dto;

import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.illiquidasset.model.IlliquidAsset;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import lombok.*;

/**
 * Data Transfer Object for IlliquidAsset.
 * Used to transfer illiquid asset data between layers without exposing the entity.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class IlliquidAssetDto {

    /**
     * Unique identifier of the illiquid asset.
     */
    private Long id;

    /**
     * Name of the illiquid asset.
     */
    @NotBlank
    @Size(max = 255)
    private String name;

    /**
     * Description of the illiquid asset.
     */
    @Size(max = 255)
    private String description;

    /**
     * Estimated value of the asset.
     */
    @NotNull
    @PositiveOrZero
    @Digits(integer = 15, fraction = 2)
    private BigDecimal estimatedValue;

    /** ISO 4217 code; EUR when omitted. */
    @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code such as EUR")
    private String currency;

    /**
     * Constructor to create a DTO from an IlliquidAsset entity.
     *
     * @param illiquidAsset The entity to convert
     */
    public IlliquidAssetDto(IlliquidAsset illiquidAsset) {
        this.id = illiquidAsset.getId();
        this.name = illiquidAsset.getName();
        this.description = illiquidAsset.getDescription();
        this.estimatedValue = Money.display(illiquidAsset.getEstimatedValue(), illiquidAsset.getCurrency());
        this.currency = illiquidAsset.getCurrency();
    }
}
