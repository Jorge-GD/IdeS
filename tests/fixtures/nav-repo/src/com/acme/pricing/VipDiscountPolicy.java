package com.acme.pricing;

import com.acme.model.Money;
import com.acme.model.Order;
import org.springframework.stereotype.Service;

@Service
public class VipDiscountPolicy implements DiscountPolicy<Order> {

    @Override
    public Money compute(Order target) {
        return target.total().scale(1);
    }

    public static Money floorZero(Money money) {
        return money;
    }
}
