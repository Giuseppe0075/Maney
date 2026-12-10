package com.giuseppesica.maney.illiquidasset.dto;

import com.giuseppesica.maney.illiquidasset.model.IlliquidAsset;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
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
    private Float estimatedValue;

    /**
     * Constructor to create a DTO from an IlliquidAsset entity.
     *
     * @param illiquidAsset The entity to convert
     */
    public IlliquidAssetDto(IlliquidAsset illiquidAsset) {
        this.id = illiquidAsset.getId();
        this.name = illiquidAsset.getName();
        this.description = illiquidAsset.getDescription();
        this.estimatedValue = illiquidAsset.getEstimatedValue();
    }
}
