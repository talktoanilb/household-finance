package com.household.finance.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Adding and listing accounts against PostgreSQL. Each test is rolled back. Data is synthetic. */
@SpringBootTest
@Transactional
class AccountServiceTest {

    @Autowired AccountService service;
    @Autowired JdbcTemplate jdbc;

    long household;
    long otherHousehold;

    @BeforeEach
    void seed() {
        household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('a') RETURNING id", Long.class);
        otherHousehold = jdbc.queryForObject("INSERT INTO households (name) VALUES ('b') RETURNING id", Long.class);
    }

    @Test
    void anAccountIsAddedAndListed() {
        var created = service.create(household, " Test Bank ", "CHECKING", " Everyday ", "1234");
        assertEquals("Test Bank", created.institution());
        var list = service.list(household);
        assertEquals(1, list.size());
        assertEquals("Everyday", list.get(0).displayName());
        assertEquals("ACTIVE", list.get(0).status());
    }

    @Test
    void anotherHouseholdDoesNotSeeIt() {
        service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        assertEquals(0, service.list(otherHousehold).size());
    }

    @Test
    void theSameBankAndDigitsInAnotherHouseholdIsFine() {
        service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        service.create(otherHousehold, "Test Bank", "CHECKING", "Everyday", "1234");
        assertEquals(1, service.list(otherHousehold).size());
    }

    @Test
    void badInputIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> service.create(household, "", "CHECKING", "Everyday", "1234"));
        assertThrows(IllegalArgumentException.class, () -> service.create(household, "Test Bank", "CHECKING", " ", "1234"));
        assertThrows(IllegalArgumentException.class, () -> service.create(household, "Test Bank", "BROKERAGE", "Everyday", "1234"));
        assertThrows(IllegalArgumentException.class, () -> service.create(household, "Test Bank", "CHECKING", "Everyday", "12a4"));
        assertThrows(IllegalArgumentException.class, () -> service.create(household, "Test Bank", "CHECKING", "Everyday", "123"));
        assertThrows(IllegalArgumentException.class, () -> service.create(household, "Test Bank", "CHECKING", "Everyday", null));
    }

    @Test
    void aRepeatedBankAndDigitsIsRefused() {
        service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        assertThrows(IllegalArgumentException.class, () -> service.create(household, "Test Bank", "SAVINGS", "Other", "1234"));
    }

    @Test
    void onlyTheOwnHouseholdsAccountPassesTheCheck() {
        var mine = service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        service.requireInHousehold(household, mine.id());
        assertThrows(IllegalArgumentException.class, () -> service.requireInHousehold(otherHousehold, mine.id()));
        assertThrows(IllegalArgumentException.class, () -> service.requireInHousehold(household, -1));
    }

    @Test
    void anAccountCanBeCorrected() {
        var a = service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        var fixed = service.update(household, a.id(), "Test Bank", "SAVINGS", "Rainy day", "4321");
        assertEquals("4321", fixed.last4());
        assertEquals("SAVINGS", fixed.accountType());
        assertEquals("Rainy day", service.list(household).get(0).displayName());
        assertEquals(1, service.list(household).size());
    }

    @Test
    void anotherHouseholdCannotCorrectIt() {
        var a = service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        assertThrows(IllegalArgumentException.class,
                () -> service.update(otherHousehold, a.id(), "Test Bank", "CHECKING", "Hijacked", "1234"));
    }

    @Test
    void aCorrectionIsCheckedLikeANewAccount() {
        var a = service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        assertThrows(IllegalArgumentException.class, () -> service.update(household, a.id(), "Test Bank", "CHECKING", "Everyday", "12"));
        assertThrows(IllegalArgumentException.class, () -> service.update(household, -1, "Test Bank", "CHECKING", "Everyday", "1234"));
    }

    @Test
    void aCorrectionCannotCollideWithAnotherAccount() {
        service.create(household, "Test Bank", "CHECKING", "Everyday", "1234");
        var b = service.create(household, "Test Bank", "SAVINGS", "Other", "5678");
        assertThrows(IllegalArgumentException.class, () -> service.update(household, b.id(), "Test Bank", "SAVINGS", "Other", "1234"));
    }
}
