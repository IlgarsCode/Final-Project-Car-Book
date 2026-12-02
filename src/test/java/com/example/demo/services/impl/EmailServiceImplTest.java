package com.example.demo.services.impl;

import com.example.demo.model.*;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import org.thymeleaf.context.IContext;
import org.thymeleaf.spring6.SpringTemplateEngine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** The links in customer/admin emails must point to routes that exist. */
class EmailServiceImplTest {

    private JavaMailSender mailSender;
    private SpringTemplateEngine templateEngine;
    private EmailServiceImpl service;
    private Order order;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage((Session) null));
        templateEngine = mock(SpringTemplateEngine.class);
        when(templateEngine.process(any(String.class), any(IContext.class))).thenReturn("<p>mail</p>");

        service = new EmailServiceImpl(mailSender, templateEngine, Runnable::run);
        ReflectionTestUtils.setField(service, "baseUrl", "https://carbook.test");
        ReflectionTestUtils.setField(service, "fromEmail", "noreply@carbook.test");
        ReflectionTestUtils.setField(service, "fromName", "CarBook");
        ReflectionTestUtils.setField(service, "adminEmail", "admin@carbook.test");

        User user = new User();
        user.setEmail("customer@carbook.test");
        order = new Order();
        order.setId(345L);          // database id
        order.setUserOrderNo(7L);   // per-user number shown to the customer
        order.setUser(user);
    }

    private IContext contextOf(String template) {
        ArgumentCaptor<IContext> captor = ArgumentCaptor.forClass(IContext.class);
        verify(templateEngine).process(eq(template), captor.capture());
        return captor.getValue();
    }

    @Test
    void orderCreatedMailLinksToPaymentStartAndCustomerOrderPage() {
        service.sendOrderCreatedPending(order);

        IContext ctx = contextOf("mail/order-created");
        assertThat(ctx.getVariable("payNowUrl")).isEqualTo("https://carbook.test/odenis/baslat/345");
        assertThat(ctx.getVariable("orderUrl")).isEqualTo("https://carbook.test/sifarislerim/7");
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    void paymentFailedMailRetryLinkStartsAPaymentForTheOrder() {
        Payment payment = new Payment();
        payment.setOrder(order);

        service.sendPaymentFailed(payment);

        IContext ctx = contextOf("mail/payment-failed");
        assertThat(ctx.getVariable("retryUrl")).isEqualTo("https://carbook.test/odenis/baslat/345");
        assertThat(ctx.getVariable("orderUrl")).isEqualTo("https://carbook.test/sifarislerim/7");
    }

    @Test
    void paymentSucceededMailLinksToCustomerOrderPage() {
        Payment payment = new Payment();
        payment.setOrder(order);

        service.sendPaymentSucceeded(payment);

        assertThat(contextOf("mail/payment-succeeded").getVariable("orderUrl"))
                .isEqualTo("https://carbook.test/sifarislerim/7");
    }

    @Test
    void statusChangeMailLinksToCustomerOrderPage() {
        order.setStatus(OrderStatus.APPROVED);

        service.sendOrderStatusChanged(order, OrderStatus.PAID);

        assertThat(contextOf("mail/order-approved").getVariable("orderUrl"))
                .isEqualTo("https://carbook.test/sifarislerim/7");
    }

    @Test
    void adminMailStillLinksToDashboardOrderById() {
        Payment payment = new Payment();
        payment.setOrder(order);

        service.notifyAdminNewPaidOrder(payment);

        assertThat(contextOf("mail/admin-new-paid-order").getVariable("dashboardUrl"))
                .isEqualTo("https://carbook.test/dashboard/orders/345");
    }

    @Test
    void trailingSlashInBaseUrlDoesNotProduceDoubleSlashes() {
        ReflectionTestUtils.setField(service, "baseUrl", "https://carbook.test//");

        service.sendOrderCreatedPending(order);

        IContext ctx = contextOf("mail/order-created");
        assertThat(ctx.getVariable("payNowUrl")).isEqualTo("https://carbook.test/odenis/baslat/345");
        assertThat(ctx.getVariable("orderUrl")).isEqualTo("https://carbook.test/sifarislerim/7");
    }

    @Test
    void htmlMailIsRenderedNowButDeliveredOnTheMailExecutor() {
        java.util.List<Runnable> queued = new java.util.ArrayList<>();
        EmailServiceImpl async = new EmailServiceImpl(mailSender, templateEngine, queued::add);
        ReflectionTestUtils.setField(async, "baseUrl", "https://carbook.test");
        ReflectionTestUtils.setField(async, "fromEmail", "noreply@carbook.test");
        ReflectionTestUtils.setField(async, "fromName", "CarBook");

        async.sendOrderCreatedPending(order);

        verify(templateEngine).process(eq("mail/order-created"), any(IContext.class));   // rendered in the caller
        verify(mailSender, never()).send(any(MimeMessage.class));                          // not sent yet
        assertThat(queued).hasSize(1);
        queued.get(0).run();
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    void smtpFailureIsLoggedNotThrown() {
        doThrow(new org.springframework.mail.MailSendException("SMTP down")).when(mailSender).send(any(MimeMessage.class));
        org.assertj.core.api.Assertions.assertThatCode(() -> service.sendOrderCreatedPending(order)).doesNotThrowAnyException();
        doThrow(new org.springframework.mail.MailSendException("SMTP down")).when(mailSender)
                .send(any(org.springframework.mail.SimpleMailMessage.class));
        com.example.demo.dto.contact.ContactDto dto = new com.example.demo.dto.contact.ContactDto();
        dto.setEmail("x@example.test");
        org.assertj.core.api.Assertions.assertThatCode(() -> service.sendContactMail(dto)).doesNotThrowAnyException();
    }
}
