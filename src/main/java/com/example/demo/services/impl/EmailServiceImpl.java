package com.example.demo.services.impl;

import com.example.demo.dto.contact.ContactDto;
import com.example.demo.model.*;
import com.example.demo.services.EmailService;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;

@Service
@Slf4j
public class EmailServiceImpl implements EmailService {

    private final JavaMailSender mailSender;
    private final SpringTemplateEngine templateEngine;
    /** SMTP delivery runs here so that a slow/failing mail server never blocks or breaks a user request. */
    private final Executor mailExecutor;

    public EmailServiceImpl(JavaMailSender mailSender,
                            SpringTemplateEngine templateEngine,
                            @Qualifier("applicationTaskExecutor") Executor mailExecutor) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.mailExecutor = mailExecutor;
    }

    @Value("${app.base-url:http://localhost:8080}")
    private String baseUrl;

    @Value("${app.mail.from}")
    private String fromEmail;

    @Value("${app.mail.from-name:CarBook}")
    private String fromName;

    @Value("${app.mail.admin}")
    private String adminEmail;

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    @Override
    public void sendContactMail(String name, String email, String subject, String message) {
        ContactDto dto = new ContactDto();
        dto.setName(name);
        dto.setEmail(email);
        dto.setSubject(subject);
        dto.setMessage(message);
        sendContactMail(dto);
    }

    @Override
    public void sendContactMail(ContactDto dto) {
        try {
            SimpleMailMessage mailMessage = new SimpleMailMessage();
            mailMessage.setTo(adminEmail);

            mailMessage.setFrom(fromName + " <" + fromEmail + ">");

            mailMessage.setReplyTo(dto.getEmail());
            mailMessage.setSubject("📩 Contact Form: " + dto.getSubject());
            mailMessage.setText(
                    "Name: " + dto.getName() + "\n" +
                            "Email: " + dto.getEmail() + "\n\n" +
                            "Message:\n" + dto.getMessage()
            );

            deliver(() -> mailSender.send(mailMessage), "contact mail -> " + adminEmail);
        } catch (Exception e) {
            log.error("❌ Contact mail FAILED", e);
        }
    }

    @Override
    public void sendOtpMail(String toEmail, String subject, String text) {
        try {

            MimeMessage mime = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    mime, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED, StandardCharsets.UTF_8.name()
            );
            helper.setTo(toEmail);
            helper.setFrom(fromEmail, fromName);
            helper.setSubject(subject);
            helper.setText(text, false);

            mailSender.send(mime);
            log.info("✅ OTP mail sent -> {}", toEmail);
        } catch (Exception e) {
            log.error("❌ OTP mail FAILED -> {}", toEmail, e);
            throw new RuntimeException("OTP mail göndərilmədi");
        }
    }

    @Override
    public void sendOrderCreatedPending(Order order) {
        String to = order.getUser().getEmail();
        String subject = "🧾 Order #" + order.getUserOrderNo() + " yaradıldı — ödənişi tamamla";

        String payNowUrl = payOrderUrl(order);
        String orderUrl = customerOrderUrl(order);

        Context ctx = new Context();
        ctx.setVariable("order", order);
        ctx.setVariable("payNowUrl", payNowUrl);
        ctx.setVariable("orderUrl", orderUrl);
        ctx.setVariable("pickupDate", order.getPickupDate() != null ? order.getPickupDate().format(DATE_FMT) : "-");
        ctx.setVariable("dropoffDate", order.getDropoffDate() != null ? order.getDropoffDate().format(DATE_FMT) : "-");

        sendHtml(to, subject, "mail/order-created", ctx);
    }

    @Override
    public void sendPaymentSucceeded(Payment payment) {
        Order order = payment.getOrder();
        String to = order.getUser().getEmail();
        String subject = "✅ Ödəniş qəbul olundu — Order #" + order.getUserOrderNo();

        String orderUrl = customerOrderUrl(order);

        Context ctx = new Context();
        ctx.setVariable("payment", payment);
        ctx.setVariable("order", order);
        ctx.setVariable("orderUrl", orderUrl);

        sendHtml(to, subject, "mail/payment-succeeded", ctx);
    }

    @Override
    public void sendPaymentFailed(Payment payment) {
        Order order = payment.getOrder();
        String to = order.getUser().getEmail();
        String subject = "❌ Ödəniş alınmadı — Order #" + order.getUserOrderNo();

        String retryUrl = payOrderUrl(order);
        String orderUrl = customerOrderUrl(order);

        Context ctx = new Context();
        ctx.setVariable("payment", payment);
        ctx.setVariable("order", order);
        ctx.setVariable("retryUrl", retryUrl);
        ctx.setVariable("orderUrl", orderUrl);

        sendHtml(to, subject, "mail/payment-failed", ctx);
    }

    @Override
    public void sendOrderStatusChanged(Order order, OrderStatus oldStatus) {
        if (order.getStatus() == null) return;

        boolean allowed =
                order.getStatus() == OrderStatus.APPROVED ||
                        order.getStatus() == OrderStatus.CANCELED ||
                        order.getStatus() == OrderStatus.COMPLETED;

        if (!allowed) return;

        String to = order.getUser().getEmail();

        String subject;
        String template;

        if (order.getStatus() == OrderStatus.APPROVED) {
            subject = "✅ Order təsdiqləndi — #" + order.getUserOrderNo();
            template = "mail/order-approved";
        } else if (order.getStatus() == OrderStatus.CANCELED) {
            subject = "⚠️ Order ləğv olundu — #" + order.getUserOrderNo();
            template = "mail/order-canceled";
        } else {
            subject = "🎉 Order tamamlandı — #" + order.getUserOrderNo();
            template = "mail/order-completed";
        }

        String orderUrl = customerOrderUrl(order);

        Context ctx = new Context();
        ctx.setVariable("order", order);
        ctx.setVariable("oldStatus", oldStatus != null ? oldStatus.name() : "-");
        ctx.setVariable("orderUrl", orderUrl);
        ctx.setVariable("pickupDate", order.getPickupDate() != null ? order.getPickupDate().format(DATE_FMT) : "-");
        ctx.setVariable("dropoffDate", order.getDropoffDate() != null ? order.getDropoffDate().format(DATE_FMT) : "-");

        sendHtml(to, subject, template, ctx);
    }

    @Override
    public void notifyAdminNewPaidOrder(Payment payment) {
        Order order = payment.getOrder();
        String subject = "🟢 Yeni PAID order — #" + order.getUserOrderNo();

        String dashboardUrl = base() + "/dashboard/orders/" + order.getId();

        Context ctx = new Context();
        ctx.setVariable("payment", payment);
        ctx.setVariable("order", order);
        ctx.setVariable("dashboardUrl", dashboardUrl);

        sendHtml(adminEmail, subject, "mail/admin-new-paid-order", ctx);
    }

    @Override
    public void sendEmailChangedNotice(String oldEmail, String newEmail) {
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setTo(oldEmail);
            msg.setFrom(fromName + " <" + fromEmail + ">");
            msg.setSubject("CarBook - hesabınızın e-poçtu dəyişdirildi");
            msg.setText("Salam!\n\nCarBook hesabınızın e-poçt ünvanı " + newEmail + " ünvanına dəyişdirildi.\n"
                    + "Bunu siz etməmisinizsə, dərhal bizimlə əlaqə saxlayın.");
            deliver(() -> mailSender.send(msg), "email-changed notice -> " + oldEmail);
        } catch (Exception e) {
            log.error("Email-changed notice FAILED -> {}", oldEmail, e);
        }
    }

    /** app.base-url without trailing slashes, so links never contain "//". */
    private String base() {
        String b = (baseUrl == null) ? "" : baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    /** Customer order page: OrderController -> /sifarislerim/{userOrderNo} (per-user number, not the DB id). */
    private String customerOrderUrl(Order order) {
        return base() + "/sifarislerim/" + order.getUserOrderNo();
    }

    /** Starts (or retries) the payment: PaymentController -> /odenis/baslat/{orderId} (DB id). */
    private String payOrderUrl(Order order) {
        return base() + "/odenis/baslat/" + order.getId();
    }

    private void sendHtml(String to, String subject, String templateName, Context ctx) {
        try {
            String html = templateEngine.process(templateName, ctx);

            MimeMessage mime = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    mime,
                    MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED,
                    StandardCharsets.UTF_8.name()
            );

            helper.setTo(to);
            helper.setFrom(fromEmail, fromName);
            helper.setSubject(subject);
            helper.setText(html, true);

            deliver(() -> mailSender.send(mime), "HTML mail '" + subject + "' -> " + to);
        } catch (Exception e) {
            log.error("❌ HTML mail FAILED. to={}, subject='{}', template={}", to, subject, templateName, e);
        }
    }

    /** Sends on the mail executor; failures are logged (the message was already prepared synchronously). */
    private void deliver(Runnable send, String what) {
        mailExecutor.execute(() -> {
            try {
                send.run();
                log.info("✅ Mail SENT: {}", what);
            } catch (Exception e) {
                log.error("❌ Mail FAILED: {}", what, e);
            }
        });
    }
}
