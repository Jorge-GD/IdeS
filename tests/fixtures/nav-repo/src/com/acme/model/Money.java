package com.acme.model;

import java.math.BigDecimal;

public record Money(BigDecimal amount, String currency) {

    public Money {
        if (amount == null) {
            amount = BigDecimal.ZERO;
        }
        if (currency == null) {
            currency = "EUR";
        }
    }

    public Money scale(int factor) {
        return new Money(amount.multiply(BigDecimal.valueOf(factor)), currency);
    }

    public Money scale(int factor, String targetCurrency) {
        return new Money(amount.multiply(BigDecimal.valueOf(factor)), targetCurrency);
    }

    public Money add(Money other) {
        return new Money(amount.add(other.amount), currency);
    }

    public String format() {
        return amount + " " + currency;
    }
}
