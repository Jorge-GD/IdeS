package com.acme.model;

import java.util.ArrayList;
import java.util.List;

public class Order {

    private final String id;
    private OrderStatus status;
    private final List<LineItem> items = new ArrayList<>();
    private Money total;

    public Order(String id, OrderStatus status, Money total) {
        this.id = id;
        this.status = status;
        this.total = total;
    }

    public String id() {
        return id;
    }

    public OrderStatus status() {
        return status;
    }

    public List<LineItem> items() {
        return items;
    }

    public Money total() {
        return total;
    }

    public void addItem(LineItem item) {
        items.add(item);
        total = total.add(item.subtotal());
    }

    public void addItem(String sku, Money price, int qty) {
        addItem(new LineItem(sku, price, qty));
    }

    public String format() {
        return id + ":" + status.format();
    }

    public static class LineItem {
        private final String sku;
        private final Money unitPrice;
        private final int qty;

        public LineItem(String sku, Money unitPrice, int qty) {
            this.sku = sku;
            this.unitPrice = unitPrice;
            this.qty = qty;
        }

        public Money subtotal() {
            return unitPrice.scale(qty);
        }
    }

    public class Summary {
        public String describe() {
            return Order.this.format() + " (" + items.size() + ")";
        }
    }
}
