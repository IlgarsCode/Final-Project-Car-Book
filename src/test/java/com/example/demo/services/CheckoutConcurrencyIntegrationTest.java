package com.example.demo.services;

import com.example.demo.dto.checkout.CheckoutCreateDto;

import com.jayway.jsonpath.JsonPath;
import org.springframework.http.MediaType;
import com.example.demo.model.enums.RoleName;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import com.example.demo.services.impl.EmailServiceImpl;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.mail.javamail.JavaMailSender;
import org.thymeleaf.spring6.SpringTemplateEngine;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.example.demo.dto.enums.PricingRateType;
import com.example.demo.exception.CarUnavailableException;
import com.example.demo.model.*;
import com.example.demo.repository.*;
import com.example.demo.services.admin.OrderAdminService;
import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Runs against a real PostgreSQL database (see {@link PostgresTestDatabase}).
 * Verifies that concurrent checkouts cannot book the same car for overlapping periods.
 */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "spring.datasource.hikari.maximum-pool-size=30",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class CheckoutConcurrencyIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @MockitoBean EmailService emailService; // no SMTP in tests

    @Autowired OrderService orderService;
    @Autowired OrderAdminService orderAdminService;
    @Autowired UserRepository userRepository;
    @Autowired CarRepository carRepository;
    @Autowired LocationRepository locationRepository;
    @Autowired CartRepository cartRepository;
    @Autowired CartItemRepository cartItemRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired PaymentService paymentService;
    @Autowired PaymentFinalizationService paymentFinalizationService;
    @Autowired PaymentRepository paymentRepository;
    @Autowired MockMvc mockMvc;
    @Autowired SpringTemplateEngine templateEngine;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired RoleRepository roleRepository;
    @Autowired CartService cartService;

    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> carIds = new ArrayList<>();
    private final List<Long> locationIds = new ArrayList<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(16);
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private Long locationId;

    // ------------------------------------------------------------------ tests

    @Test
    void secondCheckoutWaitsForTheCarLockAndFailsOnceTheFirstCommits() throws Exception {
        Car car = newCar("Lock Car");
        String alice = newUserWithCart(car);
        String bob = newUserWithCart(car);
        CheckoutCreateDto dates = dates(LocalDate.of(2040, 3, 10), LocalDate.of(2040, 3, 12));

        CountDownLatch aliceHoldsLock = new CountDownLatch(1);
        CountDownLatch releaseAlice = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        // Alice: checkout runs inside an outer transaction that we keep open -> her lock and her
        // (not yet committed) order stay in place until we release her.
        Future<Order> aliceResult = pool.submit(() -> tx.execute(status -> {
            Order o = orderService.checkout(alice, dates);
            aliceHoldsLock.countDown();
            awaitUninterruptibly(releaseAlice);
            return o;
        }));
        assertThat(aliceHoldsLock.await(20, TimeUnit.SECONDS)).isTrue();

        Future<Order> bobResult = pool.submit(() -> orderService.checkout(bob, dates));

        // Bob must be blocked by PostgreSQL on the car row lock (not just slow).
        awaitSessionsWaitingOnLock(1);
        assertThat(bobResult.isDone()).isFalse();

        releaseAlice.countDown();
        assertThat(aliceResult.get(20, TimeUnit.SECONDS).getId()).isNotNull();

        assertThatThrownBy(() -> bobResult.get(20, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .cause().isInstanceOf(CarUnavailableException.class);
        assertThat(countBlockingOrders(car.getId(), dates)).isEqualTo(1);
    }

    @Test
    void manyConcurrentCheckoutsForTheSameCarAndDatesYieldExactlyOneBooking() throws Exception {
        int threads = 8;
        int rounds = 20;
        Car car = newCar("Stress Car");
        List<String> users = new ArrayList<>();
        for (int i = 0; i < threads; i++) users.add(newUserWithCart(car));

        for (int round = 0; round < rounds; round++) {
            LocalDate start = LocalDate.of(2041, 1, 1).plusDays(round * 10L);
            CheckoutCreateDto dates = dates(start, start.plusDays(3));

            Outcome outcome = raceCheckouts(users, dates);

            assertThat(outcome.unexpected).as("round %d unexpected errors", round).isEmpty();
            assertThat(outcome.successes.get()).as("round %d successes", round).isEqualTo(1);
            assertThat(outcome.conflicts.get()).as("round %d conflicts", round).isEqualTo(threads - 1);
            assertThat(countBlockingOrders(car.getId(), dates)).as("round %d orders in DB", round).isEqualTo(1);
        }
    }

    @Test
    void partiallyOverlappingPeriodsAreAlsoRejected() throws Exception {
        Car car = newCar("Overlap Car");
        String a = newUserWithCart(car);
        String b = newUserWithCart(car);

        // [1..5] and [5..9] share day 5 (existing overlap rule is inclusive on both ends)
        CheckoutCreateDto first = dates(LocalDate.of(2042, 5, 1), LocalDate.of(2042, 5, 5));
        CheckoutCreateDto second = dates(LocalDate.of(2042, 5, 5), LocalDate.of(2042, 5, 9));

        CyclicBarrier barrier = new CyclicBarrier(2);
        Future<Object> fa = pool.submit(() -> { barrier.await(); return orderService.checkout(a, first); });
        Future<Object> fb = pool.submit(() -> { barrier.await(); return orderService.checkout(b, second); });

        int ok = 0, conflict = 0;
        for (Future<Object> f : List.of(fa, fb)) {
            try { f.get(30, TimeUnit.SECONDS); ok++; }
            catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(CarUnavailableException.class);
                conflict++;
            }
        }
        assertThat(ok).isEqualTo(1);
        assertThat(conflict).isEqualTo(1);
    }

    @Test
    void cartsWithTheSameCarsInOppositeOrderDoNotDeadlock() throws Exception {
        Car x = newCar("Car X");
        Car y = newCar("Car Y");
        String a = newUserWithCart(x, y);
        String b = newUserWithCart(y, x);

        for (int round = 0; round < 15; round++) {
            LocalDate start = LocalDate.of(2043, 1, 1).plusDays(round * 10L);
            Outcome outcome = raceCheckouts(List.of(a, b), dates(start, start.plusDays(2)));

            // a deadlock would surface as an unexpected (non-CarUnavailable) exception
            assertThat(outcome.unexpected).as("round %d unexpected errors", round).isEmpty();
            assertThat(outcome.successes.get()).as("round %d successes", round).isEqualTo(1);
            assertThat(outcome.conflicts.get()).as("round %d conflicts", round).isEqualTo(1);
        }
    }

    @Test
    void concurrentCheckoutsForNonOverlappingDatesAllSucceed() throws Exception {
        Car car = newCar("Free Car");
        int threads = 6;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<Order>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String user = newUserWithCart(car);
            LocalDate start = LocalDate.of(2044, 1, 1).plusDays(i * 5L);
            CheckoutCreateDto d = dates(start, start.plusDays(2));
            futures.add(pool.submit(() -> { barrier.await(); return orderService.checkout(user, d); }));
        }
        for (Future<Order> f : futures) {
            assertThat(f.get(30, TimeUnit.SECONDS).getStatus()).isEqualTo(OrderStatus.PENDING);
        }
    }

    @Test
    void adminCannotReactivateAnOrderWhoseCarWasBookedMeanwhile() {
        Car car = newCar("Admin Car");
        String first = newUserWithCart(car);
        String second = newUserWithCart(car);
        CheckoutCreateDto dates = dates(LocalDate.of(2045, 6, 1), LocalDate.of(2045, 6, 4));

        Order canceled = orderService.checkout(first, dates);
        orderAdminService.updateStatus(canceled.getId(), OrderStatus.CANCELED);
        orderService.checkout(second, dates); // car is free again -> succeeds

        assertThatThrownBy(() -> orderAdminService.updateStatus(canceled.getId(), OrderStatus.APPROVED))
                .isInstanceOf(CarUnavailableException.class);
        assertThat(orderRepository.findById(canceled.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.CANCELED);
        assertThat(countBlockingOrders(car.getId(), dates)).isEqualTo(1);
    }

    @Test
    void adminCanReactivateWhenTheCarIsStillFree() {
        Car car = newCar("Admin Free Car");
        String user = newUserWithCart(car);
        CheckoutCreateDto dates = dates(LocalDate.of(2046, 6, 1), LocalDate.of(2046, 6, 4));

        Order order = orderService.checkout(user, dates);
        orderAdminService.updateStatus(order.getId(), OrderStatus.CANCELED);
        orderAdminService.updateStatus(order.getId(), OrderStatus.APPROVED); // must not conflict with itself

        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.APPROVED);
    }


    // ------------------------------------------------- payment finalization vs admin status update

    @Test
    void finalizationIsInvokedThroughTheTransactionalProxy() {
        assertThat(AopUtils.isAopProxy(paymentFinalizationService)).isTrue();
        Object target = AopTestUtils.getUltimateTargetObject(paymentService);
        assertThat(ReflectionTestUtils.getField(target, "paymentFinalizationService"))
                .isSameAs(paymentFinalizationService);
    }

    /**
     * Deterministic race: the admin cancellation holds the order-row lock (not committed yet) while the
     * customer's poll request (real MVC request, open-session-in-view active) has already read the order as
     * PENDING and obtained a SUCCEEDED provider result. Finalization must wait for the lock and then see CANCELED.
     */
    @Test
    void adminCancellationThatLocksFirstWins_orderStaysCanceledAndPaymentIsCanceled() throws Exception {
        Car car = newCar("Race Car");
        String customer = newUserWithCart(car);
        Order order = orderService.checkout(customer, dates(LocalDate.of(2047, 2, 1), LocalDate.of(2047, 2, 3)));
        Payment payment = startProcessingPaymentReadyForResult(customer, order.getId());
        int cartItemsBefore = cartItemCount(customer);

        CountDownLatch adminHoldsLock = new CountDownLatch(1);
        CountDownLatch releaseAdmin = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        Future<?> admin = pool.submit(() -> tx.executeWithoutResult(status -> {
            orderAdminService.updateStatus(order.getId(), OrderStatus.CANCELED);
            adminHoldsLock.countDown();
            awaitUninterruptibly(releaseAdmin);
        }));
        assertThat(adminHoldsLock.await(20, TimeUnit.SECONDS)).isTrue();

        Future<String> poll = pool.submit(() -> pollStatus(customer, payment.getId()));

        // the poll's finalization is blocked by PostgreSQL on the order-row lock held by the admin
        awaitSessionsWaitingOnLock(1);
        assertThat(poll.isDone()).isFalse();
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.PROCESSING);

        releaseAdmin.countDown();
        admin.get(20, TimeUnit.SECONDS);

        assertThat(poll.get(20, TimeUnit.SECONDS)).isEqualTo("CANCELED");
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELED);
        Payment stored = paymentRepository.findById(payment.getId()).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(stored.getCompletedAt()).isNotNull();
        assertThat(cartItemCount(customer)).isEqualTo(cartItemsBefore);   // cart not cleared
        verify(emailService, never()).sendPaymentSucceeded(any());
        verify(emailService, never()).sendPaymentFailed(any());
    }

    /** Opposite order: finalization holds the order lock first, the admin update waits and then sees PAID. */
    @Test
    void adminStatusUpdateWaitsForFinalizationHoldingTheOrderLock() throws Exception {
        Car car = newCar("Race Car 2");
        String customer = newUserWithCart(car);
        Order order = orderService.checkout(customer, dates(LocalDate.of(2048, 2, 1), LocalDate.of(2048, 2, 3)));
        Payment payment = startProcessingPaymentReadyForResult(customer, order.getId());

        CountDownLatch finalizerHoldsLock = new CountDownLatch(1);
        CountDownLatch releaseFinalizer = new CountDownLatch(1);
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        Future<?> finalizer = pool.submit(() -> tx.executeWithoutResult(status -> {
            paymentFinalizationService.finalizePayment(payment.getId(), order.getId(), PaymentStatus.SUCCEEDED);
            finalizerHoldsLock.countDown();
            awaitUninterruptibly(releaseFinalizer);
        }));
        assertThat(finalizerHoldsLock.await(20, TimeUnit.SECONDS)).isTrue();

        Future<?> admin = pool.submit(() -> orderAdminService.updateStatus(order.getId(), OrderStatus.CANCELED));

        awaitSessionsWaitingOnLock(1);
        assertThat(admin.isDone()).isFalse();

        releaseFinalizer.countDown();
        finalizer.get(20, TimeUnit.SECONDS);
        admin.get(20, TimeUnit.SECONDS);

        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.SUCCEEDED);
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.CANCELED);
        // the admin read the committed PAID state after waiting, not a stale PENDING
        verify(emailService).sendOrderStatusChanged(any(), eq(OrderStatus.PAID));
    }

    @Test
    void concurrentPollsFinalizeAPaymentExactlyOnce() throws Exception {
        Car car = newCar("Poll Car");
        String customer = newUserWithCart(car);
        Order order = orderService.checkout(customer, dates(LocalDate.of(2049, 2, 1), LocalDate.of(2049, 2, 3)));
        Payment payment = startProcessingPaymentReadyForResult(customer, order.getId());

        int threads = 4;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<String>> polls = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            polls.add(pool.submit(() -> { barrier.await(); return pollStatus(customer, payment.getId()); }));
        }
        for (Future<String> f : polls) assertThat(f.get(30, TimeUnit.SECONDS)).isEqualTo("SUCCEEDED");

        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        verify(emailService, times(1)).sendPaymentSucceeded(any());
        verify(emailService, times(1)).notifyAdminNewPaidOrder(any());
    }

    @Test
    void pollFinalizesSuccessfulPaymentAndClearsTheCart() throws Exception {
        Car car = newCar("Pay Car");
        String customer = newUserWithCart(car);
        Order order = orderService.checkout(customer, dates(LocalDate.of(2050, 2, 1), LocalDate.of(2050, 2, 3)));
        Payment payment = startProcessingPaymentReadyForResult(customer, order.getId());

        assertThat(pollStatus(customer, payment.getId())).isEqualTo("SUCCEEDED");
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(cartItemCount(customer)).isZero();
    }

    @Test
    void pollWithDeclinedTestCardMarksOrderPaymentFailed() throws Exception {
        Car car = newCar("Decline Car");
        String customer = newUserWithCart(car);
        Order order = orderService.checkout(customer, dates(LocalDate.of(2051, 2, 1), LocalDate.of(2051, 2, 3)));
        Payment payment = startProcessingPaymentReadyForResult(customer, order.getId());
        // same request the card form on payment/checkout.html sends (declining test card)
        mockMvc.perform(post("/odenis/kassa/" + payment.getId()).with(csrf()).with(user(customer).roles("USER"))
                        .param("cardHolder", "Test")
                        .param("cardNumber", "4000 0000 0000 0002")
                        .param("exp", "12/30")
                        .param("cvc", "123"))
                .andExpect(status().is3xxRedirection());

        assertThat(pollStatus(customer, payment.getId())).isEqualTo("FAILED");
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getStatus())
                .isEqualTo(OrderStatus.PAYMENT_FAILED);
    }


    // ------------------------------------------------------------------ cart creation race

    /** Concurrent first requests of a brand-new user (two tabs / double click) must not fail on carts(user_id). */
    @Test
    void concurrentFirstCartRequestsOfANewUserCreateExactlyOneCart() throws Exception {
        int threads = 8;
        for (int round = 0; round < 10; round++) {
            User u = new User();
            u.setEmail("cart-race-" + run + "-" + round + "@example.test");
            u.setFullName("Cart race");
            u.setPasswordHash("not-used");
            u = userRepository.save(u);
            userIds.add(u.getId());
            String email = u.getEmail();

            CyclicBarrier barrier = new CyclicBarrier(threads);
            List<Future<Long>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> { barrier.await(); return cartService.getOrCreateCartForUser(email).getId(); }));
            }
            Set<Long> cartIds = new HashSet<>();
            for (Future<Long> f : futures) cartIds.add(f.get(30, TimeUnit.SECONDS)); // throws if any request failed
            assertThat(cartIds).as("round %d", round).hasSize(1);
            assertThat(jdbc.queryForObject("select count(*) from carts where user_id = ?", Integer.class, u.getId()))
                    .isEqualTo(1);
        }
    }

    /** Double click on "add to cart" for the same car: no unique-key error, one item, both clicks counted. */
    @Test
    void concurrentAddToCartOfTheSameCarDoesNotFail() throws Exception {
        Car car = newCar("Click Car");
        jdbc.update("""
                insert into car_pricing(car_id,hourly_rate,daily_rate,monthly_leasing_rate,is_active,
                  hourly_discount_active,daily_discount_active,leasing_discount_active)
                values (?,1,40,900,true,false,false,false)""", car.getId());
        String customer = newUserWithCart();   // cart exists, empty

        for (int round = 0; round < 10; round++) {
            jdbc.update("delete from cart_items where car_id = ?", car.getId());
            int clicks = 3;
            CyclicBarrier barrier = new CyclicBarrier(clicks);
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < clicks; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await();
                    cartService.addToCart(customer, car.getId(), PricingRateType.DAILY, 1);
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get(30, TimeUnit.SECONDS); // throws if any click failed
            assertThat(jdbc.queryForList("select quantity from cart_items where car_id = ?", Integer.class, car.getId()))
                    .as("round %d", round).containsExactly(clicks);
        }
    }

    // ------------------------------------------------------------------ email links

    /**
     * Renders the real "order created" email (real Thymeleaf template, real EmailServiceImpl), extracts the
     * links from the HTML and opens them: logged in, and anonymously through the login page.
     */
    @Test
    void linksInTheRenderedOrderEmailOpenRealPages_alsoAfterLoggingIn() throws Exception {
        Car car = newCar("Mail Car");
        String customer = newUserWithCart(car);
        makeRealLoginUser(customer);
        Order order = orderService.checkout(customer, dates(LocalDate.of(2052, 2, 1), LocalDate.of(2052, 2, 3)));
        assertThat(order.getUserOrderNo()).isNotEqualTo(order.getId()); // makes an id/number mix-up visible

        List<String> links = renderedOrderCreatedLinks(order, "http://localhost/");   // trailing slash on purpose
        assertThat(links).hasSize(2).allSatisfy(l -> assertThat(l).doesNotContain("localhost//"));
        String payPath = links.stream().filter(l -> l.contains("/odenis/baslat/")).findFirst().orElseThrow()
                .replace("http://localhost", "");
        String orderPath = links.stream().filter(l -> l.contains("/sifarislerim/")).findFirst().orElseThrow()
                .replace("http://localhost", "");

        // logged in
        mockMvc.perform(get(orderPath).with(user(customer).roles("USER"))).andExpect(status().isOk());
        mockMvc.perform(get(payPath).with(user(customer).roles("USER")))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/odenis/kassa/*"));

        // anonymous: link -> login page -> real form login -> back to the linked order page
        MvcResult anonymous = mockMvc.perform(get(orderPath).accept(MediaType.TEXT_HTML))   // browser navigation
                .andExpect(status().is3xxRedirection()).andReturn();
        assertThat(anonymous.getResponse().getRedirectedUrl()).endsWith("/giris");
        MockHttpSession session = (MockHttpSession) anonymous.getRequest().getSession(false);
        MvcResult login = mockMvc.perform(post("/giris").with(csrf()).session(session)
                        .param("email", customer).param("password", "secret-123"))
                .andExpect(status().is3xxRedirection()).andReturn();
        String target = login.getResponse().getRedirectedUrl();
        assertThat(target).contains(orderPath);
        mockMvc.perform(get(target).session((MockHttpSession) login.getRequest().getSession(false)))
                .andExpect(status().isOk());
    }

    /**
     * Regression: a page rendered "background-image: url(null)", the browser requested /null as an image,
     * and that request became the post-login target (-> 404 after login). Only HTML navigations may be saved.
     */
    @Test
    void backgroundImageOrFetchRequestsAreNotUsedAsPostLoginTarget() throws Exception {
        String customer = newUserWithCart(newCar("Target Car"));
        makeRealLoginUser(customer);

        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(get("/null").session(session)
                        .header("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/sifarislerim").session(session).header("Accept", "*/*"))   // fetch default
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(post("/giris").with(csrf()).session(session).param("email", customer).param("password", "secret-123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void loginWithoutASavedPageStillGoesToHome() throws Exception {
        String customer = newUserWithCart(newCar("Home Car"));
        makeRealLoginUser(customer);

        mockMvc.perform(post("/giris").with(csrf()).param("email", customer).param("password", "secret-123"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));
    }

    /** An old "pay now" link for an already paid order explains the situation instead of an error page. */
    @Test
    void payNowLinkForAPaidOrderShowsAMessageOnTheOrdersPage() throws Exception {
        Car car = newCar("Paid Car");
        String customer = newUserWithCart(car);
        Order order = orderService.checkout(customer, dates(LocalDate.of(2053, 2, 1), LocalDate.of(2053, 2, 3)));
        Payment payment = startProcessingPaymentReadyForResult(customer, order.getId());
        assertThat(pollStatus(customer, payment.getId())).isEqualTo("SUCCEEDED");

        MvcResult result = mockMvc.perform(get("/odenis/baslat/" + order.getId()).with(user(customer).roles("USER")))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sifarislerim"))
                .andExpect(flash().attribute("paymentError", "Bu order artıq ödənilib"))
                .andReturn();

        String page = mockMvc.perform(get("/sifarislerim").with(user(customer).roles("USER"))
                        .flashAttrs(result.getFlashMap()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(page).contains("Bu order artıq ödənilib");
        assertThat(paymentRepository.findTopByOrder_IdOrderByIdDesc(order.getId()).orElseThrow().getId())
                .isEqualTo(payment.getId()); // no new payment was started
    }

    @Test
    void payNowLinkForSomeoneElsesOrderDoesNotRevealIt() throws Exception {
        String owner = newUserWithCart(newCar("Owner Car"));
        String stranger = newUserWithCart(newCar("Stranger Car"));
        Order order = orderService.checkout(owner, dates(LocalDate.of(2054, 2, 1), LocalDate.of(2054, 2, 3)));

        mockMvc.perform(get("/odenis/baslat/" + order.getId()).with(user(stranger).roles("USER")))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/sifarislerim"))
                .andExpect(flash().attribute("paymentError", "Order tapılmadı"));
    }

    /** Gives a test user what a registered user has: a BCrypt password and ROLE_USER. */
    private void makeRealLoginUser(String email) {
        jdbc.update("update users set password_hash = ? where email = ?", passwordEncoder.encode("secret-123"), email);
        Role role = roleRepository.findByName(RoleName.ROLE_USER).orElseGet(() -> {
            Role r = new Role();
            r.setName(RoleName.ROLE_USER);
            return roleRepository.save(r);
        });
        jdbc.update("insert into user_roles (user_id, role_id) select id, ? from users where email = ?", role.getId(), email);
    }

    /** Builds the order-created email with the real template engine and returns the absolute links in it. */
    private List<String> renderedOrderCreatedLinks(Order order, String baseUrl) throws Exception {
        JavaMailSender sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
        EmailServiceImpl mail = new EmailServiceImpl(sender, templateEngine, Runnable::run);
        ReflectionTestUtils.setField(mail, "baseUrl", baseUrl);
        ReflectionTestUtils.setField(mail, "fromEmail", "noreply@example.test");
        ReflectionTestUtils.setField(mail, "fromName", "CarBook");
        ReflectionTestUtils.setField(mail, "adminEmail", "admin@example.test");

        mail.sendOrderCreatedPending(order);

        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        Mockito.verify(sender).send(sent.capture());
        // serialize + parse back, exactly as a mail client would receive it (decodes quoted-printable etc.)
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        sent.getValue().writeTo(raw);
        MimeMessage received = new MimeMessage((Session) null, new ByteArrayInputStream(raw.toByteArray()));
        String html = findHtml(received.getContent());
        assertThat(html).as("rendered HTML part").isNotNull();

        List<String> links = new ArrayList<>();
        Matcher m = Pattern.compile("href=\"(http[^\"]+)\"").matcher(html);
        while (m.find()) links.add(m.group(1).replace("&amp;", "&"));
        return links;
    }

    private static String findHtml(Object content) throws Exception {
        if (content instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart part = multipart.getBodyPart(i);
                if (part.isMimeType("text/html")) return (String) part.getContent();
                String nested = findHtml(part.getContent());
                if (nested != null) return nested;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- helpers

    private record Outcome(AtomicInteger successes, AtomicInteger conflicts, List<Throwable> unexpected) {}

    private Outcome raceCheckouts(List<String> users, CheckoutCreateDto dates) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(users.size());
        Outcome outcome = new Outcome(new AtomicInteger(), new AtomicInteger(),
                Collections.synchronizedList(new ArrayList<>()));
        List<Future<?>> futures = new ArrayList<>();
        for (String user : users) {
            futures.add(pool.submit(() -> {
                barrier.await();
                try {
                    orderService.checkout(user, dates);
                    outcome.successes.incrementAndGet();
                } catch (CarUnavailableException e) {
                    outcome.conflicts.incrementAndGet();
                } catch (Throwable t) {
                    outcome.unexpected.add(t);
                }
                return null;
            }));
        }
        for (Future<?> f : futures) f.get(60, TimeUnit.SECONDS);
        return outcome;
    }


    /** Starts a payment and back-dates it so that the simulated provider already has a result. */
    private Payment startProcessingPaymentReadyForResult(String customer, Long orderId) {
        Payment p = paymentService.startPayment(customer, orderId);
        jdbc.update("update payments set created_at = ? where id = ?",
                java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusSeconds(30)), p.getId());
        return p;
    }

    /** Real MVC request (security + open-session-in-view) to the polling endpoint used by processing.html. */
    private String pollStatus(String customer, Long paymentId) throws Exception {
        String json = mockMvc.perform(get("/odenis/api/" + paymentId).with(user(customer).roles("USER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.status");
    }

    private int cartItemCount(String customer) {
        return jdbc.queryForObject("""
                select count(*) from cart_items ci join carts c on c.id = ci.cart_id
                join users u on u.id = c.user_id where u.email = ?
                """, Integer.class, customer);
    }

    private void awaitSessionsWaitingOnLock(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        Integer waiting = 0;
        while (System.nanoTime() < deadline) {
            waiting = jdbc.queryForObject("""
                    select count(*) from pg_stat_activity
                    where datname = current_database() and wait_event_type = 'Lock' and state = 'active'
                    """, Integer.class);
            if (waiting != null && waiting >= expected) return;
            Thread.sleep(50);
        }
        throw new AssertionError("Expected " + expected + " session(s) waiting on a lock, saw " + waiting);
    }

    private int countBlockingOrders(Long carId, CheckoutCreateDto d) {
        return jdbc.queryForObject("""
                        select count(distinct o.id) from orders o join order_items oi on oi.order_id = o.id
                        where oi.car_id = ? and o.status in ('PENDING','PAID','PAYMENT_FAILED','APPROVED')
                          and o.pickup_date <= ? and o.dropoff_date >= ?
                        """, Integer.class, carId, d.getDropoffDate(), d.getPickupDate());
    }

    private CheckoutCreateDto dates(LocalDate pickup, LocalDate dropoff) {
        CheckoutCreateDto d = new CheckoutCreateDto();
        d.setPickupLocationId(location());
        d.setDropoffLocationId(location());
        d.setPickupDate(pickup);
        d.setDropoffDate(dropoff);
        return d;
    }

    private Long location() {
        if (locationId == null) {
            Location l = new Location();
            l.setName("IT location " + run);
            locationId = locationRepository.save(l).getId();
            locationIds.add(locationId);
        }
        return locationId;
    }

    private Car newCar(String title) {
        Car c = new Car();
        c.setTitle(title + " " + run);
        c.setBrand("IT");
        c.setSlug("it-" + run + "-" + UUID.randomUUID());
        c.setIsActive(true);
        Car saved = carRepository.save(c);
        carIds.add(saved.getId());
        return saved;
    }

    private String newUserWithCart(Car... cars) {
        User u = new User();
        u.setEmail("it-" + run + "-" + UUID.randomUUID() + "@example.test");
        u.setFullName("IT user");
        u.setPasswordHash("not-used");
        u = userRepository.save(u);
        userIds.add(u.getId());

        Cart cart = new Cart();
        cart.setUser(u);
        cart = cartRepository.save(cart);
        for (Car car : cars) {
            CartItem ci = new CartItem();
            ci.setCart(cart);
            ci.setCar(car);
            ci.setRateType(PricingRateType.DAILY);
            ci.setUnitPriceSnapshot(new BigDecimal("40.00"));
            ci.setUnitCount(1);
            ci.setQuantity(1);
            cartItemRepository.save(ci);
        }
        return u.getEmail();
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void cleanUp() {
        pool.shutdownNow();
        if (!userIds.isEmpty()) {
            String users = joinIds(userIds);
            jdbc.update("delete from user_roles where user_id in (" + users + ")");
            jdbc.update("delete from payments where order_id in (select id from orders where user_id in (" + users + "))");
            jdbc.update("delete from order_items where order_id in (select id from orders where user_id in (" + users + "))");
            jdbc.update("delete from orders where user_id in (" + users + ")");
            jdbc.update("delete from cart_items where cart_id in (select id from carts where user_id in (" + users + "))");
            jdbc.update("delete from carts where user_id in (" + users + ")");
            jdbc.update("delete from users where id in (" + users + ")");
        }
        if (!carIds.isEmpty()) jdbc.update("delete from car_pricing where car_id in (" + joinIds(carIds) + ")");
        if (!carIds.isEmpty()) jdbc.update("delete from cars where id in (" + joinIds(carIds) + ")");
        if (!locationIds.isEmpty()) jdbc.update("delete from locations where id in (" + joinIds(locationIds) + ")");
    }

    private static String joinIds(List<Long> ids) {
        return String.join(",", ids.stream().map(String::valueOf).toList()); // numeric ids only
    }
}
