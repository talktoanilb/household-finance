package com.household.finance.web;

import com.household.finance.match.MatchService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST layer over receipt-to-bank-line matching: find proposals, list them, confirm or turn each one down. */
@RestController
@RequestMapping("/api/matches")
public class MatchController {

    private final MatchService matches;
    private final LocalIdentity identity;

    public MatchController(MatchService matches, LocalIdentity identity) {
        this.matches = matches;
        this.identity = identity;
    }

    @PostMapping("/propose")
    public MatchService.ProposeResult propose() {
        return matches.propose(identity.current().householdId());
    }

    @GetMapping
    public List<MatchService.Match> open() {
        return matches.open(identity.current().householdId());
    }

    @PostMapping("/{id}/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@PathVariable("id") long id) {
        var who = identity.current();
        matches.confirm(who.householdId(), id, who.userId());
    }

    @PostMapping("/{id}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reject(@PathVariable("id") long id) {
        var who = identity.current();
        matches.reject(who.householdId(), id, who.userId());
    }
}
