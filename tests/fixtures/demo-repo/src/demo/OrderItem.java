package demo;

public record OrderItem(String sku, int quantity, long unitPriceCents) {

    public OrderItem {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be > 0");
        }
        if (unitPriceCents < 0) {
            throw new IllegalArgumentException("unitPriceCents must be >= 0");
        }
    }

    public long subtotalCents() {
        return quantity * unitPriceCents;
    }
}
