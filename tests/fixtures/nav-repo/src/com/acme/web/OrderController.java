package com.acme.web;

import com.acme.model.Order;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
public class OrderController {

    @GetMapping("/orders")
    public List<Order> listOrders() {
        return List.of();
    }
}
