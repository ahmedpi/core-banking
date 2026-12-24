package com.ahmed.corebanking.service;

import com.ahmed.corebanking.domain.Account;
import com.ahmed.corebanking.domain.Transaction;
import com.ahmed.corebanking.domain.TransactionStatus;
import com.ahmed.corebanking.repository.AccountRepository;
import com.ahmed.corebanking.repository.FraudAlertRepository;
import com.ahmed.corebanking.repository.TransactionRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ToolContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    //TODO
    //-Does checkRecentFraudAlerts filter out clean transactions without throwing a NullPointerException when none are flagged?

    // Deterministic Math (simulateTransferRisk):
    //-Verify boundary values ($5,000.00 -> HIGH, $2,500.00 -> MEDIUM, $500.00 -> LOW) so we know our Java threshold logic never regresses.

    @BeforeEach
    void init() {
        Map<String, Object> context = Map.of(BankingSupportTools.ACCOUNT_NUMBER_KEY, "ACC123");
        toolContext = new ToolContext(context);
    }

    @Test
    void shouldGetAccountBalanceAndOwner() {
        Account account = Account.builder()
                .accountNumber("ACC123")
                .ownerName("Ahmed")
                .balance(new BigDecimal("1000.5"))
                .build();

        Mockito.when(accountRepository.findByAccountNumber("ACC123")).thenReturn(Optional.of(account));
        String response = bankingSupportTools.getAccountBalance(toolContext);

        Assertions.assertAll(
                () -> assertTrue(response.contains("Ahmed")),
                () -> assertTrue(response.contains("ACC123")),
                () -> assertTrue(response.contains("1000.5"))
        );

        Mockito.verify(accountRepository).findByAccountNumber("ACC123");
    }

    @Test
    void shouldReturnNotFoundMessageWhenAccountDoesNotExist() {
        Mockito.when(accountRepository.findByAccountNumber("ACC123")).thenReturn(Optional.empty());
        String response = bankingSupportTools.getAccountBalance(toolContext);
        Assertions.assertEquals("No account record found for account number ACC123", response);
        Mockito.verify(accountRepository).findByAccountNumber("ACC123");
    }

    @Test
    void shouldThrowExceptionWhenToolContextIsNull() {
        assertThrows(IllegalStateException.class, () -> bankingSupportTools.getAccountBalance(null));
        Mockito.verifyNoInteractions(accountRepository);
    }

    @Test
    void shouldThrowExceptionWhenAccountNumberIsMissingOrBlank() {
        ToolContext nullContext = new ToolContext(Map.of());
        Assertions.assertAll(
                () -> assertThrows(IllegalStateException.class, () -> bankingSupportTools.getAccountBalance(nullContext)),
                () -> assertThrows(IllegalStateException.class, () -> bankingSupportTools.getRecentTransactions(nullContext)),
                () -> assertThrows(IllegalStateException.class, () -> bankingSupportTools.checkRecentFraudAlerts(nullContext))
        );

        Mockito.verifyNoInteractions(accountRepository, transactionRepository, fraudAlertRepository);

        ToolContext blankAccountNumberContext = new ToolContext(Map.of(BankingSupportTools.ACCOUNT_NUMBER_KEY, "   "));
        Assertions.assertAll(
                () -> assertThrows(IllegalStateException.class, () -> bankingSupportTools.getAccountBalance(blankAccountNumberContext)),
                () -> assertThrows(IllegalStateException.class, () -> bankingSupportTools.getRecentTransactions(blankAccountNumberContext)),
                () -> assertThrows(IllegalStateException.class, () -> bankingSupportTools.checkRecentFraudAlerts(blankAccountNumberContext))
        );

        Mockito.verifyNoInteractions(accountRepository, transactionRepository, fraudAlertRepository);
    }

    @Test
    void shouldFormatOutgoingAndIncomingRecentTransactions() {
        List<Transaction> transactionList = List.of(
                createSampleTransaction("ACC123", "ACC456", new BigDecimal("500.00"), Instant.now()),
                createSampleTransaction("ACC456", "ACC123", new BigDecimal("100.00"), Instant.now()),
                createSampleTransaction("ACC123", "ACC456", new BigDecimal("150.00"), Instant.now()),
                createSampleTransaction("ACC123", "ACC456", new BigDecimal("120.00"), Instant.now()),
                createSampleTransaction("ACC456", "ACC123", new BigDecimal("50.00"), Instant.now())
        );

        Mockito.when(transactionRepository.findRecentTransactions(Mockito.eq("ACC123"), Mockito.eq(30))).thenReturn(transactionList);

        String response = bankingSupportTools.getRecentTransactions(toolContext);

        Assertions.assertAll(
                () -> Assertions.assertTrue(response.contains("SENT to ACC456")),
                () -> Assertions.assertTrue(response.contains("Amount: $500.00")),
                () -> Assertions.assertTrue(response.contains("RECEIVED from ACC456")),
                () -> Assertions.assertTrue(response.contains("Amount: $100.00")),
                () -> Assertions.assertTrue(response.contains("Status: SUCCESS"))
        );
    }

    private Transaction createSampleTransaction(String source, String target, BigDecimal amount, Instant time) {
        return Transaction.builder().sourceAccountNumber(source)
                .targetAccountNumber(target)
                .amount(amount)
                .status(TransactionStatus.SUCCESS)
                .timestamp(time)
                .build();
    }

    @Test
    void shouldReturnNoTransactionsMessageWhenRecentHistoryIsEmpty() {
        Mockito.when(transactionRepository.findRecentTransactions(Mockito.eq("ACC123"), Mockito.eq(30))).thenReturn(List.of());

        String response = bankingSupportTools.getRecentTransactions(toolContext);

        Assertions.assertEquals("No transactions found for account ACC123 in the last 30 days", response);
    }

    @Test
    void shouldLimitRecentTransactionsToFiveResults() {
        List<Transaction> transactionList = List.of(
                createSampleTransaction("ACC123", "ACC456", new BigDecimal("300.00"), Instant.now()),
                createSampleTransaction("ACC456", "ACC123", new BigDecimal("100.00"), Instant.now()),
                createSampleTransaction("ACC123", "ACC456", new BigDecimal("200.00"), Instant.now()),
                createSampleTransaction("ACC123", "ACC456", new BigDecimal("180.00"), Instant.now()),
                createSampleTransaction("ACC123", "ACC456", new BigDecimal("120.00"), Instant.now()),
                createSampleTransaction("ACC456", "ACC123", new BigDecimal("50.00"), Instant.now())
        );

        Mockito.when(transactionRepository.findRecentTransactions(Mockito.eq("ACC123"), Mockito.eq(30))).thenReturn(transactionList);

        String response = bankingSupportTools.getRecentTransactions(toolContext);

        Assertions.assertEquals(5, response.split("\n").length);
        Assertions.assertFalse(response.contains("$50.00"));
    }
}
