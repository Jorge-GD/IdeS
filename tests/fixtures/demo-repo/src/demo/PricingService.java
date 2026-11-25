package demo;

public final class PricingService {

    private static final int BULK_DISCOUNT_THRESHOLD = 3;
    private static final int BULK_DISCOUNT_PERCENT = 10;

    public long computeTotalCents(Order order) {
        long subtotal = 0;
        int totalUnits = 0;
        for (OrderItem item : order.items()) {
            subtotal += item.subtotalCents();
            totalUnits += item.quantity();
        }
        if (totalUnits >= BULK_DISCOUNT_THRESHOLD) {
            return subtotal * (100 - BULK_DISCOUNT_PERCENT) / 100;
        }
        return subtotal;
    }
}
