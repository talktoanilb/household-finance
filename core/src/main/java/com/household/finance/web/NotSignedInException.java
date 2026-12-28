package com.household.finance.web;

/** Raised when a request needs a signed-in member and has none, or when sign-in fails. Answered with HTTP 401. */
public class NotSignedInException extends RuntimeException {

    public NotSignedInException(String message) {
        super(message);
    }
}
