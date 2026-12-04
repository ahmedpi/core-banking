package com.ahmed.corebanking.service;

import com.ahmed.corebanking.domain.Account;
import com.ahmed.corebanking.repository.AccountRepository;
import com.ahmed.corebanking.repository.FraudAlertRepository;
import com.ahmed.corebanking.repository.TransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ToolContext;

import java.util.Map;
import java.util.Optional;

@ExtendWith(MockitoExtension.class)
public class BankingSupportToolTest {

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private FraudAlertRepository fraudAlertRepository;

    @InjectMocks
    private BankingSupportTools bankingSupportTools;

    private ToolContext toolContext;

    //security/context isolation
    //-what happens if someone tries to call a Tool without valid ToolContext or accountNumber?
    //-it should fail fast rather than defaulting or leaking data

    //data formatting and edge cases
    //-does getAccountBalance format the owner name and balance cleanly and handle missing account gracefully?
    //-Does getRecentTransactions properly label outgoing (SENT to) vs. incoming (RECEIVED from) transfers and handle an empty list?
    //-Does checkRecentFraudAlerts filter out clean transactions without throwing a NullPointerException when none are flagged?

    // Deterministic Math (simulateTransferRisk):
    //-Verify boundary values ($5,000.00 -> HIGH, $2,500.00 -> MEDIUM, $500.00 -> LOW) so we know our Java threshold logic never regresses.

    @BeforeEach
    public void init(){
        Map<String, Object> context = Map.of(BankingSupportTools.ACCOUNT_NUMBER_KEY, "ACC123");
        toolContext = new ToolContext(context);
    }

    @Test
    public void shouldGetAccountBalanceAndOwner() {
        Account account = Account.builder()
                .accountNumber("ACC123")
                .ownerName("Ahmed")
                .build();

        Mockito.when(accountRepository.findByAccountNumber("ACC123")).thenReturn(Optional.of(account));

    }
}
