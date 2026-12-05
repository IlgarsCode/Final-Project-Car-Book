package com.example.demo.controller.web;

import com.example.demo.dto.contact.ContactDto;
import com.example.demo.dto.enums.BannerType;
import com.example.demo.model.ContactInfo;
import com.example.demo.services.BannerService;
import com.example.demo.services.ContactInfoService;
import com.example.demo.services.ContactMessageService;
import com.example.demo.services.EmailService;
import com.example.demo.security.ClientIp;
import com.example.demo.security.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.BindingResult;
import java.time.Duration;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@RequiredArgsConstructor
@Controller
@Slf4j
public class ContactController {

    private final ContactMessageService contactMessageService;
    private final ContactInfoService contactInfoService;
    private final BannerService bannerService;
    private final EmailService emailService;
    private final RateLimiter rateLimiter;

    @GetMapping("/elaqe")
    public String contactPage(Model model) {

        ContactInfo contactInfo = contactInfoService.getActiveForWeb();
        if (contactInfo == null) {
            contactInfo = contactInfoService.getOrCreateSingleton();
        }

        model.addAttribute("banner", bannerService.getBanner(BannerType.CONTACT));
        model.addAttribute("contactInfo", contactInfo);

        model.addAttribute("contact", new ContactDto());

        return "contact";
    }

    @PostMapping("/elaqe")
    public String sendMessage(@Valid @ModelAttribute("contact") ContactDto dto,
                              BindingResult br,
                              Model model,
                              HttpServletRequest request) {

        if (!br.hasErrors()
                && !rateLimiter.tryAcquire("contact:ip:" + ClientIp.of(request), 5, Duration.ofMinutes(10))) {
            br.reject("contact.rate", "Çox sayda mesaj göndərildi. Bir az sonra yenidən yoxlayın.");
        }
        if (br.hasErrors()) {
            ContactInfo contactInfo = contactInfoService.getActiveForWeb();
            model.addAttribute("banner", bannerService.getBanner(BannerType.CONTACT));
            model.addAttribute("contactInfo", contactInfo != null ? contactInfo : contactInfoService.getOrCreateSingleton());
            return "contact";
        }

        contactMessageService.saveMessage(dto);
        // The message is stored (admin inbox); the notification email is best effort and must not fail the request.
        try {
            emailService.sendContactMail(dto);
        } catch (Exception ex) {
            log.error("Contact notification email failed", ex);
        }
        return "redirect:/elaqe?success";
    }
}