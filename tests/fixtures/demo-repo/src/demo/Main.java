package demo;

public final class Main {

    public static void main(String[] args) {
        OrderRepository repository = new OrderRepository();
        PricingService pricing = new PricingService();
        OrderService service = new OrderService(repository, pricing);

        Order order = service.createOrder("ORD-100", "ACME");
        service.addItem(order.id(), new OrderItem("Widget", 2, 1500));
        service.addItem(order.id(), new OrderItem("Cable", 1, 500));

        long total = service.calculateTotal(order.id());
        System.out.println("Order " + order.id() + " total=" + total);
    }
}
