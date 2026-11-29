package com.exchangepro.ledger;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface LedgerTransactionRepository extends JpaRepository<LedgerTransaction, UUID> {}
