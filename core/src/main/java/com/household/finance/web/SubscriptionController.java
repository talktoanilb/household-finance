package com.household.finance.web;

import com.household.finance.subscription.SubscriptionService;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST layer over subscriptions: find them, list them with the monthly cost, record what happened to one. */
@RestController
@RequestMapping("/api/subscriptions")
public class SubscriptionController {

    /** {@code canceledOn} is optional; it defaults to today for CANCEL_REQUESTED and CANCELED. */
    public record StatusRequest(String status, LocalDate canceledOn) {}

    private final SubscriptionService subscriptions;
    private final LocalIdentity identity;

    public SubscriptionController(SubscriptionService subscriptions, LocalIdentity identity) {
        this.subscriptions = subscriptions;
        this.identity = identity;
    }

    @GetMapping
    public SubscriptionService.Overview list() {
        return subscriptions.overview(identity.current().householdId());
    }

    @PostMapping("/detect")
    public SubscriptionService.DetectResult detect() {
        return subscriptions.detect(identity.current().householdId());
    }

    @PostMapping("/{id}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void status(@PathVariable("id") long id, @RequestBody StatusRequest body) {
        subscriptions.setStatus(identity.current().householdId(), id,
                body == null ? null : body.status(), body == null ? null : body.canceledOn());
    }
}
