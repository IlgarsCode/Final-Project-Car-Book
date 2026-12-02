package com.example.demo.controller;

import com.example.demo.controller.dashboard.DashboardOrderController;
import com.example.demo.controller.web.CheckoutController;
import com.example.demo.dto.checkout.CheckoutCreateDto;
import com.example.demo.exception.CarUnavailableException;
import com.example.demo.model.Car;
import com.example.demo.model.Cart;
import com.example.demo.model.CartItem;
import com.example.demo.model.OrderStatus;
import com.example.demo.repository.PaymentRepository;
import com.example.demo.services.CartService;
import com.example.demo.services.LocationService;
import com.example.demo.services.OrderService;
import com.example.demo.services.admin.OrderAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Plain unit tests: a booking conflict is shown to the user instead of a generic error page. */
class CarConflictHandlingControllerTest {

    private final UserDetails user = User.withUsername("user@example.com").password("x").roles("USER").build();

    @Test
    void checkoutConflictReRendersCheckoutWithGlobalErrorAndKeepsTripContext() {
        CartService cartService = mock(CartService.class);
        OrderService orderService = mock(OrderService.class);
        LocationService locationService = mock(LocationService.class);
        Cart cart = new Cart();
        CartItem item = new CartItem();
        item.setCar(new Car());
        cart.getItems().add(item);
        when(cartService.getCartForUser("user@example.com")).thenReturn(cart);
        when(orderService.checkout(any(), any()))
                .thenThrow(new CarUnavailableException(List.of(1L), "Seçilmiş tarixlərdə bu avtomobil artıq rezerv olunub: BMW"));

        CheckoutController controller = new CheckoutController(cartService, orderService, locationService);
        CheckoutCreateDto form = new CheckoutCreateDto();
        BeanPropertyBindingResult br = new BeanPropertyBindingResult(form, "checkoutForm");
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("TRIP_CTX", "trip");
        ExtendedModelMap model = new ExtendedModelMap();

        String view = controller.doCheckout(user, form, br, session, model);

        assertThat(view).isEqualTo("checkout");
        assertThat(br.getGlobalErrors()).singleElement()
                .satisfies(e -> assertThat(e.getDefaultMessage()).contains("BMW"));
        assertThat(model).containsKeys("cart", "trip", "locations");
        assertThat(session.getAttribute("TRIP_CTX")).isEqualTo("trip");
    }

    @Test
    void adminStatusConflictRedirectsBackWithFlashMessage() {
        OrderAdminService orderAdminService = mock(OrderAdminService.class);
        doThrow(new CarUnavailableException(List.of(1L), "busy"))
                .when(orderAdminService).updateStatus(5L, OrderStatus.APPROVED);

        DashboardOrderController controller =
                new DashboardOrderController(orderAdminService, mock(PaymentRepository.class));
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();

        String view = controller.updateStatus(5L, OrderStatus.APPROVED, redirect);

        assertThat(view).isEqualTo("redirect:/dashboard/orders/5");
        assertThat(redirect.getFlashAttributes().get("statusError")).isEqualTo("busy");
    }
}
