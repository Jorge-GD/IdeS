package demo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Order {

    private final String id;
    private final String customer;
    private final List<OrderItem> items = new ArrayList<>();

    public Order(String id, String customer) {
        this.id = id;
        this.customer = customer;
    }

    public String id() {
        return id;
    }

    public String customer() {
        return customer;
    }

    public void addItem(OrderItem item) {
        items.add(item);
    }

    public List<OrderItem> items() {
        return Collections.unmodifiableList(items);
    }
}
