package com.example.demo.services;

import com.example.demo.model.Role;
import com.example.demo.model.enums.RoleName;
import com.example.demo.repository.RoleRepository;
import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HTTP-level checks of the security hardening (real PostgreSQL, real Spring Security filter chain). */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class SecurityHardeningIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    private static final String PASSWORD = "Secret123";

    @MockitoBean EmailService emailService;

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired RoleRepository roleRepository;

    private final String run = UUID.randomUUID().toString().substring(0, 8);

    /** Each scenario uses its own client address so that IP-based limits do not influence each other. */
    private static RequestPostProcessor fromIp(String ip) {
        return request -> { request.setRemoteAddr(ip); return request; };
    }

    private String email(String name) {
        return name + "-" + run + "@example.test";
    }

    private String newUser(String name) {
        String email = email(name);
        jdbc.update("insert into users(email, full_name, password_hash, is_active) values (?, 'IT User', ?, true)",
                email, passwordEncoder.encode(PASSWORD));
        Role role = roleRepository.findByName(RoleName.ROLE_USER).orElseGet(() -> {
            Role r = new Role();
            r.setName(RoleName.ROLE_USER);
            return roleRepository.save(r);
        });
        jdbc.update("insert into user_roles(user_id, role_id) select id, ? from users where email = ?", role.getId(), email);
        return email;
    }

    // ------------------------------------------------------------------ CSRF

    @Test
    void stateChangingRequestsWithoutCsrfTokenAreRejected() throws Exception {
        mockMvc.perform(post("/elaqe").with(fromIp("10.9.0.1"))
                        .param("name", "A").param("email", email("csrf")).param("message", "hi"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/giris").param("email", email("csrf")).param("password", PASSWORD))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/cixis").with(user(email("csrf")).roles("USER")))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from contact_message where email = ?", Integer.class, email("csrf")))
                .isZero();
    }

    @Test
    void sameRequestsWithCsrfTokenWork() throws Exception {
        mockMvc.perform(post("/cixis").with(csrf()).with(user(email("csrf-ok")).roles("USER")))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/giris?cixis=1"));
    }

    // ------------------------------------------------------------------ login brute force

    @Test
    void loginIsLockedAfterFiveFailuresEvenWithTheRightPassword() throws Exception {
        String victim = newUser("victim");
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/giris").with(csrf()).with(fromIp("10.1.0.1"))
                            .param("email", victim).param("password", "wrong-" + i))
                    .andExpect(redirectedUrl("/giris?xeta=1"));
        }
        mockMvc.perform(post("/giris").with(csrf()).with(fromIp("10.1.0.1"))
                        .param("email", victim).param("password", PASSWORD))
                .andExpect(redirectedUrl("/giris?kilid=1"));
        mockMvc.perform(get("/giris").param("kilid", "1"))
                .andExpect(content().string(containsString("15 dəqiqəlik bloklandı")));

        // another account from the same client is not affected (IP limit is higher)
        String other = newUser("other");
        mockMvc.perform(post("/giris").with(csrf()).with(fromIp("10.1.0.1"))
                        .param("email", other).param("password", PASSWORD))
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void successfulLoginResetsTheFailureCounter() throws Exception {
        String u = newUser("reset");
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/giris").with(csrf()).with(fromIp("10.1.0.2")).param("email", u).param("password", "x"));
        }
        mockMvc.perform(post("/giris").with(csrf()).with(fromIp("10.1.0.2")).param("email", u).param("password", PASSWORD))
                .andExpect(redirectedUrl("/"));
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/giris").with(csrf()).with(fromIp("10.1.0.2")).param("email", u).param("password", "x"));
        }
        mockMvc.perform(post("/giris").with(csrf()).with(fromIp("10.1.0.2")).param("email", u).param("password", PASSWORD))
                .andExpect(redirectedUrl("/"));
    }

    // ------------------------------------------------------------------ registration OTP limits / password policy

    @Test
    void registrationOtpCannotBeRequestedAgainImmediately() throws Exception {
        String e = email("reg");
        register(e, "10.2.0.1").andExpect(status().is3xxRedirection());
        register(e, "10.2.0.1")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Kod artıq göndərilib")));
        verify(emailService, times(1)).sendOtpMail(eq(e), anyString(), anyString());
    }

    @Test
    void oneClientCannotSendRegistrationOtpsToManyAddresses() throws Exception {
        for (int i = 0; i < 10; i++) {
            register(email("bulk" + i), "10.2.0.2").andExpect(status().is3xxRedirection());
        }
        register(email("bulk10"), "10.2.0.2")
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Çox sayda sorğu")));
        verify(emailService, times(10)).sendOtpMail(anyString(), anyString(), anyString());
    }

    @Test
    void weakPasswordsAreRejected() throws Exception {
        mockMvc.perform(post("/qeydiyyat").with(csrf()).with(fromIp("10.2.0.3"))
                        .param("fullName", "Weak User").param("email", email("weak"))
                        .param("password", "abcdefgh").param("confirmPassword", "abcdefgh"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("hərf və rəqəm")));
        verifyNoInteractions(emailService);
    }

    private org.springframework.test.web.servlet.ResultActions register(String email, String ip) throws Exception {
        return mockMvc.perform(post("/qeydiyyat").with(csrf()).with(fromIp(ip))
                .param("fullName", "New User").param("email", email)
                .param("password", PASSWORD).param("confirmPassword", PASSWORD));
    }

    // ------------------------------------------------------------------ contact form

    @Test
    void contactFormIsValidatedAndRateLimited() throws Exception {
        mockMvc.perform(post("/elaqe").with(csrf()).with(fromIp("10.3.0.1"))
                        .param("name", "A").param("email", "not-an-email").param("message", "hi"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("E-poçt ünvanı düzgün deyil")));

        String e = email("contact");
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/elaqe").with(csrf()).with(fromIp("10.3.0.2"))
                            .param("name", "A").param("email", e).param("subject", "s").param("message", "m" + i))
                    .andExpect(redirectedUrl("/elaqe?success"));
        }
        mockMvc.perform(post("/elaqe").with(csrf()).with(fromIp("10.3.0.2"))
                        .param("name", "A").param("email", e).param("subject", "s").param("message", "6"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Çox sayda mesaj")));
        assertThat(jdbc.queryForObject("select count(*) from contact_message where email = ?", Integer.class, e)).isEqualTo(5);
    }

    @Test
    void contactMessageIsKeptWhenTheNotificationEmailFails() throws Exception {
        doThrow(new RuntimeException("SMTP down")).when(emailService).sendContactMail(any(com.example.demo.dto.contact.ContactDto.class));
        String e = email("smtp-down");
        mockMvc.perform(post("/elaqe").with(csrf()).with(fromIp("10.3.0.3"))
                        .param("name", "A").param("email", e).param("message", "hello"))
                .andExpect(redirectedUrl("/elaqe?success"));
        assertThat(jdbc.queryForObject("select count(*) from contact_message where email = ?", Integer.class, e)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ email change needs the current password

    @Test
    void emailChangeRequiresTheCurrentPassword() throws Exception {
        String old = newUser("owner");
        String target = email("attacker");

        mockMvc.perform(post("/profil").with(csrf()).with(user(old).roles("USER"))
                        .param("email", target).param("fullName", "Owner Name"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("cari şifrəni düzgün daxil edin")));
        assertThat(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, old)).isEqualTo(1);

        mockMvc.perform(post("/profil").with(csrf()).with(user(old).roles("USER"))
                        .param("email", target).param("fullName", "Owner Name").param("currentPassword", PASSWORD))
                .andExpect(redirectedUrl("/giris?logout=true"));
        assertThat(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, target)).isEqualTo(1);
        verify(emailService).sendEmailChangedNotice(old, target);
    }

    // ------------------------------------------------------------------ admin uploads

    @Test
    void adminBannerUploadAcceptsOnlyImages() throws Exception {
        MockMultipartFile html = new MockMultipartFile("photo", "x.html", "text/html", "<script>alert(1)</script>".getBytes());
        mockMvc.perform(multipart("/dashboard/banner/create").file(html).with(csrf()).with(user("admin").roles("ADMIN"))
                        .param("title", "Banner " + run).param("bannerType", "HOME"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Yalnız şəkil formatları")));
        assertThat(jdbc.queryForObject("select count(*) from banner where title = ?", Integer.class, "Banner " + run)).isZero();

        MockMultipartFile png = new MockMultipartFile("photo", "x.png", "image/png", new byte[]{(byte) 0x89, 'P', 'N', 'G'});
        mockMvc.perform(multipart("/dashboard/banner/create").file(png).with(csrf()).with(user("admin").roles("ADMIN"))
                        .param("title", "Banner " + run).param("bannerType", "HOME"))
                .andExpect(redirectedUrl("/dashboard/banner"));
        assertThat(jdbc.queryForObject("select photo_url from banner where title = ?", String.class, "Banner " + run))
                .startsWith("/uploads/banners/").endsWith(".png");
    }

    // ------------------------------------------------------------------ open redirects

    @Test
    void redirectsNeverLeaveTheApplication() throws Exception {
        String u = newUser("cart");
        jdbc.update("insert into cars(title, slug, is_active) values ('Redirect car', ?, true)", "redirect-" + run);
        Long carId = jdbc.queryForObject("select id from cars where slug = ?", Long.class, "redirect-" + run);
        jdbc.update("""
                insert into car_pricing(car_id,hourly_rate,daily_rate,monthly_leasing_rate,is_active,
                  hourly_discount_active,daily_discount_active,leasing_discount_active)
                values (?,1,1,1,true,false,false,false)""", carId);

        mockMvc.perform(post("/sebet/elave-et").with(csrf()).with(user(u).roles("USER"))
                        .header("Referer", "https://evil.example/phish?x=1").param("carId", carId.toString()))
                .andExpect(redirectedUrl("/phish?x=1"));

        jdbc.update("insert into blogs(title, author, is_active, created_at) values (?, 'x', false, current_date)", "Redirect " + run);
        Long blogId = jdbc.queryForObject("select id from blogs where title = ?", Long.class, "Redirect " + run);
        mockMvc.perform(post("/dashboard/blogs/" + blogId + "/activate").with(csrf()).with(user("admin").roles("ADMIN"))
                        .param("back", "https://evil.example"))
                .andExpect(redirectedUrl("/dashboard/blogs"));
        mockMvc.perform(post("/dashboard/blogs/" + blogId + "/deactivate").with(csrf()).with(user("admin").roles("ADMIN"))
                        .param("back", "/dashboard/blogs?page=2"))
                .andExpect(redirectedUrl("/dashboard/blogs?page=2"));
    }

    // ------------------------------------------------------------------ about page HTML

    @Test
    void aboutDescriptionIsSanitized() throws Exception {
        jdbc.update("update about set is_active = false");
        jdbc.update("""
                insert into about(page_title, section_title, description, is_active)
                values ('About', ?, '<b>Salam</b><script>alert(1)</script><img src=x onerror=alert(2)>', true)""",
                "Section " + run);
        String html = mockMvc.perform(get("/haqqimizda")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("<b>Salam</b>").doesNotContain("alert(1)").doesNotContain("onerror");
    }

    @AfterEach
    void cleanUp() {
        String like = "%" + run + "%";
        jdbc.update("delete from about where section_title like ?", like);
        jdbc.update("delete from blogs where title like ?", like);
        jdbc.update("delete from cart_items where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from car_pricing where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from cars where slug like ?", like);
        jdbc.update("delete from carts where user_id in (select id from users where email like ?)", like);
        jdbc.update("delete from user_roles where user_id in (select id from users where email like ?)", like);
        jdbc.update("delete from users where email like ?", like);
        jdbc.update("delete from register_otps where email like ?", like);
        jdbc.update("delete from contact_message where email like ?", like);
        jdbc.update("delete from banner where title like ?", like);
    }
}
