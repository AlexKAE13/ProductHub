package ru.eltex.producthub.qa.repo;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import ru.eltex.producthub.qa.domain.BattlecardRequest;
import ru.eltex.producthub.qa.domain.BattlecardRequestStatus;

public interface BattlecardRequestRepository extends JpaRepository<BattlecardRequest, Long> {

    @Query("select r from BattlecardRequest r join fetch r.author left join fetch r.resolvedBy "
            + "where r.id = :id and r.deleted = false")
    Optional<BattlecardRequest> findDetailed(@Param("id") Long id);

    /** Заявки SKU в нужных статусах одним запросом (с авторами, без N+1). */
    @Query("select r from BattlecardRequest r join fetch r.author where r.skuId = :skuId and r.deleted = false "
            + "and r.status in :statuses order by r.createdAt desc")
    List<BattlecardRequest> findForSku(@Param("skuId") Long skuId,
                                       @Param("statuses") Collection<BattlecardRequestStatus> statuses);
}
