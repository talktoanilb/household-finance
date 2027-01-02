package com.household.finance.web;

import com.household.finance.account.AccountService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST layer over the household's accounts: list them, add one, correct one. */
@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    public record CreateRequest(String institution, String accountType, String displayName, String last4) {}

    private final AccountService accounts;
    private final LocalIdentity identity;

    public AccountController(AccountService accounts, LocalIdentity identity) {
        this.accounts = accounts;
        this.identity = identity;
    }

    @GetMapping
    public List<AccountService.Account> list() {
        return accounts.list(identity.current().householdId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountService.Account create(@RequestBody CreateRequest body) {
        return accounts.create(identity.current().householdId(), body.institution(), body.accountType(),
                body.displayName(), body.last4());
    }

    @PutMapping("/{id}")
    public AccountService.Account update(@PathVariable("id") long id, @RequestBody CreateRequest body) {
        return accounts.update(identity.current().householdId(), id, body.institution(), body.accountType(),
                body.displayName(), body.last4());
    }
}
