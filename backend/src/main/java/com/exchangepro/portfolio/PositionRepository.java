package com.exchangepro.portfolio;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface PositionRepository extends JpaRepository<Position, UUID> {

    Optional<Position> findByAccountIdAndSymbol(UUID accountId, String symbol);

    List<Position> findByAccountIdOrderBySymbol(UUID accountId);

    List<Position> findBySymbol(String symbol);

    List<Position> findAllByOrderByAccountIdAscSymbolAsc();
}
