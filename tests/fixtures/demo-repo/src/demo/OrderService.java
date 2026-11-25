package demo;

public final class OrderService {

    private final OrderRepository repository;
    private final PricingService pricing;

    public OrderService(OrderRepository repository, PricingService pricing) {
        this.repository = repository;
        this.pricing = pricing;
    }

    public Order createOrder(String id, String customer) {
        Order order = new Order(id, customer);
        repository.save(order);
        return order;
    }

    public void addItem(String orderId, OrderItem item) {
        Order order = repository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        order.addItem(item);
    }

    public long calculateTotal(String orderId) {
        Order order = repository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));
        return pricing.computeTotalCents(order);
    }
}
