package com.giuseppesica.maney.marketdata.model;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InstrumentRepository extends JpaRepository<Instrument, Long> {

    Optional<Instrument> findByIsin(String isin);

    boolean existsByIsin(String isin);

    /**
     * Loads the instrument and locks its row until the transaction ends, so refreshes saving prices for its old key
     * (their key guard reads the row {@code for share}) wait for the edit and then see the new key.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Instrument i where i.id = :id")
    Optional<Instrument> findByIdForUpdate(@Param("id") Long id);

    List<Instrument> findAllByOrderByNameAsc();

    List<Instrument> findBySymbolIsNotNull();

    /** Trades of any user on this instrument. Native, so this package does not depend on the trade entity. */
    @Query(value = "select count(*) from trade where instrument_id = :id", nativeQuery = true)
    long countTrades(@Param("id") Long id);

    /** Instruments with a symbol whose price history is still to load, oldest first. */
    @Query("select i.id from Instrument i where i.symbol is not null and i.historyLoadedAt is null order by i.id")
    List<Long> findIdsWithSymbolNeedingHistory();

    /** Instruments whose price history is still to load, oldest first (for providers keyed by ISIN). */
    @Query("select i.id from Instrument i where i.historyLoadedAt is null order by i.id")
    List<Long> findIdsNeedingHistory();

    /** Instruments linked to an issuer page whose last attempt was at or before {@code cutoff}, oldest id first. */
    @Query("select i.id from Instrument i where i.exposureSourceIssuer is not null"
            + " and (i.exposureFetchedAt is null or i.exposureFetchedAt <= :cutoff"
            + " or (i.exposureFetchError is not null and i.exposureFetchedAt <= :errorCutoff)) order by i.id")
    List<Long> findIdsWithExposureSourceFetchedBefore(
            @Param("cutoff") Instant cutoff, @Param("errorCutoff") Instant errorCutoff);

    /**
     * Unlinked instruments of {@code assetClasses} with a list left to fill (countries, or sectors of an {@code equity}
     * fund, not {@code typed}) whose last attempt was at or before {@code cutoff}, or at or before {@code errorCutoff}
     * when it failed; oldest id first.
     */
    @Query("select i.id from Instrument i where i.exposureSourceIssuer is null and i.assetClass in :assetClasses"
            + " and (i.exposureCountryOrigin is null or i.exposureCountryOrigin <> :typed"
            + " or (i.assetClass = :equity and (i.exposureSectorOrigin is null or i.exposureSectorOrigin <> :typed)))"
            + " and (i.exposureFetchedAt is null or i.exposureFetchedAt <= :cutoff"
            + " or (i.exposureFetchError is not null and i.exposureFetchedAt <= :errorCutoff)) order by i.id")
    List<Long> findUnlinkedIdsToFillFetchedBefore(
            @Param("assetClasses") Collection<AssetClass> assetClasses,
            @Param("equity") AssetClass equity,
            @Param("typed") ExposureOrigin typed,
            @Param("cutoff") Instant cutoff,
            @Param("errorCutoff") Instant errorCutoff);
}
