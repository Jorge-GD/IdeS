package com.acme.pricing;

import com.acme.model.Money;

public interface DiscountPolicy<T> {

    Money compute(T target);

    default Money apply(T target, Money base) {
        Money discount = compute(target);
        return base.add(discount);
    }

    default Money apply(T target, Money base, boolean cap) {
        if (cap) {
            return base;
        }
        return apply(target, base);
    }
}
