package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

/**
 * A listed security (ETF, ETC...): one row per ISIN, shared by all users and written only by the server
 * (docs/shared-instruments.md). Users hold a {@link UserInstrument} link with their own tax settings. Updates write only
 * the changed columns, so a resolution never overwrites a {@code history_loaded_at} set meanwhile by the backfill job.
 */
@Entity
@Table(name = "instrument")
@DynamicUpdate
@Getter
@Setter
@NoArgsConstructor
public class Instrument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 12, updatable = false)
    private String isin;

    @Column(nullable = false, length = 200)
    private String name;

    /** Price provider symbol (e.g. IWDA.AS); null means no live price. */
    @Column(length = 32)
    private String symbol;

    @Column(length = 32)
    private String exchange;

    /** Currency the quote is in. */
    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_class", nullable = false, length = 20)
    private AssetClass assetClass;

    /** As the resolver found it; null = unknown. */
    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", length = 8)
    private ProductType productType;

    /** When the server last resolved the name and listing; null = still to resolve (by the scheduled job). */
    @Column(name = "listing_resolved_at")
    private Instant listingResolvedAt;

    /** When the price history of the current symbol was loaded; null = still to load (retried by the backfill job). */
    @Column(name = "history_loaded_at")
    private Instant historyLoadedAt;

    /** When the country and sector weights were last saved; null = never. */
    @Column(name = "exposure_updated_at")
    private Instant exposureUpdatedAt;

    /** The issuer page the weights are read from (docs/exposure-sources.md); null = justETF by ISIN, or none. */
    @Enumerated(EnumType.STRING)
    @Column(name = "exposure_source_issuer", length = 16)
    private ExposureIssuer exposureSourceIssuer;

    @Column(name = "exposure_source_product", length = 64)
    private String exposureSourceProduct;

    @Column(name = "exposure_source_slug", length = 200)
    private String exposureSourceSlug;

    /** Where each dimension's weights come from; null when it has none. */
    @Enumerated(EnumType.STRING)
    @Column(name = "exposure_country_origin", length = 8)
    private ExposureOrigin exposureCountryOrigin;

    @Enumerated(EnumType.STRING)
    @Column(name = "exposure_sector_origin", length = 8)
    private ExposureOrigin exposureSectorOrigin;

    /** The issuer's date of the weights. */
    @Column(name = "exposure_as_of")
    private LocalDate exposureAsOf;

    /** The last attempt to read the issuer page, successful or not. */
    @Column(name = "exposure_fetched_at")
    private Instant exposureFetchedAt;

    /** Why the last attempt failed; null after a success. */
    @Column(name = "exposure_fetch_error", length = 255)
    private String exposureFetchError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Instrument(String isin, String name, String currency, AssetClass assetClass) {
        this.isin = isin;
        this.name = name;
        this.currency = currency;
        this.assetClass = assetClass;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
