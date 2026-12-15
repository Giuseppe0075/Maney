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

    List<Instrument> findBySymbolIsNotNull();

    /** The instrument if the user has it in their list (a {@link UserInstrument} link). */
    @Query("select i from Instrument i where i.id = :id and exists"
            + " (select 1 from UserInstrument ui where ui.userId = :userId and ui.instrument = i)")
    Optional<Instrument> findLinked(@Param("userId") Long userId, @Param("id") Long id);

    /** Instruments whose name and listing the server has still to resolve, oldest first. */
    @Query("select i.id from Instrument i where i.listingResolvedAt is null order by i.id")
    List<Long> findIdsNeedingResolution();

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
     * Instruments not linked to an issuer page, of {@code assetClasses}, whose last attempt was at or before
     * {@code cutoff}, or at or before {@code errorCutoff} when it failed; oldest id first.
     */
    @Query("select i.id from Instrument i where i.exposureSourceIssuer is null and i.assetClass in :assetClasses"
            + " and (i.exposureFetchedAt is null or i.exposureFetchedAt <= :cutoff"
            + " or (i.exposureFetchError is not null and i.exposureFetchedAt <= :errorCutoff)) order by i.id")
    List<Long> findUnlinkedIdsFetchedBefore(
            @Param("assetClasses") Collection<AssetClass> assetClasses,
            @Param("cutoff") Instant cutoff,
            @Param("errorCutoff") Instant errorCutoff);
}
