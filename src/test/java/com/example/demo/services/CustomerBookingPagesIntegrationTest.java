package com.example.demo.services;

import com.example.demo.dto.checkout.CheckoutCreateDto;
import com.example.demo.dto.enums.PricingRateType;
import com.example.demo.model.Order;
import com.example.demo.model.Payment;
import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * What a customer sees on the car, cart, checkout and payment pages (real PostgreSQL, real templates).
 */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class CustomerBookingPagesIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @MockitoBean EmailService emailService; // no SMTP in tests

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired CartService cartService;
    @Autowired OrderService orderService;
    @Autowired PaymentService paymentService;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final String group = "booking-" + run;

    @BeforeEach
    void carGroup() {
        // the car list only shows cars that have a category and a segment
        jdbc.update("insert into car_categories(name, slug) values (?, ?)", group, group);
        jdbc.update("insert into car_segments(name, slug) values (?, ?)", group, group);
    }

    // ------------------------------------------------------------------ 1. no "₼0" for a car without a price

    @Test
    void carWithoutPricingShowsPriceOnRequestInsteadOfZero() throws Exception {
        String slug = newCar("NoPrice", null, null, null);   // no car_pricing row, like most demo cars
        Long carId = carId(slug);

        String page = html(get("/avtomobiller/" + slug));
        assertThat(page)
                .contains("Qiymət sorğu ilə")
                .contains("Bizimlə əlaqə")
                .doesNotContain("<span>₼</span><span>0</span>")
                .doesNotContain("/per day")
                .doesNotContain(slug + "?rate=")                              // no Saatlıq/Günlük/Lizinq buttons
                .doesNotContain("name=\"carId\" value=\"" + carId + "\"");   // no "İndi bron et" form

        String list = html(get("/avtomobiller").param("category", group));
        assertThat(list)
                .contains("NoPrice " + run)
                .contains("Qiymət sorğu ilə")
                .doesNotContain("₼<span>0</span>")
                .doesNotContain("name=\"carId\" value=\"" + carId + "\"");
    }

    @Test
    void onlyTheRatesThatHaveAPriceAreOffered() throws Exception {
        String slug = newCar("DailyOnly", "0", "160", "0");
        Long carId = carId(slug);

        String daily = html(get("/avtomobiller/" + slug));
        assertThat(daily)
                .contains("<span>₼</span><span>160.00</span>")
                .contains("/gün")
                .contains(slug + "?rate=DAILY")
                .doesNotContain(slug + "?rate=HOURLY")
                .doesNotContain(slug + "?rate=LEASING")
                .doesNotContain("/per day")
                .doesNotContain(">DAILY<")
                .contains("name=\"carId\" value=\"" + carId + "\"");

        // an old link to a rate without a price: no "₼0 /saat" and nothing to book with that rate
        String hourly = html(get("/avtomobiller/" + slug).param("rate", "HOURLY"));
        assertThat(hourly)
                .contains("Bu tarif üçün qiymət yoxdur")
                .doesNotContain("<span>₼</span><span>0</span>")
                .doesNotContain("/per hour")
                .doesNotContain("name=\"carId\" value=\"" + carId + "\"");
    }

    // ------------------------------------------------------------------ 4. "İndi bron et" is never silent

    @Test
    void bookNowWithoutDatesTellsTheCustomerTheCarIsInTheCart() throws Exception {
        String customer = newUser("nodates");
        String slug = newCar("Booked", "0", "90", "0");

        // exactly what the car page form sends when it was opened without search parameters
        MvcResult added = mockMvc.perform(post("/sebet/elave-et").with(csrf()).with(user(customer).roles("USER"))
                        .header("Referer", "http://localhost/avtomobiller/" + slug)
                        .param("carId", carId(slug).toString()).param("rateType", "DAILY").param("unitCount", "1")
                        .param("pickupLoc", "").param("dropoffLoc", "").param("pickupDate", "").param("dropoffDate", ""))
                .andExpect(redirectedUrl("/avtomobiller/" + slug))
                .andExpect(flash().attribute("flashSuccess", "IT Booked " + run + " səbətə əlavə olundu."
                        + " Götürmə və təhvil tarixlərini sifarişi rəsmiləşdirərkən seçəcəksiniz."))
                .andReturn();
        assertThat(cartItemCount(customer)).isEqualTo(1);

        String page = html(get("/avtomobiller/" + slug).with(user(customer).roles("USER")).flashAttrs(added.getFlashMap()));
        assertThat(page).contains("IT Booked " + run + " səbətə əlavə olundu.").contains("Səbətə keç");
    }

    @Test
    void bookingACarWithoutAPriceExplainsWhyInsteadOfShowingAnErrorPage() throws Exception {
        String customer = newUser("noprice");
        String unpriced = newCar("Unpriced", null, null, null);
        String dailyOnly = newCar("DailyOnly", "0", "90", "0");

        MvcResult rejected = mockMvc.perform(post("/sebet/elave-et").with(csrf()).with(user(customer).roles("USER"))
                        .header("Referer", "http://localhost/avtomobiller")
                        .param("carId", carId(unpriced).toString()).param("rateType", "DAILY"))
                .andExpect(redirectedUrl("/avtomobiller"))
                .andExpect(flash().attribute("flashError",
                        "Bu avtomobil üçün seçilən tarifin qiyməti hələ təyin olunmayıb. Bron üçün bizimlə əlaqə saxlayın."))
                .andReturn();

        // a rate left at 0 is not added as a free item either
        mockMvc.perform(post("/sebet/elave-et").with(csrf()).with(user(customer).roles("USER"))
                        .header("Referer", "http://localhost/avtomobiller/" + dailyOnly)
                        .param("carId", carId(dailyOnly).toString()).param("rateType", "HOURLY"))
                .andExpect(redirectedUrl("/avtomobiller/" + dailyOnly))
                .andExpect(flash().attributeExists("flashError"));

        assertThat(cartItemCount(customer)).isZero();

        String page = html(get("/avtomobiller").with(user(customer).roles("USER")).flashAttrs(rejected.getFlashMap()));
        assertThat(page).contains("qiyməti hələ təyin olunmayıb");
    }

    // ------------------------------------------------------------------ 4 + 2. checkout: dates from the cart, customer wording

    @Test
    void checkoutPrefillsTheTripDatesKeptForTheCartAndShowsNoDeveloperText() throws Exception {
        String customer = newUser("dates");
        String slug = newCar("Trip", "0", "90", "0");
        Long location = newLocation();
        LocalDate pickup = LocalDate.now().plusDays(20);
        LocalDate dropoff = pickup.plusDays(3);
        MockHttpSession session = new MockHttpSession();

        // search result -> car page (keeps the trip) -> "İndi bron et"
        mockMvc.perform(get("/avtomobiller/" + slug).session(session).with(user(customer).roles("USER"))
                        .param("pickupLoc", location.toString()).param("dropoffLoc", location.toString())
                        .param("pickupDate", pickup.toString()).param("dropoffDate", dropoff.toString()))
                .andExpect(status().isOk());
        mockMvc.perform(post("/sebet/elave-et").session(session).with(csrf()).with(user(customer).roles("USER"))
                        .header("Referer", "http://localhost/avtomobiller/" + slug)
                        .param("carId", carId(slug).toString()).param("rateType", "DAILY"))
                .andExpect(flash().attribute("flashSuccess", "IT Trip " + run + " səbətə əlavə olundu."));

        assertThat(html(get("/sebet").session(session).with(user(customer).roles("USER"))))
                .contains(pickup.toString()).contains(dropoff.toString());

        String checkout = html(get("/sifaris").session(session).with(user(customer).roles("USER")));
        assertThat(checkout)
                .contains("name=\"pickupDate\" value=\"" + pickup + "\"")
                .contains("name=\"dropoffDate\" value=\"" + dropoff + "\"")
                .doesNotContain("snapshot")
                .doesNotContain("OrderItem")
                .doesNotContain(">DAILY<")
                .contains("Günlük")
                .contains("ödənişdən əvvəl sizə göstərilir");
    }

    // ------------------------------------------------------------------ 3. one order number for the customer

    @Test
    void paymentPageShowsTheSameOrderNumberAsTheCustomersOrderPage() throws Exception {
        String customer = newUser("number");
        String slug = newCar("Paid", "0", "90", "0");
        cartService.addToCart(customer, carId(slug), PricingRateType.DAILY, 1);
        Long location = newLocation();

        CheckoutCreateDto dto = new CheckoutCreateDto();
        dto.setPickupLocationId(location);
        dto.setDropoffLocationId(location);
        dto.setPickupDate(LocalDate.of(2061, 3, 1));
        dto.setDropoffDate(LocalDate.of(2061, 3, 3));
        Order order = orderService.checkout(customer, dto);

        // make the database id and the customer's order number differ, as they do for any returning customer
        long customerNo = order.getId() + 1000;
        jdbc.update("update orders set user_order_no = ? where id = ?", customerNo, order.getId());

        Payment payment = paymentService.startPayment(customer, order.getId());
        String payPage = html(get("/odenis/kassa/" + payment.getId()).with(user(customer).roles("USER")));
        assertThat(payPage)
                .contains("Sifariş #<span>" + customerNo + "</span>")
                .doesNotContain("Sifariş #<span>" + order.getId() + "</span>");

        String orderPage = html(get("/sifarislerim/" + customerNo).with(user(customer).roles("USER")));
        assertThat(orderPage).contains("Sifariş #<span>" + customerNo + "</span>");
    }

    // ------------------------------------------------------------------ helpers

    private String html(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    /** Creates an active car; {@code null} daily rate means no pricing row at all. */
    private String newCar(String title, String hourly, String daily, String leasing) {
        String slug = "booking-" + title.toLowerCase() + "-" + run;
        jdbc.update("""
                insert into cars(title, brand, slug, year, is_active, category_id, segment_id)
                values (?, 'IT', ?, 2024, true,
                  (select id from car_categories where slug = ?), (select id from car_segments where slug = ?))""",
                title + " " + run, slug, group, group);
        if (daily != null) {
            jdbc.update("""
                    insert into car_pricing(car_id,hourly_rate,daily_rate,monthly_leasing_rate,is_active,
                      hourly_discount_active,daily_discount_active,leasing_discount_active)
                    values (?,?::numeric,?::numeric,?::numeric,true,false,false,false)""",
                    carId(slug), hourly, daily, leasing);
        }
        return slug;
    }

    private Long carId(String slug) {
        return jdbc.queryForObject("select id from cars where slug = ?", Long.class, slug);
    }

    private String newUser(String name) {
        String email = name + "-" + run + "@example.test";
        jdbc.update("insert into users(email, full_name, password_hash, is_active) values (?, 'IT User', 'not-used', true)",
                email);
        return email;
    }

    private Long newLocation() {
        String name = "IT location " + run;
        jdbc.update("insert into locations(name, is_active, sort_order) values (?, true, 0)", name);
        return jdbc.queryForObject("select id from locations where name = ?", Long.class, name);
    }

    private int cartItemCount(String customer) {
        return jdbc.queryForObject("""
                select count(*) from cart_items ci join carts c on c.id = ci.cart_id
                join users u on u.id = c.user_id where u.email = ?
                """, Integer.class, customer);
    }

    @AfterEach
    void cleanUp() {
        String like = "%" + run + "%";
        String users = "select id from users where email like ?";
        jdbc.update("delete from payments where order_id in (select id from orders where user_id in (" + users + "))", like);
        jdbc.update("delete from order_items where order_id in (select id from orders where user_id in (" + users + "))", like);
        jdbc.update("delete from orders where user_id in (" + users + ")", like);
        jdbc.update("delete from cart_items where cart_id in (select id from carts where user_id in (" + users + "))", like);
        jdbc.update("delete from carts where user_id in (" + users + ")", like);
        jdbc.update("delete from users where email like ?", like);
        jdbc.update("delete from car_pricing where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from cars where slug like ?", like);
        jdbc.update("delete from car_categories where slug like ?", like);
        jdbc.update("delete from car_segments where slug like ?", like);
        jdbc.update("delete from locations where name like ?", like);
    }
}
