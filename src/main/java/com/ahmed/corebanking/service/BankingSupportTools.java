package com.ahmed.corebanking.service;

import com.ahmed.corebanking.domain.FraudAlert;
import com.ahmed.corebanking.domain.Transaction;
import com.ahmed.corebanking.repository.AccountRepository;
import com.ahmed.corebanking.repository.FraudAlertRepository;
import com.ahmed.corebanking.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class BankingSupportTools {

    protected final static String ACCOUNT_NUMBER_KEY = "accountNumber";
    private final static int MAX_RECENT_TX_COUNT = 5;
    private final static int MAX_RECENT_TX_DAYS = 30;

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final FraudAlertRepository fraudAlertRepository;

    @Tool(description = "Retrieves the current account balance and owner name for the authenticated FinFlow user.")
    public String getAccountBalance(ToolContext toolContext) {
        String accountNumber = extractAccountNumber(toolContext);
        log.info("AI Tool invoked: getAccountBalance for account = {}", accountNumber);
        return accountRepository.findByAccountNumber(accountNumber)
                .map(account -> String.format(
                        "Account %s (Owner: %s) has an active balance of %s.",
                        account.getAccountNumber(),
                        account.getOwnerName(),
                        account.getBalance()
                ))
                .orElse("No account record found for account number " + accountNumber);
    }

    @Tool(description = "Retrieves up to 5 most recent sent or received transfers for the authenticated FinFlow user over the last 30 days.")
    public String getRecentTransactions(ToolContext toolContext) {
        String accountNumber = extractAccountNumber(toolContext);
        log.info("AI Tool invoked: getRecentTransactions for account={}", accountNumber);

        List<Transaction> recent = transactionRepository.findRecentTransactions(accountNumber, MAX_RECENT_TX_DAYS)
                .stream()
                .limit(MAX_RECENT_TX_COUNT)
                .toList();

        if (recent.isEmpty()) {
            return "No transactions found for account " + accountNumber + " in the last " + MAX_RECENT_TX_DAYS + " days";
        }

        return recent.stream()
                .map(tx -> {
                    boolean isOutgoing = tx.getSourceAccountNumber().equals(accountNumber);
                    String direction = isOutgoing ? "SENT to " + tx.getTargetAccountNumber() : " RECEIVED from " + tx.getSourceAccountNumber();

                    return String.format("- TxID: %s | %s | Amount: $%s | Status: %s | Time: %s",
                            tx.getId(), direction, tx.getAmount(), tx.getStatus(), tx.getTimestamp());
                })
                .collect(Collectors.joining("\n"));

    }

    @Tool(description = "Checks if any of the authenticated FinFlow user's recent transfers triggered a fraud risk alert, returning the risk score, level, and reasoning.")
    public String checkRecentFraudAlerts(ToolContext toolContext) {
        String accountNumber = extractAccountNumber(toolContext);
        log.info("AI Tool invoked: checkRecentFraudAlerts for account={}", accountNumber);

        List<Transaction> recent = transactionRepository.findRecentTransactions(accountNumber, MAX_RECENT_TX_DAYS)
                .stream()
                .limit(MAX_RECENT_TX_COUNT)
                .toList();

        List<FraudAlert> alerts = recent.stream()
                .map(tx -> fraudAlertRepository.findByTransactionId(tx.getId()))
                .flatMap(Optional::stream)
                .toList();

        if (alerts.isEmpty()) {
            return "No fraud risk alerts found on recent transfers for account " + accountNumber + ".";
        }

        return alerts.stream()
                .map(alert -> String.format("- TxID: %s | Risk Level: %s (Score: %d) | Reason: %s | Flagged At: %s",
                        alert.getTransactionId(),
                        alert.getRiskLevel(),
                        alert.getRiskScore(),
                        alert.getReasoning(),
                        alert.getCreatedAt()))
                .collect(Collectors.joining("\n"));
    }

    @Tool(description = "Deterministically calculates the exact FinFlow fraud risk tier (LOW, MEDIUM, or HIGH) and base score for a hypothetical transfer given the transfer amount, 1-hour rolling volume, and 1-hour transfer count.")
    public String simulateTransferRisk(
            @ToolParam(description = "Single transfer amount in dollars, e.g. 2500.00") BigDecimal amount,
            @ToolParam(description = "Total 1-hour rolling transfer volume in dollars, e.g. 2500.00") BigDecimal oneHourVolume,
            @ToolParam(description = "Number of transfers in the last 1 hour including this one, e.g. 1") int oneHourCount
    ) {
        log.info("AI Tool invoked: simulateTransferRisk amount={}, 1hVolume={}, 1hCount={}", amount, oneHourVolume, oneHourCount);

        BigDecimal safeAmount = amount != null ? amount : BigDecimal.ZERO;
        BigDecimal safeVolume = oneHourVolume != null ? oneHourVolume : BigDecimal.ZERO;

        if (safeAmount.compareTo(new BigDecimal("5000.00")) >= 0
                || safeVolume.compareTo(new BigDecimal("10000.00")) >= 0
                || oneHourCount >= 5) {
            return String.format(
                    "Risk Tier: HIGH (Base Score: 85). Triggered because amount=$%s (>= $5,000), 1h volume=$%s (>= $10,000), or 1h count=%d (>= 5). Action: Immediate deterministic fraud alert.",
                    safeAmount, safeVolume, oneHourCount
            );
        }

        if (safeAmount.compareTo(new BigDecimal("1500.00")) >= 0
                || safeVolume.compareTo(new BigDecimal("4000.00")) >= 0
                || oneHourCount >= 3) {
            return String.format(
                    "Risk Tier: MEDIUM (Base Score: 55). Triggered because amount=$%s ($1,500.00-$4,999.99), 1h volume=$%s ($4,000.00-$9,999.99), or 1h count=%d (3-4). Action: Routed to AI behavioral risk evaluation.",
                    safeAmount, safeVolume, oneHourCount
            );
        }

        return String.format(
                "Risk Tier: LOW (Base Score: 15). Amount=$%s (< $1,500), 1h volume=$%s (< $4,000), and 1h count=%d (< 3). Action: Approved immediately as baseline activity.",
                safeAmount, safeVolume, oneHourCount
        );
    }


    private String extractAccountNumber(ToolContext toolContext) {
        if (toolContext == null || toolContext.getContext() == null) {
            throw new IllegalStateException("Missing ToolContext for account-scoped tool execution");
        }

        Object value = toolContext.getContext().get(ACCOUNT_NUMBER_KEY);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalStateException("Missing accountNumber in ToolContext");
        }

        return value.toString();
    }

}
