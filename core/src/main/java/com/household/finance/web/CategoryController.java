package com.household.finance.web;

import com.household.finance.category.CategoryService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST layer over categorization: see what has no category, apply the rules, or set one by hand. */
@RestController
@RequestMapping("/api")
public class CategoryController {

    public record CategoryRequest(String categoryCode) {}

    private final CategoryService categories;
    private final LocalIdentity identity;

    public CategoryController(CategoryService categories, LocalIdentity identity) {
        this.categories = categories;
        this.identity = identity;
    }

    @GetMapping("/transactions/uncategorized")
    public List<CategoryService.Uncategorized> uncategorized() {
        return categories.uncategorized(identity.current().householdId());
    }

    @PostMapping("/categories/apply")
    public CategoryService.ApplyResult apply() {
        return categories.applyRules(identity.current().householdId());
    }

    @PutMapping("/transactions/{id}/category")
    public CategoryService.CorrectionResult set(@PathVariable("id") long id, @RequestBody CategoryRequest body) {
        return categories.correct(identity.current().householdId(), id, body == null ? null : body.categoryCode());
    }
}
