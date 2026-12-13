package com.settlebook.api.domain.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerLineRepository extends JpaRepository<LedgerLineEntity, LedgerLineId> {
}
