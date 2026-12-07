package com.securetrade.trade.repository;

import com.securetrade.trade.domain.AccountingJournalEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AccountingJournalEntryRepository extends JpaRepository<AccountingJournalEntry, UUID> {

    List<AccountingJournalEntry> findByTradeIdOrderByCreatedAtAscIdAsc(UUID tradeId);
}
