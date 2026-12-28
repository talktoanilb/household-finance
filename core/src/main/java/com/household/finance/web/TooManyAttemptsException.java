package com.household.finance.web;

/** Raised when an email has had too many wrong passwords lately. Answered with HTTP 429. */
public class TooManyAttemptsException extends RuntimeException {

    public TooManyAttemptsException() {
        super("Too many wrong tries. Wait 10 minutes and try again.");
    }
}
