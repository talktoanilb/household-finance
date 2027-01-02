package com.household.finance.account;

import java.util.List;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The household's bank and card accounts. A statement is always imported into one account, and the importers check
 * the statement's own account digits against it, so the last four digits must be the real ones.
 * Everything is scoped by household.
 */
@Service
public class AccountService {

    static final Set<String> TYPES = Set.of("CHECKING", "SAVINGS", "CREDIT_CARD");

    public record Account(long id, String institution, String accountType, String displayName, String last4, String status) {}

    private final JdbcTemplate jdbc;

    public AccountService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Account> list(long householdId) {
        return jdbc.query("""
                SELECT id, institution, account_type, display_name, last4, status FROM financial_accounts
                WHERE household_id = ? ORDER BY status, display_name, id
                """, (rs, n) -> new Account(rs.getLong("id"), rs.getString("institution"), rs.getString("account_type"),
                rs.getString("display_name"), rs.getString("last4"), rs.getString("status")), householdId);
    }

    /** Refuses an account that is not this household's, so nothing is read or stored on its behalf. */
    public void requireInHousehold(long householdId, long accountId) {
        Integer found = jdbc.queryForObject("SELECT count(*) FROM financial_accounts WHERE id = ? AND household_id = ?",
                Integer.class, accountId, householdId);
        if (found == null || found == 0) {
            throw new IllegalArgumentException("That account does not belong to this household.");
        }
    }

    private record Clean(String institution, String accountType, String displayName, String last4) {}

    private static Clean clean(String institution, String accountType, String displayName, String last4) {
        String inst = institution == null ? "" : institution.trim();
        String name = displayName == null ? "" : displayName.trim();
        String digits = last4 == null ? "" : last4.trim();
        if (inst.isEmpty() || inst.length() > 60) {
            throw new IllegalArgumentException("Enter the bank or card company, up to 60 characters.");
        }
        if (name.isEmpty() || name.length() > 60) {
            throw new IllegalArgumentException("Enter a name for the account, up to 60 characters.");
        }
        if (accountType == null || !TYPES.contains(accountType)) {
            throw new IllegalArgumentException("The account type must be CHECKING, SAVINGS or CREDIT_CARD.");
        }
        if (!digits.matches("[0-9]{4}")) {
            throw new IllegalArgumentException("Enter the last 4 digits of the account number, digits only.");
        }
        return new Clean(inst, accountType, name, digits);
    }

    public Account create(long householdId, String institution, String accountType, String displayName, String last4) {
        Clean c = clean(institution, accountType, displayName, last4);
        try {
            long id = jdbc.queryForObject("""
                    INSERT INTO financial_accounts (household_id, institution, account_type, display_name, last4)
                    VALUES (?, ?, ?, ?, ?) RETURNING id
                    """, Long.class, householdId, c.institution(), c.accountType(), c.displayName(), c.last4());
            return new Account(id, c.institution(), c.accountType(), c.displayName(), c.last4(), "ACTIVE");
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("An account with that bank and those last 4 digits already exists.");
        }
    }

    /**
     * Corrects an account's details. Transactions already saved stay with the account. The last 4 digits are what a
     * statement is checked against, so change them only to fix a mistake.
     */
    public Account update(long householdId, long id, String institution, String accountType, String displayName, String last4) {
        Clean c = clean(institution, accountType, displayName, last4);
        int changed;
        try {
            changed = jdbc.update("""
                    UPDATE financial_accounts SET institution = ?, account_type = ?, display_name = ?, last4 = ?
                    WHERE id = ? AND household_id = ?
                    """, c.institution(), c.accountType(), c.displayName(), c.last4(), id, householdId);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("Another account with that bank and those last 4 digits already exists.");
        }
        if (changed == 0) {
            throw new IllegalArgumentException("That account was not found.");
        }
        return list(householdId).stream().filter(a -> a.id() == id).findFirst().orElseThrow();
    }
}
