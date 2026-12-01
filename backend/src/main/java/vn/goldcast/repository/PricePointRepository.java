package vn.goldcast.repository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.goldcast.domain.PricePoint;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PricePointRepository extends JpaRepository<PricePoint, Long> {

    Optional<PricePoint> findTopByInstrumentIdOrderByObservedOnDesc(Long instrumentId);

    /** Most recent observation at or before a date — used to align two series on one day. */
    Optional<PricePoint> findTopByInstrumentIdAndObservedOnLessThanEqualOrderByObservedOnDesc(
            Long instrumentId, LocalDate observedOn);

    List<PricePoint> findByInstrumentIdAndObservedOnBetweenOrderByObservedOnAsc(
            Long instrumentId, LocalDate from, LocalDate to);

    long countByInstrumentId(Long instrumentId);

    /**
     * Newest observations first. Callers that need chronological order reverse the list —
     * cheaper than sorting the whole table to take the tail of it.
     */
    @Query("select p from PricePoint p where p.instrument.id = :instrumentId order by p.observedOn desc")
    List<PricePoint> findRecent(@Param("instrumentId") Long instrumentId, Pageable pageable);

    /**
     * Rows stored since a date, loaded once per instrument so ingest can skip or update
     * quotes it already has without a query per quote.
     */
    @Query("select p from PricePoint p where p.instrument.id = :instrumentId "
            + "and p.observedOn >= :from")
    List<PricePoint> findSince(@Param("instrumentId") Long instrumentId,
                               @Param("from") LocalDate from);

    /** Ngay da co du lieu tu nguon khac {@code excludedSource}, de nguon theo ngay khong hoi lai. */
    @Query("select p.observedOn from PricePoint p where p.instrument.id = :instrumentId "
            + "and p.observedOn >= :from and p.source <> :excludedSource")
    List<LocalDate> findDatesSince(@Param("instrumentId") Long instrumentId,
                                   @Param("from") LocalDate from,
                                   @Param("excludedSource") String excludedSource);

    /** Xoa cac dong cua mot nguon trong mot chuoi, vi du du lieu mo phong khi da co du lieu that. */
    @Modifying(flushAutomatically = true)
    @Query("delete from PricePoint p where p.instrument.id = :instrumentId and p.source = :source")
    int deleteByInstrumentAndSource(@Param("instrumentId") Long instrumentId,
                                    @Param("source") String source);
}
