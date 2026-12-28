package com.household.finance.web;

import com.household.finance.anomaly.AnomalyService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST layer over anomaly flags: look for new ones, list what is open, dismiss one. */
@RestController
@RequestMapping("/api/anomalies")
public class AnomalyController {

    private final AnomalyService anomalies;
    private final LocalIdentity identity;

    public AnomalyController(AnomalyService anomalies, LocalIdentity identity) {
        this.anomalies = anomalies;
        this.identity = identity;
    }

    @GetMapping
    public List<AnomalyService.Flag> open() {
        return anomalies.open(identity.current().householdId());
    }

    @PostMapping("/detect")
    public AnomalyService.DetectResult detect() {
        return anomalies.detect(identity.current().householdId());
    }

    @PostMapping("/{id}/dismiss")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void dismiss(@PathVariable("id") long id) {
        LocalIdentity.Who who = identity.current();
        anomalies.dismiss(who.householdId(), id, who.userId());
    }
}
