package com.acme.service;

import com.acme.model.Money;
import com.acme.model.Order;
import com.acme.model.Order.LineItem;
import com.acme.model.OrderStatus;
import com.acme.pricing.DiscountPolicy;
import com.acme.pricing.VipDiscountPolicy;
import com.acme.repo.Repository;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.List;
import static com.acme.pricing.VipDiscountPolicy.floorZero;

@Service
public class OrderService {

    private final Repository<Order, String> orderRepo;
    private final VipDiscountPolicy vipPolicy;
    private final OrderHelper helper;

    public OrderService(Repository<Order, String> orderRepo, VipDiscountPolicy vipPolicy, OrderHelper helper) {
        this.orderRepo = orderRepo;
        this.vipPolicy = vipPolicy;
        this.helper = helper;
    }

    public Money calculate(Order order) {
        return this.calculate(order, false);
    }

    public Money calculate(Order order, boolean withTax) {
        return calculate(order, withTax, new Money(BigDecimal.ZERO, "EUR"));
    }

    public Money calculate(Order order, boolean withTax, Money coupon) {
        Money base = vipPolicy.apply(order, coupon);
        Money capped = vipPolicy.apply(order, base, withTax);
        return floorZero(capped);
    }

    public String process(String id, Money price) {
        Order order = orderRepo.findById(id);
        LineItem item = new LineItem("SKU-1", price, 2);
        order.addItem(item);
        order.addItem("SKU-2", price, 3);
        OrderStatus st = OrderStatus.PAID;
        String f1 = order.format();
        String f2 = st.format();
        String f3 = price.format();
        BigDecimal amt = price.amount();
        Order.Summary summary = order.new Summary();
        List<Money> subs = order.items().stream().map(li -> li.subtotal()).toList();
        List<Money> subsRef = order.items().stream().map(Order.LineItem::subtotal).toList();
        Money chainTotal = helper.latestOrder().total();
        orderRepo.save(order);
        DiscountPolicy<Order> policy = vipPolicy;
        Money computed = policy.compute(order);
        return f1 + f2 + f3 + amt + summary.describe() + subs.size() + subsRef.size() + chainTotal + computed;
    }

    public String unresolvedReceiver(Object unknown) {
        return unknown.toString();
    }
}
