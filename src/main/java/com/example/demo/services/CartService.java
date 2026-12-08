package com.example.demo.services;

import com.example.demo.dto.enums.PricingRateType;
import com.example.demo.model.Cart;
import com.example.demo.model.CartItem;

public interface CartService {
    Cart getOrCreateCartForUser(String email);
    Cart getCartForUser(String email);

    /**
     * Adds the car with the given rate to the user's cart and returns the cart item.
     * Throws {@code ResponseStatusException} (400/404) with a customer-readable reason when the car cannot be booked,
     * e.g. it has no price for that rate.
     */
    CartItem addToCart(String email, Long carId, PricingRateType rateType, Integer unitCount);

    void removeItem(String email, Long itemId);
    void clearCart(String email);
}
