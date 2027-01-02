package com.household.finance.web;

import com.household.finance.summary.SummaryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST layer over the monthly spending summary. */
@RestController
@RequestMapping("/api/summary")
public class SummaryController {

    private final SummaryService summaries;
    private final LocalIdentity identity;

    public SummaryController(SummaryService summaries, LocalIdentity identity) {
        this.summaries = summaries;
        this.identity = identity;
    }

    /** {@code month} is optional, like 2026-12; it defaults to the newest month with any data. */
    @GetMapping
    public SummaryService.Summary summary(@RequestParam(value = "month", required = false) String month) {
        return summaries.summary(identity.current().householdId(), month);
    }
}
