package com.giuseppesica.maney.ledger.service;

import com.giuseppesica.maney.common.Iban;
import com.giuseppesica.maney.common.Money;
import com.giuseppesica.maney.common.exception.BadRequestException;
import com.giuseppesica.maney.common.exception.ConflictException;
import com.giuseppesica.maney.common.exception.ErrorCode;
import com.giuseppesica.maney.common.exception.NotFoundException;
import com.giuseppesica.maney.ledger.dto.AccountRequest;
import com.giuseppesica.maney.ledger.dto.AccountResponse;
import com.giuseppesica.maney.ledger.dto.BalanceRequest;
import com.giuseppesica.maney.ledger.model.Account;
import com.giuseppesica.maney.ledger.model.AccountRepository;
import com.giuseppesica.maney.ledger.model.PostingRepository;
import com.giuseppesica.maney.ledger.model.PostingRepository.AccountBalance;
import com.giuseppesica.maney.ledger.model.TransactionKind;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class AccountService {

    private final AccountRepository accounts;
    private final PostingRepository postings;
    private final TransactionService transactionService;

    public AccountService(
            AccountRepository accounts, PostingRepository postings, TransactionService transactionService) {
        this.accounts = accounts;
        this.postings = postings;
        this.transactionService = transactionService;
    }

    /** Open accounts first, then archived ones; each with its current balance. */
    @Transactional(readOnly = true)
    public List<AccountResponse> list(Long userId) {
        Map<Long, BigDecimal> balances = postings.balancesByUser(userId).stream()
                .collect(Collectors.toMap(AccountBalance::getAccountId, AccountBalance::getBalance));
        return accounts.findByUserIdOrderByArchivedAscNameAsc(userId).stream()
                .map(a -> toResponse(a, balances.getOrDefault(a.getId(), BigDecimal.ZERO)))
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse get(Long userId, Long id) {
        return withBalance(findOwned(userId, id));
    }

    public AccountResponse create(Long userId, AccountRequest request) {
        requireKnownCurrency(request.currency());
        String name = request.name().trim();
        ensureUniqueName(userId, name, null);
        String iban = uniqueIban(userId, request.iban(), null);
        Account account = new Account(userId, name, request.type(), request.currency());
        copyDetails(request, account);
        account.setIban(iban);
        return toResponse(accounts.save(account), BigDecimal.ZERO);
    }

    public AccountResponse update(Long userId, Long id, AccountRequest request) {
        Account account = findOwned(userId, id);
        requireKnownCurrency(request.currency());
        String name = request.name().trim();
        ensureUniqueName(userId, name, id);
        String iban = uniqueIban(userId, request.iban(), id);
        if (!account.getCurrency().equals(request.currency()) && postings.existsByAccountId(id)) {
            throw new ConflictException(
                    ErrorCode.ACCOUNT_CURRENCY_LOCKED, "The currency of an account with transactions cannot change");
        }
        account.setName(name);
        account.setType(request.type());
        account.setCurrency(request.currency());
        copyDetails(request, account);
        account.setIban(iban);
        return withBalance(account);
    }

    public void delete(Long userId, Long id) {
        Account account = findOwned(userId, id);
        if (postings.existsByAccountId(id)) {
            throw new ConflictException(ErrorCode.ACCOUNT_IN_USE, "The account has transactions: archive it instead");
        }
        accounts.delete(account);
    }

    /**
     * Records that the account held {@code balance} at the end of {@code date}, adding an adjustment for the
     * difference from the balance the ledger computes. Used for opening balances and to reconcile with the bank.
     */
    public AccountResponse setBalance(Long userId, Long id, BalanceRequest request) {
        Account account = findOwned(userId, id);
        BigDecimal difference = request.balance().subtract(postings.balanceAsOf(id, request.date()));
        if (difference.signum() != 0) {
            boolean raise = difference.signum() > 0;
            transactionService.record(
                    userId,
                    new TransactionDraft(
                            request.date(),
                            TransactionKind.ADJUSTMENT,
                            difference.abs(),
                            raise ? null : account,
                            raise ? account : null,
                            null,
                            // No generated note: it could only be in one language. The UI labels the row itself.
                            null,
                            false,
                            Set.of(),
                            null));
            postings.flush();
        }
        return withBalance(account);
    }

    /**
     * Saves an IBAN read from a statement on the account when it has none, in a transaction of its own, so a conflict
     * with an IBAN set at the same time elsewhere never fails the caller's work.
     *
     * @param iban normalized and valid
     * @return true if it was saved, false if the account already had an IBAN
     * @throws org.springframework.dao.DataIntegrityViolationException if another account of the user has it (saved
     *     concurrently); nothing is changed
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean adoptIban(Long userId, Long accountId, String iban) {
        return accounts.setIbanIfNone(userId, accountId, iban) == 1;
    }

    @Transactional(readOnly = true)
    public Account findOwned(Long userId, Long id) {
        return accounts.findByUserIdAndId(userId, id).orElseThrow(() -> new NotFoundException("Account not found"));
    }

    private AccountResponse withBalance(Account account) {
        return toResponse(account, postings.balanceOf(account.getId()));
    }

    private void ensureUniqueName(Long userId, String name, Long excludeId) {
        boolean taken = accounts.findByUserIdOrderByArchivedAscNameAsc(userId).stream()
                .anyMatch(a -> !a.getId().equals(excludeId) && a.getName().equalsIgnoreCase(name));
        if (taken) {
            throw new ConflictException(ErrorCode.DUPLICATE_NAME, "An account named \"" + name + "\" already exists");
        }
    }

    /**
     * The request's IBAN normalized (upper case, no spaces; null when blank).
     *
     * @throws ConflictException {@code IBAN_IN_USE} if another account of the user has it
     */
    private String uniqueIban(Long userId, String requested, Long excludeId) {
        String iban = Iban.normalize(requested);
        if (iban == null) {
            return null;
        }
        if (!Iban.isValid(iban)) {
            // The request's @Pattern already refuses it; kept so the service never stores a malformed IBAN.
            throw new BadRequestException(
                    ErrorCode.VALIDATION,
                    "Validation failed",
                    Map.of("fieldErrors", Map.of("iban", "must be an IBAN such as IT60X0542811101000000123456")));
        }
        accounts.findByUserIdAndIban(userId, iban)
                .filter(a -> !a.getId().equals(excludeId))
                .ifPresent(a -> {
                    throw new ConflictException(
                            ErrorCode.IBAN_IN_USE,
                            "The account \"" + a.getName() + "\" already has the IBAN " + iban,
                            Map.of("accountId", a.getId()));
                });
        return iban;
    }

    private static void requireKnownCurrency(String currency) {
        if (!Money.isKnownCurrency(currency)) {
            throw new BadRequestException("Unknown currency: " + currency);
        }
    }

    private static void copyDetails(AccountRequest request, Account account) {
        account.setInstitution(blankToNull(request.institution()));
        account.setNote(blankToNull(request.note()));
        account.setArchived(Boolean.TRUE.equals(request.archived()));
    }

    private static AccountResponse toResponse(Account a, BigDecimal balance) {
        return new AccountResponse(
                a.getId(),
                a.getName(),
                a.getType(),
                a.getCurrency(),
                a.getInstitution(),
                a.getNote(),
                a.getIban(),
                a.isArchived(),
                Money.display(balance, a.getCurrency()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
