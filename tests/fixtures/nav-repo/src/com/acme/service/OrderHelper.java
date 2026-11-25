package com.acme.service;

import com.acme.model.Order;

public class OrderHelper {

    public Order latestOrder() {
        return null;
    }

    public String summarize(Order order) {
        return order.format();
    }

    public String formattedSummary(Order order) {
        return summarize(order);
    }
}
